package cn.afei.jiji.feature.notes

import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.composed
import androidx.compose.ui.res.imageResource
import cn.afei.jiji.R

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.Note
import kotlinx.coroutines.delay

@Composable fun NotesGrid(vm: NotesViewModel) {
    val rows = vm.notes.collectAsLazyPagingItems()
    val query by vm.query.collectAsStateWithLifecycle()
    val editor by vm.editing.collectAsStateWithLifecycle()
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<List<Note>>(emptyList()) }
    val positions = remember { mutableMapOf<String, LayoutCoordinates>() }
    val entered = remember { mutableSetOf<String>() }
    val motion = rememberMotionEnabled()
    val fontScale = LocalDensity.current.fontScale
    val loaded = rows.itemSnapshotList.items
    LaunchedEffect(loaded, editor != null) { if (editor == null) frozen = loaded }
    Column(Modifier.fillMaxSize()) {
        // A paper search pill; tapping it opens the search field in place.
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 6.dp).heightIn(min = 44.dp).background(CardPaper, RoundedCornerShape(22.dp))
            .border(1.dp, Line, RoundedCornerShape(22.dp)).bouncyClickable(pressedScale = .98f) { searchOpen = !searchOpen }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ReiconIcon("search", Modifier.size(17.dp), Muted)
            Spacer(Modifier.width(8.dp))
            Text(if (query.isBlank()) "查找" else "查找：$query", color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
            Text("${frozen.size} 张", style = NoteHandStyle)
        }
        if (searchOpen) Field("查找标题或内容", query, { vm.query.value = it })
        LazyVerticalGrid(columns = GridCells.Adaptive(150.dp * fontScale), modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(top = 16.dp, bottom = 120.dp)) {
            if (frozen.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyState(if (query.isBlank()) "想到什么，写张小字条吧。" else "没有找到相关字条。") }
            itemsIndexed(frozen, key = { _, note -> note.meta.id }) { index, note ->
                if (editor == null && index >= frozen.size - 6 && index < rows.itemCount) rows[index]
                val appear = remember(note.meta.id) { Animatable(if (!motion || note.meta.id in entered) 1f else 0f) }
                LaunchedEffect(note.meta.id, motion) {
                    if (entered.add(note.meta.id) && motion) { delay(minOf(index, 5) * 40L); appear.animateTo(1f, spring(dampingRatio = .85f, stiffness = 500f)) }
                    else appear.snapTo(1f)
                    positions[note.meta.id]?.takeIf { it.isAttached }?.boundsInWindow()?.let { vm.sourceBounds(note.meta.id, it.left, it.top, it.width, it.height) }
                }
                DisposableEffect(note.meta.id) { onDispose { positions.remove(note.meta.id); vm.sourceBounds(note.meta.id, 0f, 0f, 0f, 0f) } }
                // Neighbours lean opposite ways; how far each leans comes from the note itself.
                val tilt = remember(note.meta.id, index) { kotlin.math.abs(stickyTilt(note.meta.id)) * if (index % 2 == 0) -1f else 1f }
                val paper = remember(note.meta.id) { stickyColor(note.meta.id) }
                val tape = remember(note.meta.id) { listOf(TapeCream, TapeKraft, TapeRust)[Math.floorMod(note.meta.id.hashCode() / 3, 3)] }
                // Notes are stuck down: they drop in with a little extra tilt that settles onto their resting angle.
                // Like a board pasted by hand, every other note sits a little lower and nudged sideways, so the tapes and corners overlap their neighbours.
                Column(Modifier.fillMaxWidth().heightIn(min = 140.dp).graphicsLayer {
                    alpha = appear.value.coerceIn(0f, 1f)
                    translationY = (1f - appear.value) * 22.dp.toPx() + (if (index % 2 == 1) 18.dp.toPx() else 0f)
                    translationX = (if (index % 2 == 0) 5.dp else (-5).dp).toPx()
                    rotationZ = tilt + (1f - appear.value) * tilt * 2.5f
                    val pop = .92f + .08f * appear.value; scaleX = pop; scaleY = pop
                }.onGloballyPositioned {
                    val rect = it.boundsInWindow(); positions[note.meta.id] = it
                    vm.sourceBounds(note.meta.id, rect.left, rect.top, rect.width, rect.height)
                }
                    // Most notes are taped down; every third one is held by a paper clip instead, as on the reference board.
                    .then(if (Math.floorMod(note.meta.id.hashCode(), 3) == 2) Modifier.paperClip() else Modifier.washiTape(tape, at = if (index % 2 == 0) .3f else .7f, width = 48.dp, height = 16.dp, angle = -tilt * 2f, rise = 7.dp))
                    .paperCard(paper, torn = false, corner = 3.dp, lift = 3.dp, border = false).bouncyClickable(pressedScale = .95f) {
                        val r = positions[note.meta.id]?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero
                        vm.open(note, r.left, r.top, r.width, r.height)
                    }.padding(14.dp)) {
                    Text(note.title, style = NoteHandStyle.copy(color = Ink, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    Text(note.body, style = NoteHandStyle.copy(color = Ink.copy(alpha = .8f), fontSize = 15.sp, lineHeight = 22.sp), maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
                    Text(java.time.Instant.ofEpochMilli(note.meta.updatedAt).atZone(java.time.ZoneId.of(note.meta.updatedZone)).toLocalDate().toString(), style = NoteHandStyle.copy(fontSize = 12.sp, color = Ink.copy(alpha = .55f)))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun NoteEditorHost(vm: NotesViewModel) {
    val frame by vm.editing.collectAsStateWithLifecycle()
    val closing by vm.closing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val conflict by vm.conflict.collectAsStateWithLifecycle()
    val currentVersion by vm.currentVersion.collectAsStateWithLifecycle()
    val sourceAvailable by vm.sourceAvailable.collectAsStateWithLifecycle()
    val f = frame ?: return
    var menu by remember(f.draft.id) { mutableStateOf(false) }
    var confirmDelete by remember(f.draft.id) { mutableStateOf(false) }
    var confirmDiscard by remember(f.draft.id) { mutableStateOf(false) }
    val progress = remember(f.draft.id) { Animatable(0f) }
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    val bodyFocus = remember { FocusRequester() }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, f.draft.id) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event -> if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) vm.persistDraft() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val saving = "save-note" in busy || "delete-note" in busy
    Dialog(onDismissRequest = { if (!saving) vm.close() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        fun close() { keyboard?.hide(); focus.clearFocus(); vm.close() }
        LaunchedEffect(f.draft.id, closing) {
            if (closing) { progress.animateTo(0f, tween(230)); vm.closed() }
            else { progress.animateTo(1f, tween(270)); if (f.initial == null) bodyFocus.requestFocus() }
        }
        val imeVisible = WindowInsets.isImeVisible
        BackHandler(enabled = !saving) { if (imeVisible) { keyboard?.hide(); focus.clearFocus() } else close() }
        Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
            val p = progress.value
            val hasSource = sourceAvailable && f.sourceWidth > 0 && f.sourceHeight > 0
            Surface(Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = if (hasSource) f.sourceWidth / size.width + (1f - f.sourceWidth / size.width) * p else .97f + .03f * p
                scaleY = if (hasSource) f.sourceHeight / size.height + (1f - f.sourceHeight / size.height) * p else .97f + .03f * p
                translationX = if (hasSource) f.sourceLeft * (1f - p) else 0f
                translationY = if (hasSource) f.sourceTop * (1f - p) else 0f
                alpha = if (hasSource) 1f else p
                clip = true
            }, color = stickyColor(f.draft.recordId ?: java.util.UUID.nameUUIDFromBytes(("note:" + f.draft.id).toByteArray()).toString()), shape = RoundedCornerShape((3f * (1f - p)).dp)) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { close() }, enabled = !saving, modifier = Modifier.semantics { contentDescription = "收起字条" }) { ReiconIcon("back", Modifier.size(20.dp)) }
                        Text("收起时保存", color = Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Box { IconButton(onClick = { menu = true }, enabled = !saving) { ReiconIcon("more") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(if (f.initial == null) "放弃这张" else "删除字条") }, onClick = { menu = false; confirmDelete = true })
                                if (f.initial != null) DropdownMenuItem(text = { Text("放弃本次编辑") }, onClick = { menu = false; confirmDiscard = true })
                                if (f.initial != null && f.draft.body.isBlank()) DropdownMenuItem(text = { Text("保留原文并收起") }, onClick = { menu = false; vm.close(keepOriginal = true) })
                            }
                        }
                    }
                    if (conflict) {
                        Text("原字条已变化，输入仍保留。可查看当前版本，或另存新字条。", color = Rust, fontSize = 14.sp)
                        Row { TextButton(onClick = vm::showCurrent) { Text("查看新版", fontSize = 12.sp) }; TextButton(onClick = { vm.close(saveAsNew = true) }) { Text("另存新字条", fontSize = 12.sp) } }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) { val titleLimit = (maxHeight * .28f).coerceIn(48.dp, 96.dp)
                    Column(Modifier.fillMaxSize()) {
                    BasicTextField(f.draft.title, { vm.update(title = it) }, Modifier.fillMaxWidth().heightIn(max = titleLimit).semantics { contentDescription = "字条标题" }.padding(vertical = 12.dp), textStyle = TextStyle(color = Ink, fontFamily = Display, fontSize = 24.sp, fontWeight = FontWeight.Bold), singleLine = false, maxLines = 2, cursorBrush = SolidColor(Rust), decorationBox = { inner -> if (f.draft.title.isEmpty()) Text("标题（可留空）", color = Ink.copy(alpha = .4f), fontFamily = Display, fontSize = 24.sp); inner() })
                    BasicTextField(f.draft.body, { vm.update(body = it) }, Modifier.fillMaxWidth().weight(1f).semantics { contentDescription = "字条正文" }.focusRequester(bodyFocus).verticalScroll(rememberScrollState()).padding(bottom = 20.dp), textStyle = TextStyle(color = Ink, fontSize = 18.sp, lineHeight = 24.sp), cursorBrush = SolidColor(Rust), decorationBox = { inner -> if (f.draft.body.isEmpty()) Text("写点什么…", color = Ink.copy(alpha = .4f), fontSize = 18.sp); inner() })
                    } }
                    Text(if (saving) "正在保存…" else "${f.draft.body.length} / 2000", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 10.dp))
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text(if (f.initial == null) "放弃这张字条？" else "删除这张字条？") }, text = { Text(if (f.initial == null) "这张草稿不会保存。" else "删除后可从回收站恢复。") }, confirmButton = { TextButton(onClick = { confirmDelete = false; if (f.initial == null) vm.discard() else vm.deleteNote() }) { Text("确认") } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
    if (confirmDiscard) AlertDialog(onDismissRequest = { confirmDiscard = false }, title = { Text("放弃本次编辑？") }, text = { Text("清理当前草稿，保留数据库中的原字条。") }, confirmButton = { TextButton(onClick = { confirmDiscard = false; vm.discard() }) { Text("确认放弃") } }, dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } })
    currentVersion?.let { latest -> AlertDialog(onDismissRequest = { vm.currentVersion.value = null }, title = { Text(latest.title) }, text = { Text(latest.body, modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) }, confirmButton = { TextButton(onClick = { vm.currentVersion.value = null }) { Text("返回草稿") } }) }
}

/** The copper paper clip from the reference artwork, clipped over the top edge of a note. Drawing only; layout and touch are unchanged. */
private fun Modifier.paperClip(): Modifier = composed {
    val clip = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.deco_clip_a)
    drawWithContent {
        drawContent()
        val h = 34.dp.toPx(); val w = h * clip.width / clip.height
        drawImage(clip, dstOffset = androidx.compose.ui.unit.IntOffset((size.width * .72f).toInt(), (-12).dp.roundToPx()), dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()), srcSize = androidx.compose.ui.unit.IntSize(clip.width, clip.height))
    }
}
