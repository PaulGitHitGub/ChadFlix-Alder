package dev.alder

import android.annotation.TargetApi
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.HardwareRenderer
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.SweepGradient
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.util.Log
import kotlin.concurrent.thread

/**
 * ChadFlix: the first GPU program an app process builds also starts Android's compiler, which on a Shield took 116 to 256 ms
 * against about 17 ms for each one after it. A start with its programs put back ([ProgramCache]) builds none while it opens, so
 * a program that is new in this version paid all of that in the middle of a scroll. So such a start builds one at once, in a
 * picture nobody sees, on Android's drawing thread while the first screen is still being made and nothing needs it yet.
 *
 * It has to be a program the copy does not hold, or Android loads it and the compiler stays off. Every program ever built is
 * in the copy, so each version draws another mix of blends. That is how Android 11 tells programs apart; where a newer one
 * shares a program between blends, a later update starts as it did without this.
 */
internal object GpuCompiler {
    /** Blends that need both of their pictures, so that none is left out. */
    private val blends get() = listOf(BlendMode.SRC_IN, BlendMode.DST_IN, BlendMode.SRC_OUT, BlendMode.DST_OUT, BlendMode.SRC_ATOP, BlendMode.DST_ATOP,
        BlendMode.XOR, BlendMode.SCREEN, BlendMode.OVERLAY, BlendMode.DARKEN, BlendMode.LIGHTEN)
    private const val SIZE = 16

    @TargetApi(30)
    fun start(c: Context) {
        thread(name = "chadflix-gpu") {
            runCatching { draw(c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode.toInt()) }
        }
    }

    internal fun mix(version: Int) = blends.let { all -> version.mod(all.size * all.size).let { all[it / all.size] to all[it % all.size] } }

    @TargetApi(30)
    private fun draw(version: Int) {
        val began = System.nanoTime()
        val size = SIZE.toFloat()
        val (inner, outer) = mix(version)
        val across = LinearGradient(0f, 0f, size, 0f, Color.RED, Color.BLUE, Shader.TileMode.CLAMP)
        val round = RadialGradient(size / 2, size / 2, size, Color.GREEN, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        val about = SweepGradient(size / 2, size / 2, Color.WHITE, Color.TRANSPARENT)
        val paint = Paint().apply { shader = ComposeShader(ComposeShader(across, round, inner), about, outer) }
        val node = RenderNode("chadflix-gpu").apply { setPosition(0, 0, SIZE, SIZE) }
        node.beginRecording().drawRect(0f, 0f, size, size, paint)
        node.endRecording()
        ImageReader.newInstance(SIZE, SIZE, PixelFormat.RGBA_8888, 1, HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE).use { picture ->
            val renderer = HardwareRenderer()
            try {
                renderer.setContentRoot(node)
                renderer.setSurface(picture.surface)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
            } finally {
                renderer.destroy()
            }
        }
        Log.d("Alder", "GPU compiler: ${(System.nanoTime() - began) / 1_000_000} ms")
    }
}
