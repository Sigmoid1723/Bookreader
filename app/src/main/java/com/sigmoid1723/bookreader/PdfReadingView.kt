package com.sigmoid1723.bookreader

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import com.github.barteksc.pdfviewer.PDFView
import com.github.barteksc.pdfviewer.util.FitPolicy

internal class PdfReadingView(context: Context, private val mode: ReadingMode) : PDFView(context, null) {
    private val paged get() = mode == ReadingMode.PAGED
    private var pageBounds: List<RectF>? = null

    fun configure(config: Configurator): Configurator = config
        .swipeHorizontal(paged)
        .pageSnap(paged)
        .pageFling(paged)
        .autoSpacing(paged)
        .spacing(if (paged) 0 else 8)
        .pageFitPolicy(if (paged) FitPolicy.BOTH else FitPolicy.WIDTH)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        pageBounds = null
        super.onSizeChanged(w, h, oldw, oldh)
    }

    // AndroidPdfViewer translates draw callbacks along the swipe axis only. Its page
    // tiles are also centered on the cross axis, which both taps and highlights need.
    private fun bounds(): List<RectF> {
        pageBounds?.let { return it }
        val sizes = List(pageCount, ::getPageSize)
        val maxWidth = sizes.maxOfOrNull { it.width } ?: return emptyList()
        val maxHeight = sizes.maxOf { it.height }
        var top = 0f
        return sizes.mapIndexed { index, size ->
            val left = if (paged) index * width + (width - size.width) / 2f
                else (maxWidth - size.width) / 2f
            val y = if (paged) (maxHeight - size.height) / 2f else top
            top += size.height + spacingPx
            RectF(left, y, left + size.width, y + size.height)
        }.also { pageBounds = it }
    }

    fun pagePoint(x: Float, y: Float): Pair<Int, PointF>? {
        val docX = (x - currentXOffset) / zoom
        val docY = (y - currentYOffset) / zoom
        val bounds = bounds()
        val index = bounds.binarySearch { page ->
            val position = if (paged) docX else docY
            val start = if (paged) page.left else page.top
            val end = if (paged) page.right else page.bottom
            when {
                position < start -> 1
                position >= end -> -1
                else -> 0
            }
        }
        val page = bounds.getOrNull(index)?.takeIf { it.contains(docX, docY) } ?: return null
        return index + 1 to PointF((docX - page.left) / page.width(), (docY - page.top) / page.height())
    }

    fun jumpToMatch(page: Int, match: RectF, topInset: Int, bottomInset: Int) {
        val bounds = bounds().getOrNull(page - 1) ?: return
        val x = (bounds.left + match.centerX() * bounds.width()) * zoom
        val y = (bounds.top + match.centerY() * bounds.height()) * zoom
        jumpTo(page - 1, false)
        val targetX = if (x + currentXOffset in 0f..width.toFloat()) currentXOffset else width / 2f - x
        val bottom = (height - bottomInset).coerceAtLeast(topInset)
        val targetY = if (y + currentYOffset in topInset.toFloat()..bottom.toFloat()) currentYOffset
            else (topInset + bottom) / 2f - y
        moveTo(targetX, targetY)
        loadPages()
    }

    fun highlightOffset(index: Int): PointF {
        val page = bounds()[index]
        return if (paged) PointF(0f, page.top * zoom) else PointF(page.left * zoom, 0f)
    }

    override fun jumpTo(page: Int, withAnimation: Boolean) {
        super.jumpTo(page, withAnimation && (!paged || isZooming))
        if (paged && !isZooming && pageCount > 1) {
            // Each page occupies one viewport at base zoom, including the centering space.
            setPositionOffset(page.coerceIn(0, pageCount - 1).toFloat() / (pageCount - 1))
        }
    }
}
