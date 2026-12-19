package dev.alder

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Plain HTTP for Stremio's API, addons and images. Every call blocks, so run them off the main thread. */
object Http {
    /**
     * Answers kept on disk (title details, catalogs, the library, the addon list), so a screen can draw from last time
     * at once and refresh behind it, as Netflix and NuvioTV do. Set once at start; null keeps nothing.
     */
    var saved: File? = null
        set(dir) {
            field = dir
            dir?.mkdirs()
            trim()
        }

    /** Set once at start with the app's version. */
    var userAgent = "Alder"

    /** [strict]: an error answer throws [HttpError] even when its body is JSON (add-ons, not Stremio's API, read so). */
    fun get(url: String, keep: Boolean = false, timeoutMs: Int = 20_000, strict: Boolean = false, headers: Map<String, String> = emptyMap(),
            onOpen: ((HttpURLConnection) -> Unit)? = null): String =
        text(url, null, keep, timeoutMs, strict, headers, onOpen)

    fun post(url: String, json: String, keep: Boolean = false, timeoutMs: Int = 20_000, headers: Map<String, String> = emptyMap()): String =
        text(url, json, keep, timeoutMs, false, headers)

    /** [strict]: an error answer throws [HttpError] instead of handing back its page. */
    fun bytes(url: String, strict: Boolean = false, cache: Boolean = true): ByteArray = request(url, null, cache).let { (code, body) ->
        if (strict && code >= 400) throw HttpError(code) else body
    }

    /** Android's HTTP stack follows cached redirects and handles encoded bodies. A cache miss returns 504 locally. */
    internal fun cachedImage(url: String): ByteArray? {
        if (android.net.http.HttpResponseCache.getInstalled() == null) return null
        val (code, bytes) = request(url, null, cache = true, headers = mapOf("Cache-Control" to "only-if-cached, max-stale=2147483647"), maxBytes = 8 * 1024 * 1024)
        return bytes.takeIf { code == 200 }
    }

    private fun text(url: String, json: String?, keep: Boolean, timeoutMs: Int = 20_000, strict: Boolean = false, headers: Map<String, String> = emptyMap(),
                     onOpen: ((HttpURLConnection) -> Unit)? = null): String {
        val (code, body) = request(url, json, cache = false, timeoutMs, headers, onOpen = onOpen)
        val text = String(body, Charsets.UTF_8)
        // Stremio's API answers errors as JSON (read by the caller); anything else failed is an error page: say the code.
        if (code >= 400 && (strict || !text.trimStart().startsWith("{"))) throw HttpError(code)
        // A closed or moved add-on often sends its host's web page (a redirect followed to docs or a parking page).
        if (strict && text.trimStart().startsWith("<")) throw WebPageAnswer()
        return text.also { if (keep && code < 400) keep(url, json, it) }
    }

    /** The last answer kept for this request, or null. Never touches the network. */
    fun savedAnswer(url: String, json: String? = null, maxAgeMs: Long? = null): String? =
        file(url, json)?.takeIf {
            it.exists() && (maxAgeMs == null || System.currentTimeMillis() - it.lastModified() <= maxAgeMs)
        // ChadFlix: readBytes, not readText: one buffer of the file's size. readText grows a text buffer by doubling, so
        // a 5 MB answer left some 40 MB of garbage, and a garbage collection in the middle of a move.
        }?.let { runCatching { String(it.readBytes(), Charsets.UTF_8) }.getOrNull() }

    /** [savedAnswer] with its age in ms, from the same file: one read. Never touches the network. */
    fun savedAnswerWithAge(url: String): Pair<String, Long>? {
        val f = file(url, null)?.takeIf { it.exists() } ?: return null
        val age = System.currentTimeMillis() - f.lastModified()
        return runCatching { String(f.readBytes(), Charsets.UTF_8) }.getOrNull()?.let { it to age }
    }

    /** Keeps [body] as the answer to this request, for [savedAnswer] next time. */
    fun keep(url: String, json: String?, body: String) {
        val f = file(url, json) ?: return
        // Each write has its own temporary file: two threads keeping the same answer must not mix their bytes.
        runCatching { File.createTempFile(f.name, ".tmp", f.parentFile).apply { writeText(body); if (!renameTo(f)) delete() } }
    }

    /**
     * Forgets every kept answer. Used when a profile is removed: its library, addon list and personal addons' answers
     * (their URLs carry tokens) aren't told apart by name, so all go, and the other profiles fetch theirs again once.
     */
    fun forget() {
        saved?.listFiles()?.forEach { it.delete() }
    }

    // Named by a hash of the request: urls carry addon settings and the body an auth key, so neither is a file name.
    private fun file(url: String, json: String?): File? {
        val dir = saved ?: return null
        val hash = MessageDigest.getInstance("SHA-1").digest((url + "\n" + (json ?: "")).toByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(it) })
    }

    // ponytail: one pass at start, oldest first, down to 60 MB; an index would only matter for far bigger caches.
    private fun trim() {
        val files = saved?.listFiles()?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= 60L * 1024 * 1024) break
            total -= f.length()
            f.delete()
        }
    }

    // Private, short-lived probes. Never keep the body, including an error page or an add-on inventory.
    internal fun probe(url: String, json: String?, opened: (HttpURLConnection) -> Unit): String {
        val c = URL(url).openConnection() as HttpURLConnection
        return try {
            String(request(url, json, false, 8_000, maxBytes = 1024 * 1024, onOpen = opened, probe = c).second, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    // No disconnect(): a response read to the end and closed hands its connection back for the next request to the same
    // host. Disconnecting threw it away, so every picture paid a fresh TCP and TLS handshake first.
    // [cache]: pictures only. The response cache kept an addon's 404 and, revalidated with a 304, served it forever
    // (AIOMetadata's movie search); answers have their own copy in [saved].
    private fun request(url: String, json: String?, cache: Boolean, timeoutMs: Int = 20_000, headers: Map<String, String> = emptyMap(), maxBytes: Int = MAX_ANSWER,
                        onOpen: ((HttpURLConnection) -> Unit)? = null, probe: HttpURLConnection? = null): Pair<Int, ByteArray> {
        val c = probe ?: URL(url).openConnection() as HttpURLConnection
        c.useCaches = cache
        // Not Android's "Dalvik/2.1.0": some add-ons behind Cloudflare answer that with a challenge page.
        c.setRequestProperty("User-Agent", userAgent)
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        c.connectTimeout = minOf(10_000, timeoutMs)
        c.readTimeout = timeoutMs
        if (probe != null) {
            // A cancelled response must not keep draining into a shared keep-alive connection.
            c.setRequestProperty("Connection", "close")
            onOpen?.invoke(c)
        }
        if (json != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(json.toByteArray()) }
        }
        // Stremio's API puts its JSON error in the body of a failed response too, so read it either way.
        if (probe == null) onOpen?.invoke(c)
        val code = c.responseCode
        if (probe != null && code !in 200..299) {
            val retry = if (code == 429) notifyRetry(System.currentTimeMillis(), c.getHeaderField("Retry-After")) else null
            throw HttpError(code, retry)
        }
        val stream = (if (code < 400) c.inputStream else c.errorStream) ?: throw HttpError(code)
        // On a failed probe disconnect directly. Closing a partial body first can drain it for reuse.
        if (probe != null) return code to stream.readLimited(maxBytes, c.contentLength, interruptible = true)
        return code to stream.use { it.readLimited(maxBytes, c.contentLength) }
    }

    private const val MAX_ANSWER = 64 * 1024 * 1024 // more than any catalog; a bigger answer is a fault, not data
}

/** An add-on answered with a web page, not JSON: it has usually moved or closed. */
class WebPageAnswer : IOException("web page, not JSON")

/** A failed answer, with its status code: 401 and 403 from an add-on usually mean an expired key or account. */
class HttpError(val code: Int, internal val retryAt: Long? = null) : IOException("HTTP $code")

/**
 * Reads to the end, or fails past [max] bytes: a broken or hostile server can't fill the TV's memory.
 * [length]: the size the server announced, or -1. ChadFlix: an announced answer (most pictures) is read into one buffer
 * of that size, which is handed back as it is: no growing by doubling and no final copy for the collector to clear.
 * Past 8 MB the announcement isn't trusted with memory up front, and the buffer grows with what really arrives.
 */
internal fun java.io.InputStream.readLimited(max: Int, length: Int = -1, interruptible: Boolean = false): ByteArray {
    val out = object : java.io.ByteArrayOutputStream(if (length in 1..minOf(max, 8 * 1024 * 1024)) length else 32) {
        fun bytes(): ByteArray = if (count == this.buf.size) this.buf else toByteArray()
    }
    val buf = ByteArray(8192)
    while (true) {
        if (interruptible && Thread.currentThread().isInterrupted) throw java.io.InterruptedIOException()
        val n = read(buf)
        if (n < 0) return out.bytes()
        if (out.size() + n > max) throw IOException("answer larger than $max bytes")
        out.write(buf, 0, n)
    }
}
