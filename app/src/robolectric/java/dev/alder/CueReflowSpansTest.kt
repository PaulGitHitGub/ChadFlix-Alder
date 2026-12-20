package dev.alder

import android.graphics.Bitmap
import android.graphics.Typeface
import android.text.Html
import android.text.Layout
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.extractor.text.webvtt.WebvttParser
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

    @Test fun overlappingGroupsKeepTheirSideThroughChatChangesUntilEveryCueIsNew() {
        val captions = CaptionCues()
        val a = subrip("<i>We reached town,</i>", "met her brother,", "then went home.")
        val b = subrip("A second voice")
        val c = subrip("He wins it", "for his brother David,", "for his father Fritz.")
        var side = 0
        lateinit var lines: List<Cue>
        val output = ViewerTextOutput { lines = captions.display(it.cues, side, tv) }
        output.onCues(CueGroup(listOf(a), 0))
        val wide = "We reached town, met her\nbrother, then went home."
        assertEquals(wide, lines.first().text.toString())
        side = -1
        output.onCues(CueGroup(listOf(a, b), 1))
        assertEquals(0, captions.beside)
        assertEquals(wide, lines.first().text.toString())
        output.onCues(CueGroup(listOf(c), 2))
        assertEquals(-1, captions.beside)
        assertEquals(c.text.toString(), lines.first().text.toString())
        side = 0
        output.onCues(CueGroup(listOf(c, b), 3))
        assertEquals(-1, captions.beside)
        assertEquals(c.text.toString(), lines.first().text.toString())
        output.onCues(CueGroup(listOf(a), 4))
        assertEquals(0, captions.beside)
        assertEquals(wide, lines.first().text.toString())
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

    @Test fun aFullWidthWebvttBoxKeepsNonCentredTextAsPlaced() {
        val data = ("WEBVTT\n\n00:00:01.000 --> 00:00:04.000 align:start position:50%,center size:100%\n" +
            "He wins it\nfor his brother David,\nfor his father Fritz.\n\n").toByteArray()
        val cue = WebvttParser().parseToLegacySubtitle(data, 0, data.size).getCues(1_000_000).single().withViewerStyle()
        assertEquals(Layout.Alignment.ALIGN_NORMAL, cue.textAlignment)
        assertEquals(Cue.DIMEN_UNSET, cue.line)
        assertEquals(0.5f, cue.position)
        assertEquals(Cue.ANCHOR_TYPE_MIDDLE, cue.positionAnchor)
        assertEquals(1f, cue.size)
        assertSame(cue, cue.reflowed(tv))
        assertEquals("He wins it for his brother\nDavid, for his father Fritz.",
            cue.buildUpon().setTextAlignment(Layout.Alignment.ALIGN_CENTER).build().reflowed(tv).text.toString())
    }

    @Test fun anImageCueIsLeftAlone() {
        val cue = Cue.Builder().setBitmap(Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)).build()
        assertSame(cue, cue.reflowed(tv))
    }
}
