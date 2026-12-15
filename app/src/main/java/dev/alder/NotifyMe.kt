package dev.alder

/** Calendar-only build. Replace with the profile's alert store and list at integration. */
@Suppress("UNUSED_PARAMETER")
internal object NotifyMe {
    fun isSet(id: String) = false
    fun toggle(id: String): Boolean? = null
    fun open(screen: Screen) = android.widget.Toast.makeText(screen, R.string.cal_alert_stub, android.widget.Toast.LENGTH_SHORT).show()
}
