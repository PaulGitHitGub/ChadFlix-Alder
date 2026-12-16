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
        "Ed" -> "EEE d"
        "E" -> "EEE"
        else -> "MMM d, y"
    } else DateFormat.getBestDateTimePattern(locale, pattern)
    return format(DateTimeFormatter.ofPattern(local, locale).also { releaseFormats[pattern] = it })
}

/** Design B's range: "Dec 15–21, 2026", "Dec 29–Jan 4, 2027", "Dec 29, 2026–Jan 4, 2027", one day "Dec 18, 2026". */
internal fun releaseRange(first: LocalDate, last: LocalDate): String {
    val start = first.releaseDate("MMMd")
    return when {
        first == last -> first.releaseDate("yMMMd")
        first.year != last.year -> first.releaseDate("yMMMd") + "–" + last.releaseDate("yMMMd")
        Locale.getDefault().language != "en" -> start + "–" + last.releaseDate("yMMMd")
        first.month == last.month -> "$start–${last.dayOfMonth}, ${last.year}"
        else -> "$start–${last.releaseDate("yMMMd")}"
    }
}

/**
 * Design B's agenda at 960 × 540 dp: posters 64 × 96, six to a row, rows 16 apart. Only Days with Releases on with one to
 * three dates: 80 × 120, four to a row, 32 apart. Off: 12 apart, an empty day a 20 dp line.
 */
internal data class AgendaSize(val cardW: Int, val cardH: Int, val slots: Int, val gap: Int, val pitch: Int = cardW + 8)

/** The Calendar's Inter cuts by variation settings, kept for the process (main thread only). */
internal val interCuts = HashMap<String, android.graphics.Typeface>()

internal fun agendaSize(onlyDays: Boolean, populated: Int) = when {
    onlyDays && populated in 1..3 -> AgendaSize(80, 120, 4, 32)
    else -> AgendaSize(64, 96, 6, if (onlyDays) 16 else 12)
}

/** The date index's [i]th of [n] 52 dp labels in 512: up to three (TV: four, [short]) 76 apart, more spread flush across. */
internal fun indexX(i: Int, n: Int, short: Int = 3) = if (n <= short) 76f * i else 460f * i / (n - 1)

/** The agenda's scroll that shows row [r] whole, from [from]: by whole rows, only as far as needed. */
internal fun agendaScroll(tops: FloatArray, bottoms: FloatArray, r: Int, from: Float, view: Float): Float = when {
    tops[r] < from -> tops[r]
    bottoms[r] - from <= view -> from
    else -> tops.first { bottoms[r] - it <= view }
}

/** A shelf's first poster on screen, moved only as far as needed to show poster [i] of [slots]. */
internal fun shelfFirst(i: Int, first: Int, slots: Int) = if (i < first) i else if (i >= first + slots) i - slots + 1 else first

private const val FACTS_WAIT_MS = 300L
private const val MENU = 0xFF1E1A16.toInt() // the .23 menu brown: the panel, and the page's glow
private const val VIEW = 444f // the agenda's height, dp

/** Notify Me can leave Calendar below Home. Every way back must reuse that page. */
internal fun Screen.calendarIntent(): Intent {
    intent.removeExtra("notifyRoute") // Once Calendar is back on top, Back on Home must not reopen it.
    return Intent(this, ReleasesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
}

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
    private var previous: Any? = null // the film or show selected when a single date was chosen
    private var previousBlock = 1 // the results block a single date was chosen from: Back goes back to it
    private var previousPage: Pair<ReleaseFilters, ReleasePage>? = null // its pages as merged then, for the same movies;
                                                                        // dropped on resume (a new day, a list edited away) and list edits
    private var settled = false // the window has had the remote once: since then, no focus moves under a dialog ([mayFocus])
    private var refocus = false // a reload took the remote off a poster ([load]), or a Filters or Dates pick asked for one
    private var notifying = 0 // the latest Notify Me OK still reading its film's dates, 0 none
    private var notifyAsks = 0
    private var rowIndex = 0
    private var weekMode = false // OK on This Week: Left and Right step weeks until OK again or the remote leaves it
    // TV mode (the Movies | TV switch): Movies on every fresh entry. Each mode keeps its page as read (for which window and
    // filters, [moviesRead] and [tvRead]), so switching back shows it again without reading it.
    private var tv = false
    private var tvFiltersRead: TvFilters? = null
    private var tvFilters: TvFilters // read on the first TV use, never on Calendar's first frame
        get() = tvFiltersRead ?: TvFilters.read(this).also { tvFiltersRead = it }
        set(value) { tvFiltersRead = value }
    private var tvPage = TvPage()
    private var shows = emptyList<CalShow>()
    private var show: CalShow? = null
    private var moviesRead: Pair<ReleaseWindow, ReleaseFilters>? = null
    private var tvRead: Pair<ReleaseWindow, TvFilters>? = null
    private var tvMerge = false // the TV read under way adds to the page shown ([tvRead] still holds for it)
    private var tvStopped = false // the page's reading on stopped at the bar ([toBar]): Down goes on with it
    private var tvProgress: List<ShowProgress>? = null // the profile's watch points (in order) the TV page was read with; null: no history
    private var tvFresh = 0L // Refresh pressed then: the TV page and its later batches read TMDB again ([TvReleases.since])
    // As [previousPage], for TV: the week shown (later pages too) with its filters and the watch points it was read with.
    private var previousTv: Triple<TvFilters, Pair<TvPage, List<CalShow>>, List<ShowProgress>?>? = null
    private var later = false // the empty-week pill reads on (Later Results) rather than offering All Upcoming TV
    private val current: Any? get() = if (tv) show else selected
    // A day's row: its date, the index label over it, and (with movies) its posters, which shelf shows from [first].
    private class Day(val date: LocalDate, val view: View, val label: TextView, var cards: List<MediaCardView>, val names: List<TextView>,
                      val strip: FrameLayout?, var caption: TextView?, val count: TextView?, var index: Int, var first: Int) {
        var entries = emptyList<View>() // TV: each poster's caption beside it
    }
    private var days = emptyList<Day>()
    private var size = agendaSize(true, 0)
    private var tops = FloatArray(0)
    private var bottoms = FloatArray(0)
    private var scrolled = 0f

    private lateinit var art: ImageView
    private lateinit var heading: FrameLayout
    private lateinit var switch: FrameLayout
    private lateinit var moviesTab: TextView
    private lateinit var tvTab: TextView
    private lateinit var range: TextView
    private lateinit var name: TextView
    private lateinit var date: TextView
    private lateinit var facts: TextView
    private lateinit var network: TextView
    private lateinit var plot: TextView
    private lateinit var week: TextView
    private lateinit var filter: TextView
    private lateinit var notify: TextView
    private var period = ""
    private lateinit var index: FrameLayout
    private lateinit var underline: View
    private lateinit var count: TextView
    private lateinit var rule: View
    private lateinit var agenda: FrameLayout
    private lateinit var blank: LinearLayout // TV's empty week: its title, words and All Upcoming TV
    private lateinit var blankTitle: TextView
    private lateinit var blankText: TextView
    private lateinit var action: TextView
    private val actionFocused get() = ::action.isInitialized && action.isFocused
    private val actionShown get() = ::action.isInitialized && action.isShown
    private val rtl get() = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val scale get() = resources.displayMetrics.widthPixels / 960f
    private fun px(value: Int) = Math.round(value * scale)
    private fun px(value: Float) = Math.round(value * scale)
    // The Calendar tab (owner note 4): Home's top bar over the page while it has the remote; the page's own headings after.
    private var tab = false
    private lateinit var bar: FrameLayout
    private lateinit var calendarName: TextView
    private lateinit var barBadges: BarBadges
    private val barNames = mutableListOf<TextView>()
    private lateinit var magnifier: ImageView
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
            // Design B's one glow: the menu brown at 16%, 23% of the page, to black 920 × 840 px out, black past it.
            background = android.graphics.drawable.PaintDrawable().apply {
                shape = android.graphics.drawable.shapes.RectShape()
                shaderFactory = object : android.graphics.drawable.ShapeDrawable.ShaderFactory() {
                    override fun resize(width: Int, height: Int) = android.graphics.RadialGradient(0f, 0f, width * 920f / 1920,
                        MENU, HomeStyle.BLACK, android.graphics.Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(android.graphics.Matrix().apply {
                            setScale(1f, 840f / 920)
                            postTranslate((if (rtl) 0.84f else 0.16f) * width, 0.23f * height)
                        })
                    }
                }
            }
        }
        fun <T : View> T.at(x: Float, y: Float, w: Float, h: Float, into: FrameLayout = root): T = also {
            into.addView(it, FrameLayout.LayoutParams(px(w), px(h), Gravity.START).apply {
                marginStart = px(x); topMargin = px(y)
            })
        }
        heading = FrameLayout(this).apply { clipChildren = false }.at(48f, 22f, 320f, 48f)
        // The TV design's Movies | TV switch in place of the heading, one focus stop as Search's: the mode a lit segment.
        switch = FrameLayout(this).apply {
            isFocusable = true
            background = HomeStyle.pill(0x12FFFFFF)
            setOnFocusChangeListener { _, _ -> styleSwitch() }
            setOnClickListener { down() }
        }.at(0f, 0f, 128f, 28f, heading)
        fun segment(words: Int, x: Float, w: Float) = line(13f).apply {
            setText(words); gravity = Gravity.CENTER; background = HomeStyle.pill(0); cut(600)
        }.at(x, 2f, w, 24f, switch)
        moviesTab = segment(R.string.tab_movies, 2f, 76f)
        tvTab = segment(R.string.cal_tv, 78f, 48f)
        styleSwitch()
        range = line(13f, color = TEXT_2).apply { maxLines = 2; gravity = Gravity.TOP or Gravity.END; leading(16.25f); cut(500) }
            .at(136f, 5.875f, 184f, 34f, heading) // to the art's end, its two lines for a long status
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(HomeStyle.PLACEHOLDER, 8)
            clipToOutline = true
        }.at(48f, 72f, 320f, 180f)
        name = line(24f, true).apply { letterSpacing = -1.4f / 48; cut(700) }.at(48f, 268f, 320f, 30f)
        date = line(14f, color = TUNGSTEN).apply { typeface = semiBoldFace; cut(600) }.at(48f, 306f, 320f, 17.5f)
        // B's boxes, nudged to where the browser draws their words. TV: the episode, then its network 12 after it.
        val factsRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(48f, 330.5f, 320f, 16.25f)
        facts = line(13f, color = HomeStyle.PLOT).apply { cut(500) }
        factsRow.addView(facts, LinearLayout.LayoutParams(-2, -1))
        network = line(13f, color = TEXT_2).apply { cut(500); visibility = View.GONE }
        factsRow.addView(network, LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(12) })
        plot = line(14f, color = HomeStyle.PLOT).apply {
            gravity = Gravity.TOP
            maxLines = 4
            leading(20.44f)
            cut(450)
        }.at(48f, 357.25f, 320f, 81.75f)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(48f, 476f, 320f, 28f)
        controls.layoutParams.width = px(344) // to 8 short of the agenda: Large text grows into the gap; Filters gives way ([pills])
        // Design B's pills: as wide as their words, 8 apart, 12 in, words 8 from their icons.
        fun control(click: () -> Unit, hold: () -> Unit) = line(13f).apply {
            typeface = semiBoldFace
            cut(600)
            isFocusable = true
            gravity = Gravity.CENTER
            compoundDrawablePadding = px(8)
            background = HomeStyle.pill(0x12FFFFFF)
            setPadding(px(12), 0, px(12), 0)
            setOnFocusChangeListener { _, _ -> weekMode = false; notifying = 0; pills() } // a pending Notify Me OK goes with it
            setOnClickListener { click() }
            onCardHold(action = hold)
            controls.addView(this, LinearLayout.LayoutParams(-2, px(28)).apply {
                if (controls.childCount != 0) marginStart = px(8)
            })
        }
        week = control({ weekMode = !weekMode; pills() }, ::datesMenu)
        filter = control(::filtersMenu, ::filtersMenu)
        notify = control(::notifyOk) { NotifyMe.open(this) }.apply { setText(R.string.notify_me) }
        // The date index over the agenda: read-only, the selected date warm over its underline.
        index = FrameLayout(this).apply { clipChildren = false }.at(400f, 23.5f, 512f, 26f)
        rule = View(this).apply { setBackgroundColor(GLASS_EDGE) }.at(400f, 47f, 512f, 1f)
        underline = View(this).apply { setBackgroundColor(TUNGSTEN); visibility = View.INVISIBLE }.at(0f, 24f, 52f, 1.5f, index)
        count = line(13f, color = TEXT_2).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL; cut(500) }.at(0f, 3.375f, 512f, 16.25f, index)
        agenda = FrameLayout(this).apply { clipChildren = false }.at(400f, 72f, 512f, VIEW)
        tab = intent.getBooleanExtra("tab", false)
        if (tab) attachBar(root)
        setContentView(root)
        if (!tab) filter.requestFocus() else if (::calendarName.isInitialized) calendarName.requestFocus() // else hidden: going
        headers()
    }

    /** TV's empty week ([blank]): the title, two lines of plot and the All Upcoming TV pill, 12 and 24 apart; made when first shown. */
    private fun blankViews() {
        if (::blankTitle.isInitialized) return
        blank = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE }
        (heading.parent as FrameLayout).addView(blank, FrameLayout.LayoutParams(px(480), px(160), Gravity.START).apply {
            marginStart = px(240); topMargin = px(176)
        })
        blankTitle = line(24f, true).apply { gravity = Gravity.CENTER; letterSpacing = -1.4f / 48; cut(700) }
        blank.addView(blankTitle, LinearLayout.LayoutParams(-1, px(30)))
        blankText = line(14f, color = HomeStyle.PLOT).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2; leading(20.44f); cut(450) }
        blank.addView(blankText, LinearLayout.LayoutParams(px(344), px(40.875f)).apply { topMargin = px(12) }) // two of plot's lines
        action = line(13f).apply {
            setText(R.string.cal_all_tv)
            isFocusable = true
            gravity = Gravity.CENTER
            compoundDrawablePadding = px(8)
            background = HomeStyle.pill(0x12FFFFFF)
            setPadding(px(12), 0, px(12), 0)
            cut(600)
            fun style() {
                (background as android.graphics.drawable.GradientDrawable).setColor(if (isFocused) HomeStyle.WHITE else 0x12FFFFFF)
                setTextColor(if (isFocused) HomeStyle.BLACK else HomeStyle.WHITE)
                setCompoundDrawablesRelative(null, null, chevron(true, currentTextColor), null)
            }
            style()
            setOnFocusChangeListener { _, _ -> style() }
            setOnClickListener { offered() }
            onCardHold { offered() }
        }
        blank.addView(action, LinearLayout.LayoutParams(-2, px(28)).apply { topMargin = px(24) })
    }

    private fun TextView.leading(dp: Float) {
        val fm = paint.getFontMetricsInt(null)
        setLineSpacing(px(dp) - fm.toFloat(), 1f)
    }

    private fun line(size: Float, bold: Boolean = false, color: Int = HomeStyle.WHITE) =
        text("", size, bold, color).apply {
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

    private fun attachBar(root: FrameLayout) {
        root.addView(topBar(), FrameLayout.LayoutParams(-1, dp(76)))
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> headers() }
    }

    /** The Calendar tab: Home's bar while it has the remote (its controls over the art), the page's headings once it goes. */
    private fun headers() {
        val inBar = inBar()
        if (tab) bar.visibility = if (inBar) View.VISIBLE else View.INVISIBLE
        val show = if (inBar) View.INVISIBLE else View.VISIBLE
        heading.visibility = show
        index.visibility = show
        rule.visibility = show
    }

    private fun toBar() {
        bar.visibility = View.VISIBLE
        calendarName.requestFocus()
        if (tv && loading && tvMerge) { // reading on stops at the bar; nothing shown yet: Nothing Found Yet, not Loading
            ++generation
            loading = false
            tvStopped = true
            if (shows.isEmpty()) render(null, keepWeek = true)
        }
    }

    /** Down from the bar or the switch, or OK on either: the poster the remote was on, else the first; TV's empty-week pill or Filters with none. */
    private fun down() {
        if (currentCard() != null) focus(rowIndex, days[rowIndex].index) else (if (actionShown) action else filter).requestFocus()
        if (!tvStopped) return readOn()
        tvStopped = false // what the bar stopped goes on
        if (tv && !loading && tvPage.more && !tvPage.failed && tvRead == tvKey()) load(merge = true, keepWeek = true)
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
        fun search() {
            pendingTab?.let(main::removeCallbacks)
            searchOut = true
            startActivity(Intent(this, SearchActivity::class.java).withBarCounts(intent).putExtra("calendar", true))
            @Suppress("DEPRECATION") overridePendingTransition(0, 0)
        }
        magnifier = ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            contentDescription = getString(R.string.nav_search)
            setPadding(dp(13), dp(7), dp(13), dp(7))
            isFocusable = true
            imageAlpha = 0 // the pill draws it
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
            restOpens(this) { search() }
            setOnClickListener { search() }
        }
        nav.addView(magnifier, LinearLayout.LayoutParams(dp(44), -1))
        barBadges = BarBadges(bar, nav) { barPill }
        available = searchTabs(this)
        background({ Stremio.savedAddons(authKey.orEmpty())?.availableTabs() }) { r -> // as Search: last time's types until then
            r.getOrNull()?.let { available = searchTabs(this, save = it); if (tab) updateBarTabs() }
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
        val pill = SearchPill(this, bar, null, null, null, magnifier, avatarBox) { barNames.filter { it.isShown } }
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
                    setOnClickListener { down() }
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

    /** As Home's: the pill on the focused name or magnifier, else on Calendar; none while the avatar or the gear has the remote. */
    private fun styleBar(rest: Boolean = false) {
        val pill = barPill ?: return
        if (!::calendarName.isInitialized) return
        val focus = bar.findFocus()
        val target = focus?.takeIf { it === magnifier || it in barNames } ?: calendarName
        if (target.width == 0) return
        val lit = focus == null || focus === target
        if (pill.isStarted && !rest) pill.moveTo(target, lit) else pill.restOn(target, lit)
    }

    /** Saved for Notify Me by its IMDb id or its TMDB one (before the IMDb id was known). */
    private fun bell(movie: ReleaseMovie) = NotifyMe.isSet(movie.meta.id) || movie.imdb?.let(NotifyMe::isSet) == true

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Home's current friend count, read by the bar on resume ([BarBadges.refresh]).
        if (intent.hasExtra("friendsBadge")) getIntent().putExtra("friendsBadge", intent.getIntExtra("friendsBadge", 0))
        if (!intent.hasExtra("tab")) return // Back from Notify Me keeps the pill, film and week.
        setIntent(intent)
        tab = intent.getBooleanExtra("tab", false)
        if (tab) {
            if (!::bar.isInitialized) attachBar(heading.parent as FrameLayout) // originally opened from a tile
            if (::calendarName.isInitialized) toBar()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) settled = true else refocus = false // any dialog: an earlier pick's refocus never reaches behind it
    }

    /** A poster may take the remote: not while a dialog is over the page, unless a reload or a pick asked for it. */
    private fun mayFocus() = (!settled || hasWindowFocus() || refocus).also { refocus = false }

    /** A show's bell: followed by this profile (its Episode Alerts turned On here or on its menu). */
    private fun followed(s: CalShow) = NotifyMe.isFollowed(this, s.episode.show, "tmdb:${s.episode.tmdb}")

    override fun notifyChanged() {
        if (::barBadges.isInitialized) barBadges.refresh() // Calendar's own count
        for (day in days) for (card in day.cards) {
            val item = card.payload
            card.showBellBadge(if (item is CalShow) followed(item) else bell(item as ReleaseMovie))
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
        if (searchOut) { searchOut = false; if (tab) toBar() }
        previousPage = null // (previousTv: kept while its watch points still hold, checked on Back)
        notifyChanged()
        if (NotifyMe.tracking) NotifyChecks.start(this)
        val now = LocalDate.now()
        if (today != now) {
            today = now
            previousTv = null // a single date's week kept from yesterday: its dates have moved
            val keep = maxOf(today, current?.let(::dayOf) ?: dates.first)
            val anchor = if (dates.month && (keep.month != today.month || keep.year != today.year)) today else keep
            dates = ReleaseWindow(today.plusWeeks((anchor.toEpochDay() - today.toEpochDay()) / 7), dates.month,
                dates.day?.takeIf { it >= today })
            load(keepWeek = notify.isFocused)
        } else if (tv) when {
            // The page shown, stopped reading on by leaving: read on, unless what's been watched changed meanwhile.
            loading && tvMerge && tvRead == tvKey() -> { loading = false; recheck { load(merge = true, keepWeek = true) } }
            loading || tvRead != tvKey() -> load(keepWeek = notify.isFocused) // one stopped by leaving
            else -> recheck()
        } else if (loading || page.next == 1 || filters.watchlists) {
            if (filters.watchlists) weekTotal = null // a watchlist edited meanwhile: counted again
            load(start = block, keepWeek = notify.isFocused)
        } else countAll(dates, filters) // one stopped by leaving (a title page, the player) goes on
    }

    private fun load(start: Int = 1, merge: Boolean = false, refresh: Boolean = false, keepWeek: Boolean = false,
                     old: Any? = current, kept: ReleasePage? = null, keptTv: Pair<TvPage, List<CalShow>>? = null) {
        if (tv) return loadTv(merge, keepWeek, old, refresh, keptTv)
        val token = ++generation
        moviesRead = null
        val query = filters
        val window = dates
        if (refresh) weekTotal = null
        block = start
        loading = true
        val prior = if (merge) page else ReleasePage(next = start)
        if (!merge) {
            if (agenda.hasFocus()) { filter.requestFocus(); refocus = true }
            clearGrid()
            page = prior
            selected = null // nothing chosen while loading: Notify Me then opens the list, never the last week's film
            info(null)
            name.setText(R.string.player_loading)
        }
        header()
        periodWords()
        pills()
        background({ kept ?: Releases.load(this, window, query, prior, refresh) { token == generation } }) { result ->
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@background
            loading = false
            page = result.getOrElse { prior.copy(failed = true) }
            moviesRead = (window to query.movies).takeUnless { page.failed } // a failed read is read again on the way back
            render(if (merge) selected else old, keepWeek, merge)
            countAll(window, query)
        }
    }

    private fun periodWords() {
        val window = dates
        period = when {
            window.day != null -> window.day.releaseDate("MMMd")
            window.month -> getString(R.string.cal_month)
            window.start == today -> getString(R.string.lbx_this_week)
            else -> window.start.releaseDate("MMMd")
        }
    }

    private fun tvKey() = dates to tvFilters.copy(days = true) // Only Days with Releases lays the same shows out again

    /**
     * TV mode's read: the profile's watching shows (Shows I'm Watching) or TMDB's popular airing TV (All Upcoming TV, its
     * premieres), a few batches of [TvReleases] at a time; Down past the last date or Later Results reads on ([more]).
     */
    private fun loadTv(merge: Boolean, keepWeek: Boolean, old: Any?, refresh: Boolean, kept: Pair<TvPage, List<CalShow>>?) {
        val token = ++generation
        val query = tvFilters
        val window = dates
        val key = tvKey()
        loading = true
        tvMerge = merge
        tvStopped = false
        if (!merge) { tvRead = null; tvFresh = if (refresh) System.currentTimeMillis() else 0L }
        val since = tvFresh
        val prior = if (merge) tvPage else TvPage()
        val before = if (merge) shows.size else 0
        if (!merge) {
            if (agenda.hasFocus() || actionFocused) { filter.requestFocus(); refocus = true }
            clearGrid()
            tvPage = prior
            shows = emptyList()
            show = null
            info(null)
            name.setText(R.string.player_loading)
        }
        header()
        periodWords()
        pills()
        val auth = authKey.orEmpty()
        val had = tvProgress
        background({
            kept?.let { Triple(it.first, it.second, had) } ?: run {
                val library = Stremio.savedLibrary(auth) // kept: never read from the network here
                // Shows I'm Watching with no history on this device yet: Couldn't Load, never "no episodes".
                if (query.watching) checkNotNull(library)
                val watching = library?.let { showProgress(it, System.currentTimeMillis()) }
                val reader = TvReleases { token == generation }.apply { this.since = since }
                var next = prior
                var reads = 0
                var found: List<CalShow>? = null
                // A bounded batch: Shows I'm Watching three (twelve shows, the rest read on under them); All Upcoming TV
                // until six more shows to show (its genre applied), at most a discover page.
                do {
                    next = reader.load(window, if (query.watching) library else null, next)
                    found = if (query.watching || token != generation) null else calShows(next.episodes, watching.orEmpty(), true, query.genre)
                } while (++reads < (if (query.watching) 3 else 5) && next.more && !next.failed && token == generation &&
                    (found?.size ?: 0) < before + 6)
                check(token == generation) // superseded: nothing more read for it
                Triple(next, found ?: calShows(next.episodes, watching.orEmpty(), !query.watching, query.genre), watching)
            }
        }) { result ->
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@background
            loading = false
            result.fold({ (page, found, progress) ->
                tvPage = page
                tvProgress = progress
                // A show already on screen keeps its entry: kept posters and the selection stay the very same objects.
                val on = if (merge) shows.associateBy { it.key } else emptyMap()
                shows = found.map { on[it.key] ?: it }
            }, { tvPage = prior.copy(failed = true) })
            if (!tvPage.failed) tvRead = key
            render(if (merge) show else old, keepWeek, merge)
            readOn()
        }
    }

    /** Shows I'm Watching: the rest of the profile's shows read on, a batch at a time, under what's shown (never moving the remote). */
    private fun readOn() {
        if (tv && !loading && !inBar() && tvFilters.watching && tvPage.more && !tvPage.failed && tvRead == tvKey()) load(merge = true, keepWeek = true)
    }

    /** Back on the page: an episode watched meanwhile (or a show started) changes what's watched and what OK opens; read again. */
    private fun recheck(same: () -> Unit = {}) {
        val token = generation
        val auth = authKey.orEmpty()
        val had = tvProgress
        background({ Stremio.savedLibrary(auth)?.let { showProgress(it, System.currentTimeMillis()) } }) { result ->
            if (token != generation || !tv || loading) return@background
            if (result.getOrNull() ?: had == had) same() else load(keepWeek = notify.isFocused) // read again from the start
        }
    }

    /** The window kept across a switch to [month]'s dates: its start (and single date) while they fit; else from today. */
    private fun windowFor(month: Boolean): ReleaseWindow {
        if (dates.month == month) return dates
        if (month && (dates.start.month != today.month || dates.start.year != today.year)) return ReleaseWindow(today, true)
        val window = ReleaseWindow(dates.start, month)
        return window.copy(day = dates.day?.takeIf { it in window.first..window.last })
    }

    /**
     * Design cal2's "Show 12 Movies" counts the whole window, from page 1 only: a later block's pages (Later Results, Down past
     * the last card) aren't the week. Its other pages are read once, quietly, while nothing else is asked ([generation]); an
     * open Filters panel and the index show the count as it lands. Only Days with Releases never changes it ([ReleaseFilters.movies]).
     */
    private fun countAll(window: ReleaseWindow, query: ReleaseFilters) {
        val asked = window to query.movies
        if (loading || weekTotal?.first == asked) return // loading: render went on to the next block, which counts then
        if (block == 1) {
            page.weekCount?.let { weekTotal = asked to it; counted(); return }
            if (page.failed || page.staleHours != null) return
        }
        val from = if (block == 1) page else ReleasePage()
        val token = generation
        background({ Releases.whole(this, window, query, from) { token == generation } }) { result ->
            if (token != generation) return@background
            result.getOrNull()?.weekCount?.let { weekTotal = asked to it; counted() }
        }
    }

    /** The week's every date read (block 1, TMDB has no more, nothing failed): only then can a date be said to be empty. */
    private val complete get() = if (tv) !tvPage.more && !tvPage.failed else block == 1 && !page.more && !page.failed && !page.partialLists

    private val known get() = weekTotal?.takeIf { it.first == dates to filters.movies && !page.partialLists }?.second // lists unread: no total

    /** The count landed: the index's "7 Movies" (when its dates leave room) and an open panel's Show 7 Movies. */
    private fun counted() {
        val n = known
        // TV: the scope ("Shows I'm Watching") while its dates leave room, empty weeks included.
        count.text = if (tv) getString(if (tvFilters.watching) R.string.cal_watching else R.string.cal_all_tv).takeIf { days.size <= 4 }
            else n?.takeIf { days.size in 1..3 && complete }?.let { resources.getQuantityString(R.plurals.lbx_films, it, it) }
        panelValues?.invoke()
    }

    /** "Dec 15–21, 2026 · US" (TV: no country), then what's wrong with the results, if anything, on a second line when it needs one. */
    private fun header() {
        val status = if (tv) listOfNotNull(getString(R.string.cal_failed).takeIf { tvPage.failed && shows.isNotEmpty() })
        else listOfNotNull(
            getString(R.string.cal_failed).takeIf { page.failed && page.movies.isNotEmpty() },
            getString(R.string.cal_incomplete).takeIf { page.partialLists },
            page.staleHours?.let { getString(R.string.cal_age, it) })
        range.text = (listOfNotNull(releaseRange(dates.first, dates.last), "US".takeIf { !tv && filters.us }) + status).joinToString(" · ")
        // Its two lines hold it all: a long status (offline, incomplete) is drawn narrower rather than cut.
        range.textScaleX = 1f
        range.textScaleX = minOf(1f, px(184) * 2 * 0.9f / range.paint.measureText(range.text.toString()))
    }

    /** The switch: the mode's segment lit (row highlight, white words); with the remote on it the track white, the mode black. */
    private fun styleSwitch() {
        val lit = switch.isFocused
        (switch.background as android.graphics.drawable.GradientDrawable).setColor(if (lit) HomeStyle.WHITE else 0x12FFFFFF)
        for (segment in listOf(moviesTab, tvTab)) {
            val on = (segment === tvTab) == tv
            (segment.background as android.graphics.drawable.GradientDrawable).setColor(if (!on) 0 else if (lit) HomeStyle.BLACK else ROW_FOCUSED)
            segment.setTextColor(if (on) HomeStyle.WHITE else if (lit) HomeStyle.BLACK else TEXT_2)
        }
        switch.contentDescription = getString(R.string.cal_title) + ", " + getString(if (tv) R.string.cal_tv else R.string.tab_movies)
    }

    /**
     * Left or Right on the switch: Movies or TV at once, the remote kept on it and the week kept. A mode's page still as it was
     * read for this window and its filters is laid out again without a read: one build of the page either way.
     */
    private fun mode(toTv: Boolean) {
        if (tv == toTv) return
        ++generation // the other mode's read stops: read again when it comes back
        if (loading) { loading = false; if (!tv) moviesRead = null else if (!tvMerge) tvRead = null } // a TV page reading on stays
        main.removeCallbacks(moreFacts)
        notifying = 0
        tv = toTv
        styleSwitch()
        switch.announceForAccessibility(switch.contentDescription)
        facts.setTextColor(if (tv) HomeStyle.WHITE else HomeStyle.PLOT)
        facts.cut(if (tv) 600 else 500)
        facts.maxWidth = px(320)
        network.visibility = View.GONE
        dates = windowFor(if (tv) tvFilters.month else filters.month)
        if (if (tv) tvRead == tvKey() else moviesRead == dates to filters.movies) {
            periodWords()
            pills()
            render(current, keepWeek = true)
            if (!tv) countAll(dates, filters)
            readOn()
        } else load(keepWeek = true)
    }

    /**
     * TV's empty week: [title] (and [words], the All Upcoming TV pill with [offer]) over the page, or over the left column
     * when every date is shown; Notify Me goes with the preview. 0 hides it.
     */
    private fun blank(title: Int, words: Int = 0, offer: Boolean = false, readOn: Boolean = false) {
        if (title == 0) {
            if (!::blankTitle.isInitialized) return
            if (action.isFocused) filter.requestFocus() // never lost with the pill: the render that hid it moves it on
            blank.visibility = View.GONE
            notify.visibility = View.VISIBLE
            return
        }
        blankViews()
        if (notify.isFocused) filter.requestFocus()
        notify.visibility = View.GONE
        blankTitle.setText(title)
        blankText.text = if (words == 0) null else getString(words)
        blankText.visibility = if (words == 0) View.GONE else View.VISIBLE
        later = readOn
        action.setText(if (readOn) R.string.cal_later else R.string.cal_all_tv)
        action.visibility = if (offer || readOn) View.VISIBLE else View.GONE
        val left = days.isNotEmpty()
        blank.layoutParams = (blank.layoutParams as FrameLayout.LayoutParams).apply {
            marginStart = px(if (left) 48 else 240); width = px(if (left) 320 else 480)
        }
        blankText.layoutParams = blankText.layoutParams.apply { width = if (left) -1 else px(344) }
        blank.visibility = View.VISIBLE
    }

    /** The empty week's pill: Later Results while more is unread, else All Upcoming TV for the same week. */
    private fun offered() = if (later) more() else applyTv(tvFilters.copy(watching = false))

    /** The three pills: the focused one white with black words and icons; This Week Tungsten while it steps weeks. */
    private fun pills() {
        fun tone(v: TextView, rest: Int) = if (v.isFocused) HomeStyle.BLACK else rest
        // Each pill its own fill (one shared drawable took the last pill's bounds), recoloured in place.
        fun fill(v: TextView, lit: Int) = (v.background as android.graphics.drawable.GradientDrawable).setColor(if (v.isFocused) lit else 0x12FFFFFF)
        fun wide(v: TextView) = v.compoundPaddingStart + v.compoundPaddingEnd + kotlin.math.ceil(v.paint.measureText(v.text.toString())).toInt()
        fun ends(v: TextView, start: Boolean, color: Int) = v.setCompoundDrawablesRelative(
            if (start) chevron(false, color) else null, null, chevron(true, color), null)
        week.text = period
        fill(week, if (weekMode) TUNGSTEN else HomeStyle.WHITE)
        week.setTextColor(tone(week, HomeStyle.WHITE))
        ends(week, true, week.currentTextColor)
        fill(filter, HomeStyle.WHITE)
        val soft = tone(filter, TEXT_2)
        // The default (home releases) shows no word (owner): "Filters ›", or "Filters Theatrical ›".
        if (!tv && filters.theatrical) {
            val words = SpannableStringBuilder().append(getString(R.string.ex_filters), ForegroundColorSpan(soft), 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) words.setSpan(android.text.style.TypefaceSpan(mediumFace), 0, words.length, 0)
            filter.text = words.append("  " + getString(R.string.cal_theatrical))
            filter.setTextColor(tone(filter, HomeStyle.WHITE))
            filter.cut(600)
        } else {
            filter.text = getString(R.string.ex_filters)
            filter.setTextColor(soft)
            filter.cut(500)
        }
        ends(filter, false, soft)
        fill(notify, HomeStyle.WHITE)
        notify.setTextColor(tone(notify, HomeStyle.WHITE))
        notify.setCompoundDrawablesRelative(getDrawable(R.drawable.ic_notify)?.mutate()?.apply {
            setBounds(0, 0, px(13), px(13)); setTint(notify.currentTextColor)
        }, null, null, null)
        // The row ends short of the agenda: a long Filters ("Filters  Theatrical", other languages) ends in "…" instead.
        filter.maxWidth = px(344) - 2 * px(8) - wide(week) - wide(notify)
    }

    /** Design B as a browser draws it: Inter's optical size follows the type's size (to 32), at B's [weight]. */
    private fun TextView.cut(weight: Int) {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        val opsz = (textSize * 1920 / resources.displayMetrics.widthPixels).coerceIn(14f, 32f)
        val settings = "'wght' $weight, 'opsz' $opsz"
        // Made once for the app ([interCuts]): a view's own variation settings made a new typeface each time, ~2 ms apiece.
        typeface = interCuts.getOrPut(settings) {
            android.graphics.Typeface.Builder(assets, "fonts/inter.ttf").setFontVariationSettings(settings).setWeight(weight).build()
        }
    }

    /** B's chevron, a thin drawn arrow 9 × 11, pointing to the end ([next]) or the start. */
    private fun chevron(next: Boolean, color: Int) =
        getDrawable(if (next != rtl) R.drawable.ic_cal_next else R.drawable.ic_cal_prev)!!.mutate().apply { setBounds(0, 0, px(9), px(11)); setTint(color) }

    /** A kept row, or its index label, laid out again only if a merge moved it. */
    private fun View.moveTo(start: Int, top: Int) {
        val p = layoutParams as FrameLayout.LayoutParams
        if (p.marginStart == start && p.topMargin == top) return
        p.marginStart = start
        p.topMargin = top
        layoutParams = p
    }

    private fun clearGrid() {
        for (day in days) day.cards.forEach { it.unload() }
        agenda.removeAllViews()
        index.removeViews(2, index.childCount - 2) // the underline and the count stay
        underline.visibility = View.INVISIBLE
        count.text = null
        days = emptyList()
        blank(0)
        scrolled = 0f
        agenda.translationY = 0f
    }

    private fun keyOf(item: Any?): Any? = when (item) { is CalShow -> item.key; is ReleaseMovie -> item.key; else -> null }
    private fun dayOf(item: Any): LocalDate = if (item is CalShow) item.day else (item as ReleaseMovie).day
    private val onlyDays get() = if (tv) tvFilters.days else filters.days
    private val short get() = if (tv) 4 else 3 // dates the index spaces 76 apart

    private fun render(old: Any?, keepWeek: Boolean, merged: Boolean = false) {
        // A merge asked from a poster (not a pick such as Later Results), the remote gone since to a pill or a dialog: it stays there.
        // The empty week's pill (Later Results), gone with what's now found: the remote goes on to the first of it.
        val fromPill = actionFocused
        if (fromPill) refocus = true
        val stay = merged && !agenda.hasFocus() && !refocus
        val keep = keepWeek && !fromPill
        val positions = days.mapNotNull { d -> keyOf(d.cards.getOrNull(d.index)?.payload) }
        val movies = page.movies
        val items: List<Any> = if (tv) shows else movies
        val byDay = items.groupBy(::dayOf)
        // A merge keeps the poster size: the week turning out complete (three dates or fewer) would otherwise make every row
        // and poster again at the large size under the remote, a 160 ms frame on the Shield; a fresh read lays it out anew.
        // TV: two shows to a row, each poster and its caption 200 wide, 24 apart.
        val next = if (merged && days.isNotEmpty()) size
            else agendaSize(onlyDays, if (complete) byDay.size else 0).let { if (tv) it.copy(slots = 2, pitch = 224) else it }
        // A merge adds only what's new: a date already shown keeps its row and posters, its new films added after them ([extend]).
        val kept = if (!merged || next != size) emptyMap() else days.filter { d ->
            d.cards.isNotEmpty() && byDay[d.date]?.map(::keyOf)?.containsAll(d.cards.map { keyOf(it.payload) }) == true
        }.associateBy { it.date }
        if (kept.isEmpty()) clearGrid() else for (d in days) if (kept[d.date] == null) {
            d.cards.forEach { it.unload() }
            agenda.removeView(d.view)
            index.removeView(d.label)
        }
        // No button above the dates (design B): a first snapshot with no match goes on to the next one by itself, once.
        if (!tv && movies.isEmpty() && page.more && !page.failed && page.staleHours == null && block == 1) return load(page.next, keepWeek = keepWeek, old = old)
        if (tv && items.isEmpty() && tvPage.more && !tvPage.failed && !merged) {
            if (!inBar()) return load(merge = true, keepWeek = keepWeek, old = old)
            tvStopped = true // at the bar: Nothing Found Yet, read on with Down
        }
        header()
        val shown = generateSequence(dates.first) { it.plusDays(1) }.takeWhile { it <= dates.last }
            .filter { it in byDay || !onlyDays }.toList() // Off: every date; one not read yet is blank, not "No Releases"
        size = next
        val listed = shown.flatMap { byDay[it].orEmpty() } // never a film outside the dates on screen
        val oldKey = keyOf(old)
        val nearest = listed.firstOrNull { keyOf(it) == oldKey } ?: listed.minByOrNull {
            kotlin.math.abs(dayOf(it).toEpochDay() - (old?.let(::dayOf) ?: dates.first).toEpochDay())
        }
        var top = 0f
        tops = FloatArray(shown.size)
        bottoms = FloatArray(shown.size)
        days = shown.mapIndexed { r, day ->
            val films = byDay[day].orEmpty()
            val height = if (films.isEmpty()) 20f else size.cardH.toFloat()
            tops[r] = top
            bottoms[r] = top + height
            top += height + size.gap
            kept[day]?.also { d -> extend(d, films); d.view.moveTo(0, px(tops[r])); d.label.moveTo(px(indexX(r, shown.size, short)), 0) }
                ?: row(r, day, films, shown.size, nearest, positions)
        }
        counted()
        if (kept.isEmpty()) reveal(0)
        if (nearest == null && tv) {
            show = null
            info(null)
            // Nothing from the shows being watched: All Upcoming TV offered (and given the remote); else No Matches, Filters.
            // Nothing yet with more unread: never "none", Later Results instead.
            val partial = !tvPage.failed && tvPage.more
            val offer = tvFilters.watching && tvFilters.genre == 0 && !tvPage.failed
            when {
                tvPage.failed -> blank(R.string.cal_failed)
                partial -> blank(R.string.cal_tv_partial, readOn = true)
                offer -> blank(R.string.cal_no_episodes, when {
                    dates.day != null -> R.string.cal_no_episodes_day
                    dates.month -> R.string.cal_no_episodes_month
                    else -> R.string.cal_no_episodes_week
                }, offer = true)
                else -> blank(R.string.cal_none)
            }
            if (!keep && !inBar() && mayFocus()) (if (offer || partial) action else filter).requestFocus()
        } else if (nearest == null) {
            selected = null
            info(null)
            name.setText(when {
                page.failed -> R.string.cal_failed
                page.found || filters.genre != 0 || filters.popularAtHome -> R.string.cal_none
                else -> R.string.cal_empty
            })
            date.text = if (filters.theatrical) getString(R.string.cal_theatrical) else null
            if (!keepWeek && !inBar() && mayFocus()) filter.requestFocus() // design B: nothing matches, Filters
        } else {
            val at = keyOf(nearest)
            rowIndex = days.indexOfFirst { keyOf(it.cards.getOrNull(it.index)?.payload) == at }
            val day = days[rowIndex]
            if (keep || inBar() || stay || !mayFocus() || day.cards[day.index].isFocused) { shelf(day); reveal(rowIndex); select(rowIndex, day.index) }
            else focus(rowIndex, day.index)
        }
        refocus = false // used or not (the week pill kept the remote): never left for a later merge
    }

    /**
     * Row [r]: the day ("Today", "Dec 15", "6 Movies") and its posters, one with its title and facts beside it; an empty day
     * one quiet line ("Wed 16  No Releases" and a rule). Its label in the index over the agenda.
     */
    private fun row(r: Int, day: LocalDate, films: List<Any>, dated: Int, nearest: Any?, positions: List<Any>): Day {
        val label = line(13f, color = TEXT_2).apply {
            gravity = Gravity.CENTER
            text = day.releaseDate("Ed")
            cut(500)
            if (films.isEmpty()) alpha = 0.58f
        }
        index.addView(label, FrameLayout.LayoutParams(px(52), px(24), Gravity.START).apply { marginStart = px(indexX(r, dated, short)) })
        val place = FrameLayout.LayoutParams(-1, px(bottoms[r] - tops[r]), Gravity.START).apply { topMargin = px(tops[r]) }
        if (films.isEmpty()) {
            val empty = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            empty.addView(line(12f, color = TEXT_2).apply { text = label.text; cut(500) }, LinearLayout.LayoutParams(px(64), px(15)))
            empty.addView(line(12f, color = TEXT_2).apply { if (complete) setText(R.string.cal_empty); cut(450) },
                LinearLayout.LayoutParams(-2, px(15)).apply { marginStart = px(24) })
            empty.addView(View(this).apply { setBackgroundColor(GLASS_EDGE) },
                LinearLayout.LayoutParams(0, px(1), 1f).apply { marginStart = px(24) })
            agenda.addView(empty, place)
            return Day(day, empty, label, emptyList(), emptyList(), null, null, null, 0, 0)
        }
        val view = FrameLayout(this).apply { clipChildren = false }
        agenda.addView(view, place)
        val block = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, px(1f)) }
        val weekday = line(15f).apply { text = if (day == today) getString(R.string.lbx_today) else day.releaseDate("E"); cut(650) }
        val monthDay = line(17f).apply { text = day.releaseDate("MMMd"); letterSpacing = -1f / 34; cut(700) }
        block.addView(weekday, LinearLayout.LayoutParams(-1, px(18.75f)))
        block.addView(monthDay, LinearLayout.LayoutParams(-1, px(21.25f)))
        val count = line(11f, color = TEXT_2).apply { text = counted(films.size); cut(450) }
        block.addView(count, LinearLayout.LayoutParams(-1, px(13.75f)).apply { topMargin = px(7) })
        view.addView(block, FrameLayout.LayoutParams(px(64), -1, Gravity.START))
        val strip = FrameLayout(this).apply { clipChildren = false }
        view.addView(strip, FrameLayout.LayoutParams(px(films.size * size.pitch), -1, Gravity.START).apply { marginStart = px(88) })
        val cards = films.mapIndexed { i, item -> poster(strip, item, i) }
        // One release: its title and what's known of it ("Adventure · 3h 27m") beside the poster.
        val film = films[0] as? ReleaseMovie
        val caption = if (films.size != 1 || film == null) null else line(11f, color = TEXT_2).apply { caption(film); cut(450) }
        if (caption != null) view.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(line(14.5f).apply { text = film!!.meta.name; typeface = semiBoldFace; cut(600) }, LinearLayout.LayoutParams(-1, px(18.125f)))
            addView(caption, LinearLayout.LayoutParams(-1, px(13.75f)).apply { topMargin = px(7.5f) })
        }, FrameLayout.LayoutParams(px(512 - 112 - size.cardW), -1, Gravity.START).apply { marginStart = px(112 + size.cardW) })
        val at = films.indexOf(nearest).takeIf { it >= 0 } ?: films.indexOfFirst { keyOf(it) in positions }.coerceAtLeast(0)
        return Day(day, view, label, cards, listOf(weekday, monthDay), strip, caption, count, at, shelfFirst(at, 0, size.slots)).apply {
            if (tv) entries = films.mapIndexed { i, item -> entry(strip, item as CalShow, i, films.size == 1) }
        }
    }

    /** A date's "6 Movies", or TV's "2 Shows". */
    private fun counted(n: Int) = resources.getQuantityString(if (tv) R.plurals.cal_show_count else R.plurals.lbx_films, n, n)

    /**
     * TV's caption 24 after its poster: the show, "S2 · E5 · Apple TV", the episode's name (with "+2 More" for a day's other
     * episodes), and a premiere or finale; centred on the poster, through the row's end when it's the date's only show.
     */
    private fun entry(strip: FrameLayout, s: CalShow, i: Int, alone: Boolean): View {
        val e = s.episode
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.INVISIBLE }
        val wide = if (alone) 400 - size.cardW else size.pitch - 48 - size.cardW
        fun add(v: TextView, h: Float) = stack.addView(v, LinearLayout.LayoutParams(-1, px(h)).apply { if (stack.childCount > 0) topMargin = px(8) })
        add(line(14.5f).apply { text = e.name; cut(600) }, 18.125f)
        add(line(13f, color = HomeStyle.PLOT).apply {
            text = listOfNotNull(getString(R.string.cal_episode, e.season, e.number), s.network).joinToString(" · "); cut(500)
        }, 16.25f)
        if (s.title != null || s.more > 0) add(line(11f, color = TEXT_2).apply {
            cut(450)
            val more = if (s.more > 0) getString(R.string.cal_more, s.more) else null
            // The name gives way, never "+2 More".
            val room = px(wide) - (more?.let { paint.measureText("  $it") } ?: 0f)
            text = listOfNotNull(s.title?.let { TextUtils.ellipsize(it, paint, room, TextUtils.TruncateAt.END) }, more).joinToString("  ")
        }, 13.75f)
        if (s.event != 0) add(line(11f, color = TUNGSTEN).apply { setText(s.event); cut(600) }, 13.75f)
        strip.addView(stack, FrameLayout.LayoutParams(px(wide), -1, Gravity.START).apply { marginStart = px(i * size.pitch + size.cardW + 24) })
        return stack
    }

    /** "New Episode Friday, Dec 18", "Series Premiere Today". */
    private fun airLabel(s: CalShow) = getString(R.string.cal_aired, getString(s.event.takeIf { it != 0 } ?: R.string.cal_new_episode),
        if (s.day == today) getString(R.string.lbx_today) else s.day.releaseDate("EEEEMMMd"))

    /** OK on a TV poster: the show's page at that season and episode, as Home's new-episode cards open it. */
    private fun openEpisode(s: CalShow) {
        val e = s.opens
        startActivity(homeDetailsIntent("series", e.show, e.name, s.poster, s.backdrop, null, null)
            .putExtra("savedSeason", e.season).putExtra("savedEpisode", e.number))
    }

    private fun seriesTitle(s: CalShow) = WatchTitle(s.episode.show, "series", s.episode.name, s.poster, s.backdrop)

    /** A row's [i]th poster, hidden until [shelf] shows it. */
    private fun poster(strip: FrameLayout, item: Any, i: Int): MediaCardView {
        val s = item as? CalShow
        val movie = item as? ReleaseMovie
        return MediaCardView(this, s?.episode?.name ?: movie!!.meta.name, if (s != null) s.poster else movie!!.meta.poster,
            widthPx = px(size.cardW), heightPx = px(size.cardH), home = true, fadeIn = false, radius = 5f).apply {
            val card = this
            payload = item
            contentDescription = if (s != null) s.episode.name + ", " + airLabel(s) else movie!!.meta.name + ", " + releaseLabel(movie)
            visibility = View.INVISIBLE
            setOnFocusChanged { if (it) select(days.indexOfFirst { d -> d.cards.getOrNull(i) === card }, i); grow(it, 1.05f).start() }
            if (s != null) {
                setOnClickListener { openEpisode(s) }
                onCardHold { holdMenu(seriesTitle(s), tmdb = "tmdb:${s.episode.tmdb}") }
                if (followed(s)) showBellBadge()
            } else {
                releaseActions(this, movie!!, ::listsEdited)
                if (bell(movie)) showBellBadge()
            }
            strip.addView(this, FrameLayout.LayoutParams(widthPx, heightPx, Gravity.START).apply { marginStart = px(i * size.pitch) })
        }
    }

    /** A merge's new films on a date already shown: posters after its own, its count, no lone caption once it has two. */
    private fun extend(d: Day, films: List<Any>) {
        val have = d.cards.mapTo(HashSet()) { keyOf(it.payload) }
        val added = films.filter { keyOf(it) !in have }
        val strip = d.strip ?: return
        if (added.isEmpty()) return
        val from = d.cards.size
        d.cards = d.cards + added.mapIndexed { j, item -> poster(strip, item, from + j) }
        strip.layoutParams = strip.layoutParams.apply { width = px(d.cards.size * size.pitch) }
        d.count?.text = counted(d.cards.size)
        if (tv) { // a lone show's caption, through the row's end, made again at its pair's width
            if (from == 1) { strip.removeView(d.entries[0]); d.entries = listOf(entry(strip, d.cards[0].payload as CalShow, 0, false)) }
            d.entries = d.entries + added.mapIndexed { j, item -> entry(strip, item as CalShow, from + j, false) }
        }
        (d.caption?.parent as? View)?.let { (d.view as FrameLayout).removeView(it) }
        d.caption = null
    }

    /** A lone release's facts, or nothing (the title alone, centred) when none are known. */
    private fun TextView.caption(movie: ReleaseMovie) {
        text = movie.caption
        visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    /** A poster's menu changed a watchlist in place: with My Watchlists Only, the week and its count are read again. */
    private fun listsEdited() {
        if (!filters.watchlists) return
        weekTotal = null
        previousPage = null
        load()
    }

    private fun inBar() = tab && bar.hasFocus() // arrived from the top bar: the remote stays on Calendar until Down

    private fun dayLabel(day: LocalDate) = if (day == today) getString(R.string.lbx_today) + ", " + day.releaseDate("MMMd")
        else day.releaseDate("EMMMd")
    // "Digital Today, Dec 15", "Digital on Friday, Dec 18"; a theatrical date "In Theaters on Friday, Dec 18".
    private fun releaseLabel(movie: ReleaseMovie) = when {
        filters.theatrical -> getString(R.string.cal_on, getString(R.string.notify_in_theaters), movie.day.releaseDate("EEEEMMMd"))
        movie.day == today -> getString(R.string.cal_digital_today, movie.day.releaseDate("MMMd"))
        else -> getString(R.string.cal_digital, movie.day.releaseDate("EEEEMMMd"))
    }

    /** Row [r]'s posters from its shelf's first: those on screen shown and loaded, the rest hidden and let go. */
    private fun shelf(day: Day) {
        day.first = shelfFirst(day.index, day.first, size.slots)
        day.strip?.translationX = px(-day.first * size.pitch) * (if (rtl) -1f else 1f)
        val on = day.view.visibility == View.VISIBLE
        for (i in day.cards.indices) {
            val card = day.cards[i]
            val shown = on && i >= day.first && i < day.first + size.slots
            day.entries.getOrNull(i)?.visibility = if (shown) View.VISIBLE else View.INVISIBLE
            if (shown) {
                if (card.visibility != View.VISIBLE) { card.visibility = View.VISIBLE; card.load() }
            } else if (card.visibility == View.VISIBLE) {
                card.visibility = View.INVISIBLE
                card.unload()
            }
        }
    }

    /** The agenda scrolled by whole rows only as far as row [r] needs; the rows not wholly in it hidden. */
    private fun reveal(r: Int) {
        if (days.isEmpty()) return
        var above = r // the empty days just above it come into view with it, so Up shows them again
        while (above > 0 && days[above - 1].cards.isEmpty() && bottoms[r] - tops[above - 1] <= VIEW) above--
        scrolled = minOf(agendaScroll(tops, bottoms, r, scrolled, VIEW), if (tops[r] < scrolled) tops[above] else Float.MAX_VALUE)
        agenda.translationY = -px(scrolled).toFloat()
        for (i in days.indices) {
            val on = tops[i] >= scrolled && bottoms[i] - scrolled <= VIEW
            days[i].view.visibility = if (on) View.VISIBLE else View.INVISIBLE
            shelf(days[i])
        }
    }

    private fun focus(r: Int, i: Int) {
        val day = days[r]
        day.index = i
        shelf(day)
        reveal(r)
        day.cards[i].requestFocus()
    }

    private fun warm(day: Day, on: Boolean) {
        day.names.forEach { it.setTextColor(if (on) TUNGSTEN else HomeStyle.WHITE) }
        day.label.setTextColor(if (on) TUNGSTEN else TEXT_2)
        day.label.cut(if (on) 700 else 500)
    }

    private fun select(r: Int, i: Int) {
        if (r != rowIndex) days.getOrNull(rowIndex)?.let { warm(it, false) }
        rowIndex = r
        val day = days[r]
        warm(day, true)
        underline.translationX = px(indexX(r, days.size, short)) * if (rtl) -1f else 1f
        underline.visibility = View.VISIBLE
        day.index = i
        val item = day.cards[i].payload
        if (item is CalShow) show = item else selected = item as ReleaseMovie
        info(item)
    }

    private fun info(item: Any?) {
        if (tv) return episodeInfo(item as CalShow?)
        val movie = item as ReleaseMovie?
        val m = movie?.meta
        name.text = m?.name
        date.text = movie?.let(::releaseLabel)
        facts.text = movie?.facts
        main.removeCallbacks(moreFacts)
        if (movie != null && !movie.noted) main.postDelayed(moreFacts, FACTS_WAIT_MS)
        plot.text = m?.description
        art.visibility = if (m?.background == null) View.INVISIBLE else View.VISIBLE
        Images.load(m?.background, art, px(320), wide = true)
    }

    /** TV's preview: the series art, the show, "New Episode Friday, Dec 18", "S2 · E5 · Trojan's Horse" then its network. */
    private fun episodeInfo(s: CalShow?) {
        val e = s?.episode
        main.removeCallbacks(moreFacts)
        name.text = e?.name
        date.text = s?.let(::airLabel)
        network.text = s?.network
        network.visibility = if (s?.network == null) View.GONE else View.VISIBLE
        // The network's room kept first: the episode's name gives way.
        facts.maxWidth = px(320) - (s?.network?.let { kotlin.math.ceil(network.paint.measureText(it)).toInt() + px(12) } ?: 0)
        facts.text = e?.let { listOfNotNull(getString(R.string.cal_episode, it.season, it.number), s.title).joinToString(" · ") }
        plot.text = s?.let { it.overview ?: getString(R.string.cal_no_details) }
        art.visibility = if (s?.backdrop == null) View.INVISIBLE else View.VISIBLE
        Images.load(s?.backdrop, art, px(320), wide = true)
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
            noted(movie, details, dates)
        }
    }

    /** [movie]'s details read while it's selected: its IMDb id and dates for Notify Me, its facts and its bell. */
    private fun noted(movie: ReleaseMovie, details: org.json.JSONObject, dates: Pair<org.json.JSONObject, CinemaOnly.Slate>?) {
        movie.imdb = movie.imdb ?: details.releaseImdb()
        movie.noted = true
        CinemaOnly.noteDates(details.releaseImdb(), movie.meta.id.substringAfter(':').toInt(), dates)
        facts.text = movie.facts
        days.firstOrNull { it.caption != null && it.cards[0].payload === movie }?.caption?.caption(movie)
        notifyChanged() // a bell saved by its IMDb id shows now that the id is known
    }

    /**
     * OK on Notify Me: the selected film's alert on or off when it can have one ([notifyToggle]); else the Notify Me list. Its
     * dates not read yet (pressed within the rest's wait): read now for this film, dropped if the remote leaves the pill.
     */
    private fun notifyOk() {
        if (tv) return episodeAlerts()
        val movie = selected ?: return NotifyMe.open(this)
        if (!movie.noted) {
            val ask = ++notifyAsks
            notifying = ask
            main.removeCallbacks(moreFacts)
            val token = generation
            background({ Releases.details(movie, false).let { it to CinemaOnly.calendarDates(it) } }) { result ->
                val pending = notifying == ask // the latest press, on the pill it was pressed on, never left since
                if (pending) notifying = 0
                if (selected !== movie || token != generation || !resumedNow) return@background
                result.getOrNull()?.let { (details, dates) -> movie.withDetails(details); noted(movie, details, dates) }
                if (pending && notify.isFocused) notifyFor(movie)
            }
            return
        }
        notifyFor(movie)
    }

    private fun notifyFor(movie: ReleaseMovie) {
        // Saved by its TMDB id before the IMDb one was known: that entry goes, never a second alert beside it.
        val list = NotifyMe.store(this).list
        val id = (list?.find(movie.meta.id) ?: movie.imdb?.let { list?.find(it) })?.id
            ?: movie.imdb?.takeIf { CinemaOnly.slated(it) || CinemaOnly.slated(movie.meta.id) } ?: return NotifyMe.open(this)
        val m = movie.meta
        notifyToggle(WatchTitle(id, "movie", m.name, m.poster, m.background).withMeta(m), tmdb = m.id)
    }

    /**
     * TV's Notify Me (owner): Episode Alerts On or Off for the selected show, its choice focused. Off mutes a show being
     * watched (or drops a follow), On follows one that isn't (or drops a mute); the list with no show.
     */
    private fun episodeAlerts() {
        val s = show ?: return NotifyMe.open(this)
        val e = s.episode
        if (!NotifyFilm.validId(e.show)) return
        val tmdb = "tmdb:${e.tmdb}"
        val auth = authKey.orEmpty()
        val ask = ++notifyAsks
        notifying = ask
        // Whether it's being watched now (as the show menu reads it, only on a press): the page's read may be older.
        background({ Stremio.savedLibrary(auth)?.let { lib -> showProgress(lib, System.currentTimeMillis()).any { it.id == e.show || it.id == tmdb } } }) { result ->
            if (notifying != ask || show !== s || !notify.isFocused || !resumedNow) return@background
            notifying = 0
            // No history to read now: the page's, if it was read with some; else nothing is written on a guess.
            val watching = result.getOrNull() ?: s.watching.takeIf { tvProgress != null } ?: return@background notifyToast(R.string.cal_failed)
            val automatic = getSharedPreferences("settings", 0).getBoolean("$EPISODE_ALERTS@$profile", true)
            fun choice() = NotifyMe.store(this).list?.showAlert(e.show, tmdb)
            fun on() = choice()?.let { !it.muted } ?: (watching && automatic)
            choose(getString(R.string.cal_alerts), listOf(getString(R.string.state_on), getString(R.string.state_off)), focus = if (on()) 0 else 1) { pick ->
                val want = pick == 0
                if (want == on()) return@choose
                // One write: the show's own choice dropped, and a new one saved only where the watching rule says otherwise.
                val store = NotifyMe.store(this)
                val list = store.list ?: return@choose notifyToast(R.string.notify_storage)
                val base = list.showAlert(e.show, tmdb)?.let { list.copy(shows = list.shows - it) } ?: list
                val next = if (want == (watching && automatic)) base else base.toggleShow(seriesTitle(s), tmdb, !want, System.currentTimeMillis())
                if (!store.write(next)) return@choose notifyToast(R.string.notify_storage)
                notifyChanged()
                next.showAlert(e.show, tmdb)?.let { notifyToast(it.status) }
                    ?: toast(getString(R.string.removed_from_liked_list, getString(R.string.notify_me)))
            }
        }
    }

    private fun currentCard() = days.getOrNull(rowIndex)?.let { it.cards.getOrNull(it.index) }

    private fun step(direction: Int) {
        if (dates.day != null) return datesMenu()
        val next = dates.step(direction, today)
        if (next == dates) return
        dates = next
        load(keepWeek = week.isFocused)
    }

    /** Down past the last date, or Right past a day's last movie: the week's next results, if TMDB has more. */
    private fun more() {
        if (loading) return
        if (if (tv) tvPage.failed || tvPage.more else page.failed || page.more) load(block, merge = true) // added under the dates read, never in their place
    }

    private fun datesMenu() {
        refocus = false // an earlier pick's or apply's, still loading: this dialog keeps the remote
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(res: Int, action: () -> Unit) { options += getString(res) to action }
        if (dates.day == null && dates.start > today) add(R.string.cal_previous) { step(-1) }
        add(R.string.lbx_today) { dates = ReleaseWindow(today, dates.month); load() }
        if (dates.day == null && (!dates.month || dates.last.dayOfMonth != today.lengthOfMonth())) add(R.string.cal_next) { step(1) }
        if (!tv && block > 1) add(R.string.cal_back) { load(block - 3) }
        // The next snapshot, while TMDB has more: the only way on from one with no match, as no card is there to go Down from.
        if ((if (tv) tvPage.more && !tvPage.failed else page.more && !page.failed) && !loading) add(R.string.cal_later) { more() }
        add(R.string.cal_refresh) { load(block, refresh = true) }
        val window = dates.copy(day = null)
        var day = window.first
        while (day <= window.last) {
            val pick = day
            options += dayLabel(day) to {
                if (dates.day == null) {
                    previous = current
                    previousBlock = block
                    previousPage = (filters.movies to page).takeUnless { loading || tv }
                    // TV: the week as shown, later pages too, even while it reads on.
                    previousTv = if (tv && (!loading || tvMerge) && tvRead == tvKey()) Triple(tvFilters.copy(days = true), tvPage to shows, tvProgress) else null
                }
                dates = window.copy(day = pick)
                load()
            }
            day = day.plusDays(1)
        }
        choose(getString(R.string.cal_dates), options.map { it.first }) { refocus = true; options[it].second() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        // Back from a single date, even from the bar: the week and the results block it was chosen from, and that film.
        if (key == KeyEvent.KEYCODE_BACK && dates.day != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                dates = dates.copy(day = null)
                load(previousBlock, old = previous, kept = previousPage?.takeIf { !tv && it.first == filters.movies }?.second,
                    keptTv = previousTv?.takeIf { tv && it.first == tvFilters.copy(days = true) && it.third == tvProgress }?.second)
                previousPage = null
                previousTv = null
            }
            return true
        }
        if (tab && bar.hasFocus()) { // the bar: its own Left and Right; Down to the poster; Back leaves the tab
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) { if (event.action == KeyEvent.ACTION_DOWN) down(); return true }
            if (key == KeyEvent.KEYCODE_DPAD_UP) return true
            return super.dispatchKeyEvent(event)
        }
        if (tab && key == KeyEvent.KEYCODE_BACK) { // as Home's tabs: Back from the page goes up to its name
            if (event.action == KeyEvent.ACTION_UP) toBar()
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
            agenda.hasFocus() -> {
                val day = days[rowIndex]
                if (dx != 0) {
                    val i = day.index + dx
                    if (i < 0) notify.requestFocus() else if (i < day.cards.size) focus(rowIndex, i) else more()
                } else {
                    val dy = if (up) -1 else 1
                    var r = rowIndex + dy
                    while (r in days.indices && days[r].cards.isEmpty()) r += dy
                    if (r !in days.indices) { if (up) switch.requestFocus() else more() }
                    else days[r].let { focus(r, minOf(it.first + day.index - day.first, it.cards.size - 1)) }
                }
            }
            // The switch: Movies or TV at once, once a press (never again for its repeats), the remote kept on it.
            switch.isFocused -> when {
                dx != 0 -> if (event.repeatCount == 0) mode(dx > 0)
                up -> if (tab) toBar()
                else -> down()
            }
            actionFocused -> if (up) switch.requestFocus() else if (dx == 0) filter.requestFocus()
            week.isFocused && weekMode && dx != 0 -> if (event.repeatCount == 0) step(dx)
            dx != 0 -> when {
                week.isFocused -> if (dx > 0) filter.requestFocus()
                filter.isFocused -> if (dx < 0) week.requestFocus() else if (notify.isShown) notify.requestFocus()
                else -> if (dx < 0) filter.requestFocus() else if (currentCard() != null) down() // Notify Me: Right to the poster selected
            }
            up -> switch.requestFocus()
            else -> if (currentCard() != null || actionShown) down() // nothing below: the pill keeps the remote
        }
        return true
    }

    /** TV's panel (or All Upcoming TV on an empty week): Only Days with Releases alone lays the same shows out again. */
    private fun applyTv(value: TvFilters) {
        val same = value.copy(days = true) == tvFilters.copy(days = true) && tvRead == tvKey()
        refocus = true
        tvFilters = value
        value.save(this)
        if (dates.month != value.month) dates = ReleaseWindow(today, value.month)
        if (same && !loading) render(show, false) else load()
    }

    /** Applies the panel: only Only Days with Releases changed lays the same movies out again; anything else reads them anew. */
    private fun apply(value: ReleaseFilters) {
        val same = value.movies == filters.movies
        refocus = true // the panel just closed: the window's focus comes back after this
        filters = value
        filters.save(this)
        if (dates.month != value.month) dates = ReleaseWindow(today, value.month)
        if (same && !loading) render(selected, false) else load()
    }

    /** Design B's Filters panel: five ‹ value › rows, three on/off rows, the note and Show Movies, over the page dimmed 40%. */
    private fun filtersMenu() {
        refocus = false
        var draft = filters
        var tvDraft = tvFilters
        val dialog = Dialog(this).apply { requestWindowFeature(Window.FEATURE_NO_TITLE) }
        fun d(v: Float) = Math.round(v * resources.displayMetrics.density)
        // B's measures: 24 in, inside a 1 dp edge; the focused row's fill 12 past the words each side, rows 8 apart.
        val panel = column(Gravity.START).apply { setPadding(d(13f), d(25f), d(13f), d(25f)) }
        val scroll = PillScrollView(this).apply {
            background = rounded(MENU, 16).apply { setStroke(dp(1), GLASS_EDGE) }
            addView(panel)
        }
        val inset = dp(12)
        panel.addView(text(R.string.ex_filters, 16f, true).apply {
            includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL; setPadding(inset, 0, inset, 0); cut(700)
        }, LinearLayout.LayoutParams(-1, d(20f)))
        val values = mutableListOf<() -> Unit>()
        fun row(title: Int, end: TextView, click: () -> Unit, side: (Int) -> Unit) = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(inset, 0, inset, 0)
            addView(text(title, 13.5f).apply {
                includeFontPadding = false; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; cut(500)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            end.includeFontPadding = false
            end.maxLines = 1
            end.ellipsize = TextUtils.TruncateAt.END
            end.maxWidth = dp(162)
            end.cut(500)
            addView(end)
            rowFocus(6) { values.forEach { it() } }
            setOnClickListener { click(); values.forEach { it() } }
            setOnKeyListener { _, code, e ->
                if (e.action != KeyEvent.ACTION_DOWN || code !in KeyEvent.KEYCODE_DPAD_LEFT..KeyEvent.KEYCODE_DPAD_RIGHT) false
                else { side(if ((code == KeyEvent.KEYCODE_DPAD_RIGHT) != rtl) 1 else -1); values.forEach { it() }; true }
            }
            panel.addView(this, LinearLayout.LayoutParams(-1, dp(32)).apply { topMargin = if (panel.childCount == 1) dp(12) else dp(8) })
        }
        // ‹ This Week ›: value and arrows muted, Tungsten on the focused row; B's thin chevrons, 8 from the words.
        fun option(title: Int, value: () -> String, change: (Int) -> Unit): LinearLayout {
            val current = text("", 13.5f).apply { gravity = Gravity.END; compoundDrawablePadding = dp(8) }
            val view = row(title, current, { change(1) }, change)
            values += {
                val tone = if (view.isFocused) TUNGSTEN else TEXT_2
                current.text = value()
                current.setTextColor(tone)
                current.setCompoundDrawablesRelative(chevron(false, tone), null, chevron(true, tone), null)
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
                    setBounds(0, 0, d(13.5f), d(13.5f)); setTint(TUNGSTEN)
                }, null)
            }
        }
        val genres = listOf(0 to getString(R.string.row_all_genres)) + HomeStyle.genres(!tv).map { it.first to HomeStyle.genreName(this, it.second) }
        fun genre() = genres.indexOfFirst { it.first == if (tv) tvDraft.genre else draft.genre }.coerceAtLeast(0)
        val first: LinearLayout
        if (tv) { // TV's four rows: whose shows, the dates, empty dates and a TV genre
            first = option(R.string.cal_tv_shows, { getString(if (tvDraft.watching) R.string.cal_watching else R.string.cal_all_tv) }) {
                tvDraft = tvDraft.copy(watching = !tvDraft.watching)
            }
            option(R.string.cal_dates, { getString(if (tvDraft.month) R.string.cal_month else R.string.lbx_this_week) }) {
                tvDraft = tvDraft.copy(month = !tvDraft.month)
            }
            option(R.string.cal_days, { getString(if (tvDraft.days) R.string.state_on else R.string.state_off) }) { tvDraft = tvDraft.copy(days = !tvDraft.days) }
            option(R.string.discover_genre, { genres[genre()].second }) { tvDraft = tvDraft.copy(genre = genres[(genre() + it).mod(genres.size)].first) }
        } else {
            first = option(R.string.cal_dates, { getString(if (draft.month) R.string.cal_month else R.string.lbx_this_week) }) {
                draft = draft.copy(month = !draft.month)
            }
            option(R.string.cal_days, { getString(if (draft.days) R.string.state_on else R.string.state_off) }) { draft = draft.copy(days = !draft.days) }
            option(R.string.release_type, { getString(draft.label) }) { draft = draft.copy(theatrical = !draft.theatrical) }
            option(R.string.discover_genre, { genres[genre()].second }) { draft = draft.copy(genre = genres[(genre() + it).mod(genres.size)].first) }
            option(R.string.cal_foreign, { getString(if (draft.foreign) R.string.tab_show else R.string.tab_hide) }) { draft = draft.copy(foreign = !draft.foreign) }
            toggle(R.string.cal_popular, { draft.popular }) { draft = draft.copy(popular = !draft.popular) }
            toggle(R.string.cal_us, { draft.us }) { draft = draft.copy(us = !draft.us) }
            toggle(R.string.cal_lists, { draft.watchlists }) { draft = draft.copy(watchlists = !draft.watchlists) }
        }
        panel.addView(text(if (tv) R.string.cal_tv_hint else R.string.cal_hint, 12f, color = TEXT_2).apply {
            includeFontPadding = false; setPadding(inset, d(1f), inset, 0); leading(17.4f); minHeight = d(34.8f); cut(500)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }) // B's two lines; a language that needs three grows
        // "Show 7 Movies" when the draft's movies are what's on screen and their count is known; the chevron at the row's end.
        val count = text("", 13.5f, true).apply { includeFontPadding = false; cut(700) }
        values += {
            count.text = if (tv) {
                // Every episode the draft's shows have in the window, once all of it is read: never a count of other shows.
                val n = shows.sumOf { it.count }.takeIf { tvDraft.copy(days = true) == tvFilters.copy(days = true) && tvRead == tvKey() && !loading && complete }
                n?.let { resources.getQuantityString(R.plurals.cal_show_episodes, it, it) } ?: getString(R.string.cal_episodes_apply)
            } else {
                val known = known.takeIf { draft.movies == filters.movies && !loading && !page.failed }
                known?.let { resources.getQuantityString(R.plurals.cal_show, it, it) } ?: getString(R.string.cal_apply)
            }
        }
        val show = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(inset, 0, inset, 0)
            addView(count, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(context).apply { setImageDrawable(chevron(true, TEXT)) }, LinearLayout.LayoutParams(px(9), px(11)))
            rowFocus(6)
            setOnClickListener { dialog.dismiss(); if (tv) applyTv(tvDraft) else apply(draft) }
        }
        panel.addView(show, LinearLayout.LayoutParams(-1, dp(32)).apply { topMargin = dp(12) })
        values.forEach { it() }
        panelValues = { values.forEach { it() } }
        dialog.setOnDismissListener { panelValues = null }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(0))
            setLayout(dp(394), -2)
            // B: the panel's top 27.6 dp down, centred, the page behind dimmed 40% (the white Filters pill stays light).
            // TV's shorter panel: centred top to bottom.
            attributes = attributes.apply { if (tv) gravity = Gravity.CENTER else { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = d(27.6f) } }
            setDimAmount(0.4f)
        }
        dialog.show()
        first.requestFocus()
    }
}
