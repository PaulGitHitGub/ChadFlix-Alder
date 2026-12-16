package dev.alder

import android.graphics.Bitmap
import android.os.Handler
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.annotation.TargetApi

internal enum class ExitAction { OPEN, LEAVE, RESUME }

internal fun shouldConfirmExit(enabled: Boolean, isTrailer: Boolean, isLive: Boolean) = enabled && !isTrailer && !isLive

internal fun validFilmChapter(durationMs: Long, creditsAtMs: Long) =
    durationMs >= 15 * 60_000L && creditsAtMs in maxOf(durationMs / 2, durationMs - 15 * 60_000L) until durationMs

/** When Back skips the exit prompt. Even a finale uses the Next Episode window. A film's credits
 *  chapter can run longer. Otherwise limit the shortcut to the last five minutes and the film finish window. */
internal fun atCredits(episodic: Boolean, durationMs: Long, positionMs: Long, creditsAtMs: Long) = when {
    episodic -> inUpNextWindow(durationMs, positionMs, creditsAtMs)
    durationMs <= 0 || positionMs !in 0L..durationMs -> false
    validFilmChapter(durationMs, creditsAtMs) -> positionMs >= creditsAtMs
    else -> positionMs >= durationMs - 5 * 60_000L && Library.inFilmCreditsWindow(positionMs, durationMs)
}

/** A missing or uncached still can fall back to the title backdrop. A miss on both keeps the scrim. */
internal fun <T> exitArtwork(still: String?, backdrop: String?, load: (String) -> T?): T? =
    still?.takeIf { it.isNotBlank() }?.let(load)
        ?: backdrop?.takeIf { it.isNotBlank() && it != still }?.let(load)

internal fun exitKeyAction(key: Int, open: Boolean, focusedLabel: Int?): ExitAction? = when (key) {
    KeyEvent.KEYCODE_BACK -> if (open) ExitAction.RESUME else ExitAction.OPEN
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A ->
        when (if (open) focusedLabel else null) {
            R.string.player_yes -> ExitAction.LEAVE
            R.string.report_no -> ExitAction.RESUME
            else -> null
        }
    else -> null
}

/** PixelCopy scales into a small mutable bitmap. The two radius-2 box passes in frost give σ ≈ 2 small pixels. */
@TargetApi(24)
internal fun copyExitFrame(surface: SurfaceView, width: Int, height: Int, main: Handler, done: (Bitmap?) -> Unit) {
    Screen.pool.execute {
        val pixels = runCatching { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (pixels == null) {
            main.post { done(null) }
            return@execute
        }
        try {
            PixelCopy.request(surface, pixels, { result ->
                if (result == PixelCopy.SUCCESS) {
                    Screen.pool.execute {
                        val blurred = runCatching { Images.frost(pixels, width) }.getOrNull()
                        if (blurred !== pixels) pixels.recycle()
                        main.post { done(blurred) }
                    }
                } else {
                    pixels.recycle()
                    done(null)
                }
            }, main)
        } catch (_: RuntimeException) { // the surface can go away between pause and capture
            pixels.recycle()
            main.post { done(null) }
        }
    }
}
