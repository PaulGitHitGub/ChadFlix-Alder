package dev.alder

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.FileObserver
import android.os.Process
import android.util.Log
import android.view.View
import java.io.File
import java.io.OutputStream
import kotlin.concurrent.thread

/**
 * ChadFlix: the GPU programs Android compiled for this app, kept across updates. Android saves them in the code cache, which
 * every update empties, so each one stalled a frame again (24 ms each, about 30 of them). A copy in the cache folder, which
 * an update leaves and Clear Cache empties, goes back before the first draw, only on the exact system version that made it:
 * Android's own check knows the build ID, which two Shield versions share. Android starts empty on a damaged file.
 *
 * A launch that put the copy back has it on trial: the copy is set aside ([trial]) until the next launch finds that this one
 * drew a frame and did not crash. Otherwise, or when Android can't say, the programs go and are built again, as after any
 * update without a copy. Android 11 and later, which remember how an app ended.
 */
internal object ProgramCache {
    private const val NAME = "com.android.skia.shaders_cache" // HardwareRenderer's own name
    private val SIZES = 9L..(2L shl 20) // more than its 8-byte header, and at most what Android will read back
    private val system get() = (Build.FINGERPRINT + "\n").toByteArray() // opens the copy
    private var started = false
    private var watch: FileObserver? = null // Android drops a watch nobody holds
    private var trial: File? = null // this launch put the copy back
    private var setAside: Thread? = null // until the first frame
    internal var compiler: (Context) -> Unit = { GpuCompiler.start(it) } // not a reference: that would load it here, and it needs Android 10

    /** From the first screen's onCreate, before anything draws. A process with no screen puts nothing on trial. */
    fun start(c: Context) {
        if (started || Build.VERSION.SDK_INT < 30 || Application.getProcessName() != c.packageName) return
        started = true
        runCatching {
            val device = c.applicationContext.createDeviceProtectedStorageContext() // where Android puts the live one
            val live = File(device.codeCacheDir, NAME)
            val kept = File(device.cacheDir, NAME)
            val tried = File(device.cacheDir, "$NAME.trial")
            if (tried.exists() && !endedWell(c, tried)) listOf(live, tried, kept).forEach { it.delete() }
            val copy = if (tried.exists()) tried else kept
            if (live.exists()) {
                if (copy == tried) thread { synchronized(this) { if (save(live, tried)) tried.renameTo(kept) } } // passed, with what it built since
            } else if (restore(copy, live)) {
                trial = tried
                setAside = thread { if (!(if (copy == tried) tried.setWritable(true) else kept.renameTo(tried))) copy.delete() }
                compiler(c.applicationContext) // this start may still lack a program, and the first one built is the dear one
            } else thread { copy.delete() }
            // Android halves the file at 1 MB, and builds again what it lost: nothing else shows its size on a viewer's TV.
            val restored = trial != null
            thread { Log.d("Alder", "GPU programs: ${live.length()} bytes, restored $restored") }
            // Android writes the file 4 seconds after a new program, on its own thread, and closes it once whole. Leaving the
            // app is no moment to copy it: that comes before the last write, and not at all on sleep or an update from Home.
            watch = object : FileObserver(device.codeCacheDir, CLOSE_WRITE) {
                override fun onEvent(event: Int, path: String?) { // on the observer's own thread
                    if (path == NAME && trial == null) save(live, kept)
                }
            }.apply { startWatching() }
        }
    }

    /** Notes a trial's first frame, once it is on the screen: a copy that can't be written is one that drew. */
    fun awaitFrame(view: View) {
        val copy = trial ?: return
        if (setAside == null) return
        view.viewTreeObserver.registerFrameCommitCallback {
            val before = setAside ?: return@registerFrameCommitCallback
            setAside = null
            thread {
                before.join()
                copy.setLastModified(System.currentTimeMillis())
                copy.setReadOnly()
            }
        }
    }

    /** The launch that tried [copy] drew, and nothing since has crashed or hung. No word from Android is a no. */
    @TargetApi(30)
    private fun endedWell(c: Context, copy: File): Boolean = !copy.canWrite() && runCatching {
        val ends = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0)
            .filter { it.timestamp >= copy.lastModified() }
        ends.isNotEmpty() && ends.none {
            when (it.reason) {
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR,
                ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, ApplicationExitInfo.REASON_UNKNOWN -> true
                // A native crash whose report came late, or never, is on record as its signal alone.
                ApplicationExitInfo.REASON_SIGNALED -> it.status != Process.SIGNAL_KILL
                ApplicationExitInfo.REASON_EXIT_SELF -> it.status != 0 // the app never exits itself; Android does, with 10, after a crash
                else -> false
            }
        }
    }.getOrDefault(false)

    @Synchronized internal fun save(live: File, kept: File) = live.length() in SIZES &&
        whole(kept) { out -> out.write(system); live.inputStream().use { it.copyTo(out) } }

    /** False, and nothing restored, for a copy that is missing, damaged at its start, or from another system version. */
    internal fun restore(kept: File, live: File) = runCatching {
        kept.inputStream().use { copy ->
            val head = ByteArray(system.size)
            kept.length() - head.size in SIZES && copy.read(head) == head.size && head.contentEquals(system) &&
                whole(live) { copy.copyTo(it) }
        }
    }.getOrDefault(false)

    /** [to] changes only once [write] has finished a whole file beside it. */
    private fun whole(to: File, write: (OutputStream) -> Unit): Boolean = runCatching {
        val part = File(to.path + ".part")
        try {
            part.outputStream().use(write)
            part.renameTo(to)
        } finally {
            part.delete()
        }
    }.getOrDefault(false)
}
