package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Ask AI's kind from the words, with the English lists as shipped (aifilter-20261216's rules). */
class AiKindTest {
    private fun words(folder: String): AiKindWords {
        val res = File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$folder/strings.xml")).documentElement
        val arrays = root.getElementsByTagName("string-array").let { nodes ->
            (0 until nodes.length).map { nodes.item(it) as Element }.associate { a ->
                val items = a.getElementsByTagName("item")
                a.getAttribute("name") to (0 until items.length).map { items.item(it).textContent.replace("\\'", "'") }
            }
        }
        fun list(name: String) = arrays.getValue(name)
        return AiKindWords(list("ai_words_shows"), list("ai_words_show_hints"), list("ai_words_movies"), list("ai_words_ignore"),
            list("ai_words_not"), list("ai_words_not_after"), list("ai_words_articles"), list("ai_words_skip"),
            list("ai_words_like"), list("ai_words_topic"), list("ai_words_or"))
    }

    private val words = words("values")

    private fun check(kind: AiKind?, vararg prompts: String) = prompts.forEach { assertEquals(it, kind, words.kindOf(it)) }

    @Test fun showWords() = check(AiKind.SHOWS,
        "a TV show about dragons", "TV shows set in space", "shows like Dark", "a series about chefs", "one season only",
        "short episodes", "a 90s sitcom", "a miniseries about a heist", "a docuseries on cults", "anime series with mechs",
        "the best show of 2020", "Show me a show about lawyers", "an HBO mini-series", "a docu-series")

    @Test fun standaloneTvNamesShowsUnlessPartOfAMoviePhrase() {
        check(AiKind.SHOWS, "TV", "television", "show me some TV", "show me some television")
        check(null, "show me something funny", "show me something on Apple TV+", "something on Google TV")
        check(AiKind.MOVIES, "TV movie", "television movie", "TV films", "television film", "show me movies on Apple TV")
        check(AiKind.SHOWS, "TV shows on Apple TV+", "TV about space", "something with three seasons")
        check(null, "show me something about TV repair", "a documentary about the history of television",
            "a documentary about radio and TV history", "a documentary on the history of television")
        check(AiKind.SHOWS, "I would like to watch some TV", "I’d like to watch some television")
        check(AiKind.AUTO, "movies or TV about space")
    }

    @Test fun movieWords() = check(AiKind.MOVIES,
        "a movie about grief", "movies from the 80s", "a film like Heat", "foreign films", "a feel-good flick",
        "a TV movie for Christmas", "TV movies", "a film series to binge", "a movie series like Bourne",
        "spooky season movies", "a film with ten-minute episodes of dialogue")

    @Test fun showMeIsAVerb() = check(null,
        "show me something scary", "Show us a mood piece", "show me", "SHOW ME what you've got")

    @Test fun bothKindsNamedSearchBoth() = check(AiKind.AUTO,
        "movies and shows about space", "films or series about lawyers", "a movie or a TV show", "shows and films like Alien",
        "movie or sitcom, anything funny")

    @Test fun negativesMeanTheOtherKind() {
        check(AiKind.MOVIES, "not a TV show", "anything but series", "no shows, something short", "not a series, a mystery",
            "rather than a show, something under 2 hours", "isn't a show", "without any episodes")
        check(AiKind.SHOWS, "no movies", "not a movie", "anything but a film", "instead of a movie, something long",
            "no film", "I don't want a movie")
        // "Not" next to other words negates nothing.
        check(AiKind.MOVIES, "not too scary movies", "movies, no sequels", "movies that are not long")
    }

    @Test fun titlesKeepTheKindAskedFor() {
        check(AiKind.MOVIES, "movies like Breaking Bad", "movies like The Truman Show", "films similar to The Office series")
        check(AiKind.SHOWS, "shows like Inception", "series like The Movie", "a show such as Movie 43")
        // No kind before "like": the words after it still count.
        check(AiKind.SHOWS, "I'd like a show about chefs")
        check(null, "something like Breaking Bad", "like Inception but darker")
    }

    @Test fun genreWordsAloneNameNoKind() = check(null,
        "anime", "a documentary about whales", "cartoons from my childhood", "a Christmas special", "slow-burn sci-fi",
        "", "   ", "!!!", "a showcase of heists", "the moviegoer's favourites")

    @Test fun tryAskingExamplesFollowTheSameRules() {
        check(null, "Slow-Burn Sci-Fi About Grief", "Cozy British Mysteries from the 90s")
        check(AiKind.MOVIES, "Heist Movies Where the Plan Goes Wrong")
        check(AiKind.SHOWS, "Animated Shows for Adults Like Arcane")
    }

    /** Voice gives lower case without punctuation; typing may use capitals, curly quotes and dashes: the same answer. */
    @Test fun typedAndSaidAgree() {
        check(AiKind.SHOWS, "a tv show about dragons", "A TV Show About Dragons.", "A TV-show — about dragons?")
        check(AiKind.MOVIES, "it isn’t a tv show", "it isn't a tv show", "IT ISN'T A TV SHOW!")
        check(AiKind.MOVIES, "SÉRIE B MOVIES") // other scripts' letters don't trip the split
    }

    // Fix 1: every phrase review-astra.md and review-fable.md list.

    @Test fun showAsAVerbAtTheStartNamesNothing() {
        check(null, "show something funny", "show something scary", "Please show something new", "can you show anything good")
        check(AiKind.MOVIES, "show movies about space", "show some horror films")
        check(AiKind.SHOWS, "Show about dragons", "show with dragons")
    }

    @Test fun theRequestsObjectWinsOverItsSubject() {
        check(AiKind.SHOWS, "a show about a movie star", "a series about making a film")
        check(AiKind.MOVIES, "a movie about a TV show host", "I'd like movies like The Truman Show", "movies like The Truman Show")
        check(AiKind.AUTO, "movies like Alien and shows like Dark", "movies like Inception and shows like Dark",
            "movies about space and shows about lawyers")
        check(AiKind.MOVIES, "movies like Fast and Furious series") // "and" only starts a new request straight before a kind
    }

    @Test fun negativesReachPastFillerWords() {
        check(AiKind.SHOWS, "I don't want to watch a movie", "I do not want a movie", "no more movies", "not in the mood for a movie",
            "i dont want movies", "I don't want movies", "I don’t want movies")
        check(AiKind.MOVIES, "not another TV show", "no television shows", "anything but a comedy series")
        check(AiKind.MOVIES, "not too scary movies") // no article: the next other word ends the "not"
        check(AiKind.SHOWS, "a movie? no thanks")
    }

    @Test fun seasonsOfTheYearAreNotShows() {
        check(null, "something cozy for the holiday season", "a scary one for spooky season")
        check(AiKind.MOVIES, "spooky season movies", "holiday season films")
    }

    @Test fun anExplicitAlternativeKeepsBoth() {
        check(AiKind.AUTO, "movies or episodes", "short episodes or a film")
        check(AiKind.MOVIES, "a film with ten-minute episodes of dialogue")
    }

    /** Known limits, kept visible: a bare title with a kind word, and a "not" before two kinds. */
    @Test fun knownLimits() {
        check(AiKind.SHOWS, "the truman show", "star wars episode 4", "not a movie or a show", "rocky horror picture show",
            "the harry potter series")
    }

    /** Only English is checked by the owner's rule; these are the reviewers' probes of the other lists. */
    @Test fun otherLanguagesReviewersProbed() {
        val es = words("values-es")
        for (p in listOf("peliculas", "películas", "serie de películas", "una movie de miedo")) assertEquals(p, AiKind.MOVIES, es.kindOf(p))
        assertEquals(AiKind.MOVIES, words("values-fr").kindOf("série de films"))
        assertEquals(AiKind.MOVIES, words("values-pt").kindOf("série de filmes"))
        assertEquals(AiKind.SHOWS, words("values-hi").kindOf("फ़िल्में नहीं"))
        assertEquals(AiKind.MOVIES, words("values-hi").kindOf("डरावनी movie"))
        assertEquals(AiKind.MOVIES, words("values-ar").kindOf("movie مخيف"))
        assertEquals(AiKind.SHOWS, words("values-de").kindOf("keine Filme"))
    }

    // Fix 2: recheck-astra.md NEW 4 and 5, recheck-fable.md NEW 1.

    @Test fun frenchOrIsTheConjunctionInEitherOrder() {
        val fr = words("values-fr")
        for (p in listOf("films ou séries", "séries ou films", "des films ou des series")) assertEquals(p, AiKind.AUTO, fr.kindOf(p))
    }

    @Test fun aModifierAfterOrStillNamesASecondKind() {
        check(AiKind.AUTO, "movies about space or comedy shows", "series with dragons or fantasy movies")
        check(AiKind.MOVIES, "movies like Fast and Furious series") // after a title, only straight before a kind
        check(AiKind.SHOWS, "a show about a movie star and his dog")
    }

    @Test fun aKindReachedPastOtherWordsIsWeak() {
        check(AiKind.MOVIES, "a movie, not a scary movie", "anything but a comedy series", "a funny movie, not a kids movie")
        check(AiKind.SHOWS, "not a kids movie") // alone, still the other kind
    }
}
