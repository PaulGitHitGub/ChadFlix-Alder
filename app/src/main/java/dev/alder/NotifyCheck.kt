package dev.alder

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext

internal fun NotifyFilm.withDetails(j: JSONObject): NotifyFilm {
    val mapped = j.text("imdb_id")?.takeIf(imdbMovie::matches)
    val alias = j.optInt("id").takeIf { it > 0 }?.let { "tmdb:$it" }
    if (if (needsId) alias != id else mapped != id) return this
    val date = j.optJSONObject("release_dates")?.optJSONArray("results").objects()
        .firstOrNull { it.text("iso_3166_1") == "US" }?.optJSONArray("release_dates").objects()
        .filter { it.optInt("type") == 4 }.mapNotNull { epochDay(it.optString("release_date")) }.minOrNull()
    val title = j.text("title")?.takeUnless { "://" in it }?.take(240)
    return copy(id = mapped ?: id, tmdb = alias, name = title ?: name, day = date ?: day,
        year = year ?: j.text("release_date")?.take(4)?.toIntOrNull()?.toString(),
        path = path ?: notifyPoster("https://image.tmdb.org/t/p/w342" + j.text("poster_path")))
}

// Cancel even trickling responses. Disconnect may block on Android, so never do it on Back's thread.
internal suspend fun <T> boundedProbe(work: ((HttpURLConnection) -> Unit) -> T): T? =
    withTimeoutOrNull(8_000L) {
        suspendCancellableCoroutine { continuation ->
            val socket = AtomicReference<HttpURLConnection>()
            val task = Screen.pool.submit {
                continuation.resumeWith(runCatching {
                    work { connection ->
                        socket.set(connection)
                        if (!continuation.isActive) { connection.disconnect(); throw CancellationException() }
                    }
                })
            }
            continuation.invokeOnCancellation {
                task.cancel(true)
                socket.get()?.let { Dispatchers.IO.dispatch(EmptyCoroutineContext) { runCatching { it.disconnect() } } }
            }
        }
    }

/** An aired episode no add-on has is asked for until this long after its air date, as long as an alert is kept. */
private const val PENDING_DAYS = 30L
/** From this many days after its air date any playable copy counts, camera and screener ones aside: TV is often only ever HDTV. */
private const val ANY_COPY_DAYS = 2L
/** A week after its air date a never-found episode is asked once a day, as films are. */
private const val SLOW_DAYS = 7L
/** TMDB named no length: a short episode's, so the good-copy size floor doesn't turn a real copy away. */
private const val EPISODE_MIN = 20

internal class NotifyBudget {
    var calls = 0
        private set
    val left get() = 10 - calls
    fun take(): Boolean {
        if (left <= 0) return false
        calls++
        return true
    }
}

internal object NotifyChecks {
    private var active: Job? = null
    // Some HTTP stacks hold a read lock until timeout. Never wait on it or overlap a second probe.
    private val inFlight = AtomicBoolean()
    private val last = mutableMapOf<Int, Long>() // manifest ID hashes only, across manual and automatic batches
    private var accountBlocked: String? = null
    private var episodes: Job? = null
    private val turn = Mutex() // the film and episode checks ask one at a time

    /** Two seconds between requests to one add-on, whichever check made the last. Only inside [turn]. */
    private suspend fun space(provider: Int?) {
        provider ?: return
        last[provider]?.let { delay(it + 2_000L - SystemClock.elapsedRealtime()) }
        last[provider] = SystemClock.elapsedRealtime()
    }
    fun cancel() { active?.cancel(); active = null; episodes?.cancel(); episodes = null }

    /** The screen in front now: a check begun on My Lists can end over a list opened from it. No banner in between ([NotifyMe.turning]). */
    private fun tell(found: List<NotifyFilm>) {
        val on = NotifyMe.screen ?: return
        on.notifyChecked()
        if (found.isNotEmpty() && !NotifyMe.turning) on.nowWatchable(found)
    }

    // My Lists has just refreshed the profile's library; never fetch it here. An aired episode alerts once the profile's
    // own add-ons have a good copy, the rule a film out at home goes by; with no add-on to ask, on its air date.
    fun startEpisodes(s: Screen, profile: Profile, library: List<JSONObject>) {
        if (!s.resumedNow || episodes?.isActive == true) return
        val prefs = s.getSharedPreferences("settings", 0)
        val now = System.currentTimeMillis()
        val batch = "$NOTIFY_KEY:batch@${profile.id}"
        val cursor = "$NOTIFY_KEY:cursor@${profile.id}"
        val store = NotifyMe.store(s, "$NOTIFY_KEY@${profile.id}")
        val snapshot = store.list ?: return
        val followed = snapshot.shows.any { !it.muted }
        if (!episodeCheckDue(prefs, profile.id, now, followed) || !followed && library.isEmpty()) return
        val automatic = prefs.getBoolean("$EPISODE_ALERTS@${profile.id}", true)
        fun current() = snapshot.shows == store.list?.shows && prefs.getBoolean("$EPISODE_ALERTS@${profile.id}", true) == automatic
        fun valid() = NotifyMe.screen != null && !s.isFinishing && store.current() && current() &&
            Profiles.active(s)?.let { it.id == profile.id && it.authKey == profile.authKey } == true &&
            !Profiles.signedOut(s, profile.id)
        if (!valid()) return
        episodes = CoroutineScope(Dispatchers.Main.immediate).launch {
            val shows = withContext(Dispatchers.IO) { snapshot.targets(library, automatic, now) }
            if (!valid() || shows.isEmpty()) return@launch
            val start = prefs.getInt(cursor, 0).coerceIn(0, shows.lastIndex)
            val count = minOf(TV_BATCH, shows.size)
            prefs.edit().putLong(batch, now).putInt(cursor, (start + count) % shows.size).apply()
            val today = java.time.LocalDate.ofEpochDay(localEpochDay(now))
            val window = ReleaseWindow(today.minusDays(6))
            val releases = TvReleases { isActive && current() }
            val arrivals = mutableListOf<TvEpisode>()
            for (i in 0 until count) {
                if (!valid()) return@launch
                val show = shows[(start + i) % shows.size]
                arrivals += withContext(Dispatchers.IO) {
                    runCatching { releases.episodes(show.id, window).filter(show::accepts) }.getOrDefault(emptyList())
                }
            }
            if (!valid()) return@launch
            fun save(next: NotifyList) {
                if (!valid() || next != store.list && !store.write(next)) throw CancellationException()
            }
            val list = store.list ?: return@launch
            // New finds join the ones still waiting. One no longer wanted (watched, muted, too old) is dropped quietly.
            val found = list.withEpisodes(arrivals, now)
            val fresh = found.episodes.filter { it.at == now }.map { it.episode }
            val waiting = (list.pending + fresh.filter { e -> list.pending.none { it.episode.key == e.key } }.map { EpisodeNotice(it, 0) })
                .filter { p ->
                    val e = p.episode
                    today.toEpochDay() - e.day.toEpochDay() <= PENDING_DAYS && found.episodes.none { it.episode.key == e.key && it.at != now } &&
                        list.shows.none { it.muted && it.matches(e.show, "tmdb:${e.tmdb}") } &&
                        shows.any { (it.id == e.show || it.id == "tmdb:${e.tmdb}") && it.awaits(e) }
                }
            save(found.copy(episodes = found.episodes.filter { it.at != now }, pending = waiting))
            val alerts = mutableListOf<NotifyFilm>()
            withTimeoutOrNull(30_000L) { askEpisodes(s, profile, store, waiting.sortedBy { it.at }, ::valid, alerts) }
            if (valid() && alerts.isNotEmpty()) tell(alerts)
        }
    }

    /** At most [NotifyBudget]'s requests, one at a time and two seconds apart to one add-on; the rest wait for the next check. */
    private suspend fun askEpisodes(s: Screen, profile: Profile, store: NotifyStore, waiting: List<EpisodeNotice>,
                                    valid: () -> Boolean, alerts: MutableList<NotifyFilm>) {
        val key = profile.authKey
        val now = System.currentTimeMillis()
        if (waiting.isEmpty() || accountBlocked == profile.id || store.list!!.cooldown - now in 1..MAX_RETRY) return
        fun save(next: NotifyList) {
            if (!valid() || !store.write(next)) throw CancellationException()
        }
        suspend fun <T> request(provider: Int? = null, work: ((HttpURLConnection) -> Unit) -> T): T? = turn.withLock {
            space(provider)
            while (inFlight.get()) delay(100)
            if (!valid()) throw CancellationException()
            boundedProbe { opened ->
                if (!inFlight.compareAndSet(false, true)) return@boundedProbe null
                try { work(opened) } finally { inFlight.set(false) }
            }
        }
        val addons = try {
            if (key.isBlank()) emptyList() else Stremio.liveAddons(key) ?: request { Stremio.probeAddons(key, it) } ?: return
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (e is HttpError && e.code == 429) save(store.list!!.copy(cooldown = e.retryAt ?: (now + SIX_HOURS)))
            else if (e is Stremio.ApiException || e is HttpError) accountBlocked = profile.id
            return
        }
        val tv = boundedProbe { Device.of(s.applicationContext) } ?: return
        val budget = NotifyBudget()
        val denied = mutableSetOf<Int>()
        fun slotOf(addon: Addon) = 31 * addon.id.hashCode() + addons.indexOf(addon)
        fun open(slot: Int) = slot !in denied && (store.list!!.retries[slot] ?: 0L) - System.currentTimeMillis() !in 1..MAX_RETRY
        for (p in waiting) {
            val e = p.episode
            val age = localEpochDay(System.currentTimeMillis()) - e.day.toEpochDay()
            if (age >= SLOW_DAYS && System.currentTimeMillis() - p.at in 0 until CinemaOnly.DAY_MS) continue
            val video = "${e.show}:${e.season}:${e.number}"
            // A show with no IMDb id goes by its air date: add-ons can't answer a TMDB one.
            val eligible = if (!imdbMovie.matches(e.show)) emptyList() else
                addons.filter { it.notifyEligible(video, "series") }.distinctBy { it.transportUrl }
            // Never asked in part for want of requests, unless it is the check's first: the next check has all ten again.
            if (budget.calls > 0 && eligible.count { open(slotOf(it)) } > budget.left) continue
            var found = eligible.isEmpty() // no add-on to ask: the air date is the news
            var asked = false
            val first = if (eligible.isEmpty()) 0 else p.next % eligible.size
            var passed = 0 // add-ons gone past, so more than ten are all reached over later checks
            for (index in eligible.indices) {
                if (found) break
                val addon = eligible[(first + index) % eligible.size]
                val slot = slotOf(addon)
                if (!open(slot)) { passed++; continue }
                if (!budget.take()) break
                passed++
                asked = true
                // Saved before the answer: the 30 s limit can cut here, and the next check must go on past the slow ones.
                store.list!!.let { l -> save(l.copy(pending = l.pending.map {
                    if (it.episode.key == e.key) p.copy(at = System.currentTimeMillis(), next = (first + passed) % eligible.size) else it
                })) }
                try {
                    val answer = request(addon.id.hashCode()) { notifyAnswer(Http.probe(addon.streamUrl("series", video), null, it), tv,
                        supportsTorrentPlayback, e.runtime.takeIf { r -> r > 0 } ?: EPISODE_MIN, any = age >= ANY_COPY_DAYS) }
                    if (answer == null) denied += slot else found = answer.hit != null
                } catch (x: CancellationException) { throw x }
                catch (x: java.net.SocketTimeoutException) { denied += slot }
                catch (x: HttpError) {
                    if (x.code == 401 || x.code == 403) denied += slot
                    if (x.code == 429) {
                        val at = System.currentTimeMillis()
                        val retries = store.list!!.retries.filterValues { it - at in 1..MAX_RETRY }
                        save(store.list!!.copy(retries = retries + (slot to (x.retryAt ?: (at + SIX_HOURS)))))
                    }
                } catch (_: Exception) {}
            }
            val list = store.list!!
            val others = list.pending.filter { it.episode.key != e.key }
            if (found) {
                val at = System.currentTimeMillis()
                val next = list.withEpisodes(listOf(e), at).copy(pending = others)
                save(next)
                val card = next.episodes.filter { it.episode.key == e.key && it.at == at }.map { it.card() }
                NotifyLog.add(store, card) // the center's history, with the save: the bell never counts what it can't show
                alerts += card
            } else if (asked) save(list.copy(pending = others +
                p.copy(at = System.currentTimeMillis(), next = (first + passed) % eligible.size)))
        }
    }

    fun refreshed() { accountBlocked = null }

    fun inventoryChanged(key: String) {
        Handler(Looper.getMainLooper()).post {
            val screen = NotifyMe.screen ?: return@post
            if (Profiles.active(screen)?.authKey != key) return@post
            cancel()
            accountBlocked = null
            val store = NotifyMe.store(screen)
            val list = store.list ?: return@post
            if (list.cooldown != 0L || list.retries.isNotEmpty() || list.films.any { it.ready }) {
                store.write(list.copy(cooldown = 0, retries = emptyMap(), films = list.films.map { if (it.ready) it.copy(attempt = 0, source = null) else it }))
                screen.notifyChanged()
            }
        }
    }

    /** [turned]: the title page of [manual] turned to Play while it waited. Asked even if just checked, and remembered. */
    @JvmOverloads fun start(s: Screen, manual: String? = null, turned: Boolean = false) {
        val store = NotifyMe.store(s)
        val list = store.list ?: return s.notifyToast(R.string.notify_storage)
        val now = System.currentTimeMillis()
        val due = list.due(now, localEpochDay(now), manual, turned)
        // A probe still unwinding after its check gave up; one the episode check is making now is waited for in [turn].
        if (!s.resumedNow || active != null || inFlight.get() && !turn.isLocked || due.isEmpty()) return
        val profile = Profiles.active(s) ?: return
        val key = profile.authKey
        if (key.isBlank() || Profiles.signedOut(s, profile.id) || accountBlocked == profile.id) return
        val inventory = Stremio.liveAddons(key)
        fun valid() = NotifyMe.screen != null && !s.isFinishing && store.current() && !Profiles.signedOut(s, profile.id) &&
            Profiles.active(s)?.let { it.id == profile.id && it.authKey == key } == true &&
            (inventory == null || Stremio.liveAddons(key)?.let { Stremio.sameAddons(it, inventory) } == true)
        val arrivals = mutableListOf<NotifyFilm>()
        val job = CoroutineScope(Dispatchers.Main.immediate).launch(start = CoroutineStart.LAZY) {
            var current: NotifyFilm? = null
            var attempted = false
            val denied = mutableSetOf<Int>()
            var rotated = false
            var startedFilm: NotifyFilm? = null
            val budget = NotifyBudget()
            fun save(next: NotifyList) {
                if (!valid() || !store.write(next)) throw CancellationException()
            }
            suspend fun <T> request(slot: Int? = null, provider: Int? = null, work: ((HttpURLConnection) -> Unit) -> T): T? {
                // A timed-out socket may still be unwinding. The outer 30 s deadline includes this wait.
                while (inFlight.get()) delay(100)
                ensureActive()
                if (!valid()) throw CancellationException()
                val film = current // null only for the Stremio account inventory
                val openedAt = AtomicLong()
                return try {
                    turn.withLock {
                        space(provider)
                        while (inFlight.get()) delay(100)
                        boundedProbe { opened ->
                            if (!inFlight.compareAndSet(false, true)) return@boundedProbe null
                            try {
                                work { connection ->
                                    opened(connection)
                                    openedAt.set(System.currentTimeMillis())
                                }
                            } finally { inFlight.set(false) }
                        }
                    }.also { if (it == null && slot != null) denied += slot }
                } catch (e: java.net.SocketTimeoutException) {
                    if (slot != null) denied += slot
                    null
                } catch (e: HttpError) {
                    if (film == null && (e.code == 401 || e.code == 403 || e.code == 429)) throw e
                    if (slot != null) {
                        if (e.code == 401 || e.code == 403) denied += slot
                        if (e.code == 429) {
                            val now = System.currentTimeMillis()
                            val retries = store.list!!.retries.filterValues { it - now in 1..MAX_RETRY }
                            save(store.list!!.copy(retries = retries + (slot to (e.retryAt ?: (now + SIX_HOURS)))))
                        }
                    }
                    null
                } catch (e: Stremio.ApiException) { throw e }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
                finally {
                    // Main continuation, including timeout. A queued task that never opened costs nothing.
                    val at = openedAt.get()
                    if (at != 0L && valid()) {
                        if (!attempted && manual == null) save(store.list!!.copy(batch = at))
                        attempted = true
                        startedFilm = film
                    }
                }
            }
            fun record(found: Boolean?, label: String? = null, quality: String? = null) {
                val f = current ?: return
                val result = f.checked(System.currentTimeMillis(), found, label, quality).let { if (turned) it.copy(turned = true) else it }
                save(store.list!!.replace(f, result))
                if (!f.alerted && result.unread) {
                    arrivals += result
                    NotifyLog.add(store, listOf(result)) // now, not at the end: a check cut short keeps what it found
                }
                current = null
            }
            try {
                withTimeoutOrNull(30_000L) {
                    val tv = boundedProbe { Device.of(s.applicationContext) } ?: return@withTimeoutOrNull
                    val addons = inventory ?: request { Stremio.probeAddons(key, it) } ?: return@withTimeoutOrNull
                    for (original in due) {
                        if (budget.calls >= 10) break
                        if (store.list!!.find(original.id) !== original) continue
                        current = original
                        // ChadFlix: a film saved without TMDB's poster asks for it again (its name and date refresh too), at most
                        // weekly once TMDB has answered without one. An answer that changes nothing writes nothing.
                        val askPoster = original.path == null && System.currentTimeMillis() - original.posterAsked !in 0 until NotifyFilm.POSTER_RETRY
                        if (original.needsId || askPoster || original.attempt == 0L && original.day == null) {
                            val mapped = request { original.withDetails(JSONObject(Http.probe(Tmdb.notifyMovie(original.id), null, it))) }
                                ?.let { if (it.path == null) it.copy(posterAsked = System.currentTimeMillis()) else it }
                            if (mapped != null && mapped != original) {
                                val merged = store.list!!.resolve(original, mapped)
                                save(merged)
                                current = merged.find(mapped.id)
                                if (startedFilm === original) startedFilm = current
                                if (current !== mapped) { current = null; continue }
                            }
                        }
                        val film = current ?: continue
                        if (film.needsId) { record(null); continue }
                        val eligible = addons.filter { it.notifyEligible(film.id) }.distinctBy { it.transportUrl }
                        var complete = eligible.isNotEmpty()
                        var label: String? = null
                        var quality: String? = null
                        // The in-theaters verdict's rule (owner 2026-12-19): this many release groups agreeing, sizes over this runtime.
                        val (need, runtime) = CinemaOnly.goodRule(film.id)
                        val groups = HashSet<String>()
                        for (index in eligible.indices) {
                            val addon = eligible[(list.rotation + index) % eligible.size]
                            // Numeric installation slot distinguishes duplicate manifests without retaining addresses.
                            val slot = 31 * addon.id.hashCode() + addons.indexOf(addon)
                            val until = store.list!!.retries[slot] ?: 0L
                            if (slot in denied || until - System.currentTimeMillis() in 1..MAX_RETRY) {
                                complete = false
                                continue
                            }
                            if (!budget.take()) { complete = false; break }
                            if (!rotated) { save(store.list!!.copy(rotation = (list.rotation + 1) % eligible.size)); rotated = true }
                            val answer = request(slot, addon.id.hashCode()) { notifyAnswer(Http.probe(addon.streamUrl("movie", film.id), null, it), tv, supportsTorrentPlayback, runtime) }
                            if (answer?.hit != null && label == null) { label = s.sourceLabel(addon, answer.hit); quality = s.sourceTier(answer.hit) }
                            answer?.groups?.let(groups::addAll)
                            if (groups.size >= need) break
                            if (answer?.complete != true) complete = false
                        }
                        if (eligible.isNotEmpty() && startedFilm !== film) { current = null; continue }
                        val found = groups.size >= need
                        record(if (found) true else if (complete) false else null, label.takeIf { found }, quality.takeIf { found })
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is HttpError && e.code == 429)
                    save(store.list!!.copy(cooldown = e.retryAt ?: (System.currentTimeMillis() + SIX_HOURS)))
                else if (e is Stremio.ApiException || e is HttpError) accountBlocked = profile.id
            }
            if (startedFilm != null && startedFilm === current) record(null)
            if (valid()) tell(arrivals)
        }
        active = job
        job.invokeOnCompletion { if (active === job) active = null }
        job.start()
    }
}
