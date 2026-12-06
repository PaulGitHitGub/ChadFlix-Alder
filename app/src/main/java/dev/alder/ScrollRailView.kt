package dev.alder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.animation.DecelerateInterpolator

internal class ScrollRailView(context: Context, private val rowsSliding: () -> Boolean = { false }) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val ease = DecelerateInterpolator()
    private var count = 0
    private var index = 0
    private var inHeader = false
    private var overPoster = false
    private var leavingPoster = false

    // Animate a fixed 0..1 fraction so retargeting needs no new keyframes or boxed floats.
    private inner class Channel {
        var value = 0f
            private set
        private var from = 0f
        private var target = 0f
        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            interpolator = ease
            addUpdateListener {
                value = from + (target - from) * it.animatedFraction
                invalidate()
            }
        }
        fun move(to: Float, ms: Long) {
            if (target == to && (ms != 0L || !animator.isRunning)) return
            animator.cancel()
            from = value
            target = to
            if (ms == 0L || !animationsOn()) {
                value = to
                invalidate()
            } else {
                animator.duration = ms
                animator.start()
            }
        }
    }
    private val position = Channel()
    private val wake = Channel()
    private val dim = Channel()
    private val rest = Runnable { wake.move(0f, 420) }

    private fun updateDim(ms: Long) {
        dim.move(when {
            overPoster -> 2f
            inHeader -> 1f
            else -> 0f
        }, if (overPoster) 0 else ms)
    }

    fun enteringRow(poster: Boolean) {
        if (overPoster) leavingPoster = true
        posterInGutter(poster)
    }

    fun rowsSettled() {
        if (leavingPoster) {
            leavingPoster = false
            invalidate()
        }
    }

    fun posterInGutter(present: Boolean) {
        if (overPoster == present) return
        overPoster = present
        updateDim(if (count > 3) 160 else 0)
    }

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showRow(total: Int, row: Int, header: Boolean, focusMove: Boolean) {
        val at = (if (header) index else row).coerceIn(0, (total - 1).coerceAtLeast(0))
        val moving = focusMove && total > 3 && total == count && (at != index || inHeader) && !header && !overPoster
        if (moving || total == 0 || header != inHeader) {
            removeCallbacks(rest)
            wake.move(if (moving) 1f else 0f, when {
                moving -> 160
                total == count && header -> 260
                else -> 0
            })
            if (moving) postDelayed(rest, 1200)
        }
        if (total == 0) { overPoster = false; leavingPoster = false }
        val progress = if (total < 2) 0f else at.toFloat() / (total - 1)
        if (moving || total != count || at != index || header != inHeader)
            position.move(progress, if (moving || (total == count && header != inHeader)) 140 else 0)
        if (count != total) invalidate()
        val dimMs = if (count > 3 && total > 3) 260L else 0L
        count = total
        index = at
        inHeader = header
        updateDim(dimMs)
    }

    override fun onDetachedFromWindow() {
        showRow(0, 0, false, false)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (leavingPoster) {
            if (rowsSliding()) return
            leavingPoster = false
        }
        if (count <= 3 || dim.value >= 2f) return
        val ticks = minOf(count, 20)
        val w = wake.value
        val d = dim.value.coerceAtMost(1f)
        val alpha = 255 * (2 - dim.value).coerceAtMost(1f)
        paint.color = Screen.TEXT
        for (i in 0 until ticks) {
            val p = i.toFloat() / (ticks - 1)
            if (p == position.value) continue
            val opacity = .36f + w * (if (p < position.value) -.08f else .26f)
            paint.alpha = (alpha * (opacity + (.24f - opacity) * d)).toInt()
            dash(canvas, p, 5f, 2f)
        }
        paint.color = Color.rgb(Color.red(Screen.TUNGSTEN),
            (Color.green(Screen.TUNGSTEN) + (Color.green(Screen.TEXT) - Color.green(Screen.TUNGSTEN)) * d).toInt(),
            (Color.blue(Screen.TUNGSTEN) + (Color.blue(Screen.TEXT) - Color.blue(Screen.TUNGSTEN)) * d).toInt())
        paint.alpha = (alpha * ((.82f + .18f * w) * (1 - d) + .36f * d)).toInt()
        dash(canvas, position.value, 11 * (1 - d) + 6 * d, (3.5f + .5f * w) * (1 - d) + 2.5f * d)
    }

    private fun dash(canvas: Canvas, progress: Float, widthDp: Float, heightDp: Float) {
        val h = heightDp * density
        val y = progress * (height - h)
        canvas.drawRoundRect(0f, y, widthDp * density, y + h, h / 2, h / 2, paint)
    }
}
