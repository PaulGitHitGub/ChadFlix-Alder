package dev.alder

import android.animation.ValueAnimator
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** Rasterize the initials once when binding a missing portrait. */
internal fun android.widget.TextView.asIcon(size: Int): android.graphics.drawable.BitmapDrawable {
    val spec = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
    measure(spec, spec)
    layout(0, 0, measuredWidth, measuredHeight)
    val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
    draw(android.graphics.Canvas(bitmap))
    return android.graphics.drawable.BitmapDrawable(resources, bitmap)
}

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

// Pin the selected TMDB shots. All three card sizes share the 850 px decode.
internal class AiExample(val name: Int, val titles: String, path: String) {
    val art = "https://image.tmdb.org/t/p/w1280$path"
}

internal val aiExamples = listOf(
    AiExample(R.string.ai_sci_fi, "Arrival / Interstellar / Her / Dark", "/8sNiAPPYU14PUepFNeSNGUTiHW.jpg"),
    AiExample(R.string.ai_mysteries, "Poirot / Midsomer Murders / Cadfael / Lovejoy", "/jB3CQHS4zBzD00yZG936WmsH6P4.jpg"),
    AiExample(R.string.ai_heist, "Inception / Heat / Reservoir Dogs / The Town", "/8ZTVqvKDQ8emSGUEMjsS4yHAwrp.jpg"),
    AiExample(R.string.ai_animated, "Arcane / Castlevania / Invincible / Pantheon", "/5cvnxEHT3e39DvT6ARw4GNCFrB0.jpg")
)

// CSS 95° runs 5° below horizontal, with the opposite corners projected onto the gradient line.
private fun promptScrim(small: Boolean) = ShapeDrawable(RectShape()).apply {
    shaderFactory = object : ShapeDrawable.ShaderFactory() {
        override fun resize(width: Int, height: Int): Shader {
            val x = width / 2f
            val y = height / 2f
            val dx = .9961947f // cos 5°
            val dy = .08715574f // sin 5°
            val radius = x * dx + y * dy
            return LinearGradient(x - radius * dx, y - radius * dy, x + radius * dx, y + radius * dy,
                if (small) intArrayOf(0xe0000000.toInt(), 0x73000000)
                else intArrayOf(0xe0000000.toInt(), 0xad000000.toInt(), 0x38000000),
                if (small) null else floatArrayOf(0f, .54f, 1f), Shader.TileMode.CLAMP)
        }
    }
}

internal fun Screen.promptCard(example: AiExample, mode: AiStage, focus: () -> Unit, ask: (String) -> Unit): View {
    val small = mode == AiStage.TYPE
    val narrow = mode == AiStage.MIC || mode == AiStage.EMPTY
    val large = !small && !narrow
    val inset = dp(if (large) 18 else if (small) 13 else 9)
    val query = getString(example.name)
    val heading = aiText(query, if (large) 17f else if (small) 12f else 11.5f, face = heavyFace).apply {
        maxLines = 2
        if (large) { maxWidth = dp(330); letterSpacing = -.015f }
    }
    val subtitle = example.titles + " " + getString(R.string.ai_and_more)
    val sub = aiText(subtitle,
        if (large) 10.5f else if (small) 8.25f else 6.75f, Screen.TEXT_2).apply {
        if (narrow) letterSpacing = -.015f
        // Keep all four titles even on the narrow fallback cards and in longer translations.
        val natural = paint.measureText(subtitle)
        addOnLayoutChangeListener { _, l, _, r, _, _, _, _, _ ->
            if (r > l) textScaleX = minOf(1f, (r - l - 1) / natural)
        }
    }
    val art = ImageView(this).apply {
        scaleType = ImageView.ScaleType.MATRIX
        alpha = if (large) 1f else if (small) .45f else .44f
        fun crop() {
            val image = drawable ?: return
            if (width == 0 || height == 0) return
            val scale = maxOf(width.toFloat() / image.intrinsicWidth, height.toFloat() / image.intrinsicHeight)
            imageMatrix = android.graphics.Matrix().apply {
                setScale(scale, scale)
                postTranslate((width - image.intrinsicWidth * scale) / 2,
                    (height - image.intrinsicHeight * scale) * if (small) .5f else if (large) .25f else .22f)
            }
        }
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> crop() }
        Images.load(example.art, this, 850) { crop() }
    }
    val shade = View(this)
    val face = FrameLayout(this)
    val ring = HomeStyle.ring(this)
    val card = FrameLayout(this)
    HomeStyle.posterCard(card, face, shade)
    face.addView(art, -1, -1)
    face.addView(shade, -1, -1)
    shade.background = if (narrow) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x38000000, 0xe6000000.toInt())) else promptScrim(small)
    if (mode == AiStage.IDLE) shade.foreground = ColorDrawable(HomeStyle.BLACK).apply { alpha = 82 }
    face.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(heading, -2, -2)
        addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (large) 5 else 4) })
    }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        setMargins(inset, 0, inset, dp(if (large) 15 else if (small) 11 else 10))
    })
    card.clipChildren = false
    card.addView(face, -1, -1)
    val out = -dp(2)
    card.addView(ring, FrameLayout.LayoutParams(-1, -1).apply { setMargins(out, out, out, out) })
    card.isFocusable = mode != AiStage.LISTEN
    if (card.isFocusable) {
        card.setOnClickListener { ask(query) }
        card.setOnFocusChangeListener { _, on ->
            ring.visibility = if (on) View.VISIBLE else View.INVISIBLE
            shade.foreground?.alpha = if (on) 0 else 82 // 32% black above the scrim, below the text
            sub.setTextColor(if (on) Screen.TUNGSTEN else Screen.TEXT_2)
            if (on) focus()
        }
    }
    return card
}

/** A single sweep and pulse. Stage changes never gate the reply or Cancel. */
internal fun Screen.aiWait(host: FrameLayout, prompt: String, cancel: View): ValueAnimator? {
    fun place(view: View, x: Int, y: Int, w: Int, h: Int) {
        host.addView(view, FrameLayout.LayoutParams(if (w < 0) w else dp(w), dp(h)).apply {
            marginStart = dp(x); topMargin = dp(y)
        })
    }
    val heading = aiText("“$prompt”", 26f, face = aiFace).apply { letterSpacing = -.024f; maxLines = 2 }
    val extra = if (heading.paint.measureText(heading.text.toString()) > dp(590)) 30 else 0
    place(heading, 48, 42, 590, 30 + extra)
    host.addView(cancel, FrameLayout.LayoutParams(-2, dp(28), Gravity.END).apply { marginEnd = dp(48); topMargin = dp(46) })
    val sweep = View(this).apply { background = HomeStyle.pill(Screen.TUNGSTEN); translationX = dp(118).toFloat() }
    place(FrameLayout(this).apply {
        background = HomeStyle.pill(HomeStyle.AVATAR)
        addView(sweep, dp(167), -1)
    }, 48, 86 + extra, 490, 3)
    val steps = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    val dots = Array(3) { HomeStyle.pill(HomeStyle.TRACK) }
    val labels = listOf(R.string.ai_reading, R.string.ai_finding, R.string.ai_building).mapIndexed { index, id ->
        steps.addView(View(this).apply { background = dots[index] }, LinearLayout.LayoutParams(dp(5), dp(5)).apply { if (index > 0) marginStart = dp(22) })
        aiText(getString(id), 11.5f, face = semiBoldFace).also {
            steps.addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        }
    }
    place(steps, 48, 100 + extra, -2, 14)
    place(aiText(getString(R.string.ai_wait), 11f, 0xff9a9a9a.toInt()), 48, 122 + extra, -2, 14)
    // Disjoint cards and headings can pulse without an offscreen layer for the whole grid.
    fun group() = object : LinearLayout(this) { override fun hasOverlappingRendering() = false }
    val skeletons = group().apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
    repeat(2) { row ->
        skeletons.addView(View(this).apply { background = rounded(0x1affffff, 4); if (row > 0) alpha = .55f },
            LinearLayout.LayoutParams(dp(if (row == 0) 88 else 70), dp(13)).apply { if (row > 0) topMargin = dp(18) })
        skeletons.addView(group().apply {
            if (row > 0) alpha = .48f
            repeat(8) { i ->
                val color = when {
                    row == 0 && i % 4 == 0 || row == 1 && i == 1 -> 0xff22201e.toInt()
                    row == 0 && i % 4 == 1 || row == 1 && i == 3 -> 0xff1d1b1a.toInt()
                    else -> HomeStyle.PLACEHOLDER
                }
                addView(View(context).apply { background = aiBox(color).apply { setStroke(1, 0x0dfff0dc) } },
                    LinearLayout.LayoutParams(dp(110), dp(165)).apply { if (i > 0) marginStart = dp(10) })
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(9) })
    }
    place(skeletons, 48, 162 + extra, 950, 395)
    fun stage(active: Int) {
        for (i in labels.indices) {
            labels[i].setTextColor(if (i < active) Screen.TEXT_2 else if (i == active) HomeStyle.WHITE else Screen.TEXT_3)
            dots[i].setColor(if (i < active) Screen.TUNGSTEN else if (i == active) HomeStyle.WHITE else HomeStyle.TRACK)
        }
    }
    cancel.requestFocus()
    if (!animationsOn()) { stage(1); return null }
    stage(0)
    return ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2200
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        var previous = 0
        addUpdateListener {
            sweep.translationX = dp(323) * it.animatedFraction
            skeletons.alpha = .8f + .2f * it.animatedFraction
            val current = if (it.currentPlayTime < 2200) 0 else if (it.currentPlayTime < 15000) 1 else 2
            if (previous != current) { previous = current; stage(current) }
        }
        start()
    }
}
