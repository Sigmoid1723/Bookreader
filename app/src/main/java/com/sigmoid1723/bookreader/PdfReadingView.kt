package com.sigmoid1723.bookreader

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import com.github.barteksc.pdfviewer.PDFView
import com.github.barteksc.pdfviewer.util.FitPolicy

internal class PdfReadingView(context: Context) : PDFView(context, null) {
    private var pageBounds: List<RectF>? = null

    fun configure(config: Configurator): Configurator = config
        .swipeHorizontal(false)
        .spacing(8)
        .pageFitPolicy(FitPolicy.WIDTH)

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
        var top = 0f
        return sizes.map { size ->
            val left = (maxWidth - size.width) / 2f
            val y = top
            top += size.height + spacingPx
            RectF(left, y, left + size.width, y + size.height)
        }.also { pageBounds = it }
    }

    fun pagePoint(x: Float, y: Float): Pair<Int, PointF>? {
        val docX = (x - currentXOffset) / zoom
        val docY = (y - currentYOffset) / zoom
        val bounds = bounds()
        val index = bounds.binarySearch { page ->
            when {
                docY < page.top -> 1
                docY >= page.bottom -> -1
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
        return PointF(page.left * zoom, 0f)
    }
}
