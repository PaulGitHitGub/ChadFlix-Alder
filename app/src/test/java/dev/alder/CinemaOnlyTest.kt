package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Films only in cinemas: hidden only when TMDB and the add-ons agree; anything unknown shows the film. */
class CinemaOnlyTest {
    private val today = epochDay("2026-12-08")!!
    private val year = 2026

    /** TMDB's release_dates answer: (country, type, date) each. */
    private fun dates(vararg r: Triple<String, Int, String>) = JSONObject().put("id", 42).put("results", JSONArray(
        r.groupBy { it.first }.map { (country, list) ->
            JSONObject().put("iso_3166_1", country).put("release_dates", JSONArray(list.map {
                JSONObject().put("type", it.second).put("release_date", "${it.third}T00:00:00.000Z")
            }))
        }))

    private fun judgeWith(answer: JSONObject?, streams: Int?): Pair<String, Long?>? = judge(year, year, answer, today) { streams }

    @Test fun theatricalOnlyWithNoSourcesIsHidden() {
        val (state, digital) = judgeWith(dates(Triple("US", 3, "2026-11-20")), streams = 0)!!
        assertEquals(CinemaOnly.HIDDEN, state)
        assertNull(digital)
    }

    @Test fun theatricalOnlyWithSourcesIsShownForGood() {
        assertEquals(CinemaOnly.OUT, judgeWith(dates(Triple("US", 3, "2026-11-20")), streams = 4)!!.first)
    }

    @Test fun aSourceTimeoutShowsTheFilm() {
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(Triple("US", 3, "2026-11-20")), streams = null)!!.first)
    }

    @Test fun aDigitalDateTodayShowsTheFilmWithoutAskingTheAddOns() {
        var asked = false
        val r = judge(year, year, dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-08")), today) { asked = true; 0 }
        assertEquals(CinemaOnly.OUT, r!!.first)
        assertFalse(asked)
    }

    @Test fun aDigitalDateTomorrowIsWithinTheSlack() {
        assertEquals(CinemaOnly.OUT, judgeWith(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-09")), 0)!!.first)
    }

    @Test fun aDigitalDateInAnotherCountryOnlyCounts() {
        val answer = dates(Triple("US", 3, "2026-11-20"), Triple("GB", 3, "2026-11-21"), Triple("KR", 4, "2026-12-01"))
        assertEquals(CinemaOnly.OUT, judgeWith(answer, 0)!!.first)
    }

    @Test fun aFutureDigitalDateIsKeptForTheTitlePage() {
        val (state, digital) = judgeWith(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2027-01-12")), 0)!!
        assertEquals(CinemaOnly.HIDDEN, state)
        assertEquals(epochDay("2027-01-12"), digital)
    }

    @Test fun noTmdbDataShowsTheFilm() {
        assertEquals(CinemaOnly.OPEN, judgeWith(null, 0)!!.first)
        assertEquals(CinemaOnly.OPEN, judgeWith(JSONObject().put("results", JSONArray()), 0)!!.first)
    }

    @Test fun aTheatricalDateLongAgoIsNotInCinemas() {
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(Triple("US", 3, "2026-06-01")), 0)!!.first)
    }

    @Test fun aFutureTheatricalDateWithNoSourcesIsHidden() {
        assertEquals(CinemaOnly.HIDDEN, judgeWith(dates(Triple("US", 3, "2026-12-25")), 0)!!.first)
    }

    @Test fun anOldFilmSkipsEverything() {
        var asked = false
        assertNull(judge(2019, year, dates(Triple("US", 3, "2026-11-20")), today) { asked = true; 0 })
        assertNull(judge(null, year, dates(Triple("US", 3, "2026-11-20")), today) { asked = true; 0 })
        assertFalse(asked)
        assertTrue(recent(2025, year))
        assertFalse(recent(2024, year))
    }

    @Test fun hiddenFilmsAreCheckedAgainEveryFewHoursAndHourlyFromTheirDigitalDay() {
        val now = today * CinemaOnly.DAY_MS
        val hidden = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now)
        assertEquals(CinemaOnly.RECHECK_MS, nextIn(hidden, now))
        assertFalse(due(hidden, now + CinemaOnly.RECHECK_MS - 1))
        assertTrue(due(hidden, now + CinemaOnly.RECHECK_MS))
        // The digital date is two days away: the check lands when TMDB turns it out (a day early), then hourly.
        val dated = CinemaOnly.Check(CinemaOnly.HIDDEN, today + 2, now + 22 * 3600_000L)
        assertEquals(2 * 3600_000L, nextIn(dated, dated.at))
        assertEquals(CinemaOnly.RELEASE_DAY_RECHECK_MS, nextIn(dated, (today + 1) * CinemaOnly.DAY_MS))
        assertFalse(due(CinemaOnly.Check(CinemaOnly.OUT, null, 0), now))
    }

    @Test fun tmdbDatesAreReadAsUtcDays() {
        assertEquals(epochDay("2026-12-08")!! + 1, epochDay("2026-12-09T00:00:00.000Z"))
        assertNull(epochDay(""))
        assertNull(epochDay("soon"))
    }
}
