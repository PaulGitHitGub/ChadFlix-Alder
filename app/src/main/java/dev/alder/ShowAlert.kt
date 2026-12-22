package dev.alder

import org.json.JSONObject

/** An explicit profile choice. No entry means use the ordinary watching rule. */
internal data class ShowAlert(val id: String, val tmdb: String?, val name: String, val path: String?,
                              val muted: Boolean, val since: Long) {
    val key get() = "show:$id"
    val status get() = if (muted) R.string.show_muted else R.string.show_followed
    fun matches(show: String, alias: String? = null) = id == show || tmdb == show || alias != null && (id == alias || tmdb == alias)
    fun card() = NotifyFilm(key, name, since, path = path, show = this)

    fun json() = JSONObject().put("id", id).putOpt("tmdb", tmdb).put("name", name).putOpt("path", path)
        .put("muted", muted).put("since", since)

    companion object {
        fun read(j: JSONObject) = ShowAlert(j.getString("id"), j.text("tmdb"), j.getString("name"), j.text("path"),
            j.getBoolean("muted"), j.getLong("since")).also {
            require(NotifyFilm.validId(it.id) && (it.tmdb == null || it.tmdb.startsWith("tmdb:") && NotifyFilm.validId(it.tmdb)))
            require(it.path == null || notifyPoster("https://image.tmdb.org/t/p/w342" + it.path) != null)
        }
    }
}

internal fun NotifyList.showAlert(id: String, tmdb: String? = null) = shows.find { it.matches(id, tmdb) }

internal fun NotifyList.toggleShow(title: WatchTitle, tmdb: String?, watching: Boolean, now: Long): NotifyList {
    require(title.type == "series" && NotifyFilm.validId(title.id))
    val alias = tmdb?.takeIf { it.startsWith("tmdb:") && NotifyFilm.validId(it) }
    showAlert(title.id, alias)?.let { return copy(shows = shows - it) }
    val name = title.name.trim().takeIf { it.isNotEmpty() && "://" !in it }?.take(240) ?: title.id
    val choice = ShowAlert(title.id, alias, name, notifyPoster(title.poster), watching, localEpochDay(now))
    return copy(shows = shows + choice)
}

internal data class EpisodeTarget(val id: String, val watching: WatchingShow?, val follow: ShowAlert?) {
    // TMDB gives dates, not times. Following never announces the backlog already on the calendar.
    fun accepts(e: TvEpisode) = (follow == null || e.day.toEpochDay() > follow.since) && watching?.newToViewer(e) != false
    /** An episode [accepts] took, still waiting for a copy: earlier ones watched since don't drop it. */
    fun awaits(e: TvEpisode) = (follow == null || e.day.toEpochDay() > follow.since) && watching?.ahead(e) != false
}

internal fun NotifyList.targets(library: List<JSONObject>, automatic: Boolean, now: Long): List<EpisodeTarget> {
    val watching = watchingShows(library, now)
    val followed = shows.filterNot { it.muted }.map { choice ->
        EpisodeTarget(choice.id, watching.find { choice.matches(it.id) }, choice)
    }
    if (!automatic) return followed
    return followed + watching.filter { showAlert(it.id) == null }.map { EpisodeTarget(it.id, it, null) }
}
