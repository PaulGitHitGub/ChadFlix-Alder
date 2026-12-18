package dev.alder

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.Window

/**
 * LOOK-ONLY DEMO of Watch Together (owner, 2026-12-16): before the room server is online, Host Movie, Join Room and the lobby
 * run on a scripted fake room, so every built screen can be walked through with the remote. Nothing here talks to a network.
 *
 * It is on only in an experimental build: the app's versionName must contain "demo" (a release build never has it), and only
 * while no real room session has set [RoomUi.actions]. TO REMOVE IT: delete this file and the one line `installRoomDemo(this)`
 * in `App.onCreate` (Crashes.kt), with RoomPlayDemo.kt and everything its own removal note lists (the player's lines, the
 * Demo as Guest row and strings, the tests). Nothing else refers to it.
 *
 * Host: Watch Together on a title, Choose a Source, Use Source: the first time the room is made (Checking Source… then Creating
 * Room…) and people join, check their file and press Ready by themselves (one has a file ready but never presses Ready, so
 * Start with someone still getting ready can be tried). Each later Use Source shows another answer in turn: Watch Together Is
 * Unavailable, Rooms Are Busy (Retry makes the room), Update Required, then the room again.
 * Guest: Join Room with 5163 joins (Joined, Checking Source…, Source Ready, then the lobby); 5164 Can't Play This Movie (Leave
 * Room); 0000 Room Unavailable, 1111 Invite Expired, 2222 Room Full, 3333 You Were Removed, 4444 Watch Together Is
 * Unavailable (Retry joins), 6666 Too Many Tries, 7777 joins while the movie plays (Join at, then Paused at; Ready catches up).
 * Any other code joins like 5163.
 * Slice 4: the room opens on the lobby (faces line up as people join; the host reads out the code). At the end of
 * the countdown the player opens for the room's movie as Play on the title page does, with RoomPlayDemo's friends, chat and
 * People ([RoomPlayDemo.start], you what you are in the lobby); Movie Finished shows when the player closes (Exit or Back; End for Everyone ends the room instead). Choose Another Movie searches the app's own movie
 * search ("none" finds nothing, "fail" is Search Unavailable) and opens the real Sources list; the first file fails to load,
 * Try Again works, and Use This Movie brings everyone back to a lobby with the new movie.
 * Demo as Guest (Quick Settings, a "demo" build's row only; owner, 2026-12-17): while On you are a guest all the way. Use Source
 * opens a pretend host's room for that movie (Checking Source…, then the guest lobby as Join Room's 5163), and the room's movie
 * plays with you as a guest ([demoAsGuest], [RoomPlayDemo.start]). A room joined by code is a guest's in the player too, On or Off.
 */
/** Quick Settings › Demo as Guest. Only the demo reads it; the row is drawn in a "demo" build alone (SettingsActivity). */
internal fun demoAsGuest(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("demoGuest", false)

/**
 * App start: turns the demo on in a "demo" build, and Esc into Back there ([EscIsBack]). A top-level function (RoomDemoKt), and the version is checked first, so a
 * plain build touches neither the [RoomDemo] object nor [RoomUi].
 */
internal fun installRoomDemo(application: Application) {
    if (!Updates.mine(application).contains("demo")) return
    if (RoomUi.actions == null) RoomDemo.enable(application)
    application.registerActivityLifecycleCallbacks(EscIsBack)
}

/**
 * Demo builds only (recording on the Mac's TV emulator): Esc is the remote's Back on every screen. The key is renamed before
 * the screen sees it, so down, up, repeats and the long-press flag all arrive as Back's.
 */
private object EscIsBack : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        val real = activity.window.callback
        activity.window.callback = object : Window.Callback by real {
            override fun dispatchKeyEvent(event: KeyEvent) = real.dispatchKeyEvent(
                if (event.keyCode != KeyEvent.KEYCODE_ESCAPE) event
                else KeyEvent(event.downTime, event.eventTime, event.action, KeyEvent.KEYCODE_BACK, event.repeatCount,
                    event.metaState, event.deviceId, event.scanCode, event.flags, event.source))
        }
    }
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

internal object RoomDemo : RoomActions {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Application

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
    private var noMatch = false
    private var muted = emptySet<String>()
    private var seconds = 0
    private var cancelled = false
    private var attempts = 0 // Use Source presses, to give each its own answer
    private var lastStream: Stream? = null
    private var downOnce = true // 4444: the service is down the first time and up on Retry
    private var codes = listOf("4829", "7305", "1642", "9058")
    private var codeAt = 0
    private var late: RoomLate? = null
    private var finished: RoomFinished? = null
    private var change: RoomLobby.Change? = null
    private var pick: RoomMoviePicker.State? = null
    private var prepares = 0 // Use Source on Choose Another Movie's list: the first fails, the rest load
    private var launches = 0 // each countdown's player launch has its own token

    private fun after(ms: Long, step: () -> Unit) {
        val mine = run
        main.postDelayed({ if (mine == run) step() }, ms)
    }

    private fun reset() {
        run++; tick++; seconds = 0; cancelled = false; matching = false; noMatch = false; muted = emptySet()
        late = null; finished = null; change = null; pick(null); prepares = 0 // each room fails its first new-movie file once
        RoomPlayDemo.opening = null; RoomPlayDemo.onClosed = null // a player this room was opening but never got to is not the room's any more
    }

    private fun profile() = Profiles.active(app)

    /** Four people with names that are not the viewer's. */
    private fun pool() = listOf("Maya", "Alex", "Sam", "Priya", "Jordan", "Riley").filter { !it.equals(profile()?.name, true) }

    private fun me(status: SeatStatus, host: Boolean): Seat {
        val p = (if (host) RoomUi.host else null) ?: profile() // the host picked on Host a Watch Party!
        return Seat("me", p?.name ?: "You", p?.color ?: seatColor(1), status, host = host, you = true)
    }

    /** The palette without your colour, so nobody in the room wears it but you. */
    private fun others(): List<Int> { val mine = me(SeatStatus.JOINED, host).color; return Profiles.COLORS.filter { it != mine } }

    private fun person(n: Int, status: SeatStatus, host: Boolean = false, hold: Int? = null) =
        Seat("p$n", pool()[n], others().let { it[n % it.size] }, status, host = host, holdSeconds = hold)

    private fun publish() {
        RoomUi.show(RoomState(title.title, title.cert, title.facts, code, seats.toList(), title.logo, title.art, seconds, cancelled,
            false, null, matching, noMatch, muted, late = late, finished = finished, change = change))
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
        if (demoAsGuest(app)) { // Host Movie as a guest: a pretend host made the room for this movie
            reset(); host = false; lastStream = stream // the file picked here is the one this TV plays
            RoomUi.step(RoomStep.CHECKING)
            after(1500) { enter("5163", titled(stream)) }
            return
        }
        reset(); host = true; lastStream = stream
        val answer = attempts++ % 4 // 0 the room is made, then: unavailable, busy, update
        RoomUi.step(RoomStep.CHECKING)
        after(1500) {
            RoomUi.step(RoomStep.CREATING)
            after(1500) {
                when (answer) {
                    1 -> RoomUi.step(RoomStep.UNAVAILABLE)
                    2 -> RoomUi.step(RoomStep.BUSY)
                    3 -> RoomUi.step(RoomStep.UPDATE)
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

    /** The title Watch Together was pressed on, with the picked source's quality. */
    private fun titled(stream: Stream) = RoomUi.movie?.let { m ->
        val quality = listOfNotNull(heightLabel(stream.height)?.let { "$it ${app.getString(stream.releaseType)}" }, stream.videoFormat)
        RoomMovie(m.id, m.title, m.cert, m.facts + quality, m.logo, m.art)
    } ?: title

    private fun openRoom(stream: Stream) {
        title = titled(stream)
        code = "5163"
        seats = mutableListOf(me(SeatStatus.READY, host = true))
        publish()
        RoomUi.step(null) // the file list opens the lobby now that the room has a state
        // The room fills: each person joins, checks the file and presses Ready; Jordan has a copy ready and doesn't press Ready.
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
        after(12000) { set("p4", SeatStatus.FILE_READY) }
        after(14000) { set("p2", SeatStatus.RECONNECTING, 24) } // a dropped TV: its seat is held for a while
        after(20000) { set("p2", SeatStatus.READY) }
    }

    override fun chooseAnotherFile() {} // the list is not part of the demo

    override fun start(shown: RoomState) = countdown()

    override fun cancelStart(shown: RoomState) = stopCountdown()

    override fun remove(id: String) {
        seats.removeAll { it.id == id }
        code = codes[codeAt++ % codes.size] // the room code changes
        publish()
    }

    override fun audioAndSubtitles() {} // the player's menu is a later slice

    // ---------------------------------------------------------------- guest

    override fun join(code: String) {
        reset(); host = false; lastStream = null // a guest by code picked no file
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

    private fun enter(joined: String, movie: RoomMovie = RoomMovie("tt0816692", "Interstellar", "PG-13", listOf("2014", "Adventure", "2h 49m", "4K Blu-ray", "Dolby Vision"), null, null)) {
        this.code = joined
        title = movie
        seats = mutableListOf(person(0, SeatStatus.READY, host = true), me(SeatStatus.JOINED, host = false),
            person(1, SeatStatus.FILE_READY), person(2, SeatStatus.READY))
        matching = true; noMatch = false
        publish()
        RoomUi.step(null) // Join Room opens the lobby: the file match is that page until the file is ready
        after(1500) { set("me", SeatStatus.CHECKING) }
        after(3500) { if (joined == "5164") { noMatch = true; publish() } else matchWorks(joined == "7777") }
        after(6000) { set("p1", SeatStatus.READY) }
    }

    private fun matchWorks(lateJoin: Boolean = false) {
        set("me", SeatStatus.FILE_READY) // Source Ready
        after(2500) { matching = false; if (lateJoin) playing(4_360_000L) else publish() } // then the lobby: press Ready
    }

    /** 7777: the movie is under way. The group's place moves on each second; the host pauses for a while, then plays. */
    private fun playing(at: Long, second: Int = 0) {
        val paused = second in 8 until 14
        late = RoomLate(at, paused)
        publish()
        after(1000) { if (late != null) playing(if (paused) at else at + 1000, second + 1) }
    }

    override fun toggleReady(shown: RoomState) {
        val mine = seats.firstOrNull { it.you } ?: return
        if (seconds > 0) { // Not Ready on the countdown: the start is stopped
            stopCountdown()
            set("me", SeatStatus.FILE_READY)
            return
        }
        if (late != null) { set("me", SeatStatus.READY); after(4000) { late = null; movieOver() }; return } // Catching Up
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
        val from = (ROOM_COUNTDOWN_MS / 1000).toInt()
        seconds = from; cancelled = false; publish()
        for (i in 1..from) after(i * 1000L) { if (mine == tick) { seconds = from - i; publish(); if (i == from) playMovie() } }
    }

    /** The countdown is over: the player opens as Play does, in the fake room, in the lobby's role; when it closes the room's
     *  movie is finished, or the room is gone if the pretend host ended it (Room Closed). */
    private fun playMovie() {
        RoomPlayDemo.lobbyHost = host
        RoomPlayDemo.onClosed = { ended -> if (ended) leaveRoom() else movieOver() }
        val token = "${title.id}#${++launches}" // this launch only: no other Play's intent has it, so any other is an ordinary movie
        RoomPlayDemo.opening = token
        app.startActivity(playIntent(app, title).putExtra("demoRoom", token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The intent Play on the title page starts (DetailsActivity.openSources), for the room's [movie], from the beginning as a new
     *  room plays ("Playback starts at the beginning."), never the viewer's own saved place. The file picked on this TV plays, alone
     *  (the TV played its own Best Match, 2026-12-18): if it fails the player offers the list, with no next source to move to. A
     *  guest who joined by code, or a movie chosen later (Choose Another Movie's pick is not kept), finds its own. */
    private fun playIntent(context: Context, movie: RoomMovie): Intent {
        val file = lastStream
        return Intent(context, if (file != null) PlayerActivity::class.java else newPlayerScreen(Settings.alwaysList(context)))
            .putExtra("type", "movie").putExtra("id", movie.id).putExtra("videoId", movie.id).putExtra("name", movie.title)
            .putExtra("background", movie.art).putExtra("logo", movie.logo).putExtra("startOver", true)
            .apply { if (file != null) putExtra("sources", org.json.JSONArray(listOf(file.toJson())).toString()) }
    }

    private fun movieOver() {
        finished = RoomFinished(9, reactions = listOf(2 to 14, 1 to 9, 5 to 6, 3 to 4)) // Laugh, Love, Applause, Surprised
        change = null
        seats = seats.map { it.copy(status = SeatStatus.JOINED) }.toMutableList()
        publish()
    }

    // ---------------------------------------------------------------- Choose Another Movie (the host, on Movie Finished)

    private val search by lazy { RoomMoviePicker.catalogue(app) }

    private var searching: java.util.concurrent.Future<*>? = null // the search still out, stopped once the picker moves on

    private fun pick(next: RoomMoviePicker.State?) {
        if (next?.step != RoomMoviePicker.Step.SEARCHING) { searching?.cancel(true); searching = null }
        pick = next; RoomUi.pick(next)
    }

    override fun chooseAnotherMovie() { if (host && finished != null) pick(RoomMoviePicker.State(RoomMoviePicker.Step.INPUT)) }

    override fun findMovie(query: String) {
        if (pick == null) return
        searching?.cancel(true) // a new search replaces the one still out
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
            else -> searching = search.start(loading.query) { answer(it) }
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
        finished = null; change = RoomLobby.Change.MOVIE; lastStream = null // the file picked was for the last movie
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

    override fun leaveRoom() { reset(); RoomUi.host = null; RoomUi.step(null); RoomUi.show(null) }
    override fun endRoom() = leaveRoom()
}
