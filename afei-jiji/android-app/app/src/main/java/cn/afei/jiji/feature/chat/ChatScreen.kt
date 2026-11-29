package cn.afei.jiji.feature.chat

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import java.io.File

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.ai.AssistantText
import cn.afei.jiji.ai.ReadSource
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalFoundationApi::class)
@Composable fun ChatScreen(vm: ChatViewModel, onMemory: () -> Unit, onNote: (Note) -> Unit, onSearch: (() -> Unit)? = null,
    onVoiceOverlay: ((VoiceOverlayState?) -> Unit)? = null, voiceControllerFactory: VoiceControllerFactory = DefaultVoiceControllerFactory, inputActive: Boolean = true,
    onOpenTab: ((cn.afei.jiji.app.MainTab) -> Unit)? = null) {
    val highlights by vm.highlights.collectAsStateWithLifecycle()
    val messages = vm.messages.collectAsLazyPagingItems()
    val cards by vm.cards.collectAsStateWithLifecycle()
    val live by vm.live.collectAsStateWithLifecycle()
    val latestReply by vm.latestReply.collectAsStateWithLifecycle()
    val draft by vm.draft.collectAsStateWithLifecycle()
    val draftImages by vm.draftImages.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val scrollToTurn by vm.scrollToTurn.collectAsStateWithLifecycle()
    val pendingCount by vm.pendingCount.collectAsStateWithLifecycle()
    val inspection by vm.inspection.collectAsStateWithLifecycle()
    var pendingOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var clearOpen by remember { mutableStateOf(false) }
    var imageMenu by remember { mutableStateOf(false) }
    var voiceOverlay by remember { mutableStateOf<VoiceOverlayState?>(null) }
    var capturePath by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(3)) { uris ->
        if (uris.isNotEmpty()) vm.attachImages(context, uris)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = capturePath?.let(::File); capturePath = null
        if (success && file != null) {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.chatfiles", file)
            vm.attachImages(context, listOf(uri), capturedFile = file)
        } else file?.delete()
    }
    var sourceChoices by remember { mutableStateOf<List<ReadSource>?>(null) }
    var guidanceChoice by remember { mutableStateOf<String?>(null) }
    var quotaHistory by remember { mutableStateOf<List<ChangeEvent>?>(null) }
    val list = rememberLazyListState()
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboardManager.current
    fun chooseImage() {
        imageMenu = false
        try { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        catch (_: ActivityNotFoundException) { vm.mediaNotice("系统暂时无法打开图片选择器") }
        catch (_: SecurityException) { vm.mediaNotice("系统拒绝了图片访问，请重新选择图片") }
    }
    fun takePhoto() {
        imageMenu = false
        try {
            val directory = File(context.cacheDir, "chat-camera").apply { mkdirs() }
            val file = File.createTempFile("capture-", ".jpg", directory); capturePath = file.absolutePath
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.chatfiles", file))
        } catch (_: ActivityNotFoundException) { capturePath?.let { File(it).delete() }; capturePath = null; vm.mediaNotice("系统未提供可打开的相机") }
        catch (_: SecurityException) { capturePath?.let { File(it).delete() }; capturePath = null; vm.mediaNotice("系统拒绝了拍照，请检查相机应用权限") }
        catch (_: java.io.IOException) { capturePath?.let { File(it).delete() }; capturePath = null; vm.mediaNotice("暂时无法保存照片，请检查手机剩余空间") }
    }
    var selected by remember { mutableStateOf<Message?>(null) }
    var deleting by remember { mutableStateOf<Message?>(null) }
    var viewportHeight by remember { mutableIntStateOf(0) }
    val newestMessage = messages.itemSnapshotList.items.firstOrNull()?.meta?.id
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event -> if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) vm.persistDraft() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(messages) { snapshotFlow { messages.itemSnapshotList.items.mapNotNull { it.turnId }.distinct() }.distinctUntilChanged().collect { vm.visibleTurns.value = it } }
    LaunchedEffect(scrollToTurn, newestMessage, viewportHeight) {
        val target = scrollToTurn
        if (target != null && messages.itemSnapshotList.items.any { it.turnId == target }) {
            withFrameNanos { }
            list.scrollToItem(0)
            vm.acknowledgeScroll(target)
        }
    }
    LaunchedEffect(newestMessage, live?.text?.length, cards, viewportHeight) {
        if (messages.itemCount > 0 && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= 64 && !list.isScrollInProgress) {
            withFrameNanos { }
            list.scrollToItem(0)
        }
    }
    androidx.activity.compose.BackHandler(imageMenu) { imageMenu = false }
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
    val compact = maxHeight < 500.dp || LocalDensity.current.fontScale >= 1.5f
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).then(if (voiceOverlay != null) Modifier.clearAndSetSemantics { } else Modifier), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { PageHeader("AI 管家", "懂你一点，再懂你一点", onSearch = onSearch, compactMode = compact) }
            Box {
                ToolButton("管家更多选项", "more") { moreOpen = true }
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }, containerColor = CardPaper, shape = RoundedCornerShape(18.dp), tonalElevation = 0.dp) {
                    DropdownMenuItem(leadingIcon = { ReiconIcon("ai", Modifier.size(20.dp)) }, text = { Column { Text("记忆", fontSize = 16.sp); Text("偏好、习惯与重要事情", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; onMemory() })
                    DropdownMenuItem(leadingIcon = { ReiconIcon("note", Modifier.size(20.dp)) }, text = { Column { Text("待处理${if (pendingCount > 0) " · $pendingCount" else ""}", fontSize = 16.sp); Text("查看尚未完成的原话与操作", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; pendingOpen = true })
                    DropdownMenuItem(leadingIcon = { ReiconIcon("note", Modifier.size(20.dp)) }, text = { Column { Text("存为待处理", fontSize = 16.sp); Text("先保留当前输入，稍后处理", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; keyboard?.hide(); vm.queueDraft() }, enabled = live == null && (draft.isNotBlank() || draftImages.isNotEmpty()) && "chat-send" !in busy && "chat-clear" !in busy && "chat-images" !in busy)
                    DropdownMenuItem(leadingIcon = { ReiconIcon("note", Modifier.size(20.dp)) }, text = { Column { Text("清理对话", fontSize = 16.sp); Text("保留记忆和已有记录", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; clearOpen = true }, enabled = "chat-clear" !in busy)
                }
            }
        }
        val seen = rememberSeenSet()
        LazyColumn(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewportHeight = it.height }.semantics { contentDescription = "聊天记录" }, state = list, reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(messages.itemCount, key = messages.itemKey { it.meta.id }) { index -> messages[index]?.let { message ->
                val currentMessage = latestReply?.takeIf { it.meta.id == message.meta.id } ?: message
                val user = message.role == "user"
                val turn = message.turnId?.let(cards.turns::get)
                val active = live?.takeIf { it.messageId == message.meta.id }
                Column(Modifier.fillMaxWidth().paperEnter(message.meta.id, 0, seen), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                    Text(if (user) "我 · ${timeText(message.meta.createdAt, message.meta.createdZone)}" else "管家 · ${timeText(message.meta.createdAt, message.meta.createdZone)}", style = if (user) KickerStyle else NoteHandStyle.copy(fontSize = 12.sp), modifier = Modifier.padding(bottom = 6.dp))
                    val rawText = active?.text?.takeIf { it.isNotBlank() } ?: currentMessage.text
                    val text = if (user) rawText else AssistantText.visible(rawText)
                    // Your words sit on peach paper; the steward answers on a cream card with a hairline edge.
                    val bubble = RoundedCornerShape(18.dp, 18.dp, if (user) 4.dp else 18.dp, if (user) 18.dp else 4.dp)
                    Surface(color = if (user) Peach else CardPaper, shape = bubble, border = if (user) null else BorderStroke(1.dp, Line), shadowElevation = if (user) 0.dp else 1.dp,
                        modifier = Modifier.widthIn(max = 330.dp).combinedClickable(onClick = {}, onLongClick = { selected = currentMessage.copy(text = text) })) {
                        Column {
                            if (user && message.imageCount > 0) {
                                val photoFlow = remember(message.meta.id) { vm.imagesFor(message.meta.id) }
                                val photos by photoFlow.collectAsStateWithLifecycle(emptyList())
                                if (photos.isNotEmpty()) ChatImageStrip(photos)
                            }
                            val body = text.ifBlank { active?.phase ?: when (turn?.state) { "interrupted" -> "上次请求已中断，等待你主动继续。"; "error" -> "这次回复没有完成。"; else -> "正在处理…" } }
                            if (user || text.isBlank()) Text(body, color = Ink, fontSize = 16.sp, lineHeight = 25.sp, modifier = Modifier.padding(13.dp))
                            else AssistantBody(body, Modifier.padding(13.dp), streaming = active != null)
                        }
                    }
                    if (!user && turn != null) {
                        val sources = cards.sources[turn.id].orEmpty()
                        if (sources.isNotEmpty()) TextButton(onClick = { sourceChoices = sources }) { Text("查看参考来源 · ${sources.size}") }
                        turn.guidanceId?.takeIf { it in cards.guidance }?.let { id -> TextButton(onClick = { guidanceChoice = id }) { Text("查看方案与公开资料") } }
                        if (active != null) Text(active.phase, fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 8.dp))
                        if (turn.state == "awaiting_confirmation") {
                            val changes = cards.frozen[turn.id].orEmpty()
                            Surface(Modifier.fillMaxWidth().padding(top = 14.dp).washiTape(TapeRust, at = .86f, width = 46.dp, angle = 8f), color = StickyColors[0], shape = RoundedCornerShape(3.dp), shadowElevation = 2.dp) { Column(Modifier.padding(14.dp)) {
                                Text("确认这些变化", style = SectionTitleStyle.copy(fontSize = 16.sp))
                                changes.forEach { change ->
                                    Text(mutationText(change, cards.current[change.target]), fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
                                    if (change is Mutation.Revert) cards.events[change.batchId].orEmpty().filter { !it.undone && (change.eventId == null || it.id == change.eventId) }.forEach { event ->
                                        val before = event.beforeJson?.let { runCatching { vm.json.decodeFromString<RecordSnapshot>(it).record }.getOrNull() }
                                        Text("撤销${event.action}：${cards.current[event.targetType to event.targetId]?.let(::recordText) ?: event.summary}\n" +
                                            (before?.let { "恢复为：${recordText(it)}" } ?: "将移除这项新增记录"), fontSize = 12.sp, lineHeight = 23.sp, modifier = Modifier.padding(top = 8.dp))
                                    }
                                }
                                Row { TextButton(onClick = { vm.cancel(turn.id) }, enabled = live == null && "chat-confirm" !in busy) { Text("取消") }
                                    Button(onClick = { vm.confirm(turn.id) }, enabled = live == null && changes.isNotEmpty() && "chat-confirm" !in busy) { Text("确认修改", fontSize = 14.sp) } }
                            } }
                        }
                        val batchIds = cards.taskBatches[turn.id].orEmpty().ifEmpty { listOf(turn.batchId ?: "auto:${turn.id}") }
                        val allEvents = batchIds.flatMap { cards.events[it].orEmpty() }
                        if (allEvents.isNotEmpty() && allEvents.all { it.targetType == "quota" }) {
                            QuotaReceiptCard(allEvents, cards.current["quota" to "quota"] as? Quota, vm.json, live != null,
                                { quotaHistory = allEvents }, { (cards.current["quota" to "quota"] as? Quota)?.let(vm::edit) },
                                { event -> vm.undo(event.batchId, cards.epoch, event.id) })
                        } else batchIds.forEachIndexed { step, batchId ->
                        val events = cards.events[batchId].orEmpty()
                        if (events.isNotEmpty()) {
                            // What actually changed comes back as a small receipt.
                            Column(Modifier.fillMaxWidth().padding(top = 10.dp).paperCard(seed = step + 31).padding(horizontal = 12.dp, vertical = 14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Text(if (batchIds.size > 1) "实际记录 · 第${step + 1}步 · ${events.size} 项" else "实际记录 · ${events.size} 项", style = KickerStyle.copy(color = Kraft, fontSize = 12.sp), modifier = Modifier.weight(1f))
                                    if (events.size > 1) TextButton(onClick = { vm.undo(batchId, cards.epoch) }, enabled = events.any { !it.undone } && live == null) { Text("撤销整组", fontSize = 12.sp) } }
                                events.forEachIndexed { i, event ->
                                    val record = cards.current[event.targetType to event.targetId]
                                    if (i > 0) DashedRule(Modifier.padding(vertical = 9.dp))
                                    Row(verticalAlignment = Alignment.Top) {
                                        Column(Modifier.weight(1f).clickable(enabled = record != null && record.meta.deletedAt == null && record !is Memory) { if (record is Note) onNote(record) else record?.let(vm::edit) }) {
                                            Text(if (event.undone) "已撤销 · ${event.action}" else event.action, fontSize = 12.sp, color = Muted)
                                            Text(record?.let(::recordText) ?: event.summary, fontSize = 14.sp, lineHeight = 23.sp,
                                                maxLines = if (record is LedgerEntry || record is Measurement) Int.MAX_VALUE else 4, modifier = Modifier.padding(top = 5.dp))
                                            if (record is Plan && record.meta.deletedAt == null) PlanSchedule(record).nextDay(java.time.LocalDate.parse(record.startDate))?.let { next -> Text("首次安排：${cn.afei.jiji.ai.DateFacts.label(next)}", fontSize = 12.sp, color = Rust) }
                                            if (record?.meta?.deletedAt != null) Text("当前在回收站", fontSize = 12.sp, color = Muted)
                                            else if (record != null && record.meta.version != event.afterVersion && !event.undone) Text("后来有更新，显示的是当前记录", fontSize = 12.sp, color = Muted)
                                        }
                                        TextButton(onClick = { vm.undo(batchId, cards.epoch, event.id) }, enabled = !event.undone && live == null && (event.targetType != "memory" || event.beforeJson == null)) { Text("撤销", fontSize = 12.sp) }
                                    }
                                }
                            }
                        }
                        }
                        if (turn.state in setOf("error", "interrupted") && active == null) {
                            if (turn.error == null || message.text.trim() != turn.error.trim()) Text(turn.error ?: "上次请求中断，没有自动重发。", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 8.dp))
                            val task = StewardTask.read(vm.json, turn)
                            if (turn.error?.startsWith("备份中的") != true) TextButton(onClick = { vm.retry(turn.id) }, enabled = live == null && "chat-retry" !in busy) { Text(if (task.intent?.quotaOnly == true && allEvents.isNotEmpty()) "重新核对配额" else if (allEvents.isNotEmpty() && task.intent != null && !task.complete && task.pending.isNotEmpty()) "继续剩余步骤" else if (allEvents.isEmpty()) "主动重试" else "只补回复", fontSize = 14.sp) }
                        }
                    }
                }
            } }
            if (messages.itemCount == 0 && messages.loadState.refresh is LoadState.NotLoading) item { EditorialHighlights(seen, highlights, onNote, onOpenTab) { vm.changeDraft(it) } }
            if (messages.loadState.append is LoadState.Loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (messages.loadState.refresh is LoadState.Error || messages.loadState.append is LoadState.Error) item { TextButton(onClick = { messages.retry() }) { Text("重新读取聊天记录") } }
        }
        if (draftImages.isNotEmpty()) {
            Column(Modifier.graphicsLayer { alpha = if (voiceOverlay == null) 1f else 0f }.then(if (voiceOverlay != null) Modifier.clearAndSetSemantics { } else Modifier)) {
            ChatImageStrip(draftImages, vm::removeImage, compact = compact)
            Text(if (compact) "图片需支持识图的模型" else "图片需要所选 AI 模型支持识图", fontSize = 12.sp, lineHeight = 16.sp, color = Muted, modifier = Modifier.padding(horizontal = 20.dp))
            }
        }
        VoiceComposer(vm, enabled = inputActive && live == null && "chat-send" !in busy && "chat-clear" !in busy && "chat-images" !in busy, compact = compact,
            image = { keyboard?.hide(); imageMenu = !imageMenu }, expanded = imageMenu,
            beforeVoice = { imageMenu = false }, onOverlay = { voiceOverlay = it; onVoiceOverlay?.invoke(it) }, controllerFactory = voiceControllerFactory) {
            IconButton(onClick = { if (live != null) vm.engine.stop() else { keyboard?.hide(); vm.send() } }, enabled = live != null || ((draft.isNotBlank() || draftImages.isNotEmpty()) && "chat-send" !in busy && "chat-clear" !in busy && "chat-images" !in busy), modifier = Modifier.size(48.dp).semantics { contentDescription = if (live != null) "停止回复" else "发送消息" }) {
                if (live != null) Text("停止", fontSize = 14.sp, color = Rust) else Box(Modifier.size(38.dp).background(Orange, RoundedCornerShape(19.dp)), contentAlignment = Alignment.Center) { ReiconIcon("send", Modifier.size(19.dp), CardPaper) }
            }
        }
        if (imageMenu && compact) Box(Modifier.fillMaxWidth().wrapContentSize(Alignment.BottomEnd)) {
            DropdownMenu(expanded = true, onDismissRequest = { imageMenu = false }, containerColor = CardPaper, shape = RoundedCornerShape(18.dp)) {
                DropdownMenuItem(text = { Text("拍照") }, leadingIcon = { ReiconIcon("camera") }, onClick = ::takePhoto)
                DropdownMenuItem(text = { Text("相册") }, leadingIcon = { ReiconIcon("image") }, onClick = ::chooseImage)
            }
        }
        if (imageMenu && !compact) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Triple("拍照", "camera", ::takePhoto), Triple("相册", "image", ::chooseImage)).forEach { (label, icon, action) ->
                Row(Modifier.weight(1f).heightIn(min = if (compact) 48.dp else 72.dp).paperCard(torn = false, corner = 14.dp).bouncyClickable(onClick = action).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) { ReiconIcon(icon, Modifier.size(22.dp)); Text(label, fontSize = 14.sp, color = Rust) }
            }
        }
    }
    if (onVoiceOverlay == null) VoiceRecordingOverlay(voiceOverlay)
    }
    if (clearOpen) AlertDialog(onDismissRequest = { clearOpen = false }, title = { Text("清理这段对话？") },
        text = { Text("旧聊天将从列表移除，也不再进入聊天上下文。正在处理的请求和未确认操作会取消。已有记忆、账目、计划、字条和健康记录保留。") },
        confirmButton = { TextButton(onClick = { clearOpen = false; pendingOpen = false; sourceChoices = null; guidanceChoice = null; selected = null; deleting = null; vm.clearConversation() }) { Text("清理对话") } },
        dismissButton = { TextButton(onClick = { clearOpen = false }) { Text("取消") } })
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
    if (pendingOpen) PendingSheet(vm) { pendingOpen = false }
    quotaHistory?.let { events -> QuotaHistorySheet(events, vm.json) { quotaHistory = null } }
    sourceChoices?.let { sources -> SourceChoices(sources, cards.current, { sourceChoices = null; vm.inspectSource(it) }, { sourceChoices = null }) }
    guidanceChoice?.let { id -> cards.guidance[id]?.let { GuidanceReportSheet(it) { guidanceChoice = null } } }
    inspection?.let { value -> SourceInspectionSheet(value, { record ->
        vm.inspection.value = null
        when (record) { is Note -> onNote(record); is Memory -> onMemory(); is Message -> Unit; else -> vm.edit(record) }
    }, { vm.inspection.value = null }) }
    selected?.let { message -> AlertDialog(onDismissRequest = { selected = null }, title = { Text("聊天记录") }, text = { Text("可以复制正文，或移到回收站。删除后关联印象立即失效。", fontSize = 16.sp) },
        confirmButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(if (message.role == "assistant") cn.afei.jiji.ai.AssistantMarkdown.plainText(message.text) else message.text)); selected = null }) { Text("复制") } },
        dismissButton = { TextButton(onClick = { deleting = message; selected = null }) { Text("删除") } }) }
    deleting?.let { message -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除这条聊天？") }, text = { Text("原来的业务记录保留。聊天可以从回收站恢复。") },
        confirmButton = { TextButton(onClick = { vm.deleteMessage(message); deleting = null }) { Text("移到回收站") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }) }
}

/**
 * The empty steward page reads like a magazine's first spread: your own latest bill, next plan and newest sticky note as torn strips,
 * or, before you have any records, three short guides to get started.
 */
@Composable private fun EditorialHighlights(seen: MutableSet<Any>, records: TodayHighlights?, onNote: (Note) -> Unit,
    onOpenTab: ((cn.afei.jiji.app.MainTab) -> Unit)?, fill: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("今日亮点", style = SectionTitleStyle.copy(fontSize = 15.sp, fontFamily = null)); Text("  ·  EDITORIAL HIGHLIGHTS", style = KickerStyle)
        }
        when {
            records == null -> Unit
            !records.empty -> RecordStrips(seen, records, onNote, onOpenTab)
            else -> GuideStrips(seen, fill)
        }
    }
}

/** A torn clipping pinned at its own slight angle with a scrap of tape, like the strips on the reference's first page. */
@Composable private fun HighlightStrip(key: String, index: Int, seen: MutableSet<Any>, title: String, body: String, description: String, onClick: () -> Unit) {
    val tape = listOf(TapeRust, TapeKraft, TapeCream)[index % 3]
    val tilt = listOf(-1.6f, 1.1f, -.7f)[index % 3]
    Row(Modifier.padding(top = if (index == 0) 16.dp else 12.dp, start = if (index % 2 == 1) 10.dp else 0.dp, end = if (index % 2 == 0) 8.dp else 0.dp).fillMaxWidth()
        .paperEnter(key, index, seen)
        .graphicsLayer { rotationZ = tilt }
        .washiTape(tape, at = if (index % 2 == 0) .9f else .1f, width = 40.dp, height = 14.dp, angle = if (index % 2 == 0) 9f else -7f)
        .paperCard(seed = index + 41, lift = 3.dp).bouncyClickable(pressedScale = .97f, onClick = onClick)
        .semantics { contentDescription = description }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp, end = 10.dp).size(7.dp).background(if (index == 0) Orange else Rust, androidx.compose.foundation.shape.CircleShape))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (body.isNotBlank()) Text(body, color = Muted, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        ReiconIcon("next", Modifier.padding(top = 4.dp).size(14.dp), Kraft)
    }
}

/** Your own latest records, each opening where it lives. */
@Composable private fun RecordStrips(seen: MutableSet<Any>, records: TodayHighlights, onNote: (Note) -> Unit, onOpenTab: ((cn.afei.jiji.app.MainTab) -> Unit)?) {
    var index = 0
    records.bill?.let { bill ->
        val sign = when (bill.type) { LedgerType.EXPENSE -> "-"; LedgerType.INCOME, LedgerType.REFUND -> "+"; LedgerType.TRANSFER -> "" }
        val kind = when (bill.type) { LedgerType.EXPENSE -> "支出"; LedgerType.INCOME -> "收入"; LedgerType.REFUND -> "退款"; LedgerType.TRANSFER -> "转账" }
        val day = runCatching { java.time.LocalDate.parse(bill.occurredDate).let { "${it.monthValue}月${it.dayOfMonth}日" } }.getOrDefault(bill.occurredDate)
        val what = bill.note.ifBlank { bill.category }
        val title = "最近一笔：$what $sign¥${Money.format(bill.cents)}"
        val body = listOfNotNull(bill.category.takeIf { it != what && it != kind }, kind, day + (bill.occurredTime?.let { " $it" } ?: "")).joinToString(" · ")
        HighlightStrip("highlight-bill", index++, seen, title, body, "$title，$body，打开记账") { onOpenTab?.invoke(cn.afei.jiji.app.MainTab.LEDGER) }
    }
    records.next?.let { next ->
        val clock = next.displayClock?.let { c -> val h = c.take(2).toIntOrNull() ?: 0; (if (h < 12) "上午 " else "下午 ") + c + " " } ?: ""
        val title = "下一项：$clock${next.plan.title}"
        val body = "今天还有 ${records.openToday} 项待完成"
        HighlightStrip("highlight-plan", index++, seen, title, body, "$title，$body，打开计划") { onOpenTab?.invoke(cn.afei.jiji.app.MainTab.PLAN) }
    }
    records.note?.let { note ->
        val title = "最新小字条：" + note.title.ifBlank { note.body.lineSequence().firstOrNull().orEmpty() }
        val body = note.body.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")
        HighlightStrip("highlight-note", index++, seen, title, body, "$title，打开字条") { onNote(note) }
    }
}

/**
 * With no records yet, three guide clippings show what you can say.
 * Tapping one only fills the input with an example; nothing is sent until you send it.
 */
@Composable private fun GuideStrips(seen: MutableSet<Any>, fill: (String) -> Unit) {
    val features = listOf(
        Triple("记一笔", "说一句“午饭 25 元”，就记进账本。", "午饭 25 元"),
        Triple("排个计划", "“周一三五晚上跑步”，帮你排进日程。", "周一三五晚上跑步"),
        Triple("写张小字条", "想到什么先记下，稍后再整理。", "帮我记一张小字条：")
    )
    features.forEachIndexed { index, (title, body, example) ->
        HighlightStrip("highlight-$index", index, seen, title, body, "$title：$body") { fill(example) }
    }
    Text("首次使用请在“我的”接入你自己的 AI 服务。", style = NoteHandStyle, modifier = Modifier.padding(top = 18.dp))
}
