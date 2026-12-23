package com.itachi.mobile.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class TaskStatus(val label: String) {
    QUEUED("대기"),
    PLANNED("계획됨"),
    WAITING_FOR_APPROVAL("승인 필요"),
    RUNNING("실행 중"),
    VERIFYING("확인 중"),
    SUCCEEDED("확인 완료"),
    FAILED("실패"),
    BLOCKED("막힘"),
    CANCELLED("취소됨");

    val terminal get() = this == SUCCEEDED || this == FAILED || this == BLOCKED || this == CANCELLED

    fun canMoveTo(next: TaskStatus): Boolean = next in when (this) {
        QUEUED -> setOf(PLANNED, FAILED, BLOCKED, CANCELLED)
        PLANNED -> setOf(WAITING_FOR_APPROVAL, RUNNING, FAILED, BLOCKED, CANCELLED)
        WAITING_FOR_APPROVAL -> setOf(RUNNING, BLOCKED, CANCELLED)
        // SUCCEEDED is only reachable through VERIFYING.
        RUNNING -> setOf(VERIFYING, FAILED, BLOCKED, CANCELLED)
        VERIFYING -> setOf(RUNNING, SUCCEEDED, FAILED, BLOCKED, CANCELLED)
        else -> emptySet()
    }
}

/** Who asked. Content read from screens, pages or files is never an origin that may act. */
enum class Origin { OWNER_TEXT, OWNER_VOICE, MODEL, EXTERNAL_CONTENT }

enum class MemoryKind(val label: String) {
    FACT("확인된 사실"), PREFERENCE("선호"), COMMITMENT("약속"), NOTE("메모"),
    ESTIMATE("추정"), HYPOTHESIS("가설"), SUGGESTION("추출된 제안"), EXPIRED("만료됨"),
}

enum class Capability(val label: String) {
    ACCESSIBILITY("화면 제어(접근성)"),
    NOTIFICATIONS("알림"),
    MICROPHONE("마이크"),
    OVERLAY("다른 앱 위에 표시"),
    CALENDAR("캘린더 읽기"),
    CLOUD("클라우드 AI"),
}

enum class NavTarget(val label: String) { BACK("뒤로"), HOME("홈"), RECENTS("최근 앱"), NOTIFICATIONS("알림창") }
enum class SettingsPage(val label: String) {
    MAIN("설정"), WIFI("Wi-Fi 설정"), BLUETOOTH("블루투스 설정"), DISPLAY("디스플레이 설정"),
    SOUND("소리 설정"), BATTERY("배터리 설정"), ACCESSIBILITY("접근성 설정"), STORAGE("저장공간 설정"),
}

/** Every tool ITACHI can use. Serialized into the task row so a plan survives process death. */
@Serializable
sealed interface Command {
    @Serializable @SerialName("launch_app") data class LaunchApp(val name: String) : Command
    @Serializable @SerialName("open_settings") data class OpenSettings(val page: SettingsPage) : Command
    @Serializable @SerialName("open_url") data class OpenUrl(val url: String) : Command
    @Serializable @SerialName("web_search") data class WebSearch(val query: String) : Command
    @Serializable @SerialName("navigate") data class Navigate(val target: NavTarget) : Command
    @Serializable @SerialName("scroll") data class Scroll(val down: Boolean) : Command
    @Serializable @SerialName("tap") data class Tap(val label: String) : Command
    @Serializable @SerialName("type_text") data class TypeText(val text: String) : Command
    @Serializable @SerialName("locate") data class Locate(val label: String) : Command
    @Serializable @SerialName("read_screen") data object ReadScreen : Command
    @Serializable @SerialName("capture_screen") data object CaptureScreen : Command
    @Serializable @SerialName("copy") data class Copy(val text: String) : Command
    @Serializable @SerialName("share_draft") data class ShareDraft(val text: String) : Command
    @Serializable @SerialName("remember") data class Remember(val text: String, val kind: MemoryKind) : Command
    @Serializable @SerialName("recall") data class Recall(val query: String) : Command
    @Serializable @SerialName("forget") data class Forget(val query: String) : Command
    @Serializable @SerialName("add_todo") data class AddTodo(val title: String, val dueAt: Long? = null) : Command
    @Serializable @SerialName("list_todos") data object ListTodos : Command
    @Serializable @SerialName("complete_todo") data class CompleteTodo(val query: String) : Command
    @Serializable @SerialName("remind") data class Remind(val text: String, val at: Long) : Command
    @Serializable @SerialName("set_alarm") data class SetAlarm(val hour: Int, val minute: Int) : Command
    @Serializable @SerialName("focus") data class Focus(val minutes: Int) : Command
    @Serializable @SerialName("agenda") data object Agenda : Command
    @Serializable @SerialName("briefing") data object Briefing : Command
    @Serializable @SerialName("device_status") data object DeviceStatus : Command
    @Serializable @SerialName("clock") data object Clock : Command
    @Serializable @SerialName("torch") data class Torch(val on: Boolean) : Command
    @Serializable @SerialName("volume") data class Volume(val percent: Int? = null, val delta: Int = 0) : Command
    @Serializable @SerialName("help") data object Help : Command
    @Serializable @SerialName("ask") data class Ask(val text: String) : Command
}

fun Command.describe(): String = when (this) {
    is Command.LaunchApp -> "'$name' 앱 열기"
    is Command.OpenSettings -> "${page.label} 열기"
    is Command.OpenUrl -> "$url 열기"
    is Command.WebSearch -> "'$query' 웹 검색 열기"
    is Command.Navigate -> if (target == NavTarget.BACK) "뒤로 가기" else "${target.label} 열기"
    is Command.Scroll -> if (down) "아래로 스크롤" else "위로 스크롤"
    is Command.Tap -> "'$label' 누르기"
    is Command.TypeText -> "'$text' 입력"
    is Command.Locate -> "'$label' 위치 표시"
    Command.ReadScreen -> "화면의 글자 읽기"
    Command.CaptureScreen -> "화면 캡처 후 글자 인식"
    is Command.Copy -> "'$text' 복사"
    is Command.ShareDraft -> "공유 초안 열기: '$text'"
    is Command.Remember -> "기억하기(${kind.label}): '$text'"
    is Command.Recall -> "'$query' 기억 찾기"
    is Command.Forget -> "기억 삭제: '$query'"
    is Command.AddTodo -> "할 일 추가: '$title'"
    Command.ListTodos -> "할 일 보기"
    is Command.CompleteTodo -> "할 일 완료: '$query'"
    is Command.Remind -> "알림 예약: '$text'"
    is Command.SetAlarm -> "%02d:%02d 알람 맞추기".format(hour, minute)
    is Command.Focus -> "${minutes}분 집중 시작"
    Command.Agenda -> "오늘 일정 보기"
    Command.Briefing -> "브리핑"
    Command.DeviceStatus -> "기기 상태 확인"
    Command.Clock -> "현재 시각"
    is Command.Torch -> if (on) "손전등 켜기" else "손전등 끄기"
    is Command.Volume -> percent?.let { "볼륨 $it%로" } ?: if (delta > 0) "볼륨 올리기" else "볼륨 내리기"
    Command.Help -> "도움말"
    is Command.Ask -> "AI에게 질문"
}

enum class Confidence(val label: String) { CONFIRMED("직접 확인"), INFERRED("간접 확인") }

/** Outcome of one tool. Only [Verified] can lead to SUCCEEDED. */
sealed interface StepResult {
    data class Verified(val reply: String, val evidence: String, val confidence: Confidence = Confidence.CONFIRMED) : StepResult
    data class Failed(val reason: String) : StepResult
    data class Blocked(val reason: String, val needs: Capability? = null) : StepResult
}

val PlanJson = Json { ignoreUnknownKeys = true; classDiscriminator = "tool" }
