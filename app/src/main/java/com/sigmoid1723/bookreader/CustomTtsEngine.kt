package com.sigmoid1723.bookreader

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.tanh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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
    fun synthesize(text: String, speed: Float, speakerId: Int, onChunk: (FloatArray) -> Boolean) {
        synthesize(text, speed, onChunk)
    }
    fun synthesize(
        text: String,
        speed: Float,
        speakerId: Int,
        languageCode: String,
        onChunk: (FloatArray) -> Boolean,
    ) {
        synthesize(text, speed, speakerId, onChunk)
    }
    fun release()
}

private class SherpaVoiceSynthesizer(
    private val tts: OfflineTts,
    private val engineType: CustomVoiceEngineType,
) : CustomVoiceSynthesizer {
    override val sampleRate: Int = tts.sampleRate().coerceIn(8_000, 96_000)
    private val maxSpeakerId: Int = (tts.numSpeakers() - 1).coerceAtLeast(0)

    override fun synthesize(text: String, speed: Float, onChunk: (FloatArray) -> Boolean) {
        synthesize(text, speed, speakerId = 0, languageCode = "en", onChunk = onChunk)
    }

    override fun synthesize(text: String, speed: Float, speakerId: Int, onChunk: (FloatArray) -> Boolean) {
        synthesize(text, speed, speakerId = speakerId, languageCode = "en", onChunk = onChunk)
    }

    override fun synthesize(
        text: String,
        speed: Float,
        speakerId: Int,
        languageCode: String,
        onChunk: (FloatArray) -> Boolean,
    ) {
        val sid = speakerId.coerceIn(0, maxSpeakerId)
        if (engineType == CustomVoiceEngineType.SUPERTONIC) {
            val config = GenerationConfig(
                sid = sid,
                speed = speed,
                numSteps = 5,
                extra = mapOf("lang" to CustomVoices.supertonicLanguageCode(languageCode)),
            )
            tts.generateWithConfigAndCallback(text = text, config = config) { samples ->
                if (onChunk(samples)) 1 else 0
            }
        } else {
            tts.generateWithCallback(text = text, sid = sid, speed = speed) { samples ->
                if (onChunk(samples)) 1 else 0
            }
        }
    }

    override fun release() {
        runCatching { tts.release() }
    }
}

internal object PcmAudioConditioner {
    private const val LIMIT_KNEE = 0.92f
    private const val LIMIT_HEADROOM = 1.0f - LIMIT_KNEE
    private const val FADE_SECONDS = 0.006f

    fun condition(
        samples: FloatArray,
        sampleRate: Int,
        fadeIn: Boolean,
        fadeOut: Boolean,
    ): FloatArray {
        if (samples.isEmpty()) return samples
        val out = FloatArray(samples.size)
        for (i in samples.indices) {
            val v = samples[i]
            out[i] = when {
                !v.isFinite() -> 0f
                abs(v) > LIMIT_KNEE -> {
                    val sign = if (v >= 0f) 1f else -1f
                    val excess = (abs(v) - LIMIT_KNEE) / LIMIT_HEADROOM
                    sign * (LIMIT_KNEE + LIMIT_HEADROOM * tanh(excess.toDouble()).toFloat())
                }
                else -> v
            }
        }
        val fadeFrames = (sampleRate * FADE_SECONDS).toInt().coerceAtMost(out.size / 4)
        if (fadeFrames > 1) {
            val denom = (fadeFrames - 1).toDouble()
            if (fadeIn) {
                for (i in 0 until fadeFrames) {
                    val gain = (0.5 * (1.0 - cos(PI * i / denom))).toFloat()
                    out[i] *= gain
                }
            }
            if (fadeOut) {
                val lastIdx = out.size - 1
                for (i in 0 until fadeFrames) {
                    val gain = (0.5 * (1.0 - cos(PI * i / denom))).toFloat()
                    out[lastIdx - i] *= gain
                }
            }
        }
        return out
    }
}

internal object TtsTextNormalizer {
    private val QUOTES_RE = Regex("""[“”"«»„‟]""")
    private val APOSTROPHE_RE = Regex("""[’‘]""")
    private val DASH_RE = Regex("""\s*[—–]\s*""")
    private val ELLIPSIS_RE = Regex("""…""")
    private val SPACE_BEFORE_PUNCT_RE = Regex("""\s+([,.;:!?])""")
    private val MULTI_SPACE_RE = Regex("""\s{2,}""")
    private val ABBREVIATIONS = listOf(
        Regex("""\bMr\.""") to "Mister",
        Regex("""\bMrs\.""") to "Missus",
        Regex("""\bMs\.""") to "Miz",
        Regex("""\bDr\.""") to "Doctor",
        Regex("""\bProf\.""") to "Professor",
        Regex("""\bSt\.""") to "Saint",
        Regex("""\bSr\.""") to "Senior",
        Regex("""\bJr\.""") to "Junior",
        Regex("""\betc\.""", RegexOption.IGNORE_CASE) to "et cetera",
    )

    fun normalizeForNeuralTts(raw: String): String {
        if (raw.isEmpty()) return ""
        var text = QUOTES_RE.replace(raw, " ")
        text = APOSTROPHE_RE.replace(text, "'")
        text = DASH_RE.replace(text, ", ")
        text = ELLIPSIS_RE.replace(text, "...")
        for ((pattern, replacement) in ABBREVIATIONS) {
            text = pattern.replace(text, replacement)
        }
        text = SPACE_BEFORE_PUNCT_RE.replace(text, "$1")
        return MULTI_SPACE_RE.replace(text, " ").trim()
    }

    /**
     * Splits very long utterances at natural sentence/clause boundaries so normal sentences
     * preserve full neural prosody while multi-clause paragraphs start playing smoothly.
     */
    fun splitIntoFastClauses(normalizedText: String, maxClauseLen: Int = 280): List<String> {
        val text = normalizedText.trim()
        if (text.length <= maxClauseLen) return if (text.isEmpty()) emptyList() else listOf(text)
        val out = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val remaining = text.length - start
            if (remaining <= maxClauseLen) {
                val tail = text.substring(start).trim()
                if (tail.isNotEmpty()) out += tail
                break
            }
            val windowEnd = start + maxClauseLen
            val minSplit = start + minOf(120, maxClauseLen / 2)
            var splitAt = -1
            for (i in windowEnd downTo minSplit) {
                val c = text[i]
                if (c == '.' || c == '!' || c == '?' || c == ';') {
                    splitAt = i + 1
                    break
                }
            }
            if (splitAt < 0) {
                for (i in windowEnd downTo minSplit) {
                    val c = text[i]
                    if (c == ':' || c == ',') {
                        splitAt = i + 1
                        break
                    }
                }
            }
            if (splitAt < 0) {
                splitAt = text.lastIndexOf(' ', windowEnd).takeIf { it > start } ?: windowEnd
            }
            val chunk = text.substring(start, splitAt).trim()
            if (chunk.isNotEmpty()) out += chunk
            start = splitAt
            while (start < text.length && text[start].isWhitespace()) start++
        }
        return out
    }
}

internal fun formatActiveVoiceLabel(
    voice: CustomVoice?,
    speakerId: Int,
    systemVoiceId: String? = null,
): String? = when {
    voice != null && voice.numSpeakers > 1 -> VoiceSpeakerCatalog.speakerInfo(voice, speakerId).name
    voice != null -> voice.name
    !systemVoiceId.isNullOrBlank() -> "System voice"
    else -> null
}

internal data class CustomSpeechSegment(
    val text: String,
    val rangeInUtterance: IntRange,
    val speakerName: String?,
    val voice: CustomVoice,
    val speakerId: Int = 0,
    val voiceLabel: String? = null,
)

@OptIn(ExperimentalReadiumApi::class)
internal class CustomTtsBackend(
    private val context: Context,
) {
    companion object {
        // Instrumentation can supply a lightweight PCM synthesizer to test end-to-end custom voice playback.
        internal var synthesizerFactoryOverride: ((Context, CustomVoice) -> CustomVoiceSynthesizer)? = null
        private val WORD_REGEX = Regex("\\S+")
        private const val TURN_PAUSE_SECONDS = 0.09f
        private const val CHANNEL_CAPACITY = 32
    }

    private sealed class PcmBlock {
        data class SegmentStart(
            val segmentIndex: Int,
            val sampleRate: Int,
            val speakerName: String?,
            val wordRanges: List<IntRange>,
            val voiceLabel: String? = null,
        ) : PcmBlock()

        data class Audio(
            val samples: FloatArray,
            val segmentIndex: Int,
            val sampleRate: Int,
        ) : PcmBlock()

        data class SegmentEnd(
            val segmentIndex: Int,
            val sampleRate: Int,
        ) : PcmBlock()
    }

    private data class PrefetchedUtterance(
        val key: String,
        val speed: Float,
        val blocks: List<PcmBlock>,
    )

    private val synthExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BookreaderTtsSynth").apply { isDaemon = true }
    }
    private val playExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "BookreaderTtsPlay").apply { isDaemon = true }
    }
    private val synthDispatcher = synthExecutor.asCoroutineDispatcher()
    private val playDispatcher = playExecutor.asCoroutineDispatcher()
    private val synthScope = CoroutineScope(SupervisorJob() + synthDispatcher)
    private val playScope = CoroutineScope(SupervisorJob() + playDispatcher)

    private val generation = AtomicLong(0L)
    private val cancelled = AtomicBoolean(false)

    @Volatile private var listener: TtsEngine.Listener<AndroidTtsEngine.Error>? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeSynthJob: Job? = null
    @Volatile private var activePlayJob: Job? = null
    @Volatile private var activeChannel: Channel<PcmBlock>? = null
    @Volatile private var activeRequestId: TtsEngine.RequestId? = null
    @Volatile private var activeCancelSuppressesInterrupt: AtomicBoolean? = null
    private val prefetchLock = Any()
    private val prefetchedCache = LinkedHashMap<String, PrefetchedUtterance>(4, 0.75f, false)

    private fun buildUtteranceKey(segments: List<CustomSpeechSegment>): String =
        segments.joinToString("|") { "${it.voice.id}:${it.speakerId}:${it.text}" }

    private fun takePrefetched(key: String, speed: Float): PrefetchedUtterance? = synchronized(prefetchLock) {
        val hit = prefetchedCache[key]?.takeIf { abs(it.speed - speed) < 0.01f }
        if (hit != null) prefetchedCache.remove(key)
        hit
    }

    private fun hasPrefetched(key: String, speed: Float): Boolean = synchronized(prefetchLock) {
        prefetchedCache[key]?.let { abs(it.speed - speed) < 0.01f } == true
    }

    private fun putPrefetched(entry: PrefetchedUtterance) = synchronized(prefetchLock) {
        prefetchedCache.remove(entry.key)
        prefetchedCache[entry.key] = entry
        while (prefetchedCache.size > 2) {
            val oldestKey = prefetchedCache.keys.firstOrNull() ?: break
            prefetchedCache.remove(oldestKey)
        }
    }

    private fun clearPrefetchedCache() = synchronized(prefetchLock) {
        prefetchedCache.clear()
    }

    private var loadedVoiceId: String? = null
    private var synthesizer: CustomVoiceSynthesizer? = null
    private var reusableTrack: AudioTrack? = null
    private var reusableSampleRate: Int = 0
    private var reusableTrackSpeed: Float = 1.0f
    private var reusableBufferFrames: Int = 0

    fun setListener(listener: TtsEngine.Listener<AndroidTtsEngine.Error>?) {
        this.listener = listener
    }

    fun detachListener(expected: TtsEngine.Listener<AndroidTtsEngine.Error>?) {
        stopInternal(emitInterrupted = false, clearPrefetch = false)
        if (expected == null || this.listener === expected) {
            this.listener = null
        }
    }

    fun warmUp(voice: CustomVoice) {
        if (loadedVoiceId == voice.id && synthesizer != null) return
        synthScope.launch {
            runCatching { ensureSynthesizer(voice) }
        }
    }

    fun speak(
        requestId: TtsEngine.RequestId,
        text: String,
        voice: CustomVoice,
        speed: Float,
        speakerId: Int = 0,
        languageCode: String = "en",
        emitCallbacks: Boolean = true,
        nextPrefetchList: List<List<CustomSpeechSegment>> = emptyList(),
        onSpeakerChanged: ((String?, String?) -> Unit)? = null,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        val range = if (text.isEmpty()) 0..0 else 0..text.lastIndex
        val segment = CustomSpeechSegment(
            text = text,
            rangeInUtterance = range,
            speakerName = null,
            voice = voice,
            speakerId = speakerId,
            voiceLabel = formatActiveVoiceLabel(voice, speakerId),
        )
        speakSegments(
            requestId = requestId,
            fullText = text,
            segments = listOf(segment),
            speed = speed,
            languageCode = languageCode,
            emitCallbacks = emitCallbacks,
            nextPrefetchList = nextPrefetchList,
            onSpeakerChanged = onSpeakerChanged,
            onFinished = onFinished,
        )
    }

    fun speakSegments(
        requestId: TtsEngine.RequestId,
        fullText: String,
        segments: List<CustomSpeechSegment>,
        speed: Float,
        languageCode: String = "en",
        emitCallbacks: Boolean = true,
        nextPrefetchList: List<List<CustomSpeechSegment>> = emptyList(),
        onSpeakerChanged: ((String?, String?) -> Unit)? = null,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        stopInternal(emitInterrupted = false, clearPrefetch = false)
        val token = generation.incrementAndGet()
        cancelled.set(false)
        activeRequestId = requestId
        val jobListener = listener
        val suppressInterrupt = AtomicBoolean(false)
        activeCancelSuppressesInterrupt = suppressInterrupt

        val channel = Channel<PcmBlock>(capacity = CHANNEL_CAPACITY)
        activeChannel = channel
        val clampedSpeed = SpeechSpeed.sanitize(speed)
        val ttsSpeed = clampedSpeed.coerceIn(0.5f, 2.0f)
        val trackSpeed = (clampedSpeed / ttsSpeed).coerceIn(0.5f, 2.5f)
        val maxUtteranceIdx = (fullText.length - 1).coerceAtLeast(0)
        val currentKey = buildUtteranceKey(segments)
        val cachedHit = takePrefetched(currentKey, clampedSpeed)

        // Producer: serves instant prefetched PCM on cache hit, or synthesizes clauses ahead of playback,
        // then rolls up to 2 upcoming utterances into memory while audio plays.
        activeSynthJob = synthScope.launch {
            var lastVoiceKey: Pair<String, Int>? = null
            var synthError: Throwable? = null
            try {
                if (cachedHit != null) {
                    for (block in cachedHit.blocks) {
                        if (isCancelled(token)) break
                        channel.send(block)
                    }
                } else {
                    for ((index, segment) in segments.withIndex()) {
                        if (isCancelled(token)) break
                        val normalized = TtsTextNormalizer.normalizeForNeuralTts(segment.text)
                        if (normalized.isEmpty()) continue
                        val synth = ensureSynthesizer(segment.voice)
                        if (isCancelled(token)) break
                        val sampleRate = synth.sampleRate
                        val voiceKey = segment.voice.id to segment.speakerId
                        if (lastVoiceKey != null && lastVoiceKey != voiceKey) {
                            val silenceFrames = (sampleRate * TURN_PAUSE_SECONDS).toInt().coerceAtLeast(1)
                            val silenceBlock = PcmBlock.Audio(FloatArray(silenceFrames), index - 1, sampleRate)
                            if (channel.trySend(silenceBlock).isFailure && !isCancelled(token)) {
                                channel.send(silenceBlock)
                            }
                        }
                        lastVoiceKey = voiceKey

                        val words = WORD_REGEX.findAll(segment.text).map { match ->
                            val start = (segment.rangeInUtterance.first + match.range.first).coerceIn(0, maxUtteranceIdx)
                            val end = (segment.rangeInUtterance.first + match.range.last).coerceIn(start, maxUtteranceIdx)
                            start..end
                        }.toList()

                        channel.send(
                            PcmBlock.SegmentStart(
                                segmentIndex = index,
                                sampleRate = sampleRate,
                                speakerName = segment.speakerName,
                                wordRanges = words,
                                voiceLabel = segment.voiceLabel ?: formatActiveVoiceLabel(segment.voice, segment.speakerId),
                            )
                        )
                        val maxClause = if (segment.voice.engineType == CustomVoiceEngineType.KOKORO) 160 else 220
                        val clauses = TtsTextNormalizer.splitIntoFastClauses(normalized, maxClauseLen = maxClause)
                        for (clause in clauses) {
                            if (isCancelled(token)) break
                            synth.synthesize(clause, ttsSpeed, segment.speakerId, languageCode) { samples ->
                                if (isCancelled(token)) return@synthesize false
                                if (samples.isNotEmpty()) {
                                    val copy = samples.copyOf()
                                    val sent = channel.trySend(PcmBlock.Audio(copy, index, sampleRate))
                                    if (sent.isFailure) {
                                        while (!isCancelled(token)) {
                                            val retry = channel.trySend(PcmBlock.Audio(copy, index, sampleRate))
                                            if (retry.isSuccess) break
                                            if (retry.isClosed) return@synthesize false
                                            try {
                                                Thread.sleep(6L)
                                            } catch (_: InterruptedException) {
                                                return@synthesize false
                                            }
                                        }
                                    }
                                }
                                !isCancelled(token)
                            }
                        }
                        if (!isCancelled(token)) {
                            channel.send(PcmBlock.SegmentEnd(segmentIndex = index, sampleRate = sampleRate))
                        }
                    }
                }
            } catch (t: Throwable) {
                if (t !is CancellationException) {
                    synthError = t
                }
            } finally {
                channel.close(synthError)
            }

            // Rolling lookahead: pre-synthesize up to 2 upcoming utterances while current audio plays!
            if (synthError == null && !isCancelled(token) && nextPrefetchList.isNotEmpty()) {
                for (nextPrefetchSegments in nextPrefetchList) {
                    if (isCancelled(token) || nextPrefetchSegments.isEmpty()) break
                    val prefetchKey = buildUtteranceKey(nextPrefetchSegments)
                    if (hasPrefetched(prefetchKey, clampedSpeed)) continue
                    val blocks = ArrayList<PcmBlock>()
                    var prevKey: Pair<String, Int>? = null
                    try {
                        for ((index, segment) in nextPrefetchSegments.withIndex()) {
                            if (isCancelled(token)) break
                            val normalized = TtsTextNormalizer.normalizeForNeuralTts(segment.text)
                            if (normalized.isEmpty()) continue
                            val synth = ensureSynthesizer(segment.voice)
                            if (isCancelled(token)) break
                            val sampleRate = synth.sampleRate
                            val vKey = segment.voice.id to segment.speakerId
                            if (prevKey != null && prevKey != vKey) {
                                val silenceFrames = (sampleRate * TURN_PAUSE_SECONDS).toInt().coerceAtLeast(1)
                                blocks += PcmBlock.Audio(FloatArray(silenceFrames), index - 1, sampleRate)
                            }
                            prevKey = vKey
                            val words = WORD_REGEX.findAll(segment.text).map { match ->
                                val s = segment.rangeInUtterance.first + match.range.first
                                val e = segment.rangeInUtterance.first + match.range.last
                                s..e
                            }.toList()
                            blocks += PcmBlock.SegmentStart(
                                segmentIndex = index,
                                sampleRate = sampleRate,
                                speakerName = segment.speakerName,
                                wordRanges = words,
                                voiceLabel = segment.voiceLabel ?: formatActiveVoiceLabel(segment.voice, segment.speakerId),
                            )
                            val maxClause = if (segment.voice.engineType == CustomVoiceEngineType.KOKORO) 160 else 220
                            for (clause in TtsTextNormalizer.splitIntoFastClauses(normalized, maxClauseLen = maxClause)) {
                                if (isCancelled(token)) break
                                synth.synthesize(clause, ttsSpeed, segment.speakerId, languageCode) { samples ->
                                    if (isCancelled(token)) return@synthesize false
                                    if (samples.isNotEmpty()) {
                                        blocks += PcmBlock.Audio(samples.copyOf(), index, sampleRate)
                                    }
                                    !isCancelled(token)
                                }
                            }
                            if (!isCancelled(token)) {
                                blocks += PcmBlock.SegmentEnd(index, sampleRate)
                            }
                        }
                        if (!isCancelled(token) && blocks.isNotEmpty()) {
                            putPrefetched(PrefetchedUtterance(prefetchKey, clampedSpeed, blocks))
                        }
                    } catch (_: Throwable) {
                        // Best-effort prefetch; never disrupt current utterance playback.
                    }
                }
            }
        }

        // Consumer: writes PCM frames to a single warm AudioTrack with live word-range and speaker tracking.
        activePlayJob = playScope.launch {
            var track: AudioTrack? = null
            var startedCallbackSent = false
            var succeeded = false
            var currentSampleRate = 0
            var headOrigin = 0L
            var totalFramesWritten = 0L
            var segmentStartFrames = 0L
            var segmentFramesWritten = 0L
            var segmentWords: List<IntRange> = emptyList()
            var lastWordIdx = -1
            var lastSpeaker: String? = null
            var lastVoiceLabel: String? = null
            var hasSpokenAny = false
            var trackPlaying = false
            var segmentAudioChunkCount = 0

            fun drainAndResetTrack() {
                val active = track ?: return
                if (totalFramesWritten > 0L && currentSampleRate > 0) {
                    val maxDrainMs = ((totalFramesWritten * 1000.0 / (currentSampleRate * trackSpeed)).roundToLong() + 1_500L)
                        .coerceAtMost(30_000L)
                    val deadline = SystemClock.elapsedRealtime() + maxDrainMs
                    while (!isCancelled(token) && SystemClock.elapsedRealtime() < deadline) {
                        val playedFrames = ((active.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headOrigin)
                            .coerceAtLeast(0L)
                        if (segmentWords.size > 1 && segmentFramesWritten > 0L) {
                            val segPlayed = (playedFrames - segmentStartFrames).coerceAtLeast(0L)
                            val ratio = (segPlayed.toFloat() / segmentFramesWritten.toFloat()).coerceIn(0f, 1f)
                            val idx = (ratio * (segmentWords.size - 1)).toInt().coerceIn(0, segmentWords.lastIndex)
                            if (idx > lastWordIdx) {
                                lastWordIdx = idx
                                if (emitCallbacks) jobListener?.onRange(requestId, segmentWords[idx])
                            }
                        }
                        if (playedFrames >= totalFramesWritten) break
                        Thread.sleep(10L)
                    }
                }
                if (emitCallbacks && segmentWords.isNotEmpty() && lastWordIdx < segmentWords.lastIndex && !isCancelled(token)) {
                    jobListener?.onRange(requestId, segmentWords.last())
                    lastWordIdx = segmentWords.lastIndex
                }
            }

            try {
                if (emitCallbacks && !isCancelled(token)) {
                    startedCallbackSent = true
                    jobListener?.onStart(requestId)
                }
                for (block in channel) {
                    if (isCancelled(token)) break
                    when (block) {
                        is PcmBlock.SegmentStart -> {
                            if (track == null || currentSampleRate != block.sampleRate) {
                                if (track != null) {
                                    if (trackPlaying) {
                                        drainAndResetTrack()
                                        runCatching { track?.pause() }
                                        trackPlaying = false
                                    }
                                }
                                currentSampleRate = block.sampleRate
                                track = obtainAudioTrack(currentSampleRate, trackSpeed, flushExisting = false)
                                activeTrack = track
                                // Pre-roll audio before calling play() so AudioFlinger never starts on an empty buffer.
                                trackPlaying = false
                                headOrigin = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                                totalFramesWritten = 0L
                            }
                            if (block.speakerName != lastSpeaker || block.voiceLabel != lastVoiceLabel || !hasSpokenAny) {
                                lastSpeaker = block.speakerName
                                lastVoiceLabel = block.voiceLabel
                                hasSpokenAny = true
                                onSpeakerChanged?.invoke(block.speakerName, block.voiceLabel)
                            }
                            segmentStartFrames = totalFramesWritten
                            segmentFramesWritten = 0L
                            segmentAudioChunkCount = 0
                            segmentWords = block.wordRanges
                            lastWordIdx = -1
                            if (segmentWords.isNotEmpty()) {
                                lastWordIdx = 0
                                if (emitCallbacks) jobListener?.onRange(requestId, segmentWords.first())
                            }
                        }
                        is PcmBlock.Audio -> {
                            val active = track ?: continue
                            val samples = PcmAudioConditioner.condition(
                                samples = block.samples,
                                sampleRate = block.sampleRate,
                                fadeIn = segmentAudioChunkCount == 0,
                                fadeOut = false,
                            )
                            segmentAudioChunkCount += 1
                            var offset = 0
                            if (!trackPlaying && samples.isNotEmpty() && !isCancelled(token)) {
                                // Write only a bounded pre-roll slice while paused to avoid WRITE_BLOCKING deadlock.
                                val preRollCount = minOf(samples.size, (reusableBufferFrames / 2).coerceAtLeast(1024))
                                val preWritten = active.write(
                                    samples, 0, preRollCount, AudioTrack.WRITE_BLOCKING,
                                )
                                if (preWritten > 0) {
                                    offset += preWritten
                                    totalFramesWritten += preWritten
                                    segmentFramesWritten += preWritten
                                    runCatching { active.play() }
                                    trackPlaying = true
                                }
                            }
                            while (offset < samples.size && !isCancelled(token)) {
                                val written = active.write(
                                    samples, offset, samples.size - offset, AudioTrack.WRITE_BLOCKING,
                                )
                                if (written <= 0) break
                                offset += written
                                totalFramesWritten += written
                                segmentFramesWritten += written
                            }
                            if (segmentWords.size > 1 && segmentFramesWritten > 0L) {
                                val playedFrames = ((active.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headOrigin)
                                    .coerceAtLeast(0L)
                                val segPlayed = (playedFrames - segmentStartFrames).coerceAtLeast(0L)
                                val ratio = (segPlayed.toFloat() / segmentFramesWritten.toFloat()).coerceIn(0f, 0.99f)
                                val idx = (ratio * segmentWords.size).toInt().coerceIn(0, segmentWords.lastIndex)
                                if (idx > lastWordIdx) {
                                    lastWordIdx = idx
                                    if (emitCallbacks) jobListener?.onRange(requestId, segmentWords[idx])
                                }
                            }
                        }
                        is PcmBlock.SegmentEnd -> {
                            if (emitCallbacks && segmentWords.isNotEmpty() && lastWordIdx < segmentWords.lastIndex && !isCancelled(token)) {
                                // Only advance immediately when the segment has already drained.
                                val active = track
                                val playedFrames = if (active != null) {
                                    ((active.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headOrigin).coerceAtLeast(0L)
                                } else totalFramesWritten
                                if (playedFrames >= totalFramesWritten) {
                                    lastWordIdx = segmentWords.lastIndex
                                    jobListener?.onRange(requestId, segmentWords.last())
                                }
                            }
                        }
                    }
                }

                if (!isCancelled(token) && trackPlaying) {
                    drainAndResetTrack()
                    // Pause cleanly between utterances so AudioFlinger never flags idle underrun restarts.
                    runCatching { track?.pause() }
                    trackPlaying = false
                }

                if (isCancelled(token)) {
                    if (emitCallbacks && startedCallbackSent && !suppressInterrupt.get()) {
                        jobListener?.onInterrupted(requestId)
                    }
                } else {
                    succeeded = true
                    if (emitCallbacks) jobListener?.onDone(requestId)
                }
            } catch (_: CancellationException) {
                if (emitCallbacks && startedCallbackSent && !suppressInterrupt.get()) {
                    jobListener?.onInterrupted(requestId)
                }
            } catch (_: Throwable) {
                if (!isCancelled(token)) {
                    releaseAudioTrack()
                    releaseSynthesizerOnSynthThread()
                    if (emitCallbacks) jobListener?.onError(requestId, AndroidTtsEngine.Error.Synthesis)
                }
            } finally {
                if (activeTrack === track) activeTrack = null
                if (isCancelled(token)) {
                    runCatching {
                        track?.pause()
                        track?.flush()
                    }
                }
                if (activeChannel === channel) activeChannel = null
                if (activeRequestId == requestId) activeRequestId = null
                if (activeCancelSuppressesInterrupt === suppressInterrupt) activeCancelSuppressesInterrupt = null
                onFinished?.invoke(succeeded)
            }
        }
    }

    fun stop() {
        stopInternal(emitInterrupted = true)
    }

    fun releaseModel() {
        stopInternal(emitInterrupted = false)
        playScope.launch { releaseAudioTrack() }
        synthScope.launch { releaseSynthesizer() }
    }

    fun close() {
        if (synthExecutor.isShutdown) return
        stopInternal(emitInterrupted = false)
        synthScope.cancel()
        playScope.cancel()
        playExecutor.execute { releaseAudioTrack() }
        synthExecutor.execute { releaseSynthesizer() }
        playExecutor.shutdown()
        synthExecutor.shutdown()
    }

    private fun obtainAudioTrack(
        sampleRate: Int,
        trackSpeed: Float,
        flushExisting: Boolean,
    ): AudioTrack {
        val existing = reusableTrack
        if (existing != null &&
            existing.state == AudioTrack.STATE_INITIALIZED &&
            reusableSampleRate == sampleRate
        ) {
            runCatching {
                if (flushExisting || existing.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    existing.pause()
                    existing.flush()
                }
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
        // Buffer ~1.0 s of 32-bit float mono PCM to absorb CPU synthesis jitter without underruns.
        val bufferBytes = maxOf(minBuffer * 4, sampleRate * 4)
        val created = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (abs(trackSpeed - 1.0f) > 0.01f) {
            runCatching { created.playbackParams = PlaybackParams().setSpeed(trackSpeed) }
        }
        reusableTrack = created
        reusableSampleRate = sampleRate
        reusableTrackSpeed = trackSpeed
        reusableBufferFrames = (bufferBytes / 4).coerceAtLeast(1024)
        return created
    }

    private fun releaseAudioTrack() {
        val track = reusableTrack ?: return
        reusableTrack = null
        reusableSampleRate = 0
        reusableTrackSpeed = 1.0f
        reusableBufferFrames = 0
        runCatching { track.release() }
    }

    private fun releaseSynthesizerOnSynthThread() {
        synthScope.launch { releaseSynthesizer() }
    }

    private fun stopInternal(emitInterrupted: Boolean, clearPrefetch: Boolean = true) {
        generation.incrementAndGet()
        cancelled.set(true)
        // Always suppress the async job's duplicate onInterrupted; stopInternal handles it synchronously below when requested.
        activeCancelSuppressesInterrupt?.set(true)
        if (clearPrefetch) clearPrefetchedCache()
        val pendingRequest = activeRequestId
        activeRequestId = null
        activeChannel?.close()
        activeChannel = null
        val track = activeTrack
        activeTrack = null
        runCatching {
            track?.pause()
            track?.flush()
        }
        activeSynthJob?.cancel()
        activeSynthJob = null
        activePlayJob?.cancel()
        activePlayJob = null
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
            val cores = Runtime.getRuntime().availableProcessors()
            // Cap threads to half the cores on big.LITTLE chips to avoid spilling onto slow efficiency cores.
            val threads = if (cores >= 6) (cores / 2).coerceIn(2, 4) else 2
            SherpaVoiceSynthesizer(
                OfflineTts(assetManager = null, config = spec.toOfflineTtsConfig(numThreads = threads)),
                engineType = voice.engineType,
            )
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

private data class UtteranceContext(
    val href: String,
    val fullText: String,
    val dropOffset: Int,
    val upcomingTexts: List<String> = emptyList(),
)

/**
 * Seamlessly routes Readium TTS synthesis between the active Android system TTS engine
 * and any user-installed offline custom TTS voice model, including multi-speaker neural
 * voice packs (Kokoro, Kitten, Supertonic, Piper), gapless lookahead buffering, and
 * Live Cast multi-character voice switching.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class HybridSpeechEngine(
    context: Context,
    private val androidEngine: SpeechEngine?,
    initialCustomVoice: CustomVoice?,
    initialCustomSpeakerId: Int = 0,
    initialLanguage: Locale,
    initialPreferences: AndroidTtsPreferences,
    sharedCustomBackend: CustomTtsBackend? = null,
) : SpeechEngine {
    private val appContext = context.applicationContext
    private val ownsCustomBackend = sharedCustomBackend == null
    private val customBackend = sharedCustomBackend ?: CustomTtsBackend(appContext)
    private val segmentScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private val segmentGeneration = AtomicLong(0L)

    @Volatile private var activeCustomVoice: CustomVoice? = initialCustomVoice
    @Volatile private var activeCustomSpeakerId: Int = initialCustomSpeakerId
    @Volatile private var activeSingleBackendIsCustom: Boolean = initialCustomVoice != null
    @Volatile private var installedCustomListener: TtsEngine.Listener<AndroidTtsEngine.Error>? = null
    @Volatile private var liveCastRouter: LiveCastRouter? = null
    @Volatile private var customVoicesSnapshot: Map<String, CustomVoice> = emptyMap()
    @Volatile private var nextUtteranceContext: UtteranceContext? = null
    @Volatile private var downstreamListener: TtsEngine.Listener<AndroidTtsEngine.Error>? = null
    @Volatile private var activeSegmentJob: Job? = null
    @Volatile private var activeMultiSegmentActive: Boolean = false
    @Volatile private var multiSegmentAndroidCallback: CompletableDeferred<Boolean>? = null
    @Volatile private var multiSegmentAndroidRangeOffset: Int = 0
    @Volatile private var multiSegmentRequestId: TtsEngine.RequestId? = null
    @Volatile private var lastNarratorSystemVoice: String? = null
    @Volatile private var lastNarratorPitch: Double = initialPreferences.pitch ?: 1.0

    var onActiveSpeakerChanged: ((String?, String?) -> Unit)? = null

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

    fun setCustomVoice(voice: CustomVoice?, speakerId: Int = 0) {
        if (voice?.id == activeCustomVoice?.id && speakerId == activeCustomSpeakerId) return
        stop()
        activeCustomVoice = voice
        activeCustomSpeakerId = speakerId
        if (voice != null) {
            customBackend.warmUp(voice)
        } else if (liveCastRouter == null) {
            customBackend.releaseModel()
        }
    }

    fun warmUpIfCustom() {
        activeCustomVoice?.let { customBackend.warmUp(it) }
    }

    fun setLiveCastRouter(
        router: LiveCastRouter?,
        customVoices: List<CustomVoice> = emptyList(),
    ) {
        liveCastRouter = router
        customVoicesSnapshot = if (router != null) {
            customVoices.associateBy { it.id }
        } else emptyMap()
        if (router == null) {
            onActiveSpeakerChanged?.invoke(null, null)
        }
    }

    fun setNextUtteranceContext(
        href: String,
        fullText: String,
        dropOffset: Int,
        upcomingTexts: List<String> = emptyList(),
    ) {
        nextUtteranceContext = UtteranceContext(href, fullText, dropOffset, upcomingTexts)
    }

    fun isUsingCustomVoice(): Boolean = activeCustomVoice != null

    fun currentCustomVoiceId(): String? = activeCustomVoice?.id

    fun currentCustomSpeakerId(): Int = activeCustomSpeakerId

    override fun submitPreferences(preferences: AndroidTtsPreferences) {
        androidEngine?.submitPreferences(preferences)
        lastNarratorPitch = preferences.pitch ?: lastNarratorPitch
        preferences.voices?.values?.firstOrNull()?.value?.let { lastNarratorSystemVoice = it }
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
                    if (activeMultiSegmentActive) return
                    if (!activeSingleBackendIsCustom) target.onStart(requestId)
                }

                override fun onRange(requestId: TtsEngine.RequestId, range: IntRange) {
                    if (activeMultiSegmentActive) {
                        val req = multiSegmentRequestId ?: return
                        val offset = multiSegmentAndroidRangeOffset
                        target.onRange(req, (range.first + offset)..(range.last + offset))
                        return
                    }
                    if (!activeSingleBackendIsCustom) target.onRange(requestId, range)
                }

                override fun onInterrupted(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) {
                        multiSegmentAndroidCallback?.complete(false)
                        return
                    }
                    if (!activeSingleBackendIsCustom) target.onInterrupted(requestId)
                }

                override fun onFlushed(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) {
                        multiSegmentAndroidCallback?.complete(false)
                        return
                    }
                    if (!activeSingleBackendIsCustom) target.onFlushed(requestId)
                }

                override fun onDone(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) {
                        multiSegmentAndroidCallback?.complete(true)
                        return
                    }
                    if (!activeSingleBackendIsCustom) target.onDone(requestId)
                }

                override fun onError(requestId: TtsEngine.RequestId, error: AndroidTtsEngine.Error) {
                    if (activeMultiSegmentActive) {
                        multiSegmentAndroidCallback?.complete(false)
                        return
                    }
                    if (!activeSingleBackendIsCustom) target.onError(requestId, error)
                }
            }
        })
        val customListener = listener?.let { target ->
            object : TtsEngine.Listener<AndroidTtsEngine.Error> {
                override fun onStart(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) return
                    if (activeSingleBackendIsCustom) target.onStart(requestId)
                }

                override fun onRange(requestId: TtsEngine.RequestId, range: IntRange) {
                    if (activeMultiSegmentActive) return
                    if (activeSingleBackendIsCustom) target.onRange(requestId, range)
                }

                override fun onInterrupted(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) return
                    if (activeSingleBackendIsCustom) target.onInterrupted(requestId)
                }

                override fun onFlushed(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) return
                    if (activeSingleBackendIsCustom) target.onFlushed(requestId)
                }

                override fun onDone(requestId: TtsEngine.RequestId) {
                    if (activeMultiSegmentActive) return
                    if (activeSingleBackendIsCustom) target.onDone(requestId)
                }

                override fun onError(requestId: TtsEngine.RequestId, error: AndroidTtsEngine.Error) {
                    if (activeMultiSegmentActive) return
                    if (activeSingleBackendIsCustom) target.onError(requestId, error)
                }
            }
        }
        installedCustomListener = customListener
        customBackend.setListener(customListener)
    }

    override fun speak(requestId: TtsEngine.RequestId, text: String, language: Language?) {
        val ctx = nextUtteranceContext
        nextUtteranceContext = null
        val router = liveCastRouter
        val custom = activeCustomVoice
        val speed = mutableSettings.value.speed.toFloat()
        val langCode = (language?.locale?.language ?: mutableSettings.value.language.locale.language).ifBlank { "en" }

        fun buildPrefetchSegments(
            href: String,
            nextText: String?,
            narratorSysVoice: String?,
            availableSysIds: Set<String>,
        ): List<CustomSpeechSegment>? {
            val trimmed = nextText?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            if (router != null) {
                val peeked = router.peekRoute(
                    href = href,
                    fullText = trimmed,
                    spokenText = trimmed,
                    dropOffset = 0,
                    narratorCustom = custom,
                    narratorSpeakerId = activeCustomSpeakerId,
                    customVoicesById = customVoicesSnapshot,
                    narratorSystemVoice = narratorSysVoice,
                    availableSystemVoiceIds = availableSysIds,
                    basePitch = lastNarratorPitch,
                )
                return if (peeked.isNotEmpty() && peeked.all { it.customVoice != null }) {
                    peeked.map { seg ->
                        CustomSpeechSegment(
                            text = seg.text,
                            rangeInUtterance = seg.rangeInUtterance,
                            speakerName = seg.speakerName,
                            voice = requireNotNull(seg.customVoice),
                            speakerId = seg.customSpeakerId,
                            voiceLabel = formatActiveVoiceLabel(seg.customVoice, seg.customSpeakerId),
                        )
                    }
                } else null
            }
            return custom?.let {
                listOf(
                    CustomSpeechSegment(
                        text = trimmed,
                        rangeInUtterance = 0..trimmed.lastIndex,
                        speakerName = null,
                        voice = it,
                        speakerId = activeCustomSpeakerId,
                        voiceLabel = formatActiveVoiceLabel(it, activeCustomSpeakerId),
                    )
                )
            }
        }

        if (router != null) {
            val href = ctx?.href.orEmpty()
            val fullText = ctx?.fullText ?: text
            val dropOffset = ctx?.dropOffset ?: 0
            val narratorSysVoice = lastNarratorSystemVoice
                ?: mutableSettings.value.voices.values.firstOrNull()?.value
            val availableSysIds = androidEngine?.voices.orEmpty()
                .filter { !it.requiresNetwork }
                .mapTo(HashSet()) { it.id.value }
            val routed = router.route(
                href = href,
                fullText = fullText,
                spokenText = text,
                dropOffset = dropOffset,
                narratorCustom = custom,
                narratorSpeakerId = activeCustomSpeakerId,
                customVoicesById = customVoicesSnapshot,
                narratorSystemVoice = narratorSysVoice,
                availableSystemVoiceIds = availableSysIds,
                basePitch = lastNarratorPitch,
            )

            val allCustom = routed.isNotEmpty() && routed.all { it.customVoice != null }
            val isTrivialNarrator = routed.size <= 1 && routed.firstOrNull()?.speakerName == null &&
                routed.firstOrNull()?.customVoice?.id == custom?.id &&
                (routed.firstOrNull()?.customSpeakerId ?: 0) == activeCustomSpeakerId

            if (!isTrivialNarrator && allCustom) {
                activeMultiSegmentActive = false
                activeSingleBackendIsCustom = true
                val customSegments = routed.map { seg ->
                    CustomSpeechSegment(
                        text = seg.text,
                        rangeInUtterance = seg.rangeInUtterance,
                        speakerName = seg.speakerName,
                        voice = requireNotNull(seg.customVoice),
                        speakerId = seg.customSpeakerId,
                        voiceLabel = formatActiveVoiceLabel(seg.customVoice, seg.customSpeakerId),
                    )
                }
                val prefetchNext = ctx?.upcomingTexts.orEmpty().mapNotNull {
                    buildPrefetchSegments(href, it, narratorSysVoice, availableSysIds)
                }
                customBackend.speakSegments(
                    requestId = requestId,
                    fullText = text,
                    segments = customSegments,
                    speed = speed,
                    languageCode = langCode,
                    emitCallbacks = true,
                    nextPrefetchList = prefetchNext,
                    onSpeakerChanged = { speaker, vLabel -> onActiveSpeakerChanged?.invoke(speaker, vLabel) },
                )
                return
            } else if (!isTrivialNarrator && routed.isNotEmpty()) {
                playMixedSegments(requestId, text, routed, language, speed)
                return
            }
        }

        // Fast path: single narrator voice without segment splitting.
        activeMultiSegmentActive = false
        if (custom != null) {
            activeSingleBackendIsCustom = true
            onActiveSpeakerChanged?.invoke(null, formatActiveVoiceLabel(custom, activeCustomSpeakerId))
            val prefetchNext = ctx?.upcomingTexts.orEmpty().mapNotNull {
                buildPrefetchSegments(
                    href = ctx?.href.orEmpty(),
                    nextText = it,
                    narratorSysVoice = lastNarratorSystemVoice,
                    availableSysIds = emptySet(),
                )
            }
            customBackend.speak(
                requestId = requestId,
                text = text,
                voice = custom,
                speed = speed,
                speakerId = activeCustomSpeakerId,
                languageCode = langCode,
                nextPrefetchList = prefetchNext,
                onSpeakerChanged = { speaker, vLabel -> onActiveSpeakerChanged?.invoke(speaker, vLabel) },
            )
        } else if (androidEngine != null) {
            activeSingleBackendIsCustom = false
            onActiveSpeakerChanged?.invoke(null, formatActiveVoiceLabel(null, 0, lastNarratorSystemVoice))
            androidEngine.speak(requestId, text, language)
        } else {
            downstreamListener?.onError(requestId, AndroidTtsEngine.Error.Unknown)
        }
    }

    private fun playMixedSegments(
        requestId: TtsEngine.RequestId,
        fullText: String,
        segments: List<RoutedSpeechSegment>,
        language: Language?,
        speed: Float,
    ) {
        cancelMixedSegments()
        val token = segmentGeneration.incrementAndGet()
        val originalSettings = mutableSettings.value
        val originalVoiceMap = originalSettings.voices
        val originalPitch = lastNarratorPitch
        activeMultiSegmentActive = true
        multiSegmentRequestId = requestId

        activeSegmentJob = segmentScope.launch {
            val target = downstreamListener
            var allOk = true
            try {
                target?.onStart(requestId)
                for (segment in segments) {
                    if (segmentGeneration.get() != token) {
                        allOk = false
                        break
                    }
                    val trimmed = segment.text.trim()
                    if (trimmed.isEmpty()) continue
                    onActiveSpeakerChanged?.invoke(
                        segment.speakerName,
                        formatActiveVoiceLabel(segment.customVoice, segment.customSpeakerId, segment.systemVoiceId),
                    )
                    val customVoice = segment.customVoice
                    if (customVoice != null) {
                        val done = CompletableDeferred<Boolean>()
                        customBackend.speak(
                            requestId = requestId,
                            text = segment.text,
                            voice = customVoice,
                            speed = speed,
                            speakerId = segment.customSpeakerId,
                            emitCallbacks = false,
                            onSpeakerChanged = null,
                            onFinished = { ok -> done.complete(ok) },
                        )
                        val startIdx = segment.rangeInUtterance.first.coerceIn(0, (fullText.length - 1).coerceAtLeast(0))
                        target?.onRange(requestId, startIdx..startIdx)
                        if (!done.await()) {
                            allOk = false
                            break
                        }
                    } else if (androidEngine != null) {
                        val voiceObj = segment.systemVoiceId?.let { id ->
                            androidEngine.voices.firstOrNull { it.id.value == id && !it.requiresNetwork }
                        }
                        val nextVoices = voiceObj?.let { mapOf(Language(it.language.locale.language) to it.id) }
                            ?: originalVoiceMap
                        androidEngine.submitPreferences(
                            AndroidTtsPreferences(
                                speed = speed.toDouble(),
                                pitch = segment.pitch.coerceIn(0.6, 1.5),
                                voices = nextVoices,
                            )
                        )
                        multiSegmentAndroidRangeOffset = segment.rangeInUtterance.first
                        val done = CompletableDeferred<Boolean>()
                        multiSegmentAndroidCallback = done
                        androidEngine.speak(TtsEngine.RequestId("${requestId.value}_seg"), segment.text, voiceObj?.language ?: language)
                        val ok = done.await()
                        multiSegmentAndroidCallback = null
                        if (!ok) {
                            allOk = false
                            break
                        }
                    }
                }
            } catch (_: CancellationException) {
                allOk = false
            } finally {
                multiSegmentAndroidCallback = null
                multiSegmentAndroidRangeOffset = 0
                multiSegmentRequestId = null
                activeMultiSegmentActive = false
                androidEngine?.submitPreferences(
                    AndroidTtsPreferences(
                        speed = speed.toDouble(),
                        pitch = originalPitch,
                        voices = originalVoiceMap,
                    )
                )
                if (segmentGeneration.get() == token) {
                    if (allOk) target?.onDone(requestId)
                    else target?.onInterrupted(requestId)
                }
            }
        }
    }

    private fun cancelMixedSegments() {
        segmentGeneration.incrementAndGet()
        multiSegmentAndroidCallback?.complete(false)
        multiSegmentAndroidCallback = null
        activeMultiSegmentActive = false
        activeSegmentJob?.cancel()
        activeSegmentJob = null
    }

    override fun stop() {
        cancelMixedSegments()
        customBackend.stop()
        androidEngine?.stop()
        onActiveSpeakerChanged?.invoke(null, null)
    }

    override fun close() {
        cancelMixedSegments()
        segmentScope.cancel()
        if (ownsCustomBackend) {
            customBackend.close()
        } else {
            customBackend.detachListener(installedCustomListener)
        }
        installedCustomListener = null
        androidEngine?.close()
        onActiveSpeakerChanged?.invoke(null, null)
    }
}
