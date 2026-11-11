package cn.afei.jiji.domain

import cn.afei.jiji.ai.*
import cn.afei.jiji.data.local.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class QuotaRulesTest {
    private val meta = newMeta("quota-tests", id = "quota")
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject
    @Test fun aTotalAndTwoCategoryLimitsAreOneCompleteQuotaAndCanBeCalculatedWithoutRounding() {
        val quota = QuotaInput.record(meta, null, obj("""{"period":"day","category_limits":{"餐饮":"20.000","水":5}}"""))
        assertEquals(2500L, quota.limitCents)
        assertEquals(listOf("伙食", "饮水"), QuotaRules.categories(quota))
        assertEquals(mapOf("伙食" to 2000L, "饮水" to 500L), QuotaRules.limits(quota))
        validateRecord(quota, LocalDate.of(2026, 11, 11))
        assertTrue(QuotaRules.confirmation(quota).contains("25.00元"))
        assertTrue(QuotaRules.confirmation(quota).contains("伙食 20.00元"))
    }
    @Test fun omittedCategoryLimitsKeepThePreviousSplitAndExplicitClearingRemovesOnlyTheSplit() {
        val original = QuotaInput.record(meta, null, obj("""{"amount":25,"category_limits":{"伙食":20,"饮水":5}}"""))
        val kept = QuotaInput.record(meta, original, obj("""{"remind":true}"""))
        assertEquals(QuotaRules.limits(original), QuotaRules.limits(kept)); assertTrue(kept.remind)
        for (clear in listOf("""{"category_limits":{}}""", """{"category_limits":null}""", """{"clear_fields":["category_limits"]}""")) {
            val cleared = QuotaInput.record(meta, kept, obj(clear))
            assertEquals(2500L, cleared.limitCents); assertTrue(QuotaRules.limits(cleared).isEmpty()); assertTrue(cleared.remind)
        }
    }
    @Test fun categoryOrderAliasesAndNumericSpellingsDoNotProduceFalseMismatches() {
        assertTrue(ExpectedValues.matches("categories", obj("""{"v":["水","餐饮"]}""")["v"]!!, obj("""{"v":["伙食","饮水"]}""")["v"]))
        assertTrue(ExpectedValues.matches("category_limits", obj("""{"v":{"水":5,"餐饮":"20.000"}}""")["v"]!!, obj("""{"v":{"伙食":"20.00","饮水":"5.00"}}""")["v"]))
        assertFalse(ExpectedValues.matches("category_limits", obj("""{"v":{"水":6}}""")["v"]!!, obj("""{"v":{"饮水":5}}""")["v"]))
        assertEquals(setOf("伙食", "餐饮", "饮食", "吃饭"), LedgerCategories.matching(listOf("餐饮")).toSet())
        assertEquals(listOf("宠物"), LedgerCategories.matching(listOf("宠物")))
    }
    @Test fun conflictingAliasesFractionalCentsAndLimitsOutsideTheScopeAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { QuotaInput.record(meta, null, obj("""{"amount":25,"category_limits":{"伙食":20,"餐饮":21}}""")) }
        assertThrows(ArithmeticException::class.java) { QuotaInput.record(meta, null, obj("""{"amount":"25.001"}""")) }
        val invalid = QuotaInput.record(meta, null, obj("""{"amount":25,"categories":["交通"],"category_limits":{"水":5}}"""))
        assertThrows(IllegalArgumentException::class.java) { validateRecord(invalid, LocalDate.of(2026, 11, 11)) }
    }
    @Test fun changingOnlyAClientReferenceCannotEvadeTheRepeatedCallGuard() {
        val guard = ToolLoopProgress()
        for (n in 1..3) {
            val amount = listOf("20", "\"20.000\"", "20.00")[n - 1]
            val categories = if (n == 2) "[\"水\",\"餐饮\"]" else "[\"伙食\",\"饮水\"]"
            val call = RawToolCall("call-$n", "submit_operations", """{"actions":[{"client_ref":"ref-$n","source_quote":"原话$n","module":"quota","op":"update","data":{"amount":$amount,"categories":$categories}}]}""")
            assertEquals(n == 3, guard.stalled(listOf(call)))
        }
    }
    @Test fun malformedButParseableOperationsStayAvailableForTheNormalParameterRepair() {
        for (raw in listOf("{}", "[]", "{\"actions\":null}", "{\"actions\":[null]}")) {
            val guard = ToolLoopProgress()
            assertFalse(guard.stalled(listOf(RawToolCall("repairable", "submit_operations", raw))))
        }
    }
}
