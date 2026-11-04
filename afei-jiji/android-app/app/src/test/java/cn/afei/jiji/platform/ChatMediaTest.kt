package cn.afei.jiji.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO

@RunWith(RobolectricTestRunner::class) @Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatMediaTest {
    @Test fun largeGalleryImagesAreSampledWithoutChangingTheOriginal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val original = File(context.cacheDir, "gallery-source.jpg")
        try {
            ImageIO.write(BufferedImage(4096, 512, BufferedImage.TYPE_INT_RGB), "jpeg", original)
            val before = MessageDigest.getInstance("SHA-256").digest(original.readBytes())
            val image = ChatMedia.importImage(context, Uri.fromFile(original))
            assertEquals(2048, image.width); assertEquals(256, image.height)
            assertEquals("image/jpeg", image.mimeType); image.validate()
            assertArrayEquals(before, MessageDigest.getInstance("SHA-256").digest(original.readBytes()))
        } finally { original.delete() }
    }
    @Test fun nonImageFilesAreRejectedRatherThanSentAsPretendPictures() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "not-a-picture.jpg")
        try {
            file.writeText("ordinary text")
            assertTrue(runCatching { ChatMedia.importImage(context, Uri.fromFile(file)) }.isFailure)
            assertEquals("ordinary text", file.readText())
        } finally { file.delete() }
    }
    @Test fun speechUsesTheSystemFreeFormChineseRecognizerAndReturnsEditableText() {
        val intent = speechInputIntent()
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, intent.action)
        assertEquals(RecognizerIntent.LANGUAGE_MODEL_FREE_FORM, intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL))
        assertEquals("zh-CN", intent.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertTrue(intent.getStringExtra(RecognizerIntent.EXTRA_PROMPT)!!.contains("检查后再发送"))
    }
    @Test fun copyingAssistantTextRemovesFormattingButPreservesLiteralArithmetic() {
        assertEquals("午饭15元", cn.afei.jiji.ai.AssistantMarkdown.plainText("**午饭**15元"))
        assertEquals("午饭15元", cn.afei.jiji.ai.AssistantMarkdown.plainText("** 午饭 **15元"))
        assertEquals("**原样 **", cn.afei.jiji.ai.AssistantMarkdown.plainText("`**原样 **`"))
        assertEquals("```text\n**保留 **\n```", cn.afei.jiji.ai.AssistantMarkdown.forDisplay("```text\n**保留 **\n```"))
        assertEquals("2 * 3", cn.afei.jiji.ai.AssistantMarkdown.plainText("`2 * 3`"))
        assertFalse(cn.afei.jiji.ai.AssistantMarkdown.plainText("<analysis>内部步骤</analysis>**已记下**").contains("内部步骤"))
    }
    @Test fun cameraSharingIsLimitedToThePrivateCaptureDirectory() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val authority = "${context.packageName}.chatfiles"
        val directory = File(context.cacheDir, "chat-camera").apply { mkdirs() }
        val capture = File(directory, "provider-test.jpg")
        try {
            capture.writeBytes(byteArrayOf(1, 2, 3))
            val uri = androidx.core.content.FileProvider.getUriForFile(context, authority, capture)
            assertEquals("content", uri.scheme); assertEquals(authority, uri.authority)
            context.contentResolver.openInputStream(uri).use { assertArrayEquals(byteArrayOf(1, 2, 3), it!!.readBytes()) }
            assertTrue(runCatching { androidx.core.content.FileProvider.getUriForFile(context, authority, File(context.filesDir, "private-settings.json")) }.isFailure)
            assertFalse(context.packageManager.resolveContentProvider(authority, 0)!!.exported)
        } finally { capture.delete() }
    }
}
