package dev.alder

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [ProgramCache.save] and [ProgramCache.restore]: a whole file or no change, both ways, on one system version. */
class ProgramCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val from by lazy { File(folder.root, "from") }
    private val to by lazy { File(folder.root, "to") }
    private val system = "${android.os.Build.FINGERPRINT}\n" // what a copy opens with
    private fun names() = folder.root.list()!!.sorted()

    @Test fun aWholeFileReplacesTheOldOne() {
        val bytes = ByteArray(300_000) { it.toByte() }
        from.writeBytes(bytes)
        from.setReadOnly() // as Android leaves its own
        to.writeText("the older copy")
        assertTrue(ProgramCache.save(from, to))
        assertArrayEquals(system.toByteArray() + bytes, to.readBytes())
        assertEquals(listOf("from", "to"), names())
        from.delete()
        assertTrue(ProgramCache.restore(to, from))
        assertArrayEquals(bytes, from.readBytes())
        assertEquals(listOf("from", "to"), names())
    }

    @Test fun missingEmptyShortAndOversizedFilesAreLeftAlone() {
        to.writeText("the older copy")
        assertFalse(ProgramCache.save(from, to))
        for (size in listOf(0, 8, (2 shl 20) + 1)) {
            from.writeBytes(ByteArray(size))
            assertFalse("$size bytes", ProgramCache.save(from, to))
        }
        assertEquals("the older copy", to.readText())
        from.writeBytes(ByteArray(2 shl 20))
        assertTrue(ProgramCache.save(from, to))
        assertEquals(listOf("from", "to"), names())
    }

    /** Android creates its file with no permissions and opens it up once whole: half a file can't be read. */
    @Test fun aFileStillBeingWrittenIsLeftAlone() {
        from.writeText("the first half")
        from.setReadable(false)
        to.writeText("the older copy")
        assertFalse(ProgramCache.save(from, to))
        assertEquals("the older copy", to.readText())
        assertEquals(listOf("from", "to"), names())
    }

    @Test fun aFolderThatCannotBeWrittenFailsQuietly() {
        from.writeText("the programs")
        val shut = folder.newFolder("shut").apply { setWritable(false) }
        try {
            assertFalse(ProgramCache.save(from, File(shut, "to")))
            assertEquals(0, shut.list()!!.size)
        } finally {
            shut.setWritable(true)
        }
    }

    @Test fun halfACopyLeftByAKilledAppIsReplaced() {
        from.writeText("the programs")
        File(to.path + ".part").writeText("half of an older, longer copy")
        assertTrue(ProgramCache.save(from, to))
        assertEquals("${system}the programs", to.readText())
        assertEquals(listOf("from", "to"), names())
    }

    @Test fun onlyAWholeCopyFromThisSystemVersionGoesBack() {
        val live = File(folder.root, "live")
        assertFalse("no copy", ProgramCache.restore(to, live))
        val bad = mapOf("another version" to "another/system:11/RQ1A/1:user\nthe programs", "no version" to "the programs",
            "a damaged version" to system.replaceRange(0, 1, "?") + "the programs", "an empty file" to "", "the version alone" to system,
            "cut inside the version" to system.dropLast(2), "too few programs" to system + "12345678",
            "too many programs" to system + "x".repeat((2 shl 20) + 1))
        for ((name, text) in bad) {
            to.writeText(text)
            assertFalse(name, ProgramCache.restore(to, live))
        }
        assertEquals(listOf("to"), names())
        to.writeText(system + "x".repeat(2 shl 20))
        assertTrue(ProgramCache.restore(to, live))
        assertEquals(2L shl 20, live.length())
    }
}
