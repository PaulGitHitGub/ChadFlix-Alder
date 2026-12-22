package dev.alder

import android.content.Context
import android.graphics.ImageFormat
import android.media.ImageReader
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceUtil
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.URL

// Same monotonic clock on the loader and main thread. Never print request or source data.
internal inline fun roomPhase(detail: () -> String) {
    if (Log.isLoggable("RoomSeek", Log.DEBUG))
        Log.d("RoomSeek", "atMs=${SystemClock.elapsedRealtime()} phase=${detail()}")
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class RoomRangeTrace : TransferListener {
    private var began = 0L
    private var first = false

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        began = SystemClock.elapsedRealtime()
        first = true
        roomPhase { "request range=${dataSpec.position > 0}" }
    }

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        roomPhase { "response openMs=${SystemClock.elapsedRealtime() - began}" }
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (!first || bytesTransferred <= 0) return
        first = false
        roomPhase { "firstByte requestMs=${SystemClock.elapsedRealtime() - began}" }
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
}

/** A row's link is answered anew on every request, so a later range of one open copy could come
 *  from another server or, when the link changes its answer, from another file. Every range goes to
 *  the address the first one came from for as long as that answers, and an answer of another size
 *  is refused here instead of being parsed as more of the same film.
 *
 *  A full buffer stops the reads, and an answer left unread through a pause or a lobby wait of over
 *  a minute went on with bytes the parser refused (pass 8, five of five). So an answer nobody read
 *  for [STALE] is dropped, and the next byte is asked for again. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class RoomRanges(private val link: Uri, private val http: DataSource.Factory) : DataSource.Factory {
    @Volatile private var pin: Uri? = null
    @Volatile private var size = C.LENGTH_UNSET.toLong()
    private val born = RoomFault.drops

    private companion object { const val STALE = 20000L }

    // The loader's next try asks the link again. A cancelled read says nothing about the address.
    private fun failed(e: IOException) {
        val cause = e.cause ?: e
        if (cause is SocketTimeoutException || cause !is InterruptedIOException) pin = null
    }

    override fun createDataSource(): DataSource {
        val upstream = http.createDataSource()
        return object : DataSource by upstream {
            private var asked: DataSpec? = null
            private var got = 0L
            private var left = 0L
            private var readAt = 0L

            override fun open(dataSpec: DataSpec): Long {
                if (RoomFault.armed) RoomFault.gate(born)
                asked = null
                if (dataSpec.uri != link) return upstream.open(dataSpec)
                left = try {
                    upstream.open(pin?.let(dataSpec::withUri) ?: dataSpec)
                } catch (e: IOException) {
                    failed(e)
                    throw e
                }
                if (dataSpec.length == C.LENGTH_UNSET.toLong() && left != C.LENGTH_UNSET.toLong()) {
                    val total = dataSpec.position + left
                    if (size == C.LENGTH_UNSET.toLong()) size = total
                    else if (total != size) {
                        pin = null
                        upstream.close()
                        throw IOException("Room copy changed size")
                    }
                }
                pin = upstream.uri
                asked = dataSpec
                got = 0
                readAt = SystemClock.elapsedRealtime()
                return left
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (RoomFault.armed) RoomFault.gate(born)
                val idle = SystemClock.elapsedRealtime() - readAt
                // An answer read to its end has no next byte to ask for: the film's last range ends the file.
                asked?.takeIf { idle > STALE && (left == C.LENGTH_UNSET.toLong() || got < left) }?.let {
                    roomPhase { "reread idleMs=$idle" }
                    DataSourceUtil.closeQuietly(upstream)
                    open(it.subrange(got))
                }
                val read = try {
                    upstream.read(buffer, offset, length)
                } catch (e: IOException) {
                    failed(e)
                    throw e
                }
                if (read > 0) got += read
                readAt = SystemClock.elapsedRealtime()
                return read
            }
        }
    }
}

/** Kept in memory only. Ownership of the paused player and opened source moves to PlayerActivity once. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class RoomAudio(@Volatile var pcm: Boolean) : AnalyticsListener {
    // The track can initialize before the paused decoder moves to PlayerActivity.
    var outputPcm = false
        private set

    override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
        outputPcm = Util.isEncodingLinearPcm(audioTrackConfig.encoding)
    }
}

internal data class RoomFile @JvmOverloads constructor(
    val movie: RoomMovie, val source: PlaybackSource, val opened: Opened, val decoder: ExoPlayer,
    val processor: DialogueAudioProcessor, val renderer: OffsettableTextRenderer?, val ownsDecoder: Boolean,
    val timing: RoomTiming, val copy: RoomIdentity.Copy?, val audio: RoomAudio = RoomAudio(false),
    val aimedRev: Long = 0
) {
    fun matches(view: RoomSession.Snapshot?) = view != null && movie.id == view.title.getString("movie") &&
        timing.matches(RoomTiming(view.title.getLong("duration"), view.title.getInt("fpsMilli")))

    fun close() {
        if (ownsDecoder) decoder.release() else decoder.stop()
        opened.close()
    }
}

/** One ranked lookup, header checks and a single paused open. No second decoder when a film is rechecked in the player. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class RoomPreparation(
    private val app: Context, private var movie: RoomMovie, private val selected: Stream?,
    private val session: RoomSession?, private val view: RoomSession.Snapshot?,
    private val owner: PlayerActivity?, private val metadata: (RoomMovie) -> Unit, private val done: (RoomFile?) -> Unit
) : Cancellable {
    private val main = Handler(app.mainLooper)
    private var chosen: RoomIdentity.Copy? = null
    private val previous = owner?.retainedRoomFile()?.takeIf { it.matches(view) }
    private var lookup: Cancellable? = null
    @Volatile private var stopped = false
    private var decoder: ExoPlayer? = null
    private var output: ImageReader? = null
    private var opened: Opened? = null
    private var listener: Player.Listener? = null
    private val processor = DialogueAudioProcessor()
    private var renderer: OffsettableTextRenderer? = null
    private val audio = owner?.roomAudio ?: RoomAudio(Settings.decodeAudio(app))
    // A guest waiting for the host's TV to switch to a cut it has (level 5) is still checking, not failed.
    private val deadline: Runnable = object : Runnable {
        override fun run() {
            if (session?.awaitingCut == true) main.postDelayed(this, 1000) else finish(null)
        }
    }
    private val timeout = Runnable { finish(null) }

    fun begin() {
        main.postDelayed(deadline, 60000)
        // A returning participant still owns the verified, paused decoder. RoomExit
        // checks generation and inclusion. A new seat or a source retry needs its own check.
        val rejoining = selected == null && session?.lobby?.needsFileCheck == true && session.exit?.canPlayAlone == true
        if (previous != null && (view?.isHost == true || rejoining)) {
            main.post { finish(previous.copy(ownsDecoder = false)) }
            return
        }
        if (selected != null) {
            // Reuse the bound guest's evidence only for this exact retry row. inspect still
            // fingerprints direct files and validates the timing against the current title.
            if (view != null && !view.isHost) chosen = owner?.roomEvidence(selected, view)
            main.post { open(selected) }
            return
        }
        val key = Profiles.active(app)?.authKey
        val id = movie.id
        if (key != null) roomMetadata(main, key, id) { info ->
            if (!stopped) movie = info
            metadata(info) // The visible no-match card can outlive the seat.
        }
        lookup = StreamsResolver.resolve(app, "movie", id, id, key, onPreferredReady = {}, onReady = {},
            onFallback = { finish(null) }, onRanked = ranked@{ rows, incomplete ->
                if (stopped || view == null || session == null) return@ranked
                lookup = null
                if (view.isHost) {
                    val row = RoomIdentity.guestCandidates(rows).firstOrNull()
                    if (row == null) finish(null) else open(row)
                    return@ranked
                }
                if (session.lobby?.you?.ready != false) return@ranked finish(null)
                session.matchGuest(view, rows.distinct(), expected(), previous?.copy, incomplete = incomplete) { copy ->
                    if (!stopped) {
                        if (previous != null && previous.copy === copy) finish(previous.copy(ownsDecoder = false))
                        else {
                            chosen = copy
                            open(copy.row)
                        }
                    }
                }
            })
    }

    private fun expected() = movie.facts.maxOfOrNull { HomeStyle.runtimeMs(it) } ?: 0L

    private fun releaseAttempt() {
        main.removeCallbacks(timeout)
        decoder?.let { player ->
            listener?.let(player::removeListener)
            player.stop()
            player.clearMediaItems()
        }
        listener = null
        opened?.close()
        opened = null
    }

    private fun open(row: Stream) {
        if (stopped) return
        roomPhase { "resolve" }
        val stale = { stopped }
        Screen.pool.execute {
            if (stale()) return@execute
            val link = runCatching { row.open(app, canceled = stale) }.getOrNull()
            main.post {
                if (closeStaleOpen(link, stale())) return@post
                if (link == null) return@post finish(null)
                roomPhase { "resolved" }
                opened = link
                try {
                    val player = decoder ?: makePlayer().also { decoder = it }
                    val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
                        .setDefaultRequestProperties(link.headers).setReadTimeoutMs(link.readTimeoutMs)
                    if (Log.isLoggable("RoomSeek", Log.DEBUG)) http.setTransferListener(RoomRangeTrace())
                    val item = MediaItem.fromUri(link.url)
                    val source = DefaultMediaSourceFactory(RoomRanges(item.localConfiguration!!.uri, http)).createMediaSource(item)
                    val start = reopenPosition()
                    val aimedRev = if (start > 0) session?.snapshot?.rev ?: 0 else 0
                    val began = SystemClock.elapsedRealtime()
                    roomPhase { "prepare reopen=${start > 0}" }
                    listener = object : Player.Listener {
                        var frame = false
                        var left = owner != null // the lobby's surface; the player screen keeps its own
                        var checking = false
                        override fun onPlayerError(error: PlaybackException) {
                            main.post {
                                if (stale()) return@post
                                if (!audio.pcm && audioOutputFailure(error.errorCode) && !checking) {
                                    audio.pcm = true
                                    frame = left && owner == null // off the lobby's surface no first picture comes again
                                    player.prepare()
                                } else finish(null)
                            }
                        }
                        override fun onRenderedFirstFrame() { frame = true; verify() }
                        override fun onPlaybackStateChanged(state: Int) = verify()

                        fun verify() {
                            if (stale() || checking || !frame || player.playbackState != Player.STATE_READY) return
                            main.removeCallbacks(timeout)
                            if (!left) { // the checks wait for the film to be ready again
                                left = true
                                main.postDelayed(timeout, link.startWait ?: 12000L)
                                player.leaveLobbySurface()
                                return
                            }
                            checking = true
                            roomPhase { "verify frameReadyMs=${SystemClock.elapsedRealtime() - began}" }
                            val duration = player.duration
                            if (!player.isCurrentMediaItemSeekable || player.isCurrentMediaItemLive || player.playWhenReady ||
                                player.currentManifest is androidx.media3.exoplayer.hls.HlsManifest) {
                                main.post { if (!stale()) finish(null) }
                                return
                            }
                            val expected = expected()
                            val hostDuration = view?.title?.getLong("duration") ?: duration
                            val id = movie.id
                            val host = view == null || view.isHost
                            val fps = if (host) player.videoFormat?.frameRate else null
                            Screen.pool.execute {
                                val evidence = if (host) null else runCatching {
                                    RoomIdentity.inspect(id, row, URL(link.url), link.headers, expected, chosen, stale)
                                }.getOrNull()
                                val timing = if (host) RoomTiming.forHost(runCatching {
                                    RoomIdentity.hostTiming(row, URL(link.url), link.headers, expected, stale)
                                }.getOrNull(), duration, fps) else evidence?.timing
                                main.post complete@{
                                    if (stale()) return@complete
                                    roomPhase { "checked prepareMs=${SystemClock.elapsedRealtime() - began}" }
                                    if (timing == null || chosen?.timing?.matches(timing) == false ||
                                        !RoomIdentity.playable(duration, hostDuration, expected, row.debrid != null, false) ||
                                        kotlin.math.abs(duration - timing.duration) > 1000 ||
                                        player.playbackState != Player.STATE_READY) return@complete finish(null)
                                    if (start > 0) session?.landings?.record(SystemClock.elapsedRealtime() - began, open = true)
                                    finish(RoomFile(movie, PlaybackSource(row), link, player, processor, renderer,
                                        owner == null, timing, evidence, audio, aimedRev))
                                }
                            }
                        }
                    }.also(player::addListener)
                    main.postDelayed(timeout, link.startWait ?: 12000L)
                    player.setMediaSource(source, start)
                    player.prepare()
                } catch (_: Exception) { finish(null) }
            }
        }
    }

    // A local retry follows the latest room anchor, never the personal resume point. A room that
    // plays on is met ahead by what this TV's reopens take, and stops nobody. With nobody else in
    // the film the room holds its place for this TV, so it opens right there.
    fun reopenPosition(): Long {
        val lobby = session?.lobby
        if (owner == null || view == null || session?.snapshot?.g != view.g || lobby?.you?.included != true) return 0
        val ahead = if (lobby.mode == "running" && lobby.accompanied) session.landings.lead(open = true) else 0
        return (session.positionMs() + ahead).coerceIn(0, (view.title.getLong("duration") - 1000).coerceAtLeast(0))
    }

    private fun makePlayer(): ExoPlayer {
        if (owner != null) return requireNotNull(owner.roomDecoder())
        processor.enabled = Settings.clearDialogue(app)
        // A paused frame requires a real output until the activity's PlayerView takes over.
        output = ImageReader.newInstance(16, 16, ImageFormat.PRIVATE, 2)
        return moviePlayer(app, processor, { audio.pcm }, { renderer = it }, offScreen = true).apply {
            decoder = this
            addAnalyticsListener(audio)
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(Settings.audioLanguage(app)).build()
            setVideoSurface(output!!.surface) // once only: [LobbyVideoRenderer] takes the next one for the screen's
        }
    }

    override fun cancel() {
        if (stopped) return
        stopped = true
        main.removeCallbacks(deadline)
        lookup?.cancel()
        session?.cancelGuestMatch()
        releaseAttempt()
        if (owner == null) decoder?.release()
        output?.close()
    }

    private fun finish(result: RoomFile?) {
        if (stopped) return
        if (result != null) {
            listener?.let(result.decoder::removeListener)
            if (owner == null) result.decoder.clearVideoSurface()
            decoder = null
            opened = null
        }
        cancel()
        done(result)
    }
}

/**
 * A guest's (or a finished room's) movie name, facts and art, without looking up any streams. What the host's title page gives
 * its lobby: the rating (IMDb's when the add-on has none) and the title-free backdrop ([Tmdb.backdropNow]), else the add-on's
 * art, so every TV shows one picture ([RoomAdapter.roomArt]). [done] runs at once, then again when a lookup adds to it.
 */
internal fun roomMetadata(main: Handler, key: String, id: String, done: (RoomMovie) -> Unit) {
    Screen.pool.execute {
        val meta = runCatching {
            Stremio.addons(key).let { it.savedMeta("movie", id) ?: it.meta("movie", id) }
        }.getOrNull() ?: return@execute
        if (meta.name.isBlank() || meta.name == id) return@execute
        fun movie(cert: String?, art: String?) = RoomMovie(id, meta.name, cert,
            listOfNotNull(meta.year?.take(4), meta.genres.firstOrNull(), meta.runtime), meta.logo, art)
        Tmdb.readSavedBackdrops()
        val kept = Tmdb.savedBackdrop(id)
        val cert = meta.certification ?: knownCertificate(id)
        // Review 14 (S1): the add-on's art at once (a guest's lobby had none until TMDb answered), and the kept backdrop in
        // its place once looked up: one change, before the count. From the count on the room's art stays ([RoomAdapter]).
        main.post { done(movie(cert, kept ?: meta.background)) }
        if (kept != null && cert != null) return@execute
        val found = movie(cert ?: imdbCertificateOnce(id), kept ?: Tmdb.backdropNow(id) ?: meta.background)
        main.post { done(found) }
    }
}
