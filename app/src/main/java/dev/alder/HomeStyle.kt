package dev.alder

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

internal data class FactsTiming(val total: Long, val offset: Long) {
    val partlyWatched get() = offset > 0 && offset < total
}

internal data class FactsDuration(val runtime: String?, val left: String?)

internal inline fun selectFactsDuration(timing: FactsTiming, fallback: String?, cardLeft: String?,
                                        leftLabel: () -> String?): FactsDuration {
    if (timing.partlyWatched) return FactsDuration(null, leftLabel())
    if (cardLeft != null) return FactsDuration(null, null)
    val full = if (timing.total > 0) runtime(timing.total / 60_000) else fallback?.let(::runtime)
    return FactsDuration(full, null)
}

/** One facts line, "R  •  2026  •  Drama  •  2h 52m": certificate, year, genre, length, time left, whichever are given, with
 *  Home's big dot (A-024, D03). Every facts line (Home, title page, Search, Player Info, Sources) joins with it. */
internal fun factsLine(vararg parts: String?): String =
    parts.mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.joinToString(HomeStyle.SEP)

internal fun localizedLeft(label: String, locale: java.util.Locale) =
    if (locale.language == "en") HomeStyle.titleCase(label) else label

/** Plain fields and their grey dividers share one display list. Coordinates are bound outside onDraw. */
internal class FactsPrefix(screen: Screen) : TextView(screen) {
    init {
        textSize = HomeStyle.INFO
        typeface = screen.semiBoldFace
        setTextColor(HomeStyle.WHITE)
        onArt()
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    val fieldPaint = android.text.TextPaint(paint).apply { color = HomeStyle.WHITE; fontFeatureSettings = "tnum" }
    private val dividerPaint = android.text.TextPaint(paint).apply { color = Screen.TEXT_3; typeface = screen.mediumFace }
    val dividerWidth = dividerPaint.measureText(HomeStyle.SEP)
    // Fixed paints for this line's lifetime. Activity recreation replaces the line on configuration changes.
    private val widths = android.util.LruCache<String, Float>(192)
    fun measureField(value: String): Float =
        widths.get(value) ?: fieldPaint.measureText(value).also { widths.put(value, it) }

    fun measureClock(value: String, clock: TextView): Float {
        val key = "\u0000$value" // Clock digits use a different paint.
        return widths.get(key) ?: clock.paint.measureText(value).also { widths.put(key, it) }
    }

    private val clip = android.graphics.Rect()
    private var clipped = false
    fun clipTo(space: Int, width: Int) {
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val shadow = (shadowRadius + shadowDy).toInt() // cut where the words end, not above, below or before them
        clip.set(if (rtl) width - space else -shadow, -shadow, if (rtl) width + shadow else space, layoutParams.height + shadow)
        clipBounds = clip
        clipped = true
    }

    fun clearClip() {
        if (clipped) {
            clipped = false
            clipBounds = null
        }
    }
    private var fields: List<String>? = null
    private var advances = FloatArray(0)
    private var trailing = false

    fun plain(value: String) {
        if (fields != null) { fields = null; contentDescription = null; invalidate() }
        if (!TextUtils.equals(text, value)) text = value
    }

    fun bind(values: List<String>, trailingDivider: Boolean, measure: (String) -> Float) {
        if (fields == values && trailing == trailingDivider) return
        fields = values
        trailing = trailingDivider
        advances = FloatArray(values.size) { measure(values[it]) }
        if (text.isNotEmpty()) text = ""
        val description = values.joinToString(HomeStyle.SEP)
        if (!TextUtils.equals(contentDescription, description)) contentDescription = description
        invalidate()
    }

    /** A plain one-line fallback when even shortened fields exceed the available space. */
    fun fitEnd(values: List<String>, room: Float): List<String> {
        var available = room
        for ((i, field) in values.withIndex()) {
            if (i > 0) available -= dividerWidth
            val size = measureField(field)
            if (size > available) {
                val last = TextUtils.ellipsize(field, fieldPaint, available.coerceAtLeast(0f), TextUtils.TruncateAt.END)
                return values.take(i) + listOfNotNull(last.toString().takeIf { it.isNotEmpty() })
            }
            available -= size
        }
        return values
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val parts = fields ?: return super.onDraw(canvas)
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        var x = if (rtl) width.toFloat() else 0f
        val y = baseline.toFloat()
        for (i in parts.indices) {
            val advance = advances[i]
            canvas.drawText(parts[i], if (rtl) x - advance else x, y, fieldPaint)
            x += if (rtl) -advance else advance
            if (i < parts.lastIndex || trailing) {
                canvas.drawText(HomeStyle.SEP, if (rtl) x - dividerWidth else x, y, dividerPaint)
                x += if (rtl) -dividerWidth else dividerWidth
            }
        }
    }
}

/**
 * ChadFlix fork: the home page's look (MainActivity's top bar, rows, cards and info line), in one file so merging
 * upstream Alder stays easy. Only the home page uses these; Screen.kt's shared tokens are left alone. Sizes are dp,
 * ChadFlix's 1080p pixels halved (220 x 330 px posters are 110 x 165 dp).
 */
internal object HomeStyle {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val PLOT = 0xFFCFCFCF.toInt()
    const val PLACEHOLDER = 0xFF1A1A1A.toInt()
    const val AVATAR = 0xFF2A2A2A.toInt()
    const val OPEN_TAB = 0x33FFFFFF // the open page's pill while the remote is on another item in the top bar
    const val RED = 0xFFE50914.toInt()
    const val TRACK = 0xFF4A4A4A.toInt()

    // Netflix's TV home, measured from the owner's photo at 1080p and halved: 152 x 248 dp posters, the focused one
    // 441 dp wide (16:9), pinned 33 dp from the left with the card before it peeking in.
    const val CARD_W = 152
    const val CARD_H = 248
    const val WIDE_W = 441
    const val INSET = 33
    const val CARD_GAP = 8
    // As ChadFlix on Kodi draws it (measured at 4K): pictures rounded 6.5 dp, and focus a thin soft #F2F2F2 line just
    // outside the card, 8 dp round on its outer edge.
    const val CARD_RADIUS = 6.5f
    const val RING = 1.5f // the focus border's width, outside the card
    const val RING_COLOR = 0xFFF2F2F2.toInt()
    const val NAV_WAIT = 300L // ms resting on a top bar item before it opens (Home's SWITCH_WAIT)
    const val ROWS_TOP = 68 // the first row's title, under the top bar (76 before the title gap grew by 8 dp; the cards stay where they were)
    const val INFO_ABOVE = 14 // between the cards and the info line
    const val INFO_GAP = 18 // between the info line and the next row's title (20 before the title gap grew by 8 dp, then 12; 18 since the story's margin went 8 -> 2 dp, so the rows and the peek stay where they were)
    const val PLOT_LINES = 3 // a fixed-height box: moving along a row never moves the rows
    const val CATALOG_PLOT_LINES = 4 // Movies and Shows (owner, 2026-12-01): the extra line comes out of the next row's peek
    const val ROW_TITLE = 16.5f // sp
    const val TAB_SP = 13f
    const val INFO = 12f // sp, the "Movie • Drama • 2014 • 1h 41m • PG-13" line
    const val ROW_DIM = 0.25f // rows the remote isn't in are dimmed only lightly
    const val SEP = "  •  "

    private val small = setOf("a", "an", "and", "as", "at", "by", "for", "from", "in", "of", "on", "or", "the", "to", "with")

    /** "Continue watching" → "Continue Watching", "Movies for you" → "Movies for You"; words already capitalised stay. */
    fun titleCase(s: String): String = s.split(" ").mapIndexed { i, w ->
        if (i > 0 && w.lowercase() in small) w.lowercase() else w.replaceFirstChar { it.uppercaseChar() }
    }.joinToString(" ")

    private fun px(c: Context, dp: Float) = dp * c.resources.displayMetrics.density

    /** A top bar pill: white for the focused item (black words on it), a faint one for the open page. */
    fun pill(color: Int) = GradientDrawable().apply { setColor(color); cornerRadius = 999f }

    /**
     * ChadFlix: More Episodes' hidden story (Blur Episode Thumbnails) drawn behind [text] with no words in it: soft blank lines
     * on its line spacing, one fewer than its line limit, the last one short. [width] keeps the empty text as wide as a story.
     */
    fun hiddenStory(text: android.widget.TextView, width: Int, color: Int): android.graphics.drawable.Drawable =
        object : android.graphics.drawable.Drawable() {
            private val bar = pill(color)
            override fun getIntrinsicWidth() = width
            override fun draw(canvas: android.graphics.Canvas) {
                val thick = android.util.TypedValue.applyDimension(
                    android.util.TypedValue.COMPLEX_UNIT_SP, 8f, text.resources.displayMetrics).toInt()
                val last = text.maxLines - 2
                val line = text.lineHeight
                for (i in 0..last) {
                    val top = bounds.top + text.paddingTop + i * line + (line - thick) / 2
                    val share = if (i == last) 0.54f else if (i == 0) 1f else 0.91f
                    val left = bounds.left + text.paddingLeft
                    bar.setBounds(left, top, left + ((bounds.width() - text.paddingLeft - text.paddingRight) * share).toInt(), top + thick)
                    bar.draw(canvas)
                }
            }
            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(filter: android.graphics.ColorFilter?) = Unit
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        }

    /**
     * A home card: a rounded placeholder until the picture comes, and the picture rounded on its own, so the card can
     * widen ([MediaCardView.expand]) without a clip of its own.
     */
    fun posterCard(card: FrameLayout, face: View, shade: View? = null, radius: Float = CARD_RADIUS) {
        val c = card.context
        val r = px(c, radius)
        shade?.background = GradientDrawable().apply { setColor(BLACK); cornerRadius = r } // the dimming keeps the corners round
        card.background = GradientDrawable().apply { setColor(PLACEHOLDER); cornerRadius = r }
        card.clipToOutline = false
        face.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, r)
        }
        face.clipToOutline = true
    }

    /**
     * The focus border: a static drawable on a view [ringOut] px bigger than the card all round. Its stroke is drawn inside
     * its bounds, so the line runs from the card's edge (6.5 dp round) outwards (8 dp round).
     */
    fun ring(c: Context, radius: Float = CARD_RADIUS) = View(c).apply {
        background = GradientDrawable().apply {
            val w = ringOut(c)
            cornerRadius = px(c, radius) + w / 2f
            setStroke(w, RING_COLOR)
        }
        visibility = View.INVISIBLE // INVISIBLE, not GONE: showing it then needs no layout pass
    }

    /** The focused card's rating: the source's white mark and the score, no box, with a soft shadow. */
    fun badge(screen: Screen) = LinearLayout(screen).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(android.widget.ImageView(screen))
        addView(screen.text("", 12.5f, bold = true, color = WHITE).apply {
            includeFontPadding = false
            setShadowLayer(px(screen, 2f), 0f, px(screen, 1f), 0x99000000.toInt())
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(screen, 4f).toInt() })
    }

    /** Continue Watching's watched-so-far bar: red on a grey track, along the foot of the card. */
    fun bar(c: Context, progress: Float) = LinearLayout(c).apply {
        val p = progress.coerceIn(0f, 1f)
        setBackgroundColor(TRACK)
        addView(View(c).apply { setBackgroundColor(RED) }, LinearLayout.LayoutParams(0, -1, p))
        addView(View(c), LinearLayout.LayoutParams(0, -1, 1f - p))
    }

    /** The focus border's width in px (at least 1). */
    fun ringOut(c: Context) = Math.round(px(c, RING)).coerceAtLeast(1)

    /** A view's natural height, measured before it's on screen (the TV's font size changes it). */
    fun height(v: View): Int = v.run { measure(0, 0); measuredHeight }

    private val hoursMinutes = Regex("""^(\d+)\s*h\s*(\d+)\s*m""")
    private val minutesOnly = Regex("""^(\d+)\s*m""")
    private val hoursOnly = Regex("""^(\d+)\s*h""")

    /** A title's runtime as the app writes it ("2h 7m", "47m") or an add-on does ("47 min"), in milliseconds; 0 when it has none. */
    fun runtimeMs(text: String?): Long {
        val t = text?.trim() ?: return 0
        val minutes = hoursMinutes.find(t)?.let { it.groupValues[1].toLong() * 60 + it.groupValues[2].toLong() }
            ?: minutesOnly.find(t)?.let { it.groupValues[1].toLong() }
            ?: hoursOnly.find(t)?.let { it.groupValues[1].toLong() * 60 }
            ?: return 0
        return minutes * 60_000
    }

    /** What's left to watch for the title page's "Ends at": the saved duration minus the progress when resuming,
     *  else the [runtime] in ms (a show's: its next episode's, [episodeRuntime]), less any progress; 0 when unknown or the
     *  progress is past it. */
    fun endsLeftMs(runtime: Long, duration: Long, resumeAt: Long): Long {
        val total = if (resumeAt > 0 && duration > resumeAt) duration else runtime
        return when {
            resumeAt <= 0 -> total
            resumeAt < total -> total - resumeAt
            else -> 0 // progress past the runtime, no duration saved: unknown, hidden
        }
    }

    /** "Ends at 10:36 PM" (or "22:36", as the TV keeps time) for a title ending at [at]. */
    fun endsAt(c: Context, at: Long): String = c.getString(R.string.details_ends_at, clockTime(c, at))

    /** The Home facts line's gold "Ends at" into [view], [left] ms from now: "Ends at" in TUNGSTEN at 80%, medium; the time in
     *  TUNGSTEN, semibold, tabular; [lead] (the lobby's " • ") in white before it. False, the words left alone, when [left] is
     *  unknown (0). The title page reuses [clockTime] and [styleEndsTime]. */
    fun showEndsAt(view: TextView, left: Long, medium: android.graphics.Typeface, semiBold: android.graphics.Typeface, lead: String = ""): Boolean {
        view.setTextColor(Screen.TUNGSTEN and 0xCCFFFFFF.toInt())
        view.typeface = medium
        view.fontFeatureSettings = "tnum"
        if (left <= 0) return false
        val time = clockTime(view.context, System.currentTimeMillis() + left)
        val line = lead + view.context.getString(R.string.details_ends_at, time)
        if (view.text.toString() == line) return true // the same minute: nothing to redraw
        view.text = android.text.SpannableString(line).apply {
            if (lead.isNotEmpty()) setSpan(android.text.style.ForegroundColorSpan(WHITE), 0, lead.length, 0)
            styleEndsTime(this, time, semiBold, lead.length)
        }
        return true
    }

    internal fun styleEndsTime(words: android.text.Spannable, time: String, semiBold: android.graphics.Typeface, start: Int = 0) {
        val at = android.text.TextUtils.indexOf(words, time, start)
        words.setSpan(android.text.style.ForegroundColorSpan(Screen.TUNGSTEN), at, at + time.length, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) words.setSpan(android.text.style.TypefaceSpan(semiBold), at, at + time.length, 0)
    }

    internal fun clockTime(c: Context, at: Long): String = android.text.format.DateFormat.format(
        if (android.text.format.DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm a", at).toString()

    /** Add-ons may send plain minutes as well as formatted runtime text. */
    private fun catalogRuntimeMs(value: String?) = value?.trim()?.toIntOrNull()?.takeIf { it > 0 }?.times(60_000L) ?: runtimeMs(value)

    internal fun episodeRuntime(entry: JSONObject?, meta: Meta?): Long {
        val next = nextEpisode(entry, meta?.videos.orEmpty())
        return catalogRuntimeMs(next?.runtime).takeIf { it > 0 } ?: catalogRuntimeMs(showLengthFor(next?.season, meta?.runtime))
    }

    /** ChadFlix: the full length of a show's next episode not started yet, for Continue Watching's corner; 0 when unknown.
     *  The saved duration is the episode before's ([Library.stopped] keeps it), so it never stands in. */
    internal fun nextUpMs(entry: JSONObject?, meta: Meta?): Long =
        if (entry != null && Library.nextEpisodePending(entry)) episodeRuntime(entry, meta) else 0

    /** A show's hero line with no episode named and nothing in progress ends at its age rating: no length or "Ends at". */
    internal fun untimedShowLine(episodeNamed: Boolean, episodic: Boolean, timing: FactsTiming) =
        !episodeNamed && episodic && timing.offset <= 0

    /** Follow saved progress or the next episode in play order, using the pilot only for a new show. */
    internal fun nextEpisode(entry: JSONObject?, videos: List<Video>): Video? {
        val saved = entry?.optJSONObject("state")?.text("video_id")
        val next = if (entry != null && saved != null && (Library.nextEpisodePending(entry) || Library.resumeAt(entry, saved) > 0)) {
            videos.firstOrNull { it.id == saved }
        } else {
            val seen = Library.watched(entry, videos)
            val last = videos.indexOfLast { it.id == saved || it.id in seen }
            when {
                last >= 0 -> videos.asSequence().drop(last + 1).firstOrNull { it.season > 0 && isEpisodeAired(it.released) }
                saved == null && seen.isEmpty() -> videos.firstOrNull { it.season == 1 && it.episode == 1 }
                else -> null
            }
        }
        return next
    }

    /** Total playable duration and the saved offset used for both the label and clock. */
    fun factsTiming(type: String, meta: Meta?, entry: JSONObject?): FactsTiming {
        val offset = entry?.let { Library.resumeAt(it, Library.savedVideoId(it)) } ?: 0L
        val saved = entry?.optJSONObject("state")?.optLong("duration") ?: 0L
        val total = if (offset > 0 && saved > 0) saved
            else if (hasEpisodes(type, meta?.videos)) episodeRuntime(entry, meta) else catalogRuntimeMs(meta?.runtime)
        return FactsTiming(total, offset)
    }


    /** Fit each measured field once. Certification/year (or the activity date) give way first. */
    internal fun fitStaticFacts(facts: List<String>, dropFirst: List<String>, friend: Boolean,
                                available: Float, advance: (String) -> Float): MutableList<String> {
        val parts = facts.filterTo(mutableListOf()) { it.isNotBlank() }
        var used = 0f
        for (part in parts) used += advance(part)
        for (value in dropFirst) {
            if (used <= available) break
            val index = parts.lastIndexOf(value)
            if (index >= 0) used -= advance(parts.removeAt(index))
        }
        if (!friend) while (parts.isNotEmpty() && used > available) used -= advance(parts.removeAt(0))
        return parts
    }

    class ClockMetrics(screen: Screen, words: TextView) {
        private val template = screen.getString(R.string.details_ends_at, "\u0001")
        val timeFirst = template.startsWith('\u0001')
        val wording = template.replace("\u0001", "")
        val wordsWidth = words.paint.measureText(wording)
        private val locale = screen.resources.configuration.locale
        private var formatter: java.text.SimpleDateFormat? = null
        private var cachedPattern: String? = null
        private val date = java.util.Date()

        fun format(pattern: String, end: Long): String {
            val format = formatter?.takeIf { cachedPattern == pattern } ?: java.text.SimpleDateFormat(pattern, locale).also {
                cachedPattern = pattern
                formatter = it
            }
            val zone = java.util.TimeZone.getDefault()
            if (format.timeZone != zone) format.timeZone = zone
            date.time = end
            return format.format(date)
        }
    }

    fun factsClock(metrics: ClockMetrics, prefix: FactsPrefix, words: TextView, clock: TextView, facts: List<String>, dropFirst: List<String>,
                   friend: Boolean, runtime: String?, left: String?, duration: Long, width: Int, pattern: String): (Long) -> Long {
        val paint = prefix.fieldPaint
        val separator = prefix.dividerWidth
        fun measure(s: String) = prefix.measureField(s)
        var minute = Long.MIN_VALUE
        var lastWidth = -1f
        // All supported translations put the time either before or after the words.
        val timeFirst = metrics.timeFirst
        val wording = metrics.wording
        val wordsWidth = metrics.wordsWidth
        val leftWidth = left?.let { measure(it) + separator } ?: 0f
        return { now ->
            val end = now + duration
            if (end / 60_000 != minute) {
                minute = end / 60_000
                val time = metrics.format(pattern, end)
                val timeWidth = prefix.measureClock(time, clock)
                val tailWidth = wordsWidth + timeWidth
                if (tailWidth != lastWidth) {
                    lastWidth = tailWidth
                    fun advance(part: String) = measure(part) + separator
                    val available = width - tailWidth - leftWidth
                    var length = runtime
                    val lengthWidth = length?.let(::advance) ?: 0f
                    val parts = fitStaticFacts(facts, dropFirst, friend, available - lengthWidth, ::advance)
                    var used = 0f
                    for (part in parts) used += advance(part)
                    if (used + lengthWidth > available) length = null
                    if (friend && parts.isNotEmpty() && used > available) {
                        var room = available - parts.size * separator
                        val shortestFirst = parts.indices.sortedBy { measure(parts[it]) }
                        shortestFirst.forEachIndexed { at, index ->
                            val part = parts[index]
                            val first = part.substring(0, part.offsetByCodePoints(0, 1))
                            val share = (room / (parts.size - at)).coerceAtLeast(measure(first + "…"))
                            parts[index] = TextUtils.ellipsize(part, paint, share, TextUtils.TruncateAt.END).toString()
                            room -= measure(parts[index])
                        }
                    }
                    val fitted = if (friend && used > available) prefix.fitEnd(parts, available - separator) else parts
                    val fields = fitted + listOfNotNull(length, left)
                    if (!TextUtils.equals(words.text, wording)) words.text = wording
                    prefix.bind(fields, true, ::measure)
                    var headWidth = 0f
                    for (field in fields) headWidth += advance(field)
                    val start = headWidth.coerceAtMost((width - tailWidth).coerceAtLeast(0f))
                    if (start < headWidth) {
                        prefix.clipTo(start.toInt(), width)
                    } else prefix.clearClip()
                    val direction = if (prefix.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
                    words.translationX = direction * (start + if (timeFirst) timeWidth else 0f)
                    clock.translationX = direction * (start + if (timeFirst) 0f else wordsWidth)
                }
                if (!TextUtils.equals(clock.text, time)) clock.text = time
            }
            end
        }
    }

    /** The IMDb and Letterboxd tags in white and grey instead of Alder's warm tungsten. */
    fun plainRatings(row: LinearLayout) {
        for (i in 0 until row.childCount) (row.getChildAt(i) as? TextView)?.let { t ->
            t.setTextColor(WHITE)
            if (t.background != null) t.background = GradientDrawable().apply {
                cornerRadius = px(t.context, 3f)
                setStroke(px(t.context, 1f).toInt().coerceAtLeast(1), 0x80FFFFFF.toInt())
            }
        }
    }

    // ---------- Soft Wash: the focused title's backdrop as a dim blur behind the rows ----------

    const val WASH_W = 120 // px: the wash's width; the GPU scales it up to the screen
    const val WASH_WAIT = 300L // ms the remote rests on a title before its wash comes

    /**
     * The focused title's backdrop as Home's background: decoded tiny from the copy the widened card already downloaded
     * (1280 px, from the disk cache), frosted, dimmed to about 70%, its colour lifted a little, and shaded to black
     * towards the bottom so the plot and the next row stay readable. About 120 x 68 px; off the main thread.
     */
    val wash = Images.Look("wash", fetchPx = 1000) { src ->
        val f = Images.frost(src, WASH_W).also { if (it !== src) src.recycle() }
        val w = f.width; val h = f.height
        val px = IntArray(w * h).also { f.getPixels(it, 0, w, 0, 0, w, h) }
        for (y in 0 until h) {
            val shade = 0.7f * washShade(y / (h - 1f).coerceAtLeast(1f))
            for (x in 0 until w) px[y * w + x] = washPixel(px[y * w + x], shade)
        }
        val out = if (f.isMutable) f else f.copy(android.graphics.Bitmap.Config.ARGB_8888, true).also { f.recycle() }
        out.setPixels(px, 0, w, 0, 0, w, h)
        out.toGpu()
    }

    // ---------- row order (Customize Home), per profile and page ----------

    // Keep the separate Episodes and Seasons placements intact for older builds. Only an
    // explicit edit creates a combined-page entry, independently for flags and order.
    private fun isListPage(page: String) = page == LISTS_ON_MOVIES || page == LISTS_ON_SHOWS || page == LISTS_ON_MY_LISTS

    private fun placementKey(c: Context, kind: String, page: String, write: Boolean = false): String {
        val original = Settings.profileKey(c, "$kind:$page")
        if (!isListPage(page)) return original
        val combined = "$kind:combined:" + original.removePrefix("$kind:")
        return if (write || prefs(c).contains(combined)) combined else original
    }

    private const val OLD_EPISODES = "liked:episodes"
    private const val SEASONS = "liked:seasons"

    private fun combinedOrder(order: List<String>): List<String> = when {
        OLD_EPISODES !in order -> order
        SEASONS in order -> order.filterNot { it == OLD_EPISODES }
        else -> order.map { if (it == OLD_EPISODES) SEASONS else it }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun rowOrder(c: Context, page: String): List<String> =
        runCatching { org.json.JSONArray(prefs(c).getString(placementKey(c, "rowOrder", page), "[]")).strings() }.getOrDefault(emptyList())
            .let { when (page) {
                "Movies" -> { val on by lazy { rowsOn(c, page) }; withContinue(withCalendar(withA24(allGenresFirst(it)) { t -> isOn(on, t, true) })) }
                "Shows" -> withContinue(allGenresFirst(it))
                LISTS_ON_MOVIES, LISTS_ON_SHOWS, LISTS_ON_MY_LISTS -> combinedOrder(it)
                else -> it } }

    fun saveRowOrder(c: Context, page: String, titles: List<String>) =
        prefs(c).edit().putString(placementKey(c, "rowOrder", page, write = true), org.json.JSONArray(titles).toString()).apply()

    // ---------- genre rows from TMDb (Movies and Shows), and which rows are on, per profile and page ----------

    const val TMDB = "tmdb:" // a genre row's source in its section: "tmdb:<TMDb genre id>:<list>"

    // TMDb's genre ids (stable) with English names; the first 10 (films) and 9 (shows) are on until Customize Home says otherwise.
    private val movieGenres = listOf(28 to "Action", 35 to "Comedy", 18 to "Drama", 53 to "Thriller", 27 to "Horror",
        878 to "Science Fiction", 16 to "Animation", 80 to "Crime", 10749 to "Romance", 99 to "Documentary",
        12 to "Adventure", 10751 to "Family", 14 to "Fantasy", 36 to "History", 10402 to "Music", 9648 to "Mystery",
        10770 to "TV Movie", 10752 to "War", 37 to "Western")
    private val showGenres = listOf(18 to "Drama", 35 to "Comedy", 80 to "Crime", 10759 to "Action & Adventure",
        10765 to "Sci-Fi & Fantasy", 16 to "Animation", 9648 to "Mystery", 99 to "Documentary", 10764 to "Reality",
        10751 to "Family", 10762 to "Kids", 10763 to "News", 10766 to "Soap", 10767 to "Talk", 10768 to "War & Politics",
        37 to "Western")

    fun genres(movie: Boolean) = if (movie) movieGenres else showGenres

    private val pairedGenres = mapOf(
        "action & adventure" to setOf("action", "adventure"),
        "sci-fi & fantasy" to setOf("sci-fi", "fantasy"),
        "war & politics" to setOf("war", "politics"),
    )

    fun rowGenres(movie: Boolean, source: String): Set<String> {
        val key = slotSource(source).removePrefix(TMDB)
        val baseId = if (key == "a") 16 else key.toIntOrNull()
        val filterId = source.substringAfterLast('~', "").toIntOrNull()
        return rowGenreNames(genres(movie).filter { it.first == baseId || it.first == filterId }.map { it.second })
    }

    private fun factsGenreName(name: String) = when (val label = genreLabel(name).lowercase()) {
        "reality-tv" -> "reality"
        "talk-show" -> "talk"
        else -> label
    }

    /** Expand only direct equivalents: Action matches its TV pair, but never its sibling Adventure. */
    fun rowGenreNames(rows: List<String>): Set<String> = buildSet {
        for (row in rows) {
            val name = factsGenreName(row)
            add(name)
            pairedGenres[name]?.let(::addAll)
            for ((pair, halves) in pairedGenres) if (name in halves) add(pair)
        }
    }

    /** The first of a title's [genres] that isn't the [row]'s own. */
    fun visibleGenre(row: Set<String>, genres: List<String>): String? =
        genres.firstOrNull { row.isEmpty() || factsGenreName(it) !in row }

    const val A24_COMPANY = 41077
    const val A24 = "A24"
    private val defaultMovieGenres = movieGenres.take(10).map { it.second }.toSet()
    // Home uses the negative company id as a row key, separate from positive TMDb genre ids and 0 (All).
    private val movieRows = movieGenres.toMutableList().apply { add(defaultMovieGenres.size, -A24_COMPANY to A24) }
    fun genreRows(movie: Boolean) = if (movie) movieRows else showGenres

    /** Include the new row in an older profile's saved order or known rows, after its last default genre that is [on]
     *  (Customize Home saves the Off rows last), without rewriting its preferences. */
    internal fun withA24(saved: List<String>, on: (String) -> Boolean = { true }): List<String> {
        if (saved.isEmpty() || A24 in saved) return saved
        val at = saved.indexOfLast { it in defaultMovieGenres && on(it) }.takeIf { it >= 0 } ?: saved.indexOf(ALL_GENRES)
        return saved.toMutableList().apply { add(at + 1, A24) }
    }

    private fun onByDefault(title: String, movie: Boolean) = title == ALL_GENRES || title == CONTINUE ||
        if (movie) title == CALENDAR || title == A24 || title in defaultMovieGenres else showGenres.take(9).any { it.second == title }

    /** This page's on/off choices by row title; a row never chosen is on only if it's a default genre. */
    fun rowsOn(c: Context, page: String): org.json.JSONObject =
        rowState(prefs(c), placementKey(c, "rowsOn", page)).apply {
            if (isListPage(page) && has(OLD_EPISODES)) {
                put(SEASONS, optBoolean(SEASONS) || optBoolean(OLD_EPISODES))
                remove(OLD_EPISODES)
            }
        }

    private fun rowState(prefs: SharedPreferences, key: String) =
        runCatching { JSONObject(prefs.getString(key, null)!!) }.getOrDefault(JSONObject())

    fun isOn(state: org.json.JSONObject, title: String, movie: Boolean, services: Boolean = false) =
        if (state.has(title)) state.optBoolean(title) else services || onByDefault(title, movie) // every service row starts on

    /** What the page's rows depend on in Customize Home, to tell when coming back that they changed. */
    fun signature(c: Context, page: String) = rowsOn(c, page).toString() + rowOrder(c, page) +
        (if (page in hideTogglePages || page == "Discover") Settings.foreignVotes(c) else 0) +
        (if (page == "Movies" || page == "Shows") genresEach(c, page).toString() else "")

    enum class Navigation { CLASSIC, INDEX, ICONS }

    // Plain .29 clears the showing: prefix on profile deletion. Use a separate segment
    // from the existing per-page genre source settings, with the same profile suffix.
    fun navigation(c: Context, page: String) = when {
        prefs(c).getBoolean(Settings.profileKey(c, "showing:navigation:sideIndex:$page"), false) -> Navigation.INDEX
        prefs(c).getBoolean(Settings.profileKey(c, "showing:navigation:iconsOnly:$page"), false) -> Navigation.ICONS
        else -> Navigation.CLASSIC
    }

    fun setNavigation(c: Context, page: String, style: Navigation) =
        prefs(c).edit().putBoolean(Settings.profileKey(c, "showing:navigation:sideIndex:$page"), style == Navigation.INDEX)
            .putBoolean(Settings.profileKey(c, "showing:navigation:iconsOnly:$page"), style == Navigation.ICONS).apply()

    /** rail-pages round 2: Movies' or Shows' side menu gives every genre row its own icon (Each Genre), or groups them. */
    fun genresEach(c: Context, page: String) = prefs(c).getBoolean(Settings.profileKey(c, "showing:navigation:genresEach:$page"), false)

    fun setGenresEach(c: Context, page: String, each: Boolean) =
        prefs(c).edit().putBoolean(Settings.profileKey(c, "showing:navigation:genresEach:$page"), each).apply()

    /**
     * [items] in this page's saved order ([orderedRows]); platform rows that order has never seen (an order saved before
     * they existed) go after the genres, where the page puts them, not at the end.
     */
    @Suppress("UNUSED_PARAMETER") // movie: kept so callers don't change if a page's own placement rule comes back
    fun <T> ordered(c: Context, page: String, movie: Boolean, items: List<T>, title: (T) -> String): List<T> =
        orderedRows(rowOrder(c, page), items, title)

    const val SERVICES = "Services" // the Services tab's page label: one row per streaming service, all on by default

    /**
     * Platform rows used to be on Movies and Shows (they're on Services now): once per profile, their on/off there is
     * forgotten, so an add-on row with the same name ("Netflix" from a catalog add-on) starts off as add-on rows do.
     */
    fun forgetPlatformsOnMoviesAndShows(c: Context) {
        val done = Settings.profileKey(c, "platformsMoved2")
        if (prefs(c).getBoolean(done, false)) return
        val names = platforms.map { it.name }.toSet()
        for (page in listOf("Movies", "Shows")) {
            val state = rowsOn(c, page)
            names.forEach { state.remove(it) }
            prefs(c).edit().putString(Settings.profileKey(c, "rowsOn:$page"), state.toString()).apply()
            // Their places in the order and in the known rows go too; an add-on row of the same name is listed anew.
            saveRowOrder(c, page, rowOrder(c, page).filterNot { it in names })
            runCatching { org.json.JSONArray(prefs(c).getString(Settings.profileKey(c, "rowsKnown:$page"), null)!!).strings() }.getOrNull()
                ?.let { rememberRows(c, page, it.filterNot { t -> t in names }) }
        }
        prefs(c).edit().putBoolean(done, true).apply()
    }

    private val hideTogglePages = listOf("Movies", "Shows", SERVICES)

    /** Hide through the same preference the viewer uses to restore the row. */
    internal fun hideRow(prefs: SharedPreferences, profileId: String, page: String, title: String) {
        if (page in hideTogglePages) {
            setRowOn(prefs, "rowsOn:$page@$profileId", title, false)
        } else {
            val key = "hiddenRows@$profileId"
            prefs.edit().putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() + title).apply()
        }
    }

    /** Move legacy titles to every matching toggle tab while preserving shared non-toggle rows. */
    internal fun migrateHiddenRows(prefs: SharedPreferences, profileId: String, haveAddons: Boolean,
                                   catalogRows: () -> Pair<Map<String, List<String>>, Set<String>>): Boolean {
        val flag = "hiddenRowsMoved@$profileId"
        if (prefs.getBoolean(flag, false)) return false
        val key = "hiddenRows@$profileId"
        val hidden = prefs.getStringSet(key, emptySet()).orEmpty()
        if (hidden.isNotEmpty() && !haveAddons) return false
        val edit = prefs.edit()
        if (hidden.isNotEmpty()) {
            val (known, untoggled) = catalogRows()
            val remaining = hidden.toMutableSet()
            for (page in hideTogglePages) {
                val matches = hidden.intersect(known[page].orEmpty().toSet())
                if (matches.isEmpty()) continue
                val toggleKey = "rowsOn:$page@$profileId"
                val state = rowState(prefs, toggleKey)
                matches.forEach { state.put(it, false) }
                edit.putString(toggleKey, state.toString())
                remaining.removeAll(matches - untoggled)
            }
            edit.putStringSet(key, remaining)
        }
        edit.putBoolean(flag, true).apply()
        return true
    }

    private fun setRowOn(prefs: SharedPreferences, key: String, title: String, on: Boolean) =
        prefs.edit().putString(key, rowState(prefs, key).put(title, on).toString()).apply()

    fun setRowOn(c: Context, page: String, title: String, on: Boolean) {
        val key = placementKey(c, "rowsOn", page, write = true)
        if (!isListPage(page)) return setRowOn(prefs(c), key, title, on)
        prefs(c).edit().putString(key, rowsOn(c, page).put(title, on).toString()).apply()
    }

    /** A list renamed ([new], its new id) or deleted (null): its row keeps its place and its on or off, or goes, on [page]. */
    fun renameRow(c: Context, page: String, old: String, new: String?) {
        val state = rowsOn(c, page)
        val order = rowOrder(c, page)
        if (!state.has(old) && old !in order) return
        val was = state.opt(old)
        state.remove(old)
        if (new != null && was != null) state.put(new, was)
        prefs(c).edit().putString(placementKey(c, "rowsOn", page, write = true), state.toString())
            .putString(placementKey(c, "rowOrder", page, write = true), org.json.JSONArray(order.mapNotNull { if (it == old) new else it }).toString()).apply()
    }

    /** Every row the page could show, on or off, for Customize Home; kept when the page is built. */
    fun rememberRows(c: Context, page: String, titles: List<String>) =
        prefs(c).edit().putString(Settings.profileKey(c, "rowsKnown:$page"), org.json.JSONArray(titles).toString()).apply()

    fun knownRows(c: Context, page: String, movie: Boolean): List<String> =
        known(c, page, movie).let { if (movie) withCalendar(it) else it }.let { if (page == "Movies" || page == "Shows") withContinue(it) else it }

    private fun known(c: Context, page: String, movie: Boolean): List<String> {
        val known = runCatching { org.json.JSONArray(prefs(c).getString(Settings.profileKey(c, "rowsKnown:$page"), null)!!).strings() }
            .getOrNull() ?: return if (page == SERVICES) platforms.map { it.name } else listOf(ALL_GENRES) + genreRows(movie).map { it.second } + ANIME
        if (page == SERVICES) return known
        // All Genres and the Anime row are listed even before the page has been built with them (first; after the genres).
        val all = (if (ALL_GENRES in known) known else listOf(ALL_GENRES) + known).let { if (movie) withA24(it) else it }
        if (ANIME in all) return all
        val at = all.indexOfLast { t -> genreRows(movie).any { it.second == t } } + 1
        return all.take(at) + ANIME + all.drop(at)
    }

    /** What a genre row ([key] its TMDb genre id) or platform row ("p<n>") shows on [page]; "trending" until the Showing tile picks another. */
    fun showing(c: Context, page: String, key: String, default: String = "trending"): String =
        prefs(c).getString(Settings.profileKey(c, "showing:$page:$key"), default).orEmpty()

    fun genreSource(c: Context, page: String, id: Int) = "$TMDB$id:${showing(c, page, "$id")}"

    // ---------- the All Genres row (Movies and Shows, first): the page's type from every genre, on by default ----------

    const val ALL = "g" // the All Genres row's Showing key
    /** The All Genres row's title as its on/off, order and hidden choices know it, whatever the app's language. */
    const val ALL_GENRES = "All Genres"
    const val CALENDAR = "Coming This Week"
    /** Continue Watching on Movies and Shows: a row like the others (owner 2026-12-19), on and first until moved or turned off. */
    const val CONTINUE = "Continue Watching"
    private fun withContinue(titles: List<String>) = if (titles.isEmpty() || CONTINUE in titles) titles else listOf(CONTINUE) + titles
    // Designs B and C 6: the calendar is the first of Movies' rows.
    private fun withCalendar(titles: List<String>) = if (titles.isEmpty() || CALENDAR in titles) titles
        else listOf(CALENDAR) + titles

    /** A row's name as shown: All Genres and TMDb's genre rows in the app's language (their English names stay the keys). */
    fun rowName(c: Context, title: String): String = if (title == CONTINUE) c.getString(R.string.row_continue)
        else genreWords[title]?.let(c::getString) ?: dev.alder.rowName(title, c.getString(R.string.row_all_genres))
    /** A TMDb genre's name in the app's language, as its row shows it; any other name as it is. */
    fun genreName(c: Context, name: String): String = genreWords[name]?.let(c::getString) ?: name
    private val genreWords = mapOf(CALENDAR to R.string.cal_coming, "Action" to R.string.genre_action, "Comedy" to R.string.genre_comedy, "Drama" to R.string.genre_drama,
        "Thriller" to R.string.genre_thriller, "Horror" to R.string.genre_horror, "Science Fiction" to R.string.genre_science_fiction,
        "Animation" to R.string.genre_animation, "Crime" to R.string.genre_crime, "Romance" to R.string.genre_romance,
        "Documentary" to R.string.genre_documentary, "Adventure" to R.string.genre_adventure, "Family" to R.string.genre_family,
        "Fantasy" to R.string.genre_fantasy, "History" to R.string.genre_history, "Music" to R.string.genre_music,
        "Mystery" to R.string.genre_mystery, "TV Movie" to R.string.genre_tv_movie, "War" to R.string.genre_war,
        "Western" to R.string.genre_western, "Action & Adventure" to R.string.genre_action_adventure,
        "Sci-Fi & Fantasy" to R.string.genre_scifi_fantasy, "Reality" to R.string.genre_reality, "Kids" to R.string.genre_kids,
        "News" to R.string.genre_news, "Soap" to R.string.genre_soap, "Talk" to R.string.genre_talk,
        "War & Politics" to R.string.genre_war_politics)

    fun allGenresSource(c: Context, page: String) = allSource(showing(c, page, ALL))

    /** The All Genres row's source for [list]: "tmdb:g:<list>". */
    fun allSource(list: String) = "$TMDB$ALL:$list"

    // ---------- platform rows: what streams on a service (TMDb watch providers, US), off until Customize Home ----------

    /**
     * A streaming service: its TMDb watch provider ids (what streams there), TV network ids and film company ids (what it
     * made: "Exclusives Only"). Checked against TMDb on 2026-11-22 through the app's key. No company makes a reliable
     * film filter for Disney+, Hulu, Paramount+ or Peacock (TMDb has no such company, or only a foreign one), so their
     * film rows show all it streams; every other service row keeps to its own (owner A-010: no switch).
     */
    /** [brand]: how TMDb's names for the service (and its channels elsewhere) begin, letters and digits only ([onlyOn]);
     *  [siblings]: services of the same owner whose shows it shares (Hulu's are on Disney+ too), not counted as elsewhere. */
    class Platform(val name: String, val providers: String, val networks: String, val companies: String?,
                   val brand: String = name.lowercase().filter(Char::isLetterOrDigit), val siblings: List<String> = emptyList())

    val platforms = listOf(
        Platform("Netflix", "8", "213", "178464|145174|171251"), // Netflix, Netflix International Pictures, Netflix Animation Studios
        Platform("Apple TV+", "350", "2552", "194232"), // Apple Studios (TMDb's "Apple Original Films")
        Platform("Disney+", "337", "2739", null, siblings = listOf("hulu")),
        Platform("Prime Video", "9", "1024", "210099|20580", "amazonprime"), // Amazon MGM Studios, Amazon Studios
        Platform("Max", "1899", "3186|49", "7429|158691|138252", "hbomax"), // HBO Max and HBO networks; HBO Films, HBO Max, Warner Max
        Platform("Hulu", "15", "453", null, siblings = listOf("disney")),
        Platform("Paramount+", "2303|2616", "4330", null), // Premium and Essential
        Platform("Peacock", "386|387", "3353", null), // Premium and Premium Plus
    )

    fun platformSource(c: Context, page: String, i: Int, movie: Boolean) = "${TMDB}p$i:${choiceOf(c, page, "p$i", movie)}"

    /**
     * What a row shows, as its source spells it: the list, then "!" for Exclusives Only and "~<genre id>" for a service
     * row's genre ("trending!~35"). [restoreChoice] puts a remembered one back.
     */
    fun choiceOf(c: Context, page: String, key: String, movie: Boolean): String {
        val list = showing(c, page, key)
        if (key == "a") return list + animeGenre(c, page).let { if (it > 0) "~$it" else "" }
        if (!key.startsWith("p")) return list
        val i = key.drop(1).toInt()
        val genre = serviceGenre(c, page, i)
        return list + (if (canExclusive(i, movie)) "!" else "") + (if (genre > 0) "~$genre" else "")
    }

    /**
     * Whether a TMDb row's [source] ("tmdb:<key>:<choice>") is a Showing the owner picked, not the row's default (Trending,
     * All, Exclusives Only on for a service's shows): a row of these with nothing found keeps its Showing tile to re-point it.
     */
    fun ownerPicked(source: String, movie: Boolean): Boolean {
        val key = source.removePrefix(TMDB).substringBefore(':')
        val i = key.removePrefix("p").toIntOrNull()?.takeIf { key.startsWith("p") }
        return source.removePrefix(TMDB).substringAfter(':') != "trending" + if (i != null && canExclusive(i, movie)) "!" else ""
    }

    fun restoreChoice(c: Context, page: String, key: String, choice: String) {
        val head = choice.substringBefore('~')
        setShowing(c, page, key, head.removeSuffix("!"))
        if (key == "a") return setAnimeGenre(c, page, choice.substringAfter('~', "0").toIntOrNull() ?: 0)
        if (!key.startsWith("p")) return
        val i = key.drop(1).toInt()
        setServiceGenre(c, page, i, choice.substringAfter('~', "0").toIntOrNull() ?: 0)
    }

    /** A service row's genre (a TMDb TV genre id; 0 is All), ANDed into its one discover query. */
    fun serviceGenre(c: Context, page: String, i: Int) = prefs(c).getInt(Settings.profileKey(c, "sgenre:$page:p$i"), 0)

    fun setServiceGenre(c: Context, page: String, i: Int, genre: Int) =
        prefs(c).edit().putInt(Settings.profileKey(c, "sgenre:$page:p$i"), genre).apply()

    /** Whether platform row [i] keeps to the service's own titles on this tab: always where it can (films need a company
     *  to filter by). Owner A-010: no switch; an Off saved by an older build is ignored. */
    fun canExclusive(i: Int, movie: Boolean) = !movie || platforms[i].companies != null

    /** A row's Showing key: its TMDb genre id, "p<n>" for a platform row, [ALL] for All Genres; null for any other row. */
    fun rowKey(movie: Boolean, title: String, page: String): String? =
        if (page == SERVICES) platforms.indexOfFirst { it.name == title }.takeIf { it >= 0 }?.let { "p$it" } // only there: an
        else genreRows(movie).firstOrNull { it.second == title }?.first?.toString() ?: "a".takeIf { title == ANIME } // add-on "Netflix" row is its own
            ?: ALL.takeIf { title == ALL_GENRES }

    // ---------- the Anime row (Movies and Shows): TMDb Animation in Japanese, a genre and a sort in one query ----------

    const val ANIME = "Anime"

    /** The genres an Anime row can narrow to (ANDed with Animation), by tab. */
    fun animeGenres(movie: Boolean): List<Pair<Int, String>> = if (movie) listOf(28 to "Action", 12 to "Adventure",
        35 to "Comedy", 18 to "Drama", 14 to "Fantasy", 878 to "Science Fiction", 10749 to "Romance", 27 to "Horror",
        9648 to "Mystery", 10751 to "Family")
    else listOf(10759 to "Action & Adventure", 35 to "Comedy", 18 to "Drama", 10765 to "Sci-Fi & Fantasy",
        9648 to "Mystery", 80 to "Crime", 10751 to "Family", 10762 to "Kids")

    /** The Anime row's genre on [page] (0 is All). */
    fun animeGenre(c: Context, page: String) = prefs(c).getInt(Settings.profileKey(c, "agenre:$page"), 0)

    fun setAnimeGenre(c: Context, page: String, genre: Int) =
        prefs(c).edit().putInt(Settings.profileKey(c, "agenre:$page"), genre).apply()

    fun animeSource(c: Context, page: String, movie: Boolean) = "${TMDB}a:${choiceOf(c, page, "a", movie)}"

    /** The lists a row can show, the default first: genre rows [lists]; platform rows Trending, New Releases, Top Rated (and Most Watched for films). */
    fun listsFor(movie: Boolean, key: String): List<Pair<String, Int>> = if (key == "a") listOfNotNull( // the Anime row
            "trending" to R.string.showing_trending, "new" to if (movie) R.string.showing_new_releases else R.string.showing_new_series,
            "top_rated" to R.string.showing_top_rated, "most_watched" to R.string.showing_most_watched,
            ("airing" to R.string.showing_airing).takeIf { !movie }, ("complete" to R.string.showing_complete).takeIf { !movie },
            ("blockbusters" to R.string.showing_blockbusters).takeIf { movie })
        else if (!key.startsWith("p")) lists(movie)
        else listOfNotNull("trending" to R.string.showing_trending,
            "new" to if (movie) R.string.showing_new_releases else R.string.showing_new_series,
            "top_rated" to R.string.showing_top_rated, ("most_watched" to R.string.showing_most_watched).takeIf { movie })

    /** A genre row's place on the page, whatever list it shows: "tmdb:<id>". */
    fun slotSource(source: String) = source.substringBeforeLast(':')

    /** Genre rows fetch on two threads of their own, so title pages and sources never wait behind them. */
    val rowPool: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newFixedThreadPool(2)

    fun setShowing(c: Context, page: String, key: String, list: String) =
        prefs(c).edit().putString(Settings.profileKey(c, "showing:$page:$key"), list).apply()

    /** The lists a genre row can show, the default first: key to its name. */
    fun lists(movie: Boolean): List<Pair<String, Int>> = if (movie) listOf("trending" to R.string.showing_trending,
        "new" to R.string.showing_new_releases, "blockbusters" to R.string.showing_blockbusters,
        "most_watched" to R.string.showing_most_watched, "top_rated" to R.string.showing_top_rated)
    else listOf("trending" to R.string.showing_trending, "new" to R.string.showing_new_series,
        "most_watched" to R.string.showing_most_watched, "top_rated" to R.string.showing_top_rated,
        "complete" to R.string.showing_complete)

    private const val TILE = "chadflix:showing:"
    const val FEW_TITLES = 3 // A-510: a list this short has no Showing card or Sort pill, as no order or filter changes it
    const val LIST_RED = 0xFFFF3B47.toInt() // #EF4B55 at full saturation
    const val LABEL_GREY = 0xFF9A9A9A.toInt()

    /** What genre or platform row [title] shows on [page] ("Trending", "Trending · Exclusives"), or null for any other row. */
    fun rowList(c: Context, page: String, movie: Boolean, title: String): String? {
        val key = rowKey(movie, title, page) ?: return null
        val lists = listsFor(movie, key)
        val list = c.getString((lists.firstOrNull { it.first == showing(c, page, key) } ?: lists[0]).second)
        if (key == "a") return listOfNotNull(animeGenres(movie).firstOrNull { it.first == animeGenre(c, page) }?.second, list).joinToString(" · ")
        if (!key.startsWith("p")) return list
        // A service row: its genre first ("Comedy · Trending"), and "· All" when it isn't kept to the service's own shows.
        val i = key.drop(1).toInt()
        val genre = genres(movie).firstOrNull { it.first == serviceGenre(c, page, i) }?.second
        val all = !canExclusive(i, movie)
        return listOfNotNull(genre, list, c.getString(R.string.filter_all).takeIf { all }).joinToString(" · ")
    }

    /** "Friends Activity · Rated, Liked": the name, then the filters in [color] (none: as the name). */
    fun rowTitle(genre: String, list: String, color: Int?): CharSequence = android.text.SpannableString("$genre · $list").apply {
        if (color != null) setSpan(android.text.style.ForegroundColorSpan(color), genre.length, length, 0)
    }

    /** A heading's small detail, as My Lists draws it ("Watchlists  ·  2 Lists", design rule 4): smaller, after the small dot, in [color]. */
    fun detailTitle(name: String, detail: String, color: Int): CharSequence = android.text.SpannableString("$name${Screen.DOT}$detail").apply {
        setSpan(android.text.style.ForegroundColorSpan(color), name.length, length, 0)
        setSpan(android.text.style.RelativeSizeSpan(30f / 38), name.length, length, 0)
    }

    /**
     * The Showing tile as ChadFlix draws it: "SHOWING" in small grey capitals over the list's name, a third of the way
     * down, and a small red list mark near the foot. Under the card's shade and border, so it dims and focuses like a poster.
     */
    /**
     * Returns how to show the tile's state: 2 focused (grey label, white list, red mark), 1 its row in use and 0 another
     * row (both grey, no mark). A new tile starts as 0.
     */
    fun dressTile(screen: Screen, card: MediaCardView, label: String, list: String, activityTile: Boolean = false,
                  sub: String? = null, topPx: Int? = null, mark: Boolean = true): (Int) -> Unit { // My Lists: words from [topPx], no mark
        val pad = px(screen, 12f).toInt()
        card.contentDescription = listOfNotNull(label, list, sub).joinToString(" ").trim()
        // All Activity's tile (design 1B) is a way in, not a setting: its title and a chevron, then the grey count under it.
        val caption = if (activityTile) screen.text(label, Screen.SMALL, color = LABEL_GREY).apply { if (label.isEmpty()) visibility = View.GONE }
            else screen.text(label.uppercase(), Screen.LABEL_SP, bold = true, color = LABEL_GREY).apply { letterSpacing = Screen.LABEL_TRACK }
        val chevron = if (!activityTile) null else screen.getDrawable(R.drawable.ic_chevron_end)?.mutate()?.apply {
            px(screen, 12f).toInt().let { setBounds(0, 0, it, it) }
            setTint(PLOT)
        }
        val words = LinearLayout(screen).apply {
            orientation = LinearLayout.VERTICAL
            if (!activityTile) addView(caption)
            // A new tile starts as state 0 (see the return below), so its words start in state 0's colour.
            addView(screen.text(list, 15f, bold = true, color = if (activityTile) PLOT else LABEL_GREY).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                if (chevron != null) {
                    setCompoundDrawablesRelative(null, null, chevron, null)
                    compoundDrawablePadding = px(screen, 5f).toInt()
                }
            },
                LinearLayout.LayoutParams(-2, -2).apply { if (!activityTile) topMargin = px(screen, 2f).toInt() })
            // All Activity's tile (design B): the friends picked, in tungsten, under the actions.
            if (sub != null) addView(screen.text(sub, Screen.SMALL, bold = true, color = Screen.TUNGSTEN).apply {
                setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(screen, 2f).toInt() })
            if (activityTile) addView(caption, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(screen, 4f).toInt() })
        }
        val name = words.getChildAt(if (activityTile) 0 else 1) as TextView
        card.addView(words, 0, FrameLayout.LayoutParams(-1, -2, if (activityTile) Gravity.CENTER_VERTICAL else Gravity.TOP).apply {
            leftMargin = pad; rightMargin = pad; if (!activityTile) topMargin = topPx ?: (card.heightPx * 32 / 100)
        })
        val size = px(screen, 10f).toInt()
        val filterMark = object : View(screen) {
            private val paint = android.graphics.Paint().apply { color = LIST_RED }
            override fun onDraw(canvas: android.graphics.Canvas) { // three short lines
                val h = height / 7f
                for (i in 0 until 3) canvas.drawRect(0f, (1 + 2 * i) * h, width.toFloat(), (2 + 2 * i) * h, paint)
            }
        }.apply { visibility = View.INVISIBLE }
        if (mark) card.addView(filterMark, 1, FrameLayout.LayoutParams(size, size, Gravity.TOP).apply { leftMargin = pad; topMargin = card.heightPx * 80 / 100 - size / 2 })
        // ChadFlix: the filter in use always shows, from any row and on every page, not only on the row in use.
        return { state ->
            name.setTextColor(if (state == 2) WHITE else if (activityTile) PLOT else LABEL_GREY)
            chevron?.setTint(name.currentTextColor)
            filterMark.visibility = if (state == 2 && !activityTile && mark) View.VISIBLE else View.INVISIBLE
        }
    }

    /** A genre row's first card, the Showing tile: it opens the list picker instead of a title. */
    fun isTile(id: String) = id.startsWith(TILE)
    fun tileId(key: String) = TILE + key

    /** A Movies or Shows genre row's last card, More (a tile too): OK opens Search on the row's [moreRow] ([ExploreQuery.forRow]). */
    private const val MORE = TILE + "more:"
    fun isMore(id: String) = id.startsWith(MORE)
    fun moreRow(id: String) = id.removePrefix(MORE)

    /**
     * A genre row's titles, after its Showing tile (a card with no picture: "Showing" over the list's
     * name), and whether it's worth keeping (most titles found their IMDb id). Blocks: run it off the main thread.
     */
    fun genreTitles(continuing: Set<String>, movie: Boolean, source: String, epochDay: Long, foreignVotes: Int): Pair<List<Meta>, Boolean> {
        val parts = source.removePrefix(TMDB).split(":")
        // No name: the card's own title would draw over the tile's words ([dressTile]).
        fun card(id: String) = Meta(org.json.JSONObject().put("id", id).put("type", if (movie) "movie" else "series").put("name", ""))
        val tile = card(tileId(parts[0]))
        val today = rowDate(epochDay)
        val since = rowDate(epochDay, months = if (movie) -6 else -12)
        val list = parts.getOrElse(1) { "trending" }
        val params = if (parts[0].startsWith("p")) platforms[parts[0].drop(1).toInt()].let { p -> // a platform row
            val head = list.substringBefore('~')
            platformParams(movie, p.providers, p.networks, p.companies, head.removeSuffix("!"), head.endsWith("!"), Tmdb.region,
                today, list.substringAfter('~', "").toIntOrNull())
        } else if (parts[0] == "a") { // the Anime row
            animeParams(movie, list.substringBefore('~'), list.substringAfter('~', "").toIntOrNull() ?: 0,
                today, since, rowDate(epochDay - 30))
        } else if (parts[0] == ALL) allParams(movie, list, today, since) // All Genres
        else genreParams(movie, parts[0].toInt(), list, today, since)
        // Exclusives Only: TMDb's network/company filter matches any network a show was ever on (Netflix for The Loud
        // House, Good Mythical Morning, Sesame Street), so each title must also stream on this service alone here.
        val only = parts[0].takeIf { it.startsWith("p") && list.substringBefore('~').endsWith("!") }?.let { platforms[it.drop(1).toInt()] }
        val rotation = rowPage(movie, source, epochDay)
        val recent = rotation != null && list.substringBefore('~') == "new"
        val dateFloor = if (movie) "primary_release_date.gte" else "first_air_date.gte"
        val query = if (recent) params + (dateFloor to rowDate(epochDay - 60)) else params
        val (titles, complete) = Tmdb.discoverRow(movie, query, genres(movie).toMap(), foreignVoteFloor(query, foreignVotes),
            only?.let { p -> { flatrate: List<Pair<Int, String>> -> onlyOn(flatrate, p) } }, rotation, if (recent) dateFloor else null, source, continuing)
        // ChadFlix: a populated genre row ends with More. Services rows omit that tile.
        val more = if (titles.isEmpty() || parts[0].startsWith("p")) emptyList() else listOf(card(MORE + source.removePrefix(TMDB)))
        return listOf(tile) + titles + more to complete
    }
}

/** Today in days since 1970, local time: genre rows turn their page, and drop their session answers, at local midnight. */
internal fun localEpochDay(now: Long = System.currentTimeMillis()) = (now + java.util.TimeZone.getDefault().getOffset(now)).floorDiv(86_400_000L)

/** TMDb calendar date from the same local-day key used to store the Home answer. */
internal fun rowDate(day: Long, months: Int = 0): String {
    val utc = java.util.TimeZone.getTimeZone("UTC")
    val calendar = java.util.Calendar.getInstance(utc).apply {
        timeInMillis = day * 86_400_000L
        add(java.util.Calendar.MONTH, months)
    }
    return java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = utc }.format(calendar.time)
}

/** Whether a row [source] turns its page daily: a TMDb genre, All Genres or Anime row, never a Services platform row. */
internal fun turnsDaily(source: String?) = source != null && source.startsWith(HomeStyle.TMDB) && !source.removePrefix(HomeStyle.TMDB).startsWith("p")

/** Plan the daily page pair with a row offset. Sparse lists rotate within the pages TMDb reports. */
internal fun rowPage(movie: Boolean, source: String, epochDay: Long): DailyRow? {
    if (!turnsDaily(source)) return null
    val parts = source.removePrefix(HomeStyle.TMDB).split(":")
    val rows = HomeStyle.genreRows(movie)
    val place = when (parts[0]) {
        HomeStyle.ALL -> 0
        "a" -> rows.size + 1
        else -> 1 + rows.indexOfFirst { "${it.first}" == parts[0] }
    }
    return DailyRow(epochDay, place)
}

internal data class RowPage<T>(val items: List<T>, val total: Int)
internal data class RowPick<T>(val items: List<T>, val total: Int, val complete: Boolean)

/** Pick up to 24 ranked candidates, allowing four missing IMDb IDs before a row loses cards. */
internal data class DailyRow(val day: Long, val place: Int) {
    private val phase = day + place
    fun first(pages: Int) = 1 + (phase * (if (pages >= 4) 2 else 1)).mod(pages.toLong()).toInt()
    private fun pages(total: Int) = ((total.coerceIn(1, 100) + 19) / 20)

    fun <T> sample(items: List<T>, limit: Int): List<T> {
        if (items.size <= limit) return items
        // Reshuffle larger pools each five-day lap. Small pools keep their sliding window.
        val lap = if (items.size > 24) phase.floorDiv(5L) else 0L
        val order = items.indices.shuffled(kotlin.random.Random(place.toLong() + lap))
        val start = (phase * limit).mod(items.size.toLong()).toInt()
        return (0 until limit).map { order[(start + it) % order.size] }.sorted().map(items::get)
    }

    fun <T, K> select(knownTotal: Int?, recent: Boolean, fetch: (Int, Boolean) -> RowPage<T>, id: (T) -> K,
                      keep: (T) -> Boolean = { true }): RowPick<T> {
        val first = first(pages(knownTotal ?: 100))
        val firstAnswer = runCatching { fetch(first, false) }
        val a = firstAnswer.getOrNull()
        val total = a?.total ?: knownTotal ?: 100
        val pages = pages(total)
        val widen = recent && (a == null || total < 20)
        val next = when {
            widen || a == null -> 1
            first > pages -> first((total / 20).coerceIn(1, 5))
            a.items.size < 20 && first != 1 -> 1
            else -> first % pages + 1
        }
        val needsSecond = widen || a == null || next != first
        val secondAnswer = if (needsSecond) runCatching { fetch(next, widen) } else null
        val b = secondAnswer?.getOrNull()
        val left = a?.items.orEmpty().filter(keep)
        val right = b?.items.orEmpty().filter(keep)
        val ranked = when {
            widen && right.isNotEmpty() -> right
            first <= next -> left + right
            else -> right + left
        }.distinctBy(id)
        if (ranked.isEmpty()) {
            firstAnswer.getOrThrow()
            secondAnswer?.getOrThrow()
        }
        return RowPick(sample(ranked, 24), a?.total ?: b?.total ?: total, a != null && (!needsSecond || b != null))
    }
}

internal const val ALL_SHOWS_EXCLUDED_GENRES = "10763|10766|10767"

/**
 * TMDb discover filters for the All Genres row: a genre row's [list] with no genre; shows leave out News, Soap and Talk.
 * Trending, New Releases and Most Watched need 100 votes (New Releases' 20 let in titles few have seen); checked against
 * TMDb on 2026-11-23, Trending's first page is the same and New Releases loses the little-known ones.
 */
internal fun allParams(movie: Boolean, list: String, today: String, since: String): Map<String, String> {
    val p = genreParams(movie, 0, list, today, since).toMutableMap()
    if (!movie) p["without_genres"] = ALL_SHOWS_EXCLUDED_GENRES
    if (list in listOf("trending", "new", "most_watched")) p["vote_count.gte"] = "100"
    return p
}

/** A Movies or Shows row order, with All Genres first (after Continue Watching) when it was saved before the row existed. */
internal fun allGenresFirst(saved: List<String>) = if (saved.isNotEmpty() && HomeStyle.ALL_GENRES !in saved) listOf(HomeStyle.ALL_GENRES) + saved else saved

/** A row's title on screen: [ALL_GENRES][HomeStyle.ALL_GENRES] as [allGenres] (the app's language), any other as it is. */
internal fun rowName(title: String, allGenres: String) = if (title == HomeStyle.ALL_GENRES) allGenres else title

/** [items] in the [saved] order of their titles; rows it doesn't name (a new add-on's) follow in their own order. */
internal fun <T> orderedRows(saved: List<String>, items: List<T>, title: (T) -> String): List<T> =
    if (saved.isEmpty()) items else items.sortedBy { saved.indexOf(title(it)).let { i -> if (i < 0) Int.MAX_VALUE else i } }

/**
 * TMDb discover filters for a genre row's list: Trending (popular and recent), New Releases / New Series, Blockbusters,
 * Most Watched, Top Rated, Complete Series. [today] and [since] are yyyy-MM-dd.
 */
internal fun genreParams(movie: Boolean, genre: Int, list: String, today: String, since: String): Map<String, String> {
    val date = if (movie) "primary_release_date" else "first_air_date"
    val p = linkedMapOf<String, String>()
    if (movie && genre == -HomeStyle.A24_COMPANY) p["with_companies"] = HomeStyle.A24_COMPANY.toString()
    else if (genre > 0) p["with_genres"] = "$genre" // 0: every genre (the All Genres row)
    when (list) {
        "new" -> { p["sort_by"] = "$date.desc"; p["$date.lte"] = today; p["vote_count.gte"] = "20" }
        "blockbusters" -> p["sort_by"] = "revenue.desc"
        "most_watched" -> p["sort_by"] = "vote_count.desc"
        "top_rated" -> { p["sort_by"] = "vote_average.desc"; p["vote_count.gte"] = if (movie) "500" else "200" }
        "complete" -> { p["sort_by"] = "popularity.desc"; p["with_status"] = "3" }
        else -> { // trending: popular among the last months' releases (films) or what aired lately (shows)
            val aired = if (movie) date else "air_date"
            p["sort_by"] = "popularity.desc"
            // A24: one studio's last months are a handful of films, so its row takes every year's (released ones).
            if ("with_companies" !in p) p["$aired.gte"] = since
            p["$aired.lte"] = today
        }
    }
    return p
}

/** Pay-TV bundles that carry a network's channel live (HBO, NBC, FX): not another streaming home for its shows. */
private val payTv = listOf("fubotv", "youtubetv", "philo", "spectrum", "sling", "directv", "xfinity", "frndly", "vidgo", "cox", "optimum", "verizon")

/** Whether a title's subscription services in the region ([flatrate]: TMDb id and name) are all [p] (its plans, its
 *  channels on other stores as "Paramount+ Amazon Channel", its [HomeStyle.Platform.siblings]) or pay-TV bundles; none
 *  listed counts as yes, the discover query said so. Checked against TMDb (US, 2026-11-22): 13 to 19 of a page's 20 stay. */
internal fun onlyOn(flatrate: List<Pair<Int, String>>, p: HomeStyle.Platform): Boolean {
    val ids = p.providers.split('|').toSet()
    val ok = listOf(p.brand) + p.siblings + payTv
    return flatrate.all { (id, name) -> "$id" in ids || name.lowercase().filter(Char::isLetterOrDigit).let { n -> ok.any(n::startsWith) } }
}

/** ChadFlix's wash: full strength in the top 40%, then shading down to 15% at the bottom. */
internal fun washShade(y: Float): Float = if (y <= 0.4f) 1f else 1f - 0.85f * ((y - 0.4f) / 0.6f)

/** One wash pixel: its colour lifted 20% away from its grey, then scaled by [shade]. */
internal fun washPixel(p: Int, shade: Float): Int {
    val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
    val l = 0.299f * r + 0.587f * g + 0.114f * b
    fun c(v: Int) = ((l + (v - l) * 1.2f) * shade).toInt().coerceIn(0, 255)
    return (255 shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
}

/**
 * TMDb discover filters for a platform row: what streams on the service by subscription in [region], sorted by [list]
 * (Trending = most popular, New Releases, Top Rated, Most Watched); [exclusive] keeps what it made itself: shows by its
 * networks, films by its companies.
 */
internal fun platformParams(movie: Boolean, providers: String, networks: String, companies: String?, list: String,
                            exclusive: Boolean, region: String, today: String, genre: Int? = null): Map<String, String> {
    val date = if (movie) "primary_release_date" else "first_air_date"
    val p = linkedMapOf("with_watch_providers" to providers, "watch_region" to region, "with_watch_monetization_types" to "flatrate")
    if (genre != null && genre > 0) p["with_genres"] = "$genre" // a service row's genre, in the same query
    if (exclusive) { if (!movie) p["with_networks"] = networks else if (companies != null) p["with_companies"] = companies }
    when (list) {
        "new" -> { p["sort_by"] = "$date.desc"; p["$date.lte"] = today; p["vote_count.gte"] = "20" }
        "top_rated" -> { p["sort_by"] = "vote_average.desc"; p["vote_count.gte"] = if (movie) "500" else "200" }
        "most_watched" -> p["sort_by"] = "vote_count.desc"
        else -> p["sort_by"] = "popularity.desc"
    }
    return p
}

/**
 * TMDb discover filters for the Anime row: Animation (16, ANDed with [genre] when it isn't 0) in Japanese, sorted like a
 * genre row's [list]; "airing" (shows) is what aired in the last month ([monthAgo]), most popular first. Checked against
 * TMDb on 2026-11-22: Animation + Japanese gives the anime lists (Pokémon, One Piece, Frieren; Spirited Away, Your
 * Name.), as the "anime" keyword does, so one query is enough.
 */
internal fun animeParams(movie: Boolean, list: String, genre: Int, today: String, since: String, monthAgo: String): Map<String, String> {
    val p = genreParams(movie, 16, if (list == "airing") "trending" else list, today, since).toMutableMap()
    p["with_genres"] = if (genre > 0) "16,$genre" else "16"
    p["with_original_language"] = "ja"
    if (list == "airing") { p.remove("air_date.gte"); p["air_date.gte"] = monthAgo; p["air_date.lte"] = today; p["sort_by"] = "popularity.desc" }
    return p
}

/** An "Ends at" kept current: [show] now, then again each time the end time's minute turns ([left] ms from now), one post at a
 *  time on [view]. [stop] when the page goes off screen. */
internal class EndsTick(private val view: () -> View, private val left: () -> Long,
                        private val clock: () -> Long = System::currentTimeMillis, private val show: () -> Unit) : Runnable {
    override fun run() {
        val v = view()
        v.removeCallbacks(this)
        show()
        v.postDelayed(this, 60_000 - (clock() + left()) % 60_000)
    }

    fun stop() = view().removeCallbacks(this)
}
