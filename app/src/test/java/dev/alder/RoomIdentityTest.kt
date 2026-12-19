package dev.alder

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RoomIdentityTest {
    private fun unique(rows: List<RoomIdentity>, expected: String, check: (RoomIdentity) -> String) =
        rows.filter { check(it) == expected }.distinct().singleOrNull()

    // B1 stays separate. Read explicit integers before Stream.from loses size provenance.
    private fun probable(hints: JSONObject): Pair<String, Long>? {
        val name = hints.opt("filename") as? String ?: return null
        if (name.isBlank() || !Charsets.UTF_8.newEncoder().canEncode(name)) return null
        val size = hints.opt("videoSize")
        val bytes = when (size) {
            is Int -> size.toLong()
            is Long -> size
            else -> return null
        }
        return if (bytes > 0) name to bytes else null
    }

    private val movie = "tt1234567"
    private val hash = "000102030405060708090a0b0c0d0e0f10111213"
    private val salt = ByteArray(16) { it.toByte() }
    private fun row(index: Any? = 0, v1: String = hash) = JSONObject().put("infoHash", v1).put("fileIdx", index)
    private fun identity(json: JSONObject, id: String = movie) =
        RoomIdentity.candidate(id, Stream.from(json, allowTorrents = true))
    private fun hints(size: Any?, name: String = "é.mkv") =
        JSONObject().put("videoSize", size).put("filename", name)

    @Test fun binaryVectorsIncludeMovieSaltAndBigEndianIndex() {
        val zero = identity(row(v1 = hash.uppercase()))!!
        assertEquals("b8eHPh_5ptJ4R69daMJCVvVGFd4TveShBA1iMyORwvc", zero.check(salt))
        assertEquals("qEmpAX3ZTqh4fPNCf5jK9TjtdAy_05z3ROffG2dX5kE",
            identity(row(Int.MAX_VALUE), "tt1234567890")!!.check(salt))
        assertNotEquals(zero.check(salt), zero.check(salt.reversedArray()))
        assertNotEquals(zero.check(salt), identity(row(), "tt1234568")!!.check(salt))
        assertThrows(IllegalArgumentException::class.java) { zero.check(ByteArray(15)) }
    }

    @Test fun zeroIsExplicitAndMissingIsNeverZero() {
        assertEquals(0, identity(row())!!.index)
        for (index in listOf(null, JSONObject.NULL, "", -1, 2147483648L, 0.5)) assertNull(identity(row(index)))
        assertNull(RoomIdentity.candidate(movie, Stream.from(row(), allowTorrents = false)))
    }

    @Test fun malformedHashesAndNonCanonicalIdsFailClosed() {
        for (bad in listOf("", hash.drop(1), hash + "0", hash.replace('a', 'g'), "a".repeat(64)))
            assertNull(identity(row(v1 = bad)))
        for (bad in listOf("", "TT1234567", "tt123456", "tt12345678901", "tt123456٧", "$movie:1:1", " $movie"))
            assertNull(identity(row(), bad))
    }

    @Test fun directOrRefreshedLinkCannotInheritAnOldMatch() {
        val old = identity(row())!!
        val refreshed = row().put("url", "synthetic-direct").put("behaviorHints", hints(9000000))
        assertNull(identity(refreshed))
        val current = listOfNotNull(identity(refreshed), identity(row(1)))
        assertNull(unique(current, old.check(salt)) { it.check(salt) })
    }

    @Test fun magnetUsesTheSameIdentityOnlyWithExplicitIndex() {
        val magnet = JSONObject().put("url", "magnet:?xt=urn:btih:AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQT")
        assertNull(identity(magnet))
        assertEquals(identity(row()), identity(magnet.put("fileIdx", 0)))
    }

    @Test fun equivalentRowsCoalesceButDistinctCollisionsFailClosed() {
        val a = identity(row())!!
        val b = identity(row(1))!!
        assertEquals(a, unique(listOf(a, a, b), a.check(salt)) { it.check(salt) })
        assertNull(unique(listOf(a, b), "forced") { "forced" })
    }

    @Test fun weakEvidenceNeedsPositiveIntegerBytesEvenWhenEstimatedSizeIsIdentical() {
        val estimated = Stream.from(row().put("description", "4.35 GB"), true)!!.size
        assertTrue(estimated > 0)
        assertEquals("é.mkv" to estimated, probable(hints(estimated)))
        for (size in listOf(null, 0, -1, 4.35, estimated.toString()))
            assertNull(probable(hints(size)))
    }

    @Test fun noUnicodeOrPathNormalizationAndNoWeakUpgradeForWrongCut() {
        val same = hints(9000000)
        val weak = probable(same)!!
        for (name in listOf("e\u0301.mkv", "É.mkv", " é.mkv", "x/é.mkv", "", "\uD800"))
            assertNotEquals(weak, probable(hints(9000000, name)))
        assertNotEquals(weak, probable(hints(9000001)))
        val original = identity(row().put("behaviorHints", same))!!
        val cut = identity(row(v1 = hash.reversed()).put("behaviorHints", same))!!
        assertNotEquals(original.check(salt), cut.check(salt))
    }
}
