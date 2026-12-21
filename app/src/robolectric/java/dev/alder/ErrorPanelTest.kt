package dev.alder

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ErrorPanelTest {
    class Host : Screen() {
        fun panel(message: String, retry: () -> Unit) = failed(message, retry)
    }

    @Test fun sourceErrorsNeverExposeHttpStatus() {
        val controller = Robolectric.buildActivity(StreamsActivity::class.java)
        val host = controller.get()
        val method = StreamsActivity::class.java.getDeclaredMethod("getSourceWords")
        method.isAccessible = true
        val words = method.invoke(host) as SourceWords
        for (code in listOf(400, 401, 404, 408, 429, 500)) {
            val reason = words.reason(HttpError(code))
            assertFalse(reason.contains("HTTP") || reason.contains(code.toString()))
            assertEquals(host.getString(failureOf(HttpError(code)).message), reason)
        }
    }

    @Test fun normal() = checkPanel(100)
    @Test fun large() = checkPanel(115)

    private fun checkPanel(scale: Int) {
        for (language in listOf("en", "de", "es", "fr", "it", "pt", "ar", "hi")) {
            exercise(scale, language)
        }
    }

    private fun exercise(scale: Int, language: String) {
        android.app.Instrumentation().setInTouchMode(false)
        RuntimeEnvironment.getApplication().getSharedPreferences("settings", 0).edit()
            .putString("appLanguage", language).putInt("uiScale", scale).commit()
        val controller = Robolectric.buildActivity(Host::class.java).setup()
        val host = controller.get()
        try {
            for (failure in Failure.values()) {
                val message = host.failureMessage(R.string.library_load_failed, failure)
                assertEquals(listOf(host.getString(R.string.library_load_failed), host.getString(failure.advice)), message.lines())
            }
            val message = host.failureMessage(R.string.library_load_failed, failureOf(java.net.UnknownHostException("private")))
            assertEquals(language, host.resources.configuration.locales[0].language)
            if (language == "en") assertEquals("Couldn't Load Your Stremio Library\nCheck your connection and try again.", message)
            var clicks = 0
            val card = host.panel(message) { clicks++ }
            host.setContentView(card)
            val button = card.getChildAt(1) as TextView
            assertTrue(button.isFocusable)
            assertEquals(message, (card.getChildAt(0) as TextView).text.toString())
            card.measure(View.MeasureSpec.makeMeasureSpec(1050, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
            card.layout(0, 0, card.measuredWidth, card.measuredHeight)
            assertTrue(button.bottom <= card.height)
            assertTrue(button.requestFocus())
            assertEquals(0, clicks)
            assertTrue(button.performClick())
            assertEquals(1, clicks)
            System.getProperty("voiceFrames")?.let { dir ->
                val image = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
                image.eraseColor(0xff171311.toInt())
                card.draw(Canvas(image))
                File(dir, "library-$language-$scale.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
