package dev.alder

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.atomic.AtomicInteger

/**
 * ChadFlix: Home discovery and Search's catalogue leave out unreleased films and those only in cinemas, by TMDB's dates; the
 * add-ons are asked only for a good copy of a film in theaters ([EARLY]: shown, marked) and about a film with no dates ([judge]).
 * Lists, More Like This and a typed search keep them, marked ([mark]). Failed checks show the film, unless its dates hide it (then asked again sooner). Verdicts are kept per profile by IMDb or TMDB id
 * and applied when a row is built; one that hides a film later takes it out of the discovery rows on screen ([onChange]). The checks
 * run on one low-priority thread once Home has drawn ([start]).
 */
object CinemaOnly {
    // ---------- The tunables, all here ----------
    /** A theatrical date (TMDB types 1–3) this many days back, or later, puts a film in cinemas. */
    internal const val THEATRICAL_DAYS = 150L
    /** How far the countdown on a film's date line goes ("Streaming in 14 Days"); past it, the line gives the date. */
    internal const val COUNTDOWN_DAYS = 14L
    /** A hidden film, or one not known yet, is checked again after this long, and at the TV's midnight starting TMDB's digital date. */
    internal const val RECHECK_MS = 4 * 3600_000L
    /** A film just hidden by a first empty answer is asked again this soon, so one wrong answer hides it for about an hour. */
    internal const val SECOND_ASK_MS = 3600_000L
    internal const val NOTED_MS = 2 * RECHECK_MS // a timed recheck only for films a screen asked about lately ([wanted])
    /** A hidden verdict with no opening day (the add-ons' word alone) not checked again for this long (the app was closed) shows the film until it is. */
    internal const val STALE_MS = 48 * 3600_000L
    /** Each stream add-on's cap, within [Addon.STREAM_WAIT] overall on the title page. */
    internal const val SOURCES_WAIT_MS = 15_000
    /** Hourly asks after an add-on didn't answer ([recheckIn]) before the film goes back to every four hours: a dead add-on isn't asked forever. */
    internal const val UNKNOWN_RETRIES = 3
    /** A film hidden in theaters is asked again when its title page opens, once its verdict is this old ([pageAsks]). */
    internal const val PAGE_RECHECK_MS = 10 * 60_000L
    /** Only films from last year onwards are checked. */
    internal const val RECENT_YEARS = 1
    /** The runtime a good copy's size is judged over when TMDB has none ([Stream.bigEnough], owner 2026-12-19). */
    internal const val ASSUMED_RUNTIME_MIN = 90

    internal const val HIDDEN = "cinema" // unreleased or only in cinemas by its dates, or undated and the add-ons had nothing
    internal const val OUT = "out" // streamable: never checked again
    internal const val OPEN = "open" // shown, and checked again later
    /** In theaters by its dates with release groups agreeing on a good copy ([goodGroups], owners 2026-12-18/19): shown, "In Theaters · Stream Available", checked again. */
    internal const val EARLY = "early"
    internal const val DAY_MS = 24 * 3600_000L

    /**
     * One film's verdict: [state], TMDB's first digital date still to come (UTC epoch day), when it was checked, and the day
     * it's in theaters from ([opensOn]; null: none listed). [dated]: hidden by its dates, not by the add-ons' word ([hidden]).
     */
    internal class Check(val state: String, val digitalDay: Long?, val at: Long, val tmdb: Int = 0, val year: Int = 0,
                         val opens: Long? = null, val slate: Slate? = null, val dated: Boolean = false,
                         val home: Boolean? = null, val runtime: Int = 0) // [homeAnywhere], null: saved before it; TMDB's runtime, 0 unknown ([goodRule])

    /**
     * A film's release by TMDB's dates alone, never the add-ons (owner, 2026-12-15): [slated] while a home release is still to
     * come ([next], the US date first), in theaters with it TBD, or announced with no date. What Notify Me is offered by.
     */
    internal class Slate(val slated: Boolean, val next: Long?, val opens: Long?) {
        /** Still to come on [today]: a date reached is out, whatever the add-ons have. */
        fun on(today: Long) = slated && (next == null || next > today)
    }

    private val slates = ConcurrentHashMap<String, Slate>() // the title page's and the calendar's, ahead of a full check
    // The one TMDB answer per film ([answer]): the title page's dates, its check and the calendar's share it. null: asked, failed.
    private val answers = ConcurrentHashMap<String, Pair<JSONObject?, Long>>()
    private val asking = ConcurrentHashMap<String, Any>() // one ask per film at a time ([answer])
    private val owners = ConcurrentHashMap<String, ReentrantLock>() // one check of a film at a time ([owning])
    /** TMDB's release dates for a film (null: no answer); a test's own in place of TMDB. */
    @Volatile internal var askDates: (String) -> JSONObject? = Tmdb::releaseDates

    private val checks = ConcurrentHashMap<String, Check>()
    private val byTmdb = ConcurrentHashMap<Int, String>()
    private val asked: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap()) // queued or running
    private val timers = ConcurrentHashMap<String, ScheduledFuture<*>>()
    /** When a row, Search or a title page last asked about each film: only those are checked again on a timer ([wanted]). */
    private val noted = ConcurrentHashMap<String, Long>()
    private val unknowns = ConcurrentHashMap<String, Int>() // timed asks in a row with no answer ([UNKNOWN_RETRIES])
    private val pending = mutableListOf<Pair<String, Int>>() // asked before [start]; guarded by this
    private val queued = AtomicInteger()
    @Volatile private var dirty = false
    @Volatile private var profile: String? = null
    // An IMDb id's copies: any ready one for need 0, else the good copies' agreeing groups up to need ([goodGroups]), over a
    // runtime; each add-on's wait.
    @Volatile private var sources: ((String, Int, Int, () -> Int) -> Int?)? = null
    /** How many films have been hidden, or shown again: a row built before a change is built again, not kept. */
    @Volatile var turned = 0
        private set
    /** The resumed screen's: a film was hidden or shown again, or its date moved ([remark]). Called on any thread. */
    @Volatile var onChange: (() -> Unit)? = null
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "chadflix-cinema").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }

    /** The title page's own checks ([lookup]): a thread of their own, so neither the queue nor the app's pool waits on an add-on. */
    val titlePage: java.util.concurrent.Executor by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "chadflix-cinema-page").apply { isDaemon = true } }
    }
    // A cancelled socket can keep reading. Leave room for the next page without taking a TMDB thread.
    private val pageJobs by lazy {
        java.util.concurrent.Executors.newFixedThreadPool(2) { r -> Thread(r, "chadflix-cinema-lookup").apply { isDaemon = true } }
    }

    /**
     * A profile's verdicts are its sign-in's: a profile number removed and taken again by another account (or signed in
     * again) starts afresh. Hashed, so the key never lands in a file name.
     */
    internal fun owner(profileId: String, authKey: String) = "$profileId:${Integer.toHexString(authKey.hashCode())}"

    // Keep the old cache intact for rollback. Once this profile's queue drains, only the ready-source cache is read.
    internal fun file(owner: String) = "chadflix:cinema-ready:$owner"

    /** This profile's verdicts from disk, once; off the main thread, before the first row is built from disk. */
    fun load(profileId: String, authKey: String) {
        val who = owner(profileId, authKey)
        if (who == profile) return
        val current = Http.savedAnswer(file(who))
        val kept = runCatching { JSONObject(current ?: Http.savedAnswer("chadflix:cinema-only:$who") ?: "{}") }.getOrDefault(JSONObject())
        val now = System.currentTimeMillis()
        val today = localEpochDay(now)
        val year = thisYear()
        synchronized(this) {
            if (who == profile) return
            // Another profile: its own add-ons made its verdicts, so none carry over; a check still running for the last one is dropped.
            profile = who
            sources = null
            timers.values.forEach { it.cancel(false) }
            timers.clear(); checks.clear(); byTmdb.clear(); asked.clear(); pending.clear(); slates.clear(); answers.clear(); owners.clear(); asking.clear()
            noted.clear(); unknowns.clear()
            dirty = false
            kept.keys().forEach { id ->
                val c = kept.optJSONObject(id) ?: return@forEach
                val opens = c.optLong("o").takeIf { it > 0 }
                val next = c.optLong("sn").takeIf { it > 0 }
                // .26 and before let the add-ons show a film still to come by its dates ("out" with a copy, "open" with a slow
                // add-on). Kept so, it would be on the first Home after the update: hidden instead, and checked again at once.
                val shownByAddOns = !c.has("b") && c.optString("s").let { it == OUT || it == OPEN } && opens != null &&
                    c.optBoolean("sl") && (next == null || next > today)
                val state = if (shownByAddOns) HIDDEN else c.optString("s")
                // So is a hidden verdict kept without its opening day, or from before a good copy counted ("g"; earlier builds').
                // A playable one from before the stricter good-copy rule ("g2", owner 2026-12-19) too: a failed recheck keeps it.
                val old = shownByAddOns || (state == HIDDEN && (!c.has("o") || !c.has("g"))) || (state == EARLY && !c.has("g2"))
                val at = if (old) minOf(c.optLong("at"), now - RECHECK_MS) else c.optLong("at")
                val check = Check(state, c.optLong("d").takeIf { it > 0 }, at, c.optInt("t"), c.optInt("y"), opens,
                    if (c.has("sl")) Slate(c.optBoolean("sl"), next, opens) else null,
                    dated = if (c.has("b")) c.optBoolean("b") else state == HIDDEN && opens != null, home = if (c.has("h")) c.optBoolean("h") else null, runtime = c.optInt("rt"))
                if (now - check.at > 365 * DAY_MS) return@forEach
                checks[id] = check
                if (check.tmdb > 0 && id.startsWith("tt")) byTmdb[check.tmdb] = id
                // Old OUT included camera recordings and uncached links. Queue once, even off the current rows.
                if (current == null && check.state == OUT && now - at < THEATRICAL_DAYS * DAY_MS &&
                    recent(check.year, year) && asked.add(id)) pending += id to check.year
            }
        }
    }

    /** Whether a row leaves this film out. Memory only: safe on the main thread. */
    fun hides(id: String) = checks[movieKey(id) ?: id]?.let { hidden(it, System.currentTimeMillis(), today()) } == true
    fun hidesTmdb(id: Int) = hides("tmdb:$id")
    /** Whether this film is in theaters with a good copy ([EARLY]): Play, not Notify Me. Memory only. */
    internal fun early(id: String) = checks[movieKey(id) ?: id]?.let { early(it, today()) } == true

    /** [id]'s [Slate], when its dates are known (a check, the title page's [dates], the calendar's [noteDates]). Memory only. */
    internal fun slate(id: String): Slate? {
        val key = movieKey(id) ?: id
        return slates[key] ?: checks[key]?.slate
    }
    /** Whether [id] is offered Notify Me today: a film whose release is still to come ([Slate.on]). Unknown: no. */
    internal fun slated(id: String?) = id != null && slate(id)?.on(today()) == true && !early(id)

    /** Whether the title page waits for [dates]: a recent film (no year: this year's) whose dates aren't known yet. */
    internal fun waitsForDates(id: String, year: Int?) = slate(id) == null && recent(year ?: thisYear(), thisYear())

    /**
     * The title page's first ask: the film's dates only, so Notify Me or Play shows without waiting on the add-ons. null: not
     * recent (never slated), or no answer. Blocking: off the main thread. The [lookup] after it reuses the answer.
     */
    internal fun dates(id: String, year: Int?): Slate? {
        if (!recent(year ?: thisYear(), thisYear())) return null
        return synchronized(asking.getOrPut(id) { Any() }) { // the slate written with its answer: a later check's goes after
            answer(id, id)?.let { slateOf(it, localEpochDay()).also { s -> slates[id] = s } }
        }
    }

    /**
     * [id]'s TMDB release dates ([ask]: the id TMDB knows it by), asked once: a second caller at the same moment (the title page's
     * dates and its full check) waits for the first one's answer, a success kept ten minutes, a failure half a minute.
     */
    private fun answer(id: String, ask: String): JSONObject? = synchronized(asking.getOrPut(id) { Any() }) {
        val kept = answers[id]?.takeIf { System.currentTimeMillis() - it.second < if (it.first == null) 30_000L else 600_000L }
        if (kept != null) kept.first else askDates(ask)?.takeIf(::readable).also { keep(listOf(id), it) }
    }

    /**
     * A TMDB answer kept for the checks after it, timed as it's kept: a slow ask published after a quicker one never makes
     * that one look old. Ones over ten minutes old, never used, go as another is kept (one pass for all [ids]).
     */
    private fun keep(ids: List<String>, answer: JSONObject?) {
        val now = System.currentTimeMillis()
        answers.values.removeIf { now - it.second >= 600_000L }
        for (id in ids) answers[id] = answer to now
    }

    /**
     * A calendar film's dates from its details ([Releases.details]): worked out off the main thread, published by [noteDates].
     * null with no dates section or a broken one (unknown, so a known slate stays); a real empty list is undated.
     */
    internal fun calendarDates(details: JSONObject): Pair<JSONObject, Slate>? =
        details.optJSONObject("release_dates")?.takeIf(::readable)?.let { it.put("runtime", details.optInt("runtime")) to slateOf(it, localEpochDay()) }

    /**
     * TMDB dates that say something ([release]): missing or broken results are unknown; a real "results": [] is undated. A date
     * the slate's market can't read ("unknown") is unknown too, unless a home release anywhere is already past ([slateOf]).
     */
    private fun readable(dates: JSONObject): Boolean {
        val (release, _) = release(dates, localEpochDay(), region = "") ?: return false // a home date past in any country
        return release == Release.OUT || !garbled(slateMarkets(dates))
    }

    /**
     * The film still selected: its [Slate] known before its poster's menu or title page opens, and its answer kept, so the
     * title page's check asks TMDB nothing again. Main thread, memory only.
     */
    internal fun noteDates(imdb: String?, tmdb: Int, dates: Pair<JSONObject, Slate>?) {
        dates ?: return
        val ids = listOfNotNull(imdb, "tmdb:$tmdb")
        for (id in ids) slates[id] = dates.second
        keep(ids, dates.first.put("id", tmdb))
    }

    /** An add-on can identify a movie by either id. Reuse the catalogue's verdict when the two are linked. */
    private fun movieKey(id: String): String? = when {
        id.startsWith("tt") -> id
        id.startsWith("tmdb:") -> id.substringAfter(':').toIntOrNull()?.takeIf { it > 0 }?.let { byTmdb[it] ?: id }
        else -> null
    }

    /**
     * Marks [card] "In Theaters Only" when its film [hides] and is in theaters by now, or "Upcoming" before it opens
     * ([releaseWord]; the poster cards where a hidden film still shows: lists, More Like This, a typed search), with the widened card's "Streaming in 5 Days", else
     * "Watched" when it's [Watched] ([markOf]); else clears it. The one place a card is marked
     * ([MediaCardView.markCinema] draws it), and again by [remark] once a verdict changes. [id] an IMDb id, or "tmdb:<id>".
     */
    internal fun mark(card: MediaCardView, type: String, id: String, fade: Boolean = false) {
        if (type != "movie" && type != "series") return
        card.cinemaId = id
        card.cinemaType = type
        (card.context as? Screen)?.cinemaCards = true
        if (type == "series") {
            val seen = Watched.shows.has(id)
            val word = markOf(null, seen)
            if (word == card.markWord) return
            card.markWord = word
            card.markCinema(word?.let { card.context.getString(it) }, null, fade)
            return
        }
        val tmdb = id.removePrefix("tmdb:").takeIf { it != id }?.toIntOrNull() // Search's catalogue and filmographies
        val imdb = if (tmdb == null) id else byTmdb[tmdb]
        // A film not yet out has no IMDb id asked for: its verdict is under its TMDB id ([check]).
        val verdict = checks[imdb ?: id]
        val release = releaseWord(verdict, System.currentTimeMillis(), today())
        val bright = release == R.string.in_theaters_stream // playable: in colour, with no date line
        val check = if (release != null && !bright) verdict else null
        // A film being watched again ([Library.rewatching]) shows as any started film: [Watched.has] leaves it out.
        val seen = card.finishedHere || imdb?.let(Watched::has) == true || (tmdb != null && Watched.hasTmdb(tmdb))
        val word = markOf(release, seen)
        // Nothing new: the line is formatted only when the verdict's day, or today's countdown, changed.
        val digital = check?.digitalDay
        val day = if (digital == null) NO_DAY else streamingKey(digital, today())
        if (word == card.markWord && day == card.cinemaDay) return
        card.markWord = word
        card.cinemaDay = day
        card.markCinema(word?.let { card.context.getString(it) }, check?.let { streaming(card.context, it) }, fade, bright)
    }

    /**
     * Leave the focused poster alone until focus leaves or the screen is back ([focused]).
     */
    fun remark(root: android.view.View, focused: Boolean = false) {
        if (root is MediaCardView) root.cinemaId?.let {
            if (focused || !root.hasFocus()) mark(root, root.cinemaType, it, fade = true)
        }
        else if (root is android.view.ViewGroup) for (i in 0 until root.childCount) remark(root.getChildAt(i), focused)
    }

    /** The regional check can change independently of the release slate and its dates. */
    internal fun titleStatusVersion(id: String) = checks[id]

    /** The title page shows "In Theaters Only" or, with a date, "In Theaters Only · Streaming in 5 Days"; with a good copy, "In Theaters · Stream Available". */
    fun line(context: Context, id: String): String? {
        if (checks[id]?.let { early(it, today()) } == true) return context.getString(R.string.in_theaters_stream)
        val check = checks[id]?.takeIf { saysInTheaters(it, System.currentTimeMillis(), today()) } ?: return null
        val cinemas = context.getString(R.string.in_cinemas)
        return streaming(context, check)?.let { cinemas + Screen.DOT + it } ?: cinemas
    }

    /**
     * When TMDB has a digital date: "Streaming Tomorrow", "Streaming in 5 Days" up to [COUNTDOWN_DAYS] away (the TV's own
     * calendar days, [countdownDays]), else "Streaming 12 Jan". "Streaming Today" only for a date just gone, until the
     * recheck at its midnight ([nextIn]) shows the film.
     */
    private fun streaming(context: Context, check: Check): String? {
        val day = check.digitalDay ?: return null
        return when (val left = countdownDays(day, today())) {
            null -> date(context, day)
            0L -> context.getString(R.string.streaming_today)
            1L -> context.getString(R.string.streaming_tomorrow)
            else -> left.toInt().let { context.resources.getQuantityString(R.plurals.streaming_in_days, it, it) }
        }
    }

    /** A card's date line key ([MediaCardView.cinemaDay]) when it has no date. */
    internal const val NO_DAY = Long.MIN_VALUE

    @Volatile private var day = 0L
    @Volatile private var dayFrom = 0L
    @Volatile private var dayTo = 0L

    /** The TV's calendar day ([localEpochDay]), worked out again only past its midnight: [mark] runs on every card bind. */
    private fun today(now: Long = System.currentTimeMillis()): Long {
        if (now < dayFrom || now >= dayTo) {
            val d = localEpochDay(now)
            day = d // first: a reader between these writes then gets the new day, never yesterday's
            dayFrom = localMidnight(d)
            dayTo = localMidnight(d + 1)
        }
        return day
    }

    /** "Streaming 12 Jan": the date, as the TV's language writes a day and month. */
    private fun date(context: Context, day: Long): String {
        val locale = java.util.Locale.getDefault()
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val date = java.util.Date(day * DAY_MS)
        val format = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)
            .apply { timeZone = utc }
        val words = context.getString(R.string.streaming_from, format.format(date))
        val dayOfMonth = java.util.Calendar.getInstance(utc).apply { time = date }.get(java.util.Calendar.DAY_OF_MONTH)
        // Italian elides "dal" before 1, 8 and 11 ("dall'8 gen"); French says "1er".
        return when {
            locale.language == "it" && dayOfMonth in listOf(1, 8, 11) -> words.replace("dal ", "dall'")
            locale.language == "fr" && dayOfMonth == 1 -> words.replace(" 1 ", " 1er ")
            else -> words
        }
    }

    /** Checks the recent films in a row being built that have no verdict yet, or one due again. Cheap: safe on the main thread. */
    fun note(metas: List<Meta>) {
        val year = thisYear()
        for (m in metas) if (m.type == "movie") ask(movieKey(m.id) ?: continue, m.year?.take(4)?.toIntOrNull() ?: continue, year)
    }

    /** [note] for Search's catalogue: TMDB's own results, by TMDB id. */
    fun noteTmdb(titles: List<JSONObject>) {
        val thisYear = thisYear()
        titles.forEach { t ->
            val id = t.optInt("id").takeIf { it > 0 } ?: return@forEach
            val year = t.text("release_date")?.take(4)?.toIntOrNull() ?: return@forEach
            ask(byTmdb[id] ?: "tmdb:$id", year, thisYear)
        }
    }

    private fun ask(id: String, year: Int, thisYear: Int) {
        if (!recent(year, thisYear)) return forget(id) // the year gate stops new checks; an old verdict goes with it
        val now = System.currentTimeMillis()
        noted[id] = now
        val check = checks[id]
        if (backingOff(id, check) || (check != null && !due(check, now))) return
        if (!asked.add(id)) return
        if (sources == null) synchronized(this) { if (sources == null) { pending += id to year; return } }
        queue(id, year)
    }

    /** Once Home has drawn: the checks may start, with the add-ons the source list would ask for this profile. */
    fun start(context: Context, authKey: String, profileId: String) {
        load(profileId, authKey)
        val app = context.applicationContext
        val waiting = synchronized(this) {
            if (sources != null || owner(profileId, authKey) != profile) return
            // Any list that can't be read makes the film unknown, so it shows. Stremio's own add-ons (Local Files) and
            // anything on this TV can't answer here.
            sources = { imdb, need, runtime, wait ->
                val own = Stremio.addons(authKey).filter { it.providesStreams }
                val lent = Profiles.streamLenders(app).flatMap { lender ->
                    (Stremio.savedAddons(lender.authKey) ?: Stremio.addons(lender.authKey)).filter { it.shareable }
                }
                val addons = StreamsResolver.mergeStreamAddons(own, lent, "movie", imdb).filter { !it.official && !onThisDevice(it.transportUrl) }
                countStreams(imdb, addons, Device.of(app), need, runtime, wait)
            }
            takePending()
        }
        // Hidden films first, so one that can be streamed now is back before anything else is asked; the rest when due.
        val waitingIds = waiting.mapTo(HashSet()) { it.first }
        val dueIds = askDue { it in waitingIds }
        waiting.forEach { (id, year) -> if (id !in dueIds) queue(id, year) }
    }

    /** Called under the profile lock, once at start. */
    internal fun takePending() = pending.toList().also { pending.clear() }

    /**
     * The hidden films whose check is due, asked now; the others' timers set, but never later than one already set
     * ([rearms]). [queued]: already queued by the caller. Also as a screen comes back ([recheck]): a just-hidden film keeps
     * its one-hour second ask ([recheckIn]), a timer that fell behind in sleep is pulled forward, and an ordinary Back
     * press makes no timer.
     */
    private fun askDue(queued: (String) -> Boolean = { false }): Set<String> {
        val now = System.currentTimeMillis()
        val due = HashSet<String>()
        checks.forEach { (id, c) ->
            if (c.state != HIDDEN || !wanted(id, now)) return@forEach // not on a screen lately: asked when one notes it ([ask])
            if (!due(c, now)) return@forEach later(id, c.year, c.at + nextIn(c, c.at) - now, sooner = true)
            due += id
            if (queued(id) || asked.add(id)) queue(id, c.year, timed = true)
        }
        return due
    }

    /**
     * A screen back on (resumed, or the TV woken): hidden films due by now are asked at once. A timer counts only the time
     * the TV is awake, so one slept across a film's streaming date would still say "In Theaters Only" until its timer caught up.
     */
    fun recheck() {
        if (sources != null) askDue()
    }

    /** One budget for queueing, TMDB, the add-on list and every add-on. A socket read timeout alone cannot bound the whole call. */
    internal class Page(val open: () -> Boolean,
                        private val end: Long = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Addon.STREAM_WAIT.toLong())) {
        fun left() = if (open()) TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()).coerceAtLeast(0).toInt() else 0

        fun run(job: () -> Unit) {
            if (left() == 0) return
            val task = pageJobs.submit { if (left() > 0) job() }
            try {
                while (true) {
                    val remaining = left()
                    if (remaining == 0) return
                    try {
                        task.get(minOf(remaining, 250).toLong(), TimeUnit.MILLISECONDS)
                        return
                    } catch (_: TimeoutException) { /* check for Back and the overall deadline */ }
                }
            } finally { task.cancel(true) }
        }
    }

    /** Off the main thread. A title page may be the first screen to ask about its film. */
    internal fun lookup(context: Context, authKey: String, profileId: String, id: String, year: Int?, page: Page = Page({ true })): String? {
        if (!page.open()) return null
        val before = checks[id]
        page.run { lookupMovie(context, authKey, profileId, id, year, page) }
        // The job can still be in a socket or waiting for ownership. Re-arm here, without waiting for its finally.
        if (page.left() == 0 && (page.open() || before == null)) synchronized(this) {
            val y = year ?: thisYear()
            if (profile == owner(profileId, authKey) && checks[id] === before && recent(y, thisYear())) {
                noted[id] = System.currentTimeMillis()
                later(id, y, SECOND_ASK_MS, sooner = true)
            }
        }
        return line(context, id)
    }

    private fun lookupMovie(context: Context, authKey: String, profileId: String, id: String, year: Int?, page: Page) {
        start(context, authKey, profileId)
        val y = year ?: thisYear() // TMDB has no year yet: an unreleased film
        if (!recent(y, thisYear())) { forget(id); return }
        noted[id] = System.currentTimeMillis()
        val check = checks[id]
        // One already queued (a row's, or a cache upgrade's recheck) may wait behind many: the page asks now, and the queued
        // one finds a fresh verdict ([queue]) and stops. One already running is waited for, not asked again.
        val asks = pageAsks(id)
        if (asks) {
            val mine = asked.add(id)
            try {
                owning(id, page) {
                    if (page.left() > 0 && checks[id] === check && profile == owner(profileId, authKey)) check(id, y, page)
                }
            } finally { if (mine && profile == owner(profileId, authKey)) asked.remove(id) }
            onWorker {} // saved with the others once the queue drains
        }
        // The verdict's state only: never the film, the add-ons or a key.
        runCatching { android.util.Log.i("Alder", "cinema page: ${check?.state ?: "none"}${if (check != null && check.slate == null) " (no slate)" else ""}, " +
            "${if (asks) "asked" else "not asked"}: ${checks[id]?.state ?: "none"}") }
    }

    /** Runs a job on the worker; the verdicts are saved once, when the queue has drained. */
    private fun onWorker(job: () -> Unit) {
        queued.incrementAndGet()
        worker.execute {
            runCatching(job)
            if (queued.decrementAndGet() == 0 && dirty) save()
        }
    }

    private fun queue(id: String, year: Int, timed: Boolean = false) {
        val who = profile
        val since = System.currentTimeMillis()
        onWorker {
            // A profile switch can leave a batch of old OUT checks waiting on the worker. One the title page has answered
            // since it was queued ([lookup]) isn't asked twice.
            if (who == profile) try {
                val acquired = owning(id) { if ((checks[id]?.at ?: Long.MIN_VALUE) < since) check(id, year, timed = timed) }
                if (!acquired) synchronized(this) {
                    if (who == profile && (checks[id]?.at ?: Long.MIN_VALUE) < since) later(id, year, SECOND_ASK_MS, sooner = true)
                }
            } finally { if (who == profile) asked.remove(id) }
        }
    }

    /** [id]'s next check, after [delayMs]: a timer that replaces any earlier one, so each film has one; with [sooner], only one that fires later. */
    private fun later(id: String, year: Int, delayMs: Long, sooner: Boolean = false) {
        if (sooner && !rearms(timers[id]?.takeIf { !it.isDone }?.getDelay(TimeUnit.MILLISECONDS), delayMs)) return
        timers.put(id, worker.schedule({ if (wanted(id, System.currentTimeMillis()) && asked.add(id)) queue(id, year, timed = true) },
            delayMs, TimeUnit.MILLISECONDS))?.cancel(false)
    }

    /**
     * Whether [id] is worth a timed check: a screen asked about it within [NOTED_MS]. Every film a page ever showed would
     * otherwise be scanned every 4 hours for as long as the app runs, each scan asking every add-on (review S3).
     */
    private fun wanted(id: String, now: Long) = noted[id]?.let { now - it < NOTED_MS } == true

    private fun forget(id: String) {
        val gone = checks.remove(id) ?: return
        timers.remove(id)?.cancel(false)
        if (gone.state == HIDDEN) { turned++; changed() }
        dirty = true
    }

    private fun changed() = onChange?.invoke()

    /** A page can wait for a running check. The single background worker must never wait behind a page. */
    internal fun owning(id: String, page: Page? = null, job: () -> Unit): Boolean {
        val lock = owners.getOrPut(id) { ReentrantLock() }
        val acquired = if (page == null) lock.tryLock() else lock.tryLock(page.left().toLong(), TimeUnit.MILLISECONDS)
        if (!acquired) return false
        try { job() } finally { lock.unlock() }
        return true
    }

    private fun check(asked: String, year: Int, page: Page? = null, timed: Boolean = false) {
        val mine = profile
        if (!recent(year, thisYear())) return synchronized(this) { if (profile == mine) forget(asked) }
        val now = System.currentTimeMillis()
        // Resolve a TMDB id only when the verdict needs a source check.
        val tmdbId = asked.removePrefix("tmdb:").takeIf { it != asked }
        var imdb = if (tmdbId == null) asked else null
        val answer = answer(asked, tmdbId ?: asked)
        if (page?.left() == 0) return
        var copyUnknown = false // the add-ons were asked and didn't answer (a timeout, an error, no IMDb id)
        val runtime = answer?.optInt("runtime") ?: 0
        val (state, digital) = judge(year, thisYear(), answer, localEpochDay(now)) { need ->
            imdb = imdb ?: Tmdb.movieImdb(tmdbId!!.toInt())
            // Each add-on's own failure is logged in [countStreams]; what fails before them (their list, the film's IMDb id) here.
            if (imdb == null) warn("cinema check: no IMDb id")
            imdb?.let { id ->
                runCatching { sources?.invoke(id, need, runtimeOf(runtime)) { page?.left()?.coerceAtMost(SOURCES_WAIT_MS) ?: SOURCES_WAIT_MS } }
                    .onFailure { e -> warn("cinema check: add-on list failed: ${e.javaClass.simpleName}") }.getOrNull()
            }
                .also { if (it == null) copyUnknown = true }
        } ?: return
        val key = imdb ?: asked
        val today = localEpochDay(now)
        val slate = answer?.let { slateOf(it, today) } // no answer: unknown, the dates known before stay
        // Hidden by its dates (anything but a film with none, which the add-ons hid): held past [STALE_MS] ([hidden]).
        val dated = state == HIDDEN && release(answer, today)?.first != Release.UNDATED
        synchronized(this) {
            if (profile != mine || page?.left() == 0) return // a late network result cannot publish after timeout or Back
            val was = checks[key] ?: checks[asked] // a TMDB-only check can gain an IMDb id once released
            // TMDB didn't answer (the TV just woke, a timeout): a hidden film stays hidden and is asked again, never shown
            // on a failure. Keep old OUT too, with a retry instead of asking on every visit.
            if (answer == null && (was?.state == OUT || was?.state == HIDDEN)) return later(key, year, SECOND_ASK_MS, sooner = !timed)
            // Nor is a playable film taken away on a failure: TMDB or the add-on with its good copy not answering keeps
            // "In Theaters · Stream Available" and asks again soon. Only a real answer (no good copy, or out) changes it.
            if (was?.state == EARLY && answer == null) return later(key, year, SECOND_ASK_MS, sooner = !timed)
            // An add-on with no answer: asked again in about an hour, [UNKNOWN_RETRIES] times in a row, then every four.
            // Browsing neither spends the timed retries nor pushes an already scheduled retry further away.
            val retry = copyUnknown && state == HIDDEN &&
                (if (timed) unknowns.merge(key, 1, Int::plus)!! else unknowns[key] ?: 0) <= UNKNOWN_RETRIES
            if (!copyUnknown) unknowns.remove(key)
            if (was?.state == EARLY && state == HIDDEN && copyUnknown)
                return later(key, year, spread(key, nextIn(was, now).let { if (retry) minOf(SECOND_ASK_MS, it) else it }, retry), sooner = !timed)
            val check = Check(state, digital, now, answer?.optInt("id")?.takeIf { it > 0 } ?: was?.tmdb ?: 0, year,
                if (answer != null) opensOn(answer, Tmdb.region) else was?.opens, slate ?: was?.slate, dated,
                if (answer != null) homeAnywhere(answer, today) else was?.home, if (answer != null) runtime else was?.runtime ?: 0)
            if ((was?.state == HIDDEN) != (state == HIDDEN)) turned++
            checks[key] = check
            // A card's mark follows: it comes, goes, or its date moves.
            val before = was != null && hidden(was, now, today)
            if (before != (state == HIDDEN) || (before && (was?.digitalDay != digital || was?.opens != check.opens)) ||
                (was?.state == EARLY) != (state == EARLY)) changed()
            if (slate != null) { slates.remove(key); slates.remove(asked) } // the check's own slate from now on
            if (key != asked) {
                checks.remove(asked)
                timers.remove(asked)?.cancel(false)
            }
            if (check.tmdb > 0 && key.startsWith("tt")) byTmdb[check.tmdb] = key
            dirty = true
            // A film out with a source but still slated (a copy ahead of its date) is asked again until its date: its title page goes by the slate.
            if (state == OUT && check.slate?.slated != true) timers.remove(key)?.cancel(false)
            else later(key, year, spread(key, recheckIn(was, check, now, retry), retry), sooner = copyUnknown && !timed)
        }
    }

    /**
     * The add-ons' answer for a film, each given the time left by [wait], null when unknown: with [need] 0 their ready copies ([readyCount]),
     * else how many release groups agree on a good copy big enough for [runtimeMin] ([goodGroups]), asking no further once [need] do.
     */
    private fun countStreams(imdb: String, addons: List<Addon>, tv: Device, need: Int, runtimeMin: Int, wait: () -> Int): Int? {
        fun playable(addon: Addon) = try {
            val left = wait()
            if (left <= 0) throw TimeoutException() // zero would mean an unlimited HTTP timeout
            addon.streams("movie", imdb, allowTorrents = supportsTorrentPlayback, timeoutMs = left, missingIsEmpty = false).playable
        } catch (e: Exception) { // the add-on's name and the failure's kind only: never its URL (it can hold a key), nor the film
            warn("cinema check: ${addon.name} failed: ${(e as? HttpError)?.let { "HTTP ${it.code}" } ?: e.javaClass.simpleName}")
            throw e
        }
        return if (need == 0) streamCount(addons.map { addon -> { readyCount(playable(addon), tv) } })
        else groupCount(addons.map { addon -> { goodGroups(playable(addon), tv, runtimeMin) } }, need)
    }

    /** TMDB's [runtime] in minutes, or the one assumed without it ([ASSUMED_RUNTIME_MIN]). */
    internal fun runtimeOf(runtime: Int): Int = runtime.takeIf { it > 0 } ?: ASSUMED_RUNTIME_MIN

    /**
     * Notify Me's rule for [id], the verdict's own (owner 2026-12-19): the agreeing groups needed (one once a home date is reached
     * anywhere, or the film is out; else two) and the runtime its sizes are judged over. With no check, or one saved before it
     * kept the home date, the title page's or calendar's TMDB answer says, when there is one ([answers]; no new request).
     */
    internal fun goodRule(id: String): Pair<Int, Int> {
        val key = movieKey(id) ?: id
        val check = checks[key]
        val dates = if (check?.home != null) null else (answers[key] ?: answers[id])?.first
        val home = check?.state == OUT || (dates?.let { homeAnywhere(it, today()) } ?: check?.home ?: false)
        return (if (home) 1 else 2) to runtimeOf(dates?.optInt("runtime")?.takeIf { it > 0 } ?: check?.runtime ?: 0)
    }

    /** A line in logcat; a unit test (no Android) has none. */
    private fun warn(message: String) { runCatching { android.util.Log.w("Alder", message) } }

    // Neither an unanswered first lookup nor an old OUT without dates should bypass its pending retry on each visit.
    private fun backingOff(id: String, check: Check?) =
        (check == null || (check.state == OUT && check.slate == null)) && timers[id]?.isDone == false

    /** Whether the title page's [lookup] will ask the add-ons now, not just read the verdict ([pageAsks]). Memory only. */
    internal fun pageAsks(id: String): Boolean {
        val check = checks[id]
        return !backingOff(id, check) && (check == null || id in asked || pageAsks(check, System.currentTimeMillis(), today()))
    }

    internal fun save() {
        val profileId = profile ?: return
        dirty = false
        val all = JSONObject()
        checks.forEach { (id, c) ->
            all.put(id, JSONObject().put("s", c.state).put("at", c.at).put("y", c.year).putOpt("d", c.digitalDay)
                .put("o", c.opens ?: 0L).put("b", c.dated).put("g", true).put("g2", true).putOpt("h", c.home).apply {
                    if (c.tmdb > 0) put("t", c.tmdb)
                    if (c.runtime > 0) put("rt", c.runtime)
                    c.slate?.let { put("sl", it.slated).putOpt("sn", it.next) }
                })
        }
        if (profile == profileId) Http.keep(file(profileId), null, all.toString())
    }

    private fun thisYear() = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
}

/** Videos the Sources page can offer on this TV, excluding camera recordings even when cached. */
internal fun readyCount(streams: List<Stream>, tv: Device) =
    streams.count { it.isVideo && it.playableOn(tv) && StreamsResolver.notUncached(it) && !it.cam }

/**
 * The release groups of [readyCount]'s videos that are good copies ([Stream.goodCopy]) big enough for [runtimeMin]
 * ([Stream.bigEnough]), every unknown one as "": agreeing groups make a film in theaters [CinemaOnly.EARLY].
 */
internal fun goodGroups(streams: List<Stream>, tv: Device, runtimeMin: Int): Set<String> = streams.mapNotNullTo(HashSet()) { s ->
    if (!s.isVideo || !s.playableOn(tv) || !StreamsResolver.notUncached(s) || !s.bigEnough(runtimeMin)) null // the cheap checks first
    else s.group.let { g -> if (s.goodCopy(g)) g.orEmpty() else null }
}

/** Whether a film from [year] is recent enough to be checked at all. */
internal fun recent(year: Int?, thisYear: Int) = year != null && year >= thisYear - CinemaOnly.RECENT_YEARS

/** Whether a verdict is fresh at [now]: checked within [CinemaOnly.STALE_MS], and not by a clock that was ahead. */
internal fun fresh(check: CinemaOnly.Check, now: Long) = check.at <= now && now - check.at < CinemaOnly.STALE_MS

/**
 * Whether a verdict hides its film at [now] ([today]: the TV's calendar day then): hidden, and [fresh]. One made from the
 * film's dates ([CinemaOnly.Check.dated]) holds past that too, until its home date: a TV off for two days never opens Home
 * with the film back in a row.
 */
internal fun hidden(check: CinemaOnly.Check, now: Long, today: Long = localEpochDay(now)) = check.state == CinemaOnly.HIDDEN &&
    (fresh(check, now) || (check.dated && check.at <= now && check.digitalDay.let { it == null || it > today }))

/**
 * Whether a film says "In Theaters Only" at [now]: [hidden], and its opening day has come ([today], the TV's calendar day). One
 * still to open stays out of the rows without the words.
 */
/** [CinemaOnly.EARLY] until TMDB's digital date: kept past it (the app closed meanwhile), the film is simply out, no label. */
internal fun early(check: CinemaOnly.Check, today: Long) = check.state == CinemaOnly.EARLY && check.digitalDay.let { it == null || today < it }

internal fun saysInTheaters(check: CinemaOnly.Check, now: Long, today: Long) =
    hidden(check, now, today) && check.opens.let { it != null && it <= today }

/**
 * What a film's card says of its release ([CinemaOnly.mark]): "In Theaters Only" once it has opened ([CinemaOnly.Check.opens]),
 * "Upcoming" before, while it's [hidden]; "In Theaters · Stream Available" with a good copy ([CinemaOnly.EARLY]). null: none.
 */
internal fun releaseWord(check: CinemaOnly.Check?, now: Long, today: Long): Int? = when {
    check != null && early(check, today) -> R.string.in_theaters_stream
    check == null || !hidden(check, now, today) -> null
    check.opens.let { it != null && it <= today } -> R.string.in_cinemas
    else -> R.string.notify_upcoming
}

/**
 * The first day TMDB's `release_dates` [answer] has the film in theaters (types 2 and 3; a premiere, type 1, isn't): in
 * [region], else anywhere. null: none listed.
 */
internal fun opensOn(answer: JSONObject?, region: String): Long? {
    val days = answer?.optJSONArray("results").objects().flatMap { country ->
        country.optJSONArray("release_dates").objects().filter { it.optInt("type") in 2..3 }
            .mapNotNull { r -> epochDay(r.optString("release_date"))?.let { country.optString("iso_3166_1") to it } }
    }
    return days.filter { it.first == region }.ifEmpty { days }.minOfOrNull { it.second }
}

/**
 * Whether any country's home release (TMDB types 4–6) has come by [today] (owner 2026-12-19: one still to come doesn't count):
 * one good copy then makes a film in theaters [CinemaOnly.EARLY].
 */
internal fun homeAnywhere(answer: JSONObject?, today: Long): Boolean = answer?.optJSONArray("results").objects().any { country ->
    country.optJSONArray("release_dates").objects().any { r ->
        r.optInt("type") in 4..6 && epochDay(r.optString("release_date")).let { it != null && it <= today }
    }
}

/** Calendar days from [today] to [digitalDay] (both days since 1970, today the TV's own); null past [CinemaOnly.COUNTDOWN_DAYS]. */
internal fun countdownDays(digitalDay: Long, today: Long): Long? =
    maxOf(digitalDay - today, 0L).let { if (it <= CinemaOnly.COUNTDOWN_DAYS) it else null } // boxes 0..14 only: cached

/**
 * What a card compares to know its date line's words changed: the countdown's days left (negative), else the date itself.
 * A plain number: a card bound again with the same words allocates nothing.
 */
internal fun streamingKey(digitalDay: Long, today: Long): Long =
    maxOf(digitalDay - today, 0L).let { if (it <= CinemaOnly.COUNTDOWN_DAYS) -1 - it else digitalDay }

/**
 * The first moment of the TV's calendar [day] (days since 1970) in its time zone: midnight under the clock's offset before
 * or after a change near it, whichever is the earlier moment already on that day. Where clocks skip midnight (Chile, Cuba,
 * Lebanon) the day starts at the change, 01:00; where they go back at midnight, at the second midnight.
 */
internal fun localMidnight(day: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
    val utc = day * CinemaOnly.DAY_MS
    val before = utc - zone.getOffset(utc - CinemaOnly.DAY_MS / 2)
    val after = utc - zone.getOffset(utc + CinemaOnly.DAY_MS / 2)
    val first = minOf(before, after)
    return if ((first + zone.getOffset(first)).floorDiv(CinemaOnly.DAY_MS) >= day) first else maxOf(before, after)
}

/** An add-on served from this TV (a local server), which the checks don't ask. */
internal fun onThisDevice(url: String) =
    runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().let { it == "127.0.0.1" || it == "localhost" }

/**
 * Each add-on's stream count in turn ([answers]; one that throws failed), stopping at the first with any. null (unknown)
 * when none was asked or one failed without another having streams.
 */
internal fun streamCount(answers: List<() -> Int>): Int? {
    if (answers.isEmpty()) return null
    var unknown = false
    for (answer in answers) {
        val n = runCatching(answer).getOrNull()
        if (n == null) unknown = true else if (n > 0) return n
    }
    return if (unknown) null else 0
}

/**
 * Each add-on's good-copy groups in turn ([answers]; one that throws failed), the same group from two counted once, stopping
 * once [need] agree. null (unknown) when none was asked or one failed and fewer were found.
 */
internal fun groupCount(answers: List<() -> Set<String>>, need: Int): Int? {
    if (answers.isEmpty()) return null
    val groups = HashSet<String>()
    var unknown = false
    for (answer in answers) {
        val found = runCatching(answer).getOrNull()
        if (found == null) unknown = true else { groups += found; if (groups.size >= need) return groups.size }
    }
    return if (unknown) null else groups.size
}

/** What TMDB's release dates say on a day. */
internal enum class Release { UNDATED, UNRELEASED, CINEMAS, OUT, OTHER }

/**
 * TMDB's `release_dates` [answer] on [today] (the TV's calendar day): [Release.OUT] when a digital, physical or TV date (types
 * 4–6) in [region] is today or before (owner 2026-12-18: a film streaming abroad but only in theaters here is in theaters;
 * a country TMDB lists no dates for goes by any country's); [Release.UNDATED] with no dates, [Release.UNRELEASED] with only future dates,
 * or before it opens in [region] ([opensOn]) though a premiere or another country's run has begun (owner 2026-12-17: a film
 * two days into its run abroad and a day before its US one was asked of the add-ons, and shown). [Release.CINEMAS] when an
 * opening in [region] (types 2–3; a country with none: any theatrical date anywhere, types 1–3) falls in the last
 * [CinemaOnly.THEATRICAL_DAYS], so a late opening abroad doesn't start the window again; else [Release.OTHER]. With the first digital date still to come. null: no data.
 */
internal fun release(answer: JSONObject?, today: Long, region: String = Tmdb.region): Pair<Release, Long?>? {
    val theatrical = mutableListOf<Long>()
    val here = mutableListOf<Long>() // its openings in [region]
    val home = mutableListOf<Long>()
    val homeHere = mutableListOf<Long>() // its home dates in [region]
    var regionListed = false
    val countries = answer?.optJSONArray("results") ?: return null
    var listed = false
    for (i in 0 until countries.length()) {
        val country = countries.optJSONObject(i)
        val dates = country?.optJSONArray("release_dates") ?: return null
        if (dates.length() > 0) listed = true
        val own = country.optString("iso_3166_1") == region
        if (own && dates.length() > 0) regionListed = true
        dates.objects().forEach { r ->
            val day = epochDay(r.optString("release_date")) ?: return@forEach
            when (r.optInt("type")) {
                1 -> theatrical += day
                2, 3 -> { theatrical += day; if (own) here += day }
                4, 5, 6 -> { home += day; if (own) homeHere += day }
            }
        }
    }
    if (!listed) return Release.UNDATED to null
    if (theatrical.isEmpty() && home.isEmpty()) return null // unrecognised data
    val homes = if (regionListed) homeHere else home
    val next = homes.filter { it > today }.minOrNull()
    return when {
        homes.any { it <= today } -> Release.OUT
        theatrical.none { it <= today } || opensOn(answer, region)?.let { it > today } == true -> Release.UNRELEASED
        here.ifEmpty { theatrical }.any { it >= today - CinemaOnly.THEATRICAL_DAYS } -> Release.CINEMAS
        else -> Release.OTHER
    } to next
}

/**
 * A recent film ([year]) is hidden before any listed release and while it's only in cinemas, by TMDB's dates alone (owner
 * 2026-12-17: an add-on's "ready" copy of a film in its first week brought it back to Home), until a home date is reached,
 * unless the add-ons have a good copy of one in theaters ([CinemaOnly.EARLY], owner 2026-12-18: WEB-DL, WEBRip or Blu-ray).
 * A film with no dates at all goes by any ready copy. [streams]: the add-ons' answer for a need (0:
 * any ready copy; else the agreeing good-copy groups, owner 2026-12-19: one with a home date reached anywhere ([homeAnywhere]),
 * else two), null when unknown. Returns the state and TMDB's next digital date, or null for an old film (not checked).
 */
internal fun judge(year: Int?, thisYear: Int, answer: JSONObject?, today: Long, region: String = Tmdb.region, streams: (need: Int) -> Int?): Pair<String, Long?>? {
    if (!recent(year, thisYear)) return null
    val (release, digital) = release(answer, today, region) ?: return CinemaOnly.OPEN to null
    return when (release) {
        Release.OUT -> CinemaOnly.OUT
        Release.UNRELEASED -> CinemaOnly.HIDDEN
        Release.CINEMAS -> { // unknown: its dates hide it
            val need = if (homeAnywhere(answer, today)) 1 else 2
            if ((streams(need) ?: 0) >= need) CinemaOnly.EARLY else CinemaOnly.HIDDEN
        }
        Release.OTHER -> CinemaOnly.OPEN
        Release.UNDATED -> when (streams(0)) {
            null -> CinemaOnly.OPEN
            0 -> CinemaOnly.HIDDEN
            else -> CinemaOnly.OUT
        }
    } to digital
}

/**
 * How long after [now] a verdict is checked again: every few hours, and never later than the TV's midnight starting TMDB's
 * digital date, when TMDB's rule turns the film out.
 */
internal fun nextIn(check: CinemaOnly.Check, now: Long): Long {
    val flip = check.digitalDay?.let(::localMidnight) ?: Long.MAX_VALUE
    return minOf(CinemaOnly.RECHECK_MS, flip - now).coerceAtLeast(60_000L) // never at once again: a minute at least
}

/**
 * A routine timer pushed up to 10% later by the film's own id, so films first checked together (the first Home after an
 * update, a wake) don't all ask the add-ons again in the same minute. Never past a streaming date's midnight ([nextIn]).
 * A [retry] after an add-on didn't answer ([CinemaOnly.SECOND_ASK_MS]) is spread too: films failed together, one rate limit.
 */
internal fun spread(id: String, delayMs: Long, retry: Boolean = false) =
    if (delayMs < CinemaOnly.RECHECK_MS && !(retry && delayMs >= CinemaOnly.SECOND_ASK_MS)) delayMs
    else delayMs + (((id.hashCode() * -1640531535).toLong() and 0xffffffffL) * (delayMs / 10) ushr 32) // the hash mixed: ids differ by a letter

/**
 * The timer after a check that replaced [was]: [nextIn], but within [CinemaOnly.SECOND_ASK_MS] when it just hid the film, or
 * hid it because an add-on didn't answer ([unknown]: a timeout or an error is no word on a copy, so not four hours of one).
 */
internal fun recheckIn(was: CinemaOnly.Check?, check: CinemaOnly.Check, now: Long, unknown: Boolean = false) =
    if (check.state == CinemaOnly.HIDDEN && (unknown || was?.state != CinemaOnly.HIDDEN)) minOf(CinemaOnly.SECOND_ASK_MS, nextIn(check, now))
    else nextIn(check, now)

/**
 * Whether the title page asks about its film now: when it's [due], or hidden in theaters ([saysInTheaters]'s opening day come)
 * by a verdict over [CinemaOnly.PAGE_RECHECK_MS] old, so a copy Sources lists isn't kept from the page for hours.
 */
internal fun pageAsks(check: CinemaOnly.Check, now: Long, today: Long) = due(check, now) ||
    (check.state == CinemaOnly.HIDDEN && check.opens.let { it != null && it <= today } && now - check.at >= CinemaOnly.PAGE_RECHECK_MS)

/**
 * Whether a re-arm ([CinemaOnly.recheck], a screen coming back) sets a new timer [delayMs] away, given what the film's timer
 * has [left] (null: none, or it has fired): only when it would fire sooner. A just-hidden film's one-hour ask stays; a timer
 * behind the clock after a sleep (it counts awake time only) is pulled forward to the streaming date's midnight.
 */
internal fun rearms(left: Long?, delayMs: Long) = left == null || delayMs < left

/**
 * Whether a verdict is checked again at [now]; one dated after [now] (the clock was ahead) is. An out one only while slated,
 * or with no slate (saved before slates, by an older rule): its next check writes one.
 */
internal fun due(check: CinemaOnly.Check, now: Long) =
    (check.state != CinemaOnly.OUT || check.slate?.slated != false) && (check.at > now || now >= check.at + nextIn(check, check.at))

/**
 * TMDB's `release_dates` [answer] as a [CinemaOnly.Slate] on [today]: the US dates when the US lists any, else every
 * country's. Out once a home date (types 4–6) is reached; slated with one to come, in theaters (types 1–3 in the last
 * [CinemaOnly.THEATRICAL_DAYS] or later) with it TBD, or with no dates at all. Not slated with only an old theatrical run.
 */
internal fun slateOf(answer: JSONObject?, today: Long): CinemaOnly.Slate {
    val markets = slateMarkets(answer)
    fun days(types: IntRange) = markets.flatMap { m ->
        m.optJSONArray("release_dates").objects().filter { it.optInt("type") in types }.mapNotNull { epochDay(it.optString("release_date")) }
    }
    val home = days(4..6)
    val theatrical = days(1..3)
    val next = home.filter { it > today }.minOrNull()
    val slated = answer != null && home.none { it <= today } && !garbled(markets) && // a date unread: never announced from it
        (next != null || theatrical.isEmpty() || theatrical.any { it >= today - CinemaOnly.THEATRICAL_DAYS })
    return CinemaOnly.Slate(slated, next, opensOn(answer, "US"))
}

/** The countries whose dates make a film's slate: the US when it lists any, else all. */
private fun slateMarkets(answer: JSONObject?): List<JSONObject> {
    val countries = answer?.optJSONArray("results").objects()
    return countries.filter { it.text("iso_3166_1") == "US" && it.optJSONArray("release_dates")?.length() ?: 0 > 0 }.ifEmpty { countries }
}

/** A date in [markets] that can't be read: what they say is unknown. */
private fun garbled(markets: List<JSONObject>) =
    markets.any { m -> m.optJSONArray("release_dates").objects().any { epochDay(it.optString("release_date")) == null } }

/** "2026-01-12T00:00:00.000Z" as a UTC epoch day, or null. */
internal fun epochDay(date: String): Long? = runCatching { java.time.LocalDate.parse(date.take(10)).toEpochDay() }.getOrNull()
