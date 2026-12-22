package dev.alder

import android.content.Context
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.HttpDataSource
import org.json.JSONException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.CharBuffer
import javax.net.ssl.SSLException

internal enum class Failure(val message: Int, val advice: Int) {
    SIGN_IN(R.string.error_sign_in, R.string.failure_advice_sign_in),
    ACCESS(R.string.failure_refused, R.string.failure_advice_access),
    TIMEOUT(R.string.failure_timeout, R.string.failure_advice_timeout),
    ADDRESS(R.string.failure_no_address, R.string.failure_advice_address),
    CONNECTION(R.string.failure_connection, R.string.failure_advice_connection),
    SECURE(R.string.failure_secure, R.string.failure_advice_secure),
    BUSY(R.string.failure_too_many, R.string.failure_advice_busy),
    SERVER(R.string.failure_server, R.string.failure_advice_server),
    RESPONSE(R.string.error_response, R.string.failure_advice_response),
    MISSING(R.string.error_missing, R.string.failure_advice_missing),
    BROKEN_LINK(R.string.failure_broken_link, R.string.failure_advice_broken_link),
    FORMAT(R.string.error_format, R.string.failure_advice_format),
    PREFERRED_AUDIO(R.string.failure_preferred_audio, R.string.failure_advice_preferred_audio),
    NETWORK(R.string.error_network, R.string.failure_advice_network),
    WEB_PAGE(R.string.failure_web_page, R.string.failure_advice_web_page),
    OTHER(R.string.failure_error, R.string.failure_advice_other),
    LOCAL_SERVER(R.string.failure_connection, R.string.failure_local_server),
}

/** Stremio's server on this TV (which serves Local Files) refused the connection: it isn't running. */
internal class LocalServerDown(cause: Throwable) : IOException(cause)

internal fun refusedHere(url: String, error: Throwable?): Boolean {
    // Not java.net.URI: a local file's name may hold spaces.
    val address = runCatching { java.net.URL(url) }.getOrNull() ?: return false
    return address.port in STREMIO_PORTS && onThisDevice("http://${address.host}") &&
        generateSequence(error) { it.cause }.any { it is ConnectException }
}

/** Stremio's own server, http and https: another server on this TV that refuses is not Stremio. Tests point it at a closed port. */
internal var STREMIO_PORTS = setOf(11470, 12470)

internal fun failureOf(error: Throwable): Failure = when (error) {
    is LocalServerDown -> Failure.LOCAL_SERVER
    is WebPageAnswer -> Failure.WEB_PAGE
    is Stremio.ApiException -> if (error.code == Stremio.NO_SESSION) Failure.SIGN_IN else Failure.SERVER
    is HttpError -> when (error.code) {
        401, 403 -> Failure.ACCESS
        404, 410 -> Failure.MISSING
        408, 504 -> Failure.TIMEOUT
        429 -> Failure.BUSY
        in 500..599 -> Failure.SERVER
        else -> Failure.RESPONSE
    }
    is SocketTimeoutException -> Failure.TIMEOUT
    is UnknownHostException -> Failure.ADDRESS
    is ConnectException -> Failure.CONNECTION
    is SSLException -> Failure.SECURE
    is JSONException, is IllegalArgumentException, is java.net.URISyntaxException -> Failure.RESPONSE
    is IOException -> Failure.NETWORK
    else -> Failure.OTHER
}

// The heading says what failed. Keep the technical category in FailureLog.
internal fun Context.failureMessage(title: Int, failure: Failure) =
    failureMessage(getString(title), failure)

internal fun Context.failureMessage(title: String, failure: Failure) =
    "$title\n${getString(failure.advice)}"

// A media host can reject an expired URL even when the Stremio session is valid.
internal val Failure.playbackAdvice: Int
    get() = if (this == Failure.ACCESS) R.string.failure_advice_broken_link else advice

internal enum class StreamBody { UNKNOWN, HLS, ERROR_PAGE }

// One per load. A new primary open replaces even a still-reading prefix, including on a range request.
internal class StreamProbe(private val url: String) {
    @Volatile private var current: Prefix? = null
    val body get() = current?.body ?: StreamBody.UNKNOWN

    fun open(uri: String, position: Long): Prefix? {
        if (uri != url) return null
        // Inspect only the primary URI at offset zero.
        val prefix = if (position == 0L) Prefix() else null
        current = prefix
        return prefix
    }

    class Prefix {
        @Volatile var body = StreamBody.UNKNOWN
            private set
        private val bytes = ByteArray(256)
        private var size = 0

        // Stop on binary evidence immediately, otherwise decide at the budget or end of input.
        fun read(buffer: ByteArray, offset: Int, count: Int, mime: () -> String?): Boolean {
            for (i in offset until offset + minOf(count, bytes.size - size)) {
                val c = buffer[i].toInt() and 255
                if (c < 32 && c !in 9..13 || c == 127) return true
                // M2TS adds a four-byte timestamp before each TS packet.
                if (c == 0x47 && ((size == 188 || size == 192) && bytes[0].toInt() == 0x47 ||
                        size == 196 && bytes[4].toInt() == 0x47)) return true
                bytes[size++] = buffer[i]
            }
            if (count >= 0 && size < bytes.size) return false
            return finish(mime)
        }

        // Close can precede the second sync. Check the first header as far as it was read.
        private fun possiblePacket(start: Int): Boolean {
            val length = size - start
            if (length !in 1..192 || bytes[start].toInt() != 0x47) return false
            if (length < 4) return true
            val flags = bytes[start + 3].toInt() and 255
            // Reserved scrambling or adaptation control rules out e.g. "Gone" and "Gateway".
            if (flags and 0xc0 == 0x40 || flags and 0x30 == 0) return false
            // Without payload the adaptation field must fill the rest of the packet.
            return flags and 0x10 != 0 || length == 4 || (bytes[start + 4].toInt() and 255) == 183
        }

        fun finish(mime: () -> String?): Boolean {
            if (size == 0 || possiblePacket(0) || possiblePacket(4)) return true
            // The budget can split a valid UTF-8 character. Only a real EOF makes a trailing fragment invalid.
            val chars = CharBuffer.allocate(size)
            if (Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, size), chars, size < bytes.size).isError) return true
            chars.flip()
            val text = chars.toString().trimStart { it.isWhitespace() || it == '\uFEFF' }
            if (text.isEmpty() || text.any { it.isISOControl() && it !in '\t'..'\r' } ||
                text.startsWith("ftyp", 4) || text.startsWith("OggS") || text.startsWith("fLaC") ||
                text.startsWith("RIFF") || text.startsWith("ID3")) return true
            if (text.startsWith('<') && listOf("<!doctype", "<html", "<head", "<body", "<!--").none {
                    text.startsWith(it, ignoreCase = true)
                }) return true // XML declarations, DASH MPD and unknown markup
            // Leading whitespace can leave only part of a playlist marker inside the byte budget.
            body = when {
                text.startsWith("#EXTM3U") -> StreamBody.HLS
                "#EXTM3U".startsWith(text) -> StreamBody.UNKNOWN
                mime()?.startsWith("application/dash+xml", ignoreCase = true) == true -> StreamBody.UNKNOWN
                else -> StreamBody.ERROR_PAGE
            }
            return true
        }
    }
}

internal fun retryAsHls(code: Int, asHls: Boolean, body: StreamBody) =
    !asHls && code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && body != StreamBody.ERROR_PAGE

internal fun playbackFailure(code: Int, cause: Throwable?, body: StreamBody = StreamBody.UNKNOWN): Failure {
    val response = cause as? HttpDataSource.InvalidResponseCodeException
    if (response != null) return failureOf(HttpError(response.responseCode))
    if (cause is HttpDataSource.HttpDataSourceException && refusedHere(cause.dataSpec.uri.toString(), cause)) return Failure.LOCAL_SERVER
    return when (code) {
        PlaybackException.ERROR_CODE_TIMEOUT, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> Failure.TIMEOUT
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> Failure.NETWORK
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> Failure.MISSING
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> Failure.ACCESS
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ->
            if (body == StreamBody.ERROR_PAGE) Failure.BROKEN_LINK else Failure.FORMAT
        in 3000..4999 -> Failure.FORMAT
        else -> cause?.let(::failureOf) ?: Failure.OTHER
    }
}

internal fun searchFailure(failures: List<Failure>, completed: Int, total: Int): Failure? =
    failures.firstOrNull() ?: Failure.TIMEOUT.takeIf { completed < total }

internal fun syncWatchProgress(authKey: String): Failure? {
    if (ProgressSaves.pending(authKey).isEmpty()) return null
    try {
        Stremio.syncProgress(authKey)
        ProgressSaves.syncFailure(authKey, null)?.let { FailureLog.record(FailureLog.Operation.PROGRESS, it, recovered = true) }
    } catch (error: Exception) {
        val failure = failureOf(error)
        val previous = ProgressSaves.syncFailure(authKey, failure)
        FailureLog.record(FailureLog.Operation.PROGRESS, failure)
        return failure.takeIf { previous == null }
    }
    return null
}

internal object FailureLog {
    enum class Operation { LIBRARY_EDIT, PROGRESS, PLAYBACK, CATALOG, SEARCH, DETAILS, SIGN_IN, ADD_ON }

    private val recent = ArrayDeque<String>()

    @Synchronized
    fun record(operation: Operation, failure: Failure, recovered: Boolean = false) {
        val entry = "${operation.name}: ${failure.name} (${if (recovered) "recovered" else "failed"})"
        if (recent.lastOrNull() != entry) {
            if (recent.size == 20) recent.removeFirst()
            recent.addLast(entry)
        }
        Log.i("Alder", entry)
    }

    @Synchronized
    fun report(): String = if (recent.isEmpty()) "" else recent.joinToString("\n", "\n\nRecent failures and recovery:\n")
}
