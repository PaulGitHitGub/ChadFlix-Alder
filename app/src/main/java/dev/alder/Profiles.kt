package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class Profile(val id: String, val name: String, val color: Int, val authKey: String, val pin: String? = null)

/**
 * The profiles on this TV, kept in app storage. Each one is its own Stremio account, so history, Continue Watching,
 * addons and recommendations (Watchly) all stay per person without anything of our own in the cloud.
 */
object Profiles {
    const val MAX = 5
    /** Jewel (owner 2026-12-17): orange, green, blue, violet, rose; a profile's initial sits on it in white (Screen.TEXT). */
    val COLORS = intArrayOf(0xFFD2692B.toInt(), 0xFF2E9A62.toInt(), 0xFF3D76D6.toInt(), 0xFF8B5FD1.toInt(), 0xFFCE4C76.toInt())
    /** The pastel palette before Jewel, slot for slot: a profile saved with one keeps its slot. */
    private val OLD_COLORS = intArrayOf(0xFFF3D9B1.toInt(), 0xFFC98E6A.toInt(), 0xFF8FA39A.toInt(), 0xFFA6A2BD.toInt(), 0xFFD3A66B.toInt())

    /** A saved colour in today's palette: an old one moves to its slot's new colour, anything else to the first. */
    internal fun colorOf(saved: Int): Int = saved.takeIf { it in COLORS } ?: COLORS.getOrNull(OLD_COLORS.indexOf(saved)) ?: COLORS[0]

    fun all(context: Context): List<Profile> = readProfiles(prefs(context))

    internal fun readProfiles(prefs: SharedPreferences): List<Profile> {
        migrate(prefs)
        return JSONArray(prefs.getString("profiles", "[]")).objects()
            .map { Profile(it.getString("id"), it.getString("name"), colorOf(it.getInt("color")),
                // "credential": profiles saved by a newer build (modular accounts) after a downgrade; reading only "authKey" crashed launch.
                it.optString("authKey").ifEmpty { it.getString("credential") }, it.optString("pin").ifEmpty { null }) }
    }

    /** The profile in use: the one picked last, or the only one there is. */
    fun active(context: Context): Profile? {
        val list = all(context)
        return list.firstOrNull { it.id == prefs(context).getString("active", null) } ?: list.singleOrNull()
    }

    fun setActive(context: Context, id: String) {
        if (NotifyMe.tracking) NotifyChecks.cancel()
        prefs(context).edit().putString("active", id).apply()
        WatchNext.invalidate()
    }

    fun add(context: Context, name: String, authKey: String, color: Int = COLORS[0]): Profile {
        val list = all(context)
        val number = (1..MAX).first { n -> list.none { it.id == "$n" } }
        val profile = Profile("$number", name, color, authKey)
        save(prefs(context), list + profile)
        setActive(context, profile.id)
        return profile
    }

    // Main-thread only. Even the same account can be added back into a just-deleted slot.
    private val removalCounts = mutableMapOf<String, Int>()
    internal fun removalCount(id: String) = removalCounts[id] ?: 0

    fun remove(context: Context, id: String) {
        removalCounts[id] = removalCount(id) + 1
        NotifyChecks.cancel()
        NotifyChecks.refreshed()
        Library.listDates(context, id).edit().clear().apply()
        Library.leftOff(context, id).edit().clear().apply()
        forgetSearchAi(context, id)
        removeFromPrefs(
            accountPrefs = prefs(context),
            settingsPrefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE),
            searchPrefs = context.getSharedPreferences("search", Context.MODE_PRIVATE),
            homePrefs = context.getSharedPreferences("home", Context.MODE_PRIVATE),
            id = id,
        )
    }

    internal fun removeFromPrefs(
        accountPrefs: SharedPreferences,
        settingsPrefs: SharedPreferences,
        searchPrefs: SharedPreferences,
        homePrefs: SharedPreferences,
        id: String,
    ) {
        save(accountPrefs, readProfiles(accountPrefs).filterNot { it.id == id })
        accountPrefs.edit().apply {
            if (accountPrefs.getString("active", null) == id) remove("active")
            remove("shareStreams:$id")
            remove("signedOut:$id")
        }.apply()
        Settings.forgetPrefs(settingsPrefs, id)
        searchPrefs.edit().remove("recent:$id").remove("recentAI:$id").apply() // recentAI: Ask AI's old history
        homePrefs.edit().remove("art:$id").remove("logo:$id").remove("discover:$id")
            .remove("letterboxdSeen:$id").remove("letterboxdVisit:$id").apply()
        WatchNext.invalidate()
    }

    /**
     * Stremio no longer knows this profile's sign-in (signed out on the phone or elsewhere, or the session expired). The
     * profile stays, with its name, PIN and settings, and asks to sign in again instead of being removed.
     */
    fun signedOut(context: Context, id: String) = prefs(context).getBoolean("signedOut:$id", false)

    fun markSignedOut(context: Context, id: String) {
        if (NotifyMe.tracking) NotifyChecks.cancel()
        prefs(context).edit().putBoolean("signedOut:$id", true).apply()
        WatchNext.invalidate()
    }

    /** A fresh sign-in for an existing profile: its new auth key, everything else kept. */
    fun signIn(context: Context, id: String, authKey: String) {
        NotifyChecks.refreshed()
        forgetSearchAi(context, id)
        save(prefs(context), all(context).map { if (it.id != id) it else Profile(it.id, it.name, it.color, authKey, it.pin) })
        prefs(context).edit().remove("signedOut:$id").apply()
    }

    /** Whether [id] lends its stream add-ons (`Addon.shareable`) to the other profiles on this TV. */
    fun sharesStreams(context: Context, id: String) = prefs(context).getBoolean("shareStreams:$id", false)

    fun setSharesStreams(context: Context, id: String, on: Boolean) = prefs(context).edit().putBoolean("shareStreams:$id", on).apply()

    /** The other profiles lending their stream add-ons to the active one; watch progress still uses the active account. */
    fun streamLenders(context: Context): List<Profile> {
        val current = active(context) ?: return emptyList()
        return all(context).filter { it.id != current.id && sharesStreams(context, it.id) }
    }

    /** Rename or set the PIN of a profile (clearPin removes it), keeping its place in the list. */
    fun update(context: Context, id: String, name: String? = null, pin: String? = null, clearPin: Boolean = false, color: Int? = null) {
        save(prefs(context), all(context).map {
            if (it.id != id) it
            else Profile(it.id, name ?: it.name, color ?: it.color, it.authKey, if (clearPin) null else pin ?: it.pin)
        })
        if (pin != null) WatchNext.invalidate()
    }

    private fun save(prefs: SharedPreferences, list: List<Profile>) {
        val json = JSONArray(list.map {
            JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("authKey", it.authKey).put("pin", it.pin ?: "")
        })
        prefs.edit().putString("profiles", json.toString()).apply()
    }

    // Before profiles there was one sign-in; it becomes the first profile.
    private fun migrate(prefs: SharedPreferences) {
        // Sharing used to lend one add-on to one profile (2026-10-26); an owner who lent one now shares with everyone.
        prefs.all.keys.filter { it.startsWith("streamSource:") || it.startsWith("streamAddon:") }.takeIf { it.isNotEmpty() }?.let { old ->
            val edit = prefs.edit()
            old.forEach { key ->
                if (key.startsWith("streamSource:")) prefs.getString(key, null)?.let { edit.putBoolean("shareStreams:$it", true) }
                edit.remove(key)
            }
            edit.apply()
        }
        val key = prefs.getString("authKey", null) ?: return
        if (!prefs.contains("profiles")) save(prefs, listOf(Profile("1", "Me", COLORS[0], key)))
        prefs.edit().remove("authKey").putString("active", "1").apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("account", Context.MODE_PRIVATE)
}
