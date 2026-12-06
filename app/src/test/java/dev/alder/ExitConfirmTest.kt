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
