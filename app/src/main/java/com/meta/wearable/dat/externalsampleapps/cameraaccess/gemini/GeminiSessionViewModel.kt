package com.meta.wearable.dat.externalsampleapps.cameraaccess.gemini

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.LatestFrame
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.OpenClawBridge
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.OpenClawEventClient
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.OpenClawConnectionState
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolCallRouter
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolCallStatus
import com.meta.wearable.dat.externalsampleapps.cameraaccess.openclaw.ToolResult
import java.util.Locale
import com.meta.wearable.dat.externalsampleapps.cameraaccess.stream.StreamingMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class GeminiUiState(
    val isGeminiActive: Boolean = false,
    val connectionState: GeminiConnectionState = GeminiConnectionState.Disconnected,
    val isModelSpeaking: Boolean = false,
    val errorMessage: String? = null,
    val userTranscript: String = "",
    val aiTranscript: String = "",
    val toolCallStatus: ToolCallStatus = ToolCallStatus.Idle,
    val followUpSecondsLeft: Int = 0,
    val openClawConnectionState: OpenClawConnectionState = OpenClawConnectionState.NotConfigured,
)

class GeminiSessionViewModel : ViewModel() {
    companion object {
        private const val TAG = "GeminiSessionVM"
    }

    private val _uiState = MutableStateFlow(GeminiUiState())
    val uiState: StateFlow<GeminiUiState> = _uiState.asStateFlow()

    private val geminiService = GeminiLiveService()
    private val openClawBridge = OpenClawBridge()
    private var toolCallRouter: ToolCallRouter? = null
    private val audioManager = AudioManager()
    private val eventClient = OpenClawEventClient()
    private var lastVideoFrameTime: Long = 0
    private var stateObservationJob: Job? = null
    // 1.5: 제미나이 키가 없어도 뮤즈가 되게 하는 다이렉트 음성 모드(폰 음성인식+음성합성→S22 뮤즈 두뇌)
    private var fallbackActive = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var fallbackBusy = false
    private var followUpJob: Job? = null
    // 레딧 2순위 벤치마크: 부작용 있는 지시는 폰 승인(음성 "승인") 전 실행하지 않는다.
    private var pendingApprovalTask: String? = null
    private var pendingUtterances = 0

    // 베타 후보 2: 답 뒤 8초 후속 듣기 창 표시(호출어 없이 이어 말하기)
    private fun startFollowUpWindow() {
        followUpJob?.cancel()
        if (!SettingsManager.followUpEnabled) { _uiState.value = _uiState.value.copy(followUpSecondsLeft = 0); return }
        followUpJob = viewModelScope.launch {
            for (left in SettingsManager.followUpSeconds downTo 1) {
                _uiState.value = _uiState.value.copy(followUpSecondsLeft = left)
                delay(1000)
            }
            _uiState.value = _uiState.value.copy(followUpSecondsLeft = 0)
        }
    }

    var streamingMode: StreamingMode = StreamingMode.GLASSES

    fun startSession() {
        if (_uiState.value.isGeminiActive) return

        if (!GeminiConfig.isConfigured) {
            // 키 자리표시자면 세션을 막지 않는다. 뮤즈 다이렉트 음성 모드로 바로 시작한다.
            startFallbackSession()
            return
        }

        _uiState.value = _uiState.value.copy(isGeminiActive = true)

        // Wire audio callbacks
        audioManager.onAudioCaptured = lambda@{ data ->
            // Phone mode: mute mic while model speaks to prevent echo
            if (streamingMode == StreamingMode.PHONE && geminiService.isModelSpeaking.value) return@lambda
            geminiService.sendAudio(data)
        }

        geminiService.onAudioReceived = { data ->
            audioManager.playAudio(data)
        }

        geminiService.onInterrupted = {
            audioManager.stopPlayback()
        }

        geminiService.onTurnComplete = {
            _uiState.value = _uiState.value.copy(userTranscript = "")
            startFollowUpWindow()
        }

        geminiService.onInputTranscription = { text ->
            _uiState.value = _uiState.value.copy(
                userTranscript = _uiState.value.userTranscript + text,
                aiTranscript = ""
            )
        }

        geminiService.onOutputTranscription = { text ->
            _uiState.value = _uiState.value.copy(
                aiTranscript = _uiState.value.aiTranscript + text
            )
        }

        geminiService.onDisconnected = { reason ->
            if (_uiState.value.isGeminiActive) {
                stopSession()
                _uiState.value = _uiState.value.copy(
                    errorMessage = "Connection lost: ${reason ?: "Unknown error"}"
                )
            }
        }

        // Check OpenClaw and start session
        viewModelScope.launch {
            openClawBridge.checkConnection()
            openClawBridge.resetSession()

            // Wire tool call handling
            toolCallRouter = ToolCallRouter(openClawBridge, viewModelScope, SettingsManager.appContext)

            geminiService.onToolCall = { toolCall ->
                for (call in toolCall.functionCalls) {
                    toolCallRouter?.handleToolCall(call) { response ->
                        geminiService.sendToolResponse(response)
                    }
                }
            }

            geminiService.onToolCallCancellation = { cancellation ->
                toolCallRouter?.cancelToolCalls(cancellation.ids)
            }

            // Observe service state
            stateObservationJob = viewModelScope.launch {
                while (isActive) {
                    delay(100)
                    _uiState.value = _uiState.value.copy(
                        connectionState = geminiService.connectionState.value,
                        isModelSpeaking = geminiService.isModelSpeaking.value,
                        toolCallStatus = openClawBridge.lastToolCallStatus.value,
                        openClawConnectionState = openClawBridge.connectionState.value,
                    )
                    val st = _uiState.value
                    if (st.isGeminiActive && st.connectionState == GeminiConnectionState.Ready
                        && !st.isModelSpeaking && !st.toolCallStatus.isActive) {
                        val next = synchronized(pendingNotifications) {
                            if (pendingNotifications.isEmpty()) null else pendingNotifications.removeFirst()
                        }
                        if (next != null) geminiService.sendTextMessage(next)
                    }
                }
            }

            // 세션 만료 기억 유지: 연결 전에 서버 기억을 먼저 불러온다.
            viewModelScope.launch { openClawBridge.fetchMemory() }
            // Connect to Gemini
            geminiService.connect { setupOk ->
                if (!setupOk) {
                    val msg = when (val state = geminiService.connectionState.value) {
                        is GeminiConnectionState.Error -> state.message
                        else -> "Failed to connect to Gemini"
                    }
                    _uiState.value = _uiState.value.copy(errorMessage = msg)
                    geminiService.disconnect()
                    stateObservationJob?.cancel()
                    _uiState.value = _uiState.value.copy(
                        isGeminiActive = false,
                        connectionState = GeminiConnectionState.Disconnected
                    )
                    return@connect
                }

                // Start mic capture
                try {
                    audioManager.startCapture()
                } catch (e: Exception) {
                    _uiState.value = _uiState.value.copy(
                        errorMessage = "Mic capture failed: ${e.message}"
                    )
                    geminiService.disconnect()
                    stateObservationJob?.cancel()
                    _uiState.value = _uiState.value.copy(
                        isGeminiActive = false,
                        connectionState = GeminiConnectionState.Disconnected
                    )
                }

                // Connect to OpenClaw event stream for proactive notifications
                if (SettingsManager.proactiveNotificationsEnabled) {
                    eventClient.onNotification = { text ->
                        // 말하는 중이거나 도구 실행 중이면 끼어들지 않고 미룬다.
                        // 끼어들면 목소리가 바뀐 것처럼 들리고 세션이 튕긴다.
                        val state = _uiState.value
                        if (state.isGeminiActive && state.connectionState == GeminiConnectionState.Ready
                            && !state.isModelSpeaking && !state.toolCallStatus.isActive) {
                            geminiService.sendTextMessage(text)
                        } else if (state.isGeminiActive) {
                            synchronized(pendingNotifications) { pendingNotifications.addLast(text) }
                        }
                    }
                    eventClient.connect()
                }
            }
        }
    }


    private fun startFallbackSession() {
        fallbackActive = true
        _uiState.value = _uiState.value.copy(
            isGeminiActive = true,
            connectionState = GeminiConnectionState.Ready,
            errorMessage = null,
            aiTranscript = "[뮤즈] 연결됨"
        )
        viewModelScope.launch {
            openClawBridge.checkConnection()
            openClawBridge.resetSession()
            openClawBridge.fetchMemory()
            _uiState.value = _uiState.value.copy(openClawConnectionState = openClawBridge.connectionState.value)
        }
        val ctx = SettingsManager.appContext
        tts = TextToSpeech(ctx) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.KOREAN
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) {
                        // 문장 단위 스트리밍: 마지막 문장이 끝날 때만 다시 듣는다.
                        pendingUtterances = (pendingUtterances - 1).coerceAtLeast(0)
                        if (fallbackActive && pendingUtterances == 0) { startFollowUpWindow(); viewModelScope.launch { listenOnce() } }
                    }
                    @Deprecated("deprecated") override fun onError(id: String?) { if (fallbackActive) viewModelScope.launch { listenOnce() } }
                })
                // 연결 멘트 없음(대표님 지시 2026-12-20): 바로 듣기 시작한다.
                viewModelScope.launch { listenOnce() }
            } else if (fallbackActive) {
                viewModelScope.launch { listenOnce() }
            }
        }
        if (SettingsManager.proactiveNotificationsEnabled) {
            eventClient.onNotification = { text ->
                if (fallbackActive && !fallbackBusy) speakFallback(text)
                else if (fallbackActive) synchronized(pendingNotifications) { pendingNotifications.addLast(text) }
            }
            eventClient.connect()
        }
    }

    private fun speakFallback(text: String) {
        val clean = text.replace(Regex("^\\[(뮤즈|EV|메타)]\\s*"), "").take(1200)
        _uiState.value = _uiState.value.copy(aiTranscript = text, isModelSpeaking = true)
        if (ttsReady) {
            // 레딧 2순위 벤치마크: 답을 문장 단위로 쪼개 큐에 넣어 첫 문장부터 바로 말한다.
            val sentences = clean.split(Regex("(?<=[.!?。])\\s+|\\n+"))
                .map { it.trim() }.filter { it.isNotBlank() }
                .ifEmpty { listOf(clean) }
            pendingUtterances = sentences.size
            sentences.forEachIndexed { i, s ->
                tts?.speak(s, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "muse-direct-$i")
            }
        } else if (fallbackActive) {
            viewModelScope.launch { delay(300); listenOnce() }
        }
    }

    private fun listenOnce() {
        if (!fallbackActive || fallbackBusy) return
        _uiState.value = _uiState.value.copy(isModelSpeaking = false, connectionState = GeminiConnectionState.Ready)
        val ctx = SettingsManager.appContext
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            _uiState.value = _uiState.value.copy(errorMessage = "폰 음성인식을 쓸 수 없습니다. 설정에서 제미나이 키를 넣거나 음성인식 서비스를 켜 주세요.")
            return
        }
        try { speechRecognizer?.destroy() } catch (e: Exception) {}
        val sr = SpeechRecognizer.createSpeechRecognizer(ctx)
        speechRecognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {
                val txt = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!txt.isNullOrBlank()) _uiState.value = _uiState.value.copy(userTranscript = txt)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                if (!fallbackActive || fallbackBusy) return
                // 무음·일시 오류는 끊지 않고 다시 듣는다. 권한 오류만 안내한다.
                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                    _uiState.value = _uiState.value.copy(errorMessage = "마이크 권한이 필요합니다. 앱 권한에서 마이크를 허용해 주세요.")
                } else {
                    viewModelScope.launch { delay(600); listenOnce() }
                }
            }
            override fun onResults(results: Bundle?) {
                val txt = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                if (txt.isBlank()) { viewModelScope.launch { delay(300); listenOnce() }; return }
                handleFallbackUtterance(txt)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try { sr.startListening(intent) } catch (e: Exception) {
            Log.e(TAG, "STT start failed: ${e.message}")
            viewModelScope.launch { delay(800); listenOnce() }
        }
    }

    private fun handleFallbackUtterance(raw: String) {
        followUpJob?.cancel(); _uiState.value = _uiState.value.copy(followUpSecondsLeft = 0)
        // 하이 뮤즈 / 하이 EV / 하이 제미나이(메타) 호출 라우팅
        val lower = raw.replace(" ", "")
        when {
            lower.contains("하이EV") || lower.contains("하이이브") || lower.contains("하이에비") -> SettingsManager.agent = "ev"
            lower.contains("하이제미나이") || lower.contains("하이메타") -> SettingsManager.agent = "gemini"
            lower.contains("하이뮤즈") -> SettingsManager.agent = "muse"
        }
        var task = raw.replace(Regex("(?i)하이\\s*(뮤즈|EV|이브|에비|제미나이|메타)"), "").trim().ifBlank { raw }
        // 레딧 2순위 벤치마크: 폰 승인. 부작용 지시는 승인 전 실행하지 않는다.
        val pending = pendingApprovalTask
        if (pending != null) {
            pendingApprovalTask = null
            if (task.contains("취소") || task.contains("하지 마") || task.contains("하지마")) {
                _uiState.value = _uiState.value.copy(userTranscript = raw)
                speakFallback("취소했습니다.")
                return
            }
            if (task.contains("승인") || task.contains("진행")) {
                task = pending
            } else {
                pendingApprovalTask = pending
                _uiState.value = _uiState.value.copy(userTranscript = raw)
                speakFallback("승인해 주세요.")
                return
            }
        } else {
            val sideEffect = listOf("삭제", "결제", "구매", "송금", "보내줘", "보내 줘", "문자 보내", "전화 걸", "예약해", "투찰", "게시해", "올려줘")
                .any { task.contains(it) }
            if (sideEffect) {
                pendingApprovalTask = task
                _uiState.value = _uiState.value.copy(userTranscript = raw)
                speakFallback("승인해 주세요.")
                return
            }
        }
        _uiState.value = _uiState.value.copy(userTranscript = raw, aiTranscript = "찾아보겠습니다…")
        fallbackBusy = true
        viewModelScope.launch {
            val vision = listOf("보여", "화면", "뭐가", "저장", "메모", "사진").any { task.contains(it) }
            val result = openClawBridge.delegateTask(task, "execute", includeFrame = vision)
            fallbackBusy = false
            if (!fallbackActive) return@launch
            val reply = when (result) {
                is ToolResult.Success -> result.result
                is ToolResult.Failure -> "다시 말씀해 주세요."
            }
            val queued = synchronized(pendingNotifications) {
                if (pendingNotifications.isEmpty()) null else pendingNotifications.removeFirst()
            }
            speakFallback(if (queued != null) "$reply $queued" else reply)
        }
    }

    fun stopSession() {
        followUpJob?.cancel()
        fallbackActive = false
        fallbackBusy = false
        try { speechRecognizer?.destroy() } catch (e: Exception) {}
        speechRecognizer = null
        try { tts?.stop(); tts?.shutdown() } catch (e: Exception) {}
        tts = null; ttsReady = false
        eventClient.disconnect()
        toolCallRouter?.cancelAll()
        toolCallRouter = null
        audioManager.stopCapture()
        geminiService.disconnect()
        stateObservationJob?.cancel()
        stateObservationJob = null
        _uiState.value = GeminiUiState()
    }

    private val pendingNotifications = ArrayDeque<String>()

    fun sendVideoFrameIfThrottled(bitmap: Bitmap) {
        // 안경을 벗었거나 카메라가 꺼진 검은 프레임은 보내지 않는다.
        // 검은 화면을 계속 보내면 Gemini가 "검은 화면에 글자만 보인다"고 답한다.
        if (isBlackFrame(bitmap)) return
        LatestFrame.update(bitmap)
        if (!SettingsManager.videoStreamingEnabled) return
        if (!_uiState.value.isGeminiActive) return
        if (_uiState.value.connectionState != GeminiConnectionState.Ready) return
        val now = System.currentTimeMillis()
        if (now - lastVideoFrameTime < GeminiConfig.VIDEO_FRAME_INTERVAL_MS) return
        lastVideoFrameTime = now
        geminiService.sendVideoFrame(bitmap)
    }

    private fun isBlackFrame(b: Bitmap): Boolean {
        if (b.width < 8 || b.height < 8) return true
        val pts = listOf(0.5f to 0.5f, 0.25f to 0.25f, 0.75f to 0.25f, 0.25f to 0.75f, 0.75f to 0.75f)
        return pts.all { (fx, fy) ->
            val px = b.getPixel((b.width * fx).toInt(), (b.height * fy).toInt())
            val lum = (android.graphics.Color.red(px) * 3 +
                android.graphics.Color.green(px) * 6 +
                android.graphics.Color.blue(px)) / 10
            lum < 8
        }
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    override fun onCleared() {
        super.onCleared()
        stopSession()
    }
}
