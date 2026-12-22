package dev.alder

import org.junit.Assert.*
import org.junit.Test

class RecapTextTest {
    private val minute = 60_000L
    private fun cues(text: String, duration: Long = 100 * minute) = RecapText.cues(text, SubtitleFiles.mimeOf(text), duration)

    private val srt = """
        1
        00:00:01,000 --> 00:00:03,500
        <i>Where were you</i>
        on Tuesday?

        2
        00:09:58,000 --> 00:10:00,000
        {\an8}At the harbour.

        3
        00:09:59,000 --> 00:10:00,001
        This one ends past the cut.

        4
        01:20:00,000 --> 01:20:02,000
        The ending.
    """.trimIndent()

    @Test fun srtKeepsOnlyCuesThatEndByTheCutWithoutTimesNumbersOrTags() {
        val parsed = cues(srt)!!
        assertEquals(4, parsed.size)
        assertEquals(1000L, parsed[0].start)
        assertEquals(3500L, parsed[0].end)
        assertEquals("Where were you\non Tuesday?\nAt the harbour.", RecapText.upTo(parsed, 10 * minute))
        assertNull("nothing ends before the first cue", RecapText.upTo(parsed, 3000))
    }

    @Test fun webVttWithShortTimesSettingsNotesVoicesAndEntities() {
        val vtt = """
            WEBVTT

            NOTE made by hand

            00:01.000 --> 00:02.500 align:start position:10%
            <v Jo>Fish <c.yellow>&amp;</c> chips.</v>

            1:00:00.000 --> 1:00:01.000
            Much later.
        """.trimIndent()
        val parsed = cues(vtt)!!
        assertEquals(listOf(1000L to 2500L, 3_600_000L to 3_601_000L), parsed.map { it.start to it.end })
        assertEquals("Fish & chips.", RecapText.upTo(parsed, 5 * minute))
    }

    @Test fun assReadsItsFormatLineOverrideTagsAndLineBreaks() {
        val ass = """
            [Script Info]
            Title: x

            [V4+ Styles]
            Format: Name, Fontname
            Style: Default,Arial

            [Events]
            Format: Layer, Start, End, Style, Actor, MarginL, MarginR, MarginV, Effect, Text
            Comment: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,not shown
            Dialogue: 0,0:00:01.50,0:00:02.25,Default,Jo,0,0,0,,{\i1}Well,{\i0} then,\Nlet's go.
            Dialogue: 0,0:20:00.00,0:20:01.00,Default,,0,0,0,,Later.
        """.trimIndent()
        val parsed = cues(ass)!!
        assertEquals(listOf(1500L to 2250L, 1_200_000L to 1_201_000L), parsed.map { it.start to it.end })
        assertEquals("Well, then,\nlet's go.", RecapText.upTo(parsed, 10 * minute))
    }

    @Test fun aFileThatRunsPastTheFilmByMoreThanTwoPercentIsNotUsed() {
        val last = { end: String -> "1\n00:00:01,000 --> 00:00:02,000\nHi.\n\n2\n01:40:00,000 --> $end\nBye.\n" }
        assertNotNull(cues(last("01:41:59,000"))) // 100 min + 1.9 min
        assertNull(cues(last("01:42:01,000")))
        assertNull("no cues at all", cues("just some words"))
    }

    @Test fun exactlyTwoPercentPastTheFilmIsStillUsed() {
        val last = { end: String -> "1\n01:40:00,000 --> $end\nBye.\n" }
        assertNotNull(cues(last("01:42:00,000")))
        assertNull(cues(last("01:42:00,001")))
    }

    @Test fun aTextOfExactlyTheCapStaysWholeAndOneByteMoreLosesItsFirstLine() {
        // Two lines and the break between them: MAX_BYTES, then one over.
        fun two(second: Int) = listOf(RecapText.Cue(0, 1, "a".repeat(RecapText.MAX_BYTES / 2)), RecapText.Cue(2, 3, "b".repeat(second)))
        val fits = RecapText.MAX_BYTES - RecapText.MAX_BYTES / 2 - 1
        assertEquals(RecapText.MAX_BYTES, RecapText.upTo(two(fits), minute)!!.length)
        assertEquals("b".repeat(fits + 1), RecapText.upTo(two(fits + 1), minute))
    }

    @Test fun subtitleMakerLinesAndRepeatsGo() {
        val lines = listOf("Subtitles by SomeoneGroup", "www.example.invalid", "Synced and corrected by abc", "Follow @someone",
            "Advertise your product or brand here", "Downloaded from a site", "OpenSubtitles", "Get the boat.", "Get the boat.", "Now.")
        val text = lines.mapIndexed { i, l -> "${i + 1}\n00:00:0$i,000 --> 00:00:0$i,500\n$l\n" }.joinToString("\n")
        assertEquals("Get the boat.\nNow.", RecapText.upTo(cues(text)!!, minute))
    }

    @Test fun overTheCapTheMostRecentWholeLinesStay() {
        val text = (1..9000).joinToString("\n") { i ->
            val s = i * 100L
            "$i\n00:${"%02d".format(s / 60000)}:${"%02d".format(s / 1000 % 60)},${"%03d".format(s % 1000)} --> " +
                "00:${"%02d".format((s + 50) / 60000)}:${"%02d".format((s + 50) / 1000 % 60)},${"%03d".format((s + 50) % 1000)}\n" +
                "Line $i: café, naïve, 東京 and more words to fill.\n"
        }
        val kept = RecapText.upTo(cues(text)!!, 100 * minute)!!
        assertTrue(kept.toByteArray().size <= RecapText.MAX_BYTES)
        assertTrue(kept.toByteArray().size > RecapText.MAX_BYTES - 200)
        assertTrue(kept.endsWith("Line 9000: café, naïve, 東京 and more words to fill."))
        assertTrue(kept.lines().first().startsWith("Line ")) // a whole line, never a cut one
        assertEquals(kept, String(kept.toByteArray(), Charsets.UTF_8))
    }

    @Test fun fitNeverCutsACharacter() {
        assertEquals("abc", RecapText.fit("abc", 200))
        assertEquals("a", RecapText.fit("aé", 2))
        assertEquals("aé", RecapText.fit("aé", 3))
        assertEquals("", RecapText.fit("😀x", 3))
        assertEquals("😀", RecapText.fit("😀x", 4))
        assertEquals(2048, RecapText.fit("é".repeat(2000), 2048).toByteArray().size)
    }

    @Test fun theRecapLanguageIsOneOfTheAppsEightElseEnglish() {
        assertEquals("pt-BR", RecapText.language("pt-BR"))
        assertEquals("pt", RecapText.language("pt-PT"))
        assertEquals("de", RecapText.language("de-DE"))
        assertEquals("es", RecapText.language("es_419"))
        assertEquals("hi", RecapText.language("hi"))
        assertEquals("en", RecapText.language("en-GB"))
        assertEquals("en", RecapText.language("ja-JP"))
        assertEquals("en", RecapText.language(""))
    }

    /** A file timed up to 5 % fast (PAL) never gives the room's next minutes away: the text stops 5 % before the cut. */
    @Test fun theTextStopsFivePercentBeforeTheRoomsCut() {
        val at = 100 * minute
        val ends = listOf(94, 96, 98).map { at * it / 100 }
        val parsed = ends.mapIndexed { i, end -> RecapText.Cue(end - 1000, end, "At $i.") }
        assertEquals(95 * minute, RecapText.cut(at))
        assertEquals("At 0.", RecapText.upTo(parsed, RecapText.cut(at)))
    }

    /** The card's "Up to" is where the text sent ends, down to the minute; recap.js names the same clock (its tests pin 0:09:00). */
    @Test fun upToIsTheTextsTrueEndDownToTheMinute() {
        assertEquals(66 * minute, RecapText.shownEnd(70 * minute)) // 1:10:00 sends up to 1:06:30: "Up to 1:06:00"
        assertEquals(9 * minute, RecapText.shownEnd(10 * minute)) // 0:09:30
        assertEquals(95 * minute, RecapText.shownEnd(100 * minute))
    }

    @Test fun theServicesReplyIsARecapOnlyWhenItIsWholeAndValid() {
        fun reply(code: Int, body: String) = RecapText.reply(code, body.toByteArray(), 8192)
        assertEquals("So far.", reply(200, """{"recap":" So far. "}"""))
        assertNull("not 200", reply(503, """{"recap":"So far."}"""))
        assertNull("none", reply(200, """{"none":true}"""))
        assertNull("not a string", reply(200, """{"recap":42}"""))
        assertNull("empty", reply(200, """{"recap":"  "}"""))
        assertNull("not JSON", reply(200, "So far."))
        assertNotNull("700 characters", reply(200, """{"recap":"${"अ".repeat(700)}"}"""))
        assertNull("701 characters", reply(200, """{"recap":"${"a".repeat(701)}"}"""))
        assertNull("over the size", RecapText.reply(200, """{"recap":"${"a".repeat(600)}"}""".toByteArray(), 100))
        assertNull("no body (too big to read)", RecapText.reply(200, null, 8192))
        val bad = """{"recap":"ab"}""".toByteArray().also { it[11] = 0xC3.toByte() } // a lead byte with nothing after it
        assertNull("invalid UTF-8", RecapText.reply(200, bad, 8192))
    }

    @Test fun crlfAByteOrderMarkAndUtf16ReadTheSame() {
        val plain = "1\n00:00:01,000 --> 00:00:02,000\nHello there.\n\n2\n00:00:03,000 --> 00:00:04,000\nGeneral Kenobi.\n"
        val want = "Hello there.\nGeneral Kenobi."
        assertEquals(want, RecapText.upTo(cues(plain.replace("\n", "\r\n"))!!, minute))
        assertEquals(want, RecapText.upTo(cues(SubtitleFiles.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + plain.toByteArray(), "en"))!!, minute))
        val utf16 = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + plain.toByteArray(Charsets.UTF_16LE)
        assertEquals(want, RecapText.upTo(cues(SubtitleFiles.decode(utf16, "en"))!!, minute))
    }

    @Test fun parserEdges() {
        // No blank line between cues: the next cue's number and time line are not words of the one before.
        val tight = "1\n00:00:01,000 --> 00:00:02,000\nOne.\n2\n00:00:03,000 --> 00:00:04,000\nTwo.\n"
        assertEquals("One.\nTwo.", RecapText.upTo(cues(tight)!!, minute))
        // A cue that ends before it starts is dropped.
        assertEquals("Fine.", RecapText.upTo(cues("1\n00:00:05,000 --> 00:00:04,000\nBackwards.\n\n2\n00:00:06,000 --> 00:00:07,000\nFine.\n")!!, minute))
        // Hours too long for a number: the caller's runCatching drops the file.
        assertThrows(NumberFormatException::class.java) { cues("1\n9999999999999999999:00:01,000 --> 9999999999999999999:00:02,000\nHi.\n") }
        // ASS with no Format line (the standard ten fields) and a vector drawing, which is not words.
        val ass = "[Script Info]\n\n[Events]\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,Words.\n" +
            "Dialogue: 0,0:00:02.00,0:00:03.00,Default,,0,0,0,,{\\p1}m 0 0 l 100 0 100 100{\\p0}\n"
        assertEquals("Words.", RecapText.upTo(cues(ass)!!, minute))
    }
}
