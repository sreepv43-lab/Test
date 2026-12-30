package io.github.sreepv43.streamhub.media

import io.github.sreepv43.streamhub.download.FileNames
import kotlinx.serialization.Serializable
import java.io.File

/** A place films are looked for: a connected drive, a folder of this device, or a folder the user added. */
data class MediaPlace(
    /** Stays the same whenever the drive is connected. */
    val id: String,
    val label: String,
    val dir: File,
    val removable: Boolean = false,
    val added: Boolean = false,
)

/** A video found on a drive. */
@Serializable
data class MediaFile(
    val path: String,
    val placeId: String,
    /** Folders between the place and the file ("Dune (2021)"), with '/'; "" at its top. */
    val folder: String,
    val sizeBytes: Long,
    val modified: Long,
    /** The only video in its folder. */
    val alone: Boolean = false,
) {
    val name: String get() = path.replace('\\', '/').substringAfterLast('/')
}

/**
 * Looks through one place for films. Runs on its own thread and only lists folders (files are never
 * opened). A drive can stop answering at any time: [progress] shows whether it still moves, and
 * [cancelled] makes it stop at the next folder.
 */
class MediaScan(private val place: MediaPlace, private val now: Long = System.currentTimeMillis()) {
    @Volatile var progress = 0
        private set
    @Volatile var cancelled = false

    /** The films found, or null when the place can't be read. */
    fun run(): List<MediaFile>? {
        val result = ArrayList<MediaFile>()
        val top = place.dir.listFiles() ?: return null
        val waiting = ArrayDeque<Triple<Array<File>, String, Int>>()
        waiting.add(Triple(top, "", 0))
        while (waiting.isNotEmpty() && !cancelled && result.size < MAX_FILES) {
            val (entries, folder, depth) = waiting.removeFirst()
            progress++
            val videos = ArrayList<MediaFile>()
            for (entry in entries) {
                if (cancelled) break
                val name = entry.name
                if (name.startsWith(".") || name.startsWith("$")) continue
                if (FileNames.isVideo(name)) {
                    if (!entry.isFile || SAMPLE.containsMatchIn(name)) continue
                    val size = entry.length()
                    val modified = entry.lastModified()
                    // Short clips aren't films; a file written to just now is still being copied.
                    if (size < (if (place.added) MIN_BYTES_ADDED else MIN_BYTES) || now - modified in 0 until STILL_WRITING_MS) continue
                    videos += MediaFile(entry.path, place.id, folder, size, modified)
                } else if (depth < MAX_DEPTH && name.lowercase() !in SKIPPED) {
                    val below = entry.listFiles() // null for anything that isn't a folder
                    progress++
                    if (below != null) waiting.add(Triple(below, if (folder.isEmpty()) name else "$folder/$name", depth + 1))
                }
            }
            result += if (videos.size == 1) videos.map { it.copy(alone = true) } else videos
        }
        return result.takeUnless { cancelled }
    }

    companion object {
        const val MIN_BYTES = 50L * 1024 * 1024
        const val MIN_BYTES_ADDED = 5L * 1024 * 1024
        private const val MAX_DEPTH = 8
        private const val MAX_FILES = 20_000
        private const val STILL_WRITING_MS = 60_000L
        private val SAMPLE = Regex("(?i)(^|[^a-z])(sample|trailer)([^a-z]|$)")
        /** Never holds films: system and program folders, apps' data, the phone's own camera clips. */
        private val SKIPPED = setOf(
            "system volume information", "recycler", "found.000", "windows", "windows.old", "program files", "program files (x86)",
            "programdata", "appdata", "msocache", "recovery", "node_modules", "steamapps", "steamlibrary",
            "android", "lost.dir", "dcim", "torrent-cache", "extras", "featurettes",
        )
    }
}
