package com.sigmoid1723.bookreader

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.text.format.Formatter
import android.view.Window
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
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
    val description: String,
    val cssFamily: String?,
    val asset: String?,
    val fallback: String,
    val preview: FontFamily,
) {
    DEFAULT("Default", "Book’s original typeface", null, null, "serif", FontFamily.Serif),
    SERIF("Serif", "Noto Serif · Editorial reading", "Noto Serif", "reader-fonts/NotoSerif-Regular.ttf", "serif", FontFamily.Serif),
    BOOK_SERIF("Book serif", "Crimson Text · Classic print", "Crimson Text", "reader-fonts/CrimsonText-Regular.ttf", "serif", FontFamily.Serif),
    SANS_SERIF("Sans serif", "Noto Sans · Clean geometric", "Noto Sans", "reader-fonts/NotoSans-Regular.ttf", "sans-serif", FontFamily.SansSerif),
    HYPERLEGIBLE("Hyperlegible", "Atkinson Hyperlegible · High clarity", "Atkinson Hyperlegible", "reader-fonts/AtkinsonHyperlegible-Regular.ttf", "sans-serif", FontFamily.SansSerif),
}

internal enum class LineSpacing(
    val label: String,
    val activeLabel: String,
    val cssLineHeight: Double?,
    val previewMultiplier: Float,
) {
    DEFAULT("Auto", "Book default", null, 1.38f),
    COMPACT("1.2×", "1.2×", 1.2, 1.2f),
    COMFORTABLE("1.5×", "1.5×", 1.5, 1.5f),
    WIDE("1.8×", "1.8×", 1.8, 1.8f),
}

internal enum class PageMargins(
    val label: String,
    val readiumFactor: Double?,
    val scrollPaddingPx: Int?,
    val previewPaddingDp: Int,
) {
    NARROW("Narrow", 0.5, 4, 6),
    STANDARD("Standard", null, null, 14),
    WIDE("Wide", 1.5, 28, 22),
    EXTRA_WIDE("Extra", 2.0, 44, 30),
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

internal enum class PageTone(
    val label: String,
    val description: String,
) {
    LIGHT("Light", "Paper"),
    DARK("Dark", "Night"),
    SEPIA("Warm", "Sepia");

    companion object {
        fun fromPreference(saved: String?, fallbackTheme: DisplayMode = DisplayMode.LIGHT): PageTone = when (saved) {
            LIGHT.name -> LIGHT
            DARK.name -> DARK
            SEPIA.name, "WARM" -> SEPIA
            "MATCH_APP" -> if (fallbackTheme == DisplayMode.DARK) DARK else LIGHT
            else -> LIGHT
        }
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal data class Appearance(
    val percent: Int = 100,
    val theme: DisplayMode = DisplayMode.LIGHT,
    val invertPdfColors: Boolean = false,
    val textMode: ReadingMode = ReadingMode.PAGED,
    val pdfMode: ReadingMode = ReadingMode.CONTINUOUS,
    val accent: Accent = Accent.GREEN,
    val secondary: Accent = Accent.SEPIA,
    val font: ReadingFont = ReadingFont.DEFAULT,
    val customFontId: String? = null,
    val lineSpacing: LineSpacing = LineSpacing.DEFAULT,
    val pageMargins: PageMargins = PageMargins.STANDARD,
    val pageTone: PageTone = PageTone.LIGHT,
) {
    fun activeCustomFont(context: Context): CustomFont? = CustomFonts.findValid(context, customFontId)

    fun pageTheme(configuration: Configuration, fixedLayout: Boolean = false): Theme = when {
        fixedLayout -> if (theme.isDark(configuration)) Theme.DARK else Theme.LIGHT
        pageTone == PageTone.DARK -> Theme.DARK
        pageTone == PageTone.SEPIA -> Theme.SEPIA
        else -> Theme.LIGHT
    }

    fun preferences(
        configuration: Configuration,
        fixedLayout: Boolean = false,
        customFont: CustomFont? = null,
    ) = EpubPreferences(
        fontSize = percent / 100.0,
        theme = pageTheme(configuration, fixedLayout),
        scroll = false,
        fontFamily = (customFont?.cssFamily ?: font.cssFamily)?.takeUnless { fixedLayout }?.let(::EpubFontFamily),
        lineHeight = lineSpacing.cssLineHeight?.takeUnless { fixedLayout },
        publisherStyles = if (!fixedLayout && lineSpacing.cssLineHeight != null) false else null,
        pageMargins = pageMargins.readiumFactor?.takeUnless { fixedLayout },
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
            .apply {
                if (customFontId != null) putString("custom_font_id", customFontId)
                else remove("custom_font_id")
            }
            .putString("line_spacing", lineSpacing.name)
            .putString("page_margins", pageMargins.name)
            .putString("page_tone", pageTone.name)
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
            val savedCustomFontId = prefs.getString("custom_font_id", null)
                ?.takeIf { CustomFonts.findValid(context, it) != null }
            val resolvedTheme = DisplayMode.entries.find { it.name == savedTheme } ?: DisplayMode.LIGHT
            return Appearance(
                percent = prefs.getInt("size", 100).coerceIn(75, 200),
                theme = resolvedTheme,
                invertPdfColors = prefs.getBoolean("invert_pdf_colors", false),
                textMode = ReadingMode.entries.find { it.name == prefs.getString("text_mode", null) }
                    ?: ReadingMode.PAGED,
                pdfMode = ReadingMode.entries.find { it.name == prefs.getString("pdf_mode", null) }
                    ?: ReadingMode.CONTINUOUS,
                accent = Accent.fromPreference(prefs.getString(ACCENT_KEY, null))
                    ?: if (savedTheme == "SEPIA") Accent.SEPIA else Accent.GREEN,
                secondary = Accent.fromPreference(prefs.getString("secondary", null)) ?: Accent.SEPIA,
                font = ReadingFont.entries.find { it.name == savedFont } ?: ReadingFont.DEFAULT,
                customFontId = savedCustomFontId,
                lineSpacing = LineSpacing.entries.find { it.name == prefs.getString("line_spacing", null) }
                    ?: LineSpacing.DEFAULT,
                pageMargins = PageMargins.entries.find { it.name == prefs.getString("page_margins", null) }
                    ?: PageMargins.STANDARD,
                pageTone = PageTone.fromPreference(prefs.getString("page_tone", null), resolvedTheme),
            )
        }
    }
}

private val bookTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontSize = 12.5.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontFeatureSettings = "tnum",
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.2.sp,
        fontFeatureSettings = "tnum",
    ),
)

@Composable
internal fun BookreaderTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val dark = appearance.theme.isDark(configuration)
    val colors = remember(appearance.accent, appearance.secondary, dark) {
        appearance.accent.colors(dark, appearance.secondary)
    }
    MaterialTheme(colorScheme = colors, typography = bookTypography) {
        CompositionLocalProvider(
            LocalContentColor provides colors.onBackground,
            LocalDarkAppearance provides dark,
            LocalAccent provides appearance.accent,
            LocalSecondaryAccent provides appearance.secondary,
            content = content,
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
    var open by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    OutlinedButton(
        onClick = { open = true },
        interactionSource = interaction,
        modifier = Modifier.heightIn(min = 40.dp).tactileScale(interaction, 0.96f),
        shape = RoundedCornerShape(if (showReadingMode) 8.dp else 10.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ),
        contentPadding = PaddingValues(horizontal = if (showReadingMode) 12.dp else 10.dp, vertical = 6.dp),
    ) {
        Text("Appearance", style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
    if (open) {
        val context = LocalContext.current
        val configuration = LocalConfiguration.current
        val scope = rememberCoroutineScope()
        val maximumHeight = configuration.screenHeightDp.dp * .88f
        var choice by remember(appearance) { mutableStateOf(appearance) }
        var customFonts by remember { mutableStateOf(CustomFonts.list(context)) }
        var installingFont by remember { mutableStateOf(false) }
        var fontError by remember { mutableStateOf<String?>(null) }

        fun installFontUris(uris: List<Uri>) {
            if (uris.isEmpty() || installingFont) return
            installingFont = true
            fontError = null
            scope.launch {
                val installed = mutableListOf<CustomFont>()
                val errors = mutableListOf<String>()
                try {
                    for (uri in uris) {
                        try {
                            installed += CustomFonts.install(context, uri)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            val name = CustomFonts.queryDisplayName(context, uri)
                            val reason = e.message ?: "This font file is invalid and was not installed."
                            errors += if (uris.size > 1 && !name.isNullOrBlank()) "$name: $reason" else reason
                        }
                    }
                    customFonts = CustomFonts.list(context)
                    if (installed.size == 1 && errors.isEmpty()) {
                        choice = choice.copy(font = ReadingFont.DEFAULT, customFontId = installed.first().id)
                    } else if (installed.isNotEmpty() && choice.customFontId == null) {
                        choice = choice.copy(font = ReadingFont.DEFAULT, customFontId = installed.first().id)
                    }
                    if (errors.isNotEmpty()) {
                        fontError = errors.joinToString("\n")
                    }
                } finally {
                    installingFont = false
                }
            }
        }

        val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            installFontUris(uris)
        }

        Dialog(
            onDismissRequest = { if (!installingFont) open = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            BookreaderTheme(choice) {
                val modalColors = MaterialTheme.colorScheme
                Surface(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        .heightIn(max = maximumHeight).widthIn(max = 440.dp).fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = modalColors.surfaceContainerLow,
                    border = BorderStroke(1.dp, modalColors.outlineVariant),
                    shadowElevation = 12.dp,
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                "Appearance",
                                Modifier.semantics { heading() },
                                style = MaterialTheme.typography.titleLarge,
                                color = modalColors.onSurface,
                            )
                            Text(
                                buildString {
                                    append(choice.theme.label)
                                    append(" · ${choice.accent.label}")
                                    if (showFontSize) {
                                        val matchesAppTheme = (choice.pageTone == PageTone.DARK && choice.theme.isDark(configuration)) ||
                                            (choice.pageTone == PageTone.LIGHT && !choice.theme.isDark(configuration))
                                        if (!matchesAppTheme) append(" · ${choice.pageTone.label}")
                                        append(" · ${choice.percent}%")
                                    }
                                },
                                Modifier.clearAndSetSemantics {},
                                style = MaterialTheme.typography.labelMedium,
                                color = modalColors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.7f))
                        Column(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            SectionCard {
                                ThemePicker(choice, appThemeOnly = !showFontSize) {
                                    choice = choice.copy(theme = it)
                                }
                                if (showReadingMode) {
                                    HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                    ReadingModePicker(if (showPdfInversion) choice.pdfMode else choice.textMode) {
                                        choice = if (showPdfInversion) choice.copy(pdfMode = it) else choice.copy(textMode = it)
                                    }
                                }
                                if (showPdfInversion) {
                                    HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                    PdfInversionPreview(choice.invertPdfColors) {
                                        choice = choice.copy(invertPdfColors = it)
                                    }
                                }
                            }
                            if (showFontSize) {
                                SectionCard {
                                    FontSizePreview(choice, customFonts) { choice = choice.copy(percent = it) }
                                    HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                    PageTonePicker(choice, customFonts) { choice = choice.copy(pageTone = it) }
                                    HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                    ReadingFontPicker(
                                        choice = choice,
                                        customFonts = customFonts,
                                        installingFont = installingFont,
                                        fontError = fontError,
                                        onSelectBuiltIn = {
                                            fontError = null
                                            choice = choice.copy(font = it, customFontId = null)
                                        },
                                        onSelectCustom = {
                                            fontError = null
                                            choice = choice.copy(font = ReadingFont.DEFAULT, customFontId = it.id)
                                        },
                                        onInstallFont = {
                                            val override = CustomFonts.fontImportOverride
                                            if (override != null) {
                                                override()?.let(::installFontUris)
                                            } else {
                                                fontPicker.launch(CustomFonts.PICKER_MIME_TYPES)
                                            }
                                        },
                                        onRemoveCustom = { font ->
                                            scope.launch {
                                                CustomFonts.remove(context, font.id)
                                                customFonts = CustomFonts.list(context)
                                                if (choice.customFontId == font.id) {
                                                    choice = choice.copy(font = ReadingFont.DEFAULT, customFontId = null)
                                                }
                                            }
                                        },
                                    )
                                    HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                    LineSpacingPicker(choice.lineSpacing) { choice = choice.copy(lineSpacing = it) }
                                    HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                    PageMarginsPicker(choice.pageMargins) { choice = choice.copy(pageMargins = it) }
                                }
                            }
                            SectionCard {
                                AccentPicker("Primary color", choice.accent, showEmblems = true) { choice = choice.copy(accent = it) }
                                HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.55f))
                                AccentPicker("Secondary color", choice.secondary, showEmblems = false) { choice = choice.copy(secondary = it) }
                                HighlightPreview(choice, usePageTone = showFontSize)
                            }
                        }
                        HorizontalDivider(color = modalColors.outlineVariant.copy(alpha = 0.7f))
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { open = false },
                                enabled = !installingFont,
                                shape = RoundedCornerShape(10.dp),
                            ) { Text("Cancel") }
                            Button(
                                onClick = {
                                    open = false
                                    onApply(choice)
                                },
                                enabled = !installingFont,
                                modifier = Modifier.widthIn(min = 96.dp),
                                shape = RoundedCornerShape(10.dp),
                            ) { Text("Apply") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), shape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun SectionHeader(title: String, activeValue: String? = null) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
        )
        if (activeValue != null) {
            Text(
                activeValue,
                Modifier.clearAndSetSemantics {},
                style = MaterialTheme.typography.labelMedium,
                color = colors.primary,
            )
        }
    }
}

@Composable
private fun ReadingFont.previewFontFamily(): FontFamily {
    val context = LocalContext.current
    return remember(this) {
        asset?.let { path ->
            runCatching { FontFamily(Font(path, context.assets)) }.getOrNull()
        } ?: preview
    }
}

@Composable
private fun Appearance.previewFontFamily(customFonts: List<CustomFont>): FontFamily {
    val context = LocalContext.current
    val custom = customFontId?.let { id -> customFonts.firstOrNull { it.id == id } }
    if (custom != null) {
        return remember(custom.id) { CustomFonts.previewFontFamily(context, custom) }
    }
    return font.previewFontFamily()
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun ReadingFontPicker(
    choice: Appearance,
    customFonts: List<CustomFont>,
    installingFont: Boolean,
    fontError: String?,
    onSelectBuiltIn: (ReadingFont) -> Unit,
    onSelectCustom: (CustomFont) -> Unit,
    onInstallFont: () -> Unit,
    onRemoveCustom: (CustomFont) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val pageTheme = choice.pageTheme(LocalConfiguration.current)
    val itemShape = RoundedCornerShape(10.dp)
    val badgeShape = RoundedCornerShape(8.dp)
    val activeCustom = choice.customFontId?.let { id -> customFonts.firstOrNull { it.id == id } }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Font", activeCustom?.name ?: choice.font.label)
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (font in ReadingFont.entries) {
                val active = activeCustom == null && font == choice.font
                val fontFamily = font.previewFontFamily()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(itemShape)
                        .background(if (active) colors.primaryContainer else colors.surfaceContainerLow)
                        .border(
                            if (active) 1.5.dp else 1.dp,
                            if (active) colors.primary else colors.outlineVariant.copy(alpha = 0.65f),
                            itemShape,
                        )
                        .selectable(active, role = Role.RadioButton, onClick = { onSelectBuiltIn(font) })
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(34.dp).clip(badgeShape)
                            .background(Color(pageTheme.backgroundColor))
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), badgeShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aa",
                            Modifier.clearAndSetSemantics {},
                            fontFamily = fontFamily,
                            fontSize = 16.sp,
                            color = Color(pageTheme.contentColor),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            font.label,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = fontFamily,
                            color = if (active) colors.onPrimaryContainer else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            font.description,
                            Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.bodySmall,
                            color = if (active) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (active) {
                        Box(
                            Modifier.size(20.dp).background(colors.primary, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Check, null, Modifier.size(13.dp), tint = colors.onPrimary)
                        }
                    } else {
                        Box(Modifier.size(20.dp).border(1.5.dp, colors.outline.copy(alpha = 0.55f), CircleShape))
                    }
                }
            }
            for (custom in customFonts) {
                val active = activeCustom?.id == custom.id
                val fontFamily = remember(custom.id) { CustomFonts.previewFontFamily(context, custom) }
                val sizeLabel = remember(custom.sizeBytes) { Formatter.formatShortFileSize(context, custom.sizeBytes) }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(itemShape)
                        .background(if (active) colors.primaryContainer else colors.surfaceContainerLow)
                        .border(
                            if (active) 1.5.dp else 1.dp,
                            if (active) colors.primary else colors.outlineVariant.copy(alpha = 0.65f),
                            itemShape,
                        )
                        .selectable(active, role = Role.RadioButton, onClick = { onSelectCustom(custom) })
                        .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(34.dp).clip(badgeShape)
                            .background(Color(pageTheme.backgroundColor))
                            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), badgeShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aa",
                            Modifier.clearAndSetSemantics {},
                            fontFamily = fontFamily,
                            fontSize = 16.sp,
                            color = Color(pageTheme.contentColor),
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            custom.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = fontFamily,
                            color = if (active) colors.onPrimaryContainer else colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "Custom · ${custom.format} · $sizeLabel",
                            Modifier.clearAndSetSemantics {},
                            style = MaterialTheme.typography.bodySmall,
                            color = if (active) colors.onPrimaryContainer.copy(alpha = 0.8f) else colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (active) {
                        Box(
                            Modifier.size(20.dp).background(colors.primary, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.Check, null, Modifier.size(13.dp), tint = colors.onPrimary)
                        }
                    } else {
                        Box(Modifier.size(20.dp).border(1.5.dp, colors.outline.copy(alpha = 0.55f), CircleShape))
                    }
                    IconButton(
                        onClick = { onRemoveCustom(custom) },
                        enabled = !installingFont,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Remove ${custom.name}",
                            modifier = Modifier.size(16.dp),
                            tint = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        OutlinedButton(
            onClick = onInstallFont,
            enabled = !installingFont,
            modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = colors.surfaceContainerLow,
                contentColor = colors.onSurface,
            ),
        ) {
            if (installingFont) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Validating font…", style = MaterialTheme.typography.labelLarge)
            } else {
                Icon(Icons.Default.Add, null, Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Install font (.ttf, .otf)", style = MaterialTheme.typography.labelLarge)
            }
        }
        if (fontError != null) {
            Text(
                fontError,
                style = MaterialTheme.typography.bodySmall,
                color = colors.error,
            )
        }
    }
}

@Composable
private fun LineSpacingPicker(selected: LineSpacing, onSelect: (LineSpacing) -> Unit) {
    SegmentedOptionPicker(
        title = "Line spacing",
        activeValue = selected.activeLabel,
        options = LineSpacing.entries,
        selected = selected,
        labelOf = { it.label },
        onSelect = onSelect,
    )
}

@Composable
private fun PageMarginsPicker(selected: PageMargins, onSelect: (PageMargins) -> Unit) {
    SegmentedOptionPicker(
        title = "Page margins",
        activeValue = selected.label,
        options = PageMargins.entries,
        selected = selected,
        labelOf = { it.label },
        onSelect = onSelect,
    )
}

@Composable
private fun <T> SegmentedOptionPicker(
    title: String,
    activeValue: String,
    options: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(10.dp)
    val itemShape = RoundedCornerShape(8.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(title, activeValue)
        Row(
            Modifier.fillMaxWidth().background(colors.surfaceContainerLow, trackShape)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), trackShape)
                .padding(3.dp).selectableGroup().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            for (option in options) {
                val active = option == selected
                Box(
                    Modifier.weight(1f).fillMaxHeight().heightIn(min = 42.dp).clip(itemShape)
                        .background(if (active) colors.primaryContainer else Color.Transparent)
                        .then(if (active) Modifier.border(1.dp, colors.primary.copy(alpha = 0.65f), itemShape) else Modifier)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(option) })
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        labelOf(option),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) colors.onPrimaryContainer else colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadingModePicker(mode: ReadingMode, onSelect: (ReadingMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberMotionEnabled()
    val trackShape = RoundedCornerShape(10.dp)
    val itemShape = RoundedCornerShape(8.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Reading mode", mode.label)
        Row(
            Modifier.fillMaxWidth().background(colors.surfaceContainerLow, trackShape)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.65f), trackShape)
                .padding(3.dp).selectableGroup().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (option in ReadingMode.entries) {
                val selected = option == mode
                val bg by animateColorAsState(
                    if (selected) colors.surfaceContainerLowest else Color.Transparent,
                    if (motion) tween(160) else tween(0),
                    label = "modeBg",
                )
                Column(
                    Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(itemShape)
                        .background(bg)
                        .then(if (selected) Modifier.border(1.5.dp, colors.primary, itemShape) else Modifier)
                        .selectable(selected, role = Role.RadioButton, onClick = { onSelect(option) })
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        option.label,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (option == ReadingMode.PAGED) "Swipe sideways" else "Scroll vertically",
                        Modifier.clearAndSetSemantics {},
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
    val shape = RoundedCornerShape(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(if (appThemeOnly) "App theme" else "Theme", choice.theme.label)
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (theme in DisplayMode.entries) {
                val active = theme == choice.theme
                val preview = choice.copy(theme = theme)
                val swatchColors = preview.colors(configuration)
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape)
                        .background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                        .border(if (active) 1.5.dp else 1.dp, if (active) colors.primary else colors.outlineVariant, shape)
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(theme) })
                        .padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .background(swatchColors.background)
                            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                            .heightIn(min = 40.dp).padding(horizontal = 4.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aa",
                            Modifier.clearAndSetSemantics {},
                            fontFamily = FontFamily.Serif,
                            fontSize = 19.sp,
                            color = swatchColors.onBackground,
                        )
                        if (active) {
                            Box(
                                Modifier.align(Alignment.TopEnd).size(16.dp)
                                    .background(colors.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Check, null, Modifier.size(11.dp), tint = colors.onPrimary)
                            }
                        }
                    }
                    Box(
                        Modifier.weight(1f).fillMaxWidth().heightIn(min = 24.dp).padding(top = 4.dp, bottom = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            theme.label,
                            textAlign = TextAlign.Center,
                            color = if (active) colors.onSurface else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun PageTonePicker(choice: Appearance, customFonts: List<CustomFont>, onSelect: (PageTone) -> Unit) {
    val configuration = LocalConfiguration.current
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val previewFont = choice.previewFontFamily(customFonts)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("Page tone", choice.pageTone.label)
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (tone in PageTone.entries) {
                val active = tone == choice.pageTone
                val tonePage = choice.copy(pageTone = tone).pageTheme(configuration)
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape)
                        .background(if (active) colors.primaryContainer else colors.surfaceContainerLow)
                        .border(
                            if (active) 1.5.dp else 1.dp,
                            if (active) colors.primary else colors.outlineVariant,
                            shape,
                        )
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(tone) })
                        .semantics { contentDescription = "Page tone: ${tone.label}" }
                        .padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .background(Color(tonePage.backgroundColor))
                            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                            .heightIn(min = 34.dp).padding(horizontal = 4.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Aa",
                            Modifier.clearAndSetSemantics {},
                            fontFamily = previewFont,
                            fontSize = 17.sp,
                            color = Color(tonePage.contentColor),
                        )
                        if (active) {
                            Box(
                                Modifier.align(Alignment.TopEnd).size(16.dp)
                                    .background(colors.primary, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Default.Check, null, Modifier.size(11.dp), tint = colors.onPrimary)
                            }
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxWidth().padding(top = 5.dp, bottom = 2.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            tone.label,
                            textAlign = TextAlign.Center,
                            color = if (active) colors.onPrimaryContainer else colors.onSurface,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            tone.description,
                            Modifier.clearAndSetSemantics {},
                            textAlign = TextAlign.Center,
                            color = if (active) colors.onPrimaryContainer.copy(alpha = 0.78f) else colors.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccentPicker(
    title: String,
    selected: Accent,
    showEmblems: Boolean = true,
    onSelect: (Accent) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberMotionEnabled()
    val shape = RoundedCornerShape(10.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(
            title,
            if (showEmblems) "${selected.label} · ${selected.mood().tagline}" else selected.label,
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = ((maxWidth + 6.dp) / (58.dp * fontScale + 6.dp)).toInt()
                .coerceIn(2, 4)
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (row in Accent.entries.chunked(columns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (accent in row) {
                            val active = accent == selected
                            val mood = accent.mood()
                            val swatchScale by animateFloatAsState(
                                targetValue = if (active && motion) 1.08f else 1f,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium,
                                ),
                                label = "swatchScale",
                            )
                            Column(
                                Modifier.weight(1f).heightIn(min = 58.dp).clip(shape)
                                    .background(if (active) colors.surfaceContainerLowest else colors.surfaceContainerLow)
                                    .border(if (active) 1.5.dp else 1.dp, if (active) colors.primary else colors.outlineVariant.copy(alpha = 0.7f), shape)
                                    .selectable(active, role = Role.RadioButton, onClick = { onSelect(accent) })
                                    .semantics { contentDescription = "$title: ${accent.label}" }
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                            ) {
                                Box(
                                    Modifier
                                        .size(26.dp)
                                        .graphicsLayer {
                                            scaleX = swatchScale
                                            scaleY = swatchScale
                                        }
                                        .clip(CircleShape)
                                        .background(accent.darkBrand)
                                        .border(
                                            width = if (active) 2.dp else 1.dp,
                                            color = if (active) mood.shimmerFoil else accent.lightBrand.copy(alpha = 0.75f),
                                            shape = CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (active) {
                                        Icon(Icons.Default.Check, null, Modifier.size(14.dp), tint = Color.White)
                                    } else if (showEmblems) {
                                        Icon(
                                            BookIcons.accentEmblem(accent),
                                            null,
                                            Modifier.size(12.dp),
                                            tint = Color.White.copy(alpha = 0.90f),
                                        )
                                    }
                                }
                                Text(
                                    accent.label,
                                    Modifier.clearAndSetSemantics {},
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    ),
                                    color = if (active) colors.onSurface else colors.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
private fun HighlightPreview(choice: Appearance, usePageTone: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val page = choice.pageTheme(LocalConfiguration.current, fixedLayout = !usePageTone)
    val frameShape = RoundedCornerShape(10.dp)
    val breathState = rememberBreathPhase(3_000)
    val tint = choice.secondary.highlight.copy(alpha = SPEECH_HIGHLIGHT_ALPHA / 255f).compositeOver(Color(page.backgroundColor))
    val mood = choice.accent.mood()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(frameShape)
                .border(1.dp, choice.accent.lightBrand.copy(alpha = 0.30f), frameShape),
        ) {
            AnimatedThemeScene(
                accent = choice.accent,
                secondary = choice.secondary,
                layout = CardLayout.Preview,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LauncherPreview(choice.launcherIcon, Modifier.size(40.dp))
                Column {
                    Text(
                        "${choice.accent.label} · ${mood.tagline}",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color(0xFFFAFBFD),
                    )
                    Text(
                        "Secondary: ${choice.secondary.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = choice.secondary.lightBrand,
                    )
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .clip(frameShape)
                .background(Color(page.backgroundColor))
                .border(1.dp, colors.outlineVariant, frameShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedAudioWave(
                playing = true,
                color = choice.secondary.darkBrand.takeIf { page != Theme.DARK } ?: choice.secondary.lightBrand,
                modifier = Modifier.size(width = 16.dp, height = 14.dp),
            )
            Text(
                "Read-aloud highlight",
                Modifier
                    .drawBehind {
                        val a = (0.78f + 0.22f * breathState.value).coerceAtMost(1f)
                        drawRoundRect(
                            color = tint.copy(alpha = a),
                            cornerRadius = CornerRadius(4.dp.toPx()),
                        )
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                color = Color(page.contentColor),
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Serif),
            )
        }
    }
}

@Composable
@OptIn(ExperimentalReadiumApi::class)
private fun FontSizePreview(choice: Appearance, customFonts: List<CustomFont>, onSizeChange: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val motion = rememberMotionEnabled()
    val scale by animateFloatAsState(
        targetValue = choice.percent / 100f,
        animationSpec = if (motion) tween(180) else tween(0),
        label = "fontPreviewScale",
    )
    val padDp by animateDpAsState(
        targetValue = choice.pageMargins.previewPaddingDp.dp,
        animationSpec = if (motion) tween(180) else tween(0),
        label = "fontPreviewPad",
    )
    val pageTheme = choice.pageTheme(LocalConfiguration.current)
    val previewFont = choice.previewFontFamily(customFonts)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val pageShape = RoundedCornerShape(12.dp)
        Box(
            Modifier.fillMaxWidth().background(Color(pageTheme.backgroundColor), pageShape)
                .border(1.dp, colors.outlineVariant, pageShape)
                .padding(horizontal = padDp, vertical = 12.dp),
        ) {
            Text(
                "The path followed the river into the hills. Warm lanterns glowed along the quay.",
                fontFamily = previewFont,
                fontSize = (15 * scale).sp,
                lineHeight = (15 * scale * choice.lineSpacing.previewMultiplier).sp,
                color = Color(pageTheme.contentColor),
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Font size",
                Modifier.weight(1f).padding(end = 8.dp).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
            )
            val stepperShape = RoundedCornerShape(8.dp)
            Row(
                Modifier.background(colors.surfaceContainerLow, stepperShape)
                    .border(1.dp, colors.outlineVariant, stepperShape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = { onSizeChange(choice.percent - 25) },
                    enabled = choice.percent > 75,
                    modifier = Modifier.size(40.dp).semantics { contentDescription = "Decrease font size" },
                ) { Text("−", fontSize = 19.sp) }
                Text(
                    "${choice.percent}%",
                    Modifier.widthIn(min = 44.dp),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                )
                IconButton(
                    onClick = { onSizeChange(choice.percent + 25) },
                    enabled = choice.percent < 200,
                    modifier = Modifier.size(40.dp).semantics { contentDescription = "Increase font size" },
                ) { Text("+", fontSize = 19.sp) }
            }
        }
    }
}

@Composable
private fun PdfInversionPreview(inverted: Boolean, onToggle: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pageShape = RoundedCornerShape(5.dp)
    val rowShape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().clip(rowShape)
            .background(colors.surfaceContainerLow)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), rowShape)
            .toggleable(inverted, role = Role.Switch, onValueChange = onToggle)
            .heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(
            Modifier.size(width = 30.dp, height = 40.dp)
                .background(if (inverted) Color.Black else Color.White, pageShape)
                .border(1.dp, colors.outline, pageShape).padding(6.dp)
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
            Text("Invert page colors", style = MaterialTheme.typography.titleMedium)
            Text("Reverse colors on PDF pages.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = inverted, onCheckedChange = null)
    }
}
