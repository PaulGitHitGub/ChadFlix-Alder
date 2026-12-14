package dev.alder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.animation.LinearInterpolator
import dev.alder.Screen.Companion.TEXT
import dev.alder.Screen.Companion.TUNGSTEN

/** IMDb supplies the tier or MIME type in the description. Add-ons with no description use title hints like films. */
internal fun trailerResolution(youtubeTier: Int?, stream: Stream?, auto: String): String = when {
    youtubeTier != null -> heightLabel(youtubeTier)
    stream == null -> null
    stream.description.equals("auto", true) || stream.description.endsWith("mpegurl", true) -> auto
    stream.description.isBlank() -> heightLabel(stream.height)
    // IMDb's lowest MP4 can say 240p or SD even on the 480-wide tier.
    (stream.description == "240p" || stream.description.equals("SD", true)) &&
        stream.url.substringBefore('?').endsWith("_270p.mp4", true) -> heightLabel(270)
    else -> stream.description.removeSuffix("p").toIntOrNull()?.let(::heightLabel)
}.orEmpty()

/**
 * ChadFlix: the player's wait, carried by the type ("the title itself"). Before the picture: the title at the bottom
 * left, a slow tungsten glint reading across it, a hairline under it that fills as the buffer gets ready, and the
 * status line ("That source failed. Trying the next one. · timed out"), or while a source starts its facts ("4K · 58 GB"
 * and the Sources page's format cards). Mid-playback: LOADING with the same glint, the
 * percent toward playing again, the hairline measuring it, and where you are. No percent while it can't be measured.
 * One ValueAnimator only invalidates; every value comes from the time since [show]. Nothing is allocated in onDraw.
 * With animations off it is drawn still.
 */
internal class LoadingType(
    context: Context,
    bold: Typeface,
    medium: Typeface,
    semiBold: Typeface,
    private val readiness: Readiness,
) : View(context) {
    /** How far the buffer is toward playing, 0 to 0.99, or below 0 while it can't be measured. Read on every frame.
     *  A primitive Float, not () -> Float, which boxes on every call. DrainButton reads its timer through it too. */
    fun interface Readiness { fun ready(): Float }

    private val d = resources.displayMetrics.density
    @Suppress("DEPRECATION") private val sp = resources.displayMetrics.scaledDensity // as DrainButton: text follows the font scale
    private fun dp(v: Float) = v * d

    private val label = context.getString(R.string.player_loading).uppercase()
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = bold; textSize = 38f * sp }
    private val titleGlint = TextPaint(titlePaint).apply { shader = glint(dp(64f)) }
    private val statusPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 17f * sp }
    private val detailPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 15f * sp }
    private val factPaint = TextPaint(detailPaint).apply { fontFeatureSettings = "tnum" } // the resolution and size
    private val cardPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = semiBold; textSize = FormatCard.SP * sp }
    private val cardFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cardEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f) }
    private val cardBox = RectF()
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = bold; textSize = 12f * sp; letterSpacing = if (latin(label)) 0.34f else 0f
    }
    private val labelGlint = Paint(labelPaint).apply { shader = glint(dp(18f)) }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = medium; textSize = 64f * sp; textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum"
    }
    private val signPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 24f * sp }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 13f * sp; fontFeatureSettings = "tnum" }
    private val wherePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = medium; textSize = 14f * sp; textAlign = Paint.Align.CENTER }
    private val fillPaint = Paint()
    private val lineGlint = Paint().apply { shader = glint(dp(60f)) }
    private val shadePaint = Paint()
    private val vignettePaint = Paint()
    private val scrimPaint = Paint() // under the title: keeps it on dark when a source fails over a picture

    private val labelWidth = labelPaint.measureText(label)
    private val cell = numberPaint.measureText("0") // every digit is this wide with tnum
    private val signWidth = signPaint.measureText("%")
    private val separatorWidth = detailPaint.measureText(SEPARATOR)
    private val stereo = context.getString(R.string.audio_stereo)
    private val cardTop = cardPaint.fontMetricsInt.ascent - dp(FormatCard.PAD_Y.toFloat()) // from the baseline, as the TextView with no font padding
    private val cardBottom = cardPaint.fontMetricsInt.descent + dp(FormatCard.PAD_Y.toFloat())
    private val maxTitleWidth = resources.displayMetrics.widthPixels * 0.62f
    private val lineWidth = resources.displayMetrics.widthPixels - 2 * dp(48f) // the status line and where you are, within the margins

    private var active = false
    private var midPlay = false
    private var still = false
    private var shownAt = 0L
    private var rawTitle = ""
    private var title = ""
    private var titleWidth = 0f
    private var titleTracked = true // Latin only: tracking breaks Arabic joining and the Devanagari headline
    private var rawOver = ""
    private var over = "" // over an episode's title: "Severance · S2 E6"
    private var rawStatus = ""
    private var status = ""
    private var statusSplit = -1
    private var statusWidth = 0f
    private var prevStatus = ""
    private var prevSplit = -1
    private var prevWidth = 0f
    private var statusAt = 0L
    private var rawStream: Stream? = null
    private var facts = Facts()
    private var prevFacts = Facts()
    private var where = ""
    private var pct = -1
    private var prevPct = -1
    private var pctAt = 0L
    private val digits = CharArray(2)
    private val prevDigits = CharArray(2)

    private val ticker = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1000
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        // Only invalidates: tick() starts and stops it (shown, hidden, detached, window hidden). Cancelling here when not
        // shown cancelled it inside start(), which runs this once while the parent is still GONE.
        addUpdateListener { invalidate() }
    }

    /** Shows (or updates) the wait: [midPlay] false for a title starting, true for buffering during playback, with
     *  [time] the position ("" before the picture). With no [status] before the picture, [stream]'s facts take its
     *  place. Long words are ellipsized and the facts laid out here, once, not in onDraw. */
    fun show(midPlay: Boolean, title: CharSequence, over: CharSequence, status: String, time: String,
             stream: Stream?, trailerRes: String) {
        val now = SystemClock.uptimeMillis()
        if (!active || midPlay != this.midPlay) {
            active = true
            this.midPlay = midPlay
            shownAt = now
            rawStatus = ""
            this.status = ""
            statusSplit = -1
            rawStream = null
            facts.set(null)
            pct = -1
        }
        retitle(title, over)
        val shown = stream.takeUnless { midPlay || status.isNotEmpty() }
        if (status != rawStatus || shown !== rawStream || (shown == null && trailerRes != facts.res)) {
            rawStatus = status
            rawStream = shown
            prevStatus = this.status; prevSplit = statusSplit; prevWidth = statusWidth
            val last = prevFacts; prevFacts = facts; facts = last
            facts.set(shown, trailerRes)
            val split = status.indexOf(SPLIT)
            val main = TextUtils.ellipsize(if (split < 0) status else status.substring(0, split), statusPaint, lineWidth, TextUtils.TruncateAt.END)
            statusWidth = statusPaint.measureText(main, 0, main.length)
            val room = lineWidth - statusWidth - separatorWidth
            val detail = if (split < 0 || room <= 0f) "" else
                TextUtils.ellipsize(status.substring(split + SPLIT.length), detailPaint, room, TextUtils.TruncateAt.END)
            this.status = if (detail.isEmpty()) main.toString() else "$main$SPLIT$detail"
            statusSplit = if (detail.isEmpty()) -1 else main.length
            statusAt = now
        }
        where = if (time.isEmpty()) "" else TextUtils.ellipsize(rawTitle, wherePaint,
            lineWidth - wherePaint.measureText(SEPARATOR) - wherePaint.measureText(time), TextUtils.TruncateAt.END).toString() + SEPARATOR + time
        still = !animationsOn()
        tick()
        invalidate()
    }

    /** The title as the meta names it, once it arrives, and for an episode its show and number [above] it. */
    fun retitle(value: CharSequence, above: CharSequence) {
        if (above.toString() != rawOver) {
            rawOver = above.toString()
            over = TextUtils.ellipsize(rawOver, statusPaint, maxTitleWidth, TextUtils.TruncateAt.END).toString()
            invalidate()
        }
        val s = value.toString()
        if (s == rawTitle) return
        rawTitle = s
        titleTracked = latin(s)
        titlePaint.letterSpacing = 0f
        title = TextUtils.ellipsize(s, titlePaint, maxTitleWidth, TextUtils.TruncateAt.END).toString()
        titleWidth = titlePaint.measureText(title)
        invalidate()
    }

    fun hide() {
        active = false
        ticker.cancel()
    }

    private fun tick() {
        if (still || !active || windowVisibility != VISIBLE || !isShown) ticker.cancel()
        else if (!ticker.isStarted) ticker.start()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        tick()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) { // this view's or a parent's
        super.onVisibilityChanged(changedView, visibility)
        tick()
    }

    override fun onDetachedFromWindow() {
        ticker.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        vignettePaint.shader = RadialGradient(w / 2f, h / 2f, dp(300f), SHADE, SHADE and 0xFFFFFF, Shader.TileMode.CLAMP)
        scrimPaint.shader = LinearGradient(0f, h * 0.55f, 0f, h.toFloat(), SHADE and 0xFFFFFF, (Screen.BASE and 0xFFFFFF) or (0xB3 shl 24), Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (!active) return
        val now = SystemClock.uptimeMillis()
        val t = (now - shownAt) / 1000f
        measureReady(now)
        if (midPlay) drawBuffering(canvas, now, t) else drawStarting(canvas, now, t)
    }

    /** The percent moves in steps (at most every [STEP_MS]) so the digits settle rather than flicker. */
    private fun measureReady(now: Long) {
        val r = readiness.ready()
        if (r < 0f) { pct = -1; return }
        val p = (r * 100f).toInt().coerceIn(0, 99)
        if (pct < 0) { pct = p; prevPct = p; pctAt = now - STEP_MS }
        else if (p != pct && now - pctAt >= STEP_MS) { prevPct = pct; pct = p; pctAt = now }
    }

    private fun fill(now: Long): Float {
        if (pct < 0) return 0f
        val k = if (still) 1f else easeOut((now - pctAt) / 450f)
        return (prevPct + (pct - prevPct) * k) / 100f
    }

    private fun drawStarting(canvas: Canvas, now: Long, t: Float) {
        val x = dp(48f)
        val base = height - dp(100f)
        val intro = if (still) 1f else easeOut(t / 0.9f)
        val g = if (still) Float.NaN else glintAt(t, titleWidth)
        canvas.drawRect(0f, height * 0.55f, width.toFloat(), height.toFloat(), scrimPaint)
        // The title arrives a touch over-tracked and closes up, then rests at 60% while the glint reads across it.
        val spacing = if (titleTracked) (1f - intro) * 0.12f else 0f
        titlePaint.letterSpacing = spacing
        titlePaint.tone(TEXT, if (still) 1f else 0.6f * easeOut(t / 0.6f))
        canvas.drawText(title, x, base, titlePaint)
        if (over.isNotEmpty()) {
            statusPaint.tone(TEXT, 0.46f * intro) // quieter than the title under it, which rests at 60%
            canvas.drawText(over, x, base + titlePaint.ascent() - dp(12f), statusPaint)
        }
        if (!g.isNaN()) {
            titleGlint.letterSpacing = spacing
            titleGlint.alpha = (intro * 255).toInt()
            canvas.save(); canvas.translate(x + g, 0f)
            canvas.drawText(title, -g, base, titleGlint)
            canvas.restore()
        }
        val lineY = base + dp(17f)
        val lineW = titleWidth * intro
        hairline(canvas, x, lineY, lineW, if (still) 0.32f else 0.16f, fill(now), g, 1f)
        if (pct >= 0) {
            val n = digitsOf(pct, digits)
            smallPaint.tone(TEXT, 0.46f)
            val px = x + lineW + dp(12f)
            val py = lineY + dp(5f)
            canvas.drawText(digits, 0, n, px, py, smallPaint)
            canvas.drawText("%", px + smallPaint.measureText(digits, 0, n), py, smallPaint)
        }
        val k = if (still) 1f else easeOut((now - statusAt) / 450f)
        val y = base + dp(48f)
        if (k < 1f && (prevStatus.isNotEmpty() || !prevFacts.empty)) statusLine(canvas, prevStatus, prevSplit, prevWidth, prevFacts, x, y - dp(5f) * k, 1f - k * 2.2f)
        statusLine(canvas, status, statusSplit, statusWidth, facts, x, y + dp(6f) * (1f - k), k)
    }

    /** "That source failed. Trying the next one." in cream, then " · timed out" dimmer; with no text, the facts. */
    private fun statusLine(canvas: Canvas, s: String, split: Int, width: Float, facts: Facts, x: Float, y: Float, a: Float) {
        if (a <= 0f) return
        if (s.isEmpty()) return facts.draw(canvas, x, y, a)
        statusPaint.tone(TEXT, 0.84f * a)
        canvas.drawText(s, 0, if (split < 0) s.length else split, x, y, statusPaint)
        if (split < 0) return
        detailPaint.tone(TEXT, 0.46f * a)
        canvas.drawText(SEPARATOR, x + width, y, detailPaint)
        canvas.drawText(s, split + SPLIT.length, s.length, x + width + separatorWidth, y, detailPaint)
    }

    /** The starting source: resolution · size · its format cards, as on the Sources page. A part the names don't give
     *  drops out with its separator; with none the line is empty. */
    private inner class Facts {
        var res = ""; var size = ""; var video = ""; var sound = ""
        var sizeAt = 0f; var cardsAt = 0f; var soundAt = 0f; var videoWidth = 0f; var soundWidth = 0f // from the line's start
        val empty get() = res.isEmpty() && size.isEmpty() && video.isEmpty() && sound.isEmpty()

        fun set(s: Stream?, trailerRes: String = "") {
            res = if (s != null) heightLabel(s.height).orEmpty() else trailerRes
            size = s?.size?.takeIf { it > 0 }?.let(::sourceSize).orEmpty()
            video = s?.videoFormat.orEmpty()
            sound = s?.soundFormat?.let { soundWords(it, stereo) }.orEmpty()
            val pad = 2 * dp(FormatCard.PAD_X.toFloat())
            var w = factPaint.measureText(res)
            if (size.isNotEmpty() && w > 0f) w += separatorWidth
            sizeAt = w
            w += factPaint.measureText(size)
            if ((video.isNotEmpty() || sound.isNotEmpty()) && w > 0f) w += separatorWidth
            cardsAt = w
            videoWidth = if (video.isEmpty()) 0f else cardPaint.measureText(video) + pad
            soundAt = if (video.isEmpty()) cardsAt else cardsAt + videoWidth + dp(FormatCard.GAP.toFloat())
            soundWidth = if (sound.isEmpty()) 0f else cardPaint.measureText(sound) + pad
        }

        fun draw(canvas: Canvas, x: Float, y: Float, a: Float) {
            factPaint.tone(TEXT, 0.72f * a) // TEXT_2, as the Sources page's size
            if (res.isNotEmpty()) canvas.drawText(res, x, y, factPaint)
            if (size.isNotEmpty()) canvas.drawText(size, x + sizeAt, y, factPaint)
            detailPaint.tone(TEXT, 0.46f * a)
            if (res.isNotEmpty() && size.isNotEmpty()) canvas.drawText(SEPARATOR, x + sizeAt - separatorWidth, y, detailPaint)
            if (cardsAt > 0f && (video.isNotEmpty() || sound.isNotEmpty())) canvas.drawText(SEPARATOR, x + cardsAt - separatorWidth, y, detailPaint)
            if (video.isNotEmpty()) card(canvas, video, x + cardsAt, videoWidth, y, a, filled = true)
            if (sound.isNotEmpty()) card(canvas, sound, x + soundAt, soundWidth, y, a, filled = false)
        }
    }

    /** One of the Sources page's format cards, unfocused: the video one filled, the sound one edged; on the baseline. */
    private fun card(canvas: Canvas, words: String, x: Float, w: Float, y: Float, a: Float, filled: Boolean) {
        val r = dp(FormatCard.RADIUS.toFloat())
        cardBox.set(x, y + cardTop, x + w, y + cardBottom)
        if (filled) {
            cardFill.tone(FormatCard.VIDEO_FILL, a * (FormatCard.VIDEO_FILL ushr 24) / 255f)
            canvas.drawRoundRect(cardBox, r, r, cardFill)
        } else {
            val half = cardEdge.strokeWidth / 2 // drawn inside the bounds, as GradientDrawable's stroke
            cardBox.inset(half, half)
            cardEdge.tone(Screen.GLASS_EDGE, a * (Screen.GLASS_EDGE ushr 24) / 255f)
            canvas.drawRoundRect(cardBox, r, r, cardEdge)
        }
        cardPaint.tone(TEXT, if (filled) a else 0.72f * a)
        canvas.drawText(words, x + dp(FormatCard.PAD_X.toFloat()), y, cardPaint)
    }

    private fun drawBuffering(canvas: Canvas, now: Long, t: Float) {
        val a = if (still) 1f else easeOut(t / 0.5f)
        shadePaint.tone(SHADE, a * 0.5f) // SHADE's own 50%
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shadePaint)
        vignettePaint.alpha = (a * 255).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), vignettePaint)
        val cx = width / 2f
        val cy = height / 2f
        val known = pct >= 0
        val ly = cy - dp(if (known) 59f else 22f)
        val lx = cx - labelWidth / 2
        val g = if (still) Float.NaN else glintAt(t, labelWidth)
        labelPaint.tone(TEXT, 0.5f * a)
        canvas.drawText(label, lx, ly, labelPaint)
        if (!g.isNaN()) {
            labelGlint.alpha = (a * 255).toInt()
            canvas.save(); canvas.translate(lx + g, 0f)
            canvas.drawText(label, -g, ly, labelGlint)
            canvas.restore()
        }
        if (known) drawPercent(canvas, cx, cy + dp(24f), now, a)
        val lineW = dp(210f)
        val lineY = cy + dp(if (known) 49f else 6f)
        hairline(canvas, cx - lineW / 2, lineY, lineW, 0.18f, fill(now), if (known || still) Float.NaN else glintAt(t, lineW), a)
        if (where.isNotEmpty()) {
            wherePaint.tone(TEXT, 0.46f * a)
            canvas.drawText(where, cx, lineY + dp(34f), wherePaint)
        }
    }

    /** Tabular digits; only the ones that changed settle in, the old one lifting away. */
    private fun drawPercent(canvas: Canvas, cx: Float, y: Float, now: Long, a: Float) {
        val n = digitsOf(pct, digits)
        val pn = digitsOf(prevPct, prevDigits)
        val k = if (still) 1f else easeOut((now - pctAt) / 500f)
        val gap = dp(5f)
        val x0 = cx - (n * cell + gap + signWidth) / 2
        for (i in 0 until n) {
            val c = x0 + cell * i + cell / 2
            if (k < 1f && (pn != n || prevDigits[i] != digits[i])) {
                if (pn == n) {
                    numberPaint.tone(TEXT, (1f - k) * 0.9f * a)
                    canvas.drawText(prevDigits, i, 1, c, y - dp(8f) * k, numberPaint)
                }
                numberPaint.tone(TEXT, k * 0.96f * a)
                canvas.drawText(digits, i, 1, c, y + dp(9f) * (1f - k), numberPaint)
            } else {
                numberPaint.tone(TEXT, 0.96f * a)
                canvas.drawText(digits, i, 1, c, y, numberPaint)
            }
        }
        signPaint.tone(TEXT, 0.5f * a)
        canvas.drawText("%", x0 + n * cell + gap, y - dp(26f), signPaint)
    }

    /** A 1.5 dp line: a faint track, the cream-tungsten fill, and the glint passing over it. */
    private fun hairline(canvas: Canvas, x: Float, y: Float, w: Float, track: Float, fill: Float, g: Float, a: Float) {
        val h = dp(1.5f)
        fillPaint.tone(TEXT, track * a)
        canvas.drawRect(x, y, x + w, y + h, fillPaint)
        if (fill > 0f) {
            fillPaint.tone(TUNGSTEN, 0.92f * a)
            canvas.drawRect(x, y, x + w * fill, y + h, fillPaint)
        }
        if (!g.isNaN()) {
            lineGlint.alpha = (a * 255).toInt()
            canvas.save(); canvas.translate(x + g, 0f)
            canvas.drawRect(-g, y, w - g, y + h, lineGlint)
            canvas.restore()
        }
    }

    /** Where the glint is along [w]: one slow pass every [PERIOD] s, then a rest (NaN). */
    private fun glintAt(t: Float, w: Float): Float {
        val u = (t % PERIOD) / PERIOD
        if (u > 0.74f) return Float.NaN
        return -0.2f * w + 1.4f * w * easeInOut(u / 0.74f)
    }

    private fun glint(half: Float) = LinearGradient(-half, 0f, half, 0f,
        intArrayOf(TUNGSTEN and 0xFFFFFF, TUNGSTEN_35, TUNGSTEN, TUNGSTEN_35, TUNGSTEN and 0xFFFFFF),
        floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f), Shader.TileMode.CLAMP)

    private fun Paint.tone(c: Int, a: Float) {
        color = c
        alpha = (a.coerceIn(0f, 1f) * 255).toInt()
    }

    private fun digitsOf(v: Int, out: CharArray): Int {
        if (v >= 10) { out[0] = '0' + v / 10; out[1] = '0' + v % 10; return 2 }
        out[0] = '0' + v.coerceAtLeast(0); return 1
    }

    private fun easeOut(t: Float): Float { val c = 1f - t.coerceIn(0f, 1f); return 1f - c * c * c }
    private fun easeInOut(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return if (c < 0.5f) 4f * c * c * c else 1f - (-2f * c + 2f).let { it * it * it } / 2f
    }

    companion object {
        const val TUNGSTEN_35 = (Screen.TUNGSTEN and 0xFFFFFF) or 0x5A000000
        const val SHADE = (Screen.BASE and 0xFFFFFF) or (0x80 shl 24) // the warm near-black at 50%, over the picture mid-playback
        const val SPLIT = " · " // failureMessage's separator: the part after it is the detail
        const val SEPARATOR = "  ·  "
        const val PERIOD = 3.6f // s for one pass of the glint and its rest
        const val STEP_MS = 350L

        /** Latin (or no letters at all): letter spacing is only for these. */
        fun latin(s: CharSequence) = s.all {
            !Character.isLetter(it) || it.code < 0x250 // Basic Latin to Latin Extended-B; no UnicodeScript, which needs API 24
        }
    }
}
