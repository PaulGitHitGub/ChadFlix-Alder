package dev.alder

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal data class ReleaseWindow(val start: LocalDate, val month: Boolean = false, val day: LocalDate? = null) {
    val first = day ?: start
    val last = day ?: if (month) minOf(start.plusDays(6), start.withDayOfMonth(start.lengthOfMonth())) else start.plusDays(6)
    fun step(delta: Int, today: LocalDate): ReleaseWindow {
        if (delta > 0 && month && last.dayOfMonth == last.lengthOfMonth()) return this
        val next = if (delta > 0) last.plusDays(1) else start.minusDays(7)
        return copy(start = maxOf(today, next), day = null)
    }
}

internal data class ReleaseFilters(
    val popular: Boolean = true, val theatrical: Boolean = false,
    val genre: Int = 0, val watchlists: Boolean = false, val us: Boolean = true, val month: Boolean = false,
    val foreign: Boolean = false, // Lesser-Known Foreign Films: Show; by default hidden ([known])
) {
    val type get() = if (theatrical) 3 else 4
    val label get() = if (theatrical) R.string.cal_theatrical else R.string.cal_home

    val popularAtHome get() = popular && us && !theatrical && genre == 0 && !watchlists

    /** Rule C (owner 2026-12-16) requires a poster and popularity/votes of 10/50 for US At Home defaults, 5/25 elsewhere. */
    fun admits(art: Boolean, popularity: Double, votes: Int) = when {
        !popular -> true
        !art -> false
        popularAtHome -> popularity >= 10 || votes >= 50
        else -> popularity >= 5 || votes >= 25
    }

    /**
     * Lesser-Known Foreign Films hidden (owner 2026-12-15): a film not in English stays only with TMDB popularity of
     * [FOREIGN_BAR] or more. Popularity, not votes: an unreleased film has none. No language ("xx") counts as English.
     */
    fun known(language: String?, popularity: Double) = foreign || language == null || language == "en" || language == "xx" ||
        popularity >= FOREIGN_BAR

    fun params(window: ReleaseWindow, page: Int) = buildMap {
        if (us) put("region", "US")
        put("with_release_type", type.toString())
        put("release_date.gte", window.first.toString())
        put("release_date.lte", window.last.toString())
        put("include_adult", "false")
        put("include_video", "false")
        put("sort_by", "popularity.desc")
        put("page", page.toString())
        if (popularAtHome) {
            put("without_genres", "10770")
            put("primary_release_date.gte", window.start.minusDays(365).toString())
        }
        if (genre != 0) put("with_genres", genre.toString())
    }

    fun save(c: Context) = HomeStyle.setShowing(c, "Movies", "calendar", JSONObject()
        .put("popular", popular).put("theatrical", theatrical).put("genre", genre).put("lists", watchlists)
        .put("us", us).put("month", month).put("foreign", foreign).toString())

    companion object {
        /**
         * From TMDB's US calendar, Oct 2026 to Feb 2027 (read Dec 15): 25 keeps Godzilla Minus Zero (50), Hope (54), La bola
         * negra (36) and The Shadow's Edge (25), 11 of the 84 foreign films Popular Movies Only lets through; most regional
         * releases with a handful of votes sit below it.
         */
        const val FOREIGN_BAR = 25.0

        fun read(c: Context) = runCatching {
            val j = JSONObject(HomeStyle.showing(c, "Movies", "calendar", "{}"))
            // An earlier build's "All Releases" preset is Popular Movies Only turned off.
            ReleaseFilters(j.optBoolean("popular", j.optString("preset") != "ALL"), j.optBoolean("theatrical"),
                j.optInt("genre"), j.optBoolean("lists"), j.optBoolean("us", true), j.optBoolean("month"), j.optBoolean("foreign"))
        }.getOrDefault(ReleaseFilters())
    }
}

internal data class ReleaseMovie(val meta: Meta, val day: LocalDate, val popularity: Double, var imdb: String?) {
    val key = meta.id to day
    private var length: String? = null
    private var cert: String? = null
    var noted = false // its details read while it was selected: its dates noted for Notify Me ([CinemaOnly.noteDates])
    var cast: List<CastMember>? = null // the first five of its details' credits ([withDetails]), for the Calendar's faces
    /** Design B's facts: year and first genre at once, then length and US certificate from the details ([withDetails]). */
    val facts get() = listOfNotNull(meta.year, meta.genres.firstOrNull(), length, cert).joinToString(HomeStyle.SEP)
    fun withDetails(d: MovieDetails) {
        cert = d.cert
        length = d.length
        cast = d.cast
    }
    val rowFacts get() = listOfNotNull(meta.year, meta.genres.joinToString(", ").ifEmpty { null })
}

/**
 * Worker thread: what a film's details give the Calendar ([ReleaseMovie.withDetails]): its US certificate, length, the first five
 * of its cast (read no further) and its IMDb id.
 */
internal class MovieDetails(d: JSONObject) {
    val cert = d.optJSONObject("release_dates")?.optJSONArray("results").objects().firstOrNull { it.text("iso_3166_1") == "US" }
        ?.optJSONArray("release_dates").objects().firstNotNullOfOrNull { it.text("certification") }
    val length = d.optInt("runtime").takeIf { it > 0 }?.let { runtime(it.toLong()) }
    val cast = d.optJSONObject("credits")?.optJSONArray("cast").let { all ->
        (0 until (all?.length() ?: 0)).asSequence().mapNotNull { all?.optJSONObject(it) }.mapNotNull {
            parseCastMember(it.text("name"), photo = it.text("profile_path")?.let { p -> "https://image.tmdb.org/t/p/w185$p" })
        }.take(5).toList()
    }
    val imdb = d.releaseImdb()
}

internal fun releaseDay(text: String): LocalDate? =
    if (text.length != 10) null else runCatching { LocalDate.parse(text) }.getOrNull()

// Discover's regional date is provisional. An actual event record takes precedence, never a worldwide date.
internal fun confirmsRelease(details: JSONObject, day: LocalDate, type: Int, us: Boolean = true): Boolean? {
    val markets = details.optJSONObject("release_dates")?.optJSONArray("results") ?: return null
    return markets.objects().any { market ->
        (!us || market.text("iso_3166_1") == "US") && market.optJSONArray("release_dates").objects().any {
            it.optInt("type") == type && releaseDay(it.optString("release_date").substringBefore('T')) == day
        }
    }
}

internal fun JSONObject.releaseImdb() = (optJSONObject("external_ids")?.text("imdb_id") ?: this.text("imdb_id"))
    ?.takeIf { it.startsWith("tt") && it.length > 2 && it.substring(2).all(Char::isDigit) }

internal fun ReleaseFilters.movie(t: JSONObject, window: ReleaseWindow, names: Map<Int, String>,
                                 watched: Set<String>, details: (Int) -> JSONObject?): ReleaseMovie? {
    val id = t.optString("id").toIntOrNull()?.takeIf { it > 0 } ?: return null
    if (t.opt("adult") != false || t.optBoolean("video") || (t.text("title") ?: t.text("original_title")) == null) return null
    val day = releaseDay(t.optString("release_date"))?.takeIf { it in window.first..window.last } ?: return null
    val popularity = t.optDouble("popularity", 0.0)
    if (!admits(t.text("poster_path")?.startsWith('/') == true, popularity, t.optInt("vote_count"))) return null
    if (!known(t.text("original_language")?.lowercase(), popularity)) return null
    val genres = t.optJSONArray("genre_ids").items()
    if (genre != 0 && genre !in genres) return null
    // Music alone or with Documentary. Keep music dramas and other mixed genres.
    if (popularAtHome && 10402 in genres && genres.all { it == 10402 || it == 99 }) return null
    val record = details(id)
    if (record != null && (record.optInt("id", id) != id || record.opt("adult") != false || record.optBoolean("video") ||
            confirmsRelease(record, day, type, us) == false)) return null
    val imdb = record?.releaseImdb()
    val key = "tmdb:$id"
    if (watchlists && key !in watched && imdb !in watched) return null
    // A reissue's regional date isn't its production year.
    return ReleaseMovie(discoverMeta(t, key, true, names, record?.text("release_date")), day, popularity, imdb)
        .apply { record?.let { withDetails(MovieDetails(it)) } } // details already kept: the length and certificate at once
}

internal fun releaseOrder(movies: List<ReleaseMovie>): List<ReleaseMovie> {
    val titles = java.text.Collator.getInstance()
    val byName = compareBy<ReleaseMovie, String>(titles) { it.meta.name }.thenBy { it.meta.id }
    val popular = compareByDescending<ReleaseMovie> { it.popularity }.then(byName)
    return movies.distinctBy { it.key }.sortedWith(compareBy<ReleaseMovie> { it.day }.then(popular))
}

internal data class ReleasePage(val movies: List<ReleaseMovie> = emptyList(), val next: Int = 1, val last: Int = 500,
    val found: Boolean = false, val failed: Boolean = false, val staleHours: Long? = null, val partialLists: Boolean = false) {
    val more get() = next <= last
    val weekCount get() = movies.size.takeUnless { more || failed || staleHours != null }
}

internal const val RELEASE_HOUR = 3600_000L
internal fun releaseCacheUsable(age: Long, offline: Boolean) = age in 0..(if (offline) 48 else 24) * RELEASE_HOUR

internal object Releases {
    @Volatile private var retryAt = 0L
    // The Movies preview and open calendar must never queue behind the genre rows, or hold them up.
    // Queue every tap so the last week always gets a slot. Superseded weeks exit before HTTP.
    private val calls = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
        allowCoreThreadTimeOut(true)
    }

    internal fun fetch(url: String, deadline: Long, current: () -> Boolean): JSONObject {
        val timeout = minOf(6000L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())).toInt()
        if (timeout <= 0 || !current()) throw TimeoutException()
        val call = calls.submit<JSONObject> {
            if (!current()) throw TimeoutException()
            request(url, timeout)
        }
        return try { call.get(timeout.toLong(), TimeUnit.MILLISECONDS) } finally { call.cancel(true) }
    }

    private fun request(url: String, timeout: Int): JSONObject {
        check(System.currentTimeMillis() >= retryAt)
        var retry: String? = null
        val body = try {
            Http.get(url, strict = true, timeoutMs = timeout, onOpen = {
                if (it.responseCode == 429) retry = it.getHeaderField("Retry-After")
            })
        } catch (e: HttpError) {
            if (e.code == 429) retryAt = releaseRetryAt(retry, System.currentTimeMillis())
            throw e
        }
        return JSONObject(body).also { Http.keep(url, null, body) }
    }

    fun details(movie: ReleaseMovie, refresh: Boolean): JSONObject {
        val id = movie.meta.id.substringAfter(':').toInt()
        val url = ExploreCatalogue.movieDetailsUrl(id)
        if (!refresh) Http.savedAnswer(url, maxAgeMs = 24 * RELEASE_HOUR)?.let { return JSONObject(it) }
        return request(url, 6000)
    }

    fun load(c: Context, window: ReleaseWindow, filters: ReleaseFilters, before: ReleasePage = ReleasePage(),
             refresh: Boolean = false, deadline: Long = System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
             current: () -> Boolean): ReleasePage {
        val names = HomeStyle.genres(true).associate { it.first to HomeStyle.genreName(c, it.second) }
        val tracked = mutableSetOf<String>()
        var partial = false
        // Recover evicted mappings only for the opt-in filter. Reserve at least 8 seconds for Discover.
        val findDeadline = deadline - TimeUnit.SECONDS.toNanos(8)
        var lookups = 0
        if (filters.watchlists) for (list in Settings.watchlists(c).all()) for (item in list.items) {
            if (item.type != "movie" || !tracked.add(item.id) || !item.id.startsWith("tt")) continue
            if (!current() || System.nanoTime() >= deadline) return before.copy(failed = true)
            val id = runCatching {
                val url = Tmdb.findUrl(item.id)
                val found = Http.savedAnswer(url)?.let(::JSONObject)
                    ?: if (lookups < 3 && item.id.length > 2 && item.id.drop(2).all(Char::isDigit) && System.nanoTime() < findDeadline) {
                        lookups++
                        fetch(url, findDeadline, current)
                    } else null
                found?.optJSONArray("movie_results")?.optJSONObject(0)?.optInt("id")
            }.getOrNull()
            if (id == null || id <= 0) partial = true else tracked += "tmdb:$id"
        }
        var result = before.copy(failed = false, partialLists = partial)
        val target = result.movies.size + 20
        // At most three provider pages per snapshot. Further pages replace it on explicit Next.
        val end = ((before.next - 1) / 3 + 1) * 3
        while (result.more && result.next <= end && result.movies.size < target && current()) {
            val url = Tmdb.exploreUrl("discover/movie", filters.params(window, result.next))
            val saved = Http.savedAnswerWithAge(url)
            val cached = saved?.let { runCatching { JSONObject(it.first) }.getOrNull() }
            var stale = result.staleHours
            val answer = if (!refresh && cached != null && releaseCacheUsable(saved.second, false)) cached else try {
                fetch(url, deadline, current)
            } catch (_: Exception) {
                if (cached == null || !releaseCacheUsable(saved.second, true)) return result.copy(failed = true)
                stale = maxOf(stale ?: 0, saved.second / RELEASE_HOUR)
                cached
            }
            val rows = answer.optJSONArray("results") ?: return result.copy(failed = true)
            val films = rows.objects().take(20).mapNotNull { row ->
                filters.movie(row, window, names, tracked) { id ->
                    Http.savedAnswer(ExploreCatalogue.movieDetailsUrl(id), maxAgeMs = 24 * RELEASE_HOUR)
                        ?.let { runCatching { JSONObject(it) }.getOrNull() }
                }
            }
            result = ReleasePage(releaseOrder(result.movies + films), result.next + 1,
                answer.optInt("total_pages", 1).coerceIn(0, 500), result.found || rows.length() > 0,
                staleHours = stale, partialLists = partial)
            if (stale != null) break
        }
        return result
    }

    /**
     * [from] (page 1 on, or nothing read yet) with the rest of its pages, for the week's count (the Movies tile, Show 12 Movies):
     * at most [COUNT_PAGES], all within one ten-second budget. null when it fails, runs out of time, is stale or has more past that.
     */
    fun whole(c: Context, window: ReleaseWindow, filters: ReleaseFilters, from: ReleasePage, current: () -> Boolean): ReleasePage? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var page = from
        while (page.more && !page.failed && page.staleHours == null && page.next <= COUNT_PAGES && current())
            page = load(c, window, filters, page, deadline = deadline, current = current)
        return page.takeIf { it.weekCount != null && current() }
    }

    private const val COUNT_PAGES = 15
}

internal fun releaseRetryAt(header: String?, now: Long): Long {
    val seconds = header?.trim()?.toLongOrNull()
    if (seconds != null) return now + seconds.coerceIn(1, 86400) * 1000
    val date = runCatching { java.time.ZonedDateTime.parse(header, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME) }.getOrNull()
    return date?.toInstant()?.toEpochMilli()?.takeIf { it > now } ?: now + 60_000
}
