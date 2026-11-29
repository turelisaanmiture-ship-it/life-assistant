package cn.afei.jiji.feature.chat

import android.content.Context
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.afei.jiji.app.*
import cn.afei.jiji.platform.*

typealias VoiceControllerFactory = (Context, (String, Boolean) -> Unit) -> VoiceInputController
val DefaultVoiceControllerFactory: VoiceControllerFactory = { context, result -> VoiceInputController({ OfflineSpeech(context) }, { MicrophoneCapture(context) }, result) }

@Composable fun VoiceComposer(vm: ChatViewModel, enabled: Boolean, image: () -> Unit, expanded: Boolean = false, compact: Boolean = false,
    onOverlay: (VoiceOverlayState?) -> Unit = {}, beforeVoice: () -> Unit = {},
    controllerFactory: VoiceControllerFactory = DefaultVoiceControllerFactory, trailing: @Composable RowScope.() -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    val controls by vm.controls.collectAsStateWithLifecycle()
    val voiceData by vm.voiceData.collectAsStateWithLifecycle()
    val review by vm.voiceReview.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val draft by vm.draft.collectAsStateWithLifecycle()
    val textFocus = remember { FocusRequester() }
    var showKeyboard by remember { mutableStateOf(false) }
    var voiceMode by rememberSaveable { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    var drag by remember { mutableStateOf(Offset.Zero) }
    var target by remember { mutableStateOf<VoiceTarget?>(null) }
    val result = rememberUpdatedState<(String, Boolean) -> Unit> { text, send -> vm.sendSpeech(text, send, target); if (!send) { voiceMode = false; showKeyboard = true } }
    val controller = remember { controllerFactory(context.applicationContext) { text, send -> result.value(text, send) } }
    val state by controller.flow.collectAsStateWithLifecycle()
    val overlayCallback = rememberUpdatedState(onOverlay)
    val release = remember(controller) { { discarded: Boolean -> controller.release(discarded) } }
    val capturing = state.phase == VoicePhase.STARTING || state.phase == VoicePhase.RECORDING
    SideEffect { overlayCallback.value(if (capturing) VoiceOverlayState(state, cancel, drag, release) else null) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(state.phase, cancel) { if (state.phase == VoicePhase.RECORDING) haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { voiceMode = true; controller.retry(); controller.prepare() } else permissionDenied = true
    }
    fun toggle() {
        if (voiceMode) { if (capturing) controller.release(cancel = true); voiceMode = false; showKeyboard = true }
        else {
            beforeVoice()
            keyboard?.hide()
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { voiceMode = true; controller.retry(); controller.prepare() }
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) controller.release(cancel = true)
            if (event == Lifecycle.Event.ON_RESUME && controller.flow.value.error?.contains("权限") == true && ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) controller.retry()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); controller.close(); overlayCallback.value(null) }
    }
    LaunchedEffect(voiceMode) { if (voiceMode) controller.prepare() else if (showKeyboard) { textFocus.requestFocus(); keyboard?.show(); showKeyboard = false } }
    LaunchedEffect(enabled) { if (!enabled) controller.release(cancel = true) }
    LaunchedEffect(voiceData?.epoch, voiceData?.generation) {
        val original = target
        if (original != null && (voiceData?.epoch != original.epoch || voiceData?.generation != original.generation)) controller.release(cancel = true)
    }
    review?.let { text -> AlertDialog(onDismissRequest = { vm.voiceReview.value = null }, title = { Text("语音文字已保留") },
        text = { Column(Modifier.heightIn(max = 350.dp).verticalScroll(rememberScrollState())) {
            Text("当前草稿与语音合计超过5000字。原输入保留，可以复制这段文字后分段发送。", fontSize = 13.sp, color = Muted)
            androidx.compose.foundation.text.selection.SelectionContainer { Text(text, Modifier.padding(top = 12.dp), fontSize = 16.sp) }
        } }, confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(text)); vm.voiceReview.value = null }) { Text("复制语音文字") } },
        dismissButton = { TextButton(onClick = { vm.voiceReview.value = null }) { Text("关闭") } }) }
    BackHandler(voiceMode || state.phase == VoicePhase.FINISHING || state.phase == VoicePhase.CANCELLING) { controller.release(cancel = true); voiceMode = false }
    if (state.phase == VoicePhase.FINISHING || state.phase == VoicePhase.CANCELLING) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (state.phase == VoicePhase.CANCELLING) "正在结束这段语音…" else "正在转写…", Modifier.weight(1f), fontSize = 13.sp, color = Muted)
        if (state.phase == VoicePhase.FINISHING) TextButton(onClick = { controller.release(cancel = true) }) { Text("取消转写") }
    }
    if (voiceMode && state.error != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(state.error.orEmpty(), Modifier.weight(1f), fontSize = 13.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { if (state.error.orEmpty().contains("权限")) permissionDenied = true else controller.retry() }) { Text(if (state.error.orEmpty().contains("权限")) "去授权" else "重试") }
    }
    // Keep this node and its layout alive during capture so the original pointer retains ownership.
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 4.dp else 8.dp).graphicsLayer { alpha = if (capturing) 0f else 1f }
        .then(if (capturing) Modifier.clearAndSetSemantics { } else Modifier)
        .shadow(4.dp, RoundedCornerShape(26.dp), ambientColor = Kraft, spotColor = Kraft).background(CardPaper, RoundedCornerShape(26.dp)).border(1.dp, Line, RoundedCornerShape(26.dp)).padding(4.dp)) {
        if (voiceMode && draft.isNotBlank()) Text("已有文字：$draft", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (voiceMode) {
            VoiceHoldButton(state, enabled, { target = vm.voiceTarget(); cancel = false; drag = Offset.Zero; if (target == null) { vm.mediaNotice("数据正在准备，请稍后再试"); false } else controller.start() }, release, { cancel = it }, Modifier.fillMaxWidth().padding(8.dp), dragged = { drag = it })
        } else {
            TextField(draft, vm::changeDraft, Modifier.fillMaxWidth().focusRequester(textFocus).heightIn(min = 56.dp, max = if (compact) 88.dp else 140.dp), enabled = "chat-clear" !in busy,
                placeholder = { Text("说点什么…", fontSize = 15.sp, color = Muted) }, maxLines = if (compact) 2 else 5,
                colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledContainerColor = Color.Transparent, disabledIndicatorColor = Color.Transparent, cursorColor = Rust), textStyle = MaterialTheme.typography.bodyMedium)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ComposerMode("完整权限", controls?.fullAccess == true, controls != null && "chat-full-access" !in busy && !capturing && "chat-clear" !in busy, vm::toggleFullAccess)
                ComposerMode("智能", controls?.contextMode == "balanced", controls != null && "chat-smart" !in busy && !capturing && "chat-clear" !in busy, vm::toggleSmart)
            }
            IconButton(onClick = image, enabled = enabled && !capturing, modifier = Modifier.size(48.dp).semantics { contentDescription = if (expanded) "收起更多输入方式" else "更多输入方式" }) {
                Box(Modifier.size(24.dp).border(1.5.dp, Rust, RoundedCornerShape(50)), contentAlignment = Alignment.Center) { ReiconIcon(if (expanded) "close" else "plus", Modifier.size(18.dp)) }
            }
            IconButton(onClick = ::toggle, enabled = !capturing && (voiceMode || enabled), modifier = Modifier.size(48.dp).semantics { contentDescription = if (voiceMode) "切换键盘输入" else "语音转文字" }) { ReiconIcon(if (voiceMode) "keyboard" else "voice") }
            trailing()
        }
    }
    if (permissionDenied) AlertDialog(onDismissRequest = { permissionDenied = false }, title = { Text("需要麦克风权限") },
        text = { Text("只在你按住说话时录音，语音在手机内识别，不保存录音。请在应用权限中允许麦克风；系统的麦克风总开关也需要打开。") },
        confirmButton = { TextButton(onClick = { permissionDenied = false; context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("打开应用权限") } },
        dismissButton = { TextButton(onClick = { permissionDenied = false }) { Text("暂时不用") } })
}

@Composable private fun ComposerMode(label: String, selected: Boolean, enabled: Boolean, click: () -> Unit) {
    FilterChip(selected = selected, onClick = click, enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label; stateDescription = if (selected) "已开启" else "未开启" },
        label = { Text(label, fontSize = 13.sp, maxLines = 1) }, shape = RoundedCornerShape(18.dp),
        colors = FilterChipDefaults.filterChipColors(containerColor = CardPaper, labelColor = Muted, selectedContainerColor = Rust, selectedLabelColor = CardPaper),
        border = BorderStroke(1.dp, Rust.copy(alpha = if (selected) .45f else .18f)))
}

@Composable fun VoiceHoldButton(state: VoiceState, enabled: Boolean, start: () -> Boolean, release: (Boolean) -> Unit, cancellation: (Boolean) -> Unit, modifier: Modifier = Modifier, dragged: (Offset) -> Unit = {}) {
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    val returnThreshold = with(LocalDensity.current) { 48.dp.toPx() }
    val currentStart by rememberUpdatedState(start)
    val currentRelease by rememberUpdatedState(release)
    val currentCancel by rememberUpdatedState(cancellation)
    val currentDrag by rememberUpdatedState(dragged)
    val currentPhase by rememberUpdatedState(state.phase)
    Box(modifier.heightIn(min = 52.dp).background(Soft, RoundedCornerShape(16.dp)).semantics {
        contentDescription = "按住说话，上滑取消"; role = Role.Button
        onClick(label = "开始或结束语音") { if (!enabled) false else if (currentPhase == VoicePhase.RECORDING || currentPhase == VoicePhase.STARTING) { currentRelease(false); true } else currentStart() }
        customActions = listOf(CustomAccessibilityAction("取消这段语音") { currentRelease(true); true })
    }.pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!currentStart()) return@awaitEachGesture
            down.consume()
            var released = false
            var cancelled = false
            try {
                do {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    cancelled = down.position.y - change.position.y > if (cancelled) returnThreshold else threshold
                    currentDrag(change.position - down.position)
                    currentCancel(cancelled); change.consume()
                    if (!change.pressed) { currentRelease(cancelled); released = true; break }
                } while (event.changes.any { it.pressed })
            } finally { if (!released) currentRelease(true); currentCancel(false); currentDrag(Offset.Zero) }
        }
    }, contentAlignment = Alignment.Center) {
        Text(when (state.phase) { VoicePhase.PREPARING, VoicePhase.IDLE -> "正在准备语音…"; VoicePhase.STARTING -> "正在打开麦克风…"; VoicePhase.RECORDING -> "松手发送，上滑取消"; VoicePhase.FINISHING -> "正在转写…"; VoicePhase.CANCELLING -> "正在结束…"; VoicePhase.ERROR -> "点上方重试"; else -> "按住说话" }, fontSize = 16.sp, color = Rust, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
