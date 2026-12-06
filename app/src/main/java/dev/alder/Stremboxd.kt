package dev.alder

import java.net.URI
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Stremboxd's catalog wire formats. Unrecognised text stays on the ordinary film path. */
internal object Stremboxd {
    const val FRIENDS = "letterboxd-friends"
    const val DIARY = "letterboxd-diary"
    fun installed(id: String) = id == "community.stremboxd"
    fun expired(id: String) = id == "letterboxd-session-expired"
    fun variant(id: String) = id.substringAfterLast("--", "") in variants
    private val variants = setOf("shuffle", "not-watched", "popular", "rating")
    /** A list's sort orders, from its one `genre` extra's [options]; its genres and decades, and anything new, aren't sorts. */
    fun sorts(options: List<String>) = options.filter { it in sortNames }
    private val sortNames = setOf("Recently Added", "Oldest Added", "Film Name", "Release Date (Newest)", "Release Date (Oldest)",
        "Average Rating (High)", "Average Rating (Low)", "Popularity", "Popularity (Week)", "Popularity (Month)", "Shortest",
        "Longest", "Shuffle")

    data class Poster(val picture: String, val score: String?, val by: String?, val wrapper: String)
    private val score = Regex("""(?:0\.[5-9]|[1-4](?:\.\d)?|5(?:\.0)?)""")
    fun poster(url: String?, diary: Boolean = false): Poster? = runCatching {
        val wrapper = URI(url ?: return null)
        if (wrapper.path != "/poster" || wrapper.host == null || wrapper.scheme !in listOf("https", "http")) return null
        val fields = wrapper.rawQuery?.split('&')?.associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        } ?: return null
        val picture = fields["url"] ?: return null
        val inner = URI(picture)
        if (inner.host == null || inner.scheme !in listOf("https", "http")) return null
        Poster(picture, if (diary) null else fields["rating"]?.takeIf(score::matches), fields["by"]?.ifBlank { null }, url)
    }.getOrNull()

    // A cold personal catalog can briefly return an empty page. Keep the last non-empty answer across launches.
    fun firstPage(url: String, body: String, page: org.json.JSONArray, genre: String? = null): org.json.JSONArray {
        if (page.length() == 0) {
            val saved = Http.savedAnswer(url)?.let { runCatching { org.json.JSONObject(it).getJSONArray("metas") }.getOrNull() } ?: return page
            if (saved.objects().any { !expired(it.optString("id")) }) return saved
            if (genre in sortNames) return page // an empty sort must never replace its saved answer
        }
        Http.keep(url, null, body)
        return page
    }

    /**
     * Stremboxd ends a ranked list's synopsis with the rank ("…\n#1"), or sends just the rank when it has none. The grid
     * already shows the order, so the rank goes: the plot keeps all its lines, and one cut short ("…") still ends in "…".
     */
    fun plot(description: String) = description.replace(rank, "").takeIf { it.isNotBlank() }
    private val rank = Regex("""(^|\s+)#\d+\s*$""")

    enum class Action { RATED, WATCHED, LIKED, WATCHLIST }
    data class Activity(val name: String?, val action: Action?, val stars: String?, val liked: Boolean,
                        val day: Long?, val review: String?) {
        fun isNew(visitDay: Long) = visitDay > 0 && day != null && day >= visitDay
    }

    // The wire carries a local day, not an event time. Compute the boundary once when entering the tab.
    fun visitDay(time: Long): Long = if (time <= 0) 0 else Calendar.getInstance().apply {
        timeInMillis = time
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private val blockBreak = Regex("""</?(?:br|p|blockquote)\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val markup = Regex("""</?[A-Za-z][^>]*>""")
    private val spaces = Regex("""\s+""")
    private const val REVIEW_LIMIT = 200
    private fun reviewText(value: String): String? {
        val plain = value.replace(blockBreak, " ").replace(markup, "").replace("&nbsp;", " ").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
            .replace(spaces, " ").trim()
        if (plain.length <= REVIEW_LIMIT) return plain.ifBlank { null }
        return plain.take(REVIEW_LIMIT - 1).trimEnd { it.isWhitespace() || it.isHighSurrogate() } + "…"
    }

    private const val STARS = "(?:★{1,5}|★{0,4}½)"
    private const val DATE = "(?:\\d{4}-\\d{2}-\\d{2}|\\d{1,2} [A-Z][a-z]{2} \\d{4})"
    private val friend = Regex("""(?:(Liked) )?(?:(Rated ($STARS)|Activity|Watched|Added to watchlist) )?by (.+?)(?: on ($DATE))?""")
    private val diary = Regex("""(?:(♥ Liked)(?: · |$))?(?:My rating ($STARS)(?: · |$))?($DATE)?""")

    fun activity(catalog: String, description: String?): Activity? {
        if (catalog != FRIENDS && catalog != DIARY) return null
        val text = description?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val header = text.substringBefore('\n').trim()
        val tail = text.substringAfter('\n', "").trim()
        val reviewOnly = catalog == DIARY && (text.startsWith('"') || text.startsWith('“'))
        val quote = if (reviewOnly) text else tail
        val review = if (quote.isEmpty()) null else {
            val close = when (quote.first()) { '"' -> '"'; '“' -> '”'; else -> return null }
            if (quote.length < 2 || quote.last() != close) return null
            reviewText(quote.substring(1, quote.length - 1))
        }
        val own = catalog == DIARY
        val match = (if (own) diary.matchEntire(if (reviewOnly) "" else header) else friend.matchEntire(header)) ?: return null
        val liked = match.groupValues[1].isNotEmpty()
        val stars = match.groups[if (own) 2 else 3]?.value
        val name = if (own) null else match.groupValues[4].trim().ifEmpty { return null }
        val date = match.groups[if (own) 3 else 5]?.value
        val day = date?.let {
            val format = SimpleDateFormat(if ('-' in it) "yyyy-MM-dd" else "d MMM yyyy", Locale.ENGLISH)
            format.isLenient = false
            runCatching { format.parse(it)?.time }.getOrNull() ?: return null
        }
        if (own && !liked && stars == null && day == null && review == null) return null
        val action = when {
            !own && match.groupValues[2] == "Activity" -> null
            stars != null -> Action.RATED
            liked -> Action.LIKED
            !own && match.groupValues[2] == "Added to watchlist" -> Action.WATCHLIST
            else -> Action.WATCHED
        }
        return Activity(name, action, stars, liked, day, review)
    }
}
