package dev.alder

import android.app.Application
import android.os.Handler
import android.os.Looper

/**
 * LOOK-ONLY DEMO of Watch Together (owner, 2026-12-16): before the room server is online, Host Movie, Join Room and the lobby
 * run on a scripted fake room, so every built screen can be walked through with the remote. Nothing here talks to a network.
 *
 * It is on only in an experimental build: the app's versionName must contain "demo" (a release build never has it), and only
 * while no real room session has set [RoomUi.actions]. TO REMOVE IT: delete this file and the one line `RoomDemo.install(this)`
 * in `App.onCreate` (Crashes.kt). Nothing else refers to it.
 *
 * Host: Watch Together on a title, Choose a File, Use File: the first time the room is made (Checking File… then Creating
 * Room…) and people join, check their file and press Ready by themselves (one is stuck without the file, so Start Without
 * and the person menu can be tried). Each later Use File shows another answer in turn: Watch Together Is Unavailable, Rooms Are
 * Busy (Retry makes the room), Can't Use This File, Update Required, then the room again.
 * Guest: Join Room with 5163 joins (Joined, Checking File…, File Ready, then the lobby); 5164 File Unavailable, 5165 Not
 * Cached, 5166 Probable Match, 5167 Can't Use This File (Retry works the second time), 5168 File Unavailable after the movie
 * has started; 0000 Room Unavailable, 1111 Invite Expired, 2222 Room Full, 3333 You Were Removed, 4444 Watch Together Is
 * Unavailable (Retry joins), 6666 Too Many Tries, 7777 joins while the movie plays (Join at, then Paused at; Ready catches up).
 * Any other code joins like 5163.
 * Slice 4: the room opens on Room Created (faces line up as people join); Invite People and New Code work. The movie never
 * plays: a few seconds after the countdown it is over (Movie Finished). Choose Another Movie searches the app's own movie
 * search ("none" finds nothing, "fail" is Search Unavailable) and opens the real Sources list; the first file fails to load,
 * Try Again works, and Use This Movie brings everyone back to a lobby with the new movie.
 */
internal object RoomDemo : RoomActions {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Application

    fun install(application: Application) {
        if (RoomUi.actions == null && Updates.mine(application).contains("demo")) enable(application)
    }

    fun enable(application: Application) {
        app = application
        RoomUi.actions = this
        RoomUi.available = true
    }

    // ---------------------------------------------------------------- the fake room

    private var run = 0 // a new room (or leaving) makes every step still waiting stale
    private var tick = 0 // the countdown's own, so stopping it leaves the room's script alone
    private var host = false
    private var code = "5163"
    private var seats = mutableListOf<Seat>()
    private var title = RoomMovie("tt0816692", "Interstellar", "PG-13", listOf("2014", "Adventure", "2h 49m", "4K Blu-ray", "Dolby Vision"), null, null)
    private var matching = false
    private var fault: MatchFault? = null
    private var startedWithout = false
    private var muted = emptySet<String>()
    private var seconds = 0
    private var cancelled = false
    private var attempts = 0 // Use File presses, to give each its own answer
    private var lastStream: Stream? = null
    private var downOnce = true // 4444: the service is down the first time and up on Retry
    private var retried = false // a guest's file problem goes away on Retry
    private var codes = listOf("4829", "7305", "1642", "9058")
    private var codeAt = 0
    private var late: RoomLate? = null
    private var finished: RoomFinished? = null
    private var change: RoomLobby.Change? = null
    private var pick: RoomMoviePicker.State? = null
    private var prepares = 0 // Use File on Choose Another Movie's list: the first fails, the rest load

    private fun after(ms: Long, step: () -> Unit) {
        val mine = run
        main.postDelayed({ if (mine == run) step() }, ms)
    }

    private fun reset() {
        run++; tick++; seconds = 0; cancelled = false; matching = false; fault = null; startedWithout = false; muted = emptySet()
        late = null; finished = null; change = null; pick(null); prepares = 0 // each room fails its first new-movie file once
    }

    private fun profile() = Profiles.active(app)

    /** Four people with names that are not the viewer's. */
    private fun pool() = listOf("Maya", "Alex", "Sam", "Priya", "Jordan", "Riley").filter { !it.equals(profile()?.name, true) }

    private fun me(status: SeatStatus, host: Boolean) =
        Seat("me", profile()?.name ?: "You", profile()?.color ?: seatColor(0), status, host = host, you = true)

    private fun person(n: Int, status: SeatStatus, host: Boolean = false, hold: Int? = null) =
        Seat("p$n", pool()[n], seatColor(n.toLong()), status, host = host, holdSeconds = hold)

    private fun publish() {
        RoomUi.show(RoomState(title.title, title.cert, title.facts, code, seats.toList(), title.logo, title.art, seconds, cancelled,
            false, null, matching, fault, startedWithout, muted, late = late, finished = finished, change = change))
    }

    private fun set(id: String, status: SeatStatus, hold: Int? = null) {
        val at = seats.indexOfFirst { it.id == id }
        if (at < 0) return
        seats[at] = seats[at].copy(status = status, holdSeconds = hold)
        publish()
    }

    private fun add(seat: Seat) { if (seats.none { it.id == seat.id } && seats.size < RoomState.MAX_SEATS) { seats.add(seat); publish() } }

    // ---------------------------------------------------------------- host

    override fun useFile(stream: Stream) {
        if (pick != null) return prepare()
        reset(); host = true; lastStream = stream
        val answer = attempts++ % 5 // 0 the room is made, then: unavailable, busy, can't use, update
        RoomUi.step(RoomStep.CHECKING)
        after(1500) {
            if (answer == 3) return@after RoomUi.step(RoomStep.CANT_USE)
            RoomUi.step(RoomStep.CREATING)
            after(1500) {
                when (answer) {
                    1 -> RoomUi.step(RoomStep.UNAVAILABLE)
                    2 -> RoomUi.step(RoomStep.BUSY)
                    4 -> RoomUi.step(RoomStep.UPDATE)
                    else -> openRoom(stream)
                }
            }
        }
    }

    override fun cancelCreate() { reset(); RoomUi.step(null) }

    override fun retryCreate() {
        val stream = lastStream
        RoomUi.step(RoomStep.CREATING)
        after(1500) { if (stream != null) openRoom(stream) else RoomUi.step(null) }
    }

    private fun openRoom(stream: Stream) {
        title = RoomUi.movie?.let { m ->
            val quality = listOfNotNull(heightLabel(stream.height)?.let { "$it ${app.getString(stream.releaseType)}" }, stream.videoFormat)
            RoomMovie(m.id, m.title, m.cert, m.facts + quality, m.logo, m.art)
        } ?: title
        code = "5163"
        seats = mutableListOf(me(SeatStatus.READY, host = true))
        publish()
        RoomUi.step(null) // the file list opens the lobby now that the room has a state
        // The room fills: each person joins, checks the file and presses Ready; Jordan's TV has no copy.
        fun script(n: Int, join: Long, check: Long, ready: Long) {
            after(join) { add(person(n, SeatStatus.JOINED)) }
            after(check) { set("p$n", SeatStatus.CHECKING) }
            after(ready) { set("p$n", SeatStatus.FILE_READY) }
            after(ready + 1000) { set("p$n", SeatStatus.READY) }
        }
        script(1, 2000, 3500, 5000)
        script(2, 4000, 5000, 7000)
        script(3, 6000, 7000, 9000)
        after(8000) { add(person(4, SeatStatus.JOINED)) }
        after(9000) { set("p4", SeatStatus.CHECKING) }
        after(12000) { set("p4", SeatStatus.UNAVAILABLE) }
        after(14000) { set("p2", SeatStatus.RECONNECTING, 24) } // a dropped TV: its seat is held for a while
        after(20000) { set("p2", SeatStatus.READY) }
    }

    override fun chooseAnotherFile() {
        // Choose Another File for the stuck guest: the list is not part of the demo, so they simply find a file.
        set("p4", SeatStatus.CHECKING)
        after(2500) { set("p4", SeatStatus.FILE_READY) }
        after(3500) { set("p4", SeatStatus.READY) }
    }

    override fun start(shown: RoomState) = countdown()

    override fun startWithout(shown: RoomState) = countdown()

    override fun cancelStart(shown: RoomState) = stopCountdown()

    override fun remove(id: String) {
        seats.removeAll { it.id == id }
        code = codes[codeAt++ % codes.size] // the room code changes
        publish()
    }

    override fun newCode() {
        code = codes[codeAt++ % codes.size]
        publish()
    }
    override fun audioAndSubtitles() {} // the player's menu is a later slice

    // ---------------------------------------------------------------- guest

    override fun join(code: String) {
        reset(); host = false; retried = false
        RoomUi.step(RoomStep.JOINING)
        after(1400) {
            when (code) {
                "0000" -> RoomUi.step(RoomStep.NO_ROOM)
                "1111" -> RoomUi.step(RoomStep.EXPIRED)
                "2222" -> RoomUi.step(RoomStep.FULL)
                "3333" -> RoomUi.step(RoomStep.REMOVED)
                "6666" -> RoomUi.step(RoomStep.TOO_MANY)
                "4444" -> if (downOnce) { downOnce = false; RoomUi.step(RoomStep.SERVICE_DOWN) } else { downOnce = true; enter(code) }
                else -> enter(code)
            }
        }
    }

    override fun cancelJoin() { reset(); RoomUi.step(null) }

    private fun enter(joined: String) {
        this.code = joined
        title = RoomMovie("tt0816692", "Interstellar", "PG-13", listOf("2014", "Adventure", "2h 49m", "4K Blu-ray", "Dolby Vision"), null, null)
        val faulty = when (joined) {
            "5164", "5168" -> MatchFault.UNAVAILABLE
            "5165" -> MatchFault.NOT_CACHED
            "5166" -> MatchFault.PROBABLE
            "5167" -> MatchFault.CANT_USE
            else -> null
        }
        startedWithout = joined == "5168"
        seats = mutableListOf(person(0, SeatStatus.READY, host = true), me(SeatStatus.JOINED, host = false),
            person(1, SeatStatus.FILE_READY), person(2, SeatStatus.READY))
        matching = true; fault = null
        publish()
        RoomUi.step(null) // Join Room opens the lobby: the file match is that page until the file is ready
        after(1500) { set("me", SeatStatus.CHECKING) }
        after(3500) { if (faulty != null) matchFails(faulty) else matchWorks(joined == "7777") }
        after(6000) { set("p1", SeatStatus.READY) }
    }

    private fun matchFails(why: MatchFault) { fault = why; set("me", SeatStatus.UNAVAILABLE) }

    private fun matchWorks(lateJoin: Boolean = false) {
        fault = null
        set("me", SeatStatus.FILE_READY) // File Ready
        after(2500) { matching = false; if (lateJoin) playing(4_360_000L) else publish() } // then the lobby: press Ready
    }

    /** 7777: the movie is under way. The group's place moves on each second; the host pauses for a while, then plays. */
    private fun playing(at: Long, second: Int = 0) {
        val paused = second in 8 until 14
        late = RoomLate(at, paused)
        publish()
        after(1000) { if (late != null) playing(if (paused) at else at + 1000, second + 1) }
    }

    override fun retryMatch() {
        retried = true; fault = null
        set("me", SeatStatus.CHECKING)
        after(2000) { matchWorks() }
    }

    override fun toggleReady(shown: RoomState) {
        val mine = seats.firstOrNull { it.you } ?: return
        if (seconds > 0) { // Not Ready on the countdown: the start is stopped
            stopCountdown()
            set("me", SeatStatus.FILE_READY)
            return
        }
        if (late != null) { set("me", SeatStatus.READY); after(4000) { late = null; movieOver() }; return } // Catching Up…
        val next = if (mine.status == SeatStatus.READY) SeatStatus.FILE_READY else SeatStatus.READY
        set("me", next)
        if (!host && next == SeatStatus.READY && seats.all { it.status == SeatStatus.READY }) after(3000) { if (seats.all { it.status == SeatStatus.READY }) countdown() }
    }

    override fun mute(id: String, mute: Boolean) {
        muted = if (mute) muted + id else muted - id
        publish()
    }

    // ---------------------------------------------------------------- both

    private fun countdown() {
        val mine = ++tick
        seconds = 3; cancelled = false; publish()
        for (i in 1..3) after(i * 1000L) { if (mine == tick) { seconds = 3 - i; publish() } }
        after(8000) { if (mine == tick) movieOver() } // the movie never plays: a few seconds on, it is over
    }

    private fun movieOver() {
        finished = RoomFinished(9, reactions = listOf("😂" to 14, "❤️" to 9, "👏" to 6, "😮" to 4))
        change = null
        seats = seats.map { it.copy(status = SeatStatus.JOINED) }.toMutableList()
        publish()
    }

    // ---------------------------------------------------------------- Choose Another Movie (the host, on Movie Finished)

    private val search by lazy { RoomMoviePicker.catalogue(app) }

    private fun pick(next: RoomMoviePicker.State?) { pick = next; RoomUi.pick(next) }

    override fun chooseAnotherMovie() { if (host && finished != null) pick(RoomMoviePicker.State(RoomMoviePicker.Step.INPUT)) }

    override fun findMovie(query: String) {
        if (pick == null) return
        val loading = RoomMoviePicker.State(RoomMoviePicker.Step.SEARCHING, query.trim())
        pick(loading)
        fun answer(movies: List<Meta>?) {
            if (pick !== loading) return
            pick(loading.copy(step = when {
                movies == null -> RoomMoviePicker.Step.UNAVAILABLE
                movies.isEmpty() -> RoomMoviePicker.Step.EMPTY
                else -> RoomMoviePicker.Step.RESULTS
            }, movies = movies.orEmpty()))
        }
        when (loading.query.lowercase()) {
            "none" -> after(800) { answer(emptyList()) }
            "fail" -> after(800) { answer(null) }
            else -> search.start(loading.query) { answer(it) }
        }
    }

    override fun pickMovie(shown: RoomMoviePicker.State, index: Int) {
        if (shown === pick && index in shown.movies.indices) pick(shown.copy(step = RoomMoviePicker.Step.MOVIE, focus = index))
    }

    override fun movieFiles(shown: RoomMoviePicker.State) {
        if (shown !== pick) return
        val checking = shown.copy(step = RoomMoviePicker.Step.CHECKING)
        pick(checking)
        after(700) { if (pick === checking) pick(checking.copy(step = RoomMoviePicker.Step.SOURCES)) }
    }

    private fun prepare() {
        val p = pick ?: return
        if (p.step != RoomMoviePicker.Step.SOURCES && p.step != RoomMoviePicker.Step.FAILED) return
        val opening = p.copy(step = RoomMoviePicker.Step.PREPARING)
        pick(opening)
        val fails = prepares++ == 0
        after(1500) { if (pick === opening) pick(opening.copy(step = if (fails) RoomMoviePicker.Step.FAILED else RoomMoviePicker.Step.CONFIRM)) }
    }

    override fun useMovie(shown: RoomMoviePicker.State) {
        if (shown !== pick || shown.step != RoomMoviePicker.Step.CONFIRM) return
        val sending = shown.copy(step = RoomMoviePicker.Step.SENDING)
        pick(sending)
        after(600) { if (pick === sending) newMovie(sending.movie!!) }
    }

    /** The room takes the new movie: everyone back in the lobby, the host Ready, the others checking their copy. */
    private fun newMovie(m: Meta) {
        title = RoomMovie(m.id, m.name, m.certification, listOfNotNull(m.year?.take(4), m.genres.firstOrNull(), m.runtime), m.logo, m.background)
        finished = null; change = RoomLobby.Change.MOVIE
        seats = seats.map { it.copy(status = if (it.you) SeatStatus.READY else SeatStatus.CHECKING) }.toMutableList()
        publish()
        pick(null)
        seats.filter { !it.you }.forEachIndexed { i, p ->
            after(2500L + i * 1500) { set(p.id, SeatStatus.FILE_READY) }
            after(3500L + i * 1500) { set(p.id, SeatStatus.READY) }
        }
        after(5000) { change = null; publish() } // said once
    }

    /** As the room's own picker goes back ([RoomMoviePicker.back]). */
    override fun pickerBack() {
        val p = pick ?: return
        pick(when (p.step) {
            RoomMoviePicker.Step.INPUT -> null
            RoomMoviePicker.Step.MOVIE, RoomMoviePicker.Step.FAILED -> p.copy(step = RoomMoviePicker.Step.RESULTS)
            RoomMoviePicker.Step.UNAVAILABLE ->
                if (p.movies.isEmpty()) RoomMoviePicker.State(RoomMoviePicker.Step.INPUT, p.query) else p.copy(step = RoomMoviePicker.Step.RESULTS)
            RoomMoviePicker.Step.CHECKING, RoomMoviePicker.Step.SOURCES -> p.copy(step = RoomMoviePicker.Step.MOVIE)
            RoomMoviePicker.Step.PREPARING, RoomMoviePicker.Step.CONFIRM -> p.copy(step = RoomMoviePicker.Step.SOURCES)
            RoomMoviePicker.Step.SENDING -> p
            else -> RoomMoviePicker.State(RoomMoviePicker.Step.INPUT, p.query)
        })
    }

    override fun cancelPicker() { if (pick?.step != RoomMoviePicker.Step.SENDING) pick(null) }

    private fun stopCountdown() {
        tick++
        seconds = 0; cancelled = true; publish()
        after(4000) { cancelled = false; publish() } // the note shows once
    }

    override fun leaveRoom() { reset(); RoomUi.step(null); RoomUi.show(null) }
    override fun endRoom() = leaveRoom()
}
