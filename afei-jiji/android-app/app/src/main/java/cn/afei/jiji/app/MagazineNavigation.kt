package cn.afei.jiji.app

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
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = if (tight) 4.dp else 10.dp).testTag("magazine-header")) {
        if (!tight) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${today.monthValue}月${today.dayOfMonth}日 · 周${"一二三四五六日"[today.dayOfWeek.value - 1]}", style = KickerStyle, modifier = Modifier.weight(1f))
            Text("No.%02d".format(tab.ordinal + 1), style = NoteHandStyle.copy(fontSize = 14.sp), modifier = Modifier.clearAndSetSemantics { })
        }
        AnimatedContent(targetState = Triple(tab, notesMode, tight), label = "magazine-title", transitionSpec = {
            if (!motion) EnterTransition.None togetherWith ExitTransition.None
            else (slideInVertically(spring(dampingRatio = .8f, stiffness = 420f)) { it / 3 } + slideInHorizontally(tween(MainTabTransitionMillis)) { it / 12 * direction } + fadeIn(tween(200, 60))) togetherWith
                (fadeOut(tween(120)) + slideOutHorizontally(tween(MainTabTransitionMillis)) { -it / 14 * direction })
        }) { (current, notes, small) ->
            val title = magazineTitle(current, notes, small)
            Column {
                Text(title, Modifier.testTag("magazine-title"), style = MagazineTitleStyle.copy(
                    fontSize = if (small) 26.sp else if (current == MainTab.AI) 34.sp else 44.sp,
                    lineHeight = if (small) 32.sp else if (current == MainTab.AI) 42.sp else 52.sp,
                    color = if (current == MainTab.HEALTH) Rust else Ink))
                if (current == MainTab.AI && !small) HandUnderline(Modifier.width(220.dp).padding(top = 2.dp))
            }
        }
    }
}

/**
 * Pill tabs under the masthead. A terracotta pill slides between slots with a little stretch, like a sticker being moved.
 * Tags keep the old navigation names so the tabs stay addressable.
 */
@Composable internal fun MagazineTabs(selected: MainTab, enabled: Boolean = true, onSelect: (MainTab) -> Unit) {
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
        if (target != null) Box(Modifier.offset { IntOffset(x, 4.dp.roundToPx()) }.width(with(density) { w.toDp() }).height(40.dp)
            .graphicsLayer { scaleX = stretch.value; scaleY = 2f - stretch.value }
            .shadow(3.dp, RoundedCornerShape(20.dp), ambientColor = Rust, spotColor = Rust)
            .background(Rust, RoundedCornerShape(20.dp)).testTag("tab-pill"))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            MainTab.entries.forEachIndexed { i, tab ->
                val active = i == index
                val textColor by animateColorAsState(if (active) CardPaper else Ink, tween(if (motion) 200 else 0), label = "tab-text")
                val source = remember { MutableInteractionSource() }
                val pressed by source.collectIsPressedAsState()
                val scale by animateFloatAsState(if (pressed && motion) .92f else 1f, spring(dampingRatio = .5f, stiffness = 800f), label = "tab-press")
                val name = tab.name.lowercase()
                // The touch target is 48 dp tall; the visible pill is 40 dp inside it.
                Box(Modifier.weight(1f).height(48.dp)
                    .onGloballyPositioned { slots[i] = it.positionInParent().x.toInt() to it.size.width }
                    .testTag("nav-$name")
                    .semantics { contentDescription = "打开${tab.label}"; this.selected = active; role = Role.Tab }
                    .clickable(enabled = enabled, interactionSource = source, indication = null) { onSelect(tab) },
                    contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth().height(40.dp).graphicsLayer { scaleX = scale; scaleY = scale }
                        .then(if (active) Modifier else Modifier.background(CardPaper, RoundedCornerShape(20.dp)).border(1.dp, Line, RoundedCornerShape(20.dp))),
                        contentAlignment = Alignment.Center) {
                    Text(tab.shortLabel, Modifier.fillMaxWidth().wrapContentHeight(unbounded = true).testTag("nav-icon-$name"), color = textColor, fontSize = labelSize,
                        lineHeight = labelSize * 1.2f, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1, textAlign = TextAlign.Center,
                        style = androidx.compose.ui.text.TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)))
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
        Box(Modifier.padding(end = 4.dp, bottom = 8.dp).size(62.dp).graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(10.dp, CircleShape, ambientColor = Rust, spotColor = Rust).background(Orange, CircleShape)
            .testTag("add-fab").semantics { contentDescription = description }
            .clickable(interactionSource = source, indication = null, onClick = onClick), contentAlignment = Alignment.Center) {
            ReiconIcon("plus", Modifier.size(28.dp).graphicsLayer { rotationZ = rotation }, CardPaper)
        }
    }
}
