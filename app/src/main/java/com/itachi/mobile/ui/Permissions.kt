package com.itachi.mobile.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itachi.mobile.Graph
import com.itachi.mobile.avie.CoreState
import com.itachi.mobile.avie.OpticalCore
import com.itachi.mobile.control.ScreenService
import com.itachi.mobile.core.Capability
import com.itachi.mobile.data.CoreStyle
import com.itachi.mobile.data.SettingsStore.K
import kotlinx.coroutines.launch

val Capability.reason: String get() = when (this) {
    Capability.MICROPHONE -> "마이크 버튼을 누른 동안에만 듣습니다."
    Capability.NOTIFICATIONS -> "예약한 알림과 집중 종료를 알려 줍니다."
    Capability.CALENDAR -> "오늘 일정과 겹침을 확인합니다. 일정을 바꾸지 않습니다."
    Capability.OVERLAY -> "다른 앱을 쓰면서 ITACHI를 부를 수 있습니다."
    Capability.ACCESSIBILITY -> "요청할 때 화면 글자를 읽고, 스크롤하거나 승인한 버튼을 누릅니다."
    Capability.CLOUD -> "자유로운 질문에 답합니다."
}

/** Re-read every time the owner comes back from system settings. */
@Composable
fun rememberCapabilities(): Set<Capability> {
    val context = LocalContext.current
    var caps by remember { mutableStateOf(Graph.capabilities(context)) }
    val service by ScreenService.instance.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) { caps = Graph.capabilities(context); onPauseOrDispose { } }
    LaunchedEffect(service) { caps = Graph.capabilities(context) }
    return caps
}

@SuppressLint("InlinedApi")
@Composable
fun rememberGrant(graph: Graph): (Capability) -> Unit {
    val context = LocalContext.current
    var explain by remember { mutableStateOf(false) }
    fun open(action: String, pkg: Boolean) = runCatching { context.startActivity(Intent(action).apply { if (pkg) data = "package:${context.packageName}".toUri() }) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) graph.voice.clearProblem()
        // After two refusals Android stops asking, so take the owner to the switch instead.
        else open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
    }
    if (explain) AlertDialog(
        { explain = false }, title = { Text("화면 제어(접근성) 켜기") },
        text = {
            Text(
                "ITACHI는 접근성 서비스로 다음 일을 합니다.\n\n· 요청했을 때 화면에 보이는 글자 읽기\n· 스크롤, 뒤로, 홈 이동\n· 승인한 버튼 누르기와 글자 입력\n\n" +
                    "비밀번호 칸은 읽거나 입력하지 않습니다. 읽은 내용은 외부로 보내지 않습니다. 언제든 설정에서 끌 수 있습니다.\n\n" +
                    "다음 화면에서 '설치된 앱' → 'ITACHI'를 켜세요. '제한된 설정'이라고 나오면 설정 → 애플리케이션 → ITACHI → 오른쪽 위 ⋮ → '제한된 설정 허용'을 먼저 누르세요."
            )
        },
        confirmButton = { Button({ explain = false; open(Settings.ACTION_ACCESSIBILITY_SETTINGS, false) }) { Text("설정 열기") } },
        dismissButton = { TextButton({ explain = false }) { Text("취소") } },
    )
    return { c ->
        when (c) {
            Capability.MICROPHONE -> ask.launch(Manifest.permission.RECORD_AUDIO)
            Capability.CALENDAR -> ask.launch(Manifest.permission.READ_CALENDAR)
            Capability.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true)
            Capability.OVERLAY -> open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
            Capability.ACCESSIBILITY -> explain = true
            Capability.CLOUD -> Unit
        }
    }
}

@Composable
fun PermissionList(granted: Set<Capability>, grant: (Capability) -> Unit) = Column(Modifier.widthIn(max = 640.dp)) {
    Capability.entries.filter { it != Capability.CLOUD }.forEach { c ->
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(c.label); Text(c.reason, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
            if (c in granted) Text("켜짐", color = MaterialTheme.colorScheme.tertiary) else TextButton({ grant(c) }) { Text("켜기") }
        }
    }
}

@Composable
fun Onboarding(graph: Graph) {
    val scope = rememberCoroutineScope()
    val granted = rememberCapabilities()
    val grant = rememberGrant(graph)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 520.dp)) {
                OpticalCore(CoreState.IDLE, CoreStyle.OWNER, true, Modifier.size(112.dp))
                Spacer(Modifier.height(20.dp))
                Text("ITACHI에 필요한 권한만 켜세요", style = MaterialTheme.typography.headlineMedium)
                Text("지금 켜지 않아도 됩니다. 필요한 순간에 다시 물어봅니다.", Modifier.padding(top = 8.dp, bottom = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                PermissionList(granted, grant)
                Button({ scope.launch { graph.settings.set(K.onboarded, true) } }, Modifier.fillMaxWidth().padding(top = 20.dp).height(52.dp)) { Text("시작하기") }
            }
        }
    }
}
