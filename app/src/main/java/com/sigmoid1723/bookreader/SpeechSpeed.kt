package com.sigmoid1723.bookreader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import kotlin.math.abs
import kotlin.math.roundToInt

internal object SpeechSpeed {
    const val MIN = 0.5f
    const val MAX = 5.0f
    const val STEP = 0.05f
    const val DEFAULT = 1.0f
    private const val STEPS_PER_UNIT = 20
    private const val MIN_STEPS = 10
    private const val MAX_STEPS = 100

    val PRESETS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    val QUICK_CHIPS = listOf(0.5f, 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 4.0f, 5.0f)

    fun sanitize(value: Float): Float {
        if (!value.isFinite()) return DEFAULT
        val steps = (value.coerceIn(MIN, MAX) * STEPS_PER_UNIT)
            .roundToInt()
            .coerceIn(MIN_STEPS, MAX_STEPS)
        return steps / STEPS_PER_UNIT.toFloat()
    }

    fun stepBy(current: Float, deltaSteps: Int): Float {
        val base = (sanitize(current) * STEPS_PER_UNIT).roundToInt()
        val next = (base + deltaSteps).coerceIn(MIN_STEPS, MAX_STEPS)
        return next / STEPS_PER_UNIT.toFloat()
    }

    fun isPreset(value: Float): Boolean {
        val clean = sanitize(value)
        return PRESETS.any { abs(it - clean) < 0.001f }
    }

    fun format(value: Float): String {
        val hundredths = (sanitize(value) * 100f).roundToInt()
        val whole = hundredths / 100
        val frac = hundredths % 100
        return when {
            frac == 0 -> "${whole}×"
            frac % 10 == 0 -> "${whole}.${frac / 10}×"
            else -> "${whole}.${frac.toString().padStart(2, '0')}×"
        }
    }

    fun format(value: Double): String = format(value.toFloat())
}

@Composable
internal fun CustomSpeedDialog(
    currentSpeed: Float,
    onApply: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val compactHeight = LocalConfiguration.current.screenHeightDp < 480
    var draft by remember(currentSpeed) { mutableFloatStateOf(SpeechSpeed.sanitize(currentSpeed)) }
    val canDecrease = draft > SpeechSpeed.MIN + 0.001f
    val canIncrease = draft < SpeechSpeed.MAX - 0.001f

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = !compactHeight),
        modifier = if (compactHeight) Modifier.padding(horizontal = 24.dp, vertical = 8.dp).widthIn(max = 460.dp)
            else Modifier,
        shape = RoundedCornerShape(16.dp),
        containerColor = colors.surfaceContainerLow,
        title = { Text("Custom speed", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(if (compactHeight) 8.dp else 12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalIconButton(
                        onClick = { draft = SpeechSpeed.stepBy(draft, -1) },
                        enabled = canDecrease,
                        shape = CircleShape,
                        modifier = Modifier.size(if (compactHeight) 40.dp else 44.dp)
                            .semantics { contentDescription = "Decrease speech speed" },
                    ) {
                        Text(
                            "−",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            SpeechSpeed.format(draft),
                            modifier = Modifier.semantics { contentDescription = "Selected speed ${SpeechSpeed.format(draft)}" },
                            style = (if (compactHeight) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall)
                                .copy(fontFeatureSettings = "tnum"),
                            color = colors.primary,
                            maxLines = 1,
                        )
                        Text(
                            "0.5× to 5× · 0.05× steps",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    FilledTonalIconButton(
                        onClick = { draft = SpeechSpeed.stepBy(draft, 1) },
                        enabled = canIncrease,
                        shape = CircleShape,
                        modifier = Modifier.size(if (compactHeight) 40.dp else 44.dp)
                            .semantics { contentDescription = "Increase speech speed" },
                    ) {
                        Text(
                            "+",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Slider(
                    value = draft,
                    onValueChange = { draft = SpeechSpeed.sanitize(it) },
                    valueRange = SpeechSpeed.MIN..SpeechSpeed.MAX,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = "Speech speed slider"
                        stateDescription = SpeechSpeed.format(draft)
                    },
                )

                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(if (compactHeight) 6.dp else 8.dp)) {
                    val chipShape = RoundedCornerShape(8.dp)
                    val perRow = if (compactHeight) 8 else 4
                    SpeechSpeed.QUICK_CHIPS.chunked(perRow).forEach { row ->
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(if (compactHeight) 5.dp else 8.dp),
                        ) {
                            row.forEach { preset ->
                                val active = abs(draft - preset) < 0.001f
                                Box(
                                    modifier = Modifier.weight(1f).heightIn(min = if (compactHeight) 36.dp else 42.dp)
                                        .clip(chipShape)
                                        .background(if (active) colors.primaryContainer else colors.surfaceContainer)
                                        .border(
                                            width = if (active) 1.5.dp else 1.dp,
                                            color = if (active) colors.primary else colors.outlineVariant,
                                            shape = chipShape,
                                        )
                                        .selectable(active, role = Role.RadioButton, onClick = { draft = preset })
                                        .padding(horizontal = if (compactHeight) 2.dp else 4.dp, vertical = if (compactHeight) 6.dp else 8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        SpeechSpeed.format(preset),
                                        style = (if (compactHeight) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge)
                                            .copy(fontFeatureSettings = "tnum"),
                                        color = if (active) colors.onPrimaryContainer else colors.onSurface,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }

                Text(
                    "Rates above 2× depend on your Android speech engine.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shape = RoundedCornerShape(10.dp)) { Text("Cancel") }
        },
        confirmButton = {
            Button(
                onClick = { onApply(draft) },
                shape = RoundedCornerShape(10.dp),
            ) { Text("Apply") }
        },
    )
}
