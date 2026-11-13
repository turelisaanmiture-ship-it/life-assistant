package cn.afei.jiji.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

@Database(
    entities = [BalanceAccount::class, LedgerEntry::class, Plan::class, PlanProgress::class, PlanEvent::class, Note::class,
        NoteDraft::class, Measurement::class, Quota::class, QuotaRevision::class, Profile::class,
        Memory::class, MemoryEvidence::class, MemoryExclusion::class, Message::class, ChatImage::class, AiTurn::class,
        ChangeBatch::class, ChangeEvent::class, ReminderTask::class, AppMeta::class, GuidanceSession::class, RecallDocument::class, RecallSearch::class, ConversationNote::class],
    version = 13,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS balance_accounts (id TEXT NOT NULL, epoch TEXT NOT NULL, version INTEGER NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, deletedAt INTEGER, source TEXT NOT NULL, createdZone TEXT NOT NULL, updatedZone TEXT NOT NULL, calibratedCents INTEGER NOT NULL, baselineNetCents INTEGER NOT NULL, PRIMARY KEY(id))")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE quota ADD COLUMN categoryLimitsJson TEXT NOT NULL DEFAULT '{}'")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE measurements ADD COLUMN timeKnown INTEGER NOT NULL DEFAULT 1")
                for (field in listOf("birthYear", "birthMonth", "birthDayOfMonth", "reportedAge"))
                    connection.execSQL("ALTER TABLE profile ADD COLUMN $field INTEGER DEFAULT NULL")
                connection.execSQL("ALTER TABLE profile ADD COLUMN ageAsOf TEXT DEFAULT NULL")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE app_meta ADD COLUMN contextBoundaryReason TEXT NOT NULL DEFAULT 'none'")
                // All supported explicit forget paths write exclusions; cleared chats remain archived.
                // Ordinary deletes/settings and restoration must not permanently hide valid raw chat.
                connection.execSQL("UPDATE app_meta SET contextCutoffAt=COALESCE((SELECT MAX(at) FROM memory_exclusions),0), contextBoundaryReason=CASE WHEN EXISTS(SELECT 1 FROM memory_exclusions) THEN 'forget' ELSE 'none' END")
                connection.execSQL("ALTER TABLE plans ADD COLUMN groupId TEXT DEFAULT NULL")
                connection.execSQL("ALTER TABLE plans ADD COLUMN groupLabel TEXT DEFAULT NULL")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_plans_groupId ON plans(groupId)")
                connection.execSQL("UPDATE plans SET groupId=(SELECT 'created:' || COALESCE(t.guidanceId,e.batchId) FROM change_log e LEFT JOIN change_batches b ON b.id=e.batchId LEFT JOIN ai_turns t ON t.id=b.turnId WHERE e.targetType='plan' AND e.targetId=plans.id AND e.action='添加' ORDER BY e.at,e.id LIMIT 1), groupLabel=CASE WHEN instr(title,'·')>1 THEN trim(substr(title,1,instr(title,'·')-1)) ELSE NULL END")
                connection.execSQL("CREATE TABLE IF NOT EXISTS conversation_notes (id TEXT NOT NULL, epoch TEXT NOT NULL, topic TEXT NOT NULL, summary TEXT NOT NULL, sourcesJson TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(id))")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_notes_epoch_updatedAt ON conversation_notes(epoch,updatedAt)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE ai_turns ADD COLUMN taskJson TEXT NOT NULL DEFAULT '{}'")
                connection.execSQL("DROP INDEX IF EXISTS index_change_batches_turnId")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_change_batches_turnId ON change_batches(turnId)")
            }
        }
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE messages ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
                connection.execSQL("ALTER TABLE messages ADD COLUMN imageCount INTEGER NOT NULL DEFAULT 0")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_messages_archived_createdAt ON messages(archived,createdAt)")
                connection.execSQL("CREATE TABLE IF NOT EXISTS chat_images (id TEXT NOT NULL, messageId TEXT NOT NULL, mimeType TEXT NOT NULL, base64 TEXT NOT NULL, width INTEGER NOT NULL, height INTEGER NOT NULL, position INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(id), FOREIGN KEY(messageId) REFERENCES messages(id) ON UPDATE NO ACTION ON DELETE CASCADE)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_chat_images_messageId ON chat_images(messageId)")
            }
        }
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("CREATE TABLE IF NOT EXISTS recall_documents (rowid INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, sourceType TEXT NOT NULL, sourceId TEXT NOT NULL, sourceVersion INTEGER NOT NULL, epoch TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, tokens TEXT NOT NULL)")
                connection.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_recall_documents_sourceType_sourceId ON recall_documents(sourceType,sourceId)")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_recall_documents_updatedAt ON recall_documents(updatedAt)")
                connection.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS `recall_search` USING FTS4(`tokens` TEXT NOT NULL, tokenize=unicode61, content=`recall_documents`)")
            }
        }
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE guidance_sessions ADD COLUMN briefJson TEXT NOT NULL DEFAULT '{}'")
            }
        }
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE plans ADD COLUMN stepsJson TEXT NOT NULL DEFAULT '[]'")
                connection.execSQL("ALTER TABLE plans ADD COLUMN weekdaysJson TEXT NOT NULL DEFAULT '[]'")
                connection.execSQL("ALTER TABLE plan_progress ADD COLUMN completedStepsJson TEXT NOT NULL DEFAULT '[]'")
                connection.execSQL("ALTER TABLE plan_progress ADD COLUMN stepsSnapshotJson TEXT")
                connection.execSQL("ALTER TABLE ai_turns ADD COLUMN guidanceId TEXT")
                connection.execSQL("CREATE TABLE IF NOT EXISTS guidance_sessions (id TEXT NOT NULL, epoch TEXT NOT NULL, generation INTEGER NOT NULL, topic TEXT NOT NULL, goalMessageId TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, stage TEXT NOT NULL, clarificationRounds INTEGER NOT NULL, summary TEXT NOT NULL, sourcesJson TEXT NOT NULL, findingsJson TEXT NOT NULL, lastQuestionTurnId TEXT, revision INTEGER NOT NULL, PRIMARY KEY(id))")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_guidance_sessions_updatedAt ON guidance_sessions(updatedAt)")
            }
        }
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE plans ADD COLUMN adjustmentsJson TEXT NOT NULL DEFAULT '[]'")
                connection.execSQL("ALTER TABLE ai_turns ADD COLUMN readRefsJson TEXT NOT NULL DEFAULT '[]'")
                connection.execSQL("ALTER TABLE reminder_outbox ADD COLUMN sourceDay TEXT DEFAULT NULL")
            }
        }
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE ai_turns ADD COLUMN confirmationOf TEXT DEFAULT NULL")
            }
        }
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE memories ADD COLUMN slot TEXT DEFAULT NULL")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_memories_slot ON memories(slot)")
            }
        }
    }
}
