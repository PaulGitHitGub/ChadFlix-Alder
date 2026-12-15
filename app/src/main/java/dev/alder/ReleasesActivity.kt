package dev.alder

import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun LocalDate.releaseDate(pattern: String): String {
    val locale = Locale.getDefault()
    val local = if (locale.language == "en" && (locale.country == "US" || locale.country.isEmpty())) when (pattern) {
        "EMMMd" -> "EEE, MMM d"
        "EEEEMMMd" -> "EEEE, MMM d"
        "MMMd" -> "MMM d"
        "yMMMM" -> "MMMM y"
        "MMMM" -> "LLLL"
        else -> "MMM d, y"
    } else DateFormat.getBestDateTimePattern(locale, pattern)
    return format(DateTimeFormatter.ofPattern(local, locale))
}

private const val FACTS_WAIT_MS = 300L

class ReleasesActivity : Screen() {
    private lateinit var profile: String
    private var today = LocalDate.now()
    private lateinit var dates: ReleaseWindow
    private lateinit var filters: ReleaseFilters
    private var page = ReleasePage()
    private var block = 1
    private var weekTotal: Pair<Pair<ReleaseWindow, ReleaseFilters>, Int>? = null // the whole window's count, from page 1 ([countAll])
    private var panelValues: (() -> Unit)? = null // the open Filters panel's words: a count that lands updates its Show N
    @Volatile private var generation = 0
    private var loading = false
    private var selected: ReleaseMovie? = null
    private var previous: ReleaseMovie? = null
    private var columnIndex = 0
    private class Day(val heading: TextView, val stack: FrameLayout, val cards: List<MediaCardView>, var index: Int)
    private var days = emptyList<Day>()

    private lateinit var art: ImageView
    private lateinit var wash: ImageView
    private lateinit var range: TextView
    private lateinit var name: TextView
    private lateinit var date: TextView
    private lateinit var facts: TextView
    private lateinit var plot: TextView
    private lateinit var week: TextView
    private lateinit var filter: TextView
    private lateinit var notify: TextView
    private var period = ""
    private lateinit var grid: FrameLayout
    private val rtl get() = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val scale get() = resources.displayMetrics.widthPixels / 960f
    private fun px(value: Int) = (value * scale).toInt()
    private val washOn by lazy { Settings.wash(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        profile = Profiles.active(this)?.id ?: return finish()
        filters = ReleaseFilters.read(this)
        dates = ReleaseWindow(today, filters.month)
        val root = FrameLayout(this).apply {
            clipChildren = false
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(HomeStyle.BLACK)
        }
        fun <T : View> T.at(x: Int, y: Int, w: Int, h: Int): T = also {
            root.addView(it, FrameLayout.LayoutParams(px(w), px(h), Gravity.START).apply {
                marginStart = px(x); topMargin = px(y)
            })
        }
        fun line(size: Float, bold: Boolean = false, color: Int = HomeStyle.WHITE) =
            text("", size, bold, color).apply {
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
        wash = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }.at(0, 0, 960, 540)
        View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x33000000, HomeStyle.BLACK))
        }.at(0, 0, 960, 540)
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(HomeStyle.PLACEHOLDER, 7)
            clipToOutline = true
        }.at(483, 23, 441, 248)
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(36, 20, 437, 30)
        // Design B's type: headings drawn a little tight, the date line semibold, the plot 394 wide on a 41 px line.
        heading.addView(line(19f, true).apply { setText(R.string.cal_title); maxWidth = px(260); letterSpacing = -0.021f })
        range = line(13f, color = TEXT_2)
        heading.addView(range, LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(13) })
        name = line(20.5f, true).apply { letterSpacing = -0.024f }.at(36, 61, 429, 30)
        date = line(14f, color = TUNGSTEN).apply { typeface = semiBoldFace }.at(36, 92, 429, 23)
        facts = line(13f, color = HomeStyle.PLOT).at(36, 119, 429, 21)
        plot = line(14f, color = HomeStyle.PLOT).apply {
            gravity = Gravity.TOP
            maxLines = 3
            setLineSpacing(0f, 1.2f)
        }.at(36, 147, 394, 87)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(36, 240, 440, 30)
        // Design B's pills: as wide as their words, 8 apart; quiet words (arrows, "Filters") lighter.
        fun control(click: () -> Unit) = line(13f).apply {
            typeface = semiBoldFace
            isFocusable = true
            gravity = Gravity.CENTER
            val quiet = HomeStyle.pill(0x19FFFFFF)
            val lit = HomeStyle.pill(HomeStyle.WHITE)
            background = quiet
            setPadding(px(13), 0, px(13), 0)
            setOnFocusChangeListener { _, on ->
                background = if (on) lit else quiet
                setTextColor(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
                compoundDrawablesRelative[0]?.setTint(currentTextColor)
                pills()
            }
            setOnClickListener { click() }
            controls.addView(this, LinearLayout.LayoutParams(-2, px(28)).apply {
                if (controls.childCount != 0) marginStart = px(8)
            })
        }
        week = control(::datesMenu)
        filter = control(::filtersMenu)
        notify = control { NotifyMe.open(this) }.apply {
            setText(R.string.notify_me)
            setCompoundDrawablesRelative(getDrawable(R.drawable.ic_notify)?.mutate()?.apply {
                setBounds(0, 0, px(12), px(12)); setTint(HomeStyle.WHITE)
            }, null, null, null)
            compoundDrawablePadding = px(7)
            setPaddingRelative(px(13), 0, px(13), 0)
        }
        grid = FrameLayout(this).apply { clipChildren = false }.at(36, 290, 888, 250)
        setContentView(root)
        filter.requestFocus()
    }

    override fun notifyChanged() {
        for (day in days) for (card in day.cards) {
            val movie = card.payload as ReleaseMovie
            card.showBellBadge(NotifyMe.isSet(movie.imdb ?: movie.meta.id))
        }
    }

    override fun onPause() {
        ++generation
        main.removeCallbacks(moreFacts) // left within its wait: no details asked for
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!::profile.isInitialized || profile != Profiles.active(this)?.id) return finish()
        notifyChanged()
        if (NotifyMe.tracking) NotifyChecks.start(this)
        val now = LocalDate.now()
        if (today != now) {
            today = now
            val keep = maxOf(today, selected?.day ?: dates.first)
            val anchor = if (filters.month && (keep.month != today.month || keep.year != today.year)) today else keep
            dates = ReleaseWindow(today.plusWeeks((anchor.toEpochDay() - today.toEpochDay()) / 7), filters.month,
                dates.day?.takeIf { it >= today })
            load()
        } else if (loading || page.next == 1 || filters.watchlists) {
            if (filters.watchlists) weekTotal = null // a watchlist edited meanwhile: counted again
            load(start = block)
        } else countAll(dates, filters) // one stopped by leaving (a title page, the player) goes on
    }

    private fun load(start: Int = 1, merge: Boolean = false, refresh: Boolean = false, keepWeek: Boolean = false) {
        val token = ++generation
        val query = filters
        val window = dates
        if (refresh) weekTotal = null
        block = start
        loading = true
        val prior = if (merge) page else ReleasePage(next = start)
        val old = selected
        if (!merge) {
            if (grid.hasFocus()) filter.requestFocus()
            clearGrid()
            page = prior
            info(null)
            name.setText(R.string.player_loading)
        }
        header()
        period = when {
            window.day != null -> window.day.releaseDate("MMMd")
            window.month -> getString(R.string.cal_month)
            window.start == today -> getString(R.string.lbx_this_week)
            else -> window.start.releaseDate("MMMd")
        }
        pills()
        background({ Releases.load(this, window, query, prior, refresh) { token == generation } }) { result ->
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@background
            loading = false
            page = result.getOrElse { prior.copy(failed = true) }
            render(if (merge) selected else old, keepWeek)
            countAll(window, query)
        }
    }

    /**
     * Design cal2's "Show 12 Movies" counts the whole window, from page 1 only: a later block's pages (Later Results, Down past
     * the last card) aren't the week. Its other pages are read once, quietly, while nothing else is asked ([generation]); an
     * open Filters panel shows the count as it lands.
     */
    private fun countAll(window: ReleaseWindow, query: ReleaseFilters) {
        val asked = window to query
        if (loading || weekTotal?.first == asked) return // loading: render went on to the next block, which counts then
        if (block == 1) {
            page.weekCount?.let { weekTotal = asked to it; panelValues?.invoke(); return }
            if (page.failed || page.staleHours != null) return
        }
        val from = if (block == 1) page else ReleasePage()
        val token = generation
        background({ Releases.whole(this, window, query, from) { token == generation } }) { result ->
            if (token != generation) return@background
            result.getOrNull()?.weekCount?.let { weekTotal = asked to it; panelValues?.invoke() }
        }
    }

    /** "December 2026 • US" (two months when the week spans them), then what's wrong with the results, if anything. */
    private fun header() {
        val last = dates.last.releaseDate("yMMMM")
        val month = when {
            dates.last.month == dates.first.month -> last
            dates.last.year == dates.first.year -> dates.first.releaseDate("MMMM") + " – " + last
            else -> dates.first.releaseDate("yMMMM") + " – " + last
        }
        val status = listOfNotNull(
            getString(R.string.cal_failed).takeIf { page.failed && page.movies.isNotEmpty() },
            getString(R.string.cal_incomplete).takeIf { page.partialLists },
            page.staleHours?.let { getString(R.string.cal_age, it) })
        range.text = (listOfNotNull(month, "US".takeIf { filters.us }) + status).joinToString(" • ")
        range.textScaleX = 1f
        range.textScaleX = minOf(1f, px(199) / range.paint.measureText(range.text.toString()))
    }

    /** The two pills' words: arrows and "Filters" quieter than the value, as in design B. */
    private fun pills() {
        fun quiet(on: Boolean) = if (on) 0x99000000.toInt() else TEXT_2
        fun SpannableStringBuilder.dim(words: String, on: Boolean, light: Boolean = false) = apply {
            val from = length
            append(words, ForegroundColorSpan(quiet(on)), 0)
            if (light && android.os.Build.VERSION.SDK_INT >= 28) setSpan(android.text.style.TypefaceSpan(mediumFace), from, length, 0)
        }
        week.text = SpannableStringBuilder().dim("‹", week.isFocused).append("   $period   ").dim("›", week.isFocused)
        // The default (home releases) shows no word (owner): "Filters ›", or "Filters Theatrical ›".
        val words = SpannableStringBuilder()
        if (filters.theatrical) words.dim(getString(R.string.ex_filters), filter.isFocused, light = true).append("  " + getString(R.string.cal_theatrical))
        else words.append(getString(R.string.ex_filters))
        filter.text = words.append("   ").dim("›", filter.isFocused)
    }

    private fun clearGrid() {
        for (day in days) day.cards.forEach { it.unload() }
        grid.removeAllViews()
        days = emptyList()
    }

    private fun render(old: ReleaseMovie?, keepWeek: Boolean) {
        val positions = days.mapNotNull { d -> (d.cards.getOrNull(d.index)?.payload as? ReleaseMovie)?.key }
        clearGrid()
        val movies = page.movies
        // No button above the dates (design B): a first snapshot with no match goes on to the next one by itself, once.
        if (movies.isEmpty() && page.more && !page.failed && page.staleHours == null && block == 1) return load(page.next, keepWeek = keepWeek)
        header()
        val span = (dates.last.toEpochDay() - dates.first.toEpochDay()).toInt() + 1
        val grouped = dates.day == null
        val columns = if (grouped) span else 7
        val step = px(120) * 3 / 2 + px(8)
        val nearest = movies.firstOrNull { it.key == old?.key } ?: movies.minByOrNull {
            kotlin.math.abs(it.day.toEpochDay() - (old?.day ?: dates.first).toEpochDay())
        }
        days = List(columns) { x ->
            val day = dates.first.plusDays(x.toLong())
            val films = if (grouped) movies.filter { it.day == day } else movies.filterIndexed { i, _ -> i % 7 == x }
            fun place(view: View, top: Int, height: Int) = grid.addView(view,
                FrameLayout.LayoutParams(px(120), px(height), Gravity.START).apply {
                    marginStart = px(x * 128); topMargin = px(top)
                })
            val heading = footText(14.5f, true, HomeStyle.PLOT).apply {
                typeface = semiBoldFace
                gravity = Gravity.CENTER
                if (grouped) text = dayLabel(day)
            }
            place(heading, 0, 22)
            val stack = FrameLayout(this).apply { clipChildren = false }
            place(stack, 30, 220)
            val cards = films.mapIndexed { y, movie ->
                val m = movie.meta
                MediaCardView(this, m.name, m.poster, widthPx = px(120), heightPx = step - px(8),
                    home = true, fadeIn = false).apply {
                    payload = movie
                    contentDescription = m.name + ", " + releaseLabel(movie)
                    setOnFocusChanged { if (it) select(x, y) }
                    releaseActions(this, movie) { if (filters.watchlists) load() }
                    if (NotifyMe.isSet(movie.imdb ?: m.id)) showBellBadge()
                    stack.addView(this, FrameLayout.LayoutParams(widthPx, heightPx).apply { topMargin = y * step })
                }
            }
            val index = films.indexOf(nearest).takeIf { it >= 0 } ?: films.indexOfFirst { it.key in positions }.coerceAtLeast(0)
            Day(heading, stack, cards, index)
        }
        for (d in days) if (d.cards.isNotEmpty()) display(d, d.index)
        if (nearest == null) {
            selected = null
            info(null)
            name.setText(when {
                page.failed -> R.string.cal_failed
                page.found || filters.genre != 0 -> R.string.cal_none
                else -> R.string.cal_empty
            })
            date.text = if (filters.theatrical) getString(R.string.cal_theatrical) else null
            plot.setText(R.string.cal_hint)
            if (!keepWeek) filter.requestFocus() // design B: nothing matches, Filters
        } else {
            columnIndex = days.indexOfFirst { it.cards.getOrNull(it.index)?.payload === nearest }
            if (keepWeek) select(columnIndex, days[columnIndex].index) else currentCard()?.requestFocus()
        }
    }

    private fun dayLabel(day: LocalDate) = if (day == today) getString(R.string.lbx_today) + ", " + day.releaseDate("MMMd")
        else day.releaseDate("EMMMd")
    // "Out Friday, Dec 18"; a theatrical date "In Theaters on Friday, Dec 18".
    private fun releaseLabel(movie: ReleaseMovie) = movie.day.releaseDate("EEEEMMMd").let {
        if (filters.theatrical) getString(R.string.cal_on, getString(R.string.notify_in_theaters), it) else getString(R.string.notify_digital, it)
    }

    private fun display(day: Day, index: Int) {
        day.index = index
        val top = day.cards[index]
        if (dates.day != null) day.heading.text = dayLabel((top.payload as ReleaseMovie).day)
        for (i in day.cards.indices) {
            val card = day.cards[i]
            val show = i == index || i == index + 1
            if (show) {
                card.translationY = -index * (top.heightPx + px(8)).toFloat()
                card.alpha = if (i == index) 1f else 0.74f
                card.visibility = View.VISIBLE
                card.load()
            } else if (card.visibility == View.VISIBLE) {
                card.visibility = View.INVISIBLE
                card.unload()
            }
        }
    }

    private fun select(x: Int, y: Int) {
        days[columnIndex].heading.setTextColor(HomeStyle.PLOT)
        columnIndex = x
        val day = days[x]
        day.heading.setTextColor(TUNGSTEN)
        if (y != day.index) display(day, y)
        selected = day.cards[y].payload as ReleaseMovie
        info(selected)
    }

    private fun info(movie: ReleaseMovie?) {
        val m = movie?.meta
        name.text = m?.name
        date.text = movie?.let(::releaseLabel)
        facts.text = movie?.facts
        main.removeCallbacks(moreFacts)
        if (movie != null && movie.facts == movie.basicFacts) main.postDelayed(moreFacts, FACTS_WAIT_MS)
        plot.text = m?.description
        art.visibility = if (m?.background == null) View.INVISIBLE else View.VISIBLE
        Images.load(m?.background, art, px(441), wide = true)
        if (washOn) Images.load(m?.background, wash, HomeStyle.WASH_W, look = HomeStyle.wash)
    }

    /** Design B's facts add the length and US certificate, from the movie's details (kept a day): once the remote rests on it. */
    private val moreFacts = Runnable {
        val movie = selected ?: return@Runnable
        // The dates worked out off the main thread, and kept only while the movie is still the one selected.
        background({ Releases.details(movie, false).let { it to CinemaOnly.calendarDates(it) } }) { result ->
            val (details, dates) = result.getOrNull() ?: return@background
            movie.withDetails(details)
            if (selected !== movie) return@background
            CinemaOnly.noteDates(details.releaseImdb(), movie.meta.id.substringAfter(':').toInt(), dates)
            facts.text = movie.facts
        }
    }

    private fun currentCard() = days.getOrNull(columnIndex)?.let { it.cards.getOrNull(it.index) }

    private fun step(direction: Int) {
        if (dates.day != null) return datesMenu()
        val next = dates.step(direction, today)
        if (next == dates) return
        dates = next
        load(keepWeek = week.isFocused)
    }

    /** Down past a day's last movie: the week's next results, if TMDB has more (no button for it in design B). */
    private fun more() {
        if (loading) return
        if (page.failed) load(block, merge = true)
        else if (page.more) if (page.next > block + 2) load(page.next) else load(block, merge = true)
    }

    private fun datesMenu() {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(res: Int, action: () -> Unit) { options += getString(res) to action }
        if (dates.day == null && dates.start > today) add(R.string.cal_previous) { step(-1) }
        add(R.string.lbx_today) { dates = ReleaseWindow(today, filters.month); load() }
        if (dates.day == null && (!dates.month || dates.last.dayOfMonth != today.lengthOfMonth())) add(R.string.cal_next) { step(1) }
        if (block > 1) add(R.string.cal_back) { load(block - 3) }
        // The next snapshot, while TMDB has more: the only way on from one with no match, as no card is there to go Down from.
        if (page.more && !page.failed && !loading) add(R.string.cal_later) { more() }
        add(R.string.cal_refresh) { load(block, refresh = true) }
        val window = dates.copy(day = null)
        var day = window.first
        while (day <= window.last) {
            val pick = day
            options += dayLabel(day) to {
                if (dates.day == null) previous = selected
                dates = window.copy(day = pick)
                load()
            }
            day = day.plusDays(1)
        }
        choose(getString(R.string.cal_dates), options.map { it.first }) { options[it].second() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        if (key == KeyEvent.KEYCODE_BACK && dates.day != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                dates = dates.copy(day = null)
                selected = previous
                load()
            }
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN || key !in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT)
            return super.dispatchKeyEvent(event)
        val dx = when (key) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (rtl) -1 else 1
            KeyEvent.KEYCODE_DPAD_LEFT -> if (rtl) 1 else -1
            else -> 0
        }
        val up = key == KeyEvent.KEYCODE_DPAD_UP
        when {
            grid.hasFocus() -> {
                val day = days[columnIndex]
                if (dx != 0) {
                    var x = columnIndex + dx
                    while (x in days.indices && days[x].cards.isEmpty()) x += dx
                    days.getOrNull(x)?.let { it.cards[it.index].requestFocus() }
                } else {
                    val y = day.index + if (up) -1 else 1
                    if (y < 0) filter.requestFocus()
                    else if (y < day.cards.size) {
                        display(day, y)
                        day.cards[y].requestFocus()
                    } else more()
                }
            }
            week.isFocused && dx != 0 -> if (event.repeatCount == 0) step(dx)
            dx != 0 -> if (dx > 0) notify.requestFocus() else if (notify.isFocused) filter.requestFocus() else week.requestFocus()
            up -> if (week.isFocused) filter.requestFocus() else week.requestFocus()
            else -> currentCard()?.requestFocus()
        }
        return true
    }

    private fun apply(value: ReleaseFilters) {
        filters = value
        filters.save(this)
        if (dates.month != value.month) dates = ReleaseWindow(today, value.month)
        load()
    }

    /** Design B's Filters panel (the Sort panel's look): three ‹ value › rows, three on/off rows, the note and Show Movies. */
    private fun filtersMenu() {
        var draft = filters
        val dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val panel = column(Gravity.START).apply { setPadding(dp(11), dp(12), dp(11), dp(12)) }
        val scroll = PillScrollView(this).apply {
            background = rounded(0xff1e1a16.toInt(), 15).apply { setStroke(dp(1), GLASS_EDGE) }
            addView(panel)
        }
        panel.addView(text(R.string.ex_filters, 14.5f, true).apply { setPadding(dp(12), dp(7), 0, dp(10)) })
        val values = mutableListOf<() -> Unit>()
        fun row(title: Int, end: TextView, click: () -> Unit, side: (Int) -> Unit) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPadding(dp(12), dp(5), dp(12), dp(5))
            addView(text(title, 13.5f), LinearLayout.LayoutParams(0, -2, 1f))
            end.maxWidth = dp(162)
            addView(end)
            rowFocus(6) { values.forEach { it() } }
            setOnClickListener { click(); values.forEach { it() } }
            setOnKeyListener { _, code, e ->
                if (e.action != KeyEvent.ACTION_DOWN || code !in KeyEvent.KEYCODE_DPAD_LEFT..KeyEvent.KEYCODE_DPAD_RIGHT) false
                else { side(if ((code == KeyEvent.KEYCODE_DPAD_RIGHT) != rtl) 1 else -1); values.forEach { it() }; true }
            }
            panel.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }
        // ‹ This Week ›: the value off-white, Tungsten on the focused row; the arrows quieter.
        fun option(title: Int, value: () -> String, change: (Int) -> Unit): LinearLayout {
            val current = text("", 13.5f).apply { gravity = Gravity.END }
            val view = row(title, current, { change(1) }, change)
            values += {
                val on = view.isFocused
                current.text = SpannableStringBuilder().append("‹", ForegroundColorSpan(TEXT_2), 0)
                    .append("   " + value() + "   ", ForegroundColorSpan(if (on) TUNGSTEN else TEXT), 0).append("›", ForegroundColorSpan(TEXT_2), 0)
            }
            return view
        }
        // On: a tick; off: "Off".
        fun toggle(title: Int, value: () -> Boolean, flip: () -> Unit) {
            val current = text("", 13.5f).apply { gravity = Gravity.END }
            val view = row(title, current, flip) { flip() }
            values += {
                val on = value()
                current.text = if (on) null else getString(R.string.state_off)
                current.setTextColor(if (view.isFocused) TUNGSTEN else TEXT)
                current.setCompoundDrawablesRelative(null, null, if (!on) null else getDrawable(R.drawable.ic_check)?.mutate()?.apply {
                    setBounds(0, 0, dp(13), dp(13)); setTint(if (view.isFocused) TUNGSTEN else TEXT)
                }, null)
            }
        }
        val genres = listOf(0 to getString(R.string.row_all_genres)) + HomeStyle.genres(true).map { it.first to HomeStyle.genreName(this, it.second) }
        fun genre() = genres.indexOfFirst { it.first == draft.genre }.coerceAtLeast(0)
        option(R.string.cal_dates, { getString(if (draft.month) R.string.cal_month else R.string.lbx_this_week) }) {
            draft = draft.copy(month = !draft.month)
        }
        val type = option(R.string.release_type, { getString(draft.label) }) { draft = draft.copy(theatrical = !draft.theatrical) }
        option(R.string.discover_genre, { genres[genre()].second }) { draft = draft.copy(genre = genres[(genre() + it).mod(genres.size)].first) }
        toggle(R.string.cal_popular, { draft.popular }) { draft = draft.copy(popular = !draft.popular) }
        toggle(R.string.cal_us, { draft.us }) { draft = draft.copy(us = !draft.us) }
        toggle(R.string.cal_lists, { draft.watchlists }) { draft = draft.copy(watchlists = !draft.watchlists) }
        panel.addView(text(R.string.cal_hint, 12f, color = TEXT_2).apply { setPadding(dp(12), dp(10), dp(12), dp(10)); setLineSpacing(0f, 1.17f) })
        // "Show 12 Movies" when the draft is what's on screen and its count is known; the chevron at the row's end.
        val count = text("", 13.5f, true)
        values += {
            val known = weekTotal?.takeIf { it.first == dates to filters }?.second
                .takeIf { draft == filters && !loading && !page.failed }
            count.text = known?.let { resources.getQuantityString(R.plurals.cal_show, it, it) } ?: getString(R.string.cal_apply)
        }
        val show = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            addView(count, LinearLayout.LayoutParams(0, -2, 1f))
            addView(text("›", 13.5f, true, TEXT_2))
            rowFocus(6)
            setOnClickListener { dialog.dismiss(); apply(draft) }
        }
        panel.addView(show, LinearLayout.LayoutParams(-1, dp(40)))
        values.forEach { it() }
        panelValues = { values.forEach { it() } }
        dialog.setOnDismissListener { panelValues = null }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(dp(343), -2)
            attributes = attributes.apply { x = if (rtl) -dp(16) else dp(16) }
            setDimAmount(0.5f)
        }
        dialog.show()
        type.requestFocus()
    }
}
