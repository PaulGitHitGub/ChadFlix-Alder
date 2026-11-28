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
 * A Letterboxd list opened from its cover (design 5A): Search's Marquee with no top bar. The list's name, its count and
 * Sort along the top, the focused film's hero under them with its picture at the top right, where the trailer plays
 * after Home's rest, and the list's films in Search's nine-column grid, 100 at a time from the add-on. Back closes it.
 */
class LetterboxdListActivity : ExploreScreen() {
    override lateinit var results: LinearLayout
    override lateinit var resultsScroll: ScrollView
    private lateinit var catalog: Addon.Catalog
    private var sorts = emptyList<String>() // the list's sort orders (Stremboxd.sorts), as the add-on names them
    @Volatile private var sort: String? = null // null: the list's own order
    private lateinit var count: TextView
    private lateinit var sortPill: LinearLayout
    private lateinit var sortKey: TextView
    private lateinit var sortValue: TextView
    private lateinit var chevron: ImageView
    private lateinit var picture: MediaCardView
    private lateinit var wash: ImageView // Home's soft wash of the focused film, crossfading over [washBack]
    private lateinit var washBack: ImageView
    private var preview: HomeTrailerPreview? = null // only while resumed with Trailer Previews on
    private var heroMeta: Meta? = null // whose picture: the film the remote rests on
    private var lastPoster: View? = null // Down from Sort comes back to it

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
        val name = text(intent.getStringExtra(NAME).orEmpty(), HomeStyle.ROW_TITLE, bold = true, color = HomeStyle.WHITE).apply {
            typeface = heavyFace
            textScaleX = BAND_TEXT_SCALE
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
        }
        count = text("", SORT_SP, color = HomeStyle.LABEL_GREY).apply { setSingleLine(); textScaleX = BAND_TEXT_SCALE }
        val band = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(name, LinearLayout.LayoutParams(-2, -2, 1f))
            addView(count, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(buildSort(), LinearLayout.LayoutParams(-2, -1).apply { marginStart = dp(15) })
        }
        peopleButton = sortPill // where a failed first page's Try Again leaves the remote
        // The film's backdrop in Home's widened card, which the trailer preview already knows how to play in.
        picture = MediaCardView(this, "", null, null, widthPx = dp(HomeStyle.WIDE_W), heightPx = dp(HomeStyle.CARD_H), dimAlpha = 0f,
            home = true, wideW = dp(HomeStyle.WIDE_W)).apply {
            isFocusable = false
            onImageFailed = { clearPicture(); clearWash() }
        }
        root.addView(buildHero(band, picture), FrameLayout.LayoutParams(-1, dp(SearchLayout.LIST_GRID_TOP)))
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
            leftMargin = x; topMargin = dp(SearchLayout.LIST_GRID_TOP - 4)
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
            sortPill.visibility = if (sorts.isEmpty()) View.GONE else View.VISIBLE
            styleSort()
            refreshCatalogue()
        }
    }

    /** "Sort List Order ⌄": the quiet pill, white while focused. Down goes back to the last poster; Left and Right stay. */
    private fun buildSort(): View {
        sortKey = text(R.string.list_sort, SORT_SP).apply { setSingleLine(); includeFontPadding = false; textScaleX = BAND_TEXT_SCALE }
        sortValue = text("", SORT_SP, bold = true).apply { setSingleLine(); includeFontPadding = false; textScaleX = BAND_TEXT_SCALE }
        chevron = ImageView(this).apply { setImageResource(R.drawable.ic_chevron_down) }
        sortPill = LinearLayout(this).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), 0, dp(13), 0)
            isFocusable = true
            visibility = View.GONE
            addView(sortKey)
            addView(sortValue, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
            addView(chevron, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginStart = dp(5) })
            setOnFocusChangeListener { _, _ -> styleSort() }
            setOnClickListener { pickSort() }
            setOnKeyListener { _, code, event ->
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (event.action == KeyEvent.ACTION_DOWN) (lastPoster?.takeIf { it.isAttachedToWindow } ?: results).requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP -> true
                    else -> false
                }
            }
        }
        return sortPill
    }

    private fun styleSort() {
        val on = sortPill.isFocused
        sortPill.background = HomeStyle.pill(if (on) HomeStyle.WHITE else SEGMENT)
        sortKey.setTextColor(if (on) FOCUSED_VALUE else HomeStyle.LABEL_GREY)
        sortValue.setTextColor(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
        sortValue.text = sort?.let(HomeStyle::titleCase) ?: getString(R.string.lbx_list_order)
        chevron.imageTintList = android.content.res.ColorStateList.valueOf(if (on) FOCUSED_VALUE else HomeStyle.LABEL_GREY)
    }

    /** Sort's list hanging under it: the list's own order, then the add-on's orders. A pick reloads from page one. */
    private fun pickSort() {
        val (x, y) = under(sortPill, PICKER_W)
        choose(getString(R.string.list_sort), listOf(getString(R.string.lbx_list_order)) + sorts.map(HomeStyle::titleCase),
            checked = sort?.let { sorts.indexOf(it) + 1 } ?: 0, widthDp = PICKER_W,
            anchorStartDp = x, anchorTopDp = y) { i ->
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

    override fun onResume() {
        super.onResume()
        if (Settings.trailerPreviews(this)) {
            preview = HomeTrailerPreview(applicationContext, { false }) { false }
            if (hasWindowFocus()) watchPreview(2_000L)
        }
    }

    override fun onPause() {
        preview?.release()
        preview = null
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) watchPreview(2_000L) else preview?.stop()
    }

    companion object {
        const val ADDON = "addon" // the add-on's transport URL
        const val CATALOG = "catalog"
        const val TYPE = "type"
        const val NAME = "name" // the list's name, as its cover shows it
        private const val PAGE = 100 // films in one of the add-on's pages
        private const val SORT_SP = 13f
        private const val BAND_TEXT_SCALE = 0.96f // Inter’s measured 1080p band against 5A
    }
}
