package dev.alder

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * System errors in the notification pop-up's place and material ([NotifyMe.problem] decides when and whose turn it is):
 * a banner for its 6 seconds, then one line in the strip under the top bar; on a page with nothing to browse, the same
 * card in the middle. The button is the app's pill: grey at rest, white with black words when it has the remote.
 */
internal object ErrorPopup {
    /** The button in the banner and the line, as tall as a filter pill. */
    const val PILL_H = 28
    const val LINE_H = 42
    /** The line's top: centred between the top bar (ends at 46.5 dp) and the posters (from 102 dp). */
    const val LINE_TOP = 53
}

private const val PILL = "problem-pill"

/** The pop-up's card face, the notification's and the error's. */
internal fun Screen.popupFace() = rounded(0xff181512.toInt(), 8).apply { setStroke(dp(1), Screen.GLASS_EDGE) }

/** One line of the pop-up. It wraps (a notification's title is cut with an ellipsis; an error's words must be read). */
private fun Screen.cardLine(value: CharSequence, size: Float, bold: Boolean, color: Int) = text("", size, bold, color).apply {
    text = value
    maxLines = 3
    ellipsize = TextUtils.TruncateAt.END
    gravity = Gravity.CENTER
    includeFontPadding = false
    if (android.os.Build.VERSION.SDK_INT >= 23) breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
}

/** The advice sentences that say to try again, and what the pop-up says instead. */
private val NO_RETRY_WORDS = listOf(
    R.string.failure_advice_connection to R.string.popup_check_connection, // timeout, address and network read the same
    R.string.failure_advice_busy to R.string.popup_service_busy,
    R.string.failure_advice_server to R.string.popup_service_unavailable,
    R.string.failure_advice_response to R.string.popup_unreadable_reply,
    R.string.failure_advice_other to R.string.popup_send_report,
)

/** What to do. The button already says Try Again, so the pop-up's sentence does not say it too. */
private fun Screen.advice(message: String): String {
    val sentence = message.substringAfter('\n', "")
    return NO_RETRY_WORDS.firstOrNull { sentence == getString(it.first) }?.let { getString(it.second) } ?: sentence
}

/** A list's failure without its "· Try Again Later", for the same reason. Its other places keep the whole sentence. */
internal fun Context.listUnavailable(name: String) = getString(R.string.lbx_unavailable, name).substringBeforeLast(" · ")

/** Try Again, drawn as a button. The card holds the remote, not the button: [litPill] shows that. */
private fun Screen.problemPill() = text(getString(R.string.action_try_again), Screen.SMALL, true, HomeStyle.WHITE).apply {
    tag = PILL
    gravity = Gravity.CENTER
    includeFontPadding = false
    minHeight = dp(ErrorPopup.PILL_H)
    minWidth = dp(Screen.PILL_MIN_W)
    setPadding(dp(16), 0, dp(16), 0)
    litPill(this, false)
}

private fun litPill(pill: TextView, has: Boolean) {
    pill.background = HomeStyle.pill(if (has) HomeStyle.WHITE else Screen.GLASS_FOCUSED).apply {
        if (has) setStroke((pill.resources.displayMetrics.density).toInt(), Screen.TUNGSTEN)
    }
    pill.setTextColor(if (has) HomeStyle.BLACK else HomeStyle.WHITE)
    val grown = if (has) Screen.CHIP_GROW else 1f
    pill.scaleX = grown
    pill.scaleY = grown
}

/** The card has the remote, or no longer has it. */
internal fun litProblem(card: View, has: Boolean) = card.findViewWithTag<TextView>(PILL)?.let { litPill(it, has) }

/** As wide as its longest drawn line, up to [most], so the card has the same space on both sides, a wrapped line included. */
private class Hug(s: Screen, private val most: Int) : LinearLayout(s) {
    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val room = minOf(most, MeasureSpec.getSize(widthSpec))
        super.onMeasure(MeasureSpec.makeMeasureSpec(room, MeasureSpec.AT_MOST), heightSpec)
        val wide = drawn(this)
        if (wide in 1 until measuredWidth) super.onMeasure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY), heightSpec)
    }

    private fun drawn(v: View): Int = when {
        v is ViewGroup -> v.paddingLeft + v.paddingRight + (0 until v.childCount).maxOf { drawn(v.getChildAt(it)) }
        v is TextView && !v.isClickable && v.tag != PILL -> v.layout?.let { l ->
            (0 until l.lineCount).maxOf { kotlin.math.ceil(l.getLineMax(it)).toInt() } + v.compoundPaddingLeft + v.compoundPaddingRight
        } ?: v.measuredWidth
        else -> v.measuredWidth // the button keeps its own shape
    }
}

/** The pop-up as it arrives: what failed, what to do, Try Again. No arrow: nothing opens (guide, rule 8). */
internal fun Screen.problemOpen(message: String): LinearLayout = Hug(this, dp(300)).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    background = popupFace()
    setPadding(dp(20), dp(18), dp(20), dp(20)) // the letters sit low in their line: about 20 dp of space on all four sides
    clipToPadding = false // the focused button grows 4% past the bottom padding
    clipChildren = false
    addView(cardLine(message.substringBefore('\n'), Screen.BODY, true, Screen.TEXT), LinearLayout.LayoutParams(-2, -2))
    advice(message).takeIf { it.isNotEmpty() }?.let {
        addView(cardLine(it, Screen.SMALL, false, Screen.TEXT_2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
    }
    addView(problemPill(), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16) })
}

/**
 * After its 6 seconds, one line: what failed, and the same button at its right end.
 * Two or more failed add-ons are counted rather than cut ("4 Add-Ons Couldn't Load"); the banner keeps their names.
 * One name too long for the strip is shortened, never the button.
 */
internal fun Screen.problemFolded(message: String, failed: Int = 1) = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    background = popupFace()
    minimumHeight = dp(ErrorPopup.LINE_H)
    val around = dp((ErrorPopup.LINE_H - ErrorPopup.PILL_H) / 2) // the button's space above, below and to its right
    setPadding(dp(20), 0, around, 0)
    val title = if (failed > 1) resources.getQuantityString(R.plurals.popup_addons_failed, failed, failed) else message.substringBefore('\n')
    val name = cardLine("", Screen.BODY, true, Screen.TEXT).apply {
        setSingleLine()
        ellipsize = null
        gravity = Gravity.START
    }
    val pill = problemPill()
    val gap = dp(20)
    val button = maxOf(pill.paint.measureText(pill.text.toString()).toInt() + 2 * dp(16), dp(Screen.PILL_MIN_W))
    var shown: CharSequence = title
    val over = android.text.Layout.getDesiredWidth(title, name.paint) - (dp(440) - dp(20) - around - gap - button)
    if (over > 0) {
        val (before, after) = getString(R.string.catalog_addon_failed, "\u0001").split('\u0001')
        val named = title.length > before.length + after.length && title.startsWith(before) && title.endsWith(after)
        val cut = if (named) title.substring(before.length, title.length - after.length) else title
        var kept = TextUtils.ellipsize(cut, name.paint, name.paint.measureText(cut) - over - dp(2), TextUtils.TruncateAt.END).toString()
        kept = kept.replace(Regex("[,\\s]+\u2026$"), "\u2026") // never "Torrentio,…"
        shown = if (named) "$before$kept$after" else kept
    }
    name.text = shown
    contentDescription = "$title, ${getString(R.string.action_try_again)}"
    addView(name, LinearLayout.LayoutParams(-2, -2))
    addView(pill, LinearLayout.LayoutParams(-2, -2).apply { marginStart = gap })
}

/**
 * Nothing to browse: the pop-up's card grown, with no timer, and Try Again as the app's button.
 * As wide as its words, with the same space all round (the top a little less: the letters sit low in their line).
 * Child 1 of the returned card is Try Again, as [Screen.failed] has it.
 */
internal fun Screen.problemAlone(message: String, retry: () -> Unit): LinearLayout = Hug(this, dp(400)).apply {
    orientation = LinearLayout.VERTICAL
    gravity = Gravity.CENTER_HORIZONTAL
    background = popupFace()
    setPadding(dp(24), dp(20), dp(24), dp(24))
    val words = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
    words.addView(cardLine(message.substringBefore('\n'), HomeStyle.ROW_TITLE, true, Screen.TEXT), LinearLayout.LayoutParams(-2, -2))
    advice(message).takeIf { it.isNotEmpty() }?.let {
        words.addView(cardLine(it, Screen.BODY, false, Screen.TEXT_2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
    }
    addView(words, LinearLayout.LayoutParams(-2, -2))
    announceProblem(this, message)
    addView(failedButton(retry).also {
        (it.parent as? LinearLayout)?.removeView(it)
        if (android.os.Build.VERSION.SDK_INT >= 26) it.defaultFocusHighlightEnabled = false
    },
        LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
}

/** Says what failed to a screen reader, once: not again while the same words stand on this screen. */
internal fun Screen.announceProblem(view: View, message: String) {
    if (said == message) return
    said = message
    val words = listOf(message.substringBefore('\n'), advice(message)).filter { it.isNotEmpty() }.joinToString(". ") { it.trimEnd('.') }
    view.post { view.announceForAccessibility(words) }
}

/** [problemAlone] in the middle of the screen. */
internal fun Screen.problemCentred(message: String, retry: () -> Unit): LinearLayout = problemAlone(message, retry).also {
    findViewById<FrameLayout>(android.R.id.content).addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
}
