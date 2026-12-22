package dev.alder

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
import org.junit.Assert.assertArrayEquals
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
 * rail-pages (rounds 1 and 2): Movies' and Shows' collapsing rail and side Index, Grouped and Each Genre, at Normal and
 * Large Text, and Customize Home's "Genres in the Side Menu" row with its panel; Continue Watching as a row there
 * (msg-builder-8). Fixture rows only, built as the page builds them (no posters: grey cards). With -PvoiceFrames=<dir>,
 * each scene is saved at 1920 x 1080 under its reference render's name.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SidePagesScenesTest {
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
        HomeStyle.setNavigation(app, "Movies", HomeStyle.Navigation.INDEX)
        HomeStyle.setNavigation(app, "Shows", HomeStyle.Navigation.INDEX)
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

    private val movieRows = listOf("Continue Watching", "Ready from Notify Me*", "Coming This Week", "All Genres", "Action", "Comedy", "Liked Movies*",
        "Drama", "Thriller", "Horror", "Science Fiction", "Animation", "Crime", "Romance", "Documentary", "A24")
    private val showRows = listOf("Continue Watching", "Liked Shows*", "All Genres", "Drama", "Comedy", "Crime", "Action & Adventure",
        "Sci-Fi & Fantasy", "Animation", "Mystery", "Documentary", "Reality")

    private fun film(n: Int) = Meta(JSONObject().put("id", "tt%07d".format(n)).put("type", "movie").put("name", "Title $n")
        .put("releaseInfo", "2025").put("description", "A fixture title's story, long enough for two lines under the card on the page."))

    private lateinit var home: MainActivity
    private val built = mutableMapOf<String, Any>()

    private fun page(movie: Boolean, large: Boolean = false, each: Boolean = false, genresOnly: Boolean = false, specs: List<String>? = null): MainActivity {
        if (large) app.getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit()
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
        for (spec in specs ?: if (genresOnly) showRows.drop(2) else if (movie) movieRows else showRows) {
            val title = spec.removeSuffix("*")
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
            if (spec.endsWith("*")) setField(row, "pinSource", if (title == "Ready from Notify Me") ListSource.NOTIFY else ListSource.LIKED)
            content.addView(callInstanceMethod<View>(row, "getView"))
            built[title] = row
        }
        idle(600)
        first(built.keys.first()).requestFocus()
        idle(600)
        return home
    }

    private fun cards(title: String) = callInstanceMethod<List<MediaCardView>>(built.getValue(title), "getCards")
    private fun first(title: String) = cards(title)[0]
    @Suppress("UNCHECKED_CAST")
    private fun index() = getField<BrowseIndex<Any>>(home, "browseIndex")
    private fun groups() = index().side.rows.filter { it.entry == null }.map { it.name.text.toString() }
    private fun shown() = index().side.rows.filter { it.view.visibility == View.VISIBLE }.map { it.view.tag as String }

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
    private fun tag() = focus()?.tag
    private fun open() = index().side.isOpen
    private fun at(v: View) = IntArray(2).also(v::getLocationOnScreen)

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

    @Test fun moviesGroupedRailIndexAndKeys() {
        page(movie = true)
        assertEquals(listOf("Continue Watching", "Pinned", "Coming This Week", "Genres", "A24"), groups())
        assertEquals(View.VISIBLE, index().side.rail.visibility)
        assertFalse(open())
        // The rows start beside the rail (x 178 of 1920), the row dots are gone.
        val heading = (callInstanceMethod<View>(built.getValue("Action"), "getHeadingView"))
        assertEquals(index().side.contentX, heading.paddingLeft)
        assertEquals(View.INVISIBLE, getField<View>(home, "scrollRail").visibility)
        // Design rule 9: the list's name is grey and smaller, whether or not the remote is in the row.
        fun listName() = (heading as TextView).text as android.text.Spanned
        fun colours() = listName().getSpans(0, listName().length, android.text.style.ForegroundColorSpan::class.java).map { it.foregroundColor }
        assertEquals(listOf(Screen.TEXT_3), colours())
        assertEquals(1, listName().getSpans(0, listName().length, android.text.style.RelativeSizeSpan::class.java).size)
        first("Action").requestFocus(); idle(600)
        assertEquals(listOf(Screen.TEXT_3), colours())
        first("Continue Watching").requestFocus(); idle(600)
        shot("02-movies-collapsed")

        // A held Left never opens it; Left away from the first poster scrolls the row as before.
        heldLeft()
        assertFalse(open())
        cards("Continue Watching")[2].requestFocus(); idle()
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertFalse(open())
        assertSame(cards("Continue Watching")[1], focus())
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertSame(first("Continue Watching"), focus())

        // Left on the first poster: the Index opens on Continue Watching; nothing on the page moved.
        val card = cards("Continue Watching")[1]
        val before = at(card)
        val state = "mode ${getField<Any>(home, "mode")} page ${getField<Any>(home, "page")} focus ${home.currentFocus} shown ${index().shown}"
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(state + " now " + focus(), open())
        assertEquals("bi:cw", tag())
        assertArrayEquals(before, at(card))
        assertTrue(first("Continue Watching").isFocusable)
        shot("04-movies-index-open")
        key(KeyEvent.KEYCODE_DPAD_LEFT) // nothing
        assertEquals("bi:cw", tag())
        // Down: Pinned; OK opens it; Down onto Notify Me; Right goes there, the Index closes.
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("bi:pin", tag())
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(shown().containsAll(listOf("bi:pin:Ready from Notify Me", "bi:pin:Liked Movies")))
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("bi:pin:Ready from Notify Me", tag())
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFalse(open())
        assertSame(first("Ready from Notify Me"), focus())
        // Back from the Index: the poster Left came from.
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(open())
        assertEquals("bi:pin:Ready from Notify Me", tag())
        key(KeyEvent.KEYCODE_BACK)
        assertFalse(open())
        assertSame(first("Ready from Notify Me"), focus())

        // Mid-row (Comedy, one slot in): Genres lit.
        cards("Comedy")[1].requestFocus(); idle(600)
        shot("03-movies-collapsed-mid-row")
        // From Horror's first poster: Genres open, Horror marked; OK on Genres closes it again.
        first("Horror").requestFocus(); idle(600)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("bi:genres:Horror", tag())
        assertTrue(shown().contains("bi:genres:All Genres") && !shown().contains("bi:pin:Ready from Notify Me"))
        shot("05-movies-group-open")
        // Coming This Week's row.
        key(KeyEvent.KEYCODE_BACK)
        first("Coming This Week").requestFocus(); idle(600)
        shot("15-movies-coming-this-week")
        // Up from the first entry: the top bar, the page back at its first row.
        first("Action").requestFocus(); idle(600)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        repeat(20) { if (tag() != "bi:cw") key(KeyEvent.KEYCODE_DPAD_UP) }
        assertEquals("bi:cw", tag())
        key(KeyEvent.KEYCODE_DPAD_UP)
        assertFalse(open())
        assertTrue(getField<View>(home, "header").hasFocus())
    }

    @Test fun showsWithOnlyGenresStillOpensTheIndex() {
        page(movie = false, genresOnly = true)
        assertEquals(listOf("Genres"), groups())
        assertEquals(View.VISIBLE, index().side.rail.visibility)
        assertEquals(index().side.contentX, at(first("All Genres"))[0])
        shot("shows-genres-only")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(open())
        assertEquals("bi:genres:All Genres", tag())
        assertTrue("bi:genres:Drama" in shown())
        shot("shows-genres-only-index")
        key(KeyEvent.KEYCODE_BACK)
        assertSame(first("All Genres"), focus())
    }

    @Test fun showsGroupedLargeAndEachGenre() {
        page(movie = false)
        assertEquals(listOf("Continue Watching", "Liked Shows", "Genres"), groups()) // one pinned row is named after itself
        shot("06-shows-collapsed")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("bi:cw", tag())
        shot("07-shows-index-open")
        key(KeyEvent.KEYCODE_BACK)
        first("Sci-Fi & Fantasy").requestFocus(); idle(600)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("bi:genres:Sci-Fi & Fantasy", tag())
        shot("08-shows-group-open")
    }

    @Test fun moviesLargeText() {
        page(movie = true, large = true)
        assertEquals(screen.resources.displayMetrics.widthPixels * 500 / 1920, index().side.idxW)
        shot("12-movies-collapsed-large")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        shot("13-movies-index-open-large")
        key(KeyEvent.KEYCODE_BACK)
        first("Horror").requestFocus(); idle(600)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        shot("14-movies-group-open-large")
    }

    @Test fun eachGenre() {
        page(movie = true, each = true)
        assertEquals(listOf("Continue Watching", "Pinned", "Coming This Week", "All Genres", "Action", "Comedy", "Drama", "Thriller", "Horror",
            "Science Fiction", "Animation", "Crime", "Romance", "Documentary", "A24"), groups())
        shot("18-movies-each-genre-collapsed")
        first("Documentary").requestFocus(); idle(600)
        shot("19-movies-each-genre-rail-scrolled")
        // Bright backdrop: the inset glass must stay continuous beside the glyphs, even when the strip scrolls.
        val rail = index().side.rail
        assertEquals(screen.window.decorView.height, rail.height)
        val art = Bitmap.createBitmap(rail.width, rail.height, Bitmap.Config.ARGB_8888)
        art.eraseColor(android.graphics.Color.WHITE)
        rail.draw(Canvas(art))
        // The navigation port replaces the edge-to-edge fade with a rounded housing.
        val side = index().side
        val x = side.idxX - side.u(8)
        val white = android.graphics.Color.WHITE
        val band = (0 until rail.height).filter { art.getPixel(x, it) != white }
        assertTrue("glass covers the scrolled icons", band.size >= side.railD)
        assertEquals("unbroken glass", band.last() - band.first() + 1, band.size)
        assertTrue(band.first() > 0 && band.last() < rail.height - 1)
        assertTrue(android.graphics.Color.red(art.getPixel(x, band[band.size / 2])) < 100)
        assertTrue((0 until rail.height).all { art.getPixel(0, it) == white && art.getPixel(rail.width - 1, it) == white })
        first("Comedy").requestFocus(); idle(600)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("bi:g:Comedy", tag())
        shot("20-movies-each-genre-index-open")
        key(KeyEvent.KEYCODE_BACK)
        first("Documentary").requestFocus(); idle(600)
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("bi:g:Documentary", tag())
        shot("21-movies-each-genre-index-open-far")
    }

    @Test fun eachGenreShowsAndLarge() {
        page(movie = false, each = true)
        assertEquals(12, groups().size)
        shot("22-shows-each-genre-collapsed")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        shot("23-shows-each-genre-index-open")
        controller?.pause()?.stop()?.destroy()
        page(movie = true, large = true, each = true)
        shot("24-movies-each-genre-collapsed-large")
        first("Documentary").requestFocus(); idle(600)
        shot("25-movies-each-genre-rail-scrolled-large")
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        shot("26-movies-each-genre-index-open-large")
    }

    // ---------- the Main check's three Side Index faults ----------

    private val addOnRows = listOf("AI Recommendations", "Trending Now", "All Genres", "Action", "Drama", "A24")

    private fun glyphs() = index().side.rows.filter { it.entry == null }
        .associate { it.name.text.toString() to shadowOf(it.icon!!.drawable).createdFromResId }

    @Test fun anAddOnsRowNeverWearsTheGenresIcon() {
        page(movie = true, specs = addOnRows)
        val g = glyphs()
        assertEquals(R.drawable.ic_ai_mic, g["AI Recommendations"])
        assertEquals(R.drawable.ic_layers, g["Trending Now"])
        assertEquals(R.drawable.ic_rail_genres, g["Genres"])
        assertEquals(1, g.values.count { it == R.drawable.ic_rail_genres })
    }

    @Test fun rowNamesDoNotStickOutBesideTheOpenIndex() {
        page(movie = true, specs = addOnRows)
        fun headings() = built.values.map { callInstanceMethod<View>(it, "getHeadingView").clipBounds?.isEmpty == true }.toSet()
        assertEquals(setOf(false), headings())
        key(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(open())
        assertEquals(setOf(true), headings())
        // A row that arrives while the Index is open (or replaces one) has its name clipped too.
        built["Comedy"] = callInstanceMethod(home, "row", ClassParameter.from(String::class.java, "Comedy"),
            ClassParameter.from(List::class.java, listOf(callInstanceMethod<Any>(home, "metaItem", ClassParameter.from(Meta::class.java, film(999)),
                ClassParameter.from(Set::class.java, emptySet<String>()), ClassParameter.from(Boolean::class.javaPrimitiveType, false)))),
            ClassParameter.from(Function1::class.java, null), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null))
        getField<LinearLayout>(home, "content").addView(callInstanceMethod<View>(built.getValue("Comedy"), "getView"))
        idle()
        assertTrue(open())
        assertEquals(setOf(true), headings())
        key(KeyEvent.KEYCODE_BACK)
        assertFalse(open())
        assertEquals(setOf(false), headings())
    }

    private fun pageNavigation(large: Boolean) {
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", if (large) 115 else 100).commit()
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        controller = c
        screen = c.get()
        (findText(screen.window.decorView, "Customize Home")!!.parent as View).requestFocus()
        idle(300)
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(words(focus()!!).contains("Page Navigation"))
    }

    private fun choose(option: String) {
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        val each = findText(ShadowDialog.getLatestDialog().window!!.decorView, option)!!
        generateSequence(each as View) { it.parent as? View }.first { it.isClickable }.performClick()
        idle()
    }

    private fun help() = getField<TextView>(screen, "hint").text.toString()

    @Test fun pageNavigationsHelpFitsTheChoice() {
        pageNavigation(large = false)
        assertTrue(help(), help().startsWith("With Side Index, press Left"))
        choose("Icons Only")
        assertTrue(help(), help().startsWith("Icons Only marks") && !help().contains("press Left"))
        choose("Classic Ticks")
        assertTrue(help(), help().startsWith("Classic Ticks marks") && !help().contains("press Left"))
        choose("Side Index")
        assertTrue(help(), help().startsWith("With Side Index, press Left"))
    }

    /** Pictures for the three faults: the Index open and closed, and the help under Icons Only, Normal and Large. */
    @Test fun pageNavFaultPictures() {
        for (large in listOf(false, true)) {
            val size = if (large) "large" else "normal"
            page(movie = true, large = large, specs = addOnRows)
            shot("pagenav-rail-$size")
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            shot("pagenav-index-$size")
            controller?.pause()?.stop()?.destroy()
            pageNavigation(large)
            choose("Icons Only")
            shot("pagenav-help-$size")
            controller?.pause()?.stop()?.destroy()
            controller = null
            HomeStyle.setNavigation(app, "Movies", HomeStyle.Navigation.INDEX)
        }
    }

    /** Customize Home › Movies: the side menu's row and its panel; Continue Watching a row like the others. */
    @Test fun customizeHomeGenresRowAndContinueWatching() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        controller = c
        screen = c.get()
        val root = screen.window.decorView
        (findText(root, "Customize Home")!!.parent as View).requestFocus()
        idle(300)
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_RIGHT) } // General, Tabs, Movies
        assertEquals("Movies", (focus() as TextView).text.toString())
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(words(focus()!!).contains("Page Navigation"))
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        val row = focus()!!
        assertTrue(words(row), words(row).contains("Genres in the Side Menu") && words(row).contains("Grouped"))
        val page = words(root)
        assertTrue(page, page.contains("Each Genre gives every genre row its own icon in the side menu."))
        assertFalse(page, page.contains("Always First"))
        // Design choice D: the selected row is soft grey, as every Settings row.
        assertEquals(Screen.ROW_FOCUSED, (row.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor)
        shot("16-settings-genres-row")
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        val panel = ShadowDialog.getLatestDialog()
        assertTrue(panel.isShowing)
        val words = words(panel.window!!.decorView)
        assertTrue(words, words.contains("Genres in the Side Menu") && words.contains("Movies") && words.contains("Each Genre"))
        shot("17-settings-choose-panel")
        val each = findText(panel.window!!.decorView, "Each Genre")!!
        generateSequence(each as View) { it.parent as? View }.first { it.isClickable }.performClick()
        idle()
        assertTrue(HomeStyle.genresEach(app, "Movies"))
        assertFalse(HomeStyle.genresEach(app, "Shows"))
        assertTrue(words(row).contains("Each Genre"))
        // Down: Continue Watching, the first On row; OK turns it off.
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(HomeStyle.CONTINUE, tag())
        assertTrue(HomeStyle.isOn(HomeStyle.rowsOn(app, "Movies"), HomeStyle.CONTINUE, true))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        assertFalse(HomeStyle.isOn(HomeStyle.rowsOn(app, "Movies"), HomeStyle.CONTINUE, true))
        assertNotNull(findText(root, "Continue Watching"))
    }
}
