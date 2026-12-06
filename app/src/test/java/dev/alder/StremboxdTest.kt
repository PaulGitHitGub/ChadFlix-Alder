package dev.alder

import java.text.SimpleDateFormat
import java.util.Locale
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StremboxdTest {
    private fun friend(text: String) = Stremboxd.activity(Stremboxd.FRIENDS, text)
    private fun diary(text: String) = Stremboxd.activity(Stremboxd.DIARY, text)
    private val jan15 = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH).parse("2024-01-15")!!.time

    @Test fun identityAndVariants() {
        assertTrue(Stremboxd.installed("community.stremboxd"))
        assertFalse(Stremboxd.installed("other.community.stremboxd"))
        for (suffix in listOf("shuffle", "not-watched", "popular", "rating"))
            assertTrue(Stremboxd.variant("letterboxd-watchlist--$suffix"))
        assertFalse(Stremboxd.variant("letterboxd-popular"))
        assertTrue(Stremboxd.expired("letterboxd-session-expired"))
        assertFalse(Stremboxd.expired("tt123"))
    }

    @Test fun sortsLeaveOutFiltersGenresAndDecades() {
        val sorts = listOf("Recently Added", "Oldest Added", "Film Name", "Release Date (Newest)", "Release Date (Oldest)",
            "Average Rating (High)", "Average Rating (Low)", "Popularity", "Popularity (Week)", "Popularity (Month)", "Shortest",
            "Longest", "Shuffle")
        assertEquals(sorts, Stremboxd.sorts(sorts + listOf("Released Only", "Action", "Science Fiction", "TV Movie", "2020s", "1920s", "Something New")))
        assertEquals(emptyList<String>(), Stremboxd.sorts(listOf("Drama", "1990s")))
    }

    @Test fun conditionalTabOrderAndJsonNullCatalogName() {
        val addon = Addon(JSONObject("""{"manifest":{"id":"community.stremboxd","catalogs":[{"type":"movie","id":"letterboxd-diary","name":null}]}}"""))
        assertEquals("letterboxd-diary", addon.catalogs.single().name)
        assertEquals(listOf("movies", "shows", "services", "library", "letterboxd", "discover"), listOf(addon).availableTabs())
        assertFalse(emptyList<Addon>().availableTabs().contains("letterboxd"))
    }

    @Test fun proxyFieldsAreDecodedOnce() {
        val url = "https://api.stremboxd.com/poster?rating=4.0&by=Maya+%C2%B7+%E2%98%85+%E2%99%A5&url=https%3A%2F%2Fimg.example%2Fa%252Bb%3Fx%3D1%26size%3D2"
        assertEquals(Stremboxd.Poster("https://img.example/a%2Bb?x=1&size=2", "4.0", "Maya · ★ ♥", url), Stremboxd.poster(url))
        assertNull(Stremboxd.poster(url.replace("rating=4.0", "rating=NaN"))!!.score)
        assertNull(Stremboxd.poster(url.replace("rating=4.0", "rating=6"))!!.score)
        assertNull(Stremboxd.poster(url.replace("rating=4.0", "rating=0.0"))!!.score)
        assertNull(Stremboxd.poster("https://img.example/a.jpg?rating=4.0"))
        assertNull(Stremboxd.poster("https://api.stremboxd.com/poster?url=%ZZ"))
        assertNull(Stremboxd.poster("https://api.stremboxd.com/poster?url=file:///private/file"))
        assertNull(Stremboxd.poster(null))
    }

    @Test fun emptyStremboxdRefreshPreservesTheLastNonemptyFirstPage() {
        val oldDirectory = Http.saved
        val directory = java.nio.file.Files.createTempDirectory("lbx-page").toFile()
        val url = "https://fixture.invalid/catalog/movie/letterboxd-watchlist.json"
        fun receive(body: String, genre: String? = null) = Stremboxd.firstPage(url, body, JSONObject(body).getJSONArray("metas"), genre)
        val empty = """{"metas":[]}"""
        val saved = """{"metas":[{"id":"tt1","type":"movie","name":"One"}]}"""
        val expired = """{"metas":[{"id":"letterboxd-session-expired"}]}"""
        try {
            Http.saved = directory
            assertEquals(0, receive(empty).length())
            assertNull(Http.savedAnswer(url))
            receive(saved)
            assertEquals("tt1", receive(empty).getJSONObject(0).getString("id"))
            assertEquals(saved, Http.savedAnswer(url))
            assertEquals("letterboxd-session-expired", receive(expired).getJSONObject(0).getString("id"))
            assertEquals(expired, Http.savedAnswer(url))
            assertEquals(0, receive(empty, "Film Name").length())
            assertEquals(expired, Http.savedAnswer(url))
            assertEquals(0, receive(empty).length())
            assertEquals(empty, Http.savedAnswer(url))
        } finally {
            Http.saved = oldDirectory
            directory.deleteRecursively()
        }
    }

    @Test fun rankOnlyDescriptionIsNoPlot() {
        for (rank in listOf("#1", "#25", " #3 ")) {
            assertNull(Stremboxd.plot(rank))
            assertNull(Meta(JSONObject().put("id", "tt1").put("description", rank), "letterboxd-recommended").description)
        }
        assertEquals("#1 hit of the summer", Stremboxd.plot("#1 hit of the summer"))
        assertEquals("#1 hit of the summer", Meta(JSONObject().put("id", "tt1").put("description", "#1 hit of the summer"), "letterboxd-recommended").description)
        assertNull(Meta(JSONObject().put("id", "tt1").put("description", " ")).description)
    }

    @Test fun rankAfterThePlotIsDropped() {
        assertEquals("A family is haunted.", Stremboxd.plot("A family is haunted.\n#1"))
        assertEquals("A family is haunted.", Stremboxd.plot("A family is haunted. #12 "))
        assertEquals("Ranked the #1 film", Stremboxd.plot("Ranked the #1 film"))
        // A plot cut short still ends in "…" without its rank, so the hero swaps in TMDb's whole overview.
        val cut = Meta(JSONObject().put("id", "tt1").put("description", "A family is haun…\n#1"), "letterboxd-recommended")
        assertEquals("A family is haun…", cut.description)
        assertTrue(cutShort(cut.description))
        // Only Letterboxd lists send a rank: another add-on's plot ending in "#1" stays whole.
        assertEquals("They finish #1", Meta(JSONObject().put("id", "tt1").put("description", "They finish #1")).description)
    }

    @Test fun sparseListEntryUsesTheMatchedTitlesSavedOverview() {
        val entry = Meta(JSONObject("""{"id":"tt39201866","type":"series","name":"100 Days of Deception"}"""), "letterboxd-popular")
        val oldDirectory = Http.saved
        val directory = java.nio.file.Files.createTempDirectory("lbx-plot").toFile()
        try {
            Http.saved = directory
            Http.keep(Tmdb.findUrl(entry.id), null,
                """{"movie_results":[{"overview":"Unrelated film"}],"tv_results":[{"overview":"Series synopsis"}]}""")
            assertEquals("Series synopsis", ExploreCatalogue.listPlot(entry, ""))
            Http.keep(Tmdb.findUrl(entry.id), null, """{"movie_results":[],"tv_results":[]}""")
            assertNull(ExploreCatalogue.listPlot(entry, ""))
        } finally {
            Http.saved = oldDirectory
            directory.deleteRecursively()
        }
    }

    @Test fun catalogProvenanceControlsActivityAndRatingParsing() {
        val json = JSONObject().put("id", "tt123").put("type", "movie").put("name", "Film")
            .put("poster", "https://api.stremboxd.com/poster?url=https%3A%2F%2Fimg.example%2Fa.jpg&rating=4.2")
            .put("description", "Rated ★★★ by Maya").put("imdbRating", "8.9")
        assertNull(listOf(json).metas().single().activity)
        assertNull(listOf(json).metas().single().letterboxdPoster)
        val friend = listOf(json).metas(Stremboxd.FRIENDS).single()
        assertEquals("Maya", friend.activity!!.name)
        assertEquals("4.2", friend.letterboxdPoster!!.score)
        assertNull(listOf(json).metas("letterboxd-watchlist").single().activity)
    }

    @Test fun friendActionsAndHalfStars() {
        val maya = friend("Liked Rated ★★★★½ by Maya on 2024-01-15\n\"My review.\nSecond line.\"")!!
        assertEquals(Stremboxd.Activity("Maya", Stremboxd.Action.RATED, "★★★★½", true, jan15, "My review. Second line."), maya)
        assertEquals("½", friend("Rated ½ by Priyanka")!!.stars)
        assertEquals(Stremboxd.Action.WATCHLIST, friend("Added to watchlist by A B")!!.action)
        assertEquals(Stremboxd.Action.LIKED, friend("Liked by Tomas")!!.action)
        assertEquals(Stremboxd.Action.WATCHED, friend("by Maya on 2024-01-15")!!.action)
        assertEquals("Life on Film", friend("Watched by Life on Film")!!.name)
        assertTrue(maya.isNew(jan15 - 1))
        assertFalse(maya.isNew(0))
        assertTrue(maya.isNew(Stremboxd.visitDay(jan15 + 9 * 3600_000)))
        assertFalse(maya.isNew(Stremboxd.visitDay(jan15 + 36 * 3600_000)))
        assertFalse(friend("Rated ★ by Maya")!!.isNew(jan15))
    }

    @Test fun typographicQuotesAndWrittenFriendDate() {
        val item = friend("Liked Rated ★★★★½ by Maya on 15 Jan 2024\n“Lovely.”")!!
        assertEquals("Lovely.", item.review)
        assertEquals(jan15, item.day)
        assertEquals("Note", diary("“Note”")!!.review)
        assertNull(friend("Rated ★ by Maya\n“Missing close"))
    }

    @Test fun diaryOptionalFieldsAndQuotes() {
        assertEquals(Stremboxd.Activity(null, Stremboxd.Action.RATED, "★★½", true, jan15, "Good film."),
            diary("♥ Liked · My rating ★★½ · 15 Jan 2024\n\"Good film.\""))
        assertEquals(Stremboxd.Action.LIKED, diary("♥ Liked")!!.action)
        assertEquals("★★★★★", diary("My rating ★★★★★")!!.stars)
        assertEquals(jan15, diary("15 Jan 2024")!!.day)
        assertEquals("Review only", diary("\"Review only\"")!!.review)
    }

    @Test fun genericActivityKeepsFriendWithoutGuessingAnAction() {
        val item = friend("Activity by micmic64")!!
        assertEquals("micmic64", item.name)
        assertNull(item.action)
        assertFalse(item.liked)
        assertNull(item.review)
    }

    @Test fun diaryPosterNeverUsesThePersonalRatingAsAnAverage() {
        val json = JSONObject().put("id", "tt123").put("type", "movie").put("name", "Film")
            .put("poster", "https://example.com/poster?url=https%3A%2F%2Fimg.example%2Fa.jpg&rating=2.0")
            .put("description", "My rating ★★")
        for (id in listOf(Stremboxd.DIARY, Stremboxd.DIARY + "--shuffle")) {
            val item = listOf(json).metas(id).single()
            assertEquals("★★", item.activity!!.stars)
            assertEquals("https://img.example/a.jpg", item.letterboxdPoster!!.picture)
            assertNull(item.letterboxdPoster.score)
        }
        assertEquals("2.0", listOf(json).metas("letterboxd-watchlist").single().letterboxdPoster!!.score)
    }

    @Test fun reviewsArePlainAndBoundedBeforeDisplay() {
        val marked = "Rated ★ by A\n\"<b>Great</b><br/><a href='x'>film</a> &amp; cast.\""
        assertEquals("Great film & cast.", friend(marked)!!.review)
        val long = friend("Activity by A\n\"" + "word ".repeat(150) + "\"")!!.review!!
        assertTrue(long.length <= 200)
        assertTrue(long.endsWith("…"))
    }

    @Test fun emptyDiaryQuotesCarryNoActivity() {
        for (text in listOf("\"\"", "\"   \"", "“”", "\"<br>\"")) assertNull(diary(text))
        assertEquals("★★", diary("My rating ★★\n\"\"")!!.stars)
    }

    @Test fun isoAndWrittenDatesIdentifyTheSameLocalDay() {
        val iso = friend("by A on 2026-11-25")!!.day
        assertNotNull(iso)
        assertEquals(iso, friend("by A on 25 Nov 2026")!!.day)
    }

    @Test fun unknownFormsStayOrdinaryFilms() {
        assertNull(friend("Recommended by Maya"))
        assertNull(friend("Rated ★★★★★½ by Maya"))
        assertNull(friend("Liked by Maya on 2024-02-30"))
        assertNull(friend("Watched by Maya\nA different description format"))
        assertNull(diary("A real film plot"))
        assertNull(Stremboxd.activity("letterboxd-list-1", "Watched by Maya"))
        assertNull(Stremboxd.activity(Stremboxd.FRIENDS, null))
    }
}
