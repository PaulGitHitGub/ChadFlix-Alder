package dev.alder

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

internal enum class AiStage { IDLE, LISTEN, TYPE, WAIT, EMPTY, ERROR, MIC, RESULTS }

internal val Screen.aiFace: Typeface get() = if (Build.VERSION.SDK_INT >= 28) Typeface.create(heavyFace, 800, false) else heavyFace

internal fun Screen.aiText(words: String, sp: Float, color: Int = HomeStyle.WHITE, face: Typeface = mediumFace) =
    text(words, sp, color = color).apply {
        typeface = face
        includeFontPadding = false
        setLineSpacing(0f, 1f)
        gravity = Gravity.CENTER_VERTICAL
        ellipsize = TextUtils.TruncateAt.END
        maxLines = 1
    }

internal fun Screen.aiBox(fill: Int) = rounded(fill, 0).apply {
    cornerRadius = HomeStyle.CARD_RADIUS * resources.displayMetrics.density
}

/** One of a Try Asking card's posters: [focus] is where its subject sits, [top]–[bottom] the band with no printed
 *  lettering, all as fractions of the poster's height. */
internal class AiPoster(val title: String, path: String, val focus: Float, val top: Float, val bottom: Float) {
    val url = "https://image.tmdb.org/t/p/w342$path"
}

// Pin the selected TMDB shots: the still feeds the page's wash, the four posters the card, in the order the list reads.
// [kind]: what the card's titles are, which its search asks for whatever the Search pill says.
internal class AiExample(val name: Int, val kind: AiKind, path: String, vararg val posters: AiPoster) {
    val art = "https://image.tmdb.org/t/p/w300$path" // only the page wash uses it, at 120 px
    val titles = posters.joinToString(" / ") { it.title }
}

internal val aiExamples = listOf(
    AiExample(R.string.ai_sci_fi, AiKind.AUTO, "/8sNiAPPYU14PUepFNeSNGUTiHW.jpg",
        AiPoster("Her", "/eCOtqtfvn7mxGl6nfmq4b1exJRc.jpg", .36f, 0f, .75f),
        AiPoster("Dark", "/wiiyc3m6HKaQhFBYeuM7ySCNQsG.jpg", .50f, 0f, .79f),
        AiPoster("Interstellar", "/yQvGrMoipbRoddT0ZR8tPoR7NfX.jpg", .62f, 0f, .84f),
        AiPoster("Arrival", "/pEzNVQfdzYDzVK0XqxERIw2x2se.jpg", .27f, 0f, .86f)),
    AiExample(R.string.ai_mysteries, AiKind.SHOWS, "/jB3CQHS4zBzD00yZG936WmsH6P4.jpg",
        AiPoster("Poirot", "/6f4IVfbn8knb7RjdZlGLuW5guDc.jpg", .22f, 0f, .80f),
        AiPoster("Cadfael", "/gZUCGw4DOJZXMVcPnoUQi7cfY3n.jpg", .30f, 0f, .79f),
        AiPoster("Midsomer Murders", "/pz7tsWxe0TTdfJnWPjZAEnrSl5M.jpg", .22f, 0f, .64f),
        AiPoster("Lovejoy", "/d433J9jLaOI3T99mPIudkW6b9RO.jpg", .28f, 0f, .70f)),
    AiExample(R.string.ai_heist, AiKind.MOVIES, "/8ZTVqvKDQ8emSGUEMjsS4yHAwrp.jpg",
        AiPoster("The Town", "/mBkUUTrUpn2FfQHibMBupflBNSU.jpg", .30f, 0f, .775f),
        AiPoster("Heat", "/umSVjVdbVwtx5ryCA2QXL44Durm.jpg", .30f, 0f, .85f),
        AiPoster("Inception", "/ljsZTbVsrQSqZgWeep2B1QiDKuh.jpg", .52f, 0f, .84f),
        AiPoster("Reservoir Dogs", "/xi8Iu6qyTfyZVDVy60raIOYJJmk.jpg", .32f, 0f, .54f)),
    AiExample(R.string.ai_animated, AiKind.SHOWS, "/5cvnxEHT3e39DvT6ARw4GNCFrB0.jpg",
        AiPoster("Castlevania", "/WzFHnJY44uDERER0xi1jOdoafT.jpg", .40f, .17f, 1f),
        AiPoster("Arcane", "/87C0wecB8bHb1PsrKBI4kJiEkgV.jpg", .20f, 0f, .77f),
        AiPoster("Invincible", "/4tblBrslcKSifMVZ3TmtT2ukMor.jpg", .36f, 0f, .73f),
        AiPoster("Pantheon", "/28xQt18ryWRcx9tBkK0MBsNNRw5.jpg", .36f, 0f, .77f))
)

/** Every card size shares this decode: the widest slice draws a poster 306 px wide. */
internal const val AI_POSTER_DP = 148

/**
 * Slice [k] of 4 across a card, cut at 18° from vertical. A slice simply ends where the next begins, with no line or
 * gap: each but the last runs 1 px under the next. The ImageView only loads; the slice fills its path with the poster.
 */
internal class PosterSlice(context: android.content.Context, private val k: Int, private val poster: AiPoster) : ImageView(context) {
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val place = Matrix()
    private var bitmap: Bitmap? = null
    private var shader: BitmapShader? = null

    /** Images.load delivers here. The poster is kept, not installed as the drawable: a first drawable's new intrinsic
     *  size would request a layout, and a late poster can land mid-animation (Listening's pulse). */
    override fun setImageBitmap(bm: Bitmap?) {
        if (bm === bitmap) return
        bitmap = bm
        shader = bm?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        fit()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val d = h * SLANT
        val p = w / 4f
        path.rewind()
        if (k == 0) path.moveTo(0f, 0f) else path.moveTo(k * p + d / 2, 0f)
        if (k == 3) { path.lineTo(w.toFloat(), 0f); path.lineTo(w.toFloat(), h.toFloat()) }
        else { path.lineTo((k + 1) * p + d / 2 + 1, 0f); path.lineTo((k + 1) * p - d / 2 + 1, h.toFloat()) }
        path.lineTo(if (k == 0) 0f else k * p - d / 2, h.toFloat())
        path.close()
        fit()
    }

    /** On a poster's arrival and on resize: the shader's matrix, never per frame. */
    private fun fit() {
        val bitmap = bitmap
        val shader = shader
        if (bitmap == null || shader == null || width == 0 || height == 0) { paint.shader = null; invalidate(); return }
        val w = width.toFloat()
        val h = height.toFloat()
        val box = w / 4 + h * SLANT
        // Zoom in only when the poster's printed lettering would otherwise show.
        val posterH = maxOf(box * 1.5f, h / (poster.bottom - poster.top))
        val posterW = posterH / 1.5f
        // The poster may move up by the lettering-free band's slack beyond the card, never below zero: written as
        // h - bottom × posterH, float rounding could put that bound a hair above -top × posterH (an empty range).
        val highest = -poster.top * posterH
        val slack = ((poster.bottom - poster.top) * posterH - h).coerceAtLeast(0f)
        val y = (h * AIM - poster.focus * posterH).coerceIn(highest - slack, highest)
        place.setScale(posterW / bitmap.width, posterH / bitmap.height)
        place.postTranslate(k * w / 4 - h * SLANT / 2 + (box - posterW) / 2, y)
        shader.setLocalMatrix(place)
        paint.shader = shader
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (paint.shader != null) canvas.drawPath(path, paint)
    }

    companion object {
        const val SLANT = .32492f // tan 18°, the slant of the list's "/"
        const val AIM = .40f // where each poster's subject sits in the card
    }
}

internal fun Screen.promptCard(example: AiExample, mode: AiStage, artHeight: Int, focus: () -> Unit, ask: (String) -> Unit): View {
    val small = mode == AiStage.TYPE
    val narrow = mode == AiStage.MIC || mode == AiStage.EMPTY
    val large = !small && !narrow
    val query = getString(example.name)
    // One line each: a string wider than the card is squeezed, not cut, so all four titles show in any language.
    fun squeeze(line: android.widget.TextView) = line.apply {
        val natural = paint.measureText(text.toString())
        addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            if (r > l) textScaleX = minOf(1f, (r - l - 1) / natural)
        }
    }
    val heading = squeeze(aiText(query, if (large) 16f else if (small) 12f else 10.5f, face = heavyFace).apply {
        if (!small) letterSpacing = -.015f
    })
    val sub = squeeze(aiText(example.titles + " " + getString(R.string.ai_and_more),
        if (large) 12f else if (small) 9f else 8f, Screen.TUNGSTEN).apply {
        if (narrow) letterSpacing = -.015f
    })
    val face = FrameLayout(this)
    val ring = HomeStyle.ring(this)
    val box = FrameLayout(this)
    HomeStyle.posterCard(box, face)
    example.posters.forEachIndexed { k, poster ->
        val slice = PosterSlice(this, k, poster)
        face.addView(slice, -1, -1)
        Images.load(poster.url, slice, dp(AI_POSTER_DP))
    }
    box.clipChildren = false
    box.addView(face, -1, -1)
    val out = -dp(2)
    box.addView(ring, FrameLayout.LayoutParams(-1, -1).apply { setMargins(out, out, out, out) })
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false // the ring alone shows focus
        addView(box, LinearLayout.LayoutParams(-1, artHeight))
        addView(heading, LinearLayout.LayoutParams(-1, dp(if (large) 19 else if (small) 15 else 13)).apply {
            topMargin = dp(if (large) 7 else if (small) 5 else 6)
        })
        addView(sub, LinearLayout.LayoutParams(-1, dp(if (large) 15 else if (small) 11 else 10)).apply {
            topMargin = dp(if (small) 1 else 2)
        })
    }
    card.isFocusable = mode != AiStage.LISTEN
    if (card.isFocusable) {
        card.setOnClickListener { ask(query) }
        card.setOnFocusChangeListener { _, on ->
            ring.visibility = if (on) View.VISIBLE else View.INVISIBLE
            if (on) focus()
        }
    }
    return card
}

/** Ask AI's question as its own line (13 sp semibold), before "Ask AI" ([aiQuestion]). */
internal fun Screen.aiPrompt(words: String = "") = text(words, Screen.SORT_SP, bold = true, color = Screen.TEXT).apply {
    setSingleLine(); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
}

/** The line over the title: [prompt], then "Ask AI" in the plot's grey 12 dp after it, cut with "…" so "Ask AI" stays. */
internal fun Screen.aiQuestion(prompt: View) = FrameLayout(this).apply {
    addView(LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(prompt, LinearLayout.LayoutParams(-2, -2, 1f))
        addView(text(R.string.ask_ai, Screen.SORT_SP, color = HomeStyle.PLOT).apply { setSingleLine(); includeFontPadding = false },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(12) })
    }, FrameLayout.LayoutParams(-2, -1))
}

/** One fading background, with no offscreen layer even on API 23. */
internal class AiSkeleton(screen: Screen) : View(screen) {
    override fun hasOverlappingRendering() = false
}

internal fun Screen.aiSkeleton(i: Int, round: Boolean = false) = AiSkeleton(this).apply {
    val color = if (i % 3 == 1) 0xff22201e.toInt() else if (i % 3 == 2) 0xff1d1b1a.toInt() else HomeStyle.PLACEHOLDER
    background = if (round) HomeStyle.pill(color) else aiBox(color).apply { setStroke(1, 0x0dfff0dc) }
}

/** The loading pulse's alpha for [fraction]: one value a frame, set on each shape by index (no iterator, no boxing). */
internal fun pulse(shapes: List<View>, fraction: Float) {
    val alpha = .8f + .2f * fraction
    for (i in shapes.indices) shapes[i].alpha = alpha
}

/**
 * The results' top section empty while Ask AI reads (Search's places): the question line, the three steps where the title
 * goes, the moving bar, the note, grey bars for the plot, empty faces, [cancel] in Ask Again's slot, the trailer's frame
 * and two rows of empty posters, all with one slow pulse. Stage changes never gate the reply or Cancel.
 */
internal fun Screen.aiWait(host: FrameLayout, prompt: String, cancel: View): ValueAnimator? {
    fun place(view: View, x: Int, y: Int, w: Int, h: Int) {
        host.addView(view, FrameLayout.LayoutParams(if (w < 0) w else dp(w), dp(h)).apply {
            marginStart = dp(x); topMargin = dp(y)
        })
    }
    val side = SearchLayout.SIDE
    val width = ExploreScreen.LIST_TEXT_W
    place(aiQuestion(aiPrompt(prompt)), side, 13, width, 15)
    val steps = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    val dots = Array(3) { HomeStyle.pill(HomeStyle.TRACK) }
    val labels = listOf(R.string.ai_reading, R.string.ai_finding, R.string.ai_building).mapIndexed { index, id ->
        steps.addView(View(this).apply { background = dots[index] }, LinearLayout.LayoutParams(dp(5), dp(5)).apply { if (index > 0) marginStart = dp(22) })
        aiText(getString(id), 11.5f, face = semiBoldFace).also {
            steps.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        }
    }
    place(steps, side, 31, -2, 14)
    val sweep = View(this).apply { background = HomeStyle.pill(Screen.TUNGSTEN) }
    place(FrameLayout(this).apply {
        background = HomeStyle.pill(HomeStyle.AVATAR)
        addView(sweep, dp(167), -1)
    }, side, 55, width, 3)
    place(aiText(getString(R.string.ai_wait), 11f, HomeStyle.LABEL_GREY), side, 66, -2, 14)
    // Disjoint shapes, each pulsing with no offscreen layer.
    val skeletons = mutableListOf<View>()
    fun skeleton(i: Int, round: Boolean = false) = aiSkeleton(i, round).also(skeletons::add)
    listOf(410, 395, 420, 260).forEachIndexed { i, w ->
        place(AiSkeleton(this).apply { background = rounded(0x1affffff, 5); skeletons += this }, side, 93 + i * 41 / 2, w, 10)
    }
    repeat(SearchLayout.CAST_FACES) { place(skeleton(it, round = true), side + it * SearchLayout.CAST_STEP, 190, SearchLayout.CAST_FACE, SearchLayout.CAST_FACE) }
    place(cancel, ExploreScreen.LIST_BLOCK_X, ExploreScreen.LIST_BLOCK_TOP, ExploreScreen.LIST_BLOCK_W, Screen.LIST_BAND_H)
    host.addView(skeleton(0), FrameLayout.LayoutParams(dp(HomeStyle.WIDE_W), dp(HomeStyle.CARD_H), Gravity.END).apply {
        marginEnd = dp(side); topMargin = dp(SearchLayout.LIST_PICTURE_TOP)
    })
    repeat(2) { row ->
        host.addView(LinearLayout(this).apply {
            repeat(SearchLayout.COLUMNS) { i ->
                addView(skeleton(row + i), LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) marginStart = dp(ExploreScreen.WIDE_GAP) })
            }
        }, FrameLayout.LayoutParams(-1, dp(137)).apply {
            leftMargin = dp(side); rightMargin = dp(side); topMargin = dp(SearchLayout.LIST_GRID_TOP + row * 145)
        })
    }
    fun stage(active: Int) {
        for (i in labels.indices) {
            labels[i].setTextColor(if (i < active) Screen.TEXT_2 else if (i == active) HomeStyle.WHITE else Screen.TEXT_3)
            dots[i].setColor(if (i < active) Screen.TUNGSTEN else if (i == active) HomeStyle.WHITE else HomeStyle.TRACK)
        }
    }
    cancel.requestFocus()
    if (!animationsOn()) { sweep.translationX = dp(118).toFloat(); stage(1); return null }
    stage(0)
    val travel = dp(width - 167)
    return ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2200
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        var previous = 0
        addUpdateListener {
            sweep.translationX = travel * it.animatedFraction
            pulse(skeletons, it.animatedFraction)
            val current = if (it.currentPlayTime < 2200) 0 else if (it.currentPlayTime < 15000) 1 else 2
            if (previous != current) { previous = current; stage(current) }
        }
        start()
    }
}
