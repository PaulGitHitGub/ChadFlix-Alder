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
 * My Lists (redesign, mylists-20261219 merge): the Index docked left, and to its right the catalogue of list cards grouped by
 * source. Left goes to the Index, Right into the content, OK opens a list ([OpenedListActivity]), Back goes one step out.
 * Sizes are the mock's 1920 px ones ([u]); the screen gives the data ([update]) and does the actions ([Host]), for the
 * opened list's page too.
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
internal const val MY_LISTS_NAMES = "showing:MyLists:names" // showing: is cleared with the profile, by this version and .29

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
    /** A list card's cover takes the add-on's plain picture, without Letterboxd's rating drawn on it (card labels 7). */
    val plainCover by lazy { Stremboxd.poster(this.poster)?.picture }
}

/**
 * The title's horizontal picture, from what the list item already holds or else its IMDb id: nothing is looked up.
 * A saved season's own "background" is its tall poster, so it is not taken; an episode's still is.
 */
private fun landscape(t: ListTitle): String? {
    val saved = (t.payload as? WatchTitle)?.takeIf { it.part == null || it.part.episode != null }
    return saved?.background ?: (t.payload as? Meta)?.background ?: Images.backgroundFor(t.key)
}

/** One list (or one of Notify Me's views, [view] 1 Ready Now and 2 Waiting): what its card, Index row and header say. */
internal class ListEntry(
    val id: String, val source: ListSource, val name: String, val short: String, val titles: List<ListTitle>,
    val line1: CharSequence, val line2: CharSequence, val meta: CharSequence,
    val news: Int = 0, val view: Int = 0, val updatedAt: Long = 0,
    val editable: Boolean = false, val syncs: Boolean = false,
    /** Liked Seasons: a line under every poster, and Filter is All, Whole Seasons, Some Episodes. */
    val seasons: Boolean = false,
    /** A dashed card with only an icon: a New Watchlist card or an empty state ([inert]: OK only says so). */
    val dashed: Int = 0, val inert: Boolean = false, val action: (() -> Unit)? = null,
    /** What an empty opened list says. */
    val emptyLine: String = "",
) {
    /** The titles on the card: the first three with a picture (a list whose titles have none still shows its first). */
    val coverTitles = titles.asSequence().filter { it.poster != null }.take(3).toList()
        .let { if (it.isEmpty() && source != ListSource.NOTIFY) titles.take(1) else it }
    val isList get() = view == 0 && dashed == 0
}

/** A source's group: its heading ("Watchlists · 2 Lists") and what the Index shows for it. */
internal class ListGroup(val source: ListSource, val name: String, val counted: String, val entries: List<ListEntry>,
                         val indexCount: String, val news: Boolean, val single: Boolean = false)

/** The Index's rows: each source, and under those [open] their lists. The same on My Lists and on an opened list's page. */
internal fun SideIndex<ListSource, ListEntry>.fill(groups: List<ListGroup>, open: (ListGroup) -> Boolean) {
    clear()
    for (g in groups) {
        addRow(g.source, null, glyphFor(g.source), g.name, g.indexCount, g.news, sub = false, tag = "src:${g.source}")
        if (!g.single && open(g)) for (e in g.entries) if (e.isList)
            addRow(g.source, e, 0, if (g.source == ListSource.PINNED) e.name else e.short, e.titles.size.toString(), e.news > 0,
                sub = true, tag = "sub:${g.source}:${e.id}")
    }
    built()
}

internal class MyListsView(private val s: Screen, val host: Host, topPx: Int, height: Int) : FrameLayout(s) {
    /** [Host]'s actions show their menus on the screen that asks ([on]): this one, or an opened list's page. */
    interface Host {
        fun openTitle(t: ListTitle, on: Screen)
        fun titleMenu(t: ListTitle, list: ListEntry?, on: Screen) // [list]: the opened list the poster is in (its Remove comes first)
        fun listMenu(e: ListEntry, on: Screen)
        fun pagesChip(e: ListEntry): String? // "On Home", "On 2 Pages"
        fun toNav()
        fun opened(e: ListEntry): ListEntry? // its news seen: the entry without them (null: nothing changed)
        fun say(words: String) // a toast
        fun dress(card: MediaCardView, t: ListTitle, again: Boolean) // a saved episode's chip, progress and spoiler blur
        fun blurs(t: ListTitle): Boolean // a cover slice that would spoil (Settings › Blur Thumbnails)
        fun metaOf(t: ListTitle): Meta // what an opened list's hero and poster show of it
        fun refresh() // back on an opened list from a title's page or the player
        fun notifyChanged()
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

    // ---------- state ----------
    private var groups = emptyList<ListGroup>()
    private val byId = mutableMapOf<String, ListEntry>()
    /** The opened list's page over this one, told of every change. */
    var page: OpenedListActivity? = null
    private var catFilter = 0 // All Lists, With Updates
    private var catSort = 0 // Default, Recently Updated, Name, Most Titles
    private var expanded: ListSource? = null // the source the viewer opened in the Index with OK
    private var lastContent: String? = null // the card the remote last rested on (Down from the bar returns there)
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
    private var scrollAnim: ValueAnimator? = null
    private var loadedAtY = Int.MIN_VALUE // where [loadNear] last looked: it looks again every 100 px of scrolling

    /** A focusable row of the content; [loaded]: its pictures are in ([loadNear]). */
    private class NavRow(val views: List<View>, val top: () -> Int, val source: ListSource?) { var loaded = false }

    init {
        clipChildren = false
        // The content spans the page; the rail, the scrim and the Index are layers over its left part, so the Index opens
        // over the content (owner note 9) and nothing reflows: they only fade, and the Index slides 24 px.
        addView(scroll, LayoutParams(-1, -1))
        side.addTo(this)
        side.onRowFocus = { r, has -> if (has) indexFocused(r) }
        column.setPadding(cx, top0, screenW - cr, u(48))
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> if (abs(y - loadedAtY) >= u(100)) loadNear() }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); viewTreeObserver.addOnGlobalFocusChangeListener(focusWatch) }
    override fun onDetachedFromWindow() { viewTreeObserver.removeOnGlobalFocusChangeListener(focusWatch); super.onDetachedFromWindow() }

    // ---------- the rail and the Index opening over the content ----------

    /** The source's glyph, the same in the rail and in its Index row. */


    // ---------- data ----------

    /**
     * The library could not load: the screen's error card ([Screen.failed]) heads the catalogue above Filter, and what
     * might be untrue without the library (the empty cards, "Nothing Here Yet") waits. Null once it has loaded.
     */
    var notice: ViewGroup? = null
        set(v) {
            if (v === field) return
            val had = field?.hasFocus() == true
            field = v
            v?.getChildAt(1)?.tag = RETRY
            update(groups, force = true)
            if (had && v == null) enter()
        }

    /** The card's Try Again, while it is on screen (an opened list is drawn without the card). */
    private fun retry() = notice?.getChildAt(1)?.takeIf { it.isAttachedToWindow }

    /** What the page shows, as one string: an update that would draw the same page is skipped (review-a SHOULD 1). */
    private var shownSig: String? = null
    private val chips = HashMap<String, String?>() // "On 2 Pages", per list, read once per update

    private fun chip(e: ListEntry): String? = if (chips.containsKey(e.id)) chips[e.id] else host.pagesChip(e).also { chips[e.id] = it }

    private fun signature(next: List<ListGroup>) = buildString {
        for (g in next) {
            append(g.source).append(g.counted).append(g.indexCount).append(g.news)
            for (e in g.entries) {
                append('|').append(e.id).append(e.name).append(e.line1).append(e.line2).append(e.meta).append(e.news).append(e.updatedAt).append(chip(e))
                for (t in e.titles) append(',').append(t.key).append(t.name).append(t.tag).append(t.line2).append(t.poster)
            }
        }
    }

    fun update(next: List<ListGroup>, force: Boolean = false) {
        chips.clear()
        val sig = signature(next)
        if (!force && sig == shownSig) return land()
        shownSig = sig
        val focusKey = (findFocus()?.tag as? String)
        val inIndex = findFocus()?.let { side.inside(it) } == true
        // Where the remote was (row, place in it): a card or poster that is gone hands the focus to its neighbour.
        val wasRow = findFocus()?.let { f -> navRows.indexOfFirst { r -> r.views.any { it === f } } } ?: -1
        val wasAt = if (wasRow >= 0) navRows[wasRow].views.indexOf(findFocus()) else -1
        groups = next
        byId.clear()
        next.forEach { g -> g.entries.forEach { byId.putIfAbsent(it.id, it) } }
        buildIndex()
        buildCatalogue()
        if (inIndex) side.prepareOpen()
        if (focusKey != null) (findViewWithTag<View>(focusKey) ?: if (inIndex) indexRows.firstOrNull()?.view
            else navRows.getOrNull(minOf(wasRow, navRows.lastIndex))?.views?.let { it.getOrNull(minOf(wasAt, it.lastIndex)) }
                ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus()
        markIndex()
        land()
        page?.refresh()
    }

    /** Back from an opened list: the remote on its card, on screen. */
    fun land() {
        val card = OpenedListActivity.landing?.let { column.findViewWithTag<View>(it) } ?: return
        OpenedListActivity.landing = null
        card.requestFocus()
        markIndex()
        // As when the remote goes there: the page stays put while the row and its heading are in sight. A new catalogue has no layout yet.
        afterLayout { if (card.isAttachedToWindow) keepRowVisible(navRows.indexOfFirst { card in it.views }) }
    }

    fun entry(id: String) = byId[id]

    // Keep the saved pin order and the original entries for settings. Only project visible cards here.
    fun shownGroups(filter: Int = catFilter): List<ListGroup> {
        val pins = groups.firstOrNull { it.source == ListSource.PINNED }?.entries.orEmpty().map { it.id }.toSet()
        return groups.mapNotNull { g ->
            val pinned = g.source == ListSource.PINNED
            val visible = sorted(g.entries.filter { e ->
                (if (pinned) e.titles.isNotEmpty() else e.id !in pins) && (filter == 0 || e.news > 0) &&
                    !(notice != null && e.inert && e.source != ListSource.LETTERBOXD)
            })
            if (visible.isEmpty()) return@mapNotNull null
            val count = visible.count { it.isList }
            val views = g.source == ListSource.NOTIFY
            val label = when {
                views && visible.any { it.view != 0 } -> s.resources.getQuantityString(R.plurals.mylists_views, visible.size, visible.size)
                count == 0 -> ""
                else -> s.resources.getQuantityString(R.plurals.watchlist_count, count, count)
            }
            val index = if (g.indexCount.isEmpty() || views) g.indexCount else visible.sumOf { it.titles.size }.toString()
            ListGroup(g.source, g.name, label, visible, index, visible.any { it.news > 0 }, g.single)
        }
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
        val shown = shownGroups()
        side.buildRail(shown.map { SideIndex.Icon(it.source, glyphFor(it.source), it.news) })
        side.fill(shown) { expanded == it.source }
        focused?.let { tag -> side.col.findViewWithTag<View>(tag)?.requestFocus() }
    }

    fun sourceOf(e: ListEntry) = groups.firstOrNull { g -> g.entries.any { it.id == e.id } }?.source ?: e.source

    /** The soft pill on the row you are in: the card's list (its source while closed). */
    private fun markIndex() {
        val f = findFocus()
        val inContent = f != null && side.inside(f, column) && f !in pills
        val here: ListEntry? = (f?.tag as? String)?.takeIf { inContent && it.startsWith("card:") }?.let { byId[it.removePrefix("card:")] }
        for (i in 0 until indexRows.size) {
            val r = indexRows[i]
            r.soft = when {
                !inContent -> false
                here == null -> false
                r.entry != null -> r.entry.id == here.id
                else -> sourceOf(here) == r.group && indexRows.none { it.entry?.id == here.id }
            }
            side.style(r)
        }
        // The rail lights the same place: the focused card's source; nothing from the bar or Nav.
        side.light(here?.let(::sourceOf))
    }

    private fun indexFocused(r: SideIndex.Row<ListSource, ListEntry>) {
        side.keepVisible(r.view)
        // The page follows: a source to its group's heading, a list to its card.
        val first = r.entry == null && indexRows.firstOrNull() === r // the first group: the page's top, bar and all
        val target = if (r.entry != null) column.findViewWithTag<View>("card:${r.entry.id}")
            else column.findViewWithTag<View>("head:${r.group}")
        if (first) scrollToY(0) else target?.let { scrollToView(it, heading = r.entry == null) }
    }

    // ---------- the catalogue ----------

    private fun buildCatalogue() {
        unloadCatalogue()
        column.removeAllViews()
        navRows.clear()
        val shownGroupsUnfiltered = shownGroups(filter = 0)
        val total = shownGroupsUnfiltered.sumOf { g -> g.entries.count { it.isList } }
        val updates = shownGroupsUnfiltered.sumOf { g -> g.entries.count { it.isList && it.news > 0 } }
        val summary = if (total == 0) SpannableStringBuilder(if (notice == null) s.getString(R.string.mylists_nothing_here) else "")
            else SpannableStringBuilder(s.resources.getQuantityString(R.plurals.watchlist_count, total, total)).apply {
                if (updates > 0) {
                    append(DOT)
                    val at = length
                    append(s.resources.getQuantityString(R.plurals.mylists_with_updates, updates, updates))
                    setSpan(ForegroundColorSpan(HomeStyle.LIST_RED), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        val defaults = s.getString(R.string.mylists_default)
        notice?.let { column.addView(it, LinearLayout.LayoutParams(-2, -2)) }
        bar(listOf(
            Triple(s.getString(R.string.mylists_filter), s.getString(if (catFilter == 0) R.string.mylists_all_lists else R.string.mylists_with_updates_option), catFilter != 0),
            Triple(s.getString(R.string.list_sort), sortNames()[catSort].takeIf { catSort != 0 } ?: defaults, catSort != 0),
        ), summary)
        var firstGroup = true
        val shown = if (catFilter == 0) shownGroupsUnfiltered else shownGroups()
        // With Updates and nothing new: the empty card says so, rather than a blank page under the pills.
        if (catFilter != 0 && shown.isEmpty()) {
            val c = card(ListEntry("empty:updates", ListSource.NOTIFY, s.getString(R.string.mylists_no_matches), "", emptyList(), "", "", "",
                dashed = R.drawable.ic_bell, inert = true))
            column.addView(c, LinearLayout.LayoutParams(cardW, -2).apply { topMargin = u(48) })
            navRows += NavRow(listOf(c.getChildAt(0)), { c.top }, null)
        }
        for (g in shown) {
            val heading = heading(g.name, g.counted, g.source)
            column.addView(heading, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (firstGroup) u(48) else u(64) })
            firstGroup = false
            val entries = g.entries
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

    /**
     * A list card (imp1): a cover of its titles' posters, one to three, never an empty side (one title fills it with its
     * horizontal picture), then its name and two lines. A list with no titles is one dashed card. Focus: the white border.
     */
    private fun card(e: ListEntry): LinearLayout {
        val cover = FrameLayout(s).apply {
            tag = "card:${e.id}"
            isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            clipChildren = false
            val r = u(16).toFloat()
            val plain = e.dashed != 0 || e.titles.isEmpty() // the dashed card: an action, an empty state or an empty list
            background = GradientDrawable().apply {
                setColor(if (plain) Screen.BASE else Screen.CARD_PLACEHOLDER); cornerRadius = r
                if (plain) setStroke(u(3), Screen.TEXT_3, u(10).toFloat(), u(6).toFloat())
            }
            val icon = if (e.source == ListSource.NOTIFY && e.coverTitles.isEmpty()) R.drawable.ic_bell
                else if (plain && e.dashed == 0) glyphFor(e.source) else e.dashed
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
                for (i in 0 until e.coverTitles.size.coerceIn(1, 3)) slices.addView(ImageView(s).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(if (i == 1) 0xFF332D29.toInt() else Screen.CARD_PLACEHOLDER)
                }, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = u(2) })
                slices.tag = e // its titles, for [loadNear]
                addView(slices, LayoutParams(-1, -1))
                if (e.coverTitles.size == 1) addView(onPicture(e, slices.outlineProvider), LayoutParams(-1, cardH * 7 / 10, Gravity.BOTTOM))
                if (e.news > 0) addView(text(e.news.toString(), 24, 700, HomeStyle.WHITE).apply {
                    gravity = Gravity.CENTER; minWidth = u(40)
                    background = pill(HomeStyle.LIST_RED).apply { setStroke(u(2), 0x66000000) }
                    setPadding(u(10), 0, u(10), 0)
                }, LayoutParams(-2, u(40), Gravity.TOP or Gravity.END).apply { topMargin = u(10); marginEnd = u(12) })
            }
            // The page label: on a card with pictures, and on an empty list's.
            if (icon == 0 || e.dashed == 0 && e.source != ListSource.NOTIFY) chip(e)?.let { chip ->
                addView(text(chip, 22, 700, Screen.TEXT).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = u(8).toFloat() }
                    setPadding(u(12), 0, u(12), 0)
                }, LayoutParams(-2, u(36), Gravity.BOTTOM or Gravity.START).apply { leftMargin = u(12); bottomMargin = u(12) })
            }
            val ring = HomeStyle.ring(s, 8f)
            val out = HomeStyle.ringOut(s)
            addView(ring, LayoutParams(-1, -1).apply { setMargins(-out, -out, -out, -out) })
            setOnFocusChangeListener { v, has ->
                if (plain) (v.background as GradientDrawable).setStroke(
                    if (has) 0 else u(3), Screen.TEXT_3, u(10).toFloat(), u(6).toFloat())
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
            if (e.line2.isNotEmpty()) addView(text(e.line2, 25, 400, Screen.TEXT_2).apply { if (!large && e.dashed == 0) setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = u(2) })
        }
    }

    // ---------- opening a list ----------

    /** [e]'s own page; Notify Me's Ready Now and Waiting cards open Notify Me with that one showing. */
    private fun openList(e: ListEntry) {
        val list = if (e.view == 0) e else groups.flatMap { it.entries }.firstOrNull { it.source == ListSource.NOTIFY && it.isList } ?: return
        OpenedListActivity.from = this
        NotifyMe.turning = true
        s.startActivity(android.content.Intent(s, OpenedListActivity::class.java).putExtra(OpenedListActivity.LIST, list.id)
            .putExtra(OpenedListActivity.CARD, "card:${e.id}").putExtra(OpenedListActivity.VIEW, e.view)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)) // a second OK before it shows opens nothing more
    }

    /** [e] is on screen, its "New" seen: the dot and the card's count go, its tags stay while it is open. */
    fun seen(e: ListEntry): ListEntry {
        val seen = host.opened(e) ?: return e
        byId[seen.id] = seen
        groups = groups.map { g ->
            if (g.entries.none { it.id == seen.id }) g else g.entries.map { if (it.id == seen.id) seen else it }.let { es ->
                ListGroup(g.source, g.name, g.counted, es, g.indexCount, es.any { it.news > 0 }, g.single)
            }
        }
        return seen
    }

    // ---------- shared pieces ----------

    /** The pill bar: Filter and Sort, with the summary at the right. */
    private fun bar(items: List<Triple<String, String, Boolean>>, right: CharSequence) {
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
                    setCompoundDrawablesRelative(null, null, chevron(if (lit) HomeStyle.BLACK else Screen.TEXT_2), null)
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
        row.addView(text(right, 28, 600, Screen.TEXT).apply { setSingleLine(); gravity = Gravity.END or Gravity.CENTER_VERTICAL },
            LinearLayout.LayoutParams(-2, u(56)))
        column.addView(row, LinearLayout.LayoutParams(-1, u(56)).apply { if (column.childCount > 0) topMargin = u(33) })
    }

    private fun contentFocused(v: View) {
        lastContent = v.tag as? String
        val row = navRows.indexOfFirst { r -> r.views.any { it === v } }
        if (row >= 0) {
            if (v.isLaidOut) keepRowVisible(row)
            else afterLayout { if (v.isFocused) keepRowVisible(row) } // just drawn again: before its layout every row reads as the top one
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
        val bottom = r.views.maxOf { v -> var y = 0; var at: View? = v; while (at != null && at !== column) { y += at.top; at = at.parent as? View }; y + v.height } + u(144)
        val y = scroll.scrollY
        when {
            first -> scrollToY(0)
            top - u(24) < y + top0 -> scrollToY(top - top0)
            bottom > y + viewH -> scrollToY(top - top0)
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
     * Card covers load as they come near the screen (a screen above, two below) and let go of their
     * pictures three screens away, never all at once. Runs every 100 px of scrolling, with index loops (no iterators).
     */
    private fun loadNear(force: Boolean = false) {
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
                val strip = (v as? FrameLayout)?.getChildAt(0) as? LinearLayout ?: continue
                val e = strip.tag as? ListEntry ?: continue
                for (k in 0 until strip.childCount) {
                    val slice = strip.getChildAt(k) as ImageView
                    val t = e.coverTitles.getOrNull(k)
                    if (near && t != null && e.coverTitles.size == 1) { loadOne(v, slice, t); continue }
                    if (!near || t?.poster == null) { clear(v, slice); continue }
                    Images.load(t.plainCover ?: t.poster, slice, cardW / 2, orElse = if (t.plainCover != null) t.poster else t.posterFallback, look = if (host.blurs(t)) Images.blurred else null, tagByVariant = true)
                }
            }
        }
    }

    /** Lets a card's picture go, an answer still on its way included. */
    private fun clear(card: View, picture: ImageView) {
        picture.tag = null
        picture.setImageDrawable(null)
        card.findViewWithTag<FrameLayout>(ON_PICTURE)?.let {
            it.visibility = View.INVISIBLE
            it.getChildAt(0).visibility = View.VISIBLE // the name, until the art is in again
            (it.getChildAt(1) as ImageView).run { tag = null; setImageDrawable(null); visibility = View.GONE }
        }
    }

    /** What lies over a lone title's horizontal picture: a shade and, bottom left, its title art or else its name. */
    private fun onPicture(e: ListEntry, corners: android.view.ViewOutlineProvider) = FrameLayout(s).apply {
        tag = ON_PICTURE
        visibility = View.INVISIBLE // until that picture is in; a poster carries its own title
        outlineProvider = corners
        clipToOutline = true
        background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x66000000, 0))
        val foot = if (chip(e) != null) u(12 + 36 + 10) else u(14) // above the "On My Lists" label
        addView(text(e.coverTitles[0].name, 29, 700, HomeStyle.WHITE).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END },
            LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START).apply { leftMargin = u(14); rightMargin = u(14); bottomMargin = foot })
        addView(ImageView(s).apply { scaleType = ImageView.ScaleType.FIT_START; visibility = View.GONE },
            LayoutParams(u(200), u(56), Gravity.BOTTOM or Gravity.START).apply { leftMargin = u(14); bottomMargin = foot })
    }

    /**
     * One title fills the card: its horizontal picture with its title art, else its poster cropped to the card's width and
     * framed toward the top. Both are decoded at the card's width.
     */
    private fun loadOne(card: View, picture: ImageView, t: ListTitle) {
        val over = card.findViewWithTag<FrameLayout>(ON_PICTURE) ?: return
        val look = if (host.blurs(t)) Images.blurred else null
        fun poster() {
            over.visibility = View.INVISIBLE
            picture.scaleType = ImageView.ScaleType.MATRIX
            Images.load(t.plainCover ?: t.poster, picture, cardW, orElse = if (t.plainCover != null) t.poster else t.posterFallback,
                look = look, tagByVariant = true, failed = { over.visibility = View.VISIBLE }) { // no picture at all: its name
                val d = picture.drawable ?: return@load
                val scale = maxOf(cardW.toFloat() / d.intrinsicWidth, cardH.toFloat() / d.intrinsicHeight)
                picture.imageMatrix = android.graphics.Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((cardW - d.intrinsicWidth * scale) / 2, (cardH - d.intrinsicHeight * scale) * 0.08f)
                }
            }
        }
        val wide = landscape(t) ?: return poster()
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        Images.load(wide, picture, cardW, look = look, wide = true, tagByVariant = true, failed = ::poster) {
            over.visibility = View.VISIBLE
            val name = over.getChildAt(0)
            val art = over.getChildAt(1) as ImageView
            val logo = (t.payload as? Meta)?.logo ?: Images.logoFor(t.key)
            Images.load(logo, art, cardW, look = Images.trimmedLogo, tagByVariant = true) {
                val b = (art.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return@load
                if (Images.darkLogo(b)) return@load // unreadable on the shade: the name stays
                var (w, h) = logoSizePx(b.width, b.height, cardH / 190f) // at most 34 dp tall on this card
                if (w > cardW / 2) { h = h * (cardW / 2) / w; w = cardW / 2 } // and half as wide
                art.layoutParams = art.layoutParams.apply { width = w; height = h.coerceAtLeast(1) }
                art.visibility = View.VISIBLE
                name.visibility = View.INVISIBLE
            }
        }
    }

    private fun unloadCatalogue() {
        for (i in 0 until navRows.size) if (navRows[i].loaded) { navRows[i].loaded = false; loadedAtY = Int.MIN_VALUE
            for (v in navRows[i].views) ((v as? FrameLayout)?.getChildAt(0) as? LinearLayout)?.let { strip ->
                for (k in 0 until strip.childCount) clear(v, strip.getChildAt(k) as ImageView)
            }
        }
    }

    // ---------- keys ----------

    /** Every key while the remote is on this page; [navFocused]: the top bar has it (Down comes back here). */
    fun key(event: KeyEvent, navFocused: Boolean): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        OpenedListActivity.landing = null // the remote goes its own way from here
        if (navFocused) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && down) { enter(); return true }
            return false
        }
        val f = findFocus() ?: return false
        val ok = event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER
        if (ok) {
            if (f === retry()) return false // an ordinary button: Android presses it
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

    /** Down from the top bar: Try Again while the card is up, else the bar's pill you left (then Down again, the card you left). */
    fun enter() { (retry() ?: pills.getOrNull(lastPill) ?: pills.firstOrNull() ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus() }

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
        val retry = retry()
        if (f === retry) {
            when {
                dx < 0 -> toIndex()
                dy < 0 -> host.toNav()
                dy > 0 -> pills.getOrNull(lastPill)?.requestFocus()
            }
            return true
        }
        val p = pills.indexOf(f)
        if (p >= 0) {
            when {
                dx < 0 -> if (p == 0) toIndex() else pills[p - 1].requestFocus()
                dx > 0 -> pills.getOrNull(p + 1)?.requestFocus()
                dy < 0 -> if (retry != null) retry.requestFocus() else host.toNav()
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
            dy > 0 -> navRows.getOrNull(r + 1)?.let { nearest(it, f).requestFocus() }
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
        val entry = tag?.takeIf { it.startsWith("card:") }?.removePrefix("card:")
        val row = indexRows.firstOrNull { it.entry?.id == entry && entry != null }
            ?: entry?.let(byId::get)?.let { e -> indexRows.firstOrNull { it.entry == null && it.group == sourceOf(e) } }
            ?: navRows.firstOrNull { r -> r.views.any { it === f } }?.source?.let { s -> indexRows.firstOrNull { it.entry == null && it.group == s } }
            ?: indexRows.firstOrNull()
        row?.view?.requestFocus()
    }

    /** Right from the Index: a source to its group's first card, a list to its card. */
    private fun into(r: SideIndex.Row<ListSource, ListEntry>) {
        val target = if (r.entry != null) column.findViewWithTag<View>("card:${r.entry.id}")
            else navRows.firstOrNull { it.source == r.group }?.views?.firstOrNull()
        target?.requestFocus()
    }

    private fun click(f: View) {
        val r = indexRows.firstOrNull { it.view === f }
        if (r != null) {
            val g = shownGroups().firstOrNull { it.source == r.group }
            when {
                r.entry != null -> openList(r.entry)
                g?.single == true -> g.entries.firstOrNull { it.isList }?.let(::openList)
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
                    else -> openList(e)
                }
            }
        }
    }

    private fun hold(f: View) {
        (f.tag as? String)?.takeIf { it.startsWith("card:") }?.let { byId[it.removePrefix("card:")] }?.takeIf { it.isList || it.view != 0 }
            ?.let { host.listMenu(it, s) }
    }

    private fun back(f: View) {
        if (side.inside(f)) { // the open Index closes, back on the card or pill Left came from
            (leftFrom?.let { column.findViewWithTag<View>(it) } ?: pills.getOrNull(lastPill) ?: navRows.firstOrNull()?.views?.firstOrNull())?.requestFocus()
            return
        }
        lastContent = (f.tag as? String)?.takeIf { side.inside(f, column) && f !in pills && f !== retry() } ?: lastContent
        host.toNav()
        scrollToY(0)
        markIndex()
    }

    private fun pillClicked(p: Int) {
        if (p == 0) s.choose(s.getString(R.string.mylists_filter), listOf(s.getString(R.string.mylists_all_lists), s.getString(R.string.mylists_with_updates_option)),
            checked = catFilter) { catFilter = it; update(groups, force = true); pills.getOrNull(0)?.requestFocus() }
        else s.choose(s.getString(R.string.mylists_sort_groups), sortNames(), checked = catSort) { catSort = it; update(groups, force = true); pills.getOrNull(1)?.requestFocus() }
    }

    /** Opens [id] (a Notify Me view or a list) from outside, e.g. a menu's Open. */
    fun open(id: String) { byId[id]?.let(::openList) }

    /** Saved episodes' ticks came: the cover slices that blur, and the opened list's posters. */
    fun redress() {
        for (i in 0 until navRows.size) navRows[i].loaded = false
        loadNear(force = true)
        page?.redress()
    }

    fun leaving() {
        if (OpenedListActivity.from === this) OpenedListActivity.from = null
        scrollAnim?.cancel()
        side.cancel()
        unloadCatalogue()
    }

    // ---------- small helpers ----------



    /** Inter at the mock's [size] (px at 1920), ×1.3 at Large Text. */
    private fun text(value: CharSequence, size: Number, weight: Int, color: Int) =
        s.text("", 14f, bold = weight >= 600, color = color).apply {
        val px = t(size)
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
        private const val ON_PICTURE = "title-on-picture" // the title art and its shade, over one picture
        const val DOT = " · "
        private const val RETRY = "retry" // Try Again's tag: a redraw puts the remote back on it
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
