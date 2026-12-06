package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray

/** Ordered references to settings. Values still belong to each setting's original preference. */
internal class QuickSettings(private val prefs: SharedPreferences, private val key: String, private val known: (String) -> Boolean) {
    private val saved = prefs.getString(key, null)
    private val items = runCatching { JSONArray(saved ?: "[]").strings() }.getOrDefault(emptyList())
        .filter(known).distinct().toMutableList()
    val ids: List<String> get() = items

    init {
        if (saved != null && saved != JSONArray(items).toString()) save()
    }

    private fun save() = prefs.edit().putString(key, JSONArray(items).toString()).apply()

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
