package com.sigmoid1723.bookreader

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.text.format.DateUtils
import kotlin.coroutines.coroutineContext
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.readium.navigator.media.tts.TtsEngine
import org.readium.navigator.media.tts.TtsEngine.RequestId
import org.readium.navigator.media.tts.android.AndroidTtsEngine
import org.readium.navigator.media.tts.android.AndroidTtsPreferences
import org.readium.navigator.media.tts.android.AndroidTtsSettings
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Url

internal enum class SleepTimer(val label: String, val minutes: Int = 0) {
    OFF("Off"),
    FIFTEEN("15 minutes", 15),
    THIRTY("30 minutes", 30),
    SIXTY("60 minutes", 60),
    CHAPTER("End of chapter"),
}

internal object ReadAloudPrefs {
    const val SLEEP_FADE_OUT = "sleep_fade_out"
    const val SMART_RESUME = "smart_resume"
    const val CLARA_PROMPT_DISMISSED = "clara_prompt_dismissed"
    const val DEFAULT_NARRATOR_VOICE = "default_narrator_voice"

    fun pausedAtKey(bookId: String) = "paused_at_$bookId"
    fun listeningSectionKey(bookId: String) = "listening_section_$bookId"
    fun readingSectionKey(bookId: String) = "reading_section_$bookId"
    fun liveCastEnabledKey(bookId: String) = "live_cast_enabled_$bookId"
    fun liveCastScannedKey(bookId: String) = "live_cast_scanned_$bookId"

    internal fun resolveNarratorPreference(perBookPref: String?, defaultPref: String?): String? =
        perBookPref?.takeIf { it.isNotBlank() } ?: defaultPref?.takeIf { it.isNotBlank() }

    fun isClaraPromptDismissed(context: Context): Boolean =
        ReadAloudService.settings(context).getBoolean(CLARA_PROMPT_DISMISSED, false)

    fun setClaraPromptDismissed(context: Context, dismissed: Boolean) {
        ReadAloudService.settings(context).edit().putBoolean(CLARA_PROMPT_DISMISSED, dismissed).apply()
    }

    fun getDefaultNarratorVoice(context: Context): String? =
        ReadAloudService.settings(context).getString(DEFAULT_NARRATOR_VOICE, null)?.takeIf { it.isNotBlank() }

    fun setDefaultNarratorVoice(context: Context, preference: String?) {
        val prefs = ReadAloudService.settings(context)
        val normalized = preference?.takeIf { it.isNotBlank() }
        prefs.edit().apply {
            if (normalized != null) putString(DEFAULT_NARRATOR_VOICE, normalized)
            else remove(DEFAULT_NARRATOR_VOICE)
        }.apply()
    }

    fun effectiveNarratorVoice(context: Context, bookId: String): String? =
        resolveNarratorPreference(
            ReadAloudService.settings(context).getString(speechVoiceKey(bookId), null),
            getDefaultNarratorVoice(context),
        )

    fun isLiveCastEnabled(context: Context, bookId: String): Boolean =
        ReadAloudService.settings(context).getBoolean(liveCastEnabledKey(bookId), false)

    fun setLiveCastEnabled(context: Context, bookId: String, enabled: Boolean) {
        ReadAloudService.settings(context).edit().putBoolean(liveCastEnabledKey(bookId), enabled).apply()
    }

    fun isLiveCastScanned(context: Context, bookId: String): Boolean =
        ReadAloudService.settings(context).getBoolean(liveCastScannedKey(bookId), false)

    fun setLiveCastScanned(context: Context, bookId: String, scanned: Boolean) {
        ReadAloudService.settings(context).edit().putBoolean(liveCastScannedKey(bookId), scanned).apply()
    }

    fun isSleepFadeOutEnabled(context: Context): Boolean =
        ReadAloudService.settings(context).getBoolean(SLEEP_FADE_OUT, true)

    fun setSleepFadeOutEnabled(context: Context, enabled: Boolean) {
        ReadAloudService.settings(context).edit().putBoolean(SLEEP_FADE_OUT, enabled).apply()
    }

    fun isSmartResumeEnabled(context: Context): Boolean =
        ReadAloudService.settings(context).getBoolean(SMART_RESUME, false)

    fun setSmartResumeEnabled(context: Context, enabled: Boolean) {
        ReadAloudService.settings(context).edit().putBoolean(SMART_RESUME, enabled).apply()
    }

    fun getListeningSection(context: Context, bookId: String): String? =
        ReadAloudService.settings(context).getString(listeningSectionKey(bookId), null)?.takeIf { it.isNotBlank() }

    fun setListeningSection(context: Context, bookId: String, label: String?) {
        setSection(context, listeningSectionKey(bookId), label)
    }

    fun getReadingSection(context: Context, bookId: String): String? =
        ReadAloudService.settings(context).getString(readingSectionKey(bookId), null)?.takeIf { it.isNotBlank() }

    fun setReadingSection(context: Context, bookId: String, label: String?) {
        setSection(context, readingSectionKey(bookId), label)
    }

    private fun setSection(context: Context, key: String, label: String?) {
        val prefs = ReadAloudService.settings(context)
        val normalized = label?.trim()?.takeIf { it.isNotEmpty() }
        val existing = prefs.getString(key, null)
        if (normalized == null) {
            if (existing != null) prefs.edit().remove(key).apply()
        } else if (existing != normalized) {
            prefs.edit().putString(key, normalized).apply()
        }
    }
}

internal interface StreamVolumeControl {
    val minVolume: Int
    val maxVolume: Int
    val isVolumeFixed: Boolean
    fun getVolume(): Int
    fun setVolume(volume: Int): Boolean
}

internal class AudioManagerStreamVolumeControl(private val audioManager: AudioManager) : StreamVolumeControl {
    override val minVolume: Int
        get() = if (Build.VERSION.SDK_INT >= 28) audioManager.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0

    override val maxVolume: Int
        get() = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    override val isVolumeFixed: Boolean
        get() = audioManager.isVolumeFixed

    override fun getVolume(): Int = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

    override fun setVolume(volume: Int): Boolean {
        if (isVolumeFixed) return false
        return try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, volume.coerceIn(minVolume, maxVolume), 0)
            true
        } catch (_: SecurityException) {
            false
        }
    }
}

/** Smoothly lowers media stream volume near the end of a timed sleep timer and restores it afterward. */
internal class SleepTimerVolumeFader(
    private val volumeControl: StreamVolumeControl,
    private val scope: CoroutineScope,
) {
    private var originalVolume: Int? = null
    private var lastAppliedVolume: Int? = null
    private var activeFadeSpanMs: Long? = null
    private var manualOverride = false
    private var pendingRestore: Job? = null

    fun applyFade(remainingMs: Long): Boolean {
        pendingRestore?.cancel()
        pendingRestore = null
        if (manualOverride || volumeControl.isVolumeFixed || remainingMs < 0L) return false

        val minVolume = volumeControl.minVolume
        val current = volumeControl.getVolume()
        val start = originalVolume
        if (start == null) {
            if (current <= minVolume) return false
            originalVolume = current
            lastAppliedVolume = current
            activeFadeSpanMs = remainingMs.coerceAtLeast(1L)
        } else if (current != lastAppliedVolume) {
            manualOverride = true
            clearRecordedState()
            return false
        }

        val target = targetVolumeFor(
            startVolume = originalVolume ?: return false,
            minVolume = minVolume,
            remainingMs = remainingMs,
            fadeDurationMs = activeFadeSpanMs ?: return false,
        )
        if (target != lastAppliedVolume) {
            volumeControl.setVolume(target)
            lastAppliedVolume = volumeControl.getVolume()
        }
        return true
    }

    fun restoreImmediately() {
        pendingRestore?.cancel()
        pendingRestore = null
        manualOverride = false
        val saved = originalVolume
        val applied = lastAppliedVolume
        clearRecordedState()
        if (saved != null && (applied == null || volumeControl.getVolume() == applied)) {
            volumeControl.setVolume(saved)
        }
    }

    fun restoreAfterPause(delayMs: Long = VOLUME_RESTORE_DELAY_MS, onFinished: () -> Unit = {}) {
        val saved = originalVolume
        if (saved == null) {
            manualOverride = false
            onFinished()
            return
        }
        pendingRestore?.cancel()
        pendingRestore = scope.launch {
            try {
                if (delayMs > 0L) delay(delayMs)
                val applied = lastAppliedVolume
                if (originalVolume == saved && (applied == null || volumeControl.getVolume() == applied)) {
                    volumeControl.setVolume(saved)
                }
                clearRecordedState()
                manualOverride = false
            } finally {
                if (pendingRestore === coroutineContext[Job]) pendingRestore = null
                onFinished()
            }
        }
    }

    fun resetSession() {
        restoreImmediately()
    }

    private fun clearRecordedState() {
        originalVolume = null
        lastAppliedVolume = null
        activeFadeSpanMs = null
    }

    companion object {
        const val DEFAULT_FADE_DURATION_MS = 15_000L
        const val FADE_STEP_INTERVAL_MS = 250L
        const val VOLUME_RESTORE_DELAY_MS = 250L

        fun effectiveFadeDurationMs(totalDurationMs: Long, requestedFadeMs: Long): Long {
            if (totalDurationMs <= 0L || requestedFadeMs <= 0L) return 0L
            return minOf(requestedFadeMs, totalDurationMs / 2L)
        }

        fun targetVolumeFor(startVolume: Int, minVolume: Int, remainingMs: Long, fadeDurationMs: Long): Int {
            if (startVolume <= minVolume) return startVolume
            if (fadeDurationMs <= 0L || remainingMs <= 0L) return minVolume
            val fraction = remainingMs.coerceIn(0L, fadeDurationMs).toDouble() / fadeDurationMs.toDouble()
            return (minVolume + ((startVolume - minVolume) * fraction).roundToInt())
                .coerceIn(minVolume, startVolume)
        }
    }
}

internal fun formatSleepTimerCountdown(remainingMs: Long): String {
    val seconds = ((remainingMs + 999L) / 1000L).coerceAtLeast(0L)
    return DateUtils.formatElapsedTime(seconds)
}

@OptIn(ExperimentalReadiumApi::class)
internal class SpeechChapters(publication: Publication) {
    private val resources = publication.readingOrder.map { it.url() }
    private val chapters = contents(publication.tableOfContents).zipWithNext().mapNotNull { (start, end) ->
        if ('#' in start.toString() || '#' in end.toString()) return@mapNotNull null
        val first = indexOf(start)
        val next = indexOf(end)
        if (first >= 0 && next > first) first until next else null
    }

    fun indexOf(href: Url) = resources.indexOfFirst { it.isEquivalent(href) }
    fun chapterAt(href: Url) = indexOf(href).let { index -> chapters.firstOrNull { index in it } }

    private fun contents(links: List<Link>): List<Url> = links.flatMap {
        listOf(it.url()) + contents(it.children)
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal typealias SpeechEngine =
    TtsEngine<AndroidTtsSettings, AndroidTtsPreferences, AndroidTtsEngine.Error, AndroidTtsEngine.Voice>

/** Checks the timer before sending an utterance and translates word ranges after resuming mid-utterance. */
@OptIn(ExperimentalReadiumApi::class)
internal class SleepTimerSpeechEngine(
    private val engine: SpeechEngine,
    private val scope: CoroutineScope,
    private val prepare: (String) -> Int?,
) : SpeechEngine by engine {
    private var pending: Job? = null
    @Volatile private var shifted: Pair<RequestId, Int>? = null

    override fun speak(requestId: RequestId, text: String, language: Language?) {
        // Readium publishes the new utterance before requesting speech. Let its location flow update first.
        pending?.cancel()
        pending = scope.launch {
            val offset = prepare(text) ?: return@launch
            shifted = requestId to offset
            engine.speak(requestId, text.drop(offset), language)
        }
    }

    override fun stop() {
        pending?.cancel()
        engine.stop()
    }

    override fun close() {
        pending?.cancel()
        engine.close()
    }

    override fun setListener(listener: TtsEngine.Listener<AndroidTtsEngine.Error>?) {
        engine.setListener(listener?.let { downstream ->
            object : TtsEngine.Listener<AndroidTtsEngine.Error> by downstream {
                override fun onRange(requestId: RequestId, range: IntRange) {
                    val offset = shifted?.takeIf { it.first == requestId }?.second ?: 0
                    downstream.onRange(requestId, (range.first + offset)..(range.last + offset))
                }
            }
        })
    }
}
