package dev.alder

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitConfirmTest {
    @Test fun onlyMoviesAndEpisodesConfirmExit() {
        val videos = listOf(Video("ep1", "Pilot", 1, 1, null, null, null))
        assertTrue(shouldConfirmExit("movie", null, isTrailer = false, isLive = false))
        assertTrue(shouldConfirmExit("series", null, isTrailer = false, isLive = false))
        assertTrue(shouldConfirmExit("anime", videos, isTrailer = false, isLive = false))
        assertFalse(shouldConfirmExit("anime", null, isTrailer = false, isLive = false))
        assertFalse(shouldConfirmExit("movie", null, isTrailer = true, isLive = false))
        assertFalse(shouldConfirmExit("tv", videos, isTrailer = false, isLive = true))
        assertFalse(shouldConfirmExit("series", videos, isTrailer = false, isLive = true))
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
