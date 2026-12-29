package androidx.activity.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/** Who handles Back (Esc, the mouse's back button): the enabled handler added last. */
object BackDispatcher {
    class Handler(val run: () -> Unit) {
        var enabled = false
    }

    private val handlers = ArrayList<Handler>()

    fun add(handler: Handler) {
        handlers += handler
    }

    fun remove(handler: Handler) {
        handlers -= handler
    }

    /** False when nothing is left to go back from. */
    fun back(): Boolean {
        val handler = handlers.lastOrNull { it.enabled } ?: return false
        handler.run()
        return true
    }
}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {
    val current by rememberUpdatedState(onBack)
    val handler = remember { BackDispatcher.Handler { current() } }
    SideEffect { handler.enabled = enabled }
    DisposableEffect(handler) {
        BackDispatcher.add(handler)
        onDispose { BackDispatcher.remove(handler) }
    }
}
