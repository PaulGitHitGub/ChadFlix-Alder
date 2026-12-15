package dev.alder

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicReference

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
                socket.get()?.let { Screen.pool.execute { runCatching { it.disconnect() } } }
            }
        }
    }

internal class NotifyBudget {
    var calls = 0
        private set
    fun take(): Boolean {
        if (calls >= 10) return false
        calls++
        return true
    }
}

internal object NotifyChecks {
    private var active: Job? = null
    private val last = mutableMapOf<Int, Long>() // manifest ID hashes only, across manual and automatic batches
    private var accountBlocked: String? = null
    fun cancel() { active?.cancel(); active = null }

    fun refreshed() { accountBlocked = null }

    fun inventoryChanged(key: String) {
        Handler(Looper.getMainLooper()).post {
            val screen = NotifyMe.screen ?: return@post
            if (Profiles.active(screen)?.authKey != key) return@post
            cancel()
            accountBlocked = null
            val store = NotifyMe.store(screen)
            val list = store.list ?: return@post
            if (list.films.any { it.ready }) {
                store.write(list.copy(films = list.films.map { if (it.ready) it.copy(attempt = 0, source = null) else it }))
                screen.notifyChanged()
            }
        }
    }

    fun start(s: Screen, manual: String? = null) {
        val store = NotifyMe.store(s)
        val list = store.list ?: return s.notifyToast(R.string.notify_storage)
        val now = System.currentTimeMillis()
        val due = list.due(now, localEpochDay(now), manual)
        if (!s.resumedNow || active != null || due.isEmpty()) {
            if (manual != null) s.notifyToast(if (active != null) R.string.updates_checking else R.string.notify_later)
            return
        }
        val profile = Profiles.active(s) ?: return
        val key = profile.authKey
        if (key.isBlank() || Profiles.signedOut(s, profile.id) || accountBlocked == profile.id) {
            if (manual != null) s.notifyToast(R.string.notify_account)
            return
        }
        val inventory = Stremio.liveAddons(key)
        fun valid() = s.resumedNow && !s.isFinishing && store.current() && !Profiles.signedOut(s, profile.id) &&
            Profiles.active(s)?.let { it.id == profile.id && it.authKey == key } == true &&
            (inventory == null || Stremio.liveAddons(key) === inventory)
        val arrivals = mutableListOf<NotifyFilm>()
        val job = CoroutineScope(Dispatchers.Main.immediate).launch(start = CoroutineStart.LAZY) {
            var current: NotifyFilm? = null
            var attempted = false
            val main = Handler(Looper.getMainLooper())
            var rotated = false
            var startedFilm: NotifyFilm? = null
            val budget = NotifyBudget()
            fun save(next: NotifyList) {
                if (!valid() || !store.write(next)) throw CancellationException()
            }
            suspend fun <T> request(work: ((HttpURLConnection) -> Unit) -> T): T? {
                ensureActive()
                if (!valid()) throw CancellationException()
                val film = current ?: return null
                return try {
                    boundedProbe { opened ->
                        work { connection ->
                            opened(connection)
                            // Enqueuing on a busy pool costs no attempt. Stamp only an opened request.
                            val at = System.currentTimeMillis()
                            main.post {
                                if (current === film && valid()) {
                                    if (!attempted && manual == null) store.write(store.list!!.copy(batch = at))
                                    attempted = true
                                    startedFilm = film
                                }
                            }
                        }
                    }
                }
                catch (e: HttpError) { if (e.code == 429 || e.code == 401 || e.code == 403) throw e else null }
                catch (e: Stremio.ApiException) { throw e }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            fun record(found: Boolean?, label: String? = null) {
                val f = current ?: return
                val result = f.checked(System.currentTimeMillis(), found, label)
                save(store.list!!.replace(f, result))
                if (!f.alerted && result.unread) arrivals += result
                current = null
            }
            try {
                withTimeoutOrNull(30_000L) {
                    val tv = boundedProbe { Device.of(s.applicationContext) } ?: return@withTimeoutOrNull
                    current = due.first()
                    val addons = inventory ?: request { Stremio.probeAddons(key, it) } ?: return@withTimeoutOrNull
                    for (original in due) {
                        if (budget.calls >= 10) break
                        if (store.list!!.find(original.id) !== original) continue
                        current = original
                        if (original.needsId || original.attempt == 0L && original.day == null) {
                            val mapped = request { original.withDetails(JSONObject(Http.probe(Tmdb.notifyMovie(original.id), null, it))) }
                            if (mapped != null) {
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
                        for (index in eligible.indices) {
                            if (!budget.take()) { complete = false; break }
                            val addon = eligible[(list.rotation + index) % eligible.size]
                            val provider = addon.id.hashCode()
                            last[provider]?.let { delay(it + 2_000L - SystemClock.elapsedRealtime()) }
                            if (!rotated) { save(store.list!!.copy(rotation = (list.rotation + 1) % eligible.size)); rotated = true }
                            last[provider] = SystemClock.elapsedRealtime()
                            val answer = request { notifyAnswer(Http.probe(addon.streamUrl("movie", film.id), null, it), tv, supportsTorrentPlayback) }
                            if (answer?.hit != null) { label = s.sourceLabel(addon, answer.hit); break }
                            if (answer?.complete != true) complete = false
                        }
                        record(if (label != null) true else if (complete) false else null, label)
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (e is HttpError && e.code == 429)
                    save(store.list!!.copy(cooldown = e.retryAt ?: (System.currentTimeMillis() + SIX_HOURS)))
                else if (e is Stremio.ApiException || e is HttpError) accountBlocked = profile.id
            }
            if (startedFilm != null && startedFilm === current) record(null)
            if (valid()) {
                s.notifyChanged()
                if (arrivals.isNotEmpty()) s.nowWatchable(arrivals)
                else if (manual != null) s.notifyToast(if (accountBlocked == profile.id) R.string.notify_account
                    else if (store.list!!.find(manual)?.incomplete == true) R.string.notify_incomplete else R.string.notify_checked)
            }
        }
        active = job
        job.invokeOnCompletion { if (active === job) active = null }
        job.start()
    }
}
