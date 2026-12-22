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
        attempt = at, checked = at, match = at, alerted = true, unread = unread, source = "Torrentio", savedTier = "4K · Web")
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
        assertEquals("4K · Web", back[0].savedTier) // kept as saved
        assertEquals("4K  •  Web", back[0].tier) // and shown with the large dot
        assertEquals("https://image.tmdb.org/t/p/w342/ptt1.jpg", back[0].poster)
        assertEquals("Convergence", back[1].episode?.title)
        // A damaged entry is skipped, the rest stay; a bad address is refused.
        prefs.edit().putString(logKey, JSONArray(raw).put(org.json.JSONObject().put("id", "tt5").put("name", "x")
            .put("path", "https://evil.example/x.jpg").put("at", now)).toString()).apply()
        assertEquals(2, NotifyLog.read(store).size)
    }

    @Test fun readAndClearedAreTheCentersOwnAndTheBellCountsRows() {
        val e = (1..3).map { EpisodeNotice(episode(it), now - it * 1_000) }
        val list = NotifyList(films = listOf(found("tt1", now), NotifyFilm("tt2", "Waiting", now)), episodes = e)
        assertTrue(store.write(list))
        val log = NotifyLog.read(store) // migrated: the film and the three episodes, unread
        assertEquals(4, log.size)
        assertTrue(log.all { it.unread })
        assertEquals(2, NotifyLog.unread(store)) // a film and one season drop: two rows (owner 2026-12-17)
        NotifyLog.seen(store, setOf(e[0].episode.key))
        assertEquals(2, NotifyLog.unread(store)) // the drop still has two unread
        NotifyLog.seen(store, e.mapTo(HashSet()) { it.episode.key })
        assertEquals(1, NotifyLog.unread(store))
        NotifyLog.seen(store, NotifyLog.panelIds(NotifyLog.rows(store))) // Mark All Read
        assertEquals(0, NotifyLog.unread(store))
        NotifyLog.clear(store, setOf("tt1"))
        assertEquals(1, NotifyLog.rows(store).size)
        assertEquals(list, store.list) // Notify Me, and so Home's Ready row, exactly as it was
        assertEquals(4, store.list!!.unread)
        // Cleared stays cleared: a read again doesn't migrate it back; an arrival comes in unread.
        assertEquals(3, NotifyLog.read(store).size)
        NotifyLog.add(store, listOf(found("tt3", now + 5)))
        assertEquals(1, NotifyLog.unread(store))
    }

    @Test fun aFilmWhoseSourceWentClaimsNoRow() {
        val film = found("tt1", now)
        assertTrue(store.write(NotifyList(films = listOf(film))))
        assertEquals(1, NotifyLog.unread(store))
        assertTrue(store.write(NotifyList(films = listOf(film.checked(now + 1, false)))))
        assertEquals(0, NotifyLog.rows(store).size)
        assertEquals(0, NotifyLog.unread(store))
        assertTrue(store.write(NotifyList())) // taken out of Notify Me: the history keeps it
        assertEquals(1, NotifyLog.rows(store).size)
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

    @Test fun aDemoBuildSeedsOnceIntoAnEmptyLogAndAReleaseBuildNever() {
        NotifyDemo.reset()
        assertFalse(NotifyDemo.seed(store, demo = false, now = now)) // release: never
        assertNull(prefs.getString(logKey, null))
        assertTrue(NotifyDemo.seed(store, demo = true, now = now))
        val rows = NotifyLog.rows(store)
        assertEquals(8, rows.size)
        assertEquals(4, rows.count { r -> r.any { it.unread } })
        assertEquals(3, rows.first { it.first().episode?.show == "tt14452776" }.size) // a season range, one row
        assertTrue(NotifyLog.read(store).all { NotifyFilm.validId(it.episode?.show ?: it.id) })
        assertTrue(store.list?.let { it.films.isEmpty() && it.episodes.isEmpty() } ?: true) // never Notify Me
        NotifyLog.writeStock(store, emptyList()) // Clear All
        assertFalse(NotifyDemo.seed(store, demo = true, now = now)) // not again this start
        assertTrue(NotifyLog.read(store).isEmpty())
        NotifyDemo.reset() // a restart
        assertTrue(NotifyDemo.seed(store, demo = true, now = now))
        // Every pretend row has its poster (The Bear's old path was a 404 on the TV: checked live 2026-12-17).
        assertEquals("/eKfVzzEazSIjJMrw9ADa2x8ksLz.jpg", NotifyLog.read(store).first { it.episode?.show == "tt14452776" }.path)
        assertTrue(NotifyLog.read(store).all { it.path != null && notifyPoster("https://image.tmdb.org/t/p/w342${it.path}") != null })
    }

    @Test fun rowsFromAnEarlierDemoBuildGetTheCurrentPosters() {
        // The TV's log, written by the earlier demo build: The Bear's three episodes on the old (404) path, one read.
        val old = NotifyDemo.cards(now).map { c ->
            if (c.episode?.show != "tt14452776") c
            else c.copy(path = "/sHFlbKS3WLqMnp9t2ghADIJFnup.jpg", episode = c.episode!!.copy(path = "/sHFlbKS3WLqMnp9t2ghADIJFnup.jpg"))
        }.mapIndexed { i, c -> if (i == 0) c.copy(unread = false) else c }
        assertTrue(NotifyLog.writeStock(store, NotifyLog.merged(emptyList(), old)))
        NotifyDemo.reset()
        assertFalse(NotifyDemo.seed(store, demo = true, now = now + 86_400_000L)) // nothing seeded: the rows were there
        val log = NotifyLog.read(store)
        assertEquals(10, log.size)
        val bear = log.filter { it.episode?.show == "tt14452776" }
        assertEquals(3, bear.size)
        assertTrue(bear.all { it.path == "/eKfVzzEazSIjJMrw9ADa2x8ksLz.jpg" && it.episode!!.path == it.path })
        assertEquals(old.map { it.id to it.unread }.toSet(), log.map { it.id to it.unread }.toSet()) // read state and times kept
        assertEquals(old.map { it.match }.toSet(), log.map { it.match }.toSet())
        // A real arrival in the same log keeps its own poster.
        NotifyDemo.reset()
        NotifyLog.add(store, listOf(found("tt0000042", now + 1)))
        NotifyDemo.seed(store, demo = true, now = now)
        assertEquals("/ptt0000042.jpg", NotifyLog.read(store).first { it.id == "tt0000042" }.path)
    }

    @Test fun anNc50DemoSeedsFiftyRowsTheLogsMost() {
        NotifyDemo.reset()
        assertTrue(NotifyDemo.seed(store, demo = true, now = now, rows = 50))
        val log = NotifyLog.read(store)
        assertEquals(NotifyLog.MAX, log.size) // nothing cut by the log's cap
        val rows = NotifyLog.rows(store)
        assertEquals(50, rows.size)
        assertEquals(4, rows.count { r -> r.any { it.unread } }) // the same four new as the 8-row demo
        assertEquals(50, log.map { it.id }.toSet().size)
        assertTrue(log.all { NotifyFilm.validId(it.episode?.show ?: it.id) && it.path != null })
        assertTrue(store.list?.let { it.films.isEmpty() && it.episodes.isEmpty() } ?: true) // never Notify Me
        assertEquals(8, notifyRows(NotifyDemo.cards(now)).size) // a plain demo build: still 8
    }

    // ---------- Settings › Notifications (notifideas-20261219) ----------

    @Test fun aKindSwitchedOffIsNeitherKeptNorABannerAndNotifyMeKeepsIt() {
        val film = found("tt1", now)
        val ep = EpisodeNotice(episode(1), now).card()
        assertTrue(store.write(NotifyList(films = listOf(film), episodes = listOf(EpisodeNotice(episode(1), now)))))
        prefs.edit().putBoolean(notificationProfileKey(NotifyKinds.NOTIFY, "1"), false).apply()
        NotifyLog.add(store, listOf(film, ep))
        assertEquals(listOf(ep.id), NotifyLog.read(store).map { it.id }) // the film isn't kept
        assertFalse(NotifyKinds.pops(store, film))
        assertTrue(NotifyKinds.pops(store, ep))
        prefs.edit().putBoolean(notificationProfileKey(NotifyKinds.NOTIFY, "1"), true).putBoolean("$EPISODE_ALERTS@1", false).apply()
        assertFalse(NotifyKinds.logs(store, ep))
        assertFalse(NotifyKinds.pops(store, ep))
        assertTrue(NotifyKinds.pops(store, film))
        // Notify Me's own list (Home's Ready row) is untouched by either switch.
        assertEquals(listOf("tt1"), store.list!!.films.map { it.id })
        assertEquals(2, store.list!!.unread) // Ready from Notify Me still counts the film and the episode
        // Another profile's switches are its own.
        val other = NotifyStore(prefs, "$NOTIFY_KEY@2")
        assertTrue(NotifyKinds.logs(other, ep) && NotifyKinds.logs(other, film))
    }

    @Test fun popUpBannerGatesOnlyTheBanner() {
        val film = found("tt1", now)
        val ep = EpisodeNotice(episode(1), now).card()
        val update = NotifyKinds.updateCard("ChadFlix", "1.4-chadflix.27", now)
        assertTrue(store.write(NotifyList()))
        for ((level, banners) in listOf("all" to true, "default" to true, "bell" to false)) {
            prefs.edit().putString(NotifyKinds.BANNER, level).apply()
            assertEquals(level, banners, NotifyKinds.pops(store, film))
            assertEquals(level, banners, NotifyKinds.pops(store, ep))
            assertFalse(level, NotifyKinds.pops(store, update)) // an update's pop-up is Home's ready dialog
            assertTrue(level, NotifyKinds.logs(store, film) && NotifyKinds.logs(store, ep) && NotifyKinds.logs(store, update))
        }
        prefs.edit().putString(NotifyKinds.BANNER, "bell").apply()
        NotifyLog.add(store, listOf(film, ep, update)) // Bell Only: all three still in the bell
        assertEquals(3, NotifyLog.unread(store))
    }

    @Test fun aSwitchedOffKindHidesItsRowsUntilOnAgainAndAFollowedShowStillAlerts() {
        val film = found("tt1", now)
        val ep = EpisodeNotice(episode(1), now).card()
        assertTrue(store.write(NotifyList(films = listOf(film), episodes = listOf(EpisodeNotice(episode(1), now)))))
        NotifyLog.add(store, listOf(film, ep))
        assertEquals(2, NotifyLog.unread(store))
        prefs.edit().putBoolean(notificationProfileKey(NotifyKinds.NOTIFY, "1"), false).apply()
        assertEquals(listOf(ep.id), NotifyLog.rows(store).flatten().map { it.id }) // hidden, not deleted
        assertEquals(1, NotifyLog.unread(store))
        prefs.edit().putBoolean(notificationProfileKey(NotifyKinds.NOTIFY, "1"), true).apply()
        assertEquals(2, NotifyLog.unread(store))
        // New Episodes off: a show only watched goes quiet; one the profile follows still alerts (review S4).
        prefs.edit().putBoolean("$EPISODE_ALERTS@1", false).apply()
        assertFalse(NotifyKinds.logs(store, ep))
        val followed = store.list!!.copy(shows = listOf(ShowAlert("tt900", "tmdb:900", "The Show", null, muted = false, since = now)))
        assertTrue(store.write(followed))
        assertTrue(NotifyKinds.logs(store, ep) && NotifyKinds.pops(store, ep))
        assertTrue(store.write(followed.copy(shows = listOf(followed.shows.single().copy(muted = true)))))
        assertFalse(NotifyKinds.logs(store, ep))
    }

    @Test fun anUpdateRowRoundTripsAndFollowsAppUpdates() {
        assertTrue(store.write(NotifyList()))
        val update = NotifyKinds.updateCard("ChadFlix", "1.4-chadflix.27", now)
        assertEquals("1.4-chadflix.27", update.update)
        assertNull(found("tt1", now).update)
        NotifyLog.add(store, listOf(update))
        val back = NotifyLog.read(store).single()
        assertEquals("ChadFlix 1.4-chadflix.27", back.name)
        assertEquals("1.4-chadflix.27", back.update)
        assertTrue(back.unread)
        assertEquals(1, NotifyLog.rows(store).size) // not a Notify Me film: no lost source can take it away
        // A damaged version is refused; App Updates off keeps none.
        assertFalse(NotifyKinds.validVersion("1.4/../x"))
        NotifyLog.clear(store, setOf(update.id))
        prefs.edit().putBoolean(NotifyKinds.UPDATES, false).apply()
        NotifyLog.add(store, listOf(update))
        assertTrue(NotifyLog.read(store).isEmpty())
    }

    @Test fun extraHistoryHasItsOwnCapAndStockCanEditItsHistoryOnReturn() {
        NotifyLog.add(store, (1..50).map { found("tt$it", now + it) })
        val before = prefs.getString(logKey, null)!!
        val extras = (1..60).map { n ->
            found("tt$n", now + 100 + n).copy(id = "friend:tt$n:Maya", friend = FriendNote("Maya", "rated", "tt$n"))
        }
        NotifyLog.add(store, extras)
        assertEquals(before, prefs.getString(logKey, null))
        assertEquals(50, NotifyLog.rows(store).size)
        assertEquals(extras.takeLast(50).map { it.id }.reversed(), NotifyLog.read(store).map { it.id })
        NotifyLog.seen(store, setOf(extras.last().id))
        NotifyLog.clear(store, setOf(extras.first().id, extras.last().id))
        assertEquals(before, prefs.getString(logKey, null))

        // Plain .29 reads the compatible log and rewrites its own rows on a read or clear action.
        val stockEdit = JSONArray(before).apply {
            remove(0)
            getJSONObject(0).put("unread", false)
        }.toString()
        prefs.edit().putString(logKey, stockEdit).apply()
        val reopened = NotifyStore(prefs, "$NOTIFY_KEY@1")
        assertEquals(49, NotifyLog.readStock(reopened).size)
        assertEquals("tt49", NotifyLog.readStock(reopened).first().id)
        assertFalse(NotifyLog.readStock(reopened).first().unread)
        assertTrue(NotifyLog.read(reopened).any { it.friend != null })
        assertEquals(stockEdit, prefs.getString(logKey, null))
    }

    @Test fun extraWritesAndRefreshLeaveAnAbsentStockLogAbsent() {
        assertTrue(store.write(NotifyList(films = listOf(found("tt1", now - 1)))))
        val signin = FriendAlerts.signedOut("Letterboxd", now)
        val marker = notificationProfileKey(NotifyKinds.LOGGED_UPDATE, "1")
        val update = NotifyKinds.updateCard("ChadFlix", "1.4-chadflix.30", now + 1)
        NotifyLog.add(store, listOf(signin))
        assertTrue(NotifyLog.editExtras(store, prefs.edit().putString(marker, update.update), null, listOf(update)))
        assertEquals(3, NotifyLog.unread(store, seed = false))
        NotifyLog.seen(store, setOf(signin.id))
        NotifyLog.clear(store, setOf(signin.id))
        assertTrue(NotifyLog.editExtras(store, prefs.edit().remove(marker), update.id, emptyList()))
        assertFalse(prefs.contains(logKey))
        assertFalse(prefs.contains(marker))
        assertEquals(listOf("tt1"), NotifyLog.read(store, seed = false).map { it.id })
    }

    @Test fun clearingThePanelIdsLeavesTheKindThatsSwitchedOffInStorage() {
        NotifyLog.add(store, (1..50).map { found("tt$it", now + it) })
        NotifyLog.add(store, (1..50).map { n ->
            found("tt$n", now + 100 + n).copy(id = "friend:tt$n:Maya", friend = FriendNote("Maya", "rated", "tt$n"))
        })
        prefs.edit().putBoolean(notificationProfileKey(FriendAlerts.ON, "1"), false).apply()
        assertTrue(NotifyLog.rows(store).flatten().all { it.friend == null })
        assertEquals(50, NotifyLog.rows(store).size)
        NotifyLog.clear(store, NotifyLog.panelIds(NotifyLog.rows(store)))
        assertTrue(NotifyLog.readStock(store).isEmpty())
        assertTrue(NotifyLog.rows(store).isEmpty())
        prefs.edit().putBoolean(notificationProfileKey(FriendAlerts.ON, "1"), true).apply()
        assertEquals(50, NotifyLog.rows(store).size)
        NotifyLog.clear(store, NotifyLog.panelIds(NotifyLog.rows(store)))
        assertTrue(NotifyLog.read(store).isEmpty())
    }

    @Test fun firstBellReadWithNotifyMeOffDoesNotReplayTheFilmAfterTurningItOn() {
        val film = found("tt1", now)
        assertSuppressedArrivalDoesNotReseed(notificationProfileKey(NotifyKinds.NOTIFY, "1"),
            NotifyList(films = listOf(film)), film)
    }

    @Test fun firstBellReadWithNewEpisodesOffDoesNotReplayAnUnfollowedEpisodeAfterTurningItOn() {
        val notice = EpisodeNotice(episode(1), now)
        assertSuppressedArrivalDoesNotReseed("$EPISODE_ALERTS@1",
            NotifyList(episodes = listOf(notice)), notice.card())
    }

    private fun assertSuppressedArrivalDoesNotReseed(switchKey: String, subscriptions: NotifyList, arrival: NotifyFilm) {
        prefs.edit().putBoolean(switchKey, false).apply()
        assertTrue(store.write(subscriptions))
        val rawSubscriptions = prefs.getString(store.key, null)
        assertNotNull(rawSubscriptions)
        assertFalse(NotifyKinds.logs(store, arrival))
        NotifyLog.add(store, listOf(arrival)) // The eligibility gate used by the normal arrival path.
        assertFalse(prefs.contains(logKey))

        assertEquals(0, NotifyLog.unread(store)) // The ordinary, seeding Home bell read.
        assertEquals("[]", prefs.getString(logKey, null))
        prefs.edit().putBoolean(switchKey, true).apply()
        val reopened = NotifyStore(prefs, store.key)
        assertTrue(NotifyKinds.logs(reopened, arrival))
        assertEquals(0, NotifyLog.unread(reopened))
        assertTrue(NotifyLog.rows(reopened).isEmpty())
        assertEquals("[]", prefs.getString(logKey, null))
        assertEquals(rawSubscriptions, prefs.getString(store.key, null))
        assertEquals(NotifyList.decode(rawSubscriptions), reopened.list)
        assertEquals(1, reopened.list!!.unread)
    }
}
