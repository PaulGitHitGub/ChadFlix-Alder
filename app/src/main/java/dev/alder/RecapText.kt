package dev.alder

import androidx.media3.common.MimeTypes

/**
 * The Story So Far's text, from an add-on subtitle file ([SubtitleFiles.prepare] made it UTF-8 and named its format): [cues]
 * reads SRT, WebVTT or ASS, then [upTo] keeps only the lines that end before the room's cut, as plain dialogue (no times,
 * numbers, tags or subtitle-maker lines), the most recent [MAX_BYTES] at most. Pure: no Android, no network.
 */
internal object RecapText {
    class Cue(val start: Long, val end: Long, val text: String)

    /** A recap is offered from ten minutes in (owner 2026-12-18). */
    const val FROM_MS = 600_000L
    /** About 24k tokens: over it the start goes (the film's overview covers it). */
    const val MAX_BYTES = 96 * 1024
    /** The longest recap the service sends, in characters (code points): what the lobby's card holds by visible length.
     *  The Worker's MAX_RECAP_CHARS is the same. */
    const val MAX_RECAP_CHARS = 700

    private val arrow = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):(\d{2})[,.](\d{1,3})""")
    private val assTime = Regex("""(\d+):(\d{2}):(\d{2})[.,](\d{1,3})""")
    private val tags = Regex("""\{[^}]*\}|<[^>]*>""")
    private val credit = Regex("""://|www\.|@|\.(?:com|org|net|io|tv)\b|subtitles?\s+(?:by|from)|sub(?:title)?s?\s*:|""" +
        """sync(?:ed|hroni[sz]ed)?\s+(?:by|and|&)|resync|opensubtitles|subdl|addic7ed|podnapisi|advertise|""" +
        """caption(?:s|ed|ing)?\s+by|(?:translated|corrected|ripped|encoded)\s+by|downloaded\s+from""", RegexOption.IGNORE_CASE)

    /** The file's cues, or null when it has none or runs past the film's [durationMs] + 2 % (another cut, or PAL timing that
     *  would run ahead of the room and give away what is still to come). */
    fun cues(text: String, mimeType: String, durationMs: Long): List<Cue>? {
        val cues = if (mimeType == MimeTypes.TEXT_SSA) ass(text) else timed(text)
        if (cues.isEmpty() || cues.maxOf { it.end } > durationMs + durationMs / 50) return null
        return cues
    }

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
    fun language(tag: String): String {
        val parts = tag.replace('_', '-').split('-')
        val base = parts[0].lowercase()
        return when {
            base == "pt" && parts.drop(1).any { it.equals("BR", ignoreCase = true) } -> Languages.BRAZIL
            base in setOf("ar", "de", "es", "fr", "hi", "it", "pt") -> base
            else -> "en"
        }
    }

    private fun ms(h: String, m: String, s: String, fraction: String) =
        ((h.ifEmpty { "0" }.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + fraction.padEnd(3, '0').toLong()

    // SRT and WebVTT: a time line, then the cue's lines up to a blank one. Numbers, NOTE and STYLE blocks have no time line.
    private fun timed(text: String): List<Cue> {
        val lines = text.lines()
        val out = ArrayList<Cue>()
        var i = 0
        while (i < lines.size) {
            val g = arrow.find(lines[i++])?.groupValues ?: continue
            val words = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank()) words.append(lines[i++]).append('\n')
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
            if (fields.size < count) continue
            val a = assTime.matchEntire(fields[start].trim())?.groupValues ?: continue
            val b = assTime.matchEntire(fields[end].trim())?.groupValues ?: continue
            out += Cue(ms(a[1], a[2], a[3], a[4]), ms(b[1], b[2], b[3], b[4]), fields.last())
        }
        return out
    }

    // ASS line breaks and hard spaces, override and HTML-style tags, WebVTT's few entities.
    private fun clean(text: String) = tags.replace(text.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " "), "")
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
}
