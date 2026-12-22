package dev.alder

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers.getField
import java.io.File
import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * A server on this TV that refuses the connection is Stremio's not running (Local Files after a reinstall): the player and
 * Sources say so, and never ask to check the internet. Everything else reads as before. Offline: a loopback fixture and a
 * loopback port nothing listens on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalServerDownTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val says = "Stremio isn’t running on this TV. Open it, then come back."
    private val server = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${server.localPort}"
    private val closed = "http://127.0.0.1:${ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }}"
    private var local = "$closed/local-addon/manifest.json"
    private var api = ""

    private fun addon(id: String, name: String, url: String) = JSONObject().put("transportUrl", url)
        .put("manifest", JSONObject().put("id", id).put("name", name).put("version", "1.0.0")
            .put("resources", JSONArray().put("stream")).put("types", JSONArray().put("movie")).put("catalogs", JSONArray()))

    private fun answer(path: String): Pair<Int, String> = when {
        path.startsWith("/api/addonCollectionGet") -> 200 to JSONObject().put("result", JSONObject().put("addons", JSONArray()
            .put(addon("community.sample", "Sample Add-on", "$base/sample/manifest.json"))
            .put(addon("org.stremio.local", "Local Files", local).put("flags", JSONObject().put("official", true))))).toString()
        path.startsWith("/sample/stream/") -> 200 to JSONObject().put("streams", JSONArray()
            .put(JSONObject().put("name", "1080p").put("description", "Sample film 1080p WEB").put("url", "$base/a.mp4"))
            .put(JSONObject().put("name", "720p").put("description", "Sample film 720p WEB").put("url", "$base/b.mp4"))).toString()
        path.startsWith("/broken/") -> 500 to "{}"
        else -> 404 to "{}"
    }

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        android.app.Instrumentation().setInTouchMode(false)
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                val socket = server.accept()
                thread(isDaemon = true) {
                    runCatching {
                        socket.use { s ->
                            val input = s.getInputStream().bufferedReader()
                            val path = input.readLine().split(' ')[1]
                            var length = 0
                            while (true) {
                                val line = input.readLine() ?: break
                                if (line.isEmpty()) break
                                if (line.startsWith("Content-Length:", true)) length = line.substringAfter(':').trim().toInt()
                            }
                            repeat(length) { input.read() }
                            val (code, body) = answer(path)
                            val bytes = body.toByteArray()
                            s.getOutputStream().apply {
                                write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                                write(bytes)
                                flush()
                            }
                        }
                    }
                }
            }
        }
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Sample").put("color", Profiles.COLORS[0]).put("authKey", "local-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "local-fixture").commit()
        app.getSharedPreferences("settings", 0).edit().putString("appLanguage", "en-US").commit()
        Http.saved = File(app.cacheDir, "local_server_http")
        Http.forget()
        (getField<Any>(Stremio, "addonsCache") as MutableMap<*, *>).clear()
        api = Stremio.API
        Stremio.API = "$base/api/"
        STREMIO_PORTS = setOf(java.net.URL(closed).port, server.localPort)
    }

    @After fun close() {
        Stremio.API = api
        STREMIO_PORTS = setOf(11470, 12470)
        server.close()
    }

    private fun words(v: View): String = if (v.visibility != View.VISIBLE) "" else when (v) {
        is TextView -> v.text.toString() + " | "
        is ViewGroup -> (0 until v.childCount).joinToString("") { words(v.getChildAt(it)) }
        else -> ""
    }

    private fun await(screen: android.app.Activity, done: (String) -> Boolean): String {
        var shown = ""
        repeat(600) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            Thread.sleep(20)
            shown = words(screen.window.decorView)
            if (done(shown)) return shown
        }
        throw AssertionError("on screen: $shown")
    }

    private fun picture(screen: android.app.Activity, name: String) {
        val dir = System.getProperty("voiceFrames") ?: return
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        val view = screen.window.decorView
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(image))
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun sources(): Pair<android.app.Activity, String> {
        val screen = Robolectric.buildActivity(StreamsActivity::class.java, Intent(app, StreamsActivity::class.java)
            .putExtra("id", "tt0000001").putExtra("videoId", "tt0000001").putExtra("type", "movie").putExtra("name", "Sample Film")
            .putExtra("pick", true)).setup().get()
        return screen to await(screen) { "Local Files:" in it }
    }

    @Test fun sourcesSayStremioIsNotRunning() {
        val (screen, shown) = sources()
        assertTrue(shown, "Local Files: ${says.dropLast(1)}" in shown)
        assertTrue(shown, "couldn’t connect" !in shown)
        picture(screen, "local-server-sources")
    }

    @Test fun aLocalServerThatAnswersWithAnErrorReadsAsBefore() {
        local = "$base/broken/manifest.json"
        val shown = sources().second
        assertTrue(shown, "Local Files: service unavailable" in shown)
    }

    private fun refused(url: String): HttpDataSource.HttpDataSourceException = try {
        DefaultHttpDataSource.Factory().createDataSource().open(DataSpec(Uri.parse(url)))
        throw AssertionError("something listens on $url")
    } catch (e: HttpDataSource.HttpDataSourceException) { e }

    private fun advice(error: HttpDataSource.HttpDataSourceException) =
        app.getString(playbackFailure(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, error).playbackAdvice)

    @Test fun aRefusedLinkOnThisTvDoesNotBlameTheInternet() {
        assertEquals(says, advice(refused("$closed/film.mp4")))
        assertEquals(says, advice(refused(closed.replace("127.0.0.1", "localhost") + "/My Film (2001).mp4")))
    }

    @Test fun everyOtherFailureReadsAsBefore() {
        val internet = "Check your connection and try again."
        fun failed(url: String, cause: java.io.IOException) = HttpDataSource.HttpDataSourceException(cause, DataSpec(Uri.parse(url)),
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        assertEquals(internet, advice(failed("http://example.invalid/film.mp4", ConnectException("refused"))))
        assertEquals(internet, advice(failed("http://192.168.1.20:11470/film.mp4", ConnectException("refused"))))
        assertEquals(internet, advice(failed("$base/film.mp4", java.io.IOException("reset")))) // on this TV, but not refused
        assertEquals(Failure.CONNECTION, failureOf(ConnectException("refused")))
    }

    @Test fun anotherServerOnThisTvIsNotCalledStremio() {
        STREMIO_PORTS = setOf(11470, 12470)
        assertEquals("Check your connection and try again.", advice(refused("$closed/film.mp4")))
        fun here(url: String) = refusedHere(url, ConnectException("refused"))
        assertTrue(here("http://127.0.0.1:11470/film.mp4") && here("https://localhost:12470/My Film.mp4"))
        assertTrue(!here("http://127.0.0.1:8090/film.mp4") && !here("http://127.0.0.1/film.mp4") && !here("http://192.168.1.20:11470/a"))
    }

    private fun player(picked: Boolean) = Robolectric.buildActivity(PlayerActivity::class.java, Intent(app, PlayerActivity::class.java)
        .putExtra("id", "tt0000001").putExtra("videoId", "tt0000001").putExtra("type", "movie").putExtra("name", "Sample Film")
        .putExtra("sources", JSONArray().put(JSONObject().put("name", "Local").put("url", "$closed/film.mp4")).toString())
        .putExtra("picked", picked)).setup()

    @Test fun thePlayersCardSaysStremioIsNotRunning() {
        val controller = player(picked = true)
        val screen = controller.get()
        val shown = await(screen) { it.contains("Source Failed", ignoreCase = true) }
        assertTrue(shown, says in shown)
        assertTrue(shown, "Check your connection" !in shown)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        fun line(v: View): TextView? = if (v is TextView && v.text.toString() == says) v
            else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { line(g.getChildAt(it)) } }
        assertTrue("two lines at most", line(screen.window.decorView)!!.lineCount in 1..2)
        picture(screen, "local-server-player")
        controller.pause().stop().destroy()
    }

    @Test fun theSourcesPageItFallsBackToSaysItToo() {
        val controller = player(picked = false)
        val screen = controller.get()
        var next: Intent? = null
        await(screen) { next = next ?: shadowOf(screen).nextStartedActivity; next != null }
        assertEquals(StreamsActivity::class.java.name, next!!.component!!.className)
        assertEquals(says, next!!.getStringExtra("message"))
        controller.pause().stop().destroy()
    }
}
