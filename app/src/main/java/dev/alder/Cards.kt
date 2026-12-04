package dev.alder

import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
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

private const val FAN_SIDE_ALPHA = 71
private const val FAN_PAIR_ALPHA = 56
private const val TAB_INSET = 6

internal fun cardConfirm(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
    code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_SPACE

internal fun heldCardConfirm(code: Int, action: Int, heldMs: Long, timeoutMs: Int, repeatCount: Int = 0): Boolean =
    cardConfirm(code) && (action == KeyEvent.ACTION_UP || action == KeyEvent.ACTION_DOWN && repeatCount > 0) &&
        heldMs >= timeoutMs

/** A busy UI thread can deliver key-up before View's queued long-click callback. */
internal fun View.onCardHold(action: () -> Unit) {
    var downCode = KeyEvent.KEYCODE_UNKNOWN
    var downAt = 0L
    var handled = false
    setOnLongClickListener {
        handled = true
        isPressed = false
        action()
        true
    }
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
            performLongClick()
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

internal fun cardBadgeLabel(grid: Boolean, finished: Boolean, newEpisodes: Int): String? = when {
    newEpisodes > 0 -> "+$newEpisodes"
    grid && finished -> "✓"
    else -> null
}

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
    private val finished: Boolean = false,
    newEpisodes: Int = 0,
    val live: Boolean = false,
    var settled: Boolean = true,
    val fadeIn: Boolean = true,
    val retryOnFailure: Boolean = false,
    val liftShadow: Boolean = true,
    private val home: Boolean = false, // ChadFlix home rows: HomeStyle's poster and white focus border, no growth
    private val wideW: Int = 0, // ChadFlix: focused, a home card widens to this (16:9 at the poster's height); 0 stays a poster
    val continueRow: Boolean = false,
) : FrameLayout(screen) {

    var onImageFailed: (() -> Unit)? = null
    var posterFallback: String? = null
    var payload: Any? = null
    var onRequestMeta: (() -> Unit)? = null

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
    private val ring = if (home) HomeStyle.ring(screen) else null
    private var bar: View? = null // ChadFlix: Continue Watching's red bar along the card's foot
    val hasBar: Boolean get() = bar != null
    /** ChadFlix: the title's logo, shown at the foot of the widened card ([expand]). */
    var logoUrl: String? = null
    private var shownWide = false // ChadFlix: the picture showing was decoded at the widened size
    private var wantWide = false // focused: widen as soon as there's a backdrop to show
    private val expanded get() = wantWide && artUrl != null
    /** How much wider than a poster this card is about to be (its row scrolls for that). */
    val widensBy: Int get() = if (expanded) wideW - widthPx else 0
    private var widthAnim: ValueAnimator? = null
    private val logoMade = lazy {
        // Sized to each trimmed logo as it arrives, before it shows (see load), so the ink sits flush in the corner and
        // a reused card never shows the last title's box.
        ImageView(screen).apply {
            scaleType = ImageView.ScaleType.FIT_START
            visibility = View.GONE
        }.also { face.addView(it, LayoutParams(0, 0, Gravity.BOTTOM or Gravity.START).apply { setMargins(screen.dp(14), 0, 0, screen.dp(14)) }) }
    }
    private val logoView by logoMade

    private var leftLabel: String? = null // ChadFlix: Continue Watching's time left ("1h 56m Left")
    private var fullTimeLabel: String? = null // full count and time for the widened card
    private var timeBound = false
    private var leftMs = 0L // and in ms, for the widened card's "Ends at"

    /** ChadFlix: shared single-line typography for the poster tab and widened stack. */
    private fun footText(sp: Float, bold: Boolean, color: Int) = screen.text("", sp, bold, color).onArt().apply {
        setSingleLine(); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false; setLineSpacing(0f, 1f)
    }
    private fun footSpot(w: Int, last: TextView) = LayoutParams(w, -2, Gravity.BOTTOM or Gravity.START).apply {
        setMargins(screen.dp(8), 0, 0, screen.dp(14) - last.paint.fontMetricsInt.descent)
    }
    private val leftMade = lazy {
        val inset = screen.dp(TAB_INSET)
        footText(12f, true, Screen.TEXT).apply {
            if (android.os.Build.VERSION.SDK_INT >= 24) forceHasOverlappingRendering(false)
            setShadowLayer(0f, 0f, 0f, 0)
            gravity = Gravity.CENTER
            background = HomeStyle.pill(0xC70E0C0A.toInt()).apply { setStroke(screen.dp(1), Screen.GLASS_EDGE) }
            setPaddingRelative(screen.dp(9), 0, screen.dp(9), 0)
        }.also { face.addView(it, LayoutParams(-2, screen.dp(22), Gravity.TOP or Gravity.END).apply {
            setMargins(inset, inset, inset, 0)
        }) }
    }
    private val leftView by leftMade
    // ChadFlix: the widened card's "1h 56m Left" (SemiBold 14) over "Ends at 10:36 PM" (Medium 12, TEXT_2), right on the
    // bar and clear of the logo. As wide as the widened card, so the widening never re-measures it.
    private val wideMade = lazy {
        // Each line as wide as the stack, its words at its end: a new minute's text then needs no layout.
        val ends = footText(12f, false, Screen.TEXT_2).apply { gravity = Gravity.END }
        object : LinearLayout(screen) { override fun hasOverlappingRendering() = false }.apply { // fades with a trailer: no layer
            orientation = LinearLayout.VERTICAL
            visibility = View.INVISIBLE
            clipChildren = false
            addView(footText(14f, true, Screen.TEXT).apply { gravity = Gravity.END; text = fullTimeLabel })
            addView(ends)
        }.also { face.addView(it, footSpot(wideW - screen.dp(16), ends)) }
    }
    private val wideTime by wideMade
    private val endsTick = Runnable { stampEnds() }

    var factsClock: ((Long) -> Long)? = null
        set(value) {
            if (field === value) return
            field = value
            stampEnds()
        }

    val resizing get() = widthAnim?.isRunning == true
    val fullyWidened get() = expanded && width == wideW && !resizing
    val hasBackdrop get() = face.alpha == 1f && shownWide && image.tag == artUrl && image.drawable != null
    private var timeWideFraction = 0f
    var previewArtAlpha = 1f
        set(value) {
            field = value
            image.alpha = value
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
                intArrayOf(0xE6000000.toInt(), 0x66000000, 0x00000000),
            )
        }.also { face.addView(it, face.indexOfChild(image) + 1, LayoutParams(-1, heightPx * 6 / 10, Gravity.BOTTOM)) }
    }
    private val titleShade by titleShadeMade

    // Keep the title on backdrop substitutes: cropped art may have no lettering.
    private val nameMade = lazy {
        screen.text(titleName, if (wide) Screen.BODY else Screen.SMALL, bold = true, color = if (home) HomeStyle.WHITE else Screen.TEXT).apply {
            maxLines = if (wide) 1 else 2
            ellipsize = TextUtils.TruncateAt.END
            if (live) gravity = Gravity.CENTER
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

    private var shownUrl: String? = null
    private var wanted = false
    private var showing: Boolean? = null
    private var onFocusHandler: ((Boolean) -> Unit)? = null
    private var badgeView: TextView? = null
    private var shownNewEpisodes = newEpisodes

    init {
        setBackgroundColor(if (grid || !wide) Screen.CARD_PLACEHOLDER else Screen.BASE)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, screen.dp(Screen.CARD_RADIUS).toFloat())
        }
        clipToOutline = true
        if (home) HomeStyle.posterCard(this, face, shade)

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
        contentDescription = listOfNotNull(
            titleName,
            screen.getString(R.string.card_watched).takeIf { finished },
            screen.getString(R.string.card_progress, (progress.coerceIn(0f, 1f) * 100).toInt()).takeIf { progress > 0f && !finished },
            screen.getString(R.string.player_live).takeIf { live },
        ).joinToString(", ")
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        face.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setOnFocusChangeListener { _, has ->
            if (ring != null) ring.visibility = if (has) View.VISIBLE else View.INVISIBLE
            else screen.run { lift(has, if (grid) Screen.GRID_GROW else Screen.CARD_GROW, shadow = liftShadow) }
            onFocusHandler?.invoke(has)
        }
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

    /** ChadFlix: Continue Watching's time left ([label], from the strings) and its length in ms. */
    fun setTimeLeft(label: String?, ms: Long) {
        // English in Title Case ("1h 56m Left", "40 Min Left"); other languages keep their own case.
        val next = label?.let { if (java.util.Locale.getDefault().language == "en") HomeStyle.titleCase(it) else it }
        if (timeBound && next == leftLabel && ms == leftMs) return
        timeBound = true
        leftLabel = next
        leftMs = ms
        if (leftLabel != null) {
            face.clipChildren = false // allow the widened stack's shadow to reach the rounded card clip
            // Keep the existing stand-in name baseline on the widened card.
            if (nameMade.isInitialized()) (nameView.layoutParams as MarginLayoutParams).let { if (it.bottomMargin < screen.dp(30)) { it.bottomMargin = screen.dp(30); nameView.layoutParams = it } }
        }
        bindTab()
        placeTime()
    }

    /** ChadFlix: keep the full line for focus and fit the poster tab once when either value changes. */
    private fun bindTab() {
        val time = leftLabel
        val count = if (shownNewEpisodes > 0) screen.getString(R.string.lbx_new_count, shownNewEpisodes) else null
        fullTimeLabel = if (count != null && time != null) "$count · $time" else time
        if (wideMade.isInitialized()) (wideTime.getChildAt(0) as TextView).let {
            if (!TextUtils.equals(it.text, fullTimeLabel.orEmpty())) it.text = fullTimeLabel
        }

        var label = fullTimeLabel ?: count
        if (label == null && !leftMade.isInitialized()) return
        val padding = leftView.paddingLeft + leftView.paddingRight
        fun widthOf(text: String?) = padding + kotlin.math.ceil(leftView.paint.measureText(text.orEmpty())).toInt()
        var width = widthOf(label)
        val room = widthPx - 2 * screen.dp(TAB_INSET)
        if (width > room && count != null && time != null) {
            label = "${cardBadgeLabel(grid, finished, shownNewEpisodes)} · $time"
            width = widthOf(label)
            if (width > room) {
                label = time
                width = widthOf(time)
            }
        }
        if (!TextUtils.equals(leftView.text, label.orEmpty())) leftView.text = label
        val w = width.coerceAtMost(room)
        val lp = leftView.layoutParams
        if (lp.width != w) { lp.width = w; leftView.layoutParams = lp }
    }

    /** ChadFlix: prepare the focused stack before the width animator starts. */
    private fun placeTime() {
        if (expanded && leftLabel != null) wideTime // Bind the stack even when its minute clock is paused.
        if (continueRow) stampEnds()
        setTimeFraction(timeWideFraction)
    }

    /** ChadFlix: crossfade the bound labels as the card widens. */
    private fun setTimeFraction(fraction: Float) {
        timeWideFraction = fraction
        if (leftMade.isInitialized()) {
            // A count-only tab has no time stack to replace it on focus.
            leftView.alpha = if (leftLabel == null) 1f else 1f - fraction
            leftView.visibility = if (leftView.alpha > 0f && leftView.text.isNotEmpty()) View.VISIBLE else View.INVISIBLE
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
            if (!expanded || leftLabel == null) return
            val ends = wideTime.getChildAt(1) as TextView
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
        if (logoMade.isInitialized()) logoView.run { visibility = View.GONE; tag = null; setImageDrawable(null) }
        if (wanted) load()
    }

    /** A title with no backdrop yet stays a poster until one comes ([refresh]). */
    private fun widen(animate: Boolean = true) {
        if (expanded || nameMade.isInitialized()) nameView.textSize = if (expanded) 19f else Screen.SMALL
        // ChadFlix: on the widened card the name stops short of the rating badge in the corner, or of the time left.
        if (nameMade.isInitialized()) (nameView.layoutParams as? MarginLayoutParams)?.let { lp ->
            val end = screen.dp(if (!expanded) insetDp else if (leftLabel != null) 150 else 96)
            if (lp.rightMargin != end) { lp.rightMargin = end; nameView.layoutParams = lp }
        }
        placeTime()
        val lp = layoutParams ?: return
        val to = if (expanded) wideW else widthPx
        widthAnim?.cancel()
        if (!animate || lp.width == to || (continueRow && !animationsOn())) {
            if (continueRow) setTimeFraction(if (expanded) 1f else 0f)
            if (lp.width != to) { lp.width = to; requestLayout() }
            return
        }
        widthAnim = ValueAnimator.ofInt(lp.width, to).setDuration(Screen.QUICK_MS).apply {
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                lp.width = it.animatedValue as Int
                if (continueRow) setTimeFraction((lp.width - widthPx).toFloat() / (wideW - widthPx))
                requestLayout()
            }
            start()
        }
    }

    fun setOnFocusChanged(handler: (Boolean) -> Unit) {
        onFocusHandler = handler
    }

    fun refresh(poster: String? = posterUrl, art: String? = artUrl, isSettled: Boolean = settled) {
        posterUrl = poster
        artUrl = art
        settled = isSettled
        if (wantWide) widen() // ChadFlix: the backdrop came: the focused card widens now
        if (wanted) load()
    }

    fun setNewEpisodes(count: Int) {
        if (shownNewEpisodes == count) return
        shownNewEpisodes = count
        if (continueRow) {
            bindTab()
            setTimeFraction(timeWideFraction)
        } else renderBadge()
    }

    private fun renderBadge(label: CharSequence? = cardBadgeLabel(grid, finished, shownNewEpisodes), friend: Boolean = false) {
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
        view.alpha = 1f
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

    private class Picture(val url: String, val view: ImageView, val fallback: String? = null)
    private var watchlistPictures: List<Picture>? = null

    /** Give a collection its own face while retaining the rail's focus ring and image lifecycle. */
    fun showWatchlist(list: Watchlist?, count: String, collage: List<Meta>? = null, placeholder: String? = null) {
        val reload = wanted
        if (watchlistPictures != null) unload()
        face.removeAllViews()
        face.setBackgroundColor(if (collage == null) Screen.CARD_PLACEHOLDER else HomeStyle.PLACEHOLDER)
        val pictures = LinearLayout(screen)
        val footerHeight = screen.dp(if (collage == null) 34 else 32)
        val fan = if (collage == null) FrameLayout(screen) else null
        face.addView(fan ?: pictures, LayoutParams(-1, -1).apply { bottomMargin = footerHeight })
        val urls = collage?.mapNotNull { film -> (film.letterboxdPoster?.picture ?: film.poster)?.let { it to film.letterboxdPoster?.wrapper } }
            ?: list?.items.orEmpty().asSequence().mapNotNull { it.poster?.takeIf(String::isNotBlank) }.take(3).map { it to null }.toList()
        val seam = if (collage != null) screen.dp(1) else 0
        val loading = collage != null && count.isEmpty() && placeholder == null
        val cells = if (loading) 4 else urls.size
        val grid = cells == 4
        if (grid) pictures.orientation = LinearLayout.VERTICAL
        if (collage != null && cells > 0) pictures.setBackgroundColor(HomeStyle.BLACK)
        val images = ArrayList<Picture>(cells)
        var strip = pictures
        for (i in 0 until cells) {
            if (grid && i % 2 == 0) {
                strip = LinearLayout(screen)
                pictures.addView(strip, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = if (i == 0) 0 else seam })
            }
            val view = ImageView(screen).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                if (collage != null) setBackgroundColor(HomeStyle.PLACEHOLDER)
            }
            if (fan == null) {
                strip.addView(view, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = if (i % 2 == 0) 0 else seam })
            } else {
                val side = when (i) { 1 -> -1; 2 -> 1; else -> 0 }
                val pair = cells == 2
                val width = screen.dp(when { pair && i == 0 -> 48; pair -> 46; side == 0 -> 50; else -> 44 })
                val height = screen.dp(when { pair && i == 0 -> 72; pair -> 69; side == 0 -> 75; else -> 66 })
                view.background = screen.rounded(HomeStyle.PLACEHOLDER, 4)
                view.clipToOutline = true
                view.pivotX = width / 2f
                view.pivotY = height.toFloat()
                view.rotation = when { pair && i == 0 -> 4f; pair -> -6f; else -> side * 8f }
                view.translationX = (if (pair && i == 1) -screen.dp(20) else if (pair) screen.dp(19) else side * screen.dp(33)).toFloat()
                if (side != 0) view.setColorFilter(Color.argb(if (pair) FAN_PAIR_ALPHA else FAN_SIDE_ALPHA, 0, 0, 0), android.graphics.PorterDuff.Mode.SRC_ATOP)
                fan.addView(view, 0, LayoutParams(width, height, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = -screen.dp(3)
                })
            }
            urls.getOrNull(i)?.let { (url, fallback) -> images.add(Picture(url, view, fallback)) }
        }
        if (fan != null && list != null && images.isEmpty()) {
            fan.addView(View(screen).apply {
                background = screen.rounded(Screen.CARD_PLACEHOLDER, Screen.CARD_RADIUS).apply {
                    setStroke(screen.dp(1), Screen.TEXT_3, screen.dp(5).toFloat(), screen.dp(3).toFloat())
                }
            }, LayoutParams(screen.dp(50), screen.dp(68), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = screen.dp(4) })
        }
        watchlistPictures = images
        if (!placeholder.isNullOrEmpty()) pictures.addView(screen.text(placeholder, 12f, bold = true, color = HomeStyle.LABEL_GREY)
            .apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -1))
        if (list == null && collage == null) {
            face.background = screen.rounded(Screen.CARD_PLACEHOLDER, Screen.CARD_RADIUS).apply {
                setStroke(screen.dp(1), Screen.TEXT_3, screen.dp(5).toFloat(), screen.dp(3).toFloat())
            }
            face.addView(screen.text("+\n$titleName", Screen.BODY, bold = true).apply { gravity = Gravity.CENTER }, LayoutParams(-1, -1))
        } else {
            val footer = LinearLayout(screen).apply {
                gravity = Gravity.CENTER_VERTICAL
                val inset = screen.dp(if (fan != null) 10 else 8)
                setPadding(inset, 0, inset, 0)
                if (fan != null) setBackgroundColor(HomeStyle.PLACEHOLDER)
                addView(screen.text(titleName, if (fan != null) Screen.SMALL else 12f, bold = true, color = if (fan != null) Screen.TEXT else HomeStyle.WHITE).apply {
                    if (collage != null && paint.measureText(titleName) > widthPx - screen.dp(16)) textSize = 10f
                    setSingleLine(); ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (list != null) addView(screen.text(java.text.NumberFormat.getIntegerInstance().format(list.items.size), Screen.SMALL, color = Screen.TEXT_2),
                    LinearLayout.LayoutParams(-2, -2).apply { marginStart = screen.dp(6) })
            }
            face.addView(footer, LayoutParams(-1, footerHeight, Gravity.BOTTOM))
            contentDescription = listOf(titleName, placeholder ?: count).filter { it.isNotEmpty() }.joinToString(", ")
        }
        face.alpha = 1f
        if (reload) load()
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
        Images.load(url, image, widthPx, orElse = posterFallback, failed = { shownUrl = null }) {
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

    /** On screen (or nearly): show the title until its picture is ready. */
    fun load() {
        bindTileIfNeeded()
        watchlistPictures?.let { pictures ->
            if (!wanted) pictures.forEach {
                if (it.view.parent is FrameLayout) {
                    val cached = Images.cachedBitmap(it.url, screen.dp(HomeStyle.CARD_W))
                    if (cached != null) it.view.setImageBitmap(cached)
                    else Images.load(it.url, it.view, screen.dp(HomeStyle.LIST_CARD_W))
                } else Images.load(it.url, it.view, if (pictures.size == 1) widthPx else widthPx / 2, orElse = it.fallback)
            }
            wanted = true
            return
        }
        wanted = true
        if (needsCardMeta(live, wide, posterUrl, artUrl)) {
            onRequestMeta?.invoke()
        }
        val url = artUrl.takeIf { expanded } ?: pickCardImageUrl(live, wide, settled, posterUrl, artUrl) ?: run {
            if (live) face.background = screen.glass(Screen.CARD_RADIUS)
            nameView.visibility = View.VISIBLE
            face.alpha = 1f
            return
        }
        val backdrop = expanded && url == artUrl
        if (url == shownUrl && backdrop == shownWide) return // the same picture at the same size (a widened card's is bigger)
        shownUrl = url
        shownWide = backdrop
        face.animate().cancel()
        face.alpha = 0f
        loadUrl(url, retry = retryOnFailure)
    }

    /** ChadFlix: the poster [load] would show, decoded ahead into memory under the same key (Home's rest preload). */
    fun prefetch(still: () -> Boolean): Boolean {
        if (wanted || expanded || watchlistPictures != null) return false
        val url = pickCardImageUrl(live, wide, settled, posterUrl, artUrl) ?: return false
        if (Images.cached(url, posterWidth)) return false
        Images.prefetch(url, posterWidth, still = still)
        return true // asked for (Home's rest preload counts them)
    }

    private val posterWidth get() = if (home) widthPx else (widthPx * Screen.CARD_GROW).toInt()

    private fun loadUrl(url: String, retry: Boolean) {
        // ChadFlix home cards don't grow: decoded at their own width (as Home prefetches them); a widened card's backdrop
        // at its own, kept with the full-screen art rather than pushing posters out.
        val backdrop = expanded && url == artUrl
        val imageWidth = if (backdrop) wideW else posterWidth
        image.animate().cancel()
        image.alpha = 1f
        if (!Images.cached(url, imageWidth, wide = backdrop) && (grid || live)) {
            nameView.visibility = View.VISIBLE
            face.alpha = 1f
        }
        var now = true // from memory: no fade, it's simply there
        val fallbackArt = posterFallback?.takeIf { url == posterUrl } ?: artUrl?.takeIf { it != url && !wide }
        Images.load(url, image, imageWidth, orElse = fallbackArt, wide = backdrop, failed = {
            if (retryOnFailure) {
                android.util.Log.w("Alder", "search poster failed: ${android.net.Uri.parse(url).host ?: "none"}" +
                    if (retry) ", trying again" else "")
            }
            if (retry) {
                postDelayed({ if (isAttachedToWindow && shownUrl == url) loadUrl(url, retry = false) }, 2_000L)
            } else if (onImageFailed != null) onImageFailed?.invoke()
            else {
                if (live) face.background = screen.glass(Screen.CARD_RADIUS)
                nameView.visibility = View.VISIBLE
                face.alpha = 1f
            }
        }) {
            if (live) fitLogo()
            val showTitle = (posterFallback == null || image.tag != posterFallback) && cardNeedsTitle(live, wide, image.tag as? String, posterUrl)
            if (showTitle) titleShade.visibility = View.VISIBLE
            else if (titleShadeMade.isInitialized()) titleShade.visibility = View.GONE
            if (showTitle || nameMade.isInitialized()) nameView.visibility = if (showTitle) View.VISIBLE else View.INVISIBLE
            if (expanded) logoUrl?.let { logo ->
                Images.load(logo, logoView, wideW / 2, look = Images.cardLogo) {
                    val b = (logoView.drawable as? BitmapDrawable)?.bitmap
                    if (expanded && b != null) {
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
            if (!now && fadeIn) {
                image.alpha = 0f
                screen.run { image.enter(Screen.QUICK_MS) }.alpha(1f).start()
            }
            onPreviewData?.invoke()
            if (isFocused && ring == null) screen.run { lift(true, if (grid) Screen.GRID_GROW else Screen.CARD_GROW, shadow = liftShadow) }
        }
        now = false
    }

    /** Far off screen: release decoded drawable. */
    fun unload() {
        watchlistPictures?.let { pictures ->
            if (wanted) pictures.forEach { it.view.tag = null; it.view.setImageDrawable(null) }
            wanted = false
            return
        }
        if (!wanted && shownUrl == null && image.drawable == null) return
        wanted = false
        shownUrl = null
        face.animate().cancel()
        image.animate().cancel()
        image.tag = null
        image.setImageDrawable(null)
        image.setPadding(0, 0, 0, 0)
        if (logoMade.isInitialized()) logoView.run { tag = null; setImageDrawable(null) } // ChadFlix: logos let go too
        face.background = null
        face.alpha = 0f
    }

    private fun fitLogo() {
        val bitmap = (image.drawable as? BitmapDrawable)?.bitmap ?: return
        val logo = isLogoImage(bitmap.hasAlpha(), bitmap.width, bitmap.height, widthPx, heightPx)
        image.scaleType = if (logo) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        val inset = if (logo) screen.dp(if (wide) 8 else 14) else 0
        image.setPadding(inset, inset, inset, inset)
        face.background = if (logo) screen.glass(Screen.CARD_RADIUS) else null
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

    fun appendCard(card: MediaCardView) {
        val index = cards.size
        cards += card
        strip.addView(card, LinearLayout.LayoutParams(card.widthPx, card.heightPx).apply {
            if (index > 0) marginStart = cardGapPx
        })
    }

    fun selectIndex(index: Int) {
        if (index in cards.indices) selected = index
    }

    fun focusSelected() = cards.getOrNull(selected)?.requestFocus() ?: false

    fun showVisibleCards() {
        if (!cullLeft) return
        val x = scroller.scrollX
        cards.forEach { card ->
            card.show(isCardVisibleInRail(card.isFocused, card.left, card.right, x, scroller.width, paddingStartPx, cullLeft))
        }
    }

    /** [widenBy]: ChadFlix, how much wider the card is about to be (the row's end stops later by that much). */
    // pinAt: ChadFlix, the card the row scrolls to; snap: ChadFlix, no glide (a card came in or went out wide at once):
    // the row goes there now and again after its next layout, so the width change can't make it jump or clip.
    fun scrollToCard(index: Int, widenBy: Int = 0, pinAt: Int = index, snap: Boolean = false): Int {
        selected = index
        anim?.cancel()
        val startScroll = scroller.scrollX
        val stripW = if (widenBy <= 0) strip.width else
            strip.paddingLeft + strip.paddingRight + cards.sumOf { it.widthPx } + cardGapPx * (cards.size - 1) + widenBy
        val targetScroll = railTargetScroll(pinAt, stepPx, stripW, scroller.width)
        if (cullLeft) showVisibleCards()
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
        val glideTime = rowGlideDuration(held, wideMotion, ViewConfiguration.getKeyRepeatDelay().toLong())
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

    fun hasCardsBeyond(targetScroll: Int, rightMarginPx: Int): Boolean =
        cards.any { it.right - targetScroll > scroller.width - rightMarginPx }
}
