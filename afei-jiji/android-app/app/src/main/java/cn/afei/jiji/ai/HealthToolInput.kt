package cn.afei.jiji.ai

import cn.afei.jiji.data.local.*
import cn.afei.jiji.domain.*
import kotlinx.serialization.json.*
import java.math.BigDecimal
import java.time.*

/** Missing fields keep their values. Explicit null/clear_fields clear only nullable fields. */
class FieldPatch(private val data: JsonObject, nullable: Set<String>) {
    val cleared = data["clear_fields"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet().orEmpty()
    init {
        require(cleared.all { it in nullable }) { "包含不可清空的字段" }
        require(cleared.none { data[it] != null && data[it] !is JsonNull }) { "同一字段不能同时填写和清空" }
        require(data.filterValues { it is JsonNull }.keys.all { it in nullable }) { "必填字段不能清空" }
    }
    fun has(key: String) = key in data || key in cleared
    fun text(key: String, previous: String? = null): String? = if (!has(key)) previous
        else if (key in cleared || data[key] is JsonNull) null else data[key]?.jsonPrimitive?.content
    fun integer(key: String, previous: Int? = null): Int? = if (!has(key)) previous else text(key)?.toInt()
}

object HealthToolInput {
    fun profile(meta: RecordMeta, previous: Profile?, data: JsonObject, userText: String, day: String): Profile {
        val patch = FieldPatch(data, setOf("height", "birthday", "birth_year", "birth_month", "birth_day", "age", "age_as_of"))
        val oldBirthday = previous?.birthday?.let(LocalDate::parse)
        var year = patch.integer("birth_year", previous?.birthYear ?: oldBirthday?.year)
        var month = patch.integer("birth_month", previous?.birthMonth ?: oldBirthday?.monthValue)
        var date = patch.integer("birth_day", previous?.birthDay ?: oldBirthday?.dayOfMonth)
        var birthday = patch.text("birthday", previous?.birthday)
        if (patch.has("birthday")) {
            if (birthday == null) { year = null; month = null; date = null }
            else {
                val value = LocalDate.parse(birthday)
                val fullDate = Regex("[0-9]{4}[-/][0-9]{1,2}[-/][0-9]{1,2}|[0-9一二三四五六七八九〇零]{4}年[0-9一二三四五六七八九十]{1,3}月[0-9一二三四五六七八九十]{1,3}日").containsMatchIn(userText)
                val knownParts = (year == value.year && month == value.monthValue && date == value.dayOfMonth)
                require(fullDate || knownParts && listOf("birth_year", "birth_month", "birth_day").any(patch::has)) { "生日需要明确的年月日；只有年龄请保存age，不推算生日" }
                year = value.year; month = value.monthValue; date = value.dayOfMonth
            }
        } else if (listOf("birth_year", "birth_month", "birth_day").any(patch::has)) {
            birthday = if (year != null && month != null && date != null) LocalDate.of(year, month, date).toString() else null
        }
        val reportedAge = patch.integer("age", previous?.reportedAge)
        val ageOn = if (reportedAge == null) null else if (patch.has("age")) patch.text("age_as_of") ?: day else patch.text("age_as_of", previous?.ageAsOf)
        if (patch.has("age") && reportedAge != null && birthday != null) require(age(LocalDate.parse(birthday), LocalDate.parse(ageOn!!)) == reportedAge) {
            "这次年龄与已有生日不一致，请先核对哪一项需要纠正，不覆盖生日" }
        return Profile(meta, patch.text("height", previous?.heightMm?.let { BigDecimal.valueOf(it.toLong(), 1).toPlainString() })?.let { BigDecimal(it).movePointRight(1).intValueExact() },
            birthday, year, month, date, reportedAge, ageOn)
    }

    fun measurement(meta: RecordMeta, previous: Measurement?, data: JsonObject, userText: String, turn: AiTurn): Measurement {
        val patch = FieldPatch(data, setOf("weight", "fat"))
        val sent = Instant.ofEpochMilli(turn.createdAt).atZone(ZoneId.of(turn.zoneId)).toLocalDateTime().withSecond(0).withNano(0)
        val supplied = data["measured_at"]?.jsonPrimitive?.content
        val day = supplied?.take(10)?.let(LocalDate::parse) ?: previous?.measuredAt?.take(10)?.let(LocalDate::parse) ?: sent.toLocalDate()
        val explicitTime = supplied != null && supplied.length > 10 && IntentPolicy.hasExplicitClock(userText)
        val known = when { data["time_known"]?.jsonPrimitive?.booleanOrNull == false -> false; explicitTime -> true; previous != null -> previous.timeKnown; supplied?.length == 10 -> false; day == sent.toLocalDate() -> true; else -> false }
        val at = when {
            explicitTime -> LocalDateTime.parse(supplied)
            !known -> day.atStartOfDay()
            previous != null -> LocalDateTime.of(day, LocalDateTime.parse(previous.measuredAt).toLocalTime())
            else -> sent
        }
        return Measurement(meta, at.toString(), previous?.zoneId ?: turn.zoneId,
            patch.text("weight", previous?.weightGrams?.let { BigDecimal.valueOf(it, 3).toPlainString() })?.let(Money::grams),
            patch.text("fat", previous?.fatBasisPoints?.let { BigDecimal.valueOf(it.toLong(), 2).toPlainString() })?.let(Money::fat), known)
    }
}
