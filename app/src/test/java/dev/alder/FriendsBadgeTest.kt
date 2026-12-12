package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FriendsBadgeTest {
    private fun film(id: String, event: String = "Watched by Maya on 2026-12-12") =
        Meta(JSONObject().put("id", id).put("name", "Film").put("description", event), Stremboxd.FRIENDS)

    @Test fun firstFeedSeedsAndOnlyEnteringTheRowConsumesNewActivities() {
        val first = listOf(film("tt1"))
        val seed = FriendsBadge.update(first, null, false)
        assertEquals(0, seed.count)
        val feed = first + film("tt2") + film("tt1", "Liked by Maya on 2026-12-12") +
            film("tt1", "Watched by Alex on 2026-12-12") + film("tt1", "Watched by Maya on 2026-12-13")
        val unseen = FriendsBadge.update(feed, seed.save, false)
        assertEquals(4, unseen.count)
        assertNull(unseen.save)
        val read = FriendsBadge.update(feed, seed.save, true)
        assertEquals(0, read.count)
        assertEquals(0, FriendsBadge.update(feed.reversed(), read.save, false).count)
        assertNull(FriendsBadge.update(feed, read.save, true).save)
        assertEquals(1, FriendsBadge.update(feed + film("tt3"), read.save, false).count)
    }

    @Test fun emptyAndExpiredFeedsDoNotResurrectOldCounts() {
        assertEquals("", FriendsBadge.update(emptyList(), null, false).save)
        assertEquals(1, FriendsBadge.update(listOf(film("tt1")), "", false).count)
        assertEquals(FriendsBadge.Update(0), FriendsBadge.update(listOf(film("letterboxd-session-expired")), null, false))
        assertEquals(FriendsBadge.Update(0), FriendsBadge.update(listOf(film("tt1", "Not activity")), null, false))
    }

    @Test fun firstPageChurnKeepsTwoHundredNewestKeysAndIgnoresReviewEdits() {
        val old = (1..100).map { film("tt$it") }
        val first = FriendsBadge.update(old, null, false).save
        val second = FriendsBadge.update((101..200).map { film("tt$it") }, first, true).save
        val latest = FriendsBadge.update(listOf(film("tt201")), second, true).save!!
        assertEquals(200, latest.lines().size)
        assertEquals(1, FriendsBadge.update(old, latest, false).count)
        assertEquals(0, FriendsBadge.update(listOf(film("tt201", "Watched by Maya on 2026-12-12\n\"Great\"")), latest, false).count)
    }

    @Test fun labelsCapOnlyTheDisplayedCount() {
        assertEquals("", FriendsBadge.label(0))
        for (n in 1..9) assertEquals(n.toString(), FriendsBadge.label(n))
        assertEquals("9+", FriendsBadge.label(10))
        val count = FriendsBadge.update((1..25).map { film("tt$it") }, "", false).count
        assertEquals(25, count)
        assertEquals("9+", FriendsBadge.label(count))
    }
}
