package dev.alder

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.*
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** An add-on's plot cut short ("…" or "..." at its end): any whole one stands in for it. */
internal fun cutShort(text: String?) = text?.trimEnd()?.let { it.endsWith("…") || it.endsWith("...") } == true

/**
 * The longest plot any source has given for a title this run (add-on details, TMDb, the card that opened it), a whole
 * one before one cut short, so the title page, Search's hero and Home's cards say the same. With another language set
 * each place keeps its own: TMDb's other answers are English.
 */
internal object Plots {
    private val seen = HashMap<String, String>()

    @Synchronized fun best(id: String, plot: String? = null): String? {
        if (Tmdb.translates) return plot?.takeIf { it.isNotBlank() }
        val kept = seen[id]
        if (plot.isNullOrBlank()) return kept
        if (kept != null && (if (cutShort(kept) == cutShort(plot)) plot.length <= kept.length else cutShort(plot))) return kept
        seen[id] = plot
        return plot
    }

    private val read = HashSet<String>() // titles whose saved answer was read: once a run, then from memory

    /** TMDb's own overview from an answer already saved: no request. Off the main thread. */
    fun readSaved(type: String, id: String) {
        if (!id.startsWith("tt") || Tmdb.translates || synchronized(read) { id in read }) return
        runCatching {
            Http.savedAnswer(Tmdb.findUrl(id))?.let { // nothing saved yet: looked for again next time
                synchronized(read) { read.add(id) }
                best(id, JSONObject(it).matchedTitle(type)?.text("overview"))
            }
        }
    }
}

/** Search's places at 1080p (dp, the owner's chosen Marquee mockup's CSS px ÷ 2, in ChadFlix's own sizes). */
internal object SearchLayout {
    // Voice and Keyboard are in the top bar (placement B), so the hero starts right under it: 48 dp (96 px) higher.
    const val ROW_TOP = 60 // while typing: the heading and results
    const val KEYS_TOP = 66 // while typing: the keys at the left
    const val SIDE = 36 // the hero's words and the posters stop this far from the sides (72 px)
    const val COLUMNS = 9 // 92 dp posters
    // The list-page layout (design 5A, Search's design 2): the film's picture at the top right, the posters from 276 dp.
    const val LIST_PICTURE_TOP = 16 // Home's widened card (HomeStyle.WIDE_W x CARD_H), 32 px from the top
    const val LIST_GRID_TOP = 276
    const val LIST_HEADING = 32 // a list names itself on a line at the top (A-915): its hero and posters start this much lower
    const val CAST_FACE = 44
}

/**
 * Search's catalogue and a Letterboxd list in one layout (design 5A; Search's design 2): the focused film's title in the
 * band, its hero under it with its picture at the top right, the count over the hero's buttons beside the cast, then
 * the posters, which scroll while the hero stays put. Search's filters are in one pop-up over the page, the
 * posters below changing live.
 */
abstract class ExploreScreen : Screen() {
    /** True while the catalogue's own arrangement shows (the keys closed); false while typing (keys left, results right). */
    protected var wide = false
    private var gridWide: Boolean? = null // the [wide] the grid on screen was built for
    private var gridStep = 0 // px from one poster row's top to the next's
    protected lateinit var results: LinearLayout
    protected lateinit var resultsScroll: ScrollView
    protected fun listGrid(root: FrameLayout) {
        results = column(Gravity.START).apply {
            setPadding(0, 0, 0, dp(32))
        }
        resultsScroll = object : ScrollView(this) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0

            // Outline clipping alone can leave scrolled AI posters painting over the hero.
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                if (!aiSearch || scrollY == 0) return super.dispatchDraw(canvas)
                val saved = canvas.save()
                canvas.clipRect(0, scrollY, width, scrollY + height)
                super.dispatchDraw(canvas)
                canvas.restoreToCount(saved)
            }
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
            // Under the 100% hero; Ask AI has no list heading line.
            topMargin = (dp(SearchLayout.LIST_GRID_TOP + if (aiSearch) 0 else SearchLayout.LIST_HEADING) / grow).toInt() - dp(4)
        })
    }

    private var plannedGridLines = 0
    protected fun addResultsRail(root: FrameLayout, offsetY: () -> Int = { 0 }, settled: () -> Boolean = { true }) =
        addScrollRail(root, resultsScroll, results, includeRow = {
            it.tag is HorizontalCardRail || (it as? LinearLayout)?.getChildAt(0) is MediaCardView
        }, plannedRows = { plannedGridLines }, offsetY = offsetY) { !menuOpen && settled() }
    protected abstract fun lookup(facet: String?, restoreTitle: Boolean = true)
    protected abstract fun refreshCatalogue()
    /** Keep the same cutoff for the whole grid, including later pages and suggestions. */
    protected var catalogueVotes = 0
    internal open fun page(q: ExploreQuery, page: Int) = ExploreCatalogue.page(q, page, catalogueVotes)
    /** A Letterboxd list's own films (its add-on's data: its own score, no lookups), not TMDb's catalogue. */
    protected open val letterboxdList = false
    protected open val aiSearch = false
    protected open val watchlistName: String? = null
    /** A list opened from My Lists ([OpenedListActivity]): its titles are all here and all shown, with its own tags, facts and actions. */
    protected open val ownTitles = false
    protected open val captionRoom get() = 0 // px under each row of posters for the list's own line
    /** A tile before the first poster, and its look for a focus state ([HomeStyle.dressTile]). */
    internal open fun firstTile(w: Int, h: Int): Pair<MediaCardView, (Int) -> Unit>? = null
    internal open fun dressTitle(card: MediaCardView, meta: Meta) {}
    protected open fun titleFacts(meta: Meta): CharSequence? = null
    /** The controls have the remote: a new grid leaves it there (A-907). */
    protected open fun holdsFocus() = sortButton.view.hasFocus()
    private fun findsScore(meta: Meta) = watchlistName != null || ownTitles && titleFacts(meta) == null
    internal var shownWatchlist: Watchlist? = null
    internal var query = ExploreQuery()
    protected lateinit var heroButton: View // where the remote waits in the hero: Search's Filters, a list's Sort
    private lateinit var infoPanel: View
    private var unseen: Meta? = null // focused while the hero was hidden (typing): shown once it's back
    private var genreNames = emptyMap<Int,String>()
    private var loadedBand = -1
    @Volatile private var generation = 0
    private val catalogueCards = mutableListOf<MediaCardView>()
    private var browsed: Pair<PosterGrid, ExploreQuery>? = null // ChadFlix: the catalogue grid on screen and its query ([verdictsChanged])
    private var partTicks = emptySet<String>()
    private var blurParts = false
    private val partLeftOff by lazy { Profiles.active(this)?.let { Library.leftOff(this, it.id) } }
    @Volatile private var shown: Meta? = null // the info panel's title; read off the main thread by its rating lookups
    private var pending: Runnable? = null // the info panel's lookups, after a rest on the poster
    private lateinit var infoBody: View
    private lateinit var infoFacts: TextView
    private lateinit var infoScores: LinearLayout
    private lateinit var imdbScore: LinearLayout
    private var placeholders = emptyList<View>() // Search's two grey bars while its scores load
    private lateinit var infoOverview: TextView
    private lateinit var infoFaces: LinearLayout // the top-billed cast's faces
    // Search's Filters button; its pop-up ([addMenu]): the dimmed layer over the page and the shell on it, and its page's Back.
    protected lateinit var filters: Pill
    private lateinit var menuLayer: View
    private lateinit var pickerHost: FrameLayout
    private var menuOpen = false
    override val boxOpen get() = menuOpen
    private var pickerBack: (() -> Unit)? = null
    private var pageToken = 0 // counts the pop-up's pages: a pick that opened none goes back to its first
    private var peopleToken = 0
    /** The Directors & Cast pop-up's filter: "director" or "actor" shows only that half; null shows both. */
    private var peopleShow: String? = null
    private var delayed = Runnable { refreshCatalogue() }
    // The list-page layout ([listHero]): the band, the film's picture at the top right (where its trailer plays after
    // Home's rest) and Home's soft wash behind the page; a list also has its heading line.
    protected lateinit var band: TextView // the focused film's title; Search's own name until a film is shown
    protected lateinit var listName: TextView
    protected lateinit var count: TextView // a list's owner and film count, after its name in the heading
    protected lateinit var sortButton: Pill
    private lateinit var picture: MediaCardView
    private lateinit var wash: ImageView // Home's soft wash of the focused film, crossfading over [washBack]
    private lateinit var washBack: ImageView
    private var preview: HomeTrailerPreview? = null // only while resumed with Trailer Previews on
    private var heroMeta: Meta? = null // whose picture: the film the remote rests on
    private var heroImdb: String? = null // [heroMeta]'s IMDb id once its details are here (Search's films have TMDb ids)
    protected var lastPoster: View? = null // Down from Sort comes back to it
    // Text and Poster Size (1 at 100%): how much this screen's density is above the system's. The hero is drawn back down by it.
    protected val grow get() = resources.displayMetrics.density / android.content.res.Resources.getSystem().displayMetrics.density
    private val medium by lazy { text("", SMALL).typeface }
    private val semiBold by lazy { text("", SMALL, bold = true).typeface }
    protected val heading: String get() {
        val sort = sortLabel()
        val type = getString(if (query.movie) R.string.tab_movies else R.string.tab_shows)
        return when {
            query.sort=="box" -> type + DOT + sort
            Locale.getDefault().language != "en" -> type + DOT + sort
            else -> "$sort $type"
        }
    }

    private fun title(f: Facet) = getString(if (f == Facet.STUDIO && !query.movie) R.string.ex_network else f.title)
    private fun value(f: Facet): String = when (f) {
        Facet.PEOPLE -> query.person?.name
        Facet.GENRE -> query.genres.joinToString(if (query.any) " ${getString(R.string.ex_or)} " else " + ") { it.label }.ifEmpty { null }
        else -> query.choices[f]?.label
    } ?: getString(R.string.filter_all)

    private fun sorts() = query.sortOptions().map { (key, words) -> Pick(key, HomeStyle.titleCase(getString(words))) }
    private fun sortLabel() = sorts().let { all -> (all.firstOrNull { it.key == query.sort } ?: all.first()).label }

    /**
     * Search's Sort beside it ([chooseSort]); a pick restarts the catalogue and the remote stays on Sort (A-907), so the
     * next order is one OK away, as the Showing tile's is.
     */
    protected fun pickQuerySort() {
        val sorts = sorts()
        chooseSort(sorts.map { it.label }, checked = sorts.indexOfFirst { it.key == query.sort }) {
            if (query.sort == sorts[it].key) return@chooseSort
            query = query.copy(sort = sorts[it].key)
            refreshCatalogue()
        }
    }

    protected var postersFirst = false // ChadFlix: the first catalogue's first poster takes the remote (Search from a More tile)

    /**
     * Search's "Filters ›" (design 2): Sort's quiet pill, as wide as the block; with filters set, "Filters 3 ›" in
     * tungsten on the chosen tint. OK opens the pop-up on Genre, Down goes to Sort, Left and Right stay.
     */
    protected fun buildFilters() {
        filters = sortPill(getString(R.string.ex_filters))
        filters.chevron.setImageResource(R.drawable.ic_chevron_end)
        filters.view.apply {
            gravity = Gravity.CENTER
            setOnFocusChangeListener { _, _ -> styleFilters() }
            setOnClickListener { filterMenu(Facet.GENRE) }
            setOnKeyListener { _, code, event ->
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (event.action == KeyEvent.ACTION_DOWN) sortButton.view.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
        }
        heroButton = filters.view
    }

    /**
     * [stylePill]'s states, except with no filters set: the word "Filters" semibold in white, black while focused (not a
     * grey name), its chevron as [stylePill] tints it (grey, dark while focused), as quiet as Sort's.
     */
    private fun styleFilters(p: Pill = filters) {
        val chosen = p.value.visibility == View.VISIBLE
        stylePill(p, chosen, edge = false)
        p.key.typeface = if (chosen) medium else semiBold
        if (!chosen) p.key.setTextColor(if (p.view.isFocused) HomeStyle.BLACK else HomeStyle.WHITE)
    }

    /**
     * Filters' look for an action in its slot (Ask AI's Ask Again, its Cancel): the word semibold in white, black while
     * focused, with [icon] (if any) at the start in the chevron's grey where Filters has its chevron at the end.
     */
    protected fun actionPill(name: String, icon: Int = 0) = sortPill(name).apply {
        value.visibility = View.GONE
        view.removeView(chevron)
        if (icon != 0) {
            chevron.setImageResource(icon)
            view.addView(chevron, 0, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(SORT_GAP) })
        }
        view.gravity = Gravity.CENTER
        view.setOnFocusChangeListener { _, _ -> styleFilters(this) }
        styleFilters(this)
    }

    /**
     * The Filters pop-up's first page (design 1): its name, how many filters are set and Movies | Shows along the top;
     * a tile per filter showing its value, two by two with Directors & Cast across under them; Clear All Filters while
     * any is set. The remote starts on [at]'s tile (or on the type with [onType]) and every key's way is named, so it
     * never leaves the pop-up. A tile's OK opens its page there; Back closes the pop-up, back to the button. Every
     * pick reloads the posters behind it.
     */
    internal fun filterMenu(at: Facet?, onType: Boolean = false) {
        val set = Facet.values().count(::active)
        val types = segment(listOf(R.string.tab_movies, R.string.tab_shows), compact = false) { i ->
            val type = if (i == 0) "movie" else "series"
            if (query.type != type) {
                genreNames = emptyMap()
                val validGenres = HomeStyle.genres(type=="movie").map { it.first.toString() }.toSet()
                change(query.copy(type=type, genres=query.genres.filter { it.key in validGenres },
                    choices=query.choices - Facet.STUDIO, sort=if (query.sort=="box") "popular" else query.sort))
                filterMenu(null, onType = true) // the pop-up stays, its tiles for the new type
            }
        }
        styleSegment(types, if (query.movie) 0 else 1)
        lateinit var people: View
        // Up from Directors & Cast goes back to the column the remote came down.
        val tiles = Facet.values().associateWith { f ->
            filterTile(f) { if (f == Facet.STUDIO || f == Facet.LANGUAGE) people.nextFocusUpId = it.id }
        }
        people = tiles.getValue(Facet.PEOPLE)
        val clear = if (set == 0) null else text(R.string.ex_clear_filters, SORT_SP, bold = true).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            includeFontPadding = false
            setPadding(dp(19), 0, dp(19), 0)
            background = face(HomeStyle.OPEN_TAB, HomeStyle.WHITE, PILL, gap = 3)
            val words = tint(HomeStyle.WHITE, HomeStyle.BLACK)
            setTextColor(words)
            setCompoundDrawablesRelative(getDrawable(R.drawable.ic_close)?.mutate()?.apply { setBounds(0, 0, dp(13), dp(13)) }, null, null, null)
            compoundDrawableTintList = words
            compoundDrawablePadding = dp(7)
            setOnFocusChangeListener { v, has -> v.grow(has, 1.03f).start() }
            // Type and Sort stay; the remote goes to Genre (this pill goes once nothing is set).
            setOnClickListener { change(ExploreQuery(type=query.type, sort=query.sort)); filterMenu(Facet.GENRE) }
            layoutParams = FrameLayout.LayoutParams(-2, dp(30), Gravity.CENTER_VERTICAL)
        }
        val badge = if (set == 0) null else text(getString(R.string.ex_active, set), HomeStyle.INFO, color = HomeStyle.BLACK).apply {
            typeface = heavyFace
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(10), 0, dp(10), 0)
            background = HomeStyle.pill(TUNGSTEN)
        }
        fun pair(a: Facet, b: Facet) = LinearLayout(this).apply {
            clipChildren = false
            addView(tiles.getValue(a), LinearLayout.LayoutParams(0, dp(TILE_H), 1f))
            addView(tiles.getValue(b), LinearLayout.LayoutParams(0, dp(TILE_H), 1f).apply { marginStart = dp(TILE_GAP) })
        }
        val page = column(Gravity.START).apply {
            setPadding(dp(POP_PAD), dp(18), dp(POP_PAD), dp(18))
            addView(popHeader(getString(R.string.ex_filters), back = false, after = badge, end = types), LinearLayout.LayoutParams(-1, dp(POP_HEAD_H)))
            addView(pair(Facet.GENRE, Facet.YEAR), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            addView(pair(Facet.STUDIO, Facet.LANGUAGE), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(TILE_GAP) })
            addView(people, LinearLayout.LayoutParams(-1, dp(TILE_H)).apply { topMargin = dp(TILE_GAP) })
            clear?.let { addView(popFooter(it), LinearLayout.LayoutParams(-1, dp(32)).apply { topMargin = dp(14) }) } // none: no empty strip
        }
        // The design's D-pad map, by name: by sight the remote could cross the pop-up or find nothing and stay.
        fun View.keys(up: View, down: View, left: View, right: View) {
            nextFocusUpId = up.id; nextFocusDownId = down.id; nextFocusLeftId = left.id; nextFocusRightId = right.id
        }
        val movies = types.getChildAt(0)
        val shows = types.getChildAt(1)
        val genre = tiles.getValue(Facet.GENRE)
        val year = tiles.getValue(Facet.YEAR)
        val language = tiles.getValue(Facet.LANGUAGE)
        val studio = tiles.getValue(Facet.STUDIO).takeIf { it.isFocusable } // off for shows with a person chosen
        movies.keys(movies, genre, movies, shows)
        shows.keys(shows, year, movies, shows)
        genre.keys(movies, studio ?: people, genre, year)
        year.keys(shows, language, genre, year)
        studio?.keys(genre, people, studio, language)
        language.keys(year, people, studio ?: language, language)
        people.keys(studio ?: language, clear ?: people, people, people)
        clear?.keys(people, clear, clear, clear)
        showPage(page, back = null, focus = if (onType) (if (query.movie) movies else shows)
            else tiles.getValue(at ?: Facet.GENRE).takeIf { it.isFocusable } ?: genre)
    }

    /**
     * One of the pop-up's filters (design 1): its name over its value and a chevron at its end (Directors & Cast says
     * Keyboard & Voice before it). A set one has the tungsten tally at its left and its value in tungsten; with the
     * remote on it, it lights inside the ring and grows a little ([focused] is told). Its colours follow it by state.
     */
    private fun filterTile(f: Facet, focused: (View) -> Unit): LinearLayout {
        val set = active(f)
        val icons = tint(if (set) TUNGSTEN else HomeStyle.LABEL_GREY, HomeStyle.WHITE)
        fun <T : View> T.follow() = apply { isDuplicateParentStateEnabled = true }
        fun icon(image: Int) = ImageView(this).follow().apply { setImageResource(image); imageTintList = icons }
        return LinearLayout(this).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            background = face(HomeStyle.AVATAR, HomeStyle.TRACK, dp(10).toFloat(), bar = set)
            addView(column(Gravity.START).follow().apply {
                addView(text(title(f), HomeStyle.INFO).follow().apply {
                    includeFontPadding = false
                    setTextColor(tint(if (set) HomeStyle.PLOT else HomeStyle.LABEL_GREY, HomeStyle.WHITE))
                })
                addView(text(value(f), TILE_VALUE_SP, bold = true).follow().apply {
                    includeFontPadding = false
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(tint(if (set) TUNGSTEN else HomeStyle.PLOT, if (set) TUNGSTEN else HomeStyle.WHITE))
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
            if (f == Facet.PEOPLE) {
                addView(text(R.string.ex_keyboard_voice, HomeStyle.INFO).follow().apply {
                    includeFontPadding = false
                    setTextColor(tint(HomeStyle.LABEL_GREY, HomeStyle.PLOT))
                })
                addView(icon(R.drawable.ic_mic), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginStart = dp(8) })
            }
            addView(icon(R.drawable.ic_chevron_end).apply { imageTintList = tint(TEXT_2, HomeStyle.WHITE) }, // D06
                LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginStart = dp(8) })
            // People on Shows comes from the person's credits, which don't name a network.
            val enabled = query.movie || query.person == null || f != Facet.STUDIO
            isFocusable = enabled
            alpha = if (enabled) 1f else .38f
            setOnFocusChangeListener { v, has -> v.grow(has, 1.02f).start(); if (has) focused(v) }
            setOnClickListener { open(f) }
        }
    }

    /**
     * A pop-up control's face (design 1), made once and switched by state: [rest] rounded by [radius] px; with the
     * remote on it [lit], inside the 3 dp focus ring [gap] dp outside its edge (whatever holds it must not clip it).
     * [bar]: a set filter's tungsten tally down its left side.
     */
    private fun face(rest: Int, lit: Int, radius: Float, gap: Int = 0, bar: Boolean = false): Drawable {
        val out = dp(gap + RING_W)
        fun state(fill: Int, ring: Boolean): Drawable {
            val parts = mutableListOf<Drawable>(GradientDrawable().apply { setColor(fill); cornerRadius = radius })
            if (bar) parts += GradientDrawable().apply {
                setColor(TUNGSTEN)
                val r = dp(3).toFloat()
                cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
            }
            if (ring) parts += GradientDrawable().apply { setStroke(dp(RING_W), HomeStyle.RING_COLOR); cornerRadius = radius + out - dp(RING_W) / 2f }
            return LayerDrawable(parts.toTypedArray()).apply {
                if (bar) { setLayerWidth(1, dp(4)); setLayerGravity(1, Gravity.START); setLayerInsetTop(1, dp(9)); setLayerInsetBottom(1, dp(9)) }
                if (ring) setLayerInset(parts.lastIndex, -out, -out, -out, -out)
            }
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), state(lit, ring = true))
            addState(intArrayOf(), state(rest, ring = false))
        }
    }

    /** A pop-up colour by state: [ticked] on a chosen option, [lit] with the remote on it (or on its tile), else [rest]. */
    private fun tint(rest: Int, lit: Int, ticked: Int = lit) = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(ticked, lit, rest))

    /**
     * A segment (design 1: Movies | Shows, Match All | Any): pills on a dark track, [compact] ones narrower; OK on one
     * runs [pick] with its place. [styleSegment] lights the chosen one.
     */
    private fun segment(names: List<Int>, compact: Boolean, pick: (Int) -> Unit) = LinearLayout(this).apply {
        background = HomeStyle.pill(HomeStyle.AVATAR)
        setPadding(dp(3), dp(3), dp(3), dp(3))
        clipChildren = false
        clipToPadding = false
        names.forEachIndexed { i, name ->
            addView(text(name, SORT_SP, bold = true).apply {
                id = View.generateViewId()
                gravity = Gravity.CENTER
                isFocusable = true
                includeFontPadding = false
                minWidth = dp(if (compact) 56 else 72)
                setPadding(dp(if (compact) 14 else 16), 0, dp(if (compact) 14 else 16), 0)
                setOnFocusChangeListener { v, has -> v.grow(has, 1.03f).start() }
                setOnClickListener { pick(i) }
            }, LinearLayout.LayoutParams(-2, dp(26)).apply { if (i > 0) marginStart = dp(4) })
        }
    }

    /** A segment's [chosen] pill in tungsten with black words; the others grey words, lit with the remote on them. */
    private fun styleSegment(track: LinearLayout, chosen: Int) {
        for (i in 0 until track.childCount) (track.getChildAt(i) as TextView).let { b ->
            val on = i == chosen
            b.background = face(if (on) TUNGSTEN else 0, if (on) TUNGSTEN else HomeStyle.TRACK, PILL, gap = 2)
            if (on) b.setTextColor(HomeStyle.BLACK) else b.setTextColor(tint(HomeStyle.PLOT, HomeStyle.WHITE))
            b.typeface = if (on) heavyFace else semiBold
        }
    }

    /**
     * A pop-up page's top line (design 1): a [back] chevron on a filter's own page, its [title] with [after] beside
     * it, and [end] at its right.
     */
    private fun popHeader(title: String, back: Boolean, after: View?, end: View?) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        // The chevron that points to the end, turned to point back.
        if (back) addView(ImageView(this@ExploreScreen).apply {
            setImageResource(R.drawable.ic_chevron_end); scaleX = -1f; imageTintList = ColorStateList.valueOf(HomeStyle.PLOT)
        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(10) })
        addView(text(title, POP_TITLE_SP, color = HomeStyle.WHITE).apply {
            typeface = heavyFace
            letterSpacing = -0.02f
            includeFontPadding = false
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(-2, -2))
        after?.let { addView(it, LinearLayout.LayoutParams(-2, dp(22)).apply { marginStart = dp(10) }) }
        addView(View(this@ExploreScreen), LinearLayout.LayoutParams(0, 0, 1f))
        end?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) }) }
    }

    /** A pop-up page's foot (design 1): [start] at its left, with its own place in a frame (no remote-key hints). */
    private fun popFooter(start: View) = FrameLayout(this).apply { clipChildren = false; addView(start) }

    /** The hero (with its buttons) and the wash go with the catalogue; typed words, the keys and the people picker hide them and close the pop-up. */
    protected fun showCatalogueControls(on: Boolean) {
        infoPanel.visibility = if (on) View.VISIBLE else View.GONE
        wash.visibility = infoPanel.visibility
        washBack.visibility = infoPanel.visibility
        if (on) return showUnseen()
        closeMenu(focusButton = false)
        preview?.stop()
        // Lookups for a hero no one sees wait until it's back: the film comes back with it.
        pending?.let {
            main.removeCallbacks(it)
            pending = null
            unseen = shown
            shown = null
        }
    }

    /** Replay the pending title when the hero returns, even if focus stays on a pill. */
    protected fun showUnseen() { unseen?.let(::showInfo) }

    /** How many filters are set ("Filters · 2 ›") and Sort's name, after any change to the filters or the sort. */
    private fun updatePanel() {
        if (!::filters.isInitialized) return // a list's screen: no filters, its own Sort
        val set = Facet.values().count(::active) // Genre counts once however many genres; type and sort don't count
        // One filter with one value is named; more are counted.
        val only = Facet.values().singleOrNull(::active)?.takeIf { it != Facet.GENRE || query.genres.size == 1 }
        filters.value.text = "· ${only?.let(::value) ?: set}"
        filters.value.visibility = if (set == 0) View.GONE else View.VISIBLE
        styleFilters()
        fitPills(filters.view, dp(LIST_BLOCK_W), listOf(filters.value), listOf(filters.key))
        fitSort(sortLabel())
    }

    private fun active(f: Facet) = query.without(f) != query &&
        !(query.person != null && !query.movie && f == Facet.STUDIO)

    private fun change(q: ExploreQuery) {
        query = query.afterFilterEdit(q)
        invalidateCatalogue()
        updatePanel()
        main.postDelayed(delayed, 300)
    }

    /** [f]'s list as a page of the Filters pop-up ([heroChoose]). */
    private fun chooseNear(f: Facet, options: List<String>, checked: Int = -1, focus: Int = maxOf(checked, 0), name: String = title(f),
                           back: (() -> Unit)? = null, right: ((Int) -> (() -> Unit)?)? = null, extra: View? = null, foot: View? = null,
                           stay: Boolean = false, checkedRows: Set<Int> = emptySet(), shown: (List<TextView>) -> Unit = {},
                           columns: Int = if (right != null) 1 else 3, pick: (Int)->Unit) =
        heroChoose(f, name, options, checked, focus, checkedRows, right, back, extra, foot, stay, shown, columns, pick)

    /** The pop-up's filter last used: Back from the posters it narrowed goes back to it. */
    private var lastOpened: Facet? = null

    /** Back from the posters: the pop-up again, on the filter last used (or the first set), while any is set. */
    protected fun reopenLastFilter(): Boolean {
        val f = lastOpened?.takeIf(::active) ?: Facet.values().firstOrNull(::active) ?: return false
        filterMenu(f)
        return true
    }

    private fun open(f: Facet) {
        lastOpened = f
        when(f) {
            Facet.PEOPLE -> lookup("person")
            Facet.GENRE -> {
                if (genreNames.isNotEmpty()) return genrePicker(genreNames.toList())
                val media = query.media
                val page = pageToken // the pop-up as it was: another page opened meanwhile keeps the remote
                background({ Tmdb.genres(media) }) { answer ->
                    if (query.media == media && hasWindowFocus() && menuOpen && page == pageToken) answer.fold({ list ->
                        genreNames = list.toMap()
                        genrePicker(list)
                    }, { failedPage(f, it) { open(f) } })
                }
            }
            Facet.YEAR -> years()
            else -> {
                val options = options(f)
                // Studios' long names ("DreamWorks Animation") get two wide columns; Network and Language keep three.
                chooseNear(f, listOf(getString(R.string.filter_all)) + options.map { it.label },
                    options.indexOfFirst { it.key == query.choices[f]?.key }+1,
                    columns = if (f == Facet.STUDIO && query.movie) 2 else 3) { index ->
                    val option = options.getOrNull(index - 1)
                    change(if (option == null) query.without(f) else query.copy(choices = query.choices + (f to option)))
                }
            }
        }
    }

    /**
     * The pop-up's Genre page (design 1): Match All | Any at its top right, then the genres with tick boxes, three
     * across, and what is ticked along its foot. It stays open while genres are ticked, changing its tiles in place,
     * and the results behind it update live.
     */
    private fun genrePicker(list: List<Pair<Int,String>>) {
        fun ticked(i: Int) = if (i == 0) query.genres.isEmpty() else query.genres.any { it.key == list[i - 1].first.toString() }
        var rows = emptyList<TextView>()
        val summary = text("", SORT_SP).apply {
            includeFontPadding = false
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL)
        }
        lateinit var match: LinearLayout
        fun refresh() {
            styleSegment(match, if (query.any) 1 else 0)
            rows.forEachIndexed { i, row -> row.isSelected = ticked(i); styleTile(row) }
            val none = query.genres.isEmpty()
            summary.text = if (none) getString(R.string.row_all_genres) else getString(R.string.ex_selected, query.genres.size, value(Facet.GENRE))
            summary.setTextColor(if (none) HomeStyle.LABEL_GREY else TUNGSTEN)
            summary.typeface = if (none) medium else semiBold
        }
        match = segment(listOf(R.string.filter_all, R.string.ex_any), compact = true) { i ->
            if (query.any != (i == 1)) { change(query.copy(any = i == 1)); refresh() }
        }
        val all = match.getChildAt(0)
        val any = match.getChildAt(1)
        val matching = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            addView(text(R.string.ex_match, SORT_SP, color = HomeStyle.LABEL_GREY).apply { includeFontPadding = false }, wrap().apply { marginEnd = dp(10) })
            addView(match)
        }
        // Opens on the first ticked genre, so flipping a pair to Any or adding one is a few presses away.
        val names = listOf(getString(R.string.filter_all)) + list.map { it.second }
        chooseNear(Facet.GENRE, names, extra = matching, foot = summary, stay = true,
            focus = names.indices.firstOrNull { it > 0 && ticked(it) } ?: 0, checkedRows = names.indices.filter(::ticked).toSet(),
            shown = { tiles ->
                rows = tiles
                refresh()
                // The design's map: Up from the first two columns is Match's All, from the third its Any; Down from
                // All is the second column, from Any the third.
                tiles.take(3).forEachIndexed { c, tile -> tile.nextFocusUpId = (if (c == 2) any else all).id }
                all.nextFocusUpId = all.id; all.nextFocusLeftId = all.id; all.nextFocusRightId = any.id
                all.nextFocusDownId = tiles[minOf(1, tiles.lastIndex)].id
                any.nextFocusUpId = any.id; any.nextFocusRightId = any.id; any.nextFocusLeftId = all.id
                any.nextFocusDownId = tiles[minOf(2, tiles.lastIndex)].id
            }) { i ->
            val pick = list.getOrNull(i - 1)?.let { Pick(it.first.toString(), it.second) }
            change(when {
                pick == null -> query.without(Facet.GENRE)
                // By id: a More tile's genre has its English name ([ExploreQuery.forRow]), this list TMDb's in the app's language.
                query.genres.any { it.key == pick.key } -> query.copy(genres = query.genres.filter { it.key != pick.key })
                else -> query.copy(genres = query.genres + pick)
            })
            refresh()
        }
    }

    /** The Year page; [at]: the row the remote starts on, when Back comes out of one of its lists. */
    private fun years(at: Int? = null) {
        val now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val decades = (now/10*10 downTo 1970 step 10).toList()
        fun set(low: Int?, high: Int, label: String) = change(query.copy(choices = query.choices +
            (Facet.YEAR to Pick("${low ?: ""}:$high",label))))
        // Back steps out one list at a time: a decade's years to its decades, To to From, From to the Year list.
        fun singles(name: String, decade: Int, low: Int = decade, back: () -> Unit, done: (Int) -> Unit) {
            val list = (minOf(now,decade+9) downTo maxOf(decade,low)).toList()
            chooseNear(Facet.YEAR,list.map(Int::toString),name = name,back = back,columns = 1) { done(list[it]) }
        }
        // Custom Range: decades first (OK takes the decade's first or last year, Right opens its years), not ~125 rows.
        fun yearFrom(name: String, low: Int, end: Boolean, back: () -> Unit, done: (Int) -> Unit) {
            val tens = (now/10*10 downTo low/10*10 step 10).toList()
            chooseNear(Facet.YEAR, tens.map { "${it}–${it+9}" }, name = name, back = back,
                right = { i -> { singles(name, tens[i], low, back = { yearFrom(name, low, end, back, done) }, done) } }) { i ->
                done(if (end) minOf(now, tens[i]+9) else maxOf(low, tens[i]))
            }
        }
        fun range() {
            yearFrom(getString(R.string.ex_from), 1900, end = false, back = { years(decades.size+2) }) { a ->
                yearFrom(getString(R.string.ex_to), a, end = true, back = { range() }) { b -> set(a,b,"$a–$b") }
            }
        }
        // The choice in use is ticked, All too when there's none (as Genre's): one year ticks its decade, a range Custom Range.
        val chosen = query.choices[Facet.YEAR]?.key?.split(":")
        val checked = when {
            chosen == null -> 0
            chosen[0].isEmpty() -> decades.size+1
            else -> (decades.indexOfFirst { d -> chosen == listOf("$d","${d+9}") ||
                (chosen[0] == chosen[1] && chosen[0].toInt()/10*10 == d) } + 1).takeIf { it > 0 } ?: decades.size+2
        }
        chooseNear(Facet.YEAR,listOf(getString(R.string.filter_all)) + decades.map { "${it}–${it+9}" } +
            listOf(getString(R.string.ex_before),getString(R.string.ex_range)),checked,focus = at ?: checked,
            right = { i -> decades.getOrNull(i-1)?.let { d -> { singles(title(Facet.YEAR), d, back = { years(i) }) { set(it,it,it.toString()) } } } }) { i ->
            when(i) {
                0 -> change(query.without(Facet.YEAR))
                decades.size+1 -> set(null,1969,getString(R.string.ex_before))
                decades.size+2 -> range()
                else -> decades[i-1].let { set(it,it+9,"$it–${it+9}") }
            }
        }
    }

    private fun options(f: Facet): List<Pick> = when(f) {
        // TMDb: 1632 is Lionsgate (The Hunger Games, John Wick), 35 the older "Lions Gate Films"; either matches.
        Facet.STUDIO -> if (query.movie) listOf(Pick(HomeStyle.A24_COMPANY.toString(),"A24"),Pick("420","Marvel Studios"),Pick("3","Pixar"),
            Pick("2","Walt Disney Pictures"),Pick("174","Warner Bros."),Pick("33","Universal Pictures"),Pick("4","Paramount Pictures"),
            Pick("521","DreamWorks Animation"),Pick(STUDIO_GHIBLI,"Studio Ghibli"),Pick("1632|35","Lionsgate"),Pick("3172","Blumhouse"),
            // A-507: the streamers' and newer studios. Netflix and its two film arms; Sony is Columbia, Sony Pictures and its
            // animation; Amazon Studios and Amazon MGM Studios; Apple Studios; NEON.
            Pick("178464|145174|171251","Netflix"),Pick("5|34|2251","Sony Pictures"),Pick("20580|210099","Amazon MGM Studios"),
            Pick("194232","Apple Studios"),Pick("90733","Neon"))
            else HomeStyle.platforms.map { Pick(it.networks,it.name) }
        Facet.LANGUAGE -> listOf("en","ko","ja","es","fr","hi","de","it","pt","ar","zh").map { Pick(it,Locale.forLanguageTag(it).displayLanguage) }
        else -> emptyList()
    }

    protected fun invalidateCatalogue() {
        generation++
        main.removeCallbacks(delayed)
        pending?.let(main::removeCallbacks)
        pending = null
        shown = null // a new catalogue's first title fills the hero afresh
    }

    /** A title's page or save couldn't be reached. */
    private fun toastFailure() = Toast.makeText(this,R.string.ex_unavailable,Toast.LENGTH_SHORT).show()

    protected fun clearGrid() {
        browsed = null
        plannedGridLines = 0
        invalidateCatalogue()
        catalogueCards.forEach { it.unload() }
        catalogueCards.clear()
        loadedBand = -1
    }

    internal fun forgetRailPoster(card: MediaCardView) {
        card.unload()
        catalogueCards.remove(card)
    }

    /** Close the one gap, retaining the neighbours' loaded pictures and their focus targets. */
    protected fun removeWatchlistPoster(index: Int, previousFocus: Int): Boolean {
        val total = shownWatchlist?.items?.size ?: return false
        if (index !in catalogueCards.indices || catalogueCards.size < 2) return false
        val selected = if (previousFocus < 0) index else previousFocus
        val focus = minOf(catalogueCards.size - 2, selected - if (index < selected) 1 else 0)
        val cols = columns(SearchLayout.COLUMNS)
        val descendants = results.descendantFocusability
        results.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val removed = catalogueCards.removeAt(index)
        removed.unload()
        (removed.parent as LinearLayout).removeView(removed)
        val lastRow = catalogueCards.size / cols // the last index before the removal
        for (i in index / cols..lastRow) {
            val row = results.getChildAt(i) as LinearLayout
            if (i < lastRow) {
                val next = results.getChildAt(i + 1) as LinearLayout
                val moved = next.getChildAt(0) as MediaCardView
                next.removeViewAt(0)
                (moved.layoutParams as LinearLayout.LayoutParams).marginStart = dp(WIDE_GAP)
                row.addView(moved)
                if (i == 0 && sortButton.view.visibility == View.VISIBLE) moved.nextFocusUpId = sortButton.view.id
                if (i == loadedBand + 2) moved.load() else if (i == loadedBand - 3) moved.unload()
            }
            if (row.childCount == 0) results.removeView(row)
            else (row.getChildAt(0).layoutParams as LinearLayout.LayoutParams).marginStart = dp(RING_ROOM / 2)
        }
        catalogueCards.last().nextFocusRightId = catalogueCards.last().id
        plannedGridLines = if (catalogueCards.size < total) (total + cols - 1) / cols else 0
        results.descendantFocusability = descendants
        catalogueCards[focus].requestFocus()
        resultsScroll.scrollTo(0, focus / cols * gridStep)
        return true
    }

    /**
     * A-731: Search's grid follows Text and Poster Size as Home's rows do: at Large (115%) each poster grows by about as
     * much, so fewer fit (9 across become 8, 5 while typing become 4). A list keeps its nine (its 100% hero is laid out for them).
     */
    private fun columns(normal: Int) = if (letterboxdList || aiSearch) normal else Math.round(normal / grow).coerceAtLeast(1)

    /** The grid's width: between the page's sides; while typing, the results area less the page's right margin. */
    private val gridWidth get() = if (wide) resources.displayMetrics.widthPixels - 2 * dp(SearchLayout.SIDE)
        else resultsScroll.layoutParams.width - dp(GRID_RIGHT)

    /** The catalogue was built for the other arrangement (the keys opened or closed over it): build it again. */
    protected fun gridOutOfDate() = gridWide != null && gridWide != wide

    /** A list's owner and count after its name, as a heading's detail: the small dot between them (design rule 4). */
    protected fun countAfterName(detail: CharSequence) {
        count.text = if (detail.isEmpty()) "" else android.text.SpannableStringBuilder(DOT).append(detail)
    }

    /** A sectioned list uses the name line for the first heading and puts the count above Sort. */
    protected fun sectionLayout(mixed: Boolean) {
        blurParts = mixed && Settings.blurThumbnails(this)
        val shift = if (mixed) -dp(SearchLayout.LIST_HEADING) else 0
        infoPanel.translationY = shift / grow
        listName.visibility = if (mixed) View.GONE else View.VISIBLE
        val heading = count.parent as LinearLayout
        heading.translationY = if (mixed) dp(196 - 12 + SearchLayout.LIST_HEADING).toFloat() else 0f
        val controls = sortButton.view.parent as View
        controls.translationX = if (mixed) dp(SearchLayout.SIDE - CARDS_BLOCK_X).toFloat() else 0f
        controls.translationY = if (mixed) dp(218 - CARDS_BLOCK_TOP - LIST_BAND_H - LIST_BLOCK_GAP).toFloat() else 0f
        infoFaces.visibility = if (mixed) View.GONE else View.VISIBLE
        // With no cast row under it, a mixed list's plot keeps its fifth line.
        infoOverview.maxLines = if (mixed) 5 else SEARCH_PLOT_LINES
        infoOverview.layoutParams = infoOverview.layoutParams.apply { height = dp(if (mixed) 106 else 96) }
        val top = if (mixed) SearchLayout.LIST_GRID_TOP else SearchLayout.LIST_GRID_TOP + SearchLayout.LIST_HEADING
        resultsScroll.layoutParams = (resultsScroll.layoutParams as FrameLayout.LayoutParams).apply {
            topMargin = (dp(top) / grow).toInt() - dp(RING_ROOM)
        }
        results.setPadding(0, 0, 0, dp(if (mixed) 160 else 32))
    }

    private fun sectionTop(band: View): Int {
        val header = results.getChildAt(results.indexOfChild(band) - 1) as? TextView
        return ((header ?: band).top - dp(RING_ROOM)).coerceAtLeast(0)
    }

    private fun sectionImages(rows: List<LinearLayout>, at: Int, keep: Int = -1) {
        for (i in at - 2..at + 2) {
            if (keep >= 0 && kotlin.math.abs(i - keep) <= 2) continue
            val row = rows.getOrNull(i) ?: continue
            for (j in 0 until row.childCount) {
                val card = row.getChildAt(j) as? MediaCardView ?: continue
                if (keep >= 0) card.unload() else card.load()
            }
        }
    }

    private fun watchPartMenu(title: WatchTitle, list: Watchlist) {
        val label = "${title.name} · ${partLabel(requireNotNull(title.part))}"
        choose(label, listOf(getString(R.string.remove_watchlist), getString(R.string.add_to_a_watchlist)), header = false, guideMenu = true) {
            if (it == 0) {
                Settings.watchlists(this).toggle(list.name, title)
                toast(getString(R.string.removed_from_liked_list, list.name))
                refreshCatalogue()
            } else saveToWatchlist(title, ::refreshCatalogue)
        }
    }

    /** Shared poster geometry, cards and title actions. A paged section inserts before its footer. */
    internal inner class PosterGrid {
        private val watchlist = shownWatchlist
        val sections = watchlist?.takeIf { it.mixed }?.sectionCounts()
        // Only card rows count toward the image window. Section headings are separate children.
        val sectionRows = sections?.let { ArrayList<LinearLayout>() }
        private var section = 0
        private val g = generation
        val wall = wide // this grid's arrangement, whatever happens to the page while its pages load
        val cols = columns(if (wall) SearchLayout.COLUMNS else COLUMNS)
        val gap = dp(if (wall) WIDE_GAP else GRID_GAP)
        val rowGap = dp(if (wall) WIDE_GAP else GRID_ROW_GAP) + captionRoom
        val width = ((gridWidth - (cols - 1) * gap) / cols).coerceAtLeast(dp(48))
        init { gridStep = width * 3 / 2 + rowGap; gridWide = wall }

        /** Uniform poster lines, including Ask AI's grid. Keep only two lines each side of the remote loaded. */
        fun loadWindow(previous: Int, at: Int) {
            if (previous >= 0) for (i in maxOf(0, previous - 2) * cols until minOf(catalogueCards.size, (previous + 3) * cols)) {
                if (kotlin.math.abs(i / cols - at) > 2) catalogueCards[i].unload()
            }
            for (i in maxOf(0, at - 2) * cols until minOf(catalogueCards.size, (at + 3) * cols)) catalogueCards[i].load()
        }

        /**
         * ChadFlix: [gone] leave the grid; the posters after them close up, band by band, as [removeWatchlistPoster] does. The
         * remote stays on its poster, or goes to the next one when its own leaves; while that poster changes bands the grid
         * itself holds the focus, so nothing else on the page takes it.
         */
        fun leave(gone: Set<MediaCardView>) {
            val bands = catalogueCards.map { it.parent as LinearLayout }.distinct()
            val kept = catalogueCards.filterNot { it in gone }
            val focused = catalogueCards.firstOrNull { it.isFocused }
            val at = catalogueCards.indexOf(focused)
            val target = if (focused == null || focused !in gone) focused
                else catalogueCards.drop(at + 1).firstOrNull { it !in gone } ?: catalogueCards.take(at).lastOrNull { it !in gone }
            val moves = target != null && bands.indexOf(target.parent) != kept.indexOf(target) / cols
            if (moves) { results.isFocusable = true; results.requestFocus() }
            else if (target !== focused) target?.requestFocus()
            for (card in gone) { card.unload(); (card.parent as ViewGroup).removeView(card) }
            catalogueCards.removeAll(gone)
            for ((i, band) in bands.withIndex()) {
                for (next in bands.drop(i + 1)) while (band.childCount < cols && next.childCount > 0) {
                    val card = next.getChildAt(0)
                    next.removeViewAt(0)
                    band.addView(card)
                }
                for (c in 0 until band.childCount) (band.getChildAt(c).layoutParams as LinearLayout.LayoutParams).marginStart =
                    if (c > 0) gap else dp(RING_ROOM / 2)
                if (wall && i == 0 && sortButton.view.visibility == View.VISIBLE) for (c in 0 until band.childCount) band.getChildAt(c).nextFocusUpId = sortButton.view.id
            }
            val emptied = bands.filter { it.childCount == 0 }
            emptied.forEach(results::removeView)
            if (plannedGridLines > 0) plannedGridLines = maxOf(results.childCount, plannedGridLines - emptied.size) // the position rail
            if (wall) catalogueCards.last().let { it.nextFocusRightId = it.id }
            if (moves) { target?.requestFocus(); results.isFocusable = false }
            loadWindow(-1, loadedBand.coerceAtLeast(0))
        }

        /** [firstTile] in the first poster's place; the posters follow it in the same row. */
        fun addTile(card: MediaCardView) {
            card.id = View.generateViewId()
            card.nextFocusRightId = card.id
            card.nextFocusUpId = sortButton.view.id
            catalogueCards += card
            results.addView(LinearLayout(this@ExploreScreen).apply {
                clipChildren = false; clipToPadding = false
                addView(card, LinearLayout.LayoutParams(card.widthPx, card.heightPx).apply { marginStart = dp(RING_ROOM / 2) })
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(RING_ROOM); bottomMargin = rowGap })
        }

        @JvmOverloads fun add(meta: Meta, at: Int = results.childCount, focusIndex: Int = 0, rail: HorizontalCardRail? = null,
                railWidth: Int = width, railHeight: Int = railWidth * 3 / 2): MediaCardView {
            val saved = meta.savedPart
            val still = saved?.part?.episode != null
            val cellWidth = if (still) railWidth * 2 + gap else railWidth
            val cellHeight = if (still) cellWidth * 9 / 16 else railHeight
            var position = at
            if (sections != null) {
                val next = saved?.section ?: R.string.section_titles
                if (section != next) {
                    section = next
                    results.addView(text("", HomeStyle.ROW_TITLE, bold = true, color = HomeStyle.WHITE).apply {
                        text = partHeading(getString(next), sections.getValue(next).toString())
                    }, position++, LinearLayout.LayoutParams(-2, dp(28)).apply {
                        marginStart = dp(RING_ROOM / 2); topMargin = if (at == 0) dp(RING_ROOM) else rowGap
                    })
                }
            }
            var row = rail?.strip ?: results.getChildAt(position - 1) as? LinearLayout
            if (row == null || rail == null && (row.getChildAt(0) !is MediaCardView || row.childCount == (if (still) cols / 2 else cols))) {
                // Home's ring sits just outside each card: the row lets it draw there.
                row = LinearLayout(this@ExploreScreen).apply { clipChildren = false; clipToPadding = false }.also {
                    sectionRows?.add(it)
                    it.setPadding(0, 0, 0, captionRoom)
                    results.addView(it, position, LinearLayout.LayoutParams(-2,-2).apply {
                        if (position == 0) topMargin = dp(RING_ROOM)
                        bottomMargin = rowGap - captionRoom
                    })
                }
            }
            val band = row
            val column = band.childCount
            val listed = meta.letterboxdPoster?.picture ?: meta.poster
            val poster = Images.shownPoster(meta.id, listed) // never a rated one; what's saved from here keeps [listed]
            val card = MediaCardView(this@ExploreScreen,meta.name,poster,null,widthPx = cellWidth,heightPx = cellHeight,
                dimAlpha = 0f,fadeIn = false,home = true).apply {
                if (!aiSearch) posterFallback = meta.letterboxdPoster?.wrapper
                saved?.part?.let(::showPart)
                if (watchlist != null) bindWatchState(this, meta)
                // ChadFlix: "In Cinemas" or "Watched" (a Letterboxd list, a watchlist, a filmography)
                else CinemaOnly.mark(this, meta.type, meta.id)
            }
            val bandIndex = sectionRows?.lastIndex ?: (catalogueCards.size / cols)
            if (wall) { // the list-page layout
                card.tag = meta
                if (rail == null && bandIndex == 0 && sortButton.view.visibility == View.VISIBLE) card.nextFocusUpId = sortButton.view.id
                // Right on the last poster stays: Sort, beside the cast, is otherwise the nearest thing to its right.
                card.id = View.generateViewId()
                card.nextFocusRightId = card.id
                if (!aiSearch) catalogueCards.lastOrNull()?.nextFocusRightId = View.NO_ID
                else if (column > 0) band.getChildAt(column - 1).nextFocusRightId = card.id
            }
            if (catalogueCards.isEmpty() && focusIndex == 0) showInfo(meta)
            catalogueCards += card
            // The first column keeps RING_ROOM/2 at its left, inside the scroller's clip, for the ring.
            if (rail != null) rail.appendCard(card) else band.addView(card,LinearLayout.LayoutParams(cellWidth,cellHeight).apply { marginStart = if (column > 0) gap else dp(RING_ROOM / 2) })
            var resolving = false
            fun openTitle(id: String, save: Boolean) {
                // What's saved from here (Like, a watchlist, the title page, the player) keeps the listed poster, never only MetaHub's
                // guess; every card draws a rated one plain ([plainPoster]).
                if (save) holdMenu(WatchTitle(id,meta.type,meta.name,listed,meta.background).withMeta(meta))
                else startActivity(Intent(this@ExploreScreen,DetailsActivity::class.java).putExtra("id",id).putExtra("type",meta.type)
                    .putExtra("name",meta.name).putExtra("poster",listed).putExtra("background",Tmdb.savedBackdrop(meta.id) ?: meta.background).apply { // the kept title-free one first
                        if (watchlist != null) putExtra("fromHome", true).putExtra("logo", Images.logoFor(id))
                    })
            }
            fun resolve(save: Boolean) {
                if (aiSearch || watchlist != null || meta.id.startsWith("tt")) return openTitle(meta.id, save)
                // One lookup at a time (a second OK opened the title page twice); the poster dims while
                // the IMDb id is found (up to 6 s on a cold cache).
                if (resolving) return
                resolving = true
                card.alpha = RESOLVING_ALPHA
                background({ ExploreCatalogue.details(meta).optJSONObject("external_ids")?.text("imdb_id") }) { answer ->
                    resolving = false
                    card.alpha = 1f
                    if (generation != g) return@background
                    // A hold's picker opens wherever the remote went; only opening the title page waits for
                    // it to still be on this poster.
                    if (!save && (!card.hasFocus() || !hasWindowFocus())) return@background
                    val id = answer.getOrNull() ?: return@background toastFailure()
                    openTitle(id, save)
                }
            }
            if (saved != null && watchlist != null) {
                card.setOnClickListener { startActivity(guideIntent(saved)) }
                card.setOnLongClickListener { watchPartMenu(saved, watchlist); true }
                return card
            }
            card.setOnClickListener { resolve(false) }
            card.setOnLongClickListener {
                if (watchlist == null) resolve(true) // A-910: the poster menu, once the IMDb id is known
                else holdMenu(WatchTitle(meta.id, meta.type, meta.name, listed, meta.background).withMeta(meta),
                    first = watchlist.name, changed = ::refreshCatalogue)
                true
            }
            return card
        }
    }

    protected fun prioritizePosters(row: LinearLayout) {
        val selected = row.focusedChild as? MediaCardView ?: return
        Images.prioritizeRow(Array(row.childCount) { (row.getChildAt(it) as MediaCardView).posterRequest },
            row.indexOfChild(selected))
    }

    internal fun catalogue(listName: String = "", focusIndex: Int = 0, onPage: ((Int, Boolean) -> Unit)? = null) {
        val watchlist = shownWatchlist
        val g = generation
        val q = query
        val land = postersFirst.also { postersFirst = false }
        val from = currentFocus // the landing waits for the remote to still be here, as Sort's does
        updatePanel()
        val seen = mutableSetOf<String>()
        var next = 1
        var done = false
        var loading = false
        var failure: View? = null
        NotifyMe.solved(this) // the list or filter before this one is gone, and its message with it
        val grid = PosterGrid()
        browsed = grid to q
        val cols = grid.cols
        if (letterboxdList && watchlist == null) {
            if (catalogueCards.isEmpty()) results.removeAllViews() // dismiss Try Again
            else results.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS // Down mustn't enter the old order
        }
        fun more() {
            if (loading || done || generation != g) return
            loading = true
            val list = shownWatchlist
            val offset = if (next == 1) 0 else catalogueCards.size
            // My Lists' own titles are in memory: no wait behind the lookups every screen shares the pool for.
            background({ list?.page(offset, focusIndex) ?: page(q, next) }, if (ownTitles) java.util.concurrent.Executor { it.run() } else pool) { result ->
                if (generation != g) return@background
                loading = false
                if (list !== shownWatchlist) return@background more()
                // Removing a focused grid gives Sort temporary focus. Preserve the pre-edit target.
                val restoreCard = (watchlist != null || ownTitles) && results.hasFocus()
                // Retain just the visible slots, never the old cards or their focus and click handlers.
                val previous = if (next == 1 && letterboxdList && watchlist == null && catalogueCards.isNotEmpty())
                    List(minOf(2 * cols, catalogueCards.size)) { catalogueCards[it].displayedBitmap } else emptyList()
                if (next == 1) {
                    if (letterboxdList) {
                        if (watchlist == null) {
                            results.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
                            resultsScroll.scrollTo(0, 0)
                            lastPoster = null
                            if (result.getOrNull()?.metas.orEmpty().none { !Stremboxd.expired(it.id) }) clearListHero("")
                        }
                        catalogueCards.forEach { it.unload() }
                        catalogueCards.clear()
                        loadedBand = -1
                    }
                    results.removeAllViews()
                }
                val names = genreNames.ifEmpty { if (Locale.getDefault().language == "en") HomeStyle.genres(q.movie).toMap() else emptyMap() }
                result.fold({ page ->
                    val reachable = minOf(page.count, 500 * 20) // TMDb's last accessible page is 500.
                    plannedGridLines = if (reachable > 0 && !page.last) 1 + (reachable - 1) / cols else 0
                    failure?.let { results.removeView(it); NotifyMe.solved(this) }
                    failure = null
                    if (next == 1 && page.metas == null) ExploreCatalogue.warmPeople(q.movie) // the Directors & Cast pop-up's list, built ahead
                    done = page.last
                    next = page.nextOffset ?: (next + 1)
                    val before = catalogueCards.size
                    if (before == 0) firstTile(grid.width, grid.width * 3 / 2)?.let { (tile, look) ->
                        grid.addTile(tile)
                        tile.setOnFocusChanged { has ->
                            look(if (has) 2 else 0)
                            if (has) {
                                grid.loadWindow(loadedBand, 0)
                                loadedBand = 0
                                resultsScroll.scrollTo(0, 0)
                            }
                        }
                    }
                    fun addFilm(meta: Meta) {
                        // Watchlists already enforce membership by type and ID, and may mix movies and shows. My Lists' own
                        // titles are each one poster too, two seasons of a show with its id included.
                        if (watchlist == null && ((letterboxdList && Stremboxd.expired(meta.id)) || !seen.add(meta.id) && !ownTitles)) return
                        val card = grid.add(meta, focusIndex = focusIndex)
                        val sectionIndex = grid.sectionRows?.lastIndex ?: -1
                        card.setOnFocusChanged { has ->
                            if (has) {
                                showInfo(meta)
                                val band = card.parent as LinearLayout
                                val bandIndex = if (sectionIndex >= 0) sectionIndex else results.indexOfChild(band)
                                if (bandIndex != loadedBand) {
                                    val previous = loadedBand
                                    loadedBand = bandIndex
                                    if (grid.sectionRows != null) {
                                        sectionImages(grid.sectionRows, previous.coerceAtLeast(0), bandIndex)
                                        sectionImages(grid.sectionRows, bandIndex)
                                    } else {
                                        grid.loadWindow(previous, bandIndex)
                                        if (letterboxdList && watchlistName == null) prioritizePosters(band)
                                    }
                                }
                                // Mixed lists have two row heights and section headings. Keep the hero fixed.
                                if (!grid.wall) band.post { if (card.hasFocus()) resultsScroll.scrollTo(0,(band.top - dp(RING_ROOM)).coerceAtLeast(0)) }
                                else resultsScroll.scrollTo(0, if (grid.sections != null) sectionTop(band) else bandIndex * gridStep)
                                if (results.indexOfChild(band) >= results.childCount-2) more()
                            }
                        }
                        dressTitle(card, meta)
                        val row = if (sectionIndex >= 0) sectionIndex else (catalogueCards.lastIndex / cols)
                        val initial = if (sectionIndex >= 0) 0 else focusIndex / cols
                        if (kotlin.math.abs(row - (loadedBand.takeIf { it >= 0 } ?: initial)) <= 2)
                            card.load(previous.getOrNull(catalogueCards.lastIndex))
                    }
                    if (letterboxdList) page.metas?.let(CinemaOnly::note) // ChadFlix: so a list's (or watchlist's) films are marked once checked
                    page.metas?.forEach(::addFilm) ?: page.titles.forEach { json ->
                        addFilm(discoverMeta(json,"tmdb:${json.getInt("id")}",q.movie,names))
                    }
                    if (letterboxdList) {
                        // An add-on that ignores skip can repeat its full last page.
                        if (before == catalogueCards.size) done = true
                        else if (before > 0 && watchlistName == null) (results.focusedChild as? LinearLayout)?.let { prioritizePosters(it) }
                    }
                    onPage?.invoke(catalogueCards.size, done)
                    // A list takes the remote on entry or after an edit; a sort just picked leaves it on Sort (A-907).
                    if (before == 0 && (restoreCard || (letterboxdList && !holdsFocus()) || (land && currentFocus === from))) {
                        catalogueCards.getOrNull(focusIndex)?.let { card ->
                            card.requestFocus()
                            if (grid.sections != null || focusIndex >= cols) results.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                                override fun onPreDraw(): Boolean {
                                    results.viewTreeObserver.removeOnPreDrawListener(this)
                                    if (card.hasFocus()) resultsScroll.scrollTo(0, if (grid.sections != null)
                                        sectionTop(card.parent as View) else focusIndex / cols * gridStep)
                                    return true
                                }
                            })
                        }
                    }
                    if (before == catalogueCards.size && !done) more()
                    else if (catalogueCards.isEmpty() && letterboxdList) {
                        clearInfo()
                        val message = if (page.metas.orEmpty().any { Stremboxd.expired(it.id) }) getString(R.string.lbx_catalog_expired, listName)
                            else getString(R.string.lbx_no_films)
                        val empty = emptyState(message)
                        results.addView(empty)
                        if (!heroButton.requestFocus()) { empty.isFocusable = true; empty.requestFocus() }
                    } else if (catalogueCards.isEmpty()) emptySuggestions(g,q)
                }, {
                    if (catalogueCards.isEmpty()) clearInfo()
                    // One card for a failed page, whichever page. Retry on a later page asks for that page again and
                    // keeps the viewer's place; on the first it rebuilds the results, so the remote waits in the hero.
                    val message = if (letterboxdList) listUnavailable(listName) else getString(R.string.search_popular_unavailable)
                    // Titles to browse: the banner, whose OK leaves the remote where it was. None: the card in their place.
                    if (failure == null) failure = if (catalogueCards.isNotEmpty()) View(this).also { NotifyMe.problem(this, message) { more() } }
                    else problemAlone(message) {
                        heroButton.requestFocus()
                        refreshCatalogue()
                        if (letterboxdList && !heroButton.isShown) resultsScroll.requestFocus()
                    }.also {
                        results.addView(it, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(48) })
                        if (letterboxdList && !heroButton.isShown) it.requestFocus()
                    }
                })
            }
        }
        if (!letterboxdList && genreNames.isEmpty()) background({ Tmdb.genres(q.media).toMap() }) { answer ->
            if (query.media == q.media) answer.getOrNull()?.let { genreNames = it }
        }
        more()
    }

    /** A row in the panel's language for lists on the page: words (and a count) on the dark, a white pill focused. */
    protected fun listRow(label: String, value: String? = null, rest: Int = 0): LinearLayout {
        val key = text(label, HomeStyle.INFO, color = TEXT).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        val count = value?.let { text(it, HomeStyle.INFO, color = HomeStyle.LABEL_GREY).apply { isSingleLine = true } }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14),0,dp(14),0)
            addView(key, if (count == null) LinearLayout.LayoutParams(-2,-2) else LinearLayout.LayoutParams(0,-2,1f))
            count?.let { addView(it, LinearLayout.LayoutParams(-2,-2).apply { marginStart = dp(12) }) }
            rowFocus(rest = { if (rest != 0) HomeStyle.pill(rest) else null }, also = { on ->
                if (on) background = HomeStyle.pill(HomeStyle.WHITE)
                key.setTextColor(if (on) HomeStyle.BLACK else TEXT)
                key.typeface = if (on) semiBold else medium
                count?.setTextColor(if (on) FOCUSED_VALUE else HomeStyle.LABEL_GREY)
            })
        }
    }

    private fun emptySuggestions(g: Int,q: ExploreQuery) {
        clearInfo()
        results.addView(emptyState(R.string.discover_empty),
            // 2 dp in: the grid's first column keeps 2 for its ring, so this lines up with the title and the posters (36).
            LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(10); bottomMargin = dp(10); marginStart = dp(2) })
        val alternatives = Facet.values().filter(::active).map { getString(R.string.search_remove_query,title(it)) to q.without(it) } +
            if (!q.any && q.genres.size>1) listOf(getString(R.string.ex_match)+" · "+getString(R.string.ex_any) to q.copy(any=true)) else emptyList()
        alternatives.forEach { (name,alternative) ->
            background({
                var page = page(alternative, 1)
                // Filtered searches count the first page only. Director/writer lists already check a few pages.
                if (!page.filtered && page.count >= 0) page.count to false else {
                    var n = 1
                    var count = page.titles.size
                    while (alternative.person != null && !page.last && n < COUNT_PAGES && generation == g) {
                        page = page(alternative, ++n)
                        count += page.titles.size
                    }
                    count to !page.last
                }
            }) { answer ->
                if (g == generation) answer.getOrNull()?.takeIf { it.first>0 }?.let { (count, more) ->
                    results.addView(listRow(name, String.format(Locale.getDefault(), "%,d", count) + if (more) "+" else "").apply {
                        setOnClickListener { heroButton.requestFocus(); change(alternative) }
                    }, LinearLayout.LayoutParams(dp(380), dp(30)).apply { bottomMargin = dp(4) })
                }
            }
        }
    }

    /** Bind or clear the portrait when focus moves. */
    private fun loadFace(slot: LinearLayout, person: JSONObject?) {
        Images.load(person?.text("profile_path")?.let { "https://image.tmdb.org/t/p/w185$it" }, slot.getChildAt(0) as ImageView, dp(SearchLayout.CAST_FACE))
    }

    /**
     * The cast row every results page shares: four 64 x 84 dp places, 8 dp apart, that stay put while the remote moves.
     * Round faces and names only, no card or border behind them (owner, 2026-12-21).
     */
    private fun castFaces() = LinearLayout(this).apply {
        var over = dp(6) // the room over a face, and under it
        var under = dp(6)
        // The TV's larger text (1.15, 1.3): two lines of a name still fit the place. The gap under the face gives way first.
        if (resources.configuration.fontScale > 1f) {
            val spare = dp(84) - dp(SearchLayout.CAST_FACE) - 2 * text("", CAST_SP).paint.getFontMetricsInt(null)
            under = (spare - over).coerceIn(dp(2), dp(6))
            over = (spare - under).coerceIn(0, dp(6))
        }
        repeat(4) { i ->
            addView(column(Gravity.CENTER_HORIZONTAL).apply {
                clipChildren = true
                setPadding(0, over, 0, 0)
                addView(FaceView(this@ExploreScreen).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PLACEHOLDER) }
                    clipToOutline = true
                }, LinearLayout.LayoutParams(dp(SearchLayout.CAST_FACE), dp(SearchLayout.CAST_FACE)))
                addView(text("", CAST_SP, color = HomeStyle.WHITE).onArt().apply {
                    gravity = Gravity.CENTER_HORIZONTAL; includeFontPadding = false; setLines(2)
                    ellipsize = TextUtils.TruncateAt.END
                    hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE
                }, LinearLayout.LayoutParams(dp(CAST_NAME_W), -2).apply { topMargin = under })
                visibility = View.INVISIBLE
            }, LinearLayout.LayoutParams(dp(64), dp(84)).apply { if (i > 0) marginStart = dp(8) })
        }
    }

    private fun faceNames(cast: List<JSONObject>) {
        for (i in 0 until infoFaces.childCount) {
            val slot = infoFaces.getChildAt(i) as LinearLayout
            val person = cast.getOrNull(i)
            slot.visibility = if (person == null) View.INVISIBLE else View.VISIBLE
            loadFace(slot, person)
            val name = person?.text("name").orEmpty()
            val label = slot.getChildAt(1) as TextView
            label.text = wholeWords(name, label.paint)
            label.contentDescription = name // all of it, where a word is cut
        }
    }

    /**
     * No line breaks inside a word: each word too wide for the name box is cut with "…" on its own, a hyphenated one too
     * (Android splits it mid-word rather than at its hyphen). Measured once a title, when its cast arrives after the rest.
     */
    private fun wholeWords(name: String, paint: android.text.TextPaint) = name.split(' ').joinToString(" ") {
        TextUtils.ellipsize(it, paint, dp(CAST_NAME_W).toFloat(), TextUtils.TruncateAt.END)
    }

    /**
     * The focused film as the hero (design 5A): its [band] (the film's title along the top), then under it at the left
     * year · length · genre and its scores, the plot in up to five lines and the top-billed cast; its [picture] at the
     * top right, where its trailer plays; and [sort] beside the cast, shown even while the film's words are hidden, with
     * Search's Filters over it ([buildFilters]). It never moves or changes size; what the grid's answer holds shows at
     * once, the rest after a rest on the poster, into fixed-size slots.
     */
    private fun buildHero(band: TextView, picture: MediaCardView, sort: View, upper: View?): FrameLayout {
        infoFacts = text("", SMALL, color = HomeStyle.PLOT).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        infoScores = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (letterboxdList) {
            addRatingLogos(infoScores, listOf(LETTERBOXD to ""))
            (infoScores.getChildAt(1) as TextView).apply {
                setTextColor(HomeStyle.WHITE)
                textSize = HERO_OVERVIEW_SP
                layoutParams.width = dp(30)
            }
            infoScores.visibility = View.INVISIBLE
        } else {
            imdbScore = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            addRatingLogos(imdbScore, listOf("IMDb" to ""))
            placeholders = List(2) {
                View(this).apply {
                    background = rounded(PLACEHOLDER, 4)
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(12)).apply { marginEnd = dp(10) }
                }
            }
        }
        infoOverview = plotText("", HERO_OVERVIEW_SP).apply {
            ellipsize = TextUtils.TruncateAt.END
            maxLines = SEARCH_PLOT_LINES // the last ending in "…"
        }
        val textW = dp(if (aiSearch) 416 else LIST_TEXT_W)
        infoFacts.maxWidth = textW * 2 / 3 // the genre is in it now (A-024); still room for the scores
        infoOverview.includeFontPadding = false
        infoOverview.setLineSpacing(LIST_LINE * resources.displayMetrics.density - infoOverview.paint.getFontMetricsInt(null), 1f)
        infoFaces = castFaces()
        // The TV's Largest text is taller than the facts' 18 dp row: the row takes the room from the gaps over and under
        // it, so nothing else on the page moves.
        infoFacts.measure(0, 0)
        val grow = maxOf(0, infoFacts.measuredHeight - dp(18))
        infoBody = column(Gravity.START).apply {
            addView(LinearLayout(this@ExploreScreen).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(infoFacts, LinearLayout.LayoutParams(-2, -2))
                addView(infoScores, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(14) })
            }, LinearLayout.LayoutParams(-2, dp(18) + grow).apply { topMargin = dp(4) - grow / 2 })
            // Every layout's plot box ends 7 dp before the cast row.
            val plotHeight = if (aiSearch) 96 - AI_QUESTION_ROOM else 96
            addView(infoOverview, LinearLayout.LayoutParams(textW, dp(plotHeight)).apply { topMargin = dp(6) - (grow - grow / 2) })
            addView(infoFaces, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(7) })
            visibility = View.INVISIBLE
        }
        val heroFull = FrameLayout(this).apply {
            addView(picture, FrameLayout.LayoutParams(picture.widthPx, picture.heightPx, Gravity.END).apply {
                marginEnd = dp(SearchLayout.SIDE); topMargin = dp(if (aiSearch) 12 else SearchLayout.LIST_PICTURE_TOP)
            })
            // The band's size is fixed (the width between its margins), so a new title in it never lays out the page again.
            val below = if (aiSearch) AI_QUESTION_ROOM else 0
            addView(band, FrameLayout.LayoutParams(-1, dp(LIST_BAND_H)).apply {
                marginStart = dp(SearchLayout.SIDE)
                marginEnd = picture.widthPx + dp(SearchLayout.SIDE + if (aiSearch) 24 else 16)
                topMargin = dp(if (aiSearch) 33 else LIST_BAND_TOP)
            })
            addView(infoBody, FrameLayout.LayoutParams(textW, -2).apply { marginStart = dp(SearchLayout.SIDE); topMargin = dp(LIST_BODY_TOP + below) })
            // The gold question and AI Search suffix, one line over the title, cut at the plot's width.
            if (aiSearch) addView(aiQuestion(aiPrompt().also { listName = it }),
                FrameLayout.LayoutParams(textW, dp(16)).apply { marginStart = dp(SearchLayout.SIDE); topMargin = dp(11) })
            // AI Search's and a list's controls end level with the bottom of the cast row.
            val besideCards = aiSearch || letterboxdList
            val pillH = dp(LIST_BAND_H)
            addView(column(Gravity.START).apply {
                addView(upper ?: View(this@ExploreScreen), LinearLayout.LayoutParams(-1, pillH))
                addView(sort, LinearLayout.LayoutParams(-1, pillH).apply { topMargin = dp(LIST_BLOCK_GAP) })
            }, FrameLayout.LayoutParams(dp(if (aiSearch) AI_BLOCK_W else LIST_BLOCK_W), -2).apply {
                leftMargin = dp(if (besideCards) CARDS_BLOCK_X else LIST_BLOCK_X)
                topMargin = dp(if (besideCards) CARDS_BLOCK_TOP else LIST_BLOCK_TOP)
            })
        }
        infoPanel = heroFull
        return heroFull
    }

    /**
     * The list-page layout's hero (design 5A) at the bottom of [root]: Home's soft wash behind the page, then the band,
     * the film's picture, and Sort, which [onSort] opens. Search's band says [name] until a film is shown; a list says its
     * [name] and [count] on a heading line over all of it. Sort's Down goes back to the last poster, its Up to [sortUp];
     * Left and Right stay. Text and Poster Size leaves the hero at 100%: it is laid out at the grown size, as wide as the
     * screen would be, then drawn back down, so its words, faces, Sort and picture keep their places. Only the grid
     * follows it.
     */
    protected fun listHero(root: FrameLayout, name: String, sortUp: View? = null, upper: View? = if (::filters.isInitialized) filters.view else null,
                           onSort: () -> Unit): View {
        fun washLayer(at: Int) = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            imageAlpha = 124 // 5A uses 34% brightness, using the same cached 70% Home wash.
            val inset = -dp(40)
            root.addView(this, at, FrameLayout.LayoutParams(-1, -1).apply { setMargins(inset, inset, inset, inset) })
        }
        washBack = washLayer(0)
        wash = washLayer(1)
        fun title(words: String, sp: Float) = text(words, sp, bold = true, color = HomeStyle.WHITE).apply {
            typeface = heavyFace
            textScaleX = BAND_TEXT_SCALE
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
        }
        band = title(if (letterboxdList || aiSearch) "" else name, HomeStyle.ROW_TITLE)
        count = text("", SORT_SP, color = HomeStyle.PLOT).apply { // the facts line's grey: it reads on a bright wash
            setSingleLine(); textScaleX = BAND_TEXT_SCALE; includeFontPadding = false
        }
        sortButton = sortPill()
        sortButton.view.apply {
            gravity = Gravity.CENTER // as wide as the block, whatever its name
            setOnFocusChangeListener { _, _ -> stylePill(sortButton, chosen = false, edge = false) }
            setOnClickListener { onSort() }
            setOnKeyListener { _, code, event ->
                val down = event.action == KeyEvent.ACTION_DOWN
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> { if (down) (lastPoster?.takeIf { it.isAttachedToWindow } ?: results).requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_UP -> { if (down) sortUp?.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
        }
        // The film's backdrop in Home's widened card, which the trailer preview already knows how to play in.
        val artWidth = dp(if (aiSearch) 448 else HomeStyle.WIDE_W)
        picture = MediaCardView(this, "", null, null, widthPx = artWidth, heightPx = dp(if (aiSearch) 252 else HomeStyle.CARD_H), dimAlpha = 0f,
            home = true, wideW = artWidth).apply {
            isFocusable = false
            onImageFailed = { clearPicture(); clearWash() }
        }
        val hero = buildHero(band, picture, sortButton.view, upper).apply {
            pivotX = 0f; pivotY = 0f; scaleX = 1 / grow; scaleY = 1 / grow
        }
        var height = SearchLayout.LIST_GRID_TOP
        if (letterboxdList) {
            height += SearchLayout.LIST_HEADING
            for (i in 0 until hero.childCount) (hero.getChildAt(i).layoutParams as FrameLayout.LayoutParams).topMargin += dp(SearchLayout.LIST_HEADING)
            // The name gives way (its weight), never the owner and count after it.
            hero.addView(LinearLayout(this).apply { // top gravity: the two sizes share a baseline
                listName = title(name, POP_TITLE_SP).apply { includeFontPadding = false }
                addView(listName, LinearLayout.LayoutParams(-2, -2, 1f))
                addView(count, LinearLayout.LayoutParams(-2, -2))
            }, FrameLayout.LayoutParams(-2, dp(24)).apply { marginStart = dp(SearchLayout.SIDE); marginEnd = dp(SearchLayout.SIDE); topMargin = dp(12) })
        }
        root.addView(hero, 2, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * grow).toInt(), dp(height)))
        picture.expand(true, animate = false)
        updatePanel() // Search's Filters and Sort, styled from the first frame
        return hero
    }

    /** The list-page hero empty for a new grid: no film, no picture or wash, [name] in the band. A list's heading stays. */
    protected fun clearListHero(name: String) {
        clearInfo()
        lastPoster = null
        clearPicture()
        clearWash()
        band.text = name
    }

    protected fun setListPictureEndMargin(end: Int) {
        val layout = picture.layoutParams as FrameLayout.LayoutParams
        if (layout.marginEnd != dp(end)) {
            layout.marginEnd = dp(end)
            picture.layoutParams = layout
        }
    }

    /**
     * The remote moved to [now] on the list-page layout: a poster's trailer after the rest. (Its title goes in the band
     * with the hero, [showInfo]; Sort and its list keep the last.)
     */
    protected fun listFocusMoved(now: View?) {
        if (menuOpen) return // inside Search's Filters pop-up: the picture behind it goes on as it was
        preview?.stop()
        val meta = now?.tag as? Meta ?: return
        lastPoster = now
        if (meta === heroMeta) watchPreview(2_000L) else clearPicture()
    }

    /** Sort's name whole if the pill fits the block; else without the word "Sort"; else cut, ending in "…". */
    @JvmOverloads protected fun fitSort(name: String, p: Pill = sortButton, width: Int = if (aiSearch) AI_BLOCK_W else LIST_BLOCK_W) {
        val room = dp(width)
        stylePill(p, chosen = false, edge = false)
        p.value.text = name
        val gap = p.value.layoutParams as LinearLayout.LayoutParams
        p.value.maxWidth = Int.MAX_VALUE
        p.key.visibility = View.VISIBLE
        gap.marginStart = dp(SORT_GAP)
        p.value.layoutParams = gap // a margin changed in place isn't laid out until its params are set again
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        p.view.measure(any, any)
        if (p.view.measuredWidth <= room) return
        p.key.visibility = View.GONE
        gap.marginStart = 0 // the name alone: the pill's own padding each side
        p.value.layoutParams = gap
        fitPills(p.view, room, listOf(p.value), emptyList())
    }

    /** Sort's list beside [pill], centred top to bottom; or, [below], hanging under it from its left edge. */
    protected fun chooseSort(names: List<String>, checked: Int, shown: ((List<TextView>) -> Unit)? = null, title: String = getString(R.string.list_sort),
                             pill: View = sortButton.view, below: Boolean = false, pick: (Int) -> Unit) {
        val at = IntArray(2).also(pill::getLocationOnScreen)
        val density = resources.displayMetrics.density
        choose(title, names, checked = checked, boxed = names.indices, shown = shown ?: {},
            directionRows = shown != null,
            anchorStartDp = if (below) (at[0] / density).toInt() else ((at[0] + pill.width / grow) / density).toInt() + DROP,
            anchorTopDp = if (below) ((at[1] + pill.height / grow) / density).toInt() + DROP else null, pick = pick)
    }

    /** After the rest on a poster: its backdrop in the picture and the wash, then its trailer after Home's 2 s. */
    private fun listArt(meta: Meta, blur: Boolean = false, keepPicture: Boolean = false) {
        heroMeta = meta
        heroImdb = null
        val exact = aiSearch && meta.type != "movie" && meta.type != "series"
        val art = meta.background ?: when {
            !exact && meta.savedPart == null -> Images.backgroundFor(meta.id)
            else -> plainPoster(meta.id, meta.poster)
        }
        if (aiSearch) picture.fitArtwork(exact && meta.background == null)
        if (art == null) {
            clearPicture()
            clearWash()
            return
        }
        picture.visibility = View.VISIBLE
        picture.refresh(art, art, blur = blur, keepPicture = keepPicture)
        picture.load()
        if (heroMeta !== meta) return // a failed backdrop has already cleared the picture
        if (blur) clearWash() else showWash(art, meta)
        watchPreview(2_000L - HomeStyle.WASH_WAIT)
    }

    private fun clearPicture() {
        heroMeta = null
        heroImdb = null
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
        if (meta.savedPart != null || currentFocus?.tag !== meta || !hasWindowFocus()) return
        if (aiSearch && meta.type != "movie" && meta.type != "series") return
        // Trailers are found by IMDb id: Search's films (TMDb ids) wait for the one their details bring ([infoDetails]).
        val id = heroImdb ?: meta.id.takeIf { letterboxdList || it.startsWith("tt") } ?: return
        preview?.watch(picture, id, meta.type, meta.trailerYtId, dwell, motionSettled = { true },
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

    private var libraryEntries = emptyMap<String, JSONObject>()
    private var refreshFacts: (() -> Unit)? = null

    private fun partArt(meta: Meta) {
        val blur = meta.savedPart?.spoils(blurParts, libraryEntries, partTicks) == true
        infoOverview.text = if (blur) null else meta.description
        listArt(meta, blur)
    }

    private fun bindWatchState(card: MediaCardView, meta: Meta) {
        meta.savedPart?.let { title ->
            val part = requireNotNull(title.part)
            if (part.episode == null) return
            card.refresh(blur = title.spoils(blurParts, libraryEntries, partTicks))
            return card.partProgress(part, libraryEntries[part.show], meta.id in partTicks, partLeftOff)
        }
        val entry = libraryEntries[meta.id]?.takeIf { it.optString("type") == meta.type }
        val timing = HomeStyle.factsTiming(meta.type, meta, entry)
        card.updateWatchState(Library.progress(timing.total, timing.offset), meta.type != "series" && Library.finished(entry))
        CinemaOnly.mark(card, meta.type, meta.id) // ChadFlix: "Watched" follows a film or show finished since, and goes on a rewatch
    }

    private fun bindInfoFacts(meta: Meta, id: String?, length: String?, seasons: String? = null, year: String? = meta.year,
                              genre: String? = meta.genres.firstOrNull()) {
        titleFacts(meta)?.let { own -> // the list's own words, in the scores' room too
            refreshFacts = null
            infoFacts.maxWidth = dp(LIST_TEXT_W)
            infoFacts.text = own
            return
        }
        refreshFacts = {
            val entry = (libraryEntries[meta.id] ?: libraryEntries[id])?.takeIf { it.optString("type") == meta.type }
            val timing = entry?.let { HomeStyle.factsTiming(meta.type, meta, it) }
            val left = timing?.let { timeLeft(it.total, it.offset) }
            // The facts' one order and big dot (A-024 merge rule): year, genre, length, time left.
            infoFacts.text = factsLine(meta.certification.takeIf { aiSearch }, year, genre, if (left == null) length ?: seasons else seasons, left)
        }
        refreshFacts?.invoke()
    }

    /**
     * ChadFlix: Search's catalogue (a genre's New Releases, any sort or filter) leaves out films in theaters as each page comes
     * ([ExploreCatalogue.catalogueTitles]); one a verdict hides after its page came leaves the grid too ([PosterGrid.leave]).
     * A filmography, list, watchlist or typed search keeps its films, marked. Also as the page comes back.
     */
    override fun verdictsChanged() {
        val (grid, q) = browsed ?: return
        if (letterboxdList || aiSearch || shownWatchlist != null || !q.movie || q.person != null) return
        val gone = catalogueCards.filterTo(HashSet()) { it.cinemaType == "movie" && it.cinemaId?.let(CinemaOnly::hides) == true }
        if (gone.isNotEmpty() && gone.size < catalogueCards.size) grid.leave(gone)
    }

    override fun onResume() {
        super.onResume()
        verdictsChanged()
        authKey?.let { key ->
            background({
                Stremio.savedLibrary(key).orEmpty().filter { watchlistName != null || Library.resumeAt(it, Library.savedVideoId(it)) > 0 }
                    .associateBy { it.optString("_id") }
            }) { result -> result.onSuccess { entries ->
                libraryEntries = entries
                if (watchlistName != null) {
                    catalogueCards.forEach { bindWatchState(it, it.tag as Meta) }
                    shownWatchlist?.takeIf { it.mixed }?.let { list ->
                        background({ savedTicks(key, list.items, entries) }) { ticks ->
                            if (libraryEntries === entries) {
                                partTicks = ticks.getOrDefault(emptySet())
                                catalogueCards.forEach { if ((it.tag as Meta).savedPart != null) bindWatchState(it, it.tag as Meta) }
                                if (blurParts) shown?.takeIf { it.savedPart?.part?.episode != null }?.let(::partArt)
                            }
                        }
                    }
                }
                refreshFacts?.invoke()
            } }
        }
        if (::picture.isInitialized && Settings.trailerPreviews(this)) {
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
        if (!::picture.isInitialized) return
        if (hasFocus) watchPreview(2_000L) else preview?.stop()
    }

    /** [meta] in the hero: what the discover answer holds now, the rest after a rest on it ([HomeStyle.WASH_WAIT]). */
    protected fun showInfo(meta: Meta) {
        // Hidden (typing): no art or lookups for it until it's back.
        if (infoPanel.visibility != View.VISIBLE) { unseen = meta; return }
        unseen = null
        if (shown === meta) return
        pending?.let(main::removeCallbacks)
        shown = meta
        infoBody.visibility = View.VISIBLE
        // The band shows the hero's film, before a poster has the remote too. Its size is fixed (buildHero), so this
        // only redraws it.
        band.text = meta.name
        for (i in 0 until infoFaces.childCount) infoFaces.getChildAt(i).visibility = View.INVISIBLE
        if (aiSearch && meta.type != "movie" && meta.type != "series") {
            refreshFacts = null
            infoFacts.text = factsLine(if (meta.type == "tv") "TV" else typeTabName(this, meta.type), meta.year, meta.genres.firstOrNull())
            infoScores.removeAllViews()
            infoOverview.text = meta.description
            listArt(meta)
            return
        }
        meta.savedPart?.part?.let { part ->
            refreshFacts = null
            infoFacts.maxWidth = dp(LIST_TEXT_W)
            infoFacts.text = listOfNotNull(partLabel(part), partCaption(part),
                if (part.episode == null) meta.year else meta.runtime).joinToString(HomeStyle.SEP)
            listScore(null)
            partArt(meta)
            return
        }
        if (infoFacts.maxWidth == dp(LIST_TEXT_W)) infoFacts.maxWidth = dp(LIST_TEXT_W) * 2 / 3
        bindInfoFacts(meta, null, meta.runtime)
        val score = if (letterboxdList) meta.listScore ?: if (findsScore(meta)) knownLetterboxd(meta.id) else null else null
        if (letterboxdList) {
            listScore(if (titleFacts(meta) != null) null else shownRatings("letterboxd", meta.rating.takeIf { findsScore(meta) }, score).firstOrNull())
        } else if (meta.rating != null) {
            if (imdbScore.parent == null) {
                infoScores.removeAllViews()
                infoScores.addView(imdbScore)
            }
            (imdbScore.getChildAt(1) as TextView).text = meta.rating
        } else if (infoScores.getChildAt(0) !== placeholders[0]) { // Search: the grey bars until its scores come, made once
            infoScores.removeAllViews()
            placeholders.forEach(infoScores::addView)
        }
        infoOverview.text = if (meta.activity != null) "" else Plots.best(meta.id, meta.description).orEmpty()
        // A sort already chose its first film. Start the new picture now, without the scrolling dwell.
        val replacing = letterboxdList && watchlistName == null && catalogueCards.isEmpty() && heroMeta != null
        if (replacing) listArt(meta, keepPicture = true)
        pending = Runnable {
            if (shown !== meta) return@Runnable
            if (!replacing) listArt(meta)
            if ((watchlistName == null && !aiSearch) || meta.id.startsWith("tt") || meta.id.startsWith("tmdb:")) infoDetails(meta)
            else if (aiSearch && meta.rating == null) infoScores.removeAllViews()
            if (findsScore(meta) && score == null && meta.id.startsWith("tt")) infoRatings(meta, meta.id)
        }.also { main.postDelayed(it, HomeStyle.WASH_WAIT) }
    }

    private fun listScore(rating: Pair<String, String>?) {
        val logo = infoScores.getChildAt(0) as ImageView
        val icon = if (rating?.first == "IMDb") R.drawable.ic_rating_imdb else R.drawable.ic_rating_letterboxd
        if (logo.tag != icon) { logo.setImageResource(icon); logo.tag = icon }
        (infoScores.getChildAt(1) as TextView).text = rating?.second
        infoScores.visibility = if (rating != null) View.VISIBLE else View.INVISIBLE
    }


    /** Nothing for the hero: no matches, or the first page failed. */
    protected fun clearInfo() {
        refreshFacts = null
        shown = null
        unseen = null
        infoBody.visibility = View.INVISIBLE
    }

    /** The hero's length, cast, whole plot and (Search) ratings; each answer is dropped once another title has the hero. */
    private fun infoDetails(meta: Meta) {
        background({
            if (shown !== meta) return@background null to null
            val d = runCatching { ExploreCatalogue.details(meta) }.getOrNull()
            // What the title page will say of it: the add-on's saved details and TMDb's saved answer (no new requests).
            val imdb = d?.optJSONObject("external_ids")?.text("imdb_id") ?: meta.id
            Plots.readSaved(meta.type, imdb)
            d to Stremio.savedAddons(authKey.orEmpty()).orEmpty().savedMeta(meta.type, imdb)
        }) { answer ->
            if (shown !== meta) return@background
            val (d, saved) = answer.getOrNull() ?: (null to null)
            val key = d?.optJSONObject("external_ids")?.text("imdb_id") ?: meta.id
            val overview = d?.text("overview")
            val own = meta.description?.takeIf { meta.activity == null && it.isNotBlank() }
            val plot = if (Tmdb.translates) saved?.description ?: own?.takeUnless(::cutShort) ?: overview ?: own else {
                Plots.best(key, saved?.description)
                Plots.best(key, overview)
                Plots.best(key, own)
            }
            if (plot != null) infoOverview.text = plot
            else if (letterboxdList && watchlistName == null) {
                background({ if (shown === meta) ExploreCatalogue.listPlot(meta, authKey.orEmpty()) else null }) {
                    if (shown === meta) infoOverview.text = it.getOrNull()
                }
            }
            if (d == null) return@background run { if (!letterboxdList && meta.rating == null) infoScores.removeAllViews() }
            val id = d.optJSONObject("external_ids")?.text("imdb_id")
            faceNames(d.optJSONObject("credits")?.optJSONArray("cast").objects().take(infoFaces.childCount))
            val duration = d.optInt("runtime").takeIf { it>0 }?.let { runtime("$it min") }
            val seasons = d.optInt("number_of_seasons").takeIf { it>0 }?.let { resources.getQuantityString(R.plurals.seasons,it,it) }
            val year = meta.year ?: (d.text("release_date") ?: d.text("first_air_date"))?.take(4)
            // The genre already shown stays (Alien read "Horror", then "Sci-Fi" once its title page had kept its details, tv5-main);
            // the details' only when the list's answer had none.
            val genre = meta.genres.firstOrNull()
                ?: (saved?.genres?.takeIf { it.isNotEmpty() } ?: d.optJSONArray("genres").objects().map { it.optString("name") }).firstOrNull()
            bindInfoFacts(meta, id, duration ?: meta.runtime.takeIf { seasons == null }, seasons, year, genre)
            if (letterboxdList) {
                if (findsScore(meta) && id != null && id != meta.id && meta.listScore == null) infoRatings(meta, id)
                return@background
            }
            if (id == null) {
                if (meta.rating == null) infoScores.removeAllViews()
                return@background
            }
            if (heroMeta === meta) { heroImdb = id; watchPreview(2_000L - HomeStyle.WASH_WAIT) } // its trailer, by IMDb id
            infoRatings(meta, id)
        }
    }

    private fun infoRatings(meta: Meta, id: String) {
        val key = Settings.mdblistKey(this)
        if (letterboxdList && key.isBlank() && meta.rating != null) return
        background({
            if (shown !== meta) return@background emptyList()
            // Each lookup waits on the shared pool: stop as soon as the remote has moved to another poster.
            val ratings = mdbRatings(id,key,meta.type).orEmpty()
            if (shown !== meta) return@background emptyList()
            if (letterboxdList && ratings["letterboxd"] != null) return@background shownRatings("letterboxd", null, ratings["letterboxd"])
            // The title page's rating first (the add-on's), so the two agree.
            val imdb = Stremio.savedAddons(authKey.orEmpty()).orEmpty().savedMeta(meta.type, id)?.rating ?: meta.rating
                ?:if (shown !== meta) null else runCatching {
                JSONObject(Http.get("https://v3-cinemeta.strem.io/meta/${meta.type}/$id.json",timeoutMs=5000))
                    .optJSONObject("meta")?.text("imdbRating")
            }.getOrNull()
            shownRatings(if (letterboxdList) "letterboxd" else "both",imdb,ratings["letterboxd"],ratings["tomatoes"])
        }) {
            if (shown !== meta) return@background
            if (letterboxdList) {
                it.getOrNull()?.firstOrNull()?.let(::listScore)
                return@background
            }
            infoScores.removeAllViews()
            addRatingLogos(infoScores,it.getOrNull().orEmpty(),gap = 9) // all three, whole, in the hero's width
            for (i in 1 until infoScores.childCount step 2) (infoScores.getChildAt(i) as TextView).setTextColor(HomeStyle.WHITE) // 5A: scores in white
        }
    }

    private val recentPrefs get() = getSharedPreferences("explore_people", MODE_PRIVATE)
    private val recentKey get() = Settings.profileKey(this,"recent")
    internal fun recentPeople(): List<Person> = runCatching {
        JSONArray(recentPrefs.getString(recentKey,"[]")).objects().map {
            Person(it.getInt("id"),it.getString("name"),it.getString("role"),it.text("photo"))
        }
    }.getOrDefault(emptyList())

    private fun rememberPerson(p: Person) = keepPeople((listOf(p)+recentPeople()).distinctBy { it.id }.take(8))

    /** A-909: a recent person's chip held and Remove picked. */
    internal fun forgetPerson(p: Person) = keepPeople(recentPeople().filterNot { it.id == p.id })

    private fun keepPeople(people: List<Person>) {
        val array = JSONArray()
        people.forEach {
            array.put(JSONObject().put("id",it.id).put("name",it.name).put("role",it.role).putOpt("photo",it.photo))
        }
        recentPrefs.edit().putString(recentKey,array.toString()).apply()
    }

    internal fun selectPerson(p: Person) {
        rememberPerson(p)
        query = query.afterFilterEdit(query.copy(person=p))
        lookup(null,restoreTitle=false)
    }

    /**
     * The Directors & Cast pop-up's faces (owner's option A): All People, then Directors and Cast, each most popular
     * first; [words]' matches once a name is typed. Recent people are chips under the keys (SearchActivity).
     */
    protected fun findPeople(words: String, focusFirst: Boolean) {
        val g = generation
        val token = ++peopleToken
        val into = results
        into.removeAllViews()
        val originalFocus = currentFocus
        // A-908: the person chosen now leads the faces, ticked, and takes the remote if it hasn't moved since the pop-up opened
        // (the first face built never does, even a director's above them).
        val chosen = query.person?.takeIf { words.isBlank() }
        var firstChoice = focusFirst && chosen == null
        fun focusChoice(view: View) {
            if (firstChoice && currentFocus === originalFocus) view.requestFocus()
            firstChoice = false
        }
        // Along the top: All People (no one chosen), then Directors and Cast, each showing only that half while ticked.
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        into.addView(top, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(RING_ROOM) })
        val all = listRow(getString(R.string.ex_all_people), rest = PLACEHOLDER).apply {
            if (query.person == null) (getChildAt(0) as TextView).apply { tick(true); setTextColor(TEXT) }
            setOnClickListener { query = query.afterFilterEdit(query.without(Facet.PEOPLE)); lookup(null,restoreTitle=false) }
        }
        top.addView(all, LinearLayout.LayoutParams(-2, dp(28)))
        val box = column(Gravity.START)
        into.addView(box, LinearLayout.LayoutParams(-1, -2))
        val r = HomeStyle.ringOut(this)
        val width = resultsScroll.layoutParams.width
        // Six faces a screen, five when Large leaves the panel too narrow for six with room for their names.
        val faces = if (width >= dp(FACE + 24) * FACES) FACES else FACES - 1
        var found: List<Person> = emptyList()

        fun tile(p: Person, tileW: Int): View {
            val ring = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(r * 2, HomeStyle.RING_COLOR) }
                visibility = View.INVISIBLE
            }
            // A little room each side, so two long one-line names ("Chris Columbus", "James Cameron") never touch (tv-new).
            val name = text(p.name, SMALL, bold = true, color = TEXT).apply { gravity = Gravity.CENTER; maxLines = 2; setPadding(dp(4), 0, dp(4), 0) }
            if (p.id == chosen?.id) name.apply { // the filters' tick box (A-919), as every other chosen thing in Filters
                // The box is a character before the name, so the lines break between words, the box and words centred
                // under the face (rc5: a box at the side squeezed "Christ / opher" and dropped "Nolan").
                val box = tickBox().apply { state = intArrayOf(android.R.attr.state_selected) }.current
                text = android.text.SpannableStringBuilder("\uFFFC ${p.name}").apply {
                    setSpan(android.text.style.ImageSpan(box, if (android.os.Build.VERSION.SDK_INT >= 29) android.text.style.DynamicDrawableSpan.ALIGN_CENTER
                        else android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                maxLines = 3 // the box alone on the first line when it and the first name don't fit side by side
                mark(true)
            }
            val tile = column(Gravity.CENTER_HORIZONTAL).apply {
                isFocusable = true
                setOnFocusChangeListener { _, has ->
                    ring.visibility = if (has) View.VISIBLE else View.INVISIBLE
                    name.setTextColor(if (has) HomeStyle.WHITE else if (p.id == chosen?.id) TUNGSTEN else TEXT)
                }
                setOnClickListener { selectPerson(p) }
                setOnLongClickListener {
                    val roles = listOf("actor" to R.string.ex_actor,"director" to R.string.ex_director,
                        "writer" to R.string.ex_writer,"any" to R.string.ex_role)
                    choose(p.name,roles.map { getString(it.second) },checked=roles.indexOfFirst { it.first==p.role },header=false) {
                        selectPerson(p.copy(role=roles[it].first))
                    }
                    true
                }
            }
            val face = FaceView(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PLACEHOLDER) }
                clipToOutline = true
            }
            val faceBox = FrameLayout(this).apply {
                addView(face, FrameLayout.LayoutParams(dp(FACE), dp(FACE), Gravity.CENTER))
                // No photo: their initials, as the mockup's placeholders.
                if (p.photo == null) addView(text(p.name.split(' ').filter { it.isNotBlank() }.let { listOfNotNull(it.firstOrNull(), it.drop(1).lastOrNull()) }
                    .joinToString("") { it.take(1).uppercase() }, HomeStyle.ROW_TITLE + 4f, bold = true, color = TEXT_2).apply { gravity = Gravity.CENTER },
                    FrameLayout.LayoutParams(-1, -1))
                addView(ring, FrameLayout.LayoutParams(-1, -1))
            }
            tile.addView(faceBox, dp(FACE) + 6 * r, dp(FACE) + 6 * r)
            Images.load(p.photo?.let { "https://image.tmdb.org/t/p/w185$it" },face,dp(FACE))
            tile.addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            // As tall as its row: a focused face scrolls the row's longest name into view too ("Mckenna / Grace" beside a
            // one-line "Zendaya" at Large, tv7-main), not only its own.
            tile.layoutParams = LinearLayout.LayoutParams(tileW, -1)
            if (p.id == chosen?.id && currentFocus === originalFocus) tile.post { if (currentFocus === originalFocus) tile.requestFocus() }
            return tile
        }
        /**
         * Two rows that scroll sideways together as the remote moves along them, with an arrow at each edge that has more.
         * Each screenful is the next six above six, so the first one is the old page's twelve most popular.
         */
        fun sideways(people: List<Person>): View {
            val rows = List(2) { LinearLayout(this).apply { clipChildren = false; clipToPadding = false } }
            val tileW = width * 10 / (faces * 10 + 4) // six and a bit (five at Large): the next face peeks in at the edge
            people.chunked(faces * 2).forEach { screen ->
                screen.forEachIndexed { i, p -> tile(p, tileW).also { rows[i / faces].addView(it); focusChoice(it) } }
            }
            val scroller = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipChildren = false
                addView(column(Gravity.START).apply {
                    clipChildren = false
                    rows.forEachIndexed { i, row -> addView(row, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) topMargin = dp(10) }) }
                })
            }
            fun arrow(glyph: String, end: Boolean) = text(glyph, HomeStyle.ROW_TITLE + 8f, bold = true, color = TEXT).apply {
                gravity = Gravity.CENTER
                visibility = View.INVISIBLE
                background = GradientDrawable(if (end) GradientDrawable.Orientation.RIGHT_LEFT else GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(BLACK_FADE, BLACK_FADE and 0xCCFFFFFF.toInt(), 0))
            }
            val back = arrow("‹", end = false)
            val more = arrow("›", end = true)
            fun showArrows() {
                back.visibility = if (scroller.canScrollHorizontally(-1)) View.VISIBLE else View.INVISIBLE
                more.visibility = if (scroller.canScrollHorizontally(1)) View.VISIBLE else View.INVISIBLE
            }
            scroller.setOnScrollChangeListener { _, _, _, _, _ -> showArrows() }
            scroller.post { showArrows() }
            // The focused face stays clear of the arrows: the row scrolls an arrow's width further than the scroller would.
            rows.flatMap { row -> (0 until row.childCount).map(row::getChildAt) }.forEach { t ->
                val ring = t.onFocusChangeListener
                t.setOnFocusChangeListener { v, has ->
                    ring.onFocusChange(v, has)
                    if (has) scroller.post {
                        val room = dp(ARROW_W)
                        val x = scroller.scrollX
                        when {
                            v.left - room < x -> scroller.smoothScrollTo(v.left - room, 0)
                            v.right + room > x + scroller.width -> scroller.smoothScrollTo(v.right + room - scroller.width, 0)
                        }
                    }
                }
            }
            return FrameLayout(this).apply {
                clipChildren = false
                addView(scroller, FrameLayout.LayoutParams(-1, -2))
                addView(back, FrameLayout.LayoutParams(dp(ARROW_W), -1, Gravity.START))
                addView(more, FrameLayout.LayoutParams(dp(ARROW_W), -1, Gravity.END))
            }
        }
        fun section(label: Int, people: List<Person>, alone: Boolean) {
            if (people.isEmpty()) return
            box.addView(caps(label), LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(16); bottomMargin = dp(10) })
            if (!alone) {
                box.addView(sideways(people.take(PER_ROW * 2)), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                return
            }
            // Only this half: a page of rows, read top to bottom.
            people.take(faces * ALONE_ROWS).chunked(faces).forEach { group ->
                val row = LinearLayout(this).apply { clipChildren = false; clipToPadding = false }
                box.addView(row, LinearLayout.LayoutParams(-2,-2).apply { bottomMargin = dp(10) })
                group.forEach { p -> tile(p, width / faces).also { row.addView(it); focusChoice(it) } }
            }
        }
        fun show() {
            box.removeAllViews()
            // A director picked here is matched as one; everyone else (actors, writers) keeps their own role.
            val (directors, cast) = found.partition { p -> p.role == "director" }
            if (peopleShow != "actor") section(R.string.ex_directors, directors, alone = peopleShow == "director")
            if (peopleShow != "director") section(R.string.ex_cast, cast, alone = peopleShow == "actor")
            // Directors or Cast ticked and a typed name has none of them: say so, not an empty panel.
            if (box.childCount == 0) box.addView(emptyState(R.string.discover_empty), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
        }
        val marks = mutableListOf<() -> Unit>()
        listOf("director" to R.string.ex_directors, "actor" to R.string.ex_cast).forEach { (role, label) ->
            val chip = listRow(getString(label), rest = PLACEHOLDER)
            val key = chip.getChildAt(0) as TextView
            val mark = { key.tick(peopleShow == role); key.setTextColor(if (chip.isFocused) HomeStyle.BLACK else TEXT) }
            marks += mark
            mark()
            chip.setOnClickListener {
                peopleShow = if (peopleShow == role) null else role
                marks.forEach { it() }
                show()
            }
            top.addView(chip, LinearLayout.LayoutParams(-2, dp(28)).apply { marginStart = dp(10) })
        }
        val movie = query.movie
        background({ if (words.isBlank()) ExploreCatalogue.popularPeople(movie) else ExploreCatalogue.people(words) }) {
            if (g != generation || token != peopleToken) return@background
            it.fold({ people -> found = (listOfNotNull(chosen) + people).distinctBy { p -> p.id }; show() }, { error ->
                val card = failed(failureMessage(R.string.search_unavailable, failureOf(error))) { findPeople(words, true) }
                box.removeAllViews()
                box.addView(card, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
                focusChoice(card.getChildAt(1))
            })
        }
    }

    /** A pop-up option's words: semibold while it's ticked or has the remote. Its colours and tick box follow its state. */
    private fun styleTile(t: TextView) {
        t.typeface = if (t.isFocused || t.isSelected) semiBold else medium
    }

    /**
     * Search's Filters pop-up (design 1) over everything else in [root]: the page dimmed, its shell centred on it.
     * It is drawn at 100% whatever Text and Poster Size, as the hero is. While it's open the remote stays in it.
     */
    protected fun addMenu(root: FrameLayout) {
        pickerHost = FrameLayout(this).apply {
            clipChildren = false // a focused tile's ring is just outside it
            background = GradientDrawable().apply {
                setColor(HomeStyle.PLACEHOLDER); cornerRadius = dp(16).toFloat()
                setStroke((1.5f * resources.displayMetrics.density).toInt(), HomeStyle.TRACK)
            }
        }
        menuLayer = object : FrameLayout(this) {
            // The buttons and the posters behind it can't take focus: the search is this layer's alone. (The window's
            // search also weighs the posters behind, and can pick them.)
            override fun focusSearch(focused: View?, direction: Int): View? =
                FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused
            override fun hasOverlappingRendering() = false // it fades in without a layer as big as the screen
        }.apply {
            visibility = View.GONE
            setBackgroundColor(SCRIM)
            addView(pickerHost, FrameLayout.LayoutParams(dp(POP_W), -2, Gravity.CENTER))
            pivotX = 0f; pivotY = 0f; scaleX = 1 / grow; scaleY = 1 / grow
        }
        val screen = resources.displayMetrics
        root.addView(menuLayer, FrameLayout.LayoutParams((screen.widthPixels * grow).toInt(), (screen.heightPixels * grow).toInt()))
    }

    /**
     * [page] in the pop-up (opening it, fading in over the dimmed page, if it's closed; pages swap at once), the remote
     * on [focus] before the page it replaces goes, so it never falls out. [back]: what Back does (null: the pop-up closes).
     * The picture behind it stays as it is: a trailer that was playing goes on.
     */
    /** [f]'s page when its list can't load: why, and Try Again in place (D30), not a toast that goes. */
    private fun failedPage(f: Facet, error: Throwable, retry: () -> Unit) {
        val card = failed(failureMessage(R.string.search_unavailable, failureOf(error)), retry)
        showPage(column(Gravity.START).apply {
            setPadding(dp(POP_PAD), dp(16), dp(POP_PAD), dp(16))
            addView(popHeader(title(f), back = true, after = null, end = null), LinearLayout.LayoutParams(-1, dp(POP_HEAD_H)))
            addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        }, { filterMenu(f) }, card.getChildAt(1))
    }

    private fun showPage(page: View, back: (() -> Unit)?, focus: View) {
        val host = pickerHost
        pageToken++
        val old = host.getChildAt(0)
        host.addView(page, FrameLayout.LayoutParams(-1, -2))
        pickerBack = back
        if (!menuOpen) {
            menuOpen = true
            NotifyMe.stepAside()
            menuLayer.visibility = View.VISIBLE
            menuLayer.alpha = 0f
            menuLayer.enter().alpha(1f).start()
        }
        focus.requestFocus()
        old?.let(host::removeView)
    }

    /**
     * [chooseNear]'s choices as a page of the pop-up (design 1): a back chevron, its [title] and [extra] along the top;
     * the choices as tiles with tick boxes, [columnCount] across and filled row by row, in one list that scrolls down
     * past seven rows; [foot], if any, along its foot. The poster rows behind change live. A pick goes
     * back to the first page on [f]'s tile unless [stay] or the pick opens another page; Back runs [back] (the list
     * before) or goes back to the first page. The grid's edges keep the remote. One column is a Year page: Right on a
     * row opens [right]'s list there and Left steps back.
     */
    private fun heroChoose(f: Facet, title: String, items: List<String>, checked: Int, focus: Int, checkedRows: Set<Int>,
                           right: ((Int) -> (() -> Unit)?)?, back: (() -> Unit)?, extra: View?, foot: View?, stay: Boolean,
                           shown: (List<TextView>) -> Unit, columnCount: Int, pick: (Int) -> Unit) {
        val tileW = (dp(POP_W - 2 * POP_PAD) - (columnCount - 1) * dp(OPTION_GAP)) / columnCount
        val chevron = tint(TEXT_2, HomeStyle.WHITE) // as the first page's tiles'
        val tiles = items.mapIndexed { i, label ->
            text(label, OPTION_SP).apply {
                id = View.generateViewId()
                isFocusable = true
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
                setPadding(dp(12), 0, dp(12), 0)
                background = face(HomeStyle.AVATAR, HomeStyle.TRACK, dp(8).toFloat())
                setTextColor(tint(HomeStyle.PLOT, HomeStyle.WHITE, ticked = TUNGSTEN))
                // A row whose Right opens a list (a decade) has a chevron at its end.
                setCompoundDrawablesRelative(tickBox(), null, if (right?.invoke(i) != null)
                    getDrawable(R.drawable.ic_chevron_end)?.mutate()?.apply { setTintList(chevron); setBounds(0, 0, dp(12), dp(12)) } else null, null)
                compoundDrawablePadding = dp(10)
                isSelected = i == checked || i in checkedRows
                styleTile(this)
                setOnFocusChangeListener { v, has -> v.grow(has, 1.025f).start(); styleTile(v as TextView) }
                setOnClickListener {
                    val page = pageToken
                    pick(i)
                    if (!stay && page == pageToken) filterMenu(f) // a page that stays restyles its own tiles (Genre)
                }
                if (columnCount == 1) setOnKeyListener { _, code, e ->
                    if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                    when (code) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> backFromPicker()
                        KeyEvent.KEYCODE_DPAD_RIGHT -> right?.invoke(i)?.let { it(); true } ?: false
                        else -> false
                    }
                }
            }
        }
        // Every key's way by name, as the design maps it: a row's ends and the top row stay, Down from over a short
        // last row goes to its last tile.
        val rows = (tiles.size + columnCount - 1) / columnCount
        tiles.forEachIndexed { i, tile ->
            val row = i / columnCount
            val col = i % columnCount
            tile.nextFocusLeftId = tiles[if (col > 0) i - 1 else i].id
            tile.nextFocusRightId = tiles[if (col < columnCount - 1 && i < tiles.lastIndex) i + 1 else i].id
            tile.nextFocusUpId = tiles[if (row > 0) i - columnCount else i].id
            tile.nextFocusDownId = tiles[if (row < rows - 1) minOf(i + columnCount, tiles.lastIndex) else i].id
        }
        // The tiles keep OPTION_ROOM around them inside the list, so its clip never cuts a focused tile's ring.
        val grid = column(Gravity.START).apply {
            setPadding(dp(OPTION_ROOM), dp(OPTION_ROOM), dp(OPTION_ROOM), dp(OPTION_ROOM))
            clipToPadding = false
            tiles.chunked(columnCount).forEachIndexed { r, row ->
                addView(LinearLayout(this@ExploreScreen).apply {
                    clipChildren = false
                    row.forEachIndexed { c, tile ->
                        addView(tile, LinearLayout.LayoutParams(tileW, dp(OPTION_H)).apply { if (c > 0) marginStart = dp(OPTION_GAP) })
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { if (r > 0) topMargin = dp(OPTION_GAP) })
            }
        }
        val body = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            // Cut to its own bounds: without padding a ScrollView doesn't clip itself, and the column it sits in
            // doesn't either (rings around the header's pills), so rows past the seventh would run over the foot.
            outlineProvider = ViewOutlineProvider.BOUNDS
            clipToOutline = true
            addView(grid)
        }
        val shownRows = minOf(rows, OPTION_ROWS)
        showPage(column(Gravity.START).apply {
            setPadding(dp(POP_PAD), dp(16), dp(POP_PAD), dp(16))
            clipToPadding = false // the list reaches OPTION_ROOM into the sides, its edge tiles' rings further
            addView(popHeader(title, back = true, after = null, end = extra), LinearLayout.LayoutParams(-1, dp(POP_HEAD_H)))
            addView(body, LinearLayout.LayoutParams(-1, dp(shownRows * OPTION_H + (shownRows - 1) * OPTION_GAP + 2 * OPTION_ROOM)).apply {
                topMargin = dp(12 - OPTION_ROOM); bottomMargin = dp(12 - OPTION_ROOM); marginStart = -dp(OPTION_ROOM); marginEnd = -dp(OPTION_ROOM)
            })
            foot?.let { addView(popFooter(it), LinearLayout.LayoutParams(-1, dp(24))) }
        }, back ?: { filterMenu(f) }, tiles.getOrNull(focus) ?: tiles[0])
        shown(tiles)
    }

    /** The pop-up closes; with [focusButton] the remote goes back to Filters first. */
    protected fun closeMenu(focusButton: Boolean) {
        if (!menuOpen) return
        menuOpen = false
        pickerBack = null
        peopleToken++
        if (focusButton) filters.view.requestFocus()
        menuLayer.animate().cancel() // a fade-in still running
        menuLayer.visibility = View.GONE
        pickerHost.removeAllViews()
        NotifyMe.restore()
    }

    /** Back (or Left on a Year page) with the pop-up open: its page before, or closed. */
    protected fun backFromPicker(): Boolean {
        if (!menuOpen) return false
        val back = pickerBack
        if (back != null && currentFocus?.let { isInside(it, pickerHost) } == true) back() else closeMenu(focusButton = true)
        return true
    }

    /** The remote moved to [now]: out of the pop-up (to the Directors & Cast picker), the pop-up closes. */
    protected fun focusMoved(now: View?) {
        if (now != null && menuOpen && !isInside(now, pickerHost)) closeMenu(focusButton = false)
    }

    internal companion object {
        // dp at 1080p. While typing: five ~126 dp posters with 10 dp gutters, 9 dp between rows, the grid stopping
        // 33 dp from the right edge (the keys at the left).
        const val GRID_GAP = 10
        const val GRID_ROW_GAP = 9
        const val GRID_RIGHT = 33
        const val COLUMNS = 5
        const val WIDE_GAP = 8 // the catalogue's posters: 8 dp apart both ways, the mockup's 16 px
        const val HERO_OVERVIEW_SP = 13.5f // a step under body size (14.5)
        const val PANEL_RADIUS = 14 // the Directors & Cast pop-up's surface
        // Search Filters uses paired tiles on its main page and one to three columns on each filter page.
        const val POP_W = 600
        const val POP_PAD = 22
        const val POP_HEAD_H = 34
        const val POP_TITLE_SP = 19f
        const val TILE_H = 54
        const val TILE_GAP = 10
        const val TILE_VALUE_SP = 14.5f
        const val OPTION_H = 32
        const val OPTION_GAP = 8
        const val OPTION_ROWS = 7
        const val OPTION_SP = 13f
        const val RING_W = 3
        const val OPTION_ROOM = 12 // clears the focus ring even when a full-width Year row scales up
        const val PILL = 999f
        const val SCRIM = 0xCC000000.toInt() // the page behind the pop-up: black at 80%
        const val SEARCH_PLOT_LINES = 4 // owner: a four-line plot (to 159 dp)
        const val RING_ROOM = 4 // above the first row, for Home's focus ring
        const val RESOLVING_ALPHA = 0.6f // a poster waiting for its title page
        const val COUNT_PAGES = 5 // pages a no-results suggestion counts at most
        const val FACES = 6
        const val FACE = 74 // option A's 148 px faces
        const val PER_ROW = 24 // people in each of a half's two sideways rows
        const val ALONE_ROWS = 6 // rows when only Directors or only Cast shows
        const val ARROW_W = 28
        const val BLACK_FADE = 0xFF000000.toInt() // the pop-up's own black, under its arrows
        const val PLACEHOLDER = 0x14FFFFFF
        // A Letterboxd list's hero (design 5A, 1080p px ÷ 2): the band (the film's title) at 30 px, then (no title or
        // logo under it) the facts at 106, up to four 41 px plot lines at 154, then the shared cast row's 128 x 168 px
        // places at 424, 16 px apart.
        const val LIST_BAND_TOP = 15
        const val LIST_BODY_TOP = 49
        const val LIST_TEXT_W = 420
        const val LIST_LINE = 20.5f // dp from one plot line to the next
        const val AI_QUESTION_ROOM = 11 // Ask AI's question line over the title moves the title, facts and plot down this much
        const val CAST_SP = 11f
        const val CAST_NAME_W = 64 // the whole place; the 8 dp between places keeps neighbouring names apart
        // Beside the cast (Neon's layout), Search's Filters over Sort: one block 140 wide, 6 dp past the fourth place.
        // Its top slot is 196 to 222, Sort 12 under it, 234 to 260. A list and Ask AI end their block with the cast row
        // instead (180 to 264 before a list's heading), 8 dp past it.
        const val LIST_BLOCK_X = 322
        const val CARDS_BLOCK_X = 324
        const val CARDS_BLOCK_TOP = 200
        const val LIST_BLOCK_W = 140
        const val AI_BLOCK_W = 128
        const val LIST_BLOCK_TOP = 196
        const val LIST_BLOCK_GAP = 12
    }
}
