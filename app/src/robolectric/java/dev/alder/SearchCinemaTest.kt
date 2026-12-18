package dev.alder

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.util.LruCache
import android.view.View
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers.ClassParameter
import org.robolectric.util.ReflectionHelpers.callInstanceMethod
import org.robolectric.util.ReflectionHelpers.getField
import java.io.File

/**
 * Owner (2026-12-17): two films a day short of their US opening showed in Search as plain posters. A Search card goes by TMDB's
 * dates alone ([releaseWord]): black and white with "In Theaters Only" once the film has opened, "Upcoming" before, whatever
 * an add-on answered; a list's or row's card follows the verdict, as before. Fixture ids, names and pictures only. With
 * -PvoiceFrames the cards are saved as search-cards.png and list-cards.png.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchCinemaTest {
    private val app = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val today = localEpochDay(now)

    private class Film(val id: String, val name: String, val fill: Int, val saved: JSONObject?)

    /** A verdict as [CinemaOnly.save] writes it. */
    private fun verdict(state: String, opens: Long?, slated: Boolean, next: Long? = null) = JSONObject().put("s", state).put("at", now)
        .put("y", 2026).put("o", opens ?: 0L).put("sl", slated).putOpt("sn", next).putOpt("d", next)

    private val films = listOf(
        Film("tt0000001", "Only in Theaters", 0xFF6A3A2A.toInt(), verdict(CinemaOnly.HIDDEN, today - 20, true)),
        Film("tt0000002", "Add-on Has a Copy", 0xFF2E4A62.toInt(), verdict(CinemaOnly.OUT, today - 20, true)),
        Film("tt0000003", "Opens Tomorrow", 0xFF3F5A3A.toInt(), verdict(CinemaOnly.HIDDEN, today + 1, true)),
        Film("tt0000004", "Add-on Didn't Answer", 0xFF5A2E5A.toInt(), verdict(CinemaOnly.OPEN, today + 1, true)),
        Film("tt0000005", "Streaming Soon", 0xFF62572E.toInt(), verdict(CinemaOnly.OUT, today - 60, true, today + 5)),
        Film("tt0000006", "Streaming Now", 0xFF2E6260.toInt(), verdict(CinemaOnly.OUT, today - 90, false)),
        Film("tt0000007", "Never Checked", 0xFF4A4A4A.toInt(), null))

    private fun cards(screen: Screen) = films.map { f ->
        MediaCardView(screen, f.name, "https://art.example.org/${f.id}.jpg", home = true).also { CinemaOnly.mark(it, "movie", f.id) }
    }

    private fun words(cards: List<MediaCardView>) = cards.map { c -> c.markWord?.let(app::getString) }

    @Test fun searchCardsGoByTheDatesAndListCardsByTheVerdict() {
        java.util.Locale.setDefault(java.util.Locale.US)
        Http.saved = File(app.cacheDir, "cinema-fixture")
        val all = JSONObject()
        films.forEach { f -> f.saved?.let { all.put(f.id, it) } }
        Http.keep(CinemaOnly.file(CinemaOnly.owner("search-cinema", "fixture")), null, all.toString())
        CinemaOnly.load("search-cinema", "fixture")

        val search = cards(Robolectric.buildActivity(SearchActivity::class.java).get())
        val list = cards(Robolectric.buildActivity(MainActivity::class.java).get())
        val theaters = "In Theaters Only"
        assertEquals(listOf(theaters, theaters, "Upcoming", "Upcoming", theaters, null, null), words(search))
        assertEquals(listOf(theaters, null, "Upcoming", null, null, null, null), words(list))
        // The picture follows the words: black and white with them, in colour without.
        for (cards in listOf(search, list)) for (c in cards)
            assertEquals(c.titleName, if (c.markWord == null) Images.CardLook.COLOUR else Images.CardLook.GREY, c.look)
        assertEquals("Only in Theaters, In Theaters Only", search[0].contentDescription)
        assertEquals("Opens Tomorrow, Upcoming", search[2].contentDescription)
        assertEquals("Never Checked", search[6].contentDescription)
        assertNull(search[6].markWord)
        // The corner's own view holds the word, shown. (Drawn off screen here, a one-line corner word, "Watched" too, isn't
        // painted, so the saved frames show "Upcoming" cards grey without their word: the TV shows it.)
        for ((card, word) in listOf(search[0] to theaters, search[2] to "Upcoming", list[2] to "Upcoming")) {
            val corner: android.widget.LinearLayout = callInstanceMethod(card, "getLeftView")
            assertEquals(View.VISIBLE, corner.visibility)
            assertEquals(word, (corner.getChildAt(0) as android.widget.TextView).text.toString())
        }
        // "Release Date TBD" only with no date at all: a film still to open gives its opening day (title page, Notify Me).
        val home = Robolectric.buildActivity(MainActivity::class.java).get()
        val opens = java.time.LocalDate.ofEpochDay(today + 1)
        assertEquals("In Theaters on ${opens.releaseDate("EMMMd")} (Tomorrow)", home.opensLine("tt0000003", today))
        assertNull(home.opensLine("tt0000001", today)) // open already: its home date is what's TBD
        assertNull(home.opensLine("tt0000007", today))
        fun saved(id: String) = NotifyFilm.from(WatchTitle(id, "movie", "Saved", null, null), now)!!
        assertEquals("In Theaters" to opens.releaseDate("MMMd"), home.notifyCorner(saved("tt0000003"), false, today))
        assertEquals("Upcoming" to "Date TBD", home.notifyCorner(saved("tt0000007"), false, today))
        assertEquals("In Theaters" to "Date TBD", home.notifyCorner(saved("tt0000001"), true, today))
        // A verdict that turns (its streaming day came) clears the mark in place, picture and all.
        all.put(films[0].id, verdict(CinemaOnly.OUT, today - 20, false))
        Http.keep(CinemaOnly.file(CinemaOnly.owner("search-cinema-later", "fixture")), null, all.toString())
        CinemaOnly.load("search-cinema-later", "fixture")
        CinemaOnly.remark(search[0])
        assertNull(search[0].markWord)
        assertEquals(Images.CardLook.COLOUR, search[0].look)
        CinemaOnly.load("search-cinema", "fixture")
        CinemaOnly.remark(search[0])
        assertEquals(R.string.in_cinemas, search[0].markWord)

        val dir = System.getProperty("voiceFrames") ?: return
        File(dir).mkdirs()
        save(File(dir, "search-cards.png"), frame(search, "Search", "After: Search goes by TMDB's dates. Fixture films. Cards 3 and 4 say Upcoming on a TV (one-line words don't paint in this harness)."))
        save(File(dir, "list-cards.png"), frame(list, "A List or a Row Already on Screen", "After: lists follow the verdict. Card 3 says Upcoming on a TV (one-line words don't paint in this harness)."))
    }

    // ---------- the frames ----------

    /** A fixture poster in the image memory under the card's own look, as if downloaded: grey ones through the app's [greyPixel]. */
    private fun show(cards: List<MediaCardView>) {
        val memory: LruCache<String, Bitmap> = getField(Images, "cards")
        memory.evictAll()
        cards.forEachIndexed { i, card ->
            val look: Images.Look? = callInstanceMethod(card, "getPictureLook")
            val poster = poster(films[i].fill, films[i].name)
            if (look != null) {
                val px = IntArray(poster.width * poster.height)
                poster.getPixels(px, 0, poster.width, 0, 0, poster.width, poster.height)
                for (p in px.indices) px[p] = greyPixel(px[p])
                poster.setPixels(px, 0, poster.width, 0, 0, poster.width, poster.height)
            }
            val key: String = callInstanceMethod(Images, "key", ClassParameter.from(String::class.java, card.posterUrl),
                ClassParameter.from(Int::class.javaPrimitiveType, card.widthPx), ClassParameter.from(Images.Look::class.java, look))
            memory.put(key, poster)
            card.measure(View.MeasureSpec.makeMeasureSpec(card.widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(card.heightPx, View.MeasureSpec.EXACTLY))
            card.layout(0, 0, card.widthPx, card.heightPx)
            card.load(null)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun poster(fill: Int, name: String): Bitmap {
        val b = Bitmap.createBitmap(304, 456, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 456f, fill, Color.BLACK, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 304f, 456f, p)
        p.shader = null
        p.color = Color.WHITE
        p.textSize = 26f
        p.isFakeBoldText = true
        name.split(" ").chunked(2).forEachIndexed { i, words ->
            val line = words.joinToString(" ")
            c.drawText(line, (304 - p.measureText(line)) / 2, 250f + 34 * i, p)
        }
        return b
    }

    private fun frame(cards: List<MediaCardView>, title: String, label: String): Bitmap {
        show(cards)
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF101010.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.WHITE
        p.textSize = 44f
        p.isFakeBoldText = true
        c.drawText(title, 88f, 210f, p)
        p.textSize = 24f
        p.isFakeBoldText = false
        p.color = 0xFF9A9A9A.toInt()
        c.drawText(label, 88f, 1000f, p)
        var x = 88f
        for (card in cards) {
            c.save()
            c.translate(x, 260f)
            card.draw(c)
            c.restore()
            x += card.width + 20
        }
        return b
    }

    private fun save(file: File, b: Bitmap) = file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
