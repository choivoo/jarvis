package com.itachi.mobile.guardian

import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.Command
import com.itachi.mobile.core.Origin

data class GuardianState(
    val emergencyStop: Boolean = false,
    val privacyMode: Boolean = false,
    val cloudReady: Boolean = false,
    val granted: Set<Capability> = emptySet(),
    val excludedPackages: Set<String> = emptySet(),
)

sealed interface Decision {
    data object Allow : Decision
    data class NeedsApproval(val why: String) : Decision
    data class Missing(val capability: Capability) : Decision
    data class Deny(val why: String) : Decision
}

/** Every plan passes through here before it runs, and screen actions pass again when they execute. */
object Guardian {
    /** Surfaces where automated input could grant permissions, install software or impersonate the owner. */
    private val protectedPackages = listOf(
        "permissioncontroller", "packageinstaller", "com.android.systemui", "com.android.settings",
        "com.android.vending", "credentialmanager", "com.samsung.android.spay", "knox", "authfw",
    )
    private val consequentialWords = listOf(
        "보내기", "전송", "결제", "구매", "주문", "송금", "이체", "삭제", "탈퇴", "게시", "업로드", "설치", "허용", "동의", "확인",
        "send", "pay", "buy", "order", "transfer", "delete", "post", "publish", "install", "allow", "accept", "ok",
    )

    fun evaluate(plan: List<Command>, origin: Origin, state: GuardianState): Decision {
        if (origin == Origin.EXTERNAL_CONTENT) return Decision.Deny("외부 콘텐츠는 작업을 지시할 수 없습니다.")
        if (state.emergencyStop && plan.any { !isLocalRead(it) })
            return Decision.Deny("비상 정지 상태입니다. 제어 탭에서 해제하면 다시 실행할 수 있습니다.")
        if (state.privacyMode && plan.any { it is Command.Ask || it is Command.ReadScreen || it is Command.CaptureScreen })
            return Decision.Deny("프라이버시 모드에서는 화면 읽기와 클라우드 AI를 사용하지 않습니다.")
        if (origin == Origin.MODEL && plan.any { it is Command.Ask })
            return Decision.Deny("AI가 다시 AI 호출을 만들 수 없습니다.")

        plan.firstNotNullOfOrNull { missing(it, state) }?.let { return Decision.Missing(it) }

        plan.firstNotNullOfOrNull { approvalReason(it) }?.let { return Decision.NeedsApproval(it) }
        if (origin == Origin.MODEL && plan.any { !isLocalRead(it) })
            return Decision.NeedsApproval("AI가 제안한 작업입니다.")
        return Decision.Allow
    }

    /** Re-check against what is really on screen right now. Returns a refusal, or null when allowed. */
    fun checkSurface(foregroundPackage: String?, state: GuardianState, input: Boolean): String? {
        val pkg = foregroundPackage ?: return "현재 화면의 앱을 확인할 수 없습니다."
        if (pkg in state.excludedPackages) return "제외 목록에 있는 앱이라 화면을 읽거나 조작하지 않습니다."
        if (input && protectedPackages.any { pkg.contains(it) })
            return "권한·설치·결제·시스템 화면은 직접 조작해 주세요."
        return null
    }

    fun isConsequential(label: String): Boolean {
        val l = label.trim().lowercase()
        return consequentialWords.any { w -> if (w.length <= 5 && w[0] in 'a'..'z') Regex("(?<![a-z])$w(?![a-z])").containsMatchIn(l) else l.contains(w) }
    }

    private fun approvalReason(c: Command): String? = when (c) {
        is Command.Tap -> if (isConsequential(c.label)) "'${c.label}' 버튼은 되돌릴 수 없는 결과를 만들 수 있습니다." else "다른 앱의 버튼을 대신 누릅니다."
        is Command.TypeText -> "다른 앱에 글자를 입력합니다."
        is Command.Forget -> "기억을 영구 삭제합니다."
        else -> null
    }

    private fun missing(c: Command, s: GuardianState): Capability? {
        val need = when (c) {
            is Command.Navigate, is Command.Scroll, is Command.Tap, is Command.TypeText,
            is Command.Locate, Command.ReadScreen -> Capability.ACCESSIBILITY
            is Command.Remind, is Command.Focus -> Capability.NOTIFICATIONS
            Command.Agenda -> Capability.CALENDAR
            is Command.Ask -> return if (s.cloudReady) null else Capability.CLOUD
            else -> return null
        }
        return need.takeIf { it !in s.granted }
    }

    fun isLocalRead(c: Command): Boolean = when (c) {
        is Command.Recall, Command.ListTodos, Command.Briefing, Command.DeviceStatus, Command.Clock, Command.Help, Command.Agenda -> true
        else -> false
    }

    /** True when running the step twice would matter; such a step is never repeated after a crash. */
    fun hasEffect(c: Command): Boolean = !isLocalRead(c) && c !is Command.ReadScreen && c !is Command.CaptureScreen && c !is Command.Locate
}
