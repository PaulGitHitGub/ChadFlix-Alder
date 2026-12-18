package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray

/** Ordered references to settings. Values still belong to each setting's original preference. */
internal class QuickSettings(private val prefs: SharedPreferences, private val key: String, private val known: (String) -> Boolean) {
    // Keep the optional pins out of the original list so a plain build can't erase their positions.
    private val profile = "@" + key.substringAfter('@')
    private val optional = OPTIONAL.filter(known)
    private val saved = prefs.getString(key, null)
    private val items = runCatching { JSONArray(saved ?: "[]").strings() }.getOrDefault(emptyList())
        .filter { it !in OPTIONAL && known(it) }.distinct().toMutableList()
    val ids: List<String> get() = items

    init {
        val cleaned = JSONArray(items).toString()
        if (saved != null && saved != cleaned) prefs.edit().putString(key, cleaned).apply()
        // First by default, -1 after removal; the lowest place goes in first, so each lands where it was saved.
        optional.map { it to prefs.getInt(it + profile, 0) }.filter { it.second >= 0 }.sortedBy { it.second }
            .forEach { (id, index) -> items.add(index.coerceAtMost(items.size), id) }
    }

    private fun save() = prefs.edit().apply {
        putString(key, JSONArray(items.filterNot { it in OPTIONAL }).toString())
        optional.forEach { putInt(it + profile, items.indexOf(it)) }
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

    private companion object {
        /** Rows only some builds have: Join Room (rooms on) and Demo as Guest (a "demo" build, RoomDemo.kt). */
        val OPTIONAL = listOf("joinRoom", "demoGuest")
    }
}
