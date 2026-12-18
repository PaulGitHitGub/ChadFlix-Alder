package dev.alder

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player

/**
 * LOOK-ONLY DEMO of the movie's room screens, like slice 2's lobby demo: before the room server is online, any movie opened in
 * an experimental build plays as if three friends were watching too, so the faces, notices, wait alert, chat, reactions and
 * People can be walked through with the remote. Nothing here talks to a network. The movie is never moved, but a buffering friend
 * really holds it as in a real room: it pauses (the player's playWhenReady, as RoomPlayback's Deck.play does for a hold) as
 * the wait begins, published first so the player knows the pause is the room's, and plays on from the same place when the wait
 * ends (countdown 0 or Continue Without), unless you paused or played it yourself meanwhile, or left.
 *
 * It is on only while slice 2's lobby demo is (RoomDemo.install: the versionName contains "demo", which a release build never
 * has) and no real room session has set [RoomPlayUi.actions]; the player checks that before touching this object. TO REMOVE IT: delete this file and the two `RoomPlayDemo` lines in PlayerActivity (onCreate and
 * onDestroy). Nothing else refers to it.
 *
 * Movies take turns: the first one you open you are the host (Continue Without on the wait alert, Remove in People, End for
 * Everyone on Leave Room?, seek and skip as usual); the next you are a guest (the timeline is the host's: seeking says so). In each, a
 * script repeats every 40 seconds: chat lines and reactions arrive, the host moves the movie (as a guest), one friend buffers
 * and the 10-second wait alert's Continue Without fills (a guest's alert has no button). The first time round, as host: "Your preferred track isn't available." at 12 s and
 * Reconnecting… at 30 s (back 5 s later), the second time Couldn't Reconnect 3 s after it (back at 39 s); as a guest: the host
 * reconnects at 26 s and is back 8 s later; the second time round the host leaves and you are the host after 12 seconds (the room counts 30). Pair Phone shows the QR, then the number
 * after 4 s (Pair pairs), or Pairing Expired after 20 s. Exit leaves; Continue Alone leaves the room and plays on; End for
 * Everyone closes the player, and the lobby demo's room with it (no Movie Finished).
 */
internal object RoomPlayDemo : RoomPlayActions {
    private val main = Handler(Looper.getMainLooper())
    private var run = 0 // a new movie (or leaving) makes every step still waiting stale
    private var opens = 0
    private var serial = 0L
    private var ids = 0L
    private var s = RoomPlay(emptyList())
    private var round = 0
    private var pairRun = 0
    private var player: Player? = null
    private var holding = false // the demo paused the movie for a buffering friend and has not resumed it
    private var own = false // the demo itself is changing playWhenReady
    private var touched = false // the viewer paused or played meanwhile: their choice stands
    private val touch = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { if (!own && holding) touched = true }
    }

    private fun setPlay(value: Boolean) { val p = player ?: return; own = true; p.playWhenReady = value; own = false }

    /** The wait begins: the movie pauses where it is, as a real hold pauses it. */
    private fun hold() {
        val p = player ?: return
        if (holding || !p.playWhenReady) return
        holding = true; touched = false
        setPlay(false)
    }

    /** The wait is over: the movie plays on from the same place, unless the viewer changed it. */
    private fun release() {
        if (!holding) return
        holding = false
        if (!touched && player?.playWhenReady == false) setPlay(true)
    }

    private val lines = listOf("This part gets me every time", "the music!!", "ok who's getting snacks", "Wait, what did he just say?")

    private var owner: Context? = null

    /** A movie opens in a demo build (the player asks only while slice 2's RoomDemo is on): it opens in the fake room. */
    fun start(context: Context, player: Player? = null) = begin(context, if (onClosed != null) true else opens++ % 2 == 0, player)

    /** Set by the lobby demo when its countdown opens the player: you host that movie, and when it closes this runs once. */
    var onClosed: (() -> Unit)? = null

    @JvmOverloads
    fun begin(context: Context, host: Boolean, player: Player? = null) {
        if (RoomPlayUi.actions != null && RoomPlayUi.actions !== this) return
        RoomPlayUi.actions = this
        owner = context
        release()
        this.player?.removeListener(touch)
        this.player = player?.also { it.addListener(touch) }
        run++
        val me = (if (host) RoomUi.host else null) ?: Profiles.active(context)
        val names = listOf("Maya", "Sam", "Priya", "Jordan").filter { !it.equals(me?.name, true) }
        val you = Seat("me", me?.name ?: context.getString(R.string.lbx_you), me?.color ?: seatColor(0), SeatStatus.READY, host = host, you = true)
        val others = (0 until 3).map { Seat("p$it", names[it], seatColor(it + 1L), SeatStatus.READY, host = !host && it == 0) }
        s = RoomPlay((if (host) listOf(you) + others else others.take(1) + you + others.drop(1)).map { Viewer(it) }, code = if (host) "5163" else "")
        round = 0
        publish()
        script()
    }

    /** The movie closed: the room goes with it. */
    fun stop(context: Context) {
        if (RoomPlayUi.actions !== this || owner !== context) return
        owner = null
        run++
        player?.removeListener(touch)
        player = null
        holding = false
        RoomPlayUi.show(null)
        onClosed?.also { onClosed = null }?.invoke()
    }

    private fun after(ms: Long, step: () -> Unit) {
        val mine = run
        main.postDelayed({ if (mine == run) step() }, ms)
    }

    private fun publish() = RoomPlayUi.show(s)

    /** The [n]th friend (the last one if fewer are left after a Remove); null when nobody else is left, and the step is skipped. */
    private fun other(n: Int): Seat? = s.viewers.map { it.seat }.filter { !it.you }.let { it.getOrNull(minOf(n, it.lastIndex)) }

    private fun notice(kind: NoticeKind, who: Seat?, atMs: Long? = null) { s = s.copy(notice = RoomNotice(++serial, kind, who, atMs)); publish() }

    private fun say(who: Seat, text: String) { if (who.id in s.muted) return; s = s.copy(chat = (s.chat + ChatLine(++ids, who, text)).takeLast(DEMO_CHAT_KEPT)); publish() }

    private fun react(who: Seat, emoji: Int) { if (who.id in s.muted) return; s = s.copy(reactions = (s.reactions + Reaction(++ids, who, emoji)).takeLast(3)); publish() }

    private fun presence(who: Seat, p: Presence) { s = s.copy(viewers = s.viewers.map { if (it.seat.id == who.id) it.copy(presence = p) else it }); publish() }

    private fun script() {
        after(2_000) { other(0)?.let { say(it, lines[0]) } }
        after(4_000) { other(1)?.let { react(it, 2) } }
        after(5_000) { other(1)?.let { say(it, lines[1]) } }
        after(6_000) { other(2)?.let { react(it, 1) } }
        if (!s.canSeek) after(10_000) { notice(NoticeKind.MOVED, s.host, 4_263_000) }
        after(15_000) { other(2)?.let { say(it, lines[2]) }; other(0)?.let { react(it, 5) } }
        after(20_000) { other(2)?.let { j -> presence(j, Presence.BUFFERING) } }
        after(23_000) { other(2)?.let { holdFor(it, 10) } }
        after(37_000) { other(0)?.let { say(it, lines[3]) } }
        val first = round++ == 0
        if (s.canSeek && first) {
            after(12_000) { notice(NoticeKind.TRACK_MISSING, null) }
            after(30_000) { s = s.copy(link = Link.LOST); publish() }
            after(35_000) { s = s.copy(link = null); publish(); notice(NoticeKind.BACK_IN_ROOM, s.you?.seat) }
        } else if (s.canSeek && round == 2) { // the second time round it gives up: Couldn't Reconnect, then back after all
            after(30_000) { s = s.copy(link = Link.LOST); publish() }
            after(33_000) { s = s.copy(link = Link.FAILED); publish() }
            after(39_000) { s = s.copy(link = null); publish(); notice(NoticeKind.BACK_IN_ROOM, s.you?.seat) }
        } else if (!s.canSeek) {
            val host = s.host
            if (host != null) after(26_000) { presence(host, Presence.RECONNECTING); val from = if (first) 30 else 12; awayFor(host, !first, from, from) }
            if (host != null && first) after(34_000) { s = s.copy(hostAway = null); presence(host, Presence.WATCHING); notice(NoticeKind.HOST_BACK, host) }
        }
        after(40_000) { script() }
    }

    /** The host is away: the count to a new host, one second at a time; at 0 you (the longest-joined guest) are the host. */
    private fun awayFor(who: Seat, left: Boolean, seconds: Int, from: Int) {
        if (seconds < from && s.hostAway == null) return // they came back
        if (seconds > 0) { s = s.copy(hostAway = HostAway(who, left, seconds)); publish(); after(1_000) { awayFor(who, left, seconds - 1, from) }; return }
        s = s.copy(hostAway = null, viewers = s.viewers.filter { it.seat.id != who.id }
            .map { if (it.seat.you) it.copy(seat = it.seat.copy(host = true)) else it })
        publish()
        notice(NoticeKind.NEW_HOST, s.you?.seat)
    }

    /** The wait for [who], one second at a time; at 0 the room goes on without them and they catch up. */
    private fun holdFor(who: Seat, seconds: Int) {
        if (seconds < 0 || (seconds < 10 && s.hold == null)) return // Continue Without ended it
        if (seconds == 0) { s = s.copy(hold = null); publish(); release(); catchUp(who); return }
        s = s.copy(hold = Hold(who, seconds)); publish()
        if (seconds == 10) hold() // after the wait is published: the player then knows the pause is the room's
        after(1_000) { holdFor(who, seconds - 1) }
    }

    private fun catchUp(who: Seat) {
        presence(who, Presence.CATCHING_UP)
        notice(NoticeKind.CATCHING_UP, who, 4_263_000)
        after(3_000) { presence(who, Presence.WATCHING) }
    }

    override fun continueWithout() { val h = s.hold ?: return; s = s.copy(hold = null); publish(); release(); after(2_000) { catchUp(h.who) } }
    override fun react(emoji: Int) { s.you?.let { react(it.seat, emoji) } }
    override fun hideChat(hide: Boolean) { s = s.copy(hideChat = hide); publish() }
    override fun hideReactions(hide: Boolean) { s = s.copy(hideReactions = hide); publish() }
    override fun pairPhone() {
        val mine = ++pairRun
        fun step(p: Pairing?) { if (mine == pairRun) { s = s.copy(pairing = p); publish() } }
        step(Pairing(PairStep.SCAN, "chadflix-demo-pairing-0000-0000-0000-0000-0000-0000"))
        after(4_000) { step(Pairing(PairStep.CHECK, number = "4827")) }
        after(20_000) { if (s.pairing != null) step(Pairing(PairStep.EXPIRED)) }
    }
    override fun pairYes() { pairRun++; s = s.copy(pairing = null, phonePaired = true); publish() }
    override fun pairCancel() { pairRun++; s = s.copy(pairing = null); publish() }
    override fun disconnectPhone() { s = s.copy(phonePaired = false); publish() }
    override fun mute(seat: Seat, on: Boolean) { s = s.copy(muted = if (on) s.muted + seat.id else s.muted - seat.id); publish() }
    override fun remove(seat: Seat) { s = s.copy(viewers = s.viewers.filter { it.seat.id != seat.id }); publish() }
    override fun leave() { run++; pairRun++; holding = false; RoomPlayUi.show(null) } // Exit: the movie stays paused
    override fun continueAlone() = alone()
    /** End for Everyone: the room is over, so the player closes as a real host's does, and the lobby demo's room goes too. */
    override fun endRoom() {
        val screen = owner as? android.app.Activity
        if (onClosed != null) { onClosed = null; RoomUi.actions?.endRoom() }
        player?.pause() // silent at once, as Exit is
        screen?.finish() // first: the room going must not lay out the solo player for a frame
        leave()
    }

    private fun alone() {
        run++; pairRun++
        release()
        s = RoomPlay(emptyList(), notice = RoomNotice(++serial, NoticeKind.ALONE))
        publish()
        after(NOTICE_MS) { RoomPlayUi.show(null) }
    }
}
