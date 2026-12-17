package dev.alder

import java.io.IOException
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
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

    class Fingerprint(val check: String, val first: ByteArray) // Reuse first in MkvChapters.fetch for this prepare only.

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

        // Already in normal playable order. Opening a row needs its own consent, never prefetch.
        fun guestCandidates(rows: List<Stream>) = rows.asSequence()
            .filter { it.isVideo && StreamsResolver.notUncached(it) }.take(3)

        /** F1 for one selected seekable movie, off the player thread. Supply the actual opened
         * link, even for a torrent. Repeat on refresh/reconnect. Null means Can't Verify. */
        fun fingerprint(movie: String, salt: ByteArray, url: URL, headers: Map<String, String>,
                        durationMs: Long, hostMs: Long, expectedMs: Long, debrid: Boolean,
                        asHls: Boolean, canceled: () -> Boolean): Fingerprint? {
            if (!imdb.matches(movie) || salt.size != 16 || asHls || url.path.endsWith(".m3u8", true) ||
                durationMs <= 0 || hostMs <= 0 || abs(durationMs - hostMs) > 1000 ||
                placeholderClip(durationMs, false, expectedMs, debrid)) return null
            return try {
                val first = MkvChapters.range(url, 0, headers, true, canceled) ?: return null
                val prefix = String(first.bytes, 0, 32, Charsets.UTF_8)
                if (prefix.removePrefix("\uFEFF").trimStart().startsWith("#EXTM3U")) return null
                val tail = MkvChapters.range(url, first.total - MkvChapters.BUFFER_SIZE, headers, true, canceled)
                    ?: return null
                if (canceled() || tail.total != first.total || tail.etag != first.etag ||
                    tail.resolved.toExternalForm() != first.resolved.toExternalForm()) return null
                val size = ByteBuffer.allocate(8).putLong(first.total).array()
                Fingerprint(digest("WT1F", movie, salt, size, first.bytes, tail.bytes), first.bytes)
            } catch (_: IOException) {
                null
            }
        }
    }
}
