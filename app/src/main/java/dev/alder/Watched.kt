package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * ChadFlix: films this profile has watched: finished here ([Library.finished]) or logged on its Letterboxd account (the
 * Stremboxd diary). Discovery leaves them out where it leaves out films only in cinemas ([leftOut]); everywhere else their
 * cards say "Watched" ([CinemaOnly.mark]). A film being watched again (it has a time left) is neither. Looked up in memory
 * at a row build. The diary is read from disk before Home's first rows ([load]) and from Letterboxd on a thread of its own
 * once Home has drawn ([start]); each profile keeps its own. Letterboxd not connected: ChadFlix's own state only.
 */
internal object Watched {
    @Volatile private var here: Set<String> = emptySet() // IMDb ids of films finished in ChadFlix
    @Volatile private var started: Set<String> = emptySet() // films with a time left (watched again): not marked, not left out
    @Volatile private var logged: Set<String> = emptySet() // IMDb ids in the Letterboxd diary
    @Volatile private var owner: String? = null // whose films these are ([load])
    @Volatile private var asking: String? = null // whose requests may go ([start]): none before Home has drawn
    @Volatile private var reading: String? = null
    @Volatile private var looking = false
    @Volatile private var readAt = 0L // the diary's last read from Letterboxd this session
    @Volatile private var fullAt = 0L // the last read to the diary's end (kept on disk)
    @Volatile private var retry = Retry.NONE // a full read owed its second try, and why (kept on disk)
    /** Search's catalogue asks by TMDB id: IMDb → TMDB (0: TMDB has no such film), found once each and kept with the diary. */
    private val tmdb = ConcurrentHashMap<String, Int>()
    @Volatile private var tmdbWatched: Set<Int> = emptySet()
    private val worker by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "chadflix-watched").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
        }
    }

    /** Settings › Hide Watched Movies (this profile's; on unless turned off): off, discovery leaves none out, marks stay. */
    @Volatile var hiding = true

    /** Memory only: safe on the main thread. */
    fun has(id: String) = watched(id in here, id in logged) && id !in started
    fun hasTmdb(id: Int) = id in tmdbWatched
    var shows = WatchedShows("")
        private set

    /** Switch immediately. A queued read for another profile can only update its old index. */
    fun selectShows(key: String) {
        if (shows.key != key) shows = WatchedShows(key)
    }

    fun series(key: String, items: List<JSONObject>, videos: List<Video>? = null) {
        val index = shows
        // A concurrent main-thread JSONObject edit can briefly give the old mark; the next queued update corrects it.
        if (key == index.key) worker.execute { index.update(items, videos) }
    }

    /** Whether discovery leaves this film out for being watched ([hiding]): More Like This, and Search's catalogue by TMDB id. */
    fun hides(id: String) = leftOut(false, has(id), hiding)
    fun hidesTmdb(id: Int) = leftOut(false, hasTmdb(id), hiding)

    /** Home's library for this profile: its finished films, and those being watched again ([Library.rewatching]). */
    fun library(items: List<JSONObject>) {
        val now = System.currentTimeMillis()
        val films = items.filter { it.optString("type") == "movie" }
        val finished = films.filter { Library.watched(it, now) }.mapTo(HashSet()) { it.optString("_id") }
        val going = films.filter { Library.rewatching(it, now) }.mapTo(HashSet()) { it.optString("_id") }
        if (finished == here && going == started) return
        here = finished
        started = going
        changed()
    }

    private fun file(who: String) = "chadflix:watched:$who" // a name for [Http.keep], not a request

    /**
     * This profile's diary and TMDB ids from disk, once: on the thread that reads the rows' saved answers, before them. Another
     * profile's films go at once (its library comes with [library]), so they never filter this one's rows.
     */
    fun load(profileId: String, authKey: String) {
        val who = CinemaOnly.owner(profileId, authKey)
        if (who == owner) return
        val kept = saved(Http.savedAnswer(file(who)))
        synchronized(this) {
            if (who == owner) return
            if (owner != null) { here = emptySet(); started = emptySet() } // the last profile's; a first load keeps a library set already
            owner = who
            logged = kept.ids
            readAt = 0L
            fullAt = kept.full
            retry = kept.retry
            kept.tmdb.forEach { (imdb, id) -> tmdb.putIfAbsent(imdb, id) } // facts, the same for every profile
        }
        changed()
    }

    /** Once Home has drawn ([first]), and as Home comes back after: the diary from Letterboxd, when its last read is an hour old. */
    fun start(authKey: String, profileId: String, first: Boolean = false) {
        val who = CinemaOnly.owner(profileId, authKey)
        if (!first && asking != who) return
        if (reading == who || (asking == who && System.currentTimeMillis() - readAt < HOUR_MS)) return
        asking = who
        reading = who
        worker.execute { try { read(who, profileId, authKey) } finally { if (reading == who) reading = null } }
        changed() // the TMDB ids now, after the diary
    }

    private fun read(who: String, profileId: String, authKey: String) {
        if (owner != null && owner != who) return // a late job for the last profile never makes it current again
        load(profileId, authKey) // only when the cache read hasn't run yet
        if (owner != who) return
        // The add-on list failed: the last list stays. No diary in it (Stremboxd removed, Letterboxd not connected): none, at once.
        val addons = runCatching { Stremio.savedAddons(authKey) ?: Stremio.addons(authKey) }.getOrNull() ?: return
        val diary = addons.flatMap { it.catalogs }.firstOrNull { it.stremboxdId == Stremboxd.DIARY }
        val now = System.currentTimeMillis()
        val full = now - fullAt > CinemaOnly.DAY_MS // once a day to its end: a film taken out goes
        val known = if (full) emptySet() else logged
        val read = if (diary == null) Diary(emptySet(), true)
            else runCatching { diaryIds(diary.pages, known) { skip -> diary.addon.catalogIds(diary, skip) } }.getOrNull() ?: return
        synchronized(this) {
            if (owner != who) return
            val (ends, next) = settle(read, logged.size, full, retry, diary == null)
            logged = if (ends) read.ids else logged + read.ids
            readAt = now
            retry = next
            if (next == Retry.NONE && (full || ends)) fullAt = now
        }
        save(who)
        changed()
    }

    /** Why a full read is tried once more at the next hourly read: [CUT] by a page that failed, or [SHORT] of the saved list. */
    internal enum class Retry { NONE, CUT, SHORT }

    /**
     * What a [read] does to the saved list of [kept] films, and the retry owed after it. A read that may be partial only adds;
     * so does an end a page or more short of the list (an empty page that wasn't the end). It replaces at a clear end, when
     * there's no diary at all ([none]: Stremboxd removed, Letterboxd disconnected; at once), or when a full read that ended
     * short is followed by another that does ([Retry.SHORT]). A full read tried once a day, finished or not (a diary past the
     * page cap isn't read in full hourly): one cut or ended short is tried once more, then left for the day.
     */
    internal fun settle(read: Diary, kept: Int, full: Boolean, retry: Retry, none: Boolean): Pair<Boolean, Retry> {
        val ends = read.complete && (none || retry == Retry.SHORT || replaces(read, kept))
        val next = when {
            !full || retry != Retry.NONE -> Retry.NONE // a second try: the day's last
            read.cut -> Retry.CUT
            read.complete && !ends -> Retry.SHORT
            else -> Retry.NONE
        }
        return ends to next
    }

    private fun save(who: String) {
        val (ids, full, again) = synchronized(this) { if (owner != who) return; Triple(logged, fullAt, retry) }
        val pairs = JSONObject().also { o -> tmdb.forEach { (imdb, id) -> o.put(imdb, id) } }
        Http.keep(file(who), null, JSONObject().put("ids", JSONArray(ids.toList())).put("tmdb", pairs).put("full", full)
            .put("retry", again.name).toString())
    }

    internal class Saved(val ids: Set<String>, val tmdb: Map<String, Int>, val full: Long, val retry: Retry = Retry.NONE)

    /**
     * The saved file: the diary's ids, the TMDB ids found, when it was last read to its end and the retry owed; a plain list
     * of ids before cinema-8.
     */
    internal fun saved(text: String?): Saved = runCatching {
        fun JSONArray.ids() = (0 until length()).mapTo(HashSet()) { getString(it) }
        val json = text!!.trim()
        if (json.startsWith("[")) Saved(JSONArray(json).ids(), emptyMap(), 0L)
        else JSONObject(json).let { o ->
            val t = o.optJSONObject("tmdb") ?: JSONObject()
            Saved((o.optJSONArray("ids") ?: JSONArray()).ids(), t.keys().asSequence().associateWith { t.optInt(it) }, o.optLong("full"),
                Retry.entries.firstOrNull { it.name == o.optString("retry") } ?: Retry.NONE)
        }
    }.getOrDefault(Saved(emptySet(), emptyMap(), 0L))

    /** [cut]: ended by a page that failed or expired, not by the cap or by nothing new: a full read that may be tried again. */
    internal class Diary(val ids: Set<String>, val complete: Boolean, val cut: Boolean = false, val page: Int = 0)

    /** A complete [read] replaces the saved list of [kept] films unless it's a page ([Diary.page]) or more shorter. */
    internal fun replaces(read: Diary, kept: Int) = kept - read.ids.size < maxOf(read.page, 1)

    /**
     * The diary's films, newest first, page by [page] (its ids as sent and the next skip): null for a first answer that isn't
     * one (empty, failed, or Letterboxd's session expired), so the last list stays. Stops at a page that adds nothing new to
     * [known] (one request on most launches): not [complete][Diary.complete], so the caller keeps what it had too. Complete
     * only at a clear end: an empty page right after a short one, or an empty page asked twice (a cold page answers the
     * second time; a diary of one page, or an exact number of pages, ends so). A short page alone may be one with entries
     * dropped. A later page that fails keeps what was read ([cut][Diary.cut]). The second ask waits [wait] first (this runs on
     * the diary's own thread), so a page still warming up has time to.
     */
    internal fun diaryIds(pages: Boolean, known: Set<String>, wait: () -> Unit = { Thread.sleep(AGAIN_MS) },
                          page: (Int) -> Pair<List<String>, Int>): Diary? {
        val (first, firstNext) = page(0)
        if (first.isEmpty() || first.any(Stremboxd::expired)) return null
        val read = LinkedHashSet(first)
        fun films(complete: Boolean, cut: Boolean = false) = Diary(read.filterTo(HashSet()) { it.startsWith("tt") }, complete, cut, first.size)
        if (!pages) return films(true) // one page is the whole catalogue
        if (first.none { it !in known }) return films(false)
        var last = first
        var skip = firstNext
        var asked = 1
        while (asked++ < MAX_PAGES) {
            var answer = runCatching { page(skip) }.getOrNull() ?: return films(false, cut = true)
            if (answer.first.isEmpty() && last.size >= first.size) {
                wait()
                answer = runCatching { page(skip) }.getOrNull() ?: return films(false, cut = true) // once more: cold, or the end
            }
            val (more, next) = answer
            if (more.isEmpty()) return films(true)
            if (more.any(Stremboxd::expired)) return films(false, cut = true)
            if (more.none { it !in read && it !in known }) return films(false)
            read.addAll(more)
            last = more
            skip = next
        }
        return films(false)
    }
    private const val MAX_PAGES = 50
    private const val AGAIN_MS = 3_000L
    private const val HOUR_MS = 3600_000L

    // Rows and cards follow ([CinemaOnly.onChange]); Search's catalogue gets the TMDB ids of new films, found one by one.
    private fun changed() {
        tmdbWatched = watchedTmdb()
        CinemaOnly.onChange?.invoke()
        val who = owner
        if (who != null && asking == who && !looking && (here + logged).any { !tmdb.containsKey(it) }) {
            looking = true
            worker.execute { try { lookUp(who) } finally { looking = false } }
        }
    }

    private fun watchedTmdb() = ((here + logged) - started).mapNotNullTo(HashSet()) { tmdb[it]?.takeIf { t -> t > 0 } }

    private fun lookUp(who: String) {
        var found = false
        while (true) {
            if (owner != who) return // another profile's films aren't asked for
            val missing = (here + logged).filter { !tmdb.containsKey(it) }
            if (missing.isEmpty()) break
            // A failed ask (offline, slow) stops here and is asked again at the next change: only a real no-match is kept as 0.
            val failed = missing.any { id -> Tmdb.movieTmdb(id)?.also { tmdb[id] = it; found = true } == null || owner != who }
            if (failed) break
        }
        if (!found || owner != who) return
        tmdbWatched = watchedTmdb()
        save(who)
        CinemaOnly.onChange?.invoke()
    }
}

/** One profile, written on Watched's worker. The UI only looks up a title and checks the clock. */
internal class WatchedShows(val key: String) {
    private class Show(val field: String) {
        val ticks = Library.parseWatched(field)
        var window: LongRange? = null
        var checkedTmdb = false
        var tmdb: String? = null
    }
    private val shows = mutableMapOf<String, Show>()
    @Volatile private var marks = emptyMap<String, LongRange>()
    fun has(id: String, now: Long = System.currentTimeMillis()) = marks[id]?.contains(now) == true

    /** A whole library, or one title with its episode list just read by Home or Details. */
    fun update(items: List<JSONObject>, videos: List<Video>? = null) {
        val addons by lazy { Stremio.savedAddons(key).orEmpty() }
        val next = if (videos == null) mutableMapOf() else marks.toMutableMap()
        if (videos == null) shows.keys.retainAll(items.mapTo(HashSet()) { it.optString("_id") })
        for (item in items) {
            if (item.optString("type") != "series") continue
            val id = item.optString("_id")
            next.remove(id)
            shows[id]?.tmdb?.let { next.remove(it) }
            val field = item.optJSONObject("state")?.text("watched")
            if (field == null || (!Library.inList(item) && !item.optBoolean("temp"))) {
                shows.remove(id)
                continue
            }
            val show = shows[id]?.takeIf { it.field == field } ?: Show(field).also { shows[id] = it }
            if (show.ticks == null) continue
            if (videos != null || show.window == null) {
                val episodes = videos ?: addons.firstNotNullOfOrNull {
                    if (it.serves("meta", "series", id)) runCatching { it.savedEpisodes(id) }.getOrNull() else null
                }.orEmpty() // Remember a miss as an empty window until new ticks or explicit metadata.
                val seen = Library.watchedIds(show.ticks, episodes)
                var first = Long.MAX_VALUE
                var missing = Long.MAX_VALUE
                for (video in episodes) if (video.season > 0) {
                    val at = episodeAirsAt(video.released)
                    if (video.id in seen) first = minOf(first, at) else missing = minOf(missing, at)
                }
                // At least one aired tick and no aired gap, even before the anchor. Expire without a new library write.
                show.window = first until missing
            }
            val window = show.window?.takeUnless { it.isEmpty() || Library.rewatching(item) } ?: continue
            next[id] = window
            if (!show.checkedTmdb && id.startsWith("tt")) {
                show.checkedTmdb = true
                val raw = Http.savedAnswer(Tmdb.findUrl(id))
                show.tmdb = raw?.let { runCatching { JSONObject(it).getJSONArray("tv_results").getJSONObject(0).getInt("id") }.getOrNull() }
                    ?.takeIf { it > 0 }?.let { "tmdb:$it" }
            }
            show.tmdb?.let { next[it] = window }
        }
        if (next != marks) {
            marks = next
            CinemaOnly.onChange?.invoke()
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

/** TMDB movie and series numbers can coincide. Only movies have a film verdict. */
internal fun leftOut(meta: Meta) = meta.type == "movie" && leftOut(meta.id)

/** Discovery skips unavailable films and, when enabled, watched films. */
internal fun leftOut(id: String) = leftOut(CinemaOnly.hides(id), Watched.has(id), Watched.hiding)

/** Only Home discovery rows also leave out Continue Watching. Lists keep even watched and in-progress titles. */
internal fun leftOutOfRow(meta: Meta, continuing: Set<String>, ownList: Boolean = false) =
    if (ownList) Stremboxd.expired(meta.id) else meta.id in continuing || leftOut(meta)

/** Unavailable films always, watched ones only while Settings › Hide Watched Movies is on ([hiding]). */
internal fun leftOut(inCinemas: Boolean, watched: Boolean, hiding: Boolean) = inCinemas || (hiding && watched)

/**
 * A row answer kept for the day ([Tmdb.discoverRow]): [pick] made from the films shown, then the ones left out now at the end,
 * so a film shown again later (a cinema recheck, a rewatch, the setting turned Off) comes back at the next build; the row's
 * build drops them while they're left out ([leftOut]). Nothing shown: an empty answer, so the row is handled as an empty pick
 * (not drawn as a lone Showing tile).
 */
internal fun <T> withLeftOut(all: List<T>, out: (T) -> Boolean, pick: (List<T>) -> List<T>): List<T> =
    all.partition(out).let { (gone, shown) -> pick(shown).let { if (it.isEmpty()) it else it + gone } }

/** Even an all-Continue answer can be reused after removal. [tmdbRowItems] treats it as empty while hidden. */
internal fun homeRowPick(titles: List<Meta>, movie: Boolean, continuing: Set<String>, rotation: DailyRow?) =
    withLeftOut(titles, { it.id in continuing || movie && leftOut(it.id) }) { shown ->
        rotation?.sample(shown, 20) ?: shown
    }.ifEmpty { titles.filter { it.id in continuing } }

/**
 * A TMDb row's answer with no film left once the [out] ones go (only its Showing and More tiles, or nothing): the row isn't
 * drawn, and a Showing pick that ends so puts the old choice back.
 */
internal fun <T> noFilms(all: List<T>, tile: (T) -> Boolean, out: (T) -> Boolean) = all.all { tile(it) || out(it) }

/**
 * A TMDb row's cards: its films not left out ([out]) between its tiles. With none ([noFilms]): its Showing tile alone when
 * the owner [picked] that Showing (the only way to re-point the row), else nothing, so the default row is dropped.
 */
internal fun <T> tmdbRowItems(all: List<T>, tile: (T) -> Boolean, more: (T) -> Boolean, out: (T) -> Boolean, picked: Boolean): List<T> =
    when {
        !noFilms(all, tile, out) -> all.filterNot(out)
        picked -> all.filter { tile(it) && !more(it) }
        else -> emptyList()
    }

/**
 * A personal add-on's own list, shown in full with its cards marked: Trakt History, Collection, Watchlist, Liked, the owner's
 * named lists (shelf rank 3 in MainActivity). Its picks, recommendations, trending and other discovery catalogues are discovery rows, and
 * Watchly's are all picks.
 */
internal fun ownList(personal: Boolean, addonId: String, rank: Int?, id: String, name: String) =
    personal && rank == 3 && !addonId.contains("watchly", true) && !pickCatalog(id, name, addonId.contains("aiolists", true))

/**
 * A discovery catalogue by its id (one of the known ones, exactly) or, for AIOLists ([byName]), its name's whole words
 * ("Trending", "Top 250", "For You"), never a word inside a word: "Christopher Nolan", "Stop-Motion", "Top Gun Marathon" and
 * "Pickpocket" are lists. Trakt's and other add-ons' named lists are the owner's ("My Top 10 of 2025"): by id only.
 */
internal fun pickCatalog(id: String, name: String, byName: Boolean = true): Boolean {
    if (id.lowercase() in PICK_IDS) return true
    if (!byName) return false
    val words = name.lowercase().split(NOT_A_WORD).filter { it.isNotEmpty() }.joinToString(" ", " ", " ")
    return PICK_WORDS.any { " $it " in words } || TOP_LIST.containsMatchIn(words)
}
private val NOT_A_WORD = Regex("[^\\p{L}\\p{N}]+")
private val PICK_IDS = setOf("recommendations", "trending", "popular", "top")
private val PICK_WORDS = listOf("trending", "popular", "recommended", "recommendations", "picks", "discover", "for you", "similar",
    "anticipated", "box office", "boxoffice")
private val TOP_LIST = Regex(" top (\\d+|rated|picks|movies|films|shows|series) ") // "Top 250", "Top Rated", not "Top Gun"
