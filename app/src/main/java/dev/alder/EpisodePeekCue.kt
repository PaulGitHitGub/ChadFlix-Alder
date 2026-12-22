package dev.alder

import android.graphics.Path
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.text.TextUtils
import android.view.View

/** The physical Right button stays on the same arm when the label is laid out RTL. */
internal fun Screen.episodePeekHint() = text(R.string.peek_hint, Screen.SMALL, bold = true).onArt().apply {
    val cross = Path().apply {
        addRoundRect(2f, 6f, 16f, 12f, 1.3f, 1.3f, Path.Direction.CW)
        addRoundRect(6f, 2f, 12f, 16f, 1.3f, 1.3f, Path.Direction.CW)
    }
    val right = Path().apply { addRoundRect(11f, 6f, 16f, 12f, 1.3f, 1.3f, Path.Direction.CW) }
    val base = ShapeDrawable(PathShape(cross, 18f, 18f)).apply {
        paint.color = (Screen.TEXT and 0x00FFFFFF) or 0xB3000000.toInt()
        paint.setShadowLayer(resources.displayMetrics.density * 8, 0f, resources.displayMetrics.density, 0xCC000000.toInt())
    }
    val arm = ShapeDrawable(PathShape(right, 18f, 18f)).apply { paint.color = Screen.TEXT }
    val glyph = LayerDrawable(arrayOf(base, arm)).apply { setBounds(0, 0, dp(18), dp(18)) }
    // The guide keeps its navigation layout in Arabic. Put the glyph at the start of the Arabic label.
    if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) setCompoundDrawables(null, null, glyph, null)
    else setCompoundDrawablesRelative(glyph, null, null, null)
    compoundDrawablePadding = dp(7)
    // The episode chip's dark fill, so the words read over a pale still; the insets keep its 4 dp sides inside the padding.
    background = InsetDrawable(rounded(0xB0000000.toInt(), 4), dp(4), dp(8), dp(4), dp(8))
    setPadding(dp(8), dp(8), dp(8), dp(8)) // room for the two shadows
    includeFontPadding = false
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    gravity = android.view.Gravity.CENTER_VERTICAL
    setLayerType(View.LAYER_TYPE_SOFTWARE, null) // the glyph's non-text shadow also works on older TVs
}
