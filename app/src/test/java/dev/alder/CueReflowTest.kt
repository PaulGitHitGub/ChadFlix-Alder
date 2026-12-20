package dev.alder

import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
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
        assertNull(reflowedText("Get him out of here,\n\t– Fine.\nNow.", tv))
        assertNull(reflowedText("Get him out of here,\nnow, I said\n– Fine.", tv))
        assertNull(reflowedText("Get him out of here,\nnow, I said\n—Fine.", tv))
        for (dash in "―‒‐‑") assertNull(reflowedText("Get him out of here,\nnow, I said\n${dash}Fine.", tv))
    }

    @Test fun dialogueDashOnOnlyTheFirstLineKeepsTheFilesBreaks() {
        assertNull(reflowedText("- Congratulations, son.\nYou did well.\nThanks, Pop.", tv))
        assertNull(reflowedText("  – Congratulations, son.\nYou did well.\nThanks, Pop.", tv))
        assertNull(reflowedText("-He wins it\nfor his brother,\nfor his father.", tv))
    }

    @Test fun songLyricsKeepTheFilesBreaks() {
        assertNull(reflowedText("♪ Oh, the ring is calling\nand the boys\ncome home", tv))
        assertNull(reflowedText("# Oh, the ring is calling\nand the boys\ncome home", tv))
        assertNull(reflowedText("Oh, the ring is calling\nand the boys\n\u2003♪ come home", tv))
        assertNull(reflowedText("♪ Oh, the ring is calling\n♪ and the boys\n♪ come home ♪", tv))
        assertNull(reflowedText("# Oh, the ring is calling\n# and the boys\n# come home #", tv))
    }

    @Test fun aBlankLineKeepsTheFilesBreaks() {
        assertNull(reflowedText("   \nHe wins it\nfor his brother.", tv))
        assertNull(reflowedText("He wins it\nfor his brother.\n\t\u00a0", tv))
        assertNull(reflowedText("He wins it\n\nfor his father Fritz.", tv))
        assertNull(reflowedText("He wins it\nfor his brother David,\n", tv))
        assertNull(reflowedText("\nHe wins it\nfor his father Fritz.", tv))
        assertNull(reflowedText("He wins it\n  \nfor his father Fritz.", tv))
        assertNull(reflowedText("He wins it\nfor his brother David,\n  ", tv))
    }

    @Test fun noLineStartsOrEndsWithASpace() {
        // ASS "Hello \N" and sloppy SRT: a space before each break; neither space of a pair takes the break, so the next best one does.
        val flowed = requireNotNull(reflowedText("He wins it \nfor his brother \nDavid, for his father Fritz.", tv))
        assertEquals("He wins it  for his brother  David,\nfor his father Fritz.", flowed)
        for (line in flowed.split('\n')) assertEquals(line.trim(), line)
    }

    @Test fun aLineMayFillOnlyNineTenthsOfThePaintersLine() {
        assertNull(reflowedText(threeLines, line(28))) // the best halves, 26 and 28 characters, fill 0.93 and 1.0
        assertEquals(twoLines, reflowedText(threeLines, line(32))) // 0.81 and 0.88
        assertNull(reflowedText("BILL:\nYou go on out there\nand win it.", line(32))) // 31 characters: 0.97 of the line
        assertEquals("BILL:\nYou go on out there and win it.", reflowedText("BILL:\nYou go on out there\nand win it.", line(35)))
    }

    @Test fun aLabelWithoutAColonKeepsTheFilesBreaks() {
        assertNull(reflowedText("RING ANNOUNCER\nWelcome to the stadium\nladies and gentlemen.", tv))
        assertNull(reflowedText("BILL\nYou go on out there\nand win it.", tv))
    }

    @Test fun theLabelItselfMustFit() {
        val cue = "RING ANNOUNCER:\nGo\nnow."
        assertNull(reflowedText(cue, line(12)))
        assertNull(reflowedText(cue, line(16)))
        assertEquals("RING ANNOUNCER:\nGo now.", reflowedText(cue, line(17)))
    }

    @Test fun aSpeakerLabelStaysLineOneAndTheRestJoins() {
        val cue = "RING ANNOUNCER:\nThe Winner and new\nWorld Heavyweight Champion,"
        assertEquals("RING ANNOUNCER:\nThe Winner and new World Heavyweight Champion,", reflowedText(cue, tv))
        assertNull(reflowedText(cue, line(42))) // 46 characters don't fit one line: the file's breaks stay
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
        assertSame(plain, CaptionCues().display(listOf(plain), 0, null).single()) // no captions placed yet
    }

    private val threeLines = "He wins it\nfor his brother David,\nfor his father Fritz."
    private val twoLines = "He wins it for his brother\nDavid, for his father Fritz."

    @Test fun openingAndClosingTheReactTrayRemeasuresTheSameCurrentCue() {
        val file = "We reached town,\nmet her brother,\nthen went home."
        val group = CueGroup(listOf(Cue.Builder().setText(file).build()), 123)
        lateinit var current: CueGroup
        ViewerTextOutput { current = it }.onCues(group)
        val captions = CaptionCues()
        val flowed = "We reached town, met her\nbrother, then went home."
        assertEquals(flowed, captions.display(current.cues, 0, line(36)).single().text.toString())
        assertEquals(flowed, captions.current(current.cues).single().text.toString())
        assertSame(current.cues, captions.display(current.cues, 0, line(23)))
        assertEquals(file, captions.current(current.cues).single().text.toString())
        assertEquals(flowed, captions.display(current.cues, 0, line(36)).single().text.toString())
        assertEquals(file, current.cues.single().text.toString())
        assertEquals(123L, current.presentationTimeUs)
    }

    @Test fun prewarmingAnotherPlayerDoesNotShareOrClearTheFirstMeasure() {
        val group = CueGroup(listOf(Cue.Builder().setText(threeLines).build()), 0)
        val first = CaptionCues()
        val next = CaptionCues()
        assertEquals(twoLines, first.display(group.cues, 0, tv).single().text.toString())
        assertSame(group.cues, next.current(group.cues))
        assertSame(group.cues, next.display(group.cues, 0, null))
        assertSame(group.cues, next.display(group.cues, 0, line(28)))
        assertEquals(twoLines, first.current(group.cues).single().text.toString())
    }

    /**
     * As Media3 1.9's WebVTT parser builds a cue ([position], its anchor and the size it derives, line number −1 when the file sets none),
     * then the output's [withViewerStyle] ([stacked]: a −2 is up too). `align:start` derives 0.5, START, size 0.5 (bytecode).
     */
    private fun webvtt(position: Float = 0.5f, anchor: Int = Cue.ANCHOR_TYPE_MIDDLE, size: Float = 1f, stacked: Boolean = false) =
        Cue.Builder().setText(threeLines).setPosition(position).setPositionAnchor(anchor).setSize(size).setLine(-1f, Cue.LINE_TYPE_NUMBER)
            .setLineAnchor(Cue.ANCHOR_TYPE_START).build().withViewerStyle(stacked)

    /** As Media3 1.9's SSA parser builds a cue: default line and position for the alignment, or `\pos` as fractions of PlayRes. */
    private fun ssa(position: Float, positionAnchor: Int, line: Float, lineAnchor: Int) = Cue.Builder().setText(threeLines)
        .setPosition(position).setPositionAnchor(positionAnchor).setLine(line, Cue.LINE_TYPE_FRACTION).setLineAnchor(lineAnchor).build()
        .withViewerStyle()

    @Test fun anUnplacedWebvttCueReflowsAndKeepsItsBox() {
        val flowed = webvtt().reflowed(tv)
        assertEquals(twoLines, flowed.text.toString())
        assertEquals(0.5f, flowed.position)
        assertEquals(Cue.ANCHOR_TYPE_MIDDLE, flowed.positionAnchor)
        assertEquals(1f, flowed.size)
    }

    @Test fun aWebvttCueTheFilePlacesStays() {
        for (cue in listOf(webvtt(size = 0.5f), // size:50%
            webvtt(position = 0.2f, size = 0.4f), // position:20% (the size Media3 derives for it)
            webvtt(anchor = Cue.ANCHOR_TYPE_START, size = 0.5f), // align:start
            webvtt(stacked = true))) // under a second cue: it keeps its −1 line
            assertSame(cue, cue.reflowed(tv))
    }

    @Test fun aDefaultSsaCueReflowsAndKeepsItsBox() {
        val flowed = ssa(0.5f, Cue.ANCHOR_TYPE_MIDDLE, 0.95f, Cue.ANCHOR_TYPE_END).reflowed(tv) // \an2, no \pos
        assertEquals(twoLines, flowed.text.toString())
        assertEquals(0.5f, flowed.position)
        assertEquals(Cue.DIMEN_UNSET, flowed.line)
    }

    @Test fun anSsaCueTheFilePlacesStays() {
        for (cue in listOf(ssa(0.5f, Cue.ANCHOR_TYPE_MIDDLE, 0.05f, Cue.ANCHOR_TYPE_START), // \an8
            ssa(0.5f, Cue.ANCHOR_TYPE_MIDDLE, 0.5f, Cue.ANCHOR_TYPE_MIDDLE), // \an5
            ssa(0.05f, Cue.ANCHOR_TYPE_START, 0.95f, Cue.ANCHOR_TYPE_END), // \an1
            ssa(320 / 1920f, Cue.ANCHOR_TYPE_MIDDLE, 600 / 1080f, Cue.ANCHOR_TYPE_END), // \pos(320,600)
            ssa(0.5f, Cue.ANCHOR_TYPE_MIDDLE, 540 / 1080f, Cue.ANCHOR_TYPE_END))) // \pos(960,540): centred, but its own line
            assertSame(cue, cue.reflowed(tv))
    }
}
