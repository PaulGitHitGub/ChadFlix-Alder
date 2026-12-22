package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/** The only JSON boundary for room traffic. No source addresses, headers or free-form diagnostics. */
internal object RoomWire {
    const val LIMIT = 2048
    private const val MAX = 9007199254740991L
    private val handle = Regex("[A-Za-z0-9_-]{21}[AQgw]")
    val movie = Regex("tt[0-9]{7,10}")
    private val invite = Regex("[0-9]{4}")
    private val language = Regex("[a-z]{2,3}(-[A-Z]{2})?")
    private val visible = Regex("[\\p{L}\\p{N}\\p{S}]")
    private val unsafe = Regex("[\\p{Cc}\\p{Cs}\\p{Cf}\\p{Zl}\\p{Zp}]")
    // Match the Worker's ASCII classes even on Android's Unicode regex engine.
    private val privateText = Regex(
        """://|www\.|(?:javascript|mailto|magnet):|(?:data|file):[^ ]|(?:[0-9]{1,3}\.){3}[0-9]{1,3}|""" +
        """[a-z0-9-]\.(?:(?:com|org|net|edu|gov|io|co|uk|ca|de|app|dev|tv|me|gg|xyz|info|biz|site|link|ai|us|invalid)(?![a-z0-9_-])|[a-z]{2,}/)|""" +
        """(?:^|[^a-z0-9_])(?:bearer +|api[_ -]?key *[:=]|(?:token|password|secret)(?:[:=][^ ]| *[:=] *[a-z0-9_-]{8,}))|""" +
        """(?=[a-z0-9_-]*[0-9])(?=[a-z0-9_-]*[a-z])[a-z0-9_-]{32,}|</?[a-z][^>]*>""")
    private val reserved = Regex("^(host|you|system|server|admin)$|://|www\\.", RegexOption.IGNORE_CASE)
    private val phase = setOf("checking", "loading", "fileReady", "catching", "watching",
        "buffering", "buffered", "finished")
    private val modes = setOf("lobby", "running", "paused", "hold", "finished")
    private val causes = setOf("create", "start", "cancelStart", "play", "pause", "seek", "skip", "buffer",
        "continue", "finish", "title")
    private val errors = setOf("invalid", "badName", "version", "expired", "full", "busy", "forbidden",
        "timeout", "stale", "tooLong", "unavailable", "throttled", "pairExpired")
    private val closed = setOf("left", "removed", "replaced", "ended", "empty", "idle", "expired", "server", "noSuccessor")
    private val outgoing = mapOf(
        "PHONE" to "id action", "CONFIRM" to "id request allow",
        "CREATE" to "", "JOIN" to "code", "RESUME" to "route member proof g rev",
        "PING" to "a rev", "SNAPSHOT" to "id g rev", "INVITE" to "id term action",
        "REMOVE" to "id term member", "LEAVE" to "id", "END" to "id term g",
        "SET_TITLE" to "id term g rev movie duration fpsMilli", "STATUS" to "id g rev phase rtt",
        "REACT" to "id emoji",
        "READY" to "id g rev value", "START" to "id term g rev seq exclude",
        "CANCEL_START" to "id term g rev", "TRACKS" to "id g term audio subs", "RECAP" to "id g lang", "PAUSE" to "id g rev", "PLAY" to "id g rev",
        "SEEK" to "id g rev term media", "SKIP" to "id g rev term media", "CONTINUE" to "id g rev term",
        "COPIES" to "id g copies"
    )
    private val incoming = mapOf(
        "PAIR_OFFER" to "id challenge until", "PAIR_CHECK" to "request comparison until", "PAIRED" to "member active",
        "OPEN" to "route slot proof until", "WELCOME" to "member until resume nextId",
        "TITLE" to "g movie duration fpsMilli", "HOST" to "term member previous until",
        "PEOPLE" to "g seq members", "STATE" to "g rev mode media at until cause actor",
        "REACTION" to "seq member name emoji", "MESSAGE" to "seq member name text",
        "INVITATION" to "code until", "PONG" to "a b c rev", "ACK" to "id", "CLOSED" to "reason",
        "COPIES" to "member g copies", "RECAP_GRANT" to "id proof at until"
    )

    /** A chat message's most characters: two lines in the TV's 260 dp chat column (owner 2026-12-18); 160 bytes at most. */
    const val CHAT_MAX = 50

    fun validChat(s: String) = s.isNotBlank() && s == s.trim() && s.codePointCount(0, s.length) <= CHAT_MAX && // two lines on the TV
        s.toByteArray().size <= 160 && !unsafe.containsMatchIn(s) &&
        !privateText.containsMatchIn(Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase())

    private fun displayName(s: String) = s.codePointCount(0, s.length) in 1..24 &&
        s.toByteArray().size <= 64 && !unsafe.containsMatchIn(s)

    fun validName(s: String) = s.trim() == s && displayName(s) && visible.containsMatchIn(s) &&
        !reserved.containsMatchIn(Normalizer.normalize(s, Normalizer.Form.NFKC))

    private val subtitles = Regex("(${language.pattern}(:foreign)?)?")
    /** A film's audio language and its subtitles' ([RoomLanguages.wireSubs]), as [Languages.code] writes them. */
    fun validLanguages(audio: String, subs: String) = language.matches(audio) && subtitles.matches(subs)

    fun validFile(id: String, timing: RoomTiming) =
        movie.matches(id) && timing.duration in 1..21600000 && timing.fpsMilli in 1..1000000

    fun encode(type: String, vararg fields: Pair<String, Any>): String {
        val m = JSONObject().put("v", 1).put("type", type)
        for ((key, value) in fields) {
            require(!m.has(key))
            m.put(key, value)
        }
        validate(m, false)
        return m.toString().also { require(it.toByteArray().size <= LIMIT) }
    }

    // Android's JSONObject accepts loose JSON and collapses duplicate keys. Check the flat
    // envelope before decoding: scalars, or a list of scalars and of rows of them (PEOPLE, a level 5 host's COPIES).
    private val quoted = Regex(""""(?:[^"\\\x00-\x1f]++|\\(?:["\\/bfnrt]|u[0-9a-fA-F]{4}))*+"""")
    private val scalar = "(?:\"|true|false|0|[1-9][0-9]*+)"
    private val row = "\\[(?:$scalar(?:,$scalar)*+)?\\]"
    private val field = "\":(?:$scalar|\\[(?:(?:$scalar|$row)(?:,(?:$scalar|$row))*+)?\\])"
    private val whitespace = Regex("[ \\n\\r\\t]++")
    private val envelope = Regex("\\{$field(?:,$field){1,11}\\}")

    /** A message from the room this release takes; one it doesn't know is passed over, never a reason to leave. */
    fun known(type: String) = type == "ERROR" || type in incoming

    fun decode(text: String): JSONObject? {
        if (text.length > LIMIT || text.toByteArray().size > LIMIT) return null
        val tokens = whitespace.replace(quoted.replace(text, "\""), "")
        if (!envelope.matches(tokens)) return null
        return try {
            JSONObject(text).also {
                require(tokens.count { c -> c == ':' } == it.length())
                validate(it, true)
            }
        } catch (_: Exception) { null }
    }

    private fun number(value: Any, min: Long = 1, max: Long = MAX - 1) =
        (value is Int || value is Long) && (value as Number).toLong() in min..max

    private fun members(rows: JSONArray): Boolean {
        var last = 0L
        if (rows.length() !in 1..6) return false
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            // The server validates display names. Older Android Unicode tables lack newer symbols.
            if (row.length() != 5 || !number(row.get(0), last + 1) || !displayName(row.get(1) as String) ||
                (row.get(2) !in phase && row.get(2) != "joined" && row.get(2) != "reconnecting") ||
                row.get(3) !is Boolean || row.get(4) !is Boolean) return false
            last = row.getLong(0)
        }
        return true
    }

    /** Level 5: up to five distinct cuts, each `[duration, fpsMilli, fit]` with fit 0 too slow, 1 unknown, 2 fits. */
    private fun validCopies(list: JSONArray): Boolean {
        if (list.length() > 5) return false
        for (i in 0 until list.length()) {
            val cut = list.get(i) as? JSONArray ?: return false
            if (cut.length() != 3 || !number(cut.get(0), 1, 21600000) || !number(cut.get(1), 1, 1000000) ||
                !number(cut.get(2), 0, 2)) return false
            if ((0 until i).any { j -> list.getJSONArray(j).let { it.getLong(0) == cut.getLong(0) && it.getLong(1) == cut.getLong(1) } })
                return false
        }
        return true
    }

    /** What [cuts] says on the wire as COPIES. */
    fun copies(cuts: List<RoomAutoPick.Cut>) = JSONArray().apply {
        for (c in cuts) put(JSONArray().put(c.timing.duration).put(c.timing.fpsMilli).put(c.fit))
    }

    /** A COPIES frame's cuts. */
    fun cuts(list: JSONArray) = List(list.length()) { i ->
        list.getJSONArray(i).let { RoomAutoPick.Cut(RoomTiming(it.getLong(0), it.getInt(1)), it.getInt(2)) }
    }

    private fun validate(m: JSONObject, server: Boolean) {
        require(m.get("v") == 1)
        val type = m.get("type") as String
        val schema = when {
            // paired restores a phone; recap (level 5) offers The Story So Far.
            server && type == "WELCOME" -> "member until resume nextId" + (if (m.has("paired")) " paired" else "") +
                if (m.has("recap")) " recap" else ""
            server && type == "ERROR" -> if (m.has("id")) "reason retryMs id" else "reason retryMs"
            server -> incoming[type]
            type == "ATTACH" -> when {
                m.has("movie") -> "proof movie duration fpsMilli name"
                m.has("name") -> "proof name"
                else -> "proof"
            } + if (m.has("level")) " level" else "" // what this TV takes, said to a service that takes that
            // The presser's own frame, when a bound decoder pressed Pause.
            type == "PAUSE" && m.has("media") -> "id g rev media"
            else -> outgoing[type]
        }
            // The languages the host's film starts in: on its START, and on STATE to a TV that said it takes them.
            ?.let { if ((type == "START" || server && type == "STATE") && m.has("audio")) "$it audio subs" else it }
        if (server && schema == null) return // a later release's message ([known])
        require(schema != null)
        val keys = if (schema.isEmpty()) emptyList() else schema.split(' ')
        // A later release's field on the room's message is dropped, and costs this TV nothing. What this TV sends stays exact.
        if (server) for (extra in m.keys().asSequence().toSet() - keys - "v" - "type") m.remove(extra)
        require(m.length() == keys.size + 2)
        for (key in keys) {
            val v = m.get(key)
            require(when (key) {
                "route", "slot", "proof", "resume" -> handle.matches(v as String)
                "fpsMilli" -> number(v, 1, 1000000)
                "name" -> if (server) (v as String).toByteArray().size in 1..64 else validName(v as String)
                "emoji" -> number(v, 0, 5)
                "text" -> v is String // Drop content rejected locally without disrupting playback.
                "movie" -> movie.matches(v as String)
                "code" -> invite.matches(v as String)
                "audio", "lang" -> language.matches(v as String)
                "subs" -> subtitles.matches(v as String)
                "duration" -> number(v, 1, 21600000)
                "action" -> if (type == "PHONE") v == "offer" || v == "cancel" || v == "revoke" else v == "new"
                "challenge" -> handle.matches(v as String)
                "comparison" -> invite.matches(v as String)
                "allow", "active", "paired", "recap" -> v is Boolean
                "rtt" -> number(v, 0, 1500)
                "value" -> v is Boolean
                "exclude" -> v is JSONArray && v.length() <= 5 && (0 until v.length()).all { i ->
                    number(v.get(i)) && (0 until i).none { v.getLong(it) == v.getLong(i) }
                }
                "phase" -> v in phase
                "members" -> members(v as JSONArray)
                "copies" -> validCopies(v as JSONArray)
                "reason" -> v in (if (type == "ERROR") errors else closed)
                "retryMs" -> when (m.get("reason")) {
                    "throttled" -> number(v, 1, 3600000)
                    "busy" -> number(v, 0, 21600000)
                    else -> v == 0
                }
                "mode" -> v in modes
                "cause" -> v in causes
                "member" -> number(v, if (type == "HOST") 0 else 1)
                "until" -> number(v, if (type == "HOST" || type == "STATE") 0 else 1)
                "media" -> number(v, if (server) 0 else -MAX, MAX)
                "a", "b", "c", "at", "actor" -> number(v, 0)
                else -> number(v)
            })
        }
        if (type == "HOST") require((m.getLong("member") == 0L) == (m.getLong("until") > 0))
        if (type == "RECAP_GRANT") require(m.getLong("at") % 300_000L == 0L) // the room's cut: five-minute steps
    }
}
