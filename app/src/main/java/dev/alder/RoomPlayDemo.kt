package dev.alder

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * LOOK-ONLY DEMO of the movie's room screens, like slice 2's lobby demo: before the room server is online, any movie opened in
 * an experimental build plays as if three friends were watching too, so the faces, notices, wait card, chat, reactions and
 * People can be walked through with the remote. Nothing here talks to a network, and the movie itself is never paused or moved.
 *
 * It is on only while slice 2's lobby demo is (RoomDemo.install: the versionName contains "demo", which a release build never
 * has) and no real room session has set [RoomPlayUi.actions]; the player checks that before touching this object. TO REMOVE IT: delete this file and the two `RoomPlayDemo` lines in PlayerActivity (onCreate and
 * onDestroy). Nothing else refers to it.
 *
 * Movies take turns: the first one you open you are the host (Continue Without on the wait card, Invite People and End Room in
 * People, seek and skip as usual); the next you are a guest (the timeline is the host's: seeking says so). In each, a script
 * repeats every 40 seconds: chat lines and reactions arrive, the host moves the movie (as a guest), one friend buffers and the
 * 10-second wait card counts down. Leave Room and End Room leave at once ("Watching on Your Own").
 */
internal object RoomPlayDemo : RoomPlayActions {
    private val main = Handler(Looper.getMainLooper())
    private var run = 0 // a new movie (or leaving) makes every step still waiting stale
    private var opens = 0
    private var serial = 0L
    private var ids = 0L
    private var s = RoomPlay(emptyList())

    private val lines = listOf("This part gets me every time", "the music!!", "ok who's getting snacks", "Wait, what did he just say?")

    private var owner: Context? = null

    /** A movie opens in a demo build (the player asks only while slice 2's RoomDemo is on): it opens in the fake room. */
    fun start(context: Context) = begin(context, opens++ % 2 == 0)

    fun begin(context: Context, host: Boolean) {
        if (RoomPlayUi.actions != null && RoomPlayUi.actions !== this) return
        RoomPlayUi.actions = this
        owner = context
        run++
        val me = Profiles.active(context)
        val names = listOf("Maya", "Sam", "Priya", "Jordan").filter { !it.equals(me?.name, true) }
        val you = Seat("me", me?.name ?: context.getString(R.string.lbx_you), me?.color ?: seatColor(0), SeatStatus.READY, host = host, you = true)
        val others = (0 until 3).map { Seat("p$it", names[it], seatColor(it + 1L), SeatStatus.READY, host = !host && it == 0) }
        s = RoomPlay((if (host) listOf(you) + others else others.take(1) + you + others.drop(1)).map { Viewer(it) })
        publish()
        script()
    }

    /** The movie closed: the room goes with it. */
    fun stop(context: Context) {
        if (RoomPlayUi.actions !== this || owner !== context) return
        owner = null
        run++
        RoomPlayUi.show(null)
    }

    private fun after(ms: Long, step: () -> Unit) {
        val mine = run
        main.postDelayed({ if (mine == run) step() }, ms)
    }

    private fun publish() = RoomPlayUi.show(s)

    private fun other(n: Int) = s.viewers.map { it.seat }.filter { !it.you }[n]

    private fun notice(kind: NoticeKind, who: Seat?, atMs: Long? = null) { s = s.copy(notice = RoomNotice(++serial, kind, who, atMs)); publish() }

    private fun say(who: Seat, text: String) { s = s.copy(chat = (s.chat + ChatLine(++ids, who, text)).takeLast(CHAT_SHOWN)); publish() }

    private fun react(who: Seat, emoji: Int) { s = s.copy(reactions = (s.reactions + Reaction(++ids, who, emoji)).takeLast(3)); publish() }

    private fun presence(who: Seat, p: Presence) { s = s.copy(viewers = s.viewers.map { if (it.seat.id == who.id) it.copy(presence = p) else it }); publish() }

    private fun script() {
        after(2_000) { say(other(0), lines[0]) }
        after(4_000) { react(other(1), 2) }
        after(5_000) { say(other(1), lines[1]) }
        after(6_000) { react(other(2), 1) }
        if (!s.canSeek) after(10_000) { notice(NoticeKind.MOVED, s.host, 4_263_000) }
        after(15_000) { say(other(2), lines[2]); react(other(0), 5) }
        after(20_000) { val j = other(2); presence(j, Presence.BUFFERING); notice(NoticeKind.BUFFERING, j) }
        after(23_000) { holdFor(other(2), 10) }
        after(37_000) { say(other(0), lines[3]) }
        after(40_000) { script() }
    }

    /** The wait card for [who], one second at a time; at 0 the room goes on without them and they catch up. */
    private fun holdFor(who: Seat, seconds: Int) {
        if (seconds < 0 || (seconds < 10 && s.hold == null)) return // Continue Without ended it
        if (seconds == 0) { s = s.copy(hold = null); publish(); catchUp(who); return }
        s = s.copy(hold = Hold(who, seconds)); publish()
        after(1_000) { holdFor(who, seconds - 1) }
    }

    private fun catchUp(who: Seat) {
        presence(who, Presence.CATCHING_UP)
        notice(NoticeKind.CATCHING_UP, who, 4_263_000)
        after(3_000) { presence(who, Presence.WATCHING) }
    }

    override fun continueWithout() { val h = s.hold ?: return; s = s.copy(hold = null); publish(); after(2_000) { catchUp(h.who) } }
    override fun react(emoji: Int) { s.you?.let { react(it.seat, emoji) } }
    override fun hideChat(hide: Boolean) { s = s.copy(hideChat = hide); publish() }
    override fun hideReactions(hide: Boolean) { s = s.copy(hideReactions = hide); publish() }
    override fun pairPhone() { s = s.copy(phonePaired = true); publish() }
    override fun disconnectPhone() { s = s.copy(phonePaired = false); publish() }
    override fun openPerson(seat: Seat) {} // the person menu is slice 2's
    override fun invitePeople() {}
    override fun askLeave() = leave()
    override fun askEnd() = leave()

    private fun leave() {
        run++
        s = RoomPlay(emptyList(), notice = RoomNotice(++serial, NoticeKind.ALONE))
        publish()
        after(NOTICE_MS) { RoomPlayUi.show(null) }
    }
}
