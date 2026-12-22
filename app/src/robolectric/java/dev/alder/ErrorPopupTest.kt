package dev.alder

import android.app.Application
import android.graphics.Color
import android.content.Context
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The system error in the pop-up's place: its timer, the remote, and whose turn the corner is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text widths: whether the button still fits
class ErrorPopupTest {
    class Host : Screen() {
        var box = false
        var crosses = false // the strip lies between "bar" and "page"
        override val boxOpen get() = box
        override fun underBar(focus: View, key: Int) =
            crosses && focus.tag == (if (key == KeyEvent.KEYCODE_DPAD_UP) "page" else "bar")
    }

    /** Counts its own layout passes. */
    class Row(context: Context) : View(context) {
        var passes = 0
        override fun onMeasure(w: Int, h: Int) { passes++; super.onMeasure(w, h) }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { passes++ }
    }

    private val words = "Couldn't Load Your Stremio Library\nCheck your connection and try again."
    private val opened = mutableListOf<ActivityController<Host>>()
    private var retries = 0

    @Before fun setup() {
        android.app.Instrumentation().setInTouchMode(false)
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().clear().commit()
    }

    @After fun close() {
        opened.forEach { it.pause().stop().destroy() }
    }

    /** A screen with one thing to focus at its top, in front. */
    private fun screen(bar: Boolean = false): ActivityController<Host> {
        val c = Robolectric.buildActivity(Host::class.java).setup()
        opened += c
        val host = c.get()
        host.setContentView(LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            for (name in listOfNotNull("bar".takeIf { bar }, "page"))
                addView(Button(host).apply { tag = name; isFocusableInTouchMode = true }, 300, 100)
            addView(Row(host).apply { tag = "row" }, 300, 100)
        })
        idle(100)
        assertTrue(page(host).requestFocus())
        return c
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun focus(s: Screen): View? = s.window.decorView.findFocus()
    private fun page(s: Screen): View = s.window.decorView.findViewWithTag("page")
    private fun bar(s: Screen): View = s.window.decorView.findViewWithTag("bar")

    private fun pills(v: View): List<TextView> =
        if (v.tag == "problem-pill") listOf(v as TextView)
        else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { pills(g.getChildAt(it)) } }.orEmpty()

    private fun pill(s: Screen) = pills(s.window.decorView).filter { it.isShown }.also { assertTrue("one message", it.size <= 1) }.firstOrNull()

    /** "banner", "line", or null when the screen shows no error. */
    private fun shown(s: Screen): String? = pill(s)?.let {
        if ((it.parent as LinearLayout).orientation == LinearLayout.HORIZONTAL) "line" else "banner"
    }

    private fun post(s: Screen, message: String = words) {
        NotifyMe.problem(s, message) { retries++ }
        idle(100)
    }

    /** A key as the remote sends it; an arrow the screen leaves alone moves the focus, as Android would. */
    private fun press(s: Screen, code: Int, held: Int = 0) {
        if (!s.dispatchKeyEvent(KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, code, held))) {
            val way = when (code) { KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; else -> 0 }
            if (way != 0) focus(s)?.focusSearch(way)?.requestFocus()
        }
        s.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        idle(100)
    }

    private fun reached(s: Screen) = pill(s)?.currentTextColor == Color.BLACK

    @Test fun foldsAfterSixSecondsAndTheSameWordsDoNotReopenIt() {
        val s = screen().get()
        post(s)
        assertEquals("banner", shown(s))
        assertSame("never takes the remote", page(s), focus(s))
        idle(5_600)
        assertEquals("banner", shown(s))
        idle(500)
        assertEquals("line", shown(s))
        post(s)
        assertEquals("line", shown(s))
        post(s, "Couldn't Load Catalogs\nCheck your connection and try again.")
        assertEquals("banner", shown(s))
    }

    @Test fun upReachesItOkRetriesDownAndBackLeaveIt() {
        val s = screen().get()
        post(s)
        idle(7_000)
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(reached(s))
        press(s, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, retries)
        assertSame(page(s), focus(s))
        for (leave in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BACK)) {
            press(s, KeyEvent.KEYCODE_DPAD_UP)
            assertTrue(reached(s))
            press(s, leave)
            assertFalse(reached(s))
            assertSame(page(s), focus(s))
            assertEquals("Try Again stays", "line", shown(s))
        }
        assertEquals(1, retries)
    }

    @Test fun doesNotFoldUnderTheRemote() {
        val s = screen().get()
        post(s)
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        idle(8_000)
        assertEquals("banner", shown(s))
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("line", shown(s))
    }

    @Test fun comesBackWithItsScreen() {
        val c = screen()
        val s = c.get()
        post(s)
        idle(2_000)
        c.pause()
        assertNull(shown(s))
        c.resume()
        idle(100)
        assertEquals("not yet seen for 6 s", "banner", shown(s))
        idle(6_100)
        c.pause().resume()
        idle(100)
        assertEquals("line", shown(s))
    }

    @Test fun anotherScreenNeitherShowsNorWipesIt() {
        val first = screen()
        val a = first.get()
        post(a)
        first.pause()
        val b = screen().get()
        assertNull(shown(b))
        post(a) // a slow answer for the screen behind
        assertNull(shown(b))
        post(b, "Search Didn't Load\nCheck your connection and try again.")
        NotifyMe.solved(b)
        assertNull(shown(b))
        opened.removeAt(opened.lastIndex).pause().stop().destroy()
        first.resume()
        idle(100)
        assertNotNull("its error and Try Again are still there", shown(a))
    }

    @Test fun takesTurnsWithANotification() {
        val s = screen().get()
        post(s)
        NotifyMe.show(s, View(s).apply { minimumHeight = 100 })
        idle(100)
        assertNull(shown(s))
        idle(6_100)
        assertEquals("banner", shown(s))
        NotifyMe.solved(s)
        NotifyMe.show(s, View(s).apply { minimumHeight = 100 })
        post(s)
        assertNull("waits its turn", shown(s))
        idle(6_100)
        assertEquals("banner", shown(s))
    }

    @Test fun aHeldUpDoesNotEndOnTryAgain() {
        val s = screen().get()
        post(s)
        press(s, KeyEvent.KEYCODE_DPAD_UP, held = 1)
        assertSame(page(s), focus(s))
    }

    @Test fun theRemoteStaysOnTryAgainWhenTheWordsChangeOrANotificationComes() {
        val s = screen().get()
        post(s)
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        post(s, "2 Add-Ons Couldn't Load\nCheck your connection and try again.")
        assertTrue("another failure", reached(s))
        NotifyMe.show(s, View(s).apply { minimumHeight = 100; tag = "news" })
        idle(100)
        assertTrue("a notification", reached(s))
        assertNull(s.window.decorView.findViewWithTag<View>("news"))
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        assertSame(page(s), focus(s))
        assertNotNull("its turn", s.window.decorView.findViewWithTag<View>("news"))
    }

    @Test fun solvedTakesItAway() {
        val s = screen().get()
        post(s)
        NotifyMe.solved(s)
        assertNull(shown(s))
        idle(7_000)
        assertNull(shown(s))
    }

    @Test fun isAStopBetweenTheBarAndTheRows() {
        val s = screen(bar = true).get().also { it.crosses = true }
        post(s)
        idle(7_000)
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(reached(s))
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        assertSame("the same arrow carries on", bar(s), focus(s))
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(reached(s))
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        assertSame(page(s), focus(s))
        for (leave in listOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BACK)) {
            press(s, KeyEvent.KEYCODE_DPAD_UP)
            press(s, leave)
            assertSame("back where it was", page(s), focus(s))
        }
        assertTrue(bar(s).requestFocus())
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(reached(s))
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        assertSame(bar(s), focus(s))
        assertTrue(page(s).requestFocus())
        press(s, KeyEvent.KEYCODE_DPAD_UP, held = 1)
        assertSame("a held arrow runs past", bar(s), focus(s))
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        assertSame("the error is under the bar, not above it", bar(s), focus(s))
        press(s, KeyEvent.KEYCODE_DPAD_UP, held = 1)
        assertSame(bar(s), focus(s))
        assertEquals(0, retries)
    }

    @Test fun leavesTheRemoteWhereItWasWhenItGoes() {
        val s = screen().get()
        post(s)
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(reached(s))
        NotifyMe.solved(s)
        idle(100)
        assertNull(shown(s))
        assertSame(page(s), focus(s))
    }

    @Test fun waitsBehindABox() {
        val s = screen().get()
        s.box = true
        post(s)
        assertNull(shown(s))
        s.box = false
        NotifyMe.restore()
        idle(100)
        assertEquals("banner", shown(s))
        NotifyMe.stepAside()
        assertNull(shown(s))
        NotifyMe.restore()
        idle(100)
        assertEquals("banner", shown(s))
    }

    @Test fun isReadOutOnce() {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager)
        manager.setEnabled(true)
        fun read() = manager.sentAccessibilityEvents.filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString() }
        val c = screen()
        val s = c.get()
        post(s)
        post(s)
        idle(7_000)
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        c.pause().resume()
        idle(100)
        assertEquals(listOf("Couldn't Load Your Stremio Library. Check your connection"), read())
        NotifyMe.solved(s)
        post(s)
        assertEquals("a new failure is read again", 2, read().size)
    }

    /** Every message the app can put in the pop-up, in every language: no bullet, and only the button says to try again. */
    @Test fun noMessageSaysTryAgainOrHasABullet() {
        val app = RuntimeEnvironment.getApplication()
        val manager = shadowOf(app.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager)
        manager.setEnabled(true)
        val retry = mapOf("en" to "try again|again later", "ar" to "حاول", "de" to "erneut.*versuch|versuch.*erneut", "es" to "int[eé]nt",
            "fr" to "r[ée]essay", "hi" to "कोशिश", "it" to "riprov", "pt" to "tente (de novo|novamente)")
        for ((language, said) in retry) {
            RuntimeEnvironment.setQualifiers("+$language")
            val controller = screen()
            val s = controller.get()
            val again = Regex(said, RegexOption.IGNORE_CASE)
            for (old in listOf(R.string.failure_advice_server, R.string.failure_advice_other, R.string.failure_advice_connection))
                assertTrue("$language: the pattern finds the old words", again.containsMatchIn(s.getString(old)))
            assertTrue(again.containsMatchIn(s.getString(R.string.lbx_unavailable, "Watchlist")))
            val titles = listOf(R.string.details_load_failed, R.string.library_load_failed, R.string.home_unreachable,
                R.string.catalog_incomplete, R.string.search_unavailable, R.string.search_incomplete,
                R.string.addons_unreachable, R.string.addons_add_failed, R.string.addons_save_failed).map(s::getString) +
                s.getString(R.string.catalog_addon_failed, "MDBList")
            val messages = titles.flatMap { title -> Failure.values().map { s.failureMessage(title, it) } } +
                listOf(s.getString(R.string.details_load_failed), s.getString(R.string.search_popular_unavailable),
                    s.listUnavailable("Watchlist"))
            fun words(v: View): List<String> = when {
                v is TextView -> listOf(v.text.toString()).filter { it != s.getString(R.string.action_try_again) }
                v is ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
                else -> emptyList()
            }
            for (message in messages) {
                val folded = s.problemFolded(message)
                val drawn = words(s.problemOpen(message)) + words(folded) + words(s.problemFolded(message, 3)) +
                    words(s.problemAlone(message) {}) +
                    folded.contentDescription.toString().removeSuffix(", ${s.getString(R.string.action_try_again)}")
                s.said = null // the card above has taken the words as read
                val before = manager.sentAccessibilityEvents.size
                s.announceProblem(page(s), message)
                idle(1)
                val read = manager.sentAccessibilityEvents.drop(before).filter { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT }
                    .map { it.text.joinToString() }
                assertEquals("$language: read out", 1, read.size)
                for (line in drawn + read) {
                    assertFalse("$language: $line", again.containsMatchIn(line))
                    assertFalse("$language: $line", '·' in line)
                }
            }
            opened.removeAt(opened.lastIndex).pause().stop().destroy()
        }
    }

    @Test fun neverLaysOutThePage() {
        val s = screen().get()
        post(s)
        idle(500)
        val row = s.window.decorView.findViewWithTag<Row>("row")
        val before = row.passes
        idle(6_500)
        assertEquals("line", shown(s))
        press(s, KeyEvent.KEYCODE_DPAD_UP)
        press(s, KeyEvent.KEYCODE_DPAD_DOWN)
        NotifyMe.solved(s)
        idle(100)
        assertEquals(before, row.passes)
    }

    @Test fun manyFailuresAndLongNamesKeepTheButtonNormalAndLarge() {
        val names = listOf("Torrentio", "MDBList", "Letterboxd Watchlist", "Streaming Catalogs Extended")
        val long = "A Very Long Add-On Name That Goes On And On Past Any Sensible Width Of A Television Line"
        for (scale in listOf(100, 115)) {
            RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit().putInt("uiScale", scale).commit()
            for ((failed, message) in listOf(4 to "${names.joinToString(", ")} Couldn't Load\nCheck your connection and try again.",
                1 to "$long Couldn't Load\nCheck your connection and try again.")) {
                val c = screen()
                val s = c.get()
                NotifyMe.problem(s, message, failed) {}
                idle(100)
                fun fits(state: String) {
                    assertEquals(state, shown(s))
                    val button = pill(s)!!
                    val card = button.parent as LinearLayout
                    assertTrue("$scale $state whole button", button.width >= button.paint.measureText(button.text.toString()))
                    assertTrue("$scale $state inside", button.left >= 0 && button.right <= card.width && button.bottom <= card.height)
                    assertTrue("$scale $state on the screen", card.width <= s.window.decorView.width * 6 / 10) // 440 dp at most, 115% included
                }
                fits("banner")
                idle(6_500)
                fits("line")
                val words = (pill(s)!!.parent as LinearLayout).getChildAt(0) as TextView
                if (failed > 1) assertEquals("4 Add-Ons Couldn't Load", words.text.toString())
                NotifyMe.solved(s)
                opened.removeAt(opened.lastIndex).pause().stop().destroy()
            }
        }
    }
}
