package dev.alder

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.Keyframe
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.util.Property
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.TextView

/** Animators run (Remove animations off); before API 26 they always do, ending at once when the scale is 0. */
internal fun animationsOn() = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

private const val PILL_PREFS = "searchPill"

/** Last known button state for a cold first layout only. Prompts still use Stremio.searchAddons. */
internal fun searchAiAvailable(c: Context): Boolean {
    val profile = Profiles.active(c) ?: return false
    val prefs = c.getSharedPreferences(PILL_PREFS, Context.MODE_PRIVATE)
    val key = "ai@${profile.id}"
    val saved = prefs.getBoolean(key, false)
    val available = Stremio.cachedAiSearch(profile.authKey) ?: return saved
    if (saved != available) prefs.edit().putBoolean(key, available).apply()
    return available
}

internal fun forgetSearchAi(c: Context, id: String) {
    c.getSharedPreferences(PILL_PREFS, Context.MODE_PRIVATE).edit().remove("ai@$id").apply()
}

/**
 * The tab ids Search's top bar last had (they add Live and per-type tabs), so its first layout already has
 * them and the names don't shift when they arrive; [save] keeps a newly fetched list, empty too. Per profile: each has
 * its own add-ons.
 */
internal fun searchTabs(c: Context, save: List<String>? = null): List<String> = withFixedTabs(savedTabs(c, save))

/** [tabs] with Home's fixed pages a list saved by an earlier version lacks (Calendar), each after the one it follows. */
internal fun withFixedTabs(tabs: List<String>): List<String> {
    val fixed = tabsFor(emptyList())
    if (fixed.all { it in tabs }) return tabs
    val out = tabs.toMutableList()
    fixed.forEachIndexed { i, id -> if (id !in out) out.add(if (i == 0) 0 else out.indexOf(fixed[i - 1]) + 1, id) }
    return out
}

private fun savedTabs(c: Context, save: List<String>?): List<String> {
    val prefs = c.getSharedPreferences(PILL_PREFS, Context.MODE_PRIVATE)
    val key = Settings.profileKey(c, "tabs")
    if (save != null) {
        val words = save.joinToString("\n")
        if (prefs.getString(key, null) != words) prefs.edit().putString(key, words).apply()
        return save
    }
    return prefs.getString(key, null)?.split("\n") ?: tabsFor(prefs.getString(Settings.profileKey(c, "types"), null)?.lines().orEmpty())
}

/**
 * The top bar's page names after the magnifier, as Home shows them: (Settings › Tabs id, the words), in the profile's order,
 * hidden ones gone, Home only when it's the start page. For the bars drawn off Home (Search, the Calendar tab).
 */
internal fun Screen.barTabs(available: List<String>): List<Pair<String, String>> {
    val visible = orderTabs(Settings.tabOrder(this), available).filter { Settings.tabShown(this, it) }
    return (listOfNotNull("home".takeIf { Settings.startTab(this) == "home" }) + visible).map { id ->
        id to when (id) {
            "home" -> getString(R.string.tab_home)
            "discover" -> getString(R.string.tab_discover)
            "shows" -> getString(R.string.tab_shows)
            "movies" -> getString(R.string.tab_movies)
            "live" -> getString(R.string.tab_live)
            "library" -> getString(R.string.tab_my_list)
            "letterboxd" -> getString(R.string.tab_letterboxd)
            "services" -> getString(R.string.tab_services)
            "calendar" -> getString(R.string.tab_calendar)
            else -> typeTabName(this, id.removePrefix("type:")) // Home names a per-type page by its type
        }
    }
}

/** The magnifier's glyph, and the Calendar and Letterboxd tab marks ([calendarMark], [letterboxdMark]), in dp. */
internal const val GLYPH_DP = 18f

/** The Calendar tab as its mark instead of the word (owner 2026-12-15); TalkBack still says "Calendar". */
internal fun TextView.calendarMark() = tabMark(R.drawable.ic_release_calendar)

/** The Letterboxd tab as its logo instead of the word (owner 2026-12-15); TalkBack still says "Letterboxd". */
internal fun TextView.letterboxdMark() = tabMark(R.drawable.ic_letterboxd_tab)

/**
 * A tab as its mark instead of the word, in a slot as wide as the magnifier's (44 dp, the 18 dp glyph centred in it),
 * at the names' height. The mark takes the name's colour as it's drawn, so whatever colours the names (Home, Search,
 * Ask AI, Calendar, [SearchPill]) colours it too; TalkBack keeps the tab's words.
 */
private fun TextView.tabMark(res: Int) {
    val density = resources.displayMetrics.density
    val label = text
    contentDescription = label
    text = ""
    val glyph = (GLYPH_DP * density).toInt()
    val room = (44 * density).toInt() - glyph // as the magnifier's ImageView: 44 dp wide, whatever's left around the glyph
    setPadding(room / 2, paddingTop, room - room / 2, paddingBottom)
    compoundDrawablePadding = 0
    fun ink(color: Int) = context.getDrawable(res)!!.mutate().apply { setTint(color) }
    setCompoundDrawablesRelative(NameInk(this, label, ink(HomeStyle.WHITE), ink(HomeStyle.BLACK)).apply {
        setBounds(0, 0, glyph, glyph)
    }, null, null, null)
}

/** What TalkBack calls a tab: its words, or the mark's own name ("Calendar", "Letterboxd"). */
internal fun TextView.words(): CharSequence =
    if (length() == 0) (compoundDrawablesRelative[0] as? NameInk)?.label ?: text else text

/** The mark in [name]'s text colour: black when the name is black, nothing when it's clear, else white; both tinted once. */
private class NameInk(private val name: TextView, val label: CharSequence, white: Drawable, private val black: Drawable) :
    android.graphics.drawable.DrawableWrapper(white) {
    override fun onBoundsChange(bounds: android.graphics.Rect) { super.onBoundsChange(bounds); black.bounds = bounds }
    override fun draw(canvas: Canvas) {
        val c = name.currentTextColor
        if (Color.alpha(c) == 0) return // under the pill, which draws it ([SearchPill.drawNames])
        if (c == HomeStyle.BLACK) black.draw(canvas) else super.draw(canvas)
    }
}

internal fun Intent.withBarCounts(from: Intent) = putExtra("friendsBadge", from.getIntExtra("friendsBadge", 0))
    .putExtra("notifyBadge", from.getStringExtra("notifyBadge"))

/**
 * A name in a bar drawn off Home: its page opens with no screen change (the pill is already on its name) and this one
 * goes. Home's pages by their English names; the Calendar tab is its own page.
 */
internal fun Screen.openTab(id: String) {
    val page = when (id) {
        "home" -> "Home"; "discover" -> "Discover"; "shows" -> "Shows"; "movies" -> "Movies"; "live" -> "Live"
        "library" -> "My Alder"; "letterboxd" -> LETTERBOXD; "services" -> HomeStyle.SERVICES
        "calendar" -> null
        else -> id.removePrefix("type:")
    }
    // Search opened from the Calendar tab: Calendar is the page under it, so that one comes back, not a second.
    if (page == null && intent.getBooleanExtra("calendar", false)) {
        // Ask AI may also have the original Search between it and Calendar.
        if (intent.getBooleanExtra("aiSearch", false)) startActivity(Intent(this, ReleasesActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        return
    }
    startActivity(if (page == null) calendarIntent().withBarCounts(intent).putExtra("tab", true)
        else Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("page", page))
    finish()
    @Suppress("DEPRECATION") overridePendingTransition(0, 0)
}

/**
 * The Search page's top-bar pill, the designer's variant 1 "Slingshot" (pill-anim-20261124/README.md): one view, behind
 * the pages' names, draws the white pill, the black focus pill and Keyboard | Voice from about 25 floats, each moved by
 * an [ObjectAnimator] whose setter only invalidates (nothing is laid out). The real Voice and Keyboard views stay in the
 * invisible [capsule] as focus targets and give the places, measured once per move ([measure]), not per frame.
 *
 * - Search opens with the capsule already at rest ([openAtRest]); from a page's name on Search's own bar the capsule
 *   opens with the slingshot: the left edge thrown to the capsule's left end, the right edge 50 ms later, the black pill
 *   popping out over the focused item, the icons and words after it (400 ms).
 * - Closing onto a page's name: the mirror, right edge first (300 ms). Between names the pill glides, its leading edge
 *   first. Voice ↔ Keyboard: the black pill's leading edge first, 30 ms ahead, with a small squash (190 ms).
 * - Every move drives every float to its rest from the live value (a float already there costs nothing), so a new move
 *   cancels the running one and carries on from where it is. With animations off every change lands at once.
 */
internal class SearchPill(
    context: Context,
    private val bar: View, // the top bar: focus in it but not on a name or the capsule (the avatar, the gear) dims the capsule
    private val capsule: View?, // Voice and Keyboard, invisible, for focus and places; null on Home
    private val voice: ViewGroup?,
    private val keyboard: ViewGroup?,
    private val slot: View, // the magnifier tab's room
    private val avatar: View, // the pill never draws over it, even overshooting
    private val ai: View? = null,
    private val names: () -> List<TextView>, // the pages' names, coloured by whether the pill covers them
) : View(context) {
    private enum class Mode { OPEN, NAME }
    private var mode = Mode.OPEN
    private var on: View? = null // the capsule item under the black pill, or the name under the white pill
    private var running: AnimatorSet? = null
    private val parts = mutableListOf<Animator>()
    private var animate = true
    private var started = false // nothing is drawn or moved before [openAtRest] or [restOn]
    var listening = false // Voice's mic goes red
    // The state: the white pill, its squash; the black pill, its alpha, scale and squash; the magnifier; each item's
    // icon (alpha, scale) and words (alpha, sideways offset); and whether the pill is lit (gone while the avatar or the gear has the remote).
    private var pillL = 0f; private var pillR = 0f; private var pillT = 0f; private var pillB = 0f; private var squash = 1f
    private var blackL = 0f; private var blackR = 0f; private var blackT = 0f; private var blackB = 0f
    private var blackA = 0f; private var blackS = 1f; private var blackSy = 1f
    private var glyphA = 0f; private var glyphS = 1f
    private var vIconA = 1f; private var vIconS = 1f; private var vWordsA = 1f; private var vWordsX = 0f
    private var kIconA = 1f; private var kIconS = 1f; private var kWordsA = 1f; private var kWordsX = 0f
    private var lit = true

    private class F(name: String, val get: (SearchPill) -> Float, val put: (SearchPill, Float) -> Unit) :
        Property<SearchPill, Float>(Float::class.javaObjectType, name) {
        override fun get(o: SearchPill) = get.invoke(o)
        override fun set(o: SearchPill, v: Float) { put(o, v); o.invalidate() }
    }

    // ---------- places, measured once per move ----------

    private val here = IntArray(2)
    private val there = IntArray(2)
    private val slotR = RectF(); private val capR = RectF(); private val voiceR = RectF(); private val keyR = RectF()
    private val aiR = RectF()
    private var floor = 0f // the avatar's right edge and a gap: the pill's left edge is drawn no further left
    private var nameViews = emptyList<TextView>()
    private var nameRects = emptyList<RectF>()
    private val extensions = android.util.SparseIntArray(2)

    /** Extend only the white pill, leaving the name's drawing and focus bounds intact. Negative extends left. */
    fun extendName(name: View, pixels: Int) {
        if (extensions.get(name.id) == pixels) return
        extensions.put(name.id, pixels)
        if (on === name) {
            // A running glide still targets the old width. Settle on the new bounds immediately.
            if (running != null) restOn(name, lit) else relayout()
        }
    }

    private fun pillRect(name: View) = rectOf(name).apply {
        val extension = extensions.get(name.id)
        if (extension != 0) {
            if (extension < 0) left += extension else right += extension
        }
    }

    /** [v]'s bounds in this view, into [out]. */
    private fun rectOf(v: View, out: RectF = RectF()): RectF {
        getLocationInWindow(here)
        v.getLocationInWindow(there)
        val x = (there[0] - here[0]).toFloat()
        val y = (there[1] - here[1]).toFloat()
        out.set(x, y, x + v.width, y + v.height)
        return out
    }

    private fun measureTabs() {
        rectOf(slot, slotR)
        nameViews = names()
        nameRects = nameViews.map { rectOf(it) }
    }

    private fun measure() {
        measureTabs()
        ai?.let { rectOf(it, aiR) }
        keyboard?.let { rectOf(it, keyR) }
        voice?.let { rectOf(it, voiceR) }
        capsule?.let { rectOf(it, capR) }
        floor = rectOf(avatar, box).right + dp(4f)
        ((keyboard ?: voice)?.getChildAt(1) as? TextView)?.let { words.textSize = it.textSize; words.typeface = it.typeface }
    }

    private fun rectFor(v: View) = when (v) { voice -> voiceR; keyboard -> keyR; ai -> aiR; else -> rectOf(v) }

    // ---------- drawing ----------

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val round = android.graphics.Path() // the white pill's outline, for the names' black pass
    /** An icon with its own tint, set only when it changes (each pass has its own, so they don't alternate). */
    private inner class Ink(val d: Drawable) {
        constructor(res: Int) : this(context.getDrawable(res)!!.mutate())
        private var color = 0
        fun tint(c: Int) = d.also { if (c != color) { color = c; it.setTint(c) } }
    }
    private val micOn = Ink(R.drawable.ic_ai_mic); private val micUnder = Ink(R.drawable.ic_ai_mic)
    private val aiOn = ai?.let { Ink(AiLetters((context as Screen).aiFace)) }
    private val aiUnder = ai?.let { Ink(AiLetters((context as Screen).aiFace)) }
    private val keysOn = Ink(R.drawable.ic_search); private val keysUnder = Ink(R.drawable.ic_search)
    private val glyph = Ink(R.drawable.ic_search)
    private val markPx = (resources.displayMetrics.density * GLYPH_DP).toInt() // pre-sized at construction: no setBounds in onDraw
    // The Calendar and Letterboxd tab marks ([calendarMark], [letterboxdMark]), tinted and sized once; matched by TalkBack words.
    private val calWhite = Ink(R.drawable.ic_release_calendar).apply { tint(HomeStyle.WHITE); d.setBounds(0, 0, markPx, markPx) }
    private val calBlack = Ink(R.drawable.ic_release_calendar).apply { tint(HomeStyle.BLACK); d.setBounds(0, 0, markPx, markPx) }
    private val calWords = context.getString(R.string.tab_calendar)
    private val lbWhite = Ink(R.drawable.ic_letterboxd_tab).apply { tint(HomeStyle.WHITE); d.setBounds(0, 0, markPx, markPx) }
    private val lbBlack = Ink(R.drawable.ic_letterboxd_tab).apply { tint(HomeStyle.BLACK); d.setBounds(0, 0, markPx, markPx) }
    private val lbWords = context.getString(R.string.tab_letterboxd)

    override fun onDraw(canvas: Canvas) {
        if (!started) return
        recolorNames()
        // The white pill, its top and bottom drawn in while it stretches, never further left than the avatar.
        val left = maxOf(pillL, minOf(floor, pillR))
        if (pillR - left > 1f) {
            val inset = (1f - squash) * (pillB - pillT) / 2f
            box.set(left, pillT + inset, pillR, pillB - inset)
            if (pillA > 0.01f) {
                fill.color = HomeStyle.WHITE
                fill.alpha = (pillA * 255).toInt()
                canvas.drawRoundRect(box, box.height() / 2f, box.height() / 2f, fill)
                fill.alpha = 255
            }
            drawNames(canvas)
        }
        // The magnifier turns black as the white pill crosses its centre.
        if (glyphA > 0.01f) {
            val size = resources.displayMetrics.density * GLYPH_DP
            val covered = inked && slotR.centerX() in pillL..pillR
            icon(canvas, glyph.tint(if (covered) HomeStyle.BLACK else HomeStyle.WHITE), slotR.centerX(), slotR.centerY(), size, size, glyphA, glyphS)
        }
        // The black pill, popping from its centre and squashing as it moves.
        if (blackA > 0.01f) {
            val w = (blackR - blackL) * blackS
            val h = (blackB - blackT) * blackS * blackSy
            val cx = (blackL + blackR) / 2f
            val cy = (blackT + blackB) / 2f
            box.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
            fill.color = HomeStyle.BLACK
            fill.alpha = (blackA * 255).toInt()
            canvas.drawRoundRect(box, h / 2f, h / 2f, fill)
            fill.alpha = 255
        }
        // Voice and Keyboard twice: on the capsule's colour, then white again where the black pill is, so their colour
        // follows its edge as it slides.
        val base = if (inked) HomeStyle.BLACK else HomeStyle.WHITE
        items(canvas, base, micOn, keysOn)
        if (blackA > 0.01f) {
            canvas.save()
            canvas.clipRect(box)
            items(canvas, HomeStyle.WHITE, micUnder, keysUnder)
            canvas.restore()
        }
    }

    private fun items(canvas: Canvas, color: Int, mic: Ink, keys: Ink) {
        if (ai?.visibility == VISIBLE && kIconA > .01f) {
            val size = dp(14f)
            icon(canvas, (if (mic === micOn) aiOn else aiUnder)!!.tint(color), aiR.centerX(), aiR.centerY(), size, size, kIconA, kIconS)
        }
        voice?.let { item(canvas, it, voiceR, mic.tint(if (listening) HomeStyle.LIST_RED else color), color, vIconA, vIconS, vWordsA, vWordsX) }
        keyboard?.let { item(canvas, it, keyR, keys.tint(color), color, kIconA, kIconS, kWordsA, kWordsX) }
    }

    private fun item(canvas: Canvas, item: ViewGroup, r: RectF, icon: Drawable, color: Int,
                     iconA: Float, iconS: Float, wordsA: Float, wordsX: Float) {
        val image = item.getChildAt(0) as ImageView
        val label = item.getChildAt(1) as TextView
        if (iconA > 0.01f) icon(canvas, icon, r.left + image.left + image.width / 2f, r.top + image.top + image.height / 2f,
            image.width.toFloat(), image.height.toFloat(), iconA, iconS)
        if (wordsA > 0.01f && label.visibility == View.VISIBLE) { // Keyboard may be its icon alone (no room)
            words.color = color
            words.alpha = (wordsA * 255).toInt()
            val text = label.text
            canvas.drawText(text, 0, text.length, r.left + label.left + label.paddingLeft + wordsX, r.top + label.top + label.baseline, words)
        }
    }

    /** [d] at its own size, scaled about its centre by the canvas (so a popping icon isn't drawn again at every size). */
    private fun icon(canvas: Canvas, d: Drawable, cx: Float, cy: Float, w: Float, h: Float, a: Float, s: Float) {
        d.setBounds(0, 0, w.toInt(), h.toInt())
        d.alpha = (a * 255).toInt()
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(s, s)
        canvas.translate(-w / 2f, -h / 2f)
        d.draw(canvas)
        canvas.restore()
    }

    /**
     * A page's name the lit pill reaches, even in part, is drawn here instead ([drawNames]): its own words go clear (set only
     * on a change); the others are white on the page.
     */
    private fun recolorNames() {
        for (i in nameViews.indices) {
            val r = nameRects.getOrNull(i) ?: continue
            val color = if (covers(r)) Color.TRANSPARENT else HomeStyle.WHITE
            val t = nameViews[i]
            if (t.currentTextColor != color) t.setTextColor(color)
        }
    }

    private fun covers(r: RectF) = inked && pillR - pillL > 1f && pillR > r.left && pillL < r.right

    /**
     * The words go black on the white pill only while it's mostly there: as it fades for the avatar or the gear they
     * turn white half-way, so nothing is white on white or black on a clear pill.
     */
    private val inked get() = pillA > 0.5f

    /** Draw a pre-tinted, pre-sized tab mark centred at ([cx], [cy]) with no allocation, setTint or setBounds in onDraw. */
    private fun drawMark(canvas: Canvas, d: Drawable, cx: Float, cy: Float) {
        canvas.save()
        canvas.translate(cx - markPx / 2f, cy - markPx / 2f)
        d.draw(canvas)
        canvas.restore()
    }

    /**
     * The names the pill reaches, twice like Voice and Keyboard: white, then black where the white pill is ([box]), so
     * a name half under the pill reads in both colours and never vanishes white on white.
     */
    private fun drawNames(canvas: Canvas) {
        for (i in nameViews.indices) {
            val r = nameRects.getOrNull(i) ?: continue
            if (!covers(r)) continue
            val t = nameViews[i]
            val layout = t.layout ?: continue
            val paint = layout.paint
            val own = paint.color
            val isCal = t.length() == 0 && t.contentDescription?.startsWith(calWords) == true // "Calendar" or "Calendar, 3 New"
            val isLb = !isCal && t.length() == 0 && t.contentDescription?.startsWith(lbWords) == true // "Letterboxd" or "Letterboxd, 3 New"
            val whiteMark = when { isCal -> calWhite.d; isLb -> lbWhite.d; else -> null }
            val blackMark = when { isCal -> calBlack.d; isLb -> lbBlack.d; else -> null }
            canvas.save()
            if (whiteMark != null) drawMark(canvas, whiteMark, r.centerX(), r.centerY())
            else {
                canvas.translate(r.left + t.totalPaddingLeft, r.top + t.totalPaddingTop)
                paint.color = HomeStyle.WHITE
                layout.draw(canvas)
            }
            canvas.restore()
            canvas.save()
            // The pill's own rounded shape, so the black follows its caps, not their square corners.
            round.reset()
            round.addRoundRect(box, box.height() / 2f, box.height() / 2f, android.graphics.Path.Direction.CW)
            canvas.clipPath(round)
            if (blackMark != null) drawMark(canvas, blackMark, r.centerX(), r.centerY())
            else {
                canvas.translate(r.left + t.totalPaddingLeft, r.top + t.totalPaddingTop)
                paint.color = HomeStyle.BLACK
                layout.draw(canvas)
            }
            canvas.restore()
            paint.color = own
        }
    }

    // ---------- moving ----------

    private fun begin() {
        running?.cancel()
        running = null
        parts.clear()
        edgesFor = 0L
        animate = animationsOn()
        measure()
    }

    /**
     * An edge (the pill's left or right) is still moving: only then is a press "chained" (the README's held remote), not
     * while just the squash or the height settles after the edges have landed.
     */
    private val edgesMoving get() = running?.isRunning == true && SystemClock.uptimeMillis() < edgesUntil
    private var edgesUntil = 0L // uptime ms the running move's edges land
    private var edgesFor = 0L // ms into the move the edges being planned land

    private fun play() {
        edgesUntil = SystemClock.uptimeMillis() + edgesFor
        if (parts.isEmpty()) return invalidate()
        val set = AnimatorSet().apply { playTogether(parts.toList()) }
        parts.clear()
        // The bar moved meanwhile (the add-ons' page names arrived): settle on the new places once it lands.
        set.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) { if (!cancelled && running === set) { running = null; relayout() } }
        })
        running = set
        set.start()
    }

    /** ms until the running move's edges land (0: at rest, or animations off): Home opens Search only then. */
    val landsIn get() = if (running?.isRunning == true) (edgesUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L) else 0L

    /** The page is going: nothing runs on after it. */
    fun stop() { running?.cancel(); running = null; edgesUntil = 0L; fade?.cancel() }

    /** [p] from [from] to [to] after [delay] ms over [ms]; with animations off, or already there, it lands at once. */
    private fun tween(p: F, from: Float, to: Float, delay: Long, ms: Long, curve: TimeInterpolator) {
        if (!animate || from == to) return p.put(this, to)
        if (p === PILL_L || p === PILL_R) edgesFor = maxOf(edgesFor, delay + ms)
        parts += ObjectAnimator.ofFloat(this, p, from, to).apply { startDelay = delay; duration = ms; interpolator = curve }
    }

    /** [p] from where it is now. */
    private fun go(p: F, to: Float, delay: Long, ms: Long, curve: TimeInterpolator) = tween(p, p.get(this), to, delay, ms, curve)

    /** [p] to [low] and back to 1: [down] ms easing out, then [up] ms with a pop (the pill's squash). */
    private fun dip(p: F, low: Float, delay: Long, down: Long, up: Long) {
        if (!animate) return p.put(this, 1f)
        val total = (down + up).toFloat()
        val values = PropertyValuesHolder.ofKeyframe(p, Keyframe.ofFloat(0f, p.get(this)),
            Keyframe.ofFloat(down / total, low).apply { interpolator = OUT },
            Keyframe.ofFloat(1f, 1f).apply { interpolator = POP })
        parts += ObjectAnimator.ofPropertyValuesHolder(this, values).apply { startDelay = delay; duration = down + up; interpolator = LIN }
    }

    /**
     * Search opens (owner: no opening animation): called as the bar is first laid out, so its first frame already has the
     * capsule at rest, the white pill on it, the black one on [focus] (Voice), the icons and words in.
     */
    fun openAtRest(focus: View?) {
        stop()
        started = true
        lit = true
        pillA = 1f
        measure()
        pillL = capR.left; pillR = capR.right; pillT = capR.top; pillB = capR.bottom
        squash = 1f; glyphA = 0f; glyphS = 0.6f
        val item = focus ?: voice ?: keyboard // Search starts on Voice
        blackA = if (item != null) 1f else 0f
        item?.let { rectFor(it).let { r -> blackL = r.left; blackR = r.right; blackT = r.top; blackB = r.bottom } }
        blackS = 1f; blackSy = 1f
        vIconA = 1f; vIconS = 1f; vWordsA = 1f; vWordsX = 0f
        kIconA = 1f; kIconS = 1f; kWordsA = 1f; kWordsX = 0f
        mode = Mode.OPEN
        on = item
        invalidate()
    }

    /** The pill rests on [name] at once (Home's bar as it's first laid out, or back from Search). */
    fun restOn(name: View, lit: Boolean) {
        stop()
        started = true
        this.lit = lit
        fade?.cancel()
        pillA = if (lit) 1f else 0f
        measure()
        pillRect(name).let { pillL = it.left; pillR = it.right; pillT = it.top; pillB = it.bottom }
        squash = 1f; glyphA = 1f; glyphS = 1f; blackA = 0f
        vIconA = 0f; vWordsA = 0f; kIconA = 0f; kWordsA = 0f
        mode = Mode.NAME
        on = name
        invalidate()
    }

    /** Home's bar: the pill goes to [name] (the Taffy); gone while the avatar or the gear has the remote ([lit] false). */
    fun moveTo(name: View, lit: Boolean) {
        if (!started) return restOn(name, lit)
        light(lit)
        toName(name)
    }

    /**
     * Owner: no pill at all while the avatar or the gear has the remote: the white pill (Home's on the open page, Search's
     * capsule) fades out, and back in where the remote returns. Its own animator, so moves don't cut it short.
     */
    private fun light(on: Boolean) {
        if (lit == on) return
        lit = on
        fade?.cancel()
        val to = if (on) 1f else 0f
        if (!animationsOn()) { pillA = to; return invalidate() }
        fade = ObjectAnimator.ofFloat(this, PILL_A, pillA, to).apply { duration = FADE_MS; interpolator = LIN; start() }
    }
    private var fade: ObjectAnimator? = null
    private var pillA = 1f // the white pill's strength: 0 while the avatar or the gear has the remote

    val isStarted get() = started

    /** The remote moved to [v]: the pill follows it. */
    fun focusOn(v: View?) {
        if (!started) return
        when {
            v != null && (v === voice || v === keyboard || v === ai) -> { light(true); open(v) }
            v is TextView && names().any { it === v } -> { light(true); toName(v) }
            v != null && isIn(v, bar) -> { light(false); open(null) } // the avatar or the gear: no pill
            else -> { light(true); open(null) }
        }
    }

    private fun isIn(v: View, parent: View): Boolean = generateSequence(v) { it.parent as? View }.any { it === parent }

    /** The capsule, the black pill on [item] (null: none, the remote is below). */
    private fun open(item: View?) {
        if (mode == Mode.OPEN) {
            if (item === on) return invalidate()
            on = item
            begin()
            var popped = false
            var moving = false
            when {
                item == null -> go(BLACK_A, 0f, 0, 90, LIN)
                blackA < 0.05f -> {
                    rectFor(item).let { blackL = it.left; blackR = it.right; blackT = it.top; blackB = it.bottom }
                    go(BLACK_A, 1f, 0, 90, OUT)
                    tween(BLACK_S, 0.55f, 1f, 0, 200, POP)
                    popped = true
                }
                else -> { focusMove(rectFor(item)); moving = true } // from the other item, or a black pill still fading
            }
            // Whatever an interrupted move left half done comes to rest too (already there: nothing runs).
            rest(blackS = !popped, blackSy = !moving)
            return play()
        }
        // From a page's name on Search's bar: the slingshot. From a pill still gliding between names (a held Left), the
        // stretch just carries on: no 50 ms delay, both edges on the cruising curve (tab-anim README, Taffy hand-over).
        val chained = edgesMoving
        mode = Mode.OPEN
        on = item
        begin()
        if (chained) {
            go(PILL_L, capR.left, 0, cruise(capR.left - pillL, 220, 300), CHN)
            go(PILL_R, capR.right, 0, cruise(capR.right - pillR, 220, 300), CHN)
        } else {
            go(PILL_L, capR.left, 0, 300, O4)
            go(PILL_R, capR.right, 50, 250, FOS)
        }
        go(PILL_T, capR.top, 0, 250, FOS)
        go(PILL_B, capR.bottom, 0, 250, FOS)
        dip(SQUASH, 0.92f, 0, 120, 240)
        go(GLYPH_A, 0f, 90, 110, LIN)
        go(GLYPH_S, 0.6f, 90, 110, OUT)
        if (item != null) {
            val r = rectFor(item)
            blackT = r.top; blackB = r.bottom
            // A circle at the item's outer end (Voice's right, next to the names the pill came from), growing over it.
            if (blackA < 0.05f) {
                if (r.centerX() > capR.centerX()) { blackR = r.right; blackL = r.right - r.height() }
                else { blackL = r.left; blackR = r.left + r.height() }
            }
            go(BLACK_L, r.left, 150, 240, O2)
            go(BLACK_R, r.right, 150, 240, O2)
            tween(BLACK_A, blackA, 1f, 150, 1, LIN)
            tween(BLACK_S, if (blackA < 0.05f) 0.55f else blackS, 1f, 150, 200, POP)
        } else go(BLACK_A, 0f, 0, 80, LIN)
        go(BLACK_SY, 1f, 0, 120, OUT)
        popIn(V_ICON_A, V_ICON_S, V_WORDS_A, V_WORDS_X, shift(voiceR), 200, 230)
        popIn(K_ICON_A, K_ICON_S, K_WORDS_A, K_WORDS_X, shift(keyR), 230, 260)
        play()
    }

    /** Words slide in from their own side: the left item's from the left (5 dp), the right one's from the right (7 dp). */
    private fun shift(r: RectF) = if (r.centerX() < capR.centerX()) -dp(5f) else dp(7f)

    /**
     * The open capsule's rest, from wherever an interrupted move left things (each float already there costs nothing);
     * [blackS] and [blackSy] unless this move animates them itself.
     */
    private fun rest(blackS: Boolean, blackSy: Boolean) {
        go(PILL_L, capR.left, 0, 200, FOS)
        go(PILL_R, capR.right, 0, 200, FOS)
        go(PILL_T, capR.top, 0, 200, FOS)
        go(PILL_B, capR.bottom, 0, 200, FOS)
        go(SQUASH, 1f, 0, 200, FOS)
        go(GLYPH_A, 0f, 0, 110, LIN)
        go(GLYPH_S, 0.6f, 0, 110, OUT)
        if (blackS) go(BLACK_S, 1f, 0, 200, POP)
        if (blackSy) go(BLACK_SY, 1f, 0, 120, OUT)
        popIn(V_ICON_A, V_ICON_S, V_WORDS_A, V_WORDS_X, shift(voiceR), 0, 30)
        popIn(K_ICON_A, K_ICON_S, K_WORDS_A, K_WORDS_X, shift(keyR), 30, 60)
    }

    /** An item's icon pops in, its words slide in a beat later from [shift] px. */
    private fun popIn(iconA: F, iconS: F, wordsA: F, wordsX: F, shift: Float, iconAt: Long, wordsAt: Long) {
        val hidden = iconA.get(this) < 0.05f
        go(iconA, 1f, iconAt, 90, OUT)
        tween(iconS, if (hidden) 0.5f else iconS.get(this), 1f, iconAt, 160, POP)
        go(wordsA, 1f, wordsAt, 100, OUT)
        tween(wordsX, if (wordsA.get(this) < 0.05f) shift else wordsX.get(this), 0f, wordsAt, 140, OUT)
    }

    /** Voice ↔ Keyboard: the black pill's leading edge first, the trailing one 30 ms behind, a small squash. */
    private fun focusMove(to: RectF) {
        val right = to.centerX() > (blackL + blackR) / 2f
        blackT = to.top; blackB = to.bottom
        go(if (right) BLACK_R else BLACK_L, if (right) to.right else to.left, 0, 150, O1)
        go(if (right) BLACK_L else BLACK_R, if (right) to.left else to.right, 30, 150, FOS)
        go(BLACK_A, 1f, 0, 60, OUT)
        dip(BLACK_SY, 0.94f, 0, 70, 120)
    }

    /** Onto a page's name: from the capsule the mirrored slingshot (right edge first); between names the Taffy. */
    private fun toName(name: View) {
        if (mode == Mode.NAME && on === name) return invalidate()
        val chained = edgesMoving // a press while an edge is still moving (a held remote)
        begin()
        val t = pillRect(name)
        if (mode == Mode.OPEN) {
            go(PILL_R, t.right, 0, 240, O4)
            go(PILL_L, t.left, 40, 220, FOS)
            go(GLYPH_A, 1f, 110, 60, LIN)
            go(GLYPH_S, 1f, 110, 200, POP)
            go(SQUASH, 1f, 0, 200, FOS)
        } else {
            taffy(t, chained)
            go(GLYPH_A, 1f, 0, 60, LIN)
            go(GLYPH_S, 1f, 0, 200, POP)
        }
        // Everything else to a name's rest: the capsule's content and the black pill gone.
        go(PILL_T, t.top, 0, 220, FOS)
        go(PILL_B, t.bottom, 0, 220, FOS)
        go(V_ICON_A, 0f, 0, 70, LIN); go(V_WORDS_A, 0f, 0, 70, LIN)
        go(K_ICON_A, 0f, 0, 70, LIN); go(K_WORDS_A, 0f, 0, 70, LIN)
        go(BLACK_A, 0f, 0, 80, LIN)
        mode = Mode.NAME
        on = name
        play()
    }

    /**
     * The Taffy (tab-anim-20261124/README.md, variant 1): the leading edge leaps to the next name, the trailing one sets
     * off 25 ms later and catches up, the pill thinning a little as it stretches. A jump of n names takes 30 ms more per
     * extra name with a smaller overshoot; landing on the last name has none. A press while it's still moving carries on
     * at its speed (the chn curve, no delay, duration by the distance left), so a held remote pours one streak across.
     */
    private fun taffy(t: RectF, chained: Boolean) {
        val right = t.centerX() > (pillL + pillR) / 2f
        val lead = if (right) PILL_R else PILL_L
        val trail = if (right) PILL_L else PILL_R
        val leadTo = if (right) t.right else t.left
        val trailTo = if (right) t.left else t.right
        if (chained) {
            go(lead, leadTo, 0, cruise(leadTo - lead.get(this), 110, 230), CHN)
            go(trail, trailTo, 0, cruise(trailTo - trail.get(this), 110, 250), CHN)
            go(SQUASH, 1f, 0, 140, POP)
            return
        }
        val from = (pillL + pillR) / 2f
        val names = 1 + nameRects.count { r -> val m = r.centerX(); m > minOf(from, t.centerX()) + 1f && m < maxOf(from, t.centerX()) - 1f }
        val leadMs = 170L + 30L * (names - 1)
        val last = right && nameRects.all { it.right <= t.right + 1f }
        go(lead, leadTo, 0, leadMs, if (last) SNAP else if (names > 1) O1 else O2)
        go(trail, trailTo, 25, leadMs - 10, FOS)
        dip(SQUASH, if (names > 1) 0.93f else 0.95f, 0, 70, 140)
    }

    /** A chained move's duration: the distance left at the held-remote speed (1.3 px/ms on a 1920 px wide screen). */
    private fun cruise(distance: Float, min: Long, max: Long) =
        (Math.abs(distance) / (1.3f * resources.displayMetrics.widthPixels / 1920f)).toLong().coerceIn(min, max)

    /** The places moved (the capsule widened for "Listening…", the names changed): at rest, the pill follows at once. */
    fun relayout() {
        if (!started) return
        if (running?.isRunning == true) { // Add-ons can change the names and icons mid-move.
            measureTabs()
            return invalidate()
        }
        measure()
        val target = on
        if (mode == Mode.OPEN) {
            pillL = capR.left; pillR = capR.right; pillT = capR.top; pillB = capR.bottom
            if (target != null) rectFor(target).let { blackL = it.left; blackR = it.right; blackT = it.top; blackB = it.bottom }
        } else if (target != null && target.isAttachedToWindow) pillRect(target).let { pillL = it.left; pillR = it.right; pillT = it.top; pillB = it.bottom }
        invalidate()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private companion object {
        const val FADE_MS = 120L // the white pill going and coming back for the avatar and the gear
        // The README's curves: Android's material curves as PathInterpolators, and the overshoots built into the curve.
        val LIN = LinearInterpolator()
        val FOS = PathInterpolator(0.4f, 0f, 0.2f, 1f)
        val OUT = PathInterpolator(0f, 0f, 0.2f, 1f)
        val O4 = PathInterpolator(0.22f, 0.9f, 0.3f, 1.16f)
        val O2 = PathInterpolator(0.2f, 0.9f, 0.3f, 1.1f)
        val O1 = PathInterpolator(0.2f, 0.9f, 0.3f, 1.05f)
        val POP = PathInterpolator(0.3f, 1f, 0.3f, 1.35f)
        val SNAP = PathInterpolator(0.2f, 0.9f, 0.3f, 1f) // no overshoot: the last name, nothing past the bar's end
        val CHN = PathInterpolator(0.25f, 0.25f, 0.2f, 1f) // starts at cruising speed: a press arriving mid-move
        val PILL_L = F("pillL", { it.pillL }, { o, v -> o.pillL = v })
        val PILL_R = F("pillR", { it.pillR }, { o, v -> o.pillR = v })
        val PILL_T = F("pillT", { it.pillT }, { o, v -> o.pillT = v })
        val PILL_B = F("pillB", { it.pillB }, { o, v -> o.pillB = v })
        val PILL_A = F("pillA", { it.pillA }, { o, v -> o.pillA = v })
        val SQUASH = F("squash", { it.squash }, { o, v -> o.squash = v })
        val BLACK_L = F("blackL", { it.blackL }, { o, v -> o.blackL = v })
        val BLACK_R = F("blackR", { it.blackR }, { o, v -> o.blackR = v })
        val BLACK_A = F("blackA", { it.blackA }, { o, v -> o.blackA = v })
        val BLACK_S = F("blackS", { it.blackS }, { o, v -> o.blackS = v })
        val BLACK_SY = F("blackSy", { it.blackSy }, { o, v -> o.blackSy = v })
        val GLYPH_A = F("glyphA", { it.glyphA }, { o, v -> o.glyphA = v })
        val GLYPH_S = F("glyphS", { it.glyphS }, { o, v -> o.glyphS = v })
        val V_ICON_A = F("vIconA", { it.vIconA }, { o, v -> o.vIconA = v })
        val V_ICON_S = F("vIconS", { it.vIconS }, { o, v -> o.vIconS = v })
        val V_WORDS_A = F("vWordsA", { it.vWordsA }, { o, v -> o.vWordsA = v })
        val V_WORDS_X = F("vWordsX", { it.vWordsX }, { o, v -> o.vWordsX = v })
        val K_ICON_A = F("kIconA", { it.kIconA }, { o, v -> o.kIconA = v })
        val K_ICON_S = F("kIconS", { it.kIconS }, { o, v -> o.kIconS = v })
        val K_WORDS_A = F("kWordsA", { it.kWordsA }, { o, v -> o.kWordsA = v })
        val K_WORDS_X = F("kWordsX", { it.kWordsX }, { o, v -> o.kWordsX = v })
    }
}

/** Ask AI's mark (owner 2026-12-14): the letters "AI" in Inter Bold, filling the glyph's height and tinted like an icon. */
internal class AiLetters(face: android.graphics.Typeface) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; textAlign = Paint.Align.CENTER; color = HomeStyle.WHITE }
    private val ink = android.graphics.Rect()
    override fun draw(canvas: Canvas) {
        val b = bounds
        paint.textSize = b.height() * 0.95f
        paint.getTextBounds("AI", 0, 2, ink)
        canvas.drawText("AI", b.exactCenterX(), b.exactCenterY() - ink.exactCenterY(), paint)
    }
    override fun setTintList(tint: android.content.res.ColorStateList?) { paint.color = tint?.defaultColor ?: HomeStyle.WHITE; invalidateSelf() }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(filter: android.graphics.ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
