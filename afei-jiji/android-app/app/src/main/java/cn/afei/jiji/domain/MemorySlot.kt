package cn.afei.jiji.domain

/** Only single-valued facts belong in slots; interests and events can have many entries. */
object MemorySlot {
    val labels = linkedMapOf("name" to "称呼", "occupation" to "目前工作", "home_city" to "常住城市", "reply_style" to "回复偏好")
}
