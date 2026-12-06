package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollRailTest {
    @Test fun pillOnlyDrawsForOverflowAndScalesWithTheVisibleContent() {
        assertEquals(0f, pillThumbHeight(300f, 320, 319, 24f), 0f)
        assertEquals(0f, pillThumbHeight(300f, 320, 320, 24f), 0f)
        assertEquals(150f, pillThumbHeight(300f, 320, 640, 24f), 0f)
        assertEquals(24f, pillThumbHeight(300f, 320, 20_000, 24f), 0f)
        assertEquals(10f, pillThumbHeight(10f, 12, 50, 24f), 0f)
    }

    @Test fun ticksRequireMultipleRowsAndOverflow() {
        assertEquals(0, railTickCount(1, 8, true))
        assertEquals(0, railTickCount(4, 8, false))
        assertEquals(2, railTickCount(2, 0, true))
        assertEquals(3, railTickCount(3, 0, true))
        assertEquals(8, railTickCount(2, 8, true))
    }

    @Test fun pillFollowsScrollAndStaysInsideTheTrackDuringOverscroll() {
        assertEquals(0f, pillThumbOffset(180f, -5, 400), 0f)
        assertEquals(45f, pillThumbOffset(180f, 100, 400), 0f)
        assertEquals(180f, pillThumbOffset(180f, 400, 400), 0f)
        assertEquals(180f, pillThumbOffset(180f, 405, 400), 0f)
        assertEquals(0f, pillThumbOffset(180f, 0, 0), 0f)
    }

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
