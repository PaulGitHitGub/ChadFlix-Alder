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
}
