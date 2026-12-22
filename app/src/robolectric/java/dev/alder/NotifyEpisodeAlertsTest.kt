package dev.alder

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate

/** An aired episode alerts once the profile's own add-ons have a good copy of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotifyEpisodeAlertsTest : NotifyAddonFixture() {
    private val today = LocalDate.now()
    private lateinit var alice: Profile
    private var minutes = 45
    private var airedOn = today

    @Before fun aliceAndBob() {
        profile("Bob", "kb")
        alice = profile("Alice", "ka") // the last added is the one in use
    }

    /** Show [n] (tt100n, TMDB n) with S3E4 aired today, saved as TMDB would answer. Returns its library entry. */
    private fun show(n: Int = 1): JSONObject {
        val id = "tt${1000 + n}"
        val aired = JSONObject().put("season_number", 3).put("episode_number", 4).put("name", "Today").put("air_date", airedOn.toString())
            .put("runtime", minutes)
        Http.keep(Tmdb.findUrl(id), null, "{\"tv_results\":[{\"id\":$n}]}")
        Http.keep(Tmdb.exploreUrl("tv/$n", mapOf("append_to_response" to "external_ids")), null, JSONObject().put("id", n)
            .put("name", "Series $n").put("adult", false).put("last_episode_to_air", aired).toString())
        Http.keep(Tmdb.seasonUrl(n, 3), null, JSONObject().put("season_number", 3).put("episodes", JSONArray().put(aired)).toString())
        val state = JSONObject().put("video_id", "$id:3:3").put("timeOffset", 2000)
            .put("lastWatched", java.time.Instant.now().minusSeconds(86_400).toString())
        return JSONObject().put("_id", id).put("type", "series").put("state", state)
    }

    /** A check as My Lists starts it, six hours after the last. True when a NEW EPISODE banner came up. */
    private fun check(library: List<JSONObject>, who: Profile = alice): Boolean {
        val prefs = screen.getSharedPreferences("settings", 0)
        val batch = "$NOTIFY_KEY:batch@${who.id}"
        prefs.edit().putLong(batch, prefs.getLong(batch, 0) - 6 * H - 1000).apply()
        ShadowToast.reset()
        NotifyChecks.startEpisodes(screen, who, library)
        await("episodes")
        assertEquals("a check says nothing on failure", null, ShadowToast.getTextOfLatestToast())
        return banner("NEW EPISODE")
    }

    private fun alerts() = store().list!!.episodes.map { "${it.episode.show}:${it.episode.season}:${it.episode.number}" }

    private val path = "/ka/stream/series/tt1001:3:4.json"

    @Test fun alertWaitsForACopyThenComesOnce() {
        val library = listOf(show())
        groups["ka"] = emptyList()
        assertEquals(false, check(library))
        assertEquals(emptyList<String>(), alerts())
        assertEquals(0, store().list!!.unread)
        assertEquals(listOf(path), asked.toList())
        assertEquals(false, check(library))
        assertEquals(listOf(path, path), asked.toList()) // once per check
        groups["ka"] = listOf("FLUX") // one group is enough: it has aired
        assertTrue(check(library))
        assertEquals(listOf("tt1001:3:4"), alerts())
        assertEquals(1, NotifyLog.read(store()).size)
        assertEquals(false, check(library))
        assertEquals(3, asked.size)
    }

    @Test fun notBeforeTheNextCheckIsDue() {
        val library = listOf(show())
        groups["ka"] = emptyList()
        check(library)
        groups["ka"] = listOf("FLUX")
        NotifyChecks.startEpisodes(screen, alice, library)
        await("episodes")
        assertEquals(1, asked.size)
        assertEquals(emptyList<String>(), alerts())
    }

    @Test fun watchingAnEarlierEpisodeKeepsItWaitingAndWatchingItDropsIt() {
        airedOn = today.minusDays(2)
        val library = show()
        library.getJSONObject("state").put("lastWatched", java.time.Instant.now().minusSeconds(3 * 86_400).toString())
        groups["ka"] = emptyList()
        check(listOf(library))
        // Still on S3E3, watched again after the new one aired.
        library.getJSONObject("state").put("lastWatched", java.time.Instant.now().toString())
        check(listOf(library))
        assertEquals(2, asked.size)
        library.getJSONObject("state").put("video_id", "tt1001:3:5")
        groups["ka"] = listOf("FLUX")
        assertEquals(false, check(listOf(library)))
        assertEquals(2, asked.size)
        assertEquals(emptyList<String>(), alerts())
    }

    @Test fun aWaitingEpisodeSurvivesARestart() {
        val library = listOf(show())
        groups["ka"] = emptyList()
        check(library)
        restart()
        groups["ka"] = listOf("FLUX")
        assertTrue(check(library))
        restart()
        assertEquals(false, check(library))
        assertEquals(listOf("tt1001:3:4"), alerts())
        assertEquals(2, asked.size)
    }

    @Test fun anAddOnErrorStaysQuietAndTheAlertComesLater() {
        val library = listOf(show())
        groups["ka"] = null // HTTP 500
        assertEquals(false, check(library))
        assertEquals(emptyList<String>(), alerts())
        groups["ka"] = listOf("FLUX")
        assertTrue(check(library))
        assertEquals(listOf("tt1001:3:4"), alerts())
    }

    @Test fun withNoStreamAddOnTheAirDateStillAlerts() {
        noStreams += "ka"
        assertTrue(check(listOf(show())))
        assertEquals(listOf("tt1001:3:4"), alerts())
        assertEquals(0, asked.size)
    }

    @Test fun eachProfileAsksItsOwnAddOnAndKeepsItsOwnAlerts() {
        val library = listOf(show())
        val bob = Profiles.all(screen).first { it.name == "Bob" }
        groups["ka"] = listOf("FLUX")
        groups["kb"] = emptyList()
        assertTrue(check(library))
        Profiles.setActive(screen, bob.id)
        assertEquals(false, check(library, bob))
        assertEquals(emptyList<String>(), alerts())
        assertEquals(listOf(path, "/kb/stream/series/tt1001:3:4.json"), asked.toList())
    }

    @Test fun theSizeFloorGoesByTheEpisodesLength() {
        val library = listOf(show())
        groups["ka"] = listOf("FLUX")
        size = 200_000_000L // 0.2 GB: far too small for 45 minutes of 2160p
        assertEquals(false, check(library))
        size = 1_600_000_000L // over the floor for 45 minutes (1.5 GB), under it for a 90 minute film
        assertTrue(check(library))
    }

    @Test fun givesUpQuietlyThirtyDaysAfterTheAirDate() {
        val library = listOf(show())
        groups["ka"] = emptyList()
        check(library)
        // The same waiting episode, aired 31 days ago, and TMDB no longer lists it in the week it looks at.
        val key = "$NOTIFY_KEY@${alice.id}"
        val prefs = screen.getSharedPreferences("settings", 0)
        val saved = JSONObject(prefs.getString(key, null)!!)
        saved.getJSONArray("pending").getJSONObject(0).put("day", today.toEpochDay() - 31)
        prefs.edit().putString(key, saved.toString()).commit()
        Http.keep(Tmdb.exploreUrl("tv/1", mapOf("append_to_response" to "external_ids")), null, "{\"id\":1,\"adult\":false,\"name\":\"Series 1\"}")
        Http.keep(Tmdb.seasonUrl(1, 3), null, "{}")
        restart()
        groups["ka"] = listOf("FLUX")
        assertEquals(false, check(library))
        assertEquals(1, asked.size)
        assertEquals(emptyList<String>(), alerts())
    }

    @Test fun twentyShowsAskTenAtMostPerCheckAndEachAlertsOnce() {
        val library = (1..20).map { show(it) }
        groups["ka"] = emptyList()
        val perCheck = ArrayList<Int>()
        fun pass() {
            val before = asked.size
            check(library)
            perCheck += asked.size - before
        }
        repeat(6) { pass() } // four shows looked up a check: all twenty are waiting by the fifth
        assertEquals(listOf(4, 8, 10, 10, 10, 10), perCheck)
        assertEquals("all twenty have been asked", 20, asked.distinct().size)
        groups["ka"] = listOf("FLUX")
        repeat(3) { pass() }
        assertEquals(listOf(10, 10, 0), perCheck.takeLast(3))
        assertEquals(20, alerts().size)
        assertEquals(20, alerts().distinct().size)
    }

    /** The waiting episode as it would be [days] after its air date. */
    private fun aired(days: Long) {
        val key = "$NOTIFY_KEY@${alice.id}"
        val prefs = screen.getSharedPreferences("settings", 0)
        val saved = JSONObject(prefs.getString(key, null)!!)
        saved.getJSONArray("pending").getJSONObject(0).put("day", today.toEpochDay() - days)
        prefs.edit().putString(key, saved.toString()).commit()
        restart()
    }

    @Test fun anHdtvCopyCountsFromTwoDaysAfterTheAirDate() {
        val library = listOf(show())
        groups["ka"] = listOf("FLUX")
        release = "HDTV"
        assertEquals(false, check(library))
        aired(1)
        assertEquals(false, check(library))
        aired(2)
        assertTrue(check(library))
        assertEquals(listOf("tt1001:3:4"), alerts())
    }

    @Test fun aCopyWithNoSizeCountsFromTwoDaysAfterTheAirDate() {
        val library = listOf(show())
        groups["ka"] = listOf("FLUX")
        size = 0
        assertEquals(false, check(library))
        aired(2)
        assertTrue(check(library))
    }

    @Test fun aCameraCopyNeverCounts() {
        val library = listOf(show())
        groups["ka"] = listOf("FLUX")
        release = "HDCAM"
        assertEquals(false, check(library))
        aired(5)
        assertEquals(false, check(library))
        assertEquals(emptyList<String>(), alerts())
        assertEquals(2, asked.size)
    }

    @Test fun aShowWithNoImdbIdAlertsOnItsAirDate() {
        val entry = show()
        entry.put("_id", "tmdb:1")
        entry.getJSONObject("state").put("video_id", "tmdb:1:3:3")
        groups["ka"] = emptyList()
        assertTrue(check(listOf(entry)))
        assertEquals(listOf("tmdb:1:3:4"), alerts())
        assertEquals(0, asked.size)
    }

    @Test fun theFourthEpisodeReachesTheThirdAddOn() {
        val library = (1..4).map { show(it) }
        installed = 3
        holder = { 0 }
        groups["ka"] = listOf("FLUX")
        check(library)
        assertEquals(emptyList<String>(), alerts())
        // Only the third add-on has the episode the first check came to last, short of requests; nobody has the others.
        val fourth = asked.last().substringAfter("/series/").substringBefore(":")
        holder = { if (fourth in it) 3 else 0 }
        repeat(3) { check(library) }
        assertEquals(listOf("$fourth:3:4"), alerts())
    }

    @Test fun theTwelfthOfTwelveAddOnsIsReached() {
        val library = listOf(show())
        installed = 12
        holder = { 12 }
        groups["ka"] = listOf("FLUX")
        check(library)
        assertEquals(10, asked.size)
        check(library)
        assertEquals(listOf("tt1001:3:4"), alerts())
    }

    @Test fun aWeekOnANeverFoundEpisodeIsAskedOnceADay() {
        val library = listOf(show())
        groups["ka"] = emptyList()
        check(library)
        aired(7)
        check(library)
        assertEquals("asked less than a day ago", 1, asked.size)
        val key = "$NOTIFY_KEY@${alice.id}"
        val prefs = screen.getSharedPreferences("settings", 0)
        val saved = JSONObject(prefs.getString(key, null)!!)
        saved.getJSONArray("pending").getJSONObject(0).put("at", System.currentTimeMillis() - 25 * H)
        prefs.edit().putString(key, saved.toString()).commit()
        restart()
        check(library)
        assertEquals(2, asked.size)
    }

    @Test fun slowAddOnsThatUseUpACheckDoNotHideTheLaterOnes() {
        val library = listOf(show())
        installed = 8
        holder = { 8 }
        slow = setOf(1, 2, 3, 4) // eight seconds each to be given up on: the check's thirty run out in the fourth
        groups["ka"] = listOf("FLUX")
        check(library)
        assertEquals(emptyList<String>(), alerts())
        check(library)
        assertEquals(listOf("tt1001:3:4"), alerts())
    }
}
