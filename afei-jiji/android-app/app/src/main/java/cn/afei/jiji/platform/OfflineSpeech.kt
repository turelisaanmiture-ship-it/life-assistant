package cn.afei.jiji.platform

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.k2fsa.sherpa.onnx.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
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

enum class VoicePhase { IDLE, PREPARING, READY, STARTING, RECORDING, FINISHING, CANCELLING, ERROR }
data class VoiceState(val phase: VoicePhase = VoicePhase.IDLE, val text: String = "", val level: Float = 0f, val seconds: Int = 0, val error: String? = null, val levels: List<Float> = emptyList())

/** A bounded capture buffer: inference never blocks the microphone read loop. */
class SpeechPcm(private val capacity: Int = 60 * 16000) {
    private var samples = FloatArray(capacity)
    var size: Int = 0; private set
    fun append(input: FloatArray) { require(size + input.size <= capacity); input.copyInto(samples, size); size += input.size }
    fun snapshot(): FloatArray = samples.copyOf(size)
    fun clear() { samples.fill(0f); size = 0 }
}

class OfflineSpeech private constructor(assets: AssetManager?, root: String) : SpeechDecoder {
    constructor(context: Context) : this(context.assets, "asr-zh/")
    internal constructor(directory: File) : this(null, directory.absolutePath + "/")
    private val recognizer = OfflineRecognizer(assets, config(root))
    private val vad = Vad(assets, vadConfig(root))
    private var stream: OfflineStream? = null
    private var pcm: SpeechPcm? = null
    override fun begin() { discard(); stream = recognizer.createStream(); pcm = SpeechPcm() }
    override fun accept(samples: FloatArray): String {
        checkNotNull(pcm).append(samples)
        return ""
    }
    override fun finish(): String {
        val current = checkNotNull(stream)
        val samples = checkNotNull(pcm).snapshot()
        if (!hasSpeech(vad, samples)) { discard(); return "" }
        // VAD gates the complete recording; it never crops quiet leading/trailing words.
        current.acceptWaveform(samples, SAMPLE_RATE)
        recognizer.decode(current)
        return clean(recognizer.getResult(current).text).also { discard() }
    }
    override fun discard() { stream?.release(); stream = null; pcm?.clear(); pcm = null; vad.clear(); vad.reset() }
    override fun close() { discard(); recognizer.release(); vad.release() }
    companion object {
        const val SAMPLE_RATE = 16000
        // The host-native check uses this exact final-transcription configuration.
        fun config(root: String) = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(tokens = root + "tokens.txt", numThreads = 2, provider = "cpu",
                senseVoice = OfflineSenseVoiceModelConfig(model = root + "model.int8.onnx", language = "zh", useInverseTextNormalization = true)),
            decodingMethod = "greedy_search")
        fun vadConfig(root: String) = VadModelConfig(sampleRate = SAMPLE_RATE, numThreads = 1, provider = "cpu",
            sileroVadModelConfig = SileroVadModelConfig(model = root + "silero_vad.onnx", threshold = .5f, minSpeechDuration = .08f, minSilenceDuration = .2f, maxSpeechDuration = 5f, windowSize = 512))
        fun hasSpeech(detector: Vad, samples: FloatArray): Boolean {
            detector.clear(); detector.reset()
            for (offset in samples.indices step 512) {
                val window = FloatArray(512)
                samples.copyInto(window, 0, offset, minOf(offset + 512, samples.size))
                detector.acceptWaveform(window)
                if (!detector.empty()) return true
            }
            detector.flush()
            return !detector.empty()
        }
        fun clean(text: String): String {
            if (text.contains("<|nospeech|>", ignoreCase = true)) return ""
            return text.replace(Regex("<\\|[^|]*\\|>"), "").trim().replace(Regex("(?<=[\\p{IsHan}])\\s+(?=[\\p{IsHan}0-9])|(?<=[0-9])\\s+(?=[\\p{IsHan}])"), "")
        }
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
            .setBufferSizeInBytes(maxOf(minimum * 4, 32000)).build()
        if (audio.state != AudioRecord.STATE_INITIALIZED) { audio.release(); error("麦克风没有准备好，请结束其他录音后重试") }
        if (audio.sampleRate != 16000 || audio.channelCount != 1) { audio.release(); error("手机录音格式未准备好，请重试") }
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
    @Volatile private var serial = 0L
    @Volatile private var capture: SpeechCapture? = null
    private val released = AtomicBoolean(false)
    private val discarded = AtomicBoolean(false)

    fun prepare() {
        if (closed || job?.isActive == true || decoder != null) return
        state.value = VoiceState(VoicePhase.PREPARING)
        job = scope.launch {
            try {
                val loaded = decoderFactory(); decoder = loaded
                if (!closed) state.value = VoiceState(VoicePhase.READY)
            } catch (e: CancellationException) { throw e }
            catch (_: LinkageError) { if (!closed) state.value = VoiceState(VoicePhase.ERROR, error = "语音组件无法加载，请重新安装完整版本") }
            catch (_: Exception) { if (!closed) state.value = VoiceState(VoicePhase.ERROR, error = "语音模型暂时无法准备，请关闭语音后重试") }
        }
    }

    fun start(): Boolean {
        if (closed || state.value.phase != VoicePhase.READY) return false
        val id = ++serial
        released.set(false); discarded.set(false)
        state.value = VoiceState(VoicePhase.STARTING)
        job = scope.launch {
            var local: SpeechCapture? = null
            try {
                if (released.get()) return@launch
                val engine = checkNotNull(decoder)
                engine.begin()
                local = captureFactory(); capture = local
                if (released.get()) return@launch
                local.start()
                state.update { if (!closed && serial == id && !released.get() && it.phase == VoicePhase.STARTING) VoiceState(VoicePhase.RECORDING) else it }
                val buffer = ShortArray(1600)
                var samples = 0; var peak = 0f; var audible = 0
                val levels = ArrayDeque<Float>()
                while (isActive && !released.get() && samples < MAX_SAMPLES) {
                    val count = local.read(buffer)
                    if (count <= 0 && released.get()) break
                    check(count > 0) { "录音中断，请检查麦克风是否被其他应用占用" }
                    val used = minOf(count, MAX_SAMPLES - samples)
                    val floats = FloatArray(used) { buffer[it] / 32768f }
                    val rms = sqrt(floats.sumOf { (it * it).toDouble() } / used).toFloat()
                    peak = maxOf(peak, rms); samples += used
                    if (rms > .001f) audible += used
                    val partial = engine.accept(floats)
                    val level = (rms * 8).coerceIn(0f, 1f)
                    levels.addLast(level); if (levels.size > 41) levels.removeFirst()
                    val history = levels.toList()
                    // StateFlow is thread-safe: never make audio reads wait for UI drawing.
                    state.update { if (!closed && serial == id && !released.get() && it.phase == VoicePhase.RECORDING) VoiceState(VoicePhase.RECORDING, partial, level, samples / 16000, levels = history) else it }
                }
                local.stop()
                if (discarded.get() || closed) return@launch
                require(samples >= 3200) { "说话时间太短，请按住再说一次" }
                require(peak > .001f && audible >= 1600) { "没有收到清楚的声音，请靠近麦克风再说一次" }
                state.update { if (!closed && serial == id && !discarded.get()) it.copy(phase = VoicePhase.FINISHING, level = 0f) else it }
                val text = engine.finish()
                require(text.isNotBlank()) { "没有听清，可以靠近麦克风再说一次" }
                withContext(main) { if (!closed && serial == id && !discarded.get()) onResult(text, samples < MAX_SAMPLES) }
            } catch (e: CancellationException) { throw e }
            catch (_: SecurityException) { if (!closed && !discarded.get()) state.value = VoiceState(VoicePhase.ERROR, error = "麦克风权限已关闭，请在应用权限中允许麦克风") }
            catch (e: Exception) { if (!closed && !discarded.get()) state.value = VoiceState(VoicePhase.ERROR, error = e.message?.takeIf { it in USER_ERRORS } ?: "这次没有识别成功，请再试一次") }
            finally {
                capture = null; runCatching { local?.close() }; runCatching { decoder?.discard() }
                state.update { if (!closed && serial == id && it.phase != VoicePhase.ERROR) VoiceState(VoicePhase.READY) else it }
            }
        }
        return true
    }
    fun release(cancel: Boolean = false) {
        if (cancel) discarded.set(true)
        released.set(true); capture?.stop()
        if (cancel && !closed) state.update { if (it.phase in setOf(VoicePhase.STARTING, VoicePhase.RECORDING, VoicePhase.FINISHING)) it.copy(phase = VoicePhase.CANCELLING) else it }
    }
    fun retry() {
        if (closed || state.value.phase != VoicePhase.ERROR) return
        val current = job
        if (current?.isActive == true) { current.invokeOnCompletion { retry() }; return }
        state.value = VoiceState(if (decoder == null) VoicePhase.IDLE else VoicePhase.READY)
        if (decoder == null) prepare()
    }
    @Synchronized override fun close() {
        if (closed) return
        closed = true; serial++; release(cancel = true)
        scope.cancel()
        val current = job
        if (current == null) { decoder?.close(); decoder = null }
        else current.invokeOnCompletion { decoder?.close(); decoder = null }
    }
    companion object {
        const val MAX_SAMPLES = 60 * 16000
        private val USER_ERRORS = setOf("请先允许麦克风权限", "手机暂不支持当前录音格式", "麦克风没有准备好，请结束其他录音后重试", "手机录音格式未准备好，请重试",
            "麦克风正在被占用，请结束其他录音后重试", "录音中断，请检查麦克风是否被其他应用占用", "说话时间太短，请按住再说一次",
            "没有收到清楚的声音，请靠近麦克风再说一次", "没有听清，可以靠近麦克风再说一次")
    }
}
