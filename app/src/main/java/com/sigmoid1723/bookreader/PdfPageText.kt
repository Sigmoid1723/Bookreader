package com.sigmoid1723.bookreader

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.StringWriter
import java.text.Bidi
import kotlin.math.abs

/** Extract one page without walking the document's other content streams. */
internal class PdfPageText : PDFTextStripper() {
    fun paragraphs(pdf: PDDocument, pageIndex: Int): List<String> {
        val page = pdf.getPage(pageIndex)
        if (!page.hasContents()) return emptyList()
        document = pdf
        val text = StringWriter()
        output = text
        startPage = currentPageNo
        endPage = currentPageNo
        sortByPosition = true
        lineSeparator = " "
        paragraphEnd = "\n\n"
        articleEnd = "\n\n"
        processPage(page)
        return text.toString().split("\n\n").map { it.trim() }.filter { it.isNotEmpty() }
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
