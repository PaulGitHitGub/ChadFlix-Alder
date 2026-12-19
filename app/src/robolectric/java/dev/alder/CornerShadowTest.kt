package dev.alder

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Label gate step 5, A: on pale art a faint hard-edged box showed behind "Stream Available". Each corner line's 8 dp text
 * shadow was cut off at the line's own box. The corner is drawn here, with its two lines, on a pale background; along the
 * outline of the second line's box no step of 2 levels or more may show (it was 15 to 20 with the shadow cut). With -PvoiceFrames=dir: corner-shadow.png.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class, qualifiers = "en-rUS-w960dp-h540dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CornerShadowTest {
    @Test fun theCornerLinesShadowsAreNotCutAtTheirBoxes() {
        val host = Robolectric.buildActivity(NotifyProbeTest.TestScreen::class.java).setup().get()
        val content = host.findViewById<FrameLayout>(android.R.id.content)
        content.setBackgroundColor(0xFFC8C8C8.toInt()) // pale sky
        val width = 304
        val corner = host.cornerTime(456, width - host.dp(16), 88, showEnd = true)
        content.addView(corner, FrameLayout.LayoutParams(456, host.dp(88)).apply { leftMargin = 400; topMargin = 200 })
        (corner.getChildAt(0) as TextView).text = host.getString(R.string.notify_in_theaters)
        (corner.getChildAt(1) as TextView).apply { text = host.getString(R.string.stream_available); setTextColor(Screen.TUNGSTEN) }
        corner.visibility = View.VISIBLE
        shadowOf(Looper.getMainLooper()).idle()
        val frame = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        host.window.decorView.draw(Canvas(frame))
        System.getProperty("voiceFrames")?.let { dir ->
            File(dir).mkdirs()
            File(dir, "corner-shadow.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        val line = corner.getChildAt(1)
        val at = IntArray(2).also(line::getLocationInWindow)
        val left = at[0]; val top = at[1]; val right = left + line.width; val bottom = top + line.height
        fun grey(x: Int, y: Int) = frame.getPixel(x, y).let { (Color.red(it) * 299 + Color.green(it) * 587 + Color.blue(it) * 114) / 1000 }
        // A step across the outline: how much more the picture changes from just inside the box to just outside than it does
        // one pixel either side (a soft shadow and the shade change smoothly; a cut shows as a jump). Each is the mean along
        // the edge, as the eye sees it: the rendered gradient is dithered a few levels from pixel to pixel. Under the line
        // (no lettering reaches its foot), and beside its end below the lettering.
        fun row(y: Int) = (left until right).map { grey(it, y) }.average()
        fun column(x: Int) = (bottom - 6 until bottom).map { grey(x, it) }.average()
        fun jump(a: Double, b: Double, c: Double, d: Double) = kotlin.math.abs((c - b) - ((b - a) + (d - c)) / 2)
        val under = jump(row(bottom - 2), row(bottom - 1), row(bottom), row(bottom + 1))
        val beside = jump(column(right - 2), column(right - 1), column(right), column(right + 1))
        assertTrue("a step of $under levels under the line, $beside beside its end", under < 2 && beside < 2)
    }
}
