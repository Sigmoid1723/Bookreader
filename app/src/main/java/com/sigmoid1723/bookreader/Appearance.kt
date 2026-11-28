package com.sigmoid1723.bookreader

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import android.content.Context
import android.view.Window
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi

@OptIn(ExperimentalReadiumApi::class)
internal data class Appearance(
    val percent: Int = 100,
    val theme: Theme = Theme.LIGHT,
    val invertPdfColors: Boolean = false,
) {
    fun preferences() = EpubPreferences(fontSize = percent / 100.0, theme = theme)

    val colors: ColorScheme get() = when (theme) {
        Theme.LIGHT -> LightColors
        Theme.DARK -> DarkColors
        Theme.SEPIA -> SepiaColors
    }

    fun applySystemBars(window: Window) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = theme != Theme.DARK
            isAppearanceLightNavigationBars = theme != Theme.DARK
        }
    }

    fun save(context: Context) {
        context.getSharedPreferences("epub", Context.MODE_PRIVATE).edit()
            .putInt("size", percent).putString("theme", theme.name)
            .putBoolean("invert_pdf_colors", invertPdfColors).apply()
    }

    companion object {
        fun load(context: Context): Appearance {
            val prefs = context.getSharedPreferences("epub", Context.MODE_PRIVATE)
            return Appearance(
                percent = prefs.getInt("size", 100).coerceIn(75, 200),
                theme = Theme.entries.find { it.name == prefs.getString("theme", null) } ?: Theme.LIGHT,
                invertPdfColors = prefs.getBoolean("invert_pdf_colors", false),
            )
        }
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF205847), onPrimary = Color(0xFFFBF8F0),
    primaryContainer = Color(0xFFDCE9DC), onPrimaryContainer = Color(0xFF16382E),
    secondaryContainer = Color(0xFFE0EADB), onSecondaryContainer = Color(0xFF203C30),
    secondary = Color(0xFF806831), tertiary = Color(0xFF884E3D), onTertiary = Color(0xFFFFF8F3),
    background = Color(0xFFFBF8F0), onBackground = Color(0xFF202F2D),
    surface = Color(0xFFFBF8F0), onSurface = Color(0xFF202F2D), onSurfaceVariant = Color(0xFF4B5751),
    surfaceContainer = Color(0xFFF1EEE4), surfaceContainerHigh = Color(0xFFEBE8DD),
    outline = Color(0xFF707D73), outlineVariant = Color(0xFFD2D6CC),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA0D9BF), onPrimary = Color(0xFF16382E),
    primaryContainer = Color(0xFF294738), onPrimaryContainer = Color(0xFFC7EBD8),
    secondaryContainer = Color(0xFF34483D), onSecondaryContainer = Color(0xFFDBE9DB),
    secondary = Color(0xFFD8BC81), tertiary = Color(0xFFF1B6A1), onTertiary = Color(0xFF4F2B20),
    background = Color(0xFF151C1A), onBackground = Color(0xFFE1EAE4),
    surface = Color(0xFF151C1A), onSurface = Color(0xFFE1EAE4), onSurfaceVariant = Color(0xFFBCCBC2),
    surfaceContainer = Color(0xFF232D29), surfaceContainerHigh = Color(0xFF2B3732),
    outline = Color(0xFF8A9B91), outlineVariant = Color(0xFF424F49),
)

private val SepiaColors = lightColorScheme(
    primary = Color(0xFF605027), onPrimary = Color(0xFFFFF4DA),
    primaryContainer = Color(0xFFE8DCB8), onPrimaryContainer = Color(0xFF47371A),
    secondaryContainer = Color(0xFFEADDBE), onSecondaryContainer = Color(0xFF4B3919),
    secondary = Color(0xFF806831), tertiary = Color(0xFF894B36), onTertiary = Color(0xFFFFF4DA),
    background = Color(0xFFF4ECD8), onBackground = Color(0xFF3F3423),
    surface = Color(0xFFF4ECD8), onSurface = Color(0xFF3F3423), onSurfaceVariant = Color(0xFF5C4F3B),
    surfaceContainer = Color(0xFFEEE1C6), surfaceContainerHigh = Color(0xFFE8D9BC),
    outline = Color(0xFF7D6E55), outlineVariant = Color(0xFFD2C3A5),
)

private val bookTypography = Typography(
    displaySmall = TextStyle(fontFamily = FontFamily.Serif, fontSize = 42.sp, lineHeight = 48.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.Serif, fontSize = 25.sp, lineHeight = 31.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Serif, fontSize = 22.sp, lineHeight = 28.sp),
)

@Composable
internal fun BookreaderTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val colors = appearance.colors
    MaterialTheme(colorScheme = colors, typography = bookTypography) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}

@Composable
internal fun AppearanceButton(
    appearance: Appearance,
    onApply: (Appearance) -> Unit,
    showFontSize: Boolean = false,
    showPdfInversion: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Appearance") }
    if (open) {
        var choice by remember(appearance) { mutableStateOf(appearance) }
        AlertDialog(onDismissRequest = { open = false }, title = { Text("Appearance") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val preview = choice.colors
                Column(Modifier.fillMaxWidth().background(preview.background, RoundedCornerShape(14.dp)).padding(18.dp)) {
                    Text(if (showPdfInversion) "Theme preview" else "A page from your book",
                        fontFamily = FontFamily.Serif, color = preview.onBackground,
                        fontSize = (18 * choice.percent / 100f).sp, lineHeight = (24 * choice.percent / 100f).sp)
                }
                Spacer(Modifier.height(12.dp))
                if (showFontSize) {
                    Stepper("Font size", "${choice.percent}%", choice.percent > 75, choice.percent < 200) {
                        choice = choice.copy(percent = choice.percent + 25 * it)
                    }
                }
                Column(Modifier.selectableGroup()) {
                    for (theme in Theme.entries) {
                        val selected = theme == choice.theme
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = Role.RadioButton, onClick = { choice = choice.copy(theme = theme) }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected, onClick = null)
                            Text(theme.name.lowercase().replaceFirstChar { it.uppercase() }, Modifier.padding(start = 12.dp))
                        }
                    }
                }
                if (showPdfInversion) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(choice.invertPdfColors, role = Role.Switch) {
                                choice = choice.copy(invertPdfColors = it)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Invert page colors", Modifier.weight(1f).padding(end = 12.dp))
                        Switch(checked = choice.invertPdfColors, onCheckedChange = null)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { open = false; onApply(choice) }) { Text("Apply") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
    }
}

@Composable
internal fun Stepper(label: String, value: String, canDecrease: Boolean, canIncrease: Boolean, step: (Int) -> Unit) {
    Text(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { step(-1) }, enabled = canDecrease,
            modifier = Modifier.semantics { contentDescription = "Decrease ${label.lowercase()}" }) { Text("−") }
        Text(value)
        TextButton(onClick = { step(1) }, enabled = canIncrease,
            modifier = Modifier.semantics { contentDescription = "Increase ${label.lowercase()}" }) { Text("+") }
    }
}
