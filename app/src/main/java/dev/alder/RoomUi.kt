package dev.alder

/**
 * Watch Together's screens (Join Room, the file list's cards, the lobby and its countdown) read one [RoomState] and
 * [RoomStep] and send what the viewer does to one [RoomActions]. The screens know nothing else of the room: the room
 * session fills [RoomUi.state] and [RoomUi.step] and sets [RoomUi.actions], then turns [RoomUi.available] on. Main thread only.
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

/** Why a guest's TV can't use the room's file yet (the file match screen, before the lobby). */
internal enum class MatchFault { UNAVAILABLE, NOT_CACHED, PROBABLE, CANT_USE }

/**
 * What the lobby shows: [cert] and [facts] are the title's rating and the words after it (year, genre, length, quality).
 * [seconds]: the 3, 2, 1 of a start under way. [cancelled]: the last start was stopped, a general note shown
 * once (the room doesn't say who). [updating]: your Ready is on its way to the room, so the button waits.
 * [matching]: a guest's TV is still finding the room's file, so the lobby shows where that stands (and, with a [fault],
 * why it can't, with Retry); [startedWithout]: the movie began without this guest. [muted]: seat ids this TV has muted.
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
    /** The room's own lobby this was drawn from (opaque here): a command goes back with the state the viewer saw. */
    val ref: Any? = null,
    val matching: Boolean = false,
    val fault: MatchFault? = null,
    val startedWithout: Boolean = false,
    val muted: Set<String> = emptySet(),
    /** H5: what the invite's QR holds (the room service's invite link with the code); null, no QR. */
    val invite: String? = null,
    /** G7: this guest came in while the movie is under way. */
    val late: RoomLate? = null,
    /** H8: the movie is over and the room waits for the host's next one. */
    val finished: RoomFinished? = null,
    /** H10: the room is back in the lobby with a new movie or a new file, said once per change. */
    val change: RoomLobby.Change? = null,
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
     * Everyone still short of Ready is stuck (no file, or off the network) and the host's own file is ready: the host may start
     * without them (the room also wants the host Ready, as Start for Everyone does). The room would take the exclusion for any
     * unready guest, and always means all of them, so the names are [notReady], never a pick.
     */
    val canStartWithout get() = isHost && startBlock == StartBlock.WAITING && notReady.all { it.status in STUCK }

    companion object {
        val STUCK = setOf(SeatStatus.UNAVAILABLE, SeatStatus.RECONNECTING)
        const val MAX_SEATS = 6
    }
}

/** Where the group is in the movie ([position] ms) for a guest arriving late; the session sends it again each second while it plays. */
internal data class RoomLate(val position: Long, val paused: Boolean)

/**
 * Movie Finished: [minutes] until the room closes when nobody picks a movie; [tooLong], the host's pick doesn't fit the time
 * left; [reactions], each reaction and how often it showed on this TV during the movie, most first (none, no row).
 */
internal data class RoomFinished(val minutes: Int, val tooLong: Boolean = false, val reactions: List<Pair<String, Int>> = emptyList())

internal enum class StartBlock { CHECKING_YOUR_FILE, NOBODY, WAITING }

/** The title a room is made for: what the lobby says about it. Set when Watch Together opens the file list. */
internal class RoomMovie(val id: String, val title: String, val cert: String?, val facts: List<String>, val logo: String?, val art: String?)

/**
 * Where creating or joining a room stands, shown as a card over the screen that asked ([RoomUi.step]; null: nothing to
 * say). The host's list and Join Room each handle the steps that are theirs.
 */
internal enum class RoomStep {
    CHECKING, CREATING, UNAVAILABLE, BUSY, CANT_USE, UPDATE, // the host's: Use File on the list
    JOINING, NO_ROOM, EXPIRED, FULL, REMOVED, TOO_MANY, SERVICE_DOWN, // the guest's: Join Room
}

/** What the viewer can do on these screens. The room session implements it; every call comes from the main thread. */
internal interface RoomActions {
    /** Join the room with [code] (four digits); the answer is [RoomUi.step] (null once in) and the lobby state. */
    fun join(code: String)
    /** Cancel on Joining Room… (and Back there). */
    fun cancelJoin()
    /** The host confirmed Use File on the list: check it on this TV, make the room ([RoomUi.movie] is the title). */
    fun useFile(stream: Stream)
    /** Cancel on Checking File… or Creating Room…: let the file go, back to the list. */
    fun cancelCreate()
    /** Retry on Watch Together Is Unavailable, or Rooms Are Busy. */
    fun retryCreate()
    /** Retry on a guest's file match (File Unavailable, Not Cached…). */
    fun retryMatch()
    /** Mute or unmute [id] on this TV only. */
    fun mute(id: String, mute: Boolean)
    /** The host confirmed Remove: [id] leaves and the room code changes. */
    fun remove(id: String)
    /** These take the [RoomState] the viewer was looking at: the room refuses a command made on an older lobby. */
    fun toggleReady(shown: RoomState)
    fun start(shown: RoomState)
    /** Confirmed: the screen asked first (Start Without …?), naming everyone in [RoomState.notReady]. */
    fun startWithout(shown: RoomState)
    /** The host's Cancel during the countdown. A guest's Not Ready there is [toggleReady]. */
    fun cancelStart(shown: RoomState)
    /** Confirmed (Replace the Code?): the room's code changes and the old one stops working. */
    fun newCode()
    fun chooseAnotherFile()
    fun audioAndSubtitles()
    /** Confirmed: the screen asked first (Leave Room?). */
    fun leaveRoom()
    /** Confirmed: the screen asked first (End Room for Everyone?). */
    fun endRoom()

    // Choose Another Movie (the host, on Movie Finished): the room's picker ([RoomMoviePicker]) answers with [RoomUi.pick].
    // Each call but the first and the last two takes the picker state the viewer saw.
    fun chooseAnotherMovie()
    fun findMovie(query: String)
    fun pickMovie(shown: RoomMoviePicker.State, index: Int)
    /** Choose a File on Choose {title}?: the Sources list opens for it; there [useFile] prepares the movie's file. */
    fun movieFiles(shown: RoomMoviePicker.State)
    /** Use This Movie on Bring Everyone Back to the Lobby?. */
    fun useMovie(shown: RoomMoviePicker.State)
    /** Back (and Cancel on a picker card): one step back, as [RoomMoviePicker.back]. */
    fun pickerBack()
    /** Cancel on Choose Another Movie: back to Movie Finished. */
    fun cancelPicker()
}

/** Seat colours: the sheet's five profile colours, picked by the room's member number so every TV paints a person alike. */
private val SEAT_COLORS = intArrayOf(0xFFF3D9B1.toInt(), 0xFFC98E6A.toInt(), 0xFF8FA39A.toInt(), 0xFFA6A2BD.toInt(), 0xFFD3A66B.toInt())
internal fun seatColor(member: Long): Int = SEAT_COLORS[Math.floorMod(member, SEAT_COLORS.size.toLong()).toInt()]

internal object RoomUi {
    /** The entry points (Join Room on Home, Watch Together on a title) show only while the room service is wired in. */
    var available = false
    var actions: RoomActions? = null
    var state: RoomState? = null
        private set
    /** The title Watch Together was pressed on, until the room is made (the file list and the lobby are for it). */
    var movie: RoomMovie? = null
    /** Which files of the list the room can check on every TV (Can Match); null until the room service says, then the guests' own rule. */
    var canMatch: ((Stream) -> Boolean)? = null
    var step: RoomStep? = null
        private set
    /** Choose Another Movie, while the host has it open (null otherwise). */
    var picker: RoomMoviePicker.State? = null
        private set
    private val listeners = ArrayList<() -> Unit>()

    /** Only the room closing for good sets null; a short drop while it reconnects keeps the last state on show. */
    fun show(next: RoomState?) {
        state = next
        for (l in listeners.toList()) l()
    }

    /** Creating or joining moved on: [next] is the card to show, or null to clear it. */
    fun step(next: RoomStep?) {
        step = next
        for (l in listeners.toList()) l()
    }

    /** The picker moved on: [next] is what it shows, or null once it closes. */
    fun pick(next: RoomMoviePicker.State?) {
        picker = next
        for (l in listeners.toList()) l()
    }

    /** Opens the lobby from the screen the room was started or joined from; Join Room closes behind it. */
    fun openLobby(from: android.app.Activity) {
        from.startActivity(android.content.Intent(from, LobbyActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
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
internal fun canHost(type: String, id: String) = RoomUi.available && type == "movie" && IMDB_ID.matches(id)
private val IMDB_ID = Regex("tt[0-9]{7,10}")

/** "0:42", for a seat's reconnect countdown; "1:12:40" for a place in the movie. */
internal fun clockText(seconds: Int): String {
    val m = (seconds % 3600 / 60).toString()
    val s = (seconds % 60).toString().padStart(2, '0')
    return if (seconds < 3600) "${seconds / 60}:$s" else "${seconds / 3600}:${m.padStart(2, '0')}:$s"
}
