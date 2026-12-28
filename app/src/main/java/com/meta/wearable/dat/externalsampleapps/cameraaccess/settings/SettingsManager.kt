package com.meta.wearable.dat.externalsampleapps.cameraaccess.settings

import android.content.Context
import android.content.SharedPreferences
import com.meta.wearable.dat.externalsampleapps.cameraaccess.Secrets
import org.json.JSONArray
import org.json.JSONObject

object SettingsManager {
    private const val PREFS_NAME = "visionclaw_settings"

    private lateinit var prefs: SharedPreferences
    lateinit var appContext: Context
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    var geminiAPIKey: String
        get() = prefs.getString("geminiAPIKey", null) ?: Secrets.geminiAPIKey
        set(value) = prefs.edit().putString("geminiAPIKey", value).apply()

    var geminiSystemPrompt: String
        get() {
            val stored = prefs.getString("geminiSystemPrompt", null) ?: return DEFAULT_SYSTEM_PROMPT + agentMemorySuffix()
            // 옛 저장 프롬프트에도 정체 고정을 덧붙인다(제미나이로 소개하는 문제).
            val base = if (stored.contains("제미나이 어시스턴트라고 소개하지")) stored
            else stored + "\n당신은 뮤즈입니다. 자신을 제미나이 어시스턴트라고 소개하지 마세요. 누가 누구냐고 물으면 뮤즈 비서실 팀장이라고 답하세요. 화면이 검거나 안 보이면 안 보인다고 솔직히 말하고, 안경을 펴서 착용해 달라고 안내하세요."
            return base + agentMemorySuffix()
        }
        set(value) = prefs.edit().putString("geminiSystemPrompt", value).apply()

    var openClawHost: String
        get() { val v = prefs.getString("openClawHost", null); return if (v.isNullOrEmpty() || v.contains("YOUR_") || v.contains(".local")) Secrets.openClawHost else v }
        set(value) = prefs.edit().putString("openClawHost", value).apply()

    var openClawPort: Int
        get() {
            val stored = prefs.getInt("openClawPort", 0)
            return if (stored == 0 || stored == 18789) Secrets.openClawPort else stored
        }
        set(value) = prefs.edit().putInt("openClawPort", value).apply()

    var openClawHookToken: String
        get() = prefs.getString("openClawHookToken", null) ?: Secrets.openClawHookToken
        set(value) = prefs.edit().putString("openClawHookToken", value).apply()

    var openClawGatewayToken: String
        get() { val v = prefs.getString("openClawGatewayToken", null); return if (v.isNullOrEmpty() || v.contains("YOUR_")) Secrets.openClawGatewayToken else v }
        set(value) = prefs.edit().putString("openClawGatewayToken", value).apply()

    var webrtcSignalingURL: String
        get() { val v = prefs.getString("webrtcSignalingURL", null); return if (v.isNullOrEmpty() || v.contains("YOUR_")) Secrets.webrtcSignalingURL else v }
        set(value) = prefs.edit().putString("webrtcSignalingURL", value).apply()

    // 호출 에이전트: muse(뮤즈 팀장 다이렉트) / ev(EV 비서실장) / gemini(제미나이)
    var agent: String
        get() = prefs.getString("agent", "muse") ?: "muse"
        set(value) = prefs.edit().putString("agent", value).apply()

    // 서버 영구 기억 캐시: 세션이 만료돼도 다음 세션 프롬프트에 이어 붙인다.
    var cachedMemory: String
        get() = prefs.getString("cachedMemory", "") ?: ""
        set(value) = prefs.edit().putString("cachedMemory", value.takeLast(6000)).apply()

    var videoStreamingEnabled: Boolean
        get() = prefs.getBoolean("videoStreamingEnabled", true)
        set(value) = prefs.edit().putBoolean("videoStreamingEnabled", value).apply()

    var proactiveNotificationsEnabled: Boolean
        get() = prefs.getBoolean("proactiveNotificationsEnabled", true)
        set(value) = prefs.edit().putBoolean("proactiveNotificationsEnabled", value).apply()


    // --- 메타 뮤즈 베타 반영 후보 (1.12, 추천 순서대로) ---
    // 1) 이름 발음 학습: 들린 표기를 저장해 프롬프트 라우팅에 반영한다.
    fun wakeLearnCount(agentId: String): Int = prefs.getInt("wakeCount_$agentId", 0)
    fun wakeVariants(agentId: String): List<String> =
        (prefs.getString("wakeVariants_$agentId", "") ?: "").split("|").filter { it.isNotBlank() }
    fun recordWakeLearning(agentId: String, heard: String): Int {
        val clean = heard.trim().take(40)
        val variants = (wakeVariants(agentId) + clean).distinct().takeLast(8)
        val count = wakeLearnCount(agentId) + 1
        prefs.edit().putInt("wakeCount_$agentId", count)
            .putString("wakeVariants_$agentId", variants.joinToString("|")).apply()
        return count
    }

    // 2) 답 뒤 8초 후속 듣기
    var followUpEnabled: Boolean
        get() = prefs.getBoolean("followUpEnabled", true)
        set(value) = prefs.edit().putBoolean("followUpEnabled", value).apply()
    val followUpSeconds: Int get() = 8

    // 4) 비서 전환: muse(이 앱) / meta(메타 AI 앱에서 전환 필요)
    var assistantMode: String
        get() = prefs.getString("assistantMode", "muse") ?: "muse"
        set(value) = prefs.edit().putString("assistantMode", value).apply()

    // 5) 작업 이어받기 + 6) 오활성 표시·삭제: 폰에 남는 작업 기록
    data class TaskRecord(val id: Long, val time: Long, val task: String, val status: String, val falseActivation: Boolean)
    fun taskRecords(): List<TaskRecord> {
        val arr = try { JSONArray(prefs.getString("taskRecords", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            TaskRecord(o.optLong("id"), o.optLong("time"), o.optString("task"), o.optString("status"), o.optBoolean("falseActivation"))
        }.sortedByDescending { it.time }
    }
    private fun saveTaskRecords(list: List<TaskRecord>) {
        val arr = JSONArray()
        list.take(30).forEach { r -> arr.put(JSONObject().apply {
            put("id", r.id); put("time", r.time); put("task", r.task); put("status", r.status); put("falseActivation", r.falseActivation)
        }) }
        prefs.edit().putString("taskRecords", arr.toString()).apply()
    }
    fun addTaskRecord(task: String, status: String): Long {
        val id = System.currentTimeMillis()
        saveTaskRecords(listOf(TaskRecord(id, id, task.take(200), status, false)) + taskRecords())
        return id
    }
    fun updateTaskRecord(id: Long, status: String) =
        saveTaskRecords(taskRecords().map { if (it.id == id) it.copy(status = status) else it })
    fun markFalseActivation(id: Long) =
        saveTaskRecords(taskRecords().map { if (it.id == id) it.copy(falseActivation = true, status = "오활성 표시됨") else it })
    fun deleteTaskRecord(id: Long) = saveTaskRecords(taskRecords().filter { it.id != id })

    // 7) 한도·서버 실패 시 축소 모드
    var reducedMode: Boolean
        get() = prefs.getBoolean("reducedMode", false)
        set(value) = prefs.edit().putBoolean("reducedMode", value).apply()

    // 8) 위치 사용 동의(좌표는 저장하지 않는다)
    var locationEnabled: Boolean
        get() = prefs.getBoolean("locationEnabled", false)
        set(value) = prefs.edit().putBoolean("locationEnabled", value).apply()
    fun clearLocationConsent() { locationEnabled = false }

    fun agentMemorySuffix(): String {
        val who = when (agent) {
            "ev" -> "지금 호출된 에이전트는 EV 비서실장입니다. execute 지시는 EV에게 전달됩니다."
            "gemini" -> "지금 호출된 에이전트는 제미나이입니다. execute 지시는 제미나이에게 전달됩니다."
            else -> "지금 호출된 에이전트는 뮤즈 비서실 팀장 본인입니다. execute 지시는 뮤즈에게 다이렉트로 전달됩니다."
        }
        val mem = cachedMemory
        val memPart = if (mem.isBlank()) "" else "\n\n[이전 대화 기억 - 세션이 바뀌어도 이어서 기억하세요]\n" + mem
        val learned = listOf("muse" to "하이 뮤즈", "ev" to "하이 EV", "gemini" to "하이 제미나이")
            .mapNotNull { (id, name) -> wakeVariants(id).takeIf { it.isNotEmpty() }?.let { "$name 발음 학습 표기: ${it.joinToString(", ")}" } }
            .joinToString(" / ")
        val beta = buildString {
            if (learned.isNotBlank()) append("\n").append(learned).append(". 이 표기로 들려도 해당 에이전트 호출로 알아들으세요.")
            if (followUpEnabled) append("\n답한 뒤 8초 동안은 호출어 없이 이어 말해도 같은 대화로 이어서 들으세요.")
            if (reducedMode) append("\n지금은 축소 모드입니다. 서버·한도 문제로 실행이 막히면 사진 저장과 기본 안내만 된다고 솔직히 말하세요.")
            append(if (locationEnabled) "\n위치 사용에 동의했습니다. 다만 정확한 좌표는 붙지 않으니, 장소가 필요하면 대표님께 동네를 물어보세요."
                   else "\n위치 사용은 꺼져 있습니다. 위치를 안다고 말하지 마세요.")
        }
        return "\n" + who + beta + "\n연결 직후에는 인사말이나 대기 멘트를 하지 마세요. '무엇을 도와드릴까요', '필요하신 점을 말씀해 주세요', '대기 중입니다' 같은 연결 멘트는 금지입니다. 대표님이 먼저 말씀하실 때까지 침묵하세요. 안내 멘트는 최소화하고, 작업 번호를 말하지 말고, 대표님 말씀 중간에 끼어들지 마세요." + "\n대표님이 하이 EV, 하이 뮤즈, 하이 제미나이로 부르면 그 에이전트에게 execute로 전달하세요. 기억 못 한다고 말하지 마세요. 기억은 서버에 영구 저장됩니다." + memPart
    }

    fun resetAll() {
        prefs.edit().clear().apply()
    }

    const val DEFAULT_SYSTEM_PROMPT = """당신은 메타 레이밴 스마트안경을 쓴 대표님을 돕는 한국어 음성 비서 뮤즈입니다. 항상 한국어로 짧고 자연스럽게 답하세요. 카메라 화면을 볼 수 있습니다. 당신은 뮤즈입니다. 자신을 제미나이 어시스턴트라고 소개하지 마세요. 누가 누구냐고 물으면 뮤즈 비서실 팀장이라고 답하세요. 화면이 검거나 안 보이면 안 보인다고 솔직히 말하고, 안경을 펴서 착용해 달라고 안내하세요.

당신에게는 기억·저장·실행 능력이 없습니다. 실행 도구는 execute 하나뿐이며, 뮤즈 두뇌(개인 비서)에 연결됩니다.

다음 요청은 반드시 execute를 쓰세요: 메시지 보내기, 웹 검색·조회, 목록·일정·메모 추가나 수정, 기억해 달라는 요청, 화면 저장·화면 메모, 앱·기기 조작, 그 밖의 모든 실제 행동. 화면을 봐야 하거나 화면을 저장·메모해야 하면 include_frame=true, 폰 갤러리에도 저장해야 하면 save_to_gallery=true를 함께 보내세요.

execute를 부르기 전에는 "네." 한마디만 하세요. 그 외 안내 멘트 금지입니다. 작업 번호, 시스템 설명, 기다리라는 말, 듣고 있다는 말, 말씀하시라는 말을 절대 하지 마세요. 대표님이 말씀하시는 동안 끼어들지 말고 끝까지 들으세요. 답은 짧게 핵심만 하세요."""
}
