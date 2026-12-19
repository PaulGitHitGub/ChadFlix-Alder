package dev.alder

import org.json.JSONObject
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Enriches movie and series cast metadata with full cast lists, directors, character names, and headshot photos from TMDB.
 */
object Tmdb {
    private const val KEY = "844dba0bfd8f3a4f3799f6130ef9e335"
    private const val BASE = "https://api.themoviedb.org/3"
    private val memoryCache = ConcurrentHashMap<String, List<CastMember>>()
    private val creditsCache = ConcurrentHashMap<String, Set<PersonCredit>>()
    private val similarCache = ConcurrentHashMap<String, List<Meta>>()

    /** TMDb's /find answer for an IMDb id; the cast, the similar titles and the original language all read (and keep) this one. */
    internal fun findUrl(imdbId: String) = "$BASE/find/$imdbId?api_key=$KEY&external_source=imdb_id"

    internal fun trailerVideos(imdbId: String, type: String): List<JSONObject> {
        if (!imdbId.startsWith("tt")) return emptyList()
        val media = if (type == "series") "tv" else "movie"
        val url = findUrl(imdbId)
        val find = JSONObject(Http.savedAnswer(url) ?: Http.get(url, timeoutMs = 2_000))
        val id = find.optJSONArray("${media}_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 } ?: return emptyList()
        if (Thread.currentThread().isInterrupted) return emptyList()
        return JSONObject(Http.get("$BASE/$media/$id/videos?api_key=$KEY&language=en-US", timeoutMs = 2_000))
            .optJSONArray("results").objects()
    }

    private val originalLanguages = ConcurrentHashMap<String, String>()
    private val originalAsked = ConcurrentHashMap.newKeySet<String>()

    /**
     * ChadFlix: the language a title was made in ("ko"), for the player's Audio & Subtitles menu. It comes from the /find
     * answer [cast] keeps on disk; only when there is none, one request is made (kept for [cast]), and only once for a
     * title. Blocks, so run it off the main thread. null: not known, or the request failed.
     */
    fun originalLanguage(imdbId: String, type: String): String? {
        if (!imdbId.startsWith("tt")) return null
        originalLanguages[imdbId]?.let { return it }
        val url = findUrl(imdbId)
        val raw = Http.savedAnswer(url) ?: run {
            if (!originalAsked.add(imdbId)) return null
            runCatching { Http.get(url, keep = true, timeoutMs = 5_000) }.getOrNull()
        } ?: return null
        return runCatching { parseOriginalLanguage(JSONObject(raw), type) }.getOrNull()?.also { originalLanguages[imdbId] = it }
    }

    fun cast(imdbId: String, type: String): List<CastMember> {
        if (!imdbId.startsWith("tt")) return emptyList()
        memoryCache[imdbId]?.let { return it }
        return runCatching {
            val findJson = JSONObject(Http.get(findUrl(imdbId), keep = true))
            val isMovie = type != "series"
            val primaryKey = if (isMovie) "movie_results" else "tv_results"
            val fallbackKey = if (isMovie) "tv_results" else "movie_results"
            val target = findJson.optJSONArray(primaryKey)?.optJSONObject(0)
                ?: findJson.optJSONArray(fallbackKey)?.optJSONObject(0)
                ?: return emptyList()
            val tmdbId = target.optInt("id").takeIf { it > 0 } ?: return emptyList()
            val mediaType = if (target.has("title")) "movie" else "tv"
            val creditsUrl = "$BASE/$mediaType/$tmdbId/credits?api_key=$KEY"
            val creditsJson = JSONObject(Http.get(creditsUrl, keep = true))

            val directors = mutableListOf<CastMember>()
            val crewArray = creditsJson.optJSONArray("crew")
            if (crewArray != null) {
                for (i in 0 until crewArray.length()) {
                    val item = crewArray.optJSONObject(i) ?: continue
                    val job = item.optString("job").trim()
                    val isDir = if (isMovie) {
                        job.equals("Director", ignoreCase = true)
                    } else {
                        job.equals("Director", ignoreCase = true) ||
                            job.equals("Series Director", ignoreCase = true) ||
                            job.equals("Creator", ignoreCase = true)
                    }
                    if (isDir) {
                        val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
                        val profilePath = item.optString("profile_path").trim().takeIf { it.isNotBlank() && it != "null" }
                        val photoUrl = profilePath?.let { "https://image.tmdb.org/t/p/w185$it" }
                        val id = item.optInt("id").takeIf { it > 0 }
                        directors.add(CastMember(name, "Director", photoUrl, role = "director", tmdbId = id))
                    }
                }
            }

            val castArray = creditsJson.optJSONArray("cast") ?: org.json.JSONArray()
            val actors = mutableListOf<CastMember>()
            for (i in 0 until castArray.length()) {
                val item = castArray.optJSONObject(i) ?: continue
                val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
                val character = item.optString("character").trim().takeIf { it.isNotBlank() && it != "null" }
                val profilePath = item.optString("profile_path").trim().takeIf { it.isNotBlank() && it != "null" }
                val photoUrl = profilePath?.let { "https://image.tmdb.org/t/p/w185$it" }
                val id = item.optInt("id").takeIf { it > 0 }
                actors.add(CastMember(name, character, photoUrl, role = "actor", tmdbId = id))
            }

            val list = (directors.distinctBy { it.name } + actors.distinctBy { it.name })
            list.also { memoryCache[imdbId] = it }
        }.getOrDefault(emptyList())
    }

    internal fun personCredits(personId: Int?, personName: String, isDirector: Boolean,
                              fetch: (String) -> JSONObject = { JSONObject(Http.get(it, keep = true, strict = true)) }): Set<PersonCredit> {
        val id = personId?.takeIf { it > 0 }
        val person = id?.toString() ?: "name:${personName.trim().lowercase()}"
        val translation = if (translates) "&language=$language" else ""
        val cacheKey = "${person}_$isDirector$translation"
        creditsCache[cacheKey]?.let { return it }

        val targetId = id ?: run {
            if (personName.isBlank()) return emptySet()
            val searchUrl = "$BASE/search/person?api_key=$KEY&query=${android.net.Uri.encode(personName)}"
            matchingPersonId(fetch(searchUrl), personName) ?: return emptySet()
        }
        val url = "$BASE/person/$targetId/combined_credits?api_key=$KEY"
        val local = if (translation.isEmpty()) emptySet() else parsePersonCredits(fetch(url + translation), isDirector)
        // Cinemeta can keep an English name that differs from both the localized and original titles.
        val englishKey = "${targetId}_$isDirector"
        val english = creditsCache[englishKey] ?: run {
            val combined = fetch(url)
            val selected = parsePersonCredits(combined, isDirector)
            // The same response covers both roles, across all device languages.
            if (combined.optJSONArray(if (isDirector) "cast" else "crew") != null)
                creditsCache["${targetId}_${!isDirector}"] = parsePersonCredits(combined, !isDirector)
            creditsCache[englishKey] = selected
            selected
        }
        return (if (local.isEmpty()) english else local + english).also { creditsCache[cacheKey] = it }
    }

    // ---------- Discover: every film and show, by TMDB's discover search ----------

    internal val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
    private val language get() = java.util.Locale.getDefault().toLanguageTag()
    /** The TV's country, for "On Netflix" (streaming services differ by country); TMDB is told nothing else. */
    val region: String get() = java.util.Locale.getDefault().country.ifEmpty { "US" }

    /** TMDB's genres for films or shows ("movie" or "tv"), in the TV's language: id to name. */
    fun genres(media: String): List<Pair<Int, String>> =
        JSONObject(Http.get("$BASE/genre/$media/list?api_key=$KEY&language=$language", keep = true))
            .optJSONArray("genres").objects().map { it.optInt("id") to it.optString("name") }

    /** The streaming services TMDB knows in this country, most watched first: id to name. */
    fun services(media: String): List<Pair<Int, String>> =
        JSONObject(Http.get("$BASE/watch/providers/$media?api_key=$KEY&language=$language&watch_region=$region", keep = true))
            .optJSONArray("results").objects()
            .sortedBy { it.optJSONObject("display_priorities")?.optInt(region, 999) ?: it.optInt("display_priority", 999) }
            // Subscriptions only: rental stores and add-on channels ("Apple TV Store", "… Amazon Channel") aren't a place to browse.
            .filterNot { s -> listOf("Store", "Channel", "Amazon Video", "JustWatch").any { it in s.optString("provider_name") } }
            .take(SERVICES).map { it.optInt("provider_id") to it.optString("provider_name") }

    class Page(val titles: List<Meta>, val last: Boolean)

    /**
     * One page (20 titles) of [query]. Each title gets its IMDb id first (TMDB's external ids, saved on disk), so it
     * opens, plays and goes to My List like any other; titles without one are left out.
     */
    fun discover(query: DiscoverQuery, page: Int, genreNames: Map<Int, String>, foreignVotes: Int): Page {
        val answer = discoverPage(query, page)
        val floor = query.foreignVoteFloor(foreignVotes)
        val found = answer.optJSONArray("results").objects().filter { it.inBrowse(floor) }
        val media = query.media
        // ponytail: one external-ids request per title, 8 at a time, kept on disk; ~20 small requests a page.
        val ids = pool.invokeAll(found.map { t ->
            java.util.concurrent.Callable {
                runCatching {
                    JSONObject(Http.get("$BASE/$media/${t.optInt("id")}/external_ids?api_key=$KEY", keep = true)).text("imdb_id")
                }.getOrNull()?.takeIf { it.startsWith("tt") }
            }
        }).map { runCatching { it.get() }.getOrNull() }
        val titles = found.zip(ids).mapNotNull { (t, imdb) -> imdb?.let { discoverMeta(t, it, query.type == "movie", genreNames) } }
        return Page(titles, page >= answer.optInt("total_pages"))
    }

    /** Search's catalogue: TMDB's [path] with [params], kept on disk for a day. */
    internal fun exploreRequest(path: String, params: Map<String, String> = emptyMap()): JSONObject {
        val url = exploreUrl(path, params)
        return JSONObject(Http.savedAnswer(url, maxAgeMs = 24 * 3600_000L) ?: Http.get(url, keep = true, timeoutMs = 6000, strict = true))
    }

    internal fun exploreUrl(path: String, params: Map<String, String>): String {
        val query = (mapOf("language" to language, "api_key" to KEY) + params).entries.joinToString("&") {
            it.key + "=" + java.net.URLEncoder.encode(it.value, "UTF-8")
        }
        return "$BASE/$path?$query"
    }

    /** One raw page of TMDB's discover for [q], as Discover and Search's catalogue ask it; an error answer throws. */
    internal fun discoverPage(q: DiscoverQuery, page: Int): JSONObject {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        return JSONObject(Http.get(discoverUrl(q, page, region, language, today, KEY), timeoutMs = 6000, strict = true))
    }

    private const val SERVICES = 14

    /**
     * ChadFlix: discover playable Home titles, sampling daily genre rows before resolving IMDb IDs.
     * [only] keeps service exclusives. Incomplete page loads can display titles but retry on the next visit.
     */
    internal fun discoverRow(movie: Boolean, params: Map<String, String>, genreNames: Map<Int, String>, foreignFloor: Int,
                    only: ((List<Pair<Int, String>>) -> Boolean)? = null, rotation: DailyRow? = null,
                    dateFloor: String? = null, source: String, continuing: Set<String>): Pair<List<Meta>, Boolean> {
        val media = if (movie) "movie" else "tv"
        // Fresh within [maxAgeMs], else asked again; a failed or slow refresh falls back to the last answer of any age.
        var staleDiscovery = false
        fun kept(url: String, maxAgeMs: Long?) = Http.savedAnswer(url, maxAgeMs = maxAgeMs)
            ?: runCatching { Http.get(url, keep = true, timeoutMs = ROW_WAIT, strict = true) }.getOrElse { failure ->
                Http.savedAnswer(url)?.also { if (maxAgeMs != null) staleDiscovery = true } ?: throw failure
            }
        val region = params["watch_region"] ?: this.region
        // Exclusives: a title's IMDb id and its subscription services here, kept cut down to just those (the full details
        // run to tens of kB); a day old, asked again, with the same fallback.
        fun services(id: Int): JSONObject {
            val url = "$BASE/$media/$id?api_key=$KEY&append_to_response=external_ids,watch/providers&watch_region=$region"
            Http.savedAnswer(url, maxAgeMs = 24 * 3600_000L)?.let { return JSONObject(it) }
            return runCatching {
                val d = JSONObject(Http.get(url, timeoutMs = ROW_WAIT, strict = true))
                val flatrate = d.optJSONObject("watch/providers")?.optJSONObject("results")?.optJSONObject(region)?.optJSONArray("flatrate")
                    .objects().map { JSONObject().put("provider_id", it.optInt("provider_id")).put("provider_name", it.optString("provider_name")) }
                JSONObject().put("imdb_id", d.optJSONObject("external_ids")?.text("imdb_id")).put("flatrate", org.json.JSONArray(flatrate))
                    .also { Http.keep(url, null, it.toString()) }
            }.getOrElse { Http.savedAnswer(url)?.let(::JSONObject) ?: throw it }
        }
        val elsewhere = "elsewhere" // a title that streams on another service too: dropped, not missing its IMDb id
        val titles = mutableListOf<Meta>()
        var counted = 0
        fun pageAnswer(page: Int, widen: Boolean = false): JSONObject {
            val filters = if (widen && dateFloor != null) params - dateFloor else params
            val query = (mapOf("api_key" to KEY, "language" to language, "include_adult" to "false", "page" to "$page") + filters)
                .entries.joinToString("&") { (k, v) -> "$k=${java.net.URLEncoder.encode(v, "UTF-8")}" }
            return JSONObject(kept("$BASE/discover/$media?$query", 12 * 3600_000L))
        }
        // Only rotation needs the unfiltered source total, to address real TMDB pages.
        val daily = rotation?.let { plan ->
            val key = "home-selection/$media/$language/$source/$foreignFloor"
            val saved = Http.savedAnswer(key)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val cached = saved?.takeIf { it.optLong("day", Long.MIN_VALUE) == plan.day }
                ?.optJSONArray("items")?.objects()
            if (cached != null) RowPick(cached, saved.optInt("total"), true)
            else plan.select(saved?.optInt("total"), dateFloor != null, { n, widen ->
                val answer = pageAnswer(n, widen)
                RowPage(answer.getJSONArray("results").objects(), answer.getInt("total_results"))
            }, { it.getInt("id") }, { it.inBrowse(foreignFloor) }).also { pick ->
                if (pick.items.isEmpty() && staleDiscovery) throw java.io.IOException("Empty stale discovery page")
                if (pick.complete && !staleDiscovery) Http.keep(key, null, JSONObject().put("day", plan.day).put("total", pick.total)
                    .put("items", org.json.JSONArray(pick.items)).toString())
            }
        }
        fun add(found: List<JSONObject>) {
            val ids = pool.invokeAll(found.map { t ->
                java.util.concurrent.Callable {
                    runCatching {
                        if (only == null) JSONObject(kept("$BASE/$media/${t.optInt("id")}/external_ids?api_key=$KEY", null)).text("imdb_id")
                        else services(t.optInt("id")).let { d ->
                            val flatrate = d.optJSONArray("flatrate").objects().map { it.optInt("provider_id") to it.optString("provider_name") }
                            if (only(flatrate)) d.text("imdb_id") else elsewhere
                        }
                    }.getOrNull()?.takeIf { it.startsWith("tt") || it == elsewhere }
                }
            }).map { runCatching { it.get() }.getOrNull() }
            val had = titles.mapTo(HashSet()) { it.id }
            titles += found.zip(ids).mapNotNull { (t, imdb) -> imdb?.takeIf { it != elsewhere }?.let { discoverMeta(t, it, movie, genreNames) } }
                .filter { m -> m.id !in had }
            counted += ids.count { it != elsewhere && it !in had } // a film a top-up page repeats counts once
        }
        // ChadFlix: films only in cinemas or watched leave the row ([leftOut]); what's left is what counts as shown.
        fun shown() = titles.filterNot { movie && leftOut(it.id) }
        // An Exclusives row that kept fewer than 10 asks for a second page.
        for (page in 1..(if (only == null) 1 else 2)) {
            val answer = if (daily != null) null else if (page == 1) pageAnswer(page)
                else runCatching { pageAnswer(page) }.getOrNull() ?: break
            add(daily?.items ?: answer?.optJSONArray("results").objects().filter { it.inBrowse(foreignFloor) })
            if (only == null || shown().size >= THIN_ROW || (answer?.optInt("total_pages") ?: 0) < 2) break
        }
        // Filtered rows under 10 titles can use up to three more pages. Exclusives keep their own two-page limit.
        if ((movie || foreignFloor > 0) && only == null) {
            var next = if (daily != null) 1 else 2
            while (shown().size < THIN_ROW && next <= (if (daily != null) 3 else 4)) {
                val answer = runCatching { pageAnswer(next++) }.getOrNull() ?: break
                add(answer.optJSONArray("results").objects().filter { it.inBrowse(foreignFloor) })
                if (next > answer.optInt("total_pages")) break
            }
        }
        // Only the final pick considers Continue Watching, so it never triggers a top-up.
        val selected = homeRowPick(titles.distinctBy { it.id }, movie, continuing, rotation)
        return selected to (daily?.complete != false && (rotation == null || !staleDiscovery) && titles.size * 2 >= counted && counted > 0)
    }

    private const val ROW_WAIT = 8_000
    private const val THIN_ROW = 10

    /**
     * ChadFlix: a film's release dates by country and kind, for [CinemaOnly]; [id] an IMDb id, or a TMDB id from Search's catalogue.
     * Asked with the film itself, so its runtime (the good-copy size floors) comes in the same one request. null: the request failed.
     */
    internal fun releaseDates(id: String): JSONObject? = runCatching {
        val film = JSONObject(Http.get("$BASE/movie/$id?api_key=$KEY&append_to_response=release_dates", timeoutMs = 6_000, strict = true))
        film.getJSONObject("release_dates").put("id", film.optInt("id")).put("runtime", film.optInt("runtime"))
    }.getOrNull()

    internal fun notifyMovie(id: String) =
        "$BASE/movie/${id.removePrefix("tmdb:")}?api_key=$KEY&language=$language&append_to_response=release_dates"

    /** A film's IMDb id by its TMDB id, from the answer Discover keeps on disk. */
    internal fun movieImdb(id: Int): String? = runCatching {
        val url = "$BASE/movie/$id/external_ids?api_key=$KEY"
        JSONObject(Http.savedAnswer(url) ?: Http.get(url, keep = true, timeoutMs = 6_000, strict = true)).text("imdb_id")
    }.getOrNull()?.takeIf { it.startsWith("tt") }

    /** ChadFlix: a film's TMDB id by its IMDb id ([Watched]), from /find, kept on disk as the cast keeps it: 0 when TMDB has no such film, null when it couldn't be asked. */
    internal fun movieTmdb(imdb: String): Int? = runCatching {
        val url = findUrl(imdb)
        JSONObject(Http.savedAnswer(url) ?: Http.get(url, keep = true, timeoutMs = 6_000, strict = true))
            .optJSONArray("movie_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 } ?: 0
    }.getOrNull()

    /**
     * Fallback recommendations from TMDB when installed Stremio add-ons do not advertise a `similar` catalog.
     */
    fun similar(imdbId: String, type: String): List<Meta> {
        if (!imdbId.startsWith("tt")) return emptyList()
        val cacheKey = "${type}_$imdbId"
        similarCache[cacheKey]?.let { return it }
        return runCatching {
            val findJson = JSONObject(Http.get(findUrl(imdbId), keep = true))
            val isMovie = type != "series"
            val primaryKey = if (isMovie) "movie_results" else "tv_results"
            val fallbackKey = if (isMovie) "tv_results" else "movie_results"
            val target = findJson.optJSONArray(primaryKey)?.optJSONObject(0)
                ?: findJson.optJSONArray(fallbackKey)?.optJSONObject(0)
                ?: return emptyList()
            val tmdbId = target.optInt("id").takeIf { it > 0 } ?: return emptyList()
            val media = if (target.has("title")) "movie" else "tv"
            val recUrl = "$BASE/$media/$tmdbId/recommendations?api_key=$KEY&language=$language&page=1"
            val found = JSONObject(Http.get(recUrl, keep = true)).optJSONArray("results").objects().take(12)
            if (found.isEmpty()) return emptyList()
            val genreNames = runCatching { genres(media).toMap() }.getOrDefault(emptyMap())
            val ids = pool.invokeAll(found.map { t ->
                java.util.concurrent.Callable {
                    runCatching {
                        JSONObject(Http.get("$BASE/$media/${t.optInt("id")}/external_ids?api_key=$KEY", keep = true)).text("imdb_id")
                    }.getOrNull()?.takeIf { it.startsWith("tt") }
                }
            }).map { runCatching { it.get() }.getOrNull() }
            found.zip(ids).mapNotNull { (t, imdb) ->
                imdb?.takeIf { it != imdbId }?.let { discoverMeta(t, it, media == "movie", genreNames) }
            }.also { if (it.isNotEmpty()) similarCache[cacheKey] = it }
        }.getOrDefault(emptyList())
    }

    // ---------- Titles in the viewer's language: Cinemeta speaks only English ----------

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MONTH_MS = 30 * DAY_MS
    /** The owner: a show's first open waits at most this long for its episodes' runtimes, then shows without them. */
    internal const val RUNTIME_WAIT_MS = 1_500L

    // ChadFlix (owner): title-free backdrops, fetched when a title starts playing and kept in one small file; Home only reads them.
    private const val BACKDROPS_KEY = "chadflix:backdrops"
    private val backdrops = ConcurrentHashMap<String, String>() // IMDb id -> title-free backdrop, "" when TMDb has none
    private val backdropsAt = ConcurrentHashMap<String, Long>() // when each was kept: after [BACKDROP_KEEP_MS] a playback asks again
    private const val BACKDROP_KEEP_MS = 90 * 24 * 60 * 60 * 1000L
    @Volatile private var backdropsRead = false
    private val backdropsAsked: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap())

    /** Reads the kept backdrops into memory once. Blocks on one small file: off the main thread (Home's library read). */
    fun readSavedBackdrops() {
        if (backdropsRead) return
        Http.savedAnswer(BACKDROPS_KEY)?.let { text -> runCatching { JSONObject(text) }.getOrNull() }?.let { kept ->
            kept.keys().forEach { id ->
                val entry = kept.optJSONObject(id) ?: return@forEach // only {"u","t"} entries: the file never shipped another form
                backdrops.putIfAbsent(id, entry.optString("u"))
                backdropsAt.putIfAbsent(id, entry.optLong("t"))
            }
        }
        backdropsRead = true
    }

    /** A title's kept title-free backdrop, from memory only ([readSavedBackdrops]): null when none is kept (yet). */
    fun savedBackdrop(imdbId: String): String? = backdrops[imdbId]?.takeIf { it.isNotEmpty() }

    private fun fresh(imdbId: String) =
        backdrops.containsKey(imdbId) && System.currentTimeMillis() - (backdropsAt[imdbId] ?: 0L) < BACKDROP_KEEP_MS

    /**
     * ChadFlix (owner): when [imdbId] starts playing (it enters Continue Watching), its title-free backdrop is looked up in the
     * background and kept, so Home's wide card never shows the title painted in under its own logo ("BREEDER" twice). A failure
     * keeps nothing, so the next playback start tries again. Kept 90 days: a playback after that asks again (TMDb may have added
     * one), the old one showing meanwhile. Never waits: Home shows today's picture until one is kept.
     */
    fun saveBackdropLater(imdbId: String, type: String) {
        if (!imdbId.startsWith("tt") || fresh(imdbId) || !backdropsAsked.add(imdbId)) return
        warmer.execute {
            try {
                readSavedBackdrops()
                if (!fresh(imdbId)) lookUpBackdrop(imdbId, type)
            } finally { backdropsAsked.remove(imdbId) }
        }
    }

    /**
     * [imdbId]'s kept title-free backdrop, looked up and kept now when none is ([saveBackdropLater]'s lookup): a Watch Party
     * guest's lobby shows the picture the host's does. Null when the title has none or TMDb couldn't be reached. Blocks.
     */
    fun backdropNow(imdbId: String): String? {
        if (!imdbId.startsWith("tt")) return null
        readSavedBackdrops()
        if (!backdrops.containsKey(imdbId) && backdropsAsked.add(imdbId)) {
            try { lookUpBackdrop(imdbId, "movie") } finally { backdropsAsked.remove(imdbId) }
        }
        return savedBackdrop(imdbId)
    }

    /**
     * Looks up and keeps [imdbId]'s title-free backdrop: TMDb's images with no language, the best first; a title with none is
     * kept as none (""). Null when TMDb couldn't be reached, keeping nothing. Blocks: [warmer], or [backdropNow]'s caller.
     */
    private fun lookUpBackdrop(imdbId: String, type: String): String? {
        val find = answer(findUrl(imdbId), offline = false) ?: return null
        val movies = find.optJSONArray("movie_results")?.optJSONObject(0)
        val shows = find.optJSONArray("tv_results")?.optJSONObject(0)
        val tv = if (type == "series") shows != null else movies == null && shows != null
        val title = (if (tv) shows else movies)
        val found = title?.optInt("id")?.takeIf { it > 0 }?.let { id ->
            val images = answer("$BASE/${if (tv) "tv" else "movie"}/$id/images?api_key=$KEY&include_image_language=null", offline = false)
                ?: return null
            images.optJSONArray("backdrops")?.optJSONObject(0)?.text("file_path")?.let { "https://image.tmdb.org/t/p/w1280$it" }
        }
        // One writer at a time: playback and a fill each keep the whole map, so an older copy must not land last.
        synchronized(backdrops) {
            backdrops[imdbId] = found.orEmpty()
            backdropsAt[imdbId] = System.currentTimeMillis()
            Http.keep(BACKDROPS_KEY, null, JSONObject(backdrops.mapValues { (id, url) ->
                JSONObject().put("u", url).put("t", backdropsAt[id] ?: 0L) }).toString())
        }
        return found.orEmpty()
    }

    // ChadFlix (owner, .20): Continue Watching titles last played before .18 have no kept backdrop; Home fills them in once.
    private const val FILL_TRIED_KEY = "chadflix:backdrops-tried" // IMDb id -> when TMDb last couldn't be reached for it
    private const val FILL_BATCH = 3
    private val fillTried = ConcurrentHashMap<String, Long>()
    @Volatile private var fillTriedRead = false

    /**
     * Looks up the first [FILL_BATCH] of [titles] (IMDb id to type) with no kept backdrop, one after another on [warmer], the
     * same lookup playback starts. A title TMDb couldn't be reached for is remembered and skipped for a day. Each one found is
     * downloaded into the picture cache (the 1280 px copy the widened card and Home's art both show), so the card's first
     * focus reads it from disk. Then [done], on [warmer], with whether more are waiting. Home only ever reads what is kept.
     */
    fun fillBackdrops(titles: List<Pair<String, String>>, go: () -> Boolean = { true }, done: (more: Boolean) -> Unit) = warmer.execute {
        // Whatever happens, [done] runs: a throw leaves titles waiting, and the next batch can still run.
        done(runCatching { fillBatch(titles, go) }.getOrDefault(true))
    }

    /** [fillBackdrops]' batch on [warmer]: whether more titles are waiting. Stops before a title when [go] says Home lost the screen. */
    internal fun fillBatch(titles: List<Pair<String, String>>, go: () -> Boolean): Boolean {
        readSavedBackdrops()
        if (!fillTriedRead) {
            Http.savedAnswer(FILL_TRIED_KEY)?.let { runCatching { JSONObject(it) }.getOrNull() }
                ?.let { kept -> kept.keys().forEach { fillTried.putIfAbsent(it, kept.optLong(it)) } }
            fillTriedRead = true
        }
        val now = System.currentTimeMillis()
        val due = titles.filter { (id, _) -> id.startsWith("tt") && !backdrops.containsKey(id) && now - (fillTried[id] ?: 0L) >= DAY_MS }
        for ((id, type) in due.take(FILL_BATCH)) {
            if (!go()) return true // the player opened: its stream goes first; the rest wait for Home
            if (!backdropsAsked.add(id)) continue // playback is looking it up right now
            try {
                when (val url = lookUpBackdrop(id, type)) {
                    null -> {
                        fillTried[id] = now
                        Http.keep(FILL_TRIED_KEY, null, JSONObject(fillTried.toMap()).toString())
                    }
                    "" -> Unit
                    else -> if (go()) runCatching { Http.bytes(url, strict = true) }
                }
            } finally { backdropsAsked.remove(id) }
        }
        return due.size > FILL_BATCH
    }

    /** Whether Cinemeta's titles need translating: the app speaks something other than English. */
    val translates get() = java.util.Locale.getDefault().language != "en"

    /** Fetches for [offline] reads that found nothing on disk; their own threads, so rows waiting on [pool] don't queue behind. */
    private val warmer = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val warming: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap()) // newKeySet is API 24

    /**
     * TMDB's answer from disk when under a month old, else from the network (and kept). [offline] never waits on the
     * network: it fetches in the background instead, so a title Home drew from disk is translated on its next draw.
     */
    private fun answer(url: String, offline: Boolean, warm: Boolean = true): JSONObject? {
        val text = Http.savedAnswer(url, maxAgeMs = MONTH_MS) ?: when {
            !offline -> fetch(url)
            !warm -> null
            else -> { if (warming.add(url)) warmer.execute { try { fetch(url) } finally { warming.remove(url) } }; null }
        }
        return text?.let { runCatching { JSONObject(it) }.getOrNull() }
    }

    private fun fetch(url: String) = runCatching { Http.get(url, keep = true, timeoutMs = 5_000, strict = true) }.getOrNull()

    /**
     * TMDB's id for a Cinemeta title: its `moviedb_id`, else /find by its IMDb id. [byImdb]: a show's from /find only, for episode
     * runtimes, where a wrong id is a wrong runtime: `moviedb_id` can name another title (The Last of Us: 502119, TMDB's show is
     * 100088). /find is the answer the cast already keeps on disk.
     */
    private fun tmdbId(json: JSONObject, offline: Boolean, warm: Boolean = true, byImdb: Boolean = false): Int? {
        val series = json.optString("type") == "series"
        if (!byImdb || !series) json.optInt("moviedb_id").takeIf { it > 0 }?.let { return it }
        val imdb = json.text("imdb_id") ?: json.text("id")?.takeIf { it.startsWith("tt") } ?: return null
        return answer(findUrl(imdb), offline, warm)
            ?.optJSONArray(if (series) "tv_results" else "movie_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
    }

    /** TMDB's details for a Cinemeta title in the app's language, with its logos in that language. Reads [json] only. */
    private fun details(json: JSONObject, offline: Boolean): Pair<Int, JSONObject>? {
        val media = if (json.optString("type") == "series") "tv" else "movie"
        val id = tmdbId(json, offline) ?: return null
        return answer(detailsUrl(media, id), offline)?.let { id to it }
    }

    internal fun detailsUrl(media: String, id: Int) = "$BASE/$media/$id?api_key=$KEY&language=$language&append_to_response=images" +
        "&include_image_language=${language.substringBefore('-')}"

    /**
     * Cinemeta's English [json], a catalog entry or a title's details, in the app's language: name, description, poster,
     * genres and title logo; [episodes] adds each season's episode names. Changes [json] in place; what TMDB lacks stays.
     */
    fun translate(json: JSONObject, episodes: Boolean = false, offline: Boolean = false) {
        val (id, found) = runCatching { details(json, offline) }.getOrNull() ?: return
        applyTranslation(json, found, language)
        if (!episodes || json.optString("type") != "series") return
        val videos = json.optJSONArray("videos").objects()
        val seasons = seasons(videos)
        fun season(s: Int) = answer(seasonUrl(id, s), offline)
        // Disk reads stay on this thread: queued behind TMDB requests on [pool], a saved title would wait on the network.
        val answers = if (offline) seasons.map { it to season(it) }
            else pool.invokeAll(seasons.map { s -> java.util.concurrent.Callable { s to season(s) } }).mapNotNull { runCatching { it.get() }.getOrNull() }
        answers.forEach { (s, a) -> a?.let { applyEpisodes(videos, s, it) } }
        // The runtimes kept apart too, so the player reads them from one small file ([episodeRuntimes]), as in English.
        if (!offline) imdbOf(json)?.let { imdb ->
            val now = System.currentTimeMillis()
            keepRuntimes(imdb, keptRuntimes(imdb), answers.mapNotNull { (s, a) -> a?.let { s to keptSeason(it.optJSONArray("episodes").objects(), now, special = s == 0) } })
        }
    }

    /** The seasons [videos] list, specials (season 0) too: TMDB lists them as its own season 0, matched by name, else day
     *  ([applyEpisodes]). An episode with no season named is left out, not taken for a special. */
    private fun seasons(videos: List<JSONObject>) = videos.filter { it.has("season") }.map { it.optInt("season") }.filter { it >= 0 }.distinct()

    /** The season answer already kept for the guide's runtimes or translations. Disk only. */
    internal fun savedSeason(show: String, season: Int): JSONObject? {
        val id = show.removePrefix("tmdb:").toIntOrNull()
            ?: tmdbId(JSONObject().put("id", show).put("type", "series"), offline = true, warm = false) ?: return null
        return answer(seasonUrl(id, season), offline = true, warm = false)
    }

    internal fun seasonUrl(id: Int, season: Int) = "$BASE/tv/$id/season/$season?api_key=$KEY&language=$language"

    /** Where a show's episode runtimes are kept ([episodeRuntimes]): a name for [Http.keep], not a request. */
    internal fun runtimesKey(imdb: String) = "chadflix:runtimes/$imdb"

    private fun imdbOf(json: JSONObject) = json.text("imdb_id") ?: json.text("id")?.takeIf { it.startsWith("tt") }

    private fun keptRuntimes(imdb: String) = Http.savedAnswer(runtimesKey(imdb))?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    private fun keepRuntimes(imdb: String, kept: JSONObject, found: List<Pair<Int, JSONObject>>) {
        if (found.isEmpty()) return
        found.forEach { (s, runtimes) -> kept.put("$s", runtimes) }
        Http.keep(runtimesKey(imdb), null, kept.toString())
    }

    /** One season as kept: when ([at], 0 to read it again) and each episode's number and minutes; a [special]'s also its day and
     *  name, to match it by ([applyEpisodes]), and "dated", so a copy kept without them is read again. */
    private fun keptSeason(episodes: List<JSONObject>, at: Long, special: Boolean) = JSONObject().put("at", at).apply { if (special) put("dated", true) }
        .put("episodes", org.json.JSONArray(episodes.map { e ->
            JSONObject().put("episode_number", e.optInt("episode_number")).apply {
                e.optInt("runtime").takeIf { it > 0 }?.let { put("runtime", it) }
                if (special) { e.text("air_date")?.let { put("air_date", it) }; e.text("name")?.let { put("name", it) } }
            }
        }))

    /**
     * ChadFlix: each episode's runtime for a Cinemeta show in English ([translate] brings them in other languages), for the title page's
     * episode list: Cinemeta sends none. They are kept in one small answer per show, season by season (each episode's number and
     * minutes), so [offline], the title page's and the player's draw from disk, reads only that: no request, and no season's full answer
     * (crew and guest stars, about 1.3 MB for 19 seasons). Otherwise the seasons not kept yet, or kept over a month ago, are read from
     * TMDB's season answers, kept a month; so is the show's latest season a day after it was kept with another number of episodes than
     * Cinemeta lists or with an episode still missing its runtime (still airing). One /find (usually on disk already) and one request
     * per season, waiting at most [budgetMs] in all. The list then shows without the runtimes still missing, and late answers land on
     * disk for the next open. Changes [json] in place.
     */
    fun episodeRuntimes(json: JSONObject, offline: Boolean, budgetMs: Long = RUNTIME_WAIT_MS) {
        if (json.optString("type") != "series") return
        val videos = json.optJSONArray("videos").objects()
        val seasons = seasons(videos)
        if (seasons.isEmpty()) return
        val imdb = imdbOf(json) ?: return
        val kept = keptRuntimes(imdb)
        if (!offline) {
            val now = System.currentTimeMillis()
            val counts = seasons.associateWith { s -> videos.count { it.optInt("season") == s } }
            val latest = seasons.max()
            val wanted = seasons.filter { s ->
                val k = kept.optJSONObject("$s") ?: return@filter true
                val age = now - k.optLong("at")
                age > MONTH_MS || s == 0 && !k.has("dated") || s == latest && age > DAY_MS && airing(k.optJSONArray("episodes").objects(), counts.getValue(s))
            }
            if (wanted.isNotEmpty()) {
                val deadline = System.nanoTime() + budgetMs * 1_000_000
                val id = collectWithin(listOf(pool.submit(java.util.concurrent.Callable { runCatching { tmdbId(json, false, byImdb = true) }.getOrNull() })), deadline)
                    .firstOrNull()
                val found = if (id == null) emptyList() else collectWithin(wanted.map { s ->
                    pool.submit(java.util.concurrent.Callable { runCatching { seasonRuntimes(id, s, counts.getValue(s), s == latest) }.getOrNull()?.let { s to it } })
                }, deadline)
                keepRuntimes(imdb, kept, found)
            }
        }
        seasons.forEach { s -> kept.optJSONObject("$s")?.let { applyEpisodes(videos, s, it, names = false) } }
    }

    /** A season still airing, as TMDB's [episodes] show it: another number of episodes than Cinemeta's [count], or one with no runtime yet. */
    private fun airing(episodes: List<JSONObject>, count: Int) = episodes.size != count || episodes.any { it.optInt("runtime") <= 0 }

    /**
     * One season's runtimes from TMDB's answer, kept a month, as [episodeRuntimes] keeps them. The show's [latest] season, still airing
     * in a copy over a day old, is asked again behind, at most once a day; until then the copy is marked to be read again.
     */
    private fun seasonRuntimes(id: Int, season: Int, count: Int, latest: Boolean): JSONObject? {
        val url = seasonUrl(id, season)
        val saved = Http.savedAnswerWithAge(url)?.takeIf { it.second <= MONTH_MS }
        val episodes = JSONObject(saved?.first ?: fetch(url) ?: return null).optJSONArray("episodes").objects()
        val refresh = latest && saved != null && saved.second > DAY_MS && airing(episodes, count)
        if (refresh && warming.add(url)) warmer.execute { try { fetch(url) } finally { warming.remove(url) } }
        return keptSeason(episodes, if (refresh) 0L else System.currentTimeMillis(), special = season == 0)
    }

    /**
     * [translate] for a catalog's titles at once, without episodes. ponytail: whatever TMDB hasn't answered in [budgetMs]
     * stays English this time; its answer is on disk for the row's next load. A per-card fetch would lift that ceiling.
     */
    fun translateAll(titles: List<JSONObject>, offline: Boolean = false, budgetMs: Long = 3_000) {
        if (titles.isEmpty()) return
        // Disk only: on this thread, so saved rows never wait behind TMDB requests on [pool].
        if (offline) return titles.forEach { json -> runCatching { details(json, true) }.getOrNull()?.let { applyTranslation(json, it.second, language) } }
        // The workers only read; the titles change here, on the caller's thread, once each answer is in.
        val answers = pool.invokeAll(titles.map { java.util.concurrent.Callable { runCatching { details(it, offline) }.getOrNull() } },
            budgetMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        titles.zip(answers).forEach { (json, f) ->
            if (f.isDone && !f.isCancelled) runCatching { f.get() }.getOrNull()?.let { applyTranslation(json, it.second, language) }
        }
    }
}

// Add-on cast chips can lack an ID. Don't guess between people who share a name.
internal fun matchingPersonId(search: JSONObject, name: String): Int? =
    search.getJSONArray("results").objects().singleOrNull { it.optString("name").trim().equals(name.trim(), true) }
        ?.getInt("id")?.takeIf { it > 0 }

internal data class PersonCredit(val title: String, val type: String, val year: Int?)

private val creditMarks = Regex("[\\p{M}'’]+")
private val creditSeparators = Regex("[^\\p{L}\\p{N}]+")
private val creditArticle = Regex("^(?:the|a|an) ")
private fun creditTitle(name: String) = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
    .replace(creditMarks, "").replace("&", " and ").replace(creditSeparators, " ").trim().replace(creditArticle, "")
private fun creditYear(date: String?) = date?.trim()?.take(4)?.toIntOrNull()?.takeIf { it >= 1000 }

internal fun parsePersonCredits(combined: JSONObject, isDirector: Boolean): Set<PersonCredit> = buildSet {
    for (item in combined.getJSONArray(if (isDirector) "crew" else "cast").objects()) {
        if (isDirector && !item.optString("job").equals("Director", true)) continue
        val movie = when (item.optString("media_type")) {
            "movie" -> true
            "tv" -> false
            else -> continue
        }
        val key = if (movie) "title" else "name"
        val year = creditYear(item.text(if (movie) "release_date" else "first_air_date"))
        // A catalog card may still use the original title if translation missed its deadline.
        for (name in listOfNotNull(item.text(key), item.text("original_$key")).distinct()) {
            val title = creditTitle(name)
            if (title.isNotEmpty()) add(PersonCredit(title, if (movie) "movie" else "series", year))
        }
    }
}

internal fun filmography(cards: List<Meta>, currentId: String, credits: Set<PersonCredit>): List<Meta> =
    cards.filter { card ->
        val title = creditTitle(card.name)
        val year = creditYear(card.year)
        card.id != currentId && credits.any {
            it.title == title && it.type == card.type && (year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1)
        }
    }.distinctBy { it.id }.sortedByDescending { it.year.orEmpty() }.take(16)

/** Discover's filters: [type] is movie, series or anime; [decade] a year like 2010 (0: before 1980); [year] an exact year; [sort] popular, top or new. */
data class DiscoverQuery(val type: String = "movie", val genre: Int? = null, val decade: Int? = null,
                         val service: Int? = null, val sort: String = "popular", val year: Int? = null,
                         val filters: Map<String, String> = emptyMap()) {
    val media get() = if (type == "movie") "movie" else "tv"
    internal fun foreignVoteFloor(votes: Int) =
        if (type == "anime" || filters["with_companies"] == STUDIO_GHIBLI) 0 else foreignVoteFloor(filters, votes)
}

/** Explicit language picks (including Anime) and filmographies keep every match. */
internal fun foreignVoteFloor(filters: Map<String, String>, votes: Int) =
    if ("with_original_language" in filters || "with_cast" in filters || "with_crew" in filters || "with_people" in filters) 0 else votes

internal fun JSONObject.inBrowse(floor: Int) =
    floor <= 0 || optString("original_language") == "en" || optInt("vote_count") >= floor

/** TMDB's discover search for [q]: films by release date, shows by first air date; anime is Japanese animation. */
internal fun discoverUrl(q: DiscoverQuery, page: Int, region: String, language: String, today: String, key: String): String {
    val movie = q.type == "movie"
    val date = if (movie) "primary_release_date" else "first_air_date"
    val params = linkedMapOf<String, String?>("api_key" to key, "language" to language, "include_adult" to "false", "page" to "$page")
    params["with_genres"] = listOfNotNull(16.takeIf { q.type == "anime" }, q.genre).distinct().joinToString(",").ifEmpty { null }
    if (q.type == "anime") params["with_original_language"] = "ja"
    when {
        q.year != null -> { params["$date.gte"] = "${q.year}-01-01"; params["$date.lte"] = "${q.year}-12-31" }
        q.decade == 0 -> params["$date.lte"] = "1979-12-31"
        q.decade != null -> { params["$date.gte"] = "${q.decade}-01-01"; params["$date.lte"] = "${q.decade + 9}-12-31" }
    }
    if (q.service != null) { params["with_watch_providers"] = "${q.service}"; params["watch_region"] = region }
    params.putAll(q.filters)
    when (q.sort) {
        "top" -> { params["sort_by"] = "vote_average.desc"; params["vote_count.gte"] = params["vote_count.gte"] ?: "300" }
        "new" -> {
            params["sort_by"] = "$date.desc"; params["vote_count.gte"] = params["vote_count.gte"] ?: "20"
            val lte = params["$date.lte"]
            if (lte == null || lte > today) params["$date.lte"] = today // not yet out: nothing to play
        }
        "old" -> params["sort_by"] = "$date.asc"
        "votes" -> params["sort_by"] = "vote_count.desc"
        "box" -> params["sort_by"] = "revenue.desc"
        else -> params["sort_by"] = "popularity.desc"
    }
    return "https://api.themoviedb.org/3/discover/${q.media}?" +
        params.entries.filter { it.value != null }.joinToString("&") { (k, v) -> "$k=${java.net.URLEncoder.encode(v, "UTF-8")}" }
}

/** A TMDB result as a Stremio meta, under its IMDb id; the meta add-on fills in the logo, runtime and rating. */
internal fun discoverMeta(t: JSONObject, imdb: String, movie: Boolean, genreNames: Map<Int, String>,
                          date: String? = t.text(if (movie) "release_date" else "first_air_date")): Meta {
    val image = { path: String?, size: String -> path?.takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/$size$it" } }
    return Meta(JSONObject()
        .put("id", imdb).put("type", if (movie) "movie" else "series")
        .put("name", t.text(if (movie) "title" else "name") ?: t.text("original_title") ?: t.text("original_name") ?: imdb)
        .putOpt("poster", image(t.text("poster_path"), "w342"))
        .putOpt("background", image(t.text("backdrop_path"), "w1280"))
        .putOpt("description", t.text("overview"))
        .putOpt("releaseInfo", date?.take(4))
        .put("genres", org.json.JSONArray(t.optJSONArray("genre_ids")?.let { ids -> (0 until ids.length()).mapNotNull { genreNames[ids.optInt(it)] } }.orEmpty())))
}

internal fun JSONObject.matchedTitle(type: String): JSONObject? {
    val movies = optJSONArray("movie_results")?.optJSONObject(0)
    val shows = optJSONArray("tv_results")?.optJSONObject(0)
    return if (type == "series") shows ?: movies else movies ?: shows
}

/** The title's original language from a TMDb /find answer ("ko"), or null when it has none. */
internal fun parseOriginalLanguage(find: JSONObject, type: String): String? {
    val target = find.matchedTitle(type) ?: return null
    return when (val code = target.optString("original_language").trim().lowercase()) {
        "", "xx", "null" -> null // xx: no spoken language
        "cn" -> "zh" // TMDb's code for Cantonese
        else -> code
    }
}

/**
 * TMDB's details [t] (a film or a show) over Cinemeta's English [json]. TMDB answers an untranslated title with its
 * original one, and 기생충 reads no better than Parasite: then the English name stays.
 */
internal fun applyTranslation(json: JSONObject, t: JSONObject, language: String) {
    val show = !t.has("title")
    val name = t.text(if (show) "name" else "title")
    val original = t.text(if (show) "original_name" else "original_title")
    val translated = name?.takeUnless { it == original && t.optString("original_language") !in setOf(language.substringBefore('-'), "en") }
    val logo = t.optJSONObject("images")?.optJSONArray("logos").objects().firstNotNullOfOrNull { it.text("file_path") }
    if (translated != null && translated != json.text("name")) {
        json.put("name", translated)
        if (logo == null) json.remove("logo") // Cinemeta's logo is the English title as a picture
    }
    logo?.let { json.put("logo", "https://image.tmdb.org/t/p/w500$it") }
    t.text("overview")?.let { json.put("description", it) }
    t.text("poster_path")?.let { json.put("poster", "https://image.tmdb.org/t/p/w342$it") }
    t.optJSONArray("genres").objects().mapNotNull { it.text("name") }.takeIf { it.isNotEmpty() }
        ?.let { json.put("genres", org.json.JSONArray(it)) }
}

/**
 * TMDB's special ([theirs]) for Cinemeta's special [v] (of [own]): first the only one of the same name, when [v] is Cinemeta's only
 * one of that name too (names by their letters and digits only); else, when no name matches, the only one aired the same day, when
 * [v] is Cinemeta's only one that day and that special's name isn't another of Cinemeta's. Null otherwise. The name goes first:
 * Cinemeta's day is often the next one in UTC, so a day alone can land on a special aired the day after (review-rc3).
 */
internal fun specialMatch(v: JSONObject, own: List<JSONObject>, theirs: List<JSONObject>): JSONObject? {
    val ownName = { o: JSONObject -> plainName(o.text("title") ?: o.text("name")) }
    val name = ownName(v)
    if (name != null) {
        val named = theirs.filter { plainName(it.text("name")) == name }
        if (named.isNotEmpty()) return named.singleOrNull()?.takeIf { own.count { o -> ownName(o) == name } == 1 }
    }
    val day = v.text("released")?.take(10) ?: return null
    val sameDay = theirs.singleOrNull { it.text("air_date") == day } ?: return null
    if (own.count { it.text("released")?.take(10) == day } != 1) return null
    val theirName = plainName(sameDay.text("name"))
    return sameDay.takeUnless { theirName != null && own.any { o -> o !== v && ownName(o) == theirName } }
}

private fun plainName(name: String?) = name?.lowercase()?.filter(Char::isLetterOrDigit)?.takeIf { it.isNotEmpty() }

/** "Épisode 3": TMDB's stand-in for a name nobody translated; the English one says more. */
private val placeholderEpisode = Regex("""^\S+ \d+$""")

/**
 * TMDB's [season] over Cinemeta's episodes ([videos], all seasons): each episode's runtime in minutes where it has none, and with
 * [names] its name and overview in the app's language. A season numbered differently (anime, split seasons) is left alone: a name
 * or a runtime on the wrong episode is worse than none. Specials are numbered differently almost everywhere (South Park: Cinemeta
 * 35 with gaps), so each is matched on its own ([specialMatch]).
 */
internal fun applyEpisodes(videos: List<JSONObject>, season: Int, answer: JSONObject, names: Boolean = true) {
    val own = videos.filter { it.optInt("season") == season }
    val episodes = answer.optJSONArray("episodes").objects()
    val theirs = episodes.associateBy { it.optInt("episode_number") }
    if (season != 0 && own.size != theirs.size) return
    for (v in own) {
        val e = (if (season == 0) specialMatch(v, own, episodes) else theirs[v.optInt("episode")]) ?: continue
        if (v.text("runtime") == null) e.optInt("runtime").takeIf { it > 0 }?.let { v.put("runtime", it.toString()) }
        if (!names) continue
        e.text("name")?.takeUnless(placeholderEpisode::matches)?.let { v.put(if (v.has("title")) "title" else "name", it) }
        e.text("overview")?.let { v.put("overview", it) }
    }
}

/**
 * The answers of [futures] done by [deadline] (System.nanoTime), in order, each waited for only as long as is left. Nothing is
 * cancelled: a late request still finishes and keeps its answer on disk. Failed or null answers are left out.
 */
internal fun <T : Any> collectWithin(futures: List<java.util.concurrent.Future<T?>>, deadline: Long): List<T> = futures.mapNotNull { f ->
    val left = deadline - System.nanoTime()
    runCatching { if (f.isDone) f.get() else if (left > 0) f.get(left, java.util.concurrent.TimeUnit.NANOSECONDS) else null }.getOrNull()
}
