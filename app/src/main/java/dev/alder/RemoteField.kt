package dev.alder

import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.WindowInsets
import android.widget.EditText

/**
 * A text box the remote can leave. The Google TV's keyboard keeps every arrow while a box has the remote, even once Back
 * has closed it, so Down never reached the buttons (New Watchlist, 2026-12-21). With the keyboard closed, the page gets
 * the arrows before it; with it open, they are the keyboard's own.
 */
internal open class RemoteField(context: Context) : EditText(context) {
    /** Before Android 11 there is no telling, so nothing changes there. */
    protected open fun keyboardOpen() = Build.VERSION.SDK_INT < 30 || rootWindowInsets?.isVisible(WindowInsets.Type.ime()) != false

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        val way = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> FOCUS_RIGHT
            else -> return super.onKeyPreIme(keyCode, event)
        }
        if (isInTouchMode || keyboardOpen()) return super.onKeyPreIme(keyCode, event)
        // As Android does after the keyboard: the page's own keys and the cursor first, then the next view that way.
        if (!rootView.dispatchKeyEvent(event) && event.action == KeyEvent.ACTION_DOWN && focusSearch(way)?.requestFocus(way) == true)
            playSoundEffect(SoundEffectConstants.getContantForFocusDirection(way))
        return true
    }
}
