package dev.alder

import org.junit.Assert.*
import org.junit.Test

class LetterboxdSortTest {
    private val offered = listOf("Recently Added", "Oldest Added", "Popularity", "Film Name", "Shuffle", "Popularity (Week)",
        "Popularity (Month)", "Average Rating (Low)", "Average Rating (High)", "Release Date (Oldest)",
        "Release Date (Newest)", "Longest", "Shortest", "Your Rating (High)", "Drama")
    private val six = listOf(R.string.lbx_list_order, R.string.lbx_sort_length, R.string.lbx_sort_rating,
        R.string.lbx_sort_release, R.string.list_sort_name, R.string.lbx_sort_popular)
    private fun rows(id: String, options: List<String> = offered) = letterboxdSortRows("letterboxd-$id", Stremboxd.sorts(options))

    @Test fun catalogueAndManifestDecideRows() {
        for (id in listOf("top250", "list-horror", "liked-films", "diary", "list-horror--shuffle"))
            assertEquals(id, six, rows(id).map { it.label })
        for (id in listOf("watchlist", "watchlist-amy", "watchlist-amy--not-watched"))
            assertEquals(id, six + R.string.lbx_sort_added, rows(id).map { it.label })
        assertEquals(six + R.string.lbx_sort_watched, rows("watched").map { it.label })
        assertEquals(six.dropLast(1), rows("contributor-123").map { it.label })
        assertEquals(six, rows("contributor-123--rating").map { it.label })
        assertEquals(listOf(six[0], six[4]), rows("recommended", listOf("Film Name", "Drama")).map { it.label })
        assertTrue(rows("popular").isEmpty())
        assertTrue(rows("popular--not-watched").isEmpty())
        assertTrue(rows("top250", listOf("Recently Added", "Shuffle", "Popularity (Month)", "Popularity (Week)")).isEmpty())
    }

    @Test fun exactWireKeysAndButtonWordsInBothDirections() {
        val menu = LetterboxdSortMenu(rows("watchlist"), null)
        assertEquals(0, menu.checked)
        assertEquals(listOf(null, "Shortest", "Average Rating (High)", "Release Date (Newest)", "Film Name", "Popularity",
            "Recently Added"), menu.rows.indices.map { menu.choice(it).key })
        assertEquals(listOf(R.string.lbx_list_order, R.string.lbx_sort_shortest, R.string.lbx_highest_rated,
            R.string.lbx_newest_release, R.string.list_sort_name, R.string.lbx_sort_popular, R.string.list_sort_recent),
            menu.rows.indices.map { menu.choice(it).button })
        val reversed = menu.rows.indices.map { menu.flip(it); menu.choice(it) }
        assertEquals(listOf(null, "Longest", "Average Rating (Low)", "Release Date (Oldest)", "Film Name", "Popularity",
            "Oldest Added"), reversed.map { it.key })
        assertEquals(listOf(R.string.lbx_list_order, R.string.lbx_sort_longest, R.string.lbx_lowest_rated,
            R.string.lbx_oldest_release, R.string.list_sort_name, R.string.lbx_sort_popular, R.string.lbx_sort_oldest),
            reversed.map { it.button })
        val watched = rows("watched").last().choices
        assertEquals(listOf("Recently Added", "Oldest Added"), watched.map { it.key })
        assertEquals(listOf(R.string.lbx_recently_watched, R.string.lbx_first_watched), watched.map { it.button })
    }

    @Test fun movingOrBackingOutDiscardsPreviewAndReopensOnAppliedDirection() {
        val applied = "Release Date (Oldest)"
        val menu = LetterboxdSortMenu(rows("top250"), applied)
        assertEquals(3, menu.checked)
        menu.flip(3)
        assertEquals("Release Date (Newest)", menu.choice(3).key)
        assertEquals(applied, menu.choice(3, focused = false).key)
        assertEquals(applied, menu.applied)
        menu.focus(4)
        menu.focus(3)
        assertEquals(applied, menu.choice(3).key)
        menu.flip(1)
        assertEquals("Longest", menu.choice(1).key)
        val reopened = LetterboxdSortMenu(menu.rows, menu.applied)
        assertEquals(3, reopened.checked)
        assertEquals("Shortest", reopened.choice(1).key)
        assertEquals(applied, reopened.choice(3).key)
    }

    @Test fun failedDirectionsLeaveOneChoiceThenNoRow() {
        val menu = LetterboxdSortMenu(rows("top250", offered - "Shortest"), null)
        assertEquals("Longest", menu.rows[1].choices.single().key)
        menu.flip(1)
        assertEquals(R.string.lbx_sort_longest, menu.choice(1).word)
        assertEquals(six - R.string.lbx_sort_length, rows("top250", offered - "Shortest" - "Longest").map { it.label })
    }
}
