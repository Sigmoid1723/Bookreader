package com.sigmoid1723.bookreader

import android.content.Context
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.SearchService
import org.readium.r2.shared.publication.services.search.search

internal data class BookSearchMatch(
    val locator: Locator,
    val pdfMatch: PdfSearchPosition? = null,
)

internal data class PdfSearchPosition(val page: Int, val paragraph: Int, val range: IntRange)

private fun Link.flattenForSearch(): List<Link> =
    listOf(this) + children.flatMap { it.flattenForSearch() }

@OptIn(ExperimentalReadiumApi::class)
internal fun searchPublication(publication: Publication, query: String) = flow {
    val sectionNames = publication.tableOfContents.flatMap { it.flattenForSearch() }
        .asReversed().associate { it.url().removeFragment() to it.title }
    val spine = publication.readingOrder.mapIndexed { index, link -> link.url().removeFragment() to "Section ${index + 1}" }.toMap()
    val iterator = publication.search(query, SearchService.Options(caseSensitive = false))
        ?: throw IOException("Search is unavailable for this book.")
    val occurrences = mutableMapOf<Pair<org.readium.r2.shared.util.Url, String>, Int>()
    try {
        while (true) {
            currentCoroutineContext().ensureActive()
            val next = iterator.next()
            if (next.isFailure) throw IOException("Could not search this book.")
            val matches = next.getOrNull() ?: break
            if (matches.locators.isNotEmpty()) emit(matches.locators.map { locator ->
                val href = locator.href.removeFragment()
                val key = href to locator.text.highlight.orEmpty()
                val occurrence = occurrences.getOrDefault(key, 0)
                occurrences[key] = occurrence + 1
                BookSearchMatch(locator.copyWithLocations(otherLocations = locator.locations.otherLocations +
                    ("searchOccurrence" to occurrence)).copy(title = sectionNames[href] ?: locator.title ?: spine[href]))
            })
        }
    } finally {
        iterator.close()
    }
}.flowOn(Dispatchers.IO)

private val SEARCH_WHITESPACE = Regex("\\s+")

internal fun searchPdf(context: Context, file: File, query: String) = flow {
    val words = query.split(SEARCH_WHITESPACE)
    val pattern = words.joinToString("\\s+", transform = Regex::escape).toRegex(RegexOption.IGNORE_CASE)
    PdfSpeech.forEachEmbeddedPage(context, file) { page, paragraphs ->
        val matches = buildList {
            for ((index, paragraph) in paragraphs.withIndex()) {
                currentCoroutineContext().ensureActive()
                for (match in pattern.findAll(paragraph)) {
                    val start = match.range.first
                    val end = match.range.last + 1
                    val locator = PdfSpeech.locator(page).copy(
                        title = "Page $page",
                        text = Locator.Text(
                            before = paragraph.substring(maxOf(0, start - 40), start),
                            highlight = match.value,
                            after = paragraph.substring(end, minOf(paragraph.length, end + 40)),
                        ),
                    )
                    add(BookSearchMatch(locator, PdfSearchPosition(page, index, match.range)))
                }
            }
        }
        if (matches.isNotEmpty()) emit(matches)
    }
}.flowOn(Dispatchers.IO)
