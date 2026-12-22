package dev.alder

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.app.Dialog
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.text.Spannable
import android.text.TextUtils
import android.view.ViewGroup
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/** Where a person's file stands, drawn as the ring round their circle. */
internal enum class Ring { NONE, EMPTY, JOINED, FILE_READY, READY, CHECKING, AWAY, BAD }

internal fun SeatStatus.ring() = when (this) {
    SeatStatus.JOINED -> Ring.JOINED
    SeatStatus.CHECKING -> Ring.CHECKING
    SeatStatus.FILE_READY -> Ring.FILE_READY
    SeatStatus.READY -> Ring.READY
    SeatStatus.UNAVAILABLE -> Ring.BAD
    SeatStatus.RECONNECTING -> Ring.AWAY
}

/**
 * A person's circle: their initial on their colour, and a ring for where their file stands. Everything is sized by the
 * view's width, so the lobby's 152 px circles and a name chip's 44 px ones are the same drawing. The two turning rings
 * (checking, reconnecting) are one animator turning the canvas; nothing is allocated while drawing.
 */
internal class RoomFace(context: Context, private val bold: Typeface, private val plain: Typeface) : View(context) {
    var letter = ""
        set(value) { field = value; invalidate() }
    var color = 0
        set(value) { field = value; paints(); invalidate() }
    var ring = Ring.NONE
        set(value) { if (field == value) return; field = value; paints(); spin(); invalidate() }
    /** The remote is on this person's seat: a white ring stands off the circle. */
    var picked = false
        set(value) { field = value; invalidate() }
    /** Only the ring, no disc or letter: a spinner (a faint full ring with the turning arc on it). */
    var ringOnly = false
        set(value) { field = value; invalidate() }
    /** The Watch Party corner at rest ("Ash"): 1 is the grey of [color] at half opacity (rim, disc and letter), 0 today's look.
     *  The layer's one fade moves each face from [calmFrom] to [calmTo], so one face can wake alone. */
    var calm = 0f
        set(value) {
            if (field == value) return
            val flips = (field >= 1f) != (value >= 1f) // ash or not: the corner's draw order, and so its cuts, change
            field = value; paints(); alpha = 1f - 0.5f * value; invalidate()
            if (flips) (parent as? FaceStack)?.restack()
        }
    var calmFrom = 0f
    var calmTo = 0f

    // All the paints are set when the look changes (a state, a size), never while drawing.
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val away = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x99F3EEE6.toInt() }
    private val px = context.resources.displayMetrics.density // one dp, so the rings hold at any density
    private val focus = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Screen.TEXT; strokeWidth = 2 * px }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x38F3EEE6 }
    private val badge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Screen.BASE }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = Screen.BASE
    }
    private val box = RectF()
    private val tick = Path()
    /** The corner's cut ([coverBy]; not the badge's [cut] paint): the circles of the faces drawn over this one, so nothing of it
     *  lies under them. */
    private val hole = Path()
    private val holeAt = FloatArray(5)
    private var turn = 0f
    private val turner = ValueAnimator.ofFloat(0f, 360f).apply {
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { turn = 360f * it.animatedFraction; invalidate() } // the primitive fraction: no boxed Float a frame
    }

    /** Cut out the circles of the neighbours drawn over this face ([FaceStack]): one [dx] px from its centre with radius [r]
     *  (0: none) and one [dx2] with [r2]. Made only when they change (a layout, a fade crossing rest, a ring), never per frame;
     *  true if they did. */
    fun coverBy(dx: Float, r: Float, dx2: Float, r2: Float): Boolean {
        val w = width.toFloat()
        if (holeAt[0] == w && holeAt[1] == dx && holeAt[2] == r && holeAt[3] == dx2 && holeAt[4] == r2) return false
        holeAt[0] = w; holeAt[1] = dx; holeAt[2] = r; holeAt[3] = dx2; holeAt[4] = r2
        hole.rewind()
        if (r > 0f) hole.addCircle(w / 2 + dx, w / 2, r, Path.Direction.CW)
        if (r2 > 0f) hole.addCircle(w / 2 + dx2, w / 2, r2, Path.Direction.CW)
        invalidate()
        return true
    }

    // Before super.draw, so the rim (the background) is cut with the disc, the letter and the ring, inside the face's own alpha.
    override fun draw(canvas: Canvas) {
        if (holeAt[2] <= 0f && holeAt[4] <= 0f) return super.draw(canvas)
        val saved = canvas.save()
        if (Build.VERSION.SDK_INT >= 26) canvas.clipOutPath(hole) else @Suppress("DEPRECATION") canvas.clipPath(hole, Region.Op.DIFFERENCE)
        super.draw(canvas)
        canvas.restoreToCount(saved)
    }

    private fun faded() = when (ring) { Ring.AWAY -> 0.38f; Ring.BAD -> 0.55f; else -> 1f }

    private fun paints() {
        disc.color = if (calm > 0f) ash(color) else color; disc.alpha = (255 * faded()).toInt()
        ink.typeface = if (ring == Ring.EMPTY) plain else bold
        ink.color = if (ring == Ring.EMPTY) Screen.TEXT_3 else Screen.TEXT // white on the Jewel colours
        if (ring != Ring.EMPTY) ink.alpha = (255 * faded()).toInt()
        line.color = when (ring) {
            Ring.READY -> Screen.TEXT
            Ring.CHECKING -> Screen.TUNGSTEN
            Ring.FILE_READY -> Screen.TEXT_2
            Ring.JOINED -> 0x38F3EEE6
            Ring.EMPTY -> Screen.GLASS_EDGE
            else -> HomeStyle.LIST_RED
        }
        line.strokeCap = if (ring == Ring.CHECKING) Paint.Cap.ROUND else Paint.Cap.BUTT
        badge.color = if (ring == Ring.READY) Screen.TEXT else HomeStyle.LIST_RED
    }

    /** [c] toward its own grey ((77r + 150g + 29b) >> 8 on all three channels) by [calm]: int math, nothing allocated. */
    private fun ash(c: Int): Int {
        val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
        val y = (77 * r + 150 * g + 29 * b) shr 8
        return (c and 0xFF000000.toInt()) or (toward(r, y) shl 16) or (toward(g, y) shl 8) or toward(b, y)
    }

    private fun toward(v: Int, y: Int) = v + ((y - v) * calm).toInt()

    private fun spin() {
        val turning = ring == Ring.CHECKING || ring == Ring.AWAY
        if (!turning || !isShown || windowVisibility != VISIBLE || !animationsOn()) { turner.cancel(); return } // isShown: attached, and no parent hidden
        turner.duration = if (ring == Ring.CHECKING) 1100L else 8000L
        if (!turner.isStarted) turner.start()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val whole = (2 * Math.PI * w * 0.47).toFloat()
        away.pathEffect = DashPathEffect(floatArrayOf(whole * 0.105f, whole * 0.0617f), 0f)
        val stroke = max(1.5f * px, w * 0.03f)
        away.strokeWidth = stroke
        line.strokeWidth = if (ring == Ring.EMPTY) px else stroke
        ink.textSize = w * 0.42f
        mark.strokeWidth = w * 0.28f * 0.1f
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); spin() }
    override fun onDetachedFromWindow() { turner.cancel(); super.onDetachedFromWindow() }
    // A hidden page (Joining Room… before it is needed) or a stopped screen runs no frame loop: it starts when shown, stops when hidden.
    override fun onVisibilityChanged(changedView: View, visibility: Int) { super.onVisibilityChanged(changedView, visibility); spin() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); spin() }

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        if (s <= 0f) return
        val c = s / 2
        val inset = s * 0.075f
        if (ring == Ring.EMPTY) {
            line.strokeWidth = px
            canvas.drawCircle(c, c, c - inset - 1f, line)
        } else if (!ringOnly) canvas.drawCircle(c, c, c - inset, disc)
        if (!ringOnly) canvas.drawText(if (ring == Ring.EMPTY) "+" else letter, c, c - (ink.ascent() + ink.descent()) / 2, ink)
        drawRing(canvas, s, c)
        if (picked) canvas.drawCircle(c, c, c + 4 * px, focus)
        if (s >= 96f && (ring == Ring.READY || ring == Ring.BAD)) drawBadge(canvas, s)
    }

    private fun drawRing(canvas: Canvas, s: Float, c: Float) {
        if (ring == Ring.NONE || ring == Ring.EMPTY) return
        val r = s * 0.47f
        line.strokeWidth = max(1.5f * px, s * 0.03f)
        when (ring) {
            Ring.CHECKING -> {
                if (ringOnly) { track.strokeWidth = line.strokeWidth; canvas.drawCircle(c, c, r, track) }
                box.set(c - r, c - r, c + r, c + r)
                canvas.drawArc(box, -90f + turn, 360f * 0.26f, false, line)
            }
            Ring.AWAY -> {
                canvas.save()
                canvas.rotate(-90f + turn, c, c)
                canvas.drawCircle(c, c, r, away)
                canvas.restore()
            }
            else -> canvas.drawCircle(c, c, r, line)
        }
    }

    /** The tick (ready) or the "!" (file unavailable) on a disc at the circle's lower right, set off by a ring of the page's own dark. */
    private fun drawBadge(canvas: Canvas, s: Float) {
        val d = s * 0.28f
        val cx = s - s * 0.03f - d / 2
        canvas.drawCircle(cx, cx, d / 2 + 1.5f * px, cut)
        canvas.drawCircle(cx, cx, d / 2, badge)
        if (ring == Ring.READY) {
            tick.rewind()
            tick.moveTo(cx - d * 0.2f, cx + d * 0.01f)
            tick.lineTo(cx - d * 0.05f, cx + d * 0.16f)
            tick.lineTo(cx + d * 0.22f, cx - d * 0.15f)
            canvas.drawPath(tick, mark)
        } else {
            val oldSize = ink.textSize; val oldColor = ink.color; val oldAlpha = ink.alpha
            ink.textSize = s * 0.2f; ink.color = 0xFFFFFFFF.toInt()
            canvas.drawText("!", cx, cx - (ink.ascent() + ink.descent()) / 2, ink)
            ink.textSize = oldSize; ink.color = oldColor; ink.alpha = oldAlpha
        }
    }
}

/**
 * The Watch Party corner's overlapping faces. Draw order only (the layout keeps its order): fully ash faces first, then any face
 * with colour in it, so a lit face's edge and ring are never under a grey neighbour's rim. Each group keeps today's order (later
 * on top). Each face is cut where a face drawn after it lies (Cut behind, owner 2026-12-18), so every pixel is covered once and
 * the overlap is the plain colour of the face on top, not two half see-through faces stacked.
 */
internal class FaceStack(context: Context) : LinearLayout(context) {
    init { clipChildren = false; isChildrenDrawingOrderEnabled = true }
    private fun face(j: Int) = getChildAt(j) as RoomFace
    private fun ash(j: Int) = face(j).calm >= 1f
    override fun getChildDrawingOrder(childCount: Int, drawingPosition: Int): Int {
        var ashes = 0
        for (j in 0 until childCount) if (ash(j)) ashes++
        val first = drawingPosition < ashes
        var left = if (first) drawingPosition else drawingPosition - ashes
        for (j in 0 until childCount) if (ash(j) == first && left-- == 0) return j
        return drawingPosition
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); restack() }

    /** Each face's cuts from its two neighbours, after a layout, a fade crossing rest or a ring change: no work otherwise. */
    fun restack() {
        var moved = false
        for (i in 0 until childCount) moved = face(i).coverBy(dx(i, i - 1), over(i, i - 1), dx(i, i + 1), over(i, i + 1)) or moved
        if (moved) invalidate() // the order may have changed too
    }

    private fun dx(i: Int, j: Int) = if (j in 0 until childCount) (getChildAt(j).left - getChildAt(i).left).toFloat() else 0f

    /** How far face [j] reaches over face [i] if it is drawn after it (0 if not): its rim (the background, inset 1 px) less half a
     *  pixel, so the two soft edges overlap and no hairline of the picture shows between them; or the whole view for an away
     *  face, which has no rim and whose dashed ring reaches its edge. */
    private fun over(i: Int, j: Int): Float {
        if (j !in 0 until childCount || (if (ash(i) != ash(j)) !ash(i) else j < i)) return 0f
        val f = face(j)
        return f.width / 2f - if (f.ring == Ring.AWAY) 0f else 1.5f
    }
}

/**
 * A button of the room screens: glass at rest, white with dark words while the remote is on it ([titleAction]'s look).
 * [first] is the screen's main action (the lighter glass Play has). [off] greys it: it can still be reached, and then it
 * is ringed rather than filled, so a button that does nothing never looks pressed.
 */
internal class RoomPill(private val screen: Screen, label: String, private val heightDp: Int, sp: Float, sidePadDp: Int,
                        first: Boolean = false, icon: Int = 0, private val onVideo: Boolean = false) : TextView(screen) {
    var off = false
        set(value) { field = value; look(isFocused && !behindCard()) }
    /** A card's first, safe button: lit while the remote is on another (Exit beside Continue Alone). */
    var first = first
        set(value) { field = value; look(isFocused) }
    /** The player's dock: the panel this button opened is up (the React tray) and has the remote: the row's lit fill. */
    var held = false
        set(value) { if (field != value) { field = value; look(isFocused) } }
    /** The player's Pause (owner 2026-12-18, design/playfocus Option B): a 2 dp ring round its glass at rest. */
    var ring = false
        set(value) { if (field != value) { field = value; look(isFocused) } }
    // [onVideo]: the player's dock over the moving picture, its circles' recipe (the video base under the glass).
    private val glassRest by lazy {
        if (onVideo) android.graphics.drawable.LayerDrawable(arrayOf(screen.rounded(Screen.VIDEO_CONTROL_BASE, heightDp / 2), screen.glass(heightDp / 2)))
        else screen.glass(heightDp / 2)
    }
    private val ringRest by lazy {
        android.graphics.drawable.LayerDrawable(arrayOf(glassRest,
            screen.rounded(0, heightDp / 2).apply { setStroke(screen.dp(2), Screen.TEXT and 0x8CFFFFFF.toInt()) }))
    }
    private val heldRest by lazy { screen.rounded(Screen.ROW_FOCUSED, heightDp / 2).apply { setStroke(screen.dp(1), Screen.GLASS_EDGE) } }
    /** The icon before the words (the dock's), in the words' colour. */
    private var mark: Drawable? = null
    private val litRest by lazy { lit() }
    private val dim by lazy { screen.rounded(0x730E0C0A, heightDp / 2).apply { setStroke(screen.dp(1), Screen.GLASS_EDGE) } }
    private val white by lazy { screen.rounded(HomeStyle.WHITE, heightDp / 2) }
    private val ringed by lazy {
        screen.rounded(0x24FFFFFF, heightDp / 2).apply { setStroke(screen.dp(2), Screen.TEXT) }
    }

    init {
        screen.text(label, sp, bold = true, view = this)
        isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false // the white fill alone shows focus
        gravity = Gravity.CENTER
        maxLines = 1
        minHeight = screen.dp(heightDp)
        setPadding(screen.dp(sidePadDp), 0, screen.dp(sidePadDp), 0)
        onFocusChangeListener = View.OnFocusChangeListener { _, has -> look(has) }
        if (icon != 0) icon(icon)
        look(false)
    }

    /** The icon before the words, 18 dp, 5 dp from them (the player's Pause becoming Play). */
    fun icon(res: Int) {
        mark = screen.getDrawable(res)?.mutate()?.apply { setBounds(0, 0, screen.dp(18), screen.dp(18)); setTint(currentTextColor) }
        setCompoundDrawablesRelative(mark, null, null, null)
        compoundDrawablePadding = screen.dp(5)
    }

    /** On the page while a card is over it (a card's own pills are in its window): drawn at rest whatever has focus. */
    private fun behindCard() = screen.cardUp && rootView === screen.window.decorView

    private fun lit(): Drawable = screen.rounded(Screen.GLASS_HIGHLIGHT, heightDp / 2).apply {
        setStroke(screen.dp(1), Screen.TEXT and 0x8CFFFFFF.toInt())
    }

    /** A card in its own window has the remote: this pill, under it, is not the one OK presses; it keeps the lighter glass, as drawn. */
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (screen !is PlayerActivity || !isFocused) return
        look(hasWindowFocus)
        if (!hasWindowFocus && !off) background = litRest
    }

    private fun look(has: Boolean) {
        background = when { has && off -> ringed; has -> white; off -> dim; held -> heldRest; first -> litRest; ring -> ringRest; else -> glassRest }
        setTextColor(when { off -> Screen.TEXT_2; has -> Screen.BASE; else -> HomeStyle.WHITE })
        mark?.setTint(currentTextColor)
    }
}

/** One of the lobby's six places: the circle, the name, where their file stands, and who they are to you. Bound in place, never rebuilt. */
internal class RoomSeat(private val screen: Screen) : LinearLayout(screen) {
    val face = RoomFace(screen, screen.text("", Screen.SMALL, bold = true).typeface, screen.text("", Screen.SMALL).typeface)
    private val name = screen.text("", Screen.BODY, bold = true, color = HomeStyle.WHITE).apply { setSingleLine(); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
    // One line, centred, 8 px inside the seat's focus plate; a word a little too wide for that ("Checking Source…" on a TV's
    // wider glyphs) is set up to a tenth smaller rather than wrapped; anything longer takes two lines, never cut.
    private val status = screen.text("", Screen.SMALL, color = HomeStyle.WHITE).apply {
        maxLines = 2; gravity = Gravity.CENTER_HORIZONTAL; includeFontPadding = false
    }
    private val statusPx = status.textSize
    private val role = screen.text("", Screen.LABEL_SP, color = Screen.TEXT_2).apply { setSingleLine(); includeFontPadding = false } // after the name
    private val lit = screen.rounded(Screen.ROW_FOCUSED, 10)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false // the focus ring stands off the circle, into the padding
        setPadding(screen.dp(4), screen.dp(9), screen.dp(4), screen.dp(28)) // as tall as with the line Host and You had
        addView(face, LayoutParams(screen.dp(FACE_DP), screen.dp(FACE_DP)))
        addView(screen.nameThenRole(name, role), LayoutParams(-2, -2).apply { topMargin = screen.dp(9) })
        addView(status, LayoutParams(-2, -2).apply { topMargin = screen.dp(3) })
        onFocusChangeListener = View.OnFocusChangeListener { _, has -> background = if (has) lit else null; face.picked = has }
    }

    /** [seat] null: an open place, which the remote passes by. */
    fun bind(seat: Seat?) {
        if (seat == null) {
            face.ring = Ring.EMPTY; face.letter = ""
            name.text = screen.getString(R.string.room_open_seat); name.setTextColor(HomeStyle.WHITE)
            status.text = " "; status.setTextSize(TypedValue.COMPLEX_UNIT_PX, statusPx)
            role.showRole("")
            isFocusable = false
            return
        }
        face.letter = seat.name.take(1).uppercase(); face.color = seat.color; face.ring = seat.status.ring()
        name.text = seat.name; name.setTextColor(HomeStyle.WHITE)
        val word = screen.seatWord(seat)
        val wide = status.paint.measureText(word) * statusPx / status.textSize // at the full size: unchanged, no new layout
        status.setTextSize(TypedValue.COMPLEX_UNIT_PX, statusPx * (screen.dp(WIDTH_DP - 8) / wide).coerceIn(0.9f, 1f))
        status.text = word
        status.setTextColor(when {
            seat.status == SeatStatus.UNAVAILABLE -> HomeStyle.LIST_RED
            else -> HomeStyle.WHITE
        })
        role.showRole(screen.hostYou(seat.host, seat.you))
        isFocusable = !seat.you // your own seat has nothing to open
    }

    companion object {
        const val FACE_DP = 76 // the 152 px circle
        const val WIDTH_DP = 118
    }
}

/** "Host", "You" or both, as they follow a name (design choice E). */
internal fun Screen.hostYou(host: Boolean, you: Boolean) =
    listOfNotNull(getString(R.string.room_host).takeIf { host }, getString(R.string.lbx_you).takeIf { you }).joinToString("  ")

/** [role] small on [name]'s line, after it: a long name gives way, ending in "…", before the role does. */
internal fun Screen.nameThenRole(name: TextView, role: TextView) = LinearLayout(this).apply {
    gravity = Gravity.BOTTOM
    addView(name, LinearLayout.LayoutParams(-2, -2, 1f))
    addView(role, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
}

/** An empty role leaves no gap after the name, which stays centred under its circle. */
internal fun TextView.showRole(words: String) { text = words; visibility = if (words.isEmpty()) View.GONE else View.VISIBLE }

/** What a seat says under the name: where their file stands, or the reconnect clock. */
internal fun Screen.seatWord(seat: Seat) = when {
    seat.status == SeatStatus.RECONNECTING && seat.holdSeconds != null ->
        getString(R.string.room_reconnecting_in, clockText(seat.holdSeconds))
    else -> getString(when (seat.status) {
        SeatStatus.JOINED -> R.string.room_joined
        SeatStatus.CHECKING -> R.string.room_checking_file
        SeatStatus.FILE_READY -> R.string.room_file_ready
        SeatStatus.READY -> R.string.room_ready
        SeatStatus.UNAVAILABLE -> R.string.room_file_unavailable
        SeatStatus.RECONNECTING -> R.string.room_reconnecting
    })
}

/** A [RoomFace] set in this screen's Inter. */
internal fun Screen.roomFace() = RoomFace(this, text("", Screen.SMALL, bold = true).typeface, text("", Screen.SMALL).typeface)

/** "Joining as Alex": a profile's circle, then the label and the name (semibold) as one line, on a glass chip (Join Room, Host a Watch Party!). */
internal fun Screen.nameChip(label: String, profile: Profile): LinearLayout = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    background = glass(Screen.BUTTON_H / 2)
    setPadding(dp(7), 0, dp(14), 0)
    addView(roomFace(), LinearLayout.LayoutParams(dp(22), dp(22)))
    addView(text("", Screen.SMALL * 1.1f).apply {
        includeFontPadding = false; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(CHIP_WORDS_W) // a long name ends in "…"
    }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(7) })
    showName(label, profile)
    minimumHeight = dp(Screen.BUTTON_H)
}

/** [nameChip]'s circle and words for [profile]; [lit]: the remote is on it, dark words on a pill's white. */
private fun LinearLayout.showName(label: String, profile: Profile, lit: Boolean = false) {
    (getChildAt(0) as RoomFace).apply { letter = profile.name.take(1).uppercase(); color = profile.color }
    (getChildAt(1) as TextView).apply {
        text = SpannableString("$label ${profile.name}").apply {
            setSpan(ForegroundColorSpan(if (lit) Screen.FOCUSED_VALUE else HomeStyle.WHITE), 0, label.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            // the name steps forward by weight, not colour
            if (android.os.Build.VERSION.SDK_INT >= 28) setSpan(android.text.style.TypefaceSpan((context as Screen).semiBoldFace), label.length + 1, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setTextColor(if (lit) HomeStyle.BLACK else HomeStyle.WHITE)
    }
}

/** A profile's circle, [sizeDp] square, as a drawable: a [Screen.choose] row's start (its rows are words). */
private fun Screen.faceMark(profile: Profile, sizeDp: Int) = object : Drawable() {
    private val face = roomFace().apply {
        letter = profile.name.take(1).uppercase(); color = profile.color
        layout(0, 0, dp(sizeDp), dp(sizeDp))
    }
    override fun draw(canvas: Canvas) {
        canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        face.draw(canvas)
        canvas.restore()
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}.apply { setBounds(0, 0, dp(sizeDp), dp(sizeDp)) }

/**
 * The host chip's drop-down as drawn: no heading, a solid panel 182 dp wide with 12 dp corners, rows 38 dp high with the
 * profile's circle (22 dp) before the name and the check at the end; the focused row is soft grey (design choice C).
 */
private fun Screen.dropRows(rows: List<TextView>, profiles: List<Profile>) {
    val list = rows.first().parent as LinearLayout
    list.getChildAt(0).visibility = View.GONE // the heading
    list.setPadding(dp(4), dp(4), dp(4), dp(4))
    (list.parent as View).background = rounded(0xFF1E1A16.toInt(), 12).apply { setStroke(dp(1), Screen.GLASS_EDGE) }
    rows.forEachIndexed { i, row ->
        val check = row.compoundDrawablesRelative[2]?.takeIf { row.currentTextColor == Screen.TUNGSTEN } // the profile in use
        val words = if (check != null) Screen.TUNGSTEN else HomeStyle.WHITE // the profile in use stays tungsten
        row.setTextColor(words)
        row.setCompoundDrawablesRelative(faceMark(profiles[i], 22), null, row.compoundDrawablesRelative[2], null)
        row.compoundDrawablePadding = dp(8)
        row.minHeight = dp(38); row.setPadding(dp(8), 0, dp(12), 0)
        row.minWidth = dp(DROP_W - 8); row.maxWidth = dp(DROP_W - 8); row.maxLines = 1; row.ellipsize = TextUtils.TruncateAt.END
        (row.layoutParams as ViewGroup.MarginLayoutParams).setMargins(0, 0, 0, 0)
        val lit = rounded(Screen.ROW_FOCUSED, 8)
        row.setOnFocusChangeListener { _, has -> row.background = if (has) lit else null }
    }
}

private const val DROP_W = 182 // the host drop-down's width, dp
private const val CHIP_WORDS_W = 260 // "Hosting as" and the name, dp, before "…"

/** Who can host: the profiles; in a demo build also a pretend Katie (never saved), so the drop-down shows with one profile. */
private fun Screen.hostProfiles(): List<Profile> {
    val real = Profiles.all(this)
    if (!Updates.mine(this).contains("demo")) return real
    return real + Profile("demo-katie", "Katie", Profiles.COLORS.firstOrNull { c -> real.none { it.color == c } } ?: Profiles.COLORS[1], "")
}

/** Where a view sits on the 1920 x 1080 reference, in its px (the screens were drawn at one dp = two px). */
internal fun Screen.at(x: Int, y: Int, w: Int = -2, h: Int = -2) =
    FrameLayout.LayoutParams(if (w > 0) dp(w / 2) else w, if (h > 0) dp(h / 2) else h, Gravity.TOP or Gravity.START).apply {
        leftMargin = dp(x / 2); topMargin = dp(y / 2)
    }

/**
 * Host a Watch Party!: the card the title page's Watch Together opens first. The chip's name goes on the room ([RoomUi.host]):
 * with more than one profile it is a drop-down of them, under it (the app's own profile stays as it is). Choose a Source goes on
 * to the file list (each TV plays its own copy, matched by length); Cancel, or Back, closes it.
 */
internal fun Screen.hostMovieCard(profile: Profile, chooseFile: () -> Unit) {
    var host = profile
    val label = getString(R.string.room_hosting_as)
    val chip = nameChip(label, host)
    val profiles = hostProfiles()
    // The chevron goes in before the card is measured: the card's window takes its width then, and a chevron added
    // later found no room beside a long name.
    val chevron = ImageView(this).apply { setImageResource(R.drawable.ic_chevron_down) } // a filter pill's
    if (profiles.size >= 2) chip.addView(chevron, LinearLayout.LayoutParams(dp(11), dp(11)).apply { marginStart = dp(6) })
    val card = roomCard(getString(R.string.room_host_movie), under = chip,
        buttons = arrayOf(getString(R.string.room_choose_file) to { RoomUi.host = host; chooseFile() }, getString(R.string.action_cancel) to {}))
    if (profiles.size < 2) return
    // The list covers the buttons but is narrower than their row: they go as it opens (before its first frame), so no ends
    // show beside it, and are back when the card has the remote again.
    val buttons = card.findViewById<View>(chip.nextFocusDownId).parent as View
    chip.viewTreeObserver.addOnWindowFocusChangeListener { has -> if (has) buttons.visibility = View.VISIBLE }
    val rest = chip.background
    val white = rounded(HomeStyle.WHITE, Screen.BUTTON_H / 2)
    fun look(lit: Boolean) {
        chip.background = if (lit) white else rest
        chip.showName(label, host, lit)
        chevron.setColorFilter(if (lit) Screen.FOCUSED_VALUE else HomeStyle.WHITE)
    }
    chip.apply {
        id = View.generateViewId()
        isFocusable = true
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false // the white fill alone shows focus
        nextFocusLeftId = id; nextFocusRightId = id; nextFocusUpId = id
        onFocusChangeListener = View.OnFocusChangeListener { _, has -> look(has) }
        setOnClickListener {
            val at = IntArray(2).also(::getLocationOnScreen)
            val density = resources.displayMetrics.density
            buttons.visibility = View.INVISIBLE
            choose(label, profiles.map { it.name }, checked = profiles.indexOfFirst { it.id == host.id },
                anchorStartDp = (at[0] / density).toInt(), anchorTopDp = ((at[1] + height) / density).toInt() + Screen.DROP,
                shown = { rows -> dropRows(rows, profiles) }) { i ->
                host = profiles[i]; look(isFocused)
                fitCard(card, chip.parent as View) // a longer name widens the card, so the chevron keeps its room
            }
        }
    }
    look(false)
}

/**
 * Faces in place of a name in a sentence ("Waiting for (P)", "(P) Is Back", round 5, owner 2026-12-17): the corner stack's own
 * discs, [boxPx] square, each [stepPx] after the last (the first person underneath), centred on the text's line. Four people or
 * more: the first two, then a white "+N" disc for the rest, so never more than three. In reading order (Arabic: from the right).
 * Everything is made here, once; drawing allocates nothing.
 */
internal class FaceSpan(context: Context, seats: List<Seat>, private val boxPx: Int, private val stepPx: Int, bold: Typeface, plain: Typeface) :
    android.text.style.ReplacementSpan() {
    private val discs = (if (seats.size > 3) seats.take(2) else seats).map { seat ->
        RoomFace(context, bold, plain).apply {
            letter = seat.name.take(1).uppercase(); color = seat.color
            background = android.graphics.drawable.InsetDrawable(android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(RIM)
            }, 1)
            layout(0, 0, boxPx, boxPx)
        }
    }
    private val more = if (seats.size > 3) "+${seats.size - 2}" else null
    private val count = discs.size + (if (more != null) 1 else 0)
    private val rtl = TextUtils.getLayoutDirectionFromLocale(java.util.Locale.getDefault()) == View.LAYOUT_DIRECTION_RTL
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RIM }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = HomeStyle.WHITE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Screen.BASE; typeface = bold; textAlign = Paint.Align.CENTER; textSize = boxPx * 0.34f }

    private val width get() = boxPx + stepPx * (count - 1)

    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) { // the line as tall as the box, centred where the words are
            val mid = (paint.ascent() + paint.descent()) / 2
            val top = (mid - boxPx / 2f).toInt()
            val bottom = top + boxPx
            fm.ascent = minOf(fm.ascent, top); fm.top = minOf(fm.top, top)
            fm.descent = maxOf(fm.descent, bottom); fm.bottom = maxOf(fm.bottom, bottom)
        }
        return width
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val boxTop = y + (paint.ascent() + paint.descent()) / 2 - boxPx / 2f
        for (k in 0 until count) {
            val left = if (rtl) x + width - boxPx - k * stepPx else x + k * stepPx
            val face = discs.getOrNull(k)
            if (face != null) {
                canvas.save()
                canvas.translate(left, boxTop)
                face.draw(canvas)
                canvas.restore()
            } else { // "+N", today's badge as the last disc
                val c = boxPx / 2f
                canvas.drawCircle(left + c, boxTop + c, c - 1, rim)
                canvas.drawCircle(left + c, boxTop + c, c * 0.85f, white)
                canvas.drawText(more!!, left + c, boxTop + c - (ink.ascent() + ink.descent()) / 2, ink)
            }
        }
    }

    private companion object { const val RIM = 0xB30E0C0A.toInt() } // the corner faces' dark rim
}
