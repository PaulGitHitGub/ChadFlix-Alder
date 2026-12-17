package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsFocusTest {

    @Test
    fun shouldIncludeResumeAtExtraOnlyWhenPositiveAndNotStartOver() {
        assertFalse(shouldIncludeResumeAtExtra(resumeAt = 0L, startOver = false))
        assertFalse(shouldIncludeResumeAtExtra(resumeAt = -1L, startOver = false))
        assertFalse(shouldIncludeResumeAtExtra(resumeAt = 120_000L, startOver = true))
        assertTrue(shouldIncludeResumeAtExtra(resumeAt = 120_000L, startOver = false))
    }

    @Test
    fun shouldShowHeroFalseWhenAnyOverlayIsOpen() {
        assertTrue(shouldShowHero(DetailsOverlayState()))
        assertFalse(shouldShowHero(DetailsOverlayState(guideOpen = true)))
        assertFalse(shouldShowHero(DetailsOverlayState(infoOpen = true)))
        assertFalse(shouldShowHero(DetailsOverlayState(similarOpen = true)))
        assertFalse(shouldShowHero(DetailsOverlayState(filmographyOpen = true)))
        assertFalse(shouldShowHero(DetailsOverlayState(infoOpen = true, filmographyOpen = true)))
    }

    @Test
    fun restartClosesInfoOnlyWhenFilmographyIsNotOpen() {
        assertFalse(shouldCloseInfoOnRestart(infoOpen = false, filmographyOpen = false))
        assertFalse(shouldCloseInfoOnRestart(infoOpen = false, filmographyOpen = true))
        assertTrue(shouldCloseInfoOnRestart(infoOpen = true, filmographyOpen = false))
        assertFalse(shouldCloseInfoOnRestart(infoOpen = true, filmographyOpen = true))
    }

    @Test
    fun richCastRefreshesInfoOnlyWhenFilmographyIsNotOpen() {
        assertFalse(shouldRefreshInfoOnCastLoad(infoOpen = false, filmographyOpen = false))
        assertTrue(shouldRefreshInfoOnCastLoad(infoOpen = true, filmographyOpen = false))
        assertFalse(shouldRefreshInfoOnCastLoad(infoOpen = true, filmographyOpen = true))
    }

    @Test
    fun resolveHeroFocusTargetPreservesButtonAndCastFocus() {
        assertEquals(
            HeroFocusState(HeroControlFocus.LIST),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.LIST), hasTrailer = false, hasStartOver = false, castCount = 0),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.INFO),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.INFO), hasTrailer = false, hasStartOver = false, castCount = 0),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.TRAILER),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.TRAILER), hasTrailer = true, hasStartOver = false, castCount = 0),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.PLAY),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.TRAILER), hasTrailer = false, hasStartOver = false, castCount = 0),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.START_OVER),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.START_OVER), hasTrailer = false, hasStartOver = true, castCount = 0),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.PLAY),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.START_OVER), hasTrailer = false, hasStartOver = false, castCount = 0),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.CAST, 1),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.CAST, 1), hasTrailer = false, hasStartOver = false, castCount = 4),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.CAST, 2),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.CAST, 5), hasTrailer = false, hasStartOver = false, castCount = 3),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.PLAY),
            resolveHeroFocusTarget(HeroFocusState(HeroControlFocus.CAST, 0), hasTrailer = false, hasStartOver = false, castCount = 0),
        )
    }

    @Test
    fun resolveFilmographyReturnTargetFallsBackWhenActorDetached() {
        assertEquals(
            FilmographyReturnTarget.LAST_FOCUSED_ACTOR,
            resolveFilmographyReturnTarget(actorAttached = true, infoOpen = false),
        )
        assertEquals(
            FilmographyReturnTarget.LAST_FOCUSED_ACTOR,
            resolveFilmographyReturnTarget(actorAttached = true, infoOpen = true),
        )
        assertEquals(
            FilmographyReturnTarget.INFO_OVERLAY,
            resolveFilmographyReturnTarget(actorAttached = false, infoOpen = true),
        )
        assertEquals(
            FilmographyReturnTarget.PLAY_BUTTON,
            resolveFilmographyReturnTarget(actorAttached = false, infoOpen = false),
        )
    }

    @Test
    fun shouldRefreshHeroOnOverlayCloseOnlyWhenDirtyAndNoOverlayRemainsOpen() {
        assertFalse(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = false, DetailsOverlayState()))
        assertTrue(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = true, DetailsOverlayState()))
        assertFalse(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = true, DetailsOverlayState(guideOpen = true)))
        assertFalse(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = true, DetailsOverlayState(infoOpen = true)))
        assertFalse(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = true, DetailsOverlayState(similarOpen = true)))
        assertFalse(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = true, DetailsOverlayState(filmographyOpen = true)))
        assertFalse(shouldRefreshHeroOnOverlayClose(heroNeedsRefresh = true, DetailsOverlayState(infoOpen = true, filmographyOpen = true)))
    }

    @Test
    fun resolveFilmographyHeroFocusPreservesAttachedCastChipOrFallsBackToPlay() {
        assertEquals(
            HeroFocusState(HeroControlFocus.CAST, 2),
            resolveFilmographyHeroFocus(actorAttached = true, castIndex = 2),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.PLAY),
            resolveFilmographyHeroFocus(actorAttached = false, castIndex = 2),
        )
        assertEquals(
            HeroFocusState(HeroControlFocus.PLAY),
            resolveFilmographyHeroFocus(actorAttached = true, castIndex = -1),
        )
    }

    @Test
    fun titlePillsPutTrailerBeforeMoreEpisodes() {
        assertEquals(listOf("Play", "Trailer", "Watch Party", "Sources"), titlePills("Play", "Trailer", "Sources", "Watch Party"))
        assertEquals(listOf("Play", "Watch Party", "Sources"), titlePills("Play", null, "Sources", "Watch Party"))
        assertEquals(listOf("Play", "Trailer", "More Episodes"), titlePills("Play", "Trailer", "More Episodes"))
        assertEquals(listOf("Play", "More Episodes"), titlePills("Play", null, "More Episodes"))
        assertEquals(listOf("Play", "Trailer"), titlePills("Play", "Trailer", null)) // a film
        // A caught-up show leads with More Episodes in Play's place, the Trailer after it.
        assertEquals(listOf("More Episodes", "Trailer"), titlePills("More Episodes", "Trailer", "More Episodes"))
    }

    @Test
    fun iconsDownAndFacesUpGoBackToTheButtonLastFocused() {
        val pills = listOf("Play", "Trailer", "More Episodes")
        assertEquals("Trailer", rememberedPill(pills, "Trailer"))
        assertEquals("Play", rememberedPill(pills, null)) // nothing focused yet: Play
        assertEquals("Play", rememberedPill(pills, "Gone")) // a rebuild without that button: the first
    }

    @Test
    fun aLateTrailerKeepsFocusOnMoreEpisodes() {
        // The rebuild that adds Trailer captures More Episodes and puts focus back on it, though it moved right.
        val onGuide = HeroFocusState(HeroControlFocus.GUIDE)
        assertEquals(onGuide, resolveHeroFocusTarget(onGuide, hasTrailer = true, hasStartOver = false, castCount = 3))
        assertEquals(onGuide, resolveHeroFocusTarget(onGuide, hasTrailer = false, hasStartOver = false, castCount = 3))
        // A caught-up show's More Episodes in Play's place is the remembered button too.
        assertEquals("More Episodes", rememberedPill(titlePills("More Episodes", "Trailer", "More Episodes"), "More Episodes"))
    }

    @Test
    fun theAppsOwnLargeSizeCountsAsLargeText() {
        assertFalse(isLargeText(fontScale = 1f, uiScale = 1f)) // Normal
        assertTrue(isLargeText(fontScale = 1f, uiScale = 1.15f)) // Settings › Text and Poster Size: Large (b18 TV run 4)
        assertTrue(isLargeText(fontScale = 1.15f, uiScale = 1f)) // the TV's Large
        assertTrue(isLargeText(fontScale = 1.3f, uiScale = 1.15f))
        assertEquals(7, titlePlotLines(large = false))
        assertEquals(6, titlePlotLines(large = true))
        assertEquals(4, episodeStoryLines(large = false)) // owner: 4 lines, 3 at Large
        assertEquals(3, episodeStoryLines(large = true))
    }

    @Test
    fun episodeStillsSayWatchedOrTimeLeftInTheFilmsCorner() {
        assertNull(episodeCorner(watched = false, left = null, watchedWord = "Watched"))
        assertEquals("Watched", episodeCorner(watched = true, left = null, watchedWord = "Watched"))
        assertEquals("47m Left", episodeCorner(watched = false, left = "47m Left", watchedWord = "Watched"))
        // Started again (S1 E3 replayed 4 s by Next Episode): still Watched; the bar shows where it is.
        assertEquals("Watched", episodeCorner(watched = true, left = "56m Left", watchedWord = "Watched"))
        assertEquals("Gesehen", episodeCorner(watched = true, left = null, watchedWord = "Gesehen"))
    }

    @Test
    fun anEpisodesBarIsWhereTheViewerLeftOffNotFilledByWatched() {
        // Stopped at 55:30 of 56:39: Watched in the corner, the bar at 98%, not full.
        assertEquals(0.98f, episodeBar(started = false, resume = 0, duration = 3_399_000, watched = true, leftOff = 0.98f), 0f)
        assertEquals("Watched", episodeCorner(watched = true, left = null, watchedWord = "Watched"))
        // Partway through: the resume point, ticked or not.
        assertEquals(0.8f, episodeBar(started = true, resume = 80_000, duration = 100_000, watched = true, leftOff = 0.5f), 0f)
        // Ticked elsewhere or before this TV kept the spot: full, as before; never watched: none.
        assertEquals(1f, episodeBar(started = false, resume = 0, duration = 0, watched = true, leftOff = null), 0f)
        assertEquals(0f, episodeBar(started = false, resume = 0, duration = 0, watched = false, leftOff = 0.4f), 0f)
    }

    @Test
    fun onlyAnUntouchedEpisodeIsBlurred() {
        assertTrue(episodeSpoils(blur = true, watched = false, resume = 0, duration = 0))
        assertFalse(episodeSpoils(blur = true, watched = false, resume = 300_000, duration = 3_000_000)) // started
        assertFalse(episodeSpoils(blur = true, watched = true, resume = 0, duration = 0))
        assertFalse(episodeSpoils(blur = false, watched = false, resume = 0, duration = 0))
        // The source list's picture, from the library (Home's Continue Watching, the next episode, the title page).
        val videos = listOf(1, 2).map { Video("tt1:1:$it", "", 1, it, null, null, null) }
        val entry = org.json.JSONObject().put("type", "series")
            .put("state", org.json.JSONObject().put("video_id", "tt1:1:1").put("timeOffset", 300_000).put("duration", 3_000_000))
        assertFalse(stillSpoils(true, entry, videos, "tt1:1:1")) // started
        assertTrue(stillSpoils(true, entry, videos, "tt1:1:2")) // not started
        assertTrue(stillSpoils(true, null, videos, "tt1:1:2")) // never played
        assertFalse(stillSpoils(true, entry, emptyList(), "tt2")) // a film
        Library.markWatched(entry, videos, "tt1:1:2")
        assertFalse(stillSpoils(true, entry, videos, "tt1:1:2"))
    }

    @Test
    fun upFromATitleButtonGoesToTheIconNearestAbove() {
        val icons = listOf("start over" to 24, "list" to 80, "watchlist" to 136, "more like this" to 192)
        assertEquals("start over", nearestAbove(40, icons)) // Play, under the first icon
        assertEquals("watchlist", nearestAbove(150, icons)) // Trailer
        assertEquals("more like this", nearestAbove(400, icons)) // More Episodes, past the last icon
        assertEquals(null, nearestAbove(40, emptyList<Pair<String, Int>>()))
    }

    @Test
    fun anEpisodeRowsMinutesAreItsRuntimeOnEveryVisit() {
        // Criminal Minds S1 E2: TMDB says 43, the file played says 41. The runtime wins whether or not it was the last one played.
        assertEquals(43L, episodeMinutes("43", durationMs = 41 * 60_000L + 30_000))
        assertEquals(43L, episodeMinutes("43", durationMs = 0))
        assertEquals(47L, episodeMinutes("47 min", durationMs = 0)) // an add-on's own
        assertEquals(41L, episodeMinutes(null, durationMs = 41 * 60_000L + 30_000)) // no runtime: the file's length
        assertEquals(0L, episodeMinutes(null, durationMs = 0))
    }
}
