package dev.alder

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
import org.robolectric.util.ReflectionHelpers.setField
import java.io.File

/**
 * Owner (2026-12-17): two films a day short of their US opening showed on Home's Movies page and in Search as plain posters.
 * Home now goes by TMDB's dates alone (unreleased, or in theaters with no home date reached: out of every discovery row,
 * whatever an add-on has); a typed search keeps the film, its card black and white with "In Theaters Only" once it has
 * opened, "Upcoming" before. Fixture ids, names and pictures only. With -PvoiceFrames: movies-before.png, movies-after.png,
 * search-cards.png and title-opens.png, 1920 x 1080.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchCinemaTest {
    private val app = RuntimeEnvironment.getApplication()
    private val now = System.currentTimeMillis()
    private val today = localEpochDay(now)

    private class Film(val id: String, val name: String, val fill: Int, val saved: JSONObject?) {
        val poster get() = "https://art.example.org/$id.jpg"
        val meta get() = Meta(JSONObject().put("id", id).put("type", "movie").put("name", name).put("poster", poster).put("releaseInfo", "2026"))
    }

    /** A verdict as [CinemaOnly.save] writes it. */
    private fun verdict(state: String, opens: Long?, slated: Boolean, next: Long? = null) = JSONObject().put("s", state).put("at", now)
        .put("y", 2026).put("o", opens ?: 0L).put("sl", slated).putOpt("sn", next).putOpt("d", next).put("b", state == CinemaOnly.HIDDEN)

    // The verdicts the dates-alone rule gives ([judge]; CinemaOnlyTest has the rule itself).
    private val films = listOf(
        Film("tt0000001", "Only in Theaters", 0xFF6A3A2A.toInt(), verdict(CinemaOnly.HIDDEN, today - 20, true)),
        Film("tt0000002", "Opens Tomorrow", 0xFF3F5A3A.toInt(), verdict(CinemaOnly.HIDDEN, today + 1, true)),
        Film("tt0000003", "Streaming Soon", 0xFF62572E.toInt(), verdict(CinemaOnly.HIDDEN, today - 60, true, today + 5)),
        Film("tt0000004", "Streaming Now", 0xFF2E6260.toInt(), verdict(CinemaOnly.OUT, today - 90, false)),
        Film("tt0000005", "Never Checked", 0xFF4A4A4A.toInt(), null),
        Film("tt0000006", "Out Last Year", 0xFF2E4A62.toInt(), verdict(CinemaOnly.OUT, today - 300, false)))

    private fun load(profile: String, change: (JSONObject) -> Unit = {}) {
        val all = JSONObject()
        films.forEach { f -> f.saved?.let { all.put(f.id, JSONObject(it.toString())) } }
        change(all)
        Http.keep(CinemaOnly.file(CinemaOnly.owner(profile, "fixture")), null, all.toString())
        CinemaOnly.load(profile, "fixture")
    }

    private fun cards(screen: Screen) = films.map { f ->
        MediaCardView(screen, f.name, f.poster, home = true).also { CinemaOnly.mark(it, "movie", f.id) }
    }

    private fun words(cards: List<MediaCardView>) = cards.map { c -> c.markWord?.let(app::getString) }

    private fun home(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).get().also {
        setField(it, "profile", Profile("1", "Alice", 0, "fixture", null))
        setField(it, "header", FrameLayout(it)) // the top bar, which row() asks about focus
    }

    /** A Home discovery row of [films] as the Movies page builds it: [leftOutOfRow], then Home's own items, row and cards. */
    private fun moviesRow(home: MainActivity, title: String): Pair<View, List<MediaCardView>> {
        val items = films.map { it.meta }.filterNot { leftOutOfRow(it, emptySet()) }.map { m ->
            callInstanceMethod<Any>(home, "metaItem", ClassParameter.from(Meta::class.java, m),
                ClassParameter.from(Set::class.java, emptySet<String>()), ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        }
        val row: Any = callInstanceMethod(home, "row", ClassParameter.from(String::class.java, title),
            ClassParameter.from(List::class.java, items), ClassParameter.from(Function1::class.java, null),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(Boolean::class.javaPrimitiveType, false),
            ClassParameter.from(Boolean::class.javaPrimitiveType, false), ClassParameter.from(String::class.java, null),
            ClassParameter.from(String::class.java, null), ClassParameter.from(String::class.java, null))
        getField<android.os.Handler>(home, "main").removeCallbacksAndMessages(null) // a live page's follow-up work
        return callInstanceMethod<View>(row, "getView") to ArrayList(callInstanceMethod<List<MediaCardView>>(row, "getCards"))
    }

    @Test fun homeLeavesTheFilmOutAndSearchMarksIt() {
        java.util.Locale.setDefault(java.util.Locale.US)
        Http.saved = File(app.cacheDir, "cinema-fixture")
        app.getSharedPreferences("account", 0).edit().putString("authKey", "fixture").commit()
        val dir = System.getProperty("voiceFrames")?.let(::File)?.also { it.mkdirs() }

        // .26: the add-ons decided, and one with a "ready" copy made both theater films "out". On Home's row, in colour.
        load("cinema-before") { all -> for (id in listOf("tt0000001", "tt0000002", "tt0000003")) all.getJSONObject(id).put("s", CinemaOnly.OUT) }
        val before = moviesRow(home(), "Popular Movies")
        assertEquals(films.map { it.name }, before.second.map { it.titleName })
        assertTrue(before.second.all { it.markWord == null })
        // Those same verdicts as .26 left them on the TV (no "by dates" flag): hidden at once on the first Home after the update.
        load("cinema-updated") { all ->
            for (id in listOf("tt0000001", "tt0000002", "tt0000003")) all.getJSONObject(id).apply { put("s", CinemaOnly.OUT); remove("b") }
        }
        assertEquals(listOf("Streaming Now", "Never Checked", "Out Last Year"), moviesRow(home(), "Popular Movies").second.map { it.titleName })
        if (dir != null) save(File(dir, "movies-before.png"), frame(before.first, before.second, "Before (.26): an add-on had a copy, so the films in theaters (1, 3) and the one opening tomorrow (2) are on the Movies page"))

        // Now: hidden by their dates. Only what can be streamed (or was never checked) is in the row.
        load("cinema")
        val after = moviesRow(home(), "Popular Movies")
        assertEquals(listOf("Streaming Now", "Never Checked", "Out Last Year"), after.second.map { it.titleName })
        assertTrue(after.second.all { it.markWord == null && it.look == Images.CardLook.COLOUR })
        if (dir != null) save(File(dir, "movies-after.png"), frame(after.first, after.second, "After: the three are left out of every Home discovery row, whatever the add-ons have"))

        // A typed search finds them all, in rank order, and their cards say why they can't be played.
        assertEquals(films.map { it.id }, searchMovies(films.map { it.meta }, 20).map { it.id })
        val search = cards(Robolectric.buildActivity(SearchActivity::class.java).get())
        val theaters = "In Theaters Only"
        assertEquals(listOf(theaters, "Upcoming", theaters, null, null, null), words(search))
        // The picture follows the words: black and white with them, in colour without.
        for (c in search) assertEquals(c.titleName, if (c.markWord == null) Images.CardLook.COLOUR else Images.CardLook.GREY, c.look)
        assertEquals("Only in Theaters, In Theaters Only", search[0].contentDescription)
        assertEquals("Opens Tomorrow, Upcoming", search[1].contentDescription)
        assertEquals("Never Checked", search[4].contentDescription)
        // The corner's own view holds the word, shown.
        for ((card, word) in listOf(search[0] to theaters, search[1] to "Upcoming")) {
            val corner: LinearLayout = callInstanceMethod(card, "getLeftView")
            assertEquals(View.VISIBLE, corner.visibility)
            assertEquals(word, (corner.getChildAt(0) as TextView).text.toString())
        }
        if (dir != null) save(File(dir, "search-cards.png"), frame(null, search, "Search, typed by name: In Theaters Only (1, 3), Upcoming (2), streaming or unknown in colour (4 to 6)"))

        // "Release Date TBD" only with no date at all: a film still to open gives its opening day (title page, Notify Me).
        val home = home()
        val opens = java.time.LocalDate.ofEpochDay(today + 1)
        val line = "In Theaters on ${opens.releaseDate("EMMMd")} (Tomorrow)"
        assertEquals(line, home.opensLine("tt0000002", today))
        assertNull(home.opensLine("tt0000001", today)) // open already: its home date is what's TBD
        assertNull(home.opensLine("tt0000005", today))
        fun saved(id: String) = NotifyFilm.from(WatchTitle(id, "movie", "Saved", null, null), now)!!
        assertEquals("In Theaters" to opens.releaseDate("MMMd"), home.notifyCorner(saved("tt0000002"), false, today))
        assertEquals("Upcoming" to "Date TBD", home.notifyCorner(saved("tt0000005"), false, today))
        assertEquals("In Theaters" to "Date TBD", home.notifyCorner(saved("tt0000001"), true, today))
        titlePage(line, dir)
        // Notify Me's poster corner and the caption under the focused poster (My Lists), for the owner to see: a film
        // opening tomorrow with no home date, beside one with no date at all.
        val waiting = listOf(films[1], films[4]).map { f -> NotifyFilm.from(WatchTitle(f.id, "movie", f.name, f.poster, null), now)!! }
        val captions = waiting.map { f -> callInstanceMethod<CharSequence>(home, "notifyFacts", ClassParameter.from(NotifyFilm::class.java, f)) }
        assertTrue(captions[0].toString(), captions[0].toString().startsWith(factsLine("Upcoming", line)))
        assertTrue(captions[1].toString(), captions[1].toString().startsWith("Upcoming") && captions[1].toString().contains("Release Date TBD"))
        if (dir != null) {
            val posters = waiting.map { f ->
                MediaCardView(home, f.name, f.poster, widthPx = 304, heightPx = 456, home = true).also { c -> home.notifyCorner(f, false, today).let { (status, detail) -> c.showNotify(f, status, detail) } }
            }
            save(File(dir, "notify-cards.png"), frame(null, posters, "Notify Me (My Lists): poster corner and the focused poster's caption. 1: opens tomorrow, no home date (new words). 2: no date at all (as before).", captions))
        }

        // A verdict that turns (its streaming day came) clears the mark in place, picture and all.
        load("cinema-later") { it.put("tt0000001", verdict(CinemaOnly.OUT, today - 20, false)) }
        CinemaOnly.remark(search[0])
        assertNull(search[0].markWord)
        assertEquals(Images.CardLook.COLOUR, search[0].look)
        load("cinema")
    }

    /** The title page of the film opening tomorrow, with no home date: its opening day where "Release Date TBD" stood. */
    private fun titlePage(line: String, dir: File?) {
        val film = films[1]
        val a = Robolectric.buildActivity(DetailsActivity::class.java,
            Intent().putExtra("id", film.id).putExtra("type", "movie").putExtra("name", film.name)).setup().get()
        val movie = Meta(JSONObject().put("type", "movie").put("id", film.id).put("name", film.name).put("releaseInfo", "2026")
            .put("runtime", "116 min").put("genres", org.json.JSONArray().put("Adventure"))
            .put("description", "A fixture film that opens in theaters tomorrow and has no home release date yet."), null)
        setField(a, "meta", movie)
        callInstanceMethod<Any>(a, "showHero", ClassParameter.from(Meta::class.java, movie), ClassParameter.from(Failure::class.java, null),
            ClassParameter.from(HeroFocusState::class.java, null))
        callInstanceMethod<Any>(a, "revealHero", ClassParameter.from(Boolean::class.javaPrimitiveType, true))
        callInstanceMethod<Any>(a, "cancelStreamResolution") // the loading veil the fixture's missing add-ons leave up
        val ends: TextView = callInstanceMethod(a, "getEndsAt")
        assertEquals("Upcoming" + HomeStyle.SEP + line, ends.text.toString())
        assertEquals(View.VISIBLE, ends.visibility)
        if (dir == null) return
        getField<View>(a, "heroColumn").run { animate().cancel(); alpha = 1f }
        getField<View>(a, "loadingView").visibility = View.GONE
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
        val root = a.window.decorView
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK) // over black: the fixture has no art
        root.draw(c)
        save(File(dir, "title-opens.png"), b)
    }

    // ---------- the frames ----------

    /** A fixture poster in the image memory under the card's own look, as if downloaded: grey ones through the app's [greyPixel]. */
    private fun show(cards: List<MediaCardView>) {
        val memory: LruCache<String, Bitmap> = getField(Images, "cards")
        memory.evictAll()
        for (card in cards) {
            val film = films.first { it.name == card.titleName }
            val look: Images.Look? = callInstanceMethod(card, "getPictureLook")
            val poster = poster(film.fill, film.name)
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
    }

    /**
     * [row] (Home's own row view), or loose [cards] side by side, in a real window, so every word is laid out and painted.
     * Fixture posters; the grey ones are made with the app's own [greyPixel].
     */
    private fun frame(row: View?, cards: List<MediaCardView>, label: String, captions: List<CharSequence>? = null): Bitmap {
        show(cards)
        val host = Robolectric.buildActivity(NotifyProbeTest.TestScreen::class.java).setup().get()
        val content = host.findViewById<FrameLayout>(android.R.id.content)
        content.setBackgroundColor(0xFF101010.toInt())
        val strip = row ?: LinearLayout(host).apply {
            cards.forEachIndexed { i, card ->
                addView(LinearLayout(host).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(card, LinearLayout.LayoutParams(card.widthPx, card.heightPx))
                    captions?.let { addView(TextView(host).apply { text = it[i]; textSize = Screen.SMALL }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 16 }) }
                }, LinearLayout.LayoutParams(if (captions == null) -2 else 700, -2).apply { marginEnd = 20 })
            }
            setPadding(88, 0, 0, 0)
        }
        content.addView(strip, FrameLayout.LayoutParams(-1, -2).apply { topMargin = 200 })
        content.addView(TextView(host).apply { text = label; textSize = 12f; setTextColor(0xFF9A9A9A.toInt()) },
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { marginStart = 88; bottomMargin = 60 })
        shadowOf(Looper.getMainLooper()).idle()
        cards.forEach { it.load(null) }
        shadowOf(Looper.getMainLooper()).idle()
        val root = host.window.decorView
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        content.removeAllViews()
        return b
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

    private fun save(file: File, b: Bitmap) = file.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
