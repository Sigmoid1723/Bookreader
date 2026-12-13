package com.sigmoid1723.bookreader

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val CoverShape = RoundedCornerShape(
    topStart = 2.dp,
    bottomStart = 2.dp,
    topEnd = 6.dp,
    bottomEnd = 6.dp,
)

// Classic landscape engraving kept for compatibility.
@Composable
internal fun Landscape(modifier: Modifier, ink: Color, paper: Color, foil: Color) {
    Canvas(modifier.clipToBounds()) {
        val w = size.width
        val h = size.height
        drawCircle(foil, w * .13f, Offset(w * .63f, h * .28f))
        for (ridge in 0..7) {
            val y = h * (.67f + ridge * .052f)
            val path = Path().apply {
                moveTo(-w * .08f, y)
                cubicTo(w * .22f, y - h * .36f, w * .38f, y + h * .08f, w * .62f, y - h * .09f)
                cubicTo(w * .79f, y - h * .20f, w * .87f, y - h * .28f, w * 1.08f, y - h * .18f)
            }
            drawPath(path, ink, style = Stroke((w * .009f).coerceAtLeast(1f)))
        }
        for ((x, top) in listOf(.20f to .18f, .33f to .32f, .10f to .37f)) {
            val base = h * .55f
            val crown = h * top
            drawLine(ink, Offset(w * x, crown), Offset(w * x, base), w * .014f)
            for (i in 1..5) {
                val y = crown + (base - crown) * i / 6
                val reach = w * .015f * i
                val tree = Path().apply {
                    moveTo(w * x, y - h * .07f)
                    lineTo(w * x + reach, y + h * .035f)
                    lineTo(w * x - reach, y + h * .035f)
                    close()
                }
                drawPath(tree, ink)
            }
        }
        drawRect(paper, Offset.Zero, Size(w, h), style = Stroke(w * .018f))
    }
}

/**
 * Tactile hardcover shelf cover with crisp flat spine edge, soft shadow,
 * and optional stacked paper page-edge depth for the Continue Reading card.
 */
@Composable
internal fun ShelfCover(
    book: Book,
    modifier: Modifier = Modifier,
    heroInteraction: InteractionSource? = null,
) {
    val app = LocalContext.current.applicationContext as BookreaderApp
    val covers = app.library.covers
    val bitmap = key(book.id) {
        produceState(covers.memoryCover(book)) {
            if (value == null) value = covers.load(book)
        }.value
    }
    Box(modifier) {
        if (heroInteraction != null) {
            // Crisp flat paper page-edge stack peeking on the right side
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(start = 5.dp, top = 3.dp, bottom = 3.dp)
                    .clip(CoverShape)
                    .background(Color(0xFFECE7DA))
                    .border(0.75.dp, Color.Black.copy(alpha = 0.18f), CoverShape),
            )
        }
        val coverModifier = if (heroInteraction != null) {
            val pressed by heroInteraction.collectIsPressedAsState()
            val angleState = animateFloatAsState(
                if (rememberMotionEnabled() && pressed) -16f else 0f,
                animationSpec = spring(dampingRatio = .8f, stiffness = 550f),
                label = "coverHinge",
            )
            Modifier
                .fillMaxSize()
                .padding(end = 4.dp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, .5f)
                    cameraDistance = 320.dp.toPx()
                    rotationY = angleState.value
                }
                .shadow(elevation = 7.dp, shape = CoverShape, ambientColor = Color.Black.copy(alpha = 0.45f))
                .clip(CoverShape)
        } else {
            Modifier
                .fillMaxSize()
                .shadow(elevation = 2.dp, shape = CoverShape, ambientColor = Color.Black.copy(alpha = 0.22f))
                .clip(CoverShape)
        }
        Box(coverModifier) {
            val cover = bitmap
            if (cover == null) {
                ClothCover(book)
            } else {
                val imageBitmap = remember(cover) { cover.asImageBitmap() }
                Image(
                    imageBitmap,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f), CoverShape),
                    contentScale = ContentScale.Crop,
                )
                // Subtle matte spine crease line
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(3.dp)
                        .background(Color.Black.copy(alpha = 0.22f))
                )
            }
        }
    }
}

@Composable
private fun ClothCover(book: Book) {
    val accent = LocalAccent.current
    val mood = accent.mood()
    val cloth = when (book.id.hashCode().mod(4)) {
        0 -> Color(0xFF1E2836)
        1 -> Color(0xFF422E22)
        2 -> accent.darkBrand
        else -> Color(0xFF352640)
    }
    val foil = lerp(mood.shimmerFoil, Color(0xFFF3ECE0), 0.35f)

    Box(
        Modifier
            .fillMaxSize()
            .background(cloth)
            .border(1.dp, foil.copy(alpha = .22f), CoverShape)
    ) {
        // Matte bookbinding spine strip
        Box(
            Modifier
                .fillMaxHeight()
                .width(4.dp)
                .background(Color.Black.copy(alpha = 0.28f))
        )
        // Hairline embossed inner border
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = 6.dp, top = 4.dp, end = 4.dp, bottom = 4.dp)
                .border(0.6.dp, foil.copy(alpha = 0.24f), RoundedCornerShape(2.dp))
        )
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 7.dp, top = 8.dp, end = 5.dp, bottom = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = BookIcons.accentEmblem(accent),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = foil.copy(alpha = 0.88f),
            )
            Box(
                Modifier
                    .width(14.dp)
                    .height(1.dp)
                    .background(foil.copy(alpha = 0.35f))
            )
            Text(
                book.format,
                color = foil,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp,
                    fontSize = 9.5.sp,
                ),
            )
        }
    }
}
