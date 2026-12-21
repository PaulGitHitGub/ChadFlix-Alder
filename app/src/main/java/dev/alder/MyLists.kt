package dev.alder

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * My Lists (redesign, mylists-20261219 merge): the Index docked left, and to its right either the catalogue of list cards
 * grouped by source or one opened list. Left goes to the Index, Right into the content, OK opens, Back goes one step out.
 * Sizes are the mock's 1920 px ones ([u]); the screen gives the data ([update]) and does the actions ([Host]).
 */
internal fun glyphFor(source: ListSource) = when (source) {
        ListSource.PINNED -> R.drawable.ic_pin
        ListSource.NOTIFY -> R.drawable.ic_bell
        ListSource.CALENDAR -> R.drawable.ic_release_calendar
        ListSource.WATCHLISTS -> R.drawable.ic_save
        ListSource.LIKED -> R.drawable.ic_heart_line
        ListSource.LETTERBOXD -> R.drawable.ic_letterboxd_tab
    }

internal enum class ListSource { PINNED, NOTIFY, CALENDAR, WATCHLISTS, LIKED, LETTERBOXD }

/** Settings' extra to open on a Customize Home pill ("mylists", "letterboxd"). */
internal const val CUSTOMIZE_EXTRA = "customize"
/** Customize Home's row state for lists on My Lists (rows are list ids); Home, Movies and Shows have their own. */
internal const val LISTS_ON_MY_LISTS = "Lists:My Lists"
const val LISTS_ON_MOVIES = "Lists:Movies" // Show on a Page: the lists on Movies and Shows, kept as Customize Home keeps rows
const val LISTS_ON_SHOWS = "Lists:Shows"

/** "Updated Today", "Updated 2 Hours Ago", "Updated Last Week": one word, "Updated", for every source (owner note 8). */
internal fun android.content.Context.updatedLine(at: Long, now: Long = System.currentTimeMillis()): String {
    val zone = java.time.ZoneId.systemDefault()
    val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(at).atZone(zone).toLocalDate(),
        java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
    val hours = ((now - at) / 3_600_000L).toInt()
    fun q(id: Int, n: Int) = resources.getQuantityString(id, n, n)
    return when {
        now - at < 3_600_000L -> getString(R.string.mylists_updated_just_now)
        days == 0L && hours < 6 -> q(R.plurals.mylists_updated_hours, hours)
        days == 0L -> getString(R.string.mylists_updated_today)
        days == 1L -> getString(R.string.mylists_updated_yesterday)
        days < 7 -> q(R.plurals.mylists_updated_days, days.toInt())
        days < 14 -> getString(R.string.mylists_updated_last_week)
        else -> q(R.plurals.mylists_updated_weeks, (days / 7).toInt())
    }
}
/** Every list's name and source by id, for Settings › Customize Home › My Lists (written by My Lists). */
internal const val MY_LISTS_NAMES = "myListsNames"

/** A title in a list; [payload] is the screen's own card item, handed back on OK and hold OK. */
internal class ListTitle(
    val key: String, val type: String, val name: String, poster: String?, val year: String?,
    val tag: String? = null, val tagStart: Boolean = false, val line2: CharSequence? = null, val payload: Any? = null,
    val ready: Boolean = false, val waiting: Boolean = false, val added: Long = 0,
    val partial: Boolean = false, // Liked Seasons: only some of the season's episodes are liked
) {
    // Keep the original in the payload for saves and as a fallback if MetaHub has no picture.
    val poster = plainPoster(key, poster)
    val posterFallback = poster.takeIf { it != this.poster }
}

/** One list (or one of Notify Me's views, [view] 1 Ready Now and 2 Waiting): what its card, Index row and header say. */
internal class ListEntry(
    val id: String, val source: ListSource, val name: String, val short: String, val titles: List<ListTitle>,
    val line1: CharSequence, val line2: CharSequence, val meta: CharSequence,
    val news: Int = 0, val view: Int = 0, val updatedAt: Long = 0,
    val editable: Boolean = false, val syncs: Boolean = false,
    /** Liked Seasons: every poster's caption always on, and Filter is All, Whole Seasons, Some Episodes. */
    val seasons: Boolean = false,
    /** A dashed card with only an icon: a New Watchlist card or an empty state ([inert]: OK only says so). */
    val dashed: Int = 0, val inert: Boolean = false, val action: (() -> Unit)? = null,
    /** What an empty opened list says, and with which icon. */
    val emptyLine: String = "", val emptyIcon: Int = R.drawable.ic_add,
) {
    val coverTitles = if (source == ListSource.NOTIFY) titles.asSequence().filter { it.poster != null }.take(3).toList() else titles
    val isList get() = view == 0 && dashed == 0
}

/** A source's group: its heading ("Watchlists · 2 Lists") and what the Index shows for it. */
internal class ListGroup(val source: ListSource, val name: String, val counted: String, val entries: List<ListEntry>,
                         val indexCount: String, val news: Boolean, val single: Boolean = false)

internal class MyListsView(private val s: Screen, private val host: Host, topPx: Int, height: Int) : FrameLayout(s) {
    interface Host {
        fun openTitle(t: ListTitle)
        fun titleMenu(t: ListTitle, list: ListEntry?) // [list]: the opened list the poster is in (its Remove comes first)
        fun listMenu(e: ListEntry, open: Boolean)
        fun showOnPage(e: ListEntry)
        fun pagesChip(e: ListEntry): String? // "On Home", "On 2 Pages"
        fun toNav()
        fun opened(e: ListEntry): ListEntry? // its news seen: the entry without them (null: nothing changed)
        fun say(words: String) // a toast
        fun dress(card: MediaCardView, t: ListTitle, again: Boolean) // a saved episode's chip, progress and spoiler blur
        fun blurs(t: ListTitle): Boolean // a cover slice that would spoil (Settings › Blur Thumbnails)
    }

    // ---------- sizes (the mock's px at 1920 wide) ----------
    private val large = s.largeText
    private val k = if (large) 1.3f else 1f
    private val screenW = resources.displayMetrics.widthPixels
    private fun u(v: Number) = (v.toFloat() * screenW / 1920f).roundToInt()
    private fun t(v: Number) = v.toFloat() * screenW / 1920f * k // type, px
    private val cr = u(1854)
    // 142 under the screen's top, or more: at Large Text the app's top bar (and [topPx], under it) is taller.
    private val top0 = maxOf(u(142) - topPx, u(6))
    private val viewH = height
    // Owner note 9: while the remote is not in it, the Index is a rail of source icons, and Left opens it over the content.
    private val side = SideIndex<ListSource, ListEntry>(s, top0, height)
    private val cx = side.contentX
    private val cw = cr - cx
    private val cardCols = if (large) 4 else 5
    private val cardGap = u(24)
    private val cardW = (cw - cardGap * (cardCols - 1)) / cardCols // 316 (Large 396): the rows end on the right inset
    private val cardH = cardW * 190 / 316
    private val posterCols = if (large) 6 else 7
    private val posterGap = u(16)
    private val posterW = u(if (large) 262 else 224)
    private val posterH = posterW * 3 / 2
    // Owner note 10: the focused poster's caption (name and year, then its second line) sits 28 under the poster, 13.6 clear
    // of its grown, ringed edge (R3), in a 93 px band every row keeps; rows are 144 apart, 32 clear of the next row's ring.
    // Captions keep their size at Large Text, so the band does too.
    private val captionTop = u(28)
    private val rowGap = u(144)
    private val pinnedBottom = u(128) // a pinned row's band, then 35 clear before the next heading

    // ---------- state ----------
    private var groups = emptyList<ListGroup>()
    private val byId = mutableMapOf<String, ListEntry>()
    private var openId: String? = null // the opened list (level 2), else the catalogue
    private var notifyView = 0 // Notify Me's Showing tile: All, Ready Now, Waiting
    private var listSort = 0
    private var listFilter = 0 // All, Movies, Shows
    private var catFilter = 0 // All Lists, With Updates
    private var catSort = 0 // Default, Recently Updated, Name, Most Titles
    private var expanded: ListSource? = null // the source the viewer opened in the Index with OK
    private var lastContent: String? = null // the card or poster the remote last rested on (Down from the bar returns there)
    private var lastPill = 0
    private var okDown = false
    private var backDown = false

    // ---------- views ----------
    private var leftFrom: Any? = null // the card or pill Left opened the Index from; Back goes back there
    private val focusWatch = android.view.ViewTreeObserver.OnGlobalFocusChangeListener { _, now ->
        side.setOpen(now != null && side.inside(now))
    }
    private val column = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
    private val scroll = StillScroll(s).apply { addView(column) }
    private val indexRows get() = side.rows
    private val pills = mutableListOf<TextView>()
    private val navRows = mutableListOf<NavRow>() // the content's focusable rows, top to bottom
    private var grid: Grid? = null // the opened list's posters, built a row at a time
    private var countView: TextView? = null // "1 of 87"
    private var scrollAnim: ValueAnimator? = null
    private val flip = Runnable { flipTo(pendingFlip) }
    private var pendingFlip: String? = null
    private var loadedAtY = Int.MIN_VALUE // where [loadNear] last looked: it looks again every 100 px of scrolling

    /** A focusable row of the content; [loaded]: its pictures are in ([loadNear]). */
    private class NavRow(val views: List<View>, val top: () -> Int, val source: ListSource?) { var loaded = false }

    init {
        clipChildren = false
        // The content spans the page; the rail, the scrim and the Index are layers over its left part, so the Index opens
        // over the content (owner note 9) and nothing reflows: they only fade, and the Index slides 24 px.
        addView(scroll, LayoutParams(-1, -1))
        side.addTo(this)
        side.onRowFocus = { r, has -> if (has) indexFocused(r) else removeCallbacks(flip) }
        column.setPadding(cx, top0, screenW - cr, u(48))
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> if (abs(y - loadedAtY) >= u(100)) loadNear() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalFocusChangeListener(focusWatch) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalFocusChangeListener(focusWatch); super.onDetachedFromWindow() }

    // ---------- the rail and the Index opening over the content ----------

    /** The source's glyph, the same in the rail and in its Index row. */


    // ---------- data ----------

    /** What the page shows, as one string: an update that would draw the same page is skipped (review-a SHOULD 1). */
    private var shownSig: String? = null
    private val chips = HashMap<String, String?>() // "On 2 Pages", per list, read once per update

    private fun chip(e: ListEntry): String? = if (chips.containsKey(e.id)) chips[e.id] else host.pagesChip(e).also { chips[e.id] = it }

    private fun signature(next: List<ListGroup>) = buildString {
        for (g in next) {
            append(g.source).append(g.counted).append(g.indexCount).append(g.news)
            for (e in g.entries) {
                append('|').append(e.id).append(e.name).append(e.line1).append(e.line2).append(e.meta).append(e.news).append(chip(e))
                for (t in e.titles) append(',').append(t.key).append(t.name).append(t.tag).append(t.line2).append(t.poster)
            }
        }
    }

    fun update(next: List<ListGroup>, force: Boolean = false) {
        chips.clear()
        val sig = signature(next)
        if (!force && sig == shownSig) return
        shownSig = sig
        val focusKey = (findFocus()?.tag as? String)
        val inIndex = findFocus()?.let { side.inside(it) } == true
        // Where the remote was (row, place in it): a card or poster that is gone hands the focus to its neighbour.
        val wasRow = findFocus()?.let { f -> navRows.indexOfFirst { r -> r.views.any { it === f } } } ?: -1
        val wasAt = if (wasRow >= 0) navRows[wasRow].views.indexOf(findFocus()) else -1
        groups = next
        byId.clear()
        next.forEach { g -> g.entries.forEach { byId.putIfAbsent(it.id, it) } }
        if (openId != null && openId !in byId) openId = null
        buildIndex()
        if (openId != null) buildList(keepScroll = true) else buildCatalogue()
        if (inIndex) side.prepareOpen()
        // A poster further down than the rows built so far: build down to it first.
        if (focusKey?.startsWith("poster:") == true) focusKey.removePrefix("poster:").toIntOrNull()?.let { i ->
            grid?.let { g -> g.ensure(i / g.cols); g.near(i / g.cols) } // the key is the cell's index, Showing tile and all
        }
        if (focusKey != null) (findViewWithTag<View>(focusKey) ?: if (inIndex) indexRows.firstOrNull()?.view
            else navRows.getOrNull(minOf(wasRow, navRows.lastIndex))?.views?.let { it.getOrNull(minOf(wasAt, it.lastIndex)) }
                ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus()
        markIndex()
    }

    private fun shownGroups() = groups.mapNotNull { g ->
        if (catFilter == 0 || g.source == ListSource.PINNED) g
        else g.entries.filter { it.news > 0 }.takeIf { it.isNotEmpty() }?.let { ListGroup(g.source, g.name, g.counted, it, g.indexCount, g.news, g.single) }
    }

    private fun sorted(entries: List<ListEntry>): List<ListEntry> {
        val (lists, rest) = entries.partition { it.isList || it.view != 0 }
        return when (catSort) {
            1 -> lists.sortedByDescending { it.updatedAt }
            2 -> lists.sortedBy { it.name.lowercase() }
            3 -> lists.sortedByDescending { it.titles.size }
            else -> lists
        } + rest
    }

    // ---------- the Index ----------

    private fun buildIndex() {
        val focused = findFocus()?.takeIf { side.inside(it) }?.tag
        side.clear()
        val open = openId?.let(byId::get)
        val shown = shownGroups()
        side.buildRail(shown.map { SideIndex.Icon(it.source, glyphFor(it.source), it.news) })
        for (g in shown) {
            side.addRow(g.source, null, glyphFor(g.source), g.name, g.indexCount, g.news, sub = false, tag = "src:${g.source}")
            val showSubs = !g.single && (expanded == g.source || open != null && g.entries.any { it.id == open.id && sourceOf(it) == g.source })
            if (showSubs) for (e in g.entries) if (e.isList)
                side.addRow(g.source, e, 0, if (g.source == ListSource.PINNED) e.name else e.short, e.titles.size.toString(), e.news > 0,
                    sub = true, tag = "sub:${g.source}:${e.id}")
        }
        side.built()
        focused?.let { tag -> side.col.findViewWithTag<View>(tag)?.requestFocus() }
    }

    private fun sourceOf(e: ListEntry) = groups.firstOrNull { g -> g.source != ListSource.PINNED && g.entries.any { it === e } }?.source ?: e.source

    /** The soft pill on the row you are in: the opened list, or the card's list (its source while closed). */
    private fun markIndex() {
        val f = findFocus()
        val inContent = f != null && side.inside(f, column) && !(openId == null && f in pills)
        val here: ListEntry? = openId?.let(byId::get) ?: (f?.tag as? String)?.takeIf { inContent && it.startsWith("card:") }?.let { byId[it.removePrefix("card:")] }
        val pinnedHere = (f?.tag as? String)?.startsWith("pin:") == true
        for (i in 0 until indexRows.size) {
            val r = indexRows[i]
            r.soft = when {
                openId != null -> if (r.entry != null) r.entry.id == openId else indexRows.none { it.entry?.id == openId } && here != null && sourceOf(here) == r.group
                !inContent -> false
                pinnedHere -> r.group == ListSource.PINNED && r.entry == null
                here == null -> false
                r.entry != null -> r.entry.id == here.id
                else -> sourceOf(here) == r.group && indexRows.none { it.entry?.id == here.id }
            }
            side.style(r)
        }
        // The rail lights the same place: the opened list's source, or the focused card's; nothing from the bar or Nav.
        side.light(when {
            openId != null -> openId?.let(byId::get)?.let(::sourceOf)
            pinnedHere && inContent -> ListSource.PINNED
            here != null -> sourceOf(here)
            else -> null
        })
    }

    private fun indexFocused(r: SideIndex.Row<ListSource, ListEntry>) {
        side.keepVisible(r.view)
        if (openId == null) {
            // The page follows: a source to its group's heading, a list to its card.
            val first = r.entry == null && indexRows.firstOrNull() === r // the first group: the page's top, bar and all
            val target = if (r.entry != null) column.findViewWithTag<View>("card:${r.entry.id}")
                else column.findViewWithTag<View>("head:${r.group}")
            if (first) scrollToY(0) else target?.let { scrollToView(it, heading = r.entry == null) }
        } else if (r.entry != null && r.entry.id != openId) {
            pendingFlip = r.entry.id
            removeCallbacks(flip)
            postDelayed(flip, 150) // holding Down loads nothing
        }
    }

    private fun flipTo(id: String?) {
        val e = id?.let(byId::get) ?: return
        if (openId == e.id) return
        openList(e, focusContent = false)
    }

    // ---------- the catalogue (level 1) ----------

    private fun buildCatalogue() {
        unloadGrid()
        unloadCatalogue()
        column.removeAllViews()
        navRows.clear()
        countView = null
        val total = groups.filter { it.source != ListSource.PINNED }.sumOf { g -> g.entries.count { it.isList } }
        val updates = groups.filter { it.source != ListSource.PINNED }.sumOf { g -> g.entries.count { it.isList && it.news > 0 } }
        val summary = if (total == 0) SpannableStringBuilder(s.getString(R.string.mylists_nothing_here))
            else SpannableStringBuilder(s.resources.getQuantityString(R.plurals.watchlist_count, total, total)).apply {
                if (updates > 0) {
                    append(DOT)
                    val at = length
                    append(s.resources.getQuantityString(R.plurals.mylists_with_updates, updates, updates))
                    setSpan(ForegroundColorSpan(Screen.TUNGSTEN), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        val defaults = s.getString(R.string.mylists_default)
        bar(listOf(
            Triple(s.getString(R.string.mylists_filter), s.getString(if (catFilter == 0) R.string.mylists_all_lists else R.string.mylists_with_updates_option), catFilter != 0),
            Triple(s.getString(R.string.list_sort), sortNames()[catSort].takeIf { catSort != 0 } ?: defaults, catSort != 0),
        ), summary, menus = true)
        var firstGroup = true
        val shown = shownGroups()
        var afterPinned = false
        // With Updates and nothing new: the empty card says so, rather than a blank page under the pills.
        if (catFilter != 0 && shown.none { it.source != ListSource.PINNED }) {
            val c = card(ListEntry("empty:updates", ListSource.NOTIFY, s.getString(R.string.mylists_no_matches), "", emptyList(), "", "", "",
                dashed = R.drawable.ic_bell, inert = true))
            column.addView(c, LinearLayout.LayoutParams(cardW, -2).apply { topMargin = u(48) })
            navRows += NavRow(listOf(c.getChildAt(0)), { c.top }, null)
        }
        for (g in shown) {
            if (g.source == ListSource.PINNED) { g.entries.forEach { pinnedRow(it, firstGroup) }; firstGroup = false; afterPinned = true; continue }
            val heading = heading(g.name, g.counted, g.source)
            column.addView(heading, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (firstGroup) u(48) else if (afterPinned) 0 else u(64) })
            firstGroup = false
            afterPinned = false
            val entries = sorted(g.entries)
            entries.chunked(cardCols).forEachIndexed { i, chunk ->
                val row = LinearLayout(s).apply { clipChildren = false; clipToPadding = false }
                val views = chunk.map { e -> card(e).also { row.addView(it, LinearLayout.LayoutParams(cardW, -2).apply { if (row.childCount > 0) marginStart = cardGap }) } }
                column.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (i == 0) u(24) else u(48) })
                val first = i == 0
                navRows += NavRow(views.map { it.getChildAt(0) }, { (if (first) heading.top else row.top) }, g.source)
            }
        }
        afterLayout { loadNear(force = true) } // in the frame it first draws: no empty covers for a frame
    }

    private fun sortNames() = listOf(s.getString(R.string.mylists_default), s.getString(R.string.mylists_recently_updated),
        s.getString(R.string.list_sort_name), s.getString(R.string.mylists_most_titles))

    private fun heading(name: String, counted: String, source: ListSource) = text("", 38, 600, Screen.TEXT).apply {
        tag = "head:$source"
        text = SpannableStringBuilder(name).apply {
            if (counted.isNotEmpty()) {
                val at = length
                append("  ·  ").append(counted)
                setSpan(ForegroundColorSpan(Screen.TEXT_3), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.AbsoluteSizeSpan(t(30).roundToInt()), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }

    /** A list card (imp1): a cover of three poster slices, then its name and two lines. Focus: the house white border. */
    private fun card(e: ListEntry): LinearLayout {
        val cover = FrameLayout(s).apply {
            tag = "card:${e.id}"
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            clipChildren = false
            val r = u(16).toFloat()
            background = GradientDrawable().apply {
                setColor(if (e.dashed != 0) Screen.BASE else Screen.CARD_PLACEHOLDER); cornerRadius = r
                if (e.dashed != 0) setStroke(u(3), Screen.TEXT_3, u(10).toFloat(), u(6).toFloat())
            }
            val icon = if (e.source == ListSource.NOTIFY && e.coverTitles.isEmpty()) R.drawable.ic_bell else e.dashed
            if (icon != 0) addView(ImageView(s).apply {
                setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(Screen.TEXT_2)
            }, LayoutParams(u(48), u(48), Gravity.CENTER))
            else {
                val slices = LinearLayout(s).apply {
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, r)
                    }
                    clipToOutline = true
                }
                for (i in 0 until 3) slices.addView(ImageView(s).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(if (i == 1) 0xFF332D29.toInt() else Screen.CARD_PLACEHOLDER)
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = u(2) })
                slices.tag = e // its titles, for [loadNear]
                addView(slices, LayoutParams(-1, -1))
                if (e.news > 0) addView(text(e.news.toString(), 24, 700, HomeStyle.WHITE).apply {
                    gravity = Gravity.CENTER; minWidth = u(40)
                    background = pill(HomeStyle.LIST_RED).apply { setStroke(u(2), 0x66000000) }
                    setPadding(u(10), 0, u(10), 0)
                }, LayoutParams(-2, u(40), Gravity.TOP or Gravity.END).apply { topMargin = u(10); marginEnd = u(12) })
                chip(e)?.let { chip ->
                    addView(text(chip, 22, 700, Screen.TEXT).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = u(8).toFloat() }
                        setPadding(u(12), 0, u(12), 0)
                    }, LayoutParams(-2, u(36), Gravity.BOTTOM or Gravity.START).apply { leftMargin = u(12); bottomMargin = u(12) })
                }
            }
            val ring = HomeStyle.ring(s, 8f)
            val out = HomeStyle.ringOut(s)
            addView(ring, LayoutParams(-1, -1).apply { setMargins(-out, -out, -out, -out) })
            setOnFocusChangeListener { v, has ->
                ring.visibility = if (has) View.VISIBLE else View.INVISIBLE
                v.animate().scaleX(if (has) Screen.GRID_GROW else 1f).scaleY(if (has) Screen.GRID_GROW else 1f).setDuration(Screen.FOCUS_MS).start()
                if (has) contentFocused(v)
            }
            contentDescription = "${e.name}, ${e.line1}"
        }
        return LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            addView(cover, LinearLayout.LayoutParams(-1, cardH))
            addView(text(e.name, 29, 600, Screen.TEXT).apply { if (!large && e.dashed == 0) setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(16) })
            addView(text(e.line1, 25, 400, Screen.TEXT_2).apply { if (!large && e.dashed == 0) setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(4) })
            if (e.line2.isNotEmpty()) addView(text(e.line2, 25, 400, Screen.TEXT_2).apply { if (!large) setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(2) })
        }
    }

    /** A list shown on My Lists: a poster row at the top (heading, posters, the focused one's caption). */
    private fun pinnedRow(e: ListEntry, first: Boolean) {
        val head = heading(e.name, s.resources.getQuantityString(R.plurals.saved_titles, e.titles.size, e.titles.size), ListSource.PINNED)
        column.addView(head, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (first) u(48) else u(40) })
        val box = FrameLayout(s).apply {
            clipChildren = false; clipToPadding = false
            // Seven across, ending on the right inset: the next poster waits outside it (rings and the left edge have room).
            clipBounds = android.graphics.Rect(-u(48), -u(48), cw, posterH + pinnedBottom)
        }
        val strip = LinearLayout(s).apply { clipChildren = false; clipToPadding = false }
        box.addView(strip, LayoutParams(-2, posterH))
        val captions = columnCaptions(box, posterW, posterCols)
        val posters = e.titles.take(20).mapIndexed { i, ti ->
            poster(ti, posterW, posterH, "pin:${e.id}:$i") { has, _ ->
                val first = (i - (posterCols - 1)).coerceAtLeast(0) // the strip moves only once the focus passes the last column
                if (has) {
                    strip.animate().translationX(-(first * (posterW + posterGap)).toFloat()).setDuration(Screen.FOCUS_MS).start()
                    captions[i - first].show(ti, posterH + captionTop)
                } else captions[i - first].visibility = View.INVISIBLE
            }.also { strip.addView(it, LinearLayout.LayoutParams(posterW, posterH).apply { if (i > 0) marginStart = posterGap }) }
        }
        column.addView(box, LinearLayout.LayoutParams(-1, posterH + pinnedBottom).apply { topMargin = u(24) })
        if (posters.isNotEmpty()) navRows += NavRow(posters, { head.top }, ListSource.PINNED)
    }

    // ---------- an opened list (level 2) ----------

    private fun openList(e: ListEntry, focusContent: Boolean, view: Int = 0) {
        val notify = e.source == ListSource.NOTIFY || e.view != 0
        val target = if (notify) groups.flatMap { it.entries }.firstOrNull { it.source == ListSource.NOTIFY && it.view == 0 && it.isList } ?: e else e
        if (openId != target.id) { listSort = 0; listFilter = 0 }
        notifyView = if (e.view != 0) e.view else view
        openId = target.id
        lastPill = 0
        host.opened(target)?.let { seen -> // its "New" seen: the dot and the card's count go, its tags stay while it is open
            byId[seen.id] = seen
            groups = groups.map { g ->
                if (g.entries.none { it.id == seen.id }) g else g.entries.map { if (it.id == seen.id) seen else it }.let { es ->
                    ListGroup(g.source, g.name, g.counted, es, g.indexCount, es.any { it.news > 0 }, g.single)
                }
            }
        }
        buildIndex()
        buildList(keepScroll = false)
        if (focusContent) navRows.firstOrNull()?.views?.firstOrNull()?.requestFocus()
        markIndex()
    }

    private fun shownTitles(e: ListEntry): List<ListTitle> {
        var titles = e.titles
        if (e.source == ListSource.NOTIFY) titles = when (notifyView) { 1 -> titles.filter { it.ready }; 2 -> titles.filter { it.waiting }; else -> titles }
        titles = when (listFilter) {
            1 -> titles.filter { if (e.seasons) !it.partial else it.type == "movie" }
            2 -> titles.filter { if (e.seasons) it.partial else it.type != "movie" }
            else -> titles
        }
        return when (listSort) {
            1 -> if (e.source == ListSource.NOTIFY) titles.sortedByDescending { it.added } else titles.sortedBy { it.name.lowercase() }
            2 -> if (e.source == ListSource.NOTIFY) titles.sortedBy { it.name.lowercase() } else titles.sortedByDescending { it.year?.take(4)?.toIntOrNull() ?: 0 }
            else -> titles
        }
    }

    private fun listSortNames(e: ListEntry) = if (e.source == ListSource.NOTIFY)
        listOf(s.getString(R.string.mylists_ready_first), s.getString(R.string.mylists_date_added), s.getString(R.string.list_sort_name))
        else listOf(s.getString(R.string.mylists_date_added), s.getString(R.string.list_sort_name), s.getString(R.string.mylists_year))

    private fun buildList(keepScroll: Boolean) {
        val e = openId?.let(byId::get) ?: return buildCatalogue()
        unloadGrid()
        unloadCatalogue()
        column.removeAllViews()
        navRows.clear()
        if (!keepScroll) { scrollAnim?.cancel(); scroll.scrollTo(0, 0) }
        val notify = e.source == ListSource.NOTIFY
        column.addView(text(e.name, 56, 600, Screen.TEXT).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false },
            LinearLayout.LayoutParams(-1, -2))
        column.addView(text(e.meta, 28, 400, Screen.TEXT_2).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(12) })
        val titles = shownTitles(e)
        val sorts = listSortNames(e)
        val chip = chip(e)
        bar(listOfNotNull(
            Triple(s.getString(R.string.list_sort), sorts[listSort], listSort != 0),
            if (notify) null else Triple(s.getString(R.string.mylists_filter), listOf(s.getString(R.string.filter_all),
                s.getString(if (e.seasons) R.string.mylists_whole_seasons else R.string.tab_movies),
                s.getString(if (e.seasons) R.string.mylists_some_episodes else R.string.tab_shows))[listFilter], listFilter != 0),
            Triple(s.getString(R.string.mylists_show_on_page), chip ?: s.getString(R.string.mylists_off), chip != null),
        ), "", menus = false)
        val g = Grid(e, titles, notify)
        grid = g
        column.addView(g.box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(48) })
        g.ensure(2)
        g.near(0)
        countView?.text = count(1, titles.size, notify)
    }

    private fun count(at: Int, of: Int, tile: Boolean): CharSequence = if (of == 0 && !tile) "" // an empty list says no position
        else if (tile && at == 0)
        s.resources.getQuantityString(R.plurals.saved_titles, of, of)
        else SpannableStringBuilder(s.getString(R.string.mylists_position, at, of)).apply {
            val n = at.toString()
            setSpan(ForegroundColorSpan(Screen.TEXT), 0, n.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, n.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    /** The opened list's posters: one row of [posterCols] at a time, as the remote comes down; far rows let go of their pictures. */
    private inner class Grid(val e: ListEntry, val titles: List<ListTitle>, val notify: Boolean) {
        val box = FrameLayout(s).apply { clipChildren = false; clipToPadding = false }
        val rows = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        val cells: List<Any?> = (if (notify) listOf(null) else emptyList<ListTitle?>()) + titles // null: the Showing tile
        val w = posterW
        val h = posterH
        val cols = posterCols
        val built = mutableListOf<List<View>>()
        private val rowViews = mutableListOf<View>()
        private val captions: List<Caption>

        init {
            box.addView(rows, LayoutParams(-1, -2))
            captions = if (e.seasons) emptyList() else columnCaptions(box, w, cols)
            if (cells.isEmpty()) emptyCell()
        }

        private fun emptyCell() {
            // Empty only through the Filter: "No Matches", and nothing to press.
            val filtered = e.titles.isNotEmpty()
            val empty = ListEntry("empty:${e.id}", e.source, s.getString(if (filtered) R.string.mylists_no_matches else R.string.mylists_nothing_in_list),
                "", emptyList(), if (filtered) "" else e.emptyLine, "", "", dashed = e.emptyIcon, inert = true)
            val c = card(empty)
            rows.addView(c, LinearLayout.LayoutParams(cardW, -2))
            navRows += NavRow(listOf(c.getChildAt(0)), { box.top }, null)
        }

        fun ensure(row: Int) {
            val last = (cells.size + cols - 1) / cols - 1
            while (built.size <= minOf(row, last)) {
                val r = built.size
                val line = LinearLayout(s).apply { clipChildren = false; clipToPadding = false }
                val views = (r * cols until minOf(cells.size, (r + 1) * cols)).map { i ->
                    val cell = cells[i]
                    val v = if (cell == null) showingTile() else poster(cell as ListTitle, w, h, "poster:$i") { has, _ ->
                        val c = captions.getOrNull(i % cols)
                        if (has) {
                            c?.show(cell, rowViews[r].top + h + captionTop)
                            countView?.text = count(if (notify) i else i + 1, titles.size, notify)
                        } else c?.visibility = View.INVISIBLE
                    }
                    line.addView(v, LinearLayout.LayoutParams(w, h).apply { if (line.childCount > 0) marginStart = posterGap })
                    v
                }
                rows.addView(line, LinearLayout.LayoutParams(-1, h).apply { if (r > 0) topMargin = if (e.seasons) 0 else rowGap })
                if (e.seasons) rows.addView(LinearLayout(s).apply { // Liked Seasons: each poster's caption, always on, in the row's band
                    views.forEachIndexed { j, _ ->
                        addView(Caption(w).apply { show(cells[r * cols + j] as ListTitle, 0) },
                            LinearLayout.LayoutParams(w, -2).apply { if (j > 0) marginStart = posterGap })
                    }
                }, LinearLayout.LayoutParams(-1, rowGap - captionTop).apply { topMargin = captionTop })
                rowViews += line
                built += views
                navRows += NavRow(views, { box.top + line.top }, null)
            }
        }

        /** Rows near [row] keep their pictures; farther ones let go and load again on the way back. */
        fun near(row: Int) {
            ensure(row + 2)
            for (r in 0 until built.size) {
                val keep = r in row - 4..row + 3
                val views = built[r]
                for (j in 0 until views.size) (views[j] as? MediaCardView)?.let { if (keep) it.load() else it.unload() }
            }
        }

        fun unload() = built.forEach { r -> r.forEach { (it as? MediaCardView)?.unload() } }

        private fun showingTile(): View = MediaCardView(s, "", null, null, w, h, home = true, grid = true).apply {
            tag = "poster:tile"
            val ready = e.titles.count { it.ready }
            val label = listOf(s.getString(R.string.filter_all), s.getString(R.string.notify_ready_now), s.getString(R.string.notify_wait))[notifyView]
            val shown = shownTitles(e).size
            // As the mock: the words from the tile's top, and no filter mark (the tile is the filter).
            val look = HomeStyle.dressTile(s, this, s.getString(R.string.showing), label + DOT + shown,
                sub = s.resources.getQuantityString(R.plurals.notify_ready, ready, ready), topPx = u(30), mark = false)
            look(0)
            setOnFocusChanged { has ->
                look(if (has) 2 else 0)
                animate().scaleX(if (has) Screen.GRID_GROW else 1f).scaleY(if (has) Screen.GRID_GROW else 1f).setDuration(Screen.FOCUS_MS).start()
                if (has) { contentFocused(this); countView?.text = count(0, titles.size, true); captions.getOrNull(0)?.visibility = View.INVISIBLE }
            }
        }
    }

    private fun unloadGrid() { grid?.unload(); grid = null }

    // ---------- shared pieces ----------

    /** The pill bar: Filter and Sort on the catalogue (with the summary at the right), or a list's pills (with "1 of N"). */
    private fun bar(items: List<Triple<String, String, Boolean>>, right: CharSequence, menus: Boolean) {
        pills.clear()
        val row = LinearLayout(s).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        items.forEachIndexed { i, (label, value, chosen) ->
            val p = text("", 27, 500, Screen.TEXT_2).apply {
                tag = "pill:$i"
                isFocusable = true
                setSingleLine()
                gravity = Gravity.CENTER_VERTICAL
                if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
                setPadding(u(28), 0, u(28), 0)
                val opens = menus || i < items.lastIndex
                fun style(lit: Boolean) {
                    text = SpannableStringBuilder(label).apply {
                        setSpan(ForegroundColorSpan(if (lit) 0x99000000.toInt() else Screen.TEXT_3), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        append("  ")
                        val at = length
                        append(value)
                        setSpan(ForegroundColorSpan(if (lit) HomeStyle.BLACK else if (chosen) Screen.TUNGSTEN else Screen.TEXT), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    background = if (lit) pill(HomeStyle.WHITE) else if (chosen) pill(Screen.CHOSEN_FILL) else pill(Screen.ROW_FOCUSED)
                    setCompoundDrawablesRelative(null, null, if (opens) chevron(if (lit) HomeStyle.BLACK else Screen.TEXT_2) else null, null)
                    compoundDrawablePadding = u(10)
                }
                style(false)
                setOnFocusChangeListener { v, has ->
                    style(has)
                    v.animate().scaleX(if (has) Screen.CHIP_GROW else 1f).scaleY(if (has) Screen.CHIP_GROW else 1f).setDuration(Screen.FOCUS_MS).start()
                    if (has) { lastPill = i; markIndex(); scrollToY(0) }
                }
            }
            pills += p
            row.addView(p, LinearLayout.LayoutParams(-2, u(56)).apply { if (i > 0) marginStart = u(16) })
        }
        row.addView(View(s), LinearLayout.LayoutParams(0, 1, 1f))
        countView = text(right, 28, 600, if (menus) Screen.TEXT else Screen.TEXT_2).apply { setSingleLine(); gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val widest = if (menus) -2 else countView!!.paint.measureText(s.getString(R.string.mylists_position, 8888, 8888)).toInt() + u(8)
        row.addView(countView, LinearLayout.LayoutParams(widest, u(56)))
        column.addView(row, LinearLayout.LayoutParams(-1, u(56)).apply { if (column.childCount > 0) topMargin = u(33) })
    }

    /**
     * The focused poster's name, then the year or what its list adds ("Ready Now", "Dec 22 · In 3 Days"), under it. Every
     * box is a fixed size, so new words only redraw: moving along a row never lays the page out again (review-b SHOULD 4).
     */
    private inner class Caption(width: Int) : LinearLayout(s) {
        private val name = text("", 28, 600, Screen.TEXT, scaled = false).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
        private val second = text("", 24, 400, Screen.TEXT_2, scaled = false).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END }
        init {
            orientation = VERTICAL
            visibility = View.INVISIBLE
            addView(name, LayoutParams(width, lineHeight(name)))
            addView(second, LayoutParams(width, lineHeight(second)))
        }
        fun show(ti: ListTitle, y: Int) {
            name.text = ti.name
            second.text = ti.line2 ?: ti.year?.take(4) ?: ""
            translationY = y.toFloat()
            visibility = View.VISIBLE
        }
    }

    /** A one-line TextView's height, from its font (as its own measure would give). */
    private fun lineHeight(v: TextView): Int {
        val fm = v.paint.fontMetricsInt
        return (if (v.includeFontPadding) fm.bottom - fm.top else fm.descent - fm.ascent) + v.paddingTop + v.paddingBottom
    }

    /** One caption per column of a poster row, each as wide as the room right of its column. */
    private fun columnCaptions(box: FrameLayout, w: Int, cols: Int) = (0 until cols).map { c ->
        val x = c * (w + posterGap)
        Caption(cw - x).also { box.addView(it, LayoutParams(cw - x, -2).apply { leftMargin = x }) }
    }

    private fun poster(ti: ListTitle, w: Int, h: Int, key: String, focus: (Boolean, View) -> Unit): MediaCardView =
        MediaCardView(s, ti.name, ti.poster, null, w, h, home = true, grid = true, fadeIn = true).apply {
            tag = key
            ti.tag?.let { label ->
                addView(text(label, 21, 700, Screen.TEXT).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = u(8).toFloat() }
                    setPadding(u(12), 0, u(12), 0)
                }, FrameLayout.LayoutParams(-2, u(36), Gravity.TOP or if (ti.tagStart) Gravity.START else Gravity.END).apply {
                    setMargins(u(12), u(12), u(12), 0)
                })
            }
            host.dress(this, ti, false)
            ti.posterFallback?.let { posterFallback = it }
            setOnFocusChanged { has ->
                animate().scaleX(if (has) Screen.GRID_GROW else 1f).scaleY(if (has) Screen.GRID_GROW else 1f).setDuration(Screen.FOCUS_MS).start()
                focus(has, this)
                if (has) contentFocused(this)
            }
        }

    private fun contentFocused(v: View) {
        lastContent = v.tag as? String
        val row = navRows.indexOfFirst { r -> r.views.any { it === v } }
        if (row >= 0) {
            grid?.let { g -> val first = navRows.indexOfFirst { r -> r.views.any { it.tag is String && (it.tag as String).startsWith("poster:") } }
                if (first >= 0) g.near(row - first) }
            keepRowVisible(row)
        }
        markIndex()
    }

    // ---------- scrolling ----------

    /** [block] once the page has its layout (now, unless a rebuild is still waiting for one). */
    private fun afterLayout(block: () -> Unit) {
        if (!column.isLayoutRequested && column.isLaidOut) return block()
        column.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                column.viewTreeObserver.removeOnGlobalLayoutListener(this)
                block()
            }
        })
    }

    private fun keepRowVisible(i: Int) {
        val r = navRows.getOrNull(i) ?: return
        val first = navRows.indexOfFirst { it.views.isNotEmpty() } == i
        val top = r.top()
        val bottom = r.views.maxOf { v -> var y = 0; var at: View? = v; while (at != null && at !== column) { y += at.top; at = at.parent as? View }; y + v.height } + rowGap
        val y = scroll.scrollY
        when {
            first && openId == null -> scrollToY(0)
            top - u(24) < y + top0 -> scrollToY(top - top0 - u(if (openId == null) 0 else 24))
            bottom > y + viewH -> scrollToY(top - top0 - u(if (openId == null) 0 else 24))
        }
    }

    private fun scrollToView(v: View, heading: Boolean) {
        var y = 0
        var at: View? = v
        while (at != null && at !== column) { y += at.top; at = at.parent as? View }
        scrollToY(if (heading) y - top0 else y - top0 - u(24))
    }

    private fun scrollToY(target: Int) {
        val max = (column.height - viewH).coerceAtLeast(0)
        val to = target.coerceIn(0, max)
        if (to == scroll.scrollY && scrollAnim == null) return
        scrollAnim?.cancel()
        if (!animationsOn()) { scroll.scrollTo(0, to); return }
        scrollAnim = ValueAnimator.ofInt(scroll.scrollY, to).setDuration(Screen.FOCUS_MS + 60).apply {
            interpolator = Screen.EASE_OUT
            addUpdateListener { scroll.scrollTo(0, it.animatedValue as Int) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) { if (scrollAnim === a) scrollAnim = null }
            })
            start()
        }
    }



    /**
     * Card covers and pinned posters load as they come near the screen (a screen above, two below) and let go of their
     * pictures three screens away, never all at once. Runs every 100 px of scrolling, with index loops (no iterators).
     */
    private fun loadNear(force: Boolean = false) {
        if (openId != null) return
        val y = scroll.scrollY
        if (!force && abs(y - loadedAtY) < u(100)) return
        loadedAtY = y
        for (i in 0 until navRows.size) {
            val r = navRows[i]
            val top = r.top()
            val near = top <= y + 2 * viewH && top >= y - viewH
            val far = top > y + 4 * viewH || top < y - 3 * viewH
            if (near == r.loaded || !near && !far) continue
            r.loaded = near
            for (j in 0 until r.views.size) {
                val v = r.views[j]
                if (v is MediaCardView) { if (near) v.load() else v.unload(); continue }
                val strip = (v as? FrameLayout)?.getChildAt(0) as? LinearLayout ?: continue
                val e = strip.tag as? ListEntry ?: continue
                for (k in 0 until strip.childCount) {
                    val slice = strip.getChildAt(k) as ImageView
                    val t = e.coverTitles.getOrNull(k)
                    if (!near || t?.poster == null) { slice.setImageDrawable(null); continue }
                    Images.load(t.poster, slice, cardW / 2, orElse = t.posterFallback, look = if (host.blurs(t)) Images.blurred else null, tagByVariant = true)
                }
            }
        }
    }

    private fun unloadCatalogue() {
        for (i in 0 until navRows.size) if (navRows[i].loaded) { navRows[i].loaded = false; loadedAtY = Int.MIN_VALUE
            for (v in navRows[i].views) if (v is MediaCardView) v.unload() else ((v as? FrameLayout)?.getChildAt(0) as? LinearLayout)?.let { strip ->
                for (k in 0 until strip.childCount) (strip.getChildAt(k) as ImageView).setImageDrawable(null)
            }
        }
    }

    // ---------- keys ----------

    /** Every key while the remote is on this page; [navFocused]: the top bar has it (Down comes back here). */
    fun key(event: KeyEvent, navFocused: Boolean): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        if (navFocused) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && down) { enter(); return true }
            return false
        }
        val f = findFocus() ?: return false
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (ok) {
            if (down && event.repeatCount == 0) okDown = true
            else if (down && event.repeatCount == 1 && okDown) { okDown = false; hold(f) }
            else if (!down && okDown) { okDown = false; click(f) }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (down) { if (event.repeatCount == 0) backDown = true; return true }
            if (backDown) { backDown = false; back(f) }
            return true
        }
        if (!down) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> move(f, 0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> move(f, 0, 1)
            KeyEvent.KEYCODE_DPAD_LEFT -> move(f, -1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> move(f, 1, 0)
            else -> false
        }
    }

    /** Down from the top bar: the bar's pill you left (then Down again, the card you left). */
    fun enter() { (pills.getOrNull(lastPill) ?: pills.firstOrNull() ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus() }

    private fun move(f: View, dx: Int, dy: Int): Boolean {
        val idx = indexRows.indexOfFirst { it.view === f }
        if (idx >= 0) {
            when {
                dy < 0 -> if (idx == 0) host.toNav() else indexRows[idx - 1].view.requestFocus()
                dy > 0 -> indexRows.getOrNull(idx + 1)?.view?.requestFocus()
                dx > 0 -> into(indexRows[idx])
            }
            return true
        }
        val p = pills.indexOf(f)
        if (p >= 0) {
            when {
                dx < 0 -> if (p == 0) toIndex() else pills[p - 1].requestFocus()
                dx > 0 -> pills.getOrNull(p + 1)?.requestFocus()
                dy < 0 -> host.toNav()
                dy > 0 -> (lastContent?.let { column.findViewWithTag<View>(it) } ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus()
            }
            return true
        }
        val r = navRows.indexOfFirst { row -> row.views.any { it === f } }
        if (r < 0) return false
        val row = navRows[r]
        val c = row.views.indexOf(f)
        when {
            dx < 0 -> if (c == 0) toIndex() else row.views[c - 1].requestFocus()
            dx > 0 -> row.views.getOrNull(c + 1)?.requestFocus()
            dy < 0 -> if (r == 0) (pills.getOrNull(lastPill) ?: pills.firstOrNull())?.requestFocus() else nearest(navRows[r - 1], f).requestFocus()
            dy > 0 -> {
                grid?.ensure(r + 1)
                navRows.getOrNull(r + 1)?.let { nearest(it, f).requestFocus() }
            }
        }
        return true
    }

    private fun nearest(row: NavRow, from: View): View {
        val x = centerX(from)
        return row.views.minByOrNull { abs(centerX(it) - x) } ?: row.views.first()
    }

    private fun centerX(v: View): Int {
        var x = v.width / 2
        var at: View? = v
        while (at != null && at !== this) { x += at.left + at.translationX.toInt(); at = at.parent as? View }
        return x
    }

    /** Left from the content: the Index row of where you are. */
    private fun toIndex() {
        val f = findFocus()
        val tag = f?.tag as? String
        leftFrom = tag
        side.prepareOpen() // focusable before it fades in
        val entry = openId ?: tag?.takeIf { it.startsWith("card:") }?.removePrefix("card:")
        val row = indexRows.firstOrNull { it.entry?.id == entry && entry != null }
            ?: (if (tag?.startsWith("pin:") == true) indexRows.firstOrNull { it.group == ListSource.PINNED }
                else entry?.let(byId::get)?.let { e -> indexRows.firstOrNull { it.entry == null && it.group == sourceOf(e) } })
            ?: navRows.firstOrNull { r -> r.views.any { it === f } }?.source?.let { s -> indexRows.firstOrNull { it.entry == null && it.group == s } }
            ?: indexRows.firstOrNull()
        row?.view?.requestFocus()
    }

    /** Right from the Index: a source to its group's first card (or the opened list), a list to its card or its posters. */
    private fun into(r: SideIndex.Row<ListSource, ListEntry>) {
        if (openId != null) {
            if (r.entry != null && r.entry.id != openId) { removeCallbacks(flip); flipTo(r.entry.id) }
            navRows.firstOrNull()?.views?.firstOrNull()?.requestFocus()
            return
        }
        val target = if (r.entry != null) column.findViewWithTag<View>("card:${r.entry.id}")
            else if (r.group == ListSource.PINNED) navRows.firstOrNull { it.source == ListSource.PINNED }?.views?.firstOrNull()
            else navRows.firstOrNull { it.source == r.group }?.views?.firstOrNull()
        target?.requestFocus()
    }

    private fun click(f: View) {
        val r = indexRows.firstOrNull { it.view === f }
        if (r != null) {
            val g = groups.firstOrNull { it.source == r.group }
            when {
                r.entry != null -> openList(r.entry, focusContent = true)
                g?.single == true -> g.entries.firstOrNull { it.isList }?.let { openList(it, focusContent = true) }
                    ?: g.entries.firstOrNull()?.let { e -> e.action?.invoke() ?: column.findViewWithTag<View>("card:${e.id}")?.requestFocus() }
                else -> {
                    expanded = if (expanded == r.group) null else r.group
                    buildIndex()
                    indexRows.firstOrNull { it.entry == null && it.group == r.group }?.view?.requestFocus()
                    markIndex()
                }
            }
            return
        }
        val p = pills.indexOf(f)
        if (p >= 0) return pillClicked(p)
        val tag = f.tag as? String ?: return
        when {
            tag.startsWith("card:") -> {
                val e = byId[tag.removePrefix("card:")] ?: return
                when {
                    e.inert -> e.action?.invoke() ?: host.say(s.getString(R.string.mylists_nothing_here))
                    e.action != null -> e.action.invoke()
                    else -> openList(e, focusContent = true)
                }
            }
            tag == "poster:tile" -> { notifyView = (notifyView + 1) % 3; buildList(keepScroll = true); column.findViewWithTag<View>("poster:tile")?.requestFocus() }
            tag.startsWith("poster:") || tag.startsWith("pin:") -> titleOf(tag)?.let(host::openTitle)
        }
    }

    private fun hold(f: View) {
        val tag = f.tag as? String ?: return
        when {
            tag.startsWith("card:") -> byId[tag.removePrefix("card:")]?.takeIf { it.isList || it.view != 0 }?.let { host.listMenu(it, open = true) }
            tag.startsWith("pill:") && openId != null -> byId[openId]?.let { host.listMenu(it, open = false) }
            tag.startsWith("poster:") && tag != "poster:tile" || tag.startsWith("pin:") ->
                titleOf(tag)?.let { host.titleMenu(it, openId?.let(byId::get) ?: tag.takeIf { it.startsWith("pin:") }?.let { byId[it.removePrefix("pin:").substringBeforeLast(':')] }) }
        }
    }

    private fun titleOf(tag: String): ListTitle? = when {
        tag.startsWith("pin:") -> tag.removePrefix("pin:").let { rest -> byId[rest.substringBeforeLast(':')]?.titles?.getOrNull(rest.substringAfterLast(':').toInt()) }
        else -> grid?.cells?.getOrNull(tag.removePrefix("poster:").toIntOrNull() ?: -1) as? ListTitle
    }

    private fun back(f: View) {
        if (side.inside(f)) { // the open Index closes, back on the card or pill Left came from
            (leftFrom?.let { column.findViewWithTag<View>(it) } ?: pills.getOrNull(lastPill) ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus()
            return
        }
        if (openId != null) {
            val was = openId
            openId = null
            buildIndex()
            buildCatalogue()
            val card = column.findViewWithTag<View>("card:$was")
            // The new catalogue has no layout yet: scroll once it has, so the card is on screen with its ring.
            if (card != null) { card.requestFocus(); afterLayout { scrollToView(card, heading = false) } } else navRows.firstOrNull()?.views?.firstOrNull()?.requestFocus()
            markIndex()
            return
        }
        lastContent = (f.tag as? String)?.takeIf { side.inside(f, column) && f !in pills } ?: lastContent
        host.toNav()
        scrollToY(0)
        markIndex()
    }

    private fun pillClicked(p: Int) {
        val e = openId?.let(byId::get)
        if (e == null) {
            if (p == 0) s.choose(s.getString(R.string.mylists_filter), listOf(s.getString(R.string.mylists_all_lists), s.getString(R.string.mylists_with_updates_option)),
                checked = catFilter) { catFilter = it; update(groups); pills.getOrNull(0)?.requestFocus() }
            else s.choose(s.getString(R.string.mylists_sort_groups), sortNames(), checked = catSort) { catSort = it; update(groups); pills.getOrNull(1)?.requestFocus() }
            return
        }
        val notify = e.source == ListSource.NOTIFY
        val last = pills.lastIndex
        when {
            p == last -> host.showOnPage(e)
            p == 0 -> s.choose(s.getString(R.string.list_sort), listSortNames(e), checked = listSort) { listSort = it; buildList(true); pills.getOrNull(0)?.requestFocus() }
            !notify && p == 1 -> s.choose(s.getString(R.string.mylists_filter), listOf(s.getString(R.string.filter_all), s.getString(R.string.tab_movies),
                s.getString(R.string.tab_shows)), checked = listFilter) { listFilter = it; buildList(true); pills.getOrNull(1)?.requestFocus() }
        }
    }

    /** Opens [id] (a Notify Me view or a list) from outside, e.g. a menu's Open. */
    fun open(id: String) { byId[id]?.let { openList(it, focusContent = true) } }

    /** Saved episodes' ticks came: each poster's corner, bar and blur again, and the cover slices. */
    fun redress() {
        for (i in 0 until navRows.size) {
            val r = navRows[i]
            for (v in r.views) if (v is MediaCardView) (v.tag as? String)?.let(::titleOf)?.let { host.dress(v, it, true) } else r.loaded = false
        }
        loadNear(force = true)
    }

    fun leaving() {
        removeCallbacks(flip)
        pendingFlip = null
        scrollAnim?.cancel()
        side.cancel()
        unloadGrid()
        unloadCatalogue()
    }

    // ---------- small helpers ----------



    /** Inter at the mock's [size] (px at 1920), ×1.3 at Large Text unless not [scaled] (the poster caption). */
    private fun text(value: CharSequence, size: Number, weight: Int, color: Int, scaled: Boolean = true) =
        s.text("", 14f, bold = weight >= 600, color = color).apply {
        val px = if (scaled) t(size) else u(size).toFloat()
        text = value
        includeFontPadding = false
        setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
        setLineSpacing(px * 0.25f, 1f)
        if (weight >= 700) typeface = s.heavyFace
    }

    private fun pill(color: Int) = HomeStyle.pill(color)

    private fun chevron(color: Int): Drawable = s.getDrawable(R.drawable.ic_chevron_down)!!.mutate().apply {
        setTint(color); setBounds(0, 0, u(24), u(24))
    }

    companion object {
        const val DOT = " · "
    }
}

/** A row's state at its end ("Row 3 of 5" in tungsten, "Off"), for a [Screen.choose] row (Show on a Page). */
internal class EndText(private val paint: Paint, var value: String, var color: Int) : Drawable() {
    private val metrics = paint.fontMetrics // once: fontMetrics makes a new object on every call
    override fun getIntrinsicWidth() = paint.measureText(value).toInt()
    override fun getIntrinsicHeight() = (metrics.descent - metrics.ascent).toInt()
    override fun draw(canvas: Canvas) {
        paint.color = color
        canvas.drawText(value, bounds.left.toFloat(), bounds.top - metrics.ascent, paint)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
