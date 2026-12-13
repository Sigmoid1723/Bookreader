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
import kotlin.math.cos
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
    val phaseState = if (visible) rememberAmbientPhase(24_000) else rememberUpdatedState(0f)
    val path = remember { Path() }

    Canvas(modifier.clipToBounds()) {
        if (size.width < 25.dp.toPx()) return@Canvas
        val sky = showSky && size.width >= 56.dp.toPx()
        val width = if (sky) 96f else 72f
        val factor = minOf(size.width / width, size.height / 32f)
        val angle = phaseState.value * (2f * PI.toFloat())
        val sway = sin(angle)
        withTransform({
            translate((size.width - factor * width) / 2, (size.height - factor * 32f) / 2)
            scale(factor, factor, pivot = Offset.Zero)
        }) {
            drawReaderIllustration(accent, ink, foil, angle, path)
            if (sky) drawSkyMark(Offset(84f + sway, 12f), 8f, dark, foil.copy(alpha = .54f))
        }
    }
}

private val MiniPineTrees = arrayOf(Triple(17f, .76f, 1.6f), Triple(53f, .72f, 3.1f), Triple(35f, 1.0f, 0f))
private val MiniWaveStroke = Stroke(1.6f, cap = StrokeCap.Round)
private val MiniBlossomCenters = arrayOf(Offset(17f, 19f), Offset(36f, 14f), Offset(55f, 18f))
private val MiniOliveTrees = floatArrayOf(19f, 54f)
private val MiniAlpinePeaks = arrayOf(Triple(24f, 13f, 18f), Triple(46f, 6f, 22f))
private val MiniAlpineClouds = arrayOf(Triple(15f, 26f, 1f), Triple(52f, 22f, -1f))

internal fun DrawScope.drawReaderIllustration(
    accent: Accent, ink: Color, foil: Color, angle: Float, path: Path,
) {
    val sway = sin(angle)
    val line = ink.copy(alpha = .52f)
    val wash = ink.copy(alpha = .28f)
    val glint = foil.copy(alpha = .72f)
    fun stroke(a: Offset, b: Offset, color: Color = line) =
        drawLine(color, a, b, 1.45f, StrokeCap.Round)

    when (accent) {
        Accent.GREEN -> {
            // Grounded curved ridge + layered swaying evergreens + drifting golden fireflies.
            path.reset()
            path.moveTo(4f, 29f)
            path.quadraticTo(24f, 25f, 44f, 28f)
            path.quadraticTo(58f, 26f, 68f, 28f)
            path.lineTo(68f, 31f)
            path.lineTo(4f, 31f)
            path.close()
            drawPath(path, wash)
            for ((tx, s, ph) in MiniPineTrees) {
                rotate(3.5f * sin(2f * angle + ph), Offset(tx, 29f)) {
                    stroke(Offset(tx, 23f), Offset(tx, 29f), wash)
                    path.reset()
                    for (tier in 0..2) {
                        val bottom = (9f + 7f * tier) * s + 29f * (1f - s)
                        val spread = (4.5f + tier * 2.3f) * s
                        path.moveTo(tx, bottom - 8.5f * s)
                        path.lineTo(tx + spread, bottom)
                        path.lineTo(tx - spread, bottom)
                        path.close()
                    }
                    drawPath(path, if (s > .9f) line else wash)
                }
            }
            drawCircle(glint, 1.7f, Offset(23f + 2f * cos(angle), 9f + 1.5f * sin(2f * angle)))
            drawCircle(glint, 1.4f, Offset(47f + 2f * sin(angle), 12f + 1.5f * cos(2f * angle)))
        }
        Accent.TEAL -> {
            // Bobbing sailboat on two gentle rolling waves + gliding seagull.
            for (i in 0..1) {
                val y = 22f + 5f * i
                val bend = 3.5f * sin(2f * angle + i * 1.4f)
                path.reset()
                path.moveTo(4f, y)
                path.cubicTo(18f, y - bend, 26f, y + bend, 36f, y)
                path.cubicTo(48f, y - bend, 56f, y + bend, 68f, y)
                drawPath(path, if (i == 0) line else wash, style = MiniWaveStroke)
            }
            withTransform({
                translate(31f + 3f * sin(angle), 19f + 1.3f * sin(2f * angle))
                rotate(4f * cos(2f * angle), Offset.Zero)
            }) {
                path.reset()
                path.moveTo(-10f, 0f)
                path.lineTo(10f, 0f)
                path.lineTo(7f, 3.2f)
                path.lineTo(-7f, 3.2f)
                path.close()
                drawPath(path, line)
                stroke(Offset(-1f, -13f), Offset(-1f, 0f), line)
                path.reset()
                path.moveTo(0f, -12.5f)
                path.quadraticTo(6f, -7f, 7.5f, -1f)
                path.lineTo(0f, -1f)
                path.close()
                drawPath(path, glint)
                path.reset()
                path.moveTo(-2.2f, -10f)
                path.lineTo(-2.2f, -1f)
                path.lineTo(-8.5f, -1f)
                path.close()
                drawPath(path, wash)
            }
            val gp = Offset(52f + 2.5f * sin(angle), 9f + 1.2f * cos(2f * angle))
            val gw = 1.6f + 1f * sin(3f * angle)
            stroke(gp, gp - Offset(3.5f, gw), line)
            stroke(gp, gp + Offset(3.5f, -gw), line)
        }
        Accent.BLUE -> {
            // Tilted ringed Saturn planet + orbiting moon + twinkling stars.
            val cx = 36f
            val cy = 16.5f + 1.2f * sin(angle)
            val orbit = Offset(cx + 21f * cos(angle), cy + 8f * sin(angle))
            if (orbit.y < cy) drawCircle(glint, 2f, orbit)
            rotate(-18f + 3f * cos(angle), Offset(cx, cy)) {
                path.reset()
                path.moveTo(cx - 17f, cy)
                path.cubicTo(cx - 17f, cy - 5.5f, cx + 17f, cy - 5.5f, cx + 17f, cy)
                drawPath(path, wash, style = Stroke(1.3f))
                drawCircle(line, 8.2f, Offset(cx, cy))
                path.reset()
                path.moveTo(cx - 17f, cy)
                path.cubicTo(cx - 17f, cy + 6f, cx + 17f, cy + 6f, cx + 17f, cy)
                drawPath(path, glint, style = Stroke(1.8f, cap = StrokeCap.Round))
            }
            if (orbit.y >= cy) drawCircle(glint, 2f, orbit)
            for (s in arrayOf(Offset(14f, 9f), Offset(59f, 11f))) {
                val r = 2.6f + .8f * sin(2f * angle + s.x)
                stroke(s - Offset(r, 0f), s + Offset(r, 0f), glint)
                stroke(s - Offset(0f, r), s + Offset(0f, r), glint)
            }
        }
        Accent.PURPLE -> {
            // Three free-floating 5-petal blossoms (no branch) + two drifting petals.
            MiniBlossomCenters.forEachIndexed { i, c ->
                val p = c + Offset(1.5f * sin(angle + i), 1.8f * cos(angle + i * 1.4f))
                val r = if (i == 1) 3.4f else 2.5f
                rotate(14f * sin(angle + i * 1.3f), p) {
                    for (petalIdx in 0..4) {
                        rotate(petalIdx * 72f, p) {
                            drawCircle(if (i == 1) line else wash, r, p + Offset(0f, -r * 1.45f))
                        }
                    }
                    drawCircle(glint, r * .65f, p)
                }
            }
            for (i in 0..1) {
                val t = (angle / (2f * PI.toFloat()) + i * .5f) % 1f
                drawCircle(glint.copy(alpha = glint.alpha * sin(PI.toFloat() * t)), 1.4f, Offset(25f + i * 22f + 2f * sin(2f * angle + i), 3f + 26f * t))
            }
        }
        Accent.CRIMSON -> {
            // Subtle peaked rooftops along bottom + 3 swinging suspended lanterns.
            path.reset()
            path.moveTo(4f, 31f)
            for (i in 0..5) {
                val rx = 4f + i * 10.6f
                path.lineTo(rx, 26f)
                path.lineTo(rx + 5.3f, 22.5f)
                path.lineTo(rx + 10.6f, 26f)
            }
            path.lineTo(68f, 31f)
            path.close()
            drawPath(path, wash)
            for (i in 0..2) {
                val x = 18f + i * 18f
                val y = if (i == 1) 12f else 15.5f
                val r = if (i == 1) 5.5f else 4.2f
                rotate(sway * 5f + i * .6f * cos(2f * angle), Offset(x, 1f)) {
                    stroke(Offset(x, 1f), Offset(x, y - r), wash)
                    drawCircle(line, r, Offset(x, y))
                    stroke(Offset(x, y - r * .55f), Offset(x, y + r * .55f), glint)
                    stroke(Offset(x, y + r + 1f), Offset(x, y + r + 4f), line)
                }
            }
        }
        Accent.SEPIA -> {
            // Sweeping desert dune + saguaro cactus + mesa + gliding bird.
            path.reset()
            path.moveTo(4f, 28f)
            path.quadraticTo(24f, 31f, 44f, 22f)
            path.quadraticTo(56f, 18f, 68f, 24f)
            path.lineTo(68f, 31f)
            path.lineTo(4f, 31f)
            path.close()
            drawPath(path, wash)
            // Mesa
            path.reset()
            path.moveTo(42f, 24f)
            path.lineTo(45f, 11f)
            path.lineTo(54f, 11f)
            path.lineTo(57f, 17f)
            path.lineTo(62f, 24f)
            path.close()
            drawPath(path, line)
            // Cactus
            stroke(Offset(21f, 28f), Offset(21f, 10f), line)
            stroke(Offset(21f, 18f), Offset(16f, 16f), line)
            stroke(Offset(16f, 16f), Offset(16f, 12f), line)
            stroke(Offset(21f, 15f), Offset(25f, 13f), line)
            stroke(Offset(25f, 13f), Offset(25f, 10f), line)
            val bp = Offset(34f + 4f * sin(angle), 7f + 1.2f * cos(2f * angle))
            val bw = 1.6f + 1f * sin(3f * angle)
            stroke(bp, bp - Offset(3.5f, bw), glint)
            stroke(bp, bp + Offset(3.5f, -bw), glint)
        }
        Accent.OLIVE -> {
            // Rolling hill + miniature windmill with rotating sails + flanking olive trees.
            path.reset()
            path.moveTo(4f, 29f)
            path.cubicTo(20f, 27f, 28f, 20f, 37f, 20f)
            path.cubicTo(48f, 20f, 56f, 26f, 68f, 25f)
            path.lineTo(68f, 31f)
            path.lineTo(4f, 31f)
            path.close()
            drawPath(path, wash)
            // Flanking trees
            for (tx in MiniOliveTrees) {
                rotate(3f * sin(2f * angle + tx), Offset(tx, 26f)) {
                    stroke(Offset(tx, 20f), Offset(tx, 26f), wash)
                    drawCircle(line, 4.4f, Offset(tx, 18f))
                    drawCircle(glint, 1.2f, Offset(tx - 1.5f, 16.5f))
                }
            }
            // Windmill tower + rotating 4-blade sails
            path.reset()
            path.moveTo(31f, 23f)
            path.lineTo(33f, 11f)
            path.lineTo(37f, 8f)
            path.lineTo(41f, 11f)
            path.lineTo(43f, 23f)
            path.close()
            drawPath(path, line)
            val hub = Offset(37f, 11f)
            rotate(angle * 180f / PI.toFloat() + 20f, hub) {
                for (i in 0..3) {
                    rotate(i * 90f, hub) {
                        path.reset()
                        path.moveTo(hub.x, hub.y)
                        path.lineTo(hub.x + 9.5f, hub.y)
                        path.lineTo(hub.x + 9.5f, hub.y + 2.6f)
                        path.lineTo(hub.x + 3f, hub.y + 1.2f)
                        path.close()
                        drawPath(path, glint)
                    }
                }
                drawCircle(glint, 1.6f, hub)
            }
        }
        Accent.CHARCOAL -> {
            // Two chiseled alpine peaks with snow caps + drifting flat-matte clouds.
            for ((px, py, hw) in MiniAlpinePeaks) {
                path.reset()
                path.moveTo(px - hw, 29f)
                path.lineTo(px, py)
                path.lineTo(px + hw, 29f)
                path.close()
                drawPath(path, wash)
                path.reset()
                path.moveTo(px, py)
                path.lineTo(px + hw * .36f, py + 7.5f)
                path.lineTo(px + hw * .16f, py + 5.5f)
                path.lineTo(px, py + 7f)
                path.close()
                drawPath(path, glint)
            }
            for ((cx, cy, dir) in MiniAlpineClouds) {
                val ox = cx + 2.5f * dir * sin(angle)
                path.reset()
                path.moveTo(ox - 8f, cy)
                path.cubicTo(ox - 7f, cy - 3.5f, ox - 2f, cy - 4.5f, ox, cy - 2f)
                path.cubicTo(ox + 3f, cy - 4f, ox + 7f, cy - 2f, ox + 8f, cy)
                path.close()
                drawPath(path, line)
            }
            for (i in 0..2) {
                val t = (angle / (2f * PI.toFloat()) + i / 3f) % 1f
                drawCircle(glint.copy(alpha = glint.alpha * sin(PI.toFloat() * t)), 1.1f, Offset(18f + i * 18f + sway, 3f + 24f * t))
            }
        }
    }
}
