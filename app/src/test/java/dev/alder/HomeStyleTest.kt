package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ChadFlix fork: the home page's Title Case row names and row order. */
class HomeStyleTest {
    @Test fun hideRowWritesOnlyToTheMatchingStore() {
        val prefs = ProfilesSyncTest.InMemoryPrefs()
        for (page in listOf("Movies", "Shows", "Services")) {
            HomeStyle.hideRow(prefs, "a", page, "Shared")
            assertFalse(org.json.JSONObject(prefs.getString("rowsOn:$page@a", null)!!).getBoolean("Shared"))
            assertFalse(prefs.contains("hiddenRows@a"))
        }
        HomeStyle.hideRow(prefs, "a", "Home", "Shared")
        assertEquals(setOf("Shared"), prefs.getStringSet("hiddenRows@a", null))
        assertFalse(prefs.contains("rowsOn:Home@a"))
    }

    @Test fun migrationWaitsForCatalogsAndRunsOncePerProfile() {
        val prefs = ProfilesSyncTest.InMemoryPrefs()
        val hidden = setOf("Drama", "Netflix", "Personal")
        prefs.edit().putStringSet("hiddenRows@a", hidden).putStringSet("hiddenRows@b", hidden)
            .putString("rowsOn:Movies@a", """{"Comedy":true}""").apply()
        val known = mapOf("Movies" to listOf("Drama"), "Shows" to listOf("Drama"), "Services" to listOf("Netflix"))
        assertFalse(HomeStyle.migrateHiddenRows(prefs, "a", false) { error("No catalogs yet") })
        assertEquals(hidden, prefs.getStringSet("hiddenRows@a", null))
        assertTrue(HomeStyle.migrateHiddenRows(prefs, "a", true) { known to setOf("Drama") })
        assertEquals(setOf("Drama", "Personal"), prefs.getStringSet("hiddenRows@a", null))
        val movies = org.json.JSONObject(prefs.getString("rowsOn:Movies@a", null)!!)
        assertTrue(movies.getBoolean("Comedy"))
        assertFalse(movies.getBoolean("Drama"))
        assertFalse(org.json.JSONObject(prefs.getString("rowsOn:Shows@a", null)!!).getBoolean("Drama"))
        assertFalse(org.json.JSONObject(prefs.getString("rowsOn:Services@a", null)!!).getBoolean("Netflix"))
        assertEquals(hidden, prefs.getStringSet("hiddenRows@b", null))
        assertFalse(prefs.contains("hiddenRowsMoved@b"))
        // The older APK can edit these same keys after rollback. Preserve its changes on upgrade.
        prefs.edit().putStringSet("hiddenRows@a", setOf("New Home row")).putString("rowsOn:Shows@a", """{"Drama":true}""").apply()
        val before = prefs.all
        assertFalse(HomeStyle.migrateHiddenRows(prefs, "a", true) { error("Already migrated") })
        assertEquals(before, prefs.all)
    }

    @Test fun overflowDropsTheRatingThenYearAndKeepsFriendIdentity() {
        val film = listOf("Drama", "2024", "90 min", "PG")
        val order = listOf("PG", "2024")
        assertEquals(film.dropLast(1), HomeStyle.fitStaticFacts(film, order, false, 3f) { 1f })
        assertEquals(listOf("Drama", "90 min"), HomeStyle.fitStaticFacts(film, order, false, 2f) { 1f })
        val friend = listOf("May", "Watched", "May")
        assertEquals(listOf("May", "Watched"), HomeStyle.fitStaticFacts(friend, listOf("May"), true, 0f) { 1f })
        assertEquals(friend, HomeStyle.fitStaticFacts(friend, listOf("May"), true, 3f) { 1f })
    }

    @Test fun clockUsesOneEpisodeAndFallsBackWhenItsLengthIsMissing() {
        val json = org.json.JSONObject("""{"id":"show","type":"series","name":"Test","runtime":"47 min","videos":[
            {"id":"pilot","season":1,"episode":1,"runtime":"58"},
            {"id":"next","season":1,"episode":2,"runtime":"45 min"}]}""")
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"next","timeOffset":1}}""")
        assertEquals(45 * 60_000L, HomeStyle.episodeRuntime(entry, Meta(json)))
        assertEquals(58 * 60_000L, HomeStyle.episodeRuntime(null, Meta(json)))
        json.getJSONArray("videos").getJSONObject(1).remove("runtime")
        assertEquals(47 * 60_000L, HomeStyle.episodeRuntime(entry, Meta(json)))
        json.remove("videos")
        assertEquals(47 * 60_000L, HomeStyle.episodeRuntime(entry, Meta(json)))
        json.remove("runtime")
        assertEquals(0L, HomeStyle.episodeRuntime(entry, Meta(json)))
    }

    /** tv-info1: every Severance special read the show's "49m". A special counts only its own length. */
    @Test fun aSpecialNeverTakesTheShowsLength() {
        val json = org.json.JSONObject("""{"id":"show","type":"series","name":"Test","runtime":"49 min","videos":[
            {"id":"tt1:0:32","season":0,"episode":32}]}""")
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"tt1:0:32","timeOffset":1}}""")
        assertEquals(0L, HomeStyle.episodeRuntime(entry, Meta(json)))
        json.getJSONArray("videos").getJSONObject(0).put("runtime", "3")
        assertEquals(3 * 60_000L, HomeStyle.episodeRuntime(entry, Meta(json)))
        assertEquals(null, showLengthFor(0, "49 min"))
        assertEquals("49 min", showLengthFor(1, "49 min"))
        assertEquals("49 min", showLengthFor(null, "49 min")) // a film
    }

    @Test fun nextUpCornerUsesThePendingEpisodesFullLengthNeverTheSavedDuration() {
        val json = org.json.JSONObject("""{"id":"show","type":"series","name":"Test","runtime":"47 min","videos":[
            {"id":"pilot","season":1,"episode":1,"runtime":"58"},
            {"id":"next","season":1,"episode":2,"runtime":"55 min"}]}""")
        // Moved on at the credits: timeOffset 1, the saved duration still the pilot's.
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"next","timeOffset":1,"duration":3480000}}""")
        assertEquals(55 * 60_000L, HomeStyle.nextUpMs(entry, Meta(json)))
        json.getJSONArray("videos").getJSONObject(1).remove("runtime")
        assertEquals(47 * 60_000L, HomeStyle.nextUpMs(entry, Meta(json))) // the show's runtime stands in
        assertEquals(0L, HomeStyle.nextUpMs(entry, null)) // details not in yet: the corner waits, empty
        json.remove("runtime")
        assertEquals(0L, HomeStyle.nextUpMs(entry, Meta(json))) // unknown length: no corner, not the saved duration
        // Started (a real spot) or a movie: not this path.
        val started = org.json.JSONObject("""{"type":"series","state":{"video_id":"next","timeOffset":600000,"duration":3300000}}""")
        assertEquals(0L, HomeStyle.nextUpMs(started, Meta(json.put("runtime", "47 min"))))
        val movie = org.json.JSONObject("""{"type":"movie","state":{"video_id":"next","timeOffset":1}}""")
        assertEquals(0L, HomeStyle.nextUpMs(movie, Meta(json)))
        assertEquals(0L, HomeStyle.nextUpMs(null, Meta(json)))
    }

    @Test fun theWaitingCornerReadsTheKeptEpisodeMinutesAsMoreEpisodesDoes() {
        // Severance: Cinemeta's show runtime "49 min"; the kept TMDB runtime of S1 E5 is the plain "47" More Episodes shows.
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"tt:1:5","timeOffset":1}}""")
        val meta = Meta(org.json.JSONObject("""{"id":"tt","runtime":"49 min","videos":[{"id":"tt:1:5","season":1,"episode":5,"runtime":"47"}]}"""))
        assertEquals(47 * 60_000L, HomeStyle.nextUpMs(entry, meta))
        assertEquals(47L, episodeMinutes("47", 0L))
    }

    @Test fun aFresherCopyWithTheWaitingEpisodesOwnLengthChangesTheCorner() {
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"next","timeOffset":1}}""")
        val stale = Meta(org.json.JSONObject("""{"id":"show","runtime":"47 min","videos":[{"id":"next","season":1,"episode":2}]}"""))
        val fresh = Meta(org.json.JSONObject("""{"id":"show","runtime":"47 min","videos":[{"id":"next","season":1,"episode":2,"runtime":"58 min"}]}"""))
        // The refresh compares these: a change runs the card's onFill even with the same new-episode count.
        assertNotEquals(HomeStyle.nextUpMs(entry, stale), HomeStyle.nextUpMs(entry, fresh))
        assertEquals(58 * 60_000L, HomeStyle.nextUpMs(entry, fresh))
    }

    @Test fun waitingShowWithNewEpisodesKeepsItsCountOnThePoster() {
        assertEquals(null, HomeStyle.posterTime("55m Left", wholeLength = true, newEpisodes = 3)) // "3 New" stays
        assertEquals("55m Left", HomeStyle.posterTime("55m Left", wholeLength = true, newEpisodes = 0))
        assertEquals("20m Left", HomeStyle.posterTime("20m Left", wholeLength = false, newEpisodes = 3)) // started: time wins, as before
        assertEquals(null, HomeStyle.posterTime(null, wholeLength = false, newEpisodes = 3))
    }

    @Test fun aShowWithNothingInProgressEndsAtItsAgeRating() {
        assertTrue(HomeStyle.untimedShowLine(false, true, FactsTiming(55 * 60_000L, 0))) // next to watch: no S1 E1, length or Ends at
        assertFalse(HomeStyle.untimedShowLine(false, true, FactsTiming(55 * 60_000L, 600_000))) // an episode in progress keeps them
        assertFalse(HomeStyle.untimedShowLine(true, true, FactsTiming(0, 0))) // Continue Watching names its episode: unchanged
        assertFalse(HomeStyle.untimedShowLine(false, false, FactsTiming(120 * 60_000L, 0))) // movies unchanged
    }

    @Test fun nextUpContinuesAfterTheSavedSeasonAndAnimeUsesEpisodeRuntime() {
        val meta = Meta(org.json.JSONObject("""{"id":"anime","runtime":"24 min","videos":[
            {"id":"pilot","season":1,"episode":1,"runtime":"60"},
            {"id":"s3e1","season":3,"episode":1,"runtime":"50"},
            {"id":"s3e2","season":3,"episode":2,"runtime":"40"}]}"""))
        val entry = org.json.JSONObject("""{"type":"anime","state":{"video_id":"s3e1","timeOffset":0}}""")
        assertEquals(FactsTiming(40 * 60_000L, 0), HomeStyle.factsTiming("anime", meta, entry))
        entry.state.put("timeOffset", 600000)
        assertEquals(FactsTiming(50 * 60_000L, 600000), HomeStyle.factsTiming("anime", meta, entry))
        assertEquals(FactsTiming(60 * 60_000L, 0), HomeStyle.factsTiming("anime", meta, null))
        val film = Meta(org.json.JSONObject("""{"id":"feature","type":"anime","runtime":90}"""))
        assertEquals(FactsTiming(90 * 60_000L, 0), HomeStyle.factsTiming("anime", film, null))
        assertEquals(FactsTiming(0, 0), HomeStyle.factsTiming("anime", null, null))
    }

    @Test fun factsUseTheSameRemainingTimeForSavedAndCatalogTitles() {
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"ep","timeOffset":600000,"duration":3000000}}""")
        val show = Meta(org.json.JSONObject("""{"id":"show","runtime":"58 min","videos":[
            {"id":"ep","season":1,"episode":1,"runtime":"45 min"}]}"""))
        assertEquals(FactsTiming(3_000_000, 600_000), HomeStyle.factsTiming("series", show, entry))
        entry.state.remove("duration")
        assertEquals(FactsTiming(2_700_000, 600_000), HomeStyle.factsTiming("series", show, entry))
        entry.state.put("timeOffset", 1)
        assertEquals(FactsTiming(2_700_000, 0), HomeStyle.factsTiming("series", show, entry))
        entry.put("type", "movie").put("removed", true).put("temp", true)
        entry.state.put("timeOffset", 600000)
        assertEquals(FactsTiming(3_480_000, 600_000), HomeStyle.factsTiming("movie", show, entry))
        assertEquals(FactsTiming(3_480_000, 0), HomeStyle.factsTiming("movie", show, null))
    }

    @Test fun rowNamesReadInTitleCase() {
        assertEquals("Continue Watching", HomeStyle.titleCase("Continue watching"))
        assertEquals("Movies for You", HomeStyle.titleCase("Movies for you"))
        assertEquals("More Like Crayon Shin-chan", HomeStyle.titleCase("More like Crayon Shin-chan"))
        assertEquals("The Best of IMDb", HomeStyle.titleCase("the best of IMDb"))
    }

    @Test fun savedRowOrderWinsAndNewRowsGoLast() =
        assertEquals(listOf("Top", "Popular", "New", "Anime"),
            orderedRows(listOf("Top", "Gone", "Popular"), listOf("Popular", "New", "Top", "Anime")) { it })

    @Test fun nothingSavedKeepsTheAddonsOrder() =
        assertEquals(listOf("Popular", "Top"), orderedRows(emptyList(), listOf("Popular", "Top")) { it })

    @Test fun runtimesBecomeMilliseconds() {
        assertEquals(127 * 60_000L, HomeStyle.runtimeMs("2h 07m"))
        assertEquals(127 * 60_000L, HomeStyle.runtimeMs("2h 7m"))
        assertEquals(47 * 60_000L, HomeStyle.runtimeMs("47m"))
        assertEquals(47 * 60_000L, HomeStyle.runtimeMs("47 min"))
        assertEquals(0L, HomeStyle.runtimeMs(null))
        assertEquals(0L, HomeStyle.runtimeMs("N/A"))
    }

    @Test fun endsAtCountsWhatIsLeft() {
        val film = HomeStyle.runtimeMs("2h 07m")
        assertEquals(127 * 60_000L, HomeStyle.endsLeftMs(film, 0, 0)) // full runtime
        assertEquals(30 * 60_000L, HomeStyle.endsLeftMs(film, 100 * 60_000L, 70 * 60_000L)) // saved duration - progress
        assertEquals(97 * 60_000L, HomeStyle.endsLeftMs(film, 0, 30 * 60_000L)) // no duration: runtime - progress
        assertEquals(0L, HomeStyle.endsLeftMs(0, 0, 0)) // unknown: hidden
        assertEquals(0L, HomeStyle.endsLeftMs(47 * 60_000L, 0, 50 * 60_000L)) // past the runtime, no duration: hidden
    }

    @Test fun aWaitingShowsTitlePageEndsAtCountsItsNextEpisodesMinutes() {
        // Severance: the show says "49 min", the waiting S1 E5's kept runtime is "47" (More Episodes, Home's corner).
        val entry = org.json.JSONObject("""{"type":"series","state":{"video_id":"tt:1:5","timeOffset":1,"duration":2940000}}""")
        val meta = Meta(org.json.JSONObject("""{"id":"tt","runtime":"49 min","videos":[{"id":"tt:1:5","season":1,"episode":5,"runtime":"47"}]}"""))
        assertEquals(47 * 60_000L, HomeStyle.endsLeftMs(HomeStyle.episodeRuntime(entry, meta), 2_940_000L, 0))
    }

    @Test fun genreListsBecomeTmdbFilters() {
        val trending = genreParams(true, 28, "trending", "2026-11-21", "2026-05-21")
        assertEquals("28", trending["with_genres"])
        assertEquals("popularity.desc", trending["sort_by"])
        assertEquals("2026-05-21", trending["primary_release_date.gte"])
        assertEquals("2026-11-21", genreParams(false, 18, "trending", "2026-11-21", "2025-11-21")["air_date.lte"])
        assertEquals("200", genreParams(false, 18, "top_rated", "", "")["vote_count.gte"])
        assertEquals("3", genreParams(false, 18, "complete", "", "")["with_status"])
        assertEquals("revenue.desc", genreParams(true, 28, "blockbusters", "", "")["sort_by"])
    }

    @Test fun a24IsAMoviesRowWithTheUsualSortsAndItsOwnFilter() {
        val rows = HomeStyle.genreRows(true)
        val id = HomeStyle.rowKey(true, "A24", "Movies")!!.toInt()
        assertEquals(-41077, id)
        assertEquals(listOf("Documentary", "A24", "Adventure"), rows.drop(9).take(3).map { it.second })
        assertEquals(null, HomeStyle.rowKey(false, "A24", "Shows"))
        assertEquals(null, HomeStyle.rowKey(true, "A24", HomeStyle.SERVICES))
        assertEquals(false, HomeStyle.genres(true).any { it.first == id })
        assertEquals(true, HomeStyle.isOn(org.json.JSONObject(), "A24", true))
        assertEquals(false, HomeStyle.isOn(org.json.JSONObject(), "A24", false))
        assertEquals(false, HomeStyle.isOn(org.json.JSONObject().put("A24", false), "A24", true))
        for ((list, _) in HomeStyle.lists(true).filter { it.first != "trending" }) {
            val expected = genreParams(true, 0, list, "2026-11-28", "2026-05-28") + ("with_companies" to "41077")
            assertEquals(expected, genreParams(true, id, list, "2026-11-28", "2026-05-28"))
        }
    }

    @Test fun a24TrendingHasNoSixMonthWindowButGenresKeepTheirs() {
        val id = HomeStyle.rowKey(true, "A24", "Movies")!!.toInt()
        assertEquals(mapOf("with_companies" to "41077", "sort_by" to "popularity.desc", "primary_release_date.lte" to "2026-11-28"),
            genreParams(true, id, "trending", "2026-11-28", "2026-05-28"))
        val genre = genreParams(true, 28, "trending", "2026-11-28", "2026-05-28")
        assertEquals("2026-05-28", genre["primary_release_date.gte"])
        assertEquals("2026-11-28", genre["primary_release_date.lte"])
        assertEquals("2026-05-28", genreParams(true, 0, "trending", "2026-11-28", "2026-05-28")["primary_release_date.gte"])
    }

    @Test fun oldMoviesOrderGainsA24AfterItsLastDefaultGenreAndKeepsLaterMoves() {
        val older = listOf("All Genres", "Drama", "Anime", "Comedy", "Western")
        assertEquals(listOf("All Genres", "Drama", "Anime", "Comedy", "A24", "Western"), HomeStyle.withA24(older))
        assertEquals(listOf("A24") + older, HomeStyle.withA24(listOf("A24") + older))
        assertEquals(emptyList<String>(), HomeStyle.withA24(emptyList()))
        // A default genre turned Off sits in the saved Off tail; A24 goes after the last one that is On.
        assertEquals(listOf("All Genres", "Drama", "A24", "Anime", "Horror"),
            HomeStyle.withA24(listOf("All Genres", "Drama", "Anime", "Horror")) { it != "Horror" })
        // No default genre (On): right after All Genres, or first without it.
        assertEquals(listOf("All Genres", "A24", "Western", "Drama"),
            HomeStyle.withA24(listOf("All Genres", "Western", "Drama")) { it != "Drama" })
        assertEquals(listOf("A24", "Western"), HomeStyle.withA24(listOf("Western")))
    }

    @Test fun washDimsTowardsTheBottomAndLiftsColour() {
        assertEquals(1f, washShade(0.2f), 0.001f)
        assertEquals(0.15f, washShade(1f), 0.001f)
        assertEquals(0xFF000000.toInt(), washPixel(0xFF808080.toInt(), 0f))
        val lifted = washPixel(0xFF804040.toInt(), 1f)
        assertEquals(true, (lifted shr 16 and 255) > 0x80 && (lifted and 255) < 0x40)
    }

    /** The ids were checked against TMDb (watch providers, networks, companies) on 2026-11-22; a change here should be checked again. */
    @Test fun platformIdsAreTheCheckedOnes() {
        val ids = HomeStyle.platforms.associate { it.name to listOf(it.providers, it.networks, it.companies) }
        assertEquals(listOf("8", "213", "178464|145174|171251"), ids["Netflix"])
        assertEquals(listOf("350", "2552", "194232"), ids["Apple TV+"])
        assertEquals(listOf("337", "2739", null), ids["Disney+"])
        assertEquals(listOf("9", "1024", "210099|20580"), ids["Prime Video"])
        assertEquals(listOf("1899", "3186|49", "7429|158691|138252"), ids["Max"])
        assertEquals(listOf("15", "453", null), ids["Hulu"])
        assertEquals(listOf("2303|2616", "4330", null), ids["Paramount+"])
        assertEquals(listOf("386|387", "3353", null), ids["Peacock"])
    }

    @Test fun platformRowsFilterByServiceAndExclusives() {
        val shows = platformParams(false, "8", "213", null, "trending", true, "US", "2026-11-22")
        assertEquals("8", shows["with_watch_providers"]); assertEquals("US", shows["watch_region"])
        assertEquals("flatrate", shows["with_watch_monetization_types"]); assertEquals("213", shows["with_networks"])
        assertEquals("popularity.desc", shows["sort_by"])
        val films = platformParams(true, "8", "213", "178464", "most_watched", true, "US", "2026-11-22")
        assertEquals("178464", films["with_companies"]); assertEquals(null, films["with_networks"])
        assertEquals("vote_count.desc", films["sort_by"])
        assertEquals(null, platformParams(true, "337", "2739", null, "new", true, "US", "2026-11-22")["with_companies"])
        assertEquals(null, platformParams(false, "8", "213", null, "top_rated", false, "US", "")["with_networks"])
    }

    @Test fun serviceRowsAddTheirGenreToTheSameQuery() {
        // Exclusives and a genre together: both filters, neither replacing the other (Netflix 213 + Comedy 35).
        val both = platformParams(false, "8", "213", null, "trending", true, "US", "", 35)
        assertEquals("213", both["with_networks"]); assertEquals("35", both["with_genres"]); assertEquals("8", both["with_watch_providers"])
        assertEquals("35", platformParams(false, "8", "213", null, "trending", true, "US", "", 35)["with_genres"])
        assertEquals(null, platformParams(false, "8", "213", null, "trending", true, "US", "", 0)["with_genres"])
    }

    @Test fun animeStartsOffUntilTurnedOn() {
        val never = org.json.JSONObject()
        assertEquals(false, HomeStyle.isOn(never, HomeStyle.ANIME, true)); assertEquals(false, HomeStyle.isOn(never, HomeStyle.ANIME, false))
        assertEquals(true, HomeStyle.isOn(org.json.JSONObject().put(HomeStyle.ANIME, true), HomeStyle.ANIME, true))
    }

    @Test fun exclusivesKeepTitlesOnThatServiceAlone() {
        val netflix = HomeStyle.platforms[0]
        // Checked against TMDb (US, 2026-11-22): BoJack streams on Netflix's plans only; The Loud House on Paramount+ too.
        assertEquals(true, onlyOn(listOf(8 to "Netflix", 1796 to "Netflix Standard with Ads"), netflix))
        assertEquals(false, onlyOn(listOf(8 to "Netflix", 2303 to "Paramount Plus Premium"), netflix))
        assertEquals(false, onlyOn(listOf(8 to "Netflix", 188 to "YouTube Premium"), netflix))
        assertEquals(true, onlyOn(emptyList(), netflix))
        val paramount = HomeStyle.platforms.first { it.name == "Paramount+" }
        assertEquals(true, onlyOn(listOf(2303 to "Paramount Plus Premium", 582 to "Paramount+ Amazon Channel"), paramount))
        val max = HomeStyle.platforms.first { it.name == "Max" }
        assertEquals(true, onlyOn(listOf(1899 to "HBO Max", 1825 to "HBO Max Amazon Channel"), max))
        assertEquals(false, onlyOn(listOf(1899 to "HBO Max", 289 to "Cinemax Amazon Channel"), max))
        // Pay-TV bundles carrying the channel don't count (House of the Dragon on Spectrum On Demand); Hulu and Disney+ share.
        assertEquals(true, onlyOn(listOf(1899 to "HBO Max", 486 to "Spectrum On Demand", 1 to "fuboTV"), max))
        val hulu = HomeStyle.platforms.first { it.name == "Hulu" }
        assertEquals(true, onlyOn(listOf(15 to "Hulu", 337 to "Disney Plus"), hulu))
        assertEquals(false, onlyOn(listOf(15 to "Hulu", 8 to "Netflix"), hulu))
        val apple = HomeStyle.platforms.first { it.name == "Apple TV+" }
        assertEquals(false, onlyOn(listOf(350 to "Apple TV", 1855 to "Starz Apple TV channel"), apple))
    }

    @Test fun animeRowIsJapaneseAnimationWithItsGenreAndSort() {
        val all = animeParams(false, "trending", 0, "2026-11-22", "2025-11-22", "2026-10-23")
        assertEquals("16", all["with_genres"]); assertEquals("ja", all["with_original_language"])
        val action = animeParams(true, "blockbusters", 28, "2026-11-22", "2026-05-22", "2026-10-23")
        assertEquals("16,28", action["with_genres"]); assertEquals("revenue.desc", action["sort_by"])
        val airing = animeParams(false, "airing", 0, "2026-11-22", "2025-11-22", "2026-10-23")
        assertEquals("2026-10-23", airing["air_date.gte"]); assertEquals("2026-11-22", airing["air_date.lte"])
        assertEquals("3", animeParams(false, "complete", 0, "", "", "")["with_status"])
    }

    @Test fun allGenresOffersThePagesGenreListsAndStartsOn() {
        assertEquals(HomeStyle.lists(true), HomeStyle.listsFor(true, HomeStyle.ALL)) // Movies: New Releases, Blockbusters, ...
        assertEquals(HomeStyle.lists(false), HomeStyle.listsFor(false, HomeStyle.ALL)) // Shows: New Series, Complete Series, ...
        assertEquals("g", HomeStyle.rowKey(true, HomeStyle.ALL_GENRES, "Movies"))
        assertEquals("g", HomeStyle.rowKey(false, HomeStyle.ALL_GENRES, "Shows"))
        assertEquals(null, HomeStyle.rowKey(false, HomeStyle.ALL_GENRES, HomeStyle.SERVICES))
        val never = org.json.JSONObject()
        assertEquals(true, HomeStyle.isOn(never, HomeStyle.ALL_GENRES, true)); assertEquals(true, HomeStyle.isOn(never, HomeStyle.ALL_GENRES, false))
        assertEquals(false, HomeStyle.isOn(org.json.JSONObject().put(HomeStyle.ALL_GENRES, false), HomeStyle.ALL_GENRES, true))
    }

    @Test fun allGenresHasItsOwnSourceAndNoGenreFilter() {
        assertEquals("tmdb:g:top_rated", HomeStyle.allSource("top_rated"))
        assertEquals("tmdb:g", HomeStyle.slotSource(HomeStyle.allSource("new")))
        assertEquals(null, genreParams(true, 0, "trending", "2026-11-23", "2026-05-23")["with_genres"])
        assertEquals("popularity.desc", genreParams(false, 0, "trending", "2026-11-23", "2025-11-23")["sort_by"])
        for (list in HomeStyle.lists(false).map { it.first }) { // shows leave out News, Soap and Talk
            assertEquals("10763|10766|10767", allParams(false, list, "2026-11-23", "2025-11-23")["without_genres"])
            assertEquals(null, allParams(false, list, "2026-11-23", "2025-11-23")["with_genres"])
        }
        for (list in HomeStyle.lists(true).map { it.first }) { // films keep every genre
            assertEquals(null, allParams(true, list, "2026-11-23", "2026-05-23")["without_genres"])
            assertEquals(null, allParams(true, list, "2026-11-23", "2026-05-23")["with_genres"])
        }
        assertEquals("first_air_date.desc", allParams(false, "new", "2026-11-23", "")["sort_by"])
        assertEquals(null, genreParams(false, 18, "trending", "2026-11-23", "2025-11-23")["without_genres"]) // other rows unchanged
        assertEquals("100", allParams(true, "trending", "2026-11-23", "2026-05-23")["vote_count.gte"]) // a vote floor
        assertEquals("100", allParams(false, "new", "2026-11-23", "")["vote_count.gte"])
        assertEquals("100", allParams(true, "most_watched", "", "")["vote_count.gte"])
        assertEquals("500", allParams(true, "top_rated", "", "")["vote_count.gte"]) // Top Rated keeps its own
        assertEquals(null, allParams(true, "blockbusters", "", "")["vote_count.gte"])
        assertEquals("3", allParams(false, "complete", "", "")["with_status"])
        assertEquals("20", genreParams(true, 28, "new", "2026-11-23", "")["vote_count.gte"]) // genre rows keep theirs
    }

    @Test fun allGenresKeepsOneKeyInEveryLanguage() {
        // On/off, order and Hidden rows know it as "All Genres"; only the screen shows the app's language.
        for (shown in listOf("All Genres", "Tous les genres", "كل الأنواع", "सभी शैलियाँ")) {
            assertEquals(shown, rowName(HomeStyle.ALL_GENRES, shown))
            assertEquals("Action", rowName("Action", shown))
        }
        assertEquals("All Genres", HomeStyle.ALL_GENRES)
        assertEquals(null, HomeStyle.rowKey(true, "Tous les genres", "Movies")) // the shown name is never the key
    }

    @Test fun allGenresGoesFirstInAnOrderSavedBeforeIt() {
        assertEquals(listOf("All Genres", "Drama", "Action"), allGenresFirst(listOf("Drama", "Action")))
        assertEquals(listOf("Drama", "All Genres", "Action"), allGenresFirst(listOf("Drama", "All Genres", "Action"))) // moved: stays
        assertEquals(emptyList<String>(), allGenresFirst(emptyList())) // nothing saved: the page's own order (All Genres first)
        assertEquals(listOf(HomeStyle.ALL_GENRES, "Drama", "Action", "Anime"),
            orderedRows(allGenresFirst(listOf("Drama", "Action")), listOf(HomeStyle.ALL_GENRES, "Action", "Drama", "Anime")) { it })
    }

    private fun rankedPage(page: Int, total: Int) =
        RowPage(((page - 1) * 20 + 1..minOf(page * 20, total)).toList(), total)

    @Test fun rankedSampleStaysOrderedAndChangesTomorrow() {
        fun picks(day: Long): List<Int> {
            val plan = rowPage(true, "tmdb:g:top_rated", day)!!
            val pick = plan.select(null, false, { page, _ -> rankedPage(page, 100) }, { it })
            assertEquals(24, pick.items.size)
            return plan.sample(pick.items.drop(4), 20)
        }
        val today = picks(20_000)
        val tomorrow = picks(20_001)
        assertEquals(today, picks(20_000))
        for (sample in listOf(today, tomorrow)) {
            assertEquals(20, sample.size)
            assertEquals(sample.distinct().sorted(), sample)
        }
        assertTrue(today.intersect(tomorrow.toSet()).isEmpty())
    }

    @Test fun shortThirdPageUsesFullPageWithinBudget() {
        val calls = mutableListOf<Int>()
        val plan = DailyRow(20_001, 0)
        val pick = plan.select(null, false, { page, _ ->
            calls += page
            rankedPage(page, 55)
        }, { it })
        assertEquals(listOf(3, 1), calls)
        assertEquals(20, plan.sample(pick.items, 20).size)
        calls.clear()
        val small = DailyRow(20_000, 0).select(null, false, { page, _ ->
            calls += page
            rankedPage(page, 12)
        }, { it })
        assertEquals(listOf(1), calls)
        assertEquals((1..12).toList(), small.items)
    }

    @Test fun twoPageListsStayFullAndChangeEachDay() {
        for (total in listOf(21, 30, 40)) {
            var prior = emptyList<Int>()
            for (day in 20_000L..20_008L) {
                val plan = DailyRow(day, 0)
                val pick = plan.select(total, false, { p, _ ->
                    assertTrue(p in 1..2)
                    rankedPage(p, total)
                }, { it })
                val visible = plan.sample(pick.items, 20)
                assertEquals(20, visible.size)
                assertNotEquals(prior, visible)
                prior = visible
            }
        }
    }

    @Test fun partialPageFailuresDisplayAvailableTitlesAndRetry() {
        val plan = DailyRow(20_001, 0)
        for (fail in listOf(3, 4)) {
            val pick = plan.select(null, false, { p, _ ->
                if (p == fail) error("offline") else rankedPage(p, 100)
            }, { it })
            assertFalse(pick.complete)
            assertEquals(20, pick.items.size)
        }
    }

    @Test fun emptyFailedSelectionPropagatesButGenuineEmptySucceeds() {
        val plan = DailyRow(20_001, 0)
        for (fail in listOf(setOf(3, 1), setOf(3), setOf(1))) {
            val result = runCatching {
                plan.select(null, false, { page, _ ->
                    if (page in fail) error("offline") else rankedPage(page, 0)
                }, { it })
            }
            assertEquals("offline", result.exceptionOrNull()?.message)
        }
        val empty = plan.select(null, false, { p, _ -> rankedPage(p, 0) }, { it })
        assertTrue(empty.complete && empty.items.isEmpty())
    }

    @Test fun fiveDayLapsResampleTheSamePoolAndFourPagesAlternate() {
        fun picks(day: Long, total: Int): Pair<List<Int>, List<Int>> {
            val plan = DailyRow(day, 0)
            val pages = mutableListOf<Int>()
            val pick = plan.select(total, false, { page, _ ->
                pages += page
                rankedPage(page, total)
            }, { it })
            return pages to plan.sample(pick.items, 20)
        }
        for (day in 20_000L..20_019L) {
            val pool = (1..40).toList()
            assertNotEquals(DailyRow(day, 0).sample(pool, 24), DailyRow(day + 5, 0).sample(pool, 24))
            val current = picks(day, 100)
            val nextLap = picks(day + 5, 100)
            assertEquals(current, picks(day, 100))
            assertEquals(current.first, nextLap.first)
            assertNotEquals(current.second, nextLap.second)
            assertTrue(picks(day, 80).first.intersect(picks(day + 1, 80).first.toSet()).isEmpty())
        }
    }

    @Test fun thinNewWindowUsesNewestUnrestrictedPage() {
        for (total in listOf(0, 12, 19, 20, 70)) {
            val calls = mutableListOf<Pair<Int, Boolean>>()
            val plan = DailyRow(20_001, 0)
            val pick = plan.select(null, true, { p, wide ->
                calls += p to wide
                rankedPage(p, if (wide) 100 else total)
            }, { it })
            assertTrue(calls.size <= 2)
            assertEquals(total < 20, calls.any { it.second })
            if (total < 20) assertEquals((1..20).toList(), pick.items)
            assertEquals(pick.items.distinct().sorted(), pick.items)
        }
    }

    @Test fun platformRowsKeepTheirPage() {
        for (source in listOf("tmdb:p0:trending", "tmdb:p3:top_rated!~35", "tmdb:p7:new")) {
            assertFalse(turnsDaily(source))
            assertNull(rowPage(true, source, 20_000))
            assertNull(rowPage(false, source, 20_000))
        }
        assertFalse(turnsDaily(null))
        assertFalse(turnsDaily("Action")) // an add-on row's genre
        assertTrue(turnsDaily("tmdb:28:trending"))
        assertTrue(turnsDaily("tmdb:a:top_rated~10759"))
        assertTrue(turnsDaily("tmdb:g:new"))
    }

    // On the default rows, in the default order (All Genres, then the genres on until Customize Home: 10 and A24 for
    // films, 9 for shows), every pair of neighbours is on different pages, every day, for every list that turns.
    @Test fun neighbouringDefaultRowsLandOnDifferentPages() {
        for (movie in listOf(true, false)) {
            val keys = listOf(HomeStyle.ALL) + HomeStyle.genreRows(movie).take(if (movie) 11 else 9).map { "${it.first}" }
            if (movie) assertEquals("-${HomeStyle.A24_COMPANY}", keys.last())
            for (list in HomeStyle.lists(movie).map { it.first }) for (d in 20_000L..20_029L) {
                val pages = keys.map { rowPage(movie, "tmdb:$it:$list", d)!!.first(5) }
                pages.zipWithNext().forEach { (a, b) -> assertNotEquals("$movie $list $d $pages", a, b) }
            }
        }
    }

    // A local day runs midnight to midnight, also on a 23-hour DST day, and a row's page holds for all of it.
    @Test fun localDayTurnsAtLocalMidnight() {
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("GMT-5"))
            val midnight = 20_000L * 86_400_000L + 5 * 3_600_000L // 00:00 in GMT-5
            assertEquals(19_999L, localEpochDay(midnight - 1))
            assertEquals(20_000L, localEpochDay(midnight))
            assertEquals(20_000L, localEpochDay(midnight + 86_400_000L - 1))
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles"))
            val mar8 = 20_520L * 86_400_000L + 8 * 3_600_000L // 2026-03-08 00:00 PST; clocks go forward at 02:00
            val mar9 = 20_521L * 86_400_000L + 7 * 3_600_000L // 2026-03-09 00:00 PDT, 23 hours later
            assertEquals(20_519L, localEpochDay(mar8 - 1))
            assertEquals(20_520L, localEpochDay(mar8))
            assertEquals(20_520L, localEpochDay(mar9 - 1))
            assertEquals(20_521L, localEpochDay(mar9))
            val pages = (mar8 until mar9 step 600_000L).map { rowPage(true, "tmdb:28:top_rated", localEpochDay(it)) }.toSet()
            assertEquals(1, pages.size)
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    @Test fun rowDatesFollowTheCapturedDayAndCalendarMonths() {
        assertEquals("2024-10-04", rowDate(20_000))
        assertEquals("2024-08-05", rowDate(20_000 - 60))
        assertEquals("2024-09-04", rowDate(20_000 - 30))
        assertEquals("2024-04-04", rowDate(20_000, -6))
    }

    @Test fun duplicatesAndMissingIdsStillAllowTwentyCards() {
        val plan = DailyRow(20_000, 0)
        val pick = plan.select(null, false, { p, _ ->
            val start = if (p == 1) 1 else 18
            RowPage((start until start + 20).toList(), 80)
        }, { it })
        assertEquals(24, pick.items.distinct().size)
        assertEquals(20, plan.sample(pick.items.dropLast(3), 20).size)
    }
}
