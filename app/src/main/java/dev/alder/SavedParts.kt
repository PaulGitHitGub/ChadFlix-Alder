package dev.alder

import android.content.Context
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import org.json.JSONObject

internal fun Context.seasonName(season: Int) =
    if (season == 0) getString(R.string.season_specials) else getString(R.string.season_number, season)

internal fun Context.partLabel(part: SavedPart) =
    part.episode?.let { episodeCode(part.season, it) } ?: seasonName(part.season)

internal fun Context.partCaption(part: SavedPart) = if (part.episode == null)
    resources.getQuantityString(R.plurals.guide_episodes, part.count, part.count)
else part.title?.ifBlank { null } ?: getString(R.string.episode_number, part.episode)

internal fun Context.guideIntent(title: WatchTitle) = requireNotNull(title.part).let { part ->
    homeDetailsIntent(title.type, part.show, title.name, part.showPoster, Tmdb.savedBackdrop(part.show), null, Images.logoFor(part.show))
        .putExtra("savedSeason", part.season).putExtra("savedEpisode", part.episode ?: -1)
}

internal fun partHeading(name: String, count: String) = SpannableString("$name${Screen.DOT}$count").apply {
    setSpan(ForegroundColorSpan(HomeStyle.LABEL_GREY), name.length, length, 0)
    setSpan(RelativeSizeSpan(Screen.BODY / HomeStyle.ROW_TITLE), name.length, length, 0)
}

internal fun Screen.partChip(label: String, color: Int = HomeStyle.WHITE) = text(label, 11.5f, bold = true, color = color).apply {
    background = rounded(0x99000000.toInt(), 4)
    setPadding(dp(6), 0, dp(6), 0)
    gravity = Gravity.CENTER
    includeFontPadding = false
    setSingleLine()
    ellipsize = TextUtils.TruncateAt.END
}

/** The guide's spoiler rule, including the real playback id and the 1 ms next-up marker. */
internal fun WatchTitle.spoils(blur: Boolean, entries: Map<String, JSONObject>, ticks: Set<String>): Boolean {
    if (!blur || part?.episode == null || id in ticks) return false
    val entry = entries[part.show] ?: return true
    val resume = part.video?.let { Library.resumeAt(entry, it) } ?: 0L
    return episodeSpoils(true, false, resume, entry.optJSONObject("state")?.optLong("duration") ?: 0L)
}

/** Read the guide's cached video order once per show to decode Stremio's watched bits. No network. */
internal fun savedTicks(key: String, titles: List<WatchTitle>, entries: Map<String, JSONObject>): Set<String> {
    val addons by lazy { Stremio.savedAddons(key).orEmpty() }
    val checked = hashSetOf<String>()
    return buildSet {
        for (title in titles) {
            val part = title.part ?: continue
            val entry = entries[part.show] ?: continue
            if (!checked.add(part.show) || entry.optJSONObject("state")?.text("watched") == null) continue
            val videos = addons.firstNotNullOfOrNull {
                if (it.serves("meta", title.type, part.show)) runCatching { it.savedEpisodes(part.show, title.type) }.getOrNull() else null
            } ?: continue
            val seen = Library.watched(entry, videos)
            videos.groupBy { it.season }.forEach { (season, group) ->
                if (group.all { it.id in seen }) add("${part.show}:$season")
                group.forEach { if (it.id in seen) add("${part.show}:$season:${it.episode}") }
            }
        }
    }
}
