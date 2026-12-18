package dev.alder

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

/** Watched films: finished in ChadFlix or logged on Letterboxd; left out of discovery, marked elsewhere. */
class WatchedTest {
    private fun entry(id: String, type: String = "movie", finished: Boolean = true) = JSONObject().put("_id", id).put("type", type)
        .put("state", JSONObject().put("timesWatched", if (finished) 1 else 0).put("timeOffset", 0))

    private fun episode(n: Int, day: String? = null, season: Int = 1) = Video("s:$season:$n", "", season, n, null, null, day)

    @Test fun seriesRequiresEveryAiredTickEvenBeforeTheLastEpisode() {
        val index = WatchedShows("one")
        val show = entry("tt42", "series", finished = false)
        val videos = listOf(episode(1), episode(2), episode(1, season = 0))
        assertFalse(index.has("tt42"))
        Library.setWatched(show, videos, setOf("s:1:1", "s:1:2"))
        index.update(listOf(show), videos)
        assertTrue(index.has("tt42")) // no timesWatched and an unticked special
        assertFalse(WatchedShows("two").has("tt42"))
        show.state.put("timesWatched", 1)
        Library.markUnwatched(show, videos, "s:1:1")
        index.update(listOf(show), videos)
        assertFalse(index.has("tt42"))
        Library.markWatched(show, videos, "s:1:1")
        index.update(listOf(show), videos)
        index.update(emptyList())
        assertFalse(index.has("tt42"))
    }

    @Test fun scheduledEpisodeClearsTheMarkWithoutAnotherLibraryWrite() {
        val index = WatchedShows("one")
        val show = entry("tt42", "series")
        val videos = listOf(episode(1, "2026-03-01"), episode(1, "2026-03-10", 2))
        Library.markWatched(show, videos, "s:1:1")
        index.update(listOf(show), videos)
        assertFalse(index.has("tt42", 0)) // no aired episodes
        assertTrue(index.has("tt42", java.time.Instant.parse("2026-03-05T12:00:00Z").toEpochMilli()))
        assertFalse(index.has("tt42", java.time.Instant.parse("2026-03-10T00:00:00Z").toEpochMilli()))
    }

    @Test fun untickedUnknownDateCountsAsAired() {
        val index = WatchedShows("one")
        val show = entry("tt42", "series")
        val videos = listOf(episode(1, "2026-03-01"), episode(2))
        Library.markWatched(show, videos, "s:1:1")
        index.update(listOf(show), videos)
        assertFalse(index.has("tt42", java.time.Instant.parse("2026-03-05T12:00:00Z").toEpochMilli()))
    }

    @Test fun markExpiresAtTheEarlierOfLocalAndUtcMidnight() {
        val zone = TimeZone.getDefault()
        val show = entry("tt42", "series")
        val videos = listOf(episode(1), episode(2, "2026-03-10"))
        Library.markWatched(show, videos, "s:1:1")
        fun check(tz: String, instant: String) {
            TimeZone.setDefault(TimeZone.getTimeZone(tz))
            val index = WatchedShows("one")
            index.update(listOf(show), videos)
            val midnight = java.time.Instant.parse(instant).toEpochMilli()
            assertTrue(index.has("tt42", midnight - 1))
            assertFalse(index.has("tt42", midnight))
        }
        try {
            check("GMT+09:00", "2026-03-09T15:00:00Z")
            check("GMT-08:00", "2026-03-10T00:00:00Z")
        } finally { TimeZone.setDefault(zone) }
    }

    @Test fun newMetadataAndRewatchUpdateTheSameTicks() {
        val index = WatchedShows("one")
        val show = entry("tt42", "series")
        val videos = listOf(episode(1))
        Library.markWatched(show, videos, "s:1:1")
        show.state.put("timeOffset", 1)
        index.update(listOf(show), videos)
        assertTrue(index.has("tt42"))
        index.update(listOf(show), videos + episode(2))
        assertFalse(index.has("tt42"))
        show.state.put("timeOffset", 300_000)
        index.update(listOf(show), videos)
        assertFalse(index.has("tt42"))
    }

    @Test fun savedTvIdFollowsTheLibraryWithoutUsingTheMovieId() {
        val old = Http.saved
        val dir = java.nio.file.Files.createTempDirectory("series").toFile()
        try {
            Http.saved = dir
            val index = WatchedShows("one")
            val show = entry("tt42", "series")
            val videos = listOf(episode(1))
            Library.markWatched(show, videos, "s:1:1")
            index.update(listOf(show))
            assertFalse(index.has("tt42")) // no saved episodes
            index.update(listOf(show), videos)
            assertTrue(index.has("tt42"))
            Http.keep(Tmdb.findUrl("tt42"), null, """{"tv_results":[{"id":12}],"movie_results":[{"id":99}]}""")
            index.update(listOf(show))
            assertFalse(index.has("tmdb:12")) // a saved-answer miss lasts for the same ticks
            val more = videos + episode(2)
            Library.markWatched(show, more, "s:1:2")
            index.update(listOf(show), more)
            index.update(listOf(show))
            assertTrue(index.has("tmdb:12"))
            assertFalse(index.has("tmdb:99"))
            Library.setInList(show, false)
            index.update(listOf(show))
            assertFalse(index.has("tmdb:12"))
            assertFalse(index.has("tt42"))
        } finally { Http.saved = old; dir.deleteRecursively() }
    }

    @Test fun longRowOnlyLooksUpPreparedSeries() {
        val index = WatchedShows("one")
        val videos = listOf(episode(1))
        val ids = Array(200) { "tt$it" }
        for (i in ids.indices step 2) {
            val show = entry(ids[i], "series")
            Library.markWatched(show, videos, "s:1:1")
            index.update(listOf(show), videos)
        }
        assertEquals(100, ids.count { index.has(it) })
    }

    @Test fun watchedIsEitherSource() {
        assertTrue(watched(finishedHere = false, logged = true)) // Letterboxd only
        assertTrue(watched(finishedHere = true, logged = false)) // ChadFlix only
        assertTrue(watched(finishedHere = true, logged = true))
        assertFalse(watched(finishedHere = false, logged = false))
    }

    @Test fun inCinemasWinsOverWatched() {
        assertEquals(R.string.in_cinemas, markOf(R.string.in_cinemas, watched = true))
        assertEquals(R.string.notify_upcoming, markOf(R.string.notify_upcoming, watched = true))
        assertEquals(R.string.in_cinemas, markOf(R.string.in_cinemas, watched = false))
        assertEquals(R.string.card_watched, markOf(null, watched = true))
        assertNull(markOf(null, watched = false))
    }

    @Test fun theLibraryMarksFinishedFilmsNotOnesWatchedAgain() {
        val again = entry("tt5").also { it.getJSONObject("state").put("timeOffset", 2_400_000) } // finished once, 40 min into a rewatch
        Watched.library(listOf(entry("tt1"), entry("tt2", finished = false), entry("tt3", type = "series"), again))
        assertTrue(Watched.has("tt1")) // finished here
        assertFalse(Watched.has("tt2")) // started, not finished
        assertFalse(Watched.has("tt3")) // shows never
        assertFalse(Watched.has("tt5")) // 40 min into it today: shown as any started film, not marked or left out
        assertTrue(leftOut("tt1"))
        // Under 5 min in, or last played over 30 days ago: a film once finished stays Watched.
        val peek = entry("tt6").also { it.getJSONObject("state").put("timeOffset", 40_000) }
        val old = entry("tt7").also { it.getJSONObject("state").put("timeOffset", 2_400_000).put("lastWatched", "2024-03-01T20:00:00.000Z") }
        Watched.library(listOf(peek, old))
        assertTrue(Watched.has("tt6"))
        assertTrue(Watched.has("tt7"))
        assertFalse(Library.rewatching(peek))
        assertFalse(Library.rewatching(old))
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

    private val none: () -> Unit = {}

    /** A diary of [all] ids served [size] at a time, as Stremboxd pages it; the next skip counts every entry sent. */
    private fun pages(all: List<String>, size: Int = 3, asked: MutableList<Int> = mutableListOf()): (Int) -> Pair<List<String>, Int> = { skip ->
        asked += skip
        all.drop(skip).take(size).let { it to skip + it.size }
    }

    @Test fun theDiaryReadsToItsEndOnceThenOnlyWhatsNew() {
        val asked = mutableListOf<Int>()
        val full = Watched.diaryIds(true, emptySet(), none, pages(listOf("tt1", "tt2", "tt1", "tt3", "tt4", "tt5", "tt6"), asked = asked))!!
        assertEquals(setOf("tt1", "tt2", "tt3", "tt4", "tt5", "tt6"), full.ids)
        assertTrue(full.complete) // an empty page right after a short one: a clear end
        assertEquals(listOf(0, 3, 6, 7), asked) // a rewatch on page 1 still skips 3: the entries sent, not the films
        // The next launch: a page with nothing new stops the read; the caller keeps what it had.
        asked.clear()
        val next = Watched.diaryIds(true, full.ids, none, pages(listOf("tt7", "tt1", "tt2", "tt3", "tt4", "tt5"), asked = asked))!!
        assertEquals(setOf("tt7", "tt1", "tt2"), next.ids)
        assertFalse(next.complete)
        assertEquals(listOf(0, 3), asked)
    }

    @Test fun onlyAClearEndReplacesTheList() {
        // A short page mid-diary (an entry dropped) isn't the end: the read goes on to the films after it.
        val sizes = listOf(listOf("tt1", "tt2", "tt3"), listOf("tt4", "tt5"), listOf("tt6", "tt7", "tt8"), listOf("tt9"))
        val ends = mutableMapOf<Int, List<String>>().also { m -> var at = 0; sizes.forEach { m[at] = it; at += it.size } }
        val read = Watched.diaryIds(true, emptySet(), none) { skip -> (ends[skip] ?: emptyList()).let { it to skip + it.size } }!!
        assertEquals((1..9).map { "tt$it" }.toSet(), read.ids)
        assertTrue(read.complete)
        // A diary that ends on a full page (or fits on one) ends on an empty page after a full one: asked twice, then the end,
        // so a film taken out of it goes.
        val evenAsked = mutableListOf<Int>()
        val even = Watched.diaryIds(true, emptySet(), none, pages(listOf("tt1", "tt2", "tt3", "tt4", "tt5", "tt6"), asked = evenAsked))!!
        assertEquals(6, even.ids.size)
        assertTrue(even.complete)
        assertEquals(listOf(0, 3, 6, 6), evenAsked)
        assertTrue(Watched.diaryIds(true, emptySet(), none, pages(listOf("tt1", "tt2", "tt3")))!!.complete) // one page
        // A later page that fails keeps what was read, cut (tried again once).
        val failed = Watched.diaryIds(true, emptySet(), none) { skip -> if (skip == 0) listOf("tt1", "tt2", "tt3") to 3 else throw java.io.IOException("timeout") }!!
        assertEquals(setOf("tt1", "tt2", "tt3"), failed.ids)
        assertFalse(failed.complete)
        assertTrue(failed.cut)
        // A first page with nothing new is the only request.
        val asked = mutableListOf<Int>()
        assertFalse(Watched.diaryIds(true, setOf("tt1", "tt2", "tt3"), none, pages(listOf("tt1", "tt2", "tt3", "tt4"), asked = asked))!!.complete)
        assertEquals(listOf(0), asked)
    }

    @Test fun aDayKeptRowAnswerHoldsItsLeftOutFilmsAtTheEnd() {
        val all = listOf("a", "watched", "b", "cinema", "c")
        val out = setOf("watched", "cinema")
        val kept = withLeftOut(all, { it in out }) { shown -> shown.take(2) }
        assertEquals(listOf("a", "b", "watched", "cinema"), kept) // the pick from the films shown, then the left-out ones
        // Shown again later (a cinema recheck, a rewatch, the setting Off): the next build keeps it, no new answer needed.
        val stillOut = setOf("cinema") // "watched" is being watched again
        assertEquals(listOf("a", "b", "watched"), kept.filterNot { it in stillOut })
        // Every film left out: an empty answer (the row's empty pick), not a row of left-out films that draws as a lone tile.
        assertEquals(emptyList<String>(), withLeftOut(listOf("watched", "cinema"), { it in out }) { shown -> shown.take(2) })
    }

    @Test fun onlyAPersonalAddOnsOwnListsShowEverything() {
        assertTrue(ownList(true, "trakt.addon", 3, "trakt_history_movies", "History"))
        assertTrue(ownList(true, "trakt.addon", 3, "trakt_collection", "Collection"))
        assertTrue(ownList(true, "aiolists", 3, "list_123", "Date Night"))
        assertFalse(ownList(true, "trakt.addon", 1, "recommendations", "Recommended for You")) // picks
        assertFalse(ownList(true, "trakt.addon", 2, "trending", "Trending Now"))
        assertFalse(ownList(true, "community.watchly", 3, "watchly.loved", "Because You Loved")) // Watchly: all picks
        assertFalse(ownList(true, "aiolists", 3, "imdb_top", "IMDb Top 250")) // a discovery catalogue through AIOLists
        assertFalse(ownList(false, "cinemeta", 3, "my_list", "My List")) // not a personal add-on
        // AIOLists, by whole words only: a pick word inside another word is the owner's own list.
        for (list in listOf("Christopher Nolan", "Stop-Motion", "Dystopian Futures", "Top Gun Marathon", "Films for Younger Kids",
                "Pickpocket", "A Discovery of Witches"))
            assertTrue(list, ownList(true, "aiolists", 3, list.lowercase().replace(' ', '-'), list))
        assertFalse(ownList(true, "aiolists", 3, "list_9", "Top Rated Thrillers"))
        assertFalse(ownList(true, "aiolists", 3, "list_8", "Popular This Week"))
        assertFalse(ownList(true, "aiolists", 3, "popular", "This Week")) // a known discovery id, exactly
        assertTrue(pickCatalog("x", "Movies For You"))
        assertFalse(pickCatalog("christopher_nolan", "Christopher Nolan"))
        // Trakt's and other add-ons' named lists are the owner's, whatever they're called; their discovery ids still go.
        assertFalse(ownList(true, "aiolists", 3, "list_7", "My Top 10 of 2025"))
        for (list in listOf("My Top 10 of 2025", "Popular With Mum", "Top Rated by Me", "Christopher Nolan"))
            assertTrue(list, ownList(true, "trakt.addon", 3, list.lowercase().replace(' ', '-'), list))
        assertFalse(ownList(true, "trakt.addon", 3, "recommendations", "Recommended"))
        assertFalse(ownList(true, "trakt.addon", 3, "Trending", "This Week")) // ids match in any case
        assertFalse(pickCatalog("my-list", "Popular With Mum", byName = false))
    }

    @Test fun aTmdbRowWithEveryFilmLeftOutIsDropped() {
        val tile = { id: String -> id.startsWith("tile:") }
        val out = { id: String -> id == "watched" || id == "cinema" }
        assertTrue(noFilms(listOf("tile:g28", "watched", "cinema", "tile:more:x"), tile, out)) // the tiles alone: no row
        assertTrue(noFilms(listOf("tile:g28"), tile, out)) // nothing found
        assertTrue(noFilms(emptyList(), tile, out))
        assertFalse(noFilms(listOf("tile:g28", "watched", "tt1", "tile:more:x"), tile, out))
    }

    @Test fun anEmptyRowKeepsItsShowingTileOnlyWhenTheOwnerPickedIt() {
        val tile = { id: String -> id.startsWith("tile:") }
        val more = { id: String -> id.startsWith("tile:more:") }
        val out = { id: String -> id == "watched" }
        val films = listOf("tile:g28", "tt1", "watched", "tile:more:28")
        assertEquals(listOf("tile:g28", "tt1", "tile:more:28"), tmdbRowItems(films, tile, more, out, picked = false))
        // Nothing found, or every film left out: the default row goes; a Showing the owner picked keeps its tile to re-point.
        assertEquals(emptyList<String>(), tmdbRowItems(listOf("tile:g28"), tile, more, out, picked = false))
        assertEquals(listOf("tile:g28"), tmdbRowItems(listOf("tile:g28"), tile, more, out, picked = true))
        assertEquals(listOf("tile:g28"), tmdbRowItems(listOf("tile:g28", "watched", "tile:more:28"), tile, more, out, picked = true))
        // The owner's pick is any Showing but the row's default: Trending; for a service's shows, Exclusives Only too.
        assertFalse(HomeStyle.ownerPicked("tmdb:28:trending", true))
        assertTrue(HomeStyle.ownerPicked("tmdb:28:top_rated", true))
        assertFalse(HomeStyle.ownerPicked("tmdb:g:trending", false))
        assertFalse(HomeStyle.ownerPicked("tmdb:p0:trending!", false)) // Netflix shows: Exclusives Only by default
        assertTrue(HomeStyle.ownerPicked("tmdb:p0:trending", false))
        assertTrue(HomeStyle.ownerPicked("tmdb:p0:new!~35", false))
        assertFalse(HomeStyle.ownerPicked("tmdb:p0:trending!", true)) // Netflix films: Exclusives Only too (A-010)
        assertFalse(HomeStyle.ownerPicked("tmdb:p2:trending", true)) // Disney+ films: no company to keep to
        assertTrue(HomeStyle.ownerPicked("tmdb:a:trending~16", false))
    }

    @Test fun noDiaryClearsTheSavedOneAtOnce() {
        // Stremboxd removed or Letterboxd disconnected: no diary, so the saved 300 films go at the next read, full or not.
        assertEquals(true to Watched.Retry.NONE, Watched.settle(Watched.Diary(emptySet(), true), 300, false, Watched.Retry.NONE, none = true))
        assertEquals(true to Watched.Retry.NONE, Watched.settle(Watched.Diary(emptySet(), true), 300, true, Watched.Retry.NONE, none = true))
    }

    @Test fun onlyTwoShortEndsInARowReplaceTheDiary() {
        val short = Watched.Diary(setOf("tt1", "tt2", "tt3"), true, page = 3) // 3 films where 9 were saved
        val cut = Watched.Diary(setOf("tt1", "tt2", "tt3"), false, cut = true, page = 3)
        // A short end adds and is tried once more; the second short end replaces.
        assertEquals(false to Watched.Retry.SHORT, Watched.settle(short, 9, true, Watched.Retry.NONE, false))
        assertEquals(true to Watched.Retry.NONE, Watched.settle(short, 9, true, Watched.Retry.SHORT, false))
        // A failed page owes a second try, but doesn't confirm a short end: cut, then short, adds and is left for the day.
        assertEquals(false to Watched.Retry.CUT, Watched.settle(cut, 9, true, Watched.Retry.NONE, false))
        assertEquals(false to Watched.Retry.NONE, Watched.settle(short, 9, true, Watched.Retry.CUT, false))
        // Short, then cut: adds, left for the day.
        assertEquals(false to Watched.Retry.NONE, Watched.settle(cut, 9, true, Watched.Retry.SHORT, false))
        // A clear end replaces at once, and the hourly read of what's new owes nothing.
        assertEquals(true to Watched.Retry.NONE, Watched.settle(Watched.Diary((1..8).map { "tt$it" }.toSet(), true, page = 3), 9, true, Watched.Retry.NONE, false))
        assertEquals(false to Watched.Retry.NONE, Watched.settle(Watched.Diary(setOf("tt1"), false, page = 3), 9, false, Watched.Retry.NONE, false))
        // The retry owed is kept with the diary, so a relaunch before the second try doesn't start over.
        assertEquals(Watched.Retry.SHORT, Watched.saved("""{"ids":["tt1"],"tmdb":{},"full":0,"retry":"SHORT"}""").retry)
        assertEquals(Watched.Retry.CUT, Watched.saved("""{"ids":["tt1"],"tmdb":{},"full":0,"retry":"CUT"}""").retry)
        assertEquals(Watched.Retry.NONE, Watched.saved("""{"ids":["tt1"],"tmdb":{},"full":0}""").retry) // cinema-12's file
    }

    @Test fun anEmptyPageAskedAgainWaitsFirst() {
        var waited = 0
        val asked = mutableListOf<Int>()
        Watched.diaryIds(true, emptySet(), { waited++; asked += -1 }, pages(listOf("tt1", "tt2", "tt3"), asked = asked))!!
        assertEquals(1, waited)
        assertEquals(listOf(0, 3, -1, 3), asked) // the wait comes between the two asks
    }

    @Test fun anEndAPageOrMoreShortOfTheSavedListAddsInstead() {
        val read = Watched.diaryIds(true, emptySet(), none, pages(listOf("tt1", "tt2", "tt3")))!! // pages of 3, then empty twice
        assertTrue(read.complete)
        assertFalse(Watched.replaces(read, 6)) // a page short: a page that didn't answer, not the end
        assertFalse(Watched.replaces(read, 400))
        assertTrue(Watched.replaces(read, 5)) // two films taken out of the diary: they go
        assertTrue(Watched.replaces(read, 3))
        assertTrue(Watched.replaces(read, 0))
    }

    @Test fun anAnswerThatIsntOneKeepsTheLastList() {
        assertNull(Watched.diaryIds(true, emptySet(), none, pages(emptyList()))) // a cold or failing first page
        assertNull(Watched.diaryIds(true, emptySet(), none, pages(listOf("letterboxd-session-expired"))))
        // An empty later page that answers when asked again was a cold page: the read goes on.
        var tries = 0
        val cold = Watched.diaryIds(true, emptySet(), none) { skip ->
            when { skip == 0 -> listOf("tt1", "tt2", "tt3") to 3; skip == 3 && tries++ == 0 -> emptyList<String>() to 3; skip == 3 -> listOf("tt4") to 4; else -> emptyList<String>() to skip }
        }!!
        assertEquals(setOf("tt1", "tt2", "tt3", "tt4"), cold.ids)
        assertTrue(cold.complete)
        // A catalogue that doesn't page is one page, read to its end; ids that aren't films are dropped.
        val one = Watched.diaryIds(false, emptySet(), none, pages(listOf("tt1", "x:1", "tt2", "tt3")))!!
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
