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

    @Test fun theLibraryMarksFinishedFilmsNotOnesWatchedAgain() {
        val again = entry("tt5").also { it.getJSONObject("state").put("timeOffset", 2_400_000) } // finished once, 40 min into a rewatch
        Watched.library(listOf(entry("tt1"), entry("tt2", finished = false), entry("tt3", type = "series"), again))
        assertTrue(Watched.has("tt1")) // finished here
        assertFalse(Watched.has("tt2")) // started, not finished
        assertFalse(Watched.has("tt3")) // shows never
        assertFalse(Watched.has("tt5")) // a time left: shown as any started film, not marked or left out
        assertTrue(leftOut("tt1"))
        assertFalse(leftOut("tt4"))
        Watched.library(emptyList())
        assertFalse(Watched.has("tt1"))
    }

    @Test fun hideWatchedMoviesOnLeavesThemOutOffKeepsThem() {
        assertTrue(leftOut(inCinemas = false, watched = true, hiding = true)) // On (the default)
        assertFalse(leftOut(inCinemas = false, watched = true, hiding = false)) // Off: shown, still marked
        assertTrue(leftOut(inCinemas = true, watched = false, hiding = false)) // only in cinemas: always out
        assertFalse(leftOut(inCinemas = false, watched = false, hiding = true))
        Watched.library(listOf(entry("tt1")))
        try {
            Watched.hiding = false
            assertFalse(leftOut("tt1"))
            assertFalse(Watched.hides("tt1"))
            assertTrue(Watched.has("tt1")) // its card still says "Watched"
            Watched.hiding = true
            assertTrue(leftOut("tt1"))
        } finally { Watched.hiding = true; Watched.library(emptyList()) }
    }

    /** A diary of [all] ids served [size] at a time, as Stremboxd pages it; the next skip counts every entry sent. */
    private fun pages(all: List<String>, size: Int = 3, asked: MutableList<Int> = mutableListOf()): (Int) -> Pair<List<String>, Int> = { skip ->
        asked += skip
        all.drop(skip).take(size).let { it to skip + it.size }
    }

    @Test fun theDiaryReadsToItsEndOnceThenOnlyWhatsNew() {
        val asked = mutableListOf<Int>()
        val full = Watched.diaryIds(true, emptySet(), pages(listOf("tt1", "tt2", "tt1", "tt3", "tt4", "tt5", "tt6"), asked = asked))!!
        assertEquals(setOf("tt1", "tt2", "tt3", "tt4", "tt5", "tt6"), full.ids)
        assertTrue(full.complete) // the short last page is the end
        assertEquals(listOf(0, 3, 6), asked) // a rewatch on page 1 still skips 3: the entries sent, not the films
        // The next launch: a page with nothing new stops the read; the caller keeps what it had.
        asked.clear()
        val next = Watched.diaryIds(true, full.ids, pages(listOf("tt7", "tt1", "tt2", "tt3", "tt4", "tt5"), asked = asked))!!
        assertEquals(setOf("tt7", "tt1", "tt2"), next.ids)
        assertFalse(next.complete)
        assertEquals(listOf(0, 3), asked)
    }

    @Test fun anAnswerThatIsntOneKeepsTheLastList() {
        assertNull(Watched.diaryIds(true, emptySet(), pages(emptyList()))) // a cold or failing first page
        assertNull(Watched.diaryIds(true, emptySet(), pages(listOf("letterboxd-session-expired"))))
        // An empty later page isn't the end: not complete, so nothing read before is dropped.
        val cold = Watched.diaryIds(true, emptySet()) { skip -> if (skip == 0) listOf("tt1", "tt2", "tt3") to 3 else emptyList<String>() to skip }!!
        assertEquals(setOf("tt1", "tt2", "tt3"), cold.ids)
        assertFalse(cold.complete)
        // A catalogue that doesn't page is one page, read to its end; ids that aren't films are dropped.
        val one = Watched.diaryIds(false, emptySet(), pages(listOf("tt1", "x:1", "tt2", "tt3")))!!
        assertEquals(setOf("tt1", "tt2"), one.ids)
        assertTrue(one.complete)
    }

    @Test fun theSavedDiaryKeepsItsTmdbIds() {
        val now = Watched.saved("""{"ids":["tt1","tt2"],"tmdb":{"tt1":603,"tt2":0},"full":1700000000000}""")
        assertEquals(setOf("tt1", "tt2"), now.ids)
        assertEquals(mapOf("tt1" to 603, "tt2" to 0), now.tmdb) // 0: TMDB has no such film, not asked again
        assertEquals(1_700_000_000_000L, now.full)
        val before = Watched.saved("""["tt1","tt9"]""") // cinema-7's file: the ids alone
        assertEquals(setOf("tt1", "tt9"), before.ids)
        assertTrue(before.tmdb.isEmpty())
        assertEquals(0L, before.full) // read to its end on the next launch
        assertTrue(Watched.saved(null).ids.isEmpty())
        assertTrue(Watched.saved("not json").ids.isEmpty())
    }
}
