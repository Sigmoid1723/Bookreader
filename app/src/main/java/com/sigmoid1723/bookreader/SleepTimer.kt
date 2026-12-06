package com.sigmoid1723.bookreader

import android.text.format.DateUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
