package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Settings › Notifications' Letterboxd rows (notifideas-20261219 steps 2 and 3). Friends and films are made up. */
class FriendAlertsTest {
    private val now = 1_800_000_000_000L
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val store = NotifyStore(prefs, "$NOTIFY_KEY@1")

    private fun entry(id: String, header: String, review: String? = null, name: String = "Film $id") = Meta(JSONObject()
        .put("id", id).put("name", name).put("description", header + (review?.let { "\n“$it”" } ?: "")), Stremboxd.FRIENDS)

    private val maya = entry("tt1", "Rated ★★★★½ by Maya on 2026-12-12", name = "Inception")
    private val theo = entry("tt2", "Rated ★★★★ by Theo on 2026-12-12", "Gorgeous and bleak.")
    private val sam = entry("tt3", "Watched by Sam on 2026-12-12")
    private val ana = entry("tt4", "Liked by Ana on 2026-12-12")
    private val leo = entry("tt5", "Added to watchlist by Leo on 2026-12-12")
    private val old = listOf(entry("tt90", "Rated ★★ by Maya on 2026-11-01"))
    private val seed = FriendAlerts.scan(old, null, true, emptySet(), FriendAlerts.DEFAULTS, { emptySet() }, now).seen

    private fun scan(feed: List<Meta>, who: Set<String> = emptySet(), what: Set<String> = FriendAlerts.DEFAULTS,
                     list: Set<String> = emptySet(), on: Boolean = true) =
        FriendAlerts.scan(feed + old, seed, on, who, what, { list }, now)

    @Test fun eachActionIsItsRowAndTheDefaultsAreRatedReviewedAndOnYourWatchlist() {
        assertEquals(setOf("list", "rated", "reviewed"), FriendAlerts.what(prefs, "1"))
        val cards = scan(listOf(maya, theo, sam, ana, leo)).cards
        assertEquals(listOf("friend:tt1:Maya", "friend:tt2:Theo"), cards.map { it.id })
        val m = cards[0].friend!!
        assertEquals("rated" to "★★★★½", m.act to m.stars)
        assertEquals("4½", FriendAlerts.stars(m.stars!!))
        assertEquals("Inception", cards[0].name)
        val t = cards[1].friend!! // a review with stars is a review, its first words kept
        assertEquals("reviewed" to "Gorgeous and bleak.", t.act to t.quote)
        assertNull(t.stars)
        // A long review is cut at a word, ending "…".
        val long = "Gorgeous and bleak, ".repeat(10).trim()
        val cut = scan(listOf(entry("tt9", "Rated ★★★ by Ana on 2026-12-12", long))).cards.single().friend!!.quote!!
        assertTrue(cut.length <= FriendAlerts.QUOTE && cut.endsWith("…"))
        assertTrue(long.startsWith(cut.dropLast(1)) && long[cut.length - 1] == ' ')
        // Everything on: each friend's own action.
        val all = scan(listOf(sam, ana, leo), what = FriendAlerts.ACTIVITIES.toSet()).cards
        assertEquals(listOf("watched", "liked", "added"), all.map { it.friend!!.act })
    }

    @Test fun whichFriendsWhichActivityAndTheSwitchFilter() {
        assertEquals(listOf("Maya"), scan(listOf(maya, theo), who = setOf("Maya")).cards.map { it.friend!!.who })
        assertEquals(listOf("Sam"), scan(listOf(maya, theo, sam), what = setOf("watched")).cards.map { it.friend!!.who })
        assertTrue(scan(listOf(maya, theo), what = emptySet()).cards.isEmpty()) // none ticked: no friend rows
        val off = scan(listOf(maya, theo), on = false)
        assertTrue(off.cards.isEmpty())
        assertNotNull(off.seen) // read while off: seen, so switching on later brings nothing old
        assertTrue(FriendAlerts.scan(listOf(maya), off.seen, true, emptySet(), FriendAlerts.DEFAULTS, { emptySet() }, now).cards.isEmpty())
        // The log keeps none while the switch is off, from any check.
        prefs.edit().putBoolean(notificationProfileKey(FriendAlerts.ON, "1"), false).apply()
        assertTrue(store.write(NotifyList()))
        NotifyLog.add(store, scan(listOf(maya)).cards)
        assertTrue(NotifyLog.read(store).isEmpty())
    }

    @Test fun theFirstFeedOnlyMarksWhatIsThere() {
        val first = FriendAlerts.scan(listOf(maya, theo), null, true, emptySet(), FriendAlerts.DEFAULTS, { emptySet() }, now)
        assertTrue(first.cards.isEmpty())
        val again = FriendAlerts.scan(listOf(maya, theo), first.seen, true, emptySet(), FriendAlerts.DEFAULTS, { emptySet() }, now)
        assertTrue(again.cards.isEmpty())
        val newer = entry("tt6", "Rated ★★★ by Theo on 2026-12-13")
        val next = FriendAlerts.scan(listOf(newer, maya, theo), again.seen, true, emptySet(), FriendAlerts.DEFAULTS, { emptySet() }, now)
        assertEquals(listOf("friend:tt6:Theo"), next.cards.map { it.id })
        assertEquals(listOf("Theo", "Maya"), next.friends)
        // Kept per profile on delivery: the second feed logs nothing again.
        fun deliver(feed: List<Meta>) = FriendAlerts.check(prefs, "1", feed, { emptySet() }, now)
            .also { FriendAlerts.apply(store, it, "Letterboxd") }
        assertTrue(deliver(listOf(maya)).cards.isEmpty())
        assertEquals(1, deliver(listOf(theo, maya)).cards.size)
        assertTrue(deliver(listOf(theo, maya)).cards.isEmpty())
        assertEquals(listOf("Theo", "Maya"), FriendAlerts.known(prefs, "1"))
    }

    @Test fun aDroppedScanWritesNothingAndEachDeliveryUsesOneEditorForStateAndRows() {
        var edits = 0
        val watched = object : android.content.SharedPreferences by prefs {
            override fun edit() = prefs.edit().also { edits++ }
        }
        val target = NotifyStore(watched, store.key)
        prefs.edit().putString("showing:Notifications:notifFriendSeen@1", seed).apply()
        fun check(film: Meta) = FriendAlerts.check(watched, "1", listOf(film), { emptySet() }, now)
        check(maya) // Home destroyed before delivery
        assertEquals(0, edits)
        assertEquals(seed, prefs.getString("showing:Notifications:notifFriendSeen@1", null))
        assertTrue(FriendAlerts.known(prefs, "1").isEmpty())
        FriendAlerts.apply(target, check(maya), "Letterboxd")
        assertEquals(1, edits)
        assertEquals("Maya", NotifyLog.read(target, seed = false).single().friend!!.who)
        FriendAlerts.apply(target, check(entry("letterboxd-session-expired", "Session expired")), "Letterboxd")
        assertEquals(2, edits)
        assertTrue(prefs.getBoolean("showing:Notifications:notifLbxOut@1", false))
        FriendAlerts.apply(target, check(theo), "Letterboxd")
        assertEquals(3, edits)
        assertFalse(prefs.contains("showing:Notifications:notifLbxOut@1"))
        assertEquals(setOf("Maya", "Theo"), NotifyLog.read(target, seed = false).map { it.friend!!.who }.toSet())
    }

    @Test fun onlyOwnedKeysCanSupplyFriendsSettingsAndNames() {
        val names = notificationProfileKey(FriendAlerts.KNOWN, "1")
        val selected = notificationProfileKey(FriendAlerts.WHO, "1")
        val activities = notificationProfileKey(FriendAlerts.WHAT, "1")
        val nearby = notificationProfileKey(FriendAlerts.KNOWN, "11")
        prefs.edit().putBoolean("letterboxdFriends@1", false).putString("notifFriendNames@1", "Old account")
            .putString("notifFriends@1", "Old account").putString("notifActivity@1", "").putString(nearby, "Other account").apply()
        assertTrue(FriendAlerts.on(prefs, "1"))
        assertTrue(FriendAlerts.known(prefs, "1").isEmpty())
        assertTrue(FriendAlerts.who(prefs, "1").isEmpty())
        assertEquals(FriendAlerts.DEFAULTS, FriendAlerts.what(prefs, "1"))
        prefs.edit().putString(names, "Maya").putString(selected, "Maya").putString(activities, "").apply()
        assertEquals(listOf("Maya"), FriendAlerts.known(prefs, "1"))
        assertEquals(setOf("Maya"), FriendAlerts.who(prefs, "1"))
        assertTrue(FriendAlerts.what(prefs, "1").isEmpty())
        Settings.forgetPrefs(prefs, "1")
        assertTrue(FriendAlerts.known(prefs, "1").isEmpty())
        assertTrue(FriendAlerts.who(prefs, "1").isEmpty())
        assertEquals(FriendAlerts.DEFAULTS, FriendAlerts.what(prefs, "1"))
        assertEquals(listOf("Other account"), FriendAlerts.known(prefs, "11"))
    }

    @Test fun oneRowPerFriendPerFilmAndABurstIsOneRow() {
        val liked = entry("tt1", "Liked by Maya on 2026-12-11", name = "Inception")
        val twice = scan(listOf(maya, liked), what = FriendAlerts.ACTIVITIES.toSet()).cards
        assertEquals(listOf("friend:tt1:Maya"), twice.map { it.id })
        assertEquals("rated", twice.single().friend!!.act) // the newest
        // A later row for the same friend and film replaces the earlier one in the bell.
        assertTrue(store.write(NotifyList()))
        NotifyLog.add(store, twice)
        NotifyLog.add(store, listOf(twice.single().copy(match = now + 1, friend = twice.single().friend!!.copy(act = "liked"))))
        assertEquals(listOf("liked"), NotifyLog.read(store).map { it.friend!!.act })
        // Jordan's four in one feed: one row, "Rated 4 Films · Past Lives and 3 More".
        val burst = (1..4).map { entry("tt7$it", "Rated ★★★★ by Jordan on 2026-12-1$it", name = if (it == 1) "Past Lives" else "Film $it") }
        val rows = scan(burst + theo).cards
        val j = rows.single { it.friend!!.who == "Jordan" }
        assertEquals("Jordan", j.name)
        assertEquals(4, j.friend!!.count)
        assertEquals("rated" to "Past Lives", j.friend!!.act to j.friend!!.first)
        assertEquals("tt71", j.friend!!.film) // OK opens the newest
        assertEquals(2, rows.size) // Theo's one stays single
        assertNull(scan(burst.take(2) + entry("tt79", "Watched by Jordan on 2026-12-10"),
            what = FriendAlerts.ACTIVITIES.toSet()).cards.single { it.friend!!.count > 1 }.friend!!.act) // mixed actions
        // One of Jordan's on the viewer's watchlist stays its own row; the other three still a burst.
        val mixed = scan(burst, list = setOf("tt72")).cards
        assertEquals(listOf(1, 3), mixed.map { it.friend!!.count }.sorted())
        assertTrue(mixed.single { it.friend!!.count == 1 }.friend!!.list)
        assertEquals(listOf(1, 1, 1), scan(burst.take(3), list = setOf("tt72")).cards.map { it.friend!!.count }) // two left: no burst
    }

    @Test fun onYourWatchlistJoinsTheViewersOwnTitles() {
        val priya = entry("tt8", "Watched by Priya on 2026-12-12", name = "Dune: Part Two")
        assertTrue(scan(listOf(priya)).cards.isEmpty()) // Watched is off by default
        val row = scan(listOf(priya), list = setOf("tt8")).cards.single().friend!!
        assertTrue(row.list)
        assertEquals("watched", row.act)
        assertTrue(scan(listOf(priya), list = setOf("tt8"), what = setOf("rated")).cards.isEmpty()) // On Your Watchlist off
        // Read only when a new entry asks.
        var reads = 0
        FriendAlerts.scan(old, seed, true, emptySet(), FriendAlerts.DEFAULTS, { reads++; emptySet() }, now)
        assertEquals(0, reads)
    }

    @Test fun aFriendRowRoundTripsWithNoAddressButLetterboxdArt() {
        assertTrue(store.write(NotifyList()))
        val card = scan(listOf(maya)).cards.single()
        val art = "https://a.ltrbxd.com/resized/film-poster/1/2/3-inception-0-230-0-345-crop.jpg?v=abc12"
        NotifyLog.add(store, listOf(card.copy(friend = card.friend!!.copy(pic = art))))
        val back = NotifyLog.read(store).single()
        assertEquals(card.friend!!.copy(pic = art), back.friend)
        assertTrue(back.unread)
        assertFalse(FriendAlerts.picture("https://api.example.org/poster?url=x"))
        assertFalse(FriendAlerts.picture("https://a.ltrbxd.com/x.jpg?token=secret"))
        val raw = prefs.getString("showing:Notifications:extraLog@1", null)!!
        assertFalse(raw.contains("example.org"))
        // A damaged friend row is dropped, the rest kept.
        val bad = org.json.JSONArray(raw).apply { getJSONObject(0).getJSONObject("friend").put("film", "../x") }
        assertTrue(NotifyLog.decode(bad.toString())!!.isEmpty())
    }

    @Test fun letterboxdSignedOutComesOnceAndGoesWhenSignedInAgain() {
        assertTrue(store.write(NotifyList()))
        val expired = listOf(entry("letterboxd-session-expired", "Session expired"))
        fun check(feed: List<Meta>) = FriendAlerts.apply(store, FriendAlerts.check(prefs, "1", feed, { emptySet() }, now), "Letterboxd") != null
        assertEquals(listOf(FriendAlerts.SIGNIN), FriendAlerts.apply(store, FriendAlerts.check(prefs, "1", expired, { emptySet() }, now),
            "Letterboxd")?.map { it.id }) // the row added, for Home's banner
        val row = NotifyLog.read(store).single()
        assertEquals(FriendAlerts.SIGNIN to "Letterboxd", row.id to row.name)
        assertTrue(NotifyKinds.logs(store, row)) // always on, whatever the switches say
        assertFalse(check(expired)) // still signed out: no second row
        NotifyLog.clear(store, setOf(FriendAlerts.SIGNIN))
        assertFalse(check(expired)) // cleared: back only on a new sign-out
        assertTrue(NotifyLog.read(store).isEmpty())
        check(listOf(maya)) // signed in again (the first feed only marks what's there)
        assertTrue(NotifyLog.read(store).none { it.id == FriendAlerts.SIGNIN })
        assertTrue(check(expired)) // a new sign-out
        assertEquals(1, NotifyLog.read(store).count { it.id == FriendAlerts.SIGNIN })
        assertTrue(check(listOf(theo, maya))) // signed in again: the row goes by itself
        assertTrue(NotifyLog.read(store).none { it.id == FriendAlerts.SIGNIN })
        assertFalse(check(emptyList())) // an empty answer adds nothing
        // Repaired, and the first answer is empty or an add-on message: still signed in, the row goes.
        for (answer in listOf(emptyList(), listOf(Meta(JSONObject().put("id", "letterboxd-no-friends").put("name", "No friends yet"), Stremboxd.FRIENDS)))) {
            assertTrue(check(expired))
            assertTrue(check(answer))
            assertTrue(NotifyLog.read(store).none { it.id == FriendAlerts.SIGNIN })
        }
    }

    @Test fun friendsAndSignInPopUpOnlyAtAllAlerts() {
        assertTrue(store.write(NotifyList()))
        val friend = scan(listOf(maya)).cards.single()
        val signIn = FriendAlerts.signedOut("Letterboxd", now)
        for ((level, banners) in listOf("all" to true, "default" to false, "bell" to false)) {
            prefs.edit().putString(NotifyKinds.BANNER, level).apply()
            assertEquals(level, banners, NotifyKinds.pops(store, friend))
            assertEquals(level, banners, NotifyKinds.pops(store, signIn))
        }
        prefs.edit().putString(NotifyKinds.BANNER, "bell").apply()
        NotifyLog.add(store, listOf(friend, signIn))
        assertEquals(2, NotifyLog.unread(store)) // Bell Only: both still in the bell
    }
}
