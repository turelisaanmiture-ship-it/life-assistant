package cn.afei.jiji.app

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.*

internal data class NavigationPit(val slot: Int, val left: Float, val right: Float, val depth: Float)
internal const val MainTabTransitionMillis = 240
private const val PitHalf = 39.1f
private const val PitDepth = 22.1f
internal fun restingNavigationPit(slot: Int) = NavigationPit(slot, 50f + slot * 100 - PitHalf, 50f + slot * 100 + PitHalf, PitDepth)

/** Shrinks the trailing side and opens the destination from the same direction. */
internal fun transferNavigationPits(snapshot: List<NavigationPit>, target: Int, direction: Int, progress: Float): List<NavigationPit> {
    val q = progress.coerceIn(0f, 1f)
    fun mix(a: Float, b: Float) = a + (b - a) * q
    val full = restingNavigationPit(target)
    val edge = if (direction > 0) full.left else full.right
    val incoming = snapshot.firstOrNull { it.slot == target } ?: NavigationPit(target, edge, edge, 0f)
    val outgoing = snapshot.filter { it.slot != target }.map { pit ->
        val toward = if (50 + target * 100 > (pit.left + pit.right) / 2) 1 else -1
        NavigationPit(pit.slot, if (toward > 0) mix(pit.left, pit.right) else pit.left,
            if (toward < 0) mix(pit.right, pit.left) else pit.right, pit.depth * (1 - q).pow(.8f))
    }
    return (outgoing + NavigationPit(target, mix(incoming.left, full.left), mix(incoming.right, full.right),
        incoming.depth + (PitDepth - incoming.depth) * q.pow(.8f))).filter { it.depth > .001f && it.right - it.left > .001f }
}

internal fun navigationDepthAt(x: Float, pits: List<NavigationPit>): Float = pits.maxOfOrNull { pit ->
    val width = pit.right - pit.left
    if (width < .01f || x <= pit.left || x >= pit.right) 0f else {
        val u = (x - pit.left) / width
        val edge = min(u, 1 - u)
        val bowl = if (edge < .12f) {
            val t = 1 - (1 - edge / .12f).coerceAtLeast(0f).pow(1f / 3)
            t.pow(3) / 13
        } else 1f / 13 + 12f / 13 * sqrt((1 - ((u - .5f) / .38f).pow(2)).coerceAtLeast(0f))
        pit.depth * bowl
    }
} ?: 0f

private class NavigationSurface(private val pits: List<NavigationPit>) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val top = with(density) { 14.dp.toPx() }
        val ry = (size.height - top) / 2
        val rx = size.width * 44 / 500
        val path = Path()
        for (x in 0..500 step 2) {
            val distance = min(x, 500 - x).toFloat()
            val corner = if (distance < 44) ry * (1 - sqrt((1 - ((44 - distance) / 44).pow(2)).coerceAtLeast(0f))) else 0f
            val y = top + max(corner, navigationDepthAt(x.toFloat(), pits) * density.density)
            val px = x * size.width / 500
            if (x == 0) path.moveTo(px, y) else path.lineTo(px, y)
        }
        val k = .552285f
        path.cubicTo(size.width, size.height - ry + ry * k, size.width - rx + rx * k, size.height, size.width - rx, size.height)
        path.lineTo(rx, size.height)
        path.cubicTo(rx - rx * k, size.height, 0f, size.height - ry + ry * k, 0f, size.height - ry)
        path.close()
        return Outline.Generic(path)
    }
}

@Stable internal class NavigationMotion(initialIndex: Int) {
    var pits by mutableStateOf(listOf(restingNavigationPit(initialIndex)))
    var target by mutableIntStateOf(initialIndex)
    var lifts by mutableStateOf(List(MainTab.entries.size) { if (it == initialIndex) 1f else 0f })
    val transfer = Animatable(1f)
}

/** The app hosts this before Scaffold, so animation startup does not wait for bar layout. */
@Composable internal fun rememberNavigationMotion(selectedTab: MainTab, motion: Boolean): NavigationMotion {
    val selectedIndex = MainTab.entries.indexOf(selectedTab)
    val state = remember { NavigationMotion(selectedIndex) }
    LaunchedEffect(selectedIndex, motion) {
        if (!motion) { state.target = selectedIndex; state.pits = listOf(restingNavigationPit(selectedIndex)); state.lifts = List(MainTab.entries.size) { if (it == selectedIndex) 1f else 0f }; return@LaunchedEffect }
        if (state.target == selectedIndex) return@LaunchedEffect
        val snapshot = state.pits
        val initialLifts = state.lifts
        val direction = if (selectedIndex > state.target) 1 else -1
        state.target = selectedIndex
        state.transfer.snapTo(0f)
        state.transfer.animateTo(1f, tween(MainTabTransitionMillis, easing = LinearEasing)) {
            state.pits = transferNavigationPits(snapshot, selectedIndex, direction, FastOutSlowInEasing.transform((value / .67f).coerceIn(0f, 1f)))
            val lower = FastOutSlowInEasing.transform((value / .33f).coerceIn(0f, 1f))
            val rise = LinearOutSlowInEasing.transform(((value - .67f) / .33f).coerceIn(0f, 1f))
            state.lifts = initialLifts.mapIndexed { index, start -> if (index == selectedIndex) start + (1 - start) * rise else start * (1 - lower) }
        }
        state.pits = listOf(restingNavigationPit(selectedIndex))
        state.lifts = List(MainTab.entries.size) { if (it == selectedIndex) 1f else 0f }
    }
    return state
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun FloatingNavigation(selectedTab: MainTab, enabled: Boolean = true, motionState: NavigationMotion? = null, onSelect: (MainTab) -> Unit) {
    if (WindowInsets.isImeVisible) return
    val selectedIndex = MainTab.entries.indexOf(selectedTab)
    val state = motionState ?: rememberNavigationMotion(selectedTab, rememberMotionEnabled())
    val pits = state.pits
    val lifts = state.lifts
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontSize = 10.2.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium)
    BoxWithConstraints(Modifier.fillMaxWidth().graphicsLayer { alpha = if (enabled) 1f else 0f }
        .then(if (!enabled) Modifier.clearAndSetSemantics { } else Modifier).navigationBarsPadding().padding(top = 4.dp, bottom = 10.dp), contentAlignment = Alignment.Center) {
        val inset = minOf(28.dp, ((maxWidth - 240.dp) / 2).coerceAtLeast(8.dp))
        val width = maxWidth - inset * 2
        val labelWidth = with(density) { (width / 5 - 2.dp).roundToPx() }
        val twoLines = MainTab.entries.any { measurer.measure(AnnotatedString(it.label), labelStyle).size.width > labelWidth }
        val textHeight = MainTab.entries.maxOf {
            measurer.measure(AnnotatedString(it.label), labelStyle, constraints = Constraints(maxWidth = labelWidth), maxLines = if (twoLines) 2 else 1).size.height
        }
        val labelHeight = with(density) { textHeight.toDp() } + 1.dp
        val iconSize = 20.4.dp
        val gap = 3.4.dp
        val bodyHeight = maxOf(56.dp, iconSize + gap + labelHeight + 16.dp)
        val top = 14.dp
        val normalTop = top + (bodyHeight - iconSize - gap - labelHeight) / 2
        val totalHeight = top + bodyHeight
        val shape = remember(pits) { NavigationSurface(pits) }
        Box(Modifier.width(width).height(totalHeight).testTag("floating-navigation")) {
            Box(Modifier.matchParentSize().graphicsLayer { this.shape = shape; shadowElevation = 6.dp.toPx(); ambientShadowColor = Forest.copy(alpha = .13f); spotShadowColor = Forest.copy(alpha = .13f) }.background(Color.White, shape))
            Canvas(Modifier.matchParentSize()) {
                lifts.forEachIndexed { index, halo ->
                    if (halo <= .001f) return@forEachIndexed
                    val x = size.width * (index + .5f) / 5
                    val y = top.toPx()
                    val half = min(size.width / 5 * .27f, 17.dp.toPx())
                    val cone = Path().apply { moveTo(x - half, y + 5.dp.toPx()); lineTo(x + half, y + 5.dp.toPx()); lineTo(x + 2.dp.toPx(), y + PitDepth.dp.toPx()); lineTo(x - 2.dp.toPx(), y + PitDepth.dp.toPx()); close() }
                    drawPath(cone, Brush.verticalGradient(listOf(Color(0xFFB7F0E0).copy(alpha = .04f * halo), Forest.copy(alpha = .1f * halo)), y, y + PitDepth.dp.toPx()))
                    drawCircle(Brush.radialGradient(listOf(Forest.copy(alpha = .06f * halo), Color.Transparent), Offset(x, y), 17.dp.toPx()), 17.dp.toPx(), Offset(x, y))
                    drawOval(Forest.copy(alpha = .13f * halo), Offset(x - half, y + 12.dp.toPx()), Size(half * 2, 5.dp.toPx()), style = Stroke(.6.dp.toPx()))
                }
            }
            Row(Modifier.fillMaxSize()) {
                MainTab.entries.forEachIndexed { index, tab ->
                    val selected = selectedIndex == index
                    val lift = lifts[index]
                    val iconTop = normalTop + (top - iconSize / 2 - normalTop) * lift
                    Box(Modifier.weight(1f).fillMaxHeight().testTag("nav-${tab.name.lowercase()}").semantics { contentDescription = "打开${tab.label}"; this.selected = selected }
                        .clickable(enabled = enabled, role = Role.Tab, interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(tab) }) {
                        val name = when (tab) { MainTab.LEDGER -> "ledger"; MainTab.PLAN -> "plan"; MainTab.AI -> "ai"; MainTab.HEALTH -> "health"; MainTab.ME -> "me" }
                        ReiconIcon(name, Modifier.align(Alignment.TopCenter).offset { IntOffset(0, iconTop.roundToPx()) }.size(iconSize).testTag("nav-icon-${tab.name.lowercase()}").graphicsLayer { alpha = if (selected) .35f + .65f * lift else 1f }, if (selected) Forest else Muted)
                        Text(tab.label, Modifier.align(Alignment.TopCenter).offset(y = normalTop + iconSize + gap).fillMaxWidth().height(labelHeight).padding(horizontal = 1.dp),
                            style = labelStyle, textAlign = TextAlign.Center, maxLines = if (twoLines) 2 else 1, color = if (selected) Forest else Muted)
                    }
                }
            }
        }
    }
}
