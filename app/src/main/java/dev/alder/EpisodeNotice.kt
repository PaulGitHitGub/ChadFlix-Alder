package dev.alder

import android.content.SharedPreferences
import org.json.JSONObject
import java.time.LocalDate

internal const val EPISODE_ALERTS = "episodeAlerts"

internal fun episodeCheckDue(prefs: SharedPreferences, profile: String, now: Long, followed: Boolean = false) =
    (followed || prefs.getBoolean("$EPISODE_ALERTS@$profile", true)) && now - prefs.getLong("$NOTIFY_KEY:batch@$profile", 0) !in 0 until SIX_HOURS

/** Kept apart from film subscriptions so neither movie probes nor inventory changes touch TV.
 * Retain dismissals longer than the seven-day air window, including across restarts. */
internal data class EpisodeNotice @JvmOverloads constructor(val episode: TvEpisode, val at: Long, val unread: Boolean = true,
    val removed: Boolean = false, val next: Int = 0) { // [next]: while waiting, which add-on to ask first
    fun card() = NotifyFilm(episode.key, episode.name, at, path = episode.path, day = episode.day.toEpochDay(),
        match = at, attempt = at, checked = at, alerted = true, unread = unread, episode = episode)

    fun json() = with(episode) {
        JSONObject().put("show", show).put("tmdb", tmdb).put("name", name).putOpt("path", path)
            .put("season", season).put("number", number).putOpt("title", title).put("day", day.toEpochDay())
            .putOpt("runtime", runtime.takeIf { it > 0 })
            .put("at", at).put("unread", unread).put("removed", removed).putOpt("next", next.takeIf { it > 0 })
    }

    companion object {
        fun read(j: JSONObject): EpisodeNotice {
            val e = TvEpisode(j.getString("show"), j.getInt("tmdb"), j.getString("name"), j.text("path"),
                j.getInt("season"), j.getInt("number"), j.text("title"), LocalDate.ofEpochDay(j.getLong("day")), j.optInt("runtime"))
            require(NotifyFilm.validId(e.show) && e.tmdb > 0 && e.season > 0 && e.number > 0)
            require(e.path == null || notifyPoster("https://image.tmdb.org/t/p/w342" + e.path) != null)
            return EpisodeNotice(e, j.getLong("at"), j.getBoolean("unread"), j.getBoolean("removed"), j.optInt("next").coerceAtLeast(0))
        }
    }
}

internal fun NotifyList.withEpisodes(found: List<TvEpisode>, now: Long): NotifyList {
    val kept = episodes.filter { now - it.at <= 30 * CinemaOnly.DAY_MS }
    val known = kept.mapTo(mutableSetOf()) { it.episode.key }
    val fresh = found.filter { e ->
        // Check both IDs on arrival, even if the library only knew one of them at selection time.
        shows.none { it.muted && it.matches(e.show, "tmdb:${e.tmdb}") } && known.add(e.key)
    }
    return copy(episodes = kept + fresh.map { EpisodeNotice(it, now) })
}

internal fun NotifyList.readEpisode(key: String, remove: Boolean = false) = copy(episodes = episodes.map {
    if (it.episode.key == key) it.copy(unread = false, removed = remove || it.removed) else it
})
