package dev.alder

import java.util.Locale

internal object FriendsBadge {
    fun label(count: Int) = when {
        count <= 0 -> ""
        count > 9 -> "9+"
        else -> "%d".format(Locale.ROOT, count)
    }

    data class Update(val count: Int, val save: String? = null)

    // Stremboxd's first line identifies the friend, action (including the rating) and original date.
    // Keep it verbatim with the title id, independent of local time zone, translated title and review edits.
    fun update(feed: List<Meta>, seen: String?, entered: Boolean): Update {
        if (feed.any { Stremboxd.expired(it.id) || isAddonMessage(it.name) }) return Update(0)
        val keys = feed.mapNotNullTo(linkedSetOf()) { film ->
            if (film.activity?.name == null || film.description == null) null
            else film.id + "\t" + film.description.substringBefore('\n').trim()
        }
        if (keys.isEmpty() && feed.isNotEmpty()) return Update(0)
        val previous = seen?.lineSequence()?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        if (seen != null && !entered) return Update(keys.count { it !in previous })
        // Seed once, then advance only on real row entry. Keep newest first across page churn.
        val save = (keys + previous).take(200).joinToString("\n")
        return Update(0, save.takeUnless { it == seen })
    }
}
