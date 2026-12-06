package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class StreamTextTest {
    @Test fun sizeAndSeedersComeFromTheAddonText() {
        val torrentio = JSONObject().put("name", "Torrentio\n4k").put("infoHash", "65fc916711647cfe3a5ab0e3718f776414a5914f")
            .put("title", "Night of the Living Dead 1968 2160p BluRay\n👤 52 💾 4.35 GB ⚙️ YTS")
        val s = requireNotNull(Stream.from(torrentio, allowTorrents = true))
        assertTrue(s.slowStart)
        assertEquals(4_350_000_000L, s.size)
        assertEquals(52, s.seeders)
        assertEquals(812_000_000L, sizeIn("1080p · 812 MB · 10 MB/s"))
        assertEquals(0L, sizeIn("no size here"))
        assertNull(seedersIn("Torrentio 4k"))
    }

    @Test fun audioReadsFormatAndChannels() {
        assertEquals("DD+ 5.1", audioSummary("movie.2160p.web-dl.ddp5.1.atmos-x".replace("atmos", "")))
        assertEquals("Atmos 7.1", audioSummary("truehd.7.1.atmos"))
        assertEquals("AAC 2.0", audioSummary("x265.10bit.aac2.0"))
        assertEquals("DTS-HD 5.1", audioSummary("dts-hd.ma.5.1"))
        assertEquals("FLAC Mono", audioSummary("h265.sdr.flac.mono"))
        assertNull(audioSummary("2160p bluray x265"))
    }

    private fun source(words: String, size: Long = 0) = Stream("", words, "url", emptyMap(), size, null, null)

    @Test fun displaySizeRoundsHalfUpInTheUnitOfTheFile() {
        assertEquals("—", sourceSize(0))
        assertEquals("870 MB", sourceSize(869_500_000))
        assertEquals("999 MB", sourceSize(999_499_999))
        assertEquals("1 GB", sourceSize(999_500_000))
        assertEquals("1 GB", sourceSize(999_999_999))
        assertEquals("1 GB", sourceSize(1_000_000_000))
        assertEquals("79 GB", sourceSize(78_500_000_000))
        assertEquals("91 GB", sourceSize(91_200_000_000))
    }

    @Test fun sourcesAndTheLoadingPageNameFormatsAlike() {
        assertEquals("4K", heightLabel(2160))
        assertEquals("720p", heightLabel(720))
        assertNull(heightLabel(0))
        assertEquals("Dolby Digital+ 5.1", soundWords("DD+ 5.1", "Stereo"))
        assertEquals("Stereo", soundWords("2.0", "Stereo"))
        assertEquals("Atmos 7.1", soundWords("Atmos 7.1", "Stereo"))
    }

    @Test fun onlyExplicitlyUncachedDebridShowsSlowStart() {
        fun slow(title: String) = Stream(title, "", "url", emptyMap(), 0, null, null).slowStart
        assertFalse(slow("Direct"))
        assertFalse(slow("[RD]"))
        assertFalse(slow("[RD+]"))
        assertTrue(slow("[RD download]"))
    }

    @Test fun unlabelledSourceMatchesTheOriginalLanguageAndCanBeBest() {
        val unlabelled = source("Remux")
        val korean = source("Korean")
        val ranked = listOf(source("French"), unlabelled, korean)
        assertEquals(listOf(unlabelled, korean), ranked.filter { streamSpeaks(it, "ko", "ko") })
        assertSame(unlabelled, ranked.first { streamSpeaks(it, "ko", "ko") })
        assertFalse(streamSpeaks(unlabelled, "fr", "ko"))
    }

    @Test fun fileSizeAloneOrdersRowsAndTiesKeepAddonOrder() {
        val a = source("1080p", 800_000_000)
        val b = source("4k", 800_000_000)
        val c = source("480p", 999_000_000)
        val unknown = source("4k")
        assertEquals(listOf(c, a, b, unknown), sourcesBySize(listOf(unknown, a, c, b)))
    }

    @Test fun audioDefaultsToAvailableOriginalOrAll() {
        val codes = listOf("en", "fr")
        assertEquals("fr", sourceAudio("fr", codes, false, null))
        assertNull(sourceAudio("ko", codes, false, null))
        assertNull(sourceAudio(null, codes, false, null))
        assertNull(sourceAudio("en", emptyList(), false, null))
        assertEquals("en", sourceAudio("fr", codes, true, "en"))
        assertNull(sourceAudio("fr", codes, true, null))
    }

    @Test fun originalSuffixOnlyAppliesToTheSelectedNonEnglishOriginal() {
        assertTrue(showOriginalAudio("ko", "ko"))
        assertFalse(showOriginalAudio("en", "en"))
        assertFalse(showOriginalAudio("fr", "ko"))
        assertFalse(showOriginalAudio(null, "ko"))
        assertFalse(showOriginalAudio("fr", null))
    }

    @Test fun languageCardsDescribeDifferencesOnlyWithAllLanguages() {
        fun card(words: String, filter: String?, original: String? = "ko") =
            streamSpokenTag(source(words), filter, original, "en", "Multi Audio")
        assertNull(card("English + French", "en"))
        assertNull(card("English French Spanish", "fr"))
        assertNull(card("Korean", null))
        assertNull(card("", null))
        assertEquals("English", card("", null, original = null))
        assertEquals("English", card("English", null))
        assertEquals("English + French", card("French English", null))
        assertEquals("Multi Audio", card("English French Spanish", null))
        assertEquals("Multi Audio", card("Dual Audio", null))
    }

    @Test fun formatCardShowsTheBestVideoFormat() {
        assertEquals("Dolby Vision", source("DV HDR10+").videoFormat)
        assertEquals("HDR10+", source("HDR10+").videoFormat)
        assertEquals("HDR10", source("HDR10").videoFormat)
        assertEquals("HDR", source("HDR").videoFormat)
        assertNull(source("SDR").videoFormat)
    }

    @Test fun hdRipOnlyGetsAFormatCardWithASeparateHdrTag() {
        assertNull(source("Movie.HDRip.mkv").videoFormat)
        assertEquals("HDR", source("Movie.HDRip.HDR.mkv").videoFormat)
        assertEquals("HDR10", source("Movie.HDRip.HDR10.mkv").videoFormat)
        assertEquals("Dolby Vision", source("Movie.HDRip.DV.mkv").videoFormat)
    }
}
