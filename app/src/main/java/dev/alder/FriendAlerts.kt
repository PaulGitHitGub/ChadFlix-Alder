package dev.alder

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** A friend's row in the bell: what they did, or (a burst, [count] > 1) how many films, the newest [first]. */
internal data class FriendNote(val who: String, val act: String?, val film: String, val stars: String? = null,
                               val quote: String? = null, val list: Boolean = false, val count: Int = 1,
                               val first: String? = null, val pic: String? = null) {
    fun json(): JSONObject = JSONObject().put("who", who).putOpt("act", act).put("film", film).putOpt("stars", stars)
        .putOpt("quote", quote).put("list", list).put("count", count).putOpt("first", first).putOpt("pic", pic)

    companion object {
        fun read(j: JSONObject) = FriendNote(j.getString("who"), j.text("act")?.takeIf { it in FriendAlerts.ACTIVITIES },
            j.getString("film"), j.text("stars")?.takeIf(FriendAlerts.starsShape::matches), j.text("quote")?.take(FriendAlerts.QUOTE),
            j.optBoolean("list"), j.optInt("count", 1).coerceAtLeast(1), j.text("first"), j.text("pic")?.takeIf(FriendAlerts::picture)).also {
            require(it.who.isNotBlank() && "://" !in it.who && NotifyFilm.validId(it.film))
        }
    }
}

/**
 * Settings › Notifications' Letterboxd rows (notifideas-20261219 steps 2 and 3): the friend feed Home already fetches
 * (the Letterboxd tab's badge, hourly while Home is in front) becomes rows in the bell. No call of its own, no background
 * job. Every feed entry is seen once: the first feed after install, or one read while the switch is off, only marks what is
 * there, so nothing old floods in. One row per friend per film; a friend's [BURST] or more new films in one feed are one row.
 * The add-on signed out is one row, always on, back only after a new sign-out. All per profile.
 */
internal object FriendAlerts {
    const val ON = "letterboxdFriends"
    const val WHO = "notifFriends" // the friends picked, one a line; none is All Friends
    const val WHAT = "notifActivity" // Which Activity's codes on, one a line; unset is [DEFAULTS]
    const val SEEN = "notifFriendSeen"
    const val KNOWN = "notifFriendNames" // the feed's friends, newest first: Which Friends' list
    const val OUT = "notifLbxOut" // the signed-out row was logged for this sign-out
    const val FRIEND = "friend:"
    const val SIGNIN = "signin:letterboxd"
    const val BURST = 3
    const val QUOTE = 120
    /** Which Activity's choices, in its list's order ([WORDS]). Watchlist Changes is left out (decision 6). */
    val ACTIVITIES = listOf("list", "rated", "watched", "reviewed", "liked", "added")
    val WORDS = listOf(R.string.notif_on_watchlist, R.string.lbx_rated, R.string.card_watched, R.string.lbx_reviewed,
        R.string.lbx_liked, R.string.notif_added_theirs)
    val DEFAULTS = setOf("list", "rated", "reviewed")
    /** Home's All Activity filter for each action ([LetterboxdLanding.matches]). */
    private val filters = mapOf("rated" to R.string.lbx_rated, "watched" to R.string.card_watched, "reviewed" to R.string.lbx_reviewed,
        "liked" to R.string.lbx_liked, "added" to R.string.lbx_watchlisted)
    internal val starsShape = Regex("★{1,5}|★{0,4}½")
    private val letterboxdArt = Regex("https://[a-z0-9.-]*\\.ltrbxd\\.com/[^\\s?#]{1,200}(?:\\?v=[A-Za-z0-9]{1,20})?")

    /** A poster address safe to keep: Letterboxd's own picture host only (TMDb's go in [NotifyFilm.path]). */
    fun picture(url: String) = letterboxdArt.matches(url)

    fun lines(raw: String?) = raw?.lineSequence()?.filter { it.isNotEmpty() }?.toCollection(LinkedHashSet()) ?: linkedSetOf()
    private fun profile(store: NotifyStore) = store.key.substringAfterLast('@')
    fun on(prefs: SharedPreferences, profile: String) = prefs.getBoolean(notificationProfileKey(ON, profile), true)
    fun who(prefs: SharedPreferences, profile: String) = lines(prefs.getString(notificationProfileKey(WHO, profile), null))
    fun what(prefs: SharedPreferences, profile: String) = prefs.getString(notificationProfileKey(WHAT, profile), null)?.let(::lines) ?: DEFAULTS
    fun known(prefs: SharedPreferences, profile: String) = lines(prefs.getString(notificationProfileKey(KNOWN, profile), null)).toList()

    /** Whether this profile has the Letterboxd add-on: the add-ons already loaded, else the last list kept on disk. */
    fun addon(c: Context): Boolean {
        val key = Profiles.active(c)?.authKey?.takeIf { it.isNotBlank() } ?: return false
        return Stremio.keptAddons(key)?.any { Stremboxd.installed(it.id) } == true
    }

    /** What one feed answer means for the bell: rows to add, what is now seen, the friends, and the add-on signed out. */
    class Scan(val cards: List<NotifyFilm>, val seen: String?, val friends: List<String>, val expired: Boolean)

    /**
     * [feed]: the Friends catalog as fetched. [watchlist]: the viewer's own titles (ChadFlix's lists and their Letterboxd
     * watchlist as last kept). Pure: the caller reads and writes the settings.
     */
    fun scan(feed: List<Meta>, seen: String?, on: Boolean, who: Set<String>, what: Set<String>, watchlist: () -> Set<String>, now: Long): Scan {
        if (feed.any { Stremboxd.expired(it.id) }) return Scan(emptyList(), null, emptyList(), true)
        val keys = FriendsBadge.keys(feed)
        if (keys.isEmpty()) return Scan(emptyList(), null, emptyList(), false)
        val friends = feed.mapNotNull { it.activity?.name }.distinct()
        val old = seen?.let(::lines)
        val save = (keys + old.orEmpty()).take(200).joinToString("\n")
        if (old == null || !on) return Scan(emptyList(), save, friends, false) // first sight, or off: seen, nothing logged
        val own by lazy(watchlist) // read only when a new entry asks
        val fresh = feed.filter { m -> FriendsBadge.key(m)?.let { it in keys && it !in old } == true }
            .distinctBy { it.activity!!.name to it.id } // the newest, one per friend per film
            .filter { NotifyFilm.validId(it.id) && it.name.isNotBlank() && "://" !in it.name }
            .mapIndexedNotNull { i, m -> card(m, who, what, { own }, now - i) }
        val (listed, rest) = fresh.partition { it.friend!!.list } // On Your Watchlist always its own row
        val cards = listed + rest.groupBy { it.friend!!.who }.flatMap { (name, theirs) ->
            if (theirs.size < BURST) theirs else listOf(burst(name, theirs))
        }
        return Scan(cards.sortedByDescending { it.match }, save, friends, false)
    }

    /** The action a row names: what the friend did that Which Activity has on, the strongest first. */
    private fun act(a: Stremboxd.Activity, what: Set<String>) =
        listOf("reviewed", "rated", "liked", "watched", "added").firstOrNull { it in what && LetterboxdLanding.matches(a, filters.getValue(it)) }

    /** On Your Watchlist's words: the friend's strongest action, whatever Which Activity says. */
    private fun natural(a: Stremboxd.Activity) = listOf("reviewed", "rated", "liked", "added").firstOrNull {
        LetterboxdLanding.matches(a, filters.getValue(it))
    } ?: "watched"

    private fun card(m: Meta, who: Set<String>, what: Set<String>, watchlist: () -> Set<String>, at: Long): NotifyFilm? {
        val a = m.activity ?: return null
        val name = a.name ?: return null
        if (who.isNotEmpty() && name !in who) return null
        val listed = "list" in what && m.id in watchlist()
        val act = if (listed) natural(a) else act(a, what) ?: return null
        val art = m.letterboxdPoster?.picture ?: m.poster
        val pic = art?.takeIf { notifyPoster(it) == null && picture(it) }
        val note = FriendNote(name, act, m.id, a.stars?.takeIf { act == "rated" }, a.review?.takeIf { act == "reviewed" }?.let(::quote),
            listed, pic = pic)
        return NotifyFilm("$FRIEND${m.id}:$name", m.name, at, path = notifyPoster(art), attempt = at, checked = at, match = at,
            alerted = true, unread = true, friend = note)
    }

    private fun burst(name: String, theirs: List<NotifyFilm>): NotifyFilm {
        val newest = theirs.first()
        val acts = theirs.mapTo(HashSet()) { it.friend!!.act }
        val note = FriendNote(name, acts.singleOrNull(), newest.friend!!.film, count = theirs.size, first = newest.name)
        return NotifyFilm("$FRIEND*:$name:${newest.match}", name, newest.match, attempt = newest.match, checked = newest.match,
            match = newest.match, alerted = true, unread = true, friend = note)
    }

    /** A review cut to [QUOTE] characters at a word, ending "…". */
    fun quote(review: String): String {
        if (review.length <= QUOTE) return review
        val cut = review.take(QUOTE - 1)
        return cut.substring(0, cut.lastIndexOf(' ').takeIf { it > 0 } ?: cut.length).trimEnd() + "…"
    }

    /** "★★★★½" as "4½". */
    fun stars(s: String) = (s.count { it == '★' }.takeIf { it > 0 }?.toString() ?: "") + (if (s.endsWith('½')) "½" else "")

    /** Read only. The profile or feed can disappear while Home's cache executor is scanning. */
    fun check(prefs: SharedPreferences, profile: String, feed: List<Meta>, watchlist: () -> Set<String>, now: Long): Scan {
        return scan(feed, prefs.getString(notificationProfileKey(SEEN, profile), null), on(prefs, profile), who(prefs, profile), what(prefs, profile),
            watchlist, now)
    }

    /**
     * Home, on the main thread, after [check]: new rows go in the bell, and the Letterboxd sign-out row comes (once per
     * sign-out) or goes (any answer not signed out, even an empty one). The rows added, for the banner; null when the
     * center's rows did not change.
     */
    fun apply(store: NotifyStore, scan: Scan, letterboxd: String): List<NotifyFilm>? {
        val prefs = store.prefs
        val p = profile(store)
        val outKey = notificationProfileKey(OUT, p)
        val out = prefs.getBoolean(outKey, false)
        if (scan.expired && out) return null
        val edit = prefs.edit()
        val added = if (scan.expired) {
            edit.putBoolean(outKey, true)
            listOf(signedOut(letterboxd, System.currentTimeMillis()))
        } else scan.cards.filter { NotifyKinds.logs(store, it) }
        if (scan.seen != null) edit.putString(notificationProfileKey(SEEN, p), scan.seen)
            .putString(notificationProfileKey(KNOWN, p), scan.friends.take(50).joinToString("\n"))
        if (!out && added.isEmpty()) {
            edit.apply()
            return null
        }
        if (out) edit.remove(outKey)
        return if (NotifyLog.editExtras(store, edit, if (out) SIGNIN else null, added)) added else null
    }

    fun signedOut(letterboxd: String, at: Long) = NotifyFilm(SIGNIN, letterboxd, at, attempt = at, checked = at, match = at,
        alerted = true, unread = true)
}
