package dev.alder

import java.util.Locale

internal object FriendsBadge {
    const val CAP = "9+"

    fun label(count: Int) = when {
        count <= 0 -> ""
        count > 9 -> CAP
        else -> "%d".format(Locale.ROOT, count)
    }

    data class Update(val count: Int, val save: String? = null)

    // Stremboxd's first line identifies the friend, action (including the rating) and original date.
    // Keep it verbatim with the title id, independent of local time zone, translated title and review edits.
    fun key(film: Meta): String? = if (film.activity?.name == null || film.description == null) null
        else film.id + "\t" + film.description.substringBefore('\n').trim()

    fun keys(feed: List<Meta>): Set<String> =
        if (feed.any { Stremboxd.expired(it.id) || isAddonMessage(it.name) }) emptySet()
        else feed.mapNotNullTo(linkedSetOf(), ::key)

    fun unseen(feed: List<Meta>, seen: String?): Set<String> =
        if (seen == null) emptySet() else keys(feed) - seen.lineSequence().toSet()

    // The cache queue can finish a refresh before main has saved the preceding row visit.
    // Only redo the small set comparison if that marker changed. Never rescan the feed on main.
    class Pending(feed: List<Meta>, private val seen: String?, private val entered: Boolean) {
        private val keys = FriendsBadge.keys(feed)
        private val prepared = calculate(keys, seen, entered)
        fun resolve(current: String?) = if (current == seen) prepared else calculate(keys, current, entered)
    }

    private fun calculate(keys: Set<String>, seen: String?, entered: Boolean): Update {
        if (keys.isEmpty()) return Update(0)
        val previous = seen?.lineSequence()?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        if (seen != null && !entered) return Update(keys.count { it !in previous })
        // Seed once, then advance only on real row entry. Keep newest first across page churn.
        val save = (keys + previous).take(200).joinToString("\n")
        return Update(0, save.takeUnless { it == seen })
    }
}
