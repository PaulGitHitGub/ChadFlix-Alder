package dev.alder

import java.util.Calendar
import kotlin.random.Random

internal object LetterboxdLanding {
    fun onPage(c: Addon.Catalog, letterboxd: Boolean): Boolean {
        if (c.stremboxdId == null) return !letterboxd
        return letterboxd && !(Stremboxd.variant(c.id) && c.addon.catalogs.any { it.id == c.id.substringBeforeLast("--") })
    }

    /** The On catalogs in Customize Home's order; a profile that saved none gets [byDefault]. */
    fun enabled(catalogs: List<Addon.Catalog>, state: org.json.JSONObject, order: List<String>): List<Addon.Catalog> =
        orderedRows(order, byDefault(catalogs.filter { onPage(it, true) && state.optBoolean(it.id, true) }) { it.id }) { it.id }

    fun friends(id: String) = id.substringBefore("--") == Stremboxd.FRIENDS

    /** Friends Activity, then [groups] in order, each keeping the manifest's order. */
    fun <T> byDefault(items: List<T>, id: (T) -> String) = items.sortedBy { id(it).let { i -> if (friends(i)) -1 else groups.indexOf(group(i)) } }

    /** [order] split at Friends Activity: the lists above its row, then those below (all of them when it's Off). */
    fun <T> aroundFriends(order: List<T>, id: (T) -> String): List<List<T>> {
        val at = order.indexOfFirst { friends(id(it)) }
        return listOf(order.take(maxOf(at, 0)), order.drop(at + 1))
    }

    /** Lists in [order], one rail per run of lists from the same group, under that group's name. */
    fun <T> rails(order: List<T>, id: (T) -> String): List<Pair<Int, List<T>>> {
        val rails = mutableListOf<Pair<Int, MutableList<T>>>()
        for (item in order) group(id(item)).let { g -> if (rails.lastOrNull()?.first == g) rails.last().second += item else rails += g to mutableListOf(item) }
        return rails
    }

    fun group(id: String): Int = when (val base = id.substringBefore("--")) {
        "letterboxd-popular", "letterboxd-top250" -> R.string.lbx_popular_group
        "letterboxd-watchlist", "letterboxd-diary", "letterboxd-liked", "letterboxd-liked-films",
        "letterboxd-recommended" -> R.string.lbx_yours
        else -> when {
            base.startsWith("letterboxd-watchlist-") -> R.string.lbx_friends_watchlists
            else -> R.string.lbx_lists
        }
    }

    fun name(id: String): Int? = when (id) {
        Stremboxd.FRIENDS -> R.string.lbx_friends_activity
        "letterboxd-watchlist" -> R.string.lbx_watchlist
        "letterboxd-diary" -> R.string.lbx_diary
        "letterboxd-liked", "letterboxd-liked-films" -> R.string.lbx_liked_films
        "letterboxd-recommended" -> R.string.lbx_recommended
        "letterboxd-popular" -> R.string.lbx_popular_week
        "letterboxd-top250" -> R.string.lbx_top250
        else -> null
    }

    // The groups' order until Customize Home saves one.
    val groups = listOf(R.string.lbx_yours, R.string.lbx_friends_watchlists, R.string.lbx_lists, R.string.lbx_popular_group)

    /** Calendar arithmetic also keeps Yesterday correct across a daylight-saving change. */
    fun <T> days(items: List<T>, today: Long, day: (T) -> Long?): Map<Int, List<T>> {
        val calendar = Calendar.getInstance().apply { timeInMillis = today }
        val offset = (calendar.get(Calendar.DAY_OF_WEEK) - calendar.firstDayOfWeek + 7) % 7
        calendar.add(Calendar.DATE, -offset)
        val week = calendar.timeInMillis
        calendar.timeInMillis = today
        calendar.add(Calendar.DATE, -1)
        val yesterday = calendar.timeInMillis
        var date = items.firstNotNullOfOrNull(day) ?: today
        val groups = items.groupBy {
            date = day(it) ?: date
            when {
                date >= today -> R.string.lbx_today
                date >= yesterday -> R.string.lbx_yesterday
                date >= week -> R.string.lbx_this_week
                else -> R.string.lbx_earlier
            }
        }
        return listOf(R.string.lbx_today, R.string.lbx_yesterday, R.string.lbx_this_week, R.string.lbx_earlier)
            .mapNotNull { id -> groups[id]?.let { id to it } }.toMap()
    }

    /** All Activity's Action list (design 1B), in its order. */
    val actions = listOf(R.string.lbx_rated, R.string.card_watched, R.string.lbx_reviewed, R.string.lbx_liked, R.string.lbx_watchlisted)

    /** Rated: has stars, so a review with stars counts too. Liked: has a heart. The others: the entry's own action. */
    fun matches(a: Stremboxd.Activity?, action: Int) = when (action) {
        R.string.lbx_rated -> a?.stars != null
        R.string.lbx_liked -> a?.liked == true
        R.string.lbx_reviewed -> a?.review != null
        R.string.card_watched -> a?.action == Stremboxd.Action.WATCHED
        else -> a?.action == Stremboxd.Action.WATCHLIST
    }

    /**
     * All Activity's day rows: [days] of the whole feed (an undated entry keeps the day it sits under), then only the
     * entries by one of [friends] that match one of [actions] (an empty set is All). Oldest First turns the rows round,
     * Earlier first, and each row's films with them.
     */
    fun <T> activityRows(items: List<T>, today: Long, friends: Set<String>, actions: Set<Int>, oldest: Boolean,
                         activity: (T) -> Stremboxd.Activity?): List<Pair<Int, List<T>>> {
        val rows = days(items, today) { activity(it)?.day }.mapNotNull { (day, films) ->
            films.filter { film ->
                val a = activity(film)
                (friends.isEmpty() || a?.name?.let(friends::contains) == true) && (actions.isEmpty() || actions.any { matches(a, it) })
            }.takeIf { it.isNotEmpty() }?.let { day to if (oldest) it.reversed() else it }
        }
        return if (oldest) rows.reversed() else rows
    }

    /** The entry tile's count: Today, Yesterday and This Week together; null when the add-on sends no dates. */
    fun <T> thisWeek(items: List<T>, today: Long, day: (T) -> Long?): Int? =
        if (items.none { day(it) != null }) null else days(items, today, day).filterKeys { it != R.string.lbx_earlier }.values.sumOf { it.size }

    // Uniform reservoir sampling, bounded to four entries even for a large first page.
    fun <T> pick(items: List<T>, random: Random = Random.Default, hasPoster: (T) -> Boolean): List<T> {
        val result = ArrayList<T>(4)
        var seen = 0
        for (film in items) if (hasPoster(film)) {
            seen++
            if (seen <= 4) result.add(film) else {
                val index = random.nextInt(seen)
                if (index < 4) result[index] = film
            }
        }
        result.shuffle(random)
        return if (result.size == 3) result.take(2) else result
    }
}
