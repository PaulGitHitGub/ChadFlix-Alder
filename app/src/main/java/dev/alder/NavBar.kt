package dev.alder

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.WeakHashMap

/**
 * ChadFlix: the top bar's capsule of tabs. It stays centred while it leaves the bell's place free. Tabs that would run
 * into the bell move it towards the avatar; only when they don't fit between the two do the names' sides and the gaps
 * between tabs close up, all by the same share.
 */
internal class NavBar(context: Context) : LinearLayout(context) {
    // Each tab's own side padding and gap, from its first time in the bar: moving a tab takes it out and puts it back squeezed.
    private val spaced = WeakHashMap<View, Pair<Int, Int>>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val bellPlace get() = dp(44 + 14 + 44) // the gear, the gap and the bell ([Bell])

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        spaced.getOrPut(child) { child.paddingLeft to (child.layoutParams as MarginLayoutParams).marginStart }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) // never squeeze a name onto two lines
        super.onMeasure(any, heightSpec)
        var natural = measuredWidth
        var give = 0 // what the padding and gaps are at their own size
        each { tab, side, gap ->
            val now = (tab.layoutParams as MarginLayoutParams).marginStart
            natural += gap - now + if (side > 0) 2 * (side - tab.paddingLeft) else 0
            give += gap + 2 * side
        }
        val over = natural - (MeasureSpec.getSize(widthSpec) - dp(30) - bellPlace) // the avatar is 30 dp
        val keep = if (over <= 0 || give == 0) 1f else (1f - over.toFloat() / give).coerceAtLeast(0f)
        var changed = false
        each { tab, side, gap ->
            val params = tab.layoutParams as MarginLayoutParams
            val g = (gap * keep).toInt()
            if (params.marginStart != g) { params.marginStart = g; tab.layoutParams = params; changed = true }
            val s = (side * keep).toInt()
            if (side > 0 && tab.paddingLeft != s) { tab.setPadding(s, tab.paddingTop, s, tab.paddingBottom); changed = true }
        }
        if (changed) super.onMeasure(any, heightSpec)
    }

    /** Each tab with its side padding (0 for the icons, which keep their places' width) and its gap. */
    private inline fun each(run: (View, Int, Int) -> Unit) {
        for (i in 0 until childCount) {
            val tab = getChildAt(i)
            val (side, gap) = spaced[tab] ?: continue
            if (tab.visibility != View.GONE) run(tab, if (tab is TextView && tab.text.isNotEmpty()) side else 0, gap)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val bar = parent as View
        if (layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            val over = bar.paddingLeft + bellPlace - left
            if (over > 0) offsetLeftAndRight(over)
        } else {
            val over = right - (bar.width - bar.paddingRight - bellPlace)
            if (over > 0) offsetLeftAndRight(-over)
        }
        super.onLayout(changed, l, t, r, b)
    }
}
