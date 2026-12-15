package dev.alder

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Design C 6's Release Calendar tile: the calendar mark, the name over two lines with a chevron at its end, then the week's count. */
internal fun MediaCardView.calendarTile(screen: Screen): TextView {
    contentDescription = screen.getString(R.string.cal_title)
    val count = screen.text(R.string.lbx_this_week, 11f, color = Screen.TEXT_3)
    val words = LinearLayout(screen).apply {
        orientation = LinearLayout.VERTICAL
        addView(ImageView(screen).apply { setImageResource(R.drawable.ic_release_calendar) },
            LinearLayout.LayoutParams(screen.dp(18), screen.dp(18)).apply { bottomMargin = screen.dp(16) })
        addView(screen.text(R.string.cal_title, 15f, true, HomeStyle.WHITE).apply {
            maxLines = 2
            setCompoundDrawablesRelative(null, null, screen.getDrawable(R.drawable.ic_chevron_end)?.apply {
                setBounds(0, 0, screen.dp(12), screen.dp(12))
            }, null)
        }, LinearLayout.LayoutParams(-1, -2))
        addView(count, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(6) })
    }
    addView(words, 0, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        setMargins(screen.dp(14), 0, screen.dp(14), screen.dp(23))
    })
    return count
}

internal fun MediaCardView.releaseCaption(screen: Screen, film: ReleaseMovie) {
    // The owner's one style for dated posters (design C 4): "Dec 15" over "Tomorrow" in the corner time's place (no
    // "Digital": owner, a release is a given), the bell at the top left once saved.
    val date = film.day.releaseDate("MMMd")
    val day = film.day.toEpochDay()
    val left = screen.relativeDay(day, localEpochDay()) ?: film.day.releaseDate("EMMMd")
    contentDescription = "${film.meta.name}, $date, $left"
    cornerLines(date, left)
    if (NotifyMe.isSet(film.imdb ?: film.meta.id)) showBellBadge()
}
