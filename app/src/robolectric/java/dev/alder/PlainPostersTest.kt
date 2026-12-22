package dev.alder

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.media.tv.TvContract
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import org.robolectric.util.ReflectionHelpers.setField
import java.io.File

/**
 * Owner (2026-12-21): posters with ratings printed on them are never shown, on any screen. One test per screen that draws a
 * title's poster. Made-up titles and addresses; the rated ones are asked of a local server ([RatedServer]), which counts them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlainPostersTest {
    private val app = RuntimeEnvironment.getApplication()
    private val open = mutableListOf<ActivityController<*>>()
    private lateinit var server: RatedServer
    private var api = ""

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Dana").put("color", Profiles.COLORS[0]).put("authKey", "pp-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "pp-fixture").commit()
        Http.saved = File(app.cacheDir, "pp_http")
        api = Stremio.API
        Stremio.API = "http://127.0.0.1:9/api/" // nothing answers
        getField<MutableMap<String, List<Addon>>>(Stremio, "addonsCache")["pp-fixture"] = emptyList()
        server = RatedServer()
    }

    @After fun close() {
        open.forEach { runCatching { it.pause().stop().destroy() } }
        Stremio.API = api
        server.close()
        Images.trim()
    }

    private fun film(id: String, name: String, poster: String?, background: String? = null) = Meta(JSONObject().put("id", id)
        .put("type", "movie").put("name", name).putOpt("poster", poster).putOpt("background", background).put("releaseInfo", "2025"))

    // An IMDb title, a title with no IMDb id (so no plain poster), an ordinary poster and Letterboxd's own.
    private val films get() = listOf(film("tt0000002", "Rated Film", RATED), film("kitsu:7", "Rated Anime", RATED_OTHER),
        film("tt0000003", "Ordinary Film", ORDINARY), film("tt0000004", "Letterboxd Film", LETTERBOXD))
    private val expected = listOf(PLAIN, null, ORDINARY, LETTERBOXD)

    private fun idle(ms: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    private fun <T : android.app.Activity> start(type: Class<T>, intent: Intent? = null): T {
        val c = if (intent == null) Robolectric.buildActivity(type) else Robolectric.buildActivity(type, intent)
        open += c.setup()
        idle(600)
        return c.get()
    }

    private fun home(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).get().also {
        setField(it, "profile", Profile("p1", "Dana", 0, "pp-fixture", null))
        setField(it, "header", android.widget.FrameLayout(it)) // the top bar, which row() asks about focus
    }

    private fun homeItem(home: MainActivity, m: Meta): Any = callInstanceMethod(home, "metaItem", ClassParameter.from(Meta::class.java, m),
        ClassParameter.from(Set::class.java, emptySet<String>()), ClassParameter.from(Boolean::class.javaPrimitiveType, false))

    private fun homeRow(home: MainActivity, items: List<Any>): List<MediaCardView> {
        val row: Any = callInstanceMethod(home, "row", ClassParameter.from(String::class.java, "Popular Movies"),
            ClassParameter.from(List::class.java, items), ClassParameter.from(Function1::class.java, null),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(String::class.java, null),
            ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null))
        getField<android.os.Handler>(home, "main").removeCallbacksAndMessages(null) // a live page's follow-up work
        return ArrayList(callInstanceMethod<List<MediaCardView>>(row, "getCards"))
    }

    private fun words(v: View): List<String> = when (v) {
        is TextView -> if (v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> (0 until v.childCount).flatMap { words(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun assertPosters(cards: List<MediaCardView>) {
        assertEquals(expected, cards.map { it.posterUrl })
        for (c in cards) for (behind in listOf(c.posterFallback, c.posterBackup))
            assertFalse("${c.titleName} keeps a rated picture behind: $behind", behind == RATED || behind == RATED_OTHER)
    }

    /** No poster and no art: the card says its title, as any such card does. */
    private fun assertInWords(card: MediaCardView) {
        card.load(null)
        idle()
        assertEquals(1f, getField<View>(card, "face").alpha, 0f)
        assert(words(card).any { it.startsWith(card.titleName) }) { "${card.titleName} is an empty box: ${words(card)}" }
    }

    @Test fun searchResults() {
        val search = start(SearchActivity::class.java)
        val films = films
        callInstanceMethod<Any>(search, "render", ClassParameter.from(Map::class.java, linkedMapOf("Movies" to films)),
            ClassParameter.from(String::class.java, "fix"), ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        idle()
        val cards = getField<List<MediaCardView>>(search, "cards").toList()
        assertPosters(cards)
        assertInWords(cards[1])
        // What's handed on keeps the address as listed.
        cards[0].performClick()
        assertEquals(RATED, shadowOf(search).nextStartedActivity.getStringExtra("poster"))
        assertEquals(RATED, films[0].poster)
        server.assertNotAsked()
    }

    /** Search's grid, Discover, a filmography, opened lists and AI Search all make their cards here. */
    @Test fun posterGrids() {
        val search = start(SearchActivity::class.java)
        callInstanceMethod<Any>(search, "invalidateCatalogue")
        val results = getField<LinearLayout>(search, "results")
        results.removeAllViews()
        val grid = search.PosterGrid()
        val cards = films.map { grid.add(it, results.childCount, 0, null) }
        cards.forEach { it.load(null) }
        idle()
        assertPosters(cards)
        assertInWords(cards[1])
        server.assertNotAsked()
    }

    @Test fun homeMoviesShowsAndServicesRows() {
        val home = home()
        val items = films.map { homeItem(home, it) }
        val cards = homeRow(home, items)
        assertPosters(cards)
        assertInWords(cards[1])
        // What's saved from a card (Like, a watchlist, the title page) is still the listed address.
        assertEquals(listOf(RATED, RATED_OTHER, ORDINARY, LETTERBOXD), items.map { callInstanceMethod<String>(it, "getSavedPoster") })
        // The card whose rated poster was left off asked for no details: no new lookup as the row scrolls.
        assertEquals(false, getField(items[1], "filled"))
        server.assertNotAsked()
    }

    @Test fun homeListCoversAndWatchlistCovers() {
        val home = home()
        val cover = homeRow(home, listOf(homeItem(home, film("tt0000009", "Cover", ORDINARY))))[0]
        cover.showWatchlist(null, "4 Titles", films, null)
        val urls = getField<List<Any>>(cover, "watchlistPictures").map { getField<String>(it, "url") }
        assertEquals(listOf(PLAIN, ORDINARY, LETTERBOXD), urls)
        val saved = listOf("tt0000002" to RATED, "kitsu:7" to RATED_OTHER, "tt0000004" to LETTERBOXD)
            .map { (id, p) -> WatchTitle(id, "movie", id, p, null, null) }
        cover.showWatchlist(Watchlist("Fixture", saved), "3 Titles", null, null)
        val pictures = getField<List<Any>>(cover, "watchlistPictures")
        assertEquals(listOf(PLAIN, LETTERBOXD), pictures.map { getField<String>(it, "url") })
        assertEquals(listOf(null, null), pictures.map { getField<String?>(it, "fallback") })
        assertEquals(listOf(RATED, RATED_OTHER, LETTERBOXD), saved.map { it.poster })
    }

    @Test fun watchlistPageAndItsSavedSeasonPicture() {
        val asked = WatchTitle("tt0000002", "movie", "Rated Film", RATED, null, null)
        val anime = WatchTitle("kitsu:7", "movie", "Rated Anime", RATED_OTHER, null, null)
        val store = Settings.watchlists(app)
        store.create("Fixture", asked)
        store.toggle("Fixture", anime)
        val page = start(LetterboxdListActivity::class.java,
            Intent(app, LetterboxdListActivity::class.java).putExtra(LetterboxdListActivity.WATCHLIST, "Fixture"))
        var cards: List<MediaCardView> = emptyList()
        for (i in 0 until 100) {
            Thread.sleep(20); idle(50)
            cards = getField(page, "catalogueCards")
            if (cards.size >= 2) break
        }
        val by = cards.associateBy { (it.tag as Meta).id }
        assertEquals(PLAIN, by.getValue("tt0000002").posterUrl)
        assertNull(by.getValue("kitsu:7").posterUrl)
        assert(by.values.none { it.posterFallback == RATED || it.posterFallback == RATED_OTHER })
        assertEquals(setOf(RATED, RATED_OTHER), store.all()[0].items.map { it.poster }.toSet())
        // A saved season has no backdrop: the list page's picture and wash use its poster, and its card falls back to the show's.
        val part = SavedPart("tt0000002", 1, showPoster = RATED)
        val season = Meta(JSONObject().put("id", part.id).put("type", "series").put("name", "Season").put("poster", RATED))
        season.savedPart = WatchTitle(part.id, "series", "Season", RATED, null, part = part)
        callInstanceMethod<Any>(page, "listArt", ClassParameter.from(Meta::class.java, season),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        assertEquals(PLAIN, getField<MediaCardView>(page, "picture").posterUrl)
        val card = MediaCardView(page, "Season", null, null, widthPx = 100, heightPx = 150, home = true)
        card.showPart(part)
        assertEquals(PLAIN, card.posterFallback)
        assertEquals(RATED, part.showPoster)
        server.assertNotAsked()
    }

    @Test fun titlePageMoreLikeThisAndFilmography() {
        val page = start(DetailsActivity::class.java, Intent(app, DetailsActivity::class.java)
            .putExtra("id", "tt0000009").putExtra("type", "movie").putExtra("name", "Page"))
        val content = LinearLayout(page)
        callInstanceMethod<Any>(page, "addPosterRail", ClassParameter.from(LinearLayout::class.java, content),
            ClassParameter.from(List::class.java, films), ClassParameter.from(TextView::class.java, TextView(page)))
        val cards = mutableListOf<MediaCardView>()
        fun find(v: View) { if (v is MediaCardView) cards += v else if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i)) }
        find(content)
        assertPosters(cards)
        assertInWords(cards[1])
        cards[0].performClick()
        assertEquals(RATED, shadowOf(page).nextStartedActivity.getStringExtra("poster"))
        server.assertNotAsked()
    }

    private fun artOf(view: View, out: MutableList<String> = mutableListOf()): List<String> {
        (view as? ImageView)?.tag?.let { if (it is String && "://" in it) out += it }
        if (view is ViewGroup) for (i in 0 until view.childCount) artOf(view.getChildAt(i), out)
        return out
    }

    /** With no backdrop, the title page, Sources and the player's loading screen use the poster behind the page. */
    @Test fun backdropsMadeFromAPoster() {
        fun intent(type: Class<*>, id: String, poster: String) = Intent(app, type).putExtra("id", id).putExtra("type", "movie")
            .putExtra("name", "Page").putExtra("videoId", id).putExtra("poster", poster)
        for ((id, poster, want) in listOf(Triple("tt0000002", RATED, PLAIN), Triple("kitsu:7", RATED_OTHER, null),
            Triple("tt0000003", ORDINARY, ORDINARY))) {
            val page = start(DetailsActivity::class.java, intent(DetailsActivity::class.java, id, poster))
            assertEquals("title page $id", want, getField<ImageView>(page, "heroArt").tag)
            val sources = start(StreamsActivity::class.java, intent(StreamsActivity::class.java, id, poster))
            assertEquals("Sources $id", listOfNotNull(want), artOf(sources.window.decorView))
            val player = Robolectric.buildActivity(PlayerActivity::class.java, intent(PlayerActivity::class.java, id, poster)).get()
            val art = callInstanceMethod<Pair<ImageView, Any>>(player, "buildBackdrop").first
            assertEquals("player $id", want, art.tag)
        }
        idle()
        server.assertNotAsked()
    }

    @Test fun tvHomeScreenRow() {
        val rows = mutableListOf<ContentValues>()
        ShadowContentResolver.registerProviderInternal(TvContract.AUTHORITY, object : ContentProvider() {
            override fun onCreate() = true
            override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
            override fun getType(u: Uri): String? = null
            override fun insert(u: Uri, v: ContentValues?): Uri { rows += v!!; return Uri.withAppendedPath(u, rows.size.toString()) }
            override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
            override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
        })
        val entries = listOf("tt0000002" to RATED, "kitsu:7" to RATED_OTHER).map { (id, p) -> Library.newItem(id, "movie", id, p) }
        val sync = WatchNext::class.java.declaredMethods.first { it.name.startsWith("sync-") && it.parameterCount == 4 }
        sync.invoke(WatchNext, app, "pp-fixture", entries, false)
        assertEquals(2, rows.size)
        val art = rows.map { it.getAsString(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI) }
        assert(art[0].startsWith("https://images.metahub.space/background/")) { art[0] }
        assertNull(art[1])
        val handed = rows.map { Intent.parseUri(it.getAsString(TvContract.WatchNextPrograms.COLUMN_INTENT_URI), Intent.URI_INTENT_SCHEME).getStringExtra("poster") }
        assertEquals(listOf(RATED, RATED_OTHER), handed)
        assertEquals(RATED_OTHER, entries[1].getString("poster"))
    }

    @Test fun watchPartyNextMoviePicker() {
        val c = Robolectric.buildActivity(MovieFinishedActivity::class.java).create()
        open += c
        val page = c.get()
        if (getField<Any?>(page, "rail") == null) callInstanceMethod<Any>(page, "pickerPage") // no room is running
        callInstanceMethod<Any>(page, "posters", ClassParameter.from(List::class.java, films))
        idle()
        val cards = getField<HorizontalCardRail>(page, "rail").cards
        assertPosters(cards)
        assertInWords(cards[1])
        server.assertNotAsked()
    }

    /** Whatever asks for a rated picture, the loader gives what a missing one gives: the next picture, and no request. */
    @Test fun theLoaderItself() {
        val view = ImageView(app)
        var failed = 0
        Images.load(RATED, view, 101, failed = { failed++ })
        Images.prefetch(RATED_OTHER, 101)
        Images.fetch(RATED_OTHER, 102) {}
        for (i in 0 until 100) {
            Thread.sleep(20); idle(20)
            if (failed > 0 || view.drawable != null) break
        }
        Thread.sleep(200)
        server.assertNotAsked()
        assertNull(view.drawable)
        assertEquals(1, failed)
        assertFalse(Images.cached(RATED, 101))
    }

    /** Notification rows and the pop-up draw TMDB's saved path or MetaHub's: a rated address never reached them. */
    @Test fun notificationRowsAndPopUp() {
        val saved = NotifyFilm.from(WatchTitle("tt0000002", "movie", "Rated Film", RATED, null, null), 0)
        assertNotNull(saved)
        assertEquals(PLAIN, saved!!.cardPoster)
        assertNull(NotifyFilm.from(WatchTitle("tmdb:7", "movie", "Other", RATED_OTHER, null, null), 0)!!.cardPoster)
    }

    companion object {
        const val RATED = "http://bingecat.com/made-up/tt0000002.png"
        const val RATED_OTHER = "http://bingecat.com/made-up/anime7.png"
        const val PLAIN = "https://images.metahub.space/poster/small/tt0000002/img"
        const val ORDINARY = "https://art.example.org/tt0000003.jpg"
        const val LETTERBOXD = "https://a.ltrbxd.com/resized/film-poster/3/tt0000004-0-230-0-345-crop.jpg"
    }
}

/** A local web server standing in for every plain-http address (the made-up rated posters), through the JVM's proxy setting. */
internal class RatedServer(private val answer: (String) -> Bitmap? = { null }) : AutoCloseable {
    val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val socket = java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))
    private val before = listOf("http.proxyHost", "http.proxyPort", "http.nonProxyHosts").associateWith { System.getProperty(it) }

    init {
        System.setProperty("http.proxyHost", "127.0.0.1")
        System.setProperty("http.proxyPort", socket.localPort.toString())
        System.setProperty("http.nonProxyHosts", "localhost|127.*")
        Thread {
            while (!socket.isClosed) runCatching {
                socket.accept().use { s ->
                    val lines = s.getInputStream().bufferedReader()
                    val address = lines.readLine()?.split(' ')?.getOrNull(1) ?: return@use
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    asked += address
                    val body = answer(address)?.let { b -> java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
                    val head = if (body == null) "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                        else "HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    s.getOutputStream().apply { write(head.toByteArray()); body?.let(::write); flush() }
                }
            }
        }.apply { isDaemon = true }.start()
    }

    fun assertNotAsked() {
        Thread.sleep(150) // the loader's threads
        val rated = synchronized(asked) { asked.filter { "bingecat.com" in it } }
        assertEquals("rated posters asked for", emptyList<String>(), rated)
    }

    override fun close() {
        socket.close()
        before.forEach { (k, v) -> if (v == null) System.clearProperty(k) else System.setProperty(k, v) }
    }
}
