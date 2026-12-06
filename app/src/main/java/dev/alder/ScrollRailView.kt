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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

internal fun railTickCount(rows: Int, planned: Int, overflows: Boolean) =
    if (rows >= 2 && overflows) maxOf(rows, planned) else 0

internal fun railProgress(row: Int, total: Int) = if (total < 2) 0f else row.toFloat() / (total - 1)
// Keep at least 1 dp between beads on very long lists; the usual 248 dp rail fits 58 marks.
internal fun railCapacity(heightDp: Float) = ((heightDp - 15f + 1f) / 4f).toInt().coerceAtLeast(2)
internal fun beadGap(rows: Int, heightDp: Float) = minOf(16f, (heightDp - rows * 3f - 15f) / (rows - 1))

internal fun beadPosition(progress: Float, rows: Int, marks: Int): Float {
    val row = progress * (rows - 1)
    if (marks == rows) return row
    // On very long lists, map each row to a whole mark before blending between adjacent rows.
    val lower = row.toInt()
    val scale = (marks - 1f) / (rows - 1)
    val from = (lower * scale).roundToInt()
    val to = ((lower + 1f) * scale).roundToInt()
    return from + (to - from) * (row - lower)
}

internal class ScrollRailView(context: Context, private val fitHeight: Boolean = false,
                              private val rowsSliding: () -> Boolean = { false }) : View(context) {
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
        if (total == 0) leavingPoster = false
        val progress = railProgress(at, total)
        if (fitHeight && total > count && count > 1 && at == index && header == inHeader)
            position.rescale((count - 1f) / (total - 1))
        else if (moving || total != count || at != index || header != inHeader)
            position.move(progress, if (moving || (total == count && header != inHeader)) 150 else 0)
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

    override fun onDraw(canvas: Canvas) {
        if (leavingPoster) {
            if (rowsSliding()) return
            leavingPoster = false
        }
        if (count == 0 || dim.value >= 2f) return
        // A shortened viewport can be as small as 16 dp. Fit a pill, a bead and a gap there.
        val unit = minOf(density, height / 22f)
        if (unit <= 0f) return
        val heightDp = height / unit
        val marks = minOf(count, railCapacity(heightDp))
        val gap = beadGap(marks, heightDp)
        val totalHeight = 3f * marks + 15f + (marks - 1) * gap
        var top = (height - totalHeight * unit) / 2f
        val centerX = width / 2f
        val row = beadPosition(position.value, count, marks)
        val header = dim.value.coerceAtMost(1f)
        val alpha = 255f * (2f - dim.value).coerceAtMost(1f)
        val active = (.90f + .10f * wake.value) * (1f - header) + .36f * header
        for (i in 0 until marks) {
            val distance = abs(i - row)
            // Adjacent weights sum to one, sharing the extra 15 dp without moving the endpoints.
            val weight = (1f - distance).coerceAtLeast(0f)
            val radius = (3f + weight) * unit / 2f
            val bottom = top + (3f + 15f * weight) * unit
            val z = distance / 1.15f
            val bead = .28f + .16f * exp(-z * z)
            val warmth = weight * (1f - header)
            paint.color = Color.rgb(Color.red(Screen.TEXT),
                Color.green(Screen.TEXT) + ((Color.green(Screen.TUNGSTEN) - Color.green(Screen.TEXT)) * warmth).roundToInt(),
                Color.blue(Screen.TEXT) + ((Color.blue(Screen.TUNGSTEN) - Color.blue(Screen.TEXT)) * warmth).roundToInt())
            paint.alpha = (alpha * (bead + weight * (active - bead))).roundToInt()
            canvas.drawRoundRect(centerX - radius, top, centerX + radius, bottom, radius, radius, paint)
            top = bottom + gap * unit
        }
    }
}

/** A fixed sibling of the viewport. Focus and layout already signal navigation and page arrivals. */
internal fun Screen.addScrollRail(host: FrameLayout, viewport: View, rows: LinearLayout?,
                                  gutterDp: Int = 24,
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
