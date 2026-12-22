package dev.alder

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.TabStopSpan
import android.view.View
import java.text.Collator
import kotlin.math.ceil

/** The Showing choice for one AI result rail, applied only to its loaded provider results. */
internal class AiRowFilters {
    enum class Order(val label: Int) {
        AI(R.string.ai_row_order), NEWEST(R.string.discover_sort_new), IMDB(R.string.discover_sort_top),
    }

    data class Choice(val genre: String? = null, val year: String? = null, val order: Order = Order.AI)

    var choice = defaultChoice
    val active: Boolean get() = choice != defaultChoice

    fun apply(items: List<Meta>): List<Meta> {
        if (!active) return items
        val (genre, year, order) = choice
        val matching = if (genre == null && year == null) items else items.filter { item ->
            (genre == null || item.genres.any { genreLabel(it).equals(genre, ignoreCase = true) }) &&
                (year == null || releaseYear(item) == year)
        }
        // Both stable sorts put missing values last and keep provider order within ties.
        return when (order) {
            Order.AI -> matching
            Order.NEWEST -> matching.sortedByDescending(::releaseYear)
            Order.IMDB -> matching.sortedByDescending {
                it.rating?.trim()?.toDoubleOrNull()?.takeIf { score -> score in 1.0..10.0 }
            }
        }
    }

    fun show(screen: SearchActivity, items: List<Meta>, anchor: View, changed: () -> Unit) {
        val kind = when (val type = items.firstOrNull()?.type ?: return) {
            "movie" -> screen.getString(R.string.tab_movies)
            "series" -> screen.getString(R.string.tab_shows)
            else -> typeTabName(screen, type)
        }
        val all = screen.getString(R.string.filter_all)
        val canonical = (HomeStyle.genres(true) + HomeStyle.genres(false)).map { it.second }
        fun genreName(genre: String): String =
            HomeStyle.genreName(screen, canonical.firstOrNull { genreLabel(it).equals(genre, true) } ?: genre)
        @Suppress("DEPRECATION")
        val collator = Collator.getInstance(screen.resources.configuration.locale)
        val genres = items.flatMap { it.genres }.map(::genreLabel)
            .filter { it.isNotBlank() && !it.equals("All", true) }.distinctBy { it.lowercase() }
            .sortedWith { a, b -> collator.compare(genreName(a), genreName(b)) }
        val years = items.mapNotNull(::releaseYear).distinct().sortedDescending()

        fun update(next: Choice) {
            if (choice == next) return
            choice = next
            changed()
        }

        fun menu(focus: Int? = null) {
            val facets = listOf(
                Facet(R.string.discover_genre, genres, choice.genre, ::genreName) { choice.copy(genre = it) },
                Facet(R.string.discover_year, years, choice.year, { it }) { choice.copy(year = it) },
            ).filter { it.options.isNotEmpty() || it.selected != null }
            fun submenu(line: Int) {
                val facet = facets[line]
                val options = listOf(null) + facet.options
                val back = { menu(line) }
                screen.choose(HomeStyle.detailTitle(kind, screen.getString(facet.label), Screen.TEXT_3), options.map { it?.let(facet.display) ?: all },
                    checked = options.indexOf(facet.selected).coerceAtLeast(0), boxed = options.indices,
                    left = back, back = back,
                    shown = { rows -> rows.forEach { it.minimumWidth = screen.dp(MENU_WIDTH) } }) { i ->
                    update(facet.select(options[i]))
                    back()
                }
            }

            val sorts = Order.entries
            val sortRows = facets.size until facets.size + sorts.size
            val labels = facets.map { screen.getString(it.label) } +
                sorts.map { screen.getString(it.label) } +
                listOfNotNull(screen.getString(R.string.action_reset).takeIf { active })
            val checked = facets.size + choice.order.ordinal
            screen.choose(HomeStyle.detailTitle(kind, screen.getString(R.string.showing), Screen.TEXT_3), labels,
                checked = checked, focus = focus ?: checked, boxed = sortRows, left = {},
                right = { i -> if (i in facets.indices) ({ submenu(i) }) else null },
                shown = { rows ->
                    rows.forEach { it.minimumWidth = screen.dp(MENU_WIDTH) }
                    facets.forEachIndexed { i, facet ->
                        val row = rows[i]
                        val caption = row.text.toString()
                        val value = facet.selected?.let(facet.display) ?: all
                        val chevron = screen.getDrawable(R.drawable.ic_chevron_end)?.mutate()?.apply {
                            setTint(Screen.TEXT_2)
                            setBounds(0, 0, screen.dp(12), screen.dp(12))
                        }
                        row.setCompoundDrawablesRelative(null, null, chevron, null)
                        row.compoundDrawablePadding = screen.dp(8)
                        // Relative drawables may not resolve until the dialog attaches.
                        val end = chevron?.let { it.bounds.width() + row.compoundDrawablePadding } ?: 0
                        val textWidth = row.minimumWidth - row.paddingLeft - row.paddingRight - end
                        val tab = textWidth - ceil(row.paint.measureText(value)).toInt()
                        val fits = tab >= row.paint.measureText(caption) + screen.dp(8)
                        val gap = if (fits) "\t" else "   "
                        row.text = SpannableString(caption + gap + value).apply {
                            if (fits) setSpan(TabStopSpan.Standard(tab), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            setSpan(ForegroundColorSpan(Screen.TEXT_2), caption.length + gap.length, length,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    }
                }) { i ->
                when (i) {
                    in facets.indices -> submenu(i)
                    in sortRows -> update(choice.copy(order = sorts[i - facets.size]))
                    else -> update(defaultChoice)
                }
            }
        }

        anchor.requestFocus()
        menu()
    }

    private data class Facet(
        val label: Int,
        val options: List<String>,
        val selected: String?,
        val display: (String) -> String,
        val select: (String?) -> Choice,
    )

    private companion object {
        const val MENU_WIDTH = 200
        val defaultChoice = Choice()
        val yearPattern = Regex("""([1-9]\d{3})(?:\s*[-–—]\s*(?:[1-9]\d{3})?)?""")
        fun releaseYear(item: Meta): String? =
            item.year?.trim()?.let(yearPattern::matchEntire)?.groupValues?.get(1)
    }
}
