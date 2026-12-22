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

/**
 * What the lobby shows: [cert] and [facts] are the title's rating and the words after it (year, genre, length, quality).
 * [seconds]: the 10 … 1 of a start under way. [cancelled]: the last start was stopped, a general note shown
 * once (the room doesn't say who). [updating]: your Ready is on its way to the room, so the button waits.
 * [matching]: a guest's TV is still finding its own copy of the room's movie, so the lobby shows where that stands (Joined,
 * Checking Source…, Source Ready); [noMatch]: none of its copies match the host's, so it says so and the guest can only leave.
 * [muted]: seat ids this TV has muted.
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
    val noMatch: Boolean = false,
    val muted: Set<String> = emptySet(),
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

    /**
     * Why Start waits (null: it can go). It starts with everyone who is Ready; whoever is still getting ready joins late by
     * themselves, so it needs the host's own file and one guest who is Ready.
     */
    val startBlock: StartBlock? get() = when {
        seats.firstOrNull { it.host }?.status != SeatStatus.READY -> StartBlock.CHECKING_YOUR_FILE
        guests.isEmpty() -> StartBlock.NOBODY
        guests.none { it.status == SeatStatus.READY } -> StartBlock.WAITING
        else -> null
    }

    companion object {
        const val MAX_SEATS = 6
    }
}

/** Where the group is in the movie ([position] ms) for a guest arriving late; the session sends it again each second while it plays.
 *  [recap]: The Story So Far, once it has come (about 60 words up to the room's cut, [recapAt] ms); null until then, or with none. */
internal data class RoomLate @JvmOverloads constructor(val position: Long, val paused: Boolean, val recap: String? = null, val recapAt: Long = 0)

/**
 * Movie Finished: [minutes] until the room closes when nobody picks a movie; [tooLong], the host's pick doesn't fit the time
 * left; [reactions], each reaction and how often it showed on this TV during the movie, most first (none, no row).
 */
internal data class RoomFinished(val minutes: Int, val tooLong: Boolean = false, val reactions: List<Pair<Int, Int>> = emptyList()) // [REACTIONS] index to count

internal enum class StartBlock { CHECKING_YOUR_FILE, NOBODY, WAITING }

/** The title a room is made for: what the lobby says about it. Set when Watch Together opens the file list. */
internal class RoomMovie(val id: String, val title: String, val cert: String?, val facts: List<String>, val logo: String?, val art: String?)

/**
 * Where creating or joining a room stands, shown as a card over the screen that asked ([RoomUi.step]; null: nothing to
 * say). The host's list and Join Room each handle the steps that are theirs.
 */
internal enum class RoomStep {
    CHECKING, CREATING, BAD_FILE, UNAVAILABLE, BUSY, UPDATE, // the host's: Use Source on the list
    JOINING, NO_ROOM, EXPIRED, FULL, REMOVED, CLOSED, TOO_MANY, SERVICE_DOWN, // the guest's: Join Room
}

/** What the viewer can do on these screens. The room session implements it; every call comes from the main thread. */
internal interface RoomActions {
    /** Join the room with [code] (four digits); the answer is [RoomUi.step] (null once in) and the lobby state. */
    fun join(code: String)
    /** Cancel on Joining Room… (and Back there). */
    fun cancelJoin()
    /** The host confirmed Use Source on the list: check it on this TV, make the room ([RoomUi.movie] is the title). */
    fun useFile(stream: Stream)
    /** Cancel on Checking Source… or Creating Room…: let the file go, back to the list. */
    fun cancelCreate()
    /** Retry on Watch Together Is Unavailable, or Rooms Are Busy. */
    fun retryCreate()
    /** Mute or unmute [id] on this TV only. */
    fun mute(id: String, mute: Boolean)
    /** The host confirmed Remove: [id] leaves and the room code changes. */
    fun remove(id: String)
    /** These take the [RoomState] the viewer was looking at: the room refuses a command made on an older lobby. */
    fun toggleReady(shown: RoomState)
    fun start(shown: RoomState)
    /** The host's Cancel during the countdown. A guest's Not Ready there is [toggleReady]. */
    fun cancelStart(shown: RoomState)
    fun chooseAnotherFile()
    /** Level 5, on the host's Choose Another Source: the link of its best copy of the cut most of the room can watch, which
     *  shows Best for Everyone in place of Best Match. Null: Best Match as before. */
    fun bestForEveryone(): String? = null
    /** Confirmed: the screen asked first (Leave Room?). */
    fun leaveRoom()
    /** Confirmed: the screen asked first (End for Everyone on Leave Room?). */
    fun endRoom()

    // Choose Another Movie (the host, on Movie Finished): the room's picker ([RoomMoviePicker]) answers with [RoomUi.pick].
    // Each call but the first and the last two takes the picker state the viewer saw.
    fun chooseAnotherMovie()
    fun findMovie(query: String)
    fun pickMovie(shown: RoomMoviePicker.State, index: Int)
    /** Choose a Source on Choose {title}?: the Sources list opens for it; there [useFile] prepares the movie's file. */
    fun movieFiles(shown: RoomMoviePicker.State)
    /** Use This Movie on Bring Everyone Back to the Lobby?. */
    fun useMovie(shown: RoomMoviePicker.State)
    /** Back (and Cancel on a picker card): one step back, as [RoomMoviePicker.back]. */
    fun pickerBack()
    /** Cancel on Choose Another Movie: back to Movie Finished. */
    fun cancelPicker()
}

/** Seat colours: the five profile colours, picked by the room's member number (1 = the host at creation, the first colour, as on the phone page) so every TV and phone paints a person alike. */
internal fun seatColor(member: Long): Int = Profiles.COLORS[Math.floorMod(member - 1, Profiles.COLORS.size.toLong()).toInt()]

internal object RoomUi {
    /** The entry points (Join Room on Home, Watch Together on a title) show only while the room service is wired in. */
    var available = false
    var actions: RoomActions? = null
    var state: RoomState? = null
        private set
    /** The title Watch Together was pressed on, until the room is made (the file list and the lobby are for it). */
    var movie: RoomMovie? = null
    /** Who hosts it: the profile picked on Host a Watch Party! (null: the app's own profile). Its name and colour go on the room. */
    var host: Profile? = null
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
