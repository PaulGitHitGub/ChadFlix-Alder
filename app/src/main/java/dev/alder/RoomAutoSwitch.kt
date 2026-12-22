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
    companion object {
        const val BATCH_MS = 5000L
        /** How long a guest whose check is still running holds the switch (it may have the room's cut), from the first guest in the
         *  room without that cut, who waits [RoomSession.SWITCH_WAIT] in all: a later report doesn't start it again. */
        const val HOLD_MS = 15000L

        /** A guest that is still finding or opening its copy and has not said the room's cut is missing. */
        fun checking(current: RoomTiming, lobby: RoomLobby, heard: Map<Long, List<RoomAutoPick.Cut>>) = lobby.seats.any {
            !it.host && it.phase in listOf("joined", "checking", "loading") && heard[it.member]?.none { cut -> cut.timing.matches(current) } != true
        }

        /** The cut to switch to now, from the room as it stands ([RoomAutoPick.choose]): asked when deciding, and again
         *  just before SET_TITLE, since a guest can have become ready on the room's cut in between. */
        fun target(current: RoomTiming, mine: List<RoomIdentity.Copy>, lobby: RoomLobby, heard: Map<Long, List<RoomAutoPick.Cut>>) =
            RoomAutoPick.choose(current, RoomIdentity.cuts(mine), lobby.seats.filter { !it.host }.associate { it.member to heard[it.member] },
                lobby.seats.filter { !it.host && (it.ready || it.phase == "fileReady") }.map { it.member }.toSet())
    }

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
    private var heardAt = 0L
    private var since = 0L // when a guest now in the room was first without the room's cut; 0 when none is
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
        since = 0
        due = false
        best = null
    }

    /** Every room update on the host's adapter. A decision put off (busy, copies still being read, a timer lost with the
     *  link) is taken on the next update once the batch time is up. */
    fun changed(room: RoomSession, lobby: RoomLobby, view: RoomSession.Snapshot, title: RoomMovie) {
        if (movie != null && movie != title.id) reset()
        if (lobby.mode == "finished") manual = null // the host's own choice held for that film; a rewatch starts over
        if (!view.isHost || lobby.mode != "lobby" || manual == title.id) return
        val current = timing(view)
        val missing = lobby.seats.any { !it.host && room.heard[it.member]?.none { cut -> cut.timing.matches(current) } == true }
        if (!missing) since = 0 else if (since == 0L) since = room.loop.now()
        if (room.heardCount == heard) {
            if (due && copies != null && !busy() && room.loop.now() >= heardAt + BATCH_MS) decide(room, title)
            return
        }
        heard = room.heardCount
        heardAt = room.loop.now()
        if (!missing) return // only a guest missing the room's cut is worth reading this TV's copies for
        if (copies == null && reading == null) read(room, title)
        due = true
        val ask = ++ticket
        for (wait in listOf(BATCH_MS, maxOf(BATCH_MS, since + HOLD_MS - room.loop.now())).distinct())
            room.later(wait) { if (ask == ticket && due) decide(room, title) }
    }

    private fun timing(view: RoomSession.Snapshot) = RoomTiming(view.title.getLong("duration"), view.title.getInt("fpsMilli"))

    private fun read(room: RoomSession, title: RoomMovie) {
        val work = Work()
        val id = title.id
        movie = id
        reading = work
        val expected = title.facts.maxOfOrNull { HomeStyle.runtimeMs(it) } ?: 0L
        // A failed lookup or read keeps nothing: the next report reads again.
        fun done(read: List<RoomIdentity.Copy>?) {
            if (reading !== work) return
            reading = null
            copies = read
            if (read != null && due && room.loop.now() >= heardAt + BATCH_MS) decide(room, title)
        }
        work.inner = StreamsResolver.resolve(app, "movie", id, id, Profiles.active(app)?.authKey, onPreferredReady = {}, onReady = {},
            onFallback = { done(null) }, onRanked = { rows, _ ->
                Screen.pool.execute {
                    val read = runCatching { RoomIdentity.inventory(id, rows, expected, emptyList()) { work.stopped } }.getOrNull()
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
        val current = timing(view)
        if (room.loop.now() < since + HOLD_MS && checking(current, lobby, room.heard)) { due = true; return }
        due = false
        val target = target(current, mine, lobby, room.heard)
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
                    val lobbyNow = room.lobby
                    if (result == null) return@prepare // a copy that fails to open is not tried again by itself
                    if (now?.g != g || !now.isHost || lobbyNow?.mode != "lobby" || manual == title.id || !result.timing.matches(target)) {
                        result.close()
                        return@prepare
                    }
                    // Never drop a guest that became ready on the room's cut while this copy was checked and opened.
                    if (busy() || target(current, mine, lobbyNow, room.heard)?.matches(target) != true) {
                        result.close()
                        due = true
                        return@prepare
                    }
                    send(copy.row, result)
                }
            }
        }
    }
}
