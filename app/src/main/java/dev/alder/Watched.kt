package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * ChadFlix: films this profile has watched: finished here ([Library.finished]) or logged on its Letterboxd account (the
 * Stremboxd diary). Discovery leaves them out where it leaves out films only in cinemas ([leftOut]); everywhere else their
 * cards say "Watched" ([CinemaOnly.mark]). Looked up in memory at a row build; the diary is read on a thread of its own and
 * kept per profile. Letterboxd not connected or failing: ChadFlix's own state only.
 */
internal object Watched {
    @Volatile private var here: Set<String> = emptySet() // IMDb ids of films finished in ChadFlix
    @Volatile private var logged: Set<String> = emptySet() // IMDb ids in the Letterboxd diary
    @Volatile private var owner: String? = null
    /** Search's catalogue asks by TMDB id: the watched films' TMDB ids, found once each ([Tmdb.movieTmdb], kept on disk). */
    private val tmdb = ConcurrentHashMap<String, Int>()
    @Volatile private var tmdbWatched: Set<Int> = emptySet()
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "chadflix-watched").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }

    /** Memory only: safe on the main thread. */
    fun has(id: String) = watched(id in here, id in logged)
    fun hasTmdb(id: Int) = id in tmdbWatched

    /** Home's library for this profile: its finished films. */
    fun library(items: List<JSONObject>) {
        val finished = items.filter { it.optString("type") == "movie" && Library.finished(it) }.mapTo(HashSet()) { it.optString("_id") }
        if (finished == here) return
        here = finished
        changed()
    }

    /** The diary's films, or null when Letterboxd isn't connected or couldn't be read: the last list read is kept. */
    internal fun letterboxd(ids: Set<String>?) {
        if (ids == null || ids == logged) return
        logged = ids
        changed()
    }

    /** Once Home has drawn: this profile's diary from disk, then from Letterboxd; off the main thread. */
    fun start(authKey: String, profileId: String) {
        val who = CinemaOnly.owner(profileId, authKey)
        if (who == owner) return
        owner = who
        logged = emptySet() // another profile's diary; its library comes with [library]
        changed()
        worker.execute {
            val file = "chadflix:watched:$who" // a name for [Http.keep], not a request
            letterboxd(Http.savedAnswer(file)?.let { runCatching { JSONArray(it) }.getOrNull() }?.let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } })
            val diary = runCatching { (Stremio.savedAddons(authKey) ?: Stremio.addons(authKey)).flatMap { it.catalogs } }.getOrNull()
                ?.firstOrNull { it.stremboxdId == Stremboxd.DIARY }
            val read = diary?.let { c -> runCatching { diaryIds(c) }.getOrNull() }
            if (owner != who) return@execute
            if (read != null) Http.keep(file, null, JSONArray(read.toList()).toString())
            letterboxd(read)
        }
    }

    /** Every page of the diary (a few hundred films at most; an add-on that repeats a page stops it). */
    private fun diaryIds(c: Addon.Catalog): Set<String> {
        val ids = c.addon.catalog(c).mapTo(LinkedHashSet()) { it.id }
        var skip = ids.size
        var pages = 1
        while (c.pages && skip > 0 && pages++ < MAX_PAGES) {
            val (metas, next) = c.addon.catalogPage(c, skip, null)
            if (metas.isEmpty() || !ids.addAll(metas.map { it.id })) break
            skip = next
        }
        return ids.filterTo(HashSet()) { it.startsWith("tt") }
    }
    private const val MAX_PAGES = 50

    // Rows and cards follow ([CinemaOnly.onChange]); Search's catalogue gets the TMDB ids of new films, found one by one.
    private fun changed() {
        CinemaOnly.onChange?.invoke()
        val all = here + logged
        tmdbWatched = all.mapNotNullTo(HashSet()) { tmdb[it]?.takeIf { t -> t > 0 } }
        if (owner != null && all.any { !tmdb.containsKey(it) }) worker.execute { // not before [start]: no requests before Home has drawn
            all.forEach { id -> if (!tmdb.containsKey(id)) tmdb[id] = Tmdb.movieTmdb(id) ?: 0 } // 0: not found; not asked again this session
            tmdbWatched = (here + logged).mapNotNullTo(HashSet()) { tmdb[it]?.takeIf { t -> t > 0 } }
        }
    }
}

/** Watched: finished in ChadFlix, or logged on Letterboxd (unknown there counts as not). */
internal fun watched(finishedHere: Boolean, logged: Boolean) = finishedHere || logged

/** What a poster card says ([CinemaOnly.mark]): "In Cinemas" first (it's why there are no sources), then "Watched". */
internal fun markOf(inCinemas: Boolean, watched: Boolean): Int? = when {
    inCinemas -> R.string.in_cinemas
    watched -> R.string.card_watched
    else -> null
}

/** Whether discovery (Home's rows, Discover, Search's catalogue) leaves a film out: only in cinemas, or watched. One pass. */
internal fun leftOut(id: String) = CinemaOnly.hides(id) || Watched.has(id)
