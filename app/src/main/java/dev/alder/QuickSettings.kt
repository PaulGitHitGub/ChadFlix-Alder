package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray

/** Ordered references to settings. Values still belong to each setting's original preference. */
internal class QuickSettings(private val prefs: SharedPreferences, private val key: String,
                             private val available: (String) -> Boolean, private val known: (String) -> Boolean) {
    constructor(prefs: SharedPreferences, key: String, known: (String) -> Boolean) : this(prefs, key, { true }, known)

    // Keep the optional pins out of the original list so a plain build can't erase their positions.
    private val profile = key.substringAfter('@')
    private val optional = OPTIONAL.filter(known) + NOTIFICATION_PINS
    private val saved = prefs.getString(key, null)
    private val stockPins = runCatching { JSONArray(saved ?: "[]").strings() }.getOrDefault(emptyList())
    private val common = stockPins.filter { it !in ALL_OPTIONAL && known(it) }.distinct()
    private var items = common.toMutableList().also { placeOptional(it, optional) }
    val ids: List<String> get() = items.filter(::shown)

    init {
        // Ignore unbound lab notification pins without importing or deleting them on a read.
        if (saved != null && stockPins.none { it in NOTIFICATION_PINS }) {
            val cleaned = JSONArray(common).toString()
            if (saved != cleaned) prefs.edit().putString(key, cleaned).apply()
        }
    }

    private fun shown(id: String) = id !in NOTIFICATION_PINS || (known(id) && available(id))
    private fun positionKey(id: String) = if (id in NOTIFICATION_PINS) notificationProfileKey("pin:$id", profile) else "$id@$profile"

    private fun placeOptional(ordered: MutableList<String>, rows: List<String>) {
        rows.map { id -> id to prefs.getInt(positionKey(id), if (id in OPTIONAL) 0 else -1) }
            .filter { it.second >= 0 }.sortedBy { it.second }
            .forEach { (id, index) -> ordered.add(index.coerceAtMost(ordered.size), id) }
    }

    private fun save(visible: List<String>, removed: String? = null) {
        items = visible.toMutableList().also { placeOptional(it, NOTIFICATION_PINS.filterNot(::shown)) }
        prefs.edit().apply {
            putString(key, JSONArray(visible.filterNot { it in ALL_OPTIONAL }).toString())
            OPTIONAL.filter(known).forEach { putInt(positionKey(it), items.indexOf(it)) }
            visible.filter { it in NOTIFICATION_PINS }.forEach { putInt(positionKey(it), items.indexOf(it)) }
            if (removed != null && removed in NOTIFICATION_PINS) putInt(positionKey(removed), -1)
        }.apply()
    }

    fun add(id: String) {
        if (id in items || !known(id) || !shown(id)) return
        save(ids + id)
    }

    /** The row that fills the gap, or the previous one when the last row was removed. */
    fun remove(id: String): String? {
        val visible = ids.toMutableList()
        val index = visible.indexOf(id)
        if (index < 0) return null
        visible.removeAt(index)
        save(visible, id)
        return visible.getOrNull(minOf(index, visible.lastIndex))
    }

    fun move(id: String, delta: Int): Boolean {
        val visible = ids.toMutableList()
        val from = visible.indexOf(id)
        val to = from + delta
        if (from < 0 || to !in visible.indices || from == to) return false
        visible.add(to, visible.removeAt(from))
        save(visible)
        return true
    }

    private companion object {
        /** Rows only some builds have: Join Room (rooms on) and Demo as Guest (a "demo" build, RoomDemo.kt). */
        val OPTIONAL = listOf("joinRoom", "demoGuest")
        val NOTIFICATION_PINS = listOf(NotifyKinds.NOTIFY, FriendAlerts.ON, FriendAlerts.WHO, FriendAlerts.WHAT,
            NotifyKinds.UPDATES, NotifyKinds.BANNER)
        val ALL_OPTIONAL = OPTIONAL + NOTIFICATION_PINS
    }
}
