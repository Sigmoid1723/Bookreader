package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.Url

@OptIn(ExperimentalReadiumApi::class)
@Composable
internal fun ChaptersButton(publication: Publication, location: Locator?, onGo: (Link) -> Unit) {
    val entries = remember(publication) {
        buildList<Pair<Link, Int>> {
            fun append(links: List<Link>, depth: Int) {
                for (link in links) {
                    add(link to depth)
                    append(link.children, depth + 1)
                }
            }
            append(publication.tableOfContents.ifEmpty { publication.readingOrder }, 0)
        }
    }
    if (entries.isEmpty()) return

    var lastChosen by remember(publication) { mutableIntStateOf(-1) }
    val matching = remember(entries, location?.href) {
        entries.indices.filter { index ->
            val destination = Url(entries[index].first.url().toString().substringBefore('#'))
            location?.href?.isEquivalent(destination) == true
        }
    }
    LaunchedEffect(location?.href) {
        if (lastChosen !in matching) lastChosen = -1
    }
    val current = matching.firstOrNull { index ->
        val fragment = entries[index].first.url().toString().substringAfter('#', "")
        fragment.isNotEmpty() && fragment in location?.locations?.fragments.orEmpty()
    } ?: lastChosen.takeIf { it in matching } ?: matching.firstOrNull() ?: -1
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = !expanded }, Modifier.heightIn(min = 48.dp)) {
            Text("Chapters")
            Spacer(Modifier.width(6.dp))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null,
                Modifier.size(18.dp))
        }
        if (expanded) {
            val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
            val position = remember(gap) {
                object : PopupPositionProvider {
                    override fun calculatePosition(
                        anchorBounds: IntRect,
                        windowSize: IntSize,
                        layoutDirection: LayoutDirection,
                        popupContentSize: IntSize,
                    ): IntOffset {
                        val start = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left
                            else anchorBounds.right - popupContentSize.width
                        return IntOffset(
                            start.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                            (anchorBounds.top - popupContentSize.height - gap).coerceAtLeast(gap),
                        )
                    }
                }
            }
            Popup(position, onDismissRequest = { expanded = false }, properties = PopupProperties(focusable = true)) {
                val colors = MaterialTheme.colorScheme
                val screen = LocalConfiguration.current
                Surface(
                    Modifier.width((screen.screenWidthDp.dp - 24.dp).coerceIn(160.dp, 360.dp)),
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceContainerLow,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    shadowElevation = 8.dp,
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().background(colors.surfaceContainerHigh)
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Contents", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                            if (current >= 0) Text("${current + 1} of ${entries.size}", color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium)
                        }
                        LazyColumn(
                            Modifier.heightIn(max = (screen.screenHeightDp * .48f).dp)
                                .selectableGroup(),
                            state = rememberLazyListState((current - 1).coerceAtLeast(0)),
                            contentPadding = PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(entries.size) { index ->
                                val (link, depth) = entries[index]
                                val active = index == current
                                val shape = RoundedCornerShape(10.dp)
                                Row(
                                    Modifier.fillMaxWidth().clip(shape)
                                        .background(if (active) colors.primaryContainer else colors.surface)
                                        .selectable(active, role = Role.RadioButton) {
                                            lastChosen = index
                                            expanded = false
                                            onGo(link)
                                        }
                                        .heightIn(min = 48.dp)
                                        .padding(start = (12 + depth.coerceAtMost(4) * 10).dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(link.title?.takeIf { it.isNotBlank() } ?: "Section ${index + 1}",
                                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                                        color = if (active) colors.onPrimaryContainer else colors.onSurface)
                                    if (active) Icon(Icons.Default.Check, null, Modifier.size(18.dp),
                                        tint = colors.onPrimaryContainer)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
