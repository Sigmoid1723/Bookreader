package com.sigmoid1723.bookreader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Apply the pressed state immediately. Only the release eases back into place.
internal fun Modifier.tactileScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.975f,
): Modifier = composed {
    val motion = rememberMotionEnabled()
    val pressed by interactionSource.collectIsPressedAsState()
    val scaleState = animateFloatAsState(
        targetValue = if (pressed && motion) pressedScale else 1f,
        animationSpec = tween(if (motion && !pressed) 85 else 0),
        label = "tactileScale",
    )
    this.graphicsLayer {
        val scale = scaleState.value
        scaleX = scale
        scaleY = scale
    }
}

internal data class SegmentedTabItem(
    val label: String,
    val badgeCount: Int? = null,
)

internal val SegmentedTabsHeight = 40.dp

/**
 * Stark, typography-led segmented switcher (zero gradients, zero icon clutter).
 * Uses crisp solid surface contrast and an elevated pill.
 */
@Composable
internal fun SegmentedTabs(
    items: List<SegmentedTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(10.dp)
    val thumbShape = RoundedCornerShape(7.dp)
    val pad = 3.dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(SegmentedTabsHeight)
            .clip(trackShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.85f), trackShape)
            .padding(pad),
    ) {
        val count = items.size.coerceAtLeast(1)
        val tabWidth = maxWidth / count
        val targetOffset = tabWidth * selectedIndex.coerceIn(0, count - 1)

        // Crisp elevated matte thumb with hairline border and solid primary accent bar
        Box(
            modifier = Modifier
                .offset(x = targetOffset)
                .width(tabWidth)
                .fillMaxHeight()
                .shadow(elevation = 2.dp, shape = thumbShape)
                .clip(thumbShape)
                .background(colors.surfaceContainerLowest)
                .border(1.dp, colors.outlineVariant, thumbShape),
        ) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp, vertical = 2.dp)
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(CircleShape)
                    .background(colors.primary),
            )
        }

        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            items.forEachIndexed { index, item ->
                val active = index == selectedIndex
                val contentTint = if (active) colors.onSurface else colors.onSurfaceVariant
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(thumbShape)
                        .clickable(enabled = enabled, role = Role.Tab) { onSelect(index) }
                        .semantics { selected = active }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = contentTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.badgeCount != null && item.badgeCount > 0) {
                        Text(
                            text = item.badgeCount.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (active) colors.primary else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Tactile primary action button with immediate press feedback and crisp flat geometry.
 */
@Composable
internal fun TactilePrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        modifier = modifier.tactileScale(interaction, pressedScale = 0.975f),
        shape = RoundedCornerShape(10.dp),
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 1.dp,
            pressedElevation = 0.dp,
        ),
        contentPadding = contentPadding,
        content = content,
    )
}
