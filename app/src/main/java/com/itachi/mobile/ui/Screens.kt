package com.itachi.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itachi.mobile.BuildConfig
import com.itachi.mobile.Graph
import com.itachi.mobile.avie.OverlayService
import com.itachi.mobile.control.InstalledApp
import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.cortex.KoreanTime
import com.itachi.mobile.data.CoreStyle
import com.itachi.mobile.data.MemoryEntity
import com.itachi.mobile.data.SecretStore
import com.itachi.mobile.data.Settings
import com.itachi.mobile.data.SettingsStore.K
import com.itachi.mobile.data.TaskEntity
import com.itachi.mobile.data.ThemeMode
import com.itachi.mobile.memory.TextRank
import com.itachi.mobile.nexus.GeminiProvider
import com.itachi.mobile.predict.BriefingWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun at(ms: Long): String = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).let { KoreanTime.format(it, LocalDateTime.now()) }
private fun clock(ms: Long): String = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("M/d HH:mm:ss"))

@Composable
private fun Page(wide: Boolean, content: LazyListScope.() -> Unit) = LazyColumn(
    Modifier.fillMaxSize().then(if (wide) Modifier.imePadding().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier),
    contentPadding = PaddingValues(if (wide) 28.dp else 16.dp, 16.dp, if (wide) 28.dp else 16.dp, 40.dp), content = content,
)

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(top = 26.dp, bottom = 8.dp).semantics { heading() }, MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge)

@Composable
private fun Note(text: String) = Text(text, Modifier.widthIn(max = 560.dp).padding(vertical = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

// --- Tasks ----------------------------------------------------------------------------------

@Composable
fun TasksScreen(graph: Graph, tasks: List<TaskEntity>, wide: Boolean) {
    val scope = rememberCoroutineScope()
    val dao = graph.db.agenda()
    val todos by dao.observeTodos().collectAsStateWithLifecycle(emptyList())
    val reminders by dao.observeReminders().collectAsStateWithLifecycle(emptyList())
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val open = tasks.filter { !it.status.terminal }
    val done = tasks.filter { it.status.terminal }
    Page(wide) {
        if (open.isNotEmpty()) { item { Heading("진행 중") }; items(open, { it.id }) { Column(Modifier.padding(bottom = 10.dp)) { TaskCard(it, graph) } } }
        item { Heading("할 일") }
        if (todos.isEmpty()) item { Note("아직 없습니다. '할 일에 썸네일 만들기 추가해 줘'라고 말해 보세요.") }
        items(todos, { "t${it.id}" }) { t ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).toggleable(t.done, role = Role.Checkbox) { on -> scope.launch { dao.updateTodo(t.copy(done = on, doneAt = if (on) System.currentTimeMillis() else null)) } }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(t.done, null, Modifier.padding(12.dp))
                    Column {
                        Text(t.title, textDecoration = if (t.done) TextDecoration.LineThrough else null)
                        t.dueAt?.let { Text(at(it), color = if (!t.done && it < System.currentTimeMillis()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    }
                }
                TextButton({ scope.launch { dao.deleteTodo(t.id) } }) { Text("삭제") }
            }
        }
        item { Heading("예약된 알림") }
        if (reminders.isEmpty()) item { Note("예약된 알림이 없습니다. '내일 오후 3시에 회의 알려 줘'라고 말해 보세요.") }
        items(reminders, { "r${it.id}" }) { r ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(r.text); Text(at(r.at), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                TextButton({ scope.launch { graph.reminders.cancel(r.id) } }) { Text("예약 취소") }
            }
        }
        item {
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) { Heading("활동 기록") }
                if (done.isNotEmpty()) TextButton({ scope.launch { graph.db.tasks().clearFinished() } }) { Text("기록 지우기") }
            }
        }
        if (done.isEmpty()) item { Note("실행한 작업과 확인 근거가 여기에 남습니다.") }
        items(done, { "d${it.id}" }) { t ->
            val isOpen = opened == t.id
            Column(Modifier.fillMaxWidth().clickable { opened = if (isOpen) null else t.id }.padding(vertical = 10.dp)) {
                Text(t.objective, style = MaterialTheme.typography.bodyLarge)
                Outcome(t)
                if (isOpen) {
                    val events by graph.db.tasks().observeEvents(t.id).collectAsStateWithLifecycle(emptyList())
                    Note("요청: ${t.request}")
                    events.forEach { Text("${clock(it.at)}  ${it.status.label}  ${it.detail}", Modifier.padding(vertical = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    t.recovery?.takeIf { t.status != TaskStatus.SUCCEEDED }?.let { Note(it) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

// --- Memory ---------------------------------------------------------------------------------

@Composable
fun MemoryScreen(graph: Graph, wide: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val all by graph.memory.flow.collectAsStateWithLifecycle(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<MemoryEntity?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val shown = if (query.isBlank()) all else all.filter { it.text.contains(query, true) || TextRank.score(query, it.text) >= 0.3 }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            message = runCatching {
                val body = graph.memory.export()
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(body.toByteArray()) } }
            }.fold({ "내보냈습니다. 파일은 암호화되지 않으니 안전한 곳에 보관하세요." }, { "파일을 쓰지 못했습니다." })
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            message = runCatching {
                val body = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
                graph.memory.import(body).also { graph.reminders.rearmAll() }
            }.fold({ "새 항목 ${it}개를 가져왔습니다." }, { "가져올 수 없는 파일입니다. ITACHI에서 내보낸 JSON 파일인지 확인하세요." })
        }
    }
    Page(wide) {
        item { Heading("기억") }
        item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().widthIn(max = 560.dp), label = { Text("기억 검색") }, singleLine = true) }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                Button({ editing = MemoryEntity(text = "", kind = MemoryKind.FACT, source = "직접 입력", createdAt = 0) }) { Text("추가") }
                OutlinedButton({ export.launch("itachi-backup-${LocalDate.now()}.json") }) { Text("내보내기") }
                OutlinedButton({ import.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }) { Text("가져오기") }
            }
        }
        message?.let { m -> item { Note(m) } }
        if (shown.isEmpty()) item { Note(if (query.isBlank()) "저장된 기억이 없습니다. '내 차 번호는 1234라고 기억해 줘'라고 말해 보세요." else "'$query'와 맞는 기억이 없습니다.") }
        items(shown, { it.id }) { m ->
            Column(Modifier.fillMaxWidth().clickable { editing = m }.padding(vertical = 12.dp)) {
                Text(m.text, style = MaterialTheme.typography.bodyLarge)
                Text("${m.kind.label}, ${m.source}, ${at(m.updatedAt)}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
    editing?.let { m -> MemoryEditor(m, { editing = null }, { t, k -> editing = null; scope.launch { if (m.id == 0L) graph.memory.remember(t, k, m.source) else graph.memory.correct(m.id, t, k) } }, { editing = null; scope.launch { graph.memory.delete(m.id) } }) }
}

@Composable
private fun MemoryEditor(m: MemoryEntity, close: () -> Unit, save: (String, MemoryKind) -> Unit, delete: () -> Unit) {
    var text by remember { mutableStateOf(m.text) }
    var kind by remember { mutableStateOf(m.kind) }
    AlertDialog(
        close, title = { Text(if (m.id == 0L) "기억 추가" else "기억 고치기") },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("내용") })
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), Arrangement.spacedBy(8.dp)) { MemoryKind.entries.forEach { FilterChip(kind == it, { kind = it }, { Text(it.label) }) } }
                if (m.id != 0L) TextButton(delete) { Text("이 기억 삭제") }
            }
        },
        confirmButton = { Button({ save(text.trim(), kind) }, enabled = text.isNotBlank()) { Text("저장") } }, dismissButton = { TextButton(close) { Text("취소") } },
    )
}

// --- Control --------------------------------------------------------------------------------

@Composable
private fun Toggle(title: String, detail: String?, on: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().widthIn(max = 640.dp).toggleable(on, role = Role.Switch, onValueChange = change).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 16.dp)) { Text(title); if (detail != null) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    Switch(on, null)
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, now: T, pick: (T) -> Unit) = Column(Modifier.padding(vertical = 8.dp)) {
    Text(title)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) { options.forEach { (v, l) -> FilterChip(v == now, { pick(v) }, { Text(l) }) } }
}

@Composable
fun ControlScreen(graph: Graph, s: Settings, wide: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val floating by OverlayService.visible.collectAsStateWithLifecycle()
    val granted = rememberCapabilities()
    val grant = rememberGrant(graph)
    var choosing by remember { mutableStateOf(false) }
    var wiping by remember { mutableStateOf(false) }
    fun <T> set(k: Preferences.Key<T>, v: T) { scope.launch { graph.settings.set(k, v) } }
    Page(wide) {
        item {
            Heading("비상 정지")
            if (s.emergencyStop) {
                Note("정지된 상태입니다. 조회만 되고 새 작업은 실행하지 않습니다.")
                Button({ set(K.emergencyStop, false) }) { Text("정지 해제") }
            } else {
                Note("듣기, 말하기, 캡처, 실행 중인 작업을 모두 멈추고 새 작업을 막습니다.")
                Button({ graph.emergencyStop() }) { Text("지금 모두 멈추기") }
            }
        }
        item {
            Heading("권한")
            Note("모두 선택 사항입니다. 끄면 해당 기능만 쓸 수 없습니다.")
            PermissionList(granted, grant)
        }
        item {
            Heading("떠 있는 ITACHI")
            Toggle("다른 앱 위에 아이콘 표시", if (Capability.OVERLAY in granted) "끌어서 옮기고, 눌러서 메뉴를 엽니다." else "'다른 앱 위에 표시' 권한이 필요합니다.", floating) { on ->
                if (!on) OverlayService.hide(context) else if (Capability.OVERLAY in granted) OverlayService.show(context) else grant(Capability.OVERLAY)
            }
        }
        item {
            Heading("음성과 소리")
            Toggle("답을 소리 내어 말하기", "말로 요청했을 때만 읽어 줍니다.", s.speak) { set(K.speak, it) }
            Toggle("이어서 듣기", "답이 끝나면 다시 듣습니다. 앱이 화면에 있을 때만 동작합니다.", s.continuous) { set(K.continuous, it) }
            Toggle("기기 내 인식 우선", if (graph.voice.onDeviceAvailable()) "켜면 음성이 기기 밖으로 나가지 않습니다." else "이 기기는 기기 내 인식을 지원하지 않아 기본 음성 서비스를 사용합니다. 음성이 그 서비스 제공자에게 전송될 수 있습니다.", s.onDeviceSpeech) { set(K.onDeviceSpeech, it) }
            var vol by remember(s.speechVolume) { mutableFloatStateOf(s.speechVolume) }
            Text("말하기 음량 ${(vol * 100).toInt()}%"); Slider(vol, { vol = it }, Modifier.widthIn(max = 560.dp), onValueChangeFinished = { set(K.speechVolume, vol) }, valueRange = 0.1f..1f)
            Toggle("효과음", null, s.soundEffects) { set(K.soundEffects, it) }
            Toggle("조용히", "말하기, 효과음, 브리핑 알림을 끕니다. 예약한 알림은 그대로 울립니다.", s.quiet) { set(K.quiet, it) }
        }
        item {
            Heading("화면")
            Choice("테마", ThemeMode.entries.map { it to it.label }, s.theme) { set(K.theme, it.name) }
            Choice("코어 모양", CoreStyle.entries.map { it to it.label }, s.coreStyle) { set(K.coreStyle, it.name) }
            Toggle("움직임 줄이기", "회전과 변형 애니메이션을 끕니다.", s.reducedMotion) { set(K.reducedMotion, it) }
        }
        item {
            Heading("매일 브리핑")
            Toggle("아침 브리핑 알림", "일정과 할 일을 하루 한 번 알립니다. 정확한 분은 Android가 정합니다.", s.dailyBriefing) { on ->
                if (on && Capability.NOTIFICATIONS !in granted) grant(Capability.NOTIFICATIONS)
                set(K.dailyBriefing, on); BriefingWorker.sync(context, on, s.briefingHour)
            }
            if (s.dailyBriefing) Choice("시간", listOf(6, 7, 8, 9, 12, 18, 21).map { it to "${it}시" }, s.briefingHour) { set(K.briefingHour, it); BriefingWorker.sync(context, true, it) }
        }
        item { Heading("AI 연결"); CloudSettings(graph, s) }
        item {
            Heading("개인정보")
            Toggle("프라이버시 모드", "대화와 작업 기록을 저장하지 않고, 화면 읽기와 AI 전송을 막습니다. 직접 요청한 기억과 할 일은 저장됩니다.", s.privacy) { set(K.privacy, it) }
            Row(Modifier.padding(vertical = 6.dp), Arrangement.spacedBy(8.dp)) { OutlinedButton({ choosing = true }) { Text("화면을 읽지 않을 앱 (${s.excluded.size})") } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ scope.launch { graph.cortex.clearConversation(); graph.gemini.clearHistory() } }) { Text("대화 지우기") }
                OutlinedButton({ wiping = true }) { Text("모든 데이터 삭제") }
            }
        }
        item { Heading("정보"); Note("ITACHI Mobile ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE}), ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}") }
    }
    if (choosing) ExcludedApps(graph, s.excluded, { choosing = false }) { set(K.excluded, it) }
    if (wiping) AlertDialog(
        { wiping = false }, title = { Text("모든 데이터를 삭제할까요?") }, text = { Text("기억, 할 일, 알림, 대화, 작업 기록, 설정, API 키가 지워지며 되돌릴 수 없습니다. 필요하면 먼저 기억 탭에서 내보내세요.") },
        confirmButton = { Button({ wiping = false; OverlayService.hide(context); BriefingWorker.sync(context, false, 0); graph.scope.launch { graph.deleteEverything() } }) { Text("모두 삭제") } },
        dismissButton = { TextButton({ wiping = false }) { Text("취소") } },
    )
}

@Composable
private fun CloudSettings(graph: Graph, s: Settings) {
    val scope = rememberCoroutineScope()
    var hasKey by remember { mutableStateOf(graph.secrets.has(SecretStore.GEMINI)) }
    var key by remember { mutableStateOf("") }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    val used by graph.settings.cloudUsedToday.collectAsState(0)
    fun load() = scope.launch {
        status = "모델 목록을 불러오는 중"
        runCatching { graph.gemini.listModels() }.fold(
            { models = it; status = if (it.isEmpty()) "이 키로 쓸 수 있는 모델이 없습니다." else "사용할 모델을 고르세요." },
            { status = if (it is GeminiProvider.ApiException) "키가 거부되었습니다 (${it.code}). Google AI Studio에서 키를 확인하세요." else "네트워크에 연결할 수 없습니다." },
        )
    }
    Column(Modifier.widthIn(max = 640.dp)) {
        Note("자유로운 질문에 답하려면 Google AI Studio API 키가 필요합니다. 질문과 이번 세션의 이전 질문·답변만 전송하며, 기억과 화면 내용은 보내지 않습니다.")
        Note("추가 비용 0원을 유지하려면 결제가 연결되지 않은 프로젝트의 키를 쓰세요. ITACHI는 키의 결제 상태를 볼 수 없습니다. 무료 등급에서는 Google이 전송 내용을 제품 개선에 쓸 수 있습니다.")
        if (!hasKey) {
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth(), label = { Text("Gemini API 키") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Button({ graph.secrets.put(SecretStore.GEMINI, key); key = ""; hasKey = graph.secrets.has(SecretStore.GEMINI); load() }, Modifier.padding(top = 8.dp), enabled = key.isNotBlank()) { Text("키 저장") }
        } else {
            Toggle("AI에 질문 보내기", if (s.cloudModel.isBlank()) "먼저 모델을 고르세요." else "모델: ${s.cloudModel}", s.cloudEnabled && s.cloudModel.isNotBlank()) { on -> if (s.cloudModel.isBlank()) load() else scope.launch { graph.settings.set(K.cloudEnabled, on) } }
            Choice("하루 최대 요청 (오늘 ${used}회 사용)", listOf(10, 30, 100, 300).map { it to "${it}회" }, s.cloudDailyLimit) { scope.launch { graph.settings.set(K.cloudDailyLimit, it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ load() }) { Text("모델 고르기") }
                OutlinedButton({ graph.secrets.put(SecretStore.GEMINI, null); hasKey = false; models = emptyList(); status = null; scope.launch { graph.settings.set(K.cloudEnabled, false); graph.settings.set(K.cloudModel, "") } }) { Text("키 삭제") }
            }
        }
        status?.let { Note(it) }
        models.forEach { m -> Text(m, Modifier.fillMaxWidth().clickable { models = emptyList(); status = "$m 모델을 사용합니다."; scope.launch { graph.settings.set(K.cloudModel, m); graph.settings.set(K.cloudEnabled, true) } }.padding(vertical = 12.dp), MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun ExcludedApps(graph: Graph, excluded: Set<String>, close: () -> Unit, save: (Set<String>) -> Unit) {
    val apps by produceState<List<InstalledApp>>(emptyList()) { value = withContext(Dispatchers.IO) { graph.apps.installed().distinctBy { it.packageName } } }
    var picked by remember { mutableStateOf(excluded) }
    LaunchedEffect(excluded) { picked = excluded }
    AlertDialog(
        close, title = { Text("화면을 읽지 않을 앱") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(apps, { it.packageName }) { a ->
                    Row(Modifier.fillMaxWidth().toggleable(a.packageName in picked, role = Role.Checkbox) { picked = if (it) picked + a.packageName else picked - a.packageName }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(a.packageName in picked, null); Text(a.label, Modifier.padding(start = 12.dp))
                    }
                }
            }
        },
        confirmButton = { Button({ save(picked); close() }) { Text("저장") } }, dismissButton = { TextButton(close) { Text("취소") } },
    )
}
