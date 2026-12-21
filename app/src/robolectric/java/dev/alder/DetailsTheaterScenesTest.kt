package dev.alder

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.os.Looper
import android.provider.Settings.System
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers.*
import java.io.File
import java.time.Duration

/** Native Details views with an in-memory verdict and no Activity startup or source lookup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailsTheaterScenesTest {
    private val id = "tt12345"
    private val today = localEpochDay()
    private val checks: MutableMap<String, CinemaOnly.Check> = getField(CinemaOnly, "checks")

    private fun verdict(state: String, days: Long? = null, awaiting: Boolean = false, opens: Long? = today - 7) {
        val digital = days?.let { today + it }
        checks[id] = CinemaOnly.Check(state, digital, java.lang.System.currentTimeMillis(), opens = opens,
            slate = CinemaOnly.Slate(awaiting, digital, opens), dated = state == CinemaOnly.HIDDEN)
    }

    private fun page(scale: Int, runtime: String? = "140 min"): DetailsActivity {
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0)
            .edit().putInt("uiScale", scale).commit()
        val activity = Robolectric.buildActivity(DetailsActivity::class.java,
            Intent().putExtra("id", id).putExtra("type", "movie")).get()
        val meta = Meta(JSONObject().put("id", id).put("type", "movie").put("name", "Theater Fixture")
            .put("releaseInfo", "2026").putOpt("runtime", runtime).put("imdbRating", "7.9")
            .put("description", "A film with an independent regional release and a saved streaming verdict.")
            .put("genres", JSONArray(listOf("Action", "Adventure", "Drama"))))
        val hero = FrameLayout(activity)
        val root = FrameLayout(activity).apply { setBackgroundColor(Screen.BASE); addView(hero, -1, -1) }
        setField(activity, "meta", meta)
        setField(activity, "certificate", "PG-13")
        setField(activity, "hero", hero)
        setField(activity, "root", root)
        setField(activity, "revealed", true)
        setField(activity, "titleBoxPx", -2) // the text title has settled, so the fixture needs no logo lookup
        setField(activity, "heroRatings", listOf("IMDb" to "7.9"))
        activity.setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, focused -> shadowOf(activity).setCurrentFocus(focused) }
        callInstanceMethod<Unit>(activity, "showHero", ClassParameter.from(Meta::class.java, meta),
            ClassParameter.from(Failure::class.java, null), ClassParameter.from(HeroFocusState::class.java, null))
        layout(root)
        return activity
    }

    private fun layout(root: View) {
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        root.measure(exact(1920), exact(1080))
        root.layout(0, 0, 1920, 1080)
        root.viewTreeObserver.dispatchOnPreDraw()
        root.measure(exact(1920), exact(1080))
        root.layout(0, 0, 1920, 1080)
    }

    private fun textViews(view: View): Sequence<TextView> = sequence {
        if (view is TextView) yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(textViews(view.getChildAt(i)))
    }

    private fun capture(root: View, scene: String) {
        val dir = java.lang.System.getProperty("voiceFrames") ?: return
        val bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir, "theater-$scene.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
    }

    private fun line(page: DetailsActivity): TextView = callInstanceMethod(page, "getEndsAt")

    private fun assertAccent(line: TextView, words: String, color: Int) {
        val text = line.text as Spanned
        val start = text.indexOf(words)
        assertTrue(words, start >= 0)
        assertTrue(words, text.getSpans(start, start + words.length, ForegroundColorSpan::class.java).any {
            it.foregroundColor == color && text.getSpanStart(it) == start && text.getSpanEnd(it) == start + words.length
        })
    }

    @Test fun compoundWeightsUseTheExistingFacesOnTheLegacyBranch() = compoundWeights(27)

    @Test fun compoundWeightsKeepTheModernTypefaceSpans() = compoundWeights(29)

    private fun compoundWeights(sdk: Int) {
        verdict(CinemaOnly.HIDDEN, days = 2, awaiting = true, opens = null)
        val page = page(100)
        val root: View = getField(page, "root")
        val top = line(page)
        val medium = page.mediumFace
        val semiBold = page.semiBoldFace
        val height = top.height

        fun scene(name: String): Spanned {
            top.text = "" // Rebind the same title state through the requested SDK branch.
            val runtimeSdk = Build.VERSION.SDK_INT
            setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
            try {
                callInstanceMethod<Unit>(page, "showEnds")
            } finally {
                setStaticField(Build.VERSION::class.java, "SDK_INT", runtimeSdk)
            }
            layout(root)
            assertSame(medium, top.typeface)
            assertEquals(height, top.height)
            assertEquals(1, top.lineCount)
            assertEquals(0, top.layout.getEllipsisCount(0))
            assertFalse(top.isFocusable)
            assertAccent(top, HomeStyle.SEP, Screen.TEXT_3)
            capture(root, "weights-$sdk-$name")
            return top.text as Spanned
        }

        val dated = scene("dated")
        val upcoming = "Upcoming"
        val releaseStart = upcoming.length + HomeStyle.SEP.length
        assertTrue(dated.toString(), dated.startsWith(upcoming + HomeStyle.SEP + "Out "))
        verdict(CinemaOnly.HIDDEN, awaiting = true, opens = null)
        page.verdictsChanged()
        val tbd = scene("tbd")
        assertEquals(upcoming + HomeStyle.SEP + "Release Date TBD", tbd.toString())
        assertEquals(0xCCF3D9B1.toInt(), top.currentTextColor)
        verdict(CinemaOnly.EARLY, days = 2)
        page.verdictsChanged()
        val clock = scene("clock")
        val clockEnd = clock.indexOf(HomeStyle.SEP)
        assertTrue(clock.toString(), clock.startsWith("Ends at "))
        assertEquals("In Theaters · Stream Available", clock.substring(clockEnd + HomeStyle.SEP.length))
        assertEquals("tnum", top.fontFeatureSettings)

        fun assertFaceRanges(text: Spanned, vararg ranges: Pair<Int, Int>) {
            val spans = text.getSpans(0, text.length, MetricAffectingSpan::class.java)
                .sortedBy { text.getSpanStart(it) }
            assertEquals(text.toString(), ranges.toList(), spans.map { text.getSpanStart(it) to text.getSpanEnd(it) })
            for (span in spans) {
                val measure = TextPaint(top.paint).apply { typeface = medium }
                val draw = TextPaint(measure)
                span.updateMeasureState(measure)
                span.updateDrawState(draw)
                assertSame(text.toString(), semiBold, measure.typeface)
                assertSame(text.toString(), semiBold, draw.typeface)
            }
        }

        assertFaceRanges(dated, 0 to upcoming.length, releaseStart to dated.length)
        assertFaceRanges(tbd, 0 to upcoming.length)
        val verdictRange = clockEnd + HomeStyle.SEP.length to clock.length
        if (sdk < 28) assertFaceRanges(clock, verdictRange)
        else assertFaceRanges(clock, "Ends at ".length to clockEnd, verdictRange)
    }

    @Test fun regionalDateOnlyChangeUpdatesTheSameClockSlotAndLeavesInfoInPlace() {
        verdict(CinemaOnly.HIDDEN, days = 5)
        val page = page(100)
        val root: View = getField(page, "root")
        val top = line(page)
        val column: View = getField(page, "heroColumn")
        val facts: View = getField(page, "heroMetadata")
        val primary: TextView = getField(page, "playButton")
        primary.isFocusableInTouchMode = true
        assertTrue(primary.requestFocus())
        val label = "In Theaters Only" + Screen.DOT + "Streaming in 5 Days"
        assertTrue(top.text.toString(), top.text.toString().startsWith("Ends at "))
        assertTrue(top.text.toString(), top.text.toString().endsWith(HomeStyle.SEP + label))
        assertAccent(top, label, Screen.TUNGSTEN)
        assertAccent(top, HomeStyle.SEP, Screen.TEXT_3)
        val factsTexts = textViews(facts).map { it.text.toString() }.toList()
        assertTrue(factsTexts.toString(), factsTexts.contains("2026" + HomeStyle.SEP + "Action" + HomeStyle.SEP + "2h 20m"))
        assertTrue(factsTexts.toString(), factsTexts.containsAll(listOf("PG-13", "7.9")))
        val title = (top.parent as ViewGroup).getChildAt(1)
        val titleTop = title.top
        val actionsTop = (primary.parent as View).top
        capture(root, "countdown-5-normal")

        callInstanceMethod<Unit>(page, "showInfo", ClassParameter.from(Boolean::class.javaPrimitiveType, false))
        val info: View = getField(page, "infoOverlay")
        val infoFacts = textViews(info).first { it.text.contains(label) }
        assertTrue(infoFacts.text.toString(), infoFacts.text.contains("Action / Adventure / Drama"))
        assertAccent(infoFacts, label, Screen.TUNGSTEN)
        val overlayFocus = page.currentFocus
        verdict(CinemaOnly.HIDDEN, days = 1)
        page.verdictsChanged()
        assertTrue(top.text.toString(), top.text.toString().endsWith("In Theaters Only" + Screen.DOT + "Streaming Tomorrow"))
        assertSame(overlayFocus, page.currentFocus)
        assertTrue(infoFacts.text.contains(label))
        assertSame(column, getField<View>(page, "heroColumn"))
        assertSame(primary, getField<View>(page, "playButton"))
        callInstanceMethod<Unit>(page, "hideInfo")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))

        verdict(CinemaOnly.HIDDEN, days = 0)
        page.verdictsChanged()
        assertTrue(top.text.toString(), top.text.toString().endsWith(Screen.DOT + "Streaming Today"))
        verdict(CinemaOnly.HIDDEN, days = 15)
        page.verdictsChanged()
        assertTrue(top.text.toString(), top.text.toString().contains(Screen.DOT + "Streaming "))
        assertFalse(top.text.toString(), top.text.contains("Streaming in"))
        verdict(CinemaOnly.EARLY, days = 15)
        page.verdictsChanged()
        assertTrue(top.text.toString(), top.text.toString().endsWith(HomeStyle.SEP + "In Theaters · Stream Available"))
        layout(root)
        capture(root, "available-with-clock-normal")

        verdict(CinemaOnly.OUT)
        page.verdictsChanged()
        layout(root)
        assertTrue(top.text.toString(), top.text.toString().startsWith("Ends at "))
        assertFalse(top.text.contains(HomeStyle.SEP))
        assertEquals(0f, top.shadowRadius, 0f)
        assertSame(primary, getField<View>(page, "playButton"))
        assertEquals(titleTop, title.top)
        assertEquals(actionsTop, (primary.parent as View).top)
        assertEquals(factsTexts, textViews(facts).map { it.text.toString() }.toList())
        capture(root, "ends-only-normal")
    }

    @Test fun lateVerdictTransitionsKeepTheSlotAndWarmUndatedReleaseAtBothSizes() {
        for (scale in listOf(100, 115)) {
            checks.clear()
            val page = page(scale, runtime = null)
            val root: View = getField(page, "root")
            val top = line(page)
            val height = top.height
            assertEquals(View.INVISIBLE, top.visibility)
            assertFalse(top.isFocusable)
            assertEquals((18 * top.resources.displayMetrics.density).toInt(), height)
            verdict(CinemaOnly.HIDDEN, awaiting = true, opens = null)
            page.verdictsChanged()
            layout(root)
            assertEquals("Upcoming" + HomeStyle.SEP + "Release Date TBD", top.text.toString())
            assertEquals(0xCCF3D9B1.toInt(), top.currentTextColor)
            assertAccent(top, "Upcoming", Screen.TUNGSTEN)
            assertAccent(top, HomeStyle.SEP, Screen.TEXT_3)
            assertEquals(1, top.lineCount)
            assertEquals(0, top.layout.getEllipsisCount(0))
            assertEquals(height, top.height)
            assertEquals("Notify Me", getField<TextView>(page, "playButton").text.toString())
            capture(root, "upcoming-tbd-$scale")

            verdict(CinemaOnly.HIDDEN, days = 2, awaiting = true)
            page.verdictsChanged()
            layout(root)
            assertTrue(top.text.toString(), top.text.toString().startsWith("In Theaters Only" + HomeStyle.SEP + "Out "))
            assertEquals("Notify Me", getField<TextView>(page, "playButton").text.toString())
            capture(root, "notify-digital-$scale")
            verdict(CinemaOnly.EARLY, days = 2, awaiting = true)
            page.verdictsChanged()
            layout(root)
            assertEquals("In Theaters · Stream Available", top.text.toString())
            assertEquals("Play", getField<TextView>(page, "playButton").text.toString())
            assertEquals(height, top.height)
            capture(root, "available-without-clock-$scale")
            verdict(CinemaOnly.OUT)
            page.verdictsChanged()
            layout(root)
            assertEquals("", top.text.toString())
            assertEquals(View.INVISIBLE, top.visibility)
            assertEquals(height, top.height)

            verdict(CinemaOnly.OPEN, awaiting = true)
            page.verdictsChanged()
            layout(root)
            assertEquals("Release Date TBD", top.text.toString())
            assertEquals(0xCCF3D9B1.toInt(), top.currentTextColor)
            assertEquals(0f, top.shadowRadius, 0f)
            verdict(CinemaOnly.HIDDEN, awaiting = true)
            page.verdictsChanged()
            layout(root)
            assertEquals("In Theaters Only" + HomeStyle.SEP + "Release Date TBD", top.text.toString())
            assertEquals(height, top.height)
            capture(root, "notify-tbd-$scale")
        }
    }

    @Test
    @Config(qualifiers = "ar-rSA-w960dp-h540dp-land-xhdpi")
    fun arabicLargeKeepsPhysicalLeftAndTheClockGroupReadsFirst() {
        System.putString(RuntimeEnvironment.getApplication().contentResolver, System.TIME_12_24, "24")
        verdict(CinemaOnly.HIDDEN, days = 14)
        val page = page(115)
        val top = line(page)
        val separator = top.text.indexOf(HomeStyle.SEP)
        assertTrue(top.text.toString(), separator > 0)
        assertTrue(top.text.contains('\u2066'))
        assertEquals(-1, top.layout.getParagraphDirection(0))
        assertTrue(top.layout.getPrimaryHorizontal(0) > top.layout.getPrimaryHorizontal(separator + HomeStyle.SEP.length))
        assertEquals(0, top.layout.getEllipsisCount(0))
        val root: View = getField(page, "root")
        val left = generateSequence<View>(top) { it.parent as? View }.takeWhile { it !== root }.sumOf { it.left }
        assertEquals((48 * top.resources.displayMetrics.density).toInt(), left)
        capture(root, "arabic-large")
    }
}
