package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageSizeTest {
    private val original = "https://image.tmdb.org/t/p/original/abc.jpg"

    @Test
    fun fullScreenArtNeverAsksForTheOriginal() {
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", sizedImageUrl(original, 1920))
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", sizedImageUrl(original, 3840))
    }

    @Test
    fun cardsAskForTheSmallCopy() {
        assertEquals("https://image.tmdb.org/t/p/w780/abc.jpg", sizedImageUrl(original, 496))
    }

    @Test
    fun continueWatchingFootIsLightOnlyWhereTheTimeLeftSits() {
        fun picture(w: Int, h: Int, white: (x: Int, y: Int) -> Boolean) = IntArray(w * h) { if (white(it % w, it / w)) -1 else 0xFF0E0C0A.toInt() }
        assertEquals(true, footLight(40, 60, picture(40, 60) { _, _ -> true }))
        assertEquals(false, footLight(40, 60, picture(40, 60) { _, _ -> false }))
        assertEquals(false, footLight(40, 60, picture(40, 60) { _, y -> y < 30 })) // light at the top only
        assertEquals(true, footLight(40, 60, picture(40, 60) { x, y -> y > 45 && x < 20 })) // light under its label
        assertEquals(false, footLight(40, 60, picture(40, 60) { x, y -> y > 45 && x > 30 })) // light only right of the label
    }

    @Test
    fun metahubAsksForTheLargeCopy() {
        assertEquals("https://images.metahub.space/background/large/tt1/img",
            sizedImageUrl("https://images.metahub.space/background/medium/tt1/img", 1920))
    }
}
