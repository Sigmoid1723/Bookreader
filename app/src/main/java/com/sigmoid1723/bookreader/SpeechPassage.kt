package com.sigmoid1723.bookreader

import android.speech.tts.TextToSpeech
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.ContentService
import org.readium.r2.shared.publication.services.content.DefaultContentService
import org.readium.r2.shared.publication.services.content.iterators.HtmlResourceContentIterator
import org.readium.r2.shared.publication.services.content.iterators.ResourceContentIteratorFactory
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

/** Readium seeks to a block. Resume at the saved utterance inside that block. */
@OptIn(ExperimentalReadiumApi::class)
internal object SpeechPassage {
    fun sentenceAt(block: Locator, text: String, offset: Int, language: String?): Locator? {
        val ranges = tokenizer(language?.let(::Language)).tokenize(text)
        val sentence = ranges.firstOrNull { offset <= it.last } ?: ranges.lastOrNull() ?: return null
        return block.copyWithLocations(otherLocations = block.locations.otherLocations + ("speechOffset" to sentence.first))
            .copy(text = Locator.Text(before = text.take(sentence.first).takeLast(50), highlight = text.substring(sentence),
                after = text.drop(sentence.last + 1).take(50)))
    }

    fun content(context: Publication.Service.Context): ContentService {
        val html = HtmlResourceContentIterator.Factory()
        val factory = ResourceContentIteratorFactory { manifest, services, index, resource, mediaType, locator ->
            val source = html.create(manifest, services, index, resource, mediaType, locator)
            if (source == null || locator.text.highlight.isNullOrEmpty() || !source.hasNext()) source
            else splitAtSentence(source, source.next(), locator)
        }
        return DefaultContentService(context.manifest, context.container, context.services, listOf(factory))
    }

    private fun splitAtSentence(source: Content.Iterator, block: Content.Element, start: Locator): Content.Iterator {
        val textBlock = block as? Content.TextElement
        val text = textBlock?.text.orEmpty()
        val quote = start.text.highlight.orEmpty()
        val before = start.text.before.orEmpty()
        val hint = (start.locations["speechOffset"] as? Number)?.toInt()
        val offset = when {
            hint != null && text.startsWith(quote, hint) -> hint
            before.isNotEmpty() && text.contains(before + quote) -> text.indexOf(before + quote) + before.length
            else -> text.indexOf(quote)
        }
        if (textBlock == null || offset <= 0) return SentenceCursor(source, block, null, block)

        var remaining = offset
        val prefix = mutableListOf<Content.TextElement.Segment>()
        val suffix = mutableListOf<Content.TextElement.Segment>()
        for (segment in textBlock.segments) {
            val count = minOf(remaining, segment.text.length)
            remaining -= count
            if (count > 0) prefix += segment.copy(text = segment.text.take(count))
            if (count < segment.text.length) {
                suffix += if (count == 0) segment else segment.copy(text = segment.text.drop(count),
                    locator = segment.locator.copyWithLocations(otherLocations = segment.locator.locations.otherLocations +
                        ("speechPrefix" to segment.text.take(count).takeLast(50))))
            }
        }
        return SentenceCursor(source, block, textBlock.copy(segments = prefix), textBlock.copy(segments = suffix))
    }

    /** Keeps both sides of the starting block, with the initial cursor between them. */
    private class SentenceCursor(
        private val source: Content.Iterator,
        private val block: Content.Element,
        private val prefix: Content.Element?,
        private val suffix: Content.Element,
    ) : Content.Iterator {
        private enum class Position { START, PREFIX, SUFFIX, OTHER }

        private var position = Position.START
        private var pending: Content.Element? = null

        override suspend fun hasNext() = load(forward = true)
        override suspend fun hasPrevious() = load(forward = false)
        override fun next() = takePending()
        override fun previous() = takePending()

        private fun takePending() = requireNotNull(pending).also { pending = null }

        private suspend fun load(forward: Boolean): Boolean {
            pending = when {
                forward && (position == Position.START || position == Position.PREFIX) -> {
                    position = Position.SUFFIX
                    suffix
                }
                !forward && prefix != null && (position == Position.START || position == Position.SUFFIX) -> {
                    position = Position.PREFIX
                    prefix
                }
                else -> {
                    val element = if (forward) {
                        if (source.hasNext()) source.next() else return false
                    } else {
                        if (source.hasPrevious()) source.previous() else return false
                    }
                    when {
                        element !== block -> {
                            position = Position.OTHER
                            element
                        }
                        forward && prefix != null -> {
                            position = Position.PREFIX
                            prefix
                        }
                        else -> {
                            position = Position.SUFFIX
                            suffix
                        }
                    }
                }
            }
            return true
        }
    }

    fun withContext(locator: Locator): Locator {
        val prefix = locator.locations["speechPrefix"] as? String ?: return locator
        val before = (prefix + locator.text.before.orEmpty()).takeLast(50)
        return locator.copy(text = locator.text.copy(before = before),
            locations = locator.locations.copy(otherLocations = locator.locations.otherLocations - "speechPrefix"))
    }

    private val TRAILING_ABBREV_RE = Regex(
        """(?:^|[\s"“‘(\[])(?:Mr|Mrs|Ms|Dr|Prof|Rev|St|Mme|Sr|Jr|Capt|Col|Gen|Lt|Sgt|Hon|No|vs|etc|e\.g|i\.e)\.$""",
        RegexOption.IGNORE_CASE,
    )

    internal fun mergeAbbreviationRanges(text: String, ranges: List<IntRange>): List<IntRange> {
        if (ranges.size <= 1) return ranges
        val merged = ArrayList<IntRange>(ranges.size)
        var i = 0
        while (i < ranges.size) {
            val start = ranges[i].first
            var end = ranges[i].last
            while (i + 1 < ranges.size) {
                val slice = text.substring(start.coerceAtLeast(0), (end + 1).coerceAtMost(text.length)).trimEnd()
                if (!TRAILING_ABBREV_RE.containsMatchIn(slice)) break
                i++
                end = ranges[i].last
            }
            merged += start..end
            i++
        }
        return merged
    }

    fun tokenizer(language: Language?): TextTokenizer {
        val sentences = DefaultTextContentTokenizer(TextUnit.Sentence, language)
        val limit = TextToSpeech.getMaxSpeechInputLength()
        return TextTokenizer { text ->
            buildList {
                for (sentence in mergeAbbreviationRanges(text, sentences.tokenize(text))) {
                    var start = sentence.first
                    while (sentence.last - start + 1 > limit) {
                        var end = start + limit
                        val boundary = text.lastIndexOf(' ', end - 1)
                        if (boundary > start) end = boundary + 1
                        else if (text[end - 1].isHighSurrogate()) end--
                        add(start until end)
                        start = end
                    }
                    add(start..sentence.last)
                }
            }
        }
    }
}
