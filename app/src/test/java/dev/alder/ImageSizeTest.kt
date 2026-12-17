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
    fun metahubAsksForTheLargeCopy() {
        assertEquals("https://images.metahub.space/background/large/tt1/img",
            sizedImageUrl("https://images.metahub.space/background/medium/tt1/img", 1920))
    }

    @Test
    fun askAiPostersGiveWayToMetahubs() {
        val plain = "https://images.metahub.space/poster/small/tt2/img"
        // Ask AI's poster, its ratings printed on (any host but MetaHub's and TMDB's): MetaHub's for the IMDb title instead.
        assertEquals(plain, plainPoster("tt2", "https://posters.example/rated/tt2.jpg?imdb=6.6"))
        assertEquals(plain, plainPoster("tt2:1:3", "https://posters.example/rated/tt2.jpg"))
        // What the details add-ons send stays as it is, as does any title without an IMDb id or a poster.
        assertEquals(plain, plainPoster("tt2", plain))
        assertEquals("https://image.tmdb.org/t/p/w342/a.jpg", plainPoster("tt2", "https://image.tmdb.org/t/p/w342/a.jpg"))
        assertEquals("https://posters.example/k.jpg", plainPoster("kitsu:1", "https://posters.example/k.jpg"))
        assertEquals(null, plainPoster("tt2", null))
    }
}
