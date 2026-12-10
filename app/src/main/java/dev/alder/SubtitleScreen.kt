package dev.alder

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import kotlin.math.roundToInt

/** The subtitles' look from Settings, for the player's captions and Settings' small TV alike. */
internal fun subtitleStyle(context: Context) = CaptionStyleCompat(Settings.subtitleColor(context),
    if (Settings.subtitleBackground(context)) 0xB3000000.toInt() else Color.TRANSPARENT, Color.TRANSPARENT,
    CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Color.BLACK, null)

/** Subtitle Size as Media3's fraction of the picture's height. */
internal fun subtitleSizeFraction(context: Context) = SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * Settings.subtitleSize(context) / 100f

/**
 * Settings → Subtitles' small TV (A-709, owner option B): the sample in two lines ([twoLines]) on the profile screens' still, placed by the
 * player's own [captionPlace] for a 1080p TV (2 px a dp) and drawn at this frame's scale, so the text keeps its true share of the picture.
 * Black Bar shows a 2.39:1 film with its bars. Redrawn by [draw] when a value changes, never per frame; nothing in it takes focus.
 */
internal class SubtitleScreen(context: Context) : FrameLayout(context) {
    // The still, decoded once per Settings screen off the main thread ([still]) and shared: black until it's in.
    private val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val line = SubtitleView(context)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG) // Media3's painter's, for the two lines' height
    private val radius = 8 * resources.displayMetrics.density

    init {
        setBackgroundColor(Color.BLACK)
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        clipToOutline = true
        foreground = GradientDrawable().apply {
            cornerRadius = radius
            setStroke((resources.displayMetrics.density + 0.5f).toInt(), Screen.GLASS_EDGE)
        }
        addView(picture, LayoutParams(-1, -1, Gravity.CENTER_VERTICAL))
        addView(line, LayoutParams(-1, -1))
    }

    fun setPicture(still: android.graphics.Bitmap) = picture.setImageBitmap(still)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) post(::draw)
    }

    fun draw() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val position = Settings.subtitlePosition(context)
        val wide = position == "bar"
        val picH = if (wide) w / 2.39f else h.toFloat()
        (picture.layoutParams as LayoutParams).let { lp ->
            if (lp.height != picH.roundToInt()) { lp.height = picH.roundToInt(); picture.layoutParams = lp }
        }
        val fraction = subtitleSizeFraction(context)
        // Where the player puts them on a 1080p TV with the controls hidden.
        val tvPicH = if (wide) 1920 / 2.39f else 1080f
        paint.textSize = fraction * tvPicH
        val m = paint.fontMetricsInt
        val tvMargin = CAPTION_BAR_MARGIN * 2
        val place = captionPlace(position, false, 1080, ((1080 + tvPicH) / 2).roundToInt(), tvPicH.roundToInt(),
            (m.bottom - m.top) + (m.descent - m.ascent), tvMargin, CAPTION_MIN_BAR * 2)
        val cue = Cue.Builder().setText(twoLines(context.getString(R.string.appearance_sample)))
        line.setStyle(subtitleStyle(context))
        if (place.inBar) {
            val margin = (tvMargin * h / 1080f).roundToInt()
            line.setPadding(0, 0, 0, margin)
            line.setFractionalTextSize(fraction * picH / (h - margin))
            cue.setLine(place.fraction, Cue.LINE_TYPE_FRACTION).setLineAnchor(Cue.ANCHOR_TYPE_MIDDLE)
        } else {
            line.setPadding(0, 0, 0, 0)
            line.setFractionalTextSize(fraction * picH / h)
            val bottom = (h + picH) / 2 - place.fraction * picH
            line.setBottomPaddingFraction((h - bottom) / h)
        }
        line.setCues(listOf(cue.build()))
    }
}

/** The small TV's still at half size (836 x 470: enough for its 598 px), decoded off the main thread. */
internal fun decodeSubtitleStill(context: Context): android.graphics.Bitmap? = android.graphics.BitmapFactory.decodeResource(
    context.resources, R.drawable.onboarding_scene, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 })
