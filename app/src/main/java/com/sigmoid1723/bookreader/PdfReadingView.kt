package com.sigmoid1723.bookreader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.view.animation.DecelerateInterpolator
import com.github.barteksc.pdfviewer.PDFView
import com.github.barteksc.pdfviewer.util.FitPolicy
import kotlin.math.abs
import kotlin.math.roundToInt

internal class PdfReadingView(context: Context, private val mode: ReadingMode) : PDFView(context, null) {
    private val paged get() = mode == ReadingMode.PAGED
    private var pageBounds: List<RectF>? = null
    private var centerAnimator: ValueAnimator? = null
    internal var programmaticMove: Boolean = false
        private set

    internal inline fun runProgrammatic(block: () -> Unit) {
        val previous = programmaticMove
        programmaticMove = true
        try {
            block()
        } finally {
            programmaticMove = previous
        }
    }

    fun cancelAutoCenter() {
        centerAnimator?.cancel()
        centerAnimator = null
    }

    override fun onDetachedFromWindow() {
        cancelAutoCenter()
        super.onDetachedFromWindow()
    }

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
        cancelAutoCenter()
        val bounds = bounds().getOrNull(page - 1) ?: return
        val x = (bounds.left + match.centerX() * bounds.width()) * zoom
        val y = (bounds.top + match.centerY() * bounds.height()) * zoom
        runProgrammatic {
            jumpTo(page - 1, false)
            val targetX = if (x + currentXOffset in 0f..width.toFloat()) currentXOffset else width / 2f - x
            val bottom = (height - bottomInset).coerceAtLeast(topInset)
            val targetY = if (y + currentYOffset in topInset.toFloat()..bottom.toFloat()) currentYOffset
                else (topInset + bottom) / 2f - y
            moveTo(targetX, targetY)
            loadPages()
        }
    }

    fun isHighlightTallerThanViewport(page: Int, rects: List<RectF>, topInset: Int, bottomInset: Int): Boolean {
        if (rects.isEmpty() || height <= 0) return false
        val pageBounds = bounds().getOrNull(page - 1) ?: return false
        val minTop = rects.minOf { it.top }
        val maxBottom = rects.maxOf { it.bottom }
        val visibleHeight = ((height - bottomInset) - topInset).coerceAtLeast(1).toFloat()
        return (maxBottom - minTop) * pageBounds.height() * zoom > visibleHeight * 0.85f
    }

    fun centerOnHighlight(
        page: Int,
        rects: List<RectF>,
        wordRect: RectF?,
        topInset: Int,
        bottomInset: Int,
        animate: Boolean,
    ): Boolean {
        if (page !in 1..pageCount || width <= 0 || height <= 0) return false
        cancelAutoCenter()
        stopFling()
        if (rects.isEmpty()) {
            runProgrammatic {
                if (currentPage != page - 1) jumpTo(page - 1, false)
            }
            return true
        }
        val allBounds = bounds()
        val pageBounds = allBounds.getOrNull(page - 1) ?: return false
        if (paged && !isZooming) {
            runProgrammatic {
                if (currentPage != page - 1) jumpTo(page - 1, false)
            }
            return true
        }
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (rect in rects) {
            if (rect.left < left) left = rect.left
            if (rect.top < top) top = rect.top
            if (rect.right > right) right = rect.right
            if (rect.bottom > bottom) bottom = rect.bottom
        }
        val visibleTop = topInset.toFloat()
        val visibleBottom = (height - bottomInset).coerceAtLeast(topInset).toFloat()
        val visibleHeight = (visibleBottom - visibleTop).coerceAtLeast(1f)
        val centerScreenY = (visibleTop + visibleBottom) / 2f

        val hlTop = (pageBounds.top + top * pageBounds.height()) * zoom
        val hlBottom = (pageBounds.top + bottom * pageBounds.height()) * zoom
        val hlLeft = (pageBounds.left + left * pageBounds.width()) * zoom
        val hlRight = (pageBounds.left + right * pageBounds.width()) * zoom
        val trackWord = (hlBottom - hlTop) > visibleHeight * 0.85f && wordRect != null
        val focusX = if (trackWord) (pageBounds.left + wordRect!!.centerX() * pageBounds.width()) * zoom
            else (hlLeft + hlRight) / 2f
        val focusY = if (trackWord) (pageBounds.top + wordRect!!.centerY() * pageBounds.height()) * zoom
            else (hlTop + hlBottom) / 2f

        if (paged) {
            runProgrammatic {
                if (currentPage != page - 1) jumpTo(page - 1, false)
                moveTo(width / 2f - focusX, centerScreenY - focusY)
                loadPages()
            }
            return true
        }

        val maxWidth = allBounds.maxOf { it.width() } * zoom
        val rawTargetX = if (pageBounds.width() * zoom <= width + 1f) currentXOffset else width / 2f - focusX
        val clampedX = if (maxWidth <= width) (width - maxWidth) / 2f else rawTargetX.coerceIn(width - maxWidth, 0f)
        val docHeight = (allBounds.lastOrNull()?.bottom ?: 0f) * zoom
        val rawTargetY = centerScreenY - focusY
        val clampedY = if (docHeight <= height) (height - docHeight) / 2f else rawTargetY.coerceIn(height - docHeight, 0f)

        val startX = currentXOffset
        val startY = currentYOffset
        val dx = clampedX - startX
        val dy = clampedY - startY
        if (abs(dx) < 2f && abs(dy) < 2f) {
            if (currentPage != page - 1) {
                runProgrammatic {
                    jumpTo(page - 1, false)
                    moveTo(clampedX, clampedY)
                    loadPages()
                }
            }
            return true
        }
        if (animate && abs(dy) <= height * 1.5f && abs(dx) <= width * 1.5f) {
            var cancelled = false
            centerAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    if (cancelled) return@addUpdateListener
                    val f = anim.animatedValue as Float
                    runProgrammatic { moveTo(startX + dx * f, startY + dy * f) }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (centerAnimator === animation) centerAnimator = null
                        if (!cancelled) {
                            runProgrammatic {
                                if (currentPage != page - 1) jumpTo(page - 1, false)
                                moveTo(clampedX, clampedY)
                                loadPages()
                            }
                        }
                    }
                })
                start()
            }
        } else {
            runProgrammatic {
                if (currentPage != page - 1) jumpTo(page - 1, false)
                moveTo(clampedX, clampedY)
                loadPages()
            }
        }
        return true
    }

    fun highlightOffset(index: Int): PointF {
        val page = bounds()[index]
        return if (paged) PointF(0f, page.top * zoom) else PointF(page.left * zoom, 0f)
    }

    fun selectionViewRect(page: Int, rects: List<RectF>): Rect? {
        if (rects.isEmpty()) return null
        val pageBounds = bounds().getOrNull(page - 1) ?: return null
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY
        for (rect in rects) {
            if (rect.left < left) left = rect.left
            if (rect.top < top) top = rect.top
            if (rect.right > right) right = rect.right
            if (rect.bottom > bottom) bottom = rect.bottom
        }
        val viewLeft = ((pageBounds.left + left * pageBounds.width()) * zoom + currentXOffset).roundToInt()
        val viewTop = ((pageBounds.top + top * pageBounds.height()) * zoom + currentYOffset).roundToInt()
        val viewRight = ((pageBounds.left + right * pageBounds.width()) * zoom + currentXOffset).roundToInt()
        val viewBottom = ((pageBounds.top + bottom * pageBounds.height()) * zoom + currentYOffset).roundToInt()
        val clampedLeft = viewLeft.coerceIn(0, width.coerceAtLeast(1))
        val clampedTop = viewTop.coerceIn(0, height.coerceAtLeast(1))
        val clampedRight = viewRight.coerceIn(clampedLeft, width.coerceAtLeast(clampedLeft))
        val clampedBottom = viewBottom.coerceIn(clampedTop, height.coerceAtLeast(clampedTop))
        return Rect(clampedLeft, clampedTop, clampedRight, clampedBottom)
    }

    override fun jumpTo(page: Int, withAnimation: Boolean) {
        super.jumpTo(page, withAnimation && (!paged || isZooming))
        if (paged && !isZooming && pageCount > 1) {
            // Each page occupies one viewport at base zoom, including the centering space.
            setPositionOffset(page.coerceIn(0, pageCount - 1).toFloat() / (pageCount - 1))
        }
    }
}
