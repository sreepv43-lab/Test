package io.github.sreepv43.streamhub.server

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Everything playable on the server: finished downloads (with the catalogue ids they were downloaded
 * for), plus videos found in the storage folders (e.g. copied there earlier), identified from their
 * file names. The scan runs in the background and is kept in library.json, so asking is instant.
 */
class Library(
    private val dataDir: File,
    private val storages: () -> List<StorageDef>,
    private val jobs: () -> List<Job>,
    private val minVideoBytes: Long = MIN_VIDEO_BYTES,
    /** A film is being watched: checking files waits, it would slow the drive down. */
    private val watching: () -> Boolean = { false },
) {
    private val file = File(dataDir, "library.json")
    private var scanned: List<ScannedFile> = load()
    private val checksFile = File(dataDir, "checks.json")
    private var checks: Map<String, FileCheck> =
        readSaved(checksFile) { ServerJson.decodeFromString(MapSerializer(String.serializer(), FileCheck.serializer()), it) }.orEmpty()
    private val scanner = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "library-scan").apply { isDaemon = true } }

    fun start() {
        scanner.scheduleWithFixedDelay({ runCatching { scan() } }, 0, SCAN_EVERY_MINUTES, TimeUnit.MINUTES)
    }

    fun stop() {
        scanner.shutdownNow()
    }

    /** Asks for a scan now (in the background). */
    fun requestScan() {
        scanner.execute { runCatching { scan() } }
    }

    fun items(): List<LibraryItem> {
        val all = storages()
        fun label(storageId: String) = all.firstOrNull { it.id == storageId }?.label ?: "Server"
        fun available(storageId: String, path: String) =
            all.firstOrNull { it.id == storageId }?.let(Storages::isAvailable) == true && File(path).isFile
        // (A file being completed again is a download for now, not a film.)
        val busy = jobs().filter { it.state != JobState.COMPLETED }.mapNotNull { it.filePath }.toSet()
        val downloads = jobs().filter { it.state == JobState.COMPLETED && it.filePath != null }.map { job ->
            LibraryItem(
                id = job.id,
                title = job.title,
                fileName = job.fileName ?: File(job.filePath!!).name,
                sizeBytes = job.totalBytes,
                metaId = job.metaId,
                type = job.type,
                videoId = job.videoId,
                media = job.media,
                storageLabel = label(job.storageId),
                available = available(job.storageId, job.filePath!!),
                fromDownload = true,
                storageId = job.storageId,
                folder = folderIn(job.storageId, job.filePath!!),
                incomplete = isIncomplete(File(job.filePath!!)),
            )
        }
        val found = synchronized(this) { scanned }.filter { it.path !in busy }.map { f ->
            LibraryItem(
                id = f.id,
                title = f.parsedTitle ?: File(f.path).nameWithoutExtension,
                fileName = File(f.path).name,
                sizeBytes = f.sizeBytes,
                parsedTitle = f.parsedTitle,
                year = f.year,
                season = f.season,
                episode = f.episode,
                media = f.media,
                storageLabel = label(f.storageId),
                available = available(f.storageId, f.path),
                fromDownload = false,
                storageId = f.storageId,
                folder = folderIn(f.storageId, f.path),
                incomplete = isIncomplete(File(f.path)),
            )
        }
        return downloads + found
    }

    /** What the last check of [file] found, as long as the file hasn't changed since. */
    private fun isIncomplete(file: File): Boolean {
        val check = synchronized(this) { checks[file.path] } ?: return false
        return check.incomplete && check.sizeBytes == file.length() && check.modified == file.lastModified()
    }

    /** Checks the file behind [id] now (someone couldn't play it); true when parts are missing. */
    fun checkNow(id: String): Boolean {
        val file = fileFor(id) ?: return false
        return check(file) { true } == true
    }

    private fun check(file: File, goOn: () -> Boolean): Boolean? {
        val size = file.length()
        val modified = file.lastModified()
        val incomplete = GapCheck.hasGaps(file, goOn) ?: return null
        synchronized(this) { checks = checks + (file.path to FileCheck(size, modified, incomplete)) }
        val text = ServerJson.encodeToString(MapSerializer(String.serializer(), FileCheck.serializer()), synchronized(this) { checks })
        runCatching { writeAtomically(checksFile, text.toByteArray()) }
        return incomplete
    }

    /** Checks new and changed files for missing parts, once each; stops while a film is watched (the next scan goes on). */
    private fun checkFiles() {
        val done = jobs().filter { it.state == JobState.COMPLETED }.mapNotNull { it.filePath }
        for (path in done + synchronized(this) { scanned }.map { it.path }) {
            val file = File(path)
            // (A file written to just now may still be on its way.)
            if (!file.isFile || System.currentTimeMillis() - file.lastModified() < JUST_WRITTEN_MS) continue
            val known = synchronized(this) { checks[path] }
            if (known != null && known.sizeBytes == file.length() && known.modified == file.lastModified()) continue
            if (watching()) return
            runCatching { check(file) { !watching() } }
        }
    }

    /** The file's folder inside its storage ("Dune (2021)/Extras"), "" for the storage's top. */
    private fun folderIn(storageId: String, path: String): String {
        val root = storages().firstOrNull { it.id == storageId }?.path ?: return ""
        val parent = File(path).parentFile ?: return ""
        return runCatching { File(root).toPath().relativize(parent.toPath()).toString().replace('\\', '/') }
            .getOrDefault("").takeUnless { it.startsWith("..") }.orEmpty()
    }

    /** The file behind a library id, if it can be read now. */
    fun fileFor(id: String): File? {
        jobs().firstOrNull { it.id == id && it.state == JobState.COMPLETED }?.filePath?.let { path ->
            return File(path).takeIf { it.isFile }
        }
        return synchronized(this) { scanned }.firstOrNull { it.id == id }?.let { File(it.path) }?.takeIf { it.isFile }
    }

    /**
     * Looks through the connected storages for video files. Files already known keep their details;
     * a storage that isn't connected keeps its entries (shown as unavailable) until it is back.
     */
    fun scan() {
        val known = synchronized(this) { scanned }.associateBy { it.path }
        val downloaded = jobs().mapNotNull { it.filePath }.toSet()
        val result = mutableListOf<ScannedFile>()
        for (storage in storages()) {
            if (!Storages.isAvailable(storage)) {
                result += known.values.filter { it.storageId == storage.id }
                continue
            }
            File(storage.path).walkTopDown()
                .maxDepth(MAX_DEPTH)
                // Hidden folders, and Windows' own folders at a drive's top.
                .onEnter { !it.name.startsWith(".") && !it.name.startsWith("$") && it.name != "System Volume Information" }
                .filter { it.isFile && it.extension.lowercase() in Downloads.VIDEO_EXTENSIONS && it.length() >= minVideoBytes }
                .filter { it.path !in downloaded && !it.name.contains("sample", ignoreCase = true) }
                .forEach { video ->
                    val old = known[video.path]
                    result += if (old != null && old.sizeBytes == video.length() && old.modified == video.lastModified()) old else {
                        val parsed = ReleaseName.parse(video.name)
                        ScannedFile(
                            id = idFor(video.path),
                            path = video.path,
                            storageId = storage.id,
                            sizeBytes = video.length(),
                            modified = video.lastModified(),
                            parsedTitle = parsed.title,
                            year = parsed.year,
                            season = parsed.season,
                            episode = parsed.episode,
                        )
                    }
                }
        }
        synchronized(this) { scanned = result }
        save()
        // Video details for new files, one at a time (ffprobe reads only the start of the file).
        if (MediaProbe.available) {
            result.filter { it.media == null }.forEach { entry ->
                val media = MediaProbe.probe(File(entry.path)) ?: return@forEach
                synchronized(this) { scanned = scanned.map { if (it.id == entry.id) it.copy(media = media) else it } }
            }
            save()
        }
        checkFiles()
    }

    /** The scanned file with [id]. */
    fun scannedFile(id: String): ScannedFile? = synchronized(this) { scanned }.firstOrNull { it.id == id }

    private fun load(): List<ScannedFile> =
        readSaved(file) { ServerJson.decodeFromString(ListSerializer(ScannedFile.serializer()), it) }.orEmpty()

    private fun save() {
        val text = ServerJson.encodeToString(ListSerializer(ScannedFile.serializer()), synchronized(this) { scanned })
        runCatching { writeAtomically(file, text.toByteArray()) }
    }

    companion object {
        const val MIN_VIDEO_BYTES = 50L * 1024 * 1024
        private const val JUST_WRITTEN_MS = 120_000L
        private const val MAX_DEPTH = 8
        private const val SCAN_EVERY_MINUTES = 15L

        fun idFor(path: String): String =
            "f" + MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}
