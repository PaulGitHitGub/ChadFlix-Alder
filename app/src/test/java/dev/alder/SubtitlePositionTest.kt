package dev.alder

import androidx.media3.common.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Subtitle Position on a 1920 × 1080 TV at 2 px a dp: a 7 dp margin is 14 px, the 40 dp least bar 80 px. */
class SubtitlePositionTest {
    /** A letterboxed picture ending at [picBottom], with equal bars and a synthetic two-line block. */
    private fun place(position: String, picBottom: Int, controlsUp: Boolean = false, twoLines: Int = 100) =
        captionPlace(position, controlsUp, 1080, picBottom, 2 * picBottom - 1080, twoLines, CAPTION_BAR_MARGIN * 2, CAPTION_MIN_BAR * 2)

    @Test fun smallAndMediumFitThePreviewAndThePlayerWithAndroidsDefaultFont() {
        // TextPaint.fontMetricsInt at 1920 / 2.39 picture height, measured with Android 10 native graphics.
        val heights = mapOf(80 to 87, 100 to 108, 130 to 141, 160 to 173)
        assertEquals(listOf(80, 100), SUBTITLE_SIZES.filter { previewPlace("bar", heights.getValue(it)).inBar })
        for (height in heights.values) {
            val preview = previewPlace("bar", height).inBar
            assertEquals(preview, place("bar", 942, twoLines = height).inBar) // 1920 × 804
            assertEquals(preview, place("bar", 940, twoLines = height).inBar) // 1920 × 800
        }
        assertTrue(previewPlace("bar", 110).inBar)
        assertFalse(previewPlace("bar", 111).inBar)
    }

    @Test fun unavailableBlackBarDropsOutOfBothMenusAndReadsAsLow() {
        val picture = listOf("low", "standard", "high", "highest")
        val values = (picture + "bar").map { it to it }
        assertEquals(values, positionOptions(values, true))
        assertEquals(picture, positionOptions(values, false).map { it.first })
        assertEquals("low", nextPosition("highest", false))
        assertEquals("bar", nextPosition("highest", true))
        assertEquals("bar", positionForSize("bar", true))
        assertEquals("low", positionForSize("bar", false))
        assertEquals(picture, picture.map { positionForSize(it, false) })
    }

    @Test fun blackBarCentresOnTheBottomBarWhenTwoLinesFit() {
        val p = place("bar", 942) // 2.39:1: 804 px of picture, 138 px bars, 110 px of room inside the margins
        assertTrue(p.inBar)
        assertEquals(942 + 69f, p.fraction * (1080 - 14), 0.5f) // the cue's middle, in the whole player less its margin
        assertTrue(place("bar", 942, twoLines = 110).inBar) // exactly the room
        assertFalse(place("bar", 942, twoLines = 111).inBar)
    }

    /** Large: one 65 px line would fit the 110 px, two don't, so every cue of the video sits in the picture, 7 dp above the edge. */
    @Test fun whenOnlyOneLineFitsTheBarEveryCueGoesInThePicture() {
        val p = place("bar", 942, twoLines = 130)
        assertFalse(p.inBar)
        assertEquals(942 - 14f, 942 - p.fraction * 804, 0.5f) // the block's bottom
    }

    @Test fun whenNoLineFitsTheBarEveryCueGoesInThePicture() =
        assertEquals(place("bar", 942, twoLines = 130), place("bar", 942, twoLines = 200))

    @Test fun aBarUnder40DpIsNoBar() {
        assertEquals(CaptionPlace(false, 0.08f), place("bar", 1059)) // 1.85:1: 21 px bars
        assertEquals(CaptionPlace(false, 0.08f), place("bar", 1020)) // 2.0:1: 60 px bars
        assertTrue(place("bar", 1000, twoLines = 52).inBar) // exactly 40 dp is a bar
    }

    /** 16:9, and 4:3 pillarbox too: its bars are at the sides, so the picture's bottom is the player's. */
    @Test fun noBottomBarIsStandard() = assertEquals(CaptionPlace(false, 0.08f), place("bar", 1080))

    @Test fun theControlsLiftEveryStepAboveTheSeekBar() {
        for (position in SUBTITLE_POSITIONS) {
            assertEquals(CaptionPlace(false, CONTROLS_CAPTION_PADDING), place(position, 942, controlsUp = true))
            assertEquals(CaptionPlace(false, CONTROLS_CAPTION_PADDING), place(position, 1080, controlsUp = true))
        }
    }

    @Test fun stepsSitInThePictureEvenWithABar() {
        assertEquals(CaptionPlace(false, 0.04f), place("low", 942))
        assertEquals(CaptionPlace(false, 0.08f), place("standard", 942))
        assertEquals(CaptionPlace(false, 0.16f), place("high", 1080))
        assertEquals(CaptionPlace(false, 0.28f), place("highest", 1080))
        assertEquals(CaptionPlace(false, 0.08f), place("something old", 942))
    }

    /** In the picture a block's bottom never goes below the picture's edge, so it never hangs into the bar. */
    @Test fun inThePictureTheBlockNeverCrossesTheEdge() {
        for (position in SUBTITLE_POSITIONS) for (twoLines in listOf(100, 200)) {
            val p = place(position, 942, twoLines = twoLines)
            if (!p.inBar) assertTrue("$position $twoLines", 942 - p.fraction * 804 <= 942 - 14)
        }
    }

    /** The player's Position row: a Black Bar the video can't use shows where its subtitles really go, and stepping skips it. */
    @Test fun withoutABarToUseTheRowShowsTheRealPlaceAndSkipsBlackBar() {
        assertEquals("bar", positionShown("bar", place("bar", 942)))
        assertEquals("standard", positionShown("bar", place("bar", 1080))) // 16:9: no bar
        assertEquals("standard", positionShown("bar", place("bar", 1059))) // a bar under 40 dp
        assertEquals("low", positionShown("bar", place("bar", 942, twoLines = 130))) // too big: 7 dp above the edge, nearest Low
        assertEquals("high", positionShown("high", place("high", 1080)))
        assertEquals(listOf("standard", "high", "highest", "low"), listOf("low", "standard", "high", "highest").map { nextPosition(it, false) })
        assertEquals(listOf("low", "standard", "high", "highest", "bar"), SUBTITLE_POSITIONS.map { nextPosition(it, true) })
    }

    @Test fun theSampleBreaksInTwoLines() {
        assertEquals("Your subtitles\nwill look like this.", twoLines("Your subtitles will look like this."))
        assertEquals("So sehen deine\nUntertitel aus.", twoLines("So sehen deine Untertitel aus."))
        assertEquals("字幕", twoLines("字幕"))
    }

    // Cues whose line the parser chose follow the setting; cues the file places keep their place.
    private fun cue(line: Float, type: Int, anchor: Int = Cue.TYPE_UNSET) =
        Cue.Builder().setText("Hello").setLine(line, type).setLineAnchor(anchor).setPosition(0.5f).build()

    @Test fun aWebvttDefaultCueFollowsTheSetting() {
        val vtt = cue(-1f, Cue.LINE_TYPE_NUMBER)
        assertEquals(Cue.DIMEN_UNSET, vtt.withViewerStyle().line)
        assertEquals(0.5f, vtt.withViewerStyle().position) // only the line goes
    }

    @Test fun stackedWebvttCuesKeepTheirLinesSoTheyDontOverlap() {
        val bottom = cue(-1f, Cue.LINE_TYPE_NUMBER)
        val above = cue(-2f, Cue.LINE_TYPE_NUMBER)
        val stacked = stackedWebvtt(listOf(bottom, above))
        assertTrue(stacked)
        assertFalse(stackedWebvtt(listOf(bottom)))
        assertEquals(-1f, bottom.withViewerStyle(stacked).line)
        assertEquals(-2f, above.withViewerStyle(stacked).line)
    }

    @Test fun anAssDefaultDialogueCueFollowsTheSetting() =
        assertEquals(Cue.DIMEN_UNSET, cue(0.95f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END).withViewerStyle().line)

    @Test fun anAssPositionedSignKeepsItsPlace() {
        assertEquals(0.3f, cue(0.3f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_END).withViewerStyle().line) // \pos
        assertEquals(0.05f, cue(0.05f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_START).withViewerStyle().line) // \an8, top
        assertEquals(0.5f, cue(0.5f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_MIDDLE).withViewerStyle().line) // \an5, middle
        assertEquals(0.95f, cue(0.95f, Cue.LINE_TYPE_FRACTION, Cue.ANCHOR_TYPE_START).withViewerStyle().line) // \pos near the bottom, top-anchored
    }

    @Test fun aSubripCueIsLeftAlone() = assertEquals(Cue.DIMEN_UNSET, Cue.Builder().setText("Hello").build().withViewerStyle().line)

    /** A bar with room for exactly two lines sends the three-line cue wholly into the picture. */
    @Test fun aCueWithMoreLinesThanTheBarHoldsGoesIntoThePicture() {
        assertEquals(2, barLineCount(106, 56, 50))
        assertEquals(1, barLineCount(100, 56, 50))
        assertEquals(0, barLineCount(40, 56, 50))
        assertEquals(3, shownLines("Three\nlines\nhere", MEDIUM_WIDTH, ::medium))
    }

    // Medium on the 2.39:1 film: text 43 px, about 21 px a character, and the painter's 1910 px less the 10% slack.
    private val MEDIUM_WIDTH = 0.9f * 1910
    private fun medium(start: Int, end: Int) = (end - start) * 21.4f

    @Test fun aShortCueShowsItsLines() {
        assertEquals(1, shownLines("Not again.", MEDIUM_WIDTH, ::medium))
        assertEquals(2, shownLines("I told you, we're not going back there.\nNot after what happened last night.", MEDIUM_WIDTH, ::medium))
    }

    /** 100 characters wrap to two lines, which this example bar holds. */
    @Test fun aHundredCharacterLineStaysInATwoLineBar() {
        val long = "x".repeat(100)
        assertEquals(2, shownLines(long, MEDIUM_WIDTH, ::medium))
        assertTrue(shownLines(long, MEDIUM_WIDTH, ::medium) <= barLineCount(106, 56, 50))
    }

    /** Two long lines wrap to four: more than the bar holds, so that cue goes wholly into the picture. */
    @Test fun twoLongLinesThatWrapGoIntoThePicture() {
        val long = "x".repeat(100)
        assertEquals(4, shownLines("$long\n$long", MEDIUM_WIDTH, ::medium))
        assertEquals(3, shownLines("$long\nShort.", MEDIUM_WIDTH, ::medium))
        assertTrue(shownLines("$long\nShort.", MEDIUM_WIDTH, ::medium) > barLineCount(106, 56, 50))
    }
}
