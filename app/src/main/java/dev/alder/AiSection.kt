package dev.alder

import android.os.Handler
import java.net.HttpURLConnection
import java.util.concurrent.ExecutorService

internal const val AI_SEARCH_WAIT = 60_000
/** A row kept to one type reads on by itself past this many pages with none of that type, then waits to be asked. */
internal const val AI_KEPT_HOPS = 4

/**
 * A BingeCat row. Skip counts provider slots, even when a repeat didn't get another card. [only]: the one type an "all"
 * catalog's row keeps while Ask AI's switch is on Movies or Shows; the rest still page it on.
 */
internal class AiSection(val catalog: Addon.Catalog, val only: String? = null) {
    private val seen = mutableSetOf<Pair<String, String>>()
    private var skip = 0
    var more = true
        private set
    var count = 0
        private set
    val label get() = if (more && count > 0) "$count+" else "$count"
    /** Kept to one type with none of it yet, but more pages to read: the row offers to keep looking. */
    val keepsLooking get() = only != null && more && failure == null
    var failure: Failure? = null
        private set

    fun append(page: List<Meta>, slots: Int = page.size): List<Meta> {
        skip += slots
        val added = page.filter { seen.add(it.type to it.id) }
        // A short page can still have a successor. An ignored skip repeats a page.
        more = catalog.pages && slots > 0 && added.isNotEmpty()
        return added.filter { only == null || it.type == only }.also { count += it.size }
    }

    private var cancelRequest: (() -> Unit)? = null
    val loading get() = cancelRequest != null
    fun cancel() = cancelRequest?.invoke()

    /**
     * One active request per section, under one [AI_SEARCH_WAIT]. Retire its callback before disconnecting off the UI
     * thread. A row kept to one type ([only]) whose page kept nothing reads the next itself, up to [AI_KEPT_HOPS] more;
     * past that [done] hears of an empty page while [more] remains, and the row offers to keep looking.
     */
    fun load(main: Handler, pool: ExecutorService, prompt: String, done: (List<Meta>) -> Unit) {
        if (loading || !more) return
        failure = null
        val connection = java.util.concurrent.atomic.AtomicReference<HttpURLConnection>()
        var task: java.util.concurrent.Future<*>? = null
        lateinit var cancelPage: () -> Unit
        val timeout = Runnable {
            cancel()
            failure = Failure.TIMEOUT
            done(emptyList())
        }
        fun read(hops: Int) {
            val offset = skip
            task = pool.submit {
                val answer = runCatching {
                    catalog.addon.aiPage(catalog, prompt, offset) {
                        connection.set(it)
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    }.let { it.metas() to it.size }
                }
                main.post {
                    if (cancelRequest !== cancelPage) return@post
                    failure = answer.exceptionOrNull()?.let(::failureOf)
                    val kept = answer.getOrNull()?.let { (items, slots) -> append(items, slots) }.orEmpty()
                    if (kept.isEmpty() && more && failure == null && only != null && hops < AI_KEPT_HOPS) return@post read(hops + 1)
                    main.removeCallbacks(timeout)
                    cancelRequest = null
                    done(kept)
                }
            }
        }
        cancelPage = {
            cancelRequest = null
            main.removeCallbacks(timeout)
            task?.cancel(true)
            // The search pool can be full of the requests we're cancelling.
            connection.get()?.let { Screen.pool.execute { runCatching { it.disconnect() } } }
        }
        cancelRequest = cancelPage
        main.postDelayed(timeout, AI_SEARCH_WAIT.toLong())
        read(0)
    }
}
