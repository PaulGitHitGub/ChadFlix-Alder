package dev.alder

import java.util.Calendar
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class LetterboxdLandingTest {
    @Test fun coverSamplesKeepTheSupportedLayoutsAndSkipMissingPosters() {
        for ((total, count) in listOf(0 to 0, 1 to 1, 2 to 2, 3 to 2, 4 to 4, 100 to 4)) {
            val available = (1..total).toList()
            val chosen = LetterboxdLanding.pick(available + listOf(-1, -2), Random(19)) { it > 0 }
            assertEquals(count, chosen.size)
            assertTrue(chosen.all { it in available })
            assertEquals(chosen.size, chosen.distinct().size)
        }
    }

    @Test fun calendarDaysKeepUndatedEntriesAndStableOrderWithinEachDay() {
        val clock = Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, 6) }
        fun ago(days: Int) = (clock.clone() as Calendar).apply { add(Calendar.DATE, -days) }.timeInMillis
        val events = listOf("leading" to null, "one" to ago(0), "add" to null, "backdated" to ago(7), "week" to ago(2), "two" to ago(0), "last" to ago(1), "like" to null)
        val days = LetterboxdLanding.days(events, clock.timeInMillis) { it.second }.mapValues { entry -> entry.value.map { it.first } }
        assertEquals(listOf(R.string.lbx_today, R.string.lbx_yesterday, R.string.lbx_this_week, R.string.lbx_earlier), days.keys.toList())
        assertEquals(listOf("leading", "one", "add", "two"), days[R.string.lbx_today])
        assertEquals(listOf("backdated"), days[R.string.lbx_earlier])
        assertEquals(listOf("last", "like"), days[R.string.lbx_yesterday])
    }

    @Test fun aFeedWithOnlyUndatedActivityKeepsItsWireOrder() {
        val source = listOf("Watchlist add", "Like", "Rating")
        assertEquals(mapOf(R.string.lbx_today to source), LetterboxdLanding.days(source, 0L) { null })
    }

    @Test fun groupsKeepUserNamedListsDistinctFromStandardCatalogs() {
        assertEquals(R.string.lbx_yours, LetterboxdLanding.group("letterboxd-liked-films"))
        assertEquals(R.string.lbx_friends_watchlists, LetterboxdLanding.group("letterboxd-watchlist-maya"))
        assertEquals(R.string.lbx_popular_group, LetterboxdLanding.group("letterboxd-top250--rating"))
        assertEquals(R.string.lbx_lists, LetterboxdLanding.group("letterboxd-contributor-123"))
        assertNull(LetterboxdLanding.name("letterboxd-list-123"))
    }
}
