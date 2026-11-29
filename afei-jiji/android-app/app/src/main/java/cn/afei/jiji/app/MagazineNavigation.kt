package cn.afei.jiji.app

import cn.afei.jiji.R
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

internal const val MainTabTransitionMillis = 280

internal val MainTab.shortLabel: String get() = if (this == MainTab.AI) "管家" else label

internal fun magazineTitle(tab: MainTab, notesMode: Boolean, collapsed: Boolean): String = when (tab) {
    MainTab.AI -> if (collapsed) "AI 管家" else "今天，\n想记点什么？"
    MainTab.LEDGER -> "记账"
    MainTab.PLAN -> if (notesMode) "小字条" else "计划"
    MainTab.HEALTH -> "健康"
    MainTab.ME -> "我的"
}

/**
 * The page masthead: a small dated kicker, the big serif title, and on the steward page two hand strokes under it.
 * The title drops in from the direction of travel and collapses to one line while typing.
 */
@Composable internal fun MagazineHeader(tab: MainTab, notesMode: Boolean, collapsed: Boolean, direction: Int, today: LocalDate, modifier: Modifier = Modifier) {
    val motion = rememberMotionEnabled()
    val density = LocalDensity.current
    val shortWindow = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } < 640.dp || density.fontScale >= 1.5f
    val tight = collapsed || shortWindow
    val available = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }.value - 40f
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = if (tight) 4.dp else 10.dp).testTag("magazine-header")) {
        if (!tight) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${today.monthValue}月${today.dayOfMonth}日 · 周${"一二三四五六日"[today.dayOfWeek.value - 1]}", style = KickerStyle, modifier = Modifier.weight(1f))
            // As in the reference, only the plan page carries the handwritten "page" folio; elsewhere the corner stays empty at the same height.
            Text("page", style = NoteHandStyle.copy(fontSize = 16.sp, color = Muted.copy(alpha = .85f)),
                modifier = Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = if (tab == MainTab.PLAN && !notesMode) 1f else 0f })
        }
        AnimatedContent(targetState = Triple(tab, notesMode, tight), label = "magazine-title", transitionSpec = {
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (slideInVertically(spring(dampingRatio = .8f, stiffness = 420f)) { it / 3 } + slideInHorizontally(tween(MainTabTransitionMillis)) { it / 12 * direction } + fadeIn(tween(200, 60))) togetherWith
                (fadeOut(tween(120)) + slideOutHorizontally(tween(MainTabTransitionMillis)) { -it / 14 * direction })
        }) { (current, notes, small) ->
            val title = magazineTitle(current, notes, small)
            Column {
                // Big heavy serif like the reference; the size follows the system font only up to a cap so titles never clip.
                // The steward's two-line question is sized so "想记点什么？" fills one line of the page width, as in the reference.
                val base = if (small) 26f else if (current == MainTab.AI) minOf(48f, available / 6.4f).coerceAtLeast(26f) else 62f
                val cap = if (small) 34f else if (current == MainTab.AI) base else 76f
                val size = minOf(base * density.fontScale, cap) / density.fontScale
                // The pressed flowers from the reference artwork sit beside the notes and profile titles; they are decoration only.
                val sticker = when { small -> null; current == MainTab.PLAN && notes -> R.drawable.deco_flower_sprig; current == MainTab.ME -> R.drawable.deco_flower_small; else -> null }
                Box(Modifier.fillMaxWidth()) {
                    Text(title, Modifier.testTag("magazine-title").then(if (current == MainTab.PLAN && !notes && !small) Modifier.titleTape() else Modifier),
                        style = MagazineTitleStyle.copy(fontSize = size.sp, lineHeight = (size * 1.16f).sp,
                        color = if (current == MainTab.HEALTH) HealthTitleRed else Ink))
                    if (sticker != null) Image(painterResource(sticker), contentDescription = null,
                        modifier = Modifier.align(Alignment.CenterEnd).height(if (notes) 70.dp else 58.dp).graphicsLayer { rotationZ = if (notes) 8f else -6f }.clearAndSetSemantics { })
                }
                if (current == MainTab.AI && !small) HandUnderline(Modifier.width(220.dp).padding(top = 2.dp))
            }
        }
    }
}

/**
 * Pill tabs under the masthead. A terracotta pill slides between slots with a little stretch, like a sticker being moved.
 * Tags keep the old navigation names so the tabs stay addressable.
 */
/**
 * The pill tabs. 小字条 lives inside 计划 rather than on a sixth tab, so five still fit side by side on a narrow phone;
 * while you are on it, the highlighted 计划 pill reads 小字条 so the bar never names a page you are not on.
 */
@Composable internal fun MagazineTabs(selected: MainTab, enabled: Boolean = true, notesMode: Boolean = false, onSelect: (MainTab) -> Unit) {
    val motion = rememberMotionEnabled()
    val density = LocalDensity.current
    val slots = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    val index = MainTab.entries.indexOf(selected)
    val target = slots[index]
    // The first placement snaps; only later changes slide.
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(target != null) { if (target != null) placed = true }
    val x by animateIntAsState(target?.first ?: 0, if (motion && placed) spring(dampingRatio = .72f, stiffness = 520f) else snap(), label = "tab-pill-x")
    val w by animateIntAsState(target?.second ?: 0, if (motion && placed) spring(dampingRatio = .8f, stiffness = 700f) else snap(), label = "tab-pill-width")
    var last by remember { mutableIntStateOf(index) }
    val stretch = remember { Animatable(1f) }
    LaunchedEffect(index, motion) {
        if (motion && last != index) { stretch.snapTo(1.18f); stretch.animateTo(1f, spring(dampingRatio = .45f, stiffness = 380f)) }
        last = index
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag("floating-navigation")
        .then(if (!enabled) Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics { } else Modifier)) {
        // Labels grow with the system font up to a cap, so five tabs still fit side by side on a narrow phone.
        val labelSize = (minOf(14f * density.fontScale, 23f) / density.fontScale).sp
        if (target != null) Box(Modifier.offset { IntOffset(x, 5.dp.roundToPx()) }.width(with(density) { w.toDp() }).height(38.dp)
            .graphicsLayer { scaleX = stretch.value; scaleY = 2f - stretch.value }
            .shadow(3.dp, ChipShape, ambientColor = Rust, spotColor = Rust)
            .background(Rust, ChipShape).testTag("tab-pill"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MainTab.entries.forEachIndexed { i, tab ->
                val active = i == index
                val textColor by animateColorAsState(if (active) CardPaper else Ink, tween(if (motion) 200 else 0), label = "tab-text")
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val scale by animateFloatAsState(if (pressed && motion) .92f else 1f, spring(dampingRatio = .5f, stiffness = 800f), label = "tab-press")
                val name = tab.name.lowercase()
                // The touch target is 48 dp tall; the visible paper chip is 38 dp inside it.
                Box(Modifier.weight(1f).height(48.dp)
                    .onGloballyPositioned { slots[i] = it.positionInParent().x.toInt() to it.size.width }
                    .testTag("nav-$name")
                    .semantics { contentDescription = "打开${tab.label}"; this.selected = active; role = Role.Tab }
                    .clickable(enabled = enabled, interactionSource = source, indication = null) { onSelect(tab) },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth().height(38.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                        .then(if (active) Modifier else Modifier.shadow(1.dp, ChipShape, ambientColor = Kraft, spotColor = Kraft)
                            .background(CardPaper, ChipShape).border(1.dp, TapeCream, ChipShape)),
                        contentAlignment = Alignment.Center) {
                    val label = if (tab == MainTab.PLAN && active && notesMode) "小字条" else tab.shortLabel
                    // The label flips like a page when 计划 turns into 小字条 and back.
                    AnimatedContent(label, label = "tab-label-$name", transitionSpec = {
                        if (motion) (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220))) togetherWith (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(160)))
                        else EnterTransition.None togetherWith ExitTransition.None
                    }) { text ->
                        val size = if (text.length > 2) labelSize * .88f else labelSize
                        Text(text, Modifier.fillMaxWidth().wrapContentHeight(unbounded = true).testTag("nav-icon-$name"), color = textColor, fontSize = size,
                            lineHeight = size * 1.2f, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1, textAlign = TextAlign.Center,
                            style = androidx.compose.ui.text.TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)))
                    }
                    }
                }
            }
        }
    }
}

/** The big orange add button. It springs in, spins a quarter turn on each page change and squashes when pressed. */
@Composable internal fun AddFab(visible: Boolean, description: String, spin: Int, onClick: () -> Unit) {
    val motion = rememberMotionEnabled()
    val rotation by animateFloatAsState(spin * 90f, if (motion) spring(dampingRatio = .55f, stiffness = 260f) else snap(), label = "fab-spin")
    AnimatedVisibility(visible, enter = if (motion) scaleIn(spring(dampingRatio = .55f, stiffness = 500f)) + fadeIn() else EnterTransition.None,
        exit = if (motion) scaleOut(tween(140)) + fadeOut(tween(140)) else ExitTransition.None) {
        val source = remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val scale by animateFloatAsState(if (pressed && motion) .88f else 1f, spring(dampingRatio = .45f, stiffness = 700f), label = "fab-press")
        // A wide orange pill, as in the reference, rather than a round button.
        val pill = RoundedCornerShape(29.dp)
        Box(Modifier.padding(end = 2.dp, bottom = 8.dp).size(width = 104.dp, height = 58.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(12.dp, pill, ambientColor = Rust, spotColor = Rust).background(Orange, pill)
            .testTag("add-fab").semantics { contentDescription = description }
            .clickable(interactionSource = source, indication = null, onClick = onClick), contentAlignment = Alignment.Center) {
            ReiconIcon("plus", Modifier.size(28.dp).graphicsLayer { rotationZ = rotation }, CardPaper)
        }
    }
}

/** A strip of rust washi tape stuck across the lower end of a headline, as on the reference's plan page. */
private fun Modifier.titleTape(): Modifier = drawWithContent {
    drawContent()
    val w = 64.dp.toPx(); val h = 20.dp.toPx()
    val cx = size.width - w * .35f; val cy = size.height * .72f
    rotate(-8f, Offset(cx, cy)) {
        drawRect(TapeRust.copy(alpha = .55f), Offset(cx - w / 2, cy - h / 2), Size(w, h))
        drawLine(Color.White.copy(alpha = .2f), Offset(cx - w / 2 + 3, cy - h * .2f), Offset(cx + w / 2 - 3, cy - h * .2f), 1.dp.toPx())
    }
}

/** The reference sets the health title in a deep red-brown, darker than the rust accents. */
private val HealthTitleRed = Color(0xFF8E2A1B)
