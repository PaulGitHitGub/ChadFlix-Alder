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
    const val SIDE = 36 // the hero's words, the controls row and the posters stop this far from the sides (72 px)
    const val COLUMNS = 9 // 92 dp posters
    const val HERO_H = 234 // the hero
    const val CONTROLS_TOP = 238 // the controls row, under the hero; the posters scroll under it
    // A Letterboxd list (design 5A): no top bar; the film's picture at the top right, the posters from 276 dp.
    const val LIST_PICTURE_TOP = 16 // Home's widened card (HomeStyle.WIDE_W x CARD_H), 32 px from the top
    const val LIST_GRID_TOP = 276
}

/**
 * Search's catalogue (the owner's Marquee): the focused title as a hero across the top, the controls row (Movies |
 * Shows, the filters, Clear All Filters and Sort) under it, then the posters, which scroll while the hero and the row
 * stay put. The filters' pickers open in the hero's place, the posters below changing live.
 */
abstract class ExploreScreen : Screen() {
    /** True while the catalogue's own arrangement shows (the keys closed); false while typing (keys left, results right). */
    protected var wide = false
    private var gridWide: Boolean? = null // the [wide] the grid on screen was built for
    private var gridColumns = COLUMNS
    private var gridStep = 0 // px from one poster row's top to the next's
    protected abstract val results: LinearLayout
    protected abstract val resultsScroll: ScrollView
    protected abstract fun lookup(facet: String?, restoreTitle: Boolean = true)
    protected abstract fun refreshCatalogue()
    /** The grid's [page], off the main thread: TMDb's discover here; a list's own films on a Letterboxd list. */
    internal open fun page(q: ExploreQuery, page: Int) = ExploreCatalogue.page(q, page)
    private var listLayout = false
    private var query = ExploreQuery()
    protected lateinit var peopleButton: View
    private lateinit var filterBar: View
    private lateinit var barRow: LinearLayout // the bar's pills, inside [filterBar]
    private lateinit var headingControls: View // Clear All Filters and Sort
    private lateinit var infoPanel: View
    private var unseen: Meta? = null // focused while the hero was hidden (typing): shown once it's back
    protected lateinit var sortControl: TextView
    private var downWhileLoading = false
    private var firstPageLoading = false
    private val rows = linkedMapOf<Facet, Pill>()
    private lateinit var clearFilters: TextView
    private val typeButtons = mutableListOf<TextView>()
    private var genreNames = emptyMap<Int,String>()
    private var loadedBand = -1
    @Volatile private var generation = 0
    private val catalogueCards = mutableListOf<MediaCardView>()
    @Volatile private var shown: Meta? = null // the info panel's title; read off the main thread by its rating lookups
    private var pending: Runnable? = null // the info panel's lookups, after a rest on the poster
    private lateinit var infoBody: View
    private var infoArt: ImageView? = null
    private lateinit var infoName: TextView
    private lateinit var infoLogo: ImageView
    private lateinit var infoCert: TextView
    private lateinit var infoFacts: TextView
    private lateinit var infoGenres: TextView
    private lateinit var infoScores: LinearLayout
    private lateinit var infoOverview: TextView
    private lateinit var infoFaces: LinearLayout // the top-billed cast's faces
    // The hero, and the picker that takes its place.
    private lateinit var heroFull: View
    private lateinit var pickerHost: FrameLayout
    private var pickerFacet: Facet? = null // the facet whose picker has the hero
    private var pickerBack: (() -> Unit)? = null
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
     * The controls row's right end: Clear All Filters while any is set, then the sort drop-down, "Sort: Popular ⌄",
     * whose OK opens the reliable sorts under it. Down goes to the posters.
     */
    protected fun buildSortControl(): View {
        clearFilters = clearFiltersPill().apply {
            setOnClickListener {
                sortControl.requestFocus() // this pill goes once nothing is set
                change(ExploreQuery(type=query.type, sort=query.sort))
            }
            setOnKeyListener(downToPosters)
        }
        sortControl = text("", SMALL).apply {
            id = View.generateViewId()
            isFocusable = true
            isSingleLine = true
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(11),0,dp(11),0)
            setCompoundDrawablesRelative(null, null, getDrawable(R.drawable.ic_chevron_down)?.mutate()?.apply {
                setBounds(0, 0, dp(10), dp(10))
            }, null)
            compoundDrawablePadding = dp(6)
            nextFocusRightId = id
            setOnClickListener { sortPicker() }
            setOnFocusChangeListener { _, _ ->
                downWhileLoading = false
                styleSort()
            }
            setOnKeyListener(downToPosters)
        }
        clearFilters.nextFocusRightId = sortControl.id
        styleSort()
        headingControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(clearFilters, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(BAR_GAP) })
            addView(sortControl, LinearLayout.LayoutParams(-2, -1))
        }
        return headingControls
    }

    /** Down from the filter bar or Sort: the first row's poster under it (or the first, once the first page comes). */
    private val downToPosters = View.OnKeyListener { v, code, event ->
        if (code != KeyEvent.KEYCODE_DPAD_DOWN || event.action != KeyEvent.ACTION_DOWN) return@OnKeyListener false
        val middle = { view: View -> IntArray(2).also(view::getLocationOnScreen)[0] + view.width / 2 }
        catalogueCards.take(gridColumns).minByOrNull { kotlin.math.abs(middle(it) - middle(v)) }?.requestFocus()
            ?: firstPageLoading.also { downWhileLoading = it }
    }

    /** The sorts as a list hanging under the control, its right edge on the control's; a pick restarts the catalogue. */
    private fun sortPicker() {
        val sorts = sorts()
        val (x, y) = under(sortControl, PICKER_W, alignEnd = true)
        choose(getString(R.string.list_sort), sorts.map { it.label }, checked = sorts.indexOfFirst { it.key == query.sort },
            widthDp = PICKER_W, anchorStartDp = x, anchorTopDp = y) { applySort(sorts[it]) }
    }

    private fun applySort(pick: Pick) {
        if (query.sort == pick.key) return
        query = query.copy(sort = pick.key)
        refreshCatalogue()
    }

    private fun styleSort() {
        sortControl.text = getString(R.string.list_sort) + ": " + sortLabel()
        sortControl.pillState(sortControl.hasFocus(), selected = true)
    }

    /**
     * The controls row's filters: Movies | Shows, then a pill per filter in [Facet]'s order showing its value ("Genre
     * Horror + Comedy"). It fits its width ([fitBar]); only a language too long for even cut words scrolls sideways.
     */
    protected fun buildFilterBar(): View {
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val types = LinearLayout(this).apply {
            background = outlined(SEGMENT, GLASS_EDGE)
            setPadding(dp(3),dp(3),dp(3),dp(3))
        }
        listOf("movie" to R.string.tab_movies, "series" to R.string.tab_shows).forEach { (type, name) ->
            val b = text(name, HomeStyle.INFO).apply {
                gravity = Gravity.CENTER
                isFocusable = true
                includeFontPadding = false
                setPadding(dp(10),0,dp(10),0)
                setOnKeyListener(downToPosters)
                setOnFocusChangeListener { _, _ -> styleTypes() }
                setOnClickListener {
                    if (query.type != type) {
                        genreNames = emptyMap()
                        val validGenres = HomeStyle.genres(type=="movie").map { it.first.toString() }.toSet()
                        change(query.copy(type=type, genres=query.genres.filter { it.key in validGenres },
                            choices=query.choices - Facet.STUDIO, sort=if (query.sort=="box") "popular" else query.sort))
                    }
                }
            }
            typeButtons += b
            types.addView(b, LinearLayout.LayoutParams(-2,dp(BAR_H - 6)))
        }
        bar.addView(types, LinearLayout.LayoutParams(-2,dp(BAR_H)))
        Facet.values().forEach { f ->
            val pill = filterPill(title(f))
            pill.view.apply {
                setOnFocusChangeListener { _, _ -> downWhileLoading = false; styleRow(f) }
                setOnClickListener { open(f) }
                setOnKeyListener(downToPosters)
            }
            bar.addView(pill.view, LinearLayout.LayoutParams(-2,dp(BAR_H)).apply { marginStart = dp(BAR_GAP) })
            rows[f] = pill
            if (f == Facet.PEOPLE) peopleButton = pill.view
        }
        barRow = bar
        filterBar = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
            addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) post { fitBar() }
            }
        }
        updatePanel()
        return filterBar
    }

    /** The whole bar in its width ([fitPills]). */
    private fun fitBar() = fitPills(barRow, filterBar.width, rows.values.map { it.value }, rows.values.map { it.key })

    private fun styleRow(f: Facet) {
        stylePill(rows[f] ?: return, active(f))
    }

    /** The controls row and the hero go with the catalogue; typed words, the keys and the people picker hide them. */
    protected fun showCatalogueControls(shown: Boolean) {
        filterBar.visibility = if (shown) View.VISIBLE else View.GONE
        headingControls.visibility = filterBar.visibility
        infoPanel.visibility = filterBar.visibility
        if (shown) unseen?.let(::showInfo) else closePicker(focusChip = false)
    }

    private fun styleTypes() = typeButtons.forEachIndexed { i, b -> b.pillState(b.isFocused, (i==0) == query.movie) }

    private fun updatePanel() {
        if (!::filterBar.isInitialized) return // a list's screen: no filters, its own Sort
        clearFilters.visibility = if (Facet.values().any(::active)) View.VISIBLE else View.GONE
        styleTypes()
        rows.forEach { (f, r) ->
            r.key.text = title(f)
            r.value.text = value(f)
            // People on Shows comes from the person's credits, which don't name a network.
            val enabled = query.movie || query.person == null || f != Facet.STUDIO
            r.view.isEnabled = enabled
            r.view.isFocusable = enabled
            r.view.alpha = if (enabled) 1f else .38f
            styleRow(f)
        }
        styleSort()
        filterBar.post { fitBar() }
    }

    private fun active(f: Facet) = query.without(f) != query &&
        !(query.person != null && !query.movie && f == Facet.STUDIO)

    private fun change(q: ExploreQuery) {
        query = q
        invalidateCatalogue()
        updatePanel()
        main.postDelayed(delayed, 300)
    }

    /** [f]'s list in the hero's place ([heroChoose]). */
    private fun chooseNear(f: Facet, options: List<String>, checked: Int = -1, focus: Int = maxOf(checked, 0), name: String = title(f),
                           back: (() -> Unit)? = null, right: ((Int) -> (() -> Unit)?)? = null, extra: View? = null,
                           stay: Boolean = false, checkedRows: Set<Int> = emptySet(), shown: (List<TextView>) -> Unit = {}, pick: (Int)->Unit) =
        heroChoose(f, name, options, checked, focus, checkedRows, right, back, extra, stay, shown, pick)

    /** The filter last opened from the controls row: Back from the posters it narrowed goes back to it. */
    private var lastOpened: Facet? = null

    /** Back from the posters: the menu that narrowed them opens again (the Directors & Cast pop-up, a picker), if it's still set. */
    protected fun reopenLastFilter(): Boolean {
        val f = lastOpened?.takeIf(::active) ?: return false
        open(f)
        return true
    }

    private fun open(f: Facet) {
        lastOpened = f
        when(f) {
            Facet.PEOPLE -> lookup("person")
            Facet.GENRE -> {
                if (genreNames.isNotEmpty()) return genrePicker(genreNames.toList())
                val media = query.media
                background({ Tmdb.genres(media) }) { answer ->
                    if (query.media == media && hasWindowFocus()) answer.fold({ list ->
                        genreNames = list.toMap()
                        genrePicker(list)
                    }, { toastFailure(R.string.search_unavailable) })
                }
            }
            Facet.YEAR -> years()
            else -> {
                val options = options(f)
                chooseNear(f, listOf(getString(R.string.filter_all)) + options.map { it.label },
                    options.indexOfFirst { it.key == query.choices[f]?.key }+1) { index ->
                    val option = options.getOrNull(index - 1)
                    change(if (option == null) query.without(f) else query.copy(choices = query.choices + (f to option)))
                }
            }
        }
    }

    /**
     * The Genre picker under its pill (A3): Match All | Any, then the genres with ticks. It stays open while genres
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
        }
        val match = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            // 4 + the 26dp segment + 4 fills the picker's 34dp title row, which clipped the segment at 8dp.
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

    /** The Year picker; [at]: the row the remote starts on, when Back comes out of one of its lists. */
    private fun years(at: Int? = null) {
        val now = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val decades = (now/10*10 downTo 1970 step 10).toList()
        fun set(low: Int?, high: Int, label: String) = change(query.copy(choices = query.choices +
            (Facet.YEAR to Pick("${low ?: ""}:$high",label))))
        // Back steps out one list at a time: a decade's years to its decades, To to From, From to the Year list.
        fun singles(name: String, decade: Int, low: Int = decade, back: () -> Unit, done: (Int) -> Unit) {
            val list = (minOf(now,decade+9) downTo maxOf(decade,low)).toList()
            chooseNear(Facet.YEAR,list.map(Int::toString),name = name,back = back) { done(list[it]) }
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
        downWhileLoading = false
        firstPageLoading = false
        generation++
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
        firstPageLoading = true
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
        gridColumns = cols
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
                        if ((listLayout && Stremboxd.expired(meta.id)) || !seen.add(meta.id)) return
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
                        if (listLayout) {
                            card.tag = meta
                            if (bandIndex == 0 && peopleButton.visibility == View.VISIBLE) card.nextFocusUpId = peopleButton.id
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
                                // height, so it's counted); the hero and the controls row stay where they are.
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
                    if (listLayout && before == seen.size) done = true
                    if (seen.isNotEmpty() || done) {
                        firstPageLoading = false
                        if (downWhileLoading && (sortControl.hasFocus() || filterBar.hasFocus())) catalogueCards.firstOrNull()?.requestFocus()
                        downWhileLoading = false
                    }
                    onPage?.invoke(seen.size, done)
                    if (listLayout && before == 0) catalogueCards.firstOrNull()?.requestFocus()
                    if (before == seen.size && !done) more()
                    else if (seen.isEmpty() && listLayout) {
                        clearInfo()
                        val message = if (page.metas.orEmpty().any { Stremboxd.expired(it.id) }) getString(R.string.lbx_catalog_expired, listName)
                            else getString(R.string.lbx_no_films)
                        results.addView(text(message, BODY))
                        peopleButton.requestFocus()
                    } else if (seen.isEmpty()) emptySuggestions(g,q)
                }, {
                    firstPageLoading = false
                    downWhileLoading = false
                    if (catalogueCards.isEmpty()) clearInfo()
                    // One card for a failed page, whichever page. Retry on a later page asks for that page again and
                    // keeps the viewer's place; on the first it rebuilds the results, so the remote waits in the bar.
                    val message = if (listLayout) getString(R.string.lbx_unavailable, listName) else getString(R.string.search_popular_unavailable)
                    if (failure == null) failure = failed(message) {
                        if (next == 1) { peopleButton.requestFocus(); refreshCatalogue() }
                        else { catalogueCards.lastOrNull()?.requestFocus(); more() }
                    }.also { results.addView(it) }
                })
            }
        }
        if (!listLayout && genreNames.isEmpty()) background({ Tmdb.genres(q.media).toMap() }) { answer ->
            if (query.media == q.media) answer.getOrNull()?.let { genreNames = it }
        }
        more()
    }

    /** A row in the panel's language for lists on the page: words (and a count) on the dark, a white pill focused. */
    private fun listRow(label: String, value: String? = null, rest: Int = 0): LinearLayout {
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
        results.addView(text(R.string.discover_empty,BODY,color = HomeStyle.WHITE),
            LinearLayout.LayoutParams(-2,-2).apply { topMargin = dp(10); bottomMargin = dp(10) })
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
                        setOnClickListener { peopleButton.requestFocus(); change(alternative) }
                    }, LinearLayout.LayoutParams(dp(380), dp(30)).apply { bottomMargin = dp(4) })
                }
            }
        }
    }

    /**
     * Five top-billed faces with their names, slots that keep their places while the remote moves. On a [list] (5A),
     * smaller faces in a row under the plot, their names under them from the start, on two lines.
     */
    private fun castFaces(list: Boolean) = LinearLayout(this).apply {
        val face = if (list) LIST_FACE else HERO_FACE
        repeat(CAST_FACES) { i ->
            addView(column(if (list) Gravity.START else Gravity.CENTER_HORIZONTAL).apply {
                addView(FaceView(this@ExploreScreen).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(PLACEHOLDER) }
                    clipToOutline = true
                }, LinearLayout.LayoutParams(dp(face), dp(face)))
                addView(text("", if (list) LIST_CAST_SP else HERO_CAST_SP, color = if (list) HomeStyle.WHITE else TEXT).onArt().apply {
                    gravity = if (list) Gravity.START else Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    if (list) setPadding(0, 0, dp(4), 0)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                visibility = View.INVISIBLE
            }, LinearLayout.LayoutParams(dp(if (list) LIST_FACE_STEP else HERO_FACE + 20), -2).apply { if (i > 0 && !list) marginStart = dp(5) })
        }
    }

    /**
     * The focused title as the hero across the top: its art fading into the black at the left and bottom, its logo
     * (or name), certificate · year · length · genres, scores and overview at the left, the top-billed cast at the
     * right, under the top bar. It never moves or changes size; a filter's picker takes its place while open
     * ([heroChoose]). What TMDb's discover answer holds shows at once; the rest comes after a rest on the poster, into
     * fixed-size slots.
     *
     * A list's screen (design 5A) passes its [band] (the film's title along the top), [picture] (the film's backdrop at
     * the top right, where its trailer plays), and its [count] over its [sort] pill, beside the cast, shown
     * even while the film's words are hidden: the left column moves up under the band with no title or logo (the
     * band shows the film's title), the rating ends the facts line, the plot has up to five lines and the cast goes
     * under it; Search's faded art isn't used.
     */
    protected fun buildHero(band: View? = null, picture: View? = null, sort: View? = null, count: TextView? = null): View {
        val list = band != null
        listLayout = list
        if (!list) infoArt = FadedArt(this, 0.45f, 1f).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        infoName = text("", HERO_NAME_SP, bold = true, color = HomeStyle.WHITE).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        infoLogo = ImageView(this).apply { adjustViewBounds = true; maxWidth = dp(HERO_LOGO_W); maxHeight = dp(HERO_TITLE_H) }
        infoCert = tag("", HomeStyle.WHITE).apply { visibility = View.GONE }
        infoFacts = text("", SMALL, color = if (list) HomeStyle.PLOT else TEXT_2).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        infoGenres = text("", SMALL, color = if (list) HomeStyle.PLOT else TEXT_2).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
        infoScores = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        infoOverview = text("", HERO_OVERVIEW_SP, color = OVERVIEW).apply {
            ellipsize = TextUtils.TruncateAt.END
            // As many whole lines as its slot holds (never more than three; a list's five), the last ending in "…".
            if (list) maxLines = LIST_OVERVIEW_LINES
            else addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop) maxLines = ((bottom - top) / lineHeight).coerceIn(1, HERO_OVERVIEW_LINES)
            }
        }
        val textW = dp(if (list) LIST_TEXT_W else HERO_TEXT_W)
        if (list) {
            infoFacts.maxWidth = textW / 2 // leave room for the list score even with long catalog-provided facts
            infoOverview.includeFontPadding = false
            infoOverview.setLineSpacing(LIST_LINE * resources.displayMetrics.density - infoOverview.paint.getFontMetricsInt(null), 1f)
        }
        infoFaces = castFaces(list)
        infoBody = column(Gravity.START).apply {
            if (!list) addView(FrameLayout(this@ExploreScreen).apply { // a list's band shows the film's title
                addView(infoName, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.START))
                addView(infoLogo, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START))
            }, LinearLayout.LayoutParams(textW, dp(HERO_TITLE_H)))
            addView(LinearLayout(this@ExploreScreen).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(infoCert, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                addView(infoFacts, LinearLayout.LayoutParams(-2, -2))
                addView(infoGenres, LinearLayout.LayoutParams(-2, -2, if (list) 1f else 0f).apply { marginStart = dp(14) })
                if (list) addView(infoScores, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(9) })
            }, LinearLayout.LayoutParams(if (list) -2 else textW, dp(if (list) 18 else 20)).apply { topMargin = dp(if (list) 4 else 6) })
            if (!list) addView(infoScores, LinearLayout.LayoutParams(textW, dp(18)).apply { topMargin = dp(6) })
            addView(infoOverview, LinearLayout.LayoutParams(textW, dp(if (list) LIST_OVERVIEW_H else HERO_OVERVIEW_H)).apply { topMargin = dp(if (list) 6 else 8) })
            if (list) addView(infoFaces, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(7) })
            visibility = View.INVISIBLE
        }
        heroFull = FrameLayout(this).apply {
            if (picture != null) addView(picture, FrameLayout.LayoutParams(dp(HomeStyle.WIDE_W), dp(HomeStyle.CARD_H), Gravity.END).apply {
                marginEnd = dp(SearchLayout.SIDE); topMargin = dp(SearchLayout.LIST_PICTURE_TOP)
            }) else addView(infoArt, FrameLayout.LayoutParams(dp(HERO_ART_W), -1, Gravity.END))
            // The top bar's words stay readable over bright art.
            if (!list) addView(View(this@ExploreScreen).apply {
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x99000000.toInt(), 0))
            }, FrameLayout.LayoutParams(-1, dp(96)))
            // The band's size is fixed (the width between its margins), so a new title in it never lays out the page again.
            band?.let { addView(it, FrameLayout.LayoutParams(-1, dp(LIST_BAND_H)).apply { marginStart = dp(SearchLayout.SIDE); marginEnd = dp(HomeStyle.WIDE_W + SearchLayout.SIDE + 16); topMargin = dp(LIST_BAND_TOP) }) }
            addView(infoBody, FrameLayout.LayoutParams(if (list) textW else -2, -2).apply { marginStart = dp(SearchLayout.SIDE); topMargin = dp(if (list) LIST_BODY_TOP else HERO_BODY_TOP) })
            if (sort != null && count != null) {
                // The count centred on the faces' line and over Sort (its words centred across the block, as wide as the
                // pill); Sort under it from the block's left edge, centred on the cast names' two lines. With no Sort the
                // count stays on the faces' line.
                val words = count.paint.fontMetricsInt // the count has no font padding: as tall as its ascent and descent
                val countH = words.descent - words.ascent
                val countTop = dp(LIST_FACES_TOP + LIST_FACE / 2) - countH / 2
                val names = ((infoFaces.getChildAt(0) as LinearLayout).getChildAt(1) as TextView).paint.fontMetricsInt
                // Two lines with font padding, from castFaces' 4 dp under the faces.
                val namesMiddle = dp(LIST_FACES_TOP + LIST_FACE + 4) + (names.descent - names.top + names.bottom - names.ascent) / 2
                val pillH = dp(LIST_BAND_H)
                addView(column(Gravity.START).apply {
                    addView(count, LinearLayout.LayoutParams(-1, countH))
                    addView(sort, LinearLayout.LayoutParams(-2, pillH).apply { topMargin = namesMiddle - pillH / 2 - countTop - countH })
                }, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = dp(LIST_BLOCK_X); topMargin = countTop })
            }
            if (!list) addView(infoFaces, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM).apply {
                rightMargin = dp(SearchLayout.SIDE); bottomMargin = dp(18)
            })
        }
        pickerHost = FrameLayout(this).apply { visibility = View.GONE }
        return FrameLayout(this).apply {
            addView(heroFull, FrameLayout.LayoutParams(-1, -1))
            addView(pickerHost, FrameLayout.LayoutParams(-1, -1).apply {
                leftMargin = dp(SearchLayout.SIDE); rightMargin = dp(SearchLayout.SIDE); topMargin = dp(PICKER_TOP)
            })
        }.also { infoPanel = heroFull }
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

    /** The remote moved to [now] on the list-page layout: a poster's film in the band, its trailer after the rest. */
    protected fun listFocusMoved(now: View?) {
        preview?.stop()
        val meta = now?.tag as? Meta ?: return
        lastPoster = now
        // The film's title in the band, as the hero follows it; Sort and its list keep the last. The band's size is
        // fixed (buildHero), so this only redraws it.
        band.text = meta.name
        if (meta === heroMeta) watchPreview(2_000L) else clearPicture()
    }

    /** Sort's name whole if the pill fits the block; else without the word "Sort"; else cut, ending in "…". */
    protected fun fitSort(name: String) {
        val p = sortButton
        stylePill(p, chosen = false, edge = false)
        p.value.text = name
        val gap = p.value.layoutParams as LinearLayout.LayoutParams
        p.value.maxWidth = Int.MAX_VALUE
        p.key.visibility = View.VISIBLE
        gap.marginStart = dp(SORT_GAP)
        p.value.layoutParams = gap // a margin changed in place isn't laid out until its params are set again
        val any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        p.view.measure(any, any)
        if (p.view.measuredWidth <= dp(LIST_BLOCK_W)) return
        p.key.visibility = View.GONE
        gap.marginStart = 0 // the name alone: the pill's own padding each side
        p.value.layoutParams = gap
        fitPills(p.view, dp(LIST_BLOCK_W), listOf(p.value), emptyList())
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
        // The art waits for the rest with the other lookups, so the large backdrop isn't decoded for every poster
        // passed; the last one fades out meanwhile.
        infoArt?.animate()?.alpha(0f)?.setDuration(QUICK_MS)?.start()
        for (i in 0 until infoFaces.childCount) infoFaces.getChildAt(i).visibility = View.INVISIBLE
        if (!listLayout) { // a list's hero has no title
            Images.load(null, infoLogo, 0) // and a late logo for the title before is dropped
            infoName.text = meta.name
            infoName.visibility = View.VISIBLE
        }
        infoCert.visibility = View.GONE
        infoFacts.text = if (listLayout) listOfNotNull(meta.year, meta.runtime).joinToString(DOT) else meta.year.orEmpty()
        infoGenres.text = meta.genres.take(2).joinToString(DOT)
        infoScores.removeAllViews()
        if (listLayout) { // a list's film: only its own Letterboxd score, with the facts at once; nothing asked
            addRatingLogos(infoScores, listOfNotNull(meta.letterboxdPoster?.score?.let { LETTERBOXD to it }), gap = 9)
            (infoScores.getChildAt(1) as? TextView)?.run { setTextColor(HomeStyle.WHITE); textSize = HERO_OVERVIEW_SP } // 5A: the score in white
        } else repeat(2) {
            infoScores.addView(View(this).apply { background = rounded(PLACEHOLDER, 4) },
                LinearLayout.LayoutParams(dp(48), dp(12)).apply { marginEnd = dp(10) })
        }
        infoOverview.text = if (listLayout && meta.activity != null) "" else meta.description.orEmpty()
        pending = Runnable { if (shown === meta) { heroArt(meta); infoDetails(meta) } }.also { main.postDelayed(it, HomeStyle.WASH_WAIT) }
    }

    /** The hero's backdrop (TMDb's large one), fading in once it's here; a list's screen puts it in its picture instead. */
    private fun heroArt(meta: Meta) {
        val art = infoArt ?: return listArt(meta)
        Images.load(meta.background, art, dp(HERO_ART_W), done = { if (shown === meta) art.enter().alpha(1f).start() })
    }

    /** The logo cropped to its ink, as the title page does, sized by its shape to fill the title's slot. */
    private fun sizeLogo() {
        val bitmap = (infoLogo.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return
        if (bitmap.width < 1 || bitmap.height < 1) return
        val aspect = bitmap.width.toDouble() / bitmap.height
        var h = minOf(HERO_TITLE_H.toDouble(), Math.sqrt(HERO_LOGO_AREA / aspect))
        var w = aspect * h
        if (w > HERO_LOGO_W) { w = HERO_LOGO_W.toDouble(); h = w / aspect }
        val density = resources.displayMetrics.density
        infoLogo.layoutParams = FrameLayout.LayoutParams((w * density).toInt().coerceAtLeast(1), (h * density).toInt().coerceAtLeast(1),
            Gravity.BOTTOM or Gravity.START)
    }

    /** Nothing for the hero: no matches, or the first page failed. */
    protected fun clearInfo() {
        shown = null
        unseen = null
        infoBody.visibility = View.INVISIBLE
        infoArt?.let { Images.load(null, it, 0) }
    }

    /** The hero's logo, certificate, length, cast and ratings; each answer is dropped once another title has the hero. */
    private fun infoDetails(meta: Meta) {
        fun loadLogo(id: String?) {
            id?.let(Images::logoFor)?.let { logo ->
                Images.load(logo, infoLogo, Images.TITLE_LOGO_PX, look = Images.trimmedLogo,
                    done = { if (shown === meta) { sizeLogo(); infoName.visibility = View.INVISIBLE } })
            }
        }
        background({ ExploreCatalogue.details(meta) }) { answer ->
            if (shown !== meta) return@background
            val d = answer.getOrNull() ?: return@background run { if (!listLayout) infoScores.removeAllViews() }
            if (listLayout && (meta.activity != null || meta.description.isNullOrBlank())) infoOverview.text = d.text("overview")
            else if (listLayout && cutShort(meta.description)) d.text("overview")?.takeIf { it.isNotBlank() }?.let { infoOverview.text = it }
            val id = d.optJSONObject("external_ids")?.text("imdb_id")
            if (!listLayout) loadLogo(id) // a list's hero has no title
            // The top-billed cast's faces (TMDb's small profile pictures), in fixed slots.
            val cast = d.optJSONObject("credits")?.optJSONArray("cast").objects().take(CAST_FACES)
            for (i in 0 until infoFaces.childCount) {
                val slot = infoFaces.getChildAt(i) as LinearLayout
                val person = cast.getOrNull(i)
                slot.visibility = if (person == null) View.INVISIBLE else View.VISIBLE
                (slot.getChildAt(1) as TextView).text = person?.text("name").orEmpty().let { if (listLayout) it.replaceFirst(' ', '\n') else it }
                Images.load(person?.text("profile_path")?.let { "https://image.tmdb.org/t/p/w185$it" }, slot.getChildAt(0) as ImageView, dp(if (listLayout) LIST_FACE else HERO_FACE))
            }
            val certificate = if (meta.type=="movie") d.optJSONObject("release_dates")?.optJSONArray("results").objects()
                .firstOrNull { it.text("iso_3166_1")=="US" }?.optJSONArray("release_dates").objects().firstNotNullOfOrNull { it.text("certification") }
                else d.optJSONObject("content_ratings")?.optJSONArray("results").objects().firstOrNull { it.text("iso_3166_1")=="US" }?.text("rating")
            val duration = d.optInt("runtime").takeIf { it>0 }?.let { runtime("$it min") }
                ?: d.optInt("number_of_seasons").takeIf { it>0 }?.let { resources.getQuantityString(R.plurals.seasons,it,it) }
            if (!listLayout) certificate?.let { infoCert.text = it; infoCert.visibility = View.VISIBLE }
            infoFacts.text = listOfNotNull(meta.year, duration ?: meta.runtime.takeIf { listLayout }).joinToString(DOT)
            infoGenres.text = d.optJSONArray("genres").objects().take(2).joinToString(DOT) { it.optString("name") }
            if (listLayout) return@background // no IMDb or MDBList on a list
            if (id == null) return@background infoScores.removeAllViews()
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

    /** A picker in the hero's place hides the hero; closed, it's back. */
    private fun styleHero() = heroFull.enter(PAGE_MS).alpha(if (pickerFacet != null) 0f else 1f).start()

    /** Up from anywhere in the controls row goes to [id] (Voice, in the top bar), not to whatever is straight above. */
    protected fun upFromControls(id: Int) =
        (typeButtons + rows.values.map { it.view } + listOf(clearFilters, sortControl)).forEach { it.nextFocusUpId = id }

    /** A hero picker's choice: white while focused, a chosen one in tungsten on the chosen filter's tint with its tick. */
    private fun styleTile(t: TextView) {
        val on = t.isFocused
        val ticked = t.compoundDrawablesRelative[2] != null
        t.background = when { on -> HomeStyle.pill(HomeStyle.WHITE); ticked -> outlined(CHOSEN_FILL, CHOSEN_EDGE); else -> outlined(SEGMENT, GLASS_EDGE) }
        val color = when { on -> HomeStyle.BLACK; ticked -> TUNGSTEN; else -> TEXT }
        t.setTextColor(color)
        t.compoundDrawablesRelative[2]?.setTint(color)
        t.typeface = if (on || ticked) semiBold else medium
    }

    /** The hero's picker: [title] and [extra] along the top, the choices below in columns, the hero hidden behind it. */
    private fun showPicker(f: Facet, title: String, extra: View?, body: View, back: (() -> Unit)?) {
        val host = pickerHost
        host.removeAllViews()
        host.addView(column(Gravity.START).apply {
            addView(LinearLayout(this@ExploreScreen).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(title, HomeStyle.ROW_TITLE + 2f, bold = true, color = HomeStyle.WHITE))
                extra?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(20) }) }
            }, LinearLayout.LayoutParams(-1, dp(34)))
            addView(body, LinearLayout.LayoutParams(-1, -1).apply { topMargin = dp(10) })
        }, FrameLayout.LayoutParams(-1, -1))
        pickerFacet = f
        pickerBack = back
        if (host.visibility != View.VISIBLE) { host.visibility = View.VISIBLE; host.alpha = 0f; host.enter().alpha(1f).start() }
        styleHero()
    }

    /**
     * [chooseNear]'s list in the hero's place, its choices in columns of [PICK_ROWS], the poster rows below
     * changing live. A pick closes it unless [stay]; Right on a row opens [right]'s list there; Back runs [back] (the
     * list before) or closes it, and the remote goes back to [f]'s pill.
     */
    private fun heroChoose(f: Facet, title: String, items: List<String>, checked: Int, focus: Int, checkedRows: Set<Int>,
                           right: ((Int) -> (() -> Unit)?)?, back: (() -> Unit)?, extra: View?, stay: Boolean,
                           shown: (List<TextView>) -> Unit, pick: (Int) -> Unit) {
        val tiles = mutableListOf<TextView>()
        val columns = LinearLayout(this)
        // A list whose rows open lists of their own (Year's decades, Custom Range's From and To) is one scrolling
        // column, as the drop-down is: Right on a row opens its list, and Up and Down reach every row.
        val perColumn = if (right != null) items.size.coerceAtLeast(1) else PICK_ROWS
        items.chunked(perColumn).forEachIndexed { c, chunk ->
            columns.addView(column(Gravity.START).apply {
                chunk.forEachIndexed { r, label ->
                    val i = c * perColumn + r
                    val tile = text(label, SMALL).apply {
                        isFocusable = true
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.END
                        gravity = Gravity.CENTER_VERTICAL
                        includeFontPadding = false
                        setPadding(dp(14), 0, dp(12), 0)
                        if (i == checked || i in checkedRows) tick(true)
                        setOnFocusChangeListener { v, _ -> styleTile(v as TextView) }
                        setOnClickListener {
                            if (!stay) closePicker(focusChip = true)
                            pick(i)
                            tiles.forEach(::styleTile)
                        }
                        if (right != null) setOnKeyListener { _, code, e ->
                            if (code != KeyEvent.KEYCODE_DPAD_RIGHT || e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                            right(i)?.let { it(); true } ?: false
                        }
                    }
                    tiles += tile
                    addView(tile, LinearLayout.LayoutParams(dp(PICK_W), dp(PICK_H)).apply { if (r > 0) topMargin = dp(PICK_GAP) })
                }
            }, LinearLayout.LayoutParams(-2, -2).apply { if (c > 0) marginStart = dp(PICK_GAP) })
        }
        val body = if (right != null) ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(24))
            addView(columns)
        } else HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            addView(columns)
        }
        showPicker(f, title, extra, body, back)
        tiles.forEach(::styleTile)
        tiles.getOrNull(focus)?.requestFocus()
        shown(tiles)
        tiles.forEach(::styleTile)
    }

    /** The picker leaves the hero; with [focusChip] the remote goes back to its pill. */
    protected fun closePicker(focusChip: Boolean) {
        val f = pickerFacet ?: return
        val host = pickerHost
        pickerFacet = null
        pickerBack = null
        peopleToken++
        host.visibility = View.GONE
        host.removeAllViews()
        styleHero()
        if (focusChip) rows[f]?.view?.requestFocus()
    }

    /** Back with a hero picker open: its list before, or closed. */
    protected fun backFromPicker(): Boolean {
        pickerFacet ?: return false
        val back = pickerBack
        if (back != null && currentFocus?.let { isInside(it, pickerHost) } == true) back() else closePicker(focusChip = true)
        return true
    }

    /** The remote moved to [now]: off the picker and the controls row, the picker closes. */
    protected fun focusMoved(now: View?) {
        if (now != null && pickerFacet != null && !isInside(now, pickerHost) && !isInside(now, filterBar) && !isInside(now, headingControls))
            closePicker(focusChip = false)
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
        // The hero: a 28 sp title (or logo), the overview at body size, the cast at its lower right.
        const val HERO_NAME_SP = 28f
        // The title's slot starts 11 dp under the top bar (its avatar and capsule end at 47 dp), so no logo or name ever
        // reaches up to them; the logo is fitted inside it (down, never up), bottom-aligned on the facts line.
        const val HERO_TITLE_H = 52
        const val HERO_BODY_TOP = 58
        const val HERO_LOGO_W = 300
        const val HERO_LOGO_AREA = 8800.0 // about the title page's logo (8976 dp², Images.logoSizePx), for the smaller slot
        const val HERO_TEXT_W = 430
        const val HERO_OVERVIEW_SP = 13.5f // a step under body size (14.5)
        const val HERO_OVERVIEW_LINES = 3
        const val HERO_OVERVIEW_H = 52 // three lines at 13.5 sp
        const val HERO_ART_W = 680
        const val HERO_FACE = 49 // owner: the cast 10% smaller (54 dp faces, 12.5 sp names before)
        const val HERO_CAST_SP = 11.25f
        // The pickers in the hero's place, under the top bar: choices in columns of four.
        const val PICKER_TOP = 50
        const val PICK_ROWS = 4
        const val PICK_W = 164
        const val PICK_H = 26
        const val PICK_GAP = 6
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
