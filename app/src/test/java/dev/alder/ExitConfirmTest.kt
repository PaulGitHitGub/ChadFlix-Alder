package dev.alder

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitConfirmTest {
    @Test fun enabledConfirmationOnlyAppliesToOnDemandTitles() {
        assertTrue(shouldConfirmExit(enabled = true, isTrailer = false, isLive = false))
        assertFalse(shouldConfirmExit(enabled = true, isTrailer = true, isLive = false))
        assertFalse(shouldConfirmExit(enabled = true, isTrailer = false, isLive = true))
        assertFalse(shouldConfirmExit(enabled = true, isTrailer = true, isLive = true))
    }

    @Test fun disabledConfirmationSkipsTheDialogForOnDemandTitles() {
        assertFalse(shouldConfirmExit(enabled = false, isTrailer = false, isLive = false))
    }

    @Test fun episodeBackUsesTheNextEpisodeWindowEvenWithoutASuccessor() {
        val duration = 2_400_000L
        assertFalse(atCredits(true, duration, duration - 30_001, 0))
        assertTrue(atCredits(true, duration, duration - 30_000, 0))
        assertTrue(atCredits(true, duration, duration, 0))
        assertFalse(atCredits(true, duration, duration * 9 / 10, 0))
        assertFalse(atCredits(true, 100_000, 99_000, 0))
    }

    @Test fun episodeBackPicksUpLateCreditsAndRejectsEarlyMatches() {
        val duration = 2_400_000L
        val credits = duration - 120_000
        assertFalse(atCredits(true, duration, credits, 0))
        assertFalse(atCredits(true, duration, credits - 1, credits))
        assertTrue(atCredits(true, duration, credits, credits))
        assertFalse(atCredits(true, duration, credits, duration - 300_001))
    }

    @Test fun filmBackHonorsChaptersInTheLastFifteenMinutesOnly() {
        val duration = 9_000_000L
        val earliest = duration - 900_000
        assertFalse(atCredits(false, duration, earliest - 1, earliest))
        assertTrue(atCredits(false, duration, earliest, earliest))
        assertFalse(atCredits(false, duration, earliest, earliest - 1))
        assertTrue(atCredits(false, duration, duration - 480_000, duration - 480_000))
        assertFalse(atCredits(false, duration, duration - 300_000, duration - 120_000))
        assertTrue(atCredits(false, duration, duration - 120_000, duration - 120_000))
    }

    @Test fun filmWithoutAUsableChapterUsesTheLastFiveMinutes() {
        val duration = 9_000_000L
        assertFalse(atCredits(false, 0, 0, 0))
        assertFalse(atCredits(false, duration, duration * 9 / 10, 0))
        assertFalse(atCredits(false, duration, duration - 300_001, 0))
        assertTrue(atCredits(false, duration, duration - 300_000, 0))
        assertTrue(atCredits(false, duration, duration - 300_000, duration))
        assertTrue(atCredits(false, duration, duration, 0))
        assertFalse(atCredits(false, duration, duration + 1, 0))
    }

    @Test fun openingCreditsAndChaptersInVeryShortFilmsCannotForceAFinish() {
        assertEquals(0L, MkvChapters.findCreditsStart(listOf(MkvChapter(720_000, "Opening Credits"))))
        assertFalse(validFilmChapter(899_999, 800_000))
        assertFalse(validFilmChapter(1_200_000, 330_000))
        assertTrue(validFilmChapter(900_000, 450_000))
        assertFalse(atCredits(false, 240_000, 210_000, 210_000))
        assertFalse(atCredits(false, 600_001, 300_001, 0))
    }

    @Test fun unmarkedShortFilmBackAgreesWithContinueWatching() {
        for (duration in listOf(240_000L, 600_000L, 1_800_000L, 2_500_000L)) {
            val finish = duration * 88 / 100
            for (position in listOf(finish - 1, finish)) {
                val film = Library.newItem("id", "movie", "Short", null)
                Library.record(film, "id", position, duration, 0)
                assertEquals(position == finish, atCredits(false, duration, position, 0))
                assertEquals(position == finish, Library.continueWatching(listOf(film)).isEmpty())
            }
        }
        assertFalse(atCredits(false, 1_800_000, 1_530_000, 0)) // 25:30 of 30:00
    }

    @Test fun artworkPrefersAvailableEpisodeStillThenBackdropThenScrim() {
        val tried = mutableListOf<String>()
        fun load(url: String) = url.also { tried.add(it) }.takeIf { it != "missing" }
        assertEquals("still", exitArtwork("still", "back", ::load))
        assertEquals(listOf("still"), tried)
        assertEquals("back", exitArtwork("missing", "back", ::load))
        assertEquals("back", exitArtwork(null, "back", ::load))
        assertNull(exitArtwork(" ", null, ::load))
        assertNull(exitArtwork(null, "missing", ::load))
    }

    @Test fun hiddenBackOpensConfirmation() {
        assertEquals(ExitAction.OPEN, exitKeyAction(KeyEvent.KEYCODE_BACK, false, null))
        assertNull(exitKeyAction(KeyEvent.KEYCODE_DPAD_CENTER, false, null))
    }

    @Test fun secondBackResumesEvenWithYesFocused() {
        assertEquals(ExitAction.RESUME, exitKeyAction(KeyEvent.KEYCODE_BACK, true, R.string.player_yes))
    }

    @Test fun okOnYesExits() {
        assertEquals(ExitAction.LEAVE, exitKeyAction(KeyEvent.KEYCODE_DPAD_CENTER, true, R.string.player_yes))
    }

    @Test fun okOnNoResumes() {
        assertEquals(ExitAction.RESUME, exitKeyAction(KeyEvent.KEYCODE_DPAD_CENTER, true, R.string.report_no))
    }
}
