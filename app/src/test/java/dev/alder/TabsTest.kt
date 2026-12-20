package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class TabsTest {
    @Test fun tabsFollowTheAddonsCatalogs() {
        // ChadFlix: Home, Movies, Shows, My Lists first, then the tabs that start hidden.
        assertEquals(listOf("home", "movies", "shows", "calendar", "services", "library", "discover", "live", "type:trakt", "type:anime"),
            tabsFor(listOf("movie", "series", "Trakt", "tv", "anime")))
        assertEquals(listOf("home", "movies", "shows", "calendar", "services", "library", "discover"), tabsFor(listOf("movie", "series")))
        org.junit.Assert.assertTrue(defaultTabShown("home")) // every profile has Home unless it hides it
    }

    @Test fun anOldSavedOrderGetsHomeFirst() =
        assertEquals(listOf("home", "shows", "movies", "calendar", "services", "library", "discover"),
            orderTabs(listOf("shows", "movies", "calendar", "services", "library", "discover"), tabsFor(emptyList())))

    @Test fun nothingSavedKeepsAldersOrder() {
        val available = listOf("shows", "movies", "type:trakt", "library")
        assertEquals(available, orderTabs(emptyList(), available))
    }

    @Test fun builtInTabsKeepTheirSavedOrderWithoutAddonData() =
        // Discover, Calendar and Services are new to a saved order: each goes after the tab it follows in ChadFlix's order.
        assertEquals(listOf("home", "library", "discover", "movies", "shows", "calendar", "services"),
            orderTabs(listOf("library", "type:anime", "movies", "live", "shows"), tabsFor(emptyList())))

    @Test fun reorderingBuiltInTabsKeepsUnavailableAddonTabs() =
        assertEquals(listOf("library", "type:anime", "shows", "movies"),
            saveTabOrder(listOf("shows", "type:anime", "movies", "library"), listOf("library", "shows", "movies")))

    @Test fun savedOrderWins() =
        assertEquals(listOf("library", "type:trakt", "shows", "movies"),
            orderTabs(listOf("library", "type:trakt", "shows", "movies"), listOf("shows", "movies", "type:trakt", "library")))

    @Test fun aNewAddonsTabGoesAfterTheTabItFollows() =
        assertEquals(listOf("library", "shows", "movies", "type:marvel"),
            orderTabs(listOf("library", "shows", "movies"), listOf("shows", "movies", "type:marvel", "library")))

    @Test fun aNewFirstTabGoesFirst() =
        assertEquals(listOf("shows", "movies", "library"), orderTabs(listOf("movies", "library"), listOf("shows", "movies", "library")))

    @Test fun aRemovedAddonsTabIsLeftOut() =
        assertEquals(listOf("shows", "movies", "library"),
            orderTabs(listOf("type:old", "shows", "movies", "library", "shows"), listOf("shows", "movies", "library")))

    /** Recheck5 must-fix 5: a tab list saved before Calendar existed gets it after Shows, so Calendar's own bar has it. */
    @Test fun anOldSavedListGainsCalendar() {
        assertEquals(listOf("home", "movies", "shows", "calendar", "services", "library", "discover", "type:anime"),
            withFixedTabs(listOf("movies", "shows", "services", "library", "discover", "type:anime")))
        val reordered = listOf("library", "home", "calendar", "movies", "shows", "services", "discover")
        assertEquals(reordered, withFixedTabs(reordered))
    }
}
