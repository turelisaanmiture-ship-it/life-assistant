package cn.afei.jiji.ai

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import cn.afei.jiji.data.local.*
import cn.afei.jiji.data.settings.*
import cn.afei.jiji.domain.*
import cn.afei.jiji.platform.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.*
import java.util.Base64
import javax.imageio.ImageIO

fun testChatImage(id: String = "image"): ChatImage {
    val out = ByteArrayOutputStream()
    ImageIO.write(BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "jpeg", out)
    return ChatImage(id, "", "image/jpeg", Base64.getEncoder().encodeToString(out.toByteArray()), 2, 2)
}

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatMediaFlowTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsStore
    private lateinit var records: RecordService
    private lateinit var conversations: ConversationStore
    private val gate = WriteGate()
    private val privacy = MemoryPrivacy()
    private val json = Json { encodeDefaults = true; classDiscriminator = "recordType" }
    private val clock = Clock.fixed(Instant.parse("2026-11-04T04:00:00Z"), ZoneId.of("Asia/Shanghai"))
    private val epoch = "media"
    @Before fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        File(context.noBackupFilesDir, "restore").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
        db.dao().initialize(AppMeta(epoch = epoch)); gate.ready()
        settings = SettingsStore(context, json, db, gate); settings.update { AppSettings(contextMode = "balanced", memoryEnabled = true) }
        records = RecordService(db, settings, gate, json, clock, privacy)
        conversations = ConversationStore(db, gate, clock)
    }
    @After fun close() { db.close() }

    @Test fun aVoiceMessageQueuedBehindTheWriteBarrierCannotReviveAfterClearOrRestore() = runBlocking {
        for (restore in listOf(false, true)) {
            val before = db.dao().state()
            val captured = ConversationBoundary(before.epoch, before.generation)
            val entered = CompletableDeferred<Unit>()
            gate.mutex.lock()
            val pending = async(Dispatchers.IO) {
                entered.complete(Unit)
                runCatching { conversations.create("晚到的语音", expectedBoundary = captured) }
            }
            try {
                entered.await()
                db.writeTransaction { db.dao().put(before.copy(epoch = if (restore) "restored-epoch" else before.epoch, generation = if (restore) before.generation else before.generation + 1)) }
            } finally { gate.mutex.unlock() }
            val failure = pending.await().exceptionOrNull()
            assertTrue(failure is IllegalStateException && failure.message.orEmpty().contains("对话已更新"))
            assertTrue(db.dao().allMessages().isEmpty()); assertTrue(db.dao().allTurns().isEmpty())
        }
    }
    @Test fun clearingConversationPreservesFactsTheirEvidenceImagesAndBusinessRecords() = runBlocking {
        val old = conversations.create("我不吃香菜", images = listOf(testChatImage()))
        val user = db.dao().message(old.userMessageId)!!
        val memory = Memory(newMeta(epoch, id = "diet", now = clock.millis()).copy(version = 1), "我不吃香菜", MemoryKind.FACT)
        db.dao().put(memory); db.dao().put(MemoryEvidence("diet", "message", user.meta.id, user.meta.version, "memory"))
        val entry = LedgerEntry(newMeta(epoch, id = "lunch", now = clock.millis()), LedgerType.EXPENSE, 1234, "餐饮", "午饭", "2026-11-04", zoneId = clock.zone.id)
        records.execute(MutationBatch("lunch", epoch, listOf(Mutation.Put(entry, 0))))
        val generation = db.dao().state().generation
        conversations.clearConversation(); RecallIndex.backfill(db)
        assertTrue(db.dao().recentMessages().isEmpty()); assertEquals(0, db.dao().pendingCount().first())
        assertTrue(db.dao().message(user.meta.id)!!.archived)
        assertEquals(user.meta, db.dao().message(user.meta.id)!!.meta); assertEquals(user.text, db.dao().message(user.meta.id)!!.text)
        assertEquals(generation + 1, db.dao().state().generation)
        assertEquals(memory, db.dao().memory("diet")); assertEquals(1234L, db.dao().ledger("lunch")!!.cents)
        assertEquals(1, db.dao().messageImages(user.meta.id).size)
        val tools = AiTools(records, json, clock)
        assertEquals("diet", tools.relevantMemories(settings.read(), LocalDate.now(clock), recallQuery = "香菜").single().meta.id)
        val fresh = conversations.create("清理后还能记住忌口吗？")
        val found = json.parseToJsonElement(tools.userHistory(buildJsonObject { put("text", "香菜") }, settings.read(), fresh)).jsonObject["records"]!!.jsonArray
        assertTrue(found.isEmpty()); assertEquals(2, db.dao().recentMessages().size)
        assertTrue(db.dao().allHistory().isNotEmpty())
    }

    @Test fun imagesAndArchiveStatusSurviveBackupRestoreWithoutGhostAttachments() = runBlocking {
        val turn = conversations.create("请看看这张图", images = listOf(testChatImage("original")))
        conversations.clearConversation()
        val backup = BackupService(context, db, settings, gate, json, clock, privacy, RestoreCheckpoints { })
        val file = File(context.cacheDir, "media-backup.zip")
        try {
            backup.export(Uri.fromFile(file)); val preview = backup.preview(Uri.fromFile(file))
            conversations.create("后来选的图", images = listOf(testChatImage("ghost")))
            backup.restore(preview.id, true)
            assertEquals(listOf("original"), db.dao().allImages().map { it.id })
            val source = db.dao().message(turn.userMessageId)!!
            assertTrue(source.archived); assertEquals(1, source.imageCount)
            assertTrue(db.dao().recentMessages().isEmpty())
            assertEquals(testChatImage().base64, db.dao().allImages().single().base64)
        } finally { file.delete() }
    }

    @Test fun staleGenerationsCannotResurrectClearedReplies() = runBlocking {
        val turn = conversations.create("帮我设计健身计划")
        conversations.clearConversation()
        val clearedGeneration = db.dao().state().generation
        conversations.stop(turn.id, "迟到的停止回调")
        assertEquals(clearedGeneration, db.dao().state().generation)
        assertFalse(conversations.persist(turn.copy(state = "done"), "迟到的回复"))
        assertEquals("", db.dao().message(turn.assistantMessageId)!!.text)
        assertTrue(db.dao().recentMessages().isEmpty())
        val fresh = conversations.create("开始新对话")
        assertTrue(conversations.persist(fresh.copy(state = "done"), "新回复"))
    }

    @Test fun imageMessagesKeepOriginalTextAndDataWhenContextIsCompacted() {
        val image = testChatImage()
        val input = ChatInput.message("这张收据帮我记账", listOf(image))
        assertEquals("这张收据帮我记账", ChatInput.text(input)); assertEquals(1, ChatInput.imageCount(input))
        assertEquals(image.dataUrl(), input["content"]!!.jsonArray[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        val old = apiMessage("system", ContextBudget.HISTORY + "旧背景".repeat(200))
        assertEquals(listOf(input), ContextBudget.afterOverflow(listOf(old, input)))
        assertTrue(ContextBudget.estimate(listOf(input), null) < 3000)
        assertTrue(ContextBudget.requestLimit("economy", listOf(input)) > ContextBudget.limits("economy").request)
        assertFalse(ChatInput.caption("", listOf(image)).contains("记账"))
    }

    @Test fun speechRecognitionAppendsAnEditableDraftWithoutInventingAResult() {
        assertEquals("午饭", ChatInput.appendSpeech("午饭", null))
        assertEquals("午饭\n花了十五元", ChatInput.appendSpeech("午饭", "花了十五元"))
        assertEquals("十五元", ChatInput.appendSpeech("", " 十五元 "))
        assertTrue(runCatching { ChatInput.appendSpeech("a".repeat(5000), "后面的金额") }.isFailure)
    }

    @Test fun anOldPreparedWriteCannotCommitAfterConversationClear() = runBlocking {
        val turn = conversations.create("午饭十五元")
        val entry = LedgerEntry(newMeta(epoch, "AI", "late", clock.millis()), LedgerType.EXPENSE, 1500, "餐饮", "午饭", "2026-11-04", zoneId = clock.zone.id)
        conversations.clearConversation()
        val command = MutationBatch("late", epoch, listOf(Mutation.Put(entry, 0)), "AI", turn.id, generation = turn.generation)
        assertTrue(runCatching { records.execute(command) }.isFailure)
        assertTrue(db.dao().allLedger().isEmpty()); assertTrue(db.dao().allHistory().isEmpty())
    }
}
