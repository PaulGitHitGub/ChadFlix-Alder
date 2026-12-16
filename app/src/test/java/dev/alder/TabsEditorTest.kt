package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabsEditorTest {
    private val available = listOf("movies", "shows", "calendar", "services", "library", "letterboxd", "discover", "live")
    private fun fresh() = TabsEditorState(
        available,
        initialShown = listOf("movies", "shows", "calendar", "services", "library", "letterboxd"),
        initialHidden = listOf("discover", "live"),
    )

    @Test fun pickUpMoveLeftRightAndDrop() {
        val s = fresh()
        assertTrue(s.isDefault())
        assertTrue(s.pickUp(2)) // calendar
        assertTrue(s.moving)
        assertEquals(2, s.focusedBarIndex)

        assertTrue(s.move(-1))
        assertEquals(1, s.focusedBarIndex)
        assertEquals(listOf("movies", "calendar", "shows", "services", "library", "letterboxd"), s.shown)

        assertTrue(s.move(-1))
        assertEquals(0, s.focusedBarIndex)
        assertFalse(s.move(-1)) // clamped at left edge

        assertTrue(s.move(1))
        assertEquals(1, s.focusedBarIndex)

        assertTrue(s.drop())
        assertFalse(s.moving)
        assertFalse(s.isDefault())
        assertEquals(listOf("movies", "calendar", "shows", "services", "library", "letterboxd"), s.shown)
    }

    @Test fun backCancelsInProgressMove() {
        val s = fresh()
        assertTrue(s.pickUp(3)) // services
        assertTrue(s.move(-1))
        assertTrue(s.move(-1))
        assertEquals(1, s.focusedBarIndex)
        assertEquals("services", s.shown[1])

        assertTrue(s.cancelMove())
        assertFalse(s.moving)
        assertEquals(3, s.focusedBarIndex)
        assertEquals(listOf("movies", "shows", "calendar", "services", "library", "letterboxd"), s.shown)
        assertTrue(s.isDefault())
        assertFalse(s.cancelMove()) // no-op when not moving
    }

    @Test fun hideAndRestore() {
        val s = fresh()
        assertEquals("services", s.hide(3))
        assertEquals(listOf("movies", "shows", "calendar", "library", "letterboxd"), s.shown)
        assertEquals(listOf("services", "discover", "live"), s.hidden)
        assertFalse(s.isDefault())

        assertEquals("services", s.restore(0))
        assertEquals(listOf("movies", "shows", "calendar", "library", "letterboxd", "services"), s.shown)
        assertEquals(listOf("discover", "live"), s.hidden)
        assertEquals(5, s.focusedBarIndex) // focused on newly restored tab
    }

    @Test fun lastTabCannotBeHidden() {
        val s = TabsEditorState(available, initialShown = listOf("movies", "shows"), initialHidden = available.drop(2))
        assertTrue(s.canHide)
        assertEquals("shows", s.hide(1))
        assertFalse(s.canHide)
        assertNull(s.hide(0))
        assertEquals(listOf("movies"), s.shown)
    }

    @Test fun resetRestoresTabsForDefaults() {
        val s = fresh()
        s.hide(3) // hide services
        s.restore(1) // show discover
        s.pickUp(2); s.move(-1); s.drop()
        assertFalse(s.isDefault())

        s.resetToDefault()
        assertTrue(s.isDefault())
        assertFalse(s.moving)
        assertEquals(listOf("movies", "shows", "calendar", "services", "library", "letterboxd"), s.shown)
        assertEquals(listOf("discover", "live"), s.hidden)
        assertEquals(0, s.focusedBarIndex)
    }
}
