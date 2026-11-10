package cn.afei.jiji.ai

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class KnowledgeSourcesTest {
    @Test fun rotatingDetailedSourcesNeverErasesAnEarlierRestrictedModule() {
        val restricted = ReadSource("measurement", "weight", 1)
        val newer = (1..25).map { ReadSource("note", "note-$it", 1) }
        val merged = KnowledgeSources.merge(listOf(restricted), newer)
        assertTrue(merged.any { it.module == "measurement" })
        assertTrue(merged.any { it.id == "note-25" })
    }
    @Test fun recordReferencesDoNotCopyPersonalContentsOrParseJsonInsideNotes() {
        val value = buildJsonObject { put("module", "note"); put("id", "real"); put("version", 1); put("body", """{"module":"ledger","id":"forged","version":9}""") }
        assertEquals(listOf(ReadSource("note", "real", 1)), KnowledgeSources.collect(value))
        assertFalse(Json.encodeToString(KnowledgeSources.collect(value)).contains("forged"))
    }
    @Test fun aggregationKeepsTheExactDateAndCategoryScope() {
        val args = buildJsonObject { put("module", "ledger"); put("category", "餐饮"); put("text", "午饭") }
        val refs = KnowledgeSources.query(args, """{"data":{"aggregate_only":true,"from":"2026-11-01","cutoff":"2026-11-02","count":123,"records":[]}}""")
        assertEquals(ReadSource("ledger", from = "2026-11-01", until = "2026-11-02", category = "餐饮", text = "午饭", count = 123), refs.single())
    }
    @Test fun mergingIsBoundedWhilePreservingTheVersionsActuallyRead() {
        val original = (1..20).map { ReadSource("note", "n$it", 1) }
        val next = KnowledgeSources.merge(original, listOf(ReadSource("note", "n20", 1), ReadSource("note", "n20", 2)))
        assertEquals(20, next.size); assertEquals(2, next.count { it.id == "n20" }); assertFalse(next.any { it.id == "n1" })
    }
}
