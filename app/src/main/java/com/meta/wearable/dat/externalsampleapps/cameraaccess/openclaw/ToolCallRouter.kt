package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class ToolCallRouter(
    private val bridge: OpenClawBridge,
    private val scope: CoroutineScope,
    private val appContext: android.content.Context? = null
) {
    companion object {
        private const val TAG = "ToolCallRouter"
        private const val MAX_CONSECUTIVE_FAILURES = 3
    }

    private val inFlightJobs = mutableMapOf<String, Job>()
    private var consecutiveFailures = 0

    fun handleToolCall(
        call: GeminiFunctionCall,
        sendResponse: (JSONObject) -> Unit
    ) {
        val callId = call.id
        val callName = call.name

        Log.d(TAG, "Received: $callName (id: $callId) args: ${call.args}")

        // Circuit breaker: stop sending tool calls after repeated failures
        if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
            Log.d(TAG, "Circuit breaker open ($consecutiveFailures consecutive failures), rejecting $callId")
            val errorResult = ToolResult.Failure(
"서버 호출이 연속 $consecutiveFailures 번 실패해 잠시 멈췄습니다. 네트워크 문제라고 단정하지 말고, 안경을 펴서 착용했는지와 폰 인터넷을 확인해 달라고 대표님께 한국어로 짧게 알리세요."
            )
            sendResponse(buildToolResponse(callId, callName, errorResult))
            return
        }

        val job = scope.launch {
          try {
            val taskDesc = call.args["task"]?.toString() ?: call.args.toString()
            // EV 요강: execute 시점에만 최신 프레임 1장 기본 첨부(연속 전송 아님). 명시 false일 때만 제외.
            val includeFrame = !(call.args["include_frame"] == false || call.args["include_frame"]?.toString() == "false")
            val saveGallery = call.args["save_to_gallery"] == true || call.args["save_to_gallery"]?.toString() == "true"
            val galleryNote = if (saveGallery && appContext != null) {
                LatestFrame.saveToGallery(appContext)?.let { " (폰 갤러리 저장됨: $it)" } ?: " (폰 갤러리 저장 실패: 화면 없음)"
            } else ""
            val baseResult = bridge.delegateTask(task = taskDesc, toolName = callName, includeFrame = includeFrame)
            val result = if (galleryNote.isEmpty()) baseResult else when (baseResult) {
                is ToolResult.Success -> ToolResult.Success(baseResult.result + galleryNote)
                is ToolResult.Failure -> baseResult
            }

            if (!coroutineContext[Job]!!.isCancelled) {
                Log.d(TAG, "Result for $callName (id: $callId): $result")

                when (result) {
                    is ToolResult.Success -> consecutiveFailures = 0
                    is ToolResult.Failure -> consecutiveFailures++
                }

                val response = buildToolResponse(callId, callName, result)
                sendResponse(response)
            } else {
                Log.d(TAG, "Task $callId was cancelled, skipping response")
            }

          } catch (e: Exception) {
            // 응답을 안 보내면 Gemini가 BLOCKING 대기에 걸려 세션이 튕긴다.
            Log.e(TAG, "Tool call failed: ${e.message}")
            consecutiveFailures++
            if (!coroutineContext[Job]!!.isCancelled) {
                sendResponse(buildToolResponse(callId, callName,
                    ToolResult.Failure("도구 실행 중 오류가 났습니다. 대표님께 짧게 알리고 다시 시도하겠다고 하세요.")))
            }
          } finally {
            inFlightJobs.remove(callId)
          }
        }

        inFlightJobs[callId] = job
    }

    fun cancelToolCalls(ids: List<String>) {
        for (id in ids) {
            inFlightJobs[id]?.let { job ->
                Log.d(TAG, "Cancelling in-flight call: $id")
                job.cancel()
                inFlightJobs.remove(id)
            }
        }
        bridge.setToolCallStatus(ToolCallStatus.Cancelled(ids.firstOrNull() ?: "unknown"))
    }

    fun cancelAll() {
        for ((id, job) in inFlightJobs) {
            Log.d(TAG, "Cancelling in-flight call: $id")
            job.cancel()
        }
        inFlightJobs.clear()
        consecutiveFailures = 0
    }

    private fun buildToolResponse(
        callId: String,
        name: String,
        result: ToolResult
    ): JSONObject {
        return JSONObject().apply {
            put("toolResponse", JSONObject().apply {
                put("functionResponses", JSONArray().put(JSONObject().apply {
                    put("id", callId)
                    put("name", name)
                    put("response", when (result) {
                        is ToolResult.Success -> JSONObject().put("result", result.result.take(2000))
                        is ToolResult.Failure -> result.toJSON()
                    })
                }))
            })
        }
    }
}
