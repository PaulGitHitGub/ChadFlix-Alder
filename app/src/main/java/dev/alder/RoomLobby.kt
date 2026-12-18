package dev.alder

/** Public room facts only. Stable member numbers distinguish viewers with the same name. */
internal data class RoomViewer(
    val member: Long, val name: String, val phase: String, val ready: Boolean, val included: Boolean,
    val host: Boolean, val you: Boolean
)

/** One confirmed roster and timeline. Keep this instance while confirming a named exclusion. */
internal data class RoomLobby(
    val g: Long, val rev: Long, val term: Long, val seq: Long,
    val seats: List<RoomViewer>, val mode: String, val seconds: Int, val cancelled: Boolean,
    val pendingReady: Boolean?, val change: Change?
) {
    enum class Change { MOVIE, FILE }
    val you = seats.first { it.you }
    val total = seats.size
    val readyCount = seats.count { it.ready }
    val notReady = seats.filter { !it.host && !it.ready }
    private val canStart = mode == "lobby" && you.host && you.ready && you.phase == "fileReady" && total > 1
    val canStartEveryone = canStart && notReady.isEmpty()
    val canStartWithout = canStart && notReady.isNotEmpty()
    val canCancelStart = you.host && seconds > 0
    val inProgress = seconds == 0 && mode != "lobby" && mode != "finished"
    val waiting = inProgress && !you.included
    // Somebody else is in the film, so the room plays on while this TV reopens its copy.
    val accompanied = seats.any { !it.you && it.included && it.ready && it.phase != "reconnecting" }
    val updating = pendingReady != null
    val needsFileCheck = mode != "finished" && you.phase == "joined"
    val canReady = !updating && !you.ready && you.phase == "fileReady" && mode != "finished" &&
        (!you.host || waiting)
    // Back can still withdraw a Ready on its way to the server. Disable repeated OK while updating.
    val canWithdraw = !you.host && (pendingReady ?: you.ready) && (mode == "lobby" || seconds > 0)
}
