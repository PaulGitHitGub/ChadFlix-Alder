package dev.alder

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.LruCache
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// Keep the actual URL for fallback titles and trailer readiness, even when callbacks match the whole variant.
internal data class ImageVariant(val url: String, val widthPx: Int, val look: Images.Look?)

internal interface ImageJob : Runnable { val request: Any }

/** Only the exact tag currently on each card counts, even if another request has the same URL and look. */
internal fun promotePosters(queue: LinkedBlockingDeque<Runnable>, row: Array<ImageVariant?>, selected: Int) {
    if (selected !in row.indices || queue.isEmpty()) return
    val jobs = arrayOfNulls<ImageJob>(row.size)
    for (job in queue) if (job is ImageJob) {
        val request = job.request
        val column = row.indexOfFirst { it === request }
        if (column >= 0) jobs[column] = job
    }
    fun move(column: Int) {
        val job = jobs.getOrNull(column) ?: return
        // A worker may have taken it since the scan. Only reinsert what we removed.
        if (queue.remove(job)) queue.addFirst(job)
    }
    for (distance in maxOf(selected, row.lastIndex - selected) downTo 1) {
        move(selected + distance)
        move(selected - distance)
    }
    move(selected)
}

internal inline fun ifCurrentImage(current: Any?, requested: Any, deliver: () -> Unit) {
    if (current == requested) deliver()
}

internal fun greyPixel(argb: Int): Int {
    // ColorMatrix.setSaturation(0f), leaving the logo's alpha untouched.
    val y = (0.213f * (argb ushr 16 and 255) + 0.715f * (argb ushr 8 and 255) + 0.072f * (argb and 255)).roundToInt()
    return (argb and 0xff000000.toInt()) or (y * 0x010101)
}

/** Posters and backgrounds: downloaded off the main thread, scaled down to the size shown, kept in memory. */
object Images {
    // Hardware bitmaps live in graphics memory, not the Java heap; the heap limit (192 MB on the test TV) only scales
    // the budget to the device, so switching pages shows them from memory. Full-screen art (8 MB a picture at 1080p) has a store of its own: sharing one, a few arts pushed out every poster,
    // so a page seen a moment ago drew blank tiles again. Posters: a quarter (48 MB here, about three pages); art: a
    // sixth (32 MB, the art on screen, the one fading out and the neighbours fetched ahead).
    private class Store(budget: Long) : LruCache<String, Bitmap>(budget.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount

        // A miss can reuse a picture still held by a view. LruCache puts it back under the usual budget.
        private val held = ConcurrentHashMap<String, WeakReference<Bitmap>>()
        override fun create(key: String) = held.remove(key)?.get()

        fun trim() {
            // Pressure can recur during playback, while those same views are still behind the player.
            held.values.removeAll { it.get() == null }
            for ((key, bitmap) in snapshot()) held[key] = WeakReference(bitmap)
            evictAll()
        }

        fun forget(key: String) {
            held.remove(key)
            remove(key)
        }
    }
    // On API 23-25 bitmaps live in the Java heap instead of GPU memory, so halve the cache share there.
    val softwareBitmaps = android.os.Build.VERSION.SDK_INT < 26
    private val cards = Store(Runtime.getRuntime().maxMemory() / if (softwareBitmaps) 8 else 4)
    private val screens = Store(Runtime.getRuntime().maxMemory() / if (softwareBitmaps) 12 else 6)
    private fun cache(widthPx: Int, wide: Boolean = false) = if (wide || widthPx > 1000) screens else cards // wide: ChadFlix's widened cards

    // Drop only cache references. Home and the player can still be drawing these same bitmaps.
    fun trim() {
        cards.trim()
        screens.trim()
    }

    // Reclaim a visible variant before the old row lets go, so a GC during rebuild cannot blank it.
    fun retainForRebuild(view: ImageView, wide: Boolean = false) {
        val tag = view.tag as? ImageVariant ?: return
        cachedBitmap(tag.url, tag.widthPx, tag.look, wide)
    }

    // The wide backdrop replaces the poster in the same view. Keep its exact cache key with it
    // so a later change to the URL or Watched look cannot put it under the wrong variant.
    internal class HeldPoster(private val key: String, private val bitmap: Bitmap) {
        fun restore() {
            if (cards.get(key) == null) cards.put(key, bitmap)
        }
    }

    internal fun holdPoster(url: String, widthPx: Int, look: Look?): HeldPoster? {
        val key = key(url, widthPx, look)
        return cards.get(key)?.let { HeldPoster(key, it) }
    }

    // Home asks only for posters near the screen and lets far ones go, so this pool and cache stay small.
    /** Threads in the card pool: the first this many requests start at once, ahead of the newest-first queue. */
    const val THREADS = 8
    private val pool = newestFirst(THREADS)
    internal fun prioritizeRow(row: Array<ImageVariant?>, selected: Int) =
        promotePosters(pool.queue as LinkedBlockingDeque<Runnable>, row, selected)
    // The picture on screen right now (the full-screen art, a logo) skips the queue of cards loading behind it.
    private val urgentPool = newestFirst(2)
    // Art fetched ahead for where the remote may go next never holds up the cards on screen.
    private val aheadPool = newestFirst(2)
    // ChadFlix: a request for a picture already being fetched only waits for it: it must not hold one of the two urgent
    // threads (the title page asks for its logo again each time its details refresh, which starved the art).
    private val joiners = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread { Process.setThreadPriority(DECODE_PRIORITY); r.run() } }

    /**
     * ChadFlix: one step above THREAD_PRIORITY_BACKGROUND. From BACKGROUND on, Android also gives a thread 40 ms of
     * timer slack, and a decode thread uploads its picture to the GPU while holding the graphics driver's lock: a
     * short timed wait in there then slept up to 40 ms, and the RenderThread waited behind it (a 40 ms frame).
     */
    private const val DECODE_PRIORITY = Process.THREAD_PRIORITY_BACKGROUND - 1

    // ChadFlix: Android drops the GL context it uploads pictures with after a few idle seconds. Making a new one on a
    // Shield stalls drawing for 30-70 ms, so the first move after a rest dropped frames. Screen uploads one pixel every
    // 1.5 s while any screen but the player is in front, which keeps it.
    private val warmPixel by lazy { Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
    fun keepUploaderWarm() {
        // The separate uploader, and its teardown, came in Android 10.
        if (android.os.Build.VERSION.SDK_INT >= 29) joiners.execute { warmPixel.copy(GPU_BITMAP, false)?.recycle() }
    }

    /**
     * The latest request first: after racing along a row, the cards the remote stopped on load before the ones it
     * passed (which mostly turn out stale and are skipped).
     */
    fun newestFirst(threads: Int) = ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS,
        object : LinkedBlockingDeque<Runnable>() { override fun offer(e: Runnable) = offerFirst(e) },
        // Decoding is background work: the four slow cores go to the main thread and RenderThread first.
        { r -> Thread { Process.setThreadPriority(DECODE_PRIORITY); r.run() } })
    private val main = Handler(Looper.getMainLooper())

    // Logos straight from MetaHub (Stremio's image server) by IMDb id, so a card's logo doesn't wait for its details.
    fun logoFor(id: String) = id.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/logo/medium/${it.substringBefore(':')}/img" }

    /**
     * Shows [url] in [into]; [done] runs once it's showing (right away when cached), for fading it in. When [url] is
     * missing or won't load, [orElse] is shown instead (an episode without a working still gets the series' art), or
     * else [failed] runs. [keep] leaves the previous look visible until its replacement arrives.
     */
    fun load(
        url: String?, into: ImageView, widthPx: Int, orElse: String? = null, urgent: Boolean = false, look: Look? = null,
        failed: (() -> Unit)? = null, wide: Boolean = false, tagByVariant: Boolean = false, keep: Boolean = false,
        thenElse: String? = null, // ChadFlix: tried when [orElse] fails too (a card's poster, then MetaHub's, then its art)
        original: Boolean = false, // ChadFlix: the title page's art, TMDB's full-size copy ([sizedImageUrl]); dropped for [orElse]
        // ChadFlix: a poster card's 16:9 art, the last of its chain, is decoded [artWidth] wide (its height covers the card) so the
        // crop isn't stretched; its own key, as every width has.
        art: String? = null, artWidth: Int = 0,
        done: (() -> Unit)? = null,
    ) {
        if (url != null && url == art && artWidth > 0 && artWidth != widthPx) return load(url, into, artWidth, orElse, urgent, look,
            failed, wide, tagByVariant, keep, thenElse, original, done = done)
        if (url == null) {
            if (orElse != null) load(orElse, into, widthPx, orElse = thenElse, look = look, failed = failed, tagByVariant = tagByVariant, keep = keep, art = art, artWidth = artWidth, done = done)
            else { into.tag = null; into.setImageDrawable(null); failed?.invoke() }
            return
        }
        val full = original && widthPx > 1280 && tmdb.containsMatchIn(url)
        val key = key(url, widthPx, look, full)
        // Episodes without a still share the series art, blurred for some and clear for others.
        val tag: Any = if (tagByVariant) ImageVariant(url, widthPx, look) else url
        into.tag = tag
        cache(widthPx, wide).get(key)?.let { into.setImageBitmap(it); done?.invoke(); return }
        // ChadFlix: a picture found missing (404, or not a picture) isn't asked for again while there's another to show.
        if (orElse != null && url in gone) return load(orElse, into, widthPx, orElse = thenElse, look = look, failed = failed, tagByVariant = tagByVariant, keep = keep, art = art, artWidth = artWidth, done = done)
        // ChadFlix: the 1280 px copy already in memory (Home's full-screen art) shows until the original lands.
        val smaller = if (full) cache(widthPx, wide).get(key(url, widthPx, look)) else null
        // done runs again when the original lands; its callers only fade in or refresh, so twice is harmless.
        if (smaller != null) { into.setImageBitmap(smaller); done?.invoke() } else if (!keep) into.setImageDrawable(null)
        (if (inFlight.containsKey(key)) joiners else if (urgent) urgentPool else pool).execute(object : ImageJob {
            override val request get() = tag
            override fun run() {
                if (into.tag != tag) return // the view moved on while this waited
                // An original nobody will see (the page was left) isn't decoded or kept.
                val bitmap = bitmap(url, widthPx, look, wide, full, still = if (full) ({ into.tag == tag && pageOpen(into) }) else null)
                main.post {
                    ifCurrentImage(into.tag, tag) {
                        if (bitmap != null) { into.setImageBitmap(bitmap); done?.invoke() }
                        // ChadFlix: a failed original keeps what's showing and falls back to the 1280 px copy (instant when in memory).
                        else if (full) { if (pageOpen(into)) load(url, into, widthPx, orElse, urgent, look, failed, wide, tagByVariant, keep = true, thenElse = thenElse, done = done) }
                        else if (orElse != null) load(orElse, into, widthPx, orElse = thenElse, look = look, failed = failed, tagByVariant = tagByVariant, keep = keep, art = art, artWidth = artWidth, done = done)
                        else failed?.invoke()
                    }
                }
            }
        })
    }

    /**
     * Fetches [url] into the cache ahead of time, so the next card's art is ready the moment it's focused. [urgent]
     * for the picture about to fill the screen (Home's first title at launch).
     */
    fun prefetch(url: String?, widthPx: Int, urgent: Boolean = false, look: Look? = null, wide: Boolean = false,
                 still: (() -> Boolean)? = null) { // still: ChadFlix, asked again just before the work; false drops it
        val key = key(url ?: return, widthPx, look)
        if (cache(widthPx, wide).get(key) != null || inFlight.containsKey(key) || url in gone) return
        (if (urgent) urgentPool else aheadPool).execute { if (still?.invoke() != false) bitmap(url, widthPx, look, wide) }
    }

    /**
     * Something painted into a picture once, as it's decoded, instead of drawn over it every frame: [paint] gets the
     * picture as decoded (software, [widthPx] wide) and returns what to show. [name] keeps its copies apart from plain ones.
     */
    // fetchPx: ChadFlix, the copy to download when it isn't the decode width (Home's wash downloads the copy the widened
    // card already did, so it comes from the disk cache, then decodes it tiny).
    class Look(val name: String, val fetchPx: Int = 0, val mutable: Boolean = false, val paint: (Bitmap) -> Bitmap)
    val blurred = Look("blurred") { src -> frost(src).also { if (it !== src) src.recycle() } }
    /** ChadFlix: the width the title page decodes its logo at ([trimmedLogo]); Home fetches it ahead at the same size. */
    const val TITLE_LOGO_PX = 1000
    /**
     * ChadFlix: a title logo cropped to its ink (MetaHub logos are 800 x 310 canvases with wide transparent margins), left
     * in software as decoded. Title page and player; Home fetches it ahead after a 400 ms rest on a card, so it must not
     * touch the GPU there: the page that shows it uploads it on its first frame.
     */
    val trimmedLogo = Look("trimmed") { src -> trimToInk(src).also(::markDim) } // its darkness read here, off the main thread
    internal enum class CardLook(grey: Boolean) {
        COLOUR(false), GREY(true);

        val picture = if (grey) Look("grey", mutable = true) { cardBitmap(it, true) } else null
        val logo = Look(if (grey) "card-trimmed-grey" else "card-trimmed", mutable = grey) { src ->
            val cut = trimToInk(src)
            val dark = samplePixels(cut, 48, 16)?.let(::dimInk) == true // judge the original ink, before conversion
            cardBitmap(cut, grey).also { if (dark) darkLogos[it] = true }
        }
    }

    // Convert bounded strips in software, then upload on the same worker as a colour card logo.
    private fun cardBitmap(src: Bitmap, grey: Boolean): Bitmap {
        val out = if (!grey || src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
        if (grey) {
            val w = out.width
            val pixels = IntArray(w * minOf(32, out.height))
            for (y in 0 until out.height step 32) {
                val rows = minOf(32, out.height - y)
                out.getPixels(pixels, 0, w, 0, y, w, rows)
                for (i in 0 until w * rows) pixels[i] = greyPixel(pixels[i])
                out.setPixels(pixels, 0, w, 0, y, w, rows)
            }
        }
        return if (out.config == GPU_BITMAP) out else out.copy(GPU_BITMAP, false)?.also { out.recycle() } ?: out
    }
    private val darkLogos = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Bitmap, Boolean>())
    private fun markDim(logo: Bitmap) { if (samplePixels(logo, 48, 16)?.let(::dimInk) == true) darkLogos[logo] = true }
    /**
     * A [CardLook.logo] or [trimmedLogo] too dim to read ([dimInk]): the white name stands in, on Home's card, the title page and
     * in the player's Info alike.
     */
    fun darkLogo(logo: Bitmap) = darkLogos.containsKey(logo)
    private fun trimToInk(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        // Read a row at a time: one small buffer instead of the whole picture's pixels per logo.
        val box = inkBounds(w, h) { y, row -> src.getPixels(row, 0, w, 0, y, w, 1) }
        // A logo with no visible ink fails (not cached), so the page falls back to the text title.
        if (box == null) { src.recycle(); error("logo has no ink") }
        return if (box[0] == 0 && box[1] == 0 && box[2] == w && box[3] == h) src
            else Bitmap.createBitmap(src, box[0], box[1], box[2] - box[0], box[3] - box[1]).also { if (it !== src) src.recycle() }
    }

    private val inFlight = ConcurrentHashMap<String, FutureTask<Bitmap?>>()

    // ChadFlix: pictures a server said it hasn't got (404, 410, or an answer that isn't a picture). A lost connection or a
    // server's bad day isn't one.
    private val gone = java.util.Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    fun missing(url: String) = url in gone

    /** ChadFlix: [plainPoster] for a saved title's card, unless that picture was found missing this session: then the saved one. */
    fun shownPoster(id: String, url: String?): String? = plainPoster(id, url)?.takeUnless { it != url && it in gone } ?: url

    /** ChadFlix: fetches [url] ahead of the card that will show it, then [done]; [missing] then tells a broken link. */
    fun fetch(url: String, widthPx: Int, done: () -> Unit) = pool.execute { bitmap(url, widthPx); main.post(done) }

    /**
     * The picture at this size: from memory, or downloaded and decoded once however many ask at the same time (a
     * prefetch and then the view it was for wait on the same work instead of doing it twice).
     */
    private fun bitmap(url: String, widthPx: Int, look: Look? = null, wide: Boolean = false, original: Boolean = false,
                       still: (() -> Boolean)? = null): Bitmap? {
        val key = key(url, widthPx, look, original)
        cache(widthPx, wide).get(key)?.let { return it }
        val mine = FutureTask {
            runCatching {
                // ChadFlix: an original (2-3 MB) skips the disk cache so it can't push posters out; its decoded copy stays in memory.
                val bytes = Http.bytes(sizedImageUrl(url, look?.fetchPx?.takeIf { it > 0 } ?: widthPx, original), strict = true, cache = !original)
                if (still?.invoke() == false) return@runCatching null
                // An original is decoded no wider than 1920 px: a 4K UI would make it 33 MB, more than the whole art store.
                val decodePx = if (original) minOf(widthPx, ORIGINAL_MAX_PX) else widthPx
                val picture = if (look == null) decode(bytes, decodePx) else decode(bytes, decodePx, Bitmap.Config.ARGB_8888, look.mutable)
                // A failed original says nothing about the smaller copies Home uses: only those are marked missing.
                if (picture == null && !original) gone.add(url)
                if (look == null) picture else picture?.let(look.paint)
            }.onFailure { if (!original && it is HttpError && (it.code == 404 || it.code == 410)) gone.add(url) }
                .getOrNull()?.also { cache(widthPx, wide).put(key, it) }
        }
        val task = inFlight.putIfAbsent(key, mine) ?: mine
        if (task === mine) try { mine.run() } finally { inFlight.remove(key) }
        return runCatching { task.get() }.getOrNull()
    }

    fun cached(url: String, widthPx: Int, look: Look? = null, wide: Boolean = false) = cache(widthPx, wide).get(key(url, widthPx, look)) != null

    /** ChadFlix: the picture at this size if it's in memory now, else null (nothing is fetched). */
    fun cachedBitmap(url: String, widthPx: Int, look: Look? = null, wide: Boolean = false): Bitmap? = cache(widthPx, wide).get(key(url, widthPx, look))

    /** Exit reads only the encoded copies Details and the player already use. No connection or shared bitmap. */
    internal fun cachedExitArt(url: String, screenWidth: Int, active: () -> Boolean): Bitmap? {
        val width = (screenWidth / 8).coerceAtLeast(1)
        for (address in listOf(sized(url, width), sized(url, screenWidth)).distinct()) {
            if (!active()) return null
            val bytes = runCatching { Http.cachedImage(address) }.getOrNull() ?: continue
            if (!active()) return null
            val src = decode(bytes, width, Bitmap.Config.ARGB_8888) ?: continue
            var blurred: Bitmap? = null
            try {
                if (active()) blurred = frost(src, width, active)
                return blurred
            } finally {
                if (src !== blurred && !src.isRecycled) src.recycle()
            }
        }
        return null
    }

    /** ChadFlix: lets go of a picture fetched ahead that's no longer wanted (views showing it keep it). */
    fun forget(url: String, widthPx: Int, look: Look? = null, wide: Boolean = false) { cache(widthPx, wide).forget(key(url, widthPx, look)) }

    /**
     * [src] frosted for glass, as Plume does it: shrunk to [w] px wide and box-blurred twice. Works on every Android
     * version (RenderEffect needs 12), costs one pass per picture instead of a GPU blur every frame, and the tiny
     * result scales up smooth. Call off the main thread.
     */
    fun frost(src: Bitmap, w: Int = 120): Bitmap = checkNotNull(frost(src, w, null))

    private fun frost(src: Bitmap, w: Int, active: (() -> Boolean)?): Bitmap? {
        val h = maxOf(1, w * src.height / src.width)
        // Hardware bitmaps can't be read back; shrink in two steps, or the result gets grainy.
        val soft = if (src.onGpu()) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val mid = Bitmap.createScaledBitmap(soft, maxOf(w, soft.width / 4), maxOf(h, soft.height / 4), true)
        if (soft !== src && soft !== mid) soft.recycle()
        val small = Bitmap.createScaledBitmap(mid, w, h, true)
        if (mid !== small) mid.recycle()
        var a = IntArray(w * h).also { small.getPixels(it, 0, w, 0, 0, w, h) }
        var b = IntArray(a.size)
        val r = 2
        repeat(2) {
            for (horizontal in listOf(true, false)) {
                if (active?.invoke() == false) {
                    if (small !== src) small.recycle()
                    return null
                }
                val n = if (horizontal) w else h
                val lines = if (horizontal) h else w
                val step = if (horizontal) 1 else w
                val lineStep = if (horizontal) w else 1
                for (l in 0 until lines) for (i in 0 until n) {
                    var red = 0; var green = 0; var blue = 0
                    for (k in -r..r) {
                        val p = a[l * lineStep + (i + k).coerceIn(0, n - 1) * step]
                        red += p shr 16 and 255; green += p shr 8 and 255; blue += p and 255
                    }
                    val c = 2 * r + 1
                    b[l * lineStep + i * step] = (255 shl 24) or (red / c shl 16) or (green / c shl 8) or (blue / c)
                }
                val t = a; a = b; b = t
            }
        }
        val out = if (small.isMutable) small else small.copy(Bitmap.Config.ARGB_8888, true).also { small.recycle() }
        out.setPixels(a, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * MetaHub (Stremio's image server) serves small, medium and large copies, and Stremio's catalogs and library point
     * at the small poster (about 150 px) and medium background (about 1000 px): soft on a TV once stretched. The large
     * copy is asked for instead, and the decode below scales it to the size shown.
     */
    fun sharp(url: String) = sharpImageUrl(url)

    /** The 16:9 art MetaHub keeps for an IMDb title, for places that have no art of their own (Watch Next). */
    fun backgroundFor(id: String) = id.takeIf { it.startsWith("tt") }?.let { "https://images.metahub.space/background/large/${it.substringBefore(':')}/img" }

    fun sized(url: String, widthPx: Int) = sizedImageUrl(url, widthPx)

    /** ChadFlix: [view]'s page is still open: not yet attached on a fast first open counts, a page left (Back) doesn't. */
    private fun pageOpen(view: ImageView) = (view.context as? android.app.Activity)?.let { !it.isFinishing && !it.isDestroyed } ?: view.isAttachedToWindow

    /** ChadFlix: the widest an original is decoded ([load]'s original). */
    private const val ORIGINAL_MAX_PX = 1920

    /** ChadFlix: puts the [widthPx] copy of [url] in the disk cache only (the player's exit blur reads it), no decode. */
    fun warmDisk(url: String, widthPx: Int) = aheadPool.execute { runCatching { Http.bytes(sized(url, widthPx), strict = true) } }

    // One copy per size: a card's small copy must never stand in for the full-screen art (it would be blurry).
    private fun key(url: String, widthPx: Int, look: Look? = null, original: Boolean = false) =
        "$url#$widthPx" + (look?.name?.let { "#$it" } ?: "") + (if (original) "#original" else "")

    private fun decode(bytes: ByteArray, widthPx: Int, config: Bitmap.Config = GPU_BITMAP, mutable: Boolean = false): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= widthPx) sample *= 2
        // Then scaled to exactly the width shown: a card's poster halved from 780 px was still 390 px for a 248 px card,
        // two and a half times the memory.
        val sampled = bounds.outWidth / sample
        // Decoded straight into GPU memory, here in the background. Otherwise the upload happens in the frame that first
        // shows the picture, and that frame drops: the only jank left when moving along a row.
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
            inMutable = mutable // convert a grey card in place, without copying a whole poster or backdrop
            if (sampled > widthPx) { inScaled = true; inDensity = sampled; inTargetDensity = widthPx }
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }
}

/** ChadFlix: the pixels of a [width] x [height] ARGB picture whose alpha is above [threshold], as [left, top, right, bottom] (right and bottom exclusive); null when none. */
internal fun inkBounds(width: Int, height: Int, pixels: IntArray, threshold: Int = 16): IntArray? =
    inkBounds(width, height, threshold) { y, row -> System.arraycopy(pixels, y * width, row, 0, width) }

/** ChadFlix: [inkBounds] reading one row at a time: [row] fills the given buffer with row y. */
internal fun inkBounds(width: Int, height: Int, threshold: Int = 16, row: (y: Int, into: IntArray) -> Unit): IntArray? {
    var left = width; var top = height; var right = -1; var bottom = -1
    val line = IntArray(width)
    for (y in 0 until height) {
        row(y, line)
        for (x in 0 until width) if ((line[x] ushr 24) > threshold) {
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            bottom = y
        }
    }
    return if (right < 0) null else intArrayOf(left, top, right + 1, bottom + 1)
}

/**
 * ChadFlix: the title page logo's size in px for a trimmed picture of [trimW] x [trimH] px. Constant area (132 x 68 dp):
 * height = min(68, sqrt(8976 / aspect)) dp, width capped at 240 dp. Never larger than the picture's own pixels
 * (one source px per device px at most), so it is never upscaled and stays sharp; the aspect ratio is kept.
 */
internal fun logoSizePx(trimW: Int, trimH: Int, density: Float): Pair<Int, Int> {
    val aspect = trimW.toDouble() / trimH
    var hDp = minOf(68.0, Math.sqrt(8976.0 / aspect))
    var wDp = aspect * hDp
    if (wDp > 240.0) { wDp = 240.0; hDp = wDp / aspect }
    val scale = minOf(1.0, trimW / (wDp * density), trimH / (hDp * density))
    val w = minOf(trimW, Math.floor(wDp * density * scale).toInt()).coerceAtLeast(1)
    val h = minOf(trimH, Math.floor(hDp * density * scale).toInt()).coerceAtLeast(1)
    return w to h
}

private val tmdb = Regex("""(image\.tmdb\.org/t/p/)(original|w1280)/""")
private val metahub = Regex("""(images\.metahub\.space/(?:poster|background)/)(small|medium)/""")

internal fun sharpImageUrl(url: String) = url.replace(metahub, "$1large/")

/**
 * ChadFlix: pictures with ratings printed on them, matched from the address's start: RPDB, Top Posters (both its addresses), AIO
 * Ratings and BingeCat's own (its rated designs; its plain choice sends TMDB's and Cinemeta's addresses instead). Ask AI's come from
 * one of these, and a title saved from there kept its picture (owner, .25).
 */
private val ratedPoster = Regex("""^https?://(?:api\.ratingposterdb\.com|api\.top-posters\.com|api\.top-streaming\.stream|(?:api|apiv2)\.aioratings\.com|(?:www\.)?bingecat\.com)/""", RegexOption.IGNORE_CASE)

/**
 * ChadFlix: the poster a saved title's card shows: MetaHub's own (Cinemeta's address for it) in place of a [ratedPoster] for an IMDb
 * title, so every Continue Watching card looks alike. Any other picture, and any title without an IMDb id, keeps what it has. A card
 * that swaps keeps [url] as its fallback, and what's saved from it is [url] too: MetaHub's is only a guess ([Images.shownPoster]).
 */
internal fun plainPoster(id: String, url: String?): String? =
    if (url == null || !ratedPoster.containsMatchIn(url)) url else metahubPoster(id) ?: url

/** ChadFlix: MetaHub's own poster for an IMDb title (Cinemeta's address, fetched as the large copy, [sharpImageUrl]); null for any other id. */
internal fun metahubPoster(id: String): String? =
    id.substringBefore(':').takeIf(imdbMovie::matches)?.let { "https://images.metahub.space/poster/small/$it/img" }

/**
 * TMDB serves every picture in a few widths: a card needs the 780 px copy, full-screen art the 1280 px one (as NuvioTV
 * asks). Not the original for Home: at 2-3 MB and 3840 px it took long to decode on the TV and filled the disk cache, pushing
 * posters out so they downloaded again. ChadFlix: [original] is the title page's art only: TMDB's original, decoded down to
 * the screen's width (at most 1920 px) and kept out of the disk cache ([Images.load]).
 */
internal fun sizedImageUrl(url: String, widthPx: Int, original: Boolean = false) =
    sharpImageUrl(url).replace(tmdb, "$1${if (widthPx <= 780) "w780" else if (original && widthPx > 1280) "original" else "w1280"}/")
