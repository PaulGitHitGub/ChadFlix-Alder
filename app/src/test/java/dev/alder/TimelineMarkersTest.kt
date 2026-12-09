package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineMarkersTest {

    @Test
    fun testMergeDeduplicatesWithIntroDbPriority() {
        val mkvChapters = listOf(
            MkvChapter(0L, "Chapter 1"),
            MkvChapter(75_000L, "Chapter 2"), // Within 5 s of Intro at 72 s
            MkvChapter(600_000L, "The Heist"),
            MkvChapter(1_200_000L, "Chapter 4") // Within 5 s of Outro at 1_202 s
        )
        val introSegments = listOf(
            IntroSegment("Skip intro", 72_000L, 160_000L)
        )
        val outroAt = 1_202_000L
        val durationMs = 1_300_000L

        val markers = TimelineMarkers.merge(mkvChapters, introSegments, outroAt, durationMs)

        // Expected markers:
        // 0:00 -> Chapter 1
        // 1:12 -> Intro (72_000) - Chapter 2 at 75_000 was dropped
        // 2:40 -> Episode (160_000) - end of Intro
        // 10:00 -> The Heist (600_000)
        // 20:02 -> Credits (1_202_000) - Chapter 4 at 1_200_000 was dropped
        assertEquals(5, markers.size)
        assertEquals("Chapter 1", markers[0].title)
        assertEquals(MarkerType.CHAPTER, markers[0].type)

        assertEquals("Intro", markers[1].title)
        assertEquals(72_000L, markers[1].timeMs)
        assertEquals(160_000L, markers[1].endMs)
        assertEquals(MarkerType.INTRO, markers[1].type)

        assertEquals("Episode", markers[2].title)
        assertEquals(160_000L, markers[2].timeMs)

        assertEquals("The Heist", markers[3].title)
        assertEquals(600_000L, markers[3].timeMs)

        assertEquals("Credits", markers[4].title)
        assertEquals(1_202_000L, markers[4].timeMs)
        assertEquals(MarkerType.CREDITS, markers[4].type)
    }

    @Test
    fun testEmptyWhenNoChaptersOrSegments() {
        val markers = TimelineMarkers.merge(emptyList(), emptyList(), 0L, 500_000L)
        assertEquals(0, markers.size)
    }

    @Test
    fun testPrependsStartWhenFirstMarkerNotAtZero() {
        val mkvChapters = listOf(
            MkvChapter(120_000L, "Scene 1")
        )
        val markers = TimelineMarkers.merge(mkvChapters, emptyList(), 0L, 500_000L)
        assertEquals(2, markers.size)
        assertEquals(0L, markers[0].timeMs)
        assertEquals("Start", markers[0].title)
        assertEquals("Scene 1", markers[1].title)
    }

    @Test
    fun testFindCurrentMarker() {
        val markers = listOf(
            Marker(0L, "Start", MarkerType.CHAPTER),
            Marker(60_000L, "Intro", MarkerType.INTRO, 120_000L),
            Marker(120_000L, "Part 1", MarkerType.CHAPTER)
        )

        assertEquals("Start", TimelineMarkers.findCurrent(markers, 30_000L)?.title)
        assertEquals("Intro", TimelineMarkers.findCurrent(markers, 60_000L)?.title)
        assertEquals("Intro", TimelineMarkers.findCurrent(markers, 90_000L)?.title)
        assertEquals("Part 1", TimelineMarkers.findCurrent(markers, 120_000L)?.title)
        assertEquals("Part 1", TimelineMarkers.findCurrent(markers, 500_000L)?.title)
    }

    @Test
    fun testFindNextAndPrevSnap() {
        val markers = listOf(
            Marker(0L, "Start", MarkerType.CHAPTER),
            Marker(100_000L, "Chapter 2", MarkerType.CHAPTER),
            Marker(200_000L, "Chapter 3", MarkerType.CHAPTER)
        )

        // findNext
        assertEquals(100_000L, TimelineMarkers.findNext(markers, 0L)?.timeMs)
        assertEquals(100_000L, TimelineMarkers.findNext(markers, 50_000L)?.timeMs)
        assertEquals(200_000L, TimelineMarkers.findNext(markers, 100_000L)?.timeMs)
        assertNull(TimelineMarkers.findNext(markers, 200_000L))

        // findPrev: if > 1.5s into current chapter, snaps to current chapter start
        assertEquals(100_000L, TimelineMarkers.findPrev(markers, 150_000L)?.timeMs)
        // If within 1.5s of current chapter start, snaps to previous chapter
        assertEquals(0L, TimelineMarkers.findPrev(markers, 100_500L)?.timeMs)
        assertEquals(0L, TimelineMarkers.findPrev(markers, 0L)?.timeMs)
    }

    // A chapter named Intro is offered inside it, short of its last second, and the skip lands on the next chapter's start.
    @Test
    fun introChapterOffersSkipToTheNextChapter() {
        val chapters = listOf(MkvChapter(0L, "Start"), MkvChapter(160_000L, "Intro"), MkvChapter(220_000L, "Episode"),
            MkvChapter(3_100_000L, "Credits"))
        val segments = MkvChapters.findIntroSegments(chapters).map { IntroSegment(it.label, it.startMs, it.endMs) }
        assertNull(TimelineMarkers.skippable(segments, 159_000L, emptySet())) // the cold open
        for (at in listOf(160_000L, 174_000L, 200_000L, 218_000L)) {
            val offered = TimelineMarkers.skippable(segments, at, emptySet())
            assertEquals("Skip intro", offered?.label)
            assertEquals(220_000L, offered?.endMs)
        }
        assertNull(TimelineMarkers.skippable(segments, 219_500L, emptySet())) // its last second: nothing left to skip
        assertNull(TimelineMarkers.skippable(segments, 220_000L, emptySet()))
        assertNull(TimelineMarkers.skippable(segments, 200_000L, segments.toSet())) // passed on with Back: not offered again
    }

    // An Intro chapter with no chapter after it offers nothing: skipping it would jump to the end of the file.
    @Test
    fun lastIntroChapterOffersNoSkip() {
        assertEquals(emptyList<MkvIntroSegment>(),
            MkvChapters.findIntroSegments(listOf(MkvChapter(0L, "Start"), MkvChapter(3_000_000L, "Intro"))))
    }

    // The file's chapters win for the kinds they name; IntroDB fills in the rest (it used to be dropped altogether).
    @Test
    fun introDbFillsTheKindTheChaptersDoNotName() {
        val chapters = listOf(MkvChapter(0L, "Recap"), MkvChapter(40_000L, "Cold Open"), MkvChapter(130_000L, "Part 1"))
        val introDb = listOf(IntroSegment("Skip recap", 0L, 38_000L), IntroSegment("Skip intro", 134_000L, 212_000L))
        assertEquals(listOf(IntroSegment("Skip recap", 0L, 40_000L), IntroSegment("Skip intro", 134_000L, 212_000L)),
            TimelineMarkers.skipSegments(chapters, introDb))
        // With no matching chapters IntroDB is used whole, less a 0:00 start when a chapter marks a cold open.
        assertEquals(listOf(IntroSegment("Skip intro", 134_000L, 212_000L)),
            TimelineMarkers.skipSegments(listOf(MkvChapter(0L, "Chapter 1"), MkvChapter(90_000L, "Chapter 2")),
                introDb.map { if (it.label == "Skip recap") it.copy(startMs = 0L) else it }))
        assertEquals(introDb, TimelineMarkers.skipSegments(emptyList(), introDb))
    }

    // A pill hidden with Back comes back when a seek lands before its intro or inside it from outside it.
    @Test
    fun seekReoffersBeforeOrIntoTheIntro() {
        val intro = IntroSegment("Skip intro", 134_000L, 212_000L)
        assertTrue(TimelineMarkers.seekReoffers(intro, 100_000L, 140_000L)) // from the cold open
        assertTrue(TimelineMarkers.seekReoffers(intro, 600_000L, 200_000L)) // back from the episode
        assertTrue(TimelineMarkers.seekReoffers(intro, 150_000L, 120_000L)) // rewound to before it: playing in offers it (TV step 8b)
        assertTrue(TimelineMarkers.seekReoffers(intro, 600_000L, 0L)) // back to the start
        assertFalse(TimelineMarkers.seekReoffers(intro, 150_000L, 160_000L)) // a 10 s skip inside it
        assertFalse(TimelineMarkers.seekReoffers(intro, 150_000L, 300_000L)) // out of it
        val atStart = IntroSegment("Skip intro", 0L, 90_000L)
        assertTrue(TimelineMarkers.seekReoffers(atStart, 20_000L, 0L)) // rewound to 0:00 inside an intro that starts there
        assertFalse(TimelineMarkers.seekReoffers(atStart, 20_000L, 10_000L)) // a rewind inside it, short of 0:00
    }
}
