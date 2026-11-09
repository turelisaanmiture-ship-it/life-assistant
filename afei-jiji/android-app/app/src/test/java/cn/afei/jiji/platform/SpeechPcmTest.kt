package cn.afei.jiji.platform

import org.junit.Assert.*
import org.junit.Test

class SpeechPcmTest {
    @Test fun unevenReadsKeepTheirOrderAndDoNotRetainTheMutableCaptureBuffer() {
        val audio = SpeechPcm(1000)
        val first = FloatArray(317) { it.toFloat() }
        audio.append(first); first.fill(-1f)
        audio.append(FloatArray(683) { (it + 317).toFloat() })
        assertArrayEquals(FloatArray(1000) { it.toFloat() }, audio.snapshot(), 0f)
        assertThrows(IllegalArgumentException::class.java) { audio.append(floatArrayOf(1f)) }
        audio.clear(); assertEquals(0, audio.size); assertTrue(audio.snapshot().isEmpty())
        audio.append(floatArrayOf(7f, 8f)); assertArrayEquals(floatArrayOf(7f, 8f), audio.snapshot(), 0f)
    }
    @Test fun modelControlTagsNeverReachChatAndChineseCleanupDoesNotRewriteAmounts() {
        assertEquals("今天炸鸡50元。", OfflineSpeech.clean("<|zh|><|NEUTRAL|><|Speech|><|withitn|>今 天 炸 鸡 50 元。"))
        assertEquals("USB cable", OfflineSpeech.clean("USB cable"))
        assertEquals("十五元不是五十元", OfflineSpeech.clean("十五元不是五十元"))
        assertEquals("", OfflineSpeech.clean("<|nospeech|>"))
    }
}
