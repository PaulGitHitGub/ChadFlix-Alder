package dev.alder

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.*
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/** An add-on's plot cut short ("…" or "..." at its end): a list's hero takes TMDb's whole overview instead. */
internal fun cutShort(text: String?) = text?.trimEnd()?.let { it.endsWith("…") || it.endsWith("...") } == true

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
}

/**
 * Search's catalogue and a Letterboxd list in one layout (design 5A; Search's design 2): the focused film's title in the
 * band, its hero under it with its picture at the top right, the count over the hero's buttons beside the cast, then
 * the posters, which scroll while the hero stays put. Search's filters are in one menu in the picture's place, the
 * posters below changing live.
 */
abstract class ExploreScreen : Screen() {
    /** True while the catalogue's own arrangement shows (the keys closed); false while typing (keys left, results right). */
    protected var wide = false
    private var gridWide: Boolean? = null // the [wide] the grid on screen was built for
    private var gridStep = 0 // px from one poster row's top to the next's
    protected abstract val results: LinearLayout
    protected abstract val resultsScroll: ScrollView
    protected abstract fun lookup(facet: String?, restoreTitle: Boolean = true)
    protected abstract fun refreshCatalogue()
    /** The grid's [page], off the main thread: TMDb's discover here; a list's own films on a Letterboxd list. */
    internal open fun page(q: ExploreQuery, page: Int) = ExploreCatalogue.page(q, page)
    /** A Letterboxd list's own films (its add-on's data: its own score, no lookups), not TMDb's catalogue. */
    protected open val letterboxdList = false
    private var query = ExploreQuery()
    protected lateinit var heroButton: View // where the remote waits in the hero: Search's Filters, a list's Sort
    private lateinit var infoPanel: View
    private var unseen: Meta? = null // focused while the hero was hidden (typing): shown once it's back
    private val typeButtons = mutableListOf<TextView>()
    private var genreNames = emptyMap<Int,String>()
    private var loadedBand = -1
    @Volatile private var generation = 0
    private val catalogueCards = mutableListOf<MediaCardView>()
    @Volatile private var shown: Meta? = null // the info panel's title; read off the main thread by its rating lookups
    private var pending: Runnable? = null // the info panel's lookups, after a rest on the poster
    private lateinit var infoBody: View
    private lateinit var infoFacts: TextView
    private lateinit var infoGenres: TextView
    private lateinit var infoScores: LinearLayout
    private var placeholders = emptyList<View>() // Search's two grey bars while its scores load
    private lateinit var infoOverview: TextView
    private lateinit var infoFaces: LinearLayout // the top-billed cast's faces
    // Search's Filters button; the menu in the picture's place, and its page's Back.
    protected lateinit var filters: Pill
    private lateinit var pickerHost: FrameLayout
    private var menuOpen = false
    private var pickerBack: (() -> Unit)? = null
    private var pageToken = 0 // counts the menu's pages: a pick that opened none goes back to the menu
    private var peopleToken = 0
    /** The Directors & Cast pop-up's filter: "director" or "actor" shows only that half; null shows both. */
    private var peopleShow: String? = null
    private var delayed = Runnable { refreshCatalogue() }
    // The list-page layout ([listHero]): the band, the count over Sort, the film's picture at the top right (where its
    // trailer plays after Home's rest) and Home's soft wash behind the page.
    protected lateinit var band: TextView // the focused film's title; the page's own name until a film is shown
    protected lateinit var count: TextView
    protected lateinit var sortButton: Pill
    private lateinit var picture: MediaCardView
    private lateinit var wash: ImageView // Home's soft wash of the focused film, crossfading over [washBack]
    private lateinit var washBack: ImageView
    private var preview: HomeTrailerPreview? = null // only while resumed with Trailer Previews on
    private var heroMeta: Meta? = null // whose picture: the film the remote rests on
    private var heroImdb: String? = null // [heroMeta]'s IMDb id once its details are here (Search's films have TMDb ids)
    private var lastPoster: View? = null // Down from Sort comes back to it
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
     * Search's Sort beside it ([chooseSort]); a pick restarts the catalogue and, as on a list, the remote goes to its
     * first poster once it's in ([sortPicked]), if it's still on Sort.
     */
    protected fun pickQuerySort() {
        val sorts = sorts()
        chooseSort(sorts.map { it.label }, checked = sorts.indexOfFirst { it.key == query.sort }) {
            if (query.sort == sorts[it].key) return@chooseSort
            query = query.copy(sort = sorts[it].key)
            refreshCatalogue()
            sortPicked = true // after the refresh: invalidating a catalogue clears it
        }
    }

    private var sortPicked = false

    /**
     * Search's "Filters ›" (design 2): Sort's quiet pill, as wide as the block; with filters set, "Filters 3 ›" in
     * tungsten on the chosen tint. OK opens the menu, Down goes to Sort, Left and Right stay.
     */
    protected fun buildFilters() {
        filters = sortPill(getString(R.string.ex_filters))
        filters.chevron.setImageResource(R.drawable.ic_chevron_end)
        filters.view.apply {
            gravity = Gravity.CENTER
            setOnFocusChangeListener { _, _ -> styleFilters() }
            setOnClickListener { filterMenu(lastOpened ?: Facet.GENRE) }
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
    private fun styleFilters() {
        val chosen = filters.value.visibility == View.VISIBLE
        stylePill(filters, chosen, edge = false)
        filters.key.typeface = if (chosen) medium else semiBold
        if (!chosen) filters.key.setTextColor(if (filters.view.isFocused) HomeStyle.BLACK else HomeStyle.WHITE)
    }

    /**
     * The Filters menu in the picture's place (design 2): Movies | Shows and, while any is set, Clear All Filters along
     * its top, then a row per filter showing its value, the remote on [at]'s row (or on the type with [onType]). A row's
     * OK or Right opens its page there; Left or Back closes the menu, back to the button. Every pick reloads the posters
     * under it.
     */
    internal fun filterMenu(at: Facet?, onType: Boolean = false) {
        val page = FrameLayout(this)
        val types = LinearLayout(this).apply {
            background = outlined(SEGMENT, GLASS_EDGE)
            setPadding(dp(3),dp(3),dp(3),dp(3))
        }
        typeButtons.clear()
        listOf("movie" to R.string.tab_movies, "series" to R.string.tab_shows).forEach { (type, name) ->
            val b = text(name, HomeStyle.INFO).apply {
                id = View.generateViewId()
                gravity = Gravity.CENTER
                isFocusable = true
                includeFontPadding = false
                setPadding(dp(10),0,dp(10),0)
                setOnFocusChangeListener { _, _ -> styleTypes() }
                setOnClickListener {
                    if (query.type != type) {
                        genreNames = emptyMap()
                        val validGenres = HomeStyle.genres(type=="movie").map { it.first.toString() }.toSet()
                        change(query.copy(type=type, genres=query.genres.filter { it.key in validGenres },
                            choices=query.choices - Facet.STUDIO, sort=if (query.sort=="box") "popular" else query.sort))
                        filterMenu(null, onType = true) // the menu stays, its rows for the new type
                    }
                }
            }
            typeButtons += b
            types.addView(b, LinearLayout.LayoutParams(-2,dp(BAR_H - 6)))
        }
        page.addView(types, FrameLayout.LayoutParams(-2, dp(BAR_H)).apply { leftMargin = dp(MENU_PAD); topMargin = dp(MENU_TOP) })
        val clear = clearFiltersPill().apply {
            visibility = if (Facet.values().any(::active)) View.VISIBLE else View.GONE
            // Type and Sort stay; the remote goes to Genre (this pill goes once nothing is set).
            setOnClickListener { change(ExploreQuery(type=query.type, sort=query.sort)); filterMenu(Facet.GENRE) }
        }
        page.addView(clear, FrameLayout.LayoutParams(-2, dp(BAR_H), Gravity.END).apply { rightMargin = dp(MENU_PAD); topMargin = dp(MENU_TOP) })
        val rows = Facet.values().mapIndexed { i, f ->
            listRow(title(f), value(f), chevron = true, set = active(f)).apply {
                id = View.generateViewId()
                // People on Shows comes from the person's credits, which don't name a network.
                val enabled = query.movie || query.person == null || f != Facet.STUDIO
                isFocusable = enabled
                alpha = if (enabled) 1f else .38f
                setOnClickListener { open(f) }
                setOnKeyListener { _, code, e ->
                    if (code != KeyEvent.KEYCODE_DPAD_RIGHT) return@setOnKeyListener false
                    if (e.action == KeyEvent.ACTION_DOWN) open(f)
                    true
                }
                page.addView(this, FrameLayout.LayoutParams(-1, dp(BAR_H)).apply {
                    leftMargin = dp(MENU_PAD); rightMargin = dp(MENU_PAD); topMargin = dp(MENU_ROW_TOP + i * MENU_ROW_STEP)
                })
            }
        }
        // Up from Genre: the type in use; Down from the top row: Genre. Right from Shows is Clear All Filters, by name:
        // by sight the top bar's names and gear (faded, still focusable, on the same line) win, and the menu keeps the
        // remote, so it stayed on Shows.
        rows[0].nextFocusUpId = typeButtons[if (query.movie) 0 else 1].id
        (typeButtons + clear).forEach { it.nextFocusDownId = rows[0].id }
        if (clear.visibility == View.VISIBLE) {
            typeButtons[1].nextFocusRightId = clear.id
            clear.nextFocusLeftId = typeButtons[1].id
        }
        styleTypes()
        showPage(page, back = null, focus = if (onType) typeButtons[if (query.movie) 0 else 1]
            else rows[Facet.values().indexOf(at ?: Facet.GENRE)].takeIf { it.isFocusable } ?: rows[0])
    }

    /** The hero (with its buttons and menu) and the wash go with the catalogue; typed words, the keys and the people picker hide them. */
    protected fun showCatalogueControls(on: Boolean) {
        infoPanel.visibility = if (on) View.VISIBLE else View.GONE
        wash.visibility = infoPanel.visibility
        washBack.visibility = infoPanel.visibility
        if (on) return run { unseen?.let(::showInfo) }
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

    private fun styleTypes() = typeButtons.forEachIndexed { i, b -> b.pillState(b.isFocused, (i==0) == query.movie) }

    /** How many filters are set ("Filters · 2 ›") and Sort's name, after any change to the filters or the sort. */
    private fun updatePanel() {
        if (!::filters.isInitialized) return // a list's screen: no filters, its own Sort
        val set = Facet.values().count(::active) // Genre counts once however many genres; type and sort don't count
        filters.value.text = "· $set"
        filters.value.visibility = if (set == 0) View.GONE else View.VISIBLE
        styleFilters()
        fitSort(sortLabel())
    }

    private fun active(f: Facet) = query.without(f) != query &&
        !(query.person != null && !query.movie && f == Facet.STUDIO)

    private fun change(q: ExploreQuery) {
        query = q
        invalidateCatalogue()
        updatePanel()
        main.postDelayed(delayed, 300)
    }

    /** [f]'s list as a page of the Filters menu ([heroChoose]). */
    private fun chooseNear(f: Facet, options: List<String>, checked: Int = -1, focus: Int = maxOf(checked, 0), name: String = title(f),
                           back: (() -> Unit)? = null, right: ((Int) -> (() -> Unit)?)? = null, extra: View? = null,
                           stay: Boolean = false, checkedRows: Set<Int> = emptySet(), shown: (List<TextView>) -> Unit = {},
                           columns: Int = if (right != null) 1 else 3, pick: (Int)->Unit) =
        heroChoose(f, name, options, checked, focus, checkedRows, right, back, extra, stay, shown, columns, pick)

    /** The menu's row last used: the menu opens on it, and Back from the posters it narrowed goes back to it. */
    private var lastOpened: Facet? = null

    /** Back from the posters: the menu again, on the filter last used (or the first set), while any is set. */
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
                val page = pageToken // the menu as it was: another page opened meanwhile keeps the remote
                background({ Tmdb.genres(media) }) { answer ->
                    if (query.media == media && hasWindowFocus() && menuOpen && page == pageToken) answer.fold({ list ->
                        genreNames = list.toMap()
                        genrePicker(list)
                    }, { toastFailure(R.string.search_unavailable) })
                }
            }
            Facet.YEAR -> years()
            else -> {
                val options = options(f)
                // Studios' long names ("Walt Disney Pictures") get two wide columns; Network and Language keep three.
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
     * The menu's Genre page: Match All | Any at its top right, then the genres with ticks. It stays open while genres
     * are ticked, changing its rows in place, and the results behind it update live.
     */
    private fun genrePicker(list: List<Pair<Int,String>>) {
        fun ticked(i: Int) = if (i == 0) query.genres.isEmpty() else query.genres.any { it.key == list[i - 1].first.toString() }
        val all = text(R.string.filter_all, SMALL).apply { gravity = Gravity.CENTER; setPadding(dp(11), 0, dp(11), 0) }
        val any = text(R.string.ex_any, SMALL).apply { gravity = Gravity.CENTER; setPadding(dp(11), 0, dp(11), 0) }
        var rows = emptyList<TextView>()
        fun refresh() {
            all.pillState(focused = false, selected = !query.any)
            any.pillState(focused = false, selected = query.any)
            rows.forEachIndexed { i, row -> row.tick(ticked(i)) }
            rows.forEach(::styleTile) // tick() resets the gap; a tile keeps its own (flipping Match too)
        }
        val match = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            // 4 + the 26dp segment + 4 fills the page's 34dp title row, which clipped the segment at 8dp.
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(text(R.string.ex_match, BODY), wrap().apply { marginEnd = dp(8) })
            addView(LinearLayout(this@ExploreScreen).apply {
                background = HomeStyle.pill(SEGMENT)
                setPadding(dp(2), dp(2), dp(2), dp(2))
                addView(all, LinearLayout.LayoutParams(-2, dp(22)))
                addView(any, LinearLayout.LayoutParams(-2, dp(22)))
            })
            rowFocus()
            setOnClickListener { change(query.copy(any = !query.any)); refresh() }
        }
        // Opens on the first ticked genre, so flipping a pair to Any or adding one is a few presses away.
        val names = listOf(getString(R.string.filter_all)) + list.map { it.second }
        chooseNear(Facet.GENRE, names, extra = match, stay = true,
            focus = names.indices.firstOrNull { it > 0 && ticked(it) } ?: 0, checkedRows = names.indices.filter(::ticked).toSet(),
            shown = { rows = it; refresh() }) { i ->
            val pick = list.getOrNull(i - 1)?.let { Pick(it.first.toString(), it.second) }
            change(when {
                pick == null -> query.without(Facet.GENRE)
                pick in query.genres -> query.copy(genres = query.genres - pick)
                else -> query.copy(genres = query.genres + pick)
            })
            refresh()
        }
    }

    /** The app's pill states for chips and segments: white while focused, a faint pill when chosen, else bare words. */
    private fun TextView.pillState(focused: Boolean, selected: Boolean) {
        background = when { focused -> HomeStyle.pill(HomeStyle.WHITE); selected -> HomeStyle.pill(HomeStyle.OPEN_TAB); else -> null }
        val color = when { focused -> HomeStyle.BLACK; selected -> HomeStyle.WHITE; else -> TEXT_2 }
        setTextColor(color)
        compoundDrawablesRelative[2]?.setTint(color)
        typeface = if (focused || selected) semiBold else medium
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
            chooseNear(Facet.YEAR, tens.map { "${it}–${it+9}  ›" }, name = name, back = back,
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
        chooseNear(Facet.YEAR,listOf(getString(R.string.filter_all)) + decades.map { "${it}–${it+9}  ›" } +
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
            Pick("521","DreamWorks Animation"),Pick("10342","Studio Ghibli"),Pick("1632|35","Lionsgate"),Pick("3172","Blumhouse"))
            else HomeStyle.platforms.map { Pick(it.networks,it.name) }
        Facet.LANGUAGE -> listOf("en","ko","ja","es","fr","hi","de","it","pt","ar","zh").map { Pick(it,Locale.forLanguageTag(it).displayLanguage) }
        else -> emptyList()
    }

    protected fun invalidateCatalogue() {
        generation++
        sortPicked = false // a sort abandoned before its first page (typing, a filter) never pulls the remote later
        main.removeCallbacks(delayed)
        pending?.let(main::removeCallbacks)
        pending = null
        shown = null // a new catalogue's first title fills the hero afresh
    }

    /** A title's page or save couldn't be reached ([words] for a list that couldn't load: People, Genre). */
    private fun toastFailure(words: Int = R.string.ex_unavailable) = Toast.makeText(this,words,Toast.LENGTH_SHORT).show()

    protected fun clearGrid() {
        invalidateCatalogue()
        catalogueCards.forEach { it.unload() }
        catalogueCards.clear()
        loadedBand = -1
    }

    /** The grid's width: between the page's sides; while typing, the results area less the page's right margin. */
    private val gridWidth get() = if (wide) resources.displayMetrics.widthPixels - 2 * dp(SearchLayout.SIDE)
        else resultsScroll.layoutParams.width - dp(GRID_RIGHT)

    /** The catalogue was built for the other arrangement (the keys opened or closed over it): build it again. */
    protected fun gridOutOfDate() = gridWide != null && gridWide != wide

    protected fun catalogue(listName: String = "", onPage: ((Int, Boolean) -> Unit)? = null) {
        val g = generation
        val q = query
        updatePanel()
        val seen = mutableSetOf<String>()
        var next = 1
        var done = false
        var loading = false
        var failure: View? = null
        var row: LinearLayout? = null
        val wall = wide // this grid's arrangement, whatever happens to the page while its pages load
        gridWide = wall
        val cols = if (wall) SearchLayout.COLUMNS else COLUMNS
        val gap = dp(if (wall) WIDE_GAP else GRID_GAP)
        val rowGap = dp(if (wall) WIDE_GAP else GRID_ROW_GAP)
        val width = ((gridWidth - (cols - 1) * gap) / cols).coerceAtLeast(dp(48))
        gridStep = width * 3 / 2 + rowGap
        fun more() {
            if (loading || done || generation != g) return
            loading = true
            background({ page(q,next) }) { result ->
                if (generation != g) return@background
                loading = false
                if (next == 1) results.removeAllViews()
                val names = genreNames.ifEmpty { if (Locale.getDefault().language == "en") HomeStyle.genres(q.movie).toMap() else emptyMap() }
                result.fold({ page ->
                    failure?.let(results::removeView)
                    failure = null
                    if (next == 1 && page.metas == null) ExploreCatalogue.warmPeople(q.movie) // the Directors & Cast pop-up's list, built ahead
                    done = page.last
                    next = page.nextOffset ?: (next + 1)
                    val before = seen.size
                    fun addFilm(meta: Meta) {
                        if ((letterboxdList && Stremboxd.expired(meta.id)) || !seen.add(meta.id)) return
                        if (row == null || row!!.childCount == cols) {
                            // Home's ring sits just outside each card: the row lets it draw there.
                            row = LinearLayout(this).apply { clipChildren = false; clipToPadding = false }.also {
                                results.addView(it, LinearLayout.LayoutParams(-2,-2).apply {
                                    if (results.childCount == 0) topMargin = dp(RING_ROOM)
                                    bottomMargin = rowGap
                                })
                            }
                        }
                        val band = row!!
                        val column = band.childCount
                        val poster = meta.letterboxdPoster?.picture ?: meta.poster
                        val card = MediaCardView(this,meta.name,poster,null,widthPx = width,heightPx = width*3/2,
                            dimAlpha = 0f,fadeIn = false,home = true).apply { posterFallback = meta.letterboxdPoster?.wrapper }
                        val bandIndex = catalogueCards.size / cols
                        if (wall) { // the list-page layout
                            card.tag = meta
                            if (bandIndex == 0 && sortButton.view.visibility == View.VISIBLE) card.nextFocusUpId = sortButton.view.id
                            // Right on the last poster stays: Sort, beside the cast, is otherwise the nearest thing to its right.
                            card.id = View.generateViewId()
                            card.nextFocusRightId = card.id
                            catalogueCards.lastOrNull()?.nextFocusRightId = View.NO_ID
                        }
                        if (catalogueCards.isEmpty()) showInfo(meta) // until a poster has the remote: the first result
                        catalogueCards += card
                        // The first column keeps RING_ROOM/2 at its left, inside the scroller's clip, for the ring.
                        band.addView(card,LinearLayout.LayoutParams(width,width*3/2).apply { marginStart = if (column > 0) gap else dp(RING_ROOM / 2) })
                        card.setOnFocusChanged { has ->
                            if (has) {
                                showInfo(meta)
                                if (bandIndex != loadedBand) {
                                    val previous = loadedBand
                                    loadedBand = bandIndex
                                    if (previous >= 0) for (i in maxOf(0,previous-2)*cols until minOf(catalogueCards.size,(previous+3)*cols)) {
                                        if (kotlin.math.abs(i/cols-bandIndex)>2) catalogueCards[i].unload()
                                    }
                                    for (i in maxOf(0,bandIndex-2)*cols until minOf(catalogueCards.size,(bandIndex+3)*cols)) catalogueCards[i].load()
                                }
                                // The focused row to the top of the posters, every row the same step (rows are all one
                                // height, so it's counted); the hero stays where it is.
                                if (!wall) band.post { if (card.hasFocus()) resultsScroll.scrollTo(0,(band.top - dp(RING_ROOM)).coerceAtLeast(0)) }
                                else resultsScroll.scrollTo(0, bandIndex * gridStep)
                                if (results.indexOfChild(band) >= results.childCount-2) more()
                            }
                        }
                        var resolving = false
                        fun openTitle(id: String, save: Boolean) {
                            if (save) saveToWatchlist(WatchTitle(id,meta.type,meta.name,poster,meta.background))
                            else startActivity(Intent(this,DetailsActivity::class.java).putExtra("id",id).putExtra("type",meta.type)
                                .putExtra("name",meta.name).putExtra("poster",poster).putExtra("background",meta.background))
                        }
                        fun resolve(save: Boolean) {
                            if (meta.id.startsWith("tt")) return openTitle(meta.id, save)
                            // One lookup at a time (a second OK opened the title page twice); the poster dims while
                            // the IMDb id is found (up to 6 s on a cold cache).
                            if (resolving) return
                            resolving = true
                            card.alpha = RESOLVING_ALPHA
                            background({ ExploreCatalogue.details(meta).optJSONObject("external_ids")?.text("imdb_id") }) { answer ->
                                resolving = false
                                card.alpha = 1f
                                if (generation != g) return@background
                                // Save comes from the hold-OK menu, whose window gives focus back late: only opening the
                                // title page waits for the remote to still be on this poster.
                                if (!save && (!card.hasFocus() || !hasWindowFocus())) return@background
                                val id = answer.getOrNull() ?: return@background toastFailure()
                                openTitle(id, save)
                            }
                        }
                        card.setOnClickListener { resolve(false) }
                        card.setOnLongClickListener { choose(meta.name,listOf(getString(R.string.save_to_watchlist))) { resolve(true) }; true }
                        if (kotlin.math.abs(bandIndex-maxOf(loadedBand,0)) <= 2) card.load()
                    }
                    page.metas?.forEach(::addFilm) ?: page.titles.forEach { json ->
                        addFilm(discoverMeta(json,"tmdb:${json.getInt("id")}",q.movie,names))
                    }
                    // An add-on that ignores skip can repeat its full last page.
                    if (letterboxdList && before == seen.size) done = true
                    onPage?.invoke(seen.size, done)
                    // A list's first films take the remote; Search's do after a new sort picked from Sort.
                    if (before == 0 && (letterboxdList || (sortPicked && sortButton.view.hasFocus()))) catalogueCards.firstOrNull()?.requestFocus()
                    if (seen.isNotEmpty() || done) sortPicked = false
                    if (before == seen.size && !done) more()
                    else if (seen.isEmpty() && letterboxdList) {
                        clearInfo()
                        val message = if (page.metas.orEmpty().any { Stremboxd.expired(it.id) }) getString(R.string.lbx_catalog_expired, listName)
                            else getString(R.string.lbx_no_films)
                        results.addView(text(message, BODY))
                        heroButton.requestFocus()
                    } else if (seen.isEmpty()) emptySuggestions(g,q)
                }, {
                    sortPicked = false
                    if (catalogueCards.isEmpty()) clearInfo()
                    // One card for a failed page, whichever page. Retry on a later page asks for that page again and
                    // keeps the viewer's place; on the first it rebuilds the results, so the remote waits in the hero.
                    val message = if (letterboxdList) getString(R.string.lbx_unavailable, listName) else getString(R.string.search_popular_unavailable)
                    if (failure == null) failure = failed(message) {
                        if (next == 1) { heroButton.requestFocus(); refreshCatalogue() }
                        else { catalogueCards.lastOrNull()?.requestFocus(); more() }
                    }.also { results.addView(it) }
                })
            }
        }
        if (!letterboxdList && genreNames.isEmpty()) background({ Tmdb.genres(q.media).toMap() }) { answer ->
            if (query.media == q.media) answer.getOrNull()?.let { genreNames = it }
        }
        more()
    }

    /**
     * A row in the panel's language for lists on the page: words (and a count) on the dark, a white pill focused. A menu
     * row ([chevron]): its value fills the rest, right-aligned and cut with "…", a chevron after it; semibold tungsten
     * while [set].
     */
    private fun listRow(label: String, value: String? = null, rest: Int = 0, chevron: Boolean = false, set: Boolean = false): LinearLayout {
        val key = text(label, HomeStyle.INFO, color = TEXT).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        val restValue = if (set) TUNGSTEN else HomeStyle.LABEL_GREY
        val count = value?.let { text(it, HomeStyle.INFO, bold = set, color = restValue).apply {
            isSingleLine = true
            if (chevron) {
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setCompoundDrawablesRelative(null, null, getDrawable(R.drawable.ic_chevron_end)?.mutate()?.apply {
                    setBounds(0, 0, dp(9), dp(9)); setTint(restValue)
                }, null)
                compoundDrawablePadding = dp(8)
            }
        } }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14),0,dp(14),0)
            addView(key, if (count == null || chevron) LinearLayout.LayoutParams(-2,-2) else LinearLayout.LayoutParams(0,-2,1f))
            count?.let { addView(it, (if (chevron) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-2,-2)).apply { marginStart = dp(12) }) }
            rowFocus(rest = { if (rest != 0) HomeStyle.pill(rest) else null }, also = { on ->
                if (on) background = HomeStyle.pill(HomeStyle.WHITE)
                key.setTextColor(if (on) HomeStyle.BLACK else TEXT)
                key.typeface = if (on) semiBold else medium
                count?.setTextColor(if (on) FOCUSED_VALUE else restValue)
                if (chevron) count?.compoundDrawablesRelative?.get(2)?.setTint(if (on) FOCUSED_VALUE else restValue)
            })
        }
    }

    private fun emptySuggestions(g: Int,q: ExploreQuery) {
        clearInfo()
        results.addView(text(R.string.discover_empty,BODY,color = HomeStyle.WHITE),
            // 2 dp in: the grid's first column keeps 2 for its ring, so this lines up with the title and the posters (36).
            LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(10); bottomMargin = dp(10); marginStart = dp(2) })
        val alternatives = Facet.values().filter(::active).map { getString(R.string.search_remove_query,title(it)) to q.without(it) } +
            if (!q.any && q.genres.size>1) listOf(getString(R.string.ex_match)+" · "+getString(R.string.ex_any) to q.copy(any=true)) else emptyList()
        alternatives.forEach { (name,alternative) ->
            background({
                var page = ExploreCatalogue.page(alternative,1)
                // Director/writer lists have no total: count at most a few pages and say "+" past them.
                if (page.count >= 0) page.count to false else {
                    var n = 1
                    var count = page.titles.size
                    while (!page.last && n < COUNT_PAGES && generation == g) {
                        page = ExploreCatalogue.page(alternative,++n)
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

    /**
     * Five top-billed faces with their names, slots that keep their places while the remote moves (5A): small faces in
     * a row under the plot, their names under them from the start, on two lines.
     */
    private fun castFaces() = LinearLayout(this).apply {
        repeat(CAST_FACES) {
            addView(column(Gravity.START).apply {
                addView(FaceView(this@ExploreScreen).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PLACEHOLDER) }
                    clipToOutline = true
                }, LinearLayout.LayoutParams(dp(LIST_FACE), dp(LIST_FACE)))
                addView(text("", LIST_CAST_SP, color = HomeStyle.WHITE).onArt().apply {
                    gravity = Gravity.START; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, 0, dp(4), 0)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                visibility = View.INVISIBLE
            }, LinearLayout.LayoutParams(dp(LIST_FACE_STEP), -2))
        }
    }

    /**
     * The focused film as the hero (design 5A): its [band] (the film's title along the top), then under it at the left
     * year · length · genre and its scores, the plot in up to five lines and the top-billed cast; its [picture] at the
     * top right, where its trailer plays; and its [count] over [sort] beside the cast, shown even while the film's
     * words are hidden. Search puts Filters between them ([buildFilters]) and its menu in the
     * picture's place. It never moves or changes size; what the grid's answer holds shows at once, the rest after a
     * rest on the poster, into fixed-size slots.
     */
    private fun buildHero(band: View, picture: View, sort: View, count: TextView): View {
        infoFacts = text("", SMALL, color = HomeStyle.PLOT).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        infoGenres = text("", SMALL, color = HomeStyle.PLOT).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        infoScores = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (!letterboxdList) placeholders = List(2) {
            View(this).apply {
                background = rounded(PLACEHOLDER, 4)
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(12)).apply { marginEnd = dp(10) }
            }
        }
        infoOverview = text("", HERO_OVERVIEW_SP, color = OVERVIEW).apply {
            ellipsize = TextUtils.TruncateAt.END
            maxLines = if (letterboxdList) LIST_OVERVIEW_LINES else SEARCH_PLOT_LINES // the last ending in "…"
        }
        val textW = dp(LIST_TEXT_W)
        infoFacts.maxWidth = textW / 2 // leave room for the scores even with long catalog-provided facts
        infoOverview.includeFontPadding = false
        infoOverview.setLineSpacing(LIST_LINE * resources.displayMetrics.density - infoOverview.paint.getFontMetricsInt(null), 1f)
        infoFaces = castFaces()
        infoBody = column(Gravity.START).apply {
            addView(LinearLayout(this@ExploreScreen).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(infoFacts, LinearLayout.LayoutParams(-2, -2))
                addView(infoGenres, LinearLayout.LayoutParams(-2, -2, 1f).apply { marginStart = dp(14) })
                addView(infoScores, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(9) })
            }, LinearLayout.LayoutParams(-2, dp(18)).apply { topMargin = dp(4) })
            addView(infoOverview, LinearLayout.LayoutParams(textW, dp(LIST_OVERVIEW_H)).apply { topMargin = dp(6) })
            addView(infoFaces, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(7) })
            visibility = View.INVISIBLE
        }
        // The menu has the picture's rectangle, on the Directors & Cast pop-up's surface.
        pickerHost = object : FrameLayout(this) {
            // While it's open the remote stays in it: the buttons and the posters beyond its edges can't take focus.
            override fun focusSearch(focused: View?, direction: Int): View? =
                super.focusSearch(focused, direction)?.takeIf { isInside(it, this) } ?: focused
            // Left past its edge: one page back, or closed.
            override fun dispatchUnhandledMove(focused: View?, direction: Int) =
                if (direction == View.FOCUS_LEFT) backFromPicker() else super.dispatchUnhandledMove(focused, direction)
        }.apply {
            visibility = View.GONE
            // The picture's corners (Home's card radius), so none of it shows past the menu's.
            background = GradientDrawable().apply {
                setColor(HomeStyle.BLACK); setStroke(dp(1), GLASS_EDGE); cornerRadius = HomeStyle.CARD_RADIUS * resources.displayMetrics.density
            }
        }
        val heroFull = FrameLayout(this).apply {
            fun pictureRect() = FrameLayout.LayoutParams(dp(HomeStyle.WIDE_W), dp(HomeStyle.CARD_H), Gravity.END).apply {
                marginEnd = dp(SearchLayout.SIDE); topMargin = dp(SearchLayout.LIST_PICTURE_TOP)
            }
            addView(picture, pictureRect())
            // The band's size is fixed (the width between its margins), so a new title in it never lays out the page again.
            addView(band, FrameLayout.LayoutParams(-1, dp(LIST_BAND_H)).apply { marginStart = dp(SearchLayout.SIDE); marginEnd = dp(HomeStyle.WIDE_W + SearchLayout.SIDE + 16); topMargin = dp(LIST_BAND_TOP) })
            addView(infoBody, FrameLayout.LayoutParams(textW, -2).apply { marginStart = dp(SearchLayout.SIDE); topMargin = dp(LIST_BODY_TOP) })
            // The count centred on the faces' line and over Sort (its words centred across the block, as wide as the
            // pill); Sort under it from the block's left edge, centred on the cast names' two lines.
            val words = count.paint.fontMetricsInt // the count has no font padding: as tall as its ascent and descent
            val countH = words.descent - words.ascent
            val countTop = dp(LIST_FACES_TOP + LIST_FACE / 2) - countH / 2
            val names = ((infoFaces.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).paint.fontMetricsInt
            // Two lines with font padding, from castFaces' 4 dp under the faces.
            val namesMiddle = dp(LIST_FACES_TOP + LIST_FACE + 4) + (names.descent - names.top + names.bottom - names.ascent) / 2
            val pillH = dp(LIST_BAND_H)
            val sortTop = namesMiddle - pillH / 2
            if (!::filters.isInitialized) addView(column(Gravity.START).apply {
                addView(count, LinearLayout.LayoutParams(-1, countH))
                addView(sort, LinearLayout.LayoutParams(-2, pillH).apply { topMargin = sortTop - countTop - countH })
            }, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = dp(LIST_BLOCK_X); topMargin = countTop })
            // Search (owner, Neon's layout): no count; Filters centred on the cast faces, Sort 12 dp under it on the
            // names' line, both 140 wide between the fifth face and the picture.
            else {
                addView(column(Gravity.START).apply {
                    addView(filters.view, LinearLayout.LayoutParams(-1, pillH))
                    addView(sort, LinearLayout.LayoutParams(-1, pillH).apply { topMargin = dp(SEARCH_PILL_GAP) })
                }, FrameLayout.LayoutParams(dp(SEARCH_PILL_W), -2).apply { leftMargin = dp(SEARCH_BLOCK_X); topMargin = dp(SEARCH_FILTERS_TOP) })
                // The menu: the picture's own rectangle and corners, over it (the picture also hides while it's open).
                addView(pickerHost, pictureRect())
            }
        }
        infoPanel = heroFull
        return heroFull
    }

    /**
     * The list-page layout's hero (design 5A) at the bottom of [root]: Home's soft wash behind the page, then the band
     * ([name] until a film is shown), the film's picture, and the count over Sort, which [onSort] opens. Sort's Down goes
     * back to the last poster, its Up to [sortUp]; Left and Right stay. Text and Poster Size leaves the hero at 100%: it is
     * laid out at the grown size, as wide as the screen would be, then drawn back down, so its words, faces, Sort and
     * picture keep their places. Only the grid follows it.
     */
    protected fun listHero(root: FrameLayout, name: String, sortUp: View? = null, onSort: () -> Unit): View {
        fun washLayer(at: Int) = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            imageAlpha = 124 // 5A uses 34% brightness, using the same cached 70% Home wash.
            val inset = -dp(40)
            root.addView(this, at, FrameLayout.LayoutParams(-1, -1).apply { setMargins(inset, inset, inset, inset) })
        }
        washBack = washLayer(0)
        wash = washLayer(1)
        band = text(name, HomeStyle.ROW_TITLE, bold = true, color = HomeStyle.WHITE).apply {
            typeface = heavyFace
            textScaleX = BAND_TEXT_SCALE
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
        }
        count = text("", SORT_SP, color = HomeStyle.LABEL_GREY).apply { setSingleLine(); textScaleX = BAND_TEXT_SCALE; includeFontPadding = false; gravity = Gravity.CENTER_HORIZONTAL }
        sortButton = sortPill()
        sortButton.view.apply {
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
        picture = MediaCardView(this, "", null, null, widthPx = dp(HomeStyle.WIDE_W), heightPx = dp(HomeStyle.CARD_H), dimAlpha = 0f,
            home = true, wideW = dp(HomeStyle.WIDE_W)).apply {
            isFocusable = false
            onImageFailed = { clearPicture(); clearWash() }
        }
        val hero = buildHero(band, picture, sortButton.view, count).apply {
            pivotX = 0f; pivotY = 0f; scaleX = 1 / grow; scaleY = 1 / grow
        }
        root.addView(hero, 2, FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * grow).toInt(), dp(SearchLayout.LIST_GRID_TOP)))
        picture.expand(true, animate = false)
        updatePanel() // Search's Filters and Sort, styled from the first frame
        return hero
    }

    /** The list-page hero empty for a new grid: no film, no picture or wash, no count, [name] in the band. */
    protected fun clearListHero(name: String) {
        clearInfo()
        lastPoster = null
        clearPicture()
        clearWash()
        count.text = ""
        band.text = name
    }

    /**
     * The remote moved to [now] on the list-page layout: a poster's trailer after the rest. (Its title goes in the band
     * with the hero, [showInfo]; Sort and its list keep the last.)
     */
    protected fun listFocusMoved(now: View?) {
        preview?.stop()
        val meta = now?.tag as? Meta ?: return
        lastPoster = now
        if (meta === heroMeta) watchPreview(2_000L) else clearPicture()
    }

    /** Sort's name whole if the pill fits the block (Search's narrower pill); else without the word "Sort"; else cut, ending in "…". */
    protected fun fitSort(name: String) {
        val p = sortButton
        val room = dp(if (::filters.isInitialized) SEARCH_PILL_W else LIST_BLOCK_W)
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

    /** Sort's list beside it, centred top to bottom. */
    protected fun chooseSort(names: List<String>, checked: Int, pick: (Int) -> Unit) {
        val at = IntArray(2).also(sortButton.view::getLocationOnScreen)
        choose(getString(R.string.list_sort), names, checked = checked, widthDp = PICKER_W,
            anchorStartDp = ((at[0] + sortButton.view.width / grow) / resources.displayMetrics.density).toInt() + DROP, pick = pick)
    }

    /** After the rest on a poster: its backdrop in the picture and the wash, then its trailer after Home's 2 s. */
    private fun listArt(meta: Meta) {
        heroMeta = meta
        heroImdb = null
        val art = meta.background ?: Images.backgroundFor(meta.id)
        if (art == null) {
            clearPicture()
            clearWash()
            return
        }
        if (!menuOpen) picture.visibility = View.VISIBLE // under the menu it stays hidden until the menu closes
        picture.refresh(art, art)
        picture.load()
        if (heroMeta !== meta) return // a failed backdrop has already cleared the picture
        showWash(art, meta)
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
        if (currentFocus?.tag !== meta || !hasWindowFocus()) return
        // Trailers are found by IMDb id: Search's films (TMDb ids) wait for the one their details bring ([infoDetails]).
        val id = heroImdb ?: meta.id.takeIf { letterboxdList || it.startsWith("tt") } ?: return
        preview?.watch(picture, id, meta.type == "movie", dwell, motionSettled = { true },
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
    private fun showInfo(meta: Meta) {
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
        infoFacts.text = listOfNotNull(meta.year, meta.runtime).joinToString(DOT)
        // Search: only the first genre, so IMDb, Rotten Tomatoes and Letterboxd fit beside it.
        infoGenres.text = meta.genres.take(genresShown).joinToString(DOT)
        if (letterboxdList) { // a list's film: only its own Letterboxd score, with the facts at once; nothing asked
            infoScores.removeAllViews()
            addRatingLogos(infoScores, listOfNotNull(meta.letterboxdPoster?.score?.let { LETTERBOXD to it }), gap = 9)
            (infoScores.getChildAt(1) as? TextView)?.run { setTextColor(HomeStyle.WHITE); textSize = HERO_OVERVIEW_SP } // 5A: the score in white
        } else if (infoScores.getChildAt(0) !== placeholders[0]) { // Search: the grey bars until its scores come, made once
            infoScores.removeAllViews()
            placeholders.forEach(infoScores::addView)
        }
        infoOverview.text = if (meta.activity != null) "" else meta.description.orEmpty()
        // The art waits for the rest with the other lookups, so the large backdrop isn't decoded for every poster passed.
        pending = Runnable { if (shown === meta) { listArt(meta); infoDetails(meta) } }.also { main.postDelayed(it, HomeStyle.WASH_WAIT) }
    }

    private val genresShown get() = if (letterboxdList) 2 else 1

    /** Nothing for the hero: no matches, or the first page failed. */
    protected fun clearInfo() {
        shown = null
        unseen = null
        infoBody.visibility = View.INVISIBLE
    }

    /** The hero's length, cast, whole plot and (Search) ratings; each answer is dropped once another title has the hero. */
    private fun infoDetails(meta: Meta) {
        background({ ExploreCatalogue.details(meta) }) { answer ->
            if (shown !== meta) return@background
            val d = answer.getOrNull() ?: return@background run { if (!letterboxdList) infoScores.removeAllViews() }
            if (meta.activity != null || meta.description.isNullOrBlank()) infoOverview.text = d.text("overview")
            else if (cutShort(meta.description)) d.text("overview")?.takeIf { it.isNotBlank() }?.let { infoOverview.text = it }
            val id = d.optJSONObject("external_ids")?.text("imdb_id")
            // The top-billed cast's faces (TMDb's small profile pictures), in fixed slots.
            val cast = d.optJSONObject("credits")?.optJSONArray("cast").objects().take(CAST_FACES)
            for (i in 0 until infoFaces.childCount) {
                val slot = infoFaces.getChildAt(i) as LinearLayout
                val person = cast.getOrNull(i)
                slot.visibility = if (person == null) View.INVISIBLE else View.VISIBLE
                (slot.getChildAt(1) as TextView).text = person?.text("name").orEmpty().replaceFirst(' ', '\n')
                Images.load(person?.text("profile_path")?.let { "https://image.tmdb.org/t/p/w185$it" }, slot.getChildAt(0) as ImageView, dp(LIST_FACE))
            }
            val duration = d.optInt("runtime").takeIf { it>0 }?.let { runtime("$it min") }
                ?: d.optInt("number_of_seasons").takeIf { it>0 }?.let { resources.getQuantityString(R.plurals.seasons,it,it) }
            infoFacts.text = listOfNotNull(meta.year, duration ?: meta.runtime).joinToString(DOT)
            infoGenres.text = d.optJSONArray("genres").objects().take(genresShown).joinToString(DOT) { it.optString("name") }
            if (letterboxdList) return@background // no IMDb or MDBList on a list
            if (id == null) return@background infoScores.removeAllViews()
            if (heroMeta === meta) { heroImdb = id; watchPreview(2_000L - HomeStyle.WASH_WAIT) } // its trailer, by IMDb id
            val key = Settings.mdblistKey(this)
            background({
                // Each lookup waits on the shared pool: stop as soon as the remote has moved to another poster.
                val ratings = mdbRatings(id,key,meta.type).orEmpty()
                val imdb = if (shown !== meta) null else Stremio.savedAddons(authKey.orEmpty()).orEmpty().firstNotNullOfOrNull { addon ->
                    addon.savedMeta(meta.type,id)?.rating
                } ?: if (shown !== meta) null else runCatching {
                    JSONObject(Http.get("https://v3-cinemeta.strem.io/meta/${meta.type}/$id.json",timeoutMs=5000))
                        .optJSONObject("meta")?.text("imdbRating")
                }.getOrNull()
                shownRatings("both",imdb,ratings["letterboxd"],ratings["tomatoes"])
            }) {
                if (shown !== meta) return@background
                infoScores.removeAllViews()
                addRatingLogos(infoScores,it.getOrNull().orEmpty(),gap = 9) // all three, whole, in the hero's width
                for (i in 1 until infoScores.childCount step 2) (infoScores.getChildAt(i) as TextView).setTextColor(HomeStyle.WHITE) // 5A: scores in white
            }
        }
    }

    private val recentPrefs get() = getSharedPreferences("explore_people", MODE_PRIVATE)
    private val recentKey get() = Settings.profileKey(this,"recent")
    internal fun recentPeople(): List<Person> = runCatching {
        JSONArray(recentPrefs.getString(recentKey,"[]")).objects().map {
            Person(it.getInt("id"),it.getString("name"),it.getString("role"),it.text("photo"))
        }
    }.getOrDefault(emptyList())

    private fun rememberPerson(p: Person) {
        val array = JSONArray()
        (listOf(p)+recentPeople()).distinctBy { it.id }.take(8).forEach {
            array.put(JSONObject().put("id",it.id).put("name",it.name).put("role",it.role).putOpt("photo",it.photo))
        }
        recentPrefs.edit().putString(recentKey,array.toString()).apply()
    }

    internal fun selectPerson(p: Person) {
        rememberPerson(p)
        query = query.copy(person=p)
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
        var firstChoice = focusFirst
        fun focusChoice(view: View) {
            if (firstChoice && currentFocus === originalFocus) view.requestFocus()
            firstChoice = false
        }
        // Along the top: All People (no one chosen), then Directors and Cast, each showing only that half while ticked.
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        into.addView(top, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(RING_ROOM) })
        val all = listRow(getString(R.string.ex_all_people), rest = PLACEHOLDER).apply {
            if (query.person == null) (getChildAt(0) as TextView).apply { tick(true); setTextColor(TEXT) }
            setOnClickListener { query = query.without(Facet.PEOPLE); lookup(null,restoreTitle=false) }
        }
        top.addView(all, LinearLayout.LayoutParams(-2, dp(28)))
        val box = column(Gravity.START)
        into.addView(box, LinearLayout.LayoutParams(-1, -2))
        val r = HomeStyle.ringOut(this)
        val width = resultsScroll.layoutParams.width
        var found: List<Person> = emptyList()

        fun tile(p: Person, tileW: Int): View {
            val ring = View(this).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setStroke(r * 2, HomeStyle.RING_COLOR) }
                visibility = View.INVISIBLE
            }
            val name = text(p.name, SMALL, bold = true, color = TEXT).apply { gravity = Gravity.CENTER; maxLines = 2 }
            val tile = column(Gravity.CENTER_HORIZONTAL).apply {
                isFocusable = true
                setOnFocusChangeListener { _, has ->
                    ring.visibility = if (has) View.VISIBLE else View.INVISIBLE
                    name.setTextColor(if (has) HomeStyle.WHITE else TEXT)
                }
                setOnClickListener { selectPerson(p) }
                setOnLongClickListener {
                    val roles = listOf("actor" to R.string.ex_actor,"director" to R.string.ex_director,
                        "writer" to R.string.ex_writer,"any" to R.string.ex_role)
                    choose(p.name,roles.map { getString(it.second) },checked=roles.indexOfFirst { it.first==p.role }) {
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
            tile.addView(name, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(4) })
            tile.layoutParams = LinearLayout.LayoutParams(tileW, -2)
            return tile
        }
        /**
         * Two rows that scroll sideways together as the remote moves along them, with an arrow at each edge that has more.
         * Each screenful is the next six above six, so the first one is the old page's twelve most popular.
         */
        fun sideways(people: List<Person>): View {
            val rows = List(2) { LinearLayout(this).apply { clipChildren = false; clipToPadding = false } }
            val tileW = width * 10 / (FACES * 10 + 4) // six and a bit: the next face peeks in at the edge
            people.chunked(FACES * 2).forEach { screen ->
                screen.forEachIndexed { i, p -> tile(p, tileW).also { rows[i / FACES].addView(it); focusChoice(it) } }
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
            people.take(FACES * ALONE_ROWS).chunked(FACES).forEach { group ->
                val row = LinearLayout(this).apply { clipChildren = false; clipToPadding = false }
                box.addView(row, LinearLayout.LayoutParams(-2,-2).apply { bottomMargin = dp(10) })
                group.forEach { p -> tile(p, width / FACES).also { row.addView(it); focusChoice(it) } }
            }
        }
        fun show() {
            box.removeAllViews()
            // A director picked here is matched as one; everyone else (actors, writers) keeps their own role.
            val (directors, cast) = found.partition { p -> p.role == "director" }
            if (peopleShow != "actor") section(R.string.ex_directors, directors, alone = peopleShow == "director")
            if (peopleShow != "director") section(R.string.ex_cast, cast, alone = peopleShow == "actor")
            // Directors or Cast ticked and a typed name has none of them: say so, not an empty panel.
            if (box.childCount == 0) box.addView(text(R.string.discover_empty, BODY, color = TEXT_2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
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
            it.fold({ people -> found = people; show() },{toastFailure(R.string.search_unavailable)})
        }
    }

    /** A filter page's choice: white while focused, a chosen one in tungsten on the chosen filter's tint with its tick. */
    private fun styleTile(t: TextView) {
        val on = t.isFocused
        val ticked = t.compoundDrawablesRelative[2] != null
        t.background = when { on -> HomeStyle.pill(HomeStyle.WHITE); ticked -> outlined(CHOSEN_FILL, CHOSEN_EDGE); else -> outlined(SEGMENT, GLASS_EDGE) }
        val color = when { on -> HomeStyle.BLACK; ticked -> TUNGSTEN; else -> TEXT }
        t.setTextColor(color)
        t.compoundDrawablesRelative[2]?.setTint(color)
        t.compoundDrawablePadding = dp(TICK_GAP) // tick() sets its own; a tile needs the room for "Science Fiction"
        t.typeface = if (on || ticked) semiBold else medium
    }

    /**
     * [page] in the menu (opening it, fading in, if it's closed; pages swap at once), the remote on [focus] before
     * the page it replaces goes, so it never falls out of the menu. [back]: what Back and Left past its edge do (null:
     * the menu closes).
     */
    private fun showPage(page: View, back: (() -> Unit)?, focus: View) {
        val host = pickerHost
        pageToken++
        val old = host.getChildAt(0)
        host.addView(page, FrameLayout.LayoutParams(-1, -1))
        pickerBack = back
        if (!menuOpen) {
            menuOpen = true
            // The picture (backdrop and trailer) goes while the menu has its place: nothing can show past its edges.
            preview?.stop()
            picture.visibility = View.INVISIBLE
            host.visibility = View.VISIBLE
            host.alpha = 0f
            host.enter().alpha(1f).start()
        }
        focus.requestFocus()
        old?.let(host::removeView)
    }

    /** A filter's page: a back chevron, its [title] and [extra] along the top, the choices below. */
    private fun showPicker(title: String, extra: View?, body: View, back: () -> Unit, focus: View) {
        showPage(FrameLayout(this).apply {
            addView(LinearLayout(this@ExploreScreen).apply {
                gravity = Gravity.CENTER_VERTICAL
                // The chevron that points to the end, turned to point back (and mirrored with it right to left).
                addView(ImageView(this@ExploreScreen).apply { setImageResource(R.drawable.ic_chevron_end); scaleX = -1f },
                    LinearLayout.LayoutParams(dp(PAGE_CHEVRON), dp(PAGE_CHEVRON)).apply { marginEnd = dp(PAGE_CHEVRON_GAP) })
                addView(text(title, HomeStyle.ROW_TITLE + 2f, bold = true, color = HomeStyle.WHITE).apply {
                    isSingleLine = true; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                extra?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(20) }) }
            }, FrameLayout.LayoutParams(-1, dp(PAGE_TITLE_H)).apply {
                leftMargin = dp(PAGE_TITLE_X); rightMargin = dp(MENU_PAD); topMargin = dp(PAGE_TITLE_TOP)
            })
            addView(body, FrameLayout.LayoutParams(-1, -1).apply {
                leftMargin = dp(MENU_PAD); rightMargin = dp(MENU_PAD); topMargin = dp(PAGE_BODY_TOP); bottomMargin = dp(PAGE_BOTTOM)
            })
        }, back, focus)
    }

    /**
     * [chooseNear]'s choices as a page of the menu, [columnCount] columns of up to [PICK_ROWS] (filled downwards; more
     * scroll sideways), the poster rows below changing live. A pick goes back to the menu on [f]'s row unless [stay]
     * or the pick opens another page; Right on a row opens [right]'s list there; Back runs [back] (the list before)
     * or goes back to the menu. Up from a top row goes to [extra] (Genre's Match).
     */
    private fun heroChoose(f: Facet, title: String, items: List<String>, checked: Int, focus: Int, checkedRows: Set<Int>,
                           right: ((Int) -> (() -> Unit)?)?, back: (() -> Unit)?, extra: View?, stay: Boolean,
                           shown: (List<TextView>) -> Unit, columnCount: Int, pick: (Int) -> Unit) {
        val tiles = mutableListOf<TextView>()
        val columns = LinearLayout(this)
        // The Year pages (decades, a decade's years, Custom Range's From and To) are one scrolling column, as wide as
        // the menu: Right on a decade opens its years, Up and Down reach every row and Left steps back.
        val oneColumn = columnCount == 1
        val perColumn = if (oneColumn) items.size.coerceAtLeast(1) else ((items.size + columnCount - 1) / columnCount).coerceIn(1, PICK_ROWS)
        // Three columns of 135 dp fill the menu's 417 with two 6 dp gaps; two (Studio) are 205 wide.
        val chunks = items.chunked(perColumn)
        var widths = List(chunks.size) { if (oneColumn) -1 else dp((MENU_W - (columnCount - 1) * PICK_GAP) / columnCount) }
        // A name too long for its tile even ticked ("Action & Adventure", Shows): each column as wide as its longest
        // ticked name, the room left shared out, if they all fit without scrolling. Pages that fit keep equal columns.
        if (!oneColumn && chunks.size == columnCount) {
            val paint = text("", SMALL, bold = true).paint // a ticked or focused tile's words are semibold
            val need = chunks.map { c -> c.maxOf { paint.measureText(it) }.toInt() + dp(TILE_START + TILE_END + TICK_GAP + TICK_SIZE) }
            val room = dp(MENU_W) - (columnCount - 1) * dp(PICK_GAP)
            if (need.indices.any { need[it] > widths[it] } && need.sum() <= room) widths = need.map { it + (room - need.sum()) / columnCount }
        }
        if (extra != null && extra.id == View.NO_ID) extra.id = View.generateViewId()
        chunks.forEachIndexed { c, chunk ->
            val tileW = widths[c]
            columns.addView(column(Gravity.START).apply {
                chunk.forEachIndexed { r, label ->
                    val i = c * perColumn + r
                    val tile = text(label, SMALL).apply {
                        isFocusable = true
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER_VERTICAL
                        includeFontPadding = false
                        // A grid tile's words get the most room (12 in, 8 at the end); a Year row's line up with the menu's.
                        if (oneColumn) setPadding(dp(14), 0, dp(12), 0) else setPadding(dp(TILE_START), 0, dp(TILE_END), 0)
                        if (i == checked || i in checkedRows) tick(true)
                        // Straight up from a top tile: the top bar's names lie above column 1 and would win by sight.
                        if (r == 0 && extra != null) nextFocusUpId = extra.id
                        setOnFocusChangeListener { v, _ -> styleTile(v as TextView) }
                        setOnClickListener {
                            val page = pageToken
                            pick(i)
                            if (!stay && page == pageToken) filterMenu(f) else tiles.forEach(::styleTile)
                        }
                        if (right != null) setOnKeyListener { _, code, e ->
                            if (code != KeyEvent.KEYCODE_DPAD_RIGHT || e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                            right(i)?.let { it(); true } ?: false
                        }
                    }
                    tiles += tile
                    addView(tile, LinearLayout.LayoutParams(tileW, dp(PICK_H)).apply { if (r > 0) topMargin = dp(PICK_ROW_GAP) })
                }
            }, LinearLayout.LayoutParams(tileW, -2).apply { if (c > 0) marginStart = dp(PICK_GAP) })
        }
        val body = if (oneColumn) ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            addView(columns)
        } else HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(columns)
        }
        tiles.forEach(::styleTile)
        showPicker(title, extra, body, back ?: { filterMenu(f) }, tiles.getOrNull(focus) ?: tiles[0])
        shown(tiles)
        tiles.forEach(::styleTile)
    }

    /** The menu leaves the picture's place; with [focusButton] the remote goes back to Filters first. */
    protected fun closeMenu(focusButton: Boolean) {
        if (!menuOpen) return
        menuOpen = false
        pickerBack = null
        peopleToken++
        if (focusButton) filters.view.requestFocus()
        pickerHost.animate().cancel() // a fade-in still running
        pickerHost.visibility = View.GONE
        pickerHost.removeAllViews()
        if (heroMeta != null) picture.visibility = View.VISIBLE // the film's picture back (none: it stays hidden)
    }

    /** Back (or Left past the menu's edge) with the menu open: its page before, or closed. */
    protected fun backFromPicker(): Boolean {
        if (!menuOpen) return false
        val back = pickerBack
        if (back != null && currentFocus?.let { isInside(it, pickerHost) } == true) back() else closeMenu(focusButton = true)
        return true
    }

    /** The remote moved to [now]: out of the menu (the Directors & Cast pop-up), the menu closes. */
    protected fun focusMoved(now: View?) {
        if (now != null && menuOpen && !isInside(now, pickerHost)) closeMenu(focusButton = false)
    }

    protected companion object {
        // dp at 1080p. While typing: five ~126 dp posters with 10 dp gutters, 9 dp between rows, the grid stopping
        // 33 dp from the right edge (the keys at the left).
        const val GRID_GAP = 10
        const val GRID_ROW_GAP = 9
        const val GRID_RIGHT = 33
        const val COLUMNS = 5
        const val WIDE_GAP = 8 // the catalogue's posters: 8 dp apart both ways, the mockup's 16 px
        const val CAST_FACES = 5
        const val HERO_OVERVIEW_SP = 13.5f // a step under body size (14.5)
        // Search's Filters menu (design 2, 1080p px ÷ 2), in dp from the picture's top left (483, 16): Movies | Shows
        // and Clear All Filters 12 in and 10 down, then the rows; a page's title row centred 24 down, its back chevron
        // 17 in; its choices from 45, three columns of 135 x 24 tiles (Studio two of 205), 6 apart and 4 between rows.
        const val PANEL_RADIUS = 14 // the Directors & Cast pop-up's surface
        const val MENU_PAD = 12
        const val MENU_W = 417 // the picture's 441 less MENU_PAD each side
        const val MENU_TOP = 10
        // The designer's sign-off: the rows at 66, 106, 146, 186 and 226 on screen (28 high, 12 apart), 12 under the
        // segment and 10 over the menu's foot, as at its top.
        const val MENU_ROW_TOP = 50
        const val MENU_ROW_STEP = 40
        const val PAGE_TITLE_X = 17
        const val PAGE_TITLE_TOP = 7
        const val PAGE_TITLE_H = 34 // the Match segment's 26 and its 4s
        const val PAGE_CHEVRON = 13 // the back chevron's box: its ink starts about 504 on screen, the title at 520
        const val PAGE_CHEVRON_GAP = 7
        const val PAGE_BODY_TOP = 45
        const val PAGE_BOTTOM = 11 // seven rows of tiles fill the rest: 7 x 24 + 6 x 4 = 192
        const val PICK_ROWS = 7
        const val PICK_H = 24
        const val PICK_GAP = 6
        const val PICK_ROW_GAP = 4
        const val TILE_START = 12 // a tile's words: 12 in, 8 before the end, 2 before a tick
        const val TILE_END = 8
        const val TICK_GAP = 2
        const val TICK_SIZE = 16 // tick()'s check mark
        // Search (owner): a four-line plot (to 159 dp). Filters and Sort (Neon's layout): 140 wide at x 322 (18 past the
        // fifth face, 21 before the picture); Filters 196 to 222 on the faces' middle, Sort 12 under it, 234 to 260 on
        // the names' line, 12 over the first row's focus ring (272).
        const val SEARCH_PLOT_LINES = 4
        const val SEARCH_BLOCK_X = 322
        const val SEARCH_PILL_W = 140
        const val SEARCH_FILTERS_TOP = 196
        const val SEARCH_PILL_GAP = 12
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
        const val OVERVIEW = 0xFFD4CFC7.toInt()
        // A Letterboxd list's hero (design 5A, 1080p px ÷ 2): the band (the film's title) at 30 px, then (no title or
        // logo under it) the facts at 106, up to five 41 px plot lines at 154, then 88 px faces at 380, 112 px
        // apart, their names under them.
        const val LIST_BAND_TOP = 15
        const val LIST_BODY_TOP = 49
        const val LIST_TEXT_W = 420
        const val LIST_LINE = 20.5f // dp from one plot line to the next
        const val LIST_OVERVIEW_LINES = 5 // 5 × 20.5 = 102.5 dp of the 106
        const val LIST_OVERVIEW_H = 106
        const val LIST_FACE = 44
        const val LIST_FACE_STEP = 56 // design A: names 52 dp wide
        const val LIST_CAST_SP = 11f
        const val LIST_FACES_TOP = LIST_BODY_TOP + 4 + 18 + 6 + LIST_OVERVIEW_H + 7 // 190, as buildHero stacks them
        // The count over Sort (design A): one block 16 dp past the fifth face, up to the picture less 8 dp.
        const val LIST_BLOCK_X = SearchLayout.SIDE + (CAST_FACES - 1) * LIST_FACE_STEP + LIST_FACE + 16 // 320
        const val LIST_BLOCK_W = 155
    }
}
