package dev.alder

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** A ScrollView that never scrolls by itself: the remote moves focus, and [scrollTo] moves the page, once per press. */
internal class StillScroll(c: android.content.Context) : ScrollView(c) {
    init { isVerticalScrollBarEnabled = false; isFocusable = false; clipChildren = false; overScrollMode = View.OVER_SCROLL_NEVER }
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect) = 0
    override fun requestChildRectangleOnScreen(child: View, rectangle: android.graphics.Rect, immediate: Boolean) = false
    override fun executeKeyEvent(event: KeyEvent) = false
}

/**
 * The collapsing side Index (My Lists owner notes 9 and 11; rail-pages for Movies and Shows): while the remote is not in it,
 * a rail of group icons; Left opens it, over the page's left part, into the Index of the page's groups ([G]) and their
 * rows ([E]). One component for every page that has one.
 *
 * Cost: built once per page (and again only when its groups change). A row restyles only when
 * its look changes, the rail lights another icon only when the group changes, and the closed browse rail follows the visible posters.
 * The strip scrolls only to reveal the lit icon. Opening and closing are fades and a 24 px slide of the names: no layout.
 */
internal class SideIndex<G : Any, E : Any>(private val s: Screen, private val top0: Int, height: Int, private val browse: Boolean = false) {
    class Row<G, E>(val view: LinearLayout, val icon: ImageView?, val name: TextView, val count: TextView, val dot: View?,
                    val group: G, val entry: E?, val restPill: Drawable, val litPill: Drawable, val softPill: Drawable, val dotLit: Drawable?, val dotRest: Drawable?) {
        var soft = false
        var styled = -1 // what [style] last drew: 0 rest, 1 soft, 2 lit
    }

    class Icon<G>(val group: G, val glyph: Int, val news: Boolean)

    private class RailIcon<G>(val group: G, val circle: FrameLayout, val glyph: ImageView, val soft: Drawable, val rest: Drawable, val top: Int)

    // ---------- sizes (the mock's px at 1920 wide) ----------
    val large = s.largeText
    private val k = if (large) 1.3f else 1f
    private val screenW = s.resources.displayMetrics.widthPixels
    fun u(v: Number) = (v.toFloat() * screenW / 1920f).roundToInt()
    val idxX = u(66)
    val idxW = u(if (large) 500 else 400) // 500: "Continue Watching" and its dot fit at Large Text (rail-pages), on every page
    val railD = u(if (large) 83 else 64)
    val railGlyph = u(if (large) 47 else 36)
    val railPitch = u(if (large) 99 else 80)
    /** Where a page's content starts beside the rail: the rail's right edge + 48 (R4). */
    val contentX = u(if (large) 198 else 178)

    // ---------- views ----------
    val col = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    val scroll = StillScroll(s).apply { addView(col); visibility = View.INVISIBLE; alpha = 0f }
    private val windowH = (height - top0 - u(24)).coerceAtLeast(railD)
    private val strip = FrameLayout(s).apply { clipChildren = false }
    private val clip = android.graphics.Rect(0, 0, contentX, windowH)
    private val viewport = FrameLayout(s).apply {
        clipBounds = clip
        addView(strip, FrameLayout.LayoutParams(-1, -1))
    }
    private var visibleH = windowH
    // Screen.videoGlass recipe. Only the browse pages use the inset housing.
    private val housing = if (browse) android.graphics.drawable.LayerDrawable(arrayOf(
        GradientDrawable().apply { setColor(Screen.VIDEO_GLASS_BASE); cornerRadius = s.dp(16).toFloat() },
        s.glass(16)
    )) else null
    private var housingTop = 0
    val rail: FrameLayout = object : FrameLayout(s) {
        override fun onDraw(canvas: android.graphics.Canvas) {
            val glass = housing ?: return
            val save = canvas.save()
            canvas.translate(0f, housingTop.toFloat())
            glass.draw(canvas)
            canvas.restoreToCount(save)
        }
    }.apply {
        if (browse) setWillNotDraw(false) else {
            val base = Screen.BASE and 0xFFFFFF
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(base or (Screen.TEXT_3 and 0xFF000000.toInt()), base))
        }
        addView(viewport, FrameLayout.LayoutParams(contentX, windowH).apply { topMargin = top0 })
    }
    private val scrim = LinearLayout(s).apply {
        alpha = 0f
        visibility = View.INVISIBLE
        if (browse) {
            setBackgroundColor(0xF20E0C0A.toInt()) // 95%: the page's headings don't read through the Index
            val edge = s.dp(1)
            addView(View(s).apply { setBackgroundColor(Screen.GLASS) }, LinearLayout.LayoutParams(idxX + idxW + u(24) - edge, -1))
            addView(View(s).apply { setBackgroundColor(Screen.GLASS_EDGE) }, LinearLayout.LayoutParams(edge, -1))
        } else {
            addView(View(s).apply { setBackgroundColor(Screen.BASE) }, LinearLayout.LayoutParams(idxX + idxW + u(48), -1))
            addView(View(s).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Screen.BASE, Screen.BASE and 0xFFFFFF)) },
                LinearLayout.LayoutParams(u(350), -1))
        }
    }
    val rows = mutableListOf<Row<G, E>>()
    private val icons = mutableListOf<RailIcon<G>>()
    private var railH = 0 // the strip's whole height (every icon)
    private var open = false
    private var openAnim: ValueAnimator? = null
    private val tintText = ColorStateList.valueOf(Screen.TEXT)
    private val tintQuiet = ColorStateList.valueOf(Screen.TEXT_2)
    private val tintBlack = ColorStateList.valueOf(HomeStyle.BLACK)
    private var litGroup: G? = null
    private var litShown = false
    /** A row of the Index took or lost the remote. */
    var onRowFocus: (Row<G, E>, Boolean) -> Unit = { _, _ -> }

    val isOpen get() = open

    /** The rail, the scrim and the Index, over [parent]'s left part (after its content). */
    fun addTo(parent: FrameLayout) {
        parent.addView(rail, FrameLayout.LayoutParams(contentX, -1))
        parent.addView(scrim, FrameLayout.LayoutParams(-2, -1))
        // Clip outside the scrolling view so the viewport stays fixed as its content moves.
        val window = object : FrameLayout(s) {
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                val save = canvas.save()
                canvas.clipRect(0, 0, width, height)
                super.dispatchDraw(canvas)
                canvas.restoreToCount(save)
            }
        }
        window.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        parent.addView(window, FrameLayout.LayoutParams(idxX + idxW + u(8), windowH).apply { topMargin = top0 })
        col.setPadding(idxX, 0, 0, u(48))
        showOpen(0f)
    }

    fun keepVisible(v: View) {
        val pad = u(16)
        if (v.top - pad < scroll.scrollY) scroll.scrollTo(0, (v.top - pad).coerceAtLeast(0))
        else if (v.bottom + pad > scroll.scrollY + scroll.height) scroll.scrollTo(0, v.bottom + pad - scroll.height)
    }

    fun inside(v: View, parent: View = col): Boolean {
        var at: View? = v
        while (at != null) { if (at === parent) return true; at = at.parent as? View }
        return false
    }

    // ---------- the rail ----------

    /** One icon per group where its Index row would be, [Icon.news] with the red dot. */
    fun buildRail(groups: List<Icon<G>>) {
        strip.removeAllViews()
        icons.clear()
        litShown = false
        groups.forEachIndexed { i, g ->
            val glyph = ImageView(s).apply { setImageResource(g.glyph); imageTintList = tintQuiet }
            val circle = FrameLayout(s).apply {
                clipChildren = false
                addView(glyph, FrameLayout.LayoutParams(railGlyph, railGlyph, Gravity.CENTER))
                if (g.news) addView(View(s).apply { background = pill(HomeStyle.LIST_RED) },
                    FrameLayout.LayoutParams(u(12), u(12), Gravity.TOP or Gravity.END).apply { topMargin = u(6); marginEnd = u(6) })
            }
            strip.addView(circle, FrameLayout.LayoutParams(railD, railD).apply { leftMargin = idxX; topMargin = i * railPitch })
            icons += RailIcon(g.group, circle, glyph, pill(Screen.ROW_FOCUSED), pill(0), i * railPitch)
        }
        railH = if (groups.isEmpty()) 0 else (groups.size - 1) * railPitch + railD
        strip.layoutParams = FrameLayout.LayoutParams(-1, railH.coerceAtLeast(1)) // every icon inside it, not cut at the window
        strip.translationY = 0f
    }

    /** The rail lights [group]'s icon (nothing from the top bar). Nothing per press unless the lit group changes. */
    fun light(group: G?) {
        if (litShown && group == litGroup) return
        litGroup = group
        litShown = true
        var lit: RailIcon<G>? = null
        for (i in 0 until icons.size) {
            val r = icons[i]
            val on = r.group == group
            if (on) lit = r
            r.circle.background = if (on) r.soft else r.rest
            r.glyph.imageTintList = if (on) tintText else tintQuiet
        }
        lit?.let { reveal(it) }
    }

    /** Move only the closed window. The open Index keeps its original origin and height. */
    fun center(first: Int, last: Int, pageTop: Int, pageBottom: Int) {
        val glass = housing ?: return
        val h = minOf(railH, windowH, u(900)).coerceAtMost((last - first - u(48)).coerceAtLeast(railD))
        val pad = u(16)
        val top = ((first + last - h) / 2).coerceAtLeast(pageTop + u(24)).coerceAtMost(pageBottom - h - u(24))
        if (visibleH == h && housingTop == top - pad && !glass.bounds.isEmpty) return
        if (visibleH != h || glass.bounds.isEmpty) {
            visibleH = h
            clip.bottom = h
            viewport.clipBounds = clip
            // Keep the highlight path local so moving the window doesn't rebuild it.
            glass.setBounds(idxX - pad, 0, idxX + railD + pad, h + 2 * pad)
            strip.translationY = strip.translationY.coerceAtLeast((h - railH).toFloat())
            icons.firstOrNull { it.group == litGroup }?.let { reveal(it) }
        }
        viewport.translationY = (top - top0).toFloat()
        housingTop = top - pad
        rail.invalidate()
    }

    private fun reveal(r: RailIcon<G>) {
        val y = r.top + strip.translationY
        if (y < 0 || y + railD > visibleH) {
            strip.translationY = (visibleH / 2f - r.top - railD / 2f).coerceIn(-(railH - visibleH).coerceAtLeast(0).toFloat(), 0f)
        }
    }

    // ---------- the Index ----------

    fun clear() {
        col.removeAllViews()
        rows.clear()
    }

    /**
     * A group's row (its rail glyph, then its name 16 px on, owner note 11), or one of its rows ([sub], no icon, its name
     * under the group's). [tag] finds it again after a rebuild.
     */
    fun addRow(group: G, entry: E?, glyph: Int, label: String, count: String, news: Boolean, sub: Boolean, tag: String): Row<G, E> {
        val h = if (sub) (u(48) * k).roundToInt() else railD // a group row is the rail's circle, grown into a pill
        val inset = (railD - railGlyph) / 2
        val nameX = idxX + inset + railGlyph + u(16)
        val icon = if (sub) null else ImageView(s).apply { setImageResource(glyph) }
        val name = text(label, if (sub) 27 else 30, if (sub) 500 else 600, if (sub) Screen.TEXT_2 else Screen.TEXT).apply {
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        val countView = text(count, if (sub) 25 else 26, if (sub) 500 else 600, if (sub) Screen.TEXT_3 else Screen.TEXT_2).apply { setSingleLine() }
        val dotRest = if (news) pill(HomeStyle.LIST_RED) else null
        val dot = if (news) View(s).apply { background = dotRest } else null
        val row = LinearLayout(s).apply {
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            this.tag = tag
            if (sub) setPadding(nameX - idxX - u(24), 0, u(16), 0) else setPadding(inset, 0, u(if (count.isEmpty()) 12 else 32), 0)
            icon?.let { addView(it, LinearLayout.LayoutParams(railGlyph, railGlyph).apply { marginEnd = u(16) }) }
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            dot?.let { addView(it, LinearLayout.LayoutParams(u(12), u(12)).apply { marginStart = u(if (sub) 10 else 12); marginEnd = if (count.isEmpty()) 0 else u(14) }) }
            if (count.isNotEmpty()) addView(countView, LinearLayout.LayoutParams(-2, -2).apply { if (dot == null) marginStart = u(12) })
        }
        val r = Row(row, icon, name, countView, dot, group, entry, pill(0), pill(HomeStyle.WHITE), pill(Screen.ROW_FOCUSED),
            if (news) pill(0xB3000000.toInt()) else null, dotRest)
        row.setOnFocusChangeListener { _, has -> style(r); onRowFocus(r, has) }
        rows += r
        col.addView(row, LinearLayout.LayoutParams(idxW - if (sub) u(24) else 0, h).apply {
            if (sub) marginStart = u(24)
            topMargin = if (col.childCount == 0) 0 else u(16)
        })
        style(r)
        return r
    }

    /** New rows start where the open or closed Index has its names. */
    fun built() = showOpen(scroll.alpha)

    /** A row's look: lit (the remote is on it), soft (where you are) or at rest. Drawables made once per row; nothing if unchanged. */
    fun style(r: Row<G, E>) {
        val lit = r.view.isFocused
        val state = if (lit) 2 else if (r.soft) 1 else 0
        if (state == r.styled) return
        r.styled = state
        r.view.background = when (state) { 2 -> r.litPill; 1 -> r.softPill; else -> r.restPill }
        val sub = r.entry != null
        r.name.setTextColor(if (lit) HomeStyle.BLACK else if (sub && !r.soft) Screen.TEXT_2 else Screen.TEXT)
        r.icon?.imageTintList = if (lit) tintBlack else tintText // as the name
        r.count.setTextColor(if (lit) HomeStyle.BLACK else if (sub) Screen.TEXT_3 else Screen.TEXT_2)
        r.dot?.background = if (lit) r.dotLit else r.dotRest
    }

    /** Focusable before it fades in; the Index starts at the rail's own scroll, before keeping the target visible. */
    fun prepareOpen() {
        if (!open) scroll.scrollTo(0, (-strip.translationY).roundToInt())
        scroll.visibility = View.VISIBLE
    }

    /** Opens (the remote came into the Index) or closes it: about 200 ms of fades and a 24 px slide; instant without animations. */
    fun setOpen(on: Boolean) {
        if (on == open) return
        open = on
        openAnim?.cancel()
        if (on) { scroll.visibility = View.VISIBLE; scrim.visibility = View.VISIBLE }
        val from = scroll.alpha
        val to = if (on) 1f else 0f
        if (!animationsOn()) { showOpen(to); if (!on) hide(); return }
        openAnim = ValueAnimator.ofFloat(from, to).setDuration(200).apply {
            interpolator = Screen.EASE_OUT
            addUpdateListener { showOpen(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) {
                    if (openAnim === a) openAnim = null
                    if (!open && scroll.alpha == 0f) hide()
                }
            })
            start()
        }
    }

    /** Closed: the Index and the scrim draw nothing. */
    private fun hide() { scroll.visibility = View.INVISIBLE; scrim.visibility = View.INVISIBLE }

    fun cancel() { openAnim?.cancel(); openAnim = null }

    /** The Index fades in place over the rail, and only the names, dots and counts slide 24 px. */
    fun showOpen(f: Float) {
        scroll.alpha = f
        scrim.alpha = f
        rail.alpha = 1f - f
        val d = -u(24) * (1f - f)
        for (i in 0 until rows.size) { // no iterator per frame
            val r = rows[i]
            r.name.translationX = d
            r.count.translationX = d
            r.dot?.translationX = d
        }
    }

    // ---------- helpers ----------

    private fun pill(color: Int) = HomeStyle.pill(color)

    private fun t(v: Number) = v.toFloat() * screenW / 1920f * k

    /** Inter at the mock's [size] (px at 1920), ×1.3 at Large Text: as My Lists' own words. */
    private fun text(value: CharSequence, size: Number, weight: Int, color: Int) = s.text("", 14f, bold = weight >= 600, color = color).apply {
        val px = t(size)
        text = value
        includeFontPadding = false
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
        setLineSpacing(px * 0.25f, 1f)
        if (weight >= 700) typeface = s.heavyFace
    }
}
