package dev.alder

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * ChadFlix: films still only in cinemas stay out of Home's rows and Search's catalogue until they can be streamed; typing
 * a title in Search still finds them. A film is hidden only when TMDB and the stream add-ons agree ([judge]); anything
 * missing or unknown shows it. Verdicts are kept on disk per profile by IMDb id and applied when a row is built, so a card
 * never leaves a row on screen; the checks run on one low-priority thread once Home has drawn ([start]).
 */
object CinemaOnly {
    // ---------- The tunables, all here ----------
    /** A theatrical date (TMDB types 1–3) this many days back, or later, puts a film in cinemas. */
    internal const val THEATRICAL_DAYS = 150L
    /** A digital, physical or TV date (types 4–6) up to this many days ahead (UTC) already counts as out. */
    internal const val HOME_SLACK_DAYS = 1L
    /** A hidden film, or one not known yet, is checked again after this long, and on the day before TMDB's digital date. */
    internal const val RECHECK_MS = 4 * 3600_000L
    /** A first empty answer only marks a film ([EMPTY]); it's hidden when the add-ons are still empty this long after. */
    internal const val SECOND_ASK_MS = 3600_000L
    /** A hidden verdict not checked again for this long (the app was closed) shows the film until it is. */
    internal const val STALE_MS = 48 * 3600_000L
    /** Each stream add-on's wait; one that doesn't answer in time makes the film "unknown", so it shows. */
    internal const val SOURCES_WAIT_MS = 15_000
    /** Only films from this year or the last are checked; older ones skip everything. */
    internal const val RECENT_YEARS = 1

    internal const val HIDDEN = "cinema" // TMDB says only in cinemas and the add-ons had nothing twice
    internal const val EMPTY = "empty" // shown: TMDB says only in cinemas and the add-ons had nothing once
    internal const val OUT = "out" // streamable: never checked again
    internal const val OPEN = "open" // shown, and checked again later
    internal const val DAY_MS = 24 * 3600_000L

    /** One film's verdict: [state], TMDB's first digital date still to come (UTC epoch day), when it was checked. */
    internal class Check(val state: String, val digitalDay: Long?, val at: Long, val tmdb: Int = 0, val year: Int = 0)

    private val checks = ConcurrentHashMap<String, Check>()
    private val byTmdb = ConcurrentHashMap<Int, String>()
    private val asked: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap()) // queued or running
    private val timers = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val pending = mutableListOf<Pair<String, Int>>() // asked before [start]; guarded by this
    private val queued = AtomicInteger()
    @Volatile private var dirty = false
    @Volatile private var profile: String? = null
    @Volatile private var sources: ((String) -> List<Addon>)? = null
    /** How many hidden films have been shown again: a row built before a change is built again, not kept. */
    @Volatile var unhidden = 0
        private set
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "chadflix-cinema").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }

    /** The title page's own checks ([lookup]): a thread of their own, so neither the queue nor the app's pool waits on an add-on. */
    val titlePage: java.util.concurrent.Executor by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "chadflix-cinema-page").apply { isDaemon = true } }
    }

    /**
     * A profile's verdicts are its sign-in's: a profile number removed and taken again by another account (or signed in
     * again) starts afresh. Hashed, so the key never lands in a file name.
     */
    internal fun owner(profileId: String, authKey: String) = "$profileId:${Integer.toHexString(authKey.hashCode())}"

    internal fun file(owner: String) = "chadflix:cinema-only:$owner" // a name for [Http.keep], not a request

    /** This profile's verdicts from disk, once; off the main thread, before the first row is built from disk. */
    fun load(profileId: String, authKey: String) {
        val who = owner(profileId, authKey)
        if (who == profile) return
        val kept = runCatching { JSONObject(Http.savedAnswer(file(who)) ?: "{}") }.getOrDefault(JSONObject())
        val now = System.currentTimeMillis()
        synchronized(this) {
            if (who == profile) return
            // Another profile: its own add-ons made its verdicts, so none carry over; a check still running for the last one is dropped.
            profile = who
            sources = null
            timers.values.forEach { it.cancel(false) }
            timers.clear(); checks.clear(); byTmdb.clear(); asked.clear(); pending.clear()
            dirty = false
            kept.keys().forEach { id ->
                val c = kept.optJSONObject(id) ?: return@forEach
                val check = Check(c.optString("s"), c.optLong("d").takeIf { it > 0 }, c.optLong("at"), c.optInt("t"), c.optInt("y"))
                if (now - check.at > 365 * DAY_MS) return@forEach
                checks[id] = check
                if (check.tmdb > 0 && id.startsWith("tt")) byTmdb[check.tmdb] = id
            }
        }
    }

    /** Whether a row leaves this film out. Memory only: safe on the main thread. */
    fun hides(id: String) = checks[id]?.let { hidden(it, System.currentTimeMillis()) } == true
    fun hidesTmdb(id: Int) = byTmdb[id]?.let(::hides) == true

    /**
     * Whether the title page says "In Cinemas", and the film's poster cards are marked: from the first empty answer
     * ([marked]), a step before rows hide it. [id] an IMDb id or Search's catalogue's "tmdb:<id>". Memory only.
     */
    fun marks(id: String): Boolean {
        val key = id.removePrefix("tmdb:").takeIf { it != id }?.toIntOrNull()?.let { byTmdb[it] ?: id } ?: id
        return checks[key]?.let { marked(it, System.currentTimeMillis()) } == true
    }

    /** Marks [card] when its film [marks]: the one place a card gets the mark ([MediaCardView.markCorner] draws it). */
    internal fun mark(card: MediaCardView, type: String, id: String) {
        if (type == "movie" && marks(id)) card.markCorner(card.context.getString(R.string.in_cinemas))
    }

    /** The title page's words for a film it [marks]: "In Cinemas", or "In Cinemas · Streaming From 12 Jan" when TMDB has a date. */
    fun line(context: Context, id: String): String? {
        val check = checks[id]?.takeIf { marked(it, System.currentTimeMillis()) } ?: return null
        val cinemas = context.getString(R.string.in_cinemas)
        val day = check.digitalDay ?: return cinemas
        val locale = java.util.Locale.getDefault()
        val utc = java.util.TimeZone.getTimeZone("UTC")
        val date = java.util.Date(day * DAY_MS)
        val format = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)
            .apply { timeZone = utc }
        val words = context.getString(R.string.streaming_from, format.format(date))
        val dayOfMonth = java.util.Calendar.getInstance(utc).apply { time = date }.get(java.util.Calendar.DAY_OF_MONTH)
        // Italian elides "dal" before 1, 8 and 11 ("dall'8 gen"); French says "1er".
        val said = when {
            locale.language == "it" && dayOfMonth in listOf(1, 8, 11) -> words.replace("dal ", "dall'")
            locale.language == "fr" && dayOfMonth == 1 -> words.replace(" 1 ", " 1er ")
            else -> words
        }
        return cinemas + Screen.DOT + said
    }

    /** Checks the recent films in a row being built that have no verdict yet, or one due again. Cheap: safe on the main thread. */
    fun note(metas: List<Meta>) {
        val year = thisYear()
        metas.forEach { m -> if (m.type == "movie" && m.id.startsWith("tt")) ask(m.id, m.year?.take(4)?.toIntOrNull() ?: return@forEach, year) }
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
        val check = checks[id]
        if (check != null && !due(check, System.currentTimeMillis())) return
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
            sources = { imdb ->
                val own = Stremio.addons(authKey).filter { it.providesStreams }
                val lent = Profiles.streamLenders(app).flatMap { lender ->
                    (Stremio.savedAddons(lender.authKey) ?: Stremio.addons(lender.authKey)).filter { it.shareable }
                }
                StreamsResolver.mergeStreamAddons(own, lent, "movie", imdb).filter { !it.official && !onThisDevice(it.transportUrl) }
            }
            pending.toList().also { pending.clear() }
        }
        // Hidden films first, so one that can be streamed now is back before anything else is asked; the rest when due.
        val now = System.currentTimeMillis()
        val due = mutableListOf<Pair<String, Int>>()
        checks.forEach { (id, c) ->
            if (c.state != HIDDEN) return@forEach
            if (due(c, now)) due += id to c.year else later(id, c.year, c.at + nextIn(c, c.at) - now)
        }
        val waitingIds = waiting.mapTo(HashSet()) { it.first }
        val dueIds = due.mapTo(HashSet()) { it.first }
        due.forEach { (id, year) -> if (id in waitingIds || asked.add(id)) queue(id, year) }
        waiting.forEach { (id, year) -> if (id !in dueIds) queue(id, year) }
    }

    /**
     * The title page's own film, which no row may have asked about: checked now when it has no verdict or one is due.
     * Blocking: off the main thread. Returns the page's line after the check.
     */
    fun lookup(context: Context, authKey: String, profileId: String, id: String, year: Int?): String? {
        start(context, authKey, profileId)
        val y = year ?: return null
        if (!recent(y, thisYear())) { forget(id); return null }
        val check = checks[id]
        if ((check == null || due(check, System.currentTimeMillis())) && asked.add(id)) {
            try { check(id, y) } finally { asked.remove(id) }
            onWorker {} // saved with the others once the queue drains
        }
        return line(context, id)
    }

    /** Runs a job on the worker; the verdicts are saved once, when the queue has drained. */
    private fun onWorker(job: () -> Unit) {
        queued.incrementAndGet()
        worker.execute {
            runCatching(job)
            if (queued.decrementAndGet() == 0 && dirty) save()
        }
    }

    private fun queue(id: String, year: Int) = onWorker { try { check(id, year) } finally { asked.remove(id) } }

    /** [id]'s next check, after [delayMs]: a timer that replaces any earlier one, so each film has one. */
    private fun later(id: String, year: Int, delayMs: Long) {
        timers.put(id, worker.schedule({ if (asked.add(id)) queue(id, year) }, delayMs, TimeUnit.MILLISECONDS))?.cancel(false)
    }

    private fun forget(id: String) {
        val gone = checks.remove(id) ?: return
        timers.remove(id)?.cancel(false)
        if (gone.state == HIDDEN) unhidden++
        dirty = true
    }

    private fun check(asked: String, year: Int) {
        val mine = profile
        if (!recent(year, thisYear())) return synchronized(this) { if (profile == mine) forget(asked) }
        val now = System.currentTimeMillis()
        // Search's catalogue asks by TMDB id; the IMDb id the add-ons need is looked up only for a film TMDB puts in cinemas.
        val tmdbId = asked.removePrefix("tmdb:").takeIf { it != asked }
        var imdb = if (tmdbId == null) asked else null
        val answer = Tmdb.releaseDates(tmdbId ?: asked)
        val (state, digital) = judge(year, thisYear(), answer, now / DAY_MS, emptyBefore(checks[asked], now)) {
            imdb = imdb ?: Tmdb.movieImdb(tmdbId!!.toInt())
            imdb?.let { countStreams(it) }
        } ?: return
        val key = imdb ?: asked
        val check = Check(state, digital, now, answer?.optInt("id") ?: 0, year)
        synchronized(this) {
            if (profile != mine) return // the profile changed while this was asked
            if (checks[key]?.state == HIDDEN && state != HIDDEN) unhidden++
            checks[key] = check
            if (key != asked) checks.remove(asked)
            if (check.tmdb > 0 && key.startsWith("tt")) byTmdb[check.tmdb] = key
            dirty = true
            if (state == OUT) timers.remove(key)?.cancel(false) else later(key, year, nextIn(check, now))
        }
    }

    /** The add-ons' stream count for a film; null when unknown. */
    private fun countStreams(imdb: String): Int? = streamCount(runCatching { sources?.invoke(imdb) }.getOrNull().orEmpty().map { addon ->
        {
            val s = addon.streams("movie", imdb, allowTorrents = true, timeoutMs = SOURCES_WAIT_MS, missingIsEmpty = false)
            s.playable.size + s.torrents + s.links
        }
    })

    internal fun save() {
        val profileId = profile ?: return
        dirty = false
        val all = JSONObject()
        checks.forEach { (id, c) ->
            all.put(id, JSONObject().put("s", c.state).put("at", c.at).put("y", c.year).putOpt("d", c.digitalDay)
                .apply { if (c.tmdb > 0) put("t", c.tmdb) })
        }
        if (profile == profileId) Http.keep(file(profileId), null, all.toString())
    }

    private fun thisYear() = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
}

/** Whether a film from [year] is recent enough to be checked at all. */
internal fun recent(year: Int?, thisYear: Int) = year != null && year >= thisYear - CinemaOnly.RECENT_YEARS

/** Whether a verdict is fresh at [now]: checked within [CinemaOnly.STALE_MS], and not by a clock that was ahead. */
internal fun fresh(check: CinemaOnly.Check, now: Long) = check.at <= now && now - check.at < CinemaOnly.STALE_MS

/** Whether a verdict hides its film at [now]: hidden, and [fresh]. */
internal fun hidden(check: CinemaOnly.Check, now: Long) = check.state == CinemaOnly.HIDDEN && fresh(check, now)

/** Whether a verdict marks its film at [now] ([CinemaOnly.marks]): one empty answer or more, and [fresh]. */
internal fun marked(check: CinemaOnly.Check, now: Long) =
    (check.state == CinemaOnly.HIDDEN || check.state == CinemaOnly.EMPTY) && fresh(check, now)

/** Whether the add-ons already had nothing for this film at least [CinemaOnly.SECOND_ASK_MS] before [now]. */
internal fun emptyBefore(check: CinemaOnly.Check?, now: Long) =
    check != null && (check.state == CinemaOnly.EMPTY || check.state == CinemaOnly.HIDDEN) && now - check.at >= CinemaOnly.SECOND_ASK_MS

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

/** What TMDB's release dates say on a day. */
internal enum class Release { CINEMAS, OUT, OTHER }

/**
 * TMDB's `release_dates` [answer] on [today] (UTC epoch day): [Release.OUT] when a digital, physical or TV date (types 4–6) in
 * any country is on or before tomorrow; else [Release.CINEMAS] when a theatrical date (types 1–3) falls in the last
 * [CinemaOnly.THEATRICAL_DAYS] or later; else [Release.OTHER]. With the first digital date still to come. null: no data.
 */
internal fun release(answer: JSONObject?, today: Long): Pair<Release, Long?>? {
    val theatrical = mutableListOf<Long>()
    val home = mutableListOf<Long>()
    answer?.optJSONArray("results").objects().forEach { country ->
        country.optJSONArray("release_dates").objects().forEach { r ->
            val day = epochDay(r.optString("release_date")) ?: return@forEach
            when (r.optInt("type")) { 1, 2, 3 -> theatrical += day; 4, 5, 6 -> home += day }
        }
    }
    if (theatrical.isEmpty() && home.isEmpty()) return null
    val next = home.filter { it > today + CinemaOnly.HOME_SLACK_DAYS }.minOrNull()
    return when {
        home.any { it <= today + CinemaOnly.HOME_SLACK_DAYS } -> Release.OUT
        theatrical.any { it >= today - CinemaOnly.THEATRICAL_DAYS } -> Release.CINEMAS
        else -> Release.OTHER
    } to next
}

/**
 * The rule: a recent film ([year]) is hidden only when TMDB says it's only in cinemas and [streams] (the add-ons' count,
 * null when unknown) is 0 for the second time ([emptyBefore]); the first time it's [CinemaOnly.EMPTY], shown. Returns the
 * state and TMDB's next digital date, or null for an old film (not checked).
 */
internal fun judge(year: Int?, thisYear: Int, answer: JSONObject?, today: Long, emptyBefore: Boolean, streams: () -> Int?): Pair<String, Long?>? {
    if (!recent(year, thisYear)) return null
    val (release, digital) = release(answer, today) ?: return CinemaOnly.OPEN to null
    return when (release) {
        Release.OUT -> CinemaOnly.OUT
        Release.OTHER -> CinemaOnly.OPEN
        Release.CINEMAS -> when (streams()) {
            null -> CinemaOnly.OPEN
            0 -> if (emptyBefore) CinemaOnly.HIDDEN else CinemaOnly.EMPTY
            else -> CinemaOnly.OUT
        }
    } to digital
}

/**
 * How long after [now] a verdict is checked again: an hour after a first empty answer, else every few hours, and never
 * later than the day before TMDB's digital date, when TMDB's rule turns the film out.
 */
internal fun nextIn(check: CinemaOnly.Check, now: Long): Long {
    val every = if (check.state == CinemaOnly.EMPTY) CinemaOnly.SECOND_ASK_MS else CinemaOnly.RECHECK_MS
    val flip = check.digitalDay?.let { (it - CinemaOnly.HOME_SLACK_DAYS) * CinemaOnly.DAY_MS } ?: Long.MAX_VALUE
    return minOf(every, flip - now)
}

/** Whether a verdict is checked again at [now]; one dated after [now] (the clock was ahead) is. */
internal fun due(check: CinemaOnly.Check, now: Long) =
    check.state != CinemaOnly.OUT && (check.at > now || now >= check.at + nextIn(check, check.at))

/** "2026-01-12T00:00:00.000Z" as a UTC epoch day, or null. */
internal fun epochDay(date: String): Long? = runCatching {
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC"); isLenient = false }
        .parse(date.take(10))!!.time / CinemaOnly.DAY_MS
}.getOrNull()
