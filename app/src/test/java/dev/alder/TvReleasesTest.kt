package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.io.path.createTempDirectory

class TvReleasesTest {
    private val now = System.currentTimeMillis()
    private val today = LocalDate.ofEpochDay(localEpochDay(now))
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val episode = TvEpisode("tt2", 2, "Show", "/show.jpg", 2, 3, "After", today)
    private fun show(id: String = "tt2", age: Long = 0) = Library.newItem(id, "series", "Show", null).apply {
        state.put("video_id", "$id:2:2").put("timeOffset", 12000)
            .put("lastWatched", Instant.ofEpochMilli(now - age * CinemaOnly.DAY_MS).toString())
    }

    @Test fun recentProgressIncludingTemporaryAndCaughtUpButNotJustSavedMutedRemovedOrStale() {
        fun eligible(item: JSONObject) = watchingShows(listOf(item), now).isNotEmpty()
        assertTrue(eligible(show(age = 90)))
        assertTrue(eligible(show("tmdb:2")))
        assertTrue(eligible(show().apply { state.put("timeOffset", 0).put("timesWatched", 1) }))
        assertFalse(eligible(show(age = 91)))
        assertFalse(eligible(show(age = -1)))
        assertFalse(eligible(show().apply { state.put("lastWatched", "yesterday") }))
        assertFalse(eligible(show().apply { state.put("timeOffset", 0) }))
        assertFalse(eligible(show().apply { state.put("noNotif", true) }))
        assertFalse(eligible(show().put("temp", false)))
        assertFalse(eligible(show().put("type", "movie")))
        assertFalse(eligible(show().apply { state.put("video_id", "tt7:2:2") }))
    }

    @Test fun onlyEpisodesAfterTheWatchPointOrAnUnstartedPendingEpisode() {
        val watch = watchingShows(listOf(show()), now).single()
        assertTrue(watch.newToViewer(episode))
        assertFalse(watch.newToViewer(episode.copy(day = today.minusDays(1))))
        assertFalse(watch.newToViewer(episode.copy(number = 2)))
        assertTrue(watch.copy(pending = true).newToViewer(episode.copy(number = 2)))
        assertFalse(watch.newToViewer(episode.copy(season = 1)))
        assertTrue(watch.newToViewer(episode.copy(season = 3, number = 1)))
    }

    @Test fun offStopsBeforeBatchAndIsIndependentOfOtherProfilesAndFilmCooldown() {
        assertTrue(episodeCheckDue(prefs, "1", now))
        prefs.edit().putBoolean("episodeAlerts@1", false).apply()
        assertFalse(episodeCheckDue(prefs, "1", now))
        assertTrue(episodeCheckDue(prefs, "2", now))
        prefs.edit().putLong("$NOTIFY_KEY:batch@2", now).apply()
        assertFalse(episodeCheckDue(prefs, "2", now + SIX_HOURS - 1))
        assertTrue(episodeCheckDue(prefs, "2", now + SIX_HOURS))
        Settings.forgetPrefs(prefs, "1")
        assertTrue(episodeCheckDue(prefs, "1", now))
        assertFalse(episodeCheckDue(prefs, "2", now))
    }

    @Test fun onceAcrossAliasesReadDismissalAndRestartPerProfileAndNeverAMovieProbe() {
        val other = episode.copy(number = 4)
        val found = listOf(episode, episode.copy(show = "tmdb:2"), other)
        fun store(id: String) = NotifyStore(prefs, "$NOTIFY_KEY@$id")
        val first = store("1")
        val film = NotifyFilm("tt2", "Movie", now)
        val list = NotifyList(listOf(film)).withEpisodes(found, now)
        assertEquals(2, list.unread)
        assertEquals(listOf(film), list.due(now, today.toEpochDay()))
        assertTrue(first.write(list.readEpisode(episode.key).readEpisode(other.key, remove = true)))
        val back = store("1").list!!
        assertEquals(0, back.unread)
        assertEquals(back, back.withEpisodes(found, now + SIX_HOURS))
        assertEquals(episode, back.sorted().first().episode)
        assertEquals(2, back.sorted().size)
        assertEquals(2, store("2").list!!.withEpisodes(found, now).unread)
        assertEquals(NotifyList(listOf(film)), back.withEpisodes(emptyList(), now + 31 * CinemaOnly.DAY_MS))
    }

    private val title = WatchTitle("tt2", "series", "Show", "https://image.tmdb.org/t/p/w342/show.jpg", null)

    @Test fun followIsFutureOnlyEvenWithNoLibraryAndTheMasterOff() {
        val list = NotifyList().toggleShow(title, "tmdb:2", watching = false, now)
        prefs.edit().putBoolean("episodeAlerts@1", false).apply()
        assertTrue(episodeCheckDue(prefs, "1", now, list.shows.any { !it.muted }))
        val target = list.targets(emptyList(), false, now).single()
        assertFalse(target.accepts(episode.copy(day = today.minusDays(1))))
        assertFalse(target.accepts(episode))
        assertTrue(target.accepts(episode.copy(day = today.plusDays(1))))
        assertEquals("tt2", list.targets(listOf(show("tt3")), false, now).single().id)
        assertTrue(list.toggleShow(title, null, watching = true, now).targets(emptyList(), false, now).isEmpty())
    }

    @Test fun watchingAndFollowingShareOneTargetAndKeepTheWatchPoint() {
        val list = NotifyList().toggleShow(title, "tmdb:2", false, now - CinemaOnly.DAY_MS)
        for (auto in listOf(true, false)) {
            val target = list.targets(listOf(show(), show("tmdb:2")), auto, now).single()
            assertTrue(target.accepts(episode))
            assertFalse(target.accepts(episode.copy(number = 1)))
        }
        val arrived = list.withEpisodes(listOf(episode), now)
        val undone = arrived.toggleShow(title, null, true, now)
        assertEquals(undone, undone.withEpisodes(listOf(episode), now + SIX_HOURS))
        assertEquals(1, undone.targets(listOf(show()), true, now).size)
    }

    @Test fun muteWinsAcrossIdsUntilUndoneWithoutChangingAnotherProfileOrFilms() {
        val film = NotifyFilm("tt2", "Movie", now)
        val muted = NotifyList(listOf(film)).toggleShow(title, "tmdb:2", true, now)
        assertTrue(NotifyStore(prefs, "$NOTIFY_KEY@1").write(muted))
        val saved = NotifyStore(prefs, "$NOTIFY_KEY@1").list!!
        assertEquals(muted, saved)
        assertTrue(saved.showAlert("tmdb:2")!!.muted)
        assertEquals(film, saved.find("tt2"))
        assertEquals("tt3", saved.targets(listOf(show(), show("tmdb:2"), show("tt3")), true, now).single().id)
        assertTrue(saved.targets(listOf(show()), false, now).isEmpty())
        assertTrue(saved.withEpisodes(listOf(episode.copy(show = "tmdb:2")), now).episodes.isEmpty())
        val second = NotifyStore(prefs, "$NOTIFY_KEY@2").list!!
        assertNull(second.showAlert("tt2"))
        assertEquals("tt2", second.targets(listOf(show()), true, now).single().id)
        val undone = saved.toggleShow(title.copy(id = "tmdb:2"), null, false, now)
        assertEquals(NotifyList(listOf(film)), undone)
        assertEquals("tt2", undone.targets(listOf(show()), true, now).single().id)
    }

    @Test fun cachedCalendarPagesDiscoverAndWatchingExcludeFinishedShowsAndDedupeSeasonPremieres() {
        val old = Http.saved
        val dir = createTempDirectory().toFile()
        try {
            Http.saved = dir
            val window = ReleaseWindow(today)
            val hits = (1..5).joinToString { """{"id":$it,"adult":false}""" }
            Http.keep(Tmdb.exploreUrl("discover/tv", mapOf("air_date.gte" to today.toString(),
                "air_date.lte" to window.last.toString(), "include_adult" to "false", "sort_by" to "popularity.desc", "page" to "1")),
                null, """{"results":[$hits],"total_pages":1}""")
            for (id in 1..5) {
                val status = when (id) { 1 -> "Ended"; 3 -> "Canceled"; else -> "Returning Series" }
                val premiere = """{"season_number":3,"episode_number":1,"name":"Pilot","air_date":"$today"}"""
                val next = """{"season_number":3,"episode_number":2,"air_date":"${window.last}"}"""
                val later = """{"season_number":3,"episode_number":3,"air_date":"${window.last.plusDays(1)}"}"""
                Http.keep(Tmdb.findUrl("tt$id"), null, """{"tv_results":[{"id":$id}]}""")
                Http.keep(Tmdb.exploreUrl("tv/$id", mapOf("append_to_response" to "external_ids")), null,
                    """{"id":$id,"name":"Show $id","adult":false,"status":"$status","external_ids":{"imdb_id":"tt$id"},
                        "seasons":[$premiere],"next_episode_to_air":$premiere}""")
                Http.keep(Tmdb.seasonUrl(id, 3), null, """{"season_number":3,"episodes":[$premiere,$next,$later]}""")
            }
            val releases = TvReleases { true }
            val first = releases.load(window)
            assertTrue(first.more)
            assertEquals(4, first.episodes.size)
            val all = releases.load(window, before = first)
            assertFalse(all.more)
            assertFalse(all.failed)
            assertEquals(listOf(2,4,5,2,4,5), all.episodes.map { it.tmdb })
            val watching = releases.load(window, listOf(show("tt1"), show(), show("tt4", 91)))
            assertEquals(listOf("tt2","tt2"), watching.episodes.map { it.show })
            assertEquals("Pilot", watching.episodes.first().title)
            assertFalse(watching.more)
        } finally {
            Http.saved = old
            dir.deleteRecursively()
        }
    }
}
