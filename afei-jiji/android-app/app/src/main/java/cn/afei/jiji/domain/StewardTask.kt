package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class TaskPermission(val module: String, val op: String)

/** A short interpretation of a real user request, never a stored reasoning trace. */
@Serializable
data class TaskIntent(
    val mode: String,
    val goal: String,
    val sourceMessageId: String,
    val sourceVersion: Long,
    val generation: Long,
    val quote: String,
    val operations: List<TaskPermission> = emptyList(),
    val allowDefaults: Boolean = false,
    val testOnly: Boolean = false,
    val topic: String = "general",
    val useDraft: Boolean = false,
    val question: String? = null,
) {
    fun appliesTo(turn: AiTurn) = sourceMessageId == turn.userMessageId && generation == turn.generation
    fun permits(module: String, op: String) = mode == "execute" && operations.any {
        it.module == module && (it.op == op || (module == "plan" && op == "delete" && it.op == "delete_all"))
    }
}

@Serializable
data class StewardTask(
    val intent: TaskIntent? = null,
    val completedActions: List<TaskPermission> = emptyList(),
    val complete: Boolean = false,
) {
    val pending: List<TaskPermission> get() {
        val completed = completedActions.toMutableList()
        return intent?.operations.orEmpty().filter { !completed.remove(it) }
    }
    fun applied(actions: List<TaskPermission>) = copy(completedActions = completedActions + actions, complete = false)
    companion object {
        fun read(json: Json, turn: AiTurn): StewardTask = runCatching { json.decodeFromString<StewardTask>(turn.taskJson) }.getOrDefault(StewardTask())
        fun intent(json: Json, turn: AiTurn): TaskIntent? = read(json, turn).intent?.takeIf { it.appliesTo(turn) }
    }
}

fun Mutation.taskPermission(): TaskPermission = when (this) {
    is Mutation.Put -> TaskPermission(record.kind, if (expectedVersion == 0L) "add" else "update")
    is Mutation.Delete -> TaskPermission(kind, "delete")
    is Mutation.Restore -> TaskPermission(kind, "restore")
    is Mutation.Progress -> TaskPermission("plan", "progress")
    is Mutation.StepProgress -> TaskPermission("plan", "step_progress")
    is Mutation.Goal -> TaskPermission("plan", "goal")
    is Mutation.Schedule -> TaskPermission("plan", "schedule")
    is Mutation.Forget -> TaskPermission("memory", "forget")
    is Mutation.Remember -> TaskPermission("memory", "add")
    is Mutation.Revert -> TaskPermission("receipt", "undo")
}
