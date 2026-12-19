package dev.alder

import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.Html
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.media3.common.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Subtitle re-flow keeps the file's italics on their characters; SubRip cues are Html.fromHtml of the lines joined by `<br>`. */
@RunWith(RobolectricTestRunner::class)
class CueReflowSpansTest {
    private val tv: (CharSequence, Int, Int) -> Float = { _, start, end -> (end - start) / 100f }

    private fun subrip(vararg lines: String) = Cue.Builder().setText(Html.fromHtml(lines.joinToString("<br>"), Html.FROM_HTML_MODE_LEGACY)).build().withViewerStyle()

    private fun italics(text: CharSequence) = (text as Spanned).let { s ->
        s.getSpans(0, s.length, StyleSpan::class.java).filter { it.style == Typeface.ITALIC }.map { s.subSequence(s.getSpanStart(it), s.getSpanEnd(it)).toString() }
    }

    @Test fun italicsOverAllThreeLinesStayOneSpanOverTheWhole() {
        val flowed = subrip("<i>He wins it", "for his brother David,", "for his father Fritz.</i>").reflowed(tv).text!!
        assertEquals("He wins it for his brother\nDavid, for his father Fritz.", flowed.toString())
        assertEquals(listOf("He wins it for his brother\nDavid, for his father Fritz."), italics(flowed))
    }

    @Test fun italicsPerLineKeepTheirWords() {
        val flowed = subrip("RING ANNOUNCER:", "<i>The Winner and new</i>", "<i>World Heavyweight Champion,</i>").reflowed(tv).text!!
        assertEquals("RING ANNOUNCER:\nThe Winner and new World Heavyweight Champion,", flowed.toString())
        assertEquals(listOf("The Winner and new", "World Heavyweight Champion,"), italics(flowed).sorted())
    }

    @Test fun anImageCueIsLeftAlone() {
        val cue = Cue.Builder().setBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)).build()
        assertSame(cue, cue.reflowed(tv))
    }
}
