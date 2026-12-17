package dev.alder

import java.text.Normalizer
import java.util.Locale

/** Ask AI's Movies · Shows · Auto switch, in its order. [type]: the catalogs' Stremio type; Auto asks every catalog. */
internal enum class AiKind(val type: String?, val label: Int) {
    MOVIES("movie", R.string.tab_movies), SHOWS("series", R.string.tab_shows), AUTO(null, R.string.ai_auto)
}

/**
 * The words that name a kind in the app's language, from its string arrays: each item one idea, its forms split by "|".
 * [shows] and [movies] decide; [hints] ("season", "episodes") count only when neither does; [ignore] ("show me") names
 * nothing; [not] ("no", "anything but") followed by a kind, past any of [skip] ("a", "the"), means the other kind; after
 * [like], a kind already asked for makes the rest a title's words ("movies like The Truman Show").
 */
internal class AiKindWords(shows: List<String>, hints: List<String>, movies: List<String>, ignore: List<String>,
                           not: List<String>, skip: List<String>, like: List<String>) {
    private enum class Role { SHOWS, HINT, MOVIES, IGNORE, NOT, SKIP, LIKE }
    private val phrases = listOf(Role.SHOWS to shows, Role.HINT to hints, Role.MOVIES to movies, Role.IGNORE to ignore,
        Role.NOT to not, Role.SKIP to skip, Role.LIKE to like)
        .flatMap { (role, items) -> items.flatMap { it.split('|') }.map { words(it) to role } }
        .filter { it.first.isNotEmpty() }
        .sortedByDescending { it.first.size } // the longest first: "tv movie" before "movie", "film series" before "series"

    /** MOVIES or SHOWS when the words ask for one kind, AUTO when they name both, null when they name neither. */
    fun kindOf(prompt: String): AiKind? {
        val tokens = words(prompt)
        class Hit(val kind: AiKind, val weak: Boolean)
        val before = mutableListOf<Hit>()
        val after = mutableListOf<Hit>()
        var liked = false
        var negated = false
        var i = 0
        while (i < tokens.size) {
            val match = phrases.firstOrNull { (p, _) -> p.size <= tokens.size - i && p.indices.all { tokens[i + it] == p[it] } }
            if (match == null) { negated = false; i++; continue }
            val (p, role) = match
            i += p.size
            when (role) {
                Role.NOT -> { negated = true; continue }
                Role.SKIP -> continue // keeps a "not" waiting: "not a show"
                Role.LIKE -> liked = true
                Role.IGNORE -> {}
                else -> {
                    val kind = if ((role == Role.MOVIES) != negated) AiKind.MOVIES else AiKind.SHOWS
                    (if (liked) after else before) += Hit(kind, role == Role.HINT)
                }
            }
            negated = false
        }
        val hits = before.ifEmpty { after }
        val kinds = hits.filter { !it.weak }.ifEmpty { hits }.map { it.kind }.toSet()
        return if (kinds.size > 1) AiKind.AUTO else kinds.firstOrNull()
    }

    companion object {
        /** Lower case, accents composed; anything but letters, marks and digits splits words: "isn't" as "isn t", "d'épisodes" as "d épisodes". */
        fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC).lowercase(Locale.ROOT)
            .split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }

        fun of(c: android.content.Context) = c.resources.let { r ->
            fun list(id: Int) = r.getStringArray(id).toList()
            AiKindWords(list(R.array.ai_words_shows), list(R.array.ai_words_show_hints), list(R.array.ai_words_movies),
                list(R.array.ai_words_ignore), list(R.array.ai_words_not), list(R.array.ai_words_skip), list(R.array.ai_words_like))
        }
    }
}
