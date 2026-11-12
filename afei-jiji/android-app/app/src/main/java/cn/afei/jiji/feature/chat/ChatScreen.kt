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
    onVoiceOverlay: ((VoiceOverlayState?) -> Unit)? = null, voiceControllerFactory: VoiceControllerFactory = DefaultVoiceControllerFactory, inputActive: Boolean = true) {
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
            if (!compact) Box(Modifier.size(35.dp).background(Soft, RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) { ReiconIcon("ai", Modifier.size(22.dp)) }
            Column(Modifier.weight(1f).padding(start = if (compact) 0.dp else 10.dp)) { PageHeader("AI 管家", "懂你一点，再懂你一点", onSearch = onSearch, compactMode = compact) }
            Box {
                IconButton(onClick = { moreOpen = true }, modifier = Modifier.semantics { contentDescription = "管家更多选项" }) { ReiconIcon("more") }
                DropdownMenu(expanded = moreOpen, onDismissRequest = { moreOpen = false }, containerColor = Color.White, shape = RoundedCornerShape(18.dp), tonalElevation = 0.dp) {
                    DropdownMenuItem(leadingIcon = { ReiconIcon("ai", Modifier.size(20.dp)) }, text = { Column { Text("记忆", fontSize = 16.sp); Text("偏好、习惯与重要事情", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; onMemory() })
                    DropdownMenuItem(leadingIcon = { ReiconIcon("note", Modifier.size(20.dp)) }, text = { Column { Text("待处理${if (pendingCount > 0) " · $pendingCount" else ""}", fontSize = 16.sp); Text("查看尚未完成的原话与操作", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; pendingOpen = true })
                    DropdownMenuItem(leadingIcon = { ReiconIcon("note", Modifier.size(20.dp)) }, text = { Column { Text("存为待处理", fontSize = 16.sp); Text("先保留当前输入，稍后处理", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; keyboard?.hide(); vm.queueDraft() }, enabled = live == null && (draft.isNotBlank() || draftImages.isNotEmpty()) && "chat-send" !in busy && "chat-clear" !in busy && "chat-images" !in busy)
                    DropdownMenuItem(leadingIcon = { ReiconIcon("note", Modifier.size(20.dp)) }, text = { Column { Text("清理对话", fontSize = 16.sp); Text("保留记忆和已有记录", fontSize = 12.sp, color = Muted) } }, onClick = { moreOpen = false; clearOpen = true }, enabled = "chat-clear" !in busy)
                }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewportHeight = it.height }.semantics { contentDescription = "聊天记录" }, state = list, reverseLayout = true,
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(messages.itemCount, key = messages.itemKey { it.meta.id }) { index -> messages[index]?.let { message ->
                val currentMessage = latestReply?.takeIf { it.meta.id == message.meta.id } ?: message
                val user = message.role == "user"
                val turn = message.turnId?.let(cards.turns::get)
                val active = live?.takeIf { it.messageId == message.meta.id }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                    Text(if (user) "我 · ${timeText(message.meta.createdAt, message.meta.createdZone)}" else "管家 · ${timeText(message.meta.createdAt, message.meta.createdZone)}", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
                    val rawText = active?.text?.takeIf { it.isNotBlank() } ?: currentMessage.text
                    val text = if (user) rawText else AssistantText.visible(rawText)
                    Surface(color = if (user) Color(0xFFE0EDDB) else Color.White, shape = RoundedCornerShape(16.dp, 16.dp, if (user) 4.dp else 16.dp, if (user) 16.dp else 4.dp),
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
                            Surface(Modifier.fillMaxWidth().padding(top = 9.dp), color = Soft, shape = RoundedCornerShape(14.dp)) { Column(Modifier.padding(13.dp)) {
                                Text("确认这些变化", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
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
                            Column(Modifier.fillMaxWidth().padding(top = 10.dp).background(Color.White, RoundedCornerShape(14.dp)).border(1.dp, Soft, RoundedCornerShape(14.dp)).padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) { Text(if (batchIds.size > 1) "实际记录 · 第${step + 1}步 · ${events.size} 项" else "实际记录 · ${events.size} 项", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                    if (events.size > 1) TextButton(onClick = { vm.undo(batchId, cards.epoch) }, enabled = events.any { !it.undone } && live == null) { Text("撤销整组", fontSize = 12.sp) } }
                                events.forEachIndexed { i, event ->
                                    val record = cards.current[event.targetType to event.targetId]
                                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 9.dp), color = Soft)
                                    Row(verticalAlignment = Alignment.Top) {
                                        Column(Modifier.weight(1f).clickable(enabled = record != null && record.meta.deletedAt == null && record !is Memory) { if (record is Note) onNote(record) else record?.let(vm::edit) }) {
                                            Text(if (event.undone) "已撤销 · ${event.action}" else event.action, fontSize = 12.sp, color = Muted)
                                            Text(record?.let(::recordText) ?: event.summary, fontSize = 14.sp, lineHeight = 23.sp,
                                                maxLines = if (record is LedgerEntry || record is Measurement) Int.MAX_VALUE else 4, modifier = Modifier.padding(top = 5.dp))
                                            if (record is Plan && record.meta.deletedAt == null) PlanSchedule(record).nextDay(java.time.LocalDate.parse(record.startDate))?.let { next -> Text("首次安排：${cn.afei.jiji.ai.DateFacts.label(next)}", fontSize = 12.sp, color = Forest) }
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
            if (messages.itemCount == 0 && messages.loadState.refresh is LoadState.NotLoading) item { Column(Modifier.fillMaxWidth().padding(vertical = 40.dp)) {
                Text("今天想记点什么？", fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                Text("记一笔、安排计划，或者聊聊今天。\n首次使用请在“我的”接入你自己的 AI 服务。", color = Muted, fontSize = 16.sp, lineHeight = 27.sp, modifier = Modifier.padding(top = 12.dp))
            } }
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
                if (live != null) Text("停止", fontSize = 14.sp, color = Forest) else Box(Modifier.size(34.dp).background(Forest, RoundedCornerShape(17.dp)), contentAlignment = Alignment.Center) { ReiconIcon("send", Modifier.size(19.dp), Color.White) }
            }
        }
        if (imageMenu && compact) Box(Modifier.fillMaxWidth().wrapContentSize(Alignment.BottomEnd)) {
            DropdownMenu(expanded = true, onDismissRequest = { imageMenu = false }, containerColor = Color.White, shape = RoundedCornerShape(18.dp)) {
                DropdownMenuItem(text = { Text("拍照") }, leadingIcon = { ReiconIcon("camera") }, onClick = ::takePhoto)
                DropdownMenuItem(text = { Text("相册") }, leadingIcon = { ReiconIcon("image") }, onClick = ::chooseImage)
            }
        }
        if (imageMenu && !compact) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Triple("拍照", "camera", ::takePhoto), Triple("相册", "image", ::chooseImage)).forEach { (label, icon, action) ->
                Row(Modifier.weight(1f).heightIn(min = if (compact) 48.dp else 72.dp).background(Soft, RoundedCornerShape(18.dp)).clickable(onClick = action).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) { ReiconIcon(icon, Modifier.size(22.dp)); Text(label, fontSize = 14.sp, color = Forest) }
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
