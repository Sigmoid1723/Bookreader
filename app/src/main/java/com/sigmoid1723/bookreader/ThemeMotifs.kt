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
import androidx.compose.ui.unit.LayoutDirection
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
        tagline = "Golden dunes",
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
private val HairlineStroke = Stroke(width = 1f)
private val BookmarkPageStroke = Stroke(1.8f, join = StrokeJoin.Round)
private val BookmarkRibbonStroke = Stroke(1.4f, join = StrokeJoin.Round)
private val HighlightPageStroke = Stroke(1.6f)
private val HighlightFrameStroke = Stroke(1.2f)
private val HighlightLineFractions = floatArrayOf(0.32f, 0.69f)

@Composable
internal fun AnimatedThemeScene(
    accent: Accent,
    secondary: Accent,
    modifier: Modifier = Modifier,
    layout: CardLayout = CardLayout.Shelf,
) {
    val dark = LocalDarkAppearance.current
    val phaseState = rememberAmbientPhase(14_000)
    val mood = accent.mood()
    val foil = lerp(mood.shimmerFoil, secondary.lightBrand, 0.45f)
    val art = rememberCardArt(accent, foil, layout)
    val framed = layout != CardLayout.Action

    Canvas(modifier.clipToBounds()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f || (!framed && w < h * .75f)) return@Canvas

        val angle = phaseState.value * (2f * PI.toFloat())
        val breath = .5f - .5f * cos(2f * angle)
        // Solid architectural matte background
        drawRect(color = mood.matteSurface)

        drawScenery(accent, angle, breath, accent.lightBrand, mood.deepShadow, foil, dark, ScenePlacement.Card, art)

        if (!framed) return@Canvas

        // Crisp editorial inset hairline border
        val inset = w * 0.022f
        drawRoundRect(
            color = Color.White.copy(alpha = 0.12f),
            topLeft = Offset(inset, inset),
            size = Size(w - inset * 2f, h - inset * 2f),
            cornerRadius = CornerRadius(6f, 6f),
            style = HairlineStroke,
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
    val phaseState = rememberAmbientPhase(32_000)
    val line = lerp(surface, ink, strength)
    val toolbar = placement == ScenePlacement.Header || placement == ScenePlacement.Footer
    val shade = lerp(surface, mood.deepShadow, strength * if (toolbar && dark) 1.35f else .65f)
    val highlight = lerp(mood.shimmerFoil, LocalSecondaryAccent.current.lightBrand, .25f)
    val foil = lerp(surface, if (toolbar && !dark) ink else highlight, strength)
    val scrim = if (placement == ScenePlacement.Playback) remember {
        Brush.verticalGradient(listOf(Color.Black.copy(alpha = .05f), Color.Black.copy(alpha = .15f)))
    } else null
    val scratch = remember { Path() }
    return drawBehind {
        val angle = phaseState.value * (2f * PI.toFloat())
        clipRect {
            drawScenery(accent, angle, .5f - .5f * cos(2f * angle), line, shade, foil, dark, placement, scratch = scratch)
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
    val phaseState = if (visible) rememberAmbientPhase(32_000) else rememberUpdatedState(0f)
    Canvas(modifier) {
        if (size.minDimension <= 0f) return@Canvas
        val radius = size.minDimension * .36f
        val angle = phaseState.value * (2f * PI.toFloat())
        val drift = Offset(.14f * cos(angle), .08f * sin(angle)) * radius
        drawSkyMark(center + drift, radius, dark, tint)
    }
}

private fun DrawScope.drawScenery(
    accent: Accent, angle: Float, breath: Float, ink: Color, shadow: Color, foil: Color,
    dark: Boolean, placement: ScenePlacement, art: CardArt? = null, scratch: Path? = null,
) {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return
    val anchor = when (placement) {
        ScenePlacement.Playback -> Offset(w * .5f, minOf(h * .33f, 28.dp.toPx()))
        ScenePlacement.Compact -> Offset(w - 12.dp.toPx(), 8.dp.toPx())
        ScenePlacement.Header -> Offset(if (layoutDirection == LayoutDirection.Rtl) w * .44f else w * .56f, 16.dp.toPx())
        ScenePlacement.Footer -> {
            val x = if (layoutDirection == LayoutDirection.Rtl) w * .44f else w * .56f
            Offset(x, minOf(h * .30f, 26.dp.toPx()))
        }
        ScenePlacement.Card -> {
            val x = when (art?.layout) {
                CardLayout.Preview -> w - .4f * minOf(h, w * .18f)
                CardLayout.Action -> w * .81f
                else -> w * .75f
            }
            val mirror = art != null && art.layout != CardLayout.Action && layoutDirection == LayoutDirection.Rtl
            Offset(if (mirror) w - x else x, h * .28f)
        }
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

    if (art != null) {
        art.draw(this, angle, breath)
    } else if (scratch != null) {
        drawSurfaceMotif(accent, angle, breath, ink, shadow, foil, placement, scratch)
    }
    if (placement == ScenePlacement.Card) {
        drawSkyMark(center, radius, dark, foil.copy(alpha = .92f))
    } else if (placement == ScenePlacement.Footer) {
        drawSkyMark(center, radius * .78f, dark, foil.copy(alpha = .85f))
    }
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
    val phaseState = rememberAmbientPhase(13_000)
    val mood = accent.mood()
    val foil = lerp(mood.shimmerFoil, secondary.lightBrand, 0.50f)
    val art = rememberCardArt(accent, foil, CardLayout.Hero)
    val panel = remember { Path() }

    Canvas(modifier.clipToBounds()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val angle = phaseState.value * (2f * PI.toFloat())
        val breath = .5f - .5f * cos(2f * angle)
        // Solid matte dark surface
        drawRect(color = accent.darkBrand)

        // Clean architectural diagonal corner panel (flat matte contrast block, no gradient)
        panel.apply {
            reset()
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

        art?.draw(this, angle, breath)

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
    val breathState = rememberBreathPhase(3_400)
    val mood = accent.mood()
    val ribbonFill = accent.darkBrand
    val ribbonStroke = lerp(accent.lightBrand, secondary.lightBrand, 0.45f)
    val leftPage = remember { Path() }
    val rightPage = remember { Path() }
    val ribbon = remember { Path() }

    Canvas(modifier.clipToBounds()) {
        val breath = breathState.value
        val sway = (breath - 0.5f) * 5.5f
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Clean concentric precision ring behind the book
        drawCircle(
            color = ribbonStroke.copy(alpha = 0.16f + 0.08f * breath),
            radius = minOf(w, h) * 0.42f,
            center = Offset(w * 0.5f, h * 0.50f),
            style = HairlineStroke,
        )

        leftPage.reset()
        leftPage.moveTo(w * 0.18f, h * 0.30f)
        leftPage.quadraticTo(w * 0.34f, h * 0.24f, w * 0.50f, h * 0.32f)
        leftPage.lineTo(w * 0.50f, h * 0.78f)
        leftPage.quadraticTo(w * 0.34f, h * 0.70f, w * 0.18f, h * 0.75f)
        leftPage.close()
        rightPage.reset()
        rightPage.moveTo(w * 0.82f, h * 0.30f)
        rightPage.quadraticTo(w * 0.66f, h * 0.24f, w * 0.50f, h * 0.32f)
        rightPage.lineTo(w * 0.50f, h * 0.78f)
        rightPage.quadraticTo(w * 0.66f, h * 0.70f, w * 0.82f, h * 0.75f)
        rightPage.close()
        drawPath(leftPage, accent.lightBrand.copy(alpha = 0.16f))
        drawPath(rightPage, accent.lightBrand.copy(alpha = 0.10f))
        drawPath(leftPage, accent.lightBrand.copy(alpha = 0.55f), style = BookmarkPageStroke)
        drawPath(rightPage, accent.lightBrand.copy(alpha = 0.55f), style = BookmarkPageStroke)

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
        ribbon.reset()
        ribbon.moveTo(rx - w * 0.055f, topY)
        ribbon.lineTo(rx + w * 0.055f, topY)
        ribbon.quadraticTo(rx + w * 0.055f + sway, h * 0.52f, rx + w * 0.055f + sway * 1.4f, botY)
        ribbon.lineTo(rx + sway * 1.4f, botY - h * 0.10f)
        ribbon.lineTo(rx - w * 0.055f + sway * 1.4f, botY)
        ribbon.quadraticTo(rx - w * 0.055f + sway, h * 0.52f, rx - w * 0.055f, topY)
        ribbon.close()
        drawPath(path = ribbon, color = ribbonFill)
        drawPath(ribbon, mood.shimmerFoil.copy(alpha = 0.75f), style = BookmarkRibbonStroke)
    }
}

/**
 * Clean flat-vector open-book silhouette featuring an editorial keyline highlight frame
 * with a left accent spine and breathing foil diamond note signet. Zero gradients.
 */
@Composable
internal fun AnimatedHighlightIllustration(
    accent: Accent,
    secondary: Accent,
    modifier: Modifier = Modifier,
) {
    val breathState = rememberBreathPhase(3_400)
    val mood = accent.mood()
    val spineColor = lerp(accent.lightBrand, secondary.lightBrand, 0.35f)
    val foil = mood.shimmerFoil
    val diamond = remember { Path() }

    Canvas(modifier.clipToBounds()) {
        val breath = breathState.value
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        // Clean concentric precision ring behind the sheet
        drawCircle(
            color = spineColor.copy(alpha = 0.14f + 0.08f * breath),
            radius = minOf(w, h) * 0.44f,
            center = Offset(w * 0.5f, h * 0.50f),
            style = HairlineStroke,
        )

        val pageRectTopLeft = Offset(w * 0.22f, h * 0.18f)
        val pageSize = Size(w * 0.56f, h * 0.64f)
        drawRoundRect(
            color = accent.lightBrand.copy(alpha = 0.12f),
            topLeft = pageRectTopLeft,
            size = pageSize,
            cornerRadius = CornerRadius(6f, 6f),
        )
        drawRoundRect(
            color = accent.lightBrand.copy(alpha = 0.50f),
            topLeft = pageRectTopLeft,
            size = pageSize,
            cornerRadius = CornerRadius(6f, 6f),
            style = HighlightPageStroke,
        )

        // Neutral page lines above and below the framed passage
        val lineXStart = w * 0.30f
        val lineXEnd = w * 0.70f
        for (yFrac in HighlightLineFractions) {
            drawLine(
                color = accent.lightBrand.copy(alpha = 0.28f),
                start = Offset(lineXStart, h * yFrac),
                end = Offset(if (yFrac > 0.5f) w * 0.58f else lineXEnd, h * yFrac),
                strokeWidth = 1.8f,
                cap = StrokeCap.Round,
            )
        }

        // Framed editorial highlight passage with bold left spine
        val frameLeft = w * 0.28f
        val frameTop = h * 0.42f
        val frameWidth = w * 0.44f
        val frameHeight = h * 0.17f
        val frameRight = frameLeft + frameWidth
        drawRoundRect(
            color = spineColor.copy(alpha = 0.48f + 0.18f * breath),
            topLeft = Offset(frameLeft, frameTop),
            size = Size(frameWidth, frameHeight),
            cornerRadius = CornerRadius(4f, 4f),
            style = HighlightFrameStroke,
        )
        drawLine(
            color = spineColor,
            start = Offset(frameLeft, frameTop + 1.5f),
            end = Offset(frameLeft, frameTop + frameHeight - 1.5f),
            strokeWidth = 3f,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = accent.lightBrand.copy(alpha = 0.46f),
            start = Offset(frameLeft + 7f, frameTop + frameHeight / 2f),
            end = Offset(frameRight - 7f, frameTop + frameHeight / 2f),
            strokeWidth = 2f,
            cap = StrokeCap.Round,
        )

        // Breathing diamond note signet at top-right corner of the frame
        val signetHalf = (3.4f + 0.8f * breath)
        val cx = frameRight
        val cy = frameTop
        diamond.reset()
        diamond.moveTo(cx, cy - signetHalf)
        diamond.lineTo(cx + signetHalf, cy)
        diamond.lineTo(cx, cy + signetHalf)
        diamond.lineTo(cx - signetHalf, cy)
        diamond.close()
        drawPath(diamond, foil)
        drawPath(diamond, accent.darkBrand, style = Stroke(1f, join = StrokeJoin.Round))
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
    val phaseState = if (playing && motion) {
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
        val phase = phaseState.value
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

