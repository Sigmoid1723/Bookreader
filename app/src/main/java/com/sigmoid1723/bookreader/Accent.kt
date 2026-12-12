package com.sigmoid1723.bookreader

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp

internal enum class Accent(val label: String, val darkBrand: Color, val lightBrand: Color) {
    GREEN("Pine", Color(0xFF164E3F), Color(0xFF92D6BE)),
    TEAL("Teal", Color(0xFF144B5C), Color(0xFF8ED1E5)),
    BLUE("Indigo", Color(0xFF2A437A), Color(0xFFB4C7FF)),
    PURPLE("Plum", Color(0xFF553864), Color(0xFFDFBAE9)),
    CRIMSON("Crimson", Color(0xFF7A2638), Color(0xFFF5B5C2)),
    SEPIA("Walnut", Color(0xFF62422B), Color(0xFFE8C0A0)),
    OLIVE("Olive", Color(0xFF474E1C), Color(0xFFC9D291)),
    CHARCOAL("Slate", Color(0xFF303844), Color(0xFFC6D0DE));

    val highlight get() = lerp(darkBrand, lightBrand, .65f)

    fun colors(darkMode: Boolean, secondary: Accent) = if (darkMode) {
        darkColorScheme(
            primary = lightBrand, onPrimary = Night,
            primaryContainer = lerp(Night, darkBrand, .58f), onPrimaryContainer = LightInk,
            secondary = secondary.lightBrand, onSecondary = Night,
            secondaryContainer = lerp(Night, secondary.darkBrand, .62f), onSecondaryContainer = LightInk,
            background = Night, onBackground = LightInk,
            surface = Night, onSurface = LightInk, onSurfaceVariant = Color(0xFFA8B1BE),
            surfaceVariant = NightHigh, surfaceTint = lightBrand,
            surfaceDim = Night, surfaceBright = NightHighest,
            surfaceContainerLowest = Color(0xFF07080A), surfaceContainerLow = Color(0xFF12151A),
            surfaceContainer = Color(0xFF171B21), surfaceContainerHigh = NightHigh,
            surfaceContainerHighest = NightHighest,
            inversePrimary = darkBrand, inverseSurface = Paper, inverseOnSurface = Ink,
            outline = Color(0xFF8D97A6), outlineVariant = Color(0xFF282F3A),
        )
    } else {
        lightColorScheme(
            primary = darkBrand, onPrimary = Paper,
            primaryContainer = lerp(Paper, lightBrand, .42f), onPrimaryContainer = Ink,
            secondary = secondary.darkBrand, onSecondary = Paper,
            secondaryContainer = lerp(Paper, secondary.lightBrand, .46f), onSecondaryContainer = Ink,
            background = Paper, onBackground = Ink,
            surface = Paper, onSurface = Ink, onSurfaceVariant = Color(0xFF4A5362),
            surfaceVariant = Color(0xFFE5E9F0), surfaceTint = darkBrand,
            surfaceDim = Color(0xFFE1E6EE), surfaceBright = Paper,
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F5F8),
            surfaceContainer = Color(0xFFECEFF4), surfaceContainerHigh = Color(0xFFE5E9F0),
            surfaceContainerHighest = Color(0xFFDCE1E9),
            inversePrimary = lightBrand, inverseSurface = Night, inverseOnSurface = LightInk,
            outline = Color(0xFF5A6473), outlineVariant = Color(0xFFD4DAE3),
        )
    }

    companion object {
        fun fromPreference(name: String?): Accent? = when (name) {
            "PINK", "RED" -> PURPLE
            "SKY" -> BLUE
            "LIME" -> GREEN
            "SLATE" -> CHARCOAL
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

// Use the same tint on the Compose controls and the window insets around them.
internal val ColorScheme.readerBarSurface: Color
    get() = primary.copy(alpha = .16f).compositeOver(surfaceContainerLow)

// Keep the small progress and time labels legible over the tinted scenery.
internal val ColorScheme.readerBarLabel: Color
    get() = onSurface.copy(alpha = .86f).compositeOver(readerBarSurface)

internal const val SPEECH_HIGHLIGHT_ALPHA = 76

internal val LocalDarkAppearance = staticCompositionLocalOf { false }
internal val LocalAccent = staticCompositionLocalOf { Accent.GREEN }
internal val LocalSecondaryAccent = staticCompositionLocalOf { Accent.PURPLE }

private val Paper = Color(0xFFFAFBFD)
private val Ink = Color(0xFF0F1419)
private val Night = Color(0xFF0B0D10)
private val LightInk = Color(0xFFF2F5F9)
private val NightHigh = Color(0xFF1F242C)
private val NightHighest = Color(0xFF272E38)
