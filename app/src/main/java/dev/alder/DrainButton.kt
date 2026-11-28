package dev.alder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/**
 * ChadFlix: the player's Skip Intro and Next Episode buttons. The button's own cream fill is its timer: it fills
 * from the left over the dark base as time runs out ([remaining], 1 to 0), full when the time is up. The label is drawn twice and
 * clipped, black on the cream part and cream on the dark part, so it stays readable as the edge passes under it.
 * [detail] follows the label in a lighter weight ("S1 E2"); [play] puts a play triangle first.
 */
internal class DrainButton(
    context: Context,
    private val label: String,
    private val detail: String?,
    private val play: Boolean,
    private val bold: Typeface,
    private val medium: Typeface,
    /** The share of the timer left, read on every frame while the button shows. */
    private val remaining: () -> Float,
) : View(context) {
    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold; textSize = 15f * resources.displayMetrics.scaledDensity }
    private val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = labelPaint.textSize }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f); color = EDGE }
    private val radius = dp(12f)
    private val padding = dp(22f)
    private val gap = dp(9f)
    private val triangleW = dp(10.5f)
    private val triangleH = dp(11.5f)
    private val detailText = detail?.let { " · $it" }
    private val shape = Path()
    private val triangle = Path()
    private val box = RectF()

    init {
        isFocusable = true
        contentDescription = listOfNotNull(label, detail).joinToString(", ")
    }

    private fun contentWidth(): Float =
        (if (play) triangleW + gap else 0f) + labelPaint.measureText(label) + (detailText?.let { detailPaint.measureText(it) } ?: 0f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(Math.ceil((contentWidth() + 2 * padding).toDouble()).toInt(), dp(44f).toInt())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = edgePaint.strokeWidth / 2
        box.set(inset, inset, w - inset, h - inset)
        shape.reset()
        shape.addRoundRect(box, radius, radius, Path.Direction.CW)
    }

    override fun onDraw(canvas: Canvas) {
        val left = remaining().coerceIn(0f, 1f)
        val split = width * (1f - left) // the cream fills from the left as time passes
        canvas.save()
        canvas.clipPath(shape)
        fillPaint.color = BASE
        canvas.drawRect(split, 0f, width.toFloat(), height.toFloat(), fillPaint)
        fillPaint.color = CREAM
        canvas.drawRect(0f, 0f, split, height.toFloat(), fillPaint)
        // The label: black where the cream is, cream where it has drained.
        canvas.save(); canvas.clipRect(0f, 0f, split, height.toFloat()); drawContent(canvas, INK, INK_DETAIL); canvas.restore()
        canvas.save(); canvas.clipRect(split, 0f, width.toFloat(), height.toFloat()); drawContent(canvas, CREAM, CREAM_DETAIL); canvas.restore()
        canvas.restore()
        canvas.drawPath(shape, edgePaint)
        if (isShown && left > 0f) postInvalidateOnAnimation()
    }

    private fun drawContent(canvas: Canvas, color: Int, detailColor: Int) {
        var x = (width - contentWidth()) / 2
        val baseline = height / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2
        if (play) {
            val top = (height - triangleH) / 2
            triangle.reset()
            triangle.moveTo(x, top); triangle.lineTo(x + triangleW, top + triangleH / 2); triangle.lineTo(x, top + triangleH); triangle.close()
            fillPaint.color = color
            canvas.drawPath(triangle, fillPaint)
            x += triangleW + gap
        }
        labelPaint.color = color
        canvas.drawText(label, x, baseline, labelPaint)
        x += labelPaint.measureText(label)
        detailText?.let { detailPaint.color = detailColor; canvas.drawText(it, x, baseline, detailPaint) }
    }

    companion object {
        const val CREAM = 0xFFF3EEE6.toInt()
        const val BASE = 0xEB0E0B09.toInt() // near-black at 92%, shown as the cream drains
        const val EDGE = 0xFFE9C99A.toInt()
        const val INK = 0xFF0E0B09.toInt()
        const val INK_DETAIL = 0xC70E0B09.toInt() // "S1 E2" at 78%
        const val CREAM_DETAIL = 0xC7F3EEE6.toInt()
    }
}
