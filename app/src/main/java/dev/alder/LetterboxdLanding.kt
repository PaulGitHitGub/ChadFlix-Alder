package dev.alder

import java.util.Calendar
import kotlin.random.Random

internal object LetterboxdLanding {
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

    // Keep the manifest's order within each group.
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
