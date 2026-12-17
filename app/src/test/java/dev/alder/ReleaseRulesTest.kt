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
        .put("poster_path", "/a").put("popularity", 10.0).put("adult", false)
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
        assertNull(read(film(), hide)) // Korean, popularity 10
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

    @Test fun popularUsDigitalFeaturesByDefault() {
        val params = defaults.params(window, 2)
        assertEquals("US", params["region"])
        assertEquals("4", params["with_release_type"])
        assertEquals("2", params["page"])
        assertEquals("false", params["include_adult"])
        assertEquals("false", params["include_video"])
        assertEquals("2028-02-28", params["release_date.gte"])
        assertEquals("2028-03-05", params["release_date.lte"])
        assertEquals("10770", params["without_genres"])
        val march = ReleaseWindow(LocalDate.of(2028, 3, 1))
        assertEquals("2027-03-02", defaults.params(march, 1)["primary_release_date.gte"])
        assertFalse(params.keys.any { "vote" in it || "language" in it })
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

    @Test fun popularAtHomeScopeAndSingleDayReleaseFloor() {
        assertTrue(ReleaseFilters(foreign = true).popularAtHome)
        assertTrue(ReleaseFilters(month = true).popularAtHome)
        val day = window.copy(day = window.last)
        assertEquals(start.minusDays(365).toString(), defaults.params(day, 1)["primary_release_date.gte"])
    }

    @Test fun musicAndFeatureLimitsOnlyApplyToPopularUsAtHome() {
        fun tagged(vararg ids: Int) = film().put("genre_ids", JSONArray(ids.toList()))
        assertNull(read(tagged(10402)))
        assertNull(read(tagged(99, 10402)))
        assertNotNull(read(tagged(99)))
        assertNotNull(read(tagged(10402, 99, 18)))
        val off = defaults.copy(popular = false)
        assertNotNull(read(tagged(10402).put("popularity", 0).put("poster_path", JSONObject.NULL), off))
        val other = listOf(defaults.copy(theatrical = true), defaults.copy(genre = 10402),
            defaults.copy(watchlists = true), defaults.copy(us = false))
        for (filters in other + off) {
            val params = filters.params(window, 1)
            assertNull(params["without_genres"])
            assertNull(params["primary_release_date.gte"])
            assertNotNull(read(tagged(10402).put("popularity", 5), filters, tracked = setOf("tmdb:17")))
            assertTrue(filters.admits(true, 0.0, 25))
            if (filters.popular) assertFalse(filters.admits(true, 4.99, 24))
        }
    }

    @Test fun thresholdsUseOrAndArtIsOptionalOnlyForAll() {
        val popular = defaults
        assertTrue(popular.admits(true,10.0,0))
        assertTrue(popular.admits(true,0.0,50))
        assertFalse(popular.admits(true,9.99,49))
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

    /** Date Spans: each line as "date:count@column", a split date's later part marked "+" (it goes on: "…>"). */
    private fun lines(counts: List<Int>, tier: Tier): List<String> = pack(counts, tier).groupBy { it.line }.toSortedMap().values.map { line ->
        line.joinToString(" ") { (if (it.from > 0) "+" else "") + "${it.date}:${it.count}@${it.col}" + if (it.more) ">" else "" }
    }

    /** The busy week (s1): 6, 2, 1, 5, 2 films. Normal, three lines; Saturday splits 3 + 2 over the break. */
    @Test fun aBusyWeekPacksThreeLines() {
        val busy = listOf(6, 2, 1, 5, 2)
        assertEquals(Tier.NORMAL, tierFor(busy, false))
        assertEquals(listOf("0:6@0", "1:2@0 2:1@2 3:3@3>", "+3:2@0 4:2@2"), lines(busy, Tier.NORMAL))
    }

    /** The quiet week (s2): 2, 2, 1. Large: three dates share one line. */
    @Test fun aQuietWeekIsLarge() {
        assertEquals(Tier.LARGE, tierFor(listOf(2, 2, 1), false))
        assertEquals(listOf("0:2@0 1:2@2 2:1@4"), lines(listOf(2, 2, 1), Tier.LARGE))
        assertEquals(Tier.LARGE, tierFor(listOf(5, 5), false)) // exactly two large lines
        assertEquals(Tier.NORMAL, tierFor(listOf(5, 5, 1), false))
    }

    /** Stress S1 (s10): 1, 7, 2, 1, 4, 1, 3. Thursday splits 5 + 2; Sunday (4) and Tuesday (3) move down whole. */
    @Test fun aLopsidedWeek() {
        val week = listOf(1, 7, 2, 1, 4, 1, 3)
        assertEquals(Tier.NORMAL, tierFor(week, false))
        assertEquals(listOf("0:1@0 1:5@1>", "+1:2@0 2:2@2 3:1@4", "4:4@0 5:1@4", "6:3@0"), lines(week, Tier.NORMAL))
    }

    /** Stress S2: 1, 11, 1. The big Friday is 5 + 6 over two lines; the last single sits alone on line three. */
    @Test fun oneHugeDay() {
        assertEquals(Tier.NORMAL, tierFor(listOf(1, 11, 1), false))
        assertEquals(listOf("0:1@0 1:5@1>", "+1:6@0", "2:1@0"), lines(listOf(1, 11, 1), Tier.NORMAL))
        // A date longer than two lines on its own: whole lines, 2 or more kept for its last.
        assertEquals(listOf("0:6@0>", "+0:6@0>", "+0:2@0"), lines(listOf(14), Tier.NORMAL))
        assertEquals(listOf("0:5@0>", "+0:2@0"), lines(listOf(7), Tier.NORMAL))
    }

    /** Stress S3: seven singles. Large, 5 + 2. */
    @Test fun allSingles() {
        val singles = List(7) { 1 }
        assertEquals(Tier.LARGE, tierFor(singles, false))
        assertEquals(listOf("0:1@0 1:1@1 2:1@2 3:1@3 4:1@4", "5:1@0 6:1@1"), lines(singles, Tier.LARGE))
    }

    /** A date that would leave a lone poster on either side moves down whole: 3 never splits, 4 only as 2 + 2. */
    @Test fun splitsKeepTwoOnEachSide() {
        assertEquals(listOf("0:4@0", "1:3@0"), lines(listOf(4, 3), Tier.NORMAL))
        assertEquals(listOf("0:2@0 1:2@2 2:2@4>", "+2:2@0"), lines(listOf(2, 2, 4), Tier.NORMAL))
        assertEquals(listOf("0:3@0 1:1@3 2:2@4>", "+2:2@0"), lines(listOf(3, 1, 4), Tier.NORMAL))
        assertEquals(listOf("0:3@0 1:2@3", "2:4@0"), lines(listOf(3, 2, 4), Tier.NORMAL)) // one column left: down whole
    }

    /**
     * TV: 6 shows or fewer keep their text beside them, two columns, large up to 4 (s3: 1, 1, 1; s3b: 1, 1, 2, 1). More
     * become poster lines (s4: 2, 1, 4, 3, 1; S4 uneven 1, 3, 1, 1, 2 large; S5 dense 5, 1, 4, 2, 6, 1, 3 normal).
     */
    @Test fun tvPairsAndLines() {
        assertEquals(Tier.LARGE_PAIRS, tierFor(listOf(1, 1, 1), true))
        assertEquals(listOf("0:1@0 1:1@1", "2:1@0"), lines(listOf(1, 1, 1), Tier.LARGE_PAIRS))
        assertEquals(Tier.PAIRS, tierFor(listOf(1, 1, 2, 1), true))
        assertEquals(listOf("0:1@0 1:1@1", "2:2@0", "3:1@0"), lines(listOf(1, 1, 2, 1), Tier.PAIRS))
        assertEquals(listOf("0:1@0 1:1@1>", "+1:1@0"), lines(listOf(1, 2), Tier.PAIRS)) // a pair may split 1 + 1
        assertEquals(Tier.NORMAL, tierFor(listOf(2, 1, 4, 3, 1), true))
        assertEquals(listOf("0:2@0 1:1@2 2:2@3>", "+2:2@0 3:3@2 4:1@5"), lines(listOf(2, 1, 4, 3, 1), Tier.NORMAL))
        assertEquals(Tier.LARGE, tierFor(listOf(1, 3, 1, 1, 2), true))
        assertEquals(listOf("0:1@0 1:3@1 2:1@4", "3:1@0 4:2@1"), lines(listOf(1, 3, 1, 1, 2), Tier.LARGE))
        val dense = listOf(5, 1, 4, 2, 6, 1, 3)
        assertEquals(Tier.NORMAL, tierFor(dense, true))
        assertEquals(listOf("0:5@0 1:1@5", "2:4@0 3:2@4", "4:6@0", "5:1@0 6:3@1"), lines(dense, Tier.NORMAL))
        assertEquals(Tier.PAIRS, tierFor(listOf(6), true))
        assertEquals(Tier.LARGE, tierFor(listOf(7), true)) // 5 + 2: two large lines
    }

    /** Stress S7, deep in a busy row: S1's 7-film Thursday, its 6th film first on line two. Then a 10 after a 5. */
    @Test fun deepInABusyRow() {
        val sixth = pack(listOf(1, 7, 2, 1, 4, 1, 3), Tier.NORMAL).first { it.date == 1 && 5 in it.from until it.from + it.count }
        assertEquals(1, sixth.line)
        assertEquals(0, sixth.col + 5 - sixth.from)
        assertEquals(listOf("0:5@0", "1:6@0>", "+1:4@0"), lines(listOf(5, 10), Tier.NORMAL))
        assertEquals(emptyList<String>(), lines(emptyList(), Tier.NORMAL))
        assertEquals(Tier.LARGE, tierFor(emptyList(), false))
    }

    /** Whole lines only: the first line on screen moves only as far as needed. */
    @Test fun scrollByWholeLines() {
        assertEquals(0, firstLine(2, 0, 3))
        assertEquals(1, firstLine(3, 0, 3))
        assertEquals(2, firstLine(2, 3, 3))
        assertEquals(3, firstLine(4, 3, 3))
    }

    @Test fun headDateWords() {
        val locale = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.US)
        try {
            val day = LocalDate.of(2026, 12, 15)
            assertEquals("15", day.releaseDate("d"))
            assertEquals("Tue", day.releaseDate("E"))
            assertEquals("Dec", day.releaseDate("MMM"))
        } finally { java.util.Locale.setDefault(locale) }
    }

    // Upcoming (calr2 addendum 4): batches appended under the page, the week before once, a year's horizon.
    private val today = LocalDate.of(2026, 12, 16)

    /** A batch appended packs the dates before it exactly as they were: the views kept are re-placed where they stand. */
    @Test fun appendedBatchesKeepThePackingAbove() {
        val first = listOf(1, 7, 2, 1, 4, 1, 3)
        val next = listOf(2, 11, 1, 1, 5)
        for (tier in Tier.values()) {
            val before = pack(first, tier)
            val after = pack(first + next, tier)
            assertEquals(tier.name, before, after.take(before.size))
            // The new dates start on a line of their own or after the last line's posters, never above it.
            assertTrue(after.drop(before.size).all { it.line >= before.last().line })
        }
        // A third batch, the same again.
        val third = listOf(1, 1, 1)
        assertEquals(pack(first + next, Tier.NORMAL), pack(first + next + third, Tier.NORMAL).take(pack(first + next, Tier.NORMAL).size))
    }

    @Test fun anotherPageOfTheSameDayKeepsEveryPosterInItsColumn() {
        fun positions(spans: List<Span>) = spans.flatMap { s -> List(s.count) { s.line to s.col + it } }
        for (tier in listOf(Tier.NORMAL, Tier.LARGE)) for (first in 1..tier.cols) {
            var spans = pack(listOf(first, 1), tier)
            for (n in 2..20) {
                val before = positions(spans)
                spans = pack(listOf(first, n), tier, spans)
                assertEquals(before, positions(spans).dropLast(1))
            }
        }
    }

    /** Each batch's next week starts the day after the reach; dates shown once each, empty ones never, in order. */
    @Test fun appendedWeeksNoDuplicateOrEmptyDates() {
        var reach = Reach(today, today.plusDays(6), ReleaseWindow(today))
        val week2 = reach.after(today)!!
        assertEquals(today.plusDays(7), week2.first)
        reach = reach.further(week2)
        assertEquals(today.plusDays(13), reach.reach)
        assertEquals(week2, reach.reading) // its next pages come from the new week
        assertEquals(today, reach.since)
        // Titles from both batches (a date read twice, a title outside the reach): each date once, only the reach's.
        val read = listOf(today.plusDays(9), today, today.plusDays(2), today.plusDays(9), today.plusDays(14), today.minusDays(1))
        assertEquals(listOf(today, today.plusDays(2), today.plusDays(9)), reach.shown(read))
        // Days with no title (today+1, +3…+8) are simply not there: no head, no column.
        assertFalse(reach.shown(read).contains(today.plusDays(1)))
    }

    /** Up from the top: the 7 days before, read once; after that Up goes on to the tab bar. Its pages never move [Reach.reading]. */
    @Test fun theSevenEarlierDays() {
        val reach = Reach(today, today.plusDays(13), ReleaseWindow(today.plusDays(7)))
        val week = reach.before!!
        assertEquals(today.minusDays(7), week.first)
        assertEquals(today.minusDays(1), week.last)
        val up = reach.further(week)
        assertTrue(up.past)
        assertEquals(today.minusDays(7), up.since)
        assertEquals(reach.reach, up.reach)
        assertEquals(reach.reading, up.reading)
        assertNull(up.before) // once only
        assertEquals(listOf(today.minusDays(7), today.minusDays(1), today), up.shown(listOf(today, today.minusDays(1), today.minusDays(7))))
    }

    /** The week before packs on lines of its own above: the dates read first keep their lines, one lower each. */
    @Test fun theWeekBeforeSitsAbove() {
        val first = listOf(2, 1, 2, 2, 2, 1, 2)
        val earlier = listOf(1, 3)
        val before = pack(first, Tier.NORMAL)
        val after = pack(earlier + first, Tier.NORMAL, earlier.size)
        assertEquals(listOf("0:1@0 1:3@1"), lines(earlier, Tier.NORMAL))
        val moved = after.drop(2)
        assertEquals(before.map { it.copy(line = it.line + 1, date = it.date + 2) }, moved)
        assertEquals(pack(first, Tier.NORMAL), pack(first, Tier.NORMAL, 0)) // nothing before: as ever
    }

    /** About 12 months: no week is read once the reach is a year from today. */
    @Test fun aYearOn() {
        assertNotNull(Reach(today, today.plusYears(1).minusDays(1), ReleaseWindow(today)).after(today))
        assertNull(Reach(today, today.plusYears(1), ReleaseWindow(today)).after(today))
        var reach = Reach(today, today.plusDays(6), ReleaseWindow(today))
        var weeks = 1
        while (true) { reach = reach.further(reach.after(today) ?: break); weeks++ }
        assertEquals(53, weeks)
        assertTrue(reach.reach >= today.plusYears(1))
    }

    /** Fix 1 (review MUST-FIX 1): after the week before, a later week is never taken for it: its own pages are read on. */
    @Test fun aLaterWeekAfterTheWeekBeforeIsNoPrepend() {
        val up = Reach(today, today.plusDays(6), ReleaseWindow(today)).let { it.further(it.before!!) }
        val next = up.after(today)!!
        assertFalse(up.earlier(next)) // the forward cursor is the new week's, never put back
        assertTrue(up.earlier(ReleaseWindow(up.since))) // the rest of the week before is
        val on = up.further(next)
        assertEquals(next, on.reading)
        assertEquals(up.since, on.since)
    }

    /** Fix 1 (review MUST-FIX 5): the week before with pages left keeps them, apart, and Up reads them; then none. */
    @Test fun theWeekBeforeKeepsItsPagesLeft() {
        val reach = Reach(today, today.plusDays(6), ReleaseWindow(today))
        val week = reach.before!!
        val left = ReleasePage(next = 4, last = 6)
        val up = reach.further(week, left)
        assertSame(left, up.rest)
        assertEquals(ReleaseWindow(week.first), up.before) // the same 7 days again, from page 4
        assertEquals(reach.reading, up.reading)
        val done = up.further(up.before!!, null)
        assertEquals(week.first, done.since)
        assertNull(done.before)
    }

    /** Fix 1 (review MUST-FIX 6): a film's details taken apart off the main thread: five of a long cast, the facts and its id. */
    @Test fun movieDetailsTakeFiveOfALongCast() {
        val cast = JSONArray()
        for (i in 1..150) cast.put(JSONObject().put("name", "Actor $i").put("profile_path", if (i == 1) "/a.jpg" else JSONObject.NULL))
        val us = JSONObject().put("iso_3166_1", "US").put("release_dates", JSONArray().put(JSONObject().put("certification", "PG-13")))
        val d = MovieDetails(JSONObject().put("runtime", 166).put("imdb_id", "tt15239678").put("credits", JSONObject().put("cast", cast))
            .put("release_dates", JSONObject().put("results", JSONArray().put(us))))
        assertEquals(listOf("Actor 1", "Actor 2", "Actor 3", "Actor 4", "Actor 5"), d.cast.map { it.name })
        assertEquals("https://image.tmdb.org/t/p/w185/a.jpg", d.cast[0].photo)
        assertEquals("PG-13", d.cert)
        assertEquals("tt15239678", d.imdb)
        assertNotNull(d.length)
        assertTrue(MovieDetails(JSONObject()).cast.isEmpty())
    }
}
