package dev.alder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextDirectionHeuristics
import android.view.View
import dev.alder.Screen.Companion.BASE
import dev.alder.Screen.Companion.TEXT

/**
 * ChadFlix: the player's Skip Intro and Next Episode buttons. The button's own cream fill is its timer: it fills
 * from the left over the dark base as time runs out ([full], 0 to 1), full when the time is up. The label is drawn twice and
 * clipped, black on the cream part and cream on the dark part, so it stays readable as the edge passes under it.
 * [detail] follows the label in a lighter weight ("S1 E2"), before it in a right-to-left label.
 */
internal class DrainButton(
    context: Context,
    private val label: String,
    detail: String?,
    bold: Typeface,
    medium: Typeface,
    /** Milliseconds between redraws (0: every frame). Both buttons redraw five times a second (200). */
    stepMs: Long,
    /** The share of the timer gone, 0 to 1, read on each redraw while the button shows. */
    private val full: LoadingType.Readiness,
) : View(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    @Suppress("DEPRECATION") // as LoadingType: text follows the font scale
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold; textSize = 15f * resources.displayMetrics.scaledDensity }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = labelPaint.textSize }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f); color = EDGE }
    private val radius = dp(12f)
    private val padding = dp(22f)
    private val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(label, 0, label.length)
    private val detailText = detail?.let { if (rtl) "$it · " else " · $it" }
    private val labelWidth = labelPaint.measureText(label)
    private val detailWidth = detailText?.let(detailPaint::measureText) ?: 0f
    private val shape = Path()
    private val box = RectF()
    // With animations off the fill still tells the time, in one-second steps.
    private val step = if (animationsOn()) stepMs else 1_000L
    private val redraw = Runnable { invalidate() }

    /** False while playback is paused: the fill holds and nothing is redrawn until it runs again. */
    var running = true
        set(value) {
            if (field == value) return
            field = value
            if (value) invalidate() else removeCallbacks(redraw)
        }

    /** Skip Intro, focusable with the controls up: a white edge shows when it has focus. */
    var focusRing = false

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        if (focusRing) invalidate()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(redraw)
        super.onDetachedFromWindow()
    }

    init {
        isFocusable = true
        contentDescription = listOfNotNull(label, detail).joinToString(", ")
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(Math.ceil((labelWidth + detailWidth + 2 * padding).toDouble()).toInt(), dp(44f).toInt())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = dp(0.5f) // half the 1 dp edge
        box.set(inset, inset, w - inset, h - inset)
        shape.reset()
        shape.addRoundRect(box, radius, radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val gone = full.ready().coerceIn(0f, 1f)
        val split = width * gone // the cream fills from the left as time passes
        canvas.save()
        canvas.clipPath(shape)
        fillPaint.color = DARK
        canvas.drawRect(split, 0f, width.toFloat(), height.toFloat(), fillPaint)
        fillPaint.color = TEXT
        canvas.drawRect(0f, 0f, split, height.toFloat(), fillPaint)
        // The label: black where the cream is, cream where it has not filled yet.
        canvas.save(); canvas.clipRect(0f, 0f, split, height.toFloat()); drawContent(canvas, BASE, INK_DETAIL); canvas.restore()
        canvas.save(); canvas.clipRect(split, 0f, width.toFloat(), height.toFloat()); drawContent(canvas, TEXT, TEXT_DETAIL); canvas.restore()
        canvas.restore()
        val ring = focusRing && isFocused
        edgePaint.color = if (ring) HomeStyle.WHITE else EDGE
        edgePaint.strokeWidth = dp(if (ring) 2f else 1f) // the outer half is clipped: 1.5 dp shows, as the poster ring
        canvas.drawPath(shape, edgePaint)
        if (running && isShown && gone < 1f) {
            if (step == 0L) postInvalidateOnAnimation()
            else { removeCallbacks(redraw); postDelayed(redraw, step) }
        }
    }

    private fun drawContent(canvas: Canvas, color: Int, detailColor: Int) {
        val x = (width - labelWidth - detailWidth) / 2
        val baseline = height / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2
        labelPaint.color = color
        canvas.drawText(label, if (rtl) x + detailWidth else x, baseline, labelPaint)
        detailText?.let { detailPaint.color = detailColor; canvas.drawText(it, if (rtl) x else x + labelWidth, baseline, detailPaint) }
    }

    companion object {
        const val DARK = (BASE and 0xFFFFFF) or (0xEB shl 24) // the near-black at 92%, shown where the cream has not filled yet
        const val EDGE = 0xFFE9C99A.toInt()
        const val INK_DETAIL = (BASE and 0xFFFFFF) or (0xC7 shl 24) // "S1 E2" at 78%
        const val TEXT_DETAIL = (TEXT and 0xFFFFFF) or (0xC7 shl 24)
    }
}
