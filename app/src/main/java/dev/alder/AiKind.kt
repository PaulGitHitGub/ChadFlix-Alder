package dev.alder

import java.text.Normalizer
import java.util.Locale

/** Ask AI's Movies · Shows · Auto switch, in its order. [type]: the catalogs' Stremio type; Auto asks every catalog. */
internal enum class AiKind(val type: String?, val label: Int) {
    MOVIES("movie", R.string.tab_movies), SHOWS("series", R.string.tab_shows), AUTO(null, R.string.ai_auto)
}

/**
 * The words that name a kind in the app's language, from its string arrays (each item one idea, its forms split by "|"; a
 * form starting "^" counts only as the prompt's first words). The rules, in order of the prompt:
 * - [shows] and [movies] name a kind; [hints] ("season", "episodes") count only when no other word names one, or when
 *   [or] joins them to one ("movies or episodes").
 * - [ignore] names nothing: "show me", a leading "show" ("show something scary"), "holiday season".
 * - [not] before a kind means the other kind ("no movies", "anything but series"). Between them may come [skip] words
 *   ("I don't want to watch a movie"), and after one of [articles] up to two others ("anything but a comedy series"),
 *   though a kind reached past other words counts as weakly as a hint ("a movie, not a scary movie" is Movies); any other
 *   word ends the "not" ("not too scary movies" stays Movies). [notAfter] after a kind means the other kind.
 * - The request's object wins: once a kind is named, what follows [like] (a title: "like", "similar to") or [topic] (a
 *   subject: "about", "with") doesn't count ("a show about a movie star", "movies like The Truman Show"). [or] before
 *   another kind starts a new request: straight before it after a title ("movies like Alien and shows like Dark", but
 *   "movies like Fast and Furious series" stays Movies), or past one other word after a subject ("movies about space or
 *   comedy shows").
 */
internal class AiKindWords(shows: List<String>, hints: List<String>, movies: List<String>, ignore: List<String>,
                           not: List<String>, notAfter: List<String>, articles: List<String>, skip: List<String>,
                           like: List<String>, topic: List<String>, or: List<String>) {
    private enum class Role { SHOWS, HINT, MOVIES, IGNORE, NOT, NOT_AFTER, ARTICLE, SKIP, LIKE, TOPIC, OR }
    private class Phrase(val words: List<String>, val role: Role, val first: Boolean)
    private class Hit(var kind: AiKind, val weak: Boolean, var joined: Boolean, val end: Int)

    private val phrases = listOf(Role.SHOWS to shows, Role.HINT to hints, Role.MOVIES to movies, Role.IGNORE to ignore,
        Role.NOT to not, Role.NOT_AFTER to notAfter, Role.ARTICLE to articles, Role.SKIP to skip, Role.LIKE to like, Role.TOPIC to topic, Role.OR to or)
        .flatMap { (role, items) -> items.flatMap { it.split('|') }.map { Phrase(words(it), role, it.startsWith("^")) } }
        .filter { it.words.isNotEmpty() }
        // The longest first ("tv movie" before "movie", "film series" before "series"); at a length, a "^" form first.
        .sortedWith(compareByDescending<Phrase> { it.words.size }.thenByDescending { it.first })

    private fun List<String>.has(p: Phrase, at: Int) = p.words.size <= size - at && p.words.indices.all { this[at + it] == p.words[it] }

    /** The phrase at [at]: a leading "show" stays a noun when a [like] or [topic] word follows it ("show about dragons"). */
    private fun phraseAt(tokens: List<String>, at: Int) = phrases.firstOrNull { p ->
        (!p.first || at == 0) && tokens.has(p, at) && !(p.first && p.role == Role.IGNORE &&
            phrases.any { (it.role == Role.TOPIC || it.role == Role.LIKE) && tokens.has(it, at + p.words.size) })
    }

    /** MOVIES or SHOWS when the words ask for one kind, AUTO when they name both, null when they name neither. */
    fun kindOf(prompt: String): AiKind? {
        val tokens = words(prompt)
        val asked = mutableListOf<Hit>() // the request's own kind words; those in its subject or a title don't count
        var topicSeen = false
        var inSubject = false
        var titled = false // the subject is a title
        var negated = false
        var loose = 0 // other words a "not" may still pass, after an article
        var passed = false // a "not" passed another word
        var joined = false // an "and" or "or" waiting for a kind
        var reach = 0 // other words it may still pass, after a subject
        var last: Hit? = null
        var i = 0
        while (i < tokens.size) {
            val p = phraseAt(tokens, i)
            if (p == null) {
                if (negated && loose > 0) { loose--; passed = true } else negated = false
                if (joined && reach > 0) reach-- else joined = false
                i++
                continue
            }
            val start = i
            i += p.words.size
            when (p.role) {
                Role.NOT -> { negated = true; loose = 0; passed = false }
                Role.ARTICLE -> if (negated) loose = 2
                Role.SKIP -> {}
                Role.OR -> { joined = true; reach = if (inSubject && !titled) 1 else 0; negated = false }
                Role.NOT_AFTER -> last?.takeIf { it.end == start }?.let { it.kind = other(it.kind) }
                Role.LIKE, Role.TOPIC -> {
                    if (p.role == Role.TOPIC) topicSeen = true
                    if (asked.isNotEmpty()) { inSubject = true; titled = p.role == Role.LIKE }
                    negated = false
                    joined = false
                }
                Role.IGNORE -> { negated = false; joined = false }
                else -> {
                    val kind = if ((p.role == Role.MOVIES) != negated) AiKind.MOVIES else AiKind.SHOWS
                    val hit = Hit(kind, p.role == Role.HINT || negated && passed, joined, i)
                    if (joined) { inSubject = false; last?.joined = true }
                    // Bare TV can be the subject ("about the history of television") without a format request.
                    val tvTopic = topicSeen && (asked.isEmpty() || !joined) && p.words.size == 1 && (tokens[start] == "tv" || tokens[start] == "television")
                    if (!inSubject && !tvTopic) asked += hit
                    last = hit
                    negated = false
                    joined = false
                }
            }
        }
        val kinds = asked.filter { !it.weak || it.joined }.ifEmpty { asked }.map { it.kind }.toSet()
        return if (kinds.size > 1) AiKind.AUTO else kinds.firstOrNull()
    }

    private fun other(kind: AiKind) = if (kind == AiKind.MOVIES) AiKind.SHOWS else AiKind.MOVIES

    companion object {
        /**
         * Lower case; Latin accents and Arabic vowel marks dropped (the remote keyboard has none: "peliculas" is "películas");
         * anything but letters, marks and digits splits words: "isn't" is "isn t", "d'épisodes" is "d épisodes".
         */
        fun words(text: String) = Normalizer.normalize(Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("[\\u0300-\\u036f\\u064b-\\u065f\\u0670]"), ""), Normalizer.Form.NFC).lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

        fun of(c: android.content.Context) = c.resources.let { r ->
            fun list(id: Int) = r.getStringArray(id).toList()
            AiKindWords(list(R.array.ai_words_shows), list(R.array.ai_words_show_hints), list(R.array.ai_words_movies),
                list(R.array.ai_words_ignore), list(R.array.ai_words_not), list(R.array.ai_words_not_after),
                list(R.array.ai_words_articles), list(R.array.ai_words_skip), list(R.array.ai_words_like),
                list(R.array.ai_words_topic), list(R.array.ai_words_or))
        }
    }
}
