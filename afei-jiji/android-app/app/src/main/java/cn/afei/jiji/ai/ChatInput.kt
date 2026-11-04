package cn.afei.jiji.ai

import cn.afei.jiji.data.local.ChatImage
import kotlinx.serialization.json.*

/** Keep image transport separate from searchable user text and token estimates. */
object ChatInput {
    const val IMAGE_ESTIMATE = 1700
    fun caption(text: String, images: List<ChatImage>): String {
        require(text.length <= 5000 && images.size <= 3 && (text.isNotBlank() || images.isNotEmpty())) { "请先输入文字或选择图片，文字最多5000字，一次最多3张图" }
        images.forEach { it.validate() }
        return text.trim().ifEmpty { "请看看这些图片，识别其中的内容。" }
    }
    fun message(text: String, images: List<ChatImage>): JsonObject = if (images.isEmpty()) apiMessage("user", text) else buildJsonObject {
        put("role", "user")
        put("content", buildJsonArray {
            add(buildJsonObject { put("type", "text"); put("text", text) })
            images.forEach { image -> add(buildJsonObject { put("type", "image_url"); put("image_url", buildJsonObject { put("url", image.dataUrl()); put("detail", "auto") }) }) }
        })
    }
    fun text(message: JsonObject): String = when (val content = message["content"]) {
        is JsonPrimitive -> content.contentOrNull.orEmpty()
        is JsonArray -> content.mapNotNull { part -> (part as? JsonObject)?.takeIf { it["type"]?.jsonPrimitive?.contentOrNull == "text" }?.get("text")?.jsonPrimitive?.contentOrNull }.joinToString("\n")
        else -> ""
    }
    fun imageCount(message: JsonObject): Int = (message["content"] as? JsonArray)?.count { (it as? JsonObject)?.get("type")?.jsonPrimitive?.contentOrNull == "image_url" } ?: 0
    fun refersToImage(text: String): Boolean = Regex("图片|照片|截图|收据|小票|这张|那张|上图|刚才.*图").containsMatchIn(text)
    fun appendSpeech(draft: String, recognized: String?): String {
        val value = recognized?.trim().orEmpty()
        if (value.isEmpty()) return draft
        val merged = if (draft.isBlank()) value else "$draft\n$value"
        require(merged.length <= 5000) { "语音文字加上草稿超过5000字，请分段输入" }
        return merged
    }
}
