package dev.alder

import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import androidx.media3.common.text.Cue

/** A range's width as a fraction of the line Media3 wraps to. */
internal typealias LineShare = (CharSequence, Int, Int) -> Float

/** Keep the player's styled originals for overlap checks and tray resizes. Only the display copy gets new breaks. */
internal class CaptionCues {
    private var originals: List<Cue> = emptyList()
    private var shown = originals
    var beside = 0
        private set

    /** Chat and reactions measure the displayed lines, including before a prewarmed player's first cue callback. */
    fun current(cues: List<Cue>) = if (cues === originals) shown else cues

    fun display(cues: List<Cue>, chatSide: Int, share: LineShare?): List<Cue> {
        // While any cue continues, keep the whole group's side. The narrower chat zone keeps file breaks.
        if (cues !== originals && cues.none { it in originals }) beside = chatSide
        originals = cues
        var out: MutableList<Cue>? = null
        if (beside == 0 && share != null) for (i in cues.indices) {
            val cue = cues[i].reflowed(share)
            if (cue !== cues[i]) (out ?: cues.toMutableList().also { out = it })[i] = cue
        }
        shown = out ?: cues
        return shown
    }
}

/**
 * Subtitle re-flow (owner 2026-12-19): a text cue the file breaks into 3 or more lines (TV-caption style files) shows in 2 balanced
 * lines when they fit [share]'s line, otherwise as the file has it. Only cues the file doesn't place (no line, [hasDefaultBox], not
 * vertical); the cue keeps its box and spans keep their characters. Runs at display after [withViewerStyle]; a cue with
 * fewer lines allocates nothing.
 */
internal fun Cue.reflowed(share: LineShare): Cue {
    val source = text ?: return this // image subtitles keep their pixels
    if (verticalType != Cue.TYPE_UNSET || line != Cue.DIMEN_UNSET || !hasDefaultBox()) return this
    val flowed = reflowedText(source, share) ?: return this
    if (source !is Spanned) return buildUpon().setText(flowed).build()
    val styled = SpannableString(flowed) // the same length: each span stays on its characters
    for (span in source.getSpans(0, source.length, Any::class.java)) {
        styled.setSpan(span, source.getSpanStart(span), source.getSpanEnd(span), source.getSpanFlags(span))
    }
    return buildUpon().setText(styled).build()
}

/**
 * [text] (3 or more lines) in 2: joined with spaces, then broken at the space that balances the two lines' widths best, the bottom one
 * the longer on a tie (broadcast style). A first line that is a speaker label (`RING ANNOUNCER:`) stays line 1 and the rest becomes line 2.
 * Null to keep the file's breaks for fewer than 3 lines, any blank or whitespace-only line, no spaces, a dialogue dash or lyric mark
 * after indentation on any line, a label without a colon, or no pair of lines (including the label) fitting [LINE_FILL] of [share]'s line.
 */
internal fun reflowedText(text: CharSequence, share: LineShare): String? {
    val firstBreak = indexOfBreak(text, 0)
    if (firstBreak < 0 || indexOfBreak(text, firstBreak + 1) < 0) return null
    if (' ' !in text) return null // no spaces between words (Chinese, Japanese): joining would add some
    var start = 0
    do {
        while (start < text.length && text[start] != '\n' && text[start].isWhitespace()) start++
        if (start == text.length || text[start] in "\n-–—―‒‐‑♪#") return null
        start = indexOfBreak(text, start) + 1
    } while (start != 0)
    val label = isSpeakerLabel(text, firstBreak)
    if (label && (text.indexOf(':') !in 0 until firstBreak || share(text, 0, firstBreak) > LINE_FILL)) return null
    val chars = CharArray(text.length) { i -> if (text[i] == '\n' && !(label && i == firstBreak)) ' ' else text[i] }
    val joined = String(chars)
    if (label) return if (share(joined, firstBreak + 1, joined.length) <= LINE_FILL) joined else null
    var best = -1
    var bestGap = Float.MAX_VALUE
    for (i in 1 until joined.length - 1) { // left to right, so of two equally balanced breaks the first, with the longer bottom line, stays
        if (joined[i] != ' ' || joined[i - 1] == ' ' || joined[i + 1] == ' ') continue // a run of spaces: one would start or end a line
        val top = share(joined, 0, i)
        val bottom = share(joined, i + 1, joined.length)
        if (top > LINE_FILL || bottom > LINE_FILL) continue
        val gap = Math.abs(bottom - top)
        if (gap < bestGap) {
            best = i
            bestGap = gap
        }
    }
    if (best < 0) return null
    chars[best] = '\n'
    return String(chars)
}

/**
 * The most of the painter's line a re-flowed line may fill: 0.9, as Black Bar counts lines ([PlayerActivity.barShownLines]), so a
 * re-flowed cue still counts 2 lines there and stays in the bar; it also leaves room for bold, which [share] measures as regular.
 */
private const val LINE_FILL = 0.9f

/**
 * Across, the file left it where the parser puts an unplaced cue: no position or size (SubRip), or centred on the middle at full width,
 * as Media3 1.9 builds a WebVTT cue without `position:`/`size:`/`align:` (0.5, middle, 1.0) and an SSA cue at `\an2` without `\pos`
 * (0.5, middle, no size). An explicit `position:50%`, or `\pos` on the default spot itself, reads the same and keeps its box either way;
 * a `\pos` anywhere else keeps its line ([hasDefaultLine]), so it stays as the file has it.
 */
private fun Cue.hasDefaultBox() = (textAlignment == null || textAlignment == Layout.Alignment.ALIGN_CENTER) &&
    (position == Cue.DIMEN_UNSET || position == 0.5f && positionAnchor == Cue.ANCHOR_TYPE_MIDDLE) &&
    (size == Cue.DIMEN_UNSET || size == 1f)

private fun indexOfBreak(text: CharSequence, from: Int): Int {
    for (i in from until text.length) if (text[i] == '\n') return i
    return -1
}

/**
 * Text up to [end] is a speaker label (`BILL`, `RING ANNOUNCER:`, `PAM (ON PHONE):`, `CROWD: (CHANTING)`): capitals (at least two), digits,
 * spaces and `.'#&-:()[]`. A plain multiword first line in entirely uppercase dialogue still balances.
 */
private fun isSpeakerLabel(text: CharSequence, end: Int): Boolean {
    var capitals = 0
    var spaces = 0
    var marks = 0
    for (i in 0 until end) {
        val c = text[i]
        when {
            Character.isUpperCase(c) -> capitals++
            c == ' ' -> spaces++
            c == ':' || c == '(' || c == '[' -> marks++
            Character.isDigit(c) || c in ".'#&-)]" -> {}
            else -> return false
        }
    }
    return capitals >= 2 && (spaces == 0 || marks > 0 || (end + 1 until text.length).any { text[it].isLowerCase() })
}
