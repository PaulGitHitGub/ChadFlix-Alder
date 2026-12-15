package dev.alder

import org.json.JSONObject

internal data class Pick(val key: String, val label: String)
internal const val STUDIO_GHIBLI = "10342"
internal data class Person(val id: Int, val name: String, val role: String, val photo: String?)
/** The filter panel's rows, top to bottom. Sort isn't one: it lives on the results heading. */
internal enum class Facet(val title: Int) {
    GENRE(R.string.discover_genre), YEAR(R.string.discover_year), PEOPLE(R.string.ex_people),
    STUDIO(R.string.ex_studio), LANGUAGE(R.string.group_language)
}

internal data class ExploreQuery(
    val type: String = "movie", val genres: List<Pick> = emptyList(), val any: Boolean = false,
    val person: Person? = null, val choices: Map<Facet, Pick> = emptyMap(), val sort: String = "popular",
    val excludedGenres: String? = null
) {
    val movie get() = type == "movie"
    val media get() = if (movie) "movie" else "tv"

    fun sortOptions() = buildList {
        add("popular" to R.string.discover_sort_popular)
        add("top" to R.string.discover_sort_top)
        add("new" to R.string.discover_sort_new)
        add("old" to R.string.ex_old)
        add("votes" to R.string.showing_most_watched)
        if (movie) add("box" to R.string.showing_blockbusters)
    }

    fun without(f: Facet) = when (f) {
        Facet.PEOPLE -> copy(person = null)
        Facet.GENRE -> copy(genres = emptyList())
        else -> copy(choices = choices - f)
    }

    fun afterFilterEdit(edited: ExploreQuery) =
        if (excludedGenres != null && edited != this) edited.copy(excludedGenres = null) else edited

    fun discover(): DiscoverQuery {
        val date = if (movie) "primary_release_date" else "first_air_date"
        val params = buildMap {
            if (genres.isNotEmpty()) put("with_genres", genres.joinToString(if (any) "|" else ",") { it.key })
            choices[Facet.YEAR]?.key?.split(":")?.let {
                if (it.first().isNotEmpty()) put("$date.gte", it.first() + "-01-01")
                put("$date.lte", it.last() + "-12-31")
            }
            choices[Facet.STUDIO]?.let { put(if (movie) "with_companies" else "with_networks", it.key) }
            choices[Facet.LANGUAGE]?.let { put("with_original_language", it.key) }
            val narrowed = isNotEmpty() || person != null
            excludedGenres?.let { put("without_genres", it) }
            val sortFloor = when (sort) {
                "top" -> if (movie) (if (narrowed) 500 else 3000) else (if (narrowed) 200 else 1000)
                "old" -> if (movie) 1000 else 100
                else -> 0
            }
            if (sortFloor > 0 && (movie || person == null)) put("vote_count.gte", sortFloor.toString())
            if (movie && person != null) put(when(person.role) {
                "actor" -> "with_cast"
                "any" -> "with_people"
                else -> "with_crew"
            }, person.id.toString())
        }
        return DiscoverQuery(type, sort = sort, filters = params)
    }

    companion object {
        /**
         * ChadFlix: Search's filters for a Movies or Shows row's More tile, from its source ("28:top_rated", "g:new",
         * "a:trending~35"): the row's genre (A24 as the studio; Anime as Animation, its genre, in Japanese; All Genres
         * excludes News, Soap and Talk for shows), and the sort nearest its list: Trending (and the lists Search can't mirror) popular, Top Rated top,
         * New Releases new, Most Watched votes, Blockbusters box.
         */
        fun forRow(type: String, row: String): ExploreQuery {
            val movie = type == "movie"
            val key = row.substringBefore(':')
            val list = row.substringAfter(':', "trending")
            val sort = when (list.substringBefore('~')) {
                "top_rated" -> "top"; "new" -> "new"; "most_watched" -> "votes"; "blockbusters" -> "box" // films only
                else -> "popular"
            }
            fun genre(id: Int?) = HomeStyle.genres(movie).firstOrNull { it.first == id }?.let { Pick("${it.first}", it.second) }
            val q = ExploreQuery(type, sort = sort)
            return when (key) {
                HomeStyle.ALL -> if (movie) q else q.copy(excludedGenres = ALL_SHOWS_EXCLUDED_GENRES)
                "a" -> q.copy(genres = listOfNotNull(genre(16), genre(list.substringAfter('~', "").toIntOrNull())),
                    choices = mapOf(Facet.LANGUAGE to Pick("ja", java.util.Locale.forLanguageTag("ja").displayLanguage)))
                "-${HomeStyle.A24_COMPANY}" -> q.copy(choices = mapOf(Facet.STUDIO to Pick("${HomeStyle.A24_COMPANY}", "A24")))
                else -> q.copy(genres = listOfNotNull(genre(key.toIntOrNull())))
            }
        }
    }
}

internal object ExploreCatalogue {
    /** [metas]: a list's own films (an add-on's catalog), in place of TMDb's [titles]. */
    data class Page(val titles: List<JSONObject>, val count: Int, val last: Boolean, val metas: List<Meta>? = null,
                    val nextOffset: Int? = null, val filtered: Boolean = false)

    fun people(query: String): List<Person> {
        val list = Tmdb.exploreRequest("search/person", mapOf("query" to query)).optJSONArray("results").objects()
        return list.sortedByDescending { it.optDouble("popularity", 0.0) }.map {
            Person(it.getInt("id"), it.getString("name"), when(it.text("known_for_department")) {
                "Acting" -> "actor"; "Writing" -> "writer"; "Directing" -> "director"; else -> "any"
            }, it.text("profile_path"))
        }
    }

    /**
     * The Directors & Cast pop-up before anything is typed: the director and top-billed cast of the most-voted titles of
     * the last five years plus today's popular ones with a real following, most popular first (TMDb's own person
     * popularity). The catalogue's first popular page alone (12 brand-new, often foreign, titles) gave little-known
     * directors. The finished list is kept for a day ([PEOPLE_KEY]) and built ahead by [warmPeople], so an open waits on
     * the network (about 60 credit asks) only when Search hasn't had time to build it first.
     */
    fun popularPeople(movie: Boolean): List<Person> {
        val job = peopleJob(movie)
        fun forget() = synchronized(peopleJobs) { if (peopleJobs[movie] === job) peopleJobs.remove(movie) }
        val (people, complete) = runCatching { job.second.get() }.getOrElse { forget(); throw it }
        if (!complete) forget() // some asks failed: shown as it is, built again on the next open
        return people
    }

    /** Starts building [popularPeople] in the background if it isn't built or building; Search calls it once it has loaded. */
    fun warmPeople(movie: Boolean) { peopleJob(movie) }

    private fun peopleJob(movie: Boolean) = synchronized(peopleJobs) { // a lock, not ConcurrentHashMap.compute: that needs API 24
        val now = System.currentTimeMillis()
        peopleJobs[movie]?.takeIf { now - it.first < DAY_MS }
            ?: (now to peopleThread.submit(java.util.concurrent.Callable { savedPeople(movie) })).also { peopleJobs[movie] = it }
    }

    private val peopleJobs = HashMap<Boolean, Pair<Long, java.util.concurrent.Future<Pair<List<Person>, Boolean>>>>()
    // Its own threads: the build waits on its asks from one, and the asks use three more, so Search's catalogue
    // (on Tmdb.pool) never queues behind its 60 credits.
    private val peopleThread = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val peopleAsks = java.util.concurrent.Executors.newFixedThreadPool(3)

    /** The list and whether every ask answered; only a complete list is kept for the day. */
    private fun savedPeople(movie: Boolean): Pair<List<Person>, Boolean> {
        val key = PEOPLE_KEY + movie
        Http.savedAnswer(key, maxAgeMs = DAY_MS)?.let { saved ->
            runCatching { return org.json.JSONArray(saved).objects().map { Person(it.getInt("id"), it.getString("name"), it.getString("role"), it.text("photo")) } to true }
        }
        val (people, complete) = buildPeople(movie)
        if (people.isEmpty()) throw java.io.IOException("No popular people") // offline: the pop-up says so, and the next open asks again
        if (complete) Http.keep(key, null, org.json.JSONArray(people.map {
            JSONObject().put("id", it.id).put("name", it.name).put("role", it.role).put("photo", it.photo ?: JSONObject.NULL)
        }).toString())
        return people to complete
    }

    private fun buildPeople(movie: Boolean): Pair<List<Person>, Boolean> {
        val media = if (movie) "movie" else "tv"
        val date = if (movie) "primary_release_date" else "first_air_date"
        val since = "${java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) - POPULAR_YEARS}-01-01" // the same all year: one cache entry
        val asks = (1..VOTED_PAGES).map { page -> mapOf("sort_by" to "vote_count.desc", "$date.gte" to since, "page" to "$page") } +
            mapOf("sort_by" to "popularity.desc", "vote_count.gte" to if (movie) "300" else "100")
        var complete = true
        fun <T> all(jobs: List<() -> T?>): List<T> = peopleAsks.invokeAll(jobs.map { job -> java.util.concurrent.Callable { runCatching(job).getOrNull() } })
            .map { runCatching { it.get() }.getOrNull() }.also { answers -> if (null in answers) complete = false }.filterNotNull()
        val titles = all(asks.map { params -> { Tmdb.exploreRequest("discover/$media", params).optJSONArray("results").objects() } })
            .flatten().distinctBy { it.getInt("id") }
        val credits = all(titles.map { t -> { Tmdb.exploreRequest("$media/${t.getInt("id")}/credits") } })
        fun person(it: JSONObject, role: String) = it.optDouble("popularity", 0.0) to Person(it.getInt("id"), it.getString("name"), role, it.text("profile_path"))
        return credits.flatMap { c ->
            c.optJSONArray("cast").objects().take(3).map { person(it, "actor") } +
                c.optJSONArray("crew").objects().filter { it.text("job") == "Director" }.take(1).map { person(it, "director") }
        }.filter { it.second.photo != null }.distinctBy { it.second.id }.sortedByDescending { it.first }.map { it.second } to complete
    }

    private const val POPULAR_YEARS = 5
    private const val VOTED_PAGES = 2
    private const val DAY_MS = 24 * 3600_000L
    private const val PEOPLE_KEY = "chadflix:popular-people:" // not a URL: the day cache's name for the built list

    private fun credits(q: ExploreQuery): List<JSONObject> {
        val person = requireNotNull(q.person)
        val data = Tmdb.exploreRequest("person/${person.id}/${q.media}_credits")
        val cast = if (person.role in listOf("actor", "any")) data.optJSONArray("cast").objects() else emptyList()
        val crew = data.optJSONArray("crew").objects().filter {
            when(person.role) {
                "writer" -> it.text("department") == "Writing"
                "director" -> it.text("job") in listOf("Director", "Series Director")
                else -> person.role == "any"
            }
        }
        // Guest spots (under 5 episodes) drop out for actors only: a show's directors and writers often have 1–4.
        return (cast.filter { q.movie || it.optInt("episode_count", 5) >= 5 } + crew).distinctBy { it.getInt("id") }
    }

    internal fun localOrder(rows: List<JSONObject>, q: ExploreQuery): List<JSONObject> {
        val date = if (q.movie) "release_date" else "first_air_date"
        return when (q.sort) {
            "new" -> rows.sortedByDescending { it.optString(date) }
            "old" -> rows.sortedBy { it.text(date) ?: "9999" }
            "votes" -> rows.sortedByDescending { it.optInt("vote_count") }
            "top" -> rows.sortedWith(compareByDescending<JSONObject> { it.optInt("vote_count") >= 100 }
                .thenByDescending { it.optDouble("vote_average",0.0) })
            else -> rows.sortedByDescending { it.optDouble("popularity",0.0) }
        }
    }

    /** Filmographies keep every entry with its mark, like other lists. */
    internal fun catalogueTitles(q: ExploreQuery, found: List<JSONObject>): List<JSONObject> {
        if (!q.movie) return found
        CinemaOnly.noteTmdb(found)
        return if (q.person != null) found else found.filterNot {
            it.optInt("id").let { id -> CinemaOnly.hidesTmdb(id) || Watched.hidesTmdb(id) }
        }
    }

    fun page(q: ExploreQuery, page: Int, foreignVotes: Int): Page {
        if (!q.movie && q.person != null) {
            val params = q.discover().filters
            val rows = credits(q).filter {
                val genres = it.optJSONArray("genre_ids").let { ids -> (0 until (ids?.length() ?: 0)).map { i -> ids!!.getInt(i).toString() } }
                val date = it.optString("first_air_date")
                (q.genres.isEmpty() || if (q.any) q.genres.any { g -> g.key in genres } else q.genres.all { g -> g.key in genres }) &&
                    date >= params["first_air_date.gte"].orEmpty() && date <= (params["first_air_date.lte"] ?: "9999") &&
                    (params["with_original_language"]?.equals(it.text("original_language")) != false)
            }
            val sorted = localOrder(rows,q)
            return Page(sorted.drop((page-1)*20).take(20), sorted.size, page*20 >= sorted.size)
        }
        val query = q.discover()
        val answer = Tmdb.discoverPage(query, page)
        val floor = query.foreignVoteFloor(foreignVotes)
        val titles = catalogueTitles(q, answer.optJSONArray("results").objects().filter { it.inBrowse(floor) })
        if (q.movie && q.person?.role in listOf("director", "writer")) {
            val ids = credits(q).map { it.getInt("id") }.toSet()
            return Page(titles.filter { it.getInt("id") in ids }, -1, page >= minOf(500, answer.optInt("total_pages")))
        }
        // The rail plans against all source pages. A filtered suggestion can only count titles actually seen.
        return Page(titles, answer.optInt("total_results"), page >= minOf(500, answer.optInt("total_pages")), filtered = floor > 0)
    }

    private fun detailParams(media: String): Map<String, String> {
        val cert = if (media == "movie") "release_dates" else "content_ratings"
        return mapOf("append_to_response" to "external_ids,credits,$cert")
    }

    fun movieDetailsUrl(id: Int) = Tmdb.exploreUrl("movie/$id", detailParams("movie"))

    /** A title's details for the info panel and OK: IMDb id, cast, certificate. Its logo comes by IMDb id (Images.logoFor). */
    fun details(meta: Meta): JSONObject {
        var media = if (meta.type == "movie") "movie" else "tv"
        val id = if (!meta.id.startsWith("tt")) meta.id.substringAfter(':') else {
            val url = Tmdb.findUrl(meta.id)
            val found = JSONObject(Http.savedAnswer(url) ?: Http.get(url, keep = true, timeoutMs = 6000, strict = true))
            fun match() = found.optJSONArray("${media}_results")?.optJSONObject(0)?.optInt("id")?.takeIf { it > 0 }
            match() ?: run {
                media = if (media == "movie") "tv" else "movie"
                match() ?: throw java.io.IOException("Not on TMDb")
            }
        }
        return Tmdb.exploreRequest("$media/$id", detailParams(media))
    }

    /** A sparse Letterboxd entry can lack a plot even after the localized details request. The IMDb lookup
     * already kept its unlocalized synopsis. If it has none, use the same metadata providers as the title page. */
    fun listPlot(meta: Meta, key: String): String? {
        if (meta.id.startsWith("tt")) {
            val find = Http.savedAnswer(Tmdb.findUrl(meta.id))?.let { runCatching { JSONObject(it) }.getOrNull() }
            find?.matchedTitle(meta.type)?.text("overview")?.let { return it }
        }
        val addons = Stremio.savedAddons(key).orEmpty()
        return addons.savedMeta(meta.type, meta.id)?.description ?: addons.meta(meta.type, meta.id)?.description
    }
}
