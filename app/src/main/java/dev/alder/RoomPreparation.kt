package dev.alder

import android.content.Context
import android.graphics.ImageFormat
import android.media.ImageReader
import android.os.Handler
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.net.URL
import java.security.SecureRandom
import java.util.Base64

/** Kept in memory only. Ownership of the paused player and opened source moves to PlayerActivity once. */
internal class RoomFile(
    val movie: RoomMovie, val source: PlaybackSource, val opened: Opened, val decoder: ExoPlayer,
    val processor: DialogueAudioProcessor, val renderer: OffsettableTextRenderer?, val ownsDecoder: Boolean,
    val duration: Long, val salt: String, val check: String
) {
    fun matches(view: RoomSession.Snapshot?) = view != null && movie.id == view.title.getString("movie") &&
        kotlin.math.abs(duration - view.title.getLong("duration")) <= 1000 &&
        salt == view.title.getString("salt") && check == view.title.getString("check")

    fun close() {
        if (ownsDecoder) decoder.release() else decoder.stop()
        opened.close()
    }
}

/** One lookup and up to three sequential opens. No second decoder when a film is rechecked in the player. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class RoomPreparation(
    private val app: Context, private var movie: RoomMovie, private val selected: Stream?,
    private val view: RoomSession.Snapshot?, private val owner: PlayerActivity?, private val done: (RoomFile?) -> Unit
) : Cancellable {
    private val main = Handler(app.mainLooper)
    private val salt = view?.title?.getString("salt")?.let { Base64.getUrlDecoder().decode(it) }
        ?: ByteArray(16).also { SecureRandom().nextBytes(it) }
    private var lookup: Cancellable? = null
    private var rows = emptyList<Stream>()
    @Volatile private var index = -1
    @Volatile private var stopped = false
    private var decoder: ExoPlayer? = null
    private var output: ImageReader? = null
    private var opened: Opened? = null
    private var listener: Player.Listener? = null
    private val processor = DialogueAudioProcessor()
    private var renderer: OffsettableTextRenderer? = null
    private val lookupDeadline = Runnable { if (lookup != null) finish(null) }
    private val deadline = Runnable { finish(null) }
    private val timeout = Runnable { next() }

    fun begin() {
        main.postDelayed(deadline, 60000)
        if (selected != null) {
            rows = listOf(selected)
            main.post { next() }
            return
        }
        val key = Profiles.active(app)?.authKey
        val id = movie.id
        if (key != null) Screen.pool.execute {
            val meta = runCatching {
                Stremio.addons(key).let { it.savedMeta("movie", id) ?: it.meta("movie", id) }
            }.getOrNull() ?: return@execute
            main.post {
                if (!stopped) movie = RoomMovie(id, meta.name, null,
                    listOfNotNull(meta.year?.take(4), meta.genres.firstOrNull(), meta.runtime), meta.logo, meta.background)
            }
        }
        main.postDelayed(lookupDeadline, 30000)
        lookup = StreamsResolver.resolve(app, "movie", id, id, key, onPreferredReady = {}, onReady = { best ->
            if (!stopped) {
                lookup = null
                rows = RoomIdentity.guestCandidates(best.map { it.stream }.distinct()).toList()
                next()
            }
        }, onFallback = { finish(null) })
    }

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

    private fun next() {
        if (stopped) return
        val ticket = ++index
        releaseAttempt()
        val row = rows.getOrNull(index) ?: return finish(null)
        val stale = { stopped || ticket != index }
        Screen.pool.execute {
            if (stale()) return@execute
            val link = runCatching { row.open(app, canceled = stale) }.getOrNull()
            main.post {
                if (closeStaleOpen(link, stale())) return@post
                if (link == null) return@post next()
                opened = link
                try {
                    val player = decoder ?: makePlayer().also { decoder = it }
                    val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
                        .setDefaultRequestProperties(link.headers).setReadTimeoutMs(link.readTimeoutMs)
                    val source = DefaultMediaSourceFactory(http).createMediaSource(MediaItem.fromUri(link.url))
                    listener = object : Player.Listener {
                        var frame = false
                        var checking = false
                        override fun onPlayerError(error: PlaybackException) {
                            main.post { if (!stale()) next() }
                        }
                        override fun onRenderedFirstFrame() { frame = true; verify() }
                        override fun onPlaybackStateChanged(state: Int) = verify()

                        fun verify() {
                            if (stale() || checking || !frame || player.playbackState != Player.STATE_READY) return
                            checking = true
                            main.removeCallbacks(timeout)
                            val duration = player.duration
                            if (!player.isCurrentMediaItemSeekable || player.isCurrentMediaItemLive || player.playWhenReady) {
                                main.post { if (!stale()) next() }
                                return
                            }
                            val expected = movie.facts.maxOfOrNull { HomeStyle.runtimeMs(it) } ?: 0L
                            val hostDuration = view?.title?.getLong("duration") ?: duration
                            val id = movie.id
                            Screen.pool.execute {
                                val check = runCatching {
                                    RoomIdentity.fingerprint(id, salt, URL(link.url), link.headers, duration, hostDuration,
                                        expected, row.debrid != null, false, stale)?.check
                                }.getOrNull()
                                main.post complete@{
                                    if (stale()) return@complete
                                    if (check == null || view != null && view.title.getString("check") != check ||
                                        player.playbackState != Player.STATE_READY) return@complete next()
                                    finish(RoomFile(movie, PlaybackSource(row), link, player, processor, renderer,
                                        owner == null, duration, Base64.getUrlEncoder().withoutPadding().encodeToString(salt), check))
                                }
                            }
                        }
                    }.also(player::addListener)
                    main.postDelayed(timeout, link.startWait ?: 12000L)
                    player.setMediaSource(source)
                    player.prepare()
                } catch (_: Exception) { next() }
            }
        }
    }

    private fun makePlayer(): ExoPlayer {
        if (owner != null) return requireNotNull(owner.roomDecoder())
        val pcm = Settings.decodeAudio(app)
        processor.enabled = Settings.clearDialogue(app)
        // A paused frame requires a real output until the activity's PlayerView takes over.
        output = ImageReader.newInstance(16, 16, ImageFormat.PRIVATE, 2)
        return moviePlayer(app, processor, { pcm }, { renderer = it }).apply {
            decoder = this
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setPreferredAudioLanguage(Settings.audioLanguage(app)).build()
            setVideoSurface(output!!.surface)
        }
    }

    override fun cancel() {
        if (stopped) return
        stopped = true
        main.removeCallbacks(lookupDeadline)
        main.removeCallbacks(deadline)
        lookup?.cancel()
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
