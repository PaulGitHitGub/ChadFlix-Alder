package dev.alder

import org.junit.Assert.*
import org.junit.Test

class WatchlistsTest {
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val alice = Watchlists(prefs, "watchlists@alice")
    private val bob = Watchlists(prefs, "watchlists@bob")
    private val movie = WatchTitle("42", "movie", "Movie", null, "art")
    private val show = WatchTitle("42", "series", "Show", "poster", null)

    @Test fun namesAndMembershipKeepInsertionOrderAcrossReads() {
        assertTrue(alice.create(" First ", movie))
        assertTrue(alice.create("Second"))
        assertFalse(alice.create(" first"))
        assertFalse(alice.create("  "))
        assertFalse(alice.rename("First", "SECOND"))
        assertFalse(alice.rename("First", " "))
        alice.toggle("First", show)
        assertTrue(alice.rename("First", "Both"))
        assertEquals(listOf(Watchlist("Both", listOf(movie, show)), Watchlist("Second", emptyList())), alice.all())
        alice.toggle("Both", movie.copy(name = "Updated"))
        alice.toggle("Both", movie)
        assertEquals(listOf(show, movie), alice.all().first().items)
        alice.delete("Both")
        assertEquals(listOf("Second"), alice.all().map { it.name })
    }

    @Test fun gridPreservesStoredIdsTypesArtworkAndOrder() {
        alice.create("Mixed", movie)
        alice.toggle("Mixed", show)
        val page = alice.all().single().page(0, 0)
        assertEquals(2, page.count)
        assertTrue(page.last)
        assertEquals(listOf(movie, show), page.metas!!.map { WatchTitle(it.id, it.type, it.name, it.poster, it.background) })
        assertTrue(Watchlist("Empty", emptyList()).page(0, 0).metas!!.isEmpty())
    }

    @Test fun gridPagesStartAtTheNextOffsetAndIncludeTheReturningPoster() {
        val list = Watchlist("Long", List(205) { movie.copy(id = it.toString()) })
        val first = list.page(0, 0)
        assertEquals(100, first.metas!!.size)
        assertFalse(first.last)
        val second = list.page(first.nextOffset!!, 0)
        assertEquals("100", second.metas!!.first().id)
        val restored = list.page(0, 201)
        assertEquals("201", restored.metas!!.last().id)
        val last = list.page(restored.nextOffset!!, 201)
        assertEquals(listOf("202", "203", "204"), last.metas!!.map { it.id })
        assertTrue(last.last)
    }

    @Test fun oneRemovalIdentifiesTheGapWithoutConfusingMovieAndSeries() {
        val list = Watchlist("Mixed", listOf(movie, show, movie.copy(id = "last")))
        for (removed in list.items.indices) {
            assertEquals(removed, list.removedIndex(list.copy(items = list.items.filterIndexed { i, _ -> i != removed })))
        }
        assertNull(list.removedIndex(list.copy(items = listOf(show, movie))))
        assertNull(list.removedIndex(list))
    }

    @Test fun heroUsesTheSourceScoreAndFactsAfterSavingAndReopening() {
        val source = Meta(movie.json().put("releaseInfo", "1998").put("description", "Plot")
            .put("genres", org.json.JSONArray(listOf("Drama"))).put("runtime", "120 min")
            .put("poster", "https://example.org/poster?url=https%3A%2F%2Fexample.org%2Ffilm.jpg&rating=4.2"), "films")
        alice.create("Films", movie.withMeta(source))
        val hero = alice.all().single().page(0, 0) { error("Snapshot has its own facts") }.metas!!.single()
        assertEquals("4.2", hero.listScore)
        assertEquals(listOf("1998", "Plot", "2h"), listOf(hero.year, hero.description, hero.runtime))
        assertEquals(listOf("Drama"), hero.genres)
    }

    @Test fun originalFiveFieldWatchlistUsesLocalDetailsWithoutRewritingTheList() {
        val raw = """[{"name":"TV","items":[{"id":"42","type":"series","name":"Saved","poster":"my-art","background":null}]}]"""
        prefs.edit().putString("watchlists@alice", raw).apply()
        val list = alice.all().single()
        val hero = list.page(0, 0) {
            assertEquals(show.id to show.type, it.id to it.type)
            Meta(show.json().put("releaseInfo", "2019").put("imdbRating", "8.1"))
        }.metas!!.single()
        assertEquals(listOf("Saved", "my-art", "2019", "8.1"), listOf(hero.name, hero.poster, hero.year, hero.rating))
        assertEquals(raw, prefs.getString("watchlists@alice", null))
    }

    @Test fun corruptValueRemainsUntilANewListIsSaved() {
        val key = "watchlists@alice"
        for (corrupt in listOf("[", """[{"name":"Weekend"}]""")) {
            prefs.edit().putString(key, corrupt).apply()
            assertTrue(alice.all().isEmpty())
            assertEquals(corrupt, prefs.getString(key, null))
        }
        assertTrue(alice.create("Weekend", movie))
        assertEquals(listOf(Watchlist("Weekend", listOf(movie))), alice.all())
    }

    @Test fun forgettingOneProfilePreservesOtherProfilesLists() {
        alice.create("Weekend", movie)
        bob.create("Weekend", show)
        assertEquals(listOf(movie), alice.all().single().items)
        Settings.forgetPrefs(prefs, "alice")
        assertTrue(alice.all().isEmpty())
        assertEquals(listOf(show), bob.all().single().items)
    }
}
