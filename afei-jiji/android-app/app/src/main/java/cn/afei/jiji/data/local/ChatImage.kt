package cn.afei.jiji.data.local

import android.graphics.BitmapFactory
import androidx.room.*
import kotlinx.serialization.Serializable
import java.util.Base64

@Serializable
@Entity(tableName = "chat_images", foreignKeys = [ForeignKey(entity = Message::class, parentColumns = ["id"], childColumns = ["messageId"], onDelete = ForeignKey.CASCADE)], indices = [Index("messageId")])
data class ChatImage(@PrimaryKey val id: String, val messageId: String, val mimeType: String, val base64: String,
    val width: Int, val height: Int, @ColumnInfo(defaultValue = "0") val position: Int = 0) {
    fun dataUrl(): String = "data:$mimeType;base64,$base64"
    fun validate() {
        require(id.isNotBlank() && position in 0..2 && mimeType == "image/jpeg" && width in 1..2048 && height in 1..2048 && base64.length <= 1_398_104) { "图片格式或大小不正确，请重新选择" }
        val bytes = Base64.getDecoder().decode(base64)
        require(bytes.size in 3..1_048_576 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte() && bytes[2] == 0xff.toByte()) { "图片内容不正确，请重新选择" }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth == width && bounds.outHeight == height) { "图片尺寸与内容不一致，请重新选择" }
    }
}
