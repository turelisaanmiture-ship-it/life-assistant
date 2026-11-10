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
class ContextContinuityTest {
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var store: ConversationStore
    private lateinit var reader: ConversationContext
    private val gate = WriteGate()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-10T15:46:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "continuity"
    @Before fun setup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate)
        settings.update { AppSettings(fullAccess = true, memoryEnabled = false) }
        records = RecordService(db, settings, gate, json, clock); store = ConversationStore(db, gate, clock, json)
        reader = ConversationContext(records, json, clock)
    }
    @After fun close() { db.close() }
    private suspend fun message(id: String, text: String, at: Long = clock.millis() - 1000) =
        Message(newMeta(epoch, id = id, now = at).copy(version = 1, createdZone = clock.zone.id), "user", text, null).also { db.dao().put(it) }
    private suspend fun current() = store.create("继续核对之前那套安排")
    private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(pairs.toMap())

    @Test fun ordinaryDeleteAndUndoPreserveRawChatNotesAndUnrelatedGuidance() = runBlocking {
        val old = message("original", "减脂安排包含力量、有氧、饮食三项")
        val session = GuidanceSession("other-topic", epoch, db.dao().state().generation, "learning", old.meta.id, old.meta.createdAt, old.meta.createdAt, summary = "另一个话题的学习草案")
        db.dao().put(session)
        val note = ConversationNote("brief", epoch, "健身", "这套安排有三项", json.encodeToString(listOf(ConversationSource(old.meta.id, 1))), old.meta.createdAt, old.meta.createdAt)
        db.dao().putConversationNote(note)
        val plan = Plan(newMeta(epoch, id = "food", now = clock.millis()), "明早炸鸡", PlanKind.DAY, "2026-11-11", endDate = "2026-11-11")
        records.execute(MutationBatch("seed", epoch, listOf(Mutation.Put(plan, 0))))
        records.execute(MutationBatch("remove", epoch, listOf(Mutation.Delete("plan", "food", 1))))
        assertEquals(0L, db.dao().state().contextCutoffAt); assertEquals("none", db.dao().state().contextBoundaryReason)
        assertEquals(session.summary, db.dao().guidance(session.id)!!.summary)
        assertEquals(db.dao().state().generation, db.dao().guidance(session.id)!!.generation)
        assertEquals(session.id, db.dao().latestGuidance(epoch, db.dao().state().generation, 0)!!.id)
        var turn = current()
        assertTrue(reader.search(obj("text" to JsonPrimitive("减脂")), settings.read(), turn).contains("original"))
        assertEquals(1, reader.notes(settings.read(), turn).size)
        records.undo("remove", null, "undo-remove", epoch)
        turn = current()
        assertTrue(reader.read(obj("message_id" to JsonPrimitive("original")), settings.read(), turn).contains(old.text))
        assertEquals(0L, db.dao().state().contextCutoffAt); assertNull(db.dao().plan("food")!!.meta.deletedAt)
    }

    @Test fun memoryOffStillSearchesOldRawTextAndReadsEveryPageAndNeighbors() = runBlocking {
        val full = "银杏树下的约定" + "上下文原文".repeat(2000) + "最后的排除条件：只停健身，保留读书"
        val old = message("long-original", full, clock.millis() - 5L * 366 * 86_400_000)
        message("neighbor", "保留读书是刚刚明确过的", old.meta.createdAt + 1)
        repeat(150) { message("later-$it", "日常闲聊第${it}条", old.meta.createdAt + it + 2) }
        val turn = current(); assertFalse(settings.read().memoryEnabled)
        assertFalse(db.dao().recentMessages(120).any { it.meta.id == old.meta.id })
        val search = json.parseToJsonElement(reader.search(obj("text" to JsonPrimitive("银杏树")), settings.read(), turn)).jsonObject
        assertEquals("found", search["status"]!!.jsonPrimitive.content)
        val first = json.parseToJsonElement(reader.read(obj("message_id" to JsonPrimitive(old.meta.id), "length" to JsonPrimitive(4000)), settings.read(), turn)).jsonObject
        assertTrue(first["neighbors"].toString().contains("neighbor"))
        var offset = 0; val rebuilt = StringBuilder()
        do {
            val page = json.parseToJsonElement(reader.read(obj("message_id" to JsonPrimitive(old.meta.id), "offset" to JsonPrimitive(offset), "length" to JsonPrimitive(4000), "neighbors" to JsonPrimitive(0)), settings.read(), turn)).jsonObject["message"]!!.jsonObject
            rebuilt.append(page["text"]!!.jsonPrimitive.content)
            val next = page["next_offset"]?.jsonPrimitive?.intOrNull
            offset = next ?: -1
        } while (offset >= 0)
        assertEquals(full, rebuilt.toString()); assertTrue(reader.search(obj("text" to JsonPrimitive("月球陨石密码")), settings.read(), turn).contains("not_found_in_search"))
        assertTrue(db.dao().allHistory().isEmpty())
    }

    @Test fun editedOrArchivedSourceInvalidatesDerivedContextWithoutDeletingRawData() = runBlocking {
        val old = message("source", "以前想每天训练")
        val turn = current()
        val note = ConversationNote("derived", epoch, "训练", "用户说每天训练", json.encodeToString(listOf(ConversationSource(old.meta.id, 1))), old.meta.createdAt, old.meta.createdAt)
        assertTrue(store.saveContextNote(turn, note)); assertEquals(1, reader.notes(settings.read(), turn).size)
        db.dao().put(old.copy(text = "改成每周三次", meta = old.meta.copy(version = 2)))
        assertTrue(reader.notes(settings.read(), turn).isEmpty())
        assertTrue(reader.read(obj("message_id" to JsonPrimitive(old.meta.id)), settings.read(), turn).contains("改成每周三次"))
        store.clearConversation()
        val next = current()
        assertTrue(db.dao().allConversationNotes().isEmpty())
        assertTrue(runCatching { reader.read(obj("message_id" to JsonPrimitive(old.meta.id)), settings.read(), next) }.isFailure)
        assertNotNull(db.dao().message(old.meta.id))
    }

    @Test fun moduleAndMemorySwitchesKeepUserChatButHideRestrictedAssistantEvidence() = runBlocking {
        val previous = store.create("曾经说过，身体数据只供本轮参考")
        val user = db.dao().message(previous.userMessageId)!!
        val ref = ReadSource("measurement", "private", 1)
        store.persist(previous.copy(state = "done", readRefsJson = json.encodeToString(listOf(ref))), "体重是私人记录")
        settings.update { it.copy(memoryEnabled = true) }; settings.update { it.copy(fullAccess = false, memoryEnabled = false, allowedModules = it.allowedModules - "measurement") }
        val turn = current(); val s = settings.read()
        assertEquals(0L, db.dao().state().contextCutoffAt)
        assertTrue(reader.readable(user, turn, s))
        assertFalse(reader.readable(db.dao().message(previous.assistantMessageId)!!, turn, s))
        assertTrue(reader.search(obj("text" to JsonPrimitive("身体数据")), s, turn).contains(user.meta.id))
    }

    @Test fun explicitPrivacyBoundaryBlocksOlderRawChatAndDerivedNotes() = runBlocking {
        val old = message("private-original", "不再提过去的私人信息")
        val turn = current()
        assertTrue(store.saveContextNote(turn, ConversationNote("private-brief", epoch, "私人", "旧话摘要", json.encodeToString(listOf(ConversationSource(old.meta.id, 1))), old.meta.createdAt, old.meta.createdAt)))
        db.dao().put(MemoryExclusion("explicit-forget", sha256(old.text), "[]", clock.millis() - 500))
        assertTrue(reader.notes(settings.read(), turn).isEmpty())
        assertTrue(runCatching { reader.read(obj("message_id" to JsonPrimitive(old.meta.id)), settings.read(), turn) }.isFailure)
        assertFalse(reader.search(obj("text" to JsonPrimitive("私人信息")), settings.read(), turn).contains(old.meta.id))
        assertNotNull(db.dao().message(old.meta.id))
    }

    @Test fun futurePlanPagingReportsActualTotalAndStableGroup() = runBlocking {
        val plans = (1..23).map { Plan(newMeta(epoch, id = "future-$it", now = clock.millis() + it), "减脂·第${it}项", PlanKind.DAY, "2026-12-01", endDate = "2026-12-01", groupId = "fitness", groupLabel = "减脂") }
        records.execute(MutationBatch("first", epoch, plans.take(20).map { Mutation.Put(it, 0) }))
        records.execute(MutationBatch("last", epoch, plans.drop(20).map { Mutation.Put(it, 0) }))
        val tools = AiTools(records, json, clock)
        val seen = mutableSetOf<String>()
        for (offset in listOf(0, 10, 20)) {
            val value = json.parseToJsonElement(tools.query(obj("module" to JsonPrimitive("plan"), "limit" to JsonPrimitive(10), "offset" to JsonPrimitive(offset), "group_id" to JsonPrimitive("fitness")), settings.read(), LocalDate.now(clock))).jsonObject
            assertEquals(23L, value["matched_count"]!!.jsonPrimitive.long)
            assertEquals(offset < 20, value["has_more"]!!.jsonPrimitive.boolean)
            val rows = value["data"]!!.jsonArray
            rows.forEach { seen += it.jsonObject["record"]!!.jsonObject["id"]!!.jsonPrimitive.content }
        }
        assertEquals(23, seen.size); assertEquals(23, db.dao().planTargets(groupId = "fitness").size)
    }

    @Test fun aStaleNetworkSnapshotCannotOverwriteNewTaskReceiptsOrContextMetadata() = runBlocking {
        val turn = current()
        val fresh = StewardTask(revision = 10, formatRepairs = 1, effects = listOf(TaskEffect("g", "plan", "delete", "p", 2, "receipt")))
        store.persist(turn.copy(taskJson = json.encodeToString(fresh)))
        store.persist(turn.copy(state = "querying", taskJson = json.encodeToString(StewardTask(revision = 1))))
        assertEquals(fresh, StewardTask.read(json, db.dao().turn(turn.id)!!))
    }
}
