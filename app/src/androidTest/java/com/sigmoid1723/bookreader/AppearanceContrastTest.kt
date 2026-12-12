package com.sigmoid1723.bookreader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi

@RunWith(AndroidJUnit4::class)
class AppearanceContrastTest {
    @Test
    @OptIn(ExperimentalReadiumApi::class)
    fun everyColorPairKeepsTextLegibleInLightAndDark() {
        assertEquals(8, Accent.entries.size)
        assertContrast("Theme.SEPIA ink on paper",
            Color(Theme.SEPIA.contentColor), Color(Theme.SEPIA.backgroundColor), 4.5)
        for (dark in listOf(false, true)) {
            for (primary in Accent.entries) {
                for (secondary in Accent.entries) {
                    val colors = primary.colors(dark, secondary)
                    val name = "${primary.label} / ${secondary.label}, dark=$dark"
                    val surfacePairs = listOf(
                        colors.onBackground to colors.background,
                        colors.onSurface to colors.surface,
                        colors.onPrimary to colors.primary,
                        colors.onPrimaryContainer to colors.primaryContainer,
                        colors.onSecondary to colors.secondary,
                        colors.onSecondaryContainer to colors.secondaryContainer,
                        colors.onSurface to colors.readerBarSurface,
                        colors.readerBarLabel to colors.readerBarSurface,
                        colors.primary to colors.readerBarSurface,
                        Color.White to primary.darkBrand,
                        primary.darkBrand to secondary.lightBrand,
                    )
                    val chrome = listOf(colors.surfaceContainerLow, colors.surfaceContainer,
                        colors.surfaceContainerHigh, colors.surfaceContainerHighest)
                    val chromePairs = chrome.flatMap {
                        listOf(colors.onSurface to it, colors.onSurfaceVariant to it, colors.primary to it)
                    }
                    for ((foreground, background) in surfacePairs + chromePairs) {
                        assertContrast(name, foreground, background, 4.5)
                    }
                    val page = if (dark) Theme.DARK else Theme.LIGHT
                    val highlight = secondary.highlight.copy(alpha = SPEECH_HIGHLIGHT_ALPHA / 255f)
                    assertContrast(name, Color(page.contentColor),
                        highlight.compositeOver(Color(page.backgroundColor)), 4.5)
                    assertContrast(name, Color(Theme.SEPIA.contentColor),
                        highlight.compositeOver(Color(Theme.SEPIA.backgroundColor)), 4.5)
                    assertContrast(name, if (dark) Color.White else Color.Black,
                        highlight.compositeOver(if (dark) Color.Black else Color.White), 4.5)
                    assertContrast(name, colors.outline, colors.surfaceContainer, 3.0)
                    assertContrast(name, colors.outline, colors.surfaceContainerHigh, 3.0)
                    assertContrast(name, colors.outline, colors.readerBarSurface, 3.0)
                }
            }
        }
    }

    @Test
    fun retiredColorPreferencesMapToSupportedColors() {
        assertEquals(Accent.PURPLE, Accent.fromPreference("PINK"))
        assertEquals(Accent.PURPLE, Accent.fromPreference("RED"))
        assertEquals(Accent.BLUE, Accent.fromPreference("SKY"))
        assertEquals(Accent.GREEN, Accent.fromPreference("LIME"))
        assertEquals(Accent.CHARCOAL, Accent.fromPreference("SLATE"))
        assertEquals(Accent.TEAL, Accent.fromPreference("TEAL"))
        assertEquals(Accent.CRIMSON, Accent.fromPreference("CRIMSON"))
        assertEquals(Accent.OLIVE, Accent.fromPreference("OLIVE"))
    }

    private fun assertContrast(name: String, foreground: Color, background: Color, minimum: Double) {
        val ratio = ColorUtils.calculateContrast(foreground.toArgb(), background.toArgb())
        assertTrue("$name: $foreground on $background gives $ratio, expected at least $minimum", ratio >= minimum)
    }
}
