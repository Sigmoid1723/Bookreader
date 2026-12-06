package com.sigmoid1723.bookreader

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.view.Window
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.FontFamily as EpubFontFamily
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi

internal enum class ReadingMode(val label: String) {
    PAGED("Paged"),
    CONTINUOUS("Continuous scroll"),
}

internal enum class ReadingFont(
    val label: String,
    val cssFamily: String?,
    val asset: String?,
    val fallback: String,
    val preview: FontFamily,
) {
    DEFAULT("Default", null, null, "serif", FontFamily.Serif),
    SERIF("Serif", "Noto Serif", "reader-fonts/NotoSerif-Regular.ttf", "serif", FontFamily.Serif),
    SANS_SERIF("Sans serif", "Noto Sans", "reader-fonts/NotoSans-Regular.ttf", "sans-serif", FontFamily.SansSerif),
}

internal enum class DisplayMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark");

    fun isDark(configuration: Configuration): Boolean = when (this) {
        SYSTEM -> configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        LIGHT -> false
        DARK -> true
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal data class Appearance(
    val percent: Int = 100,
    val theme: DisplayMode = DisplayMode.SYSTEM,
    val invertPdfColors: Boolean = false,
    val textMode: ReadingMode = ReadingMode.PAGED,
    val pdfMode: ReadingMode = ReadingMode.CONTINUOUS,
    val accent: Accent = Accent.GREEN,
    val secondary: Accent = Accent.PURPLE,
    val font: ReadingFont = ReadingFont.DEFAULT,
) {
    fun pageTheme(configuration: Configuration) = if (theme.isDark(configuration)) Theme.DARK else Theme.LIGHT

    fun preferences(configuration: Configuration, fixedLayout: Boolean = false) = EpubPreferences(
        fontSize = percent / 100.0, theme = pageTheme(configuration), scroll = false,
        fontFamily = font.cssFamily?.takeUnless { fixedLayout }?.let(::EpubFontFamily),
    )

    fun colors(configuration: Configuration): ColorScheme = accent.colors(theme.isDark(configuration), secondary)

    fun applyWindowAppearance(window: Window) {
        val configuration = window.context.resources.configuration
        window.setBackgroundDrawable(ColorDrawable(colors(configuration).background.toArgb()))
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !theme.isDark(configuration)
            isAppearanceLightNavigationBars = !theme.isDark(configuration)
        }
    }

    fun save(context: Context) {
        preferencesStore(context).edit()
            .putInt("size", percent).putString("theme", theme.name)
            .putBoolean("invert_pdf_colors", invertPdfColors)
            .putString("font_family", font.name)
            .putString("text_mode", textMode.name).putString("pdf_mode", pdfMode.name)
            .putString(ACCENT_KEY, accent.name).putString("secondary", secondary.name).apply()
    }

    companion object {
        const val ACCENT_KEY = "accent"

        fun preferencesStore(context: Context) = context.getSharedPreferences("epub", Context.MODE_PRIVATE)

        fun load(context: Context): Appearance {
            val prefs = preferencesStore(context)
            val savedTheme = prefs.getString("theme", null)
            val savedFont = prefs.getString("font_family", null)
            return Appearance(
                percent = prefs.getInt("size", 100).coerceIn(75, 200),
                theme = DisplayMode.entries.find { it.name == savedTheme } ?: DisplayMode.SYSTEM,
                invertPdfColors = prefs.getBoolean("invert_pdf_colors", false),
                textMode = ReadingMode.entries.find { it.name == prefs.getString("text_mode", null) }
                    ?: ReadingMode.PAGED,
                pdfMode = ReadingMode.entries.find { it.name == prefs.getString("pdf_mode", null) }
                    ?: ReadingMode.CONTINUOUS,
                accent = Accent.fromPreference(prefs.getString(ACCENT_KEY, null))
                    ?: if (savedTheme == "SEPIA") Accent.SEPIA else Accent.GREEN,
                secondary = Accent.fromPreference(prefs.getString("secondary", null)) ?: Accent.PURPLE,
                font = ReadingFont.entries.find { it.name == savedFont } ?: ReadingFont.DEFAULT,
            )
        }
    }
}

private val bookTypography = Typography(
    displaySmall = TextStyle(fontFamily = FontFamily.Serif, fontSize = 42.sp, lineHeight = 48.sp),
    headlineSmall = TextStyle(fontFamily = FontFamily.Serif, fontSize = 25.sp, lineHeight = 31.sp),
    titleLarge = TextStyle(fontFamily = FontFamily.Serif, fontSize = 22.sp, lineHeight = 28.sp),
)

@Composable
internal fun BookreaderTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val colors = appearance.colors(LocalConfiguration.current)
    MaterialTheme(colorScheme = colors, typography = bookTypography) {
        CompositionLocalProvider(
            LocalContentColor provides colors.onBackground, LocalAccent provides appearance.accent, content = content,
        )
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
    if (showReadingMode) {
        TextButton(onClick = { open = true }, shape = RoundedCornerShape(4.dp)) { Text("Appearance") }
    } else {
        OutlinedButton(
            onClick = { open = true },
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) { Text("Appearance") }
    }
    if (open) {
        val maximumHeight = LocalConfiguration.current.screenHeightDp.dp * .88f
        var choice by remember(appearance) { mutableStateOf(appearance) }
        Dialog(
            onDismissRequest = { open = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            BookreaderTheme(choice) {
                Surface(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        .heightIn(max = maximumHeight).widthIn(max = 460.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column {
                        Column(
                            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primaryContainer)
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        ) {
                            Text("Appearance", Modifier.semantics { heading() },
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Column(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemePicker(choice, appThemeOnly = !showFontSize) {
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
                                ReadingFontPicker(choice.font) { choice = choice.copy(font = it) }
                            }
                            if (showPdfInversion) {
                                HorizontalDivider()
                                PdfInversionPreview(choice.invertPdfColors) {
                                    choice = choice.copy(invertPdfColors = it)
                                }
                            }
                            HorizontalDivider()
                            AccentPicker("Primary color", choice.accent) { choice = choice.copy(accent = it) }
                            AccentPicker("Secondary color", choice.secondary) { choice = choice.copy(secondary = it) }
                            HighlightPreview(choice)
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
}

@Composable
private fun ReadingFontPicker(selected: ReadingFont, onSelect: (ReadingFont) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Font", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Row(Modifier.fillMaxWidth().selectableGroup().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (font in ReadingFont.entries) {
                val active = font == selected
                Box(
                    Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(shape)
                        .background(if (active) colors.primaryContainer else colors.surface)
                        .border(1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(font) })
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(font.label, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                        fontFamily = font.preview)
                }
            }
        }
    }
}

@Composable
private fun ReadingModePicker(mode: ReadingMode, onSelect: (ReadingMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column {
        Text("Reading mode", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Column(Modifier.selectableGroup().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (option in ReadingMode.entries) {
                val selected = option == mode
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) colors.primaryContainer else colors.surface)
                        .border(1.dp, if (selected) colors.primary else colors.outlineVariant, RoundedCornerShape(10.dp))
                        .selectable(selected, role = Role.RadioButton, onClick = { onSelect(option) })
                        .padding(horizontal = 12.dp, vertical = 4.dp),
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
private fun ThemePicker(choice: Appearance, appThemeOnly: Boolean, onSelect: (DisplayMode) -> Unit) {
    val configuration = LocalConfiguration.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (appThemeOnly) "App theme" else "Theme",
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (theme in DisplayMode.entries) {
                val active = theme == choice.theme
                val preview = choice.copy(theme = theme)
                val swatchColors = preview.colors(configuration)
                val pageTheme = preview.pageTheme(configuration)
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape)
                        .background(if (active) colors.primaryContainer else colors.surfaceContainer)
                        .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(theme) })
                        .padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(if (appThemeOnly) swatchColors.background else Color(pageTheme.backgroundColor))
                            .heightIn(min = 52.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aa",
                            Modifier.clearAndSetSemantics {},
                            fontFamily = FontFamily.Serif,
                            fontSize = 23.sp,
                            color = if (appThemeOnly) swatchColors.onBackground else Color(pageTheme.contentColor),
                        )
                        if (active) {
                            Box(
                                Modifier.align(Alignment.TopEnd).size(18.dp)
                                    .background(colors.primaryContainer, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = colors.onPrimaryContainer)
                            }
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxWidth().heightIn(min = 30.dp).padding(vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            theme.label,
                            textAlign = TextAlign.Center,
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
private fun AccentPicker(title: String, selected: Accent, onSelect: (Accent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = ((maxWidth + 4.dp) / (54.dp * fontScale + 4.dp)).toInt()
                .coerceIn(2, Accent.entries.size)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (row in Accent.entries.chunked(columns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (accent in row) {
                            val active = accent == selected
                            Column(
                                Modifier.weight(1f).heightIn(min = 56.dp).clip(shape)
                                    .background(if (active) colors.surfaceContainerHighest else colors.surface)
                                    .border(1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                                    .selectable(active, role = Role.RadioButton, onClick = { onSelect(accent) })
                                    .semantics { contentDescription = "$title: ${accent.label}" }
                                    .padding(horizontal = 2.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                            ) {
                                Box(
                                    Modifier.size(28.dp).background(accent.darkBrand, CircleShape)
                                        .border(1.dp, accent.lightBrand, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (active) Icon(Icons.Default.Check, null, Modifier.size(17.dp), tint = Color.White)
                                }
                                Text(accent.label, Modifier.clearAndSetSemantics {},
                                    style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun HighlightPreview(choice: Appearance) {
    val page = choice.pageTheme(LocalConfiguration.current)
    val shape = RoundedCornerShape(8.dp)
    val tint = choice.secondary.highlight.copy(alpha = SPEECH_HIGHLIGHT_ALPHA / 255f).compositeOver(Color(page.backgroundColor))
    Text("Read-aloud highlight", Modifier.background(tint, shape).padding(horizontal = 10.dp, vertical = 5.dp),
        color = Color(page.contentColor), style = MaterialTheme.typography.bodyMedium)
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun FontSizePreview(choice: Appearance, onSizeChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scale = choice.percent / 100f
    val pageTheme = choice.pageTheme(LocalConfiguration.current)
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
            Modifier.fillMaxWidth().background(Color(pageTheme.backgroundColor), pageShape)
                .border(1.dp, colors.outlineVariant, pageShape).padding(horizontal = 14.dp, vertical = 12.dp),
            fontFamily = choice.font.preview,
            fontSize = (16 * scale).sp,
            lineHeight = (22 * scale).sp,
            color = Color(pageTheme.contentColor),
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
