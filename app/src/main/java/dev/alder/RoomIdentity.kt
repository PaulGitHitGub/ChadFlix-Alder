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
    // [size]: the exact file length the fingerprint read (0 when unknown). [fit]: this TV's line for it ([RoomSpeed]).
    class Copy(val movie: String, val row: Stream, val timing: RoomTiming, val first: ByteArray,
               val salt: ByteArray, val check: String, val torrent: String?, val size: Long = 0) {
        @Volatile var fit = RoomSpeed.UNKNOWN
    }

    /** [read]: every copy this pass read or already knew, matching or not, in rank order. */
    class Selection(val copy: Copy? = null, val unreadable: Boolean = false, val read: List<Copy> = emptyList())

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

        // There is no trusted direct-file flag in Stream. A file extension proves nothing
        // about an add-on resolver. Automatic opens require an explicit positive cache tag.
        fun guestCandidates(rows: List<Stream>) = rows.asSequence().filter {
            it.isVideo && it.opensAtOnce && it.debrid?.cached == true
        }.take(5)

        /** Ordered by the TV. Read a second time only if the first attempt was inconclusive. */
        fun select(rows: List<Stream>, host: RoomTiming?, stopped: () -> Boolean,
                   probe: (Stream) -> Copy?): Selection {
            var best: Copy? = null
            var unreadable = false
            val read = ArrayList<Copy>()
            for (row in guestCandidates(rows)) {
                if (best != null && row.height <= best.row.height) continue
                if (stopped()) return Selection(best, true, read)
                fun read() = runCatching { probe(row) }.getOrNull()
                val copy = read() ?: if (!stopped()) read() else null
                if (copy == null) unreadable = true
                else {
                    read += copy
                    if (host == null || host.matches(copy.timing)) best = copy
                }
            }
            return Selection(best, unreadable, read)
        }

        /** [known]: copies this TV already read for the movie (level 5), taken again without a second read. */
        fun pick(movie: String, rows: List<Stream>, expectedMs: Long, host: RoomTiming?,
                 previous: Copy?, canceled: () -> Boolean, known: List<Copy> = emptyList()): Selection {
            val began = System.nanoTime()
            fun stopped() = canceled() || System.nanoTime() - began >= 30_000_000_000L
            return select(rows, host, ::stopped) { row ->
                knownCopy(known, row) ?: inspect(movie, row, URL(row.url), row.headers, expectedMs, previous, ::stopped)
            }
        }

        private fun knownCopy(known: List<Copy>, row: Stream) = known.firstOrNull { it.row.url == row.url }

        /** Level 5: every candidate copy this TV can read ([guestCandidates]), [known] ones without a second read, in rank
         *  order, within the same 30 s budget. What a guest reports to the room as its cuts, and the host's own to pick from. */
        fun inventory(movie: String, rows: List<Stream>, expectedMs: Long, known: List<Copy>, canceled: () -> Boolean): List<Copy> {
            val began = System.nanoTime()
            fun stopped() = canceled() || System.nanoTime() - began >= 30_000_000_000L
            return guestCandidates(rows).mapNotNull { row ->
                knownCopy(known, row) ?: if (stopped()) null else runCatching {
                    inspect(movie, row, URL(row.url), row.headers, expectedMs, null, ::stopped)
                }.getOrNull()
            }.toList()
        }

        /** The distinct cuts among [copies] (same length within 1 s, same frame rate), in rank order, each with the best
         *  [Copy.fit] of its copies. */
        fun cuts(copies: List<Copy>): List<RoomAutoPick.Cut> {
            val cuts = ArrayList<RoomAutoPick.Cut>()
            for (copy in copies) {
                val i = cuts.indexOfFirst { it.timing.matches(copy.timing) }
                if (i < 0) cuts += RoomAutoPick.Cut(copy.timing, copy.fit)
                else if (copy.fit > cuts[i].fit) cuts[i] = RoomAutoPick.Cut(cuts[i].timing, copy.fit)
            }
            return cuts.take(5)
        }

        /** Only the single copy the host already opened for playback, never an automatic lookup. */
        fun hostTiming(row: Stream, link: URL, headers: Map<String, String>, expectedMs: Long,
                       canceled: () -> Boolean): RoomTiming? {
            val began = System.nanoTime()
            fun stopped() = canceled() || System.nanoTime() - began >= 30_000_000_000L
            fun read() = runCatching {
                // A host needs no fingerprint. Avoid requesting the end of a torrent for an MKV.
                val head = MkvChapters.range(link, 0, headers, true, ::stopped) ?: return@runCatching null
                readTiming(link, headers, head, null, ::stopped)
                    ?.takeUnless { placeholderClip(it.duration, false, expectedMs, row.debrid != null) }
            }.getOrNull()
            return read() ?: if (stopped()) null else read()
        }

        private fun readTiming(link: URL, headers: Map<String, String>, head: MkvChapters.Block,
                               tail: MkvChapters.Block?, canceled: () -> Boolean) =
            RoomTiming.read(head.bytes, head.total) { start ->
                if (tail != null && start == head.total - MkvChapters.BUFFER_SIZE) tail.bytes
                else MkvChapters.range(link, start, headers, true, canceled, head.resolved)
                    ?.takeIf { it.total == head.total && it.etag == head.etag }?.bytes
            }

        /** Off main. For native playback pass only the engine-confirmed row and its opened link. */
        fun inspect(movie: String, row: Stream, link: URL, headers: Map<String, String>, expectedMs: Long,
                    previous: Copy?, canceled: () -> Boolean): Copy? {
            if (canceled()) return null
            val salt = previous?.salt ?: ByteArray(16).also { SecureRandom().nextBytes(it) }
            val torrent = candidate(movie, row)?.check(salt)
            if (torrent != null && previous != null && torrent == previous.torrent) {
                return Copy(movie, row, previous.timing, previous.first, salt, previous.check, torrent, previous.size)
            }
            val file = fingerprint(movie, salt, link, headers, canceled) ?: return null
            val timing = if (file.check == previous?.check) previous.timing else try {
                readTiming(link, headers, file.head, file.tail, canceled) ?: return null
            } catch (_: IOException) { return null }
            if (placeholderClip(timing.duration, false, expectedMs, row.debrid != null)) return null
            return Copy(movie, row, timing, file.first, salt, file.check, torrent, file.head.total)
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
