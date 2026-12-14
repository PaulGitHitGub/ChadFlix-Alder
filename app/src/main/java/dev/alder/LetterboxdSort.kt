package dev.alder

/** A direction is one exact genre key, including on later pages. Null asks for the list's own order. */
internal class LetterboxdSort(val key: String?, val button: Int, val word: Int = 0)
internal class LetterboxdSortRow(val label: Int, val choices: List<LetterboxdSort>)

/** In menu order, independent of manifest order. An empty menu hides the pill. */
internal fun letterboxdSortRows(id: String, offered: List<String>): List<LetterboxdSortRow> {
    val base = id.substringBefore("--")
    if (base == "letterboxd-popular") return emptyList()
    val rows = mutableListOf(LetterboxdSortRow(R.string.lbx_list_order, listOf(LetterboxdSort(null, R.string.lbx_list_order))))
    fun row(label: Int, vararg options: LetterboxdSort) {
        val available = options.filter { it.key in offered }
        if (available.isNotEmpty()) rows += LetterboxdSortRow(label, available)
    }
    row(R.string.lbx_sort_length, LetterboxdSort("Shortest", R.string.lbx_sort_shortest, R.string.lbx_sort_shortest),
        LetterboxdSort("Longest", R.string.lbx_sort_longest, R.string.lbx_sort_longest))
    row(R.string.lbx_sort_rating, LetterboxdSort("Average Rating (High)", R.string.lbx_highest_rated, R.string.lbx_highest),
        LetterboxdSort("Average Rating (Low)", R.string.lbx_lowest_rated, R.string.lbx_lowest))
    row(R.string.lbx_sort_release, LetterboxdSort("Release Date (Newest)", R.string.lbx_newest_release, R.string.lbx_newest),
        LetterboxdSort("Release Date (Oldest)", R.string.lbx_oldest_release, R.string.lbx_oldest))
    row(R.string.list_sort_name, LetterboxdSort("Film Name", R.string.list_sort_name))
    if (!id.startsWith("letterboxd-contributor-") || Stremboxd.variant(id))
        row(R.string.lbx_sort_popular, LetterboxdSort("Popularity", R.string.lbx_sort_popular))
    if (base == "letterboxd-watched")
        row(R.string.lbx_sort_watched, LetterboxdSort("Recently Added", R.string.lbx_recently_watched, R.string.lbx_newest),
            LetterboxdSort("Oldest Added", R.string.lbx_first_watched, R.string.lbx_oldest))
    else if (base == "letterboxd-watchlist" || base.startsWith("letterboxd-watchlist-"))
        row(R.string.lbx_sort_added, LetterboxdSort("Recently Added", R.string.list_sort_recent, R.string.lbx_newest),
            LetterboxdSort("Oldest Added", R.string.lbx_sort_oldest, R.string.lbx_oldest))
    return if (rows.size > 1) rows else emptyList()
}

/** Only the open dialog owns a preview. Moving focus or opening a new dialog discards it. */
internal class LetterboxdSortMenu(val rows: List<LetterboxdSortRow>, val applied: String?) {
    val checked = rows.indexOfFirst { row -> row.choices.any { it.key == applied } }
    private var flipped = -1
    fun focus(index: Int) { if (index != flipped) flipped = -1 }
    fun flip(index: Int) { flipped = if (flipped == index || rows[index].choices.size == 1) -1 else index }
    fun choice(index: Int, focused: Boolean = true): LetterboxdSort {
        val options = rows[index].choices
        val second = options.size == 2 && options[1].key == applied
        return if (second xor (focused && index == flipped)) options.last() else options.first()
    }
}
