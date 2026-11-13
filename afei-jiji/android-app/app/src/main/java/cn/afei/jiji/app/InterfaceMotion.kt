package cn.afei.jiji.app

import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable fun rememberMotionEnabled(): Boolean {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    fun read() = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    var enabled by remember(context) { mutableStateOf(read()) }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) enabled = read() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return enabled
}

/** Does not consume the pointer, so a vertical scroll always remains available. */
@Composable fun TiltPanel(modifier: Modifier = Modifier, decorated: Boolean = false, tiltMultiplier: Float = 1f, content: @Composable ColumnScope.() -> Unit) {
    val motion = rememberMotionEnabled()
    var dimensions by remember { mutableStateOf(IntSize(1, 1)) }
    var touch by remember { mutableStateOf<Offset?>(null) }
    val targetX = touch?.let { -((it.y / dimensions.height.coerceAtLeast(1)).coerceIn(0f, 1f) - .5f) * 7f * tiltMultiplier } ?: 0f
    val targetY = touch?.let { ((it.x / dimensions.width.coerceAtLeast(1)).coerceIn(0f, 1f) - .5f) * 9f * tiltMultiplier } ?: 0f
    val x by animateFloatAsState(if (motion) targetX else 0f, spring(dampingRatio = .85f, stiffness = 500f), label = "card-tilt-x")
    val y by animateFloatAsState(if (motion) targetY else 0f, spring(dampingRatio = .85f, stiffness = 500f), label = "card-tilt-y")
    val shape = RoundedCornerShape(22.dp)
    Column(modifier.fillMaxWidth().onSizeChanged { dimensions = it }.graphicsLayer {
        rotationX = x; rotationY = y; cameraDistance = 18 * density; this.shape = shape; clip = true
    }.background(Forest, shape).drawBehind {
        if (decorated) {
            drawRect(Brush.linearGradient(listOf(Color(0xFF1E493B), Color(0xFF39684F))))
            val step = 7.dp.toPx()
            var lineX = -size.height
            while (lineX < size.width) {
                drawLine(Color(0xFFF4FFDB).copy(alpha = .025f), Offset(lineX, size.height), Offset(lineX + size.height * .5f, 0f), .6.dp.toPx())
                lineX += step
            }
            val ribbon = Path().apply { moveTo(-size.width * .2f, size.height * .67f); cubicTo(size.width * .25f, size.height * .85f, size.width * .7f, size.height * .51f, size.width * 1.15f, size.height * .24f) }
            drawPath(ribbon, Color(0xFFC6E2A5).copy(alpha = .12f), style = Stroke(16.dp.toPx()))
            val edge = Path().apply { moveTo(-size.width * .2f, size.height * .74f); cubicTo(size.width * .25f, size.height * .9f, size.width * .7f, size.height * .59f, size.width * 1.15f, size.height * .3f) }
            drawPath(edge, Color(0xFFD9EDBC).copy(alpha = .28f), style = Stroke(.6.dp.toPx()))
        }
    }.pointerInput(motion) {
        if (motion) try { awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            touch = down.position
            do {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed || change.isConsumed) break
                touch = change.position
            } while (true)
            touch = null
        } } finally { touch = null }
    }.drawWithContent {
        drawContent()
        if (motion) touch?.let { drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = .12f), Color.Transparent), center = it, radius = size.maxDimension * .8f)) }
    }.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
}

/** Each digit rolls independently; semantics always expose the exact current record. */
@Composable fun RollingReadout(value: String, modifier: Modifier = Modifier) {
    val motion = rememberMotionEnabled()
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = Forest, fontSize = 28.sp, fontFeatureSettings = "tnum")
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fits = measurer.measure(AnnotatedString(value), style).size.width <= constraints.maxWidth
        if (!motion || !fits) Text(value, style = style)
        else Row(Modifier.clearAndSetSemantics { text = AnnotatedString(value) }, verticalAlignment = Alignment.Bottom) {
            value.forEachIndexed { index, character -> key(index) {
                if (character.isDigit()) AnimatedContent(targetState = character, modifier = Modifier.clipToBounds(), label = "measurement-digit-$index",
                    transitionSpec = {
                        val direction = if (targetState > initialState) 1 else -1
                        (slideInVertically(tween(170)) { it * direction } + fadeIn(tween(140))) togetherWith
                            (slideOutVertically(tween(140)) { -it * direction } + fadeOut(tween(110)))
                    }) { Text(it.toString(), style = style) }
                else Text(character.toString(), style = style)
            } }
        }
    }
}
