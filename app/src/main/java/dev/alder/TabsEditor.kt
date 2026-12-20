package dev.alder

import android.animation.ValueAnimator
import android.content.Context

/** Default visibility for a tab id in [tabsFor]: single source of truth shared with [Settings.tabShown]. */
internal fun defaultTabShown(id: String): Boolean =
    id != "discover" && id != "live" && !id.startsWith("type:")

internal fun barTabVisible(id: String, shown: Boolean, openTab: String, startTab: String): Boolean =
    shown || id == openTab || (id == "home" && startTab == "home")

/** Which tab Home actually opens on, matching MainActivity's fallback to Home when [startTab] is hidden. */
internal fun effectiveStartTab(startTab: String, shown: List<String>): String =
    if (startTab == "home" || startTab !in shown) "home" else startTab

/**
 * Pick up / move / drop / Back-cancel over one ordered list: the Tabs editor's top bar and Customize Home's On rows.
 * [focusedBarIndex] is the carried item while [moving]; Back ([cancelMove]) restores the pre-pickup order and index.
 */
internal open class PickUpOrder(initialShown: List<String>) {
    val shown: MutableList<String> = initialShown.toMutableList()

    var moving: Boolean = false
        private set
    var focusedBarIndex: Int = 0

    private var preMoveOrder: List<String>? = null
    private var preMoveIndex: Int = 0

    /** Enter moving state for the item at [index]. */
    fun pickUp(index: Int): Boolean {
        if (index !in shown.indices) return false
        focusedBarIndex = index
        preMoveOrder = shown.toList()
        preMoveIndex = index
        moving = true
        return true
    }

    /** Swap the picked-up item by [step] (-1 left/up, +1 right/down). Returns true if it moved. */
    fun move(step: Int): Boolean {
        if (!moving) return false
        val from = focusedBarIndex
        val to = from + step
        if (from !in shown.indices || to !in shown.indices) return false
        shown[from] = shown[to].also { shown[to] = shown[from] }
        focusedBarIndex = to
        return true
    }

    /** Drop the picked-up item at its current position, keeping the new order. */
    fun drop(): Boolean {
        if (!moving) return false
        moving = false
        preMoveOrder = null
        return true
    }

    /** Cancel an in-progress move (Back), restoring the pre-pickup order and index. */
    fun cancelMove(): Boolean {
        if (!moving) return false
        preMoveOrder?.let { saved ->
            shown.clear()
            shown.addAll(saved)
        }
        focusedBarIndex = preMoveIndex.coerceIn(0, (shown.lastIndex).coerceAtLeast(0))
        moving = false
        preMoveOrder = null
        return true
    }
}

/**
 * The pick-up look shared by the Tabs editor and Customize Home's rows: one float, 0 resting to 1 carried, eased over
 * [Screen.FOCUS_MS] from wherever it is, instant when animations are off. [look] only sets alpha and scale.
 */
internal class PickUpLift(private val look: Look) {
    fun interface Look { fun show(f: Float) }

    var fraction = 0f
        private set
    private var anim: ValueAnimator? = null

    /** Show [f] now (a running animation carries on from it). */
    fun show(f: Float) { fraction = f; look.show(f) }

    fun cancel() { anim?.cancel(); anim = null }

    fun animate(on: Boolean) {
        cancel()
        val target = if (on) 1f else 0f
        if (!animationsOn() || fraction == target) { show(target); return }
        val from = fraction
        anim = ValueAnimator.ofFloat(from, target).apply {
            duration = Screen.FOCUS_MS; interpolator = Screen.EASE_OUT
            addUpdateListener { show(from + (target - from) * it.animatedFraction) } // no boxed value per frame
            start()
        }
    }
}

/**
 * Pure state machine for Settings › Customize Home › Tabs.
 * Holds visible ([shown]) and [hidden] tabs in their current display order, supports
 * pick-up / move / drop / Back-cancel ([PickUpOrder]), hide (locked when 1 tab remains), restore, and reset.
 */
internal class TabsEditorState(
    val available: List<String>,
    initialShown: List<String>,
    initialHidden: List<String>,
) : PickUpOrder(initialShown) {
    val hidden: MutableList<String> = initialHidden.toMutableList()

    var focusedHiddenIndex: Int = 0

    val totalCount: Int get() = shown.size + hidden.size
    val canHide: Boolean get() = shown.size > 1

    /** True when visible tabs and their order match [available]'s defaults from [tabsFor]. */
    fun isDefault(): Boolean = shown == available.filter(::defaultTabShown)

    /** Hide the visible tab at [index]. Refuses when only one visible tab remains. */
    fun hide(index: Int): String? {
        if (moving || !canHide || index !in shown.indices) return null
        val id = shown.removeAt(index)
        hidden.add(0, id)
        focusedBarIndex = index.coerceAtMost((shown.lastIndex).coerceAtLeast(0))
        focusedHiddenIndex = 0
        return id
    }

    /** Restore the hidden tab at [hiddenIndex] to the end of the visible top bar and focus it. */
    fun restore(hiddenIndex: Int): String? {
        if (moving || hiddenIndex !in hidden.indices) return null
        val id = hidden.removeAt(hiddenIndex)
        shown.add(id)
        focusedBarIndex = shown.lastIndex
        focusedHiddenIndex = hiddenIndex.coerceAtMost((hidden.lastIndex).coerceAtLeast(0))
        return id
    }

    /** Restore [available]'s default visibility and order from [tabsFor]. */
    fun resetToDefault() {
        drop()
        shown.clear()
        hidden.clear()
        available.forEach { id ->
            if (defaultTabShown(id)) shown.add(id) else hidden.add(id)
        }
        focusedBarIndex = 0
        focusedHiddenIndex = 0
    }

    /** Combined order for persistence via [Settings.setTabOrder]. */
    fun combinedOrder(): List<String> = shown + hidden

    companion object {
        fun fromSettings(c: Context, available: List<String>): TabsEditorState {
            val ordered = orderTabs(Settings.tabOrder(c), available)
            val (on, off) = ordered.partition { Settings.tabShown(c, it) }
            return TabsEditorState(available, on, off)
        }
    }
}
