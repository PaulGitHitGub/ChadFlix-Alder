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

    @Test fun invitationsRequireFourAsciiDigitsAndChatIsNotAStoredFrame() {
        val invite = """{"v":1,"type":"INVITATION","code":"0000","until":60000}"""
        assertNotNull(RoomWire.decode(invite))
        for (bad in listOf("123", "1-23", "12345", " 123", "１２３４", "ABCD", "12345678")) {
            assertNull(RoomWire.decode(invite.replace("0000", bad)))
            assertThrows(IllegalArgumentException::class.java) { RoomWire.encode("JOIN", "code" to bad) }
        }
        assertNull(RoomWire.decode("""{"v":1,"type":"CHAT","text":"fixture"}"""))
    }

    @Test fun titleRequiresMilliFpsAndRejectsFileIdentifiers() {
        val title = """{"v":1,"type":"TITLE","g":1,"movie":"tt1234567","duration":7200000,"fpsMilli":23976}"""
        assertNotNull(RoomWire.decode(title))
        for (bad in listOf("0", "1000001", "23.976", "\"23976\"", "23976,\"check\":0", "23976,\"url\":0"))
            assertNull(RoomWire.decode(title.replace("23976", bad)))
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
            assertNull(RoomWire.decode(text))
        }
    }

    @Test fun strictEnvelopeAndNumericTypes() {
        val ack = """{"v":1,"type":"ACK","id":3}"""
        assertNotNull(RoomWire.decode(ack))
        for (bad in listOf("0", "3.0", "3e0", "true", "\"3\"", "null", "03", "9007199254740991",
            "3,\"id\":4", "3,\"\\u0069d\":4", "3,\"extra\":0", "3,", "{ }", "[".repeat(800))) {
            assertNull(RoomWire.decode(ack.replace(":3", ":" + bad)))
        }
        assertNull(RoomWire.decode(ack.replace(":1", ":2")))
        assertNull(RoomWire.decode(ack + "{}"))
        assertNull(RoomWire.decode(ack + " ".repeat(2048)))
        assertNull(RoomWire.decode(ack.replace("\"id\"", "id")))
        assertNull(RoomWire.decode("""{"type":"ERROR","reason":"private","retryMs":0,"v":1}"""))
        assertNull(RoomWire.decode("""{"type":"CLOSED","reason":"bad","v":1}"""))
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
