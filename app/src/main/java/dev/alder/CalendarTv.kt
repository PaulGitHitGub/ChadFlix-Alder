package dev.alder

import android.content.Context
import org.json.JSONObject

/** The TV Calendar's filters, kept apart from the movie ones: whose shows, the window and a TV genre. */
internal data class TvFilters(val watching: Boolean = true, val month: Boolean = false, val genre: Int = 0) {
    fun save(c: Context) = HomeStyle.setShowing(c, "Movies", "tvcalendar", JSONObject()
        .put("watching", watching).put("month", month).put("genre", genre).toString())

    companion object {
        fun read(c: Context) = runCatching {
            val j = JSONObject(HomeStyle.showing(c, "Movies", "tvcalendar", "{}"))
            TvFilters(j.optBoolean("watching", true), j.optBoolean("month"), j.optInt("genre"))
        }.getOrDefault(TvFilters())
    }
}

/**
 * One TV Calendar entry: a show's first episode on a date and how many more it drops that day ([more]), with what TMDB's kept
 * answers say of it (its network, series art, the episode's synopsis, a confirmed finale).
 */
internal class CalShow(val episode: TvEpisode, val more: Int, val title: String?, val network: String?, val backdrop: String?,
                       val overview: String?, val finale: Boolean, val watching: Boolean,
                       val opens: TvEpisode = episode) { // OK's episode: the day's first unwatched one when progress is known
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
internal fun calShows(episodes: List<TvEpisode>, progress: List<ShowProgress>, premieres: Boolean, genre: Int,
                      known: MutableMap<Any, Any> = HashMap()): List<CalShow> {
    fun kept(url: String) = Http.savedAnswer(url, maxAgeMs = SIX_HOURS)?.let { runCatching { JSONObject(it) }.getOrNull() }
    val shows = HashMap<Int, JSONObject?>()
    val seasons = HashMap<Pair<Int, Int>, JSONObject?>()
    // A show and date already worked out for the page ([known], Unit: left out) is taken as it was: a later batch reads only its new ones.
    fun show(drop: List<TvEpisode>): CalShow? {
        val sorted = drop.sortedWith(compareBy({ it.season }, { it.number }))
        val e = sorted.first()
        // The profile's watch point on this show, if it's being watched: OK opens the day's first episode after it.
        val at = progress.find { it.id == e.show || it.id == "tmdb:${e.tmdb}" }
        val opens = at?.let { w -> sorted.firstOrNull { it.after(w) } } ?: e
        val tv = shows.getOrPut(e.tmdb) { kept(Tmdb.exploreUrl("tv/${e.tmdb}", mapOf("append_to_response" to "external_ids"))) }
        if (genre != 0 && tv?.optJSONArray("genres").objects().none { it.optInt("id") == genre }) return null
        val row = seasons.getOrPut(e.tmdb to e.season) { kept(Tmdb.seasonUrl(e.tmdb, e.season)) }
            ?.optJSONArray("episodes").objects().firstOrNull { it.optInt("episode_number") == e.number }
        return CalShow(e, drop.size - 1, e.title ?: row?.text("name")?.takeUnless { "://" in it }, tv?.optJSONArray("networks")?.optJSONObject(0)?.text("name"),
            tv?.text("backdrop_path")?.let { "https://image.tmdb.org/t/p/w1280$it" }, row?.text("overview"),
            row?.optString("episode_type") == "finale", at != null, opens)
    }
    return episodes.filter { !premieres || it.number == 1 }.groupBy { it.tmdb to it.day }.values.mapNotNull { drop ->
        known.getOrPut(Triple(drop[0].tmdb, drop[0].day, drop.size)) { show(drop) ?: Unit } as? CalShow
    }
}

/** A watched show's place: its episode, and whether that episode is still to finish ([open]: under way, or queued next). */
internal data class ShowProgress(val id: String, val season: Int, val episode: Int, val open: Boolean)

/**
 * Worker thread only. The watching shows' places, by Library's resume rule (an episode stopped past its credits is watched),
 * in [watchingShows]' order: Shows I'm Watching reads on by place in it, so a reorder counts as a change too.
 */
internal fun showProgress(library: List<JSONObject>, now: Long): List<ShowProgress> {
    val items = library.associateBy { it.optString("_id") }
    return watchingShows(library, now).map { w ->
        val item = items[w.id]
        val state = item?.optJSONObject("state")
        // Mark Watched moves the show on to the next episode and Mark Unwatched points at that one: neither started (0, unflagged).
        val next = state != null && state.optLong("timeOffset") == 0L && state.optInt("flaggedWatched") == 0
        ShowProgress(w.id, w.season, w.episode, w.pending || next || item != null && Library.resumeAt(item, Library.savedVideoId(item)) > 0)
    }
}

/** Not watched yet at [p]: past its episode, or that episode itself while it's unfinished or queued. */
internal fun TvEpisode.after(p: ShowProgress) = season > p.season || season == p.season && (number > p.episode || p.open && number == p.episode)
