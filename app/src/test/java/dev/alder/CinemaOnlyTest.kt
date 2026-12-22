package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Unreleased films and films only in cinemas. Failed checks show the film. */
class CinemaOnlyTest {
    private val today = epochDay("2026-12-08")!!

    /** Runs [block] with the TV in Los Angeles: eight hours behind UTC in December, so a UTC day would give other answers. */
    private fun inLosAngeles(block: () -> Unit) {
        val was = java.util.TimeZone.getDefault()
        try { java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("America/Los_Angeles")); block() }
        finally { java.util.TimeZone.setDefault(was) }
    }

    @Test fun theDateLineCountsDownTheLastTwoWeeks() {
        // 0: Today (a date just gone, until the recheck shows the film), 1: Tomorrow, 2 to 14: In N Days, then the date (null).
        assertEquals(0L, countdownDays(today, today))
        assertEquals(0L, countdownDays(today - 1, today))
        assertEquals(0L, countdownDays(today - 400, today))
        assertEquals(1L, countdownDays(today + 1, today))
        assertEquals(2L, countdownDays(today + 2, today))
        assertEquals(5L, countdownDays(today + 5, today))
        assertEquals(14L, countdownDays(today + 14, today)) // the last day of the countdown
        assertNull(countdownDays(today + 15, today)) // a day past it: the date
        // The TV's own calendar days: 23:30 on 7 Dec in Los Angeles (07:30 UTC on the 8th) is a day away; an hour later
        // it's the 8th there too. The UTC day is the 8th both times.
        inLosAngeles {
            val lateNight = today * CinemaOnly.DAY_MS + 7 * 3_600_000L + 30 * 60_000L
            assertEquals(1L, countdownDays(today, localEpochDay(lateNight)))
            assertEquals(0L, countdownDays(today, localEpochDay(lateNight + 3_600_000L)))
        }
    }

    /** The delay a screen coming back works out for a hidden film not yet due, as [CinemaOnly.recheck]'s loop does. */
    private fun resumeDelay(c: CinemaOnly.Check, now: Long) = c.at + nextIn(c, c.at) - now

    @Test fun aScreenComingBackNeverPutsATimerLater() {
        val minute = 60_000L
        val at = today * CinemaOnly.DAY_MS
        // Hidden by a first empty answer: its timer asks again in an hour. A Back press half an hour on works out the
        // four-hourly check (3½ hours away) and keeps the timer's half hour left.
        val first = CinemaOnly.Check(CinemaOnly.HIDDEN, null, at)
        assertEquals(CinemaOnly.SECOND_ASK_MS, recheckIn(null, first, at))
        val left = CinemaOnly.SECOND_ASK_MS - 30 * minute
        assertEquals(CinemaOnly.RECHECK_MS - 30 * minute, resumeDelay(first, at + 30 * minute))
        assertFalse(rearms(left, resumeDelay(first, at + 30 * minute)))
        // An ordinary Back press with the timer on time: the same moment a few ms on, so no new timer.
        val plain = CinemaOnly.Check(CinemaOnly.HIDDEN, null, at)
        assertFalse(rearms(CinemaOnly.RECHECK_MS - 10 * minute - 5, resumeDelay(plain, at + 10 * minute)))
        // A timer behind the clock after a sleep (it counts awake time only): checked at 21:00 with the streaming date's
        // midnight three hours on, asleep 21:10 to 23:40. The timer still has 2 h 50 left; the clock says 20 minutes.
        inLosAngeles {
            val midnight = localMidnight(today + 1)
            val evening = CinemaOnly.Check(CinemaOnly.HIDDEN, today + 1, midnight - 180 * minute)
            assertEquals(180 * minute, nextIn(evening, evening.at))
            assertEquals(20 * minute, resumeDelay(evening, midnight - 20 * minute))
            assertTrue(rearms(170 * minute, resumeDelay(evening, midnight - 20 * minute)))
        }
        // No timer, or one that has fired: set.
        assertTrue(rearms(null, resumeDelay(first, at + 30 * minute)))
    }

    @Test fun everyDayStartsAtItsFirstMomentWhereverClocksChange() {
        // Where clocks skip midnight (Santiago, Havana, Beirut, Cairo) or change at 02:00 (Los Angeles, Berlin), every day
        // of two years starts on that day, a moment after the day before ends: no midnight lands on the evening before.
        for (name in listOf("America/Santiago", "America/Havana", "Asia/Beirut", "Africa/Cairo", "America/Los_Angeles", "Europe/Berlin")) {
            val zone = java.util.TimeZone.getTimeZone(name)
            fun dayOf(t: Long) = (t + zone.getOffset(t)).floorDiv(CinemaOnly.DAY_MS)
            for (day in today - 365..today + 365) {
                val start = localMidnight(day, zone)
                assertEquals("$name ${day - today}", day, dayOf(start))
                assertEquals("$name ${day - today}", day - 1, dayOf(start - 1))
            }
        }
    }

    @Test fun aCheckIsNeverDueAgainAtOnce() {
        val now = today * CinemaOnly.DAY_MS
        // A digital date whose midnight has already gone (a clock change, a late check): a minute, not a loop of asks.
        inLosAngeles { assertEquals(60_000L, nextIn(CinemaOnly.Check(CinemaOnly.HIDDEN, today - 1, now), now)) }
    }

    @Test fun aFilmStaysInTheatersUntilTheTvsMidnightOnItsDate() {
        // TMDB's date is the TV's calendar day: in theaters the day before ("Streaming Tomorrow"), out on the day.
        assertEquals(CinemaOnly.HIDDEN, judgeWith(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-09")), 0)!!.first)
        assertEquals(CinemaOnly.OUT, judgeWith(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-08")), 0)!!.first)
        inLosAngeles {
            // The recheck lands at midnight in Los Angeles starting the date (08:00 UTC), not at a UTC midnight.
            val start = localMidnight(today + 2)
            assertEquals((today + 2) * CinemaOnly.DAY_MS + 8 * 3_600_000L, start)
            val dated = CinemaOnly.Check(CinemaOnly.HIDDEN, today + 2, start - 2 * 3_600_000L)
            assertEquals(2 * 3_600_000L, nextIn(dated, dated.at))
            assertEquals(today + 2, localEpochDay(start))
            assertEquals(today + 1, localEpochDay(start - 1))
        }
    }

    @Test fun aCardFormatsItsDateLineOnlyWhenItsWordsChange() {
        // Far off: the key is the date, the same every day until the countdown starts.
        assertEquals(streamingKey(today + 40, today), streamingKey(today + 40, today + 1))
        assertEquals(streamingKey(today + 16, today), streamingKey(today + 16, today + 1)) // still the date at 15 days
        // In the countdown: a new key each day, and never one that a date's key could be.
        assertFalse(streamingKey(today + 15, today) == streamingKey(today + 15, today + 1)) // the date, then In 14 Days
        assertFalse(streamingKey(today + 5, today) == streamingKey(today + 5, today + 1))
        assertTrue(streamingKey(today + 5, today) < 0)
    }

    @Test fun theDateLineReadsAsTheOwnerAskedInEnglish() {
        val strings = (java.io.File("src/main/res").takeIf { it.exists() } ?: java.io.File("app/src/main/res")).resolve("values/strings.xml").readText()
        assertTrue(strings.contains("<string name=\"in_cinemas\">In Theaters Only</string>"))
        assertTrue(strings.contains("<string name=\"streaming_from\">Streaming %s</string>"))
        assertTrue(strings.contains("<string name=\"streaming_today\">Streaming Today</string>"))
        assertTrue(strings.contains("<string name=\"streaming_tomorrow\">Streaming Tomorrow</string>"))
        assertTrue(strings.contains("<item quantity=\"other\">Streaming in %1\$d Days</item>"))
    }
    private val year = 2026

    /** TMDB's release_dates answer: (country, type, date) each. */
    private fun dates(vararg r: Triple<String, Int, String>) = JSONObject().put("id", 42).put("results", JSONArray(
        r.groupBy { it.first }.map { (country, list) ->
            JSONObject().put("iso_3166_1", country).put("release_dates", JSONArray(list.map {
                JSONObject().put("type", it.second).put("release_date", "${it.third}T00:00:00.000Z")
            }))
        }))

    private fun judgeWith(answer: JSONObject?, streams: Int?): Pair<String, Long?>? =
        judge(year, year, answer, today) { streams }

    @Test fun theatricalOnlyWithNoSourcesIsHidden() {
        val (state, digital) = judgeWith(dates(Triple("US", 3, "2026-11-20")), streams = 0)!!
        assertEquals(CinemaOnly.HIDDEN, state)
        assertNull(digital)
    }

    @Test fun anAddOnThatDidNotAnswerIsAskedAgainInAnHourNotFour() {
        val now = today * CinemaOnly.DAY_MS
        val was = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now - 1)
        val again = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, opens = today - 15, dated = true)
        // Still hidden with a real answer (no good copy): every four hours. With no answer (a timeout, an error): in an hour.
        assertEquals(CinemaOnly.RECHECK_MS, recheckIn(was, again, now))
        assertEquals(CinemaOnly.SECOND_ASK_MS, recheckIn(was, again, now, unknown = true))
        // A film shown is never hurried by it, and a digital date's midnight still comes first.
        val out = CinemaOnly.Check(CinemaOnly.OPEN, null, now)
        assertEquals(CinemaOnly.RECHECK_MS, recheckIn(was, out, now, unknown = true))
        inLosAngeles {
            val soon = CinemaOnly.Check(CinemaOnly.HIDDEN, today + 2, localMidnight(today + 2) - 1800_000L)
            assertEquals(1800_000L, recheckIn(was, soon, soon.at, unknown = true))
        }
    }

    @Test fun theTitlePageAsksAgainAboutAFilmHiddenInTheatersOnceItsVerdictIsTenMinutesOld() {
        val now = today * CinemaOnly.DAY_MS + 12 * 3_600_000L
        val minute = 60_000L
        fun hiddenAt(at: Long, opens: Long? = today - 15) = CinemaOnly.Check(CinemaOnly.HIDDEN, null, at, opens = opens, dated = true)
        // "In Theaters Only" (opened, hidden): not due for hours, but the page asks once the verdict is ten minutes old.
        assertFalse(due(hiddenAt(now - 9 * minute), now))
        assertFalse(pageAsks(hiddenAt(now - 9 * minute), now, today))
        assertTrue(pageAsks(hiddenAt(now - 10 * minute), now, today))
        assertTrue(pageAsks(hiddenAt(now - 3 * 3_600_000L), now, today))
        // Opening today counts; one still to open (Upcoming) or with no opening day waits for its timer.
        assertTrue(pageAsks(hiddenAt(now - 10 * minute, opens = today), now, today))
        assertFalse(pageAsks(hiddenAt(now - 10 * minute, opens = today + 1), now, today))
        assertFalse(pageAsks(hiddenAt(now - 10 * minute, opens = null), now, today))
        // A shown film (playable, out, open) isn't asked sooner than before.
        for (state in listOf(CinemaOnly.EARLY, CinemaOnly.OUT, CinemaOnly.OPEN))
            assertFalse(state, pageAsks(CinemaOnly.Check(state, null, now - 10 * minute, opens = today - 15), now, today))
        // Due is due, as before: a verdict past its four hours, or one from a clock that was ahead.
        assertTrue(pageAsks(hiddenAt(now - CinemaOnly.RECHECK_MS, opens = today + 1), now, today))
        assertTrue(pageAsks(hiddenAt(now + minute), now, today))
    }

    @Test fun theFirstEmptyAnswerHidesTheFilmAndItIsAskedAgainInAnHourThenEveryFour() {
        val now = today * CinemaOnly.DAY_MS
        assertEquals(CinemaOnly.HIDDEN, judgeWith(dates(Triple("US", 3, "2026-11-20")), 0)!!.first)
        val first = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now)
        assertTrue(hidden(first, now))
        // Just hidden (no verdict before, or one that showed it): asked again in an hour.
        assertEquals(CinemaOnly.SECOND_ASK_MS, recheckIn(null, first, now))
        assertEquals(CinemaOnly.SECOND_ASK_MS, recheckIn(CinemaOnly.Check(CinemaOnly.OPEN, null, now - 1), first, now))
        // Still hidden at that ask: every four hours, as before.
        assertEquals(CinemaOnly.RECHECK_MS, recheckIn(CinemaOnly.Check(CinemaOnly.HIDDEN, null, now - 1), first, now))
        assertEquals(CinemaOnly.RECHECK_MS, recheckIn(null, CinemaOnly.Check(CinemaOnly.OPEN, null, now), now))
        // The midnight starting a digital date still comes first.
        inLosAngeles {
            val soon = CinemaOnly.Check(CinemaOnly.HIDDEN, today + 2, localMidnight(today + 2) - 1800_000L)
            assertEquals(1800_000L, recheckIn(null, soon, soon.at))
        }
    }

    // Until 2026-12-17 a ready source showed it for good; then the dates alone hid it. Owner 2026-12-18: a good copy (WEB-DL,
    // WEBRip, Blu-ray) shows it, marked; anything less, or no answer, leaves it hidden by its dates.
    @Test fun theatricalOnlyIsHiddenWithoutAGoodCopy() {
        val answer = dates(Triple("US", 3, "2026-11-20"))
        val asked = mutableListOf<Int>()
        // 2026-12-19: no home date anywhere, so two release groups must agree; one isn't enough.
        for (n in listOf(0, 1, null)) assertEquals(CinemaOnly.HIDDEN, judge(year, year, answer, today) { need -> asked += need; n }!!.first)
        assertEquals(CinemaOnly.EARLY, judge(year, year, answer, today) { need -> asked += need; 2 }!!.first)
        assertEquals(listOf(2, 2, 2, 2), asked) // good copies' groups only, never any ready one
    }

    private val tv = Device(hevc = true, av1 = false, dolbyVision = false, hdr = true, height = 1080)
    private fun source(name: String) = Stream.from(JSONObject().put("name", name).put("url", "https://example.org/video"))!!
    /** A film with no dates at all: the one kind the add-ons' sources still decide. */
    private fun theatrical(vararg names: String) = judgeWith(dates(), readyCount(names.map(::source), tv))!!.first

    @Test fun onlyUncachedSourcesKeepTheFilmHidden() {
        assertEquals(CinemaOnly.HIDDEN, theatrical("[RD download] Torrentio", "[TB⏳] AIOStreams"))
    }

    @Test fun evenCachedCameraRecordingsKeepTheFilmHidden() {
        assertEquals(CinemaOnly.HIDDEN, theatrical("[RD+] CAM", "TS", "TeleSync", "telecine", "screener"))
        for (tag in listOf("HDTC", "HQCAM", "HDCAMRip", "TSRip", "HDTSRip", "PreDVDRip", "PreDVD",
                "HQ.Cam-Rip", "HD-TC", "HD_TS_Rip", "Pre-DVD-Rip", "Tele Sync", "DVD Screener")) {
            assertEquals(tag, CinemaOnly.HIDDEN, theatrical("[RD+] Movie.2026.$tag.x264"))
        }
    }

    @Test fun oneReadyNonCameraVideoIsEnough() {
        assertEquals(CinemaOnly.OUT, theatrical("[RD download] 4K", "CAM", "[RD+] 1080p WEB-DL"))
        assertEquals(CinemaOnly.OUT, theatrical("Direct"))
        assertEquals(CinemaOnly.HIDDEN, theatrical("1080p AV1"))
    }

    @Test fun pickpocketTheatricalDatesAndCameraOnlyAnswer() {
        // tt36482679, 13 Dec 2026. The January premiere doesn't override the October theatrical dates.
        val answer = dates(Triple("US", 1, "2026-01-27"), Triple("US", 2, "2026-10-16"), Triple("US", 3, "2026-10-30"))
        val day = epochDay("2026-12-13")!!
        val opens = opensOn(answer, "US")
        assertEquals(epochDay("2026-10-16"), opens)
        fun verdict(n: Int?) = judge(2026, 2026, answer, day) { n }!!.first // in theaters by its dates: the count changes nothing
        // Public Torrentio returned six CAMs and a TeleSync. None is a ready non-camera source.
        val streams = (List(6) { "CAM" } + "TeleSync").map { name ->
            Stream.from(JSONObject().put("name", "Torrentio $name").put("infoHash", "a".repeat(40)), allowTorrents = true)!!
        }
        assertTrue(streams.all { it.cam && it.torrent != null })
        val count = streamCount(listOf({ readyCount(streams, tv) }))
        val check = CinemaOnly.Check(verdict(count), null, day * CinemaOnly.DAY_MS, opens = opens)
        assertEquals(CinemaOnly.HIDDEN, check.state)
        assertTrue(saysInTheaters(check, check.at, day))
        assertTrue(leftOut(hidden(check, check.at), watched = false, hiding = false))
        assertNull(streamCount(listOf({ readyCount(streams, tv) }, { throw HttpError(500) })))
        assertEquals(CinemaOnly.HIDDEN, verdict(streamCount(emptyList())))
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(), streamCount(emptyList()))!!.first) // undated, nothing asked: unknown
    }

    @Test fun aSourceTimeoutShowsTheFilm() {
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(), streams = null)!!.first) // a film with no dates: the add-ons decide
    }

    @Test fun aDigitalDateTodayShowsTheFilmWithoutAskingTheAddOns() {
        var asked = false
        val r = judge(year, year, dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-08")), today) { asked = true; 0 }
        assertEquals(CinemaOnly.OUT, r!!.first)
        assertFalse(asked)
    }

    // Until 2026-12-18 a home date anywhere made a film out; now only the TV's country's counts, when TMDB lists it at all
    // (owner: a film streaming abroad but only in theaters here is in theaters: hidden, or shown marked with a good copy).
    @Test fun aDigitalDateOnlyAbroadLeavesAFilmInTheatersHere() {
        val answer = dates(Triple("US", 3, "2026-11-20"), Triple("GB", 3, "2026-11-21"), Triple("KR", 4, "2026-12-01"))
        assertEquals(Release.CINEMAS, release(answer, today, "US")!!.first)
        assertEquals(CinemaOnly.HIDDEN, judge(year, year, answer, today, "US") { 0 }!!.first)
        assertEquals(CinemaOnly.EARLY, judge(year, year, answer, today, "US") { 1 }!!.first)
        assertEquals(Release.OUT, release(answer, today, "KR")!!.first) // streaming there
        assertEquals(Release.OUT, release(answer, today, "JP")!!.first) // no date of its own: any country's
        assertNull(release(answer, today, "US")!!.second) // no home date here to count down to
    }

    @Test fun aFutureDigitalDateIsKeptForTheTitlePage() {
        val (state, digital) = judgeWith(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2027-01-12")), 0)!!
        assertEquals(CinemaOnly.HIDDEN, state)
        assertEquals(epochDay("2027-01-12"), digital)
    }

    @Test fun failedOrMalformedTmdbDataShowsTheFilm() {
        assertEquals(CinemaOnly.OPEN, judgeWith(null, 0)!!.first)
        assertEquals(CinemaOnly.OPEN, judgeWith(JSONObject(), 0)!!.first)
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(Triple("US", 3, "unknown")), 0)!!.first)
    }

    @Test fun emptyReleaseListsLetReadySourcesDecideWithoutATheaterLabel() {
        val country = JSONObject().put("release_dates", JSONArray())
        for (answer in listOf(dates(), dates().put("results", JSONArray().put(country)))) {
            val ready = readyCount(listOf(source("[RD+] 1080p WEB-DL")), tv)
            assertEquals(CinemaOnly.OUT, judgeWith(answer, ready)!!.first)
            assertEquals(CinemaOnly.OPEN, judgeWith(answer, null)!!.first)
            val state = judgeWith(answer, readyCount(listOf(source("HDCAM")), tv))!!.first
            assertEquals(CinemaOnly.HIDDEN, state)
            assertFalse(saysInTheaters(CinemaOnly.Check(state, null, 0, opens = opensOn(answer, "US")), 0, today))
        }
    }

    @Test fun onlyFutureDatesHideWithoutAskingSourcesOrAddingALabel() {
        val digital = Triple("GB", 4, "2026-12-15")
        for (answer in listOf(dates(digital), dates(Triple("FR", 1, "2026-12-09"),
                Triple("US", 3, "2026-12-11"), digital))) {
            val (state, day) = judge(year, year, answer, today) { error("unreleased") }!!
            assertEquals(CinemaOnly.HIDDEN, state)
            val c = CinemaOnly.Check(state, day, 0, opens = opensOn(answer, "US"))
            assertFalse(saysInTheaters(c, 0, today))
        }
        assertNull(judge(year - 2, year, dates(), today) { error("old film") })
    }

    // Until 2026-12-17 a premiere or opening anywhere counted here too; now the TV's own country's opening decides, when it has one.
    @Test fun aPremiereOrOpeningCountsAsReleasedWhereTheFilmHasOpened() {
        for (type in 2..3) {
            val answer = dates(Triple("FR", type, "2026-12-07"), Triple("US", 3, "2027-01-01"))
            for (region in listOf("FR", "JP")) // Japan lists no date: the first anywhere
                assertEquals(Release.CINEMAS, release(answer, today, region)!!.first)
            assertEquals(Release.UNRELEASED, release(answer, today, "US")!!.first)
        }
        // A premiere ahead of every opening opens it nowhere; with no opening listed at all it still counts, as before.
        val premiere = dates(Triple("FR", 1, "2026-12-07"), Triple("US", 3, "2027-01-01"))
        for (region in listOf("FR", "US")) assertEquals(Release.UNRELEASED, release(premiere, today, region)!!.first)
        assertEquals(Release.CINEMAS, release(dates(Triple("FR", 1, "2026-12-07")), today, "US")!!.first)
        assertEquals(CinemaOnly.OUT, judge(year, year, dates(Triple("GB", 4, "2026-12-07")), today) { error("out") }!!.first)
    }

    @Test fun aTheatricalDateLongAgoIsNotInCinemas() {
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(Triple("US", 3, "2026-06-01")), 0)!!.first)
    }

    @Test fun theTheatricalWindowIs150DaysToTheDay() {
        val day150 = today - CinemaOnly.THEATRICAL_DAYS
        fun on(day: Long) = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date(day * CinemaOnly.DAY_MS))
        assertEquals(CinemaOnly.HIDDEN, judgeWith(dates(Triple("US", 3, on(day150))), 0)!!.first)
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(Triple("US", 3, on(day150 - 1))), 0)!!.first)
        // A date of a kind the rule doesn't know (premiere lists, typos) counts for nothing.
        assertEquals(CinemaOnly.OPEN, judgeWith(dates(Triple("US", 7, "2026-12-01")), 0)!!.first)
    }

    @Test fun aFutureTheatricalDateWithNoSourcesIsHidden() {
        assertEquals(CinemaOnly.HIDDEN, judgeWith(dates(Triple("US", 3, "2026-12-25")), 0)!!.first)
    }

    @Test fun aFilmSaysInTheatersOnlyOnceItOpens() {
        // Jumanji: Open World on 8 Dec: a French premiere on the 11th, theaters in Britain on the 23rd and the US on the 25th.
        val answer = dates(Triple("FR", 1, "2026-12-11"), Triple("GB", 3, "2026-12-23"), Triple("US", 3, "2026-12-25"))
        assertEquals(CinemaOnly.HIDDEN, judgeWith(answer, 0)!!.first) // nothing to stream: still out of the rows
        val christmas = epochDay("2026-12-25")!!
        assertEquals(christmas, opensOn(answer, "US"))
        assertEquals(epochDay("2026-12-23"), opensOn(answer, "KR")) // no date of its own: the first anywhere, not the premiere
        assertNull(opensOn(dates(Triple("US", 1, "2026-12-01")), "US"))
        assertEquals(epochDay("2026-12-04"), opensOn(dates(Triple("US", 3, "2026-12-11"), Triple("US", 2, "2026-12-04")), "US"))
        val now = today * CinemaOnly.DAY_MS
        val upcoming = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, opens = christmas)
        assertFalse(saysInTheaters(upcoming, now, today))
        assertFalse(saysInTheaters(upcoming, now, christmas - 1))
        assertTrue(saysInTheaters(upcoming, now, christmas))
        assertFalse(saysInTheaters(CinemaOnly.Check(CinemaOnly.HIDDEN, null, now), now, today))
        assertFalse(saysInTheaters(CinemaOnly.Check(CinemaOnly.OUT, null, now, opens = today), now, today))
    }

    @Test fun anOldFilmSkipsEverything() {
        var asked = false
        assertNull(judge(2019, year, dates(Triple("US", 3, "2026-11-20")), today) { asked = true; 0 })
        assertNull(judge(null, year, dates(Triple("US", 3, "2026-11-20")), today) { asked = true; 0 })
        assertFalse(asked)
        assertTrue(recent(2025, year))
        assertFalse(recent(2024, year))
    }

    @Test fun hiddenFilmsAreCheckedAgainEveryFewHoursAndAtTheMidnightStartingTheirDigitalDate() {
        val now = today * CinemaOnly.DAY_MS
        val hidden = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now)
        assertEquals(CinemaOnly.RECHECK_MS, nextIn(hidden, now))
        assertFalse(due(hidden, now + CinemaOnly.RECHECK_MS - 1))
        assertTrue(due(hidden, now + CinemaOnly.RECHECK_MS))
        // The digital date is two days away: the four-hourly checks come first (its own midnight: aFilmStaysInTheaters… above).
        assertEquals(CinemaOnly.RECHECK_MS, nextIn(CinemaOnly.Check(CinemaOnly.HIDDEN, today + 2, now), now))
        assertFalse(due(CinemaOnly.Check(CinemaOnly.OUT, null, 0, slate = CinemaOnly.Slate(false, null, null)), now))
    }

    @Test fun aHiddenVerdictNotCheckedFor48HoursShowsTheFilm() {
        val now = today * CinemaOnly.DAY_MS
        assertTrue(hidden(CinemaOnly.Check(CinemaOnly.HIDDEN, null, now - CinemaOnly.STALE_MS + 1), now))
        assertFalse(hidden(CinemaOnly.Check(CinemaOnly.HIDDEN, null, now - CinemaOnly.STALE_MS), now))
    }

    @Test fun anAddOnThatFailsOrAnswersNothingKnownMakesTheCountUnknown() {
        val fails: () -> Int = { throw HttpError(500) }
        val notFound: () -> Int = { throw HttpError(404) } // a moved or expired add-on (streams(missingIsEmpty = false))
        assertNull(streamCount(emptyList()))
        assertNull(streamCount(listOf(fails, { 0 })))
        assertNull(streamCount(listOf({ 0 }, notFound)))
        assertNull(streamCount(listOf(fails)))
        assertEquals(0, streamCount(listOf({ 0 }, { 0 })))
        assertEquals(3, streamCount(listOf(fails, { 3 })))
        var later = false
        assertEquals(2, streamCount(listOf({ 2 }, { later = true; 0 })))
        assertFalse(later) // the first with streams settles it
    }

    @Test fun stremiosOwnAndLocalAddOnsAreNotAsked() {
        assertTrue(onThisDevice("http://127.0.0.1:11470/local-addon/manifest.json"))
        assertTrue(onThisDevice("http://localhost:11470/manifest.json"))
        assertFalse(onThisDevice("https://torrentio.strem.fun/manifest.json"))
        assertFalse(onThisDevice("not a url"))
    }

    // TMDB's dates on 2026-12-17 for the two films the owner found in Search and on Home's Movies page: a US premiere and
    // other countries' openings behind them, the US opening a day ahead, no home date.
    private val abroadFirst = dates(Triple("US", 1, "2026-12-14"), Triple("FR", 3, "2026-12-16"), Triple("GB", 2, "2026-12-15"),
        Triple("US", 3, "2026-12-18"))

    @Test fun aFilmOpenAbroadButNotHereYetIsUnreleasedWhateverTheAddOnsSay() {
        val dec17 = epochDay("2026-12-17")!!
        // Before: in cinemas somewhere, so the add-ons were asked, and one source (or one slow add-on) showed it everywhere.
        assertEquals(Release.CINEMAS, release(abroadFirst, dec17, "FR")!!.first)
        assertEquals(Release.UNRELEASED, release(abroadFirst, dec17, "US")!!.first)
        for (streams in listOf(0, 3, null))
            assertEquals(CinemaOnly.HIDDEN, judge(year, year, abroadFirst, dec17, "US") { error("add-ons asked: $streams") }!!.first)
        // Its opening day (Dec 18) and a week on (Dec 25): in theaters only. With no good copy (an untagged ready one
        // isn't), hidden from Home, and its card (Search, a list) says "In Theaters Only".
        val ready = readyCount(listOf(source("[RD+] 1080p")), tv)
        assertEquals(1, ready)
        for (day in listOf(dec17 + 1, dec17 + 8)) {
            assertEquals(Release.CINEMAS, release(abroadFirst, day, "US")!!.first)
            val state = judge(year, year, abroadFirst, day, "US") { goodGroups(listOf(source("[RD+] 1080p 💾 8 GB")), tv, 120).size }!!.first
            assertEquals(CinemaOnly.HIDDEN, state)
            val now = day * CinemaOnly.DAY_MS
            val check = CinemaOnly.Check(state, null, now, opens = opensOn(abroadFirst, "US"), slate = slateOf(abroadFirst, day), dated = true)
            assertTrue(leftOut(hidden(check, now), watched = false, hiding = false))
            assertEquals(R.string.in_cinemas, releaseWord(check, now, day))
            // Left off for three days, the TV still opens Home without it; its digital date reached while off shows it.
            assertTrue(hidden(check, now + 3 * CinemaOnly.DAY_MS))
            assertFalse(hidden(CinemaOnly.Check(state, day + 2, now, opens = check.opens, dated = true), now + 3 * CinemaOnly.DAY_MS))
            // A digital date reached here: out, shown on Home in colour, no words on its card.
            val streaming = dates(Triple("US", 3, "2026-12-18"), Triple("FR", 3, "2026-12-16"), Triple("US", 4, "2026-12-18"))
            val out = judge(year, year, streaming, day, "US") { error("add-ons asked") }!!.first
            assertEquals(CinemaOnly.OUT, out)
            val shown = CinemaOnly.Check(out, null, now, opens = opensOn(streaming, "US"), slate = slateOf(streaming, day))
            assertFalse(leftOut(hidden(shown, now), watched = false, hiding = false))
            assertNull(releaseWord(shown, now, day))
        }
        // A country with no date of its own goes by the first anywhere, home dates too; a home date abroad doesn't count here.
        assertEquals(Release.CINEMAS, release(abroadFirst, dec17, "JP")!!.first)
        val early = dates(Triple("US", 3, "2026-12-18"), Triple("FR", 4, "2026-12-10"))
        assertEquals(Release.UNRELEASED, release(early, dec17, "US")!!.first)
        assertEquals(Release.OUT, release(early, dec17, "JP")!!.first)
        // No date at all: undated, the add-ons' answer decides.
        assertEquals(Release.UNDATED, release(JSONObject().put("results", JSONArray()), dec17, "US")!!.first)
    }

    @Test fun aCardSaysInTheatersOnlyOrUpcomingWhileItsFilmIsHidden() {
        val dec17 = epochDay("2026-12-17")!!
        val now = dec17 * CinemaOnly.DAY_MS
        fun word(state: String, opens: Long?, at: Long = now, dated: Boolean = opens != null) =
            releaseWord(CinemaOnly.Check(state, null, at, opens = opens, dated = dated), now, dec17)
        assertEquals(R.string.in_cinemas, word(CinemaOnly.HIDDEN, dec17 - 20)) // only in theaters
        assertEquals(R.string.in_cinemas, word(CinemaOnly.HIDDEN, dec17)) // opens today
        assertEquals(R.string.notify_upcoming, word(CinemaOnly.HIDDEN, dec17 + 1)) // not open yet: was a plain poster
        assertEquals(R.string.notify_upcoming, word(CinemaOnly.HIDDEN, null)) // no date at all, and nothing to play
        assertNull(word(CinemaOnly.OUT, dec17 - 60)) // streaming
        assertNull(word(CinemaOnly.OPEN, null)) // unknown: the check failed
        assertNull(releaseWord(null, now, dec17)) // unknown: never checked
        // A verdict three days old: one from the film's dates still holds; the add-ons' word alone (no dates) has gone stale.
        assertEquals(R.string.in_cinemas, word(CinemaOnly.HIDDEN, dec17 - 20, at = now - 3 * CinemaOnly.DAY_MS))
        assertNull(word(CinemaOnly.HIDDEN, null, at = now - 3 * CinemaOnly.DAY_MS))
        // By its dates with no opening day (a premiere only; a streaming premiere still to come): held too, as "Upcoming".
        assertEquals(R.string.notify_upcoming, word(CinemaOnly.HIDDEN, null, at = now - 3 * CinemaOnly.DAY_MS, dated = true))
        assertNull(word(CinemaOnly.HIDDEN, dec17 - 20, at = now + 60_000L)) // checked by a clock that was ahead
        // The real dates, end to end: "Upcoming" on the 17th, "In Theaters Only" from the 18th, whatever an add-on has.
        val film = CinemaOnly.Check(judge(year, year, abroadFirst, dec17, "US") { 5 }!!.first, null, now, opens = opensOn(abroadFirst, "US"))
        assertEquals(R.string.notify_upcoming, releaseWord(film, now, dec17))
        assertEquals(R.string.in_cinemas, releaseWord(film, now + CinemaOnly.DAY_MS, dec17 + 1))
    }

    // ---------- The review's fix pass (review-opus.md, 2026-12-17) ----------

    private fun verdicts(): MutableMap<String, CinemaOnly.Check> = CinemaOnly::class.java.getDeclaredField("checks")
        .apply { isAccessible = true }.get(CinemaOnly) as MutableMap<String, CinemaOnly.Check>
    private fun runCheck(id: String, year: Int, page: CinemaOnly.Page? = null, timed: Boolean = true) = CinemaOnly::class.java
        .getDeclaredMethod("check", String::class.java, Int::class.javaPrimitiveType, CinemaOnly.Page::class.java, Boolean::class.javaPrimitiveType)
        .apply { isAccessible = true }.invoke(CinemaOnly, id, year, page, timed)
    private fun forgetAnswers() = CinemaOnly::class.java.getDeclaredField("answers").apply { isAccessible = true }
        .let { (it.get(CinemaOnly) as MutableMap<*, *>).clear() }
    /** Runs [block] with TMDB answering [answer] for every film, and the TV in the US. */
    private fun withTmdb(answer: () -> JSONObject?, block: () -> Unit) {
        val tmdb = CinemaOnly.askDates
        val locale = java.util.Locale.getDefault()
        try { java.util.Locale.setDefault(java.util.Locale.US); CinemaOnly.askDates = { answer() }; forgetAnswers(); block() }
        finally { CinemaOnly.askDates = tmdb; java.util.Locale.setDefault(locale); forgetAnswers() }
    }
    private fun onDay(day: Long) = java.time.LocalDate.ofEpochDay(day).toString()

    // M1: .26 kept these two as "out" (an add-on had a copy) or "open" (an add-on was slow), still slated and a day
    // short of opening. Loaded as they were, the first Home after the update showed them.
    @Test fun verdictsTheAddOnsMadeBeforeTheUpdateAreHiddenOnTheFirstHome() = withSaved {
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        val y = java.time.LocalDate.ofEpochDay(day).year
        fun kept(state: String, at: Long = now - 3600_000L) = JSONObject().put("s", state).put("at", at).put("y", y).put("o", day + 1).put("sl", true)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, JSONObject()
            .put("tt1", kept(CinemaOnly.OUT)).put("tt2", kept(CinemaOnly.OPEN))
            .put("tt3", kept(CinemaOnly.OUT, now - 5 * CinemaOnly.DAY_MS).put("o", day - 30)) // in theaters, checked days ago
            .put("tt4", kept(CinemaOnly.OUT).put("sn", day)) // its home date reached today: out
            .put("tt5", kept(CinemaOnly.OUT).put("sl", false)) // not slated: streaming
            .put("tt6", kept(CinemaOnly.OUT).put("o", 0L)) // no dates at all: the add-ons' word still counts
            .put("tt7", kept(CinemaOnly.OUT).put("b", false)).toString()) // written by this build: as it says
        CinemaOnly.load(a, "key")
        for (id in listOf("tt1", "tt2", "tt3")) {
            assertTrue(id, CinemaOnly.hides(id))
            assertTrue(id, leftOutOfRow(film(id, y), emptySet()))
            assertTrue(id, due(verdicts().getValue(id), System.currentTimeMillis())) // asked again as soon as the checks start
        }
        for (id in listOf("tt4", "tt5", "tt6", "tt7")) assertFalse(id, CinemaOnly.hides(id))
        // Saved and read again by this build: the same, with no second conversion.
        CinemaOnly.save()
        CinemaOnly.load(profile(), "x")
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.hides("tt1"))
        assertFalse(CinemaOnly.hides("tt7"))
    }

    // M2: TMDB not answering (the TV just woke, a timeout, a 429) made a hidden film "open": back on Home for four hours.
    @Test fun aFailedTmdbAnswerKeepsAHiddenFilmHidden() = withSaved {
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        val y = java.time.LocalDate.ofEpochDay(day).year
        val a = profile()
        val at = now - 5 * 3600_000L
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, JSONObject().put("tt1",
            JSONObject().put("s", CinemaOnly.HIDDEN).put("at", at).put("y", y).put("o", day - 10).put("sl", true).put("b", true)).toString())
        CinemaOnly.load(a, "key")
        var told = 0
        CinemaOnly.onChange = { told++ }
        val turned = CinemaOnly.turned
        try {
            withTmdb({ null }) {
                runCheck("tt1", y)
                assertTrue(CinemaOnly.hides("tt1"))
                assertEquals(turned, CinemaOnly.turned) // no row is built again with it
                assertEquals(0, told)
                assertEquals(at, verdicts().getValue("tt1").at) // still due: the next screen back asks again
                assertEquals(R.string.in_cinemas, releaseWord(verdicts().getValue("tt1"), now, day))
                // A film never checked has no verdict to keep: a failed check shows it, as before.
                runCheck("tt2", y)
                assertFalse(CinemaOnly.hides("tt2"))
                assertEquals(CinemaOnly.OPEN, verdicts().getValue("tt2").state)
            }
            // TMDB back, with a home date reached: now it's out, and its row is built again.
            withTmdb({ dates(Triple("US", 3, onDay(day - 10)), Triple("US", 4, onDay(day))) }) {
                runCheck("tt1", y)
                assertFalse(CinemaOnly.hides("tt1"))
                assertEquals(turned + 1, CinemaOnly.turned)
                assertEquals(1, told)
            }
        } finally { CinemaOnly.onChange = null }
    }

    // M3: the 150-day window runs from the opening in the TV's country, not from a late opening or premiere abroad.
    @Test fun aLateOpeningAbroadDoesNotPutAFilmBackInTheaters() {
        val dec17 = epochDay("2026-12-17")!!
        val answer = dates(Triple("US", 3, "2026-07-03"), Triple("JP", 3, "2026-11-27"), Triple("FR", 1, "2026-12-10"))
        assertEquals(Release.OTHER, release(answer, dec17, "US")!!.first) // out in the US for five and a half months
        assertEquals(CinemaOnly.OPEN, judge(year, year, answer, dec17, "US") { error("add-ons asked") }!!.first)
        assertEquals(Release.CINEMAS, release(answer, dec17, "JP")!!.first) // three weeks into its run there
        assertEquals(Release.CINEMAS, release(answer, dec17, "DE")!!.first) // no date of its own: any country's
        // A limited run long ago and a wide opening lately, both in the TV's country: in theaters.
        assertEquals(Release.CINEMAS, release(dates(Triple("US", 2, "2026-05-01"), Triple("US", 3, "2026-12-04")), dec17, "US")!!.first)
        // Its own country's premiere alone isn't an opening: the others' dates decide, as for a country with none.
        assertEquals(Release.CINEMAS, release(dates(Triple("US", 1, "2026-03-01"), Triple("JP", 3, "2026-11-27")), dec17, "US")!!.first)
    }

    // S4: a film that turns hidden counts as a change, so a row kept with it is built again without it.
    // S5: a verdict from dates holds past 48 hours even with no opening day; the add-ons' word alone doesn't.
    @Test fun aNewlyHiddenFilmRebuildsItsRowAndADatedVerdictNeverGoesStale() = withSaved {
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        val y = java.time.LocalDate.ofEpochDay(day).year
        CinemaOnly.load(profile(), "key")
        val later = now + 3 * CinemaOnly.DAY_MS
        fun checked(id: String, answer: JSONObject): CinemaOnly.Check {
            val turned = CinemaOnly.turned
            withTmdb({ JSONObject(answer.toString()) }) { runCheck(id, y) }
            assertTrue(id, CinemaOnly.hides(id))
            assertEquals(id, turned + 1, CinemaOnly.turned)
            return verdicts().getValue(id)
        }
        val premiere = checked("tt1", dates(Triple("US", 1, onDay(day - 5)))) // a premiere only: in theaters, no opening day
        assertNull(premiere.opens)
        assertTrue(hidden(premiere, later))
        val streaming = checked("tt2", dates(Triple("US", 4, onDay(day + 20)))) // a streaming premiere still to come
        assertNull(streaming.opens)
        assertTrue(hidden(streaming, later))
        assertFalse(hidden(streaming, now + 21 * CinemaOnly.DAY_MS)) // its date reached while the TV was off
        val opened = checked("tt3", dates(Triple("US", 3, onDay(day - 5))))
        assertTrue(hidden(opened, later))
        // The flag is kept on disk, and a film with no dates (hidden by the add-ons' empty answer) still goes stale.
        CinemaOnly.save()
        val who = CinemaOnly::class.java.getDeclaredField("profile").apply { isAccessible = true }.get(CinemaOnly) as String
        val kept = JSONObject(Http.savedAnswer(CinemaOnly.file(who))!!)
        for (id in listOf("tt1", "tt2", "tt3")) assertTrue(id, kept.getJSONObject(id).getBoolean("b"))
        val undated = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now)
        assertTrue(hidden(undated, now + 3600_000L))
        assertFalse(hidden(undated, later))
    }

    /** Verdicts on disk for a new profile, read with [CinemaOnly.load]; each test has its own profile ids. */
    private fun withSaved(test: (dir: java.io.File) -> Unit) {
        val old = Http.saved
        val dir = java.nio.file.Files.createTempDirectory("cinema").toFile()
        try { Http.saved = dir; test(dir) } finally { Http.saved = old; dir.deleteRecursively() }
    }

    private fun profile() = java.util.UUID.randomUUID().toString()

    private fun saved(vararg checks: Pair<String, CinemaOnly.Check>) = JSONObject().apply {
        checks.forEach { (id, c) -> put(id, JSONObject().put("s", c.state).put("at", c.at).put("y", c.year).put("t", c.tmdb)) }
    }.toString()

    private fun film(id: String, year: Int) = Meta(JSONObject().put("id", id).put("type", "movie").put("releaseInfo", "$year"))

    @Test fun discoveryResolvesLinkedTmdbMoviesToTheirImdbVerdict() = withSaved {
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null,
            saved("tt11" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, System.currentTimeMillis(), 11, year)))
        CinemaOnly.load(a, "key")
        assertTrue(leftOut(film("tmdb:11", year)))
        assertTrue(CinemaOnly.hides("tmdb:11"))
    }

    @Test fun seriesNeverInheritsAHiddenMoviesTmdbVerdict() = withSaved {
        val a = profile()
        val now = System.currentTimeMillis()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, saved(
            "tmdb:22" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 22, year),
            "tt33" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 33, year)))
        CinemaOnly.load(a, "key")
        for (id in listOf("tmdb:22", "tmdb:33")) {
            assertTrue(leftOut(film(id, year)))
            val show = Meta(JSONObject().put("id", id).put("type", "series"))
            assertFalse(leftOut(show))
            assertTrue(leftOutOfRow(film(id, year), emptySet()))
            assertFalse(leftOutOfRow(show, emptySet()))
            assertTrue(leftOutOfRow(show, setOf(id)))
            assertFalse(leftOutOfRow(show, setOf(id), ownList = true))
        }
    }

    @Test fun typedSearchFindsAHiddenFilmAndTheCatalogueStillLeavesItOut() = withSaved {
        val now = System.currentTimeMillis()
        val y = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, saved(
            "tt1" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 11, y),
            "tmdb:22" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 22, y)))
        CinemaOnly.load(a, "key")
        val hidden = film("tt1", y)
        val fresh = film("tt2", y)
        // Typed by name, it's found (its card says why it can't be played: [releaseWord]); the rows still leave it out.
        assertTrue(leftOut(hidden))
        assertEquals(listOf(hidden), searchMovies(listOf(hidden), 1))
        val tmdb = film("tmdb:33", y)
        val show = Meta(JSONObject().put("id", "tt9").put("type", "series"))
        assertEquals(listOf(hidden, fresh), searchMovies(listOf(show, hidden, fresh, tmdb, film("tt3", y)), 2))
        CinemaOnly.note(listOf(fresh, tmdb))
        assertEquals(listOf("tt2" to y, "tmdb:33" to y), CinemaOnly.takePending())
        val list = Watchlist("Saved", listOf(WatchTitle("tt1", "movie", "Saved film", null, null)))
        assertEquals("tt1", list.page(0, 0).metas!!.single().id)
        val rows = listOf(11, 22).map { JSONObject().put("id", it) }
        assertTrue(ExploreCatalogue.catalogueTitles(ExploreQuery(), rows).isEmpty())
        assertEquals(rows, ExploreCatalogue.catalogueTitles(ExploreQuery(type = "series"), rows))
        assertEquals(rows, ExploreCatalogue.catalogueTitles(ExploreQuery(person = Person(1, "Actor", "actor", null)), rows))
    }

    @Test fun onlyRecentOldOutVerdictsAreQueuedOnceAndRollbackKeepsTheOldCache() = withSaved {
        val now = System.currentTimeMillis()
        val y = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
        val a = profile()
        val old = "chadflix:cinema-only:" + CinemaOnly.owner(a, "key")
        val data = saved(
            "tt1" to CinemaOnly.Check(CinemaOnly.OUT, null, now, 11, y),
            "tt2" to CinemaOnly.Check(CinemaOnly.OUT, null, now - CinemaOnly.THEATRICAL_DAYS * CinemaOnly.DAY_MS, 22, y),
            "tt3" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 33, y),
            "tt4" to CinemaOnly.Check(CinemaOnly.OPEN, null, now, 44, y))
        Http.keep(old, null, data)
        CinemaOnly.load(a, "key")
        CinemaOnly.note(listOf(film("tt1", y)))
        assertEquals(listOf("tt1" to y), CinemaOnly.takePending())
        assertTrue(CinemaOnly.hidesTmdb(33))
        CinemaOnly.save() // still OUT after the new check
        CinemaOnly.load(profile(), "key")
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.takePending().isEmpty())
        assertTrue(CinemaOnly.hidesTmdb(33))
        assertEquals(data, Http.savedAnswer(old))
    }

    @Test fun verdictsAreKeptPerProfileAndSurviveARestart() = withSaved {
        val now = System.currentTimeMillis()
        val thisYear = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
        val a = profile()
        val b = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, saved("tt1" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now - 3600_000L, 77, thisYear),
            "tt2" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now - 49 * 3600_000L, 0, thisYear)))
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.hides("tt1"))
        assertTrue(CinemaOnly.hidesTmdb(77))
        assertFalse(CinemaOnly.hides("tt2")) // 49 hours old: shown until checked again
        // Saved and read back: the file is rewritten from memory.
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, "{}")
        CinemaOnly.save()
        CinemaOnly.load(b, "key")
        assertFalse(CinemaOnly.hides("tt1")) // the other profile's add-ons never said so
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.hides("tt1"))
    }

    @Test fun aProfileNumberTakenByAnotherSignInStartsAfresh() = withSaved {
        val now = System.currentTimeMillis()
        val thisYear = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "old")), null, saved("tt4" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 0, thisYear)))
        CinemaOnly.load(a, "old")
        assertTrue(CinemaOnly.hides("tt4"))
        CinemaOnly.load(a, "new") // the profile was removed and another account took its number, in the same session
        assertFalse(CinemaOnly.hides("tt4"))
        CinemaOnly.save()
        CinemaOnly.load(profile(), "x")
        CinemaOnly.load(a, "new") // and read again (as after a restart), from its own file
        assertFalse(CinemaOnly.hides("tt4"))
    }

    @Test fun aVerdictFromAClockThatWasAheadIsStaleAndDue() {
        val now = today * CinemaOnly.DAY_MS
        val ahead = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now + 7 * CinemaOnly.DAY_MS)
        assertFalse(hidden(ahead, now))
        assertTrue(due(ahead, now))
        assertFalse(due(CinemaOnly.Check(CinemaOnly.OUT, null, now + CinemaOnly.DAY_MS, slate = CinemaOnly.Slate(false, null, null)), now))
    }

    @Test fun onlyAFreshHiddenVerdictHidesAndMarks() {
        val now = today * CinemaOnly.DAY_MS
        assertTrue(hidden(CinemaOnly.Check(CinemaOnly.HIDDEN, null, now), now))
        assertFalse(hidden(CinemaOnly.Check(CinemaOnly.HIDDEN, null, now), now + CinemaOnly.STALE_MS))
        assertFalse(hidden(CinemaOnly.Check(CinemaOnly.OPEN, null, now), now))
        assertFalse(hidden(CinemaOnly.Check(CinemaOnly.OUT, null, now), now))
        // A first empty answer kept by the cinema-3 test build: shown, and asked again like any other.
        val kept = CinemaOnly.Check("empty", null, now)
        assertFalse(hidden(kept, now))
        assertTrue(due(kept, now + CinemaOnly.RECHECK_MS))
    }

    @Test fun aHiddenFilmLeavingCountsAsAChange() = withSaved {
        val now = System.currentTimeMillis()
        val thisYear = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, saved("tt5" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 0, thisYear - 2)))
        CinemaOnly.load(a, "key")
        var told = 0
        CinemaOnly.onChange = { told++ }
        try {
            CinemaOnly.note(listOf(film("tt5", thisYear - 2))) // no longer recent: shown again, its cards lose the mark
            assertEquals(1, told)
        } finally { CinemaOnly.onChange = null }
    }

    @Test fun aHiddenFilmThatIsNoLongerRecentIsShownAtNewYear() = withSaved {
        val now = System.currentTimeMillis()
        val thisYear = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).get(java.util.Calendar.YEAR)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, saved("tt3" to CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, 0, thisYear - 2)))
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.hides("tt3"))
        val before = CinemaOnly.turned
        CinemaOnly.note(listOf(film("tt3", thisYear - 2)))
        assertFalse(CinemaOnly.hides("tt3"))
        assertEquals(before + 1, CinemaOnly.turned) // its row is built again, with it
    }

    @Test fun tmdbDatesAreReadAsUtcDays() {
        assertEquals(epochDay("2026-12-08")!! + 1, epochDay("2026-12-09T00:00:00.000Z"))
        assertNull(epochDay(""))
        assertNull(epochDay("soon"))
    }

    /** Owner, 2026-12-15: Notify Me goes by the dates alone; a home date reached is out, whatever the add-ons have. */
    @Test fun aReleaseIsSlatedOnlyWhileItsDateIsToCome() {
        val future = slateOf(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-11")), today)
        assertTrue(future.on(today))
        assertEquals(epochDay("2026-12-11"), future.next)
        assertEquals(epochDay("2026-11-20"), future.opens)
        assertFalse(future.on(today + 3)) // its day: out, not "Notify Me"
        // I Play Rocky: the date is today.
        assertFalse(slateOf(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-08")), today).on(today))
        // In theaters with the home date TBD; announced with no date at all.
        assertTrue(slateOf(dates(Triple("US", 3, "2026-11-20")), today).on(today))
        assertTrue(slateOf(JSONObject().put("id", 42).put("results", JSONArray()), today).on(today))
        // An old theatrical run with no home date isn't coming.
        assertFalse(slateOf(dates(Triple("US", 3, "2026-01-20")), today).on(today))
        // The US dates first: another country's digital date doesn't make a US-TBD film out.
        assertTrue(slateOf(dates(Triple("US", 3, "2026-11-20"), Triple("GB", 4, "2026-11-30")), today).on(today))
        assertFalse(slateOf(dates(Triple("GB", 3, "2026-11-20"), Triple("GB", 4, "2026-11-30")), today).on(today))
        assertFalse(slateOf(null, today).on(today)) // no answer: unknown, never offered
    }

    @Test fun aSlateIsKeptWithTheVerdict() {
        val check = CinemaOnly.Check(CinemaOnly.OUT, null, today * CinemaOnly.DAY_MS, slate = CinemaOnly.Slate(true, today + 3, null))
        // Out with a copy ahead of its date: still asked again until the date, as the title page goes by it.
        assertTrue(due(check, today * CinemaOnly.DAY_MS + CinemaOnly.RECHECK_MS))
        val later = today * CinemaOnly.DAY_MS + CinemaOnly.RECHECK_MS
        assertFalse(due(CinemaOnly.Check(CinemaOnly.OUT, null, today * CinemaOnly.DAY_MS, slate = CinemaOnly.Slate(false, null, null)), later))
        // Out with no slate: saved before slates (by .26's "a home date in any country" rule), so asked once more (gallerist.md).
        assertTrue(due(CinemaOnly.Check(CinemaOnly.OUT, null, today * CinemaOnly.DAY_MS), later))
        assertFalse(due(CinemaOnly.Check(CinemaOnly.OUT, null, today * CinemaOnly.DAY_MS), today * CinemaOnly.DAY_MS + 60_000L)) // not at once
    }

    // gallerist.md: an old out verdict with no slate is asked when a screen shows it, then writes a slate and stays put.
    @Test fun anOldOutVerdictWithNoSlateIsAskedOnceWhenShownAndThenKeepsItsSlate() = withSaved {
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        val y = java.time.LocalDate.ofEpochDay(day).year
        val a = profile()
        val old = JSONObject().put("s", CinemaOnly.OUT).put("at", now - 2 * CinemaOnly.DAY_MS).put("y", y)
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, JSONObject().put("tt9401", old).put("tt9402", JSONObject(old.toString())).toString())
        CinemaOnly.load(a, "key")
        assertTrue(due(verdicts().getValue("tt9401"), now))
        assertFalse(CinemaOnly.hides("tt9401"))
        // The Gallerist's kind: in US theaters, Netflix abroad already: one good copy makes it playable.
        val abroad = dates(Triple("US", 3, onDay(day - 15)), Triple("GB", 4, onDay(day - 15)))
        var asked = 0
        withTmdb({ JSONObject(abroad.toString()) }) {
            withSources({ asked++; 1 }) { runCheck("tt9401", y) }
        }
        assertEquals(1, asked)
        assertTrue(CinemaOnly.early("tt9401"))
        assertNotNull(verdicts().getValue("tt9401").slate)
        // One really out (a US home date reached): a slate not slated, never due again.
        val out = dates(Triple("US", 3, onDay(day - 40)), Triple("US", 4, onDay(day - 5)))
        withTmdb({ JSONObject(out.toString()) }) { withSources({ error("add-ons asked") }) { runCheck("tt9402", y) } }
        val kept = verdicts().getValue("tt9402")
        assertEquals(CinemaOnly.OUT, kept.state)
        assertEquals(false, kept.slate?.slated)
        assertFalse(due(kept, System.currentTimeMillis() + 30 * CinemaOnly.DAY_MS))
    }

    /**
     * Recheck must-fix 1: a calendar film's dates, then the title page's check (the calendar's answer, nothing asked again),
     * then a check that fails: its dates and Notify Me stay. A film with no dates and a failed ask stays unknown, never "out".
     */
    @Test fun aFailedCheckKeepsTheCalendarsDatesAndReusesItsAnswer() {
        val now = localEpochDay()
        val year = java.time.LocalDate.ofEpochDay(now).year
        val us = JSONObject().put("iso_3166_1", "US").put("release_dates", JSONArray()
            .put(JSONObject().put("type", 4).put("release_date", java.time.LocalDate.ofEpochDay(now + 20).toString() + "T00:00:00.000Z")))
        val details = JSONObject().put("release_dates", JSONObject().put("results", JSONArray().put(us)))
        var asked = 0
        val tmdb = CinemaOnly.askDates
        try {
            CinemaOnly.askDates = { asked++; null } // TMDB times out
            CinemaOnly.noteDates("tt9001", 9001, CinemaOnly.calendarDates(details))
            assertTrue(CinemaOnly.slated("tt9001"))
            runCheck("tt9001", year)
            assertEquals(0, asked)
            assertTrue(CinemaOnly.slated("tt9001"))
            CinemaOnly::class.java.getDeclaredField("answers").apply { isAccessible = true }
                .let { (it.get(CinemaOnly) as MutableMap<*, *>).clear() } // ten minutes on, the kept answer gone
            runCheck("tt9001", year) // the next check fails
            assertEquals(1, asked)
            assertTrue(CinemaOnly.slated("tt9001"))
            assertFalse(CinemaOnly.waitsForDates("tt9001", year))
            runCheck("tt9002", year)
            assertNull(CinemaOnly.slate("tt9002"))
            assertTrue(CinemaOnly.waitsForDates("tt9002", year)) // the title page still asks for its dates
        } finally { CinemaOnly.askDates = tmdb }
    }

    /** Recheck must-fix 7: dates are read without a date formatter, as strictly as before. */
    @Test fun releaseDatesParseStrictly() {
        assertEquals(java.time.LocalDate.of(2026, 1, 12).toEpochDay(), epochDay("2026-01-12T00:00:00.000Z"))
        assertNull(epochDay("2026-02-30T00:00:00.000Z"))
        assertNull(epochDay("soon"))
    }

    /** Recheck5 must-fix 1: the title page's dates and its check, at the same moment on a cold film, ask TMDB once. */
    @Test fun datesAndCheckTogetherAskOnce() {
        val year = java.time.LocalDate.ofEpochDay(localEpochDay()).year
        val us = JSONObject().put("iso_3166_1", "US").put("release_dates", JSONArray()
            .put(JSONObject().put("type", 4).put("release_date", java.time.LocalDate.ofEpochDay(localEpochDay() + 20).toString() + "T00:00:00.000Z")))
        val tmdb = CinemaOnly.askDates
        try {
            for ((film, reply) in listOf("tt9101" to JSONObject().put("results", JSONArray().put(us)), "tt9102" to null)) {
                val asked = java.util.concurrent.atomic.AtomicInteger()
                val first = java.util.concurrent.CountDownLatch(1)
                CinemaOnly.askDates = { asked.incrementAndGet(); first.countDown(); Thread.sleep(300); reply?.let { JSONObject(it.toString()) } }
                val page = Thread { CinemaOnly.dates(film, year) }.apply { start() }
                first.await(5, java.util.concurrent.TimeUnit.SECONDS) // the slow answer under way
                val checker = Thread { runCheck(film, year) }.apply { start() }
                page.join(5000); checker.join(5000)
                assertEquals(film, 1, asked.get())
                assertEquals(reply != null, CinemaOnly.slated(film))
                CinemaOnly.dates(film, year) // a failure is kept half a minute, a success ten: no third ask
                assertEquals(film, 1, asked.get())
            }
        } finally { CinemaOnly.askDates = tmdb }
    }

    /** Recheck5 must-fix 2: a calendar film whose details lack a dates section keeps the slate it had; an empty one is undated. */
    @Test fun calendarDetailsWithoutDatesKeepTheSlate() {
        val us = JSONObject().put("iso_3166_1", "US").put("release_dates", JSONArray()
            .put(JSONObject().put("type", 4).put("release_date", java.time.LocalDate.ofEpochDay(localEpochDay() + 20).toString() + "T00:00:00.000Z")))
        CinemaOnly.noteDates("tt9201", 9201, CinemaOnly.calendarDates(JSONObject().put("release_dates", JSONObject().put("results", JSONArray().put(us)))))
        assertTrue(CinemaOnly.slated("tt9201"))
        assertNull(CinemaOnly.calendarDates(JSONObject()))
        CinemaOnly.noteDates("tt9201", 9201, CinemaOnly.calendarDates(JSONObject()))
        assertTrue(CinemaOnly.slated("tt9201"))
        assertTrue(CinemaOnly.slated("tmdb:9201"))
        assertEquals(localEpochDay() + 20, CinemaOnly.slate("tt9201")?.next) // its date kept
        CinemaOnly.noteDates("tt9201", 9201, CinemaOnly.calendarDates(JSONObject().put("release_dates", JSONObject().put("results", JSONArray()))))
        assertNull(CinemaOnly.slate("tt9201")?.next) // undated
    }

    /** Recheck6 must-fix 3: a slow film's answer, kept after a quicker one asked later, never makes that one look old. */
    @Test fun aSlowAnswerKeepsANewerOne() {
        val year = java.time.LocalDate.ofEpochDay(localEpochDay()).year
        val asked = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val slowAsked = java.util.concurrent.CountDownLatch(1)
        val quickDone = java.util.concurrent.CountDownLatch(1)
        val tmdb = CinemaOnly.askDates
        try {
            CinemaOnly.askDates = { id ->
                asked.merge(id, 1, Int::plus)
                if (id == "tt9401") { slowAsked.countDown(); quickDone.await(5, java.util.concurrent.TimeUnit.SECONDS) }
                JSONObject().put("results", JSONArray())
            }
            val slow = Thread { CinemaOnly.dates("tt9401", year) }.apply { start() }
            slowAsked.await(5, java.util.concurrent.TimeUnit.SECONDS)
            Thread.sleep(30) // the quicker answer is kept well after the slow one was asked
            CinemaOnly.dates("tt9402", year)
            quickDone.countDown()
            slow.join(5000)
            CinemaOnly.dates("tt9402", year) // its title page's check: the kept answer, no second GET
            assertEquals(1, asked["tt9402"])
            assertEquals(1, asked["tt9401"])
        } finally { CinemaOnly.askDates = tmdb }
    }

    /** Recheck6 must-fix 5: missing or broken results are unknown on both paths, so a film known out stays out; a real [] is undated. */
    @Test fun missingResultsAreUnknown() {
        val year = java.time.LocalDate.ofEpochDay(localEpochDay()).year
        val past = JSONObject().put("results", JSONArray().put(JSONObject().put("iso_3166_1", "US").put("release_dates", JSONArray()
            .put(JSONObject().put("type", 4).put("release_date", java.time.LocalDate.ofEpochDay(localEpochDay() - 30).toString() + "T00:00:00.000Z")))))
        CinemaOnly.noteDates("tt9501", 9501, CinemaOnly.calendarDates(JSONObject().put("release_dates", past)))
        assertFalse(CinemaOnly.slated("tt9501")) // out at home
        for (broken in listOf(JSONObject(), JSONObject().put("results", "soon"), JSONObject().put("results", JSONArray().put(JSONObject())))) {
            assertNull(broken.toString(), CinemaOnly.calendarDates(JSONObject().put("release_dates", broken)))
            CinemaOnly.noteDates("tt9501", 9501, CinemaOnly.calendarDates(JSONObject().put("release_dates", broken)))
            assertFalse(CinemaOnly.slated("tt9501"))
            assertFalse(CinemaOnly.slated("tmdb:9501"))
        }
        val tmdb = CinemaOnly.askDates
        try {
            CinemaOnly.askDates = { JSONObject() } // TMDB's answer with no results
            assertNull(CinemaOnly.dates("tt9502", year))
            assertNull(CinemaOnly.slate("tt9502"))
            CinemaOnly.askDates = { JSONObject().put("results", JSONArray()) } // announced, no dates yet: undated, the owner's rule
            assertTrue(CinemaOnly.dates("tt9503", year)!!.slated)
            assertNotNull(CinemaOnly.calendarDates(JSONObject().put("release_dates", JSONObject().put("results", JSONArray()))))
        } finally { CinemaOnly.askDates = tmdb }
    }

    /** Recheck7 must-fix 1: a US date TMDB can't read never announces a film; a home release past anywhere wins, else unknown. */
    @Test fun anUnreadableUsDateIsNeverAnAnnouncement() {
        val year = java.time.LocalDate.ofEpochDay(localEpochDay()).year
        fun day(offset: Long) = java.time.LocalDate.ofEpochDay(localEpochDay() + offset).toString() + "T00:00:00.000Z"
        fun dates(us: String, gb: String) = JSONObject().put("results", JSONArray()
            .put(JSONObject().put("iso_3166_1", "US").put("release_dates", JSONArray().put(JSONObject().put("type", 4).put("release_date", us))))
            .put(JSONObject().put("iso_3166_1", "GB").put("release_dates", JSONArray().put(JSONObject().put("type", 4).put("release_date", gb)))))
        val outInGb = dates("unknown", day(-300))
        CinemaOnly.noteDates("tt9601", 9601, CinemaOnly.calendarDates(JSONObject().put("release_dates", outInGb)))
        assertFalse(CinemaOnly.slated("tt9601"))
        assertFalse(CinemaOnly.slated("tmdb:9601"))
        val tmdb = CinemaOnly.askDates
        try {
            CinemaOnly.askDates = { JSONObject(outInGb.toString()) } // a cold title lookup, the same answer
            assertFalse(CinemaOnly.dates("tt9602", year)!!.slated)
            assertFalse(CinemaOnly.slated("tt9602"))
            // Nothing past anywhere: unknown, so the slate known before stays.
            val soonInGb = dates("unknown", day(40))
            assertNull(CinemaOnly.calendarDates(JSONObject().put("release_dates", soonInGb)))
            CinemaOnly.noteDates("tt9603", 9603, CinemaOnly.calendarDates(JSONObject().put("release_dates", dates(day(20), day(40)))))
            assertTrue(CinemaOnly.slated("tt9603"))
            CinemaOnly.noteDates("tt9603", 9603, CinemaOnly.calendarDates(JSONObject().put("release_dates", soonInGb)))
            assertEquals(localEpochDay() + 20, CinemaOnly.slate("tt9603")?.next)
            CinemaOnly.askDates = { JSONObject(soonInGb.toString()) }
            assertNull(CinemaOnly.dates("tt9604", year))
        } finally { CinemaOnly.askDates = tmdb }
    }

    // ---------- A good copy of a film in theaters (owner 2026-12-18) ----------

    /** The runtime the add-ons' last answer was judged over ([withSources]). */
    private var sourcesRuntime: Int? = null
    /** Runs [block] with the add-ons answering [count] (asked for any ready copy, need 0, or that many agreeing good-copy groups). */
    private fun withSources(count: (need: Int) -> Int?, block: () -> Unit) {
        val field = CinemaOnly::class.java.getDeclaredField("sources").apply { isAccessible = true }
        val was = field.get(CinemaOnly)
        try { field.set(CinemaOnly, { _: String, need: Int, runtime: Int, _: () -> Int -> sourcesRuntime = runtime; count(need) }); block() } finally { field.set(CinemaOnly, was) }
    }
    /** A cached Torrentio copy named [name] (its group at the end) of [gb] GB. */
    private fun copy(name: String, gb: Double = 8.0) = Stream.from(JSONObject().put("name", "[RD+] Torrentio")
        .put("description", "$name\n👤 9 💾 $gb GB ⚙️ TorrentGalaxy").put("url", "https://example.org/video"))!!

    // The owner's two films' kind of data on 2026-12-18 (US): open in US theaters within 150 days with no home date reached
    // (Focker In-Law: Nov 25, its digital date Dec 29 still to come; a film with no digital date at all the same).
    @Test fun aFilmInTheatersWithAGoodCopyShowsWithItsLabelAndWithoutOneStaysHidden() = withSaved {
        val dec18 = epochDay("2026-12-18")!!
        val focker = dates(Triple("US", 3, "2026-11-25"), Triple("GB", 3, "2026-11-25"), Triple("US", 4, "2026-12-29"))
        val undated = dates(Triple("US", 1, "2026-01-24"), Triple("US", 3, "2026-12-04"))
        for (answer in listOf(focker, undated)) {
            assertEquals(Release.CINEMAS, release(answer, dec18, "US")!!.first)
            // The 2 GB "(other)" 1080p file the owner saw: ready, but no release tag, so not a good copy.
            val other = listOf(source("Focker-in-Law (other) 1080p 2 GB .mkv"))
            assertEquals(1, readyCount(other, tv))
            assertEquals(0, goodGroups(other, tv, 120).size)
            assertEquals(CinemaOnly.HIDDEN, judge(year, year, answer, dec18, "US") { goodGroups(other, tv, 120).size }!!.first)
            assertEquals(CinemaOnly.HIDDEN, judge(year, year, answer, dec18, "US") { null }!!.first) // no answer: its dates hide it
            // 2026-12-19: no home date reached anywhere, so two release groups must agree on a good copy big enough for it.
            for (name in listOf("Movie.2026.1080p.WEB-DL", "Movie.2026.720p.WEBRip", "Movie.2026.1080p.BluRay.x264", "Movie.2026.1080p.REMUX")) {
                val two = listOf(copy("$name-FLUX"), copy("$name-BYNDR"))
                assertEquals(name, CinemaOnly.EARLY, judge(year, year, answer, dec18, "US") { goodGroups(two, tv, 120).size }!!.first)
                assertEquals(name, CinemaOnly.HIDDEN, judge(year, year, answer, dec18, "US") { goodGroups(two.take(1), tv, 120).size }!!.first)
            }
            for (name in listOf("Movie.2026.1080p.HDRip", "Movie.2026.HDTS", "Movie.2026.TC", "Movie.2026.HDCAM", "Movie.2026.WEB-DL.TS.1080p", "Movie.2026.DVDScr"))
                assertEquals(name, CinemaOnly.HIDDEN, judge(year, year, answer, dec18, "US") { goodGroups(listOf(copy("$name-A"), copy("$name-B")), tv, 120).size }!!.first)
        }
        // Shown in every row, in colour, labelled "In Theaters · Stream Available"; Play, not Notify Me; checked again.
        val now = dec18 * CinemaOnly.DAY_MS
        val early = CinemaOnly.Check(CinemaOnly.EARLY, epochDay("2026-12-29"), now, opens = epochDay("2026-11-25"),
            slate = slateOf(focker, dec18))
        assertFalse(hidden(early, now))
        assertFalse(leftOut(hidden(early, now), watched = false, hiding = false))
        assertEquals(R.string.in_theaters_stream, releaseWord(early, now, dec18))
        assertTrue(due(early, now + CinemaOnly.RECHECK_MS))

        // End to end (today's clock): the check asks the add-ons for good copies only, and a good copy found later turns the film.
        val a = profile()
        CinemaOnly.load(a, "key")
        var good = 0
        val asked = mutableListOf<Int>()
        val day = localEpochDay()
        val running = dates(Triple("US", 3, onDay(day - 23)), Triple("US", 4, onDay(day + 11)))
        withTmdb({ JSONObject(running.toString()) }) {
            withSources({ need -> asked += need; good }) {
                runCheck("tt34966140", java.time.LocalDate.ofEpochDay(day).year)
                assertTrue(CinemaOnly.hides("tt34966140"))
                assertFalse(CinemaOnly.early("tt34966140"))
                assertEquals(listOf(2), asked)
                val turned = CinemaOnly.turned
                var told = 0
                CinemaOnly.onChange = { told++ }
                try {
                    good = 2
                    forgetAnswers()
                    runCheck("tt34966140", java.time.LocalDate.ofEpochDay(day).year)
                } finally { CinemaOnly.onChange = null }
                assertFalse(CinemaOnly.hides("tt34966140"))
                assertTrue(CinemaOnly.early("tt34966140"))
                assertFalse(CinemaOnly.slated("tt34966140")) // no Notify Me in its poster menu; a room can play it
                assertEquals(turned + 1, CinemaOnly.turned) // a row built without it is built again
                assertEquals(1, told) // the cards follow
            }
        }
    }

    /** TMDB's release dates for The Gallerist (tt34382912) and Focker In-Law (tt34966140) as they were on 2026-12-18. */
    private val gallerist = dates(*(listOf("AU", "BR", "DE", "GB", "IE", "IL", "IT", "JP", "KR", "PH", "RO", "SA", "SG", "TR")
        .map { Triple(it, 4, "2026-12-04") } + listOf(Triple("PR", 2, "2026-12-17"), Triple("US", 1, "2026-01-24"),
        Triple("US", 1, "2026-11-01"), Triple("US", 3, "2026-12-04"))).toTypedArray())
    private val focker = dates(*(listOf("AE", "AR", "AU", "BR", "CH", "DE", "FR", "IT", "MX").map { Triple(it, 3, "2026-11-26") } +
        listOf(Triple("GB", 3, "2026-11-25"), Triple("JP", 3, "2027-01-08"), Triple("NL", 2, "2026-11-21"),
        Triple("US", 3, "2026-11-25"), Triple("US", 4, "2026-12-29"))).toTypedArray())

    // Owner 2026-12-18 (option B): The Gallerist streams on Netflix abroad but is only in US theaters, so here it's in theaters:
    // hidden with no good copy, shown as "In Theaters · Stream Available" with one (the owner has one). Focker In-Law's only
    // copy is an untagged 2 GB "(other)" file: hidden until a good copy or its US digital date (Dec 29). 2026-12-19: its digital
    // date is still to come, so one group isn't enough; two must agree. The Gallerist's home date abroad, reached, needs one.
    @Test fun theOwnersTwoFilmsOnTheDay() {
        val dec18 = epochDay("2026-12-18")!!
        val now = dec18 * CinemaOnly.DAY_MS
        for ((answer, opened) in listOf(gallerist to "2026-12-04", focker to "2026-11-25")) {
            assertEquals(Release.CINEMAS, release(answer, dec18, "US")!!.first)
            assertEquals(epochDay(opened), opensOn(answer, "US"))
            assertTrue(slateOf(answer, dec18).on(dec18)) // its release still to come here: Notify Me, unless a good copy
        }
        assertNull(release(gallerist, dec18, "US")!!.second) // no US home date: "In Theaters Only", no countdown
        assertEquals(epochDay("2026-12-29"), release(focker, dec18, "US")!!.second)
        assertEquals(Release.OUT, release(gallerist, dec18, "GB")!!.first) // on Netflix in Britain: out there

        val web = listOf(source("[RD+] The.Gallerist.2026.1080p.NF.WEB-DL.DDP5.1 💾 6 GB"))
        val other = listOf(source("Focker-in-Law (other) 1080p 2 GB .mkv"))
        val gal = judge(year, year, gallerist, dec18, "US") { goodGroups(web, tv, 116).size }!!
        assertEquals(CinemaOnly.EARLY to null, gal)
        assertEquals(CinemaOnly.HIDDEN, judge(year, year, gallerist, dec18, "US") { goodGroups(other, tv, 116).size }!!.first)
        val fock = judge(year, year, focker, dec18, "US") { goodGroups(other, tv, 114).size }!!
        assertEquals(CinemaOnly.HIDDEN to epochDay("2026-12-29"), fock)
        assertEquals(CinemaOnly.HIDDEN, judge(year, year, focker, dec18, "US") { goodGroups(web, tv, 114).size }!!.first)
        val two = listOf(copy("Focker.In-Law.2026.1080p.AMZN.WEB-DL.DDP5.1.H.264-FLUX"), copy("Focker.In-Law.2026.2160p.WEB-DL.x265-BYNDR", 20.0))
        assertEquals(CinemaOnly.EARLY, judge(year, year, focker, dec18, "US") { goodGroups(two, tv, 114).size }!!.first)

        // The Gallerist: in every row, labelled, in colour. Focker In-Law: out of every row; Search says "In Theaters Only".
        val shown = CinemaOnly.Check(gal.first, gal.second, now, opens = opensOn(gallerist, "US"), slate = slateOf(gallerist, dec18))
        assertFalse(leftOut(hidden(shown, now), watched = false, hiding = false))
        assertEquals(R.string.in_theaters_stream, releaseWord(shown, now, dec18))
        val kept = CinemaOnly.Check(fock.first, fock.second, now, opens = opensOn(focker, "US"), slate = slateOf(focker, dec18), dated = true)
        assertTrue(leftOut(hidden(kept, now), watched = false, hiding = false))
        assertEquals(R.string.in_cinemas, releaseWord(kept, now, dec18))
        // On Dec 29 its US digital date makes Focker In-Law out, whatever the add-ons have.
        assertEquals(CinemaOnly.OUT, judge(year, year, focker, epochDay("2026-12-29")!!, "US") { error("add-ons asked") }!!.first)
    }

    // Hidden verdicts written before a good copy counted are asked again at once, so one with a good copy is back on the first Home.
    @Test fun hiddenVerdictsFromBeforeGoodCopiesCountedAreAskedAgainAtOnce() = withSaved {
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        val y = java.time.LocalDate.ofEpochDay(day).year
        fun kept() = JSONObject().put("s", CinemaOnly.HIDDEN).put("at", now - 60_000L).put("y", y).put("o", day - 20).put("sl", true).put("b", true)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, JSONObject().put("tt1", kept()).put("tt2", kept().put("g", true)).toString())
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.hides("tt1")) // still hidden until it's asked
        val later = System.currentTimeMillis()
        assertTrue(due(verdicts().getValue("tt1"), later))
        assertFalse(due(verdicts().getValue("tt2"), later)) // this build's: on its own timer
    }

    // ---------- review-fable.md fix pass (2026-12-18) ----------

    private val timers get() = CinemaOnly::class.java.getDeclaredField("timers").apply { isAccessible = true }.get(CinemaOnly)
        as Map<String, java.util.concurrent.ScheduledFuture<*>>
    private val unknowns get() = CinemaOnly::class.java.getDeclaredField("unknowns").apply { isAccessible = true }.get(CinemaOnly)
        as Map<String, Int>
    private val hourly = CinemaOnly.SECOND_ASK_MS - 60_000L..CinemaOnly.SECOND_ASK_MS * 11 / 10
    private val fourHourly = CinemaOnly.RECHECK_MS - 60_000L..CinemaOnly.RECHECK_MS * 11 / 10

    @Test fun aClosedPageSkipsItsTurnAndOneDeadlineBoundsTheWholeJob() {
        var open = true
        val queued = CinemaOnly.Page({ open })
        assertTrue(queued.left() in 44_000..45_000)
        open = false
        queued.run { error("closed page ran") }
        assertEquals(0, queued.left())
        // The deadline must pass while the job runs, not while it waits for a worker: start both workers first.
        repeat(2) { CinemaOnly.Page({ true }).run {} }
        val started = System.nanoTime()
        val page = CinemaOnly.Page({ true }, started + 1_000_000_000L)
        val interrupted = java.util.concurrent.CountDownLatch(1)
        page.run {
            try { Thread.sleep(5_000) } catch (_: InterruptedException) { interrupted.countDown() }
        }
        assertTrue(interrupted.await(2, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(System.nanoTime() - started < 3_000_000_000L)
        assertEquals(0, page.left())
    }

    @Test fun backReleasesTheNextPageEvenWhenTheFirstSocketIgnoresCancellation() {
        val open = AtomicBoolean(true)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val next = CountDownLatch(1)
        CinemaOnly.titlePage.execute {
            CinemaOnly.Page(open::get).run {
                entered.countDown()
                try { release.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) {
                    cancelled.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
        }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            Thread.sleep(50) // the first job has started and its caller is waiting
            open.set(false)
            CinemaOnly.titlePage.execute { CinemaOnly.Page({ true }).run { next.countDown() } }
            assertTrue("next page still queued", next.await(1, TimeUnit.SECONDS))
            assertTrue("first job not cancelled", cancelled.await(1, TimeUnit.SECONDS))
        } finally { release.countDown() }
    }

    @Test fun aPageCheckNeverSubmitsToTheSharedTmdbPool() {
        val pool = Tmdb.pool as java.util.concurrent.ThreadPoolExecutor
        val before = pool.taskCount
        var ran = false
        CinemaOnly.Page({ true }).run { ran = true }
        assertTrue(ran)
        assertEquals(before, pool.taskCount)
    }

    @Test fun aPageNeverHoldsTheWorkerBehindItsOwnFilm() {
        val held = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val page = Tmdb.pool.submit {
            CinemaOnly.owning("tt9140", CinemaOnly.Page({ true })) {
                held.countDown()
                release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        try {
            assertTrue(held.await(2, java.util.concurrent.TimeUnit.SECONDS))
            CinemaOnly.owning("tt9140") { error("duplicate check") }
            var next = false
            CinemaOnly.owning("tt9141") { next = true }
            assertTrue(next && !page.isDone)
        } finally { release.countDown(); page.get(2, java.util.concurrent.TimeUnit.SECONDS) }
    }

    @Test fun aFailedStaleOutRecheckKeepsOutAndBacksOffForAnHour() = withSaved {
        CinemaOnly.load(profile(), "key")
        val year = java.time.LocalDate.now().year
        val kept = CinemaOnly.Check(CinemaOnly.OUT, null, System.currentTimeMillis() - CinemaOnly.DAY_MS, year = year)
        verdicts()["tt9142"] = kept
        assertTrue(due(kept, System.currentTimeMillis()))
        withTmdb({ null }) { runCheck("tt9142", year) }
        assertTrue(kept === verdicts()["tt9142"])
        val retry = timers.getValue("tt9142")
        try {
            assertTrue(retry.getDelay(TimeUnit.MILLISECONDS) in hourly)
            assertFalse(CinemaOnly.pageAsks("tt9142"))
            CinemaOnly.note(listOf(film("tt9142", year)))
            assertTrue(CinemaOnly.takePending().isEmpty())
            assertTrue(timers["tt9142"] === retry)
        } finally { retry.cancel(false) }
        assertTrue(CinemaOnly.pageAsks("tt9142"))
    }

    @Test fun onlyTimedChecksSpendTheHourlyRetries() = withSaved {
        CinemaOnly.load(profile(), "key")
        val day = localEpochDay()
        val y = java.time.LocalDate.ofEpochDay(day).year
        val id = "tt9143"
        try {
            withTmdb({ dates(Triple("US", 3, onDay(day - 15))) }) {
                withSources({ null }) {
                    runCheck(id, y, timed = false) // first row
                    assertNull(unknowns[id])
                    runCheck(id, y)
                    val first = timers.getValue(id)
                    repeat(4) { runCheck(id, y, CinemaOnly.Page({ true }), timed = false) }
                    assertEquals(1, unknowns[id])
                    assertTrue(first === timers[id])
                    repeat(CinemaOnly.UNKNOWN_RETRIES - 1) { runCheck(id, y) }
                    assertTrue(timers.getValue(id).getDelay(java.util.concurrent.TimeUnit.MILLISECONDS) in hourly)
                    runCheck(id, y)
                    assertTrue(timers.getValue(id).getDelay(java.util.concurrent.TimeUnit.MILLISECONDS) in fourHourly)
                }
            }
        } finally { timers[id]?.cancel(false) }
    }

    @Test fun anAddOnWithNoAnswerIsAskedHourlyThreeTimesThenEveryFour() = withSaved {
        CinemaOnly.load(profile(), "key")
        val day = localEpochDay()
        val y = java.time.LocalDate.ofEpochDay(day).year
        val inTheaters = dates(Triple("US", 3, onDay(day - 15))) // no home date: the good-copy ask decides
        var tmdb = inTheaters
        fun next() = timers.getValue("tt9301").getDelay(java.util.concurrent.TimeUnit.MILLISECONDS)
        var good: Int? = null
        val field = CinemaOnly::class.java.getDeclaredField("sources").apply { isAccessible = true }
        val was = field.get(CinemaOnly)
        val waits = mutableListOf<Int>()
        try {
            field.set(CinemaOnly, { _: String, _: Int, _: Int, wait: () -> Int -> waits += wait(); good })
            withTmdb({ JSONObject(tmdb.toString()) }) {
                repeat(CinemaOnly.UNKNOWN_RETRIES) {
                    forgetAnswers(); runCheck("tt9301", y)
                    assertTrue(CinemaOnly.hides("tt9301"))
                    assertTrue("ask ${it + 1}: ${next()}", next() in hourly)
                }
                forgetAnswers(); runCheck("tt9301", y) // still no answer: a dead add-on isn't asked every hour for good
                assertTrue("${next()}", next() in fourHourly)
                good = 0; forgetAnswers(); runCheck("tt9301", y) // a real answer: no good copy
                assertTrue("${next()}", next() in fourHourly)
                good = null; forgetAnswers(); runCheck("tt9301", y) // the count starts again
                assertTrue("${next()}", next() in hourly)
                // An answer of "out" (its home date come, no timer left) clears the count too.
                repeat(CinemaOnly.UNKNOWN_RETRIES) { forgetAnswers(); runCheck("tt9301", y) }
                assertEquals(CinemaOnly.UNKNOWN_RETRIES + 1, unknowns["tt9301"])
                tmdb = dates(Triple("US", 3, onDay(day - 15)), Triple("US", 4, onDay(day - 2)))
                forgetAnswers(); runCheck("tt9301", y)
                assertFalse(CinemaOnly.hides("tt9301"))
                assertFalse("tt9301" in unknowns)
            }
        } finally { field.set(CinemaOnly, was); timers.values.forEach { it.cancel(false) } }
        assertTrue(waits.all { it == CinemaOnly.SOURCES_WAIT_MS }) // the queue's wait; the title page's is Sources' own
    }

    // A playable film whose good-copy ask gets no answer keeps its label, and is asked on the same capped, spread hourly count.
    @Test fun aPlayableFilmsDeadAddOnIsAskedHourlyThreeTimesThenEveryFour() = withSaved {
        CinemaOnly.load(profile(), "key")
        val day = localEpochDay()
        val y = java.time.LocalDate.ofEpochDay(day).year
        val running = dates(Triple("US", 3, onDay(day - 23)), Triple("US", 4, onDay(day + 11)))
        fun next() = timers.getValue("tt9302").getDelay(java.util.concurrent.TimeUnit.MILLISECONDS)
        var good: Int? = 2
        try {
            withTmdb({ JSONObject(running.toString()) }) {
                withSources({ good }) {
                    runCheck("tt9302", y)
                    assertTrue(CinemaOnly.early("tt9302"))
                    good = null // the add-on with its copy is dead
                    repeat(CinemaOnly.UNKNOWN_RETRIES) {
                        forgetAnswers(); runCheck("tt9302", y)
                        assertTrue(CinemaOnly.early("tt9302"))
                        assertTrue("ask ${it + 1}: ${next()}", next() in hourly)
                    }
                    val spreadOut = spread("tt9302", CinemaOnly.SECOND_ASK_MS, retry = true) // like a hidden film's retry
                    assertTrue("${next()}", next() in spreadOut - 60_000L..spreadOut)
                    forgetAnswers(); runCheck("tt9302", y)
                    assertTrue(CinemaOnly.early("tt9302"))
                    assertTrue("${next()}", next() in fourHourly)
                    good = 2; forgetAnswers(); runCheck("tt9302", y) // it answers again: the count starts again
                    assertTrue(CinemaOnly.early("tt9302"))
                    assertFalse("tt9302" in unknowns)
                }
            }
        } finally { timers.values.forEach { it.cancel(false) } }
    }

    // Past the cap, a playable film's ask still never passes its streaming date's midnight (here three hours away: 9 PM on the TV).
    @Test fun aPlayableFilmsDeadAddOnIsStillAskedAtItsStreamingMidnight() {
        val zone = java.util.TimeZone.getDefault()
        val utcMin = (System.currentTimeMillis() / 60_000L % 1440).toInt()
        val offset = Math.floorMod(21 * 60 - utcMin, 1440).let { if (it > 14 * 60) it - 1440 else it }
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(
            "GMT${if (offset < 0) "-" else "+"}%02d:%02d".format(Math.abs(offset) / 60, Math.abs(offset) % 60)))
        try { withSaved {
            CinemaOnly.load(profile(), "key")
            val day = localEpochDay()
            val y = java.time.LocalDate.ofEpochDay(day).year
            val running = dates(Triple("US", 3, onDay(day - 23)), Triple("US", 4, onDay(day + 1)))
            fun next() = timers.getValue("tt9303").getDelay(java.util.concurrent.TimeUnit.MILLISECONDS)
            var good: Int? = 2
            try {
                withTmdb({ JSONObject(running.toString()) }) {
                    withSources({ good }) {
                        runCheck("tt9303", y)
                        assertTrue(CinemaOnly.early("tt9303"))
                        good = null
                        repeat(CinemaOnly.UNKNOWN_RETRIES + 1) { forgetAnswers(); runCheck("tt9303", y) }
                        assertTrue(CinemaOnly.early("tt9303"))
                        val flip = localMidnight(day + 1) - System.currentTimeMillis()
                        assertTrue("$flip", flip in 2 * 3600_000L..3 * 3600_000L + 60_000L)
                        assertTrue("${next()} vs $flip", next() in flip - 60_000L..flip + 1_000L) // the timer's own clock may run a few ms apart
                    }
                }
            } finally { timers.values.forEach { it.cancel(false) } }
        } } finally { java.util.TimeZone.setDefault(zone) }
    }

    // M1: a playable film's recheck that fails (the add-on with its copy times out; TMDB doesn't answer) keeps its label.
    @Test fun aFailedRecheckNeverTakesAPlayableFilmAway() = withSaved {
        val a = profile()
        CinemaOnly.load(a, "key")
        val day = localEpochDay()
        val y = java.time.LocalDate.ofEpochDay(day).year
        val running = dates(Triple("US", 3, onDay(day - 23)), Triple("US", 4, onDay(day + 11)))
        var tmdb: JSONObject? = running
        var good: Int? = 2 // two groups agree: its home date is still to come
        withTmdb({ tmdb?.let { JSONObject(it.toString()) } }) {
            withSources({ good }) {
                runCheck("tt34966140", y)
                assertTrue(CinemaOnly.early("tt34966140"))
                val turned = CinemaOnly.turned
                var told = 0
                CinemaOnly.onChange = { told++ }
                try {
                    good = null // the add-on timed out
                    forgetAnswers(); runCheck("tt34966140", y)
                    assertTrue(CinemaOnly.early("tt34966140"))
                    assertFalse(CinemaOnly.hides("tt34966140"))
                    tmdb = null; good = 2 // TMDB didn't answer (the TV just woke)
                    forgetAnswers(); runCheck("tt34966140", y)
                    assertTrue(CinemaOnly.early("tt34966140"))
                    assertFalse(CinemaOnly.slated("tt34966140")) // still Play, not Notify Me
                    assertEquals(turned, CinemaOnly.turned)
                    assertEquals(0, told) // no card moved or changed
                    // A real answer with no good copy does hide it.
                    tmdb = running; good = 0
                    forgetAnswers(); runCheck("tt34966140", y)
                    assertTrue(CinemaOnly.hides("tt34966140"))
                    assertFalse(CinemaOnly.early("tt34966140"))
                    assertEquals(1, told)
                } finally { CinemaOnly.onChange = null }
            }
        }
    }

    // S4: a title's own "Web" and a bare "UHD" aren't a good copy; a bare "WEB" tag after the year or resolution is.
    @Test fun aTitlesWebOrABareUhdIsNotAGoodCopy() {
        for (name in listOf("Madame.Web.2024.1080p.HDRip.x264.mkv", "Charlotte's Web 2026 1080p HDRip", "Film.2026.2160p.UHD.HDR10.x265-GRP.mkv",
                "Film.2026.BD50.iso"))
            assertFalse(name, source(name).goodCopy)
        for (name in listOf("Madame.Web.2024.1080p.WEB-DL.DDP5.1", "Film 2026 1080p WEB H264-GRP", "Film.2026.WEB.x264", "Film.2026.1080p.AMZN.WEB.H264",
                "Film.2026.2160p.UHD.BluRay.x265", "Film.2026.1080p.WEBRip", "Film.2026.REMUX"))
            assertTrue(name, source(name).goodCopy)
    }

    // N4: a playable verdict kept past the film's streaming date (the app was closed) is simply out: no label, no Notify Me.
    @Test fun aPlayableVerdictEndsAtItsStreamingDate() {
        val today = localEpochDay()
        val now = System.currentTimeMillis()
        val kept = CinemaOnly.Check(CinemaOnly.EARLY, today - 1, now - 5 * CinemaOnly.DAY_MS, opens = today - 30)
        assertFalse(early(kept, today))
        assertNull(releaseWord(kept, now, today))
        assertFalse(leftOut(hidden(kept, now), watched = false, hiding = false))
        val before = CinemaOnly.Check(CinemaOnly.EARLY, today + 1, now, opens = today - 30)
        assertTrue(early(before, today))
        assertEquals(R.string.in_theaters_stream, releaseWord(before, now, today))
    }

    // S3: only films a screen asked about lately are checked again on a timer, and the timers of films checked together spread out.
    @Test fun onlyFilmsOnAScreenLatelyAreRecheckedAndTheirTimersSpread() = withSaved {
        CinemaOnly.load(profile(), "key")
        val wanted = CinemaOnly::class.java.getDeclaredMethod("wanted", String::class.java, Long::class.javaPrimitiveType).apply { isAccessible = true }
        fun wants(id: String, at: Long) = wanted.invoke(CinemaOnly, id, at) as Boolean
        val now = System.currentTimeMillis()
        assertFalse(wants("tt7001", now))
        CinemaOnly.note(listOf(film("tt7001", java.time.LocalDate.ofEpochDay(localEpochDay()).year)))
        assertTrue(wants("tt7001", System.currentTimeMillis()))
        assertFalse(wants("tt7001", now + CinemaOnly.NOTED_MS + 1000))
        val delays = (1..50).map { spread("tt${1000 + it}", CinemaOnly.RECHECK_MS) }
        assertTrue(delays.all { it in CinemaOnly.RECHECK_MS..CinemaOnly.RECHECK_MS * 11 / 10 })
        assertTrue(delays.max() - delays.min() > CinemaOnly.RECHECK_MS / 20) // not all in the same minute
        assertEquals(CinemaOnly.SECOND_ASK_MS, spread("tt1", CinemaOnly.SECOND_ASK_MS)) // a retry or a streaming date's midnight: on time
        // A retry after an add-on didn't answer is spread like a routine one; one cut short by a streaming date's midnight isn't.
        val retries = (1..50).map { spread("tt${1000 + it}", CinemaOnly.SECOND_ASK_MS, retry = true) }
        assertTrue(retries.all { it in CinemaOnly.SECOND_ASK_MS..CinemaOnly.SECOND_ASK_MS * 11 / 10 })
        assertTrue(retries.max() - retries.min() > CinemaOnly.SECOND_ASK_MS / 20)
        assertEquals(1800_000L, spread("tt1", 1800_000L, retry = true))
    }

    // ---------- The stricter good-copy rule (owner 2026-12-19, goodcopy-20261219/plan.md §5) ----------

    @Test fun releaseGroupsAreReadFromTheEndOfTheName() {
        mapOf("Film.2026.1080p.WEB-DL.H264-NTb[rarbg]" to "ntb", "Film.2026.1080p.WEB-DL-FLUX.mkv" to "flux",
            "Film (2026) [1080p] [WEBRip] [5.1] [YTS.MX]" to "yts", "Film (2026) [1080p] [WEBRip] (YTS)" to "yts",
            "Film.2026.1080p.WEBRip.x264.AAC5.1-[YTS.GG - YTS.BZ].mp4" to "yts", "Film.2026.720p.BrRip.x264.YIFY.mp4" to "yts",
            "Film.2026.1080p.WEB.h264-ETHEL[EZTVx.to].mkv" to "ethel", "Film.2026.1080p.AMZN.WEB-DL.DDP5.1.H.264-FLUX-RGB.mkv" to "flux",
            "Film.2026.1080p.WEB-DL" to null, "Film.2026.1080p.WEB-DLRip" to null, "Film.2026.1080p.WEB-DL-x264" to null,
            "Film.2026.WEB-DL-1080p" to null, "Film.2026.1080p.WEB-DL.H264-Unknown.mp4" to null, "Film.2026.1080p.WEB-DL-X" to null,
            "Film.2026.1080p.WEB-DL-[GRP]" to null, "Film.2026.1080p.WEB-DL.x264-HC[rarbg]" to "hc",
            "www.1TamilMV.fr - Film (2026) TRUE WEB-DL - 1080p - AVC - 4.2GB - ESub.mkv" to null)
            .forEach { (name, group) -> assertEquals(name, group, groupIn(name)) }
        // The file name first, else Torrentio's first description line (its torrent name); never the add-on's own name.
        fun named(file: String?) = Stream.from(JSONObject().put("name", "[RD+] Torrentio-NAME").put("url", "https://example.org/video")
            .put("description", "Film.2026.1080p.WEB-DL-FLUX\n👤 9 💾 8 GB ⚙️ TorrentGalaxy")
            .apply { if (file != null) put("behaviorHints", JSONObject().put("filename", file)) })!!
        assertEquals("byndr", named("Film.2026.1080p.WEB-DL-BYNDR.mkv").group)
        assertEquals("flux", named("Film.2026.1080p.WEB-DL.mkv").group)
        assertEquals("flux", named(null).group)
        assertNull(source("[RD+] Torrentio-NAME 1080p WEB-DL").group)
    }

    @Test fun releaseGroupsMustAgreeAndTheScanStopsOnceEnoughDo() {
        val flux = copy("Film.2026.1080p.WEB-DL.DDP5.1.H.264-FLUX")
        val flux4k = copy("Film.2026.2160p.WEB-DL.x265-FLUX", 20.0)
        val byndr = copy("Film.2026.1080p.WEB-DL.H.264-BYNDR")
        val bare = copy("Film.2026.1080p.WEB-DL")
        assertEquals(setOf("flux"), goodGroups(listOf(flux), tv, 120))
        assertEquals(setOf("flux"), goodGroups(listOf(flux, flux4k), tv, 120)) // one group, two copies
        assertEquals(setOf("flux", "byndr"), goodGroups(listOf(flux, byndr), tv, 120))
        // Every copy with no group counts as one group together ("-Unknown" too); with a named one, two.
        assertEquals(setOf(""), goodGroups(listOf(bare, copy("Film.2026.720p.WEBRip"), copy("Film.2026.1080p.WEB-DL.H264-Unknown")), tv, 120))
        assertEquals(2, goodGroups(listOf(bare, flux), tv, 120).size)
        // Add-ons in turn: the same group from two counts once; once enough agree, no later add-on is asked.
        val asked = mutableListOf<Int>()
        fun addon(i: Int, vararg s: Stream): () -> Set<String> = { asked += i; goodGroups(s.toList(), tv, 120) }
        assertEquals(1, groupCount(listOf(addon(1, flux), addon(2, flux4k)), 2))
        asked.clear()
        assertEquals(2, groupCount(listOf(addon(1, flux), addon(2, byndr), addon(3, bare)), 2))
        assertEquals(listOf(1, 2), asked)
        asked.clear()
        assertEquals(2, groupCount(listOf(addon(1, flux, byndr), addon(2, bare)), 1))
        assertEquals(listOf(1), asked)
        // One failed with fewer found: unknown, so a film in theaters stays hidden by its dates (a kept EARLY stays: below).
        val failed: () -> Set<String> = { throw HttpError(500) }
        assertNull(groupCount(listOf(addon(1, flux), failed), 2))
        assertEquals(CinemaOnly.HIDDEN, judge(year, year, dates(Triple("US", 3, "2026-11-20")), today) { groupCount(listOf(addon(1, flux), failed), it) }!!.first)
        assertEquals(2, groupCount(listOf(failed, addon(1, flux, byndr)), 2))
        assertEquals(0, groupCount(listOf(addon(1)), 2))
        assertNull(groupCount(emptyList(), 2))
    }

    @Test fun giveawayTagsAreRejectedAndLookalikesAreNot() {
        for (tag in listOf("HQCAM", "HQ-CAM", "HQ CAM", "CAM", "CAMRip", "TS", "HDTS", "TELESYNC", "TC", "TELECINE", "SCR", "SCREENER",
                "DVDSCR", "LiNE", "Line.Audio", "LINE audio", "NEW.SOURCE", "NewSource", "HC", "KORSUB.HC", "Hardcoded", "HardSubs",
                "Hardsubbed", "Hard-Subs", "Hard.Subbed", "HARD SUB"))
            assertFalse(tag, copy("Film.2026.1080p.WEB-DL.$tag.x264-GRP").goodCopy)
        for (name in listOf("Scream.2026", "Teaser.2026", "Scratch.2026", "Matches.2026", "Hacks.2026", "HC.Andersen.2026",
                "The.Thin.Red.Line.2026", "Body.Cam.2026", "Online.2026", "Linear.2026"))
            assertTrue(name, copy("$name.1080p.WEB-DL-GRP").goodCopy)
        for (tags in listOf("WEB-DL.TrueHD.Atmos.7.1-GRP", "BluRay.DTS-HD.MA.5.1-GRP", "WEB-DL.DTS.x264-GRP", "WEB-DL.DTS.x264-HC",
                "WEB-DL.x264-GRP.ts", "WEB-DL.x264-HC.mkv", "WEB-DL.x264-HC[rarbg]", "WEB-DL.Subs-GRP"))
            assertTrue(tags, copy("Film.2026.1080p.$tags").goodCopy)
        assertTrue(copy("Die.Hard.2026.1080p.WEB-DL.Subs-GRP").goodCopy) // a title's "Hard" before the year
        assertFalse(copy("Film 2026 1080p WEB-DL [HC]").goodCopy) // a bracket tag is still read
        assertFalse(copy("Film.2026.1080p.WEB-DL.x264-LINE").goodCopy) // "-LINE" is never a group: LINE audio (the stricter call)
        // Given away by the file name alone, or by Torrentio's torrent name (Rutracker's "… Line").
        val file = Stream.from(JSONObject().put("name", "[RD+] Torrentio").put("url", "https://example.org/video")
            .put("description", "Film.2026.1080p.WEB-DL-GRP\n💾 8 GB").put("behaviorHints", JSONObject().put("filename", "Film.2026.1080p.HC.WEB-DL-GRP.mkv")))!!
        assertFalse(file.goodCopy)
        assertFalse(copy("Фильм 2026 WEB-DL 1080p Dub Line").goodCopy)
        // Sources is untouched: the camera tag doesn't read the new words, so ranking and auto-pick see these as before.
        assertFalse(copy("Film.2026.1080p.WEB-DL.HC.x264-GRP").cam)
        assertFalse(copy("Film.2026.1080p.WEB-DL.LiNE.x264-GRP").cam)
    }

    @Test fun aGoodCopyMustBeBigEnoughForItsPictureAndRuntime() {
        fun hour(tags: String, gb: Double) = copy("Film.2026.$tags-GRP", gb).bigEnough(60)
        assertTrue(hour("2160p.WEB-DL", 2.0)); assertFalse(hour("2160p.WEB-DL", 1.9))
        assertTrue(hour("1080p.WEB-DL.H.264", 0.8)); assertFalse(hour("1080p.WEB-DL.H.264", 0.79))
        assertTrue(hour("1080p.WEB-DL", 0.8)); assertFalse(hour("1080p.WEB-DL", 0.79)) // no codec named: as H.264
        for (codec in listOf("x265", "HEVC", "H.265", "AV1")) {
            assertTrue(codec, hour("1080p.WEB-DL.$codec", 0.5)); assertFalse(codec, hour("1080p.WEB-DL.$codec", 0.49))
        }
        assertTrue(hour("720p.WEBRip", 0.35)); assertFalse(hour("720p.WEBRip", 0.34))
        for (tags in listOf("480p.WEB-DL", "576p.WEB-DL", "WEB-DL")) assertFalse(tags, hour(tags, 50.0)) // below 720p, or none named
        assertTrue(copy("Film (2026) [1080p] [WEBRip] [5.1] [YTS.MX]", 1.8).bigEnough(120)) // YTS's two-hour film
        assertFalse(copy("Artificial.2026.1080p.AMZN.WEB-DL.DDP5.1.H.264-FLUX", 1.0).bigEnough(141)) // a fake's size
        assertFalse(source("Film.2026.1080p.WEB-DL-GRP").bigEnough(120)) // no size
        assertFalse(copy("Film.2026.1080p.WEB-DL-GRP").bigEnough(0))
        // Exactly on a floor away from 60 minutes passes ("💾 1.2 GB" over the assumed 90 is 0.8 an hour; dividing gave 0.7999…).
        assertTrue(copy("Film.2026.1080p.WEB-DL-GRP", 1.2).bigEnough(90)); assertFalse(copy("Film.2026.1080p.WEB-DL-GRP", 1.19).bigEnough(90))
        assertTrue(copy("Film.2026.1080p.WEB-DL-GRP", 1.4).bigEnough(105)); assertFalse(copy("Film.2026.1080p.WEB-DL-GRP", 1.39).bigEnough(105))
        // 2160p HEVC keeps the 4K floor, not 1080p HEVC's.
        assertTrue(copy("Film.2026.2160p.WEB-DL.HEVC-GRP", 3.0).bigEnough(90)); assertFalse(copy("Film.2026.2160p.WEB-DL.HEVC-GRP", 2.9).bigEnough(90))
        assertTrue(goodGroups(listOf(copy("Film.2026.1080p.WEB-DL-GRP", 1.0)), tv, 120).isEmpty())
    }

    @Test fun theRuntimeComesWithTmdbsAnswerAndWithoutOneIsAssumed() = withSaved {
        CinemaOnly.load(profile(), "key")
        val day = localEpochDay()
        val y = java.time.LocalDate.ofEpochDay(day).year
        val running = dates(Triple("US", 3, onDay(day - 23)))
        fun runtimeAsked(id: String, answer: JSONObject): Int? {
            sourcesRuntime = -1
            withTmdb({ JSONObject(answer.toString()) }) { withSources({ 0 }) { runCheck(id, y) } }
            return sourcesRuntime
        }
        assertEquals(137, runtimeAsked("tt8101", JSONObject(running.toString()).put("runtime", 137)))
        assertEquals(90, runtimeAsked("tt8102", running)) // owner D3: TMDB has none, so 90 minutes
        assertEquals(90, runtimeAsked("tt8103", JSONObject(running.toString()).put("runtime", 0)))
        assertEquals(90, CinemaOnly.runtimeOf(0))
        assertEquals(137, CinemaOnly.runtimeOf(137))
        // The calendar's details carry it to the check that reuses them.
        val details = JSONObject().put("runtime", 101).put("release_dates", JSONObject(running.toString()))
        assertEquals(101, CinemaOnly.calendarDates(details)!!.first.optInt("runtime"))
    }

    @Test fun oneGoodCopyIsEnoughOnlyWithAHomeDateReachedSomewhere() {
        val dec18 = epochDay("2026-12-18")!!
        val none = dates(Triple("US", 3, "2026-12-04"))
        val asked = mutableListOf<Int>()
        fun verdict(answer: JSONObject, groups: Int) = judge(year, year, answer, dec18, "US") { need -> asked += need; groups }!!.first
        // The Gallerist: on Netflix abroad already, so one is enough.
        assertTrue(homeAnywhere(gallerist, dec18))
        assertEquals(CinemaOnly.EARLY, verdict(gallerist, 1))
        // No home date anywhere: two groups.
        assertFalse(homeAnywhere(none, dec18))
        assertEquals(CinemaOnly.HIDDEN, verdict(none, 1))
        assertEquals(CinemaOnly.EARLY, verdict(none, 2))
        // Focker In-Law: only a home date to come (US digital Dec 29). Owner D2: reached only, so two groups.
        assertFalse(homeAnywhere(focker, dec18))
        assertEquals(CinemaOnly.HIDDEN, verdict(focker, 1))
        assertEquals(CinemaOnly.EARLY, verdict(focker, 2))
        assertEquals(listOf(1, 2, 2, 2, 2), asked)
        // Only a reached home date counts: theatrical dates alone, unreadable home dates and one to come don't; today's does.
        assertFalse(homeAnywhere(dates(Triple("US", 1, "2026-01-24"), Triple("GB", 2, "2026-11-01"), Triple("US", 3, "2026-12-04")), dec18))
        val unread = JSONObject().put("results", JSONArray().put(JSONObject().put("iso_3166_1", "GB").put("release_dates", JSONArray()
            .put(JSONObject().put("type", 4).put("release_date", "")).put(JSONObject().put("type", 5).put("release_date", "soon")))))
        assertFalse(homeAnywhere(unread, dec18))
        assertFalse(homeAnywhere(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2027-01-05")), dec18))
        assertTrue(homeAnywhere(dates(Triple("US", 3, "2026-11-20"), Triple("US", 4, "2026-12-18")), dec18))
        assertFalse(homeAnywhere(null, dec18))
        assertFalse(homeAnywhere(JSONObject(), dec18))
        // On Dec 29 Focker In-Law is out without asking; a country TMDB lists nothing for goes by the home date abroad: out.
        assertEquals(CinemaOnly.OUT, judge(year, year, focker, epochDay("2026-12-29")!!, "US") { error("add-ons asked") }!!.first)
        assertEquals(CinemaOnly.OUT, judge(year, year, gallerist, dec18, "FR") { error("add-ons asked") }!!.first)
    }

    @Test fun notifyGoesByTheVerdictsRuleKeptWithTheCheck() = withSaved {
        val a = profile()
        CinemaOnly.load(a, "key")
        val day = localEpochDay()
        val y = java.time.LocalDate.ofEpochDay(day).year
        assertEquals(2 to 90, CinemaOnly.goodRule("tt8201")) // no check yet: two groups, the assumed 90
        val abroad = dates(Triple("US", 3, onDay(day - 10)), Triple("GB", 4, onDay(day - 2))).put("runtime", 117)
        val running = dates(Triple("US", 3, onDay(day - 10)), Triple("US", 4, onDay(day + 10))).put("runtime", 104)
        withSources({ 0 }) {
            withTmdb({ JSONObject(abroad.toString()) }) { runCheck("tt8201", y) }
            withTmdb({ JSONObject(running.toString()) }) { runCheck("tt8202", y) }
        }
        assertEquals(1 to 117, CinemaOnly.goodRule("tt8201"))
        assertEquals(2 to 104, CinemaOnly.goodRule("tt8202"))
        CinemaOnly.save()
        CinemaOnly.load(profile(), "key")
        CinemaOnly.load(a, "key") // read back from disk
        assertEquals(1 to 117, CinemaOnly.goodRule("tt8201"))
        assertEquals(2 to 104, CinemaOnly.goodRule("tt8202"))
    }

    // Playable verdicts made under the looser rule are asked again at once; a failed recheck keeps them (aFailedRecheck… above).
    @Test fun playableVerdictsFromBeforeTheStricterRuleAreAskedAgainAtOnce() = withSaved {
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        val y = java.time.LocalDate.ofEpochDay(day).year
        fun kept() = JSONObject().put("s", CinemaOnly.EARLY).put("at", now - 60_000L).put("y", y).put("o", day - 20).put("sl", true).put("b", false).put("g", true)
        val a = profile()
        Http.keep(CinemaOnly.file(CinemaOnly.owner(a, "key")), null, JSONObject().put("tt1", kept()).put("tt2", kept().put("g2", true)).toString())
        CinemaOnly.load(a, "key")
        assertTrue(CinemaOnly.early("tt1")) // still playable until it's asked
        val later = System.currentTimeMillis()
        assertTrue(due(verdicts().getValue("tt1"), later))
        assertFalse(due(verdicts().getValue("tt2"), later))
        assertEquals(2 to 90, CinemaOnly.goodRule("tt1")) // saved before "h" and "rt": two groups until asked again
    }

    // Review S2/O5: Notify Me with no check yet, or one saved before it kept the home date, reads the TMDB answer already at hand.
    @Test fun notifyReadsTheDatesAtHandWithoutACheck() = withSaved {
        CinemaOnly.load(profile(), "key")
        val now = System.currentTimeMillis()
        val day = localEpochDay(now)
        fun details(runtime: Int) = JSONObject().put("runtime", runtime)
            .put("release_dates", dates(Triple("US", 3, onDay(day - 10)), Triple("GB", 4, onDay(day - 2))))
        try {
            assertEquals(2 to 90, CinemaOnly.goodRule("tt8301")) // nothing known: two groups, 90 minutes
            CinemaOnly.noteDates("tt8301", 8301, CinemaOnly.calendarDates(details(112)))
            assertEquals(1 to 112, CinemaOnly.goodRule("tt8301"))
            assertEquals(1 to 112, CinemaOnly.goodRule("tmdb:8301"))
            verdicts()["tt8302"] = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now) // saved before "h"
            assertEquals(2 to 90, CinemaOnly.goodRule("tt8302"))
            CinemaOnly.noteDates("tt8302", 8302, CinemaOnly.calendarDates(details(0)))
            assertEquals(1 to 90, CinemaOnly.goodRule("tt8302"))
            verdicts()["tt8303"] = CinemaOnly.Check(CinemaOnly.HIDDEN, null, now, home = false, runtime = 101) // this build's: its own
            CinemaOnly.noteDates("tt8303", 8303, CinemaOnly.calendarDates(details(112)))
            assertEquals(2 to 101, CinemaOnly.goodRule("tt8303"))
        } finally { forgetAnswers() }
    }
}
