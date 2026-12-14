package dev.alder

import org.junit.Assert.*
import org.junit.Test

class PickerArtTest {
    private val art = PickerArt<String>()
    private val request = art.reset("1")

    @Test fun lateResultsStayWithTheirProfileAndAddKeepsTheBackdrop() {
        assertTrue(art.begin("1"))
        assertFalse(art.begin("1"))
        art.selected = "2"
        assertTrue(art.begin("2"))
        assertFalse(art.complete(request, "1", "first"))
        art.selected = null // Add
        assertFalse(art.complete(request, "2", "second"))
        art.selected = "2"
        assertEquals("second", art["2"])
        assertFalse(art.begin("2"))
        assertEquals("first", art["1"])
    }

    @Test fun reopeningDropsCachedArtAndRejectsOldResultsForTheSameId() {
        assertTrue(art.begin("1"))
        assertTrue(art.complete(request, "1", "first"))
        assertTrue(art.begin("2"))
        val next = art.reset("2")
        assertNull(art["1"])
        assertTrue(art.begin("2"))
        assertFalse(art.complete(request, "2", "old"))
        assertNull(art["2"])
        assertTrue(art.complete(next, "2", "new"))
        assertEquals("new", art["2"])
    }

    @Test fun failureAllowsRetryAndCacheIsBounded() {
        assertTrue(art.begin("1"))
        assertTrue(art.complete(request, "1", null))
        for (id in 1..Profiles.MAX) assertTrue(art.begin(id.toString()))
        assertFalse(art.begin("extra"))
    }
}
