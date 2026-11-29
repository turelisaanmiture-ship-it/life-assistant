package cn.afei.jiji.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import cn.afei.jiji.R
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/*
 * 奶油杂志 · Style B
 * Warm cream paper, espresso serif headings, terracotta accents, torn paper cards and washi tape.
 * Older screens still use the generic token names (Paper, Ink, Muted, Soft); Rust replaces the former green accent.
 */
val Paper = Color(0xFFF6EDDF)      // page background, cream paper
val CardPaper = Color(0xFFFCF6EC)       // card paper, lighter than the page
val Ink = Color(0xFF4B2A1C)        // espresso text and headings
val Muted = Color(0xFF8C705C)      // secondary text
val Soft = Color(0xFFF3E1CB)       // latte fill for chips and selected rows
val Rust = Color(0xFFC2533A)       // terracotta accent: selection, primary buttons, income
val Orange = Color(0xFFE9884E)     // floating add button, highlights
val Kraft = Color(0xFF9B6B50)      // kraft brown for tags and the third pill tone
val Line = Color(0xFFE7D6C1)       // hairlines and dashed rules
val Peach = Color(0xFFF7D9C2)      // user bubbles and warm callouts
val Sage = Color(0xFF6F8B5B)       // healthy range / positive notes
val TapeRust = Color(0xFFD9744F)
val TapeKraft = Color(0xFFD8B48E)
val TapeCream = Color(0xFFEAD9BF)
private val Shadow = Color(0xFF6B3B22)

/** Sticky note colors from the reference: lemon, sky, rose and apricot. */
val StickyColors = listOf(Color(0xFFF6E3A1), Color(0xFFBCCDE3), Color(0xFFF4C8C2), Color(0xFFF3D3B4))

/** Stored note colors are kept as saved data; the display color is chosen stably from the note identity. */
fun stickyColor(identity: String): Color = StickyColors[Math.floorMod(identity.hashCode(), StickyColors.size)]
fun stickyTilt(identity: String): Float = listOf(-2.8f, 2.2f, -1.4f, 3f, -2.2f, 1.2f)[Math.floorMod(identity.hashCode() / 7, 6)]

/** Pinned to the page at a slight angle, as if pasted by hand. Only the drawing turns; layout and the tap area stay where they were. */
fun Modifier.pinned(degrees: Float): Modifier = this.graphicsLayer { rotationZ = degrees }

/**
 * Noto Serif SC (SIL OFL 1.1), subset to the characters the app's own strings use; any other character falls back
 * glyph by glyph to the system serif, which on Android is the same Noto/Source Han design.
 */
val Display: FontFamily = FontFamily(
    Font(R.font.afei_serif_regular, FontWeight.Normal),
    Font(R.font.afei_serif_bold, FontWeight.Bold),
    Font(R.font.afei_serif_black, FontWeight.Black),
)

/** ZCOOL KuaiLe (SIL OFL 1.1), the rounded handwriting of the reference's sticky notes and margin notes. */
val Hand: FontFamily = FontFamily(Font(R.font.afei_hand, FontWeight.Normal))

val MagazineTitleStyle = TextStyle(fontFamily = Display, fontWeight = FontWeight.Black, fontSize = 40.sp, lineHeight = 48.sp, color = Ink, letterSpacing = (-.5).sp)
val SectionTitleStyle = TextStyle(fontFamily = Display, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp, color = Ink)
val KickerStyle = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, color = Muted, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium)
val NoteHandStyle = TextStyle(fontFamily = Hand, fontSize = 13.sp, lineHeight = 18.sp, color = Muted)

@Composable fun AfeiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = lightColorScheme(primary = Rust, onPrimary = CardPaper, primaryContainer = Soft, onPrimaryContainer = Rust,
        background = Paper, surface = CardPaper, onSurface = Ink, onSurfaceVariant = Muted, surfaceContainer = CardPaper, surfaceContainerLow = CardPaper,
        surfaceContainerHigh = CardPaper, surfaceContainerLowest = CardPaper, onBackground = Ink, secondary = Kraft, secondaryContainer = Soft, onSecondaryContainer = Ink,
        tertiary = Orange, outline = Line, outlineVariant = Color(0xFFEFE2D2), surfaceContainerHighest = Color(0xFFF1E4D3), error = Color(0xFFB3261E)),
        typography = Typography(bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
            titleLarge = TextStyle(fontFamily = Display, fontSize = 24.sp, fontWeight = FontWeight.Bold),
            headlineSmall = TextStyle(fontFamily = Display, fontSize = 22.sp, fontWeight = FontWeight.Bold),
            labelSmall = TextStyle(fontSize = 12.sp)), content = content)
}

/** Chips, tabs and small buttons: a gently rounded paper rectangle, as in the reference, not a full capsule. */
val ChipShape = androidx.compose.foundation.shape.RoundedCornerShape(9.dp)

/** A paper rectangle whose edges are torn in small, stable teeth; with [sides] the left and right edges are ripped too. */
class TornPaperShape(private val seed: Int = 0, private val top: Boolean = true, private val bottom: Boolean = true,
    private val tooth: Dp = 2.4.dp, private val step: Dp = 7.dp, private val sides: Boolean = false) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val t = with(density) { tooth.toPx() }
        val s = with(density) { step.toPx() }.coerceAtLeast(2f)
        val n = (size.width / s).toInt().coerceAtLeast(1)
        fun jitter(i: Int, edge: Int): Float {
            var h = seed * 31 + i * 1103515245 + edge * 12345
            h = h xor (h ushr 13); h *= 0x5bd1e995; h = h xor (h ushr 15)
            return (h and 0xFFFF) / 65535f
        }
        val m = (size.height / s).toInt().coerceAtLeast(1)
        val side = t * .8f
        val path = Path()
        path.moveTo(0f, if (top) t * jitter(0, 0) else 0f)
        for (i in 1..n) path.lineTo(size.width * i / n, if (top) t * jitter(i, 0) else 0f)
        if (sides) for (j in 1 until m) path.lineTo(size.width - side * jitter(j, 2), size.height * j / m)
        for (i in n downTo 0) path.lineTo(size.width * i / n, size.height - if (bottom) t * jitter(i, 1) else 0f)
        if (sides) for (j in m - 1 downTo 1) path.lineTo(side * jitter(j, 3), size.height * j / m)
        path.close()
        return Outline.Generic(path)
    }
}

/** Torn paper card with a soft warm lift. Draws behind the content, so it never changes layout or touch handling. */
fun Modifier.paperCard(color: Color = CardPaper, seed: Int = 0, torn: Boolean = true, corner: Dp = 6.dp, lift: Dp = 2.dp, border: Boolean = true): Modifier = drawWithCache {
    val shape = if (torn) TornPaperShape(seed, sides = true) else androidx.compose.foundation.shape.RoundedCornerShape(corner)
    val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
    val liftPx = lift.toPx()
    val hair = .7.dp.toPx()
    onDrawBehind {
        translate(0f, liftPx) { drawPath(path, Shadow.copy(alpha = .07f)) }
        translate(0f, liftPx * .45f) { drawPath(path, Shadow.copy(alpha = .05f)) }
        drawPath(path, color)
        if (border) drawPath(path, Line.copy(alpha = .7f), style = Stroke(hair))
    }
}

/**
 * A strip of washi tape stuck across the top edge. The paper of the tape is cropped from the reference artwork
 * (rust, kraft and orange rolls) and tiled along a strip with torn ends.
 */
fun Modifier.washiTape(color: Color = TapeRust, at: Float = .5f, width: Dp = 62.dp, height: Dp = 18.dp, angle: Float = -5f, rise: Dp = 8.dp): Modifier = composed {
    val texture = ImageBitmap.imageResource(when (color) { TapeRust -> R.drawable.tape_tex_red; TapeKraft, TapeCream -> R.drawable.tape_tex_kraft; else -> R.drawable.tape_tex_orange })
    val alpha = if (color == TapeCream) .7f else .9f
    drawWithContent {
        drawContent()
        val w = width.toPx(); val h = height.toPx()
        val cx = size.width * at; val cy = -rise.toPx() + h / 2
        rotate(angle, Offset(cx, cy)) {
            val left = cx - w / 2; val right = cx + w / 2; val top = cy - h / 2; val bottom = cy + h / 2
            val teeth = 5
            val tape = Path().apply {
                moveTo(left, top); lineTo(right, top)
                for (i in 1..teeth) lineTo(right + if (i % 2 == 1) -h * .08f else 0f, top + h * i / teeth)
                lineTo(left, bottom)
                for (i in teeth - 1 downTo 0) lineTo(left + if (i % 2 == 1) h * .08f else 0f, top + h * i / teeth)
                close()
            }
            val scale = h / texture.height
            val brush = ShaderBrush(ImageShader(texture, TileMode.Mirror, TileMode.Mirror).apply {
                setLocalMatrix(android.graphics.Matrix().apply { setScale(scale, scale); postTranslate(left, top) })
            })
            drawPath(tape, brush, alpha = alpha)
        }
    }
}

/** Dashed rule used by receipts and schedules. */
@Composable fun DashedRule(modifier: Modifier = Modifier, color: Color = Line) {
    Canvas(modifier.fillMaxWidth().height(1.dp)) {
        drawLine(color, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
    }
}

/** Two loose hand-drawn strokes under a headline. */
@Composable fun HandUnderline(modifier: Modifier = Modifier, color: Color = Orange) {
    Canvas(modifier.height(10.dp)) {
        val w = size.width; val h = size.height
        val first = Path().apply { moveTo(w * .02f, h * .55f); cubicTo(w * .14f, h * .2f, w * .26f, h * .9f, w * .4f, h * .45f) }
        val second = Path().apply { moveTo(w * .62f, h * .6f); cubicTo(w * .72f, h * .25f, w * .84f, h * .85f, w * .96f, h * .4f) }
        drawPath(first, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        drawPath(second, color.copy(alpha = .7f), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Clickable with a soft spring press, for cards, pills and the add button. */
fun Modifier.bouncyClickable(enabled: Boolean = true, role: Role? = null, pressedScale: Float = .96f, onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val motion = rememberMotionEnabled()
    val scale by animateFloatAsState(if (pressed && motion && enabled) pressedScale else 1f, spring(dampingRatio = .55f, stiffness = 700f), label = "press-scale")
    graphicsLayer { scaleX = scale; scaleY = scale }.clickable(source, LocalIndication.current, enabled, role = role, onClick = onClick)
}

/**
 * Cards drop onto the page like paper: a short rise, a slight tilt that settles, then rest.
 * Each key animates once per screen; scrolling back does not replay it.
 */
fun Modifier.paperEnter(key: Any, index: Int, seen: MutableSet<Any>): Modifier = composed {
    val motion = rememberMotionEnabled()
    val first = remember(key) { motion && key !in seen }
    val progress = remember(key) { Animatable(if (first) 0f else 1f) }
    LaunchedEffect(key, motion) {
        seen.add(key)
        if (!first || !motion) progress.snapTo(1f)
        else { delay(minOf(index, 6) * 45L); progress.animateTo(1f, spring(dampingRatio = .72f, stiffness = 360f)) }
    }
    graphicsLayer {
        val v = progress.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 20.dp.toPx()
        rotationZ = (1f - v) * -2f
    }
}

@Composable fun rememberSeenSet(): MutableSet<Any> = remember { mutableSetOf() }

/**
 * The page's paper: grain lifted from the reference artwork's own paper (shading removed), repeated as a seamless tile.
 * Drawn behind everything; it changes no layout and no touch handling.
 */
fun Modifier.paperGrain(): Modifier = composed {
    val texture = ImageBitmap.imageResource(R.drawable.paper_texture)
    drawWithCache {
        // The reference board draws its phones at about one pixel per dp, so the strip is scaled by the density.
        val brush = ShaderBrush(ImageShader(texture, TileMode.Repeated, TileMode.Repeated).apply { setLocalMatrix(android.graphics.Matrix().apply { setScale(density, density) }) })
        onDrawBehind { drawRect(brush) }
    }
}
