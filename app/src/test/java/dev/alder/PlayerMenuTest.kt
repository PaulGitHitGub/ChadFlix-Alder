package dev.alder

import android.view.KeyEvent
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player's Audio & Subtitles menu rows, the Info pop-up's lines, and the "Ends at" time. */
class PlayerMenuTest {
    private fun t(id: String, language: String?, selected: Boolean = false, plain: Boolean = true, addon: Boolean = false,
                  preferred: Boolean = false) = MenuTrack(id, language, selected, plain, addon, preferred = preferred)
    private val off = MenuTrack("off", null, off = true)

    /** Parasite: original Korean, with English, French, Spanish and German dubs and many subtitles. */
    @Test fun parasiteShowsEnglishSpanishThenTheKoreanTrackInUse() {
        val audio = listOf(t("ko", "ko", selected = true), t("en", "en"), t("fr", "fr"), t("es", "es"), t("de", "de"))
        assertEquals(listOf("en", "es", "ko"), defaultTrackIds(audio, "ko").toList())
        val subs = listOf(off, t("en-sdh", "en", plain = false), t("en", "en"), t("en-forced", "en", plain = false), t("ko", "ko"),
            t("fr", "fr"), t("en-os", "en", addon = true))
        // Off, the best plain English (not the SDH one before it) and Korean; nothing is in use but Off
        assertEquals(setOf("off", "en", "ko"), defaultTrackIds(subs.map { if (it.id == "off") it.copy(selected = true) else it }, "ko"))
    }

    @Test fun anEnglishOriginalGivesNoDuplicate() {
        val audio = listOf(t("en", "en", selected = true), t("fr", "fr"), t("es", "es"))
        assertEquals(listOf("en", "es"), defaultTrackIds(audio, "en").toList())
        val subs = listOf(off, t("en", "en"), t("fr", "fr"))
        assertEquals(setOf("off", "en"), defaultTrackIds(subs, "en"))
    }

    @Test fun spanishPrecedesTheOriginalAndTheTrackInUseEvenWithoutEnglish() {
        val tracks = listOf(t("fr", "fr", selected = true), t("ko", "ko"), t("sdh", "es", plain = false),
            t("addon", "es-ES", addon = true), t("mx", "es-MX"), t("en", "en"))
        assertEquals(listOf("off", "en", "mx", "ko", "fr"), defaultTrackIds(listOf(off) + tracks, "ko").toList())
        assertEquals(listOf("mx", "ko", "fr"), defaultTrackIds(tracks.dropLast(1), "ko").toList())
        assertEquals(listOf("en", "mx", "fr"), defaultTrackIds(tracks, null).toList())
    }

    @Test fun spanishUsesThePreferredTrackUnlessAnotherRegionIsSelected() {
        val audio = listOf(t("mx", "es-MX"), t("es", "es", preferred = true), t("en", "en"))
        assertEquals(listOf("en", "es"), defaultTrackIds(audio, "es-AR").toList())
        val selected = t("chosen", "es-419", selected = true, plain = false, addon = true)
        assertEquals(listOf("off", "en", "chosen"), defaultTrackIds(listOf(off, selected) + audio, "es").toList())
    }

    @Test fun withNoEnglishTheOriginalAndTheTrackInUseShow() {
        val audio = listOf(t("fr", "fr", selected = true), t("de", "de"), t("it", "it"))
        assertEquals(setOf("fr"), defaultTrackIds(audio, "fr"))
        val subs = listOf(off, t("de", "de"), t("it", "it"))
        assertEquals(setOf("off"), defaultTrackIds(subs, "fr")) // no French subtitles: only Off; the rest is under More
        assertEquals(setOf("off", "it"), defaultTrackIds(subs, "it"))
    }

    @Test fun anUnknownOriginalShowsEnglishAndTheTrackInUse() {
        val audio = listOf(t("a1", "ko", selected = true), t("a2", "en"), t("a3", "ja"))
        assertEquals(setOf("a1", "a2"), defaultTrackIds(audio, null))
        // "English" is literal: the TV's own language does not matter
        assertEquals(setOf("a1", "a2"), defaultTrackIds(audio, "xx"))
    }

    @Test fun severalEnglishTracksPickThePlainOneFromTheFileFirst() {
        val subs = listOf(off, t("forced", "en", plain = false), t("addon", "en", addon = true), t("sdh", "en", plain = false), t("file", "en"))
        assertEquals(setOf("off", "file"), defaultTrackIds(subs, null))
        // the file's plain track comes before an add-on's, whatever the order
        assertEquals(setOf("off", "file"), defaultTrackIds(listOf(off, t("addon", "en", addon = true), t("file", "en")), null))
        // with no plain English track the first one of the language shows: the file's before an add-on's
        val odd = listOf(off, t("addon", "en", plain = false, addon = true), t("sdh", "en", plain = false), t("forced", "en", plain = false))
        assertEquals(setOf("off", "sdh"), defaultTrackIds(odd, null))
        // an add-on's plain track beats the file's SDH one
        assertEquals(setOf("off", "addon"), defaultTrackIds(listOf(off, t("sdh", "en", plain = false), t("addon", "en", addon = true)), null))
    }

    @Test fun theTrackInUseShowsEvenWhenItIsHidden() {
        val audio = listOf(t("en", "en"), t("fr", "fr", selected = true), t("es", "es"))
        assertEquals(listOf("en", "es", "fr"), defaultTrackIds(audio, "en").toList())
        val untagged = listOf(off, t("en", "en"), t("x", null, selected = true), t("y", "und"))
        assertEquals(setOf("off", "en", "x"), defaultTrackIds(untagged, "ko")) // untagged and unknown show only when in use
    }

    @Test fun aLanguageNeverShowsTwice() {
        // The track in use is English SDH: it is the English row, the plain English track goes under More.
        val subs = listOf(off, t("sdh", "en", selected = true, plain = false), t("en", "en"), t("ko", "ko"))
        assertEquals(setOf("sdh", "off", "ko"), defaultTrackIds(subs, "ko"))
        // Two English audio tracks, neither in use: one row, the best.
        val audio = listOf(t("a", "ko", selected = true), t("en-com", "en", plain = false), t("en", "en"))
        assertEquals(setOf("a", "en"), defaultTrackIds(audio, "ko"))
        // the row is the one best track, whatever the order: never both English tracks, never the commentary beside a plain one
        val shown = defaultTrackIds(listOf(t("en-com", "en", plain = false), t("en2", "en"), t("en", "en", preferred = true), t("a", "ko", selected = true)), "ko")
        assertEquals(setOf("a", "en"), shown)
        // The track in use is the original language: the best original-language track is not added beside it.
        val ko = listOf(t("k1", "ko"), t("k2", "ko", selected = true), t("en", "en"))
        assertEquals(setOf("k2", "en"), defaultTrackIds(ko, "ko"))
    }

    @Test fun anAddonSubtitleInUseIsTheRowOfItsLanguageEvenWithAnEmbeddedTwin() {
        // The add-on's English file is in use and the file has English too: one English row, the one in use.
        val subs = listOf(off, t("sub:1", "en"), t("sub:2", "ko"), t("addon:x", "en", selected = true, addon = true))
        assertEquals(setOf("off", "addon:x", "sub:2"), defaultTrackIds(subs, "ko"))
        // An add-on's Korean file in use beside an embedded Korean one: the add-on's is the Korean row, English is the file's.
        val ko = listOf(off, t("sub:1", "ko"), t("sub:2", "en"), t("addon:k", "ko", selected = true, addon = true))
        assertEquals(setOf("off", "addon:k", "sub:2"), defaultTrackIds(ko, "ko"))
        // Nothing in use but Off: the file's English beats the add-on's, and the add-on's other language stays under More.
        val none = listOf(off.copy(selected = true), t("addon:en", "en", addon = true), t("sub:1", "en"), t("addon:fr", "fr", addon = true))
        assertEquals(setOf("off", "sub:1"), defaultTrackIds(none, null))
    }

    @Test fun aThirdLanguageInUseShowsBesideEnglishAndTheOriginal() {
        val audio = listOf(t("ko", "ko"), t("en", "en"), t("fr", "fr", selected = true), t("de", "de"))
        assertEquals(listOf("en", "ko", "fr"), defaultTrackIds(audio, "ko").toList())
        val subs = listOf(off, t("ko", "ko"), t("en", "en"), t("fr", "fr", selected = true), t("de", "de"))
        assertEquals(listOf("off", "en", "ko", "fr"), defaultTrackIds(subs, "ko").toList())
        assertEquals(setOf("off", "en", "fr"), defaultTrackIds(subs, null))
    }

    @Test fun theTrackAlderWouldPlayBacksTheLanguageRow() {
        // Korean: Dolby Digital 5.1 first, TrueHD second. Alder's pick for a Korean viewer is the TrueHD one, so the row backs it.
        val audio = listOf(t("ac3", "ko"), t("truehd", "ko", preferred = true), t("en", "en", selected = true))
        assertEquals(setOf("truehd", "en"), defaultTrackIds(audio, "ko"))
        // Without a preferred mark the first plain one wins, as before.
        assertEquals(setOf("ac3", "en"), defaultTrackIds(audio.map { it.copy(preferred = false) }, "ko"))
        // Plain still comes first: a preferred commentary does not take the row from a plain track.
        val odd = listOf(t("com", "ko", plain = false, preferred = true), t("ko", "ko"), t("en", "en", selected = true))
        assertEquals(setOf("ko", "en"), defaultTrackIds(odd, "ko"))
    }

    @Test fun preferredAudioFormatsFollowBestAudioFormatPerLanguage() {
        // Format.Builder.setLanguage needs Android's TextUtils, which local tests do not have: the field is set directly.
        fun f(mime: String, language: String, channels: Int, flags: Int = 0, label: String? = null) = Format.Builder()
            .setSampleMimeType(mime).setChannelCount(channels).setSelectionFlags(flags).setLabel(label).build().also {
                Format::class.java.getField("language").apply { isAccessible = true }.set(it, language)
            }
        val koAc3 = f(MimeTypes.AUDIO_AC3, "ko", 8)
        val koTrueHd = f(MimeTypes.AUDIO_TRUEHD, "ko", 6)
        val enAc3 = f(MimeTypes.AUDIO_AC3, "en", 6)
        val enDefault = f(MimeTypes.AUDIO_AAC, "en", 2, C.SELECTION_FLAG_DEFAULT)
        val enCommentary = f(MimeTypes.AUDIO_AC3, "en", 6, label = "Commentary")
        val formats = listOf(koAc3, koTrueHd, enAc3, enDefault, enCommentary, f(MimeTypes.AUDIO_AAC, "und", 2))
        val passes: (Format) -> Boolean = { losslessEncoding(it) != null } // a device that passes lossless audio through
        val picks = preferredAudioFormats(formats, emptySet(), passes)
        assertEquals(2, picks.size) // one per language; "und" has none
        assertTrue(picks.any { it === koTrueHd } && picks.none { it === koAc3 })
        assertTrue(picks.any { it === enDefault }) // the default flag outranks channels, as in Alder's own pick
        // A device that decodes everything to PCM: channels decide, so the 8-channel Dolby Digital beats the 6-channel TrueHD.
        val pcm = preferredAudioFormats(formats, emptySet()) { false }
        assertTrue(pcm.any { it === koAc3 } && pcm.none { it === koTrueHd })
        // A failed track is skipped, as at the start of playback.
        assertTrue(preferredAudioFormats(formats, setOf(koTrueHd), passes).any { it === koAc3 })
    }

    @Test fun noTracksShowNothingBeyondOff() {
        assertEquals(emptySet<String>(), defaultTrackIds(emptyList(), "ko"))
        assertEquals(setOf("off"), defaultTrackIds(listOf(off), "ko"))
    }

    @Test fun anOriginalFromAnotherCountryStillMatches() {
        val audio = listOf(t("en", "en", selected = true), t("br", "pt-BR"), t("pt", "pt"))
        assertEquals(setOf("en", "br"), defaultTrackIds(audio, "pt"))
    }

    @Test fun everyTrackStaysReachable() {
        // More shows exactly when a track is left out; the left-out ones are the rest
        val audio = listOf(t("ko", "ko", selected = true), t("en", "en"), t("fr", "fr"), t("es", "es"))
        val shown = defaultTrackIds(audio, "ko")
        assertEquals(listOf("fr"), audio.map { it.id }.filter { it !in shown })
    }

    @Test fun plainTracksAreNotForcedSdhOrCommentary() {
        assertTrue(plainTrack(0, 0, null))
        assertTrue(plainTrack(C.SELECTION_FLAG_DEFAULT, C.ROLE_FLAG_MAIN, "English"))
        assertFalse(plainTrack(C.SELECTION_FLAG_FORCED, 0, null))
        assertFalse(plainTrack(0, C.ROLE_FLAG_COMMENTARY, null))
        assertFalse(plainTrack(0, C.ROLE_FLAG_CAPTION, null))
        assertFalse(plainTrack(0, C.ROLE_FLAG_DESCRIBES_VIDEO, null))
        assertFalse(plainTrack(0, 0, "English SDH"))
        assertFalse(plainTrack(0, 0, "English (Forced)"))
        assertFalse(plainTrack(0, 0, "Director's Commentary"))
        assertFalse(plainTrack(0, 0, "English [CC]"))
        assertTrue(plainTrack(0, 0, "Dolby Digital 5.1"))
        // a negated word says the track is not that kind
        assertTrue(plainTrack(0, 0, "English Non-Forced"))
        assertTrue(plainTrack(0, 0, "English non-SDH"))
        assertTrue(plainTrack(0, 0, "English (No SDH)"))
        assertTrue(plainTrack(0, 0, "English not forced"))
        assertFalse(plainTrack(0, 0, "English Captions"))
        assertFalse(plainTrack(0, 0, "Piano SDH")) // "no" inside a word is not a negation
    }

    @Test fun endsAtIsNoneForTrailersLiveAndUnknownLengths() {
        assertEquals(1_000L + 60_000L, endsAtTime(1_000L, 120_000L, 60_000L, 1f, trailer = false, live = false))
        assertEquals(1_000L + 30_000L, endsAtTime(1_000L, 120_000L, 60_000L, 2f, trailer = false, live = false))
        assertNull(endsAtTime(1_000L, 120_000L, 60_000L, 1f, trailer = true, live = false))
        assertNull(endsAtTime(1_000L, 120_000L, 60_000L, 1f, trailer = false, live = true))
        assertNull(endsAtTime(1_000L, 0L, 0L, 1f, trailer = false, live = false))
        assertEquals(1_000L, endsAtTime(1_000L, 120_000L, 130_000L, 1f, trailer = false, live = false)) // past the end: now
    }

    @Test fun episodesLeftCountsTheRestOfTheSeason() {
        fun ep(s: Int, e: Int) = Video("tt1:$s:$e", "E$e", s, e, null, null, null)
        val show = listOf(ep(0, 1), ep(1, 1), ep(1, 2), ep(2, 1), ep(2, 2), ep(2, 3), ep(2, 4), ep(3, 1))
        assertEquals(2, episodesLeft(ep(2, 2), show)) // listed later episodes, aired or not
        assertEquals(0, episodesLeft(ep(2, 4), show)) // the finale
        assertNull(episodesLeft(ep(3, 1), show)) // a season that lists one episode
        assertNull(episodesLeft(ep(0, 1), show)) // a special
        assertNull(episodesLeft(null, show)) // a film, or the list not loaded
        assertNull(episodesLeft(ep(2, 2), null))
        assertNull(episodesLeft(Video("tt2", "Film", 0, 0, null, null, null), show))
    }

    /** The gaps down a pop-up that shows [rows] under its logo, the way showInfo places them. */
    private fun infoGaps(vararg rows: InfoRow): List<Int> {
        var above = InfoRow.LOGO
        return rows.map { row -> infoGap(above, row).also { above = row } }
    }

    @Test fun infoRowsKeepToOneSpacingScale() {
        val scale = setOf(4, 8, 12, 16, 24, 32)
        for (above in InfoRow.values()) for (row in InfoRow.values()) assertTrue("$above to $row", infoGap(above, row) in scale)
        assertTrue(INFO_BADGE_GAP in scale && INFO_META_H in 4..32 step 4)
        assertEquals(48, DOCK_INFO_BOTTOM - (DOCK_SEEK_BOTTOM + DOCK_SEEK_H)) // 48 dp above the timeline row's top
    }

    @Test fun infoRowsGroupTitleTextAndTags() {
        // A movie with everything: logo 12 plot 16 ratings 8 badges.
        assertEquals(listOf(12, 16, 8), infoGaps(InfoRow.PLOT, InfoRow.RATINGS, InfoRow.BADGES))
    }

    @Test fun infoEpisodeNamesThePlayingEpisode() {
        val label = { season: Int, episode: Int -> "S$season: E$episode" } // any label; the app's is episode_code
        val pilot = Video("tt1:2:5", "Pilot", 2, 5, null, null, null)
        assertEquals("S2: E5  ·  Pilot", infoEpisode(pilot, "S9 E9  ·  Old", label))
        assertEquals("S2: E5", infoEpisode(Video("tt1:2:5", " ", 2, 5, null, null, null), null, label))
        // The show's episodes not loaded yet: the line the title page or Home sent, without a dangling dot when it had no title.
        assertEquals("S1: E3  ·  Lost", infoEpisode(null, "S1 E3  ·  Lost", label))
        assertEquals("S1: E3", infoEpisode(null, "S1 E3  ·  ", label))
        // A special reads as on the title page.
        assertEquals("S0: E3  ·  Recap", infoEpisode(Video("tt1:0:3", "Recap", 0, 3, null, null, null), null, label))
        // The translated label is used as given (German).
        assertEquals("S2: F5  ·  Pilot", infoEpisode(pilot, null) { s, e -> "S$s: F$e" })
        // A film or an unnumbered video: no line, whatever was sent with it.
        assertNull(infoEpisode(null, null, label))
        assertNull(infoEpisode(null, " ", label))
        assertNull(infoEpisode(Video("tt2", "Film", 0, 0, null, null, null), null, label))
        assertNull(infoEpisode(Video("tt2", "Film", 0, 0, null, null, null), "S0 E0  ·  Film", label)) // the title page's payload
        assertNull(infoEpisode(null, "S0 E0  ·  Film", label))
        assertNull(infoEpisode(null, "Film", label)) // Home's title-only payload
    }

    @Test fun infoPlotIsTheEpisodesOwn() {
        assertEquals("Walter cooks.", infoPlot("Walter cooks.", "A chemistry teacher turns to crime."))
        // An episode without an overview: the show's plot.
        assertEquals("A chemistry teacher turns to crime.", infoPlot(" ", "A chemistry teacher turns to crime."))
        assertEquals("A chemistry teacher turns to crime.", infoPlot(null, "A chemistry teacher turns to crime."))
        assertEquals("A film's plot.", infoPlot(null, "A film's plot.")) // a film has no episode
        assertNull(infoPlot(null, ""))
    }

    @Test fun infoEpisodeOpensTheTitleBlock() {
        // logo 12 episode 8 plot 16 ratings 8 badges
        assertEquals(listOf(12, 8, 16, 8), infoGaps(InfoRow.EPISODE, InfoRow.PLOT, InfoRow.RATINGS, InfoRow.BADGES))
        assertEquals(listOf(12, 8), infoGaps(InfoRow.EPISODE, InfoRow.PLOT))
    }

    @Test fun infoRowsThatAreMissingLeaveNoGap() {
        // No ratings: the badges take the ratings' 16 under the plot, not the 8 that sits between the two tag rows.
        assertEquals(listOf(12, 8, 16), infoGaps(InfoRow.EPISODE, InfoRow.PLOT, InfoRow.BADGES))
        // An episode with one rating and no badges ends on the ratings row.
        assertEquals(listOf(12, 8, 16), infoGaps(InfoRow.EPISODE, InfoRow.PLOT, InfoRow.RATINGS))
        // A film: the plot follows the logo at the logo's gap. No plot: the ratings still open the tag group with 16.
        assertEquals(listOf(12, 16, 8), infoGaps(InfoRow.PLOT, InfoRow.RATINGS, InfoRow.BADGES))
        assertEquals(listOf(12, 16, 8), infoGaps(InfoRow.EPISODE, InfoRow.RATINGS, InfoRow.BADGES))
        assertEquals(listOf(12), infoGaps(InfoRow.EPISODE))
        assertEquals(emptyList<Int>(), infoGaps())
    }

    @Test fun runtimeWordsReadHoursAndMinutes() {
        fun left(minutes: Int) = runtimeWords(minutes * 60_000L, "%1\$dh %2\$dm left", "%1\$dh left", "%1\$dm left") // English's own forms
        assertEquals("59m left", left(59))
        assertEquals("1h left", left(60))
        assertEquals("1h 1m left", left(61))
        assertEquals("2h left", left(120))
        assertEquals("1h", runtime("60 min"))
        assertEquals(3_600_000L, HomeStyle.runtimeMs(runtime("1h 0m")))
        assertEquals("2 hr 52 mins", runtimeWords(172 * 60_000L))
        assertEquals("2 hr", runtimeWords(120 * 60_000L))
        assertEquals("47 mins", runtimeWords(47 * 60_000L))
        assertNull(runtimeWords(0L))
        assertNull(runtimeWords(30_000L))
        assertEquals("2 h 5 min", runtimeWords(125 * 60_000L, "%1\$d h %2\$d min", "%1\$d h", "%1\$d min"))
    }

    @Test fun originalLanguageComesFromTheFindAnswer() {
        val find = JSONObject("""{"movie_results":[{"id":496243,"title":"Parasite","original_language":"ko"}],"tv_results":[]}""")
        assertEquals("ko", parseOriginalLanguage(find, "movie"))
        assertEquals("ko", parseOriginalLanguage(find, "series")) // the other kind stands in
        val both = JSONObject("""{"movie_results":[{"original_language":"en"}],"tv_results":[{"original_language":"ja"}]}""")
        assertEquals("ja", parseOriginalLanguage(both, "series"))
        assertEquals("en", parseOriginalLanguage(both, "movie"))
        assertNull(parseOriginalLanguage(JSONObject("""{"movie_results":[],"tv_results":[]}"""), "movie"))
        assertNull(parseOriginalLanguage(JSONObject("""{"movie_results":[{"original_language":"xx"}]}"""), "movie"))
        assertNull(parseOriginalLanguage(JSONObject("""{"movie_results":[{"title":"No language"}]}"""), "movie"))
        assertEquals("zh", parseOriginalLanguage(JSONObject("""{"movie_results":[{"original_language":"cn"}]}"""), "movie"))
    }

    @Test fun aRowShowsOnlyTheLanguageBeforeMoreAndTheRoleAndFormatUnderIt() {
        assertEquals("", rowDetail(false, "", "Dolby Digital 5.1"))
        assertEquals("", rowDetail(false, "Commentary", "Dolby Digital 5.1")) // no role word before More
        assertEquals("", rowDetail(false, "SDH", ""))
        assertEquals("Dolby Digital 5.1", rowDetail(true, "", "Dolby Digital 5.1"))
        assertEquals("Commentary · Dolby Digital 5.1", rowDetail(true, "Commentary", "Dolby Digital 5.1"))
        assertEquals("Forced", rowDetail(true, "Forced", "")) // a subtitle has no format
        assertEquals("SDH", rowDetail(true, "SDH", ""))
        assertEquals("", rowDetail(true, "", ""))
    }

    @Test fun theRoleComesFromTheFlagsOnly() {
        assertNull(trackRole(true, 0, 0))
        assertNull(trackRole(false, 0, 0))
        assertEquals(TrackRole.COMMENTARY, trackRole(true, 0, C.ROLE_FLAG_COMMENTARY))
        assertEquals(TrackRole.DESCRIPTIVE, trackRole(true, 0, C.ROLE_FLAG_DESCRIBES_VIDEO))
        assertEquals(TrackRole.FORCED, trackRole(false, C.SELECTION_FLAG_FORCED, 0))
        assertEquals(TrackRole.SDH, trackRole(false, 0, C.ROLE_FLAG_CAPTION))
        assertEquals(TrackRole.SDH, trackRole(false, 0, C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND))
        // a subtitle is never a commentary, and audio is never forced or SDH
        assertNull(trackRole(false, 0, C.ROLE_FLAG_COMMENTARY))
        assertNull(trackRole(true, C.SELECTION_FLAG_FORCED, C.ROLE_FLAG_CAPTION))
    }

    @Test fun theRoleAlsoComesFromWholeWordsInTheLabel() {
        // Matroska does not report these flags, so the label is the only source.
        assertEquals(TrackRole.COMMENTARY, trackRole(true, 0, 0, "BTM Commentary"))
        assertEquals(TrackRole.COMMENTARY, trackRole(true, 0, 0, "English_commentary_2.0"))
        assertEquals(TrackRole.DESCRIPTIVE, trackRole(true, 0, 0, "English Audio Description"))
        assertEquals(TrackRole.DESCRIPTIVE, trackRole(true, 0, 0, "Descriptive"))
        assertEquals(TrackRole.DESCRIPTIVE, trackRole(true, 0, 0, "English Descriptions"))
        assertEquals(TrackRole.SDH, trackRole(false, 0, 0, "English SDH"))
        assertEquals(TrackRole.SDH, trackRole(false, 0, 0, "English [CC]"))
        assertEquals(TrackRole.SDH, trackRole(false, 0, 0, "English.HoH"))
        assertEquals(TrackRole.SDH, trackRole(false, 0, 0, "Hearing Impaired"))
        assertEquals(TrackRole.FORCED, trackRole(false, 0, 0, "English (Forced)"))
        assertEquals(TrackRole.SDH, trackRole(false, 0, 0, "English Captions"))
        assertEquals(TrackRole.SDH, trackRole(false, 0, 0, "Piano SDH"))
        // flags still count, and come first
        assertEquals(TrackRole.COMMENTARY, trackRole(true, 0, C.ROLE_FLAG_COMMENTARY, "English"))
        assertEquals(TrackRole.FORCED, trackRole(false, C.SELECTION_FLAG_FORCED, 0, "English SDH"))
        // a letter next to the word, or a word for the other kind of track, gives nothing
        assertNull(trackRole(true, 0, 0, "Atmosphere"))
        assertNull(trackRole(true, 0, 0, "BTM"))
        assertNull(trackRole(true, 0, 0, "English"))
        assertNull(trackRole(true, 0, 0, "DDP5.1 Accessible"))
        assertNull(trackRole(true, 0, 0, "English SDH")) // audio is never SDH
        assertNull(trackRole(false, 0, 0, "BTM Commentary")) // a subtitle is never a commentary
        assertNull(trackRole(false, 0, 0, "Success Forceddd"))
        assertNull(trackRole(false, 0, 0, "Occ"))
        // "Non-Forced", "non-SDH" and "No SDH" are the opposite of the role
        assertNull(trackRole(false, 0, 0, "English Non-Forced"))
        assertNull(trackRole(false, 0, 0, "English non-SDH"))
        assertNull(trackRole(false, 0, 0, "English (No SDH)"))
        assertNull(trackRole(false, 0, 0, "English not forced"))
        assertNull(trackRole(true, 0, 0, "No Commentary"))
    }

    @Test fun collapsedColumnsFitVisibleRowsAndTranslatedHeaders() {
        assertEquals(88, menuColumnWidthDp(true, false, 23)) // Off
        assertEquals(102, menuColumnWidthDp(true, false, 50)) // English
        assertEquals(101, menuColumnWidthDp(false, false, 23, headerWidthDp = 101))
        assertEquals(184, menuColumnWidthDp(true, false, 132)) // Portuguese (Brazil)
        assertEquals(221, menuColumnWidthDp(false, false, 169)) // Portugiesisch (Brasilien)
        assertEquals(276, menuColumnWidthDp(true, false, 300))
        assertEquals(276, menuColumnWidthDp(true, true, 300))
        assertEquals(352, menuColumnWidthDp(false, false, 300)) // image label and role
        assertEquals(352, menuColumnWidthDp(false, true, 300))
    }

    @Test fun theCheckEndsTheRowOnTheRightOrOnTheLeftInRtl() {
        assertFalse(menuCheckFirst(rtl = false, layoutRtl = false))
        assertTrue(menuCheckFirst(rtl = true, layoutRtl = false))
        assertFalse(menuCheckFirst(rtl = true, layoutRtl = true)) // LinearLayout already mirrors
        assertEquals(12, MENU_ROW_PAD)
        assertTrue(MENU_CHECK_GAP >= 12)
        assertEquals(12 + 50 + MENU_CHECK_GAP + MENU_CHECK_SIZE + 12, menuColumnWidthDp(false, false, 50))
    }

    @Test fun openingAndExpandingRespectTheCentreAndRightPad() {
        val english = menuColumnWidthDp(true, false, 50) + menuColumnWidthDp(false, false, 50) + 2 * MENU_COL_GAP + 190
        assertEquals(235, menuStartMarginPx(960, english))
        fun rightEdge(appearance: Int, subs: Int): Int {
            val fixed = subs + 2 * MENU_COL_GAP + appearance
            val start = menuStartMarginPx(960, menuColumnWidthDp(true, false) + fixed)
            val width = MENU_AUDIO_MORE_W + fixed
            return menuExpandedStartPx(960, width, start, Screen.PAD) + width
        }
        assertEquals(899, rightEdge(190, 88)) // short subtitle names, initial anchor still fits
        assertEquals(960 - Screen.PAD, rightEdge(228, 88)) // Italian Appearance
        assertEquals(960 - Screen.PAD, rightEdge(181, menuColumnWidthDp(false, false, 169))) // German
        assertEquals(960 - Screen.PAD, rightEdge(228, MENU_SUBS_MORE_W)) // Italian, longest subtitle
        assertEquals(0, menuStartMarginPx(500, 568))
    }

    @Test fun theMenuGrowsUpFromTheSeekLine() {
        assertEquals(97, DOCK_MENU_BOTTOM) // 20 dp over the timeline row's line (owner 2026-12-18: one bar)
        assertEquals(311, 540 - DOCK_MENU_BOTTOM - menuHeightDp(3))
        assertEquals(277, 540 - DOCK_MENU_BOTTOM - menuHeightDp(4))
        val rows = menuRowCount(540)
        assertEquals(5, rows)
        val top = 540 - DOCK_MENU_BOTTOM - menuHeightDp(rows)
        assertEquals(243, top)
        assertEquals(231, menuCaptionBottomPx(top, 12))
        // a short screen shows fewer rows, never fewer than 3
        assertEquals(3, menuRowCount(300))
    }

    @Test fun theAudioColumnHasRoomForACodecUnderMore() {
        val insets = 2 * MENU_ROW_PAD + MENU_CHECK_GAP + MENU_CHECK_SIZE
        val textRoom = menuColumnWidthDp(audio = true, expanded = true) - insets
        assertTrue(textRoom - 50 - MENU_DETAIL_GAP >= 165)
        // German "Portugiesisch (Brasilien)" (168.5 dp) fits Subtitles
        assertTrue(menuColumnWidthDp(audio = false, expanded = true) - insets >= 169)
    }

    @Test fun appearanceStepsWrapAtBothEnds() {
        assertEquals(1, steppedIndex(0, 1, 4))
        assertEquals(0, steppedIndex(3, 1, 4)) // after Extra Large comes Small
        assertEquals(3, steppedIndex(0, -1, 4)) // before Small comes Extra Large
        assertEquals(5, steppedIndex(0, -1, 6))
        assertEquals(1, steppedIndex(0, 1, 2)) // Background: either arrow toggles
        assertEquals(0, steppedIndex(1, 1, 2))
        assertEquals(1, steppedIndex(0, -1, 2))
        assertEquals(0, steppedIndex(0, 1, 1))
        assertEquals(0, steppedIndex(0, 1, 0))
    }

    @Test fun appearanceChoicesAreAldersOwnLists() {
        assertEquals(1, choiceIndex(SUBTITLE_SIZES, 100)) // the default is Medium
        assertEquals(3, choiceIndex(SUBTITLE_SIZES, 160)) // Extra Large
        assertEquals(0, choiceIndex(SUBTITLE_COLORS, "white"))
        assertEquals(4, choiceIndex(SUBTITLE_COLORS, "cream"))
        assertEquals(0, choiceIndex(SUBTITLE_BACKGROUNDS, true)) // the default is On
        assertEquals(1, choiceIndex(SUBTITLE_BACKGROUNDS, false))
        assertEquals(0, choiceIndex(SUBTITLE_SIZES, 115)) // a value that is no choice counts as the first
        assertEquals(0, choiceIndex(SUBTITLE_COLORS, "pink"))
        // the five names are the five colours Alder draws
        assertEquals(listOf(0xFFFFFFFF, 0xFFBFBFBF, 0xFFFFE600, 0xFF00FFFF, 0xFFFFF5C0).map { it.toInt() },
            SUBTITLE_COLORS.map { subtitleColorValue(it) })
        assertEquals(4, SUBTITLE_SIZES.size)
        assertEquals(2, SUBTITLE_BACKGROUNDS.size)
    }

    @Test fun aFailedHandPickGoesBackToItsSourcesPageNeverASecondOne() {
        assertEquals(PickFailed.AUTOMATIC_SOURCES, pickFailed(movedOn = false, placeholder = true, listUnder = true)) // Play's sources next
        assertEquals(PickFailed.BACK_TO_SOURCES, pickFailed(movedOn = true, placeholder = true, listUnder = true)) // they failed too
        assertEquals(PickFailed.BACK_TO_SOURCES, pickFailed(movedOn = true, placeholder = false, listUnder = true))
        assertEquals(PickFailed.TRY_ANOTHER, pickFailed(movedOn = false, placeholder = false, listUnder = true)) // a real failure
        // Picked in the player's Change Stream list: no Sources page under it, so the card, never a silent close.
        assertEquals(PickFailed.AUTOMATIC_SOURCES, pickFailed(movedOn = false, placeholder = true, listUnder = false))
        assertEquals(PickFailed.TRY_ANOTHER, pickFailed(movedOn = true, placeholder = true, listUnder = false))
    }

    @Test fun nextEpisodeClosesTheSourcesPageOfTheEpisodeBefore() {
        assertTrue(sourcesPageUnder(StreamsActivity::class.java.name)) // a source picked there: the page is under the player
        assertFalse(sourcesPageUnder(DetailsActivity::class.java.name))
        assertFalse(sourcesPageUnder(null)) // Play, Home, or the player before: nothing to close
    }

    @Test fun nextEpisodeAndLowerQualityStartThePlayerUnlessSourcesAreAlwaysListed() {
        assertEquals(PlayerActivity::class.java, newPlayerScreen(alwaysList = false))
        assertEquals(StreamsActivity::class.java, newPlayerScreen(alwaysList = true))
    }

    @Test fun backFromAnAppearanceRowStaysOnThatRow() {
        // Size, Color, Background or a docked Position with its preview showing: Back ends the preview, focus stays (the owner).
        assertEquals(MenuBack.END_PREVIEW, menuBackAction(inAppearance = true, previewShown = true, moreOpen = false))
        // Back again goes on to Subtitles.
        assertEquals(MenuBack.TO_SUBTITLES, menuBackAction(inAppearance = true, previewShown = false, moreOpen = false))
        // In the language columns: More folds, then the menu closes; a stale preview flag means nothing there.
        assertEquals(MenuBack.FOLD_MORE, menuBackAction(inAppearance = false, previewShown = true, moreOpen = true))
        assertEquals(MenuBack.CLOSE, menuBackAction(inAppearance = false, previewShown = false, moreOpen = false))
        assertEquals(MenuBack.CLOSE, menuBackAction(inAppearance = false, previewShown = true, moreOpen = false))
    }

    @Test fun okOrRightStepsTheValueAndLeftGoesBack() {
        val ok = listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)
        ok.forEach { assertEquals(AppearanceKey.NEXT_VALUE, appearanceKeyAction(it, false, 1, 2, 0)) }
        ok.forEach { assertEquals(AppearanceKey.NEXT_VALUE, appearanceKeyAction(it, true, 1, 2, 0)) } // OK is the same in right-to-left
        assertEquals(AppearanceKey.NEXT_VALUE, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_RIGHT, false, 0, 2, 0))
        assertEquals(AppearanceKey.TO_SUBTITLES, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_LEFT, false, 2, 2, 0))
        // right-to-left mirrors the arrows: Left steps, Right goes back
        assertEquals(AppearanceKey.NEXT_VALUE, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_LEFT, true, 0, 2, 0))
        assertEquals(AppearanceKey.TO_SUBTITLES, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_RIGHT, true, 0, 2, 0))
    }

    @Test fun aHeldKeyNeverStepsOrGoesBack() {
        // the Right that brought focus here, still held, must not change a value
        listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT).forEach {
            assertEquals(AppearanceKey.NOTHING, appearanceKeyAction(it, false, 0, 2, 1))
            assertEquals(AppearanceKey.NOTHING, appearanceKeyAction(it, true, 0, 2, 3))
        }
        assertEquals(AppearanceKey.DOWN, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_DOWN, false, 0, 2, 5)) // Up and Down may repeat
    }

    @Test fun upAndDownMoveBetweenTheRows() {
        assertEquals(AppearanceKey.NOTHING, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_UP, false, 0, 2, 0)) // Up on Size stays
        assertEquals(AppearanceKey.UP, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_UP, false, 1, 2, 0))
        assertEquals(AppearanceKey.DOWN, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_DOWN, false, 0, 2, 0))
        assertEquals(AppearanceKey.TO_BUTTON, appearanceKeyAction(KeyEvent.KEYCODE_DPAD_DOWN, false, 2, 2, 0))
        assertNull(appearanceKeyAction(KeyEvent.KEYCODE_BACK, false, 0, 2, 0)) // Back is the menu's own
    }

    @Test fun theAppearanceColumnFitsItsWidestRow() {
        assertEquals(176, appearanceColumnDp(100))
        assertEquals(190, appearanceColumnDp(38 + APPEARANCE_LABEL_GAP + 14 + 85)) // Color, dot and Warm White
        assertEquals(12 + 210 + 6 + 7 + 12, appearanceColumnDp(210)) // a wider row widens the column: nothing is cut
        assertEquals(300, appearanceColumnDp(400)) // a very long translation stays on the screen
    }

    @Test fun theVideosOwnColourTransferDecidesHdr() {
        assertTrue(isHdrVideo(C.COLOR_TRANSFER_ST2084, nameSaysHdr = false)) // HDR10 and Dolby Vision, whatever the name
        assertTrue(isHdrVideo(C.COLOR_TRANSFER_HLG, nameSaysHdr = false))
        assertFalse(isHdrVideo(C.COLOR_TRANSFER_SDR, nameSaysHdr = true)) // an SDR file named "HDRip"
        assertFalse(isHdrVideo(C.COLOR_TRANSFER_GAMMA_2_2, nameSaysHdr = true))
        assertTrue(isHdrVideo(null, nameSaysHdr = true)) // the format says nothing: the name decides
        assertTrue(isHdrVideo(Format.NO_VALUE, nameSaysHdr = true))
        assertFalse(isHdrVideo(null, nameSaysHdr = false))
        assertFalse(isHdrVideo(Format.NO_VALUE, nameSaysHdr = false))
    }

    @Test fun theMenuDimIsStrongerOverHdrVideo() {
        assertEquals(MENU_DIM_SDR, menuDimColor(hdr = false))
        assertEquals(0x99000000.toInt(), MENU_DIM_SDR) // 60%
        assertEquals(MENU_DIM_HDR, menuDimColor(hdr = true))
        assertEquals(0xE6000000.toInt(), MENU_DIM_HDR) // 90%
        assertTrue((menuDimColor(true) ushr 24) > (menuDimColor(false) ushr 24))
        assertEquals(0xF2000000.toInt(), menuDimColor(hdr = true, reduced = true))
    }

    @Test fun highlightReductionRequiresTheSwitchAndHdrContentAndDisplay() {
        assertTrue(reduceHighlights(enabled = true, displayHdr = true, videoHdr = true))
        assertFalse(reduceHighlights(enabled = false, displayHdr = true, videoHdr = true))
        assertFalse(reduceHighlights(enabled = true, displayHdr = false, videoHdr = true))
        assertFalse(reduceHighlights(enabled = true, displayHdr = true, videoHdr = false))
    }

    @Test fun dolbyVisionMimeIdentifiesHdrWhenTheTransferIsMissing() {
        assertTrue(isHdrVideo(null, false, MimeTypes.VIDEO_DOLBY_VISION))
        assertTrue(isHdrVideo(Format.NO_VALUE, false, MimeTypes.VIDEO_DOLBY_VISION))
        assertFalse(isHdrVideo(null, false, MimeTypes.VIDEO_H265))
        assertFalse(isHdrVideo(C.COLOR_TRANSFER_SDR, false, MimeTypes.VIDEO_DOLBY_VISION))
    }

    @Test fun hdRipAloneIsNotAnHdrPlaybackHint() {
        fun named(name: String) = Stream("", "", "", emptyMap(), 0L, name, null)
        assertFalse(named("Movie.HDRip.mkv").playbackHdrHint)
        assertTrue(named("Movie.HDRip.HDR10.mkv").playbackHdrHint)
        assertTrue(named("Movie.HDRip.DV.mkv").playbackHdrHint)
    }

    @Test fun theThreeColumnsFitA960DpScreenWithAnOrdinarySubtitleName() {
        // Check the ordinary More widths with the largest Appearance column.
        val widest = MENU_AUDIO_MORE_W + MENU_SUBS_MORE_W + appearanceColumnDp(400) + 2 * MENU_COL_GAP
        assertEquals(894, widest)
        val start = menuExpandedStartPx(960, widest, 235, Screen.PAD)
        assertEquals(33, start)
        assertEquals(33, 960 - start - widest)
        assertEquals(0, menuExpandedStartPx(800, widest, 100, Screen.PAD))
    }

    @Test fun theSampleTracksTheMenuHeader() {
        assertEquals(428, menuCaptionBottomPx(452, MENU_SAMPLE_GAP))
        assertEquals(276, menuCaptionBottomPx(300, 24)) // a taller menu pushes it up
        assertEquals(0, menuCaptionBottomPx(10, 24)) // never below the top
    }

    @Test fun trackNumberIsThePlaceNotTheFileId() {
        // The id of a track ("2" in an MP4, "aac:Main" in HLS, "1/257" in TS) never reaches the name.
        assertEquals("1", trackNumber(0))
        assertEquals("2", trackNumber(1))
        assertEquals("12", trackNumber(11))
    }

    @Test fun theAudioFormatTakesAtmosFromTheLabelButNeverTheReleaseGroup() {
        val truehd = MimeTypes.AUDIO_TRUEHD
        assertEquals("Dolby TrueHD Atmos 7.1", audioFormatText("Dolby TrueHD", truehd, "BTM TrueHD Atmos 7.1", "7.1"))
        assertEquals("Dolby TrueHD 7.1", audioFormatText("Dolby TrueHD", truehd, "BTM TrueHD 7.1", "7.1"))
        assertEquals("Dolby Digital Plus Atmos 5.1", audioFormatText("Dolby Digital Plus", MimeTypes.AUDIO_E_AC3, "DDP ATMOS", "5.1"))
        assertEquals("Dolby Atmos 5.1", audioFormatText("Dolby Atmos", MimeTypes.AUDIO_E_AC3_JOC, "Atmos", "5.1")) // not twice
        assertEquals("AAC Stereo", audioFormatText("AAC", MimeTypes.AUDIO_AAC, "Atmos", "Stereo")) // only a Dolby track
        assertEquals("Dolby TrueHD 7.1", audioFormatText("Dolby TrueHD", truehd, "Atmosphere", "7.1")) // whole word
        assertEquals("DTS:X 7.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "BTM DTS-X 7.1", "7.1"))
        assertEquals("DTS:X 7.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "DTS:X", "7.1"))
        assertEquals("DTS:X 7.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "Movie DTSX 7.1", "7.1"))
        assertEquals("DTS 5.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "Movie.2019.1080p.BluRay.DTS.x264-GRP", "5.1")) // x264 is a video codec
        assertEquals("DTS 5.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "Movie.DTS-x265", "5.1"))
        assertEquals("DTS-HD MA 5.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "DTS-HD.MA 5.1", "5.1"))
        assertEquals("DTS-HD MA 5.1", audioFormatText("DTS-HD", MimeTypes.AUDIO_DTS_HD, "BTM DTS-HD MA", "5.1"))
        assertEquals("DTS-HD MA 7.1", audioFormatText("DTS-HD", MimeTypes.AUDIO_DTS_HD, "DTS-HD Master Audio", "7.1"))
        assertEquals("DTS-HD MA 7.1", audioFormatText("DTS-HD", MimeTypes.AUDIO_DTS_HD, "DTS_HD_Master_Audio_7.1", "7.1"))
        assertEquals("DTS-HD MA 5.1", audioFormatText("DTS", MimeTypes.AUDIO_DTS, "DTS-HD.Master.Audio", "5.1"))
        assertEquals("DTS-HD 5.1", audioFormatText("DTS-HD", MimeTypes.AUDIO_DTS_HD, "DTS-HD HRA 5.1", "5.1")) // High Resolution is not MA
        assertEquals("DTS-HD 5.1", audioFormatText("DTS-HD", MimeTypes.AUDIO_DTS_HD, "DTS-HD High Resolution Audio", "5.1"))
        assertEquals("Dolby TrueHD Atmos 7.1", audioFormatText("Dolby TrueHD", truehd, "TrueHD_Atmos_7.1", "7.1")) // "_" is no word letter
        assertEquals("Dolby TrueHD 7.1", audioFormatText("Dolby TrueHD", truehd, "TrueHD_Atmosphere_7.1", "7.1"))
        assertEquals("DTS:X 7.1", audioFormatText("DTS:X", MimeTypes.AUDIO_DTS_X, "DTS-HD MA", "7.1")) // a DTS:X track stays DTS:X
        assertEquals("Dolby Digital", audioFormatText("Dolby Digital", MimeTypes.AUDIO_AC3, null, null))
        assertEquals("", audioFormatText(null, null, "BTM", null))
        assertEquals("Stereo", audioFormatText(null, null, "BTM", "Stereo"))
    }
}
