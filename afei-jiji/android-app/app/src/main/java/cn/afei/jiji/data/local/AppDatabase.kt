package cn.afei.jiji.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [LedgerEntry::class, Plan::class, PlanProgress::class, PlanEvent::class, Note::class,
        NoteDraft::class, Measurement::class, Quota::class, QuotaRevision::class, Profile::class,
        Memory::class, MemoryEvidence::class, MemoryExclusion::class, Message::class, AiTurn::class,
        ChangeBatch::class, ChangeEvent::class, ReminderTask::class, AppMeta::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() { abstract fun dao(): AppDao }
