package cn.afei.jiji.domain

import cn.afei.jiji.data.local.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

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
    val goals: List<TaskGoal> = emptyList(),
) {
    val quotaOnly: Boolean get() = mode == "execute" && goals.isNotEmpty() && goals.all { it.module == "quota" && it.op in setOf("add", "update") }
    fun appliesTo(turn: AiTurn) = sourceMessageId == turn.userMessageId && generation == turn.generation
    fun permits(module: String, op: String) = mode == "execute" && (operations.any {
        it.module == module && (it.op == op || (module == "plan" && op == "delete" && it.op == "delete_all"))
    } || goals.any { it.module == module && it.op == "add" && op == "update" && it.targetIds.isNotEmpty() })
}

@Serializable
data class StewardTask(
    val intent: TaskIntent? = null,
    val completedActions: List<TaskPermission> = emptyList(),
    val complete: Boolean = false,
    val revision: Long = 0,
    val formatRepairs: Int = 0,
    val failure: TaskFailure? = null,
    val contextManifest: ContextManifest? = null,
    val effects: List<TaskEffect> = emptyList(),
    val checks: List<GoalCheck> = emptyList(),
    val coverageReviewed: Boolean = false,
    val continuedFrom: String? = null,
    val usage: TaskUsage = TaskUsage(),
) {
    val pending: List<TaskPermission> get() {
        if (intent?.goals?.isNotEmpty() == true) return intent.goals.flatMap { goal ->
            val check = checks.firstOrNull { it.goalId == goal.id }
            if (check?.satisfied == true) emptyList() else {
                val done = effects.filter { it.goalId == goal.id && (it.op == goal.op || goal.op == "delete_all" && it.op == "delete") }.map { it.id }.toSet()
                val count = if (check != null) check.remainingIds.size.coerceAtLeast(1)
                    else if (goal.op == "add") (goal.expectedCount - done.size).coerceAtLeast(0)
                    else if (goal.resolved) goal.targetIds.count { it !in done } else goal.expectedCount
                List(count) { TaskPermission(goal.module, goal.op) }
            }
        }
        val completed = completedActions.toMutableList()
        return intent?.operations.orEmpty().filter { !completed.remove(it) }
    }
    fun applied(actions: List<TaskPermission>) = copy(completedActions = completedActions + actions, complete = false, revision = revision + 1)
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


@Serializable
data class TaskFailure(val code: String, val stage: String, val tool: String? = null, val argumentChars: Int? = null, val offset: Int? = null)

@Serializable
data class TaskUsage(val responses: Int = 0, val estimatedInputTokens: Long = 0, val estimatedGuideTokens: Long = 0,
    val providerInputTokens: Long? = null, val providerOutputTokens: Long? = null, val providerUsageResponses: Int = 0,
    val guideChapters: List<String> = emptyList())

@Serializable
data class ContextManifest(val includedMessageIds: List<String> = emptyList(), val availableMessages: Long = 0,
    val boundaryReason: String = "none", val compacted: Boolean = false, val estimatedInput: Int = 0)


@Serializable
data class TaskGoal(val id: String, val module: String, val op: String, val quote: String,
    val expectedCount: Int = 1, val targetIds: List<String> = emptyList(), val text: String = "",
    val groupId: String? = null, val allMatching: Boolean = false, val excludeIds: List<String> = emptyList(),
    val expected: JsonObject = JsonObject(emptyMap()), val resolved: Boolean = false, val targetVersions: Map<String, Long> = emptyMap(),
    val filter: JsonObject = JsonObject(emptyMap())) {
    @kotlinx.serialization.Transient private val targetSet: Set<String> = targetIds.toHashSet()
    fun contains(id: String) = id in targetSet
    fun permits(module: String, op: String, targetId: String) = this.module == module && contains(targetId) &&
        (this.op == op || this.op == "delete_all" && op == "delete" || this.op == "add" && op == "update")
}

@Serializable
data class TaskEffect(val goalId: String, val module: String, val op: String, val id: String, val version: Long, val batchId: String)

@Serializable
data class GoalCheck(val goalId: String, val satisfied: Boolean, val remainingIds: List<String>, val count: Int, val status: String,
    val mismatchedFields: List<String> = emptyList(), val details: List<String> = emptyList())
