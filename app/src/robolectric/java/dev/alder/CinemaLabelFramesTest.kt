package dev.alder

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
 * The owner's option 2 label (2026-12-18) on real cards, laid out where the design's option-2.png has them: a normal film,
 * "In Theaters / Stream Available" unfocused and focused, and "In Theaters Only". With -PvoiceFrames=<dir> and
 * -PvoiceArt=<the design's art folder>: label-en.png and label-de.png, 1920 x 1080, for the design gate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CinemaLabelFramesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val today = localEpochDay(now)

    private fun verdict(state: String) = JSONObject().put("s", state).put("at", now).put("y", 2026).put("o", today - 14)
        .put("sl", state == CinemaOnly.HIDDEN).put("b", true).put("g", true)

    @Test fun english() = frame("en", "In Theaters", "Stream Available", "In Theaters Only")

    @Test @Config(qualifiers = "de-rDE-w960dp-h540dp-land-xhdpi") fun german() = frame("de", "Im Kino", "Stream verfügbar", "Nur im Kino")

    /** At the TV's largest text (1.3×) "Stream disponibile" would overrun the line: both lines shrink to fit, on Home too. */
    @Test @Config(qualifiers = "it-rIT-w960dp-h540dp-land-xhdpi") fun largestTextFits() {
        RuntimeEnvironment.setFontScale(1.3f)
        Http.saved = File(app.cacheDir, "label-large")
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit()
        Http.keep(CinemaOnly.file(CinemaOnly.owner("large", "fixture")), null, JSONObject().put("tt0000202", verdict(CinemaOnly.EARLY)).toString())
        CinemaOnly.load("large", "fixture")
        val host = Robolectric.buildActivity(NotifyProbeTest.TestScreen::class.java).setup().get()
        val card = MediaCardView(host, "Film", null, widthPx = host.dp(HomeStyle.CARD_W), heightPx = host.dp(HomeStyle.CARD_H), home = true)
        CinemaOnly.mark(card, "movie", "tt0000202")
        val lines: LinearLayout = callInstanceMethod(card, "getLinesView")
        val under = lines.getChildAt(1) as TextView
        assertEquals("Stream disponibile", under.text.toString())
        org.junit.Assert.assertTrue(under.paint.measureText("Stream disponibile") <= under.layoutParams.width)
        val full = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, Screen.SMALL, host.resources.displayMetrics)
        org.junit.Assert.assertTrue(under.textSize < full) // it did shrink: at full size it overruns
        val top = lines.getChildAt(0) as TextView
        org.junit.Assert.assertTrue(top.paint.measureText(top.text.toString()) <= top.layoutParams.width)
    }

    private fun frame(lang: String, first: String, second: String, only: String) {
        Http.saved = File(app.cacheDir, "label-$lang")
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit()
        val all = JSONObject().put("tt0000202", verdict(CinemaOnly.EARLY)).put("tt0000203", verdict(CinemaOnly.EARLY))
            .put("tt0000204", verdict(CinemaOnly.HIDDEN))
        Http.keep(CinemaOnly.file(CinemaOnly.owner("label", "fixture")), null, all.toString())
        CinemaOnly.load("label", "fixture")

        val host = Robolectric.buildActivity(NotifyProbeTest.TestScreen::class.java).setup().get()
        val films = listOf("tt0000201" to "dune-2021", "tt0000202" to "dune-part-two", "tt0000203" to "dune-part-two", "tt0000204" to "fear-street")
        val cards = films.map { (id, art) ->
            MediaCardView(host, art, "https://art.example.org/$id.jpg", widthPx = host.dp(HomeStyle.CARD_W), heightPx = host.dp(HomeStyle.CARD_H),
                dimAlpha = HomeStyle.ROW_DIM, home = true).also { CinemaOnly.mark(it, "movie", id) }
        }
        for (card in cards.subList(1, 3)) {
            val lines: LinearLayout = callInstanceMethod(card, "getLinesView")
            assertEquals(View.VISIBLE, lines.visibility)
            assertEquals(listOf(first, second), (0..1).map { (lines.getChildAt(it) as TextView).text.toString() })
            assertEquals(Images.CardLook.COLOUR, card.look)
        }
        assertEquals(only, cards[3].markWord?.let(app::getString))
        val dir = System.getProperty("voiceFrames")?.let(::File)?.also { it.mkdirs() } ?: return
        val artDir = File(System.getProperty("voiceArt") ?: return)

        // The design's posters, cropped to the card as its object-fit: cover does, under each card's own look.
        val memory: LruCache<String, Bitmap> = getField(Images, "cards")
        memory.evictAll()
        for ((card, film) in cards.zip(films)) {
            val src = BitmapFactory.decodeFile(File(artDir, "${film.second}.png").path)
            val scale = maxOf(card.widthPx.toFloat() / src.width, card.heightPx.toFloat() / src.height)
            val w = card.widthPx / scale; val h = card.heightPx / scale
            val poster = Bitmap.createBitmap(card.widthPx, card.heightPx, Bitmap.Config.ARGB_8888)
            val from = Rect(((src.width - w) / 2).toInt(), ((src.height - h) / 2).toInt(), ((src.width + w) / 2).toInt(), ((src.height + h) / 2).toInt())
            Canvas(poster).drawBitmap(src, from, Rect(0, 0, card.widthPx, card.heightPx), null)
            val look: Images.Look? = callInstanceMethod(card, "getPictureLook")
            if (look != null) {
                val px = IntArray(poster.width * poster.height)
                poster.getPixels(px, 0, poster.width, 0, 0, poster.width, poster.height)
                for (p in px.indices) px[p] = greyPixel(px[p])
                poster.setPixels(px, 0, poster.width, 0, 0, poster.width, poster.height)
            }
            val key: String = callInstanceMethod(Images, "key", ClassParameter.from(String::class.java, card.posterUrl),
                ClassParameter.from(Int::class.javaPrimitiveType, card.widthPx), ClassParameter.from(Images.Look::class.java, look),
                ClassParameter.from(Boolean::class.javaPrimitiveType, false))
            memory.put(key, poster)
        }

        // Where the design has them: 66 px in, 268 px down, 320 px apart; its brown wash behind.
        val content = host.findViewById<FrameLayout>(android.R.id.content)
        content.setBackgroundColor(0xFF2A1E0E.toInt())
        content.clipChildren = false
        cards.forEachIndexed { i, card ->
            content.addView(card, FrameLayout.LayoutParams(card.widthPx, card.heightPx, Gravity.TOP or Gravity.START).apply {
                leftMargin = 66 + 320 * i; topMargin = 268
            })
        }
        shadowOf(Looper.getMainLooper()).idle()
        cards.forEach { it.load(null) }
        cards[2].isFocusableInTouchMode = true // the test window is in touch mode; a TV never is
        cards[2].requestFocus()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
        org.junit.Assert.assertTrue(cards[2].hasFocus())
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        host.window.decorView.draw(Canvas(b))
        File(dir, "label-$lang.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
