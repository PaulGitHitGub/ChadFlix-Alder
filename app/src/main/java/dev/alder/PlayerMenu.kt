package dev.alder

import android.view.KeyEvent
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes

// ChadFlix: what the player's Audio & Subtitles menu and Info pop-up decide, kept apart from the views so it can be tested.

/** One audio or subtitle track as the menu sees it. [plain]: not forced, SDH or commentary. [off]: the Subtitles' Off row. */
internal data class MenuTrack(
    val id: String,
    val language: String?,
    val selected: Boolean = false,
    val plain: Boolean = true,
    val addon: Boolean = false,
    val off: Boolean = false,
    /** Audio only: the format Alder itself would pick for this language (see [preferredAudioFormats]). */
    val preferred: Boolean = false,
)

/**
 * The rows a column shows before "More": Off, the track in use, the best plain English track, and the best plain track
 * in the title's [originalLanguage] (null: unknown, so only English and the track in use). "English" is literal, not the
 * TV's language. The best track of a language is a plain one, then the one Alder would play ([MenuTrack.preferred]), from the file before an add-on, then in file order; a
 * language with no plain track gives its first. A language never shows twice: when the track in use is of that language
 * it is the one shown. A track with no language shows only when it is in use. Every track not listed here is behind More.
 */
internal fun defaultTrackIds(tracks: List<MenuTrack>, originalLanguage: String?): Set<String> {
    val shown = HashSet<String>()
    tracks.forEach { if (it.off || it.selected) shown += it.id }
    fun best(language: String?) = language?.let { code ->
        if (tracks.any { it.id in shown && !it.off && Languages.match(it.language, code) > 0 }) null
        else tracks.filter { !it.off && Languages.match(it.language, code) > 0 }.sortedWith(compareBy({ !it.plain }, { !it.preferred }, { it.addon })).firstOrNull()
    }
    best("en")?.let { shown += it.id }
    best(originalLanguage)?.let { shown += it.id }
    return shown
}

// Whole words only: a letter on either side ("Atmosphere", "Accessible") never counts, but "_", "." and digits do ("TrueHD_Atmos_7.1").
private fun word(re: String) = Regex("(?<![a-z])(?:$re)(?![a-z])", RegexOption.IGNORE_CASE)

// A role word with "non", "no" or "not" before it ("Non-Forced", "No SDH", "not forced") says the track is not that kind.
private fun roleLabel(re: String) = Regex("(?<![a-z])(?<!\\b(?:no|non|not)[-_. ])(?:$re)(?![a-z])", RegexOption.IGNORE_CASE)

private val LABEL_COMMENTARY = roleLabel("commentary")
private val LABEL_DESCRIPTIVE = roleLabel("descriptive|descriptions?|audio[-_. ]?descriptions?")
private val LABEL_SDH = roleLabel("sdh|cc|hoh|hearing[-_. ]?impaired|(?:closed[-_. ]?)?captions?")
private val LABEL_FORCED = roleLabel("forced")
private val ODD_LABEL = roleLabel("sdh|cc|hoh|hearing|forced|commentary|description|descriptive|captions?")

/** A track that is not forced-only, for the deaf and hard of hearing, a commentary or a description for the blind. */
internal fun plainTrack(selectionFlags: Int, roleFlags: Int, label: String?): Boolean {
    if (selectionFlags and C.SELECTION_FLAG_FORCED != 0) return false
    val odd = C.ROLE_FLAG_COMMENTARY or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND or C.ROLE_FLAG_DESCRIBES_VIDEO or C.ROLE_FLAG_CAPTION
    return roleFlags and odd == 0 && !ODD_LABEL.containsMatchIn(label.orEmpty())
}

/** When the title ends in wall-clock ms, or null for a trailer, live TV or a length not known. */
internal fun endsAtTime(now: Long, duration: Long, position: Long, speed: Float, trailer: Boolean, live: Boolean): Long? =
    if (trailer || live || duration <= 0) null else now + ((duration - position).coerceAtLeast(0) / speed).toLong()

/** "2 hr 52 mins"; null for no length. The screen passes its words. */
internal fun runtimeWords(ms: Long, hoursMinutes: String = "%1\$d hr %2\$d mins", hours: String = "%1\$d hr",
                          minutes: String = "%1\$d mins", locale: java.util.Locale = java.util.Locale.getDefault()): String? {
    val total = ms / 60_000
    return when {
        total <= 0 -> null
        total < 60 -> minutes.format(locale, total)
        total % 60 == 0L -> hours.format(locale, total / 60)
        else -> hoursMinutes.format(locale, total / 60, total % 60)
    }
}

/** The Info pop-up's facts line, "2026 • R • 2 hr 52 mins": the year, the content rating and the length, whichever are known. */
internal fun infoFacts(year: String?, certificate: String?, runtime: String?): String =
    listOfNotNull(year, certificate, runtime).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" • ")

/**
 * The Info pop-up's episode line, "S2: E5  ·  Pilot" in the title page's own translated [label] (guide_episode_label): the playing
 * [video] from the show's episodes, else the line the title page or Home [sent] with it ("S2 E5  ·  Pilot"; the show's episodes may
 * not have loaded yet). A special is "S0: E3", as on the title page. Null for a film, a trailer or a video without a number, whatever
 * was sent for it ("S0 E0  ·  Film", or Home's bare "Film").
 */
internal fun infoEpisode(video: Video?, sent: String?, label: (season: Int, episode: Int) -> String): String? {
    val numbered = video?.takeIf { episodeNumber(it.season, it.episode) != null }
    val (number, title) = if (numbered != null) (numbered.season to numbered.episode) to numbered.title else {
        val line = sent?.trim(' ', '·').orEmpty()
        (parseEpisodeLabel(line.substringBefore("  ·  ").trim()) ?: return null) to line.substringAfter("  ·  ", "")
    }
    return listOfNotNull(label(number.first, number.second), title.trim().takeIf(String::isNotEmpty)).joinToString("  ·  ")
}

/**
 * The Info pop-up's plot: for an episode its own overview, from the show's episodes the player already has (what More Episodes
 * shows), else the show's plot ([showPlot]); a film's plot. Null when there is none.
 */
internal fun infoPlot(episodeOverview: String?, showPlot: String?): String? =
    episodeOverview?.trim()?.takeIf { it.isNotEmpty() } ?: showPlot?.trim()?.takeIf { it.isNotEmpty() }

/** The Info pop-up's rows, top to bottom: the logo (or name) is always there, the others only when there is something to show. */
internal enum class InfoRow { LOGO, EPISODE, FACTS, PLOT, RATINGS, BADGES }

internal const val INFO_META_H = 20 // dp, a ratings or badges row
internal const val INFO_BADGE_GAP = 8 // dp between badges
internal const val INFO_BOTTOM = 183 // dp from the screen's bottom: 48 above the seek bar's top (SEEK_BAR_BOTTOM + SEEK_BAR_H)

/**
 * dp between a row and the row above it that is showing, on a 4 / 8 / 12 / 16 dp scale: the logo then the episode or facts 12, the
 * episode, facts and plot one block 8, a 16 break before the ratings and badges, which sit 8 apart as one group. Asked of the row above that
 * is actually there, so a missing row (no ratings, no plot) leaves no gap behind it.
 */
internal fun infoGap(above: InfoRow, row: InfoRow): Int = when {
    above == InfoRow.LOGO -> 12
    row == InfoRow.BADGES && above == InfoRow.RATINGS -> 8
    row == InfoRow.RATINGS || row == InfoRow.BADGES -> 16
    else -> 8
}

/** The number in "Track N": the track's place among the tracks of its column (1 for the first), never the file's own id ("2", "aac:Main", "1/257"). */
internal fun trackNumber(position: Int): String = (position + 1).toString()

/** A role the viewer may care about. Only the fixed role words ever show, never the file's own label text. */
internal enum class TrackRole { COMMENTARY, DESCRIPTIVE, FORCED, SDH }

/**
 * The role of a track, from its [selectionFlags] and [roleFlags], else from whole role words in its [label]: Matroska does not
 * report the commentary, hearing impaired or visual impaired flags to Media3. Audio can be a commentary or a description;
 * subtitles forced or SDH. Only the role comes out of the label, none of its text.
 */
internal fun trackRole(audio: Boolean, selectionFlags: Int, roleFlags: Int, label: String? = null): TrackRole? = when {
    audio && roleFlags and C.ROLE_FLAG_COMMENTARY != 0 -> TrackRole.COMMENTARY
    audio && roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 -> TrackRole.DESCRIPTIVE
    !audio && selectionFlags and C.SELECTION_FLAG_FORCED != 0 -> TrackRole.FORCED
    !audio && roleFlags and (C.ROLE_FLAG_CAPTION or C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 -> TrackRole.SDH
    label == null -> null
    audio && LABEL_COMMENTARY.containsMatchIn(label) -> TrackRole.COMMENTARY
    audio && LABEL_DESCRIPTIVE.containsMatchIn(label) -> TrackRole.DESCRIPTIVE
    !audio && LABEL_FORCED.containsMatchIn(label) -> TrackRole.FORCED
    !audio && LABEL_SDH.containsMatchIn(label) -> TrackRole.SDH
    else -> null
}

// Collapsed columns grow to fit visible names. More reserves room for audio formats and long subtitle names.
private const val MENU_COMPACT_MIN = 80 // check slot, a short name or More, and the end pad
internal const val MENU_AUDIO_MORE_W = 268 // English + Dolby Digital Plus Atmos 5.1
internal const val MENU_SUBS_MORE_W = 214 // Portugiesisch (Brasilien)

internal fun menuColumnWidthDp(audio: Boolean, expanded: Boolean, textWidthDp: Int = 0, headerWidthDp: Int = 0): Int {
    if (audio && expanded) return MENU_AUDIO_MORE_W
    val rowWidth = MENU_CHECK_START + MENU_CHECK_SIZE + MENU_CHECK_END + textWidthDp + MENU_ROW_PAD
    val width = maxOf(rowWidth, headerWidthDp, MENU_COMPACT_MIN)
    return when {
        audio -> width.coerceAtMost(MENU_AUDIO_MORE_W)
        expanded -> maxOf(width, MENU_SUBS_MORE_W)
        else -> width
    }
}

internal const val MENU_COL_GAP = 48 // between two columns' rows

internal fun menuStartMarginPx(screen: Int, natural: Int): Int = ((screen - natural) / 2).coerceAtLeast(0)

/** Keep the opening anchor while More fits. When both pads cannot fit, split the remaining space equally. */
internal fun menuExpandedStartPx(screen: Int, natural: Int, start: Int, pad: Int): Int {
    val centred = menuStartMarginPx(screen, natural)
    if (centred < pad) return centred
    return start.coerceIn(0, screen - natural - pad)
}

internal const val MENU_RAIL_ROOM = 6 // after a language column's rows: 4 clear, then its 2 dp scroll rail, so the rail reads as that column's
internal const val MENU_ROW_H = 32
internal const val MENU_ROW_PITCH = 34 // a row and the 2 dp between two rows
internal const val MENU_MAX_ROWS = 5 // rows a column shows at most; past that it scrolls
internal const val MENU_HEAD_H = 30 // a column's title (17 at SMALL), 5, its 1 dp rule, and 7 (plus the first row's 1 dp margin: 8) to the first row
internal const val MENU_BOTTOM = 143 // 20 dp above the seek line
internal const val MENU_SAMPLE_GAP = 24
internal const val MENU_TOP_ROOM = 120 // dp at least above the panel, for the sample subtitle

/** How many rows a column shows on a screen [screenDp] high before it scrolls: [MENU_MAX_ROWS], fewer only when the screen is short. */
internal fun menuRowCount(screenDp: Int): Int =
    ((screenDp - MENU_BOTTOM - MENU_HEAD_H - MENU_TOP_ROOM) / MENU_ROW_PITCH).coerceIn(3, MENU_MAX_ROWS)

/** The panel's fixed height for [rows] rows: the title block and the rows. */
internal fun menuHeightDp(rows: Int): Int = MENU_HEAD_H + rows * MENU_ROW_PITCH

/** Alder's own choices for the subtitle look, in the order the Appearance column steps through them. */
internal val SUBTITLE_SIZES = listOf(80, 100, 130, 160) // percent of Media3's default size: Small, Medium, Large, Extra Large
internal val SUBTITLE_COLORS = listOf("white", "gray", "yellow", "cyan", "cream", "warm_white")
internal val SUBTITLE_BACKGROUNDS = listOf(true, false) // On, Off
internal val SUBTITLE_POSITIONS = listOf("bar", "low", "standard", "high", "highest") // bottom up: Black Bar, Low, Standard, High, Highest

internal const val CONTROLS_CAPTION_PADDING = 0.28f // with the controls up, subtitles sit this much of the picture above its bottom
internal const val CAPTION_BAR_MARGIN = 8 // dp Black Bar keeps clear above and below the subtitles
internal const val CAPTION_MIN_BAR = 40 // dp: a thinner bar is no bar, and Black Bar acts as Standard

/** How far above the picture's bottom a step sets subtitles, as a fraction of the picture's height. Black Bar's fallback is Standard. */
internal fun positionFraction(position: String): Float = when (position) {
    "low" -> 0.04f
    "high" -> 0.16f
    "highest" -> CONTROLS_CAPTION_PADDING
    else -> 0.08f // Standard, Media3's own
}

internal const val POSITION_DOCK_TOP = 84 // dp: while Position has focus its row sits here, inside a 2.39:1 picture and clear of the 48 dp safe margin

/**
 * The step the Position row shows: the saved one, except a Black Bar this video can't use ([place], from [captionPlace] with the controls
 * hidden, is not in the bar), which shows the step nearest to where its subtitles really go. Only picking a step saves one (owner).
 */
internal fun positionShown(saved: String, place: CaptionPlace): String =
    if (saved != "bar" || place.inBar) saved
    else SUBTITLE_POSITIONS.drop(1).minBy { kotlin.math.abs(positionFraction(it) - place.fraction) }

/** The step after [shown], wrapping. Without a bar to use it skips Black Bar: Low, Standard, High, Highest, Low (owner). */
internal fun nextPosition(shown: String, barUsable: Boolean): String {
    val steps = if (barUsable) SUBTITLE_POSITIONS else SUBTITLE_POSITIONS.drop(1)
    return steps[steppedIndex(choiceIndex(steps, shown), 1, steps.size)]
}

/** The sample in two lines, as Black Bar judges a fit: broken at the last space before its middle (or the first after it); no space, one line. */
internal fun twoLines(text: String): String {
    val at = text.lastIndexOf(' ', text.length / 2).takeIf { it > 0 } ?: text.indexOf(' ').takeIf { it > 0 } ?: return text
    return text.substring(0, at) + "\n" + text.substring(at + 1)
}

/** Lines the bar holds: [roomPx] inside its margins, a block of n lines being [firstLinePx] + (n − 1) × [lineStepPx] high. */
internal fun barLineCount(roomPx: Int, firstLinePx: Int, lineStepPx: Int): Int =
    if (lineStepPx <= 0 || roomPx < firstLinePx) 0 else 1 + (roomPx - firstLinePx) / lineStepPx

/**
 * The lines a cue shows on screen: each segment between line breaks takes ceil(its width / [availablePx]) lines. The caller passes a width
 * 10% narrower than the painter's, the margin for word wrap breaking short of it. [measure] gives a segment's width from its start and end.
 * Allocates nothing (inline, so [measure] is no object).
 */
internal inline fun shownLines(text: CharSequence, availablePx: Float, measure: (Int, Int) -> Float): Int {
    if (availablePx <= 0f) return Int.MAX_VALUE
    var lines = 0
    var start = 0
    for (i in 0..text.length) {
        if (i < text.length && text[i] != '\n') continue
        lines += Math.ceil((measure(start, i) / availablePx).toDouble()).toInt().coerceAtLeast(1)
        start = i + 1
    }
    return lines
}

/**
 * Where the subtitles go. A block is wholly in the bar or wholly in the picture, never across the edge between them (owner).
 * [inBar]: they draw on the whole player, less a [CAPTION_BAR_MARGIN] at its bottom, and each cue's middle sits at [fraction] of that
 * height, the middle of the bar. Otherwise they draw in the picture, [fraction] of its height above its bottom; that is never below 0,
 * so the block never hangs into the bar. Black Bar uses the bar only when [twoLinesPx], two lines at the current size, fit it less both
 * margins; if not, every cue of that video sits in the picture, a margin above the edge, so cues don't flip between the two.
 * [picBottom] is the picture's bottom edge in the player, [playerH] the player's height, [picH] the picture's height; all sizes in px.
 */
internal data class CaptionPlace(val inBar: Boolean, val fraction: Float)

internal fun captionPlace(position: String, controlsUp: Boolean, playerH: Int, picBottom: Int, picH: Int, twoLinesPx: Int,
                          marginPx: Int, minBarPx: Int): CaptionPlace {
    val bar = playerH - picBottom
    return when {
        controlsUp -> CaptionPlace(false, CONTROLS_CAPTION_PADDING)
        position != "bar" || bar < minBarPx || picH <= 0 -> CaptionPlace(false, positionFraction(position))
        twoLinesPx <= bar - 2 * marginPx -> CaptionPlace(true, (picBottom + bar / 2f) / (playerH - marginPx))
        else -> CaptionPlace(false, marginPx.toFloat() / picH)
    }
}

/** The place of [current] in [choices]; a value that is no choice (an old setting) counts as the first. */
internal fun <T> choiceIndex(choices: List<T>, current: T): Int = choices.indexOf(current).coerceAtLeast(0)

/** One step along [count] choices from [index], wrapping at both ends: after the last comes the first, so both arrows always work. */
internal fun steppedIndex(index: Int, delta: Int, count: Int): Int = if (count <= 0) 0 else Math.floorMod(index + delta, count)

/**
 * Where Next Episode (the button, Up Next and auto-next) goes: straight to a new player, as Play on the title page and Home have since
 * the player finds its own sources, so the sources page no longer flashes up between episodes. Always Show Sources still lists them.
 */
internal fun nextEpisodeScreen(alwaysList: Boolean): Class<out android.app.Activity> =
    if (alwaysList) StreamsActivity::class.java else PlayerActivity::class.java

/** What Back does in the open Audio & Subtitles menu. */
internal enum class MenuBack { END_PREVIEW, TO_SUBTITLES, FOLD_MORE, CLOSE }

/**
 * Back steps out one level at a time. On an Appearance row whose preview shows ([previewShown]: Size, Color and Background's sample
 * line, Position's docked place) the preview ends and focus stays on that row (the owner); Back again goes on to the subtitle in use.
 * In a language column showing More it folds; then the menu closes.
 */
internal fun menuBackAction(inAppearance: Boolean, previewShown: Boolean, moreOpen: Boolean): MenuBack = when {
    inAppearance -> if (previewShown) MenuBack.END_PREVIEW else MenuBack.TO_SUBTITLES
    moreOpen -> MenuBack.FOLD_MORE
    else -> MenuBack.CLOSE
}

/** What a key does on an Appearance row. */
internal enum class AppearanceKey { NEXT_VALUE, TO_SUBTITLES, UP, DOWN, TO_BUTTON, NOTHING }

/**
 * OK or Right steps to the next value, wrapping; Left goes back to the checked subtitle, as it does from Subtitles to Audio. In a right-to-left
 * layout the arrows mirror: Left steps and Right goes back. A held key ([repeat] above 0) never steps or goes back, so the Right that brought
 * focus here does not go on to change a value. Up and Down move between the rows; Up on the first row stays there, Down on the last goes to the
 * button. Null: a key an Appearance row does not use.
 */
internal fun appearanceKeyAction(code: Int, rtl: Boolean, index: Int, lastIndex: Int, repeat: Int): AppearanceKey? {
    val forward = if (rtl) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
    val back = if (rtl) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
    return when (code) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, forward ->
            if (repeat > 0) AppearanceKey.NOTHING else AppearanceKey.NEXT_VALUE
        back -> if (repeat > 0) AppearanceKey.NOTHING else AppearanceKey.TO_SUBTITLES
        KeyEvent.KEYCODE_DPAD_UP -> if (index > 0) AppearanceKey.UP else AppearanceKey.NOTHING
        KeyEvent.KEYCODE_DPAD_DOWN -> if (index < lastIndex) AppearanceKey.DOWN else AppearanceKey.TO_BUTTON
        else -> null
    }
}

// Inside a row (the white pill when focused), in dp from the column's edge: [MENU_ROW_PAD] at both ends in every column. A column's title, a
// check's glyph and an Appearance label start there; a track's name starts at 32, past the check and 8 dp. Appearance has no check: its
// label starts at the pad and its "dot value ›" ends at the pad on the other side, so the values and arrows of the four rows line up.
internal const val MENU_ROW_PAD = 12
internal const val MENU_CHECK_START = MENU_ROW_PAD - 2 // the check's box: its glyph has 2 dp of air at each side, so the glyph starts at the pad
internal const val MENU_CHECK_SIZE = 16
internal const val MENU_CHECK_END = 6 // to the name: 8 from the glyph
internal const val MENU_DETAIL_GAP = 8 // between a name and its role word or format
internal const val APPEARANCE_W = 176 // the Appearance column's width, unless a translation needs more
internal const val APPEARANCE_LABEL_GAP = 16 // dp at least from a label to its row's value
internal const val APPEARANCE_CHEVRON_GAP = 6 // dp from a value to its arrow's glyph
internal const val APPEARANCE_CHEVRON_GLYPH = 7 // dp, the arrow's glyph in its box (ic_chevron_end at 16 dp)
internal const val APPEARANCE_CHEVRON_AIR_START = 5 // dp of empty box before the glyph
internal const val APPEARANCE_CHEVRON_AIR_END = 4 // dp of empty box after the glyph's tip
internal const val APPEARANCE_CHEVRON = APPEARANCE_CHEVRON_AIR_START + APPEARANCE_CHEVRON_GLYPH + APPEARANCE_CHEVRON_AIR_END // 16, the box
internal const val APPEARANCE_MAX = 300 // the three columns must fit one screen

/**
 * The width of the Appearance column in dp: [APPEARANCE_W], or wider when this language needs it, at most [APPEARANCE_MAX]. [widestRowDp]: the
 * widest of the four rows' label, [APPEARANCE_LABEL_GAP], (the Color row's dot and its gap) and the row's widest value. At the cap the label ellipsizes first.
 */
internal fun appearanceColumnDp(widestRowDp: Int): Int =
    (MENU_ROW_PAD + widestRowDp + APPEARANCE_CHEVRON_GAP + APPEARANCE_CHEVRON_GLYPH + MENU_ROW_PAD).coerceIn(APPEARANCE_W, APPEARANCE_MAX)

/**
 * The menu's dim over the picture: black at 0.6 (0x99); over HDR video 0.9 (0xE6). The menu is drawn at SDR white, which on an HDR
 * picture is no brighter than the highlights behind it, and 0.6 leaves those at 40% of their light: the grey text (#C4C4C8) sits on a
 * backdrop as bright as itself (contrast 1.05 measured on the owner's photo). At 0.9 a highlight keeps 10%, so the text has about 3:1
 * against the picture before its shadow, and more with it.
 */
internal const val MENU_DIM_SDR = 0x99000000.toInt() // black at 0.6
internal const val MENU_DIM_HDR = 0xE6000000.toInt() // black at 0.9
internal const val MENU_DIM_REDUCED = 0xF2000000.toInt() // 95% black keeps the darker menu readable over bright video
internal fun menuDimColor(hdr: Boolean, reduced: Boolean = false): Int = when {
    reduced -> MENU_DIM_REDUCED
    hdr -> MENU_DIM_HDR
    else -> MENU_DIM_SDR
}

internal fun reduceHighlights(enabled: Boolean, displayHdr: Boolean, videoHdr: Boolean) = enabled && displayHdr && videoHdr

/**
 * Whether the video is HDR. The video's own colour transfer wins: PQ (HDR10, Dolby Vision) and HLG are HDR; any other transfer is not, so
 * an SDR file named "HDRip" is not. With no transfer, use the Dolby Vision MIME type or the source's HDR hint.
 */
internal fun isHdrVideo(colorTransfer: Int?, nameSaysHdr: Boolean, mime: String? = null): Boolean = when (colorTransfer) {
    C.COLOR_TRANSFER_ST2084, C.COLOR_TRANSFER_HLG -> true
    null, Format.NO_VALUE -> mime == MimeTypes.VIDEO_DOLBY_VISION || nameSaysHdr
    else -> false
}

/** Captions follow the menu header as the number of visible rows changes. */
internal fun menuCaptionBottomPx(menuTopPx: Int, gapPx: Int): Int = (menuTopPx - gapPx).coerceAtLeast(0)

/**
 * An audio track's codec and channels for under More: "Dolby TrueHD Atmos 7.1". Matroska reports Atmos as plain TrueHD or E-AC-3
 * and DTS:X and DTS-HD MA as DTS, so those three words (and only those) are taken from the file's [label] when it has them as
 * whole words. Nothing else from the label ever shows, so "BTM TrueHD Atmos 7.1" gives no "BTM".
 */
internal fun audioFormatText(codec: String?, mime: String?, label: String?, channels: String?): String {
    fun has(re: String) = label != null && word(re).containsMatchIn(label)
    val dts = mime == MimeTypes.AUDIO_DTS || mime == MimeTypes.AUDIO_DTS_HD
    val named = when {
        codec == null -> null
        (mime == MimeTypes.AUDIO_E_AC3 || mime == MimeTypes.AUDIO_TRUEHD) && has("atmos") -> "$codec Atmos"
        dts && has("dts[-_.: ]?x(?!26[45])") -> "DTS:X"
        dts && has("dts[-_.: ]?hd[-_.: ]?(?:ma|master[-_.: ]?audio)") -> "DTS-HD MA"
        else -> codec
    }
    return listOfNotNull(named, channels).joinToString(" ")
}

/**
 * What follows a track's name on its row. Before More nothing: a row is only the language (or "Track N"). Under More the [role] word
 * ("Commentary", "Forced", "SDH") and an audio track's [format]: "Commentary · Dolby Digital 5.1". The file's own label (where uploaders put
 * release group names) never shows.
 */
internal fun rowDetail(expanded: Boolean, role: String, format: String): String =
    if (!expanded) "" else listOf(role, format).filter { it.isNotEmpty() }.joinToString(" · ")

internal const val SEEK_BAR_BOTTOM = 111 // dp from the screen's bottom to the seek bar
internal const val SEEK_BAR_H = 24 // dp, the seek bar's height
