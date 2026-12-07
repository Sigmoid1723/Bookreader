package com.sigmoid1723.bookreader

import android.graphics.RectF
import org.readium.r2.shared.publication.Locator
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.StringWriter
import java.text.Bidi
import kotlin.math.abs

internal class PdfPageText(
    text: String,
    private val bounds: List<Pair<IntRange, RectF>>,
    private val language: String?
) {
    private val blocks = NON_NEWLINE.findAll(text).filter { it.value.isNotBlank() }.toList()
    val paragraphs = blocks.map { it.value.trim() }

    fun sentenceAt(page: Int, x: Float, y: Float): Locator? {
        val hit = bounds.firstOrNull { (_, rect) ->
            x in (rect.left - .002f)..(rect.right + .002f) && y in (rect.top - .003f)..(rect.bottom + .003f)
        } ?: return null
        val index = blocks.indexOfFirst { hit.first.first in it.range }
        if (index < 0) return null
        val paragraph = blocks[index]
        val text = paragraph.value.replace(WHITESPACE_NBSP, " ").trimStart()
        val offset = paragraph.value.take(hit.first.first - paragraph.range.first).replace(WHITESPACE_NBSP, " ").trimStart().length
        val block = PdfSpeech.locator(page).copyWithLocations(otherLocations = mapOf("cssSelector" to "#p$index"))
        return SpeechPassage.sentenceAt(block, text, offset, language)
    }

    fun matchBounds(position: PdfSearchPosition): List<RectF> {
        val paragraph = blocks.getOrNull(position.paragraph) ?: return emptyList()
        val start = paragraph.range.first + paragraph.value.indexOfFirst { !it.isWhitespace() }
        val range = (start + position.range.first)..(start + position.range.last)
        return bounds.filter { (glyph, _) -> glyph.first <= range.last && glyph.last >= range.first }.map { it.second }
    }

    private fun sentenceRange(locator: Locator): IntRange? {
        val selector = locator.locations["cssSelector"] as? String ?: return null
        val index = selector.substringAfterLast("#p").toIntOrNull() ?: return null
        val paragraph = blocks.getOrNull(index) ?: return null
        val quote = locator.text.highlight?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val pattern = quote.split(WHITESPACE).joinToString("\\s+") { Regex.escape(it) }.toRegex()
        val before = locator.text.before.orEmpty().trimEnd()
        val matches = pattern.findAll(paragraph.value)
        val match = matches.firstOrNull { before.isEmpty() || paragraph.value.take(it.range.first).trimEnd().endsWith(before) }
            ?: pattern.find(paragraph.value) ?: return null
        return (paragraph.range.first + match.range.first)..(paragraph.range.first + match.range.last)
    }

    fun rectangles(locator: Locator): List<RectF> {
        val sentence = sentenceRange(locator) ?: return emptyList()
        return bounds.filter { (range, _) -> range.first <= sentence.last && range.last >= sentence.first }.map { it.second }
    }

    fun wordRectangle(locator: Locator, wordOffset: Int): RectF? {
        val sentence = sentenceRange(locator) ?: return null
        val target = (sentence.first + wordOffset.coerceAtLeast(0)).coerceIn(sentence.first, sentence.last)
        return bounds.firstOrNull { (range, _) -> target in range }?.second
            ?: bounds.filter { (range, _) -> range.first <= sentence.last && range.last >= sentence.first }
                .minByOrNull { (range, _) -> abs(range.first - target) }?.second
    }

    private companion object {
        val NON_NEWLINE = Regex("[^\n]+")
        val WHITESPACE_NBSP = Regex("[\\s\\u00a0]+")
        val WHITESPACE = Regex("\\s+")
    }
}

/** Extract one page without walking the document's other content streams. */
internal class PdfPageTextStripper(private val collectBounds: Boolean) : PDFTextStripper() {
    private val outputText = StringWriter()
    private val glyphs = mutableListOf<Pair<IntRange, RectF>>()

    fun extract(pdf: PDDocument, pageIndex: Int): PdfPageText {
        val page = pdf.getPage(pageIndex)
        document = pdf
        output = outputText
        startPage = currentPageNo
        endPage = currentPageNo
        sortByPosition = true
        lineSeparator = " "
        paragraphEnd = "\n\n"
        articleEnd = "\n\n"
        if (page.hasContents()) processPage(page)
        return PdfPageText(outputText.toString(), glyphs, pdf.documentCatalog.language)
    }

    override fun writeString(text: String, positions: MutableList<TextPosition>) {
        if (collectBounds) {
            val start = outputText.buffer.length
            var offset = 0
            for (glyph in positions) {
                val chars = glyph.unicode.orEmpty()
                if (chars.isEmpty()) continue
                val index = text.indexOf(chars, offset)
                val range = if (index >= 0) {
                    offset = index + chars.length
                    start + index until start + offset
                } else start until start + text.length
                val sideways = glyph.rotation % 180 != 0
                val width = if (sideways) glyph.pageHeight else glyph.pageWidth
                val height = if (sideways) glyph.pageWidth else glyph.pageHeight
                // Rotate the glyph's baseline and ascent into top-left page coordinates.
                val advance = glyph.widthDirAdj
                val ascent = glyph.heightDir
                val (dx, dy) = when ((glyph.rotation - glyph.dir.toInt() + 360) % 360) {
                    90 -> 0f to advance
                    180 -> -advance to 0f
                    270 -> 0f to -advance
                    else -> advance to 0f
                }
                val right = glyph.x + dx + if (dy != 0f) kotlin.math.sign(dy) * ascent else 0f
                val top = glyph.y + dy - if (dx != 0f) kotlin.math.sign(dx) * ascent else 0f
                glyphs.add(range to RectF(minOf(glyph.x, right) / width, minOf(glyph.y, top) / height,
                    maxOf(glyph.x, right) / width, maxOf(glyph.y, top) / height))
            }
        }
        super.writeString(text, positions)
    }

    override fun writePage() {
        // PDFBox already honors explicit article divisions in a PDF.
        val glyphs = charactersByArticle.singleOrNull()
        if (!glyphs.isNullOrEmpty() && glyphs.all { it.dir == 0f }) {
            val rows = mutableListOf<MutableList<TextPosition>>()
            for (glyph in glyphs.sortedBy { it.yDirAdj }) {
                val row = rows.lastOrNull()
                if (row == null || glyph.yDirAdj - row.first().yDirAdj > glyph.heightDir * .35f) {
                    rows.add(mutableListOf(glyph))
                } else {
                    row.add(glyph)
                }
            }
            // A full-width heading or footer may occupy the gutter outside the column body.
            val gutter = gutter(rows) ?: if (rows.size >= 5) gutter(rows.subList(1, rows.lastIndex)) else null
            if (gutter != null) {
                val groups = columnGroups(rows, gutter)
                charactersByArticle.clear()
                charactersByArticle.addAll(groups)
            }
        }
        super.writePage()
    }

    /** Find a wide empty vertical strip with at least two overlapping lines of text per side. */
    private fun gutter(rows: List<List<TextPosition>>): Float? {
        if (rows.size < 2) return null
        val ink = rows.flatten().filterNot { it.unicode.isNullOrBlank() }.sortedBy { it.xDirAdj }
        if (ink.isEmpty()) return null
        val width = ink.first().pageWidth
        val gaps = mutableListOf<Pair<Float, Float>>()
        var edge = ink.first().xDirAdj
        for (glyph in ink) {
            val gap = glyph.xDirAdj - edge
            val center = edge + gap / 2
            if (gap >= width * .04f && center in width * .2f..width * .8f) gaps.add(center to gap)
            edge = maxOf(edge, glyph.xDirAdj + glyph.widthDirAdj)
        }
        return gaps.sortedByDescending { it.second }.firstOrNull { (center, _) ->
            val left = rows.indices.filter { i -> rows[i].any { it.xDirAdj < center && !it.unicode.isNullOrBlank() } }
            val right = rows.indices.filter { i -> rows[i].any { it.xDirAdj > center && !it.unicode.isNullOrBlank() } }
            left.size >= 2 && right.size >= 2 &&
                maxOf(left.first(), right.first()) < minOf(left.last(), right.last())
        }?.first
    }

    private fun columnGroups(rows: List<List<TextPosition>>, split: Float): List<List<TextPosition>> {
        val groups = mutableListOf<List<TextPosition>>()
        val left = mutableListOf<TextPosition>()
        val right = mutableListOf<TextPosition>()
        fun flushColumns() {
            // Follow the first strong character for column order. PDFBox handles bidi within each column.
            val direction = Bidi(left.joinToString("") { it.unicode.orEmpty() }, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT)
            val columns = if (direction.baseIsLeftToRight()) listOf(left, right) else listOf(right, left)
            for (column in columns) {
                if (column.isNotEmpty()) groups.add(column.toMutableList())
            }
            left.clear()
            right.clear()
        }
        for (row in rows) {
            val crossesGutter = row.any {
                abs(it.xDirAdj + it.widthDirAdj / 2 - split) < it.heightDir && !it.unicode.isNullOrBlank()
            }
            if (crossesGutter) {
                flushColumns()
                groups.add(row.toMutableList())
            } else {
                for (glyph in row) {
                    if (glyph.xDirAdj < split) left.add(glyph) else right.add(glyph)
                }
            }
        }
        flushColumns()
        return groups
    }
}
