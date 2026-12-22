package dev.alder

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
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
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import org.robolectric.util.ReflectionHelpers.setField
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

/** A My Lists card never has an empty side: what each count of titles, and a picture that fails, draws. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListCardsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val server = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
    private val base = "http://127.0.0.1:${server.localPort}"
    private var controller: ActivityController<MainActivity>? = null
    private lateinit var screen: MainActivity
    private lateinit var api: String

    private fun png(w: Int, h: Int) = ByteArrayOutputStream().also {
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(0xff557799.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    /** Titles by list: what follows each is its horizontal picture, none for a title with no IMDb id and none of its own. */
    private val lists = listOf(
        "One Wide" to listOf("tmdb:1" to "wide"),
        "One Tall" to listOf("tmdb:2" to null),
        "One Broken" to listOf("tmdb:3" to "missing"),
        "Two" to listOf("tmdb:4" to null, "tmdb:5" to null),
        "Three" to listOf("tmdb:6" to null, "tmdb:7" to null, "tmdb:8" to null),
        "Empty" to listOf(),
        "Season" to listOf("tt0000010" to null),
        "Art" to listOf("tt0000011" to "wide"),
        "Blank" to listOf("tmdb:9" to "blank"),
    )

    @Before fun setup() {
        java.util.Locale.setDefault(java.util.Locale.US)
        android.app.Instrumentation().setInTouchMode(false)
        val profiles = JSONArray().put(JSONObject().put("id", "p1").put("name", "Dana").put("color", Profiles.COLORS[0]).put("authKey", "ml-fixture"))
        app.getSharedPreferences("account", 0).edit().putString("profiles", profiles.toString()).putString("active", "p1")
            .putString("authKey", "ml-fixture").commit()
        app.getSharedPreferences("settings", 0).edit().clear().putString("appLanguage", "en-US").commit()
        Http.saved = File(app.cacheDir, "lc_http")
        api = Stremio.API
        Stremio.API = "http://127.0.0.1:9/api/" // nothing answers: no account is read
        val tall = png(400, 600)
        val wide = png(1280, 720)
        Thread {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                Thread {
                    runCatching {
                        s.use {
                            val path = it.getInputStream().bufferedReader().readLine().split(" ")[1]
                            val bytes = when { path.startsWith("/tall") -> tall; path.startsWith("/wide") -> wide; else -> ByteArray(0) }
                            val o = it.getOutputStream()
                            o.write("HTTP/1.1 ${if (bytes.isEmpty()) "404 Not Found" else "200 OK"}\r\nContent-Type: image/png\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            o.write(bytes)
                            o.flush()
                        }
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    @After fun close() {
        controller?.pause()?.stop()?.destroy()
        Stremio.API = api
        server.close()
    }

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
    private fun settle(n: Int = 20) = repeat(n) { idle(60); Thread.sleep(40) }
    private fun view(): MyListsView = getField(screen, "myLists")
    private fun all(v: View, want: (View) -> Boolean, out: MutableList<View> = mutableListOf()): List<View> {
        if (want(v)) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), want, out)
        return out
    }
    private fun card(name: String) = all(screen.window.decorView, { it.tag == "card:wl:$name" }).last() as ViewGroup
    private fun pictures(name: String): List<ImageView> {
        val strip = card(name).getChildAt(0) as LinearLayout
        return (0 until strip.childCount).map { strip.getChildAt(it) as ImageView }
    }
    private fun overlay(name: String): View? = card(name).findViewWithTag("title-on-picture")
    private fun bitmap(v: ImageView): Bitmap? = (v.drawable as? BitmapDrawable)?.bitmap

    private fun open() {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent().putExtra("page", "My Alder")).setup()
        controller = c
        screen = c.get()
        idle(300)
        val saved = Settings.watchlists(screen)
        saved.all().forEach { saved.delete(it.name) }
        for ((name, titles) in lists) {
            saved.create(name, null)
            titles.forEach { (id, wide) ->
                // A saved season's background is its own tall poster; a blank title's poster does not load.
                val poster = if (wide == "blank") "$base/missing-$id.png" else "$base/tall-$id.png"
                val background = if (name == "Season") poster else wide?.takeIf { it != "blank" }?.let { "$base/$it-$id.png" }
                saved.toggle(name, WatchTitle(id, if (name == "Season") "series" else "movie", "Title $id", poster, background,
                    "2024", null, listOf(), null, null, null, if (name == "Season") SavedPart(id, 2, showPoster = poster) else null))
            }
        }
        HomeStyle.setRowOn(screen, "Lists:Movies", "wl:Empty", true) // an empty list shown on a page
        setField(screen, "library", listOf<JSONObject>())
        setField(screen, "lbxLists", listOf<ListEntry>())
        setField(screen, "lbxLoading", false)
        setField(screen, "lbxConnected", false)
        callInstanceMethod<Any>(screen, "redrawLibrary")
        settle()
        // At Large text the last rows start below the screen; their pictures load as they come near.
        var i = 0
        while (i++ < 200 && lists.filter { it.second.isNotEmpty() && it.first != "Blank" }.any { (name, _) -> pictures(name).any { it.drawable == null } }) settle(1)
        settle(5)
    }

    private fun ink(d: android.graphics.drawable.Drawable) = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).also {
        val was = android.graphics.Rect(d.bounds)
        d.setBounds(0, 0, 48, 48)
        d.draw(android.graphics.Canvas(it))
        d.bounds = was
    }

    private fun check() {
        val wide = pictures("One Wide").single()
        assertEquals(ImageView.ScaleType.CENTER_CROP, wide.scaleType)
        assertEquals("the horizontal picture", 16f / 9f, bitmap(wide)!!.width.toFloat() / bitmap(wide)!!.height, 0.02f)
        assertTrue("decoded near the card's size", bitmap(wide)!!.width < 2 * wide.width)
        assertEquals("its name over it", View.VISIBLE, overlay("One Wide")!!.visibility)
        for (name in listOf("One Tall", "One Broken", "Season")) {
            val poster = pictures(name).single()
            assertEquals(name, ImageView.ScaleType.MATRIX, poster.scaleType)
            assertEquals("$name: a poster carries its own title", View.INVISIBLE, overlay(name)!!.visibility)
            // The matrix applies to the drawable's own size, which is the bitmap's scaled to the screen's density.
            val d = poster.drawable
            val drawn = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat()).also { poster.imageMatrix.mapRect(it) }
            assertTrue("$name fills the card: $drawn in ${poster.width}x${poster.height}",
                drawn.left <= 0.5f && drawn.top <= 0.5f && drawn.right >= poster.width - 0.5f && drawn.bottom >= poster.height - 0.5f)
            assertTrue("$name is framed toward the top", -drawn.top < (drawn.height() - poster.height) / 4)
        }
        val two = pictures("Two")
        assertEquals("split in half", 2, two.size)
        assertEquals(two[0].width.toFloat(), two[1].width.toFloat(), 1f)
        assertTrue("to the right edge", two[1].right >= card("Two").width - 1)
        assertEquals(3, pictures("Three").size)
        assertNull(overlay("Two"))
        assertNull("no picture at all", pictures("Blank").single().drawable)
        assertEquals("its name stands in", View.VISIBLE, overlay("Blank")!!.visibility)
        assertEquals(View.VISIBLE, (overlay("Blank") as ViewGroup).getChildAt(0).visibility)
        val empty = card("Empty")
        assertTrue("keeps its page label", all(empty, { it is android.widget.TextView && it.text.toString() == "On Movies" }).size == 1)
        assertTrue("one card, no strips", all(empty, { it is LinearLayout }).isEmpty())
        val icon = (all(empty, { it is ImageView }).single() as ImageView).drawable
        val bookmark = screen.getDrawable(R.drawable.ic_save)!!.mutate().apply { setTint(Screen.TEXT_2) }
        assertTrue("the bookmark", ink(icon).sameAs(ink(bookmark)))
    }

    @Test fun everyCardIsFilled() {
        open()
        check()
    }

    @Test fun everyCardIsFilledAtLargeText() {
        app.getSharedPreferences("settings", 0).edit().putInt("uiScale", 115).commit()
        open()
        check()
    }

    @Test fun theNameIsBackWhenTitleArtThatLoadedOnceFails() {
        open()
        val width: Int = getField(view(), "cardW")
        val cache = getField<android.util.LruCache<String, Bitmap>>(Images, "cards")
        val art = "${Images.logoFor("tt0000011")}#$width#trimmed"
        cache.put(art, Bitmap.createBitmap(300, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) })
        fun reload() {
            callInstanceMethod<Any>(view(), "unloadCatalogue")
            callInstanceMethod<Any>(view(), "loadNear", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
            settle()
        }
        fun name() = (overlay("Art") as ViewGroup).getChildAt(0)
        fun logo() = (overlay("Art") as ViewGroup).getChildAt(1)
        reload()
        assertEquals("the art stands for the name", View.VISIBLE, logo().visibility)
        assertEquals(View.INVISIBLE, name().visibility)
        cache.remove(art) // and MetaHub is out of reach
        reload()
        assertEquals(View.VISIBLE, overlay("Art")!!.visibility)
        assertEquals("the name is back", View.VISIBLE, name().visibility)
        assertEquals(View.GONE, logo().visibility)
    }

    @Test fun picturesLetGoAndComeBack() {
        open()
        callInstanceMethod<Any>(view(), "unloadCatalogue")
        assertTrue(pictures("One Wide").all { it.drawable == null })
        assertEquals(View.INVISIBLE, overlay("One Wide")!!.visibility)
        callInstanceMethod<Any>(view(), "loadNear", org.robolectric.util.ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        settle()
        check()
    }
}
