package dev.alder

import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.ColorDrawable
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

private val releaseFormats = mutableMapOf<String, DateTimeFormatter>()

internal fun LocalDate.releaseDate(pattern: String): String {
    val locale = Locale.getDefault()
    releaseFormats[pattern]?.let { if (it.locale == locale) return format(it) }
    val local = if (locale.language == "en" && (locale.country == "US" || locale.country.isEmpty())) when (pattern) {
        "EMMMd" -> "EEE, MMM d"
        "EEEEMMMd" -> "EEEE, MMM d"
        "MMMd" -> "MMM d"
        "yMMMM" -> "MMMM y"
        "MMMM" -> "LLLL"
        else -> "MMM d, y"
    } else DateFormat.getBestDateTimePattern(locale, pattern)
    return format(DateTimeFormatter.ofPattern(local, locale).also { releaseFormats[pattern] = it })
}

private const val FACTS_WAIT_MS = 300L
private const val TAB_TOP = 44 // the Calendar tab: the page moves down this much (of 540) for the top bar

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
    // The Calendar tab (owner note 4): the page under Home's top bar, moved down the bar's room, its plot two lines.
    private val tab by lazy { intent.getBooleanExtra("tab", false) }
    private lateinit var bar: FrameLayout
    private lateinit var calendarName: TextView
    private lateinit var barBadges: BarBadges
    private val barNames = mutableListOf<TextView>()
    private lateinit var magnifier: ImageView
    private var askAi: ImageView? = null
    private lateinit var nav: LinearLayout
    private var available = emptyList<String>() // the add-ons' tabs, last time's until read ([searchTabs])
    private var barIds = emptyList<String>()
    private var renamed = false // the bar's names were built again: the pill goes to the new ones once they're laid out
    private var searchOut = false // Search is over this page: back from it (or Calendar chosen there), the remote is on Calendar
    private var barPill: SearchPill? = null
    private var pendingTab: Runnable? = null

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
        val top = if (tab) TAB_TOP else 0 // under the bar: everything above the dates moves down; the plot gives a line back
        val lift = if (tab) 29 else 0
        // Design B's ambient backdrop: the art mirrored, frosted, at 52%, past the screen's edges, shaded to black by 94% down.
        // Home's wash ([HomeStyle.wash]) is already dimmed to 70%: 74% of it is B's 52%.
        wash = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; scaleX = -1f; alpha = 0.74f }.at(-60, -60, 1080, 660)
        View(this).apply {
            // A shape, or the drawable never asks its factory for the gradient and paints its plain black over the wash.
            background = android.graphics.drawable.PaintDrawable().apply {
                shape = android.graphics.drawable.shapes.RectShape()
                shaderFactory = object : android.graphics.drawable.ShapeDrawable.ShaderFactory() {
                    override fun resize(width: Int, height: Int) = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(),
                        intArrayOf(0x22000000, 0x88000000.toInt(), HomeStyle.BLACK, HomeStyle.BLACK), floatArrayOf(0f, 0.48f, 0.94f, 1f),
                        android.graphics.Shader.TileMode.CLAMP)
                }
            }
        }.at(0, 0, 960, 540)
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(HomeStyle.PLACEHOLDER, 7)
            clipToOutline = true
        }.at(483, 23 + top, 441, 248 - lift) // its foot on the pills' foot, as in design B
        val heading = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(36, 20 + top, 437, 30)
        // Design B's type: headings drawn a little tight, the date line semibold, the plot 394 wide on a 41 px line.
        heading.addView(line(19f, true).apply { setText(R.string.cal_title); maxWidth = px(260); letterSpacing = -0.021f; cut(695) })
        range = line(13f, color = TEXT_2).apply { cut(500) }
        heading.addView(range, LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(15) })
        name = line(20.5f, true).apply { letterSpacing = -0.024f; cut(700) }.at(36, 63 + top, 429, 30)
        date = line(14f, color = TUNGSTEN).apply { typeface = semiBoldFace; cut(600) }.at(36, 94 + top, 429, 23)
        facts = line(13f, color = HomeStyle.PLOT).apply { cut(500) }.at(36, 121 + top, 429, 21)
        plot = line(14f, color = HomeStyle.PLOT).apply {
            gravity = Gravity.TOP
            maxLines = if (tab) 2 else 3
            setLineSpacing(0f, 1.2f)
            cut(450)
        }.at(36, 149 + top, 394, 87 - lift)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(36, 240 + top - lift, 440, 30)
        // Design B's pills: as wide as their words, 8 apart; quiet words (arrows, "Filters") lighter.
        fun control(click: () -> Unit) = line(13f).apply {
            typeface = semiBoldFace
            cut(600)
            isFocusable = true
            gravity = Gravity.CENTER
            compoundDrawablePadding = px(6)
            val quiet = HomeStyle.pill(0x12FFFFFF)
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
        grid = FrameLayout(this).apply { clipChildren = false }.at(36, 290 + top - lift, 888, 250 - top + lift)
        if (tab) root.addView(topBar(), FrameLayout.LayoutParams(-1, dp(76)))
        setContentView(root)
        if (!tab) filter.requestFocus() else if (::calendarName.isInitialized) calendarName.requestFocus() // else hidden: going
    }

    /**
     * The Calendar tab's top bar: Home's avatar, magnifier, page names, gear and moving pill ([SearchPill]), as Search draws
     * it off Home. Resting on another name (or OK) opens that page with no screen change ([openTab]); OK on Calendar goes down.
     */
    private fun topBar(): View {
        bar = FrameLayout(this).apply { setPadding(dp(PAD), 0, dp(PAD), dp(12)) } // as Home's
        val profile = Profiles.active(this)
        val avatar = text(profile?.name?.take(1)?.uppercase() ?: "A", SMALL, bold = true, color = HomeStyle.WHITE).apply {
            gravity = Gravity.CENTER
            contentDescription = getString(R.string.nav_profile)
            val rest = rounded(HomeStyle.AVATAR, 20)
            fun style(focused: Boolean) {
                background = if (focused) rounded(HomeStyle.WHITE, 20) else rest
                setTextColor(if (focused) HomeStyle.BLACK else HomeStyle.WHITE)
                grow(focused).start()
            }
            style(false)
            isFocusable = true
            setOnFocusChangeListener { _, has -> style(has); main.post { styleBar() } }
            setOnClickListener { startActivity(Intent(this@ReleasesActivity, ProfilesActivity::class.java).putExtra("pick", true)) }
        }
        val avatarBox = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            addView(avatar, FrameLayout.LayoutParams(dp(30), dp(30)))
        }
        bar.addView(avatarBox, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.START or Gravity.CENTER_VERTICAL))
        nav = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        // Search over this page; choosing Calendar there comes back to it ([openTab]), so Calendars never stack.
        val ai = intent.getBooleanExtra("ai", false) // Home's Ask AI, when the profile has it ([MainActivity.showAskAi])
        fun search(askingAi: Boolean) {
            pendingTab?.let(main::removeCallbacks)
            searchOut = true
            startActivity(Intent(this, SearchActivity::class.java).withBarCounts(intent).putExtra("calendar", true).apply { if (ai) putExtra("aiSearch", askingAi) })
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
        fun icon(image: android.graphics.drawable.Drawable, words: Int) = ImageView(this).apply {
            setImageDrawable(image)
            contentDescription = getString(words)
            setPadding(dp(13), dp(7), dp(13), dp(7))
            isFocusable = true
            imageAlpha = 0 // the pill draws it
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        }
        magnifier = icon(getDrawable(R.drawable.ic_search)!!, R.string.nav_search).apply {
            restOpens(this) { search(false) }
            setOnClickListener { search(false) }
        }
        nav.addView(magnifier, LinearLayout.LayoutParams(dp(44), -1))
        // As Home's: only the magnifier opens on landing; the remote passes through AI to reach it.
        askAi = if (!ai) null else icon(AiLetters(heavyFace).apply { setTint(HomeStyle.WHITE) }, R.string.ask_ai).apply {
            setOnFocusChangeListener { _, _ -> main.post { styleBar() }; pendingTab?.let(main::removeCallbacks) }
            setOnClickListener { search(true) }
            nav.addView(this, LinearLayout.LayoutParams(dp(44), -1).apply { marginStart = dp(10) })
        }
        barBadges = BarBadges(bar, nav) { barPill }
        available = searchTabs(this)
        background({ Stremio.savedAddons(authKey.orEmpty())?.availableTabs() }) { r -> // as Search: last time's types until then
            r.getOrNull()?.let { available = searchTabs(this, save = it); updateBarTabs() }
        }
        updateBarTabs()
        bar.addView(nav, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        val gear = ImageView(this).apply {
            setImageResource(R.drawable.ic_settings)
            contentDescription = getString(R.string.menu_settings)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isFocusable = true
            fun style(on: Boolean) {
                background = if (on) HomeStyle.pill(HomeStyle.WHITE) else null
                setColorFilter(if (on) HomeStyle.BLACK else HomeStyle.WHITE)
            }
            style(false)
            setOnFocusChangeListener { _, has -> style(has); main.post { styleBar() } }
            setOnClickListener { startActivity(Intent(this@ReleasesActivity, SettingsActivity::class.java)) }
        }
        bar.addView(gear, FrameLayout.LayoutParams(dp(44), dp(32), Gravity.END or Gravity.CENTER_VERTICAL))
        if (Updates.hasUpdate(this)) bar.addView(View(this).apply {
            background = rounded(TUNGSTEN, 4)
            elevation = dp(4).toFloat()
            translationY = -dp(11).toFloat()
        }, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(1) })
        val pill = SearchPill(this, bar, null, null, null, magnifier, askAi, avatarBox) { barNames.filter { it.isShown } }
        barPill = pill
        bar.addView(pill, 0, FrameLayout.LayoutParams(-1, -1))
        nav.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Names built again ([updateBarTabs]): the pill rests on the new ones at once, never on a name that's gone.
            if (pill.isStarted && !renamed) pill.relayout() else { renamed = false; styleBar(rest = true) }
        }
        return bar
    }

    /** Resting on [item] opens it, as on Home: after the pill lands and the usual wait. */
    private fun restOpens(item: View, open: () -> Unit) = item.setOnFocusChangeListener { _, has ->
        main.post { styleBar() }
        pendingTab?.let(main::removeCallbacks)
        pendingTab = if (has) Runnable { if (hasWindowFocus()) open() }.also { main.postDelayed(it, (barPill?.landsIn ?: 0L) + HomeStyle.NAV_WAIT) } else null
    }

    /**
     * The bar's page names, as Search keeps its own ([barTabs]): built again only when Settings › Tabs or the add-ons changed
     * them, the focused name kept. False when Calendar itself was hidden: the page goes, opening nothing else.
     */
    private fun updateBarTabs(): Boolean {
        val tabs = barTabs(available)
        val ids = tabs.map { it.first }
        if ("calendar" !in ids) {
            pendingTab?.let(main::removeCallbacks)
            pendingTab = null
            finish()
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
            return false
        }
        if (ids == barIds) return true
        val focused = barIds.getOrNull(barNames.indexOfFirst { it.isFocused })
        barIds = ids
        renamed = barNames.isNotEmpty()
        barNames.forEach(nav::removeView)
        barNames.clear()
        for ((id, words) in tabs) {
            val name = barBadges.name(id, words, id == ids.last()).apply {
                if (id == "calendar") {
                    calendarName = this
                    setOnFocusChangeListener { _, _ -> main.post { styleBar() }; pendingTab?.let(main::removeCallbacks) }
                    setOnClickListener { filter.requestFocus() }
                } else {
                    restOpens(this) { openTab(id) }
                    setOnClickListener { pendingTab?.let(main::removeCallbacks); openTab(id) }
                }
            }
            barNames += name
            nav.addView(name)
        }
        if (focused != null) barNames[ids.indexOf(focused).takeIf { it >= 0 } ?: ids.indexOf("calendar")].requestFocus()
        return true
    }

    /** As Home's: the pill on the focused name, magnifier or AI, else on Calendar; none while the avatar or the gear has the remote. */
    private fun styleBar(rest: Boolean = false) {
        val pill = barPill ?: return
        if (!::calendarName.isInitialized) return
        val focus = bar.findFocus()
        val target = focus?.takeIf { it === magnifier || it === askAi || it in barNames } ?: calendarName
        if (target.width == 0) return
        val lit = focus == null || focus === target
        if (pill.isStarted && !rest) pill.moveTo(target, lit) else pill.restOn(target, lit)
    }

    override fun notifyChanged() {
        for (day in days) for (card in day.cards) {
            val movie = card.payload as ReleaseMovie
            card.showBellBadge(NotifyMe.isSet(movie.imdb ?: movie.meta.id))
        }
    }

    override fun onPause() {
        pendingTab?.let(main::removeCallbacks) // a name rested on, then the page left: nothing opens behind
        pendingTab = null
        ++generation
        main.removeCallbacks(moreFacts) // left within its wait: no details asked for
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!::profile.isInitialized || profile != Profiles.active(this)?.id) return finish()
        if (tab && ::nav.isInitialized && !updateBarTabs()) return // Settings › Tabs hid Calendar meanwhile
        if (searchOut) { searchOut = false; if (tab) calendarName.requestFocus() }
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
        // B's thin drawn chevrons at 75%; "Filters" quieter (B's <small>: 450, secondary, #000a on the white pill).
        fun ends(v: TextView, start: Boolean) {
            val tone = if (v.isFocused) 0xBF000000.toInt() else 0xBFFFFFFF.toInt()
            v.setCompoundDrawablesRelative(if (start) chevron(false, px(11), tone) else null, null, chevron(true, px(11), tone), null)
        }
        week.text = period
        ends(week, true)
        val quiet = if (filter.isFocused) 0xAA000000.toInt() else TEXT_2
        // The default (home releases) shows no word (owner): "Filters ›", or "Filters Theatrical ›".
        if (filters.theatrical) {
            val words = SpannableStringBuilder().append(getString(R.string.ex_filters), ForegroundColorSpan(quiet), 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) words.setSpan(android.text.style.TypefaceSpan(mediumFace), 0, words.length, 0)
            filter.text = words.append("  " + getString(R.string.cal_theatrical))
            filter.cut(600)
        } else {
            filter.text = getString(R.string.ex_filters)
            filter.setTextColor(quiet)
            filter.cut(450)
        }
        ends(filter, false)
    }

    /** Design B as a browser draws it: Inter's optical size follows the type's size (to 32), at B's [weight]. */
    private fun TextView.cut(weight: Int) {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        val opsz = (textSize * 1920 / resources.displayMetrics.widthPixels).coerceIn(14f, 32f)
        fontVariationSettings = "'wght' $weight, 'opsz' $opsz"
    }

    /** B's chevron, a thin drawn arrow [size] square, pointing to the end ([next]) or the start. */
    private fun chevron(next: Boolean, size: Int, color: Int) =
        getDrawable(if (next != rtl) R.drawable.ic_cal_next else R.drawable.ic_cal_prev)!!.mutate().apply { setBounds(0, 0, size, size); setTint(color) }

    /** The facts' dots smaller and quieter than the words (B: 22 px at 58%). */
    private fun dots(line: String?): CharSequence? = line?.let {
        SpannableStringBuilder(it).apply {
            var i = it.indexOf('•')
            while (i >= 0) {
                setSpan(android.text.style.RelativeSizeSpan(22f / 26f), i, i + 1, 0)
                setSpan(ForegroundColorSpan(0x94CFCFCF.toInt()), i, i + 1, 0)
                i = it.indexOf('•', i + 1)
            }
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
                cut(550) // the selected day's 700 ([select])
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
                    releaseActions(this, movie, ::listsEdited)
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
            if (!keepWeek && !inBar()) filter.requestFocus() // design B: nothing matches, Filters
        } else {
            columnIndex = days.indexOfFirst { it.cards.getOrNull(it.index)?.payload === nearest }
            if (keepWeek || inBar()) select(columnIndex, days[columnIndex].index) else currentCard()?.requestFocus()
        }
    }

    /** A poster's menu changed a watchlist in place: with My Watchlists Only, the week and its count are read again. */
    private fun listsEdited() {
        if (!filters.watchlists) return
        weekTotal = null
        load()
    }

    private fun inBar() = tab && bar.hasFocus() // arrived from the top bar: the remote stays on Calendar until Down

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
        if (x != columnIndex) days[columnIndex].heading.apply { setTextColor(HomeStyle.PLOT); cut(550) }
        columnIndex = x
        val day = days[x]
        day.heading.apply { if (currentTextColor != TUNGSTEN) { setTextColor(TUNGSTEN); cut(700) } }
        if (y != day.index) display(day, y)
        selected = day.cards[y].payload as ReleaseMovie
        info(selected)
    }

    private fun info(movie: ReleaseMovie?) {
        val m = movie?.meta
        name.text = m?.name
        date.text = movie?.let(::releaseLabel)
        facts.text = dots(movie?.facts)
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
        val token = generation // a week stepped, a reload or the page left meanwhile: nothing is published
        background({ Releases.details(movie, false).let { it to CinemaOnly.calendarDates(it) } }) { result ->
            val (details, dates) = result.getOrNull() ?: return@background
            movie.withDetails(details)
            if (selected !== movie || token != generation || !resumedNow) return@background
            CinemaOnly.noteDates(details.releaseImdb(), movie.meta.id.substringAfter(':').toInt(), dates)
            facts.text = dots(movie.facts)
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
        if (tab && bar.hasFocus()) { // the bar: its own Left and Right; Down to the pills; Back leaves the tab
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) { if (event.action == KeyEvent.ACTION_DOWN) filter.requestFocus(); return true }
            if (key == KeyEvent.KEYCODE_DPAD_UP) return true
            return super.dispatchKeyEvent(event)
        }
        if (tab && key == KeyEvent.KEYCODE_BACK && dates.day == null) { // as Home's tabs: Back from the page goes up to its name
            if (event.action == KeyEvent.ACTION_UP) calendarName.requestFocus()
            return true
        }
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
            up -> if (tab) calendarName.requestFocus() else if (week.isFocused) filter.requestFocus() else week.requestFocus()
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

    /** Design B's Filters panel (the Sort panel's look): four ‹ value › rows, three on/off rows, the note and Show Movies. */
    private fun filtersMenu() {
        var draft = filters
        val dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        val panel = column(Gravity.START).apply { setPadding(dp(11), dp(12), dp(11), dp(12)) }
        val scroll = PillScrollView(this).apply {
            background = rounded(0xff1e1a16.toInt(), 15).apply { setStroke(dp(1), GLASS_EDGE) }
            addView(panel)
        }
        // Design B's measures: 24 px in from the rows' edges, rows 7 px apart, the title 14 px under the top and over the rows.
        val inset = dp(27) / 2
        panel.addView(text(R.string.ex_filters, 14.5f, true).apply { setPadding(inset, dp(7), 0, dp(7)); cut(625) })
        val values = mutableListOf<() -> Unit>()
        fun row(title: Int, end: TextView, click: () -> Unit, side: (Int) -> Unit) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPadding(inset, dp(5), inset, dp(5))
            addView(text(title, 13.5f).apply { cut(475) }, LinearLayout.LayoutParams(0, -2, 1f))
            end.maxWidth = dp(162)
            end.cut(475)
            addView(end)
            rowFocus(6) { values.forEach { it() } }
            setOnClickListener { click(); values.forEach { it() } }
            setOnKeyListener { _, code, e ->
                if (e.action != KeyEvent.ACTION_DOWN || code !in KeyEvent.KEYCODE_DPAD_LEFT..KeyEvent.KEYCODE_DPAD_RIGHT) false
                else { side(if ((code == KeyEvent.KEYCODE_DPAD_RIGHT) != rtl) 1 else -1); values.forEach { it() }; true }
            }
            panel.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) / 2 })
        }
        // ‹ This Week ›: value and arrows muted (B's secondary), all Tungsten on the focused row; B's thin chevrons.
        fun option(title: Int, value: () -> String, change: (Int) -> Unit): LinearLayout {
            val current = text("", 13.5f).apply { gravity = Gravity.END; compoundDrawablePadding = dp(9) / 2 }
            val view = row(title, current, { change(1) }, change)
            values += {
                val tone = if (view.isFocused) TUNGSTEN else TEXT_2
                current.text = value()
                current.setTextColor(tone)
                current.setCompoundDrawablesRelative(chevron(false, dp(23) / 2, tone), null, chevron(true, dp(23) / 2, tone), null)
            }
            return view
        }
        // On: a Tungsten tick; off: "Off", muted until focused.
        fun toggle(title: Int, value: () -> Boolean, flip: () -> Unit) {
            val current = text("", 13.5f).apply { gravity = Gravity.END }
            val view = row(title, current, flip) { flip() }
            values += {
                val on = value()
                current.text = if (on) null else getString(R.string.state_off)
                current.setTextColor(if (view.isFocused) TUNGSTEN else TEXT_2)
                current.setCompoundDrawablesRelative(null, null, if (!on) null else getDrawable(R.drawable.ic_check)?.mutate()?.apply {
                    setBounds(0, 0, dp(13), dp(13)); setTint(TUNGSTEN)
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
        option(R.string.cal_foreign, { getString(if (draft.foreign) R.string.tab_show else R.string.tab_hide) }) { draft = draft.copy(foreign = !draft.foreign) }
        toggle(R.string.cal_popular, { draft.popular }) { draft = draft.copy(popular = !draft.popular) }
        toggle(R.string.cal_us, { draft.us }) { draft = draft.copy(us = !draft.us) }
        toggle(R.string.cal_lists, { draft.watchlists }) { draft = draft.copy(watchlists = !draft.watchlists) }
        panel.addView(text(R.string.cal_hint, 12f, color = TEXT_2).apply { setPadding(inset, dp(9), inset, dp(10)); setLineSpacing(0f, 1.14f); cut(420) }) // B: 34 px lines
        // "Show 12 Movies" when the draft is what's on screen and its count is known; the chevron at the row's end.
        val count = text("", 13.5f, true).apply { cut(620) }
        values += {
            val known = weekTotal?.takeIf { it.first == dates to filters }?.second
                .takeIf { draft == filters && !loading && !page.failed }
            count.text = known?.let { resources.getQuantityString(R.plurals.cal_show, it, it) } ?: getString(R.string.cal_apply)
        }
        val show = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(inset, 0, inset, 0)
            addView(count, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(context).apply { setImageDrawable(chevron(true, dp(23) / 2, TEXT)) }, LinearLayout.LayoutParams(dp(23) / 2, dp(23) / 2))
            rowFocus(6)
            setOnClickListener { dialog.dismiss(); apply(draft) }
        }
        panel.addView(show, LinearLayout.LayoutParams(-1, dp(40)))
        values.forEach { it() }
        panelValues = { values.forEach { it() } }
        dialog.setOnDismissListener { panelValues = null }
        // B's soft shadow (16 px down, a 36 px blur, 47% black), drawn with the window in the room around the panel.
        val shadow = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.RoundRectShape(FloatArray(8) { dp(15).toFloat() }, null, null)).apply {
            paint.color = 0x78000000
            paint.maskFilter = android.graphics.BlurMaskFilter(dp(15).toFloat(), android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        dialog.setContentView(FrameLayout(this).apply {
            background = android.graphics.drawable.InsetDrawable(shadow, dp(18), dp(18), dp(18), dp(6))
            setPadding(dp(18), dp(10), dp(18), dp(14)) // after the background, whose insets would be the padding
            addView(scroll)
        })
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(dp(343 + 36), -2)
            // B: the panel's top 134 px down, the page behind dimmed 20% (the white Filters pill stays light).
            attributes = attributes.apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = if (rtl) -dp(16) else dp(16); y = px(67) - dp(10) }
            setDimAmount(0.2f)
        }
        dialog.show()
        type.requestFocus()
    }
}
