package dev.alder

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Ask AI's kind from the words, with the English lists as shipped (aifilter-20261216's rules). */
class AiKindTest {
    private val words = run {
        val res = File("src/main/res").takeIf { it.exists() } ?: File("app/src/main/res")
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "values/strings.xml")).documentElement
        val arrays = root.getElementsByTagName("string-array").let { nodes ->
            (0 until nodes.length).map { nodes.item(it) as Element }.associate { a ->
                val items = a.getElementsByTagName("item")
                a.getAttribute("name") to (0 until items.length).map { items.item(it).textContent.replace("\\'", "'") }
            }
        }
        fun list(name: String) = arrays.getValue(name)
        AiKindWords(list("ai_words_shows"), list("ai_words_show_hints"), list("ai_words_movies"), list("ai_words_ignore"),
            list("ai_words_not"), list("ai_words_skip"), list("ai_words_like"))
    }

    private fun check(kind: AiKind?, vararg prompts: String) = prompts.forEach { assertEquals(it, kind, words.kindOf(it)) }

    @Test fun showWords() = check(AiKind.SHOWS,
        "a TV show about dragons", "TV shows set in space", "shows like Dark", "a series about chefs", "one season only",
        "short episodes", "a 90s sitcom", "a miniseries about a heist", "a docuseries on cults", "anime series with mechs",
        "the best show of 2020", "Show me a show about lawyers", "an HBO mini-series", "a docu-series")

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
}
