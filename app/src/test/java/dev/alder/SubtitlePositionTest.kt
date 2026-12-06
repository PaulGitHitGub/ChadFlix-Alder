package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Subtitle Position on a 1920 × 1080 TV at 2 px a dp: an 8 dp margin is 16 px, the 40 dp least bar 80 px. */
class SubtitlePositionTest {
    private fun place(position: String, picBottom: Int, controlsUp: Boolean = false) =
        captionPlace(position, controlsUp, 1080, picBottom, 16, 80)

    @Test fun blackBarCentresOnTheBottomBarWhenItFits() {
        val p = place("bar", 942) // 2.39:1: 804 px of picture, 138 px bars
        assertTrue(p.inBar)
        assertEquals(942 + 69f, p.fraction * (1080 - 16), 0.5f) // the cue's middle, in the whole player less its margin
    }

    @Test fun aBarUnder40DpIsNoBar() {
        assertEquals(CaptionPlace(false, 0.08f), place("bar", 1059)) // 1.85:1: 21 px bars
        assertTrue(place("bar", 1000).inBar) // exactly 40 dp is a bar
    }

    @Test fun noBarIsStandard() = assertEquals(CaptionPlace(false, 0.08f), place("bar", 1080)) // 16:9

    @Test fun pillarboxIsStandard() = assertEquals(CaptionPlace(false, 0.08f), place("bar", 1080)) // 4:3: bars at the sides only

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

    @Test fun theSampleRisesWithTheStepsAndLowStaysPut() {
        assertEquals(0, sampleLiftPx("low", 1080))
        assertTrue(sampleLiftPx("bar", 1080) < 0)
        val lifts = SUBTITLE_POSITIONS.map { sampleLiftPx(it, 1080) }
        assertEquals(lifts.sorted(), lifts)
        assertFalse(lifts.zipWithNext().any { (a, b) -> a == b })
    }
}
