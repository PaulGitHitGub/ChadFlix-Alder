package dev.alder

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import dev.alder.Screen.Companion.BASE
import dev.alder.Screen.Companion.TEXT

/**
 * ChadFlix: the player's Skip Intro and Next Episode buttons. The button's own cream fill is its timer: it fills
 * from the left over the dark base as time runs out ([full], 0 to 1), full when the time is up. The label is black on the cream
 * part and cream on the dark part, so it stays readable as the edge passes under it. The fill and the label each take both
 * colours from one shader whose edge is one pixel wide (as an anti-aliased edge), moved to the split: no clips, and the
 * edge glides between pixels as it moves. It is redrawn every frame while it runs, a second at a time with animations off.
 * [detail] follows the label in a lighter weight ("S1 E2"), before it in a right-to-left label.
 */
internal class DrainButton(
    context: Context,
    words: String,
    detail: String?,
    bold: Typeface,
    medium: Typeface,
    // The Watch Party wait's smaller pill sets these; the defaults are Skip Intro's and Next Episode's.
    textSp: Float = 15f,
    private val heightDp: Float = 44f,
    padDp: Float = 22f,
    /** Above 0: the button is at most this wide, its label cut with "…" once, here. */
    maxWidthDp: Float = 0f,
    /** The share of the timer gone, 0 to 1, read on each redraw while the button shows. */
    private val full: LoadingType.Readiness,
) : View(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    @Suppress("DEPRECATION") // as LoadingType: text follows the font scale
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = bold; textSize = textSp * resources.displayMetrics.scaledDensity; shader = edge(BASE, TEXT)
    }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = labelPaint.textSize; shader = edge(INK_DETAIL, TEXT_DETAIL) }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = edge(TEXT, DARK) }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f); color = EDGE }
    private val radius = dp(12f)
    private val padding = dp(padDp)
    private val rtl = TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(words, 0, words.length)
    private val detailText = detail?.let { if (rtl) "$it · " else " · $it" }
    private val detailWidth = detailText?.let(detailPaint::measureText) ?: 0f
    private val label = if (maxWidthDp <= 0f) words else TextUtils.ellipsize(words, TextPaint(labelPaint),
        dp(maxWidthDp) - 2 * padding - detailWidth, TextUtils.TruncateAt.END).toString()
    private val labelWidth = labelPaint.measureText(label)
    private val box = RectF()
    private var textY = 0f // the label's baseline, centring it
    // With animations off the fill still tells the time, in one-second steps.
    private val step = if (animationsOn()) 0L else 1_000L
    private val redraw = Runnable { invalidate() }

    /** False while playback is not running (paused or stalled): the fill holds and nothing is redrawn until it runs again. */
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
        contentDescription = listOfNotNull(words, detail).joinToString(", ")
    }

    // An exact width (stretched across a card) is taken as given; the label stays centred on it.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(
        if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec)
        else Math.ceil((labelWidth + detailWidth + 2 * padding).toDouble()).toInt(), dp(heightDp).toInt())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = dp(0.5f) // half the 1 dp edge
        box.set(inset, inset, w - inset, h - inset)
        textY = h / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2
    }

    override fun onDraw(canvas: Canvas) {
        val gone = full.ready().coerceIn(0f, 1f)
        val split = width * gone // the cream fills from the left as time passes
        // The shaders' edge sits at x = 0: move it to the split, and draw everything that far to the left.
        canvas.save()
        canvas.translate(split, 0f)
        canvas.drawRoundRect(box.left - split, box.top, box.right - split, box.bottom, radius, radius, fillPaint)
        val x = (width - labelWidth - detailWidth) / 2 - split
        canvas.drawText(label, if (rtl) x + detailWidth else x, textY, labelPaint)
        detailText?.let { canvas.drawText(it, if (rtl) x else x + labelWidth, textY, detailPaint) }
        canvas.restore()
        val ring = focusRing && isFocused
        edgePaint.color = if (ring) HomeStyle.WHITE else EDGE
        edgePaint.strokeWidth = dp(if (ring) 2f else 1f) // the outer half is past the view's edge: 1.5 dp shows, as the poster ring
        canvas.drawRoundRect(box, radius, radius, edgePaint)
        if (running && isShown && gone < 1f) {
            if (step == 0L) postInvalidateOnAnimation()
            else { removeCallbacks(redraw); postDelayed(redraw, step) }
        }
    }

    companion object {
        /** [filled] left of x = 0 and [empty] right of it, blended across the one pixel that the edge crosses. */
        private fun edge(filled: Int, empty: Int) = LinearGradient(-0.5f, 0f, 0.5f, 0f, filled, empty, Shader.TileMode.CLAMP)

        const val DARK = (BASE and 0xFFFFFF) or (0xEB shl 24) // the near-black at 92%, shown where the cream has not filled yet
        const val EDGE = 0xFFE9C99A.toInt()
        const val INK_DETAIL = (BASE and 0xFFFFFF) or (0xC7 shl 24) // "S1 E2" at 78%
        const val TEXT_DETAIL = (TEXT and 0xFFFFFF) or (0xC7 shl 24)
    }
}
