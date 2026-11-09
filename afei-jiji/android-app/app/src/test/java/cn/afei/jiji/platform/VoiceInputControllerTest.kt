package cn.afei.jiji.platform

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceInputControllerTest {
    private class Decoder(private val text: String = "午饭花了二十五元") : SpeechDecoder {
        var begins = 0; var closes = 0; var finished = 0
        var afterFinish: () -> Unit = {}
        override fun begin() { begins++ }
        override fun accept(samples: FloatArray) = text
        override fun finish(): String { finished++; afterFinish(); return text }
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
        assertTrue(controller.flow.value.error!!.contains("没有收到清楚的声音")); assertFalse(sent); controller.close()
    }
    @Test fun theSixtySecondLimitPreservesTextForReviewInsteadOfSendingWhileStillHeld() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); val results = mutableListOf<Pair<String, Boolean>>()
        val controller = VoiceInputController({ Decoder() }, { Capture({ }) }, { text, send -> results += text to send }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start(); advanceUntilIdle()
        assertEquals(listOf("午饭花了二十五元" to false), results); controller.close()
    }
    @Test fun oneHundredSessionsDoNotLeakCapturesOrReuseOldResults() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); val model = Decoder()
        var opened = 0; val captures = mutableListOf<Capture>(); var sent = 0
        lateinit var controller: VoiceInputController
        controller = VoiceInputController({ model }, { opened++; Capture({ if (it == 7) controller.release() }).also(captures::add) }, { _, _ -> sent++ }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle()
        repeat(100) { assertTrue(controller.start()); advanceUntilIdle(); assertEquals(VoicePhase.READY, controller.flow.value.phase) }
        assertEquals(100, opened); assertEquals(100, sent); assertTrue(captures.all { it.closes == 1 })
        controller.close(); assertEquals(1, model.closes)
    }
    @Test fun captureIsNotReportedAsRecordingBeforeTheMicrophoneHasStarted() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); var recordingBeforeStart = false
        lateinit var controller: VoiceInputController
        controller = VoiceInputController({ Decoder() }, {
            recordingBeforeStart = controller.flow.value.phase == VoicePhase.RECORDING
            Capture({ if (it == 7) controller.release() })
        }, { _, _ -> }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start()
        assertEquals(VoicePhase.STARTING, controller.flow.value.phase)
        advanceUntilIdle(); assertFalse(recordingBeforeStart); controller.close()
    }
    @Test fun aPartialLastReadIsBoundedAndItsTailIsDeliveredExactlyOnce() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); var accepted = 0; var delivered = 0
        val decoder = object : SpeechDecoder {
            override fun begin() {}; override fun close() {}
            override fun accept(samples: FloatArray): String { accepted += samples.size; return "" }
            override fun finish() = "完整的结尾"
        }
        val recorder = object : SpeechCapture {
            override fun start() {}; override fun stop() {}; override fun close() {}
            override fun read(buffer: ShortArray): Int { buffer.fill(1000); return 1501 }
        }
        val controller = VoiceInputController({ decoder }, { recorder }, { text, auto -> assertEquals("完整的结尾", text); assertFalse(auto); delivered++ }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start(); advanceUntilIdle()
        assertEquals(VoiceInputController.MAX_SAMPLES, accepted); assertEquals(1, delivered); controller.close()
    }
    @Test fun aShortSpokenConfirmationCanFinishAfterTwoAudioFrames() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler); val results = mutableListOf<String>()
        lateinit var controller: VoiceInputController
        controller = VoiceInputController({ Decoder("对") }, { Capture({ if (it == 2) controller.release() }) }, { text, _ -> results += text }, dispatcher, dispatcher)
        controller.prepare(); advanceUntilIdle(); controller.start(); advanceUntilIdle()
        assertEquals(listOf("对"), results); controller.close()
    }
    @Test fun aBusyUiDispatcherCannotBlockMicrophoneReadsOrDelayStoppingAudio() {
        val audioScheduler = TestCoroutineScheduler(); val uiScheduler = TestCoroutineScheduler()
        val model = Decoder(); var delivered = false
        lateinit var controller: VoiceInputController
        val capture = Capture({ if (it == 7) controller.release() })
        controller = VoiceInputController({ model }, { capture }, { _, _ -> delivered = true }, StandardTestDispatcher(audioScheduler), StandardTestDispatcher(uiScheduler))
        controller.prepare(); audioScheduler.runCurrent(); uiScheduler.runCurrent(); audioScheduler.runCurrent()
        assertTrue(controller.start())
        audioScheduler.runCurrent() // Intentionally keep the UI dispatcher paused.
        assertEquals(7, capture.frames); assertTrue(capture.stops > 0); assertFalse(delivered)
        repeat(3) { uiScheduler.advanceUntilIdle(); audioScheduler.advanceUntilIdle() }
        assertTrue(delivered); assertEquals(1, capture.closes)
        controller.close(); assertEquals(1, model.closes)
    }
    @Test fun captureFailureReleasesAudioBeforeTheUiRunsAndDoesNotExposeNativeDetails() {
        val audioScheduler = TestCoroutineScheduler(); val uiScheduler = TestCoroutineScheduler(); val model = Decoder()
        val capture = Capture({ throw IllegalStateException("native ORT private-path exception") })
        val controller = VoiceInputController({ model }, { capture }, { _, _ -> fail("Failed input cannot send") }, StandardTestDispatcher(audioScheduler), StandardTestDispatcher(uiScheduler))
        controller.prepare(); audioScheduler.runCurrent(); controller.start(); audioScheduler.runCurrent()
        assertEquals(1, capture.closes); assertEquals("这次没有识别成功，请再试一次", controller.flow.value.error)
        controller.close(); assertEquals(1, model.closes)
    }
}
