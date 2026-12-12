package com.sigmoid1723.bookreader

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * A small illustration in the space the controls leave free. The 72 by 32
 * drawing scales uniformly, then disappears before the shapes get illegible.
 */
@Composable
internal fun ReaderIllustration(
    modifier: Modifier,
    visible: Boolean = true,
    onCard: Boolean = false,
    showSky: Boolean = false,
) {
    val accent = LocalAccent.current
    val dark = LocalDarkAppearance.current
    val lightInk = dark || onCard
    val ink = if (lightInk) accent.lightBrand else accent.darkBrand
    val foil = if (lightInk) accent.mood().shimmerFoil else lerp(accent.darkBrand, Color(0xFFAC641D), .68f)
    val phase by if (visible) rememberAmbientPhase(24_000) else rememberUpdatedState(0f)
    val path = remember { Path() }

    Canvas(modifier.clipToBounds()) {
        if (size.width < 25.dp.toPx()) return@Canvas
        val sky = showSky && size.width >= 56.dp.toPx()
        val width = if (sky) 96f else 72f
        val factor = minOf(size.width / width, size.height / 32f)
        val sway = sin(phase * (2f * PI.toFloat()))
        withTransform({
            translate((size.width - factor * width) / 2, (size.height - factor * 32f) / 2)
            scale(factor, factor, pivot = Offset.Zero)
        }) {
            drawReaderIllustration(accent, ink, foil, sway, path)
            if (sky) drawSkyMark(Offset(84f + sway, 12f), 8f, dark, foil.copy(alpha = .54f))
        }
    }
}

private fun DrawScope.drawReaderIllustration(
    accent: Accent, ink: Color, foil: Color, sway: Float, path: Path,
) {
    val line = ink.copy(alpha = .48f)
    val wash = ink.copy(alpha = .26f)
    val glint = foil.copy(alpha = .65f)
    fun stroke(a: Offset, b: Offset, color: Color = line) =
        drawLine(color, a, b, 1.55f, StrokeCap.Round)

    when (accent) {
        Accent.OLIVE, Accent.PURPLE -> {
            // The two botanical themes share a bough. Olive has pointed leaves
            // and amber fruit, while Plum opens into five-petalled blossoms.
            rotate(sway * 3f, Offset(6f, 25f)) {
                path.reset()
                path.moveTo(5f, 26f)
                path.cubicTo(22f, 26f, 40f, 12f, 61f, 11f)
                drawPath(path, line, style = Stroke(1.5f, cap = StrokeCap.Round))
                if (accent == Accent.OLIVE) {
                    for (i in 0..4) {
                        val base = Offset(16f + 9f * i, 24f - 3.2f * i)
                        rotate(if (i == 4) -18f else if (i % 2 == 0) -100f else 27f, base) {
                            path.reset()
                            path.moveTo(base.x, base.y)
                            path.relativeCubicTo(4f, -5f, 10f, -5f, 16f, 0f)
                            path.relativeCubicTo(-6f, 5f, -12f, 5f, -16f, 0f)
                            drawPath(path, if (i % 2 == 0) line else wash)
                        }
                    }
                    drawCircle(glint, 2.6f, Offset(24f, 16f))
                    drawCircle(glint, 2.2f, Offset(52f, 17f))
                } else {
                    for (i in 0..2) {
                        val center = Offset(17f + i * 18f, if (i == 1) 10f else 19f - i)
                        for (petal in 0..4) {
                            rotate(petal * 72f + i * 25f, center) {
                                drawCircle(line, 3f, center + Offset(0f, -5f))
                            }
                        }
                        drawCircle(glint, 2.3f, center)
                    }
                }
            }
        }
        Accent.GREEN -> {
            for (i in 0..2) {
                val x = 16f + i * 19f
                val y = if (i == 1) 2f else 9f + i
                stroke(Offset(x, 24f), Offset(x, 29f))
                path.reset()
                for (tier in 0..2) {
                    val bottom = y + (26f - y) * (tier + 1) / 3f
                    val spread = 5f + tier * 2f
                    path.moveTo(x + sway, bottom - 10f)
                    path.lineTo(x + spread, bottom)
                    path.lineTo(x - spread, bottom)
                    path.close()
                }
                drawPath(path, if (i == 1) line else wash)
            }
            drawCircle(glint, 1.8f, Offset(50f, 7f + sway))
        }
        Accent.TEAL -> {
            for (i in 0..2) {
                val y = 10f + 6f * i
                val bend = 10f + 2f * sway
                path.reset()
                path.moveTo(5f + i * 2f, y)
                path.cubicTo(19f, y - bend, 25f, y + bend, 37f, y)
                path.cubicTo(50f, y - bend, 54f, y + bend, 67f - i * 2f, y)
                drawPath(path, if (i == 1) line else wash, style = Stroke(2f, cap = StrokeCap.Round))
            }
            drawCircle(glint, 2f, Offset(29f, 5f + sway))
        }
        Accent.BLUE -> {
            var last = Offset(6f, 22f)
            for (i in 0..4) {
                val star = Offset(6f + 15f * i, if (i % 2 == 0) 22f - i else 6f + 2f * i)
                if (i > 0) stroke(last, star, wash)
                val reach = if (i % 2 == 0) 2f else 4f + sway
                stroke(star - Offset(reach, 0f), star + Offset(reach, 0f), glint)
                stroke(star - Offset(0f, reach), star + Offset(0f, reach), glint)
                last = star
            }
        }
        Accent.CRIMSON -> {
            for (i in 0..2) {
                val x = 15f + i * 21f
                val y = if (i == 1) 13f else 19f
                rotate(sway * 5f, Offset(x, 1f)) {
                    stroke(Offset(x, 1f), Offset(x, y - 7f))
                    drawCircle(line, 7f, Offset(x, y))
                    stroke(Offset(x, y - 4f), Offset(x, y + 4f), glint)
                    stroke(Offset(x - 3f, y + 8f), Offset(x + 3f, y + 8f))
                }
            }
        }
        Accent.SEPIA -> {
            val pivot = Offset(36f, 16f)
            drawCircle(wash, 14f, pivot, style = Stroke(1.4f))
            stroke(Offset(6f, 16f), Offset(26f, 16f), wash)
            stroke(Offset(46f, 16f), Offset(66f, 16f), wash)
            rotate(30f + 12f * sway, pivot) {
                for (i in 0..1) rotate(180f * i, pivot) {
                    path.reset()
                    path.moveTo(32f, 16f)
                    path.lineTo(36f, 4f)
                    path.lineTo(40f, 16f)
                    drawPath(path, if (i == 0) glint else line)
                }
            }
        }
        Accent.CHARCOAL -> {
            for (i in 0..1) {
                val x = 23f + 21f * i
                val y = 12f - 8f * i
                path.reset()
                path.moveTo(x - 20f, 28f)
                path.lineTo(x, y)
                path.lineTo(x + 23f, 28f)
                drawPath(path, wash)
                stroke(Offset(x - 5f, y + 5f), Offset(x, y), line)
                stroke(Offset(x, y), Offset(x + 5f, y + 5f), line)
            }
            drawCircle(glint, 2f, Offset(16f + sway, 6f))
        }
    }
}
