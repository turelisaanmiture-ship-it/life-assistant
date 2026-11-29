package cn.afei.jiji.feature.ledger

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.R
import cn.afei.jiji.app.rememberMotionEnabled
import cn.afei.jiji.app.Ink
import cn.afei.jiji.app.Muted
import cn.afei.jiji.app.Display
import cn.afei.jiji.data.local.BalanceReadout
import cn.afei.jiji.data.local.LedgerType
import cn.afei.jiji.domain.BalanceRules
import cn.afei.jiji.domain.LedgerMoneyEvent
import cn.afei.jiji.domain.Money
import kotlin.math.atan2
import kotlin.math.floor

private class BalanceTransition(var target: Long?) {
    var direction = 0
    fun update(next: Long?): Int {
        if (next != target) { direction = if (next != null && target != null) next.compareTo(target!!) else 0; target = next }
        return direction
    }
}

internal fun groupedBalance(cents: Long): String {
    val parts = Money.format(cents).split('.')
    val integer = parts[0].replace(Regex("\\B(?=(\\d{3})+(?!\\d))"), ",")
    return "$integer.${parts[1]}"
}

@Composable internal fun BalanceAmount(balance: BalanceReadout?, event: LedgerMoneyEvent?, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val motion = rememberMotionEnabled()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    key(balance?.epoch) {
        val transition = remember { BalanceTransition(balance?.cents) }
        val direction = transition.update(balance?.cents)
        var numberSize by remember { mutableStateOf(IntSize.Zero) }
        BoxWithConstraints(modifier) {
            val cents = balance?.cents
            val value = cents?.let(::groupedBalance)
            fun style(size: Int) = TextStyle(color = Ink, fontFamily = Display, fontSize = size.sp, lineHeight = (size * 1.15f).sp, fontWeight = FontWeight.Black, fontFeatureSettings = "tnum")
            val size = if (value == null) 30 else (60 downTo 14).firstOrNull {
                measurer.measure(AnnotatedString("¥ $value"), style(it), softWrap = false).size.width <= constraints.maxWidth
            } ?: 14
            val fits = value == null || measurer.measure(AnnotatedString("¥ $value"), style(size), softWrap = false).size.width <= constraints.maxWidth
            if (value == null) Text(if (balance == null) "—" else "未设置", Modifier.testTag("ledger-balance"), style = style(36))
            else if (!fits) Text("¥ $value", Modifier.testTag("ledger-balance").clearAndSetSemantics { text = AnnotatedString("当前余额 ¥${Money.format(cents!!)}") }, style = style(size))
            else Row(Modifier.testTag("ledger-balance").onSizeChanged { numberSize = it }.clearAndSetSemantics {
                text = AnnotatedString("当前余额 ¥${Money.format(cents!!)}"); liveRegion = LiveRegionMode.Polite
            }, verticalAlignment = Alignment.Bottom) {
                Text("¥", Modifier.padding(end = 5.dp, bottom = 2.dp), style = style(size).copy(fontSize = (size * .65f).sp))
                value.forEachIndexed { index, character ->
                    val decimal = index >= value.lastIndexOf('.')
                    val digitStyle = if (decimal) style(size).copy(fontSize = (size * .66f).sp, lineHeight = (size * .76f).sp, color = Muted) else style(size)
                    val characterKey = if (decimal) "fraction-${value.length - index}" else "whole-${value.lastIndexOf('.') - index}"
                    key(characterKey) {
                        if (character.isDigit()) BalanceDigit(character.digitToInt(), direction, motion, digitStyle, measurer)
                        else Text(character.toString(), style = digitStyle)
                    }
                }
            }
            if (motion && fits && cents != null && event != null && event.epoch == balance?.epoch) {
                val anchor = with(density) { Offset((numberSize.width.toFloat() + 6.dp.toPx()).coerceIn(30.dp.toPx(), (constraints.maxWidth - 60.dp.toPx()).coerceAtLeast(30.dp.toPx())), 0f) }
                MoneyFlights(event, anchor, onFinished, Modifier.matchParentSize())
            }
        }
    }
}

@Composable private fun BalanceDigit(digit: Int, direction: Int, motion: Boolean, style: TextStyle, measurer: TextMeasurer) {
    val position = remember { Animatable(digit.toFloat()) }
    val layouts = remember(style, measurer) { (0..9).map { measurer.measure(AnnotatedString(it.toString()), style, softWrap = false) } }
    val width = layouts.maxOf { it.size.width }
    val height = layouts.maxOf { it.size.height }
    val density = LocalDensity.current
    LaunchedEffect(digit, motion) {
        if (!motion || direction == 0) position.snapTo(digit.toFloat())
        else {
            val current = position.value
            var target = floor(current / 10f) * 10f + digit
            if (direction > 0 && target < current) target += 10f
            if (direction < 0 && target > current) target -= 10f
            if (target != current) position.animateTo(target, tween(2200, easing = CubicBezierEasing(.18f, .7f, .2f, 1f)))
            position.snapTo(digit.toFloat())
        }
    }
    Canvas(Modifier.width(with(density) { width.toDp() }).height(with(density) { height.toDp() }).clipToBounds()) {
        val offset = position.value
        val first = floor(offset).toInt()
        for (row in first..first + 1) drawText(layouts[Math.floorMod(row, 10)], topLeft = Offset(0f, (row - offset) * height))
    }
}

internal fun moneyFlightPoint(origin: Offset, index: Int, count: Int, incoming: Boolean, progress: Float, density: Float): Pair<Offset, Float> {
    val spread = (index - (count - 1) / 2f) * 3f * density
    val outside = origin + Offset(30f * density + spread, -34f * density + spread * .3f)
    val near = origin + Offset((2f + index * .5f) * density, -20f * density)
    val far = outside + Offset(-12f * density, 6f * density)
    val (a, b, c, d) = if (incoming) listOf(outside, far, near, origin) else listOf(origin, near, far, outside)
    val t = progress.coerceIn(0f, 1f); val u = 1f - t
    val point = a * (u * u * u) + b * (3f * u * u * t) + c * (3f * u * t * t) + d * (t * t * t)
    val tangent = (b - a) * (3f * u * u) + (c - b) * (6f * u * t) + (d - c) * (3f * t * t)
    // The original Fluent image faces -45 degrees. Correct it to the path tangent.
    return point to (atan2(tangent.y, tangent.x) * 180f / Math.PI.toFloat() + 45f)
}

@Composable private fun MoneyFlights(event: LedgerMoneyEvent, origin: Offset, onFinished: () -> Unit, modifier: Modifier) {
    val progress = remember(event.id) { Animatable(0f) }
    val count = BalanceRules.flyingNotes(event.cents)
    val total = 300 + (count - 1) * 200 + 1400
    val density = LocalDensity.current.density
    val finished by rememberUpdatedState(onFinished)
    LaunchedEffect(event.id) { progress.animateTo(1f, tween(total, easing = LinearEasing)); finished() }
    Box(modifier) {
        repeat(count) { index ->
            Image(painterResource(R.drawable.fluent_money_with_wings), contentDescription = null, modifier = Modifier.size(30.dp).graphicsLayer {
                val local = ((progress.value * total - 300 - index * 200) / 1400f).coerceIn(0f, 1f)
                val travel = CubicBezierEasing(.3f, .2f, .3f, 1f).transform(((local - .12f) / .88f).coerceIn(0f, 1f))
                val (point, angle) = moneyFlightPoint(origin, index, count, event.type != LedgerType.EXPENSE, travel, density)
                translationX = point.x - size.width / 2f; translationY = point.y - size.height / 2f
                rotationZ = angle
                alpha = when { local < .12f -> local / .12f; local > .72f -> (1f - local) / .28f; else -> 1f }
                val scale = when { local < .12f -> .55f + .45f * local / .12f; local > .72f -> 1f - .65f * (local - .72f) / .28f; else -> 1f }
                scaleX = scale; scaleY = scale
            })
        }
    }
}
