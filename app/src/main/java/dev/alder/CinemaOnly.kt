package dev.alder

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * ChadFlix: films still only in cinemas stay out of Home's rows and Search's catalogue until they can be streamed; typing
 * a title in Search still finds them. A film is hidden only when TMDB and the stream add-ons agree ([judge]); anything
 * missing or unknown shows it. Verdicts are kept on disk by IMDb id and applied when a row is built, so a card never
 * leaves a row on screen; the checks run on one low-priority thread once Home has drawn ([start]).
 */
object CinemaOnly {
    // ---------- The tunables, all here ----------
    /** A theatrical date (TMDB types 1–3) this many days back, or later, puts a film in cinemas. */
    internal const val THEATRICAL_DAYS = 150L
    /** A digital, physical or TV date (types 4–6) up to this many days ahead (UTC) already counts as out. */
    internal const val HOME_SLACK_DAYS = 1L
    /** A hidden film, or one not known yet, is checked again after this long… */
    internal const val RECHECK_MS = 4 * 3600_000L
    /** …and this often from the day its digital date makes TMDB call it out, so a day-and-date film comes back at once. */
    internal const val RELEASE_DAY_RECHECK_MS = 3600_000L
    /** Each stream add-on's wait; one that doesn't answer in time makes the film "unknown", so it shows. */
    internal const val SOURCES_WAIT_MS = 15_000
    /** A film once found with sources is never hidden again; false checks it again like an unknown one. */
    internal const val SOURCED_IS_FINAL = true
    /** Only films from this year or the last are checked; older ones skip everything. */
    internal const val RECENT_YEARS = 1

    internal const val HIDDEN = "cinema" // TMDB says only in cinemas and the add-ons have nothing
    internal const val OUT = "out" // streamable: never checked again
    internal const val OPEN = "open" // shown, and checked again later
    internal const val DAY_MS = 24 * 3600_000L

    /** One film's verdict: [state], TMDB's first digital date still to come (UTC epoch day), when it was checked. */
    internal class Check(val state: String, val digitalDay: Long?, val at: Long, val tmdb: Int = 0)

    private const val FILE = "chadflix:cinema-only" // a name for [Http.keep], not a request
    private val checks = ConcurrentHashMap<String, Check>()
    private val byTmdb = ConcurrentHashMap<Int, String>()
    private val asked: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap()) // newKeySet is API 24
    private val pending = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
    @Volatile private var loaded = false
    @Volatile private var sources: ((String) -> List<Addon>)? = null
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "chadflix-cinema").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }

    /** Last time's verdicts from disk, once; off the main thread, before the first row is built from disk. */
    fun load() {
        if (loaded) return
        val now = System.currentTimeMillis()
        runCatching {
            val kept = JSONObject(Http.savedAnswer(FILE) ?: "{}")
            kept.keys().forEach { id ->
                val c = kept.optJSONObject(id) ?: return@forEach
                val check = Check(c.optString("s"), c.optLong("d").takeIf { it > 0 }, c.optLong("at"), c.optInt("t"))
                if (now - check.at > 365 * DAY_MS) return@forEach
                checks[id] = check
                if (check.tmdb > 0) byTmdb[check.tmdb] = id
            }
        }
        loaded = true
    }

    /** Whether a row leaves this film out. Memory only: safe on the main thread. */
    fun hides(id: String) = checks[id]?.state == HIDDEN
    fun hidesTmdb(id: Int) = byTmdb[id]?.let(::hides) == true

    /** The title page's words for a hidden film: "In Cinemas", or "In Cinemas · Streaming From 12 Jan" when TMDB has a date. */
    fun line(context: Context, id: String): String? {
        val check = checks[id]?.takeIf { it.state == HIDDEN } ?: return null
        val cinemas = context.getString(R.string.in_cinemas)
        val day = check.digitalDay ?: return cinemas
        val locale = java.util.Locale.getDefault()
        val format = java.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        return cinemas + Screen.DOT + context.getString(R.string.streaming_from, format.format(java.util.Date(day * DAY_MS)))
    }

    /** Checks the recent films in a row being built that have no verdict yet, or one due again. Cheap: safe on the main thread. */
    fun note(metas: List<Meta>) = metas.forEach { m ->
        if (m.type == "movie" && m.id.startsWith("tt")) ask(m.id, m.year?.take(4)?.toIntOrNull() ?: return@forEach)
    }

    /** [note] for Search's catalogue: TMDB's own results, by TMDB id. */
    fun noteTmdb(titles: List<JSONObject>) = titles.forEach { t ->
        val id = t.optInt("id").takeIf { it > 0 } ?: return@forEach
        val year = t.text("release_date")?.take(4)?.toIntOrNull() ?: return@forEach
        ask(byTmdb[id] ?: "tmdb:$id", year)
    }

    private fun ask(id: String, year: Int) {
        if (!recent(year, thisYear())) return
        val check = checks[id]
        if (check != null && !due(check, System.currentTimeMillis())) return
        if (!asked.add(id)) return
        if (sources == null) pending += id to year else worker.execute { check(id, year) }
    }

    /** Once Home has drawn: the checks may start, with the add-ons the source list would ask for this profile. */
    fun start(context: Context, authKey: String) {
        val app = context.applicationContext
        sources = { imdb ->
            val own = runCatching { Stremio.addons(authKey).filter { it.providesStreams } }.getOrDefault(emptyList())
            val lent = Profiles.streamLenders(app).flatMap { lender ->
                runCatching { (Stremio.savedAddons(lender.authKey) ?: Stremio.addons(lender.authKey)).filter { it.shareable } }.getOrDefault(emptyList())
            }
            StreamsResolver.mergeStreamAddons(own, lent, "movie", imdb)
        }
        val waiting = synchronized(pending) { pending.toList().also { pending.clear() } }
        waiting.forEach { (id, year) -> worker.execute { check(id, year) } }
    }

    private fun check(asked: String, year: Int) {
        val now = System.currentTimeMillis()
        val imdb = if (asked.startsWith("tmdb:")) Tmdb.movieImdb(asked.removePrefix("tmdb:").toInt()) ?: return else asked
        checks[imdb]?.let { if (!due(it, now)) return } // already checked by its IMDb id from a row
        val answer = Tmdb.releaseDates(imdb)
        val (state, digital) = judge(year, thisYear(), answer, now / DAY_MS) { streamCount(imdb) } ?: return
        val check = Check(state, digital, now, answer?.optInt("id") ?: 0)
        checks[imdb] = check
        if (check.tmdb > 0) byTmdb[check.tmdb] = imdb
        save()
        if (state != OUT) worker.schedule({ check(imdb, year) }, nextIn(check, now), TimeUnit.MILLISECONDS)
    }

    /** Streams from every add-on the source list would ask, stopping at the first that has any; null: one failed or none asked. */
    private fun streamCount(imdb: String): Int? {
        val addons = runCatching { sources?.invoke(imdb) }.getOrNull().orEmpty()
        if (addons.isEmpty()) return null
        var unknown = false
        for (addon in addons) {
            val s = runCatching { addon.streams("movie", imdb, allowTorrents = true, timeoutMs = SOURCES_WAIT_MS) }.getOrNull()
            if (s == null) unknown = true
            else (s.playable.size + s.torrents + s.links).takeIf { it > 0 }?.let { return it }
        }
        return if (unknown) null else 0
    }

    private fun save() {
        val all = JSONObject()
        checks.forEach { (id, c) ->
            all.put(id, JSONObject().put("s", c.state).put("at", c.at).putOpt("d", c.digitalDay).apply { if (c.tmdb > 0) put("t", c.tmdb) })
        }
        Http.keep(FILE, null, all.toString())
    }

    private fun thisYear() = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
}

/** Whether a film from [year] is recent enough to be checked at all. */
internal fun recent(year: Int?, thisYear: Int) = year != null && year >= thisYear - CinemaOnly.RECENT_YEARS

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
 * null when unknown) is 0. Returns the state and TMDB's next digital date, or null for an old film (not checked).
 */
internal fun judge(year: Int?, thisYear: Int, answer: JSONObject?, today: Long, streams: () -> Int?): Pair<String, Long?>? {
    if (!recent(year, thisYear)) return null
    val (release, digital) = release(answer, today) ?: return CinemaOnly.OPEN to null
    return when (release) {
        Release.OUT -> CinemaOnly.OUT
        Release.OTHER -> CinemaOnly.OPEN
        Release.CINEMAS -> when (streams()) {
            null -> CinemaOnly.OPEN
            0 -> CinemaOnly.HIDDEN
            else -> if (CinemaOnly.SOURCED_IS_FINAL) CinemaOnly.OUT else CinemaOnly.OPEN
        }
    } to digital
}

/** How long after [now] a verdict is checked again: hourly from the day its digital date turns it out, else every few hours. */
internal fun nextIn(check: CinemaOnly.Check, now: Long): Long {
    val flip = check.digitalDay?.let { (it - CinemaOnly.HOME_SLACK_DAYS) * CinemaOnly.DAY_MS }
    return if (flip != null && now >= flip) CinemaOnly.RELEASE_DAY_RECHECK_MS
        else minOf(CinemaOnly.RECHECK_MS, (flip ?: Long.MAX_VALUE) - now)
}

internal fun due(check: CinemaOnly.Check, now: Long) = check.state != CinemaOnly.OUT && now >= check.at + nextIn(check, check.at)

/** "2026-01-12T00:00:00.000Z" as a UTC epoch day, or null. */
internal fun epochDay(date: String): Long? = runCatching {
    java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC"); isLenient = false }
        .parse(date.take(10))!!.time / CinemaOnly.DAY_MS
}.getOrNull()
