package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationTest {

    private fun cinemeta(name: String) = JSONObject().put("id", "tt1").put("type", "movie").put("name", name)
        .put("description", "English story").put("poster", "https://metahub/poster.jpg").put("logo", "https://metahub/logo.png")
        .put("genres", JSONArray(listOf("Drama")))

    private fun logos(vararg paths: String) = JSONObject().put("logos", JSONArray(paths.map { JSONObject().put("file_path", it) }))

    @Test
    fun translatesNameDescriptionPosterAndGenres() {
        val json = cinemeta("The Intouchables")
        applyTranslation(json, JSONObject().put("title", "Intouchables").put("original_title", "Intouchables")
            .put("original_language", "fr").put("overview", "Histoire").put("poster_path", "/fr.jpg")
            .put("genres", JSONArray().put(JSONObject().put("name", "Drame"))).put("images", logos("/logo-fr.png")), "fr-FR")

        val meta = Meta(json)
        assertEquals("Intouchables", meta.name)
        assertEquals("Histoire", meta.description)
        assertEquals("https://image.tmdb.org/t/p/w342/fr.jpg", meta.poster)
        assertEquals("https://image.tmdb.org/t/p/w500/logo-fr.png", meta.logo)
        assertEquals(listOf("Drame"), meta.genres)
    }

    @Test
    fun dropsTheEnglishLogoWhenTheNameChangesWithoutALogoInTheLanguage() {
        val json = cinemeta("Spirited Away")
        applyTranslation(json, JSONObject().put("title", "Le Voyage de Chihiro").put("original_title", "千と千尋の神隠し")
            .put("original_language", "ja").put("images", logos()), "fr-FR")
        assertEquals("Le Voyage de Chihiro", json.getString("name"))
        assertFalse(json.has("logo"))
    }

    @Test
    fun keepsEnglishWhenTmdbOnlyHasTheOriginalTitle() {
        val json = cinemeta("Parasite")
        applyTranslation(json, JSONObject().put("title", "기생충").put("original_title", "기생충")
            .put("original_language", "ko").put("overview", ""), "fr-FR")
        assertEquals("Parasite", json.getString("name"))
        assertEquals("https://metahub/logo.png", json.getString("logo"))
        assertEquals("English story", json.getString("description"))
    }

    @Test
    fun translatesShowNames() {
        val json = cinemeta("Money Heist").put("type", "series")
        applyTranslation(json, JSONObject().put("name", "La casa de papel").put("original_name", "La casa de papel")
            .put("original_language", "es"), "es-ES")
        assertEquals("La casa de papel", json.getString("name"))
    }

    private fun episode(season: Int, number: Int, name: String) =
        JSONObject().put("id", "tt1:$season:$number").put("season", season).put("episode", number).put("name", name).put("overview", "English")

    private fun season(vararg names: String) = JSONObject().put("episodes",
        JSONArray(names.mapIndexed { i, n -> JSONObject().put("episode_number", i + 1).put("name", n).put("overview", if (i == 0) "Résumé" else "") }))

    @Test
    fun translatesEpisodesKeepingEnglishWhereTmdbHasNone() {
        val videos = listOf(episode(1, 1, "Pilot"), episode(1, 2, "Cat's in the Bag"), episode(2, 1, "Seven Thirty-Seven"))
        applyEpisodes(videos, 1, season("Chute libre", "Épisode 2"))

        assertEquals("Chute libre", videos[0].getString("name"))
        assertEquals("Résumé", videos[0].getString("overview"))
        assertEquals("Cat's in the Bag", videos[1].getString("name")) // TMDB's placeholder name
        assertEquals("English", videos[1].getString("overview"))
        assertEquals("Seven Thirty-Seven", videos[2].getString("name")) // another season
    }

    @Test
    fun leavesASeasonNumberedDifferentlyAlone() {
        val videos = listOf(episode(1, 1, "Pilot"), episode(1, 2, "Second"))
        applyEpisodes(videos, 1, season("Un", "Deux", "Trois"))
        assertTrue(videos.map { it.getString("name") } == listOf("Pilot", "Second"))
    }

    private fun timedSeason(vararg minutes: Int) = JSONObject().put("episodes", JSONArray(minutes.mapIndexed { i, m ->
        JSONObject().put("episode_number", i + 1).put("name", "Épisode ${i + 1}").put("overview", "Résumé").put("runtime", m) }))

    @Test
    fun copiesTmdbRuntimesInEnglishWithoutTouchingNames() {
        val videos = listOf(episode(1, 1, "Pilot"), episode(1, 2, "Cat's in the Bag"), episode(2, 1, "Seven Thirty-Seven"))
        applyEpisodes(videos, 1, timedSeason(58, 0), names = false)
        assertEquals("58", videos[0].getString("runtime"))
        assertTrue(!videos[1].has("runtime")) // TMDB has none for it: none, no guess
        assertEquals("Pilot", videos[0].getString("name")) // English stays Cinemeta's
        assertEquals("English", videos[0].getString("overview"))
        assertTrue(!videos[2].has("runtime")) // another season
        assertEquals(58L, Meta(JSONObject().put("id", "tt1").put("videos", JSONArray(videos))).videos.first().runtime?.toLongOrNull())
    }

    @Test
    fun keepsAnAddonsOwnRuntimeAndSkipsAMisnumberedSeason() {
        val own = listOf(episode(1, 1, "Pilot").put("runtime", "47"))
        applyEpisodes(own, 1, timedSeason(58), names = false)
        assertEquals("47", own[0].getString("runtime"))
        val split = listOf(episode(1, 1, "Pilot"), episode(1, 2, "Second"))
        applyEpisodes(split, 1, timedSeason(58, 49, 50), names = false)
        assertTrue(split.none { it.has("runtime") })
        // Other languages get them with the names.
        val french = listOf(episode(1, 1, "Pilot"))
        applyEpisodes(french, 1, timedSeason(58))
        assertEquals("58", french[0].getString("runtime"))
        assertEquals("Résumé", french[0].getString("overview"))
    }

    @Test
    fun runtimesWaitNoLongerThanTheBudget() {
        assertEquals(1_500L, Tmdb.RUNTIME_WAIT_MS)
        val done = java.util.concurrent.FutureTask<Int?> { 1 }.also { it.run() }
        val never = java.util.concurrent.FutureTask<Int?> { 2 } // never run: a request that hangs
        val failed = java.util.concurrent.FutureTask<Int?> { error("404") }.also { it.run() }
        val start = System.nanoTime()
        assertEquals(listOf(1), collectWithin(listOf(done, never, failed), start + 200_000_000))
        val waitedMs = (System.nanoTime() - start) / 1_000_000
        assertTrue("waited $waitedMs ms", waitedMs in 150..1_000)
        assertTrue(!never.isCancelled) // a late answer still lands on disk for the next open
        // Past the deadline, only what is already done counts, at once.
        val late = System.nanoTime()
        assertEquals(listOf(1), collectWithin(listOf(done, never), late - 1))
        assertTrue((System.nanoTime() - late) / 1_000_000 < 50)
    }

    // Criminal Minds' 19 seasons as TMDB answers them (1.27 MB in all, measured 2026-12-08): each episode with its crew and guest stars.
    private val longShowCounts = listOf(22, 23, 20, 26, 23, 24, 24, 24, 24, 23, 22, 22, 22, 15, 10, 10, 10, 10, 10)

    private fun fullSeason(count: Int) = JSONObject().put("episodes", JSONArray((1..count).map { n ->
        fun person(i: Int) = JSONObject().put("id", 1_000_000 + i).put("name", "Person Name $i").put("original_name", "Person Name $i")
            .put("credit_id", "52542282760ee313280017f9").put("profile_path", "/abcdefghijklmnopqrstuvwxyz.jpg").put("popularity", 3.5)
            .put("gender", 2).put("adult", false).put("known_for_department", "Acting")
        JSONObject().put("episode_number", n).put("name", "Episode $n").put("runtime", 42).put("overview", "x".repeat(300))
            .put("crew", JSONArray((1..6).map { person(it).put("job", "Director").put("department", "Directing") }))
            .put("guest_stars", JSONArray((1..7).map { person(it).put("character", "Character $it").put("order", it) }))
    }))

    /**
     * The title page's first draw from disk reads the saved runtimes ([Tmdb.episodeRuntimes], offline) before it shows. Benchmark for a
     * 19-season show: every season saved as TMDB sends it, one fresh pass done (as on the last open), then the saved pass timed.
     */
    @Test
    fun savedRuntimesOfALongShowReadQuickly() {
        val oldDirectory = Http.saved
        val directory = java.nio.file.Files.createTempDirectory("runtimes").toFile()
        // Cinemeta's moviedb_id is not used for runtimes (it can name another title): its seasons are not on disk.
        fun show() = JSONObject().put("id", "tt0452046").put("type", "series").put("moviedb_id", 999).put("videos", JSONArray(
            longShowCounts.flatMapIndexed { i, count -> (1..count).map { episode(i + 1, it, "Episode $it") } }))
        try {
            Http.saved = directory
            Http.keep(Tmdb.findUrl("tt0452046"), null, JSONObject().put("tv_results", JSONArray().put(JSONObject().put("id", 4057))).toString())
            var bytes = 0
            longShowCounts.forEachIndexed { i, count -> fullSeason(count).toString().also { bytes += it.length; Http.keep(Tmdb.seasonUrl(4057, i + 1), null, it) } }
            Tmdb.episodeRuntimes(show(), offline = false) // the last open's fresh pass, all from disk
            val times = (1..15).map {
                val json = show()
                val start = System.nanoTime()
                Tmdb.episodeRuntimes(json, offline = true)
                ((System.nanoTime() - start) / 1_000) to json
            }
            val median = times.map { it.first }.sorted()[times.size / 2]
            println("BENCH saved runtimes, 19 seasons, ${bytes / 1024} KB of season answers: median ${median / 1000.0} ms")
            assertTrue(Meta(times.last().second).videos.all { it.runtime == "42" })
            assertTrue("median $median µs", median < 20_000) // the old pass parsed every season: 19.5 ms on the build Mac
        } finally {
            Http.saved = oldDirectory
            directory.deleteRecursively()
        }
    }

    private fun withSaved(test: () -> Unit) {
        val oldDirectory = Http.saved
        val directory = java.nio.file.Files.createTempDirectory("tmdb").toFile()
        try {
            Http.saved = directory
            test()
        } finally {
            Http.saved = oldDirectory
            directory.deleteRecursively()
        }
    }

    @Test
    fun aSeasonStillAiringIsReadAgainADayLater() = withSaved {
        Http.keep(Tmdb.findUrl("tt2"), null, JSONObject().put("tv_results", JSONArray().put(JSONObject().put("id", 7))).toString())
        fun show() = JSONObject().put("id", "tt2").put("type", "series")
            .put("videos", JSONArray((1..3).map { JSONObject().put("id", "tt2:1:$it").put("season", 1).put("episode", it) }))
        fun runtimes(json: JSONObject) = Meta(json).videos.map { it.runtime }
        Http.keep(Tmdb.seasonUrl(7, 1), null, timedSeason(40, 41).toString()) // kept before the third episode was listed
        assertEquals(listOf(null, null, null), runtimes(show().also { Tmdb.episodeRuntimes(it, offline = false) }))
        Http.keep(Tmdb.seasonUrl(7, 1), null, timedSeason(40, 41, 42).toString()) // TMDB has it now
        // The same day: the kept runtimes stand, nothing is read again.
        assertEquals(listOf(null, null, null), runtimes(show().also { Tmdb.episodeRuntimes(it, offline = false) }))
        // A day later the season is read again, and the title page's draw from disk then has all three.
        val kept = JSONObject(Http.savedAnswer(Tmdb.runtimesKey("tt2"))!!)
        kept.getJSONObject("1").put("at", System.currentTimeMillis() - 25 * 3_600_000L)
        Http.keep(Tmdb.runtimesKey("tt2"), null, kept.toString())
        Tmdb.episodeRuntimes(show(), offline = false)
        assertEquals(listOf("40", "41", "42"), runtimes(show().also { Tmdb.episodeRuntimes(it, offline = true) }))
    }

    /**
     * Specials are TMDB's season 0, numbered differently (South Park: Cinemeta's 35 with gaps): each is matched by its name, else
     * by its day, and one matched by neither has no length (never the show's). Cinemeta's day is often the next one in UTC.
     */
    @Test
    fun specialsGetTheirOwnRuntimesByNameOrDay() = withSaved {
        Http.keep(Tmdb.findUrl("tt3"), null, JSONObject().put("tv_results", JSONArray().put(JSONObject().put("id", 9))).toString())
        fun special(n: Int, day: String?, name: String) = JSONObject().put("id", "tt3:0:$n").put("season", 0).put("episode", n).put("name", name)
            .apply { day?.let { put("released", "${it}T00:00:00.000Z") } }
        fun show() = JSONObject().put("id", "tt3").put("type", "series").put("videos", JSONArray(listOf(
            special(1, "1997-08-14", "Cartman Gets an Anal Probe: The Unaired and Uncut Original Pilot"), // by name, on another day
            special(2, "1992-12-16", "The Spirit of Christmas (Jesus vs. Frosty)"), // by name, a day off
            special(3, "2002-06-20", "Great Destinations"), // two that day: by name
            special(4, "2002-06-20", "Something Else"), // that day, but no name matches: none
            special(5, "2011-10-10", "Behind the Scenes"), // no name match: the only one that day
            special(6, "2025-02-01", "Lumon Is Listening"), // the only one that day, but TMDB's that day is another of Cinemeta's names
            special(7, "2025-02-02", "Recap"), // two "Recap" on Cinemeta: neither takes TMDB's one
            special(8, "2025-03-01", "Recap"),
            special(9, null, "Not on TMDB"),
        ) + (1..2).map { JSONObject().put("id", "tt3:1:$it").put("season", 1).put("episode", it) }))
        fun tmdb(n: Int, day: String, name: String, minutes: Int) =
            JSONObject().put("episode_number", n).put("air_date", day).put("name", name).put("runtime", minutes)
        Http.keep(Tmdb.seasonUrl(9, 0), null, JSONObject().put("episodes", JSONArray(listOf(
            tmdb(1, "2006-10-03", "Cartman Gets an Anal Probe: The Unaired and Uncut Original Pilot", 26),
            tmdb(2, "1992-12-15", "The Spirit of Christmas: Jesus vs. Frosty", 5),
            tmdb(3, "2002-06-20", "Great Destinations", 21), tmdb(4, "2002-06-20", "5th Anniversary Special", 44),
            tmdb(5, "2011-10-10", "Making Of", 30),
            tmdb(6, "2025-02-01", "Recap", 3)))).toString())
        Http.keep(Tmdb.seasonUrl(9, 1), null, timedSeason(49, 50).toString())
        val runtimes = { json: JSONObject -> Meta(json).videos.map { it.runtime } }
        // Special 6 is the only one on 2025-02-01, but TMDB's that day is "Recap", another of Cinemeta's names: not taken.
        val expected = listOf("49", "50", "26", "5", "21", null, "30", null, null, null, null)
        assertEquals(expected, runtimes(show().also { Tmdb.episodeRuntimes(it, offline = false) }))
        assertEquals(expected, runtimes(show().also { Tmdb.episodeRuntimes(it, offline = true) })) // from the kept file alone
    }

    /** Home's background fill: three titles a batch, a title TMDb has no picture for never asked again, none once Home loses the screen. */
    @Test
    fun backdropFillGoesThreeAtATimeAndStopsWhenHomeLosesTheScreen() = withSaved {
        val titles = (1..4).map { "tt990000$it" to "movie" }
        titles.forEach { (id, _) -> Http.keep(Tmdb.findUrl(id), null, JSONObject().put("movie_results", JSONArray()).put("tv_results", JSONArray()).toString()) }
        var asked = 0
        assertTrue(Tmdb.fillBatch(titles) { false }) // the player opened: nothing looked up, all still waiting
        assertTrue(Tmdb.fillBatch(titles) { asked++; true })
        assertEquals(3, asked)
        assertEquals(false, Tmdb.fillBatch(titles) { asked++; true }) // the fourth, and none left after it
        assertEquals(4, asked)
        assertEquals(false, Tmdb.fillBatch(titles) { asked++; true }) // "TMDb has none" is kept: not asked again
        assertEquals(4, asked)
    }

    @Test
    fun homeTranslatesAShowByItsMoviedbIdWithNoFind() = withSaved {
        val language = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.FRANCE)
            Http.keep(Tmdb.detailsUrl("tv", 1396), null, JSONObject().put("name", "Breaking Bad : Le Chimiste").put("original_name", "Breaking Bad")
                .put("original_language", "en").toString())
            val row = JSONObject().put("id", "tt0903747").put("type", "series").put("name", "Breaking Bad").put("moviedb_id", 1396)
            Tmdb.translateAll(listOf(row), offline = true) // no /find on disk: Cinemeta's moviedb_id is enough, as before
            assertEquals("Breaking Bad : Le Chimiste", row.getString("name"))
        } finally {
            java.util.Locale.setDefault(language)
        }
    }

    /** Moves a kept season's time back by [hours], as if it was kept that long ago. */
    private fun ageKept(imdb: String, season: Int, hours: Long) {
        val kept = JSONObject(Http.savedAnswer(Tmdb.runtimesKey(imdb))!!)
        kept.getJSONObject("$season").put("at", System.currentTimeMillis() - hours * 3_600_000L)
        Http.keep(Tmdb.runtimesKey(imdb), null, kept.toString())
    }

    @Test
    fun theLatestSeasonMissingARuntimeIsReadAgainADayLaterOlderSeasonsAMonthLater() = withSaved {
        Http.keep(Tmdb.findUrl("tt3"), null, JSONObject().put("tv_results", JSONArray().put(JSONObject().put("id", 8))).toString())
        fun show() = JSONObject().put("id", "tt3").put("type", "series").put("videos", JSONArray(
            (1..2).flatMap { s -> (1..3).map { JSONObject().put("id", "tt3:$s:$it").put("season", s).put("episode", it) } }))
        fun runtimes(json: JSONObject) = Meta(json).videos.map { it.runtime }
        fun fresh() = runtimes(show().also { Tmdb.episodeRuntimes(it, offline = false) })
        Http.keep(Tmdb.seasonUrl(8, 1), null, timedSeason(50, 51).toString()) // numbered differently: never matches
        Http.keep(Tmdb.seasonUrl(8, 2), null, timedSeason(40, 41, 0).toString()) // airing: the third has no runtime yet
        assertEquals(listOf(null, null, null, "40", "41", null), fresh())
        Http.keep(Tmdb.seasonUrl(8, 1), null, timedSeason(50, 51, 52).toString())
        Http.keep(Tmdb.seasonUrl(8, 2), null, timedSeason(40, 41, 42).toString())
        assertEquals(listOf(null, null, null, "40", "41", null), fresh()) // the same day: nothing is read again
        ageKept("tt3", 1, 25)
        ageKept("tt3", 2, 25)
        // A day later the latest season is read again; an older one stays as kept for a month.
        assertEquals(listOf(null, null, null, "40", "41", "42"), fresh())
        ageKept("tt3", 1, 31 * 24)
        assertEquals(listOf("50", "51", "52", "40", "41", "42"), fresh())
        // Complete seasons are not read again: a changed answer on disk is not seen.
        Http.keep(Tmdb.seasonUrl(8, 2), null, timedSeason(1, 1, 1).toString())
        ageKept("tt3", 2, 25)
        assertEquals(listOf("50", "51", "52", "40", "41", "42"), fresh())
    }

    @Test
    fun anotherLanguageKeepsTheSmallRuntimesFileForThePlayer() = withSaved {
        val language = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.FRANCE)
            Http.keep(Tmdb.detailsUrl("tv", 9), null, JSONObject().put("name", "Série").put("original_name", "Show").toString())
            Http.keep(Tmdb.seasonUrl(9, 1), null, timedSeason(30, 31).toString())
            fun show() = JSONObject().put("id", "tt4").put("type", "series").put("moviedb_id", 9).put("name", "Show").put("videos", JSONArray(
                (1..2).map { JSONObject().put("id", "tt4:1:$it").put("season", 1).put("episode", it).put("name", "Episode $it") }))
            Tmdb.translate(show(), episodes = true) // the title page, from disk
            // The player: the show translated without its seasons, and the runtimes from the small file only.
            val playing = show()
            Tmdb.translate(playing, episodes = false, offline = true)
            Tmdb.episodeRuntimes(playing, offline = true)
            assertEquals(listOf("30", "31"), Meta(playing).videos.map { it.runtime })
            assertEquals("Série", playing.getString("name"))
        } finally {
            java.util.Locale.setDefault(language)
        }
    }
}
