package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabsEditorTest {
    private val available = listOf("home", "movies", "shows", "calendar", "services", "library", "letterboxd", "discover", "live")
    private fun fresh() = TabsEditorState(
        available,
        initialShown = listOf("home", "movies", "shows", "calendar", "services", "library", "letterboxd"),
        initialHidden = listOf("discover", "live"),
    )

    @Test fun pickUpMoveLeftRightAndDrop() {
        val s = fresh()
        assertTrue(s.isDefault())
        assertTrue(s.pickUp(2)) // shows
        assertTrue(s.moving)
        assertEquals(2, s.focusedBarIndex)

        assertTrue(s.move(-1))
        assertEquals(1, s.focusedBarIndex)
        assertEquals(listOf("home", "shows", "movies", "calendar", "services", "library", "letterboxd"), s.shown)

        assertTrue(s.move(-1))
        assertEquals(0, s.focusedBarIndex)
        assertFalse(s.move(-1)) // clamped at left edge

        assertTrue(s.move(1))
        assertEquals(1, s.focusedBarIndex)

        assertTrue(s.drop())
        assertFalse(s.moving)
        assertFalse(s.isDefault())
        assertEquals(listOf("home", "shows", "movies", "calendar", "services", "library", "letterboxd"), s.shown)
    }

    @Test fun backCancelsInProgressMove() {
        val s = fresh()
        assertTrue(s.pickUp(3)) // calendar
        assertTrue(s.move(-1))
        assertTrue(s.move(-1))
        assertEquals(1, s.focusedBarIndex)
        assertEquals("calendar", s.shown[1])

        assertTrue(s.cancelMove())
        assertFalse(s.moving)
        assertEquals(3, s.focusedBarIndex)
        assertEquals(listOf("home", "movies", "shows", "calendar", "services", "library", "letterboxd"), s.shown)
        assertTrue(s.isDefault())
        assertFalse(s.cancelMove()) // no-op when not moving
    }

    @Test fun hideAndRestore() {
        val s = fresh()
        assertEquals("services", s.hide(4))
        assertEquals(listOf("home", "movies", "shows", "calendar", "library", "letterboxd"), s.shown)
        assertEquals(listOf("services", "discover", "live"), s.hidden)
        assertFalse(s.isDefault())

        assertEquals("services", s.restore(0))
        assertEquals(listOf("home", "movies", "shows", "calendar", "library", "letterboxd", "services"), s.shown)
        assertEquals(listOf("discover", "live"), s.hidden)
        assertEquals(6, s.focusedBarIndex) // focused on newly restored tab
    }

    @Test fun homeCanBeHiddenRestoredAndReset() {
        val s = fresh()
        assertEquals("home", s.hide(0))
        assertFalse("home" in s.shown)
        assertEquals("home", s.restore(0))
        assertEquals("home", s.shown.last())
        s.hide(s.shown.lastIndex)
        s.resetToDefault()
        assertEquals("home", s.shown.first())
        assertFalse("home" in s.hidden)
    }

    @Test fun barShowsEnabledTabsTheOpenTabAndHomeWhenDefault() {
        assertTrue(barTabVisible("home", true, "movies", "movies"))
        assertTrue(barTabVisible("shows", false, "shows", "movies"))
        assertTrue(barTabVisible("home", false, "movies", "home"))
        assertFalse(barTabVisible("home", false, "movies", "movies"))
        assertFalse(barTabVisible("shows", false, "movies", "shows"))
    }

    @Test fun lastTabCannotBeHidden() {
        val s = TabsEditorState(available, initialShown = listOf("movies", "shows"), initialHidden = available - setOf("movies", "shows"))
        assertTrue(s.canHide)
        assertEquals("shows", s.hide(1))
        assertFalse(s.canHide)
        assertNull(s.hide(0))
        assertEquals(listOf("movies"), s.shown)
    }

    @Test fun resetRestoresTabsForDefaults() {
        val s = fresh()
        s.hide(4) // hide services
        s.restore(1) // show discover
        s.pickUp(2); s.move(-1); s.drop()
        assertFalse(s.isDefault())

        s.resetToDefault()
        assertTrue(s.isDefault())
        assertFalse(s.moving)
        assertEquals(listOf("home", "movies", "shows", "calendar", "services", "library", "letterboxd"), s.shown)
        assertEquals(listOf("discover", "live"), s.hidden)
        assertEquals(0, s.focusedBarIndex)
    }

    @Test fun savedOrderProducesExactHomeBarAndKeepsUnavailableAddonTabs() {
        val s = fresh()
        val priorSaved = listOf("movies", "type:anime", "shows", "calendar", "services", "library", "letterboxd", "discover", "live")
        val shownFlags = available.associateWith { defaultTabShown(it) }.toMutableMap()

        // Hide services, restore discover, move shows left
        val hiddenId = s.hide(4)!!
        shownFlags[hiddenId] = false
        val restoredId = s.restore(1)!! // discover
        shownFlags[restoredId] = true
        s.pickUp(2); s.move(-1); s.drop()

        val persisted = saveTabOrder(priorSaved, s.combinedOrder())
        // Home computes orderTabs(persisted, available).filter { tabShown }
        val homeBar = orderTabs(persisted, available).filter { shownFlags[it] == true }
        assertEquals(s.shown, homeBar)
        // Unavailable add-on tab "type:anime" is still preserved in persisted order
        assertTrue("type:anime" in persisted)
    }

    @Test fun effectiveStartTabFallsBackToHomeWhenHiddenOrAllHidden() {
        assertEquals("movies", effectiveStartTab("movies", listOf("movies", "shows")))
        assertEquals("home", effectiveStartTab("movies", listOf("shows", "calendar")))
        assertEquals("home", effectiveStartTab("home", listOf("movies", "shows")))
        assertEquals("home", effectiveStartTab("movies", emptyList()))
    }

    @Test fun calendarBadgeCapsAtNinePlus() {
        assertEquals("", FriendsBadge.label(0))
        assertEquals("2", FriendsBadge.label(2))
        assertEquals("9", FriendsBadge.label(9))
        assertEquals("9+", FriendsBadge.label(12))
    }
}
