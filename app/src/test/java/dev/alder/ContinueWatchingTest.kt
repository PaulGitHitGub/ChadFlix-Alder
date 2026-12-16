package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueWatchingTest {
    @Test fun longMovieCreditsHealOnReadAndFinishOnSave() {
        // Shield's exact resume position, using a representative 90-minute cut (duration not logged).
        val position = 4_822_862L
        val film = entry("tt0479952", "movie", position, 90 * 60_000L)
        val before = film.toString()
        assertTrue(Library.continueWatching(listOf(film)).isEmpty())
        assertEquals(0L, Library.resumeAt(film, "tt0479952"))
        assertEquals(before, film.toString())
        repeat(2) {
            Library.record(film, "tt0479952", position, 90 * 60_000L, 0)
            Library.stopped(film, null)
            assertEquals(0L, film.state.getLong("timeOffset"))
            assertFalse(Library.watched(film))
            assertEquals(0, film.state.getInt("timesWatched"))
            assertEquals(0, film.state.getInt("flaggedWatched"))
        }
    }

    @Test fun creditsOnlyClearTheOffsetAndLeavePlayCountingToActualViewing() {
        val film = entry("id", "movie", 0, 6_000_000)
        fun save(played: Long, plays: Int) {
            Library.record(film, "id", 5_500_000, 6_000_000, played)
            Library.stopped(film, null)
            assertEquals(0L, film.state.getLong("timeOffset"))
            assertEquals(plays, film.state.getInt("timesWatched"))
            assertEquals(plays, film.state.getInt("flaggedWatched"))
        }
        save(4_200_000, 0) // exactly 70%
        save(1, 1)
        save(0, 1)
    }

    @Test fun movieAllowanceIsBoundedAndDoesNotChangeSeries() {
        fun resumes(minutes: Int, offset: Long, type: String = "movie"): Boolean {
            val item = entry("id", type, offset, minutes * 60_000L)
            val visible = Library.continueWatching(listOf(item)).isNotEmpty()
            Library.stopped(item, null)
            assertEquals(visible, item.state.getLong("timeOffset") > 0)
            return visible
        }
        assertTrue(resumes(90, 80 * 60_000L - 1))
        assertFalse(resumes(90, 80 * 60_000L))
        assertTrue(resumes(90, 80 * 60_000L, "series"))
        assertTrue(resumes(50, 44 * 60_000L - 1))
        assertFalse(resumes(50, 44 * 60_000L))
        assertTrue(resumes(150, 135 * 60_000L - 1))
        assertFalse(resumes(150, 135 * 60_000L))
        assertTrue(resumes(0, 4_822_862L))
        assertTrue(resumes(12, 7 * 60_000L))
        assertFalse(resumes(2, 90_000L, "series"))
    }

    @Test fun watchedEditsKeepOnlyShowsStillInContinueWatching() {
        val ids = setOf("show", "other")
        val show = entry("show", "series", 1, 100_000)
        val episodes = (1..3).map { Video("show:1:$it", "", 1, it, null, null, "2020-01-01") }
        Library.markWatched(show, episodes, "show:1:1")
        assertEquals(ids, continuingAfterMark(ids, show)) // episode two is Up Next
        show.state.put("timeOffset", 30_000)
        assertEquals(ids, continuingAfterMark(ids, show)) // still in progress
        Library.markEpisode(show, episodes, episodes[1])
        assertEquals("show:1:3", Library.savedVideoId(show))
        assertEquals(setOf("other"), continuingAfterMark(ids, show)) // next ID alone has no resume marker
        Library.markTitleWatched(show, episodes)
        assertEquals(setOf("other"), continuingAfterMark(ids, show))
    }

    @Test fun servicesKeepsTheLastContinueVerdictForPendingShowsUntilTheEpisodeIsKnown() {
        val pending = entry("show", "series", 1, 100_000)
        val playing = entry("playing", "series", 30_000, 100_000)
        val items = listOf(pending, playing)
        val previous = setOf("show")
        fun known(date: String) = mapOf("show" to Meta(org.json.JSONObject("""{"id":"show","type":"series",
            "videos":[{"id":"show:1:2","released":"$date"}]}""")))

        assertEquals(listOf(playing), servicesContinuing(items, emptyMap(), emptySet()))
        assertEquals(items, servicesContinuing(items, emptyMap(), previous))
        assertEquals(listOf(playing), servicesContinuing(items, known("2099-01-01"), previous))
        assertEquals(items, servicesContinuing(items, known("2020-01-01"), emptySet()))
        Library.hideFromContinueWatching(pending)
        assertEquals(listOf(playing), servicesContinuing(items, emptyMap(), previous))
    }

    @Test fun homeDiscoveryLeavesOutContinueTitlesUntilTheNextBuildAfterRemovalOrCompletion() {
        val film = entry("film", "movie", 10_000, 100_000)
        val show = entry("show", "series", 30_000, 100_000)
        val next = entry("next", "series", 1, 100_000)
        val future = entry("future", "series", 1, 100_000)
        val library = listOf(film, show, next, future)
        library.forEach { Library.setInList(it, true) }
        fun ids() = Library.continueWatching(library) { _, video -> video == "future:1:2" }.mapTo(HashSet()) { it.getString("_id") }
        val cw = ids()
        assertEquals(setOf("film", "show", "next"), cw)
        val all = library.map { it.getString("_id") }
        fun meta(id: String) = Meta(org.json.JSONObject().put("id", id).put("type", if (id == "film") "movie" else "series"))
        fun addon(hidden: Set<String>, list: Boolean) = all.filterNot { leftOutOfRow(meta(it), hidden, list) }
        assertEquals(listOf("future"), addon(cw, ownList(true, "trakt.addon", 2, "trending", "Trending")))
        assertEquals(all, addon(cw, list = true)) // Letterboxd and Friends
        assertEquals(all, addon(cw, ownList(true, "trakt.addon", 3, "trakt_history", "History")))
        assertEquals(all, addon(cw, ownList(true, "trakt.addon", 3, "trakt_collection", "Collection")))
        assertEquals(library, library.filter(Library::inList))
        val saved = library.map { WatchTitle(it.getString("_id"), it.getString("type"), it.getString("name"), null, null) }
        assertEquals(all, Watchlist("Mixed", saved).page(0, 0).metas!!.map { it.id })

        val tile = HomeStyle.tileId("g")
        val more = HomeStyle.tileId("more:g")
        fun genre(kept: List<Meta>, hidden: Set<String>, picked: Boolean = false) =
            tmdbRowItems(listOf(tile) + kept.map { it.id } + more, HomeStyle::isTile, HomeStyle::isMore,
                { leftOutOfRow(meta(it), hidden) }, picked)
        val movies = homeRowPick(listOf(meta("film")) + (1..20).map { meta("other$it") }, true, cw, DailyRow(4, 1))
        val shows = homeRowPick(listOf(meta("show"), meta("next")), false, cw, DailyRow(4, 1))
        assertEquals(22, genre(movies, cw).size) // 20 other titles, Showing and More
        assertFalse("film" in genre(movies, cw))
        assertEquals(emptyList<String>(), genre(shows, cw))
        assertEquals(listOf(tile), genre(shows, cw, picked = true))
        Library.hideFromContinueWatching(film)
        Library.markTitleWatched(show)
        Library.hideFromContinueWatching(next)
        assertEquals(all, addon(ids(), list = false))
        assertEquals("film", genre(movies, ids()).dropLast(1).last())
        assertEquals(listOf(tile, "show", "next", more), genre(shows, ids()))
    }

    @Test fun posterMarksFollowTheSavedStateAcrossWatchingAndRewatching() {
        val movie = entry("movie", "movie", 25_000, 100_000)
        fun bar(): Float {
            val timing = HomeStyle.factsTiming("movie", null, movie)
            return Library.progress(timing.total, timing.offset)
        }
        assertEquals(0.25f, bar(), 0f)
        assertFalse(Library.finished(movie))
        Library.markTitleWatched(movie)
        assertEquals(0f, bar(), 0f)
        assertEquals(true, Library.finished(movie))
        movie.state.put("timeOffset", 10_000)
        assertEquals(0.1f, bar(), 0f)
        assertFalse(Library.finished(movie))
    }

    @Test
    fun factsUseRemainingTimeOrFullRuntimeAndRespectTheCardLabel() {
        val left = localizedLeft("15m left", java.util.Locale.ENGLISH)
        assertEquals(FactsDuration(null, "15m Left"),selectFactsDuration(FactsTiming(2_700_000, 1_800_000), "45", null) { left })
        assertEquals("15 min restantes", localizedLeft("15 min restantes", java.util.Locale.FRENCH))
        val untimed = FactsTiming(0, 0)
        assertEquals(FactsDuration(null, null), selectFactsDuration(untimed, "45", left) { error("untimed") })
        assertEquals(FactsDuration("47m", null), selectFactsDuration(untimed, "47", null) { error("untimed") })
    }

    @Test
    fun titleLengthIgnoresEpisodeProgressButKeepsFilmProgress() {
        val progress = FactsDuration(null, "46m Left")
        assertEquals("45m", titleLength(true, "45 min") { progress })
        assertNull(titleLength(true, null) { progress })
        assertEquals("46m Left", titleLength(false, "90 min") { progress })
        assertEquals("1h 30m", titleLength(false, "90 min") { FactsDuration("1h 30m", null) })
    }

    @Test
    fun runtimeUsesPartialPlaybackAndExcludesTheAiredNextEpisodeMarker() {
        val series = entry("show", "series", 1, 100_000)
        val meta = Meta(org.json.JSONObject("""{"id":"show","type":"series","runtime":"45 min","videos":[
            {"id":"show:1:2","season":1,"episode":2,"released":"2020-12-01"}]}"""))
        assertEquals(listOf(series), Library.continueWatching(listOf(series)))
        val upNext = HomeStyle.factsTiming("series", meta, series)
        assertEquals(FactsTiming(2_700_000, 0), upNext)
        assertEquals(FactsDuration("45m", null), selectFactsDuration(upNext, null, null) { error("up next") })
        series.state.put("timeOffset", 30_000)
        assertEquals(true, HomeStyle.factsTiming("series", meta, series).partlyWatched)
        assertFalse(FactsTiming(100_000, 0).partlyWatched)
        assertEquals(true, FactsTiming(100_000, 95_000).partlyWatched)
        assertFalse(FactsTiming(100_000, 100_000).partlyWatched)
    }

    @Test
    fun unlikingKeepsMovieAndEpisodeProgressIncludingTheNextEpisodeMarker() {
        val movie = entry("movie", "movie", 29_000, 100_000)
        val episode = entry("show", "series", 12_000, 100_000)
        val pending = entry("next", "series", 1, 100_000)
        val unplayed = entry("unplayed", "movie", 0, 100_000)
        val titles = listOf(movie, episode, pending, unplayed)
        for (title in titles) {
            Library.setInList(title, true)
            val progress = title.state.toString()
            Library.setInList(title, false)
            assertFalse(Library.inList(title))
            assertEquals(progress, title.state.toString())
        }
        assertEquals(listOf(movie, episode, pending), Library.continueWatching(titles))
        assertFalse(unplayed.getBoolean("temp"))
    }

    @Test
    fun shelfAndPlaybackAgreeOnSavedProgress() {
        val movie = entry("movie", "movie", 29_000, 7_560_000)
        val credits = entry("credits", "movie", 90_000, 100_000)
        val shortEpisode = entry("short", "series", 75_000, 100_000)
        val pending = entry("pending", "series", 1, 100_000)
        val unknownDuration = entry("unknown", "series", 31_000, 0)

        assertEquals(listOf(movie, shortEpisode, pending, unknownDuration),
            Library.continueWatching(listOf(movie, credits, shortEpisode, pending, unknownDuration)))
        assertEquals(29_000L, Library.resumeAt(movie, "movie"))
        assertEquals(0L, Library.resumeAt(credits, "credits"))
        assertEquals(75_000L, Library.resumeAt(shortEpisode, "short:1:2"))
        assertEquals(0L, Library.resumeAt(shortEpisode, "short:1:1"))
        assertEquals(0L, Library.resumeAt(pending, "pending:1:2"))
        assertEquals(31_000L, Library.resumeAt(unknownDuration, "unknown:1:2"))

        Library.stopped(credits, null)
        assertEquals(0L, credits.state.optLong("timeOffset"))
    }

    @Test
    fun aWatchedTickLeavesTheResumePointAndContinueWatchingAsTheyWere() {
        val videos = listOf(Video("w:1:1", "One", 1, 1, null, null, "2026-01-01"), Video("w:1:2", "Two", 1, 2, null, null, "2026-01-08"),
            Video("w:1:3", "Three", 1, 3, null, null, "2026-01-15"))
        // Stopped in the credits (55:30 of 56:39) with only 40% really watched: ticked at the credits, nothing else moves.
        val show = entry("w", "series", 3_330_000, 3_399_000)
        Library.markWatched(show, videos, "w:1:2")
        assertEquals(setOf("w:1:2"), Library.watched(show, videos))
        assertEquals(3_330_000L, show.state.optLong("timeOffset"))
        assertEquals("w:1:2", show.state.optString("video_id"))
        assertEquals(0, show.state.optInt("timesWatched"))
        // On stopping, Continue Watching moves on to the next episode as before (past 90%), still ticked.
        Library.stopped(show, "w:1:3")
        assertEquals(listOf(show), Library.continueWatching(listOf(show)))
        assertEquals("w:1:3", Library.savedVideoId(show))
        assertEquals(setOf("w:1:2"), Library.watched(show, videos))
        // Ticked at 80% (over 70%) and stopped there: still resumes at 80% on Continue Watching.
        val partway = entry("p", "series", 80_000, 100_000)
        Library.markWatched(partway, videos.map { Video(it.id.replace("w:", "p:"), it.title, it.season, it.episode, null, null, it.released) }, "p:1:2")
        Library.stopped(partway, "p:1:3")
        assertEquals(80_000L, Library.resumeAt(partway, "p:1:2"))
        assertEquals(listOf(partway), Library.continueWatching(listOf(partway)))
    }

    @Test
    fun releaseCheckOnlyAppliesToPendingEpisodes() {
        val pending = entry("pending", "series", 1, 100_000)
        val playing = entry("playing", "series", 12_000, 100_000)
        val checked = mutableListOf<String>()

        val visible = Library.continueWatching(listOf(pending, playing)) { _, videoId ->
            checked += videoId
            true
        }

        assertEquals(listOf("pending:1:2"), checked)
        assertEquals(listOf(playing), visible)
    }

    @Test
    fun episodeLabelsUseNumbersFromStructuredIds() {
        assertEquals(1 to 3, episodeNumbers("tt123:1:3"))
        assertEquals(0 to 2, episodeNumbers("tt123:0:2"))
        assertNull(episodeNumbers("addon:e:eyJzZXJpZXMi"))
        assertNull(episodeNumbers("tt123:1:0"))
        assertFalse(numbered(-1, 4))
        assertEquals(2 to 5, parseEpisodeLabel("T2 E5")) // read back in any language's letters
        assertEquals(1 to 3, parseEpisodeLabel("م١ ح٣")) // and Arabic's digits
    }

    @Test
    fun newEpisodeCountCountsAiredEpisodesAfterLastWatched() {
        val videos = listOf(
            Video("s:0:1", "Special", 0, 1, null, null, "2026-01-01"),
            Video("s:1:1", "Pilot", 1, 1, null, null, "2026-01-01"),
            Video("s:1:2", "Second", 1, 2, null, null, "2026-01-08"),
            Video("s:2:1", "Return", 2, 1, null, null, "2026-10-01"),
            Video("s:2:2", "Next", 2, 2, null, null, "2026-10-08"),
            Video("s:2:3", "Future", 2, 3, null, null, "2099-01-01"),
        )
        val isAired: (String?) -> Boolean = { it == null || it < "2026-11-01" }

        val seen = setOf("s:1:1", "s:1:2")
        fun count(mode: String, seen: Set<String>, last: String = "2026-09-01T00:00:00.000Z", type: String = "series", noNotif: Boolean = false) =
            Library.newEpisodeCount(type, noNotif, seen, videos, mode, last, isAired)

        assertEquals(0, count("aired", emptySet()))
        assertEquals(0, count("aired", seen, noNotif = true))
        assertEquals(0, count("aired", setOf("s:1:1"), type = "movie"))
        assertEquals(0, count("off", seen))
        // Newly aired: only episodes out after the last watch.
        assertEquals(2, count("aired", seen))
        assertEquals(1, count("aired", seen, last = "2026-10-05T00:00:00.000Z"))
        assertEquals(0, count("aired", setOf("s:1:1"), last = "2026-10-09T00:00:00.000Z"))
        // Current season: the rest of the season of the next episode, never later seasons.
        assertEquals(1, count("season", setOf("s:1:1")))
        assertEquals(2, count("season", seen))
        assertEquals(0, count("season", setOf("s:2:2")))

        val long = (1..12).flatMap { s -> (1..24).map { e -> Video("s:$s:$e", "E", s, e, null, null, "2010-01-01") } }
        assertEquals(23, Library.newEpisodeCount("series", false, setOf("s:1:1"), long, "season", "2026-01-01T00:00:00Z", isAired))
        assertEquals(0, Library.newEpisodeCount("series", false, setOf("s:1:1"), long, "aired", "2026-01-01T00:00:00Z", isAired))
    }

    private fun entry(id: String, type: String, offset: Long, duration: Long) =
        Library.newItem(id, type, id, null).apply {
            state.put("lastWatched", "2026-11-12T12:00:00.000Z")
                .put("timeOffset", offset).put("duration", duration)
            if (type == "series") state.put("video_id", "$id:1:2")
        }
}
