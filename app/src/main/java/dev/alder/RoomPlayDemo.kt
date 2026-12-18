package dev.alder

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player

/**
 * LOOK-ONLY DEMO of the movie's room screens, like slice 2's lobby demo: before the room server is online, the movie the lobby
 * demo's countdown opens in an experimental build plays as if three friends were watching too, so the faces, notices, wait alert, chat, reactions and
 * People can be walked through with the remote. Nothing here talks to a network. The movie is never moved, but a buffering friend
 * really holds it as in a real room: it pauses (the player's playWhenReady, as RoomPlayback's Deck.play does for a hold) as
 * the wait begins, published first so the player knows the pause is the room's, and plays on from the same place when the wait
 * ends (countdown 0 or Continue Without), unless you paused or played it yourself meanwhile, or left.
 *
 * It is on only while slice 2's lobby demo is (RoomDemo.install: the versionName contains "demo", which a release build never
 * has) and no real room session has set [RoomPlayUi.actions]; the player checks that before touching this object. Only the
 * player the lobby demo opened is in the room: its launch carries a one-shot token (the `demoRoom` extra, [opening]) that no
 * title page, Continue Watching, Next Episode or resume intent has, so every other Play is an ordinary movie with nothing of
 * the room (owner, 2026-12-17). A player that hands the room's movie to a new one (no preferred source or a failed source to
 * the Sources list, Switch to 1080p) hands the room over too ([handOff]); any other close ends it.
 *
 * TO REMOVE IT: delete this file and, with it,
 * - PlayerActivity: the `RoomPlayDemo.start` line in onCreate, the `RoomPlayDemo.stop` line in onDestroy, `demoRoomHere()`
 *   and its two uses (the room layer in onCreate, the dock in buildControls), `demoHandOff()` and its four calls (onFallback
 *   twice, the failed source's Sources list, lowerQuality);
 * - RoomDemo.kt (the lobby demo, which sets [lobbyHost], [onClosed] and [opening] and holds [demoAsGuest]) and its
 *   `installRoomDemo(this)` line in App.onCreate (Crashes.kt);
 * - Demo as Guest: the `demoGuest` row in SettingsActivity (the two lines after Join Room's), `"demoGuest"` in
 *   QuickSettings.OPTIONAL, and the strings `demo_guest` and `demo_guest_hint` in all 8 locales;
 * - the tests DemoCountdownPlaysTest, DemoGuestTest, DemoHoldPausesTest and DemoEscBackTest, and the cases that name
 *   RoomDemo, RoomPlayDemo or demoGuest in QuickSettingsTest, RoomPlayScenesTest, RoomScenesTest, RoomScenes4Test and
 *   RoomAdapterTest.
 * Nothing else refers to it.
 *
 * You are what you were in the lobby: the host of a room you made (Continue Without on the wait alert, Remove in People, End
 * for Everyone on Leave Room?, seek and skip as usual), a guest in one you joined by code (the timeline is the host's: seeking
 * says so). The host's
 * script repeats every 40 seconds: chat lines and reactions arrive, one friend buffers
 * and the 10-second wait alert's Continue Without fills. The first time round: "Your preferred track isn't available." at 12 s and
 * Reconnecting… at 30 s (back 5 s later), the second time Couldn't Reconnect 3 s after it (back at 39 s). Pair Phone shows the QR, then the number
 * after 4 s (Pair pairs), or Pairing Expired after 20 s. Exit leaves; Continue Alone leaves the room and plays on; End for
 * Everyone closes the player, and the lobby demo's room with it (no Movie Finished).
 *
 * A guest's loop is longer, 136 seconds, and shows each thing a guest can meet in turn ([guestScript] lists the times); the
 * host leaves near its end and you are the host from then on. With
 * Quick Settings › Demo as Guest On ([demoAsGuest]) the room's movie is always a guest's: a friend takes over when the host leaves, and the
 * new host ends the room at the end of the second time round (Room Closed).
 */
internal object RoomPlayDemo : RoomPlayActions {
    private val main = Handler(Looper.getMainLooper())
    private var run = 0 // a new movie (or leaving) makes every step still waiting stale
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

    /** The token of the one player launch that is the room's (the lobby demo's countdown, or a [handOff]): that launch's
     *  intent carries it as `demoRoom`, and no other intent does. */
    var opening: String? = null
    private var token: String? = null // the room's player's own, for a hand-off

    /** A movie opens in a demo build (the player asks only while slice 2's RoomDemo is on) on [screen], from [intent]: it is
     *  in the fake room only if that intent carries the token of the launch the lobby demo made ([opening], used up here), in
     *  the lobby's role ([lobbyHost]), or as a guest whatever the lobby said with Demo as Guest On. Any other movie, the same
     *  title from its title page included, plays as usual. */
    fun start(screen: Context, intent: Intent, player: Player? = null) {
        val mine = intent.getStringExtra("demoRoom")
        if (opening == null || opening != mine) return
        opening = null
        begin(screen, lobbyHost && !demoAsGuest(screen), player)
        if (owner === screen) token = mine
    }

    /** [screen] is the player the room is in. A second player made while the room is up (a hand-off's, before the first is
     *  gone) is not, and gets nothing of the room. */
    fun owns(screen: Context) = RoomPlayUi.actions === this && owner === screen

    /** [screen], the room's player, is closing to open the same movie in a new player (the Sources list, a lower quality): the
     *  launch it makes now (its own intent's extras, so the same token) is the room's again, and [stop] keeps the lobby as it
     *  is. Nothing to hand over once the room is left or closed. */
    fun handOff(screen: Context) {
        if (owns(screen) && token != null && RoomPlayUi.state?.let { it.viewers.isNotEmpty() && !it.closed } == true) opening = token
    }

    /** Set by the lobby demo when its countdown opens the player: you are what you were in the lobby ([lobbyHost]), and when it
     *  closes this runs once (true: the pretend host ended the room). */
    var onClosed: ((Boolean) -> Unit)? = null
    var lobbyHost = true
    private var always = false // Demo as Guest: never the host, whoever leaves
    private var ended = false // the pretend host ended the room

    private fun begin(context: Context, host: Boolean, player: Player?) {
        if (RoomPlayUi.actions != null && RoomPlayUi.actions !== this) return
        RoomPlayUi.actions = this
        owner = context; token = null
        release()
        this.player?.removeListener(touch)
        this.player = player?.also { it.addListener(touch) }
        run++
        always = !host && demoAsGuest(context); ended = false
        val me = (if (host) RoomUi.host else null) ?: Profiles.active(context)
        val lobby = RoomUi.state?.seats?.filter { !it.you }.orEmpty() // the lobby's people, as named and coloured there
        val names = listOf("Maya", "Sam", "Priya", "Jordan").filter { n -> !n.equals(me?.name, true) && lobby.none { it.name == n } }
        val you = Seat("me", me?.name ?: context.getString(R.string.lbx_you), me?.color ?: seatColor(0), SeatStatus.READY, host = host, you = true)
        val others = (0 until 3).map { i ->
            Seat("p$i", lobby.getOrNull(i)?.name ?: names[i - lobby.size], lobby.getOrNull(i)?.color ?: seatColor(i + 1L), SeatStatus.READY, host = !host && i == 0)
        }
        s = RoomPlay((if (host) listOf(you) + others else others.take(1) + you + others.drop(1)).map { Viewer(it) }, code = if (host) "5163" else "")
        round = 0
        publish()
        script()
    }

    /** The movie closed: the room goes with it, and the lobby hears, unless this player handed the room on ([handOff]). */
    fun stop(context: Context) {
        if (!owns(context)) return
        val handed = token != null && opening == token
        owner = null; token = null
        run++
        player?.removeListener(touch)
        player = null
        holding = false
        RoomPlayUi.show(null)
        if (!handed) onClosed?.also { onClosed = null }?.invoke(ended)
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
        if (!s.canSeek) return guestScript()
        after(15_000) { other(2)?.let { say(it, lines[2]) }; other(0)?.let { react(it, 5) } }
        after(20_000) { other(2)?.let { j -> presence(j, Presence.BUFFERING) } }
        after(23_000) { other(2)?.let { holdFor(it, 10) } }
        after(37_000) { other(0)?.let { say(it, lines[3]) } }
        if (round++ == 0) {
            after(12_000) { notice(NoticeKind.TRACK_MISSING, null) }
            after(30_000) { s = s.copy(link = Link.LOST); publish() }
            after(35_000) { s = s.copy(link = null); publish(); notice(NoticeKind.BACK_IN_ROOM, s.you?.seat) }
        } else if (round == 2) { // the second time round it gives up: Couldn't Reconnect, then back after all
            after(30_000) { s = s.copy(link = Link.LOST); publish() }
            after(33_000) { s = s.copy(link = Link.FAILED); publish() }
            after(39_000) { s = s.copy(link = null); publish(); notice(NoticeKind.BACK_IN_ROOM, s.you?.seat) }
        }
        after(40_000) { script() }
    }

    /**
     * A guest's loop, after [script]'s first chat lines and reactions (2 to 6 s). The host moves the movie at 10 s; chat and a
     * reaction at 15 s; the host pauses at 20 s (the movie really pauses, as for a wait) and plays at 26 s; a friend buffers at
     * 32 s and the room waits from 35 s (10 seconds, then they catch up); you buffer at 52 s and the room waits for you until
     * 58 s; "Your preferred track isn't available." at 64 s; Reconnecting… at 72 s, back at 77 s (the second time round Couldn't
     * Reconnect at 75 s, back at 81 s); the host reconnects at 84 s
     * and is back at 92 s; chat at 98 s; the host leaves at 104 s and the room counts 25 to a new host, at 129 s: you, or with
     * Demo as Guest On a friend. At 136 s it starts again (as the host's loop if you now host); with Demo as Guest On the second
     * time round ends in Room Closed instead.
     */
    private fun guestScript() {
        val last = round++ > 0 // only with Demo as Guest On: Off, you host after the first
        val was = s.host ?: return
        fun host() = s.host?.takeIf { it.id == was.id } // null once they are gone: their steps are skipped
        after(10_000) { notice(NoticeKind.MOVED, host(), 4_263_000) }
        after(15_000) { other(2)?.let { say(it, lines[2]) }; other(1)?.let { react(it, 5) } }
        after(20_000) { host()?.let { s = s.copy(pausedBy = Pause(it, player?.currentPosition ?: 4_263_000)); publish(); hold() } }
        after(26_000) { if (s.pausedBy != null) { s = s.copy(pausedBy = null); publish(); release(); notice(NoticeKind.PLAYING, host()) } }
        after(32_000) { other(2)?.let { presence(it, Presence.BUFFERING) } }
        after(35_000) { other(2)?.let { holdFor(it, 10) } }
        after(52_000) { s.you?.seat?.let { presence(it, Presence.BUFFERING); holdFor(it, 10) } }
        after(58_000) { s = s.copy(hold = null); publish(); release(); s.you?.seat?.let { presence(it, Presence.WATCHING) } }
        after(64_000) { notice(NoticeKind.TRACK_MISSING, null) }
        after(72_000) { s = s.copy(link = Link.LOST); publish() }
        if (last) after(75_000) { s = s.copy(link = Link.FAILED); publish() }
        after(if (last) 81_000 else 77_000) { s = s.copy(link = null); publish(); notice(NoticeKind.BACK_IN_ROOM, s.you?.seat) }
        after(84_000) { host()?.let { presence(it, Presence.RECONNECTING); awayFor(it, false, 30, 30) } }
        after(92_000) { host()?.let { s = s.copy(hostAway = null); presence(it, Presence.WATCHING); notice(NoticeKind.HOST_BACK, it) } }
        after(98_000) { other(1)?.let { say(it, lines[3]) } }
        after(104_000) { host()?.let { presence(it, Presence.RECONNECTING); awayFor(it, true, 25, 25) } }
        after(136_000) {
            if (!last) return@after script()
            run++; ended = true // Room Closed: the new host ended it, and nothing more happens in it
            s = s.copy(closed = true); publish()
            hold() // the film stops behind the card, as a closed room's does (its deck is silenced); Continue Alone plays it on
        }
    }

    /** The host is away: the count to a new host, one second at a time; at 0 you (the longest-joined guest) are the host, or
     *  with Demo as Guest On the first friend still here. */
    private fun awayFor(who: Seat, left: Boolean, seconds: Int, from: Int) {
        if (seconds < from && s.hostAway == null) return // they came back
        if (seconds > 0) { s = s.copy(hostAway = HostAway(who, left, seconds)); publish(); after(1_000) { awayFor(who, left, seconds - 1, from) }; return }
        val rest = s.viewers.filter { it.seat.id != who.id }
        val heir = (if (always) rest.firstOrNull { !it.seat.you } else null) ?: rest.firstOrNull { it.seat.you }
        s = s.copy(hostAway = null, viewers = rest.map { if (it === heir) it.copy(seat = it.seat.copy(host = true)) else it })
        publish()
        notice(NoticeKind.NEW_HOST, s.host)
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
