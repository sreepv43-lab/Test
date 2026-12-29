@file:Suppress("UNUSED_PARAMETER")

package android.text.format

import android.content.Context
import java.util.Locale

object Formatter {
    /** "4.2 GB" in decimal units, like Android's. */
    fun formatShortFileSize(context: Context, bytes: Long): String {
        var value = bytes.toDouble()
        val units = listOf("B", "kB", "MB", "GB", "TB")
        var unit = 0
        while (value >= 900 && unit < units.lastIndex) {
            value /= 1000
            unit++
        }
        return when {
            unit == 0 -> "$bytes B"
            value < 10 -> "%.1f %s".format(Locale.ROOT, value, units[unit])
            else -> "%.0f %s".format(Locale.ROOT, value, units[unit])
        }
    }
}
