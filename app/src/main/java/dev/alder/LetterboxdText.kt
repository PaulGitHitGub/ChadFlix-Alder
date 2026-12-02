package dev.alder

import android.text.SpannableStringBuilder
import android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
import android.text.StaticLayout
import android.text.TextUtils
import android.text.format.DateUtils
import android.text.style.ForegroundColorSpan
import android.text.style.ImageSpan
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/** Created on the first Letterboxd activity card. The row shares its two immutable icon spans. */
internal class LetterboxdText(private val screen: Screen) {
    private fun icon(resource: Int) = ImageSpan(screen.getDrawable(resource)!!.apply {
        val size = screen.dp(10)
        setBounds(0, 0, size, size)
    }, ImageSpan.ALIGN_BASELINE)
    private val star = icon(R.drawable.ic_lbx_star)
    private val heart = icon(R.drawable.ic_lbx_heart)
    @Suppress("DEPRECATION") private val locale = screen.resources.configuration.locale
    private val dateFormat = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)

    private val nextDay = Calendar.getInstance()

    fun initial(name: String) = name.substring(0, name.offsetByCodePoints(0, 1)).uppercase(locale)

    fun pill(friend: Stremboxd.Activity): CharSequence = SpannableStringBuilder().apply {
        val name = friend.name.orEmpty()
        if (name.isNotEmpty()) append(initial(name))
        friend.stars?.let {
            append('\u2002').append("★", star, SPAN_EXCLUSIVE_EXCLUSIVE).append('\u2002')
            val full = it.count { c -> c == '★' }
            if (full > 0) append(full.toString())
            if (it.endsWith('½')) append('½')
        }
        if (friend.liked) append(if (friend.stars == null) '\u2002' else ' ').append("♥", heart, SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    fun facts(activity: Stremboxd.Activity): String {
        val action = activity.action?.let { screen.getString(when (it) {
            Stremboxd.Action.RATED -> R.string.lbx_rated
            Stremboxd.Action.WATCHED -> R.string.card_watched
            Stremboxd.Action.LIKED -> R.string.lbx_liked
            Stremboxd.Action.WATCHLIST -> R.string.lbx_watchlisted
        }) }
        val date = activity.day?.let {
            nextDay.timeInMillis = it
            nextDay.add(Calendar.DATE, 1)
            when {
                DateUtils.isToday(it) -> screen.getString(R.string.lbx_today)
                DateUtils.isToday(nextDay.timeInMillis) -> screen.getString(R.string.lbx_yesterday)
                else -> dateFormat.format(Date(it))
            }
        }
        val detail = action?.let { buildString {
            append(it)
            activity.stars?.let { stars -> append('\u2002').append(stars) }
            if (activity.liked) append(" ♥")
        } }
        return listOfNotNull(activity.name ?: screen.getString(R.string.lbx_you), detail, date).joinToString(HomeStyle.SEP)
    }

    /** Both paragraphs share Home's fixed lines ([HomeStyle.PLOT_LINES]). Clip the quote to two at the current type size. */
    fun review(text: String, plot: String, view: TextView, width: Int): CharSequence {
        val quote = "“$text”"
        val lines = StaticLayout.Builder.obtain(quote, 0, quote.length, view.paint, width)
            .setBreakStrategy(view.breakStrategy).setHyphenationFrequency(view.hyphenationFrequency)
            .setMaxLines(3).build()
        val shown = if (lines.lineCount <= 2) quote else {
            val start = lines.getLineStart(1)
            val room = (width - view.paint.measureText("”")).coerceAtLeast(0f)
            val first = quote.substring(0, start).trimEnd()
            val rest = quote.substring(start, quote.length - 1)
            "$first\n${TextUtils.ellipsize(rest, view.paint, room, TextUtils.TruncateAt.END)}”"
        }
        return SpannableStringBuilder().apply {
            append(shown, ForegroundColorSpan(HomeStyle.WHITE), SPAN_EXCLUSIVE_EXCLUSIVE)
            if (plot.isNotBlank()) append('\n').append(plot)
        }
    }
}
