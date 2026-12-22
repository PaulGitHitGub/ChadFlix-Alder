package dev.alder

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal const val NOTIFY_KEY = "showing:Releases:notify"
internal const val SIX_HOURS = 6 * 3600_000L
internal const val RECHECK = 15 * 60_000L
internal val imdbMovie = Regex("tt[0-9]{1,12}")
private val tmdbMovie = Regex("tmdb:[1-9][0-9]{0,9}")
private val posterPath = Regex("/[A-Za-z0-9_-]{1,80}\\.(?:jpg|png)")
private val tmdbArt = Regex("https://image\\.tmdb\\.org/t/p/(?:w[0-9]+|original)(/[^/]+)")

internal fun notifyPoster(url: String?) = url?.let { tmdbArt.matchEntire(it)?.groupValues?.get(1) }?.takeIf(posterPath::matches)

// A display summary lasts this session only. Never serialize a Stream, provider, URL or the caller's WatchTitle.
internal data class NotifyFilm @JvmOverloads constructor(
    val id: String, val name: String, val added: Long, val year: String? = null, val path: String? = null,
    val tmdb: String? = null, val day: Long? = null, val attempt: Long = 0, val checked: Long = 0,
    val match: Long = 0, val alerted: Boolean = false, val unread: Boolean = false, val source: String? = null,
    val savedTier: String? = null, // "4K · Web": kept, unlike [source], which names the add-on
    val episode: TvEpisode? = null, // Only on display cards, never part of a movie subscription.
    val show: ShowAlert? = null,
    val posterAsked: Long = 0, // ChadFlix: when TMDB last answered with no poster for it ([POSTER_RETRY])
    val friend: FriendNote? = null, // Only on a Letterboxd friend's row in the center ([FriendAlerts]).
    val turned: Boolean = false, // Asked once because its title page turned to Play while it still waited.
) {
    /** [savedTier] as shown: the large dot, on alerts saved before it too, so the saved form stays. */
    val tier get() = savedTier?.replace(" · ", HomeStyle.SEP)
    val ready get() = match > 0
    val incomplete get() = attempt > checked
    /** A hit the last check confirmed; else ([lastKnown]) one kept through the add-ons changing or a check that couldn't finish. */
    val verified get() = ready && attempt != 0L && !incomplete
    val lastKnown get() = ready && !verified
    /** New and confirmed: Ready from Notify Me, the red dot and the count. A hit not reconfirmed claims nothing. */
    val news get() = unread && verified
    val poster get() = path?.let { "https://image.tmdb.org/t/p/w342$it" }
    /** ChadFlix: the Notify Me card's poster: TMDB's saved one, else MetaHub's for an IMDb title (a title page whose poster was MetaHub's or a rated one saves no path). */
    val cardPoster get() = poster ?: metahubPoster(show?.id ?: episode?.show ?: id)
    val needsId get() = id.startsWith("tmdb:")
    fun matches(key: String) = key == id || key == tmdb
    fun checked(now: Long, found: Boolean?, label: String? = null, quality: String? = null) = when (found) {
        null -> copy(attempt = now)
        false -> copy(attempt = now, checked = now, match = 0, unread = false, source = null, savedTier = null)
        true -> copy(attempt = now, checked = now, match = now, alerted = true, unread = unread || !alerted, source = label, savedTier = quality)
    }

    fun json() = JSONObject().put("id", id).put("name", name).put("added", added).putOpt("year", year)
        .putOpt("path", path).putOpt("tmdb", tmdb).putOpt("day", day).put("attempt", attempt)
        .put("checked", checked).put("match", match).put("alerted", alerted).put("unread", unread).putOpt("tier", savedTier)
        .apply { if (posterAsked > 0) put("asked", posterAsked); if (turned) put("turned", true) }

    companion object {
        const val POSTER_RETRY = 7 * 24 * 3600_000L
        fun validId(id: String) = imdbMovie.matches(id) || tmdbMovie.matches(id)
        fun from(title: WatchTitle, now: Long): NotifyFilm? {
            if (title.type != "movie" || !validId(title.id)) return null
            val name = title.name.trim().takeIf { it.isNotEmpty() && "://" !in it } ?: title.id
            return NotifyFilm(title.id, name.take(240), now, title.year?.take(4)?.toIntOrNull()?.toString(), notifyPoster(title.poster))
        }

        fun read(j: JSONObject) = NotifyFilm(j.getString("id"), j.getString("name"), j.getLong("added"),
            j.text("year"), j.text("path"), j.text("tmdb"), if (j.has("day")) j.getLong("day") else null,
            j.getLong("attempt"), j.getLong("checked"), j.getLong("match"), j.getBoolean("alerted"), j.getBoolean("unread"),
            savedTier = j.text("tier")?.takeIf { it.length <= 40 && "://" !in it }, posterAsked = j.optLong("asked"),
            turned = j.optBoolean("turned")).also {
            require(validId(it.id) && (it.tmdb == null || tmdbMovie.matches(it.tmdb)) && it.name.isNotBlank())
            require(it.path == null || posterPath.matches(it.path))
            require(it.day == null || it.day in -100000L..300000L)
            require(!it.unread || it.ready && it.alerted)
        }
    }
}

internal data class NotifyList @JvmOverloads constructor(val films: List<NotifyFilm> = emptyList(), val batch: Long = 0, val cooldown: Long = 0,
                               val rotation: Int = 0, val retries: Map<Int, Long> = emptyMap(),
                               val episodes: List<EpisodeNotice> = emptyList(), val shows: List<ShowAlert> = emptyList(),
                               /** Aired episodes no add-on has yet; [EpisodeNotice.at] is when one was last asked (0: never). */
                               val pending: List<EpisodeNotice> = emptyList()) {
    val unread = films.count { it.news } + episodes.count { it.unread && !it.removed }
    fun find(id: String): NotifyFilm? {
        for (i in films.indices) if (films[i].matches(id)) return films[i]
        return null
    }
    fun containsCard(id: String) = find(id) != null || shows.any { it.key == id } || episodes.any { !it.removed && it.episode.key == id }
    fun sorted() = (films + episodes.filterNot { it.removed }.map { it.card() }).sortedWith(
        compareByDescending<NotifyFilm> { if (it.verified) it.match else 0L }.thenBy { it.day ?: Long.MAX_VALUE }.thenBy { it.added })
    fun replace(old: NotifyFilm, next: NotifyFilm?) = copy(films = films.mapNotNull { if (it === old) next else it })
    fun read(id: String): NotifyList = find(id)?.takeIf { it.unread }?.let { replace(it, it.copy(unread = false)) } ?: this

    // Prefer the existing IMDb subscription when two exact aliases meet. Never arm a second alert for it.
    fun resolve(old: NotifyFilm, mapped: NotifyFilm): NotifyList {
        val twin = find(mapped.id)?.takeUnless { it === old } ?: return replace(old, mapped)
        return replace(old, null).replace(twin, twin.copy(tmdb = mapped.tmdb, day = mapped.day ?: twin.day,
            path = twin.path ?: mapped.path, added = minOf(old.added, twin.added)))
    }

    fun due(now: Long, today: Long, manual: String? = null, again: Boolean = false): List<NotifyFilm> {
        if (cooldown - now in 1..MAX_RETRY) return emptyList()
        if (manual != null) return listOfNotNull(find(manual)?.takeUnless { !again && now - it.attempt in 0 until RECHECK && it.attempt != 0L })
        if (batch > 0 && now - batch in 0 until SIX_HOURS) return emptyList()
        fun near(f: NotifyFilm) = !f.ready && f.day != null && f.day <= today + 7
        return films.filter {
            it.attempt == 0L || now < it.attempt || now - it.attempt >= if (near(it)) SIX_HOURS else CinemaOnly.DAY_MS
        }.sortedWith(compareBy<NotifyFilm> { it.attempt }.thenByDescending(::near).thenBy { it.added }).take(5)
    }

    fun encode(): String = JSONObject().put("v", 1).put("batch", batch).put("cooldown", cooldown)
        .put("retry", JSONObject().apply { retries.forEach { (slot, until) -> put(slot.toString(), until) } })
        .put("rotation", rotation).put("films", JSONArray(films.map { it.json() }))
        .putOpt("episodes", episodes.takeIf { it.isNotEmpty() }?.let { JSONArray(it.map(EpisodeNotice::json)) })
        .putOpt("shows", shows.takeIf { it.isNotEmpty() }?.let { JSONArray(it.map(ShowAlert::json)) })
        .putOpt("pending", pending.takeIf { it.isNotEmpty() }?.let { JSONArray(it.map(EpisodeNotice::json)) }).toString()

    companion object {
        fun decode(raw: String?): NotifyList? {
            if (raw == null) return NotifyList()
            return runCatching {
                val j = JSONObject(raw)
                require(j.getInt("v") == 1)
                val a = j.getJSONArray("films")
                val films = List(a.length()) { NotifyFilm.read(a.getJSONObject(it)) }
                require(films.distinctBy { it.id }.size == films.size)
                val rotation = j.getInt("rotation")
                require(rotation in 0..1_000_000)
                NotifyList(films, j.getLong("batch"), j.getLong("cooldown"), rotation,
                    j.optJSONObject("retry")?.let { r -> r.keys().asSequence().associate { it.toInt() to r.getLong(it) } }.orEmpty(),
                    j.optJSONArray("episodes").objects().map(EpisodeNotice::read),
                    j.optJSONArray("shows").objects().map(ShowAlert::read),
                    j.optJSONArray("pending").objects().map(EpisodeNotice::read))
            }.getOrNull()
        }
    }
}

/** Main-thread edits only. A removed profile or unrecognized document cannot be overwritten by a late check. */
internal class NotifyStore(val prefs: SharedPreferences, val key: String) {
    private fun raw() = runCatching { prefs.getString(key, null) }.getOrDefault("")
    private var saved = raw()
    @Volatile var list = NotifyList.decode(saved)
        private set
    fun current() = saved == raw()
    fun write(next: NotifyList): Boolean {
        if (list == null || !current()) return false
        if (list === next) return true
        val value = next.encode()
        if (runCatching { prefs.edit().putString(key, value).apply() }.isFailure) return false
        saved = value
        list = next
        return true
    }
}
