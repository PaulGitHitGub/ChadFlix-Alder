package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Customize Home's On rows use the Tabs editor's pick-up state: every start, 1–3 steps each way, Back and OK. */
class PickUpOrderTest {
    private val rows = listOf("trending", "popular", "top", "tmdb:28:Action", "tmdb:35:Comedy")

    @Test fun backRestoresOrderAndIndexFromEveryStart() {
        for (start in rows.indices) for (dir in listOf(-1, 1)) for (steps in 1..3) {
            val s = PickUpOrder(rows)
            assertTrue(s.pickUp(start))
            repeat(steps) { s.move(dir) }
            assertTrue(s.cancelMove())
            assertFalse(s.moving)
            assertEquals("start $start dir $dir steps $steps", rows, s.shown)
            assertEquals(start, s.focusedBarIndex)
        }
    }

    @Test fun dropKeepsTheNewOrderAndStopsAtTheEnds() {
        for (start in rows.indices) for (dir in listOf(-1, 1)) for (steps in 1..3) {
            val s = PickUpOrder(rows)
            s.pickUp(start)
            var moved = 0
            repeat(steps) { if (s.move(dir)) moved++ }
            val end = (start + dir * steps).coerceIn(0, rows.lastIndex)
            assertEquals(Math.abs(end - start), moved) // the first and last rows stop at the edges
            assertTrue(s.drop())
            val expected = rows.toMutableList().apply { add(end, removeAt(start)) }
            assertEquals("start $start dir $dir steps $steps", expected, s.shown)
            assertEquals(end, s.focusedBarIndex)
            assertFalse(s.cancelMove()) // nothing left to put back
            assertEquals(expected, s.shown)
        }
    }

    @Test fun movesOnlyWhileCarried() {
        val s = PickUpOrder(rows)
        assertFalse(s.move(1))
        assertFalse(s.drop())
        assertFalse(s.pickUp(rows.size))
        assertEquals(rows, s.shown)
    }
}
