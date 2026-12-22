package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A snapshot of the guide entry. Keep the add-on's playback id separate from the stable list key. */
internal data class SavedPart(val show: String, val season: Int, val episode: Int? = null, val video: String? = null,
                             val title: String? = null, val count: Int = 0, val showPoster: String? = null) {
    val id get() = if (episode == null) "$show:$season" else "$show:$season:$episode"
    val section get() = if (episode == null) R.string.section_seasons else R.string.section_episodes
    /** Seasons and episodes share one list, Liked Seasons; menus and toasts just say "Liked" (owner, 2026-12-19). */
    val likedList get() = R.string.lbx_liked
    fun likeLabel(liked: Boolean) = if (liked) R.string.remove_liked else R.string.add_liked

    fun json() = JSONObject().put("show", show).put("season", season).putOpt("episode", episode)
        .putOpt("video", video).putOpt("title", title).put("count", count).putOpt("showPoster", showPoster)
}

internal data class WatchTitle(val id: String, val type: String, val name: String, val poster: String?, val background: String?,
                              val year: String? = null, val runtime: String? = null, val genres: List<String> = emptyList(),
                              val description: String? = null, val score: String? = null, val imdb: String? = null,
                              val part: SavedPart? = null) {
    val section get() = part?.section ?: R.string.section_titles
    /** The same title: its id, or (a catalogue's TMDb id against the IMDb id a list keeps, A-801) its name and year.
     *  Two IMDb ids never match by name: the two 2023 films called Monster are two films. */
    fun matches(other: WatchTitle) = type == other.type && (id == other.id ||
        (part == null && other.part == null && id.startsWith("tt") != other.id.startsWith("tt") && name.equals(other.name, ignoreCase = true) &&
            year?.take(4)?.takeIf { it.length == 4 }?.let { it == other.year?.take(4) } == true))

    fun json(): JSONObject = JSONObject().put("id", id).put("type", type).put("name", name)
        .put("poster", poster ?: JSONObject.NULL).put("background", background ?: JSONObject.NULL)
        .putOpt("releaseInfo", year).putOpt("runtime", runtime).putOpt("genres", genres.takeIf { it.isNotEmpty() }?.let(::JSONArray))
        .putOpt("description", description).putOpt("letterboxdScore", score).putOpt("imdbRating", imdb).putOpt("part", part?.json())

    fun withMeta(meta: Meta?) = if (meta == null || meta.type != type) this else copy(
        year = year ?: meta.year, runtime = runtime ?: meta.runtime, genres = genres.ifEmpty { meta.genres },
        description = description ?: meta.description.takeIf { meta.activity == null }, score = score ?: meta.listScore, imdb = imdb ?: meta.rating,
    )
}

/** A watchlist's [items] (saved oldest first) in order [sort]: "recent" newest first, "name" A–Z, "year" latest release first. */
internal fun sortedTitles(items: List<WatchTitle>, sort: String): List<WatchTitle> = when (sort) {
    "name" -> items.sortedBy { it.name.lowercase() }
    "year" -> items.asReversed().sortedByDescending { it.year?.take(4)?.toIntOrNull() ?: 0 }
    else -> items.reversed()
}

/** [updated]: when a title last went in or out (ms; 0 for a list from before it was kept), for My Lists' "Updated …". */
internal data class Watchlist @JvmOverloads constructor(val name: String, val items: List<WatchTitle>, val updated: Long = 0) {
    private var decodedMixed: Boolean? = null
    constructor(name: String, items: List<WatchTitle>, mixed: Boolean, updated: Long) : this(name, items, updated) { decodedMixed = mixed }
    // [updated] is a stamp, not what the list holds: the same name and titles are the same list.
    override fun equals(other: Any?) = other is Watchlist && other.name == name && other.items == items
    override fun hashCode() = 31 * name.hashCode() + items.hashCode()
    val mixed get() = decodedMixed ?: items.any { it.part != null }
    val countLabel get() = if (mixed) R.plurals.saved_items else R.plurals.saved_titles

    fun cover() = items.asSequence().filterNot { plainPoster(it.id, it.poster).isNullOrBlank() }.take(4).toList()

    fun sectionCounts() = items.groupingBy { it.section }.eachCount()

    fun ordered(sort: String): Watchlist {
        val sorted = sortedTitles(items, sort)
        return copy(items = if (!mixed) sorted else sorted.sortedBy {
            when (it.section) { R.string.section_titles -> 0; R.string.section_seasons -> 1; else -> 2 }
        })
    }

    fun neighbor(index: Int, updated: Watchlist): Int {
        val old = items.getOrNull(index) ?: return 0
        val same = updated.items.indexOfFirst(old::matches)
        if (same >= 0) return same
        if (updated.items.getOrNull(index)?.section != old.section &&
            updated.items.getOrNull(index - 1)?.section == old.section) return index - 1
        return minOf(index, updated.items.lastIndex).coerceAtLeast(0)
    }

    fun removedIndex(updated: Watchlist): Int? {
        if (items.size != updated.items.size + 1) return null
        val at = updated.items.indices.firstOrNull { items[it] != updated.items[it] } ?: items.lastIndex
        return at.takeIf { (at until updated.items.size).all { i -> items[i + 1] == updated.items[i] } }
    }

    /** Start at the current card count. Include a deep returning poster in the first page. */
    fun page(start: Int, focusIndex: Int): ExploreCatalogue.Page {
        val end = minOf(items.size, maxOf(start + 100, focusIndex + 1))
        val posters = items.subList(start, end).map { title -> Meta(title.json()).also { if (title.part != null) it.savedPart = title } }
        return ExploreCatalogue.Page(emptyList(), items.size, end == items.size, posters, end)
    }
}

internal class Watchlists(private val prefs: SharedPreferences, private val key: String) {
    companion object {
        const val NAME_MAX = 32 // A-813: two lines of a watchlist card's footer
    }

    private inline fun titles(array: JSONArray, onPart: () -> Unit = {}) = array.objects().map { it ->
        WatchTitle(it.getString("id"), it.getString("type"), it.getString("name"), it.text("poster"), it.text("background"),
            it.text("releaseInfo"), it.text("runtime"), it.optJSONArray("genres").strings(), it.text("description"),
            it.text("letterboxdScore"), it.text("imdbRating"), it.optJSONObject("part")?.let { p ->
                onPart()
                SavedPart(p.getString("show"), p.getInt("season"), p.optInt("episode").takeIf { p.has("episode") },
                    p.text("video"), p.text("title"), p.optInt("count"), p.text("showPoster"))
            })
    }

    fun all(): List<Watchlist> = runCatching {
        JSONArray(prefs.getString(key, "[]")).objects().map { list ->
            // Fold membership into the existing decode, so title-only covers never scan the list again.
            var mixed = false
            val items = titles(list.getJSONArray("items")) { mixed = true }
            Watchlist(list.getString("name"), items, mixed, list.optLong("updated"))
        }
    }.getOrDefault(emptyList())

    private val likesKey get() = "likedParts@" + key.substringAfter('@')
    fun likes(): List<WatchTitle> {
        val raw = prefs.getString(likesKey, null) ?: return emptyList()
        return runCatching { titles(JSONArray(raw)) }.getOrDefault(emptyList())
    }

    fun toggleLike(title: WatchTitle): Boolean {
        requireNotNull(title.part)
        val before = likes()
        val add = before.none(title::matches)
        val after = if (add) listOf(title) + before else before.filterNot(title::matches)
        prefs.edit().putString(likesKey, if (after.isEmpty()) null else JSONArray(after.map(WatchTitle::json)).toString())
            .putLong(likedAtKey, System.currentTimeMillis()).apply()
        return add
    }

    /** When a season or episode was last liked or unliked (0: not since this was kept), for Liked Seasons' "Updated …". */
    private val likedAtKey get() = "showing:MyLists:likedPartsAt@" + key.substringAfter('@')
    fun likedAt() = prefs.getLong(likedAtKey, 0L)

    private fun save(lists: List<Watchlist>) {
        val json = JSONArray(lists.map {
            JSONObject().put("name", it.name).put("items", JSONArray(it.items.map(WatchTitle::json))).apply { if (it.updated > 0) put("updated", it.updated) }
        })
        prefs.edit().putString(key, json.toString()).apply()
    }

    fun create(input: String, first: WatchTitle? = null): Boolean {
        val name = input.trim()
        val lists = all()
        if (name.isEmpty() || lists.any { it.name.equals(name, true) }) return false
        save(lists + Watchlist(name, listOfNotNull(first), System.currentTimeMillis()))
        return true
    }

    fun rename(old: String, input: String): Boolean {
        val name = input.trim()
        val lists = all()
        if (name.isEmpty() || lists.none { it.name == old } || lists.any { it.name != old && it.name.equals(name, true) }) return false
        save(lists.map { if (it.name == old) it.copy(name = name) else it })
        return true
    }

    fun delete(name: String) = save(all().filterNot { it.name == name })

    fun toggle(name: String, title: WatchTitle) = save(all().map { list ->
        if (list.name != name) list
        else list.copy(items = if (list.items.any(title::matches)) list.items.filterNot(title::matches) else list.items + title,
            updated = System.currentTimeMillis())
    })
}
