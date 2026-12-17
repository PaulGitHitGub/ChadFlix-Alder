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
        assertTrue(addon(exact).hasAiSearch)
        assertFalse(addon(movie, id = "com.aicatx.test").hasAiSearch)
        assertFalse(addon(movie.replaceFirst("{", """{"enabled":false,""")).hasAiSearch)
        assertFalse(addon(movie.replaceFirst("{", """{"isSearch":false,""")).hasAiSearch)
        assertFalse(addon(series.replace("[\"search\"]", "[\"search\",\"genre\"]")).hasAiSearch)
        assertFalse(addon(series.replace("extraRequired", "ignored")).hasAiSearch)
    }

    @Test fun manifestOrderIncludesExactAndOrdinarySearchStillKeepsItsOwnProviders() {
        val ai = addon(movie, series, movie, exact, ordinary)
        val other = addon(movie, series, exact, ordinary, id = "another.provider")
        fun Addon.requests(assisted: Boolean) = searchTargets(assisted).map { it.getString("id") }
        assertEquals(listOf("aicat_search_movie", "aicat_search_series", "aicat_search_exact_all", "other"), ai.requests(true))
        assertEquals(listOf("aicat_search_exact_all", "other"), ai.requests(false))
        assertTrue(other.requests(true).isEmpty())
        assertEquals(listOf("aicat_search_movie", "aicat_search_series", "other"), other.requests(false))
    }

    private fun section() = AiSection(addon(exact.replace("""["search"]""", """["search","skip"]""")).aiCatalogs().single())
    private fun item(id: Int, type: String = "channel") = Meta(JSONObject().put("id", "$id").put("type", type))

    @Test fun pageOrderAndDuplicatesAreLocalToOneSection() {
        val row = section()
        val page = (1..50).map { item(it) }
        assertEquals(page.map { it.id }, row.append(page).map { it.id })
        assertEquals("50+", row.label)
        assertEquals(listOf("movie", "tv"), row.append(listOf(item(2), item(2, "movie"), item(3, "tv"), item(3, "tv"))).map { it.type })
        assertEquals("52+", row.label)
        assertTrue(row.append(emptyList()).isEmpty())
        assertEquals("52", row.label)
        assertEquals(1, section().append(listOf(item(2))).size)
    }

    @Test fun shortPageContinuesOnlyWhenTheCatalogSupportsSkip() {
        val paged = section()
        val unpaged = AiSection(addon(exact).aiCatalogs().single())
        for (row in listOf(paged, unpaged)) row.append((1..20).map { item(it) })
        assertEquals("20+", paged.label)
        assertEquals("20", unpaged.label)
    }

    @Test fun ignoredSkipAndEmptyPageBothEndPaging() {
        val page = (1..50).map { item(it) }
        for (last in listOf(emptyList(), page)) {
            val row = section()
            row.append(page)
            assertTrue(row.append(last).isEmpty())
            assertEquals("50", row.label)
            assertFalse(row.more)
        }
    }

    /** Ask AI on Shows: an "all" row keeps only shows, but its other titles still count toward paging on. */
    @Test fun allRowKeptToOneTypePagesOnPastTheOthers() {
        val row = AiSection(addon(exact.replace("""["search"]""", """["search","skip"]""")).aiCatalogs().single(), "series")
        assertTrue(row.append((1..20).map { item(it, "movie") }).isEmpty())
        assertTrue(row.more)
        assertEquals("0", row.label)
        assertEquals(listOf("21"), row.append(listOf(item(21, "series"), item(22, "movie"))).map { it.id })
        assertEquals("1+", row.label)
    }
}
