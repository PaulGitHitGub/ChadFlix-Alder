package dev.alder

import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.text.TextUtils
import android.view.View

/*
 * The hint has its dark label only when the plain words would be hard to read: under 4.5:1 against the bright part (95th
 * percentile) of the hidden still behind them. Which pixels of the still's 120 px blurred copy are that bright is worked out once
 * per picture, on the thread that decodes it ([peekStill]); the row then only counts them.
 */
private class Glare(val width: Int, val height: Int, val bright: BooleanArray)
private val glares = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Bitmap, Glare>())
private val linear = FloatArray(256) {
    val c = it / 255.0
    (if (c <= .04045) c / 12.92 else Math.pow((c + .055) / 1.055, 2.4)).toFloat()
}
private fun luminance(color: Int) =
    .2126f * linear[color shr 16 and 255] + .7152f * linear[color shr 8 and 255] + .0722f * linear[color and 255]
/** The brightest a picture can be for [Screen.TEXT] to keep 4.5:1 on it. */
private val plainLimit = (luminance(Screen.TEXT) + .05f) / 4.5f - .05f

/** Images' blurred look (its name, so the same cached copy), with the glare read while the picture is still in hand. */
internal val peekStill = Images.Look("blurred") { src -> Images.blurred.paint(src).also { glare(it) } }

private fun glare(picture: Bitmap): Glare? {
    glares[picture]?.let { return it }
    // The blurred copies are small software bitmaps already; anything else is read through a small software copy.
    val soft = if (picture.onGpu()) picture.copy(Bitmap.Config.ARGB_8888, false) ?: return null else picture
    val w = minOf(120, soft.width)
    val h = maxOf(1, w * soft.height / soft.width)
    val small = if (soft.width > w) Bitmap.createScaledBitmap(soft, w, h, true) else soft
    val pixels = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
    if (small !== picture) small.recycle()
    if (soft !== picture && soft !== small) soft.recycle()
    return Glare(w, h, BooleanArray(pixels.size) { luminance(pixels[it]) > plainLimit }).also { glares[picture] = it }
}

/** Whether [words], a box on a [width] x [height] frame showing [picture] cropped to fill it, needs the label. */
internal fun needsPeekLabel(picture: Bitmap, words: Rect, width: Int, height: Int): Boolean {
    val glare = glare(picture) ?: return true // unreadable: the label reads over anything
    val scale = maxOf(width / glare.width.toFloat(), height / glare.height.toFloat())
    val x = (width - glare.width * scale) / 2
    val y = (height - glare.height * scale) / 2
    val left = ((words.left - x) / scale).toInt().coerceIn(0, glare.width - 1)
    val top = ((words.top - y) / scale).toInt().coerceIn(0, glare.height - 1)
    val right = kotlin.math.ceil((words.right - x) / scale).toInt().coerceIn(left + 1, glare.width)
    val bottom = kotlin.math.ceil((words.bottom - y) / scale).toInt().coerceIn(top + 1, glare.height)
    var bright = 0
    for (row in top until bottom) for (column in left until right) if (glare.bright[row * glare.width + column]) bright++
    return bright * 20 > (right - left) * (bottom - top)
}

/** The physical Right button stays on the same arm when the label is laid out RTL. */
internal fun Screen.episodePeekHint() = text(R.string.peek_hint, Screen.SMALL, bold = true).apply {
    val cross = Path().apply {
        addRoundRect(2f, 6f, 16f, 12f, 1.3f, 1.3f, Path.Direction.CW)
        addRoundRect(6f, 2f, 12f, 16f, 1.3f, 1.3f, Path.Direction.CW)
    }
    val right = Path().apply { addRoundRect(11f, 6f, 16f, 12f, 1.3f, 1.3f, Path.Direction.CW) }
    val base = ShapeDrawable(PathShape(cross, 18f, 18f)).apply {
        paint.color = (Screen.TEXT and 0x00FFFFFF) or 0xB3000000.toInt()
    }
    val arm = ShapeDrawable(PathShape(right, 18f, 18f)).apply { paint.color = Screen.TEXT }
    val glyph = LayerDrawable(arrayOf(base, arm)).apply { setBounds(0, 0, dp(18), dp(18)) }
    // The guide keeps its navigation layout in Arabic. Put the glyph at the start of the Arabic label.
    if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) setCompoundDrawables(null, null, glyph, null)
    else setCompoundDrawablesRelative(glyph, null, null, null)
    compoundDrawablePadding = dp(7)
    // The label is the episode chip's dark fill, clear until the still asks for it ([needsPeekLabel]); its insets keep the 4 dp
    // sides inside the padding, which is set after it, so the words stay put either way.
    background = InsetDrawable(rounded(0xB0000000.toInt(), 4), dp(4), dp(8), dp(4), dp(8)).apply { alpha = 0 }
    setPadding(dp(8), dp(8), dp(8), dp(8))
    includeFontPadding = false
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    gravity = android.view.Gravity.CENTER_VERTICAL
}
