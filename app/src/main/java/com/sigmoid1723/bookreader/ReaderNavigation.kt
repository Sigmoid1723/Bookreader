package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class JumpOrigin(
    val pdfPage: Int? = null,
    val locatorJson: String? = null,
    val label: String,
    val progress: Double? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        pdfPage?.let { put("pdfPage", it) }
        locatorJson?.let { put("locatorJson", it) }
        put("label", label)
        progress?.let { put("progress", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): JumpOrigin? {
            val label = json.optString("label").takeIf { it.isNotEmpty() } ?: return null
            val pdfPage = if (json.has("pdfPage")) json.optInt("pdfPage").takeIf { it > 0 } else null
            val locatorJson = json.optString("locatorJson").takeIf { it.isNotEmpty() }
            if (pdfPage == null && locatorJson == null) return null
            val progress = if (json.has("progress")) json.optDouble("progress").takeIf(Double::isFinite) else null
            return JumpOrigin(pdfPage, locatorJson, label, progress)
        }
    }
}

internal class JumpHistory {
    private val entries = mutableStateListOf<JumpOrigin>()

    val current: JumpOrigin? get() = entries.lastOrNull()
    val depth: Int get() = entries.size
    val canReturn: Boolean get() = entries.isNotEmpty()

    fun push(origin: JumpOrigin) {
        if (entries.lastOrNull()?.let { isSameSpot(it, origin) } == true) return
        entries.add(origin)
        while (entries.size > MAX_ENTRIES) {
            entries.removeAt(0)
        }
    }

    fun pop(): JumpOrigin? {
        if (entries.isEmpty()) return null
        return entries.removeAt(entries.lastIndex)
    }

    fun clear() {
        entries.clear()
    }

    fun toJsonString(): String = JSONArray().apply {
        for (entry in entries) put(entry.toJson())
    }.toString()

    fun restoreFromJson(raw: String?) {
        entries.clear()
        if (raw.isNullOrBlank()) return
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i)?.let(JumpOrigin::fromJson) ?: continue
            entries.add(item)
        }
        while (entries.size > MAX_ENTRIES) {
            entries.removeAt(0)
        }
    }

    companion object {
        const val MAX_ENTRIES = 12

        @OptIn(ExperimentalReadiumApi::class)
        fun isSameSpot(a: JumpOrigin, b: JumpOrigin): Boolean {
            if (a.pdfPage != null && b.pdfPage != null) return a.pdfPage == b.pdfPage
            if (a.locatorJson != null && b.locatorJson != null) {
                val locA = runCatching { Locator.fromJSON(JSONObject(a.locatorJson)) }.getOrNull()
                val locB = runCatching { Locator.fromJSON(JSONObject(b.locatorJson)) }.getOrNull()
                if (locA != null && locB != null) {
                    if (!locA.href.removeFragment().isEquivalent(locB.href.removeFragment())) return false
                    val progA = locA.locations.progression
                    val progB = locB.locations.progression
                    return (progA == null && progB == null) ||
                        (progA != null && progB != null && abs(progA - progB) < 0.015)
                }
            }
            return a == b
        }
    }
}

internal object ReaderScrubberMath {
    fun pdfSliderValue(page: Int, pages: Int): Float {
        if (pages <= 1) return 1f
        return ((page.coerceIn(1, pages) - 1).toFloat() / (pages - 1).toFloat()).coerceIn(0f, 1f)
    }

    fun pdfPageForSlider(value: Float, pages: Int): Int {
        if (pages <= 1) return 1
        return (1 + (value.coerceIn(0f, 1f) * (pages - 1)).roundToInt()).coerceIn(1, pages)
    }

    fun pdfProgressForPage(page: Int, pages: Int): Double {
        if (pages <= 0) return 0.0
        return page.coerceIn(1, pages).toDouble() / pages
    }

    fun fixedSliderValue(index: Int, pageCount: Int): Float {
        if (pageCount <= 1) return 1f
        return (index.coerceIn(0, pageCount - 1).toFloat() / (pageCount - 1).toFloat()).coerceIn(0f, 1f)
    }

    fun fixedPageIndexForSlider(value: Float, pageCount: Int): Int {
        if (pageCount <= 1) return 0
        return (value.coerceIn(0f, 1f) * (pageCount - 1)).roundToInt().coerceIn(0, pageCount - 1)
    }

    fun continuousSectionForFraction(fraction: Double, sectionCount: Int): Pair<Int, Double> {
        if (sectionCount <= 0) return 0 to 0.0
        if (fraction >= 0.999) return (sectionCount - 1) to 1.0
        val scaled = fraction.coerceIn(0.0, 1.0) * sectionCount
        val idx = scaled.toInt().coerceIn(0, sectionCount - 1)
        val prog = (scaled - idx).coerceIn(0.0, 0.999)
        return idx to prog
    }

    fun completedUnitsForScrub(
        bookLength: BookReadingLength?,
        fraction: Double,
        pdfPages: Int,
        continuous: Boolean,
        fixedLayout: Boolean,
        sectionCount: Int,
    ): Double {
        if (bookLength == null || bookLength.totalUnits <= 0.0) return 0.0
        if (pdfPages > 0) {
            val targetPage = pdfPageForSlider(fraction.toFloat(), pdfPages)
            return bookLength.prefixUnits[(targetPage - 1).coerceIn(0, bookLength.sectionUnits.size)]
        }
        if (fixedLayout && sectionCount > 0) {
            val idx = fixedPageIndexForSlider(fraction.toFloat(), sectionCount)
            return bookLength.prefixUnits[idx.coerceIn(0, bookLength.sectionUnits.size)]
        }
        if (continuous && sectionCount > 0) {
            if (fraction >= 0.999) return bookLength.totalUnits
            val (idx, prog) = continuousSectionForFraction(fraction, sectionCount)
            return bookLength.completedUnits(idx, prog)
        }
        return if (fraction >= 0.999) bookLength.totalUnits else bookLength.totalUnits * fraction.coerceIn(0.0, 1.0)
    }

    @OptIn(ExperimentalReadiumApi::class)
    fun completedUnitsForLocation(
        bookLength: BookReadingLength?,
        publication: Publication?,
        location: Locator?,
        readingProgress: Double?,
        pdfPage: Int,
        pdfPages: Int,
    ): Double {
        if (bookLength == null || bookLength.totalUnits <= 0.0) return 0.0
        if (pdfPages > 0) {
            return bookLength.prefixUnits[(pdfPage - 1).coerceIn(0, bookLength.sectionUnits.size)]
        }
        if ((readingProgress ?: 0.0) >= 0.999) return bookLength.totalUnits
        if (publication != null && location != null) {
            val idx = publication.readingOrder.indexOfFirst {
                it.url().removeFragment().isEquivalent(location.href.removeFragment())
            }
            if (idx in bookLength.sectionUnits.indices) {
                return bookLength.completedUnits(idx, location.locations.progression ?: 0.0)
            }
        }
        return bookLength.totalUnits * (readingProgress ?: 0.0).coerceIn(0.0, 1.0)
    }

    fun estimatedRemaining(bookLength: BookReadingLength?, completedUnits: Double, speed: Double = 1.0): String? {
        if (bookLength == null || bookLength.totalUnits <= 0.0) return null
        val tracker = SpeechRateTracker()
        val effectiveSpeed = speed.coerceIn(0.25, 5.0)
        val totalSeconds = tracker.estimatedSeconds(bookLength.totalUnits, effectiveSpeed)
        if (totalSeconds <= 0L) return null
        val remainingUnits = (bookLength.totalUnits - completedUnits.coerceIn(0.0, bookLength.totalUnits))
            .coerceAtLeast(0.0)
        if (remainingUnits <= 0.5) return "Done"
        val remainingSeconds = tracker.estimatedSeconds(remainingUnits, effectiveSpeed).coerceIn(1L, totalSeconds)
        val allowSeconds = totalSeconds < 60L
        return "${ListeningEstimate.formatDuration(remainingSeconds, allowSeconds)} left"
    }
}

internal fun flattenTocLinks(publication: Publication): List<Link> = buildList {
    fun append(links: List<Link>) {
        for (link in links) {
            add(link)
            append(link.children)
        }
    }
    append(publication.tableOfContents.ifEmpty { publication.readingOrder })
}

@OptIn(ExperimentalReadiumApi::class)
internal fun chapterTitleForLocator(publication: Publication, locator: Locator, fixedLayout: Boolean): String {
    val entries = flattenTocLinks(publication)
    val matching = entries.filter { link ->
        link.url().removeFragment().isEquivalent(locator.href.removeFragment())
    }
    val fragments = locator.locations.fragments
    val fragmentMatch = matching.firstOrNull { link ->
        val fragment = link.url().toString().substringAfter('#', "")
        fragment.isNotEmpty() && fragment in fragments
    }
    val tocTitle = fragmentMatch?.title?.takeIf { it.isNotBlank() }
        ?: matching.firstOrNull { !it.title.isNullOrBlank() }?.title
    if (!tocTitle.isNullOrBlank()) return tocTitle
    locator.title?.takeIf { it.isNotBlank() }?.let { return it }
    val spineIndex = publication.readingOrder.indexOfFirst {
        it.url().removeFragment().isEquivalent(locator.href.removeFragment())
    }
    if (spineIndex >= 0) return if (fixedLayout) "Page ${spineIndex + 1}" else "Section ${spineIndex + 1}"
    return "${((locator.locations.totalProgression ?: 0.0) * 100).roundToInt()}%"
}

@OptIn(ExperimentalReadiumApi::class)
internal fun previewLabelForFraction(
    publication: Publication?,
    fraction: Double,
    pdfPages: Int,
    continuous: Boolean,
    fixedLayout: Boolean,
    bookLength: BookReadingLength?,
): String? {
    if (pdfPages > 0) {
        return "Page ${ReaderScrubberMath.pdfPageForSlider(fraction.toFloat(), pdfPages)} of $pdfPages"
    }
    val spine = publication?.readingOrder?.takeIf { it.isNotEmpty() } ?: return null
    if (fixedLayout) {
        val pageIndex = ReaderScrubberMath.fixedPageIndexForSlider(fraction.toFloat(), spine.size)
        return "Page ${pageIndex + 1} of ${spine.size}"
    }
    val sectionIndex = when {
        continuous -> ReaderScrubberMath.continuousSectionForFraction(fraction, spine.size).first
        bookLength != null && bookLength.totalUnits > 0.0 -> {
            val targetUnit = fraction.coerceIn(0.0, 1.0) * bookLength.totalUnits
            val found = bookLength.sectionUnits.indices.firstOrNull { bookLength.prefixUnits[it + 1] >= targetUnit }
            (found ?: spine.lastIndex).coerceIn(0, spine.lastIndex)
        }
        else -> (fraction.coerceIn(0.0, 1.0) * spine.size).toInt().coerceIn(0, spine.lastIndex)
    }
    val sectionUrl = spine[sectionIndex].url().removeFragment()
    val tocTitle = flattenTocLinks(publication).firstOrNull { link ->
        link.url().removeFragment().isEquivalent(sectionUrl) && !link.title.isNullOrBlank()
    }?.title
    return tocTitle ?: spine[sectionIndex].title?.takeIf { it.isNotBlank() } ?: "Section ${sectionIndex + 1}"
}

internal fun fallbackReflowableLocator(
    publication: Publication,
    bookLength: BookReadingLength?,
    fraction: Double,
): Locator? {
    val spine = publication.readingOrder
    if (spine.isEmpty()) return null
    val clamped = fraction.coerceIn(0.0, 1.0)
    val (index, sectionProg) = if (bookLength != null && bookLength.totalUnits > 0.0) {
        val targetUnit = clamped * bookLength.totalUnits
        val idx = (bookLength.sectionUnits.indices.firstOrNull { bookLength.prefixUnits[it + 1] >= targetUnit }
            ?: spine.lastIndex).coerceIn(0, spine.lastIndex)
        val len = bookLength.sectionUnits[idx]
        val prog = if (clamped >= 0.999 && idx == spine.lastIndex) 1.0
        else if (len > 0.0) ((targetUnit - bookLength.prefixUnits[idx]) / len).coerceIn(0.0, 0.999)
        else 0.0
        idx to prog
    } else {
        ReaderScrubberMath.continuousSectionForFraction(clamped, spine.size)
    }
    val base = publication.locatorFromLink(spine[index]) ?: return null
    return base.copy(locations = base.locations.copy(progression = sectionProg, totalProgression = clamped))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderProgressScrubber(
    value: Float,
    enabled: Boolean,
    scrubbing: Boolean,
    previewLabel: String?,
    previewPercent: Int,
    previewRemaining: String?,
    stateLabel: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    Column(Modifier.fillMaxWidth()) {
        if (scrubbing) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    previewLabel.orEmpty(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (previewRemaining != null) "$previewPercent% · $previewRemaining" else "$previewPercent%",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = colors.primary,
                    maxLines = 1,
                )
            }
        }
        Slider(
            value = value.coerceIn(0f, 1f),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(30.dp).semantics {
                contentDescription = "Reading progress"
                stateDescription = stateLabel
            },
            thumb = {
                val motion = rememberMotionEnabled()
                val thumbSize by androidx.compose.animation.core.animateDpAsState(
                    targetValue = if (scrubbing) 19.dp else 14.dp,
                    animationSpec = if (motion) androidx.compose.animation.core.tween(140) else androidx.compose.animation.core.tween(0),
                    label = "scrubberThumb",
                )
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier.size(thumbSize)
                            .clip(CircleShape)
                            .background(if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f))
                            .border(2.dp, colors.surfaceContainerLowest, CircleShape),
                    )
                }
            },
            track = { sliderState ->
                val fill = sliderState.value.coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                        .background(colors.onSurface.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (fill > 0f) {
                        Box(
                            Modifier.fillMaxWidth(fill).fillMaxHeight().clip(CircleShape)
                                .background(if (enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.5f)),
                        )
                    }
                }
            },
        )
    }
}

@Composable
internal fun JumpReturnPill(
    label: String,
    onReturn: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 320.dp),
        shape = CircleShape,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
        shadowElevation = 4.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f, fill = false)
                    .clickable(onClick = onReturn)
                    .heightIn(min = 38.dp)
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                    .semantics { contentDescription = "Return to $label" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.onPrimaryContainer,
                )
                Text(
                    "Back to $label",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(34.dp).semantics { contentDescription = "Dismiss return button" },
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.onPrimaryContainer,
                )
            }
        }
    }
}
