package com.sigmoid1723.bookreader

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils

internal enum class Accent(val label: String, val brand: Color) {
    GREEN("Green", Color(0xFF258535)),
    BLUE("Blue", Color(0xFF1849BE)),
    PURPLE("Purple", Color(0xFF7426A6)),
    RED("Red", Color(0xFFC92838)),
    SEPIA("Sepia", Color(0xFF694222)),
    PINK("Pink", Color(0xFFF069B4)),
    SLATE("Slate", Color(0xFF4B5967)),
    SKY("Sky", Color(0xFF60D1FF)),
    LIME("Lime", Color(0xFFA8DB38)),
    CHARCOAL("Charcoal", Color(0xFF17171E));

    val onBrand by lazy {
        if (ColorUtils.calculateContrast(Color.White.toArgb(), brand.toArgb()) >= 4.5) Color.White else Ink
    }
    val darkBrand by lazy {
        generateSequence(brand) { lerp(it, Ink, .12f) }
            .first { ColorUtils.calculateContrast(it.toArgb(), Paper.toArgb()) >= 4.5 }
    }
    val panelBrand get() = if (this == CHARCOAL) Color(0xFF363A46) else darkBrand
    val lightBrand get() = lerp(brand, Paper, .65f)

    private val light by lazy {
        lightColorScheme(
            primary = darkBrand, onPrimary = Paper,
            primaryContainer = tintPaper(.17f), onPrimaryContainer = tintInk(.45f),
            inversePrimary = lightBrand, surfaceTint = darkBrand,
            secondary = lerp(darkBrand, Ink, .18f), onSecondary = Paper,
            secondaryContainer = tintPaper(.13f), onSecondaryContainer = tintInk(.5f),
            background = Paper, onBackground = tintInk(.34f),
            surface = Paper, onSurface = tintInk(.34f), onSurfaceVariant = lerp(Paper, darkBrand, .82f),
            surfaceVariant = tintPaper(.16f),
            surfaceDim = tintPaper(.19f), surfaceBright = Paper,
            surfaceContainerLowest = Color.White, surfaceContainerLow = tintPaper(.04f),
            surfaceContainer = tintPaper(.07f), surfaceContainerHigh = tintPaper(.1f),
            surfaceContainerHighest = tintPaper(.14f),
            inverseSurface = tintInk(.29f), inverseOnSurface = tintPaper(.04f),
            outline = tintPaper(.65f), outlineVariant = tintPaper(.22f),
        )
    }
    private val dark by lazy {
        darkColorScheme(
            primary = lightBrand, onPrimary = Ink,
            primaryContainer = tintDarkSurface(.67f), onPrimaryContainer = tintPaper(.15f),
            inversePrimary = darkBrand, surfaceTint = lightBrand,
            secondary = tintPaper(.43f), onSecondary = Ink,
            secondaryContainer = tintDarkSurface(.6f), onSecondaryContainer = tintPaper(.12f),
            background = tintDarkSurface(.12f), onBackground = tintPaper(.08f),
            surface = tintDarkSurface(.12f), onSurface = tintPaper(.08f), onSurfaceVariant = tintPaper(.23f),
            surfaceVariant = tintDarkSurface(.54f),
            surfaceDim = tintDarkSurface(.12f), surfaceBright = tintDarkSurface(.58f),
            surfaceContainerLowest = Ink, surfaceContainerLow = tintDarkSurface(.2f),
            surfaceContainer = tintDarkSurface(.3f), surfaceContainerHigh = tintDarkSurface(.4f),
            surfaceContainerHighest = tintDarkSurface(.5f),
            inverseSurface = tintPaper(.08f), inverseOnSurface = tintDarkSurface(.34f),
            outline = tintPaper(.46f), outlineVariant = tintDarkSurface(.7f),
        )
    }

    fun colors(darkMode: Boolean) = if (darkMode) dark else light

    private fun tintPaper(amount: Float) = lerp(Paper, brand, amount)
    private fun tintInk(amount: Float) = lerp(Ink, darkBrand, amount)

    private fun tintDarkSurface(amount: Float): Color = if (this == CHARCOAL) {
        lerp(Color(0xFF14151A), Color(0xFF646A7B), amount)
    } else {
        tintInk(amount)
    }
}

internal val LocalAccent = staticCompositionLocalOf { Accent.GREEN }

private val Paper = Color(0xFFFBF8F0)
private val Ink = Color(0xFF171717)
