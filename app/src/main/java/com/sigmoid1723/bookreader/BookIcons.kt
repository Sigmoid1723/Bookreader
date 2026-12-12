package com.sigmoid1723.bookreader

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Minimal bespoke vector emblems — used sparingly for theme identity
 * (Continue Reading badge, clothbound covers, and Primary color swatches).
 */
internal object BookIcons {

    private fun star(accent: Accent, filled: Boolean): ImageVector {
        val (points, inset) = when (accent) {
            Accent.GREEN -> 5 to 4.8f
            Accent.TEAL -> 6 to 5.3f
            Accent.BLUE -> 4 to 3.6f
            Accent.PURPLE -> 8 to 6.2f
            Accent.CRIMSON -> 8 to 4.8f
            Accent.SEPIA -> 4 to 5.4f
            Accent.OLIVE -> 5 to 6.2f
            Accent.CHARCOAL -> 6 to 4.2f
        }
        return icon("Favorite${accent.name}$filled") {
            val outline: PathBuilder.() -> Unit = {
                moveTo(12f, 2f)
                for (i in 1 until 2 * points) {
                    val angle = PI * i / points
                    val radius = if (i % 2 == 0) 10f else inset
                    lineTo(12f + radius * sin(angle).toFloat(), 12f - radius * cos(angle).toFloat())
                }
                close()
            }
            if (filled) fill(block = outline) else stroke(1.6f, outline)
        }
    }

    private val stars by lazy { Accent.entries.associateWith { star(it, false) to star(it, true) } }

    fun favorite(accent: Accent, filled: Boolean): ImageVector =
        stars.getValue(accent).let { if (filled) it.second else it.first }

    private fun icon(
        name: String,
        block: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

    private fun ImageVector.Builder.stroke(
        width: Float = 1.85f,
        block: PathBuilder.() -> Unit,
    ) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
    }

    private fun ImageVector.Builder.fill(
        fillType: PathFillType = PathFillType.NonZero,
        block: PathBuilder.() -> Unit,
    ) {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = fillType,
            pathBuilder = block,
        )
    }

    fun accentEmblem(accent: Accent): ImageVector = when (accent) {
        Accent.GREEN -> PineEmblem
        Accent.TEAL -> WaveEmblem
        Accent.BLUE -> MoonStarsEmblem
        Accent.PURPLE -> BlossomEmblem
        Accent.CRIMSON -> LanternSunEmblem
        Accent.SEPIA -> QuillEmblem
        Accent.OLIVE -> OliveLeafEmblem
        Accent.CHARCOAL -> AlpinePeakEmblem
    }

    val PineEmblem: ImageVector by lazy {
        icon("PineEmblem") {
            fill {
                moveTo(12f, 2.2f)
                lineTo(6.8f, 9.5f)
                horizontalLineTo(9.5f)
                lineTo(5.2f, 15.2f)
                horizontalLineTo(8.8f)
                lineTo(4.5f, 19.5f)
                horizontalLineTo(19.5f)
                lineTo(15.2f, 15.2f)
                horizontalLineTo(18.8f)
                lineTo(14.5f, 9.5f)
                horizontalLineTo(17.2f)
                close()
            }
            stroke(2.2f) {
                moveTo(12f, 19.2f)
                verticalLineTo(22f)
            }
        }
    }

    val WaveEmblem: ImageVector by lazy {
        icon("WaveEmblem") {
            stroke(2.1f) {
                moveTo(2.5f, 9.5f)
                curveTo(5.5f, 6.2f, 8.5f, 6.2f, 11.5f, 9.5f)
                curveTo(14.5f, 12.8f, 17.5f, 12.8f, 21.5f, 9.5f)
                moveTo(2.5f, 14.8f)
                curveTo(5.5f, 11.5f, 8.5f, 11.5f, 11.5f, 14.8f)
                curveTo(14.5f, 18.1f, 17.5f, 18.1f, 21.5f, 14.8f)
            }
            fill {
                moveTo(16.5f, 4.2f)
                arcTo(1.7f, 1.7f, 0f, true, true, 16.49f, 4.2f)
                close()
            }
        }
    }

    val MoonStarsEmblem: ImageVector by lazy {
        icon("MoonStarsEmblem") {
            fill {
                moveTo(14.6f, 3.2f)
                curveTo(9.9f, 3.8f, 6.3f, 7.8f, 6.3f, 12.6f)
                curveTo(6.3f, 17.8f, 10.5f, 21.8f, 15.7f, 21.6f)
                curveTo(17.9f, 21.5f, 19.9f, 20.6f, 21.4f, 19.2f)
                curveTo(16.6f, 19.6f, 12.6f, 15.9f, 12.6f, 11.1f)
                curveTo(12.6f, 8.0f, 14.2f, 5.2f, 16.6f, 3.6f)
                curveTo(15.9f, 3.3f, 15.3f, 3.1f, 14.6f, 3.2f)
                close()
            }
            fill {
                moveTo(19f, 4.2f)
                lineTo(19.7f, 6.1f)
                lineTo(21.6f, 6.8f)
                lineTo(19.7f, 7.5f)
                lineTo(19f, 9.4f)
                lineTo(18.3f, 7.5f)
                lineTo(16.4f, 6.8f)
                lineTo(18.3f, 6.1f)
                close()
            }
        }
    }

    val BlossomEmblem: ImageVector by lazy {
        icon("BlossomEmblem") {
            fill {
                moveTo(12f, 3f)
                curveTo(14.3f, 5.2f, 14.5f, 8.5f, 12f, 10.6f)
                curveTo(9.5f, 8.5f, 9.7f, 5.2f, 12f, 3f)
                close()
                moveTo(12f, 21f)
                curveTo(14.3f, 18.8f, 14.5f, 15.5f, 12f, 13.4f)
                curveTo(9.5f, 15.5f, 9.7f, 18.8f, 12f, 21f)
                close()
                moveTo(3f, 12f)
                curveTo(5.2f, 9.7f, 8.5f, 9.5f, 10.6f, 12f)
                curveTo(8.5f, 14.5f, 5.2f, 14.3f, 3f, 12f)
                close()
                moveTo(21f, 12f)
                curveTo(18.8f, 9.7f, 15.5f, 9.5f, 13.4f, 12f)
                curveTo(15.5f, 14.5f, 18.8f, 14.3f, 21f, 12f)
                close()
            }
            fill {
                moveTo(12f, 10.2f)
                arcTo(1.8f, 1.8f, 0f, true, true, 11.99f, 10.2f)
                close()
            }
        }
    }

    val LanternSunEmblem: ImageVector by lazy {
        icon("LanternSunEmblem") {
            fill {
                moveTo(12f, 7.2f)
                arcTo(4.8f, 4.8f, 0f, true, true, 11.99f, 7.2f)
                close()
            }
            stroke(2.0f) {
                moveTo(12f, 2.5f); verticalLineTo(4.6f)
                moveTo(12f, 19.4f); verticalLineTo(21.5f)
                moveTo(2.5f, 12f); horizontalLineTo(4.6f)
                moveTo(19.4f, 12f); horizontalLineTo(21.5f)
                moveTo(5.3f, 5.3f); lineTo(6.8f, 6.8f)
                moveTo(17.2f, 17.2f); lineTo(18.7f, 18.7f)
                moveTo(18.7f, 5.3f); lineTo(17.2f, 6.8f)
                moveTo(6.8f, 17.2f); lineTo(5.3f, 18.7f)
            }
        }
    }

    val QuillEmblem: ImageVector by lazy {
        icon("QuillEmblem") {
            fill {
                moveTo(20.4f, 3.6f)
                curveTo(15.2f, 3.8f, 10.3f, 6.8f, 7.5f, 11.8f)
                curveTo(6.5f, 13.6f, 6.0f, 15.5f, 5.8f, 17.4f)
                lineTo(10.8f, 12.4f)
                lineTo(12.2f, 13.8f)
                lineTo(7.4f, 18.6f)
                curveTo(9.4f, 18.4f, 11.4f, 17.8f, 13.2f, 16.6f)
                curveTo(17.8f, 13.5f, 20.3f, 8.8f, 20.4f, 3.6f)
                close()
            }
            stroke(2.0f) {
                moveTo(4f, 20.5f)
                lineTo(8.5f, 16f)
            }
        }
    }

    val OliveLeafEmblem: ImageVector by lazy {
        icon("OliveLeafEmblem") {
            fill {
                moveTo(19.5f, 4.5f)
                curveTo(13.2f, 4.5f, 7.2f, 8.4f, 5.8f, 15.6f)
                curveTo(5.6f, 16.8f, 5.7f, 17.8f, 5.9f, 18.4f)
                curveTo(6.6f, 18.6f, 7.6f, 18.6f, 8.8f, 18.4f)
                curveTo(16.0f, 17.0f, 19.5f, 11.0f, 19.5f, 4.5f)
                close()
            }
            stroke(2.0f) {
                moveTo(4.2f, 20.2f)
                lineTo(13.8f, 10.6f)
            }
        }
    }

    val AlpinePeakEmblem: ImageVector by lazy {
        icon("AlpinePeakEmblem") {
            fill {
                moveTo(12f, 4f)
                lineTo(20.8f, 19.2f)
                horizontalLineTo(3.2f)
                close()
            }
            stroke(1.8f) {
                moveTo(3.2f, 19.2f)
                horizontalLineTo(20.8f)
            }
        }
    }
}
