package cn.afei.jiji.app

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun recordModuleLabel(kind: String): String = when (kind) { "balance" -> "余额"; "ledger" -> "账目"; "plan" -> "计划"; "note" -> "字条"; "measurement" -> "健康测量"; "profile" -> "健康资料"; "quota" -> "支出配额"; "memory" -> "个人印象"; "message" -> "聊天原话"; else -> "记录" }

fun timeText(at: Long, zone: String = ZoneId.systemDefault().id): String = Instant.ofEpochMilli(at).atZone(ZoneId.of(zone)).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
fun measurementTime(record: Measurement): String = if (record.timeKnown) record.measuredAt.replace('T', ' ') else record.measuredAt.take(10) + "（时分未提供）"
fun recordText(record: BusinessRecord): String = when (record) {
    is BalanceAccount -> "余额校准：¥${Money.format(record.calibratedCents)}\n校准时已有账目已经包含，本次不计作收入或支出。\n操作：${timeText(record.meta.updatedAt, record.meta.updatedZone)}"
    is LedgerEntry -> "${when (record.type) { LedgerType.EXPENSE -> "支出"; LedgerType.INCOME -> "收入"; LedgerType.REFUND -> "退款"; LedgerType.TRANSFER -> "转账" }} · ${record.category} ¥${Money.format(record.cents)}\n${record.note}\n发生：${record.occurredDate}${record.occurredTime?.let { " $it" }.orEmpty()}\n录入：${timeText(record.meta.createdAt, record.meta.createdZone)}"
    is Plan -> "${record.title}\n${when (record.kind) { PlanKind.DAY -> "日计划"; PlanKind.DAILY -> "重复计划"; PlanKind.WEEK -> "周目标"; PlanKind.MONTH -> "月目标" }} · ${record.startDate}${record.endDate?.let { "—$it" }.orEmpty()} ${record.clock ?: record.timeHint ?: "未指定时分"}" + PlanContent.describe(record) + if (record.adjustmentsJson == "[]") "" else "\n基础时间如上，最近调整：\n" + PlanSchedule(record).rules.takeLast(3).joinToString("\n") { it.description() }
    is Note -> "${record.title}\n${record.body}"
    is Measurement -> "测量：${measurementTime(record)}\n体重 ${record.weightGrams?.let { java.math.BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString() + " kg" } ?: "未测"} · 体脂 ${record.fatBasisPoints?.let { java.math.BigDecimal.valueOf(it.toLong(), 2).stripTrailingZeros().toPlainString() + "%" } ?: "未测"}\n录入：${timeText(record.meta.createdAt, record.meta.createdZone)}"
    is Quota -> "${QuotaRules.period(record.period)}总配额 ¥${Money.format(record.limitCents)}\n${QuotaRules.scope(record)}" + QuotaRules.breakdown(record).takeIf { it.isNotBlank() }?.let { "\n$it" }.orEmpty() + "\n提醒${if (record.remind) "开" else "关"}"
    is Profile -> "身高 ${record.heightMm?.let { java.math.BigDecimal.valueOf(it.toLong(), 1).toPlainString() + "cm" } ?: "未提供"}\n出生信息 ${HealthDetails.birthdayLabel(record)}" + record.reportedAge?.let { "\n自述年龄 $it 岁（${record.ageAsOf} 提供）" }.orEmpty()
    is Memory -> record.content.ifBlank { "印象原文已遗忘" }
    is Message -> record.text.ifBlank { "聊天正文不保留在操作快照中" }
}

fun mutationText(mutation: Mutation, current: BusinessRecord?): String = when (mutation) {
    is Mutation.Schedule -> "${current?.label.orEmpty()}\n${mutation.description()}"
    is Mutation.Put -> "${if (mutation.expectedVersion == 0L) "新增" else "修改"}：${recordText(mutation.record)}"
    is Mutation.Delete -> "删除：${current?.let(::recordText) ?: mutation.id}"
    is Mutation.Restore -> "恢复：${current?.label ?: mutation.id}"
    is Mutation.Progress -> "${if (mutation.done) "完成" else "取消完成"} ${mutation.day}：${current?.label.orEmpty()}"
    is Mutation.StepProgress -> "${mutation.day}：${current?.label.orEmpty()}\n" + mutation.checks.joinToString("\n") { check -> "${if (check.done) "完成动作" else "取消动作完成"} ${check.id}" }
    is Mutation.Goal -> "${when (mutation.state) { "achieved" -> "达成目标"; "ended" -> "结束目标"; else -> "撤回目标状态" }}：${current?.label.orEmpty()}"
    is Mutation.Remember -> "保存印象：${mutation.record.content}"
    is Mutation.Forget -> "遗忘印象：${current?.label.orEmpty()}"
    is Mutation.Revert -> "撤销之前的${if (mutation.eventId == null) "整组剩余操作" else "一项操作"}"
}
