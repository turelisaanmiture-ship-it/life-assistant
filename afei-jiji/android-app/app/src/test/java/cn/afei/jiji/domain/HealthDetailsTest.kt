package cn.afei.jiji.domain

import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class HealthDetailsTest {
    private val meta = newMeta("health", id = "profile", now = 1)
    private val day = LocalDate.parse("2026-11-11")
    private fun data(text: String) = Json.parseToJsonElement(text).jsonObject
    @Test fun reportedAgeKeepsTheDateWithoutInventingABirthday() {
        val profile = HealthToolInput.profile(meta, null, data("""{"age":42}"""), "我42岁", day.toString())
        validateRecord(profile, day)
        assertNull(profile.birthday); assertNull(profile.birthYear)
        assertEquals(42, profile.reportedAge); assertEquals(day.toString(), profile.ageAsOf)
        assertEquals("42 岁（2026-11-11 提供）", HealthDetails.ageLabel(profile, day.plusYears(2)))
    }
    @Test fun partialBirthdayCanBeCompletedAcrossMessagesWithoutLosingKnownParts() {
        val year = HealthToolInput.profile(meta, null, data("""{"birth_year":1984}"""), "我1984年出生", day.toString())
        assertNull(year.birthday)
        val complete = HealthToolInput.profile(meta, year, data("""{"birth_month":7,"birth_day":8}"""), "7月8日", day.toString())
        validateRecord(complete, day); assertEquals("1984-07-08", complete.birthday)
    }
    @Test fun explicitClearRemovesHealthFieldsWhileOmissionPreservesThem() {
        val before = Profile(meta, 1700, "1984-07-08", 1984, 7, 8)
        val kept = HealthToolInput.profile(meta, before, data("{}"), "核对资料", day.toString())
        assertEquals(before, kept)
        val cleared = HealthToolInput.profile(meta, before, data("""{"clear_fields":["height","birthday"]}"""), "清空身高和生日", day.toString())
        assertNull(cleared.heightMm); assertNull(cleared.birthday); assertNull(cleared.birthYear); assertNull(cleared.birthMonth)
    }
    @Test fun ageCannotSilentlyOverwriteAContradictoryBirthday() {
        val before = Profile(meta, null, "1984-07-08")
        assertThrows(IllegalArgumentException::class.java) {
            HealthToolInput.profile(meta, before, data("""{"age":43}"""), "我43岁", day.toString())
        }
        assertEquals("1984-07-08", before.birthday)
    }
    @Test fun onlyTheDateIsStoredWhenThePastMeasurementHasNoClock() {
        val turn = AiTurn("t", "u", "a", "health", 0, "2026-11-11", "Asia/Shanghai", 1794361500000, "querying")
        val measurement = HealthToolInput.measurement(meta.copy(id = "m"), null, data("""{"measured_at":"2026-11-10T12:00","weight":"80"}"""), "昨天称了80公斤", turn)
        assertEquals("2026-11-10T00:00", measurement.measuredAt); assertFalse(measurement.timeKnown)
        assertEquals(80000L, measurement.weightGrams)
        validateRecord(measurement, day)
    }
    @Test fun correctingAWeightKeepsItsOriginalMeasurementTimeAndPrecision() {
        val before = Measurement(meta.copy(id = "m"), "2026-11-10T23:37", "Asia/Shanghai", 85000)
        val turn = AiTurn("t", "u", "a", "health", 0, "2026-11-11", "Asia/Shanghai", 1794361500000, "querying")
        val after = HealthToolInput.measurement(before.meta, before, data("""{"weight":"80"}"""), "昨天那条改成80公斤", turn)
        assertEquals(before.measuredAt, after.measuredAt); assertTrue(after.timeKnown); assertEquals(80000L, after.weightGrams)
    }
    @Test fun numericFormattingAndJsonTypesDoNotChangeBusinessValues() {
        for (value in listOf(JsonPrimitive(80), JsonPrimitive("80"), JsonPrimitive("80.0")))
            assertTrue(ExpectedValues.matches("weight", value, JsonPrimitive("80.000")))
        assertFalse(ExpectedValues.matches("weight", JsonPrimitive(85), JsonPrimitive("80.000")))
        assertFalse(ExpectedValues.matches("title", JsonPrimitive("80"), JsonPrimitive("80.000")))
        assertTrue(ExpectedValues.matches("clock", JsonPrimitive("20:00"), JsonPrimitive("20:00:00")))
    }
    @Test fun invalidBirthPartsAndFutureAgeDatesAreRejected() {
        assertThrows(java.time.DateTimeException::class.java) { HealthDetails.validate(Profile(meta, null, null, birthMonth = 2, birthDay = 30), day) }
        assertThrows(IllegalArgumentException::class.java) { HealthDetails.validate(Profile(meta, null, null, reportedAge = 42, ageAsOf = "2026-11-12"), day) }
    }
    @Test fun aShortAnswerCanSupplyOneBirthPartWithoutInventingTheRest() {
        val profile = HealthToolInput.profile(meta, null, data("""{"birth_year":1984}"""), "1984", day.toString())
        assertEquals(1984, profile.birthYear); assertNull(profile.birthday); assertNull(profile.birthMonth)
        assertThrows(IllegalArgumentException::class.java) {
            HealthToolInput.profile(meta, null, data("""{"birthday":"1984-01-01"}"""), "今天2026-11-11，我42岁", day.toString())
        }
    }
}
