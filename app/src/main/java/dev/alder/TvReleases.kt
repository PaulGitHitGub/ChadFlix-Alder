package dev.alder

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.TimeUnit

internal data class WatchingShow(val id: String, val season: Int, val episode: Int, val pending: Boolean, val last: Long) {
    fun newToViewer(e: TvEpisode) = e.day.toEpochDay() >= localEpochDay(last) && ahead(e)
    /** Not reached yet, whenever the show was last watched. */
    fun ahead(e: TvEpisode) = e.season > season || e.season == season && (e.number > episode || pending && e.number == episode)
}

// A completed episode with no known successor still counts on a returning show. TMDB excludes finished series.
internal fun watchingShows(library: List<JSONObject>, now: Long): List<WatchingShow> = library.mapNotNull { item ->
    val id = item.optString("_id")
    val state = item.optJSONObject("state") ?: return@mapNotNull null
    if (item.optString("type") != "series" || !NotifyFilm.validId(id) || state.optBoolean("noNotif") ||
        item.optBoolean("removed") && !item.optBoolean("temp")) return@mapNotNull null
    val video = state.text("video_id")?.takeIf { it.startsWith("$id:") } ?: return@mapNotNull null
    val (s, e) = episodeNumbers(video.removePrefix("tmdb:")) ?: return@mapNotNull null
    val last = runCatching { Instant.parse(state.optString("lastWatched")).toEpochMilli() }.getOrNull() ?: return@mapNotNull null
    if (s == 0 || now - last !in 0..90 * CinemaOnly.DAY_MS ||
        state.optLong("timeOffset") <= 0 && state.optInt("timesWatched") <= 0 && state.text("watched") == null) return@mapNotNull null
    WatchingShow(id, s, e, Library.nextEpisodePending(item), last)
}.sortedByDescending { it.last }.distinctBy { it.id }

internal data class TvEpisode @JvmOverloads constructor(val show: String, val tmdb: Int, val name: String, val path: String?,
    val season: Int, val number: Int, val title: String?, val day: LocalDate, val runtime: Int = 0) { // TMDB's minutes, 0 unknown
    val key get() = "episode:$tmdb:$season:$number"
}

internal data class TvPage(val episodes: List<TvEpisode> = emptyList(), val next: Int = 1, val offset: Int = 0,
    val last: Int = 500, val failed: Boolean = false, val day: LocalDate? = null) {
    val more get() = next <= last
}

// The Dates menu steps by week, but All Upcoming TV reads and shows premieres through month end.
internal val ReleaseWindow.premiereEnd: LocalDate
    get() = if (month && day == null) start.withDayOfMonth(start.lengthOfMonth()) else last

/** Worker thread only. Reuse the movie calendar's bounded calls, 429 handling and hashed disk cache. */
internal class TvReleases(private val genre: Int = 0, private val current: () -> Boolean) {
    var since = 0L // the Calendar's Refresh: six-hour answers kept before then read again (once: later slices reuse them)
    private var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)

    private fun get(url: String, age: Long = SIX_HOURS): JSONObject {
        check(current() && System.nanoTime() < deadline)
        val fresh = if (since > 0 && age == SIX_HOURS) minOf(age, System.currentTimeMillis() - since) else age
        return Http.savedAnswer(url, maxAgeMs = fresh)?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: Releases.fetch(url, deadline, current)
    }

    // At most one find, one show and one season per series. Dates from next/last and season premieres
    // also cover a season whose full episode list TMDB hasn't published yet.
    fun episodes(show: String, window: ReleaseWindow): List<TvEpisode> {
        val id = if (imdbMovie.matches(show)) get(Tmdb.findUrl(show), 30 * CinemaOnly.DAY_MS)
            .optJSONArray("tv_results")?.optJSONObject(0)?.optInt("id")
            else show.removePrefix("tmdb:").toIntOrNull()
        if (id == null || id <= 0) return emptyList()
        val tv = get(Tmdb.exploreUrl("tv/$id", mapOf("append_to_response" to "external_ids")))
        if (tv.optInt("id") != id || tv.opt("adult") != false || tv.text("status") in listOf("Ended", "Canceled") ||
            imdbMovie.matches(show) && tv.releaseImdb()?.let { it != show } == true) return emptyList()
        val name = (tv.text("name") ?: tv.text("original_name"))?.takeUnless { "://" in it }?.take(240) ?: return emptyList()
        val path = notifyPoster("https://image.tmdb.org/t/p/w342" + tv.text("poster_path"))
        val events = linkedMapOf<String, TvEpisode>()
        fun add(row: JSONObject?, premiere: Boolean = false) {
            val day = releaseDay(row?.optString("air_date").orEmpty()) ?: return
            if (day !in window.first..window.last || row == null) return
            val s = row.optInt("season_number")
            val n = if (premiere) 1 else row.optInt("episode_number")
            if (s <= 0 || n <= 0) return
            val title = if (premiere) null else row.text("name")?.takeUnless { "://" in it }?.take(240)
            val runtime = row.optInt("runtime").takeIf { it > 0 } ?: tv.optJSONArray("episode_run_time")?.optInt(0) ?: 0
            val e = TvEpisode(tv.releaseImdb() ?: show, id, name, path, s, n, title, day, runtime)
            events[e.key] = e
        }
        val seasons = tv.optJSONArray("seasons").objects().filter { it.optInt("season_number") > 0 }
        seasons.forEach { add(it, true) }
        add(tv.optJSONObject("last_episode_to_air"))
        add(tv.optJSONObject("next_episode_to_air"))
        // A long hiatus needs no season download on every visit to My Lists.
        val last = releaseDay(tv.optJSONObject("last_episode_to_air")?.optString("air_date").orEmpty())
        val next = releaseDay(tv.optJSONObject("next_episode_to_air")?.optString("air_date").orEmpty())
        if (events.isEmpty() && last != null && last < window.first && (next == null || next > window.last)) return emptyList()
        val season = events.values.maxOfOrNull { it.season } ?: seasons.filter {
            releaseDay(it.optString("air_date"))?.let { day -> day <= window.last } == true
        }.maxOfOrNull { it.optInt("season_number") }
        if (season != null) {
            val details = try { get(Tmdb.seasonUrl(id, season)) } catch (e: Exception) {
                if (events.isEmpty()) throw e
                return events.values.toList()
            }
            if (details.optInt("season_number") == season) details.optJSONArray("episodes").objects().forEach { add(it) }
        }
        return events.values.toList()
    }

    /** Discover ranks series by popularity, not premiere date. Finish each day before admitting anything later. */
    fun upcoming(window: ReleaseWindow, before: TvPage): TvPage {
        val day = before.day ?: window.first
        val page = load(window.copy(day = day), before = before)
        return if (page.more || page.failed || day == window.premiereEnd) page else TvPage(page.episodes, day = day.plusDays(1))
    }

    /** Pass this profile's library for Watching, null for popular TV. Pass the previous result to continue. */
    fun load(window: ReleaseWindow, library: List<JSONObject>? = null, before: TvPage = TvPage()): TvPage {
        if (!before.more || !current()) return before
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var page = before.copy(failed = false)
        try {
            val shows = if (library != null) {
                page = page.copy(last = 1)
                watchingShows(library, System.currentTimeMillis()).map { it.id }
            } else {
                val params = mutableMapOf("air_date.gte" to window.first.toString(),
                    "air_date.lte" to window.last.toString(), "include_adult" to "false",
                    "sort_by" to "popularity.desc", "page" to page.next.toString())
                if (genre != 0) params["with_genres"] = genre.toString()
                val discover = get(Tmdb.exploreUrl("discover/tv", params))
                page = page.copy(last = discover.getInt("total_pages").coerceIn(0, 500))
                discover.getJSONArray("results").objects().filter { it.opt("adult") == false && it.optInt("id") > 0 }
                    .map { "tmdb:${it.optInt("id")}" }
            }
            for (show in shows.drop(page.offset).take(TV_BATCH)) {
                val found = episodes(show, window)
                page = page.copy(episodes = (page.episodes + found).distinctBy { it.key }.sortedBy { it.day }, offset = page.offset + 1)
            }
            if (page.offset >= shows.size) page = page.copy(next = page.next + 1, offset = 0)
        } catch (_: Exception) { return page.copy(failed = true) }
        return page
    }
}

internal const val TV_BATCH = 4
