package com.meta.wearable.dat.externalsampleapps.cameraaccess.ui

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.meta.wearable.dat.externalsampleapps.cameraaccess.settings.SettingsManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var geminiAPIKey by remember { mutableStateOf(SettingsManager.geminiAPIKey) }
    var systemPrompt by remember { mutableStateOf(SettingsManager.geminiSystemPrompt) }
    var openClawHost by remember { mutableStateOf(SettingsManager.openClawHost) }
    var openClawPort by remember { mutableStateOf(SettingsManager.openClawPort.toString()) }
    var openClawHookToken by remember { mutableStateOf(SettingsManager.openClawHookToken) }
    var openClawGatewayToken by remember { mutableStateOf(SettingsManager.openClawGatewayToken) }
    var webrtcSignalingURL by remember { mutableStateOf(SettingsManager.webrtcSignalingURL) }
    var videoStreamingEnabled by remember { mutableStateOf(SettingsManager.videoStreamingEnabled) }
    var proactiveNotificationsEnabled by remember { mutableStateOf(SettingsManager.proactiveNotificationsEnabled) }
    var showResetDialog by remember { mutableStateOf(false) }
    var agent by remember { mutableStateOf(SettingsManager.agent) }
    // 베타 반영 후보 상태
    val context = LocalContext.current
    var betaRefresh by remember { mutableStateOf(0) }
    var learningAgent by remember { mutableStateOf<String?>(null) }
    var followUpEnabled by remember { mutableStateOf(SettingsManager.followUpEnabled) }
    var assistantMode by remember { mutableStateOf(SettingsManager.assistantMode) }
    var reducedMode by remember { mutableStateOf(SettingsManager.reducedMode) }
    var locationEnabled by remember { mutableStateOf(SettingsManager.locationEnabled) }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        locationEnabled = granted
        SettingsManager.locationEnabled = granted
        Toast.makeText(context, if (granted) "위치 사용을 켰습니다. 좌표는 저장하지 않습니다." else "위치 권한이 없어 켜지 못했습니다.", Toast.LENGTH_LONG).show()
    }
    fun learnWake(agentId: String, phrase: String) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Toast.makeText(context, "폰 음성인식을 쓸 수 없습니다.", Toast.LENGTH_LONG).show(); return
        }
        learningAgent = agentId
        Toast.makeText(context, "\"$phrase\"라고 말씀해 주세요.", Toast.LENGTH_LONG).show()
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onError(error: Int) {
                learningAgent = null; try { sr.destroy() } catch (e: Exception) {}
                Toast.makeText(context, "잘 못 들었습니다. 다시 눌러 말씀해 주세요.", Toast.LENGTH_LONG).show()
            }
            override fun onResults(results: Bundle?) {
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                learningAgent = null; try { sr.destroy() } catch (e: Exception) {}
                if (heard.isBlank()) { Toast.makeText(context, "잘 못 들었습니다.", Toast.LENGTH_LONG).show(); return }
                val count = SettingsManager.recordWakeLearning(agentId, heard)
                betaRefresh++
                Toast.makeText(context, "\"$heard\"로 들려 저장했습니다. $count/3회", Toast.LENGTH_LONG).show()
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try { sr.startListening(intent) } catch (e: Exception) {
            learningAgent = null
            Toast.makeText(context, "음성인식을 시작하지 못했습니다. 마이크 권한을 확인해 주세요.", Toast.LENGTH_LONG).show()
        }
    }

    fun save() {
        SettingsManager.geminiAPIKey = geminiAPIKey.trim()
        SettingsManager.geminiSystemPrompt = systemPrompt.trim()
        SettingsManager.openClawHost = openClawHost.trim()
        openClawPort.trim().toIntOrNull()?.let { SettingsManager.openClawPort = it }
        SettingsManager.openClawHookToken = openClawHookToken.trim()
        SettingsManager.openClawGatewayToken = openClawGatewayToken.trim()
        SettingsManager.webrtcSignalingURL = webrtcSignalingURL.trim()
        SettingsManager.videoStreamingEnabled = videoStreamingEnabled
        SettingsManager.proactiveNotificationsEnabled = proactiveNotificationsEnabled
        SettingsManager.agent = agent
    }

    fun reload() {
        geminiAPIKey = SettingsManager.geminiAPIKey
        systemPrompt = SettingsManager.geminiSystemPrompt
        openClawHost = SettingsManager.openClawHost
        openClawPort = SettingsManager.openClawPort.toString()
        openClawHookToken = SettingsManager.openClawHookToken
        openClawGatewayToken = SettingsManager.openClawGatewayToken
        webrtcSignalingURL = SettingsManager.webrtcSignalingURL
        videoStreamingEnabled = SettingsManager.videoStreamingEnabled
        proactiveNotificationsEnabled = SettingsManager.proactiveNotificationsEnabled
    }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Settings") },
            navigationIcon = {
                IconButton(onClick = {
                    save()
                    onBack()
                }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {

            // ===== 메타 뮤즈 베타 반영 후보 (추천 순서대로) =====
            SectionHeader("베타 반영 1 · 이름 발음 학습")
            Text("각 이름을 3번씩 말해 주세요. 들린 표기를 저장해 다음 세션부터 그 발음도 호출로 알아듣습니다.", style = MaterialTheme.typography.bodySmall)
            listOf("muse" to "하이 뮤즈", "ev" to "하이 EV", "gemini" to "하이 제미나이").forEach { (id, phrase) ->
                val count = if (betaRefresh >= 0) SettingsManager.wakeLearnCount(id) else 0
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("$phrase · $count/3회" + if (count >= 3) " 완료" else "", style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = { learnWake(id, phrase) }, enabled = learningAgent == null) {
                        Text(if (learningAgent == id) "듣는 중…" else "말하기")
                    }
                }
            }

            SectionHeader("베타 반영 2 · 답 뒤 8초 후속 듣기")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("호출어 없이 이어 말하기", style = MaterialTheme.typography.bodyLarge)
                    Text("답한 뒤 8초 동안 화면에 남은 시간을 표시합니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = followUpEnabled, onCheckedChange = { followUpEnabled = it; SettingsManager.followUpEnabled = it })
            }

            SectionHeader("베타 반영 3 · 안 되는 것 먼저 표시")
            Text("공식 뮤즈 베타는 미국·영어 대상이라 이 폰에서는 켜지지 않습니다. 연속 라이브 AI와 하이 뮤즈 호출 가로채기는 안 됩니다. EV·제미나이 응답 회수는 연결 전입니다. 같은 화면 1장 첨부, 검색·메모·화면 저장, 세션 기억은 됩니다.", style = MaterialTheme.typography.bodySmall)

            SectionHeader("베타 반영 4 · 비서 전환")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("muse" to "뮤즈(이 앱)", "meta" to "메타 AI").forEach { (id, label) ->
                    if (assistantMode == id) Button(onClick = { assistantMode = id; SettingsManager.assistantMode = id }) { Text(label) }
                    else OutlinedButton(onClick = { assistantMode = id; SettingsManager.assistantMode = id }) { Text(label) }
                }
            }
            Text("비서는 한 번에 하나만 켜집니다. 메타 AI로 실제 전환은 메타 AI 앱 설정에서 해야 하며, 이 표시는 구성 화면 상태와 안내에만 반영됩니다.", style = MaterialTheme.typography.bodySmall)

            SectionHeader("베타 반영 5·6 · 작업 이어받기 · 오활성 삭제")
            val records = if (betaRefresh >= 0) SettingsManager.taskRecords() else emptyList()
            if (records.isEmpty()) {
                Text("아직 기록된 작업이 없습니다. 안경으로 지시하면 여기에 진행·완료가 남습니다.", style = MaterialTheme.typography.bodySmall)
            } else {
                records.take(10).forEach { r ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text("${r.status} · ${r.task}", style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!r.falseActivation) TextButton(onClick = { SettingsManager.markFalseActivation(r.id); betaRefresh++ }) { Text("오활성 표시") }
                            TextButton(onClick = { SettingsManager.deleteTaskRecord(r.id); betaRefresh++ }) { Text("삭제", color = Color.Red) }
                        }
                    }
                }
            }
            Text("잘못 들은 지시는 오활성으로 표시한 뒤 삭제할 수 있습니다. 서버 기록 삭제까지는 아닙니다.", style = MaterialTheme.typography.bodySmall)

            SectionHeader("베타 반영 7 · 한도 시 축소 모드")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("축소 모드", style = MaterialTheme.typography.bodyLarge)
                    Text("서버·한도 실패 시 자동으로 켜지고, 성공하면 꺼집니다. 사진 저장과 기본 안내는 계속 됩니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = reducedMode, onCheckedChange = { reducedMode = it; SettingsManager.reducedMode = it })
            }

            SectionHeader("베타 반영 8 · 위치 답변·삭제")
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("위치 사용", style = MaterialTheme.typography.bodyLarge)
                    Text("켜도 좌표는 저장하지 않습니다. 정확한 위치는 붙지 않아 동네를 물어봅니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = locationEnabled, onCheckedChange = { on ->
                    if (on) locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    else { locationEnabled = false; SettingsManager.clearLocationConsent() }
                })
            }
            TextButton(onClick = { locationEnabled = false; SettingsManager.clearLocationConsent(); Toast.makeText(context, "위치 동의를 지웠습니다.", Toast.LENGTH_SHORT).show() }) {
                Text("위치 동의 삭제", color = Color.Red)
            }

            SectionHeader("레딧 2순위 벤치마크 · 문장 스트리밍 · 폰 승인")
            Text("답은 문장 단위로 바로 말하기 시작합니다. 삭제·결제·발송 같은 부작용 지시는 폰에서 승인이라고 말하기 전에는 실행하지 않습니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionHeader("호출 에이전트 (하이 EV · 하이 뮤즈 · 하이 제미나이)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("muse" to "뮤즈 팀장", "ev" to "EV 비서실장", "gemini" to "제미나이").forEach { (id, label) ->
                    if (agent == id) Button(onClick = { agent = id; SettingsManager.agent = id }) { Text(label) }
                    else OutlinedButton(onClick = { agent = id; SettingsManager.agent = id }) { Text(label) }
                }
            }
            Text("선택한 에이전트에게 지시가 전달됩니다. 말로 하이 EV, 하이 뮤즈, 하이 제미나이로 불러도 바뀝니다.", style = MaterialTheme.typography.bodySmall)

            // Gemini section
            SectionHeader("Gemini API")
            MonoTextField(
                value = geminiAPIKey,
                onValueChange = { geminiAPIKey = it },
                label = "API Key",
                placeholder = "Enter Gemini API key",
            )

            SectionHeader("System Prompt")
            OutlinedTextField(
                value = systemPrompt,
                onValueChange = { systemPrompt = it },
                label = { Text("System prompt") },
                modifier = Modifier.fillMaxWidth().height(200.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            )

            // OpenClaw section
            SectionHeader("OpenClaw")
            MonoTextField(
                value = openClawHost,
                onValueChange = { openClawHost = it },
                label = "Host",
                placeholder = "http://your-mac.local",
                keyboardType = KeyboardType.Uri,
            )
            MonoTextField(
                value = openClawPort,
                onValueChange = { openClawPort = it },
                label = "Port",
                placeholder = "18789",
                keyboardType = KeyboardType.Number,
            )
            MonoTextField(
                value = openClawHookToken,
                onValueChange = { openClawHookToken = it },
                label = "Hook Token",
                placeholder = "Hook token",
            )
            MonoTextField(
                value = openClawGatewayToken,
                onValueChange = { openClawGatewayToken = it },
                label = "Gateway Token",
                placeholder = "Gateway auth token",
            )

            // WebRTC section
            SectionHeader("WebRTC")
            MonoTextField(
                value = webrtcSignalingURL,
                onValueChange = { webrtcSignalingURL = it },
                label = "Signaling URL",
                placeholder = "wss://your-server.example.com",
                keyboardType = KeyboardType.Uri,
            )

            // Video
            SectionHeader("Video")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column {
                    Text("Video Streaming", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Disable to save battery. Audio remains active.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = videoStreamingEnabled,
                    onCheckedChange = { videoStreamingEnabled = it },
                )
            }

            // Notifications
            SectionHeader("Notifications")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                Column {
                    Text("Proactive Notifications", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Receive updates from OpenClaw spoken through glasses.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = proactiveNotificationsEnabled,
                    onCheckedChange = { proactiveNotificationsEnabled = it },
                )
            }

            // Reset
            TextButton(onClick = { showResetDialog = true }) {
                Text("Reset to Defaults", color = Color.Red)
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Settings") },
            text = { Text("This will reset all settings to the values built into the app.") },
            confirmButton = {
                TextButton(onClick = {
                    SettingsManager.resetAll()
                    reload()
                    showResetDialog = false
                }) {
                    Text("Reset", color = Color.Red)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun MonoTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}
