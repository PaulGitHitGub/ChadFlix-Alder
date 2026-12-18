package dev.alder

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks

internal fun Format.isBitmapSubtitle(): Boolean {
    // Extraction-time parsing stores the original subtitle MIME type in codecs.
    val mime = if (sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES) codecs?.substringBefore(' ') else sampleMimeType
    return mime == MimeTypes.APPLICATION_PGS || mime == MimeTypes.APPLICATION_VOBSUB || mime == MimeTypes.APPLICATION_DVBSUBS
}

/**
 * Whether these tracks hold a playable [type] track in [language] (a Watch Party guest following its host's). [full]: a subtitle
 * track of forced lines or signs alone doesn't count, as [chooseSubtitle] tells them apart.
 */
internal fun Tracks.has(type: Int, language: String, full: Boolean = false) = groups.any { group ->
    val format = group.getTrackFormat(0)
    group.type == type && group.isTrackSupported(0) && Languages.match(format.language, language) > 0 &&
        !(full && trackRole(audio = false, format.selectionFlags, roleFlags = 0, format.label) == TrackRole.FORCED)
}

/** Choose once at startup. Full dialogue comes before signs, unless the viewer wants foreign lines only. */
internal fun chooseSubtitle(
    embedded: List<Format>, addon: Format?, addonLanguage: String?, language: String,
    rememberedFile: String?, preferAddon: Boolean, forcedOnly: Boolean,
): Format? {
    if (rememberedFile != null) embedded.firstOrNull {
        it.id == rememberedFile && (it.language == null || Languages.same(it.language, language))
    }?.let { return it }
    if (preferAddon && addon != null && Languages.same(addonLanguage, language)) return addon
    fun pick(files: List<Format>, allowAddon: Boolean): Format? {
        for (score in 2 downTo 1) { // exact language before a regional fallback
            val matches = files.filter { Languages.match(it.language, language) == score }
            matches.firstOrNull { !it.isBitmapSubtitle() }?.let { return it }
            if (allowAddon && addon != null && Languages.match(addonLanguage, language) == score) return addon
            matches.firstOrNull()?.let { return it }
        }
        return null
    }
    if (forcedOnly) return pick(embedded.filter { it.selectionFlags and C.SELECTION_FLAG_FORCED != 0 }, allowAddon = false)
    val (signs, dialogue) = embedded.partition { trackRole(audio = false, it.selectionFlags, roleFlags = 0, it.label) == TrackRole.FORCED }
    return pick(dialogue, allowAddon = true) ?: pick(signs, allowAddon = false)
}
