package cn.afei.jiji.platform

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceInputControllerTest {
    private class Decoder : SpeechDecoder {
        var begins = 0; var closes = 0; var finished = 0
        var afterFinish: () -> Unit = {}
        override fun begin() { begins++ }
        override fun accept(samples: FloatArray) = "午饭花了二十五元"
        override fun finish(): String { finished++; afterFinish(); return "午饭花了二十五元" }
        override fun close() { closes++ }
    }
    private class Capture(val frame: (Int) -> Unit, val silence: Boolean = false) : SpeechCapture {
        var frames = 0; var stops = 0; var closes = 0
        override fun start() { }
        override fun read(buffer: ShortArray): Int { buffer.fill(if (silence) 0 else 1000); frame(++frames); return buffer.size }
        override fun stop() { stops++ }
        override fun close() { closes++ }
    }
    @Test fun releaseFinishesLocallyAndProducesOneTextTurnWithoutASecondRecorder() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); val model = Decoder(); val results = mutableListOf<Pair<String, Boolean>>()
        lateinit var controller: VoiceInputController
        val capture = Capture({ if (it == 7) controller.release() })
        controller = VoiceInputController({ model }, { capture }, { text, send -> results += text to send }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); assertTrue(controller.start()); assertFalse(controller.start())
        advanceUntilIdle()
        assertEquals(listOf("午饭花了二十五元" to true), results); assertEquals(1, model.finished); assertEquals(1, capture.closes)
        assertEquals(VoicePhase.READY, controller.flow.value.phase); controller.close(); assertEquals(1, model.closes)
    }
    @Test fun swipeCancelAndReleaseBeforeWorkerStartsNeverSendOrOpenAMicrophone() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); val results = mutableListOf<String>(); var captures = 0
        lateinit var controller: VoiceInputController
        controller = VoiceInputController({ Decoder() }, { captures++; Capture({ controller.release(true) }) }, { text, _ -> results += text }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start(); controller.release(true); advanceUntilIdle()
        assertEquals(0, captures); assertTrue(results.isEmpty())
        controller.start(); advanceUntilIdle(); assertEquals(1, captures); assertTrue(results.isEmpty()); controller.close()
    }
    @Test fun cancelledOrClosedDuringFinalDecodeRejectsTheLateTranscript() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        for (close in listOf(false, true)) {
            val model = Decoder(); var sent = false; lateinit var controller: VoiceInputController
            controller = VoiceInputController({ model }, { Capture({ if (it == 7) controller.release() }) }, { _, _ -> sent = true }, dispatcher, dispatcher)
            model.afterFinish = { if (close) controller.close() else controller.release(true) }
            controller.prepare(); advanceUntilIdle(); controller.start(); advanceUntilIdle(); assertFalse(sent); controller.close()
            assertEquals(1, model.closes)
        }
    }
    @Test fun permissionRevokedIsRetryableAndSilentAudioDoesNotInventWords() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); var denied = true; var sent = false; lateinit var controller: VoiceInputController
        controller = VoiceInputController({ Decoder() }, { if (denied) throw SecurityException(); Capture({ if (it == 7) controller.release() }, silence = true) }, { _, _ -> sent = true }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start(); advanceUntilIdle()
        assertTrue(controller.flow.value.error!!.contains("权限")); assertFalse(sent)
        denied = false; controller.retry(); controller.start(); advanceUntilIdle()
        assertTrue(controller.flow.value.error!!.contains("没有收到声音")); assertFalse(sent); controller.close()
    }
    @Test fun theSixtySecondLimitPreservesTextForReviewInsteadOfSendingWhileStillHeld() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); val results = mutableListOf<Pair<String, Boolean>>()
        val controller = VoiceInputController({ Decoder() }, { Capture({ }) }, { text, send -> results += text to send }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start(); advanceUntilIdle()
        assertEquals(listOf("午饭花了二十五元" to false), results); controller.close()
    }
}
