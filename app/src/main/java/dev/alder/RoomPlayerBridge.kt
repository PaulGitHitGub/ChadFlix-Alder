package dev.alder

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Tracks

/** One foreground player. Keep the displayed authority and private phone offer here, never in an intent. */
internal class RoomPlayerBridge(
    val screen: PlayerActivity, private val exit: RoomExit, private val retryFile: () -> Unit,
    /** The Story So Far for this film, until it closes for good ([recapClosed]). */
    private val recap: () -> RoomRecap? = { null }, private val recapGone: () -> Unit = {},
) : RoomPlayActions {
    private val session get() = exit.session
    private var roster: RoomLobby? = null
    private var controls: RoomControls? = null
    private var offered: RoomPair.State? = null
    private var host: Seat? = null
    private var serial = 0L
    private var retry = false
    private var continuing = false
    // A link that drops under a paused film changes nothing on screen and is as a rule back in two seconds: it is only
    // said once it has been out LINK_QUIET_MS, or a key the room cannot take asks for it ([speak]). Until then the screen
    // is what it was ([holding]). Under a film that was playing it is said at once: it is why the film stopped.
    private var quietUntil = 0L
    private var paused = false // the room's film, whoever paused it: someone who has left since gets no "Paused by" line
    private val quiet = Handler(Looper.getMainLooper()) // the session's own timers go with each try to reconnect
    private val due = Runnable { render() }
    private companion object { const val LINK_QUIET_MS = 4000L }
    val holding get() = quietUntil != 0L
    private val active get() = RoomPlayUi.actions === this

    fun attach() {
        RoomPlayUi.actions = this
        exit.changed = { render() }
        render()
    }

    fun detach() {
        if (!active) return
        holdUntil(0)
        session.social.safeAreas(false, false, false) // no hold left on: the layer's own call comes after this, inactive
        exit.changed = null
        RoomPlayUi.actions = null
        RoomPlayUi.show(null)
    }

    fun closed(reason: String) {
        if (continuing) return
        if (screen.isFinishing || reason == "left" || reason == "removed" || exit.state.layer != RoomExit.Layer.CLOSED) detach()
        else render()
    }

    fun playback(value: RoomControls?) {
        if (value?.hostOnly == true) return say(NoticeKind.ONLY_HOST)
        controls = value
        render()
    }

    fun failed(value: Boolean) {
        retry = value
        render()
    }

    fun say(kind: NoticeKind) {
        if (active) RoomPlayUi.state?.let { RoomPlayUi.show(it.copy(notice = RoomNotice(++serial, kind))) }
    }

    private fun holdUntil(until: Long) {
        quiet.removeCallbacks(due)
        quietUntil = until
        if (until != 0L) quiet.postAtTime(due, until)
    }

    /** A press the room cannot take while its lost link is not yet said (Play, End for Everyone): it is said now. */
    fun speak() {
        if (!holding) return
        quietUntil = SystemClock.uptimeMillis()
        render()
    }

    fun render() {
        if (!active || continuing) return
        val previous = RoomPlayUi.state
        val state = exit.state
        val closed = state.layer == RoomExit.Layer.CLOSED
        if (closed || state.layer == RoomExit.Layer.RECONNECT) {
            if (!closed && previous?.link == null && paused) {
                val now = SystemClock.uptimeMillis()
                if (!holding) holdUntil(now + LINK_QUIET_MS)
                if (now < quietUntil) return
            }
            holdUntil(0)
            offered = null
            roster = null
            controls = null
            val failed = state.failed
            RoomPlayUi.show(previous?.copy(
                viewers = if (closed) previous.viewers else previous.viewers.map {
                    if (it.seat.you) it.copy(presence = Presence.RECONNECTING) else it
                },
                link = if (!closed) Link.LOST else if (failed) Link.FAILED else null, closed = closed && !failed,
                notice = null, hold = null, pausedBy = null, hostAway = null, pairing = null, phonePaired = false,
                chat = emptyList(), reactions = emptyList(), retry = false, canContinueAlone = state.canContinueAlone))
            return
        }
        holdUntil(0)
        val lobby = session.lobby ?: return
        val snapshot = session.snapshot ?: return
        if (!lobby.inProgress || lobby !== state.lobby) return
        val social = session.social
        val c = controls?.takeIf { it.rev == lobby.rev && it.term == lobby.term }
        val viewers = lobby.seats.map { row ->
            val presence = when {
                row.phase == "reconnecting" -> Presence.RECONNECTING
                !row.included -> Presence.WAITING
                row.phase == "buffering" || c?.waitingFor?.member == row.member -> Presence.BUFFERING
                !row.ready || row.phase != "watching" || row.you && c?.catching == true -> Presence.CATCHING_UP
                else -> Presence.WATCHING
            }
            val seat = Seat(row.member.toString(), row.name, seatColor(row.member),
                if (row.ready) SeatStatus.READY else SeatStatus.CHECKING, row.host, row.you)
            Viewer(seat, presence)
        }
        fun seat(member: Long?) = viewers.firstOrNull { it.seat.id == member.toString() }?.seat
        val current = viewers.firstOrNull { it.seat.host }?.seat
        val prior = seat(state.previousHost)
        val away = if (current == null && state.hostSeconds > 0)
            (prior ?: host)?.let { HostAway(it, prior == null, state.hostSeconds) } else null
        val timeline = snapshot.state
        val actor = seat(timeline.getLong("actor"))
        val media = timeline.getLong("media")
        val cause = timeline.getString("cause")
        val moved = roster != null && roster?.rev != lobby.rev
        val notice = when {
            previous?.link != null -> RoomNotice(++serial, NoticeKind.BACK_IN_ROOM)
            current != null && host != null && host?.id != current.id -> RoomNotice(++serial, NoticeKind.NEW_HOST, current)
            current != null && previous?.hostAway != null -> RoomNotice(++serial, NoticeKind.HOST_BACK, current)
            moved && cause in listOf("seek", "skip") -> RoomNotice(++serial, NoticeKind.MOVED, actor, media)
            moved && cause == "play" -> RoomNotice(++serial, NoticeKind.PLAYING, actor)
            else -> previous?.notice
        }
        if (current != null) host = current
        paused = lobby.mode == "paused"
        val pause = if (paused) (seat(c?.pausedBy?.member) ?: actor)?.let { Pause(it, media) } else null
        val hold = when {
            c?.waitingFor != null -> seat(c.waitingFor.member)?.let { Hold(it, c.waitSeconds) }
            pause != null -> previous?.hold?.copy(paused = true)
            else -> null
        }
        val pair = session.pair.state
        offered = pair
        val pairing = when (pair.page) {
            RoomPair.Page.SCAN -> Pairing(PairStep.SCAN, link = pair.link!!)
            RoomPair.Page.CHECK, RoomPair.Page.WAITING -> Pairing(PairStep.CHECK, number = pair.comparison!!)
            RoomPair.Page.EXPIRED -> Pairing(PairStep.EXPIRED)
            else -> null
        }
        roster = lobby
        val chat = social.lines.mapNotNull { line ->
            seat(line.member)?.takeUnless { it.you }?.let { ChatLine(line.seq, it, line.value) }
        }
        val reactions = social.reactions.mapNotNull { echo ->
            seat(echo.member)?.let { Reaction(echo.seq, it, echo.value.ordinal) }
        }
        RoomPlayUi.show(RoomPlay(viewers, pause, notice, hold, chat, reactions, social.chatHidden, social.reactionsHidden,
            pair.paired, viewers.mapNotNull { it.seat.id.takeIf { id -> social.isMuted(id.toLong()) } }.toSet(),
            pairing, away, retry = retry, canContinueAlone = exit.canPlayAlone,
            localCatchUpOnly = cause == "continue" || lobby.mode == "hold" && cause != "buffer", code = session.invitation.orEmpty(),
            recap = recap()))
    }

    /** [hold]: The Story So Far holds the chat ([RoomSocial.safeAreas]). */
    @JvmOverloads fun safe(chat: Boolean, reactions: Boolean, hold: Boolean = false) {
        if (active) session.social.safeAreas(chat, reactions, hold)
    }

    /** [host]: what a guest's film started in ([RoomAdapter.hostLanguages]). One this copy has, as the player counts it, is what plays, so nothing is missing. */
    fun checkTracks(tracks: Tracks, host: RoomLanguages?) {
        fun missing(type: Int, wanted: String): Boolean {
            val groups = tracks.groups.filter { it.type == type }
            return groups.isNotEmpty() && groups.none { group -> (0 until group.length).any { i ->
                val language = group.getTrackFormat(i).language
                language == null || language == "und" || Languages.base(language) == Languages.base(wanted)
            } }
        }
        if (missing(C.TRACK_TYPE_AUDIO, Settings.preferredAudio(screen, screen.intent.getStringExtra("id"))) &&
                (host == null || !tracks.has(C.TRACK_TYPE_AUDIO, host.audio)) ||
            Settings.subtitles(screen) && missing(C.TRACK_TYPE_TEXT, Settings.subtitleLanguage(screen)) &&
                (host == null || host.subs.isNotEmpty() && !tracks.has(C.TRACK_TYPE_TEXT, host.subs, full = !host.foreign))) say(NoticeKind.TRACK_MISSING)
    }

    fun question() { if (active) exit.askLeave() }
    fun stay() { if (active && exit.asking) exit.back() }
    fun retry() { if (active && retry) retryFile() }
    override fun continueWithout() { controls?.let { session.playback?.continueEarly(it) } }
    override fun react(emoji: Int) {
        val choice = RoomReaction.entries.getOrNull(emoji) ?: return
        session.social.react(roster ?: return, choice)
    }
    override fun hideChat(hide: Boolean) = session.social.hide(chat = hide)
    override fun hideReactions(hide: Boolean) = session.social.hide(reactions = hide)
    override fun pairPhone() = session.pair.offer()
    override fun pairYes() { offered?.let(session.pair::approve) }
    override fun pairCancel() { session.pair.back() }
    override fun disconnectPhone() {
        if (offered !== session.pair.state || offered?.paired != true) return
        session.pair.askDisconnect()
        session.pair.disconnect(session.pair.state)
    }
    override fun mute(seat: Seat, on: Boolean) { session.social.mute(seat.id.toLongOrNull() ?: return, on) }
    override fun remove(seat: Seat) {
        val shown = roster?.takeIf { it === session.lobby && it.you.host } ?: return
        val target = shown.seats.firstOrNull { !it.you && it.member.toString() == seat.id } ?: return
        session.removeOnce("term" to shown.term, "member" to target.member)
    }
    override fun leave() {
        exit.exit()
        detach()
    }
    override fun continueAlone() {
        if (!active || !exit.canPlayAlone) return
        if (exit.state.layer == RoomExit.Layer.BASE) exit.askLeave()
        if (!exit.state.canContinueAlone) return
        continuing = true
        exit.continueAlone(exit.state)
        val solo = RoomPlay(emptyList(), notice = RoomNotice(++serial, NoticeKind.ALONE))
        RoomPlayUi.show(solo)
        screen.window.decorView.postDelayed({ if (RoomPlayUi.state === solo) detach() }, NOTICE_MS)
    }
    override fun recapClosed() = recapGone()
    override fun endRoom() {
        if (exit.state.layer == RoomExit.Layer.BASE) exit.askLeave() // asked while the link was out, which is back
        exit.confirmEnd(exit.state)
        speak()
    }
}
