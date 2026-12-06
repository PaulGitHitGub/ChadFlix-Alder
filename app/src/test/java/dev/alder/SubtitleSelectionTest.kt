package dev.alder

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.*
import org.junit.Test

class SubtitleSelectionTest {
    private fun track(id: String, mime: String, language: String, original: String? = null, forced: Boolean = false) =
        Format.Builder().setId(id).setSampleMimeType(mime).setCodecs(original)
            .setSelectionFlags(if (forced) C.SELECTION_FLAG_FORCED else 0).build().also {
                // Format.Builder.setLanguage calls Android TextUtils in the local JVM.
                Format::class.java.getField("language").apply { isAccessible = true }.set(it, language)
            }

    private val pgs = track("1", MimeTypes.APPLICATION_MEDIA3_CUES, "spa", MimeTypes.APPLICATION_PGS)
    private val text = track("2", MimeTypes.TEXT_SSA, "es")
    private val addon = track("addon", MimeTypes.TEXT_VTT, "spa")
    private val english = track("3", MimeTypes.APPLICATION_SUBRIP, "eng")

    @Test fun sameLanguageEmbeddedTextThenAddonThenBitmap() {
        assertSame(text, chooseSubtitle(listOf(english, pgs, text), addon, "es", null, false, false))
        assertSame(addon, chooseSubtitle(listOf(english, pgs), addon, "es", null, false, false))
        assertSame(pgs, chooseSubtitle(listOf(english, pgs), english, "es", null, false, false))
        assertNull(chooseSubtitle(listOf(english), null, "es", null, false, false))
    }

    @Test fun viewerCanKeepTheBitmapOrAddonOverEmbeddedText() {
        val files = listOf(pgs, text)
        assertSame(pgs, chooseSubtitle(files, addon, "es", "1", false, false))
        assertSame(addon, chooseSubtitle(files, addon, "es", null, true, false))
        assertSame(text, chooseSubtitle(files, addon, "es", "missing", false, false))
    }

    @Test fun forcedOnlyAndRegionalPreferencesStillApply() {
        val sign = track("4", MimeTypes.APPLICATION_DVBSUBS, "es", forced = true)
        val signText = track("5", MimeTypes.TEXT_VTT, "es", forced = true)
        assertSame(sign, chooseSubtitle(listOf(sign, text), addon, "es", null, false, true))
        assertSame(signText, chooseSubtitle(listOf(sign, signText), addon, "es", null, false, true))
        val brazil = track("6", MimeTypes.APPLICATION_PGS, "pob")
        val portugal = track("7", MimeTypes.TEXT_VTT, "pt")
        assertSame(brazil, chooseSubtitle(listOf(brazil, portugal), null, "pt-BR", null, false, false))
    }

    @Test fun recognizesNativeAndTranscodedBitmapFormats() {
        for (mime in listOf(MimeTypes.APPLICATION_PGS, MimeTypes.APPLICATION_VOBSUB, MimeTypes.APPLICATION_DVBSUBS)) {
            assertTrue(track("1", mime, "en").isBitmapSubtitle())
            assertTrue(track("1", MimeTypes.APPLICATION_MEDIA3_CUES, "en", mime).isBitmapSubtitle())
            assertTrue(track("1", MimeTypes.APPLICATION_MEDIA3_CUES, "en", "$mime codec").isBitmapSubtitle())
        }
        assertFalse(track("1", MimeTypes.APPLICATION_MEDIA3_CUES, "en", MimeTypes.TEXT_SSA).isBitmapSubtitle())
    }
}
