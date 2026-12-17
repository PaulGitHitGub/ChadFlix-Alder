package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray

/** Ordered references to settings. Values still belong to each setting's original preference. */
internal class QuickSettings(private val prefs: SharedPreferences, private val key: String, private val known: (String) -> Boolean) {
    // Keep the optional pin out of the original list so a plain build can't erase its position.
    private val joinKey = "joinRoom@" + key.substringAfter('@')
    private val joinAvailable = known("joinRoom")
    private val saved = prefs.getString(key, null)
    private val items = runCatching { JSONArray(saved ?: "[]").strings() }.getOrDefault(emptyList())
        .filter { it != "joinRoom" && known(it) }.distinct().toMutableList()
    val ids: List<String> get() = items

    init {
        val cleaned = JSONArray(items).toString()
        if (saved != null && saved != cleaned) prefs.edit().putString(key, cleaned).apply()
        val index = prefs.getInt(joinKey, 0) // first by default, -1 after removal
        if (joinAvailable && index >= 0) items.add(index.coerceAtMost(items.size), "joinRoom")
    }

    private fun save() = prefs.edit().apply {
        putString(key, JSONArray(items.filterNot { it == "joinRoom" }).toString())
        if (joinAvailable) putInt(joinKey, items.indexOf("joinRoom"))
    }.apply()

    fun add(id: String) {
        if (id in items || !known(id)) return
        items.add(id)
        save()
    }

    /** The row that fills the gap, or the previous one when the last row was removed. */
    fun remove(id: String): String? {
        val index = items.indexOf(id)
        if (index < 0) return null
        items.removeAt(index)
        save()
        return items.getOrNull(minOf(index, items.lastIndex))
    }

    fun move(id: String, delta: Int): Boolean {
        val from = items.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in items.indices || from == to) return false
        items.add(to, items.removeAt(from))
        save()
        return true
    }
}
