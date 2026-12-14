package dev.alder

import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CastTest {

    @Test
    fun parseCastMemberValid() {
        val member = parseCastMember("  Cillian Murphy  ", "  J. Robert Oppenheimer  ", " https://img.org/cillian.jpg ")
        assertEquals("Cillian Murphy", member?.name)
        assertEquals("J. Robert Oppenheimer", member?.character)
        assertEquals("https://img.org/cillian.jpg", member?.photo)
        assertEquals("CM", member?.initials)
        assertFalse(member?.isDirector == true)
    }

    @Test
    fun parseCastMemberDirector() {
        val dir = CastMember("Christopher Nolan", character = "Director", role = "director", tmdbId = 525)
        assertEquals("Christopher Nolan", dir.name)
        assertEquals("Director", dir.character)
        assertTrue(dir.isDirector)
        assertEquals("CN", dir.initials)
        assertEquals(525, dir.tmdbId)
    }

    @Test
    fun parseCastMemberBlanks() {
        assertNull(parseCastMember("   "))
        assertNull(parseCastMember(null))

        val noRole = parseCastMember("Emily Blunt", "   ", "")
        assertEquals("Emily Blunt", noRole?.name)
        assertNull(noRole?.character)
        assertNull(noRole?.photo)
    }

    @Test
    fun initialsGeneration() {
        assertEquals("CM", CastMember("Cillian Murphy").initials)
        assertEquals("Z", CastMember("Zendaya").initials)
        assertEquals("RD", CastMember("Robert Downey Jr.").initials)
        assertEquals("RD", CastMember("Robert Downey Jr").initials)
        assertEquals("AC", CastMember("A B C").initials)
        assertEquals("", CastMember("").initials)
    }

    @Test
    fun tmdbInvalidId() {
        assertEquals(emptyList<CastMember>(), Tmdb.cast("invalid_id", "movie"))
        assertEquals(emptyList<CastMember>(), Tmdb.cast("", "series"))
        assertTrue(Tmdb.personCredits(null, "", false).isEmpty())
        assertEquals(emptyList<Meta>(), Tmdb.similar("invalid_id", "movie"))
        assertEquals(emptyList<Meta>(), Tmdb.similar("", "series"))
    }

    private fun card(name: String, year: String? = null, type: String = "movie") = Meta(JSONObject()
        .put("id", "$name-$year-$type").put("name", name).put("type", type).putOpt("releaseInfo", year))

    @Test fun nazaExcludesItselfAndUncreditedMartySupremeEvenInShortRows() {
        val credits = parsePersonCredits(JSONObject("""{"crew":[
            {"job":"Director","media_type":"movie","title":"NAZA","release_date":"2026-09-01"},
            {"job":"Director","media_type":"movie","title":"No Other Land","release_date":"2024-02-01"}]}"""), true)
        val naza = card("NAZA", "2026")
        val other = card(" no  OTHER Land ", "2024")
        val cards = listOf(naza, other, other, card("Marty Supreme", "2025"))
        assertEquals(listOf(other), filmography(cards, naza.id, credits))
        assertTrue(filmography(cards, naza.id, emptySet()).isEmpty())
    }

    @Test fun gerwigWhiteNoiseIsCastOnlyAndNamesCannotAdmitCards() {
        val combined = JSONObject("""{"crew":[
            {"job":"Director","media_type":"movie","title":"Barbie"},
            {"job":"Assistant Director","department":"Directing","media_type":"movie","title":"Unrelated"}],
            "cast":[{"media_type":"movie","title":"White Noise"}]}""")
        val whiteNoise = Meta(JSONObject("""{"id":"wn","type":"movie","name":"White Noise","director":"Greta Gerwig"}"""))
        val barbie = card("Barbie", "2023")
        val cards = listOf(whiteNoise, barbie, card("Unrelated"), card("Other"), card("Greta Gerwig"), card("Another"))
        assertEquals(listOf(barbie), filmography(cards, "", parsePersonCredits(combined, true)))
        assertEquals(listOf(whiteNoise), filmography(cards, "", parsePersonCredits(combined, false)))
    }

    @Test fun wholeTitleTypeAndKnownYearsMustMatch() {
        val credits = parsePersonCredits(JSONObject("""{"cast":[
            {"media_type":"movie","title":"Us","release_date":"2019-03-22"},
            {"media_type":"tv","name":"The Office","first_air_date":"2005-03-24"}]}"""), false)
        val us = card("Us", "2020")
        val show = card("The Office", "2005–2013", "series")
        val undated = card("Us")
        val cards = listOf(card("Just for Laughs"), card("U"), card("Us", "2019", "series"), card("Us", "2017"),
            card("The Office", "2005"), card("The Office", "2001–2003", "series"), undated, show, us)
        assertEquals(listOf(us, show, undated), filmography(cards, "", credits))
    }

    @Test fun titleVariantsStillRequireTheWholeCredit() {
        val credits = parsePersonCredits(JSONObject("""{"cast":[
            {"media_type":"movie","title":"The 40 Year-Old Virgin"},
            {"media_type":"tv","name":"Key & Peele"},
            {"media_type":"movie","title":"Maelström"},
            {"media_type":"movie","title":"The Intouchables"},
            {"media_type":"movie","title":"A Hero"},
            {"media_type":"movie","title":"An Education"},
            {"media_type":"movie","title":"Schindler’s List"},
            {"media_type":"movie","title":"Us"},
            {"media_type":"movie","title":"..."}]}"""), false)
        val matches = listOf(card("The 40-Year-Old Virgin"), card("Key and Peele", type = "series"),
            card("Maelstrom"), card("Intouchables"), card("Hero"), card("Education"), card("Schindler's List"), card("Us"))
        val other = listOf(card("Just for Laughs"), card("Us – Again"), card("Key"), card("!!!"))
        assertEquals(matches, filmography(matches + other, "", credits))
    }

    @Test fun localizedAndOriginalNamesShareRoleTypeAndYearChecks() {
        val credits = parsePersonCredits(JSONObject("""{"crew":[
            {"job":"Director","media_type":"movie","title":"Origen","original_title":"Inception","release_date":"2010-07-16"},
            {"job":"Director","media_type":"tv","name":"Shōgun","original_name":"将軍","first_air_date":"2024-02-27"},
            {"job":"Producer","media_type":"movie","title":"Otro","original_title":"Other"}]}"""), true)
        val matches = listOf(card("Shogun", "2024", "series"), card("将軍", "2024", "series"),
            card("Origen", "2010"), card("Inception", "2010"))
        val other = listOf(card("Inception", "2000"), card("将軍", "2024"), card("別名", "2024", "series"), card("Other"))
        assertEquals(matches, filmography(matches + other, "", credits))
    }

    @Test fun untranslatedCardNeedsEnglishCreditsEvenWhenTheOriginalIsFrench() {
        val local = JSONObject("""{"crew":[{"media_type":"movie","job":"Director","release_date":"2001-04-25",
            "title":"Die fabelhafte Welt der Amélie","original_title":"Le Fabuleux Destin d'Amélie Poulain"}],"cast":[]}""")
        val english = JSONObject("""{"crew":[{"media_type":"movie","job":"Director","release_date":"2001-04-25",
            "title":"Amélie"}],"cast":[{"media_type":"movie","title":"Other"}]}""")
        val original = Locale.getDefault()
        val calls = mutableListOf<String>()
        fun lookup(director: Boolean = true) = Tmdb.personCredits(987654321, "Test", director) { url ->
            val tag = url.substringAfter("&language=", "default")
            calls.add(tag)
            if (tag == "default") english else local
        }
        try {
            Locale.setDefault(Locale.GERMANY)
            val kept = card("Amélie", "2001")
            val translated = card("Die fabelhafte Welt der Amélie", "2001")
            val cards = listOf(kept, translated, card("Amélie Again"), card("Other"),
                card("Amélie", "2020"), card("Amélie", "2001", "series"))
            assertEquals(listOf(translated), filmography(cards, "", parsePersonCredits(local, true)))
            repeat(2) { assertEquals(listOf(kept, translated), filmography(cards, "", lookup())) }
            assertEquals(listOf("other"), lookup(false).map { it.title })
            Locale.setDefault(Locale.FRANCE)
            assertEquals(listOf(kept, translated), filmography(cards, "", lookup()))
            Locale.setDefault(Locale.US)
            assertEquals(listOf(kept), filmography(cards, "", lookup()))
            assertEquals(listOf("de-DE", "default", "de-DE", "fr-FR"), calls)
        } finally { Locale.setDefault(original) }
    }

    @Test fun failedEnglishLookupLeavesNoPartialRow() {
        val original = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            var calls = 0
            fun lookup() = Tmdb.personCredits(987654322, "Test", false) {
                if (++calls == 2) throw HttpError(503)
                JSONObject("""{"cast":[{"media_type":"movie","title":"Film"}]}""")
            }
            assertTrue(runCatching { lookup() }.exceptionOrNull() is HttpError)
            assertEquals(1, lookup().size)
            assertEquals(4, calls)
        } finally { Locale.setDefault(original) }
    }

    @Test fun limitAppliesAfterFiltering() {
        val cards = (1..20).map { card("Film $it") }
        val credits = cards.map { PersonCredit(it.name.lowercase(), it.type, null) }.toSet()
        assertEquals(cards.take(16), filmography(listOf(card("Noise")) + cards, "", credits))
    }

    @Test fun nameFallbackDeclinesSubstringAndAmbiguousPeople() {
        val people = JSONObject("""{"results":[{"id":1,"name":"John Carpenter"},{"id":2,"name":"John Carpenter"}]}""")
        assertNull(matchingPersonId(people, "John Carpenter"))
        people.getJSONArray("results").remove(1)
        assertNull(matchingPersonId(people, "John"))
        assertEquals(1, matchingPersonId(people, "john carpenter"))
    }

    @Test(expected = JSONException::class) fun lookupErrorIsDifferentFromEmptyCredits() {
        assertTrue(parsePersonCredits(JSONObject("""{"cast":[]}"""), false).isEmpty())
        parsePersonCredits(JSONObject("""{"success":false}"""), false)
    }

    @Test
    fun castChipLabelOmitsDirPrefix() {
        val dir = CastMember("Denis Villeneuve", character = "Director", role = "director")
        val actor = CastMember("Timothée Chalamet", character = "Paul Atreides")
        assertEquals("Denis Villeneuve", castChipLabel(dir))
        assertEquals("Timothée Chalamet", castChipLabel(actor))
    }

    @Test
    fun heroCastPreviewCapsDirectorsAtOneAndPrioritizesLeadActors() {
        val dir1 = CastMember("Vince Gilligan", character = "Director", role = "director")
        val dir2 = CastMember("Peter Gould", character = "Director", role = "director")
        val dir3 = CastMember("Michelle MacLaren", character = "Director", role = "director")
        val actor1 = CastMember("Bryan Cranston", character = "Walter White")
        val actor2 = CastMember("Aaron Paul", character = "Jesse Pinkman")
        val actor3 = CastMember("Anna Gunn", character = "Skyler White")

        val preview = heroCastPreview(listOf(dir1, dir2, dir3, actor1, actor2, actor3), maxCount = 3)
        assertEquals(listOf("Vince Gilligan", "Bryan Cranston", "Aaron Paul"), preview.map { it.name })
    }

    @Test
    fun castNameBreaksOnlyBetweenWords() {
        assertFalse(splitsWord("Chris Hemsworth", 6)) // "Chris " / "Hemsworth"
        assertTrue(splitsWord("Chris Hemsworth", 9)) // "Chris Hem" / "sworth"
        assertFalse(splitsWord("Rosie Huntington-Whiteley", 17)) // "…Huntington-" / "Whiteley"
        assertFalse(splitsWord("Awkwafina", 9)) // one line
    }

    @Test
    fun searchAndListCastKeepTheSameCentresAndGuttersAtLarge() {
        for (density in listOf(2f, 2.3f)) { // 1080p, Text and Poster Size 100% and 115%
            fun px(dp: Int) = (dp * density).toInt()
            val step = px(SearchLayout.CAST_STEP)
            val face = px(SearchLayout.CAST_FACE)
            val name = px(SearchLayout.CAST_NAME)
            val first = px(SearchLayout.SIDE) - px(SearchLayout.CAST_INSET)
            assertEquals(px(SearchLayout.SIDE), first + (step - face) / 2)
            assertEquals(px(56), step)
            assertTrue(step - face >= px(12))
            assertEquals(step - px(6), name) // retain all the room formerly available with end padding
            assertEquals(3 * density, (name - face) / 2f, 0.5f)
        }
    }

    @Test
    fun longHeroNamesFitTheCaptionInsteadOfChangingThePitch() {
        // Inter Medium advances in em, rounded up, for the wider of two whole-word lines.
        val widths = mapOf("Robert Downey Jr." to 5.5f, "Chris Hemsworth" to 5.6f,
            "Mary Elizabeth Winstead" to 7.1f, "Joseph Gordon-Levitt" to 6.7f, "Zendaya" to 4.2f)
        for (scale in listOf(1f, 1.15f)) {
            val fits = { name: String, size: Float -> widths.getValue(name) * size <= SearchLayout.CAST_NAME }
            val size = sharedNameSize(widths.keys.toList(), 11f * scale, fits)
            assertTrue(widths.keys.all { fits(it, size) })
            assertFalse(fits("Mary Elizabeth Winstead", size / 0.95f))
        }
    }

    @Test
    fun castNamesShareTheLargestSizeAtWhichEveryNameIsWhole() {
        // One "px" per letter at size 10, a 10 px line: "Castellaneta" (12) needs 8.33 or less, and every name gets it.
        val whole = { name: String, size: Float -> name.split(' ').all { it.length * size / 10f <= 10f } }
        val size = sharedNameSize(listOf("Dan Castellaneta", "Nancy Cartwright"), 10f, whole)
        assertTrue(size <= 10f * 10f / 12f && size > 10f * 10f / 12f * 0.95f)
        assertEquals(10f, sharedNameSize(listOf("Adam Shankman", "Chris Pine"), 10f, whole))
    }
}
