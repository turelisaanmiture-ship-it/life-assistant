package cn.afei.jiji.platform

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.random.Random

/** Actual production decoder, PCM buffer, VAD and vendor JNI. No mocked recognition. */
class OfflineSpeechNativeTest {
    private fun decoder() = OfflineSpeech(File(checkNotNull(System.getProperty("afei.speech.root")), "assets/asr-zh"))

    @Test fun thePinnedChineseModelRecognizesRealPcmThroughTheProductionConfiguration() {
        val root = File(checkNotNull(System.getProperty("afei.speech.root")))
        decoder().use { speech ->
            val text = transcribe(speech, wav(File(root, "0.wav").readBytes()))
            println("Native real Chinese ASR: $text")
            assertTrue(text.contains("介绍")); assertTrue(text.contains("研究感兴趣"))
        }
    }
    @Test fun threeSyntheticVoicesPreserveTheFoodDateAndAmountThroughTheActualAppDecoder() {
        decoder().use { speech ->
            repeat(3) { index ->
                val encoded = checkNotNull(javaClass.getResourceAsStream("/speech/core-food-$index.wav.b64")).bufferedReader().use { it.readText() }
                val samples = wav(Base64.getMimeDecoder().decode(encoded))
                val text = transcribe(speech, samples)
                println("Native synthetic core voice $index: $text")
                assertTrue(text.contains("炸鸡")); assertTrue(text.contains("今天"))
                assertTrue(Regex("(?<![0-9])(?:50|五十)(?![0-9点])").containsMatchIn(text))
                assertTrue(text.contains("块钱"))
            }
        }
    }
    @Test fun silenceRandomNoiseAndDcOffsetNeverInventAChatMessage() {
        val random = Random(1209)
        decoder().use { speech ->
            for (samples in listOf(FloatArray(80000), FloatArray(80000) { (random.nextFloat() - .5f) * .12f }, FloatArray(80000) { .02f })) {
                assertEquals("", transcribe(speech, samples))
            }
        }
    }
    private fun transcribe(speech: SpeechDecoder, samples: FloatArray): String {
        speech.begin()
        for (offset in samples.indices step 317) speech.accept(samples.copyOfRange(offset, minOf(offset + 317, samples.size)))
        return speech.finish()
    }
    private fun wav(bytes: ByteArray): FloatArray {
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4)); assertEquals("WAVE", String(bytes, 8, 4))
        var offset = 12; var data = 0; var size = 0; var rate = 0
        while (offset + 8 <= bytes.size) {
            val name = String(bytes, offset, 4); val length = input.getInt(offset + 4)
            if (name == "fmt ") { assertEquals(1, input.getShort(offset + 8).toInt()); assertEquals(1, input.getShort(offset + 10).toInt()); rate = input.getInt(offset + 12); assertEquals(16, input.getShort(offset + 22).toInt()) }
            if (name == "data") { data = offset + 8; size = length; break }
            offset += 8 + length + length % 2
        }
        assertEquals(16000, rate); assertTrue(size > 0)
        return FloatArray(size / 2) { input.getShort(data + it * 2) / 32768f }
    }
}
