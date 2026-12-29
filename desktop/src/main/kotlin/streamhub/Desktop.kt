package io.github.sreepv43.streamhub.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.KeyEvent
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

/** The short messages Android shows as toasts: one at a time at the bottom of the window. */
object Messages {
    data class Message(val text: String, val number: Int)

    var current by mutableStateOf<Message?>(null)
    private var count = 0

    fun show(text: String) = SwingUtilities.invokeLater { current = Message(text, ++count) }
}

object Browser {
    /** Opens [url] in the program the computer uses for it; false when there is none. */
    fun open(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        // Only links; never files or programs an addon might name.
        if (uri.scheme?.lowercase() !in setOf("http", "https", "stremio", "magnet")) return false
        return runCatching { java.awt.Desktop.getDesktop().browse(uri) }.isSuccess
    }
}

/** Counts how often a held key has repeated (Android's key events carry this, AWT's don't). */
object KeyRepeats {
    private val held = HashMap<Int, Int>()

    /** Repeats of the key event being handled now: 0 for a fresh press. */
    var current = 0
        private set

    fun install() = KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher { event ->
        when (event.id) {
            KeyEvent.KEY_PRESSED -> {
                current = held[event.keyCode]?.plus(1) ?: 0
                held[event.keyCode] = current
            }
            KeyEvent.KEY_RELEASED -> {
                held.remove(event.keyCode)
                current = 0
            }
        }
        false
    }
}

/** Lets the person choose a folder; null when cancelled. */
fun pickFolder(title: String): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = title
        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    }
    return if (chooser.showOpenDialog(KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow) == JFileChooser.APPROVE_OPTION) {
        chooser.selectedFile
    } else null
}

/** Windows draws the title bar dark, like the app (ignored where that isn't supported). */
fun darkTitleBar(window: Window) {
    if (!Platform.isWindows()) return
    runCatching {
        val handle = Pointer(Native.getWindowID(window))
        val set = NativeLibrary.getInstance("dwmapi").getFunction("DwmSetWindowAttribute")
        // DWMWA_USE_IMMERSIVE_DARK_MODE is 20, and was 19 before Windows 10 20H1.
        for (attribute in listOf(20, 19)) set.invokeInt(arrayOf(handle, attribute, IntByReference(1), 4))
    }
}

/**
 * Whether [window] has its title bar and border. In full screen Windows can keep them (or bring them
 * back), so they are taken off and put back here. Always false on other systems.
 */
fun hasTitleBar(window: Window): Boolean = Platform.isWindows() && style(window) and WS_CAPTION == WS_CAPTION

fun setTitleBar(window: Window, shown: Boolean) {
    if (!Platform.isWindows() || hasTitleBar(window) == shown) return
    runCatching {
        val handle = Pointer(Native.getWindowID(window))
        val old = style(window)
        val new = if (shown) old or WS_CAPTION or WS_THICKFRAME else old and (WS_CAPTION or WS_THICKFRAME).inv()
        user32("SetWindowLongW").invokeInt(arrayOf(handle, GWL_STYLE, new))
        // Same place, size and order; only the frame is worked out again.
        user32("SetWindowPos").invokeInt(arrayOf(handle, null, 0, 0, 0, 0, SWP_FRAME_ONLY))
    }.onFailure { it.printStackTrace() }
}

private fun style(window: Window) = user32("GetWindowLongW").invokeInt(arrayOf(Pointer(Native.getWindowID(window)), GWL_STYLE))

private fun user32(name: String) = NativeLibrary.getInstance("user32").getFunction(name)

private const val GWL_STYLE = -16
private const val WS_CAPTION = 0x00C00000
private const val WS_THICKFRAME = 0x00040000
private const val SWP_FRAME_ONLY = 0x0037
