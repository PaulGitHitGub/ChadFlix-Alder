package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ReleaseRulesTest {
    private val start = LocalDate.of(2028, 2, 28)
    private val window = ReleaseWindow(start)
    private val defaults = ReleaseFilters(foreign = true) // the fixture is a Korean film: its rules apart from the foreign one
    private fun film(id: Int = 17, day: LocalDate = start) = JSONObject()
        .put("id", id).put("original_title", "Original").put("original_language", "ko")
        .put("poster_path", "/a").put("popularity", 5.0).put("adult", false)
        .put("release_date", day.toString()).put("genre_ids", JSONArray().put(28))

    private fun dates(country: String = "US", type: Int = 4, day: LocalDate = start) = JSONObject()
        .put("adult", false)
        .put("release_dates", JSONObject().put("results", JSONArray().put(JSONObject()
            .put("iso_3166_1", country).put("release_dates", JSONArray().put(JSONObject()
                .put("type", type).put("release_date", "${day}T00:00:00.000Z"))))))

    private fun read(title: JSONObject = film(), filters: ReleaseFilters = defaults, record: JSONObject? = null,
                     tracked: Set<String> = emptySet()) = filters.movie(title, window, emptyMap(), tracked) { record }

    /** Owner note 5: Lesser-Known Foreign Films hidden by default; a breakout, an English film or Show keeps it. */
    @Test fun lesserKnownForeignFilmsAreHiddenByDefault() {
        val hide = ReleaseFilters()
        assertFalse(hide.foreign)
        assertNull(read(film(), hide)) // Korean, popularity 5
        assertNotNull(read(film().put("popularity", ReleaseFilters.FOREIGN_BAR), hide)) // a breakout
        assertNotNull(read(film().put("original_language", "en"), hide))
        assertNotNull(read(film().put("original_language", "xx"), hide))
        assertNotNull(read(film(), hide.copy(foreign = true)))
        assertNull(read(film(), hide.copy(popular = false))) // its own rule, whatever Popular Movies Only says
    }

    @Test fun upcomingPopularityAndBrowseVotesAreIndependent() {
        val upcoming = film().put("popularity", 25).put("vote_count", 0)
        val established = film().put("popularity", 24.99).put("vote_count", 300)
        assertNotNull(read(upcoming, ReleaseFilters()))
        assertFalse(upcoming.inBrowse(300))
        assertNull(read(established, ReleaseFilters()))
        assertTrue(established.inBrowse(300))
        assertNotNull(read(film().put("original_language", JSONObject.NULL), ReleaseFilters()))
    }

    @Test fun inclusiveLocalWeekLeapYearMonthAndDay() {
        assertEquals(LocalDate.of(2028, 3, 5), window.last)
        assertEquals(window, window.step(-1, start))
        assertEquals(start.plusDays(7), window.step(1, start).first)
        assertEquals(window, window.step(1, start).step(-1, start))
        val leap = LocalDate.of(2028, 2, 29)
        assertEquals(leap, window.copy(month = true).last)
        assertEquals(window.copy(month = true), window.copy(month = true).step(1, start))
        assertEquals(leap, window.copy(day = leap).first)
        assertEquals(leap, window.copy(day = leap).last)
        assertEquals(LocalDate.of(2029, 1, 6), ReleaseWindow(LocalDate.of(2028, 12, 31)).last)
        assertNotNull(read(film(day = window.last)))
        assertNull(read(film(day = window.last.plusDays(1))))
    }

    @Test fun dstAndMidnightAreLocalButProviderDatesStayLiteral() {
        val la = ZoneId.of("America/Los_Angeles")
        fun week(at: String) = ReleaseWindow(Instant.parse(at).atZone(la).toLocalDate())
        assertEquals("2026-03-07", week("2026-03-08T07:59:59Z").first.toString())
        assertEquals("2026-03-14", week("2026-03-08T08:00:00Z").last.toString())
        assertEquals("2026-11-07", week("2026-11-01T08:00:00Z").last.toString())
        assertEquals(true, confirmsRelease(dates(), start, 4))
        listOf("2027-02-29", "2028-2-01", "2028-02-30", "2028-02-28Z", "").forEach { assertNull(releaseDay(it)) }
    }

    @Test fun usDigitalByDefaultWithNoVoteLanguageOrPrimaryReleaseFloor() {
        val params = defaults.params(window, 2)
        assertEquals("US", params["region"])
        assertEquals("4", params["with_release_type"])
        assertEquals("2", params["page"])
        assertEquals("false", params["include_adult"])
        assertEquals("false", params["include_video"])
        assertEquals("2028-02-28", params["release_date.gte"])
        assertEquals("2028-03-05", params["release_date.lte"])
        assertFalse(params.keys.any { "primary" in it || "vote" in it || "language" in it })
        val narrowed = defaults.copy(theatrical = true, genre = 28).params(window, 1)
        assertEquals("3", narrowed["with_release_type"])
        assertEquals("28", narrowed["with_genres"])
        // US Releases Only off: any country's dates, and any market confirms them.
        assertNull(defaults.copy(us = false).params(window, 1)["region"])
    }

    @Test fun territoryAndTypeBeatOriginAndRerunsKeepTheirDay() {
        val usFilm = film().put("origin_country", JSONArray().put("US"))
        assertNull(read(usFilm, record = dates("GB")))
        assertNotNull(read(film().put("origin_country", JSONArray().put("KR")), record = dates()))
        assertNull(read(record = dates(type = 2)))
        assertNull(read(record = dates(type = 3)))
        assertNotNull(read(filters = defaults.copy(theatrical = true), record = dates(type = 3)))
        assertNull(read(record = dates(day = start.plusDays(1))))
        assertNull(confirmsRelease(JSONObject(), start, 4))
        assertNotNull(read(usFilm, filters = defaults.copy(us = false), record = dates("GB")))
    }

    @Test fun thresholdsUseOrAndArtIsOptionalOnlyForAll() {
        val popular = defaults
        assertTrue(popular.admits(true,5.0,0))
        assertTrue(popular.admits(true,0.0,25))
        assertFalse(popular.admits(true,4.99,24))
        assertFalse(popular.admits(false,500.0,500))
        assertTrue(defaults.copy(popular = false).admits(false,0.0,0))
    }

    @Test fun safetyTitleAndFilterRulesEvenForAll() {
        val all = defaults.copy(popular = false)
        assertEquals("Original", read()!!.meta.name)
        assertNull(read()!!.meta.description)
        assertNull(read(film().apply { remove("adult") }, all))
        assertNull(read(record = dates().apply { remove("adult") }))
        assertNull(read(film().put("adult",true), all))
        assertNull(read(film().put("video",true), all))
        assertNull(read(film().put("original_title"," "), all))
        assertNull(read(film(0), all))
        assertNull(read(filters = all.copy(genre = 35)))
        assertNotNull(read(filters = all.copy(genre = 28)))
        val only = all.copy(watchlists = true)
        assertNull(read(filters = only, tracked = setOf("tt8")))
        assertNotNull(read(filters = only, tracked = setOf("tmdb:17")))
        assertNotNull(read(filters = only, record = dates().put("imdb_id", "tt8"), tracked = setOf("tt8")))
    }

    @Test fun previewUsesOriginalYearAndGenresAndCountsOnlyCompleteWeeks() {
        val films = (1..20).map { id ->
            val row = film(id).put("title", if (id == 1) "28 Years Later" else "Dune")
            defaults.movie(row, window, mapOf(28 to "Action"), emptySet()) { dates().put("release_date", "2025-06-20") }!!
        }
        assertTrue(films.all { it.rowFacts == listOf("2025", "Action") })
        assertTrue(read()!!.rowFacts.isEmpty())
        val page = ReleasePage(films, next = 2, last = 1)
        assertEquals(20, page.weekCount)
        assertNull(page.copy(last = 2).weekCount)
        assertNull(page.copy(failed = true).weekCount)
        assertNull(page.copy(staleHours = 25).weekCount)
    }

    @Test fun duplicatesAcrossPagesButSeparateRerunsAndStableTieBreaks() {
        val a = read(film(1))!!
        val b = read(film(2))!!
        val rerun = read(film(1, start.plusDays(1)).put("popularity", 20))!!
        val films = listOf(rerun,b,a,b,a)
        assertEquals(listOf(a,b,rerun), releaseOrder(films))
    }

    @Test fun staleCutoffsRateLimitAndFilteredPages() {
        assertTrue(releaseCacheUsable(24 * RELEASE_HOUR,false))
        assertFalse(releaseCacheUsable(24 * RELEASE_HOUR + 1,false))
        assertTrue(releaseCacheUsable(48 * RELEASE_HOUR,true))
        assertFalse(releaseCacheUsable(48 * RELEASE_HOUR + 1,true))
        assertFalse(releaseCacheUsable(-1,true))
        assertEquals(42_100L, releaseRetryAt("42",100))
        assertEquals(60_100L, releaseRetryAt(null,100))
        assertEquals(120_000L, releaseRetryAt("Thu, 1 Jan 1970 00:02:00 GMT",0))
        assertTrue(ReleasePage(emptyList(), 4, 5, true).more)
        assertFalse(ReleasePage(emptyList(), 6, 5, true).more)
    }

    /** The slimmer agenda: posters 74 × 111, five to a row; Only Days with Releases with one to three dates, 96 × 144, four. */
    @Test fun agendaSizesAndScroll() {
        assertEquals(AgendaSize(96, 144, 4, 24, 108), agendaSize(true, 3))
        assertEquals(24, agendaSize(true, 1).gap)
        assertEquals(AgendaSize(74, 111, 5, 12, 86), agendaSize(true, 4))
        assertEquals(12, agendaSize(true, 7).gap)
        assertEquals(10, agendaSize(false, 2).gap) // Off: every date, the normal posters, rows 10 apart
        assertEquals(5, agendaSize(false, 2).slots)
        // Five normal rows in a 480 dp view (four whole): the fifth scrolls one row, back up scrolls back.
        val tops = floatArrayOf(0f, 123f, 246f, 369f, 492f)
        val bottoms = FloatArray(5) { tops[it] + 111f }
        assertEquals(0f, agendaScroll(tops, bottoms, 3, 0f, 480f))
        assertEquals(123f, agendaScroll(tops, bottoms, 4, 0f, 480f))
        assertEquals(123f, agendaScroll(tops, bottoms, 1, 123f, 480f))
        assertEquals(0f, agendaScroll(tops, bottoms, 0, 123f, 480f))
        // A shelf moves one poster at a time, only past its ends.
        assertEquals(0, shelfFirst(4, 0, 5))
        assertEquals(1, shelfFirst(5, 0, 5))
        assertEquals(2, shelfFirst(2, 3, 5))
    }

    @Test fun onlyDaysWithReleasesNeverChangesTheMovies() {
        val off = ReleaseFilters(days = false)
        assertTrue(ReleaseFilters().days)
        assertEquals(ReleaseFilters(), off.movies)
        assertNotEquals(ReleaseFilters(), ReleaseFilters(theatrical = true).movies)
        assertEquals(ReleaseFilters().params(window, 1), off.params(window, 1))
    }

    @Test fun emptyDayLabel() {
        val locale = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.US)
        try {
            assertEquals("Tue 15", LocalDate.of(2026, 12, 15).releaseDate("Ed"))
        } finally { java.util.Locale.setDefault(locale) }
    }
}
