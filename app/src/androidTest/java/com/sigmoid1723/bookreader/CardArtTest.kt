package com.sigmoid1723.bookreader

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.PI
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CardArtTest {
    @Test
    fun cardMotionLoopsWithoutAJumpOrAccumulatedPaths() {
        for (accent in Accent.entries) {
            for (layout in CardLayout.entries) {
                val art = CardArt(accent, accent.mood().shimmerFoil, layout)
                val width = if (layout == CardLayout.Action) 140 else 320
                val height = if (layout == CardLayout.Hero || layout == CardLayout.Shelf) 150 else 52
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap.asImageBitmap())
                val scope = CanvasDrawScope()
                fun frame(angle: Float): IntArray {
                    bitmap.eraseColor(accent.darkBrand.toArgb())
                    scope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(width.toFloat(), height.toFloat())) {
                        art.draw(this, angle, .5f)
                    }
                    return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
                }

                val label = "${accent.label}, layout=$layout"
                val start = frame(0f)
                val quarter = frame(PI.toFloat() / 2f)
                val end = frame(2f * PI.toFloat())
                // Ignore rounding at antialiased edges when the angle wraps.
                val moved = start.indices.count { start[it] != quarter[it] }
                val seam = start.indices.count { start[it] != end[it] }
                assertTrue("$label moved=$moved seam=$seam", moved > 0 && seam < moved / 10)
                assertArrayEquals(label, start, frame(0f))
            }
        }
    }

    @Test
    fun surfaceMotifsAndReaderIllustrationsLoopCleanly() {
        val placements = listOf(
            Triple(ScenePlacement.Playback, 248, 220),
            Triple(ScenePlacement.Playback, 120, 44),
            Triple(ScenePlacement.Compact, 180, 38),
            Triple(ScenePlacement.Header, 360, 56),
            Triple(ScenePlacement.Header, 360, 106),
            Triple(ScenePlacement.Footer, 360, 72),
        )
        val scratch = Path()
        for (accent in Accent.entries) {
            val mood = accent.mood()
            for ((placement, width, height) in placements) {
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap.asImageBitmap())
                val scope = CanvasDrawScope()
                fun frame(angle: Float): IntArray {
                    bitmap.eraseColor(accent.darkBrand.toArgb())
                    scope.draw(Density(1f), LayoutDirection.Ltr, canvas, Size(width.toFloat(), height.toFloat())) {
                        drawSurfaceMotif(
                            accent = accent,
                            angle = angle,
                            breath = .5f,
                            line = accent.lightBrand.copy(alpha = .32f),
                            shade = mood.deepShadow.copy(alpha = .45f),
                            foil = mood.shimmerFoil.copy(alpha = .38f),
                            placement = placement,
                            scratch = scratch,
                        )
                    }
                    return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
                }
                val label = "${accent.label}, placement=$placement ${width}x$height"
                val start = frame(0f)
                val quarter = frame(PI.toFloat() / 2f)
                val end = frame(2f * PI.toFloat())
                val moved = start.indices.count { start[it] != quarter[it] }
                val seam = start.indices.count { start[it] != end[it] }
                assertTrue("$label moved=$moved seam=$seam", moved > 0 && seam < moved / 10)
                assertArrayEquals(label, start, frame(0f))
            }

            val width = 144
            val height = 64
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap.asImageBitmap())
            val scope = CanvasDrawScope()
            fun miniFrame(angle: Float): IntArray {
                bitmap.eraseColor(accent.darkBrand.toArgb())
                scope.draw(Density(2f), LayoutDirection.Ltr, canvas, Size(72f, 32f)) {
                    drawReaderIllustration(accent, accent.lightBrand, mood.shimmerFoil, angle, scratch)
                }
                return IntArray(width * height).also { bitmap.getPixels(it, 0, width, 0, 0, width, height) }
            }
            val label = "${accent.label}, ReaderIllustration"
            val start = miniFrame(0f)
            val quarter = miniFrame(PI.toFloat() / 2f)
            val end = miniFrame(2f * PI.toFloat())
            val moved = start.indices.count { start[it] != quarter[it] }
            val seam = start.indices.count { start[it] != end[it] }
            assertTrue("$label moved=$moved seam=$seam", moved > 0 && seam < moved / 10)
            assertArrayEquals(label, start, miniFrame(0f))
        }
    }
}
