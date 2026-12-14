package dev.alder

import java.util.Locale

internal object FriendsBadge {
    const val CAP = "9+"

    // Badge's left x, with its near edge inset from the tab's end and mirrored in RTL.
    fun left(tabEnd: Int, inset: Int, width: Int, rtl: Boolean) =
        if (rtl) tabEnd + inset - width else tabEnd - inset

    fun pillExtension(inset: Int, width: Int, gap: Int, rtl: Boolean): Int {
        val extra = (width + gap - inset).coerceAtLeast(0)
        return if (rtl) -extra else extra
    }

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

    private fun keys(feed: List<Meta>): Set<String> =
        if (feed.any { Stremboxd.expired(it.id) || isAddonMessage(it.name) }) emptySet()
        else feed.mapNotNullTo(linkedSetOf(), ::key)

    fun unseen(feed: List<Meta>, seen: String?): Set<String> =
        if (seen == null) emptySet() else keys(feed) - seen.lineSequence().toSet()

    fun update(feed: List<Meta>, seen: String?, entered: Boolean): Update {
        if (seen != null && !entered) return Update(unseen(feed, seen).size)
        val keys = keys(feed)
        if (keys.isEmpty()) return Update(0)
        val previous = seen?.lineSequence()?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        // Seed once, then advance only on real row entry. Keep newest first across page churn.
        val save = (keys + previous).take(200).joinToString("\n")
        return Update(0, save.takeUnless { it == seen })
    }
}
