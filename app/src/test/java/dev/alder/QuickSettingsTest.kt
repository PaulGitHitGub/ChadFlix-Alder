package dev.alder

import org.junit.Assert.*
import org.junit.Test

class QuickSettingsTest {
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val known = setOf("uiScale", "tabs", "hdrPref")
    private fun read() = QuickSettings(prefs, "quickSettings@me", known::contains)

    @Test fun joinDefaultsFirstPerProfileAndSurvivesRemovingReorderingAndPlainBuilds() {
        fun rooms(id: String = "me") = QuickSettings(prefs, "quickSettings@$id") { it in known || it == "joinRoom" }
        read().add("tabs")
        assertEquals(listOf("joinRoom", "tabs"), rooms().ids)
        assertTrue(rooms().move("joinRoom", 1))
        assertEquals(listOf("tabs"), read().ids)
        assertEquals(listOf("tabs", "joinRoom"), rooms().ids)
        assertEquals("tabs", rooms().remove("joinRoom"))
        read().add("uiScale")
        assertEquals(listOf("tabs", "uiScale"), rooms().ids)
        assertEquals(listOf("joinRoom"), rooms("other").ids)
        rooms().add("joinRoom")
        assertEquals(listOf("tabs", "uiScale", "joinRoom"), rooms().ids)
        Settings.forgetPrefs(prefs, "me")
        assertEquals(listOf("joinRoom"), rooms().ids)
    }

    @Test fun demoAsGuestIsFirstInADemoBuildKeepsItsPlaceAndIsNoRowInAPlainOne() {
        fun demo() = QuickSettings(prefs, "quickSettings@me") { it in known || it == "joinRoom" || it == "demoGuest" }
        assertTrue(read().ids.isEmpty())
        read().add("demoGuest")
        assertTrue("a plain build can't pin it", read().ids.isEmpty())
        read().add("tabs")
        assertEquals(listOf("demoGuest", "joinRoom", "tabs"), demo().ids)
        assertTrue(demo().move("demoGuest", 2))
        assertEquals(listOf("joinRoom", "tabs", "demoGuest"), demo().ids)
        read().add("uiScale")
        assertEquals(listOf("tabs", "uiScale"), read().ids)
        assertEquals(listOf("joinRoom", "tabs", "demoGuest", "uiScale"), demo().ids)
        assertEquals("uiScale", demo().remove("demoGuest"))
        assertEquals(listOf("joinRoom", "tabs", "uiScale"), demo().ids)
    }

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

    @Test fun notificationPinsSurviveStockEditsAndAnUnavailableAddonWithoutJoiningStockPins() {
        val friend = FriendAlerts.WHO
        val activity = FriendAlerts.WHAT
        val pos = notificationProfileKey("pin:$friend", "me")
        fun trial(showFriends: Boolean) = QuickSettings(prefs, "quickSettings@me",
            available = { showFriends || it !in listOf(friend, activity) }) { it in known || it in listOf(friend, activity) }
        read().add("tabs")
        assertEquals(listOf("tabs"), trial(true).ids)
        trial(true).add(friend)
        trial(true).add(activity)
        assertEquals("""["tabs"]""", prefs.getString("quickSettings@me", null))
        val before = prefs.getInt(pos, -1)
        val withoutAddon = trial(false)
        assertEquals(listOf("tabs"), withoutAddon.ids)
        withoutAddon.add("hdrPref")
        assertEquals(before, prefs.getInt(pos, -1))
        assertTrue(read().move("hdrPref", -1))
        assertEquals(listOf("hdrPref", friend, activity, "tabs"), trial(true).ids)
        trial(true).remove(friend)
        assertEquals(-1, prefs.getInt(pos, 0))
        assertEquals(listOf("hdrPref", activity, "tabs"), trial(true).ids)
    }

    @Test fun unboundLabPinsAreInertAndPairScopedPositionsClearOnProfileDeletion() {
        val id = FriendAlerts.WHO
        val raw = """["tabs","notifFriends"]"""
        prefs.edit().putString("quickSettings@1", raw).putInt(notificationProfileKey("pin:$id", "11"), 2).apply()
        fun trial() = QuickSettings(prefs, "quickSettings@1") { it in known || it == id }
        assertEquals(listOf("tabs"), trial().ids)
        assertEquals(raw, prefs.getString("quickSettings@1", null))
        trial().add(id)
        Settings.forgetPrefs(prefs, "1")
        assertTrue(trial().ids.isEmpty())
        assertFalse(prefs.contains(notificationProfileKey("pin:$id", "1")))
        assertEquals(2, prefs.getInt(notificationProfileKey("pin:$id", "11"), -1))
    }
}
