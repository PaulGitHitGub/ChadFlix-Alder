package dev.alder

/** Main-loop owner of room navigation. Only the verified foreground decoder can become solo. */
internal class RoomExit(
    val session: RoomSession,
    private val playable: () -> Boolean,
    private val discard: () -> Unit,
    private val depart: (alone: Boolean) -> Unit
) {
    enum class Layer { BASE, PEOPLE, MEMBER, REMOVE, LEAVE, END, ENDING, RECONNECT, CLOSED }
    data class State(
        val layer: Layer, val lobby: RoomLobby? = null, val target: RoomViewer? = null,
        val previousHost: Long = 0, val hostSeconds: Int = 0, val finishedMinutes: Int = 0,
        val reason: String? = null, val canContinueAlone: Boolean = false, val readyAgain: Boolean = false
    ) {
        val host = lobby?.you?.host == true
        val finished = lobby?.mode == "finished"
        val canChooseMovie = host && finished
    }

    var state = State(Layer.BASE)
        private set
    var changed: ((State) -> Unit)? = null
    private var generation = 0L
    private var watching = false
    private var left = false
    private var parent = Layer.BASE
    private var wakeAt = 0L
    private var reconnectAt = 0L
    val asking get() = state.layer == Layer.LEAVE || state.layer == Layer.END

    init {
        if (session.exit != null || session.closed) {
            left = true
            state = State(Layer.CLOSED, reason = "unavailable")
        } else {
            session.exit = this
            refresh()
        }
    }

    fun verified(view: RoomSession.Snapshot) {
        generation = view.g
        refresh()
    }

    private fun releaseFile() {
        if (generation == 0L) return
        generation = 0
        watching = false
        session.playback?.detach()
        discard()
    }

    fun changingMovie() {
        releaseFile()
        parent = Layer.BASE
        show(State(if (state.layer == Layer.LEAVE) Layer.LEAVE else Layer.BASE))
    }

    private fun show(next: State) {
        if (left || state.lobby === next.lobby && state == next) return
        val wasAsking = asking
        state = next
        if (wasAsking != asking) session.playback?.sync()
        if (state === next) changed?.invoke(next)
    }

    fun refresh(layer: Layer = state.layer, member: Long? = state.target?.member) {
        if (left || state.layer == Layer.ENDING) return
        if (state.layer == Layer.CLOSED) {
            val can = watching && playable()
            if (state.canContinueAlone != can) show(state.copy(canContinueAlone = can))
            return
        }
        val lobby = session.lobby
        val view = session.snapshot
        if (lobby == null || view == null) {
            wakeAt = 0
            if (session.reconnecting) {
                parent = Layer.BASE
                if (state.layer != Layer.RECONNECT) reconnectAt = session.loop.now()
                show(State(Layer.RECONNECT, canContinueAlone = watching && playable()))
            }
            return
        }
        val finished = lobby.mode == "finished"
        if (finished || generation != 0L && generation != view.g) releaseFile()
        watching = generation == view.g && lobby.inProgress && lobby.you.included
        val target = lobby.seats.find { it.member == member && !it.you }
        val reset = state.lobby?.let { it.g != view.g || !state.finished && finished } == true
        if (reset) parent = Layer.BASE
        val current = when {
            layer == Layer.LEAVE -> layer
            reset || layer == Layer.RECONNECT -> Layer.BASE
            (layer == Layer.END || layer == Layer.REMOVE) &&
                (!view.isHost || state.lobby?.term != view.term) -> parent
            (layer == Layer.MEMBER || layer == Layer.REMOVE) && target == null -> Layer.PEOPLE
            else -> layer
        }
        val now = view.clock.serverTime(session.loop.now())
        val grace = view.host.getLong("until") - now
        val idle = if (finished) minOf(view.state.getLong("until"), session.expiresAt) - now else 0
        val nextWake = minOf(boundary(grace, 1000), boundary(idle, 60000))
        if (nextWake != Long.MAX_VALUE && (wakeAt == 0L || now + nextWake < wakeAt)) {
            wakeAt = now + nextWake
            val due = wakeAt
            session.later(nextWake) {
                if (wakeAt == due) {
                    wakeAt = 0
                    refresh()
                }
            }
        }
        show(State(current, lobby, if (current == Layer.MEMBER || current == Layer.REMOVE) target else null,
            view.host.getLong("previous"), remaining(grace, 1000), remaining(idle, 60000),
            canContinueAlone = current == Layer.LEAVE && watching && playable(),
            readyAgain = current == Layer.LEAVE && !reset && (lobby.canWithdraw || state.readyAgain)))
    }

    private fun boundary(left: Long, unit: Long) = if (left > 0) (left - 1) % unit + 1 else Long.MAX_VALUE
    private fun remaining(left: Long, unit: Long) = ((left.coerceAtLeast(0) + unit - 1) / unit).toInt()

    fun people() {
        if (state.layer == Layer.BASE) refresh(Layer.PEOPLE)
    }

    fun member(number: Long) {
        if (state.layer == Layer.PEOPLE && state.lobby?.seats?.any { it.member == number && !it.you } == true)
            refresh(Layer.MEMBER, number)
    }

    fun askRemove() {
        if (state.host && state.layer == Layer.MEMBER) refresh(Layer.REMOVE)
    }

    fun confirmRemove(shown: State): Long? {
        if (shown !== state || !shown.host || shown.layer != Layer.REMOVE) return null
        val target = shown.target ?: return null
        return session.command("REMOVE", "term" to shown.lobby!!.term, "member" to target.member)
            ?.also { refresh(Layer.PEOPLE) }
    }

    fun askLeave(end: Boolean = false) {
        if (left || (end && !state.host) || state.layer != Layer.BASE && state.layer != Layer.PEOPLE) return
        val lobby = state.lobby ?: return exit()
        parent = state.layer
        refresh(if (end) Layer.END else Layer.LEAVE)
        if (lobby.canCancelStart) session.cancelStart(lobby)
        else if (lobby.canWithdraw) session.ready(lobby, false)
    }

    fun back() {
        if (left) return
        when (state.layer) {
            Layer.CLOSED, Layer.ENDING -> exit()
            Layer.RECONNECT -> if (session.loop.now() - reconnectAt >= 1000) exit()
            Layer.LEAVE, Layer.END -> if (state.lobby == null) show(State(Layer.BASE)) else refresh(parent)
            Layer.REMOVE -> refresh(Layer.MEMBER)
            Layer.MEMBER -> refresh(Layer.PEOPLE)
            Layer.PEOPLE -> refresh(Layer.BASE)
            Layer.BASE -> askLeave()
        }
    }

    fun closed(reason: String) {
        if (left) return
        if (reason == "left" || reason == "ended" && state.layer == Layer.ENDING) return exit()
        if (reason == "removed" || reason == "replaced" || reason == "version" || reason == "noMatch") releaseFile()
        show(State(Layer.CLOSED, reason = reason, canContinueAlone = watching && playable()))
        if (!watching) changed = null
    }

    fun confirmEnd(shown: State) {
        if (shown !== state || !shown.host || shown.layer != Layer.END || left) return
        val lobby = shown.lobby ?: return
        if (session.end(lobby)) show(State(Layer.ENDING))
    }

    /** The picker supplies its original authority and the newly prepared file. Wait for TITLE. */
    fun chooseMovie(shown: State, movie: String, timing: RoomTiming): Long? {
        if (!shown.canChooseMovie || !state.canChooseMovie || state.layer != Layer.BASE ||
            !RoomWire.validFile(movie, timing)) return null
        val from = shown.lobby ?: return null
        return session.command("SET_TITLE", "g" to from.g, "rev" to from.rev, "term" to from.term,
            "movie" to movie, "duration" to timing.duration, "fpsMilli" to timing.fpsMilli)
    }

    fun continueAlone(shown: State) {
        if (shown === state && shown.canContinueAlone && playable()) leave(true)
    }

    fun exit() = leave(false)

    private fun leave(alone: Boolean) {
        if (left) return
        left = true
        changed = null
        state = State(Layer.CLOSED)
        session.exit = null
        session.leave()
        if (!alone) releaseFile()
        depart(alone)
    }
}
