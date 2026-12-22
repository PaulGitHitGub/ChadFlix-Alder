package dev.alder

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Build
import android.os.FileObserver
import android.view.View
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import org.robolectric.shadows.ShadowLog
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import org.robolectric.util.ReflectionHelpers.setField
import org.robolectric.util.ReflectionHelpers.setStaticField
import java.io.File

/**
 * [ProgramCache.start] over the folders Android uses, one launch after another: what an update, a system update, Clear
 * Cache, a crash and a launch that never drew each leave. How apps ended is remembered from Android 11, so this one needs
 * Robolectric's Android 16.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ProgramCacheStartTest {
    private val name = "com.android.skia.shaders_cache"
    private val app get() = RuntimeEnvironment.getApplication()
    private val device get() = app.createDeviceProtectedStorageContext()
    private val live get() = File(device.codeCacheDir, name)
    private val kept get() = File(device.cacheDir, name)
    private val tried get() = File(device.cacheDir, "$name.trial")
    private fun copy(programs: String) = Build.FINGERPRINT + "\n" + programs
    private val watch: FileObserver? get() = getField(ProgramCache, "watch")

    private fun await(what: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000
        while (!what() && System.nanoTime() < until) Thread.sleep(5)
        assertTrue(what())
    }

    /** A new process: nothing of the last one's but its files. */
    private fun process() {
        watch?.stopWatching()
        for (field in listOf("watch", "trial", "setAside")) setField(ProgramCache, field, null)
        setField(ProgramCache, "started", false)
    }
    private var compiled = 0
    private fun launch() { process(); ProgramCache.start(app) }
    private fun save(programs: String) {
        live.delete()
        live.writeText(programs)
        watch!!.onEvent(FileObserver.CLOSE_WRITE, name)
    }
    private fun frame() {
        val view = View(app)
        ProgramCache.awaitFrame(view)
        callInstanceMethod<ArrayList<Runnable>?>(view.viewTreeObserver, "captureFrameCommitCallbacks")?.forEach { it.run() }
    }
    private fun draw() { frame(); await { tried.exists() && !tried.canWrite() } }
    private fun end(reason: Int = ApplicationExitInfo.REASON_USER_REQUESTED, status: Int = 0) =
        shadowOf(app.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder().setReason(reason).setStatus(status).setTimestamp(System.currentTimeMillis() + 1).build())
    private fun update() = live.delete()
    /** What an update leaves, and the launch after it, which puts the copy back. */
    private fun restored(programs: String = "the kept programs") {
        kept.writeText(copy(programs))
        launch()
        assertEquals(programs, live.readText())
        await { tried.exists() && !kept.exists() }
    }
    private fun assertCold() {
        assertFalse(live.exists())
        await { !tried.exists() && !kept.exists() }
    }

    @Before fun fresh() { clear(); ProgramCache.compiler = { compiled++ } }
    @After fun clear() {
        process()
        ProgramCache.compiler = { GpuCompiler.start(it) }
        listOf(live, kept, tried).forEach { it.delete() }
    }

    /** Only a start whose programs were put back builds nothing while it opens. */
    @Test fun theCompilerStartsOnlyWhereACopyWentBack() {
        launch()
        assertEquals("no copy: it builds its programs anyway", 0, compiled)
        save("the programs")
        end()
        launch()
        assertEquals("an ordinary start", 0, compiled)
        update()
        launch()
        assertEquals("the first start after an update", 1, compiled)
        ProgramCache.start(app)
        assertEquals("once in a process", 1, compiled)
    }

    /** The copy's trial does not hang on the compiler. */
    @Test fun aCompilerThatFailsLeavesTheTrialAsItWas() {
        ProgramCache.compiler = { error("no compiler") }
        restored()
        draw()
    }

    /** The copy holds what earlier versions drew, so the next hundred versions each need their own. */
    @Test fun everyVersionDrawsAnotherMix() = assertEquals(100, (40 until 140).map(GpuCompiler::mix).toSet().size)

    @Test fun aNormalLaunchKeepsTheCopyForTheNextUpdate() {
        restored()
        draw()
        end()
        launch()
        assertEquals("the kept programs", live.readText())
        await { kept.exists() && !tried.exists() }
        update()
        launch()
        assertEquals("the kept programs", live.readText())
    }

    @Test fun whatATrialBuiltIsKeptOnceItHasPassed() {
        restored()
        draw()
        save("the kept programs and a new one")
        assertFalse("still on trial", kept.exists())
        end()
        launch()
        await { kept.exists() && !tried.exists() }
        assertEquals(copy("the kept programs and a new one"), kept.readText())
        save("and another")
        assertEquals(copy("and another"), kept.readText())
    }

    @Test fun anUpdateRightAfterATrialThatPassedTriesAgain() {
        restored()
        draw()
        end()
        update()
        launch()
        assertEquals("the kept programs", live.readText())
        await { tried.canWrite() } // on trial again, not yet drawn
        end()
        update()
        launch()
        assertCold()
    }

    @Test fun aCrashAfterARestoreDropsThePrograms() {
        for (reason in listOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR)) {
            restored()
            draw()
            save("the kept programs and a new one")
            end(reason)
            end() // a process since then ended well: the crash still counts
            launch()
            assertCold()
            clear()
            Thread.sleep(5) // past this round's records
        }
    }

    /** A native crash whose report came late or never is on record as its signal; the others are no ordinary end either. */
    @Test fun anEndThatMayHaveBeenACrashDropsThePrograms() {
        val kept = listOf(ApplicationExitInfo.REASON_SIGNALED to 4, ApplicationExitInfo.REASON_SIGNALED to 6,
            ApplicationExitInfo.REASON_SIGNALED to 7, ApplicationExitInfo.REASON_SIGNALED to 11, ApplicationExitInfo.REASON_SIGNALED to 31,
            ApplicationExitInfo.REASON_SIGNALED to 0, // no signal on record
            ApplicationExitInfo.REASON_EXIT_SELF to 10, // Android's own exit after a Java crash
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE to 0, ApplicationExitInfo.REASON_UNKNOWN to 0).filter { (reason, status) ->
            restored()
            draw()
            end(reason, status)
            end()
            launch()
            live.exists().also { clear(); Thread.sleep(5) }
        }
        assertEquals("kept after (reason, status)", emptyList<Pair<Int, Int>>(), kept)
    }

    /** The ways Android and a viewer end an app that did nothing wrong. */
    @Test fun anOrdinaryEndKeepsThePrograms() {
        for ((reason, status) in listOf(ApplicationExitInfo.REASON_SIGNALED to 9, ApplicationExitInfo.REASON_EXIT_SELF to 0,
            ApplicationExitInfo.REASON_LOW_MEMORY to 0, ApplicationExitInfo.REASON_PERMISSION_CHANGE to 0,
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to 0, ApplicationExitInfo.REASON_USER_REQUESTED to 0,
            ApplicationExitInfo.REASON_USER_STOPPED to 0, ApplicationExitInfo.REASON_DEPENDENCY_DIED to 0,
            ApplicationExitInfo.REASON_OTHER to 0, ApplicationExitInfo.REASON_FREEZER to 0,
            ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE to 0, ApplicationExitInfo.REASON_PACKAGE_UPDATED to 0)) {
            restored()
            draw()
            end(reason, status)
            launch()
            assertTrue("reason $reason, status $status", live.exists())
            await { kept.exists() && !tried.exists() }
            clear()
            Thread.sleep(5) // past this round's records
        }
    }

    @Test fun aCrashAndThenAnUpdateDropsThem() {
        restored()
        draw()
        end(ApplicationExitInfo.REASON_CRASH_NATIVE)
        update()
        launch()
        assertCold()
    }

    @Test fun aLaunchThatNeverDrewDropsThem() {
        restored()
        end()
        launch()
        assertCold()
        save("today's programs") // built again, and kept again
        assertEquals(copy("today's programs"), kept.readText())
    }

    /** The plug pulled on a frozen TV leaves no record. */
    @Test fun aTrialAndroidCannotAccountForDropsThem() {
        end(ApplicationExitInfo.REASON_USER_REQUESTED) // the launch before
        Thread.sleep(5)
        restored()
        draw()
        launch()
        assertCold()
    }

    @Test fun clearCacheTakesTheCopyToo() {
        for (trial in listOf(false, true)) {
            restored()
            draw()
            end()
            if (!trial) { launch(); await { kept.exists() && !tried.exists() }; end() }
            for (folder in listOf(device.cacheDir, device.codeCacheDir)) folder.listFiles()!!.forEach { it.deleteRecursively() }
            launch()
            assertCold()
            clear()
        }
    }

    @Test fun aCopyFromAnotherSystemVersionIsDeleted() {
        for (text in listOf("NVIDIA/another:11/RQ1A.210105.003/1:user/release-keys\nold programs", "old programs", "")) {
            kept.writeText(text)
            launch()
            assertCold()
        }
    }

    @Test fun aSystemUpdateRightAfterATrialDeletesItToo() {
        restored()
        draw()
        end()
        update()
        val real = Build.FINGERPRINT
        setStaticField(Build::class.java, "FINGERPRINT", "NVIDIA/another")
        try {
            launch()
            assertCold()
        } finally {
            setStaticField(Build::class.java, "FINGERPRINT", real)
        }
    }

    @Test fun aLiveFileIsNeverReplaced() {
        live.writeText("today's programs")
        kept.writeText(copy("the kept programs"))
        launch()
        assertEquals("today's programs", live.readText())
        frame() // no trial, nothing to note
        assertEquals(copy("the kept programs"), kept.readText())
        assertFalse(tried.exists())
    }

    @Test fun aFirstStartOnlyWatches() {
        launch()
        assertFalse(live.exists())
        assertNotNull(watch)
        save("today's programs")
        assertEquals(copy("today's programs"), kept.readText())
        watch!!.onEvent(FileObserver.CLOSE_WRITE, "com.android.opengl.shaders_cache")
        watch!!.onEvent(FileObserver.CLOSE_WRITE, null)
        assertEquals(copy("today's programs"), kept.readText())
    }

    @Test fun aFailedRestoreStillStartsAndWatches() {
        kept.writeText(copy("the kept programs"))
        val folder = device.codeCacheDir
        folder.setWritable(false)
        try {
            launch()
        } finally {
            folder.setWritable(true)
        }
        assertCold()
        assertNotNull(watch)
    }

    @Test fun eachLaunchLogsOneLine() {
        fun line(launch: () -> Unit): String {
            ShadowLog.clear()
            launch()
            ProgramCache.start(app) // the next screen
            val lines = { ShadowLog.getLogsForTag("Alder").orEmpty().map { it.msg }.filter { it.startsWith("GPU programs") } }
            await { lines().isNotEmpty() }
            Thread.sleep(50)
            return lines().single()
        }
        assertEquals("GPU programs: 0 bytes, restored false", line { launch() })
        assertEquals("GPU programs: 17 bytes, restored true", line { restored() })
        draw()
        end()
        assertEquals("GPU programs: 17 bytes, restored false", line { launch() })
        await { kept.exists() && !tried.exists() }
    }

    /** The real first screen, not the calls alone. */
    @Test fun aScreenPutsTheCopyBackBeforeItDraws() {
        kept.writeText(copy("the kept programs"))
        val screen = Robolectric.buildActivity(NotifyProbeTest.TestScreen::class.java).create()
        assertEquals("the kept programs", live.readText())
        await { tried.exists() }
        assertTrue(tried.canWrite())
        screen.start().resume()
        callInstanceMethod<ArrayList<Runnable>>(screen.get().window.decorView.viewTreeObserver, "captureFrameCommitCallbacks").forEach { it.run() }
        await { !tried.canWrite() }
        screen.pause().stop().destroy()
    }

    @Test fun beforeAndroid11NothingHappens() {
        kept.writeText(copy("the kept programs"))
        val real = Build.VERSION.SDK_INT
        setStaticField(Build.VERSION::class.java, "SDK_INT", 29)
        try {
            launch()
        } finally {
            setStaticField(Build.VERSION::class.java, "SDK_INT", real)
        }
        assertFalse(live.exists())
        assertNull(watch)
        assertTrue(ShadowLog.getLogsForTag("Alder").orEmpty().none { it.msg.startsWith("GPU programs") })
    }
}
