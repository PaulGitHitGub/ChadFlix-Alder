package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Watched films: finished in ChadFlix or logged on Letterboxd; left out of discovery, marked elsewhere. */
class WatchedTest {
    private fun entry(id: String, type: String = "movie", finished: Boolean = true) = JSONObject().put("_id", id).put("type", type)
        .put("state", JSONObject().put("timesWatched", if (finished) 1 else 0).put("timeOffset", 0))

    @Test fun watchedIsEitherSource() {
        assertTrue(watched(finishedHere = false, logged = true)) // Letterboxd only
        assertTrue(watched(finishedHere = true, logged = false)) // ChadFlix only
        assertTrue(watched(finishedHere = true, logged = true))
        assertFalse(watched(finishedHere = false, logged = false))
    }

    @Test fun inCinemasWinsOverWatched() {
        assertEquals(R.string.in_cinemas, markOf(inCinemas = true, watched = true))
        assertEquals(R.string.in_cinemas, markOf(inCinemas = true, watched = false))
        assertEquals(R.string.card_watched, markOf(inCinemas = false, watched = true))
        assertNull(markOf(inCinemas = false, watched = false))
    }

    @Test fun theLibraryAndTheDiaryEachMarkAFilm() {
        Watched.library(listOf(entry("tt1"), entry("tt2", finished = false), entry("tt3", type = "series")))
        Watched.letterboxd(setOf("tt9"))
        assertTrue(Watched.has("tt1")) // finished here
        assertFalse(Watched.has("tt2")) // started, not finished
        assertFalse(Watched.has("tt3")) // shows never
        assertTrue(Watched.has("tt9")) // logged on Letterboxd
        assertTrue(leftOut("tt9"))
        assertFalse(leftOut("tt4"))
        // Letterboxd failing or not connected keeps what was last read; with nothing read, ChadFlix's own state only.
        Watched.letterboxd(null)
        assertTrue(Watched.has("tt9"))
        Watched.letterboxd(emptySet())
        assertFalse(Watched.has("tt9"))
        assertTrue(Watched.has("tt1"))
        Watched.library(emptyList())
        assertFalse(Watched.has("tt1"))
    }
}
