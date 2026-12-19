package dev.alder

import kotlin.math.abs

/** Keep this TV's landing costs across a decoder reopen, but never across file generations. */
internal class RoomLandings {
    private val seeks = ArrayDeque<Long>()
    private val opens = ArrayDeque<Long>()
    private var typical = true

    fun record(ms: Long, open: Boolean = false) {
        val recent = if (open) opens else seeks
        if (recent.size == 10) recent.removeFirst()
        recent.addLast(ms)
    }

    /** A reopen came late and its buffer never reached the room, so it cost a second landing:
     *  this TV's link is not the usual one, and its own opens are believed from the first. */
    fun slowOpen() { typical = false }

    /** How far ahead of a moving room this TV aims, a second more than its landings take. For a
     *  seek that is their nearest-rank p90, and before the first the 5 s a new range cost in the
     *  three-TV pass.
     *
     *  For a reopen it is the middle one of its recent opens, counting the fastest of the two-TV
     *  pass (6 s) until it has three of its own: one TV's took 11.3 and then 6.2 s. A little late,
     *  it finds the room in what it buffered meanwhile and is a second from playing. Early, it can
     *  only wait: aimed 13 s ahead, pass 8's reopens stood still for 2 to 7 s. Its fastest open
     *  would be the wrong aim: on a slow link one lucky open would leave the next ten reopens late
     *  with no buffer to land in. */
    fun lead(open: Boolean = false): Long {
        val usual = when {
            open -> (if (opens.isEmpty() || typical && opens.size < 3) opens + 6000L else opens).sorted().let { it[(it.size - 1) / 2] }
            seeks.isEmpty() -> 5000L
            else -> seeks.sorted()[(seeks.size * 9 - 1) / 10]
        }
        return (usual + 1000).coerceAtMost(FARTHEST)
    }

    companion object { const val FARTHEST = 25000L }
}

/** Rendered by the room overlay. The seat number also disambiguates equal names. */
internal data class RoomControls(
    val rev: Long, val term: Long, val mode: String, val pausedBy: RoomViewer?, val waitingFor: RoomViewer?,
    val waitSeconds: Int, val canSeek: Boolean, val canContinue: Boolean, val catching: Boolean,
    val retry: Boolean, val hostOnly: Boolean = false
)

/** One verified file, connection and foreground decoder. All calls run on the player's main loop. */
internal class RoomPlayback(
    private val session: RoomSession, view: RoomSession.Snapshot, private val deck: Deck,
    private val changed: (RoomControls?) -> Unit
) {
    interface Deck {
        val foreground: Boolean
        val position: Long
        /** How far this decoder can play without a new range. */
        val buffered: Long get() = position
        val ready: Boolean
        val buffering: Boolean
        val playing: Boolean
        val outputPcm: Boolean
        var speed: Float
        var play: Boolean
        fun seek(position: Long)
        fun seekLanded(attempt: Int, elapsedMs: Long, leadMs: Long)
        fun driftSample(errorMs: Long, leadMs: Long, action: String) {}
        /** Numbers only: how far past its start instant a revision was first acted on, and its wait since the socket read. */
        fun stateSeen(rev: Long, pastAtMs: Long, queuedMs: Long) {}
        /** Numbers only: a late reopen's buffer was this short of the room when it asked for a new range instead. */
        fun reopenFellShort(shortMs: Long, leadMs: Long) {}
        /** Reopen this copy at the room's position, as often as it takes. False where that can't be tried. */
        fun recover() = false
        fun discardScrub()
    }

    private companion object {
        // A parked TV this far from the anchor stays put. Ahead, it starts when the room reaches
        // its frame. Behind, it starts that much before the room does. Once the room runs, a TV
        // this far behind plays on: just inside what the drift rule leaves alone.
        const val LATE = 900L
        // A reopen that comes later than this lands once more, from its buffer, on the room's frame.
        const val BEHIND = 150L
        // How long a wait that has run out still stands for this TV, with no word from the room.
        const val HEARD = 2000L
        // Catch-ups at the farthest lead that may still come late before this copy is given up on (re-check 14, S3).
        const val FAR_AIMS = 6
    }

    private val generation = view.g
    private val clock = view.clock
    private val drift = RoomDrift(session.loop.now())
    private var due = Long.MAX_VALUE
    private var delay = Long.MAX_VALUE
    private var revision = 0L
    private var silentRevision = 0L
    private var term = 0L
    private var intent = ""
    private var commandId = 0L
    private var playAfterSeek = false
    private var newestSeek: Long? = null
    private var report = ""
    private var reportId = 0L
    private var stallId = 0L
    private var stallAt = 0L
    private var sampleAt = 0L
    private var aligned = false
    private var started = false
    private var seekingAt = -1L
    private var aim = -1L
    private var aimRev = 0L
    private var aims = 0
    private var farAims = 0 // catch-ups in a row aimed at the farthest lead, since this TV was last in step
    private var fillBy = 0L
    private var newRange = false
    private var seekLead = session.landings.lead()
    private var stuckAt = 0L
    private var fed = 0L
    private var catching = false
    private var retry = false
    private var seekAfter = 0L
    private var barrierMedia = -1L
    private var checkingUntil = 0L
    private var ignoreStallUntil = 0L
    private var overdue = false
    var controls: RoomControls? = null
        private set
    /** This TV ran dry and has asked the room to wait: the pause that follows is the room's, not a viewer's. */
    val stalled get() = stallId != 0L
    /** The longest this copy has played on with the room in one go, in ms: a reopen counts as working only once it has
     *  played [RoomAdapter.HELD_MS] without a stop, never by time alone. A stretch ends whenever the copy stops playing
     *  (a stall, a decoder not ready, a catch-up): one that plays a second and wedges is a failed try (re-check 14). */
    var playedMs = 0L
        private set
    private var playingSince = 0L

    /** [aimedRev] is the room revision a reopen aimed its landing in, and 0 when it aimed nowhere. */
    fun bind(aimedRev: Long = 0) {
        session.playback?.detach()
        if (aimedRev > 0) {
            barrierMedia = session.snapshot?.state?.getLong("media") ?: -1L
            aim = deck.position // a reopen lands where it aimed, ahead of a moving room
            aimRev = aimedRev
        }
        session.playback = this
        sync()
    }

    fun detach() {
        if (session.playback !== this) return
        session.playback = null
        silence()
    }

    private fun pauseDeck() {
        playingSince = 0L
        deck.play = false
        deck.speed = 1f
    }

    private fun silence() {
        due = Long.MAX_VALUE
        stuckAt = 0
        pauseDeck()
        deck.discardScrub()
        revision = 0
        barrierMedia = -1L
        playAfterSeek = false
        newestSeek = null
        if (controls != null) {
            controls = null
            changed(null)
        }
    }

    private fun current(): RoomSession.Snapshot? {
        val v = session.snapshot ?: return null
        if (session.playback !== this || v.g != generation || v.clock !== clock) return null
        return v
    }

    // Choose one wake per pass so a movie-end callback isn't queued at every drift sample.
    private fun wake(delay: Long) {
        this.delay = minOf(this.delay, delay)
    }

    private fun schedule(delay: Long) {
        if (delay == Long.MAX_VALUE) return
        val at = session.loop.now() + delay
        if (at >= due) return
        due = at
        session.later(delay) {
            if (due == at && session.playback === this) {
                due = Long.MAX_VALUE
                sync()
            }
        }
    }

    fun mediaChanged() {
        if (current() != null) schedule(0) // Let Media3 finish delivering its event batch before seeking.
    }

    fun tracksChanged() {
        val now = session.loop.now()
        drift.interrupt(now)
        deck.speed = 1f
        ignoreStallUntil = now + 2000
        stallAt = 0
        // Text track changes keep the running decoder on its steady drift policy.
        if (!started) aligned = false
        mediaChanged()
    }

    fun ended(failed: Boolean = false) {
        val v = current() ?: return
        val left = v.title.getLong("duration") - session.positionMs()
        pauseDeck()
        if (failed || left > 2000) miss(v) else if (v.isHost) status(v, "finished")
        mediaChanged()
    }

    // This copy is not getting there on the connection it has. Reopen it at the room's position.
    // The card is only for a TV where that can't even be tried.
    private fun miss(v: RoomSession.Snapshot) {
        if (deck.recover()) return
        retry = true
        status(v, "loading")
    }

    private fun status(v: RoomSession.Snapshot, phase: String): Long? {
        if (report == phase) return null
        report = phase
        reportId = session.command("STATUS", "g" to v.g, "rev" to v.rev, "phase" to phase, "rtt" to v.clock.rtt) ?: 0
        return reportId.takeIf { it != 0L }
    }

    var refusedSeek: Long? = null
        private set

    fun rejected(id: Long, reason: String) {
        // The room never saw this report. Send it again once the rate window has passed.
        if (id == reportId && reason == "throttled") session.later(1000) {
            if (id == reportId) {
                report = ""
                silentRevision = 0 // A covered TV answers again too, or the room waits out its hold.
                mediaChanged()
            }
        }
        if (id == commandId && (intent == "SEEK" || intent == "SKIP")) refusedSeek = id
        if (id == commandId) {
            playAfterSeek = false
            newestSeek = null
            intent = ""
            mediaChanged()
        }
        if (id == stallId) {
            stallId = 0
            report = "" // the room took no "buffering": the next stall asks again
            catching = true
            aligned = false
            mediaChanged()
        }
    }

    fun allowSeek(): Boolean {
        val c = controls ?: return false
        if (!c.canSeek && current()?.isHost == false) changed(c.copy(hostOnly = true))
        return c.canSeek
    }

    fun toggle() = transport(if (controls?.mode == "paused") "PLAY" else "PAUSE")
    fun pause() = transport("PAUSE")
    fun play() = transport("PLAY")
    fun seek(target: Long, skip: Boolean = false) = transport(if (skip) "SKIP" else "SEEK", target)
    fun continueEarly(shown: RoomControls) = if (shown === controls) transport("CONTINUE") else null

    private fun transport(type: String, target: Long = 0): Long? {
        val v = current() ?: return null
        val c = controls ?: return null
        if (v.rev != c.rev || v.term != c.term) return null
        if (type == "PAUSE") {
            playAfterSeek = false
            newestSeek = null
        }
        if (intent.isNotEmpty() && (type != "PAUSE" || intent == type)) {
            if (type == "SEEK" && c.canSeek && (intent == "SEEK" || intent == "SKIP" || intent == "PLAY"))
                newestSeek = target
            if (type == "PLAY" && c.mode == "paused" && (intent == "SEEK" || intent == "SKIP"))
                playAfterSeek = true
            return null
        }
        val id = when (type) {
            "SEEK", "SKIP" -> {
                if (!allowSeek()) return null
                val media = target.coerceIn(0, (v.title.getLong("duration") - 1000).coerceAtLeast(0))
                session.command(type, "g" to v.g, "rev" to v.rev, "term" to v.term, "media" to media)
            }
            "CONTINUE" -> if (c.canContinue)
                session.command(type, "g" to v.g, "rev" to v.rev, "term" to v.term) else null
            else -> {
                if ((type == "PLAY") != (c.mode == "paused")) return null
                if (type == "PLAY") session.command(type, "g" to v.g, "rev" to v.rev)
                else {
                    pauseDeck()
                    // The room pauses on this frame, so the TV that pressed Pause never seeks to it.
                    // A service from before this field drops the seat for it, so that one gets none.
                    val frame = if (session.wireLevel < 2) emptyArray() else arrayOf("media" to deck.position.coerceAtLeast(0))
                    session.command(type, "g" to v.g, "rev" to v.rev, *frame)
                }
            }
        } ?: return null
        intent = type
        commandId = id
        return id
    }

    fun sync() {
        if (session.playback !== this) return
        val v = current()
        val lobby = session.lobby
        if (!deck.foreground) {
            silence()
            // A silent TV cannot land. Give up its place in a landing hold so nobody waits for it,
            // and catch up alone on return. Leave countdown consent untouched.
            if (v != null && v.rev != silentRevision && lobby != null && lobby.inProgress &&
                lobby.you.included && lobby.you.ready && !retry && current() === v) {
                silentRevision = v.rev
                report = ""
                status(v, "catching")
                if (lobby.mode == "hold" && v.state.getString("cause") != "buffer" && current() === v) {
                    report = ""
                    status(v, "buffered")
                }
            }
            return
        }
        if (v != null && !v.clock.anchored) return
        if (v == null || lobby == null || !lobby.you.ready || !lobby.you.included ||
            lobby.mode == "finished" || lobby.mode == "lobby") return silence()
        val now = session.loop.now()
        val server = v.clock.serverTime(now)
        val state = v.state
        val mode = lobby.mode
        val cause = state.getString("cause")
        val at = state.getLong("at")
        val left = state.getLong("until") - server
        val hold = mode == "hold"
        val running = mode == "running"
        val fresh = revision != v.rev
        val explicitSeek = cause == "seek" || cause == "skip"
        delay = Long.MAX_VALUE
        // A second scrub can settle while the first command is still in flight.
        // Only our own acknowledgement in this term may carry the new target forward.
        val ownMove = fresh && term == v.term && v.isHost && state.getLong("actor") == v.member &&
            (explicitSeek || cause == "play")
        val replace = if (ownMove) newestSeek else null
        val resumeSeek = playAfterSeek && ownMove && mode == "paused" && explicitSeek
        if (fresh || term != v.term) {
            playAfterSeek = false
            newestSeek = null
            if (!ownMove && !(term == v.term && v.isHost && cause == "continue" && controls?.mode == "hold"))
                deck.discardScrub()
            term = v.term
            intent = ""
            commandId = 0
        }
        if (fresh) {
            val media = state.getLong("media")
            // Paused seek → Play hold → scheduled Continue all refer to one decoder landing.
            val sameLanding = media == barrierMedia && (cause == "play" || cause == "continue")
            barrierMedia = if (sameLanding || explicitSeek || hold && cause != "buffer") media else -1L
            revision = v.rev
            due = Long.MAX_VALUE
            stallId = 0
            stallAt = 0
            report = ""
            aligned = false
            started = false
            deck.stateSeen(v.rev, server - at, now - session.frameAt)
            // Collapse successive guest targets before starting a costly remux seek.
            if (!sameLanding) {
                seekAfter = if (explicitSeek && !v.isHost) now + 150 else 0L
                checkingUntil = 0
                seekingAt = -1
            }
            aims = 0
            fillBy = 0
            catching = silentRevision != 0L || lobby.you.phase == "catching"
            silentRevision = 0
            overdue = false
            pauseDeck()
            drift.interrupt(now)
            sampleAt = now + 2000
        }
        if (hold || running) {
            if (left <= -1000 && !overdue) {
                overdue = true
                session.requestSnapshot()
                if (current() == null) return
            } else if (left > -1000) wake(if (left <= 0) left + 1000 else if (hold) (left - 1) % 1000 + 1 else left)
        }
        if (!running) pauseDeck()
        if (running && left <= 0 || intent == "PAUSE" || retry || replace != null) {
            pauseDeck()
            // Each revision may wait for this seat. Tell it again that this TV is out.
            if (retry) status(v, "loading")
        } else if (now < seekAfter) wake(seekAfter - now)
        // A wait stands until the room says what follows it. That word is on its way when the wait
        // runs out: 20 ms as a rule, two seconds to a link that carried nothing through a stall,
        // and this TV asks for it after one (above). Judged at the instant instead, a TV alone in
        // its own wait reopened 50 ms before the room's next wait for it arrived.
        else apply(v, now, running, hold, at - server, explicitSeek && checkingUntil == 0L, if (hold) left + HEARD else 0)
        if (current() == null) return
        schedule(delay)
        val actor = lobby.seats.firstOrNull { it.member == state.getLong("actor") }
        val pausedBy = if (mode != "paused") null else if (cause == "pause") actor else controls?.pausedBy
        val next = RoomControls(v.rev, v.term, mode, pausedBy, if (hold && cause == "buffer") actor else null,
            if (hold) ((left + 999) / 1000).coerceIn(0, 10).toInt() else 0,
            v.isHost && lobby.inProgress && !retry, v.isHost && hold && cause == "buffer", catching, retry)
        if (controls != next) {
            controls = next
            changed(next)
        }
        if (replace != null && controls === next) seek(replace)
        if (resumeSeek && controls === next) play()
    }

    /** [held]: what is left of the wait the room is holding, if it is, and of the time its next word may take. */
    private fun apply(v: RoomSession.Snapshot, now: Long, running: Boolean, hold: Boolean, lead: Long, force: Boolean, held: Long) {
        val target = session.positionMs()
        val position = deck.position
        val error = position - target
        if (running && lead > 0) wake(lead)
        if (!running || !deck.ready || !deck.playing) playingSince = 0L
        if (checkingUntil > now) return wake(checkingUntil - now)
        if (!deck.ready) {
            // A new jump while the last one is still landing (Fast Forward again, 7 s on, on a remux whose new range takes
            // longer) replaces it at once, as a seek overtakes another in .26's player. Waiting landed the old target first:
            // one more range and decoder flush, for a picture nobody sees, and every batch after it later.
            if (force && abs(error) > LATE) {
                seek(target, now)
                return
            }
            // A decoder that stays empty this long will not fill on the connection it has. Whatever
            // the room does meanwhile, this TV's next step is a reopen. A wait the room is already
            // holding comes first: the others are standing still for this landing until it runs out,
            // and a reopen would only make them start without this TV.
            if (stuckAt == 0L) {
                stuckAt = now + maxOf(10000, seekLead)
                fed = deck.buffered
            }
            // The wait is for a frame this decoder has to load anyway. Filling up first where it ran dry
            // costs a second range: 2.1 of the room's 10 s in the two-TV pass. However long the link
            // stays down, that is not what a landing costs this TV.
            if (hold && seekingAt < 0 && deck.buffering && abs(error) > LATE && v.state.getString("cause") == "buffer") {
                seek(target, now)
                newRange = false
                return
            }
            var patience = maxOf(stuckAt - now, held)
            // Out of patience with bytes arriving again: a reopen would throw them away and take seven
            // seconds over what they need. Look again in a second, for as long as each second brings
            // half a second of film: the player starts on two to four, and a link slower than that is
            // the one a reopen is for.
            if (patience <= 0 && deck.buffered - fed >= 500) {
                fed = deck.buffered
                stuckAt = now + 1000
                patience = 1000
            }
            if (patience <= 0) return miss(v)
            wake(patience)
            if (hold && report == "buffered") {
                aligned = false
                status(v, "buffering")
            }
            if (running && deck.buffering && !started) {
                pauseDeck()
                aligned = false
            }
            if (running && !aligned && lead <= 0 && stallId == 0L) {
                catching = true
                status(v, "catching")
            }
            if (deck.buffering && aligned && running && deck.play && !catching) {
                if (now < ignoreStallUntil) return wake(ignoreStallUntil - now)
                if (stallAt == 0L) stallAt = now + 1500
                if (now < stallAt) wake(stallAt - now)
                else {
                    aligned = false
                    stallId = status(v, "buffering") ?: 0 // before the pause: the player asks whose it is
                    pauseDeck()
                }
            }
            return
        }
        stuckAt = 0
        // A brief rebuffer ended with play intent intact. Let steady drift sampling
        // handle the gap instead of turning a sub-second stall into a network seek.
        stallAt = 0
        if (!aligned) {
            // Measure READY latency per aim. A landing from the buffer says nothing about a new range.
            if (seekingAt >= 0) {
                val elapsed = now - seekingAt
                deck.seekLanded(aims + 1, elapsed, seekLead)
                if (newRange) session.landings.record(elapsed)
                seekLead = session.landings.lead()
                seekingAt = -1
            }
            // Ahead of a moving room where this TV aimed, by a seek or a reopen: the landing is kept
            // however early it came, and the TV waits for the room to arrive. An aim holds only for
            // the revision it was made in, and never reaches past the farthest lead: after a host's
            // jump the room is not coming. Ahead for any other reason, it waits when that is sooner
            // than a landing.
            val parked = aim >= 0 && aimRev == v.rev && abs(position - aim) <= 200 && error <= RoomLandings.FARTHEST
            if (running && lead <= 0 && error > LATE && (parked || error <= seekLead)) return wake(error)
            // A reopen aims only a second past what this TV's opens take, so it often comes a little
            // late. Started from the frame it holds it would stay that far behind: drift under a
            // second is corrected by speed alone, and only on PCM. With the room in its buffer, one
            // landing from there puts it on the room's frame instead.
            val behind = running && lead <= 0 && error < -BEHIND && reopened() && buffered(target + 1000)
            // A start that reaches this TV late begins from the frame it already holds.
            if (abs(error) > LATE || force && error != 0L || behind) {
                pauseDeck()
                // A late decoder still off target during the scheduled lead should make
                // just the one moving seek once playback starts.
                if (running && catching && lead > 0) return
                // Behind a moving room: aim ahead of it with what the last landing taught. A landing that got to its aim
                // and only came late is a slow range, not a broken copy: like .26's player it waits it out (Catching Up)
                // and aims again with the lead it just learned. A reopen would cost the decoder and the same range again
                // (review 14). Three aims in a row that land nowhere near where they went are this copy's trouble, and so
                // are [FAR_AIMS] that needed the farthest lead and still came late: landings over 25 s, for good.
                val landedLate = aim >= 0 && abs(position - aim) <= 200 && farAims < FAR_AIMS
                if (running && lead <= 0) return if (aims < 3 || landedLate) catchUp(v, target, now) else miss(v)
                // A still target missed after a seek to it is this copy's trouble.
                if (!force && checkingUntil != 0L) return miss(v)
                if (catching && !hold) status(v, "catching")
                seek(target, now)
                return
            }
            aligned = true
            aim = -1
            aims = 0
            farAims = 0
            drift.interrupt(now)
            sampleAt = now + 2000
        }
        if (hold) {
            status(v, "buffered")
            return
        }
        if (stallId != 0L) return
        if (running && !deck.play) {
            // Parked past the anchor, start when the room reaches this frame. Parked short of
            // it, start that much before the room does and be on its frame at the instant.
            val wait = error + lead.coerceAtLeast(0)
            if (wait > 0) return wake(wait)
            deck.play = true
            sampleAt = now + 2000
        }
        // A ready decoder aligned to a paused anchor is synced without ever becoming isPlaying.
        if (!running || deck.playing) {
            if (report == "catching" || session.lobby?.you?.phase != "watching") status(v, "watching")
            catching = false
            if (!running) return
            started = true
            if (playingSince == 0L) playingSince = now
            playedMs = maxOf(playedMs, now - playingSince)
            barrierMedia = -1L
            if (!v.clock.ready) {
                deck.speed = 1f
                drift.interrupt(now)
                return // A new estimate republishes the current timeline.
            }
            if (now >= sampleAt) {
                sampleAt = now + 1000
                val action = drift.sample(now, error, deck.outputPcm)
                deck.driftSample(error, seekLead, action.name)
                deck.speed = action.speed
                if (action == Correction.SEEK) return catchUp(v, target, now)
            }
            wake(sampleAt - now)
        }
    }

    private fun catchUp(v: RoomSession.Snapshot, target: Long, now: Long) {
        pauseDeck()
        aligned = false
        catching = true
        status(v, "catching")
        if (current() == null) return
        // A little ahead of the room, waiting is all it takes.
        val ahead = deck.position - target
        if (ahead in 1..seekLead) return wake(ahead)
        // What is buffered lands in a fraction of a second. A new range takes this TV's recent time.
        val near = target + 1000
        val duration = v.title.getLong("duration")
        // A late reopen without the room in its buffer. The film's last seconds have no two seconds
        // after them to wait for.
        if (reopened() && ahead <= 0 && !buffered(near) && duration - near > 3000) {
            val short = near + 2000 - deck.buffered
            if (filling(short, now)) return wake(100)
            // Late in the revision it aimed in, the room did not move away: the reopen was slow.
            if (aimRev == v.rev) session.landings.slowOpen()
            deck.reopenFellShort(short, seekLead)
        }
        val fromBuffer = aims++ == 0 && buffered(near)
        farAims = if (!fromBuffer && seekLead >= RoomLandings.FARTHEST) farAims + 1 else 0
        val to = minOf(if (fromBuffer) near else target + seekLead, duration - 1)
        seek(to, now)
        aim = to
        aimRev = v.rev
    }

    private fun buffered(target: Long) = target >= deck.position && deck.buffered - target >= 2000

    // Still on the frame its reopen aimed at, before any other landing.
    private fun reopened() = aims == 0 && aim >= 0 && abs(deck.position - aim) <= 200

    // A reopen that took longer than it aimed for is still loading toward the room, [short] of it.
    // While its buffer closes on the room as fast as the room moves, which is loading at about
    // twice real time, that lands sooner than a new range.
    private fun filling(short: Long, now: Long): Boolean {
        if (short > seekLead) return false
        if (fillBy == 0L) fillBy = now + short + 1000
        return now + short <= fillBy
    }

    private fun seek(target: Long, now: Long) {
        ignoreStallUntil = now + 2000
        stuckAt = 0
        fillBy = 0
        aim = -1
        newRange = !buffered(target)
        seekingAt = now
        checkingUntil = now + 50
        deck.seek(target)
        wake(50)
    }
}
