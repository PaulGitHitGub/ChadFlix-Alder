package dev.alder

import org.junit.Assert.*
import org.junit.Test

class QuickSettingsTest {
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val known = setOf("uiScale", "tabs", "hdrPref")
    private fun read() = QuickSettings(prefs, "quickSettings@me", known::contains)

    @Test fun addingTwiceKeepsOneEntryAndPersistsInsertionOrder() {
        val store = read()
        listOf("tabs", "uiScale", "removed", "tabs").forEach(store::add)
        assertEquals(listOf("tabs", "uiScale"), read().ids)
    }

    @Test fun removingFocusesNextThenPreviousThenHidesTheGroup() {
        val store = read()
        known.forEach(store::add)
        assertEquals("hdrPref", store.remove("tabs"))
        assertEquals("uiScale", store.remove("hdrPref"))
        assertNull(store.remove("uiScale"))
        assertTrue(read().ids.isEmpty())
    }

    @Test fun movingStaysInBoundsAndSurvivesReopening() {
        val store = read()
        known.forEach(store::add)
        assertFalse(store.move("uiScale", -1))
        assertTrue(store.move("uiScale", 1))
        assertTrue(store.move("hdrPref", -1))
        assertFalse(store.move("uiScale", 1))
        assertEquals(listOf("tabs", "hdrPref", "uiScale"), read().ids)
    }

    @Test fun readingDropsUnknownAndDuplicateIdsFromStorage() {
        prefs.edit().putString("quickSettings@me", """["old","hdrPref","tabs","hdrPref"]""").apply()
        assertEquals(listOf("hdrPref", "tabs"), read().ids)
        assertEquals("""["hdrPref","tabs"]""", prefs.getString("quickSettings@me", null))
    }
}
