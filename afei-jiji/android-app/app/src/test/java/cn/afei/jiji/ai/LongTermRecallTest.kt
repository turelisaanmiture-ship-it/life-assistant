package cn.afei.jiji.ai

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
class LongTermRecallTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var tools: AiTools
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-01T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "recall"
    private val old get() = clock.millis() - 365L * 86_400_000
    private val day = LocalDate.parse("2026-11-01")
    private fun meta(id: String, at: Long = old) = newMeta(epoch, id = id, now = at).copy(version = 1, createdZone = clock.zone.id, updatedZone = clock.zone.id)
    private fun turn() = AiTurn("current", "current-user", "current-assistant", epoch, 0, day.toString(), clock.zone.id, clock.millis(), "querying")
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(contextMode = "balanced", memoryEnabled = true) }
        db.dao().put(db.dao().state().copy(contextCutoffAt = 0))
        records = RecordService(db, settings, gate, json, clock)
        tools = AiTools(records, json, clock)
    }
    @After fun close() { db.close() }
    private suspend fun remember(id: String, content: String, at: Long = old, until: String? = null): Memory {
        val value = Memory(meta(id, at), content, MemoryKind.FACT, windowEnd = until)
        db.dao().put(value); db.dao().put(MemoryEvidence(id, "manual", "source-$id", 1, "memory"))
        return value
    }
    private suspend fun history(text: String, from: String? = null): JsonArray {
        val args = buildJsonObject { put("text", text); if (from != null) put("from", from) }
        return json.parseToJsonElement(tools.userHistory(args, settings.read(), turn())).jsonObject["records"]!!.jsonArray
    }

    @Test fun aYearOldPreferenceAndOriginalMessageSurviveHundredsOfNewerUnrelatedRows() = runBlocking {
        remember("old-diet", "点菜不要香菜，饮食喜欢清淡")
        db.dao().put(Message(meta("old-bicycle"), "user", "去年在青石镇修过自行车", null))
        repeat(250) { i ->
            remember("new-memory-$i", "日常偏好 item$i", old + i + 1)
            db.dao().put(Message(meta("new-message-$i", old + i + 1), "user", "普通聊天 item$i", null))
        }
        assertTrue(tools.relevantMemories(settings.read(), day, recallQuery = "香菜点菜怎么选").any { it.meta.id == "old-diet" })
        val source = history("青石镇自行车").single().jsonObject
        assertEquals("old-bicycle", source["source_message_id"]!!.jsonPrimitive.content)
        assertEquals(1L, source["source_version"]!!.jsonPrimitive.long)
        assertTrue(source["sent_at"]!!.jsonPrimitive.content.startsWith("2025-11-01"))
        assertTrue(history("青石镇自行车", "2026-01-01").isEmpty())
        assertTrue(history("火星住所").isEmpty())
    }

    @Test fun correctionsInvalidationsAndDeletionImmediatelyRemoveStaleSearchTerms() = runBlocking {
        val previous = remember("work", "在云杉工厂工作")
        db.dao().put(previous.copy(content = "现在在海棠书店工作", meta = previous.meta.copy(version = 2, updatedAt = clock.millis())))
        assertTrue(db.dao().recall(RecallIndex.query("云杉"), "memory", epoch, Long.MIN_VALUE, Long.MAX_VALUE).isEmpty())
        assertEquals("work", db.dao().recall(RecallIndex.query("海棠"), "memory", epoch, Long.MIN_VALUE, Long.MAX_VALUE).single().sourceId)
        db.dao().put(Message(meta("soda-user"), "user", "平时喜欢苏打水", null))
        db.dao().put(Memory(meta("soda"), "平时喜欢苏打水", MemoryKind.FACT))
        db.dao().put(MemoryEvidence("soda", "message", "soda-user", 1, "memory"))
        db.dao().invalidateEvidence("message", "soda-user")
        assertTrue(db.dao().recall(RecallIndex.query("苏打水"), "memory", epoch, Long.MIN_VALUE, Long.MAX_VALUE).isEmpty())
        val source = db.dao().message("soda-user")!!
        db.dao().put(source.copy(meta = source.meta.copy(deletedAt = clock.millis(), version = 2)))
        assertTrue(history("苏打水").isEmpty())
    }

    @Test fun assistantOutputCannotBecomeHistoricalUserEvidenceOrAVerifiedPersonalFact() = runBlocking {
        db.dao().put(Message(meta("assistant"), "assistant", "用户住在火星基地", null))
        db.dao().put(Memory(meta("unsupported"), "用户住在火星基地", MemoryKind.FACT))
        db.dao().put(MemoryEvidence("unsupported", "message", "assistant", 1, "memory"))
        assertTrue(history("火星基地").isEmpty())
        assertTrue(tools.relevantMemories(settings.read(), day, recallQuery = "火星基地").isEmpty())
    }

    @Test fun disabledPermissionsAndForgettingBlockRecallWithoutErasingTheOriginalUserMessage() = runBlocking {
        db.dao().put(Message(meta("diet-user"), "user", "我不吃香菜", null))
        val memory = Memory(meta("diet"), "我不吃香菜", MemoryKind.FACT)
        db.dao().put(memory); db.dao().put(MemoryEvidence("diet", "message", "diet-user", 1, "memory"))
        val disabled = settings.read().copy(allowedModules = emptySet())
        assertTrue(tools.relevantMemories(disabled, day, recallQuery = "香菜").isEmpty())
        assertTrue(runCatching { tools.userHistory(buildJsonObject { put("text", "香菜") }, disabled, turn()) }.isFailure)
        assertFalse(tools.schemasFor(disabled).toString().contains("search_user_history"))
        MemoryService(records, json, clock).forget(memory); RecallIndex.backfill(db)
        assertTrue(tools.relevantMemories(settings.read(), day, recallQuery = "香菜").isEmpty())
        assertTrue(history("香菜").isEmpty()); assertEquals("我不吃香菜", db.dao().message("diet-user")!!.text)
    }

    @Test fun aRolledBackWriteCannotLeaveARecallDocumentBehind() = runBlocking {
        assertTrue(runCatching { db.writeTransaction { remember("rollback", "青柠薄荷"); error("rollback") } }.isFailure)
        assertNull(db.dao().memory("rollback"))
        assertTrue(db.dao().recall(RecallIndex.query("青柠薄荷"), "memory", epoch, Long.MIN_VALUE, Long.MAX_VALUE).isEmpty())
    }

    @Test fun expiredMatchesDoNotCrowdAnOlderValidPreferenceOutOfTheSearchLimit() = runBlocking {
        remember("valid", "点菜不吃香菜")
        repeat(220) { i -> remember("expired-$i", "香菜旧习惯 $i", old + i + 1, "2026-10-01") }
        val found = tools.relevantMemories(settings.read(), day, recallQuery = "香菜")
        assertEquals(listOf("valid"), found.map { it.meta.id })
    }

    @Test fun longOriginalMessagesReturnTheMatchingPassageWithExplicitTruncation() = runBlocking {
        db.dao().put(Message(meta("long"), "user", "普通日常内容。".repeat(300) + "我在青石镇修自行车", null))
        val found = history("青石镇自行车").single().jsonObject
        assertTrue(found["text"]!!.jsonPrimitive.content.contains("我在青石镇修自行车"))
        assertTrue(found["truncated"]!!.jsonPrimitive.boolean); assertTrue(found["excerpt_start"]!!.jsonPrimitive.int > 0)
    }
}
