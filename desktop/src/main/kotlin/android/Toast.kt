@file:Suppress("UNUSED_PARAMETER")

package android.widget

import android.content.Context
import io.github.sreepv43.streamhub.desktop.Messages

class Toast private constructor(private val text: String) {
    fun show() = Messages.show(text)

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1

        fun makeText(context: Context, text: CharSequence, duration: Int) = Toast(text.toString())
    }
}
