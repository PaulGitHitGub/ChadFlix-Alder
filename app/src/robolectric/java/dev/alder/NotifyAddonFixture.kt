package dev.alder

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Job
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/** A made-up add-on and Stremio account on loopback, the app's own Notify Me code against them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class NotifyAddonFixture {
    class TestScreen : Screen()

    internal val H = 3600_000L
    internal val asked = CopyOnWriteArrayList<String>()
    /** Per account key: the release groups its add-on has; null: HTTP 500. */
    internal val groups = HashMap<String, List<String>?>()
    internal var size = 40_000_000_000L
    /** What each copy says it was taken from; [size] 0 names no size. */
    internal var release = "WEB-DL"
    /** How many add-ons each account has, and the one that alone has copies of a path (null: all do). */
    internal var installed = 1
    internal var holder: (String) -> Int? = { null }
    /** Runs once an add-on is asked, before it answers. */
    internal var whileAsked: () -> Unit = {}
    /** The add-ons (from 1) that answer too late to be heard. */
    internal var slow = emptySet<Int>()
    /** Accounts whose only add-on gives no streams. */
    internal val noStreams = HashSet<String>()
    internal lateinit var api: HttpServer
    internal lateinit var addon: HttpServer
    internal var oldApi = ""
    internal var oldDates: ((String) -> JSONObject?)? = null
    internal var oldSaved: java.io.File? = null
    internal lateinit var dir: java.io.File
    internal lateinit var screen: TestScreen

    internal fun serve(host: String, handle: (com.sun.net.httpserver.HttpExchange) -> Pair<Int, String>) =
        HttpServer.create(InetSocketAddress(InetAddress.getByName(host), 0), 16).apply {
            createContext("/") { x ->
                val (code, body) = handle(x)
                val bytes = body.toByteArray()
                x.sendResponseHeaders(code, bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            executor = java.util.concurrent.Executors.newCachedThreadPool() // a slow answer holds nobody else up
            start()
        }

    @Before fun start() {
        // The app never asks an add-on at 127.x or localhost, so the made-up one is the other spelling of this Mac: [0:0::1].
        addon = serve("::1") { x ->
            val path = x.requestURI.path
            asked += path
            whileAsked()
            val key = path.split("/")[1]
            if (path.split("/")[2].toIntOrNull() in slow) Thread.sleep(4_000)
            val only = holder(path)
            val list = groups[key]?.takeIf { only == null || path.split("/")[2] == only.toString() } ?: groups[key]?.let { emptyList<String>() }
            if (list == null) 500 to "{}" else {
                val streams = JSONArray()
                list.forEach { g ->
                    streams.put(JSONObject().put("url", "https://media.invalid/$g").put("name", "4K $release")
                        .put("description", "Film.2026.2160p.$release-$g")
                        .put("behaviorHints", JSONObject().apply { if (size > 0) put("videoSize", size) }))
                }
                200 to JSONObject().put("streams", streams).toString()
            }
        }
        api = serve("127.0.0.1") { x ->
            val body = x.requestBody.readBytes().decodeToString()
            val key = runCatching { JSONObject(body).getString("authKey") }.getOrDefault("none")
            val entries = JSONArray()
            for (n in 1..installed) {
                val own = if (installed == 1) "" else "/$n"
                val manifest = JSONObject().put("id", "made.up.$key$own").put("name", "Madeup").put("version", "1.0.0")
                    .put("resources", JSONArray().put(if (key in noStreams) "meta" else "stream")).put("types", JSONArray().put("movie").put("series"))
                entries.put(JSONObject().put("transportUrl", "http://[0:0::1]:${addon.address.port}/$key$own/manifest.json").put("manifest", manifest))
            }
            200 to JSONObject().put("result", JSONObject().put("addons", entries)).toString()
        }
        oldApi = Stremio.API
        Stremio.API = "http://127.0.0.1:${api.address.port}/api/"
        oldDates = CinemaOnly.askDates
        CinemaOnly.askDates = { null }
        oldSaved = Http.saved
        dir = java.nio.file.Files.createTempDirectory("notify-addon").toFile()
        Http.saved = dir
        ReflectionHelpers.setStaticField(Device::class.java, "known", Device(true, true, false, false, 1080))
        forgetProcess()
        screen = Robolectric.buildActivity(TestScreen::class.java).setup().get()
    }

    @After fun stop() {
        forgetProcess()
        Stremio.API = oldApi
        oldDates?.let { CinemaOnly.askDates = it }
        Http.saved = oldSaved
        api.stop(0)
        addon.stop(0)
        dir.listFiles()?.forEach { it.delete() }
        dir.delete()
    }

    /** What a new process would not remember. Saved preferences stay. */
    internal fun forgetProcess() {
        NotifyChecks.cancel()
        ReflectionHelpers.getField<MutableMap<*, *>>(NotifyChecks, "last").clear()
        ReflectionHelpers.setField(NotifyChecks, "accountBlocked", null)
        ReflectionHelpers.getField<MutableMap<*, *>>(Stremio, "addonsCache").clear()
        ReflectionHelpers.setField(NotifyMe, "cached", null)
        listOf("checks", "answers", "slates").forEach { ReflectionHelpers.getField<MutableMap<*, *>>(CinemaOnly, it).clear() }
        ReflectionHelpers.setField(CinemaOnly, "profile", "")
        ReflectionHelpers.setField(CinemaOnly, "sources", null)
    }

    internal fun restart() {
        forgetProcess()
        screen = Robolectric.buildActivity(TestScreen::class.java).setup().get()
    }

    internal fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    internal fun await(field: String): Long {
        val began = System.nanoTime()
        val job = ReflectionHelpers.getField<Job?>(NotifyChecks, field) ?: return 0
        for (i in 0 until 3000) {
            if (!job.isActive) break
            Thread.sleep(5); idle(40)
        }
        check(!job.isActive) { "the check never ended" }
        idle(50)
        return (System.nanoTime() - began) / 1_000_000
    }

    internal fun words(v: View): String = if (v is TextView) v.text.toString() else
        (v as? ViewGroup)?.let { g -> (0 until g.childCount).joinToString("\n") { words(g.getChildAt(it)) } }.orEmpty()

    internal fun text() = words(screen.findViewById(android.R.id.content))

    internal fun store() = NotifyMe.store(screen)

    internal fun profile(name: String, key: String): Profile = Profiles.add(screen, name, key, 0)

    internal fun film() = check(store().write(NotifyList(listOf(
        NotifyFilm("tt1", "Made-up Film", System.currentTimeMillis(), "2026", path = "/made.jpg")))))

    /** Moves the saved check times back: the same as that much time passing for the schedule. */
    internal fun age(ms: Long) {
        fun back(t: Long) = if (t > 0) t - ms else 0
        val list = store().list!!
        check(store().write(list.copy(batch = back(list.batch), cooldown = back(list.cooldown), retries = list.retries.mapValues { back(it.value) },
            films = list.films.map { it.copy(attempt = back(it.attempt), checked = back(it.checked), match = back(it.match)) })))
    }

    /** What My Lists and Notify Me do when shown. True when a READY NOW banner came up. */
    internal fun visit(): Boolean {
        NotifyChecks.start(screen)
        await("active")
        return banner("READY NOW")
    }

    internal fun banner(words: String): Boolean {
        val up = text().contains(words)
        idle(6500) // its six seconds pass
        return up
    }
}
