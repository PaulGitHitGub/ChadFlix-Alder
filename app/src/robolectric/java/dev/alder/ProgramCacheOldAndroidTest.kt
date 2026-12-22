package dev.alder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/** Android 6 to 9: every screen calls [ProgramCache.start] there too, so setting the class up may not need anything newer. */
class ProgramCacheOldAndroidTest {
    private val newer = setOf("android.graphics.BlendMode", "android.graphics.HardwareRenderer", "android.graphics.RenderNode",
        "android.hardware.HardwareBuffer", "android.app.ApplicationExitInfo")

    private val loaded = mutableSetOf<String>()

    /** The app's two classes afresh, on an Android without the [newer] ones. */
    private val old = object : ClassLoader(javaClass.classLoader) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> = when {
            name.substringBefore('$') in newer -> throw ClassNotFoundException(name)
            name.startsWith("dev.alder.ProgramCache") || name.startsWith("dev.alder.GpuCompiler") -> findLoadedClass(name) ?: run {
                val code = parent.getResourceAsStream(name.replace('.', '/') + ".class")!!.use { it.readBytes() }
                loaded += name
                defineClass(name, code, 0, code.size)
            }
            else -> super.loadClass(name, resolve)
        }
    }

    @Test fun theClassIsSetUpWithoutNewerAndroid() {
        assertThrows(ClassNotFoundException::class.java) { old.loadClass("android.graphics.BlendMode") }
        assertSame(old, Class.forName("dev.alder.ProgramCache", true, old).classLoader)
        assertFalse("dev.alder.GpuCompiler" in loaded) // only a start that put a copy back reaches it
        assertSame(old, Class.forName("dev.alder.GpuCompiler", true, old).classLoader)
    }
}
