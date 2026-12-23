package com.itachi.mobile.ui

import android.graphics.Rect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.itachi.mobile.Graph
import com.itachi.mobile.R
import com.itachi.mobile.avie.CoreState
import com.itachi.mobile.avie.OpticalCore
import com.itachi.mobile.avie.coreState
import com.itachi.mobile.core.Capability
import com.itachi.mobile.core.MemoryKind
import com.itachi.mobile.core.Origin
import com.itachi.mobile.core.TaskStatus
import com.itachi.mobile.core.describe
import com.itachi.mobile.data.MessageEntity
import com.itachi.mobile.data.Settings
import com.itachi.mobile.data.TaskEntity
import com.itachi.mobile.voice.VoiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Tab(val label: String, val icon: Int) {
    TALK("대화", R.drawable.ic_talk), TASKS("작업", R.drawable.ic_tasks), MEMORY("기억", R.drawable.ic_memory), CONTROL("제어", R.drawable.ic_control)
}

/** 600dp separates the cover screen and ordinary phones from an unfolded Fold. */
private val WIDE = 600.dp

@Composable
fun Home(graph: Graph, s: Settings, ready: Boolean, hinge: Rect?) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tasks by graph.db.tasks().observe().collectAsStateWithLifecycle(emptyList())
    val waiting = tasks.count { it.status == TaskStatus.WAITING_FOR_APPROVAL }
    val content: @Composable (Boolean) -> Unit = { wide ->
        when (Tab.entries[tab]) {
            Tab.TALK -> Talk(graph, s, tasks, ready, wide, hinge)
            Tab.TASKS -> TasksScreen(graph, tasks, wide)
            Tab.MEMORY -> MemoryScreen(graph, wide)
            Tab.CONTROL -> ControlScreen(graph, s, wide)
        }
    }
    SharedText(graph)
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (maxWidth >= WIDE) Row(Modifier.fillMaxSize()) {
            NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Start)) {
                Spacer(Modifier.weight(1f))
                Tab.entries.forEachIndexed { i, t -> NavigationRailItem(tab == i, { tab = i }, { TabIcon(t, waiting) }, label = { Text(t.label) }) }
                Spacer(Modifier.weight(1f))
            }
            Box(Modifier.weight(1f).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))) { content(true) }
        } else Scaffold(
            containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Tab.entries.forEachIndexed { i, t -> NavigationBarItem(tab == i, { tab = i }, { TabIcon(t, waiting) }, label = { Text(t.label) }) }
                }
            },
        ) { p -> Box(Modifier.padding(p).consumeWindowInsets(p).imePadding()) { content(false) } }
    }
}

@Composable
private fun TabIcon(t: Tab, waiting: Int) = Box {
    Icon(painterResource(t.icon), if (t == Tab.TASKS && waiting > 0) "승인 대기 ${waiting}건" else null, Modifier.size(24.dp))
    if (t == Tab.TASKS && waiting > 0) Box(Modifier.align(Alignment.TopEnd).size(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.error))
}

@Composable
private fun SharedText(graph: Graph) {
    val text by graph.draft.collectAsState()
    val scope = rememberCoroutineScope()
    text?.let { t ->
        AlertDialog(
            { graph.draft.value = null }, title = { Text("공유받은 글을 메모할까요?") }, text = { Text(t.take(500)) },
            confirmButton = { Button({ graph.draft.value = null; scope.launch { graph.memory.remember(t, MemoryKind.NOTE, "공유받음") } }) { Text("메모 저장") } },
            dismissButton = { TextButton({ graph.draft.value = null }) { Text("버리기") } },
        )
    }
}

// --- Talk -----------------------------------------------------------------------------------

@Composable
private fun Talk(graph: Graph, s: Settings, tasks: List<TaskEntity>, ready: Boolean, wide: Boolean, hinge: Rect?) {
    val loaded by graph.cortex.messages.collectAsStateWithLifecycle(null)
    // Until the first read there is nothing true to show, so no empty state flashes.
    val messages = loaded ?: return
    val phase by graph.cortex.phase.collectAsStateWithLifecycle()
    val voice by graph.voice.state.collectAsStateWithLifecycle()
    val online by graph.online.collectAsStateWithLifecycle()
    val state = coreState(phase, voice, online)
    LaunchedEffect(phase, voice) { if (state == CoreState.DONE || state == CoreState.ERROR) { delay(3500); graph.cortex.settle() } }
    val focus = tasks.firstOrNull { it.status == TaskStatus.WAITING_FOR_APPROVAL } ?: tasks.firstOrNull { !it.status.terminal }

    if (wide) BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        // With the hinge half open, the gap between panes follows it.
        val total = maxWidth
        val left = hinge?.let { h -> with(density) { h.left.toDp() } - 80.dp }?.takeIf { it > 240.dp && it < total - 240.dp } ?: (total * 0.56f)
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(left).fillMaxHeight().imePadding().padding(start = 16.dp, end = 12.dp, bottom = 12.dp)) {
                Conversation(messages, tasks, graph, Modifier.weight(1f), wide = true)
                Composer(graph, voice)
            }
            Surface(Modifier.weight(1f).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)).padding(24.dp),
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Core(state, s, ready, voice, 220.dp, graph)
                    StateLine(state, voice)
                    Spacer(Modifier.height(20.dp))
                    val shown = focus ?: tasks.firstOrNull()
                    if (shown != null) TaskCard(shown, graph)
                }
            }
        }
    } else Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        val big = messages.isEmpty()
        val size by animateDpAsState(if (big) 210.dp else 76.dp, if (s.reducedMotion) snap() else spring(stiffness = Spring.StiffnessMediumLow), label = "core")
        if (big) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) {
            Core(state, s, ready, voice, size, graph)
            StateLine(state, voice)
            Spacer(Modifier.height(20.dp))
            Suggestions(graph)
        } else {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Core(state, s, ready, voice, size, graph)
                Spacer(Modifier.width(14.dp))
                StateLine(state, voice, start = true)
            }
            Conversation(messages, tasks, graph, Modifier.weight(1f))
        }
        Composer(graph, voice)
        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun Core(state: CoreState, s: Settings, ready: Boolean, voice: VoiceState, size: androidx.compose.ui.unit.Dp, graph: Graph) {
    // The eye opens when storage is open and recovery has finished, not on a timer.
    val open by animateFloatAsState(if (ready) 1f else 0.04f, if (s.reducedMotion) snap() else spring(0.72f, Spring.StiffnessLow), label = "open")
    OpticalCore(state, s.coreStyle, s.reducedMotion, Modifier.size(size).graphicsLayer { scaleY = open; alpha = 0.3f + 0.7f * open.coerceIn(0f, 1f) }, (voice as? VoiceState.Listening)?.level ?: 0f)
}

@Composable
private fun StateLine(state: CoreState, voice: VoiceState, start: Boolean = false) {
    val text = when (voice) {
        is VoiceState.Listening -> voice.partial.ifEmpty { if (voice.onDevice) "듣고 있습니다 (기기 안에서 인식)" else "듣고 있습니다" }
        is VoiceState.Problem -> voice.message
        else -> state.label
    }
    Text(
        text, Modifier.padding(top = if (start) 0.dp else 18.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = if (start) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.titleLarge, textAlign = if (start) TextAlign.Start else TextAlign.Center,
        color = if (voice is VoiceState.Problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onBackground,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Suggestions(graph: Graph) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
    listOf("오늘 브리핑", "배터리 상태", "25분 집중 시작", "도움말").forEach { SuggestionChip({ graph.cortex.submit(it, Origin.OWNER_TEXT) }, { Text(it) }) }
}

@Composable
private fun Conversation(messages: List<MessageEntity>, tasks: List<TaskEntity>, graph: Graph, modifier: Modifier, wide: Boolean = false) {
    val list = rememberLazyListState()
    // On a wide screen the newest request is already in the side pane.
    val waiting = tasks.filter { it.status == TaskStatus.WAITING_FOR_APPROVAL }.drop(if (wide) 1 else 0)
    val count = messages.size + waiting.size
    LaunchedEffect(count) { if (count > 0) list.animateScrollToItem(count - 1) }
    val byId = tasks.associateBy { it.id }
    if (messages.isEmpty()) Column(modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterHorizontally) {
        Text("무엇을 할까요?", style = MaterialTheme.typography.headlineMedium); Spacer(Modifier.height(16.dp)); Suggestions(graph)
    } else LazyColumn(modifier.fillMaxWidth().then(if (wide) Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier), list, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)) {
        items(messages, { "m${it.id}" }) { Bubble(it, byId[it.taskId], graph) }
        items(waiting, { "w${it.id}" }) { TaskCard(it, graph) }
        item { Spacer(Modifier.height(6.dp)) }
    }
}

@Composable
private fun Bubble(m: MessageEntity, task: TaskEntity?, graph: Graph) {
    val cs = MaterialTheme.colorScheme
    if (m.fromOwner) Box(Modifier.fillMaxWidth(), Alignment.CenterEnd) {
        Surface(color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, shape = RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp), modifier = Modifier.widthIn(max = 420.dp).padding(start = 40.dp)) {
            Text(m.text, Modifier.padding(14.dp, 10.dp))
        }
    } else Column(Modifier.widthIn(max = 560.dp).padding(end = 24.dp)) {
        SelectionContainer { Text(m.text, color = cs.onBackground, style = MaterialTheme.typography.bodyLarge) }
        if (task != null) {
            Outcome(task)
            task.neededCapability?.let { name -> runCatching { Capability.valueOf(name) }.getOrNull() }?.let { GrantButton(it, graph) }
        }
    }
}

@Composable
fun Outcome(t: TaskEntity) {
    val cs = MaterialTheme.colorScheme
    val color = when (t.status) { TaskStatus.SUCCEEDED -> cs.tertiary; TaskStatus.CANCELLED -> cs.onSurfaceVariant; TaskStatus.FAILED, TaskStatus.BLOCKED, TaskStatus.WAITING_FOR_APPROVAL -> cs.error; else -> cs.secondary }
    val label = if (t.status == TaskStatus.SUCCEEDED) t.confidence?.label ?: t.status.label else t.status.label
    Text(label + (t.evidence?.takeIf { t.status == TaskStatus.SUCCEEDED }?.let { ": " + it.lines().last() } ?: ""), Modifier.padding(top = 4.dp), color, style = MaterialTheme.typography.bodySmall)
}

@Composable
fun GrantButton(c: Capability, graph: Graph) {
    val grant = rememberGrant(graph)
    if (c == Capability.CLOUD) Text("제어 탭의 'AI 연결'에서 설정할 수 있습니다.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    else OutlinedButton({ grant(c) }, Modifier.padding(top = 6.dp)) { Text("${c.label} 켜기") }
}

@Composable
fun TaskCard(t: TaskEntity, graph: Graph) {
    val waiting = t.status == TaskStatus.WAITING_FOR_APPROVAL
    Surface(Modifier.fillMaxWidth().widthIn(max = 560.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(16.dp)) {
            Text(if (waiting) "이대로 실행할까요?" else t.request, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            graph.cortex.plan(t).forEachIndexed { i, c ->
                val mark = when { t.status == TaskStatus.SUCCEEDED || i < t.stepIndex -> "완료"; i == t.stepIndex && !t.status.terminal && !waiting -> "진행"; else -> "${i + 1}" }
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text(mark, Modifier.widthIn(min = 36.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Text(c.describe(), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (waiting) {
                Text((t.approvalReason ?: "") + if (t.origin == Origin.MODEL) " 요청: ${t.request}" else "", Modifier.padding(top = 8.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                    Button({ graph.cortex.approve(t.id) }) { Text("실행") }
                    OutlinedButton({ graph.cortex.cancel(t.id) }) { Text("취소") }
                }
            } else if (!t.status.terminal) OutlinedButton({ graph.cortex.cancel(t.id) }, Modifier.padding(top = 10.dp)) { Text("중지") }
            else Outcome(t)
        }
    }
}

@Composable
private fun Composer(graph: Graph, voice: VoiceState) {
    var text by rememberSaveable { mutableStateOf("") }
    val grant = rememberGrant(graph)
    val send = { if (text.isNotBlank()) { graph.voice.stopSpeaking(); graph.cortex.submit(text.trim(), Origin.OWNER_TEXT); text = "" } }
    val listening = voice is VoiceState.Listening
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(10.dp), Alignment.Bottom) {
        OutlinedTextField(
            text, { text = it }, Modifier.weight(1f), placeholder = { Text("명령이나 질문", maxLines = 1) }, shape = RoundedCornerShape(28.dp), maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { send() }),
            trailingIcon = { AnimatedVisibility(text.isNotBlank()) { IconButton(send) { Icon(painterResource(R.drawable.ic_send), "보내기") } } },
        )
        FilledIconButton(
            {
                when {
                    listening -> graph.voice.finishListening()
                    voice is VoiceState.Speaking -> graph.voice.stopSpeaking()
                    !graph.voice.hasMicrophone() -> grant(Capability.MICROPHONE)
                    else -> graph.talk()
                }
            },
            Modifier.size(56.dp),
            colors = IconButtonDefaults.filledIconButtonColors(if (listening) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary),
        ) {
            Icon(painterResource(if (listening || voice is VoiceState.Speaking) R.drawable.ic_stop else R.drawable.ic_mic), if (listening) "말하기 끝내기" else if (voice is VoiceState.Speaking) "말하기 중단" else "말하기", Modifier.size(26.dp))
        }
    }
}
