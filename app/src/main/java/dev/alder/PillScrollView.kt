package dev.alder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.widget.ScrollView

internal fun pillThumbHeight(track: Float, viewport: Int, content: Int, minimum: Float): Float =
    if (viewport <= 0 || content <= viewport || track <= 0f) 0f
    else maxOf(minimum, track * viewport / content).coerceAtMost(track)

internal fun pillThumbOffset(travel: Float, scroll: Int, range: Int) =
    if (range > 0) travel * scroll.coerceIn(0, range) / range else 0f

/** Customize Home's proportional thumb, painted in the gutter without adding a layout or scroll listener. */
internal open class PillScrollView(context: Context, private val leftEdge: Boolean = false, insetDp: Int = 6,
                                   endInsetDp: Int = 6, topInsetDp: Int = endInsetDp, minThumbDp: Int = 24) : ScrollView(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt().toFloat()
    private val barWidth = dp(3)
    private val minimumThumb = dp(minThumbDp)
    private val inset = dp(insetDp)
    private val endInset = dp(endInsetDp)
    private val topEnd = dp(topInsetDp)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1AFFFFFF }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x59FFFFFF }

    init {
        isVerticalScrollBarEnabled = false
    }

    override fun onDrawForeground(canvas: Canvas) {
        super.onDrawForeground(canvas)
        val child = getChildAt(0) ?: return
        val content = child.height
        val viewport = height - paddingTop - paddingBottom
        val topInset = if (paddingTop == 0) topEnd else paddingTop.toFloat()
        val bottomInset = if (paddingBottom == 0) endInset else paddingBottom.toFloat()
        val track = height - topInset - bottomInset
        val thumb = pillThumbHeight(track, viewport, content, minimumThumb)
        if (thumb == 0f) return
        val x = scrollX + if (leftEdge) inset else width - inset - barWidth
        val top = scrollY + topInset
        val thumbTop = top + pillThumbOffset(track - thumb, scrollY, content - viewport)
        val radius = barWidth / 2
        canvas.drawRoundRect(x, top, x + barWidth, top + track, radius, radius, trackPaint)
        canvas.drawRoundRect(x, thumbTop, x + barWidth, thumbTop + thumb, radius, radius, thumbPaint)
    }
}
