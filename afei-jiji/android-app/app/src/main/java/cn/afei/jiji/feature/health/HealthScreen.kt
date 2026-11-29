package cn.afei.jiji.feature.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.paging.compose.itemKey
import cn.afei.jiji.app.*
import cn.afei.jiji.data.local.Measurement
import cn.afei.jiji.domain.age
import cn.afei.jiji.domain.HealthDetails
import java.math.BigDecimal
import java.time.*
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun Measurement.metricValue(metric: String): Float? = if (metric == "weight") weightGrams?.toFloat()?.div(1000) else fatBasisPoints?.toFloat()?.div(100)
fun Measurement.metricLabel(metric: String): String = if (metric == "weight") weightGrams?.let { BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString() + " kg" } ?: "未记录"
    else fatBasisPoints?.let { BigDecimal.valueOf(it.toLong(), 2).stripTrailingZeros().toPlainString() + " %" } ?: "未记录"

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun HealthScreen(vm: HealthViewModel, onSearch: (() -> Unit)? = null) {
    val metric by vm.metric.collectAsStateWithLifecycle()
    val range by vm.range.collectAsStateWithLifecycle()
    val series by vm.series.collectAsStateWithLifecycle()
    val points = if (series.metric == metric) series.records else emptyList()
    val selectedId by vm.selectedId.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val overview by vm.overview.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val editor by vm.editor.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    val history = vm.history.collectAsLazyPagingItems()
    val index = points.indexOfFirst { it.meta.id == selectedId }.takeIf { it >= 0 } ?: (points.size - 1)
    val selected = points.getOrNull(index)
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PageHeader("健康", "留意变化，也照顾好自己", onSearch = onSearch, actions = listOf(
            PageAction("记录测量", "plus", vm::newMeasurement), PageAction("修改资料", "me", vm::configureProfile), PageAction("测量历史", "plan", { historyOpen = true })))
        val seen = rememberSeenSet()
        LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = 104.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { ResponsivePair(Modifier.paperEnter("metrics", 0, seen).padding(top = 8.dp), first = { MetricCard("体重", "weight", overview.firstWeight, overview.latestWeight, metric == "weight", it) { vm.metric.value = "weight" } },
                second = { MetricCard("体脂率", "fat", overview.firstFat, overview.latestFat, metric == "fat", it) { vm.metric.value = "fat" } }) }
            // As in the reference, the range chips sit on the page between the cards and the chart strip.
            item { ChoiceRow(listOf(7 to "近7天", 30 to "近30天", 0 to "全部"), range, Modifier.paperEnter("range", 1, seen)) { vm.range.value = it } }
            item { Column(Modifier.paperEnter("chart", 2, seen).fillMaxWidth().pinned(-.5f).washiTape(TapeCream, at = .5f, width = 52.dp, angle = -3f).paperCard(seed = 9).padding(horizontal = 14.dp, vertical = 12.dp)) {
                if (points.isEmpty()) EmptyState("还没有${if (metric == "weight") "体重" else "体脂"}测量点，记录后就能看到变化。")
                else {
                    Row(verticalAlignment = Alignment.Bottom) {
                        RollingReadout(selected!!.metricLabel(metric), Modifier.weight(1f), size = 22)
                        Text(if (metric == "weight") "体重变化" else "体脂变化", style = KickerStyle)
                    }
                    Text(measurementTime(selected!!), Modifier.testTag("chart-time"), color = Muted, fontSize = 12.sp)
                    MeasurementChart(points, metric, index) { vm.select(it, metric) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { vm.select(index - 1, metric) }, enabled = index > 0) { ReiconIcon("back", Modifier.size(16.dp)) }
                        Text("${index + 1} / ${points.size} 个实测点", modifier = Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                        TextButton(onClick = { vm.edit(selected) }) { Text("修改", fontSize = 12.sp) }
                        IconButton(onClick = { vm.select(index + 1, metric) }, enabled = index < points.lastIndex) { ReiconIcon("next", Modifier.size(16.dp)) }
                    }
                    val first = points.first().metricValue(metric)!!
                    val last = points.last().metricValue(metric)!!
                    Text("区间变化 ${if (last >= first) "+" else ""}${"%.1f".format(last - first)} ${if (metric == "weight") "kg" else "个百分点"}", color = Muted, fontSize = 12.sp)
                }
            } }
            item { SmallSection("基本资料", "修改", vm::configureProfile) }
            // Profile facts sit straight on the page with a small icon each, like the reference.
            item { ResponsivePair(Modifier.padding(horizontal = 2.dp),
                first = { Row(it, verticalAlignment = Alignment.CenterVertically) { ReiconIcon("health", Modifier.size(18.dp), Kraft); Spacer(Modifier.width(8.dp))
                    Text(profile?.heightMm?.let { value -> "身高 ${BigDecimal.valueOf(value.toLong(), 1).stripTrailingZeros().toPlainString()} cm" } ?: "身高未填写", fontSize = 16.sp, fontWeight = FontWeight.Medium) } },
                second = { Row(it, verticalAlignment = Alignment.CenterVertically) { ReiconIcon("me", Modifier.size(18.dp), Kraft); Spacer(Modifier.width(8.dp))
                    Text(profile?.let { value -> HealthDetails.ageLabel(value, today) } ?: "年龄未填写", fontSize = 16.sp, fontWeight = FontWeight.Medium) } }) }
            item { Row(Modifier.fillMaxWidth().padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("最近记录", style = SectionTitleStyle)
                IconButton(onClick = vm::newMeasurement, modifier = Modifier.semantics { contentDescription = "添加测量" }) { ReiconIcon("plus", Modifier.size(18.dp), Ink) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { historyOpen = true }) { Text("查看全部", fontSize = 12.sp, color = Rust) }
            } }
            if (recent.isEmpty()) item { EmptyState("还没有测量记录。") }
            // Recent records read like a notebook list: a bullet, the date and reading with its change, then the time below.
            // Up to five readings; the sixth is fetched only so the fifth can still show how it moved.
            items(minOf(recent.size, 5), key = { "recent:${recent[it].meta.id}" }) { i ->
                val row = recent[i]
                val older = recent.getOrNull(i + 1)
                Row(Modifier.paperEnter("recent:${row.meta.id}", i, seen).fillMaxWidth().bouncyClickable(pressedScale = .98f) { vm.edit(row) }.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 8.dp, start = 4.dp, end = 12.dp).size(6.dp).background(Ink, androidx.compose.foundation.shape.CircleShape))
                    Column(Modifier.weight(1f)) {
                        Text(recentLine(row, older), fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium)
                        Text(recentTime(row) + "  ·  " + sourceLabel(row), color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
    if (historyOpen) SheetFrame("测量历史", { historyOpen = false }) {
        Column(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (history.itemCount == 0) item { EmptyState("暂无测量记录。") }
                items(history.itemCount, key = history.itemKey { it.meta.id }) { i -> history[i]?.let { row ->
                    TextButton(onClick = { historyOpen = false; vm.edit(row) }, modifier = Modifier.fillMaxWidth()) { Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(listOfNotNull(if (row.weightGrams != null) "体重 ${row.metricLabel("weight")}" else null, if (row.fatBasisPoints != null) "体脂 ${row.metricLabel("fat")}" else null).joinToString(" · "), fontSize = 16.sp)
                        Text(measurementTime(row), color = Muted, fontSize = 12.sp)
                    } }
                } }
            }
        }
    }
}

@Composable private fun MetricCard(title: String, metric: String, first: Measurement?, latest: Measurement?, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    // A torn card per metric. The chosen one lifts, warms to peach and lifts a rust tab, so the chart below reads as its page.
    val motion = rememberMotionEnabled()
    val lift by androidx.compose.animation.core.animateDpAsState(if (selected) 5.dp else 1.dp, androidx.compose.animation.core.spring(dampingRatio = .6f, stiffness = 500f), label = "metric-lift")
    val fill by androidx.compose.animation.animateColorAsState(if (selected) Peach.copy(alpha = .55f).compositeOver(CardPaper) else CardPaper, androidx.compose.animation.core.tween(if (motion) 220 else 0), label = "metric-fill")
    Box(modifier.pinned(if (metric == "weight") -1.8f else 1.4f).semantics { contentDescription = if (metric == "weight") "查看体重曲线" else "查看体脂曲线"; this.selected = selected }
        .graphicsLayer { translationY = -(lift - 1.dp).toPx() }
        .then(if (metric == "weight") Modifier.washiTape(TapeKraft, at = .2f, width = 42.dp, height = 16.dp, angle = -9f) else Modifier)
        .paperCard(fill, seed = metric.hashCode(), lift = lift).bouncyClickable(onClick = onClick)) {
        if (selected) Box(Modifier.align(Alignment.TopEnd).padding(end = 14.dp).size(width = 18.dp, height = 22.dp).background(Rust, TornPaperShape(4, top = false)))
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            val label = latest?.metricLabel(metric) ?: if (metric == "weight") "— kg" else "— %"
            // A big heavy number with a small unit, as on the reference's torn cards.
            val split = label.lastIndexOf(' ')
            Text(androidx.compose.ui.text.buildAnnotatedString {
                append(label)
                if (split > 0) addStyle(androidx.compose.ui.text.SpanStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium), split, label.length)
            }, color = Ink, fontFamily = Display, fontWeight = FontWeight.Black, fontSize = 32.sp, lineHeight = 38.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp))
            val change = if (latest == null || first == null) null else if (metric == "weight")
                BigDecimal.valueOf(latest.weightGrams!! - first.weightGrams!!, 3) else BigDecimal.valueOf((latest.fatBasisPoints!! - first.fatBasisPoints!!).toLong(), 2)
            Text(change?.let { "较首次 ${if (it.signum() > 0) "+" else ""}${it.stripTrailingZeros().toPlainString()} ${if (metric == "weight") "kg" else "个百分点"}" + when (it.signum()) { 1 -> " ↑"; -1 -> " ↓"; else -> "" } }
                ?: if (latest == null) "还没有测量" else "没测的可以留空", color = if (selected) Ink.copy(alpha = .75f) else Muted, fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** "11/25 62.8 kg ↑0.2": the day, the reading, and how it moved since the record before it. */
private fun recentLine(row: Measurement, older: Measurement?): String {
    val day = row.measuredAt.take(10).let { runCatching { LocalDate.parse(it).let { d -> "${d.monthValue}/${d.dayOfMonth}" } }.getOrDefault(it) }
    val weight = row.weightGrams?.let { grams ->
        val delta = older?.weightGrams?.let { BigDecimal.valueOf(grams - it, 3) }
        "${BigDecimal.valueOf(grams, 3).stripTrailingZeros().toPlainString()}kg" + when (delta?.signum()) { 1 -> " ↑${delta!!.stripTrailingZeros().toPlainString()}"; -1 -> " ↓${delta!!.negate().stripTrailingZeros().toPlainString()}"; 0 -> " —"; else -> "" }
    }
    val fat = row.fatBasisPoints?.let { "体脂 ${BigDecimal.valueOf(it.toLong(), 2).stripTrailingZeros().toPlainString()}%" }
    return listOfNotNull(day, weight, fat).joinToString("  ")
}

/** Where the reading came from: typed in by hand, or recorded from a chat with the steward. */
private fun sourceLabel(row: Measurement) = if (row.meta.source == "AI") "对话记录" else "手动记录"

private fun recentTime(row: Measurement): String {
    if (!row.timeKnown) return "时分未提供"
    val time = runCatching { LocalDateTime.parse(row.measuredAt).toLocalTime() }.getOrNull() ?: return row.measuredAt.replace('T', ' ')
    val part = when (time.hour) { in 5..10 -> "早"; in 11..13 -> "午"; in 14..17 -> "下午"; in 18..23 -> "晚"; else -> "凌晨" }
    return "$part %02d:%02d".format(time.hour, time.minute)
}

private data class ChartGeometry(val times: List<Double>, val offsets: List<Offset>, val path: Path)
@Composable private fun MeasurementChart(points: List<Measurement>, metric: String, selected: Int, select: (Int) -> Unit) {
    var dimensions by remember { mutableStateOf(IntSize.Zero) }
    // The lowest 20 dp holds the reading under each point, like the labels on the reference's strip.
    val labelSpace = with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.toPx() }
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val geometry by produceState<ChartGeometry?>(null, points, metric, dimensions) {
        if (points.isEmpty() || dimensions.width == 0 || dimensions.height == 0) return@produceState
        value = withContext(Dispatchers.Default) {
            val times = points.map { LocalDateTime.parse(it.measuredAt).atZone(ZoneId.of(it.zoneId)).toInstant().toEpochMilli().toDouble() }
            val values = points.map { it.metricValue(metric)!! }
            val start = times.first(); val span = (times.last() - start).coerceAtLeast(1.0)
            val min = values.min() - .3f; val max = values.max() + .3f
            val offsets = times.indices.map { i -> Offset(if (times.last() == start) dimensions.width / 2f else (16 + (times[i] - start) / span * (dimensions.width - 32)).toFloat(), dimensions.height - labelSpace - 10 - (values[i] - min) / (max - min) * (dimensions.height - labelSpace - 20)) }
            val path = Path().apply { moveTo(offsets.first().x, offsets.first().y); offsets.drop(1).forEach { lineTo(it.x, it.y) } }
            ChartGeometry(times, offsets, path)
        }
    }
    val motion = rememberMotionEnabled()
    val draw = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(geometry?.path, motion) {
        if (geometry == null) return@LaunchedEffect
        if (!motion) draw.snapTo(1f) else { draw.snapTo(0f); draw.animateTo(1f, androidx.compose.animation.core.tween(700, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
    }
    fun nearest(x: Float): Int {
        val times = geometry?.times ?: return points.lastIndex
        val start = times.first(); val span = (times.last() - start).coerceAtLeast(1.0)
        val target = start + ((x - 16) / (dimensions.width - 32).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) * span
        val found = times.binarySearch(target)
        if (found >= 0) return found
        val at = (-found - 1).coerceIn(0, times.lastIndex)
        return if (at > 0 && abs(times[at - 1] - target) < abs(times[at] - target)) at - 1 else at
    }
    Canvas(Modifier.fillMaxWidth().height(132.dp).onSizeChanged { dimensions = it }.pointerInput(geometry) { detectTapGestures { select(nearest(it.x)) } }
        .pointerInput(geometry) { detectHorizontalDragGestures(onDragStart = { select(nearest(it.x)) }) { change, _ -> select(nearest(change.position.x)); change.consume() } }) {
        val data = geometry ?: return@Canvas
        val offsets = data.offsets
        val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        val plot = size.height - labelSpace
        repeat(3) { i -> val y = 10 + i * (plot - 20) / 2; drawLine(Line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = dash) }
        // Readings under the points: all of them when there are few, otherwise the first, the last and the chosen one.
        val labelStyle = androidx.compose.ui.text.TextStyle(color = Ink, fontSize = 11.sp, fontFamily = Display, fontWeight = FontWeight.Medium)
        val shownLabels = if (offsets.size <= 6) offsets.indices.toSet() else setOf(0, offsets.lastIndex, selected)
        shownLabels.forEach { i ->
            val p = offsets.getOrNull(i) ?: return@forEach
            val v = points[i].metricValue(metric) ?: return@forEach
            val layout = measurer.measure(androidx.compose.ui.text.AnnotatedString(BigDecimal.valueOf(v.toDouble()).setScale(1, java.math.RoundingMode.HALF_UP).toPlainString()), labelStyle)
            val x = (p.x - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(x, plot + (labelSpace - layout.size.height) / 2))
        }
        // The line is inked from left to right whenever the series changes.
        val shown = draw.value
        clipRect(right = size.width * shown) {
            if (offsets.size > 1) {
                drawPath(data.path, Rust.copy(alpha = .18f), style = Stroke(6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
                drawPath(data.path, Rust, style = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 3.dp.toPx()))))
            }
            if (offsets.size <= 80) offsets.forEach { drawCircle(CardPaper, 3.5.dp.toPx(), it); drawCircle(Rust, 2.5.dp.toPx(), it) }
        }
        offsets.getOrNull(selected)?.let { p -> drawLine(Rust.copy(alpha = .3f), Offset(p.x, 0f), Offset(p.x, size.height), 1.dp.toPx(), pathEffect = dash); drawCircle(Orange.copy(alpha = .18f), 12.dp.toPx(), p); drawCircle(CardPaper, 6.dp.toPx(), p); drawCircle(Orange, 4.dp.toPx(), p) }
    }
}
