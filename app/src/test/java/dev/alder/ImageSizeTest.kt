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
        assertEquals(3, footBits(40, 60, picture(40, 60) { _, _ -> true }))
        assertEquals(0, footBits(40, 60, picture(40, 60) { _, _ -> false }))
        assertEquals(0, footBits(40, 60, picture(40, 60) { _, y -> y < 30 })) // a poster light at the top only
        assertEquals(1, footBits(40, 60, picture(40, 60) { x, y -> y > 45 && x < 20 })) // a poster light under its label
        assertEquals(2, footBits(64, 36, picture(64, 36) { x, y -> y > 27 && x > 40 })) // a backdrop light in its bottom right
    }

    @Test
    fun metahubAsksForTheLargeCopy() {
        assertEquals("https://images.metahub.space/background/large/tt1/img",
            sizedImageUrl("https://images.metahub.space/background/medium/tt1/img", 1920))
    }
}
