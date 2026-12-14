package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSearchTest {
    private val movie = """{"type":"movie","id":"aicat_search_movie","extra":[{"name":"search","isRequired":true}]}"""
    private val series = """{"type":"series","id":"aicat_search_series","extraRequired":["search"]}"""
    private val exact = """{"type":"all","id":"aicat_search_exact_all","extraSupported":["search"]}"""
    private val ordinary = """{"type":"movie","id":"other","extraSupported":["search"]}"""
    private fun addon(vararg catalogs: String, id: String = "com.aicat.test") =
        Addon(JSONObject("""{"manifest":{"id":"$id","catalogs":[${catalogs.joinToString()}]}}"""))

    @Test fun askAiRequiresOneUsableBingeCatCatalog() {
        assertTrue(addon(movie).hasAiSearch)
        assertTrue(addon(series).hasAiSearch)
        assertFalse(addon().hasAiSearch)
        assertFalse(addon(exact, ordinary).hasAiSearch)
        assertFalse(addon(movie, id = "com.aicatx.test").hasAiSearch)
        assertFalse(addon(movie.replaceFirst("movie", "tv")).hasAiSearch)
        assertFalse(addon(movie.replaceFirst("movie", "series")).hasAiSearch)
        assertFalse(addon(series.replace("[\"search\"]", "[\"search\",\"genre\"]")).hasAiSearch)
        assertFalse(addon(series.replace("extraRequired", "ignored")).hasAiSearch)
    }

    @Test fun aiAndRegularRequestsAreDisjointAndKeepExactAndOtherProviders() {
        val ai = addon(movie, series, movie, exact, ordinary)
        val other = addon(movie, series, exact, ordinary, id = "another.provider")
        fun Addon.requests(assisted: Boolean) = searchTargets(assisted).map { it.getString("id") }
        assertEquals(listOf("aicat_search_movie", "aicat_search_series"), ai.requests(true))
        assertEquals(listOf("aicat_search_exact_all", "other"), ai.requests(false))
        assertTrue(other.requests(true).isEmpty())
        assertEquals(listOf("aicat_search_movie", "aicat_search_series", "other"), other.requests(false))
    }

    @Test fun aiKeepsProviderOrderEvenWhenTheLastHitMatchesExactly() {
        val items = listOf("first" to 1.0, "second" to 9.0, "match" to 3.0)
        fun ordered(ai: Boolean) = rankSearchTitles(items, "match", rating = { it.second }, ai = ai) { it.first }
        assertEquals(items, ordered(true))
        assertEquals(listOf(items[2], items[1], items[0]), ordered(false))
    }
}
