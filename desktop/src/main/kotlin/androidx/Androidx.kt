@file:Suppress("UNUSED_PARAMETER")

package androidx.core.content

import android.content.Context
import android.content.Intent

object ContextCompat {
    /** Nothing keeps a desktop program from downloading while its window is open. */
    fun startForegroundService(context: Context, intent: Intent) {}
}
