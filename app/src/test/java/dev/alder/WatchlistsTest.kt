package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WatchlistsTest {
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val alice = Watchlists(prefs, "watchlists@alice")
    private val bob = Watchlists(prefs, "watchlists@bob")
    private val movie = WatchTitle("42", "movie", "Movie", null, "art")
    private val show = WatchTitle("42", "series", "Show", "poster", null)

    private val season = SavedPart("tt123", 2, count = 10, showPoster = "show").let {
        WatchTitle(it.id, "series", "Show", "season", "season", "2025", description = "Season story", part = it)
    }
    private val episode = SavedPart("tt123", 2, 4, "addon:74", "Woe’s Hollow", showPoster = "show").let {
        WatchTitle(it.id, "series", "Show", "still", "still", "2025", "54", description = "Story", part = it)
    }

    @Test fun partLikesUseCanonicalIdsAndStayLocalNewestFirst() {
        assertEquals("tt123:2", season.id)
        assertEquals("tt123:2:4", episode.id)
        assertEquals("tmdb:123:0:7", SavedPart("tmdb:123", 0, 7).id)
        assertFalse(season.matches(episode))
        assertFalse(episode.matches(show.copy(id = "tmdb:123", year = "2025")))
        assertTrue(alice.toggleLike(season))
        assertTrue(alice.toggleLike(episode))
        assertEquals(listOf(episode, season), Watchlists(prefs, "watchlists@alice").likes())
        assertTrue(bob.likes().isEmpty())
        assertFalse(alice.toggleLike(episode.copy(name = "New name")))
        assertEquals(listOf(season), alice.likes())
        assertTrue(bob.toggleLike(episode))
        alice.create("TV", season)
        Settings.forgetPrefs(prefs, "alice")
        assertTrue(alice.likes().isEmpty())
        assertTrue(alice.all().isEmpty())
        assertEquals(listOf(episode), bob.likes())
    }

    @Test fun spoilerSettingFollowsTheSpecificEpisodeAcrossCardsHeroAndCover() {
        val state = JSONObject().put("video_id", "addon:74").put("timeOffset", 1).put("duration", 300000)
        val entries = mapOf("tt123" to JSONObject().put("type", "series").put("state", state))
        assertTrue(episode.spoils(true, emptyMap(), emptySet()))
        assertTrue(episode.spoils(true, entries, emptySet())) // next-up marker
        assertFalse(season.spoils(true, entries, emptySet()))
        assertFalse(episode.spoils(false, entries, emptySet()))
        assertFalse(episode.spoils(true, entries, setOf("tt123:2:4")))
        state.put("timeOffset", 45000)
        assertFalse(episode.spoils(true, entries, emptySet()))
        state.put("video_id", "addon:75")
        assertTrue(episode.spoils(true, entries, emptySet()))
        val film = movie.copy(poster = "film")
        val cover = Watchlist("TV", listOf(movie, season, episode, film, show, episode)).cover()
        assertEquals(listOf(season, episode, film, show), cover)
    }

    @Test fun oldDataSurvivesAddingAndRemovingParts() {
        val raw = """[{"name":"TV","items":[{"id":"tt123","type":"series","name":"Show","poster":"poster","background":null,
            "description":"Plot","releaseInfo":"2025","genres":["Drama"],"runtime":"47 min","imdbRating":"8","letterboxdScore":"4"}]}]"""
        prefs.edit().putString("watchlists@alice", raw).apply()
        val before = Watchlist("TV", listOf(WatchTitle("tt123", "series", "Show", "poster", null,
            "2025", "47 min", listOf("Drama"), "Plot", "4", "8")))
        assertEquals(before, alice.all().single())
        assertTrue(alice.likes().isEmpty())
        assertEquals(raw, prefs.getString("watchlists@alice", null))
        alice.toggle("TV", episode)
        alice.toggle("TV", season)
        val mixed = alice.all().single().ordered("recent")
        assertEquals(R.plurals.saved_items, mixed.countLabel)
        assertEquals(listOf(before.items.single(), season, episode), mixed.items)
        assertEquals(mapOf(R.string.section_titles to 1, R.string.section_seasons to 1, R.string.section_episodes to 1), mixed.sectionCounts())
        assertEquals(episode, mixed.page(0, 0).metas!!.last().savedPart)
        alice.toggle("TV", season)
        alice.toggle("TV", episode)
        assertEquals(before, alice.all().single())
        assertEquals(R.plurals.saved_titles, alice.all().single().countLabel)
    }

    @Test fun markingASeasonPreservesOtherTicksAndTheShowLike() {
        val entry = Library.newItem("tt123", "series", "Show", null)
        val videos = listOf(1, 2, 2, 3).mapIndexed { i, s -> Video("addon:$i", "", s, i + 1, null, null, null) }
        Library.markEpisode(entry, videos, videos.first())
        Library.markSeason(entry, videos, 2, true)
        assertEquals(setOf("addon:0", "addon:1", "addon:2"), Library.watched(entry, videos))
        assertEquals("addon:3", Library.savedVideoId(entry))
        assertFalse(Library.inList(entry))
        Library.markSeason(entry, videos, 2, false)
        assertEquals(setOf("addon:0"), Library.watched(entry, videos))
        assertEquals("addon:1", Library.savedVideoId(entry))
    }

    @Test fun mixedRemovalStaysInsideSectionAndSortsWithinIt() {
        val third = season.copy(id = "tt123:3", part = SavedPart("tt123", 3), year = "2026")
        val list = Watchlist("TV", listOf(season, episode, third, movie)).ordered("year")
        assertEquals(listOf(movie, third, season, episode), list.items)
        val updated = list.copy(items = list.items - season)
        assertEquals(1, list.neighbor(2, updated))
        assertEquals(2, list.neighbor(3, updated))
        assertEquals(1, list.neighbor(1, list.copy(items = list.items - third)))
        assertTrue(Watchlist("TV", listOf(episode)).mixed)
    }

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
        val hero = alice.all().single().page(0, 0).metas!!.single()
        assertEquals("4.2", hero.listScore)
        assertEquals(listOf("1998", "Plot", "2h"), listOf(hero.year, hero.description, hero.runtime))
        assertEquals(listOf("Drama"), hero.genres)
    }

    @Test fun originalFiveFieldWatchlistShowsStoredFieldsWithoutRewritingTheList() {
        val raw = """[{"name":"TV","items":[{"id":"42","type":"series","name":"Saved","poster":"my-art","background":null}]}]"""
        prefs.edit().putString("watchlists@alice", raw).apply()
        val list = alice.all().single()
        val hero = list.page(0, 0).metas!!.single()
        assertEquals(listOf("42", "series", "Saved", "my-art"), listOf(hero.id, hero.type, hero.name, hero.poster))
        assertNull(hero.year)
        assertNull(hero.rating)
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

    /** My Lists saves its list names per profile for Customize Home; a reused profile number must not find the old ones. */
    @Test fun forgettingOneProfileForgetsItsListNames() {
        prefs.edit().putString("$MY_LISTS_NAMES@1", "{}").putString("$MY_LISTS_NAMES@11", "{}").apply()
        Settings.forgetPrefs(prefs, "1")
        assertFalse(prefs.contains("$MY_LISTS_NAMES@1"))
        assertTrue(prefs.contains("$MY_LISTS_NAMES@11"))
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
