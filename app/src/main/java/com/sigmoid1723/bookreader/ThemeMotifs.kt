package com.sigmoid1723.bookreader

import android.animation.ValueAnimator
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal data class AccentPaletteMood(
    val tagline: String,
    val deepShadow: Color,
    val matteSurface: Color,
    val shimmerFoil: Color,
)

internal fun Accent.mood(): AccentPaletteMood = when (this) {
    Accent.GREEN -> AccentPaletteMood(
        tagline = "Forest canopy",
        deepShadow = Color(0xFF0C2B22),
        matteSurface = Color(0xFF123F33),
        shimmerFoil = Color(0xFFF3D58D),
    )
    Accent.TEAL -> AccentPaletteMood(
        tagline = "Coastal tide",
        deepShadow = Color(0xFF0A2732),
        matteSurface = Color(0xFF103C4B),
        shimmerFoil = Color(0xFFA8F0EA),
    )
    Accent.BLUE -> AccentPaletteMood(
        tagline = "Midnight sky",
        deepShadow = Color(0xFF152242),
        matteSurface = Color(0xFF213664),
        shimmerFoil = Color(0xFFD6E3FF),
    )
    Accent.PURPLE -> AccentPaletteMood(
        tagline = "Velvet dusk",
        deepShadow = Color(0xFF2B1936),
        matteSurface = Color(0xFF452D52),
        shimmerFoil = Color(0xFFF3C8FF),
    )
    Accent.CRIMSON -> AccentPaletteMood(
        tagline = "Lantern glow",
        deepShadow = Color(0xFF42121D),
        matteSurface = Color(0xFF641E2E),
        shimmerFoil = Color(0xFFFFD1A8),
    )
    Accent.SEPIA -> AccentPaletteMood(
        tagline = "Gilded folio",
        deepShadow = Color(0xFF332114),
        matteSurface = Color(0xFF513623),
        shimmerFoil = Color(0xFFF7D9A8),
    )
    Accent.OLIVE -> AccentPaletteMood(
        tagline = "Sunlit grove",
        deepShadow = Color(0xFF24290D),
        matteSurface = Color(0xFF3B4116),
        shimmerFoil = Color(0xFFE7EEB3),
    )
    Accent.CHARCOAL -> AccentPaletteMood(
        tagline = "Alpine mist",
        deepShadow = Color(0xFF151A21),
        matteSurface = Color(0xFF252C36),
        shimmerFoil = Color(0xFFDDE6F2),
    )
}

@Composable
internal fun rememberMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
        }
    }
}

@Composable
internal fun rememberAmbientPhase(durationMs: Int = 11_000): State<Float> {
    val enabled = rememberMotionEnabled()
    if (!enabled) return rememberUpdatedState(0.35f)
    val transition = rememberInfiniteTransition(label = "ambientPhase")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
}

@Composable
internal fun rememberBreathPhase(durationMs: Int = 4_600): State<Float> {
    val enabled = rememberMotionEnabled()
    if (!enabled) return rememberUpdatedState(0.5f)
    val transition = rememberInfiniteTransition(label = "breathPhase")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breath",
    )
}

/**
 * Stark, flat-matte animated scenic world for the Empty Shelf card and Appearance showcase.
 * Zero gradients: built purely from solid matte color layers and crisp animated vector line-art.
 */
@Composable
internal fun AnimatedThemeScene(
    accent: Accent,
    secondary: Accent,
    modifier: Modifier = Modifier,
    framed: Boolean = true,
) {
    val dark = LocalDarkAppearance.current
    val phase by rememberAmbientPhase(14_000)
    val breath by rememberBreathPhase(5_000)
    val mood = accent.mood()
    val foil = lerp(mood.shimmerFoil, secondary.lightBrand, 0.45f)

    Canvas(modifier.clipToBounds()) {
        val angle = phase * (2f * PI.toFloat())
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || (!framed && w < h * .75f)) return@Canvas

        // Solid architectural matte background
        drawRect(color = mood.matteSurface)

        drawScenery(accent, angle, breath, accent.lightBrand, mood.deepShadow, foil, dark, ScenePlacement.Card)

        if (!framed) return@Canvas

        // Crisp editorial inset hairline border
        val inset = w * 0.022f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.12f),
            topLeft = Offset(inset, inset),
            size = Size(w - inset * 2f, h - inset * 2f),
            cornerRadius = CornerRadius(6f, 6f),
            style = Stroke(width = 1f),
        )
    }
}

internal enum class ScenePlacement { Card, Playback, Compact, Header, Footer }

// Keep animation reads in the draw phase. The reader uses one slow loop and blends
// the inks into the surface up front so labels and touch targets stay fully opaque.
@Composable
internal fun Modifier.readerScenery(
    surface: Color,
    strength: Float,
    ink: Color = LocalAccent.current.lightBrand,
    placement: ScenePlacement = ScenePlacement.Compact,
    visible: Boolean = true,
): Modifier {
    if (!visible) return this
    val accent = LocalAccent.current
    val mood = accent.mood()
    val dark = LocalDarkAppearance.current
    val phase by rememberAmbientPhase(32_000)
    val line = lerp(surface, ink, strength)
    val toolbar = placement == ScenePlacement.Header || placement == ScenePlacement.Footer
    val shade = lerp(surface, mood.deepShadow, strength * if (toolbar && dark) 1.35f else .65f)
    val highlight = lerp(mood.shimmerFoil, LocalSecondaryAccent.current.lightBrand, .25f)
    val foil = lerp(surface, if (toolbar && !dark) ink else highlight, strength)
    val scrim = if (placement == ScenePlacement.Playback) remember {
        Brush.verticalGradient(listOf(Color.Black.copy(alpha = .05f), Color.Black.copy(alpha = .15f)))
    } else null
    return drawBehind {
        val angle = phase * (2f * PI.toFloat())
        clipRect {
            drawScenery(accent, angle, .5f - .5f * cos(2f * angle), line, shade, foil, dark, placement)
            // Shade the landscape only. Foreground controls retain their full contrast.
            if (scrim != null) drawRect(scrim)
        }
    }
}

// Draw a real cutout so a crescent works on any surface without painting over the scenery.
private val crescent = Path().apply {
    moveTo(.34f, -.94f)
    cubicTo(-.36f, -1.18f, -1f, -.62f, -1f, 0f)
    cubicTo(-1f, 1.14f, .61f, 1.44f, .97f, .22f)
    cubicTo(.12f, .5f, -.34f, -.45f, .34f, -.94f)
    close()
}

internal fun DrawScope.drawSkyMark(center: Offset, radius: Float, dark: Boolean, color: Color) {
    withTransform({
        translate(center.x, center.y)
        scale(radius, radius, pivot = Offset.Zero)
    }) {
        if (dark) {
            drawPath(crescent, color)
            drawLine(color, Offset(.66f, -.8f), Offset(.66f, -.33f), .14f, StrokeCap.Round)
            drawLine(color, Offset(.43f, -.565f), Offset(.89f, -.565f), .14f, StrokeCap.Round)
        } else {
            drawCircle(color, .69f, Offset.Zero)
            for (i in 0..7) {
                val angle = i * PI.toFloat() / 4f
                val direction = Offset(cos(angle), sin(angle))
                drawLine(color, direction * .92f, direction * 1.12f, .13f, StrokeCap.Round)
            }
        }
    }
}

// The icon and its full range of drift stay within the measured slot.
@Composable
internal fun ReaderSky(
    modifier: Modifier,
    visible: Boolean = true,
    surface: Color = LocalAccent.current.darkBrand,
) {
    val dark = LocalDarkAppearance.current
    val accent = LocalAccent.current
    val foil = lerp(accent.mood().shimmerFoil, LocalSecondaryAccent.current.lightBrand, .45f)
    val tint = if (surface == accent.darkBrand) lerp(surface, foil, .45f)
        else lerp(surface, if (dark) foil else accent.darkBrand, .36f)
    val phase by if (visible) rememberAmbientPhase(32_000) else rememberUpdatedState(0f)
    Canvas(modifier) {
        if (size.minDimension <= 0f) return@Canvas
        val radius = size.minDimension * .36f
        val angle = phase * (2f * PI.toFloat())
        val drift = Offset(.14f * cos(angle), .08f * sin(angle)) * radius
        drawSkyMark(center + drift, radius, dark, tint)
    }
}

private fun DrawScope.drawScenery(
    accent: Accent, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
    dark: Boolean, placement: ScenePlacement,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val anchor = when (placement) {
        ScenePlacement.Playback -> Offset(w * .5f, minOf(h * .33f, 28.dp.toPx()))
        ScenePlacement.Compact -> Offset(w - 12.dp.toPx(), 8.dp.toPx())
        ScenePlacement.Header -> Offset(w * .53f, 12.dp.toPx())
        ScenePlacement.Footer -> Offset(w * .43f, h * .63f)
        ScenePlacement.Card -> Offset(w * .75f, h * .28f)
    }
    val radius = when (placement) {
        ScenePlacement.Playback -> minOf(h * .16f, 14.dp.toPx())
        ScenePlacement.Compact -> 4.5.dp.toPx()
        ScenePlacement.Header -> 8.dp.toPx()
        ScenePlacement.Footer -> 8.dp.toPx()
        ScenePlacement.Card -> minOf(h * .13f, w * .13f)
    }
    val drift = when (placement) {
        ScenePlacement.Header, ScenePlacement.Footer -> 5.dp.toPx()
        else -> radius * .16f
    }
    val center = anchor + Offset(drift * cos(angle), radius * .08f * sin(angle))
    for (i in 1..2) {
        drawCircle(
            color = foil.copy(alpha = (.13f - .035f * i) * (.8f + .4f * breath)),
            radius = radius * (1.3f + 1.3f * i),
            center = center,
            style = Stroke(.6.dp.toPx()),
        )
    }

    when (accent) {
        Accent.GREEN -> drawPineScene(w, h, angle, breath, ink, shadow, foil)
        Accent.TEAL -> drawCoastalScene(w, h, angle, breath, ink, shadow, foil, center.x)
        Accent.BLUE -> drawCelestialScene(w, h, angle, breath, ink, shadow, foil)
        Accent.PURPLE -> drawBlossomScene(w, h, angle, breath, ink, shadow, foil)
        Accent.CRIMSON -> drawLanternScene(w, h, breath, ink, shadow, foil, center)
        Accent.SEPIA -> drawFolioScene(w, h, angle, breath, ink, shadow, foil)
        Accent.OLIVE -> drawGroveScene(w, h, angle, breath, ink, shadow, foil)
        Accent.CHARCOAL -> drawAlpineScene(w, h, angle, breath, ink, shadow, foil)
    }
    if (placement == ScenePlacement.Card) drawSkyMark(center, radius, dark, foil.copy(alpha = .92f))
}

/**
 * Pure flat-matte animated backdrop for the Continue Reading hero card.
 * Zero gradients: deep solid surface + crisp animated theme line-art & subtle architectural precision marks.
 */
@Composable
internal fun AnimatedHeroBackdrop(
    accent: Accent,
    secondary: Accent,
    modifier: Modifier = Modifier,
) {
    val dark = LocalDarkAppearance.current
    val phase by rememberAmbientPhase(13_000)
    val breath by rememberBreathPhase(4_800)
    val mood = accent.mood()
    val foil = lerp(mood.shimmerFoil, secondary.lightBrand, 0.50f)

    Canvas(modifier.clipToBounds()) {
        val angle = phase * (2f * PI.toFloat())
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Solid matte dark surface
        drawRect(color = accent.darkBrand)

        // Clean architectural diagonal corner panel (flat matte contrast block, no gradient)
        val panel = Path().apply {
            moveTo(w * 0.58f, 0f)
            lineTo(w, 0f)
            lineTo(w, h)
            lineTo(w * 0.44f, h)
            close()
        }
        drawPath(panel, color = mood.deepShadow.copy(alpha = 0.55f))

        // Crisp hairline divider along the diagonal plane
        drawLine(
            color = accent.lightBrand.copy(alpha = 0.14f + 0.06f * breath),
            start = Offset(w * 0.58f, 0f),
            end = Offset(w * 0.44f, h),
            strokeWidth = 1f,
        )

        // Theme-specific minimal animated vector line-art on the right side
        val motifTint = accent.lightBrand.copy(alpha = 0.17f)
        when (accent) {
            Accent.GREEN -> drawSubtleRidges(w, h, angle, motifTint, count = 4)
            Accent.TEAL -> drawSubtleWaves(w, h, angle, motifTint)
            Accent.BLUE -> drawSubtleConstellation(w, h, angle, breath, motifTint, foil.copy(alpha = 0.34f))
            Accent.PURPLE -> drawSubtlePetals(w, h, angle, motifTint, foil.copy(alpha = 0.24f))
            Accent.CRIMSON -> drawSubtleSunArcs(w, h, breath, motifTint, foil.copy(alpha = 0.22f))
            Accent.SEPIA -> drawSubtleCompassRings(w, h, angle, motifTint, foil.copy(alpha = 0.22f))
            Accent.OLIVE -> drawSubtleRidges(w, h, angle, motifTint, count = 3)
            Accent.CHARCOAL -> drawSubtleAlpineLines(w, h, breath, motifTint, foil.copy(alpha = 0.24f))
        }

        // Echo the launcher sky just above the cover, clear of the title and progress.
        val sky = Offset(w - 57.dp.toPx() + 5.dp.toPx() * cos(angle), h / 2f - 52.dp.toPx())
        if (sky.y > 9.dp.toPx()) {
            drawCircle(foil.copy(alpha = .16f), 11.dp.toPx(), sky, style = Stroke(.7.dp.toPx()))
            drawSkyMark(sky, 6.dp.toPx(), dark, foil.copy(alpha = .92f))
            val star = sky + Offset(20.dp.toPx(), -2.dp.toPx())
            val reach = (1.8f + 1.4f * breath).dp.toPx()
            val glint = foil.copy(alpha = .45f + .45f * breath)
            val dx = Offset(reach, 0f)
            val dy = Offset(0f, reach)
            drawLine(glint, star - dx, star + dx, 1.dp.toPx(), StrokeCap.Round)
            drawLine(glint, star - dy, star + dy, 1.dp.toPx(), StrokeCap.Round)
        }
    }
}

/**
 * Clean flat-vector animated silk bookmark ribbon over an open-page silhouette.
 * Zero gradients.
 */
@Composable
internal fun AnimatedBookmarkIllustration(
    accent: Accent,
    secondary: Accent,
    modifier: Modifier = Modifier,
) {
    val breath by rememberBreathPhase(3_400)
    val mood = accent.mood()
    val ribbonFill = accent.darkBrand
    val ribbonStroke = lerp(accent.lightBrand, secondary.lightBrand, 0.45f)

    Canvas(modifier.clipToBounds()) {
        val sway = (breath - 0.5f) * 5.5f
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Clean concentric precision ring behind the book
        drawCircle(
            color = ribbonStroke.copy(alpha = 0.16f + 0.08f * breath),
            radius = minOf(w, h) * 0.42f,
            center = Offset(w * 0.5f, h * 0.50f),
            style = Stroke(1f),
        )

        val leftPage = Path().apply {
            moveTo(w * 0.18f, h * 0.30f)
            quadraticTo(w * 0.34f, h * 0.24f, w * 0.50f, h * 0.32f)
            lineTo(w * 0.50f, h * 0.78f)
            quadraticTo(w * 0.34f, h * 0.70f, w * 0.18f, h * 0.75f)
            close()
        }
        val rightPage = Path().apply {
            moveTo(w * 0.82f, h * 0.30f)
            quadraticTo(w * 0.66f, h * 0.24f, w * 0.50f, h * 0.32f)
            lineTo(w * 0.50f, h * 0.78f)
            quadraticTo(w * 0.66f, h * 0.70f, w * 0.82f, h * 0.75f)
            close()
        }
        drawPath(leftPage, accent.lightBrand.copy(alpha = 0.16f))
        drawPath(rightPage, accent.lightBrand.copy(alpha = 0.10f))
        drawPath(leftPage, accent.lightBrand.copy(alpha = 0.55f), style = Stroke(1.8f, join = StrokeJoin.Round))
        drawPath(rightPage, accent.lightBrand.copy(alpha = 0.55f), style = Stroke(1.8f, join = StrokeJoin.Round))

        for (i in 0..3) {
            val y = h * (0.42f + i * 0.075f)
            drawLine(
                color = accent.lightBrand.copy(alpha = 0.32f),
                start = Offset(w * 0.24f, y),
                end = Offset(w * (if (i == 3) 0.39f else 0.44f), y),
                strokeWidth = 1.8f,
                cap = StrokeCap.Round,
            )
        }

        val rx = w * 0.64f
        val topY = h * 0.20f
        val botY = h * 0.84f
        val ribbon = Path().apply {
            moveTo(rx - w * 0.055f, topY)
            lineTo(rx + w * 0.055f, topY)
            quadraticTo(rx + w * 0.055f + sway, h * 0.52f, rx + w * 0.055f + sway * 1.4f, botY)
            lineTo(rx + sway * 1.4f, botY - h * 0.10f)
            lineTo(rx - w * 0.055f + sway * 1.4f, botY)
            quadraticTo(rx - w * 0.055f + sway, h * 0.52f, rx - w * 0.055f, topY)
            close()
        }
        drawPath(path = ribbon, color = ribbonFill)
        drawPath(ribbon, mood.shimmerFoil.copy(alpha = 0.75f), style = Stroke(1.4f, join = StrokeJoin.Round))
    }
}

/**
 * Live 3-bar audio equalizer wave for Read Aloud playback indicators.
 */
@Composable
internal fun AnimatedAudioWave(
    playing: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val motion = rememberMotionEnabled()
    val phase by if (playing && motion) {
        val t = rememberInfiniteTransition(label = "audioWave")
        t.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI.toFloat()),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "waveAngle",
        )
    } else rememberUpdatedState(0f)

    val phases = remember { floatArrayOf(0f, 1.9f, 3.6f) }
    val staticHeights = remember { floatArrayOf(0.45f, 0.80f, 0.55f) }
    Canvas(modifier) {
        val barCount = 3
        val barWidth = (size.width / 5.4f).coerceAtLeast(2f)
        val gap = (size.width - barWidth * barCount) / (barCount - 1).coerceAtLeast(1)
        val centerY = size.height / 2f
        for (i in 0 until barCount) {
            val factor = if (playing && motion) {
                0.32f + 0.62f * ((sin(phase + phases[i]) + 1f) * 0.5f)
            } else {
                staticHeights[i]
            }
            val barH = size.height * factor
            val x = i * (barWidth + gap) + barWidth / 2f
            drawLine(
                color = color,
                start = Offset(x, centerY - barH / 2f),
                end = Offset(x, centerY + barH / 2f),
                strokeWidth = barWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

// --- Flat-Matte Scenic World Renderers (Zero Gradients) ---

private fun DrawScope.drawPineScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
) {
    for (ridge in 0..4) {
        val base = h * (0.58f + ridge * 0.09f)
        val drift = sin(angle + ridge * 0.8f) * w * 0.014f
        val path = Path().apply {
            moveTo(-w * 0.05f, h)
            lineTo(-w * 0.05f, base)
            cubicTo(w * 0.22f + drift, base - h * 0.22f, w * 0.45f, base + h * 0.06f, w * 0.68f - drift, base - h * 0.08f)
            cubicTo(w * 0.84f, base - h * 0.16f, w * 0.94f, base - h * 0.12f, w * 1.05f, base - h * 0.04f)
            lineTo(w * 1.05f, h)
            close()
        }
        drawPath(path, lerp(shadow, ink, (4 - ridge) * 0.07f).copy(alpha = 0.62f + ridge * 0.07f))
        drawPath(path, ink.copy(alpha = 0.24f), style = Stroke(1.2f))
    }

    val sway = sin(angle) * w * 0.007f
    for ((xFrac, topFrac, tiers) in listOf(Triple(0.11f, 0.34f, 4), Triple(0.21f, 0.18f, 5), Triple(0.32f, 0.30f, 4))) {
        val cx = w * xFrac
        val base = h * 0.86f
        val crown = h * topFrac
        drawLine(ink.copy(alpha = 0.72f), Offset(cx + sway, crown), Offset(cx, base), strokeWidth = 2f)
        for (i in 1..tiers) {
            val t = i / (tiers + 1f)
            val y = crown + (base - crown) * t
            val reach = w * 0.014f * i
            val sx = cx + sway * (1f - t)
            val tree = Path().apply {
                moveTo(sx, y - h * 0.09f)
                lineTo(sx + reach, y + h * 0.04f)
                lineTo(sx - reach, y + h * 0.04f)
                close()
            }
            drawPath(tree, ink.copy(alpha = 0.68f))
        }
    }

    for (i in 0..4) {
        val fx = w * (0.20f + i * 0.14f) + cos(angle + i * 1.3f) * w * 0.02f
        val fy = h * (0.25f + (i % 3) * 0.15f) + sin(angle + i) * h * 0.04f
        val alpha = 0.30f + 0.45f * ((sin(angle * 2f + i * 1.7f) + 1f) * 0.5f)
        drawCircle(foil.copy(alpha = alpha), radius = 2.0f + breath, center = Offset(fx, fy))
    }
}

private fun DrawScope.drawCoastalScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color, reflectionX: Float,
) {
    for (i in 0..3) {
        val ry = h * (0.52f + i * 0.07f)
        val half = w * (0.09f - i * 0.015f) * (0.9f + 0.15f * breath)
        drawLine(foil.copy(alpha = 0.34f - i * 0.06f), Offset(reflectionX - half, ry), Offset(reflectionX + half, ry), 2f, StrokeCap.Round)
    }
    for (layer in 0..3) {
        val baseY = h * (0.56f + layer * 0.10f)
        val wave = Path().apply {
            moveTo(0f, h)
            lineTo(0f, baseY)
            val segs = 4
            val segW = w / segs
            for (s in 0 until segs) {
                val x0 = s * segW
                val x1 = (s + 1) * segW
                val amp = h * (0.055f - layer * 0.006f)
                val shift = sin(angle + layer * 1.1f + s * 1.6f) * amp
                cubicTo(x0 + segW * 0.33f, baseY - shift, x0 + segW * 0.66f, baseY + shift, x1, baseY)
            }
            lineTo(w, h)
            close()
        }
        drawPath(wave, lerp(shadow, ink, 0.08f + layer * 0.06f).copy(alpha = 0.68f))
        drawPath(wave, ink.copy(alpha = 0.32f), style = Stroke(1.4f))
    }
}

private fun DrawScope.drawCelestialScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
) {
    val pts = listOf(
        Offset(w * 0.14f, h * 0.32f),
        Offset(w * 0.25f, h * 0.22f),
        Offset(w * 0.38f, h * 0.36f),
        Offset(w * 0.50f, h * 0.24f),
        Offset(w * 0.60f, h * 0.42f),
    )
    for (i in 0 until pts.lastIndex) drawLine(ink.copy(alpha = 0.24f), pts[i], pts[i + 1], 1.1f)
    pts.forEachIndexed { idx, p ->
        val twinkle = 0.45f + 0.55f * ((sin(angle * 2f + idx * 1.5f) + 1f) * 0.5f)
        drawCircle(foil.copy(alpha = twinkle), radius = 2.4f + breath, center = p)
    }

    val hill = Path().apply {
        moveTo(0f, h)
        lineTo(0f, h * 0.76f)
        quadraticTo(w * 0.35f, h * 0.60f, w * 0.68f, h * 0.74f)
        quadraticTo(w * 0.86f, h * 0.80f, w, h * 0.68f)
        lineTo(w, h)
        close()
    }
    drawPath(hill, shadow.copy(alpha = 0.82f))
    drawPath(hill, ink.copy(alpha = 0.30f), style = Stroke(1.3f))
}

private fun DrawScope.drawBlossomScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
) {
    val branch = Path().apply {
        moveTo(-w * 0.02f, h * 0.18f)
        cubicTo(w * 0.18f, h * 0.36f, w * 0.34f, h * 0.26f, w * 0.52f, h * 0.44f)
    }
    drawPath(branch, ink.copy(alpha = 0.52f), style = Stroke(2f, cap = StrokeCap.Round))
    for (i in 0..5) {
        val px = w * (0.14f + i * 0.13f) + sin(angle + i * 1.1f) * w * 0.025f
        val py = h * (0.26f + (i % 3) * 0.18f) + cos(angle + i * 0.9f) * h * 0.05f
        drawOval(
            color = lerp(ink, foil, 0.5f).copy(alpha = 0.48f + 0.22f * breath),
            topLeft = Offset(px, py),
            size = Size(8f, 4.5f),
        )
    }
    drawSubtleRidges(w, h, angle, ink.copy(alpha = 0.32f), count = 3)
}

private fun DrawScope.drawLanternScene(
    w: Float, h: Float, breath: Float, ink: Color, shadow: Color, foil: Color, center: Offset,
) {
    for (r in 1..3) {
        drawCircle(
            foil.copy(alpha = (0.22f - r * 0.05f) * (0.85f + 0.25f * breath)),
            radius = h * (0.16f + r * 0.09f),
            center = center,
            style = Stroke(1.3f),
        )
    }
    for (i in 0..2) {
        val y = h * (0.64f + i * 0.11f)
        val arch = Path().apply {
            moveTo(0f, h)
            lineTo(0f, y)
            quadraticTo(w * (0.28f + i * 0.12f), y - h * 0.22f, w * (0.58f + i * 0.08f), y + h * 0.04f)
            quadraticTo(w * 0.82f, y + h * 0.12f, w, y - h * 0.06f)
            lineTo(w, h)
            close()
        }
        drawPath(arch, lerp(shadow, ink, i * 0.07f).copy(alpha = 0.75f))
        drawPath(arch, foil.copy(alpha = 0.26f), style = Stroke(1.3f))
    }
}

private fun DrawScope.drawFolioScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
) {
    val cx = w * 0.3f
    val cy = h * 0.46f
    for (r in listOf(0.18f, 0.29f, 0.40f)) {
        drawCircle(foil.copy(alpha = 0.24f), h * r, Offset(cx, cy), style = Stroke(1.2f))
    }
    val needleLen = h * 0.24f
    val rot = sin(angle) * .35f
    drawLine(
        foil.copy(alpha = 0.75f),
        Offset(cx - cos(rot) * needleLen, cy - sin(rot) * needleLen),
        Offset(cx + cos(rot) * needleLen, cy + sin(rot) * needleLen),
        1.8f,
        StrokeCap.Round,
    )
    drawCircle(foil.copy(alpha = 0.9f), 3.5f + breath, Offset(cx, cy))
    drawSubtleRidges(w, h, angle, foil.copy(alpha = 0.28f), count = 4)
}

private fun DrawScope.drawGroveScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
) {
    for (i in 0..3) {
        val y = h * (0.58f + i * 0.10f)
        val p = Path().apply {
            moveTo(0f, h)
            lineTo(0f, y)
            cubicTo(w * 0.3f, y - h * 0.14f, w * 0.65f, y + h * 0.08f, w, y - h * 0.06f)
            lineTo(w, h)
            close()
        }
        drawPath(p, lerp(shadow, ink, 0.07f + i * 0.04f).copy(alpha = 0.72f))
        drawPath(p, foil.copy(alpha = 0.24f), style = Stroke(1.2f))
    }
    for (i in 0..4) {
        val lx = w * (0.14f + i * 0.14f) + sin(angle + i) * w * 0.02f
        val ly = h * (0.28f + (i % 2) * 0.16f) + cos(angle + i) * h * 0.04f
        drawOval(foil.copy(alpha = 0.42f + 0.22f * breath), Offset(lx, ly), Size(9f, 4.5f))
    }
}

private fun DrawScope.drawAlpineScene(
    w: Float, h: Float, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
) {
    // Crisp flat architectural horizon lines (no gradient)
    val ridgeLine = Path().apply {
        moveTo(0f, h * 0.34f)
        cubicTo(
            w * 0.32f, h * (0.16f + 0.05f * sin(angle)),
            w * 0.65f, h * (0.40f - 0.05f * cos(angle)),
            w, h * 0.24f,
        )
    }
    drawPath(ridgeLine, color = foil.copy(alpha = 0.28f + 0.12f * breath), style = Stroke(width = 1.6f, cap = StrokeCap.Round))

    val peaks = listOf(
        Triple(0.18f, 0.42f, 0.30f),
        Triple(0.46f, 0.28f, 0.38f),
        Triple(0.76f, 0.38f, 0.34f),
    )
    for ((cx, topY, halfW) in peaks) {
        val mountain = Path().apply {
            moveTo(w * (cx - halfW), h)
            lineTo(w * cx, h * topY)
            lineTo(w * (cx + halfW), h)
            close()
        }
        drawPath(mountain, shadow.copy(alpha = 0.84f))
        drawPath(mountain, ink.copy(alpha = 0.38f), style = Stroke(1.4f))
    }
}

// --- Subtle Hero Card Vector Line-Art Helpers ---

private fun DrawScope.drawSubtleRidges(w: Float, h: Float, angle: Float, color: Color, count: Int) {
    for (i in 0 until count) {
        val y = h * (0.58f + i * 0.11f)
        val drift = sin(angle + i * 0.9f) * w * 0.02f
        val p = Path().apply {
            moveTo(-w * 0.05f, y)
            cubicTo(w * 0.28f + drift, y - h * 0.20f, w * 0.62f, y + h * 0.14f, w * 1.05f, y - h * 0.12f)
        }
        drawPath(p, color, style = Stroke(1.4f))
    }
}

private fun DrawScope.drawSubtleWaves(w: Float, h: Float, angle: Float, color: Color) {
    for (i in 0..2) {
        val y = h * (0.64f + i * 0.12f)
        val p = Path().apply {
            moveTo(0f, y)
            cubicTo(w * 0.33f, y - h * 0.12f * sin(angle + i), w * 0.66f, y + h * 0.12f * cos(angle + i), w, y)
        }
        drawPath(p, color, style = Stroke(1.6f, cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawSubtleConstellation(
    w: Float, h: Float, angle: Float, breath: Float, lineColor: Color, starColor: Color,
) {
    val pts = listOf(
        Offset(w * 0.54f, h * 0.22f),
        Offset(w * 0.66f, h * 0.14f),
        Offset(w * 0.74f, h * 0.34f),
        Offset(w * 0.88f, h * 0.22f),
    )
    for (i in 0 until pts.lastIndex) drawLine(lineColor, pts[i], pts[i + 1], 1.1f)
    pts.forEachIndexed { i, p ->
        val a = 0.4f + 0.6f * ((sin(angle * 2f + i) + 1f) * 0.5f)
        drawCircle(starColor.copy(alpha = starColor.alpha * a), 2.2f + breath, p)
    }
}

private fun DrawScope.drawSubtlePetals(w: Float, h: Float, angle: Float, color: Color, foil: Color) {
    for (i in 0..4) {
        val x = w * (0.48f + i * 0.10f) + sin(angle + i) * 7f
        val y = h * (0.20f + (i % 3) * 0.24f) + cos(angle + i) * 5f
        drawOval(if (i % 2 == 0) foil else color, Offset(x, y), Size(9f, 5f))
    }
}

private fun DrawScope.drawSubtleSunArcs(w: Float, h: Float, breath: Float, color: Color, foil: Color) {
    val center = Offset(w * 0.82f, h * 0.50f)
    for (i in 1..3) {
        drawCircle(
            if (i == 1) foil else color,
            radius = h * (0.28f + i * 0.16f + breath * 0.03f),
            center = center,
            style = Stroke(1.2f),
        )
    }
}

private fun DrawScope.drawSubtleCompassRings(w: Float, h: Float, angle: Float, color: Color, foil: Color) {
    val center = Offset(w * 0.78f, h * 0.52f)
    drawCircle(color, h * 0.36f, center, style = Stroke(1.1f))
    drawCircle(foil, h * 0.54f, center, style = Stroke(1.0f))
    val len = h * 0.44f
    val a = angle * 0.3f
    drawLine(foil, Offset(center.x - cos(a) * len, center.y - sin(a) * len), Offset(center.x + cos(a) * len, center.y + sin(a) * len), 1.0f)
}

private fun DrawScope.drawSubtleAlpineLines(w: Float, h: Float, breath: Float, color: Color, foil: Color) {
    val p = Path().apply {
        moveTo(w * 0.45f, h)
        lineTo(w * 0.66f, h * (0.34f - 0.02f * breath))
        lineTo(w * 0.82f, h * 0.68f)
        lineTo(w * 0.94f, h * 0.44f)
        lineTo(w * 1.05f, h)
    }
    drawPath(p, color, style = Stroke(1.5f, join = StrokeJoin.Round))
    drawLine(foil, Offset(w * 0.48f, h * 0.24f), Offset(w * 0.94f, h * 0.16f), 1.3f, StrokeCap.Round)
}
