package dev.alder

import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout

/**
 * Movies' and Shows' side Index (rail-pages, rounds 1 and 2): the page's rows ([R]) in groups, on the My Lists rail and
 * Index ([SideIndex]). Continue Watching, Pinned (one pinned row is named after itself), Coming This Week, Genres (or, with
 * Each Genre, every genre row on its own with its glyph) and A24, in the order each group first appears on the page. No
 * counts; a tungsten dot on Continue Watching (new episodes) and Pinned (Notify Me's news).
 *
 * Built once per page, again only when its rows change. The rail lights another icon only when
 * the row changes, and a group opens by showing the sub-rows it already has.
 */
internal class BrowseIndex<R : Any>(private val s: Screen, top0: Int, height: Int,
    private val page: View, private val poster: (R) -> View?) {
    enum class Kind { CONTINUE, PINNED, CALENDAR, GENRE, STUDIO, OTHER }

    class Line<R>(val row: R, val key: String, val name: String, val kind: Kind, val news: Boolean, val source: ListSource?)

    private class Group<R>(val key: String, val glyph: Int, val name: String, val lines: List<Line<R>>, val news: Boolean)

    val side = SideIndex<String, Line<R>>(s, top0, height, browse = true)
    private var ordered = emptyList<Line<R>>()
    private var groups = emptyList<Group<R>>()
    private val groupOf = java.util.IdentityHashMap<R, String>()
    private var signature: String? = null
    private var expanded: String? = null
    private var leftFrom: View? = null
    var litRow: R? = null
        private set
    private var litDone = false
    private var backDown = false
    private var okDown = false
    /** Even a single Genres group opens its rows in the Index. */
    var shown = false
        private set

    /** The page follows the Index to [R] (Up, Down). */
    var follow: (R) -> Unit = {}
    /** OK or Right: the remote goes into [R]'s row. */
    var go: (R) -> Boolean = { false }
    /** Up from the first entry. */
    var toNav: () -> Unit = {}
    /** The Index opened (the remote came in) or closed. */
    var onOpen: (Boolean) -> Unit = {}

    init {
        side.onRowFocus = { r, has -> if (has) focused(r) }
        // Closed, its rows can't take the remote: Up and Down between the page's rows never land in it while it fades.
        side.scroll.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
    }

    fun addTo(parent: FrameLayout) {
        side.addTo(parent)
    }

    /** The page's rows, top to bottom. Rebuilds only when they (or [each]) changed; true if it did. */
    fun update(lines: List<Line<R>>, each: Boolean): Boolean {
        val sig = buildString {
            append(each)
            for (l in lines) append('\u0000').append(l.key).append(':').append(l.kind.ordinal).append(':').append(l.news).append(':').append(System.identityHashCode(l.row))
        }
        if (sig == signature) return false
        signature = sig
        ordered = lines
        val byKey = LinkedHashMap<String, MutableList<Line<R>>>()
        for (l in lines) {
            val g = when (l.kind) {
                Kind.CONTINUE -> "cw"
                Kind.PINNED -> "pin"
                Kind.CALENDAR -> "cal"
                Kind.STUDIO -> "studio"
                Kind.GENRE -> if (each) "g:${l.key}" else "genres"
                Kind.OTHER -> "o:${System.identityHashCode(l.row)}"
            }
            byKey.getOrPut(g) { mutableListOf() } += l
        }
        groups = byKey.map { (k, ls) ->
            val one = ls.size == 1
            val name = when {
                k == "pin" && !one -> s.getString(R.string.mylists_pinned)
                k == "genres" && !one -> s.getString(R.string.side_genres)
                else -> ls[0].name
            }
            Group(k, ls.singleOrNull()?.source?.let(::glyphFor) ?: glyph(k, ls[0]), name, ls, ls.any { it.news })
        }
        groupOf.clear()
        for (g in groups) for (l in g.lines) groupOf[l.row] = g.key
        val focusTag = s.window.decorView.findFocus()?.takeIf { side.inside(it) }?.tag
        side.clear()
        side.buildRail(groups.map { SideIndex.Icon(it.key, it.glyph, it.news) })
        for (g in groups) {
            side.addRow(g.key, null, g.glyph, g.name, "", g.news, sub = false, tag = "bi:${g.key}")
            if (g.lines.size > 1) for (l in g.lines)
                side.addRow(g.key, l, 0, l.name, "", l.news, sub = true, tag = "bi:${g.key}:${l.key}")
                    .view.visibility = if (expanded == g.key) View.VISIBLE else View.GONE
        }
        side.built()
        shown = groups.isNotEmpty()
        side.rail.visibility = if (shown) View.VISIBLE else View.INVISIBLE
        litDone = false
        light(litRow)
        focusTag?.let { t -> side.col.findViewWithTag<View>(t)?.takeIf { it.visibility == View.VISIBLE }?.requestFocus() }
        return true
    }

    /** Measure laid-out cards at the destination of a slide, never on animation frames. */
    fun center(target: Int) {
        if (!shown || side.isOpen || page.height == 0) return
        var first = page.bottom
        var last = page.top
        for (i in ordered.indices) {
            val card = poster(ordered[i].row) ?: continue
            if (card.height == 0) continue
            var top = page.top - target
            var v: View? = card
            while (v != null && v !== page) {
                top += v.top
                v = v.parent as? View
            }
            if (v == null || top + card.height <= page.top) continue
            if (top >= page.bottom) break
            first = minOf(first, maxOf(page.top, top))
            last = maxOf(last, minOf(page.bottom, top + card.height))
        }
        if (last > first) side.center(first, last, page.top, page.bottom)
    }

    private fun glyph(group: String, first: Line<R>) = when (group) {
        "cw" -> R.drawable.ic_rail_continue
        "pin" -> R.drawable.ic_pin
        "cal" -> R.drawable.ic_release_calendar
        "studio" -> R.drawable.ic_rail_studio
        "genres" -> R.drawable.ic_rail_genres
        // An add-on's own row is no genre, so it never wears the Genres icon: AI Search's mic for AI's picks, else a list's layers.
        else -> if (group.startsWith("g:")) genreGlyph(first.key)
            else if (AI.containsMatchIn(first.key)) R.drawable.ic_ai_mic else R.drawable.ic_layers
    }

    /** The rail and the Index mark where the remote is: [row]'s group (nothing from the top bar). Nothing if unchanged. */
    fun light(row: R?) {
        if (litDone && row === litRow) return
        litDone = true
        litRow = row
        val g = row?.let { groupOf[it] }
        side.light(g)
        val rows = side.rows
        var subShown = false
        for (i in 0 until rows.size) { val r = rows[i]; if (r.entry != null && r.entry.row === row && r.view.visibility == View.VISIBLE) subShown = true }
        for (i in 0 until rows.size) {
            val r = rows[i]
            r.soft = if (r.entry != null) r.entry.row === row && row != null else g != null && r.group == g && !subShown
            side.style(r)
        }
    }

    /** One group open at a time (OK on it); its sub-rows were built with it, so this only shows them. */
    private fun expand(key: String?) {
        if (expanded == key) return
        expanded = key
        val rows = side.rows
        for (i in 0 until rows.size) {
            val r = rows[i]
            if (r.entry != null) r.view.visibility = if (r.group == key) View.VISIBLE else View.GONE
        }
        val was = litRow
        litDone = false
        light(was)
    }

    /** Left from [row]'s first poster ([from]): the Index opens on that row, its group open. */
    fun open(from: View, row: R) {
        leftFrom = from
        val g = groupOf[row] ?: return
        if (groups.firstOrNull { it.key == g }?.lines?.size ?: 0 > 1) expand(g)
        litDone = false
        light(row)
        side.scroll.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        side.prepareOpen()
        val target = side.rows.firstOrNull { it.entry?.row === row && it.view.visibility == View.VISIBLE }
            ?: side.rows.firstOrNull { it.entry == null && it.group == g }
        target?.view?.requestFocus()
    }

    /** Opens or closes with the remote coming in or leaving (the page's focus listener). */
    fun focusChanged(now: View?) {
        val on = now != null && side.inside(now)
        if (on == side.isOpen) return
        if (!on) side.scroll.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        side.setOpen(on)
        onOpen(on)
    }

    fun inside(v: View) = side.inside(v)

    private fun focused(r: SideIndex.Row<String, Line<R>>) {
        side.keepVisible(r.view)
        val line = r.entry ?: groups.firstOrNull { it.key == r.group }?.lines?.firstOrNull() ?: return
        follow(line.row)
    }

    /** A key while the remote is in the Index ([f]): all of them stay here. */
    fun key(event: KeyEvent, f: View): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        val rows = side.rows
        var idx = -1
        for (i in 0 until rows.size) if (rows[i].view === f) { idx = i; break }
        if (idx < 0) return false
        val r = rows[idx]
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (down) { if (event.repeatCount == 0) okDown = true; return true }
                if (!okDown) return true
                okDown = false
                val g = groups.firstOrNull { it.key == r.group } ?: return true
                if (r.entry == null && g.lines.size > 1) expand(if (expanded == g.key) null else g.key)
                else into(r)
            }
            KeyEvent.KEYCODE_BACK -> {
                if (down) { if (event.repeatCount == 0) backDown = true; return true }
                if (!backDown) return true
                backDown = false
                val origin = leftFrom?.takeIf { it.isAttachedToWindow && it.visibility == View.VISIBLE }
                if (origin?.requestFocus() != true) into(r)
            }
            KeyEvent.KEYCODE_DPAD_UP -> if (down) {
                var i = idx - 1
                while (i >= 0 && rows[i].view.visibility != View.VISIBLE) i--
                if (i >= 0) rows[i].view.requestFocus() else toNav()
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) {
                var i = idx + 1
                while (i < rows.size && rows[i].view.visibility != View.VISIBLE) i++
                if (i < rows.size) rows[i].view.requestFocus()
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) into(r)
            KeyEvent.KEYCODE_DPAD_LEFT -> {} // nothing: the Index is the page's left edge
            else -> return false
        }
        return true
    }

    /** OK or Right on a row or a plain entry: its row, the Index closes. A group: its first row. */
    private fun into(r: SideIndex.Row<String, Line<R>>) {
        val line = r.entry ?: groups.firstOrNull { it.key == r.group }?.lines?.firstOrNull() ?: return
        go(line.row)
    }

    fun cancel() = side.cancel()

    companion object {
        private val AI = Regex("\\bAI\\b")

        /** Round 2's genre glyphs; Action & Adventure and Sci-Fi & Fantasy share their film twin's. */
        fun genreGlyph(title: String) = when (title) {
            "Action", "Action & Adventure" -> R.drawable.ic_genre_action
            "Comedy" -> R.drawable.ic_genre_comedy
            "Drama" -> R.drawable.ic_genre_drama
            "Thriller" -> R.drawable.ic_genre_thriller
            "Horror" -> R.drawable.ic_genre_horror
            "Science Fiction", "Sci-Fi & Fantasy" -> R.drawable.ic_genre_scifi
            "Animation" -> R.drawable.ic_genre_animation
            "Crime" -> R.drawable.ic_genre_crime
            "Romance" -> R.drawable.ic_genre_romance
            "Documentary" -> R.drawable.ic_genre_documentary
            "Mystery" -> R.drawable.ic_genre_mystery
            "Reality" -> R.drawable.ic_genre_reality
            else -> R.drawable.ic_rail_genres // All Genres, Anime and the rest
        }
    }
}
