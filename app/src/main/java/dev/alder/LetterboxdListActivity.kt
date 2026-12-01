package dev.alder

import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * A Letterboxd list opened from its cover (design 5A): Search's Marquee with no top bar. The focused film's title along
 * the top (the list's name until a film is shown), its hero under it with its picture at the top right, where the trailer plays after Home's rest, its
 * count over Sort beside the cast (design A), and the list's films in Search's nine-column grid, 100 at a
 * time from the add-on. Back closes it. The hero stays at 100% whatever the Text and Poster Size; the grid keeps its
 * nine columns, its sides and gaps growing (so its posters get a little narrower, as in release).
 */
class LetterboxdListActivity : ExploreScreen() {
    override lateinit var results: LinearLayout
    override lateinit var resultsScroll: ScrollView
    private lateinit var catalog: Addon.Catalog
    private var sorts = emptyList<String>() // the list's sort orders (Stremboxd.sorts), as the add-on names them
    @Volatile private var sort: String? = null // null: the list's own order
    override val letterboxdList = true

    override fun lookup(facet: String?, restoreTitle: Boolean) {}

    override fun refreshCatalogue() {
        clearGrid()
        resultsScroll.scrollTo(0, 0)
        results.removeAllViews()
        val name = intent.getStringExtra(NAME).orEmpty()
        clearListHero(name) // loading, or an empty or failed list
        catalogue(name) { size, last, _ ->
            count.text = if (size == 0) "" else if (last) plural(R.plurals.lbx_films, size) else getString(R.string.lbx_page_count)
        }
    }

    /** Page one uses Home’s saved answer. Subsequent requests use the add-on’s skip offset. */
    internal override fun page(q: ExploreQuery, page: Int): ExploreCatalogue.Page {
        val c = catalog
        val genre = sort
        if (page > 1) {
            val (films, next) = c.addon.catalogPage(c, page, genre)
            return ExploreCatalogue.Page(emptyList(), -1, films.isEmpty(), films, next)
        }
        val films = if (genre == null) c.addon.savedCatalog(c)?.takeIf { list -> list.any { !Stremboxd.expired(it.id) } } ?: c.addon.catalog(c)
            else c.addon.catalog(c, genre).ifEmpty {
                // Stremboxd can answer a failed sort with an empty page. Try once before showing an empty list.
                if (sort == genre && !isFinishing && !isDestroyed) c.addon.catalog(c, genre) else emptyList()
            }
        return ExploreCatalogue.Page(emptyList(), -1, films.size < PAGE || !c.pages, films, films.size)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val key = authKey ?: return finish()
        wide = true
        val root = FrameLayout(this).apply { setBackgroundColor(HomeStyle.BLACK) }
        listHero(root, intent.getStringExtra(NAME).orEmpty()) { pickSort() }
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
            leftMargin = x; topMargin = (dp(SearchLayout.LIST_GRID_TOP) / grow).toInt() - dp(4) // under the 100% hero
        })
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(HomeStyle.BLACK))
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> listFocusMoved(now) }
        val addon = intent.getStringExtra(ADDON)
        val id = intent.getStringExtra(CATALOG)
        val type = intent.getStringExtra(TYPE)
        background({ Stremio.savedAddons(key)?.firstOrNull { it.transportUrl == addon }?.catalogs?.firstOrNull { it.id == id && it.type == type } }) {
            val c = it.getOrNull() ?: return@background finish()
            catalog = c
            sorts = Stremboxd.sorts(c.genres)
            sortButton.view.visibility = if (sorts.isEmpty()) View.GONE else View.VISIBLE
            styleSort()
            refreshCatalogue()
        }
    }

    /** "Sort List Order ⌄": the quiet pill, white while focused ([fitSort]). */
    private fun styleSort() = fitSort(sort?.let(HomeStyle::titleCase) ?: getString(R.string.lbx_list_order))

    /** Sort's list beside it: the list's own order, then the add-on's. A pick reloads from page one. */
    private fun pickSort() {
        chooseSort(listOf(getString(R.string.lbx_list_order)) + sorts.map(HomeStyle::titleCase), checked = sort?.let { sorts.indexOf(it) + 1 } ?: 0) { i ->
            val picked = if (i == 0) null else sorts[i - 1]
            if (picked == sort) return@chooseSort
            sort = picked
            styleSort()
            refreshCatalogue()
        }
    }

    companion object {
        const val ADDON = "addon" // the add-on's transport URL
        const val CATALOG = "catalog"
        const val TYPE = "type"
        const val NAME = "name" // the list's name, as its cover shows it
        private const val PAGE = 100 // films in one of the add-on's pages
    }
}
