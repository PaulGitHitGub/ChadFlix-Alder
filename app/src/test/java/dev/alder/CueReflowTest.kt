package dev.alder

import androidx.media3.common.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Subtitle re-flow on real cue shapes (subs-reflow-20261219 samples), every character as wide as the others. */
class CueReflowTest {
    /** A line of [chars] characters. */
    private fun line(chars: Int): (CharSequence, Int, Int) -> Float = { _, start, end -> (end - start) / chars.toFloat() }
    private val tv = line(100) // about what one line holds at Small on a 1.85 film at 1080p (cause.md)

    @Test fun threeLinesBecomeTwoBalancedOnes() {
        assertEquals("He wins it for his brother\nDavid, for his father Fritz.",
            reflowedText("He wins it\nfor his brother David,\nfor his father Fritz.", tv))
        // The same at a 42-character line: both halves fit it.
        assertEquals("He wins it for his brother\nDavid, for his father Fritz.",
            reflowedText("He wins it\nfor his brother David,\nfor his father Fritz.", line(42)))
    }

    @Test fun onATieTheBottomLineIsTheLongerOne() = assertEquals("I see\nit, I see", reflowedText("I see\nit,\nI see", tv))

    @Test fun dialogueDashesKeepTheFilesBreaks() {
        assertNull(reflowedText("-Hey.\n-What?\n-Nothing.", tv))
        assertNull(reflowedText("Get him out of here,\n- What?\nNow.", tv))
        assertNull(reflowedText("Get him out of here,\nnow, I said\n– Fine.", tv))
        assertNull(reflowedText("Get him out of here,\nnow, I said\n—Fine.", tv))
        // A dash on the first line only is one speaker.
        assertEquals("-He wins it for his\nbrother, for his father.", reflowedText("-He wins it\nfor his brother,\nfor his father.", tv))
    }

    @Test fun aSpeakerLabelStaysLineOneAndTheRestJoins() {
        val cue = "RING ANNOUNCER:\nThe Winner and new\nWorld Heavyweight Champion,"
        assertEquals("RING ANNOUNCER:\nThe Winner and new World Heavyweight Champion,", reflowedText(cue, tv))
        assertNull(reflowedText(cue, line(42))) // 46 characters don't fit one line: the file's breaks stay
        assertEquals("BILL\nYou go on out there and win it.", reflowedText("BILL\nYou go on out there\nand win it.", tv))
        assertEquals("PAM (ON PHONE):\nOkay, baby, stay with me. Okay?", reflowedText("PAM (ON PHONE):\nOkay, baby, stay with me.\nOkay?", tv))
        assertEquals("TANIA: (GASPS)\nAre these the boys? They're so cute.", reflowedText("TANIA: (GASPS)\nAre these the boys?\nThey're so cute.", tv))
        // All-capitals dialogue is no label: the lines balance.
        assertEquals("HE WINS IT FOR HIS BROTHER\nDAVID, FOR HIS FATHER FRITZ.", reflowedText("HE WINS IT\nFOR HIS BROTHER DAVID,\nFOR HIS FATHER FRITZ.", tv))
    }

    @Test fun aCueThatNeedsThreeLinesKeepsTheFilesBreaks() =
        assertNull(reflowedText("Ladies and gentlemen, welcome to the\nSportatorium for tonight's main event,\nthe world heavyweight title.", line(42)))

    @Test fun oneAndTwoLineCuesAreLeftAlone() {
        assertNull(reflowedText("Here's Flair, to the ropes.", tv))
        assertNull(reflowedText("Here's Flair, to the ropes.\nWants to toss Kerry, but...", tv))
        val one = Cue.Builder().setText("Here's Flair, to the ropes.").build()
        val two = Cue.Builder().setText("Here's Flair, to the ropes.\nWants to toss Kerry, but...").build()
        assertSame(one, one.reflowed(tv))
        assertSame(two, two.reflowed(tv))
    }

    @Test fun textWithoutSpacesKeepsItsBreaks() = assertNull(reflowedText("我不知道\n你在说什么\n真的吗", tv))

    @Test fun breaksBecomeSpacesInPlaceSoSpansKeepTheirCharacters() {
        // ironclaw-3: italics per line, "RING ANNOUNCER:" upright. Same length, only the breaks changed: a span over [a, b) still covers the same words.
        val file = "RING ANNOUNCER:\nThe Winner and new\nWorld Heavyweight Champion,"
        val flowed = requireNotNull(reflowedText(file, tv))
        assertEquals(file.length, flowed.length)
        for (i in file.indices) if (file[i] != '\n') assertEquals(file[i], flowed[i])
        assertEquals("World Heavyweight Champion,", flowed.substring(file.lastIndexOf('\n') + 1))
    }

    @Test fun aPlainThreeLineCueReflowsAndOnlyItsText() {
        val cue = Cue.Builder().setText("He wins it\nfor his brother David,\nfor his father Fritz.").setTextSize(0.05f, Cue.TEXT_SIZE_TYPE_FRACTIONAL)
            .setLineAnchor(Cue.ANCHOR_TYPE_END).build()
        val flowed = cue.reflowed(tv)
        assertEquals("He wins it for his brother\nDavid, for his father Fritz.", flowed.text.toString())
        assertEquals(0.05f, flowed.textSize)
        assertEquals(Cue.ANCHOR_TYPE_END, flowed.lineAnchor)
        assertEquals(Cue.DIMEN_UNSET, flowed.line)
    }

    @Test fun placedVerticalOrUnmeasuredCuesAreLeftAlone() {
        val text = "He wins it\nfor his brother David,\nfor his father Fritz."
        val cues = listOf(
            Cue.Builder().setText(text).setLine(0.05f, Cue.LINE_TYPE_FRACTION).build(), // {\an8}
            Cue.Builder().setText(text).setLine(-3f, Cue.LINE_TYPE_NUMBER).build(), // VTT line:
            Cue.Builder().setText(text).setPosition(0.3f).build(), // \pos
            Cue.Builder().setText(text).setSize(0.5f).build(), // VTT size:
            Cue.Builder().setText(text).setVerticalType(Cue.VERTICAL_TYPE_RL).build())
        for (cue in cues) assertSame(cue, cue.reflowed(tv))
        val plain = Cue.Builder().setText(text).build()
        assertSame(plain, plain.reflowed(null)) // no captions placed yet
    }
}
