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
    fun titlePageArtAsksForTheOriginal() {
        assertEquals(original, sizedImageUrl(original, 1920, original = true))
        assertEquals(original, sizedImageUrl("https://image.tmdb.org/t/p/w1280/abc.jpg", 3840, original = true))
        // Only wider than the 1280 px copy; a card stays on the small copy; MetaHub's large copy is already its biggest.
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", sizedImageUrl(original, 1280, original = true))
        assertEquals("https://image.tmdb.org/t/p/w780/abc.jpg", sizedImageUrl(original, 496, original = true))
        assertEquals("https://images.metahub.space/background/large/tt1/img",
            sizedImageUrl("https://images.metahub.space/background/medium/tt1/img", 1920, original = true))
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
    fun listEntryShowsPlainPosterAndKeepsTheSavedFallback() {
        val rated = "https://bingecat.com/p/tt2.webp"
        val title = ListTitle("tt2", "movie", "Film", rated, null)
        val entry = ListEntry("wl:test", ListSource.WATCHLISTS, "Test", "Test", listOf(title), "", "", "")
        assertEquals("https://images.metahub.space/poster/small/tt2/img", entry.titles.single().poster)
        assertEquals(rated, title.posterFallback)
        assertEquals(null, ListTitle("tt2", "movie", "Film", original, null).posterFallback)
    }

    @Test
    fun notifyCoverSkipsMissingArtAndUsesSeriesIdForMissingShowPoster() {
        val show = ShowAlert("tt2", null, "Show", null, false, 0).card()
        assertEquals("https://images.metahub.space/poster/small/tt2/img", show.cardPoster)
        val movie = NotifyFilm("tt3", "Film", 0, path = "/film.jpg")
        assertEquals(movie.poster, movie.cardPoster)
        val titles = listOf(NotifyFilm("tmdb:1", "Missing", 0), show, movie).map {
            ListTitle(it.id, "movie", it.name, it.cardPoster, null)
        }
        val entry = ListEntry("notify", ListSource.NOTIFY, "Notify", "", titles, "", "", "")
        assertEquals(titles.drop(1), entry.coverTitles)
    }

    @Test
    fun onlyRatedPostersGiveWayToMetahubs() {
        val plain = "https://images.metahub.space/poster/small/tt2/img"
        // Rated-poster services, matched from the address's start, whatever the query carries: MetaHub's for the IMDb title.
        for (rated in listOf(
            "https://api.ratingposterdb.com/k/imdb/poster-default/tt2.jpg",
            "https://api.ratingposterdb.com/k/imdb/poster-default/tt2.jpg?fallback=https://image.tmdb.org/t/p/w342/a.jpg",
            "https://api.top-posters.com/k/imdb/poster/tt2.jpg?fallback=true",
            "https://api.top-streaming.stream/k/imdb/poster-default/tt2.jpg",
            "https://apiv2.aioratings.com/k/imdb/poster-default/tt2.jpg",
            "https://api.aioratings.com/k/imdb/poster-default/tt2.jpg",
            "https://bingecat.com/p/tt2.webp",
            "HTTPS://WWW.BINGECAT.COM/p/tt2.webp",
        )) assertEquals(rated, plain, plainPoster("tt2", rated))
        assertEquals(plain, plainPoster("tt2:1:3", "https://api.ratingposterdb.com/k/imdb/poster-default/tt2.jpg"))
        // Left alone: MetaHub's and TMDB's own, any other picture (even one naming a rated service later in its address),
        // look-alike hosts, add-on ids that only start with "tt", other ids, and no poster.
        for (kept in listOf(plain, "https://image.tmdb.org/t/p/w342/a.jpg", "https://a.ltrbxd.com/resized/film-poster/2.jpg",
            "https://art.example.org/p.jpg?src=https://api.ratingposterdb.com/k/imdb/poster-default/tt2.jpg",
            "https://api.ratingposterdb.com.example.org/tt2.jpg", "https://notbingecat.com/p.jpg"))
            assertEquals(kept, kept, plainPoster("tt2", kept))
        val rated = "https://api.ratingposterdb.com/k/imdb/poster-default/tt2.jpg"
        assertEquals(rated, plainPoster("ttlocal:42", rated))
        assertEquals(rated, plainPoster("kitsu:1", rated))
        assertEquals(null, plainPoster("tt2", null))
    }

    @Test fun aiCardsNeverFallBackToPrintedRatings() {
        val rated = "https://bingecat.com/p/tt2.webp"
        val clean = "https://image.tmdb.org/t/p/w342/a.jpg"
        assertEquals(metahubPoster("tt2"), aiPoster("tt2", rated))
        assertEquals(null, aiPoster("tmdb:12", rated))
        assertEquals(clean, aiPoster("tt2", clean))
        assertEquals(null, aiPoster("tt2", null))
    }
}
