package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.json.JSONObject
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

internal data class SavedListeningTarget(
    val locator: Locator,
    val locationLabel: String,
) {
    val buttonLabel: String
        get() = if (locationLabel.isNotBlank()) "Resume · $locationLabel" else "Resume"

    val contentDescription: String
        get() = if (locationLabel.isNotBlank()) "Resume read aloud from $locationLabel" else "Resume read aloud"
}

@OptIn(ExperimentalReadiumApi::class)
internal object SpeechResume {
    const val SLEEP_WORD_OFFSET = "speechSleepWordOffset"

    fun parseSavedLocator(raw: String?): Locator? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Locator.fromJSON(JSONObject(raw)) }.getOrNull()
    }

    fun savedWordOffset(locator: Locator): Int =
        ((locator.locations[SLEEP_WORD_OFFSET] as? Number)?.toInt() ?: 0).coerceAtLeast(0)

    fun pdfPage(locator: Locator): Int? =
        locator.href.toString()
            .removePrefix("page-")
            .removeSuffix(".html")
            .toIntOrNull()
            ?.takeIf { it > 0 }

    fun isPdfBookmarkReachable(saved: Locator, totalPages: Int): Boolean {
        val targetPage = pdfPage(saved) ?: return false
        return targetPage in 1..totalPages
    }

    fun isPdfBookmarkOnPage(saved: Locator, currentPage: Int, totalPages: Int): Boolean {
        val targetPage = pdfPage(saved) ?: return false
        return targetPage in 1..totalPages && targetPage == currentPage
    }

    fun isSameResource(saved: Locator, current: Locator?): Boolean =
        current != null && saved.href.removeFragment().isEquivalent(current.href.removeFragment())

    fun locationLabel(
        publication: Publication?,
        saved: Locator,
        current: Locator?,
        fixedLayout: Boolean,
        pdfPages: Int,
    ): String {
        if (pdfPages > 0) {
            return pdfPage(saved)?.let { "Page $it" }.orEmpty()
        }
        val opened = publication ?: return ""
        val title = chapterTitleForLocator(opened, saved, fixedLayout)
        if (isSameResource(saved, current) && !fixedLayout) {
            val pct = (saved.locations.totalProgression ?: saved.locations.progression)
                ?.let { (it.coerceIn(0.0, 1.0) * 100).roundToInt() }
            return if (pct != null) "$title ($pct%)" else title
        }
        return title
    }
}

@Composable
internal fun ResumeListeningChip(
    target: SavedListeningTarget,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
        shape = RoundedCornerShape(8.dp),
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.3f)),
    ) {
        Row(
            Modifier
                .clickable(onClick = onClick)
                .heightIn(min = 36.dp)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .semantics { contentDescription = target.contentDescription },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = colors.onPrimaryContainer,
            )
            Text(
                target.buttonLabel,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun BackToPlayingPill(
    paused: Boolean,
    onReturn: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val label = if (paused) "Back to listening" else "Back to playing"
    Surface(
        modifier = Modifier.padding(horizontal = 16.dp).widthIn(max = 260.dp),
        shape = CircleShape,
        color = colors.primaryContainer,
        contentColor = colors.onPrimaryContainer,
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.35f)),
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier
                .clickable(onClick = onReturn)
                .heightIn(min = 38.dp)
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .semantics { contentDescription = label },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (!paused) {
                AnimatedAudioWave(
                    playing = true,
                    color = colors.onPrimaryContainer,
                    modifier = Modifier.size(width = 16.dp, height = 14.dp),
                )
            } else {
                Icon(
                    painterResource(R.drawable.speaker),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = colors.onPrimaryContainer,
                )
            }
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onPrimaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
