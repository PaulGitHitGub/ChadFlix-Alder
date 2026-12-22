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
        "E" -> "EEE"
        "MMM" -> "MMM"
        "d" -> "d"
        else -> "MMM d, y"
    } else DateFormat.getBestDateTimePattern(locale, pattern)
    return format(DateTimeFormatter.ofPattern(local, locale).also { releaseFormats[pattern] = it })
}

/**
 * Date Spans (calr2, s-fd): how the agenda lays out, in dp at 960 × 540. Posters: [cols] columns [step] apart, a line [pitch]
 * high (its date head, 28, over its posters). TV with 6 shows or fewer: [pairs], two columns, each poster with its text beside it.
 */
internal enum class Tier(val cols: Int, val cardW: Int, val cardH: Int, val step: Float, val pitch: Int, val pairs: Boolean = false) {
    NORMAL(6, 74, 111, 87.6f, 166), LARGE(5, 96, 144, 104f, 200),
    PAIRS(2, 74, 111, 266f, 166, true), LARGE_PAIRS(2, 96, 144, 266f, 200, true)
}

/** Date [date]'s titles from [from], [count] of them, on [line] from column [col]; [more]: the date goes on to the next line. */
internal data class Span(val date: Int, val from: Int, val count: Int, val line: Int, val col: Int, val more: Boolean)

/**
 * The layout rule (s-fd mock.html's flow() and pairs()): dates fill lines left to right, in order, a column a title. Pairs
 * split anywhere. Otherwise a date that doesn't fit the rest of a line splits when 2 or more stay on each side, else moves down whole.
 */
internal fun pack(counts: List<Int>, tier: Tier, prefix: List<Span> = emptyList()): List<Span> {
    val out = ArrayList<Span>()
    var line = 0
    var used = 0
    counts.forEachIndexed { d, n ->
        var left = n
        var from = 0
        while (left > 0) {
            // An append can extend the final date. Preserve its existing breaks even if the 2+2 rule would now move a poster.
            val prior = prefix.getOrNull(out.size)
            if (tier.pairs || prior != null) {
                if (used == tier.cols || used > 0 && prior?.col == 0) { line++; used = 0 }
                val k = minOf(left, tier.cols - used, if (prior?.more == true) prior.count else left)
                out += Span(d, from, k, line, used, k < left)
                used += k; from += k; left -= k
                continue
            }
            val room = tier.cols - used
            if (left <= room) { out += Span(d, from, left, line, used, false); used += left; break }
            val take = minOf(room, left - 2)
            if (take >= 2) { out += Span(d, from, take, line, used, true); from += take; left -= take }
            line++
            used = 0
        }
    }
    return out
}

/**
 * [pack], the dates from [split] on starting a line of their own: Upcoming's week before (read on Up from the top) sits on lines
 * above the dates read first, which keep their lines exactly as before.
 */
internal fun pack(counts: List<Int>, tier: Tier, split: Int, prefix: List<Span> = emptyList()): List<Span> {
    if (split <= 0 || split >= counts.size) return pack(counts, tier, prefix)
    val above = pack(counts.subList(0, split), tier)
    val lines = above.last().line + 1
    return above + pack(counts.subList(split, counts.size), tier, prefix).map { it.copy(date = it.date + split, line = it.line + lines) }
}

/** Which layout the titles get (mock.html's layout()): TV's text beside up to 6 shows; else large if all fit two large lines. */
internal fun tierFor(counts: List<Int>, tv: Boolean): Tier {
    val total = counts.sum()
    if (tv && total <= 6) return if (total <= 4) Tier.LARGE_PAIRS else Tier.PAIRS
    return if ((pack(counts, Tier.LARGE).lastOrNull()?.line ?: 0) <= 1) Tier.LARGE else Tier.NORMAL
}

/** The Calendar's Inter cuts by variation settings, kept for the process (main thread only). */
internal val interCuts = HashMap<String, android.graphics.Typeface>()

/**
 * Upcoming (calr2 addendum 4): a mode's page holds every date read, [since] to [reach]; [reading] is the week its next pages
 * come from; [past]: the week before was read (Up from the top, once), [rest] its own pages still unread (a page's cursor);
 * [refused]: the last read of the week before failed (kept apart from the forward pages' own failure, [ReleasePage.failed]).
 */
internal data class Reach(val since: LocalDate, val reach: LocalDate, val reading: ReleaseWindow, val past: Boolean = false,
                          val rest: Any? = null, val refused: Boolean = false) {
    /** Whether [extra] is the week before (or the rest of it): the next week always starts after [reach]. */
    fun earlier(extra: ReleaseWindow) = extra.first <= since

    /** The reach once [extra]'s week is read: the week before ([past], [rest] its pages left), or the next (read on from then). */
    fun further(extra: ReleaseWindow, rest: Any? = null): Reach =
        if (earlier(extra)) copy(since = extra.first, past = true, rest = rest, refused = false) else copy(reach = extra.last, reading = extra)

    /** The week Up from the top reads: the 7 days before [since]; once read, the rest of its pages; then none. */
    val before get() = if (!past) ReleaseWindow(since.minusDays(7)) else if (rest != null) ReleaseWindow(since) else null

    /** The week read next: the day after [reach], none past a year from [today]. */
    fun after(today: LocalDate) = if (reach >= today.plusYears(1)) null else ReleaseWindow(reach.plusDays(1))

    /** The dates shown: those with a title, in the reach, each once, in order. */
    fun shown(dates: Collection<LocalDate>) = dates.filter { it in since..reach }.distinct().sorted()
}

/** The first line on screen, moved by whole lines only as far as needed to show [line] of [shown] lines. */
internal fun firstLine(line: Int, first: Int, shown: Int) = if (line < first) line else if (line >= first + shown) line - shown + 1 else first

private const val FACTS_WAIT_MS = 300L
private const val MENU = 0xFF1E1A16.toInt() // the .23 menu brown: the panel, and the page's glow
private const val VIEW = 488f // the agenda's height, dp: lines shown whole only
private const val HEAD = 28 // a line's date head, over its posters, dp
private const val CAST = 5 // cast A's faces

/** Calendar may sit below Home (its tab bar, Search): every way back reuses that page. */
internal fun Screen.calendarIntent(): Intent =
    Intent(this, ReleasesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)

/**
 * The Calendar's mode per profile while the app runs (owner, 2026-12-18): a tab change makes the page again and keeps TV.
 * Kept with its app, which is one per process on a TV; Robolectric makes a new one per test, so tests start on Movies.
 */
private var calendarMode: Triple<android.content.Context, String, Boolean>? = null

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
    private var entering = false // opened from a Home tile: the remote stays where it is (Filters) through the first results
    // Upcoming (calr2 addendum 4): a week window that never ends, its dates read so far in [Reach].
    private var movieReach: Reach? = null
    private var tvReach: Reach? = null
    private val initialReach get() = Reach(dates.first, if (tv && !tvFilters.watching) dates.premiereEnd else dates.last, dates)
    private var reached: Reach
        get() = (if (tv) tvReach else movieReach) ?: initialReach
        set(value) { if (tv) tvReach = value else movieReach = value }
    private var previousReach: Reach? = null // the week's reach when a single date was chosen: Back reads none of it again
    private var waiting = false // Upcoming: the remote went past the end while the next batch reads ("Loading" on the status line)
    private var upFrom: Any? = null // the title Up asked for the week before from: once it's in, the remote goes up from it
    // TV mode (the Movies | TV switch): Movies on a profile's first entry, then as last left ([calendarMode]). Each mode
    // keeps its page as read (for which window and filters, [moviesRead] and [tvRead]), so switching back shows it again
    // without reading it.
    private var tv = false
    private var tvFiltersRead: TvFilters? = null
    private var tvFilters: TvFilters // read on the first TV use: on a Movies entry, never on Calendar's first frame
        get() = tvFiltersRead ?: TvFilters.read(this).also { tvFiltersRead = it }
        set(value) { tvFiltersRead = value }
    private var tvPage = TvPage()
    private var shows = emptyList<CalShow>()
    private var show: CalShow? = null
    private var moviesRead: Pair<ReleaseWindow, ReleaseFilters>? = null
    private var tvRead: Pair<ReleaseWindow, TvFilters>? = null
    private var tvMerge = false // the TV read under way adds to the page shown ([tvRead] still holds for it)
    private var moviesMerge = false // the same for Movies ([moviesRead])
    private var tvStopped = false // the page's reading on stopped at the bar ([toBar]): Down goes on with it
    private var tvProgress: List<ShowProgress>? = null // the profile's watch points (in order) the TV page was read with; null: no history
    private var tvKnown = HashMap<Any, Any>() // the page's shows as worked out so far ([calShows]): each batch adds only its new ones
    private var tvFresh = 0L // Refresh pressed then: the TV page and its later batches read TMDB again ([TvReleases.since])
    // As [previousPage], for TV: the week shown (later pages too) with its filters and the watch points it was read with.
    private var previousTv: Triple<TvFilters, Pair<TvPage, List<CalShow>>, List<ShowProgress>?>? = null
    private var later = false // the empty-week pill reads on (Later Results) rather than offering All Upcoming TV
    private val current: Any? get() = if (tv) show else selected
    // A date shown and its titles in order.
    private class Day(val date: LocalDate, val items: List<Any>)
    // A date head ([head]): the lead-in, the day number, weekday over month, and the rule over its posters; per date and part.
    private class Head(val view: LinearLayout, val key: Pair<LocalDate, Int>)
    private var days = emptyList<Day>()
    private var tier = Tier.NORMAL
    private var spans = emptyList<Span>() // the layout ([pack])
    private var order = emptyList<Any>() // every title in reading order ([place])
    private var index = HashMap<Any?, Int>() // a title's place in [order], by its key
    private var lineOf = IntArray(0) // each title's line, column and date (in [days])
    private var colOf = IntArray(0)
    private var dateOf = IntArray(0)
    // Views only for the lines within a screen of the ones shown ([reveal]): far off, none (Upcoming has no end).
    private var cards = arrayOfNulls<MediaCardView>(0)
    private var entries = arrayOfNulls<View>(0) // TV: each poster's words
    private var heads = arrayOfNulls<Head>(0) // a span's head
    private var partOf = IntArray(0) // a span's part of its date (0: its first line), and a date's first span
    private var firstSpan = IntArray(0)
    private var made: IntRange? = null // the lines [reveal] last made views for; null: any ([place] kept some)
    private var at = -1 // the selected title in [order]
    private var goal = Float.NaN // Up and Down's column, kept until Left or Right
    private var top = 0 // the agenda's first line on screen
    private var lit = -1 // the selected title's date (in [days]), warm
    private lateinit var cast: FrameLayout // cast A: five faces and names under the plot
    private var castShown = false
    private var nameProbe: TextView? = null // a name as styled, never shown: measures the shared size ([faces])
    /** Cast A's photos as 40 dp circles, painted once as they're decoded ([FaceView.circle]); kept apart from other copies. */
    private val faceLook by lazy { Images.Look("calendar-face") { FaceView.circle(it, px(40)) } }
    private var castKey: Any? = null // the title the faces are for, shown or on their way ([rested])
    private var lowered = 0f // the page's drop while the top bar has the remote ([headers]), px

    private lateinit var art: ImageView
    private lateinit var switch: FrameLayout
    private lateinit var blur: TextView // Blur Spoilers, TV only: the profile's Blur Episode Thumbnails
    private var hiddenStory: android.graphics.drawable.Drawable? = null
    private lateinit var moviesTab: TextView
    private lateinit var tvTab: TextView
    private lateinit var range: TextView // the status line over the pills: what's wrong with the results, if anything
    private lateinit var name: TextView
    private lateinit var facts: TextView
    private lateinit var network: TextView
    private lateinit var plot: TextView
    private lateinit var week: TextView
    private lateinit var filter: TextView
    private var period = ""
    private lateinit var agenda: FrameLayout
    private lateinit var blank: LinearLayout // TV's empty week: its title, words and All Upcoming TV
    private lateinit var blankTitle: TextView
    private lateinit var blankText: TextView
    private lateinit var action: TextView
    private var blurOn = false // the profile's Blur Episode Thumbnails, read on entry, on the way back and when flipped here
    private val actionFocused get() = ::action.isInitialized && action.isFocused
    private val actionShown get() = ::action.isInitialized && action.isShown
    private val rtl get() = resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val scale get() = resources.displayMetrics.widthPixels / 960f
    private fun px(value: Int) = Math.round(value * scale)
    private fun px(value: Float) = Math.round(value * scale)
    // The Calendar tab (owner note 4): Home's top bar over the page while it has the remote, the page lowered under it.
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
        art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(HomeStyle.PLACEHOLDER, 8)
            clipToOutline = true
        }.at(48f, 24f, 320f, 180f)
        name = line(24f, true).apply { letterSpacing = -1.4f / 48; cut(700) }.at(48f, 220f, 320f, 30f)
        // B's boxes, nudged to where the browser draws their words. TV: the episode, then its network 12 after it.
        val factsRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(48f, 257f, 320f, 16.25f)
        facts = line(13f, color = HomeStyle.PLOT).apply { cut(500) }
        factsRow.addView(facts, LinearLayout.LayoutParams(-2, -1))
        network = line(13f, color = TEXT_2).apply { cut(500); visibility = View.GONE }
        factsRow.addView(network, LinearLayout.LayoutParams(-2, -1).apply { marginStart = px(12) })
        plot = line(14f, color = HomeStyle.PLOT).apply {
            gravity = Gravity.TOP
            maxLines = 3 // cast A: the fourth line is the faces'
            leading(20.44f)
            cut(450)
        }.at(48f, 286.25f, 320f, 61.32f)
        // Cast A: up to five faces (40, every 64) with the name under each in two lines, made once and never focusable;
        // empty until the remote rests on a title ([moreFacts]). A status line takes the slot while it shows.
        cast = FrameLayout(this).at(48f, 356f, 320f, 71.5f)
        repeat(CAST) { i ->
            val face = FrameLayout(this).apply {
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x33F3D9B1) }
                visibility = View.INVISIBLE
            }.at(i * 64f, 0f, 40f, 40f, cast)
            face.addView(line(13f, color = TUNGSTEN).apply { gravity = Gravity.CENTER; cut(600) }, FrameLayout.LayoutParams(-1, -1))
            // The photo comes already cut to its circle ([faceLook]), drawn as it is: no clip, no scaling.
            face.addView(ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER }, FrameLayout.LayoutParams(-1, -1))
            line(11f, color = HomeStyle.PLOT).apply {
                gravity = Gravity.TOP or Gravity.START
                maxLines = 2
                leading(13.75f)
                cut(500)
                visibility = View.INVISIBLE
            }.at(i * 64f, 44f, 52f, 27.5f, cast)
        }
        // What's wrong with the results, if anything, just over the pills: its two lines end at their top.
        range = line(13f, color = TEXT_2).apply { maxLines = 2; gravity = Gravity.BOTTOM or Gravity.START; leading(16.25f); cut(500) }
            .at(48f, 399f, 320f, 32.5f)
        // The pills two by two, 8 apart (owner, 2026-12-17): Movies | TV and Filters over Blur Spoilers (TV only) and the
        // Dates menu, which takes Blur Spoilers' place on Movies. Each line to 8 short of the agenda: Large text grows into
        // the gap; Filters and the Dates menu give way ([pills]).
        fun row(y: Float) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }.at(48f, y, 344f, 28f)
        val topLine = row(440f)
        val bottomLine = row(476f)
        // Design B's pills: as wide as their words, 8 apart, 12 in, words 8 from their icons.
        fun control(into: LinearLayout, click: () -> Unit, hold: () -> Unit) = line(13f).apply {
            typeface = semiBoldFace
            cut(600)
            isFocusable = true
            noHighlight()
            gravity = Gravity.CENTER
            compoundDrawablePadding = px(8)
            background = HomeStyle.pill(0x12FFFFFF)
            setPadding(px(12), 0, px(12), 0)
            setOnFocusChangeListener { _, _ -> pills() }
            setOnClickListener { click() }
            onCardHold(action = hold)
            into.addView(this, LinearLayout.LayoutParams(-2, px(28)).apply {
                if (into.childCount != 0) marginStart = px(8)
            })
        }
        // The Movies | TV switch, Filters' left (calr2 addendum 3), one focus stop as Search's: the mode a lit segment.
        switch = FrameLayout(this).apply {
            isFocusable = true
            noHighlight()
            background = HomeStyle.pill(0x12FFFFFF)
            setOnFocusChangeListener { _, _ -> styleSwitch() }
            setOnClickListener { down() }
        }
        topLine.addView(switch, LinearLayout.LayoutParams(px(128), px(28)))
        filter = control(topLine, ::filtersMenu, ::filtersMenu)
        // To 8 short of the agenda: a long Filters ("Filters  Theatrical", other languages) ends in "…" instead.
        filter.maxWidth = px(344) - px(8) - px(128)
        week = control(bottomLine, ::datesMenu, ::datesMenu) // Upcoming: no week stepping; OK opens the Dates menu
        // Blur Spoilers under the switch, 8 before the Dates menu (TV only; gone on Movies): as wide as its words, to 208, Settings'
        // switch at its end.
        blur = line(13f, color = TEXT_2).apply {
            setText(R.string.cal_blur_spoilers)
            cut(500)
            isFocusable = true
            noHighlight()
            background = HomeStyle.pill(0x12FFFFFF)
            setPadding(px(12), 0, px(6), 0)
            compoundDrawablePadding = px(8)
            maxWidth = px(208) // a long word ends in "…"
            setOnFocusChangeListener { _, _ -> styleBlur() }
            setOnClickListener { flipBlur() }
            onCardHold { flipBlur() }
        }
        bottomLine.addView(blur, 0, LinearLayout.LayoutParams(-2, px(28)).apply { marginEnd = px(8) })
        blurOn = Settings.blurThumbnails(this)
        styleBlur()
        fun segment(words: Int, x: Float, w: Float) = line(13f).apply {
            setText(words); gravity = Gravity.CENTER; background = HomeStyle.pill(0); cut(600)
        }.at(x, 2f, w, 24f, switch)
        moviesTab = segment(R.string.tab_movies, 2f, 76f)
        tvTab = segment(R.string.cal_tv, 78f, 48f)
        tv = calendarMode?.takeIf { it.first === applicationContext && it.second == profile }?.third == true
        if (tv) dates = windowFor(tvFilters.month) // read on the first resume, as one stopped by leaving
        modeLook()
        agenda = FrameLayout(this).apply { clipChildren = false }.at(400f, 24f, 512f, VIEW)
        tab = intent.getBooleanExtra("tab", false)
        if (tab) attachBar(root)
        setContentView(root)
        if (!tab) { filter.requestFocus(); entering = true } else if (::calendarName.isInitialized) calendarName.requestFocus() // else hidden: going
        headers()
    }

    /** TV's empty week ([blank]): the title, two lines of plot and the All Upcoming TV pill, 12 and 24 apart; made when first shown. */
    private fun blankViews() {
        if (::blankTitle.isInitialized) return
        blank = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE }
        (agenda.parent as FrameLayout).addView(blank, FrameLayout.LayoutParams(px(480), px(160), Gravity.START).apply {
            marginStart = px(240); topMargin = px(176)
        })
        blankTitle = line(24f, true).apply { gravity = Gravity.CENTER; letterSpacing = -1.4f / 48; cut(700) }
        blank.addView(blankTitle, LinearLayout.LayoutParams(-1, px(30)))
        blankText = line(14f, color = HomeStyle.PLOT).apply { gravity = Gravity.CENTER_HORIZONTAL; maxLines = 2; leading(20.44f); cut(450) }
        blank.addView(blankText, LinearLayout.LayoutParams(px(344), px(40.875f)).apply { topMargin = px(12) }) // two of plot's lines
        action = line(13f).apply {
            setText(R.string.cal_all_tv)
            isFocusable = true
            noHighlight()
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

    /** The page draws its own focus (the poster ring, white pills and switch): no Android highlight over it. */
    private fun View.noHighlight() {
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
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
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, _ -> if (center?.open != true) headers() } // the bar stays under the center
    }

    /**
     * The Calendar tab: Home's bar while it has the remote, the art, its words and the rows 48 lower under it,
     * the status and cast hidden; back at once when it goes. The pills stay.
     */
    private fun headers() {
        val inBar = inBar()
        if (tab) bar.visibility = if (inBar) View.VISIBLE else View.INVISIBLE
        range.visibility = if (inBar) View.INVISIBLE else View.VISIBLE
        lowered = if (inBar) px(48).toFloat() else 0f
        art.translationY = lowered
        name.translationY = lowered
        (facts.parent as View).translationY = lowered
        plot.translationY = lowered
        agenda.translationY = lowered - px(top * tier.pitch)
        castSlot()
    }

    /** Cast A's slot: hidden while the top bar has the remote (the page is lower) or a status line takes it. */
    private fun castSlot() {
        if (::cast.isInitialized) cast.visibility = if (inBar() || range.text.isNotEmpty()) View.INVISIBLE else View.VISIBLE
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

    /** Down or OK on the bar, OK on the switch, Right from Filters: the poster selected, else TV's empty-week pill, else Filters. */
    private fun down() {
        if (at >= 0) focus(at) else (if (actionShown) action else filter).requestFocus()
        if (!tvStopped) return readOn()
        tvStopped = false // what the bar stopped goes on
        if (tv && !loading && !tvPage.failed && tvRead == tvKey()) {
            if (tvPage.more) load(merge = true, keepWeek = true)
            else if (actionShown && later) ahead(press = true)
        }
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
        barBadges = BarBadges(bar, nav)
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
        bell = Bell(this, bar, gear) { main.post { styleBar() } } // as the gear's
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
            val name = barBadges.name(id, words).apply {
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
        if (!intent.hasExtra("tab")) return // no tab extra: the pill, film and week kept as they are
        setIntent(intent)
        tab = intent.getBooleanExtra("tab", false)
        if (tab) {
            if (!::bar.isInitialized) attachBar(agenda.parent as FrameLayout) // originally opened from a tile
            if (::calendarName.isInitialized) toBar()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) settled = true else refocus = false // any dialog: an earlier pick's refocus never reaches behind it
    }

    /** A poster may take the remote: not while a dialog is over the page, unless a reload or a pick asked for it. */
    private fun mayFocus() = (!settled || hasWindowFocus() || refocus).also { refocus = false }

    /** A show's bell: followed by this profile (Notify Me on its hold menu). */
    private fun followed(s: CalShow) = (notifyStore?.takeIf { it.current() } ?: NotifyMe.store(this).also { notifyStore = it })
        .list?.showAlert(s.episode.show, "tmdb:${s.episode.tmdb}")?.muted == false // the profile's store kept: no profile read per poster

    override fun notifyChanged() {
        if (::barBadges.isInitialized) barBadges.refresh() // the bell's count
        for (card in cards) {
            if (card == null) continue
            val item = card.payload
            card.showBellBadge(if (item is CalShow) followed(item) else bell(item as ReleaseMovie))
        }
    }

    override fun onPause() {
        pendingTab?.let(main::removeCallbacks) // a name rested on, then the page left: nothing opens behind
        pendingTab = null
        ++generation
        main.removeCallbacks(moreFacts) // left within its wait: no details asked for
        if (!castShown) castKey = null // (asked again on the way back)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!::profile.isInitialized || profile != Profiles.active(this)?.id) return finish()
        if (tab && ::nav.isInitialized && !updateBarTabs()) return // Settings › Tabs hid Calendar meanwhile
        if (searchOut) { searchOut = false; if (tab) toBar() }
        previousPage = null // (previousTv: kept while its watch points still hold, checked on Back)
        notifyChanged()
        if (castKey == null && currentCard()?.isFocused == true) rested() // left within its wait: the faces asked for again
        if (::blur.isInitialized) { blurOn = Settings.blurThumbnails(this); styleBlur(); if (tv) show?.let(::story) } // Settings may have flipped it
        if (NotifyMe.tracking) NotifyChecks.start(this)
        val now = LocalDate.now()
        if (today != now) {
            today = now
            previousTv = null // a single date's week kept from yesterday: its dates have moved
            val keep = maxOf(today, current?.let(::dayOf) ?: dates.first)
            val anchor = if (dates.month && (keep.month != today.month || keep.year != today.year)) today else keep
            dates = if (endless) ReleaseWindow(today) // Upcoming starts today again
            else ReleaseWindow(today.plusWeeks((anchor.toEpochDay() - today.toEpochDay()) / 7), dates.month,
                dates.day?.takeIf { it >= today })
            load()
        } else if (tv) when {
            // The page shown, stopped reading on by leaving: read on, unless what's been watched changed meanwhile.
            loading && tvMerge && tvRead == tvKey() -> { loading = false; recheck { load(merge = true, keepWeek = true) } }
            loading || tvRead != tvKey() -> load() // one stopped by leaving
            else -> recheck()
        } else if (loading && endless && order.isNotEmpty() && !filters.watchlists) {
            // Upcoming's read on (or the week before) stopped by leaving: on from the weeks shown, the selection kept.
            loading = false
            moviesRead = dates to filters
            ahead(press = true)
        } else if (loading || page.next == 1 || filters.watchlists) {
            if (filters.watchlists) weekTotal = null // a watchlist edited meanwhile: counted again
            load(start = block)
        } else countAll(dates, filters) // one stopped by leaving (a title page, the player) goes on
    }

    /**
     * The page's read: from [start] (a results block) of the week, or a merge of its next pages under what's shown. Upcoming's
     * [extra] merges another week's: the next one ([ahead]), or the one before (Up from the top line, [past]).
     */
    private fun load(start: Int = 1, merge: Boolean = false, refresh: Boolean = false, keepWeek: Boolean = false,
                     old: Any? = current, kept: ReleasePage? = null, keptTv: Pair<TvPage, List<CalShow>>? = null,
                     extra: ReleaseWindow? = null, tvBatch: Int = 1) {
        // A fresh read starts at the week; the week kept from before a single date was chosen has the weeks it had read.
        // (A week moved on by midnight meanwhile starts at its new first date.)
        if (!merge && extra == null) reached = previousReach?.takeIf { kept != null || keptTv != null }
            ?.let { if (it.past) it else it.copy(since = maxOf(it.since, dates.first)) } ?: initialReach
        if (!merge && extra == null) { previousReach = null; waiting = false; upFrom = null; tvKnown = HashMap() }
        if (tv) return loadTv(merge || extra != null, keepWeek, old, refresh, keptTv, extra, tvBatch)
        val token = ++generation
        if (!merge && extra == null) moviesRead = null // a read on adds to the page shown: kept for a switch back
        moviesMerge = merge || extra != null
        val query = filters
        val reach = reached
        val window = extra ?: if (merge) reach.reading else dates
        if (refresh) weekTotal = null
        if (extra == null) block = start
        loading = true
        val before = page
        // Another week's pages start at its first (the week before's where its last read stopped), added to the movies shown.
        val rest = (reach.rest as? ReleasePage)?.takeIf { extra != null && reach.earlier(extra) }
        val prior = if (extra != null) page.copy(next = rest?.next ?: 1, last = rest?.last ?: 500, failed = false)
            else if (merge) page else ReleasePage(next = start)
        if (!merge && extra == null) {
            if (agenda.hasFocus()) { filter.requestFocus(); refocus = true }
            clearGrid()
            page = prior
            selected = null // nothing chosen while loading
            info(null)
            name.setText(R.string.player_loading)
        }
        header()
        periodWords()
        pills()
        background({ kept ?: Releases.load(this, window, query, prior, refresh) { token == generation } }) { result ->
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@background
            afterGrow(token, merge || extra != null) { landed(result, extra, before, prior, reach, merge, keepWeek, old, query) }
        }
    }

    /** [load]'s read in: the page, the reach, then the layout. */
    private fun landed(result: Result<ReleasePage>, extra: ReleaseWindow?, before: ReleasePage, prior: ReleasePage, reach: Reach,
                       merge: Boolean, keepWeek: Boolean, old: Any?, query: ReleaseFilters) {
        loading = false
        page = result.getOrElse { prior.copy(failed = true) }
        // Another week: refused, the page stays as it was (its own pages next), and that week is asked again; the failure is
        // kept by direction (the next week's on the page, the week before's on the reach). Read, the week before keeps its
        // pages left apart, never in place of the forward ones.
        if (extra != null) {
            val earlier = reach.earlier(extra)
            // The reach as it is now (never the copy taken when the read went out: an Up meanwhile may have asked again).
            if (page.failed) { if (earlier) { page = before; reached = reached.copy(refused = true) } else page = before.copy(failed = true) }
            else {
                reached = reached.further(extra, page.copy(movies = emptyList()).takeIf { earlier && it.more })
                if (earlier) page = page.copy(next = before.next, last = before.last, failed = before.failed)
            }
        }
        // A fresh read that failed is read again on the way back; a page read on keeps what it shows.
        moviesRead = (dates to query).takeUnless { page.failed && !merge && extra == null }
        render(if (merge || extra != null) selected else old, keepWeek, merge || extra != null)
        countAll(dates, query)
    }

    /**
     * A read that adds to the page shown waits for the poster the remote just came to to finish growing: its layout moves no
     * poster mid-grow. Once, for at most that grow's length: later moves never hold it longer. Superseded meanwhile ([token]):
     * never. Animations off: at once.
     */
    private fun afterGrow(token: Int, merged: Boolean, then: () -> Unit) {
        if (!merged || !animationsOn() ||
            currentCard()?.let { it.isFocused && it.scaleX < 1.05f } != true) return then()
        main.postDelayed({ if (token == generation && !isFinishing) then() }, FOCUS_MS)
    }

    /** Upcoming: a week window with no end, read on before the remote gets there (a single date or This Month: fixed). */
    private val endless get() = dates.day == null && !dates.month

    /**
     * Upcoming, the remote within 2 lines of the last: the week's next pages, else the next week, up to a year from today.
     * Already reading: nothing (the read under way lands first).
     */
    private fun ahead(press: Boolean = false) {
        if (loading || !endless || !press && order.isEmpty() && !complete) return
        val (more, failed) = if (tv) tvPage.more to tvPage.failed else page.more to page.failed
        if (failed && !press) return // a read refused: again only when asked (Down or Right past the end)
        if (more) return load(block, merge = true, keepWeek = true)
        reached.after(today)?.let { load(keepWeek = true, extra = it) }
    }

    /**
     * Upcoming, Up from the top line: the 7 days before it (then the rest of their pages); the remote goes up into them when
     * they're in. Pressed while a read is out, it waits for it, as long as the remote stays on that poster.
     */
    private fun past(): Boolean {
        val week = reached.before
        if (!endless || week == null) return false
        upFrom = order.getOrNull(at)?.let(::keyOf)
        if (reached.refused) reached = reached.copy(refused = false) // asked again
        if (!loading) load(keepWeek = true, extra = week) // reading: kept for when that read lands ([render])
        return true
    }

    private fun periodWords() {
        val window = dates
        period = when {
            window.day != null -> window.day.releaseDate("MMMd")
            window.month -> getString(R.string.cal_month)
            window.start == today -> getString(R.string.notify_upcoming)
            else -> window.start.releaseDate("MMMd")
        }
    }

    private fun tvKey() = dates to tvFilters

    /**
     * TV mode's read: the profile's watching shows (Shows I'm Watching) or TMDB's popular airing TV (All Upcoming TV, its
     * premieres), a few batches of [TvReleases] at a time; Down past the last date or Later Results reads on ([more]).
     */
    private fun loadTv(merge: Boolean, keepWeek: Boolean, old: Any?, refresh: Boolean, kept: Pair<TvPage, List<CalShow>>?,
                       extra: ReleaseWindow?, batch: Int) {
        val token = ++generation
        val query = tvFilters
        val reach = reached
        val window = extra ?: if (merge) reach.reading else dates
        val key = tvKey()
        loading = true
        tvMerge = merge
        tvStopped = false
        if (!merge) { tvRead = null; tvFresh = if (refresh) System.currentTimeMillis() else 0L }
        val since = tvFresh
        val paged = tvPage
        val allUpcoming = dates.day == null && !query.watching
        val chronological = allUpcoming && (extra == null || !reach.earlier(extra))
        // Another week from its first (the week before's from where its last read stopped).
        val rest = (reach.rest as? TvPage)?.takeIf { extra != null && reach.earlier(extra) }
        val prior = if (extra != null) TvPage(tvPage.episodes, rest?.next ?: 1, rest?.offset ?: 0, rest?.last ?: 500)
            else if (merge) tvPage else TvPage()
        val known = HashMap(tvKnown) // this read's own copy, kept if it lands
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
                val reader = TvReleases(if (allUpcoming) query.genre else 0) { token == generation }.apply { this.since = since }
                var next = prior
                var reads = 0
                var found: List<CalShow>? = null
                // A bounded batch: Shows I'm Watching three (twelve shows, the rest read on under them); All Upcoming TV
                // until six more matches (genre applied), at most five reads of up to four shows, including empty dates.
                do {
                    next = if (chronological) reader.upcoming(window, next)
                        else reader.load(window, if (query.watching) library else null, next)
                    found = if (query.watching || token != generation) null else calShows(next.episodes, watching.orEmpty(), true, query.genre, known)
                } while (++reads < (if (query.watching) 3 else 5) && next.more && !next.failed && token == generation &&
                    (found?.size ?: 0) < before + 6)
                check(token == generation) // superseded: nothing more read for it
                Triple(next, found ?: calShows(next.episodes, watching.orEmpty(), !query.watching, query.genre, known), watching)
            }
        }) { result -> afterGrow(token, merge) {
            if (token != generation || isFinishing || profile != Profiles.active(this)?.id) return@afterGrow
            loading = false
            val earlier = extra != null && reach.earlier(extra)
            // Another week refused: the page stays as it was (its own batches next), and that week is asked again; the failure
            // kept by direction (the next week's on the page, the week before's on the reach).
            var back = false // the week before refused
            fun refused() { if (earlier) { tvPage = paged; reached = reached.copy(refused = true); back = true } else tvPage = paged.copy(failed = true) }
            result.fold({ (page, found, progress) ->
                if (extra != null && page.failed) return@fold refused()
                tvPage = page
                tvProgress = progress
                tvKnown = known
                // A show already on screen keeps its entry: kept posters and the selection stay the very same objects.
                val on = if (merge) shows.associateBy { it.key } else emptyMap()
                shows = found.map { on[it.key] ?: it }
            }, { if (extra != null) refused() else tvPage = prior.copy(failed = true) })
            // The week before keeps its batches left apart, never in place of the forward ones.
            if (extra != null && !tvPage.failed && !back) {
                reached = reached.further(extra, tvPage.copy(episodes = emptyList()).takeIf { earlier && it.more }) // as it is now (see [landed])
                if (earlier) tvPage = paged.copy(episodes = tvPage.episodes)
            }
            if (!tvPage.failed) tvRead = key
            render(if (merge) show else old, keepWeek, merge, batch)
            readOn()
        } }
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
            if (result.getOrNull() ?: had == had) same() else load() // read again from the start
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
     * open Filters panel shows the count as it lands.
     */
    private fun countAll(window: ReleaseWindow, query: ReleaseFilters) {
        val asked = window to query
        if (loading || weekTotal?.first == asked) return // loading: render went on to the next block, which counts then
        // The page as read so far, when it's the week's alone (never Upcoming's other weeks with it); else from its page 1.
        val own = block == 1 && alone
        if (own) {
            page.weekCount?.let { weekTotal = asked to it; counted(); return }
            if (page.failed || page.staleHours != null) return
        }
        val from = if (own) page else ReleasePage()
        val token = generation
        background({ Releases.whole(this, window, query, from) { token == generation } }) { result ->
            if (token != generation) return@background
            result.getOrNull()?.weekCount?.let { weekTotal = asked to it; counted() }
        }
    }

    /** The week's every date read (block 1, TMDB has no more, nothing failed): only then can a date be said to be empty. */
    private val complete get() = if (tv) !tvPage.more && !tvPage.failed else block == 1 && !page.more && !page.failed && !page.partialLists

    private val known get() = if (!alone) page.weekCount?.takeUnless { page.partialLists || reached.rest != null } // Upcoming's weeks read, once all in
        else weekTotal?.takeIf { it.first == dates to filters && !page.partialLists }?.second // lists unread: no total

    /** The page holds the dates chosen only: not yet Upcoming's other weeks. */
    private val alone get() = !endless || !reached.past && reached.reach == dates.last

    /** The count landed: an open panel's Show 7 Movies. */
    private fun counted() {
        panelValues?.invoke()
    }

    /** What's wrong with the results, if anything ("Offline · 5 h old"), on a second line when it needs one. */
    private fun header() {
        val status = if (tv) listOfNotNull(getString(R.string.player_loading).takeIf { waiting },
            getString(R.string.cal_failed).takeIf { (tvPage.failed || reached.refused) && shows.isNotEmpty() })
        else listOfNotNull(getString(R.string.player_loading).takeIf { waiting },
            getString(R.string.cal_failed).takeIf { (page.failed || reached.refused) && page.movies.isNotEmpty() },
            getString(R.string.cal_incomplete).takeIf { page.partialLists },
            page.staleHours?.let { getString(R.string.cal_age, it) })
        range.text = status.joinToString(" · ")
        // Its two lines hold it all: a long status (offline, incomplete) is drawn narrower rather than cut.
        range.textScaleX = 1f
        if (status.isNotEmpty()) range.textScaleX = minOf(1f, px(320) * 2 * 0.9f / range.paint.measureText(range.text.toString()))
        castSlot()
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
        waiting = false
        upFrom = null
        // A page reading on stays (its read is asked again from it); one read fresh is read again.
        if (loading) { loading = false; if (!tv) { if (!moviesMerge) moviesRead = null } else if (!tvMerge) tvRead = null }
        main.removeCallbacks(moreFacts)
        tv = toTv
        calendarMode = Triple(applicationContext, profile, tv)
        modeLook()
        switch.announceForAccessibility(switch.contentDescription)
        dates = windowFor(if (tv) tvFilters.month else filters.month)
        if (if (tv) tvRead == tvKey() else moviesRead == dates to filters) {
            periodWords()
            pills()
            render(current, keepWeek = true)
            if (!tv) countAll(dates, filters)
            readOn()
        } else load(keepWeek = true)
    }

    /** The mode's look: the switch, Blur Spoilers (the Dates menu takes its place on Movies) and the facts' words. */
    private fun modeLook() {
        styleSwitch()
        blur.visibility = if (tv) View.VISIBLE else View.GONE
        facts.setTextColor(if (tv) HomeStyle.WHITE else HomeStyle.PLOT)
        facts.cut(if (tv) 600 else 500)
        facts.maxWidth = px(320)
        network.visibility = View.GONE
    }

    /** TV's empty week: [title] (and [words], the All Upcoming TV pill with [offer]) over the page. 0 hides it. */
    private fun blank(title: Int, words: Int = 0, offer: Boolean = false, readOn: Boolean = false) {
        if (title == 0) {
            if (!::blankTitle.isInitialized) return
            if (action.isFocused) filter.requestFocus() // never lost with the pill: the render that hid it moves it on
            blank.visibility = View.GONE
            return
        }
        blankViews()
        blankTitle.setText(title)
        blankText.text = if (words == 0) null else getString(words)
        blankText.visibility = if (words == 0) View.GONE else View.VISIBLE
        later = readOn
        action.setText(if (readOn) R.string.cal_later else R.string.cal_all_tv)
        action.visibility = if (offer || readOn) View.VISIBLE else View.GONE
        blank.visibility = View.VISIBLE
    }

    /** The empty week's pill: Later Results while more is unread, else All Upcoming TV for the same week. */
    private fun offered() = if (later) more() else applyTv(tvFilters.copy(watching = false))

    /** The Dates and Filters pills: the focused one white with black words and icons; the Dates' room after Blur Spoilers. */
    private fun pills() {
        fun tone(v: TextView, rest: Int) = if (v.isFocused) HomeStyle.BLACK else rest
        // Each pill its own fill (one shared drawable took the last pill's bounds), recoloured in place.
        fun fill(v: TextView, lit: Int) = (v.background as android.graphics.drawable.GradientDrawable).setColor(if (v.isFocused) lit else 0x12FFFFFF)
        fun wide(v: TextView) = v.compoundPaddingStart + v.compoundPaddingEnd + kotlin.math.ceil(v.paint.measureText(v.text.toString())).toInt()
        fun ends(v: TextView, color: Int) = v.setCompoundDrawablesRelative(null, null, chevron(true, color), null)
        week.text = period
        fill(week, HomeStyle.WHITE)
        week.setTextColor(tone(week, HomeStyle.WHITE))
        // A menu: a down arrow (design rule 8). Filters opens a panel and keeps its right arrow.
        week.setCompoundDrawablesRelative(null, null, getDrawable(R.drawable.ic_chevron_down)!!.mutate().apply {
            setBounds(0, 0, px(13), px(13)); setTint(week.currentTextColor)
        }, null)
        fill(filter, HomeStyle.WHITE)
        val soft = tone(filter, TEXT_2)
        // The default (home releases) shows no word (owner): "Filters ›", or "Filters Theatrical ›".
        if (!tv && filters.theatrical) {
            val words = SpannableStringBuilder().append(getString(R.string.ex_filters), ForegroundColorSpan(soft), 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) words.setSpan(android.text.style.TypefaceSpan(mediumFace), 0, words.length, 0)
            filter.text = words.append("  " + getString(R.string.cal_theatrical))
            filter.setTextColor(tone(filter, HomeStyle.WHITE))
            filter.cut(600)
        } else { // TV: "Shows I'm Watching ›" while that filter is on
            filter.text = getString(if (tv && tvFilters.watching) R.string.cal_watching else R.string.ex_filters)
            filter.setTextColor(soft)
            filter.cut(500)
        }
        ends(filter, soft)
        week.maxWidth = px(344) - if (tv) px(8) + minOf(wide(blur), px(208)) else 0 // to 8 short of the agenda: "…"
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

    /** A kept view moved, and laid out again, only if it isn't there already ([w]: its width too). */
    private fun View.moveTo(start: Int, top: Int, w: Int = layoutParams.width) {
        val p = layoutParams as FrameLayout.LayoutParams
        if (p.marginStart == start && p.topMargin == top && p.width == w) return
        p.marginStart = start
        p.topMargin = top
        p.width = w
        layoutParams = p
    }

    private fun clearGrid() {
        for (card in cards) card?.unload()
        agenda.removeAllViews()
        days = emptyList()
        spans = emptyList()
        order = emptyList()
        index = HashMap()
        lineOf = IntArray(0)
        cards = arrayOfNulls(0)
        entries = arrayOfNulls(0)
        heads = arrayOfNulls(0)
        at = -1
        lit = -1
        goal = Float.NaN // a new layout's columns
        blank(0)
        top = 0
        agenda.translationY = lowered
    }

    private fun keyOf(item: Any?): Any? = when (item) { is CalShow -> item.key; is ReleaseMovie -> item.key; else -> null }
    private fun dayOf(item: Any): LocalDate = if (item is CalShow) item.day else (item as ReleaseMovie).day

    private fun render(old: Any?, keepWeek: Boolean, merged: Boolean = false, tvBatch: Int = 0) {
        waiting = false
        // A merge asked from a poster (not a pick such as Later Results), the remote gone since to a pill or a dialog: it stays there.
        // The empty week's pill (Later Results), gone with what's now found: the remote goes on to the first of it.
        val fromPill = actionFocused
        if (fromPill) refocus = true
        val stay = merged && !agenda.hasFocus() && !refocus
        val keep = keepWeek && !fromPill
        val movies = page.movies
        val items: List<Any> = if (tv) shows else movies
        val byDay = items.groupBy(::dayOf)
        // Only dates with a title, never an empty one (owner, calr2 addendum 1); never a title outside the dates of the window.
        val reach = reached
        val shown = reach.shown(byDay.keys)
        // A merge keeps the layout and its poster size: a new size would make every poster again under the remote, a 160 ms
        // frame on the Shield. A fresh read picks it from the titles ([tierFor]).
        val next = if (merged && days.isNotEmpty()) tier else tierFor(shown.map { byDay.getValue(it).size }, tv)
        // A merge re-places the views it keeps ([place]), and holds the selected title's line where it is on screen.
        val kept = merged && days.isNotEmpty() && next == tier
        val held = if (!kept || at < 0) -1 else lineOf[at] - top
        val was = order.getOrNull(at)?.let(::keyOf)
        if (!kept) clearGrid()
        // No button above the dates (design B): a first snapshot with no match goes on to the next one by itself, once.
        // Upcoming: on through the week being read (never from the first week again) until a title or its end.
        if (!tv && movies.isEmpty() && page.more && !page.failed && page.staleHours == null && (endless || block == 1))
            return if (endless) load(block, merge = true, keepWeek = keepWeek, old = old) else load(page.next, keepWeek = keepWeek, old = old)
        // Even empty dates cost a discover read. Pause a genre search after eight batches across weeks.
        val allUpcoming = tv && dates.day == null && !tvFilters.watching
        val filteredAll = allUpcoming && tvFilters.genre != 0
        val limit = filteredAll && tvBatch >= 8
        if (tv && items.isEmpty() && tvPage.more && !tvPage.failed && !limit && (!merged || endless || allUpcoming)) {
            if (!inBar()) return load(merge = true, keepWeek = keepWeek, old = old, tvBatch = tvBatch + 1)
            tvStopped = true // at the bar: Nothing Found Yet, read on with Down
        }
        header()
        tier = next
        // Only forward All Upcoming TV has an append-only order. Up's separate week is packed above it.
        val prefix = when {
            !kept || !tv || dates.day != null || tvFilters.watching || tier.pairs -> emptyList()
            reach.past -> {
                val first = reach.since.plusDays(7)
                spans.dropWhile { days[it.date].date < first }
            }
            else -> spans
        }
        days = shown.map { Day(it, byDay.getValue(it)) }
        place(prefix)
        val from = (old?.let(::dayOf) ?: dates.first).toEpochDay()
        val nearest = index[keyOf(old)] ?: order.indices.minByOrNull { kotlin.math.abs(dayOf(order[it]).toEpochDay() - from) } ?: -1
        counted()
        if (held >= 0 && nearest >= 0) top = maxOf(0, lineOf[nearest] - held)
        // Upcoming with nothing read yet: on to the next week by itself, up to a year on.
        val onward = reach.after(today)?.takeIf { nearest < 0 && endless && !(if (tv) tvPage.failed || tvPage.more else page.failed || page.more) }
        if (onward != null && !limit) {
            if (!filteredAll || !inBar()) return load(keepWeek = keepWeek, old = old, extra = onward, tvBatch = tvBatch + 1)
            tvStopped = true
        }
        if (nearest < 0 && tv) {
            show = null
            info(null)
            // Nothing from the shows being watched: All Upcoming TV offered (and given the remote); else No Matches, Filters.
            // Later Results can continue within this week or start the next one.
            val partial = !tvPage.failed && (tvPage.more || onward != null)
            val offer = tvFilters.watching && tvFilters.genre == 0 && !tvPage.failed
            when {
                tvPage.failed -> blank(R.string.cal_failed)
                partial -> blank(R.string.cal_tv_partial, readOn = true)
                offer -> blank(R.string.cal_no_episodes, when {
                    dates.day != null -> R.string.cal_no_episodes_day
                    dates.month -> R.string.cal_no_episodes_month
                    else -> R.string.cal_no_episodes_year // Upcoming: read on to a year from today (owner, deviation 2)
                }, offer = true)
                else -> blank(R.string.cal_none)
            }
            if (!keep && !inBar() && mayFocus()) (if (offer || partial) action else filter).requestFocus()
        } else if (nearest < 0) {
            selected = null
            info(null)
            name.setText(when {
                page.failed -> R.string.cal_failed
                page.found || filters.genre != 0 || filters.popularAtHome -> R.string.cal_none
                else -> R.string.cal_empty
            })
            if (!keepWeek && !inBar() && mayFocus()) filter.requestFocus() // design B: nothing matches, Filters
        } else {
            // The entry check first: mayFocus() uses up refocus, which a pick before the first results set.
            // Only while the remote is still where it asked (moved on meanwhile: it stays where it went).
            val asked = upFrom != null && was == upFrom && keyOf(order[nearest]) == was && agenda.hasFocus()
            val up = asked && lineOf[nearest] > 0
            val refused = reached.refused // the week before refused (a forward failure never drops the Up)
            upFrom = null
            // Pressed while another read was out, or the week before has pages left: on with it first, for the same Up (before
            // any read ahead the selection would start).
            val week = reached.before?.takeIf { asked && !up && !refused }
            if (week != null) { load(keepWeek = true, extra = week); upFrom = was }
            if (keep || inBar() || stay || (entering && !refocus) || !mayFocus() || cards.getOrNull(nearest)?.isFocused == true) {
                reveal(lineOf[nearest]); select(nearest)
            } else focus(nearest)
            if (up) vertical(nearest, -1) // the week before is in: on up into it, as the Up that asked for it
            else if (asked && week == null && tab && !refused) toBar() // nothing in it: that Up goes on to the tab bar
        }
        refocus = false // used or not (the week pill kept the remote): never left for a later merge
        entering = false
    }

    /**
     * The dates laid out by [pack]. A merge re-places the views it keeps (posters and words by their title, heads by date and
     * part), never making them again; views for titles gone are let go. [reveal] makes the rest as their lines come near.
     */
    private fun place(prefix: List<Span>) {
        val oldCards = HashMap<Any?, Pair<MediaCardView, View?>>()
        for (i in cards.indices) cards[i]?.let { oldCards[keyOf(it.payload)] = it to entries[i] }
        val oldHeads = HashMap<Pair<LocalDate, Int>, Head>()
        heads.forEach { h -> h?.let { oldHeads[it.key] = it } }
        val reach = reached
        val split = if (!reach.past) 0 else days.indexOfFirst { it.date >= reach.since.plusDays(7) }.let { if (it < 0) days.size else it }
        spans = pack(days.map { it.items.size }, tier, split, prefix)
        val n = days.sumOf { it.items.size }
        val titles = ArrayList<Any>(n)
        index = HashMap(n * 2)
        lineOf = IntArray(n); colOf = IntArray(n); dateOf = IntArray(n)
        cards = arrayOfNulls(n); entries = arrayOfNulls(n); heads = arrayOfNulls(spans.size)
        partOf = IntArray(spans.size); firstSpan = IntArray(days.size)
        made = null
        val parts = IntArray(days.size)
        for ((k, s) in spans.withIndex()) {
            val d = days[s.date]
            partOf[k] = parts[s.date]++
            if (partOf[k] == 0) firstSpan[s.date] = k
            heads[k] = oldHeads.remove(d.date to partOf[k])?.also { placeHead(it, k) }
            for (j in 0 until s.count) {
                val i = titles.size
                val item = d.items[s.from + j]
                titles += item
                index[keyOf(item)] = i
                lineOf[i] = s.line; colOf[i] = s.col + j; dateOf[i] = s.date
                oldCards.remove(keyOf(item))?.let { (card, words) -> cards[i] = card; entries[i] = words; placeCard(i) }
            }
        }
        for ((card, words) in oldCards.values) { card.unload(); agenda.removeView(card); words?.let(agenda::removeView) }
        for (h in oldHeads.values) agenda.removeView(h.view)
        order = titles
        at = -1
        lit = -1
        for (h in heads) h?.let { style(it, false, it.key.second > 0) }
    }

    /** Title [i]'s poster (and TV's words) where the layout puts it. */
    private fun placeCard(i: Int) {
        val x = colOf[i] * tier.step
        val y = lineOf[i] * tier.pitch + HEAD
        cards[i]?.moveTo(px(x), px(y))
        entries[i]?.let { if (tier.pairs) it.moveTo(px(x + tier.cardW + 12), px(y)) else it.moveTo(px(x), px(y + tier.cardH + 4)) }
    }

    /** Span [k]'s head over its posters; a date that goes on runs off the screen's end. */
    private fun placeHead(h: Head, k: Int) {
        val s = spans[k]
        val x = s.col * tier.step
        val end = if (s.more) 960 - 400f else x + (s.count - 1) * tier.step + if (tier.pairs) 246 else tier.cardW
        h.view.moveTo(px(x - 24), px(s.line * tier.pitch), px(end - x + 24))
    }

    /** A date head: the lead-in (a date going on from the line above), "16", "Today" over "Dec", and the rule over its posters. */
    private fun head(day: LocalDate, part: Int): Head {
        val view = LinearLayout(this).apply { gravity = Gravity.TOP }
        view.addView(View(this).apply { background = ColorDrawable(HomeStyle.TRACK) },
            LinearLayout.LayoutParams(px(17), px(1f)).apply { topMargin = px(11); marginEnd = px(7) })
        // The words' boxes tall enough for their descenders, nudged to where the browser draws them.
        // The number grows with Large text while px() does not: its box and the head's grow with it, or its foot is cut.
        val tall = px(23 * maxOf(1f, resources.displayMetrics.density * resources.configuration.fontScale / scale))
        view.addView(line(23f).apply { text = day.releaseDate("d"); letterSpacing = -1.6f / 46; cut(750) },
            LinearLayout.LayoutParams(-2, tall).apply { topMargin = px(-2.5f) })
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(line(11.5f).apply { text = if (day == today) getString(R.string.lbx_today) else day.releaseDate("E"); cut(650) },
            LinearLayout.LayoutParams(-2, px(16)).apply { topMargin = px(-3.25f) })
        words.addView(line(10.5f).apply { text = day.releaseDate("MMM"); cut(500) },
            LinearLayout.LayoutParams(-2, px(15)).apply { topMargin = px(-3) })
        view.addView(words, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(5) })
        // The line: none for a stub of 8 dp or less (the mock draws none under 4 dp; Android's words end a little sooner).
        view.addView(object : View(this) { override fun draw(c: android.graphics.Canvas) { if (width > px(8)) super.draw(c) } }
            .apply { background = ColorDrawable(HomeStyle.TRACK) },
            LinearLayout.LayoutParams(0, px(1f), 1f).apply { topMargin = px(11); marginStart = px(8) })
        view.visibility = View.INVISIBLE
        agenda.addView(view, FrameLayout.LayoutParams(0, tall, Gravity.START))
        return Head(view, day to part)
    }

    /** A head's colours: the selected date's warm; a date's later line ([cont]) muted; otherwise white, its rule the track grey. */
    private fun style(h: Head, warm: Boolean, cont: Boolean) {
        val ink = if (warm) TUNGSTEN else if (cont) TEXT_2 else HomeStyle.WHITE
        val rule = if (warm) TUNGSTEN else HomeStyle.TRACK
        val v = h.view
        (v.getChildAt(0).background as ColorDrawable).color = rule
        v.getChildAt(0).visibility = if (cont) View.VISIBLE else View.INVISIBLE
        (v.getChildAt(1) as TextView).setTextColor(ink)
        val words = v.getChildAt(2) as LinearLayout
        (words.getChildAt(0) as TextView).setTextColor(ink)
        (words.getChildAt(1) as TextView).setTextColor(if (warm) TUNGSTEN else TEXT_2)
        (v.getChildAt(3).background as ColorDrawable).color = rule
    }

    /**
     * TV's words for a poster. Pairs: beside it, the show, "S2 E5  •  Apple TV", the episode's name (with "+2 More" for a day's
     * other episodes) and a premiere or finale, centred on the poster. Otherwise one line under it: All Upcoming TV's
     * premiere ("Series Premiere" warm, or "Season 5"); Shows I'm Watching's premiere or finale (warm), else "S2 E5".
     */
    private fun entry(s: CalShow): View {
        val e = s.episode
        val more = if (s.more > 0) getString(R.string.cal_more, s.more) else null
        if (!tier.pairs) return line(11f, color = TEXT_2).apply {
            cut(600)
            visibility = View.INVISIBLE
            val watching = tvFilters.watching
            when {
                !watching && e.season == 1 || watching && s.event != 0 -> { setText(if (watching) s.event else R.string.cal_series_premiere); setTextColor(TUNGSTEN) }
                !watching -> text = getString(R.string.season_number, e.season)
                else -> { // "+2 More" never cut
                    val room = px(tier.cardW + 10) - (more?.let { paint.measureText("  $it") } ?: 0f)
                    text = listOfNotNull(TextUtils.ellipsize(episodeCode(e.season, e.number), paint, room, TextUtils.TruncateAt.END), more).joinToString("  ")
                }
            }
            agenda.addView(this, FrameLayout.LayoutParams(px(tier.cardW + 10), px(13), Gravity.START))
        }
        val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; visibility = View.INVISIBLE }
        val wide = 246 - tier.cardW - 12
        fun add(v: TextView, h: Float) = stack.addView(v, LinearLayout.LayoutParams(-1, px(h)).apply { if (stack.childCount > 0) topMargin = px(6) })
        add(line(14.5f).apply { text = e.name; cut(600) }, 18f)
        add(line(13f, color = HomeStyle.PLOT).apply {
            text = listOfNotNull(episodeCode(e.season, e.number), s.network).joinToString(HomeStyle.SEP); cut(500)
        }, 16f)
        if (s.title != null || more != null) add(line(11f, color = TEXT_2).apply {
            cut(450)
            // The name gives way, never "+2 More".
            val room = px(wide) - (more?.let { paint.measureText("  $it") } ?: 0f)
            text = listOfNotNull(s.title?.let { TextUtils.ellipsize(it, paint, room, TextUtils.TruncateAt.END) }, more).joinToString("  ")
        }, 14f)
        if (s.event != 0) add(line(11f, color = TUNGSTEN).apply { setText(s.event); cut(600) }, 14f)
        agenda.addView(stack, FrameLayout.LayoutParams(px(wide), px(tier.cardH), Gravity.START))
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

    /** A poster at the layout's size, hidden until [reveal] shows its line; [place] puts it. */
    private fun poster(item: Any): MediaCardView {
        val s = item as? CalShow
        val movie = item as? ReleaseMovie
        return MediaCardView(this, s?.episode?.name ?: movie!!.meta.name, if (s != null) s.poster else movie!!.meta.poster,
            widthPx = px(tier.cardW), heightPx = px(tier.cardH), home = true, fadeIn = false, radius = 5f).apply {
            val card = this
            noHighlight()
            payload = item
            contentDescription = if (s != null) s.episode.name + ", " + airLabel(s) else movie!!.meta.name + ", " + releaseLabel(movie)
            visibility = View.INVISIBLE
            setOnFocusChanged {
                if (it) select(index[keyOf(card.payload)] ?: -1)
                else if (!castShown) { main.removeCallbacks(moreFacts); castKey = null } // left before its faces came: none asked
                grow(it, 1.05f).start()
            }
            if (s != null) {
                setOnClickListener { openEpisode(s) }
                // The page's watching membership, when it was read with the profile's history: the menu's row says Stop or Notify Me.
                onCardHold { holdMenu(seriesTitle(s), tmdb = "tmdb:${s.episode.tmdb}", watching = s.watching.takeIf { tvProgress != null }) }
                if (followed(s)) showBellBadge()
            } else {
                releaseActions(this, movie!!, ::listsEdited)
                if (bell(movie)) showBellBadge()
            }
            agenda.addView(this, FrameLayout.LayoutParams(widthPx, heightPx, Gravity.START))
        }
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

    /** Whole lines on screen: 3 of 74 × 111 posters, 2 large (TV's lines under the posters included). */
    private val shownLines get() = (VIEW.toInt() - HEAD - tier.cardH - (if (tv && !tier.pairs) 17 else 0)) / tier.pitch + 1

    /**
     * The agenda scrolled by whole lines only as far as [line] needs: what's on screen shown and loaded, the lines within a
     * screen of it made (hidden, their pictures let go), and the views of lines further off let go, so a long Upcoming stays flat.
     */
    private fun reveal(line: Int) {
        if (order.isEmpty()) return
        val shown = shownLines
        top = firstLine(line, top, shown)
        agenda.translationY = lowered - px(top * tier.pitch)
        val on = top until top + shown
        val near = top - shown until top + 2 * shown
        // Only the lines made last time and those near now ([order] and [spans] run line by line): a long Upcoming costs no more.
        val lines = made?.let { minOf(it.first, near.first)..maxOf(it.last, near.last) } ?: 0..Int.MAX_VALUE
        made = near
        var i = firstAt(order.size, lines.first) { lineOf[it] }
        while (i < order.size && lineOf[i] <= lines.last) {
            if (lineOf[i] !in near) {
                cards[i]?.let { it.unload(); agenda.removeView(it); cards[i] = null }
                entries[i]?.let { agenda.removeView(it); entries[i] = null }
                i++
                continue
            }
            val card = cards[i] ?: poster(order[i]).also {
                cards[i] = it
                if (tv) entries[i] = entry(order[i] as CalShow)
                placeCard(i)
            }
            val visible = lineOf[i] in on
            entries[i]?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
            if (visible) {
                if (card.visibility != View.VISIBLE) { card.visibility = View.VISIBLE; card.load() }
            } else if (card.visibility == View.VISIBLE) {
                card.visibility = View.INVISIBLE
                card.unload()
            }
            i++
        }
        var k = firstAt(spans.size, lines.first) { spans[it].line }
        while (k < spans.size && spans[k].line <= lines.last) {
            val s = spans[k]
            val part = partOf[k]
            if (s.line !in near) heads[k]?.let { agenda.removeView(it.view); heads[k] = null }
            else (heads[k] ?: head(days[s.date].date, part).also { heads[k] = it; placeHead(it, k); style(it, s.date == lit, part > 0) })
                .view.visibility = if (s.line in on) View.VISIBLE else View.INVISIBLE
            k++
        }
    }

    /** The first of [n] (titles or spans, in line order) on [line] or after it. */
    private inline fun firstAt(n: Int, line: Int, lineAt: (Int) -> Int): Int {
        var lo = 0
        var hi = n
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (lineAt(mid) < line) lo = mid + 1 else hi = mid }
        return lo
    }

    private fun focus(i: Int) {
        // Shown and given the remote first: the poster left is hidden only then, so the remote never lands elsewhere meanwhile.
        cards[i]?.let { if (it.visibility != View.VISIBLE) { it.visibility = View.VISIBLE; it.load() }; it.requestFocus() }
        reveal(lineOf[i])
        cards[i]?.takeUnless { it.isFocused }?.requestFocus() // made by [reveal] just now
    }

    /** Up or Down ([dy]) from title [i]: the line above or below, its poster nearest the column (kept from the first Up or Down). */
    private fun vertical(i: Int, dy: Int) {
        val line = lineOf[i] + dy
        if (goal.isNaN()) goal = cx(i)
        var best = -1
        var j = firstAt(order.size, line) { lineOf[it] } // that line's titles only, never the whole year's
        while (j < order.size && lineOf[j] == line) { if (best < 0 || kotlin.math.abs(cx(j) - goal) < kotlin.math.abs(cx(best) - goal)) best = j; j++ }
        if (best >= 0) focus(best)
    }

    /** Poster [i]'s column centre, for Up and Down. */
    private fun cx(i: Int) = colOf[i] * tier.step + tier.cardW / 2f

    /** Date [d]'s heads warm, or not. */
    private fun warm(d: Int, on: Boolean) {
        var k = firstSpan[d]
        while (k < spans.size && spans[k].date == d) { heads[k]?.let { style(it, on, partOf[k] > 0) }; k++ }
    }

    private fun select(i: Int) {
        if (i < 0) return
        at = i
        val d = dateOf[i]
        if (lit != d) { if (lit >= 0) warm(lit, false); warm(d, true); lit = d }
        val item = order[i]
        if (item is CalShow) show = item else selected = item as ReleaseMovie
        info(item)
        // Upcoming: the next results read before the remote gets to the end.
        if (lineOf[i] >= lineOf.last() - 2) ahead()
    }

    private fun info(item: Any?) {
        // The same title again (back from a pill, a read landed under it): its faces stay, shown or on their way. Another: empty
        // until the remote rests on its poster ([rested]).
        if (item == null || keyOf(item) != castKey) {
            main.removeCallbacks(moreFacts)
            if (castShown) faces(emptyList())
            castKey = null
            if (item != null && currentCard()?.isFocused == true) rested()
        }
        if (tv) return episodeInfo(item as CalShow?)
        val movie = item as ReleaseMovie?
        val m = movie?.meta
        name.text = m?.name
        facts.text = movie?.facts
        plot.text = m?.description
        plot.background = null
        plot.contentDescription = null
        art.visibility = if (m?.background == null) View.INVISIBLE else View.VISIBLE
        Images.load(m?.background, art, px(320), wide = true)
    }

    /** TV's preview: the series art, the show, "S2 E5  •  Trojan's Horse" then its network. */
    private fun episodeInfo(s: CalShow?) {
        val e = s?.episode
        name.text = e?.name
        network.text = s?.network
        network.visibility = if (s?.network == null) View.GONE else View.VISIBLE
        // The network's room kept first: the episode's name gives way.
        facts.maxWidth = px(320) - (s?.network?.let { kotlin.math.ceil(network.paint.measureText(it)).toInt() + px(12) } ?: 0)
        facts.text = e?.let { listOfNotNull(episodeCode(it.season, it.number), s.title).joinToString(HomeStyle.SEP) }
        story(s)
        art.visibility = if (s?.backdrop == null) View.INVISIBLE else View.VISIBLE
        Images.load(s?.backdrop, art, px(320), wide = true)
    }

    /**
     * TV's story; with Blur Spoilers on, two blank bars instead (the episode list's look), even for an episode already started.
     * None at all: "Episode details aren't available yet.", no bars.
     */
    private fun story(s: CalShow?) {
        val hide = s?.overview != null && blurOn
        plot.text = if (hide) null else s?.let { it.overview ?: getString(R.string.cal_no_details) }
        plot.background = if (!hide) null else hiddenStory ?: HomeStyle.hiddenStory(plot, px(320), GLASS_EDGE).also { hiddenStory = it }
        plot.contentDescription = if (hide) getString(R.string.story_hidden) else null
    }

    /** Blur Spoilers: Settings' switch as its end, the pill white with black words while it has the remote. */
    private fun styleBlur() {
        val on = blurOn
        val lit = blur.isFocused
        (blur.background as android.graphics.drawable.GradientDrawable).setColor(if (lit) HomeStyle.WHITE else 0x12FFFFFF)
        blur.setTextColor(if (lit) HomeStyle.BLACK else TEXT_2)
        blur.setCompoundDrawablesRelative(null, null, switchFace(on, onWhite = lit), null)
        blur.contentDescription = getString(R.string.cal_blur_spoilers) + ", " + getString(if (on) R.string.state_on else R.string.state_off)
    }

    /** OK on Blur Spoilers: the profile's setting flipped (the one Settings shows), the story hidden or shown at once. */
    private fun flipBlur() {
        blurOn = !blurOn
        getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean(Settings.profileKey(this, "blurThumbnails"), blurOn).apply()
        styleBlur()
        if (tv) story(show)
    }

    /**
     * Cast A's faces: up to five, each its photo (TMDB w185 at 40 dp), or its initials on the warm circle without one. The names
     * share one size, the largest at which every one is whole in its two lines (the title page's rule), but never under 18 px at
     * 1080p (whatever the text size): a name still too long there ends in "…" ([nameLines]).
     */
    private fun faces(people: List<CastMember>) {
        castShown = people.isNotEmpty()
        val probe = nameProbe ?: line(11f).apply { cut(500) }.also { nameProbe = it }
        val size = maxOf(probe.sharedNameSize(people.map { it.name }, px(52f), 2), px(9f).toFloat()) // fixed: Large text never raises it
        for (i in 0 until CAST) {
            val p = people.getOrNull(i)
            val face = cast.getChildAt(i * 2) as FrameLayout
            val who = cast.getChildAt(i * 2 + 1) as TextView
            face.visibility = if (p == null) View.INVISIBLE else View.VISIBLE
            who.visibility = face.visibility
            who.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
            who.text = p?.name?.let { nameLines(it, who.paint, px(52f).toFloat()) }
            val initials = face.getChildAt(0) as TextView
            initials.text = p?.initials
            initials.visibility = View.INVISIBLE // a plain circle while the photo loads: initials then a face flickered
            Images.load(p?.photo, face.getChildAt(1) as ImageView, px(40), look = faceLook, failed = { if (p != null) initials.visibility = View.VISIBLE })
        }
    }

    /**
     * A cast name in its two lines: whole words a line, broken only between words; a line that doesn't fit ends in "…", and so
     * does the second when words are left over (a name too long even at the smallest shared size).
     */
    private fun nameLines(name: String, paint: android.text.TextPaint, width: Float): String {
        val words = name.trim().split(Regex("\\s+"))
        var first = words[0]
        var n = 1
        while (n < words.size && paint.measureText("$first ${words[n]}") <= width) first += " " + words[n++]
        fun fit(line: String) = TextUtils.ellipsize(line, paint, width, TextUtils.TruncateAt.END).toString()
        return if (n == words.size) fit(first) else fit(first) + "\n" + fit(words.drop(n).joinToString(" "))
    }

    /**
     * Once the remote rests on a title: a film's length and US certificate, and its cast (the first 5 of the details' credits,
     * kept a day); a show's regular cast, as the title page reads it ([Tmdb.cast], kept on disk and in memory).
     */
    private val moreFacts = Runnable {
        // Published only while the title is still the one selected, its faces still asked for ([castKey]) and the page shown.
        if (tv) {
            val s = show ?: return@Runnable
            background({ Tmdb.cast(s.episode.show, "series").filter { !it.isDirector }.take(CAST) }) { result ->
                if (tv && show === s && castKey == s.key && resumedNow) faces(result.getOrNull().orEmpty())
            }
            return@Runnable
        }
        val movie = selected ?: return@Runnable
        if (movie.noted) return@Runnable faces(movie.cast.orEmpty())
        // The details read and taken apart (five actors, facts, IMDb id) and the dates worked out, all off the main thread.
        background({ Releases.details(movie, false).let { MovieDetails(it) to CinemaOnly.calendarDates(it) } }) { result ->
            val (details, dates) = result.getOrNull() ?: return@background
            if (tv || selected !== movie || castKey != movie.key || !resumedNow) return@background
            movie.withDetails(details)
            noted(movie, details.imdb, dates)
            faces(movie.cast.orEmpty())
        }
    }

    /** The remote on a title's poster: its faces after [FACTS_WAIT_MS] there; gone from it before then, none asked for. */
    private fun rested() {
        castKey = keyOf(current)
        main.postDelayed(moreFacts, FACTS_WAIT_MS)
    }

    /** [movie]'s details read while it's selected: its IMDb id and dates for Notify Me, its facts and its bell. */
    private fun noted(movie: ReleaseMovie, imdb: String?, dates: Pair<org.json.JSONObject, CinemaOnly.Slate>?) {
        movie.imdb = movie.imdb ?: imdb
        movie.noted = true
        CinemaOnly.noteDates(imdb, movie.meta.id.substringAfter(':').toInt(), dates)
        facts.text = movie.facts
        notifyChanged() // a bell saved by its IMDb id shows now that the id is known
    }

    private fun currentCard() = cards.getOrNull(at)

    /** The Dates menu's Previous Week and Next Week: Upcoming from that week on. */
    private fun step(direction: Int) {
        val next = dates.step(direction, today)
        if (next == dates) return
        dates = next
        load(keepWeek = week.isFocused)
    }

    /** Down past the last date, or Right past a day's last movie: the week's next results, if TMDB has more. */
    private fun more() {
        // Upcoming: the remote at the end before the next batch is in: say so on the status line until it lands.
        if (loading) { if (endless && !waiting && order.isNotEmpty()) { waiting = true; header() }; return }
        if (endless) return ahead(press = true)
        if (if (tv) tvPage.failed || tvPage.more else page.failed || page.more) load(block, merge = true) // added under the dates read, never in their place
    }

    private fun datesMenu() {
        refocus = false // an earlier pick's or apply's, still loading: this dialog keeps the remote
        val options = mutableListOf<Pair<String, () -> Unit>>()
        fun add(res: Int, action: () -> Unit) { options += getString(res) to action }
        // First: from today, its first title selected (never the one far ahead's nearest date).
        add(if (dates.month) R.string.lbx_today else R.string.notify_upcoming) { dates = ReleaseWindow(today, dates.month); load(old = null) }
        if (dates.day == null && dates.start > today) add(R.string.cal_previous) { step(-1) }
        // Next Week up to the year Upcoming reads on to.
        if (dates.day == null && (if (dates.month) dates.last.dayOfMonth != today.lengthOfMonth() else dates.last < today.plusYears(1)))
            add(R.string.cal_next) { step(1) }
        if (!tv && block > 1) add(R.string.cal_back) { load(block - 3) }
        // The next snapshot, while TMDB has more: the only way on from one with no match, as no card is there to go Down from.
        // Upcoming reads on by itself under the remote: this stays the way on from a week with no match yet.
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
                    previousPage = (filters to page).takeUnless { loading || tv }
                    // TV: the week as shown, later pages too, even while it reads on.
                    previousTv = if (tv && (!loading || tvMerge) && tvRead == tvKey()) Triple(tvFilters, tvPage to shows, tvProgress) else null
                }
                val reach = reached.takeIf { dates.day == null } ?: previousReach
                dates = window.copy(day = pick)
                load()
                previousReach = reach
            }
            day = day.plusDays(1)
        }
        choose(getString(R.string.cal_dates), options.map { it.first }) { refocus = true; options[it].second() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (notifyKeys(event)) return true
        val key = event.keyCode
        // Back from a single date, even from the bar: the week and the results block it was chosen from, and that film.
        if (key == KeyEvent.KEYCODE_BACK && dates.day != null) {
            if (event.action == KeyEvent.ACTION_UP) {
                dates = dates.copy(day = null)
                load(previousBlock, old = previous, kept = previousPage?.takeIf { !tv && it.first == filters }?.second,
                    keptTv = previousTv?.takeIf { tv && it.first == tvFilters && it.third == tvProgress }?.second)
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
                val i = at
                if (dx != 0) {
                    // Right and Left walk the line, and on into the next or previous line only while the same date goes on;
                    // otherwise Left goes to Filters, and Right stays (after the very last title: more results).
                    val j = i + dx
                    if (j in order.indices && (lineOf[j] == lineOf[i] || dateOf[j] == dateOf[i])) { goal = Float.NaN; focus(j) }
                    else if (dx < 0) filter.requestFocus() else if (j == order.size) more()
                } else {
                    // Up and Down: the line above or below. Above the first: Upcoming's week before, else the top bar (from a
                    // tile: stays); below the last: more results.
                    val line = lineOf[i] + if (up) -1 else 1
                    if (line < 0) { if (!past() && tab) toBar() }
                    else if (line > lineOf.last()) more()
                    else vertical(i, if (up) -1 else 1)
                }
            }
            // The pills two by two: Up and Down within a column, Left and Right within a line, Right from a line's last to the
            // poster selected (else the empty week's pill). Up from the top line: the top bar (from a tile: stays).
            // Movies | TV: Left or Right, Movies or TV at once, once a press (never again for its repeats), the remote kept on it;
            // Right on TV goes on to Filters.
            switch.isFocused -> when {
                dx != 0 -> if (event.repeatCount == 0) { if (dx > 0 && tv) filter.requestFocus() else mode(dx > 0) }
                up -> if (tab) toBar()
                else -> (if (tv) blur else week).requestFocus()
            }
            // Filters: Left to Movies | TV, Down to the Dates menu (under it on TV; the only pill under the top line on Movies).
            filter.isFocused -> when {
                dx < 0 -> switch.requestFocus()
                dx > 0 -> if (currentCard() != null || actionShown) down()
                up -> if (tab) toBar()
                else -> week.requestFocus()
            }
            // Blur Spoilers, under the switch: Right to the Dates menu, Up to the switch; Left and Down stay.
            blur.isFocused -> when {
                dx > 0 -> week.requestFocus()
                up -> switch.requestFocus()
            }
            // The Dates menu: Left to Blur Spoilers on TV, Right to the poster selected (else the empty week's pill, else
            // Filters), Up to the pill over it: Filters on TV, the switch on Movies; Down stays.
            week.isFocused -> when {
                dx < 0 -> if (tv) blur.requestFocus()
                dx > 0 -> down()
                up -> (if (tv) filter else switch).requestFocus()
            }
            // The empty week's pill: Up the top bar (from a tile: stays), Down and Left to Filters.
            actionFocused -> if (up) { if (tab) toBar() } else if (dx <= 0) filter.requestFocus()
        }
        return true
    }

    /** TV's panel (or All Upcoming TV on an empty week): unchanged filters lay the same shows out again. */
    private fun applyTv(value: TvFilters) {
        val same = value == tvFilters && tvRead == tvKey()
        // The first watched show may be weeks away. Enter All at the start of Upcoming, not at that show.
        val all = tvFilters.watching && !value.watching && !value.month && dates.day == null
        refocus = true
        tvFilters = value
        value.save(this)
        if (dates.month != value.month) dates = ReleaseWindow(today, value.month) else if (!same && !all) fromTop()
        if (same && !loading) render(show, false) else load(old = if (all) null else show)
    }

    /** Upcoming, filters changed: read again from the date at the top of the screen (never before today). */
    private fun fromTop() {
        if (!endless || order.isEmpty()) return
        val first = lineOf.indexOfFirst { it >= top }.takeIf { it >= 0 } ?: return
        dates = ReleaseWindow(maxOf(today, days[dateOf[first]].date))
    }

    /** Applies the panel: unchanged filters lay the same movies out again; anything else reads them anew. */
    private fun apply(value: ReleaseFilters) {
        val same = value == filters
        refocus = true // the panel just closed: the window's focus comes back after this
        filters = value
        filters.save(this)
        if (dates.month != value.month) dates = ReleaseWindow(today, value.month) else if (!same) fromTop()
        if (same && !loading) render(selected, false) else load()
    }

    /** Design B's Filters panel: four ‹ value › rows, three on/off rows, the note and Show Movies, over the page dimmed 40%. */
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
        if (tv) { // TV's three rows: whose shows, the dates and a TV genre
            first = option(R.string.cal_tv_shows, { getString(if (tvDraft.watching) R.string.cal_watching else R.string.cal_all_tv) }) {
                tvDraft = tvDraft.copy(watching = !tvDraft.watching)
            }
            option(R.string.cal_dates, { getString(if (tvDraft.month) R.string.cal_month else R.string.notify_upcoming) }) {
                tvDraft = tvDraft.copy(month = !tvDraft.month)
            }
            option(R.string.discover_genre, { genres[genre()].second }) { tvDraft = tvDraft.copy(genre = genres[(genre() + it).mod(genres.size)].first) }
        } else {
            first = option(R.string.cal_dates, { getString(if (draft.month) R.string.cal_month else R.string.notify_upcoming) }) {
                draft = draft.copy(month = !draft.month)
            }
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
                val n = shows.sumOf { it.count }.takeIf { tvDraft == tvFilters && tvRead == tvKey() && !loading && complete && reached.rest == null }
                n?.let { resources.getQuantityString(R.plurals.cal_show_episodes, it, it) } ?: getString(R.string.cal_episodes_apply)
            } else {
                val known = known.takeIf { draft == filters && !loading && !page.failed }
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
