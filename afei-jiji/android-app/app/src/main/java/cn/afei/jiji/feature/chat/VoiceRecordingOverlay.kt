package cn.afei.jiji.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.app.CardPaper
import cn.afei.jiji.app.Ink
import cn.afei.jiji.app.Orange
import cn.afei.jiji.app.Rust
import cn.afei.jiji.platform.VoicePhase
import cn.afei.jiji.platform.VoiceState
import kotlin.math.abs

data class VoiceOverlayState(val voice: VoiceState, val cancel: Boolean, val drag: Offset, val release: (Boolean) -> Unit)

/** Existing pointer capture remains with the hold button; this layer blocks new touches. */
@Composable fun VoiceRecordingOverlay(presentation: VoiceOverlayState?, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf(presentation) }
    SideEffect { if (presentation != null) last = presentation }
    AnimatedVisibility(presentation != null, modifier.fillMaxSize(), enter = fadeIn(tween(160)), exit = fadeOut(tween(140))) {
        val current = presentation ?: last ?: return@AnimatedVisibility
        val dx by animateFloatAsState(current.drag.x, spring(dampingRatio = 1f, stiffness = 900f), label = "voice-drag-x")
        val dy by animateFloatAsState(current.drag.y, spring(dampingRatio = 1f, stiffness = 900f), label = "voice-drag-y")
        val cancelled by animateFloatAsState(if (current.cancel) 1f else 0f, tween(100), label = "voice-cancel")
        val release = rememberUpdatedState(current.release)
        BoxWithConstraints(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false).consume()
                do { val event = awaitPointerEvent(); event.changes.forEach { it.consume() } } while (event.changes.any { it.pressed })
            }
        }.semantics(mergeDescendants = true) {
            contentDescription = "录音覆盖层"
            stateDescription = if (current.cancel) "松手取消" else "正在录音，松手发送，上滑取消"
            liveRegion = LiveRegionMode.Polite
            onClick(label = "结束并发送语音") { release.value(false); true }
            customActions = listOf(CustomAccessibilityAction("取消这段语音") { release.value(true); true })
        }) {
            Canvas(Modifier.fillMaxSize()) {
                val rise = (-dy * .3f).coerceIn(0f, size.height * .1f)
                val shift = (dx * .35f).coerceIn(-size.width * .22f, size.width * .22f)
                val center = Offset(size.width * .5f + shift, size.height * 1.03f - rise * .18f)
                val radius = size.height * .38f + rise
                val normal = Rust
                val warm = Orange
                val tint = androidx.compose.ui.graphics.lerp(normal, warm, cancelled)
                withTransform({
                    rotate((shift / size.width * 12f).coerceIn(-3f, 3f), center)
                    scale((size.width * .95f) / radius, 1f, center)
                }) {
                    drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .76f), tint.copy(alpha = .48f), tint.copy(alpha = .12f), Color.Transparent), center, radius * 1.18f), radius * 1.18f, center)
                    drawCircle(Brush.radialGradient(0f to tint.copy(alpha = .48f), .4f to tint.copy(alpha = .22f), .82f to tint.copy(alpha = .04f), 1f to Color.Transparent, center = center, radius = radius), radius, center)
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 28.dp).padding(bottom = maxHeight * .12f),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(28.dp)) {
                Text(if (current.cancel) "松手取消" else if (current.voice.phase == VoicePhase.STARTING) "正在打开麦克风…" else "松手发送，上滑取消",
                    color = if (current.cancel) Ink else Rust, fontSize = 16.sp)
                Canvas(Modifier.fillMaxWidth(.72f).height(32.dp).semantics { contentDescription = "录音音量" }) {
                    val history = current.voice.levels
                    repeat(41) { index ->
                        // Mirror recent microphone levels around the center; never invent volume.
                        val amplitude = history.getOrElse(history.lastIndex - abs(index - 20)) { 0f }.coerceIn(0f, 1f)
                        val height = 2.dp.toPx() + (size.height - 2.dp.toPx()) * amplitude
                        val x = size.width * index / 40f
                        drawLine(CardPaper.copy(alpha = .45f + .55f * (1f - abs(index - 20) / 20f)), Offset(x, (size.height - height) / 2), Offset(x, (size.height + height) / 2), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
                if (current.voice.seconds >= 50) Text("还可说 ${60 - current.voice.seconds} 秒", color = Rust, fontSize = 12.sp)
            }
        }
    }
}
