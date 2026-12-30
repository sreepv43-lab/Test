package io.github.sreepv43.streamhub.download

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import io.github.sreepv43.streamhub.media.MediaPlace
import io.github.sreepv43.streamhub.torrent.CachePolicy
import io.github.sreepv43.streamhub.torrent.CacheVolume
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import javax.swing.filechooser.FileSystemView

/** An available place to download to (see the Android version of this class). */
data class StorageOption(
    val location: DownloadLocation,
    val freeBytes: Long?,
    val removable: Boolean,
    val needsAccess: Boolean = false,
    val problem: String? = null,
)

/** Download places on a computer: the Videos folder, a StreamHub folder on every other drive, and picked folders. */
class DownloadStorage(context: Context) {
    private val prefs = context.getSharedPreferences("storage", Context.MODE_PRIVATE)
    private val internalCache = File(context.dataDir, TORRENT_CACHE)
    private val home = File(System.getProperty("user.home"))
    /** The drive Windows and the user's files are on ("C:\"). */
    private val systemRoot: Path? = home.toPath().toAbsolutePath().root

    /** A connected drive other than the system's. */
    private class Drive(val root: File, val label: String, val id: String, val fileSystem: String?)

    private fun drives(): List<Drive> = File.listRoots().orEmpty()
        .filter { it.toPath() != systemRoot }
        .mapNotNull { root ->
            runCatching {
                val store = Files.getFileStore(root.toPath())
                if (runCatching { store.getAttribute("volume:isCdrom") as? Boolean }.getOrNull() == true || store.totalSpace <= 0) return@runCatching null
                val name = FileSystemView.getFileSystemView().getSystemDisplayName(root).ifBlank { root.path }
                val serial = runCatching { store.getAttribute("volume:vsn") as? Int }.getOrNull()
                Drive(root, name, serial?.let { "%08X".format(it) } ?: root.path, store.type().ifEmpty { null })
            }.getOrNull()
        }

    fun options(): List<StorageOption> {
        val videos = File(File(home, "Videos").takeIf { it.isDirectory } ?: home, FOLDER)
        val main = StorageOption(DownloadLocation(DownloadLocation.Kind.DIRECTORY, videos.path, "This computer › Videos › $FOLDER"), home.usableSpace, removable = false)
        val others = drives().map { drive ->
            val dir = File(drive.root, FOLDER)
            StorageOption(
                DownloadLocation(DownloadLocation.Kind.DIRECTORY, dir.path, "${drive.label} › $FOLDER"),
                drive.root.usableSpace,
                removable = true,
                problem = writeProblem(dir),
            )
        }
        val picked = pickedFolders().map { dir ->
            StorageOption(DownloadLocation(DownloadLocation.Kind.DIRECTORY, dir.path, dir.path), dir.usableSpace, removable = isOtherDrive(dir), problem = writeProblem(dir))
        }
        return (listOf(main) + others + picked).distinctBy { it.location.value }
    }

    /** Where Media looks for films: the user's own folders for videos and downloads, and every other drive. */
    fun mediaPlaces(): List<MediaPlace> =
        listOf("Videos", "Movies", "Downloads", "Desktop").map { File(home, it) }.filter { it.isDirectory }
            .map { MediaPlace(it.path, "This computer › ${it.name}", it) } +
            drives().map { MediaPlace(it.id, it.label, it.root, removable = true) }

    fun mediaNeedsAccess(): Boolean = false

    private fun pickedFolders() = prefs.getString(KEY_PICKED, null).orEmpty().lines().filter { it.isNotBlank() }.map(::File)

    /** Keeps [dir], chosen in a folder window, in the list. */
    fun addFolder(dir: File): DownloadLocation {
        prefs.edit().putString(KEY_PICKED, (pickedFolders() + dir).map { it.path }.distinct().joinToString("\n")).apply()
        return DownloadLocation(DownloadLocation.Kind.DIRECTORY, dir.path, dir.path)
    }

    // ---- Torrent cache places --------------------------------------------------------------------

    private val checks = Executors.newCachedThreadPool { r -> Thread(r, "storage-check").apply { isDaemon = true } }
    @Volatile private var cached: Pair<Long, List<CacheVolume>>? = null
    private var scan: Future<List<CacheVolume>>? = null

    /** Like on Android: checked in the background, the last result meanwhile, waiting only for the very first. */
    fun cacheVolumes(fresh: Boolean = false, waitMs: Long = 10_000L): List<CacheVolume> {
        val last = cached
        if (last != null && !fresh && SystemClock.elapsedRealtime() - last.first < CACHE_VOLUMES_MS) return last.second
        val running = synchronized(this) {
            scan?.takeIf { !it.isDone } ?: checks.submit<List<CacheVolume>> {
                scanVolumes().also { cached = SystemClock.elapsedRealtime() to it }
            }.also { scan = it }
        }
        if (last != null) return last.second
        return runCatching { if (waitMs <= 0) null else running.get(waitMs, TimeUnit.MILLISECONDS) }.getOrNull() ?: listOf(internalVolume())
    }

    private fun scanVolumes() = listOf(internalVolume()) + drives().map { drive ->
        val dir = File(File(drive.root, FOLDER), TORRENT_CACHE)
        val problem = writeProblem(dir)
        CacheVolume(drive.id, drive.label, dir.takeIf { problem == null }, true, drive.root.totalSpace, drive.root.usableSpace, drive.fileSystem, problem)
    }

    fun internalVolume() = CacheVolume(
        id = CachePolicy.INTERNAL_ID,
        label = "This computer",
        dir = internalCache.takeIf { it.isDirectory || it.mkdirs() },
        removable = false,
        totalBytes = home.totalSpace,
        freeBytes = home.usableSpace,
    )

    fun <T> bounded(seconds: Long, default: T, block: () -> T): T =
        runCatching { checks.submit<T> { block() }.get(seconds, TimeUnit.SECONDS) }.getOrDefault(default)

    // ---- Files -----------------------------------------------------------------------------------

    fun freeBytes(location: DownloadLocation): Long? =
        generateSequence(File(location.value)) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace

    private fun isOtherDrive(dir: File) = dir.toPath().toAbsolutePath().root != systemRoot

    fun isRemovable(location: DownloadLocation): Boolean =
        location.kind == DownloadLocation.Kind.DIRECTORY && isOtherDrive(File(location.value))

    private fun writeProblem(dir: File): String? {
        if (!dir.isDirectory && !dir.mkdirs()) return "can't create the ${dir.name} folder there"
        return try {
            File.createTempFile(".streamhub", null, dir).delete()
            null
        } catch (e: IOException) {
            "it can't be written to"
        }
    }

    fun maxFileSize(location: DownloadLocation): Long? = runCatching {
        val dir = generateSequence(File(location.value)) { it.parentFile }.first { it.exists() }
        if (Files.getFileStore(dir.toPath()).type().uppercase() in setOf("FAT32", "FAT", "VFAT", "MSDOS")) CachePolicy.FAT32_MAX_FILE else null
    }.getOrNull()

    fun sync(out: OutputStream) {
        if (out is FileOutputStream) runCatching { out.fd.sync() }
    }

    fun defaultLocation(): DownloadLocation = options().first().location

    fun unavailableReason(location: DownloadLocation): String? = when (location.kind) {
        DownloadLocation.Kind.DIRECTORY -> {
            val dir = File(location.value)
            if (dir.toPath().toAbsolutePath().root?.let { Files.exists(it) } == false) "the drive is not connected" else writeProblem(dir)
        }
        DownloadLocation.Kind.TREE -> "this folder was chosen on another device"
        DownloadLocation.Kind.SERVER -> null
    }

    fun create(location: DownloadLocation, fileName: String): String {
        if (location.kind != DownloadLocation.Kind.DIRECTORY) throw IOException("Can't save to ${location.label} from here")
        val dir = File(location.value).apply { mkdirs() }
        val dot = fileName.lastIndexOf('.').takeIf { it > 0 } ?: fileName.length
        val file = generateSequence(0) { it + 1 }
            .map { n -> if (n == 0) File(dir, fileName) else File(dir, "${fileName.take(dot)} ($n)${fileName.drop(dot)}") }
            .first { !it.exists() }
        if (!file.createNewFile()) throw IOException("Cannot create ${file.path}")
        return Uri.fromFile(file).toString()
    }

    private fun file(uri: String): File = Uri.parse(uri).toFile() ?: throw IOException("Not a file: $uri")

    fun length(uri: String): Long = file(uri).length()

    fun exists(uri: String): Boolean = runCatching { file(uri).exists() }.getOrDefault(false)

    fun openOutput(uri: String, append: Boolean): OutputStream = FileOutputStream(file(uri), append)

    fun delete(uri: String) {
        runCatching { file(uri).delete() }
    }

    private companion object {
        const val FOLDER = "StreamHub"
        const val TORRENT_CACHE = "torrent-cache"
        const val CACHE_VOLUMES_MS = 30_000L
        const val KEY_PICKED = "picked_folders"
    }
}
