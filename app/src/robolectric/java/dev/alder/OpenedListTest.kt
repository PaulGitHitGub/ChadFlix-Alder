package dev.alder

import android.app.Application
import android.content.Intent
import android.graphics.*
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers.*
import org.robolectric.util.ReflectionHelpers.ClassParameter

/**
 * A list opened from My Lists ([OpenedListActivity]) over the real My Lists page: OK on a card starts it, Back lands on the card.
 * Fixture names and answers, nothing leaves this machine. With -PvoiceFrames=<dir> and -PvoiceArt=<dir> each scene is saved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpenedListTest {
    private val app = RuntimeEnvironment.getApplication()
    private val art = System.getProperty("voiceArt")?.let(::File)
    private val dir = System.getProperty("voiceFrames")?.let(::File)
    private val now = System.currentTimeMillis()
    private lateinit var server: ServerSocket
    private lateinit var api: String
    private val open = mutableListOf<ActivityController<out Screen>>()
    private lateinit var screen: Screen
    private lateinit var home: MainActivity
    private lateinit var homeControl: ActivityController<MainActivity>
    private lateinit var pageControl: ActivityController<OpenedListActivity>
    private val page get() = pageControl.get()

    private class Film(val file: String, val name: String, val year: String, val genre: String, val min: Int, val score: String, val plot: String = "")
    private val films = listOf(
        Film("dune2-p", "Dune: Part Two", "2024", "Science Fiction", 167, "4.4", "Follow the mythic journey of Paul Atreides as he unites with Chani and the Fremen while on a path of revenge against the conspirators who destroyed his family. Facing a choice between the love of his life and the fate of the known universe, Paul endeavors to prevent a terrible future only he can foresee."),
        Film("arrival-p", "Arrival", "2016", "Science Fiction", 116, "4.1", "Taking place after alien crafts land around the world, an expert linguist is recruited by the military to determine whether they come in peace or are a threat."),
        Film("interstellar-p", "Interstellar", "2014", "Adventure", 169, "4.4"), Film("shawshank-p", "The Shawshank Redemption", "1994", "Drama", 142, "4.6"),
        Film("darkknight-p", "The Dark Knight", "2008", "Action", 152, "4.5"), Film("inception-p", "Inception", "2010", "Action", 148, "4.2"),
        Film("parasite-p", "Parasite", "2019", "Comedy", 133, "4.5"), Film("matrix-p", "The Matrix", "1999", "Action", 136, "4.2"),
        Film("oppenheimer-p", "Oppenheimer", "2023", "Drama", 181, "4.2"), Film("pulpfiction-p", "Pulp Fiction", "1994", "Crime", 154, "4.3"),
        Film("whiplash-p", "Whiplash", "2014", "Drama", 107, "4.4"), Film("yourname-p", "Your Name.", "2016", "Animation", 106, "4.2"),
        Film("knivesout-p", "Knives Out", "2019", "Comedy", 131, "4.0"), Film("getout-p", "Get Out", "2017", "Horror", 104, "4.1"),
        Film("p-alien", "Alien", "1979", "Horror", 117, "4.3"), Film("p-mad-max-fury-road", "Mad Max: Fury Road", "2015", "Action", 121, "4.2"),
        Film("p-the-martian", "The Martian", "2015", "Drama", 141, "3.8"), Film("p-a-quiet-place", "A Quiet Place", "2018", "Horror", 91, "3.7"),
        Film("p-spiderverse", "Spider-Man: Into the Spider-Verse", "2018", "Animation", 117, "4.4"))
    private val shows = listOf(
        Film("dark-p", "Dark", "2017", "Mystery", 0, "", "A missing child sets four families on a frantic hunt for answers as they unearth a mind-bending mystery that spans three generations."),
        Film("severance-p", "Severance", "2022", "Drama", 0, ""), Film("tlou-p", "The Last of Us", "2023", "Drama", 0, ""),
        Film("p-shogun", "Shōgun", "2024", "Drama", 0, ""), Film("arcane-p", "Arcane", "2021", "Animation", 0, ""),
        Film("p-succession", "Succession", "2018", "Drama", 0, ""), Film("p-breakingbad", "Breaking Bad", "2008", "Drama", 0, ""),
        Film("p-chernobyl", "Chernobyl", "2019", "Drama", 0, ""), Film("sherlock-p", "Sherlock", "2010", "Mystery", 0, ""),
        Film("p-strangerthings", "Stranger Things", "2016", "Mystery", 0, ""), Film("aot-p", "Attack on Titan", "2013", "Animation", 0, ""),
        Film("omitb-p", "Only Murders in the Building", "2021", "Comedy", 0, ""))
    private var thisYear = false // the films as this year's: only those can be "In Theaters Only"
    private val Film.out get() = if (thisYear) "2026" else year
    private fun filmId(i: Int) = "tt50000%02d".format(i + 1)
    private fun showId(i: Int) = "tt70000%02d".format(i + 1)
    private fun url(file: String) = "http://127.0.0.1:${server.localPort}/$file.jpg"

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        android.app.Instrumentation().setInTouchMode(false)
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Dana").put("color", Profiles.COLORS[0]).put("authKey", "ml-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1").putString("authKey", "ml-fixture").commit()
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").putBoolean("trailerPreviews", false).commit()
        Http.saved = File(app.cacheDir, "ol_http").apply { mkdirs() }
        api = Stremio.API
        Stremio.API = "http://127.0.0.1:9/api/"
        server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) try {
                server.accept().use { c ->
                    c.soTimeout = 3000
                    val r = c.getInputStream().bufferedReader()
                    val path = r.readLine()?.split(" ")?.get(1) ?: return@use
                    while (r.readLine()?.isNotEmpty() == true) Unit
                    val f = art?.let { File(it, path.substring(1)) }?.takeIf { it.isFile }
                    val data = f?.readBytes() ?: ByteArray(0)
                    c.getOutputStream().apply { write("HTTP/1.1 ${if (f != null) 200 else 404} OK\r\nConnection: close\r\nContent-Length: ${data.size}\r\n\r\n".toByteArray()); write(data) }
                }
            } catch (_: java.io.IOException) {}
        }.start()
        details(0, movie = true, "Timothée Chalamet", "Zendaya", "Rebecca Ferguson", "Javier Bardem", photos = true)
        details(1, movie = true, "Amy Adams", "Jeremy Renner", "Forest Whitaker", "Michael Stuhlbarg", photos = false)
        details(0, movie = false, "Louis Hofmann", "Lisa Vicari", "Maja Schöne", "Karoline Eichhorn", photos = false)
    }

    @After fun close() {
        open.asReversed().forEach { runCatching { it.pause().stop().destroy() } }
        Stremio.API = api
        ShadowDialog.getLatestDialog()?.let { if (it.isShowing) it.dismiss() }
        OpenedListActivity.from = null
        OpenedListActivity.landing = null
        Http.keep(CinemaOnly.file(CinemaOnly.owner("p1", "ml-fixture")), null, "{}")
        read()
        server.close()
    }

    /** TMDb's kept answers for title [i]: its id from its IMDb id, then its details with the top-billed cast. */
    private fun details(i: Int, movie: Boolean, vararg names: String, photos: Boolean) {
        val tmdb = 9000 + i + if (movie) 0 else 500
        val f = (if (movie) films else shows)[i]
        Http.keep(Tmdb.findUrl(if (movie) filmId(i) else showId(i)), null,
            JSONObject().put(if (movie) "movie_results" else "tv_results", JSONArray().put(JSONObject().put("id", tmdb).put("overview", f.plot))).toString())
        val cast = JSONArray()
        names.forEachIndexed { n, name -> cast.put(JSONObject().put("name", name).apply { if (photos) put("profile_path", "/dune2-c$n.jpg") }) }
        val d = JSONObject().put("credits", JSONObject().put("cast", cast)).put("overview", f.plot)
        if (movie) d.put("runtime", f.min) else d.put("number_of_seasons", 3)
        Http.keep(if (movie) ExploreCatalogue.movieDetailsUrl(tmdb) else Tmdb.exploreUrl("tv/$tmdb", mapOf("append_to_response" to "external_ids,credits,content_ratings")), null, d.toString())
    }

    /** Pictures the page would fetch, put in memory: TMDb's cast and posters, and MetaHub's backdrops for the first titles. */
    private fun prime(density: Float) {
        val art = art ?: return
        val cards = getField<android.util.LruCache<String, Bitmap>>(Images, "cards")
        fun put(url: String, file: String, w: Int) { cards.put("$url#$w", BitmapFactory.decodeFile(File(art, "$file.jpg").path)) }
        for (i in 0..3) put("https://image.tmdb.org/t/p/w185/dune2-c$i.jpg", "dune2-c$i", Math.round(44 * density))
        for (f in films.take(9)) for (w in listOf(224, 262, 183, 178, 179)) put("https://image.tmdb.org/t/p/w342/${f.file}.jpg", f.file, w)
        val int = Int::class.javaPrimitiveType!!
        val bool = Boolean::class.javaPrimitiveType!!
        for ((id, file) in listOf(filmId(0) to "dune2-b", showId(0) to "dark-b", filmId(1) to "arrival-b", showId(1) to "severance-b", filmId(2) to "interstellar-b")) {
            val url = Images.backgroundFor(id)!!
            val picture = BitmapFactory.decodeFile(File(art, "$file.jpg").path)
            for ((w, look) in listOf(Math.round(HomeStyle.WIDE_W * density) to null, HomeStyle.WASH_W to HomeStyle.wash)) for (wide in listOf(false, true)) {
                val key = callInstanceMethod<String>(Images, "key", ClassParameter.from(String::class.java, url), ClassParameter.from(int, w),
                    ClassParameter.from(Images.Look::class.java, look), ClassParameter.from(bool, false))
                val cache = callInstanceMethod<Any>(Images, "cache", ClassParameter.from(int, w), ClassParameter.from(bool, wide))
                @Suppress("UNCHECKED_CAST")
                (cache as android.util.LruCache<String, Bitmap>).put(key, look?.paint?.invoke(picture.copy(Bitmap.Config.ARGB_8888, true)) ?: picture)
            }
        }
    }

    private fun saved(f: Film, id: String, type: String) = WatchTitle(id, type, f.name, url(f.file), if (f === films[0]) url("dune2-b") else null, f.out,
        if (f.min > 0) "${f.min} min" else null, listOf(f.genre), f.plot.ifEmpty { null }, f.score.ifEmpty { null })

    private fun myLists(large: Boolean = false, parts: Boolean = false): MainActivity {
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", if (large) 115 else 100).commit()
        Settings.setTabShown(app, "library", true)
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("page", "My Alder")).setup()
        open += c
        homeControl = c
        home = c.get()
        screen = home
        idle(300)
        prime(home.resources.displayMetrics.density)
        val day = LocalDate.now().toEpochDay()
        val notify = films.take(9).mapIndexed { i, f ->
            if (i < 3) NotifyFilm(filmId(i), f.name, now + i * 1000, f.out, "/${f.file}.jpg", null, null, now, now, now, true, true, "Torrentio", if (i == 1) "1080p · Web" else "4K · Web")
            else NotifyFilm(filmId(i), f.name, now + i * 1000, f.out, "/${f.file}.jpg", null, day + 3 * i, 0L, 0L, 0L, false, false, null, null)
        }
        assertTrue(NotifyMe.store(home, "showing:Releases:notify@p1").write(NotifyList(notify, now, 0, 0, emptyMap())))
        val lists = Settings.watchlists(home)
        if (lists.all().isEmpty()) {
            lists.create("Date Night", null)
            lists.create("Weekend Picks", null) // movies and shows mixed
            for (i in 11 downTo 0) { lists.toggle("Weekend Picks", saved(films[i + 1], filmId(i + 1), "movie")); lists.toggle("Weekend Picks", saved(shows[i], showId(i), "series")) }
            lists.create("Films Only", null)
            for (i in 0..2) lists.toggle("Films Only", saved(films[i], filmId(i), "movie"))
            fun part(i: Int, season: Int, episode: Int?) = saved(shows[i], showId(i), "series").copy(id = showId(i) + ":$season" + (episode?.let { ":$it" } ?: ""),
                part = SavedPart(showId(i), season, episode, null, episode?.let { "Episode $it" }, 8, url(shows[i].file)))
            for (i in 11 downTo 1) lists.toggleLike(part(i, 1 + i % 3, if (i == 4) 7 else null))
            lists.toggleLike(part(0, 2, null)) // two seasons of one show
            for (e in 1..3) lists.toggleLike(part(0, 1, e))
            if (parts) { lists.toggle("Films Only", part(1, 2, null)); lists.toggle("Films Only", part(2, 1, 4)) }
        }
        callInstanceMethod<Any?>(home, "readNotify")
        setField(home, "library", emptyList<JSONObject>())
        letterboxd(home)
        callInstanceMethod<Any?>(home, "redrawLibrary")
        idle(300)
        val content = getField<ViewGroup>(home, "content")
        val slot = getField<View>(home, "librarySlot")
        for (i in 0 until content.childCount) if (content.getChildAt(i) !== slot) content.getChildAt(i).visibility = View.GONE
        return home
    }

    /** The add-on's picture with the score on it, over the plain one it names. */
    private fun rated(file: String) = "http://127.0.0.1:${server.localPort}/poster?rating=4.2&url=" + java.net.URLEncoder.encode(url(file), "UTF-8")

    /** Card labels 7: a list card's three pictures carry no Letterboxd rating, in its section and under Pinned; other cards load as before. */
    @Test fun listCardCoversShowNoRating() {
        myLists()
        letterboxd(home, rated = true)
        HomeStyle.setRowOn(home, LISTS_ON_MY_LISTS, "lbx:letterboxd-list-horror", true)
        redraw()
        fun covers(id: String): List<String> {
            val card = view().findViewWithTag<View>("card:$id")
            card.requestFocus(); idle(400)
            fun all(v: View): List<View> = listOf(v) + (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } }.orEmpty()
            return all(card).mapNotNull { (it.tag as? ImageVariant)?.url }
        }
        for (id in listOf("lbx:letterboxd-watchlist", "lbx:letterboxd-list-horror")) { // its section, then Pinned
            val urls = covers(id)
            assertEquals(id, 3, urls.size)
            assertTrue("$id $urls", urls.none { "/poster?" in it })
        }
        val own = covers("wl:Weekend Picks")
        assertTrue(own.toString(), own.isNotEmpty() && own.none { "/poster?" in it })
    }

    private fun letterboxd(home: MainActivity, rated: Boolean = false) {
        // The page asks for Letterboxd's lists as it opens. That answer first, or it lands on the lists set here.
        for (i in 0 until 200) { if (!getField<Boolean>(home, "lbxLoading")) break; idle(50); Thread.sleep(20) }
        assertFalse("Letterboxd's lists have answered", getField<Boolean>(home, "lbxLoading"))
        val manifest = JSONObject().put("id", "community.stremboxd").put("name", "Stremboxd").put("catalogs", JSONArray())
        val addon = Addon(JSONObject().put("manifest", manifest).put("transportUrl", "http://127.0.0.1/manifest.json"))
        val catalogs = listOf("letterboxd-watchlist" to "Watchlist", "letterboxd-list-horror" to "Horror Essentials", "letterboxd-list-criterion" to "Criterion Gaps").mapIndexed { n, (id, name) ->
            Pair(Addon.Catalog(addon, "movie", id, name, false, emptyList(), emptyMap()), (0 until listOf(87, 41, 63)[n]).map { i ->
                val f = films[i % films.size]
                Meta(saved(f, if (i < films.size) filmId(i) else "tt59%05d".format(i + n * 100), "movie").json().apply { if (rated) put("poster", rated(f.file)) })
            })
        }
        setField(home, "lbxAt", catalogs.associate { "lbx:${it.first.id}" to now - 2 * 3_600_000L })
        for ((n, l) in catalogs.withIndex()) app.getSharedPreferences("settings", 0).edit().putString(Settings.profileKey(app, "showing:MyLists:lbxSeen:lbx:${l.first.id}"),
            JSONArray(l.second.drop(if (n == 0) 5 else 0).map { it.id }).toString()).commit()
        setField(home, "lbxLists", callInstanceMethod(home, "letterboxdEntries", ClassParameter.from(List::class.java, catalogs)))
        setField(home, "lbxLoading", false); setField(home, "lbxConnected", true)
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
    private fun settle() { repeat(12) { Thread.sleep(80); idle(120) }; Thread.sleep(300); idle(800) }
    // The window moves the focus for a key no view took (ViewRootImpl does it on the TV; VoiceTest's own helper does the same).
    private fun key(code: Int) {
        val dir = mapOf(19 to View.FOCUS_UP, 20 to View.FOCUS_DOWN, 21 to View.FOCUS_LEFT, 22 to View.FOCUS_RIGHT)[code]
        if (!screen.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)) && dir != null) focus()?.focusSearch(dir)?.requestFocus(dir)
        screen.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)); idle(400) }
    private fun focus(): View? = screen.window.decorView.findFocus()
    private fun where(): String { val v = focus() ?: return "none"; val t = v.tag; return when { t is Meta -> t.name; t is String -> t; else -> words(v).trim().replace("\n", " ") } }
    private fun words(v: View): String = if (v is android.widget.TextView) "${v.text}\n" else (v as? ViewGroup)?.let { g -> (0 until g.childCount).joinToString("") { words(g.getChildAt(it)) } } ?: ""
    private fun ok() = key(KeyEvent.KEYCODE_DPAD_CENTER)
    private fun left() = key(KeyEvent.KEYCODE_DPAD_LEFT)
    private fun right() = key(KeyEvent.KEYCODE_DPAD_RIGHT)
    private fun up() = key(KeyEvent.KEYCODE_DPAD_UP)
    private fun down() = key(KeyEvent.KEYCODE_DPAD_DOWN)
    private fun hold() { focus()!!.performLongClick(); idle(300) }
    private fun text() = words(screen.window.decorView)
    private fun view(): MyListsView = getField(home, "myLists")
    private fun redraw() { callInstanceMethod<Any?>(home, "redrawLibrary"); idle(400) }
    private fun menu(): android.app.Dialog = ShadowDialog.getLatestDialog().also { assertTrue(it.isShowing) }
    private fun rows() = words(menu().window!!.decorView)
    /** The row or pill that says [words] (a confirmation's title can say the same), else the words themselves. */
    private fun find(v: View, words: String): View? {
        val said = texts(v).filter { it.text.toString() == words }
        return said.firstNotNullOfOrNull { t -> generateSequence(t as View) { it.parent as? View }.firstOrNull { it.isClickable } } ?: said.firstOrNull()
    }
    private fun pick(words: String) { val row = find(menu().window!!.decorView, words); assertNotNull(rows(), row); row!!.performClick(); idle(400) }
    private fun pill(which: String): View = if (which == "Sort") sortPill().view() else getField<Any>(page, "filterPill").view()
    private fun sortPill(): Any = callInstanceMethod(page, "getSortButton")
    private fun Any.view(): View = callInstanceMethod(this, "getView")
    private fun shown(v: View) = v.isShown && v.width > 0
    private fun position() = getField<android.widget.TextView>(page, "position").text.toString()
    private fun names() = cards().mapNotNull { (it.tag as? Meta)?.name }
    private fun cards(): List<MediaCardView> { val r = callInstanceMethod<ViewGroup>(page, "getResults"); return (0 until r.childCount).flatMap { i -> (r.getChildAt(i) as? ViewGroup)?.let { g -> (0 until g.childCount).mapNotNull { g.getChildAt(it) as? MediaCardView } }.orEmpty() } }
    /** Where [v] is drawn: at Large the hero is laid out larger and drawn back to size. */
    private fun box(v: View): Rect { val r = RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()); Matrix().also { v.transformMatrixToGlobal(it); it.mapRect(r) }; return Rect().also { r.round(it) } }

    /** OK on [id]'s card in My Lists, and the page Android would start for it; My Lists is stopped behind it. */
    private fun openFrom(id: String) {
        val card = view().findViewWithTag<View>("card:$id")
        assertNotNull(id, card)
        assertTrue(card.requestFocus())
        idle(300)
        shadowOf(home).clearNextStartedActivities()
        ok()
        val intent = shadowOf(home).nextStartedActivity
        assertEquals(OpenedListActivity::class.java.name, intent.component!!.className)
        homeControl.pause()
        start(intent, null)
        homeControl.stop()
    }

    private fun start(intent: Intent, state: android.os.Bundle?) {
        val c = Robolectric.buildActivity(OpenedListActivity::class.java, intent)
        open += c
        if (state == null) c.create() else c.create(state)
        pageControl = c
        screen = c.get()
        if (screen.isFinishing) return
        c.start().postCreate(state).resume().visible().windowFocusChanged(true)
        settle()
    }

    /** The page has closed: My Lists comes back as Android brings it. */
    private fun home() {
        assertTrue("The list closed", page.isFinishing)
        page.finish() // Android's Back calls it; Robolectric's only notes that the page is done
        pageControl.pause()
        screen = home
        homeControl.restart().start().resume()
        idle(500)
        pageControl.stop().destroy()
        open -= pageControl
        idle(500)
    }

    // ---------- the picture, with the app's own round clips applied ----------

    /**
     * TEST ONLY. Robolectric's software canvas ignores View.clipToOutline, so portraits, posters and art draw with square corners.
     * Here every view that clips to a rounded outline gets that outline (asked from its own outlineProvider): the page is drawn again
     * without those views, and what lies outside each outline comes from that second drawing.
     */
    private fun shot(name: String) {
        if (dir == null) return
        idle(500)
        val root = screen.window.decorView
        fun draw() = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        val full = draw()
        val clipped = mutableListOf<Triple<View, RectF, Float>>()
        fun walk(v: View, seen: Boolean) {
            if (!seen || v.visibility != View.VISIBLE || v.alpha == 0f || v.width == 0) return
            if (v.clipToOutline) {
                val o = Outline(); v.outlineProvider?.getOutline(v, o)
                val r = Rect()
                if (!o.isEmpty && o.getRect(r) && o.radius > 0f) {
                    clipped += Triple(v, RectF(r), o.radius)
                    if (v is FaceView) assertTrue("$name: a round portrait", v.width == v.height && o.radius * 2 >= v.width)
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), true)
        }
        walk(root, true)
        val alphas = clipped.map { it.first.alpha }
        clipped.forEach { it.first.alpha = 0f }
        val without = draw()
        clipped.forEachIndexed { i, c -> c.first.alpha = alphas[i] }
        val canvas = Canvas(full)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(without, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        for ((v, r, radius) in clipped) {
            val m = Matrix()
            v.transformMatrixToGlobal(m)
            val outside = Path().apply { fillType = Path.FillType.EVEN_ODD; addRect(-1f, -1f, v.width + 1f, v.height + 1f, Path.Direction.CW); addRoundRect(r, radius, radius, Path.Direction.CW) }
            outside.transform(m)
            canvas.save()
            var p = v.parent as? View
            while (p != null) { val at = Rect(); if (p is android.widget.ScrollView && p.getGlobalVisibleRect(at)) canvas.clipRect(at); p = p.parent as? View }
            canvas.drawPath(outside, paint)
            canvas.restore()
        }
        File(dir!!, "$name.png").outputStream().use { full.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------- the page and its controls ----------

    private fun controls(large: Boolean) {
        val s = if (large) "-large" else ""
        myLists(large)
        assertTrue(words(view()).contains("87 Titles · 5 New"))
        // Design rule 5: counts of something new or newly ready are red, as are the Index's dots.
        for (count in listOf("5 New", "3 Ready", "With Updates")) {
            val colors = texts(view()).mapNotNull { t -> (t.text as? android.text.Spanned)?.let { s ->
                val at = s.toString().indexOf(count)
                if (at < 0) null else s.getSpans(at, at + count.length, android.text.style.ForegroundColorSpan::class.java).single().foregroundColor } }
            assertTrue(count, colors.isNotEmpty() && colors.all { it == HomeStyle.LIST_RED })
        }
        val dots = getField<Any>(view(), "side").let { getField<List<Any>>(it, "rows") }.mapNotNull { getField<View?>(it, "dot") }
        assertTrue(dots.isNotEmpty() && dots.all { (it.background as android.graphics.drawable.GradientDrawable).color!!.defaultColor == HomeStyle.LIST_RED })
        openFrom("lbx:letterboxd-watchlist")
        assertEquals("Dune: Part Two", where())
        assertEquals("1 of 87", position())
        // Design rule 4: the list's count after its name takes the small dot.
        assertTrue(getField<android.widget.TextView>(page, "count").text.toString().startsWith("  ·  "))
        val all = text()
        assertTrue(all, all.contains("Letterboxd Watchlist") && all.contains("87 Titles") && !all.contains("Show on a Page"))
        for (id in listOf("lbx:letterboxd-watchlist", "liked:seasons", "wl:Weekend Picks", "notify")) {
            if (id != "lbx:letterboxd-watchlist") openFrom(id)
            assertTrue("$id: Sort says so", find(pill("Sort"), "Sort") != null && shown(find(pill("Sort"), "Sort")!!))
            val value = callInstanceMethod<android.widget.TextView>(sortPill(), "getValue")
            assertEquals("$id: ${value.text} is whole", 0, value.layout.getEllipsisCount(0))
            val block = pill("Sort").parent as View
            assertTrue("$id: the pill keeps in its block", box(pill("Sort")).width() == box(block).width())
            val faces = getField<ViewGroup>(page, "infoFaces")
            assertEquals("$id: Sort ends level with the cast row", box(faces).bottom.toFloat(), box(pill("Sort")).bottom.toFloat(), 1f)
            assertEquals(id != "notify", shown(pill("Filter")))
            if (id != "notify") assertTrue("$id: Filter over Sort", box(pill("Filter")).bottom < box(pill("Sort")).top && box(pill("Filter")).left == box(pill("Sort")).left)
            shot("page-" + id.substringAfter(':').substringBefore(' ').lowercase() + s)
            key(KeyEvent.KEYCODE_BACK)
            home()
            assertEquals("card:$id", where())
        }
    }

    private fun draw(v: View, name: String) {
        if (dir == null) return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(Screen.BASE); v.draw(this) }
        dir.mkdirs()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun menuPicture(name: String) { val d = menu(); idle(400); draw(d.window!!.decorView, name); d.dismiss(); idle(300) }

    private fun heading(row: Any): View = callInstanceMethod<View>(row, "getView").let { texts(it).first { t -> t.text.isNotBlank() } }

    private fun design(large: Boolean) {
        val s = if (large) "large" else "normal"
        myLists(large)
        shot("design-mylists-$s")
        openFrom("notify")
        shot("design-notify-$s")
        hold()
        menuPicture("design-notify-hold-$s")
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("lbx:letterboxd-watchlist")
        shot("design-letterboxd-$s")
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("wl:Weekend Picks")
        shot("design-mixed-$s")
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("liked:seasons")
        shot("design-seasons-$s")
        key(KeyEvent.KEYCODE_BACK); home()
        // Home's own pieces, drawn by the code Home uses: its two headings with a detail, a Hold OK menu and the Showing tile.
        val width = home.window.decorView.width
        val density = home.resources.displayMetrics.density
        val board = LinearLayout(home).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Screen.BASE); setPadding(0, 16, 0, 16) }
        setField(home, "page", getStaticField<Any>(Class.forName("dev.alder.MainActivity\$Page"), "HOME"))
        val host = android.widget.FrameLayout(home)
        setField(home, "content", LinearLayout(home).apply { addView(host) })
        setField(home, "notifyHome", host)
        callInstanceMethod<Any?>(home, "drawNotifyHome")
        (host.parent as android.view.ViewGroup).removeView(host)
        board.addView(host)
        board.addView(callInstanceMethod<View>(callInstanceMethod<Any>(home, "calendarRow"), "getView"))
        val tile = MediaCardView(home, "", null, null, (152 * density).toInt(), (248 * density).toInt(), home = true)
        HomeStyle.dressTile(home, tile, "All", "All Activity", activityTile = true)
        board.addView(tile, LinearLayout.LayoutParams((152 * density).toInt(), (248 * density).toInt()).apply { leftMargin = 66 })
        repeat(2) {
            board.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            board.layout(0, 0, width, board.measuredHeight)
            idle(300)
        }
        draw(board, "design-home-$s")
        home.holdMenu(WatchTitle(filmId(4), "movie", films[4].name, null, null, "2008", null, listOf("Action"), null, null))
        menuPicture("design-home-hold-$s")
    }

    @Test fun designPictures() = design(false)
    @Test fun designPicturesAtLarge() = design(true)

    @Test fun controlsAndSortLabel() = controls(false)
    @Test fun controlsAndSortLabelAtLarge() = controls(true)

    @Test fun upAndDownMoveThroughFilterAndSort() {
        myLists()
        openFrom("wl:Weekend Picks")
        val first = where()
        up(); assertSame(pill("Sort"), focus())
        up(); assertSame(pill("Filter"), focus())
        up(); assertSame(pill("Filter"), focus())
        right(); assertSame(pill("Filter"), focus())
        shot("filter-focused")
        down(); assertSame(pill("Sort"), focus())
        right(); assertSame(pill("Sort"), focus())
        shot("sort-focused")
        down(); assertEquals(first, where())
    }

    @Test fun sortAndFilterMenusReorderAndKeepTheRemote() {
        myLists()
        openFrom("wl:Weekend Picks")
        val saved = names()
        assertEquals(24, saved.size)
        up(); ok()
        assertTrue(rows(), rows().contains("Date Added") && rows().contains("A–Z") && rows().contains("Year"))
        shot("sort-menu")
        pick("A–Z")
        settle()
        assertEquals(saved.sortedBy { it.lowercase() }, names())
        assertSame("The remote stays on Sort", pill("Sort"), focus())
        assertEquals("1 of 24", position())
        assertTrue("The hero is the first title", getField<View>(page, "infoPanel").let(::words).contains(names()[0]))
        up(); ok()
        assertTrue(rows(), rows().contains("All") && rows().contains("Movies") && rows().contains("Shows"))
        pick("Shows")
        settle()
        assertEquals(shows.map { it.name }.sortedBy { it.lowercase() }, names())
        assertSame("The remote stays on Filter", pill("Filter"), focus())
        down(); down()
        assertEquals(names()[0], where())
        // Another list starts in its own order, unfiltered.
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("wl:Films Only")
        assertEquals(3, names().size)
        up(); up(); ok(); pick("Shows"); settle()
        assertTrue(text(), text().contains("No Matches"))
        assertSame(pill("Filter"), focus())
        shot("no-matches")
        ok(); pick("All"); settle()
        assertEquals(3, names().size)
    }

    @Test fun aLongListLoadsOnAndBackFindsItsPlace() {
        myLists()
        val lists = Settings.watchlists(home)
        lists.create("Long", null)
        for (i in 250 downTo 1) lists.toggle("Long", WatchTitle("tt60%05d".format(i), "movie", "Title $i", null, null, "2001"))
        redraw()
        openFrom("wl:Long")
        assertEquals(100, names().size)
        repeat(27) { down() }
        assertEquals("Title 244", where())
        assertEquals("244 of 250", position())
        assertEquals(250, names().size)
        val at = box(focus()!!)
        assertTrue("$at", at.top >= 0 && at.bottom <= 1080)
        // A title leaves elsewhere: the remote stays on the one it was on, in place.
        lists.toggle("Long", WatchTitle("tt6000003", "movie", "Title 3", null, null, "2001"))
        redraw(); settle()
        assertEquals("Title 244", where())
        assertEquals("243 of 249", position())
        assertTrue("${box(focus()!!)}", box(focus()!!).top >= 0 && box(focus()!!).bottom <= 1080)
    }

    @Test fun openingAListMarksItsNewsSeen() {
        myLists()
        openFrom("lbx:letterboxd-watchlist")
        assertEquals("Its New tags stay while it is open", 5, cards().count { it.findViewWithTag<View>("listTag") != null })
        key(KeyEvent.KEYCODE_BACK); home()
        assertFalse(words(view()), words(view()).contains("5 New"))
    }

    // ---------- the Index ----------

    @Test fun indexSwitchesListsAndBackGoesToTheNewCard() {
        myLists()
        openFrom("lbx:letterboxd-watchlist")
        right(); left(); left() // the second poster, the first, the Index
        assertEquals("sub:LETTERBOXD:lbx:letterboxd-watchlist", where())
        shot("index")
        key(KeyEvent.KEYCODE_BACK)
        assertEquals("Back closes it where Left opened it", "Dune: Part Two", where())
        assertFalse(page.isFinishing)
        left(); down()
        settle()
        assertEquals("sub:LETTERBOXD:lbx:letterboxd-list-horror", where())
        assertTrue("Resting on a list shows it", text().contains("41 Titles") && names().size == 41)
        right()
        assertEquals("Dune: Part Two", where())
        assertEquals("1 of 41", position())
        // Right before the rest is over opens it too, and its first poster takes the remote.
        left()
        page.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        page.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        settle()
        assertEquals("1 of 63", position())
        assertTrue(focus()!!.tag is Meta)
        key(KeyEvent.KEYCODE_BACK)
        home()
        assertEquals("card:lbx:letterboxd-list-criterion", where())
        val at = box(focus()!!)
        assertTrue("Its card is on screen: $at", at.top > 0 && at.bottom <= 1080)
    }

    @Test fun leftFromAPillOpensTheIndexAndSourcesOpenTheirLists() {
        myLists()
        openFrom("wl:Weekend Picks")
        up(); left()
        assertEquals("sub:WATCHLISTS:wl:Weekend Picks", where())
        key(KeyEvent.KEYCODE_BACK)
        assertSame(pill("Sort"), focus())
        up(); left(); right()
        assertSame("Right on the same list closes it", pill("Filter"), focus())
        left()
        up(); up() // its source, then the next source's last row
        while (!where().startsWith("src:NOTIFY")) up()
        ok(); settle() // a single list opens at once
        assertEquals("Dune: Part Two", where())
        assertTrue(text(), text().contains("Notify Me"))
        left(); assertEquals("tile", where())
        left(); assertEquals("src:NOTIFY", where())
        while (where() != "src:LIKED") down()
        ok()
        assertEquals("src:LIKED", where())
        down()
        assertEquals("sub:LIKED:liked:seasons", where())
        ok(); settle()
        assertTrue(text(), text().contains("Liked Seasons"))
        assertTrue(focus()!!.tag is Meta)
        key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:liked:seasons", where())
    }

    // ---------- Notify Me and Liked Seasons ----------

    @Test fun notifyMeOpensOnTheFirstTitleAndItsTileFilters() {
        myLists()
        openFrom("notify")
        assertEquals("Dune: Part Two", where())
        assertEquals("1 of 9", position())
        assertEquals("tile", cards()[0].tag)
        assertTrue(text(), text().contains("Ready Now") && !text().contains("Now Available"))
        left()
        assertEquals("tile", where())
        assertEquals("9 Titles", position())
        // Design rule 5: the tile's ready count is red.
        val count = texts(focus()!!).single { it.text.toString() == "3 Ready" }
        assertEquals(HomeStyle.LIST_RED, count.currentTextColor)
        shot("notify-tile")
        ok(); settle()
        assertEquals("tile", where())
        assertEquals(3, names().size)
        assertEquals("3 Titles", position())
        assertTrue(words(focus()!!), words(focus()!!).contains("Ready Now"))
        // Design rule 2: the status is plain words over the corner shade, not a dark box.
        assertEquals(List(3) { "Ready Now" }, cards().drop(1).map(::corner))
        assertTrue(cards().none { it.findViewWithTag<View>("listTag") != null })
        ok(); settle()
        assertEquals(6, names().size)
        assertTrue(text(), getField<View>(page, "infoPanel").let(::words).contains(names()[0]))
        ok(); settle()
        assertEquals(9, names().size)
        // Up from the tile is Sort, which offers Notify Me's own orders; nothing above it.
        up(); assertSame(pill("Sort"), focus())
        up(); assertSame(pill("Sort"), focus())
        ok()
        assertTrue(rows(), rows().contains("Ready First") && rows().contains("Date Added") && rows().contains("A–Z") && !rows().contains("Year"))
        pick("A–Z"); settle()
        assertEquals(films.take(9).map { it.name }.sortedBy { it.lowercase() }, names())
        // Down a row and back up to the tile: the page is at its top again.
        down(); left(); key(KeyEvent.KEYCODE_BACK); down()
        key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:notify", where())
        // The Ready Now card opens Notify Me with those showing, and gets the remote back.
        openFrom("notify:ready")
        assertEquals(3, names().size)
        key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:notify:ready", where())
    }

    /** What a poster's corner says, over its soft shade ([cornerTime]). */
    private fun corner(card: MediaCardView) = texts(card).firstOrNull { it.isShown && it.text.isNotEmpty() && (it.parent as View).background is android.graphics.drawable.ShapeDrawable }?.text?.toString()

    @Test fun stopNotifyingFromTheListTakesItsPosterAway() {
        myLists()
        openFrom("notify")
        repeat(3) { right() }
        val gone = where()
        val next = names()[4]
        hold()
        assertTrue(rows(), rows().contains("Open") && rows().contains("Stop Notifying"))
        shot("notify-hold")
        pick("Stop Notifying"); settle()
        assertFalse(names().contains(gone))
        assertEquals("The next title has the remote", next, where())
        assertEquals("4 of 8", position())
        assertTrue(text(), text().contains("8 Titles"))
    }

    @Test fun likedSeasonsShowsEverySeasonWithItsLine() {
        myLists()
        openFrom("liked:seasons")
        assertEquals("Both seasons of one show have a poster", 2, names().count { it == "Dark" })
        assertEquals("1 of 13", position())
        val band = cards()[0].parent as LinearLayout
        assertTrue("Room for one line under the posters", band.paddingBottom >= 36)
        val facts = getField<View>(page, "infoPanel").let(::words)
        assertTrue(facts, facts.contains("S1 · 3 Episodes") && facts.contains("2017"))
        up(); up(); ok()
        assertTrue(rows(), rows().contains("All\n") && rows().contains("Whole Seasons\n") && rows().contains("Some Episodes\n") && !rows().contains("Movies") && !rows().contains("Shows"))
        shot("seasons-filter")
        pick("Some Episodes"); settle()
        assertEquals(listOf("Dark", "Arcane"), names())
        shot("seasons-some-episodes")
        ok(); pick("Whole Seasons"); settle()
        assertEquals(11, names().size)
        ok(); pick("All"); settle()
        down(); down()
        hold()
        assertTrue(rows(), rows().contains("Dark · S1, 3 Episodes") && rows().contains("Remove from Liked") && !rows().contains("Add to a Watchlist"))
        pick("Remove from Liked"); pick("Remove"); settle()
        assertEquals(12, names().size)
        assertEquals("1 of 12", position())
        shadowOf(page).clearNextStartedActivities()
        ok()
        val opened = shadowOf(page).nextStartedActivity
        assertEquals(DetailsActivity::class.java.name, opened.component!!.className)
        assertEquals(2, opened.getIntExtra("savedSeason", -1))
    }

    // ---------- OK, hold-OK and the list's own menu ----------

    @Test fun okOpensATitleAndHoldRemovesIt() {
        myLists()
        openFrom("wl:Films Only")
        right()
        val title = where()
        shadowOf(page).clearNextStartedActivities()
        ok()
        val opened = shadowOf(page).nextStartedActivity
        assertEquals(DetailsActivity::class.java.name, opened.component!!.className)
        assertEquals(title, opened.getStringExtra("name"))
        // Back from it, unchanged: the same poster, not a new grid.
        val card = focus()
        pageControl.pause().stop().restart().start().resume()
        settle()
        assertSame(card, focus())
        hold()
        assertTrue(rows(), rows().contains("Add to a Watchlist") && rows().contains("Remove from Films Only"))
        shot("poster-hold")
        pick("Remove from Films Only"); pick("Remove from Films Only"); settle()
        assertEquals(2, names().size)
        assertFalse(names().contains(title))
        assertEquals("2 of 2", position())
        assertEquals(names()[1], where())
        // The last ones too: the empty list says so and still has the remote.
        repeat(2) { hold(); pick("Remove from Films Only"); pick("Remove from Films Only"); settle() }
        assertTrue(text(), text().contains("Nothing in This List Yet"))
        assertFalse(shown(pill("Sort")))
        assertNotNull(focus())
        shot("empty")
        hold()
        assertTrue(rows(), rows().contains("Rename") && rows().contains("Delete"))
        menu().dismiss()
        left()
        assertEquals("sub:WATCHLISTS:wl:Films Only", where())
        key(KeyEvent.KEYCODE_BACK); key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:wl:Films Only", where())
    }

    @Test fun holdOnAPillIsTheListsMenuWithoutShowOnAPage() {
        myLists()
        HomeStyle.setRowOn(home, LISTS_ON_MOVIES, "wl:Films Only", true)
        redraw()
        openFrom("wl:Films Only")
        assertFalse(text(), text().contains("On Movies"))
        up(); hold()
        assertTrue(rows(), rows().contains("Rename") && rows().contains("Delete") && !rows().contains("Show on a Page") && !rows().contains("Open"))
        shot("list-menu")
        pick("Rename")
        val field = generateSequence(listOf(menu().window!!.decorView)) { l -> l.flatMap { v -> (v as? ViewGroup)?.let { g -> (0 until g.childCount).map(g::getChildAt) }.orEmpty() }.ifEmpty { null } }
            .flatten().filterIsInstance<android.widget.EditText>().first()
        field.setText("Movie Night")
        field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
        settle()
        assertFalse("The renamed list stays open", page.isFinishing)
        assertTrue(text(), text().contains("Movie Night"))
        assertTrue(HomeStyle.rowsOn(home, LISTS_ON_MOVIES).optBoolean("wl:Movie Night"))
        key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:wl:Movie Night", where())
        assertTrue("Its card still says where it shows", words(focus()!!).contains("On Movies"))
        // The card's own menu keeps Show on a Page.
        callInstanceMethod<Any?>(view(), "hold", ClassParameter.from(View::class.java, focus()!!)); idle(300)
        assertTrue(rows(), rows().contains("Open") && rows().contains("Show on a Page…") && rows().contains("Rename"))
        menu().dismiss()
        openFrom("wl:Movie Night")
        up(); hold(); pick("Delete"); pick("Delete")
        assertTrue("A deleted list closes", page.isFinishing)
        home()
        assertNull(view().findViewWithTag("card:wl:Movie Night"))
        assertNotNull(focus())
        // Nothing to do to a Liked list from here: no empty menu.
        openFrom("liked:seasons")
        val before = ShadowDialog.getShownDialogs().size
        up(); hold()
        assertEquals(before, ShadowDialog.getShownDialogs().size)
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("lbx:letterboxd-watchlist")
        up(); hold()
        assertEquals("Letterboxd Watchlist\nSync Now\n", rows())
        // The time it was last synced, moved here from the card and the heading.
        val sync = texts(menu().window!!.decorView).single { it.text.toString() == "Sync Now" }
        assertTrue((sync.compoundDrawablesRelative[2] as EndText).value.startsWith("Updated "))
        assertFalse(text(), text().contains("Updated "))
        menuPicture("design-sync-menu")
    }

    /** The menus' titles start where their rows do, also for a film whose IMDb id is not known yet (OK is its menu). */
    @Test fun menuTitlesStartWithTheirRows() {
        myLists()
        val film = NotifyFilm("tmdb:123", "Up", now)
        assertTrue(NotifyMe.store(home, "showing:Releases:notify@p1").write(NotifyList(listOf(film), now, 0, 0, emptyMap())))
        callInstanceMethod<Any?>(home, "readNotify"); redraw()
        fun start(words: String) = (texts(menu().window!!.decorView).first { it.text.toString() == words }).let { box(it).left + it.compoundPaddingLeft + it.layout.getLineLeft(0).toInt() }
        openFrom("notify")
        ok()
        assertEquals(start("Stop Notifying"), start("Up"))
        menu().dismiss()
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("wl:Films Only")
        // A real held OK: the menu, and nothing opens when it lets go.
        shadowOf(page).clearNextStartedActivities()
        page.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
        idle(700)
        page.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        idle(300)
        assertNull(shadowOf(page).nextStartedActivity)
        assertEquals(start("Add to a Watchlist"), start("Interstellar (2014)"))
    }

    // ---------- live refresh, process death, saved state ----------

    @Test fun aListOpenOnScreenFollowsMyLists() {
        myLists()
        openFrom("wl:Films Only")
        right()
        val on = where()
        val card = focus()
        redraw(); settle()
        assertSame("Nothing changed, nothing is drawn again", card, focus())
        Settings.watchlists(home).toggle("Films Only", saved(films[9], filmId(9), "movie"))
        redraw(); settle()
        assertEquals(4, names().size)
        assertEquals("The remote stays on its title", on, where())
        assertEquals("3 of 4", position())
        // From Sort and from the open Index, the remote stays there too.
        up()
        Settings.watchlists(home).toggle("Films Only", saved(films[10], filmId(10), "movie"))
        redraw(); settle()
        assertSame(pill("Sort"), focus())
        assertEquals(5, names().size)
        left()
        Settings.watchlists(home).toggle("Films Only", saved(films[11], filmId(11), "movie"))
        redraw(); settle()
        assertEquals("sub:WATCHLISTS:wl:Films Only", where())
        assertTrue(words(focus()!!), words(focus()!!).contains("6"))
        key(KeyEvent.KEYCODE_BACK)
        assertSame(pill("Sort"), focus())
        // The daily Notify Me check answers the screen in front.
        key(KeyEvent.KEYCODE_BACK); home()
        openFrom("notify")
        val store = NotifyMe.store(home, "showing:Releases:notify@p1")
        assertTrue(store.write(store.list!!.let { it.copy(films = it.films.drop(1)) }))
        page.notifyChanged(); settle()
        assertEquals(8, names().size)
        left()
        assertEquals("tile", where())
        assertTrue(store.write(store.list!!.let { it.copy(films = it.films.drop(1)) }))
        page.notifyChanged(); settle()
        assertEquals(7, names().size)
        assertEquals("The remote stays on the tile", "tile", where())
        assertEquals("7 Titles", position())
    }

    @Test fun afterProcessDeathThePageClosesOntoItsCard() {
        myLists()
        openFrom("lbx:letterboxd-list-horror")
        left(); down(); settle() // Criterion Gaps by now
        val pageState = android.os.Bundle()
        val homeState = android.os.Bundle()
        val intent = page.intent
        pageControl.pause().saveInstanceState(pageState).stop()
        homeControl.saveInstanceState(homeState)
        pageControl.destroy(); homeControl.destroy()
        open.clear()
        OpenedListActivity.from = null
        OpenedListActivity.landing = null
        // A new process: Android makes the page on top first.
        start(intent, pageState)
        assertTrue("Without My Lists behind it the page closes", page.isFinishing)
        pageControl.destroy(); open -= pageControl
        assertEquals("card:lbx:letterboxd-list-criterion", OpenedListActivity.landing)
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("page", "Home"))
        open += c
        homeControl = c
        c.create(homeState).start().restoreInstanceState(homeState).resume().visible()
        home = c.get(); screen = home
        idle(500)
        assertNotNull("My Lists is what comes back", getField<Any?>(home, "myLists"))
        assertNull("Letterboxd is not read yet", view().findViewWithTag("card:lbx:letterboxd-list-criterion"))
        // Its lists come in from their saved answers.
        letterboxd(home)
        redraw()
        assertEquals("card:lbx:letterboxd-list-criterion", where())
    }

    @Test fun theSystemsOwnCopyOfThePageKeepsItsListSortAndFilter() {
        myLists()
        openFrom("wl:Films Only")
        left(); up(); settle() // the list above it
        assertTrue(text(), text().contains("24 Titles"))
        right(); up(); ok(); pick("A–Z"); up(); ok(); pick("Movies"); settle()
        val before = names()
        val state = android.os.Bundle()
        val intent = page.intent
        pageControl.pause().saveInstanceState(state).stop().destroy()
        open -= pageControl
        start(intent, state)
        assertFalse(page.isFinishing)
        assertEquals(before, names())
        key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:wl:Weekend Picks", where())
    }

    // ---------- saved parts, and one thing per corner ----------

    @Test fun aWatchlistWithSeasonsAndEpisodesIsOnePlainGrid() {
        myLists(parts = true)
        openFrom("wl:Films Only")
        assertEquals(5, names().size)
        val sizes = cards().map { it.width to it.height }.toSet()
        assertEquals("$sizes", 1, sizes.size)
        val all = text()
        assertTrue(all, all.contains("S1 E4") && all.contains("Season 2") && !all.contains("Seasons\n") && !all.contains("Episodes  •"))
        assertEquals("The Last of Us", where()) // the show an episode is of
        assertTrue(getField<View>(page, "infoPanel").let(::words), getField<View>(page, "infoPanel").let(::words).contains("S1 E4"))
        shot("parts")
        hold()
        assertTrue(rows(), rows().contains("The Last of Us · S1 E4") && rows().contains("Remove from Films Only"))
        menu().dismiss()
        shadowOf(page).clearNextStartedActivities()
        ok()
        val opened = shadowOf(page).nextStartedActivity
        assertEquals(1, opened.getIntExtra("savedSeason", -1))
        assertEquals(4, opened.getIntExtra("savedEpisode", -1))
    }

    private fun verdict(state: String) = JSONObject().put("s", state).put("at", now).put("y", 2026).put("o", LocalDate.now().toEpochDay() - 20)
        .put("sl", state == CinemaOnly.HIDDEN).put("b", true).put("g", true)

    /** The profile's kept verdicts read again, as when it is chosen. */
    private fun read() { CinemaOnly.load("p1", "another"); CinemaOnly.load("p1", "ml-fixture") }

    private fun corners(large: Boolean) {
        thisYear = true
        myLists(large)
        val checks = JSONObject()
        for (i in 0 until 9) checks.put(filmId(i), verdict(CinemaOnly.HIDDEN))
        Http.keep(CinemaOnly.file(CinemaOnly.owner("p1", "ml-fixture")), null, checks.toString())
        read()
        fun alone(c: MediaCardView) {
            val tag = c.findViewWithTag<View>("listTag") ?: return
            val face = getField<ViewGroup>(c, "face")
            for (i in 0 until face.childCount) for (t in texts(face.getChildAt(i))) if (t.isShown && t.text.isNotBlank()) {
                val ink = box(t).apply { val w = t.layout?.getLineWidth(0)?.toInt() ?: width(); if (t.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK == android.view.Gravity.RIGHT) left = right - w }
                assertFalse("${(c.tag as Meta).name}: '${t.text}' $ink over its tag ${box(tag)}", Rect.intersects(ink, box(tag)))
            }
        }
        openFrom("lbx:letterboxd-watchlist")
        val marked = cards().filter { it.markWord != null }
        assertTrue("In Theaters Only is on these", marked.isNotEmpty())
        assertEquals(5, cards().count { it.findViewWithTag<View>("listTag") != null })
        cards().forEach(::alone)
        shot("corners-new" + if (large) "-large" else "")
        // Checked while the page is open: the tag makes room, and takes its corner back.
        val first = cards()[0]
        val tag = first.findViewWithTag<View>("listTag")
        assertTrue(box(tag).top > box(first).centerY())
        for (k in checks.keys().asSequence().toList()) checks.put(k, verdict(CinemaOnly.OUT))
        Http.keep(CinemaOnly.file(CinemaOnly.owner("p1", "ml-fixture")), null, checks.toString())
        read()
        CinemaOnly.remark(page.window.decorView, focused = true)
        page.verdictsChanged(); idle(500)
        assertNull(first.markWord)
        assertTrue(box(tag).top < box(first).centerY())
        key(KeyEvent.KEYCODE_BACK); home()
        for (k in checks.keys().asSequence().toList()) checks.put(k, verdict(CinemaOnly.HIDDEN))
        Http.keep(CinemaOnly.file(CinemaOnly.owner("p1", "ml-fixture")), null, checks.toString())
        read()
        openFrom("notify")
        assertEquals("Every title says its own state", 9, cards().count { corner(it) != null })
        cards().forEach { assertNull(it.markWord); alone(it) }
        CinemaOnly.remark(page.window.decorView, focused = true)
        cards().forEach { assertNull(it.markWord) }
        shot("corners-notify" + if (large) "-large" else "")
    }
    private fun texts(v: View): List<android.widget.TextView> = if (v is android.widget.TextView) listOf(v) else (v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { texts(g.getChildAt(it)) } }.orEmpty()

    @Test fun oneThingPerCorner() = corners(false)
    @Test fun oneThingPerCornerAtLarge() = corners(true)

    // ---------- the UI review's findings (2026-12-21), from the reviewer's own checks ----------

    private fun onScreen(v: View = focus()!!) = box(v).let { it.top >= 0 && it.bottom <= home.resources.displayMetrics.heightPixels }
    private fun seen() = "${where()} at ${box(focus()!!)}"
    private fun lower() { assertTrue(view().findViewWithTag<View>("card:lbx:letterboxd-list-criterion").requestFocus()); idle(1500); assertTrue(seen(), onScreen()) }
    /** A film more or less at the top of [list], as an edit elsewhere or a sync brings it. */
    private fun toggle(list: String, i: Int) { Settings.watchlists(home).toggle(list, saved(films[i], filmId(i), "movie")) }

    // 1. The highlighted card stays on screen when My Lists draws itself again.
    @Test fun aChangeKeepsALowerCardOnScreen() {
        myLists()
        lower()
        toggle("Films Only", 9)
        redraw(); idle(1500)
        assertEquals("card:lbx:letterboxd-list-criterion", where())
        assertTrue(seen(), onScreen())
    }

    @Test fun aFailedLoadComingAndGoingKeepsALowerCardOnScreen() {
        myLists()
        lower()
        view().failed = true; idle(1500)
        assertTrue(seen(), onScreen())
        view().failed = false; idle(1500)
        assertTrue(seen(), onScreen())
        assertEquals("card:lbx:letterboxd-list-criterion", where())
    }

    @Test fun offlineAfterBackFromALowerListItsCardStaysOnScreen() {
        myLists()
        openFrom("lbx:letterboxd-list-criterion")
        key(KeyEvent.KEYCODE_BACK); home(); idle(1500)
        assertTrue(seen(), onScreen())
        view().failed = true; idle(1500)
        assertEquals("card:lbx:letterboxd-list-criterion", where())
        assertTrue(seen(), onScreen())
    }

    // Back leaves My Lists where it was when the card is still on screen, and brings a card that is not on screen into sight.
    private val pageAt get() = getField<ViewGroup>(view(), "scroll").scrollY
    private fun pin(vararg ids: String) { ids.forEach { HomeStyle.setRowOn(home, LISTS_ON_MY_LISTS, it, true) }; redraw(); idle(1500) }
    private fun back() { key(KeyEvent.KEYCODE_BACK); home(); idle(1500) }
    private fun barInSight() = assertTrue("Filter and Sort are in sight", onScreen(texts(view()).first { it.text.startsWith("Filter") }))

    private fun group(source: ListSource) = onScreen(view().findViewWithTag("head:$source"))

    /** OK on [id] and Back, slow, quick and again: the same card, the page not moved by a pixel. */
    private fun thereAndBack(id: String, heading: ListSource) {
        assertTrue(view().findViewWithTag<View>("card:$id").requestFocus()); idle(1500)
        val at = pageAt; val place = box(focus()!!)
        assertTrue("$id: its heading at first", group(heading))
        for (wait in listOf(1500L, 0L, 1500L)) {
            openFrom(id); key(KeyEvent.KEYCODE_BACK); home(); idle(wait)
            assertEquals("card:$id", where())
            idle(1500)
            assertEquals("$id: the page did not move", at, pageAt)
            assertEquals("$id: nor the card", place, box(focus()!!))
            assertTrue("$id: its heading after Back", group(heading))
        }
    }

    private fun backStaysPut(large: Boolean) {
        myLists(large)
        Settings.watchlists(home).create("Empty One", null)
        redraw()
        thereAndBack("wl:Films Only", ListSource.WATCHLISTS) // the Google TV's case: the page stands at the group's heading
        assertTrue("$pageAt", pageAt > 0)
        thereAndBack("wl:Empty One", ListSource.WATCHLISTS)
        thereAndBack("liked:seasons", ListSource.LIKED)
        thereAndBack("lbx:letterboxd-list-criterion", ListSource.LETTERBOXD) // the lowest row
        assertTrue(up().let { where() } != "card:lbx:letterboxd-list-criterion")
        pin("lbx:letterboxd-list-horror", "wl:Films Only") // Main's case: the page's first row, under Filter and Sort
        for (id in listOf("lbx:letterboxd-list-horror", "wl:Films Only")) {
            getField<ViewGroup>(view(), "scroll").scrollTo(0, 0)
            assertTrue(view().findViewWithTag<View>("card:lbx:letterboxd-list-horror").requestFocus()); idle(1500)
            thereAndBack(id, ListSource.PINNED)
            assertEquals(0, pageAt)
            barInSight()
        }
    }
    @Test fun backLeavesThePageWhereItWas() = backStaysPut(false)
    @Test fun backLeavesThePageWhereItWasAtLarge() = backStaysPut(true)

    @Test fun backAfterNotifyMeRedrewThePageLeavesItWhereItWas() {
        myLists()
        pin("lbx:letterboxd-list-horror")
        openFrom("lbx:letterboxd-list-horror")
        toggle("Films Only", 9)
        redraw() // what a check's answer does to the page behind the list
        view().update(getField<List<ListGroup>>(view(), "groups"), force = true); idle(400)
        back()
        assertEquals("card:lbx:letterboxd-list-horror", where())
        assertEquals(0, pageAt)
        barInSight()
    }

    private fun backBringsItIntoSight(large: Boolean) {
        myLists(large)
        pin("wl:Films Only")
        val low = "lbx:letterboxd-list-criterion"
        openFrom("wl:Films Only")
        getField<ViewGroup>(view(), "scroll").scrollTo(0, 0)
        assertFalse("off screen at first", onScreen(view().findViewWithTag("card:$low")))
        callInstanceMethod<Any?>(page, "open", ClassParameter.from(ListEntry::class.java, view().entry(low))); settle() // the Index switched the list
        back()
        assertEquals("card:$low", where())
        assertTrue(seen(), onScreen() && group(ListSource.LETTERBOXD))
        // Its own row already had the remote, but the page behind it was drawn again from the top.
        openFrom(low)
        redraw(); view().update(getField<List<ListGroup>>(view(), "groups"), force = true); idle(400)
        getField<ViewGroup>(view(), "scroll").scrollTo(0, 0)
        assertFalse(onScreen(view().findViewWithTag("card:$low")))
        back()
        assertEquals("card:$low", where())
        assertTrue(seen(), onScreen() && group(ListSource.LETTERBOXD))
    }
    @Test fun backBringsACardThatIsOffScreenIntoSight() = backBringsItIntoSight(false)
    @Test fun backBringsACardThatIsOffScreenIntoSightAtLarge() = backBringsItIntoSight(true)

    @Test fun aChangeWithTheIndexOpenKeepsItsRowAndThePageBehindInPlace() {
        myLists()
        lower()
        val card = view().findViewWithTag<View>("card:lbx:letterboxd-list-criterion")
        repeat(3) { left() }
        assertEquals("src:LETTERBOXD", where())
        ok(); repeat(3) { down() }
        assertEquals("sub:LETTERBOXD:lbx:letterboxd-list-criterion", where())
        idle(1500)
        assertTrue(onScreen(card) && onScreen())
        toggle("Films Only", 9)
        redraw(); idle(1500)
        assertTrue(where(), where().endsWith("letterboxd-list-criterion"))
        assertTrue(seen(), onScreen())
        assertTrue(onScreen(view().findViewWithTag("card:lbx:letterboxd-list-criterion")))
    }

    // 2. A Notify Me check goes on from My Lists into a list and back; leaving both still ends it.
    private fun active(): Any? = getField(NotifyChecks, "active")

    /** Two waiting films due now, and one add-on that only [ServerSocket] answers. */
    private fun dueFilms(sources: ServerSocket): NotifyStore {
        app.getSharedPreferences("settings", 0).edit().putBoolean("episodeAlerts@p1", false).commit()
        setStaticField(Device::class.java, "known", Device(true, true, false, false, 1080))
        val addon = Addon(JSONObject().put("transportUrl", "https://fixture.invalid/manifest.json").put("manifest", JSONObject().put("id", "fixture${sources.localPort}")
            .put("name", "Torrentio").put("resources", JSONArray().put("stream")).put("types", JSONArray().put("movie"))))
        setField(addon, "base", "http://127.0.0.1:${sources.localPort}")
        getField<MutableMap<String, List<Addon>>>(Stremio, "addonsCache")["ml-fixture"] = listOf(addon)
        val store = NotifyMe.store(home, "showing:Releases:notify@p1")
        val today = LocalDate.now().toEpochDay()
        val due = listOf(4, 5).map { i -> NotifyFilm(filmId(i), films[i].name, now + i, films[i].out, "/${films[i].file}.jpg", null, today, 0L, 0L, 0L, false, false, null, null) }
        assertTrue(store.write(NotifyList(due, 0, 0, 0, emptyMap())))
        callInstanceMethod<Any?>(home, "readNotify"); redraw()
        return store
    }

    /** The next request the check makes, held open; null when none comes. */
    private fun asked(sources: ServerSocket, tries: Int = 150): Pair<java.net.Socket, String>? {
        sources.soTimeout = 20
        repeat(tries) {
            idle(40)
            try {
                val c = sources.accept()
                c.soTimeout = 3000
                val r = c.getInputStream().bufferedReader()
                val path = r.readLine().split(" ")[1]
                while (r.readLine()?.isNotEmpty() == true) Unit
                return c to path
            } catch (_: java.net.SocketTimeoutException) {}
        }
        return null
    }

    private fun answer(c: java.net.Socket) {
        val streams = JSONArray()
        for (g in listOf("FLUX", "BYNDR")) streams.put(JSONObject().put("url", "https://media.invalid/play").put("name", "4K WEB-DL")
            .put("description", "Film.2026.2160p.WEB-DL-$g").put("behaviorHints", JSONObject().put("videoSize", 40_000_000_000L)))
        val body = JSONObject().put("streams", streams).toString()
        c.use { it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray()) }
    }

    private fun checked() { for (i in 0 until 200) { if (active() == null) return; Thread.sleep(10); idle(10) } }

    @Test fun aNotifyCheckGoesOnInAnOpenedList() = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { sources ->
        myLists()
        val store = dueFilms(sources)
        NotifyChecks.start(home)
        val first = asked(sources)!!
        assertEquals("/stream/movie/${filmId(4)}.json", first.second)
        openFrom("wl:Films Only")
        assertNotNull("Opening a list leaves the check running", active())
        answer(first.first)
        val second = asked(sources)
        assertEquals("/stream/movie/${filmId(5)}.json", second?.second)
        // And on again behind Back.
        key(KeyEvent.KEYCODE_BACK); home()
        assertNotNull("Back leaves it running too", active())
        answer(second!!.first)
        checked()
        assertEquals(listOf(true, true), store.list!!.films.map { it.ready })
        assertNull("Nothing is asked twice", asked(sources, 10))
    }

    @Test fun aNotifyCheckAnswersTheListOnScreen() = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { sources ->
        myLists()
        val store = dueFilms(sources)
        NotifyChecks.start(home)
        val first = asked(sources)!!
        openFrom("notify")
        assertFalse(names().toString(), text().contains("2 Ready"))
        answer(first.first)
        answer(asked(sources)!!.first)
        checked(); idle(500)
        assertEquals(2, store.list!!.films.count { it.ready })
        assertTrue(text(), text().contains("2 Ready"))
        assertTrue("The banner is over the list: ${text()}", text().contains("READY NOW"))
    }

    /** The new-episode half: a show being watched has an episode out today; the check is under way when the list opens. */
    @Test fun aNewEpisodeCheckGoesOnInAnOpenedList() {
        myLists()
        val today = LocalDate.now()
        val state = JSONObject().put("video_id", "tt2:3:3").put("timeOffset", 2000).put("lastWatched", java.time.Instant.now().minusSeconds(86_400).toString())
        val show = JSONObject().put("_id", "tt2").put("type", "series").put("state", state)
        val aired = JSONObject().put("season_number", 3).put("episode_number", 4).put("name", "Today").put("air_date", "$today")
        Http.keep(Tmdb.findUrl("tt2"), null, """{"tv_results":[{"id":2}]}""")
        Http.keep(Tmdb.exploreUrl("tv/2", mapOf("append_to_response" to "external_ids")), null,
            JSONObject().put("id", 2).put("name", "Series").put("adult", false).put("last_episode_to_air", aired).toString())
        Http.keep(Tmdb.seasonUrl(2, 3), null, JSONObject().put("season_number", 3).put("episodes", JSONArray().put(aired)).toString())
        app.getSharedPreferences("settings", 0).edit().putBoolean("episodeAlerts@p1", true).remove("showing:Releases:notify:batch@p1").commit()
        // No add-on: the alert goes by the air date.
        getField<MutableMap<String, List<Addon>>>(Stremio, "addonsCache")["ml-fixture"] = emptyList()
        val go = java.util.concurrent.CountDownLatch(1)
        NotifyChecks.startEpisodes(home, Profiles.active(home)!!, object : AbstractList<JSONObject>() {
            override val size = 1
            override fun get(index: Int) = show.also { go.await() }
        })
        val job = getField<kotlinx.coroutines.Job>(NotifyChecks, "episodes")
        assertTrue(job.isActive)
        openFrom("notify")
        go.countDown()
        for (i in 0 until 200) { if (!job.isActive) break; Thread.sleep(10); idle(10) }
        assertFalse("The check was not stopped", job.isCancelled)
        assertEquals(listOf(4), NotifyMe.store(page, "showing:Releases:notify@p1").list!!.episodes.map { it.episode.number })
        idle(300)
        assertTrue(names().toString(), names().contains("Series"))
        assertTrue(text(), text().contains("NEW EPISODE"))
    }

    @Test fun leavingAnOpenedListForAnotherPageEndsTheNotifyCheck() = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { sources ->
        myLists()
        dueFilms(sources)
        NotifyChecks.start(home)
        val first = asked(sources)!!
        openFrom("wl:Films Only")
        assertNotNull(active())
        pageControl.pause() // a title's page, the player, or the TV's own Home
        assertNull(active())
        // The check hangs up from another thread. Closing before it has is a dropped connection, and Java asks those again.
        assertEquals(-1, try { first.first.getInputStream().read() } catch (_: java.net.SocketException) { -1 })
        first.first.close()
        assertNull(asked(sources, 60))
    }

    // 3. Titles in memory are there at once, whatever the network threads are doing.
    @Test fun aListInMemoryOpensSortsAndSwitchesWhileTheNetworkIsBusy() {
        myLists()
        val hold = java.util.concurrent.CountDownLatch(1)
        repeat(6) { Screen.pool.execute { hold.await() } }
        try {
            openFrom("wl:Films Only")
            assertEquals(3, names().size)
            assertEquals(films[2].name, where())
            up(); ok(); pick("A–Z")
            assertEquals(listOf("Arrival", "Dune: Part Two", "Interstellar"), names())
            left(); up(); idle(400) // the list above, from the Index
            assertEquals(24, names().size)
        } finally { hold.countDown() }
        settle()
    }

    // 4. A change keeps the remote's title, wherever the remote is and however soon the next one comes.
    @Test fun twoQuickChangesKeepTheRemoteOnItsTitle() {
        myLists()
        openFrom("wl:Weekend Picks")
        repeat(4) { right() }
        val on = where()
        toggle("Weekend Picks", 0); callInstanceMethod<Any?>(home, "redrawLibrary")
        toggle("Weekend Picks", 13); callInstanceMethod<Any?>(home, "redrawLibrary")
        settle()
        assertEquals(on, where())
        assertEquals("7 of 26", position())
    }

    @Test fun aChangeWhileOnSortFilterOrTheIndexKeepsThePlace() {
        myLists()
        openFrom("wl:Weekend Picks")
        repeat(4) { right() }
        val on = where()
        up()
        for ((n, at) in listOf("Sort", "Filter").withIndex()) {
            if (n == 1) up()
            assertSame(pill(at), focus())
            toggle("Weekend Picks", if (n == 0) 0 else 13); redraw(); settle()
            assertSame("The remote stays on $at", pill(at), focus())
            assertEquals("${6 + n} of ${25 + n}", position())
        }
        down(); down()
        assertEquals(on, where())
        // In the open Index, from the last row: the posters stay where they were and Right goes back to the title.
        repeat(2) { down() }
        while ((focus()!!.parent as ViewGroup).indexOfChild(focus()) > 0) left()
        val low = where()
        val scrolled = callInstanceMethod<View>(page, "getResultsScroll").scrollY
        assertTrue(scrolled > 0)
        left()
        assertEquals("sub:WATCHLISTS:wl:Weekend Picks", where())
        toggle("Weekend Picks", 14); redraw(); settle()
        assertEquals("sub:WATCHLISTS:wl:Weekend Picks", where())
        assertEquals(scrolled, callInstanceMethod<View>(page, "getResultsScroll").scrollY)
        assertTrue("Its picture is loaded", getField(cards().first { (it.tag as Meta).name == low }, "wanted"))
        right()
        assertEquals(low, where())
    }

    @Test fun aSortOrFilterJustPickedStillStartsAtTheTop() {
        myLists()
        openFrom("wl:Weekend Picks")
        repeat(4) { right() }
        up(); ok(); pick("A–Z"); settle()
        assertEquals("1 of 24", position())
        down()
        assertEquals(names().first(), where())
        // A change now keeps that first title, not the one before the sort.
        toggle("Weekend Picks", 0); redraw(); settle()
        assertEquals("Arcane", where())
    }

    @Test fun afterTheCalendarFromTheIndexBackLandsOnTheListsCard() {
        myLists()
        openFrom("wl:Films Only")
        callInstanceMethod<Any?>(home, "openCalendar") // what the Index's Coming This Week row runs
        key(KeyEvent.KEYCODE_BACK); home()
        assertEquals("card:wl:Films Only", where())
    }

    @Test fun backFromTheCalendarTabIsStillOnThePagesName() {
        myLists()
        openFrom("wl:Films Only")
        key(KeyEvent.KEYCODE_BACK); home()
        callInstanceMethod<Any?>(home, "openCalendar")
        homeControl.pause().stop().restart().start().resume()
        idle(500)
        assertTrue(where(), getField<ViewGroup>(home, "header").hasFocus())
    }
}
