package dev.alder

import dev.alder.HomeStyle.Navigation
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import org.robolectric.util.ReflectionHelpers.setField
import java.io.File
import java.io.FileOutputStream

/**
 * Movies and Shows navigation modes, the Customize Home picker, and profile reuse.
 * These scenes use synthetic fixture rows. With -PvoiceFrames=<dir>, they save 1920 x 1080 captures.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Plain29NavigationTest {
    private val app = RuntimeEnvironment.getApplication()
    private var controller: ActivityController<out Screen>? = null
    private lateinit var screen: Screen
    private var api = ""

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        android.app.Instrumentation().setInTouchMode(false)
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Dana").put("color", Profiles.COLORS[0]).put("authKey", "sp-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "sp-fixture").commit()
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit()
        Http.saved = File(app.cacheDir, "sp_http")
        api = Stremio.API
        Stremio.API = "http://127.0.0.1:9/api/" // nothing answers
    }

    @After fun close() {
        ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.dismiss()
        controller?.pause()?.stop()?.destroy()
        Stremio.API = api
    }

    // ---------- the page, with the mock's rows ----------

    private val movieRows = listOf("Continue Watching", "Coming This Week", "All Genres", "Action", "Comedy", "Drama", "Thriller", "Horror", "Science Fiction", "Animation", "Crime", "Romance", "Documentary", "A24")
    private val showRows = listOf("Continue Watching", "All Genres", "Drama", "Comedy", "Crime", "Action & Adventure",
        "Sci-Fi & Fantasy", "Animation", "Mystery", "Documentary", "Reality")

    private fun film(n: Int) = Meta(JSONObject().put("id", "tt%07d".format(n)).put("type", "movie").put("name", "Title $n")
        .put("releaseInfo", "2025").put("description", "A fixture title's story, long enough for two lines under the card on the page."))

    private lateinit var home: MainActivity
    private val built = mutableMapOf<String, Any>()

    private fun page(movie: Boolean, large: Boolean = false, each: Boolean = false, indexEnabled: Boolean = true) {
        if (large) app.getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit()
        if (indexEnabled) HomeStyle.setNavigation(app, if (movie) "Movies" else "Shows", Navigation.INDEX)
        HomeStyle.setGenresEach(app, if (movie) "Movies" else "Shows", each)
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("page", if (movie) "Movies" else "Shows")).setup()
        controller = c
        home = c.get()
        screen = home
        idle(1000)
        val content = getField<LinearLayout>(home, "content")
        for (i in 0 until content.childCount) content.getChildAt(i).visibility = View.GONE // offline: no library, no catalogs
        built.clear()
        var n = 1
        for (title in if (movie) movieRows else showRows) {
            val row: Any = if (title == HomeStyle.CALENDAR) callInstanceMethod(home, "calendarRow") else {
                val items = (0 until 12).map {
                    callInstanceMethod<Any>(home, "metaItem", ClassParameter.from(Meta::class.java, film(n++)),
                        ClassParameter.from(Set::class.java, emptySet<String>()), ClassParameter.from(Boolean::class.javaPrimitiveType, false))
                }
                if (title == "Continue Watching") setField(items[3], "newEpisodeCount", 2) // the rail's dot
                callInstanceMethod(home, "row", ClassParameter.from(String::class.java, title),
                    ClassParameter.from(List::class.java, items), ClassParameter.from(Function1::class.java, null),
                    ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
                    ClassParameter.from(Boolean::class.javaPrimitiveType, title == "Continue Watching"), ClassParameter.from(String::class.java, null),
                    ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null))
            }
            content.addView(callInstanceMethod<View>(row, "getView"))
            built[title] = row
        }
        idle(600)
        first(built.keys.first()).requestFocus()
        idle(600)
    }

    private fun cards(title: String) = callInstanceMethod<List<MediaCardView>>(built.getValue(title), "getCards")
    private fun first(title: String) = cards(title)[0]
    @Suppress("UNCHECKED_CAST")
    private fun index() = getField<BrowseIndex<Any>>(home, "browseIndex")
    private fun groups() = index().side.rows.filter { it.entry == null }.map { it.name.text.toString() }

    // ---------- helpers ----------

    private fun idle(ms: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    private fun key(code: Int) {
        screen.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        screen.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        idle()
    }

    private fun heldLeft() {
        val t = android.os.SystemClock.uptimeMillis()
        screen.dispatchKeyEvent(KeyEvent(t, t + 500, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, 1))
        screen.dispatchKeyEvent(KeyEvent(t, t + 600, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT, 0))
        idle()
    }

    private fun focus(): View? = screen.window.decorView.findFocus()
    private fun open() = index().side.isOpen

    private fun words(v: View): String = when (v) {
        is TextView -> "${v.text}\n"
        is ViewGroup -> (0 until v.childCount).joinToString("") { words(v.getChildAt(it)) }
        else -> ""
    }

    private fun findText(root: View, exact: String): TextView? = when {
        root is TextView && root.text.toString() == exact -> root
        root is ViewGroup -> (0 until root.childCount).firstNotNullOfOrNull { findText(root.getChildAt(it), exact) }
        else -> null
    }

    private fun shot(name: String) {
        idle(500)
        val dir = System.getProperty("voiceFrames") ?: return
        val root = screen.window.decorView
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        root.draw(c)
        ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.let { d -> // the panel over the dimmed page, where the TV puts it
            val dv = d.window!!.decorView
            val lp = d.window!!.attributes
            if (lp.flags and android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0)
                c.drawColor(android.graphics.Color.argb(Math.round(lp.dimAmount * 255), 0, 0, 0))
            c.save(); c.translate(((root.width - dv.width) / 2 + lp.x).toFloat(), ((root.height - dv.height) / 2 + lp.y).toFloat())
            dv.draw(c); c.restore()
        }
        FileOutputStream(File(dir, "$name.png")).use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------- scenes and keys ----------

    @Test fun classicTicksByDefaultAndSwitchOnRestart() {
        page(movie = true, each = true, indexEnabled = false)
        val rail = getField<ScrollRailView>(home, "scrollRail")
        assertTrue(getField<Any?>(home, "browseIndex") == null)
        assertEquals(View.VISIBLE, rail.visibility)
        assertEquals(home.dp(HomeStyle.INSET), callInstanceMethod<View>(built.getValue("Action"), "getHeadingView").paddingLeft)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSame(first("Continue Watching"), focus())
        shot("00-classic-ticks")
        val c = controller!!
        for (style in listOf(Navigation.INDEX, Navigation.ICONS, Navigation.INDEX, Navigation.CLASSIC)) {
            c.pause().stop()
            HomeStyle.setNavigation(app, "Movies", style)
            c.restart().start().resume()
            idle()
            assertEquals(style, getField<Navigation>(home, "navigation"))
            val enabled = style != Navigation.CLASSIC
            assertEquals(enabled, getField<Any?>(home, "browseIndex") != null)
            assertEquals(if (enabled) View.INVISIBLE else View.VISIBLE, rail.visibility)
            assertTrue(HomeStyle.genresEach(app, "Movies"))
        }
    }

    private fun icons(movie: Boolean, frame: String, large: Boolean = false, each: Boolean = false) {
        val name = if (movie) "Movies" else "Shows"
        HomeStyle.setNavigation(app, name, Navigation.ICONS)
        page(movie, large, each, indexEnabled = false)
        assertEquals(Navigation.ICONS, getField<Navigation>(home, "navigation"))
        assertEquals(View.VISIBLE, index().side.rail.visibility)
        val cw = cards("Continue Watching")
        assertSame(cw.first(), focus())
        shot("icons-$frame")
        repeat(2) {
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            assertSame(cw.first(), focus())
            assertFalse(open())
        }
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertSame(cw[1], focus())
        val t = android.os.SystemClock.uptimeMillis()
        for (i in 0..3) {
            screen.dispatchKeyEvent(KeyEvent(t, t + 120L * i, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, i))
            idle(120)
            assertSame(cw.first(), focus())
            assertFalse(open())
        }
        screen.dispatchKeyEvent(KeyEvent(t, t + 480, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_LEFT, 0))
        idle()
        assertSame(cw.first(), focus())
        assertFalse(open())
        if (movie && each) {
            first("Documentary").requestFocus(); idle(600)
            assertSame(first("Documentary"), focus())
            shot(if (large) "icons-25" else "icons-19")
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            assertSame(first("Documentary"), focus())
            assertFalse(open())
        } else if (movie && !large) {
            cards("Comedy")[1].requestFocus(); idle(600)
            assertSame(cards("Comedy")[1], focus())
            shot("icons-03")
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            assertSame(first("Comedy"), focus())
        }
        key(KeyEvent.KEYCODE_BACK)
        val tabs = getField<Map<Any, TextView>>(home, "navItems")
        assertSame(tabs[getField<Any>(home, "page")], focus())
        assertFalse(open())
    }

    @Test fun sideIndexOpensAndBackRestoresOrigin() {
        page(true)
        val origin = first("Continue Watching")
        assertSame(origin, focus())
        assertTrue(groups().containsAll(listOf("Continue Watching", "Genres")))
        heldLeft()
        assertFalse(open())
        assertSame(origin, focus())
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(open())
        assertTrue(index().inside(focus()!!))
        shot("side-index-open")
        key(KeyEvent.KEYCODE_BACK)
        assertFalse(open())
        assertSame(origin, focus())
        cards("Comedy")[1].requestFocus(); idle(600)
        assertSame(cards("Comedy")[1], focus())
        shot("direct-03")
    }

    @Test fun iconsMovies() {
        icons(true, "02")
        val shows = getField<Map<Any, TextView>>(home, "navItems").entries.first { it.value.text.toString() == "Shows" }.key
        callInstanceMethod<Unit>(home, "showPage", ClassParameter.from(shows.javaClass, shows))
        assertTrue(getField<List<*>>(home, "heldRows").isNotEmpty())
        assertEquals(Navigation.CLASSIC, getField<Navigation>(home, "navigation"))
        assertEquals(0, getField<Int>(home, "sideShift"))
        idle(SwapHold.LIMIT_MS + 100)
        assertTrue(getField<List<*>>(home, "heldRows").isEmpty())
        controller!!.pause().stop().destroy()
        built.clear()
        page(true, indexEnabled = false)
        assertEquals(Navigation.ICONS, getField<Navigation>(home, "navigation"))
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertFalse(open())
        assertSame(first("Continue Watching"), focus())
    }
    @Test fun iconsShows() = icons(false, "06")
    @Test fun iconsLarge() = icons(true, "12", large = true)
    @Test fun iconsEach() = icons(true, "18", each = true)
    @Test fun iconsEachLarge() = icons(true, "24", large = true, each = true)
    @Test fun iconsShowsEach() = icons(false, "22", each = true)

    @Test fun pickerShowsAllModesAndUpdatesThePageChoice() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        controller = c
        screen = c.get()
        val root = screen.window.decorView
        (findText(root, "Customize Home")!!.parent as View).requestFocus()
        idle()
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals("Movies", (focus() as TextView).text.toString())
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        val display = focus()!!
        assertTrue(words(display).contains("Page Navigation"))
        assertTrue(words(display).contains("Classic Ticks"))
        for ((label, mode) in listOf("Side Index" to Navigation.INDEX, "Icons Only" to Navigation.ICONS,
            "Classic Ticks" to Navigation.CLASSIC)) {
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            val dialog = ShadowDialog.getLatestDialog()
            assertTrue(dialog.isShowing)
            val panel = dialog.window!!.decorView
            for (option in listOf("Classic Ticks", "Side Index", "Icons Only")) assertNotNull(findText(panel, option))
            if (mode == Navigation.ICONS) shot("page-navigation-picker")
            val target = findText(panel, label)!!
            generateSequence(target as View) { it.parent as? View }.first { it.isClickable }.performClick()
            idle()
            assertSame(display, focus())
            assertTrue(words(display).contains(label))
            assertEquals(mode, HomeStyle.navigation(app, "Movies"))
            assertEquals(Navigation.CLASSIC, HomeStyle.navigation(app, "Shows"))
            val genre = findText(root, "Genres in the Side Menu")
            assertEquals(mode == Navigation.INDEX, genre?.isShown == true)
        }
    }

    @Test fun actualAndroidProfileRemovalAndReusePreservesOtherProfiles() {
        val account = app.getSharedPreferences("account", 0)
        val settings = app.getSharedPreferences("settings", 0)
        val other = Profiles.add(app, "Stay", "sp-other")
        assertEquals("1", other.id)
        val first = JSONObject().put("id", "2").put("name", "Other").put("color", Profiles.COLORS[0]).put("authKey", "sp-neighbor")
        val sentinel = JSONObject().put("id", "11").put("name", "Sentinel").put("color", Profiles.COLORS[0]).put("authKey", "sp-sentinel")
        val seeded = JSONArray(account.getString("profiles", "[]")!!).put(first).put(sentinel)
        account.edit().putString("profiles", seeded.toString()).commit()
        for (profile in listOf("1", "2", "11")) {
            Profiles.setActive(app, profile)
            HomeStyle.setNavigation(app, "Movies", if (profile == "1") Navigation.ICONS else Navigation.INDEX)
            HomeStyle.setNavigation(app, "Shows", if (profile == "1") Navigation.INDEX else Navigation.ICONS)
            HomeStyle.setGenresEach(app, "Movies", profile == "1")
            HomeStyle.setGenresEach(app, "Shows", profile != "1")
        }
        settings.edit().putBoolean("iconsOnly:Movies@1", true).putBoolean("sideIndex:Shows@1", true)
            .putBoolean("genresEach:Movies@1", true).commit()
        val untouched = settings.all.filterKeys { it.endsWith("@2") || it.endsWith("@11") }
        Profiles.removeFromPrefs(account, settings, app.getSharedPreferences("search", 0),
            app.getSharedPreferences("home", 0), "1")
        assertEquals("1", Profiles.add(app, "Replacement", "sp-replacement").id)
        for (page in listOf("Movies", "Shows")) {
            assertEquals(Navigation.CLASSIC, HomeStyle.navigation(app, page))
            assertFalse(HomeStyle.genresEach(app, page))
        }
        assertTrue(settings.getBoolean("iconsOnly:Movies@1", false))
        assertTrue(settings.getBoolean("sideIndex:Shows@1", false))
        assertTrue(settings.getBoolean("genresEach:Movies@1", false))
        assertTrue(settings.all.keys.none { it.startsWith("showing:navigation:") && it.endsWith("@1") })
        assertEquals(untouched, settings.all.filterKeys { it.endsWith("@2") || it.endsWith("@11") })
    }

}
