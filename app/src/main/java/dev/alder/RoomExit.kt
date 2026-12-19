package dev.alder

/** Main-loop owner of room navigation. Only the verified foreground decoder can become solo. */
internal class RoomExit(
    val session: RoomSession,
    private val playable: () -> Boolean,
    private val discard: () -> Unit,
    private val depart: (alone: Boolean) -> Unit
) {
    enum class Layer { BASE, PICKER, PEOPLE, MEMBER, REMOVE, LEAVE, ENDING, RECONNECT, CLOSED }
    data class State(
        val layer: Layer, val lobby: RoomLobby? = null, val target: RoomViewer? = null,
        val previousHost: Long = 0, val hostSeconds: Int = 0, val finishedMinutes: Int = 0,
        val reason: String? = null, val canContinueAlone: Boolean = false,
        val readyAgain: Boolean = false, val picker: RoomMoviePicker.State? = null, val tooLong: Boolean = false, val endingSoon: Boolean = false
    ) {
        val host = lobby?.you?.host == true
        val finished = lobby?.mode == "finished"
        val canChooseMovie = host && finished && finishedMinutes > 0 && layer == Layer.BASE
        /** Couldn't Reconnect: the room closed because this TV's link gave up, not because anyone ended or left it. */
        val failed get() = layer == Layer.CLOSED && reason in listOf("timeout", "unavailable", "server")
        /** The link is out (Reconnecting…, or Couldn't Reconnect): the player asks Leave Room? on Back. */
        val linkOut get() = layer == Layer.RECONNECT || failed
    }

    var state = State(Layer.BASE)
        private set
    var changed: ((State) -> Unit)? = null
    var picker: RoomMoviePicker? = null
        private set
    private var tooLong = false
    private var generation = 0L
    private var watching = false
    private var left = false
    private var parent = Layer.BASE
    private var wakeAt = 0L
    val canPlayAlone get() = !left && watching && playable()
    val asking get() = state.layer == Layer.LEAVE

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

    private fun dropPicker(title: org.json.JSONObject? = null) {
        val draft = picker ?: return
        picker = null
        if (draft.close(title)) generation = title!!.getLong("g")
    }

    fun openPicker(search: RoomMoviePicker.Search) {
        if (!state.canChooseMovie || left) return
        tooLong = false
        picker = RoomMoviePicker(this, state, search, discard)
        refresh(Layer.PICKER)
    }

    fun cancelPicker() {
        if (picker == null || state.picker?.step == RoomMoviePicker.Step.SENDING) return
        dropPicker()
        refresh(Layer.BASE)
    }

    fun rejected(id: Long, reason: String) {
        if (reason == "tooLong") {
            tooLong = true
            dropPicker()
            refresh()
        } else picker?.rejected(id)
    }

    fun changingMovie(title: org.json.JSONObject) {
        releaseFile()
        dropPicker(title)
        tooLong = false
        parent = Layer.BASE
        show(State(if (state.layer == Layer.LEAVE) Layer.LEAVE else Layer.BASE))
    }

    private fun show(next: State) {
        if (left || state.lobby === next.lobby && state.picker === next.picker && state == next) return
        state = next
        changed?.invoke(next)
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
            dropPicker()
            tooLong = false
            if (session.reconnecting) {
                parent = Layer.BASE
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
        if (!lobby.you.host) tooLong = false
        val now = view.clock.serverTime(session.loop.now())
        val grace = if (view.clock.ready) view.host.getLong("until") - now else 0
        val idle = if (finished && view.clock.ready) minOf(view.state.getLong("until"), session.expiresAt) - now else 0
        // A title accepted just before expiry may still be on its way back with a new idle deadline.
        if (picker?.valid(lobby) == false || finished && view.clock.ready && idle <= 0 &&
            picker?.state?.step != RoomMoviePicker.Step.SENDING) dropPicker()
        val current = when {
            layer == Layer.LEAVE -> layer
            reset || layer == Layer.RECONNECT || layer == Layer.PICKER && picker == null -> Layer.BASE
            layer == Layer.REMOVE &&
                (!view.isHost || state.lobby?.term != view.term) -> parent
            (layer == Layer.MEMBER || layer == Layer.REMOVE) && target == null -> Layer.PEOPLE
            else -> layer
        }
        val warning = if (view.clock.ready) session.expiresAt - now - 300000 else Long.MAX_VALUE
        val nextWake = minOf(boundary(grace, 1000), boundary(idle, 60000),
            if (warning > 0) warning else Long.MAX_VALUE)
        if (nextWake != Long.MAX_VALUE && (wakeAt == 0L || now + nextWake < wakeAt)) {
            wakeAt = now + nextWake
            val due = wakeAt
            session.later(nextWake) {
                if (wakeAt == due) {
                    wakeAt = 0
                    refresh()
                    if (state.finished && state.finishedMinutes == 0) session.requestSnapshot()
                }
            }
        }
        show(State(current, lobby, if (current == Layer.MEMBER || current == Layer.REMOVE) target else null,
            view.host.getLong("previous"), if (view.clock.ready) remaining(grace, 1000) else state.hostSeconds,
            if (view.clock.ready) remaining(idle, 60000) else state.finishedMinutes,
            canContinueAlone = current == Layer.LEAVE && watching && playable(),
            readyAgain = current == Layer.LEAVE && !reset && (lobby.canWithdraw || state.readyAgain),
            picker = picker?.state, tooLong = tooLong, endingSoon = if (view.clock.ready) warning <= 0 else state.endingSoon))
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

    /** Leave Room? (the host's also ends the room: [confirmEnd]). */
    fun askLeave() {
        if (left || state.layer != Layer.BASE && state.layer != Layer.PEOPLE &&
            !(state.layer == Layer.PICKER && state.picker?.step == RoomMoviePicker.Step.SENDING)) return
        val lobby = state.lobby ?: return exit()
        parent = state.layer
        refresh(Layer.LEAVE)
        if (lobby.canCancelStart) session.cancelStart(lobby)
        else if (lobby.canWithdraw) session.ready(lobby, false)
    }

    fun back() {
        if (left) return
        when (state.layer) {
            // A bare player's fallback: a room player asks Leave Room? itself while the link is out ([State.linkOut]).
            Layer.CLOSED, Layer.ENDING, Layer.RECONNECT -> exit()
            Layer.LEAVE -> if (state.lobby == null) show(State(Layer.BASE)) else refresh(parent)
            Layer.REMOVE -> refresh(Layer.MEMBER)
            Layer.MEMBER -> refresh(Layer.PEOPLE)
            Layer.PEOPLE -> refresh(Layer.BASE)
            Layer.PICKER -> picker?.back()
            Layer.BASE -> askLeave()
        }
    }

    fun closed(reason: String) {
        if (left) return
        if (reason == "left" || reason == "ended" && state.layer == Layer.ENDING) return exit()
        dropPicker()
        if (reason == "removed" || reason == "replaced" || reason == "version" || reason == "noMatch") releaseFile()
        show(State(Layer.CLOSED, reason = reason, canContinueAlone = watching && playable()))
        if (!watching) changed = null
    }

    fun confirmEnd(shown: State) {
        if (shown !== state || !shown.host || shown.layer != Layer.LEAVE || left) return
        val lobby = shown.lobby ?: return
        session.end(lobby)
    }

    /** End for Everyone, confirmed on the host's Leave Room?. */
    fun ending() = show(State(Layer.ENDING))

    /** The picker supplies its original authority and the newly prepared file. Wait for TITLE. */
    fun chooseMovie(shown: State, movie: String, timing: RoomTiming): Long? {
        if (!shown.canChooseMovie || state.layer != Layer.PICKER || state.picker?.step != RoomMoviePicker.Step.CONFIRM ||
            !RoomWire.validFile(movie, timing)) return null
        val from = shown.lobby ?: return null
        val view = session.snapshot ?: return null
        if (!view.isHost || from.term != view.term || from.g != view.g || from.rev != view.rev) return null
        val now = view.clock.serverTime(session.loop.now())
        if (view.clock.ready && now + timing.duration + ROOM_COUNTDOWN_MS > session.expiresAt) {
            tooLong = true
            dropPicker()
            refresh()
            return null
        }
        return session.command("SET_TITLE", "g" to from.g, "rev" to from.rev, "term" to from.term,
            "movie" to movie, "duration" to timing.duration, "fpsMilli" to timing.fpsMilli)
    }

    fun continueAlone(shown: State) {
        if (shown === state && shown.canContinueAlone && playable()) leave(true)
    }

    // The finished page and each player own separate screens. Only hand off an idle owner.
    fun handoff() {
        check(session.exit === this && picker == null && !watching)
        left = true
        wakeAt = 0
        changed = null
        session.exit = null
    }

    fun exit() = leave(false)

    private fun leave(alone: Boolean) {
        if (left) return
        left = true
        dropPicker()
        changed = null
        state = State(Layer.CLOSED)
        session.exit = null
        session.leave()
        if (!alone) releaseFile()
        depart(alone)
    }
}
