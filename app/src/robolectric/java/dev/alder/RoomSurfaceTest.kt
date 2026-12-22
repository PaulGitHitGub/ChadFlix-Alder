package dev.alder

import android.app.Application
import android.graphics.SurfaceTexture
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCrypto
import android.media.MediaFormat
import android.os.Looper
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList
import java.nio.ByteBuffer
import java.util.Collections

/** The player a lobby prepares off-screen, once the player screen's surface comes. The TV's video decoder is a fake that notes its surface. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class RoomSurfaceTest {
    private class Decoder(val surface: Surface?) { val fed = Collections.synchronizedList(mutableListOf<Int>()) }
    private val decoders = Collections.synchronizedList(mutableListOf<Decoder>())
    private val app = RuntimeEnvironment.getApplication()
    private val lobby = Surface(SurfaceTexture(1))
    private val screen = Surface(SurfaceTexture(2))
    private var firstFrames = 0
    private lateinit var player: ExoPlayer

    @Before fun decoder() {
        val mime = "video/avc"
        ShadowMediaCodecList.addCodec(MediaCodecInfoBuilder.newBuilder().setName("fake.avc").setCapabilities(
            MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(MediaFormat().apply { setString(MediaFormat.KEY_MIME, mime) })
                .setProfileLevels(arrayOf(CodecProfileLevel().apply { profile = CodecProfileLevel.AVCProfileHigh; level = CodecProfileLevel.AVCLevel51 }))
                .setColorFormats(intArrayOf(0x7F000789)).build()).build())
        ShadowMediaCodec.addDecoder("fake.avc", ShadowMediaCodec.CodecConfig(100_000, 100_000, object : ShadowMediaCodec.CodecConfig.Codec {
            override fun onConfigured(format: MediaFormat?, surface: Surface?, crypto: MediaCrypto?, flags: Int) { decoders.add(Decoder(surface)) }
            override fun process(input: ByteBuffer, output: ByteBuffer) {
                // The picture kind of an Annex B sample: 5 is a key frame, 1 is not. Parameter sets can come before it.
                val bytes = ByteArray(input.remaining()).also { input.duplicate().get(it) }
                val kinds = (0 until bytes.size - 4).filter { bytes[it] == 0.toByte() && bytes[it + 1] == 0.toByte() && bytes[it + 2] == 1.toByte() }
                    .map { bytes[it + 3].toInt() and 31 }
                decoders.last().fed.add(kinds.firstOrNull { it == 5 || it == 1 } ?: 0)
                output.put(input)
            }
        }))
    }

    @After fun clean() {
        if (::player.isInitialized) player.release()
        ShadowMediaCodec.clearCodecs()
        ShadowMediaCodecList.reset()
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.nanoTime() + 20_000_000_000
        while (!done()) {
            if (System.nanoTime() > end) fail("$what: state ${player.playbackState}, error ${player.playerError}, decoders ${decoders.map { it.fed.toList() }}")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            Thread.sleep(2)
        }
    }

    /** As [RoomPreparation] does it: paused, on its off-screen surface, until its first picture. */
    private fun prepared(offScreen: Boolean) {
        player = moviePlayer(app, DialogueAudioProcessor(), { false }, {}, offScreen = offScreen)
        player.addListener(object : Player.Listener { override fun onRenderedFirstFrame() { firstFrames++ } })
        player.setVideoSurface(lobby)
        val clip = java.util.Base64.getDecoder().decode(CLIP)
        player.setMediaSource(ProgressiveMediaSource.Factory(DataSource.Factory { ByteArrayDataSource(clip) }).createMediaSource(MediaItem.fromUri("https://fixture.invalid/film.mp4")))
        player.prepare()
        until("the lobby's first picture") { firstFrames == 1 && player.playbackState == Player.STATE_READY }
        assertEquals(1, decoders.size)
        assertSame(lobby, decoders[0].surface)
        assertTrue("past the only key frame", decoders[0].fed.size > 1)
    }

    /** As the player screen takes it over ([PlayerActivity.acceptRoomFile]). */
    private fun takenOver() {
        player.clearVideoSurface()
        player.seekTo(player.currentPosition + 1)
        player.setVideoSurface(screen)
    }

    @Test fun theScreenGetsAFreshDecoderThatStartsOnTheKeyFrame() {
        prepared(offScreen = true)
        takenOver()
        until("the screen's first picture") { firstFrames == 2 && player.playbackState == Player.STATE_READY }
        assertEquals(2, decoders.size)
        assertSame(screen, decoders[1].surface)
        assertEquals("starts on the film's key frame", 5, decoders[1].fed[0])
        assertNull(player.playerError)
        player.play()
        until("the film goes on") { player.currentPosition > 1000 }
        assertEquals("one decoder for the whole film", 2, decoders.size)
    }

    @Test fun noDecoderOpensBetweenTheLobbyAndTheScreen() {
        prepared(offScreen = true)
        player.clearVideoSurface()
        repeat(100) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10)); Thread.sleep(1) }
        assertEquals(1, decoders.size)
        assertEquals("still the ready file the room knows", Player.STATE_READY, player.playbackState)
    }

    /** Coming back from another screen keeps the decoder, as in solo playback. */
    @Test fun onceOnTheScreenALostSurfaceKeepsTheDecoder() {
        prepared(offScreen = true)
        takenOver()
        until("the screen's first picture") { firstFrames == 2 && player.playbackState == Player.STATE_READY }
        player.clearVideoSurface()
        player.setVideoSurface(Surface(SurfaceTexture(3)))
        until("a picture on the new surface") { firstFrames == 3 }
        assertEquals(2, decoders.size)
        assertNull(player.playerError)
    }

    /** What a room did before: Media3's own renderer moves the lobby's decoder on to the screen. */
    @Test fun media3AloneWouldMoveTheDecoder() {
        prepared(offScreen = false)
        takenOver()
        until("a picture on the screen") { firstFrames == 2 }
        assertEquals(1, decoders.size)
    }
}

/** 3 s of ffmpeg's test pattern, 32 x 32, H.264, with a key frame at 0 only. */
private const val CLIP =
    "AAAAIGZ0eXBpc29tAAACAGlzb21pc28yYXZjMW1wNDEAAARRbW9vdgAAAGxtdmhkAAAAAAAAAAAAAAAAAAAD6AAAC7gAAQAAAQAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAA" +
    "AAAABAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAA3x0cmFrAAAAXHRraGQAAAADAAAAAAAAAAAAAAABAAAAAAAAC7gAAAAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAAA" +
    "AAAAAAAAAAAAAABAAAAAACAAAAAgAAAAAAAkZWR0cwAAABxlbHN0AAAAAAAAAAEAAAu4AAAAAAABAAAAAAL0bWRpYQAAACBtZGhkAAAAAAAAAAAAAAAAAAAyAAAAlgBVxAAAAAAALWhkbHIAAAAAAA" +
    "AAAHZpZGUAAAAAAAAAAAAAAABWaWRlb0hhbmRsZXIAAAACn21pbmYAAAAUdm1oZAAAAAEAAAAAAAAAAAAAACRkaW5mAAAAHGRyZWYAAAAAAAAAAQAAAAx1cmwgAAAAAQAAAl9zdGJsAAAAu3N0c2QA" +
    "AAAAAAAAAQAAAKthdmMxAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAACAAIABIAAAASAAAAAAAAAABFExhdmM2My4xLjEwMiBsaWJ4MjY0AAAAAAAAAAAAAAAAGP//AAAAMWF2Y0MBQsAK/+EAGGdCwA" +
    "qmESWwEQAAAwABAAADADIPEiYRgAEABmjIQgE0sgAAABBwYXNwAAAAAQAAAAEAAAAUYnRydAAAAAAAABFKAAAAAAAAABhzdHRzAAAAAAAAAAEAAABLAAACAAAAABRzdHNzAAAAAAAAAAEAAAABAAAA" +
    "HHN0c2MAAAAAAAAAAQAAAAEAAABLAAAAAQAAAUBzdHN6AAAAAAAAAAAAAABLAAADCAAAABEAAAAJAAAACQAAAA8AAAAMAAAACQAAAAwAAAAMAAAACgAAAAwAAAAKAAAAEwAAAAoAAAALAAAACgAAAA" +
    "wAAAAVAAAADwAAAAkAAAAJAAAAEQAAAAkAAAAMAAAACQAAABgAAAAJAAAADAAAABAAAAALAAAADAAAABAAAAAJAAAADAAAAAkAAAAJAAAACQAAAAwAAAAQAAAACwAAABgAAAAJAAAADgAAAAkAAAAJ" +
    "AAAACwAAAAwAAAAQAAAAEAAAAAkAAAALAAAACQAAAAsAAAALAAAAEQAAAAkAAAAWAAAADgAAAAkAAAAOAAAADAAAAAkAAAAJAAAACQAAAA4AAAAJAAAADwAAAAkAAAAJAAAACQAAAAkAAAAJAAAACQ" +
    "AAAAkAAAALAAAAFHN0Y28AAAAAAAAAAQAABIEAAABhdWR0YQAAAFltZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAACxpbHN0AAAAJKl0b28AAAAcZGF0YQAAAAEAAAAA" +
    "TGF2ZjYzLjEuMTAyAAAACGZyZWUAAAaEbWRhdAAAAnMGBf//b9xF6b3m2Ui3lizYINkj7u94MjY0IC0gY29yZSAxNjUgcjMyMjIgYjM1NjA1YSAtIEguMjY0L01QRUctNCBBVkMgY29kZWMgLSBDb3" +
    "B5bGVmdCAyMDAzLTIwMjUgLSBodHRwOi8vd3d3LnZpZGVvbGFuLm9yZy94MjY0Lmh0bWwgLSBvcHRpb25zOiBjYWJhYz0wIHJlZj0xNiBkZWJsb2NrPTE6MDowIGFuYWx5c2U9MHgxOjB4MTMxIG1l" +
    "PXVtaCBzdWJtZT0xMCBwc3k9MSBwc3lfcmQ9MS4wMDowLjAwIG1peGVkX3JlZj0xIG1lX3JhbmdlPTI0IGNocm9tYV9tZT0xIHRyZWxsaXM9MiA4eDhkY3Q9MCBjcW09MCBkZWFkem9uZT0yMSwxMS" +
    "BmYXN0X3Bza2lwPTEgY2hyb21hX3FwX29mZnNldD0tMiB0aHJlYWRzPTEgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5yPTAgZGVjaW1hdGU9MSBpbnRlcmxhY2VkPTAgYmx1" +
    "cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2ludHJhPTAgYmZyYW1lcz0wIHdlaWdodHA9MCBrZXlpbnQ9MjUwIGtleWludF9taW49MjUgc2NlbmVjdXQ9NDAgaW50cmFfcmVmcmVzaD0wIHJjX2xvb2" +
    "thaGVhZD02MCByYz1jcmYgbWJ0cmVlPTEgY3JmPTQ1LjAgcWNvbXA9MC42MCBxcG1pbj0wIHFwbWF4PTY5IHFwc3RlcD00IGlwX3JhdGlvPTEuNDAgYXE9MToxLjAwAIAAAACNZYiCL8n8gD8aYUYu" +
    "iVRnz2HUSF/DQxIZQ2Wo1N0XYEnGy9bHHaknwsPhY4dT/jHEXe5xd0UOPbDhgBYUx5SujSt3HGlJRcZr1r4WHwsQl/qIGLH8Vd1ddy4DgE6CABokYMUooLo4G0eoEGb7j/gCLFxYQE8Ej3Yvefhf4J" +
    "B4xVhdCugkPcAbD6IpYj8yAAAADUGaHF/NvdLSBEr36oAAAAAFQZoqFywAAAAFQZo7FywAAAALQZpJBd+COsl0qUAAAAAIQZpZRchf83wAAAAFQZpphcsAAAAIQZp5xd+pRgoAAAAIQZqIgXJ64MoA" +
    "AAAGQZqYkXLAAAAACEGaqKFyel8QAAAABkGauLFywAAAAA9BmsjBd+fRX/Gfv/0QjYAAAAAGQZrY0XLAAAAAB0Ga6OFyL1wAAAAGQZr48XLAAAAACEGbALvtRW1QAAAAEUGbELkXqG289+LOTir0w5" +
    "xQAAAAC0GbILvw3V9hubfUAAAABUGbMLlgAAAABUGbQLlgAAAADUGbULvo5KK/7Z6fXGIAAAAFQZtguWAAAAAIQZtwuReqxmAAAAAFQZuAuWAAAAAUQZuQu/Dm98ueify/4hYcxf7tF34AAAAFQZug" +
    "uWAAAAAIQZuwu/WBRUAAAAAMQZvAuTz5fw3byq6AAAAAB0Gb0Lv0WqgAAAAIQZvguT1KjDAAAAAMQZvwu/Dm9rX8Q66gAAAABUGaALlgAAAACEGaELv1yUVAAAAABUGaILlgAAAABUGaMLlgAAAABU" +
    "GaQLlgAAAACEGaULk1SKsQAAAADEGaYE77Prw7x8/PagAAAAdBmnBOT0ZmAAAAFEGagE78OXfyUcI/z/4cquvrHFazAAAABUGakE5YAAAACkGaoE5POnGbt/AAAAAFQZqwTlgAAAAFQZrATlgAAAAH" +
    "QZrQTk9G/gAAAAhBmuBOT0YrYAAAAAxBmvBOTzpnMjPTU3gAAAAMQZsATvzsBoB/4tqAAAAABUGbEG5YAAAAB0GbIG5OlcQAAAAFQZswblgAAAAHQZtAbk7XxgAAAAdBm1BuT1fAAAAADUGbYG77Pc" +
    "6ZKY/ztUAAAAAFQZtwblgAAAASQZuAbk8MFVcX5Rcun+ZGEn74AAAACkGbkCO/BJdcBtUAAAAFQZugI5YAAAAKQZuwI786dzavqAAAAAhBm8Ajk9YgIwAAAAVBm9AjlgAAAAVBm+ArlgAAAAVBm/Ar" +
    "lgAAAApBmgArvpZh9SiwAAAABUGaECuWAAAAC0GaIDO/PwZfuaKgAAAABUGaMDOWAAAABUGaQDOWAAAABUGaUDOWAAAABUGaYDOWAAAABUGacDOWAAAABUGagDOWAAAABUGakDOWAAAAB0GaoDO/Vq" +
    "g="
