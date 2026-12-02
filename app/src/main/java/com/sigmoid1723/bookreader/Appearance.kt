package com.sigmoid1723.bookreader

import android.content.Context
import android.view.Window
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi

internal enum class ReadingMode(val label: String) {
    PAGED("Paged"),
    CONTINUOUS("Continuous scroll"),
}

@OptIn(ExperimentalReadiumApi::class)
internal data class Appearance(
    val percent: Int = 100,
    val theme: Theme = Theme.LIGHT,
    val invertPdfColors: Boolean = false,
    val textMode: ReadingMode = ReadingMode.PAGED,
    val pdfMode: ReadingMode = ReadingMode.CONTINUOUS,
) {
    fun preferences() = EpubPreferences(
        fontSize = percent / 100.0, theme = theme, scroll = textMode == ReadingMode.CONTINUOUS,
    )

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
            .putBoolean("invert_pdf_colors", invertPdfColors)
            .putString("text_mode", textMode.name).putString("pdf_mode", pdfMode.name).apply()
    }

    companion object {
        fun load(context: Context): Appearance {
            val prefs = context.getSharedPreferences("epub", Context.MODE_PRIVATE)
            return Appearance(
                percent = prefs.getInt("size", 100).coerceIn(75, 200),
                theme = Theme.entries.find { it.name == prefs.getString("theme", null) } ?: Theme.LIGHT,
                invertPdfColors = prefs.getBoolean("invert_pdf_colors", false),
                textMode = ReadingMode.entries.find { it.name == prefs.getString("text_mode", null) }
                    ?: ReadingMode.PAGED,
                pdfMode = ReadingMode.entries.find { it.name == prefs.getString("pdf_mode", null) }
                    ?: ReadingMode.CONTINUOUS,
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
@OptIn(ExperimentalReadiumApi::class)
internal fun AppearanceButton(
    appearance: Appearance,
    onApply: (Appearance) -> Unit,
    showFontSize: Boolean = false,
    showPdfInversion: Boolean = false,
    showReadingMode: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Appearance") }
    if (open) {
        var choice by remember(appearance) { mutableStateOf(appearance) }
        Dialog(
            onDismissRequest = { open = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = 460.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
            ) {
                Column {
                    Text(
                        "Appearance",
                        Modifier.padding(start = 22.dp, top = 21.dp, end = 22.dp, bottom = 12.dp)
                            .semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                            .padding(start = 22.dp, end = 22.dp, bottom = 18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ThemePicker(choice.theme, appThemeOnly = !showFontSize) {
                            choice = choice.copy(theme = it)
                        }
                        if (showReadingMode) {
                            HorizontalDivider()
                            ReadingModePicker(if (showPdfInversion) choice.pdfMode else choice.textMode) {
                                choice = if (showPdfInversion) choice.copy(pdfMode = it) else choice.copy(textMode = it)
                            }
                        }
                        if (showFontSize) {
                            HorizontalDivider()
                            FontSizePreview(choice) { choice = choice.copy(percent = it) }
                        }
                        if (showPdfInversion) {
                            HorizontalDivider()
                            PdfInversionPreview(choice.invertPdfColors) {
                                choice = choice.copy(invertPdfColors = it)
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    ) {
                        TextButton(onClick = { open = false }) { Text("Cancel") }
                        Button(
                            onClick = {
                                open = false
                                onApply(choice)
                            },
                            modifier = Modifier.widthIn(min = 92.dp),
                        ) { Text("Apply") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingModePicker(mode: ReadingMode, onSelect: (ReadingMode) -> Unit) {
    Column {
        Text("Reading mode", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup().padding(top = 4.dp)) {
            for (option in ReadingMode.entries) {
                val selected = option == mode
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .selectable(selected, role = Role.RadioButton, onClick = { onSelect(option) })
                        .padding(end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(option.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    RadioButton(selected = selected, onClick = null)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun ThemePicker(selected: Theme, appThemeOnly: Boolean, onSelect: (Theme) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (appThemeOnly) "App theme" else "Theme",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (theme in listOf(Theme.LIGHT, Theme.SEPIA, Theme.DARK)) {
                val active = theme == selected
                val swatchColors = Appearance(theme = theme).colors
                Column(
                    Modifier.weight(1f).clip(shape)
                        .background(if (active) colors.primaryContainer else colors.surfaceContainer)
                        .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(theme) })
                        .padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(if (appThemeOnly) swatchColors.background else Color(theme.backgroundColor))
                            .heightIn(min = 52.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aa",
                            Modifier.clearAndSetSemantics {},
                            fontFamily = FontFamily.Serif,
                            fontSize = 23.sp,
                            color = if (appThemeOnly) swatchColors.onBackground else Color(theme.contentColor),
                        )
                    }
                    Row(
                        Modifier.heightIn(min = 30.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (active) Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = colors.onPrimaryContainer)
                        Text(
                            theme.name.lowercase().replaceFirstChar { it.uppercase() },
                            color = if (active) colors.onPrimaryContainer else colors.onSurface,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun FontSizePreview(choice: Appearance, onSizeChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scale = choice.percent / 100f
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Font size",
                Modifier.weight(1f).padding(end = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
            )
            Row(
                Modifier.background(colors.surfaceContainer, CircleShape)
                    .border(1.dp, colors.outlineVariant, CircleShape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onSizeChange(choice.percent - 25) },
                    enabled = choice.percent > 75,
                    modifier = Modifier.semantics { contentDescription = "Decrease font size" },
                ) { Text("−", fontSize = 21.sp) }
                Text(
                    "${choice.percent}%",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                )
                IconButton(
                    onClick = { onSizeChange(choice.percent + 25) },
                    enabled = choice.percent < 200,
                    modifier = Modifier.semantics { contentDescription = "Increase font size" },
                ) { Text("+", fontSize = 21.sp) }
            }
        }
        val pageShape = RoundedCornerShape(10.dp)
        Text(
            "The path followed the river into the hills.",
            Modifier.fillMaxWidth().background(Color(choice.theme.backgroundColor), pageShape)
                .border(1.dp, colors.outlineVariant, pageShape).padding(horizontal = 14.dp, vertical = 12.dp),
            fontFamily = FontFamily.Serif,
            fontSize = (16 * scale).sp,
            lineHeight = (22 * scale).sp,
            color = Color(choice.theme.contentColor),
        )
    }
}

@Composable
private fun PdfInversionPreview(inverted: Boolean, onToggle: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pageShape = RoundedCornerShape(5.dp)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .toggleable(inverted, role = Role.Switch, onValueChange = onToggle)
            .heightIn(min = 56.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(
            Modifier.size(width = 34.dp, height = 44.dp)
                .background(if (inverted) Color.Black else Color.White, pageShape)
                .border(1.dp, colors.outline, pageShape).padding(7.dp)
        ) {
            val ink = if (inverted) Color.White else Color.Black
            drawRect(ink.copy(alpha = 0.65f), size = Size(size.width, size.height * 0.38f))
            repeat(3) { index ->
                val y = size.height * (0.55f + 0.16f * index)
                val end = if (index == 2) size.width * 0.6f else size.width
                drawLine(ink, Offset(0f, y), Offset(end, y), strokeWidth = 1.dp.toPx())
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Invert page colors", style = MaterialTheme.typography.titleSmall)
            Text("Reverse colors on PDF pages.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = inverted, onCheckedChange = null)
    }
}
