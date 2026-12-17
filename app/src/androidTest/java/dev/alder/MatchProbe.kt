package dev.alder

import android.app.Activity
import android.app.Application
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import java.util.Locale

/** Run only through am instrument. No Activity, playback, cached answers or exception text. */
class MatchProbe : Instrumentation() {
    private var ids = emptyList<Int>()

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        val raw = arguments?.getString("ids").orEmpty()
        if (raw.length <= 220 && raw.matches(Regex("[1-9][0-9]{0,9}(,[1-9][0-9]{0,9}){0,19}"))) {
            val tokens = raw.split(',')
            val numbers = tokens.mapNotNull { it.toIntOrNull() }.distinct()
            if (numbers.size == tokens.size) ids = numbers
        }
        start()
    }

    // Skip the target's normal startup, including profile cleanup and progress saves.
    override fun callApplicationOnCreate(app: Application) = Unit

    override fun onStart() {
        if (ids.isEmpty()) {
            finish(Activity.RESULT_CANCELED, Bundle().apply { putString("stream", "Invalid ids\n") })
            return
        }
        val c = targetContext
        val inventory = runCatching {
            // Never trigger the account migration in Profiles.active.
            val prefs = c.getSharedPreferences("account", Context.MODE_PRIVATE)
            check(!prefs.contains("authKey") && prefs.contains("profiles") &&
                prefs.all.keys.none { it.startsWith("streamSource:") || it.startsWith("streamAddon:") })
            check(Http.saved == null)
            val active = requireNotNull(Profiles.active(c))
            val own = Stremio.probeAddons(active.authKey) {}.filter { it.providesStreams }
            val lent = Profiles.streamLenders(c).flatMap { lender ->
                Stremio.probeAddons(lender.authKey) {}.filter { it.shareable }
            }
            own to lent
        }.getOrNull()
        for (id in ids) {
            val start = SystemClock.elapsedRealtime()
            val errors = linkedSetOf<String>()
            val copies = linkedMapOf<Stream, RoomIdentity.Copy>()
            var seen = 0
            var read = 0
            val best = runCatching {
                if (inventory == null) {
                    errors += "inventory"
                    return@runCatching null
                }
                val movie = Tmdb.movieImdb(id)
                if (movie == null) {
                    errors += "metadata"
                    return@runCatching null
                }
                val tv = Device.of(c)
                val addons = StreamsResolver.mergeStreamAddons(inventory.first, inventory.second, "movie", movie)
                val rows = mutableListOf<Stream>()
                for (addon in addons) {
                    val left = 30000 - (SystemClock.elapsedRealtime() - start)
                    if (left <= 0) {
                        errors += "timeout"
                        break
                    }
                    val result = runCatching {
                        addon.streams("movie", movie, allowTorrents = false, timeoutMs = minOf(8000L, left).toInt())
                    }.onFailure { errors += "lookup" }.getOrNull() ?: continue
                    rows += result.playable.filter { it.playableOn(tv) && StreamsResolver.wanted(c, it) }
                }
                val ranked = StreamsResolver.rank(c, rows, movie, movie)
                val candidates = RoomIdentity.guestCandidates(ranked).toList()
                seen = candidates.size
                if (seen == 0) errors += "empty"
                // Without the other TV's timing, a lower-ranked copy may be its only match.
                val began = SystemClock.elapsedRealtime()
                fun stopped() = SystemClock.elapsedRealtime() - began >= 30000
                for (row in candidates) {
                    if (stopped()) break
                    read++
                    val copy = RoomIdentity.pick(movie, listOf(row), 0, null, null, ::stopped)
                    if (copy == null) errors += "header" else copies[row] = copy
                }
                if (stopped()) errors += "timeout"
                RoomIdentity.select(candidates, { false }, copies::get)
            }.onFailure { errors += "probe" }.getOrNull()
            val elapsed = String.format(Locale.US, "%.3f", (SystemClock.elapsedRealtime() - start) / 1000.0)
            val sig = copies.values.joinToString(",") { "${it.timing.duration}:${it.timing.fpsMilli}:${it.row.height}" }
            val line = "MATCHPROBE id=$id seen=$seen read=$read ms=${best?.timing?.duration ?: 0}" +
                " fpsMilli=${best?.timing?.fpsMilli ?: 0} height=${best?.row?.height ?: 0} seconds=$elapsed" +
                " errors=${errors.joinToString(",").ifEmpty { "-" }} sig=${sig.ifEmpty { "-" }}\n"
            sendStatus(0, Bundle().apply { putString("stream", line) })
        }
        finish(Activity.RESULT_OK, Bundle())
    }
}
