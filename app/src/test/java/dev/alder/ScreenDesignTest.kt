package dev.alder

import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.media3.common.MimeTypes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Test

class ScreenDesignTest {
    @Test fun posterGlowUsesArtAndCapsBrightPosters() {
        assertEquals(0x8CFF0000.toInt(), filmGlow(intArrayOf(0xFFFF0000.toInt())))
        assertEquals(0x8CB2B2B2.toInt(), filmGlow(intArrayOf(0xFFFFFFFF.toInt())))
    }

    @Test fun shadeRespondsToBrightnessOnTheTextSide() {
        assertEquals(true, brightLeft(intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 2))
        assertEquals(false, brightLeft(intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), 2))
    }

    @Test fun homeSynopsisEndsAtACompleteSentenceWhenClipped() {
        assertEquals("First sentence.", synopsisAtSentence("First sentence. The second is longer.", 23))
        assertEquals("No…", synopsisAtSentence("No punctuation here", 7))
        val city = "Sgt. Wayne Jenkins leads a unit. It goes wrong."
        assertEquals("Sgt. Wayne Jenkins…", synopsisAtSentence(city, 20))
        assertEquals("Sgt. Wayne Jenkins leads a unit.", synopsisAtSentence(city, 40))
        assertEquals("Agents in the U.S. hunt a spy.", synopsisAtSentence("Agents in the U.S. hunt a spy. Then more.", 35))
        assertEquals("Find the remaining Horcruxes…", synopsisAtSentence("Find the remaining Horcruxes, and return.", 30))
    }

    @Test fun languageCodesFromEverySourceMatch() {
        listOf("es", "spa", "spl", "es-MX", "Spanish").forEach { assertEquals("es", Languages.code(it)) }
        assertEquals("de", Languages.code("ger"))
        assertEquals("fr", Languages.code("fre"))
        assertEquals("nl", Languages.code("dut"))
        listOf("pob", "pt-BR", "pt_br", "por-BR", "Portuguese (Brazil)").forEach { assertEquals("pt-BR", Languages.code(it)) }
        listOf("pt", "por", "pom", "pt-PT", "Portuguese").forEach { assertEquals("pt", Languages.code(it)) }
        assertEquals(2, Languages.match("pob", "pt-BR"))
        assertEquals(1, Languages.match("por", "pt-BR"))
        assertEquals(0, Languages.match("spa", "pt-BR"))
        assertEquals("Portuguese (Brazil)", Languages.name("pob"))
        assertEquals("he", Languages.code("heb"))
        assertEquals(null, Languages.code("und"))
        assertEquals(true, Languages.same("eng", "en"))
        assertEquals(false, Languages.same("und", "und"))
        assertEquals(listOf("en", "es"), Languages.all.take(2))
    }

    @Test fun audioLanguagesFromFlagsNamesAndTags() {
        assertEquals(setOf("en", "it"), audioLanguagesIn("👤 52 💾 4.2 GB ⚙️ ThePirateBay 🇬🇧 / 🇮🇹"))
        assertEquals(setOf("en", "es"), audioLanguagesIn("🇺🇸🇪🇸")) // not also Sweden from the middle letters
        assertEquals(setOf("en", "hi"), audioLanguagesIn("🌐 English | Hindi"))
        assertEquals(setOf("it"), audioLanguagesIn("Movie.2024.1080p.BluRay.ITA.x264"))
        assertEquals(setOf("fr"), audioLanguagesIn("Movie 2024 TRUEFRENCH 2160p WEB"))
        assertEquals(emptySet<String>(), audioLanguagesIn("Movie.2024.2160p.WEB-DL.DV.HDR.H265"))
        // Subtitle flags after 💬 and "<lang> subs" tags are ignored for all languages.
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("🎙️ 🇬🇧 💬 🇬🇧 🇸🇦 🇨🇳 🇩🇰 🇳🇱 🇫🇮 🇫🇷")))
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("🎙️ 🇬🇧 💬 🇬🇧 / 🇳🇱")))
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("🎙️ 🇬🇧 💬 🇬🇧, 🇳🇱 | 🇫🇷 · 🇩🇪 & 🇪🇸 + 🇮🇹 - 🇯🇵")))
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("Movie.2024.1080p.WEB-DL.ENG.NL.Subs")))
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("Movie 2024 NLSubs ENG")))
        assertEquals(setOf("fr"), audioLanguagesIn(withoutSubtitleLanguages("Movie 2024 FRENCH | Subs ENG")))
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("Audio: English Subtitles: Dutch, French")))
        assertEquals(setOf("en"), audioLanguagesIn(withoutSubtitleLanguages("Movie.2024.ENG.Subs.NL")))
        assertEquals(emptySet<String>(), audioLanguagesIn(withoutSubtitleLanguages("Movie 2024 NL Subs HEVC")))
        assertEquals(emptySet<String>(), audioLanguagesIn(withoutSubtitleLanguages("Movie 2024 Subs NL HEVC")))
        assertEquals(setOf("nl"), audioLanguagesIn(withoutSubtitleLanguages("Frozen (2013) BRRip NL Gesproken")))
        assertEquals(setOf("nl"), audioLanguagesIn(withoutSubtitleLanguages("100%NL - Zootropolis")))
        assertEquals(setOf("nl"), audioLanguagesIn(withoutSubtitleLanguages("Movie 2024 Vlaams NLD")))
    }

    @Test fun brazilianPortugueseMatchesPortugueseAudioStreams() {
        val brazilianFlag = Stream("Torrentio", "Movie 1080p 🇧🇷 / 🇬🇧", "https://example.invalid/pt.mkv", emptyMap(), 0L, null, null)
        assertTrue(brazilianFlag.mentions("pt-BR"))
        assertTrue(streamSpeaks(brazilianFlag, "pt-BR", null))
        assertEquals("Portuguese + English", streamSpokenTag(brazilianFlag, null, "pt", "pt-BR", "Multi Audio"))
    }

    @Test fun subtitleUsesValueEqualityForSelectionLookup() {
        val first = Subtitle("https://subs.example/en.srt", "eng", "OpenSubtitles")
        val duplicate = Subtitle("https://subs.example/en.srt", "eng", "OpenSubtitles")
        assertEquals(first, duplicate)
        assertEquals(0, listOf(first).indexOf(duplicate))
    }

    @Test fun whatsNewReadsOneVersionsEntries() {
        val log = "# Changelog\n\n- a rule, not a change\n\n## Unreleased\n\n- Next\n\n## 1.2\n\n### New\n- **One.** First\n\n### Fixes\n- Two\n\n## 1.1\n\n- Old\n"
        assertEquals(listOf("**One.** First", "Two"), changesFor(log, "1.2").map { it.text })
        assertEquals(listOf("New", "Fixes"), changesFor(log, "1.2").map { it.group })
        assertEquals(listOf(null), changesFor(log, "Unreleased").map { it.group })
        assertEquals(0, changesFor(log, "1.3").size)
        assertEquals(2, changesFor(log, "1.2-audit7").size)
        assertEquals(2, changesFor(log, "1.2-wt-staging").size)
        assertEquals(2, changesFor(log, "1.2-wt-staging14").size)
        assertEquals(2, changesFor(log, "1.2-rc1").size)
        assertEquals(2, changesFor(log, "1.2-tp4a").size)
        assertEquals(2, changesFor(log, "1.2-trailers4b").size)
    }

    @Test fun whatsNewHighlightsFollowEditorialOrderAcrossGroups() {
        val log = """## Unreleased
            |### New
            |<!-- Spotlight -->
            |- **Trailers.** Play a trailer.
            |- **30 GB limit.** Choose a limit.
            |<!-- Spotlight -->
            |- **Live TV.** Watch a channel.
            |### Easier to use
            |<!-- Spotlight -->
            |- **Direct play.** Select Play.
            |### Fixes
            |- **Back.** Close the panel.
        """.trimMargin()
        val changes = changesFor(log, "Unreleased")
        assertEquals(listOf("Trailers", "Live TV", "Direct play"), showcaseHighlights(changes).map { it.title })
        assertEquals(listOf(null, null, null), showcaseHighlights(changes).map { it.image })
        val pictured = changesFor("## 2.0\n<!-- Spotlight: whats-new/a.webp -->\n- **P2P.** Play.\n- **Plain.** Text.", "2.0")
        assertEquals(listOf("whats-new/a.webp", null), pictured.map { it.image })
        assertEquals(listOf(true, false), pictured.map { it.spotlight })
        assertEquals(listOf("New", "New", "Easier to use"), showcaseHighlights(changes).map { it.group })
        assertEquals(5, changes.size)
        assertEquals(listOf("Trailers", "30 GB limit", "Live TV", "Direct play", "Back"),
            showcaseHighlights(changes.map { Change(it.group, it.text) }).map { it.title })
    }

    @Test fun whatsNewReadsCompactArtAndKeepsSettingsPathsSeparate() {
        val log = """## Unreleased
            |### New
            |<!-- Spotlight -->
            |<!-- Player: VLC whats-new/player-icon.webp -->
            |- **External player.** Choose an installed player. **Settings → Streams → Video player**.
            |<!-- Detail: whats-new/b.webp -->
            |- **Sources.** Find more sources.
            |- **Picture size.** Choose **Zoom**. **Audio & subtitles → Sync & Style → Picture**.
            |- **Older entry.** Select **Settings → Profile** to change it.
        """.trimMargin()
        val changes = changesFor(log, "Unreleased")
        assertEquals(listOf("External player"), showcaseHighlights(changes).map { it.title })
        assertEquals(listOf(null, "whats-new/b.webp", null, null), changes.map { it.detailImage })
        assertEquals(4, changes.size) // an old Player marker is read as nothing: the entry stays, as text
        assertEquals(listOf("Settings → Streams → Video player", null, "Audio & subtitles → Sync & Style → Picture", null),
            changes.map { it.settingsPath })
        assertEquals(listOf("Choose an installed player.", "Find more sources.", "Choose **Zoom**.",
            "Select **Settings → Profile** to change it."), changes.map { it.summary })
        val titleCase = changesFor("## 2.0\n- **Preview.** See it. **Audio & Subtitles → Appearance → Position**", "2.0").single()
        assertEquals("Audio & Subtitles → Appearance → Position", titleCase.settingsPath)
        assertEquals("See it.", titleCase.summary)
    }

    @Test fun whatsNewReadsStoriesWithParts() {
        val log = """## 2.0
            |### New
            |<!-- Spotlight: whats-new/a.webp -->
            |- **Party.** One line.
            |  <!-- Detail: whats-new/b.webp -->
            |  - **Host.** Press it.
            |  <!-- Spotlight: whats-new/c.webp -->
            |  - **Join.** Enter the code. **Settings → Rooms → Join**
            |  - **Good to Know.** Facts.
            |
            |  > **Back in the Room.** GitHub only.
            |    - **Deeper.** GitHub only too.
            |  ![A picture](docs/x.webp)
            |### Easier to use
            |  - **Stray.** Indented right after a heading.
            |<!-- Spotlight -->
            |- **Plain.** Text.
            |  - **Part of Plain.** It follows.
        """.trimMargin()
        val changes = changesFor(log, "2.0")
        assertEquals(listOf("Party", "Stray", "Plain"), changes.map { it.title })
        val party = changes[0]
        assertEquals(listOf("Host", "Join", "Good to Know"), party.parts.map { it.title })
        assertEquals("whats-new/a.webp", party.image)
        assertEquals(listOf("whats-new/b.webp", null, null), party.parts.map { it.detailImage })
        assertEquals(listOf(null, null, null), party.parts.map { it.image }) // a Spotlight above a part is ignored
        assertTrue(party.parts.none { it.spotlight })
        assertEquals("Settings → Rooms → Join", party.parts[1].settingsPath)
        assertEquals("Enter the code.", party.parts[1].summary)
        assertEquals("New", party.parts[0].group)
        assertFalse((changes + party.parts).any { "Back in the Room" in it.text || "Deeper" in it.text || "picture" in it.text })
        assertEquals("Easier to use", changes[1].group)
        assertTrue(changes[1].parts.isEmpty())
        assertEquals(listOf("Part of Plain"), changes[2].parts.map { it.title })
        // A story with parts is one Spotlight; its parts are never counted.
        assertEquals(listOf("Party", "Plain"), showcaseHighlights(changes).map { it.title })
        assertEquals(listOf(true, false, true), changes.map { it.spotlight })
    }

    @Test fun whatsNewPicturesShipForTheLastTwoReleases() {
        // Every picture the .31 and .30 notes name is in the app. .30's translations have English's shape; from .31 on
        // the notes are English only (owner, December 22): no language has a section, so the page falls back to English.
        val root = listOf(java.io.File("."), java.io.File("..")).first { java.io.File(it, "CHANGELOG.md").isFile }
        val log = java.io.File(root, "CHANGELOG.md").readText()
        val assets = java.io.File(root, "app/src/main/assets/whats-new").list()!!.map { "whats-new/$it" }
        for (version in listOf("1.4-chadflix.31", "1.4-chadflix.30")) {
            fun shape(notes: String) = changesFor(notes, version).map { c ->
                listOf(c.spotlight, c.image, c.detailImage, c.parts.map { listOf(it.detailImage, it.image) })
            }
            val english = shape(log)
            val named = changesFor(log, version).flatMap { c -> listOf(c.image, c.detailImage) + c.parts.map { it.detailImage } }.filterNotNull()
            if (version == "1.4-chadflix.31") assertEquals(listOf("whats-new/31-ai-rows.webp"), named)
            else assertEquals(version, 14, named.size)
            named.forEach { assertTrue("$version names a missing $it", it in assets) }
            for (language in listOf("ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                assertEquals("$version $language", if (version == "1.4-chadflix.30") english else emptyList(), shape(notes))
            }
        }
    }

    @Test fun newestChadFlixSpotlightsMatchTheRelease() {
        // The app shows only the installed version's section; a plain Spotlight or a GitHub image shows no picture on the TV.
        val root = listOf(java.io.File("."), java.io.File("..")).first { java.io.File(it, "CHANGELOG.md").isFile }
        val log = java.io.File(root, "CHANGELOG.md").readText()
        val gradle = java.io.File(root, "app/build.gradle.kts").readText()
        // A test build's label (1.4-chadflix.17-cinema25, -rc1, -b23A2) is the release it leads to.
        val build = Regex("""versionName = "([^"]+)"""").find(gradle)!!.groupValues[1]
        val version = build.replace(Regex("""-(?:(?:rc|b|trailers)\d+\w*|[a-z]+\d+[A-Z]?)$"""), "")
            .replace(Regex("""(chadflix\.\d+)\.\d+$"""), "$1") // a hotfix (1.4-chadflix.17.1) of its release
        val spotlights = changesFor(log, version).filter { it.spotlight }
        assertTrue("$version has no Spotlight", spotlights.isNotEmpty())
        if (version == "1.4-chadflix.30") {
            assertEquals(listOf("My Lists", "Notifications", "Page Navigation", "AI Search"), spotlights.map { it.title })
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 11, entries.size)
                assertEquals(language, listOf(0, 1, 2, 3), entries.indices.filter { entries[it].spotlight })
                assertEquals(language, listOf(2, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0), entries.map { it.parts.size })
                assertTrue(language, (entries + entries.flatMap { it.parts }).all { it.title.isNotBlank() && it.summary.isNotBlank() })
            }
        }
        if (version == "1.4-chadflix.28") {
            // Watch Party is one Spotlight with five parts (B, 2026-12-19); Back in the Room stays on GitHub.
            assertEquals(listOf("Watch Party", "Player Buttons Sit Lower"), spotlights.map { it.title })
            assertEquals(listOf("Host a Watch Party", "Join with a Code", "The Host Moves the Movie", "Chat and Reactions", "Good to Know"),
                spotlights[0].parts.map { it.title })
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 4, entries.size)
                assertEquals(language, listOf(0, 1), entries.indices.filter { entries[it].spotlight })
                assertEquals(language, listOf(5, 0, 0, 0), entries.map { it.parts.size })
                assertFalse(language, (entries + entries[0].parts).any { "Back in the Room" in it.text || "Reconnecting" in it.text })
                if (language == "en") assertEquals("Settings → Profile & Add-ons → Join Room", entries[0].parts[1].settingsPath)
                assertTrue(language, (entries + entries[0].parts).all { it.title.isNotBlank() && it.summary.isNotBlank() })
                assertEquals(language, listOf("whats-new/28-lobby.webp", "whats-new/28-player.webp", null, null), entries.map { it.image })
                assertEquals(language, listOf("whats-new/28-host.webp", "whats-new/28-join.webp", "whats-new/28-controls.webp",
                    "whats-new/28-chat.webp", null), entries[0].parts.map { it.detailImage })
            }
            return
        }
        if (version == "1.4-chadflix.29") {
            assertEquals(listOf("Home Is Back"), spotlights.map { it.title })
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 5, entries.size)
                assertEquals(language, listOf(0), entries.indices.filter { entries[it].spotlight })
                assertEquals(language, "whats-new/29-home.webp", entries.first().image)
                assertTrue(language, entries.all { it.settingsPath == null && it.title.isNotBlank() && it.summary.isNotBlank() })
            }
        }
        if (version == "1.4-chadflix.26") {
            assertEquals(listOf("Move Home Rows", "A New Look for Ask AI", "Search Opens on Voice", "TV Premieres This Month"),
                spotlights.map { it.title })
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 5, entries.size)
                assertEquals(language, listOf(0, 1, 2, 3), entries.indices.filter { entries[it].spotlight })
                if (language == "en") assertEquals("Settings → Customize Home", entries.first().settingsPath)
                assertTrue(language, entries.all { it.title.isNotBlank() && it.summary.isNotBlank() })
                assertTrue(language, entries.all { it.image == null && it.detailImage == null })
            }
            return
        }
        if (version == "1.4-chadflix.25") {
            assertEquals("A Bigger Calendar", spotlights.first().title)
            assertEquals("Try Asking Cards", spotlights[2].title)
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 10, entries.size)
                assertEquals(language, listOf(0, 1, 2, 3), entries.indices.filter { entries[it].spotlight })
                if (language == "en") assertEquals(listOf(3), entries.indices.filter { entries[it].settingsPath != null })
                if (language == "en") assertEquals("Settings → Customize Home → Tabs", entries[3].settingsPath)
                assertTrue(language, entries.all { it.title.isNotBlank() && it.description.isNotBlank() })
                assertTrue(language, entries.all { it.image == null && it.detailImage == null })
            }
            return
        }
        if (version == "1.4-chadflix.24") {
            assertEquals("TV in the Calendar", spotlights.first().title)
            assertEquals("Settings → Customize Home → General → New Episode Alerts", spotlights[1].settingsPath)
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 8, entries.size)
                assertEquals(language, listOf(0, 1, 2, 4), entries.indices.filter { entries[it].spotlight })
                if (language == "en") assertEquals(listOf(1, 3), entries.indices.filter { entries[it].settingsPath != null })
                if (language == "en") assertEquals("Settings → Advanced → Preview Quality", entries[3].settingsPath) // moved there 2026-12-16
                assertTrue(language, entries.all { it.title.isNotBlank() && it.description.isNotBlank() })
                assertTrue(language, entries.all { it.image == null && it.detailImage == null })
            }
            return
        }
        if (version == "1.4-chadflix.23") {
            assertEquals("Release Calendar", spotlights.first().title)
            assertTrue(spotlights.single { it.title == "A New Ask AI" }.description.contains("Select **AI** beside **Voice** in **Search**"))
            assertEquals("Settings → Customize Home → General → Hide Lesser-Known Foreign Titles", spotlights.last().settingsPath)
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entries = changesFor(notes, build)
                assertEquals(language, changesFor(notes, version).map { it.text }, entries.map { it.text })
                assertEquals(language, 9, entries.size)
                assertEquals(language, listOf(0, 1, 2, 3, 5), entries.indices.filter { entries[it].spotlight })
                assertTrue(language, entries.all { it.title.isNotBlank() && it.description.isNotBlank() })
                assertTrue(language, entries.all { it.image == null && it.detailImage == null })
            }
            return
        }
        if (version == "1.4-chadflix.22") {
            val entries = changesFor(log, build)
            assertEquals(changesFor(log, version).map { it.text }, entries.map { it.text })
            assertEquals("Ask AI", showcaseHighlights(entries).first().title)
            assertTrue(entries.all { it.title.isNotBlank() && it.description.isNotBlank() })
            spotlights.forEach { assertNull(it.image) }
            return
        }
        if (version == "1.4-chadflix.21") {
            for (language in listOf("en", "ar", "de", "es", "fr", "hi", "it", "pt")) {
                val notes = if (language == "en") log else java.io.File(root, "app/src/main/assets/release-notes/$language.md").readText()
                val entry = changesFor(notes, "$version-rc1").single()
                if (build.startsWith("$version-rc") || build.startsWith("$version-b"))
                    assertEquals(language, entry.title, changesFor(notes, build).single().title)
                assertTrue(language, entry.spotlight && entry.title.isNotBlank() && entry.description.isNotBlank())
                assertNull(language, entry.image)
            }
            return
        }
        // Android assets are case-sensitive and this Mac's disk is not, so compare names as the folder lists them.
        val assets = java.io.File(root, "app/src/main/assets/whats-new").list()!!.map { "whats-new/$it" }
        spotlights.forEach { change ->
            val image = change.image
            assertTrue("$version: ${change.title} names no in-app picture", image != null)
            assertTrue("$version: ${change.title} names a missing $image", image in assets)
            // Under a full picture a trailing settings path falls below the screen; name the place in the sentence.
            assertNull("$version: ${change.title} has a trailing settings path", change.settingsPath)
        }
    }

    @Test fun whatsNewKeepsABoldNameOnOneLine() {
        // changeLine's bold runs: a name has no ordinary space, a path breaks beside its arrows, a sentence wraps.
        assertEquals("Add to a Watchlist", boldName("Add to a Watchlist"))
        assertEquals("Audio & Subtitles → Appearance → Position", boldName("Audio & Subtitles → Appearance → Position"))
        assertEquals("Hold OK for More.", boldName("Hold OK for More."))
        // Two names joined by a dot break only after it: wider than a column at Largest text otherwise.
        assertEquals("In\u00a0Theaters\u00a0· Stream\u00a0Available", boldName("In Theaters · Stream Available"))
    }

    @Test fun whatsNewSmallFixesReadAsATitleAndASentence() {
        val changes = changesFor("""## 1.0
            |### Fixes
            |- **Small fixes for Search:** the remote no longer slips off **Filters**.
            |- **Small fixes for lists:** **Down** right after a list closes now moves.
        """.trimMargin(), "1.0")
        assertEquals(listOf("Small fixes for Search", "Small fixes for lists"), changes.map { it.title })
        assertEquals(listOf("The remote no longer slips off **Filters**.", "**Down** right after a list closes now moves."),
            changes.map { it.summary })
    }

    @Test fun debridServiceFromTagsAndLinks() {
        fun of(name: String, url: String = "https://example.com/v.mkv") = debridOf(name, url)?.let { "${it.name} ${it.cached}" }
        assertEquals("Real-Debrid true", of("[RD+] Torrentio\n4k"))
        assertEquals("Real-Debrid false", of("[RD download] Torrentio\n1080p"))
        assertEquals("TorBox true", of("[TB⚡] Comet 2160p"))
        assertEquals("AllDebrid false", of("[AD⏳] AIOStreams"))
        assertEquals("Real-Debrid true", of("MediaFusion ⚡RD 4K"))
        assertEquals("Premiumize null", of("Torrentio\n4k", "https://torrentio.strem.fun/resolve/premiumize/key/hash/null/0/v.mkv"))
        assertEquals("Real-Debrid null", of("Direct", "https://abc.download.real-debrid.com/d/X/v.mkv"))
        assertEquals(null, of("Movie.2024.1080p.WEB-DL.DDP5.1")) // DL and DD aren't services without a tag
        assertEquals(null, of("[HDR] 4K"))
    }

    @Test fun homeRecommendationRowHasTheShortLabel() {
        assertEquals("More like Dune", homeRowName("Because you watched Dune"))
        assertEquals("More like Crayon Shin-chan", homeRowName("Because you watched Crayon Shin-chan: Pursuit"))
        assertEquals("Popular", homeRowName("Popular"))
        assertEquals("More like Doctor Strange in the Multiverse of Madness",
            homeRowName("Because you watched Doctor Strange in the Multiverse of Madness"))
    }

    @Test fun catalogGenresUseAvailableOptionsInScreenOrder() {
        assertEquals(listOf("Drama", "Comedy", "Sci-Fi", "Western"),
            catalogGenres(listOf("Western", "Comedy", "All", "Drama", "Sci-Fi", "drama")))
    }

    @Test fun genreStripWaitsForAllRowsAndKeepsOnlyRowsWithTitles() {
        val names = listOf("Drama", "Comedy", "Sci-Fi")
        assertEquals(null, settledGenres(names, mapOf("Drama" to true, "Comedy" to false)))
        assertEquals(listOf("Drama", "Sci-Fi"), settledGenres(names,
            mapOf("Drama" to true, "Comedy" to false, "Sci-Fi" to true)))
        assertEquals(emptyList<String>(), settledGenres(names, names.associateWith { false }))
    }

    @Test fun genreShortcutsKeepEachAddOnQueryValue() {
        assertEquals("Sci-Fi", genreLabel("science fiction"))
        assertEquals("Sci-Fi", genreLabel(" sci-fi "))
        assertEquals("Science Fiction", genreOption(listOf("Drama", "Science Fiction"), "Sci-Fi"))
        assertEquals("sci-fi", genreOption(listOf("sci-fi"), "Sci-Fi"))
        assertEquals(null, genreOption(listOf("Fantasy"), "Sci-Fi"))
    }

    @Test fun genreFactsOmitEitherDirectionOfAPairedGenre() {
        fun visible(row: Set<String>, genre: String) = HomeStyle.visibleGenre(row, listOf(genre))
        val pairs = mapOf("Action & Adventure" to listOf("Action", "Adventure"),
            "Sci-Fi & Fantasy" to listOf("Sci-Fi", "Science Fiction", "Fantasy"),
            "War & Politics" to listOf("War", "POLITICS"))
        pairs.forEach { (pair, halves) -> halves.forEach { half ->
            assertEquals(null, visible(HomeStyle.rowGenreNames(listOf(pair)), half))
            assertEquals(null, visible(HomeStyle.rowGenreNames(listOf(half)), pair))
        } }
        assertEquals(null, visible(HomeStyle.rowGenreNames(listOf("drama")), "Drama"))
        assertEquals("Adventure", visible(HomeStyle.rowGenreNames(listOf("Action")), "Adventure"))
        assertEquals("War", visible(HomeStyle.rowGenreNames(listOf("Action & Adventure")), "War"))
        assertEquals("Drama", visible(emptySet(), "Drama"))
        assertEquals("Thriller", HomeStyle.visibleGenre(HomeStyle.rowGenreNames(listOf("Horror")), listOf("Horror", "Thriller")))
    }

    @Test fun cardFactsUseTheGenresNamedByTheRowAndItsFilter() {
        fun visible(movie: Boolean, source: String, genre: String) =
            HomeStyle.visibleGenre(HomeStyle.rowGenres(movie, source), listOf(genre))
        assertEquals(null, visible(false, "tmdb:10764:trending", "Reality-TV"))
        assertEquals(null, visible(false, "tmdb:10767:trending", "Talk-Show"))
        assertEquals(null, visible(true, "tmdb:a:trending", "Animation"))
        assertEquals(null, visible(true, "tmdb:a:trending~28", "Animation"))
        assertEquals(null, visible(true, "tmdb:a:trending~28", "Action"))
        assertEquals("Adventure", visible(true, "tmdb:a:trending~28", "Adventure"))
        assertEquals(null, visible(false, "tmdb:p0:trending!~35", "Comedy"))
        assertEquals("Comedy", visible(false, "tmdb:p0:trending", "Comedy"))
    }

    @Test fun aPlotIsTheLongestWholeOne() {
        Plots.best("tt-plots", "Short.")
        assertEquals("A much longer plot than that.", Plots.best("tt-plots", "A much longer plot than that."))
        assertEquals("A much longer plot than that.", Plots.best("tt-plots", "Cut short, and longer than every one of the others, but still cut…"))
        assertEquals("A much longer plot than that.", Plots.best("tt-plots", ""))
    }

    @Test fun catalogRowsHaveShortNames() {
        assertEquals("For you", shortRowName("Top Picks for You"))
        assertEquals("Popular", shortRowName("Trending Now"))
        assertEquals("Drama", shortRowName("Drama"))
        assertEquals("Recommended in India", shortRowName("Recommended in India"))
        assertEquals("Comedy Sci-Fi", shortRowName("Comedy Science Fiction"))
        assertEquals("Adventure", shortRowName("Short & Sweet Adventure", listOf("Drama", "Adventure")))
        assertEquals("Top Rated Korean Dramas Of…", shortRowName("Top Rated Korean Dramas Of All Time"))
    }

    @Test fun homeRowsIdentifyMoviesAndShows() {
        assertEquals("Popular Movies", homeSectionTitle("Popular", true))
        assertEquals("Popular Shows", homeSectionTitle("Popular", false))
        assertEquals("Top Movies", homeSectionTitle("Top", true))
        assertEquals("Top Shows", homeSectionTitle("Top", false))
        assertEquals("Top Movie Picks", homeSectionTitle("Top Picks for You", true))
        assertEquals("Top Show Picks", homeSectionTitle("Top Picks for You", false))
        assertEquals("Recommended Movies", homeSectionTitle("Recommended for You", true))
        assertEquals("Recommended Shows", homeSectionTitle("Recommended for You", false))
        assertEquals("Trending Movies", homeSectionTitle("Trending Now", true))
        assertEquals("Trending Shows", homeSectionTitle("Trending Now", false))
        assertEquals("Trending Movies in India", homeSectionTitle("Trending in India", true))
        assertEquals("Popular Movies on Netflix", homeSectionTitle("Popular on Netflix", true))
        assertEquals("Action Movies", homeSectionTitle("Action", true))
        assertEquals("Action Shows", homeSectionTitle("Action", false))
        assertEquals("Popular - Movies", homeSectionTitle("Popular - Movies", true))
    }

    @Test fun hiddenRowsFilterOutCatalogs() {
        val allRows = listOf("Popular Movies", "Trending Shows", "Action Movies")
        val hidden = setOf("Trending Shows")
        val visible = allRows.filterNot { it in hidden }
        assertEquals(listOf("Popular Movies", "Action Movies"), visible)
    }

    @Test fun runtimeReadsInHoursAndMinutes() {
        assertEquals("1h 30m", runtime("90"))
        assertEquals("24m", runtime("24"))
        assertEquals("2h 27m", runtime("147 min"))
        assertEquals("1h 5m", runtime("65 min"))
        assertEquals("45m", runtime("45 min"))
        assertEquals("1h 30m", runtime("1h 30min"))
        assertEquals("2h 35m", runtime("2h35min"))
    }

    @Test fun addonStatusIsNotATitle() {
        assertEquals(true, isAddonMessage("Trakt Authentication Required"))
        assertEquals(false, isAddonMessage("The Authentication"))
    }

    @Test fun cardLoadWindowLimitsLoadedCardsAndUnloadsFarCards() {
        val step = 120
        val width = 960
        val start = cardLoadWindow(0, width, step, 100)
        assertEquals(0, start.loadStart)
        assertEquals(14, start.loadEnd)
        assertEquals(0, start.farLeftEnd)
        assertEquals(20, start.farRightStart)

        val middle = cardLoadWindow(50 * step, width, step, 100)
        assertEquals(46, middle.loadStart)
        assertEquals(64, middle.loadEnd)
        assertEquals(38, middle.farLeftEnd)
        assertEquals(70, middle.farRightStart)

        val end = cardLoadWindow(95 * step, width, step, 100)
        assertEquals(91, end.loadStart)
        assertEquals(100, end.loadEnd)
        assertEquals(83, end.farLeftEnd)
        assertEquals(100, end.farRightStart)

        // The pool runs the newest request first: the first card on the screen is asked for last.
        assertEquals((8 until 14).toList() + (7 downTo 0).toList(), cardLoadOrder(start))
        val order = cardLoadOrder(middle)
        assertEquals(listOf(46, 47, 48, 49, 58), order.take(5))
        assertEquals(50, order.last())
        assertEquals((46 until 64).toSet(), order.toSet())
    }

    @Test fun libraryPostersFitSixAcrossAndTwoRowsWithAPeek() {
        assertEquals(246, libraryPosterWidth(1728, 852, 24, 16, 32))
        assertEquals(130, libraryPosterWidth(880, 620, 20, 12, 24))
    }

    @Test fun eachCatalogRowKeepsItsOwnPlace() {
        assertEquals(0, landingCard(from = 5, nextSelected = 0, nextSize = 20, grid = false))
        assertEquals(3, landingCard(from = 5, nextSelected = 3, nextSize = 20, grid = false))
        assertEquals(5, landingCard(from = 5, nextSelected = 0, nextSize = 6, grid = true))
        assertEquals(1, landingCard(from = 5, nextSelected = 0, nextSize = 2, grid = true))
    }

    @Test fun focusedLetterboxdRailPinsOnlyTheLeadingNoticesThatFit() {
        assertEquals(0, pinnedNoticeHeight(0, 64))
        assertEquals(26, pinnedNoticeHeight(26, 64)) // an empty slot before a notice adds no height
        assertEquals(52, pinnedNoticeHeight(52, 64))
        assertEquals(64, pinnedNoticeHeight(64, 64))
        assertEquals(0, pinnedNoticeHeight(78, 64)) // the top bar can reveal the full stack
        assertEquals(0, pinnedNoticeHeight(500, 64)) // a lower rail snaps into its normal band
    }

    @Test fun catalogsContinueAfterTheFirstTwentyInSmallBatches() {
        assertEquals(4, nextCatalogSection(37, 0))
        assertEquals(8, nextCatalogSection(37, 4))
        assertEquals(37, nextCatalogSection(37, 36))
    }

    @Test fun catalogAnswersAreNotReusedAfterTheirSourceChanges() {
        val first = catalogAnswerKey("Shows", "Popular", null, listOf("addon-a/series/popular"))
        assertEquals(first, catalogAnswerKey("Shows", "Popular", null, listOf("addon-a/series/popular")))
        assertEquals(false, first == catalogAnswerKey("Shows", "Popular", null, listOf("addon-b/series/popular")))
        assertEquals(false, first == catalogAnswerKey("Shows", "Popular", "Drama", listOf("addon-a/series/popular")))
    }

    @Test fun shortEpisodePlaceholdersCannotAdvanceTheSeries() {
        assertEquals(false, plausibleEpisode(30_000L))
        assertEquals(false, plausibleEpisode(119_999L))
        assertEquals(true, plausibleEpisode(120_000L))
    }

    @Test fun unwatchedEpisodeThumbnailsBlurWhenEnabled() {
        val watched = setOf("tt123:1:1", "tt123:1:2")
        val shouldBlur = { enabled: Boolean, videoId: String -> enabled && videoId !in watched }
        assertEquals(true, shouldBlur(true, "tt123:1:3"))
        assertEquals(false, shouldBlur(true, "tt123:1:1"))
        assertEquals(false, shouldBlur(false, "tt123:1:3"))
        assertEquals(false, shouldBlur(false, "tt123:1:1"))
    }

    @Test fun onlyOnOffSettingsSwitchInPlace() {
        fun switches(vararg values: Pair<Any, String>) = isSettingSwitch(values.toList(), "On", "Off")
        assertEquals(true, switches(true to "On", false to "Off"))
        assertEquals(true, switches(false to "Off", true to "On"))
        assertEquals(false, switches(false to "Best Source", true to "Show Sources"))
        assertEquals(false, switches(false to "Clean", true to "As the Add-on Writes It"))
        assertEquals(false, switches(false to "Auto", true to "PCM"))
        assertEquals(false, switches("" to "On", "dv" to "Dolby Vision First", "hdr10" to "HDR10 First", "off" to "Off"))
        assertEquals(false, switches(100 to "Normal", 115 to "Large"))
    }

    @Test fun searchRanksTitleMatchesAndKeepsTiesInAddonOrder() {
        val titles = listOf("Dune Part Two", "Arrival", " DUNE ", "Dune Messiah", "dune")
        assertEquals(listOf(" DUNE ", "dune", "Dune Part Two", "Dune Messiah", "Arrival"),
            rankSearchTitles(titles, "Dune") { it })
        assertEquals(listOf("Amelie", "Amélie Returns", "Arrival"),
            rankSearchTitles(listOf("Arrival", "Amélie Returns", "Amelie"), "Amélie") { it })
    }

    @Test fun searchTreatsTheAsOptionalAndPrefersBetterRatedTies() {
        val titles = listOf("Matrix" to null, "The Matrix" to 8.7, "The Matrix Reloaded" to 7.2)
        assertEquals(listOf("The Matrix", "Matrix", "The Matrix Reloaded"),
            rankSearchTitles(titles, "matrix", rating = { it.second }) { it.first }.map { it.first })
        assertEquals(listOf("The Thing", "Thing"), rankSearchTitles(listOf("Thing", "The Thing"), "the thing") { it })
    }

    @Test fun partialSearchAnswersKeepAddonOrder() {
        val answers = arrayOf<List<String>?>(null, listOf("later"))
        assertEquals(listOf("later"), searchAnswersInAddonOrder(answers))
        answers[0] = listOf("first")
        assertEquals(listOf("first", "later"), searchAnswersInAddonOrder(answers))
    }

    @Test fun episodeDateUsesOnlyValidAvailableDates() {
        assertEquals("25 Sep 2013", episodeDate("2013-09-25T00:00:00.000Z", java.util.Locale.US))
        assertEquals(null, episodeDate("2013-02-30"))
        assertEquals(null, episodeDate(null))
    }

    @Test fun unairedEpisodesAreProtectedAndBadged() {
        val fixedNow = 1793275200000L // 2026-10-29 12:00:00 UTC

        // Null / blank / malformed dates count as aired (never locked out)
        assertEquals(true, isEpisodeAired(null, fixedNow))
        assertEquals(true, isEpisodeAired("", fixedNow))
        assertEquals(true, isEpisodeAired("not-a-date", fixedNow))
        assertEquals(true, isEpisodeAired("2026-02-30", fixedNow))

        // Past dates are aired
        assertEquals(true, isEpisodeAired("2026-10-28", fixedNow))
        assertEquals(true, isEpisodeAired("2026-10-29", fixedNow))
        assertEquals(true, isEpisodeAired("2026-10-29T10:00:00.000Z", fixedNow))

        // Future dates are unaired
        assertEquals(false, isEpisodeAired("2026-11-14", fixedNow))
        assertEquals(false, isEpisodeAired("2026-11-14T00:00:00.000Z", fixedNow))

        // Air date labels
        assertEquals("14 Nov", airDay("2026-11-14", java.util.Locale.US))
        assertEquals("14 Nov", airDay("2026-11-14T00:00:00.000Z", java.util.Locale.US))
        assertEquals(null, airDay(null))
        assertEquals("17 Dec 1989", airDay("1989-12-17", java.util.Locale.US, year = true))

        // Recently aired: within the last 7 days
        assertEquals(true, isRecentlyAired("2026-10-29", fixedNow)) // today
        assertEquals(true, isRecentlyAired("2026-10-25", fixedNow)) // 4 days ago
        assertEquals(true, isRecentlyAired("2026-10-22", fixedNow)) // 7 days ago
        assertEquals(false, isRecentlyAired("2026-10-15", fixedNow)) // 14 days ago
        assertEquals(false, isRecentlyAired("2026-11-14", fixedNow)) // future
    }

    @Test fun repeatedBufferingOffersOneRealQualityStep() {
        assertEquals(1080, lowerSourceHeight(2160))
        assertEquals(720, lowerSourceHeight(1080))
        assertEquals(null, lowerSourceHeight(480))
    }

    @Test fun upNextOpensAtThirtySecondsForShortAndLongEpisodes() {
        for (duration in listOf(120_000L, 10 * 60_000L, 60 * 60_000L)) {
            assertEquals(false, inUpNextWindow(duration, duration - 30_001))
            assertEquals(true, inUpNextWindow(duration, duration - 30_000))
            assertEquals(true, inUpNextWindow(duration, duration - 1))
        }
    }

    @Test fun dismissedUpNextRearmsOnlyWhenARewindLandsBeforeTheMark() {
        val duration = 120_000L
        assertEquals(false, rearmUpNextAfterSeek(duration, 115_000, 90_000))
        assertEquals(true, rearmUpNextAfterSeek(duration, 115_000, 89_999))
        assertEquals(false, rearmUpNextAfterSeek(duration, 80_000, 89_999))
        assertEquals(false, rearmUpNextAfterSeek(duration, 115_000, duration + 1))
        assertEquals(false, rearmUpNextAfterSeek(0L, 115_000, 0))
    }

    @Test fun nextEpisodeCountsAsSeenOnlyOnceTheViewerCanSeeIt() {
        assertEquals(true, keyHidesUpNext(panelShown = true, laidOut = true, onScreen = true, alpha = 0.05f))
        assertEquals(true, keyHidesUpNext(panelShown = true, laidOut = true, onScreen = true, alpha = 1f))
        // Marked shown but not yet drawn: a seek still lets the button come back.
        assertEquals(false, keyHidesUpNext(panelShown = false, laidOut = true, onScreen = true, alpha = 1f))
        assertEquals(false, keyHidesUpNext(panelShown = true, laidOut = true, onScreen = true, alpha = 0f))
        assertEquals(false, keyHidesUpNext(panelShown = true, laidOut = false, onScreen = true, alpha = 1f))
        assertEquals(false, keyHidesUpNext(panelShown = true, laidOut = true, onScreen = false, alpha = 1f))
    }

    @Test fun seekKeysHideNextEpisodeOnlyOnceTheViewerCanSeeIt() {
        // Right at about 55:34.1 in Severance S1 E3, as the button was made: not yet drawn, so the seek goes on and it comes.
        val seen = keyHidesUpNext(panelShown = true, laidOut = false, onScreen = true, alpha = 0f)
        assertEquals(UpNextAfterSeek.COMES_AGAIN, upNextAfterSeek(seen))
        assertEquals(UpNextAfterSeek.COMES_AGAIN, upNextAfterSeek(keyHidesUpNext(panelShown = true, laidOut = true, onScreen = true, alpha = 0f)))
        // On screen, even just starting to fade in: gone for the rest of the episode, as before.
        assertEquals(UpNextAfterSeek.DISMISSED, upNextAfterSeek(keyHidesUpNext(panelShown = true, laidOut = true, onScreen = true, alpha = 0.05f)))
    }

    @Test fun upNextOpensWhenTheCreditsStart() {
        // Severance S1 E3: 56:39 long, credits at 55:33 (A-817).
        val duration = 3_399_000L
        val credits = 3_333_000L
        assertEquals(false, inUpNextWindow(duration, credits - 1, credits))
        assertEquals(true, inUpNextWindow(duration, credits, credits))
        assertEquals(true, inUpNextWindow(duration, duration - 1, credits))
        assertEquals(true, rearmUpNextAfterSeek(duration, credits + 10_000, credits - 1, credits))
        assertEquals(false, rearmUpNextAfterSeek(duration, credits + 20_000, credits + 10_000, credits))
        // Credits too early (over five minutes, or in the first half) or inside the last 30 s: the last 30 s as before.
        assertEquals(duration - 30_000, upNextFrom(duration, duration - 5 * 60_000L - 1))
        assertEquals(duration - 5 * 60_000L, upNextFrom(duration, duration - 5 * 60_000L))
        assertEquals(170_000L, upNextFrom(200_000L, 90_000L))
        assertEquals(duration - 30_000, upNextFrom(duration, duration - 10_000))
        assertEquals(duration - 30_000, upNextFrom(duration, 0L))
    }

    @Test fun anEpisodeCountsWatchedOver70PercentOrAtTheCredits() {
        val duration = 3_399_000L // 56:39
        val credits = duration - 120_000
        assertEquals(true, countsWatched(true, duration, 1_000_000, credits)) // over 70% really watched
        assertEquals(false, countsWatched(false, duration, duration * 9 / 10 - 1, credits)) // short of 90% and the credits
        assertEquals(true, countsWatched(false, duration, duration * 9 / 10, credits)) // 90%: Continue Watching moves on
        assertEquals(true, countsWatched(false, 2_363_000L, 2_183_000L, 0L)) // tv10: E6 left at 36:23 of 39:23, "3m Left"
        assertEquals(true, countsWatched(false, duration, credits, credits)) // Next Episode's point
        assertEquals(true, countsWatched(false, duration, duration, credits)) // ended: the next one starts by itself
        assertEquals(true, countsWatched(false, duration, duration - 30_000, 0L)) // credits unknown: the last 30 s
        assertEquals(false, countsWatched(false, 100_000, 99_000, 0L)) // a short clip never counts
    }

    @Test fun creditsChapterIsFoundByName() {
        val chapters = listOf(MkvChapter(0, "Intro"), MkvChapter(60_000, "Ending of the Story Arc"), MkvChapter(1_300_000, "End Credits"))
        assertEquals(1_300_000L, MkvChapters.findCreditsStart(chapters))
        assertEquals(0L, MkvChapters.findCreditsStart(listOf(MkvChapter(0, "Chapter 1"), MkvChapter(60_000, "Chapter 2"))))
        // The scene after the credits is not where they start; anime's "ED" is.
        val withScene = listOf(MkvChapter(3_150_000, "End Credits"), MkvChapter(3_300_000, "Post-Credits Scene"),
            MkvChapter(3_310_000, "Mid Credits"))
        assertEquals(3_150_000L, MkvChapters.findCreditsStart(withScene))
        assertEquals(1_300_000L, MkvChapters.findCreditsStart(listOf(MkvChapter(90_000, "OP"), MkvChapter(1_300_000, "ED"))))
        assertEquals(0L, MkvChapters.findCreditsStart(listOf(MkvChapter(1_300_000, "Ed's Return"))))
        // "After Credits" scenes are skipped as well.
        val afterScene = listOf(MkvChapter(3_150_000, "End Credits"), MkvChapter(3_300_000, "After Credits Scene"),
            MkvChapter(3_320_000, "After-Credits"))
        assertEquals(3_150_000L, MkvChapters.findCreditsStart(afterScene))
    }

    @Test fun theFilesCreditsChapterWinsOverIntroDb() {
        val duration = 3_399_000L
        val chapters = listOf(MkvChapter(0, "Intro"), MkvChapter(3_333_000, "Credits"))
        assertEquals(3_333_000L, creditsStart(chapters, 3_250_000L, duration))
        assertEquals(3_250_000L, creditsStart(listOf(MkvChapter(0, "Chapter 1")), 3_250_000L, duration))
        assertEquals(0L, creditsStart(emptyList(), 0L, duration))
    }

    @Test fun aCreditsChapterWhereCreditsCannotBeLeavesIntroDbsTime() {
        // "Opening Credits" at 2:00 or "Ending of the Story Arc" at 1:00, with IntroDB at 55:33: IntroDB's time is used.
        val duration = 3_399_000L
        assertEquals(3_333_000L, creditsStart(listOf(MkvChapter(120_000, "Opening Credits")), 3_333_000L, duration))
        assertEquals(3_333_000L, creditsStart(listOf(MkvChapter(60_000, "Ending of the Story Arc")), 3_333_000L, duration))
        assertEquals(0L, creditsStart(listOf(MkvChapter(120_000, "Opening Credits")), 0L, duration)) // no Credits stretch from 2:00
        // Over five minutes before the end, or past the end, is not a credits start either; the duration not yet known neither.
        assertEquals(0L, creditsStart(listOf(MkvChapter(duration - 5 * 60_000L - 1, "Credits")), 0L, duration))
        assertEquals(duration - 5 * 60_000L, creditsStart(listOf(MkvChapter(duration - 5 * 60_000L, "Credits")), 0L, duration))
        assertEquals(0L, creditsStart(listOf(MkvChapter(duration, "Credits")), 0L, duration))
        assertEquals(3_333_000L, creditsStart(listOf(MkvChapter(3_300_000, "Credits")), 3_333_000L, 0L))
    }

    @Test fun nextEpisodeFillsFromWhereItOpensToTheEnd() {
        val duration = 3_399_000L
        val from = 3_333_000L
        assertEquals(0f, upNextFill(duration, from, from))
        assertEquals(0.5f, upNextFill(duration, from + 33_000, from))
        assertEquals(1f, upNextFill(duration, duration, from))
        assertEquals(0f, upNextFill(duration, from - 5_000, from)) // a rewind under it: empty, not negative
        assertEquals(1f, upNextFill(from, from, from)) // no length left
    }

    @Test fun upNextDoesNotOfferAnEpisodeForPlaceholderOrUnknownDurations() {
        assertEquals(false, inUpNextWindow(119_999L, 119_998L))
        assertEquals(false, inUpNextWindow(0L, 0L))
    }

    @Test fun sourceRowsUseFileFactsWithoutShowingAddonDescriptions() {
        val stream = Stream("Torrentio (1080p)", "extra text", "https://example.invalid/video", emptyMap(),
            405_000_000L, "First.Days.1080p.BluRay.HEVC.5.1.mkv", null)
        assertEquals(1080, stream.height)
        assertEquals(R.string.streams_bluray, stream.releaseType)
        assertEquals("5.1", stream.soundFormat)
        assertEquals("405 MB", sourceSize(stream.size))
        assertEquals(480, Stream("480p", "", "https://example.invalid/low", emptyMap(), 175_000_000L, null, null).height)
    }

    @Test fun aSourceRowAlwaysNamesItsReleaseType() { // never a blank slot (lead, rc7)
        fun type(file: String) = Stream("Torrentio", "", "https://example.invalid/v", emptyMap(), 1L, file, null).releaseType
        assertEquals(R.string.streams_bluray, type("Supergirl.2026.2160p.UHD.DV.HEVC.mkv")) // a disc's own tag
        assertEquals(R.string.streams_dvd, type("Supergirl.2004.DVDRip.XviD.avi"))
        assertEquals(R.string.streams_other_release, type("Supergirl.2026.2160p.mkv")) // nothing says where it's from
    }

    @Test fun sourceSelectionKeepsAddonOrderUntilItsShortWaitEnds() {
        val first = Stream("first", "", "https://example.invalid/first", emptyMap(), 0, null, null)
        val later = Stream("later", "", "https://example.invalid/later", emptyMap(), 0, null, null)
        val answers = arrayOf<List<Stream>?>(null, listOf(later))
        assertEquals(emptyList<Stream>(), readyStreams(answers, false))
        assertEquals(listOf(later), readyStreams(answers, true))
        answers[0] = listOf(first)
        assertEquals(listOf(first, later), readyStreams(answers, false))
    }

    @Test fun addonRowsUseShortNamesAndActualResources() {
        assertEquals("Watchly", addonShortName("Watchly | ElfHosted"))
        assertEquals("OpenSubtitles", addonShortName("OpenSubtitles v3"))
        assertEquals("Local Files", addonShortName("Local Files (without catalog support)"))
        assertEquals("Syncribullet", addonShortName("syncribullet"))
        assertEquals("Files on this network", addonRole("Local Files", "org.stremio.local", setOf("stream", "meta")))
        assertEquals("Recommendations · Top Picks on Home", addonRole("Watchly", "com.watchly", setOf("catalog")))
        assertEquals("Subtitles", addonRole("OpenSubtitles", "org.opensubtitles", setOf("subtitles")))
        assertEquals("Streams · Catalogs", addonRole("Example", "org.example", setOf("stream", "catalog")))
        assertEquals("Titles and details", addonRole("Cinemeta", "com.cinemeta", setOf("catalog", "meta")))
    }

    @Test fun liveTypesAreChannelsSportAndEventsOnly() {
        listOf("tv", "TV", "live", "sport", "Sports", "events").forEach { assertEquals(true, isLiveType(it)) }
        listOf("movie", "series", "anime", "channel", "other").forEach { assertEquals(false, isLiveType(it)) }
    }

    @Test fun logoTintTakesTheColourfulPixelsAndSkipsPlainLogos() {
        val red = 0xFFE00000.toInt()
        val clear = 0x00000000
        val white = 0xFFFFFFFF.toInt()
        assertEquals(0xFF780000.toInt(), logoTint(intArrayOf(red, red, clear, white)))
        assertEquals(null, logoTint(intArrayOf(white, white, 0xFF000000.toInt(), clear)))
        assertEquals(null, logoTint(intArrayOf(clear, clear)))
    }

    @Test fun episodeNavigationOrderAndPriorEpisodes() {
        val e0 = Video("s0e1", "Special", 0, 1, null, null, null)
        val e1 = Video("s1e1", "Pilot", 1, 1, null, null, null)
        val e2 = Video("s1e2", "Second", 1, 2, null, null, null)
        val e3 = Video("s2e1", "Season 2 Opener", 2, 1, null, null, null)
        val videos = listOf(e0, e1, e2, e3)

        assertEquals(emptyList<Video>(), Library.priorEpisodes(videos, e1))
        assertEquals(listOf(e1), Library.priorEpisodes(videos, e2))
        assertEquals(listOf(e1, e2), Library.priorEpisodes(videos, e3))
        assertEquals(emptyList<Video>(), Library.priorEpisodes(videos, e0))

        assertEquals(e2, Library.nextEpisode(videos, e1))
        assertEquals(e3, Library.nextEpisode(videos, e2))
        assertEquals(null, Library.nextEpisode(videos, e3))

        assertEquals(e3, Library.nextEpisodeAfterSeason(videos, 1))
        assertEquals(null, Library.nextEpisodeAfterSeason(videos, 2))
    }

    @Test fun subtitleTimingLabelsFormatCorrectly() {
        assertEquals("On time", formatTiming(0L))
        assertEquals("-0.25 s  earlier", formatTiming(-250L))
        assertEquals("-1.00 s  earlier", formatTiming(-1000L))
        assertEquals("+0.25 s  later", formatTiming(250L))
        assertEquals("+0.50 s  later", formatTiming(500L))
        assertEquals("+2.50 s  later", formatTiming(2500L))
    }

    @Test fun smartPinningOrdersOffActivePreferredAndRecents() {
        val tracks = listOf(
            TrackChoice("off", "Off", isOff = true),
            TrackChoice("en", "English", langCode = "en", isSelected = true),
            TrackChoice("es", "Spanish", langCode = "es"),
            TrackChoice("fr", "French", langCode = "fr"),
            TrackChoice("de", "German", langCode = "de"),
            TrackChoice("it", "Italian", langCode = "it")
        )
        val (pinned, more) = partitionPinnedTracks(tracks, preferredLang = "es", recentLangs = listOf("fr", "de"))
        assertEquals(listOf("off", "en", "es", "fr", "de"), pinned.map { it.id })
        assertEquals(listOf("it"), more.map { it.id })
    }

    @Test fun smartPinningDoesNotDuplicateWhenActiveMatchesPreferredOrRecent() {
        val tracks = listOf(
            TrackChoice("off", "Off", isOff = true),
            TrackChoice("en", "English", langCode = "en", isSelected = true),
            TrackChoice("es", "Spanish", langCode = "es")
        )
        val (pinned, more) = partitionPinnedTracks(tracks, preferredLang = "en", recentLangs = listOf("en", "es"))
        assertEquals(listOf("off", "en", "es"), pinned.map { it.id })
        assertEquals(emptyList<String>(), more.map { it.id })
    }

    @Test fun smartPinningForAudioTracksWithoutOff() {
        val tracks = listOf(
            TrackChoice("a1", "English 5.1", langCode = "en", isSelected = true),
            TrackChoice("a2", "Spanish 2.0", langCode = "es"),
            TrackChoice("a3", "French 5.1", langCode = "fr")
        )
        val (pinned, more) = partitionPinnedTracks(tracks, preferredLang = "fr", recentLangs = emptyList())
        assertEquals(listOf("a1", "a3"), pinned.map { it.id })
        assertEquals(listOf("a2"), more.map { it.id })
    }

    @Test fun smartPinningPreservesAllMoreTracksWhenAddonSubtitlesArrive() {
        val initialTracks = listOf(
            TrackChoice("sub:0", "Off", isOff = true),
            TrackChoice("sub:1", "English", "in the file", langCode = "en", isSelected = true)
        )
        val (initialPinned, initialMore) = partitionPinnedTracks(initialTracks, preferredLang = "en", recentLangs = emptyList())
        assertEquals(listOf("sub:0", "sub:1"), initialPinned.map { it.id })
        assertEquals(emptyList<String>(), initialMore.map { it.id })

        val updatedWithAddons = initialTracks + listOf(
            TrackChoice("sub:2", "English", "OpenSubtitles", langCode = "en"),
            TrackChoice("sub:3", "Spanish", "OpenSubtitles", langCode = "es"),
            TrackChoice("sub:4", "French", "OpenSubtitles", langCode = "fr"),
            TrackChoice("sub:5", "German", "OpenSubtitles", langCode = "de")
        )
        val (updatedPinned, updatedMore) = partitionPinnedTracks(updatedWithAddons, preferredLang = "en", recentLangs = emptyList())
        assertEquals(listOf("sub:0", "sub:1", "sub:2"), updatedPinned.map { it.id })
        assertEquals(listOf("sub:3", "sub:4", "sub:5"), updatedMore.map { it.id })
    }

    @Test fun recentLanguagesUpdatesAndCapsToThree() {
        assertEquals(listOf("en"), updateRecentLanguages(emptyList(), "en"))
        assertEquals(listOf("es", "en"), updateRecentLanguages(listOf("en"), "es"))
        assertEquals(listOf("fr", "es", "en"), updateRecentLanguages(listOf("es", "en"), "fr"))
        assertEquals(listOf("de", "fr", "es"), updateRecentLanguages(listOf("fr", "es", "en"), "de"))
        // Existing language moves to front without duplicating
        assertEquals(listOf("es", "de", "fr"), updateRecentLanguages(listOf("de", "fr", "es"), "es"))
        // Undefined language is ignored
        assertEquals(listOf("es", "de", "fr"), updateRecentLanguages(listOf("es", "de", "fr"), "und"))
        assertEquals(listOf("es", "de", "fr"), updateRecentLanguages(listOf("es", "de", "fr"), ""))
    }

    @Test fun chunkGridSplitsTracksIntoColumns() {
        val items = listOf("1", "2", "3", "4", "5", "6", "7")
        val grid = chunkGrid(items, 3)
        assertEquals(3, grid.size)
        assertEquals(listOf("1", "2", "3"), grid[0])
        assertEquals(listOf("4", "5", "6"), grid[1])
        assertEquals(listOf("7"), grid[2])
    }

    @Test fun trailerStreamsAndYoutubeIdsParseFromMetadataAndImdb() {
        assertEquals(0, trailerNodePriority("Trailer", "Clip 1"))
        assertEquals(1, trailerNodePriority("Clip", "Official Trailer"))
        assertEquals(2, trailerNodePriority("Clip", "Behind the Scenes"))

        val ordered = orderTrailerStreams(
            "Official Trailer",
            listOf(
                "480p" to "https://cdn.example/t480.mp4",
                "1080p" to "https://cdn.example/t1080.mp4",
                "AUTO" to "https://cdn.example/master.m3u8",
                "1080p" to "https://cdn.example/t1080.mp4"
            )
        )
        assertEquals(
            listOf("https://cdn.example/t1080.mp4", "https://cdn.example/master.m3u8", "https://cdn.example/t480.mp4"),
            ordered.map { it.url }
        )
        assertEquals(
            listOf("Official Trailer (1080p)", "Official Trailer", "Official Trailer (480p)"),
            ordered.map { it.title }
        )
    }

    @Test fun trailerQualityMenusHaveIndependentChoicesAndDefaultTo1080p() {
        assertEquals(1080, DEFAULT_TRAILER_QUALITY)
        assertEquals(listOf(1080 to "1080p", 1440 to "1440p", 2160 to "4K", 0 to "Auto"), trailerQualityOptions(false, "Auto"))
        assertEquals(listOf(720 to "720p", 1080 to "1080p", 1440 to "1440p", 0 to "Auto"), trailerQualityOptions(true, "Auto"))
    }

    @Test fun previewQualityPreservesSavedValuesAndDefaultsObsoleteSettingsToImdb() {
        for (value in listOf(0, 720, 1080, 1440)) assertEquals(value, savedPreviewQuality(value))
        for (value in listOf(-1, 480, 2160)) assertEquals(1080, savedPreviewQuality(value))
    }

    @Test fun youtubeSkipsFastTapsIncludingOnExplore() {
        for (now in listOf(0L, 250L, 300L, 400L, 499L))
            assertEquals(500L, now + previewLookupDelay(2_000L, now))
        assertEquals(0L, previewLookupDelay(2_000L, 510L))
    }

    @Test fun youtubeHasOneSecondPastDwellAndTimingPreservesItsSign() {
        assertEquals(3_000L, previewCutoff(2_000L))
        assertEquals("Preview path=YouTube deadlineToFirstFrameMs=-50", previewTiming("YouTube", 2_000L, 1_950L))
        for (path in listOf("IMDb", "YouTube-then-IMDb"))
            assertEquals("Preview path=$path deadlineToFirstFrameMs=350", previewTiming(path, 2_000L, 2_350L))
    }

    @Test fun previewLookupTakesOnlyAnOnTimeResultAndCancelsSlowWork() = runBlocking {
        var cancelled = false
        fun cancel() { cancelled = true }
        assertEquals(1440, previewLookup(1600, ::cancel) { 1440 })
        assertNull(previewLookup<Int>(1600, ::cancel) { error("extraction failed") })
        assertNull(previewLookup(0, ::cancel) { 1440 })
        assertFalse(cancelled)
        assertNull(previewLookup(50, ::cancel) { CountDownLatch(1).await(5, TimeUnit.SECONDS) })
        assertTrue(cancelled)
    }

    @Test fun previewCancellationReleasesOnlyItsOwnLookupAndReusesOneWorker() = runBlocking {
        val started = CompletableDeferred<Thread>()
        val release = CountDownLatch(1)
        val attempt = YouTubeTrailer(1440)
        val lookup = async {
            previewLookup(5_000, { attempt.cancelPreview(); release.countDown() }) {
                started.complete(Thread.currentThread())
                try { release.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) {
                    release.await(5, TimeUnit.SECONDS) // A socket which ignores the interrupt.
                }
            }
        }
        val worker = withTimeout(2_000) { started.await() }
        assertEquals("PreviewLookup", worker.name)
        lookup.cancel()
        withTimeout(2_000) { lookup.join() }
        assertTrue(attempt.previewCancelled)
        assertEquals(0L, release.count)
        assertFalse(YouTubeTrailer(1440).previewCancelled)
        assertTrue(worker === previewLookup(2_000, {}) { Thread.currentThread() })
    }

    @Test fun titleTrailerQualityKeepsTheDefaultAndFallsBackWithoutChangingTheCachedList() {
        val streams = orderTrailerStreams("Trailer", listOf("SD", "720p", "other", "480p", "1080p")
            .map { it to "https://cdn.example/$it.mp4" } + ("AUTO" to "https://cdn.example/master.m3u8"))
        assertTrue(titleTrailerStreams(streams, DEFAULT_TRAILER_QUALITY) === streams)
        val auto = titleTrailerStreams(streams, 0)
        assertEquals(listOf("AUTO", "1080p", "720p", "480p", "SD", "other"), auto.map { it.description })
        assertEquals(listOf("1080p", "AUTO", "720p", "480p", "SD", "other"), streams.map { it.description })
        assertEquals(1920, trailerMinWidth(auto.first(), preview = false))
        assertEquals(0, trailerMinWidth(auto[1], preview = false))
        val fixed = streams.filterNot { it.description == "AUTO" }
        assertEquals(fixed, titleTrailerStreams(fixed, 0))
        assertEquals("720p", titleTrailerStreams(fixed.drop(1), 1080).first().description)
    }

    @Test fun previewQualitySelectsHlsOnlyForAutoAndLeavesTitleTrailerOrderAlone() {
        val hls = "https://cdn.example/master.m3u8?Expires=123"
        val streams = orderTrailerStreams("Trailer", listOf("1080p" to "https://youtube.com/watch.mp4",
            "AUTO" to "https://youtu.be/clip.m3u8", "AUTO" to hls, "480p" to "https://cdn.example/480.m3u8") +
            listOf("1080p", "720p", "480p", "SD", "240p").map { it to "https://cdn.example/$it.mp4" })
        fun pick(quality: Int, vararg missing: String) =
            imdbPreviewStream(streams.filterNot { it.description in missing }, quality)
        assertEquals(hls, pick(0)?.url)
        assertEquals(1280, trailerMinWidth(pick(0), preview = true))
        assertEquals(0, trailerMinWidth(pick(0, "AUTO"), preview = true))
        assertEquals(0, trailerMinWidth(null, preview = true))
        assertEquals("https://cdn.example/1080p.mp4", pick(DEFAULT_TRAILER_QUALITY)?.url)
        assertEquals(pick(1080), pick(1440))
        assertEquals("720p", pick(1440, "1080p")?.description)
        assertEquals("1080p", pick(0, "AUTO")?.description)
        assertEquals("720p", pick(1080, "1080p")?.description)
        assertEquals("720p", pick(720)?.description)
        assertEquals("1080p", pick(720, "720p")?.description)
        assertEquals("https://cdn.example/480p.mp4", pick(1080, "1080p", "720p")?.url)
        assertEquals("SD", pick(720, "1080p", "720p", "480p")?.description)
        assertEquals("240p", pick(720, "1080p", "720p", "480p", "SD")?.description)
        assertNull(pick(1080, "1080p", "720p", "480p", "SD", "240p"))
        assertEquals("1080p", titleTrailerStreams(streams, 1080).first().description)
    }

    @Test fun imdbHlsWithoutDisplayNameShowsLocalizedAuto() {
        val streams = parseImdbTrailerStreams(org.json.JSONObject("""
            {"data":{"title":{"primaryVideos":{"edges":[{"node":{"playbackURLs":[
                {"videoMimeType":"application/x-mpegURL","url":"https://cdn.example/master.m3u8"},
                {"videoMimeType":"application/vnd.apple.mpegurl","url":"https://cdn.example/playlist"},
                {"videoMimeType":"video/mp4","url":"https://cdn.example/clip.mp4"}
            ]}}]}}}}
        """))
        assertEquals(listOf("ऑटो", "ऑटो", ""), streams.map { trailerResolution(null, it, "ऑटो") })
    }

    @Test fun croppedImdbMp4sUseTheirEncodedRungAndAutoCanFallBackOnce() {
        val streams = parseImdbTrailerStreams(org.json.JSONObject("""
            {"data":{"title":{"primaryVideos":{"edges":[{"node":{"playbackURLs":[
                {"displayName":{"value":"AUTO"},"url":"https://cdn.example/master.m3u8"},
                {"displayName":{"value":"480p"},"url":"https://cdn.example/vi1_720p.mp4"},
                {"displayName":{"value":"720p"},"url":"https://cdn.example/vi1_1080p.mp4?Expires=123"},
                {"displayName":{"value":"240p"},"url":"https://cdn.example/vi1_480p.mp4"}
            ]}}]}}}}
        """))
        assertEquals(listOf("1080p", "AUTO", "720p", "480p"), streams.map { it.description })
        assertEquals(listOf("1080p", "ऑटो", "720p", "480p"), streams.map { trailerResolution(null, it, "ऑटो") })
        assertEquals(streams.first(), titleTrailerStreams(streams, 1080).first())
        assertEquals("https://cdn.example/vi1_720p.mp4", imdbPreviewStream(streams, 720)?.url)
        val auto = imdbPreviewStream(streams, 0)
        val fallback = imdbPreviewFallback(auto, streams)
        assertEquals("https://cdn.example/vi1_1080p.mp4?Expires=123", fallback?.url)
        assertEquals("720p", imdbPreviewFallback(auto, streams.drop(1))?.description)
        assertNull(imdbPreviewFallback(fallback, streams))
        assertNull(imdbPreviewFallback(auto, listOfNotNull(auto)))
        assertNull(imdbPreviewFallback(null, streams))
    }

    @Test fun homePreviewChecksMp4PathsAndSkipsYoutube() {
        val sd = "https://cdn.example/sd.mp4"
        val small = "https://cdn.example/480.MP4?Expires=123"
        val hd = "https://cdn.example/720.mp4"
        val streams = orderTrailerStreams("Trailer", listOf("SD" to sd,
            "720p" to "https://cdn.example/master.m3u8", "480p" to small, "720p" to hd))
        assertEquals(hd, imdbPreviewStream(streams, 720)?.url)
        val withoutHd = streams.filter { it.url != hd }
        assertEquals(small, imdbPreviewStream(withoutHd, 720)?.url)
        assertEquals(sd, imdbPreviewStream(withoutHd.filter { it.url != small }, 720)?.url)
        assertNull(imdbPreviewStream(withoutHd.filter { it.url != small && it.url != sd }, 720))

        fun addon(vararg urls: String) = orderTrailerStreams("Trailer", urls.map { "" to it })
        val indirect = arrayOf("https://m.youtube.com/watch?v=abc", "https://youtu.be/abc",
            "https://YouTube-NoCookie.com./embed/abc", "https://r1.googlevideo.com/videoplayback",
            "magnet:?xt=urn:btih:abc", "file:///sdcard/movie.mp4", "//cdn.example/relative.mp4")
        assertNull(addonPreviewUrl(addon(*indirect)))
        assertEquals(sd, addonPreviewUrl(addon(*indirect, sd)))
        val blocked = addon("https://m.youtube.com/watch?v=1", "https://youtu.be/clip", "https://www.youtube-nocookie.com/embed/id",
            "https://r1.googlevideo.com/videoplayback", "file:///video.mp4", "youtube://id", "broken")
        assertNull(addonPreviewUrl(blocked))
        val direct = "https://cdn.example/trailer?id=1"
        assertEquals(direct, addonPreviewUrl(blocked + addon(direct)))
    }

    @Test fun homeTrailerAudioAllowsOnlyKnownMonoOrStereoAacAndPcm() {
        for (mime in listOf(MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_RAW)) {
            for (channels in listOf(-1, 0, 1, 2, 3, 6, 8)) {
                assertEquals(channels in 1..2, previewAudioAllowed(mime, channels))
            }
        }
        for (mime in listOf(null, MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3, MimeTypes.AUDIO_E_AC3_JOC,
                MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD, MimeTypes.AUDIO_MPEG)) {
            assertEquals(false, previewAudioAllowed(mime, 2))
        }
    }

    @Test fun homeTrailerSkipsIntroOnlyForLongOrUnknownDurations() {
        assertEquals(6_000L, previewStartMs(androidx.media3.common.C.TIME_UNSET))
        for (duration in listOf(0L, 4_000L, 59_999L, 60_000L)) assertEquals(0L, previewStartMs(duration))
        assertEquals(6_000L, previewStartMs(60_001L))
    }

    @Test fun trailerTextureCenterCropsWithoutStretching() {
        assertEquals(1f to 1f, previewCrop(640, 360, 1f, 960, 540))
        val narrow = previewCrop(640, 480, 1f, 960, 540)!!
        assertEquals(1f, narrow.first, 0.0001f)
        assertEquals(4f / 3f, narrow.second, 0.0001f)
        val scope = previewCrop(800, 400, 1.2f, 960, 540)!!
        assertEquals(1.35f, scope.first, 0.0001f)
        assertEquals(1f, scope.second, 0.0001f)
        assertNull(previewCrop(0, 0, 1f, 960, 540))
    }

    /** A [w] x [h] grey frame with [top]/[bottom] black rows and [left]/[right] black columns. */
    private fun frame(w: Int, h: Int, top: Int = 0, bottom: Int = 0, left: Int = 0, right: Int = 0, grey: Int = 0xFF808080.toInt()) =
        IntArray(w * h) { i -> val x = i % w; val y = i / w
            if (y < top || y >= h - bottom || x < left || x >= w - right) 0xFF000000.toInt() else grey }

    @Test fun aTrailersBlackLeadInKeepsTheArt() {
        assertTrue(frameDark(frame(256, 144, grey = 0xFF000000.toInt()))) // the black lead-in
        assertTrue(frameDark(frame(256, 144, top = 64, bottom = 64))) // a thin lit band, a title card on black
        assertFalse(frameDark(frame(256, 144))) // picture
        assertFalse(frameDark(frame(256, 144, top = 18, bottom = 18))) // a scope film with its bars is picture
    }

    @Test fun trailerBarsAreFoundOnPlainFrames() {
        assertEquals(0f to 0f, blackBars(frame(256, 144), 256, 144))
        // The Boys: a 2.39:1 film in 16:9, 18 rows each of 144 (12.5%), one line over for the blended edge.
        assertEquals(19f / 144 to 0f, blackBars(frame(256, 144, top = 18, bottom = 18), 256, 144))
        // Reacher: 5% each; a line apart still matches, and takes the smaller.
        assertEquals(8f / 144, blackBars(frame(256, 144, top = 7, bottom = 8), 256, 144)!!.first, 0.0001f)
        assertEquals(0f, blackBars(frame(256, 144, top = 30), 256, 144)!!.first, 0.0001f) // one dark edge alone: no bars
        // Two dark edges that don't match: a dark scene (dark sky, dark ground; Detective Conan's 5% and 14% sides).
        assertNull(blackBars(frame(256, 144, top = 8, bottom = 20), 256, 144))
        assertNull(blackBars(frame(256, 144, left = 13, right = 35), 256, 144))
        // A 640x480 trailer of a scope film, stretched to the copy: 22% of the file each, found as they are.
        assertEquals(33f / 144, blackBars(frame(256, 144, top = 32, bottom = 32), 256, 144)!!.first, 0.0001f)
        // Pillarbox sides.
        assertEquals(17f / 256, blackBars(frame(256, 144, left = 16, right = 16), 256, 144)!!.second, 0.0001f)
        // A few bright pixels (2%) in a black line still count as black; more do not.
        val speck = frame(256, 144, top = 10, bottom = 10).also { for (x in 26 until 29) it[x] = 0xFFFFFFFF.toInt() }
        assertEquals(11f / 144, blackBars(speck, 256, 144)!!.first, 0.0001f)
        // Mostly black (a fade, a title card, a frame not drawn yet) or a dark scene's wide edges: can't tell.
        assertNull(blackBars(IntArray(256 * 144) { 0xFF000000.toInt() }, 256, 144))
        assertNull(blackBars(frame(256, 144, top = 60, bottom = 60), 256, 144))
        assertNull(blackBars(frame(256, 144, grey = 0xFF101010.toInt()), 256, 144))
    }

    @Test fun scopeBarsWithCornerTextOrSilhouettes() {
        val caption = frame(256, 144, top = 18, bottom = 18)
        for (y in 3..15) for (x in 196..235) caption[y * 256 + x] = -1
        val scope = 19f / 144 to 0f
        assertEquals(scope, blackBars(caption, 256, 144))
        for (bottom in listOf(23, 29, 33))
            assertEquals(scope, blackBars(frame(256, 144, top = 18, bottom = bottom), 256, 144))
        assertEquals(scope, blackBars(frame(256, 144, top = 29, bottom = 18), 256, 144))
        val dark = frame(256, 144, top = 18, bottom = 29)
        for (x in 25..145) dark[18 * 256 + x] = 0
        assertNull(blackBars(dark, 256, 144))
        assertNull(blackBars(frame(256, 144, top = 18, bottom = 49), 256, 144))
    }

    @Test fun barZoomHidesTheBarsUpToItsCap() {
        assertEquals(1f, barZoom(1f to 1f, 0f to 0f)!!, 0.0001f)
        assertEquals(1f, barZoom(1f to 1f, 0.005f to 0f)!!, 0.0001f) // under 1%: left alone
        assertEquals(1f / 0.9f, barZoom(1f to 1f, 0.05f to 0.02f)!!, 0.0001f)
        // A 4:3 file already cropped 1.33x top and bottom hides 12.5% bars itself.
        assertEquals(1f, barZoom(1f to 4f / 3f, 0.125f to 0f)!!, 0.0001f)
        assertEquals(1.5f, barZoom(1f to 1f, 0.178f to 0f)!!, 0.0001f) // 2.76:1 reaches the cap
        assertEquals(0.75f / 0.558f, barZoom(1f to 4f / 3f, 0.221f to 0f)!!, 0.0001f)
        assertEquals(1f / 0.96f, barZoom(1.34f to 1f, 0.02f to 0f)!!, 0.0001f)
        // Bars on all four sides (windowboxed), still at most 1.5x.
        assertEquals(1.5f, barZoom(1f to 1f, 0.17f to 0.17f)!!, 0.0001f)
        // More than 19% on the card is a dark scene: can't tell.
        assertNull(barZoom(1f to 1f, 0.2f to 0f))
        assertNull(barZoom(1f to 1f, 41f / 144 to 0f))
    }

    @Test fun previewZoomUsesOnlyBarsInTheSampleAfterCentreCrop() {
        fun zoom(w: Int, h: Int, rows: Int = 0, columns: Int = 0): Float? {
            val bars = blackBars(frame(256, 144, rows, rows, columns, columns), 256, 144) ?: return null
            return barZoom(previewCrop(w, h, 1f, 960, 540)!!, bars)
        }
        // 16:9 samples include one extra line per edge for blending.
        assertEquals(144f / 106, zoom(1920, 1080, 18)!!, 0.0001f) // 2.39:1
        assertEquals(144f / 106, zoom(2560, 1440, 18)!!, 0.0001f) // same bars at 1440p
        assertEquals(144f / 124, zoom(1920, 1080, 9)!!, 0.0001f) // 2:1
        assertEquals(144f / 136, zoom(1920, 1080, 3)!!, 0.0001f) // 1.85:1
        assertEquals(256f / 190, zoom(1920, 1080, columns = 32)!!, 0.0001f) // 4:3 pillarbox
        assertEquals(1f, zoom(1920, 1036)!!, 0.0001f) // already cropped by IMDb
        assertEquals(144f / 110, zoom(1920, 1036, 16)!!, 0.0001f) // still has burned-in bars
        assertNull(zoom(1920, 1080, 28)) // dark scene, over 19% per edge
    }

    @Test fun theTrailerLookupsAnswerAlsoGivesTheAgeRating() {
        val answer = org.json.JSONObject("""{"data":{"title":{"certificate":{"rating":"TV-MA"},"primaryVideos":{"edges":[]}}}}""")
        assertEquals("TV-MA", parseImdbCertificate(answer))
        assertEquals(emptyList<Stream>(), parseImdbTrailerStreams(answer))
        assertNull(parseImdbCertificate(org.json.JSONObject("""{"data":{"title":{"certificate":null}}}""")))
    }

    @Test fun homeTrailerCacheDistinguishesMissesFromKnownEmptyResults() {
        assertNull(cachedImdbTrailerStreams("tt-absent-from-test-cache"))
        assertEquals(emptyList<Stream>(), cachedImdbTrailerStreams("addon:123"))
        assertEquals(emptyList<Stream>(), CachedTrailers(100L, emptyList()).fresh(101L))
    }

    @Test fun cachedTrailerLinksExpireAtTwelveHours() {
        val streams = orderTrailerStreams("Trailer", listOf("SD" to "https://cdn.example/trailer.mp4"))
        val cached = CachedTrailers(500L, streams)
        val expiry = 500L + 12 * 60 * 60 * 1_000L
        assertEquals(streams, cached.fresh(expiry - 1))
        assertNull(cached.fresh(expiry))
    }

    @Test fun contentRatingParsesFromImdbAndMeta() {
        assertEquals("TV-MA", parseImdbCertificate(org.json.JSONObject("""{"data":{"title":{"certificate":{"rating":"TV-MA"}}}}""")))
        assertEquals(null, parseImdbCertificate(org.json.JSONObject("""{"data":{"title":{"certificate":null}}}""")))
        assertEquals("PG-13", Meta(org.json.JSONObject("""{"id":"tt1","certification":"PG-13"}""")).certification)
        assertEquals("R", Meta(org.json.JSONObject("""{"id":"tt1","contentRating":"R"}""")).certification)
        assertEquals(null, Meta(org.json.JSONObject("""{"id":"tt1"}""")).certification)
    }

    @Test fun playerBadgesHaveNoLanguageAndNoDebrid() {
        val dvAtmosRd = Stream(
            "[RD+] Torrentio (2160p)",
            "Dune.Part.Two.2024.2160p.WEB-DL.DV.HDR.DDP5.1.Atmos.H265.mkv",
            "https://example.invalid/dune.mkv",
            emptyMap(),
            18_000_000_000L,
            "Dune.Part.Two.2024.2160p.WEB-DL.DV.HDR.DDP5.1.Atmos.H265.mkv",
            null,
        )
        assertEquals(
            listOf(
                PlayerBadge(BadgeBrand.NONE, "4K", accent = true),
                PlayerBadge(BadgeBrand.DOLBY, "VISION", accent = true),
                PlayerBadge(BadgeBrand.DOLBY, "ATMOS", accent = true),
                PlayerBadge(BadgeBrand.NONE, "5.1"),
            ),
            playerBadges(dvAtmosRd),
        )

        val dtsRemuxTb = Stream(
            "[TB⚡] Comet 1080p",
            "The.Raid.2011.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1.mkv",
            "https://example.invalid/raid.mkv",
            emptyMap(),
            24_000_000_000L,
            "The.Raid.2011.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1.mkv",
            null,
        )
        assertEquals(
            listOf(
                PlayerBadge(BadgeBrand.NONE, "1080p"),
                PlayerBadge(BadgeBrand.DTS, "HD"),
                PlayerBadge(BadgeBrand.NONE, "5.1"),
                PlayerBadge(BadgeBrand.NONE, "BLU-RAY"),
            ),
            playerBadges(dtsRemuxTb, audioChannels = 6),
        )
    }

    @Test fun playerHdrBadgeRequiresASeparateHdrTagOnAnHdrip() {
        fun badges(filename: String) = playerBadges(Stream("", "", "https://example.invalid/film.mkv",
            emptyMap(), 0L, filename, null)).map { it.label }
        assertEquals(listOf("1080p"), badges("Film.1080p.HDRip.mkv"))
        assertEquals(listOf("1080p", "HDR"), badges("Film.1080p.HDRip.HDR10.mkv"))
    }

    @Test fun playerBadgesReadWidescreenAndPlayingTrack() {
        fun res(w: Int, h: Int) = playerBadges(null, videoHeight = h, videoWidth = w).first().label
        assertEquals("4K", res(3840, 1608))
        assertEquals("4K", res(3836, 1600))
        assertEquals("1080p", res(1920, 800))
        assertEquals("1080p", res(1916, 1036))
        assertEquals("720p", res(1280, 536))
        assertEquals("1440p", res(2560, 1440))

        val atmos = Stream("Torrentio 2160p", "Film.2160p.WEB-DL.DDP5.1.Atmos.mkv", "https://example.invalid/a.mkv",
            emptyMap(), 0L, "Film.2160p.WEB-DL.DDP5.1.Atmos.mkv", null)
        fun audio(s: Stream, mime: String?) = playerBadges(s, audioMime = mime).map { it.brand to it.label }
        assertTrue(BadgeBrand.DOLBY to "ATMOS" in audio(atmos, MimeTypes.AUDIO_E_AC3))
        assertTrue(audio(atmos, MimeTypes.AUDIO_AAC).none { it.first == BadgeBrand.DOLBY && it.second != "VISION" })

        val dtsX = Stream("Comet 2160p", "Film.2160p.BluRay.REMUX.DTS:X.7.1.mkv", "https://example.invalid/x.mkv",
            emptyMap(), 0L, "Film.2160p.BluRay.REMUX.DTS:X.7.1.mkv", null)
        assertTrue(BadgeBrand.DTS to "X" in audio(dtsX, MimeTypes.AUDIO_DTS_HD))
    }

    /** Channels show whenever they are known, Atmos and DTS:X included. */
    @Test fun playerBadgesShowChannelsWithAtmosAndDtsX() {
        val atmos = Stream("Torrentio 2160p", "Film.2160p.WEB-DL.DDP5.1.Atmos.mkv", "https://example.invalid/a.mkv",
            emptyMap(), 0L, "Film.2160p.WEB-DL.DDP5.1.Atmos.mkv", null)
        val seven = playerBadges(atmos, audioMime = MimeTypes.AUDIO_E_AC3_JOC, audioChannels = 8)
        assertTrue(PlayerBadge(BadgeBrand.DOLBY, "ATMOS", accent = true) in seven)
        assertEquals("7.1", seven.last().label)
        val dtsX = Stream("Comet 2160p", "Film.2160p.BluRay.REMUX.DTS:X.7.1.mkv", "https://example.invalid/x.mkv",
            emptyMap(), 0L, "Film.2160p.BluRay.REMUX.DTS:X.7.1.mkv", null)
        assertEquals(listOf("4K", "X", "7.1", "BLU-RAY"), playerBadges(dtsX, audioMime = MimeTypes.AUDIO_DTS_HD, audioChannels = 8).map { it.label })
    }

    @Test fun playerBadgesEmptyWhenNoStreamOrTracks() {
        assertEquals(emptyList<PlayerBadge>(), playerBadges(null))
    }

    @Test fun subtitleColorResolvesCorrectly() {
        assertEquals(0xFFFFFFFF.toInt(), subtitleColorValue("white"))
        assertEquals(0xFFBFBFBF.toInt(), subtitleColorValue("gray"))
        assertEquals(0xFFFFE600.toInt(), subtitleColorValue("yellow"))
        assertEquals(0xFF00FFFF.toInt(), subtitleColorValue("cyan"))
        assertEquals(0xFFFFF5C0.toInt(), subtitleColorValue("cream"))
        assertEquals(0xFFFFF5C0.toInt(), subtitleColorValue("warm_white")) // dropped: a saved Warm White is Cream
        assertEquals(0xFFFFF5C0.toInt(), subtitleColorValue("warm white"))
        assertEquals(0xFFFFFFFF.toInt(), subtitleColorValue("unknown"))
        assertEquals(0xFFFFFFFF.toInt(), subtitleColorValue(""))
    }

    @Test fun initialRowCardsExceedsScreenViewportToPreventSnap() {
        assertEquals(14, initialRowCards(wide = false))
        assertEquals(9, initialRowCards(wide = true))
    }

    @Test fun wideRowPacesRepeatKeyScrollsToMatchPosterVelocity() {
        assertEquals(false, shouldSkipRepeat(held = false, wide = true, repeatCount = 1))
        assertEquals(false, shouldSkipRepeat(held = true, wide = false, repeatCount = 1))
        assertEquals(true, shouldSkipRepeat(held = true, wide = true, repeatCount = 1))
        assertEquals(false, shouldSkipRepeat(held = true, wide = true, repeatCount = 2))
        assertEquals(true, shouldSkipRepeat(held = true, wide = true, repeatCount = 3))
        assertEquals(100L, rowGlideDuration(held = true, wide = true, repeatDelay = 50L))
        assertEquals(50L, rowGlideDuration(held = true, wide = false, repeatDelay = 50L))
        assertEquals(200L, rowGlideDuration(held = false, wide = true, repeatDelay = 50L))
    }

    @Test fun backdropArtPostponesCrossfadeWhileHoldingRemote() {
        assertEquals(0L, artDelay(held = false, cached = true, ready = false))
        assertEquals(120L, artDelay(held = false, cached = false, ready = false))
        assertEquals(280L, artDelay(held = true, cached = true, ready = false))
        assertEquals(280L, artDelay(held = true, cached = false, ready = false))
        assertEquals(0L, artDelay(held = true, cached = true, ready = true))
    }

    /** Motion comes from Screen.kt's tokens (FOCUS_MS, ENTER_MS, …): no screen picks its own duration. */
    @Test fun screensUseMotionTokens() {
        val code = java.io.File("src/main/java/dev/alder").takeIf { it.exists() } ?: java.io.File("app/src/main/java/dev/alder")
        val literal = Regex("""setDuration\(\s*\d""")
        val offenders = code.listFiles()!!.filter { it.name.endsWith("Activity.kt") }
            .flatMap { f -> f.readLines().mapIndexedNotNull { i, line -> if (literal.containsMatchIn(line)) "${f.name}:${i + 1}" else null } }
        org.junit.Assert.assertTrue("Use a motion token: $offenders", offenders.isEmpty())
    }

    @Test fun leftShadeFollowsHowVividTheLeftIs() {
        val red = 0xFFE0103A.toInt() // Her's saturated red: low luma, but bright to the eye
        assertEquals(1f, leftShadeStrength(intArrayOf(red, 0xFF000000.toInt()), 2), 0.001f)
        assertEquals(0f, leftShadeStrength(intArrayOf(0xFF202020.toInt(), 0xFFFFFFFF.toInt()), 2), 0.001f)
        assertEquals(0xEB0E0C0A.toInt(), leftShadeColors(0f)[0])
        assertEquals(0xF00E0C0A.toInt(), leftShadeColors(1f)[0])
    }

    @Test fun busyArtGetsTheFullShadeButDarkArtStaysAsToday() {
        val w = 0xFF000000.toInt()
        fun grey(v: Int) = w or (v shl 16) or (v shl 8) or v
        // Left half (two columns) a checkerboard; the right half doesn't count.
        fun art(a: Int, b: Int) = intArrayOf(grey(a), grey(b), w, w, grey(b), grey(a), w, w)
        assertEquals(1f, leftShadeStrength(art(200, 40), 4), 0.001f) // mid and busy: lettering, faces
        assertEquals(0f, leftShadeStrength(art(100, 0), 4), 0.001f) // dark and busy: as today
        assertEquals((96 / 255f - 0.25f) / 0.45f, leftShadeStrength(art(96, 96), 4), 0.001f) // flat: brightness only
        // Just over the dark line, busy art eases in (no jump from none to full): mean 0.26, busy, about a tenth.
        assertEquals(true, leftShadeStrength(art(113, 20), 4) < 0.2f)
    }

    @Test fun aWatchlistKnowsATitleByIdOrByNameAndYear() {
        val saved = WatchTitle("tt0816692", "movie", "Interstellar", null, null, year = "2014")
        assertEquals(true, WatchTitle("tmdb:157336", "movie", "interstellar", null, null, year = "2014").matches(saved))
        assertEquals(false, WatchTitle("tmdb:157336", "movie", "Interstellar", null, null, year = "1980").matches(saved))
        assertEquals(false, WatchTitle("tmdb:157336", "movie", "Interstellar", null, null).matches(saved)) // no year: id only
        assertEquals(false, WatchTitle("tt0816692", "series", "Interstellar", null, null, year = "2014").matches(saved))
        assertEquals(false, WatchTitle("tt9999999", "movie", "Interstellar", null, null, year = "2014").matches(saved)) // two IMDb ids
    }

    @Test fun onlyADarkLogoIsDark() {
        assertEquals(true, dimInk(intArrayOf(0xFF101010.toInt(), 0x00FFFFFF))) // black ink; the clear pixel doesn't count
        assertEquals(false, dimInk(intArrayOf(0xFFE0103A.toInt()))) // a vivid red logo reads
        assertEquals(true, dimInk(intArrayOf(0xFF8C0F0F.toInt()))) // Severance's dark red doesn't
        assertEquals(false, dimInk(intArrayOf(0x00000000))) // no ink: nothing to judge
    }
}
