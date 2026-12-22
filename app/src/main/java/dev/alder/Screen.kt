package dev.alder

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * A person's picture in a circle (cast faces, Directors & Cast). TMDb's profile pictures are 2:3 portraits with the
 * head near the top, so a centred crop cut off the forehead: this one fills the circle across the picture's width and
 * keeps its top, dropping only [TOP_TRIM] of what doesn't fit from above.
 */
class FaceView(context: Context) : ImageView(context) {
    init { scaleType = ScaleType.MATRIX }

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    private fun fit() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth
        val dh = d.intrinsicHeight
        if (width == 0 || height == 0 || dw <= 0 || dh <= 0) return
        val scale = maxOf(width.toFloat() / dw, height.toFloat() / dh)
        imageMatrix = android.graphics.Matrix().apply {
            setScale(scale, scale)
            postTranslate((width - dw * scale) / 2f, -(dh * scale - height) * TOP_TRIM)
        }
    }

    companion object {
        private const val TOP_TRIM = 0.15f // of the overflow: a little air above the hair, the chin still in

        /**
         * This crop painted once, off the main thread, into a [size] px circle (sRGB, transparent outside it, antialiased),
         * so a view draws it as a plain picture: no live oval clip, whose first draw after install compiles a shader in that
         * frame (Calendar fix 5). Then on the GPU, uploaded here like the pictures it stands in for.
         */
        internal fun circle(src: Bitmap, size: Int): Bitmap {
            val scale = maxOf(size.toFloat() / src.width, size.toFloat() / src.height)
            val shader = android.graphics.BitmapShader(src, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
            shader.setLocalMatrix(android.graphics.Matrix().apply {
                setScale(scale, scale)
                postTranslate((size - src.width * scale) / 2f, -(src.height * scale - size) * TOP_TRIM)
            })
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            Canvas(out).drawOval(RectF(0f, 0f, size.toFloat(), size.toFloat()),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
            src.recycle()
            return out.copy(GPU_BITMAP, false)?.also { out.recycle() } ?: out
        }
    }
}

/** Keeps text readable straight on art: a soft dark shadow instead of a panel over the picture. */
fun TextView.onArt() = apply { setShadowLayer(resources.displayMetrics.density * 8, 0f, resources.displayMetrics.density, 0xCC000000.toInt()) }

internal fun filmGlow(pixels: IntArray): Int {
    require(pixels.isNotEmpty())
    val red = pixels.sumOf { it ushr 16 and 255 } / pixels.size
    val green = pixels.sumOf { it ushr 8 and 255 } / pixels.size
    val blue = pixels.sumOf { it and 255 } / pixels.size
    val lightness = (maxOf(red, green, blue) + minOf(red, green, blue)) / 2f
    val scale = if (lightness > 178.5f) 178.5f / lightness else 1f
    return (0x8C shl 24) or ((red * scale).toInt() shl 16) or ((green * scale).toInt() shl 8) or (blue * scale).toInt()
}

// Hardware (GPU) bitmaps came in Android 8. Before it Bitmap.Config.HARDWARE does not exist, and touching it crashed
// Alder on Android 6 and 7, so older TVs keep pictures in ordinary memory.
internal val GPU_BITMAP: Bitmap.Config = if (android.os.Build.VERSION.SDK_INT >= 26) Bitmap.Config.HARDWARE else Bitmap.Config.ARGB_8888
internal fun Bitmap.onGpu() = android.os.Build.VERSION.SDK_INT >= 26 && config == Bitmap.Config.HARDWARE
/** This picture moved to GPU memory (Android 8+), the original recycled; older Android keeps it as it is. */
internal fun Bitmap.toGpu(): Bitmap =
    if (android.os.Build.VERSION.SDK_INT >= 26) copy(Bitmap.Config.HARDWARE, false)?.also { recycle() } ?: this else this

/**
 * A [w] x [h] copy of [src]'s pixels, or null. Decoded art is often a hardware bitmap, which can't be read: scaling
 * keeps it hardware, so the small copy is moved to software before reading. Every pixel sample goes through here.
 */
internal fun samplePixels(src: Bitmap, w: Int, h: Int): IntArray? = runCatching {
    val small = Bitmap.createScaledBitmap(src, w, h, true)
    val soft = if (small.onGpu()) small.copy(Bitmap.Config.ARGB_8888, false) else small
    IntArray(w * h).also { soft.getPixels(it, 0, w, 0, 0, w, h) }
        .also { if (small !== src) small.recycle(); if (soft !== small) soft.recycle() }
}.getOrNull()

internal fun brightLeft(pixels: IntArray, width: Int): Boolean {
    require(width > 0 && pixels.isNotEmpty() && pixels.size % width == 0)
    val left = maxOf(1, width / 2)
    val luminance = pixels.indices.filter { it % width < left }.sumOf {
        val color = pixels[it]
        (color ushr 16 and 255) * 0.2126 + (color ushr 8 and 255) * 0.7152 + (color and 255) * 0.0722
    }
    return luminance / (left * (pixels.size / width) * 255) > 0.5
}

/**
 * ChadFlix: how much of [SHADE_FULL] a title's left side needs, 0 to 1. The mean of each sampled pixel's brightest
 * channel over the left half, so saturated art (Her's red) counts as bright, which luma didn't: 0.25 and under gets
 * today's light fade, 0.70 and over the full one. Busy art (lettering, faces: owner A-018, "only on bright art") needs it
 * too: the mean step between neighbouring samples, 0.07 and under none, 0.13 and over the full shade (16 x 24 samples),
 * eased in as the art brightens from 0.25 to 0.35, so there is no jump from none to full at one brightness.
 */
internal fun leftShadeStrength(pixels: IntArray, width: Int): Float {
    require(width > 0 && pixels.isNotEmpty() && pixels.size % width == 0)
    val left = maxOf(1, width / 2)
    val rows = pixels.size / width
    fun v(x: Int, y: Int) = pixels[y * width + x].let { c -> maxOf(c ushr 16 and 255, c ushr 8 and 255, c and 255) }
    var sum = 0L; var steps = 0L; var pairs = 0
    for (y in 0 until rows) for (x in 0 until left) {
        val here = v(x, y)
        sum += here
        if (x + 1 < left) { steps += kotlin.math.abs(here - v(x + 1, y)); pairs++ }
        if (y + 1 < rows) { steps += kotlin.math.abs(here - v(x, y + 1)); pairs++ }
    }
    val vivid = sum.toFloat() / (left * rows * 255)
    if (vivid <= 0.25f) return 0f // dark art keeps today's light fade
    val busy = if (pairs == 0) 0f else steps.toFloat() / (pairs * 255)
    val bright = ((vivid - 0.25f) / 0.10f).coerceIn(0f, 1f)
    return maxOf((vivid - 0.25f) / 0.45f, ((busy - 0.07f) / 0.06f).coerceIn(0f, 1f) * bright).coerceIn(0f, 1f)
}

/**
 * ChadFlix: a logo too dim to read, one rule everywhere (title page, Home's widened card, the player's Info; Severance's
 * dark red, tv5-second): its inked pixels' (over half opaque) average brightness as the eye weighs it (red and blue count
 * less than green) is under a fifth. A vivid red logo stays; a deep blue one, hard to read on the dark page, doesn't.
 */
internal fun dimInk(pixels: IntArray): Boolean {
    var ink = 0; var light = 0L
    for (c in pixels) if (c ushr 24 > 127) { ink++; light += (2126L * (c ushr 16 and 255) + 7152L * (c ushr 8 and 255) + 722L * (c and 255)) / 10000 }
    return ink > 0 && light < ink * 255L / 5
}

/** The left shade's alpha every 10% across the screen: today's light fade, and the full one for bright art. */
internal val SHADE_LIGHT = intArrayOf(235, 188, 141, 94, 47, 0, 0, 0, 0, 0, 0)
internal val SHADE_FULL = intArrayOf(240, 235, 230, 224, 217, 184, 109, 34, 0, 0, 0)

internal fun leftShadeColors(strength: Float) =
    IntArray(SHADE_LIGHT.size) { Math.round(SHADE_LIGHT[it] + strength * (SHADE_FULL[it] - SHADE_LIGHT[it])) shl 24 or 0x0E0C0A }

/**
 * ChadFlix: Large text: the TV's own font size (Android TV's Large is 1.15, Largest 1.3) or the app's Settings › Text and
 * Poster Size: Large ([Settings.uiScale], which grows dp and sp together). Either takes a line from a long plot.
 */
internal fun isLargeText(fontScale: Float, uiScale: Float) = fontScale > 1f || uiScale > 1f

/** What every screen shares: the signed-in account, background work, and the few view helpers the plain UI uses. */
abstract class Screen : Activity() {
    protected val main = Handler(Looper.getMainLooper())
    /** The Stremio account of the profile in use. */
    protected val authKey: String? get() = Profiles.active(this)?.authKey

    /** The Settings › Text and poster size this screen was built with; a different one rebuilds it (see onResume). */
    private var builtScale = 1f
    /** ChadFlix: Large text here, from the TV's font size or the app's own Text and Poster Size ([isLargeText]). */
    internal val largeText get() = isLargeText(resources.configuration.fontScale, builtScale)

    /**
     * Settings › Language › App language, for TVs without Android 13's per-app language page (it applies it itself),
     * and Settings › Text and poster size: the screen's density grows, so text, posters, glass and spacing all grow
     * together and keep the House Lights proportions (rows show fewer posters, each one bigger).
     */
    override fun attachBaseContext(newBase: Context) {
        val config = android.content.res.Configuration(newBase.resources.configuration)
        var changed = false
        if (android.os.Build.VERSION.SDK_INT < 33) {
            val lang = Settings.appLanguage(newBase)
            @Suppress("DEPRECATION") val locale = if (lang.isEmpty()) config.locale else java.util.Locale.forLanguageTag(lang)
            java.util.Locale.setDefault(locale) // language names and dates follow it too
            if (lang.isNotEmpty()) { config.setLocale(locale); changed = true }
        }
        builtScale = Settings.uiScale(newBase)
        if (builtScale != 1f) { config.densityDpi = (config.densityDpi * builtScale).toInt(); changed = true }
        super.attachBaseContext(if (changed) newBase.createConfigurationContext(config) else newBase)
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        ProgramCache.start(this)
        if (Http.saved != null) return
        // Pictures load many at a time from a few hosts: keep enough connections open to reuse (Android keeps 5).
        System.setProperty("http.maxConnections", "16")
        // Disk cache for pictures (and anything else whose server allows caching), and last time's answers.
        android.net.http.HttpResponseCache.install(java.io.File(cacheDir, "http"), 250L * 1024 * 1024)
        Http.saved = java.io.File(cacheDir, "answers")
        Http.userAgent = "Alder/${Updates.mine(this)} (Android ${android.os.Build.VERSION.RELEASE}; ${android.os.Build.MODEL})"
    }

    override fun onDestroy() {
        phoneEntry?.close()
        phoneEntry = null
        frostHosts.clear()
        main.removeCallbacksAndMessages(null)
        news?.dismiss()
        super.onDestroy()
    }

    /**
     * Downloads [release] and hands it to Android's installer. Alder closes to be replaced and doesn't open again by
     * itself, so the viewer is told first. Without permission to install apps, Android's page for it opens, and the
     * install goes on when the viewer comes back with it allowed; a TV without that page gets the steps instead.
     */
    protected fun installUpdate(release: Updates.Release) {
        if (!Updates.canInstall(this)) {
            pendingInstall = release
            if (!Updates.askToInstall(this)) {
                pendingInstall = null
                choose(getString(R.string.updates_allow_title), listOf(getString(R.string.action_ok)),
                    getString(R.string.updates_allow_steps)) {}
            }
            return
        }
        android.widget.Toast.makeText(this, getString(R.string.updates_downloading, release.version),
            android.widget.Toast.LENGTH_LONG).show()
        background({ Updates.install(applicationContext, release) }) { r ->
            if (r.isFailure) choose(getString(R.string.updates_download_failed), listOf(getString(R.string.action_ok)),
                getString(R.string.updates_download_failed_desc)) {}
        }
    }

    // An update waiting on the TV's permission to install apps: it goes on when the viewer comes back with it allowed.
    private var pendingInstall: Updates.Release? = null

    /**
     * ChadFlix: this screen has cards [CinemaOnly.mark]s; they follow a changed verdict at once, and when the screen is
     * back, the focused one too (nothing moves then).
     */
    internal var cinemaCards = false
    private val remark = Runnable { if (cinemaCards) CinemaOnly.remark(window.decorView); verdictsChanged() }
    /** A film's [CinemaOnly] verdict changed (the title page swaps Play and Notify Me). */
    internal open fun verdictsChanged() {}
    private val cinemaChanged = { main.removeCallbacks(remark); main.post(remark); Unit }

    override fun onResume() {
        super.onResume()
        resumedNow = true
        ProgramCache.awaitFrame(window.decorView)
        NotifyMe.screen = this
        NotifyMe.restore()
        CinemaOnly.onChange = cinemaChanged
        Watched.hiding = Settings.hideWatched(this) // ChadFlix: Settings › Hide Watched Movies, this profile's
        if (cinemaCards) CinemaOnly.remark(window.decorView, focused = true)
        CinemaOnly.recheck() // ChadFlix: a film whose check fell due while the TV slept (its streaming day) is asked now
        if (this !is PlayerActivity && android.os.Build.VERSION.SDK_INT >= 29) warmTicks.post(warmUploader)
        if (Settings.uiScale(this) != builtScale) return recreate() // the size changed while this screen was behind
        val release = pendingInstall ?: return
        pendingInstall = null
        if (Updates.canInstall(this)) installUpdate(release)
    }

    internal var notifyStore: NotifyStore? = null
    internal open fun notifyChanged() {}

    /** The top bar's bell (Home, Search, Calendar), and the Notification Center once it has been opened here. */
    internal var bell: Bell? = null
    internal var center: NotifyCenter? = null
    /** This screen's standing system error, kept while another screen is in front ([NotifyMe.problem]). */
    internal var problem: NotifyMe.Problem? = null
    /** The failure last read out to a screen reader ([announceProblem]). */
    internal var said: String? = null
    /** A box stands over the page (Search's Filters): a system error waits behind it. */
    internal open val boxOpen: Boolean get() = false
    /**
     * Whether [key] (Up or Down) from [focus] crosses the strip under the top bar, between the bar and the page's first
     * row, where a system error's line waits.
     */
    internal open fun underBar(focus: View, key: Int): Boolean = false
    /** The center has just opened over this screen: nothing under the scrim needs to play. */
    internal open fun centerOpened() {}

    /**
     * The Notification Center and the banner take the remote before the screen's own keys: screens that steer keys
     * themselves ask this first. [ate]: a key they handled lets go here too, never reaching the screen after the center shut.
     */
    private var ate = -1
    private var asked = false // this key has been through [notifyKeys] already (a screen asked first, then called super)
    internal fun notifyKeys(e: KeyEvent): Boolean {
        asked = true
        if (e.action == KeyEvent.ACTION_UP && e.keyCode == ate) { ate = -1; return true }
        val handled = center?.takeIf { it.open }?.key(e) ?: NotifyMe.key(this, e)
        // A press it didn't take: an eaten key's lift that never came (OK that opened a title page) is forgotten.
        if (e.action == KeyEvent.ACTION_DOWN) ate = if (handled) e.keyCode else -1
        return handled
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val again = asked
        asked = false
        return !again && notifyKeys(event).also { asked = false } || super.dispatchKeyEvent(event)
    }

    override fun onPause() {
        NotifyMe.leave(this)
        notifyStore = null
        resumedNow = false
        if (CinemaOnly.onChange === cinemaChanged) CinemaOnly.onChange = null
        main.removeCallbacks(remark)
        warmTicks.removeCallbacks(warmUploader)
        focusLeaving() // left before Android ever gave this window the focus, it sends no "lost" to undo [focusBack]
        super.onPause()
    }

    override fun startActivityForResult(intent: android.content.Intent, requestCode: Int, options: android.os.Bundle?) {
        super.startActivityForResult(intent, requestCode, options)
        focusLeaving() // every startActivity comes through here; after it, so a start that throws keeps the focus
    }

    /** Runs [work] off the main thread and hands its result back on it, unless the screen is gone. */
    protected fun <T> background(work: () -> T, executor: Executor = pool, done: (Result<T>) -> Unit) {
        executor.execute {
            val result = runCatching(work)
            main.post { if (!isDestroyed) done(result) }
        }
    }

    // Read once for the whole app, not per screen: Inter alone is 870 KB, read twice, on the main thread.
    private val fonts get() = loadedFonts ?: Fonts(applicationContext.assets).also { loadedFonts = it }
    internal val heavyFace get() = fonts.bold
    internal val mediumFace get() = fonts.medium
    internal val semiBoldFace get() = fonts.semiBold

    /** Shared House Lights typography. */
    /** A plot: pure white (D13), and cut at a whole word when it doesn't fit ([PlotText]). */
    internal fun plotText(value: String, sp: Float) = text(value, sp, color = HomeStyle.WHITE, view = PlotText(this))

    internal fun text(value: String, sp: Float, bold: Boolean = false, color: Int = TEXT, serif: Boolean = false,
                      view: TextView = TextView(this)) =
        view.apply {
            text = value
            textSize = sp
            setTextColor(color)
            typeface = if (bold || serif) fonts.semiBold else fonts.medium // ChadFlix: Alder's serif headings in Inter too
            if (textWiden != 1f) textScaleX = textWiden
            LEADING[sp]?.let { lineStep(it) }
        }

    /** Lines [lead] sp apart, baseline to baseline, at the view's current size and face. */
    internal fun TextView.lineStep(lead: Float) {
        val want = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, lead, resources.displayMetrics)
        setLineSpacing(want - paint.getFontMetricsInt(null), 1f)
    }

    /** One line of small text over a picture (a card's foot, the time under Next Episode): shadowed, ending in an ellipsis. */
    internal fun footText(sp: Float, bold: Boolean, color: Int) = text("", sp, bold, color).onArt().apply {
        setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false; setLineSpacing(0f, 1f)
    }

    internal fun text(words: Int, sp: Float, bold: Boolean = false, color: Int = TEXT, serif: Boolean = false) =
        text(getString(words), sp, bold, color, serif)

    protected fun caps(value: String, color: Int = TEXT_2) = text(value.uppercase(), LABEL_SP, bold = true, color = color).apply {
        letterSpacing = LABEL_TRACK
    }

    protected fun caps(words: Int, color: Int = TEXT_2) = caps(getString(words), color)

    internal fun newCountLabel(count: Int) = plural(R.plurals.lbx_new_count, count)

    /** [count] in the plural form the viewer's language needs ("1 season", "5 seasons"). */
    protected fun plural(words: Int, count: Int, vararg more: Any): String =
        resources.getQuantityString(words, count, count, *more)

    /** A count's red circle on [tab]'s mark, as on the bell ([cornerBadge]). INVISIBLE at zero: nothing moves. */
    internal fun placeBadge(tab: TextView, badge: TextView) {
        val navBar = tab.parent as View
        badge.alpha = if (tab.visibility == View.VISIBLE) 1f else 0f
        cornerBadge(badge, tab, navBar.left + tab.left, navBar.top + tab.top)
    }

    /**
     * A red count circle over the top-end corner of an 18 dp mark centred in [slot] (the bell, the Letterboxd tab), whose
     * start is at [left], [top] in the circle's parent: 23 dp in from the slot's start, 9 dp above the mark.
     */
    internal fun cornerBadge(badge: View, slot: View, left: Int, top: Int) {
        val rtl = slot.layoutDirection == View.LAYOUT_DIRECTION_RTL // as laid out: this app doesn't mirror (no supportsRtl)
        badge.x = (if (rtl) left + slot.width - dp(23) - badge.width else left + dp(23)).toFloat()
        badge.y = (top + (slot.height - dp(GLYPH_DP.toInt())) / 2 - dp(9)).toFloat()
    }

    /**
     * Search, Ask AI and Calendar keep Home's friend count snapshot outside the measured tab names. The bell's unread count
     * is read on resume and on every change ([refresh]), so a notice read meanwhile shows here too.
     */
    internal inner class BarBadges(header: FrameLayout, private val nav: LinearLayout) {
        // Above the names: Ask AI's focused name draws its own white pill, which would cover a badge drawn under it.
        private var friendsCount = intent.getIntExtra("friendsBadge", 0) // Home's snapshot; TalkBack says the exact count
        private val friends = countBadge(header).apply { text = FriendsBadge.label(friendsCount); above() }

        private fun TextView.above() { outlineProvider = null; translationZ = 1f } // no shadow, no layout

        private fun position(id: String, badge: TextView) {
            val tab = nav.findViewWithTag<TextView>(id)
            badge.visibility = if (tab != null && badge.text.isNotEmpty()) View.VISIBLE else View.INVISIBLE
            if (tab != null) placeBadge(tab, badge)
        }

        init {
            header.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> position("letterboxd", friends) }
        }

        /** "Letterboxd, 3 New" while there's news, else the plain name, as Home's tab says it. */
        private fun describe(tab: TextView, count: Int) {
            tab.contentDescription = if (count > 0) "${tab.words()}, ${newCountLabel(count)}" else tab.words()
        }

        /** The friend count from Home, and the bell's unread rows, as Home counts them. */
        fun refresh() {
            friends() // a reused Calendar: Home's count may have changed meanwhile
            bell?.show(NotifyLog.unread(NotifyMe.store(this@Screen)))
        }

        /** The friend circle and its TalkBack count from the current intent. */
        private fun friends() {
            val count = intent.getIntExtra("friendsBadge", 0)
            if (count == friendsCount) return
            friendsCount = count
            friends.text = FriendsBadge.label(count)
            val tab = nav.findViewWithTag<TextView>("letterboxd") ?: return
            describe(tab, count)
            position("letterboxd", friends)
        }

        fun name(key: String, words: String) = text(words, HomeStyle.TAB_SP, color = HomeStyle.WHITE).apply {
            id = View.generateViewId()
            tag = key
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(5), dp(16), dp(5))
            isFocusable = true
            if (key == "calendar") calendarMark()
            if (key == "letterboxd") { letterboxdMark(); describe(this, friendsCount) }
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) }
        }
    }

    internal fun countBadge(header: FrameLayout) = text("", LABEL_SP, color = Color.BLACK).apply {
        typeface = heavyFace
        fontFeatureSettings = "'tnum'"
        textDirection = View.TEXT_DIRECTION_LTR
        gravity = Gravity.CENTER
        includeFontPadding = false
        minWidth = dp(16)
        setPadding(dp(4), 0, dp(4), 0)
        background = rounded(HomeStyle.LIST_RED, 8)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.INVISIBLE
        header.addView(this, FrameLayout.LayoutParams(-2, dp(16), Gravity.START or Gravity.TOP))
    }

    protected fun column(gravity: Int, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false // focused pills and pictures grow past their own bounds
        this.gravity = gravity
        // Wrap-content by default: a vertical LinearLayout would otherwise stretch every child to full width.
        views.forEach { addView(it, it.layoutParams ?: wrap()) }
    }

    protected fun <V : View> V.marginTop(top: Int) = apply { layoutParams = wrap().apply { topMargin = dp(top) } }

    protected fun wrap() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)

    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private var windowShade: View? = null
    private var windowArt: ImageView? = null
    private var shadeSource: Bitmap? = null

    /** The left shade is for text over bare art; a screen that puts its text on glass can lift it off the art. */
    protected fun leftShade(on: Boolean) {
        windowShade?.enter()?.alpha(if (on) 1f else 0f)?.start()
    }

    private fun updateWindowShade() {
        val art = (windowArt?.drawable as? BitmapDrawable)?.bitmap ?: return
        if (art === shadeSource) return
        shadeSource = art
        // Sampled off the main thread: reading a hardware bitmap back from the GPU stalls it for several ms.
        background({ samplePixels(art, 16, 24)?.let { leftShadeStrength(it, 16) } }) { r ->
            val strength = r.getOrNull() ?: return@background
            if (art !== shadeSource || strength == 0f) return@background // dark art: today's light fade stays
            // Bright art: the shade holds dark across the whole text column, as strongly as the art needs.
            // Cross-faded from the light fade, so bright art's shade deepens instead of snapping darker.
            val shade = windowShade ?: return@background
            val deeper = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, leftShadeColors(strength))
            shade.background = shade.background?.let { now ->
                android.graphics.drawable.TransitionDrawable(arrayOf(now, deeper)).apply { isCrossFadeEnabled = true; startTransition(ENTER_MS.toInt()) }
            } ?: deeper
        }
    }

    /** Sharp film art fills the screen; shade stays behind text and the bottom row. [vignette]: darkened edges around the art. */
    protected fun setWindowed(content: View, backdrop: View = View(this).apply { background = mood() },
        vignette: Boolean = true) {
        windowArt = backdrop as? ImageView
        shadeSource = null
        window.setBackgroundDrawable(null) // the scene paints the whole screen
        setContentView(FrameLayout(this).apply {
            addView(backdrop, FrameLayout.LayoutParams(-1, -1))
            windowShade = View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, leftShadeColors(0f))
            }.also { addView(it, FrameLayout.LayoutParams(-1, -1)) }
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xF70E0C0A.toInt(), 0x000E0C0A, 0x000E0C0A))
            }, FrameLayout.LayoutParams(-1, -1))
            addView(View(context).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(0x8C0E0C0A.toInt(), 0x000E0C0A, 0x000E0C0A, 0x000E0C0A, 0x000E0C0A, 0x000E0C0A, 0x000E0C0A))
            }, FrameLayout.LayoutParams(-1, -1))
            if (vignette) for (edge in listOf(GradientDrawable.Orientation.LEFT_RIGHT, GradientDrawable.Orientation.RIGHT_LEFT,
                GradientDrawable.Orientation.TOP_BOTTOM, GradientDrawable.Orientation.BOTTOM_TOP)) {
                addView(View(context).apply {
                    background = GradientDrawable(edge,
                        intArrayOf(0x73000000, 0x00000000, 0x00000000, 0x00000000, 0x00000000))
                }, FrameLayout.LayoutParams(-1, -1))
            }
            addView(content, FrameLayout.LayoutParams(-1, -1))
        })
        updateWindowShade()
    }

    /** A quiet tinted row on the pane (episodes, sources): no edge, no glass of its own. */
    protected fun tile(radiusDp: Int = TILE_RADIUS) = GradientDrawable().apply {
        setColor(0x14FFFFFF)
        cornerRadius = dp(radiusDp).toFloat()
    }

    /** Solid fallback until a title's art is available. */
    private fun mood() = rounded(BASE, 0)

    /** Black on white with the standard 4-module quiet zone, whole pixels per module so it stays sharp. */
    @JvmOverloads
    protected fun qrBitmap(text: String, maxPx: Int, pairing: Boolean = false): Bitmap {
        val m = Qr.encode(text, pairing)
        val n = m.size + 8
        val px = maxOf(1, maxPx / n)
        val bmp = Bitmap.createBitmap(n * px, n * px, Bitmap.Config.RGB_565)
        bmp.eraseColor(TEXT)
        val canvas = Canvas(bmp)
        val paint = Paint().apply { color = BASE }
        for (r in m.indices) for (c in m.indices) if (m[r][c]) {
            canvas.drawRect(((c + 4) * px).toFloat(), ((r + 4) * px).toFloat(), ((c + 5) * px).toFloat(), ((r + 5) * px).toFloat(), paint)
        }
        return bmp
    }

    internal fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radiusDp).toFloat() }

    /** The shade over the art while a movie loads: the player's first frame, and the lobby's last one (its countdown hands off to it). */
    internal fun loadingShade() = FrameLayout(this).apply {
        // Dithered: these long fades over dark art otherwise show their 8-bit steps as bands.
        fun layer(o: GradientDrawable.Orientation, vararg colors: Int) = View(context).apply { background = GradientDrawable(o, colors).apply { setDither(true) } }
        addView(layer(GradientDrawable.Orientation.LEFT_RIGHT, 0xEB0E0C0A.toInt(), 0x990E0C0A.toInt(), 0x330E0C0A), FrameLayout.LayoutParams(-1, -1))
        addView(layer(GradientDrawable.Orientation.BOTTOM_TOP, 0xF70E0C0A.toInt(), 0xB30E0C0A.toInt(), 0x000E0C0A), FrameLayout.LayoutParams(-1, -1))
        addView(layer(GradientDrawable.Orientation.TOP_BOTTOM, 0x8C0E0C0A.toInt(), 0x000E0C0A), FrameLayout.LayoutParams(-1, dp(120), Gravity.TOP))
    }

    internal fun pickerSurface(radiusDp: Int = 14): Drawable = LayerDrawable(arrayOf(
        rounded(0xF01E1A16.toInt(), radiusDp).apply { setStroke(dp(1), GLASS_EDGE) }, Highlight(dp(radiusDp).toFloat())
    ))

    /** House Lights' single glass recipe; focus brightens the face (no rim: dots are the only indicator). */
    /** [radiusDp] may be a fraction: a card's face follows the poster's 6.5 dp corner (D26). */
    internal fun glass(radiusDp: Number, focused: Boolean = false): Drawable {
        val radius = radiusDp.toFloat() * resources.displayMetrics.density
        val face = GradientDrawable().apply {
            setColor(if (focused) GLASS_FOCUSED else GLASS)
            cornerRadius = radius
            setStroke(dp(1), GLASS_EDGE)
        }
        return LayerDrawable(arrayOf(face, Highlight(radius)))
    }

    /** A stable reading surface over moving video, which cannot use the artwork frost. */
    protected fun videoGlass(radiusDp: Int): Drawable =
        LayerDrawable(arrayOf(rounded(VIDEO_GLASS_BASE, radiusDp), glass(radiusDp)))

    /** The glass's top highlight, like CSS `inset 0 1px 0`: a 1 dp sliver that follows the corners and thins out down
     *  their curve, rather than a flat bar that stops short of them and reads as a stray line. */
    private inner class Highlight(private val radius: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GLASS_HIGHLIGHT }
        private var shape = Path()
        override fun onBoundsChange(bounds: Rect) { shape = highlight(RectF(bounds), radius) }
        override fun draw(canvas: Canvas) = canvas.drawPath(shape, paint)
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun highlight(box: RectF, radius: Float): Path {
        val r = minOf(radius, box.height() / 2, box.width() / 2) // as GradientDrawable clamps a pill's radius
        val shape = Path().apply { addRoundRect(box, r, r, Path.Direction.CW) }
        val lower = Path().apply { addRoundRect(RectF(box).apply { offset(0f, dp(1).toFloat()) }, r, r, Path.Direction.CW) }
        return shape.apply { op(lower, Path.Op.DIFFERENCE) }
    }

    protected fun pill(words: Int, icon: Int = 0): TextView = pill(getString(words), icon)

    /** A-811, A-905: a [pill] outlined at rest (the filter pills' face) and filled white only while it has the remote. */
    protected fun TextView.quietPill(): TextView = apply {
        val rest = outlined(SEGMENT, GLASS_EDGE)
        val lit = HomeStyle.pill(HomeStyle.WHITE)
        fun look(has: Boolean) {
            val ink = if (has) HomeStyle.BLACK else HomeStyle.WHITE
            background = if (has) lit else rest
            setTextColor(ink)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(ink) // an icon (Play) follows its words
        }
        look(isFocused)
        setOnFocusChangeListener { v, has -> look(has); v.grow(has, CHIP_GROW).start() }
    }

    /**
     * Glass circle button for a title's secondary actions (↺, like, watchlist, More Like This), laid out as Kodi ChadFlix's:
     * focus turns the circle white with a dark icon; [onFocus] lets the caller show the button's words beside the row.
     */
    protected fun iconButton(
        symbol: String,
        description: String,
        onFocus: (Boolean) -> Unit = {},
        action: () -> Unit,
    ): TextView = object : TextView(this) {
        private val d = resources.displayMetrics.density * ICON_BUTTON_H / 38f // the glyphs were drawn for a 38 dp circle
        private val drawables = HashMap<Int, Drawable?>()
        private fun icon(): Drawable? = TITLE_ICONS[text?.toString()]
            ?.let { res -> drawables.getOrPut(res) { getDrawable(res)?.mutate() } }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = TEXT
            style = Paint.Style.FILL
        }
        private val glyphPath = Path()
        private val glyphBounds = Rect()

        override fun onDraw(canvas: Canvas) {
            val iconDrawable = icon()
            if (iconDrawable != null) {
                val size = (18f * d).toInt()
                val left = (width - size) / 2
                val top = (height - size) / 2
                iconDrawable.setBounds(left, top, left + size, top + size)
                iconDrawable.setTint(currentTextColor)
                iconDrawable.draw(canvas)
                return
            }
            val s = text?.toString().orEmpty()
            if (s.isEmpty()) return
            val cx = width / 2f
            val cy = height / 2f
            strokePaint.color = currentTextColor
            fillPaint.color = currentTextColor
            when (s) {
                "↺" -> {
                    val r = 5.8f * d
                    strokePaint.strokeWidth = 1.6f * d
                    canvas.drawArc(RectF(cx - r, cy - r, cx + r, cy + r), -135f, 285f, false, strokePaint)
                    val ax = cx - 4.1f * d
                    val ay = cy - 4.1f * d
                    glyphPath.reset()
                    glyphPath.moveTo(ax, ay - 2.8f * d)
                    glyphPath.lineTo(ax, ay + 0.4f * d)
                    glyphPath.lineTo(ax + 3.2f * d, ay + 0.4f * d)
                    canvas.drawPath(glyphPath, strokePaint)
                }
                else -> {
                    paint.color = currentTextColor
                    paint.getTextBounds(s, 0, s.length, glyphBounds)
                    canvas.drawText(s, cx - glyphBounds.exactCenterX(), cy - glyphBounds.exactCenterY(), paint)
                }
            }
        }
    }.apply {
        text = symbol
        textSize = 18f
        setTextColor(TEXT)
        gravity = Gravity.CENTER
        includeFontPadding = false
        contentDescription = description
        isFocusable = true
        background = glass(ICON_BUTTON_H / 2)
        setOnFocusChangeListener { v, has ->
            v.background = if (has) rounded(HomeStyle.WHITE, ICON_BUTTON_H / 2) else glass(ICON_BUTTON_H / 2)
            setTextColor(if (has) BASE else TEXT) // no grow: white is focus enough, and a grown first button was cut at the edge
            onFocus(has)
        }
        setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(dp(ICON_BUTTON_H), dp(ICON_BUTTON_H))
    }

    /** The warm-white primary action; focus lifts and grows it with a centered tungsten glow. */
    protected fun pill(label: String, icon: Int = 0): TextView = text(label, SMALL, bold = true).apply {
        isFocusable = true
        gravity = Gravity.CENTER
        minHeight = dp(BUTTON_H)
        minWidth = dp(PILL_MIN_W) // a short word ("OK") never makes a stubby pill
        val side = dp(if (icon != 0) 14 else 16)
        setPadding(side, 0, side, 0)
        compoundDrawablePadding = dp(6)
        if (icon != 0) setCompoundDrawablesRelative(getDrawable(icon)?.mutate()?.apply { setBounds(0, 0, dp(16), dp(16)) }, null, null, null)
        fun style(focused: Boolean) {
            val r = dp(BUTTON_H / 2).toFloat()
            background = object : Drawable() {
                private val face = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (focused) HomeStyle.WHITE else TEXT }
                private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(1).toFloat()
                    color = TUNGSTEN
                }
                private val box = RectF() // one box, not one per draw
                override fun draw(canvas: Canvas) {
                    box.set(bounds)
                    canvas.drawRoundRect(box, r, r, face)
                    if (focused) canvas.drawRoundRect(box, r, r, rim)
                }
                override fun setAlpha(alpha: Int) {
                    face.alpha = alpha
                    rim.alpha = alpha
                }
                override fun setColorFilter(colorFilter: ColorFilter?) {
                    face.colorFilter = colorFilter
                    rim.colorFilter = colorFilter
                }
                @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
            }
            setTextColor(BASE)
            compoundDrawablesRelative[0]?.setTint(BASE)
            elevation = 0f
        }
        style(false)
        setOnFocusChangeListener { v, has ->
            style(has)
            v.grow(has, CHIP_GROW).start()
        }
    }

    /**
     * Focus growth for every control: scales by [by] and first lets its layout parents draw it past their bounds, so a
     * plain container can't cut the grown edge, rim and glow flat. It stops at the first scrolling view and leaves that
     * one alone: a scroller's clip is what hides rows and cards that have scrolled out, and unclipping it let Home's
     * rows slide over the title. Rows give their cards room to grow with their own padding.
     */
    protected fun View.grow(on: Boolean, by: Float = CARD_GROW): android.view.ViewPropertyAnimator {
        var p = if (on) parent as? android.view.ViewGroup else null // a plain loop over the parents, no sequence
        while (p != null && p !is android.widget.ScrollView && p !is android.widget.HorizontalScrollView && p !is android.widget.AbsListView) {
            p.clipChildren = false; p.clipToPadding = false
            p = p.parent as? android.view.ViewGroup
        }
        return animate().scaleX(if (on) by else 1f).scaleY(if (on) by else 1f).setDuration(FOCUS_MS)
            .setInterpolator(EASE_OUT)
    }

    /** Something arrives (a panel, an overlay, a line of text): [ENTER_MS], easing out. Chain the target values. */
    internal fun View.enter(ms: Long = ENTER_MS): android.view.ViewPropertyAnimator =
        animate().setDuration(ms).setInterpolator(EASE_OUT)

    /** Something leaves: [QUICK_MS], easing in, so it gets out of the way faster than it came. */
    protected fun View.exit(ms: Long = QUICK_MS): android.view.ViewPropertyAnimator =
        animate().setDuration(ms).setInterpolator(EASE_IN)

    /** A wrong PIN: a short side-to-side shake. */
    protected fun View.shake() {
        val d = dp(16).toFloat()
        animate().translationX(d).setDuration(FOCUS_MS / 3).setInterpolator(EASE_OUT).withEndAction {
            animate().translationX(-d).setDuration(FOCUS_MS / 2).withEndAction {
                animate().translationX(0f).setDuration(FOCUS_MS / 3).start()
            }.start()
        }.start()
    }

    protected fun chip(words: Int, selected: Boolean = false, tall: Boolean = false) = chip(getString(words), selected, tall)

    /** A persistent choice: its dot remains after remote focus moves. [tall]: beside a [pill], as tall as it. */
    protected fun chip(label: String, selected: Boolean = false, tall: Boolean = false) = text(label, SMALL).apply {
        val h = if (tall) BUTTON_H else CHIP_H
        select(label, selected)
        isFocusable = true
        gravity = Gravity.CENTER
        minHeight = dp(h)
        setPadding(dp(16), 0, dp(16), 0)
        background = glass(h / 2)
        setOnFocusChangeListener { v, has -> v.background = glass(h / 2, has); v.grow(has, CHIP_GROW).start() }
    }

    /** A chip that opens a list ([choose]): full-strength words, a chevron centred after them, solid glass. */
    protected fun dropdown(label: String) = chip(label).apply {
        setTextColor(TEXT)
        setCompoundDrawablesRelative(null, null, getDrawable(R.drawable.ic_chevron_down)?.mutate()?.apply {
            setTint(TEXT_2); setBounds(0, 0, dp(14), dp(14))
        }, null)
        compoundDrawablePadding = dp(4)
        setPadding(dp(12), 0, dp(12), 0)
    }

    /** A filter pill (Search's, 5A's Sort): "Genre Horror ⌄", its name grey and its value bold. */
    protected class Pill(val view: LinearLayout, val key: TextView, val value: TextView, val chevron: ImageView) {
        val faces = arrayOfNulls<Drawable>(4) // [stylePill]'s backgrounds and chevron tints, each made once
        val tints = arrayOfNulls<android.content.res.ColorStateList>(3)
    }

    protected fun filterPill(name: String, sp: Float = HomeStyle.INFO, padDp: Int = 8, gapDp: Int = 4, scale: Float = 1f): Pill {
        val key = text(name, sp).apply {
            isSingleLine = true
            includeFontPadding = false
            textScaleX = scale
            ellipsize = android.text.TextUtils.TruncateAt.END // only when the values alone can't make the bar fit ([fitPills])
        }
        val value = text("", sp, bold = true).apply {
            isSingleLine = true
            includeFontPadding = false
            textScaleX = scale
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val chevron = ImageView(this).apply { setImageResource(R.drawable.ic_chevron_down) }
        val view = LinearLayout(this).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(padDp), 0, dp(padDp), 0)
            isFocusable = true
            addView(key)
            addView(value, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(gapDp) })
            addView(chevron, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginStart = dp(gapDp) })
        }
        return Pill(view, key, value, chevron)
    }

    protected fun outlined(fill: Int, edge: Int = GLASS_EDGE) = GradientDrawable().apply { setColor(fill); cornerRadius = 999f; setStroke(dp(1), edge) }

    /**
     * A filter pill: white while focused; a [chosen] value in tungsten on a warm tint; else a grey name and a white
     * value, outlined ([edge], Search's filters) or a plain quiet pill (5A's Sort).
     */
    protected fun stylePill(p: Pill, chosen: Boolean, edge: Boolean = true) {
        val on = p.view.isFocused
        val face = when { on -> 0; chosen -> 1; edge -> 2; else -> 3 }
        p.view.background = p.faces[face] ?: when (face) { 0 -> HomeStyle.pill(HomeStyle.WHITE); 1 -> outlined(CHOSEN_FILL, CHOSEN_EDGE)
            2 -> outlined(SEGMENT, GLASS_EDGE); else -> HomeStyle.pill(SEGMENT) }.also { p.faces[face] = it }
        val tint = minOf(face, 2)
        val name = when (tint) { 0 -> FOCUSED_VALUE; 1 -> CHOSEN_NAME; else -> HomeStyle.LABEL_GREY }
        p.key.setTextColor(name)
        p.value.setTextColor(when (tint) { 0 -> HomeStyle.BLACK; 1 -> TUNGSTEN; else -> HomeStyle.WHITE })
        p.chevron.imageTintList = p.tints[tint] ?: android.content.res.ColorStateList.valueOf(name).also { p.tints[tint] = it }
    }

    /**
     * [row] in [room] px: when the values don't fit, the longest are cut to one width (ending in "…"), never shorter
     * than [VALUE_MIN]; still too long (a long language beside Sort), the longest [keys] the same way ("Directors & C…"),
     * never shorter than [KEY_MIN].
     */
    protected fun fitPills(row: View, room: Int, values: List<TextView>, keys: List<TextView>) {
        if (room == 0) return
        (values + keys).forEach { it.maxWidth = Int.MAX_VALUE }
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        row.measure(any, any)
        val natural = values.map { it.measuredWidth }
        var cap = natural.maxOrNull() ?: return
        while (row.measuredWidth - natural.sumOf { it - minOf(it, cap) } > room && cap > dp(VALUE_MIN)) cap -= dp(2)
        values.forEach { it.maxWidth = cap }
        row.measure(any, any)
        if (row.measuredWidth <= room) return
        val names = keys.map { it.measuredWidth }
        var nameCap = names.maxOrNull() ?: return
        while (row.measuredWidth - names.sumOf { it - minOf(it, nameCap) } > room && nameCap > dp(KEY_MIN)) nameCap -= dp(2)
        keys.forEach { it.maxWidth = nameCap }
    }

    /** 5A's "Sort List Order ⌄" (or Search's "Filters ›"), styled by [stylePill] with no edge. */
    protected fun sortPill(name: String = getString(R.string.list_sort)) = filterPill(name, SORT_SP, padDp = 13, gapDp = SORT_GAP, scale = BAND_TEXT_SCALE)

    /** Solid smoked glass over posters; focus lights the face without an outline. */
    protected fun listChipBackground(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(CHIP_H / 2).toFloat()
        setColor(if (focused) CHIP_FOCUSED else CHIP_REST)
    }

    /** A [chip]'s open state: the tungsten dot and full-strength words. */
    protected fun TextView.select(label: String, selected: Boolean) {
        isSelected = selected
        setTextColor(if (selected) TEXT else TEXT_2)
        text = if (!selected) label else android.text.SpannableString("•  $label").apply {
            setSpan(android.text.style.ForegroundColorSpan(TUNGSTEN), 0, 1, android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    protected fun caption(value: String, keepPrevious: Boolean = true, shade: Float = 0f) = text(value, SMALL).apply {
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = glassOver(this, 16, shade = shade, keepPrevious = keepPrevious)
    }

    /** "[OK] Play / pause": the key in a small box, then what it does. */
    protected fun keyHint(key: String, does: String, before: String = "") = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        if (before.isNotEmpty()) addView(text(before, SMALL, color = TEXT_2).onArt(), wrap().apply { marginEnd = dp(6) })
        addView(text(key, 9f, bold = true, color = BASE).apply {
            background = rounded(TEXT_2, 3)
            includeFontPadding = false
            setPadding(dp(4), dp(1), dp(4), dp(1))
        })
        if (does.isNotEmpty()) addView(text(does, SMALL, color = TEXT_2).onArt(), wrap().apply { marginStart = dp(6) })
    }

    /** A quiet outlined tag beside a row's name ("Built-in", "ElfHosted", "THIS PROFILE"). */
    protected fun tag(label: String, color: Int = TEXT_3) = text(label, SMALL, color = color).apply {
        includeFontPadding = false
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(dp(5), dp(2), dp(5), dp(2))
        background = GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setStroke(dp(1), GLASS_EDGE) }
    }

    /** A hairline under a list row. */
    protected fun divider() = View(this).apply { setBackgroundColor(GLASS_EDGE) }

    /** Alder's mark beside the serif "Alder": top left of the picker and sign-in, and Settings › About. */
    protected fun brand(size: Float = WORDMARK) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        // ChadFlix fork: the ChadFlix wordmark (320 x 92) in place of Alder's mark and serif name.
        addView(ImageView(context).apply { setImageResource(R.drawable.chadflix_wordmark); adjustViewBounds = true },
            LinearLayout.LayoutParams(-2, dp((size * 1.3f).toInt())))
    }

    /** The source's tag beside a rating ("IMDb", "Letterboxd"), as tall as the letters. */
    protected fun ratingTag(source: String = "IMDb", sp: Float = SMALL) = text(source, sp, bold = true, color = TUNGSTEN).apply {
        background = GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            setColor(GLASS)
            setStroke(dp(1), TUNGSTEN_RIM)
        }
        includeFontPadding = false
        setLineSpacing(0f, 1f)
        setPadding(dp(4), dp(1), dp(4), dp(1))
    }

    /** [ratings] as tag and number pairs, "IMDb 7.9  Letterboxd 3.9", into [row] after what it already holds. */
    protected fun addRatings(row: LinearLayout, ratings: List<Pair<String, String>>, tagSp: Float = SMALL, firstGap: Int = 10) =
        ratings.forEachIndexed { i, (source, value) ->
            row.addView(ratingTag(source, tagSp), wrap().apply { marginStart = dp(if (i == 0) firstGap else 10) })
            row.addView(text(value, SMALL, color = TEXT_2).onArt(), wrap().apply { marginStart = dp(6) })
        }

    /**
     * [ratings] as white logos, each with its score, into [row] (the title page): "IMDb" box, tomato, three dots.
     * Logos as tall as the letters (13 dp), 5 dp from logo to score, 12 dp between pairs.
     */
    protected fun addRatingLogos(row: LinearLayout, ratings: List<Pair<String, String>>, firstGap: Int = 0, gap: Int = 12,
                                 scoreGap: Int = 5, previous: List<Pair<String, String>>? = null) =
        ratings.forEachIndexed { i, (source, value) ->
            val (logo, width) = when (source) {
                ROTTEN -> R.drawable.ic_rating_tomato to 14
                LETTERBOXD -> R.drawable.ic_rating_letterboxd to 38
                else -> R.drawable.ic_rating_imdb to 27
            }
            val image = ImageView(this).apply { setImageResource(logo) }
            val score = text(value, SMALL, color = TEXT_2).onArt()
            row.addView(image, LinearLayout.LayoutParams(dp(width), dp(13)).apply { marginStart = dp(if (i == 0) firstGap else gap) })
            row.addView(score, wrap().apply { marginStart = dp(scoreGap) })
            if (previous != null && previous.none { it.first == source }) {
                image.alpha = 0f; image.enter(FOCUS_MS).alpha(1f).start()
                score.alpha = 0f; score.enter(FOCUS_MS).alpha(1f).start()
            }
        }

    /** One line of typing (an addon address, an API key) on glass; OK on the keyboard or the button hands it over, trimmed. */
    protected fun askText(title: Int, action: Int, hint: String? = null, initial: String = "",
                          focusAction: Boolean = false, // the words are already good: OK on [action] takes them
                          maxLength: Int = 0, // A-813: the box stops taking letters there
                          check: (String) -> String? = { null }, // A-810: what's wrong with the words, said under the box
                          done: (String) -> Unit) {
        val dialog = android.app.Dialog(this).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val field = android.widget.EditText(this).apply {
            this.hint = hint
            setHintTextColor(TEXT_3)
            setTextColor(TEXT)
            textSize = BODY
            typeface = text("", SMALL).typeface // ChadFlix: Inter, not the system font
            setSingleLine()
            setText(initial)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            background = glass(8)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            if (maxLength > 0) filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
        }
        val problem = text("", SMALL, color = TEXT_2).apply { visibility = View.GONE }
        fun finish() {
            val typed = field.text.toString().trim()
            // A-810: words that won't do keep the box open, the reason under it, the remote back in the box.
            check(typed)?.let { problem.text = it; problem.visibility = View.VISIBLE; field.requestFocus(); return }
            dialog.dismiss()
            done(typed)
        }
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { problem.visibility = View.GONE }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        // A-811: Cancel and the action look alike at rest; only the one with the remote is filled.
        val go = pill(action).quietPill().apply { setOnClickListener { finish() } }
        dialog.setContentView(column(Gravity.START).apply {
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = LayerDrawable(arrayOf(rounded(BASE, 14), glassOver(this, 14))) // solid: a card's words never show through (Large, tv-new)
            addView(text(title, BODY, bold = true))
            addView(field, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(14) })
            addView(problem, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(LinearLayout(context).apply {
                gravity = Gravity.END
                addView(pill(R.string.action_cancel).quietPill().apply { setOnClickListener { dialog.dismiss() } })
                addView(go, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        })
        focusLeaving()
        // The keyboard covers the page behind the box; the page doesn't shrink over its own words (Google TV, 2026-12-21).
        window.setSoftInputMode(window.attributes.softInputMode and android.view.WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE or
            android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        dialog.show()
        dialog.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setLayout(dp(400), -2); setDimAmount(0.6f) }
        field.setOnEditorActionListener { _, _, _ -> finish(); true }
        (if (focusAction) go else field).requestFocus()
    }

    /** A new list comes named "My Watchlist" (unless one is) with Create focused, so the first save is OK, OK (A-812). */
    internal fun editWatchlistName(old: String? = null, first: WatchTitle? = null, done: (String) -> Unit) {
        val store = Settings.watchlists(this)
        val suggested = old ?: getString(R.string.watchlist_default_name)
            .takeIf { name -> store.all().none { it.name.equals(name, true) } }.orEmpty()
        askText(if (old == null) R.string.new_watchlist else R.string.profiles_rename,
            if (old == null) R.string.watchlist_create else R.string.action_ok, initial = suggested,
            focusAction = old == null && suggested.isNotEmpty(), maxLength = Watchlists.NAME_MAX, check = { name ->
                when {
                    name.isEmpty() -> getString(R.string.watchlist_name_empty)
                    store.all().any { it.name != old && it.name.equals(name, true) } -> getString(R.string.watchlist_name_taken, name)
                    else -> null
                }
            }) { name -> if (if (old == null) store.create(name, first) else store.rename(old, name)) done(name) }
    }

    /** A-911: a menu or picker heading names the title with its year: "Dune (2020)". */
    internal fun named(title: WatchTitle) = title.year?.take(4)?.let { "${title.name} ($it)" } ?: title.name

    /**
     * The one poster hold menu (A-910): Add to a Watchlist (its picker ticks the lists and offers New Watchlist), the
     * Like row, Remove from <list> for each list [title] is in ([first], the list on screen, leading), then the screen's
     * own rows. A removal asks first and says "Removed from <list>", as Liked does (A-815).
     */
    internal fun posterActions(title: WatchTitle, like: Pair<String, () -> Unit>?, first: String? = null, tmdb: String? = null,
                               watching: Boolean? = null, changed: () -> Unit = {}): List<Pair<String, () -> Unit>> {
        val store = Settings.watchlists(this)
        val holding = store.all().filter { list -> list.items.any(title::matches) }.sortedBy { it.name != first }
        return listOfNotNull(getString(R.string.add_to_a_watchlist) to { saveToWatchlist(title, changed) }, like) +
            holding.map { list -> getString(R.string.remove_from_list, list.name).let { remove -> remove to {
                choose(remove, listOf(getString(R.string.action_cancel), remove), named(title)) {
                    if (it == 1) {
                        store.toggle(list.name, title)
                        toast(getString(R.string.removed_from_liked_list, list.name))
                        changed()
                    }
                }
            } } } + notifyRow(title, tmdb, watching)
    }

    /**
     * A series has its own recurring alerts, independent of a film's release date. The row says what OK does: Stop Notifying
     * while the show notifies (followed, or [watching] with New Episode Alerts on and not muted), else Notify Me; either saves
     * that choice ([NotifyMe.set]). [watching] null: not known without a read, so a show with no choice of its own reads Notify Me.
     */
    private fun notifyRow(title: WatchTitle, tmdb: String?, watching: Boolean? = null): List<Pair<String, () -> Unit>> {
        if (title.type == "series" && NotifyFilm.validId(title.id)) {
            val choice = NotifyMe.store(this).list?.showAlert(title.id, tmdb)
            val on = choice?.let { !it.muted } ?: (watching == true && automaticAlerts())
            return listOf(getString(if (on) R.string.notify_stop else R.string.notify_me) to { NotifyMe.set(this, title, tmdb, !on) })
        }
        if (title.type != "movie") return emptyList()
        // Saved by its TMDB id before its IMDb one was known: that entry is the one shown and stopped ([notifyToggle]).
        val saved = NotifyMe.isSet(title.id) || tmdb?.let(NotifyMe::isSet) == true
        if (!saved && !CinemaOnly.slated(title.id) && !CinemaOnly.slated(tmdb)) return emptyList()
        return listOf(getString(if (saved) R.string.notify_stop else R.string.notify_me) to { notifyToggle(title, tmdb) })
    }

    private fun automaticAlerts() = Profiles.active(this)?.let { getSharedPreferences("settings", 0).getBoolean("$EPISODE_ALERTS@${it.id}", true) } == true

    protected fun toast(words: String) = android.widget.Toast.makeText(this, words, android.widget.Toast.LENGTH_SHORT).show()

    internal fun likeLabel(type: String, liked: Boolean) = getString(if (type == "movie") {
        if (liked) R.string.remove_liked_movies else R.string.add_liked_movies
    } else if (liked) R.string.remove_liked_shows else R.string.add_liked_shows)

    /**
     * A Search or catalogue poster's hold menu ([posterActions]). The Like row says Add until the saved library says
     * the title is liked (the menu never waits), and is as wide as Remove from Liked from the start.
     */
    internal fun holdMenu(title: WatchTitle, first: String? = null, tmdb: String? = null, changed: () -> Unit = {}, watching: Boolean? = null) {
        val profile = Profiles.active(this)
        var liked = false
        val like = profile?.let { likeLabel(title.type, false) to { setLiked(it, title, !liked) } }
        val actions = posterActions(title, like, first, tmdb, watching, changed)
        var likeRow: TextView? = null
        choose(named(title), actions.map { it.first }, header = false, shown = { rows ->
            if (like != null) likeRow = rows[1].apply {
                text = likeLabel(title.type, true); measure(0, 0); minWidth = measuredWidth; text = like.first
            }
        }) { actions[it].second() }
        if (profile != null) background({
            Library.inList(Stremio.savedLibrary(profile.authKey)?.firstOrNull { it.optString("_id") == title.id })
        }) { result ->
            liked = result.getOrDefault(false)
            if (liked) likeRow?.text = likeLabel(title.type, true)
        }
    }

    /** A regional Discover poster only has a TMDB id. Resolve this one on OK, never its neighbours. */
    internal fun releaseActions(card: MediaCardView, movie: ReleaseMovie, changed: () -> Unit = {}) {
        var busy = false
        fun resolve(hold: Boolean, retry: Boolean = false) {
            if (busy) return
            busy = true
            val profile = Profiles.active(this)?.id
            card.alpha = 0.65f
            // The dates worked out here, off the main thread; kept only for the poster still focused.
            background({ Releases.details(movie, retry).let { it to CinemaOnly.calendarDates(it) } }) { result ->
                busy = false
                if (card.alpha == 0.65f) card.alpha = 1f
                if (!resumedNow || isFinishing || !card.isFocused || !hasWindowFocus() || Profiles.active(this)?.id != profile) return@background
                val m = movie.meta
                val record = result.getOrNull()?.first
                val id = record?.releaseImdb()
                if (id == null || record.optInt("id") != m.id.substringAfter(':').toInt() ||
                    record.opt("adult") != false || record.optBoolean("video")) {
                    choose(m.name, listOf(getString(R.string.action_try_again)), getString(R.string.cal_unavailable)) {
                        resolve(hold, true)
                    }
                } else {
                    movie.imdb = id
                    CinemaOnly.noteDates(id, m.id.substringAfter(':').toInt(), result.getOrThrow().second) // Notify Me goes by these dates
                    if (hold) {
                        val title = WatchTitle(id, "movie", m.name, m.poster, m.background).withMeta(m)
                            .copy(year = record.text("release_date")?.take(4))
                        holdMenu(title, tmdb = m.id, changed = changed)
                    } else startActivity(homeDetailsIntent("movie", id, m.name, m.poster, m.background, null, null))
                }
            }
        }
        card.setOnClickListener { resolve(false) }
        card.onCardHold { resolve(true) }
    }

    /** Likes or unlikes [title]: the toast says which list; a failure offers Try Again. */
    internal fun setLiked(profile: Profile, title: WatchTitle, liked: Boolean, failed: (Throwable) -> Unit = {},
                          done: (org.json.JSONObject) -> Unit = {}) {
        val dates = Library.listDates(this, profile.id)
        background({
            val entry = Library.newItem(title.id, title.type, title.name, title.poster)
            Stremio.editLibrary(profile.authKey, title.id, entry, dates) { Library.setInList(it, liked) }
        }) { result ->
            result.fold({ updated ->
                confirmLike(title.type, liked)
                done(updated)
            }) { error ->
                failed(error)
                val reason = failureOf(error)
                FailureLog.record(FailureLog.Operation.LIBRARY_EDIT, reason)
                if (!isFinishing) choose(getString(R.string.list_update_failed),
                    listOf(getString(R.string.action_try_again), getString(R.string.action_cancel)),
                    getString(reason.advice)) { if (it == 0) setLiked(profile, title, liked, failed, done) }
            }
        }
    }

    internal fun confirmLike(type: String, liked: Boolean) =
        confirmLike(if (type == "movie") R.string.saved_movies else R.string.saved_shows, liked)

    internal fun confirmLike(listId: Int, liked: Boolean) {
        val list = getString(listId)
        toast(getString(if (liked) R.string.added_to_liked_list else R.string.removed_from_liked_list, list))
    }

    /**
     * The watchlists to tick (owner A-802): a list holding [title] says Added, and Remove from <list> once the remote comes
     * back to it; OK adds or removes in place (the row just added says Added), toasts which, and the picker stays open.
     * New Watchlist names one and closes it. Headed by the title and its year (A-911).
     */
    internal fun saveToWatchlist(title: WatchTitle, changed: () -> Unit = {}) {
        val store = Settings.watchlists(this)
        val lists = store.all()
        val holds = lists.map { list -> list.items.any(title::matches) }.toBooleanArray()
        val part = title.part != null
        fun label(i: Int, focused: Boolean) = when {
            !holds[i] -> lists[i].name
            focused -> getString(R.string.remove_from_list, lists[i].name)
            else -> getString(R.string.watchlist_added, lists[i].name)
        }
        var rows = emptyList<TextView>()
        // The list is as wide as each row's longest words: its name, Remove from <list> or <list> · Added.
        val paint = text("", PICKER_ROW_SP).paint
        val labels = lists.map { list ->
            if (part) list.name else listOf(list.name, getString(R.string.remove_from_list, list.name),
                getString(R.string.watchlist_added, list.name)).maxBy(paint::measureText)
        } + ((if (part) "+ " else "") + getString(R.string.new_watchlist))
        // A-912: with no lists yet, a line under the heading says so and what OK on New Watchlist (focused) does.
        choose(if (part) getString(R.string.save_to_watchlist) else named(title), labels, stay = !part,
            boxed = if (part) IntRange.EMPTY else lists.indices, header = true, guideMenu = part,
            message = if (lists.isEmpty()) getString(R.string.watchlists_none_yet) else null,
            checkedRows = lists.indices.filter { holds[it] }.toSet(), shown = { r ->
                if (part) return@choose
                rows = r
                fun widest(row: TextView) { row.measure(0, 0); row.minWidth = row.measuredWidth } // before its words change
                lists.indices.forEach { i ->
                    val row = r[i]
                    widest(row)
                    val focus = row.onFocusChangeListener
                    row.setOnFocusChangeListener { v, has -> focus?.onFocusChange(v, has); row.text = label(i, has) }
                    row.text = label(i, row.hasFocus())
                }
                r[lists.size].apply { // New Watchlist: the add icon where the lists' boxes sit, not a typed "+" (D23)
                    setCompoundDrawablesRelative(getDrawable(R.drawable.ic_add)!!.mutate().apply { setTint(TEXT); setBounds(0, 0, dp(15), dp(15)) }, null, null, null)
                    compoundDrawablePadding = dp(10)
                }
            }) { i ->
            if (i == lists.size) {
                if (!part) lastChoose?.dismiss()
                editWatchlistName(first = title) { name -> toast(getString(R.string.watchlist_added, name)); changed() }
            } else {
                store.toggle(lists[i].name, title)
                holds[i] = !holds[i]
                if (!part) {
                    rows[i].mark(holds[i])
                    rows[i].text = label(i, focused = false)
                }
                toast(getString(if (holds[i]) R.string.watchlist_added else R.string.removed_from_liked_list, lists[i].name))
                changed()
            }
        }
    }

    private var phoneEntry: PhoneEntry? = null

    /**
     * Text too long for a remote (an API key), sent from a phone: a QR opens a one-box page served by the TV itself on
     * the home network (PhoneEntry). "Type it instead" falls back to [askText], as does a TV with no network address.
     */
    protected fun askOnPhone(title: Int, initial: String = "", done: (String) -> Unit) {
        val dialog = android.app.Dialog(this).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        val entry = runCatching {
            PhoneEntry({ saved ->
                phoneEntryPage(getString(title), getString(R.string.phone_page_label), getString(R.string.phone_page_send),
                    if (saved) getString(R.string.phone_page_saved) else null)
            }) { typed -> main.post { if (dialog.isShowing) dialog.dismiss(); done(typed) } }
        }.getOrNull()
        val url = entry?.url ?: run { entry?.close(); return askText(title, R.string.action_ok, initial = initial, done = done) }
        phoneEntry?.close()
        phoneEntry = entry
        val back = currentFocus // the row that opened it, so the remote stays there when the phone sends the text
        dialog.setOnDismissListener {
            if (phoneEntry === entry) phoneEntry = null
            entry.close()
            back?.requestFocus()
        }
        val typeInstead = pill(R.string.phone_entry_type).quietPill().apply { // A-811 + A-905: only the focused button is filled
            setOnClickListener { dialog.dismiss(); askText(title, R.string.action_ok, initial = initial, done = done) }
        }
        dialog.setContentView(column(Gravity.CENTER,
            text(title, BODY, bold = true),
            text(R.string.phone_entry_scan, SMALL, color = TEXT_2).apply { gravity = Gravity.CENTER }.marginTop(8),
            ImageView(this).apply {
                setImageBitmap(qrBitmap(url, dp(180)))
                background = rounded(TEXT, 12)
                setPadding(dp(6), dp(6), dp(6), dp(6))
            }.marginTop(16),
            text(url, SMALL, color = TEXT_3).marginTop(10),
            LinearLayout(this).apply {
                gravity = Gravity.CENTER
                addView(pill(R.string.action_cancel).quietPill().apply { setOnClickListener { dialog.dismiss() } })
                addView(typeInstead, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
            }.marginTop(16),
        ).apply {
            setPadding(dp(24), dp(22), dp(24), dp(20))
            background = LayerDrawable(arrayOf(rounded(BASE, 14), glassOver(this, 14))) // solid, as the name box
        })
        focusLeaving()
        dialog.show()
        dialog.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); setLayout(dp(420), -2); setDimAmount(0.6f) }
        typeInstead.requestFocus()
    }

    /**
     * Sends the saved crash (Crashes.send) and says whether it went. Home asks after a crash; Settings › About offers it
     * until it is sent. Off the main thread: the worker files a GitHub issue, which takes a second or two.
     */
    protected fun sendReport(done: () -> Unit = {}) = background({ Crashes.send(applicationContext) }) { result ->
        if (isFinishing) return@background
        choose(getString(if (result.isSuccess) R.string.report_sent_title else R.string.report_failed_title),
            listOf(getString(R.string.action_ok)),
            getString(if (result.isSuccess) R.string.report_sent_desc else R.string.report_failed_desc)) {}
        done()
    }

    /** Null animates loading; for countdowns set progress to fraction × max as time changes. */
    protected fun ring(fraction: Float? = null): ProgressBar = object : ProgressBar(this, null,
        // A countdown needs a style that keeps its progress; the default one is indeterminate-only and reads 0.
        if (fraction == null) android.R.attr.progressBarStyle else android.R.attr.progressBarStyleHorizontal) {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            if (fraction == null) return super.onDraw(canvas)
            val inset = stroke.strokeWidth / 2
            val bounds = RectF(inset, inset, width - inset, height - inset)
            stroke.color = PROGRESS_TRACK
            canvas.drawArc(bounds, 0f, 360f, false, stroke)
            stroke.color = TUNGSTEN
            canvas.drawArc(bounds, -90f, progress.toFloat() / max * 360f, false, stroke)
        }
    }.apply {
        require(fraction == null || (fraction.isFinite() && fraction in 0f..1f))
        isIndeterminate = fraction == null
        indeterminateTintList = android.content.res.ColorStateList.valueOf(TUNGSTEN)
        max = 1000
        if (fraction != null) progress = (fraction * max).toInt()
    }

    /** On-screen progress overlay: dark veil with a tungsten ring and status message in the center. */
    protected fun loadingOverlay(statusText: String = getString(R.string.finding_sources)): Pair<FrameLayout, TextView> {
        val label = text(statusText, BODY, color = TEXT_2).onArt()
        val veil = FrameLayout(this).apply {
            visibility = View.GONE
            isFocusable = true
            isClickable = true
            addView(View(context).apply { setBackgroundColor(0x800E0C0A.toInt()) }, FrameLayout.LayoutParams(-1, -1))
            val center = column(Gravity.CENTER_HORIZONTAL).apply {
                addView(ring(), LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(label, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12) })
            }
            addView(center, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        return veil to label
    }

    /** One list-row focus treatment across settings, episodes, sources and menus. */
    protected fun View.rowFocus(radiusDp: Int = 8, rest: () -> android.graphics.drawable.Drawable? = { null }, also: (Boolean) -> Unit = {}) {
        isFocusable = true
        background = rest()
        setOnFocusChangeListener { v, has ->
            v.background = if (has) GradientDrawable().apply {
                setColor(ROW_FOCUSED)
                cornerRadius = dp(radiusDp).toFloat()
            } else rest()
            also(has)
        }
    }

    /** Focus lifts and subtly scales the card above its neighbours with no outline or heavy shadow. */
    internal fun View.lift(on: Boolean, scale: Float = CARD_GROW, shadow: Boolean = true) {
        foreground = null
        if (android.os.Build.VERSION.SDK_INT >= 28 && !shadow) outlineSpotShadowColor = Color.TRANSPARENT
        grow(on, scale)
            .translationZ(if (on) (if (shadow) dp(CARD_LIFT).toFloat() else 1f) else 0f).start()
    }

    /** The screen's art, behind its glass: what [glassOver] frosts. Screens with art behind them name it. */
    protected open val backdrop: ImageView? get() = null

    private class FrostHost(val view: View, var attached: Boolean = view.isAttachedToWindow)
    private var frostSource: Bitmap? = null
    private var frostFor: Bitmap? = null
    private var frostBitmap: Bitmap? = null
    private val frostHosts = mutableListOf<FrostHost>()

    /**
     * Frosted glass, as the episode list draws it: the art behind, blurred, seen through a rounded pane under the
     * glass tint. A background for [host] (pills, the top bar, panels); without a [backdrop] it's the plain tint.
     */
    /** [shade]: how much of the screen's own shade lies over the art there (0..1), so glass over a shaded part of the art
     *  is as dark as the art around it instead of a milky patch of the unshaded picture. */
    protected fun glassOver(host: View, radiusDp: Int, shade: Float = 0f, keepPrevious: Boolean = true): Drawable {
        // No art to frost (Settings): the glass sits on the base colour, so a dialog doesn't show the rows under it.
        val behind = backdrop ?: return LayerDrawable(arrayOf(rounded(BASE, radiusDp), glass(radiusDp)))
        frostHosts.removeAll { it.attached && !it.view.isAttachedToWindow }
        if (frostHosts.none { it.view === host }) {
            val entry = FrostHost(host)
            frostHosts += entry
            host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    entry.attached = true
                    if (frostHosts.none { it === entry }) frostHosts += entry
                }

                override fun onViewDetachedFromWindow(v: View) {
                    frostHosts.remove(entry)
                }
            })
        }
        return Frost(host, behind, dp(radiusDp).toFloat(), shade, keepPrevious)
    }

    /** The art behind changed: glass redraws with the new picture once it's blurred. */
    protected fun refrost() {
        frostHosts.removeAll { it.attached && !it.view.isAttachedToWindow }
        frostHosts.toList().forEach { if (it.view.isAttachedToWindow) it.view.invalidate() }
        updateWindowShade()
    }

    /** The art blurred once per picture ([Images.frost]); the last one stays up while the next is made. */
    private fun frosted(d: Drawable?, keepPrevious: Boolean): Bitmap? {
        val src = (d as? BitmapDrawable)?.bitmap ?: return frostBitmap.takeIf { keepPrevious }
        if (src !== frostSource) {
            frostSource = src
            background({ Images.frost(src, FROST_W) }) { r ->
                if (frostSource === src) {
                    frostBitmap = r.getOrNull()
                    frostFor = src
                    refrost()
                }
            }
        }
        return frostBitmap.takeIf { keepPrevious || frostFor === src }
    }

    private inner class Frost(private val host: View, private val behind: ImageView, private val radius: Float,
                              private val shade: Float, private val keepPrevious: Boolean) : Drawable() {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val tint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GLASS }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GLASS_EDGE; style = Paint.Style.STROKE; strokeWidth = dp(1).toFloat() }
        private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GLASS_HIGHLIGHT }
        private val path = Path()
        private val at = IntArray(2)
        private val art = IntArray(2)

        override fun draw(canvas: Canvas) {
            path.reset()
            path.addRoundRect(RectF(bounds), radius, radius, Path.Direction.CW)
            val d = behind.drawable
            frosted(d, keepPrevious)?.let { f ->
                canvas.save()
                canvas.clipPath(path)
                // The blurred art lines up with the sharp art behind: where the host sits on screen, through the same crop.
                // On screen, not in the window: a menu's glass lives in a dialog's window over the screen's art.
                host.getLocationOnScreen(at)
                behind.getLocationOnScreen(art)
                canvas.translate((art[0] - at[0]).toFloat(), (art[1] - at[1]).toFloat())
                canvas.concat(behind.imageMatrix)
                // As bright as the sharp art around it: a dimmed backdrop (Settings') dims its frosted copy too.
                if (behind.alpha < 1f) canvas.drawColor(BASE)
                paint.alpha = (behind.alpha * 255).toInt()
                canvas.drawBitmap(f, null, Rect(0, 0, d?.intrinsicWidth ?: f.width, d?.intrinsicHeight ?: f.height), paint)
                if (shade > 0f) canvas.drawColor(Color.argb((shade * 255).toInt(), 14, 12, 10))
                canvas.restore()
            }
            canvas.drawPath(path, tint)
            canvas.drawPath(path, edge)
            canvas.drawPath(highlight(RectF(bounds), radius), shine)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** A thin rounded watched-so-far bar over a dark track. */
    internal fun progressBar(progress: Float, color: Int = TUNGSTEN) = LinearLayout(this).apply {
        val p = progress.coerceIn(0f, 1f)
        background = rounded(PROGRESS_TRACK, 2)
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        clipToOutline = true
        addView(View(context).apply { background = rounded(color, 2) }, LinearLayout.LayoutParams(0, -1, p))
        addView(View(context), LinearLayout.LayoutParams(0, -1, 1f - p))
    }

    internal fun factsDuration(timing: FactsTiming, fallback: String?, savedLeft: String? = null): FactsDuration =
        selectFactsDuration(timing, fallback, savedLeft) { timeLeft(timing.total, timing.offset) }

    /** [unstarted]: nothing played yet, so position 0 gives the whole [duration] rather than nothing. */
    internal fun timeLeft(duration: Long, position: Long, unstarted: Boolean = false): String? {
        if (position < 0 || (position == 0L && !unstarted) || position >= duration) return null
        @Suppress("DEPRECATION")
        val locale = resources.configuration.locale
        val label = runtimeWords(duration - position, getString(R.string.time_left_hours),
            getString(R.string.time_left_whole_hours), getString(R.string.time_left_minutes), locale)
            ?: getString(R.string.time_left_under_minute)
        return localizedLeft(label, locale)
    }

    /** Walks up from [v] without allocating: Search asks on every move of the remote. */
    protected fun isInside(v: View, parent: View): Boolean {
        var at: View? = v
        while (at != null) { if (at === parent) return true; at = at.parent as? View }
        return false
    }

    /**
     * A short list to pick from (a menu, a genre, a yes or no), on glass with tungsten focus, in
     * place of Android's grey dialog. [checked] gets a tick (the choice in use); the remote starts on [focus].
     */
    /** ChadFlix: the list [choose] opened last, so a screen can close it (and open it again). */
    protected var lastChoose: android.app.Dialog? = null
    /** What's New while it is open. Closed with its page: left behind when Android rebuilds the page (a new keyboard or
     *  display), its window draws without the GPU, and its GPU pictures stop the app (Main Shield, 2026-12-22). */
    protected var news: android.app.Dialog? = null
        private set
    /** Its card, for a page Android rebuilds ([whatsNew]'s `at`); 0 while it reads an earlier version. */
    protected var newsCard = 0
        private set

    internal var resumedNow = false
        private set
    private var focusBackAt = 0L // when a closing list last gave this screen's window the focus ([focusBack])

    /**
     * ChadFlix: a [choose] list closing gives the remote back to this screen's window at once. Android tells a window
     * it has the focus back with a message the window reads later, but a key pressed while that focus was on its way
     * waits for it and then goes straight to the window, which drops the key for want of focus ("Dropping event due
     * to no window focus"): a quick Down after a pick or Back did nothing. Android's own focus change follows and agrees.
     */
    private fun focusBack() {
        val decor = window.decorView
        if (isFinishing || !resumedNow || hasWindowFocus() || !decor.isAttachedToWindow || Looper.myLooper() != main.looper) return
        window.setLocalFocus(true, decor.isInTouchMode)
        focusBackAt = android.os.SystemClock.uptimeMillis()
    }

    /** ChadFlix: a list, dialog or screen opening straight after [focusBack] (a pick's next list) takes that focus away. */
    private fun focusLeaving() {
        if (focusBackAt == 0L || android.os.SystemClock.uptimeMillis() - focusBackAt > FOCUS_BACK_MS) return
        focusBackAt = 0L
        if (window.decorView.isAttachedToWindow) window.setLocalFocus(false, window.decorView.isInTouchMode)
    }

    internal fun choose(title: CharSequence, items: List<String>, message: String? = null, checked: Int = -1,
                         focus: Int = maxOf(checked, 0),
                         // ChadFlix, for a two-level list: [right] gives what Right does on a row (null: nothing), [left]
                         // what Left does, [back] what Back does instead of only closing.
                         right: ((Int) -> (() -> Unit)?)? = null, left: (() -> Unit)? = null, back: (() -> Unit)? = null,
                         // ChadFlix: [anchorStartDp] puts the list that far from the left, centred top to bottom unless
                         // [anchorTopDp] hangs it from that height (a drop-down).
                         checkedRows: Set<Int> = emptySet(), anchorStartDp: Int? = null, anchorTopDp: Int? = null,
                         // Centre pure-list headings by default. Callers can override this for subtitles or confirmations.
                         header: Boolean = anchorStartDp == null && message == null,
                         // ChadFlix: [extra] sits under the title; [stay] keeps the list open on a pick (ticking several),
                         // and [shown] gets the rows to re-tick in place.
                         extra: View? = null, stay: Boolean = false, maxHeightFraction: Float = 0.80f, shown: (List<TextView>) -> Unit = {},
                         // ChadFlix (A-919): [boxed] rows are choices marked by the filters' tick box, not a check at the end.
                         contentTint: Int = 0, boxed: IntRange = IntRange.EMPTY,
                         wideHeading: Boolean = false, directionRows: Boolean = false, guideMenu: Boolean = false,
                         inlineMessage: Boolean = false, pick: (Int) -> Unit) {
        val dialog = object : android.app.Dialog(this) {
            override fun dismiss() { // a pick, Back, or a screen closing it
                // Only a list that held the focus hands it back: not one under another dialog or a system overlay.
                val hadFocus = isShowing && window?.decorView?.hasWindowFocus() == true
                super.dismiss()
                if (hadFocus) focusBack()
            }
        }.apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        // ChadFlix (owner, .18): the spacing rules' room (R9, R11, R12): 24 dp from the glass to the words (12 here and 12 in a
        // row), rows 40 dp high and 4 dp apart, 12 dp under the heading.
        // The Letterboxd direction picker at Normal uses the compact 32 dp rows and header.
        val compact = guideMenu || directionRows && !largeText
        val list = column(Gravity.START).apply {
            if (guideMenu) setPadding(dp(8), dp(10), dp(8), dp(10))
            else if (compact) setPadding(dp(8), 0, dp(8), dp(8)) else setPadding(dp(12), dp(22), dp(12), dp(12))
        }
        val headingSp = if (compact || header) PICKER_HEADING_SP else PICKER_TITLE_SP
        val heading = text("", headingSp, bold = true).apply { text = title }
        val words = column(if (header) Gravity.CENTER_HORIZONTAL else Gravity.START, heading.apply {
            includeFontPadding = false
            maxWidth = dp(MESSAGE_W) // a long film name wraps, as the message does: the rows set the list's width
            if (header) { gravity = Gravity.CENTER; setTextColor(HomeStyle.WHITE) }
        }).apply {
            if (guideMenu) setPadding(dp(12), dp(2), dp(12), dp(8))
            else if (compact) { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(32); setPadding(dp(12), 0, dp(12), 0) }
            else setPadding(dp(12), dp(2), dp(12), dp(12))
            if (directionRows && resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
                gravity = Gravity.RIGHT or Gravity.CENTER_VERTICAL
        }
        val note = message?.let { text(it, SMALL, color = TEXT_2).apply {
            includeFontPadding = false
            if (header) gravity = Gravity.CENTER
            maxWidth = dp(MESSAGE_W) // a message wraps; the rows set the list's width
        }.marginTop(4).also(words::addView) }
        list.addView(words, LinearLayout.LayoutParams(-1, -2))
        extra?.let { list.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        val ticks = checked >= 0 || checkedRows.isNotEmpty() || stay // only a list that can tick keeps room for the check
        val rows = items.mapIndexed { i, label ->
            text(label, PICKER_ROW_SP).apply {
                includeFontPadding = false
                minHeight = dp(if (compact) 32 else 40)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(6), dp(12), dp(6))
                if (i in boxed) {
                    setCompoundDrawablesRelative(tickBox(), null, null, null)
                    compoundDrawablePadding = dp(10)
                    mark(i == checked || i in checkedRows)
                } else if (ticks && boxed.isEmpty()) tick(i == checked || i in checkedRows, keepRoom = true)
                rowFocus(radiusDp = 6)
                setOnClickListener { if (!stay) dialog.dismiss(); pick(i) }
                if (right != null || left != null) setOnKeyListener { _, code, e ->
                    val act = if (e.action != android.view.KeyEvent.ACTION_DOWN) null
                        else if (code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && right != null) right(i)
                        else if (code == android.view.KeyEvent.KEYCODE_DPAD_LEFT && left != null) left
                        else null
                    act?.let { dialog.dismiss(); it(); true } ?: false
                }
                list.addView(this, LinearLayout.LayoutParams(-1, -2).apply { if (!compact) setMargins(0, dp(2), 0, dp(2)) })
            }
        }
        // A long list (services, genres) stops short of the screen's edges and scrolls; the fading edge is also the
        // space ScrollView keeps past the focused row, so the next row always shows. 80% of the screen (864 px of 1080): the
        // longest fixed menu (a show row's Showing: Genre and six lists, 44 dp rows) still fits whole at both sizes, about
        // 748 px at Normal and 849 px at Large, where the density is 1.15 times (review-stage).
        val maxHeight = (resources.displayMetrics.heightPixels * maxHeightFraction).toInt()
        val scroll = object : PillScrollView(this, insetDp = 3, endInsetDp = 10) {
            override fun onMeasure(w: Int, h: Int) =
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
        }.apply {
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(32))
            // Solid: the page's words never show through a list.
            background = LayerDrawable(arrayOf(rounded(BASE, 14), glassOver(this, 14, shade = FROST_READING)))
            addView(list)
        }
        dialog.setContentView(if (contentTint == 0) scroll else HighlightLayout(this).apply {
            highlightTint = contentTint
            addView(scroll)
        })
        shown(rows) // first: what it adds to the rows (a friend's initials) counts in the width
        // Rows wider than MESSAGE_W widen the list: a long title then wraps at their width, not in a narrow middle.
        val rowsWidth = rows.maxOfOrNull { it.measure(0, 0); it.measuredWidth } ?: 0
        // A-738: long episode names may widen the list up to its normal cap.
        heading.maxWidth = maxOf(dp(if (wideHeading) LIST_MAX_W - 40 else MESSAGE_W), rowsWidth - dp(24))
        heading.breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
        // Owner (batch29): [inlineMessage] puts the message after the heading ("Soubise  ·  S4 E2"), in its own size and
        // colour, as an episode row puts its runtime; a heading that wouldn't fit on one line keeps the message under it.
        if (inlineMessage && note != null) {
            val line = withNote(title, note.text.toString(), headingSp)
            // The room it really gets: its cap, or the window (at most 480 dp) less the list's and the words' padding, as computed.
            val room = minOf(heading.maxWidth, minOf(dp(LIST_MAX_W), resources.displayMetrics.widthPixels - dp(2 * PAD)) -
                list.paddingLeft - list.paddingRight - words.paddingLeft - words.paddingRight)
            if (android.text.Layout.getDesiredWidth(line, heading.paint) <= room) {
                heading.text = line
                words.removeView(note)
            }
        }
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            // A floating window with WRAP_CONTENT can inherit the theme's minimum width: the list fits its widest row,
            // up to LIST_MAX_W (a very long list name wraps).
            list.measure(0, 0)
            setLayout(minOf(if (guideMenu) dp(276) else list.measuredWidth, dp(LIST_MAX_W), resources.displayMetrics.widthPixels - dp(2 * PAD)), -2)
            setDimAmount(if (anchorStartDp == null) 0.6f else 0.16f)
            if (anchorStartDp != null) {
                setGravity(Gravity.LEFT or if (anchorTopDp == null) Gravity.CENTER_VERTICAL else Gravity.TOP)
                attributes = attributes.apply { x = dp(anchorStartDp); y = dp(anchorTopDp ?: 0) }
            }
        }
        if (back != null) dialog.setOnCancelListener { back() } // Back cancels; a pick dismisses, which isn't a cancel
        focusLeaving()
        dialog.show()
        rows.getOrNull(focus)?.requestFocus()
        lastChoose = dialog
    }

    /**
     * [name] then "  ·  [note]" in the small grey medium words ("Mankind  ·  1h 7m", "Soubise  ·  S4 E2"), for words of
     * [baseSp]. No break around the dot: it never ends a line, and the note keeps to the name.
     */
    internal fun withNote(name: CharSequence, note: String, baseSp: Float) = android.text.SpannableStringBuilder(name).apply {
        val from = length
        append((DOT + note).replace(' ', '\u00A0'))
        setSpan(android.text.style.ForegroundColorSpan(TEXT_2), from, length, 0)
        setSpan(android.text.style.RelativeSizeSpan(SMALL / baseSp), from, length, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) setSpan(android.text.style.TypefaceSpan(mediumFace), from, length, 0)
    }

    /**
     * A row's tick: the choice in use, in tungsten with a check at its end. With [keepRoom] an unticked row keeps the
     * check's room empty, so ticking in place never widens or wraps the row.
     */
    protected fun TextView.tick(on: Boolean, keepRoom: Boolean = false) {
        setTextColor(if (on) TUNGSTEN else TEXT)
        compoundDrawablePadding = dp(4)
        val end = if (on) getDrawable(R.drawable.ic_check)?.mutate()?.apply { setTint(TUNGSTEN) }
            else if (keepRoom) android.graphics.drawable.ColorDrawable(0) else null
        setCompoundDrawablesRelative(null, null, end?.apply { setBounds(0, 0, dp(14), dp(14)) }, null)
    }

    /** The one "OK opens it" mark (D06): the chevron, 12 dp, grey, after a row's words. */
    protected fun TextView.opens() {
        setCompoundDrawablesRelative(null, null, getDrawable(R.drawable.ic_chevron_end)!!.mutate().apply {
            setTint(TEXT_2); setBounds(0, 0, dp(12), dp(12))
        }, null)
        compoundDrawablePadding = dp(8)
    }

    /**
     * The On/Off switch (D07), 32 x 17 dp, for every on/off setting in Settings and the player. [onWhite]: on a row that
     * focuses solid white, a dark ring and a dark track keep it visible.
     */
    protected fun switchFace(on: Boolean, onWhite: Boolean = false): Drawable {
        val wide = dp(32)
        val high = dp(17)
        val knob = dp(13)
        val top = (high - knob) / 2
        val atRight = on != (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL)
        val left = if (atRight) wide - dp(2) - knob else dp(2)
        val ink = 0x73141414
        val track = rounded(if (on) TUNGSTEN else if (onWhite) ink else GLASS_EDGE, 9)
        if (on && onWhite) track.setStroke(dp(1), ink)
        return LayerDrawable(arrayOf(track, rounded(if (on) BASE else TEXT_2, 7))).apply {
            setLayerInset(1, left, top, wide - knob - left, high - knob - top)
            setBounds(0, 0, wide, high)
        }
    }

    /** A boxed [choose] row's choice: its box ticked and its words tungsten. */
    protected fun TextView.mark(on: Boolean) {
        isSelected = on
        setTextColor(if (on) TUNGSTEN else TEXT)
    }

    /**
     * An option's tick box (design 1), 15 dp at its start: a grey outline, white with the remote on its option; ticked,
     * tungsten with a black tick. The filters', Sort's, Showing's and the watchlist picker's one "chosen" mark.
     */
    protected fun tickBox(): Drawable {
        val density = resources.displayMetrics.density
        fun outline(color: Int) = GradientDrawable().apply { setStroke((1.5f * density).toInt(), color); cornerRadius = 4.5f * density }
        val ticked = LayerDrawable(arrayOf(GradientDrawable().apply { setColor(TUNGSTEN); cornerRadius = 4.5f * density },
            getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(HomeStyle.BLACK) })).apply { setLayerInset(1, dp(3), dp(3), dp(3), dp(3)) }
        return android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), ticked)
            addState(intArrayOf(android.R.attr.state_focused), outline(HomeStyle.WHITE))
            addState(intArrayOf(), outline(HomeStyle.LABEL_GREY))
            setBounds(0, 0, dp(15), dp(15))
        }
    }

    /**
     * A friends list ticked in place: [all] (on while none is ticked), then [names] with their initials. Ticking a friend
     * unticks [all], unticking the last ticks it again, [all] clears them; [ticked] changes and [changed] follows each tick.
     * Home's Showing › Friends and Settings › Notifications' Which Friends.
     */
    internal fun friendsMenu(title: CharSequence, all: String, names: List<String>, ticked: MutableSet<String>,
                             left: (() -> Unit)? = null, back: (() -> Unit)? = null, changed: () -> Unit) {
        val items = listOf(all) + names
        fun picked(r: Int) = if (r == 0) ticked.isEmpty() else names[r - 1] in ticked
        var rows = emptyList<TextView>()
        choose(title, items, stay = true,
            checkedRows = items.indices.filter(::picked).toSet(), focus = items.indices.firstOrNull { it > 0 && picked(it) } ?: 0,
            left = left, back = back, boxed = items.indices,
            shown = { r ->
                rows = r
                val like = text("", 10f, bold = true)
                val words = LetterboxdText(this)
                // The tick box, then the friend's initial 10 dp on: one drawable at the row's start.
                val wide = dp(45)
                val top = (dp(20) - dp(15)) / 2
                r.drop(1).forEachIndexed { i, row ->
                    row.setCompoundDrawablesRelative(LayerDrawable(arrayOf(tickBox(), initialMark(words.initial(names[i]), like))).apply {
                        setLayerInset(0, 0, top, wide - dp(15), dp(20) - dp(15) - top)
                        setLayerInset(1, wide - dp(20), 0, 0, 0)
                        setBounds(0, 0, wide, dp(20))
                    }, null, null, null)
                }
            }) { i ->
            if (i == 0) ticked.clear() else if (!ticked.remove(names[i - 1])) ticked += names[i - 1]
            rows.forEachIndexed { r, row -> row.mark(picked(r)) }
            changed()
        }
    }

    /** A friend's initial in Home's grey circle ([like]'s look), before their name in the Friends list. */
    private fun initialMark(letter: String, like: TextView) = object : Drawable() {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            typeface = like.typeface
            textSize = like.textSize
            textAlign = android.graphics.Paint.Align.CENTER
        }
        override fun draw(canvas: android.graphics.Canvas) {
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            paint.color = HomeStyle.AVATAR
            canvas.drawCircle(x, y, bounds.width() / 2f, paint)
            paint.color = HomeStyle.WHITE
            canvas.drawText(letter, x, y - (paint.descent() + paint.ascent()) / 2, paint)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }.apply { setBounds(0, 0, dp(20), dp(20)) }

    /**
     * What's New as a deck (owner's pick B, "Tour", 2026-12-19): one card per story and one per part of a story, a strip
     * that shows where the remote is, and Got It / Earlier Versions. Notes come from CHANGELOG.md (or this language's
     * release notes). Pictures load only while the page is open, off the main thread, at the slot's size: the card shown
     * and the ones either side of it.
     */
    @JvmOverloads // the Java tests open it by version alone
    protected fun whatsNew(version: String = Updates.mine(this), quiet: Boolean = false, at: Int = 0, drawn: () -> Unit = {}) {
        val changelog = runCatching { assets.open("CHANGELOG.md").bufferedReader().use { it.readText() } }.getOrDefault("")
        @Suppress("DEPRECATION") val language = resources.configuration.locale.language
        val localized = if (language == "en") "" else try {
            assets.open("release-notes/$language.md").bufferedReader().use { it.readText() }
        } catch (_: java.io.FileNotFoundException) { "" }
        val debug = applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        fun changesOf(of: String) = changesFor(localized, of).ifEmpty { changesFor(changelog, of) }
        val preview = if (debug) changesFor(changelog, "Unreleased") else emptyList()
        val changes = preview.ifEmpty { changesOf(version) }.ifEmpty { changesFor(changelog, "Unreleased") }
        if (changes.isEmpty()) {
            if (!quiet) choose(getString(R.string.whats_new), listOf(getString(R.string.action_ok)),
                getString(R.string.whats_new_no_notes, version)) {}
            return
        }

        val dialog = android.app.Dialog(this).apply { requestWindowFeature(android.view.Window.FEATURE_NO_TITLE) }
        // The page is laid out on the refs' 960 x 540 dp screen. The app's Large Text ([Settings.uiScale]) grows the
        // density, so its dp are undone here: the layout stays put and only the words grow (as the TV's own font size
        // grows them).
        val unit = resources.displayMetrics.density / builtScale
        fun fixed(v: Int) = (v * unit + 0.5f).toInt()

        fun panel(radius: Int, first: Int, last: Int, edge: Int) =
            GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(first, last)).apply {
                cornerRadius = dp(radius).toFloat()
                setStroke(dp(1), edge)
            }
        // CSS line heights: [height] times the size, the extra split above and below the words, so a block's top and
        // bottom sit where the mock's do.
        fun TextView.leading(height: Float) = apply {
            includeFontPadding = false
            val extra = textSize * height - paint.getFontMetricsInt(null)
            setLineSpacing(extra, 1f)
            setPadding(paddingLeft, (extra / 2).toInt(), paddingRight, (extra / 2).toInt())
        }

        val root = column(Gravity.START).apply {
            setPadding(fixed(PAD), fixed(32), fixed(PAD), fixed(32))
        }
        val versionLabel = text("", SMALL, color = TUNGSTEN)
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(brand(27 / 1.3f / builtScale)) // the wordmark 27 dp high
            addView(View(context).apply { setBackgroundColor(0x50DFB886) }, LinearLayout.LayoutParams(dp(1), fixed(24)).apply {
                marginStart = fixed(12)
                marginEnd = fixed(16)
            })
            addView(text(R.string.whats_new, BODY, bold = true))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(versionLabel)
        }
        root.addView(header, LinearLayout.LayoutParams(-1, fixed(34)))
        root.addView(View(this).apply { setBackgroundColor(0x40DFB886) }, LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = fixed(8)
            bottomMargin = fixed(24)
        })

        // The page: picture at the left, words beside it, then "Next", the strip and the footer at fixed heights.
        val page = FrameLayout(this).apply {
            isFocusable = true // the deck itself takes the remote; it shows no ring of its own
            isFocusableInTouchMode = true // a pick from Earlier Versions puts focus back here after a pointer press too
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        }
        root.addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        fun place(view: View, x: Int, y: Int, w: Int = -2, h: Int = -2, gravity: Int = Gravity.TOP or Gravity.START) =
            page.addView(view, FrameLayout.LayoutParams(if (w < 0) w else fixed(w), if (h < 0) h else fixed(h), gravity).apply {
                marginStart = fixed(x); topMargin = fixed(y)
            })

        fun layer() = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP // every picture is a 16:9 crop; an older one is cut, not squeezed
            background = rounded(0xFF120E0B.toInt(), 7)
            clipToOutline = true
        }
        val under = layer()
        val picture = layer()
        val frame = FrameLayout(this).apply {
            background = panel(10, 0xFF31271F.toInt(), 0xFF241C16.toInt(), 0x7AD9B889)
            setPadding(fixed(3), fixed(3), fixed(3), fixed(3))
            addView(under, FrameLayout.LayoutParams(fixed(520), fixed(293)))
            addView(picture, FrameLayout.LayoutParams(fixed(520), fixed(293)))
        }
        place(frame, 0, 0)

        val words = column(Gravity.START)
        val titleView = text("", 26f, bold = true).apply { breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE }
        val meta = text("", SMALL, bold = true, color = TUNGSTEN).leading(1.3f)
        val summary = text("", 16f, color = TEXT_2).apply {
            background = LayerDrawable(arrayOf(rounded(0xA9EAC68C.toInt(), 0))).apply {
                setLayerGravity(0, Gravity.START or Gravity.FILL_VERTICAL)
                setLayerWidth(0, dp(1))
            }
        }.leading(1.4f).apply {
            setPaddingRelative(fixed(12), paddingTop, 0, paddingBottom)
            breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE // greedy, as the refs wrap
        }
        val pathView = text("", SMALL, color = TEXT_2).leading(1.4f).apply {
            setPadding(fixed(12), fixed(8) + paddingTop, fixed(12), fixed(8) + paddingBottom)
            background = panel(7, 0xFF2C221B.toInt(), 0xFF271E18.toInt(), 0x48DFB886)
            breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
        }
        val contents = column(Gravity.START)
        words.addView(titleView)
        words.addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = fixed(8) })
        words.addView(summary, LinearLayout.LayoutParams(-1, -2).apply { topMargin = fixed(12) })
        words.addView(pathView, LinearLayout.LayoutParams(-2, -2).apply { topMargin = fixed(12) })
        words.addView(contents, LinearLayout.LayoutParams(-1, -2).apply { topMargin = fixed(16) })
        // The words end at the limit (16 dp above the strip, or above "Next" when they sit over it): words that would
        // run past it fade out there instead of covering "Next", the strip or the footer. Never focused, never scrolled.
        val column = android.widget.ScrollView(this).apply {
            isFocusable = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(fixed(24))
            addView(words, FrameLayout.LayoutParams(-1, -2))
        }
        place(column, 550, 0, 314, 339)

        val chevron = ImageView(this).apply { // the one "OK opens it" mark (D06), as [opens] draws it
            setImageResource(R.drawable.ic_chevron_end)
            imageTintList = android.content.res.ColorStateList.valueOf(TEXT_2)
        }
        val nextTitle = text("", SMALL, bold = true).apply { includeFontPadding = false; setLineSpacing(0f, 1f) }
        val next = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(R.string.whats_new_next, SMALL, bold = true, color = TEXT_2).apply { includeFontPadding = false; setLineSpacing(0f, 1f) })
            addView(chevron, LinearLayout.LayoutParams(fixed(12), fixed(12)).apply { marginStart = fixed(8); marginEnd = fixed(8) })
            addView(nextTitle)
        }
        place(next, 0, 314)

        // One tick per card: 12 dp before a story, 4 dp before its parts, so a story's parts read as one group.
        val strip = object : View(this) {
            var starts = BooleanArray(0)
            var current = 0
                set(value) { field = value; invalidate() }
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val box = RectF()
            override fun onDraw(canvas: Canvas) {
                val n = starts.size
                if (n == 0) return
                val d = unit
                var gaps = 0f
                for (i in 1 until n) gaps += if (starts[i]) 12 * d else 4 * d
                val w = (width - gaps) / n
                var x = 0f
                for (i in 0 until n) {
                    if (i > 0) x += if (starts[i]) 12 * d else 4 * d
                    paint.color = if (i == current) TUNGSTEN else if (i < current) TUNGSTEN and 0x80FFFFFF.toInt() else 0x40DFB886
                    box.set(x, 0f, x + w, height.toFloat())
                    canvas.drawRoundRect(box, 2 * d, 2 * d, paint)
                    x += w
                }
            }
        }
        place(strip, 0, 355, -1, 4)

        val gotIt = pill(R.string.action_got_it).quietPill().apply { setOnClickListener { dialog.dismiss() } }
        val earlier = pill(R.string.whats_new_earlier).quietPill()
        val count = text("", SMALL, color = TEXT_2).apply { includeFontPadding = false; setLineSpacing(0f, 1f) }
        place(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(gotIt)
            addView(earlier, LinearLayout.LayoutParams(-2, -2).apply { marginStart = fixed(8) })
            addView(count, LinearLayout.LayoutParams(-2, -2).apply { marginStart = fixed(24) })
        }, 0, 0, gravity = Gravity.BOTTOM or Gravity.START) // at the page's foot (y 375 at Normal); a taller pill grows up

        // The deck: each story, then each of its parts; the Spotlights first, as the list had them.
        class Card(val story: Change, val part: Int) {
            val entry get() = if (part == 0) story else story.parts[part - 1]
            // A part with no picture of its own keeps its story's, so the page doesn't jump.
            val art get() = (entry.image ?: entry.detailImage ?: story.image ?: story.detailImage)
        }
        val shipped = assets.list("whats-new")?.toSet().orEmpty() // a marker naming a picture no longer in the app shows none
        var cards = emptyList<Card>()
        var current = 0
        var shownVersion = version
        fun Card.still() = art?.takeIf { it.substringAfter('/') in shipped }

        // Pictures: decoded on [reader]'s thread at the slot's size; the card shown and the ones either side of it are kept
        // (at most 3, about 1042 x 586 on a 1080p screen, hardware bitmaps freed by the GC once dropped).
        val slot = fixed(520)
        val slotHeight = fixed(293)
        val pictures = HashMap<String, Bitmap>()
        val glows = HashMap<String, Int>()
        val loading = HashSet<String>()
        val wanted = java.util.concurrent.atomic.AtomicReference(emptyList<String>()) // trimPictures()'s, for [reader]
        val reader = Executors.newSingleThreadExecutor() // its own: [pool] can be full of Home's requests
        var open = true
        var shown: String? = null
        var behind: String? = null
        var reading = 0 // which read() a decode belongs to: one from a version no longer shown is dropped
        val neutral = 0xFF34271F.toInt()
        var ambient = neutral
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(neutral, 0xFF140F0D.toInt()))
        // The stills are whole 1920 x 1080 screens: scaled here, once, to just cover the slot, so the page draws them pixel for
        // pixel. Sampling alone would halve them to 960, under the slot, and the page would stretch that. Smaller art stays.
        fun decode(path: String): Bitmap? = runCatching {
            val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            assets.open(path).use { android.graphics.BitmapFactory.decodeStream(it, null, size) }
            var sample = 1
            while (size.outWidth / (sample * 2) >= slot && size.outHeight / (sample * 2) >= slotHeight) sample *= 2
            assets.open(path).use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            }?.let { full ->
                val by = maxOf(slot / full.width.toFloat(), slotHeight / full.height.toFloat())
                if (by >= 1f) full else Bitmap.createScaledBitmap(full, Math.round(full.width * by), Math.round(full.height * by), true)
                    .also { if (it !== full) full.recycle() }
            }
        }.getOrNull()
        fun glow(bitmap: Bitmap) = samplePixels(bitmap, 12, 8)?.let(::filmGlow)?.let { color ->
            Color.rgb((Color.red(color) + 112) / 4, (Color.green(color) + 82) / 4, (Color.blue(color) + 66) / 4)
        } ?: neutral

        val fade = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 160L
            interpolator = EASE_OUT
            addUpdateListener { picture.alpha = it.animatedFraction }
        }
        fun paint(path: String?) {
            val bitmap = path?.let { pictures[it] }
            if (path != null && bitmap == null) return // still decoding: the slot keeps its picture until load() paints
            val color = path?.let { glows[it] } ?: neutral
            if (color != ambient) {
                ambient = color
                root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(color, 0xFF140F0D.toInt()))
            }
            if (path == shown) return
            val animate = bitmap != null && (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled())
            val previous = if (picture.alpha >= 0.5f || behind == null) shown else behind
            fade.cancel()
            behind = if (animate) previous else null
            under.setImageDrawable(behind?.let { BitmapDrawable(resources, pictures.getValue(it)) })
            shown = path
            picture.setImageDrawable(bitmap?.let { BitmapDrawable(resources, it) })
            picture.alpha = if (animate) 0f else 1f
            if (animate) fade.start()
        }
        // A jump or interrupted fade can still be showing art outside the new neighbourhood.
        fun trimPictures(): List<String> {
            val paths = setOfNotNull(cards[current].still(), shown, behind, cards.getOrNull(current + 1)?.still(),
                cards.getOrNull(current - 1)?.still()).take(3)
            pictures.keys.retainAll(paths)
            glows.keys.retainAll(paths)
            wanted.set(paths)
            return paths
        }
        fun load(path: String) {
            if (!open || path in pictures || !loading.add(path)) return // closed: [reader] is too
            val of = reading
            reader.execute {
                var passed = false // its card went by while it waited
                val bitmap = synchronized(pictures) { // one whole screenshot (8 MB) in memory at a time
                    passed = path !in wanted.get()
                    if (passed) null else decode(path)
                }
                val color = bitmap?.let(::glow) ?: neutral // before toGpu(), which recycles the decoded bitmap
                val gpu = bitmap?.toGpu()
                main.post {
                    if (!open || of != reading) return@post
                    loading.remove(path)
                    if (path !in trimPictures()) return@post
                    if (passed) return@post load(path) // back on it since
                    if (gpu == null) {
                        if (path == cards[current].still()) paint(null)
                        return@post
                    }
                    pictures[path] = gpu
                    glows[path] = color
                    if (path == cards[current].still()) paint(path)
                }
            }
        }

        fade.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                under.setImageDrawable(null)
                behind = null
                if (open && picture.alpha == 1f) trimPictures().forEach(::load)
            }
        })

        val contentRows = ArrayList<LinearLayout>()
        fun bold(line: String): CharSequence = changeLine(line).apply {
            getSpans(0, length, android.text.style.StyleSpan::class.java).forEach { // bold words in full white
                setSpan(android.text.style.ForegroundColorSpan(TEXT), getSpanStart(it), getSpanEnd(it), 0)
            }
        }
        // No one-word last line: the last two words share a no-break space.
        fun glue(line: CharSequence): CharSequence {
            val last = line.lastIndexOf(' ')
            if (last <= 0) return line
            return android.text.SpannableStringBuilder(line).replace(last, last + 1, "\u00a0")
        }
        fun group(story: Change): String {
            val name = story.group ?: getString(R.string.whats_new_group)
            return if (language == "en") HomeStyle.titleCase(name) else name
        }
        val own = if (changes === preview) "Unreleased" else version
        fun show(index: Int) {
            current = index
            newsCard = if (shownVersion == own) index else 0
            val card = cards[index]
            val entry = card.entry
            val art = card.still()
            frame.visibility = if (art == null) View.GONE else View.VISIBLE
            (column.layoutParams as FrameLayout.LayoutParams).apply { // beside the picture, or the full width above "Next"
                val x = fixed(if (art == null) 0 else 550); val y = fixed(if (art == null) 24 else 0)
                val w = fixed(if (art == null) 600 else 314); val h = fixed(if (art == null) 298 - 24 else 339)
                if (marginStart != x || topMargin != y || width != w || height != h) {
                    marginStart = x; topMargin = y; width = w; height = h; column.layoutParams = this
                }
            }
            titleView.text = glue(entry.title.ifEmpty { entry.text })
            titleView.textSize = if (art == null) 30f else 26f
            titleView.leading(1.15f)
            val story = card.story
            meta.text = when {
                card.part > 0 -> getString(R.string.whats_new_part, card.part, story.parts.size) + " · " + story.title
                story.parts.isEmpty() -> group(story)
                else -> group(story) + " · " + plural(R.plurals.whats_new_parts, story.parts.size)
            }
            val copy = if (entry.title.isEmpty()) "" else entry.summary
            summary.text = glue(bold(copy))
            summary.visibility = if (copy.isEmpty()) View.GONE else View.VISIBLE
            val path = entry.settingsPath
            pathView.visibility = if (path == null) View.GONE else View.VISIBLE
            if (path != null) {
                val steps = path.split(" → ")
                // Each step one unit, the line breaking only after a "›" (no-break spaces inside a step and before it).
                val units = steps.map { it.replace(' ', '\u00a0') }
                pathView.text = bold(units.dropLast(1).joinToString("\u00a0\u00a0›  ", postfix = "\u00a0\u00a0›  ") + "**" + units.last() + "**")
            }
            val parts = if (card.part == 0) story.parts else emptyList()
            contents.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
            while (contentRows.size < parts.size) contentRows += LinearLayout(this).apply {
                addView(text("", SMALL, bold = true, color = TUNGSTEN).apply { minWidth = fixed(12) }.leading(1.3f))
                addView(text("", SMALL, color = TEXT_2).leading(1.3f), LinearLayout.LayoutParams(-2, -2).apply { marginStart = fixed(8) })
            }
            contents.removeAllViews()
            parts.forEachIndexed { i, part ->
                val row = contentRows[i]
                ((row.getChildAt(0)) as TextView).text = (i + 1).toString()
                ((row.getChildAt(1)) as TextView).text = part.title
                contents.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = fixed(4) })
            }
            val following = cards.getOrNull(index + 1)
            next.visibility = if (following == null) View.INVISIBLE else View.VISIBLE
            nextTitle.text = following?.entry?.let { it.title.ifEmpty { it.text } }.orEmpty()
            strip.current = index
            count.text = getString(R.string.whats_new_count, index + 1, cards.size)
            paint(art)
            trimPictures().forEach(::load)
        }

        fun read(list: List<Change>, of: String, from: Int = 0) {
            shownVersion = of
            versionLabel.text = if (list === preview) getString(R.string.whats_new_preview) else getString(R.string.whats_new_version, of)
            val highlights = showcaseHighlights(list)
            cards = (highlights + list.filter { it !in highlights }).flatMap { story -> (0..story.parts.size).map { Card(story, it) } }
            strip.starts = BooleanArray(cards.size) { cards[it].part == 0 }
            reading++
            pictures.clear()
            glows.clear()
            loading.clear()
            paint(null)
            show(from.coerceIn(0, cards.lastIndex))
        }
        read(changes, own, at)

        // Earlier Versions: ChadFlix's releases in the bundled CHANGELOG, newest first; a pick reads that one here.
        val versions = changelog.lines().filter { it.startsWith("## ") && "chadflix" in it }.map { it.removePrefix("## ").trim() }
            .take(8) // the most choose() draws whole at Large Text, so the picker needs no scroll rail
        earlier.setOnClickListener {
            // A test build (…28-wn2) ticks the release it reads.
            choose(getString(R.string.whats_new_earlier), versions, checked = versions.indexOfFirst { shownVersion == it || shownVersion.startsWith("$it-") }) { i ->
                val picked = changesOf(versions[i])
                if (picked.isNotEmpty() && dialog.isShowing) { read(picked, versions[i]); page.requestFocus() }
            }
        }

        // The remote (B's key table). Right or OK: the next card, then Got It. Left: the card before. Down: the next
        // story, then Got It. Up: the story's own card, or the story before. In the footer, Left and Right move between
        // the pills and Up goes back to the deck. Back closes the page.
        var held = -1 // a key whose press this page used: its release is used too
        dialog.setOnKeyListener { _, code, event ->
            if (event.action == android.view.KeyEvent.ACTION_UP) return@setOnKeyListener (code == held).also { if (it) held = -1 }
            if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val first = event.repeatCount == 0 // a held key walks the deck but stops at its end
            val focus = dialog.currentFocus
            val used = when {
                focus === page -> when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> {
                        if (current < cards.lastIndex) show(current + 1) else if (first) gotIt.requestFocus(); true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (current > 0) show(current - 1); true }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val story = (current + 1 until cards.size).firstOrNull { cards[it].part == 0 }
                        if (story != null) show(story) else if (first) gotIt.requestFocus(); true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        val story = if (cards[current].part > 0) current - cards[current].part else (current - 1 downTo 0).firstOrNull { cards[it].part == 0 }
                        if (story != null) show(story); true
                    }
                    else -> false
                }
                focus === gotIt || focus === earlier -> when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> !first || page.requestFocus()
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { if (first) earlier.requestFocus(); true }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (first) gotIt.requestFocus(); true }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> false
                }
                else -> false
            }
            if (used) held = code
            used
        }
        dialog.setOnDismissListener {
            open = false
            wanted.set(emptyList()) // what still waits is skipped
            reader.shutdown()
            if (news === dialog) news = null
            fade.cancel()
            picture.setImageDrawable(null)
            shown = null
            pictures.clear()
            glows.clear()
            loading.clear()
        }

        dialog.setContentView(root)
        focusLeaving()
        dialog.show()
        news = dialog
        root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                root.viewTreeObserver.removeOnPreDrawListener(this)
                main.post { if (news === dialog) drawn() }
                return true
            }
        })
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            setLayout(-1, -1)
        }
        page.requestFocus()
    }

    /** Nothing to show, on any page (D29): body grey, one voice. */
    protected fun emptyState(message: CharSequence) = text(message.toString(), BODY, color = TEXT_2).onArt()

    protected fun emptyState(words: Int) = emptyState(getString(words))

    /** [failed]'s button on its own. */
    internal fun failedButton(retry: () -> Unit): TextView = failed("", retry).getChildAt(1) as TextView

    /** One glass error card with a plain message and a next action. */
    protected fun failed(message: String, retry: () -> Unit) = column(Gravity.START,
        text(message, BODY, color = TEXT),
        pill(R.string.action_try_again).apply { setOnClickListener { retry() } }.marginTop(16),
    ).apply {
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = glassOver(this, 14, shade = FROST_READING)
    }

    // House Lights' shared values. Screens keep their layout and content; the helpers above own component styling.
    // Inter is a variable font. Android 6 and 7 have no Typeface.Builder to pick its weight (calling it crashed Alder at
    // launch there), so they get Inter's default weight and a synthetic bold for semi-bold.
    private class Fonts(assets: android.content.res.AssetManager) {
        val medium: Typeface = if (android.os.Build.VERSION.SDK_INT >= 26)
            Typeface.Builder(assets, "fonts/inter.ttf").setFontVariationSettings("'wght' 500").setWeight(500).build()
        else Typeface.createFromAsset(assets, "fonts/inter.ttf")
        val semiBold: Typeface = if (android.os.Build.VERSION.SDK_INT >= 26)
            Typeface.Builder(assets, "fonts/inter.ttf").setFontVariationSettings("'wght' 600").setWeight(600).build()
        else Typeface.create(medium, Typeface.BOLD)
        val bold: Typeface = if (android.os.Build.VERSION.SDK_INT >= 26) // ChadFlix: headings that must not read as rows
            Typeface.Builder(assets, "fonts/inter.ttf").setFontVariationSettings("'wght' 700").setWeight(700).build()
        else Typeface.create(medium, Typeface.BOLD)
    }

    companion object {
        // One tick for all screens, so moving between them never leaves the uploader idle long enough to lose its
        // context (Images.keepUploaderWarm). Android drops it after 2 s without an upload; each upload costs the
        // platform about 19 thread switches, so the tick runs as seldom as that allows.
        private val warmTicks = Handler(Looper.getMainLooper())
        private val warmUploader = object : Runnable {
            override fun run() {
                Images.keepUploaderWarm()
                warmTicks.postDelayed(this, 1500L)
            }
        }
        private var loadedFonts: Fonts? = null // main thread only
        /** Tests only: every word drawn this much wider, as a TV's glyphs are (the rig draws Inter 4 to 7% narrower). */
        @JvmField var textWiden = 1f
        const val PAD = 48
        const val TILE_RADIUS = 8
        const val GLASS_INSET = 28 // dp a glass panel sits in from the screen's edges
        const val FROST_W = 360 // px the art is shrunk to before the blur: wider is less blur (240 read as fog, 480 as smeared)
        const val FROST_READING = 0.35f
        const val FROST_DENSE = 0.55f
        const val HERO_W = 520 // dp: a title's block on Home and its page, half the screen so the story reads in full lines
        const val BUTTON_H = 34
        const val ICON_BUTTON_H = 33 // the title page's icons
        /** The title page's like, watchlist and More Like This buttons, named by state: an icon button whose text is one of these draws it. */
        val TITLE_ICONS = mapOf("like" to R.drawable.ic_like, "liked" to R.drawable.ic_liked, "save" to R.drawable.ic_save, "saved" to R.drawable.ic_saved,
            "party" to R.drawable.ic_watch_party, "layers" to R.drawable.ic_layers)
        const val PILL_MIN_W = 64 // Material's shortest text button
        const val CHIP_H = 24 // the mocks' 46–48 px chips
        const val CARD_GROW = 1.06f
        const val GRID_GROW = 1.05f
        const val CHIP_GROW = 1.04f // a wide chip grown as much as a card filled the gap to its neighbour
        const val CARD_LIFT = 8

        // Motion (design/DESIGN_SYSTEM.md "Motion"). Screens use these, never a number: things arrive easing out, leave
        // faster easing in, and focus settles with a small overshoot. Only alpha and transforms move: this TV's GPU
        // has ~4 ms a frame to spare (issue 17). Android's animation scale (and Remove animations) shortens all of them.
        const val FOCUS_MS = 150L // focus moves, small state changes
        const val QUICK_MS = 180L // something leaves
        const val ENTER_MS = 240L // a panel, overlay or line arrives
        const val PAGE_MS = 300L // a page's content changes; screens open and close
        const val IDLE_MS = 400L // the UI dims or comes back
        const val ART_MS = 600L // a backdrop crossfades
        const val LIGHTS_MS = 800L // first art after launch: the lights rise
        const val PUSH_IN_MS = 20_000L // the backdrop's slow push-in
        const val PUSH_IN = 1.03f
        const val ARRIVE = 1.04f // a title page's art starts this close and settles back to 1
        val EASE_OUT: android.animation.TimeInterpolator = android.view.animation.DecelerateInterpolator(1.5f)
        val EASE_IN: android.animation.TimeInterpolator = android.view.animation.AccelerateInterpolator(1.5f)
        val SETTLE: android.animation.TimeInterpolator = android.view.animation.OvershootInterpolator(1.2f)
        // Spacing, everywhere rows of pictures appear: between cards, from a row's heading to its cards (plus room for
        // the focused card to grow), and above a heading, so each heading belongs to the row under it.
        const val CARD_GAP_RAIL = 16
        const val POSTER_W = 88
        const val POSTER_H = 132
        const val HEADING_GAP = 24
        const val SECTION_GAP = 32
        const val ROW_H = 42 // one-line list row (Settings)
        const val ROW_H2 = 48 // two-line list row (name over what it does)
        const val PANEL_W = 0.573f // share of the screen a list panel takes, beside its side note
        const val DOT = "  ·  "

        const val WORDMARK = 22f // sp, "Alder" beside its mark
        // Alder's Instrument Serif sizes (38, 28.5, 19 sp), now Inter semi-bold: about three quarters as large reads the same.
        const val SERIF_HERO = 29f
        const val SERIF_TITLE = 21f
        const val SERIF_NAME = 15.5f
        const val BODY = 14.5f
        internal const val PICKER_HEADING_SP = 15f
        private const val PICKER_TITLE_SP = 14f
        internal const val PICKER_ROW_SP = 13.5f
        private const val MESSAGE_W = 236 // a list's title and message wrap here: the old 276 dp list less its padding
        private const val LIST_MAX_W = 480 // the widest a pick list gets
        const val SMALL = 12.5f
        // D09: two all-capitals styles. A section label (THE STORY, CAST, SHOWING, What's New's groups), and a tag on
        // a row or badge (THIS PROFILE, BEST MATCH, DOLBY); nothing in capitals is smaller than a tag.
        const val LABEL_SP = 11f
        const val LABEL_TRACK = 0.1f
        const val TAG_SP = 9.5f
        const val TAG_TRACK = 0.06f
        const val CODE = 36f
        val LEADING = mapOf(SERIF_HERO to 34f, SERIF_TITLE to 26f, SERIF_NAME to 20f, BODY to 20f, SMALL to 17f, CODE to 40f,
            13.5f to 17f) // ChadFlix: the hero's plot, the same ~1.36 leading as SMALL

        const val BASE = 0xFF0E0C0A.toInt()
        const val CARD_PLACEHOLDER = 0xFF28221E.toInt()
        const val CARD_DIM = 0.45f
        const val GRID_DIM = 0.25f
        const val CARD_CONTINUE_DIM = 0.45f
        const val TEXT = 0xFFF3EEE6.toInt()
        const val TEXT_2 = 0xB8F3EEE6.toInt()
        const val TEXT_3 = 0x73F3EEE6
        const val TUNGSTEN = 0xFFF3D9B1.toInt()
        const val TUNGSTEN_RIM = 0x99F3D9B1.toInt()
        const val TUNGSTEN_GLOW = 0x59F3D9B1
        const val GLASS = 0x4D28221C
        const val GLASS_FOCUSED = 0x3DF3EEE6 // a lit face: with no rim, the fill alone carries focus
        const val GLASS_EDGE = 0x24FFF0DC
        const val GLASS_HIGHLIGHT = 0x4DFFF5E6
        const val VIDEO_GLASS_BASE = 0xD90E0C0A.toInt()
        const val VIDEO_CONTROL_BASE = 0xA60E0C0A.toInt()
        const val ROW_FOCUSED = 0x29F3EEE6
        const val CHIP_REST = 0xE6191512.toInt() // list chips over posters: near-solid smoked glass
        const val CHIP_FOCUSED = 0xFF4C4136.toInt()
        const val SEGMENT = 0x12FFFFFF
        const val FOCUSED_VALUE = 0xAD000000.toInt()
        // A chosen filter's pill (Neon A's .fpill.active): a warm tint, a tungsten edge, its name in faded tungsten.
        const val CHOSEN_FILL = 0x24F3D9B1
        const val CHOSEN_EDGE = 0x61F3D9B1
        const val CHOSEN_NAME = 0xB8F3D9B1.toInt()
        const val VALUE_MIN = 40 // the shortest a pill's value is cut to so the bar fits
        const val KEY_MIN = 56 // the shortest a pill's name is cut to, after the values
        const val DROP = 6 // between a pill and its list
        const val BAR_H = 28 // filter pills (Neon A's 54 px, Voice Search's height); All Activity's title
        const val LIST_BAND_H = 26 // 5A's band, and its Sort pill
        const val SORT_SP = 13f // 5A's band
        const val SORT_GAP = 5 // in [sortPill], between "Sort", its value and the chevron
        const val BAND_TEXT_SCALE = 0.96f // Inter’s measured 1080p band against 5A
        const val PROGRESS_TRACK = 0x9938322C.toInt() // visible over both light and dark poster art without a scrim
        const val FOCUS_BACK_MS = 1_000L // a window opening this soon after a list closed was the pick's own ([focusLeaving])
        internal val pool = Executors.newFixedThreadPool(6)
    }
}

/**
 * One changelog entry and the "### " heading it sits under (New, Easier to use, Fixes), null above the first. A story
 * with [parts] (its two-space sub-bullets, in order) is one entry: one Spotlight, one card and then one per part.
 */
internal class Change(
    val group: String?,
    val text: String,
    val spotlight: Boolean = false,
    val image: String? = null,
    val detailImage: String? = null,
) {
    val parts = ArrayList<Change>()

    /** The bold lead-in title from **Title.** or **Small fixes for Search:**, without markdown marks or its stop. */
    val title: String get() = Regex("""\*\*(.+?)\*\*""").find(text)?.groupValues?.get(1)?.trimEnd('.', ':').orEmpty()

    /**
     * The description after the bold lead-in title, keeping markdown marks for changeLine(). It reads as its own
     * sentence: a "Small fixes for Search: the remote…" entry's text starts with a capital.
     */
    val description: String get() = text.replaceFirst(Regex("""^\s*-\s*"""), "")
        .replaceFirst(Regex("""^\s*\*\*(.+?)\*\*[.:]?\s*"""), "").trim()
        .let { d -> Regex("""^\**(\p{Ll})""").find(d)?.groups?.get(1)?.let { d.replaceRange(it.range, it.value.uppercase()) } ?: d }

    private val path get() = changeSettingsPath.find(description)
    val settingsPath: String? get() = path?.groupValues?.get(1)
    val summary: String get() = path?.let { description.substring(0, it.range.first).trimEnd() } ?: description
}

private val changeSettingsPath = Regex("""(?:^|(?<=\.)\s+)\*\*((?:Settings|Audio & [Ss]ubtitles) → [^*]+)\*\*\.?$""")

/** Spotlight markers set the short first view. Older changelogs fall back to their first seven entries. */
internal fun showcaseHighlights(changes: List<Change>): List<Change> =
    changes.filter { it.spotlight }.ifEmpty { changes.take(7) }

/**
 * The entries under "## [version]" in CHANGELOG.md, without their "- "; empty when that version has no section. A
 * bullet indented by exactly two spaces is a part of the bullet above it; deeper bullets, `>` blocks and the rest stay
 * GitHub-only.
 */
internal fun changesFor(changelog: String, version: String): List<Change> {
    val lines = changelog.lines()
    fun heading(of: String) = lines.indexOfFirst { it.trim() == "## $of" }.takeIf { it >= 0 }
    // A test build (1.4-chadflix.17-audit7, -rc1, -b15A, -wt-staging14) reads its release's section.
    val start = heading(version) ?: heading(version.replace(Regex("""-(?:wt-staging\d*|(?:rc|audit|tp\d|b\d|trailers\d)\w*|[a-z]+\d+[A-Z]?)$"""), "")) ?: return emptyList()
    var group: String? = null
    var spotlight = false
    var image: String? = null
    var detailImage: String? = null
    var story: Change? = null // the bullet a part belongs to; none right after a heading
    val marker = Regex("""^<!--\s*Spotlight\s*(?::\s*(\S+))?\s*-->$""")
    val detailMarker = Regex("""^<!--\s*Detail:\s*(\S+)\s*-->$""")
    val changes = ArrayList<Change>()
    lines.drop(start + 1).takeWhile { !it.startsWith("## ") }.forEach { line ->
        val spot = marker.find(line.trim())
        val detail = detailMarker.find(line.trim())
        val part = line.startsWith("  - ") && story != null
        when {
            line.startsWith("### ") -> { group = line.removePrefix("### ").trim(); story = null }
            spot != null -> { spotlight = true; image = spot.groupValues[1].ifEmpty { null } }
            detail != null -> detailImage = detail.groupValues[1]
            part -> story!!.parts += Change(group, line.removePrefix("  - ").trim(), detailImage = detailImage) // never a Spotlight
            line.startsWith("- ") || line.startsWith("  - ") ->
                changes += Change(group, line.trim().removePrefix("- ").trim(), spotlight, image, detailImage).also { story = it }
            else -> return@forEach
        }
        if (spot == null && detail == null) { spotlight = false; image = null; detailImage = null }
    }
    return changes
}

/** [text] cut to the whole words before [fits] (where Android put its own "…"), the dots right after the last one. */
internal fun wordCut(text: CharSequence, fits: Int): String {
    var end = fits.coerceIn(0, text.length)
    if (end < text.length && !text[end].isWhitespace()) while (end > 0 && !text[end - 1].isWhitespace()) end--
    val kept = text.substring(0, end).trimEnd { it.isWhitespace() || it in ",;:.…-–—" }
    return "${kept.ifEmpty { text.substring(0, fits.coerceIn(0, text.length)) }}…"
}

/** A plot whose cut falls between words: Android's own ellipsis cuts inside one. Needs maxLines and ellipsize END. */
internal class PlotText(context: Context) : TextView(context) {
    private var full: CharSequence? = null
    private var cutting = false
    private var measuredFor = 0 // the last width spec
    private var cutWidth = 0 // the width spec and lines the shown cut was made for; 0 when the whole plot shows
    private var cutLines = 0

    override fun setText(text: CharSequence?, type: BufferType?) {
        if (cutting) return super.setText(text, type)
        // The same plot bound again keeps the cut already shown (a new width or line count recuts it in onMeasure).
        if (text is String && text == full) return
        full = text
        cutWidth = 0
        super.setText(text, type)
        cut() // a box of fixed size lays new words out at once, without measuring again
    }

    private fun show(words: CharSequence?) {
        // Measured before it is added (a page's ink offsets): TextView.setText reads the params, so give it some.
        if (layoutParams == null) layoutParams = android.view.ViewGroup.LayoutParams(-2, -2)
        cutting = true
        text = words
        cutting = false
    }

    private fun cut(): Boolean {
        val shown = layout ?: return false
        val last = minOf(shown.lineCount, maxLines) - 1
        if (last < 0 || shown.getEllipsisCount(last) == 0) return false
        val words = full ?: return false
        cutWidth = measuredFor
        cutLines = maxLines
        show(wordCut(words, shown.getLineStart(last) + shown.getEllipsisStart(last)))
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        measuredFor = widthMeasureSpec
        // Another width or number of lines than the cut was made for: start again from the whole plot.
        if (cutWidth != 0 && (cutWidth != widthMeasureSpec || cutLines != maxLines)) { cutWidth = 0; show(full) }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (cut()) super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

private val nameSpace = Regex("""(?<![→›·]) (?![→›])""")

/**
 * A bold run of [changeLine]: a name keeps its words together with no-break spaces; two names joined by "·" ("In
 * Theaters · Stream Available") may break after the dot; a sentence (ending in ".") wraps.
 */
internal fun boldName(bold: String): String = if (bold.endsWith('.')) bold else bold.replace(nameSpace, "\u00a0")

/**
 * A changelog entry as it reads on screen: **bold** in bold, `code` and the other marks left out. A bold name is a
 * control's name and stays on one line ("Add to a Watchlist", not "Add / to a Watchlist"); a path breaks only at its
 * arrows, two names only after their "·", and a bold sentence (ending in ".") wraps as usual.
 */
internal fun changeLine(change: String): android.text.SpannableStringBuilder {
    val out = android.text.SpannableStringBuilder()
    Regex("""\*\*(.+?)\*\*|`(.+?)`""").let { marks ->
        var at = 0
        marks.findAll(change).forEach { m ->
            out.append(change, at, m.range.first)
            val bold = boldName(m.groupValues[1])
            if (bold.isNotEmpty()) {
                val start = out.length
                out.append(bold)
                out.setSpan(android.text.style.StyleSpan(Typeface.BOLD), start, out.length, 0)
            } else out.append(m.groupValues[2])
            at = m.range.last + 1
        }
        out.append(change, at, change.length)
    }
    return out
}
