package com.sigmoid1723.bookreader

import android.speech.tts.TextToSpeech
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.ContentService
import org.readium.r2.shared.publication.services.content.DefaultContentService
import org.readium.r2.shared.publication.services.content.iterators.HtmlResourceContentIterator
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
        val html = DefaultContentService(context.manifest, context.container, context.services,
            listOf(HtmlResourceContentIterator.Factory()))
        return object : ContentService {
            override fun content(start: Locator?): Content {
                val blocks = html.content(start)
                if (start == null || start.text.highlight.isNullOrEmpty()) return blocks
                return object : Content {
                    override fun iterator() = CursorIterator(blocks.iterator(), start)
                }
            }
        }
    }

    private class CursorIterator(private val source: Content.Iterator, private val start: Locator) : Content.Iterator {
        // Readium can reopen this resource after looking back into the previous chapter.
        // A reopened block may inherit different locator metadata from the reading order.
        private var target: Locator? = null
        override suspend fun hasNext() = source.hasNext()
        override suspend fun hasPrevious() = source.hasPrevious()
        override fun previous() = source.previous()

        override fun next(): Content.Element {
            val element = source.next()
            if (element !is Content.TextElement || element.locator.href != start.href) return element
            val anchor = target ?: element.locator.also { target = it }
            if (element.locator.locations.progression != anchor.locations.progression ||
                element.locator.locations["cssSelector"] != anchor.locations["cssSelector"]) return element
            val text = element.text
            val quote = start.text.highlight.orEmpty()
            val before = start.text.before.orEmpty()
            val hint = (start.locations["speechOffset"] as? Number)?.toInt()
            val offset = when {
                hint != null && text.startsWith(quote, hint) -> hint
                before.isNotEmpty() && text.contains(before + quote) -> text.indexOf(before + quote) + before.length
                else -> text.indexOf(quote)
            }
            if (offset <= 0) return element
            var skip = offset
            return element.copy(segments = element.segments.mapNotNull { segment ->
                val count = minOf(skip, segment.text.length)
                skip -= count
                if (count == segment.text.length) null else segment.copy(text = segment.text.drop(count),
                    locator = segment.locator.copyWithLocations(otherLocations = segment.locator.locations.otherLocations +
                        ("speechPrefix" to segment.text.take(count).takeLast(50))))
            })
        }
    }

    fun withContext(locator: Locator): Locator {
        val prefix = locator.locations["speechPrefix"] as? String ?: return locator
        val before = (prefix + locator.text.before.orEmpty()).takeLast(50)
        return locator.copy(text = locator.text.copy(before = before),
            locations = locator.locations.copy(otherLocations = locator.locations.otherLocations - "speechPrefix"))
    }

    fun tokenizer(language: Language?): TextTokenizer {
        val sentences = DefaultTextContentTokenizer(TextUnit.Sentence, language)
        val limit = TextToSpeech.getMaxSpeechInputLength()
        return TextTokenizer { text ->
            buildList {
                for (sentence in sentences.tokenize(text)) {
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
