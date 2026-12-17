package dev.alder

import java.io.IOException
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.math.abs

/** A1 identifies a torrent candidate. Confirm the engine actually opened the requested file. */
@ConsistentCopyVisibility
internal data class RoomIdentity private constructor(val movie: String, val hash: String, val index: Int) {
    fun check(salt: ByteArray): String {
        val file = ByteBuffer.allocate(20 + 4)
        for (i in hash.indices step 2) file.put(hash.substring(i, i + 2).toInt(16).toByte())
        return digest("WT1A", movie, salt, file.putInt(index).array())
    }

    class Fingerprint(val check: String, val head: MkvChapters.Block, val tail: MkvChapters.Block) {
        val first get() = head.bytes
    }

    // Exact identities stay on this TV. Reuse timing only for an already measured local copy.
    class Copy(val row: Stream, val timing: RoomTiming, val first: ByteArray,
               val salt: ByteArray, val check: String, val torrent: String?)

    companion object {
        private val imdb = Regex("tt[0-9]{7,10}")

        fun candidate(movie: String, row: Stream?): RoomIdentity? {
            if (!imdb.matches(movie)) return null
            val torrent = row?.torrent ?: return null
            return RoomIdentity(movie, torrent.infoHash, torrent.fileIndex ?: return null)
        }

        private fun digest(tag: String, movie: String, salt: ByteArray, vararg parts: ByteArray): String {
            require(salt.size == 16)
            val sha = MessageDigest.getInstance("SHA-256")
            sha.update(tag.toByteArray())
            sha.update(salt)
            sha.update(movie.length.toByte())
            sha.update(movie.toByteArray())
            for (part in parts) sha.update(part)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sha.digest())
        }

        // Automatic reads must not start a debrid download or a native torrent. Fail closed
        // for unknown cache tags and opaque, unlabelled resolver links.
        private val direct = Regex("\\.(mkv|mp4|m4v)$", RegexOption.IGNORE_CASE)
        fun guestCandidates(rows: List<Stream>) = rows.asSequence().filter {
            it.isVideo && it.opensAtOnce && (it.debrid?.cached == true ||
                it.debrid == null && direct.containsMatchIn(it.url.substringBefore('?').substringBefore('#')))
        }.take(StreamsResolver.TRY)

        /** Rows already passed the TV's normal filters and ranking. Prefer height, then rank. */
        fun select(rows: List<Stream>, canceled: () -> Boolean, probe: (Stream) -> Copy?): Copy? {
            var best: Copy? = null
            for (row in guestCandidates(rows)) {
                if (canceled()) return null
                if (best != null && row.height <= best.row.height) continue
                best = probe(row) ?: continue
            }
            return best?.takeUnless { canceled() }
        }

        fun pick(movie: String, rows: List<Stream>, expectedMs: Long, host: RoomTiming?,
                 previous: Copy?, canceled: () -> Boolean): Copy? {
            val began = System.nanoTime()
            fun stopped() = canceled() || System.nanoTime() - began >= 30_000_000_000L
            return select(rows, canceled) { row ->
                if (stopped()) return@select null
                val link = try { URL(row.url) } catch (_: IOException) { return@select null }
                inspect(movie, row, link, row.headers, expectedMs, host, previous, ::stopped)
            }
        }

        /** Off main. For native playback pass only the engine-confirmed row and its opened link. */
        fun inspect(movie: String, row: Stream, link: URL, headers: Map<String, String>, expectedMs: Long,
                    host: RoomTiming?, previous: Copy?, canceled: () -> Boolean): Copy? {
            if (canceled()) return null
            val salt = previous?.salt ?: ByteArray(16).also { SecureRandom().nextBytes(it) }
            val torrent = candidate(movie, row)?.check(salt)
            if (torrent != null && previous != null && torrent == previous.torrent) {
                if (host != null && !host.matches(previous.timing)) return null
                return Copy(row, previous.timing, previous.first, salt, previous.check, torrent)
            }
            val file = fingerprint(movie, salt, link, headers, canceled) ?: return null
            val head = file.head
            val timing = if (file.check == previous?.check) previous.timing else try {
                RoomTiming.read(file.first, head.total) { start ->
                    if (start == head.total - MkvChapters.BUFFER_SIZE) file.tail.bytes
                    else MkvChapters.range(link, start, headers, true, canceled, head.resolved)
                        ?.takeIf { it.total == head.total && it.etag == head.etag }?.bytes
                } ?: return null
            } catch (_: IOException) { return null }
            if (canceled() || host != null && !host.matches(timing) ||
                placeholderClip(timing.duration, false, expectedMs, row.debrid != null)) return null
            return Copy(row, timing, file.first, salt, file.check, torrent)
        }

        fun playable(local: Long, host: Long, expectedMs: Long, debrid: Boolean, asHls: Boolean) =
            !asHls && local > 0 && host > 0 && abs(local - host) <= 1000 &&
                !placeholderClip(local, false, expectedMs, debrid)

        fun fingerprint(movie: String, salt: ByteArray, url: URL, headers: Map<String, String>,
                        canceled: () -> Boolean): Fingerprint? {
            if (!imdb.matches(movie) || salt.size != 16 || url.path.endsWith(".m3u8", true)) return null
            return try {
                val first = MkvChapters.range(url, 0, headers, true, canceled) ?: return null
                val prefix = String(first.bytes, 0, 32, Charsets.UTF_8)
                if (prefix.removePrefix("\uFEFF").trimStart().startsWith("#EXTM3U")) return null
                val tail = MkvChapters.range(url, first.total - MkvChapters.BUFFER_SIZE, headers, true,
                    canceled, pinned = first.resolved) ?: return null
                if (canceled() || tail.total != first.total || tail.etag != first.etag) return null
                val size = ByteBuffer.allocate(8).putLong(first.total).array()
                Fingerprint(digest("WT1F", movie, salt, size, first.bytes, tail.bytes), first, tail)
            } catch (_: IOException) {
                null
            }
        }
    }
}
