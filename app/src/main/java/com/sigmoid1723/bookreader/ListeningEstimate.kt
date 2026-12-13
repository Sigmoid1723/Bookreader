package com.sigmoid1723.bookreader

import android.content.Context
import android.util.LruCache
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import kotlin.math.roundToLong

/** Spoken-text length per reading-order resource for book-completion time estimates. */
internal class BookReadingLength(val sectionUnits: DoubleArray) {
    val prefixUnits = DoubleArray(sectionUnits.size + 1).apply {
        for (i in sectionUnits.indices) this[i + 1] = this[i] + sectionUnits[i]
    }
    val totalUnits: Double get() = prefixUnits.last()

    // Find the first section ending at or after the target, including empty sections at boundaries.
    fun sectionForUnits(target: Double): Int {
        var low = 0
        var high = sectionUnits.lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (prefixUnits[mid + 1] >= target) high = mid else low = mid + 1
        }
        return low
    }

    fun completedUnits(sectionIndex: Int, sectionProgression: Double, extraUnits: Double = 0.0): Double {
        if (sectionIndex !in sectionUnits.indices) return 0.0
        val start = prefixUnits[sectionIndex]
        val end = prefixUnits[sectionIndex + 1]
        val within = sectionUnits[sectionIndex] * sectionProgression.coerceIn(0.0, 1.0) + extraUnits.coerceAtLeast(0.0)
        return (start + within).coerceIn(start, end)
    }
}

/** Smoothly adapts the 1× baseline speaking rate to the active voice and language without jitter. */
internal class SpeechRateTracker(
    private val priorRate: Double = ListeningEstimate.DEFAULT_UNITS_PER_SECOND,
    private val priorSeconds: Double = 90.0,
) {
    private var observedUnits = 0.0
    private var observedBaseSeconds = 0.0

    val baseUnitsPerSecond: Double
        get() = ((priorRate * priorSeconds + observedUnits) / (priorSeconds + observedBaseSeconds))
            .coerceIn(10.0, 24.0)

    fun record(units: Double, elapsedMs: Long, speed: Double) {
        if (units < 25.0 || elapsedMs < 500L || speed <= 0.0) return
        val baseSeconds = (elapsedMs / 1000.0) * speed
        val sampleRate = units / baseSeconds
        if (sampleRate !in 6.0..35.0) return
        observedUnits += units
        observedBaseSeconds += baseSeconds
    }

    fun estimatedSeconds(units: Double, speed: Double): Long {
        if (units <= 0.0) return 0L
        val effectiveRate = baseUnitsPerSecond * speed.coerceAtLeast(0.25)
        return (units / effectiveRate).roundToLong().coerceAtLeast(0L)
    }

    fun estimatedMillis(units: Double, speed: Double): Long {
        if (units <= 0.0) return 0L
        val effectiveRate = baseUnitsPerSecond * speed.coerceAtLeast(0.25)
        return ((units / effectiveRate) * 1000.0).roundToLong().coerceAtLeast(0L)
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal object ListeningEstimate {
    const val DEFAULT_UNITS_PER_SECOND = 15.5
    private val cache = LruCache<String, BookReadingLength>(32)
    private val measurements = Array(32) { Mutex() }
    private val inlineTags = setOf(
        "a", "abbr", "b", "bdi", "bdo", "cite", "code", "data", "del", "dfn", "em", "font",
        "i", "ins", "kbd", "mark", "q", "ruby", "rt", "rp", "s", "samp", "small", "span",
        "strong", "sub", "sup", "time", "u", "var", "wbr",
    )
    private val skippedTags = setOf("head", "script", "style", "title", "svg", "noscript")

    // The reader and narration service can request the same full-book scan concurrently.
    private suspend fun measureOnce(
        context: Context,
        book: Book,
        sections: Int?,
        scan: suspend () -> DoubleArray?,
    ): BookReadingLength? {
        val key = "${book.format}-${book.id}"
        cache.get(key)?.let { return it }
        return measurements[key.hashCode() and (measurements.size - 1)].withLock {
            cache.get(key)?.let { return@withLock it }
            withContext(Dispatchers.IO) {
                val file = File(context.cacheDir, "length-v1-$key")
                val saved = readLengths(file, sections)
                val lengths = saved ?: scan() ?: return@withContext null
                currentCoroutineContext().ensureActive()
                if (saved == null) writeLengths(file, lengths)
                BookReadingLength(lengths).also { cache.put(key, it) }
            }
        }
    }

    // Imports are content-addressed. Store only the number and length of sections, never text.
    private fun readLengths(file: File, sections: Int?): DoubleArray? {
        val size = file.length()
        if (size !in 12L..MAX_CACHE_BYTES || (size - 4) % 8L != 0L) return null
        val count = ((size - 4) / 8).toInt()
        if (sections != null && count != sections) return null
        return try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != count) return null
                DoubleArray(count) {
                    input.readDouble().takeIf { it.isFinite() && it >= 0.0 } ?: return null
                }
            }
        } catch (_: IOException) {
            null
        }
    }

    private const val MAX_CACHE_BYTES = 1024L * 1024

    private fun writeLengths(file: File, lengths: DoubleArray) {
        if (4 + lengths.size * 8L > MAX_CACHE_BYTES) return
        try {
            val temp = File.createTempFile("length-", ".tmp", file.parentFile)
            try {
                DataOutputStream(temp.outputStream().buffered()).use { out ->
                    out.writeInt(lengths.size)
                    for (value in lengths) out.writeDouble(value)
                }
                temp.renameTo(file)
            } finally {
                temp.delete()
            }
        } catch (_: IOException) {
            // The in-memory estimate is still usable when the cache is full.
        }
    }

    suspend fun measurePdf(
        context: Context,
        library: Library,
        book: Book,
    ): BookReadingLength? = measureOnce(context, book, sections = null) {
        try {
            PdfSpeech.embeddedPageLengths(context, library.file(book))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun measure(
        context: Context,
        library: Library,
        book: Book,
        publication: Publication,
    ): BookReadingLength? {
        if (book.format == "PDF") return measurePdf(context, library, book)
        val spine = publication.readingOrder
        return measureOnce(context, book, spine.size) {
            DoubleArray(spine.size) { index ->
                currentCoroutineContext().ensureActive()
                val resource = publication.get(spine[index]) ?: return@DoubleArray 0.0
                try {
                    val bytes = resource.read().getOrNull() ?: return@DoubleArray 0.0
                    countHtmlUnits(bytes.decodeToString())
                } finally {
                    resource.close()
                }
            }
        }
    }

    fun countTextUnits(text: CharSequence): Double {
        var units = 0.0
        var inSpace = true
        for (i in 0 until text.length) {
            val c = text[i]
            if (c.isWhitespace()) {
                if (!inSpace) {
                    units += 1.0
                    inSpace = true
                }
            } else {
                units += charWeight(c)
                inSpace = false
            }
        }
        return if (inSpace && units > 0.0) (units - 1.0).coerceAtLeast(0.0) else units
    }

    fun countHtmlUnits(html: String): Double {
        var units = 0.0
        var inSpace = true
        var skipUntilTag: String? = null
        var i = 0
        val length = html.length
        while (i < length) {
            val c = html[i]
            if (c == '<') {
                if (html.startsWith("<!--", i)) {
                    val end = html.indexOf("-->", i + 4)
                    i = if (end < 0) length else end + 3
                    continue
                }
                val close = html.indexOf('>', i + 1)
                if (close < 0) break
                val raw = html.substring(i + 1, close).trim()
                val closing = raw.startsWith('/')
                val selfClosing = !closing && raw.endsWith('/')
                val nameStart = if (closing) 1 else 0
                var nameEnd = nameStart
                while (nameEnd < raw.length && !raw[nameEnd].isWhitespace() && raw[nameEnd] != '/') nameEnd++
                val tag = raw.substring(nameStart, nameEnd).lowercase()
                if (skipUntilTag != null) {
                    if (closing && tag == skipUntilTag) skipUntilTag = null
                } else {
                    if (!closing && !selfClosing && tag in skippedTags) {
                        skipUntilTag = tag
                    } else if (tag.isNotEmpty() && tag !in inlineTags && !inSpace) {
                        units += 1.0
                        inSpace = true
                    }
                }
                i = close + 1
                continue
            }
            if (skipUntilTag != null) {
                i++
                continue
            }
            if (c == '&') {
                val semi = html.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 10)) {
                    val entity = html.substring(i + 1, semi)
                    if (entity.equals("nbsp", ignoreCase = true) || entity == "#160" || entity.equals("#xa0", ignoreCase = true)) {
                        if (!inSpace) {
                            units += 1.0
                            inSpace = true
                        }
                    } else {
                        units += 1.0
                        inSpace = false
                    }
                    i = semi + 1
                    continue
                }
            }
            if (c.isWhitespace()) {
                if (!inSpace) {
                    units += 1.0
                    inSpace = true
                }
            } else {
                units += charWeight(c)
                inSpace = false
            }
            i++
        }
        return if (inSpace && units > 0.0) (units - 1.0).coerceAtLeast(0.0) else units
    }

    fun formatDuration(seconds: Long, allowSeconds: Boolean = false): String {
        val clamped = seconds.coerceAtLeast(0L)
        if (allowSeconds && clamped < 60L) return "${clamped.coerceAtLeast(1L)}s"
        if (clamped < 60L) return "<1m"
        val totalMinutes = (clamped + 30L) / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours == 0L -> "${minutes}m"
            minutes == 0L -> "${hours}h"
            else -> "${hours}h ${minutes}m"
        }
    }

    fun formatNotificationDetails(
        context: Context,
        percent: Int?,
        remainingSeconds: Long?,
        totalSeconds: Long?,
        speed: Double = 1.0,
    ): String? {
        if (totalSeconds != null && totalSeconds > 0L && remainingSeconds != null) {
            val allowSeconds = totalSeconds < 60L
            val boundedRemaining = remainingSeconds.coerceIn(1L, totalSeconds)
            val remaining = formatDuration(boundedRemaining, allowSeconds)
            val showSpeed = kotlin.math.abs(speed - 1.0) >= 0.01
            return when {
                percent != null && showSpeed -> {
                    val speedLabel = SpeechSpeed.format(speed)
                    context.getString(R.string.speech_notification_remaining_speed, percent, remaining, speedLabel)
                }
                percent != null -> context.getString(R.string.speech_notification_remaining, percent, remaining)
                else -> context.getString(R.string.speech_notification_remaining_only, remaining)
            }
        }
        return percent?.let { context.getString(R.string.speech_notification_progress, it) }
    }

    private fun charWeight(c: Char): Double = when {
        isCjk(c) -> 2.7
        c.isLetterOrDigit() -> 1.0
        c == '.' || c == '!' || c == '?' || c == ';' || c == ':' -> 2.5
        c == ',' -> 1.2
        else -> 0.5
    }

    private fun isCjk(c: Char): Boolean =
        c in '\u3040'..'\u30ff' || // Hiragana & Katakana
            c in '\u3400'..'\u4dbf' || // CJK Extension A
            c in '\u4e00'..'\u9fff' || // CJK Unified Ideographs
            c in '\uac00'..'\ud7af'    // Hangul Syllables
}
