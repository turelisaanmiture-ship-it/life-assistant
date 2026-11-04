package cn.afei.jiji.platform

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.speech.RecognizerIntent
import cn.afei.jiji.data.local.ChatImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID

/** Android's recognizer owns microphone capture; the returned words remain editable. */
fun speechInputIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    putExtra(RecognizerIntent.EXTRA_PROMPT, "说完后放入输入框，检查后再发送")
}

object ChatMedia {
    /** Decode a bounded, sampled copy. Re-encoding also drops original EXIF metadata. */
    suspend fun importImage(context: Context, uri: Uri): ChatImage = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream(); val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer); if (count < 0) break
                require(out.size() + count <= 25 * 1024 * 1024) { "这张图片超过25MB，请先缩小后选择" }
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        } ?: error("无法读取所选图片，请重新选择")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "这个文件不是可读取的图片" }
        var sample = 1
        while (bounds.outWidth.toDouble() / sample > 2048 || bounds.outHeight.toDouble() / sample > 2048) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: error("这张图片暂时无法读取")
        var bitmap = decoded
        try {
            val orientation = runCatching { ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val transform = Matrix().apply {
                when (orientation) {
                    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
                    ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                    ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
                    ExifInterface.ORIENTATION_TRANSPOSE -> { postRotate(90f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                    ExifInterface.ORIENTATION_TRANSVERSE -> { postRotate(270f); postScale(-1f, 1f) }
                    ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
                }
            }
            if (!transform.isIdentity) bitmap = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, transform, true)
            var quality = 85
            val out = ByteArrayOutputStream()
            do {
                out.reset(); check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) { "图片压缩失败，请重新选择" }
                quality -= 10
            } while (out.size() > 1_048_576 && quality >= 45)
            require(out.size() <= 1_048_576) { "这张图片内容较多，请先裁剪后发送" }
            ChatImage(UUID.randomUUID().toString(), "", "image/jpeg", Base64.getEncoder().encodeToString(out.toByteArray()), bitmap.width, bitmap.height).also { it.validate() }
        } finally {
            if (bitmap !== decoded) bitmap.recycle()
            decoded.recycle()
        }
    }
}
