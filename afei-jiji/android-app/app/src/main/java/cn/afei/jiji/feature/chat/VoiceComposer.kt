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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.abs
import kotlin.math.sin

@Composable fun VoiceComposer(vm: ChatViewModel, enabled: Boolean, image: () -> Unit, controllerFactory: (Context, (String, Boolean) -> Unit) -> VoiceInputController = { context, result -> VoiceInputController({ OfflineSpeech(context) }, { MicrophoneCapture(context) }, result) }, trailing: @Composable RowScope.() -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val busy by vm.busy.collectAsStateWithLifecycle()
    val voiceData by vm.voiceData.collectAsStateWithLifecycle()
    val review by vm.voiceReview.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val draft by vm.draft.collectAsStateWithLifecycle()
    val textFocus = remember { FocusRequester() }
    var showKeyboard by remember { mutableStateOf(false) }
    var voiceMode by rememberSaveable { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    var cancel by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<VoiceTarget?>(null) }
    val result = rememberUpdatedState<(String, Boolean) -> Unit> { text, send -> vm.sendSpeech(text, send, target); if (!send) { voiceMode = false; showKeyboard = true } }
    val controller = remember { controllerFactory(context.applicationContext) { text, send -> result.value(text, send) } }
    val state by controller.flow.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { voiceMode = true; controller.prepare() } else permissionDenied = true
    }
    fun toggle() {
        if (voiceMode) { controller.release(cancel = true); voiceMode = false; showKeyboard = true }
        else {
            keyboard?.hide()
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { voiceMode = true; controller.prepare() }
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(controller, lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) controller.release(cancel = true) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); controller.close() }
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
    BackHandler(voiceMode) { controller.release(cancel = true); voiceMode = false }
    val recording = state.phase == VoicePhase.RECORDING || state.phase == VoicePhase.FINISHING
    if (recording) VoiceFeedback(state, cancel)
    if (voiceMode && state.error != null) Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(state.error.orEmpty(), Modifier.weight(1f), fontSize = 13.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.error)
        TextButton(onClick = { if (state.error.orEmpty().contains("权限")) permissionDenied = true else controller.retry() }) { Text(if (state.error.orEmpty().contains("权限")) "去授权" else "重试") }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).background(Color.White, RoundedCornerShape(24.dp)).padding(8.dp)) {
        if (!voiceMode) TextField(draft, vm::changeDraft, Modifier.fillMaxWidth().focusRequester(textFocus).heightIn(min = 52.dp, max = 140.dp), enabled = "chat-clear" !in busy,
            placeholder = { Text("说点什么…", fontSize = 15.sp) }, maxLines = 5,
            colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent, focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), textStyle = MaterialTheme.typography.bodyMedium)
        else if (draft.isNotBlank()) Text("已有文字：$draft", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), fontSize = 12.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = image, enabled = enabled && !recording, modifier = Modifier.size(48.dp).semantics { contentDescription = "添加图片" }) { SketchIcon("image") }
            if (voiceMode) {
                VoiceHoldButton(state, enabled, { target = vm.voiceTarget(); cancel = false; if (target == null) { vm.mediaNotice("数据正在准备，请稍后再试"); false } else controller.start() }, { controller.release(it) }, { cancel = it }, Modifier.weight(1f))
                IconButton(onClick = ::toggle, enabled = !recording, modifier = Modifier.size(48.dp).semantics { contentDescription = "切换键盘输入" }) { SketchIcon("keyboard") }
            } else {
                Text("随手记，慢慢说", Modifier.weight(1f).padding(start = 5.dp), fontSize = 12.sp, color = Muted)
                IconButton(onClick = ::toggle, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = "语音转文字" }) { SketchIcon("voice") }
                trailing()
            }
        }
        if (voiceMode && !recording) Text("普通话 · 本机识别 · 最长60秒", Modifier.align(Alignment.CenterHorizontally).padding(bottom = 5.dp), fontSize = 11.sp, color = Muted)
    }
    if (permissionDenied) AlertDialog(onDismissRequest = { permissionDenied = false }, title = { Text("需要麦克风权限") },
        text = { Text("只在你按住说话时录音，语音在手机内识别，不保存录音。请在应用权限中允许麦克风；系统的麦克风总开关也需要打开。") },
        confirmButton = { TextButton(onClick = { permissionDenied = false; context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("打开应用权限") } },
        dismissButton = { TextButton(onClick = { permissionDenied = false }) { Text("暂时不用") } })
}

@Composable fun VoiceHoldButton(state: VoiceState, enabled: Boolean, start: () -> Boolean, release: (Boolean) -> Unit, cancellation: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val threshold = with(LocalDensity.current) { 64.dp.toPx() }
    val currentStart by rememberUpdatedState(start)
    val currentRelease by rememberUpdatedState(release)
    val currentCancel by rememberUpdatedState(cancellation)
    val currentPhase by rememberUpdatedState(state.phase)
    Box(modifier.heightIn(min = 52.dp).background(Soft, RoundedCornerShape(16.dp)).semantics {
        contentDescription = "按住说话，上滑取消"; role = Role.Button
        onClick(label = "开始或结束语音") { if (!enabled) false else { if (currentPhase == VoicePhase.RECORDING) currentRelease(false) else currentStart(); true } }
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
                    cancelled = down.position.y - change.position.y > threshold
                    currentCancel(cancelled); change.consume()
                    if (!change.pressed) { currentRelease(cancelled); released = true; break }
                } while (event.changes.any { it.pressed })
            } finally { if (!released) currentRelease(true); currentCancel(false) }
        }
    }, contentAlignment = Alignment.Center) {
        Text(when (state.phase) { VoicePhase.PREPARING, VoicePhase.IDLE -> "正在准备语音…"; VoicePhase.RECORDING -> "松手发送，上滑取消"; VoicePhase.FINISHING -> "正在识别…"; VoicePhase.ERROR -> "点上方重试"; else -> "按住说话" }, fontSize = 16.sp, color = Forest)
    }
}

@Composable fun VoiceFeedback(state: VoiceState, cancel: Boolean) {
    val color = if (cancel) Color(0xFF9D5B42) else Forest
    Column(Modifier.fillMaxWidth().heightIn(min = 190.dp).background(Brush.verticalGradient(listOf(Paper.copy(alpha = 0f), Soft, color.copy(alpha = .24f)))).padding(horizontal = 25.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (cancel) "松手取消" else if (state.phase == VoicePhase.FINISHING) "正在识别这段话…" else "松手发送，上滑取消", color = color, fontSize = 16.sp)
        Text(if (cancel) "这段语音不会发送" else state.text.ifBlank { "正在听你说…" }, fontSize = 17.sp, color = Ink, lineHeight = 26.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Canvas(Modifier.fillMaxWidth(.85f).height(40.dp).semantics { contentDescription = "录音音量" }) {
            repeat(41) { i ->
                val x = size.width * i / 40f
                val height = 4.dp.toPx() + size.height * state.level * (.25f + .75f * abs(sin(i * 1.7f)))
                drawLine(color.copy(alpha = .35f + .65f * (1f - abs(i - 20) / 20f)), Offset(x, (size.height - height) / 2), Offset(x, (size.height + height) / 2), 2.dp.toPx(), StrokeCap.Round)
            }
        }
        Text(if (state.seconds >= 50) "还可说 ${60 - state.seconds} 秒" else "${state.seconds} 秒", color = color, fontSize = 12.sp)
    }
}
