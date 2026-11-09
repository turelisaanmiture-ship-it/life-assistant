package cn.afei.jiji.platform

import com.k2fsa.sherpa.onnx.OnlineRecognizer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Runs the actual vendor JNI engine and packaged model, not a mocked transcription. */
class OfflineSpeechNativeTest {
    @Test fun thePinnedChineseModelRecognizesRealPcmThroughTheProductionConfiguration() {
        val root = File(checkNotNull(System.getProperty("afei.speech.root")))
        val model = OnlineRecognizer(null, OfflineSpeech.config(File(root, "assets/asr-zh").absolutePath + "/"))
        try {
            val bytes = File(root, "0.wav").readBytes()
            val wav = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(bytes, 0, 4)); assertEquals("WAVE", String(bytes, 8, 4))
            var offset = 12; var data = 0; var size = 0; var rate = 0
            while (offset + 8 <= bytes.size) {
                val name = String(bytes, offset, 4); val length = wav.getInt(offset + 4)
                if (name == "fmt ") { assertEquals(1, wav.getShort(offset + 8).toInt()); assertEquals(1, wav.getShort(offset + 10).toInt()); rate = wav.getInt(offset + 12); assertEquals(16, wav.getShort(offset + 22).toInt()) }
                if (name == "data") { data = offset + 8; size = length; break }
                offset += 8 + length + length % 2
            }
            assertEquals(16000, rate); assertTrue(size > 16000)
            val stream = model.createStream()
            try {
                var index = 0
                while (index < size / 2) {
                    val count = minOf(1600, size / 2 - index)
                    stream.acceptWaveform(FloatArray(count) { wav.getShort(data + (index + it) * 2) / 32768f }, rate)
                    while (model.isReady(stream)) model.decode(stream)
                    index += count
                }
                stream.acceptWaveform(FloatArray(12800), rate); stream.inputFinished()
                while (model.isReady(stream)) model.decode(stream)
                val result = OfflineSpeech.clean(model.getResult(stream).text)
                println("Native Chinese ASR: $result")
                assertTrue(result.contains("介绍")); assertTrue(result.contains("研究感兴趣"))
            } finally { stream.release() }
        } finally { model.release() }
    }
}
