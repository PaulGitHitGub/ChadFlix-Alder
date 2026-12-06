package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollRailTest {
    @Test fun rowPositionAndMinimumSpacing() {
        assertEquals(0f, railProgress(0, 0), 0f)
        assertEquals(1f / 3, railProgress(1, 4), 0f)
        assertEquals(.51f, railProgress(51, 101), 0f)
        assertEquals(1f, railProgress(100, 101), 0f)
        assertEquals(20, railCapacity(248, 248))
        assertEquals(10, railCapacity(124, 248))
        assertEquals(2, railCapacity(1, 248))
    }
}
