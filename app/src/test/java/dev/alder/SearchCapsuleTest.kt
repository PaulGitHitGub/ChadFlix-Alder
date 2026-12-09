package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class SearchCapsuleTest {
    // In dp (1 px a dp): a 13 dp icon, 8 dp to the words, 12 dp sides, 4 dp the narrowest.
    private fun fit(room: Int, key: Float, voice: Float?) = capsuleFit(room, key, voice, icon = 13, gap = 8, pad = 12, minPad = 4)

    @Test fun wholeWhenItFits() {
        // Normal text on the Shield (rc4): "Keyboard" 62 dp, "Voice" 36 dp need 188 dp; the room to 8 dp before "Movies" is 194.
        assertEquals(CapsuleFit(true, true, 12), fit(194, 62f, 36f))
        assertEquals(CapsuleFit(true, true, 12), fit(188, 62f, 36f))
    }

    @Test fun keyboardThenVoiceGoToTheirIcons() {
        // "Listening…" (85 dp) at Normal: Keyboard is its magnifier alone.
        assertEquals(CapsuleFit(false, true, 12), fit(194, 62f, 85f))
        // Still too wide: both icons alone, sides kept.
        assertEquals(CapsuleFit(false, false, 12), fit(120, 72f, 98f))
        assertEquals(CapsuleFit(false, false, 12), fit(74, 72f, 98f))
    }

    @Test fun lastResortNarrowsTheSidesTo4Dp() {
        assertEquals(CapsuleFit(false, false, 8), fit(58, 72f, 98f)) // (58 - 26) / 4
        assertEquals(CapsuleFit(false, false, 4), fit(30, 72f, 98f)) // never under 4 dp
    }

    @Test fun noVoiceKeepsKeyboardAlone() {
        assertEquals(CapsuleFit(true, true, 12), fit(107, 62f, null))
        assertEquals(CapsuleFit(false, false, 12), fit(100, 62f, null)) // Keyboard its icon; no Voice to show
    }
}
