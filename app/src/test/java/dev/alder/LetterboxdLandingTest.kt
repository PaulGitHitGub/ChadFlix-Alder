package dev.alder

import java.util.Calendar
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class LetterboxdLandingTest {
    private fun catalogs(addon: String, vararg ids: String): List<Addon.Catalog> {
        val rows = org.json.JSONArray()
        for (id in ids) rows.put(org.json.JSONObject().put("id", id).put("type", "movie").put("name", "Same Name"))
        return Addon(org.json.JSONObject().put("manifest", org.json.JSONObject().put("id", addon).put("catalogs", rows))).catalogs
    }

    @Test fun moviesExcludeStremboxdAndFoldedVariantsStayHidden() {
        val lbx = catalogs("community.stremboxd", "letterboxd-watchlist", "letterboxd-watchlist--shuffle")
        val movie = catalogs("other", "letterboxd-watchlist").single()
        assertEquals(listOf(movie), (lbx + movie).filter { LetterboxdLanding.onPage(it, false) })
        assertEquals(lbx.take(1), (lbx + movie).filter { LetterboxdLanding.onPage(it, true) })
    }

    @Test fun landingUsesEnabledCatalogIdsInExactlyTheSavedOrder() {
        val ids = listOf("letterboxd-watchlist", Stremboxd.FRIENDS, "letterboxd-diary", "letterboxd-liked", "letterboxd-popular")
        val source = catalogs("community.stremboxd", *ids.toTypedArray())
        val settings = org.json.JSONObject().put(ids[0], false)
        val saved = listOf(ids[4], ids[3], ids[2], ids[1])
        assertEquals(saved, LetterboxdLanding.enabled(source, settings, saved).map { it.id })
        assertTrue(LetterboxdLanding.enabled(source, settings.put(ids[1], false), saved).none { it.id == Stremboxd.FRIENDS })
    }

    @Test fun nothingSavedKeepsFriendsFirstThenTheGroupsInManifestOrder() {
        val manifest = listOf("letterboxd-popular", "letterboxd-list-1", "letterboxd-watchlist", "letterboxd-watchlist-maya",
            Stremboxd.FRIENDS, "letterboxd-diary", "letterboxd-top250")
        val expected = listOf(Stremboxd.FRIENDS, "letterboxd-watchlist", "letterboxd-diary", "letterboxd-watchlist-maya",
            "letterboxd-list-1", "letterboxd-popular", "letterboxd-top250")
        assertEquals(expected, LetterboxdLanding.byDefault(manifest) { it })
        val enabled = LetterboxdLanding.enabled(catalogs("community.stremboxd", *manifest.toTypedArray()), org.json.JSONObject(), emptyList())
        assertEquals(expected, enabled.map { it.id })
        // The default gives today's screen: Friends Activity's row, then one rail per group.
        val (above, below) = LetterboxdLanding.aroundFriends(expected) { it }
        assertEquals(emptyList<String>(), above)
        assertEquals(listOf(R.string.lbx_yours, R.string.lbx_friends_watchlists, R.string.lbx_lists, R.string.lbx_popular_group),
            LetterboxdLanding.rails(below) { it }.map { it.first })
    }

    @Test fun interleavedGroupsRepeatTheirRailsAndFriendsActivitySplitsThem() {
        val order = listOf("letterboxd-watchlist", "letterboxd-top250", "letterboxd-diary", "letterboxd-liked", Stremboxd.FRIENDS, "letterboxd-popular")
        val (above, below) = LetterboxdLanding.aroundFriends(order) { it }
        assertEquals(listOf(R.string.lbx_yours to listOf("letterboxd-watchlist"), R.string.lbx_popular_group to listOf("letterboxd-top250"),
            R.string.lbx_yours to listOf("letterboxd-diary", "letterboxd-liked")), LetterboxdLanding.rails(above) { it })
        assertEquals(listOf(R.string.lbx_popular_group to listOf("letterboxd-popular")), LetterboxdLanding.rails(below) { it })
        // Last: every list above its row. Off: none above, all below.
        assertEquals(listOf(order - Stremboxd.FRIENDS, emptyList()),
            LetterboxdLanding.aroundFriends(order - Stremboxd.FRIENDS + Stremboxd.FRIENDS) { it })
        assertEquals(listOf(emptyList(), order - Stremboxd.FRIENDS), LetterboxdLanding.aroundFriends(order - Stremboxd.FRIENDS) { it })
    }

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

    // All Activity's filters (design 1B): friends OR'd, actions OR'd, the two AND'd; empty is All.
    private val clock = Calendar.getInstance().apply { clear(); set(2026, Calendar.NOVEMBER, 6) }
    private fun ago(days: Int) = (clock.clone() as Calendar).apply { add(Calendar.DATE, -days) }.timeInMillis
    private fun entry(id: String, name: String, action: Stremboxd.Action?, stars: String? = null, liked: Boolean = false,
                      day: Long? = null, review: String? = null) = id to Stremboxd.Activity(name, action, stars, liked, day, review)
    private val feed = listOf(
        entry("review", "micmic64", Stremboxd.Action.RATED, "★★★★", day = ago(0), review = "Grief as a shimmer"),
        entry("rated", "theo_k", Stremboxd.Action.RATED, "★★★½", liked = true, day = ago(0)),
        entry("watchlist", "bennyb", Stremboxd.Action.WATCHLIST, day = ago(0)),
        entry("watched", "theo_k", Stremboxd.Action.WATCHED, day = ago(1)),
        entry("liked", "micmic64", Stremboxd.Action.LIKED, liked = true), // undated: under Yesterday, as the entry above it
        entry("starless", "bennyb", Stremboxd.Action.WATCHED, day = ago(9), review = "No stars, still a review"),
    )
    private fun rows(friends: Set<String> = emptySet(), actions: Set<Int> = emptySet(), oldest: Boolean = false) =
        LetterboxdLanding.activityRows(feed, clock.timeInMillis, friends, actions, oldest) { it.second }.map { (day, films) -> day to films.map { it.first } }

    @Test fun allActivityFiltersAndAcrossFriendAndActionAndOrWithinEach() {
        assertEquals(listOf(R.string.lbx_today to listOf("review", "rated")), rows(setOf("micmic64", "theo_k"), setOf(R.string.lbx_rated)))
        assertEquals(listOf(R.string.lbx_today to listOf("rated"), R.string.lbx_yesterday to listOf("watched", "liked")),
            rows(setOf("theo_k", "micmic64"), setOf(R.string.lbx_liked, R.string.card_watched)))
        assertEquals(listOf(R.string.lbx_today to listOf("watchlist")), rows(actions = setOf(R.string.lbx_watchlisted)))
    }

    @Test fun ratedCountsAReviewWithStarsAndReviewedAnyReview() {
        assertEquals(listOf(R.string.lbx_today to listOf("review", "rated")), rows(actions = setOf(R.string.lbx_rated)))
        assertEquals(listOf(R.string.lbx_today to listOf("review"), R.string.lbx_earlier to listOf("starless")), rows(actions = setOf(R.string.lbx_reviewed)))
    }

    @Test fun allIsTheWholeFeedNewestFirstAndOldestFirstTurnsRowsAndFilmsRound() {
        val all = LetterboxdLanding.days(feed, clock.timeInMillis) { it.second.day }.map { (day, films) -> day to films.map { it.first } }
        assertEquals(all, rows())
        assertEquals(listOf(R.string.lbx_earlier to listOf("starless"), R.string.lbx_yesterday to listOf("liked", "watched"),
            R.string.lbx_today to listOf("watchlist", "rated", "review")), rows(oldest = true))
    }

    @Test fun noMatchIsAnEmptyResultAndTheTileCountsThisWeekOnlyWithDates() {
        assertEquals(emptyList<Pair<Int, List<String>>>(), rows(setOf("bennyb"), setOf(R.string.lbx_rated)))
        assertEquals(5, LetterboxdLanding.thisWeek(feed, clock.timeInMillis) { it.second.day })
        assertNull(LetterboxdLanding.thisWeek(listOf("a", "b"), clock.timeInMillis) { null })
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
