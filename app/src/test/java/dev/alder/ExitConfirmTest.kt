package dev.alder

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExitConfirmTest {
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
