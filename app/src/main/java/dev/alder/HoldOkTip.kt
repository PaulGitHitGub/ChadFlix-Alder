package dev.alder

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

private const val METER_W = 56 // dp
private const val PLOT_OUT_MS = 150L
private const val TIP_IN_MS = 220L

/**
 * ChadFlix: the once-only Hold OK tip in the focused poster's plot box: "Hold OK" beside a bar that fills while OK is
 * held, then what the card's menu offers. It lies over [plot] (same box, in [box]), which comes back when it goes.
 */
internal class HoldOkTip(
    private val screen: Screen, private val box: FrameLayout, private val plot: TextView, actions: List<String>,
) {
    private val fill = View(screen).apply { background = screen.rounded(Screen.TUNGSTEN, 2); pivotX = 0f; scaleX = 0f }
    private val view = LinearLayout(screen).apply {
        orientation = LinearLayout.VERTICAL
        alpha = 0f
        addView(LinearLayout(screen).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(screen.text(screen.getString(R.string.profiles_hold_ok), Screen.BODY, bold = true,
                color = Screen.TUNGSTEN).onArt())
            addView(FrameLayout(screen).apply {
                background = screen.rounded(HomeStyle.TRACK, 2)
                addView(fill, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(screen.dp(METER_W), screen.dp(3)).apply { marginStart = screen.dp(10) })
        }, LinearLayout.LayoutParams(-2, plot.lineHeight)) // the plot's own line, so the second starts where the plot's does
        addView(screen.text("", Screen.BODY, color = HomeStyle.WHITE).onArt().apply { // as the plot it covers
            maxLines = (plot.maxLines - 1).coerceAtLeast(1)
            ellipsize = TextUtils.TruncateAt.END
            text = SpannableStringBuilder().apply {
                actions.forEachIndexed { i, action ->
                    if (i > 0) {
                        append(" · ")
                        setSpan(ForegroundColorSpan(Screen.TEXT_3), length - 2, length - 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    append(action.replace(' ', ' ')) // a line breaks between actions, never inside one
                }
            }
        })
    }

    init {
        box.addView(view, FrameLayout.LayoutParams(plot.maxWidth, plot.height)) // the box's width, however short the plot
        plot.animate().alpha(0f).setDuration(PLOT_OUT_MS).start()
        view.animate().alpha(1f).setDuration(TIP_IN_MS).start()
    }

    /** OK is down: the bar fills in the time a hold takes (at once with animations off). */
    fun hold() {
        fill.animate().scaleX(1f).setDuration(ViewConfiguration.getLongPressTimeout().toLong())
            .setInterpolator(LinearInterpolator()).start()
    }

    /** [fade]: Back and the time running out let the words go softly; a move or the menu takes them at once. */
    fun close(fade: Boolean) {
        fill.animate().cancel()
        view.animate().cancel()
        plot.animate().cancel()
        if (fade) {
            view.animate().alpha(0f).setDuration(TIP_IN_MS).withEndAction { box.removeView(view) }.start()
            plot.animate().alpha(1f).setDuration(PLOT_OUT_MS).start()
        } else {
            box.removeView(view)
            plot.alpha = 1f
        }
    }
}
