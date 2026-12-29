@file:Suppress("UNUSED_PARAMETER")

package android.content

import java.io.File
import java.io.InputStream

// Desktop stand-ins for the few Android classes the shared StreamHub code uses.

class ActivityNotFoundException(message: String? = null) : RuntimeException(message)

class ContentResolver {
    fun openInputStream(uri: android.net.Uri): InputStream? = uri.toFile()?.inputStream()
}

/** The app: its data folder, preferences, and opening links in other programs. */
open class Context(val dataDir: File) {
    open val applicationContext: Context get() = this
    val filesDir: File = File(dataDir, "files").apply { mkdirs() }
    val cacheDir: File = File(dataDir, "cache").apply { mkdirs() }
    val contentResolver = ContentResolver()
    val packageName = "io.github.sreepv43.streamhub"
    private val preferences = HashMap<String, SharedPreferences>()

    fun getExternalFilesDir(type: String?): File? = null

    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = synchronized(preferences) {
        preferences.getOrPut(name) { SharedPreferences(File(dataDir, "settings/$name.json")) }
    }

    fun <T> getSystemService(service: Class<T>): T? = null

    /** Opens the intent's link with the program Windows uses for it. */
    fun startActivity(intent: Intent) {
        val url = intent.data?.toString() ?: throw ActivityNotFoundException()
        if (intent.type?.startsWith("video/") == true) return openVideo(url)
        if (!io.github.sreepv43.streamhub.desktop.Browser.open(url)) throw ActivityNotFoundException()
    }

    /** Videos go to the computer's own player through a small playlist file (a browser would only download them). */
    private fun openVideo(url: String) {
        val file = android.net.Uri.parse(url).toFile() ?: File(cacheDir, "streamhub.m3u").apply { writeText("#EXTM3U\n$url\n") }
        runCatching { java.awt.Desktop.getDesktop().open(file) }.onFailure { throw ActivityNotFoundException() }
    }

    companion object {
        const val MODE_PRIVATE = 0
    }
}

class Intent(val action: String? = null, var data: android.net.Uri? = null) {
    constructor(context: Context, target: Class<*>) : this(target.name)

    var type: String? = null
        private set

    fun setDataAndType(uri: android.net.Uri, type: String) = apply {
        data = uri
        this.type = type
    }
    fun putExtra(name: String, value: String?) = this
    fun addFlags(flags: Int) = this

    companion object {
        const val ACTION_VIEW = "view"
        const val FLAG_ACTIVITY_NEW_TASK = 0
        const val FLAG_GRANT_READ_URI_PERMISSION = 0

        fun createChooser(intent: Intent, title: String) = intent
    }
}
