package dev.alder

import android.content.Context
import org.json.JSONObject

/** The TV Calendar's filters, kept apart from the movie ones: whose shows, the window, empty dates and a TV genre. */
internal data class TvFilters(val watching: Boolean = true, val month: Boolean = false, val days: Boolean = true, val genre: Int = 0) {
    fun save(c: Context) = HomeStyle.setShowing(c, "Movies", "tvcalendar", JSONObject()
        .put("watching", watching).put("month", month).put("days", days).put("genre", genre).toString())

    companion object {
        fun read(c: Context) = runCatching {
            val j = JSONObject(HomeStyle.showing(c, "Movies", "tvcalendar", "{}"))
            TvFilters(j.optBoolean("watching", true), j.optBoolean("month"), j.optBoolean("days", true), j.optInt("genre"))
        }.getOrDefault(TvFilters())
    }
}

/**
 * One TV Calendar entry: a show's first episode on a date and how many more it drops that day ([more]), with what TMDB's kept
 * answers say of it (its network, series art, the episode's synopsis, a confirmed finale).
 */
internal class CalShow(val episode: TvEpisode, val more: Int, val title: String?, val network: String?, val backdrop: String?,
                       val overview: String?, val finale: Boolean, val watching: Boolean) {
    val key get() = episode.key
    val day get() = episode.day
    val count get() = 1 + more
    val poster get() = episode.path?.let { "https://image.tmdb.org/t/p/w342$it" } // [TvEpisode.path] is TMDB's path only

    /** "Series Premiere" for S1 E1, "Season Premiere" for a later E1, "Finale" only when TMDB says so; else none. */
    val event get() = when {
        episode.number == 1 -> if (episode.season == 1) R.string.cal_series_premiere else R.string.cal_season_premiere
        finale -> R.string.cal_finale
        else -> 0
    }
}

/**
 * Worker thread only. [episodes] as the Calendar shows them: All Upcoming TV only premieres, one entry per show and date, the
 * TV genre applied. What [TvReleases] read is still kept ([Http.savedAnswer]): nothing is asked of the network here.
 */
internal fun calShows(episodes: List<TvEpisode>, watching: Set<String>, premieres: Boolean, genre: Int): List<CalShow> {
    fun kept(url: String) = Http.savedAnswer(url, maxAgeMs = SIX_HOURS)?.let { runCatching { JSONObject(it) }.getOrNull() }
    val shows = HashMap<Int, JSONObject?>()
    val seasons = HashMap<Pair<Int, Int>, JSONObject?>()
    return episodes.filter { !premieres || it.number == 1 }.groupBy { it.tmdb to it.day }.values.mapNotNull { drop ->
        val e = drop.minWith(compareBy({ it.season }, { it.number }))
        val tv = shows.getOrPut(e.tmdb) { kept(Tmdb.exploreUrl("tv/${e.tmdb}", mapOf("append_to_response" to "external_ids"))) }
        if (genre != 0 && tv?.optJSONArray("genres").objects().none { it.optInt("id") == genre }) return@mapNotNull null
        val row = seasons.getOrPut(e.tmdb to e.season) { kept(Tmdb.seasonUrl(e.tmdb, e.season)) }
            ?.optJSONArray("episodes").objects().firstOrNull { it.optInt("episode_number") == e.number }
        CalShow(e, drop.size - 1, e.title ?: row?.text("name")?.takeUnless { "://" in it }, tv?.optJSONArray("networks")?.optJSONObject(0)?.text("name"),
            tv?.text("backdrop_path")?.let { "https://image.tmdb.org/t/p/w1280$it" }, row?.text("overview"),
            row?.optString("episode_type") == "finale", e.show in watching || "tmdb:${e.tmdb}" in watching)
    }
}
