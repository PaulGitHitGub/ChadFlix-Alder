package dev.alder

import java.net.HttpURLConnection
import java.net.URL

data class MkvChapter(val startMs: Long, val title: String)

/**
 * An intro or recap chapter detected within container metadata.
 */
data class MkvIntroSegment(val label: String, val startMs: Long, val endMs: Long)

/**
 * Lightweight pure-Kotlin Matroska (MKV) EBML parser that extracts chapter landmarks from container headers.
 * Does not depend on Media3/ExoPlayer version or Jellyfin ffmpeg-decoder glue.
 */
object MkvChapters {

    const val ID_EBML_HEADER = 0x1A45DFA3L
    const val ID_SEGMENT = 0x18538067L
    const val ID_SEEK_HEAD = 0x114D9B74L
    const val ID_SEEK = 0x4DBBL
    const val ID_SEEK_ID = 0x53ABL
    const val ID_SEEK_POSITION = 0x53ACL
    const val ID_CHAPTERS = 0x1043A770L
    const val ID_EDITION_ENTRY = 0x45B9L
    const val ID_CHAPTER_ATOM = 0xB6L
    const val ID_CHAPTER_TIME_START = 0x91L
    const val ID_CHAPTER_FLAG_HIDDEN = 0x98L
    const val ID_CHAPTER_FLAG_ENABLED = 0x4598L
    const val ID_CHAPTER_DISPLAY = 0x80L
    const val ID_CHAP_STRING = 0x85L

    internal const val BUFFER_SIZE = 65536 // 64 KB

    // ChadFlix (owner): Intro, OP, Title Sequence, Main Title(s), Recap, Previously On; Opening only as the whole name or
    // with Credits, Title(s) or Theme (not "Opening Scene", a story chapter). Not Prologue: that is a cold open.
    private val INTRO_PATTERN = Regex(
        "(?i)\\b(intro|op|title sequence|main titles?|recap|previously on)\\b|\\bopening(\\s+(credits|titles?|theme))?\\s*$")

    /**
     * Finds intro or recap segments from parsed MKV chapters.
     * The segment spans from the intro chapter start until the next chapter start. An intro chapter with no chapter
     * after it is left alone: skipping it would jump to the end of the file.
     */
    fun findIntroSegments(chapters: List<MkvChapter>): List<MkvIntroSegment> {
        if (chapters.isEmpty()) return emptyList()
        val sorted = chapters.sortedBy { it.startMs }
        val segments = mutableListOf<MkvIntroSegment>()

        for (i in sorted.indices) {
            val curr = sorted[i]
            val title = curr.title.trim()
            if (!INTRO_PATTERN.containsMatchIn(title)) continue

            val isRecap = title.contains("recap", ignoreCase = true) || title.contains("previously", ignoreCase = true)
            val label = if (isRecap) "Skip recap" else "Skip intro"

            val endMs = sorted.getOrNull(i + 1)?.startMs?.takeIf { it > curr.startMs } ?: continue

            // Only consider reasonable intro lengths (between 5 seconds and 10 minutes)
            val lengthMs = endMs - curr.startMs
            if (lengthMs in 5_000L..600_000L) {
                segments.add(MkvIntroSegment(label, curr.startMs, endMs))
            }
        }
        return segments
    }

    private val CREDITS_PATTERN = Regex("(?i:\\b(credits|outro|ending)\\b)|\\bED\\b")
    // Opening credits and scenes during or after the credits aren't the start of the end credits.
    private val SCENE_PATTERN = Regex("(?i)\\b(opening|post|mid|after)")

    /** Where the last chapter named for the credits ("Credits", "End Credits", "Outro", "Ending", anime's "ED") starts,
     *  leaving out mid- and post-credits scenes; 0 for none. */
    fun findCreditsStart(chapters: List<MkvChapter>): Long =
        chapters.lastOrNull { it.startMs > 0 && CREDITS_PATTERN.containsMatchIn(it.title) && !SCENE_PATTERN.containsMatchIn(it.title) }
            ?.startMs ?: 0L

    /**
     * Fetches and parses chapters from a video URL using a two-step HTTP range request:
     * 1. Reads the first 64 KB. If chapters sit in the header, parses immediately.
     * 2. If chapters sit at a seek offset, makes a targeted 64 KB request to that exact offset.
     */
    fun fetch(url: String, headers: Map<String, String> = emptyMap(), first: ByteArray? = null): List<MkvChapter> = runCatching {
        // Skip obvious non-MKV / HLS streams
        val path = url.substringBefore('?').lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".mp4")) return emptyList()

        val initialBytes = first ?: range(URL(url), 0L, headers)?.bytes ?: return emptyList()
        val direct = parseChaptersFromBuffer(initialBytes)
        if (direct.isNotEmpty()) return direct

        val seekPos = findChaptersSeekPosition(initialBytes) ?: return emptyList()
        val segStart = findSegmentDataStart(initialBytes) ?: return emptyList()
        val targetOffset = segStart + seekPos

        val chapterBytes = range(URL(url), targetOffset, headers)?.bytes ?: return emptyList()
        parseChaptersFromBuffer(chapterBytes)
    }.getOrDefault(emptyList())

    internal fun parseChaptersFromBuffer(bytes: ByteArray): List<MkvChapter> {
        if (bytes.size < 4) return emptyList()
        val reader = EbmlReader(bytes)
        val chapters = mutableListOf<MkvChapter>()

        fun clampEnd(dataStart: Int, size: Long): Int =
            (dataStart.toLong() + size).coerceIn(dataStart.toLong(), bytes.size.toLong()).toInt()

        fun scanEdition(start: Int, end: Int) {
            val r = EbmlReader(bytes, start, end)
            var index = 0
            while (r.hasMore()) {
                val (id, size, dataStart) = r.readElement() ?: break
                val dataEnd = clampEnd(dataStart, size)
                if (id == ID_CHAPTER_ATOM) {
                    val atom = parseAtom(bytes, dataStart, dataEnd, index)
                    if (atom != null) {
                        chapters.add(atom)
                        index++
                    }
                }
                r.skip(size)
            }
        }

        fun scanChapters(start: Int, end: Int) {
            val r = EbmlReader(bytes, start, end)
            while (r.hasMore()) {
                val (id, size, dataStart) = r.readElement() ?: break
                val dataEnd = clampEnd(dataStart, size)
                if (id == ID_EDITION_ENTRY) {
                    scanEdition(dataStart, dataEnd)
                }
                r.skip(size)
            }
        }

        // Fast path: buffer starts directly with ID_CHAPTERS
        val firstId = reader.peekId()
        if (firstId == ID_CHAPTERS) {
            val (_, size, dataStart) = reader.readElement() ?: return emptyList()
            scanChapters(dataStart, clampEnd(dataStart, size))
            return chapters
        }

        // Search through top-level elements (inside or outside Segment)
        while (reader.hasMore()) {
            val (id, size, dataStart) = reader.readElement() ?: break
            val dataEnd = clampEnd(dataStart, size)
            when (id) {
                ID_SEGMENT -> {
                    val segReader = EbmlReader(bytes, dataStart, dataEnd)
                    while (segReader.hasMore()) {
                        val (segElemId, segElemSize, segDataStart) = segReader.readElement() ?: break
                        val segDataEnd = clampEnd(segDataStart, segElemSize)
                        if (segElemId == ID_CHAPTERS) {
                            scanChapters(segDataStart, segDataEnd)
                        }
                        segReader.skip(segElemSize)
                    }
                }
                ID_CHAPTERS -> scanChapters(dataStart, dataEnd)
            }
            reader.skip(size)
        }
        return chapters
    }

    internal fun findChaptersSeekPosition(bytes: ByteArray): Long? {
        fun clampEnd(dataStart: Int, size: Long): Int =
            (dataStart.toLong() + size).coerceIn(dataStart.toLong(), bytes.size.toLong()).toInt()
        val reader = EbmlReader(bytes)
        while (reader.hasMore()) {
            val (id, size, dataStart) = reader.readElement() ?: break
            val dataEnd = clampEnd(dataStart, size)
            if (id == ID_SEGMENT) {
                val segReader = EbmlReader(bytes, dataStart, dataEnd)
                while (segReader.hasMore()) {
                    val (segId, segSize, sStart) = segReader.readElement() ?: break
                    val sEnd = clampEnd(sStart, segSize)
                    if (segId == ID_SEEK_HEAD) {
                        val pos = parseSeekHeadForChapters(bytes, sStart, sEnd)
                        if (pos != null) return pos
                    }
                    segReader.skip(segSize)
                }
            } else if (id == ID_SEEK_HEAD) {
                val pos = parseSeekHeadForChapters(bytes, dataStart, dataEnd)
                if (pos != null) return pos
            }
            reader.skip(size)
        }
        return null
    }

    internal fun findSegmentDataStart(bytes: ByteArray): Long? {
        val reader = EbmlReader(bytes)
        while (reader.hasMore()) {
            val (id, size, dataStart) = reader.readElement() ?: break
            if (id == ID_SEGMENT) return dataStart.toLong()
            reader.skip(size) // past the EBML header's body, to the Segment after it
        }
        return null
    }

    private fun parseSeekHeadForChapters(bytes: ByteArray, start: Int, end: Int): Long? {
        val reader = EbmlReader(bytes, start, end)
        while (reader.hasMore()) {
            val (id, size, dataStart) = reader.readElement() ?: break
            val dataEnd = (dataStart + size).toInt().coerceAtMost(bytes.size)
            if (id == ID_SEEK) {
                var seekId: Long? = null
                var seekPos: Long? = null
                val seekReader = EbmlReader(bytes, dataStart, dataEnd)
                while (seekReader.hasMore()) {
                    val (sChildId, sChildSize, sChildStart) = seekReader.readElement() ?: break
                    when (sChildId) {
                        ID_SEEK_ID -> seekId = readUint(bytes, sChildStart, sChildSize.toInt())
                        ID_SEEK_POSITION -> seekPos = readUint(bytes, sChildStart, sChildSize.toInt())
                    }
                    seekReader.skip(sChildSize)
                }
                if (seekId == ID_CHAPTERS && seekPos != null) return seekPos
            }
            reader.skip(size)
        }
        return null
    }

    private fun parseAtom(bytes: ByteArray, start: Int, end: Int, index: Int): MkvChapter? {
        val reader = EbmlReader(bytes, start, end)
        var startNs: Long? = null
        var hidden = false
        var enabled = true
        var title: String? = null

        while (reader.hasMore()) {
            val (id, size, dataStart) = reader.readElement() ?: break
            val dataEnd = (dataStart + size).toInt().coerceAtMost(bytes.size)
            when (id) {
                ID_CHAPTER_TIME_START -> startNs = readUint(bytes, dataStart, size.toInt())
                ID_CHAPTER_FLAG_HIDDEN -> hidden = (readUint(bytes, dataStart, size.toInt()) ?: 0L) == 1L
                ID_CHAPTER_FLAG_ENABLED -> enabled = (readUint(bytes, dataStart, size.toInt()) ?: 1L) == 1L
                ID_CHAPTER_DISPLAY -> {
                    val dispReader = EbmlReader(bytes, dataStart, dataEnd)
                    while (dispReader.hasMore()) {
                        val (dId, dSize, dStart) = dispReader.readElement() ?: break
                        if (dId == ID_CHAP_STRING) {
                            title = String(bytes, dStart, dSize.toInt().coerceAtMost(bytes.size - dStart), Charsets.UTF_8).trim()
                        }
                        dispReader.skip(dSize)
                    }
                }
            }
            reader.skip(size)
        }

        if (hidden || !enabled || startNs == null) return null
        val finalTitle = if (!title.isNullOrBlank()) title else "Chapter ${index + 1}"
        return MkvChapter(startNs / 1_000_000L, finalTitle)
    }

    private fun readUint(bytes: ByteArray, start: Int, len: Int): Long? {
        if (start < 0 || start + len > bytes.size || len <= 0 || len > 8) return null
        var result = 0L
        for (i in 0 until len) {
            result = (result shl 8) or (bytes[start + i].toLong() and 0xFF)
        }
        return result
    }

    internal class Block(val bytes: ByteArray, val total: Long, val etag: String?, val resolved: URL)

    private fun exactSize(c: HttpURLConnection, start: Long, end: Long): Long? {
        if (c.contentEncoding?.equals("identity", true) == false ||
            c.contentType.orEmpty().contains("mpegurl", true) || c.url.path.endsWith(".m3u8", true)) return null
        val length = c.getHeaderField("Content-Length")
        if (length != null && length.toIntOrNull() != BUFFER_SIZE) return null
        val value = c.getHeaderField("Content-Range") ?: return null
        val prefix = "bytes $start-$end/"
        if (!value.startsWith(prefix, true)) return null
        val size = value.substring(prefix.length)
        if (size.any { it !in '0'..'9' }) return null
        return size.toLongOrNull()?.takeIf { it > end }
    }

    // Ordinary chapter reads can use a partial header or a server that ignores Range.
    // A room needs the exact identity-encoded range and the full file length on both reads.
    internal fun range(url: URL, start: Long, headers: Map<String, String>, exact: Boolean = false,
                       canceled: () -> Boolean = { false }, pinned: URL? = null): Block? {
        val end = start + (BUFFER_SIZE - 1)
        val began = System.nanoTime()
        fun stopped() = exact && (canceled() || System.nanoTime() - began >= 8_000_000_000L)
        val c = connect(url, start, end, headers, exact, ::stopped, pinned) ?: return null
        try {
            val total = if (exact) exactSize(c, start, end) ?: return null else 0L
            return c.inputStream.use { input ->
                val bytes = ByteArray(BUFFER_SIZE)
                var count = 0
                while (count < BUFFER_SIZE) {
                    if (stopped()) return null
                    val read = input.read(bytes, count, BUFFER_SIZE - count)
                    if (read <= 0) break
                    count += read
                }
                if (exact && (count != BUFFER_SIZE || stopped() || input.read() != -1)) return null
                Block(if (count == BUFFER_SIZE) bytes else bytes.copyOf(count), total,
                    if (exact) c.getHeaderField("ETag") else null, c.url)
            }
        } finally {
            c.disconnect()
        }
    }

    /** One request for bytes [start]..[end], through at most three redirects: the answering connection (206 when [exact]),
     *  for the caller to read and disconnect, or null. The room's speed check ([RoomSpeed]) asks the same way. */
    internal fun connect(url: URL, start: Long, end: Long, headers: Map<String, String>, exact: Boolean,
                         stopped: () -> Boolean, pinned: URL? = null, timeoutMs: Int = 8_000): HttpURLConnection? {
        // A fingerprint tail reuses the head's final address. Only the original origin owns headers.
        var current = pinned ?: url
        for (redirect in 0..3) {
            if (stopped() || (current.protocol != "http" && current.protocol != "https")) return null
            val c = current.openConnection() as HttpURLConnection
            var keep = false
            try {
                c.instanceFollowRedirects = false
                c.useCaches = false
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                // Never forward the add-on's private headers to another host.
                val same = current.host == url.host && (!exact || current.protocol == url.protocol && current.port == url.port)
                c.setRequestProperty("User-Agent", headers["User-Agent"].takeIf { same || !exact } ?: Http.userAgent)
                if (same) for ((k, v) in headers) if (!k.equals("User-Agent", ignoreCase = true)) c.setRequestProperty(k, v)
                if (exact) c.setRequestProperty("Accept-Encoding", "identity")
                c.setRequestProperty("Range", "bytes=$start-$end")
                val code = c.responseCode
                if (code in 301..308) {
                    if (pinned != null) return null
                    val location = c.getHeaderField("Location") ?: return null
                    current = if (exact) URL(current, location) else URL(location)
                    continue
                }
                if (code !in 200..206 || exact && (code != 206 || stopped())) return null
                keep = true
                return c
            } finally {
                if (!keep) c.disconnect()
            }
        }
        return null
    }

    internal class EbmlReader(private val bytes: ByteArray, private val start: Int = 0, private val end: Int = bytes.size) {
        private var offset = start

        fun hasMore(): Boolean = offset < end

        fun peekId(): Long? {
            if (!hasMore()) return null
            val saved = offset
            val id = readId()
            offset = saved
            return id
        }

        fun skip(bytesCount: Long) {
            offset = (offset.toLong() + bytesCount).coerceIn(offset.toLong(), end.toLong()).toInt()
        }

        data class ElementHeader(val id: Long, val size: Long, val dataStart: Int)

        fun readElement(): ElementHeader? {
            val id = readId() ?: return null
            val size = readVintSize() ?: return null
            val dataStart = offset
            return ElementHeader(id, size, dataStart)
        }

        private fun readId(): Long? {
            if (offset >= end) return null
            val b0 = bytes[offset].toInt() and 0xFF
            val len = when {
                (b0 and 0x80) != 0 -> 1
                (b0 and 0x40) != 0 -> 2
                (b0 and 0x20) != 0 -> 3
                (b0 and 0x10) != 0 -> 4
                else -> return null
            }
            if (offset + len > end) return null
            var id = 0L
            for (i in 0 until len) {
                id = (id shl 8) or (bytes[offset++].toLong() and 0xFF)
            }
            return id
        }

        private fun readVintSize(): Long? {
            if (offset >= end) return null
            val b0 = bytes[offset].toInt() and 0xFF
            val len: Int
            val mask: Int
            when {
                (b0 and 0x80) != 0 -> { len = 1; mask = 0x7F }
                (b0 and 0x40) != 0 -> { len = 2; mask = 0x3F }
                (b0 and 0x20) != 0 -> { len = 3; mask = 0x1F }
                (b0 and 0x10) != 0 -> { len = 4; mask = 0x0F }
                (b0 and 0x08) != 0 -> { len = 5; mask = 0x07 }
                (b0 and 0x04) != 0 -> { len = 6; mask = 0x03 }
                (b0 and 0x02) != 0 -> { len = 7; mask = 0x01 }
                (b0 and 0x01) != 0 -> { len = 8; mask = 0x00 }
                else -> return null
            }
            if (offset + len > end) return null
            var size = (bytes[offset++].toLong() and mask.toLong())
            for (i in 1 until len) {
                size = (size shl 8) or (bytes[offset++].toLong() and 0xFF)
            }
            // All 1s indicates unknown size
            val isUnknown = when (len) {
                1 -> size == 0x7FL
                2 -> size == 0x3FFFL
                3 -> size == 0x1FFFFFL
                4 -> size == 0x0FFFFFFFL
                else -> size == 0x00FFFFFFFFFFFFFFL
            }
            return if (isUnknown) (end - offset).toLong() else size
        }
    }
}
