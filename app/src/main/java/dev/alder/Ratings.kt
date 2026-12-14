package dev.alder

import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

const val LETTERBOXD = "Letterboxd"
const val ROTTEN = "RT"

/**
 * Letterboxd's average for a film, "3.9" out of 5, from MDBList's ratings. `score` is 0–100 on every MDBList endpoint;
 * `value` is Letterboxd's own 0–5 on the single-title one but 0–10 on the batch one, so it's used only when it agrees.
 */
internal fun parseLetterboxd(json: JSONObject): String? {
    val r = json.optJSONArray("ratings").objects().firstOrNull { it.optString("source") == "letterboxd" } ?: return null
    val score = r.optDouble("score").takeIf { !it.isNaN() && it > 0 } ?: return null
    val stars = r.optDouble("value").takeIf { it in 0.0..5.0 && Math.abs(it * 20 - score) <= 2 } ?: (score / 20)
    return String.format(Locale.US, "%.1f", stars)
}

/** Rotten Tomatoes' critics score, "92%", from MDBList's ratings ("tomatoes"; `score` is the percentage). */
internal fun parseTomatoes(json: JSONObject): String? {
    val r = json.optJSONArray("ratings").objects().firstOrNull { it.optString("source") == "tomatoes" } ?: return null
    val score = r.optDouble("score").takeIf { !it.isNaN() && it > 0 } ?: return null
    return "${Math.round(score)}%"
}

/** MDBList's sources worth showing, by source name ("tomatoes", "letterboxd"); a source it has nothing for is left out. */
internal fun parseRatings(json: JSONObject): Map<String, String> =
    listOfNotNull(parseTomatoes(json)?.let { "tomatoes" to it }, parseLetterboxd(json)?.let { "letterboxd" to it }).toMap()

/**
 * The ratings to show, in order, for Settings → Ratings ("imdb", "letterboxd", "both"); IMDb stands in for a missing
 * Letterboxd. "both" adds Rotten Tomatoes between them when [tomatoes] is known (title pages only).
 */
internal fun shownRatings(pick: String, imdb: String?, letterboxd: String?, tomatoes: String? = null): List<Pair<String, String>> {
    val i = imdb?.takeIf { it.isNotBlank() }?.let { "IMDb" to it }
    val l = letterboxd?.let { LETTERBOXD to it }
    val t = tomatoes?.let { ROTTEN to it }
    return when (pick) {
        "letterboxd" -> listOfNotNull(l ?: i)
        "both" -> listOfNotNull(i, t, l)
        else -> listOfNotNull(i)
    }
}

// An empty map is a title MDBList has nothing for, or a request that failed (asked again next start).
private val ratingsCache = ConcurrentHashMap<String, Map<String, String>>()

/** What's known without the network: this session's answer, or null when it has to be asked. */
internal fun knownRatings(imdbId: String): Map<String, String>? = ratingsCache[imdbId]?.ifEmpty { null }

internal fun knownLetterboxd(imdbId: String): String? = knownRatings(imdbId)?.get("letterboxd")

internal fun forgetLetterboxd() = ratingsCache.clear()

private const val DAY_MS = 24L * 60 * 60 * 1000
internal const val RATINGS_KEEP_MS = 7 * DAY_MS // a saved answer with scores, off the title page
internal const val RATINGS_EMPTY_KEEP_MS = DAY_MS // a saved answer without any: MDBList may have them by now
internal const val RATINGS_TITLE_PAGE_MS = DAY_MS // the title page asks again once its copy is a day old

/**
 * Whether a saved MDBList answer [ageMs] old (null: none saved) is asked again. The title page: after a day. Elsewhere a copy with
 * scores after a week, one without any after a day, so a title first asked before MDBList had its scores doesn't stay empty.
 */
internal fun ratingsStale(ageMs: Long?, hasScores: Boolean, titlePage: Boolean): Boolean =
    ageMs == null || ageMs >= if (titlePage) RATINGS_TITLE_PAGE_MS else if (hasScores) RATINGS_KEEP_MS else RATINGS_EMPTY_KEEP_MS

/** A stale saved copy's refresh: one at a time, each title once, never waited on. */
private val ratingsRefresher = java.util.concurrent.Executors.newSingleThreadExecutor()
private val refreshing: MutableSet<String> = java.util.Collections.newSetFromMap(ConcurrentHashMap())

/** Why an MDBList request failed, for the log: the HTTP status, "web page", or the error's kind (and its cause's). Never a
 *  message: those can carry the URL, and with it the viewer's API key. */
internal fun mdbListFailure(error: Throwable): String = when (error) {
    is HttpError -> "HTTP ${error.code}"
    is WebPageAnswer -> "web page"
    else -> error.javaClass.simpleName + (error.cause?.let { " (${it.javaClass.simpleName})" }.orEmpty())
}

/** MDBList's own error in an answer without ratings ("Invalid API key!"), at most 80 characters, with [apiKey] taken out. */
internal fun mdbListRefusal(raw: String, apiKey: String): String =
    (runCatching { JSONObject(raw).optString("error") }.getOrNull().orEmpty().ifEmpty { "no ratings in the answer" })
        .let { if (apiKey.isBlank()) it else it.replace(apiKey, "…") }.take(80)

private fun askMdbList(imdbId: String, url: String, apiKey: String): String? =
    runCatching { Http.get(url, keep = true, timeoutMs = 5_000, strict = true) }
        .onFailure { android.util.Log.w("Alder", "MDBList ratings for $imdbId failed: ${mdbListFailure(it)}") }
        .onSuccess { if (answeredRatings(it) == null) android.util.Log.w("Alder", "MDBList ratings for $imdbId refused: ${mdbListRefusal(it, apiKey)}") }
        .getOrNull()

/** MDBList's answer read, or null when [raw] is no answer (an error body). */
private fun answeredRatings(raw: String?): Map<String, String>? =
    raw?.let { runCatching { JSONObject(it) }.getOrNull() }?.takeIf { it.has("ratings") }?.let { runCatching { parseRatings(it) }.getOrNull().orEmpty() }

private fun ratingsUrl(imdbId: String, apiKey: String, type: String): String {
    val kind = if (type == "movie") "movie" else "show"
    return "https://api.mdblist.com/imdb/$kind/$imdbId?apikey=${android.net.Uri.encode(apiKey)}"
}

/** Warm the first title layout from disk, regardless of age. Both metadata workers can finish first. */
internal fun readSavedRatings(imdbId: String, apiKey: String, type: String) {
    if (!imdbId.startsWith("tt") || apiKey.isBlank() || ratingsCache.containsKey(imdbId)) return
    answeredRatings(Http.savedAnswer(ratingsUrl(imdbId, apiKey, type)))?.let { ratingsCache.putIfAbsent(imdbId, it) }
}

/**
 * A title's Rotten Tomatoes and Letterboxd scores through MDBList, with the viewer's own API key (free, 1,000 requests
 * a day), one request for both. Answers are kept on disk ([ratingsStale] says when one is asked again). [fresh] (the title page,
 * which asks after it shows) waits for a stale copy's answer; every other screen gets the saved copy at once and its refresh runs
 * in the background, for the next draw. Only a title with nothing saved is asked while the caller waits, as before.
 * [type] picks MDBList's movie or show endpoint.
 */
internal fun mdbRatings(imdbId: String, apiKey: String, type: String = "movie", fresh: Boolean = false): Map<String, String>? {
    if (!imdbId.startsWith("tt") || apiKey.isBlank()) return null
    if (!fresh) ratingsCache[imdbId]?.let { return it.ifEmpty { null } }
    val url = ratingsUrl(imdbId, apiKey, type)
    val saved = Http.savedAnswerWithAge(url)
    val savedFound = answeredRatings(saved?.first)
    val stale = ratingsStale(saved?.second?.takeIf { savedFound != null }, !savedFound.isNullOrEmpty(), titlePage = fresh)
    if (savedFound != null && (!stale || !fresh)) {
        ratingsCache[imdbId] = savedFound
        if (stale && refreshing.add(imdbId)) ratingsRefresher.execute {
            try { answeredRatings(askMdbList(imdbId, url, apiKey))?.let { ratingsCache[imdbId] = it } } finally { refreshing.remove(imdbId) }
        }
        return if (fresh) savedFound else savedFound.ifEmpty { null }
    }
    val found = answeredRatings(askMdbList(imdbId, url, apiKey)) ?: savedFound
    // ChadFlix: only a real answer is remembered; an error body (429, 404) must not hide a good saved one.
    if (found != null) ratingsCache[imdbId] = found
    // A valid empty refresh withdraws old title scores. A failed request leaves them alone.
    return if (fresh) found else found?.ifEmpty { null }
}

internal fun letterboxd(imdbId: String, apiKey: String, fresh: Boolean = false): String? =
    mdbRatings(imdbId, apiKey, "movie", fresh)?.get("letterboxd")
