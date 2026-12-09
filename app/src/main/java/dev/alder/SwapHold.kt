package dev.alder

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ScrollView

/**
 * ChadFlix (A-004 Home's pages, A-902 Search's results): what's on screen stays until what replaces it is ready, then
 * the two swap in one frame. [content]'s children showing in [host] move as they are into [host]'s overlay (no copy, no
 * layout, never reachable by focus), and [content] fills in hidden underneath. [ready] is asked once a frame, and only
 * while something is held (it must stay cheap: Ints, no allocation); [limitMs] from the first hold of a run the swap
 * happens anyway, and further holds before it never lengthen it. [swapped] runs at every swap with why ("ready",
 * "limit", a caller's own reason, or null when it was dropped for something else).
 */
internal class SwapHold(
    private val host: ScrollView,
    private val content: ViewGroup,
    private val ready: () -> Boolean,
    private val swapped: (reason: String?) -> Unit,
    /** The longest a hold lasts: Home's pages [LIMIT_MS]; Search as long as its rows wait for posters. */
    private val limitMs: Long = LIMIT_MS,
) {
    private var views: List<View>? = null
    private var observer: ViewTreeObserver? = null
    val holding get() = views != null

    private val check = ViewTreeObserver.OnPreDrawListener {
        if (views == null || !ready()) return@OnPreDrawListener true
        swap("ready")
        false // this frame is drawn again at once, the new content laid out
    }
    private val limit = Runnable { swap("limit") }

    /**
     * Keeps what's on screen (or what an earlier hold still keeps: it's what the viewer last saw) and hides [content].
     * Call it before [content] is cleared, and scroll [host] to the top afterwards: each kept view moves by the scroll it
     * had, which puts it back where it was. Null when nothing showed (nothing held); else the views newly held (empty
     * when an earlier hold goes on).
     */
    fun hold(): List<View>? {
        if (views == null) {
            val top = host.scrollY
            val bottom = top + host.height
            val kept = ArrayList<View>()
            for (i in 0 until content.childCount) {
                val v = content.getChildAt(i)
                if (v.visibility == View.VISIBLE && v.bottom > top && v.top < bottom) kept += v
            }
            if (kept.isEmpty()) return null
            val overlay = host.overlay
            kept.forEach(overlay::add)
            views = kept
            host.removeCallbacks(limit)
            host.postDelayed(limit, limitMs)
            observer = host.viewTreeObserver.also { it.addOnPreDrawListener(check) }
            content.alpha = 0f
            return kept
        }
        content.alpha = 0f
        return emptyList()
    }

    /** Something [ready] waits on changed without a redraw of its own: asked again on the next frame. */
    fun poke() {
        if (views != null) host.invalidate()
    }

    /** The held views go and [content] shows, in the same frame; [reason] null: dropped, nothing more to show. */
    fun swap(reason: String?) {
        val held = views ?: return
        views = null
        (observer?.takeIf { it.isAlive } ?: host.viewTreeObserver).removeOnPreDrawListener(check)
        observer = null
        host.removeCallbacks(limit)
        val overlay = host.overlay
        held.forEach(overlay::remove)
        content.alpha = 1f
        swapped(reason)
    }

    companion object {
        /** ms at most what's held stays while what replaces it loads, from the first hold of a run. */
        const val LIMIT_MS = 700L
    }
}
