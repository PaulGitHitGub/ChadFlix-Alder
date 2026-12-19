package dev.alder

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

private val titleShadeColors = intArrayOf(0xE6000000.toInt(), 0x66000000, Color.TRANSPARENT)
// One corner shade per card size, shared by every card: a shader is immutable once built and safe across paints.
private val cornerShades = HashMap<Long, Shader>()
private fun cornerShade(radius: Int, height: Int) = cornerShades.getOrPut(radius.toLong() shl 32 or height.toLong()) {
    RadialGradient(radius.toFloat(), 0f, radius.toFloat(), titleShadeColors, floatArrayOf(0.25f, 0.55f, 0.80f), Shader.TileMode.CLAMP).apply {
        setLocalMatrix(Matrix().apply { setScale(1f, height.toFloat() / radius) })
    }
}

/**
 * ChadFlix: the corner time ("1h 25m Left", "Watched", "In Cinemas") at the top right of a picture [radius] tall (the box is
 * that wide, the shared radial shade across it), [heightDp] tall, its lines [lineWidth] wide; hidden until shown. A poster
 * card's ([MediaCardView]) and an episode's still in More Episodes.
 */
internal fun Screen.cornerTime(radius: Int, lineWidth: Int, heightDp: Int, showEnd: Boolean): LinearLayout {
    val height = dp(heightDp)
    val inset = dp(8)
    // Fading pushes alpha into the shade and lettering draws instead of a layer of this 248 dp corner each frame.
    // The lettering over the shade blends a little lighter only mid-fade, as the card face itself does.
    return object : LinearLayout(this) { override fun hasOverlappingRendering() = false }.apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.TOP or Gravity.RIGHT
        background = ShapeDrawable().apply { paint.shader = cornerShade(radius, height) }
        setPadding(inset, inset, inset, 0)
        // Each line's 8 dp text shadow reaches past its own box (TextView widens its clip for it). Clipped to the box, it
        // showed as a faint hard-edged rectangle on pale art (label gate step 5, A). The corner, its 8 dp inset too, holds it.
        clipChildren = false
        clipToPadding = false
        visibility = View.INVISIBLE
        // Fixed lines, words at the end: a new time or minute then redraws without a layout.
        fun line(sp: Float, color: Int) = footText(sp, true, color).apply { gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL }
        addView(line(Screen.SMALL, HomeStyle.WHITE), lineWidth, posterCaptionLineHeight)
        if (showEnd) addView(line(Screen.SMALL, Screen.TUNGSTEN).apply { fontFeatureSettings = "tnum" }, lineWidth, posterCaptionLineHeight)
    }
}

/** ChadFlix: a corner's first line ([cornerTime]): [words] on two balanced lines when one is too short ([wrap]; never cut), else one. */
internal fun Screen.cornerWords(first: TextView, words: String?, wrap: Boolean = true) {
    val lines = if (wrap && words != null && first.paint.measureText(words) > first.layoutParams.width) 2 else 1
    if (lines == 2) { first.setSingleLine(false); first.maxLines = 2; first.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED }
    else first.setSingleLine()
    first.text = words
    first.layoutParams = first.layoutParams.apply { height = lines * posterCaptionLineHeight }
}

internal fun cardLook(label: String?) = if (label == null) Images.CardLook.COLOUR else Images.CardLook.GREY

internal val Screen.posterCaptionLineHeight get() =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics).toInt()

internal fun cardConfirm(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
    code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_SPACE

internal fun heldCardConfirm(code: Int, action: Int, heldMs: Long, timeoutMs: Int, repeatCount: Int = 0): Boolean =
    cardConfirm(code) && (action == KeyEvent.ACTION_UP || action == KeyEvent.ACTION_DOWN && repeatCount > 0) &&
        heldMs >= timeoutMs

/** A busy UI thread can deliver key-up before View's queued long-click callback. [timer] false: only the key itself held
 *  (repeating, or released after the long-press time) opens it, never View's timer, which quick taps could set off (A-706). */
internal fun View.onCardHold(timer: Boolean = true, action: () -> Unit) {
    var downCode = KeyEvent.KEYCODE_UNKNOWN
    var downAt = 0L
    var handled = false
    fun hold(): Boolean {
        handled = true
        isPressed = false
        action()
        return true
    }
    if (timer) setOnLongClickListener { hold() }
    setOnKeyListener { _, code, event ->
        if (!cardConfirm(code)) return@setOnKeyListener false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            downCode = code
            downAt = event.eventTime
            handled = false
            return@setOnKeyListener false
        }
        if (downCode != code) return@setOnKeyListener false
        if (event.action == KeyEvent.ACTION_UP) downCode = KeyEvent.KEYCODE_UNKNOWN
        if (!handled && !event.isCanceled && heldCardConfirm(code, event.action,
                event.eventTime - downAt, ViewConfiguration.getLongPressTimeout(), event.repeatCount)) {
            cancelLongPress()
            if (timer) performLongClick() else hold()
        } else handled
    }
}

internal fun pickCardImageUrl(
    live: Boolean,
    wide: Boolean,
    settled: Boolean,
    posterUrl: String?,
    artUrl: String?,
): String? = when {
    live -> posterUrl ?: artUrl
    wide -> artUrl ?: posterUrl?.takeIf { settled }
    else -> posterUrl ?: artUrl
}

internal fun needsCardMeta(
    live: Boolean,
    wide: Boolean,
    posterUrl: String?,
    artUrl: String?,
): Boolean = (posterUrl == null && artUrl == null) || (!live && wide && artUrl == null)

internal fun cardNeedsTitle(live: Boolean, wide: Boolean, loadedUrl: String?, posterUrl: String?): Boolean =
    loadedUrl == null || (!live && (wide || loadedUrl != posterUrl))

internal fun isLogoImage(
    hasAlpha: Boolean,
    bitmapWidth: Int,
    bitmapHeight: Int,
    cardWidthPx: Int,
    cardHeightPx: Int,
): Boolean {
    if (hasAlpha) return true
    if (bitmapHeight <= 0 || cardHeightPx <= 0) return false
    val shape = bitmapWidth / bitmapHeight.toFloat()
    val target = cardWidthPx / cardHeightPx.toFloat()
    return abs(shape - target) > 0.25f
}

internal fun railTargetScroll(index: Int, stepPx: Int, stripWidthPx: Int, scrollerWidthPx: Int): Int =
    minOf(index * stepPx, (stripWidthPx - scrollerWidthPx).coerceAtLeast(0))

internal fun isCardVisibleInRail(
    isFocused: Boolean,
    cardLeftPx: Int,
    cardRightPx: Int,
    scrollXPx: Int,
    scrollerWidthPx: Int,
    paddingStartPx: Int,
    cullLeft: Boolean,
): Boolean = !cullLeft || isFocused || (cardRightPx - scrollXPx > paddingStartPx && cardLeftPx - scrollXPx < scrollerWidthPx)

// ChadFlix: a watched film says "Watched" in the corner ([CinemaOnly.mark]); the badge is a show's new episodes only.
internal fun cardBadgeLabel(newEpisodes: Int): String? = if (newEpisodes > 0) "+$newEpisodes" else null

/**
 * Shared media card across Home, Movies, Shows, My Lists, Discover, Details, Search, and Live TV.
 */
internal class MediaCardView(
    private val screen: Screen,
    val titleName: String,
    var posterUrl: String?,
    var artUrl: String? = null,
    val widthPx: Int = screen.dp(Screen.POSTER_W),
    val heightPx: Int = screen.dp(Screen.POSTER_H),
    val wide: Boolean = false,
    val grid: Boolean = false,
    val dimAlpha: Float = Screen.CARD_DIM,
    progress: Float = 0f,
    private var finished: Boolean = false,
    newEpisodes: Int = 0,
    val live: Boolean = false,
    var settled: Boolean = true,
    val fadeIn: Boolean = true,
    val retryOnFailure: Boolean = false,
    val liftShadow: Boolean = true,
    private val home: Boolean = false, // ChadFlix home rows: HomeStyle's poster and white focus border, no growth
    private val wideW: Int = 0, // ChadFlix: focused, a home card widens to this (16:9 at the poster's height); 0 stays a poster
    val continueRow: Boolean = false,
    private val nameYear: String? = null, // A-903: under the name on a card with no poster, so two "Duheri" differ
    private val radius: Float = HomeStyle.CARD_RADIUS, // dp; the Calendar's agenda rounds its posters 5
) : FrameLayout(screen) {

    var onImageFailed: (() -> Unit)? = null
    var posterFallback: String? = null
    var posterBackup: String? = null // ChadFlix: MetaHub's poster, after [posterFallback] and before the art
    var payload: Any? = null
    var onRequestMeta: (() -> Unit)? = null
    var wantsMeta = false // ChadFlix: asks for its details on [load] even with its pictures in (a waiting show's corner)

    private val insetDp = if (wide) 14 else 12

    // Fading, a card that may overlap itself is drawn into a layer of its own first: an extra pass for every
    // card fading in or out. Fading each part on its own looks the same over 150 ms.
    override fun hasOverlappingRendering() = false

    private val image = ImageView(screen).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val face = object : FrameLayout(screen) { override fun hasOverlappingRendering() = false }.apply { alpha = 0f }
    // Darkens the cards beside the focused one. A shade, not transparency: a see-through card would let the
    // art behind it show through and look like it was floating on the poster.
    private val shade = object : View(screen) {
        // Only the black background draws. Its alpha can be applied directly, even for the rounded Home shade.
        override fun hasOverlappingRendering() = false
    }.apply { setBackgroundColor(Color.BLACK); alpha = 0f }
    private val ring = if (home) HomeStyle.ring(screen, radius) else null
    private var bar: View? = null // ChadFlix: Continue Watching's red bar along the card's foot
    val hasBar: Boolean get() = bar != null
    /** ChadFlix: the title's logo, shown at the foot of the widened card ([expand]). */
    var logoUrl: String? = null
    private var shownWide = false // ChadFlix: the picture showing was decoded at the widened size
    private var posterWhileWide: Images.HeldPoster? = null
    private var wantWide = false // focused: widen as soon as there's a backdrop to show
    private val expanded get() = wantWide && artUrl != null
    /** How much wider than a poster this card is about to be (its row scrolls for that). */
    val widensBy: Int get() = if (expanded) wideW - widthPx else 0
    private var widthAnim: ValueAnimator? = null
    private val logoMade: Lazy<ImageView> = lazy {
        // Sized to each trimmed logo as it arrives, before it shows (see load), so the ink sits flush in the corner and
        // a reused card never shows the last title's box.
        ImageView(screen).apply {
            scaleType = ImageView.ScaleType.FIT_START
            visibility = View.GONE
        }.also { face.addView(it, if (veilMade.isInitialized()) face.indexOfChild(veil) else -1, // under an "In Cinemas" veil
            LayoutParams(0, 0, Gravity.BOTTOM or Gravity.START).apply { setMargins(screen.dp(14), 0, 0, screen.dp(14)) }) }
    }
    private val logoView by logoMade
    private fun clearLogo() {
        if (logoMade.isInitialized()) logoView.run { visibility = View.GONE; tag = null; setImageDrawable(null) }
    }

    var leftLabel: String? = null // ChadFlix: Continue Watching's time left ("1h 56m Left")
        private set
    private var fullTimeLabel: String? = null // full count and time for the widened card
    private var timeBound = false
    private var leftMs = 0L // and in ms, for the widened card's "Ends at"

    private fun footSpot(w: Int, last: TextView) = LayoutParams(w, -2, Gravity.BOTTOM or Gravity.START).apply {
        setMargins(screen.dp(8), 0, 0, screen.dp(14) - last.paint.fontMetricsInt.descent)
    }
    // Continue Watching's "3 New" pill on the poster (its time left shows only on the widened card).
    private val countMade = lazy {
        val inset = screen.dp(6)
        screen.footText(Screen.SMALL, true, Screen.TEXT).apply {
            if (android.os.Build.VERSION.SDK_INT >= 24) forceHasOverlappingRendering(false)
            maxWidth = widthPx - 2 * inset
            setShadowLayer(0f, 0f, 0f, 0)
            gravity = Gravity.CENTER
            background = HomeStyle.pill(0xC70E0C0A.toInt()).apply { setStroke(screen.dp(1), Screen.GLASS_EDGE) }
            setPaddingRelative(screen.dp(9), 0, screen.dp(9), 0)
        }.also { face.addView(it, LayoutParams(-2, screen.dp(22), Gravity.TOP or Gravity.END).apply {
            setMargins(inset, inset, inset, 0)
        }) }
    }
    private val countView by countMade
    // ChadFlix: the widened card's "1h 56m Left" (SemiBold 14) over "Ends at 10:36 PM" (Medium 12, TEXT_2), right on the
    // bar and clear of the logo. As wide as the widened card, so the widening never re-measures it.
    private val wideMade = lazy {
        // Each line as wide as the stack, its words at its end: a new minute's text then needs no layout.
        val ends = screen.footText(Screen.SMALL, false, Screen.TEXT_2).apply { gravity = Gravity.END }
        object : LinearLayout(screen) { override fun hasOverlappingRendering() = false }.apply { // fades with a trailer: no layer
            orientation = LinearLayout.VERTICAL
            visibility = View.INVISIBLE
            clipChildren = false
            addView(screen.footText(14f, true, Screen.TEXT).apply { gravity = Gravity.END; text = fullTimeLabel })
            addView(ends)
        }.also { face.addView(it, footSpot(wideW - screen.dp(16), ends)) }
    }
    private val wideTime by wideMade
    // Stretch the shared radial fade across the bright corner. Built only when this card first shows a time.
    private fun cornerTime(heightDp: Int, showEnd: Boolean): LinearLayout =
        screen.cornerTime(heightPx, widthPx - screen.dp(16), heightDp, showEnd).also {
            face.addView(it, LayoutParams(heightPx, screen.dp(heightDp), Gravity.TOP or Gravity.RIGHT))
        }
    private val leftMade = lazy { cornerTime(64, showEnd = false) }
    private val leftView by leftMade
    private val timeStackMade = lazy { cornerTime(88, showEnd = true) }
    private val timeStack by timeStackMade
    private val linesView by lazy { cornerTime(88, showEnd = true) } // [cornerLines]
    private val endsTick = Runnable { stampEnds() }

    /** The title [CinemaOnly.mark] looks up again when watch state changes. */
    var cinemaId: String? = null
    var cinemaType = "movie"
    private var cinemaLabel: String? = null // "In Cinemas" while marked ([markCinema])
    private var cinemaDate: String? = null // "Streaming in 5 Days" or "Streaming 12 Jan", on the widened card
    private var cinemaBright = false // a playable film's label: "In Theaters" over "Stream Available" ([cornerLines]), in colour, no veil
    // Over the picture (and the logo), under the corner, the title, pills and ring: CARD_DIM at rest, GRID_DIM focused.
    private val veilMade: Lazy<View> = lazy {
        object : View(screen) { override fun hasOverlappingRendering() = false }.apply { setBackgroundColor(Color.BLACK) }
            .also { face.addView(it, face.indexOfChild(if (logoMade.isInitialized()) logoView else image) + 1, LayoutParams(-1, -1)) }
    }
    private val veil by veilMade
    private val veilAlpha get() = (if (isFocused) Screen.GRID_DIM else Screen.CARD_DIM) * previewArtAlpha
    /** What [CinemaOnly.mark] last put on this card ([markOf]), and the countdown day or date it formatted the line for ([streamingKey]): nothing changed formats nothing. */
    var markWord: Int? = null
    var cinemaDay = CinemaOnly.NO_DAY
    private var notifyWaiting = false
    private val dimmed get() = cinemaLabel != null && !cinemaBright || notifyWaiting
    val look get() = if (notifyWaiting) Images.CardLook.GREY else cardLook(cinemaLabel?.takeUnless { cinemaBright })
    /**
     * Finished as this card knows it: where the tick stood (a grid card, or one whose watch state is bound, [updateWatchState]),
     * so a film finished from a watchlist grid says "Watched" at once.
     */
    private var tickable = grid
    val finishedHere get() = finished && tickable

    /**
     * ChadFlix: a film still only in cinemas, or a watched title ([CinemaOnly.mark]): its picture and logo in black and white under a
     * black veil, and [label] ("In Cinemas", "Watched") in the corner time's own view ("1h 25m Left"). The widened card
     * crossfades it to the two-line corner with [date] under it, when there is one. A trailer plays in colour: the veil and
     * words fade out with the picture ([previewArtAlpha]). [fade]: a new mark on a card showing its picture eases in over
     * [Screen.FOCUS_MS], as focus does. null clears it all. [bright]: a playable film in theaters (owner's option 2, 2026-12-18):
     * "In Theaters" over "Stream Available" in tungsten, two fixed lines in the corner's two-line stack, the picture in colour.
     */
    fun markCinema(label: String?, date: String?, fade: Boolean = false, bright: Boolean = false) {
        if (label == cinemaLabel && date == cinemaDate && bright == cinemaBright) return
        val easeIn = fade && cinemaLabel == null && label != null && isShown && face.alpha == 1f && animationsOn()
        val changeLook = dimmed != (label != null && !bright)
        val wasBright = cinemaBright
        cinemaLabel = label
        cinemaDate = date
        cinemaBright = bright
        // Reissue even an unfinished load. A late colour poster or logo must never cover a grey one (or vice versa).
        if (changeLook) shownUrl?.let {
            if (logoMade.isInitialized()) logoView.tag = null
            loadUrl(it, retry = retryOnFailure, rebind = image.drawable != null || previewArtAlpha != 1f)
        }
        if (dimmed) veil.run { animate().cancel(); visibility = View.VISIBLE; alpha = veilAlpha }
        else if (veilMade.isInitialized()) veil.run { animate().cancel(); visibility = View.GONE }
        if (leftMade.isInitialized()) leftView.animate().cancel()
        if (bright) brightLines()
        else {
            if (wasBright) linesView.run { animate().cancel(); visibility = View.INVISIBLE; for (i in 0..1) (getChildAt(i) as TextView).textSize = Screen.SMALL }
            if (label != null || leftMade.isInitialized()) cinemaLines(leftView, label, null)
        }
        if ((label != null && date != null && wideW > 0) || timeStackMade.isInitialized()) cinemaLines(timeStack, label, date)
        describeProgress()
        placeTime()
        if (easeIn) for (view in if (bright) listOf(linesView) else listOf(veil, leftView)) view.run {
            val to = alpha
            alpha = 0f
            animate().alpha(to).setDuration(Screen.FOCUS_MS).start()
        }
    }

    /**
     * The playable label's two lines ([markCinema], bright): each one line, its words at the end, shrunk to fit at a larger
     * text size (Home too), as Large lists fit "In Theaters Only". Only when the mark changes.
     */
    private fun brightLines() {
        cornerLines(screen.getString(R.string.notify_in_theaters), screen.getString(R.string.stream_available))
        for (i in 0..1) (linesView.getChildAt(i) as TextView).run {
            textSize = Screen.SMALL
            val needed = paint.measureText(text.toString())
            if (needed > layoutParams.width) setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * layoutParams.width / needed * 0.98f)
        }
    }

    // The label in a corner's first line, on two lines when one is too short (never cut). With its date under it: one block
    // as wide as the longer line (at most the corner's old line), the lines centred on each other, pinned at the corner,
    // and the shade as wide as the block and 56 dp. Measured only here, when the words change ([markCinema]). Without a
    // label, the time's own single lines and shade again.
    private fun cinemaLines(corner: LinearLayout, label: String?, date: String?) {
        val first = corner.getChildAt(0) as TextView
        val second = corner.getChildAt(1) as? TextView
        // Lists keep nine columns at Large. Fit the best two-line break ("Uniquement / au cinéma")
        // only if needed, as fitName does for long words. Restore the normal size for Watched.
        if (screen is ExploreScreen && screen.largeText) {
            first.textSize = Screen.SMALL
            if (label != null && markWord == R.string.in_cinemas) {
                val line = first.layoutParams.width
                var needed = first.paint.measureText(label)
                for (i in label.indices) if (label[i] == ' ') needed = minOf(needed,
                    maxOf(first.paint.measureText(label, 0, i), first.paint.measureText(label, i + 1, label.length)))
                if (needed > line) first.setTextSize(TypedValue.COMPLEX_UNIT_PX, first.textSize * line / needed * 0.98f)
            }
        }
        if (second != null) {
            val block = if (label != null && date != null) minOf(heightPx - screen.dp(16),
                kotlin.math.ceil(maxOf(first.paint.measureText(label), second.paint.measureText(date))).toInt()) else -1
            val across = if (block > 0) Gravity.CENTER_HORIZONTAL else Gravity.RIGHT
            first.gravity = across or Gravity.CENTER_VERTICAL
            second.gravity = across or Gravity.CENTER_VERTICAL
            first.layoutParams.width = if (block > 0) block else widthPx - screen.dp(16)
            second.layoutParams = second.layoutParams.apply { width = if (block > 0) block else (if (label != null) heightPx else widthPx) - screen.dp(16) }
            val radius = if (block > 0) block + screen.dp(56) else heightPx
            if (corner.layoutParams.width != radius) {
                corner.layoutParams = corner.layoutParams.apply { width = radius }
                (corner.background as ShapeDrawable).paint.shader = cornerShade(radius, corner.layoutParams.height)
                corner.invalidate()
            }
        }
        screen.cornerWords(first, label)
        second?.text = date
        if (label != null) second?.visibility = View.VISIBLE
    }

    var factsClock: ((Long) -> Long)? = null
        set(value) {
            if (field === value) return
            field = value
            stampEnds()
        }

    val resizing get() = widthAnim?.isRunning == true
    val fullyWidened get() = expanded && width == wideW && !resizing
    val posterRequest get() = image.tag as? ImageVariant
    private val loadedUrl get() = (image.tag as? ImageVariant)?.url
    val hasBackdrop get() = !holdingPicture && face.alpha == 1f && shownWide && loadedUrl == artUrl && image.drawable != null
    val displayedBitmap get() = (image.drawable as? BitmapDrawable)?.bitmap
    private var holdingPicture = false

    private fun dropHeldPicture() {
        holdingPicture = false
        image.setImageDrawable(null)
        nameView.visibility = View.VISIBLE
    }
    private var timeWideFraction = 0f
    var previewArtAlpha = 1f
        set(value) {
            field = value
            image.alpha = value
            if (dimmed) { veil.animate().cancel(); veil.alpha = veilAlpha }
            if (cinemaLabel != null) setTimeFraction(timeWideFraction)
            updatePreviewTitleAlpha()
        }

    var ratingBadge: View? = null
        set(value) {
            field = value
            if (previewArtAlpha != 1f) updatePreviewTitleAlpha()
        }

    private var hasFriendBadge = false
    var previewRatingAlpha = 1f
        set(value) {
            field = value
            ratingBadge?.alpha = value
            if (hasFriendBadge) badgeView?.alpha = value
            updatePreviewShade()
        }

    private fun updatePreviewShade() {
        if (titleShadeMade.isInitialized()) titleShade.alpha =
            if (ratingBadge != null) maxOf(previewRatingAlpha, previewArtAlpha) else previewArtAlpha
    }

    private fun updatePreviewTitleAlpha() {
        if (logoMade.isInitialized()) logoView.alpha = previewArtAlpha
        if (wideMade.isInitialized()) wideTime.alpha = previewArtAlpha * timeWideFraction // the time left goes and comes with the logo
        if (nameMade.isInitialized()) nameView.alpha = previewArtAlpha
        updatePreviewShade()
    }

    var onPreviewData: (() -> Unit)? = null // only while the focused preview awaits its backdrop or metadata

    fun attachPreview(surface: android.view.TextureView) {
        image.animate().cancel()
        image.alpha = 1f
        // The decoder buffer keeps its settled size while the covered card shrinks.
        face.addView(surface, 0, LayoutParams(face.width, face.height))
    }

    private val hasProgress = !grid && progress > 0f

    private val titleShadeMade = lazy {
        object : View(screen) { override fun hasOverlappingRendering() = false }.apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                titleShadeColors,
            )
        }.also { face.addView(it, face.indexOfChild(image) + 1, LayoutParams(-1, heightPx * 6 / 10, Gravity.BOTTOM)) }
    }
    private val titleShade by titleShadeMade

    // Keep the title on backdrop substitutes: cropped art may have no lettering.
    private val nameMade = lazy {
        screen.text(titleName, if (wide) Screen.BODY else Screen.SMALL, bold = true, color = if (home) HomeStyle.WHITE else Screen.TEXT).apply {
            maxLines = if (wide) 1 else if (nameYear != null) 3 else 2
            ellipsize = TextUtils.TruncateAt.END
            if (!wide && nameYear != null) text = withYear(titleName) // drawn with its year from the first frame
            if (live) gravity = Gravity.CENTER
            if (!wide) {
                hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE // words only, never "Sever-ance"
                breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE // as [twoLines] measures it, so the year's line is never pushed off (A-903)
                namePx = textSize
                // Grids and other cards settle once at their width; a widening home card was fitted for where it ends ([widen]).
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if (!resizing) fitName(v.width - v.paddingLeft - v.paddingRight) }
            }
        }.also {
            face.addView(it, LayoutParams(
                if (live) -2 else -1,
                -2,
                if (live) Gravity.CENTER else Gravity.BOTTOM or Gravity.START,
            ).apply {
                if (live) setMargins(screen.dp(8), screen.dp(8), screen.dp(8), screen.dp(8))
                else setMargins(screen.dp(insetDp), 0, screen.dp(insetDp), screen.dp(if (leftLabel != null) 30 else if (hasProgress) 22 else 12))
            })
        }
    }
    private val nameView by nameMade

    private var namePx = 0f // the name's own size, before any shrink ([fitName])
    private var widestPx = -1f // its widest word at [namePx]; -1 until measured
    private var fittedLine = -1

    private fun sizeName(sp: Float) {
        nameView.textSize = sp
        if (nameView.textSize != namePx) { namePx = nameView.textSize; widestPx = -1f }
        fittedLine = -1 // a shrunk name is its own size again: fitted anew
    }

    /**
     * ChadFlix: the name breaks between words only. Its widest word is measured once per size; a width it fits does
     * nothing more. At Large text a word wider than the line ("Processing" on a poster) shrinks the name a little (to
     * 0.8) so it stays whole, as the title page's cast names do; only a word still too wide ends in "…" on its own line.
     */
    private fun fitName(line: Int) {
        if (wide || line <= 0 || line == fittedLine) return
        fittedLine = line
        val v = nameView
        if (widestPx < 0f) {
            if (v.textSize != namePx) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, namePx)
            widestPx = titleName.split(' ').maxOf { v.paint.measureText(it) }
        }
        val size = if (widestPx <= line || !screen.largeText) namePx else maxOf(namePx * 0.8f, namePx * line / widestPx * 0.98f)
        if (v.textSize != size) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        val fit = if (widestPx * size / namePx <= line) titleName else titleName.split(' ').joinToString(" ") {
            if (v.paint.measureText(it) <= line) it else TextUtils.ellipsize(it, v.paint, line.toFloat(), TextUtils.TruncateAt.END)
        }
        val shown = if (nameYear == null) fit else withYear(twoLines(fit, line))
        if (!TextUtils.equals(shown, v.text)) v.text = shown
    }

    /** A-903: the name, then its year in grey on the line under it. */
    private fun withYear(name: CharSequence) = android.text.SpannableStringBuilder(name).append('\n')
        .append(nameYear, android.text.style.ForegroundColorSpan(Screen.TEXT_2), 0)

    /** The name cut between words to two lines at [line] px, so the year always has the third. */
    private fun twoLines(name: String, line: Int): String {
        val laid = android.text.StaticLayout.Builder.obtain(name, 0, name.length, nameView.paint, line)
            .setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE).build()
        if (laid.lineCount <= 2) return name
        var end = laid.getLineEnd(1)
        while (end > 0 && name[end - 1].isWhitespace()) end--
        return wordCut(name, end - 1) // the second line's last word gives way to the "…"
    }

    private var shownUrl: String? = null
    private var wanted = false
    private var showing: Boolean? = null
    private var onFocusHandler: ((Boolean) -> Unit)? = null
    private var badgeView: TextView? = null
    private var shownNewEpisodes = newEpisodes
    private var shownProgress = progress

    init {
        setBackgroundColor(if (grid || !wide) Screen.CARD_PLACEHOLDER else Screen.BASE)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, radius * screen.resources.displayMetrics.density)
        }
        clipToOutline = true
        if (home) HomeStyle.posterCard(this, face, shade, radius)

        face.addView(image, LayoutParams(-1, -1))
        if (wide && !live) titleShade.visibility = View.VISIBLE
        if (wide && !live) nameView.visibility = View.VISIBLE

        addView(face, LayoutParams(-1, -1))
        if (hasProgress && !home) {
            addView(screen.progressBar(progress), LayoutParams(-1, screen.dp(3), Gravity.BOTTOM).apply {
                setMargins(screen.dp(insetDp), 0, screen.dp(insetDp), screen.dp(10))
            })
        }
        setProgress(progress)
        if (!continueRow) renderBadge()
        addView(shade, LayoutParams(-1, -1))
        ring?.let { // ChadFlix: the border sits just outside the card, so the card lets it draw there
            clipChildren = false
            val m = -HomeStyle.ringOut(screen)
            addView(it, LayoutParams(-1, -1).apply { setMargins(m, m, m, m) })
        }

        isFocusable = true
        describeProgress()
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        face.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setOnFocusChangeListener { _, has ->
            if (has && holdingPicture) dropHeldPicture() // never offer the previous film as the selection
            if (ring != null) ring.visibility = if (has) View.VISIBLE else View.INVISIBLE
            else screen.run { lift(has, if (grid) Screen.GRID_GROW else Screen.CARD_GROW, shadow = liftShadow) }
            onFocusHandler?.invoke(has)
            // A verdict that came while the remote was here marks the card as it leaves ([CinemaOnly.remark] skipped it).
            if (!has) cinemaId?.let { CinemaOnly.mark(this, cinemaType, it, fade = true) }
            if (dimmed) veil.animate().alpha(veilAlpha).setDuration(Screen.FOCUS_MS).start() // as [dim] does
            if (timeBound && !expanded) placeTime()
        }
    }

    private fun describeProgress() {
        contentDescription = listOfNotNull(
            titleName, cinemaLabel, if (finished) screen.getString(R.string.card_watched) else null,
            if (shownProgress > 0f && !finished) screen.getString(R.string.card_progress, (shownProgress.coerceIn(0f, 1f) * 100).toInt()) else null,
            if (live) screen.getString(R.string.player_live) else null,
        ).distinct().joinToString(", ") // "Watched" once, from the mark or the library
    }

    fun updateWatchState(progress: Float, watched: Boolean) {
        tickable = true
        if (progress == shownProgress && finished == watched) return
        if (progress != shownProgress) setProgress(progress)
        shownProgress = progress
        finished = watched
        describeProgress()
    }

    /** ChadFlix: Continue Watching's red bar along the foot of a home card, replaced when the progress becomes known. */
    fun setProgress(progress: Float) {
        if (!home) return
        bar?.let(face::removeView)
        bar = if (progress <= 0f) null else HomeStyle.bar(screen, progress).also {
            // Inside the rounded corners, as ChadFlix on Kodi has it, so even a little progress shows on the widened card too.
            face.addView(it, LayoutParams(-1, screen.dp(4), Gravity.BOTTOM).apply { setMargins(screen.dp(8), 0, screen.dp(8), screen.dp(6)) })
        }
    }

    /** ChadFlix: Continue Watching's time left ([label], from the strings) and its length in ms, for the widened card. */
    fun setTimeLeft(label: String?, ms: Long) {
        if (timeBound && label == leftLabel && ms == leftMs) return
        timeBound = true
        leftLabel = label
        leftMs = ms
        if (continueRow && leftLabel != null) {
            face.clipChildren = false // allow the widened stack's shadow to reach the rounded card clip
            // Keep the existing stand-in name baseline on the widened card.
            if (nameMade.isInitialized()) (nameView.layoutParams as MarginLayoutParams).let { if (it.bottomMargin < screen.dp(30)) { it.bottomMargin = screen.dp(30); nameView.layoutParams = it } }
        }
        if (continueRow) bindTab()
        placeTime()
    }

    /** ChadFlix: the count and time on the widened card; just the count on the poster. */
    private fun bindTab() {
        val time = leftLabel
        val count = if (shownNewEpisodes > 0) screen.getString(R.string.lbx_new_count, shownNewEpisodes) else null
        fullTimeLabel = if (count != null && time != null) "$count · $time" else time
        if (wideMade.isInitialized()) (wideTime.getChildAt(0) as TextView).let {
            if (!TextUtils.equals(it.text, fullTimeLabel.orEmpty())) it.text = fullTimeLabel
        }
        if (count != null && !TextUtils.equals(countView.text, count)) countView.text = count
    }

    // Continue Watching's poster corner holds only a positive "N New" count, never the time, so a held scroll builds nothing.
    private val showsPosterTime get() = !continueRow && cinemaLabel == null && isFocused && !expanded && leftLabel != null && leftMs > 0

    /** Bind the focused poster on focus or metadata changes, outside the width animation. */
    private fun placeTime() {
        if (cinemaLabel != null) return setTimeFraction(timeWideFraction) // the label wins over a time left
        if (expanded && leftLabel != null) wideTime
        if (showsPosterTime) {
            val first = timeStack.getChildAt(0) as TextView
            if (!TextUtils.equals(first.text, leftLabel)) first.text = leftLabel
            if (timeStack.visibility != View.VISIBLE) {
                timeStack.visibility = View.VISIBLE
                timeStack.alpha = 0f
                timeStack.animate().alpha(1f).setDuration(Screen.FOCUS_MS).start()
            }
        } else if (timeStackMade.isInitialized()) {
            timeStack.animate().cancel()
            timeStack.visibility = View.INVISIBLE
        }
        // A timed card's own "+N" gives its corner to the time while focused and returns on blur; a friend's pill stays.
        if (timeBound && !hasFriendBadge) badgeView?.let { badge ->
            val to = if (showsPosterTime) 0f else 1f
            if (badge.alpha != to) badge.animate().alpha(to).setDuration(Screen.FOCUS_MS).start()
        }
        if (timeBound) stampEnds()
        setTimeFraction(timeWideFraction)
    }

    /** ChadFlix: crossfade the bound labels as the card widens. */
    private fun setTimeFraction(fraction: Float) {
        timeWideFraction = fraction
        cinemaLabel?.let {
            // "In Cinemas" alone, or crossfading to its two-line corner with the date as the card widens.
            val dated = cinemaDate != null && timeStackMade.isInitialized()
            // One after the other, never both: the block's label is centred over its date, not where the poster's sits, so
            // the poster's fades out over the first half of the widen and the block fades in over the second.
            val out = if (cinemaBright) 0f else if (dated) (1f - 2f * fraction).coerceAtLeast(0f) else 1f
            if (out > 0f || leftMade.isInitialized()) {
                leftView.alpha = out * previewArtAlpha
                leftView.visibility = if (out > 0f) View.VISIBLE else View.INVISIBLE
            }
            if (cinemaBright) linesView.alpha = previewArtAlpha // the playable label's own stack, faded with a trailer
            if (dated) {
                val into = (2f * fraction - 1f).coerceAtLeast(0f)
                timeStack.alpha = into * previewArtAlpha
                timeStack.visibility = if (into > 0f) View.VISIBLE else View.INVISIBLE
            } else if (timeStackMade.isInitialized()) timeStack.visibility = View.INVISIBLE
            if (wideMade.isInitialized()) wideTime.visibility = View.INVISIBLE
            return
        }
        if (leftMade.isInitialized()) { leftView.alpha = 1f; leftView.visibility = View.INVISIBLE } // no time on a poster's corner
        if (countMade.isInitialized()) {
            // Beside a time ("3 New · 55m Left" on the widened card) the poster's pill fades out as the card widens.
            val fades = leftLabel != null
            countView.alpha = if (fades) 1f - fraction else 1f
            countView.visibility = if (shownNewEpisodes > 0 && (!fades || fraction < 1f)) View.VISIBLE else View.INVISIBLE
        }
        if (wideMade.isInitialized()) {
            wideTime.alpha = fraction * previewArtAlpha
            wideTime.visibility = if (fraction > 0f && leftLabel != null) View.VISIBLE else View.INVISIBLE
        }
    }

    /** ChadFlix: the widened card's "Ends at", stamped now and again as its minute turns while it shows (Home resumed and
     *  the TV woken stamp it anew: [onWindowVisibilityChanged]). */
    fun stampEnds() {
        removeCallbacks(endsTick)
        if (windowVisibility != View.VISIBLE || !isFocused || !screen.resumedNow) return
        val now = System.currentTimeMillis()
        val at = factsClock?.invoke(now) ?: run {
            val stack = when {
                showsPosterTime -> timeStack
                expanded && leftLabel != null -> wideTime
                else -> return
            }
            val ends = stack.getChildAt(1) as TextView
            ends.visibility = if (leftMs > 0) View.VISIBLE else View.GONE
            if (leftMs <= 0) return
            (now + leftMs).also { ends.text = HomeStyle.endsAt(screen, it) }
        }
        postDelayed(endsTick, 60_000 - at % 60_000)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) stampEnds() else removeCallbacks(endsTick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(endsTick)
        super.onDetachedFromWindow()
    }

    /**
     * ChadFlix: the focused home card widens from its poster into the title's 16:9 backdrop at the same height, with
     * its logo (or name) at the foot; unfocused, it's a poster again. Only this card's width animates, and only when
     * [animate] (Left/Right along a row); a card the remote lands on from another row is simply wide.
     */
    fun expand(on: Boolean, animate: Boolean = true) {
        if (wideW <= 0 || wantWide == on) return
        wantWide = on
        widen(animate)
        clearLogo()
        if (wanted) load()
    }

    /** A title with no backdrop yet stays a poster until one comes ([refresh]). */
    private fun widen(animate: Boolean = true) {
        if (expanded || nameMade.isInitialized()) sizeName(if (expanded) 19f else Screen.SMALL)
        val to = if (expanded) wideW else widthPx
        // ChadFlix: on the widened card the name stops short of the rating badge in the corner, or of the time left.
        if (nameMade.isInitialized()) (nameView.layoutParams as? MarginLayoutParams)?.let { lp ->
            val end = screen.dp(if (!expanded) insetDp else if (leftLabel != null) 150 else 96)
            if (lp.rightMargin != end) { lp.rightMargin = end; nameView.layoutParams = lp }
            // Fitted once for the width it ends at, so nothing is measured or set while the card widens.
            fitName(to - paddingLeft - paddingRight - lp.leftMargin - lp.rightMargin - nameView.paddingLeft - nameView.paddingRight)
        }
        placeTime()
        val lp = layoutParams ?: return
        widthAnim?.cancel()
        if (!animate || lp.width == to || (continueRow && !animationsOn())) {
            if (continueRow || cinemaLabel != null) setTimeFraction(if (expanded) 1f else 0f)
            if (lp.width != to) { lp.width = to; requestLayout() }
            return
        }
        widthAnim = ValueAnimator.ofInt(lp.width, to).setDuration(Screen.QUICK_MS).apply {
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                lp.width = it.animatedValue as Int
                if (continueRow || cinemaLabel != null) setTimeFraction((lp.width - widthPx).toFloat() / (wideW - widthPx))
                requestLayout()
            }
            start()
        }
    }

    fun setOnFocusChanged(handler: (Boolean) -> Unit) {
        onFocusHandler = handler
    }

    private var blurStill = false
    private val pictureLook get() = if (blurStill) Images.blurred else look.picture

    fun refresh(poster: String? = posterUrl, art: String? = artUrl, isSettled: Boolean = settled, blur: Boolean = false, keepPicture: Boolean = false) {
        if (blur != blurStill) { blurStill = blur; shownUrl = null }
        // ChadFlix (posterhd): art arriving for a card whose poster failed with nothing behind it: load again, to show the art.
        // Until then the card keeps its address, so scrolling past it doesn't ask for the failed poster again.
        if (artUrl == null && art != null && image.drawable == null) shownUrl = null
        posterUrl = poster
        artUrl = art
        settled = isSettled
        if (wantWide) widen() // ChadFlix: the backdrop came: the focused card widens now
        if (wanted) load(if (keepPicture) displayedBitmap else null)
    }

    fun setNewEpisodes(count: Int) {
        if (shownNewEpisodes == count) return
        shownNewEpisodes = count
        if (continueRow) {
            bindTab()
            setTimeFraction(timeWideFraction)
        } else renderBadge()
    }

    private fun renderBadge(label: CharSequence? = cardBadgeLabel(shownNewEpisodes), friend: Boolean = false) {
        hasFriendBadge = friend
        if (label == null) {
            badgeView?.let { removeView(it); badgeView = null }
            return
        }
        val view = badgeView ?: screen.text("", Screen.SMALL, bold = true, color = if (home) HomeStyle.WHITE else Screen.TUNGSTEN).apply {
            gravity = Gravity.CENTER
            if (!friend) background = screen.rounded(if (home) HomeStyle.BLACK else Screen.BASE, 12)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also {
            badgeView = it
            val shadeIndex = indexOfChild(shade).takeIf { i -> i >= 0 } ?: childCount
            addView(it, shadeIndex, LayoutParams(-2, screen.dp(24), Gravity.TOP or Gravity.END).apply {
                setMargins(0, screen.dp(if (wide) 10 else 6), screen.dp(if (wide) 10 else 6), 0)
            })
        }
        view.animate().cancel()
        view.alpha = if (!friend && showsPosterTime) 0f else 1f
        view.text = label
        view.minWidth = screen.dp(24)
        val hPad = if (shownNewEpisodes > 0) screen.dp(7) else 0
        view.setPadding(hPad, 0, hPad, 0)
    }

    /** In view or slid into a margin; the row's slide supplies the motion. */
    fun show(on: Boolean) {
        if (on == showing) return
        showing = on
        alpha = if (on) 1f else 0f
    }

    fun dim(on: Boolean, animate: Boolean = true) {
        if (dimAlpha == 0f) return
        val target = if (on) dimAlpha else 0f
        shade.animate().cancel()
        if (animate) shade.animate().alpha(target).setDuration(Screen.FOCUS_MS).start()
        else shade.alpha = target
    }

    private class Picture(val url: String, val view: ImageView, val fallback: String? = null, val title: WatchTitle? = null) {
        var blur = false
    }
    private var watchlistPictures: List<Picture>? = null
    private var emptyCoverCells: List<ImageView>? = null

    fun showPart(part: SavedPart) {
        // A missing picture leaves the show name in the middle, clear of both chips.
        nameView.gravity = Gravity.CENTER
        nameView.setTextColor(HomeStyle.LABEL_GREY)
        (nameView.layoutParams as LayoutParams).apply { gravity = Gravity.CENTER; bottomMargin = 0 }
        if (part.episode == null) posterFallback = part.showPoster?.takeUnless { it == posterUrl }
        val label = screen.partLabel(part)
        face.addView(screen.partChip(label), LayoutParams(-2, screen.dp(17), Gravity.BOTTOM or Gravity.START).apply {
            marginStart = screen.dp(8); marginEnd = screen.dp(8)
            bottomMargin = screen.dp(if (part.episode == null) 8 else 12)
        })
        contentDescription = "$titleName, $label, ${screen.partCaption(part)}"
    }

    fun partProgress(part: SavedPart, entry: org.json.JSONObject?, seen: Boolean, leftOff: android.content.SharedPreferences?) {
        val video = part.video ?: return
        val state = entry?.optJSONObject("state")?.takeIf { it.text("video_id") == video }
        val duration = state?.optLong("duration") ?: 0L
        val resume = entry?.let { Library.resumeAt(it, video) } ?: 0L
        val left = screen.timeLeft(duration, resume)
        val word = episodeCorner(seen, left, screen.getString(R.string.card_watched))
        val progress = episodeBar(resume in 1 until duration, resume, duration, seen, leftOff?.getFloat(video, 0f)?.takeIf { it > 0f })
        if (progress != shownProgress) { setProgress(progress); shownProgress = progress }
        if (word != null || leftMade.isInitialized()) {
            screen.cornerWords(leftView.getChildAt(0) as TextView, word)
            leftView.visibility = if (word == null) View.INVISIBLE else View.VISIBLE
        }
    }

    fun blurCover(entries: Map<String, org.json.JSONObject>, ticks: Set<String>) {
        val pictures = watchlistPictures ?: return
        for (p in pictures) {
            val blur = p.title?.spoils(true, entries, ticks) == true
            if (blur == p.blur) continue
            p.blur = blur
            if (wanted) loadPicture(p, pictures.size)
        }
    }

    private fun loadPicture(p: Picture, count: Int) {
        Images.load(p.url, p.view, if (count <= 2) widthPx else widthPx / 2, orElse = p.fallback,
            look = if (p.blur) Images.blurred else null, tagByVariant = true)
    }

    /** Give a collection its own face while retaining the rail's focus ring and image lifecycle. */
    fun showWatchlist(list: Watchlist?, count: String, collage: List<Meta>? = null, placeholder: String? = null) {
        val urls = collage?.mapNotNull { film -> (film.letterboxdPoster?.picture ?: film.poster)?.let { it to film.letterboxdPoster?.wrapper } }
            .orEmpty()
        val cover = list?.cover()
        val empty = emptyCoverCells
        emptyCoverCells = null
        if (empty != null && collage != null && urls.size == empty.size && placeholder == null) {
            watchlistPictures = urls.mapIndexed { i, (url, fallback) -> Picture(url, empty[i], fallback) }
            contentDescription = listOf(titleName, count).filter { it.isNotEmpty() }.joinToString(", ")
            if (wanted) { wanted = false; load() }
            return
        }
        val reload = wanted
        if (watchlistPictures != null) unload()
        face.removeAllViews()
        if (list == null && collage == null) {
            face.background = GradientDrawable().apply {
                setColor(HomeStyle.PLACEHOLDER)
                cornerRadius = HomeStyle.CARD_RADIUS * resources.displayMetrics.density
                setStroke(screen.dp(1), Screen.TEXT_3, screen.dp(5).toFloat(), screen.dp(3).toFloat())
            }
            // The picker's add icon above the name, not a typed "+" (D23).
            face.addView(screen.text(titleName, Screen.BODY, bold = true).apply {
                gravity = Gravity.CENTER
                setCompoundDrawablesRelative(null, screen.getDrawable(R.drawable.ic_add)!!.mutate().apply {
                    setTint(Screen.TEXT); setBounds(0, 0, screen.dp(20), screen.dp(20))
                }, null, null)
                compoundDrawablePadding = screen.dp(6)
            }, LayoutParams(-1, -2, Gravity.CENTER)) // as tall as its words and the plus, centred: the plus sits with its name
            watchlistPictures = emptyList()
            face.alpha = 1f
            if (reload) load()
            return
        }
        face.setBackgroundColor(HomeStyle.PLACEHOLDER)
        val pictures = LinearLayout(screen)
        val footer = LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL
            val inset = screen.dp(8)
            setPadding(inset, 0, inset, 0)
            addView(screen.text(titleName, Screen.SMALL, bold = true, color = HomeStyle.WHITE).apply {
                setSingleLine(); ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        // A watchlist (A-813, A-814): its whole name on up to two lines (the name box takes at most Watchlists.NAME_MAX),
        // then "3 Titles" under it. Every footer has room for two name lines, a short name sitting on the count, so the
        // posters of one row line up.
        if (list != null) footer.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(paddingLeft, screen.dp(8), paddingRight, screen.dp(8))
            (getChildAt(0) as TextView).apply {
                setSingleLine(false); minLines = 2; maxLines = 2; gravity = Gravity.BOTTOM or Gravity.START
                layoutParams = LinearLayout.LayoutParams(-1, -2)
            }
            addView(screen.text(count, Screen.SMALL, color = Screen.TEXT_2).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END })
        }
        val footerHeight = if (list == null) screen.dp(32) else maxOf(screen.dp(32), footer.run {
            measure(MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            measuredHeight
        })
        face.addView(pictures, LayoutParams(-1, -1).apply { bottomMargin = footerHeight })
        val seam = screen.dp(1)
        val loading = collage != null && count.isEmpty() && placeholder == null
        val emptyCells = if (loading && urls.isEmpty()) ArrayList<ImageView>(4) else null
        val cells = if (loading) 4 else cover?.size ?: minOf(urls.size, 4)
        val grid = cells == 4
        val crop = grid || list?.mixed == true
        if (grid) pictures.orientation = LinearLayout.VERTICAL
        if (cells > 0) pictures.setBackgroundColor(HomeStyle.BLACK)
        val images = ArrayList<Picture>(cells)
        var strip = pictures
        for (i in 0 until cells) {
            if (grid && i % 2 == 0) {
                strip = LinearLayout(screen)
                pictures.addView(strip, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = if (i == 0) 0 else seam })
            }
            val view = ImageView(screen).apply {
                // Up to three side by side whole (A-814), not cut to strips; four make the 2 x 2 mosaic.
                scaleType = if (crop) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(HomeStyle.PLACEHOLDER)
            }
            emptyCells?.add(view)
            strip.addView(view, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = if (i % 2 == 0) 0 else seam })
            if (cover != null) cover[i].let { t -> // a rated poster saved from Ask AI shows plain, as on Home ([plainPoster])
                val url = requireNotNull(Images.shownPoster(t.id, t.poster))
                images.add(Picture(url, view, t.poster.takeIf { it != url }, title = t))
            }
            else urls.getOrNull(i)?.let { (url, fallback) -> images.add(Picture(url, view, fallback)) }
        }
        emptyCoverCells = emptyCells
        watchlistPictures = images
        if (!placeholder.isNullOrEmpty()) pictures.addView(screen.text(placeholder, Screen.SMALL, bold = true, color = HomeStyle.LABEL_GREY)
            .apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -1))
        face.addView(footer, LayoutParams(-1, footerHeight, Gravity.BOTTOM))
        contentDescription = listOf(titleName, placeholder ?: count).filter { it.isNotEmpty() }.joinToString(", ")
        face.alpha = 1f
        if (reload) load()
    }

    /**
     * A Notify Me poster (design C 4): a waiting film grey, with a smoked bell badge at the top left and its date, or TBD, in
     * the corner; a ready one in colour, Watch Now over its source, and a red dot while unread.
     */
    fun showNotify(f: NotifyFilm, status: String, detail: String) {
        notifyWaiting = f.show?.muted ?: !f.ready
        if (notifyWaiting) veil.alpha = veilAlpha
        // A date still to come (or a confirmed source) in tungsten; Date TBD, and a source not reconfirmed, muted.
        cornerLines(status, detail, if (f.verified || !f.ready && f.day != null && f.day >= localEpochDay()) Screen.TUNGSTEN else Screen.TEXT_2)
        if (!f.ready && f.show?.muted != true) showBellBadge()
        else if (f.news) face.addView(View(screen).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(HomeStyle.LIST_RED)
                setStroke((1.5f * screen.resources.displayMetrics.density).toInt(), 0xA6000000.toInt())
            }
        }, LayoutParams(screen.dp(11), screen.dp(11), Gravity.START or Gravity.TOP).apply { // design C: 8 dp red in a 1.5 dp halo
            marginStart = screen.dp(5); topMargin = screen.dp(5)
        })
        contentDescription = listOf(titleName, status, detail).joinToString(", ")
    }

    /** Two lines in the top-right corner ("Dec 15" over "Tomorrow", Watch Now over its source): Continue Watching's own time stack, never replaced by a playback time. */
    fun cornerLines(first: String, second: String, secondColor: Int = Screen.TUNGSTEN) {
        val corner = linesView // its own stack: focus never hides it, as it does the time left's
        corner.visibility = View.VISIBLE
        (corner.getChildAt(0) as TextView).text = first
        (corner.getChildAt(1) as TextView).apply { text = second; setTextColor(secondColor) }
    }

    /** The smoked bell badge at the top left (design C 4 and 6): a saved Notify Me film, waiting or on the calendar. */
    fun showBellBadge(show: Boolean = true) {
        val badge = face.findViewWithTag<View>("bellBadge")
        if (!show) { if (badge != null) face.removeView(badge); return }
        if (badge != null) return
        face.addView(ImageView(screen).apply {
            tag = "bellBadge"
            setImageResource(R.drawable.ic_notify)
            background = screen.rounded(0xCC0E0C0A.toInt(), 5).apply { setStroke(1, Screen.GLASS_EDGE) }
            screen.dp(4).let { setPadding(it + screen.dp(1), it, it + screen.dp(1), it) }
        }, LayoutParams(screen.dp(20), screen.dp(18), Gravity.START or Gravity.TOP).apply {
            marginStart = screen.dp(6); topMargin = screen.dp(6)
        })
    }

    fun showFriendBadge(label: CharSequence, isNew: Boolean) {
        renderBadge(label, friend = true)
        badgeView?.apply {
            textSize = 11f
            val pill = screen.rounded(HomeStyle.AVATAR, 12)
            background = if (!isNew) pill else android.graphics.drawable.LayerDrawable(arrayOf(pill,
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(HomeStyle.RED)
                    setStroke(screen.dp(1), HomeStyle.BLACK)
                })).apply {
                    setLayerSize(1, screen.dp(9), screen.dp(9))
                    setLayerGravity(1, Gravity.TOP or Gravity.END)
                }
            (layoutParams as LayoutParams).apply { gravity = Gravity.TOP or Gravity.START; marginStart = screen.dp(7) }
            setSingleLine()
            setPadding(screen.dp(7), 0, screen.dp(7), 0)
        }
    }

    /** Only the off-screen poster buffer during a hold. No metadata, fallback art, title or fade. */
    fun bufferPoster() {
        bindTileIfNeeded()
        val url = posterUrl ?: run { if (home && watchlistPictures != null) load(); return }
        if (wanted || wantWide || live) return
        wanted = true
        shownUrl = url
        shownWide = false
        Images.load(url, image, widthPx, orElse = posterFallback ?: posterBackup, thenElse = posterBackup.takeIf { posterFallback != null }, look = pictureLook, tagByVariant = true, failed = { shownUrl = null }) {
            if (nameMade.isInitialized()) nameView.visibility = View.INVISIBLE
            if (titleShadeMade.isInitialized()) titleShade.visibility = View.GONE
            image.alpha = 1f
            face.alpha = 1f
        }
    }

    var bindTile: (() -> Unit)? = null
    fun bindTileIfNeeded() {
        bindTile?.let { bindTile = null; it() }
    }

    /** A sorted list keeps the previous slot's bitmap until this card's own picture is ready. */
    fun load(previous: Bitmap? = null) {
        bindTileIfNeeded()
        watchlistPictures?.let { pictures ->
            if (!wanted) pictures.forEach { loadPicture(it, pictures.size) }
            wanted = true
            return
        }
        wanted = true
        if (wantsMeta || needsCardMeta(live, wide, posterUrl, artUrl)) {
            onRequestMeta?.invoke()
        }
        if (!expanded && posterWhileWide != null) {
            posterWhileWide?.restore()
            posterWhileWide = null
        }
        val url = artUrl.takeIf { expanded } ?: pickCardImageUrl(live, wide, settled, posterUrl, artUrl) ?: run {
            if (live) face.background = screen.glass(HomeStyle.CARD_RADIUS)
            nameView.visibility = View.VISIBLE
            face.alpha = 1f
            return
        }
        val backdrop = expanded && url == artUrl
        if (url == shownUrl && backdrop == shownWide) return // the same picture at the same size (a widened card's is bigger)
        if (backdrop && !shownWide) posterWhileWide = (posterUrl ?: url).let { Images.holdPoster(it, widthFor(it), pictureLook) }
        shownUrl = url
        shownWide = backdrop
        face.animate().cancel()
        face.alpha = 0f
        if (previous != null) settleFade()
        loadUrl(url, retry = retryOnFailure, rebind = previous != null)
        if (previous != null && !pictureShown) { // cache miss, including a wrapper fallback
            holdingPicture = true
            if (displayedBitmap !== previous) image.setImageBitmap(previous)
            face.alpha = 1f
        }
    }

    /** ChadFlix: the poster [load] would show, decoded ahead into memory under the same key (Home's rest preload). */
    fun prefetch(still: () -> Boolean): Boolean {
        if (wanted || expanded || watchlistPictures != null) return false
        val url = pickCardImageUrl(live, wide, settled, posterUrl, artUrl) ?: return false
        val width = widthFor(url)
        if (Images.cached(url, width, pictureLook)) return false
        Images.prefetch(url, width, look = pictureLook, still = still)
        return true // asked for (Home's rest preload counts them)
    }

    private val posterWidth get() = if (home) widthPx else (widthPx * Screen.CARD_GROW).toInt()
    /** ChadFlix: 16:9 art in a poster card is decoded wide enough that its height covers the card: cropped, never stretched. */
    private fun widthFor(url: String?) = if (url == null || url != artUrl || wide || live) posterWidth
        else maxOf(posterWidth, minOf(1000, ((if (home) heightPx else (heightPx * Screen.CARD_GROW).toInt()) * 16 + 8) / 9)) // cards' store

    private fun loadUrl(url: String, retry: Boolean, rebind: Boolean = false) {
        // ChadFlix home cards don't grow: decoded at their own width (as Home prefetches them); a widened card's backdrop
        // at its own, kept with the full-screen art rather than pushing posters out.
        val backdrop = expanded && url == artUrl
        val imageWidth = if (backdrop) wideW else widthFor(url)
        if (!rebind) {
            image.animate().cancel()
            image.alpha = 1f
        }
        if (!rebind && (grid || live) && !Images.cached(url, imageWidth, pictureLook, wide = backdrop)) {
            nameView.visibility = View.VISIBLE
            face.alpha = 1f
        }
        var now = true // from memory: no fade, it's simply there
        // A poster that fails: the saved one, then MetaHub's, and only then the title's art (16:9, decoded to cover the card).
        // Two at most. Only a Letterboxd card has both a saved fallback (its wrapper) and MetaHub's: picture, wrapper, MetaHub's,
        // and its art is left out (before posterhd it was picture, wrapper).
        val art = artUrl?.takeIf { it != url && !wide }
        val isPoster = url == posterUrl
        val orElse = if (isPoster) posterFallback ?: posterBackup ?: art else art
        val thenElse = if (!isPoster) null else if (posterFallback != null) posterBackup ?: art else if (posterBackup != null) art else null
        Images.load(url, image, imageWidth, orElse = orElse, thenElse = thenElse, wide = backdrop, look = pictureLook, tagByVariant = true, keep = rebind,
            art = art, artWidth = widthFor(art), failed = {
            if (retryOnFailure) {
                android.util.Log.w("Alder", "search poster failed: ${android.net.Uri.parse(url).host ?: "none"}" +
                    if (retry) ", trying again" else "")
            }
            if (retry) {
                val failedTag = image.tag
                postDelayed({ if (isAttachedToWindow && image.tag === failedTag) loadUrl(url, retry = false, rebind = rebind) }, 2_000L)
            } else if (onImageFailed != null) onImageFailed?.invoke()
            else if (holdingPicture) dropHeldPicture()
            else if (image.drawable == null) {
                if (live) face.background = screen.glass(HomeStyle.CARD_RADIUS)
                nameView.visibility = View.VISIBLE
                face.alpha = 1f
            }
            // ChadFlix (posterhd): the poster and its fallbacks failed before the title's art was known: ask for the details,
            // and let the art's arrival load this card again (the failed addresses are skipped, not asked for again).
            if (!retry && isPoster && artUrl == null && !expanded) onRequestMeta?.invoke() // [refresh] loads again if art comes
        }) {
            if (live) fitLogo()
            val showTitle = (posterFallback == null || loadedUrl != posterFallback) && (posterBackup == null || loadedUrl != posterBackup) && cardNeedsTitle(live, wide, loadedUrl, posterUrl)
            if (showTitle) titleShade.visibility = View.VISIBLE
            else if (titleShadeMade.isInitialized()) titleShade.visibility = View.GONE
            val keepingLogo = rebind && logoMade.isInitialized() && logoView.visibility == View.VISIBLE
            if (showTitle || nameMade.isInitialized()) nameView.visibility = if (showTitle && !keepingLogo) View.VISIBLE else View.INVISIBLE
            if (expanded) logoUrl?.let { logo ->
                Images.load(logo, logoView, wideW / 2, look = look.logo, tagByVariant = true, keep = true) {
                    val b = (logoView.drawable as? BitmapDrawable)?.bitmap
                    if (expanded && b != null && Images.darkLogo(b)) nameView.visibility = View.VISIBLE
                    else if (expanded && b != null) {
                        // The title page's constant-area rule scaled to the card: at most 56 dp tall, never upscaled.
                        val (w, h) = logoSizePx(b.width, b.height, screen.resources.displayMetrics.density * 56f / 68f)
                        val lp = logoView.layoutParams
                        if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; logoView.layoutParams = lp }
                        logoView.visibility = View.VISIBLE
                        nameView.visibility = View.INVISIBLE
                        if (previewArtAlpha != 1f) updatePreviewTitleAlpha()
                    }
                }
            }
            face.alpha = 1f
            if (!now && fadeIn && !rebind) {
                image.alpha = 0f
                screen.run { image.enter(Screen.QUICK_MS) }.alpha(1f).start()
            }
            holdingPicture = false
            onPreviewData?.invoke()
            if (!rebind && isFocused && ring == null) screen.run { lift(true, if (grid) Screen.GRID_GROW else Screen.CARD_GROW, shadow = liftShadow) }
        }
        now = false
    }

    /** ChadFlix: its picture (or its name in place of one) is in, so a page swap can show this card. */
    val pictureShown get() = face.alpha == 1f

    /** ChadFlix: a picture still fading in shows whole at once (a page swapping in shows its posters complete). */
    fun settleFade() {
        if (image.alpha != 1f) { image.animate().cancel(); image.alpha = 1f }
    }

    fun retainForRebuild() {
        watchlistPictures?.forEach { Images.retainForRebuild(it.view) }
        posterWhileWide?.restore()
        Images.retainForRebuild(image, shownWide)
        if (logoMade.isInitialized()) Images.retainForRebuild(logoView)
    }

    /** Far off screen: release decoded drawable. */
    fun unload() {
        posterWhileWide = null
        shownWide = false
        watchlistPictures?.let { pictures ->
            if (wanted) pictures.forEach { it.view.tag = null; it.view.setImageDrawable(null) }
            wanted = false
            return
        }
        if (!wanted && shownUrl == null && image.drawable == null) return
        wanted = false
        shownUrl = null
        holdingPicture = false
        face.animate().cancel()
        image.animate().cancel()
        image.tag = null
        image.setImageDrawable(null)
        image.setPadding(0, 0, 0, 0)
        clearLogo()
        face.background = null
        face.alpha = 0f
    }

    /** A channel's portrait poster in a wide hero keeps its full frame. */
    fun fitArtwork(fit: Boolean) {
        image.scaleType = if (fit) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
    }

    private fun fitLogo() {
        val bitmap = (image.drawable as? BitmapDrawable)?.bitmap ?: return
        val logo = isLogoImage(bitmap.hasAlpha(), bitmap.width, bitmap.height, widthPx, heightPx)
        fitArtwork(logo)
        val inset = if (logo) screen.dp(if (wide) 8 else 14) else 0
        image.setPadding(inset, inset, inset, inset)
        face.background = if (logo) screen.glass(HomeStyle.CARD_RADIUS) else null
    }
}

/**
 * Shared horizontal card rail with D-pad left/right step navigation, focus memory,
 * smooth scrolling, and left-margin visibility culling so cards never clip as slivers.
 */
internal class HorizontalCardRail(
    screen: Screen,
    private val cardGapPx: Int,
    private val paddingStartPx: Int,
    paddingTopPx: Int,
    paddingEndPx: Int = paddingStartPx,
    paddingBottomPx: Int = paddingTopPx,
    private val wideMotion: Boolean = false,
    rightFadePx: Int = 0,
    private val stopAtStart: Boolean = true,
    private val cullLeft: Boolean = true,
) {
    val cards = mutableListOf<MediaCardView>()
    var selected = 0
        private set
    var held = false
        private set

    val stepPx: Int get() = (cards.firstOrNull()?.widthPx ?: 0) + cardGapPx

    var onScroll: (() -> Unit)? = null
    var onHoldStart: (() -> Unit)? = null
    var onHoldEnd: ((selected: Int) -> Unit)? = null

    private var anim: ValueAnimator? = null
    private var heldGlide = false // [anim] was started by a hold: its repeats aim it on instead of starting another
    val gliding get() = anim?.isRunning == true

    val strip = LinearLayout(screen).apply {
        setPadding(paddingStartPx, paddingTopPx, paddingEndPx, paddingBottomPx)
        clipToPadding = false
        clipChildren = false
    }

    val scroller: HorizontalScrollView = object : HorizontalScrollView(screen) {
        override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0
        override fun getLeftFadingEdgeStrength() = if (rightFadePx > 0) 0f else super.getLeftFadingEdgeStrength()

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val left = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
            val right = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
            if (!left && !right) return super.dispatchKeyEvent(event)
            if (event.action != KeyEvent.ACTION_DOWN) {
                val wasHeld = held
                held = false
                if (wasHeld) onHoldEnd?.invoke(selected)
                if (left && selected == 0 && !stopAtStart) return super.dispatchKeyEvent(event)
                return true
            }
            if (left && selected == 0 && !stopAtStart) return super.dispatchKeyEvent(event)
            val startingHold = !held && event.repeatCount > 0
            held = event.repeatCount > 0
            if (startingHold) onHoldStart?.invoke()
            if (shouldSkipRepeat(held, wideMotion, event.repeatCount)) return true
            cards.getOrNull(selected + if (left) -1 else 1)?.requestFocus()
            return true
        }

        // Coming in from above or below, the remote lands on the card this rail last had.
        override fun addFocusables(views: ArrayList<View>, direction: Int, focusableMode: Int) {
            if (!hasFocus() && (direction == View.FOCUS_UP || direction == View.FOCUS_DOWN) && cards.isNotEmpty()) {
                views.add(cards[selected.coerceIn(cards.indices)])
            } else {
                super.addFocusables(views, direction, focusableMode)
            }
        }
    }.apply {
        isHorizontalScrollBarEnabled = false
        if (rightFadePx > 0) {
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(rightFadePx)
        }
        addView(strip)
        if (cullLeft) {
            strip.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> showVisibleCards() }
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> showVisibleCards() }
        }
        setOnScrollChangeListener { _, _, _, _, _ ->
            if (cullLeft) showVisibleCards()
            onScroll?.invoke()
        }
    }

    fun clearHeld() {
        held = false
    }

    fun appendCard(card: MediaCardView, caption: View? = null) {
        val index = cards.size
        cards += card
        val cell = if (caption == null) card else LinearLayout(card.context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(card, LinearLayout.LayoutParams(card.widthPx, card.heightPx))
            addView(caption, LinearLayout.LayoutParams(-1, -2))
        }
        strip.addView(cell, LinearLayout.LayoutParams(card.widthPx, if (caption == null) card.heightPx else -2).apply {
            if (index > 0) marginStart = cardGapPx
        })
    }

    fun selectIndex(index: Int) {
        if (index in cards.indices) selected = index
    }

    /** ChadFlix: card [index] leaves the rail (its film turned hidden): the ones after it close up. The caller moves the focus first. */
    fun removeCard(index: Int) {
        val card = cards.removeAt(index)
        strip.removeView(if (card.parent === strip) card else card.parent as View)
        if (index == 0) (strip.getChildAt(0)?.layoutParams as? LinearLayout.LayoutParams)?.marginStart = 0
        if (index < selected || selected > cards.lastIndex) selected = (selected - 1).coerceAtLeast(0)
    }

    fun focusSelected() = cards.getOrNull(selected)?.requestFocus() ?: false

    fun showVisibleCards() {
        if (!cullLeft) return
        val x = scroller.scrollX
        cards.forEachIndexed { i, card ->
            val cell = if (card.parent === strip) card else strip.getChildAt(i)
            val visible = isCardVisibleInRail(card.isFocused, cell.left, cell.right, x, scroller.width, paddingStartPx, cullLeft)
            card.show(visible)
            if (cell !== card) cell.alpha = if (visible) 1f else 0f
        }
    }

    /** [widenBy]: ChadFlix, how much wider the card is about to be (the row's end stops later by that much). */
    // pinAt: ChadFlix, the card the row scrolls to; snap: ChadFlix, no glide (a card came in or went out wide at once):
    // the row goes there now and again after its next layout, so the width change can't make it jump or clip.
    fun scrollToCard(index: Int, widenBy: Int = 0, pinAt: Int = index, snap: Boolean = false): Int {
        selected = index
        val startScroll = scroller.scrollX
        val stripW = if (widenBy <= 0) strip.width else
            strip.paddingLeft + strip.paddingRight + cards.sumOf { it.widthPx } + cardGapPx * (cards.size - 1) + widenBy
        val targetScroll = railTargetScroll(pinAt, stepPx, stripW, scroller.width)
        if (cullLeft) showVisibleCards()
        val glideTime = rowGlideDuration(held, wideMotion, ViewConfiguration.getKeyRepeatDelay().toLong())
        // ChadFlix: a hold's glide in flight is aimed at the new card, from where and when it last drew, and lands just
        // after the next repeat is due. A new glide per repeat drew its start value first: the row stood still one
        // frame in three.
        val glide = anim
        if (heldGlide && held && !snap && glide != null && glide.isRunning) {
            val sinceDrawn = (glide.currentPlayTime - (glide.animatedFraction * glide.duration).toLong()).coerceAtLeast(0L)
            glide.setIntValues(startScroll, targetScroll)
            glide.duration = sinceDrawn + glideTime + HELD_GLIDE_SLACK_MS
            glide.currentPlayTime = sinceDrawn
            return targetScroll
        }
        anim?.cancel()
        heldGlide = held
        if (snap) {
            scroller.scrollTo(targetScroll, 0)
            strip.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    strip.viewTreeObserver.removeOnPreDrawListener(this)
                    if (selected == index) {
                        val measuredTarget = if (stripW == 0) railTargetScroll(pinAt, stepPx, strip.width, scroller.width) else targetScroll
                        scroller.scrollTo(measuredTarget, 0)
                    }
                    return true
                }
            })
            return targetScroll
        }
        anim = ValueAnimator.ofInt(startScroll, targetScroll).setDuration(glideTime).apply {
            interpolator = if (held) LinearInterpolator() else DecelerateInterpolator()
            addUpdateListener { scroller.scrollTo(it.animatedValue as Int, 0) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    scroller.invalidate() // A rounded final scroll position may produce no draw for the settle bind.
                }
            })
            start()
        }
        return targetScroll
    }

    fun hasCardsBeyond(targetScroll: Int, rightMarginPx: Int): Boolean {
        val edge = targetScroll + scroller.width - rightMarginPx
        for (i in 0 until strip.childCount) if (strip.getChildAt(i).right > edge) return true
        return false
    }
}

/**
 * Notify Me's divider between ready and waiting posters (design C 4): a hairline in the middle of the [gap] before the next
 * poster and [label] ("WAITING · 3") over it. No width of its own, so the row's steps stay even; it draws past its bounds.
 */
internal class WaitingDivider(screen: Screen, private val gap: Int, private val cardHeight: Int, private val label: String) : View(screen) {
    private val line = android.graphics.Paint().apply { color = 0x33F3EEE6 } // reads as C's 14% rule beside the focus ring
    private val words = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = Screen.TEXT_3
        typeface = screen.heavyFace
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, screen.resources.displayMetrics)
        letterSpacing = 0.09f
    }
    private val above = screen.dp(12).toFloat()

    override fun onDraw(canvas: android.graphics.Canvas) {
        val x = gap / 2f
        canvas.drawRect(x, 0f, x + 1f, cardHeight.toFloat(), line)
        canvas.drawText(label, gap.toFloat(), -above, words)
    }
}
