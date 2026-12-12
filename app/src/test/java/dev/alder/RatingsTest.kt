package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RatingsTest {
    private fun answer(vararg ratings: JSONObject) = JSONObject().put("ratings", JSONArray(ratings.toList()))
    private fun rating(source: String, value: Any?, score: Any?) =
        JSONObject().put("source", source).put("value", value ?: JSONObject.NULL).put("score", score ?: JSONObject.NULL)

    @Test fun letterboxdOutOfFive() =
        assertEquals("4.5", parseLetterboxd(answer(rating("imdb", 9.2, 92), rating("letterboxd", 4.5, 90))))

    @Test fun batchScaleValueFallsBackToScore() =
        assertEquals("4.5", parseLetterboxd(answer(rating("letterboxd", 9, 90))))

    @Test fun missingOrEmptyLetterboxdIsNull() {
        assertNull(parseLetterboxd(answer(rating("imdb", 7.9, 79))))
        assertNull(parseLetterboxd(answer(rating("letterboxd", null, null))))
        assertNull(parseLetterboxd(JSONObject()))
    }

    @Test fun choiceDecidesWhatShows() {
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("imdb", "7.9", "3.9"))
        assertEquals(listOf(LETTERBOXD to "3.9"), shownRatings("letterboxd", "7.9", "3.9"))
        assertEquals(listOf("IMDb" to "7.9", LETTERBOXD to "3.9"), shownRatings("both", "7.9", "3.9"))
    }

    @Test fun imdbStandsInWhenLetterboxdHasNothing() {
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("letterboxd", "7.9", null))
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("both", "7.9", null))
        assertEquals(emptyList<Pair<String, String>>(), shownRatings("both", null, null))
    }

    @Test fun parsesTomatoesAndLetterboxdFromOneAnswer() {
        val json = answer(rating("imdb", 8.1, 81), rating("tomatoes", 92, 92), rating("letterboxd", 3.9, 78))
        assertEquals("92%", parseTomatoes(json))
        assertEquals(mapOf("tomatoes" to "92%", "letterboxd" to "3.9"), parseRatings(json))
    }

    @Test fun showHasTomatoesOnly() {
        assertEquals(mapOf("tomatoes" to "88%"), parseRatings(answer(rating("tomatoes", 88, 88))))
        assertEquals(emptyMap<String, String>(), parseRatings(answer(rating("tomatoes", null, null))))
        assertEquals(emptyMap<String, String>(), parseRatings(JSONObject()))
    }

    @Test fun bothShowsImdbTomatoesLetterboxdInOrder() {
        assertEquals(listOf("IMDb" to "7.9", ROTTEN to "92%", LETTERBOXD to "3.9"), shownRatings("both", "7.9", "3.9", "92%"))
        assertEquals(listOf("IMDb" to "7.9", ROTTEN to "92%"), shownRatings("both", "7.9", null, "92%"))
        assertEquals(listOf("IMDb" to "7.9"), shownRatings("imdb", "7.9", "3.9", "92%"))
    }

    @Test fun noScoreHasNeitherRowNorInlineLogo() {
        val none = shownRatings("both", " ", null)
        assertEquals(none to none, titleRatings(none, null))
    }

    @Test fun anySingleScoreEndsTheFactsLine() {
        for (score in listOf("IMDb" to "8.7", LETTERBOXD to "3.9", ROTTEN to "94%")) {
            val (row, inline) = titleRatings(listOf(score), null)
            assertEquals(emptyList<Pair<String, String>>(), row)
            assertEquals(listOf(score), inline)
        }
    }

    @Test fun twoOrThreeScoresBeforeRevealGetTheirOwnRow() {
        val scores = shownRatings("both", "8.6", "3.9", "94%")
        for (known in listOf(scores.drop(1), scores)) {
            val (row, inline) = titleRatings(known, null)
            assertEquals(known, row)
            assertEquals(emptyList<Pair<String, String>>(), inline)
        }
    }

    @Test fun lateScoresStayTogetherWhereThePageRevealedThem() {
        val scores = shownRatings("both", "8.6", "3.9", "94%")
        val none = emptyList<Pair<String, String>>()
        assertEquals(none to scores, titleRatings(scores, revealedRow = false))
        assertEquals(scores to none, titleRatings(scores, revealedRow = true))
        assertEquals(scores.take(1) to none, titleRatings(scores.take(1), revealedRow = true))
        assertEquals(none to none, titleRatings(none, revealedRow = true))
    }

    @Test
    fun savedRatingsAreAskedAgainOnlyWhenStale() {
        val hour = 60 * 60 * 1000L
        // Nothing saved: asked.
        org.junit.Assert.assertTrue(ratingsStale(null, hasScores = false, titlePage = false))
        org.junit.Assert.assertTrue(ratingsStale(null, hasScores = true, titlePage = true))
        // The title page skips the request while its copy is under a day old (fix B), and asks after.
        org.junit.Assert.assertFalse(ratingsStale(23 * hour, hasScores = true, titlePage = true))
        org.junit.Assert.assertFalse(ratingsStale(23 * hour, hasScores = false, titlePage = true))
        org.junit.Assert.assertTrue(ratingsStale(24 * hour, hasScores = true, titlePage = true))
        // Elsewhere a copy with scores lasts a week, an empty one a day (fix A).
        org.junit.Assert.assertFalse(ratingsStale(6 * 24 * hour, hasScores = true, titlePage = false))
        org.junit.Assert.assertTrue(ratingsStale(7 * 24 * hour, hasScores = true, titlePage = false))
        org.junit.Assert.assertFalse(ratingsStale(23 * hour, hasScores = false, titlePage = false))
        org.junit.Assert.assertTrue(ratingsStale(24 * hour, hasScores = false, titlePage = false))
        assertEquals(7 * 24 * hour, RATINGS_KEEP_MS)
        assertEquals(24 * hour, RATINGS_EMPTY_KEEP_MS)
        assertEquals(24 * hour, RATINGS_TITLE_PAGE_MS)
    }

    @Test fun mdbListFailuresLogTheStatusNeverTheUrlOrKey() {
        assertEquals("HTTP 403", mdbListFailure(HttpError(403)))
        assertEquals("web page", mdbListFailure(WebPageAnswer()))
        val url = "https://api.mdblist.com/imdb/movie/tt1?apikey=SECRET"
        assertEquals("FileNotFoundException", mdbListFailure(java.io.FileNotFoundException(url)))
        assertEquals("IOException (UnknownHostException)", mdbListFailure(java.io.IOException(url, java.net.UnknownHostException(url))))
        assertEquals("Invalid API key!", mdbListRefusal("""{"response":false,"error":"Invalid API key!"}""", "SECRET"))
        assertEquals("key … unknown", mdbListRefusal("""{"error":"key SECRET unknown"}""", "SECRET"))
        assertEquals("no ratings in the answer", mdbListRefusal("""{"title":"x"}""", "SECRET"))
        assertEquals("no ratings in the answer", mdbListRefusal("not json", "SECRET"))
    }
}
