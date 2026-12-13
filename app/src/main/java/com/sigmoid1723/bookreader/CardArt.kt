package com.sigmoid1723.bookreader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal enum class CardLayout { Shelf, Action, Preview, Hero }

private val PineForegroundSpecs = arrayOf(
    Triple(-25f, 42f, .80f to 1.7f),
    Triple(27f, 43f, .78f to 3.2f),
    Triple(1f, 42f, 1.12f to 0f),
)
private val SurfacePineSpecs = arrayOf(
    Triple(-26f, 40f, .76f to 1.6f),
    Triple(26f, 41f, .74f to 3.1f),
    Triple(0f, 40f, 1.06f to 0f),
)
private val AlpineStars = arrayOf(Offset(-24f, -34f), Offset(18f, -38f), Offset(35f, -27f))
private val SurfaceMotifRim = Stroke(1.2f, cap = StrokeCap.Round)

@Composable
internal fun rememberCardArt(accent: Accent, foil: Color, layout: CardLayout): CardArt {
    return remember(accent, foil, layout) { CardArt(accent, foil, layout) }
}

// Reuse one scratch path per canvas. All fixed shapes are shared across cards.
// The foreground uses fixed vector shapes in a 100-unit square, including on narrow actions.
internal class CardArt(private val accent: Accent, private val foil: Color, val layout: CardLayout) {
    private val hero = layout == CardLayout.Hero
    private val preview = layout == CardLayout.Preview
    private val mood = accent.mood()
    private val ink = accent.lightBrand.copy(alpha = if (hero) .16f else .72f)
    private val surface = if (hero) mood.deepShadow.copy(alpha = .55f).compositeOver(accent.darkBrand) else mood.matteSurface
    private val heroBody = (if (hero) accent.lightBrand.copy(alpha = .24f) else accent.lightBrand.copy(alpha = .72f)).compositeOver(surface)
    private val heroShade = (if (hero) mood.deepShadow.copy(alpha = .45f) else mood.deepShadow.copy(alpha = .78f)).compositeOver(surface)
    private val heroSoft = (if (hero) accent.lightBrand.copy(alpha = .12f) else accent.lightBrand.copy(alpha = .36f)).compositeOver(surface)
    private val heroRoof = (if (hero) mood.deepShadow.copy(alpha = .68f) else mood.deepShadow.copy(alpha = .88f)).compositeOver(surface)
    private val planet = if (hero) ink else ink.compositeOver(mood.matteSurface)
    private val gold = foil.copy(alpha = if (hero) .24f else .92f)
    private val soft = ink.copy(alpha = ink.alpha * .52f)
    private val path = Path()
    private var edge = Stroke(0f)
    private val outline = Stroke(1.5f, cap = StrokeCap.Round)
    private val fineOutline = Stroke(1.0f, cap = StrokeCap.Round)
    private var skylineSize = Size.Zero
    // Keep the dune behind the Appearance labels close to the background color.
    private val dune = if (accent == Accent.SEPIA) {
        val alpha = if (preview) .12f else ink.alpha * .56f
        ink.copy(alpha = alpha).compositeOver(if (hero) accent.darkBrand else mood.matteSurface)
    } else Color.Unspecified
    private val waves = if (accent == Accent.TEAL) {
        Array(if (hero) 2 else 4) { i ->
            lerp(mood.deepShadow, ink, .32f - i * .095f).copy(alpha = if (hero) .15f else .78f)
        }
    } else emptyArray()

    fun draw(scope: DrawScope, angle: Float, breath: Float) = with(scope) {
        val w = size.width
        val h = size.height
        if (accent == Accent.TEAL) drawWaves(w, h, angle)
        if (accent == Accent.CRIMSON) rooftops(w, h, angle)
        if (accent == Accent.GREEN) pineRidges(w, h, angle)

        // The preview has labels at the start. The hero reserves 60dp plus padding for its cover.
        val span = when (layout) {
            CardLayout.Hero -> minOf(h * .72f, w * .32f)
            CardLayout.Preview -> minOf(h, w * .18f)
            CardLayout.Action -> minOf(h, w * .60f)
            CardLayout.Shelf -> minOf(h, w * .65f)
        }
        val anchor = when (layout) {
            CardLayout.Hero -> minOf(w * .64f, w - 82.dp.toPx() - span * .45f)
            CardLayout.Preview -> w - 1.22f * span
            CardLayout.Action -> w * .44f
            CardLayout.Shelf -> w * .47f
        }
        // Action cards already mirror their whole canvas, including the angled cutout.
        val x = if (layout != CardLayout.Action && layoutDirection == LayoutDirection.Rtl) w - anchor else anchor
        val scale = span / 100f
        val spread = if (hero || preview) 100f else w / scale
        val ground = when (accent) {
            Accent.SEPIA -> .27f * (h - span)
            Accent.GREEN, Accent.OLIVE, Accent.CHARCOAL -> if (hero) .18f * (h - span) else .14f * (h - span)
            else -> 0f
        }
        val bottom = (h * .5f - ground) / scale + 2f
        withTransform({
            // Keep grounded silhouettes planted cleanly in the card floor when aspect ratios change.
            translate(x, h * .5f + ground)
            scale(scale, scale, pivot = Offset.Zero)
        }) {
            when (accent) {
                Accent.TEAL -> sailboat(angle)
                Accent.BLUE -> planets(angle, breath, spread)
                Accent.PURPLE -> blossoms(angle, breath, spread)
                Accent.OLIVE -> oliveScene(angle, breath, w / scale, bottom)
                Accent.CRIMSON -> lanterns(angle, breath, h / scale)
                Accent.SEPIA -> desert(angle, breath, spread)
                Accent.GREEN -> pineScene(angle, breath)
                Accent.CHARCOAL -> alpineScene(angle, breath, bottom)
            }
        }
        if (accent == Accent.SEPIA) sand(w, h, angle)
        if (accent == Accent.CHARCOAL) alpineSnow(w, h, angle)
    }

    private fun DrawScope.drawWaves(w: Float, h: Float, angle: Float) {
        val width = .65.dp.toPx()
        if (edge.width != width) edge = Stroke(width)
        for (i in waves.indices) {
            val bend = .085f * h * sin(angle * 2f + i * 1.4f)
            path.reset()
            path.moveTo(0f, h * (.61f + i * .094f))
            repeat(4) {
                path.relativeCubicTo(w * .08f, -bend, w * .17f, bend, w * .25f, 0f)
            }
            path.lineTo(w + 1f, h + 1f)
            path.lineTo(-1f, h + 1f)
            drawPath(path, waves[i])
            drawPath(path, soft, style = edge)
        }
    }

    private fun DrawScope.rooftops(w: Float, h: Float, angle: Float) {
        val n = (w / h * 5f).toInt().coerceIn(6, 18)
        val width = w / n
        val tile = width * .09f
        if (size != skylineSize) {
            skylineSize = size
            path.reset()
            for (i in 0 until n) {
                val x = width * i
                val y = h * (.77f + (i * 7 % 5) * .032f)
                path.moveTo(x, h)
                path.lineTo(x, y)
                path.lineTo(x + width * .5f, y - .085f * h)
                path.lineTo(x + width, y)
                path.lineTo(x + width, h)
            }
        }
        drawPath(path, mood.deepShadow.copy(alpha = if (hero) .32f else .88f))
        for (i in 0 until n) {
            val x = width * (i + .5f)
            val y = h * (.78f + (i * 7 % 5) * .032f)
            val glow = .42f + .22f * sin(2f * angle + i)
            drawRect(gold.copy(alpha = gold.alpha * glow), Offset(x - tile, y), Size(2f * tile, .054f * h))
        }
    }

    private fun DrawScope.sailboat(angle: Float) {
        val bob = 3f * sin(2f * angle)
        withTransform({
            translate(7f * sin(angle), 10f + bob)
            rotate(5f * cos(2f * angle), Offset.Zero)
        }) {
            drawPath(hull, ink)
            drawPath(mainsail, gold)
            drawPath(jib, ink)
            drawLine(ink, Offset(-3f, -39f), Offset(-3f, 1f), 1.5f)
        }
        for (i in 0..2) {
            val x = 4f * sin(angle + i)
            val y = 21f + i * 6f + bob * .5f
            val reach = 16f - 4f * i
            drawLine(soft, Offset(x - reach, y), Offset(x + reach, y), 1.6f, StrokeCap.Round)
        }
        for (i in 0..1) {
            val wing = 3f + 1.8f * sin(3f * angle + i)
            val p = Offset(21f + i * 12f + 5f * sin(angle), -25f - i * 7f + bob)
            drawLine(ink, p, p - Offset(5f, wing), 1.5f, StrokeCap.Round)
            drawLine(ink, p, p + Offset(5f, -wing), 1.5f, StrokeCap.Round)
        }
    }

    private fun DrawScope.planets(angle: Float, breath: Float, spread: Float) {
        for (i in 0..10) {
            val x = ((i * 7 % 11) - 5) * spread * .085f + 3f * sin(angle + i)
            val y = ((i * 5 % 9) - 4) * 9f + 2f * cos(angle + i)
            val glow = .7f + .3f * sin(2f * angle + i * 1.6f)
            glint(Offset(x, y), (if (i % 3 == 0) 4.6f else 2.2f) * glow, glow)
        }
        val orbit = Offset(39f * cos(angle), 28f * sin(angle))
        val satellite = gold.copy(alpha = gold.alpha * (.7f + .25f * sin(angle)))
        if (orbit.y < 0f) drawCircle(satellite, 4f, orbit)

        // The back arc disappears behind the planet. The front arc crosses its face.
        withTransform({
            translate(0f, 3f * sin(angle))
            rotate(-23f + 5f * cos(angle), Offset.Zero)
        }) {
            drawPath(backRing, soft, style = outline)
            drawCircle(planet, 21f, Offset.Zero)
            drawPath(planetShadow, mood.deepShadow.copy(alpha = if (hero) .26f else .55f))
            drawPath(frontRing, gold)
            drawPath(frontRim, gold, style = outline)
        }
        if (orbit.y >= 0f) drawCircle(satellite, 4f, orbit)

        val glow = sin(angle)
        if (glow > 0f) {
            val t = .5f - .5f * cos(angle)
            val head = Offset(40f - 76f * t, -43f + 19f * t)
            drawLine(soft.copy(alpha = soft.alpha * glow), head, head + Offset(19f, -5f) * glow, 1.6f, StrokeCap.Round)
            drawCircle(gold, (1.4f + breath) * glow, head)
        }
    }

    private fun DrawScope.glint(p: Offset, radius: Float, opacity: Float) {
        withTransform({
            translate(p.x, p.y)
            scale(radius, radius, Offset.Zero)
        }) { drawPath(spark, gold.copy(alpha = gold.alpha * opacity)) }
    }

    private fun DrawScope.blossoms(angle: Float, breath: Float, spread: Float) {
        // Let the blossoms drift independently. Keep the cluster tight on the preview strip.
        val spacing = (spread / 185f).coerceIn(1f, 1.35f)
        for (i in blooms.indices) {
            val bloom = blooms[i]
            val phase = angle + i * 1.7f
            val x = bloom.center.x * spacing + 4f * sin(phase)
            val y = bloom.center.y + 5f * cos(phase)
            val r = bloom.scale * (.96f + .09f * sin(2f * angle + i))
            withTransform({
                translate(x, y)
                rotate(22f * sin(phase) + i * 51f, Offset.Zero)
                scale(r, r, Offset.Zero)
            }) {
                drawPath(florets, if (i < 3) ink else soft)
                drawPath(petalVeins, mood.deepShadow.copy(alpha = ink.alpha * .58f))
                drawCircle(gold, 3.6f + breath, Offset.Zero)
                if (layout == CardLayout.Shelf || i == 0) drawPath(stamens, gold)
            }
        }
        for (i in 0..6) {
            val t = (angle / (2f * PI.toFloat()) + i / 7f) % 1f
            val x = ((5 * i % 7) - 3f) * spread * .13f + 9f * sin(2f * angle + i)
            withTransform({
                translate(x, -42f + 86f * t)
                rotate(360f * t + i * 43f, Offset.Zero)
            }) {
                drawPath(petal, gold.copy(alpha = gold.alpha * .75f * sin(t * PI.toFloat())))
            }
        }
    }

    private fun DrawScope.lanterns(angle: Float, breath: Float, height: Float) {
        for (i in 0..2) {
            val x = (i - 1) * 28f
            val y = if (i == 1) -14f else 5f - i * 3f
            val r = if (i == 1) 12f else 9f
            val p = Offset(x, y)
            val top = Offset(x, -height * .5f)
            rotate(8f * sin(angle * 2f + i * 1.3f), Offset(x, -46f)) {
                drawLine(soft, top - Offset(0f, 3f), p, 1.5f)
                drawCircle(gold.copy(alpha = gold.alpha * (.08f + .08f * breath)), r * (1.35f + .2f * breath), p)
                drawCircle(ink, r, p)
                drawLine(gold, p - Offset(0f, r * .55f), p + Offset(0f, r * .55f), 3f, StrokeCap.Round)
                for (sign in -1..1 step 2) {
                    val cap = p + Offset(0f, sign * r)
                    drawLine(gold, cap - Offset(4f, 0f), cap + Offset(4f, 0f), 2f, StrokeCap.Round)
                }
                drawLine(ink, p + Offset(0f, r + 2f), p + Offset(0f, r + 9f), 2f, StrokeCap.Round)
            }
        }
    }

    private fun DrawScope.desert(angle: Float, breath: Float, spread: Float) {
        // The mesa and cacti keep their proportions even in a very wide card.
        val spacing = (spread / 160f).coerceIn(1f, 1.5f)
        val rise = if (layout == CardLayout.Preview) -5f else 0f
        withTransform({ translate(24f * spacing, rise) }) {
            drawPath(mesa, soft)
            drawPath(mesaFace, ink.copy(alpha = ink.alpha * (.32f + .19f * breath)))
        }
        withTransform({ translate(-16f * spacing, 0f) }) {
            drawPath(cactus, ink, style = cactusStroke)
            withTransform({
                translate(21f, 11f)
                scale(-.52f, .52f, Offset.Zero)
            }) { drawPath(cactus, ink, style = cactusStroke) }
        }
        // Two birds ride the updraft over the butte.
        for (i in 0..1) {
            val p = Offset(9f + 15f * i + 11f * sin(angle), -26f - i * 7f + 3f * cos(2f * angle + i))
            val wing = 2.5f + 2.3f * sin(4f * angle + i)
            drawLine(gold, p, p - Offset(5f, wing), 1.7f, StrokeCap.Round)
            drawLine(gold, p, p + Offset(5f, -wing), 1.7f, StrokeCap.Round)
        }
        for (i in 0..5) {
            val t = (angle / (2f * PI.toFloat()) + i / 6f) % 1f
            val p = Offset((t - .5f) * spread * .78f, 13f - i * 2f + 3f * sin(2f * angle + i))
            drawCircle(gold.copy(alpha = gold.alpha * sin(t * PI.toFloat())), 1.1f, p)
        }
    }

    private fun DrawScope.sand(w: Float, h: Float, angle: Float) {
        // A single windswept crest with a sharply shaded slip face.
        val crest = w * (.68f + .04f * sin(angle))
        path.reset()
        path.moveTo(0f, h * .66f)
        path.quadraticTo(w * .35f, h * .93f, crest, h * .64f)
        path.quadraticTo(w * .84f, h * .52f, w, h * .64f)
        path.lineTo(w, h)
        path.lineTo(0f, h)
        path.close()
        drawPath(path, dune)
        path.reset()
        path.moveTo(crest, h * .64f)
        path.quadraticTo(w * .55f, h * .78f, w * .43f, h)
        path.lineTo(w, h)
        path.lineTo(w, h * .82f)
        path.quadraticTo(w * .8f, h * .84f, crest, h * .64f)
        drawPath(path, mood.deepShadow.copy(alpha = if (hero) .22f else .76f))
    }

    private fun DrawScope.pineRidges(w: Float, h: Float, angle: Float) {
        val width = .65.dp.toPx()
        if (edge.width != width) edge = Stroke(width)
        val backAlpha = when (layout) {
            CardLayout.Preview -> .10f
            CardLayout.Hero -> .22f
            else -> .42f
        }
        val mistAlpha = when (layout) {
            CardLayout.Preview -> .05f
            CardLayout.Hero -> .08f
            else -> .14f
        }
        val frontAlpha = when (layout) {
            CardLayout.Preview -> .26f
            CardLayout.Hero -> .42f
            else -> .68f
        }
        val backDrift = w * .016f * sin(angle)
        path.reset()
        path.moveTo(-2f, h * .76f)
        path.cubicTo(w * .24f + backDrift, h * .67f, w * .52f, h * .79f, w * .78f - backDrift, h * .70f)
        path.quadraticTo(w * .91f, h * .66f, w + 2f, h * .74f)
        path.lineTo(w + 2f, h + 2f)
        path.lineTo(-2f, h + 2f)
        path.close()
        drawPath(path, lerp(mood.deepShadow, accent.lightBrand, .22f).copy(alpha = backAlpha))
        drawPath(path, soft, style = edge)

        val mistDrift = w * .025f * cos(angle)
        path.reset()
        path.moveTo(-w * .05f + mistDrift, h * .76f)
        path.cubicTo(w * .26f + mistDrift, h * .71f, w * .58f + mistDrift, h * .81f, w * 1.05f + mistDrift, h * .73f)
        path.lineTo(w * 1.05f + mistDrift, h * .80f)
        path.cubicTo(w * .58f + mistDrift, h * .85f, w * .26f + mistDrift, h * .77f, -w * .05f + mistDrift, h * .82f)
        path.close()
        drawPath(path, accent.lightBrand.copy(alpha = mistAlpha))

        val frontDrift = w * .012f * sin(angle + 1.4f)
        path.reset()
        path.moveTo(-2f, h * .85f)
        path.cubicTo(w * .28f - frontDrift, h * .78f, w * .56f + frontDrift, h * .88f, w * .84f, h * .80f)
        path.quadraticTo(w * .93f, h * .78f, w + 2f, h * .83f)
        path.lineTo(w + 2f, h + 2f)
        path.lineTo(-2f, h + 2f)
        path.close()
        drawPath(path, mood.deepShadow.copy(alpha = frontAlpha))
        drawPath(path, ink, style = edge)
    }

    private fun DrawScope.pineScene(angle: Float, breath: Float) {
        // Distant background pine for layered canopy depth.
        rotate(2.2f * sin(angle * 2f + .8f), Offset(-14f, 39f)) {
            withTransform({
                translate(-14f, 39f)
                scale(.64f, .64f, Offset.Zero)
            }) {
                drawLine(heroSoft, Offset(0f, -10f), Offset(0f, 2f), 2.8f, StrokeCap.Round)
                drawPath(pineCrown, heroSoft)
            }
        }
        // Three foreground sculpted pines with crisp matte silhouettes and golden lit rims.
        for (spec in PineForegroundSpecs) {
            val tx = spec.first
            val baseY = spec.second
            val s = spec.third.first
            val phase = spec.third.second
            val sway = (if (s > 1f) 2.4f else 3.2f) * sin(angle * 2f + phase)
            rotate(sway, Offset(tx, baseY)) {
                withTransform({
                    translate(tx, baseY)
                    scale(s, s, Offset.Zero)
                }) {
                    drawLine(heroShade, Offset(0f, -10f), Offset(0f, 2f), 3.4f, StrokeCap.Round)
                    drawPath(pineCrown, heroBody)
                    drawPath(pineShade, heroShade)
                    drawPath(pineRim, gold, style = fineOutline)
                }
            }
        }
        // Two quiet woodland birds gliding above the canopy.
        for (i in 0..1) {
            val p = Offset(11f + 13f * i + 7f * sin(angle), -37f - i * 6f + 2.5f * cos(2f * angle + i))
            val wing = 2.2f + 1.8f * sin(3f * angle + i)
            drawLine(gold, p, p - Offset(4.5f, wing), 1.4f, StrokeCap.Round)
            drawLine(gold, p, p + Offset(4.5f, -wing), 1.4f, StrokeCap.Round)
        }
        // Seven warm golden fireflies hovering on seamless Lissajous loops.
        val haloAlpha = if (hero) .16f else .22f
        val coreAlpha = if (hero) .60f else .92f
        for (i in 0..6) {
            val bx = -34f + i * 11.8f
            val by = -24f + (i * 17 % 42)
            val p = Offset(bx + 6f * cos(angle + i * 1.1f), by + 5f * sin(angle + i * 1.5f))
            val glow = .55f + .45f * sin(2f * angle + i * 1.7f)
            drawCircle(foil.copy(alpha = haloAlpha * glow), 4.4f + breath, p)
            drawCircle(foil.copy(alpha = coreAlpha * glow), 1.6f + .4f * breath, p)
        }
    }

    private fun DrawScope.oliveScene(angle: Float, breath: Float, width: Float, bottom: Float) {
        val backHillAlpha = when (layout) {
            CardLayout.Preview -> .08f
            CardLayout.Hero -> .11f
            else -> .28f
        }
        val backCrestAlpha = when (layout) {
            CardLayout.Preview -> .10f
            CardLayout.Hero -> .14f
            else -> .32f
        }
        val frontHillAlpha = when (layout) {
            CardLayout.Preview -> .34f
            CardLayout.Hero -> .42f
            else -> .72f
        }
        val frontCrestAlpha = when (layout) {
            CardLayout.Preview -> .18f
            CardLayout.Hero -> .22f
            else -> .46f
        }
        // Sweeping asymmetric distant Tuscan hill (no flat horizontal line across the left).
        path.reset()
        path.moveTo(-width, 46f)
        path.cubicTo(-width * .48f, 34f, -72f, 18f, -26f, 25f)
        path.cubicTo(-4f, 28f, 8f, 12f, 26f, 11f)
        path.cubicTo(48f, 10f, width * .55f, 20f, width, 24f)
        path.lineTo(width, bottom)
        path.lineTo(-width, bottom)
        path.close()
        drawPath(path, accent.lightBrand.copy(alpha = backHillAlpha))
        path.reset()
        path.moveTo(-width, 46f)
        path.cubicTo(-width * .48f, 34f, -72f, 18f, -26f, 25f)
        path.cubicTo(-4f, 28f, 8f, 12f, 26f, 11f)
        path.cubicTo(48f, 10f, width * .55f, 20f, width, 24f)
        drawPath(path, gold.copy(alpha = backCrestAlpha), style = fineOutline)

        // Rounded foreground hilltop knoll crowning cleanly beneath the windmill.
        path.reset()
        path.moveTo(-width, 50f)
        path.cubicTo(-width * .42f, 44f, -64f, 35f, -6f, 25f)
        path.cubicTo(14f, 22f, 24f, 25f, 34f, 27f)
        path.cubicTo(width * .45f, 32f, width * .55f, 36f, width, 32f)
        path.lineTo(width, bottom)
        path.lineTo(-width, bottom)
        path.close()
        drawPath(path, mood.deepShadow.copy(alpha = frontHillAlpha))
        path.reset()
        path.moveTo(-width, 50f)
        path.cubicTo(-width * .42f, 44f, -64f, 35f, -6f, 25f)
        path.cubicTo(14f, 22f, 24f, 25f, 34f, 27f)
        path.cubicTo(width * .45f, 32f, width * .55f, 36f, width, 32f)
        drawPath(path, accent.lightBrand.copy(alpha = frontCrestAlpha), style = fineOutline)

        // Winding sunlit stone footpath from the windmill door to the card bottom.
        path.reset()
        path.moveTo(-9f, 27f)
        path.cubicTo(-10f, 36f, -25f, (27f + bottom) * .56f, -34f, bottom)
        path.lineTo(-12f, bottom)
        path.cubicTo(-10f, (27f + bottom) * .58f, -1f, 36f, -3f, 27f)
        path.close()
        drawPath(path, gold.copy(alpha = if (hero) .20f else .52f))
        path.reset()
        path.moveTo(-9f, 27f)
        path.cubicTo(-10f, 36f, -25f, (27f + bottom) * .56f, -34f, bottom)
        drawPath(path, soft, style = fineOutline)

        // Slender swaying cypresses flanking the grove.
        for (i in 0..1) {
            val cx = if (i == 0) -39f else 36f
            val cy = if (i == 0) 31f else 28f
            val s = if (i == 0) 1f else .85f
            rotate(3.5f * sin(angle * 2f + i * 1.9f), Offset(cx, cy)) {
                withTransform({
                    translate(cx, cy)
                    scale(s, s, Offset.Zero)
                }) {
                    drawLine(heroShade, Offset(0f, -4f), Offset(0f, 2f), 2.2f, StrokeCap.Round)
                    drawPath(cypressCrown, heroBody)
                    drawPath(cypressShade, heroShade)
                }
            }
        }

        // Rounded multi-lobe olive trees flanking the windmill (opaque matte crowns, no overlap ghosting).
        for (i in 0..1) {
            val tx = if (i == 0) -27f else 20f
            val ty = if (i == 0) 29f else 27f
            val s = if (i == 0) 1f else 1.06f
            rotate(4f * sin(angle * 2f + i * 1.3f + .5f), Offset(tx, ty)) {
                withTransform({
                    translate(tx, ty)
                    scale(s, s, Offset.Zero)
                }) {
                    drawLine(heroShade, Offset(0f, -12f), Offset(0f, 2f), 2.6f, StrokeCap.Round)
                    drawPath(oliveCrown, heroBody)
                    drawPath(oliveShade, heroShade)
                    drawCircle(gold, 1.5f, Offset(-3f, -19f))
                    drawCircle(gold, 1.3f, Offset(4f, -21f))
                    drawCircle(gold, 1.2f, Offset(6f, -15f))
                }
            }
        }

        // Architectural windmill with crisp matte tower, conical roof, warm doorway & loft glow, and lattice sails.
        drawPath(mill, heroBody)
        drawPath(millShadow, heroShade)
        drawPath(millRoof, heroRoof)
        drawLine(gold, Offset(-6f, -22f), Offset(4f, -12f), 1.3f, StrokeCap.Round)
        drawPath(mill, accent.lightBrand.copy(alpha = if (hero) .28f else .76f), style = fineOutline)
        drawLine(gold.copy(alpha = if (hero) .38f + .10f * breath else .82f + .12f * breath), Offset(-6f, 26f), Offset(-6f, 19f), 5.4f, StrokeCap.Round)
        drawCircle(foil.copy(alpha = (if (hero) .18f else .28f) + .08f * breath), 4.6f, Offset(-6f, 4f))
        drawCircle(foil.copy(alpha = (if (hero) .48f else .88f) + .10f * breath), 2.1f, Offset(-6f, 4f))

        val hub = Offset(-6f, -12f)
        withTransform({
            translate(hub.x, hub.y)
            rotate(angle * 180f / PI.toFloat() + 22f, Offset.Zero)
        }) {
            drawPath(sails, gold.copy(alpha = if (hero) .28f else .86f))
            drawPath(sailsLattice, accent.lightBrand.copy(alpha = if (hero) .34f else .78f), style = fineOutline)
            drawCircle(foil.copy(alpha = if (hero) .56f else .95f), 3.2f, Offset.Zero)
        }

        // Warm sunlit breeze: drifting olive leaves and soaring meadow birds.
        for (i in 0..5) {
            val t = (angle / (2f * PI.toFloat()) + i / 6f) % 1f
            val lx = -38f + t * 82f + 4f * sin(2f * angle + i)
            val ly = -28f + (i * 11 % 38) + 7f * sin(2f * angle + i * 1.4f)
            withTransform({
                translate(lx, ly)
                rotate(360f * t + i * 57f, Offset.Zero)
            }) {
                drawPath(oliveLeaf, foil.copy(alpha = (if (hero) .40f else .72f) * sin(t * PI.toFloat())))
            }
        }
        for (i in 0..1) {
            val p = Offset(14f + 12f * i + 7f * sin(angle), -34f - i * 7f + 2f * cos(2f * angle + i))
            val wing = 2.1f + 1.6f * sin(3f * angle + i)
            drawLine(gold, p, p - Offset(4.2f, wing), 1.3f, StrokeCap.Round)
            drawLine(gold, p, p + Offset(4.2f, -wing), 1.3f, StrokeCap.Round)
        }
    }

    private fun DrawScope.drawCloud(
        x: Float,
        y: Float,
        scale: Float,
        cloud: Path,
        fill: Color,
        rim: Color? = null,
    ) {
        withTransform({
            translate(x, y)
            scale(scale, scale, Offset.Zero)
        }) {
            drawPath(cloud, fill)
            if (rim != null) drawPath(cloud, rim, style = fineOutline)
        }
    }

    private fun DrawScope.alpineScene(angle: Float, breath: Float, bottom: Float) {
        // High-altitude drifting clouds behind the peaks so summits rise boldly in front.
        drawCloud(
            x = -62f + 11f * sin(angle),
            y = -16f + 1.5f * cos(2f * angle),
            scale = 1.05f,
            cloud = alpineCloudWide,
            fill = accent.lightBrand.copy(alpha = if (hero) .10f else .24f),
        )
        drawCloud(
            x = 34f + 8f * sin(angle + 2.2f),
            y = -25f + 1.5f * cos(2f * angle + 1f),
            scale = .82f,
            cloud = alpineCloudSmall,
            fill = accent.lightBrand.copy(alpha = if (hero) .13f else .30f),
        )

        // Left shoulder peak
        drawPeak(
            apex = Offset(-29f, -14f),
            leftX = -68f,
            rightX = 2f,
            ridgeOffset = -4f,
            bottom = bottom,
            shadowAlpha = .42f,
            litAlpha = .16f,
            capDepth = 15f,
            capAlpha = .24f,
        )
        // Right flank peak
        drawPeak(
            apex = Offset(25f, -20f),
            leftX = -8f,
            rightX = 64f,
            ridgeOffset = -5f,
            bottom = bottom,
            shadowAlpha = .46f,
            litAlpha = .18f,
            capDepth = 17f,
            capAlpha = .26f,
        )
        // Prominent central summit in front
        drawPeak(
            apex = Offset(-2f, -38f),
            leftX = -50f,
            rightX = 48f,
            ridgeOffset = 6f,
            bottom = bottom,
            shadowAlpha = .52f,
            litAlpha = .24f,
            capDepth = 22f,
            capAlpha = .34f,
        )

        // High-altitude wind spindrift plume streaming off the summit.
        for (i in 0..1) {
            val wave = 3.5f * sin(2f * angle + i * 1.4f)
            val yOff = i * 4.5f
            path.reset()
            path.moveTo(-2f, -38f + i * 1.5f)
            path.cubicTo(6f, -43f + wave + yOff, 15f, -36f - wave * .7f + yOff, 24f + i * 4f, -42f + yOff * .5f)
            drawPath(
                path,
                foil.copy(alpha = (.24f - i * .07f) * (.75f + .25f * breath)),
                style = fineOutline,
            )
        }

        // Three quiet frost glints twinkling above the peaks.
        for (i in AlpineStars.indices) {
            val glow = .6f + .4f * sin(2f * angle + i * 2.1f)
            glint(AlpineStars[i], (2.2f + .8f * breath) * glow, glow * (if (hero) .42f else .82f))
        }

        // Foreground alpine cloud bank hugging the lower slopes (no flat horizontal line).
        if (hero || layout == CardLayout.Shelf) {
            drawCloud(
                x = -108f + 12f * sin(angle + 1.4f),
                y = 44f,
                scale = 1.15f,
                cloud = alpineCloudSmall,
                fill = accent.lightBrand.copy(alpha = if (hero) .08f else .18f),
            )
        }
        drawCloud(
            x = -38f + 10f * cos(angle),
            y = 36f + 1.2f * sin(2f * angle),
            scale = 1.12f,
            cloud = alpineCloudWide,
            fill = accent.lightBrand.copy(alpha = if (hero) .18f else .34f).compositeOver(surface),
            rim = foil.copy(alpha = if (hero) .16f else .42f),
        )
        drawCloud(
            x = 18f + 8f * cos(angle + 1.9f),
            y = 26f + 1.2f * sin(2f * angle + 1f),
            scale = .86f,
            cloud = alpineCloudSmall,
            fill = foil.copy(alpha = if (hero) .18f else .36f),
        )
        drawCloud(
            x = -8f + 11f * sin(angle + .8f),
            y = 46f + 1f * cos(2f * angle),
            scale = 1.22f,
            cloud = alpineCloudWide,
            fill = foil.copy(alpha = if (hero) .14f else .28f),
        )
    }

    private fun DrawScope.drawPeak(
        apex: Offset,
        leftX: Float,
        rightX: Float,
        ridgeOffset: Float,
        bottom: Float,
        shadowAlpha: Float,
        litAlpha: Float,
        capDepth: Float,
        capAlpha: Float,
    ) {
        val midY = apex.y + (bottom - apex.y) * .48f
        val midX = apex.x + ridgeOffset * .4f
        val footX = apex.x + ridgeOffset
        val sAlpha = if (hero) shadowAlpha else (shadowAlpha * 1.45f).coerceAtMost(.88f)
        val lAlpha = if (hero) litAlpha else (litAlpha * 2.4f).coerceAtMost(.62f)
        val cAlpha = if (hero) capAlpha else (capAlpha * 2.4f).coerceAtMost(.92f)
        // Shadowed left facet (composited matte so foreground peaks cleanly occlude rear peaks)
        path.reset()
        path.moveTo(apex.x, apex.y)
        path.lineTo(midX, midY)
        path.lineTo(footX, bottom)
        path.lineTo(leftX, bottom)
        path.close()
        drawPath(path, mood.deepShadow.copy(alpha = sAlpha).compositeOver(surface))

        // Lit right facet
        path.reset()
        path.moveTo(apex.x, apex.y)
        path.lineTo(rightX, bottom)
        path.lineTo(footX, bottom)
        path.lineTo(midX, midY)
        path.close()
        drawPath(path, accent.lightBrand.copy(alpha = lAlpha).compositeOver(surface))

        // Serrated icy snow cap chevron on the upper lit facet
        val frac = capDepth / (bottom - apex.y)
        val capRightX = apex.x + (rightX - apex.x) * frac
        val capRightY = apex.y + capDepth
        val capRidgeX = apex.x + (midX - apex.x) * (frac * 2f).coerceAtMost(1f)
        val capRidgeY = apex.y + capDepth * .92f
        val notchX = (capRidgeX + capRightX) * .5f
        val notchY = capRightY - capDepth * .28f
        path.reset()
        path.moveTo(apex.x, apex.y)
        path.lineTo(capRightX, capRightY)
        path.lineTo(notchX, notchY)
        path.lineTo(capRidgeX, capRidgeY)
        path.close()
        drawPath(path, foil.copy(alpha = cAlpha).compositeOver(surface))

        // Crisp architectural summit and arête edge
        path.reset()
        path.moveTo(leftX, bottom)
        path.lineTo(apex.x, apex.y)
        path.lineTo(rightX, bottom)
        path.moveTo(apex.x, apex.y)
        path.lineTo(midX, midY)
        path.lineTo(footX, bottom)
        drawPath(path, gold, style = fineOutline)
    }

    private fun DrawScope.alpineSnow(w: Float, h: Float, angle: Float) {
        // Two-layer parallax snowfall, kept off left text on Hero and Preview cards.
        val unit = 1.dp.toPx()
        val restrictRight = hero || preview
        for (i in 0 until 16) {
            val foreground = i >= 8
            val t = (angle / (2f * PI.toFloat()) + i / 16f) % 1f
            val raw = (((i * 7 + 3) % 16) + .5f) / 16f
            val baseX = if (restrictRight) .35f + raw * .65f else .04f + raw * .92f
            val sway = (if (foreground) .032f else .018f) * sin(2f * angle + i)
            val x = (baseX + sway) * w
            val y = t * h
            val fade = sin(PI.toFloat() * t)
            val r = unit * if (foreground) (1.05f + (i % 3) * .32f) else (.62f + (i % 2) * .22f)
            val peakAlpha = when {
                hero && foreground -> .42f
                hero -> .22f
                foreground -> .78f
                else -> .42f
            }
            drawCircle(foil.copy(alpha = peakAlpha * fade), r, Offset(x, y))
        }
    }
}

/**
 * Draws a synced, placement-aware theme motif for floating menus, reading trays,
 * and reader toolbars using caller-provided contrast-blended inks and one scratch Path.
 */
internal fun DrawScope.drawSurfaceMotif(
    accent: Accent,
    angle: Float,
    breath: Float,
    line: Color,
    shade: Color,
    foil: Color,
    placement: ScenePlacement,
    scratch: Path,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val tallMenu = placement == ScenePlacement.Playback && h > 96.dp.toPx()
    val footer = placement == ScenePlacement.Footer
    val header = placement == ScenePlacement.Header
    val richHeader = header && h > 76.dp.toPx()
    val rich = footer || tallMenu || richHeader
    val span = when {
        tallMenu -> minOf(h * .46f, w * .52f)
        footer -> minOf(h * .72f, 64.dp.toPx())
        header -> minOf(h * .70f, 64.dp.toPx())
        placement == ScenePlacement.Playback -> minOf(h * .82f, w * .48f)
        else -> minOf(h * .80f, 34.dp.toPx())
    }
    val rawAnchorX = when {
        tallMenu -> w * .70f
        footer -> w * .42f
        header -> w * .44f
        placement == ScenePlacement.Playback -> w * .52f
        else -> w * .74f
    }
    val scale = span / 100f
    // Ground landscape motifs directly to the bottom edge so nothing floats in mid-air.
    val anchorY = when (accent) {
        Accent.GREEN -> if (rich) h - 38f * scale else h - 34f * scale
        Accent.TEAL -> if (rich) h - 22f * scale else h - 18f * scale
        Accent.SEPIA -> if (rich) h - 28f * scale else h - 22f * scale
        Accent.OLIVE -> if (rich) h - 38f * scale else h - 30f * scale
        Accent.CHARCOAL -> if (rich) h - 38f * scale else h - 30f * scale
        Accent.CRIMSON -> if (footer || richHeader) h * .46f else if (tallMenu) h * .50f else h * .52f
        Accent.BLUE, Accent.PURPLE -> if (footer || richHeader) h * .56f else if (tallMenu) h * .60f else h * .54f
    }
    val x = if (layoutDirection == LayoutDirection.Rtl) w - rawAnchorX else rawAnchorX
    val softLine = line.copy(alpha = line.alpha * .65f)
    val rim = SurfaceMotifRim
    val edge = Stroke(.75.dp.toPx(), cap = StrokeCap.Round)

    // Full-width subtle ground layers for themes with horizon silhouettes.
    when (accent) {
        Accent.GREEN -> {
            val drift = w * .018f * sin(angle)
            scratch.reset()
            scratch.moveTo(-2f, h - 20f * scale)
            scratch.cubicTo(w * .28f + drift, h - 30f * scale, w * .64f - drift, h - 12f * scale, w + 2f, h - 22f * scale)
            scratch.lineTo(w + 2f, h + 2f)
            scratch.lineTo(-2f, h + 2f)
            scratch.close()
            drawPath(scratch, shade.copy(alpha = shade.alpha * .65f))
            drawPath(scratch, softLine, style = edge)
            if (rich) {
                val mistDrift = w * .025f * cos(angle)
                scratch.reset()
                scratch.moveTo(-w * .05f + mistDrift, h - 14f * scale)
                scratch.cubicTo(w * .28f + mistDrift, h - 20f * scale, w * .62f + mistDrift, h - 8f * scale, w * 1.05f + mistDrift, h - 16f * scale)
                scratch.lineTo(w * 1.05f + mistDrift, h - 10f * scale)
                scratch.cubicTo(w * .62f + mistDrift, h - 4f * scale, w * .28f + mistDrift, h - 13f * scale, -w * .05f + mistDrift, h - 8f * scale)
                scratch.close()
                drawPath(scratch, line.copy(alpha = line.alpha * .28f))
            }
            val frontDrift = w * .012f * sin(angle + 1.4f)
            scratch.reset()
            scratch.moveTo(-2f, h - 9f * scale)
            scratch.cubicTo(w * .30f - frontDrift, h - 16f * scale, w * .66f + frontDrift, h - 5f * scale, w + 2f, h - 11f * scale)
            scratch.lineTo(w + 2f, h + 2f)
            scratch.lineTo(-2f, h + 2f)
            scratch.close()
            drawPath(scratch, shade)
            drawPath(scratch, softLine, style = edge)
        }
        Accent.CRIMSON -> {
            val n = (w / h * 3.5f).toInt().coerceIn(5, 14)
            val cw = w / n
            val tile = cw * .11f
            val baseRoof = if (footer || richHeader) h - 16.dp.toPx() else h * .76f
            scratch.reset()
            for (i in 0 until n) {
                val rx = cw * i
                val ry = baseRoof + (i * 7 % 4) * (if (footer || richHeader) 2.dp.toPx() else h * .04f)
                scratch.moveTo(rx, h)
                scratch.lineTo(rx, ry)
                scratch.lineTo(rx + cw * .5f, ry - h * .09f)
                scratch.lineTo(rx + cw, ry)
                scratch.lineTo(rx + cw, h)
            }
            drawPath(scratch, shade)
            for (i in 0 until n) {
                val rx = cw * (i + .5f)
                val ry = baseRoof + 2f + (i * 7 % 4) * (if (footer || richHeader) 2.dp.toPx() else h * .04f)
                val glow = .45f + .25f * sin(2f * angle + i)
                drawRect(foil.copy(alpha = foil.alpha * glow), Offset(rx - tile, ry), Size(2f * tile, .06f * h))
            }
        }
        else -> Unit
    }

    withTransform({
        translate(x, anchorY)
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        when (accent) {
            Accent.GREEN -> {
                for (t in SurfacePineSpecs) {
                    val tx = t.first
                    val by = t.second
                    val s = t.third.first
                    rotate(2.8f * sin(angle * 2f + t.third.second), Offset(tx, by)) {
                        withTransform({
                            translate(tx, by)
                            scale(s, s, Offset.Zero)
                        }) {
                            drawLine(shade, Offset(0f, -10f), Offset(0f, 2f), 3f, StrokeCap.Round)
                            drawPath(pineCrown, line)
                            drawPath(pineShade, shade)
                            drawPath(pineRim, foil, style = rim)
                        }
                    }
                }
                for (i in 0..4) {
                    val p = Offset(-32f + i * 16f + 5f * cos(angle + i), -22f + (i * 19 % 38) + 4f * sin(angle + i * 1.4f))
                    val g = .55f + .45f * sin(2f * angle + i * 1.7f)
                    drawCircle(foil.copy(alpha = foil.alpha * g), 2.3f + .6f * breath, p)
                }
            }
            Accent.TEAL -> {
                val bob = 3f * sin(2f * angle)
                withTransform({
                    translate(6f * sin(angle), 8f + bob)
                    rotate(4f * cos(2f * angle), Offset.Zero)
                }) {
                    drawPath(hull, line)
                    drawPath(mainsail, foil)
                    drawPath(jib, softLine)
                    drawLine(line, Offset(-3f, -39f), Offset(-3f, 1f), 1.8f)
                }
                for (i in 0..1) {
                    val wing = 2.6f + 1.6f * sin(3f * angle + i)
                    val p = Offset(20f + i * 12f + 4f * sin(angle), -24f - i * 7f + bob * .6f)
                    drawLine(line, p, p - Offset(4.5f, wing), 1.6f, StrokeCap.Round)
                    drawLine(line, p, p + Offset(4.5f, -wing), 1.6f, StrokeCap.Round)
                }
            }
            Accent.BLUE -> {
                for (i in 0..5) {
                    val sx = ((i * 7 % 6) - 2.5f) * 18f + 2f * sin(angle + i)
                    val sy = ((i * 5 % 5) - 2f) * 14f + 2f * cos(angle + i)
                    val g = .65f + .35f * sin(2f * angle + i * 1.5f)
                    withTransform({
                        translate(sx, sy)
                        scale((if (i % 2 == 0) 4.2f else 2.6f) * g, (if (i % 2 == 0) 4.2f else 2.6f) * g, Offset.Zero)
                    }) { drawPath(spark, foil.copy(alpha = foil.alpha * g)) }
                }
                val orbit = Offset(38f * cos(angle), 26f * sin(angle))
                if (orbit.y < 0f) drawCircle(foil, 3.8f, orbit)
                withTransform({
                    translate(0f, 2.5f * sin(angle))
                    rotate(-23f + 4f * cos(angle), Offset.Zero)
                }) {
                    drawPath(backRing, softLine, style = rim)
                    drawCircle(line, 20f, Offset.Zero)
                    drawPath(planetShadow, shade)
                    drawPath(frontRing, foil)
                }
                if (orbit.y >= 0f) drawCircle(foil, 3.8f, orbit)
                if (rich) {
                    val glow = sin(angle)
                    if (glow > 0f) {
                        val t = .5f - .5f * cos(angle)
                        val head = Offset(36f - 68f * t, -34f + 16f * t)
                        drawLine(softLine.copy(alpha = softLine.alpha * glow), head, head + Offset(16f, -4f) * glow, 1.4f, StrokeCap.Round)
                        drawCircle(foil, (1.2f + breath * .6f) * glow, head)
                    }
                }
            }
            Accent.PURPLE -> {
                val count = if (rich) blooms.size else 3
                for (i in 0 until count) {
                    val b = blooms[i]
                    val phase = angle + i * 1.7f
                    withTransform({
                        translate(b.center.x + 3.5f * sin(phase), b.center.y + 4f * cos(phase))
                        rotate(20f * sin(phase) + i * 51f, Offset.Zero)
                        scale(b.scale * (.96f + .08f * sin(2f * angle + i)), b.scale * (.96f + .08f * sin(2f * angle + i)), Offset.Zero)
                    }) {
                        drawPath(florets, if (i < 2) line else softLine)
                        drawCircle(foil, 3.8f + breath, Offset.Zero)
                    }
                }
                for (i in 0..3) {
                    val t = (angle / (2f * PI.toFloat()) + i / 4f) % 1f
                    withTransform({
                        translate(((5 * i % 4) - 1.5f) * 20f + 7f * sin(2f * angle + i), -38f + 78f * t)
                        rotate(360f * t + i * 43f, Offset.Zero)
                    }) { drawPath(petal, foil.copy(alpha = foil.alpha * sin(t * PI.toFloat()))) }
                }
            }
            Accent.CRIMSON -> {
                for (i in 0..2) {
                    val lx = (i - 1) * 27f
                    val ly = if (i == 1) -12f else 6f - i * 3f
                    val r = if (i == 1) 11.5f else 8.5f
                    val p = Offset(lx, ly)
                    rotate(7f * sin(angle * 2f + i * 1.3f), Offset(lx, -anchorY / scale)) {
                        drawLine(softLine, Offset(lx, -anchorY / scale), p, 1.5f)
                        drawCircle(line, r, p)
                        drawLine(foil, p - Offset(0f, r * .55f), p + Offset(0f, r * .55f), 2.8f, StrokeCap.Round)
                        drawLine(line, p + Offset(0f, r + 2f), p + Offset(0f, r + 8f), 1.8f, StrokeCap.Round)
                    }
                }
            }
            Accent.SEPIA -> {
                withTransform({ translate(22f, 0f) }) {
                    drawPath(mesa, softLine)
                    drawPath(mesaFace, line.copy(alpha = line.alpha * (.55f + .2f * breath)))
                }
                withTransform({ translate(-16f, 0f) }) {
                    drawPath(cactus, line, style = cactusStroke)
                    withTransform({
                        translate(21f, 11f)
                        scale(-.52f, .52f, Offset.Zero)
                    }) { drawPath(cactus, line, style = cactusStroke) }
                }
                for (i in 0..1) {
                    val p = Offset(8f + 14f * i + 9f * sin(angle), -24f - i * 6f + 2.5f * cos(2f * angle + i))
                    val wing = 2.3f + 1.8f * sin(3f * angle + i)
                    drawLine(foil, p, p - Offset(4.5f, wing), 1.6f, StrokeCap.Round)
                    drawLine(foil, p, p + Offset(4.5f, -wing), 1.6f, StrokeCap.Round)
                }
            }
            Accent.OLIVE -> {
                val width = w / scale
                val bottom = (h - anchorY) / scale + 2f
                // Subtle distant rolling Tuscan hill behind the windmill knoll
                scratch.reset()
                scratch.moveTo(-width, 40f)
                scratch.cubicTo(-width * .48f, 30f, -64f, 18f, -24f, 24f)
                scratch.cubicTo(-2f, 26f, 10f, 14f, 28f, 13f)
                scratch.cubicTo(48f, 12f, width * .55f, 20f, width, 24f)
                scratch.lineTo(width, bottom)
                scratch.lineTo(-width, bottom)
                scratch.close()
                drawPath(scratch, line.copy(alpha = line.alpha * .32f))
                // Foreground terraced knoll crowning cleanly under the windmill
                scratch.reset()
                scratch.moveTo(-width, 46f)
                scratch.cubicTo(-width * .44f, 38f, -52f, 32f, -6f, 25f)
                scratch.cubicTo(22f, 22f, width * .5f, 34f, width, 30f)
                scratch.lineTo(width, bottom)
                scratch.lineTo(-width, bottom)
                scratch.close()
                drawPath(scratch, shade)
                scratch.reset()
                scratch.moveTo(-width, 46f)
                scratch.cubicTo(-width * .44f, 38f, -52f, 32f, -6f, 25f)
                scratch.cubicTo(22f, 22f, width * .5f, 34f, width, 30f)
                drawPath(scratch, softLine, style = rim)
                // Winding sunlit stone footpath from the windmill doorway to the bottom edge
                scratch.reset()
                scratch.moveTo(-9f, 27f)
                scratch.cubicTo(-10f, 35f, -22f, (27f + bottom) * .56f, -30f, bottom)
                scratch.lineTo(-12f, bottom)
                scratch.cubicTo(-10f, (27f + bottom) * .58f, -2f, 35f, -3f, 27f)
                scratch.close()
                drawPath(scratch, foil.copy(alpha = foil.alpha * .52f))
                for (i in 0..1) {
                    val tx = if (i == 0) -26f else 20f
                    val ty = if (i == 0) 29f else 27f
                    rotate(3.5f * sin(angle * 2f + i * 1.4f), Offset(tx, ty)) {
                        withTransform({ translate(tx, ty) }) {
                            drawLine(softLine, Offset(0f, -12f), Offset(0f, 2f), 2.5f, StrokeCap.Round)
                            drawPath(oliveCrown, line)
                            drawCircle(foil.copy(alpha = foil.alpha * .78f), 1.5f, Offset(-3f, -19f))
                            drawCircle(foil.copy(alpha = foil.alpha * .78f), 1.3f, Offset(4f, -21f))
                        }
                    }
                }
                drawPath(mill, line)
                drawPath(millRoof, shade)
                drawLine(foil.copy(alpha = foil.alpha * (.72f + .2f * breath)), Offset(-6f, 26f), Offset(-6f, 19f), 5f, StrokeCap.Round)
                drawCircle(foil.copy(alpha = foil.alpha * (.75f + .25f * breath)), 2.2f, Offset(-6f, 4f))
                withTransform({
                    translate(-6f, -12f)
                    rotate(angle * 180f / PI.toFloat() + 22f, Offset.Zero)
                }) {
                    drawPath(sails, foil)
                    drawPath(sailsLattice, line, style = rim)
                    drawCircle(foil, 3.2f, Offset.Zero)
                }
                for (i in 0..2) {
                    val t = (angle / (2f * PI.toFloat()) + i / 3f) % 1f
                    withTransform({
                        translate(-30f + t * 68f, -24f + i * 12f + 5f * sin(2f * angle + i))
                        rotate(360f * t + i * 57f, Offset.Zero)
                    }) { drawPath(oliveLeaf, foil.copy(alpha = foil.alpha * sin(t * PI.toFloat()))) }
                }
            }
            Accent.CHARCOAL -> {
                val bottom = (h - anchorY) / scale + 2f
                withTransform({
                    translate(-44f + 8f * sin(angle), -16f)
                    scale(.86f, .86f, Offset.Zero)
                }) { drawPath(alpineCloudWide, softLine) }
                val peaks = arrayOf(
                    Triple(-26f, -14f, 34f),
                    Triple(23f, -20f, 36f),
                    Triple(-2f, -36f, 46f),
                )
                for ((ax, ay, halfW) in peaks) {
                    val foot = ax + 4f
                    scratch.reset()
                    scratch.moveTo(ax, ay)
                    scratch.lineTo(foot, bottom)
                    scratch.lineTo(ax - halfW, bottom)
                    scratch.close()
                    drawPath(scratch, shade)
                    scratch.reset()
                    scratch.moveTo(ax, ay)
                    scratch.lineTo(ax + halfW, bottom)
                    scratch.lineTo(foot, bottom)
                    scratch.close()
                    drawPath(scratch, line)
                    // Crisp snow cap on the lit side
                    scratch.reset()
                    scratch.moveTo(ax, ay)
                    scratch.lineTo(ax + halfW * .30f, ay + 13f)
                    scratch.lineTo(ax + halfW * .14f, ay + 10f)
                    scratch.lineTo(ax + 1.2f, ay + 12f)
                    scratch.close()
                    drawPath(scratch, foil)
                }
                if (rich) {
                    val wave = 3f * sin(2f * angle)
                    scratch.reset()
                    scratch.moveTo(-2f, -36f)
                    scratch.cubicTo(6f, -41f + wave, 14f, -34f - wave * .7f, 22f, -40f)
                    drawPath(scratch, foil.copy(alpha = foil.alpha * (.65f + .25f * breath)), style = rim)
                }
                withTransform({
                    translate(-24f + 7f * cos(angle), 28f)
                    scale(.92f, .92f, Offset.Zero)
                }) { drawPath(alpineCloudWide, foil.copy(alpha = foil.alpha * .78f)) }
                withTransform({
                    translate(18f + 6f * cos(angle + 1.8f), 20f)
                    scale(.74f, .74f, Offset.Zero)
                }) { drawPath(alpineCloudSmall, foil.copy(alpha = foil.alpha * .72f)) }
            }
        }
    }

    // Draw foreground water and sand dunes after the boat/cactus so their bases sit firmly grounded.
    if (accent == Accent.TEAL) {
        for (i in 0..1) {
            val y = anchorY + (5f + 8f * i) * scale
            val bend = .075f * h * sin(angle * 2f + i * 1.4f)
            scratch.reset()
            scratch.moveTo(-1f, y)
            repeat(4) {
                scratch.relativeCubicTo((w + 2f) * .08f, -bend, (w + 2f) * .17f, bend, (w + 2f) * .25f, 0f)
            }
            scratch.lineTo(w + 1f, h + 1f)
            scratch.lineTo(-1f, h + 1f)
            scratch.close()
            drawPath(scratch, shade.copy(alpha = shade.alpha * (.78f + .2f * i)))
            drawPath(scratch, softLine, style = edge)
        }
    } else if (accent == Accent.SEPIA) {
        val crest = w * (.58f + .035f * sin(angle))
        val ridgeY = anchorY + 14f * scale
        scratch.reset()
        scratch.moveTo(-1f, ridgeY + 6f * scale)
        scratch.quadraticTo(w * .32f, ridgeY + 18f * scale, crest, ridgeY)
        scratch.quadraticTo(w * .84f, ridgeY - 10f * scale, w + 1f, ridgeY + 4f * scale)
        scratch.lineTo(w + 1f, h + 1f)
        scratch.lineTo(-1f, h + 1f)
        scratch.close()
        drawPath(scratch, shade)
        scratch.reset()
        scratch.moveTo(-1f, ridgeY + 6f * scale)
        scratch.quadraticTo(w * .32f, ridgeY + 18f * scale, crest, ridgeY)
        scratch.quadraticTo(w * .84f, ridgeY - 10f * scale, w + 1f, ridgeY + 4f * scale)
        drawPath(scratch, softLine, style = edge)
    }

    if (accent == Accent.CHARCOAL) {
        val unit = 1.dp.toPx()
        for (i in 0 until 8) {
            val t = (angle / (2f * PI.toFloat()) + i / 8f) % 1f
            val sx = (.08f + (((i * 5 + 1) % 8) + .5f) / 8f * .84f + .025f * sin(2f * angle + i)) * w
            val sy = t * h
            drawCircle(foil.copy(alpha = foil.alpha * sin(PI.toFloat() * t)), unit * (.75f + (i % 2) * .35f), Offset(sx, sy))
        }
    }
}

private val hull = Path().apply {
    moveTo(-26f, 0f)
    lineTo(26f, 0f)
    lineTo(18f, 7f)
    lineTo(-18f, 7f)
    close()
}
private val mainsail = Path().apply {
    moveTo(0f, -37f)
    quadraticTo(17f, -22f, 21f, -3f)
    lineTo(0f, -3f)
    close()
}
private val jib = Path().apply {
    moveTo(-6f, -30f)
    lineTo(-6f, -3f)
    lineTo(-23f, -3f)
    close()
}
private val spark = Path().apply {
    moveTo(0f, -1f)
    quadraticTo(.15f, -.15f, 1f, 0f)
    quadraticTo(.15f, .15f, 0f, 1f)
    quadraticTo(-.15f, .15f, -1f, 0f)
    quadraticTo(-.15f, -.15f, 0f, -1f)
}
private data class Bloom(val center: Offset, val scale: Float)

private val blooms = arrayOf(
    Bloom(Offset(-4f, -3f), 1f),
    Bloom(Offset(-36f, 17f), .65f),
    Bloom(Offset(28f, -21f), .69f),
    Bloom(Offset(-33f, -23f), .43f),
    Bloom(Offset(23f, 22f), .52f),
)

// Bake the five notched petals into one path and reuse it at every size.
private val florets = Path().apply {
    for (i in 0..4) {
        val a = i * 2f * PI.toFloat() / 5f
        val x = cos(a)
        val y = sin(a)
        moveTo(0f, 0f)
        cubicTo(10f * x - 8f * y, 10f * y + 8f * x, 26f * x - 10f * y, 26f * y + 10f * x, 20f * x, 20f * y)
        cubicTo(26f * x + 10f * y, 26f * y - 10f * x, 10f * x + 8f * y, 10f * y - 8f * x, 0f, 0f)
        close()
    }
}
private val petalVeins = Path().apply {
    for (i in 0..4) {
        val a = i * 2f * PI.toFloat() / 5f
        val x = cos(a)
        val y = sin(a)
        moveTo(-3f * y, 3f * x)
        quadraticTo(8f * x - 4f * y, 8f * y + 4f * x, 13f * x, 13f * y)
        quadraticTo(8f * x + 4f * y, 8f * y - 4f * x, 3f * y, -3f * x)
        close()
    }
}
private val stamens = Path().apply {
    for (i in 0..9) {
        val a = i * PI.toFloat() / 5f
        addOval(Rect(Offset(7f * cos(a), 7f * sin(a)), 1.1f))
    }
}
private val petal = Path().apply {
    moveTo(-4f, 0f)
    cubicTo(1f, -4f, 5f, -2f, 4f, 0f)
    cubicTo(5f, 2f, 1f, 4f, -4f, 0f)
}
private val backRing = Path().apply {
    moveTo(-38f, 0f)
    cubicTo(-38f, -12f, 38f, -12f, 38f, 0f)
}
private val frontRing = Path().apply {
    moveTo(-38f, 0f)
    cubicTo(-38f, 14f, 38f, 14f, 38f, 0f)
    cubicTo(34f, 8f, -34f, 8f, -38f, 0f)
}
private val frontRim = Path().apply {
    moveTo(-41f, 0f)
    cubicTo(-41f, 18f, 41f, 18f, 41f, 0f)
}
private val planetShadow = Path().apply {
    moveTo(0f, -21f)
    cubicTo(12f, -13f, 12f, 13f, 0f, 21f)
    cubicTo(28f, 21f, 28f, -21f, 0f, -21f)
}

private val mesa = Path().apply {
    moveTo(-32f, 35f)
    lineTo(-28f, 19f)
    lineTo(-15f, 5f)
    lineTo(-11f, 4f)
    lineTo(-8f, -12f)
    lineTo(8f, -12f)
    lineTo(10f, -2f)
    lineTo(15f, 0f)
    lineTo(18f, 6f)
    lineTo(29f, 13f)
    lineTo(34f, 35f)
    close()
}
private val mesaFace = Path().apply {
    moveTo(0f, -12f)
    lineTo(8f, -12f)
    lineTo(10f, -2f)
    lineTo(15f, 0f)
    lineTo(18f, 6f)
    lineTo(29f, 13f)
    lineTo(34f, 35f)
    lineTo(3f, 35f)
    close()
}
private val cactusStroke = Stroke(6f, cap = StrokeCap.Round)
private val cactus = Path().apply {
    moveTo(0f, 42f)
    lineTo(0f, -27f)
    moveTo(0f, 4f)
    quadraticTo(-13f, 4f, -13f, -5f)
    lineTo(-13f, -12f)
    moveTo(0f, -6f)
    quadraticTo(12f, -6f, 12f, -14f)
    lineTo(12f, -19f)
}

private val mill = Path().apply {
    moveTo(-19f, 28f)
    lineTo(-15f, -12f)
    lineTo(-6f, -22f)
    lineTo(3f, -12f)
    lineTo(7f, 28f)
    close()
}
private val sails = Path().apply {
    for (i in 0..3) {
        val x = cos(i * PI.toFloat() * .5f)
        val y = sin(i * PI.toFloat() * .5f)
        moveTo(0f, 0f)
        lineTo(x * 27f, y * 27f)
        lineTo(x * 27f - y * 7f, y * 27f + x * 7f)
        lineTo(x * 8f - y * 3f, y * 8f + x * 3f)
        close()
    }
}
private val sailsLattice = Path().apply {
    for (i in 0..3) {
        val x = cos(i * PI.toFloat() * .5f)
        val y = sin(i * PI.toFloat() * .5f)
        moveTo(0f, 0f)
        lineTo(x * 27f, y * 27f)
        for (d in floatArrayOf(12f, 19f, 26f)) {
            moveTo(x * d, y * d)
            lineTo(x * d - y * (2.5f + d * .16f), y * d + x * (2.5f + d * .16f))
        }
    }
}
private val millShadow = Path().apply {
    moveTo(-19f, 28f)
    lineTo(-15f, -12f)
    lineTo(-6f, -22f)
    lineTo(-6f, 28f)
    close()
}
private val millRoof = Path().apply {
    moveTo(-16.5f, -12f)
    lineTo(-6f, -23f)
    lineTo(4.5f, -12f)
    close()
}
private val cypressCrown = Path().apply {
    moveTo(0f, -31f)
    cubicTo(5.5f, -23f, 6.2f, -10f, 3.8f, -3f)
    lineTo(-3.8f, -3f)
    cubicTo(-6.2f, -10f, -5.5f, -23f, 0f, -31f)
    close()
}
private val cypressShade = Path().apply {
    moveTo(0f, -31f)
    lineTo(0f, -3f)
    lineTo(-3.8f, -3f)
    cubicTo(-6.2f, -10f, -5.5f, -23f, 0f, -31f)
    close()
}
private val oliveLeaf = Path().apply {
    moveTo(-3.2f, 0f)
    cubicTo(-1f, -2.4f, 2f, -2.2f, 3.2f, 0f)
    cubicTo(2f, 2.2f, -1f, 2.4f, -3.2f, 0f)
    close()
}
private val oliveCrown = Path().apply {
    moveTo(-11f, -11f)
    cubicTo(-14.5f, -15f, -11.5f, -22.5f, -5.5f, -22.5f)
    cubicTo(-3.5f, -29.5f, 6.5f, -30.5f, 9.5f, -23f)
    cubicTo(14.5f, -21f, 15.5f, -13.5f, 11f, -10.5f)
    cubicTo(6f, -8.5f, -6f, -8.5f, -11f, -11f)
    close()
}
private val oliveShade = Path().apply {
    moveTo(-11f, -11f)
    cubicTo(-5f, -14.5f, 5f, -14.5f, 11f, -10.5f)
    cubicTo(6f, -8.5f, -6f, -8.5f, -11f, -11f)
    close()
}
private val pineCrown = Path().apply {
    moveTo(0f, -54f)
    lineTo(9f, -40f)
    lineTo(4.5f, -40f)
    lineTo(14f, -28f)
    lineTo(8f, -28f)
    lineTo(19f, -16f)
    lineTo(11f, -16f)
    lineTo(23f, -8f)
    lineTo(-23f, -8f)
    lineTo(-11f, -16f)
    lineTo(-19f, -16f)
    lineTo(-8f, -28f)
    lineTo(-14f, -28f)
    lineTo(-4.5f, -40f)
    lineTo(-9f, -40f)
    close()
}
private val pineShade = Path().apply {
    moveTo(0f, -54f)
    lineTo(0f, -8f)
    lineTo(-23f, -8f)
    lineTo(-11f, -16f)
    lineTo(-19f, -16f)
    lineTo(-8f, -28f)
    lineTo(-14f, -28f)
    lineTo(-4.5f, -40f)
    lineTo(-9f, -40f)
    close()
}
private val pineRim = Path().apply {
    moveTo(0f, -54f)
    lineTo(9f, -40f)
    moveTo(4.5f, -40f)
    lineTo(14f, -28f)
    moveTo(8f, -28f)
    lineTo(19f, -16f)
    moveTo(11f, -16f)
    lineTo(23f, -8f)
}
private val alpineCloudWide = Path().apply {
    moveTo(-26f, 0f)
    cubicTo(-26f, -5.5f, -20.5f, -8f, -15.5f, -6.5f)
    cubicTo(-12.5f, -13f, -1f, -14.5f, 3.5f, -9f)
    cubicTo(9f, -12.5f, 17f, -10.5f, 18.5f, -5f)
    cubicTo(23f, -5.2f, 26f, -2.8f, 26f, 0f)
    close()
}
private val alpineCloudSmall = Path().apply {
    moveTo(-17f, 0f)
    cubicTo(-17f, -4.5f, -12f, -7.2f, -7f, -5.5f)
    cubicTo(-4f, -10.5f, 5.5f, -10.5f, 8.5f, -5f)
    cubicTo(13f, -5.5f, 17f, -3f, 17f, 0f)
    close()
}
