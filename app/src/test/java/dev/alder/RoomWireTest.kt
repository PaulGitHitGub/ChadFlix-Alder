package dev.alder

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RoomWireTest {
    @Test fun exclusionsRequireUniquePositiveSeatNumbers() {
        for (bad in listOf("[2,2]", "[0]", "[2.5]", """["2"]""", "[true]", "[[2]]", "[1,2,3,4,5,6]")) {
            assertThrows(IllegalArgumentException::class.java) {
                RoomWire.encode("START", "id" to 1, "term" to 1, "g" to 1, "rev" to 1,
                    "seq" to 1, "exclude" to JSONArray(bad))
            }
        }
    }

    /** The languages the host's film starts in: two codes together ("" is subtitles off), on START and STATE alone. */
    @Test fun theHostsLanguagesComeAsAPairOnStartAndStateOnly() {
        val start = arrayOf<Pair<String, Any>>("id" to 1, "term" to 1, "g" to 1, "rev" to 1, "seq" to 1, "exclude" to JSONArray())
        for ((audio, subs) in listOf("en" to "", "ja" to "en", "pt-BR" to "pt-BR", "fil" to "zh", "en" to "en:foreign", "ja" to "pt-BR:foreign"))
            assertEquals(subs, JSONObject(RoomWire.encode("START", *start, "audio" to audio, "subs" to subs)).getString("subs"))
        for ((audio, subs) in listOf<Pair<Any, Any>>("" to "", "English" to "en", "EN" to "en", "en-us" to "", "en\n" to "", 7 to "",
            "en" to "Spanish", "en" to "ES", "en" to " ", "en" to 0, "en" to ":foreign", "en" to "en:forced", "en:foreign" to "en"))
            assertThrows(Exception::class.java) { RoomWire.encode("START", *start, "audio" to audio, "subs" to subs) }
        assertThrows(Exception::class.java) { RoomWire.encode("START", *start, "audio" to "en") }
        assertThrows(Exception::class.java) { RoomWire.encode("START", *start, "subs" to "en") }
        assertThrows(Exception::class.java) {
            RoomWire.encode("CANCEL_START", "id" to 1, "term" to 1, "g" to 1, "rev" to 1, "audio" to "en", "subs" to "")
        }
        assertTrue(RoomWire.validLanguages("ja", ""))
        assertFalse(RoomWire.validLanguages("Japanese", ""))
        assertFalse(RoomWire.validLanguages("ja", "Off"))
        assertTrue(RoomWire.validLanguages("ja", "ja:foreign"))
        assertEquals(RoomLanguages("en", "pt-BR", foreign = true), RoomLanguages.wire("en", "pt-BR:foreign"))
        assertEquals("pt-BR:foreign", RoomLanguages.wire("en", "pt-BR:foreign").wireSubs)
        assertEquals(RoomLanguages("en", ""), RoomLanguages.wire("en", ""))
        assertEquals("de", RoomLanguages("en", "de").wireSubs)

        val state = """{"v":1,"type":"STATE","g":1,"rev":2,"mode":"running","media":0,"at":5000,"until":90000,"cause":"start","actor":1"""
        assertNotNull(RoomWire.decode("$state}"))
        assertEquals("", RoomWire.decode("""$state,"audio":"ja","subs":""}""")!!.getString("subs"))
        assertEquals("pt-BR", RoomWire.decode("""$state,"audio":"pt-BR","subs":"en"}""")!!.getString("audio"))
        assertEquals("en:foreign", RoomWire.decode("""$state,"audio":"en","subs":"en:foreign"}""")!!.getString("subs"))
        assertNull(RoomWire.decode("""$state,"audio":"en","subs":":foreign"}"""))
        for (bad in listOf(""","audio":"ja"""", ""","audio":"Japanese","subs":""""", ""","audio":"ja","subs":0""",
            ""","audio":"ja","subs":"English""""))
            assertNull(bad, RoomWire.decode("$state$bad}"))
        assertFalse("subtitles alone are no pair", RoomWire.decode("""$state,"subs":"en"}""")!!.has("subs"))
        assertFalse("not an ACK's field", RoomWire.decode("""{"v":1,"type":"ACK","id":3,"audio":"ja","subs":""}""")!!.has("audio"))
    }

    /** What this TV takes, said on ATTACH (to a service that takes the word). */
    @Test fun attachMayCarryTheTvsLevel() {
        val proof = "A".repeat(22)
        for (fields in listOf(emptyArray(), arrayOf<Pair<String, Any>>("name" to "Jo"),
            arrayOf<Pair<String, Any>>("movie" to "tt1234567", "duration" to 5000, "fpsMilli" to 24000, "name" to "Jo"))) {
            assertFalse(JSONObject(RoomWire.encode("ATTACH", "proof" to proof, *fields)).has("level"))
            assertEquals(3, JSONObject(RoomWire.encode("ATTACH", "proof" to proof, *fields, "level" to 3)).getInt("level"))
            for (bad in listOf<Any>(0, "3", true))
                assertThrows(Exception::class.java) { RoomWire.encode("ATTACH", "proof" to proof, *fields, "level" to bad) }
        }
    }

    @Test fun theRecapFramesAreStrict() {
        val handle = "AAAAAAAAAAAAAAAAAAAAAA"
        assertNotNull(RoomWire.decode("""{"v":1,"type":"WELCOME","member":1,"until":9,"resume":"$handle","nextId":1,"recap":true}"""))
        assertNotNull(RoomWire.decode("""{"v":1,"type":"WELCOME","member":1,"until":9,"resume":"$handle","nextId":1,"paired":true,"recap":true}"""))
        assertNull(RoomWire.decode("""{"v":1,"type":"WELCOME","member":1,"until":9,"resume":"$handle","nextId":1,"recap":"yes"}"""))
        assertNotNull(RoomWire.decode("""{"v":1,"type":"RECAP_GRANT","id":3,"proof":"$handle","at":900000,"until":9}"""))
        assertNull("the cut is in five-minute steps", RoomWire.decode("""{"v":1,"type":"RECAP_GRANT","id":3,"proof":"$handle","at":900001,"until":9}"""))
        assertNull(RoomWire.decode("""{"v":1,"type":"RECAP_GRANT","id":3,"proof":"short","at":900000,"until":9}"""))
        assertEquals("RECAP", JSONObject(RoomWire.encode("RECAP", "id" to 1, "g" to 1, "lang" to "en")).getString("type"))
        assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("RECAP", "id" to 1, "g" to 1, "lang" to "English") }
    }

    @Test fun invitationsRequireFourAsciiDigitsAndChatIsNotAStoredFrame() {
        val invite = """{"v":1,"type":"INVITATION","code":"0000","until":60000}"""
        assertNotNull(RoomWire.decode(invite))
        for (bad in listOf("123", "1-23", "12345", " 123", "１２３４", "ABCD", "12345678")) {
            assertNull(RoomWire.decode(invite.replace("0000", bad)))
            assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("JOIN", "code" to bad) }
        }
        assertFalse(RoomWire.known("CHAT"))
    }

    @Test fun titleRequiresMilliFpsAndRejectsFileIdentifiers() {
        val title = """{"v":1,"type":"TITLE","g":1,"movie":"tt1234567","duration":7200000,"fpsMilli":23976}"""
        assertNotNull(RoomWire.decode(title))
        for (bad in listOf("0", "1000001", "23.976", "\"23976\""))
            assertNull(RoomWire.decode(title.replace("23976", bad)))
        for (id in listOf("check", "url"))
            assertFalse("a file identifier goes no further", RoomWire.decode(title.replace("23976", "23976,\"$id\":0"))!!.has(id))
        assertNull(RoomWire.decode(title.replace(",\"fpsMilli\":23976", "")))
    }

    @Test fun sharedCommandsRoundTrip() {
        val rows = JSONArray(javaClass.getResourceAsStream("/room-wire.json")!!.bufferedReader().use { it.readText() })
        for (i in 0 until rows.length()) {
            val m = rows.getJSONObject(i)
            val fields = m.keys().asSequence().filter { it != "v" && it != "type" }.map { it to m.get(it) }.toList()
            val text = RoomWire.encode(m.getString("type"), *fields.toTypedArray())
            val encoded = JSONObject(text)
            assertEquals(m.length(), encoded.length())
            for (key in m.keys()) assertEquals(m.get(key).toString(), encoded.get(key).toString())
            assertTrue("this TV's own command is nothing the room sends", RoomWire.decode(text) == null || !RoomWire.known(m.getString("type")))
        }
    }

    @Test fun strictEnvelopeAndNumericTypes() {
        val ack = """{"v":1,"type":"ACK","id":3}"""
        assertNotNull(RoomWire.decode(ack))
        for (bad in listOf("0", "3.0", "3e0", "true", "\"3\"", "null", "03", "9007199254740991",
            "3,\"id\":4", "3,\"\\u0069d\":4", "3,", "{ }", "[".repeat(800))) {
            assertNull(RoomWire.decode(ack.replace(":3", ":" + bad)))
        }
        assertNull(RoomWire.decode(ack.replace(":1", ":2")))
        assertNull(RoomWire.decode(ack + "{}"))
        assertNull(RoomWire.decode(ack + " ".repeat(2048)))
        assertNull(RoomWire.decode(ack.replace("\"id\"", "id")))
        assertNull(RoomWire.decode("""{"type":"ERROR","reason":"private","retryMs":0,"v":1}"""))
        assertNull(RoomWire.decode("""{"type":"CLOSED","reason":"bad","v":1}"""))
    }

    /** From .31: what a later room service adds is dropped, so the next feature can't cost this TV its room. The rest stays strict. */
    @Test fun aLaterReleasesFieldIsDroppedAndTheRestIsStillChecked() {
        val ack = """{"v":1,"type":"ACK","id":3,MORE}"""
        for (more in listOf(""""a2":0""", """"more":true""", """"more":"x: [y]"""", """"more":[]""", """"more":[1,"a"]""", """"more":[[1,"a",true],[]]"""))
            assertEquals(more, setOf("v", "type", "id"), RoomWire.decode(ack.replace("MORE", more))!!.keys().asSequence().toSet())
        for (more in listOf(""""more":1,"more":2""", """"id":4""", """"more":{"a":1}""", """"more":[[[1]]]""", """"more":1.5""", """"more":null""", "more:1"))
            assertNull(more, RoomWire.decode(ack.replace("MORE", more)))
        assertNull("a missing field", RoomWire.decode("""{"v":1,"type":"ACK","more":3}"""))
        assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("LEAVE", "id" to 1, "more" to 1) }
    }

    @Test fun rosterNamesAndClosedFields() {
        val people = """{"v":1,"type":"PEOPLE","seq":1,"g":1,"members":[[1,"A: b, \"c\" 😃","fileReady",true,false],[2,"Jo","joined",false,false]]}"""
        assertNotNull(RoomWire.decode(people))
        for (bad in listOf("Host", "www.example", "\u202EA", "界".repeat(22), "", "Space ", "!!"))
            assertFalse(RoomWire.validName(bad))
        for (bad in listOf("界".repeat(22), ""))
            assertNull(RoomWire.decode(people.replace("Jo", bad)))
        assertNotNull(RoomWire.decode(people.replace("Jo", "🫠")))
        assertNotNull(RoomWire.decode(people.replace("Jo", "\u0378")))
        assertNull(RoomWire.decode(people.replace("[2,", "[1,")))
        assertNull(RoomWire.decode(people.replace("joined", "other")))
        assertThrows(IllegalArgumentException::class.java) {
            RoomWire.encode("CREATE", "source" to "forbidden")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RoomWire.encode("ATTACH", "proof" to "short")
        }
    }
}
