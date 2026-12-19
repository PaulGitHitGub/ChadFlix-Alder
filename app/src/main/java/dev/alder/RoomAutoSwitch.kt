package dev.alder

import android.content.Context
import android.os.Handler

/**
 * Level 5, the host's TV in the lobby. When a guest says it can't play the room's cut, this TV reads its own copies once for
 * the movie (as a guest's check does), waits [BATCH_MS] after the last report so TVs joining together cause one switch, and
 * switches to the cut most of the room can watch ([RoomAutoPick]) the way Choose Another Source does: SET_TITLE, Source
 * Changed, the guests check again and press Ready again. Never while the host is choosing by hand, a copy or a start is on
 * its way, or once the host chose a copy of this movie itself: its choice wins (the next movie starts over).
 */
internal class RoomAutoSwitch(
    private val app: Context,
    private val prepare: (RoomMovie, Stream?, RoomSession?, RoomSession.Snapshot?, PlayerActivity?, (RoomMovie) -> Unit, (RoomFile?) -> Unit) -> Cancellable,
    /** The adapter's SET_TITLE for a prepared copy (it closes the copy when the lobby has moved on). */
    private val send: (Stream, RoomFile) -> Unit,
    /** The host is choosing by hand, a copy is on its way, or a start is pending. */
    private val busy: () -> Boolean
) {
    companion object { const val BATCH_MS = 5000L }

    private class Work : Cancellable {
        @Volatile var stopped = false
        var inner: Cancellable? = null
        override fun cancel() { stopped = true; inner?.cancel() }
    }

    private val main = Handler(app.mainLooper)
    private var movie: String? = null // whose copies [copies] are
    private var copies: List<RoomIdentity.Copy>? = null
    private var reading: Work? = null
    private var job: Work? = null
    private var manual: String? = null
    private var heard = 0
    private var ticket = 0
    private var due = false
    /** The host's best row of the cut best for everyone, for one tag on Choose Another Source; null keeps Best Match. */
    var best: String? = null
        private set

    /** The host chose a copy of [id] by hand: it stays this movie's copy. */
    fun manual(id: String) {
        manual = id
        job?.cancel()
        job = null
    }

    fun reset() {
        reading?.cancel()
        job?.cancel()
        reading = null
        job = null
        movie = null
        copies = null
        manual = null
        heard = 0
        due = false
        best = null
    }

    /** Every room update on the host's adapter. */
    fun changed(room: RoomSession, lobby: RoomLobby, view: RoomSession.Snapshot, title: RoomMovie) {
        if (movie != null && movie != title.id) reset()
        if (!view.isHost || lobby.mode != "lobby" || manual == title.id) return
        if (room.heardCount == heard) {
            if (due && copies != null && !busy()) decide(room, title)
            return
        }
        heard = room.heardCount
        val current = timing(view)
        // Only a guest missing the room's cut is worth reading this TV's copies for.
        if (lobby.seats.none { !it.host && room.heard[it.member]?.none { cut -> cut.timing.matches(current) } == true }) return
        if (copies == null && reading == null) read(room, title)
        val ask = ++ticket
        room.later(BATCH_MS) { if (ask == ticket) decide(room, title) }
    }

    private fun timing(view: RoomSession.Snapshot) = RoomTiming(view.title.getLong("duration"), view.title.getInt("fpsMilli"))

    private fun read(room: RoomSession, title: RoomMovie) {
        val work = Work()
        val id = title.id
        movie = id
        reading = work
        val expected = title.facts.maxOfOrNull { HomeStyle.runtimeMs(it) } ?: 0L
        fun done(read: List<RoomIdentity.Copy>) {
            if (reading !== work) return
            reading = null
            copies = read
            if (due) decide(room, title)
        }
        work.inner = StreamsResolver.resolve(app, "movie", id, id, Profiles.active(app)?.authKey, onPreferredReady = {}, onReady = {},
            onFallback = { done(emptyList()) }, onRanked = { rows, _ ->
                Screen.pool.execute {
                    val read = runCatching { RoomIdentity.inventory(id, rows, expected, emptyList()) { work.stopped } }.getOrDefault(emptyList())
                    main.post { done(read) }
                }
            })
    }

    private fun decide(room: RoomSession, title: RoomMovie) {
        val view = room.snapshot ?: return
        val lobby = room.lobby ?: return
        if (!view.isHost || lobby.mode != "lobby" || manual == title.id || job != null || view.title.getString("movie") != title.id) return
        val mine = copies
        if (mine == null || busy()) { due = true; return }
        due = false
        val current = timing(view)
        val guests = lobby.seats.filter { !it.host }.associate { it.member to room.heard[it.member] }
        val holding = lobby.seats.filter { !it.host && (it.ready || it.phase == "fileReady") }.map { it.member }.toSet()
        val target = RoomAutoPick.choose(current, RoomIdentity.cuts(mine), guests, holding)
        val cut = mine.filter { it.timing.matches(target ?: current) }
        best = cut.firstOrNull()?.row?.url
        if (target == null || cut.isEmpty()) return
        val g = view.g
        val work = Work()
        job = work
        Screen.pool.execute {
            // The best copy of the cut this TV's own line carries, as a guest's.
            val copy = runCatching { RoomSpeed.choose(cut.first(), { cut }) { RoomSpeed.test(it, { work.stopped }) } }.getOrDefault(cut.first())
            main.post {
                if (job !== work) return@post
                best = copy.row.url
                work.inner = prepare(title, copy.row, null, null, null, {}) { result ->
                    if (job !== work) {
                        result?.close()
                        return@prepare
                    }
                    job = null
                    val now = room.snapshot
                    if (result == null) return@prepare
                    if (now?.g != g || !now.isHost || room.lobby?.mode != "lobby" || busy() || manual == title.id ||
                        !result.timing.matches(target)) result.close()
                    else send(copy.row, result)
                }
            }
        }
    }
}
