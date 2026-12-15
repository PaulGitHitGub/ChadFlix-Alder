package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExploreQueryTest {
    private val genres = listOf(Pick("35", "Comedy"), Pick("27", "Horror"))

    @Test fun foreignTitlesUseAnInclusiveVoteFloorOutsideAnime() {
        fun title(language: String, votes: Int) = JSONObject().put("original_language", language).put("vote_count", votes)
        assertTrue(title("ja", 0).inBrowse(0))
        assertTrue(title("ja", 0).inBrowse(-1))
        for (floor in listOf(100, 300, 1000)) {
            assertTrue(title("en", 0).inBrowse(floor))
            assertFalse(title("ja", floor - 1).inBrowse(floor))
            assertTrue(title("ko", floor).inBrowse(floor))
            assertTrue(title("de", floor + 1).inBrowse(floor))
        }
    }

    @Test fun explicitLanguagesAnimeAndFilmographiesBypassTheFloor() {
        assertEquals(0, foreignVoteFloor(animeParams(false, "airing", 0, "", "", ""), 300))
        assertEquals(0, DiscoverQuery(type = "anime").foreignVoteFloor(300))
        assertEquals(0, ExploreQuery.forRow("series", "a:trending").discover().foreignVoteFloor(300))
        val more = ExploreQuery.forRow("series", "16:trending")
        assertEquals(300, more.discover().foreignVoteFloor(300))
        assertEquals(0, more.copy(choices = mapOf(Facet.LANGUAGE to Pick("ko", "Korean"))).discover().foreignVoteFloor(300))
        for (role in listOf("actor", "director", "writer", "any"))
            assertEquals(0, ExploreQuery(person = Person(1, "Name", role, null)).discover().foreignVoteFloor(300))
    }

    @Test fun ghibliPickKeepsJapaneseFilmsWithoutExemptingServiceRowsOrA24() {
        val ghibli = ExploreQuery(choices = mapOf(Facet.STUDIO to Pick(STUDIO_GHIBLI, "Studio Ghibli")))
        assertEquals(0, ghibli.discover().foreignVoteFloor(300))
        assertEquals(300, ghibli.without(Facet.STUDIO).discover().foreignVoteFloor(300))
        assertEquals(300, ExploreQuery.forRow("movie", "-41077:new").discover().foreignVoteFloor(300))
        val exclusive = platformParams(false, "8", "213", null, "new", true, "US", "2026-12-15")
        assertEquals(300, foreignVoteFloor(exclusive, 300))
    }

    @Test fun dailyFilteringKeepsSourcePageRotationAndPrecedesSampling() {
        val pages = mutableListOf<Int>()
        val pick = DailyRow(20_001, 0).select(null, false, { page, _ ->
            pages += page
            RowPage((page * 20 - 19..page * 20).toList(), 100)
        }, { it }, { it % 2 == 0 })
        assertEquals(listOf(3, 4), pages)
        assertEquals((42..80 step 2).toList(), pick.items)
    }

    @Test fun matchModeAndStudioReachTheDiscoverRequest() {
        val q = ExploreQuery(genres = genres, choices = mapOf(Facet.STUDIO to Pick("1632|35", "Lionsgate")))
        assertEquals("35,27", q.discover().filters["with_genres"])
        assertEquals("35|27", q.copy(any = true).discover().filters["with_genres"])
        assertEquals("1632|35", q.discover().filters["with_companies"])
        assertEquals("1632|35", q.copy(type = "series").discover().filters["with_networks"])
        val newest = q.copy(sort = "new").discover()
        assertNull(newest.filters["vote_count.gte"])
    }

    @Test fun tvUsesFirstAirDateAndNeverAddsMoviePeopleParameters() {
        val q = ExploreQuery(type = "series", person = Person(42,"Name","actor",null),
            choices = mapOf(Facet.YEAR to Pick(":1969","Before 1970")))
        assertEquals(mapOf("first_air_date.lte" to "1969-12-31"),q.discover().filters)
        assertEquals("42",q.copy(type="movie").discover().filters["with_cast"])
        assertEquals("42",q.copy(type="movie", person=q.person!!.copy(role="writer")).discover().filters["with_crew"])
    }

    @Test fun sortFloorsFollowTheEffectiveCatalogue() {
        val top = ExploreQuery(sort = "top")
        assertEquals("3000",top.discover().filters["vote_count.gte"])
        assertEquals("500",top.copy(genres=genres).discover().filters["vote_count.gte"])
        assertEquals("1000",top.copy(type="series").discover().filters["vote_count.gte"])
        assertEquals("200",top.copy(type="series",genres=genres).discover().filters["vote_count.gte"])
        assertEquals("popular",ExploreQuery().sort)
    }

    @Test fun reliableSortsFollowCatalogueType() {
        val movies = ExploreQuery()
        val shows = movies.copy(type = "series")
        val moviesList = listOf("popular","top","new","old","votes","box")
        assertEquals(moviesList,movies.sortOptions().map { it.first })
        assertEquals(moviesList.dropLast(1),shows.sortOptions().map { it.first })
        assertEquals("1000",movies.copy(sort="old").discover().filters["vote_count.gte"])
        assertEquals("100",shows.copy(sort="old").discover().filters["vote_count.gte"])
    }

    @Test fun removingAFilterKeepsTheOthersAndTheSort() {
        val q = ExploreQuery(genres=genres, any=true, sort="votes",
            choices=mapOf(Facet.LANGUAGE to Pick("ko","Korean")))
        assertEquals("votes",q.without(Facet.GENRE).sort)
        assertEquals(q.copy(genres=emptyList()),q.without(Facet.GENRE))
        assertNull(q.without(Facet.LANGUAGE).discover().filters["with_original_language"])
        assertEquals("ko",q.without(Facet.GENRE).discover().filters["with_original_language"])
    }

    @Test fun allShowsMoreKeepsRowExclusionsUntilAFilterChanges() {
        val row = ExploreQuery.forRow("series", "g:new")
        assertEquals("new", row.sort)
        assertEquals("10763|10766|10767", row.discover().filters["without_genres"])
        assertEquals(row, row.afterFilterEdit(row.without(Facet.GENRE)))
        assertEquals(ExploreQuery("series", genres = genres, sort = "new"), row.afterFilterEdit(row.copy(genres = genres)))
        assertNull(ExploreQuery.forRow("movie", "g:new").discover().filters["without_genres"])
        assertNull(ExploreQuery.forRow("series", "18:new").discover().filters["without_genres"])
    }

    @Test fun aRowsMoreTileSetsItsGenreTypeAndNearestSort() {
        assertEquals(ExploreQuery("movie", genres = listOf(Pick("28", "Action"))), ExploreQuery.forRow("movie", "28:trending"))
        assertEquals("top", ExploreQuery.forRow("movie", "35:top_rated").sort)
        assertEquals("votes", ExploreQuery.forRow("series", "18:most_watched").sort)
        assertEquals("box", ExploreQuery.forRow("movie", "g:blockbusters").sort)
        assertEquals("popular", ExploreQuery.forRow("series", "18:complete").sort)
        assertEquals("41077", ExploreQuery.forRow("movie", "-41077:trending").discover().filters["with_companies"])
        val anime = ExploreQuery.forRow("series", "a:airing~35").discover().filters
        assertEquals("16,35", anime["with_genres"])
        assertEquals("ja", anime["with_original_language"])
        assertEquals("popular", ExploreQuery.forRow("series", "a:airing~35").sort)
        assertEquals("16", ExploreQuery.forRow("movie", "a:trending").discover().filters["with_genres"])
        assertEquals(ExploreQuery("series"), ExploreQuery.forRow("series", "999:trending"))
    }
}
