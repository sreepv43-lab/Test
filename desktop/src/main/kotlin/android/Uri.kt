package android.net

import java.io.File
import java.net.URI
import java.net.URLEncoder

class Uri private constructor(private val text: String) {
    val scheme: String? get() = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(text)?.groupValues?.get(1)
    private val parsed: URI? = runCatching { URI(text) }.getOrNull()
    val host: String? get() = parsed?.host
    val path: String? get() = parsed?.path

    /** The file a file:// address names, or null for other addresses. */
    fun toFile(): File? = if (scheme == "file") runCatching { File(URI(text)) }.getOrNull() else null

    override fun toString() = text
    override fun equals(other: Any?) = other is Uri && other.text == text
    override fun hashCode() = text.hashCode()

    companion object {
        fun parse(text: String) = Uri(text)

        fun fromFile(file: File) = Uri(file.absoluteFile.toURI().toString())

        /** Percent-encodes everything except letters, digits and `_-!.~'()*`, like Android's. */
        fun encode(text: String): String = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
            .replace("%21", "!").replace("%27", "'").replace("%28", "(").replace("%29", ")").replace("%7E", "~")
    }
}
