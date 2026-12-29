package android.content

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Preferences kept as one JSON file each. Changes are visible at once and written shortly after
 * from one thread, through a temporary file, keeping the previous version as `.bak` in case the
 * computer loses power while saving.
 */
class SharedPreferences(private val file: File) {
    private val values = LinkedHashMap<String, JsonPrimitive>()
    private val pending = AtomicBoolean(false)

    init {
        val saved = listOf(file, File(file.path + ".bak")).firstNotNullOfOrNull { f ->
            if (f.isFile) runCatching { Json.parseToJsonElement(f.readText()) as JsonObject }.getOrNull() else null
        }
        saved?.forEach { (key, value) -> (value as? JsonPrimitive)?.let { values[key] = it } }
        all += this
    }

    private fun value(key: String) = synchronized(values) { values[key] }

    fun getString(key: String, default: String?): String? = value(key)?.content ?: default
    fun getInt(key: String, default: Int): Int = value(key)?.intOrNull ?: default
    fun getLong(key: String, default: Long): Long = value(key)?.longOrNull ?: default
    fun getFloat(key: String, default: Float): Float = value(key)?.floatOrNull ?: default
    fun getBoolean(key: String, default: Boolean): Boolean = value(key)?.booleanOrNull ?: default
    fun contains(key: String): Boolean = value(key) != null

    fun edit() = Editor()

    inner class Editor {
        private val changes = LinkedHashMap<String, JsonPrimitive?>()

        fun putString(key: String, value: String?) = apply { changes[key] = value?.let { JsonPrimitive(it) } }
        fun putInt(key: String, value: Int) = apply { changes[key] = JsonPrimitive(value) }
        fun putLong(key: String, value: Long) = apply { changes[key] = JsonPrimitive(value) }
        fun putFloat(key: String, value: Float) = apply { changes[key] = JsonPrimitive(value) }
        fun putBoolean(key: String, value: Boolean) = apply { changes[key] = JsonPrimitive(value) }
        fun remove(key: String) = apply { changes[key] = null }
        fun clear() = apply { synchronized(values) { values.keys.forEach { changes[it] = null } } }

        fun apply() {
            synchronized(values) {
                changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            }
            if (pending.compareAndSet(false, true)) writer.schedule({ write() }, WRITE_DELAY_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun write() = synchronized(file) {
        pending.set(false)
        val text = synchronized(values) { JsonObject(LinkedHashMap(values)).toString() }
        runCatching {
            file.parentFile.mkdirs()
            val temporary = File(file.path + ".tmp").apply { writeText(text) }
            if (file.isFile) Files.copy(file.toPath(), File(file.path + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING)
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        Unit
    }

    companion object {
        private const val WRITE_DELAY_MS = 300L
        private val all = java.util.concurrent.CopyOnWriteArrayList<SharedPreferences>()
        private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "preferences").apply { isDaemon = true } }

        /** Writes what hasn't been written yet (when the program closes). */
        fun flushAll() = all.forEach { if (it.pending.get()) it.write() }
    }
}
