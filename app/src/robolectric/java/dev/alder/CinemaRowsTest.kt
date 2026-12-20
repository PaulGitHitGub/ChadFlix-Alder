package dev.alder

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import org.robolectric.util.ReflectionHelpers.setField
import java.io.File
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Owner (2026-12-18, exp13): The Gallerist and Focker In-Law were in every genre's New Releases row, marked "In Theaters
 * Only". A row left a film out only when its verdict was known as the row was built; a verdict that came after marked the
 * card and left it there. Now the card leaves every discovery row and Search's catalogue grid where it stands, and the remote
 * on it goes to its neighbour; a typed search keeps it, marked. Fixture ids and names; the films' dates are their kind on
 * that day (open in US theaters within 150 days, no home date reached).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
class CinemaRowsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val day = localEpochDay()
    private val year = java.time.LocalDate.ofEpochDay(day).year
    private var controller: ActivityController<out Screen>? = null
    private var api = ""
    private val tmdb = CinemaOnly.askDates

    private fun onDay(d: Long) = java.time.LocalDate.ofEpochDay(d).toString()
    /** TMDB's release dates as Focker In-Law had them: open in US theaters 23 days ago, its US digital date 11 days off. */
    private val running = JSONObject().put("id", 42).put("results", JSONArray().put(JSONObject().put("iso_3166_1", "US")
        .put("release_dates", JSONArray().put(JSONObject().put("type", 3).put("release_date", onDay(day - 23) + "T00:00:00.000Z"))
            .put(JSONObject().put("type", 4).put("release_date", onDay(day + 11) + "T00:00:00.000Z")))))

    private fun film(n: Int, name: String) = Meta(JSONObject().put("id", "tt%07d".format(n)).put("type", "movie").put("name", name)
        .put("poster", "https://art.example.org/$n.jpg").put("releaseInfo", "$year"))

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        android.app.Instrumentation().setInTouchMode(false)
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Dana").put("color", Profiles.COLORS[0]).put("authKey", "cr-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "cr-fixture").commit()
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit()
        Http.saved = File(app.cacheDir, "cr_http")
        api = Stremio.API
        Stremio.API = "http://127.0.0.1:9/api/" // nothing answers
        Http.keep(CinemaOnly.file(CinemaOnly.owner("p1", "cr-fixture")), null, "{}") // no verdicts yet
        CinemaOnly.load("cr-other", "cr-fixture") // another test's verdicts go: load() keeps the same profile's
        CinemaOnly.load("p1", "cr-fixture")
    }

    @After fun close() {
        controller?.pause()?.stop()?.destroy()
        Stremio.API = api
        CinemaOnly.askDates = tmdb
        CinemaOnly.onChange = null
    }

    private fun idle(ms: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    /** The verdict comes now: TMDB has [id] in US theaters, and the add-ons have no good copy ([good] 0) or two groups agreeing on one. */
    private fun verdictArrives(id: String, good: Int = 0) {
        val waits = mutableListOf<Int>()
        CinemaOnly::class.java.getDeclaredField("sources").apply { isAccessible = true }
            .set(CinemaOnly, { _: String, _: Int, _: Int, wait: () -> Int -> waits += wait(); good })
        CinemaOnly::class.java.getDeclaredField("answers").apply { isAccessible = true }.let { (it.get(CinemaOnly) as MutableMap<*, *>).clear() }
        CinemaOnly.askDates = { JSONObject(running.toString()) }
        CinemaOnly.lookup(app, "cr-fixture", "p1", id, year)
        assertEquals(listOf(CinemaOnly.SOURCES_WAIT_MS), waits) // reserve time for later add-ons
        idle() // the resumed screen hears of it ([Screen.verdictsChanged])
    }

    @Test fun aTimedOutLookupRearmsEvenBeforeTheAddOnReturns() {
        val id = "tt0000991"
        val timers = getField<Map<String, ScheduledFuture<*>>>(CinemaOnly, "timers")
        val waits = java.util.concurrent.CopyOnWriteArrayList<Int>()
        CinemaOnly.askDates = { JSONObject(running.toString()) }
        setField(CinemaOnly, "sources", { imdb: String, _: Int, _: Int, wait: () -> Int ->
            if (imdb == id) {
                waits += wait()
                Thread.sleep(5_000)
            }
            2
        })
        try {
            val page = CinemaOnly.Page({ true }, System.nanoTime() + 500_000_000L)
            CinemaOnly.lookup(app, "cr-fixture", "p1", id, year, page)
            assertTrue(waits.single() in 1..500)
            assertFalse(CinemaOnly.early(id))
            assertTrue(timers.getValue(id).getDelay(TimeUnit.SECONDS) in 3500L..3600L)
            assertFalse(CinemaOnly.pageAsks(id))
        } finally { timers[id]?.cancel(false) }
    }

    @Test fun aClosedPageSkipsLookupAndACompetingRowStillGetsARetry() {
        val id = "tt0000992"
        val timers = getField<Map<String, ScheduledFuture<*>>>(CinemaOnly, "timers")
        val worker = getField<Lazy<java.util.concurrent.ScheduledExecutorService>>(CinemaOnly, "worker\$delegate").value
        var asks = 0
        CinemaOnly.askDates = { asks++; null }
        CinemaOnly.lookup(app, "cr-fixture", "p1", id, year, CinemaOnly.Page({ false }))
        assertFalse(id in timers)
        try {
            CinemaOnly.start(app, "cr-fixture", "p1")
            CinemaOnly.owning(id, CinemaOnly.Page({ true })) {
                CinemaOnly.note(listOf(film(992, "Busy")))
                worker.submit {}.get(2, TimeUnit.SECONDS)
            }
            assertEquals(0, asks)
            assertTrue(timers.getValue(id).getDelay(TimeUnit.SECONDS) in 3500L..3600L)
        } finally { timers[id]?.cancel(false) }
    }

    /** A Movies genre row as [MainActivity] builds it (its films' verdicts unknown, so none is left out), on the page. */
    private fun genreRow(home: MainActivity, title: String, films: List<Meta>): Any {
        films.forEach { assertFalse(leftOutOfRow(it, emptySet())) }
        val items = films.map { m ->
            callInstanceMethod<Any>(home, "metaItem", ClassParameter.from(Meta::class.java, m),
                ClassParameter.from(Set::class.java, emptySet<String>()), ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        }
        val row: Any = callInstanceMethod(home, "row", ClassParameter.from(String::class.java, title),
            ClassParameter.from(List::class.java, items), ClassParameter.from(Function1::class.java, null),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(String::class.java, null),
            ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null))
        setField(row, "discovery", true) // built by a catalog section from a discovery list, not the owner's own
        getField<LinearLayout>(home, "content").addView(callInstanceMethod<View>(row, "getView"))
        return row
    }

    private fun cards(row: Any) = callInstanceMethod<List<MediaCardView>>(row, "getCards")
    private fun names(row: Any) = cards(row).map { it.titleName }
    private fun selected(row: Any) = callInstanceMethod<Int>(row, "getSelected")

    @Test fun aGenreRowLetsAFilmGoWhenItsVerdictComesAfterTheRowWasBuilt() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller = c
        val home = c.get()
        idle(600)
        val films = listOf(film(101, "First"), film(102, "Second"), film(103, "Focker In-Law"), film(104, "Fourth"),
            film(105, "Fifth"), film(106, "Sixth"))
        val newReleases = genreRow(home, "Comedy", films)
        val other = genreRow(home, "Romance", films.reversed()) // the same film in a second genre's row, the remote not in it
        idle()
        // The remote on the film itself, two cards in.
        cards(newReleases)[2].requestFocus()
        idle()
        assertTrue(cards(newReleases)[2].isFocused)
        assertEquals(2, selected(newReleases))

        verdictArrives("tt0000103")
        assertTrue(CinemaOnly.hides("tt0000103"))
        assertEquals(listOf("First", "Second", "Fourth", "Fifth", "Sixth"), names(newReleases))
        assertEquals(listOf("Sixth", "Fifth", "Fourth", "Second", "First"), names(other))
        // The remote went to its neighbour, which now stands where the film did; the row didn't move.
        val focused = home.window.decorView.findFocus()
        assertSame(cards(newReleases)[2], focused)
        assertEquals("Fourth", (focused as MediaCardView).titleName)
        assertEquals(2, selected(newReleases))
        assertEquals(5, callInstanceMethod<List<*>>(newReleases, "getItems").size)
        // Right from there lands on the next card, and the row knows where it is (the cards after the film moved up one).
        callInstanceMethod<HorizontalCardRail>(newReleases, "getRail").scroller.dispatchKeyEvent(
            android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        idle()
        assertEquals("Fifth", (home.window.decorView.findFocus() as MediaCardView).titleName)
        assertEquals(3, selected(newReleases))
        cards(newReleases)[2].requestFocus()
        idle()
        // Nothing left half-laid-out: each card in its own cell, in order.
        val strip = callInstanceMethod<HorizontalCardRail>(newReleases, "getRail").strip
        assertEquals(cards(newReleases), (0 until strip.childCount).map { strip.getChildAt(it) })

        // A typed search keeps it, marked, in black and white.
        val search = MediaCardView(home, "Focker In-Law", null, home = true).also { CinemaOnly.mark(it, "movie", "tt0000103") }
        assertEquals("In Theaters Only", search.markWord?.let(app::getString))
        assertEquals(Images.CardLook.GREY, search.look)

        // A film after it, in theaters too but with a good copy: it stays, in colour, and says so.
        verdictArrives("tt0000105", good = 2)
        assertEquals(listOf("First", "Second", "Fourth", "Fifth", "Sixth"), names(newReleases))
        val early = cards(newReleases)[3]
        assertEquals("In Theaters · Stream Available", early.markWord?.let(app::getString))
        assertEquals(Images.CardLook.COLOUR, early.look)
        // Option 2: two fixed lines in the corner, "In Theaters" in white over "Stream Available" in tungsten.
        val lines: LinearLayout = callInstanceMethod(early, "getLinesView")
        assertEquals(View.VISIBLE, lines.visibility)
        val (top, under) = (0..1).map { lines.getChildAt(it) as android.widget.TextView }
        assertEquals("In Theaters", top.text.toString())
        assertEquals("Stream Available", under.text.toString())
        assertEquals(HomeStyle.WHITE, top.currentTextColor)
        assertEquals(Screen.TUNGSTEN, under.currentTextColor)
        assertTrue(top.isSingleLine && under.isSingleLine)
        val left: LinearLayout? = if (getField<Lazy<*>>(early, "leftMade").isInitialized()) callInstanceMethod(early, "getLeftView") else null
        assertTrue(left == null || left.visibility != View.VISIBLE) // never the one-line label as well
        assertFalse(CinemaOnly.slated("tt0000105")) // Play on its title page, not Notify Me
    }

    /**
     * review-fable.md: S2, a row that's moving waits without looking at its films; S5, the remote's neighbour is wide at
     * once (no widen animation while the strip closes up); S1, a row built after the verdict, from a list made before it.
     */
    @Test fun aMovingRowWaitsTheNeighbourIsWideAtOnceAndALateRowLeavesTheFilmToo() {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        controller = c
        val home = c.get()
        idle(600)
        fun art(n: Int, name: String) = Meta(JSONObject().put("id", "tt%07d".format(n)).put("type", "movie").put("name", name)
            .put("poster", "https://art.example.org/$n.jpg").put("background", "https://art.example.org/b$n.jpg").put("releaseInfo", "$year"))
        val films = listOf(art(101, "First"), art(102, "Second"), art(103, "Focker In-Law"), art(104, "Fourth"),
            art(105, "Fifth"), art(106, "Sixth"))
        val row = genreRow(home, "Comedy", films)
        idle()
        cards(row)[2].requestFocus()
        idle()
        // The verdict lands; the screen isn't told, so the row is driven by hand.
        CinemaOnly.onChange = null
        CinemaOnly::class.java.getDeclaredField("sources").apply { isAccessible = true }.set(CinemaOnly, { _: String, _: Int, _: Int, _: () -> Int -> 0 })
        CinemaOnly.askDates = { JSONObject(running.toString()) }
        CinemaOnly.lookup(app, "cr-fixture", "p1", "tt0000103", year)
        assertTrue(CinemaOnly.hides("tt0000103"))
        setField(home, "verticalHeld", true) // Down held: the row waits
        assertFalse(callInstanceMethod<Boolean>(row, "leave"))
        assertEquals(6, cards(row).size)
        setField(home, "verticalHeld", false)
        assertTrue(callInstanceMethod<Boolean>(row, "leave"))
        val neighbour = cards(row)[2]
        assertEquals("Fourth", neighbour.titleName)
        assertTrue(neighbour.isFocused)
        assertFalse(neighbour.resizing) // already wide, no animation running
        assertTrue(neighbour.layoutParams.width > neighbour.widthPx)
        // An ordinary move does animate, so the check above means something.
        callInstanceMethod<HorizontalCardRail>(row, "getRail").scroller.dispatchKeyEvent(
            android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(cards(row)[3].resizing)
        idle()

        // A refresh whose list was filtered before the verdict, built now (staggered, or parked while the remote was in the row).
        val items = films.map { m ->
            callInstanceMethod<Any>(home, "metaItem", ClassParameter.from(Meta::class.java, m),
                ClassParameter.from(Set::class.java, emptySet<String>()), ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        }
        val late: Any = callInstanceMethod(home, "row", ClassParameter.from(String::class.java, "Romance"),
            ClassParameter.from(List::class.java, items), ClassParameter.from(Function1::class.java, null),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(String::class.java, null),
            ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null))
        setField(late, "discovery", true)
        callInstanceMethod<Any>(home, "leaveBuilt", ClassParameter.from(Class.forName("dev.alder.MainActivity\$Row"), late))
        assertEquals(listOf("First", "Second", "Fourth", "Fifth", "Sixth"), names(late))
        assertEquals(1, getField<Int>(late, "dropped")) // paging goes on from the right place in the list
    }

    @Test fun aGenrePageLetsAFilmGoAndThePostersCloseUp() {
        val c = Robolectric.buildActivity(SearchActivity::class.java).setup()
        controller = c
        val search = c.get()
        idle(600)
        callInstanceMethod<Any>(search, "invalidateCatalogue") // its own first page (nothing answers) is dropped
        val results = getField<LinearLayout>(search, "results")
        results.removeAllViews()
        val grid = Class.forName("dev.alder.ExploreScreen\$PosterGrid").getDeclaredConstructor(ExploreScreen::class.java)
            .apply { isAccessible = true }.newInstance(search)
        val cols = getField<Int>(grid, "cols")
        // Comedy · New Releases: two bands and a bit; the film leaving is the second poster.
        val films = (0 until cols + 3).map { film(200 + it, if (it == 1) "Focker In-Law" else "Film $it") }
        val cards = films.map { m ->
            callInstanceMethod<MediaCardView>(grid, "add", ClassParameter.from(Meta::class.java, m), ClassParameter.from(Int::class.javaPrimitiveType, results.childCount),
                ClassParameter.from(Int::class.javaPrimitiveType, 0), ClassParameter.from(HorizontalCardRail::class.java, null))
        }
        setField(search, "browsed", grid to ExploreQuery(genres = listOf(Pick("35", "Comedy")), sort = "new"))
        idle()
        fun bands() = (0 until results.childCount).map { i -> (results.getChildAt(i) as ViewGroup).let { b -> (0 until b.childCount).map { (b.getChildAt(it) as MediaCardView).titleName } } }
        assertEquals(listOf(cols, 3), bands().map { it.size })
        // The remote on the first poster of the second band: it moves up to the end of the first one, and keeps the remote.
        val remote = cards[cols]
        remote.requestFocus()
        idle()
        assertTrue(remote.isFocused)

        verdictArrives("tt0000201")
        val left = films.filter { it.name != "Focker In-Law" }.map { it.name }
        assertEquals(left, bands().flatten())
        assertEquals(listOf(cols, 2), bands().map { it.size })
        assertTrue(remote.isFocused)
        assertSame(results.getChildAt(0), remote.parent)
        assertEquals(cols - 1, (remote.parent as ViewGroup).indexOfChild(remote))
        // The first column keeps its ring room; the rest their gap.
        for (i in 0 until results.childCount) (results.getChildAt(i) as ViewGroup).let { b ->
            assertEquals(search.dp(ExploreScreen.RING_ROOM / 2), (b.getChildAt(0).layoutParams as LinearLayout.LayoutParams).marginStart)
            for (j in 1 until b.childCount) assertTrue((b.getChildAt(j).layoutParams as LinearLayout.LayoutParams).marginStart != search.dp(ExploreScreen.RING_ROOM / 2))
        }
        assertFalse(results.isFocusable)

        // A filmography keeps it, marked: the same grid as a director's page lets nothing go.
        setField(search, "browsed", grid to ExploreQuery(person = Person(1, "Director", "director", null)))
        verdictArrives("tt0000202")
        assertEquals(left, bands().flatten())
    }
}
