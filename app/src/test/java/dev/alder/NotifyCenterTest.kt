package dev.alder

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** The Notification Center's history and rows (notifcenter-20261217): bound, migration, read state, grouping, privacy. */
class NotifyCenterTest {
    private val now = 1_800_000_000_000L
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val store = NotifyStore(prefs, "$NOTIFY_KEY@1")
    private val logKey = "$NOTIFY_KEY:log@1"

    private fun found(id: String, at: Long, unread: Boolean = true) = NotifyFilm(id, "Film $id", at, path = "/p$id.jpg",
        attempt = at, checked = at, match = at, alerted = true, unread = unread, source = "Torrentio", tier = "4K · Web")
    private fun episode(n: Int, show: String = "tt900", season: Int = 2, title: String? = "Part $n") =
        TvEpisode(show, 900, "The Show", "/show.jpg", season, n, title, LocalDate.ofEpochDay(20_000))

    @Test fun theFirstReadStartsTheHistoryFromWhatIsUnreadOnce() {
        val list = NotifyList(films = listOf(found("tt1", now - 5_000), found("tt2", now - 9_000, unread = false), NotifyFilm("tt3", "Waiting", now)),
            episodes = listOf(EpisodeNotice(episode(1), now - 1_000), EpisodeNotice(episode(2), now - 2_000, unread = false),
                EpisodeNotice(episode(3), now - 3_000, removed = true)))
        assertTrue(store.write(list))
        assertNull(prefs.getString(logKey, null))
        val log = NotifyLog.read(store)
        assertEquals(listOf(episode(1).key, "tt1"), log.map { it.id }) // unread only, newest first
        assertNotNull(prefs.getString(logKey, null))
        // Once: a later unread item is not swept in by reading again; it comes with its arrival.
        assertTrue(store.write(list.copy(films = list.films + found("tt4", now))))
        assertEquals(listOf(episode(1).key, "tt1"), NotifyLog.read(store).map { it.id })
        NotifyLog.add(store, listOf(found("tt4", now)))
        assertEquals(listOf("tt4", episode(1).key, "tt1"), NotifyLog.read(store).map { it.id })
    }

    @Test fun theHistoryKeepsTheNewestFiftyOneEntryEach() {
        assertTrue(store.write(NotifyList()))
        NotifyLog.add(store, (1..60).map { found("tt$it", now + it) })
        val log = NotifyLog.read(store)
        assertEquals(NotifyLog.MAX, log.size)
        assertEquals("tt60", log.first().id)
        assertEquals("tt11", log.last().id)
        NotifyLog.add(store, listOf(found("tt20", now + 100))) // found again: moves to the top, never twice
        assertEquals(listOf("tt20", "tt60"), NotifyLog.read(store).take(2).map { it.id })
        assertEquals(1, NotifyLog.read(store).count { it.id == "tt20" })
    }

    @Test fun theHistoryKeepsNoAddressOrAddOn() {
        assertTrue(store.write(NotifyList()))
        NotifyLog.add(store, listOf(found("tt1", now), EpisodeNotice(episode(7, title = "Convergence"), now).card()))
        val raw = prefs.getString(logKey, null)!!
        assertFalse(raw, "Torrentio" in raw || "://" in raw || "source" in raw)
        val back = NotifyLog.read(store)
        assertEquals("4K · Web", back[0].tier)
        assertEquals("https://image.tmdb.org/t/p/w342/ptt1.jpg", back[0].poster)
        assertEquals("Convergence", back[1].episode?.title)
        // A damaged entry is skipped, the rest stay; a bad address is refused.
        prefs.edit().putString(logKey, JSONArray(raw).put(org.json.JSONObject().put("id", "tt5").put("name", "x")
            .put("path", "https://evil.example/x.jpg").put("at", now)).toString()).apply()
        assertEquals(2, NotifyLog.read(store).size)
    }

    @Test fun readStateIsNotifyMesOwn() {
        val e = EpisodeNotice(episode(1), now)
        var list = NotifyList(films = listOf(found("tt1", now), NotifyFilm("tt2", "Waiting", now)), episodes = listOf(e))
        assertTrue(list.unread(found("tt1", now)))
        assertTrue(list.unread(e.card()))
        assertEquals(2, list.unread)
        list = list.readCards(listOf(e.card()))
        assertFalse(list.unread(e.card()))
        assertEquals(1, list.unread)
        assertTrue(list.episodes.single().let { !it.removed }) // read, never taken out of Notify Me
        list = list.readCards()
        assertEquals(0, list.unread)
        assertEquals(2, list.films.size) // Mark All Read leaves every film in Notify Me
        assertTrue(list.find("tt1")!!.verified)
    }

    @Test fun aSeasonDropIsOneRowAndTheOldestUnreadEpisodeOpens() {
        val day = now
        val cards = listOf(found("tt1", day - 60_000)) + (1..3).map { EpisodeNotice(episode(it), day - it * 1_000).card() } +
            EpisodeNotice(episode(1, show = "tt901"), day - 500).card()
        val rows = notifyRows(cards)
        assertEquals(3, rows.size)
        assertEquals(listOf(1, 2, 3), rows[1].map { it.episode!!.number }) // oldest first inside the group
        assertEquals("tt901", rows[0].single().episode!!.show) // newest row first
        assertEquals("tt1", rows[2].single().id)
        // Another day: its own row.
        val later = notifyRows(listOf(EpisodeNotice(episode(4), day + 2 * CinemaOnly.DAY_MS).card()) + cards)
        assertEquals(4, later.size)
    }
}
