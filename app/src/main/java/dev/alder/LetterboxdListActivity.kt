package dev.alder

import android.content.Intent
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * A Letterboxd list opened from its cover (design 5A): Search's Marquee with no top bar. The list's name, owner and
 * count on a line at the top (A-915), then the focused film's title, its hero under it with its picture at the top
 * right, where the trailer plays after Home's rest, Sort beside the cast, and the list's films in Search's nine-column
 * grid, 100 at a time from the add-on. Back closes it. The hero stays at 100% whatever the Text and Poster Size; the
 * grid keeps its nine columns, its sides and gaps growing (so its posters get a little narrower, as in release).
 */
class LetterboxdListActivity : ExploreScreen() {
    override lateinit var results: LinearLayout
    override lateinit var resultsScroll: ScrollView
    private lateinit var catalog: Addon.Catalog
    private var sorts = emptyList<LetterboxdSortRow>()
    @Volatile private var sort: LetterboxdSort? = null // null: the list's own order
    override val letterboxdList = true
    override val watchlistName by lazy { intent.getStringExtra(WATCHLIST) }

    override fun lookup(facet: String?, restoreTitle: Boolean) {}

    override fun refreshCatalogue() {
        val name = watchlistName ?: intent.getStringExtra(NAME).orEmpty()
        val watchlist = watchlistName?.let { name ->
            val saved = Settings.watchlists(this).all().firstOrNull { it.name == name } ?: return finish()
            saved.copy(items = sortedTitles(saved.items, watchSort())) // in the order shown, so paging and removal agree
        }
        if (watchlist != null && watchlist == shownWatchlist) return
        val focused = results.findFocus()?.tag as? Meta
        val previous = shownWatchlist
        val previousIndex = previous?.items?.indexOfFirst { it.id == focused?.id && it.type == focused.type } ?: 0
        shownWatchlist = watchlist
        if (watchlist != null) {
            if (previous == null || watchlist.items.isEmpty()) clearListHero("")
            headingCount(plural(R.plurals.saved_titles, watchlist.items.size))
            sortButton.view.visibility = if (watchlist.items.size <= HomeStyle.FEW_TITLES) View.GONE else View.VISIBLE
            styleSort()
            if (watchlist.items.isEmpty()) {
                clearGrid()
                results.removeAllViews()
                results.addView(emptyState(R.string.watchlist_empty))
                val search = pill(R.string.open_search).apply {
                    setOnClickListener { startActivity(Intent(this@LetterboxdListActivity, SearchActivity::class.java)) }
                    // It grows from its start edge, which sits on the list's edge: grown about its middle it was cut there (tv-new).
                    addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.pivotX = if (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) v.width.toFloat() else 0f }
                }
                results.addView(search, wrap().apply { topMargin = dp(16) })
                search.requestFocus()
                return
            }
            val removed = previous?.removedIndex(watchlist)
            if (removed != null && removeWatchlistPoster(removed, previousIndex)) return
            invalidateCatalogue() // keep the current grid on screen until its replacement is ready
            catalogue(name, minOf(previousIndex, watchlist.items.lastIndex).coerceAtLeast(0))
            return
        }
        clearGrid()
        resultsScroll.scrollTo(0, 0)
        results.removeAllViews()
        clearListHero("")
        catalogue(name) { size, last ->
            if (last && size in 1..HomeStyle.FEW_TITLES && sort == null) sortButton.view.visibility = View.GONE // A-510 (an empty list keeps it for Try Again)
            // First 100 Movies on page one, "200+ Movies" while more pages remain, the exact count once the last is in.
            headingCount(when {
                size == 0 -> null
                last -> plural(R.plurals.lbx_films, size)
                size > PAGE -> plural(R.plurals.lbx_films_more, size)
                else -> getString(R.string.lbx_first_100)
            })
        }
    }

    /** Whose list it is, when the app knows: a local watchlist, a friend's (its name says who) and a custom list say none. */
    private val owner by lazy {
        if (watchlistName != null) null else when (LetterboxdLanding.group(intent.getStringExtra(CATALOG).orEmpty())) {
            R.string.lbx_yours -> getString(R.string.lbx_yours)
            R.string.lbx_popular_group -> getString(R.string.tab_letterboxd)
            else -> null
        }
    }

    /** The heading after the list's name: owner and [films], "Films" capitalised in English as the card's "Left" is. */
    private fun headingCount(films: String?) {
        count.text = listOfNotNull(owner, films?.let { localizedLeft(it, Locale.getDefault()) }).joinToString(DOT)
    }

    /** Page one uses Home’s saved answer. Subsequent requests use the add-on’s skip offset. */
    internal override fun page(q: ExploreQuery, page: Int): ExploreCatalogue.Page {
        val c = catalog
        val genre = sort?.key
        if (page > 1) {
            val (films, next) = c.addon.catalogPage(c, page, genre)
            return ExploreCatalogue.Page(emptyList(), -1, films.isEmpty(), films, next)
        }
        val films = if (genre == null) c.addon.savedCatalog(c)?.takeIf { list -> list.any { !Stremboxd.expired(it.id) } } ?: c.addon.catalog(c)
            else (try {
                c.addon.catalog(c, genre).ifEmpty {
                    // Stremboxd can answer a failed sort with an empty page. Try once before showing an empty list.
                    if (sort?.key == genre && !isFinishing && !isDestroyed) c.addon.catalog(c, genre) else emptyList()
                }
            } catch (e: HttpError) {
                if (e.code != 500) throw e
                emptyList()
            }).ifEmpty { listOrderInstead(c, genre) }
        return ExploreCatalogue.Page(emptyList(), -1, films.size < PAGE || !c.pages, films, films.size)
    }

    /**
     * Stremboxd offers every sort on every list, but some lists can't be sorted by some of them: Recently Added and Oldest
     * Added on Top 250, Popular This Week and "Official Lists" lists answer an empty page or an HTTP 500. When the list
     * itself answers with films, that sort isn't this list's: it leaves the Sort list and the list shows in its own order.
     */
    private fun listOrderInstead(c: Addon.Catalog, genre: String): List<Meta> {
        if (sort?.key != genre || isFinishing || isDestroyed) return emptyList()
        val films = c.addon.catalog(c)
        if (films.all { Stremboxd.expired(it.id) }) return films
        runOnUiThread { // before this page reaches the grid, so the next page asks in the list's order
            unsupported += "${c.addon.transportUrl} ${c.id} $genre"
            if (sort?.key == genre) sort = null
            loadSorts(c)
        }
        return films
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = authKey ?: return finish()
        wide = true
        val root = FrameLayout(this).apply { setBackgroundColor(HomeStyle.BLACK) }
        listHero(root, watchlistName ?: intent.getStringExtra(NAME).orEmpty()) { pickSort() }
        headingCount(null) // the owner at once; the count with the first page
        sortButton.view.visibility = View.GONE
        heroButton = sortButton.view // where a failed first page's Try Again leaves the remote
        results = column(Gravity.START).apply {
            setPadding(0, 0, 0, dp(32))
        }
        resultsScroll = object : ScrollView(this) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0
        }.apply {
            isVerticalScrollBarEnabled = false
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
            addView(results)
        }
        // The posters' first column keeps 2 dp at its left for its ring, and the first row 4 dp above it, as in Search.
        val x = dp(SearchLayout.SIDE - 2)
        root.addView(resultsScroll, FrameLayout.LayoutParams(resources.displayMetrics.widthPixels - x, -1).apply {
            leftMargin = x
            topMargin = (dp(SearchLayout.LIST_GRID_TOP + SearchLayout.LIST_HEADING) / grow).toInt() - dp(4) // under the 100% hero
        })
        addResultsRail(root)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(HomeStyle.BLACK))
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> listFocusMoved(now) }
        if (watchlistName != null) return refreshCatalogue()
        val addon = intent.getStringExtra(ADDON)
        val id = intent.getStringExtra(CATALOG)
        val type = intent.getStringExtra(TYPE)
        background({ Stremio.savedAddons(key)?.firstOrNull { it.transportUrl == addon }?.catalogs?.firstOrNull { it.id == id && it.type == type } }) {
            val c = it.getOrNull() ?: return@background finish()
            catalog = c
            loadSorts(c)
            refreshCatalogue()
        }
    }

    override fun onRestart() {
        super.onRestart()
        if (watchlistName != null) refreshCatalogue() // Details can change membership too
    }

    private fun loadSorts(c: Addon.Catalog) {
        sorts = letterboxdSortRows(c.id, Stremboxd.sorts(c.genres).filter { "${c.addon.transportUrl} ${c.id} $it" !in unsupported })
        sortButton.view.visibility = if (sorts.isEmpty()) View.GONE else View.VISIBLE
        styleSort()
    }

    /** "Sort List Order ⌄": the quiet pill, white while focused ([fitSort]). */
    private fun styleSort() = fitSort(if (watchlistName != null) getString(WATCH_SORTS.first { it.first == watchSort() }.second)
        else getString(sort?.button ?: R.string.lbx_list_order))

    /** A watchlist's order (A-808), kept per list for this profile. */
    private fun watchSort() = HomeStyle.showing(this, WATCHLIST, watchlistName.orEmpty(), WATCH_SORTS[0].first)

    /** Sort's list beside it: the list's own order, then the add-on's. A pick reloads from page one. */
    private fun pickSort() {
        watchlistName?.let { name ->
            return chooseSort(WATCH_SORTS.map { getString(it.second) }, WATCH_SORTS.indexOfFirst { it.first == watchSort() }) { i ->
                HomeStyle.setShowing(this, WATCHLIST, name, WATCH_SORTS[i].first)
                refreshCatalogue()
            }
        }
        val menu = LetterboxdSortMenu(sorts, sort?.key)
        chooseSort(menu.rows.map { getString(it.label) }, menu.checked, shown = { bindSort(menu, it) }) { i ->
            val picked = menu.choice(i)
            if (picked.key == sort?.key || sorts.none { row -> row.choices.any { it.key == picked.key } }) return@chooseSort
            sort = picked.takeIf { it.key != null }
            styleSort()
            refreshCatalogue()
        }
    }

    private fun bindSort(menu: LetterboxdSortMenu, views: List<TextView>) {
        val rtl = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val words = menu.rows.flatMap { it.choices }.filter { it.word != 0 }.associate { it.word to getString(it.word) }
        val width = maxOf(dp(54), words.values.maxOfOrNull { kotlin.math.ceil(views.first().paint.measureText(it)).toInt() } ?: 0)
        views.forEachIndexed { i, row ->
            val pair = menu.rows[i].choices.size == 2
            val end = words[menu.choice(i).word]?.let { Direction(row, it, width, pair) }
            // The app does not set supportsRtl. Mirror the two ends explicitly, including single-choice rows.
            val box = row.compoundDrawablesRelative[0]
            row.setCompoundDrawables(if (rtl) end else box, null, if (rtl) box else end, null)
            row.gravity = Gravity.CENTER_VERTICAL or if (rtl) Gravity.RIGHT else Gravity.LEFT
            if (end != null) row.setPadding(dp(if (rtl) 8 else 12), row.paddingTop, dp(if (rtl) 12 else 8), row.paddingBottom)
            fun show(focused: Boolean) {
                val choice = menu.choice(i, focused)
                row.mark(choice.key == menu.applied)
                if (end != null) end.word = words.getValue(choice.word)
            }
            row.rowFocus(radiusDp = 6) { focused ->
                if (focused) menu.focus(i) // dismissal can blur the row before choose delivers OK
                show(focused)
            }
            if (pair) row.setOnKeyListener { _, code, event ->
                if (code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    menu.flip(i) // with two choices, either direction wraps to the other in both layouts
                    show(true)
                }
                true
            }
        }
    }

    /** Reserve both chevrons and the widest translation once, before choose measures the dialog. */
    private inner class Direction(val row: TextView, initial: String, width: Int, val pair: Boolean) : Drawable() {
        var word = initial
            set(value) { field = value; invalidateSelf() }
        private val ink = Paint(row.paint).apply { textAlign = Paint.Align.CENTER }
        private val baseline = -(ink.ascent() + ink.descent()) / 2
        private val arrows = Path().apply {
            val u = resources.displayMetrics.density / 2
            val right = width + dp(32).toFloat()
            moveTo(15*u, -7*u); lineTo(8*u, 0f); lineTo(15*u, 7*u)
            moveTo(right-15*u, -7*u); lineTo(right-8*u, 0f); lineTo(right-15*u, 7*u)
        }
        init {
            ink.strokeWidth = 1.5f * resources.displayMetrics.density
            ink.strokeCap = Paint.Cap.ROUND
            ink.strokeJoin = Paint.Join.ROUND
            setBounds(0, 0, width + dp(32), row.lineHeight)
        }
        override fun draw(canvas: Canvas) {
            val focused = row.hasFocus()
            ink.color = if (focused || row.isSelected) row.currentTextColor else TEXT_2
            canvas.save()
            canvas.translate(0f, bounds.exactCenterY())
            ink.style = Paint.Style.FILL
            canvas.drawText(word, bounds.exactCenterX(), baseline, ink)
            if (focused && pair) {
                ink.style = Paint.Style.STROKE
                canvas.drawPath(arrows, ink)
            }
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { ink.alpha = alpha }
        override fun setColorFilter(filter: ColorFilter?) { ink.colorFilter = filter }
        @Deprecated("Drawable API") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        const val WATCHLIST = "watchlist" // a profile-local list, in saved order
        const val ADDON = "addon" // the add-on's transport URL
        const val CATALOG = "catalog"
        const val TYPE = "type"
        const val NAME = "name" // the list's name, as its cover shows it
        private const val PAGE = 100 // films in one of the add-on's pages
        private val WATCH_SORTS = listOf("recent" to R.string.list_sort_recent, "name" to R.string.list_sort_name,
            "year" to R.string.discover_year)
        private val unsupported = mutableSetOf<String>() // "add-on list sort" the add-on can't sort by, while the app runs
    }
}
