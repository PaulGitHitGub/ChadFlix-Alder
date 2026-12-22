package dev.alder

import android.app.Application
import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.time.LocalDate

/** A film waiting in Notify Me: its scheduled checks, and the one its title page starts on turning to Play. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotifyTurnedToPlayTest : NotifyAddonFixture() {
    private val today = LocalDate.now().toEpochDay()
    private val both = listOf("FLUX", "BYNDR")
    private fun saved() = store().list!!.films[0]

    @Test fun noSourceNoAlertThenExactlyOneAlsoAfterARestart() {
        profile("Alice", "ka")
        groups["ka"] = emptyList()
        film()
        assertEquals(false, visit())
        groups["ka"] = both
        assertEquals(false, visit()) // not due yet
        age(25 * H)
        assertTrue(visit())
        restart()
        age(25 * H)
        assertEquals(false, visit())
        assertEquals(1, NotifyLog.read(store()).size)
    }

    @Test fun anAddOnErrorStaysQuietAndTheAlertComesLater() {
        profile("Alice", "ka")
        groups["ka"] = null
        film()
        assertEquals(false, visit())
        assertEquals(false, saved().ready)
        groups["ka"] = both
        age(25 * H)
        assertTrue(visit())
    }

    /** Home and the title page read the add-ons again while a check runs; it used to end there without a word. */
    @Test fun readingTheSameAddOnsAgainDoesNotEndTheCheck() {
        profile("Alice", "ka")
        groups["ka"] = both
        film()
        Stremio.addons("ka")
        whileAsked = { Stremio.addons("ka", refresh = true) }
        assertTrue(visit())
        assertEquals(1, asked.size)
        assertTrue(saved().ready)
    }

    @Test fun otherAddOnsDoEndTheCheck() {
        profile("Alice", "ka")
        groups["ka"] = both
        film()
        Stremio.addons("ka")
        whileAsked = { installed = 2; Stremio.addons("ka", refresh = true) }
        assertEquals(false, visit())
        assertEquals(false, saved().ready)
    }

    private fun slate(slated: Boolean) {
        ReflectionHelpers.getField<MutableMap<String, CinemaOnly.Slate>>(CinemaOnly, "slates")["tt1"] =
            CinemaOnly.Slate(slated, if (slated) today + 30 else null, today - 10)
    }

    /** The film's title page, told its dates: the buttons follow, as when its verdict arrives. */
    private fun titlePage() {
        val page = Robolectric.buildActivity(DetailsActivity::class.java, Intent().putExtra("id", "tt1").putExtra("type", "movie")).setup().get()
        idle(200)
        page.verdictsChanged()
        idle(50)
        await("active")
        idle(50)
    }

    private fun waiting() {
        profile("Alice", "ka")
        groups["ka"] = emptyList()
        film()
        slate(true)
        visit() // just checked: a check asked by hand would wait 15 minutes
        groups["ka"] = both
    }

    @Test fun turningToPlayAsksOnceAndTheAlertIsInNotifications() {
        waiting()
        titlePage() // still Notify Me
        assertEquals(1, asked.size)
        slate(false)
        titlePage()
        assertEquals(2, asked.size)
        assertTrue(saved().ready)
        assertEquals(1, NotifyLog.read(store()).size)
    }

    @Test fun noRepeatOnLaterVisitsOrAfterARestart() {
        waiting()
        groups["ka"] = emptyList()
        slate(false)
        titlePage()
        assertEquals(2, asked.size)
        age(1 * H)
        titlePage()
        restart()
        slate(false)
        titlePage()
        assertEquals(2, asked.size)
    }

    @Test fun theOtherProfileIsLeftAlone() {
        profile("Bob", "kb")
        film()
        groups["kb"] = both
        waiting()
        slate(false)
        titlePage()
        assertEquals(listOf("/ka/stream/movie/tt1.json", "/ka/stream/movie/tt1.json"), asked.toList())
    }
}
