package dev.alder

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes

internal fun Format.isBitmapSubtitle(): Boolean {
    // Extraction-time parsing stores the original subtitle MIME type in codecs.
    val mime = if (sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) codecs?.substringBefore(' ') else sampleMimeType
    return mime == MimeTypes.APPLICATION_PGS || mime == MimeTypes.APPLICATION_VOBSUB || mime == MimeTypes.APPLICATION_DVBSUBS
}

internal fun chooseSubtitle(
    embedded: List<Format>, addon: Format?, language: String, rememberedFile: String?, preferAddon: Boolean, forcedOnly: Boolean,
): Format? {
    if (rememberedFile != null) embedded.firstOrNull {
        it.id == rememberedFile && (it.language == null || Languages.same(it.language, language))
    }?.let { return it }
    if (preferAddon && Languages.same(addon?.language, language)) return addon
    fun forced(f: Format) = f.selectionFlags and C.SELECTION_FLAG_FORCED != 0
    for (score in 2 downTo 1) { // exact language before a regional fallback
        val files = embedded.filter { Languages.match(it.language, language) == score && (!forcedOnly || forced(it)) }
        val text = files.filterNot { it.isBitmapSubtitle() }.maxByOrNull { !forced(it) }
        if (text != null) return text
        if (!forcedOnly && Languages.match(addon?.language, language) == score) return addon
        files.maxByOrNull { !forced(it) }?.let { return it }
    }
    return null
}
