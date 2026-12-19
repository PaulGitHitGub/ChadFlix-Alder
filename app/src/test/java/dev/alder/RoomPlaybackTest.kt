package dev.alder

import kotlin.math.abs

import org.junit.Assert.*
import org.junit.Test

internal open class RoomPlaybackFixture : RoomFixture() {
    protected fun online() {
        join()
        link.online()
    }

    private var length = 80000L
    /** The pass-6 film, so the logged positions fit. The fixture's room clock is 1000 ms ahead of [time]. */
    protected fun film() {
        length = 6180000
        link.receive("TITLE", """"movie":"tt1234567","g":1,"duration":$length,"fpsMilli":23976""")
    }

    protected fun timeline(rev: Int, mode: String, cause: String, media: Long = 0, host: Int = 1,
                           term: Int = 1, actor: Int = 2, at: Long = time + 1000,
                           phase: String = "watching", included: Boolean = true) {
        val until = when (mode) {
            "running" -> at + length - media
            "hold" -> at + if (cause == "buffer") 10000 else 15000
            else -> 0L
        }
        link.receive("HOST", """"member":$host,"term":$term,"previous":1,"until":0""")
        link.receive("PEOPLE", """"g":1,"seq":$rev,"members":[[1,"Jo","$phase",$included,$included],[2,"Pat","watching",true,true]]""")
        link.receive("STATE", """"g":1,"rev":$rev,"mode":"$mode","cause":"$cause","media":$media,"actor":$actor,"at":$at,"until":$until""")
    }
    protected fun sent(type: String) = link.sent.filter { it.getString("type") == type }
    protected fun phases() = sent("STATUS").map { it.getString("phase") }
    protected fun ack() {
        for (m in link.sent.filter { it.has("id") }) link.receive("ACK", """"id":${m.getLong("id")}""")
    }
}

internal class RoomPlaybackTest : RoomPlaybackFixture() {
    private inner class FakeDeck : RoomPlayback.Deck {
        override var foreground = true
        var base = 0L
        var since = time
        var frozen = false
        var seekMs = 0L
        var seekGrowth = 0L // each seek's landing takes this much longer than the one before
        override val position get() = base + if (playing) time - since else 0
        var ahead = 0L
        var fills = false // a landing's bytes keep coming, a second of film a second, as on a slow range that never stops
        var seekAt = 0L
        override val buffered get() = position + ahead + if (fills && buffering) time - seekAt else 0
        override var buffering = false
        override val ready get() = !buffering
        override val playing get() = play && ready
        override var outputPcm = false
        override var speed = 1f
        val pausedStalled = mutableListOf<Boolean>()
        override var play = false
            set(value) {
                if (field == value) return
                if (!value) pausedStalled += playback.stalled
                base = position
                since = time
                field = value
            }
        val seeks = mutableListOf<Long>()
        val timings = mutableListOf<Triple<Int, Long, Long>>()
        override fun seekLanded(attempt: Int, elapsedMs: Long, leadMs: Long) {
            timings += Triple(attempt, elapsedMs, leadMs)
        }
        val samples = mutableListOf<Triple<Long, Long, String>>()
        override fun driftSample(errorMs: Long, leadMs: Long, action: String) {
            samples += Triple(errorMs, leadMs, action)
        }
        val seen = mutableListOf<Triple<Long, Long, Long>>()
        override fun stateSeen(rev: Long, pastAtMs: Long, queuedMs: Long) {
            seen += Triple(rev, pastAtMs, queuedMs)
        }
        var recovers = -1
        val short = mutableListOf<Pair<Long, Long>>()
        override fun reopenFellShort(shortMs: Long, leadMs: Long) { short += shortMs to leadMs }
        override fun recover(): Boolean {
            if (recovers < 0) return false
            recovers++
            playback.detach()
            return true
        }
        var discarded = 0
        override fun discardScrub() { discarded++ }
        override fun seek(position: Long) {
            seeks += position
            seekAt = time
            if (frozen) return
            if (seekMs > 0) {
                buffering = true
                val landing = seeks.size // a seek made after this one replaces it: Media3 never lands the older one
                val takes = seekMs
                seekMs += seekGrowth
                post(takes) {
                    if (landing != seeks.size) return@post
                    base = position
                    since = time
                    buffering = false
                    playback.mediaChanged()
                }
            } else { base = position; since = time }
        }
    }
    private val player = FakeDeck()
    private val notices = mutableListOf<RoomControls?>()
    private lateinit var playback: RoomPlayback
    // Most of these TVs have landed a new range at once before, so they aim a second ahead.
    private fun bind(landed: Boolean = true) {
        online()
        if (landed) room.landings.record(0)
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind()
    }

    private val ponged = mutableSetOf<Long>()
    /** [ms] with every heartbeat answered, as a link that stays up. */
    private fun live(ms: Long) {
        var t = 0L
        while (t < ms) {
            val step = minOf(100L, ms - t)
            tick(step)
            t += step
            for (m in link.sent.filter { it.getString("type") == "PING" }) {
                val a = m.getLong("a")
                if (ponged.add(a)) link.receive("PONG", """"a":$a,"b":${a + 1000},"c":${a + 1000},"rev":${m.getLong("rev")}""")
            }
        }
    }

    /** Pass 14 item 5a: the tester's rhythm on the host (Fast Forward ×12, 120 s, every 7 s, on a remux whose new range takes
     *  5.5 s): each batch is one SEEK and one decoder seek, as .26's player makes one seekTo. The room's landing hold waits for
     *  every TV in the film, the host's own landing too, so nothing lands late and no catch-up or reopen follows. */
    @Test fun eachFastForwardBatchIsOneDecoderSeekOnTheHost() {
        bind()
        film()
        player.seekMs = 5500
        player.recovers = 0
        timeline(2, "running", "start", at = time + 1000)
        live(3000)
        var rev = 3
        var target = 600000L
        repeat(6) {
            val seeks = player.seeks.size
            val reports = phases().size
            target += 120000
            assertNotNull(playback.seek(target))
            ack()
            timeline(rev++, "hold", "seek", target, actor = 1, at = time)
            live(5600) // landed
            assertEquals("buffered", phases().drop(reports).single())
            ack()
            timeline(rev++, "running", "continue", target, actor = 0, at = time + 600)
            live(1400)
            assertEquals(listOf(target), player.seeks.drop(seeks))
            assertTrue(player.play)
        }
        assertEquals(6, sent("SEEK").size)
        assertEquals(0, player.recovers)
    }

    /** Pass 14 item 5a: a batch that comes while the last one's landing is still in flight (7.5 s landings, 7 s apart) costs
     *  one decoder seek too, made at once: the new target replaces the landing in flight (it used to wait for the old one to
     *  land, one more range and flush), and the last lands once, with no catch-up. */
    @Test fun aBatchDuringTheLastOnesLandingReplacesItWithOneSeek() {
        bind()
        film()
        player.seekMs = 7500
        player.recovers = 0
        timeline(2, "running", "start", at = time + 1000)
        live(3000)
        var rev = 3
        var target = 600000L
        repeat(6) {
            val seeks = player.seeks.size
            target += 120000
            assertNotNull(playback.seek(target))
            ack()
            timeline(rev++, "hold", "seek", target, actor = 1, at = time)
            live(100)
            assertEquals("at once, over the landing in flight", listOf(target), player.seeks.drop(seeks))
            live(6900)
            assertEquals(listOf(target), player.seeks.drop(seeks))
        }
        live(600) // the last one lands, 7.5 s after its seek
        assertEquals("buffered", phases().last())
        ack()
        timeline(rev, "running", "continue", target, actor = 0, at = time + 600)
        live(2000)
        assertTrue(player.play)
        assertEquals(6, player.seeks.size)
        assertEquals(0, player.recovers)
    }

    /** Review 14 (M1, S2): a landing longer than the room's hold leaves this TV behind a room that runs on without it. Each
     *  catch-up after it lands where it aimed but late (a slower range each time, 3 to 9 s): it waits, Catching Up, and aims
     *  again with the lead it just learned, one seek at a time, and is never reopened. It used to reopen after the third. */
    @Test fun catchUpsThatLandLateOnTheirAimWaitAndAimAgainAndNeverReopen() {
        bind()
        film()
        player.recovers = 0
        player.seekMs = 3000
        player.seekGrowth = 2000
        player.base = 598000
        timeline(2, "running", "continue", 600000, actor = 0, phase = "catching") // the hold ran out without it
        for (i in 1..600) {
            ack()
            live(100)
            if (player.seeks.size == 4) { player.seekGrowth = 0; player.seekMs = 9000 }
            if (player.play) break
            assertTrue("Catching Up", playback.controls!!.catching)
        }
        assertEquals(0, player.recovers)
        assertEquals(5, player.seeks.size)
        assertEquals("one seek in flight at a time: each lands, then the next", 5, player.timings.size)
        assertTrue(player.play)
        live(1000)
        assertTrue(abs(player.position - room.positionMs()) <= 100)
    }

    /** Re-check 14 (S3): landings that reach their aims but always take longer than the farthest lead (30 s, bytes coming all
     *  along) would catch up for good. Six in a row aimed at the farthest lead and still late end as one miss (a reopen). */
    @Test fun sixLateLandingsAtTheFarthestLeadEndAsOneMiss() {
        bind()
        film()
        player.recovers = 0
        player.seekMs = 30000
        player.fills = true
        player.base = 598000
        timeline(2, "running", "continue", 600000, actor = 0, phase = "catching")
        for (i in 1..4000) {
            ack()
            live(100)
            if (player.recovers > 0) break
        }
        assertEquals(1, player.recovers)
        // The first aim with what this TV knew (1 s), then 25 s, the farthest, six times: seven landings, all on their aims.
        assertEquals(7, player.seeks.size)
        assertEquals(7, player.timings.size)
    }

    /** A copy whose aims land nowhere near where they went (the decoder never moves) is still reopened after three. */
    @Test fun aimsThatLandNowhereStillReopenAfterThree() {
        bind()
        film()
        player.recovers = 0
        player.frozen = true
        player.base = 598000
        timeline(2, "running", "continue", 600000, actor = 0, phase = "catching")
        ack()
        live(1000)
        assertEquals(3, player.seeks.size)
        assertEquals(1, player.recovers)
    }

    /** The guest's side of the same batches: one decoder seek for each of the host's jumps. */
    @Test fun eachOfTheHostsBatchesIsOneDecoderSeekOnAGuest() {
        bind()
        film()
        player.seekMs = 7500
        player.recovers = 0
        timeline(2, "running", "start", at = time + 1000, host = 2)
        live(3000)
        var rev = 3
        var target = 600000L
        repeat(6) {
            val seeks = player.seeks.size
            target += 120000
            timeline(rev++, "hold", "seek", target, host = 2, actor = 2, at = time)
            live(300)
            assertEquals("after the guest's 150 ms, over the landing in flight", listOf(target), player.seeks.drop(seeks))
            live(6700)
            assertEquals(listOf(target), player.seeks.drop(seeks))
        }
        assertEquals(0, player.recovers)
    }

    @Test fun startAndResumeUseClockAndPauseIsImmediatelySilentWithNoEcho() {
        bind()
        timeline(2, "running", "start", at = time + 4000)
        tick(2999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        tick(300)
        assertEquals(1L, playback.toggle())
        assertFalse(player.play)
        assertNull(playback.toggle())
        playback.mediaChanged()
        tick()
        assertFalse(player.play)
        assertEquals(1, sent("PAUSE").size)
        timeline(3, "paused", "pause", 300)
        assertEquals("Pat", playback.controls!!.pausedBy!!.name)
        playback.toggle()
        playback.play()
        assertEquals(1, sent("PLAY").size)
        assertFalse(player.play)
        timeline(4, "running", "play", 300, at = time + 1500)
        ack()
        tick(499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertTrue(player.seeks.isEmpty())
    }

    // Pass 6, B Play 3: staging 7 started this guest at once and it ran 1.66 s behind until the next Pause.
    @Test fun aStartDelivered1660msLateSeeksAheadAtOnceInsteadOfRunningBehind() {
        bind()
        player.base = 20100
        timeline(2, "paused", "pause", 20000, host = 2)
        val at = time + 1500
        tick(2160)
        timeline(3, "running", "continue", 20000, host = 2, at = at)
        assertFalse(player.play)
        assertEquals(listOf(22660L), player.seeks)
        assertEquals(Triple(3L, 1660L, 0L), player.seen.last())
        tick(1000)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
    }

    // Pass 6, A +6: the start reached the early TV 855 ms late and staging 7 skipped 3.2 s of film.
    @Test fun aStartDeliveredUnder900msLateBeginsFromTheHeldFrameWithoutASeek() {
        bind()
        film()
        timeline(2, "hold", "seek", 336209, actor = 1)
        tick(50)
        assertEquals(listOf("buffered"), phases())
        ack()
        tick(4000)
        timeline(3, "running", "continue", 336209, at = time + 1000 - 855)
        assertTrue(player.play)
        tick(6000)
        assertTrue(player.play)
        assertEquals(listOf(336209L), player.seeks)
        assertEquals(listOf("buffered"), phases())
        assertFalse(playback.controls!!.catching)
        assertTrue(player.samples.isNotEmpty() && player.samples.all { it.first == -855L && it.third == "NORMAL" })
    }

    // Pass 6, A +1: TV1 landed in 74 ms and TV2 in 4318 ms. The room now asks the early TV again.
    @Test fun earlyLanderAnswersTheSecondRoundWithoutSeekingAndStartsOnTime() {
        bind()
        film()
        player.seekMs = 74
        timeline(2, "hold", "seek", 263110, actor = 1)
        tick(74)
        assertEquals(listOf("buffered"), phases())
        ack()
        tick(4318 - 74)
        timeline(3, "hold", "continue", 263110, actor = 1)
        assertEquals(listOf("buffered", "buffered"), phases())
        assertEquals(3L, sent("STATUS").last().getLong("rev"))
        ack()
        timeline(4, "running", "continue", 263110, at = time + 1500)
        tick(499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(listOf(263110L), player.seeks)
        assertEquals(listOf(Triple(1, 74L, 1000L)), player.timings)
    }

    // The same jump as staging 7 logged it: the start seen 1269 ms late, then a second seek to 270577.
    @Test fun aStartDelivered1269msLateStillMakesTheLoggedSeekAhead() {
        online()
        room.landings.record(5198)
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind()
        film()
        player.seekMs = 74
        timeline(2, "hold", "seek", 263110, actor = 1)
        tick(74)
        ack()
        tick(4318 - 74)
        timeline(3, "running", "continue", 263110, at = time + 1000 - 1269)
        assertEquals(listOf(263110L, 270577L), player.seeks)
        assertEquals(Triple(3L, 1269L, 0L), player.seen.last())
        ack()
        tick(6197)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
    }

    // review-int11 (Opus SHOULD 1): a service from before the field answers it by dropping the seat.
    @Test fun pauseCarriesNoFrameForAServiceThatDoesNotSayItTakesOne() {
        bind()
        link.level = 1
        timeline(2, "running", "continue", 0)
        tick(1500)
        assertNotNull(playback.pause())
        assertFalse(player.play)
        assertFalse(sent("PAUSE").single().has("media"))
    }

    // Pass 6, A Play 3: the room paused 125 ms past the host's own frame and the host sought for 7.0 s.
    @Test fun pauseSendsThisTvsFrameAndTheHostNeverSeeksToItsOwnPause() {
        bind()
        film()
        player.base = 200000
        timeline(2, "running", "continue", 200000)
        tick(15312)
        assertNotNull(playback.pause())
        assertEquals(215312L, sent("PAUSE").single().getLong("media"))
        tick(125)
        timeline(3, "paused", "pause", 215312, actor = 1)
        ack()
        tick(5000)
        assertNotNull(playback.play())
        timeline(4, "hold", "play", 215312, actor = 1)
        assertEquals(listOf("buffered"), phases())
        timeline(5, "running", "continue", 215312, at = time + 1500)
        ack()
        tick(499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertTrue(player.seeks.isEmpty())
    }

    @Test fun guestStoppedPastThePauseAnchorStaysPutAndStartsWhenTheRoomReachesIt() {
        bind()
        film()
        player.base = 215520
        timeline(2, "paused", "pause", 215312, host = 2)
        timeline(3, "hold", "play", 215312, host = 2)
        assertEquals(listOf("buffered"), phases())
        // Pass 6, B Play 3: this guest took 2149 ms to answer, so the room asks both TVs once more.
        tick(2149)
        timeline(4, "hold", "continue", 215312, host = 2)
        assertEquals(listOf("buffered", "buffered"), phases())
        timeline(5, "running", "continue", 215312, host = 2, at = time + 1500)
        tick(500 + 207)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
    }

    @Test fun aRoomWaitMakesNoSeekOnATvThatStoppedJustPastItsAnchor() {
        bind()
        timeline(2, "running", "start")
        tick(5000)
        // Another TV returned. The room froze at 4700 and this one stopped 300 ms later.
        timeline(3, "hold", "continue", 4700)
        assertEquals(listOf("buffered"), phases())
        timeline(4, "running", "continue", 4700, at = time + 1500)
        tick(799)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
    }

    @Test fun pausedTvOutsideTheBoundsSeeksAndPlayWaitsForItsLanding() {
        bind()
        player.base = 20900
        timeline(2, "paused", "pause", 20000, host = 2)
        player.base = 19100
        timeline(3, "paused", "pause", 20000, host = 2)
        assertTrue(player.seeks.isEmpty())
        player.base = 20901
        timeline(4, "paused", "pause", 20000, host = 2)
        player.base = 19099
        player.seekMs = 3100
        timeline(5, "paused", "pause", 20000, host = 2)
        assertEquals(listOf(20000L, 20000L), player.seeks)
        tick(1000)
        timeline(6, "hold", "play", 20000, host = 2)
        tick(2099)
        assertTrue(phases().isEmpty())
        tick(1)
        assertEquals(listOf("buffered"), phases())
        assertEquals(2, player.seeks.size)
    }

    @Test fun coveredTvGivesUpItsPlaceInALandingHoldButNotABufferingWait() {
        bind()
        timeline(2, "paused", "pause")
        player.foreground = false
        timeline(3, "hold", "play")
        assertEquals(listOf("catching", "buffered"), phases())
        assertEquals(listOf(3L, 3L), sent("STATUS").map { it.getLong("rev") })
        timeline(4, "hold", "buffer", phase = "catching")
        assertEquals(listOf("catching", "buffered", "catching"), phases())
        assertFalse(player.play)
    }

    // review-int11 (Opus SHOULD 4, Neon SHOULD 2): two holds within a second throttled the covered
    // TV's answer, it was never sent again and the room waited its full 15 s.
    @Test fun aCoveredTvSendsItsThrottledAnswerAgain() {
        bind()
        timeline(2, "paused", "pause")
        player.foreground = false
        timeline(3, "hold", "play")
        assertEquals(listOf("catching", "buffered"), phases())
        link.receive("ERROR", """"id":2,"reason":"throttled","retryMs":1000""")
        tick(999)
        assertEquals(2, phases().size)
        tick(1)
        assertEquals(listOf("catching", "buffered", "catching", "buffered"), phases())
        assertEquals(listOf(3L, 3L, 3L, 3L), sent("STATUS").map { it.getLong("rev") })
        assertFalse(player.play)
    }

    @Test fun throttledLandingReportIsSentAgain() {
        bind()
        timeline(2, "hold", "seek", 24000)
        tick(50)
        assertEquals(listOf("buffered"), phases())
        link.receive("ERROR", """"id":1,"reason":"throttled","retryMs":1000""")
        tick(999)
        assertEquals(1, phases().size)
        tick(1)
        assertEquals(listOf("buffered", "buffered"), phases())
    }

    @Test fun aTvParked100msShortOfTheAnchorStartsThatMuchBeforeTheScheduledInstant() {
        bind()
        player.base = 19900
        timeline(2, "paused", "pause", 20000)
        timeline(3, "running", "play", 20000, at = time + 1500)
        tick(399)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        tick(100)
        assertEquals(20000L, player.position)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
    }

    // review-int11 (Opus SHOULD 2, Neon SHOULD 3): a start seen 700 ms late left this guest 700 ms
    // behind, the host's Pause then made it seek for seconds and the next Play waited for that.
    @Test fun aGuestRunning700msBehindNeitherSeeksAtTheNextPauseNorStaysBehindAfterPlay() {
        bind()
        film()
        player.base = 100000
        timeline(2, "hold", "seek", 100000, host = 2)
        tick(200)
        ack()
        timeline(3, "running", "continue", 100000, host = 2, at = time + 1000 - 700)
        assertTrue(player.play)
        tick(5000)
        assertEquals(room.positionMs() - 700, player.position)
        // The host pauses on its own frame. This TV hears it 60 ms later.
        val anchor = room.positionMs()
        tick(60)
        timeline(4, "paused", "pause", anchor, host = 2)
        assertEquals(anchor - 640, player.position)
        tick(3000)
        timeline(5, "hold", "play", anchor, host = 2)
        assertEquals("buffered", phases().last())
        timeline(6, "running", "continue", anchor, host = 2, at = time + 1500)
        assertTrue("the gap is longer than the lead, so it starts at once", player.play)
        tick(500)
        assertEquals(room.positionMs() - 140, player.position)
        // With a lead longer than the gap nothing is left of it.
        timeline(7, "paused", "pause", player.position + 640, host = 2)
        timeline(8, "hold", "play", player.position + 640, host = 2)
        timeline(9, "running", "continue", player.position + 640, host = 2, at = time + 2000)
        tick(359)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        tick(640)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
    }

    @Test fun scheduledStartCannotSurvivePauseLossOrNewGeneration() {
        bind()
        timeline(2, "running", "start", at = time + 4000)
        timeline(3, "paused", "pause")
        tick(3000)
        assertFalse(player.play)
        timeline(4, "running", "play", at = time + 1500)
        link.view(2, 5)
        tick(700)
        assertFalse(player.play)
        assertNull(playback.controls)
        assertNull(playback.play())
        link.lose()
        tick(200)
        assertFalse(player.play)
    }

    @Test fun onlyHostCanCommitAndPromotionDoesNotMoveTheMovie() {
        bind()
        timeline(2, "running", "start", host = 2)
        assertNull(playback.seek(4000))
        assertNull(playback.seek(7000, skip = true))
        assertTrue(notices.last()!!.hostOnly)
        tick(200)
        timeline(2, "running", "start", term = 2, at = time + 800)
        assertTrue(player.seeks.isEmpty())
        assertTrue(player.play)
        playback.seek(90000)
        playback.seek(8000)
        val seek = sent("SEEK").single()
        assertEquals(79000L, seek.getLong("media"))
        assertEquals(2, seek.getInt("term"))
        assertTrue(player.seeks.isEmpty())
        timeline(3, "paused", "seek", 79000, term = 2)
        repeat(3) { playback.mediaChanged(); tick() }
        tick(200)
        assertEquals(listOf(79000L), player.seeks)
        assertFalse(player.play)
    }

    @Test fun pausedHostForwardsOnlyNewestInFlightTargetBeforePlay() {
        bind()
        timeline(2, "paused", "pause")
        playback.seek(19000)
        playback.seek(17000)
        playback.seek(12000)
        playback.play()
        timeline(3, "paused", "seek", 19000, actor = 1)
        assertTrue(player.seeks.isEmpty() && sent("PLAY").isEmpty())
        assertEquals(listOf(19000L, 12000L), sent("SEEK").map { it.getLong("media") })
        timeline(4, "paused", "seek", 12000, actor = 1)
        assertEquals(4L, sent("PLAY").single().getLong("rev"))
        timeline(5, "hold", "play", 12000, actor = 1)
        tick(50)
        assertEquals(listOf(12000L), player.seeks)
        assertEquals(listOf("buffered"), phases())
        assertFalse(player.play)
    }

    @Test fun lossDuringOpenJumpDiscardsThePendingHostReplacement() {
        bind()
        timeline(2, "hold", "seek", 9000, actor = 1)
        playback.seek(15000)
        playback.seek(19000)
        val prior = link
        link.lose()
        tick(100)
        assertFalse(player.play)
        assertEquals(1, prior.sent.count { it.getString("type") == "SEEK" })
        assertNull(playback.controls)
    }

    @Test fun rapidGuestRewindsLandOnceAcrossPlayHoldAndScheduledResume() {
        bind()
        player.base = 72000L
        player.seekMs = 3500
        repeat(12) { i ->
            timeline(i + 2, "paused", "seek", 68000L - i * 4000, host = 2)
            tick(75)
        }
        tick(75)
        assertEquals(listOf(24000L), player.seeks)
        timeline(14, "hold", "play", 24000, host = 2)
        tick(3499)
        assertFalse(player.play)
        assertTrue(phases().isEmpty())
        tick(1)
        assertEquals(listOf("buffered"), phases())
        timeline(15, "running", "continue", 24000, host = 2, at = time + 1500)
        ack()
        tick(499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf(24000L), player.seeks)
        assertFalse(playback.controls!!.retry || playback.controls!!.catching)
    }

    @Test fun timedOutSeekCarriesItsMeasuredLeadThroughReleaseAndMakesOneAheadLanding() {
        online()
        room.landings.record(16000) // this TV's ranges are known to take this long, so it is waited for
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind()
        player.seekMs = 16500
        timeline(2, "hold", "skip", 24000, host = 2)
        tick(15000)
        link.pong(2)
        player.seekMs = 5400
        timeline(3, "running", "continue", 24000, host = 2, at = time + 1500)
        tick(500)
        assertTrue(playback.controls!!.catching)
        ack()
        tick(1150)
        // 1150 ms behind at READY. Aim 16500 + 1000 ms ahead of the moving anchor.
        assertEquals(listOf(24000L, 42650L), player.seeks)
        tick(13350)
        link.pong(3)
        tick(4149)
        assertFalse(player.play)
        tick(1)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.play)
        assertEquals(listOf("catching", "watching"), phases())
        assertEquals(2, player.seeks.size)
    }

    @Test fun leadUsesThisTvsRollingP90WithAColdStartAndOneSecondMargin() {
        val history = RoomLandings()
        // Before a first landing: what a new range cost in the three-TV pass.
        assertEquals(6000L, history.lead())
        history.record(6100)
        history.record(5400)
        repeat(8) { history.record(200) }
        assertEquals(6400L, history.lead())
        history.record(200)
        assertEquals(1200L, history.lead())
    }

    // Pass 8: four reopens aimed 13 s ahead were ready after 6.2 to 10.7 s and stood still for the
    // rest. A reopen aims a second past the middle one of this TV's opens, and is never early by much.
    @Test fun aReopenAimsASecondPastTheMiddleOfItsRecentOpensAndColdPastSixSeconds() {
        val history = RoomLandings()
        history.record(200) // seeks are their own history
        assertEquals(7000L, history.lead(open = true))
        // One slow open says little: the same TV took 11.3 s and then 6.2 s.
        history.record(11279, open = true)
        assertEquals(7000L, history.lead(open = true))
        history.record(6236, open = true)
        assertEquals(7236L, history.lead(open = true))
        assertEquals(1200L, history.lead())
        // A TV whose opens are always slower is believed at the second, and no lead outlasts a hold by much.
        val slow = RoomLandings()
        slow.record(10670, open = true)
        assertEquals(7000L, slow.lead(open = true))
        slow.record(9728, open = true)
        assertEquals(10728L, slow.lead(open = true))
        // One lucky open does not bring its aim down for the next ten.
        repeat(6) { slow.record(10670, open = true) }
        slow.record(5236, open = true)
        assertEquals(11670L, slow.lead(open = true))
        repeat(10) { slow.record(40000, open = true) }
        assertEquals(25000L, slow.lead(open = true))
        // A reopen that cost a second landing is believed at once.
        val missed = RoomLandings()
        missed.record(10670, open = true)
        missed.slowOpen()
        assertEquals(11670L, missed.lead(open = true))
    }

    // After fix 15 a reopen aims about 7 s ahead instead of 13, so it often comes a little late. A TV
    // that started 0.5 s behind stayed there: drift under a second is never sought away. It has the
    // room in its buffer, lands there once more and starts on the room's frame.
    @Test fun aReopenThatLandsHalfASecondLateLandsFromItsBufferOnTheRoomsFrame() {
        online()
        player.base = 20500
        player.ahead = 12000
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertEquals(listOf(22000L), player.seeks)
        assertFalse(player.play)
        ack()
        tick(1000)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(1, player.seeks.size)
        assertTrue(player.short.isEmpty())
    }

    // Without the room in its buffer a new range would cost seconds for half of one: it plays from the frame it holds.
    @Test fun aReopenALittleLateWithoutTheRoomInItsBufferStartsFromTheFrameItHolds() {
        online()
        player.base = 20500
        player.ahead = 2000
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertTrue(player.play)
        assertTrue(player.seeks.isEmpty())
    }

    // A reopen that took 1.7 s longer than it aimed for has the room in its buffer: one landing
    // from there, and it plays a second later.
    @Test fun aReopenThatLandsLateFindsTheRoomInItsBufferAndIsASecondFromPlaying() {
        online()
        player.base = 19300
        player.ahead = 12000
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertEquals(listOf(22000L), player.seeks)
        ack()
        tick(999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(1, player.seeks.size)
    }

    // Pass 8, 11:41 PM: a reopen took 11.3 s with 5.4 s buffered at the end and more coming in three
    // times as fast as the room moves. Aimed 6 s ahead, it waits for that instead of throwing it away
    // for a new range.
    @Test fun aLateReopenStillLoadingTowardTheRoomWaitsForItsBufferInsteadOfANewRange() {
        online()
        player.base = 15700
        player.ahead = 5400
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        ack()
        repeat(14) {
            assertTrue(player.seeks.isEmpty())
            player.ahead += 300
            tick(100)
        }
        player.ahead += 300
        tick(100)
        assertEquals(listOf(room.positionMs() + 1000), player.seeks)
        assertTrue(player.buffered - player.seeks[0] >= 2000)
        tick(1000)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(1, player.seeks.size)
    }

    // A buffer that is not getting there costs half a second, then the new range is asked for. That
    // second landing is what a slow link pays for an aim taken from faster TVs: the next reopen aims
    // by this TV's own open, and the log says how short the buffer was.
    @Test fun aLateReopenWhoseBufferDoesNotReachTheRoomAsksForANewRangeAndAimsFartherNextTime() {
        online()
        room.landings.record(11300, open = true) // the reopen that is landing here
        assertEquals(7000L, room.landings.lead(open = true))
        player.base = 15700
        player.ahead = 5400
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        ack()
        tick(500)
        assertTrue(player.seeks.isEmpty())
        assertTrue(player.short.isEmpty())
        tick(100)
        assertEquals(listOf(room.positionMs() + 6000), player.seeks)
        assertEquals(listOf(3500L to 6000L), player.short)
        assertEquals(12300L, room.landings.lead(open = true))
    }

    // The wait for its buffer is counted per revision: a room that moved on gives the new target its own half second.
    @Test fun aLateReopenWaitingForItsBufferStartsTheWaitAgainWhenTheRoomMovesOn() {
        online()
        player.base = 15700
        player.ahead = 5400
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        ack()
        tick(400)
        timeline(3, "running", "continue", room.positionMs() - 1000, at = time, phase = "catching")
        ack()
        tick(500)
        assertTrue(player.seeks.isEmpty())
        tick(200)
        assertEquals(1, player.seeks.size)
    }

    // The film's last seconds have no two seconds after them, so there is no buffer to wait for,
    // and a reopen late there says nothing about this TV's link.
    @Test fun aLateReopenInTheFilmsLastSecondsDoesNotWaitForABufferThatCannotCome() {
        online()
        room.landings.record(11300, open = true)
        player.base = 75800
        player.ahead = 4200 // all of the film's 80 s
        timeline(2, "running", "continue", 76500, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertEquals(listOf(79999L), player.seeks)
        assertTrue(player.short.isEmpty())
        assertEquals(7000L, room.landings.lead(open = true))
    }

    @Test fun lateReopenPrefersRecentSeeksToColdSetupAndTheLastFastSample() {
        online()
        player.base = 12343
        room.landings.record(3400)
        room.landings.record(80)
        timeline(2, "running", "continue", 17343, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertEquals(listOf(22743L), player.seeks)
        ack()
        tick(4400)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
    }

    // Pass 7, 9:02 PM: a TV joining mid-film had no landing yet, aimed 1 s ahead, took 3909 ms, and its
    // reopen froze the room for 13 s. It now aims 6 s ahead and waits there for the room.
    @Test fun aTvWithNoLandingYetAimsSixSecondsAheadAndWaitsForTheRoom() {
        bind(landed = false)
        player.base = 7343 // where the room was when this TV began opening the file
        player.seekMs = 3909
        player.recovers = 0
        timeline(2, "running", "continue", 16343, at = time, phase = "catching")
        assertEquals(listOf(23343L), player.seeks)
        ack()
        tick(3909)
        assertFalse(player.play)
        tick(2090)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf("catching", "watching"), phases())
        assertEquals(0, player.recovers)
    }

    // What is already buffered lands at once, so even a TV with no landing yet aims just ahead.
    @Test fun aTvBehindInsideItsBufferAimsOneSecondAheadAndThatLandingTeachesNothing() {
        bind(landed = false)
        player.base = 17343
        player.ahead = 30000
        player.seekMs = 80
        timeline(2, "running", "continue", 21343, at = time, phase = "catching")
        assertEquals(listOf(23343L), player.seeks)
        ack()
        tick(1000)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(6000L, room.landings.lead())
    }

    // A reopen lands ahead of the room on purpose. The TV waits there and never seeks.
    @Test fun aTvAheadOfTheMovingRoomWaitsForItWithoutSeeking() {
        bind(landed = false)
        player.base = 24000
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        tick(2999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
        assertEquals(listOf("watching"), phases())
    }

    // Pass 7's fastest reopen took 6.1 s against the 13 s it aimed ahead. It landed 6.9 s early on a
    // TV whose seeks take 2.5 s, and staging 9 threw that landing away for a seek back into a new range.
    @Test fun aReopenThatLandsEarlyKeepsItsLandingAndWaitsForTheRoom() {
        online()
        room.landings.record(2500)
        player.base = 27900
        player.recovers = 0
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        tick(6899)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
        assertEquals(0, player.recovers)
        assertEquals(listOf("watching"), phases())
    }

    // The landing itself shortens this TV's lead. What it already aimed with still holds for this wait.
    @Test fun aCatchUpThatLandsFasterThanItAimedForWaitsInsteadOfSeekingBack() {
        bind(landed = false)
        player.base = 7343
        player.seekMs = 1000
        timeline(2, "running", "continue", 16343, at = time, phase = "catching")
        assertEquals(listOf(23343L), player.seeks)
        ack()
        tick(1000)
        assertEquals(2000L, room.landings.lead())
        tick(4999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf(23343L), player.seeks)
    }

    // Neon's re-check of fix 13: the room was at 30:00 when this TV reopened 13 s ahead of it, and
    // the host jumped back to 5:00 before the reopen landed. Staging 10 parked there for 25 minutes.
    @Test fun aReopenThatLandsAfterTheHostJumpedBackGoesToTheRoom() {
        online()
        film()
        room.landings.record(2500)
        player.base = 1813000
        timeline(3, "running", "continue", 300000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertEquals(listOf(304500L), player.seeks)
        tick(3499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf(304500L), player.seeks)
    }

    // A jump of ten seconds while a catch-up seek is still loading: what lands is the old room's
    // frame, 14 s ahead of the new one. A fresh aim is in step in 6 s.
    @Test fun aCatchUpThatLandsAfterTheHostJumpedBackGoesToTheRoom() {
        bind(landed = false)
        player.base = 7343
        player.seekMs = 3000
        timeline(2, "running", "continue", 50000, at = time, phase = "catching")
        assertEquals(listOf(57000L), player.seeks)
        ack()
        tick(1000)
        timeline(3, "running", "continue", 40000, at = time, phase = "catching")
        tick(2000)
        assertEquals(listOf(57000L, 49000L), player.seeks)
        ack()
        tick(5999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf(57000L, 49000L), player.seeks)
    }

    // No aim reaches past the farthest lead, whatever the revision says.
    @Test fun aTvParkedFartherAheadThanAnyAimReachesGoesToTheRoom() {
        online()
        room.landings.record(2500)
        player.base = 47001
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind(2)
        assertEquals(listOf(24500L), player.seeks)
    }

    // Aims count toward a reopen only while one catch-up is still missing. In step again, the next
    // correction starts fresh: from the buffer, and never as the fourth strike of a long evening.
    @Test fun everyCorrectionAfterTheTvIsBackInStepStartsItsAimsAgain() {
        bind(landed = false)
        player.recovers = 0
        player.ahead = 30000
        timeline(2, "running", "start")
        var answered = sent("PING").size
        fun pass(ms: Int) = repeat(ms / 100) { // with the link's heartbeat answered
            tick(100)
            val pings = sent("PING").size
            if (pings > answered) link.pong(2)
            answered = pings
        }
        repeat(4) { n ->
            player.base -= 1500
            for (i in 1..150) if (player.seeks.size == n) pass(100)
            assertEquals(n + 1, player.seeks.size)
            assertTrue(player.seeks.last() - room.positionMs() in 900..1000)
            ack()
            pass(3000)
            ack()
            assertTrue(player.play)
            assertEquals(room.positionMs(), player.position)
        }
        assertEquals(listOf(2, 2, 2, 2), player.timings.map { it.first })
        assertEquals(0, player.recovers)
    }

    @Test fun aTvFartherAheadThanALandingCostsSeeksBackInstead() {
        bind()
        player.base = 25000
        timeline(2, "running", "continue", 20000, at = time, phase = "catching")
        assertEquals(listOf(22000L), player.seeks)
    }

    // Pass 7, 9:20 PM: one TV sat on Catching Up for 47 s with no next step while the room went on.
    // It now reopens when the wait it asked for runs out, and not before: the others are waiting for it.
    @Test fun aDecoderStillEmptyWhenItsBufferingWaitRunsOutReopensWhateverTheRoomDoes() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(5000)
        player.buffering = true // the stream goes silent mid-film
        playback.mediaChanged()
        tick(1500)
        assertEquals(listOf("buffering"), phases())
        ack()
        timeline(3, "hold", "buffer", room.positionMs(), actor = 1)
        tick(8500) // empty for 10 s now, with 1.5 s of the wait left
        assertEquals(0, player.recovers)
        tick(1500)
        assertEquals(0, player.recovers)
        tick(50) // the range it asked for at the wait's frame has had its ten seconds too
        assertEquals("the wait is over, and the room has not said what follows", 0, player.recovers)
        tick(950)
        assertEquals("it asks", 1, sent("SNAPSHOT").size)
        tick(999)
        assertEquals(0, player.recovers)
        tick(1)
        assertEquals("no word in two seconds", 1, player.recovers)
        assertNull(room.playback)
        assertFalse("loading" in phases())
    }

    // Pass 11, row 19: the host, alone, stalled for 20 s. The room turns a wait nobody came back from
    // into a landing wait for the TVs still in the film, and that frame was 70 ms behind the wait's end
    // or more: 20 ms earlier the TV had reopened its copy, into the same stall, and was out 31.1 s on
    // two reopens. (Row 20, 35 s, had the frame 55 ms sooner and reopened at 26.5 s, as meant.)
    @Test fun aTvAloneInItsOwnWaitHearsWhatFollowsItBeforeItReopens() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(2500)
        runDry()
        tick(1500)
        ack()
        val frame = player.position + 1500
        timeline(3, "hold", "buffer", frame, actor = 1)
        tick(10080)
        assertEquals(0, player.recovers)
        timeline(4, "hold", "continue", frame, actor = 1)
        ack()
        tick(1500)
        link.pong()
        tick(7000) // 20 s after the bytes stopped they are back
        assertEquals("nothing reopened while the room stood still for it", 0, player.recovers)
        player.ahead = 2000
        player.buffering = false
        playback.mediaChanged()
        tick(100)
        assertEquals("buffered", phases().last())
        ack()
        timeline(5, "running", "continue", frame, at = time + 1500)
        tick(500)
        assertTrue("playing 21 s after the bytes stopped, on the frame it stopped on, no key", player.play)
        assertEquals(frame, player.position)
        assertEquals(0, player.recovers)
        assertEquals(listOf(frame), player.seeks)
    }

    // The room's word that the film goes on without this TV ends its wait at once: no second more.
    @Test fun theRoomGoingOnWithoutAnEmptyDecoderIsItsReopenAtOnce() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(5000)
        runDry()
        tick(1500)
        ack()
        val frame = player.position + 1500
        timeline(3, "hold", "buffer", frame, actor = 1)
        tick(9500)
        timeline(4, "running", "continue", frame, at = time + 1500) // the others, one lead before the ten seconds
        assertEquals(0, player.recovers)
        tick(600)
        assertEquals(1, player.recovers)
    }

    /** The film stops on this TV at [position]: an empty decoder with play intent. */
    private fun runDry() {
        player.base = player.position
        player.buffering = true
        playback.mediaChanged()
    }

    // Pass 10, stall 2 (4 s): back on its bytes after 4.0 s, the guest first filled up where it had
    // run dry (1.7 s), then asked for the room's frame 2 s on (2.1 s more): 6.4 s of wait for everyone.
    // Stall 1 (8 s) did the same on a slower link and was still on its first fill when the 10 s ran out.
    @Test fun aTvThatRanDryLoadsTheWaitsFrameAtOnceAndFillsOnlyOnce() {
        bind()
        timeline(2, "running", "start")
        tick(5000)
        runDry()
        val dry = player.position
        tick(1500)
        assertEquals(listOf("buffering"), phases())
        assertEquals("it asked for the wait before it paused: the pause is the room's", listOf(true), player.pausedStalled)
        assertTrue(playback.stalled)
        ack()
        timeline(3, "hold", "buffer", dry + 1600, actor = 1)
        assertFalse(playback.stalled)
        assertEquals("with its decoder still empty", listOf(dry + 1600), player.seeks)
        tick(4000)
        player.buffering = false
        playback.mediaChanged()
        tick(100)
        assertEquals(listOf(dry + 1600), player.seeks)
        assertEquals("buffered", phases().last())
        assertEquals("a stalled link's seconds are not what a landing costs this TV", 1000L, room.landings.lead())
        // The other TVs of that wait were never empty and stay on their frame, a little off the room's.
        assertEquals(1, player.timings.size)
    }

    // Stall 1, 9:00:54 PM (8 s). The bytes were back 7.0 s into the room's wait and the decoder
    // a moment from ready when the wait ran out at 10 s. It reopened its copy on the spot: 9.3 s
    // to open, two more landings, out 29.6 s. It was playing 0.2 s after the others would have been.
    @Test fun aDecoderFillingWhenItsWaitRunsOutIsNotReopened() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(5000)
        runDry()
        val dry = player.position
        tick(1500)
        ack()
        timeline(3, "hold", "buffer", dry + 1600, actor = 1)
        tick(9000)
        player.ahead = 700 // bytes again
        tick(500)
        timeline(4, "running", "continue", dry + 1600, at = time + 1500) // the others go in half a second
        tick(600)
        assertEquals("ten seconds empty, but filling", 0, player.recovers)
        player.ahead = 2000
        tick(100)
        player.buffering = false
        playback.mediaChanged()
        tick(0)
        assertEquals(0, player.recovers)
        assertTrue("0.2 s behind the room it plays on, with no landing", player.play)
        assertEquals(listOf(dry + 1600), player.seeks)
        assertEquals(-200L, player.position - room.positionMs())
    }

    @Test fun bytesThatStopAgainGetOneSecondAndThenTheReopen() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(5000)
        runDry()
        tick(1500)
        ack()
        val frame = player.position + 1600
        timeline(3, "hold", "buffer", frame, actor = 1)
        tick(5000)
        player.ahead = 600 // bytes, then nothing
        tick(4500)
        timeline(4, "running", "continue", frame, at = time + 1500) // the others go in half a second
        tick(550)
        assertEquals(0, player.recovers)
        tick(999)
        assertEquals(0, player.recovers)
        tick(1)
        assertEquals(1, player.recovers)
    }

    // Review of fix 19: any growth at all bought another second, every second, so a link bringing a
    // tenth of the film's pace was never reopened. A reopen is what gets such a TV another connection.
    @Test fun aTrickleFarBelowTheFilmsPaceStillGetsTheReopen() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(5000)
        runDry()
        tick(1500)
        ack()
        val frame = player.position + 1600
        timeline(3, "hold", "buffer", frame, actor = 1)
        repeat(9) {
            player.ahead += 100
            tick(1000)
        }
        player.ahead += 100
        tick(500)
        timeline(4, "running", "continue", frame, at = time + 1500) // the others go in half a second
        tick(550)
        assertEquals("a second of film since it ran dry: one look more", 0, player.recovers)
        player.ahead += 100
        tick(1000)
        assertEquals(1, player.recovers)
    }

    // Review of fix 19: a "buffering" the room refused stayed this TV's last report. If it then played on
    // without another (its decoder back, and near enough the room), its next stall in the same revision
    // asked for no wait and its pause was taken for a viewer's.
    @Test fun aStallTheRoomRefusedDoesNotSilenceTheNextOne() {
        bind()
        timeline(2, "running", "start")
        player.base += 700
        tick(2500)
        runDry()
        tick(1500)
        assertEquals(listOf("buffering"), phases())
        player.buffering = false // back while the report was on its way
        link.receive("ERROR", """"id":1,"reason":"stale","retryMs":0""")
        assertFalse(playback.stalled)
        assertTrue("0.8 s behind: it plays on from its frame", player.play)
        assertEquals(listOf("buffering"), phases())
        tick(1000)
        runDry()
        tick(1500)
        assertEquals(listOf("buffering", "buffering"), phases())
        assertTrue(playback.stalled)
        assertEquals(listOf(true, true), player.pausedStalled.takeLast(2))
    }

    @Test fun aBufferThatFillsLateInItsWaitIsNeverCutShortByAReopen() {
        bind()
        player.recovers = 0
        timeline(2, "running", "start")
        tick(5000)
        player.buffering = true
        playback.mediaChanged()
        tick(1500)
        ack()
        timeline(3, "hold", "buffer", room.positionMs(), actor = 1)
        tick(9000) // 10.5 s after the stream went quiet
        player.buffering = false
        playback.mediaChanged()
        tick(100)
        assertEquals(0, player.recovers)
        assertNotNull(room.playback)
        assertEquals("buffered", phases().last())
    }

    // Pass 6 had an 8.2 s landing. One that takes 11 s is still inside the 15 s the room gives a jump.
    @Test fun aJumpThatLandsAfter11sStaysInTheHoldAndStartsWithTheOthers() {
        bind()
        player.recovers = 0
        player.seekMs = 11000
        timeline(2, "hold", "seek", 24000)
        tick(11000)
        assertEquals(0, player.recovers)
        assertEquals(listOf("buffered"), phases())
        ack()
        timeline(3, "running", "continue", 24000, at = time + 1500)
        tick(500)
        assertTrue(player.play)
        assertEquals(listOf(24000L), player.seeks)
        assertEquals(0, player.recovers)
    }

    @Test fun aJumpThatNeverLandsReopensWhenTheHoldRunsOutNotBefore() {
        bind()
        player.recovers = 0
        player.seekMs = 30000
        timeline(2, "hold", "seek", 24000)
        tick(15000)
        assertEquals(0, player.recovers)
        assertTrue(phases().isEmpty())
        timeline(3, "running", "continue", 24000, at = time + 1500) // the room goes on without it
        assertEquals(1, player.recovers)
        assertEquals(listOf(24000L), player.seeks)
    }

    // The room moved on at the deadline. The reopen is still this TV's next step.
    @Test fun aLandingStillEmptyWhenTheRoomStartsWithoutItReopensThen() {
        bind()
        player.recovers = 0
        player.seekMs = 30000
        timeline(2, "hold", "seek", 24000)
        tick(12000)
        timeline(3, "running", "continue", 24000, at = time + 1500)
        assertEquals(1, player.recovers)
    }

    // Outside a wait nobody is standing still for this TV, so ten seconds is all it gets.
    @Test fun aDecoderEmptyForTenSecondsWhileTheRoomRunsReopens() {
        bind()
        player.recovers = 0
        player.seekMs = 30000
        timeline(2, "running", "continue", 24000, at = time, phase = "catching")
        ack()
        tick(10049)
        assertEquals(0, player.recovers)
        tick(1)
        assertEquals(1, player.recovers)
    }

    @Test fun whereAReopenCannotBeTriedTheCardIsShown() {
        bind()
        player.seekMs = 30000
        timeline(2, "hold", "seek", 24000)
        tick(15000)
        timeline(3, "running", "continue", 24000, at = time + 1500)
        assertTrue(playback.controls!!.retry)
        assertEquals("loading", phases().last())
    }

    @Test fun aMissedJoinStaysOnRetryAcrossLaterRoomCommands() {
        bind()
        player.frozen = true
        timeline(2, "running", "continue", 24000, at = time + 1500, phase = "catching")
        tick(499)
        assertTrue(player.seeks.isEmpty())
        tick(101)
        assertFalse(playback.controls!!.retry)
        tick(50) // three aims that land nowhere, and no reopen to try
        assertTrue(playback.controls!!.retry)
        assertEquals("loading", phases().last())
        timeline(3, "paused", "pause", 0)
        timeline(4, "running", "play", 0)
        assertTrue(playback.controls!!.retry)
        assertFalse(player.play)
        assertEquals(25000L, player.seeks.first())
        assertEquals(3, player.seeks.size)
        // Each new revision hears again that this seat is out, in case the first report was refused.
        assertEquals(listOf("catching", "loading", "loading", "loading"), phases())
        assertEquals(listOf(2L, 2L, 3L, 4L), sent("STATUS").map { it.getLong("rev") })
    }

    // Pass 6, A Play 3: the host's late join took 5198 ms against 3309 and stopped on Source Unavailable.
    @Test fun aMissedLandingAimsAgainWithWhatItLearnedAndFreezesNobody() {
        online()
        room.landings.record(2309)
        playback = RoomPlayback(room, room.snapshot!!, player, notices::add)
        playback.bind()
        player.recovers = 0
        player.seekMs = 5198
        timeline(2, "running", "continue", 24000, at = time + 1000, phase = "catching")
        assertEquals(listOf(27309L), player.seeks)
        ack()
        tick(5198)
        // 1889 ms late. The next aim is this landing's time plus a second ahead.
        assertEquals(listOf(27309L, 24000L + 5198 + 6198), player.seeks)
        tick(5198)
        assertFalse(player.play)
        tick(1000)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(0, player.recovers)
        assertEquals(listOf("catching", "watching"), phases())
        assertEquals(listOf(Triple(2, 5198L, 3309L), Triple(3, 5198L, 6198L)), player.timings)
    }

    @Test fun rebufferDuringHoldRetractsAndRechecksTheReportedLanding() {
        bind()
        timeline(2, "hold", "continue", 0)
        player.buffering = true
        playback.sync()
        player.base = 1000
        player.buffering = false
        playback.sync()
        assertEquals(listOf("buffered", "buffering"), phases())
        assertEquals(listOf(0L), player.seeks)
        tick(50)
        assertEquals(listOf("buffered", "buffering", "buffered"), phases())
        assertFalse(player.play)
    }

    @Test fun oldWorkerPlayOvertakingPausedSeekDoesNotStartOneSecondBehind() {
        bind()
        player.seekMs = 2000
        timeline(2, "paused", "seek", 25000, host = 2)
        tick(650)
        timeline(3, "running", "play", 25000, host = 2, at = time + 1500)
        tick(1500)
        assertFalse(player.play)
        assertEquals(listOf(25000L, 29000L), player.seeks)
        tick(3000)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
    }

    @Test fun hostReadyWaitsForScheduledReleaseAndLeavingCancelsAllWakes() {
        bind()
        timeline(2, "running", "start")
        player.seekMs = 2100
        timeline(3, "hold", "seek", 24000)
        tick(2100)
        assertEquals(listOf("buffered"), phases())
        ack()
        tick(1500)
        assertFalse(player.play || playback.controls!!.catching)
        timeline(4, "running", "continue", 24000, at = time + 1500)
        tick(499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        timeline(5, "hold", "seek", 10000)
        room.leave()
        tick(6000)
        assertFalse(player.play)
        assertNull(playback.controls)
        assertEquals(listOf("buffered"), phases())
    }

    @Test fun newerHoldSupersedesBufferedSeekAndOnlyFinalTargetReportsReady() {
        bind()
        player.seekMs = 600
        timeline(2, "hold", "seek", 20000, host = 2)
        tick(250)
        timeline(3, "hold", "seek", 10000, host = 2)
        tick(50)
        timeline(4, "hold", "seek", 5000, host = 2)
        tick(450)
        assertTrue(phases().isEmpty())
        assertEquals(listOf(20000L, 5000L), player.seeks)
        tick(600)
        assertEquals(listOf("buffered"), phases())
        timeline(5, "running", "continue", 5000, host = 2, at = time + 1500)
        tick(500)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
    }

    @Test fun pauseOrLossCancelsDeferredGuestSeek() {
        bind()
        timeline(2, "hold", "seek", 20000, host = 2)
        timeline(3, "paused", "pause", 3000, host = 2)
        tick(200)
        assertFalse(player.play)
        assertEquals(listOf(3000L), player.seeks)
        timeline(4, "paused", "seek", 5000, host = 2)
        link.lose()
        tick(200)
        assertEquals(listOf(3000L), player.seeks)
    }

    @Test fun seekHoldConfirmsLandingOnceAndPauseCancelsRestart() {
        bind()
        timeline(2, "running", "start")
        timeline(3, "hold", "seek", 28000)
        assertFalse(player.play)
        assertTrue(phases().isEmpty())
        assertEquals(listOf(28000L), player.seeks)
        player.buffering = true
        tick(150)
        assertTrue(phases().isEmpty())
        player.buffering = false
        repeat(3) { playback.mediaChanged(); tick() }
        assertEquals(listOf("buffered"), phases())
        assertFalse(playback.controls!!.canContinue)
        playback.pause()
        timeline(4, "paused", "pause", 28000)
        ack()
        tick(11000)
        assertFalse(player.play)
        assertEquals(0, playback.controls!!.waitSeconds)
        assertTrue(sent("SNAPSHOT").isEmpty())
    }

    @Test fun stallNeedsContinuousBufferingAndOnlyHostCanReleaseTheCurrentHold() {
        bind()
        timeline(2, "running", "start")
        tick(2200)
        player.buffering = true
        playback.mediaChanged()
        tick(1499)
        assertTrue(phases().isEmpty())
        tick(1)
        assertEquals(listOf("buffering"), phases())
        timeline(3, "hold", "buffer", 3700, host = 2)
        val old = playback.controls!!
        assertEquals("Pat", old.waitingFor!!.name)
        assertEquals(10, old.waitSeconds)
        assertNull(playback.continueEarly(old))
        tick(1000)
        assertEquals(9, playback.controls!!.waitSeconds)
        timeline(3, "hold", "buffer", 3700, term = 2, at = time)
        assertNull(playback.continueEarly(old))
        assertNotNull(playback.continueEarly(playback.controls!!))
        assertNull(playback.continueEarly(playback.controls!!))
        assertFalse(player.play)
        assertEquals(1, sent("CONTINUE").size)
    }

    @Test fun holdExpiryWaitsForAuthorityAndRequestsOnlyOneSnapshot() {
        bind()
        timeline(2, "hold", "buffer")
        ack()
        tick(10999)
        assertFalse(player.play)
        assertTrue(sent("SNAPSHOT").isEmpty())
        tick(1)
        assertEquals(1, sent("SNAPSHOT").size)
        tick(3000)
        assertNull(room.snapshot)
        assertFalse(player.play)
    }

    @Test fun waitingAndCatchingGuestsCannotStallOrStartUntilIncludedAndAligned() {
        bind()
        timeline(2, "running", "start", media = 15000, host = 2, phase = "fileReady", included = false)
        assertFalse(player.play)
        assertNull(playback.toggle())
        timeline(2, "running", "start", media = 15000, host = 2, phase = "catching")
        assertEquals(listOf(16000L), player.seeks)
        assertFalse(player.play)
        player.buffering = true
        tick(900)
        assertFalse("buffering" in phases())
        player.buffering = false
        playback.mediaChanged()
        tick(2000)
        assertEquals(listOf(16000L), player.seeks)
        assertTrue(player.play)
        assertEquals("watching", phases().last())
        playback.detach()
        tick(5000)
        assertFalse(player.play)
    }

    @Test fun failedLandingsAreBoundedAndTrackWorkNeverCreatesAGroupStall() {
        bind()
        timeline(2, "running", "start")
        playback.tracksChanged()
        player.buffering = true
        playback.mediaChanged()
        tick(1600)
        assertFalse("buffering" in phases())
        player.buffering = false
        player.frozen = true
        timeline(3, "running", "play", 15000, phase = "catching")
        tick(1000)
        assertEquals(3, player.seeks.size)
        assertTrue(playback.controls!!.retry)
        assertFalse(player.play)
    }

    @Test fun subtitleOnAndOffAtSteadyGuestDriftNeverInterruptPlayback() {
        bind()
        timeline(2, "running", "start", host = 2)
        tick(2000)
        player.base -= 188
        repeat(2) {
            playback.tracksChanged()
            tick(2500)
            assertTrue(player.play && player.seeks.isEmpty())
            assertFalse(playback.controls!!.catching)
            assertTrue(phases().isEmpty())
        }
    }

    @Test fun smallDriftNeverPausesSeeksOrReportsCatching() {
        bind()
        timeline(2, "running", "start", host = 2)
        for (error in listOf(-213L, 208L, -204L, 1000L)) {
            player.base = error
            tick(3500)
            assertTrue(player.play && player.seeks.isEmpty())
            assertEquals(1f, player.speed)
        }
        assertTrue(player.samples.all { it.third == "NORMAL" })
        assertTrue(phases().isEmpty())
    }

    @Test fun pcmNudgeChangesSpeedInPlaceAndResetsOnRoutePauseAndExit() {
        bind()
        timeline(2, "running", "start", host = 2)
        player.outputPcm = true
        player.base = -600
        tick(2000)
        assertEquals(1.02f, player.speed)
        player.outputPcm = false
        tick(1000)
        assertEquals(1f, player.speed)
        player.outputPcm = true
        player.base = 510
        tick(1000)
        assertEquals(0.98f, player.speed)
        player.base = 100
        tick(1000)
        assertEquals(1f, player.speed)
        player.base = 700
        tick(1000)
        assertTrue(player.play && player.seeks.isEmpty())
        assertEquals(0.98f, player.speed)
        playback.pause()
        assertEquals(1f, player.speed)
        assertFalse(player.play)
        timeline(3, "paused", "pause", player.position, host = 2)
        timeline(4, "running", "play", player.position, host = 2)
        player.base -= 500
        tick(2000)
        assertEquals(1.02f, player.speed)
        playback.detach()
        assertEquals(1f, player.speed)
        assertFalse(player.play)
    }

    @Test fun sustainedLagTriggersOneLocalSeekAndResumesAtLanding() {
        bind()
        timeline(2, "running", "start")
        player.base -= 1001
        tick(3999)
        assertTrue(player.play && player.seeks.isEmpty())
        tick(1)
        assertEquals(Triple(-1001L, 1000L, "SEEK"), player.samples.last())
        tick(1000)
        ack()
        player.base -= 210
        tick(5000)
        assertTrue(player.play)
        assertEquals(listOf(5000L), player.seeks)
        assertTrue(sent("SEEK").isEmpty())
    }

    @Test fun aTvRunningAheadPausesUntilTheRoomArrivesInsteadOfSeeking() {
        bind(landed = false)
        timeline(2, "running", "start")
        player.base += 1500
        tick(4000)
        assertEquals(Triple(1500L, 6000L, "SEEK"), player.samples.last())
        assertFalse(player.play)
        tick(1499)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertTrue(player.seeks.isEmpty())
    }

    @Test fun duplicateSnapshotsAndDriftChecksDoNotAccumulateEndTimers() {
        bind()
        val at = time + 1000
        timeline(2, "running", "start", at = at)
        val count = jobs.size
        repeat(12) {
            tick(1000)
            timeline(2, "running", "start", at = at)
        }
        assertTrue(jobs.size <= count)
        assertTrue(player.play)
        assertTrue(player.seeks.isEmpty())
    }

    @Test fun stallInsideRoomCooldownStaysLocalAndRecoveryHasADeadline() {
        bind()
        timeline(2, "running", "start")
        tick(2500)
        player.buffering = true
        playback.mediaChanged()
        tick(1500)
        link.receive("ERROR", """"id":1,"reason":"stale","retryMs":0""")
        timeline(2, "running", "start", at = time - 3000)
        ack()
        assertEquals(listOf("buffering", "catching"), phases())
        tick(10000)
        assertTrue(playback.controls!!.retry)
        assertFalse(player.play)
        assertTrue(sent("PAUSE").isEmpty())
    }

    @Test fun pauseAndExplicitSeekAreNeverSubjectToTheCorrectiveSeekCooldown() {
        bind()
        timeline(2, "running", "start")
        player.base += 1200
        tick(4000)
        timeline(3, "paused", "pause", 2200)
        timeline(4, "paused", "seek", 6000)
        timeline(5, "paused", "seek", 6050)
        tick(500)
        assertEquals(listOf(5000L, 2200L, 6000L, 6050L), player.seeks)
        assertFalse(player.play)
        assertFalse(playback.controls!!.retry)
    }

    @Test fun lateGuestWaitsForTheRoomAtTheLandingPoint() {
        bind()
        player.seekMs = 300
        timeline(2, "running", "play", 15000, phase = "catching")
        tick(999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf(16000L), player.seeks)
        assertFalse(playback.controls!!.retry)
    }

    @Test fun oneLandingWaitsForTheClockAndBriefTrackRebufferKeepsPlaying() {
        bind()
        player.seekMs = 800
        timeline(2, "running", "play", 15000, phase = "catching")
        tick(999)
        assertFalse(player.play)
        tick(1)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertEquals(listOf(16000L), player.seeks)
        ack()
        playback.tracksChanged()
        player.buffering = true
        tick(800)
        player.buffering = false
        playback.mediaChanged()
        tick(900)
        assertEquals(1, player.seeks.size)
        assertTrue(player.play)
        assertEquals(room.positionMs(), player.position)
        assertFalse(playback.controls!!.retry || "buffering" in phases())
    }

    // Review 14: these landings reach their aims, only late each time. That is a slow range, and a fourth aim follows, not a
    // reopen (it used to reopen here).
    @Test fun aGuestWhoseLandingsKeepComingLateAimsAgainInsteadOfReopening() {
        bind()
        player.recovers = 0
        player.seekMs = 1901
        timeline(2, "running", "play", 15000, phase = "catching")
        ack()
        player.seekMs = 3802
        tick(1901)
        player.seekMs = 5703
        tick(3802)
        assertEquals(0, player.recovers)
        tick(5703)
        assertEquals(4, player.seeks.size)
        assertEquals(0, player.recovers)
        assertTrue(playback.controls!!.catching)
        assertFalse(player.play || "loading" in phases())
    }

    @Test fun aLandingUnder900msLatePlaysOnWithoutACard() {
        bind()
        player.seekMs = 1900
        timeline(2, "running", "play", 15000, phase = "catching")
        ack()
        tick(1900)
        assertTrue(player.play)
        assertEquals(room.positionMs() - 900, player.position)
        assertFalse(playback.controls!!.retry || playback.controls!!.catching)
        assertEquals(listOf(16000L), player.seeks)
    }

    @Test fun briefRebufferInsideSteadyToleranceDoesNotSeek() {
        bind()
        timeline(2, "running", "play")
        tick(2500)
        player.buffering = true
        playback.mediaChanged()
        tick(550)
        player.base -= 550
        player.buffering = false
        playback.mediaChanged()
        tick()
        assertTrue(player.play && player.seeks.isEmpty())
    }

    @Test fun pausedRetryAndReturnFromInviteSettleWithoutPlaying() {
        bind()
        player.seekMs = 300
        timeline(2, "paused", "pause", 48471, phase = "catching")
        tick(299)
        assertTrue(playback.controls!!.catching)
        tick(1)
        assertFalse(playback.controls!!.catching || player.play)
        assertEquals(listOf("catching", "watching"), phases())
        player.foreground = false
        playback.sync()
        player.foreground = true
        playback.sync()
        assertEquals(listOf("catching", "watching", "catching", "watching"), phases())
        assertFalse(playback.controls!!.catching || player.play)
    }

    @Test fun pauseAndHoldEnforceSilenceOnLateDecoderIntent() {
        bind()
        for (mode in listOf("paused", "hold")) {
            timeline(if (mode == "paused") 2 else 3, mode, if (mode == "paused") "pause" else "buffer")
            player.play = true
            playback.mediaChanged()
            tick()
            assertFalse(player.play)
        }
    }

    @Test fun transportRemainsLiveWhileRecheckingAnOffsetJump() {
        bind()
        timeline(2, "running", "play")
        val clock = room.snapshot!!.clock
        repeat(4) {
            tick(1)
            clock.sample(time, time + 1900, time + 1900, time)
        }
        assertFalse(clock.ready)
        timeline(3, "paused", "pause", 4)
        assertFalse(player.play)
        assertNotNull(playback.play())
        timeline(4, "running", "play", 4, at = time + 1500)
        ack()
        tick(3500)
        assertTrue(player.play)
        assertTrue(player.seeks.isEmpty())
    }
}
