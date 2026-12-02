package com.sigmoid1723.bookreader

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

internal enum class Accent(val label: String, val brand: Color) {
    GREEN("Green", Color(0xFF205847)),
    BLUE("Blue", Color(0xFF24568A)),
    PURPLE("Purple", Color(0xFF684880)),
    RED("Red", Color(0xFF8B3D49)),
    SEPIA("Sepia", Color(0xFF605027));

    val darkBrand get() = lerp(brand, Ink, .22f)
    val lightBrand get() = lerp(brand, Paper, .65f)

    private val light by lazy {
        lightColorScheme(
            primary = brand, onPrimary = Paper,
            primaryContainer = tintPaper(.17f), onPrimaryContainer = tintInk(.45f),
            inversePrimary = lightBrand, surfaceTint = brand,
            secondary = lerp(brand, Ink, .18f), onSecondary = Paper,
            secondaryContainer = tintPaper(.13f), onSecondaryContainer = tintInk(.5f),
            background = Paper, onBackground = tintInk(.34f),
            surface = Paper, onSurface = tintInk(.34f), onSurfaceVariant = tintPaper(.82f),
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
            primary = lightBrand, onPrimary = tintInk(.45f),
            primaryContainer = tintInk(.67f), onPrimaryContainer = tintPaper(.15f),
            inversePrimary = brand, surfaceTint = lightBrand,
            secondary = tintPaper(.43f), onSecondary = tintInk(.44f),
            secondaryContainer = tintInk(.6f), onSecondaryContainer = tintPaper(.12f),
            background = tintInk(.12f), onBackground = tintPaper(.08f),
            surface = tintInk(.12f), onSurface = tintPaper(.08f), onSurfaceVariant = tintPaper(.23f),
            surfaceVariant = tintInk(.54f),
            surfaceDim = tintInk(.12f), surfaceBright = tintInk(.58f),
            surfaceContainerLowest = Ink, surfaceContainerLow = tintInk(.2f),
            surfaceContainer = tintInk(.3f), surfaceContainerHigh = tintInk(.4f),
            surfaceContainerHighest = tintInk(.5f),
            inverseSurface = tintPaper(.08f), inverseOnSurface = tintInk(.34f),
            outline = tintPaper(.46f), outlineVariant = tintInk(.7f),
        )
    }

    fun colors(darkMode: Boolean) = if (darkMode) dark else light

    private fun tintPaper(amount: Float) = lerp(Paper, brand, amount)
    private fun tintInk(amount: Float) = lerp(Ink, brand, amount)
}

internal val LocalAccent = staticCompositionLocalOf { Accent.GREEN }

private val Paper = Color(0xFFFBF8F0)
private val Ink = Color(0xFF171717)
