package cn.afei.jiji.data.settings

import kotlinx.serialization.Serializable
import kotlin.math.pow

/** A model-selected conversational tone, not a diagnosis or a business record. */
@Serializable
data class ConversationTone(val mood: String, val intensity: Int, val sourceId: String, val sourceVersion: Long,
    val epoch: String, val generation: Long, val at: Long) {
    fun strength(now: Long): Int = (intensity * 0.5.pow((now - at).coerceAtLeast(0) / 10_800_000.0)).toInt()
    companion object { val moods = setOf("calm", "warm", "cheerful", "quiet", "focused") }
}
