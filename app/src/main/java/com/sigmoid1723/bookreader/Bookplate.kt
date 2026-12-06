package com.sigmoid1723.bookreader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val CoverShape = RoundedCornerShape(6.dp)

// A small landscape engraving, also used as the device on each clothbound cover.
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

@Composable
internal fun ShelfCover(book: Book, modifier: Modifier = Modifier) {
    val app = LocalContext.current.applicationContext as BookreaderApp
    val covers = app.library.covers
    val bitmap = key(book.id) {
        produceState(covers.memoryCover(book)) {
            if (value == null) value = covers.load(book)
        }.value
    }
    Box(modifier.clip(CoverShape)) {
        val cover = bitmap
        if (cover == null) {
            ClothCover(book)
        } else {
            Image(cover.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize()
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f), CoverShape),
                contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun ClothCover(book: Book) {
    val cloth = when (book.id.hashCode().mod(4)) {
        0 -> Color(0xFF222B38)
        1 -> Color(0xFF423127)
        2 -> LocalAccent.current.darkBrand
        else -> Color(0xFF382C42)
    }
    val ink = Color(0xFFE4E8F0)
    Box(Modifier.fillMaxSize().background(cloth).border(1.dp, Color.White.copy(alpha = .08f), CoverShape)) {
        Spacer(Modifier.fillMaxHeight().width(4.dp).background(Color.Black.copy(alpha = .24f)))
        Column(
            Modifier.fillMaxSize().padding(start = 6.dp, top = 7.dp, end = 4.dp, bottom = 5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Landscape(Modifier.size(26.dp), ink.copy(alpha = .75f), cloth, ink.copy(alpha = .9f))
            Text(
                book.format,
                color = ink,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}
