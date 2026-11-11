package cn.afei.jiji.feature.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
        PageHeader("健康", "留意变化，也照顾好自己", vm::newMeasurement, onSearch = onSearch)
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MetricCard("体重", "weight", overview.firstWeight, overview.latestWeight, metric == "weight", Modifier.weight(1f)) { vm.metric.value = "weight" }
                MetricCard("体脂率", "fat", overview.firstFat, overview.latestFat, metric == "fat", Modifier.weight(1f)) { vm.metric.value = "fat" }
            } }
            item { Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).padding(16.dp)) {
                Text(if (metric == "weight") "体重变化" else "体脂变化", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                ChoiceRow(listOf(7 to "近7天", 30 to "近30天", 0 to "全部"), range) { vm.range.value = it }
                if (points.isEmpty()) EmptyState("还没有${if (metric == "weight") "体重" else "体脂"}测量点，记录后就能看到变化。")
                else {
                    Text(selected!!.metricLabel(metric), fontSize = 26.sp, color = Forest, modifier = Modifier.padding(top = 12.dp))
                    Text(measurementTime(selected), color = Muted, fontSize = 12.sp)
                    MeasurementChart(points, metric, index) { vm.select(it, metric) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { vm.select(index - 1, metric) }, enabled = index > 0) { SketchIcon("back", Modifier.size(16.dp)) }
                        Text("${index + 1} / ${points.size} 个实测点", modifier = Modifier.weight(1f), color = Muted, fontSize = 12.sp)
                        TextButton(onClick = { vm.edit(selected) }) { Text("修改", fontSize = 12.sp) }
                        IconButton(onClick = { vm.select(index + 1, metric) }, enabled = index < points.lastIndex) { SketchIcon("next", Modifier.size(16.dp)) }
                    }
                    val first = points.first().metricValue(metric)!!
                    val last = points.last().metricValue(metric)!!
                    Text("区间变化 ${if (last >= first) "+" else ""}${"%.1f".format(last - first)} ${if (metric == "weight") "kg" else "个百分点"}", color = Muted, fontSize = 12.sp)
                }
            } }
            item { SmallSection("基本资料", "修改资料", vm::configureProfile) }
            item { Row(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).padding(17.dp)) {
                Text(profile?.heightMm?.let { "身高 ${BigDecimal.valueOf(it.toLong(), 1).stripTrailingZeros().toPlainString()} cm" } ?: "身高未填写", fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(profile?.let { HealthDetails.ageLabel(it, today) } ?: "年龄未填写", fontSize = 16.sp)
            } }
            item { SmallSection("最近记录", "查看全部", { historyOpen = true }) }
            if (recent.isEmpty()) item { EmptyState("还没有测量记录。") }
            items(recent.size, key = { "recent:${recent[it].meta.id}" }) { i ->
                val row = recent[i]
                Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(14.dp)).clickable { vm.edit(row) }.padding(14.dp)) {
                    Text(recordText(row), fontSize = 14.sp, lineHeight = 25.sp)
                }
            }
            item { SoftButton("记一次测量", onClick = vm::newMeasurement) }
        }
    }
    RecordEditor(editor, busy, vm::save, vm::delete, vm::closeEditor)
    if (historyOpen) ModalBottomSheet(onDismissRequest = { historyOpen = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Paper) {
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text("测量历史", style = MaterialTheme.typography.titleLarge)
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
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
    Surface(modifier.semantics { contentDescription = if (metric == "weight") "查看体重曲线" else "查看体脂曲线" }.clickable(onClick = onClick),
        color = if (selected) Soft else Color.White, shape = RoundedCornerShape(17.dp), border = BorderStroke(1.dp, if (selected) Color(0xFFC5D5B9) else Color.White)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) { SketchIcon(if (metric == "weight") "weight" else "health", Modifier.size(15.dp)); Text(title, color = Muted, fontSize = 14.sp, modifier = Modifier.padding(start = 7.dp)) }
            Text(latest?.metricLabel(metric) ?: if (metric == "weight") "— kg" else "— %", color = Forest, fontSize = 26.sp, modifier = Modifier.padding(top = 10.dp))
            Text(latest?.let(::measurementTime) ?: "还没有测量", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            val change = if (latest == null || first == null) null else if (metric == "weight")
                BigDecimal.valueOf(latest.weightGrams!! - first.weightGrams!!, 3) else BigDecimal.valueOf((latest.fatBasisPoints!! - first.fatBasisPoints!!).toLong(), 2)
            Text(change?.let { "较首次 ${if (it.signum() > 0) "+" else ""}${it.stripTrailingZeros().toPlainString()} ${if (metric == "weight") "kg" else "个百分点"}" } ?: "没测的可以留空", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

private data class ChartGeometry(val times: List<Double>, val offsets: List<Offset>, val path: Path)
@Composable private fun MeasurementChart(points: List<Measurement>, metric: String, selected: Int, select: (Int) -> Unit) {
    var dimensions by remember { mutableStateOf(IntSize.Zero) }
    val geometry by produceState<ChartGeometry?>(null, points, metric, dimensions) {
        if (points.isEmpty() || dimensions.width == 0 || dimensions.height == 0) return@produceState
        value = withContext(Dispatchers.Default) {
            val times = points.map { LocalDateTime.parse(it.measuredAt).atZone(ZoneId.of(it.zoneId)).toInstant().toEpochMilli().toDouble() }
            val values = points.map { it.metricValue(metric)!! }
            val start = times.first(); val span = (times.last() - start).coerceAtLeast(1.0)
            val min = values.min() - .3f; val max = values.max() + .3f
            val offsets = times.indices.map { i -> Offset(if (times.last() == start) dimensions.width / 2f else (8 + (times[i] - start) / span * (dimensions.width - 16)).toFloat(), dimensions.height - 14 - (values[i] - min) / (max - min) * (dimensions.height - 28)) }
            val path = Path().apply { moveTo(offsets.first().x, offsets.first().y); offsets.drop(1).forEach { lineTo(it.x, it.y) } }
            ChartGeometry(times, offsets, path)
        }
    }
    fun nearest(x: Float): Int {
        val times = geometry?.times ?: return points.lastIndex
        val start = times.first(); val span = (times.last() - start).coerceAtLeast(1.0)
        val target = start + ((x - 8) / (dimensions.width - 16).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) * span
        val found = times.binarySearch(target)
        if (found >= 0) return found
        val at = (-found - 1).coerceIn(0, times.lastIndex)
        return if (at > 0 && abs(times[at - 1] - target) < abs(times[at] - target)) at - 1 else at
    }
    Canvas(Modifier.fillMaxWidth().height(170.dp).onSizeChanged { dimensions = it }.pointerInput(geometry) { detectTapGestures { select(nearest(it.x)) } }
        .pointerInput(geometry) { detectHorizontalDragGestures { change, _ -> select(nearest(change.position.x)); change.consume() } }) {
        val data = geometry ?: return@Canvas
        val offsets = data.offsets
        repeat(3) { i -> val y = 14 + i * (size.height - 28) / 2; drawLine(Soft, Offset(0f, y), Offset(size.width, y), 1f) }
        if (offsets.size > 1) {
            drawPath(data.path, Forest, style = Stroke(2.dp.toPx()))
        }
        if (offsets.size <= 80) offsets.forEach { drawCircle(Forest, 2.5.dp.toPx(), it) }
        offsets.getOrNull(selected)?.let { p -> drawLine(Muted.copy(alpha = .5f), Offset(p.x, 0f), Offset(p.x, size.height), 1f); drawCircle(Color.White, 6.dp.toPx(), p); drawCircle(Forest, 4.dp.toPx(), p) }
    }
}
