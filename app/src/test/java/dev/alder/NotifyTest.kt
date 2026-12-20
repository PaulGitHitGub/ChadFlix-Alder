package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class NotifyTest {
    private val tv = Device(false, false, false, false, 1080)
    private val now = 1_800_000_000_000L
    private val film = NotifyFilm("tt42", "Body Cam", now)
    private val prefs = ProfilesSyncTest.InMemoryPrefs()
    private val store = NotifyStore(prefs, "$NOTIFY_KEY@1")
    private fun link(name: String) = JSONObject().put("name", name).put("url", "https://media.invalid/file")
    /** An add-on's answer for a two-hour film; each copy 8 GB unless it says its own size (the good-copy floors, 2026-12-19). */
    private fun answer(vararg entries: JSONObject, runtime: Int = 120) = notifyAnswer(JSONObject().put("streams", JSONArray(entries.map { e ->
        e.apply { put("behaviorHints", (optJSONObject("behaviorHints") ?: JSONObject()).apply { if (!has("videoSize")) put("videoSize", 8_000_000_000L) }) }
    })).toString(), tv, true, runtime)

    @Test fun camerasAndScreenersCannotHideBehindResolutionOrDescription() {
        for (tag in listOf("CAM", "CAMRip", "HD-Cam", "HQ_CAM", "HDCAMRip", "TS", "TSRip", "HDTS", "HQ TS",
                "Tele-Sync", "TeleSync", "TC", "TCRip", "HDTC", "HQ-TC", "Telecine", "Tele Cine", "SCR",
                "Screener", "DVDSCR", "DVD Screener", "PreDVD", "Pre-DVD-Rip", "BDSCR", "BRScr", "WEBRip-SCR",
                "HD-Screener", "HDScreener", "PDVDRip", "HQ-S-Print")) {
            val release = "Wicked.For.Good.2025.$tag.1080p.HDR.x264.ts"
            for (field in listOf("name", "title", "description", "filename")) {
                val raw = link("[RD+] Torrentio 4K").put("description", "WEB-DL")
                if (field == "filename") raw.put("behaviorHints", JSONObject().put(field, release)) else raw.put(field, release)
                val result = answer(raw)
                assertNull("$field $tag", result.hit)
                assertTrue("$field $tag", result.complete)
            }
        }
        assertNull(answer(link("WEB-DL").put("isCam", true)).hit)
        assertNull(answer(link("4K").put("behaviorHints", JSONObject().put("isScreener", true))).hit)
    }

    @Test fun transportStreamsAndMovieNamesStayEligible() {
        for (name in listOf("Body.Cam.2020.1080p.WEB-DL.ts", "Cam (2018) 1080p BluRay.mkv", "Cameron.Camelot.2026.1080p.WEB-DL.DTS-HD.mkv",
                "Inside.Out.2.2024.720p.WEBRip.x264", "The.Screenshots.2026.1080p.BDRip", "Movie.1080p.Remux", "Movie.2026.1080p.WEB.ts", "Movie.4K.BluRay"))
            assertNotNull(name, answer(link(name)).hit)
        assertNull(answer(link("Movie.TS.1080p.ts")).hit)
    }

    // Owner 2026-12-18 (Focker-in-Law): a 2 GB untagged "(other)" 1080p file read as "non-cam". Only Web, Blu-ray or Remux counts;
    // such a miss is a clean one (yesterday's match goes), unlike an opaque answer.
    @Test fun onlyAWebOrBluRayCopyIsAHit() {
        assertNotNull(answer(link("1080p WEB-DL")).hit)
        for (name in listOf("Focker-in-Law (other) 1080p 2 GB .mkv", "Movie.2026.1080p.HDRip.x264", "Movie.2026.HDTS.1080p",
                "Movie.2026.TC.720p", "Movie.480p.DVD", "Film.HDTV.1080p", "Movie.ts", "Movie.4K")) {
            val result = answer(link(name))
            assertNull(name, result.hit)
        }
        assertTrue(answer(link("Focker-in-Law (other) 1080p 2 GB .mkv")).complete)
        assertEquals(listOf(false, true, false, false, false), listOf("(other) 1080p 2 GB .mkv", "1080p WEB-DL", "HDRip 1080p", "HDTS 1080p", "TC 1080p")
            .map { Stream.from(JSONObject().put("name", it).put("url", "https://media.invalid/file"))!!.goodCopy })
    }

    // Owner 2026-12-19: the in-theaters verdict's rule. Good copies big enough for the film's runtime, counted by release group.
    @Test fun goodCopiesAreCountedByGroupOverTheRuntime() {
        fun web(name: String, gb: Double = 8.0) = link("[RD+] Torrentio").put("description", "$name\n💾 $gb GB")
            .put("behaviorHints", JSONObject().put("videoSize", (gb * 1e9).toLong()))
        val flux = web("Film.2026.1080p.WEB-DL.H.264-FLUX")
        val byndr = web("Film.2026.1080p.WEB-DL.H.264-BYNDR")
        val both = answer(flux, byndr, web("Film.2026.2160p.WEB-DL.H.264-FLUX", 20.0))
        assertEquals(setOf("flux", "byndr"), both.groups)
        assertTrue(both.complete)
        assertTrue(both.hit!!.description.startsWith("Film.2026.1080p.WEB-DL.H.264-FLUX")) // the first, for the label
        // Two add-ons with a group each make two (NotifyCheck unions them); one group from every add-on is a clean miss there.
        assertEquals(2, (answer(flux).groups + answer(byndr).groups).size)
        assertEquals(1, (answer(flux).groups + answer(web("Film.2026.1080p.WEB-DL.DDP5.1.H.264-FLUX")).groups).size)
        // Too small, or given away (HC, LINE): no hit, and a clean miss.
        val miss = answer(web("Film.2026.1080p.WEB-DL-TINY", 0.5), web("Film.2026.1080p.HC.WEB-DL-DKS"), web("Film.2026.1080p.WEBRip.Multi.Line.Audio-SyncUP"))
        assertNull(miss.hit)
        assertTrue(miss.groups.isEmpty())
        assertTrue(miss.complete)
        assertNull(answer(flux, runtime = 601).hit) // 8 GB over ten hours: below 0.8 GB an hour
    }

    @Test fun downloadInANameIsNotAnUncachedTag() {
        for (name in listOf("Direct Download 1080p WEB-DL", "Fast Download 1080p BluRay", "Instant Download 720p WEBRip",
                "Download.2026.1080p.BluRay.x264.mkv", "The.Download.2025.1080p.WEB-DL", "Sprint.2026.1080p.BluRay", "Body Cam (2020) 1080p WEB-DL Direct Download")) {
            assertNotNull(name, answer(link(name)).hit)
            assertNotNull(name, answer(link("Torrentio").put("description", name)).hit)
        }
        for (tag in listOf("[RD download]", "[RD⏳]", "📥 Download", "Uncached"))
            assertNull(tag, answer(link("4K WEB-DL").put("description", tag)).hit)
    }

    @Test fun missesAreDistinctFromUnknownAndAHappyReplyWins() {
        assertTrue(answer().complete)
        for (bad in listOf("", "{}", """{"streams":null}""", """{"streams":[5]}""", """{"streams":{}}"""))
            assertFalse(notifyAnswer(bad, tv, true, 120).complete)
        for (bad in listOf(link("Torrentio"), link("2160p HEVC"), link("4K AV1"), link("Webster"), link("WEB").put("url", "garbage"),
                JSONObject().put("externalUrl", "https://media.invalid/movie"), JSONObject().put("ytId", "4K"))) {
            assertFalse(answer(bad).complete)
            assertNotNull(answer(bad, link("1080p WEB-DL")).hit)
        }
        for (bad in listOf(link("WEB").put("cached", false), link("[RD download] Torrentio 4K"), link("Uncached 720p"),
                link("Mark Watched 4K").put("behaviorHints", JSONObject().put("videoSize", 27000)))) {
            assertNull(answer(bad).hit)
            assertTrue(answer(bad).complete)
        }
    }

    @Test fun torrentsNeedAnEngineAndNoExplicitZero() {
        fun magnet(name: String) = JSONObject().put("name", name).put("infoHash", "a".repeat(40))
        for (zero in listOf("👤 0", "Seeders: 0", "0 peers")) assertNull(answer(magnet("1080p $zero")).hit)
        assertNull(answer(magnet("1080p").put("seeders", 0)).hit)
        assertNotNull(answer(magnet("1080p WEB-DL 👤 10")).hit)
        val raw = magnet("1080p WEB-DL")
        assertNotNull(answer(raw).hit)
        assertNull(notifyAnswer(JSONObject().put("streams", JSONArray().put(raw)).toString(), tv, false, 120).hit)
    }

    @Test fun localFilesAndUnsupportedResourcesNeverReceiveIds() {
        fun addon(host: String, official: Boolean = false) = Addon(JSONObject().put("transportUrl", "https://$host/manifest.json")
            .put("flags", JSONObject().put("official", official)).put("manifest", JSONObject()
                .put("resources", JSONArray().put("stream")).put("types", JSONArray().put("movie")).put("idPrefixes", JSONArray().put("tt"))))
        for (host in listOf("localhost", "127.0.0.1", "127.1.2.3", "[::1]", "localhost.")) assertFalse(addon(host).notifyEligible("tt1"))
        assertFalse(addon("valid.invalid", true).notifyEligible("tt1"))
        assertFalse(addon("valid.invalid").notifyEligible("tmdb:5"))
        assertTrue(addon("valid.invalid").notifyEligible("tt1"))
    }

    @Test fun oneAlertUntilExplicitRearmAndOnlyDetailsClearsUnread() {
        val matched = film.checked(now, true, "private")
        val list = NotifyList(listOf(matched))
        assertEquals(1, list.unread)
        assertTrue(matched.checked(now + 1, null).ready)
        assertTrue(matched.checked(now + 1, null).incomplete)
        val read = list.read("tt42")
        assertEquals(0, read.unread)
        val lost = read.films.single().checked(now + 2, false)
        assertFalse(lost.ready)
        assertFalse(lost.checked(now + 3, true).unread)
        assertTrue(lost.copy(alerted = false).checked(now + 3, true).unread)
        assertEquals(1, NotifyList.decode(list.encode())!!.unread)
        assertEquals(0, NotifyList.decode(read.encode())!!.unread)
    }

    @Test fun strictStorageNoSecretsAndNoCrossProfileOrWatchlistMutation() {
        val secret = "synthetic-secret"
        val title = WatchTitle("tt1", "movie", "Film", "https://image.tmdb.org/t/p/w342/art.jpg?$secret",
            "https://$secret.invalid", description = secret, score = secret)
        assertNull(NotifyFilm.from(title.copy(id = secret), now))
        assertNull(NotifyFilm.from(title.copy(type = "series"), now))
        assertEquals("/art.jpg", notifyPoster("https://image.tmdb.org/t/p/w342/art.jpg"))
        val entry = NotifyFilm.from(title, now)!!.checked(now, true, secret)
        val regular = Watchlists(prefs, "watchlists@1")
        regular.create("Notify Me", title)
        val other = NotifyStore(prefs, "$NOTIFY_KEY@2")
        assertTrue(store.write(NotifyList(listOf(entry))))
        assertTrue(other.write(NotifyList(listOf(film))))
        val raw = prefs.getString("$NOTIFY_KEY@1", null)!!
        assertFalse(secret in raw || "https" in raw)
        assertNull(NotifyList.decode(raw)!!.films.single().path)
        assertEquals(1, regular.all().size)
        assertEquals(raw, prefs.getString("$NOTIFY_KEY@1", null))
        Profiles.removeFromPrefs(ProfilesSyncTest.InMemoryPrefs(), prefs, ProfilesSyncTest.InMemoryPrefs(),
            ProfilesSyncTest.InMemoryPrefs(), "1")
        assertFalse(store.write(NotifyList(listOf(film))))
        assertTrue(NotifyStore(prefs, "$NOTIFY_KEY@1").list!!.films.isEmpty())
        assertEquals(film, NotifyStore(prefs, "$NOTIFY_KEY@2").list!!.films.single())
    }

    @Test fun newerAndCorruptDocumentsSurviveFailedEdits() {
        for (raw in listOf("{", """{"v":3}""", NotifyList(listOf(film.copy(id = "bad"))).encode())) {
            prefs.edit().putString(store.key, raw).apply()
            val next = NotifyStore(prefs, store.key)
            assertNull(next.list)
            assertFalse(next.write(NotifyList()))
            assertEquals(raw, prefs.getString(store.key, null))
        }
    }

    @Test fun aliasesMergeOnlyByIdAndUseOnlyUsDigitalDates() {
        val other = film.copy(id = "tmdb:2")
        val details = JSONObject("""{"id":2,"imdb_id":"tt42","release_dates":{"results":[
            {"iso_3166_1":"GB","release_dates":[{"type":4,"release_date":"2026-12-14"}]},
            {"iso_3166_1":"US","release_dates":[{"type":3,"release_date":"2026-12-15"},{"type":4,"release_date":"2026-12-18"}]}]}}""")
        val matched = other.withDetails(details)
        assertEquals(epochDay("2026-12-18"), matched.day)
        val list = NotifyList(listOf(film.checked(now, true), other)).resolve(other, matched)
        assertEquals(1, list.films.size)
        assertSame(list.find("tt42"), list.find("tmdb:2"))
        assertEquals(1, list.unread)
        assertTrue(other.withDetails(details.put("imdb_id", JSONObject.NULL)).needsId)
    }

    @Test fun aCardWithoutTmdbsPosterShowsMetaHubsNotTheArt() {
        // A title page whose poster was MetaHub's or a rated one: no TMDB path is saved.
        for (poster in listOf("https://images.metahub.space/poster/small/tt42/img", "https://api.ratingposterdb.com/k/imdb/poster-default/tt42.jpg", null)) {
            val saved = NotifyFilm.from(WatchTitle("tt42", "movie", "Body Cam", poster, null), now)!!
            assertNull(saved.path)
            assertEquals("https://images.metahub.space/poster/small/tt42/img", saved.cardPoster)
        }
        val tmdb = NotifyFilm.from(WatchTitle("tt42", "movie", "Body Cam", "https://image.tmdb.org/t/p/w500/abc.jpg", null), now)!!
        assertEquals("https://image.tmdb.org/t/p/w342/abc.jpg", tmdb.cardPoster)
        assertNull(film.copy(id = "tmdb:2").cardPoster) // no IMDb id: the title's art, decoded to cover the card
        assertEquals("https://images.metahub.space/poster/small/tt7/img",
            ShowAlert("tt7", null, "Daredevil", null, false, 0).card().cardPoster)
        assertEquals("https://image.tmdb.org/t/p/w342/d.jpg", ShowAlert("tt7", null, "Daredevil", "/d.jpg", false, 0).card().cardPoster)
        // A film already checked keeps asking TMDB until it has the poster; the details fill it in, and it is saved.
        val checked = film.checked(now, false)
        val filled = checked.withDetails(JSONObject("""{"id":2,"imdb_id":"tt42","poster_path":"/p.jpg"}"""))
        assertEquals("/p.jpg", filled.path)
        assertEquals("/p.jpg", NotifyList.decode(NotifyList(listOf(filled)).encode())!!.films.single().path)
        assertEquals("/p.jpg", filled.withDetails(JSONObject("""{"id":2,"imdb_id":"tt42","poster_path":"/q.jpg"}""")).path)
        // When TMDB had none, the time it said so is kept (so it is asked at most weekly), and old saves without it still read.
        val asked = checked.copy(posterAsked = now)
        assertEquals(now, NotifyList.decode(NotifyList(listOf(asked)).encode())!!.films.single().posterAsked)
        assertFalse(checked.json().has("asked"))
        assertEquals(0L, NotifyFilm.read(checked.json()).posterAsked)
        val known = checked.copy(tmdb = "tmdb:2")
        assertEquals(known, known.withDetails(JSONObject("""{"id":2,"imdb_id":"tt42"}"""))) // no news: nothing to save
    }

    @Test fun budgetsFairnessAndBackoffAcrossRestart() {
        val today = localEpochDay(now)
        val all = List(20) { film.copy(id = "tt$it", added = now + it, day = if (it in 1..9) today + it else null) }
        var list = NotifyList(all)
        val seen = mutableSetOf<String>()
        repeat(4) { n ->
            val at = now + n * SIX_HOURS
            val due = list.due(at, today)
            assertEquals(5, due.size)
            if (n == 0) assertEquals("tt1", due.first().id)
            due.forEach { seen += it.id; list = list.replace(it, it.checked(at, false)) }
            list = list.copy(batch = at)
            assertTrue(list.due(at + SIX_HOURS - 1, today).isEmpty())
            assertTrue(list.due(at + RECHECK - 1, today, due.first().id).isEmpty())
            assertEquals(1, list.due(at + RECHECK, today, due.first().id).size)
        }
        assertEquals(20, seen.size)
        val budget = NotifyBudget()
        assertEquals(10, (1..30).count { budget.take() })
        val blocked = NotifyList.decode(list.copy(cooldown = notifyRetry(now, "172800")).encode())!!
        assertTrue(blocked.due(now + CinemaOnly.DAY_MS, today, "tt1").isEmpty())
        assertEquals(now + SIX_HOURS, notifyRetry(now, null))
        assertEquals(now + SIX_HOURS, notifyRetry(now, "invalid"))
        assertEquals(now + MAX_RETRY, notifyRetry(now, "Tue, 01 Jan 2030 00:00:00 GMT"))
        assertEquals(now + MAX_RETRY, notifyRetry(now, "31536000"))
        assertEquals(now + 1000, notifyRetry(now, "1"))
        assertEquals(1, blocked.due(now + MAX_RETRY, today, "tt1").size)
        assertEquals(1, blocked.copy(cooldown = Long.MAX_VALUE).due(now + MAX_RETRY, today, "tt1").size)
    }

    @Test(expected = IOException::class) fun oversizedBodyIsNotAnEmptyAnswer() {
        ByteArrayInputStream(ByteArray(1024 * 1024 + 1)).readLimited(1024 * 1024)
    }
}
