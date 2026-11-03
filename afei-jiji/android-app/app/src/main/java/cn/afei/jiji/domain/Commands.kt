package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable data class StepCheck(val id: String, val done: Boolean)

@Serializable
sealed interface Mutation {
    val expectedVersion: Long
    @Serializable @SerialName("put") data class Put(val record: BusinessRecord, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("delete") data class Delete(val kind: String, val id: String, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("restore") data class Restore(val kind: String, val id: String, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("progress") data class Progress(val id: String, val day: String, val done: Boolean, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("step_progress") data class StepProgress(val id: String, val day: String, val checks: List<StepCheck>, override val expectedVersion: Long) : Mutation {
        constructor(id: String, day: String, stepId: String, done: Boolean, expectedVersion: Long) : this(id, day, listOf(StepCheck(stepId, done)), expectedVersion)
    }
    @Serializable @SerialName("goal") data class Goal(val id: String, val state: String, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("schedule") data class Schedule(val id: String, val op: String, val day: String, val until: String? = null, val targetDay: String? = null, val clock: String? = null, val timeHint: String? = null, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("remember") data class Remember(val record: Memory, val evidence: List<MemoryEvidence>, override val expectedVersion: Long, val basedOnSerial: Long? = null) : Mutation
    @Serializable @SerialName("forget") data class Forget(val id: String, override val expectedVersion: Long) : Mutation
    @Serializable @SerialName("revert") data class Revert(val batchId: String, val eventId: String? = null, override val expectedVersion: Long = 0) : Mutation
}

val Mutation.target: Pair<String, String> get() = when (this) {
    is Mutation.Put -> record.kind to record.meta.id
    is Mutation.Delete -> kind to id
    is Mutation.Restore -> kind to id
    is Mutation.Progress -> "plan" to id
    is Mutation.StepProgress -> "plan" to id
    is Mutation.Goal -> "plan" to id
    is Mutation.Schedule -> "plan" to id
    is Mutation.Remember -> "memory" to record.meta.id
    is Mutation.Forget -> "memory" to id
    is Mutation.Revert -> "receipt" to batchId
}

@Serializable data class DraftCompletion(val id: String, val revision: Long, val epoch: String)

@Serializable data class MutationBatch(
    val id: String,
    val epoch: String,
    val mutations: List<Mutation>,
    val actor: String = "用户",
    val turnId: String? = null,
    val confirmationId: String? = null,
    val generation: Long? = null,
    val expectedSerial: Long? = null,
    val completedDrafts: List<DraftCompletion> = emptyList(),
)

@Serializable
data class RecordSnapshot(
    val record: BusinessRecord,
    val progressDay: String? = null,
    val progress: PlanProgress? = null,
    val goalChanged: Boolean = false,
    val goalState: String? = null,
)

data class Receipt(val batch: ChangeBatch, val events: List<ChangeEvent>)
class RecordConflict(val records: List<String>) : IllegalStateException("这些记录后来发生过变化，请先查看当前内容：" + records.joinToString("、"))
