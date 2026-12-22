package dev.alder

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock

/** Main-thread bridge. Every build but a demo installs it: a -wt-staging build on staging, the rest on production. */
internal class RoomAdapter(
    private val app: Application,
    private val connect: (RoomSession.Listener) -> RoomSession,
    private val prepare: (RoomMovie, Stream?, RoomSession?, RoomSession.Snapshot?, PlayerActivity?, (RoomMovie) -> Unit, (RoomFile?) -> Unit) -> Cancellable
) : RoomActions, RoomSession.Listener, Application.ActivityLifecycleCallbacks {
    companion object {
        private const val STAGING = "https://chadflix-watch-staging.chadflix-watch.workers.dev"
        private const val PRODUCTION = "https://chadflix-watch.chadflix-watch.workers.dev"
        const val ENTRY = "roomPlayback"
        const val CODE_RETRY_MS = 10_500L // past the server's 10 s cooldown shared by Invite and Remove
        /** Reopens in a row before Source Unavailable stays: at once, after 1 and 2 s, as .26 opens a source three times. A
         *  dropped range or a short loss of the link is over by then; a copy still failing is not coming back by itself. */
        const val REOPENS = 3
        /** A reopen that binds counts as working once the copy has played on this long: a copy that binds and fails at once
         *  is the decoder wedging, and reopening it each time would never end. */
        const val HELD_MS = 10000L
        const val LATE_TRY_MS = 30000L // after Source Unavailable, one try more by itself, for a TV nobody is near
        const val PICKS_SETTLE_MS = 1000L // a host stepping through the player's languages sends the one it stays on

        /** A staging build by its label: 1.4-chadflix.26-wt-staging or -wt-staging14. Never a demo. */
        fun staging(version: String) = "-wt-staging" in version && "demo" !in version

        /** The room service a build joins by its label, or null for a demo, which stays look-only (no link ever opens). */
        fun origin(version: String) = when {
            "demo" in version -> null
            staging(version) -> STAGING
            else -> PRODUCTION // the release, its -rc and A/B test copies
        }

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        fun install(app: Application) {
            if (RoomUi.actions != null) return
            val version = Updates.mine(app)
            val origin = origin(version) ?: return
            if (staging(version)) RoomFault.install(app) // adb can stall or drop the room copy: a staging build's test switch alone
            RoomSpeed.estimate = { androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(app).bitrateEstimate }
            val adapter = RoomAdapter(app, { RoomSession.create(app, origin, it) }) { movie, row, room, view, player, metadata, done ->
                RoomPreparation(app, movie, row, room, view, player, metadata, done).apply { begin() }
            }
            app.registerActivityLifecycleCallbacks(adapter)
            RoomUi.actions = adapter
            RoomUi.available = true
        }
    }

    private var session: RoomSession? = null
    private var movie: RoomMovie? = null
    private var selected: Stream? = null
    private var selectedGeneration = 1L
    private var cover: Activity? = null
    private var replacing: RoomLobby? = null
    private var draft: RoomFile? = null
    private var draftId: Long? = null
    private var draftRow: Stream? = null
    // A timeout or disconnect can cost us the paused draft before its accepted TITLE arrives.
    private data class Replacement(val id: Long, val g: Long, val term: Long, val movie: String,
                                   val timing: RoomTiming, val row: Stream)
    private var sentReplacement: Replacement? = null
    val picking get() = replacing != null
    private var job: Cancellable? = null
    private var attempt = 0
    private var file: RoomFile? = null
    private var generation = 0L
    private var host = false
    private var retryAt = 0L
    private var waitingForCode: Long? = null
    private var noCode = false // a guest: made host, it has no code (the server sends one only to the TV that made the room)
    private var codeRetried = false // a refused or unsent code request is tried once more, never again
    private var codeAt = 0L // that once more waits for the cooldown (the session's clock), even across a dropped link
    private var startCommand: Long? = null
    private var cancelCommand: Long? = null
    private var lobbyScreen: LobbyActivity? = null
    private var player: PlayerActivity? = null
    private var transfer: RoomFile? = null
    private var givenUp: RoomFile? = null // the hand-off the lobby's net gave up on (still open to a late player)
    private var retried = false // this start's one more try at opening the player is spent
    private var failed = false
    // The copy being reopened after it stopped mid-film, and its failed tries in a row.
    var recovering: RoomFile? = null
        private set
    private var tries = 0
    private var holdMs = HELD_MS // how long the bound copy must play before its tries count afresh: a minute after the card
    private var afterCard = false // the copy's try now is one after Source Unavailable: by hand, its 30 s one or the link's return
    private var lateTried = false // that 30 s try is spent until the copy plays again
    private var linkTry = false // the try now is the one a returning link gives the card: if it fails, the 30 s one is armed again
    private var retryCard: android.app.Dialog? = null
    private var reportId: Long? = null
    private var repeatReport = false

    private var finishedOwner: RoomExit? = null
    private var nextJob: Cancellable? = null
    private var nextFile: RoomFile? = null
    private var notice: RoomLobby.Change? = null
    private var lateTick = false
    // The Story So Far: the film it was asked for (once per film), what came back, and the job's ticket.
    private var recapG = 0L
    private var recap: Pair<String, Long>? = null // the text and the room's cut it stops at
    private var recapClosed = false // closed for good in the film (a key, its 30 s, a menu): no player screen shows it again
    private var recapHandoff = false // the lobby showed it as it opened the player: that player's card cross-fades from the lobby's
    @Volatile private var recapTicket = 0 // a new one stops the job's work: read on the pool before each network step

    private var bridge: RoomPlayerBridge? = null
    private val autoSwitch = RoomAutoSwitch(app, prepare, ::autoReplace) {
        picking || job != null || draftId != null || startCommand != null
    }

    /** The name on the room: [RoomUi.host] when [hosting] (picked on Host a Watch Party!), else the app's own profile. */
    private fun name(hosting: Boolean = false) = ((if (hosting) RoomUi.host else null) ?: Profiles.active(app))?.name.orEmpty()

    override fun join(code: String) {
        if (session != null || job != null) return
        if (SystemClock.elapsedRealtime() < retryAt) return RoomUi.step(RoomStep.TOO_MANY)
        val profile = name()
        if (!RoomWire.validName(profile)) return RoomUi.step(RoomStep.SERVICE_DOWN)
        host = false
        RoomUi.step(RoomStep.JOINING)
        RecapText.since = SystemClock.elapsedRealtime()
        val room = connect(this)
        session = room
        room.join(profile, code)
    }

    override fun useFile(stream: Stream) {
        finishedOwner?.picker?.let { return prepareMovie(it, stream) }
        replacing?.let { return replaceFile(it, stream) }
        if (session != null || job != null) return
        val title = RoomUi.movie ?: return RoomUi.step(RoomStep.UNAVAILABLE)
        if (!RoomWire.validName(name(hosting = true))) return RoomUi.step(RoomStep.UNAVAILABLE)
        if (!stream.isVideo) return RoomUi.step(RoomStep.BAD_FILE)
        host = true
        selected = stream
        selectedGeneration = 1L
        movie = title
        RoomUi.step(RoomStep.CHECKING)
        checkFile(title, stream, null)
    }

    override fun retryCreate() {
        (if (picking) draftRow else selected)?.let { useFile(it) }
    }

    private fun clearFile() {
        attempt++
        job?.cancel()
        job = null
        transfer = null
        givenUp = null
        file?.close()
        file = null
        retryCard?.dismiss()
        retryCard = null
        failed = false
        reportId = null
        repeatReport = false
    }

    private fun report(phase: String) {
        val room = session ?: return
        val view = room.snapshot ?: return
        reportId = room.command("STATUS", "g" to view.g, "rev" to view.rev, "phase" to phase, "rtt" to view.clock.rtt)
    }

    // A TV reopening a copy that stopped mid-film stays out of the others' waits. With nobody
    // else in the film, the room holds its place for it instead.
    private fun rechecking(lobby: RoomLobby?) =
        if (recovering != null && lobby?.accompanied == true) "loading" else "checking"

    private fun checkFile(title: RoomMovie, stream: Stream?, view: RoomSession.Snapshot?) {
        clearFile()
        val ticket = attempt
        val current = session
        val phase = rechecking(current?.lobby)
        if (view != null && current?.lobby?.you?.phase != phase) report(phase)
        if (ticket != attempt) return
        job = prepare(title, stream, current, view, player, { info ->
            if (ticket == attempt && current != null && current === session && info.id == movie?.id) {
                movie = info
                changed(current)
            } else if (ticket + 1 == attempt && session == null && info.id == title.id) {
                RoomUi.state?.takeIf { it.noMatch }?.let {
                    RoomUi.show(it.copy(title = info.title, cert = info.cert, facts = info.facts, art = roomArt(info), logo = info.logo))
                }
            }
        }) { result ->
            val latest = current?.snapshot
            if (ticket != attempt || current !== session ||
                view != null && (latest?.clock !== view.clock || latest.g != view.g || current.lobby?.mode == "finished")) {
                result?.close()
                return@prepare
            }
            job = null
            if (result != null && view != null && !result.matches(latest)) {
                result.close()
                fileFailed(current)
                current?.let(::changed)
                return@prepare
            }
            file = result
            if (view == null) {
                if (result == null) return@prepare RoomUi.step(RoomStep.BAD_FILE)
                RoomUi.step(RoomStep.CREATING)
                val room = connect(this)
                session = room
                room.host(name(hosting = true), title.id, result.timing)
            } else if (result == null) {
                fileFailed(current)
                current?.let(::changed)
            } else {
                failed = false
                movie = result.movie
                report("fileReady")
                current?.let(::changed)
            }
        }
    }

    private fun fileFailed(room: RoomSession?) {
        if (room?.lobby?.you?.phase != "loading") report("loading")
        if (recovering == null || room == null) failed = true else reopen(room)
    }

    /** The bound copy stopped getting there. Reopen its verified row at the room's position: at once, then after 1 and 2 s
     *  ([REOPENS] failed tries in a row; a copy that has played [HELD_MS] starts the count again, one after the card a minute). */
    fun recover(owner: PlayerActivity, copy: RoomFile?): Boolean {
        val room = session ?: return false
        val view = room.snapshot ?: return false
        val playback = room.playback ?: return false
        if (owner !== player || copy == null || !copy.matches(view) ||
            room.lobby?.inProgress != true || playback.controls == null) return false
        // Re-check 14 (M1): played, not bound. A copy that binds and never plays, or plays a moment and then wedges, fails
        // at its stuck timer, 10 s or more after the bind, and was reopened afresh each time, for good. Only [holdMs] of
        // play in one go counts.
        val played = playback.playedMs
        playback.detach()
        if (played >= holdMs) {
            tries = 0
            lateTried = false
        }
        recovering = copy
        reopen(room)
        changed(room)
        return true
    }

    private fun reopen(room: RoomSession) {
        val copy = recovering ?: return
        clearFile()
        // Pass 14: the tries went on every 15 s, then every minute, for good, each on a new hardware decoder, with the remote
        // swallowed and the last frame up: a frozen TV someone power-cycled. Like .26's player (a source tried three times,
        // then its error), the copy gets its quick tries and then Source Unavailable stays, with Retry for one more by hand.
        if (tries >= REOPENS) {
            android.util.Log.i("RoomReopen", "stop tries=$tries card=sourceUnavailable")
            failed = true
            afterCard = false
            if (room.lobby?.you?.ready == true) report("loading")
            // Review 14 (the owner's call): a Wi-Fi dip outlasts the quick tries, and nobody may be near the remote. The card
            // gets one try more by itself 30 s on, and one when the room's link comes back (changed() checks the row again).
            // A returning link drops the 30 s one, so a link try that fails arms it again: one each return, and one after it.
            if (!lateTried || linkTry) {
                lateTried = true
                linkTry = false
                val ticket = attempt
                room.later(LATE_TRY_MS) {
                    val view = room.snapshot
                    if (ticket == attempt && failed && recovering === copy && room === session && view != null && copy.matches(view)) {
                        android.util.Log.i("RoomReopen", "retry late=${LATE_TRY_MS / 1000}s")
                        afterCard = true
                        checkFile(copy.movie, copy.source.stream, view)
                        changed(room)
                    }
                }
            }
            return
        }
        val wait = tries * 1000L
        android.util.Log.i("RoomReopen", "try=${tries + 1}/$REOPENS waitMs=$wait")
        tries++
        val ticket = attempt
        if (wait > 0 && room.lobby?.you?.ready == true) report("loading")
        val open = {
            val view = room.snapshot
            if (ticket == attempt && recovering === copy && room === session && view != null && copy.matches(view)) {
                checkFile(copy.movie, copy.source.stream, view)
            }
        }
        if (wait > 0) room.later(wait) {
            open()
            if (room === session) changed(room)
        } else open()
    }

    fun retryMatch() {
        val view = session?.snapshot ?: return
        val playback = session?.playback
        if (!failed && playback?.controls?.retry != true) return
        // Asked for by hand, the card comes straight back if this fails too.
        if (recovering != null) {
            tries = tries.coerceAtLeast(REOPENS)
            afterCard = true
        }
        android.util.Log.i("RoomReopen", "retry byHand=true")
        playback?.detach()
        checkFile(movie ?: return, selected.takeIf { host && view.g == selectedGeneration }, view)
        session?.let(::changed)
    }

    override fun changed(session: RoomSession) {
        if (session !== this.session) return
        val lobby = session.lobby
        val view = session.snapshot
        if (view == null || lobby == null) {
            lateTick = false
            notice = null
            if (session.reconnecting) {
                discardMovie()
                if (RoomUi.picker != null) RoomUi.pick(null)
            }
            if (session.reconnecting || draftId == null) discardPicker()
            waitingForCode = null
            // A foreground guest can keep its paused copy until the new TITLE is checked.
            if (lobbyScreen == null || transfer != null || file == null ||
                !session.reconnecting && RoomUi.state?.isHost == true) clearFile()
            generation = 0
            startCommand = null
            cancelCommand = null
            RoomUi.state?.let { old ->
                RoomUi.show(old.copy(code = "", seconds = 0, updating = true, ref = null, change = null,
                    seats = old.seats.map { if (it.you) it.copy(status = SeatStatus.RECONNECTING) else it }))
            }
            return
        }
        if (lobby.mode == "finished") {
            clearFile()
            recovering = null
            if (finishedOwner == null) {
                // The old player has stopped and released the film. Its lifecycle can no longer leave the room.
                player?.let { owner ->
                    bridge?.detach()
                    bridge = null
                    session.exit?.handoff()
                    player = null
                    owner.openFinished()
                    owner.finish()
                }
                val exit = RoomExit(session, { false }, ::discardMovie) {}
                finishedOwner = exit
                exit.changed = { state ->
                    if (state.lobby === session.lobby && state.finished && RoomUi.state?.ref === state.lobby)
                        changed(session)
                }
            }
        } else finishedOwner?.let {
            // RoomMoviePicker.close already discarded every draft except the exact accepted TITLE.
            it.handoff()
            finishedOwner = null
            nextFile?.takeIf { view.isHost && it.matches(view) }?.let { checked ->
                file = checked
                movie = checked.movie
                selected = checked.source.stream
                selectedGeneration = view.g
                host = true
                nextFile = null
            }
            discardMovie()
        }
        sentReplacement?.let { sent ->
            if (sent.g != view.g || sent.term != view.term || !view.isHost || lobby.mode != "lobby") {
                sentReplacement = null
                if (sent.g + 1 == view.g && sent.term == view.term && view.isHost && lobby.mode == "lobby" &&
                    sent.movie == view.title.getString("movie") && sent.timing.duration == view.title.getLong("duration") &&
                    sent.timing.fpsMilli == view.title.getInt("fpsMilli")) {
                    clearFile()
                    if (draftId == sent.id) {
                        file = draft
                        draft = null
                        draftId = null
                    }
                    selected = sent.row
                    selectedGeneration = view.g
                    host = true
                }
            }
        }
        replacing?.let { from ->
            if (from.g != view.g || from.term != view.term || !view.isHost || lobby.mode != "lobby") discardPicker()
        }
        if (generation != view.g) {
            generation = view.g
            notice = lobby.change
            if (notice != null) session.later(5000) {
                if (generation == view.g) {
                    notice = null
                    changed(session)
                }
            }
            val id = view.title.getString("movie")
            if (movie?.id != id) {
                movie = RoomMovie(id, app.getString(R.string.kind_movie), null, emptyList(), null, null)
                if (lobby.mode == "finished") Profiles.active(app)?.authKey?.let { key ->
                    roomMetadata(android.os.Handler(app.mainLooper), key, id) { info ->
                        if (this.session === session && generation == view.g) {
                            movie = info
                            changed(session)
                        }
                    }
                }
            }
            val retained = file?.takeIf { it.matches(view) && it.decoder.playbackState == androidx.media3.common.Player.STATE_READY &&
                !it.decoder.playWhenReady }
            if (lobby.needsFileCheck && retained != null && (!view.isHost || selectedGeneration == view.g)) {
                report("fileReady")
                if (view !== session.snapshot) return
            } else if (lobby.mode != "finished" && (lobby.needsFileCheck || retained == null)) {
                // A link that dropped mid-recovery goes on with the same row.
                if (recovering?.matches(view) != true || !lobby.inProgress || !lobby.you.included) recovering = null
                if (recovering != null && tries >= REOPENS) {
                    android.util.Log.i("RoomReopen", "retry linkBack=true")
                    linkTry = true
                    afterCard = true
                }
                checkFile(movie!!, recovering?.source?.stream ?: selected.takeIf { host && view.g == selectedGeneration }, view)
                if (view !== session.snapshot) return
            }
        }
        if (session.checkFailed && job != null) {
            clearFile()
            fileFailed(session)
            if (view !== session.snapshot) return
        }
        if (repeatReport) {
            repeatReport = false
            if (file != null && lobby.you.phase !in listOf("fileReady", "catching", "watching")) report("fileReady")
            // The room never heard that this TV is out. It must not wait for it.
            else if (file == null && recovering != null && lobby.you.ready) report(rechecking(lobby))
            if (session.snapshot !== view) return
        }
        if (lobby.mode != "lobby") startCommand = null
        if (lobby.seconds == 0) cancelCommand = null
        val title = movie ?: return
        autoSwitch.changed(session, lobby, view, title)
        val seats = lobby.seats.map { row ->
            val status = when {
                row.phase == "reconnecting" -> SeatStatus.RECONNECTING
                row.phase == "unavailable" -> SeatStatus.UNAVAILABLE
                row.you && row.host && file == null && lobby.mode == "lobby" -> SeatStatus.CHECKING
                row.ready -> SeatStatus.READY
                row.phase == "fileReady" -> SeatStatus.FILE_READY
                row.phase == "joined" -> SeatStatus.JOINED
                else -> SeatStatus.CHECKING
            }
            Seat(row.member.toString(), row.name, seatColor(row.member), status, row.host, row.you)
        }
        val shownRecap = recap?.takeIf { recapG == view.g }
        val late = if (lobby.waiting) RoomLate(session.positionMs().coerceAtLeast(0), lobby.mode != "running",
            shownRecap?.first, shownRecap?.second ?: 0) else null
        // From ten minutes and a second (the room's own clock may be a little behind this TV's); a host never gets one.
        if (late != null && recapG != view.g && late.position >= RecapText.FROM_MS + 1000 && !view.isHost && session.recapOffered)
            startRecap(session, view)
        if (late?.paused == false && !lateTick) {
            lateTick = true
            session.later(1000) {
                lateTick = false
                if (session.lobby?.waiting == true) changed(session)
            }
        }
        val next = RoomState(title.title, title.cert, title.facts, session.invitation.orEmpty(),
            seats, title.logo, shownArt(title), lobby.seconds, lobby.cancelled, lobby.updating || startCommand != null, lobby,
            matching = !lobby.you.host && lobby.mode != "finished" &&
                (file == null && session.playback == null || lobby.you.phase !in listOf("fileReady", "catching", "watching")),
            late = late, change = notice,
            finished = finishedOwner?.state?.let { RoomFinished(it.finishedMinutes, it.tooLong, session.social.tally()) },
            muted = lobby.seats.filter { session.social.isMuted(it.member) }.map { it.member.toString() }.toSet())
        if (!picking && RoomUi.step != null) RoomUi.step(null)
        if (RoomUi.state?.ref !== lobby || RoomUi.state != next) RoomUi.show(next)
        if (RoomUi.picker !== finishedOwner?.state?.picker) RoomUi.pick(finishedOwner?.state?.picker)
        // A guest made host has no code (the server sends it only to the TV that made the room): it asks for a new one, once,
        // so the lobby and People show it. A host keeps its code through a drop or Home, so it never asks; asking replaces the code.
        if (session.invitation != null) { waitingForCode = null; noCode = false }
        else if (lobby.you.host && noCode && waitingForCode == null && session.loop.now() >= codeAt) {
            noCode = false
            waitingForCode = session.command("INVITE", "term" to lobby.term, "action" to "new")
            if (waitingForCode == null) retryCode(session)
        }
        if (!lobby.you.host) { noCode = true; codeRetried = false }
        bridge?.failed(failed)
        showRetry()
        enterPlayer()
    }

    // The Story So Far (level 5): once per film, for a TV that came in ten minutes or more after the start, asked while it waits
    // to press Ready; Ready does not stop it (design/recap-persist: a late one shows in the film). Its English add-on subtitles,
    // read as the player would read them; nothing past the room's own cut leaves this TV. Every failure is silent: no block.
    // Leaving and a new film stop it; its own deadline bounds the rest.
    private fun startRecap(room: RoomSession, view: RoomSession.Snapshot) {
        recapG = view.g
        recap = null
        recapClosed = false; recapHandoff = false
        val ticket = ++recapTicket
        val key = Profiles.active(app)?.authKey ?: return
        val id = view.title.getString("movie")
        val duration = view.title.getLong("duration")
        val stream = file?.source?.stream
        val lang = RecapText.language(Settings.appLanguage(app).ifEmpty { app.resources.configuration.locales[0].toLanguageTag() })
        fun alive() = ticket == recapTicket && session === room && room.snapshot?.g == view.g
        Screen.pool.execute {
            val (cues, meta) = runCatching { recapSource(key, id, duration, stream) { ticket == recapTicket } }.getOrNull() ?: return@execute
            RecapText.lap("fileReady")
            room.loop.post(0) {
                if (alive()) room.recap(lang) { grant ->
                    RecapText.lap(if (grant != null) "grant" else "noGrant")
                    if (grant != null && alive()) Screen.pool.execute {
                        val text = RecapText.upTo(cues, RecapText.cut(grant.at)) ?: return@execute
                        val year = meta.year?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }.orEmpty()
                        room.loop.post(0) {
                            if (alive()) room.recapPost(grant, lang, RecapText.fit(meta.name, 200), year,
                                RecapText.fit(meta.description.orEmpty(), 2048), text) { reply ->
                                RecapText.lap(if (reply != null) "reply" else "noReply")
                                if (reply != null && alive()) {
                                    recap = reply to grant.at
                                    changed(room)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /** Blocks on the network. The film's details and the cues of its first English add-on file that fits the film (two tried),
     *  through the same calls and cache as the player's, which finds the file already there later. [live] is asked before each
     *  add-on call, each download and the parse: Ready, the film or the link moving on stops the work there. */
    private fun recapSource(key: String, id: String, duration: Long, stream: Stream?, live: () -> Boolean): Pair<List<RecapText.Cue>, Meta>? {
        val since = SystemClock.elapsedRealtime()
        val addons = Stremio.addons(key)
        if (!live()) return null
        val meta = (addons.savedMeta("movie", id) ?: addons.meta("movie", id))?.takeIf { it.name.isNotBlank() } ?: return null
        val files = ArrayList<Subtitle>()
        for (a in addons.filter { it.serves("subtitles", "movie", id) }.distinctBy { it.base }) {
            if (!live()) return null
            files += runCatching { a.subtitles("movie", id, stream) }.getOrDefault(emptyList()).filter { Languages.same(it.lang, "en") }
        }
        RecapText.lap("subtitleList")
        // Not a bound on the work (each add-on has its own timeout): lists that came this late are no use to a lobby.
        if (SystemClock.elapsedRealtime() - since > 8000) return null
        for (sub in files.take(2)) {
            if (!live()) return null
            val ready = runCatching { SubtitleFiles.prepare(java.io.File(app.cacheDir, "subtitles"), sub) }.getOrNull() ?: continue
            if (ready.file.length() > 2_000_000 || !live()) continue // a film's subtitles are well under 1 MB
            return (RecapText.cues(ready.file.readText(), ready.mimeType, duration) ?: continue) to meta
        }
        return null
    }

    private fun showRetry() {
        if (!failed || player != null || retryCard?.isShowing == true) return
        val screen = lobbyScreen ?: return
        retryCard = screen.roomCard(screen.getString(R.string.room_file_unavailable), back = { screen.askLeave(::showRetry) },
            buttons = arrayOf(screen.getString(R.string.action_try_again) to ::retryMatch,
                screen.getString(R.string.room_leave) to ::leaveRoom))
    }

    private fun enterPlayer() {
        val room = session ?: return
        val lobby = room.lobby ?: return
        // The start is over (stopped, finished) with its player never come: nothing is on its way any more.
        if (!lobby.inProgress && player == null) { transfer = null; givenUp = null }
        val prepared = file ?: return
        if (!lobby.inProgress || !lobby.you.included || !lobby.you.ready) return
        // One hand-off at a time; a hand-off the lobby's net gave up on is tried once more, on the next room update.
        if (transfer != null && (transfer !== prepared || givenUp !== prepared || retried)) return
        player?.let { return bind(it, prepared) }
        val from = lobbyScreen ?: return
        retried = transfer != null // a new start gets its own one retry
        givenUp = null
        transfer = prepared
        recapHandoff = filmRecap(room, false) != null // the lobby's card is up as the player opens
        from.startActivity(Intent(from, PlayerActivity::class.java).putExtra(ENTRY, true)
            .putExtra("id", prepared.movie.id).putExtra("videoId", prepared.movie.id)
            .putExtra("name", movie?.title ?: prepared.movie.title)
            // The lobby's art under the player's shade: its first frame is the countdown's last one (the same cached picture).
            .putExtra("background", shownArt(movie ?: prepared.movie)),
            // So no window animation either: the player's own (the lobby dimmed to black, the player faded up) blinked between two equal pictures.
            android.app.ActivityOptions.makeCustomAnimation(from, 0, 0).toBundle())
        // A player not come after NO_PLAYER_MS: with the lobby still up, its own net brings the lobby back and the viewer stays
        // in the room. The hand-off stays open, so a slow player that comes later still takes the film (and the lobby goes, as
        // on any hand-off). With no lobby left to come back to, leave.
        room.later(LobbyActivity.NO_PLAYER_MS) {
            if (transfer !== prepared || givenUp === prepared) return@later
            if (lobbyScreen == null) room.leave() else givenUp = prepared
        }
    }

    fun take(owner: PlayerActivity): RoomFile? {
        val pending = transfer ?: return null
        val room = session ?: return null
        if (!pending.matches(room.snapshot) || owner.intent.getStringExtra("id") != pending.movie.id) return null
        val exit = owner.attachRoom(room) ?: return null
        transfer = null
        givenUp = null
        player = owner
        lobbyScreen?.finish()
        val handoff = recapHandoff
        recapHandoff = false
        bridge = RoomPlayerBridge(owner, exit, ::retryMatch, { filmRecap(room, handoff) }, { recapClosed = true }).also { it.attach() }
        return pending
    }

    /** The Story So Far for the film [room] plays now, until it closes for good on this TV. */
    private fun filmRecap(room: RoomSession, handoff: Boolean): RoomRecap? =
        recap?.takeIf { !recapClosed && recapG == room.snapshot?.g }?.let { RoomRecap(it.first, it.second, handoff) }

    fun resumePlayer(owner: PlayerActivity) {
        if (owner === player) enterPlayer()
    }

    fun bind(owner: PlayerActivity, prepared: RoomFile) {
        val room = session ?: return
        if (owner !== player || file !== prepared || !prepared.matches(room.snapshot)) return
        if (!owner.canAcceptRoomFile(prepared)) return
        file = null
        owner.acceptRoomFile(prepared)
        owner.bindRoomPlayback(room, prepared.source) { controls ->
            if (controls?.retry == true) {
                failed = true
                bridge?.failed(true)
            }
            bridge?.playback(controls)
        } ?: return room.leave()
        if (recovering != null) {
            recovering = null
            // Review 14: only failed tries count. A reopen that plays on for 10 s starts them again, so a slow evening of drops
            // is not stopped by its fourth; one that fails before it has played 10 s was a failed try. A try after the card
            // is not counted afresh until it has played a minute.
            holdMs = if (afterCard) 60000 else HELD_MS
            afterCard = false
            linkTry = false
        }
        bridge?.checkTracks(prepared.decoder.currentTracks, hostLanguages())
    }

    /** One picture on every TV in the room, under the lobby, the count and the player's first frame: the film's title-free
     *  backdrop once this TV keeps it (the host's title page asks for it; a guest's [roomMetadata] looks it up), else the art
     *  that came with the title. */
    internal fun roomArt(title: RoomMovie) = Tmdb.savedBackdrop(title.id) ?: title.art

    private var countArt: Pair<String, String?>? = null // the film's id, and the art its count started on
    /** [roomArt], held from the count on (review 14, S1): it may change once before (a guest's add-on art, then the backdrop
     *  when its lookup lands, or the host's when its own is kept), but never during the count, at the hand-off or after. */
    private fun shownArt(title: RoomMovie): String? {
        val lobby = session?.lobby
        if (lobby?.mode == "lobby" && lobby.seconds == 0) countArt = null // no count yet, or it was called off
        else if (lobby != null && lobby.seconds > 0 && countArt?.first != title.id) countArt = title.id to roomArt(title)
        return countArt?.takeIf { it.first == title.id }?.second ?: roomArt(title)
    }

    /** What the host's film plays in (its start, then the host's own picks), which a guest's player starts in too. Null on the
     *  host's own TV, or when none came. */
    fun hostLanguages() = session?.snapshot?.takeIf { !it.isHost }?.languages

    private var picks = 0
    /** The host picked an audio or subtitle language in the room's player: a TV that joins the film from now on starts in it,
     *  read the way START's are. Nobody watching changes. A guest's picks are its own. */
    fun languagesPicked(movieId: String) {
        val room = session ?: return
        if (room.snapshot?.isHost != true) return
        val ticket = ++picks
        // The film the picks were made in: a new one inside the wait has its own (review 14).
        room.later(PICKS_SETTLE_MS) {
            if (ticket == picks && session === room && room.snapshot?.title?.optString("movie") == movieId)
                room.tracks(Settings.startLanguages(app, movieId))
        }
    }

    private fun current(shown: RoomState) = session?.lobby?.takeIf { it === shown.ref }

    override fun toggleReady(shown: RoomState) {
        val lobby = current(shown) ?: return
        if (lobby.seconds > 0 && !lobby.canWithdraw) return
        if (lobby.canWithdraw || file != null) session?.ready(lobby, !lobby.canWithdraw)
    }

    override fun start(shown: RoomState) {
        val lobby = current(shown) ?: return
        val prepared = file
        if (picking || startCommand != null || prepared == null || shown.startBlock != null) return
        startCommand = session?.start(lobby, without = shown.notReady.isNotEmpty(),
            languages = Settings.startLanguages(app, prepared.movie.id))
        if (startCommand != null) session?.let(::changed)
    }

    override fun cancelStart(shown: RoomState) {
        val lobby = current(shown) ?: return
        if (cancelCommand == null) cancelCommand = session?.cancelStart(lobby)
    }

    override fun mute(id: String, mute: Boolean) {
        session?.social?.mute(id.toLongOrNull() ?: return, mute)
    }

    override fun remove(id: String) {
        val lobby = current(RoomUi.state ?: return) ?: return
        val target = lobby.seats.firstOrNull { !it.you && it.member.toString() == id } ?: return
        if (lobby.you.host) session?.removeOnce("term" to lobby.term, "member" to target.member)
    }

    /** The code request was refused (the Remove/Invite cooldown, too many codes) or not sent: once more after the cooldown. */
    private fun retryCode(room: RoomSession) {
        if (codeRetried) return
        codeRetried = true
        noCode = true
        codeAt = room.loop.now() + CODE_RETRY_MS
        room.later(CODE_RETRY_MS) { if (session === room) changed(room) }
    }

    override fun chooseAnotherFile() {
        val from = lobbyScreen ?: return
        val title = movie ?: return
        val lobby = current(RoomUi.state ?: return) ?: return
        if (!lobby.you.host || lobby.mode != "lobby" || picking || job != null || draftId != null || startCommand != null) return
        replacing = lobby
        RoomUi.movie = title
        from.startActivity(Intent(from, StreamsActivity::class.java)
            .putExtra("pick", true).putExtra("together", true).putExtra("roomReplace", true)
            .putExtra("type", "movie").putExtra("id", title.id).putExtra("videoId", title.id)
            .putExtra("name", title.title).putExtra("background", roomArt(title)))
    }

    // Keep the old checked copy until the server commits this same-movie replacement.
    private fun replaceFile(from: RoomLobby, row: Stream) {
        val room = session ?: return
        val title = movie ?: return
        if (job != null || draftId != null || !row.isVideo) return
        draftRow = row
        autoSwitch.manual(title.id)
        val ticket = ++attempt
        RoomUi.step(RoomStep.CHECKING)
        job = prepare(title, row, null, null, null, {}) { result ->
            if (ticket != attempt || replacing !== from || room !== session) {
                result?.close()
                return@prepare
            }
            job = null
            if (result == null) return@prepare RoomUi.step(RoomStep.BAD_FILE)
            sendReplacement(room, from, title.id, row, result)
        }
    }

    private fun sendReplacement(room: RoomSession, from: RoomLobby, movie: String, row: Stream, result: RoomFile) {
        draft = result
        val id = room.command("SET_TITLE", "g" to from.g, "rev" to from.rev, "term" to from.term,
            "movie" to movie, "duration" to result.timing.duration, "fpsMilli" to result.timing.fpsMilli)
        if (id == null) failDraft() else {
            sentReplacement = Replacement(id, from.g, from.term, movie, result.timing, row)
            draftId = id
            room.later(5000) { if (draft === result) failDraft() }
        }
    }

    /** [RoomAutoSwitch]: the host's TV takes a copy of the cut more of the room can watch, as a copy chosen by hand is taken. */
    private fun autoReplace(row: Stream, result: RoomFile) {
        val room = session
        val from = room?.lobby
        val title = movie
        if (room == null || from == null || title == null || !from.you.host || from.mode != "lobby" || picking || job != null ||
            draftId != null || startCommand != null) return result.close()
        sendReplacement(room, from, title.id, row, result)
    }

    override fun bestForEveryone() = autoSwitch.best.takeIf { session?.snapshot?.isHost == true }

    private fun releaseDraft() {
        draft?.close()
        draft = null
        draftId = null
    }

    private fun failDraft() {
        if (!picking) return releaseDraft() // an automatic switch: nothing on screen
        if (cover !is StreamsActivity || cover?.isFinishing != false) return discardPicker()
        releaseDraft()
        RoomUi.step(RoomStep.UNAVAILABLE)
    }

    private fun discardPicker() {
        if (!picking) return
        replacing = null
        draftRow = null
        attempt++
        job?.cancel()
        job = null
        releaseDraft()
        RoomUi.step(null)
    }

    override fun chooseAnotherMovie() {
        finishedOwner?.openPicker(RoomMoviePicker.catalogue(app))
    }
    override fun findMovie(query: String) { finishedOwner?.picker?.find(query) }
    override fun pickMovie(shown: RoomMoviePicker.State, index: Int) { finishedOwner?.picker?.select(shown, index) }
    override fun movieFiles(shown: RoomMoviePicker.State) { finishedOwner?.picker?.sources(shown) }
    override fun useMovie(shown: RoomMoviePicker.State) { finishedOwner?.picker?.confirm(shown) }
    override fun pickerBack() { finishedOwner?.picker?.back() }
    override fun cancelPicker() { finishedOwner?.cancelPicker() }

    private fun discardMovie() {
        nextJob?.cancel()
        nextJob = null
        nextFile?.close()
        nextFile = null
    }

    private fun prepareMovie(picker: RoomMoviePicker, row: Stream) {
        val opening = picker.prepare(RoomUi.picker ?: return) ?: return
        if (!row.isVideo) return picker.failed(opening)
        val m = opening.movie!!
        val title = RoomMovie(m.id, m.name, m.certification ?: knownCertificate(m.id),
            listOfNotNull(m.year?.take(4), m.genres.firstOrNull(), m.runtime), m.logo, m.background)
        Tmdb.saveBackdropLater(m.id, "movie") // the room's picture ([roomArt]), as Watch Together's first film
        nextJob = prepare(title, row, null, null, null, {}) { result ->
            if (finishedOwner?.picker !== picker || picker.state !== opening) {
                result?.close()
                return@prepare
            }
            nextJob = null
            if (result == null) return@prepare picker.failed(opening)
            nextFile = result
            picker.prepared(opening, result.timing)
        }
    }

    override fun endRoom() {
        val room = session ?: return
        val shown = RoomUi.state ?: return
        if (room.end(current(shown) ?: return)) RoomUi.show(shown.copy(ref = null, updating = true))
    }
    override fun leaveRoom() {
        if (session == null && RoomUi.state?.noMatch == true) RoomUi.show(null)
        else session?.leave()
    }
    override fun cancelJoin() = cancelCreate()
    override fun cancelCreate() {
        if (picking) {
            if (draftId == null) discardPicker()
            return
        }
        if (RoomUi.state != null) return
        session?.leave()
        clearFile()
        selected = null
        movie = null
        RoomUi.movie = null
        RoomUi.host = null
        RoomUi.step(null)
    }

    override fun rejected(id: Long, reason: String) {
        if (id == waitingForCode) { waitingForCode = null; session?.let(::retryCode) }
        if (id == sentReplacement?.id) sentReplacement = null
        if (id == draftId) failDraft()
        if (id == reportId && reason == "stale") repeatReport = true
        if (id == startCommand) {
            startCommand = null
            session?.let(::changed)
        }
        if (id == cancelCommand) cancelCommand = null
        if (reason == "stale" && id == session?.playback?.refusedSeek) bridge?.say(NoticeKind.STALE_SEEK)
    }

    override fun closed(reason: String, retryMs: Long) {
        val entered = RoomUi.state != null
        val from: Activity? = player ?: cover ?: lobbyScreen
        bridge?.closed(reason)
        recovering = null
        tries = 0
        holdMs = HELD_MS
        afterCard = false
        lateTried = false
        linkTry = false
        bridge = null
        session = null
        RecapText.since = 0
        sentReplacement = null
        finishedOwner = null
        discardMovie()
        notice = null
        lateTick = false
        recapG = 0
        recap = null
        recapClosed = false; recapHandoff = false
        recapTicket++
        waitingForCode = null
        noCode = false
        codeRetried = false
        codeAt = 0L
        discardPicker()
        autoSwitch.reset()
        player = null
        startCommand = null
        cancelCommand = null
        generation = 0
        clearFile()
        movie = null
        if (entered || reason == "left") {
            selected = null
            RoomUi.movie = null
            RoomUi.host = null
        }
        if (!host && reason == "throttled") retryAt = SystemClock.elapsedRealtime() + retryMs
        if (entered && reason == "noMatch" && from !is PlayerActivity) {
            RoomUi.show(RoomUi.state?.copy(ref = null, code = "", noMatch = true, matching = false, seconds = 0))
            return
        }
        val answer = when {
            reason == "left" -> null
            reason == "removed" -> RoomStep.REMOVED
            entered -> if (RoomUi.state?.isHost != true && from !is PlayerActivity) RoomStep.CLOSED else null
            host -> when (reason) {
                "busy", "throttled" -> RoomStep.BUSY
                "version" -> RoomStep.UPDATE
                else -> RoomStep.UNAVAILABLE
            }
            else -> when (reason) {
                "expired" -> RoomStep.NO_ROOM
                "full" -> RoomStep.FULL
                "throttled" -> RoomStep.TOO_MANY
                "invalid", "forbidden" -> RoomStep.EXPIRED
                else -> RoomStep.SERVICE_DOWN
            }
        }
        RoomUi.show(null)
        if (RoomUi.picker != null) RoomUi.pick(null)
        RoomUi.step(answer)
        if (entered && (answer == RoomStep.REMOVED || answer == RoomStep.CLOSED)) {
            from?.startActivity(Intent(from, JoinRoomActivity::class.java).putExtra("roomResult", answer.name))
            from?.finish()
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is MovieFinishedActivity || activity is StreamsActivity &&
            (activity.intent.getBooleanExtra("roomReplace", false) || activity.intent.getBooleanExtra(StreamsActivity.ANOTHER_MOVIE, false))) {
            cover = activity
            session?.foreground()
        }
        if (activity is LobbyActivity) {
            if (picking && draftId == null) discardPicker()
            lobbyScreen = activity
            session?.foreground()
            showRetry()
            enterPlayer()
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (activity === cover) {
            cover = null
            if (activity.isFinishing && draftId == null) discardPicker()
            if (lobbyScreen == null && (player == null || !activity.isFinishing)) session?.background()
        } else if (activity === lobbyScreen) {
            retryCard?.dismiss()
            retryCard = null
            lobbyScreen = null
            if (player == null && (transfer == null || givenUp === transfer) && cover == null) session?.background()
        } else if (activity is JoinRoomActivity || activity is StreamsActivity && activity.intent.getBooleanExtra("together", false)) {
            if (RoomUi.state == null) cancelCreate()
        }
    }

    override fun onActivityDestroyed(activity: Activity) {}
    override fun onActivityCreated(activity: Activity, state: Bundle?) {}
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
}
