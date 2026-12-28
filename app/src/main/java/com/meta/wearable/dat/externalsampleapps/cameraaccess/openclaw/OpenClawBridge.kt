package com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw

import android.util.Log
import com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini.GeminiConfig
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class OpenClawBridge {
    companion object {
        private const val TAG = "OpenClawBridge"
        private const val MAX_HISTORY_TURNS = 10
    }

    private val _lastToolCallStatus = MutableStateFlow<ToolCallStatus>(ToolCallStatus.Idle)
    val lastToolCallStatus: StateFlow<ToolCallStatus> = _lastToolCallStatus.asStateFlow()

    private val _connectionState = MutableStateFlow<OpenClawConnectionState>(OpenClawConnectionState.NotConfigured)
    val connectionState: StateFlow<OpenClawConnectionState> = _connectionState.asStateFlow()

    fun setToolCallStatus(status: ToolCallStatus) {
        _lastToolCallStatus.value = status
    }

    private val client = OkHttpClient.Builder()
        .readTimeout(120, TimeUnit.SECONDS)
        .connectTimeout(10, TimeUnit.SECONDS)
        .build()

    private val pingClient = OkHttpClient.Builder()
        .readTimeout(5, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .build()

    private var sessionKey: String = "agent:main:glass"
    private val conversationHistory = mutableListOf<JSONObject>()

    suspend fun checkConnection() = withContext(Dispatchers.IO) {
        if (!GeminiConfig.isOpenClawConfigured) {
            _connectionState.value = OpenClawConnectionState.NotConfigured
            return@withContext
        }
        _connectionState.value = OpenClawConnectionState.Checking

        val url = "${GeminiConfig.openClawHost}:${GeminiConfig.openClawPort}/v1/chat/completions"
        try {
            val request = Request.Builder()
                .url(url)
                .get()
                .addHeader("Authorization", "Bearer ${GeminiConfig.openClawGatewayToken}")
                .addHeader("x-openclaw-message-channel", "glass")
                .build()

            val response = pingClient.newCall(request).execute()
            val code = response.code
            response.close()

            if (code in 200..299) {
                _connectionState.value = OpenClawConnectionState.Connected
                Log.d(TAG, "Gateway reachable (HTTP $code)")
            } else {
                _connectionState.value = OpenClawConnectionState.Unreachable("Unexpected response")
            }
        } catch (e: Exception) {
            _connectionState.value = OpenClawConnectionState.Unreachable(e.message ?: "Unknown error")
            Log.d(TAG, "Gateway unreachable: ${e.message}")
        }
    }

    // 세션 시작 전 서버 영구 기억을 받아 캐시에 넣는다(세션 만료 기억 유지).
    // EV 요강: GET /v1/last-summary 우선, 실패 시 /brain/memory 폴백.
    suspend fun fetchMemory() = withContext(Dispatchers.IO) {
        val base = "${GeminiConfig.openClawHost}:${GeminiConfig.openClawPort}"
        val urls = listOf(
            "$base/v1/last-summary?session_key=$sessionKey",
            "$base/brain/memory"
        )
        for (url in urls) {
            try {
                val request = Request.Builder().url(url).get()
                    .addHeader("Authorization", "Bearer ${GeminiConfig.openClawGatewayToken}").build()
                pingClient.newCall(request).execute().use { response ->
                    val body = response.body?.string() ?: ""
                    if (response.code !in 200..299) return@use
                    val json = JSONObject(body)
                    val sb = StringBuilder()
                    val summary = json.optString("summary")
                    if (summary.isNotBlank()) sb.append("[요약] ").append(summary.take(2000)).append("\n")
                    val arr = json.optJSONArray("recent") ?: json.optJSONArray("memory") ?: json.optJSONArray("turns")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            sb.append(if (o.optString("role") == "user") "대표님: " else "에이전트: ")
                            sb.append(o.optString("content").take(300)).append("\n")
                        }
                    }
                    if (sb.isNotBlank()) {
                        com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.cachedMemory = sb.toString()
                        Log.d(TAG, "Memory loaded from $url")
                        return@withContext
                    }
                }
            } catch (e: Exception) { Log.d(TAG, "Memory fetch failed $url: ${e.message}") }
        }
    }

    fun resetSession() {
        conversationHistory.clear()
        Log.d(TAG, "Session reset (key retained: $sessionKey)")
    }

    suspend fun delegateTask(
        task: String,
        toolName: String = "execute",
        includeFrame: Boolean = false
    ): ToolResult = withContext(Dispatchers.IO) {
        _lastToolCallStatus.value = ToolCallStatus.Executing(toolName)
        // 베타 후보 5: 작업 이어받기 기록(폰 설정 화면에서 확인)
        val recordId = com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.addTaskRecord(task, "진행 중")

        val url = "${GeminiConfig.openClawHost}:${GeminiConfig.openClawPort}/v1/chat/completions"

        // Append user message (vision content array when frame attached)
        val frameB64 = if (includeFrame) LatestFrame.jpegBase64() else null
        val frameNote = if (includeFrame && frameB64 == null) " (주의: 지금 안경 화면 프레임이 없어 글만 보냈습니다. 활성 안경이 잡히지 않은 상태라고 대표님께 알리세요.)" else ""
        // 기록에는 글만 남긴다. 이미지는 이번 요청에만 붙인다.
        conversationHistory.add(JSONObject().apply {
            put("role", "user")
            put("content", task)
        })

        // Trim history
        if (conversationHistory.size > MAX_HISTORY_TURNS * 2) {
            val trimmed = conversationHistory.takeLast(MAX_HISTORY_TURNS * 2)
            conversationHistory.clear()
            conversationHistory.addAll(trimmed)
        }

        Log.d(TAG, "Sending ${conversationHistory.size} messages in conversation")

        try {
            val messagesArray = JSONArray()
            for ((idx, msg) in conversationHistory.withIndex()) {
                if (frameB64 != null && idx == conversationHistory.lastIndex) {
                    messagesArray.put(JSONObject().apply {
                        put("role", "user")
                        put("content", JSONArray()
                            .put(JSONObject().apply { put("type", "text"); put("text", task) })
                            .put(JSONObject().apply {
                                put("type", "image_url")
                                put("image_url", JSONObject().apply { put("url", "data:image/jpeg;base64,$frameB64") })
                            }))
                    })
                } else {
                    messagesArray.put(msg)
                }
            }

            val body = JSONObject().apply {
                put("model", com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.agent)
                put("messages", messagesArray)
                put("stream", false)
            }

            val request = Request.Builder()
                .url(url)
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .addHeader("Authorization", "Bearer ${GeminiConfig.openClawGatewayToken}")
                .addHeader("Content-Type", "application/json")
                .addHeader("x-openclaw-session-key", sessionKey)
                .addHeader("x-openclaw-target", when (com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.agent) {
                    "ev" -> "ev"; "gemini" -> "meta"; else -> "muse"
                })
                .addHeader("x-openclaw-message-channel", "glass")
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string() ?: ""
            val statusCode = response.code
            response.close()

            if (statusCode !in 200..299) {
                Log.d(TAG, "Chat failed: HTTP $statusCode - ${responseBody.take(200)}")
                _lastToolCallStatus.value = ToolCallStatus.Failed(toolName, "HTTP $statusCode")
                com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.updateTaskRecord(recordId, "실패")
                com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.reducedMode = true
                return@withContext ToolResult.Failure("서버가 HTTP $statusCode 로 답했습니다. 네트워크 문제가 아니라 서버 응답 문제라고 대표님께 한국어로 짧게 알리세요.")
            }

            val json = JSONObject(responseBody)
            val choices = json.optJSONArray("choices")
            val content = choices?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")

            if (!content.isNullOrEmpty()) {
                conversationHistory.add(JSONObject().apply {
                    put("role", "assistant")
                    put("content", content)
                })
                Log.d(TAG, "Agent result: ${content.take(200)}")
                _lastToolCallStatus.value = ToolCallStatus.Completed(toolName)
                com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.updateTaskRecord(recordId, "완료")
                com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.reducedMode = false
                val label = when (com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.agent) {
                    "ev" -> "[EV] "; "gemini" -> "[메타] "; else -> "[뮤즈] "
                }
                return@withContext ToolResult.Success((if (content.startsWith("[")) content else label + content) + frameNote)
            }

            conversationHistory.add(JSONObject().apply {
                put("role", "assistant")
                put("content", responseBody)
            })
            Log.d(TAG, "Agent raw: ${responseBody.take(200)}")
            _lastToolCallStatus.value = ToolCallStatus.Completed(toolName)
            com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.updateTaskRecord(recordId, "완료")
            com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.reducedMode = false
            return@withContext ToolResult.Success(responseBody)
        } catch (e: Exception) {
            Log.e(TAG, "Agent error: ${e.message}")
            _lastToolCallStatus.value = ToolCallStatus.Failed(toolName, e.message ?: "Unknown")
            com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.updateTaskRecord(recordId, "실패")
            com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager.reducedMode = true
            return@withContext ToolResult.Failure("서버 연결에 실패했습니다(${e.javaClass.simpleName}). 폰 인터넷과 안경 착용 상태를 확인해 달라고 대표님께 한국어로 짧게 알리세요.")
        }
    }

}
