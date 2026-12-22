package dev.alder

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.IdentityHashMap

/**
 * One list opened from My Lists, in the Letterboxd list's layout: the focused title's hero with the shared cast row, Filter
 * over Sort beside it, nine posters a row. My Lists stays the only owner of its lists: this page reads them from the
 * [MyListsView] that opened it, is told when they change ([refresh]) and hands every action back to its host. Without that
 * page (the app's process was gone) it closes, onto My Lists.
 */
class OpenedListActivity : ExploreScreen() {
    override val letterboxdList = true
    override val ownTitles = true
    private val lists get() = from
    private var id = "" // the list on screen; the Index can switch it
    private var card: String? = null // My Lists' card it was opened from: Back goes there
    private var entry: ListEntry? = null
    private var showing = 0 // Notify Me's Showing tile: All, Ready Now, Waiting
    private var sort = 0
    private var filter = 0
    private var titles = emptyList<ListTitle>()
    private val titleOf = IdentityHashMap<Meta, ListTitle>()
    @Volatile private var chunk = emptyList<Meta>() // the next posters, made on the main thread for [page]
    private var given = 0 // how many of [titles] have been handed to the grid
    private var kept: String? = null // the title the remote is on, or was on before a pill or the Index: a change keeps it
    private var drawing = false // the grid on screen is about to be replaced
    private var entering = false // the new grid's title takes the remote, wherever that is now
    private lateinit var filterPill: Pill
    private lateinit var position: TextView // "1 of 87", at the heading's end
    private lateinit var side: SideIndex<ListSource, ListEntry>
    private var expanded: ListSource? = null
    private var leftFrom: View? = null
    private var pendingFlip: ListEntry? = null
    private val flip = Runnable { pendingFlip?.let { open(it) } }
    private val notify get() = entry?.source == ListSource.NOTIFY
    override val captionRoom get() = if (entry?.seasons == true) dp(CAPTION_ROOM) else 0

    // ---------- the page ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fun saved(key: String) = savedInstanceState?.getString(key) ?: intent.getStringExtra(key)
        id = saved(LIST).orEmpty()
        card = saved(CARD)
        showing = savedInstanceState?.getInt(VIEW) ?: intent.getIntExtra(VIEW, 0)
        sort = savedInstanceState?.getInt(SORT) ?: 0
        filter = savedInstanceState?.getInt(FILTER) ?: 0
        val view = lists
        val e = view?.entry(id)
        if (authKey == null || e == null) return finish()
        view.page = this
        entry = view.seen(e)
        wide = true
        val root = FrameLayout(this).apply { setBackgroundColor(HomeStyle.BLACK) }
        filterPill = sortPill(getString(R.string.mylists_filter))
        val hero = listHero(root, e.name, sortUp = filterPill.view, upper = filterPill.view) { pickSort() } as FrameLayout
        filterPill.view.apply {
            gravity = Gravity.CENTER
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            setOnFocusChangeListener { _, _ -> stylePill(filterPill, chosen = filter != 0, edge = false) }
            setOnClickListener { pickFilter() }
            setOnKeyListener { _, code, event -> // as Search's Filters: Down is Sort, Up and Right stay
                if (code == KeyEvent.KEYCODE_DPAD_DOWN && event.action == KeyEvent.ACTION_DOWN) sortButton.view.requestFocus()
                code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_RIGHT
            }
        }
        for (p in listOf(filterPill, sortButton)) p.view.setOnLongClickListener { lists?.host?.listMenu(entry!!, this) ?: finish(); true }
        heroButton = sortButton.view
        // The heading: the list's name, what it holds, and the focused title's place at the end.
        ((count.parent as View).layoutParams as FrameLayout.LayoutParams).marginEnd = dp(SearchLayout.SIDE + POSITION_W)
        position = text("", SORT_SP, color = HomeStyle.PLOT).apply { setSingleLine(); includeFontPadding = false }
        hero.addView(position, FrameLayout.LayoutParams(-2, dp(24), Gravity.END).apply { marginEnd = dp(SearchLayout.SIDE); topMargin = dp(17) })
        listGrid(root)
        addResultsRail(root)
        side = SideIndex(this, resources.displayMetrics.widthPixels * 142 / 1920, resources.displayMetrics.heightPixels) // where My Lists has it
        side.addTo(root)
        side.rail.visibility = View.GONE // the posters start where the rail would be
        side.onRowFocus = ::indexFocused
        window.setBackgroundDrawable(ColorDrawable(HomeStyle.BLACK))
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            side.setOpen(now != null && side.inside(now))
            listFocusMoved(now)
            place(now)
        }
        entering = true
        draw()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(LIST, id)
        outState.putString(CARD, card)
        outState.putInt(VIEW, showing)
        outState.putInt(SORT, sort)
        outState.putInt(FILTER, filter)
    }

    /** Back from a title's page or the player: what it changed there. My Lists itself is still behind this page. */
    override fun onRestart() {
        super.onRestart()
        lists?.host?.refresh() ?: finish()
    }

    override fun notifyChanged() { lists?.host?.notifyChanged() }

    override fun onDestroy() {
        main.removeCallbacks(flip)
        if (::side.isInitialized) side.cancel()
        lists?.let { if (it.page === this) it.page = null }
        super.onDestroy()
    }

    override fun finish() {
        landing = card
        if (resumedNow && from != null) NotifyMe.turning = true
        super.finish()
    }

    // ---------- the list ----------

    /** My Lists drew itself again: the same titles keep the page as it is, others are drawn with the remote on the same one. */
    internal fun refresh() {
        val e = lists?.entry(id) ?: return finish()
        val next = shownTitles(e)
        val same = signature(e, next) == signature(entry!!, titles)
        entry = e
        window.decorView.findFocus()?.takeIf { side.inside(it) }?.tag?.let { tag -> // the open Index shows the lists as they are now too
            buildIndex()
            (side.col.findViewWithTag<View>(tag) ?: side.rows.firstOrNull()?.view)?.requestFocus()
        }
        if (same) {
            val byKey = next.associateBy { it.key }
            for (meta in titleOf.keys.toList()) byKey[titleOf.getValue(meta).key]?.let { titleOf[meta] = it }
            titles = next
            heading()
            return
        }
        val at = next.indexOfFirst { it.key == kept }.takeIf { it >= 0 } ?: titles.indexOfFirst { it.key == kept }.coerceAtLeast(0)
        draw(if (window.decorView.findFocus()?.tag == TILE) -1 else at)
    }

    /** A watchlist renamed from this page is the same list. */
    internal fun renamed(to: String) {
        id = to
        card = "card:$to"
    }

    /** Saved episodes' watched ticks came: their corners, bars and blur again. */
    internal fun redress() {
        val host = lists?.host ?: return
        cards { c, t -> host.dress(c, t, true) }
    }

    private fun cards(each: (MediaCardView, ListTitle) -> Unit) {
        for (i in 0 until results.childCount) (results.getChildAt(i) as? ViewGroup)?.let { row ->
            for (j in 0 until row.childCount) (row.getChildAt(j) as? MediaCardView)?.let { c -> titleOf[c.tag as? Meta]?.let { each(c, it) } }
        }
    }

    private fun signature(e: ListEntry, titles: List<ListTitle>) = buildString {
        append(e.id).append(e.name).append(e.titles.size).append(e.titles.count { it.ready })
        for (t in titles) append('|').append(t.key).append(t.name).append(t.tag).append(t.line2).append(t.poster).append(t.year)
    }

    private fun shownTitles(e: ListEntry): List<ListTitle> {
        var shown = e.titles
        if (e.source == ListSource.NOTIFY) shown = when (showing) { 1 -> shown.filter { it.ready }; 2 -> shown.filter { it.waiting }; else -> shown }
        shown = when (filter) {
            1 -> shown.filter { if (e.seasons) !it.partial else it.type == "movie" }
            2 -> shown.filter { if (e.seasons) it.partial else it.type != "movie" }
            else -> shown
        }
        return when (sorts(e)[sort]) {
            R.string.list_sort_name -> shown.sortedBy { it.name.lowercase() }
            R.string.mylists_year -> shown.sortedByDescending { it.year?.take(4)?.toIntOrNull() ?: 0 }
            R.string.mylists_date_added -> if (e.source == ListSource.NOTIFY) shown.sortedByDescending { it.added } else shown
            else -> shown
        }
    }

    private fun sorts(e: ListEntry) = if (e.source == ListSource.NOTIFY) listOf(R.string.mylists_ready_first, R.string.mylists_date_added, R.string.list_sort_name)
        else listOf(R.string.mylists_date_added, R.string.list_sort_name, R.string.mylists_year)

    private fun filters(e: ListEntry) = if (e.seasons) listOf(R.string.filter_all, R.string.mylists_whole_seasons, R.string.mylists_some_episodes)
        else listOf(R.string.filter_all, R.string.tab_movies, R.string.tab_shows)

    private fun heading() {
        val e = entry!!
        listName.text = e.name
        countAfterName(e.meta)
    }

    /**
     * The list's posters again; [at] is the title that takes the remote, or that it goes back to from a pill or the Index
     * (null: the first), or -1 for Notify Me's Showing tile.
     */
    private fun draw(at: Int? = null) {
        val e = entry!!
        val focused = window.decorView.findFocus()
        val takes = entering || focused == null || side.inside(focused, results)
        titles = shownTitles(e)
        heading()
        fitSortLabelled(getString(sorts(e)[sort]))
        fitSort(getString(filters(e)[filter]), filterPill)
        stylePill(filterPill, chosen = filter != 0, edge = false)
        val empty = e.titles.isEmpty()
        filterPill.view.visibility = if (empty || notify) View.INVISIBLE else View.VISIBLE
        sortButton.view.visibility = if (empty) View.INVISIBLE else View.VISIBLE
        titleOf.clear()
        given = 0
        if (titles.isEmpty() && !notify) return nothing(e, takes)
        val tile = if (notify) 1 else 0
        val focus = ((at ?: 0).coerceAtMost(titles.lastIndex) + tile).coerceAtLeast(0)
        nextChunk(maxOf(PAGE, focus + PAGE))
        // Now, not only as the remote moves: the titles can come before the window is there to tell.
        place(focus - tile + 1)
        kept = titles.getOrNull(focus - tile)?.key
        invalidateCatalogue()
        drawing = true
        catalogue(e.name, focus) { _, _ ->
            if (drawing && notify && (focus == 0 || !takes)) chunk.firstOrNull()?.let(::showInfo) // the tile has no hero of its own
            if (drawing && !takes && at != null) cards { c, t -> if (t.key == kept) keep(c) }
            drawing = false
            nextChunk(PAGE)
            main.post { entering = false }
        }
    }

    /** The remote is on a pill or in the Index: the title it goes back to stays the hero's, and its row where it was. */
    private fun keep(c: MediaCardView) {
        lastPoster = c
        showInfo(c.tag as Meta)
        results.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                results.viewTreeObserver.removeOnPreDrawListener(this)
                if (lastPoster === c) resultsScroll.scrollTo(0, ((c.parent as View).top - dp(RING_ROOM)).coerceAtLeast(0))
                return true
            }
        })
    }

    private fun nextChunk(size: Int) {
        val host = lists?.host ?: return
        chunk = titles.subList(given, minOf(titles.size, given + size)).map { t -> host.metaOf(t).also { titleOf[it] = t } }
        given += chunk.size
    }

    internal override fun page(q: ExploreQuery, page: Int) = chunk.let { ExploreCatalogue.Page(emptyList(), titles.size, given >= titles.size, it) }

    /** Nothing to show: the list is empty, or its Filter leaves nothing. */
    private fun nothing(e: ListEntry, takes: Boolean) {
        clearGrid()
        results.removeAllViews()
        clearListHero("")
        drawing = false
        entering = false
        position.text = ""
        val filtered = e.titles.isNotEmpty()
        val words = emptyState(if (filtered) getString(R.string.mylists_no_matches)
            else listOf(getString(R.string.mylists_nothing_in_list), e.emptyLine).filter { it.isNotEmpty() }.joinToString("\n"))
        words.setPadding(dp(2), dp(4), 0, 0)
        results.addView(words)
        if (!filtered) { // its controls are away: the words hold the remote, and the list's menu
            words.isFocusable = true
            if (android.os.Build.VERSION.SDK_INT >= 26) words.defaultFocusHighlightEnabled = false
            words.setOnLongClickListener { lists?.host?.listMenu(entry!!, this) ?: finish(); true }
        }
        if (takes) (if (filtered) filterPill.view else words).requestFocus()
    }

    override fun lookup(facet: String?, restoreTitle: Boolean) {}
    override fun refreshCatalogue() { if (entry != null) draw() }
    override fun holdsFocus(): Boolean {
        val now = window.decorView.findFocus() ?: return false
        return !entering && (now === sortButton.view || now === filterPill.view || side.inside(now))
    }

    /** "1 of 87" for the focused poster, the whole count on the Showing tile; the pills and the Index leave it as it is. */
    private fun place(now: View?) {
        if (now?.tag == TILE) place(0) else titleOf[now?.tag as? Meta]?.let { kept = it.key; place(titles.indexOf(it) + 1) }
    }

    private fun place(at: Int) {
        if (at < 1 || titles.isEmpty()) { position.text = plural(R.plurals.saved_titles, titles.size); return }
        position.text = SpannableStringBuilder(getString(R.string.mylists_position, at, titles.size)).apply {
            val end = at.toString().length
            setSpan(ForegroundColorSpan(HomeStyle.WHITE), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // ---------- Filter and Sort ----------

    /**
     * Sort always says "Sort" here. Search's pill ([fitSort]) drops the word when the order's name leaves no room ("Sort
     * Date Added" misses by a hair at Normal): first the pill's own side padding gives way, then the name is cut.
     */
    private fun fitSortLabelled(name: String) {
        val p = sortButton
        p.view.setPadding(dp(SORT_PAD), 0, dp(SORT_PAD), 0)
        fitSort(name, width = 10_000)
        fitPills(p.view, dp(LIST_BLOCK_W), listOf(p.value), emptyList())
    }

    private fun pickSort() {
        val e = entry!!
        chooseSort(sorts(e).map(::getString), sort) { if (it != sort) { sort = it; draw() } }
    }

    private fun pickFilter() {
        val e = entry!!
        chooseSort(filters(e).map(::getString), filter, title = getString(R.string.mylists_filter), pill = filterPill.view) {
            if (it != filter) { filter = it; draw() }
        }
    }

    // ---------- the posters ----------

    internal override fun firstTile(w: Int, h: Int): Pair<MediaCardView, (Int) -> Unit>? {
        if (!notify) return null
        val card = MediaCardView(this, "", null, null, w, h, home = true)
        val ready = entry!!.titles.count { it.ready }
        val label = getString(listOf(R.string.filter_all, R.string.notify_ready_now, R.string.notify_wait)[showing])
        val look = HomeStyle.dressTile(this, card, getString(R.string.showing), label + MyListsView.DOT + titles.size,
            sub = resources.getQuantityString(R.plurals.notify_ready, ready, ready), topPx = dp(15), mark = false)
        (card.getChildAt(0) as ViewGroup).let { words ->
            for (i in 0 until words.childCount) (words.getChildAt(i) as TextView).asNormal()
            if (ready > 0) (words.getChildAt(2) as TextView).setTextColor(HomeStyle.LIST_RED) // a ready count is red (design rule 5)
        }
        look(0)
        card.tag = TILE
        card.setOnClickListener { showing = (showing + 1) % 3; draw(-1) }
        return card to look
    }

    /** The posters are nine across at Large too, no wider than at Normal: the words on them keep their Normal size, as the hero does. */
    private fun TextView.asNormal() = apply { setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize / grow) }

    /** What My Lists adds to a poster: its actions, a saved season's or episode's chip, the list's tag and Liked Seasons' line. */
    internal override fun dressTitle(card: MediaCardView, meta: Meta) {
        val t = titleOf[meta] ?: return
        val host = lists?.host ?: return
        t.posterFallback?.let { card.posterFallback = it }
        // One thing per corner. Notify Me's tag, and a season's or episode's own progress, use the corner that says "Watched" or
        // "In Theaters Only", and Notify Me's facts say it in full: those marks stay off such a poster.
        if (t.tag != null && !t.tagStart || t.payload is List<*> || (t.payload as? WatchTitle)?.part != null) {
            card.cinemaId = null
            if (card.markWord != null) { card.markWord = null; card.markCinema(null, null) }
        }
        host.dress(card, t, false)
        card.setOnClickListener { titleOf[meta]?.let { lists?.host?.openTitle(it, this) ?: finish() } }
        card.setOnLongClickListener { titleOf[meta]?.let { lists?.host?.titleMenu(it, entry, this) ?: finish() }; true }
        // A status or date: plain words over the corner shade, as Home's posters have them (design rule 2). "New" stays a tag.
        t.tag?.takeUnless { t.tagStart }?.let { card.cornerLines(it, "", normal = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, SMALL, resources.displayMetrics) / grow) }
        t.tag?.takeIf { t.tagStart }?.let { label ->
            card.addView(text(label, 10f, bold = true).apply {
                tag = TAG
                typeface = heavyFace
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.displayMetrics.widthPixels * 21f / 1920) // My Lists' own tag
                setSingleLine()
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { setColor(0xB0000000.toInt()); cornerRadius = dp(4).toFloat() }
                setPadding(dp(6), 0, dp(6), 0)
            }, FrameLayout.LayoutParams(-2, dp(18)).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
            placeTag(card, t)
        }
        if (captionRoom > 0) {
            val band = card.parent as LinearLayout
            val w = card.widthPx
            val x = dp(RING_ROOM / 2) + band.indexOfChild(card) * (w + dp(WIDE_GAP))
            band.setWillNotDraw(false) // a software canvas skips the overlay of a layout that draws nothing itself
            band.overlay.add(text("", 12f, color = TEXT_2).apply {
                text = t.line2
                asNormal()
                includeFontPadding = false
                setSingleLine(); ellipsize = TextUtils.TruncateAt.END
                measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), 0)
                layout(x, card.heightPx + dp(5), x + w, card.heightPx + dp(5) + measuredHeight)
            })
        }
    }

    /** "New" moves to the bottom corner while its poster is marked "Watched" or "In Theaters Only" at the top. */
    private fun placeTag(card: MediaCardView, t: ListTitle) {
        val tag = card.findViewWithTag<View>(TAG) ?: return
        val gravity = if (card.markWord == null) Gravity.TOP or Gravity.START else Gravity.BOTTOM or Gravity.START
        card.footTag = gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM
        val at = tag.layoutParams as FrameLayout.LayoutParams
        if (at.gravity != gravity) { at.gravity = gravity; tag.layoutParams = at }
    }

    override fun verdictsChanged() {
        super.verdictsChanged()
        if (::side.isInitialized) cards(::placeTag)
    }

    /** What the list knows of the title leads its facts: Notify Me's status, a saved season or episodes. */
    override fun titleFacts(meta: Meta): CharSequence? {
        val t = titleOf[meta] ?: return null
        val line = t.line2 ?: return null
        return if (notify) line else SpannableStringBuilder(line).apply {
            listOfNotNull(t.year, meta.genres.firstOrNull()).forEach { append(HomeStyle.SEP).append(it) }
        }
    }

    // ---------- the Index ----------

    private fun buildIndex() {
        val view = lists ?: return
        val here = entry?.let(view::sourceOf)
        side.fill(view.shownGroups()) { expanded == it.source || here == it.source }
        for (r in side.rows) r.view.setOnClickListener { rowClicked(r) }
        markIndex()
    }

    private fun markIndex() {
        val here = entry?.let { lists?.sourceOf(it) }
        val listed = side.rows.any { it.entry?.id == id }
        for (r in side.rows) {
            r.soft = if (r.entry != null) r.entry.id == id else !listed && r.group == here
            side.style(r)
        }
    }

    /** Left from the first posters or a pill: the Index, on this list. */
    private fun toIndex(f: View) {
        if (lists == null) return finish()
        leftFrom = f
        buildIndex()
        side.prepareOpen()
        val row = side.rows.firstOrNull { it.entry?.id == id } ?: side.rows.firstOrNull { it.soft } ?: side.rows.firstOrNull() ?: return
        row.view.requestFocus()
        side.scroll.post { side.keepVisible(row.view) }
    }

    private fun indexFocused(r: SideIndex.Row<ListSource, ListEntry>, has: Boolean) {
        main.removeCallbacks(flip)
        if (!has) return
        side.keepVisible(r.view)
        if (r.entry == null || r.entry.id == id) return
        pendingFlip = r.entry
        main.postDelayed(flip, FLIP_MS) // a held Down loads nothing
    }

    private fun open(e: ListEntry) {
        main.removeCallbacks(flip)
        if (e.id == id) return
        val now = lists?.entry(e.id) ?: return
        id = e.id
        card = "card:$id"
        showing = 0; sort = 0; filter = 0
        entry = lists?.seen(now)
        side.rows.firstOrNull { it.entry?.id == id }?.dot?.visibility = View.GONE
        markIndex()
        draw()
    }

    private fun rowClicked(r: SideIndex.Row<ListSource, ListEntry>) {
        val view = lists ?: return finish()
        val g = view.shownGroups().firstOrNull { it.source == r.group } ?: return
        when {
            r.entry != null -> { open(r.entry); enter() }
            g.single -> {
                val list = g.entries.firstOrNull { it.isList }
                val only = g.entries.firstOrNull()
                if (list != null) { open(list); enter() }
                else only?.action?.invoke() ?: view.host.say(getString(R.string.mylists_nothing_here))
            }
            else -> {
                expanded = if (expanded == r.group) null else r.group
                buildIndex()
                side.rows.firstOrNull { it.entry == null && it.group == r.group }?.view?.requestFocus()
            }
        }
    }

    /** Into the posters from the Index: the first, or the next grid's first once it is here. */
    private fun enter() {
        if (drawing) { entering = true; return }
        val row = results.getChildAt(0)
        ((row as? LinearLayout)?.let { it.getChildAt(if (notify && it.childCount > 1) 1 else 0) } ?: row)?.requestFocus()
    }

    // ---------- keys ----------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (notifyKeys(event)) return true
        val f = window.decorView.findFocus()
        if (event.action == KeyEvent.ACTION_DOWN && f != null && ::side.isInitialized && steer(event, f)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun steer(event: KeyEvent, f: View): Boolean {
        val at = side.rows.indexOfFirst { it.view === f }
        if (at < 0) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) return event.repeatCount > 0 // held on from closing the Index
            if (event.keyCode != KeyEvent.KEYCODE_DPAD_LEFT) return false
            val first = f === sortButton.view || f === filterPill.view || (f.parent as? ViewGroup)?.indexOfChild(f) == 0
            if (first) toIndex(f)
            return first
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> side.rows.getOrNull(at - 1)?.view?.requestFocus()
            KeyEvent.KEYCODE_DPAD_DOWN -> side.rows.getOrNull(at + 1)?.view?.requestFocus()
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BACK -> {
                if (event.repeatCount > 0) return true
                val to = side.rows[at].entry
                if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && to != null) open(to) // before the dwell is over too
                main.removeCallbacks(flip)
                val from = (leftFrom?.takeIf { it.isAttachedToWindow && it.isShown } ?: lastPoster?.takeIf { it.isAttachedToWindow })
                    ?.takeIf { !(drawing && side.inside(it, results)) }
                if (from == null || !from.requestFocus()) enter()
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {}
            else -> return false
        }
        return true
    }

    internal companion object {
        const val LIST = "list" // its id in My Lists
        const val CARD = "card"
        const val VIEW = "view"
        private const val SORT = "sort"
        private const val FILTER = "filter"
        private const val PAGE = 100 // posters made at a time, as a Letterboxd list's
        private const val TILE = "tile"
        private const val TAG = "listTag"
        private const val FLIP_MS = 150L
        private const val CAPTION_ROOM = 20
        private const val POSITION_W = 90 // room for "8888 of 8888" at the heading's end
        private const val SORT_PAD = 11 // of 13: room for "Sort Date Added" in the block

        /** The My Lists page this process is showing: its lists and actions. None after the process was gone. */
        var from: MyListsView? = null
        /** The card My Lists puts the remote on when it is back on screen. */
        var landing: String? = null
    }
}
