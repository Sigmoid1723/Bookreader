package com.sigmoid1723.bookreader

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

internal enum class Accent(val label: String, val darkBrand: Color, val lightBrand: Color) {
    GREEN("Pine", Color(0xFF225747), Color(0xFF99D4BD)),
    BLUE("Indigo", Color(0xFF3D4D83), Color(0xFFBAC7F8)),
    PURPLE("Plum", Color(0xFF5E4063), Color(0xFFDDB9E1)),
    SEPIA("Walnut", Color(0xFF664731), Color(0xFFE8C0A2)),
    CHARCOAL("Slate", Color(0xFF454F5B), Color(0xFFBFCADB));

    val highlight get() = lerp(darkBrand, lightBrand, .65f)

    fun colors(darkMode: Boolean, secondary: Accent) = if (darkMode) {
        darkColorScheme(
            primary = lightBrand, onPrimary = Night,
            primaryContainer = lerp(Night, darkBrand, .65f), onPrimaryContainer = LightInk,
            secondary = secondary.lightBrand, onSecondary = Night,
            secondaryContainer = lerp(Night, secondary.darkBrand, .7f), onSecondaryContainer = LightInk,
            background = Night, onBackground = LightInk,
            surface = Night, onSurface = LightInk, onSurfaceVariant = Color(0xFFC6C9C6),
            surfaceVariant = NightHigh, surfaceTint = lightBrand,
            surfaceDim = Night, surfaceBright = NightHighest,
            surfaceContainerLowest = Color(0xFF101412), surfaceContainerLow = Color(0xFF1C221F),
            surfaceContainer = Color(0xFF232A26), surfaceContainerHigh = NightHigh,
            surfaceContainerHighest = NightHighest,
            inversePrimary = darkBrand, inverseSurface = Paper, inverseOnSurface = Ink,
            outline = Color(0xFF919A94), outlineVariant = Color(0xFF46514B),
        )
    } else {
        lightColorScheme(
            primary = darkBrand, onPrimary = Paper,
            primaryContainer = lerp(Paper, lightBrand, .50f), onPrimaryContainer = Ink,
            secondary = secondary.darkBrand, onSecondary = Paper,
            secondaryContainer = lerp(Paper, secondary.lightBrand, .55f), onSecondaryContainer = Ink,
            background = Paper, onBackground = Ink,
            surface = Paper, onSurface = Ink, onSurfaceVariant = Color(0xFF505850),
            surfaceVariant = Color(0xFFE7E8E1), surfaceTint = darkBrand,
            surfaceDim = Color(0xFFE2E3DB), surfaceBright = Paper,
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF5F5EF),
            surfaceContainer = Color(0xFFEEEFE9), surfaceContainerHigh = Color(0xFFE8EBE4),
            surfaceContainerHighest = Color(0xFFE1E5DE),
            inversePrimary = lightBrand, inverseSurface = Night, inverseOnSurface = LightInk,
            outline = Color(0xFF68736B), outlineVariant = Color(0xFFC2CAC1),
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

internal const val SPEECH_HIGHLIGHT_ALPHA = 76

internal val LocalAccent = staticCompositionLocalOf { Accent.GREEN }

private val Paper = Color(0xFFFBFAF6)
private val Ink = Color(0xFF212923)
private val Night = Color(0xFF171C19)
private val LightInk = Color(0xFFF0F3ED)
private val NightHigh = Color(0xFF2D3530)
private val NightHighest = Color(0xFF363F39)
