package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class FriendsBadgeTest {
    @Test fun unmeasuredBadgeDoesNotExtendTheOppositeEdge() {
        assertEquals(0, FriendsBadge.pillExtension(24, 0, 16, rtl = false))
        assertEquals(0, FriendsBadge.pillExtension(24, 0, 16, rtl = true))
    }

    @Test fun inlineBadgeKeepsItsNearEdgeAndExtendsOnlyTheFarEndOfThePill() {
        fun check(wordEnd: Int, padding: Int, gap: Int, spare: Int, width: Int) {
            val end = wordEnd + padding
            val inset = padding - gap
            val left = FriendsBadge.left(end, inset, width, false)
            val extra = FriendsBadge.pillExtension(inset, width, spare, false)
            assertEquals(wordEnd + gap, left)
            assertEquals(left + width + spare, end + extra)
            assertEquals(1920 - left - width, FriendsBadge.left(1920 - end, inset, width, true))
            assertEquals(-extra, FriendsBadge.pillExtension(inset, width, spare, true))
        }
        // Normal and Large at 1080p, for a digit and the wider 9+.
        check(1444, 32, 8, 16, 32)
        check(1444, 32, 8, 16, 43)
        check(1502, 36, 9, 18, 36)
        check(1502, 36, 9, 18, 49)
        check(1502, 36, 9, 18, 80) // Wider text at a higher system font scale.
    }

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
        val cold = FriendsBadge.update(emptyList(), null, false)
        assertEquals(FriendsBadge.Update(0), cold)
        val seed = FriendsBadge.update((1..12).map { film("tt$it") }, cold.save, false)
        assertEquals(0, seed.count)
        assertNotNull(seed.save)
        assertNull(FriendsBadge.update(emptyList(), seed.save, true).save)
        assertEquals(FriendsBadge.Update(0), FriendsBadge.update(listOf(film("letterboxd-session-expired")), null, false))
        assertEquals(FriendsBadge.Update(0), FriendsBadge.update(listOf(film("tt1", "Not activity")), null, false))
    }

    @Test fun visitKeepsSameDayAndBackdatedPillsAfterTheBadgeClears() {
        val seen = FriendsBadge.update(listOf(film("tt1")), null, false).save
        val feed = listOf(film("tt1"), film("tt2"), film("tt1", "Liked by Maya on 2026-12-01"), film("tt2"))
        assertTrue(FriendsBadge.unseen(feed, null).isEmpty())
        val pills = FriendsBadge.unseen(feed, seen)
        assertEquals(listOf(false, true, true, true), feed.map { FriendsBadge.key(it) in pills })
        assertEquals(2, pills.size)
        assertEquals(pills.size, FriendsBadge.update(feed, seen, false).count)
        val entered = FriendsBadge.update(feed, seen, true)
        assertEquals(0, entered.count)
        assertEquals(pills, FriendsBadge.unseen(feed, seen))
        assertTrue(FriendsBadge.unseen(feed, entered.save).isEmpty())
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
