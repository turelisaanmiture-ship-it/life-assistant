package cn.afei.jiji.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.feature.ledger.QuotaMeter
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.time.*

private val categories = LedgerCategories.defaults
private class EditorSubmission { var build: (() -> BusinessRecord)? = null }
private val LocalEditorSubmission = staticCompositionLocalOf<EditorSubmission> { error("Editor form has no submission host") }
fun LedgerType.chinese(): String = when (this) { LedgerType.EXPENSE -> "支出"; LedgerType.INCOME -> "收入"; LedgerType.REFUND -> "退款"; LedgerType.TRANSFER -> "转账" }
fun PlanKind.chinese(): String = when (this) { PlanKind.DAY -> "日计划"; PlanKind.DAILY -> "每日计划"; PlanKind.WEEK -> "周计划"; PlanKind.MONTH -> "月计划" }

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun RecordEditor(value: BusinessRecord?, busy: Set<String>, onSave: (BusinessRecord) -> Unit, onDelete: (BusinessRecord) -> Unit, onDismiss: () -> Unit, quotaStatus: QuotaStatus? = null) {
    if (value == null) return
    var confirmDelete by remember(value.meta.id) { mutableStateOf(false) }
    var error by remember(value.meta.id) { mutableStateOf<String?>(null) }
    val submission = remember(value.meta.id) { EditorSubmission() }
    val saving = value.meta.id in busy
    val title = when (value) { is BalanceAccount -> "设置当前余额"; is LedgerEntry -> "记一笔"; is Plan -> if (value.meta.version == 0L) "添加计划" else "修改计划"; is Measurement -> "测量记录"; is Quota -> "配额"; is Profile -> "健康资料"; else -> "编辑记录" }
    SheetFrame(title, onDismiss, busy = saving, footer = {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
        Button(onClick = save@{
            val build = submission.build ?: return@save
            runCatching { build().also { validateRecord(it, LocalDate.now()) } }.onSuccess { error = null; onSave(it) }.onFailure { error = it.message ?: "请检查填写内容" }
        }, enabled = !saving, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (saving) "正在保存…" else "保存") }
    }) { key(value.meta.id) { CompositionLocalProvider(LocalEditorSubmission provides submission) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (value) {
                is BalanceAccount -> BalanceForm(value, saving, onSave)
                is LedgerEntry -> LedgerForm(value, saving, onSave)
                is Plan -> PlanForm(value, saving, onSave)
                is Measurement -> MeasurementForm(value, saving, onSave)
                is Quota -> QuotaForm(value, saving, onSave, quotaStatus)
                is Profile -> ProfileForm(value, saving, onSave)
                else -> Unit
            }
            if (value.meta.version > 0 && value !is Profile && value !is Quota && value !is BalanceAccount) TextButton(onClick = { confirmDelete = true }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("移到回收站", color = MaterialTheme.colorScheme.error, fontSize = 14.sp) }
        }
    } } }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("确认删除这条记录？") }, text = {
        Text(value.label + if (value is Plan && value.kind != PlanKind.DAY) "\n将移除整条计划在全部日期的显示，恢复时保留逐日进度。" else "\n删除后可在回收站恢复。")
    }, confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete(value) }) { Text("确认删除") } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } })
}

@Composable private fun Submit(busy: Boolean, onSave: (BusinessRecord) -> Unit, build: () -> BusinessRecord) {
    val submission = LocalEditorSubmission.current
    SideEffect { submission.build = build }
}

@Composable private fun BalanceForm(record: BalanceAccount, busy: Boolean, onSave: (BusinessRecord) -> Unit) {
    var amount by rememberSaveable(record.meta.id) { mutableStateOf(if (record.meta.version == 0L) "" else Money.format(record.calibratedCents)) }
    Field("当前余额（元）", amount, { amount = it }, keyboardType = KeyboardType.Decimal)
    Text("填写你现在实际有多少钱。已有账目视为已经包含，之后记账会自动增减余额；本次设置不计作收入或支出。", color = Muted, fontSize = 12.sp)
    Submit(busy, onSave) { record.copy(calibratedCents = BalanceRules.parse(amount)) }
}

@Composable private fun LedgerForm(record: LedgerEntry, busy: Boolean, onSave: (BusinessRecord) -> Unit) {
    var type by rememberSaveable(record.meta.id) { mutableStateOf(record.type) }
    var amount by rememberSaveable(record.meta.id) { mutableStateOf(if (record.cents == 0L) "" else Money.format(record.cents)) }
    var category by rememberSaveable(record.meta.id) { mutableStateOf(record.category) }
    var memo by rememberSaveable(record.meta.id) { mutableStateOf(record.note) }
    var date by rememberSaveable(record.meta.id) { mutableStateOf(record.occurredDate) }
    var time by rememberSaveable(record.meta.id) { mutableStateOf(record.occurredTime.orEmpty()) }
    ChoiceRow(LedgerType.entries.map { it to it.chinese() }, type) { type = it }
    Field("金额（元）", amount, { amount = it }, keyboardType = KeyboardType.Decimal)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) { categories.take(3).forEach { c -> FilterChip(category == c, { category = c }, label = { Text(c, fontSize = 12.sp) }) } }
    Field("分类", category, { category = it })
    Field("备注", memo, { memo = it })
    DateField("发生日期", date, { date = it })
    TimeField("发生时分", time, { time = it })
    Text("未提供发生时分时保持空白；添加时刻会单独记录。退款和转账独立列示，不计普通收支或配额。", color = Muted, fontSize = 12.sp)
    Submit(busy, onSave) { record.copy(type = type, cents = Money.parse(amount), category = category.trim(), note = memo.trim(), occurredDate = LocalDate.parse(date).toString(), occurredTime = time.takeIf { it.isNotBlank() }?.let { LocalTime.parse(it).toString() }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PlanForm(record: Plan, busy: Boolean, onSave: (BusinessRecord) -> Unit) {
    var title by rememberSaveable(record.meta.id) { mutableStateOf(record.title) }
    var kind by rememberSaveable(record.meta.id) { mutableStateOf(record.kind) }
    var start by rememberSaveable(record.meta.id) { mutableStateOf(record.startDate) }
    var end by rememberSaveable(record.meta.id) { mutableStateOf(record.endDate.orEmpty()) }
    var clock by rememberSaveable(record.meta.id) { mutableStateOf(record.clock.orEmpty()) }
    var timeHint by rememberSaveable(record.meta.id) { mutableStateOf(record.timeHint.orEmpty()) }
    var stepsJson by rememberSaveable(record.meta.id) { mutableStateOf(record.stepsJson) }
    var weekdaysJson by rememberSaveable(record.meta.id) { mutableStateOf(record.weekdaysJson) }
    Field("计划内容", title, { title = it }, singleLine = false)
    ChoiceRow(PlanKind.entries.map { it to if (it == PlanKind.DAILY) "重复计划" else it.chinese() }, kind) { chosen ->
        kind = chosen
        val day = runCatching { LocalDate.parse(start) }.getOrDefault(LocalDate.now())
        if (chosen == PlanKind.DAY) end = start
        else if (end.isBlank() || end == start) end = when (chosen) { PlanKind.WEEK -> day.plusDays(6).toString(); PlanKind.MONTH -> day.plusMonths(1).minusDays(1).toString(); else -> "" }
    }
    DateField(if (kind == PlanKind.DAY) "安排日期" else "开始日期", start, { start = it; if (kind == PlanKind.DAY) end = it })
    if (kind != PlanKind.DAY) DateField("结束日期", end, { end = it }, optional = kind == PlanKind.DAILY)
    TimeField("安排时分", clock, { clock = it })
    if (clock.isBlank()) Field("时段（可选）", timeHint, { timeHint = it }, placeholder = "例如早晨；不自动推测具体分钟")
    if (kind == PlanKind.DAILY) {
        Text("每周安排（不选则每天）", fontSize = 12.sp, color = Muted)
        val selected = Json.decodeFromString<List<Int>>(weekdaysJson)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..7).forEach { day -> FilterChip(day in selected, { weekdaysJson = Json.encodeToString((if (day in selected) selected - day else selected + day).sorted()) }, label = { Text("周${"一二三四五六日"[day - 1]}", fontSize = 12.sp) }, modifier = Modifier.heightIn(min = 48.dp)) }
        }
    }
    val steps = Json.decodeFromString<List<PlanStep>>(stepsJson)
    steps.forEachIndexed { index, step ->
        HorizontalDivider()
        Field("动作${index + 1}", step.title, { text -> stepsJson = Json.encodeToString(steps.mapIndexed { n, item -> if (n == index) item.copy(title = text.take(80)) else item }) })
        Field("动作${index + 1}说明（可选）", step.detail, { text -> stepsJson = Json.encodeToString(steps.mapIndexed { n, item -> if (n == index) item.copy(detail = text.take(200)) else item }) }, singleLine = false, placeholder = "例如组数、次数、休息或注意事项")
        TextButton(onClick = { stepsJson = Json.encodeToString(steps.filterIndexed { n, _ -> n != index }) }) { Text("移除这个动作", fontSize = 12.sp) }
    }
    if (steps.size < 12) TextButton(onClick = { stepsJson = Json.encodeToString(steps + PlanStep(java.util.UUID.randomUUID().toString(), "")) }) { Text("添加动作（可选）", fontSize = 12.sp) }
    Text(if (kind in listOf(PlanKind.WEEK, PlanKind.MONTH)) "点计划文字只代表当天做过；达到整体目标时再点“达成目标”。" else "没有具体安排时分时，不安排定时通知。", color = Muted, fontSize = 12.sp)
    Submit(busy, onSave) { record.copy(title = title.trim(), kind = kind, startDate = LocalDate.parse(start).toString(), endDate = if (kind == PlanKind.DAY) LocalDate.parse(start).toString() else end.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it).toString() }, clock = clock.takeIf { it.isNotBlank() }?.let { LocalTime.parse(it).toString() }, timeHint = timeHint.takeIf { clock.isBlank() && it.isNotBlank() }, stepsJson = stepsJson, weekdaysJson = if (kind == PlanKind.DAILY) weekdaysJson else "[]") }
}

@Composable private fun MeasurementForm(record: Measurement, busy: Boolean, onSave: (BusinessRecord) -> Unit) {
    val initial = LocalDateTime.parse(record.measuredAt)
    var date by rememberSaveable(record.meta.id) { mutableStateOf(initial.toLocalDate().toString()) }
    var time by rememberSaveable(record.meta.id) { mutableStateOf(if (record.timeKnown) initial.toLocalTime().toString().take(5) else "") }
    var weight by rememberSaveable(record.meta.id) { mutableStateOf(record.weightGrams?.let { BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString() }.orEmpty()) }
    var fat by rememberSaveable(record.meta.id) { mutableStateOf(record.fatBasisPoints?.let { BigDecimal.valueOf(it.toLong(), 2).stripTrailingZeros().toPlainString() }.orEmpty()) }
    Field("体重（kg，可留空）", weight, { weight = it }, modifier = Modifier.semantics { contentDescription = "测量体重" }, keyboardType = KeyboardType.Decimal)
    Field("体脂（%，可留空）", fat, { fat = it }, modifier = Modifier.semantics { contentDescription = "测量体脂" }, keyboardType = KeyboardType.Decimal)
    DateField("测量日期", date, { date = it })
    TimeField("测量时分", time, { time = it })
    Text("体重和体脂可分别记录；不知道时分可以留空，只保存测量日期。", color = Muted, fontSize = 12.sp)
    Submit(busy, onSave) { record.copy(measuredAt = LocalDateTime.of(LocalDate.parse(date), if (time.isBlank()) LocalTime.MIDNIGHT else LocalTime.parse(time)).toString(), weightGrams = weight.takeIf { it.isNotBlank() }?.let(Money::grams), fatBasisPoints = fat.takeIf { it.isNotBlank() }?.let(Money::fat), timeKnown = time.isNotBlank()) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun QuotaForm(record: Quota, busy: Boolean, onSave: (BusinessRecord) -> Unit, status: QuotaStatus?) {
    var period by rememberSaveable(record.meta.id) { mutableStateOf(record.period) }
    var amount by rememberSaveable(record.meta.id) { mutableStateOf(Money.format(record.limitCents)) }
    var chosen by remember { mutableStateOf(QuotaRules.categories(record).toSet()) }
    var limitsJson by rememberSaveable(record.meta.id) { mutableStateOf(Json.encodeToString(QuotaRules.limits(record).mapValues { Money.format(it.value) })) }
    val limitFields = Json.decodeFromString<Map<String, String>>(limitsJson)
    var remind by rememberSaveable(record.meta.id) { mutableStateOf(record.remind) }
    SmallSection("周期")
    ChoiceRow(listOf("day" to "每日", "week" to "每周", "month" to "每月"), period) { period = it }
    SmallSection("限额")
    Field("总限额（元）", amount, { amount = it }, keyboardType = KeyboardType.Decimal)
    SmallSection("统计范围")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(chosen.isEmpty(), { chosen = emptySet() }, label = { Text("全部支出", fontSize = 12.sp) })
        (categories + chosen).distinct().forEach { category -> FilterChip(category in chosen, {
            if (category in chosen) { chosen = chosen - category; limitsJson = Json.encodeToString(limitFields - category) } else chosen = chosen + category
        }, label = { Text(category, fontSize = 12.sp) }) }
    }
    SmallSection("分类限额（可选）")
    (if (chosen.isEmpty()) (categories + limitFields.keys).distinct() else chosen.sorted()).forEach { category ->
        Field("${category}限额（元，可留空）", limitFields[category].orEmpty(), { text -> limitsJson = Json.encodeToString(limitFields + (category to text)) }, keyboardType = KeyboardType.Decimal)
    }
    Text("总额和各分类限额分别生效；分项留空时只按总额限制。", color = Muted, fontSize = 12.sp)
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text("启用提醒", fontSize = 16.sp); Text("关闭后仍计算已花、剩余和超额", color = Muted, fontSize = 12.sp) }; Switch(remind, { remind = it }) }
    Text("修改从今天生效，历史查看保留当时规则；当前周期已有的匹配支出会计入。", color = Muted, fontSize = 12.sp)
    status?.takeIf { it.quota?.meta?.id == record.meta.id }?.let {
        SmallSection("当前使用情况")
        Column(Modifier.fillMaxWidth().background(Forest, RoundedCornerShape(14.dp)).padding(14.dp)) { QuotaMeter(it) }
    }
    Submit(busy, onSave) { record.copy(period = period, limitCents = Money.parse(amount), categoriesJson = Json.encodeToString(chosen.sorted()), remind = remind,
        categoryLimitsJson = Json.encodeToString(limitFields.filterValues { it.isNotBlank() }.mapValues { Money.parse(it.value) })) }
}

@Composable private fun ProfileForm(record: Profile, busy: Boolean, onSave: (BusinessRecord) -> Unit) {
    var height by rememberSaveable(record.meta.id) { mutableStateOf(record.heightMm?.let { BigDecimal.valueOf(it.toLong(), 1).stripTrailingZeros().toPlainString() }.orEmpty()) }
    var birthday by rememberSaveable(record.meta.id) { mutableStateOf(record.birthday.orEmpty()) }
    var birthYear by rememberSaveable(record.meta.id) { mutableStateOf(record.birthYear?.toString().orEmpty()) }
    var birthMonth by rememberSaveable(record.meta.id) { mutableStateOf(record.birthMonth?.toString().orEmpty()) }
    var birthDay by rememberSaveable(record.meta.id) { mutableStateOf(record.birthDay?.toString().orEmpty()) }
    var reportedAge by rememberSaveable(record.meta.id) { mutableStateOf(record.reportedAge?.toString().orEmpty()) }
    var ageAsOf by rememberSaveable(record.meta.id) { mutableStateOf(record.ageAsOf ?: LocalDate.now().toString()) }
    Field("身高（cm，可留空）", height, { height = it }, keyboardType = KeyboardType.Decimal)
    DateField("完整出生日期（可留空）", birthday, { birthday = it; if (it.isBlank()) { birthYear = ""; birthMonth = ""; birthDay = "" } }, optional = true)
    if (birthday.isBlank()) {
        Field("出生年份（可留空）", birthYear, { birthYear = it }, keyboardType = KeyboardType.Number)
        ResponsivePair(first = { Field("月份（可留空）", birthMonth, { birthMonth = it }, it, keyboardType = KeyboardType.Number) },
            second = { Field("日期（可留空）", birthDay, { birthDay = it }, it, keyboardType = KeyboardType.Number) })
        Field("已知年龄（可留空）", reportedAge, { reportedAge = it }, keyboardType = KeyboardType.Number)
        if (reportedAge.isNotBlank()) DateField("年龄提供日期", ageAsOf, { ageAsOf = it })
    }
    Text("知道多少就记多少。完整生日用于计算年龄；自述年龄保留提供日期。", color = Muted, fontSize = 12.sp)
    Submit(busy, onSave) {
        val full = birthday.takeIf { it.isNotBlank() }?.let(LocalDate::parse)
        record.copy(heightMm = height.takeIf { it.isNotBlank() }?.let { BigDecimal(it).movePointRight(1).intValueExact() }, birthday = full?.toString(),
            birthYear = full?.year ?: birthYear.takeIf { it.isNotBlank() }?.toInt(), birthMonth = full?.monthValue ?: birthMonth.takeIf { it.isNotBlank() }?.toInt(), birthDay = full?.dayOfMonth ?: birthDay.takeIf { it.isNotBlank() }?.toInt(),
            reportedAge = if (full != null) null else reportedAge.takeIf { it.isNotBlank() }?.toInt(), ageAsOf = if (full != null || reportedAge.isBlank()) null else LocalDate.parse(ageAsOf).toString())
    }
}
