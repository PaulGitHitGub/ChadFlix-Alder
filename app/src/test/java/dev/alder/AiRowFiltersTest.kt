package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRowFiltersTest {
    private fun item(id: String, year: String? = null, rating: String? = null, vararg genres: String) =
        Meta(JSONObject().put("id", id).put("type", "movie").put("releaseInfo", year)
            .put("imdbRating", rating).put("genres", JSONArray(genres.toList())))

    @Test fun defaultAndResetRestoreTheOriginalProviderOrder() {
        val items = listOf(item("unknown"), item("new", "2025", "8.5"), item("old", "1998", "9.5"))
        val row = AiRowFilters()
        assertFalse(row.active)
        assertEquals(items, row.apply(items))

        row.choice = AiRowFilters.Choice(order = AiRowFilters.Order.IMDB)
        assertTrue(row.active)
        assertEquals(listOf("old", "new", "unknown"), row.apply(items).map { it.id })

        row.choice = AiRowFilters.Choice()
        assertFalse(row.active)
        assertEquals(items, row.apply(items))
    }

    @Test fun genreAndFirstReleaseYearCombineAndOnlyAffectTheirOwnRow() {
        val items = listOf(
            item("first", "2020–2024", "5.0", " Science Fiction "),
            item("other-genre", "2020", "9.0", "Drama"),
            item("other-year", "2019", "9.0", "Sci-Fi"),
            item("last", "2020-", "7.0", "sci-fi"),
            item("unknown-year", null, "9.0", "Sci-Fi"),
            item("unknown-genre", "2020"),
        )
        val row = AiRowFilters()
        val other = AiRowFilters()
        row.choice = AiRowFilters.Choice(genre = "Sci-Fi", year = "2020")
        assertEquals(listOf("first", "last"), row.apply(items).map { it.id })
        assertEquals(items, other.apply(items))
        assertFalse(other.active)

        row.choice = row.choice.copy(order = AiRowFilters.Order.IMDB)
        assertEquals(listOf("last", "first"), row.apply(items).map { it.id })
        row.choice = row.choice.copy(year = "2024")
        assertTrue(row.apply(items).isEmpty())
    }

    @Test fun newestUsesTheStartingYearAndKeepsUnknownYearsLastInProviderOrder() {
        val items = listOf(
            item("missing"),
            item("range", "2021 - 2026"),
            item("bad", "2026 edition"),
            item("tie", "2021"),
            item("newest", "2024"),
        )
        val row = AiRowFilters()
        row.choice = AiRowFilters.Choice(order = AiRowFilters.Order.NEWEST)
        assertEquals(listOf("newest", "range", "tie", "missing", "bad"), row.apply(items).map { it.id })
    }

    @Test fun imdbSortPreservesProviderOrderForTiesAndMissingOrInvalidRatings() {
        val items = listOf(
            item("missing"),
            item("tie-one", rating = "7.5"),
            item("invalid", rating = "N/A"),
            item("highest", rating = "9"),
            item("tie-two", rating = "7.50"),
            item("outside-scale", rating = "11"),
            item("non-finite", rating = "NaN"),
        )
        val row = AiRowFilters()
        row.choice = AiRowFilters.Choice(order = AiRowFilters.Order.IMDB)
        assertEquals(
            listOf("highest", "tie-one", "tie-two", "missing", "invalid", "outside-scale", "non-finite"),
            row.apply(items).map { it.id },
        )
    }
}
