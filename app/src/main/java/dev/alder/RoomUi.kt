package dev.alder

/**
 * Watch Together's screens (Join Room, the lobby and its countdown) read one [RoomState] and send what the viewer does to
 * one [RoomActions]. The screens know nothing else of the room: the room session fills [RoomUi.state] and sets
 * [RoomUi.actions], then turns [RoomUi.available] on. Main thread only.
 */
internal enum class SeatStatus { JOINED, CHECKING, FILE_READY, READY, UNAVAILABLE, RECONNECTING }

/**
 * One person in the room, in join order. [id] is the room's stable member number (names can repeat). [holdSeconds]: how long a
 * dropped TV's seat is still kept for it, when it is known (the wire has no per-guest deadline; the session may count its own).
 */
internal data class Seat(
    val id: String,
    val name: String,
    val color: Int,
    val status: SeatStatus,
    val host: Boolean = false,
    val you: Boolean = false,
    val holdSeconds: Int? = null,
)

/**
 * What the lobby shows: [cert] and [facts] are the title's rating and the words after it (year, genre, length, quality).
 * [seconds]: the 3, 2, 1 of a start under way. [cancelled]: the last start was stopped, a general note shown
 * once (the room doesn't say who). [updating]: your Ready is on its way to the room, so the button waits.
 */
internal data class RoomState(
    val title: String,
    val cert: String?,
    val facts: List<String>,
    val code: String,
    val seats: List<Seat>,
    val logo: String? = null,
    val art: String? = null,
    val seconds: Int = 0,
    val cancelled: Boolean = false,
    val updating: Boolean = false,
) {
    val you get() = seats.firstOrNull { it.you }
    val isHost get() = you?.host == true
    val readyCount get() = seats.count { it.status == SeatStatus.READY }

    /** The people who aren't the host and are still in the room. */
    private val guests get() = seats.filter { !it.host }
    val notReady get() = guests.filter { it.status != SeatStatus.READY }

    /** Why Start for Everyone waits (null: it can go). */
    val startBlock: StartBlock? get() = when {
        seats.firstOrNull { it.host }?.status != SeatStatus.READY -> StartBlock.CHECKING_YOUR_FILE
        guests.isEmpty() -> StartBlock.NOBODY
        notReady.isNotEmpty() -> StartBlock.WAITING
        else -> null
    }

    /**
     * Everyone still short of Ready is stuck (no file, or off the network): the host may start without them. The room would
     * take the exclusion for any unready guest, and always means all of them, so the names are [notReady], never a pick.
     */
    val canStartWithout get() = isHost && notReady.isNotEmpty() && notReady.all { it.status in STUCK }

    companion object {
        val STUCK = setOf(SeatStatus.UNAVAILABLE, SeatStatus.RECONNECTING)
        const val MAX_SEATS = 6
    }
}

internal enum class StartBlock { CHECKING_YOUR_FILE, NOBODY, WAITING }

/** What the viewer can do on these screens. The room session implements it; every call comes from the main thread. */
internal interface RoomActions {
    /** Join the room with [code] (four digits). */
    fun join(code: String)
    /** Host consent accepted: go and pick the file the room will watch. */
    fun chooseFile()
    fun toggleReady()
    fun start()
    fun startWithout()
    /** The host's Cancel during the countdown. A guest's Not Ready there is [toggleReady]. */
    fun cancelStart()
    fun invitePeople()
    fun chooseAnotherFile()
    fun audioAndSubtitles()
    fun leaveRoom()
    fun endRoom()
}

internal object RoomUi {
    /** The entry points (Join Room on Home, Watch Together on a title) show only while the room service is wired in. */
    var available = false
    var actions: RoomActions? = null
    var state: RoomState? = null
        private set
    private val listeners = ArrayList<() -> Unit>()

    fun show(next: RoomState?) {
        state = next
        for (l in listeners.toList()) l()
    }

    /** Opens the lobby from the screen the room was started or joined from; Join Room closes behind it. */
    fun openLobby(from: android.app.Activity) {
        from.startActivity(android.content.Intent(from, LobbyActivity::class.java))
        if (from is JoinRoomActivity) from.finish()
    }

    /** A screen listens while it is on show and stops in onDestroy, so a closed screen is never kept. */
    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }
}

/** The room code's four digits as typed so far: digits only, at most [LENGTH]. */
internal object RoomCode {
    const val LENGTH = 4
    fun add(code: String, digit: Char) = if (code.length < LENGTH && digit in '0'..'9') code + digit else code
    fun delete(code: String) = code.dropLast(1)
    fun complete(code: String) = code.length == LENGTH
}

/** Whether a title can be hosted: a released film with the public IMDb id every guest's TV can look up. */
internal fun canHost(type: String, id: String) = RoomUi.available && type == "movie" && Regex("tt[0-9]{7,10}").matches(id)

/** "0:42", for a seat's reconnect countdown. */
internal fun clockText(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
