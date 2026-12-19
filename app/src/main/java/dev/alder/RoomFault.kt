package dev.alder

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import java.io.IOException
import java.io.InterruptedIOException
import java.lang.ref.WeakReference

/** A staging build's test switch: a tester makes the room copy stop giving bytes, or fail, from adb.
 *
 *      am broadcast -a team.cyborgs.chadflix.WT_FAULT --es kind stall --ei seconds 8
 *      am broadcast -a team.cyborgs.chadflix.WT_FAULT --es kind drop
 *
 *  Only the bytes are touched ([RoomRanges] asks [gate] before every open and read), so the player,
 *  the room and the screens above meet the fault as they would a real one. A player holds up to
 *  50 s of film, and a real stall or failure shows only once that is played out. So that a test
 *  need not wait for it, a fault also lets the buffer go: one seek half a second back, which makes
 *  the player ask for a new range (`--ez drain false` leaves the buffer to run out by itself).
 *
 *  Any other build has no receiver and [armed] stays false: one field read per read of the copy. */
internal object RoomFault {
    const val ACTION = "team.cyborgs.chadflix.WT_FAULT"
    const val TAG = "RoomFault"
    /** Only adb's shell (and the system) holds it. No installed app can send a fault. */
    const val SENDER = android.Manifest.permission.DUMP
    private const val BACK = 500L

    @JvmField @Volatile var armed = false
    /** Copies opened before a drop fail from then on. A reopen makes a new one, which plays. */
    @Volatile var drops = 0
        private set
    @Volatile private var stallUntil = 0L
    private var player = WeakReference<Player>(null)
    private var room = WeakReference<RoomSession>(null)
    private var receiver: BroadcastReceiver? = null

    // The tests run the loader's wait on their own clock.
    @Volatile var clock: () -> Long = SystemClock::elapsedRealtime
    @Volatile var nap: (Long) -> Unit = SystemClock::sleep

    /** [RoomAdapter.install] calls this once it knows the build is a staging one. No other build gets here. */
    fun install(app: Application) {
        if (armed) return
        armed = true
        receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) =
                fire(intent.getStringExtra("kind"), intent.getIntExtra("seconds", 8), intent.getBooleanExtra("drain", true))
        }
        // Exported so that adb's broadcast arrives, and only a sender holding SENDER is heard.
        if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, IntentFilter(ACTION), SENDER, null, Context.RECEIVER_EXPORTED)
        else app.registerReceiver(receiver, IntentFilter(ACTION), SENDER, null)
        say("armed")
    }

    /** Back to a build without the switch (the tests). */
    fun remove(app: Application) {
        receiver?.let(app::unregisterReceiver)
        receiver = null
        armed = false
        stallUntil = 0
        player.clear()
        room.clear()
        clock = SystemClock::elapsedRealtime
        nap = SystemClock::sleep
    }

    /** The player a fault's seek goes to: the one [session]'s film plays on, for as long as it does. */
    fun watch(playing: Player, session: RoomSession) {
        if (!armed) return
        player = WeakReference(playing)
        room = WeakReference(session)
    }

    private fun fire(kind: String?, seconds: Int, drain: Boolean) {
        when (kind) {
            "stall" -> {
                val length = seconds.coerceIn(1, 120)
                stallUntil = clock() + length * 1000L
                say("fault=stall seconds=$length drain=$drain")
            }
            "drop" -> {
                drops++
                say("fault=drop drain=$drain")
            }
            else -> return say("ignored kind=${if (kind == null) "none" else "unknown"}")
        }
        // After the room, the same player may show a film watched alone: that one is left alone.
        val film = player.get()?.takeIf { room.get()?.playback != null }?.takeIf { it.playbackState == Player.STATE_READY || it.playbackState == Player.STATE_BUFFERING }
        if (film == null) return say("no room film is open: the fault waits for the next read")
        if (!drain) return
        val to = (film.currentPosition - BACK).coerceAtLeast(0)
        say("drain seekMs=$to")
        film.seekTo(to)
    }

    /** The loader's thread, before each open and read of a copy made when [born] drops had been asked for. */
    fun gate(born: Int) {
        if (drops != born) {
            say("drop thrown")
            throw IOException("WT_FAULT drop")
        }
        var began = 0L
        while (true) {
            val now = clock()
            val left = stallUntil - now
            if (left <= 0) break
            if (began == 0L) {
                began = now
                say("stall holds the bytes leftMs=$left")
            }
            if (Thread.interrupted()) throw InterruptedIOException("WT_FAULT stall cancelled") // a seek or a close
            nap(minOf(left, 50))
        }
        if (began != 0L) say("stall over heldMs=${clock() - began}")
    }

    // The same clock as RoomSeek's atMs, so the two tags read as one timeline. Never source data.
    private fun say(what: String) {
        Log.i(TAG, "atMs=${SystemClock.elapsedRealtime()} $what")
    }
}
