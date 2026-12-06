package dev.alder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView

internal fun railTickCount(rows: Int, planned: Int, overflows: Boolean) =
    if (rows >= 2 && overflows) maxOf(rows, planned) else 0

internal fun railProgress(row: Int, total: Int) = if (total < 2) 0f else row.toFloat() / (total - 1)
internal fun railCapacity(height: Int, homeHeight: Int) =
    1 + (19L * height / homeHeight.coerceAtLeast(1)).toInt().coerceIn(1, 19)

// Home keeps its original capacity, header position and paging behaviour. Other screens fit the
// available height and rescale a running position animation when an unknown total grows.
internal class ScrollRailView(context: Context, private val fitHeight: Boolean = false,
                              private val rowsSliding: () -> Boolean = { false }) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val ease = DecelerateInterpolator()
    private var count = 0
    private var capacity = 20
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
        fun rescale(scale: Float) {
            from *= scale
            target *= scale
            value *= scale
            invalidate()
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
        updateDim(if (count != 0) 160 else 0)
    }

    init {
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showRow(total: Int, row: Int, header: Boolean, focusMove: Boolean) {
        val at = (if (header && (!fitHeight || row < 0)) index else row).coerceIn(0, (total - 1).coerceAtLeast(0))
        val moving = focusMove && total != 0 && total == count && (at != index || inHeader) && !header && !overPoster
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
        val progress = railProgress(at, total)
        if (fitHeight && total > count && count > 1 && at == index && header == inHeader)
            position.rescale((count - 1f) / (total - 1))
        else if (moving || total != count || at != index || header != inHeader)
            position.move(progress, if (moving || (total == count && header != inHeader)) 140 else 0)
        if (count != total) invalidate()
        val dimMs = if (count != 0 && total != 0) 260L else 0L
        count = total
        index = at
        inHeader = header
        updateDim(dimMs)
    }

    override fun onDetachedFromWindow() {
        showRow(0, 0, false, false)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (fitHeight) capacity = railCapacity(h, (248 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        if (leavingPoster) {
            if (rowsSliding()) return
            leavingPoster = false
        }
        if (count == 0 || dim.value >= 2f) return
        val ticks = minOf(count, capacity)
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

/** A fixed sibling of the viewport. Focus and layout already signal navigation and page arrivals. */
internal fun Screen.addScrollRail(host: FrameLayout, viewport: View, rows: LinearLayout?,
                                  anchor: View = viewport, gutterDp: Int = 24,
                                  includeRow: (View) -> Boolean = { it.hasFocusable() },
                                  plannedRows: () -> Int = { 0 },
                                  offsetY: () -> Int = { 0 },
                                  enabled: () -> Boolean = { true }): () -> Unit {
    val rail = ScrollRailView(this, fitHeight = true)
    host.addView(rail, FrameLayout.LayoutParams(dp(11), dp(248)))
    val bounds = Rect()
    var firstRow: View? = null
    fun update(move: Boolean) {
        if (!viewport.isShown || !enabled()) {
            rail.visibility = View.INVISIBLE
            return
        }
        viewport.getDrawingRect(bounds)
        host.offsetDescendantRectToMyCoords(viewport, bounds)
        bounds.bottom = minOf(bounds.bottom, host.height)
        val height = minOf(dp(248), bounds.height(), host.height - bounds.top)
        if (height < dp(16)) {
            rail.visibility = View.INVISIBLE
            return
        }
        if (rail.layoutParams.height != height) rail.layoutParams = rail.layoutParams.apply { this.height = height }
        rail.translationY = bounds.top + (bounds.height() - height) * .5f + offsetY()
        if (anchor !== viewport) {
            anchor.getDrawingRect(bounds)
            host.offsetDescendantRectToMyCoords(anchor, bounds)
        }
        rail.translationX = (bounds.left - dp(gutterDp)).coerceAtLeast(0).toFloat()
        var total = 0
        var index = -1
        var header = !viewport.hasFocus()
        if (rows != null) {
            var first: View? = null
            for (i in 0 until rows.childCount) {
                val child = rows.getChildAt(i)
                if (child.visibility != View.VISIBLE || !includeRow(child)) continue
                if (first == null) first = child
                if (child.hasFocus()) index = total
                total++
            }
            header = index < 0
            if (header && first !== firstRow) index = 0
            firstRow = first
        } else if (viewport is ListView) {
            total = viewport.count
            index = viewport.selectedItemPosition.coerceAtLeast(0)
        }
        rail.visibility = View.VISIBLE
        val overflows = if (viewport is ScrollView) {
            val room = viewport.height - viewport.paddingTop - viewport.paddingBottom
            (viewport.getChildAt(0)?.height ?: 0) > room
        } else viewport.canScrollVertically(1) || viewport.canScrollVertically(-1)
        rail.showRow(railTickCount(total, plannedRows(), overflows), index, header, move)
    }
    val layout = ViewTreeObserver.OnGlobalLayoutListener { update(false) }
    val focus = ViewTreeObserver.OnGlobalFocusChangeListener { _, _ -> update(true) }
    viewport.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            v.viewTreeObserver.addOnGlobalLayoutListener(layout)
            v.viewTreeObserver.addOnGlobalFocusChangeListener(focus)
        }
        override fun onViewDetachedFromWindow(v: View) {
            v.viewTreeObserver.removeOnGlobalLayoutListener(layout)
            v.viewTreeObserver.removeOnGlobalFocusChangeListener(focus)
            rail.visibility = View.INVISIBLE
        }
    })
    if (viewport.isAttachedToWindow) {
        viewport.viewTreeObserver.addOnGlobalLayoutListener(layout)
        viewport.viewTreeObserver.addOnGlobalFocusChangeListener(focus)
    }
    // The episode guide delegates its sole ListView selection-listener slot to the rail.
    if (viewport is ListView) viewport.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) = update(true)
        override fun onNothingSelected(parent: AdapterView<*>) = update(false)
    }
    return { update(false) }
}
