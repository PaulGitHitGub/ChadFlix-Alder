package dev.alder

import org.junit.Assert.*
import org.junit.Test

class PlotCutShortTest {
    @Test fun anEllipsisAtTheEndMeansCut() {
        assertTrue(cutShort("A Victorian surgeon rescues a man…"))
        assertTrue(cutShort("A Victorian surgeon rescues a man..."))
        assertTrue(cutShort("A Victorian surgeon rescues a man...  \n"))
    }

    @Test fun aWholePlotOrNoneIsNotCut() {
        assertFalse(cutShort("A Victorian surgeon rescues a man."))
        assertFalse(cutShort("Wait… then he leaves."))
        assertFalse(cutShort(""))
        assertFalse(cutShort(null))
    }
}
