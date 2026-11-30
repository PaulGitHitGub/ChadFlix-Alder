package dev.alder

import android.graphics.Rect
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * A Letterboxd list opened from its cover (design 5A): Search's Marquee with no top bar. The list's name along the top,
 * the focused film's hero under it with its picture at the top right, where the trailer plays after Home's rest, its
 * count over Sort beside the cast (design A), and the list's films in Search's nine-column grid, 100 at a
 * time from the add-on. Back closes it. The hero stays at 100% whatever the Text and Poster Size; the posters grow.
 */
class LetterboxdListActivity : ExploreScreen() {
    override lateinit var results: LinearLayout
    override lateinit var resultsScroll: ScrollView
    private lateinit var catalog: Addon.Catalog
    private var sorts = emptyList<String>() // the list's sort orders (Stremboxd.sorts), as the add-on names them
    @Volatile private var sort: String? = null // null: the list's own order
    private lateinit var count: TextView
    private lateinit var sort5a: Pill
    private lateinit var picture: MediaCardView
    private lateinit var wash: ImageView // Home's soft wash of the focused film, crossfading over [washBack]
    private lateinit var washBack: ImageView
    private var preview: HomeTrailerPreview? = null // only while resumed with Trailer Previews on
    private var heroMeta: Meta? = null // whose picture: the film the remote rests on
    private var lastPoster: View? = null // Down from Sort comes back to it
    private lateinit var title: TextView // the list's name, scrolling only while the remote rests ([rest])
    private val rest = Runnable { if (hasWindowFocus()) title.isSelected = true } // never behind a title page or a list
    // Text and Poster Size (1 at 100%): how much this screen's density is above the system's. The hero is drawn back down by it.
    private val grow get() = resources.displayMetrics.density / android.content.res.Resources.getSystem().displayMetrics.density

    override fun lookup(facet: String?, restoreTitle: Boolean) {}

    override fun refreshCatalogue() {
        clearGrid()
        clearInfo()
        resultsScroll.scrollTo(0, 0)
        lastPoster = null
        results.removeAllViews()
        clearPicture()
        clearWash()
        count.text = ""
        catalogue(intent.getStringExtra(NAME).orEmpty()) { size, last ->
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
        fun washLayer() = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            imageAlpha = 124 // 5A uses 34% brightness, using the same cached 70% Home wash.
            val inset = -dp(40)
            root.addView(this, FrameLayout.LayoutParams(-1, -1).apply { setMargins(inset, inset, inset, inset) })
        }
        washBack = washLayer()
        wash = washLayer()
        title = text(intent.getStringExtra(NAME).orEmpty(), HomeStyle.ROW_TITLE, bold = true, color = HomeStyle.WHITE).apply {
            typeface = heavyFace
            textScaleX = BAND_TEXT_SCALE
            // A title too long for the band scrolls on its own (Android's marquee waits 1.2 s, and runs only when cut),
            // three times, then rests at its start so the page stops redrawing. A key stops it ([dispatchKeyEvent]).
            setSingleLine(); ellipsize = TextUtils.TruncateAt.MARQUEE; marqueeRepeatLimit = 3; isSelected = true
            gravity = Gravity.CENTER_VERTICAL
        }
        count = text("", SORT_SP, color = HomeStyle.LABEL_GREY).apply { setSingleLine(); textScaleX = BAND_TEXT_SCALE; includeFontPadding = false; gravity = Gravity.CENTER_HORIZONTAL }
        buildSort()
        peopleButton = sort5a.view // where a failed first page's Try Again leaves the remote
        // The film's backdrop in Home's widened card, which the trailer preview already knows how to play in.
        picture = MediaCardView(this, "", null, null, widthPx = dp(HomeStyle.WIDE_W), heightPx = dp(HomeStyle.CARD_H), dimAlpha = 0f,
            home = true, wideW = dp(HomeStyle.WIDE_W)).apply {
            isFocusable = false
            onImageFailed = { clearPicture(); clearWash() }
        }
        // Text and Poster Size grows the posters only: the hero is laid out at the grown size, as wide as the screen
        // would be, then drawn back down to 100%, so its words, faces, Sort and picture keep their places.
        root.addView(buildHero(title, picture, sort5a.view, count).apply {
            pivotX = 0f; pivotY = 0f; scaleX = 1 / grow; scaleY = 1 / grow
        }, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * grow).toInt(), dp(SearchLayout.LIST_GRID_TOP)))
        picture.expand(true, animate = false)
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
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            preview?.stop()
            if (now?.tag is Meta) {
                lastPoster = now
                if (now.tag === heroMeta) watchPreview(2_000L) else clearPicture()
            }
        }
        val addon = intent.getStringExtra(ADDON)
        val id = intent.getStringExtra(CATALOG)
        val type = intent.getStringExtra(TYPE)
        background({ Stremio.savedAddons(key)?.firstOrNull { it.transportUrl == addon }?.catalogs?.firstOrNull { it.id == id && it.type == type } }) {
            val c = it.getOrNull() ?: return@background finish()
            catalog = c
            sorts = Stremboxd.sorts(c.genres)
            sort5a.view.visibility = if (sorts.isEmpty()) View.GONE else View.VISIBLE
            styleSort()
            refreshCatalogue()
        }
    }

    /** "Sort List Order ⌄": the quiet pill, white while focused. Down goes back to the last poster; Left and Right stay. */
    private fun buildSort() {
        sort5a = sortPill()
        sort5a.view.apply {
            visibility = View.GONE
            setOnFocusChangeListener { _, _ -> stylePill(sort5a, chosen = false, edge = false) }
            setOnClickListener { pickSort() }
            setOnKeyListener { _, code, event ->
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (event.action == KeyEvent.ACTION_DOWN) (lastPoster?.takeIf { it.isAttachedToWindow } ?: results).requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP -> true
                    else -> false
                }
            }
        }
    }

    /** The sort's name whole if the pill fits the block; else without the word "Sort"; else cut, ending in "…". */
    private fun styleSort() {
        stylePill(sort5a, chosen = false, edge = false)
        sort5a.value.text = sort?.let(HomeStyle::titleCase) ?: getString(R.string.lbx_list_order)
        val gap = sort5a.value.layoutParams as LinearLayout.LayoutParams
        sort5a.value.maxWidth = Int.MAX_VALUE
        sort5a.key.visibility = View.VISIBLE
        gap.marginStart = dp(SORT_GAP)
        sort5a.value.layoutParams = gap // a margin changed in place isn't laid out until its params are set again
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        sort5a.view.measure(any, any)
        if (sort5a.view.measuredWidth <= dp(LIST_BLOCK_W)) return
        sort5a.key.visibility = View.GONE
        gap.marginStart = 0 // the name alone: the pill's own padding each side
        sort5a.value.layoutParams = gap
        fitPills(sort5a.view, dp(LIST_BLOCK_W), listOf(sort5a.value), emptyList())
    }

    /** Sort's list beside it, centred top to bottom: the list's own order, then the add-on's. A pick reloads from page one. */
    private fun pickSort() {
        val at = IntArray(2).also(sort5a.view::getLocationOnScreen)
        choose(getString(R.string.list_sort), listOf(getString(R.string.lbx_list_order)) + sorts.map(HomeStyle::titleCase),
            checked = sort?.let { sorts.indexOf(it) + 1 } ?: 0, widthDp = PICKER_W,
            anchorStartDp = ((at[0] + sort5a.view.width / grow) / resources.displayMetrics.density).toInt() + DROP) { i ->
            val picked = if (i == 0) null else sorts[i - 1]
            if (picked == sort) return@choose
            sort = picked
            styleSort()
            refreshCatalogue()
        }
    }

    /** After the rest on a poster: its backdrop in the picture and the wash, then its trailer after Home's 2 s. */
    override fun heroArt(meta: Meta) {
        heroMeta = meta
        val art = meta.background ?: Images.backgroundFor(meta.id)
        if (art == null) {
            clearPicture()
            clearWash()
            return
        }
        picture.visibility = View.VISIBLE
        picture.refresh(art, art)
        picture.load()
        if (heroMeta !== meta) return // a failed backdrop has already cleared the picture
        showWash(art, meta)
        watchPreview(2_000L - HomeStyle.WASH_WAIT)
    }

    private fun clearPicture() {
        heroMeta = null
        preview?.stop()
        picture.unload()
        picture.visibility = View.INVISIBLE
    }

    private fun clearWash() {
        wash.animate().cancel()
        wash.tag = null
        wash.setImageDrawable(null)
        washBack.setImageDrawable(null)
    }

    private fun watchPreview(dwell: Long) {
        val meta = heroMeta ?: return
        if (currentFocus?.tag !== meta || !hasWindowFocus()) return
        preview?.watch(picture, meta.id, meta.type == "movie", dwell, motionSettled = { true },
            still = { currentFocus?.tag === meta && hasWindowFocus() }, metadataSettled = { true },
            addonUrl = { addonPreviewUrl(meta.trailerStreams) })
    }

    /** Home's Soft Wash behind the page, crossfading as Home's does; off in Settings, the page stays black. */
    private fun showWash(url: String?, meta: Meta) {
        if (url == null || url == wash.tag || !Settings.wash(this)) return
        wash.animate().cancel()
        if (wash.drawable != null && wash.alpha > 0.5f) washBack.setImageDrawable(wash.drawable)
        wash.alpha = 0f
        Images.load(url, wash, HomeStyle.WASH_W, look = HomeStyle.wash, failed = ::clearWash) {
            if (heroMeta !== meta) { wash.tag = null; return@load }
            wash.enter(PAGE_MS).alpha(1f).withEndAction { washBack.setImageDrawable(null) }.start()
        }
    }

    /**
     * A D-pad key stops the title's marquee and puts it back at its start; it scrolls again after [TITLE_REST_MS]
     * without keys. Its 60 Hz redraws otherwise share every frame with the posters moving (and a trailer).
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) {
            title.isSelected = false
            main.removeCallbacks(rest)
            main.postDelayed(rest, TITLE_REST_MS)
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onResume() {
        super.onResume()
        if (Settings.trailerPreviews(this)) {
            preview = HomeTrailerPreview(applicationContext, { false }) { false }
            if (hasWindowFocus()) watchPreview(2_000L)
        }
    }

    override fun onPause() {
        main.removeCallbacks(rest)
        preview?.release()
        preview = null
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        main.removeCallbacks(rest)
        // Back from a title page or a closed list: the name scrolls again after a rest.
        if (hasFocus) { main.postDelayed(rest, TITLE_REST_MS); watchPreview(2_000L) } else preview?.stop()
    }

    companion object {
        const val ADDON = "addon" // the add-on's transport URL
        const val CATALOG = "catalog"
        const val TYPE = "type"
        const val NAME = "name" // the list's name, as its cover shows it
        private const val PAGE = 100 // films in one of the add-on's pages
        private const val TITLE_REST_MS = 3_000L
    }
}
