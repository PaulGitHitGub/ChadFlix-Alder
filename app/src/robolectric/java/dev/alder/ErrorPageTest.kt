package dev.alder

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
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
import org.robolectric.util.ReflectionHelpers.getField
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The system errors on the real pages, against a loopback Stremio: who has the remote, and when the message goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ErrorPageTest {
    private val app = RuntimeEnvironment.getApplication()
    private val opened = mutableListOf<ActivityController<*>>()
    private lateinit var server: Fixture
    private lateinit var api: String
    private lateinit var screen: Screen

    private val movies = listOf("dune2-p" to "Dune: Part Two", "arrival-p" to "Arrival", "interstellar-p" to "Interstellar",
        "shawshank-p" to "The Shawshank Redemption", "darkknight-p" to "The Dark Knight", "inception-p" to "Inception",
        "parasite-p" to "Parasite", "matrix-p" to "The Matrix", "oppenheimer-p" to "Oppenheimer", "pulpfiction-p" to "Pulp Fiction",
        "whiplash-p" to "Whiplash", "yourname-p" to "Your Name.", "knivesout-p" to "Knives Out", "getout-p" to "Get Out",
        "p-alien" to "Alien", "p-mad-max-fury-road" to "Mad Max: Fury Road", "p-the-martian" to "The Martian",
        "p-a-quiet-place" to "A Quiet Place", "p-spiderverse" to "Spider-Verse", "dark-p" to "Dark", "severance-p" to "Severance",
        "tlou-p" to "The Last of Us", "p-shogun" to "Shōgun", "arcane-p" to "Arcane")
    private fun id(file: String) = "tt70%05d".format(movies.indexOfFirst { it.first == file } + 1)

    // ---------- the loopback Stremio, add-ons and pictures ----------

    private inner class Fixture : AutoCloseable {
        val socket = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${socket.localPort}"
        @Volatile var libraryDown = false
        @Volatile var addonsDown = false
        @Volatile var brokenDown = true
        @Volatile var holdBroken: CountDownLatch? = null
        @Volatile var holdLibrary: CountDownLatch? = null
        @Volatile var broken = listOf("MDBList")
        var asked = 0

        init {
            Thread {
                while (!socket.isClosed) {
                    val s = runCatching { socket.accept() }.getOrNull() ?: break
                    Thread { runCatching { serve(s) } }.apply { isDaemon = true }.start()
                }
            }.apply { isDaemon = true }.start()
        }

        private fun line(input: InputStream): String {
            val b = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) b.append(c.toChar())
            }
            return b.toString()
        }

        private fun serve(s: Socket) = s.use {
            val input = s.getInputStream()
            val request = line(input).split(" ")
            if (request.size < 2) return@use
            var length = 0
            while (true) {
                val h = line(input)
                if (h.isEmpty()) break
                if (h.lowercase().startsWith("content-length:")) length = h.substring(15).trim().toInt()
            }
            input.readNBytes(length)
            val path = request[1]
            var body: ByteArray? = null
            var type = "application/json"
            when {
                path == "/api/datastoreGet" -> {
                    asked++
                    holdLibrary?.await(30, TimeUnit.SECONDS)
                    if (libraryDown) return@use
                    body = library().toByteArray()
                }
                path == "/api/addonCollectionGet" -> {
                    if (addonsDown) return@use
                    body = addons().toByteArray()
                }
                path.contains("/catalog/") -> {
                    if (addonsDown) return@use
                    val catalog = path.substringAfter("/catalog/").split("/")[1].removeSuffix(".json")
                    if (catalog.startsWith("broken")) {
                        holdBroken?.await(30, TimeUnit.SECONDS)
                        if (brokenDown) return@use
                    }
                    body = catalog(catalog, path).toByteArray()
                }
            }
            val bytes = body ?: "{}".toByteArray()
            val o = s.getOutputStream()
            o.write("HTTP/1.1 ${if (body == null) "404 Not Found" else "200 OK"}\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            o.write(bytes)
            o.flush()
        }

        fun meta(file: String, name: String, type: String = "movie") = JSONObject().put("id", id(file)).put("type", type).put("name", name)
            .put("releaseInfo", "2024").put("imdbRating", "8.1").put("genres", JSONArray().put("Drama"))
            .put("description", "A family's ordinary week turns when an unexpected visitor arrives, and nobody agrees on what to do next.")

        private fun catalog(id: String, path: String): String {
            val from = when (id) { "top" -> 0; "year" -> 8; "imdbRating" -> 16; "watchly.item.1" -> 4; "watchly.item.2" -> 12
                "letterboxd-watchlist" -> 2; "letterboxd-list-horror" -> 13; else -> 6 }
            val some = (0 until 14).map { movies[(from + it) % movies.size] }
            val list = if (path.contains("search=")) movies.take(7) else some
            return JSONObject().put("metas", JSONArray(list.map { meta(it.first, it.second) })).toString()
        }

        fun library(): String {
            val items = JSONArray()
            movies.take(6).forEachIndexed { i, (file, name) ->
                val item = Library.newItem(id(file), "movie", name, null)
                item.put("removed", false).put("temp", false)
                    .put("_mtime", "2026-12-20T0$i:00:00.000Z")
                    .put("state", JSONObject().put("timeOffset", 2_000_000 + i * 600_000).put("duration", 7_200_000)
                        .put("lastWatched", "2026-12-20T0${9 - i}:00:00.000Z").put("video_id", id(file)))
                Library.setInList(item, i % 2 == 0)
                items.put(item)
            }
            return JSONObject().put("result", items).toString()
        }

        private fun addon(id: String, name: String, catalogs: List<JSONObject>) = JSONObject().put("transportUrl", "$base/$id/manifest.json")
            .put("manifest", JSONObject().put("id", id).put("name", name).put("version", "1.0.0")
                .put("resources", JSONArray().put("catalog")).put("types", JSONArray().put("movie")).put("catalogs", JSONArray(catalogs)))

        private fun cat(id: String, name: String, search: Boolean = false) = JSONObject().put("type", "movie").put("id", id).put("name", name).apply {
            if (search) put("extra", JSONArray().put(JSONObject().put("name", "search")))
        }

        private fun addons(): String {
            val all = JSONArray()
                .put(addon("community.watchly", "Watchly", listOf(cat("watchly.item.1", "Because You Watched Arrival"), cat("watchly.item.2", "Because You Watched Parasite"))))
                .put(addon("community.cinemeta", "Cinemeta", listOf(cat("top", "Popular", true), cat("year", "New Releases"), cat("imdbRating", "Top Rated"))))
                .put(addon("community.stremboxd", "Stremboxd", listOf(cat("letterboxd-watchlist", "Watchlist"), cat("letterboxd-list-horror", "Horror Essentials"))))
            broken.forEachIndexed { i, name -> all.put(addon("community.broken$i", name, listOf(cat("broken$i", "$name Picks", true)))) }
            return JSONObject().put("result", JSONObject().put("addons", all)).toString()
        }

        override fun close() = socket.close()
    }

    // ---------- setup ----------

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        android.app.Instrumentation().setInTouchMode(false)
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Dana").put("color", Profiles.COLORS[0]).put("authKey", "ml-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "ml-fixture").commit()
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit()
        Http.saved = File(app.cacheDir, "ep_offline_http")
        Http.forget()
        (getField<Any>(Stremio, "addonsCache") as MutableMap<*, *>).clear()
        server = Fixture()
        api = Stremio.API
        Stremio.API = "${server.base}/api/"
    }

    @After fun close() {
        NotifyMe.solved(screen)
        NotifyMe.hide()
        opened.asReversed().forEach { runCatching { it.pause().stop().destroy() } }
        Stremio.API = api
        server.close()
    }

    // ---------- helpers ----------

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
    private fun settle(n: Int = 20) = repeat(n) { idle(60); Thread.sleep(50) }
    private fun await(what: String, done: () -> Boolean) {
        var i = 0
        while (i++ < 300 && !done()) { idle(40); Thread.sleep(30) }
        assertTrue("Timed out waiting for $what; on screen: ${words(deco())}", done())
    }
    private fun deco(): View = screen.window.decorView
    private fun words(v: View): String = if (v.visibility != View.VISIBLE) "" else when (v) {
        is TextView -> v.text.toString() + " | "
        is ViewGroup -> (0 until v.childCount).joinToString("") { words(v.getChildAt(it)) }
        else -> ""
    }
    private fun says(part: String) = words(deco()).contains(part)
    private fun tryAgain() = says(screen.getString(R.string.action_try_again))
    private fun focus(): View? = deco().findFocus()
    /** The remote is on the error: its button, or the corner card that holds it. */
    private fun onError() = focus()?.let { f ->
        words(f).contains(screen.getString(R.string.action_try_again)) || f.contentDescription?.endsWith(screen.getString(R.string.action_try_again)) == true
    } == true
    private fun cards(v: View = deco()): Int = (if (v is MediaCardView) 1 else 0) +
        (if (v is ViewGroup && v.visibility == View.VISIBLE) (0 until v.childCount).sumOf { cards(v.getChildAt(it)) } else 0)

    private fun press(code: Int) {
        val t = android.os.SystemClock.uptimeMillis()
        val a = screen as android.app.Activity
        if (!a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))) {
            val way = when (code) { KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; else -> 0 }
            val f = focus()
            val next = if (way == 0 || f == null) null else f.focusSearch(way)
            if (next != null && next !== f) next.requestFocus(way)
        }
        a.dispatchKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
        idle(300)
    }

    private fun main(page: String): MainActivity {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("page", page)).setup()
        opened += c
        screen = c.get()
        idle(300)
        return c.get()
    }
    private fun nav(home: MainActivity, label: String): View {
        val items = getField<Map<Any, View>>(home, "navItems")
        return items.entries.first { getField<String>(it.key, "label") == label }.value
    }

    private fun cache() {
        Stremio.library("ml-fixture", listOf())
        Stremio.addons("ml-fixture", true)
    }

    // ---------- the pages ----------

    @Test fun rowsKeepTheRemoteWhileTheMessageComesAndGoes() {
        cache()
        HomeStyle.genreRows(true).forEach { HomeStyle.setRowOn(app, "Movies", it.second, false) }
        listOf(HomeStyle.ALL_GENRES, HomeStyle.ANIME, HomeStyle.CALENDAR).forEach { HomeStyle.setRowOn(app, "Movies", it, false) }
        listOf("Popular", "New Releases", "Top Rated", "MDBList Picks").forEach { HomeStyle.setRowOn(app, "Movies", it, true) }
        server.holdBroken = CountDownLatch(1)
        val home = main("Movies")
        await("rows") { cards() >= 8 }
        settle(30)
        val bar = nav(home, "Movies")
        assertTrue(bar.requestFocus())
        idle(400)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val poster = focus()
        assertTrue("on a poster", poster is MediaCardView)
        server.holdBroken!!.countDown()
        await("the failure") { says("MDBList Couldn't Load") }
        settle(3)
        assertSame("the message never takes the remote", poster, focus())
        idle(7_000)
        assertFalse("folded", says("Check your connection"))
        assertSame(poster, focus())
        // from the row
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("Up from the first row reaches it", onError())
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertFalse("and Up again goes on", onError())
        // from the bar
        assertTrue(bar.requestFocus())
        idle(400)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("Down from the bar reaches it", onError())
        press(KeyEvent.KEYCODE_BACK)
        assertSame(bar, focus())
        assertTrue("Back leaves Try Again there", tryAgain())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("and Down again goes on to the posters", focus() is MediaCardView)
        // a retry that works
        server.holdBroken = null
        server.brokenDown = false
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(onError())
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(40)
        assertFalse("gone once it loads", tryAgain())
        assertNotNull("the remote is still on the page", focus())
    }

    @Test fun anEmptyPageStartsOnTryAgain() {
        server.addonsDown = true
        server.libraryDown = true
        val home = main("Movies")
        await("the failure") { says("Stremio") }
        settle(10)
        idle(8_000)
        assertTrue("no timer on an empty page", tryAgain())
        assertTrue("starts on the button", onError())
        press(KeyEvent.KEYCODE_BACK)
        assertFalse("Back leaves the card for the bar", onError())
        assertFalse("and does not leave the app", home.isFinishing)
        assertNotNull(focus())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("Down returns to it", onError())
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        settle(40)
        await("it failing again") { tryAgain() }
        settle(5)
        assertTrue("still on the button", onError())
        server.addonsDown = false
        server.libraryDown = false
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        await("the page") { cards() > 0 }
        settle(30)
        assertFalse("gone once it loads", tryAgain())
    }

    @Test fun myListsReachesItFromFilterAndTheBar() {
        Settings.setTabShown(app, "library", true)
        cache()
        Settings.watchlists(app).create("Weekend Movies", null)
        server.libraryDown = true
        val home = main("Home")
        val bar = nav(home, "My Alder")
        assertTrue(bar.requestFocus()) // resting on the tab opens it
        idle(1_500)
        settle(40)
        await("the failure") { says("Stremio Library") }
        settle(6)
        assertSame(bar, focus())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(onError())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        val filter = focus()
        assertFalse(onError())
        assertNotSame(bar, filter)
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(onError())
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertSame(bar, focus())
    }

    @Test fun aFailedLetterboxdListDoesNotSayTryAgainLater() {
        cache()
        server.addonsDown = true
        val c = Robolectric.buildActivity(LetterboxdListActivity::class.java, Intent()
            .putExtra("addon", "${server.base}/community.stremboxd/manifest.json").putExtra("catalog", "letterboxd-watchlist")
            .putExtra("type", "movie").putExtra("name", "Watchlist")).setup()
        opened += c
        screen = c.get()
        await("the failure") { says("Watchlist Is Unavailable") && tryAgain() }
        assertFalse(words(deco()), says("Try Again Later"))
    }

    /** Back to the app, as from a title: the page asks for its library and add-ons again. */
    private fun comeBack() {
        @Suppress("UNCHECKED_CAST")
        (opened.last() as ActivityController<MainActivity>).pause().stop().restart().start().resume()
        settle(40)
    }

    @Test fun aCatalogStillDownIsToldOnceTheLibraryIsBack() {
        cache()
        HomeStyle.genreRows(true).forEach { HomeStyle.setRowOn(app, "Movies", it.second, false) }
        listOf(HomeStyle.ALL_GENRES, HomeStyle.ANIME, HomeStyle.CALENDAR).forEach { HomeStyle.setRowOn(app, "Movies", it, false) }
        listOf("Popular", "MDBList Picks").forEach { HomeStyle.setRowOn(app, "Movies", it, true) }
        server.libraryDown = true
        server.holdBroken = CountDownLatch(1)
        main("Movies")
        await("the library's failure") { says("Reach Stremio") }
        server.holdBroken!!.countDown()
        settle(30)
        server.libraryDown = false
        comeBack()
        await("the catalog's failure") { says("MDBList Couldn't Load") }
        assertFalse(says("Reach Stremio"))
    }

    @Test fun aPageWithNoLibraryRowDropsTheMessageOnceTheAddonsAnswer() {
        server.addonsDown = true
        main("Services")
        await("the failure") { says("Reach Stremio") }
        server.addonsDown = false
        comeBack()
        await("it gone") { !says("Reach Stremio") }
    }

    // ---------- ChadFlix opening straight on My Lists ----------

    /** My Lists as the start page, with one list saved: no page is asked for, and no key is pressed. */
    private fun openOnMyLists(): MainActivity {
        Settings.setTabShown(app, "library", true)
        app.getSharedPreferences("settings", 0).edit().putString(Settings.profileKey(app, "startTab"), "library").commit()
        Settings.watchlists(app).create("Weekend Movies", null)
        val c = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        opened += c
        screen = c.get()
        idle(300)
        return c.get()
    }

    /** On the Filter pill itself, not on a container that holds it (which draws no focus). */
    private fun onFilter() = focus()?.let { it !is android.widget.ScrollView && words(it).startsWith(screen.getString(R.string.mylists_filter)) &&
        !words(it).contains("Weekend Movies") } == true
    private fun onCard() = (focus()?.tag as? String)?.startsWith("card:") == true
    private fun at() = focus()?.let { "${it.javaClass.name} ${it.tag} '${words(it)}'" }

    @Test fun startingOnMyListsWithTheLibraryDownShowsTheRemoteOnFilter() {
        server.libraryDown = true
        openOnMyLists()
        await("the failure") { says("Stremio Library") }
        settle(10)
        assertTrue("before a key: ${at()}", onFilter())
        idle(7_000)
        assertTrue("after the message folds: ${at()}", onFilter())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("one Down: ${at()}", onCard())
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("and back: ${at()}", onFilter())
    }

    @Test fun startingOnMyListsShowsTheRemoteOnFilter() {
        openOnMyLists()
        settle(30)
        assertTrue("before a key: ${at()}", onFilter())
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("one Down: ${at()}", onCard())
    }

    @Test fun aLibraryThatFailsLateLeavesTheRemoteWhereItWent() {
        server.libraryDown = true
        server.holdLibrary = CountDownLatch(1)
        openOnMyLists()
        settle(10)
        assertTrue("before the answer: ${at()}", onFilter())
        // Past the empty Notify Me card, which a failed load takes away, to the saved list.
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("${at()}", "card:wl:Weekend Movies", focus()?.tag)
        server.holdLibrary!!.countDown()
        await("the failure") { says("Stremio Library") }
        settle(10)
        assertEquals("${at()}", "card:wl:Weekend Movies", focus()?.tag) // the cards are drawn again: the same one keeps the remote
    }

    @Test fun aLibraryThatArrivesLateLeavesTheRemoteWhereItWent() {
        server.holdLibrary = CountDownLatch(1)
        openOnMyLists()
        settle(10)
        assertTrue("before the answer: ${at()}", onFilter())
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        val went = words(focus()!!)
        assertFalse(onFilter())
        server.holdLibrary!!.countDown()
        settle(30)
        assertEquals(went, focus()?.let { words(it) })
    }

    @Test fun theTitlePageStartsOnTryAgain() {
        server.addonsDown = true
        val c = Robolectric.buildActivity(DetailsActivity::class.java,
            Intent().putExtra("type", "movie").putExtra("id", id("dune2-p")).putExtra("name", "Dune: Part Two")).setup()
        opened += c
        screen = c.get()
        await("the failure") { says("This Title") }
        settle(30)
        assertTrue(onError())
    }
}
