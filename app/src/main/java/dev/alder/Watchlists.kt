package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal data class WatchTitle(val id: String, val type: String, val name: String, val poster: String?, val background: String?,
                              val year: String? = null, val runtime: String? = null, val genres: List<String> = emptyList(),
                              val description: String? = null, val score: String? = null, val imdb: String? = null) {
    /** The same title: its id, or (a catalogue's TMDb id against the IMDb id a list keeps, A-801) its name and year.
     *  Two IMDb ids never match by name: the two 2023 films called Monster are two films. */
    fun matches(other: WatchTitle) = type == other.type && (id == other.id ||
        (id.startsWith("tt") != other.id.startsWith("tt") && name.equals(other.name, ignoreCase = true) &&
            year?.take(4)?.takeIf { it.length == 4 }?.let { it == other.year?.take(4) } == true))

    fun json(): JSONObject = JSONObject().put("id", id).put("type", type).put("name", name)
        .put("poster", poster ?: JSONObject.NULL).put("background", background ?: JSONObject.NULL)
        .putOpt("releaseInfo", year).putOpt("runtime", runtime).putOpt("genres", genres.takeIf { it.isNotEmpty() }?.let(::JSONArray))
        .putOpt("description", description).putOpt("letterboxdScore", score).putOpt("imdbRating", imdb)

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

internal data class Watchlist(val name: String, val items: List<WatchTitle>) {
    fun removedIndex(updated: Watchlist): Int? {
        if (items.size != updated.items.size + 1) return null
        val at = updated.items.indices.firstOrNull { items[it] != updated.items[it] } ?: items.lastIndex
        return at.takeIf { (at until updated.items.size).all { i -> items[i + 1] == updated.items[i] } }
    }

    /** Start at the current card count. Include a deep returning poster in the first page. */
    fun page(start: Int, focusIndex: Int): ExploreCatalogue.Page {
        val end = minOf(items.size, maxOf(start + 100, focusIndex + 1))
        val posters = items.subList(start, end).map { Meta(it.json()) }
        return ExploreCatalogue.Page(emptyList(), items.size, end == items.size, posters, end)
    }
}

internal class Watchlists(private val prefs: SharedPreferences, private val key: String) {
    companion object {
        const val NAME_MAX = 32 // A-813: two lines of a watchlist card's footer
    }

    fun all(): List<Watchlist> = runCatching {
        JSONArray(prefs.getString(key, "[]")).objects().map { list ->
            Watchlist(list.getString("name"), list.getJSONArray("items").objects().map {
                WatchTitle(it.getString("id"), it.getString("type"), it.getString("name"), it.text("poster"), it.text("background"),
                    it.text("releaseInfo"), it.text("runtime"), it.optJSONArray("genres").strings(), it.text("description"),
                    it.text("letterboxdScore"), it.text("imdbRating"))
            })
        }
    }.getOrDefault(emptyList())

    private fun save(lists: List<Watchlist>) {
        val json = JSONArray(lists.map {
            JSONObject().put("name", it.name).put("items", JSONArray(it.items.map(WatchTitle::json)))
        })
        prefs.edit().putString(key, json.toString()).apply()
    }

    fun create(input: String, first: WatchTitle? = null): Boolean {
        val name = input.trim()
        val lists = all()
        if (name.isEmpty() || lists.any { it.name.equals(name, true) }) return false
        save(lists + Watchlist(name, listOfNotNull(first)))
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
        else list.copy(items = if (list.items.any(title::matches)) list.items.filterNot(title::matches) else list.items + title)
    })
}
