package cn.afei.jiji.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

@Database(
    entities = [LedgerEntry::class, Plan::class, PlanProgress::class, PlanEvent::class, Note::class,
        NoteDraft::class, Measurement::class, Quota::class, QuotaRevision::class, Profile::class,
        Memory::class, MemoryEvidence::class, MemoryExclusion::class, Message::class, AiTurn::class,
        ChangeBatch::class, ChangeEvent::class, ReminderTask::class, AppMeta::class],
    version = 4,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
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
