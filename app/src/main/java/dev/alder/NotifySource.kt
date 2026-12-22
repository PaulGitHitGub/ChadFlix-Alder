package dev.alder

import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale

private val veto = Regex("""(?i)(?<![\p{L}\d])(?:(?:bd|br|hd|web(?:rip)?)[ ._-]?scr(?:eener)?|uncached|📥[ ]*download|p[ ._-]?dvd(?:rip)?|s[ ._-]print)(?![\p{L}\d])""")
private val video = Regex("""(?i)(?<![\p{L}\d])(?:web(?:[ ._-]?(?:dl|rip))?|blu[ ._-]?ray|bd[ ._-]?rip|brrip|remux|[hs]dtv|dvd(?:rip)?|(?:360|480|576|720|1080|2160)[pi]|4k|uhd)(?![\p{L}\d])""")
private val file = Regex("""(?im)\S\.(?:mkv|mp4|avi|webm|mov|m4v|ts|m2ts|mpe?g|wmv|flv|ogv|vob|3gp)[ \t]*$""")
private val noPeers = Regex("""(?i)(?:\b(?:seeds?|seeders?|peers?)\s*[:=]?\s*0\b|\b0\s+(?:seeds?|seeders?|peers?)\b)""")
private val providerName = Regex("""[\p{L}\d ._-]{1,30}""")

internal fun Addon.notifyEligible(id: String, type: String = "movie"): Boolean {
    if (official || !providesStreams || !serves("stream", type, id)) return false
    val address = runCatching { URI(transportUrl) }.getOrNull() ?: return false
    val host = address.host?.lowercase()?.trimEnd('.') ?: return false
    return address.scheme in listOf("http", "https") && !onThisDevice(transportUrl) &&
        host != "localhost" && !host.endsWith(".localhost") && !host.startsWith("127.") &&
        host != "[::1]" && host != "[0:0:0:0:0:0:0:1]" && host != "0.0.0.0"
}

/** An add-on's answer: its first good copy ([hit], for the label), whether it could be read whole, and its good copies' [groups]. */
internal data class NotifyAnswer(val hit: Stream? = null, val complete: Boolean = false, val groups: Set<String> = emptySet())

// Parse both title and description before Stream.from's fallback loses one. A bad or opaque answer
// cannot erase yesterday's match. Enough agreeing groups ([CinemaOnly.goodRule]) win over any number of incomplete answers.
/** [any]: every playable copy that isn't a camera or screener one counts, whatever it was taken from and whatever its size. */
internal fun notifyAnswer(body: String, tv: Device, torrents: Boolean, runtimeMin: Int, any: Boolean = false): NotifyAnswer {
    val all = runCatching { JSONObject(body).getJSONArray("streams") }.getOrNull() ?: return NotifyAnswer()
    var complete = true
    var hit: Stream? = null
    val groups = HashSet<String>()
    for (i in 0 until all.length()) {
        if (Thread.currentThread().isInterrupted) return NotifyAnswer()
        val raw = all.optJSONObject(i)
        val s = raw?.let { runCatching { Stream.from(it, torrents) }.getOrNull() }
        if (s == null) { complete = false; continue }
        val hints = raw.optJSONObject("behaviorHints")
        val fields = listOfNotNull(raw.text("name"), raw.text("title"), raw.text("description"), s.filename)
        if (s.cam || !s.isVideo || !StreamsResolver.notUncached(s) ||
            fields.any { CAMERA_TAG.containsMatchIn(it) || veto.containsMatchIn(it) || ('[' in it && debridOf(it, s.url)?.cached == false) } ||
            listOfNotNull(raw, hints).any { it.optBoolean("isCam") || it.optBoolean("isScreener") || !it.optBoolean("cached", true) }) continue
        if (s.torrent != null && (s.seeders == 0 || raw.optInt("seeders", -1) == 0 || raw.optInt("peers", -1) == 0 ||
                fields.any { noPeers.containsMatchIn(it) || seedersIn(it) == 0 })) continue
        if (!s.playableOn(tv) || (s.torrent == null && runCatching { URI(s.url).let { it.host != null &&
                    (it.scheme == "https" || it.scheme == "http") } }.getOrDefault(false).not()) ||
            fields.none { video.containsMatchIn(it) || file.containsMatchIn(it) }) {
            complete = false
            continue
        }
        if (any) { if (hit == null) hit = s; continue }
        // Owner 2026-12-18: only a Web, Blu-ray or Remux copy counts ([Stream.goodCopy]); an untagged "(other)" file is a miss.
        // 2026-12-19: big enough for the film's runtime too, and its group counted (the verdict's rule).
        if (!s.bigEnough(runtimeMin)) continue
        val group = s.group
        if (!s.goodCopy(group)) continue
        if (hit == null) hit = s
        groups += group.orEmpty()
    }
    return NotifyAnswer(hit, complete, groups)
}

private fun Screen.sourceParts(s: Stream) = listOfNotNull(when (s.height) { 2160 -> "4K"; 0 -> null; else -> "${s.height}p" },
    s.releaseType.takeUnless { it == R.string.streams_other_release }?.let { getString(it) })

/** A ready poster's corner and the arrival notice: "4K · Web" (no add-on name: it's kept with the alert). */
internal fun Screen.sourceTier(s: Stream) = sourceParts(s).joinToString(" · ").ifEmpty { null }

internal fun Screen.sourceLabel(addon: Addon, s: Stream): String {
    val label = sourceParts(s).joinToString(" ").ifEmpty { getString(R.string.notify_ready_now) }
    val provider = addonShortName(addon.name).takeIf(providerName::matches) ?: return label
    return getString(R.string.notify_from, label, provider)
}

internal const val MAX_RETRY = 7 * CinemaOnly.DAY_MS

internal fun notifyRetry(now: Long, header: String?): Long {
    header?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.let { return now + it.coerceAtMost(MAX_RETRY / 1000) * 1000 }
    return runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).parse(header!!)?.time }
        .getOrNull()?.takeIf { it > now }?.coerceAtMost(now + MAX_RETRY) ?: (now + SIX_HOURS)
}
