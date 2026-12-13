package com.sigmoid1723.bookreader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val SceneEdge = GenericShape { size, _ ->
    moveTo(size.height * 0.30f, 0f)
    lineTo(size.width, 0f)
    lineTo(size.width, size.height)
    lineTo(0f, size.height)
    close()
}

@Composable
internal fun ScenicActionCard(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    prominent: Boolean = false,
    enabled: Boolean = true,
    busy: Boolean = false,
    icon: @Composable () -> Unit = { Icon(Icons.Filled.Add, null, Modifier.size(20.dp)) },
) {
    val accent = LocalAccent.current
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val inactive = !enabled && !busy
    Surface(
        onClick = onClick,
        enabled = enabled && !busy,
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().tactileScale(interaction, .985f).semantics { role = Role.Button },
        shape = RoundedCornerShape(if (prominent) 16.dp else 12.dp),
        color = if (inactive) colors.surfaceContainerHigh else accent.darkBrand,
        contentColor = if (inactive) colors.onSurfaceVariant else Color.White,
        border = BorderStroke(1.dp, if (inactive) colors.outlineVariant else accent.lightBrand.copy(alpha = .36f)),
        shadowElevation = if (prominent) 5.dp else 2.dp,
    ) {
        // Measure the label first. The illustration yields its space to large type and long labels.
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.padding(start = 10.dp, top = 10.dp, bottom = 10.dp)
                    .size(if (prominent) 36.dp else 28.dp)
                    .background(if (inactive) colors.surfaceContainer else accent.lightBrand, RoundedCornerShape(9.dp)),
                contentAlignment = Alignment.Center,
            ) {
                CompositionLocalProvider(LocalContentColor provides if (inactive) colors.onSurfaceVariant else accent.darkBrand) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = accent.darkBrand, strokeWidth = 2.dp)
                    else icon()
                }
            }
            Text(
                label,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                style = if (prominent) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!inactive && !busy) {
                val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                AnimatedThemeScene(
                    accent = accent,
                    secondary = LocalSecondaryAccent.current,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .graphicsLayer { scaleX = if (rtl) -1f else 1f }.clip(SceneEdge),
                    layout = CardLayout.Action,
                )
            }
        }
    }
}

@Composable
internal fun ReadingTray(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val accent = LocalAccent.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(13.dp),
        color = accent.darkBrand,
        contentColor = Color.White,
        border = BorderStroke(1.dp, accent.lightBrand.copy(alpha = .46f)),
        shadowElevation = 4.dp,
    ) {
        Box(Modifier.readerScenery(accent.darkBrand, strength = .14f)) { content() }
    }
}

// Measure the label and actions first. A long title can take the entire row.
@Composable
internal fun RowScope.ReadingTrayArt() {
    ReaderIllustration(
        modifier = Modifier.weight(1f, fill = false).width(64.dp).height(24.dp),
        onCard = true, showSky = true,
    )
}
