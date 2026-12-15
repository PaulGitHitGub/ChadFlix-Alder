package dev.alder

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.ShapeDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

/** Main thread. The calendar uses only isSet(id) and toggle(id), with a canonical movie ID. */
internal object NotifyMe {
    var screen: Screen? = null
    @Volatile private var cached: NotifyStore? = null
    val tracking get() = cached?.list?.films?.isNotEmpty() == true
    private var notice: View? = null

    fun store(s: Screen, key: String = Settings.profileKey(s, NOTIFY_KEY)): NotifyStore {
        val existing = cached
        val prefs = s.getSharedPreferences("settings", 0)
        if (existing != null && existing.prefs === prefs && existing.key == key && existing.current()) return existing
        return NotifyStore(prefs, key).also { cached = it }
    }

    fun leave(s: Screen) {
        if (screen !== s) return
        screen = null
        if (cached != null) NotifyChecks.cancel()
        notice?.let { (it.parent as? FrameLayout)?.removeView(it) }
        notice = null
    }

    fun isSet(id: String): Boolean {
        val s = screen ?: return false
        val selected = s.notifyStore?.takeIf { it.current() } ?: store(s).also { s.notifyStore = it }
        return selected.list?.find(id) != null
    }
    fun toggle(id: String): Boolean {
        screen?.notifyAction(WatchTitle(id, "movie", id, null, null))
        return isSet(id)
    }

    fun open(screen: Screen) = screen.startActivity(Intent(screen, MainActivity::class.java).putExtra("page", "My Alder")
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))

    fun show(s: Screen, card: View) {
        val host = s.findViewById<FrameLayout>(android.R.id.content)
        notice?.let { host.removeView(it) }
        notice = card
        host.addView(card, FrameLayout.LayoutParams(s.dp(278), -2, Gravity.TOP or Gravity.END).apply {
            topMargin = s.dp(56); marginEnd = s.dp(36)
        })
        card.postDelayed({ if (notice === card) { host.removeView(card); notice = null } }, 6_000)
    }
}

internal fun Screen.notifyToast(words: Int) = Toast.makeText(this, words, Toast.LENGTH_SHORT).show()

internal fun Screen.notifyDate(f: NotifyFilm): String = f.day?.let {
    DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(localMidnight(it)))
} ?: getString(R.string.notify_unknown)

internal fun Screen.notifyLast(f: NotifyFilm) =
    getString(R.string.notify_last, DateFormat.getDateInstance(DateFormat.SHORT).format(Date(f.checked)))

internal fun Screen.notifyStatus(f: NotifyFilm): String = getString(when {
    f.needsId -> R.string.notify_match
    f.incomplete -> R.string.notify_incomplete
    f.ready && (f.attempt == 0L || System.currentTimeMillis() - f.match >= CinemaOnly.DAY_MS) -> R.string.notify_confirm
    f.ready -> R.string.notify_watch
    else -> R.string.notify_wait
})

internal fun Screen.notifyAction(title: WatchTitle, play: (() -> Unit)? = null) {
    val store = NotifyMe.store(this)
    val list = store.list ?: return notifyToast(R.string.notify_storage)
    val old = list.find(title.id)
    val label = getString(R.string.notify_me)
    fun update(next: NotifyList): Boolean {
        if (store !== NotifyMe.store(this) || !resumedNow || !store.write(next)) {
            notifyToast(R.string.notify_storage)
            return false
        }
        notifyChanged()
        return true
    }
    if (old == null) {
        val film = NotifyFilm.from(title, System.currentTimeMillis()) ?: return notifyToast(R.string.notify_match)
        fun add() {
            val latest = store.list ?: return
            if (latest.find(film.id) == null && update(latest.copy(films = latest.films + film))) {
                Toast.makeText(this, getString(R.string.added_to_liked_list, label), Toast.LENGTH_SHORT).show()
                if (this !is MainActivity) NotifyChecks.start(this, film.id)
            }
        }
        if (list.films.isNotEmpty() || list.batch != 0L) add()
        else choose(label, listOf(label, getString(R.string.action_cancel)), getString(R.string.notify_privacy)) { if (it == 0) add() }
        return
    }
    val remove = getString(R.string.remove_from_list, label)
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    if (play != null && old.ready) actions += getString(R.string.action_play) to play
    if (this !is DetailsActivity && !old.needsId) actions += getString(R.string.notify_open) to {
        startActivity(homeDetailsIntent("movie", old.id, old.name, old.poster, null, null, null))
    }
    actions += getString(R.string.notify_check) to { NotifyChecks.start(this, old.id) }
    if (old.alerted && !old.ready) actions += getString(R.string.notify_again) to {
        val latest = store.list!!
        latest.find(old.id)?.takeUnless { it.ready }?.let {
            if (update(latest.replace(it, it.copy(alerted = false)))) notifyToast(R.string.notify_on)
        }
    }
    if (this !is MainActivity) actions += getString(R.string.tab_my_list) + Screen.DOT + label to {
        NotifyMe.open(this)
    }
    if (!old.needsId) actions += getString(R.string.add_to_a_watchlist) to { saveToWatchlist(title) }
    actions += remove to {
        choose(remove, listOf(getString(R.string.action_cancel), remove), old.name) {
            if (it == 1) {
                NotifyChecks.cancel()
                val latest = store.list!!
                val f = latest.find(old.id)
                if (f != null && f.added == old.added && update(latest.replace(f, null)))
                    Toast.makeText(this, getString(R.string.removed_from_liked_list, label), Toast.LENGTH_SHORT).show()
            }
        }
    }
    val checked = old.checked.takeIf { it > 0 }?.let {
        getString(R.string.notify_last, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)))
    }
    val note = listOfNotNull(notifyStatus(old), old.source ?: notifyDate(old), checked,
        getString(R.string.notify_help).takeIf { old.incomplete || old.needsId }).joinToString("\n")
    choose(old.name, actions.map { it.first }, note) { actions[it].second() }
}

internal fun Screen.nowWatchable(films: List<NotifyFilm>) {
    val f = films.first()
    val banner = LinearLayout(this).apply {
        background = rounded(0xff181512.toInt(), 10)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(9), dp(8), dp(9), dp(8))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        isFocusable = false
        if (f.poster != null) addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            Images.load(f.poster, this, dp(36))
        }, LinearLayout.LayoutParams(dp(36), dp(54)).apply { marginEnd = dp(9) })
    }
    val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun line(value: String, size: Float, color: Int) = words.addView(text(value, size, true, color).apply {
        setSingleLine(); ellipsize = TextUtils.TruncateAt.END
    })
    val heading = getString(R.string.notify_now).uppercase(java.util.Locale.getDefault())
    line("●  $heading", 10f, HomeStyle.LIST_RED)
    line(f.name, Screen.BODY, Screen.TEXT)
    f.source?.let { line(it, 11f, Screen.TUNGSTEN) }
    val more = if (films.size == 1) "" else "  +${films.size - 1}"
    line(getString(R.string.tab_my_list) + " › " + getString(R.string.notify_me) + more, 10f, Screen.TEXT_2)
    banner.addView(words, -1, -2)
    NotifyMe.show(this, banner)
}

internal fun Screen.notifyBadge(tab: TextView, count: Int) {
    val label = FriendsBadge.label(count)
    val badge = if (count <= 0) null else object : ShapeDrawable() {
        val radius = dp(8).toFloat()
        init {
            paint.textSize = tab.textSize * 0.8f
            paint.typeface = semiBoldFace
            paint.textAlign = Paint.Align.CENTER
            setBounds(0, 0, maxOf(dp(16), paint.measureText(label).toInt() + dp(8)), dp(16))
        }
        override fun draw(canvas: Canvas) {
            paint.color = HomeStyle.LIST_RED
            canvas.drawRoundRect(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat(), radius, radius, paint)
            paint.color = HomeStyle.BLACK
            canvas.drawText(label, bounds.exactCenterX(), radius - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }
    tab.contentDescription = if (count > 0) "${tab.text}, ${getString(R.string.lbx_new_count, count)}" else null
    tab.setCompoundDrawablesRelative(null, null, badge, null)
}
