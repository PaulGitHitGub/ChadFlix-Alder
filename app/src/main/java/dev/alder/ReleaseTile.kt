package dev.alder

import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal fun MediaCardView.calendarTile(screen: Screen): TextView {
    contentDescription = screen.getString(R.string.cal_title)
    val count = screen.text(R.string.lbx_this_week, Screen.SMALL, color = Screen.TEXT_2)
    val words = LinearLayout(screen).apply {
        orientation = LinearLayout.VERTICAL
        addView(ImageView(screen).apply { setImageResource(R.drawable.ic_release_calendar) },
            LinearLayout.LayoutParams(screen.dp(22), screen.dp(22)).apply { bottomMargin = screen.dp(10) })
        addView(screen.text(R.string.cal_title, 15f, true, HomeStyle.WHITE).apply {
            setCompoundDrawablesRelative(null, null, screen.getDrawable(R.drawable.ic_chevron_end)?.apply {
                setBounds(0, 0, screen.dp(12), screen.dp(12))
            }, null)
        })
        addView(count, LinearLayout.LayoutParams(-1, -2).apply { topMargin = screen.dp(5) })
    }
    addView(words, 0, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
        setMargins(screen.dp(12), 0, screen.dp(12), screen.dp(22))
    })
    return count
}

internal fun MediaCardView.releaseCaption(screen: Screen, film: ReleaseMovie) {
    val day = film.day.releaseDate("EMMMd")
    val type = screen.getString(R.string.cal_digital)
    contentDescription = "${film.meta.name}, $day, $type"
    addView(screen.text("$day\n$type", 12f, true, HomeStyle.WHITE).onArt().apply {
        gravity = Gravity.END
        background = screen.rounded(0xb0000000.toInt(), 6)
        setPadding(screen.dp(7), screen.dp(5), screen.dp(7), screen.dp(5))
    }, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END))
    if (NotifyMe.isSet(film.imdb ?: film.meta.id)) showReleaseBell()
}
