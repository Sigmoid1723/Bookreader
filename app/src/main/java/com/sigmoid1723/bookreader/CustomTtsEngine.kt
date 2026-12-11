package com.sigmoid1723.bookreader

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import com.k2fsa.sherpa.onnx.OfflineTts
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.navigator.media.tts.android.AndroidTtsSettings
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language

internal interface CustomVoiceSynthesizer {
    val sampleRate: Int
    fun synthesize(text: String, speed: Float, onChunk: (FloatArray) -> Boolean)
    fun release()
}

private class SherpaVoiceSynthesizer(
    private val tts: OfflineTts,
) : CustomVoiceSynthesizer {
    override val sampleRate: Int = tts.sampleRate().coerceIn(8_000, 96_000)

    override fun synthesize(text: String, speed: Float, onChunk: (FloatArray) -> Boolean) {
        tts.generateWithCallback(text = text, sid = 0, speed = speed) { samples ->
            if (onChunk(samples)) 1 else 0
        }
    }

    override fun release() {
        runCatching { tts.release() }
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal class CustomTtsBackend(
    private val context: Context,
) {
    companion object {
        // Instrumentation can supply a lightweight PCM synthesizer to test end-to-end custom voice playback.
        internal var synthesizerFactoryOverride: ((Context, CustomVoice) -> CustomVoiceSynthesizer)? = null
        private val WORD_REGEX = Regex("\\S+")
    }

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BookreaderCustomTts").apply { isDaemon = true }
    }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val generation = AtomicLong(0L)
    private val cancelled = AtomicBoolean(false)

    @Volatile private var listener: TtsEngine.Listener<AndroidTtsEngine.Error>? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeJob: Job? = null
    @Volatile private var activeRequestId: TtsEngine.RequestId? = null

    private var loadedVoiceId: String? = null
    private var synthesizer: CustomVoiceSynthesizer? = null
    private var reusableTrack: AudioTrack? = null
    private var reusableSampleRate: Int = 0
    private var reusableTrackSpeed: Float = 1.0f

    fun setListener(listener: TtsEngine.Listener<AndroidTtsEngine.Error>?) {
        this.listener = listener
    }

    fun speak(
        requestId: TtsEngine.RequestId,
        text: String,
        voice: CustomVoice,
        speed: Float,
    ) {
        stopInternal(emitInterrupted = false)
        val token = generation.incrementAndGet()
        cancelled.set(false)
        activeRequestId = requestId
        activeJob = scope.launch {
            var track: AudioTrack? = null
            try {
                if (isCancelled(token)) return@launch
                val synth = ensureSynthesizer(voice)
                if (isCancelled(token)) return@launch

                val clampedSpeed = SpeechSpeed.sanitize(speed)
                val ttsSpeed = clampedSpeed.coerceIn(0.5f, 2.0f)
                val trackSpeed = (clampedSpeed / ttsSpeed).coerceIn(0.5f, 2.5f)
                val sampleRate = synth.sampleRate

                track = obtainAudioTrack(sampleRate, trackSpeed)
                activeTrack = track
                track.play()

                listener?.onStart(requestId)
                val words = WORD_REGEX.findAll(text).map { it.range }.toList()
                var lastWordIdx = -1
                if (words.isNotEmpty()) {
                    lastWordIdx = 0
                    listener?.onRange(requestId, words.first())
                }

                val headOrigin = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                var totalFramesWritten = 0L
                val cleanText = text.trim()
                if (cleanText.isNotEmpty()) {
                    synth.synthesize(cleanText, ttsSpeed) { samples ->
                        if (isCancelled(token)) return@synthesize false
                        if (samples.isNotEmpty()) {
                            var offset = 0
                            while (offset < samples.size && !isCancelled(token)) {
                                val written = track.write(
                                    samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING,
                                )
                                if (written <= 0) break
                                offset += written
                                totalFramesWritten += written
                            }
                            if (words.size > 1 && totalFramesWritten > 0L) {
                                val playedFrames = ((track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headOrigin)
                                    .coerceAtLeast(0L)
                                val ratio = (playedFrames.toFloat() / totalFramesWritten.toFloat()).coerceIn(0f, 0.99f)
                                val idx = (ratio * words.size).toInt().coerceIn(0, words.lastIndex)
                                if (idx > lastWordIdx) {
                                    lastWordIdx = idx
                                    listener?.onRange(requestId, words[idx])
                                }
                            }
                        }
                        !isCancelled(token)
                    }
                }

                // Wait for remaining buffered PCM frames to play out cleanly while advancing word ranges.
                if (!isCancelled(token) && totalFramesWritten > 0L) {
                    val maxDrainMs = ((totalFramesWritten * 1000.0 / (sampleRate * trackSpeed)).roundToLong() + 1_500L)
                        .coerceAtMost(30_000L)
                    val drainDeadline = android.os.SystemClock.elapsedRealtime() + maxDrainMs
                    while (!isCancelled(token) && android.os.SystemClock.elapsedRealtime() < drainDeadline) {
                        val playedFrames = ((track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headOrigin)
                            .coerceAtLeast(0L)
                        if (words.size > 1) {
                            val ratio = (playedFrames.toFloat() / totalFramesWritten.toFloat()).coerceIn(0f, 1f)
                            val idx = (ratio * (words.size - 1)).toInt().coerceIn(0, words.lastIndex)
                            if (idx > lastWordIdx) {
                                lastWordIdx = idx
                                listener?.onRange(requestId, words[idx])
                            }
                        }
                        if (playedFrames >= totalFramesWritten) break
                        Thread.sleep(10L)
                    }
                }

                if (isCancelled(token)) {
                    listener?.onInterrupted(requestId)
                } else {
                    if (words.isNotEmpty() && lastWordIdx < words.lastIndex) {
                        listener?.onRange(requestId, words.last())
                    }
                    listener?.onDone(requestId)
                }
            } catch (_: CancellationException) {
                listener?.onInterrupted(requestId)
            } catch (_: Throwable) {
                if (!isCancelled(token)) {
                    releaseAudioTrack()
                    releaseSynthesizer()
                    listener?.onError(requestId, AndroidTtsEngine.Error.Synthesis)
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                runCatching {
                    track?.pause()
                    track?.flush()
                }
                if (activeRequestId == requestId) activeRequestId = null
            }
        }
    }

    fun stop() {
        stopInternal(emitInterrupted = true)
    }

    fun releaseModel() {
        stopInternal(emitInterrupted = false)
        scope.launch {
            releaseAudioTrack()
            releaseSynthesizer()
        }
    }

    fun close() {
        if (executor.isShutdown) return
        stopInternal(emitInterrupted = false)
        scope.cancel()
        // Finish cleanup on the same worker as synthesis, after any ongoing native call returns.
        executor.execute {
            releaseAudioTrack()
            releaseSynthesizer()
        }
        executor.shutdown()
    }

    private fun obtainAudioTrack(sampleRate: Int, trackSpeed: Float): AudioTrack {
        val existing = reusableTrack
        if (existing != null &&
            existing.state == AudioTrack.STATE_INITIALIZED &&
            reusableSampleRate == sampleRate
        ) {
            runCatching {
                existing.pause()
                existing.flush()
                if (abs(reusableTrackSpeed - trackSpeed) > 0.01f) {
                    existing.playbackParams = PlaybackParams().setSpeed(trackSpeed)
                    reusableTrackSpeed = trackSpeed
                }
            }
            return existing
        }
        releaseAudioTrack()
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val minBuffer = AudioTrack.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
        ).coerceAtLeast(4096)
        val created = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuffer)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (abs(trackSpeed - 1.0f) > 0.01f) {
            runCatching { created.playbackParams = PlaybackParams().setSpeed(trackSpeed) }
        }
        reusableTrack = created
        reusableSampleRate = sampleRate
        reusableTrackSpeed = trackSpeed
        return created
    }

    private fun releaseAudioTrack() {
        val track = reusableTrack ?: return
        reusableTrack = null
        reusableSampleRate = 0
        reusableTrackSpeed = 1.0f
        runCatching { track.release() }
    }

    private fun stopInternal(emitInterrupted: Boolean) {
        generation.incrementAndGet()
        cancelled.set(true)
        val pendingRequest = activeRequestId
        activeRequestId = null
        val track = activeTrack
        activeTrack = null
        runCatching {
            track?.pause()
            track?.flush()
            track?.stop()
        }
        activeJob?.cancel()
        activeJob = null
        if (emitInterrupted && pendingRequest != null) {
            listener?.onInterrupted(pendingRequest)
        }
    }

    private fun isCancelled(token: Long): Boolean =
        cancelled.get() || generation.get() != token

    private fun ensureSynthesizer(voice: CustomVoice): CustomVoiceSynthesizer {
        val existing = synthesizer
        if (existing != null && loadedVoiceId == voice.id) return existing
        releaseSynthesizer()
        if (!CustomVoices.verifyIntegrity(context, voice)) {
            throw IOException("Custom voice “${voice.name}” files are missing or damaged.")
        }
        val factoryOverride = synthesizerFactoryOverride
        val created = if (factoryOverride != null) {
            factoryOverride(context, voice)
        } else {
            val spec = CustomVoices.buildValidationSpec(context, voice)
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            SherpaVoiceSynthesizer(OfflineTts(assetManager = null, config = spec.toOfflineTtsConfig(numThreads = threads)))
        }
        synthesizer = created
        loadedVoiceId = voice.id
        return created
    }

    private fun releaseSynthesizer() {
        synthesizer?.release()
        synthesizer = null
        loadedVoiceId = null
    }
}

/**
 * Seamlessly routes Readium TTS synthesis between the active Android system TTS engine
 * and any user-installed offline custom TTS voice model, including live mid-book switching
 * and operating without a system TTS engine when a custom voice is selected.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class HybridSpeechEngine(
    context: Context,
    private val androidEngine: SpeechEngine?,
    initialCustomVoice: CustomVoice?,
    initialLanguage: Locale,
    initialPreferences: AndroidTtsPreferences,
) : SpeechEngine {
    private val customBackend = CustomTtsBackend(context.applicationContext)
    @Volatile private var activeCustomVoice: CustomVoice? = initialCustomVoice
    @Volatile private var downstreamListener: TtsEngine.Listener<AndroidTtsEngine.Error>? = null

    private val initialLang = initialPreferences.language
        ?: initialCustomVoice?.locale?.takeIf { it.language.isNotEmpty() }?.let(::Language)
        ?: Language(initialLanguage.takeIf { it.language.isNotEmpty() } ?: Locale.US)

    private val mutableSettings = MutableStateFlow(
        androidEngine?.settings?.value ?: AndroidTtsSettings(
            language = initialLang,
            overrideContentLanguage = initialPreferences.language != null,
            pitch = initialPreferences.pitch ?: 1.0,
            speed = initialPreferences.speed ?: 1.0,
            voices = initialPreferences.voices.orEmpty(),
        )
    )

    override val settings: StateFlow<AndroidTtsSettings> = mutableSettings.asStateFlow()

    override val voices: Set<AndroidTtsEngine.Voice>
        get() = androidEngine?.voices.orEmpty()

    fun setCustomVoice(voice: CustomVoice?) {
        if (voice?.id == activeCustomVoice?.id) return
        stop()
        activeCustomVoice = voice
        if (voice == null) {
            customBackend.releaseModel()
        }
    }

    fun isUsingCustomVoice(): Boolean = activeCustomVoice != null

    override fun submitPreferences(preferences: AndroidTtsPreferences) {
        androidEngine?.submitPreferences(preferences)
        val current = mutableSettings.value
        val androidValue = androidEngine?.settings?.value
        mutableSettings.value = if (androidValue != null && activeCustomVoice == null) {
            androidValue
        } else {
            AndroidTtsSettings(
                language = preferences.language ?: current.language,
                overrideContentLanguage = preferences.language != null,
                pitch = preferences.pitch ?: current.pitch,
                speed = preferences.speed ?: current.speed,
                voices = preferences.voices ?: current.voices,
            )
        }
    }

    override fun setListener(listener: TtsEngine.Listener<AndroidTtsEngine.Error>?) {
        downstreamListener = listener
        androidEngine?.setListener(listener?.let { target ->
            object : TtsEngine.Listener<AndroidTtsEngine.Error> {
                override fun onStart(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice == null) target.onStart(requestId)
                }

                override fun onRange(requestId: TtsEngine.RequestId, range: IntRange) {
                    if (activeCustomVoice == null) target.onRange(requestId, range)
                }

                override fun onInterrupted(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice == null) target.onInterrupted(requestId)
                }

                override fun onFlushed(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice == null) target.onFlushed(requestId)
                }

                override fun onDone(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice == null) target.onDone(requestId)
                }

                override fun onError(requestId: TtsEngine.RequestId, error: AndroidTtsEngine.Error) {
                    if (activeCustomVoice == null) target.onError(requestId, error)
                }
            }
        })
        customBackend.setListener(listener?.let { target ->
            object : TtsEngine.Listener<AndroidTtsEngine.Error> {
                override fun onStart(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice != null) target.onStart(requestId)
                }

                override fun onRange(requestId: TtsEngine.RequestId, range: IntRange) {
                    if (activeCustomVoice != null) target.onRange(requestId, range)
                }

                override fun onInterrupted(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice != null) target.onInterrupted(requestId)
                }

                override fun onFlushed(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice != null) target.onFlushed(requestId)
                }

                override fun onDone(requestId: TtsEngine.RequestId) {
                    if (activeCustomVoice != null) target.onDone(requestId)
                }

                override fun onError(requestId: TtsEngine.RequestId, error: AndroidTtsEngine.Error) {
                    if (activeCustomVoice != null) target.onError(requestId, error)
                }
            }
        })
    }

    override fun speak(requestId: TtsEngine.RequestId, text: String, language: Language?) {
        val custom = activeCustomVoice
        if (custom != null) {
            val speed = mutableSettings.value.speed.toFloat()
            customBackend.speak(requestId, text, custom, speed)
        } else if (androidEngine != null) {
            androidEngine.speak(requestId, text, language)
        } else {
            downstreamListener?.onError(requestId, AndroidTtsEngine.Error.Unknown)
        }
    }

    override fun stop() {
        customBackend.stop()
        androidEngine?.stop()
    }

    override fun close() {
        customBackend.close()
        androidEngine?.close()
    }
}
