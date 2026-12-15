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
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun LocalDate.releaseDate(pattern: String): String {
    val locale = Locale.getDefault()
    val local = if (locale.language == "en" && (locale.country == "US" || locale.country.isEmpty())) when (pattern) {
        "EMMMd" -> "EEE, MMM d"
        "EEEEMMMd" -> "EEEE, MMM d"
        "MMMd" -> "MMM d"
        else -> "MMM d, y"
    } else DateFormat.getBestDateTimePattern(locale, pattern)
    return format(DateTimeFormatter.ofPattern(local, locale))
}

class ReleasesActivity : Screen() {
    private lateinit var profile: String
    private var today = LocalDate.now()
    private lateinit var dates: ReleaseWindow
    private lateinit var filters: ReleaseFilters
    private var page = ReleasePage()
    private var block = 1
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
    private lateinit var action: TextView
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
        heading.addView(line(19f, true).apply { setText(R.string.cal_title); maxWidth = px(260) })
        range = line(13f, color = TEXT_2)
        heading.addView(range, LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(13) })
        name = line(20.5f, true).at(36, 61, 429, 30)
        date = line(14f, true, TUNGSTEN).at(36, 92, 429, 23)
        facts = line(13f, color = HomeStyle.PLOT).at(36, 119, 429, 21)
        plot = line(14f, color = HomeStyle.PLOT).apply {
            gravity = Gravity.TOP
            maxLines = if (largeText) 3 else 4
            setLineSpacing(0f, 1.12f)
        }.at(36, 147, 407, 87)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(36, 240, 440, 30)
        fun control(label: String, width: Int, click: () -> Unit) = line(13f, true).apply {
            text = label
            isFocusable = true
            gravity = Gravity.CENTER
            val quiet = HomeStyle.pill(0x19FFFFFF)
            val lit = HomeStyle.pill(HomeStyle.WHITE)
            background = quiet
            setPadding(px(7), 0, px(7), 0)
            setOnFocusChangeListener { _, on ->
                background = if (on) lit else quiet
                setTextColor(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
                compoundDrawablesRelative[0]?.setTint(currentTextColor)
            }
            setOnClickListener { click() }
            controls.addView(this, LinearLayout.LayoutParams(px(width), px(28)).apply {
                if (controls.childCount != 0) marginStart = px(8)
            })
        }
        week = control("", 130, ::datesMenu)
        filter = control("", 165, ::filtersMenu)
        notify = control(getString(R.string.notify_me), 128) { NotifyMe.open(this) }.apply {
            setCompoundDrawablesRelative(getDrawable(R.drawable.ic_release_bell)?.mutate()?.apply {
                setBounds(0, 0, px(15), px(15)); setTint(HomeStyle.WHITE)
            }, null, null, null)
            setPaddingRelative(px(13), 0, px(9), 0)
        }
        action = line(12f, true, TUNGSTEN).apply {
            gravity = Gravity.CENTER
            rowFocus()
            setOnClickListener { nextAction() }
        }.at(36, 271, 888, 19)
        grid = FrameLayout(this).apply { clipChildren = false }.at(36, 290, 888, 250)
        setContentView(root)
        filter.requestFocus()
    }

    override fun notifyChanged() {
        val count = NotifyMe.store(this).list?.films?.size ?: 0
        val label = getString(R.string.notify_me)
        notify.text = if (count > 0) "$label · $count" else label
        for (day in days) for (card in day.cards) {
            val movie = card.payload as ReleaseMovie
            card.showReleaseBell(NotifyMe.isSet(movie.imdb ?: movie.meta.id))
        }
    }

    override fun onPause() {
        ++generation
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
        } else if (loading || page.next == 1 || filters.watchlists) load(start = block)
    }

    private fun load(start: Int = 1, merge: Boolean = false, refresh: Boolean = false, keepWeek: Boolean = false) {
        val token = ++generation
        val query = filters
        val window = dates
        block = start
        loading = true
        val prior = if (merge) page else ReleasePage(next = start)
        val old = selected
        if (!merge) {
            if (grid.hasFocus() || action.isFocused) filter.requestFocus()
            clearGrid()
            page = prior
            info(null)
            name.setText(R.string.player_loading)
        }
        val year = if (window.first.year == window.last.year) "" else "y"
        val span = if (window.day != null) window.day.releaseDate("yMMMd")
            else window.first.releaseDate(year + "MMMd") + " – " + window.last.releaseDate("yMMMd")
        range.text = "$span · US"
        range.textScaleX = 1f
        range.textScaleX = minOf(1f, px(199) / range.paint.measureText(range.text.toString()))
        val period = when {
            window.day != null -> window.day.releaseDate("MMMd")
            window.month -> getString(R.string.cal_month)
            window.start == today -> getString(R.string.lbx_this_week)
            else -> window.start.releaseDate("MMMd")
        }
        week.text = "‹  $period  ›"
        filter.text = getString(R.string.ex_filters) + "  " + getString(query.label) + "  ›"
        action.visibility = View.INVISIBLE
        background({ Releases.load(this, window, query, prior, refresh) { token == generation } }) { result ->
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@background
            loading = false
            page = result.getOrElse { prior.copy(failed = true) }
            render(if (merge) selected else old, keepWeek)
        }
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
        val status = listOfNotNull(
            getString(R.string.cal_failed).takeIf { page.failed && movies.isNotEmpty() },
            getString(R.string.cal_selection).takeIf { page.more || block > 1 },
            getString(R.string.cal_incomplete).takeIf { page.partialLists },
            page.staleHours?.let { getString(R.string.cal_age, it) },
            if (page.failed) getString(R.string.action_try_again)
            else if (page.staleHours != null) getString(R.string.cal_refresh)
            else if (page.more) getString(R.string.cal_more)
            else if (page.found && movies.isEmpty() && filters.preset != ReleasePreset.ALL) getString(R.string.cal_show_all) else null
        )
        action.text = status.joinToString("  ·  ")
        action.visibility = if (status.isEmpty()) View.INVISIBLE else View.VISIBLE
        val span = (dates.last.toEpochDay() - dates.first.toEpochDay()).toInt() + 1
        val grouped = filters.sort == 0 && dates.day == null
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
            val heading = footText(14f, true, HomeStyle.PLOT).apply {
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
                    if (NotifyMe.isSet(movie.imdb ?: m.id)) showReleaseBell()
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
                page.found || filters.genre != 0 || filters.language.isNotEmpty() || filters.hour -> R.string.cal_none
                else -> R.string.cal_empty
            })
            date.text = getString(filters.label) + " · " + getString(filters.preset.label)
            plot.setText(R.string.cal_hint)
            if (!keepWeek) (if (page.failed) action else filter).requestFocus()
        } else {
            columnIndex = days.indexOfFirst { it.cards.getOrNull(it.index)?.payload === nearest }
            if (keepWeek) select(columnIndex, days[columnIndex].index) else currentCard()?.requestFocus()
        }
    }

    private fun dayLabel(day: LocalDate) = if (day == today) getString(R.string.lbx_today) + ", " + day.releaseDate("MMMd")
        else day.releaseDate("EMMMd")
    private fun releaseLabel(movie: ReleaseMovie) = getString(R.string.cal_on, getString(filters.label), movie.day.releaseDate("EEEEMMMd"))

    private fun display(day: Day, index: Int) {
        day.index = index
        val top = day.cards[index]
        if (filters.sort != 0 || dates.day != null) day.heading.text = dayLabel((top.payload as ReleaseMovie).day)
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
        plot.text = m?.description
        art.visibility = if (m?.background == null) View.INVISIBLE else View.VISIBLE
        Images.load(m?.background, art, px(441), wide = true)
        if (washOn) Images.load(m?.background, wash, HomeStyle.WASH_W, look = HomeStyle.wash)
    }

    private fun currentCard() = days.getOrNull(columnIndex)?.let { it.cards.getOrNull(it.index) }

    private fun step(direction: Int) {
        if (dates.day != null) return datesMenu()
        val next = dates.step(direction, today)
        if (next == dates) return
        dates = next
        load(keepWeek = week.isFocused)
    }

    private fun nextAction() {
        when {
            page.failed -> load(block, merge = true)
            page.staleHours != null -> load(block, refresh = true)
            page.more -> if (page.next > block + 2) load(page.next) else load(block, merge = true)
            page.found && page.movies.isEmpty() && filters.preset != ReleasePreset.ALL -> apply(filters.copy(preset = ReleasePreset.ALL))
            else -> datesMenu()
        }
    }

    private fun datesMenu() {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(res: Int, action: () -> Unit) { options += getString(res) to action }
        if (dates.day == null && dates.start > today) add(R.string.cal_previous) { step(-1) }
        add(R.string.lbx_today) { dates = ReleaseWindow(today, filters.month); load() }
        if (dates.day == null && (!dates.month || dates.last.dayOfMonth != today.lengthOfMonth())) add(R.string.cal_next) { step(1) }
        if (block > 1) add(R.string.cal_back) { load(block - 3) }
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
                    if (y < 0) {
                        if (action.visibility == View.VISIBLE) action.requestFocus() else filter.requestFocus()
                    } else if (y < day.cards.size) {
                        display(day, y)
                        day.cards[y].requestFocus()
                    }
                }
            }
            action.isFocused -> if (up || dx != 0 || currentCard() == null) filter.requestFocus() else currentCard()?.requestFocus()
            week.isFocused && dx != 0 -> if (event.repeatCount == 0) step(dx)
            dx != 0 -> if (dx > 0) notify.requestFocus() else if (notify.isFocused) filter.requestFocus() else week.requestFocus()
            up -> if (week.isFocused) filter.requestFocus() else week.requestFocus()
            action.visibility == View.VISIBLE -> action.requestFocus()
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

    private fun filtersMenu() {
        var draft = filters
        val dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val panel = column(Gravity.START).apply { setPadding(dp(11), dp(12), dp(11), dp(12)) }
        val scroll = PillScrollView(this).apply {
            background = rounded(0xff1e1a16.toInt(), 15).apply { setStroke(dp(1), GLASS_EDGE) }
            addView(panel)
        }
        panel.addView(text(R.string.ex_filters, 15f, true).apply { setPadding(dp(12), dp(7), 0, dp(10)) })
        val values = mutableListOf<() -> Unit>()
        fun option(title: Int, value: () -> String, change: (Int) -> Unit): LinearLayout {
            val label = text(title, 13.5f)
            val current = text("", 13.5f, color = TUNGSTEN).apply { gravity = Gravity.END }
            values += { current.text = value() }
            fun cycle(by: Int) { change(by); values.forEach { it() } }
            return LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(40)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                current.maxWidth = dp(162)
                addView(current)
                rowFocus(6)
                setOnClickListener { cycle(1) }
                setOnKeyListener { _, code, e ->
                    if (e.action != KeyEvent.ACTION_DOWN || code !in KeyEvent.KEYCODE_DPAD_LEFT..KeyEvent.KEYCODE_DPAD_RIGHT) false
                    else { cycle(if ((code == KeyEvent.KEYCODE_DPAD_RIGHT) != rtl) 1 else -1); true }
                }
                panel.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            }
        }
        fun arrows(value: String) = "‹  $value  ›"
        val genres = listOf(0 to getString(R.string.row_all_genres)) + HomeStyle.genres(true).map { it.first to HomeStyle.genreName(this, it.second) }
        fun genre() = genres.indexOfFirst { it.first == draft.genre }.coerceAtLeast(0)
        option(R.string.cal_dates, { arrows(getString(if (draft.month) R.string.cal_month else R.string.lbx_this_week)) }) {
            draft = draft.copy(month = !draft.month)
        }
        val type = option(R.string.release_type, { arrows(getString(draft.label)) }) { draft = draft.copy(theatrical = !draft.theatrical) }
        option(R.string.discover_genre, { arrows(genres[genre()].second) }) { draft = draft.copy(genre = genres[(genre() + it).mod(genres.size)].first) }
        val presets = ReleasePreset.entries
        option(R.string.showing, { arrows(getString(draft.preset.label)) }) { draft = draft.copy(preset = presets[(draft.preset.ordinal + it).mod(presets.size)]) }
        option(R.string.cal_lists, { arrows(getString(if (draft.watchlists) R.string.state_on else R.string.state_off)) }) { draft = draft.copy(watchlists = !draft.watchlists) }
        val sorts = listOf(R.string.lbx_sort_release, R.string.lbx_sort_popular, R.string.list_sort_name)
        option(R.string.list_sort, { arrows(getString(sorts[draft.sort])) }) { draft = draft.copy(sort = (draft.sort + it).mod(sorts.size)) }
        panel.addView(text(R.string.cal_hint, 12f, color = TEXT_2).apply { setPadding(dp(12), dp(9), dp(12), dp(8)) })
        val show = text(R.string.cal_apply, 13.5f, true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            text = "$text  ›"
            rowFocus(6)
            setOnClickListener { dialog.dismiss(); apply(draft) }
        }
        panel.addView(show, LinearLayout.LayoutParams(-1, dp(40)))
        option(R.string.cal_language, { if (draft.language.isEmpty()) getString(R.string.streams_all_languages) else Locale.forLanguageTag(draft.language).displayLanguage }) {
            val languages = listOf("") + Locale.getISOLanguages().sortedBy { Locale.forLanguageTag(it).displayLanguage }
            choose(getString(R.string.cal_language), languages.map { if (it.isEmpty()) getString(R.string.streams_all_languages) else Locale.forLanguageTag(it).displayLanguage },
                checked = languages.indexOf(draft.language)) { draft = draft.copy(language = languages[it]); values.forEach { update -> update() } }
        }
        option(R.string.lbx_sort_length, { arrows(getString(if (draft.hour) R.string.cal_hour else R.string.cal_any)) }) { draft = draft.copy(hour = !draft.hour) }
        panel.addView(text(R.string.cal_length_hint, 12f, color = TEXT_2).apply { setPadding(dp(12), 0, dp(12), dp(6)) })
        option(R.string.ex_clear_filters, { "" }) { draft = ReleaseFilters(); show.requestFocus() }
        values.forEach { it() }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(dp(343), minOf(dp(403), px(491)))
            setDimAmount(0.22f)
        }
        dialog.show()
        type.requestFocus()
    }
}

internal fun MediaCardView.showReleaseBell(saved: Boolean = true) {
    val bell = findViewWithTag<View>("releaseBell")
    if (!saved) { if (bell != null) removeView(bell); return }
    if (bell != null) return
    addView(ImageView(context).apply {
        tag = "releaseBell"
        setImageResource(R.drawable.ic_release_bell)
        background = HomeStyle.pill(0xb0000000.toInt())
        val pad = widthPx / 25
        setPadding(pad, pad, pad, pad)
    }, FrameLayout.LayoutParams(widthPx / 5, widthPx / 5, Gravity.TOP or Gravity.END).apply {
        topMargin = widthPx / 20; marginEnd = topMargin
    })
}
