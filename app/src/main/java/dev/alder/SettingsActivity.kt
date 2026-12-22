package dev.alder

import android.content.Context
import android.content.SharedPreferences
import android.app.ActivityManager
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.KeyEvent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * Choices kept on this TV. Most are shared by every profile (they're about the TV and the sound system); taste (release
 * type, dubs and audio language) is kept per profile under "key@profileId".
 */
object Settings {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** The language Alder shows ("es", "pt-BR"), for the whole TV; empty follows the TV's own language. */
    fun appLanguage(c: Context): String =
        if (android.os.Build.VERSION.SDK_INT >= 33) // the system keeps it, and its own per-app language page can change it
            c.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag().orEmpty()
        else prefs(c).getString("appLanguage", "").orEmpty()
    fun setAppLanguage(c: Context, tag: String) {
        prefs(c).edit().putString("appLanguage", tag).apply()
        // Android 13 and later keep the choice themselves, so their own per-app language page shows it too.
        if (android.os.Build.VERSION.SDK_INT >= 33) c.getSystemService(android.app.LocaleManager::class.java)?.applicationLocales =
            if (tag.isEmpty()) android.os.LocaleList.getEmptyLocaleList() else android.os.LocaleList.forLanguageTags(tag)
    }
    fun maxHeight(c: Context) = prefs(c).getInt("maxHeight", 0) // 0: no limit
    fun displayHeight(c: Context) = prefs(c).getInt("displayHeight", 0) // 0: auto
    fun maxSizeGb(c: Context) = prefs(c).getInt("maxSizeGb", 0) // 0: no limit
    /** "": as the addon orders them, "dv" or "hdr10": that first, "off": plain releases only. */
    fun hdrPref(c: Context): String {
        val p = prefs(c)
        if (!p.contains("hdrPref")) p.edit().putString("hdrPref", if (p.getBoolean("hdr", true)) "" else "off").remove("hdr").apply() // was On/Off
        return p.getString("hdrPref", "").orEmpty()
    }
    fun hdr(c: Context) = hdrPref(c) != "off"
    /** "": no preference, "remux", "encode" (smaller BluRay and web encodes) or "web". */
    fun release(c: Context) = prefs(c).getString(profileKey(c, "release"), "").orEmpty()
    /** "": no preference, "original": dubs last, "mine": the audio language first. */
    fun dub(c: Context) = prefs(c).getString(profileKey(c, "dub"), "").orEmpty()
    internal fun watchlists(c: Context) = Watchlists(prefs(c), profileKey(c, "watchlists"))
    fun profileKey(c: Context, key: String) = "$key@${Profiles.active(c)?.id}"
    /**
     * Titles this profile hid from Continue Watching on this TV: id to {name, timeOffset}, so Settings can put them
     * back. ponytail: this TV only; titles hidden in Stremio elsewhere aren't listed.
     */
    fun hidden(c: Context) = runCatching { org.json.JSONObject(prefs(c).getString(profileKey(c, "hidden"), null)!!) }
        .getOrDefault(org.json.JSONObject())
    fun setHidden(c: Context, all: org.json.JSONObject) = prefs(c).edit().putString(profileKey(c, "hidden"), all.toString()).apply()
    fun blurThumbnails(c: Context) = prefs(c).getBoolean(profileKey(c, "blurThumbnails"), prefs(c).getBoolean("blurThumbnails", false))
    fun hiddenRows(c: Context): Set<String> = prefs(c).getStringSet(profileKey(c, "hiddenRows"), emptySet()) ?: emptySet()
    fun unhideRow(c: Context, rowTitle: String) {
        val current = hiddenRows(c).toMutableSet()
        current.remove(rowTitle)
        prefs(c).edit().putStringSet(profileKey(c, "hiddenRows"), current).apply()
    }
    fun startTab(c: Context) = prefs(c).getString(profileKey(c, "startTab"), "movies").orEmpty() // ChadFlix: opens on Movies
    /** Whether a tab shows in the top bar, by its id in [tabsFor]; hiding an add-on's tab keeps the add-on. */
    fun tabShown(c: Context, id: String) = prefs(c).getBoolean(profileKey(c, tabKey(id)), defaultTabShown(id)) // ChadFlix: Movies, Shows, My Lists
    fun setTabShown(c: Context, id: String, shown: Boolean) = prefs(c).edit().putBoolean(profileKey(c, tabKey(id)), shown).apply()
    // Movies, Shows and Live keep the keys of the switches they had before Settings › Tabs, so those choices carry over.
    private fun tabKey(id: String) = when (id) {
        "movies" -> "showMovies"
        "shows" -> "showShows"
        "live" -> "showLive"
        "library" -> "showLibrary"
        else -> "showTab:" + id.removePrefix("type:")
    }
    /** The tabs in this profile's order ([orderTabs] fills in the ones it never placed). */
    fun tabOrder(c: Context): List<String> =
        runCatching { org.json.JSONArray(prefs(c).getString(profileKey(c, "tabOrder"), "[]")).strings() }.getOrDefault(emptyList())
    fun setTabOrder(c: Context, ids: List<String>) = prefs(c).edit().putString(profileKey(c, "tabOrder"), org.json.JSONArray(ids).toString()).apply()
    fun featuredHome(c: Context) = prefs(c).getBoolean(profileKey(c, "featuredHome"), false)
    /** ChadFlix: discovery leaves out films this profile has watched ([Watched.hiding]); on unless turned off. */
    fun hideWatched(c: Context) = prefs(c).getBoolean(profileKey(c, "hideWatched"), true)
    fun foreignVotes(c: Context) = prefs(c).getInt(profileKey(c, "foreignVotes"), 300)
    /** "imdb", "letterboxd" or "both"; Letterboxd needs [mdblistKey] and covers films only. */
    fun ratings(c: Context) = prefs(c).getString("ratings", "imdb").orEmpty().ifEmpty { "imdb" }
    /** Series badge rule for [Library.newEpisodeCount]: "aired", "season" or "off". */
    fun episodeBadges(c: Context) = prefs(c).getString("episodeBadges", "aired").orEmpty().ifEmpty { "aired" }
    fun mdblistKey(c: Context) = prefs(c).getString("mdblistKey", "").orEmpty()
    fun setMdblistKey(c: Context, key: String) = prefs(c).edit().putString("mdblistKey", key.trim()).apply()
    /** Letterboxd is asked for only when it can show: a film, a key, and a pick that includes it. */
    fun wantsLetterboxd(c: Context, type: String, id: String) =
        type == "movie" && id.startsWith("tt") && ratings(c) != "imdb" && mdblistKey(c).isNotEmpty()
    /** A removed profile's taste goes with it, so a new profile in its place starts with none. */
    fun forget(c: Context, profileId: String) = forgetPrefs(prefs(c), profileId)

    internal fun forgetPrefs(prefs: SharedPreferences, profileId: String) = prefs.edit().apply {
        listOf(
            "release", "dub", "audioLang", "audioFallback", "subLang", "subPref", "hidden", "blurThumbnails",
            "hiddenRows", "hiddenRowsMoved", "startTab", "showMovies", "showShows", "showLive", "showLibrary",
            "watchlists", "likedParts", "quickSettings", "joinRoom", "tabOrder", "featuredHome", "recentSubLangs", "recentAudioLangs", "hideWatched", "foreignVotes", EPISODE_ALERTS, NotifyKinds.NOTIFY, NotifyKinds.LOGGED_UPDATE,
            FriendAlerts.ON, FriendAlerts.WHO, FriendAlerts.WHAT, FriendAlerts.SEEN, FriendAlerts.KNOWN, FriendAlerts.OUT,
        ).forEach { remove("$it@$profileId") }
        prefs.all.keys.filter { (it.startsWith("title:") || it.startsWith("showTab:") || it.startsWith("rowOrder:") ||
            it.startsWith("rowsOn:") || it.startsWith("rowsKnown:") || it.startsWith("showing:") ||
            it.startsWith("excl:") || it.startsWith("sgenre:") || it.startsWith("agenre:")) && it.endsWith("@$profileId") }.forEach(::remove)
    }.apply()

    /**
     * What the viewer picked in the player's Audio & subtitles and speed for one title (a series' episodes share it), so the next
     * episode and a resume start the same way. Language codes; subtitles "" is Off; null where nothing was picked.
     * [subtitle]: the exact subtitle picked for video [subtitleVideo] ("addon:<url>" or "file:<track id>"), as Stremio
     * keeps it per video. [speed] is the playback speed, 1 when never changed.
     */
    class TitleChoice(val audio: String?, val subtitles: String?, val subtitleVideo: String? = null, val subtitle: String? = null, val speed: Float = 1f)

    fun titleChoice(c: Context, metaId: String): TitleChoice? = prefs(c).getString(profileKey(c, "title:$metaId"), null)
        ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
        ?.let { TitleChoice(it.text("audio"), if (it.has("subtitles")) it.optString("subtitles") else null,
            it.text("subtitleVideo"), it.text("subtitle"), it.optDouble("speed", 1.0).toFloat()) }

    fun pickedInPlayer(c: Context, metaId: String, audio: String? = null, subtitles: String? = null,
                       video: String? = null, subtitle: String? = null, speed: Float? = null) {
        val key = profileKey(c, "title:$metaId")
        val json = prefs(c).getString(key, null)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: org.json.JSONObject()
        audio?.let { json.put("audio", it) }
        subtitles?.let { json.put("subtitles", it) }
        speed?.let { json.put("speed", it.toDouble()) }
        video?.let { json.put("subtitleVideo", it).put("subtitle", subtitle.orEmpty()) }
        prefs(c).edit().putString(key, json.toString()).apply()
    }
    fun alwaysList(c: Context) = prefs(c).getBoolean("alwaysList", false)
    /** Settings › Source list: true shows each source as its add-on wrote it, in a wider list. */
    fun addonText(c: Context) = prefs(c).getBoolean("addonText", false)
    fun matchFrameRate(c: Context) = prefs(c).getBoolean("matchFrameRate", true)
    fun decodeAudio(c: Context) = prefs(c).getBoolean("decodeAudio", false)
    /** Settings › Text and poster size, for this TV: 1 is the House Lights size, more makes every screen bigger. */
    fun uiScale(c: Context) = prefs(c).getInt("uiScale", 100).coerceIn(100, 115) / 100f
    /** Settings › Video player: null plays in Alder, else the package of the video app each source goes to. */
    fun externalPlayer(c: Context) = prefs(c).getString("videoPlayer", "").orEmpty().ifEmpty { null }
    fun confirmBeforeExit(c: Context) = prefs(c).getBoolean("confirmBeforeExit", true)
    fun clearDialogue(c: Context) = prefs(c).getBoolean("clearDialogue", false)
    fun highlightReduction(c: Context) = prefs(c).getBoolean("highlightReduction", true)
    internal fun removeLegacyHighlightLevel(c: Context) {
        val settings = prefs(c)
        if (settings.contains("highlightLevel")) settings.edit().remove("highlightLevel").apply()
    }
    fun trailerPreviews(c: Context) = prefs(c).getBoolean("trailerPreviews", false)
    fun trailerQuality(c: Context) = prefs(c).getInt("trailerQuality", DEFAULT_TRAILER_QUALITY)
    fun previewQuality(c: Context) = savedPreviewQuality(prefs(c).getInt("previewQuality", DEFAULT_TRAILER_QUALITY))
    /** ChadFlix: Settings › Picture & Sound › Show FPS, for this TV: a frame counter in Home's top-left corner. */
    fun showFps(c: Context) = prefs(c).getBoolean("showFps", false)
    /** ChadFlix: Settings › Picture & Sound › Background wash, for this TV: Home's soft wash behind the rows, or black. */
    fun wash(c: Context) = prefs(c).getBoolean("wash", true)
    fun setClearDialogue(c: Context, on: Boolean) = prefs(c).edit().putBoolean("clearDialogue", on).apply()
    /** "on", "foreign" (only when audio differs or forced), "off". Migrates old Boolean "subtitles". */
    fun subPref(c: Context): String {
        val p = prefs(c)
        val key = profileKey(c, "subPref")
        val oldKey = "subtitles"
        if (!p.contains(key)) {
            val fallback = if (p.contains(oldKey)) {
                val oldBool = runCatching { p.getBoolean(oldKey, true) }.getOrDefault(true)
                if (oldBool) "on" else "off"
            } else "on"
            p.edit().putString(key, fallback).remove(oldKey).apply()
        }
        return p.getString(key, "on").orEmpty().ifEmpty { "on" }
    }
    fun subtitles(c: Context) = subPref(c) != "off"
    /** Two-letter code of the dub to start with: the TV's language unless one is picked. */
    fun audioLanguage(c: Context): String = prefs(c).getString(profileKey(c, "audioLang"), prefs(c).getString("audioLang", ""))
        .orEmpty().ifEmpty { Languages.code(Locale.getDefault().toLanguageTag()) ?: "en" }
    fun preferredAudio(c: Context, metaId: String?): String = metaId?.let { titleChoice(c, it)?.audio } ?: audioLanguage(c)
    /**
     * The languages the film [metaId] starts in on this TV, as the player works them out: picked in its menu for the title
     * before, else Settings (Foreign Only there is its own mode, never off). A Watch Party's host sends these with Start.
     */
    fun startLanguages(c: Context, metaId: String): RoomLanguages {
        val choice = titleChoice(c, metaId)
        // A subtitle picked for this very film plays, even one whose track names no language: no Off stands over it.
        val exact = choice?.subtitle != null && choice.subtitleVideo == metaId
        val remembered = choice?.subtitles?.takeUnless { it.isEmpty() && exact }
        val pref = subPref(c)
        val subs = remembered ?: if (pref == "off" && !exact) "" else subtitleLanguage(c)
        val audio = preferredAudio(c, metaId)
        return RoomLanguages(Languages.code(audio) ?: audio, Languages.code(subs) ?: subs,
            foreign = remembered == null && !exact && pref == "foreign")
    }
    fun fallbackAudio(c: Context): String = prefs(c).getString(profileKey(c, "audioFallback"), "en").orEmpty()
    /** Two-letter code of the subtitles to start with: the TV's language unless one is picked. */
    fun subtitleLanguage(c: Context): String = prefs(c).getString(profileKey(c, "subLang"), "")
        .orEmpty().ifEmpty { Languages.code(Locale.getDefault().toLanguageTag()) ?: "en" }
    fun subtitleSize(c: Context) = prefs(c).getInt("subSize", 100) // percent of Media3's default size
    fun subtitleColorName(c: Context): String = prefs(c).getString("subColor", "white").orEmpty().ifEmpty { "white" }
        .let { if (subtitleColorValue(it) == subtitleColorValue("cream")) "cream" else it } // a saved Warm White is Cream (A-030)
    fun subtitleColor(c: Context) = subtitleColorValue(subtitleColorName(c))
    /** The player's picture: "fit" (whole picture, bars), "zoom" (fills the screen, crops) or "stretch". */
    fun pictureFit(c: Context) = prefs(c).getString("pictureFit", "fit").orEmpty().ifEmpty { "fit" }
    fun setPictureFit(c: Context, fit: String) = prefs(c).edit().putString("pictureFit", fit).apply()
    fun subtitleBackground(c: Context) = prefs(c).getBoolean("subBackground", true)
    fun setSubtitleSize(c: Context, size: Int) {
        val p = prefs(c)
        val edit = p.edit().putInt("subSize", size)
        // Don't revive an old, unusable Black Bar when the viewer later picks a smaller size.
        if (p.getString("subPosition", null) == "bar")
            edit.putString("subPosition", positionForSize(subtitlePosition(c), blackBarFits(size)))
        edit.apply()
    }
    fun setSubtitleColor(c: Context, color: String) = prefs(c).edit().putString("subColor", color).apply()
    fun setSubtitleBackground(c: Context, on: Boolean) = prefs(c).edit().putBoolean("subBackground", on).apply()
    /** One of [SUBTITLE_POSITIONS]; Low unless picked (the owner's choice). */
    fun subtitlePosition(c: Context): String {
        val saved = prefs(c).getString("subPosition", "low").orEmpty().ifEmpty { "low" }
        return positionForSize(saved, blackBarFits(subtitleSize(c)))
    }
    fun setSubtitlePosition(c: Context, position: String) = prefs(c).edit().putString("subPosition", position).apply()
    /** Watch Party: the chat's corner on this TV, per profile ([ChatCorner]'s key); Bottom Left unless picked (owner 2026-12-17). */
    fun chatPosition(c: Context): String = prefs(c).getString(profileKey(c, "chatPosition"), null).orEmpty()
    fun setChatPosition(c: Context, key: String) = prefs(c).edit().putString(profileKey(c, "chatPosition"), key).apply()

    fun recentSubtitles(c: Context): List<String> = runCatching {
        val raw = prefs(c).getString(profileKey(c, "recentSubLangs"), null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).map { arr.getString(it) }
    }.getOrDefault(emptyList())

    fun addRecentSubtitle(c: Context, langCode: String) {
        val updated = updateRecentLanguages(recentSubtitles(c), langCode, 3)
        prefs(c).edit().putString(profileKey(c, "recentSubLangs"), org.json.JSONArray(updated).toString()).apply()
    }

    fun recentAudio(c: Context): List<String> = runCatching {
        val raw = prefs(c).getString(profileKey(c, "recentAudioLangs"), null) ?: return emptyList()
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).map { arr.getString(it) }
    }.getOrDefault(emptyList())

    fun addRecentAudio(c: Context, langCode: String) {
        val updated = updateRecentLanguages(recentAudio(c), langCode, 3)
        prefs(c).edit().putString(profileKey(c, "recentAudioLangs"), org.json.JSONArray(updated).toString()).apply()
    }
}

/** ARGB color for subtitle text from a preference name. */
fun subtitleColorValue(name: String): Int = when (name.trim().lowercase()) {
    "gray" -> 0xFFBFBFBF.toInt()
    "yellow" -> 0xFFFFE600.toInt()
    "cyan" -> 0xFF00FFFF.toInt()
    "cream", "warm_white", "warm white", "warmwhite" -> 0xFFFFF5C0.toInt() // Warm White, dropped (A-030), shows as Cream
    else -> 0xFFFFFFFF.toInt()
}

/**
 * Every source writes languages its own way: the TV "es", a file's track "spa" or "es-MX", OpenSubtitles "spa", "ger"
 * or "pob", some add-ons "Spanish". [code] turns any of them into one code, so all comparisons go through it: two
 * letters, except Brazilian Portuguese ("pt-BR"), which OpenSubtitles keeps apart from Portugal's.
 */
object Languages {
    const val BRAZIL = "pt-BR"
    // ISO 639-2/B codes (OpenSubtitles sends these) where they differ from 639-2/T, OpenSubtitles' own, and Java's old ones.
    private val aliases = mapOf("alb" to "sq", "arm" to "hy", "baq" to "eu", "bur" to "my", "chi" to "zh", "cze" to "cs",
        "dut" to "nl", "fre" to "fr", "geo" to "ka", "ger" to "de", "gre" to "el", "ice" to "is", "mac" to "mk", "mao" to "mi",
        "may" to "ms", "per" to "fa", "spl" to "es", "rum" to "ro", "slo" to "sk", "tib" to "bo", "wel" to "cy", "pom" to "pt",
        "scc" to "sr", "scr" to "hr", "ze" to "zh", "zht" to "zh", "zhe" to "zh", "iw" to "he", "in" to "id", "ji" to "yi")
    private val brazilian = setOf("pob", "pb", "ptbr", "brazilian", "brazilian portuguese", "portuguese (brazil)",
        "portuguese (brazilian)", "portuguese (br)")
    private val iso by lazy { Locale.getISOLanguages().map { aliases[it] ?: it }.distinct() }
    private val threeLetter by lazy { iso.associateBy { runCatching { Locale(it).isO3Language }.getOrDefault(it) } }
    private val englishNames by lazy { iso.associateBy { Locale(it).getDisplayLanguage(Locale.ENGLISH).lowercase() } }
    private val common = listOf("en", "es", "fr", "de", "pt", BRAZIL, "it", "hi", "ar", "ja", "ko", "zh", "ru")

    /** The code ("es", "pt-BR"), or null for none or unknown ("und"). */
    fun code(raw: String?): String? {
        val s = raw?.trim()?.lowercase()?.replace('_', '-')?.ifEmpty { null } ?: return null
        if (s in brazilian) return BRAZIL
        val parts = s.split('-')
        val base = parts[0].let { aliases[it] ?: when (it.length) {
            2 -> it.takeIf { it in iso }
            3 -> threeLetter[it]
            else -> englishNames[it]
        } } ?: return null
        return if (base == "pt" && parts.getOrNull(1) == "br") BRAZIL else base
    }
    /** "pt-BR" -> "pt". */
    fun base(code: String) = code.substringBefore('-')
    fun same(a: String?, b: String?) = code(a).let { it != null && it == code(b) }
    /** 2 for the same language, 1 for the same language from another country (Portugal's for Brazil's), else 0. */
    fun match(a: String?, b: String?): Int {
        val x = code(a) ?: return 0
        val y = code(b) ?: return 0
        return if (x == y) 2 else if (base(x) == base(y)) 1 else 0
    }
    /** "Spanish", "Portuguese (Brazil)", in the TV's language. */
    fun name(raw: String): String = (code(raw) ?: raw).let { c ->
        val l = Locale.forLanguageTag(c)
        (if (l.country.isEmpty()) l.getDisplayLanguage(Locale.getDefault()) else l.getDisplayName(Locale.getDefault()))
            .ifBlank { c }.replaceFirstChar { it.titlecase(Locale.getDefault()) }
    }
    /** Every language, the common ones first, the rest by name. */
    val all: List<String> by lazy { common + iso.filter { it !in common && name(it) != it }.sortedBy(::name) }
}

internal const val DEFAULT_TRAILER_QUALITY = 1080

internal fun savedPreviewQuality(value: Int) = when (value) {
    720, 1440, 0 -> value
    else -> DEFAULT_TRAILER_QUALITY
}

internal fun trailerQualityOptions(preview: Boolean, auto: String) = buildList {
    if (preview) add(720 to "720p")
    add(1080 to "1080p")
    add(1440 to "1440p")
    if (!preview) add(2160 to "4K")
    add(0 to auto)
}

internal fun youtubeQuality(quality: Int) = quality == 1440 || quality == 2160

/** IMDb keeps the encoded width when it crops the bars off 1280×690 and 1920×1036 trailers. */
internal fun trailerMinWidth(imdb: Stream?, preview: Boolean) = when {
    !imdb?.description.equals("auto", true) -> 0
    preview -> 1280
    else -> 1920
}

internal fun positionForSize(saved: String, barFits: Boolean) = if (saved == "bar" && !barFits) "low" else saved

/** Settings puts Black Bar last, so its absence never changes the other choices' indices. */
internal fun positionOptions(values: List<Pair<Any, String>>, barFits: Boolean) =
    if (barFits) values else values.dropLastWhile { it.first == "bar" }

/** Only On/Off switches change in place. Named choices can also be stored as Booleans. */
internal fun isSettingSwitch(values: List<Pair<Any, String>>, on: String, off: String) =
    values.size == 2 && (true to on) in values && (false to off) in values

class SettingsActivity : Screen() {
    /**
     * [hints]: one help per value, each quoting that value's label (%1$s), in place of [hint] (A-710). [marked]: the value
     * whose name the pick list ends with "(Default)" (Pop-up Banner).
     */
    private class Choice(val key: String, val label: String, val hint: String, val values: List<Pair<Any, String>>, val perProfile: Boolean = false,
                         val hints: List<Int> = emptyList(), val shortLabel: String = label, val marked: Any? = null) {
        init { require(values.isNotEmpty() && values.all { it.first.javaClass == values[0].first.javaClass }) }
    }
    private enum class Group(val words: Int, val icon: Int) {
        QUICK(R.string.quick_settings, R.drawable.ic_settings),
        STREAMS(R.string.group_streams, R.drawable.ic_play),
        PICTURE(R.string.group_picture, R.drawable.ic_tv),
        SUBTITLES(R.string.group_subtitles, R.drawable.ic_subtitles),
        LANGUAGE(R.string.group_language, R.drawable.ic_language), // ChadFlix: app, audio and dubbing languages together
        CUSTOMIZE(R.string.customize_home, R.drawable.ic_home), // ChadFlix: General (Home's settings), then each page's rows
        NOTIFICATIONS(R.string.notif_title, R.drawable.ic_bell), // ChadFlix: what reaches the bell and the banner (notifideas-20261219)
        PROFILE(R.string.group_profile_addons, R.drawable.ic_person), // ChadFlix: who's watching and their add-ons
        ADVANCED(R.string.group_advanced, R.drawable.ic_settings), // ChadFlix: what most people never need to change
        ABOUT(R.string.group_about, R.drawable.ic_info),
    }

    // Built on first use: the words come from resources, which an Activity has only once it's attached.
    private val on get() = getString(R.string.state_on)
    private val off get() = getString(R.string.state_off)
    private fun onOff() = listOf(true to on, false to off)

    private val streaming by lazy { listOf(
        Choice("alwaysList", getString(R.string.play_press), getString(R.string.play_press_hint),
            listOf(false to getString(R.string.play_best_source), true to getString(R.string.play_show_sources))),
        Choice("confirmBeforeExit", getString(R.string.confirm_before_exit), getString(R.string.confirm_before_exit_hint), onOff()),
        Choice("maxSizeGb", getString(R.string.max_size), getString(R.string.max_size_hint),
            listOf(0 to getString(R.string.no_limit), 40 to "40 GB", 30 to "30 GB", 20 to "20 GB", 10 to "10 GB", 5 to "5 GB")),
        Choice("maxHeight", getString(R.string.max_quality), getString(R.string.max_quality_hint),
            listOf(0 to getString(R.string.no_limit), 2160 to "4K", 1080 to "1080p", 720 to "720p")),
        // My TV's Resolution: which sources fit this TV, beside the limit it works with (owner A-707; its key carries over).
        Choice("displayHeight", getString(R.string.display_resolution), getString(R.string.display_resolution_hint),
            listOf(0 to getString(R.string.streams_auto), 2160 to "4K", 1080 to "1080p")),
    ) }
    // ChadFlix: Advanced. The Source Choice presets still set Release Type and HDR (see choice()).
    private val playerChoice by lazy {
        Choice("videoPlayer", getString(R.string.video_player), getString(R.string.video_player_hint),
            listOf("" to getString(R.string.video_player_alder)) + ExternalPlayer.installed(this))
    }
    private val advanced by lazy { listOf(
        Choice("hdrPref", getString(R.string.hdr_choice), getString(R.string.hdr_choice_hint),
            listOf("" to on, "dv" to getString(R.string.hdr_dv_first), "hdr10" to getString(R.string.hdr_hdr10_first), "off" to off)),
        Choice("decodeAudio", getString(R.string.audio_output), getString(R.string.audio_output_hint),
            listOf(false to getString(R.string.streams_auto), true to "PCM")),
        Choice("matchFrameRate", getString(R.string.frame_rate), getString(R.string.frame_rate_hint), onOff()),
        Choice("release", getString(R.string.release_type), getString(R.string.release_type_hint),
            listOf("" to getString(R.string.no_preference), "remux" to getString(R.string.release_remux),
                "encode" to getString(R.string.release_encode), "web" to getString(R.string.release_web)), true),
        Choice("addonText", getString(R.string.source_list), getString(R.string.source_list_hint),
            listOf(false to getString(R.string.source_list_clean), true to getString(R.string.source_list_addon))),
    ) }
    private val pictureAndSound by lazy { listOf(
        Choice("highlightReduction", getString(R.string.highlight_reduction), getString(R.string.highlight_reduction_hint), onOff()),
        Choice("uiScale", getString(R.string.ui_size), getString(R.string.ui_size_hint),
            // ponytail: two steps; 130% pushed Home's title logo into the top bar on a 1080p TV.
            listOf(100 to getString(R.string.ui_size_normal), 115 to getString(R.string.size_large))),
        Choice("wash", getString(R.string.background_wash), getString(R.string.background_wash_hint), listOf(true to on, false to off)), // ChadFlix
        Choice("clearDialogue", getString(R.string.clear_dialogue), getString(R.string.clear_dialogue_setting_hint),
            listOf(false to off, true to on)),
    ) }
    private val dubbed by lazy { listOf(
        Choice("dub", getString(R.string.dubbed), "",
            listOf("" to getString(R.string.no_preference), "original" to getString(R.string.dubbed_original),
                "mine" to getString(R.string.dubbed_mine)), true,
            hints = listOf(R.string.dubbed_none_hint, R.string.dubbed_original_hint, R.string.dubbed_mine_hint)),
    ) }
    private val subtitles by lazy { listOf(
        Choice("subPref", getString(R.string.subs_default), "",
            listOf("on" to getString(R.string.subs_always), "foreign" to getString(R.string.subs_foreign), "off" to off), true,
            hints = listOf(R.string.subs_always_hint, R.string.subs_foreign_hint, R.string.subs_off_hint)),
    ) }
    private val subtitleLooks by lazy { listOf(
        Choice("subSize", getString(R.string.subtitle_size), getString(R.string.subtitle_size_hint),
            listOf(80 to getString(R.string.size_small), 100 to getString(R.string.size_medium),
                130 to getString(R.string.size_large), 160 to getString(R.string.size_extra_large)), shortLabel = getString(R.string.streams_size)),
        Choice("subBackground", getString(R.string.subtitle_background), getString(R.string.subtitle_background_hint), onOff(),
            shortLabel = getString(R.string.appearance_background)),
        Choice("subPosition", getString(R.string.subtitle_position), getString(R.string.subtitle_position_hint),
            listOf("low" to getString(R.string.position_low), "standard" to getString(R.string.position_standard),
                "high" to getString(R.string.position_high), "highest" to getString(R.string.position_highest),
                "bar" to getString(R.string.position_bar)), shortLabel = getString(R.string.position)),
        Choice("subColor", getString(R.string.subtitle_color), getString(R.string.subtitle_color_hint),
            listOf("white" to getString(R.string.color_white), "gray" to getString(R.string.color_gray),
                "yellow" to getString(R.string.color_yellow),
                "cyan" to getString(R.string.color_cyan), "cream" to getString(R.string.color_cream)), shortLabel = getString(R.string.color)),
    ) }

    private lateinit var groups: LinearLayout
    private lateinit var detailRows: LinearLayout
    private lateinit var rowsScroll: ScrollView
    private var rowsMaxPx = 0 // ChadFlix: the settings list's height, for Customize Home's columns
    private lateinit var detailTitle: TextView
    private lateinit var hint: TextView
    private lateinit var profileName: TextView
    private lateinit var avatar: TextView
    private val groupViews = mutableMapOf<Group, View>()
    private val groupDots = mutableMapOf<Group, TextView>()
    private val groupLabels = mutableMapOf<Group, TextView>()
    private val groupBadges = mutableMapOf<Group, View>()
    private val refresh = mutableListOf<() -> Unit>()
    private var subtitleStill: android.graphics.Bitmap? = null // the small TV's still: decoded once, on opening ([smallTv])
    private var shownTv: SubtitleScreen? = null
    private val pinMark by lazy { getDrawable(R.drawable.ic_pin)!!.mutate().apply { setTint(TUNGSTEN); setBounds(0, 0, dp(14), dp(14)) } }
    private var selectedGroup: Group? = null
    private var reopenGroup: Group? = null
    private var firstDetail: View? = null
    private var addonValue: TextView? = null
    private var reloadValue: TextView? = null // Profile's Reload row: its count goes stale once My Add-ons changes
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private var customizeStartTab = 0 // non-zero when jumping to a specific Customize Home pill (e.g. Quick Settings › Tabs)
    private val quickRows by lazy {
        Group.entries.flatMap { settingsFor(it).entries }.associate { it.key to it.value } +
            mapOf(FriendAlerts.WHO to ::whichFriendsRow, FriendAlerts.WHAT to ::whichActivityRow) +
            ("tabs" to {
                actionRow(getString(R.string.tabs), getString(R.string.customize_home), getString(R.string.tabs_hint), perProfile = true, openOnRight = true) {
                    customizeStartTab = 1
                    groupViews[Group.CUSTOMIZE]?.requestFocus()
                    firstDetail?.requestFocus()
                }
                Unit
            })
    }
    private val quick by lazy {
        QuickSettings(prefs, Settings.profileKey(this, "quickSettings"), available = { id ->
            (id != FriendAlerts.WHO && id != FriendAlerts.WHAT) ||
                (FriendAlerts.on(prefs, Profiles.active(this)?.id.toString()) && FriendAlerts.addon(this))
        }) { it in quickRows }
    }
    private var reordering = false
    private var pickedSetting: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Settings.hdrPref(this) // migrate the old HDR switch before any row reads it
        Settings.subPref(this) // migrate the old subtitles switch before any row reads it
        val width = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val height = resources.displayMetrics.heightPixels / resources.displayMetrics.density
        val root = FrameLayout(this).apply { setBackgroundColor(BASE); clipChildren = false; clipToPadding = false }

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        avatar = text(Profiles.active(this)?.name?.take(1)?.uppercase() ?: "A", BODY, bold = true, color = TUNGSTEN).apply {
            gravity = Gravity.CENTER
            background = glass(15)
        }
        header.addView(avatar, LinearLayout.LayoutParams(dp(30), dp(30)))
        header.addView(text(R.string.settings_title, SERIF_TITLE, serif = true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
        profileName = text("", SMALL, color = TEXT_3).apply { setPadding(dp(14), dp(8), 0, 0) }
        header.addView(profileName)
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(android.widget.TextClock(this).apply {
            format12Hour = "h:mm a"
            format24Hour = "HH:mm"
            textSize = SMALL
            setTextColor(TEXT_2)
            typeface = text("", SMALL).typeface
        })
        root.addView(header, FrameLayout.LayoutParams(-1, dp(40), Gravity.TOP).apply {
            leftMargin = dp(48); rightMargin = dp(48); topMargin = dp(24)
        })

        groups = column(Gravity.START).apply {
            setPadding(dp(7), dp(9), dp(7), dp(9))
            background = glassOver(this, 14)
        }
        Group.entries.forEach { group ->
            if (group == Group.ADVANCED) groups.addView(View(this).apply { setBackgroundColor(GLASS_EDGE) },
                LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(6), dp(8), dp(6), dp(8)) })
            addGroup(group)
            if (group == Group.QUICK && quick.ids.isEmpty()) groupViews.getValue(group).visibility = View.GONE
        }
        root.addView(groups, FrameLayout.LayoutParams(dp(200), dp((height - 115).toInt()), Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(48); topMargin = dp(88)
        })

        // ChadFlix: centred and heavier than the rows, so the group's name reads as a heading, not an option.
        detailTitle = text("", BODY, bold = true).apply { typeface = heavyFace; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(12), 0, dp(12), 0) }
        detailRows = column(Gravity.START)
        // A long group (Profile) scrolls in its own space: drawn past it, rows ran over the group's title and pushed the
        // help off the screen. The padding keeps room for the focused row's glow inside that space.
        val rowsMax = dp((height - 210).toInt())
        rowsMaxPx = rowsMax
        rowsScroll = BarScroll(rowsMax).apply {
            clipToPadding = false
            setPadding(dp(12), dp(6), dp(12), dp(12))
            // Its parent lets children draw past it (the glow), so the frame clips the rows itself: the rows may use
            // its padding (a picked-up row's ring in Customize Home).
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            clipToOutline = true
            clipChildren = false
            addView(detailRows)
        }
        hint = text("", SMALL, color = TEXT_2).onArt().apply {
            setPadding(dp(12), 0, dp(20), 0)
            breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED // never one word alone on the last line ("…to pin / it.")
        }
        // The help follows the rows, so a long group (Streams has six) never runs under it.
        val detail = column(Gravity.START).apply {
            clipChildren = false
            addView(detailTitle, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            addView(rowsScroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); marginStart = -dp(12); marginEnd = -dp(12) })
            addView(hint, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        root.addView(detail, FrameLayout.LayoutParams(dp((width - 328).toInt()), dp((height - 110).toInt()), Gravity.TOP or Gravity.START).apply {
            leftMargin = dp(280); topMargin = dp(88)
        })
        window.setBackgroundDrawable(null)
        setContentView(root)
        background({ decodeSubtitleStill(this) }) { still -> // ready before Subtitles is reached: no black first frame
            subtitleStill = still.getOrNull()?.also { shownTv?.setPicture(it) }
        }
        profileName.text = Profiles.active(this)?.name?.let { getString(R.string.settings_profile_name, it) } ?: ""
        // Rebuilt for a new Text and poster size: back on the same page, on the row that changed it.
        val reopened = savedInstanceState?.getString("group")?.let { name -> Group.entries.firstOrNull { it.name == name } }
        // The Notification Center's gear asks for its page ("group"), the remote on the menu.
        val asked = intent.getStringExtra("group")?.let { name -> Group.entries.firstOrNull { it.name == name } }
        // My Lists' gear (and its Connect Letterboxd card) open Customize Home on that pill.
        val pill = if (reopened == null) when (intent.getStringExtra(CUSTOMIZE_EXTRA)) { "mylists" -> 6; "letterboxd" -> 5; else -> 0 } else 0
        if (pill != 0) customizeStartTab = pill
        val start = (reopened ?: asked)?.takeIf { groupViews.getValue(it).visibility == View.VISIBLE }
            ?: if (pill != 0) Group.CUSTOMIZE else if (quick.ids.isEmpty()) Group.STREAMS else Group.QUICK
        showGroup(start)
        // Now, not posted: otherwise Android gives first focus to the Streams button, and focus on a page button opens it.
        groupViews[start]?.requestFocus()
        if (pill != 0) firstDetail?.requestFocus()
        if (reopened != null) detailRows.post {
            val row = savedInstanceState?.getString("focusChoice")?.let { detailRows.findViewWithTag<View>(it) }
            (row ?: firstDetail)?.requestFocus()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // The page the size was changed on: focus moving during the rebuild can select another one first.
        if (reopenGroup != null) outState.putString("focusChoice", "uiScale")
        (reopenGroup ?: selectedGroup)?.let { outState.putString("group", it.name) }
    }

    override fun onPause() {
        if (selectedGroup == Group.QUICK) { endQuickReorder(); refresh.forEach { it() } }
        customStop?.invoke() // ChadFlix: a row or tab carried in Customize Home goes back where it was
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        groupBadges[Group.ABOUT]?.visibility = if (Updates.hasUpdate(this)) View.VISIBLE else View.GONE
        if (::profileName.isInitialized) {
            val name = Profiles.active(this)?.name
            profileName.text = name?.let { getString(R.string.settings_profile_name, it) } ?: ""
            avatar.text = name?.take(1)?.uppercase() ?: "A"
            refresh.forEach { it() }
            refreshQuickAvailability()
        }
        // Back from My Add-ons: the last reload's count may be stale, so the row goes back to its plain label.
        reloadValue?.takeIf { it.text != getString(R.string.reloading) }?.text = ""
        val key = authKey ?: return
        background({ Stremio.addons(key).size }) { result ->
            addonValue?.text = installed(result.getOrNull(), R.string.addons_unavailable)
        }
    }

    /** A wait past 300 ms shows the ring before its words, as the other waits do (D31); a quicker answer shows none. */
    private fun TextView.busy(on: Boolean) {
        val line = parent as? LinearLayout ?: return
        (tag as? Runnable)?.let(this::removeCallbacks)
        line.findViewWithTag<View>(BUSY)?.let(line::removeView)
        tag = if (!on) null else Runnable {
            line.addView(ring().apply { tag = BUSY }, line.indexOfChild(this), LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(8) })
        }.also { postDelayed(it, 300) }
    }

    private fun installed(count: Int?, otherwise: Int) =
        count?.let { getString(R.string.addons_installed, it) } ?: getString(otherwise)

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val row = currentFocus as? SettingView
        if (row != null && event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            // Right opens lists. Only OK picks up or drops a pinned row in Reorder.
            if (row.openOnRight && !reordering && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) row.performClick()
            return true
        }
        if (row != null && pickedSetting === row && (event.keyCode == KeyEvent.KEYCODE_DPAD_UP || event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                val step = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                if (quick.move(row.tag as String, step)) {
                    // Move the neighbour around the focused row so the remote stays on the item being carried.
                    val index = detailRows.indexOfChild(row)
                    val neighbour = detailRows.getChildAt(index + step)
                    detailRows.removeView(neighbour)
                    detailRows.addView(neighbour, index)
                    // Layout still has the old bounds. Reveal the destination of this 42 dp row immediately.
                    val top = (index + step) * row.height
                    detailRows.requestRectangleOnScreen(android.graphics.Rect(0, top, row.width, top + row.height), true)
                }
            }
            return true
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT &&
                groupViews.values.any { it.hasFocus() }) {
                if (event.repeatCount > 0 || firstDetail?.requestFocus() == true) return true
            }
            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT && !customOwnsLeft(currentFocus) &&
                currentFocus?.let { isInside(it, detailRows) } == true) {
                if (selectedGroup?.let { groupViews[it]?.requestFocus() } == true) return true
            }
            // The rows end where they end: Down past the last one stays put instead of falling into the group list.
            if (event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_DOWN && detailRows.childCount > 0 &&
                currentFocus === lastRow()) {
                // Quick Settings' small TV under its rows takes no focus: Down brings it into view (cut off at Large, tv5-main).
                if ((detailRows.getChildAt(detailRows.childCount - 1) as? LinearLayout)?.getChildAt(0) is SubtitleScreen)
                    rowsScroll.smoothScrollTo(0, detailRows.height)
                return true
            }
            // ChadFlix: in Customize Home, Back puts a carried row or tab back before leaving the panel.
            // Fallback to decorView.findFocus() when Activity.getCurrentFocus() is null (Robolectric window focus).
            val backFocus = currentFocus ?: window.decorView.findFocus()
            if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK &&
                backFocus?.let { isInside(it, detailRows) } == true && customBack?.invoke() == true) return true
            if (event.keyCode == android.view.KeyEvent.KEYCODE_BACK &&
                backFocus?.let { isInside(it, detailRows) } == true) {
                if (selectedGroup?.let { groupViews[it]?.requestFocus() } == true) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun addGroup(group: Group) {
        val dot = text("•", SMALL, color = TUNGSTEN).apply { gravity = Gravity.CENTER; visibility = View.INVISIBLE }
        val icon = ImageView(this).apply {
            setImageResource(group.icon)
            imageTintList = ColorStateList.valueOf(TEXT_3)
        }
        val label = text(group.words, BODY, bold = true, color = TEXT_2)
        val badge = View(this).apply {
            background = rounded(HomeStyle.LIST_RED, 3)
            visibility = if (group == Group.ABOUT && Updates.hasUpdate(this@SettingsActivity)) View.VISIBLE else View.GONE
        }
        val row = LinearLayout(this).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER_VERTICAL
            addView(dot, LinearLayout.LayoutParams(dp(10), -1))
            addView(icon, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginStart = dp(4) })
            addView(label, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            addView(badge, LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(8) })
            setPadding(dp(2), 0, dp(4), 0)
            rowFocus(8, rest = { if (selectedGroup == group) tile(8) else null }) { has ->
                if (has) showGroup(group)
            }
            setOnClickListener { showGroup(group); firstDetail?.requestFocus() }
        }
        groupViews[group] = row
        groupDots[group] = dot
        groupLabels[group] = label
        groupBadges[group] = badge
        // Large Text: 30 dp items, so ten (Quick Settings shown) still fit the panel, as the Customize pills tighten.
        groups.addView(row, LinearLayout.LayoutParams(-1, dp(if (Settings.uiScale(this) > 1f) 30 else 34)).apply { bottomMargin = dp(1) })
    }

    private fun showGroup(group: Group) {
        if (selectedGroup == group && detailRows.childCount > 0) return
        endQuickReorder()
        selectedGroup = group
        groupViews.forEach { (item, view) ->
            groupDots[item]?.visibility = if (item == group) View.VISIBLE else View.INVISIBLE
            groupLabels[item]?.setTextColor(if (item == group) TEXT else if (item == Group.ADVANCED || item == Group.ABOUT) TEXT_3 else TEXT_2)
            if (!view.hasFocus()) view.background = if (item == group) tile(8) else null
        }
        detailTitle.text = getString(group.words)
        customStop?.invoke() // ChadFlix: a row or tab carried in Customize Home goes back with its group
        customStop = null; customBack = null; customOwnsLeft = { false }
        detailRows.removeAllViews()
        rowsScroll.scrollTo(0, 0)
        refresh.clear()
        firstDetail = null
        addonValue = null
        reloadValue = null
        hint.text = getString(when (group) {
            Group.QUICK -> R.string.quick_hint
            Group.STREAMS -> R.string.hint_streams
            Group.PICTURE -> R.string.hint_picture
            Group.SUBTITLES -> R.string.hint_subtitles
            Group.CUSTOMIZE -> R.string.hint_home_display // General opens first
            Group.NOTIFICATIONS -> R.string.hint_notifications
            Group.PROFILE -> R.string.hint_profile_addons
            Group.LANGUAGE -> R.string.hint_language
            Group.ADVANCED -> R.string.hint_advanced
            Group.ABOUT -> R.string.hint_about
        })
        when (group) {
            Group.QUICK -> quickSettingsRows()
            Group.STREAMS, Group.PICTURE, Group.LANGUAGE, Group.NOTIFICATIONS -> drawSettings(group)
            Group.SUBTITLES -> { drawSettings(group); subtitlePreview() } // the rows first: the small TV goes beside the last four
            Group.CUSTOMIZE -> customizeHome()
            Group.PROFILE -> {
                actionRow(getString(R.string.menu_switch_profile), "", getString(R.string.switch_profile_hint)) {
                    startActivity(Intent(this, ProfilesActivity::class.java).putExtra("pick", true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                }
                actionRow(getString(R.string.my_addons), "…", getString(R.string.my_addons_hint)) {
                    if (authKey != null) startActivity(Intent(this, AddonsActivity::class.java))
                }.also { addonValue = it }
                val key = authKey
                if (key != null) background({ Stremio.addons(key).size }) { result ->
                    addonValue?.text = installed(result.getOrNull(), R.string.addons_unavailable)
                }
                lateinit var reload: TextView
                reload = actionRow(getString(R.string.reload_addons), "", getString(R.string.reload_addons_hint), chevron = false) {
                    val reloadKey = authKey ?: return@actionRow
                    reload.text = getString(R.string.reloading)
                    reload.busy(true)
                    background({ Stremio.addons(reloadKey, refresh = true).size }) { result ->
                        reload.busy(false)
                        reload.text = installed(result.getOrNull(), R.string.reload_failed)
                        result.getOrNull()?.let { addonValue?.text = installed(it, R.string.addons_unavailable) } // My Add-ons above agrees
                    }
                }
                reloadValue = reload
                drawSettings(group)
                Profiles.streamLenders(this).forEach { lender ->
                    val value = actionRow(getString(R.string.shared_by, lender.name), "…",
                        getString(R.string.shared_by_hint, lender.name), chevron = false) {}
                    background({ (Stremio.savedAddons(lender.authKey) ?: Stremio.addons(lender.authKey)).filter { it.shareable } }) { result ->
                        value.text = result.getOrNull()?.map { addonShortName(it.name) }?.ifEmpty { null }?.joinToString(", ")
                            ?: getString(if (result.isSuccess) R.string.no_stream_addons else R.string.load_failed)
                    }
                }
            }
            Group.ADVANCED -> {
                drawSettings(group)
                actionRow(getString(R.string.clear_storage), "", getString(R.string.clear_storage_desc)) { // one sentence in both (A-727)
                    choose(getString(R.string.clear_storage_title), listOf(getString(R.string.action_cancel), getString(R.string.action_clear)),
                        getString(R.string.clear_storage_desc)) { choice ->
                        if (choice != 1) return@choose
                        // Clearing removes every profile, so a PIN-locked one asks for its PIN first, as removing it does.
                        if (Profiles.all(this).none { it.pin != null }) clearStorage() else askPinToClear()
                    }
                }
            }
            Group.ABOUT -> {
                detailRows.addView(brand(28.5f), LinearLayout.LayoutParams(-2, -2).apply {
                    marginStart = dp(12); bottomMargin = dp(14)
                })
                if (Updates.ENABLED) { // ChadFlix fork: the switch for self-updates is in Updates.kt
                var found: Updates.Release? = null
                var checking = false
                lateinit var value: TextView
                /** [byHand]: OK asked, so Up to Date says it just checked (A-724). */
                fun check(byHand: Boolean) {
                    checking = true
                    value.text = getString(R.string.updates_checking)
                    value.busy(true)
                    background({ Updates.latest(applicationContext) }) { r ->
                        checking = false
                        value.busy(false)
                        val release = r.getOrNull()
                        found = release?.takeIf { newerVersion(it.version, Updates.mine(this)) }
                        groupBadges[Group.ABOUT]?.visibility = if (found != null) View.VISIBLE else View.GONE
                        value.text = when {
                            found != null -> getString(R.string.updates_install, found!!.version)
                            release == null -> getString(R.string.updates_check_failed)
                            byHand -> getString(R.string.updates_checked_now)
                            else -> getString(R.string.updates_up_to_date)
                        }
                        // "Checked Just Now" is true for a minute, then the row says Up to Date again
                        if (byHand && found == null && release != null) value.postDelayed({
                            if (!checking && found == null) value.text = getString(R.string.updates_up_to_date)
                        }, 60_000)
                    }
                }
                value = actionRow(getString(R.string.updates), "", getString(R.string.updates_hint), chevron = false) {
                    val release = found
                    if (release != null) installUpdate(release) else if (!checking) check(byHand = true)
                }
                check(byHand = false)
                }
                actionRow(getString(R.string.whats_new), getString(R.string.version, Updates.mine(this)), getString(R.string.whats_new_hint)) { whatsNew() }
                // Only while a crash waits to be sent: answered "No" on Home, or the send failed.
                if (Crashes.sendable(this)) actionRow(getString(R.string.report_send), "", getString(R.string.report_send_hint), chevron = false) {
                    sendReport { showGroup(Group.ABOUT) }
                }
                actionRow(getString(R.string.app_name), getString(R.string.version, Updates.mine(this)), getString(R.string.about_hint)) {
                    choose(getString(R.string.app_name), listOf(getString(R.string.action_ok)), getString(R.string.about_desc) + "\n\n" + getString(R.string.tmdb_notice)) {}
                }
                actionRow(getString(R.string.about_credit), "", getString(R.string.about_credit_desc), chevron = false) {} // ChadFlix: GPL credit
            }
        }
        if (group != Group.CUSTOMIZE) firstDetail?.nextFocusUpId = groupViews.getValue(group).id
    }

    private fun settingsFor(group: Group): Map<String, () -> Unit> {
        val rows = linkedMapOf<String, () -> Unit>()
        fun add(id: String, render: () -> Unit) { rows[id] = render }
        fun option(c: Choice) = add(c.key) { choiceRow(c) }
        when (group) {
            Group.STREAMS -> {
                option(streaming.first()) // When I Press Play, then the presets
                add("sourceChoice", ::presetRow)
                streaming.drop(1).forEach(::option)
            }
            Group.PICTURE -> {
                option(Choice("trailerPreviews", getString(R.string.trailer_previews), getString(R.string.trailer_previews_hint),
                    listOf(false to off, true to on)))
                pictureAndSound.forEach(::option)
            }
            Group.SUBTITLES -> {
                subtitles.forEach(::option)
                add("subLang") { languageRow("subLang", getString(R.string.subtitle_language), getString(R.string.subtitle_language_hint)) }
                subtitleLooks.forEach(::option)
            }
            Group.LANGUAGE -> {
                add("audioLang") { languageRow("audioLang", getString(R.string.audio_language), getString(R.string.audio_language_hint)) }
                dubbed.forEach(::option)
                add("audioFallback") { languageRow("audioFallback", getString(R.string.audio_fallback), getString(R.string.audio_fallback_hint, getString(R.string.dubbed_mine), off), R.string.state_off) }
                add("appLanguage", ::appLanguageRow)
            }
            Group.PROFILE -> Profiles.active(this)?.let { me ->
                if (RoomUi.available) add("joinRoom") {
                    actionRow(getString(R.string.room_join), "", "${getString(R.string.room_joining_as)} ${me.name}.", openOnRight = true) {
                        startActivity(Intent(this, JoinRoomActivity::class.java))
                    }
                }
                add("shareStreams") {
                    choiceRow(Choice("shareStreams", getString(R.string.share_streams), getString(R.string.share_streams_hint),
                        listOf(false to off, true to on)), read = { Profiles.sharesStreams(this, me.id) },
                        write = { Profiles.setSharesStreams(this, me.id, it == true) })
                }
            }
            // Off: that kind is neither in the bell nor a banner; Notify Me and Home's Ready row never change ([NotifyKinds]).
            // New Episodes is Customize Home's old New Episode Alerts (same value). Letterboxd Friends needs its add-on: without
            // it the row is greyed and says how to add it; Which Friends and Which Activity show only while it's on.
            Group.NOTIFICATIONS -> {
                option(Choice(NotifyKinds.NOTIFY, getString(R.string.notify_me), getString(R.string.notif_notify_hint), onOff(), perProfile = true))
                option(Choice(EPISODE_ALERTS, getString(R.string.new_episodes), getString(R.string.notif_episodes_hint), onOff(), perProfile = true))
                add(FriendAlerts.ON) {
                    if (FriendAlerts.addon(this))
                        choiceRow(Choice(FriendAlerts.ON, getString(R.string.notif_friends), getString(R.string.notif_friends_hint), onOff(), perProfile = true))
                    else friendsAddonRow()
                }
                if (FriendAlerts.addon(this)) {
                    add(FriendAlerts.WHO, ::whichFriendsRow)
                    add(FriendAlerts.WHAT, ::whichActivityRow)
                }
                option(Choice(NotifyKinds.UPDATES, getString(R.string.notif_updates), getString(R.string.notif_updates_hint), onOff()))
                option(Choice(NotifyKinds.BANNER, getString(R.string.notif_banner), getString(R.string.notif_banner_hint),
                    NotifyKinds.BANNERS.zip(listOf(R.string.notif_banner_all, R.string.notif_banner_default, R.string.notif_banner_bell))
                        .map { (value, words) -> value to getString(words) }, marked = NotifyKinds.BANNER_DEFAULT))
            }
            Group.ADVANCED -> {
                advanced.take(3).forEach(::option) // HDR, Audio Output, Match Frame Rate
                add("videoPlayer") { choiceRow(playerChoice) }
                advanced.drop(3).forEach(::option) // Release Type, Source List
                option(Choice("trailerQuality", getString(R.string.trailer_quality), getString(R.string.trailer_quality_hint),
                    trailerQualityOptions(false, getString(R.string.streams_auto))))
                add("previewQuality") {
                    choiceRow(Choice("previewQuality", getString(R.string.preview_quality), getString(R.string.preview_quality_hint),
                        trailerQualityOptions(true, getString(R.string.streams_auto))), read = { Settings.previewQuality(this) })
                }
                add("mdblistKey") {
                    lateinit var keyValue: TextView
                    fun keyState() = getString(if (Settings.mdblistKey(this).isEmpty()) R.string.key_not_set else R.string.key_set)
                    keyValue = actionRow(getString(R.string.mdblist_key), keyState(), getString(R.string.mdblist_key_hint)) {
                        askOnPhone(R.string.mdblist_key, initial = Settings.mdblistKey(this)) { typed ->
                            Settings.setMdblistKey(this, typed)
                            forgetLetterboxd()
                            keyValue.text = keyState()
                        }
                    }
                }
                option(Choice("showFps", getString(R.string.show_fps), getString(R.string.show_fps_hint), listOf(false to off, true to on)))
                if (Updates.mine(this).contains("demo")) // look-only demo builds only (RoomDemo.kt reads it); Quick Settings shows it first
                    option(Choice("demoGuest", getString(R.string.demo_guest), getString(R.string.demo_guest_hint), listOf(false to off, true to on)))
            }
            Group.CUSTOMIZE -> {
                option(Choice("startTab", getString(R.string.default_tab), getString(R.string.default_tab_hint),
                    listOf("movies" to getString(R.string.tab_movies), "home" to getString(R.string.tab_home), // ChadFlix: Movies first, the default
                        "shows" to getString(R.string.tab_shows), "library" to getString(R.string.tab_my_list)), perProfile = true))
                option(Choice("hideWatched", getString(R.string.hide_watched), getString(R.string.hide_watched_hint),
                    listOf(true to on, false to off), perProfile = true)) // ChadFlix
                option(Choice("blurThumbnails", getString(R.string.blur_thumbnails), getString(R.string.blur_thumbnails_hint),
                    listOf(false to off, true to on), perProfile = true))
                option(Choice("episodeBadges", getString(R.string.episode_badges), getString(R.string.episode_badges_hint),
                    listOf("aired" to getString(R.string.episode_badges_aired), "season" to getString(R.string.episode_badges_season), "off" to off)))
                option(Choice("featuredHome", getString(R.string.featured_home), getString(R.string.featured_home_hint),
                    listOf(false to off, true to on), perProfile = true))
                add("ratings") { // built when drawn: without an MDBList key, the two that need it say so (A-718)
                    fun needs(name: String) = if (Settings.mdblistKey(this).isEmpty()) getString(R.string.ratings_needs_key, name) else name
                    choiceRow(Choice("ratings", getString(R.string.ratings_source), getString(R.string.ratings_source_hint),
                        listOf("imdb" to "IMDb", "letterboxd" to needs(LETTERBOXD), "both" to needs(getString(R.string.ratings_both)))))
                }
                option(Choice("foreignVotes", getString(R.string.hide_foreign), getString(R.string.hide_foreign_hint),
                    listOf(0 to off) + listOf(100, 300, 1000).map { it to getString(R.string.under_votes, it) }, perProfile = true))
                if (Settings.hiddenRows(this).isNotEmpty()) add("hiddenRows") {
                    lateinit var value: TextView
                    value = actionRow(getString(R.string.hidden_rows), Settings.hiddenRows(this).size.toString(), getString(R.string.hidden_rows_hint), openOnRight = true) {
                        unhideRowsMenu {
                            val count = Settings.hiddenRows(this).size
                            if (count == 0 && selectedGroup == Group.QUICK) removeQuick("hiddenRows")
                            else if (count == 0) {
                                quick.remove("hiddenRows")
                                updateQuickGroup()
                                detailRows.removeAllViews()
                                showGroup(Group.CUSTOMIZE)
                                firstDetail?.requestFocus()
                            } else value.text = "$count"
                        }
                    }
                }
                add("hiddenContinue") {
                    var hiddenValue: TextView? = null
                    fun count() { hiddenValue?.text = "${Settings.hidden(this).length()}" }
                    hiddenValue = actionRow(getString(R.string.hidden_continue), "", getString(R.string.hidden_continue_hint), openOnRight = true) {
                        unhideMenu(::count)
                    }
                    count()
                }
            }
            else -> Unit
        }
        return rows
    }

    /** A Letterboxd Friends row under it: shown only while the switch is on (the switch redraws the page's values). */
    private fun underFriends(row: View) {
        val key = notificationProfileKey(FriendAlerts.ON, Profiles.active(this)?.id.toString())
        fun show() { row.visibility = if (prefs.getBoolean(key, true)) View.VISIBLE else View.GONE }
        refresh += ::show
        show()
    }

    /** Which Friends: All Friends, or "2 of 7 Friends"; [friendsMenu] over the friends the feed last had. */
    private fun whichFriendsRow() {
        val profile = Profiles.active(this)?.id.toString()
        val key = notificationProfileKey(FriendAlerts.WHO, profile)
        fun picked() = FriendAlerts.lines(prefs.getString(key, null))
        fun names() = (FriendAlerts.known(prefs, profile) + picked()).distinct()
        lateinit var value: TextView
        fun draw() {
            val p = picked()
            value.text = if (p.isEmpty()) getString(R.string.notif_all_friends) else getString(R.string.notif_n_friends, p.size, names().size)
        }
        value = actionRow(getString(R.string.notif_which_friends), "", getString(R.string.notif_which_friends_hint), perProfile = true,
            openOnRight = true) {
            val picked = picked()
            friendsMenu(getString(R.string.notif_which_friends), "${getString(R.string.notif_all_friends)} ${getString(R.string.showing_default)}",
                names(), picked) {
                prefs.edit().putString(key, picked.joinToString("\n")).apply()
                draw()
            }
        }
        underFriends(detailRows.getChildAt(detailRows.childCount - 1))
        refresh += ::draw
        draw()
    }

    /** Which Activity: "3 of 6 On"; the same ticked list as Home's Showing menu, without its Friends line, All and Clear. */
    private fun whichActivityRow() {
        val profile = Profiles.active(this)?.id.toString()
        val key = notificationProfileKey(FriendAlerts.WHAT, profile)
        lateinit var value: TextView
        fun draw() { value.text = getString(R.string.notif_n_on, FriendAlerts.what(prefs, profile).size, FriendAlerts.ACTIVITIES.size) }
        value = actionRow(getString(R.string.notif_which_activity), "", getString(R.string.notif_which_activity_hint), perProfile = true,
            openOnRight = true) {
            val on = FriendAlerts.what(prefs, profile).toMutableSet()
            val codes = FriendAlerts.ACTIVITIES
            var rows = emptyList<TextView>()
            choose(getString(R.string.notif_which_activity), FriendAlerts.WORDS.map(::getString), stay = true,
                checkedRows = codes.indices.filter { codes[it] in on }.toSet(), focus = 0, boxed = codes.indices, shown = { rows = it }) { i ->
                if (!on.remove(codes[i])) on += codes[i]
                rows[i].mark(codes[i] in on)
                prefs.edit().putString(key, codes.filter { it in on }.joinToString("\n")).apply() // none ticked is kept as none
                draw()
            }
        }
        underFriends(detailRows.getChildAt(detailRows.childCount - 1))
        refresh += ::draw
        draw()
    }

    /** Letterboxd Friends without the add-on (scene 4): greyed but reachable; OK says how to add it (scene 4b). */
    private fun friendsAddonRow() {
        val value = text(getString(R.string.notif_addon_needed), BODY, color = TEXT_2).apply {
            opens()
            val lock = getDrawable(R.drawable.ic_lock)!!.mutate().apply { setTint(TEXT_2); setBounds(0, 0, dp(12), dp(12)) }
            setCompoundDrawablesRelative(lock, null, compoundDrawablesRelative[2], null)
        }
        val row = settingRow(getString(R.string.notif_friends), value, getString(R.string.notif_lbx_needed_hint), perProfile = true,
            openOnRight = true) {
            choose(getString(R.string.notif_lbx_needed), listOf(getString(R.string.notif_open_profile), getString(R.string.action_ok)),
                getString(R.string.notif_addon_message)) { i ->
                if (i == 0) main.post { groupViews.getValue(Group.PROFILE).requestFocus() } // the menu on Profile & Add-ons
            }
        }
        row.name?.setTextColor(TEXT_3)
        row.profileTag?.alpha = 0.5f
    }

    private fun drawSettings(group: Group) {
        settingsFor(group).forEach { (id, render) -> drawSetting(id, render) }
    }

    private fun drawSetting(id: String, render: () -> Unit) {
        render()
        val row = detailRows.getChildAt(detailRows.childCount - 1) as SettingView
        row.tag = id
        row.showPinned()
        row.onCardHold(timer = false) { quickMenu(id, row.label) } // a held key only, never quick taps (A-706)
    }

    /** The bottom row: the last one, or the last inside a group of rows (Subtitles' look rows beside their small TV). */
    private fun lastRow(): View? {
        val last = detailRows.getChildAt(detailRows.childCount - 1)
        // Quick Settings' small TV under its rows: the row above it.
        if ((last as? LinearLayout)?.getChildAt(0) is SubtitleScreen) return detailRows.getChildAt(detailRows.childCount - 2)
        val rows = (last as? LinearLayout)?.getChildAt(0) as? LinearLayout ?: return last
        return rows.getChildAt(rows.childCount - 1)?.takeIf { it is SettingView } ?: last
    }

    /** Measure each row once, including both insets, its widest value and the switch or chevron. */
    private val subtitleWidths by lazy {
        val label = text("", BODY, bold = true).paint
        val value = text("", BODY).paint
        subtitleLooks.map { c ->
            val end = if (isSettingSwitch(c.values, on, off)) 32 else 12
            kotlin.math.ceil(label.measureText(c.shortLabel) + c.values.maxOf { value.measureText(it.second) }).toInt() +
                dp(12) * 2 + dp(8) + dp(end)
        }
    }

    /** Size, Color, Background and Position share the page with a top-aligned 16:9 preview. */
    private fun subtitlePreview() {
        val looks = (detailRows.childCount - subtitleLooks.size until detailRows.childCount).map(detailRows::getChildAt)
        looks.forEach(detailRows::removeView)
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; looks.forEach { addView(it, it.layoutParams) } }
        // A gap over the pair: the focused row above it glows past its edge and touched the TV (tv5-main).
        detailRows.addView(smallTv(rows), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    /** Quick Settings keeps its half-width preview below the pinned rows. */
    private fun smallTv(rows: View?): LinearLayout {
        val tv = SubtitleScreen(this)
        subtitleStill?.let(tv::setPicture)
        shownTv = tv
        refresh += tv::draw
        return object : LinearLayout(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val space = MeasureSpec.getSize(widthSpec) - dp(24)
                val width = if (rows == null) minOf(dp(299), space / 2) else {
                    // Leave 16 dp between words, or room for the pin and 8 dp on either side.
                    val need = subtitleLooks.indices.maxOf { i ->
                        subtitleWidths[i] + dp(if (subtitleLooks[i].key in quick.ids) 30 else 16)
                    }
                    minOf(dp(384), space - maxOf(dp(200), need))
                }.coerceAtLeast(0)
                (tv.layoutParams as LayoutParams).apply { this.width = width; height = width * 9 / 16 }
                super.onMeasure(widthSpec, heightSpec)
            }
        }.apply {
            gravity = Gravity.TOP
            rows?.let { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
            addView(tv, LinearLayout.LayoutParams(0, 0).apply { if (rows != null) marginStart = dp(24) else marginStart = dp(12) })
        }
    }

    /** Keep the standard centred list unless it overlaps the sample, which sits below the pins in Quick Settings. */
    private fun keepSampleVisible() {
        val sample = android.graphics.Rect()
        if (shownTv?.takeIf { it.isAttachedToWindow }?.getGlobalVisibleRect(sample) != true) return
        val menu = lastChoose?.window ?: return
        val screen = resources.displayMetrics
        val width = menu.attributes.width
        val left = (screen.widthPixels - width) / 2
        if (left >= sample.right || left + width <= sample.left) return
        menu.decorView.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), 0)
        val top = (screen.heightPixels - menu.decorView.measuredHeight) / 2
        if (!sample.intersects(left, top, left + width, screen.heightPixels - top)) return
        menu.attributes = menu.attributes.apply {
            gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
            val right = screen.widthPixels - sample.right
            this.width = minOf(width, maxOf(sample.left, right) - dp(24))
            x = if (sample.left >= right) sample.left - this.width - dp(24) else sample.right + dp(24)
        }
    }

    private fun quickMenu(id: String, label: String) {
        val remove = id in quick.ids
        val action = getString(if (remove) R.string.quick_remove else R.string.quick_add)
        choose(label, listOf(action), header = false) {
            if (selectedGroup == Group.QUICK) removeQuick(id)
            else {
                if (remove) quick.remove(id) else quick.add(id)
                updateQuickGroup()
                if (!remove) toast(getString(R.string.added_to_quick_settings)) // A-704
                (detailRows.findViewWithTag<View>(id) as? SettingView)?.apply { showHint(); showPinned() } // pin, or take it off
            }
        }
    }

    private fun updateQuickGroup() {
        groupViews.getValue(Group.QUICK).visibility = if (quick.ids.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun refreshQuickAvailability() {
        updateQuickGroup()
        if (selectedGroup != Group.QUICK) return
        val ids = quick.ids
        val shown = (0 until detailRows.childCount).mapNotNull { (detailRows.getChildAt(it) as? SettingView)?.tag as? String }
        if (shown == ids) return
        if (ids.isEmpty()) {
            showGroup(Group.STREAMS)
            groupViews.getValue(Group.STREAMS).requestFocus()
            return
        }
        val focused = currentFocus?.tag as? String
        detailRows.removeAllViews()
        showGroup(Group.QUICK)
        focused?.let { detailRows.findViewWithTag<View>(it)?.requestFocus() }
    }

    private fun quickSettingsRows() {
        val toggle = Choice("reorder", getString(R.string.quick_reorder), getString(R.string.quick_reorder_hint), listOf(false to off, true to on))
        choiceRow(toggle, read = { reordering }, write = { endQuickReorder(); reordering = it == true })
        quick.ids.forEach { id -> drawSetting(id, quickRows.getValue(id)) }
        if (quick.ids.any { id -> subtitleLooks.any { it.key == id } })
            detailRows.addView(smallTv(null), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    private fun removeQuick(id: String) {
        val next = quick.remove(id)
        if (next == null) { // the group goes first, so focus lands on Streams where it will stay (A-705)
            groupViews.getValue(Group.QUICK).visibility = View.GONE
            groupViews.getValue(Group.STREAMS).requestFocus()
        } else {
            detailRows.findViewWithTag<View>(next).requestFocus()
            detailRows.removeView(detailRows.findViewWithTag(id))
            // The last of the four looks unpinned: its small TV goes too.
            if (quick.ids.none { q -> subtitleLooks.any { it.key == q } })
                (detailRows.getChildAt(detailRows.childCount - 1) as? LinearLayout)?.takeIf { it.getChildAt(0) is SubtitleScreen }
                    ?.let(detailRows::removeView)
        }
    }

    private fun pickedOutline(radius: Int, fill: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); setStroke(dp(2), HomeStyle.LIST_RED)
    }

    private fun endQuickReorder() {
        pickedSetting?.foreground = null
        pickedSetting = null
        reordering = false
    }

    private inner class SettingView(val label: String, val openOnRight: Boolean, var help: String) : FrameLayout(this@SettingsActivity) {
        /** The row's help, then how to pin it to Quick Settings or take it off (A-704, A-705); a row without an id can't be pinned. */
        fun showHint() {
            if (!isFocused) return
            val id = tag as? String
            hint.text = when {
                id == null -> help
                selectedGroup == Group.QUICK && reordering -> getString(R.string.quick_reorder_hint)
                id in quick.ids -> getString(R.string.quick_item_hint, help)
                else -> getString(R.string.quick_pin_hint, help)
            }
        }
        /** A help that follows the value shown (A-702, A-710). */
        fun swapHelp(words: String) { help = words; showHint() }
        var name: TextView? = null
        var profileTag: View? = null // THIS PROFILE, on a per-profile row
        /** Pin option A: a gold pin 8 dp after the name of a setting in Quick Settings, but not inside it (every row there is). */
        fun showPinned() {
            val pinned = selectedGroup != Group.QUICK && tag in quick.ids
            name?.apply {
                setCompoundDrawablesRelative(null, null, if (pinned) pinMark else null, null)
                compoundDrawablePadding = dp(8)
            }
        }
    }

    private fun settingRow(label: String, value: View, help: String, perProfile: Boolean = false,
                           openOnRight: Boolean = false, focus: (Boolean) -> Unit = {}, click: () -> Unit): SettingView {
        val nameView = text(label, BODY, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        val tagView = if (perProfile) text(getString(R.string.this_profile).uppercase(), TAG_SP, color = TUNGSTEN).apply {
            letterSpacing = TAG_TRACK
            setPadding(dp(5), dp(2), dp(5), dp(2))
            background = glass(6)
        } else null
        val line = object : LinearLayout(this) {
            // The name takes what the tag and value leave, on up to two lines (A-709's narrower rows), never pushing the value off.
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                var room = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
                for (i in 1 until childCount) {
                    val child = getChildAt(i)
                    val lp = child.layoutParams as LayoutParams
                    if (lp.weight > 0f) continue
                    child.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
                    room -= child.measuredWidth + lp.marginStart + lp.marginEnd
                }
                if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && nameView.maxWidth != room.coerceAtLeast(0))
                    nameView.maxWidth = room.coerceAtLeast(0)
                super.onMeasure(widthSpec, heightSpec)
            }
        }.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(nameView, LinearLayout.LayoutParams(-2, -2))
            if (tagView != null) addView(tagView, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
            addView(View(this@SettingsActivity), LinearLayout.LayoutParams(0, 1, 1f))
            addView(value, LinearLayout.LayoutParams(-2, -2))
            setPadding(dp(12), 0, dp(12), 0)
        }
        val chevron = (value as? TextView)?.compoundDrawablesRelative?.get(2)
        val row = SettingView(label, openOnRight, help).apply {
            name = nameView
            profileTag = tagView
            addView(line, FrameLayout.LayoutParams(-1, -1))
            rowFocus { has ->
                showHint()
                if (!has && pickedSetting === this) { foreground = null; pickedSetting = null }
                elevation = if (has) dp(8).toFloat() else 0f
                if (has && android.os.Build.VERSION.SDK_INT >= 28) outlineSpotShadowColor = TUNGSTEN_GLOW
                chevron?.setTint(if (has) TUNGSTEN else TEXT_2)
                focus(has)
            }
            setOnClickListener {
                if (selectedGroup == Group.QUICK && reordering && tag != null) {
                    pickedSetting = if (pickedSetting === this) null else this
                    foreground = if (pickedSetting === this) pickedOutline(8, 0) else null
                } else click()
            }
        }
        detailRows.addView(row, LinearLayout.LayoutParams(-1, dp(42)))
        if (firstDetail == null) firstDetail = row
        return row
    }

    /** The titles hidden from Continue Watching; OK on one puts it back with its resume point, here and in Stremio. */
    private fun unhideMenu(done: () -> Unit) {
        val all = Settings.hidden(this)
        val ids = all.keys().asSequence().toList()
        if (ids.isEmpty()) return choose(getString(R.string.nothing_hidden), listOf(getString(R.string.action_ok)), getString(R.string.nothing_hidden_desc)) {}
        val key = authKey ?: return
        choose(getString(R.string.hidden_continue), ids.map { all.getJSONObject(it).optString("name", it) }, getString(R.string.unhide_title_hint)) { i ->
            val id = ids[i]
            background({
                val item = Stremio.library(key, listOf(id)).firstOrNull() ?: error("not in the library")
                Library.unhide(item, all.getJSONObject(id).optLong("timeOffset"))
                Stremio.saveLibrary(key, listOf(item))
            }) { result ->
                result.fold({
                    all.remove(id)
                    Settings.setHidden(this, all)
                    done()
                }) { choose(getString(R.string.unhide_failed), listOf(getString(R.string.action_ok)), getString(R.string.check_connection)) {} }
            }
        }
    }

    private fun withAddons(then: (List<Addon>) -> Unit) {
        val key = authKey ?: return
        background({
            runCatching { Stremio.addons(key) }.getOrElse { Stremio.savedAddons(key).orEmpty() }
        }) { result -> then(result.getOrDefault(emptyList())) }
    }

    private fun tabName(id: String) = when (id) {
        "home" -> getString(R.string.tab_home)
        "discover" -> getString(R.string.tab_discover)
        "shows" -> getString(R.string.tab_shows)
        "movies" -> getString(R.string.tab_movies)
        "live" -> getString(R.string.tab_live)
        "library" -> getString(R.string.tab_my_list)
        "letterboxd" -> getString(R.string.tab_letterboxd)
        "services" -> getString(R.string.tab_services)
        "calendar" -> getString(R.string.tab_calendar)
        else -> typeTabName(this, id.removePrefix("type:"))
    }

    // ---------- ChadFlix: Customize Home v2: an On and an Off column; On rows picked up and moved as in the Tabs editor ----------

    private var customOwnsLeft: (View?) -> Boolean = { false } // views where Left stays in the panel (not back to the menu)
    private var customBack: (() -> Boolean)? = null // Back: puts a carried row or tab back where it was
    private var customStop: (() -> Unit)? = null // cancels a carry (leaving the group, pausing)

    /** A list that scrolls in its own space, with the thin scroll bar whenever it runs past it; [maxH] caps its height. */
    /** [clipRows]: rows scrolled past the top or bottom are cut at its edges (its parents don't clip, for focus growth),
     *  so they never draw over the column's label above; sideways they may still grow past it. */
    private inner class BarScroll(private val maxH: Int = 0, private val clipRows: Boolean = false) : PillScrollView(this@SettingsActivity) {
        override fun onMeasure(widthSpec: Int, heightSpec: Int) =
            super.onMeasure(widthSpec, if (maxH > 0) MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST) else heightSpec)

        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            if (clipRows) {
                val saved = canvas.save()
                var top = scrollY - dp(2) // a picked-up row's outline
                // A row cut by the top edge isn't drawn until it fits whole (A-002).
                val list = getChildAt(0) as? android.view.ViewGroup
                if (list != null) for (i in 0 until list.childCount) {
                    val row = list.getChildAt(i)
                    val y = list.top + row.top
                    if (y + row.height <= scrollY) continue
                    if (y < scrollY) top = y + row.height
                    break
                }
                canvas.clipRect(scrollX - dp(24), top, scrollX + width + dp(24), scrollY + height + dp(2))
                super.dispatchDraw(canvas)
                canvas.restoreToCount(saved)
            } else super.dispatchDraw(canvas)
        }
    }

    /**
     * General | Movies | Shows | Services | Letterboxd (with Stremboxd) pills, focus opening each. General: settings rows, straight under the pills.
     * The others: two columns. On: "Continue Watching · Always First", then the page's rows in their order,
     * each with a grip. Off: every other row it could show (genres, then add-on rows), A to Z. OK moves a row to the other
     * column (turned on, it goes to the bottom of On); Left / Right switch columns. Hold OK on an On row picks it up as the
     * Tabs editor does ([PickUpOrder]: red ring, raised, the rest dimmed); Up / Down move it, OK drops it and saves the
     * order, Back puts it back where it was.
     */
    private fun customizeHome() {
        var tab = customizeStartTab.also { customizeStartTab = 0 } // 0 General, 1 Tabs, 2 Movies, 3 Shows, 4 Services, 5 Letterboxd, 6 My Lists
        // My Lists' rows are list ids; their names and sources as My Lists last wrote them.
        val myLists = runCatching { org.json.JSONObject(prefs.getString(Settings.profileKey(this, MY_LISTS_NAMES), null)!!) }.getOrNull()
        fun myList(id: String) = myLists?.optJSONObject(id)
        var letterboxdNames = emptyMap<String, String>()
        var availableTabs = searchTabs(this)
        var movie = true
        var order = PickUpOrder(emptyList()) // the On rows; one can be picked up and carried
        var offRows = listOf<String>()
        val onViews = mutableListOf<View>()
        val offViews = mutableListOf<View>()
        var displayRow: View? = null
        var lastOption: View? = null
        var lockRow: View? = null // Continue Watching's locked line
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        // General, Tabs, then one pill per page; one line each, closer together at Large text (A-729).
        val pad = dp(if (Settings.uiScale(this) > 1f) 12 else 18)
        val tabViews = listOf(R.string.customize_general, R.string.tabs, R.string.tab_movies, R.string.tab_shows, R.string.tab_services,
            R.string.tab_letterboxd, R.string.tab_my_list).map { words ->
            text(words, BODY, bold = true).apply {
                id = View.generateViewId(); gravity = Gravity.CENTER; isFocusable = true; isSingleLine = true; setPadding(pad, 0, pad, 0)
            }
        }
        val letterboxdTab = tabViews[5].apply { visibility = View.GONE }
        val shownOrder = listOf(0, 1, 2, 3, 6, 4, 5).map(tabViews::get) // My Lists after Shows
        if (myLists == null) tabViews[6].visibility = View.GONE // My Lists never opened on this profile: nothing to list yet
        var tabsRefreshAddons: ((List<String>) -> Unit)? = null
        fun showLetterboxdTab(addons: List<Addon>) {
            val installed = addons.filter { Stremboxd.installed(it.id) }
            letterboxdNames = LetterboxdLanding.byDefault(installed.flatMap { it.catalogs }.filter { LetterboxdLanding.onPage(it, true) }) { it.id }
                .associate { it.id to (LetterboxdLanding.name(it.id)?.let(::getString) ?: it.name) } // as the tab names them
            letterboxdTab.visibility = if (installed.isEmpty()) View.GONE else View.VISIBLE
            availableTabs = addons.availableTabs()
            tabsRefreshAddons?.invoke(availableTabs)
        }
        withAddons(::showLetterboxdTab)
        fun openPill() = tabViews[tab]
        fun styleTabs() = tabViews.forEach { t ->
            val open = t === openPill()
            t.background = if (t.isFocused) HomeStyle.pill(HomeStyle.WHITE) else if (open) HomeStyle.pill(0x40FFFFFF) else null
            t.setTextColor(if (t.isFocused) HomeStyle.BLACK else if (open) HomeStyle.WHITE else 0xB0FFFFFF.toInt())
        }
        val colH = rowsMaxPx - dp(80) // under the pills (38 dp), the On / Off labels (22 dp) and the list's padding (18 dp)
        fun column(header: String): Pair<LinearLayout, BarScroll> {
            val list = column(Gravity.START).apply { clipChildren = false }
            val scroll = BarScroll(clipRows = true).apply { clipToPadding = false; clipChildren = false; setPadding(0, dp(4), dp(12), dp(4)); addView(list) }
            return list to scroll.also { it.tag = header }
        }
        val (onList, onScroll) = column(on)
        val (offList, offScroll) = column(off)
        val columns = LinearLayout(this).apply {
            clipChildren = false // a picked-up row grows a little past its column
            listOf(onScroll, offScroll).forEachIndexed { i, sc ->
                addView(column(Gravity.START,
                    text(sc.tag as String, SMALL, bold = true, color = TEXT).apply {
                        gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(12), 0, dp(12), dp(4))
                        layoutParams = LinearLayout.LayoutParams(-1, -2) // the column's full width, so the header centres over it
                    },
                ).apply { addView(sc, LinearLayout.LayoutParams(-1, colH)) },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { if (i == 1) marginStart = dp(8) })
            }
        }
        fun page() = listOf("Movies", "Shows", HomeStyle.SERVICES, LETTERBOXD, LISTS_ON_MY_LISTS)[tab - 2] // the page's label in MainActivity
        fun label(t: String) = when (tab) {
            5 -> letterboxdNames[t] ?: t
            6 -> myList(t)?.optString("name") ?: t
            else -> HomeStyle.rowName(this, t)
        }
        /** A My Lists row's source at its end, as small capitals with the source's icon: "WATCHLIST", "LETTERBOXD". */
        fun sourceTag(t: String): TextView? {
            val source = myList(t)?.optString("source")?.let { s -> ListSource.entries.firstOrNull { it.name == s } } ?: return null
            val (words, icon) = when (source) {
                ListSource.NOTIFY -> R.string.notify_me to R.drawable.ic_bell
                ListSource.LIKED -> R.string.lbx_liked to R.drawable.ic_heart_line
                ListSource.LETTERBOXD -> R.string.tab_letterboxd to R.drawable.ic_letterboxd_tab
                else -> R.string.saved_watchlist to R.drawable.ic_save // a watchlist of yours: "WATCHLIST"
            }
            return text(getString(words).uppercase(java.util.Locale.getDefault()), SMALL, bold = true, color = 0x80FFFFFF.toInt()).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, resources.displayMetrics.widthPixels * 21f / 1920 * if (largeText) 1.3f else 1f)
                letterSpacing = 0.06f; maxLines = 1
                setCompoundDrawablesRelative(getDrawable(icon)!!.mutate().apply { setTint(0x80FFFFFF.toInt()); setBounds(0, 0, dp(12), dp(12)) }, null, null, null)
                compoundDrawablePadding = dp(6)
            }
        }
        fun save() = HomeStyle.saveRowOrder(this, page(), order.shown + offRows)
        /** The Off column: in My Lists' page order (the names' order), else by name. */
        fun offSorted(rows: List<String>): List<String> = if (tab == 6) {
            val pageOrder = myLists?.keys()?.asSequence()?.toList().orEmpty()
            rows.sortedBy { pageOrder.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }
        } else rows.sortedBy { label(it).lowercase() }
        /**
         * The Tabs editor's pick-up look at [f] (0 resting, 1 carried): everything else at 42%, the carried row raised 1.03×
         * (a full-width row at a tab's 1.06× would grow 17 dp and run into the column's scroll bar).
         */
        fun applyMoveVisuals(f: Float) {
            val dim = 1f - 0.58f * f
            columns.getChildAt(1)?.alpha = dim // the Off column, header and all
            for (i in 0 until onViews.size) { // no iterator per frame
                val v = onViews[i]
                val here = i == order.focusedBarIndex
                v.alpha = if (here) 1f else dim
                v.scaleX = if (here) 1f + 0.03f * f else 1f
                v.scaleY = v.scaleX
            }
        }
        val lift = PickUpLift { applyMoveVisuals(it) } // the Tabs editor's lift
        fun animateMoving(on: Boolean) = lift.animate(on)
        fun style(v: View, name: TextView, grip: ImageView?, lit: Boolean, isOn: Boolean, up: Boolean) {
            v.background = when {
                up -> pickedOutline(999, HomeStyle.WHITE)
                lit -> HomeStyle.pill(HomeStyle.WHITE)
                else -> null
            }
            name.setTextColor(if (lit || up) HomeStyle.BLACK else if (isOn) HomeStyle.WHITE else 0xB3FFFFFF.toInt())
            name.paint.isFakeBoldText = lit || up
            grip?.imageTintList = ColorStateList.valueOf(if (lit || up) 0xFF3A3A3A.toInt() else 0x80FFFFFF.toInt())
        }
        lateinit var render: (Boolean, Int, Boolean) -> Unit // (in On, at index, move the remote there)
        val restyles = mutableListOf<() -> Unit>() // every row's own restyle, for pick-up and drop without a rebuild
        var swallowUp = false // a held OK's release: it clicks nothing
        var focusedName: TextView? = null // the focused row's name, for the hint
        var focusedOn = false // ... and whether it's an On row
        /** The focused row's hint, naming it in full (A-717): the carry keys, or what OK and hold OK do there. */
        fun rowHint() {
            val name = focusedName ?: return
            hint.text = if (order.moving) getString(R.string.rows_hint_moving, name.text)
                else if (focusedOn) getString(R.string.rows_hint_on, name.text) // the whole name, and how to pick it up
                else getString(R.string.rows_hint_off, name.text) // decision 7: an Off row says what OK does, with its whole name
        }
        fun pickUp(i: Int) {
            if (!order.pickUp(i)) return
            onViews[i].let { v -> // grow mostly away from the scroll bar: 2 dp at its side, the rest at the other
                v.pivotX = if (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) dp(66).toFloat() else (v.width - dp(66)).toFloat()
            }
            restyles.forEach { it() }; animateMoving(true); rowHint()
        }
        /** OK: the carried row stays where it is now, and the page's order is saved. */
        fun drop() {
            if (!order.drop()) return
            save(); restyles.forEach { it() }; animateMoving(false); rowHint()
        }
        /** Up / Down while carrying: the neighbour moves around the carried row, so the remote never leaves it (as in Tabs). */
        fun moveInPlace(step: Int) {
            val from = order.focusedBarIndex
            if (!order.move(step)) return
            val to = order.focusedBarIndex
            val carried = onViews[from]
            val neighbour = onViews[to]
            onViews[from] = neighbour; onViews[to] = carried
            val spot = android.graphics.Rect(neighbour.left, neighbour.top, neighbour.right, neighbour.bottom) // where it lands
            val at = onList.indexOfChild(carried)
            onList.removeView(neighbour)
            onList.addView(neighbour, at)
            onList.requestRectangleOnScreen(spot, !animationsOn())
            restyles.forEach { it() }; lift.show(lift.fraction)
        }
        /** Back while carrying: every row back in its pre-pickup place, the remote still on the carried row. */
        fun cancelMove(): Boolean {
            val carried = onViews.getOrNull(order.focusedBarIndex)
            if (!order.cancelMove() || carried == null) return false
            val sorted = order.shown.map { t -> onViews.first { it.tag == t } }
            onViews.forEach { if (it !== carried) onList.removeView(it) }
            val first = onList.indexOfChild(carried) // after Continue Watching's line, when the page has it
            onViews.clear(); onViews.addAll(sorted)
            sorted.forEachIndexed { i, v -> if (v !== carried) onList.addView(v, first + i) }
            carried.post { carried.requestRectangleOnScreen(android.graphics.Rect(0, 0, carried.width, carried.height), !animationsOn()) }
            restyles.forEach { it() }; animateMoving(false); rowHint()
            return true
        }
        fun stopMove() { cancelMove(); lift.cancel(); lift.show(0f); swallowUp = false } // a hold cut short eats no later OK
        fun row(title: String, isOn: Boolean): View {
            val name = text(label(title), BODY).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            val grip = if (isOn) ImageView(this).apply { setImageResource(R.drawable.ic_grip) } else null
            val source = if (tab == 6) sourceTag(title) else null
            // Carried, the grip becomes the Tabs editor's arrows turned upright (‹ › → ˄ ˅), each hidden at its end.
            val arrows = if (isOn) LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                listOf(R.drawable.ic_cal_prev, R.drawable.ic_cal_next).forEach { res ->
                    addView(ImageView(context).apply {
                        setImageResource(res); rotation = 90f; imageTintList = ColorStateList.valueOf(HomeStyle.BLACK)
                    }, LinearLayout.LayoutParams(dp(14), dp(14)))
                }
            } else null
            val v = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                tag = title
                if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false // no grey box behind the pill
                setPadding(dp(12), 0, dp(14), 0)
                addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                source?.let { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6); marginEnd = if (isOn) dp(4) else 0 }) }
                grip?.let { addView(it, LinearLayout.LayoutParams(dp(14), dp(14))) }
                arrows?.let { addView(it, LinearLayout.LayoutParams(dp(14), -2)) }
            }
            fun at() = (if (isOn) onViews else offViews).indexOf(v)
            fun restyle() {
                val i = at()
                val up = isOn && order.moving && i == order.focusedBarIndex
                style(v, name, grip, v.isFocused, isOn, up)
                source?.let { t -> (if (v.isFocused || up) 0x99000000.toInt() else 0x80FFFFFF.toInt()).let { c -> t.setTextColor(c); t.compoundDrawablesRelative[0]?.setTint(c) } }
                if (arrows != null) {
                    grip?.visibility = if (up) View.GONE else View.VISIBLE
                    arrows.visibility = if (up) View.VISIBLE else View.GONE
                    arrows.getChildAt(0).visibility = if (i > 0) View.VISIBLE else View.INVISIBLE
                    arrows.getChildAt(1).visibility = if (i < order.shown.lastIndex) View.VISIBLE else View.INVISIBLE
                }
                if (isOn) v.nextFocusUpId = if (i == 0) (lastOption ?: openPill()).id else View.NO_ID // Up from the top row: the page's pill
                v.contentDescription = if (up)
                    "${getString(R.string.tabs_moving, name.text)}, ${getString(R.string.tabs_position, i + 1, order.shown.size)}" else null
            }
            restyles += ::restyle
            v.setOnFocusChangeListener { _, has ->
                restyle()
                if (has) { focusedName = name; focusedOn = isOn; rowHint() } else if (focusedName === name) focusedName = null
            }
            v.setOnClickListener {
                val index = at()
                when {
                    order.moving -> if (isOn && index == order.focusedBarIndex) drop() // OK places the carried row; no other row acts
                    isOn -> { // off: out of the order, into Off
                        HomeStyle.setRowOn(this, page(), title, false)
                        order.shown.removeAt(index); offRows = offSorted(offRows + title); save()
                        render(false, offRows.indexOf(title), true) // the remote follows the row (A-714)
                    }
                    else -> { // on: at the bottom of On
                        HomeStyle.setRowOn(this, page(), title, true)
                        order.shown.add(title); offRows = offRows - title; save()
                        render(true, order.shown.lastIndex, true)
                    }
                }
            }
            v.setOnKeyListener { _, code, event ->
                val confirm = code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
                if (event.action == android.view.KeyEvent.ACTION_UP && confirm && swallowUp) { swallowUp = false; v.isPressed = false; return@setOnKeyListener true }
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                if (confirm && event.repeatCount == 0) swallowUp = false // a new press: an older hold cut short eats nothing
                // Hold OK: OK repeating (the remote held) picks an On row up, or drops the carried one; its release clicks nothing.
                if (confirm && event.repeatCount > 0) {
                    swallowUp = true // in either column, a held OK's release is no click
                    if (isOn && event.repeatCount == 1) { if (order.moving) drop() else pickUp(at()) }
                    return@setOnKeyListener true
                }
                val index = at()
                val list = if (isOn) order.shown else offRows
                when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (isOn && !order.moving) offViews.getOrNull(index.coerceAtMost(offViews.size - 1))?.requestFocus()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (!isOn) onViews.getOrNull(index.coerceAtMost(onViews.size - 1))?.requestFocus()
                        !isOn || order.moving // in On (not carrying) Left goes back to the menu, as elsewhere in Settings
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val step = if (code == android.view.KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                        when {
                            isOn && order.moving -> { moveInPlace(step); true } // carried: it stops at either end
                            index == 0 && step < 0 -> lastOption?.requestFocus() == true
                            index + step > list.lastIndex -> true // the list ends here
                            else -> false
                        }
                    }
                    else -> false
                }
            }
            restyle()
            return v
        }
        render = { inOn, at, refocus ->
            if (refocus) openPill().requestFocus() // focus waits on the panel's own pill while the lists are rebuilt
            onList.removeAllViews(); offList.removeAllViews(); onViews.clear(); offViews.clear(); restyles.clear()
            order.shown.forEach { t -> row(t, true).also { onViews += it; onList.addView(it, LinearLayout.LayoutParams(-1, dp(34))) } }
            offRows.forEach { t -> row(t, false).also { offViews += it; offList.addView(it, LinearLayout.LayoutParams(-1, dp(34))) } }
            if (offRows.isEmpty()) offList.addView(text(getString(R.string.nothing_off), SMALL, color = 0x99FFFFFF.toInt()).apply { // A-716
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(14), 0)
            }, LinearLayout.LayoutParams(-1, dp(34)))
            // Up from the top of either column goes to the open list's pill.
            offViews.firstOrNull()?.nextFocusUpId = (lastOption ?: openPill()).id // On's top row: in its restyle
            if (refocus) ((if (inOn) onViews else offViews).let { it.getOrNull(at.coerceAtMost(it.size - 1)) }
                ?: (if (inOn) offViews else onViews).firstOrNull())?.requestFocus()
            restyles.forEach { it() } // the arrows' ends, now every row is in its list
        }
        fun load() {
            val known = when (tab) {
                5 -> letterboxdNames.keys.toList()
                6 -> myLists?.keys()?.asSequence()?.toList().orEmpty()
                else -> HomeStyle.knownRows(this, page(), movie)
            }
            val all = HomeStyle.ordered(this, page(), movie, known) { it }
            val state = HomeStyle.rowsOn(this, page())
            val (enabled, disabled) = all.partition { t -> when (tab) {
                5 -> state.optBoolean(t, true)
                6 -> state.optBoolean(t, false) // a list shows on My Lists only once turned on
                else -> HomeStyle.isOn(state, t, movie, services = tab == 4)
            } }
            lift.cancel()
            order = PickUpOrder(enabled)
            offRows = offSorted(disabled)
            render(true, 0, false) // the remote stays where it is (a pill, or the menu)
            lift.show(0f)
        }
        var tabsPanelStop: (() -> Unit)? = null
        var tabsPanelBack: (() -> Boolean)? = null
        var tabsPanelOwnsLeft: ((View?) -> Boolean)? = null
        var tabsFirstFocus: (() -> View?)? = null

        /** The open pill's content under the pills: General's rows, the live Tabs editor, or the On and Off columns. Focus stays on the pill. */
        fun showTab() {
            stopMove()
            tabsPanelStop?.invoke()
            tabsPanelStop = null; tabsPanelBack = null; tabsPanelOwnsLeft = null; tabsFirstFocus = null; tabsRefreshAddons = null
            detailRows.removeViews(1, detailRows.childCount - 1) // everything under the pills
            refresh.clear() // the rows that just went don't redraw on resume
            rowsScroll.scrollTo(0, 0)
            firstDetail = openPill() // Right from the menu comes back to this pill
            when (tab) {
                0 -> {
                    drawSettings(Group.CUSTOMIZE)
                    detailRows.getChildAt(1)?.nextFocusUpId = tabViews[0].id // Up: General, not the pill nearest the row's middle
                }
                1 -> {
                    val handle = buildTabsEditor(availableTabs, openPill())
                    tabsPanelStop = handle.stop
                    tabsPanelBack = handle.back
                    tabsPanelOwnsLeft = handle.ownsLeft
                    tabsFirstFocus = handle.firstFocus
                    tabsRefreshAddons = handle.onAddons
                    detailRows.addView(handle.root, LinearLayout.LayoutParams(-1, -2))
                }
                else -> {
                    fun sizeColumns(options: Int) {
                        val listH = colH - options * (dp(42) + dp(8))
                        for (sc in listOf(onScroll, offScroll)) if (sc.layoutParams.height != listH)
                            sc.layoutParams = sc.layoutParams.apply { height = listH }
                    }
                    displayRow = null
                    lastOption = null
                    if (tab == 2 || tab == 3) {
                        val key = page()
                        val title = openPill().text.toString()
                        lateinit var display: View
                        lateinit var genres: View
                        fun showGenres(enabled: Boolean) {
                            genres.visibility = if (enabled) View.VISIBLE else View.GONE
                            val last = if (enabled) genres else display
                            lastOption = last
                            sizeColumns(if (enabled) 2 else 1)
                            onViews.firstOrNull()?.nextFocusUpId = last.id
                            offViews.firstOrNull()?.nextFocusUpId = last.id
                        }
                        val style = HomeStyle.navigation(this, key)
                        display = pageChoice(title, openPill(), R.string.side_display,
                            listOf(R.string.side_classic_ticks_tip, R.string.side_display_tip, R.string.side_icons_only_tip),
                            listOf(R.string.side_classic_ticks, R.string.side_index, R.string.side_icons_only), style.ordinal) {
                            val selected = HomeStyle.Navigation.entries[it]
                            HomeStyle.setNavigation(this, key, selected)
                            showGenres(selected == HomeStyle.Navigation.INDEX)
                        }
                        displayRow = display
                        genres = pageChoice(title, display, R.string.side_genres_setting, List(2) { R.string.side_genres_tip },
                            listOf(R.string.side_genres_grouped, R.string.side_genres_each), if (HomeStyle.genresEach(this, key)) 1 else 0) {
                            HomeStyle.setGenresEach(this, key, it == 1)
                        }
                        showGenres(style == HomeStyle.Navigation.INDEX)
                        for (option in listOf(display, genres)) option.setOnKeyListener { v, code, event ->
                            event.action == android.view.KeyEvent.ACTION_DOWN && when (code) {
                                android.view.KeyEvent.KEYCODE_DPAD_UP -> (if (v === genres) display else openPill()).requestFocus()
                                android.view.KeyEvent.KEYCODE_DPAD_DOWN ->
                                    (if (v !== lastOption) genres else onViews.firstOrNull() ?: offViews.firstOrNull())?.requestFocus() == true
                                else -> false
                            }
                        }
                    } else sizeColumns(0)
                    detailRows.addView(columns, LinearLayout.LayoutParams(-1, -2))
                    load()
                    onScroll.scrollTo(0, 0); offScroll.scrollTo(0, 0) // each pill opens at the top of both columns (A-726)
                }
            }
        }
        tabViews.forEachIndexed { i, t ->
            t.setOnFocusChangeListener { _, has ->
                if (has && tab != i) { tab = i; movie = i == 2; showTab() }
                if (has) hint.text = getString(when (i) {
                    0 -> R.string.hint_home_display
                    1 -> R.string.tabs_hint
                    else -> R.string.hint_customize
                })
                styleTabs()
            }
            // OK or Down: the open pill's first control (General's first row, Tabs' first bar tab, or On/Off's first row).
            t.setOnClickListener {
                when (tab) {
                    0 -> detailRows.getChildAt(1)
                    1 -> tabsFirstFocus?.invoke()
                    else -> displayRow ?: onViews.firstOrNull() ?: offViews.firstOrNull()
                }?.requestFocus()
            }
            t.setOnKeyListener { _, code, event ->
                event.action == android.view.KeyEvent.ACTION_DOWN && when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> t.callOnClick()
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> true // nothing above the pills (Android would pick a menu page and open it)
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val visible = shownOrder.filter { it.visibility == View.VISIBLE }
                        val idx = visible.indexOf(t)
                        if (idx in 0 until visible.lastIndex) visible[idx + 1].requestFocus()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        val visible = shownOrder.filter { it.visibility == View.VISIBLE }
                        val idx = visible.indexOf(t)
                        if (idx > 0) { visible[idx - 1].requestFocus(); true } else false
                    }
                    else -> false
                }
            }
        }
        shownOrder.forEach { t -> tabs.addView(t, LinearLayout.LayoutParams(-2, dp(30)).apply { marginEnd = dp(8) }) }
        // A language too long for the panel scrolls the pills rather than squeezing the last one.
        detailRows.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tabs) },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12); bottomMargin = dp(8) })
        customOwnsLeft = { v ->
            (v in tabViews && v !== tabViews[0]) || v in offViews || (order.moving && v in onViews) || (tabsPanelOwnsLeft?.invoke(v) == true)
        }
        customBack = {
            when {
                tabsPanelBack?.invoke() == true -> true
                cancelMove() -> true // Back puts a carried row back where it was
                else -> false
            }
        }
        customStop = {
            tabsPanelStop?.invoke()
            stopMove(); rowHint() // no picked-up style left either
        }
        showTab()
        styleTabs()
    }

    private class TabsEditorHandle(
        val root: View,
        val firstFocus: () -> View?,
        val ownsLeft: (View?) -> Boolean,
        val back: () -> Boolean,
        val stop: () -> Unit,
        val onAddons: (List<String>) -> Unit,
    )

    /**
     * Settings › Customize Home › Tabs: live horizontal top-bar editor.
     * OK picks up a tab (red outline + Left/Right arrows); Left/Right moves it live; OK drops & saves; Back cancels.
     * Down from a tab focuses Hide; Hidden Tabs sit below to restore with OK; Reset to Default sits at the bottom.
     */
    private fun buildTabsEditor(initialAvailable: List<String>, tabsPill: View): TabsEditorHandle {
        var state = TabsEditorState.fromSettings(this, initialAvailable)
        var pendingAddons: List<String>? = null

        val root = column(Gravity.START).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(12), dp(6), dp(12), 0)
        }

        // Section header: "Top Bar" | "6 of 8 Shown"  [THIS PROFILE]
        val shownCount = text("", 11.5f, color = TEXT_2).apply { typeface = mediumFace; fontFeatureSettings = "tnum" }
        val topHead = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(R.string.tabs_top_bar, SMALL, bold = true, color = TEXT_2), LinearLayout.LayoutParams(0, -2, 1f))
            addView(shownCount, LinearLayout.LayoutParams(-2, -2))
            addView(text(getString(R.string.this_profile).uppercase(), TAG_SP, color = TUNGSTEN).apply {
                letterSpacing = TAG_TRACK; setPadding(dp(5), dp(2), dp(5), dp(2)); background = glass(6)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
        }
        root.addView(topHead, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // Stage Card: cinema-black live top bar + attached glass inspector footer
        val stageBg = android.graphics.drawable.GradientDrawable().apply {
            setColor(HomeStyle.BLACK); cornerRadius = dp(14).toFloat(); setStroke(dp(1), GLASS_EDGE)
        }
        val stageCard = column(Gravity.START).apply {
            clipChildren = false; clipToPadding = false; background = stageBg
        }

        val navStrip = LinearLayout(this).apply {
            gravity = Gravity.CENTER; clipChildren = false; clipToPadding = false
        }

        val avatarLetter = Profiles.active(this)?.name?.take(1)?.uppercase() ?: "A"
        val topBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false
            setPadding(dp(14), 0, dp(14), 0)
            addView(text(avatarLetter, SMALL, bold = true, color = HomeStyle.WHITE).apply {
                gravity = Gravity.CENTER; background = rounded(HomeStyle.AVATAR, 15); alpha = 0.42f
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            addView(navStrip, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(8); marginEnd = dp(8) })
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_settings); imageTintList = ColorStateList.valueOf(HomeStyle.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE; setPadding(dp(6), dp(6), dp(6), dp(6)); alpha = 0.42f
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
        }
        // Uniformly scales the whole preview bar down only when all shown tabs exceed the card width (e.g. 8 tabs / 720p).
        val topBarFrame = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val avail = MeasureSpec.getSize(widthMeasureSpec)
                val h = MeasureSpec.getSize(heightMeasureSpec)
                val navLp = navStrip.layoutParams as LinearLayout.LayoutParams
                // Measure natural width first (no squeezing of navStrip)
                navLp.width = LinearLayout.LayoutParams.WRAP_CONTENT; navLp.weight = 0f
                topBar.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
                if (topBar.measuredWidth <= avail) {
                    // Fits natively: expand navStrip with weight=1 so avatar/gear sit at edges and tabs center cleanly
                    navLp.width = 0; navLp.weight = 1f
                    topBar.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
                }
                setMeasuredDimension(avail, h)
            }

            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val avail = r - l
                val h = b - t
                val cw = topBar.measuredWidth
                val left = (avail - cw) / 2
                topBar.layout(left, 0, left + cw, h)
                val s = if (cw > avail && cw > 0) avail.toFloat() / cw.toFloat() else 1f
                topBar.pivotX = cw / 2f
                topBar.pivotY = h / 2f
                topBar.scaleX = s
                topBar.scaleY = s
            }
        }.apply {
            clipChildren = true; clipToPadding = true
            addView(topBar, FrameLayout.LayoutParams(-2, -1))
        }
        stageCard.addView(topBarFrame, LinearLayout.LayoutParams(-1, dp(66)))

        // Inspector hairline + footer (persistent child views — no removeAllViews on focus changes)
        stageCard.addView(View(this).apply { setBackgroundColor(GLASS_EDGE) }, LinearLayout.LayoutParams(-1, dp(1)))
        val inspectorIcon = ImageView(this).apply { visibility = View.GONE }
        val inspectorTitle = text("", 14f, bold = true)
        val inspectorBold = inspectorTitle.typeface
        val inspectorSep = text("  ·  ", SMALL, color = TEXT_3)
        val inspectorPos = text("", SMALL, color = TEXT_2).apply { typeface = mediumFace; fontFeatureSettings = "tnum" }
        val inspectorLeft = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(inspectorIcon, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(8) })
            addView(inspectorTitle, LinearLayout.LayoutParams(-2, -2))
            addView(inspectorSep, LinearLayout.LayoutParams(-2, -2))
            addView(inspectorPos, LinearLayout.LayoutParams(-2, -2))
        }
        val hideBtnRest = android.graphics.drawable.GradientDrawable().apply {
            setColor(SEGMENT); cornerRadius = dp(999).toFloat(); setStroke(dp(1), GLASS_EDGE)
        }
        val hideBtn = text(R.string.tab_hide, 13f, color = TEXT).apply {
            typeface = semiBoldFace; gravity = Gravity.CENTER; isFocusable = true; setPadding(dp(16), 0, dp(16), 0)
            if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        }
        val opensOnText = text("", SMALL, color = TEXT_2).apply {
            typeface = mediumFace; gravity = Gravity.CENTER_VERTICAL or Gravity.END
        }
        val inspectorRight = FrameLayout(this).apply {
            addView(hideBtn, FrameLayout.LayoutParams(-2, dp(30), Gravity.END or Gravity.CENTER_VERTICAL))
            addView(opensOnText, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        }
        val inspector = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), 0, dp(16), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(GLASS); val r = dp(13).toFloat(); cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
            }
            addView(inspectorLeft, LinearLayout.LayoutParams(0, -2, 1f))
            addView(inspectorRight, LinearLayout.LayoutParams(-2, -2))
        }
        stageCard.addView(inspector, LinearLayout.LayoutParams(-1, dp(44)))
        root.addView(stageCard, LinearLayout.LayoutParams(-1, -2))

        // Lower sections (Hidden Tabs + Reset to Default), dimmed while moving
        val lowerSections = column(Gravity.START).apply { clipChildren = false; clipToPadding = false }
        lowerSections.addView(text(R.string.tabs_hidden_heading, SMALL, bold = true, color = TEXT_2),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14); bottomMargin = dp(6) })
        val hiddenTray = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false }
        val hiddenScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; clipChildren = false; clipToPadding = false
            addView(hiddenTray, FrameLayout.LayoutParams(-2, -2))
        }
        lowerSections.addView(hiddenScroll, LinearLayout.LayoutParams(-1, dp(34)))

        lowerSections.addView(View(this).apply { setBackgroundColor(GLASS_EDGE) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(8) })
        val resetValue = text("", BODY, color = TEXT_2).apply { opens() }
        val resetChevron = resetValue.compoundDrawablesRelative[2]
        val resetRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), 0, dp(12), 0)
            addView(text(R.string.tabs_reset, BODY, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(resetValue, LinearLayout.LayoutParams(-2, -2))
        }
        lowerSections.addView(resetRow, LinearLayout.LayoutParams(-1, dp(42)).apply { marginStart = -dp(12); marginEnd = -dp(12) })
        root.addView(lowerSections, LinearLayout.LayoutParams(-1, -2))

        class BarEntry(val id: String, val wrap: LinearLayout, val pill: View, val leftArrow: ImageView, val rightArrow: ImageView)
        val barEntries = mutableListOf<BarEntry>()
        val hiddenViews = mutableListOf<View>()
        var focusZone = "bar" // "bar" | "hide" | "hidden" | "reset"

        fun persistOrder() {
            Settings.setTabOrder(this, saveTabOrder(Settings.tabOrder(this), state.combinedOrder()))
        }

        fun applyMoveVisuals(f: Float) {
            val dimAlpha = 1f - 0.58f * f
            lowerSections.alpha = dimAlpha
            for (idx in 0 until barEntries.size) { // no iterator per frame
                val entry = barEntries[idx]
                val activeHere = idx == state.focusedBarIndex
                entry.wrap.alpha = if (activeHere) 1f else dimAlpha
                val s = if (activeHere) 1f + 0.06f * f else 1f
                entry.pill.scaleX = s
                entry.pill.scaleY = s
            }
        }

        val lift = PickUpLift { applyMoveVisuals(it) }
        fun animateMoving(on: Boolean) = lift.animate(on)

        fun styleHideButton() {
            val disabled = state.moving || !state.canHide
            val lit = hideBtn.isFocused && !disabled
            hideBtn.isFocusable = !disabled
            hideBtn.alpha = if (disabled) 0.30f else 1f
            hideBtn.background = if (lit) HomeStyle.pill(HomeStyle.WHITE) else hideBtnRest
            hideBtn.setTextColor(if (lit) HomeStyle.BLACK else TEXT)
            val activeId = state.shown.getOrNull(state.focusedBarIndex)
            hideBtn.contentDescription = if (activeId != null) "${getString(R.string.tab_hide)} ${tabName(activeId)}" else getString(R.string.tab_hide)
        }

        fun updateHint() {
            val activeId = state.shown.getOrNull(state.focusedBarIndex)
            hint.text = when {
                focusZone == "bar" && state.moving && activeId != null -> getString(R.string.tabs_hint_moving, tabName(activeId))
                focusZone == "bar" && activeId != null -> getString(if (state.canHide) R.string.tabs_hint_bar else R.string.tabs_hint_bar_last, tabName(activeId))
                focusZone == "hide" && activeId != null -> getString(R.string.tabs_hint_hide, tabName(activeId))
                focusZone == "hidden" -> state.hidden.getOrNull(state.focusedHiddenIndex)?.let { getString(R.string.tabs_hint_hidden, tabName(it)) } ?: ""
                focusZone == "reset" -> getString(R.string.tabs_hint_reset)
                else -> getString(R.string.tabs_hint)
            }
        }

        fun updateInspector() {
            stageBg.setStroke(dp(1), if (state.moving) CHOSEN_EDGE else GLASS_EDGE)
            val activeId = state.shown.getOrNull(state.focusedBarIndex)
            if ((focusZone == "bar" || focusZone == "hide") && activeId != null) {
                val iconRes = when (activeId) {
                    "calendar" -> R.drawable.ic_release_calendar
                    "letterboxd" -> R.drawable.ic_letterboxd_tab
                    else -> 0
                }
                if (iconRes != 0) {
                    inspectorIcon.setImageResource(iconRes)
                    inspectorIcon.imageTintList = ColorStateList.valueOf(if (state.moving) TUNGSTEN else TEXT)
                    inspectorIcon.visibility = View.VISIBLE
                } else inspectorIcon.visibility = View.GONE
                inspectorTitle.text = if (state.moving) getString(R.string.tabs_moving, tabName(activeId)) else tabName(activeId)
                inspectorTitle.typeface = inspectorBold
                inspectorTitle.setTextColor(if (state.moving) TUNGSTEN else TEXT)
                inspectorSep.visibility = View.VISIBLE
                inspectorPos.text = getString(R.string.tabs_position, state.focusedBarIndex + 1, state.shown.size)
                inspectorPos.visibility = View.VISIBLE
                styleHideButton()
                hideBtn.visibility = View.VISIBLE
                opensOnText.visibility = View.GONE
            } else {
                inspectorIcon.visibility = View.GONE
                inspectorTitle.text = getString(R.string.tabs_preview_idle)
                inspectorTitle.typeface = mediumFace
                inspectorTitle.setTextColor(TEXT_2)
                inspectorSep.visibility = View.GONE
                inspectorPos.visibility = View.GONE
                opensOnText.text = getString(R.string.tabs_opens_on, tabName(effectiveStartTab(Settings.startTab(this), state.shown)))
                hideBtn.visibility = View.GONE
                opensOnText.visibility = View.VISIBLE
            }
        }

        fun updateResetRow() {
            val isDef = state.isDefault()
            resetValue.text = getString(if (isDef) R.string.tabs_state_default else R.string.tabs_state_custom)
            val lit = resetRow.isFocused
            resetValue.setTextColor(if (lit) TUNGSTEN else if (isDef) TEXT_2 else TEXT)
            resetChevron?.setTint(if (lit) TUNGSTEN else TEXT_2)
        }

        fun styleBarEntry(entry: BarEntry, index: Int) {
            val pickedHere = state.moving && index == state.focusedBarIndex
            val lit = entry.pill.isFocused
            entry.pill.background = when {
                pickedHere -> pickedOutline(999, HomeStyle.WHITE)
                lit -> HomeStyle.pill(HomeStyle.WHITE)
                else -> null
            }
            val ink = if (lit || pickedHere) HomeStyle.BLACK else HomeStyle.WHITE
            when (val p = entry.pill) {
                is TextView -> p.setTextColor(ink)
                is LinearLayout -> for (c in 0 until p.childCount) {
                    val child = p.getChildAt(c)
                    if (child is ImageView) child.imageTintList = ColorStateList.valueOf(ink)
                }
            }
            entry.pill.contentDescription = if (pickedHere)
                "${getString(R.string.tabs_moving, tabName(entry.id))}, ${getString(R.string.tabs_position, index + 1, state.shown.size)}"
            else
                "${tabName(entry.id)}, ${getString(R.string.tabs_position, index + 1, state.shown.size)}"
            if (pickedHere) {
                entry.leftArrow.visibility = if (index > 0) View.VISIBLE else View.INVISIBLE
                entry.rightArrow.visibility = if (index < state.shown.lastIndex) View.VISIBLE else View.INVISIBLE
            } else {
                entry.leftArrow.visibility = View.GONE
                entry.rightArrow.visibility = View.GONE
            }
        }

        fun syncAllBarEntries() = barEntries.forEachIndexed { i, e -> styleBarEntry(e, i) }

        fun focusTargetUpFromLower(): View? = when {
            hideBtn.visibility == View.VISIBLE && hideBtn.isFocusable -> hideBtn
            barEntries.isNotEmpty() -> barEntries[state.focusedBarIndex.coerceIn(0, barEntries.lastIndex)].pill
            else -> tabsPill
        }

        lateinit var renderAll: (String?, String?) -> Unit

        fun flushPendingAddons() {
            val fresh = pendingAddons ?: return
            pendingAddons = null
            if (fresh == state.available) return
            val focusedId = when (focusZone) {
                "bar" -> state.shown.getOrNull(state.focusedBarIndex)
                "hidden" -> state.hidden.getOrNull(state.focusedHiddenIndex)
                else -> null
            }
            val hadEditorFocus = isInside(currentFocus ?: View(this), root)
            state = TabsEditorState.fromSettings(this, fresh)
            renderAll(if (hadEditorFocus) focusZone else null, focusedId)
        }

        fun moveInPlace(step: Int) {
            val oldIdx = state.focusedBarIndex
            if (!state.move(step)) return
            val newIdx = state.focusedBarIndex
            val movingEntry = barEntries[oldIdx]
            val neighbourEntry = barEntries[newIdx]
            barEntries[oldIdx] = neighbourEntry
            barEntries[newIdx] = movingEntry
            // Move the neighbour wrap around the focused wrap so focus never leaves the carried tab.
            val movingNavIdx = navStrip.indexOfChild(movingEntry.wrap)
            val neighbourNavIdx = navStrip.indexOfChild(neighbourEntry.wrap)
            navStrip.removeView(neighbourEntry.wrap)
            navStrip.addView(neighbourEntry.wrap, movingNavIdx)
            styleBarEntry(movingEntry, newIdx)
            styleBarEntry(neighbourEntry, oldIdx)
            lift.show(lift.fraction)
            updateInspector()
            updateResetRow()
            updateHint()
        }

        fun cancelMoveInPlace(): Boolean {
            if (!state.cancelMove()) return false
            val targetId = state.shown.getOrNull(state.focusedBarIndex)
            val entryById = barEntries.associateBy { it.id }
            val ordered = state.shown.mapNotNull { entryById[it] }
            barEntries.clear()
            barEntries.addAll(ordered)
            // Re-insert only non-focused wraps around the focused wrap so focus never leaves the pill.
            val focusedEntry = ordered.firstOrNull { it.id == targetId }
            if (focusedEntry != null) {
                ordered.forEach { if (it !== focusedEntry) navStrip.removeView(it.wrap) }
                // After removing all other editable wraps, focusedEntry.wrap sits right after the fixed prefix (Search / Home).
                val prefixCount = navStrip.indexOfChild(focusedEntry.wrap)
                val focusedPos = ordered.indexOf(focusedEntry)
                for (i in 0 until focusedPos) navStrip.addView(ordered[i].wrap, prefixCount + i)
                for (i in focusedPos + 1 until ordered.size) navStrip.addView(ordered[i].wrap, prefixCount + i)
            }
            syncAllBarEntries()
            updateInspector()
            updateResetRow()
            updateHint()
            animateMoving(false)
            flushPendingAddons()
            return true
        }

        fun makeBarEntry(id: String): BarEntry {
            val pill: View = when (id) {
                "calendar" -> LinearLayout(this).apply {
                    gravity = Gravity.CENTER; isFocusable = true
                    setPadding(dp(10), 0, dp(10), 0); minimumWidth = dp(40)
                    addView(ImageView(context).apply {
                        setImageResource(R.drawable.ic_release_calendar)
                        imageTintList = ColorStateList.valueOf(HomeStyle.WHITE)
                    }, LinearLayout.LayoutParams(dp(18), dp(18)))
                }
                "letterboxd" -> LinearLayout(this).apply {
                    gravity = Gravity.CENTER; isFocusable = true
                    setPadding(dp(11), 0, dp(11), 0); minimumWidth = dp(40)
                    addView(ImageView(context).apply {
                        setImageResource(R.drawable.ic_letterboxd_tab)
                        imageTintList = ColorStateList.valueOf(HomeStyle.WHITE)
                    }, LinearLayout.LayoutParams(dp(18), dp(18)))
                }
                else -> text(tabName(id), HomeStyle.TAB_SP, color = HomeStyle.WHITE).apply {
                    typeface = semiBoldFace; gravity = Gravity.CENTER; isFocusable = true; isSingleLine = true
                    setPadding(dp(11), 0, dp(11), 0)
                }
            }
            pill.id = View.generateViewId()
            if (android.os.Build.VERSION.SDK_INT >= 26) pill.defaultFocusHighlightEnabled = false
            pill.nextFocusUpId = tabsPill.id

            val leftArrow = ImageView(this).apply {
                setImageResource(R.drawable.ic_cal_prev); imageTintList = ColorStateList.valueOf(TUNGSTEN)
                visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val rightArrow = ImageView(this).apply {
                setImageResource(R.drawable.ic_cal_next); imageTintList = ColorStateList.valueOf(TUNGSTEN)
                visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val wrap = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; clipChildren = false; clipToPadding = false
                addView(leftArrow, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(5) })
                addView(pill, LinearLayout.LayoutParams(-2, dp(34)))
                addView(rightArrow, LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginStart = dp(5) })
            }
            val entry = BarEntry(id, wrap, pill, leftArrow, rightArrow)

            pill.setOnFocusChangeListener { _, has ->
                val idx = barEntries.indexOf(entry)
                if (idx >= 0) styleBarEntry(entry, idx)
                if (has && idx >= 0) {
                    focusZone = "bar"
                    state.focusedBarIndex = idx
                    updateInspector()
                    updateHint()
                }
            }
            pill.setOnClickListener {
                val idx = barEntries.indexOf(entry)
                if (idx < 0) return@setOnClickListener
                if (state.moving) {
                    state.drop()
                    persistOrder()
                    syncAllBarEntries()
                    updateInspector()
                    updateResetRow()
                    updateHint()
                    animateMoving(false)
                    flushPendingAddons()
                } else {
                    state.pickUp(idx)
                    syncAllBarEntries()
                    updateInspector()
                    updateHint()
                    animateMoving(true)
                }
            }
            pill.setOnKeyListener { _, code, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val idx = barEntries.indexOf(entry)
                if (idx < 0) return@setOnKeyListener false
                val rtl = pill.layoutDirection == View.LAYOUT_DIRECTION_RTL
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val step = if ((code == KeyEvent.KEYCODE_DPAD_LEFT) != rtl) -1 else 1
                        if (state.moving) {
                            moveInPlace(step)
                            true
                        } else if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                            val target = idx + step
                            if (target in barEntries.indices) { barEntries[target].pill.requestFocus(); true } else false
                        } else {
                            val target = idx + step
                            if (target in barEntries.indices) barEntries[target].pill.requestFocus()
                            true
                        }
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> state.moving // consume while moving; else nextFocusUpId goes to Tabs pill
                    KeyEvent.KEYCODE_BACK -> if (state.moving) { cancelMoveInPlace(); true } else false
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (state.moving) true
                        else {
                            when {
                                state.canHide && hideBtn.visibility == View.VISIBLE -> hideBtn.requestFocus()
                                hiddenViews.isNotEmpty() -> hiddenViews[0].requestFocus()
                                else -> resetRow.requestFocus()
                            }
                            true
                        }
                    }
                    else -> false
                }
            }
            return entry
        }

        fun makeHiddenPill(id: String, index: Int): View {
            val plus = ImageView(this).apply {
                setImageResource(R.drawable.ic_add); imageTintList = ColorStateList.valueOf(TEXT_3)
            }
            val iconRes = when (id) {
                "calendar" -> R.drawable.ic_release_calendar
                "letterboxd" -> R.drawable.ic_letterboxd_tab
                else -> 0
            }
            val glyph = if (iconRes != 0) ImageView(this).apply {
                setImageResource(iconRes); imageTintList = ColorStateList.valueOf(TEXT_2)
            } else null
            val label = text(tabName(id), 13f, color = TEXT_2).apply { typeface = semiBoldFace; isSingleLine = true }
            val pillRest = android.graphics.drawable.GradientDrawable().apply {
                setColor(GLASS); cornerRadius = dp(999).toFloat(); setStroke(dp(1), GLASS_EDGE)
            }
            val pill = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; isFocusable = true
                if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
                setPadding(dp(11), 0, dp(14), 0)
                contentDescription = "${getString(R.string.tab_show)} ${tabName(id)}"
                addView(plus, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(6) })
                glyph?.let { addView(it, LinearLayout.LayoutParams(dp(13), dp(13)).apply { marginEnd = dp(6) }) }
                addView(label, LinearLayout.LayoutParams(-2, -2))
            }
            fun styleHidden(lit: Boolean) {
                pill.background = if (lit) HomeStyle.pill(HomeStyle.WHITE) else pillRest
                plus.imageTintList = ColorStateList.valueOf(if (lit) HomeStyle.BLACK else TEXT_3)
                glyph?.imageTintList = ColorStateList.valueOf(if (lit) HomeStyle.BLACK else TEXT_2)
                label.setTextColor(if (lit) HomeStyle.BLACK else TEXT_2)
            }
            styleHidden(false)
            pill.setOnFocusChangeListener { _, has ->
                styleHidden(has)
                if (has) { focusZone = "hidden"; state.focusedHiddenIndex = index; updateInspector(); updateHint() }
            }
            pill.setOnClickListener {
                val restored = state.restore(index) ?: return@setOnClickListener
                Settings.setTabShown(this, restored, true)
                persistOrder()
                renderAll("bar", restored)
            }
            pill.setOnKeyListener { _, code, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (index > 0) { hiddenViews[index - 1].requestFocus(); true } else false
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (index < hiddenViews.lastIndex) hiddenViews[index + 1].requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_UP -> { focusTargetUpFromLower()?.requestFocus(); true }
                    KeyEvent.KEYCODE_DPAD_DOWN -> { resetRow.requestFocus(); true }
                    else -> false
                }
            }
            return pill
        }

        hideBtn.setOnFocusChangeListener { _, has ->
            styleHideButton()
            if (has) { focusZone = "hide"; updateInspector(); updateHint() }
        }
        hideBtn.setOnClickListener {
            val removed = state.hide(state.focusedBarIndex) ?: return@setOnClickListener
            Settings.setTabShown(this, removed, false)
            persistOrder()
            renderAll("bar", state.shown.getOrNull(state.focusedBarIndex))
        }
        hideBtn.setOnKeyListener { _, code, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> { barEntries.getOrNull(state.focusedBarIndex)?.pill?.requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { (hiddenViews.firstOrNull() ?: resetRow).requestFocus(); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }

        resetRow.rowFocus(8) { has ->
            updateResetRow()
            if (has) { focusZone = "reset"; updateInspector(); updateHint() }
        }
        resetRow.setOnClickListener {
            choose(getString(R.string.tabs_reset_title), listOf(getString(R.string.action_cancel), getString(R.string.action_reset)),
                getString(R.string.tabs_reset_msg)) { pick ->
                if (pick == 1) {
                    val toReset = (state.available + Settings.tabOrder(this)).distinct()
                    state.resetToDefault()
                    Settings.setTabOrder(this, emptyList())
                    toReset.forEach { Settings.setTabShown(this, it, defaultTabShown(it)) }
                    renderAll("bar", state.shown.firstOrNull())
                }
            }
        }
        resetRow.setOnKeyListener { _, code, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    (hiddenViews.firstOrNull() ?: focusTargetUpFromLower())?.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }

        renderAll = { refocusZone, targetId ->
            val hadEditorFocus = refocusZone != null || isInside(currentFocus ?: View(this), root)
            if (hadEditorFocus) tabsPill.requestFocus() // park focus on Tabs pill during full rebuild so sidebar never steals it
            shownCount.text = getString(R.string.tabs_count, state.shown.size, state.totalCount)

            navStrip.removeAllViews()
            barEntries.clear()

            navStrip.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_search); imageTintList = ColorStateList.valueOf(HomeStyle.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE; setPadding(dp(8), dp(8), dp(8), dp(8)); alpha = 0.42f
            }, LinearLayout.LayoutParams(dp(34), dp(34)))

            // Locked Home tab whenever Home is the effective start tab (explicitly Home, or chosen Default Tab is hidden)
            if ("home" !in state.shown && effectiveStartTab(Settings.startTab(this), state.shown) == "home") {
                navStrip.addView(text(R.string.tab_home, HomeStyle.TAB_SP, color = HomeStyle.WHITE).apply {
                    typeface = semiBoldFace; gravity = Gravity.CENTER; setPadding(dp(11), 0, dp(11), 0); alpha = 0.42f
                }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginStart = dp(3) })
            }

            state.shown.forEach { id ->
                val entry = makeBarEntry(id)
                barEntries += entry
                navStrip.addView(entry.wrap, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(3) })
            }
            syncAllBarEntries()

            hiddenTray.removeAllViews()
            hiddenViews.clear()
            if (state.hidden.isEmpty()) {
                hiddenTray.addView(text(R.string.tabs_all_shown, SMALL, color = TEXT_3).apply {
                    setPadding(dp(2), dp(8), 0, dp(8))
                })
            } else {
                state.hidden.forEachIndexed { idx, id ->
                    val pill = makeHiddenPill(id, idx)
                    hiddenViews += pill
                    hiddenTray.addView(pill, LinearLayout.LayoutParams(-2, dp(32)).apply { marginEnd = dp(8) })
                }
            }

            if (targetId != null) {
                val barIdx = state.shown.indexOf(targetId)
                if (barIdx >= 0) state.focusedBarIndex = barIdx
                val hidIdx = state.hidden.indexOf(targetId)
                if (hidIdx >= 0) state.focusedHiddenIndex = hidIdx
            } else {
                state.focusedBarIndex = state.focusedBarIndex.coerceIn(0, (state.shown.lastIndex).coerceAtLeast(0))
                state.focusedHiddenIndex = state.focusedHiddenIndex.coerceIn(0, (state.hidden.lastIndex).coerceAtLeast(0))
            }

            lift.show(if (state.moving) 1f else 0f)
            updateResetRow()
            updateInspector()

            when (refocusZone) {
                "bar" -> (barEntries.getOrNull(state.focusedBarIndex)?.pill ?: hiddenViews.firstOrNull() ?: resetRow).requestFocus()
                "hide" -> (if (hideBtn.visibility == View.VISIBLE && hideBtn.isFocusable) hideBtn else barEntries.getOrNull(state.focusedBarIndex)?.pill ?: resetRow).requestFocus()
                "hidden" -> (hiddenViews.getOrNull(state.focusedHiddenIndex) ?: barEntries.firstOrNull()?.pill ?: resetRow).requestFocus()
                "reset" -> resetRow.requestFocus()
            }
        }

        renderAll(null, null)

        return TabsEditorHandle(
            root = root,
            firstFocus = { barEntries.getOrNull(state.focusedBarIndex)?.pill ?: barEntries.firstOrNull()?.pill ?: hiddenViews.firstOrNull() ?: resetRow },
            ownsLeft = { v ->
                state.moving ||
                    barEntries.indexOfFirst { it.pill === v } > 0 ||
                    hiddenViews.indexOf(v) > 0
            },
            back = { cancelMoveInPlace() },
            stop = {
                lift.cancel()
                if (state.moving) {
                    val hadFocus = isInside(currentFocus ?: View(this), root)
                    cancelMoveInPlace()
                    if (!hadFocus) lift.show(0f)
                }
            },
            onAddons = { fresh ->
                if (fresh != state.available) {
                    if (state.moving) pendingAddons = fresh
                    else {
                        val hadFocus = isInside(currentFocus ?: View(this), root)
                        val keepId = when (focusZone) {
                            "bar" -> state.shown.getOrNull(state.focusedBarIndex)
                            "hidden" -> state.hidden.getOrNull(state.focusedHiddenIndex)
                            else -> null
                        }
                        state = TabsEditorState.fromSettings(this, fresh)
                        renderAll(if (hadFocus) focusZone else null, keepId)
                    }
                }
            },
        )
    }

    /** The hidden catalog rows on pages without row toggles; OK on one puts it back. */
    private fun unhideRowsMenu(done: () -> Unit) {
        val all = Settings.hiddenRows(this).toList().sortedBy { HomeStyle.rowName(this, it) } // by the name shown; unhidden by its key
        choose(getString(R.string.hidden_rows), all.map { HomeStyle.rowName(this, it) }, getString(R.string.unhide_row_hint)) { i ->
            Settings.unhideRow(this, all[i])
            done()
        }
    }

    private fun pageChoice(pageName: String, above: View, label: Int, tips: List<Int>, options: List<Int>,
                           selected: Int, save: (Int) -> Unit): View {
        val names = options.map { getString(it) }
        var checked = selected
        val shown = text(names[checked], BODY, color = TEXT_2).apply { opens() }
        lateinit var row: SettingView
        row = settingRow(getString(label), shown,
            getString(tips[checked]), openOnRight = true, focus = { has ->
                row.background = if (has) HomeStyle.pill(HomeStyle.WHITE) else null
                row.name?.setTextColor(if (has) HomeStyle.BLACK else TEXT)
                shown.setTextColor(if (has) HomeStyle.BLACK else TEXT_2)
                shown.compoundDrawablesRelative[2]?.setTint(if (has) HomeStyle.BLACK else TEXT_2)
            }) {
            choose(getString(label), names, message = pageName, checked = checked) { i ->
                checked = i
                save(i)
                shown.text = names[i]
                row.swapHelp(getString(tips[i]))
            }
        }
        return row.apply {
            id = View.generateViewId()
            nextFocusUpId = above.id
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(8)
        }
    }

    /** [chevron] false for a row that changes in place (D24): the value alone. */
    /**
     * rail-pages round 2: Movies' or Shows' side menu, Grouped (the default) or Each Genre (every genre row its own icon),
     * picked in a [choose] panel; the page is built again with it on the way back ([HomeStyle.signature]).
     */
    private fun genresInSideMenu(page: String, pageName: String, pill: View): View {
        val names = listOf(getString(R.string.side_genres_grouped), getString(R.string.side_genres_each))
        val shown = text(names[if (HomeStyle.genresEach(this, page)) 1 else 0], BODY, color = TEXT_2).apply { opens() }
        lateinit var row: SettingView
        row = settingRow(getString(R.string.side_genres_setting), shown,
            getString(R.string.side_genres_tip), openOnRight = true, focus = { has ->
                row.background = if (has) HomeStyle.pill(HomeStyle.WHITE) else null
                row.name?.setTextColor(if (has) HomeStyle.BLACK else TEXT)
                shown.setTextColor(if (has) HomeStyle.BLACK else TEXT_2)
                shown.compoundDrawablesRelative[2]?.setTint(if (has) HomeStyle.BLACK else TEXT_2)
            }) {
            choose(getString(R.string.side_genres_setting), names, message = pageName, checked = if (HomeStyle.genresEach(this, page)) 1 else 0) { i ->
                HomeStyle.setGenresEach(this, page, i == 1)
                shown.text = names[i]
            }
        }
        return detailRows.getChildAt(detailRows.childCount - 1).apply {
            id = View.generateViewId()
            nextFocusUpId = pill.id
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(8)
        }
    }

    private fun actionRow(label: String, value: String, help: String, perProfile: Boolean = false,
                          openOnRight: Boolean = false, chevron: Boolean = true, click: () -> Unit): TextView {
        val display = text(value, BODY, color = TEXT_2)
        if (chevron) display.opens()
        settingRow(label, display, help, perProfile, openOnRight, focus = { display.setTextColor(if (it) TUNGSTEN else TEXT_2) }, click = click)
        return display
    }

    private fun key(c: Choice) = when (c.key) {
        NotifyKinds.NOTIFY, FriendAlerts.ON -> notificationProfileKey(c.key, Profiles.active(this)?.id.toString())
        else -> if (c.perProfile) Settings.profileKey(this, c.key) else c.key
    }
    private fun stored(c: Choice): Any = if (c.key == "subColor") Settings.subtitleColorName(this) /* a saved Warm White reads Cream (A-030) */
        else if (c.key == "subSize") Settings.subtitleSize(this) // Medium even though the list starts at Small
        else if (c.key == "subPosition") Settings.subtitlePosition(this)
        else if (c.key == "foreignVotes") Settings.foreignVotes(this)
        else if (c.key == NotifyKinds.BANNER) NotifyKinds.banner(prefs) // Notify Me and Episodes, the middle one
        else when (val default = c.values[0].first) {
        is Boolean -> prefs.getBoolean(key(c), default)
        is String -> prefs.getString(key(c), default).orEmpty()
        else -> prefs.getInt(key(c), default as Int)
    }
    private fun store(c: Choice, value: Any) = prefs.edit().apply {
        when (value) {
            is Boolean -> putBoolean(key(c), value)
            is String -> putString(key(c), value)
            else -> putInt(key(c), value as Int)
        }
    }.apply().also { if (c.key == "uiScale") { reopenGroup = selectedGroup; main.post { recreate() } } } // the new size shows at once
    private fun choice(key: String) = (streaming + pictureAndSound + advanced).first { it.key == key }

    private fun choiceRow(c: Choice, read: () -> Any = { stored(c) }, write: (Any) -> Unit = { store(c, it) }) {
        fun current() = read().let { saved -> c.values.indexOfFirst { it.first == saved }.coerceAtLeast(0) }
        val isSwitch = isSettingSwitch(c.values, on, off)
        val words = text("", BODY, color = TEXT_2)
        if (!isSwitch) words.opens()
        val track = View(this)
        val value = if (isSwitch) LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(words, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            addView(track, LinearLayout.LayoutParams(dp(32), dp(17)))
        } else words
        var focused = false
        lateinit var row: SettingView
        fun draw() {
            val index = current()
            if (c.hints.isNotEmpty()) row.swapHelp(getString(c.hints[index], c.values[index].second))
            if (c.key == "subPosition") row.swapHelp(if (blackBarFits(Settings.subtitleSize(this))) c.hint
                else getString(R.string.subtitle_position_picture_hint))
            words.setTextColor(when {
                !focused -> TEXT_2
                isSwitch -> TEXT
                else -> TUNGSTEN
            })
            words.text = c.values[index].second
            if (isSwitch) track.background = switchFace(c.values[index].first == true)
        }
        fun select(index: Int) {
            val selected = c.values[index].first
            if (selected == read()) return
            if (c.key == "subSize") Settings.setSubtitleSize(this, selected as Int) else write(selected)
            refresh.forEach { it() }
            if (c.key == FriendAlerts.ON) refreshQuickAvailability()
        }
        val label = if (selectedGroup == Group.SUBTITLES) c.shortLabel else c.label
        row = settingRow(label, value, c.hint, c.perProfile, openOnRight = !isSwitch, focus = { has -> focused = has; draw() }) {
            if (isSwitch) select(1 - current())
            else {
                val values = if (c.key == "subPosition") positionOptions(c.values, blackBarFits(Settings.subtitleSize(this))) else c.values
                choose(c.label, values.map { if (it.first == c.marked) "${it.second} ${getString(R.string.showing_default)}" else it.second },
                    checked = current(), pick = ::select)
                if (c.key.startsWith("sub")) keepSampleVisible()
            }
        }
        refresh += ::draw
        draw()
    }

    /** A language for this profile, picked from a list. */
    private fun languageRow(key: String, label: String, help: String, emptyLabel: Int = R.string.tv_language) {
        val codes = listOf("") + Languages.all
        // Audio language was once shared by every profile: that pick stands until this profile makes its own.
        fun current() = if (key == "audioFallback") Settings.fallbackAudio(this)
            else prefs.getString(Settings.profileKey(this, key), if (key == "audioLang") prefs.getString(key, "") else "").orEmpty()
        fun name(code: String) = if (code.isEmpty()) getString(emptyLabel) else Languages.name(code)
        val value = text("", BODY, color = TEXT_2).apply { opens() }
        fun draw() { value.text = name(current()) }
        settingRow(label, value, help, perProfile = true, openOnRight = true, focus = { value.setTextColor(if (it) TUNGSTEN else TEXT_2) }) {
            choose(label, codes.map(::name), checked = codes.indexOf(current()).coerceAtLeast(0), shown = ::pageByTen) { i ->
                prefs.edit().putString(Settings.profileKey(this, key), codes[i]).apply()
                refresh.forEach { it() }
            }
            if (key == "subLang") keepSampleVisible()
        }
        refresh += ::draw
        draw()
    }

    /** A long list's Left and Right go 10 rows up or down, so a language far down is a few presses away (A-708). */
    private fun pageByTen(rows: List<TextView>) = rows.forEachIndexed { i, row ->
        row.setOnKeyListener { _, code, event ->
            val step = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> -10; KeyEvent.KEYCODE_DPAD_RIGHT -> 10; else -> return@setOnKeyListener false }
            if (event.action == KeyEvent.ACTION_DOWN) rows[(i + step).coerceIn(0, rows.lastIndex)].requestFocus()
            true
        }
    }

    private fun presetRow() {
        val value = text("", BODY, color = TEXT_2).apply { opens() }
        fun current() = PRESETS.indexOfFirst { (_, _, rows) -> rows.all { (key, v) -> stored(choice(key)) == v } }
        lateinit var row: SettingView
        fun draw() { // the help is the shown preset's own, with what it sets (A-702)
            val preset = PRESETS.getOrNull(current())
            value.text = getString(preset?.first ?: R.string.custom)
            row.swapHelp(if (preset != null) getString(preset.second, value.text) else getString(R.string.custom_hint, value.text,
                getString(R.string.max_quality), getString(R.string.max_size), getString(R.string.release_type), getString(R.string.hdr_choice)))
        }
        val label = getString(R.string.source_choice)
        row = settingRow(label, value, "", openOnRight = true,
            focus = { value.setTextColor(if (it) TUNGSTEN else TEXT_2) }) {
            choose(label, PRESETS.map { getString(it.first) }, checked = current()) { index ->
                if (index == current()) return@choose
                PRESETS[index].third.forEach { (key, v) -> store(choice(key), v) }
                refresh.forEach { it() }
            }
        }
        refresh += ::draw
        draw()
    }

    /**
     * The language Alder shows, picked here so TVs without Android 13's per-app language page (Fire OS, Android 8–12)
     * can change it too. Each language is named in its own words, so anyone can find theirs.
     */
    private fun appLanguageRow() {
        val current = Settings.appLanguage(this)
        val system = android.content.res.Resources.getSystem().configuration
        @Suppress("DEPRECATION") val tv = if (android.os.Build.VERSION.SDK_INT >= 24) system.locales[0] else system.locale
        val names = listOf("" to getString(R.string.tv_language_named, tv.getDisplayLanguage(tv).replaceFirstChar { it.titlecase(tv) })) +
            APP_LANGUAGES.map { tag -> tag to Locale.forLanguageTag(tag).let { it.getDisplayName(it).replaceFirstChar { c -> c.titlecase(it) } } }
        // "es-MX" picked on Android's own page is Spanish here.
        val at = names.indexOfFirst { it.first == current }.takeIf { it >= 0 }
            ?: names.indexOfFirst { it.first.isNotEmpty() && it.first.substringBefore('-') == current.substringBefore('-') }.coerceAtLeast(0)
        actionRow(getString(R.string.app_language), names[at].second, getString(R.string.app_language_hint), openOnRight = true) {
            choose(getString(R.string.app_language), names.map { it.second }, checked = at) { i ->
                val picked = names[i].first
                if (picked == current) return@choose
                Settings.setAppLanguage(this, picked)
                // Android 13 and later redraw every screen in the new language by themselves; before that, start over.
                if (android.os.Build.VERSION.SDK_INT < 33) {
                    finishAffinity()
                    packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
                }
            }
        }
    }

    private companion object {
        const val UNLOCK_TO_CLEAR = 7
        const val BUSY = "busy" // the ring beside a value while it waits
        /** The languages Alder has words for, besides English; res/xml/locales_config.xml lists the same. */
        val APP_LANGUAGES = listOf("en", "es", "pt-BR", "fr", "de", "it", "hi", "ar")
        val PRESETS = listOf(
            Triple(R.string.preset_addon_order, R.string.preset_addon_order_hint, mapOf("release" to "", "hdrPref" to "", "maxHeight" to 0, "maxSizeGb" to 0)),
            Triple(R.string.preset_best_picture, R.string.preset_best_picture_hint, mapOf("release" to "remux", "hdrPref" to "dv", "maxHeight" to 0, "maxSizeGb" to 0)),
            Triple(R.string.preset_balanced, R.string.preset_balanced_hint, mapOf("release" to "encode", "hdrPref" to "", "maxHeight" to 0, "maxSizeGb" to 20)),
            Triple(R.string.preset_fast_start, R.string.preset_fast_start_hint, mapOf("release" to "web", "hdrPref" to "", "maxHeight" to 1080, "maxSizeGb" to 10)),
        )
    }

    @Suppress("DEPRECATION")
    private fun askPinToClear() =
        startActivityForResult(Intent(this, ProfilesActivity::class.java).putExtra(ProfilesActivity.UNLOCK, true), UNLOCK_TO_CLEAR)

    private fun clearStorage() = (getSystemService(ACTIVITY_SERVICE) as ActivityManager).clearApplicationUserData()

    @Deprecated("Activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == UNLOCK_TO_CLEAR && resultCode == RESULT_OK) clearStorage()
    }

}
