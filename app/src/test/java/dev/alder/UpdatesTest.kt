package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    @Test fun comparesVersionsByNumber() {
        assertTrue(newerVersion("1.1", "1.0"))
        assertTrue(newerVersion("1.10", "1.9"))
        assertTrue(newerVersion("2", "1.9.9"))
        assertTrue(newerVersion("1.2.1", "1.2"))
        assertTrue(newerVersion("1.3.0", "1.2.9"))
        assertFalse(newerVersion("1.0", "1.0"))
        assertFalse(newerVersion("1.0", "1.0.1"))
        assertFalse(newerVersion("1.0.0", "1.0"))
        assertFalse(newerVersion("1.2", "1.2.0"))
    }

    @Test fun comparesAlderPartBeforeChadFlixBuild() {
        assertTrue(newerVersion("1.3.1-chadflix.2", "1.3.1-chadflix.1"))
        assertTrue(newerVersion("1.3.1-chadflix.10", "1.3.1-chadflix.9"))
        assertTrue(newerVersion("1.3.2-chadflix.1", "1.3.1-chadflix.2"))
        assertTrue(newerVersion("1.10-chadflix.1", "1.9.9-chadflix.12"))
        assertTrue(newerVersion("1.3.1-chadflix.1", "1.3.1"))
        assertTrue(newerVersion("1.4", "1.3.9-chadflix.7"))
        assertTrue(newerVersion("1.4-chadflix.1", "1.3.1-chadflix.2")) // the Alder 1.4 merge updates the installed release
        assertTrue(newerVersion("1.4-chadflix.2", "1.4-chadflix.1"))
        assertFalse(newerVersion("1.3.1-chadflix.2", "1.3.2-chadflix.1"))
        assertFalse(newerVersion("1.3.1-chadflix.2", "1.3.1-chadflix.2"))
        assertFalse(newerVersion("1.3-chadflix.1", "1.3.0-chadflix.1"))
        assertFalse(newerVersion("1.3.1", "1.3.1-chadflix.1"))
        assertFalse(newerVersion("1.3.1-chadflix.x", "1.3.1-chadflix.1"))
    }

    @Test fun readsATestBuildAsItsBuildNumber() {
        assertFalse(newerVersion("1.4-chadflix.14", "1.4-chadflix.15-rc3")) // an RC isn't offered the release before it
        assertFalse(newerVersion("1.4-chadflix.15", "1.4-chadflix.15-rc3")) // nor its own release; that installs over it
        assertTrue(newerVersion("1.4-chadflix.16", "1.4-chadflix.15-rc3"))
    }

    /** .30's test builds (codes 39 and 342): no offer of .29, of .30 or of themselves, so no loop; .31 comes. .29 is offered .30. */
    @Test fun testBuildsOf30() {
        val log = listOf("CHANGELOG.md", "../CHANGELOG.md").map { java.io.File(it) }.first { it.isFile }.readText()
        for (test in listOf("1.4-chadflix.30-rc39", "1.4-chadflix.30-rc342")) {
            for (release in listOf("1.4-chadflix.29", "1.4-chadflix.30", test)) assertFalse("$test: $release", newerVersion(release, test))
            assertTrue(test, newerVersion("1.4-chadflix.31", test))
            assertEquals(test, changesFor(log, "1.4-chadflix.30").map { it.text }, changesFor(log, test).map { it.text })
        }
        assertTrue(changesFor(log, "1.4-chadflix.30").isNotEmpty())
        assertTrue(newerVersion("1.4-chadflix.30", "1.4-chadflix.29"))
        assertFalse(newerVersion("1.4-chadflix.30", "1.4-chadflix.30")) // once installed, it isn't offered again
    }
}
