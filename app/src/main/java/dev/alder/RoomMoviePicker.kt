package dev.alder

import android.content.Context
import android.os.Handler
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** A local draft. Only the matching TITLE transfers its paused decoder to the next lobby. */
internal class RoomMoviePicker(
    private val owner: RoomExit, private val from: RoomExit.State, private val search: Search,
    private val discard: () -> Unit
) {
    enum class Step { INPUT, SEARCHING, EMPTY, UNAVAILABLE, RESULTS, MOVIE, CHECKING, SOURCES, PREPARING, FAILED, CONFIRM, SENDING }
    data class State(val step: Step, val query: String = "", val movies: List<Meta> = emptyList(), val focus: Int = 0) {
        val movie get() = movies.getOrNull(focus)
    }

    fun interface Search {
        /** Complete on the main loop. A null result means unavailable. */
        fun start(query: String, done: (List<Meta>?) -> Unit): Future<*>
    }

    companion object {
        fun catalogue(context: Context): Search {
            val app = context.applicationContext
            val main = Handler(app.mainLooper)
            return Search { query, done ->
                Screen.pool.submit {
                    val movies = runCatching {
                        val profile = requireNotNull(Profiles.active(app))
                        val addons = Stremio.searchAddons(profile.authKey)
                        val tasks = addons.map { addon -> Callable { runCatching { addon.search(query) }.getOrNull() } }
                        val answers = TitleSearch.searchPool.invokeAll(tasks, TitleSearch.SEARCH_WAIT, TimeUnit.MILLISECONDS)
                            .map { if (it.isCancelled) null else it.get() }.toTypedArray()
                        results(answers, query)
                    }.getOrNull()
                    main.post { done(movies) }
                }
            }
        }

        fun results(answers: Array<List<Meta>?>, query: String): List<Meta>? {
            if (answers.isNotEmpty() && answers.all { it == null }) return null
            val year = LocalDate.now().year
            val ranked = TitleSearch.ranked(answers, query).filter {
                RoomWire.movie.matches(it.id) && (it.year?.take(4)?.toIntOrNull() ?: year) <= year &&
                    !CinemaOnly.slated(it.id)
            }
            return searchMovies(ranked, null, TitleSearch.PER_TYPE)
        }
    }

    var state = State(Step.INPUT)
        private set
    private var job: Future<*>? = null
    private var command: Long? = null
    private var duration = 0L
    private var salt = ""
    private var check = ""

    fun valid(lobby: RoomLobby) = lobby.you.host && lobby.mode == "finished" &&
        from.lobby?.let { it.g == lobby.g && it.rev == lobby.rev && it.term == lobby.term } == true

    private fun current(shown: State) = owner.picker === this && shown === state
    private fun show(next: State) {
        state = next
        owner.refresh()
    }

    fun find(query: String) {
        if (owner.picker !== this || state.step > Step.RESULTS || query.isBlank()) return
        job?.cancel(true)
        val loading = State(Step.SEARCHING, query.trim())
        show(loading)
        if (!current(loading)) return
        job = search.start(loading.query) { movies ->
            if (!current(loading)) return@start
            job = null
            val step = if (movies == null) Step.UNAVAILABLE else if (movies.isEmpty()) Step.EMPTY else Step.RESULTS
            show(loading.copy(step = step, movies = movies.orEmpty()))
        }
        limit(loading)
    }

    private fun limit(loading: State) {
        owner.session.later(30000) {
            if (current(loading)) {
                job?.cancel(true)
                show(loading.copy(step = Step.UNAVAILABLE))
            }
        }
    }

    fun select(shown: State, index: Int) {
        if (current(shown) && shown.step == Step.RESULTS && index in shown.movies.indices)
            show(shown.copy(step = Step.MOVIE, focus = index))
    }

    fun sources(shown: State) {
        if (!current(shown) || shown.step != Step.MOVIE) return
        val movie = shown.movie!!
        val year = movie.year?.take(4)?.toIntOrNull()
        // As on Details, ask for missing recent release dates only for the selected movie.
        if (!CinemaOnly.waitsForDates(movie.id, year)) return dated(shown)
        val checking = shown.copy(step = Step.CHECKING)
        show(checking)
        if (!current(checking)) return
        job = Screen.pool.submit {
            val known = runCatching { CinemaOnly.dates(movie.id, year) }.getOrNull() != null
            owner.session.loop.post(0) {
                if (!current(checking)) return@post
                job = null
                if (known) dated(checking) else show(checking.copy(step = Step.UNAVAILABLE))
            }
        }
        limit(checking)
    }

    private fun dated(shown: State) {
        val movie = shown.movie!!
        if (!CinemaOnly.slated(movie.id) && !CinemaOnly.hides(movie.id)) return show(shown.copy(step = Step.SOURCES))
        val available = shown.movies - movie
        show(State(if (available.isEmpty()) Step.EMPTY else Step.RESULTS, shown.query, available))
    }

    /** Capture this exact state before opening a source. Never reuse the callback for a retry. */
    fun prepare(shown: State): State? {
        if (!current(shown) || shown.step != Step.SOURCES && shown.step != Step.FAILED) return null
        val opening = shown.copy(step = Step.PREPARING)
        show(opening)
        owner.session.later(60000) { failed(opening) }
        return opening.takeIf { current(it) }
    }

    fun failed(opening: State) {
        if (!current(opening) || opening.step != Step.PREPARING) return
        discard()
        show(opening.copy(step = Step.FAILED))
    }

    fun prepared(opening: State, duration: Long, salt: String, check: String) {
        if (!current(opening) || opening.step != Step.PREPARING) return
        if (!RoomWire.validFile(opening.movie!!.id, duration, salt, check)) return failed(opening)
        this.duration = duration
        this.salt = salt
        this.check = check
        show(opening.copy(step = Step.CONFIRM))
    }

    fun confirm(shown: State) {
        if (!current(shown) || shown.step != Step.CONFIRM) return
        command = owner.chooseMovie(from, shown.movie!!.id, duration, salt, check) ?: return
        show(shown.copy(step = Step.SENDING))
    }

    // A later requested snapshot still has the old generation. No commit took place.
    fun snapshot(id: Long) {
        command?.takeIf { it < id }?.let(::rejected)
    }

    fun rejected(id: Long) {
        if (id == command) {
            command = null
            discard()
            show(state.copy(step = Step.FAILED))
        }
    }

    fun back() {
        if (!current(state)) return
        when (state.step) {
            Step.INPUT -> owner.cancelPicker()
            Step.MOVIE, Step.FAILED -> show(state.copy(step = Step.RESULTS))
            Step.UNAVAILABLE -> show(if (state.movies.isEmpty()) State(Step.INPUT, state.query) else state.copy(step = Step.RESULTS))
            Step.CHECKING, Step.SOURCES -> {
                job?.cancel(true)
                show(state.copy(step = Step.MOVIE))
            }
            Step.PREPARING, Step.CONFIRM -> {
                discard()
                show(state.copy(step = Step.SOURCES))
            }
            Step.SENDING -> owner.askLeave()
            else -> {
                job?.cancel(true)
                show(State(Step.INPUT, state.query))
            }
        }
    }

    fun close(title: JSONObject?): Boolean {
        job?.cancel(true)
        if (title != null && command != null && title.getLong("g") == from.lobby!!.g + 1 &&
            title.getString("movie") == state.movie!!.id && title.getLong("duration") == duration &&
            title.getString("salt") == salt && title.getString("check") == check) return true
        if (state.step == Step.PREPARING || state.step == Step.CONFIRM || state.step == Step.SENDING) discard()
        return false
    }
}
