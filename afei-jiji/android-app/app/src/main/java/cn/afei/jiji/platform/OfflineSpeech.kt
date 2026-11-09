package cn.afei.jiji.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/** Audio stays in memory on the device. No recognizer Activity, API key or network service. */
interface SpeechDecoder : AutoCloseable {
    fun begin()
    fun accept(samples: FloatArray): String
    fun finish(): String
    fun discard() { }
}

interface SpeechCapture : AutoCloseable {
    fun start()
    fun read(buffer: ShortArray): Int
    fun stop()
}

enum class VoicePhase { IDLE, PREPARING, READY, RECORDING, FINISHING, ERROR }
data class VoiceState(val phase: VoicePhase = VoicePhase.IDLE, val text: String = "", val level: Float = 0f, val seconds: Int = 0, val error: String? = null)

class OfflineSpeech(context: Context) : SpeechDecoder {
    private val recognizer = OnlineRecognizer(context.assets, config("asr-zh/"))
    private var stream: OnlineStream? = null
    override fun begin() { discard(); stream = recognizer.createStream() }
    override fun accept(samples: FloatArray): String {
        val current = checkNotNull(stream)
        current.acceptWaveform(samples, SAMPLE_RATE)
        while (recognizer.isReady(current)) recognizer.decode(current)
        return clean(recognizer.getResult(current).text)
    }
    override fun finish(): String {
        val current = checkNotNull(stream)
        current.acceptWaveform(FloatArray(SAMPLE_RATE * 4 / 5), SAMPLE_RATE)
        current.inputFinished()
        while (recognizer.isReady(current)) recognizer.decode(current)
        return clean(recognizer.getResult(current).text).also { current.release(); stream = null }
    }
    override fun discard() { stream?.release(); stream = null }
    override fun close() { discard(); recognizer.release() }
    companion object {
        const val SAMPLE_RATE = 16000
        // Same pinned 14M int8 model/config is used in the host-native smoke check.
        fun config(root: String) = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OnlineModelConfig(tokens = root + "tokens.txt", numThreads = 2, provider = "cpu",
                transducer = OnlineTransducerModelConfig(
                    encoder = root + "encoder-epoch-99-avg-1.int8.onnx",
                    decoder = root + "decoder-epoch-99-avg-1.int8.onnx",
                    joiner = root + "joiner-epoch-99-avg-1.int8.onnx")),
            enableEndpoint = false, decodingMethod = "greedy_search")
        fun clean(text: String): String = text.trim().replace(Regex("(?<=[\\p{IsHan}])\\s+(?=[\\p{IsHan}0-9])|(?<=[0-9])\\s+(?=[\\p{IsHan}])"), "")
    }
}

class MicrophoneCapture(context: Context) : SpeechCapture {
    private val audio: AudioRecord
    private var stopped = false
    init {
        check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) { "请先允许麦克风权限" }
        val minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(minimum > 0) { "手机暂不支持当前录音格式" }
        audio = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(minimum * 2, 6400)).build()
        if (audio.state != AudioRecord.STATE_INITIALIZED) { audio.release(); error("麦克风没有准备好，请结束其他录音后重试") }
    }
    @Synchronized override fun start() {
        if (stopped) return
        audio.startRecording()
        check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "麦克风正在被占用，请结束其他录音后重试" }
    }
    override fun read(buffer: ShortArray): Int = audio.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
    @Synchronized override fun stop() { if (!stopped) { stopped = true; runCatching { audio.stop() } } }
    override fun close() { stop(); audio.release() }
}

/** A single worker owns decoder resources. Cancellation invalidates callbacks before stopping audio. */
class VoiceInputController(
    private val decoderFactory: () -> SpeechDecoder,
    private val captureFactory: () -> SpeechCapture,
    private val onResult: (String, Boolean) -> Unit,
    private val worker: CoroutineDispatcher = Dispatchers.IO,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val state = MutableStateFlow(VoiceState())
    val flow = state.asStateFlow()
    private var decoder: SpeechDecoder? = null
    private var job: Job? = null
    @Volatile private var closed = false
    private var serial = 0L
    @Volatile private var capture: SpeechCapture? = null
    private val released = AtomicBoolean(false)
    private val discarded = AtomicBoolean(false)

    fun prepare() {
        if (closed || job?.isActive == true || decoder != null) return
        state.value = VoiceState(VoicePhase.PREPARING)
        job = scope.launch {
            try {
                val loaded = decoderFactory(); decoder = loaded
                withContext(main) { if (!closed) state.value = VoiceState(VoicePhase.READY) }
            } catch (e: CancellationException) { throw e }
            catch (_: LinkageError) { withContext(main) { if (!closed) state.value = VoiceState(VoicePhase.ERROR, error = "语音组件无法加载，请重新安装完整版本") } }
            catch (_: Exception) { withContext(main) { if (!closed) state.value = VoiceState(VoicePhase.ERROR, error = "语音模型暂时无法准备，请关闭语音后重试") } }
        }
    }

    fun start(): Boolean {
        if (closed || state.value.phase != VoicePhase.READY || job?.isActive == true) return false
        val id = ++serial
        released.set(false); discarded.set(false)
        state.value = VoiceState(VoicePhase.RECORDING)
        job = scope.launch {
            var local: SpeechCapture? = null
            try {
                if (released.get()) return@launch
                val engine = checkNotNull(decoder)
                engine.begin()
                local = captureFactory(); capture = local
                if (released.get()) return@launch
                local.start()
                val buffer = ShortArray(1600)
                var samples = 0; var peak = 0f
                while (isActive && !released.get() && samples < MAX_SAMPLES) {
                    val count = local.read(buffer)
                    if (count <= 0 && released.get()) break
                    check(count > 0) { "录音中断，请检查麦克风是否被其他应用占用" }
                    val floats = FloatArray(count) { buffer[it] / 32768f }
                    val rms = sqrt(floats.sumOf { (it * it).toDouble() } / count).toFloat()
                    peak = maxOf(peak, rms); samples += count
                    val partial = engine.accept(floats)
                    withContext(main) { if (!closed && serial == id) state.value = VoiceState(VoicePhase.RECORDING, partial, (rms * 8).coerceIn(0f, 1f), samples / 16000) }
                }
                local.stop()
                if (discarded.get() || closed) return@launch
                require(samples >= 6400) { "说话时间太短，请按住再说一次" }
                require(peak > 0.00005f) { "没有收到声音，请检查系统麦克风开关或其他录音应用" }
                withContext(main) { if (!closed && serial == id) state.value = state.value.copy(phase = VoicePhase.FINISHING, level = 0f) }
                val text = engine.finish()
                require(text.isNotBlank()) { "没有听清，可以靠近麦克风再说一次" }
                withContext(main) { if (!closed && serial == id && !discarded.get()) onResult(text, samples < MAX_SAMPLES) }
            } catch (e: CancellationException) { throw e }
            catch (_: SecurityException) { withContext(main) { if (!closed && !discarded.get()) state.value = VoiceState(VoicePhase.ERROR, error = "麦克风权限已关闭，请在应用权限中允许麦克风") } }
            catch (e: Exception) { withContext(main) { if (!closed && !discarded.get()) state.value = VoiceState(VoicePhase.ERROR, error = e.message ?: "这次没有识别成功，请再试一次") } }
            finally {
                capture = null; runCatching { local?.close() }; runCatching { decoder?.discard() }
                withContext(NonCancellable + main) {
                    if (!closed && serial == id && state.value.phase != VoicePhase.ERROR) state.value = VoiceState(VoicePhase.READY)
                }
            }
        }
        return true
    }
    fun release(cancel: Boolean = false) {
        if (cancel) discarded.set(true)
        released.set(true); capture?.stop()
    }
    fun retry() { if (state.value.phase == VoicePhase.ERROR) { state.value = VoiceState(if (decoder == null) VoicePhase.IDLE else VoicePhase.READY); if (decoder == null) prepare() } }
    override fun close() {
        if (closed) return
        closed = true; serial++; release(cancel = true)
        scope.cancel()
        val current = job
        if (current == null) { decoder?.close(); decoder = null }
        else current.invokeOnCompletion { decoder?.close(); decoder = null }
    }
    companion object { const val MAX_SAMPLES = 60 * 16000 }
}
