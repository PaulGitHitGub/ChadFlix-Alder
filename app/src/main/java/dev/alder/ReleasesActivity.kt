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
internal data class AgendaSize(val cardW: Int, val cardH: Int, val slots: Int, val gap: Int) { val pitch get() = cardW + 8 }

/** The Calendar's Inter cuts by variation settings, kept for the process (main thread only). */
internal val interCuts = HashMap<String, android.graphics.Typeface>()

internal fun agendaSize(onlyDays: Boolean, populated: Int) = when {
    onlyDays && populated in 1..3 -> AgendaSize(80, 120, 4, 32)
    else -> AgendaSize(64, 96, 6, if (onlyDays) 16 else 12)
}

/** The date index's [i]th of [n] 52 dp labels in 512: up to three 76 apart, more spread flush across. */
internal fun indexX(i: Int, n: Int) = if (n <= 3) 76f * i else 460f * i / (n - 1)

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
    private var previous: ReleaseMovie? = null
    private var previousBlock = 1 // the results block a single date was chosen from: Back goes back to it
    private var previousPage: Pair<ReleaseFilters, ReleasePage>? = null // its pages as merged then, for the same movies;
                                                                        // dropped on resume (a new day, a list edited away) and list edits
    private var settled = false // the window has had the remote once: since then, no focus moves under a dialog ([mayFocus])
    private var refocus = false // a reload took the remote off a poster ([load]), or a Filters or Dates pick asked for one
    private var notifying = 0 // the latest Notify Me OK still reading its film's dates, 0 none
    private var notifyAsks = 0
    private var rowIndex = 0
    private var weekMode = false // OK on This Week: Left and Right step weeks until OK again or the remote leaves it
    // A day's row: its date, the index label over it, and (with movies) its posters, which shelf shows from [first].
    private class Day(val date: LocalDate, val view: View, val label: TextView, var cards: List<MediaCardView>, val names: List<TextView>,
                      val strip: FrameLayout?, var caption: TextView?, val count: TextView?, var index: Int, var first: Int)
    private var days = emptyList<Day>()
    private var size = agendaSize(true, 0)
    private var tops = FloatArray(0)
    private var bottoms = FloatArray(0)
    private var scrolled = 0f

    private lateinit var art: ImageView
    private lateinit var heading: LinearLayout
    private lateinit var range: TextView
    private lateinit var name: TextView
    private lateinit var date: TextView
    private lateinit var facts: TextView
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
        heading = LinearLayout(this).apply { isBaselineAligned = false }.at(48f, 24.44f, 320f, 48f)
        // Design B's type: Inter, headings drawn a little tight.
        heading.addView(line(18.5f, true).apply { setText(R.string.cal_title); maxWidth = px(260); letterSpacing = -1f / 37; cut(700) },
            LinearLayout.LayoutParams(-2, px(23.125f)))
        range = line(13f, color = TEXT_2).apply { maxLines = 2; gravity = Gravity.TOP; leading(16.25f); cut(500) }
        heading.addView(range, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(12); topMargin = px(3.435f) })
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(HomeStyle.PLACEHOLDER, 8)
            clipToOutline = true
        }.at(48f, 72f, 320f, 180f)
        name = line(24f, true).apply { letterSpacing = -1.4f / 48; cut(700) }.at(48f, 268f, 320f, 30f)
        date = line(14f, color = TUNGSTEN).apply { typeface = semiBoldFace; cut(600) }.at(48f, 306f, 320f, 17.5f)
        facts = line(13f, color = HomeStyle.PLOT).apply { cut(500) }.at(48f, 330.5f, 320f, 16.25f) // B's boxes, nudged to where the browser draws their words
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
    }

    /** Down from the bar or OK on Calendar: the poster the remote was on, else the first; Filters with none. */
    private fun down() {
        (currentCard() ?: filter).let { if (it is MediaCardView) focus(rowIndex, days[rowIndex].index) else it.requestFocus() }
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

    override fun notifyChanged() {
        if (::barBadges.isInitialized) barBadges.refresh() // Calendar's own count
        for (day in days) for (card in day.cards) {
            val movie = card.payload as ReleaseMovie
            card.showBellBadge(bell(movie))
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
        previousPage = null
        notifyChanged()
        if (NotifyMe.tracking) NotifyChecks.start(this)
        val now = LocalDate.now()
        if (today != now) {
            today = now
            val keep = maxOf(today, selected?.day ?: dates.first)
            val anchor = if (filters.month && (keep.month != today.month || keep.year != today.year)) today else keep
            dates = ReleaseWindow(today.plusWeeks((anchor.toEpochDay() - today.toEpochDay()) / 7), filters.month,
                dates.day?.takeIf { it >= today })
            load(keepWeek = notify.isFocused)
        } else if (loading || page.next == 1 || filters.watchlists) {
            if (filters.watchlists) weekTotal = null // a watchlist edited meanwhile: counted again
            load(start = block, keepWeek = notify.isFocused)
        } else countAll(dates, filters) // one stopped by leaving (a title page, the player) goes on
    }

    private fun load(start: Int = 1, merge: Boolean = false, refresh: Boolean = false, keepWeek: Boolean = false,
                     old: ReleaseMovie? = selected, kept: ReleasePage? = null) {
        val token = ++generation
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
        period = when {
            window.day != null -> window.day.releaseDate("MMMd")
            window.month -> getString(R.string.cal_month)
            window.start == today -> getString(R.string.lbx_this_week)
            else -> window.start.releaseDate("MMMd")
        }
        pills()
        background({ kept ?: Releases.load(this, window, query, prior, refresh) { token == generation } }) { result ->
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@background
            loading = false
            page = result.getOrElse { prior.copy(failed = true) }
            render(if (merge) selected else old, keepWeek, merge)
            countAll(window, query)
        }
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
    private val complete get() = block == 1 && !page.more && !page.failed && !page.partialLists

    private val known get() = weekTotal?.takeIf { it.first == dates to filters.movies && !page.partialLists }?.second // lists unread: no total

    /** The count landed: the index's "7 Movies" (when its dates leave room) and an open panel's Show 7 Movies. */
    private fun counted() {
        val n = known
        count.text = n?.takeIf { days.size in 1..3 && complete }?.let { resources.getQuantityString(R.plurals.lbx_films, it, it) }
        panelValues?.invoke()
    }

    /** "Dec 15–21, 2026 · US", then what's wrong with the results, if anything, on a second line when it needs one. */
    private fun header() {
        val status = listOfNotNull(
            getString(R.string.cal_failed).takeIf { page.failed && page.movies.isNotEmpty() },
            getString(R.string.cal_incomplete).takeIf { page.partialLists },
            page.staleHours?.let { getString(R.string.cal_age, it) })
        range.text = (listOfNotNull(releaseRange(dates.first, dates.last), "US".takeIf { filters.us }) + status).joinToString(" · ")
        // Its two lines hold it all: a long status (offline, incomplete) is drawn narrower rather than cut.
        range.textScaleX = 1f
        range.textScaleX = minOf(1f, px(167) * 2 * 0.9f / range.paint.measureText(range.text.toString()))
    }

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
        if (filters.theatrical) {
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
        scrolled = 0f
        agenda.translationY = 0f
    }

    private fun render(old: ReleaseMovie?, keepWeek: Boolean, merged: Boolean = false) {
        // A merge asked from a poster (not a pick such as Later Results), the remote gone since to a pill or a dialog: it stays there.
        val stay = merged && !agenda.hasFocus() && !refocus
        val positions = days.mapNotNull { d -> (d.cards.getOrNull(d.index)?.payload as? ReleaseMovie)?.key }
        val movies = page.movies
        val byDay = movies.groupBy { it.day }
        // A merge keeps the poster size: the week turning out complete (three dates or fewer) would otherwise make every row
        // and poster again at the large size under the remote, a 160 ms frame on the Shield; a fresh read lays it out anew.
        val next = if (merged && days.isNotEmpty()) size else agendaSize(filters.days, if (complete) byDay.size else 0)
        // A merge adds only what's new: a date already shown keeps its row and posters, its new films added after them ([extend]).
        val kept = if (!merged || next != size) emptyMap() else days.filter { d ->
            d.cards.isNotEmpty() && byDay[d.date]?.map { it.key }?.containsAll(d.cards.map { (it.payload as ReleaseMovie).key }) == true
        }.associateBy { it.date }
        if (kept.isEmpty()) clearGrid() else for (d in days) if (kept[d.date] == null) {
            d.cards.forEach { it.unload() }
            agenda.removeView(d.view)
            index.removeView(d.label)
        }
        // No button above the dates (design B): a first snapshot with no match goes on to the next one by itself, once.
        if (movies.isEmpty() && page.more && !page.failed && page.staleHours == null && block == 1) return load(page.next, keepWeek = keepWeek, old = old)
        header()
        val shown = generateSequence(dates.first) { it.plusDays(1) }.takeWhile { it <= dates.last }
            .filter { it in byDay || !filters.days }.toList() // Off: every date; one not read yet is blank, not "No Releases"
        size = next
        val listed = shown.flatMap { byDay[it].orEmpty() } // never a film outside the dates on screen
        val nearest = listed.firstOrNull { it.key == old?.key } ?: listed.minByOrNull {
            kotlin.math.abs(it.day.toEpochDay() - (old?.day ?: dates.first).toEpochDay())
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
            kept[day]?.also { d -> extend(d, films); d.view.moveTo(0, px(tops[r])); d.label.moveTo(px(indexX(r, shown.size)), 0) }
                ?: row(r, day, films, shown.size, nearest, positions)
        }
        counted()
        if (kept.isEmpty()) reveal(0)
        if (nearest == null) {
            selected = null
            info(null)
            name.setText(when {
                page.failed -> R.string.cal_failed
                page.found || filters.genre != 0 -> R.string.cal_none
                else -> R.string.cal_empty
            })
            date.text = if (filters.theatrical) getString(R.string.cal_theatrical) else null
            if (!keepWeek && !inBar() && mayFocus()) filter.requestFocus() // design B: nothing matches, Filters
        } else {
            rowIndex = days.indexOfFirst { it.cards.getOrNull(it.index)?.payload === nearest }
            val day = days[rowIndex]
            if (keepWeek || inBar() || stay || !mayFocus() || day.cards[day.index].isFocused) { shelf(day); reveal(rowIndex); select(rowIndex, day.index) }
            else focus(rowIndex, day.index)
        }
        refocus = false // used or not (the week pill kept the remote): never left for a later merge
    }

    /**
     * Row [r]: the day ("Today", "Dec 15", "6 Movies") and its posters, one with its title and facts beside it; an empty day
     * one quiet line ("Wed 16  No Releases" and a rule). Its label in the index over the agenda.
     */
    private fun row(r: Int, day: LocalDate, films: List<ReleaseMovie>, dated: Int, nearest: ReleaseMovie?,
                    positions: List<Pair<String, LocalDate>>): Day {
        val label = line(13f, color = TEXT_2).apply {
            gravity = Gravity.CENTER
            text = day.releaseDate("Ed")
            cut(500)
            if (films.isEmpty()) alpha = 0.58f
        }
        index.addView(label, FrameLayout.LayoutParams(px(52), px(24), Gravity.START).apply { marginStart = px(indexX(r, dated)) })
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
        val count = line(11f, color = TEXT_2).apply { text = resources.getQuantityString(R.plurals.lbx_films, films.size, films.size); cut(450) }
        block.addView(count, LinearLayout.LayoutParams(-1, px(13.75f)).apply { topMargin = px(7) })
        view.addView(block, FrameLayout.LayoutParams(px(64), -1, Gravity.START))
        val strip = FrameLayout(this).apply { clipChildren = false }
        view.addView(strip, FrameLayout.LayoutParams(px(films.size * size.pitch), -1, Gravity.START).apply { marginStart = px(88) })
        val cards = films.mapIndexed { i, movie -> poster(strip, movie, i) }
        // One release: its title and what's known of it ("Adventure · 3h 27m") beside the poster.
        val caption = if (films.size != 1) null else line(11f, color = TEXT_2).apply { caption(films[0]); cut(450) }
        if (caption != null) view.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(line(14.5f).apply { text = films[0].meta.name; typeface = semiBoldFace; cut(600) }, LinearLayout.LayoutParams(-1, px(18.125f)))
            addView(caption, LinearLayout.LayoutParams(-1, px(13.75f)).apply { topMargin = px(7.5f) })
        }, FrameLayout.LayoutParams(px(512 - 112 - size.cardW), -1, Gravity.START).apply { marginStart = px(112 + size.cardW) })
        val at = films.indexOf(nearest).takeIf { it >= 0 } ?: films.indexOfFirst { it.key in positions }.coerceAtLeast(0)
        return Day(day, view, label, cards, listOf(weekday, monthDay), strip, caption, count, at, shelfFirst(at, 0, size.slots))
    }

    /** A row's [i]th poster, hidden until [shelf] shows it. */
    private fun poster(strip: FrameLayout, movie: ReleaseMovie, i: Int): MediaCardView {
        val m = movie.meta
        return MediaCardView(this, m.name, m.poster, widthPx = px(size.cardW), heightPx = px(size.cardH),
            home = true, fadeIn = false, radius = 5f).apply {
            val card = this
            payload = movie
            contentDescription = m.name + ", " + releaseLabel(movie)
            visibility = View.INVISIBLE
            setOnFocusChanged { if (it) select(days.indexOfFirst { d -> d.cards.getOrNull(i) === card }, i); grow(it, 1.05f).start() }
            releaseActions(this, movie, ::listsEdited)
            if (bell(movie)) showBellBadge()
            strip.addView(this, FrameLayout.LayoutParams(widthPx, heightPx, Gravity.START).apply { marginStart = px(i * size.pitch) })
        }
    }

    /** A merge's new films on a date already shown: posters after its own, its count, no lone caption once it has two. */
    private fun extend(d: Day, films: List<ReleaseMovie>) {
        val have = d.cards.mapTo(HashSet()) { (it.payload as ReleaseMovie).key }
        val added = films.filter { it.key !in have }
        val strip = d.strip ?: return
        if (added.isEmpty()) return
        val from = d.cards.size
        d.cards = d.cards + added.mapIndexed { j, movie -> poster(strip, movie, from + j) }
        strip.layoutParams = strip.layoutParams.apply { width = px(d.cards.size * size.pitch) }
        d.count?.text = resources.getQuantityString(R.plurals.lbx_films, d.cards.size, d.cards.size)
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
            if (on && i >= day.first && i < day.first + size.slots) {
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
        underline.translationX = px(indexX(r, days.size)) * if (rtl) -1f else 1f
        underline.visibility = View.VISIBLE
        day.index = i
        selected = day.cards[i].payload as ReleaseMovie
        info(selected)
    }

    private fun info(movie: ReleaseMovie?) {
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
        if (page.failed || page.more) load(block, merge = true) // added under the dates read, never in their place
    }

    private fun datesMenu() {
        refocus = false // an earlier pick's or apply's, still loading: this dialog keeps the remote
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
                if (dates.day == null) { previous = selected; previousBlock = block; previousPage = (filters.movies to page).takeUnless { loading } }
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
                selected = previous
                load(previousBlock, kept = previousPage?.takeIf { it.first == filters.movies }?.second)
                previousPage = null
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
                    if (r !in days.indices) { if (up) filter.requestFocus() else more() }
                    else days[r].let { focus(r, minOf(it.first + day.index - day.first, it.cards.size - 1)) }
                }
            }
            week.isFocused && weekMode && dx != 0 -> if (event.repeatCount == 0) step(dx)
            dx != 0 -> when {
                week.isFocused -> if (dx > 0) filter.requestFocus()
                filter.isFocused -> (if (dx > 0) notify else week).requestFocus()
                else -> if (dx < 0) filter.requestFocus()
            }
            up -> if (tab) toBar()
            else -> currentCard()?.let { focus(rowIndex, days[rowIndex].index) }
        }
        return true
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
        val genres = listOf(0 to getString(R.string.row_all_genres)) + HomeStyle.genres(true).map { it.first to HomeStyle.genreName(this, it.second) }
        fun genre() = genres.indexOfFirst { it.first == draft.genre }.coerceAtLeast(0)
        val first = option(R.string.cal_dates, { getString(if (draft.month) R.string.cal_month else R.string.lbx_this_week) }) {
            draft = draft.copy(month = !draft.month)
        }
        option(R.string.cal_days, { getString(if (draft.days) R.string.state_on else R.string.state_off) }) { draft = draft.copy(days = !draft.days) }
        option(R.string.release_type, { getString(draft.label) }) { draft = draft.copy(theatrical = !draft.theatrical) }
        option(R.string.discover_genre, { genres[genre()].second }) { draft = draft.copy(genre = genres[(genre() + it).mod(genres.size)].first) }
        option(R.string.cal_foreign, { getString(if (draft.foreign) R.string.tab_show else R.string.tab_hide) }) { draft = draft.copy(foreign = !draft.foreign) }
        toggle(R.string.cal_popular, { draft.popular }) { draft = draft.copy(popular = !draft.popular) }
        toggle(R.string.cal_us, { draft.us }) { draft = draft.copy(us = !draft.us) }
        toggle(R.string.cal_lists, { draft.watchlists }) { draft = draft.copy(watchlists = !draft.watchlists) }
        panel.addView(text(R.string.cal_hint, 12f, color = TEXT_2).apply {
            includeFontPadding = false; setPadding(inset, d(1f), inset, 0); leading(17.4f); minHeight = d(34.8f); cut(500)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }) // B's two lines; a language that needs three grows
        // "Show 7 Movies" when the draft's movies are what's on screen and their count is known; the chevron at the row's end.
        val count = text("", 13.5f, true).apply { includeFontPadding = false; cut(700) }
        values += {
            val known = known.takeIf { draft.movies == filters.movies && !loading && !page.failed }
            count.text = known?.let { resources.getQuantityString(R.plurals.cal_show, it, it) } ?: getString(R.string.cal_apply)
        }
        val show = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(inset, 0, inset, 0)
            addView(count, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(context).apply { setImageDrawable(chevron(true, TEXT)) }, LinearLayout.LayoutParams(px(9), px(11)))
            rowFocus(6)
            setOnClickListener { dialog.dismiss(); apply(draft) }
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
            attributes = attributes.apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = d(27.6f) }
            setDimAmount(0.4f)
        }
        dialog.show()
        first.requestFocus()
    }
}
