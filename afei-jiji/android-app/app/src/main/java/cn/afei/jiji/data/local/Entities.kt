package cn.afei.jiji.data.local

import androidx.room.Embedded
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class RecordMeta(
    val id: String,
    val epoch: String,
    val version: Long = 0,
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
    val source: String = "用户",
    val createdZone: String = java.time.ZoneId.systemDefault().id,
    val updatedZone: String = createdZone,
)

fun newMeta(epoch: String, source: String = "用户", id: String = UUID.randomUUID().toString(), now: Long = System.currentTimeMillis()) =
    RecordMeta(id, epoch, createdAt = now, source = source)

@Serializable
sealed interface BusinessRecord { val meta: RecordMeta }

@Serializable @SerialName("balance")
@Entity(tableName = "balance_accounts", primaryKeys = ["id"])
data class BalanceAccount(
    @Embedded override val meta: RecordMeta,
    val calibratedCents: Long,
    val baselineNetCents: Long,
) : BusinessRecord

data class BalanceReadout(val epoch: String, val cents: Long?, val version: Long)

@Serializable enum class LedgerType { EXPENSE, INCOME, REFUND, TRANSFER }
@Serializable enum class PlanKind { DAY, DAILY, WEEK, MONTH }
@Serializable enum class MemoryKind { FACT, OBSERVATION, UNCONFIRMED }

@Serializable @SerialName("ledger")
@Entity(tableName = "transactions", primaryKeys = ["id"], indices = [Index("occurredDate", "type", "category"), Index("deletedAt")])
data class LedgerEntry(
    @Embedded override val meta: RecordMeta,
    val type: LedgerType,
    val cents: Long,
    val category: String,
    val note: String,
    val occurredDate: String,
    val occurredTime: String? = null,
    val zoneId: String,
) : BusinessRecord

@Serializable @SerialName("plan")
@Entity(tableName = "plans", primaryKeys = ["id"], indices = [Index("startDate", "endDate"), Index("deletedAt"), Index("groupId")])
data class Plan(
    @Embedded override val meta: RecordMeta,
    val title: String,
    val kind: PlanKind,
    val startDate: String,
    val endDate: String? = null,
    val clock: String? = null,
    val timeHint: String? = null,
    @ColumnInfo(defaultValue = "'[]'") val adjustmentsJson: String = "[]",
    @ColumnInfo(defaultValue = "'[]'") val stepsJson: String = "[]",
    @ColumnInfo(defaultValue = "'[]'") val weekdaysJson: String = "[]",
    @ColumnInfo(defaultValue = "NULL") val groupId: String? = null,
    @ColumnInfo(defaultValue = "NULL") val groupLabel: String? = null,
) : BusinessRecord

@Serializable
@Entity(tableName = "plan_progress", primaryKeys = ["planId", "day"], indices = [Index("day")])
data class PlanProgress(val planId: String, val day: String, val done: Boolean, val completedAt: Long?, val order: Long, val version: Long,
    @ColumnInfo(defaultValue = "'[]'") val completedStepsJson: String = "[]",
    val stepsSnapshotJson: String? = null)

@Serializable
@Entity(tableName = "plan_events", indices = [Index("planId", "day", "at")])
data class PlanEvent(@PrimaryKey val id: String, val planId: String, val day: String, val state: String, val at: Long, val order: Long)

@Serializable @SerialName("note")
@Entity(tableName = "notes", primaryKeys = ["id"], indices = [Index("updatedAt"), Index("deletedAt")])
data class Note(
    @Embedded override val meta: RecordMeta,
    val title: String,
    val body: String,
    val titleAuto: Boolean = true,
    val color: Long = 0xFFF2EDDC,
) : BusinessRecord

@Serializable
@Entity(tableName = "drafts", indices = [Index("recordId", "updatedAt")])
data class NoteDraft(
    @PrimaryKey val id: String,
    val recordId: String?,
    val baseVersion: Long,
    val epoch: String,
    val title: String,
    val body: String,
    val titleAuto: Boolean,
    val color: Long,
    val revision: Long,
    val updatedAt: Long,
    val dismissed: Boolean = false,
)

@Serializable @SerialName("measurement")
@Entity(tableName = "measurements", primaryKeys = ["id"], indices = [Index("measuredAt"), Index("deletedAt")])
data class Measurement(
    @Embedded override val meta: RecordMeta,
    val measuredAt: String,
    val zoneId: String,
    val weightGrams: Long? = null,
    val fatBasisPoints: Int? = null,
    @ColumnInfo(defaultValue = "1") val timeKnown: Boolean = true,
) : BusinessRecord

@Serializable @SerialName("quota")
@Entity(tableName = "quota", primaryKeys = ["id"])
data class Quota(
    @Embedded override val meta: RecordMeta,
    val period: String,
    val limitCents: Long,
    val categoriesJson: String,
    val remind: Boolean,
    @ColumnInfo(defaultValue = "'{}'") val categoryLimitsJson: String = "{}",
) : BusinessRecord

@Serializable
@Entity(tableName = "quota_revisions", indices = [Index("effectiveDate", "order")])
data class QuotaRevision(@PrimaryKey val id: String, val effectiveDate: String, val order: Long, val quotaJson: String, val at: Long)

@Serializable @SerialName("profile")
@Entity(tableName = "profile", primaryKeys = ["id"])
data class Profile(@Embedded override val meta: RecordMeta, val heightMm: Int?, val birthday: String?,
    @ColumnInfo(defaultValue = "NULL") val birthYear: Int? = null,
    @ColumnInfo(defaultValue = "NULL") val birthMonth: Int? = null,
    @ColumnInfo(name = "birthDayOfMonth", defaultValue = "NULL") val birthDay: Int? = null,
    @ColumnInfo(defaultValue = "NULL") val reportedAge: Int? = null,
    @ColumnInfo(defaultValue = "NULL") val ageAsOf: String? = null,
) : BusinessRecord

@Serializable @SerialName("memory")
@Entity(tableName = "memories", primaryKeys = ["id"], indices = [Index("valid", "deletedAt"), Index("slot")])
data class Memory(
    @Embedded override val meta: RecordMeta,
    val content: String,
    val kind: MemoryKind,
    val valid: Boolean = true,
    val windowStart: String? = null,
    val windowEnd: String? = null,
    val reassertedExclusionIdsJson: String = "[]",
    val slot: String? = null,
) : BusinessRecord

@Serializable
@Entity(tableName = "memory_evidence", primaryKeys = ["memoryId", "sourceType", "sourceId"], indices = [Index("sourceType", "sourceId"), Index("module")])
data class MemoryEvidence(val memoryId: String, val sourceType: String, val sourceId: String, val sourceVersion: Long, val module: String)

@Serializable
@Entity(tableName = "memory_exclusions")
data class MemoryExclusion(@PrimaryKey val id: String, val contentHash: String, val evidenceJson: String, val at: Long)

@Serializable @SerialName("message")
@Entity(tableName = "messages", primaryKeys = ["id"], indices = [Index("createdAt"), Index("turnId"), Index(value = ["archived", "createdAt"])])
data class Message(@Embedded override val meta: RecordMeta, val role: String, val text: String, val turnId: String?,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false, @ColumnInfo(defaultValue = "0") val imageCount: Int = 0) : BusinessRecord

@Serializable
@Entity(tableName = "ai_turns", indices = [Index("createdAt")])
data class AiTurn(
    @PrimaryKey val id: String,
    val userMessageId: String,
    val assistantMessageId: String,
    val epoch: String,
    val generation: Long,
    val localDate: String,
    val zoneId: String,
    val createdAt: Long,
    val state: String,
    val frozenActions: String? = null,
    val batchId: String? = null,
    val error: String? = null,
    val confirmationOf: String? = null,
    @ColumnInfo(defaultValue = "'[]'") val readRefsJson: String = "[]",
    val guidanceId: String? = null,
    @ColumnInfo(defaultValue = "'{}'") val taskJson: String = "{}",
)

@Serializable
@Entity(tableName = "change_batches", indices = [Index("turnId"), Index(value = ["confirmationId"], unique = true)])
data class ChangeBatch(@PrimaryKey val id: String, val fingerprint: String, val turnId: String?, val confirmationId: String?, val actor: String, val epoch: String, val at: Long, val eventIdsJson: String)

@Serializable
@Entity(tableName = "change_log", indices = [Index("batchId"), Index("targetType", "targetId"), Index("at")])
data class ChangeEvent(
    @PrimaryKey val id: String,
    val batchId: String,
    val actor: String,
    val module: String,
    val targetType: String,
    val targetId: String,
    val action: String,
    val summary: String,
    val beforeJson: String?,
    val afterJson: String?,
    val beforeVersion: Long?,
    val afterVersion: Long,
    val at: Long,
    val zoneId: String = java.time.ZoneId.systemDefault().id,
    val undone: Boolean = false,
    val undoEventId: String? = null,
    val relatedEventId: String? = null,
)

@Serializable
@Entity(tableName = "reminder_outbox", indices = [Index("objectId", "day"), Index("pending")])
data class ReminderTask(@PrimaryKey val id: String, val objectId: String, val day: String, val epoch: String, val recordVersion: Long, val dueAt: Long, val pending: Boolean = true, val delivered: Boolean = false, val sourceDay: String? = null)

@Entity(tableName = "app_meta")
data class AppMeta(@PrimaryKey val id: Int = 1, val epoch: String, val writeSerial: Long = 0, val generation: Long = 0, val lastRestoreId: String? = null, val contextCutoffAt: Long = 0,
    @ColumnInfo(defaultValue = "'none'") val contextBoundaryReason: String = "none")

data class ChangeMoment(val at: Long)
data class CategoryTotal(val category: String, val total: Long)
data class LedgerTotals(val expense: Long, val income: Long, val refunds: Long, val transfers: Long, val count: Long)
data class TrashItem(val kind: String, val id: String, val title: String, val deletedAt: Long, val version: Long, val epoch: String)
data class SearchHit(val kind: String, val id: String, val title: String, val preview: String, val updatedAt: Long)
data class LedgerBucket(val bucket: String, val expense: Long, val income: Long, val refunds: Long, val transfers: Long, val count: Long)
data class MeasurementBucket(val bucket: String, val count: Long, val total: Long, val minimum: Long, val maximum: Long)

fun BusinessRecord.withMeta(value: RecordMeta): BusinessRecord = when (this) {
    is BalanceAccount -> copy(meta = value)
    is LedgerEntry -> copy(meta = value)
    is Plan -> copy(meta = value)
    is Note -> copy(meta = value)
    is Measurement -> copy(meta = value)
    is Quota -> copy(meta = value)
    is Profile -> copy(meta = value)
    is Memory -> copy(meta = value)
    is Message -> copy(meta = value)
}

val BusinessRecord.kind: String get() = when (this) {
    is BalanceAccount -> "balance"
    is LedgerEntry -> "ledger"; is Plan -> "plan"; is Note -> "note"; is Measurement -> "measurement"
    is Quota -> "quota"; is Profile -> "profile"; is Memory -> "memory"; is Message -> "message"
}

val BusinessRecord.label: String get() = when (this) {
    is BalanceAccount -> "余额校准"
    is LedgerEntry -> note.ifBlank { category }; is Plan -> title; is Note -> title
    is Measurement -> measuredAt + " 测量"; is Quota -> "消费配额"; is Profile -> "个人资料"
    is Memory -> "一条印象"; is Message -> "一条聊天记录"
}


@Serializable
data class ConversationSource(val id: String, val version: Long)

/** Derived navigation data for the active conversation, never execution authority. */
@Serializable
@Entity(tableName = "conversation_notes", indices = [Index("epoch", "updatedAt")])
data class ConversationNote(@PrimaryKey val id: String, val epoch: String, val topic: String, val summary: String,
    val sourcesJson: String, val createdAt: Long, val updatedAt: Long)
