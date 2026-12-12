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

    @Test fun filmChapterTakesPrecedenceOnEitherSideOfNinetyPercent() {
        assertFalse(atCredits(false, 6_000_000, 5_699_999, 5_700_000))
        assertTrue(atCredits(false, 6_000_000, 5_700_000, 5_700_000))
        assertTrue(atCredits(false, 2_400_000, 2_100_000, 2_100_000))
    }

    @Test fun filmWithoutAChapterRequiresKnownDurationAndNinetyPercent() {
        assertFalse(atCredits(false, 0, 0, 0))
        assertFalse(atCredits(false, 6_000_000, 5_399_999, 0))
        assertTrue(atCredits(false, 6_000_000, 5_400_000, 0))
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
