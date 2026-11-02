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
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE memories ADD COLUMN slot TEXT DEFAULT NULL")
                connection.execSQL("CREATE INDEX IF NOT EXISTS index_memories_slot ON memories(slot)")
            }
        }
    }
}
