package dev.alder

import androidx.media3.common.MimeTypes

/**
 * The Story So Far's text, from an add-on subtitle file ([SubtitleFiles.prepare] made it UTF-8 and named its format): [cues]
 * reads SRT, WebVTT or ASS, then [upTo] keeps only the lines that end before the room's cut, as plain dialogue (no times,
 * numbers, tags or subtitle-maker lines), the most recent [MAX_BYTES] at most. No network.
 */
internal object RecapText {
    class Cue(val start: Long, val end: Long, val text: String)

    /** A recap is offered from ten minutes in (owner 2026-12-18). */
    const val FROM_MS = 600_000L
    /** About 22k tokens: over it the start goes (the film's overview covers it). Room under the service's 120 KB for the
     *  JSON's escapes (quotes, slashes and line breaks take two bytes each). */
    const val MAX_BYTES = 90 * 1024
    /** The longest recap the service sends, in characters (code points): what the lobby's card holds by visible length.
     *  The Worker's MAX_RECAP_CHARS is the same. */
    const val MAX_RECAP_CHARS = 700

    private val arrow = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
    private val assTime = Regex("""(\d+):(\d{2}):(\d{2})[.,](\d{1,3})""")
    private val drawing = Regex("""\\p[1-9]""") // ASS {\p1}: what follows is a vector drawing, not words
    private val tags = Regex("""\{[^}]*\}|<[^>]*>""")
    private val credit = Regex("""://|www\.|@|\.(?:com|org|net|io|tv)\b|subtitles?\s+(?:by|from)|sub(?:title)?s?\s*:|""" +
        """sync(?:ed|hroni[sz]ed)?\s+(?:by|and|&)|resync|opensubtitles|subdl|addic7ed|podnapisi|advertise|""" +
        """caption(?:s|ed|ing)?\s+by|(?:translated|corrected|ripped|encoded)\s+by|downloaded\s+from""", RegexOption.IGNORE_CASE)

    /** The file's cues, or null when it has none or runs past the film's [durationMs] + 2 % (made for another, longer cut).
     *  A file that runs short (PAL 25 fps timing is 4.3 % fast; a theatrical file on an extended cut) runs ahead of the room
     *  instead: [cut] keeps that from giving away what is still to come. */
    fun cues(text: String, mimeType: String, durationMs: Long): List<Cue>? {
        val cues = if (mimeType == MimeTypes.TEXT_SSA) ass(text) else timed(text)
        if (cues.isEmpty() || cues.maxOf { it.end } > durationMs + durationMs / 50) return null
        return cues
    }

    /** Where the text stops for the room's cut [at]: 5 % before it, so a file timed up to 5 % fast (PAL's 4.3 %, a few
     *  seconds of drift) still ends before the room's place. */
    fun cut(at: Long) = at - at / 20

    /** Where the text sent for [at] ends, down to the minute: the card's "Up to" time. The service names the same clock to
     *  the model (recap.js shownEnd). */
    fun shownEnd(at: Long) = cut(at) / 60_000 * 60_000

    /** For TV tests' timing: when this TV's join code was entered (elapsedRealtime), 0 when it did not join by code. */
    @Volatile @JvmField var since = 0L
    /** One RoomRecap debug line per recap step (adb shell setprop log.tag.RoomRecap DEBUG) with the ms since [since]: the step's name only, never text or URLs. */
    fun lap(step: String) {
        val at = since
        if (at > 0) runCatching {
            if (android.util.Log.isLoggable("RoomRecap", android.util.Log.DEBUG))
                android.util.Log.d("RoomRecap", "step=$step ms=${android.os.SystemClock.elapsedRealtime() - at}")
        }
    }

    /** The service's reply to POST /recap: its recap, or null for anything but HTTP 200 with a JSON `recap` string of 1 to
     *  [MAX_RECAP_CHARS] characters in at most [maxBytes] of valid UTF-8 (`{"none":true}` included). */
    fun reply(code: Int, bytes: ByteArray?, maxBytes: Int): String? = try {
        if (code != 200 || bytes == null || bytes.size > maxBytes) null
        else (org.json.JSONObject(bytes.decodeToString(throwOnInvalidSequence = true)).opt("recap") as? String)?.trim()
            ?.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= MAX_RECAP_CHARS }
    } catch (_: Exception) { null }

    /** The dialogue of every cue that ends by [at], in order, one line each, repeats and subtitle-maker lines gone, the most
     *  recent [MAX_BYTES] in whole lines. Null when nothing is left. */
    fun upTo(cues: List<Cue>, at: Long): String? {
        val kept = ArrayList<String>()
        for (cue in cues.sortedBy { it.start }) {
            if (cue.end > at) continue
            for (raw in clean(cue.text).lines()) {
                val line = raw.trim()
                if (line.isNotEmpty() && !credit.containsMatchIn(line) && line != kept.lastOrNull()) kept += line
            }
        }
        var bytes = 0
        var from = kept.size
        while (from > 0) {
            val size = kept[from - 1].toByteArray().size + 1 // and its line break
            if (bytes + size > MAX_BYTES + 1) break
            bytes += size
            from--
        }
        return kept.subList(from, kept.size).joinToString("\n").ifEmpty { null }
    }

    /** [s] cut to [maxBytes] of UTF-8, never inside a character. */
    fun fit(s: String, maxBytes: Int): String {
        var end = 0
        var bytes = 0
        while (end < s.length) {
            val cp = s.codePointAt(end)
            bytes += when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            if (bytes > maxBytes) break
            end += Character.charCount(cp)
        }
        return s.substring(0, end)
    }

    /** The language this TV shows its screens in ([Settings.appLanguage], else the TV's), as the service takes it: one of the
     *  app's eight, else English. */
    fun language(tag: String): String =
        Languages.code(tag)?.takeIf { it in setOf("ar", "de", "es", "fr", "hi", "it", "pt", Languages.BRAZIL) } ?: "en"

    private fun ms(h: String, m: String, s: String, fraction: String) =
        ((h.ifEmpty { "0" }.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + fraction.padEnd(3, '0').toLong()

    // SRT and WebVTT: a time line, then the cue's lines up to a blank one (or, with the blank line missing, up to the next
    // cue's number and time line). Numbers, NOTE and STYLE blocks have no time line.
    private fun timed(text: String): List<Cue> {
        val lines = text.lines()
        val out = ArrayList<Cue>()
        var i = 0
        while (i < lines.size) {
            val g = arrow.find(lines[i++])?.groupValues ?: continue
            val words = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank() && !arrow.containsMatchIn(lines[i]) &&
                !(lines[i].isDigitsOnly() && arrow.containsMatchIn(lines.getOrElse(i + 1) { "" }))) words.append(lines[i++]).append('\n')
            val start = ms(g[1], g[2], g[3], g[4])
            val end = ms(g[5], g[6], g[7], g[8])
            if (end >= start) out += Cue(start, end, words.toString())
        }
        return out
    }

    // ASS/SSA: Dialogue lines under [Events], fields as its Format line names them; the text is always the last field.
    private fun ass(text: String): List<Cue> {
        val out = ArrayList<Cue>()
        var events = false
        var start = 1
        var end = 2
        var count = 10 // Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.startsWith("[")) { events = line.equals("[Events]", ignoreCase = true); continue }
            if (!events) continue
            if (line.startsWith("Format:", ignoreCase = true)) {
                val names = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                start = names.indexOf("start")
                end = names.indexOf("end")
                count = names.size
                continue
            }
            if (!line.startsWith("Dialogue:", ignoreCase = true) || start < 0 || end < 0) continue
            val fields = line.substringAfter(':').trimStart().split(',', limit = count)
            if (fields.size < count || drawing.containsMatchIn(fields.last())) continue
            val a = assTime.matchEntire(fields[start].trim())?.groupValues ?: continue
            val b = assTime.matchEntire(fields[end].trim())?.groupValues ?: continue
            out += Cue(ms(a[1], a[2], a[3], a[4]), ms(b[1], b[2], b[3], b[4]), fields.last())
        }
        return out
    }

    private fun String.isDigitsOnly() = isNotBlank() && trim().all(Char::isDigit)

    // ASS line breaks and hard spaces, override and HTML-style tags, WebVTT's few entities.
    private fun clean(text: String) = tags.replace(text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " "), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
}
