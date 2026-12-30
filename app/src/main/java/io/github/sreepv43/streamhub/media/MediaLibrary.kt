package io.github.sreepv43.streamhub.media

import android.net.Uri
import io.github.sreepv43.streamhub.addon.AddonRepository
import io.github.sreepv43.streamhub.addon.CatalogRef
import io.github.sreepv43.streamhub.addon.Meta
import io.github.sreepv43.streamhub.addon.Stream
import io.github.sreepv43.streamhub.addon.StreamFacts
import io.github.sreepv43.streamhub.addon.StremioJson
import io.github.sreepv43.streamhub.data.Settings
import io.github.sreepv43.streamhub.download.DownloadItem
import io.github.sreepv43.streamhub.download.DownloadRepository
import io.github.sreepv43.streamhub.download.DownloadStorage
import io.github.sreepv43.streamhub.download.HomeServer
import io.github.sreepv43.streamhub.download.ServerLibraryItem
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** What the Media page shows. */
data class MediaState(
    /** False until what was found last time has been read. */
    val loaded: Boolean = false,
    val titles: List<MediaTitle> = emptyList(),
    /** Videos no title was found for (or not yet), playable as they are. */
    val others: List<MediaItem> = emptyList(),
    /** Every film that can be played now, on this device and the Home Server. */
    val items: List<MediaItem> = emptyList(),
)

data class MediaActivity(
    /** The drive being looked through now. */
    val scanning: String? = null,
    /** Names still being looked up. */
    val identifying: Int = 0,
    val lastScan: Long = 0,
    /** Places that couldn't be read, with the reason. */
    val problems: Map<String, String> = emptyMap(),
)

/**
 * The films on this device's drives and on the Home Server, as titles with posters (the Media page).
 *
 * Drives are looked through in the background: when the app starts, when a drive is connected, when
 * the Media page opens after a while, and on request; never periodically, so sleeping disks stay
 * asleep. Titles come from the installed addons' search; what was found is kept in one file, so the
 * page is there at once (also offline). Films on a drive that isn't connected now are not shown, but
 * remembered for when it is back.
 */
@OptIn(FlowPreview::class)
class MediaLibrary(
    private val file: File,
    private val storage: DownloadStorage,
    private val addons: AddonRepository,
    private val downloads: DownloadRepository,
    private val homeServer: HomeServer,
    private val settings: Settings,
) {
    @Serializable
    private data class Saved(
        val files: List<MediaFile> = emptyList(),
        val matches: Map<String, MediaMatch> = emptyMap(),
        val metas: Map<String, Meta> = emptyMap(),
        val lastScan: Long = 0,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val saved = MutableStateFlow<Saved?>(null)
    private val _places = MutableStateFlow<List<MediaPlace>>(emptyList())
    /** Every connected place, also those the user switched off. */
    val places: StateFlow<List<MediaPlace>> = _places.asStateFlow()
    private val _activity = MutableStateFlow(MediaActivity())
    val activity: StateFlow<MediaActivity> = _activity.asStateFlow()

    /** Places looked through since the app started, and when. */
    private val scannedAt = ConcurrentHashMap<String, Long>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val scanAll = AtomicBoolean(false)

    private val files = combine(saved, _places, settings.mediaSkipped.flow) { data, places, skipped ->
        val off = skipped.lines().toSet()
        val on = places.filter { it.id !in off }.associateBy { it.id }
        data?.files.orEmpty().filter { it.placeId in on }.distinctBy { it.path }.map { it to on.getValue(it.placeId) }
    }.distinctUntilChanged()

    // (Not on every progress update of a running download.)
    private val downloaded = downloads.items.map { all ->
        all.filter { !it.onServer }.map { it.copy(downloadedBytes = 0, totalBytes = if (it.status == DownloadItem.Status.COMPLETED) it.totalBytes else 0) } to
            all.filter { it.status != DownloadItem.Status.COMPLETED }.mapNotNull { it.fileName }.toSet()
    }.distinctUntilChanged()

    private val items: StateFlow<List<MediaItem>> =
        combine(files, downloaded, homeServer.library, homeServer.online) { found, (mine, unfinished), library, online ->
            MediaCatalog.distinct(localItems(found, mine, unfinished) + if (online == true) library.filter { it.available }.map(::serverItem) else emptyList())
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyList())

    val state: StateFlow<MediaState> = combine(items, saved) { items, data ->
        if (data == null) return@combine MediaState()
        val titles = MediaCatalog.titles(items, data.matches, data.metas)
        val known = titles.flatMap { t -> t.items.map { it.key } }.toSet()
        MediaState(true, titles, items.filter { it.key !in known }.sortedBy { it.fileName.lowercase() }, items)
    }.stateIn(scope, SharingStarted.Eagerly, MediaState())

    fun start() {
        scope.launch {
            val data = runCatching { StremioJson.decodeFromString(Saved.serializer(), file.readText()) }.getOrDefault(Saved())
            saved.value = data
            _activity.update { it.copy(lastScan = data.lastScan) }
            // Which drives are connected is cheap to ask; looking through them waits until the app has started.
            checkPlaces()
            withTimeoutOrNull(START_DELAY_MS) { wake.receive() }
            while (true) {
                runCatching { scanDue() }.onFailure { if (it is CancellationException) throw it }
                withTimeoutOrNull(PLACES_EVERY_MS) { wake.receive() }
            }
        }
        scope.launch {
            combine(items, addons.addons) { items, _ -> items.map { it.lookupKey to it }.distinctBy { it.first } }
                .debounce(500)
                .collectLatest { wanted -> saved.value?.let { identify(wanted) } }
        }
    }

    /** Looks through everything again now, also on the Home Server, and retries names that weren't found. */
    fun scanNow() {
        scanAll.set(true)
        if (homeServer.configured) homeServer.rescan()
        update { data -> data.copy(matches = data.matches.filterValues { it.metaId != null || it.manual }) }
        wake.trySend(Unit)
    }

    /** The Media page opened: look again if that is a while ago. */
    fun opened() {
        if (System.currentTimeMillis() - _activity.value.lastScan > STALE_MS) scanAll.set(true)
        wake.trySend(Unit)
    }

    /** Notices drives that were connected, or access that was just allowed. */
    fun recheckPlaces() {
        wake.trySend(Unit)
    }

    fun addFolder(dir: File) {
        val folders = settings.mediaFolders.value.lines().filter { it.isNotBlank() }
        settings.mediaFolders.set((folders + dir.path).distinct().joinToString("\n"))
        setOn(dir.path, true)
        scannedAt.remove(dir.path)
        wake.trySend(Unit)
    }

    fun removeFolder(place: MediaPlace) {
        settings.mediaFolders.set(settings.mediaFolders.value.lines().filter { it.isNotBlank() && it != place.dir.path }.joinToString("\n"))
        update { data -> data.copy(files = data.files.filter { it.placeId != place.id }) }
        wake.trySend(Unit)
    }

    /** Whether films are looked for in the place [id]. */
    fun setOn(id: String, on: Boolean) {
        val skipped = settings.mediaSkipped.value.lines().filter { it.isNotBlank() && it != id }
        settings.mediaSkipped.set((if (on) skipped else skipped + id).joinToString("\n"))
        wake.trySend(Unit)
    }

    /** The user says which title [item] (and everything with the same name) is; null: none, just a video. */
    fun choose(item: MediaItem, meta: Meta?) {
        scope.launch {
            val full = meta?.let { runCatching { addons.meta(it.type, it.id) }.getOrNull() ?: it }?.let(::lean)
            update { data ->
                data.copy(
                    matches = data.matches + (item.lookupKey to MediaMatch(full?.id, System.currentTimeMillis(), manual = true)),
                    metas = if (full == null) data.metas else data.metas + (full.id to full),
                )
            }
        }
    }

    /**
     * The file of episode [videoId] on this device or the Home Server, when what plays now ([playing])
     * comes from there too: the next episode is then played from storage, not from the internet.
     */
    fun nextFile(playing: String, metaId: String?, videoId: String): MediaItem? {
        val fromStorage = playing.startsWith("file:") || playing.startsWith("content:") ||
            homeServer.configured && playing.startsWith(homeServer.mediaUrl(""))
        if (!fromStorage) return null
        val title = state.value.titles.firstOrNull { it.meta.id == metaId } ?: return null
        return title.items.firstOrNull { !it.incomplete && title.videoId(it) == videoId }
    }

    /** Address and headers to play [item] with. */
    fun address(item: MediaItem): Pair<String, Map<String, String>> =
        item.uri?.let { it to emptyMap() } ?: (homeServer.mediaUrl(item.serverId.orEmpty()) to homeServer.mediaHeaders())

    // ---- Looking through the drives -----------------------------------------------------------

    private fun checkPlaces() {
        // (Asking about drives can hang on some TVs.) Null: no answer, so nothing is concluded from it.
        val connected = storage.bounded<List<MediaPlace>?>(PLACES_TIMEOUT_S, null) {
            val added = settings.mediaFolders.value.lines().filter { it.isNotBlank() }.map(::File).filter { it.isDirectory }
                .map { MediaPlace(it.path, it.path, it, added = true) }
            (storage.mediaPlaces() + added).distinctBy { it.id }
        } ?: return
        _places.value = connected
        // Looked through again when it comes back.
        scannedAt.keys.retainAll(connected.map { it.id }.toSet())
    }

    private suspend fun scanDue() {
        checkPlaces()
        if (scanAll.getAndSet(false)) scannedAt.clear()
        val off = settings.mediaSkipped.value.lines().toSet()
        val due = _places.value.filter { it.id !in off && !scannedAt.containsKey(it.id) }
        if (due.isEmpty()) return
        val problems = HashMap(_activity.value.problems)
        for (place in due) {
            _activity.update { it.copy(scanning = place.label) }
            val found = scan(place)
            scannedAt[place.id] = System.currentTimeMillis()
            // A place that can't be read keeps the films found there before.
            if (found == null) problems[place.label] = "it can't be read, or didn't answer" else {
                problems.remove(place.label)
                update { data -> data.copy(files = data.files.filter { it.placeId != place.id } + found) }
            }
        }
        val now = System.currentTimeMillis()
        update { it.copy(lastScan = now) }
        _activity.update { it.copy(scanning = null, lastScan = now, problems = problems) }
    }

    /** Runs a [MediaScan] on its own thread and gives up on a drive that stops answering. */
    private suspend fun scan(place: MediaPlace): List<MediaFile>? {
        val scan = MediaScan(place)
        val result = Channel<List<MediaFile>?>(1)
        thread(isDaemon = true, name = "media-scan") { result.trySend(runCatching { scan.run() }.getOrNull()) }
        var seen = -1
        while (true) {
            val answer = withTimeoutOrNull(STUCK_MS) { result.receiveCatching() }
            if (answer != null) return answer.getOrNull()
            if (scan.progress == seen) {
                scan.cancelled = true
                return null
            }
            seen = scan.progress
        }
    }

    // ---- Files to items -----------------------------------------------------------------------

    private fun localItems(found: List<Pair<MediaFile, MediaPlace>>, mine: List<DownloadItem>, unfinished: Set<String>): List<MediaItem> {
        val byUri = mine.filter { it.fileUri != null }.associateBy { it.fileUri!! }
        val result = ArrayList<MediaItem>()
        val seen = HashSet<String>()
        for ((file, place) in found) {
            val uri = Uri.fromFile(File(file.path)).toString()
            val download = byUri[uri]
            // Still downloading, here or on a Home Server that shares this drive.
            if (if (download != null) download.status != DownloadItem.Status.COMPLETED else file.name in unfinished) continue
            seen += uri
            val name = MediaNames.parse(file.name, listOf(place.label).filter { place.added }.map { File(it).name } + file.folder.split('/').filter { it.isNotEmpty() }, file.alone)
            result += item("f-" + file.path, file.name, file.sizeBytes, file.modified, place.id, place.label, name, uri, download)
        }
        // Finished downloads the scan can't see (a folder picked with the system's folder picker).
        for (download in mine) {
            val uri = download.fileUri ?: continue
            if (download.status != DownloadItem.Status.COMPLETED || uri in seen || uri.startsWith("file:")) continue
            val fileName = download.fileName ?: download.title
            result += item("d-" + download.id, fileName, download.totalBytes, download.createdAt, "downloads", download.location.label, MediaNames.parse(fileName), uri, download)
        }
        return result
    }

    private fun item(
        key: String, fileName: String, size: Long, addedAt: Long, placeId: String, where: String, name: MediaName, uri: String, download: DownloadItem?,
    ): MediaItem {
        val facts = StreamFacts.of(Stream(name = fileName))
        val known = download?.takeIf { isCatalogId(it.metaId) }
        return MediaItem(
            key, fileName, size, addedAt, placeId, where, name, uri = uri,
            details = listOfNotNull(facts.quality, facts.codec, facts.hdr, facts.audio).joinToString(" · ").ifEmpty { null },
            metaId = known?.metaId, type = known?.type, videoId = known?.videoId, download = download != null,
        )
    }

    private fun serverItem(entry: ServerLibraryItem): MediaItem {
        val media = entry.media
        val known = entry.takeIf { isCatalogId(it.metaId) }
        return MediaItem(
            key = "s-" + entry.id,
            fileName = entry.fileName,
            sizeBytes = entry.sizeBytes,
            addedAt = 0,
            placeId = SERVER,
            where = listOf(homeServer.name(), entry.storageLabel).filter { it.isNotEmpty() }.joinToString(" · "),
            name = MediaNames.parse(entry.fileName, entry.folder.split('/').filter { it.isNotEmpty() }),
            serverId = entry.id,
            incomplete = entry.incomplete,
            details = listOfNotNull("Incomplete".takeIf { entry.incomplete }, media?.height?.let { StreamFacts.qualityOf(it) }, media?.videoCodec, media?.hdr, media?.audio).joinToString(" · ").ifEmpty { null },
            metaId = known?.metaId, type = known?.type, videoId = known?.videoId,
        )
    }

    // ---- Finding the titles -------------------------------------------------------------------

    private suspend fun identify(wanted: List<Pair<String, MediaItem>>) {
        while (true) {
            val data = saved.value ?: return
            val now = System.currentTimeMillis()
            val open = wanted.filter { (key, _) ->
                val match = data.matches[key]
                match == null || !match.manual && match.metaId == null && now - match.at > RETRY_AFTER_MS
            }
            if (open.isEmpty() || addons.addons.value.isEmpty()) return
            val failed = AtomicBoolean(false)
            val ready = ConcurrentHashMap<String, Pair<MediaMatch, Meta?>>()
            fun keep() {
                val done = ready.toMap()
                if (done.isEmpty()) return
                update { old ->
                    old.copy(
                        // What the user chose meanwhile stays.
                        matches = old.matches + done.filterKeys { old.matches[it]?.manual != true }.mapValues { it.value.first },
                        metas = old.metas + done.values.mapNotNull { it.second }.associateBy { it.id },
                    )
                }
                done.keys.forEach(ready::remove)
            }
            val left = java.util.concurrent.atomic.AtomicInteger(open.size)
            _activity.update { it.copy(identifying = open.size) }
            try {
                coroutineScope {
                    // Shown in small batches, so the page fills up without being rebuilt for every title.
                    val showing = launch {
                        while (true) {
                            delay(SHOW_EVERY_MS)
                            keep()
                            _activity.update { it.copy(identifying = left.get()) }
                        }
                    }
                    val limit = Semaphore(PARALLEL)
                    open.map { (key, item) ->
                        launch {
                            limit.withPermit {
                                try {
                                    val meta = lookUp(item)?.let(::lean)
                                    ready[key] = MediaMatch(meta?.id, System.currentTimeMillis()) to meta
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    failed.set(true) // Offline or busy: not the same as "not found".
                                }
                                left.decrementAndGet()
                            }
                        }
                    }.forEach { it.join() }
                    showing.cancel()
                }
            } finally {
                keep()
                _activity.update { it.copy(identifying = 0) }
            }
            if (!failed.get()) return
            delay(OFFLINE_RETRY_MS)
        }
    }

    private suspend fun lookUp(item: MediaItem): Meta? {
        if (item.metaId != null) return addons.meta(item.type ?: "movie", item.metaId)
        val name = item.name
        // Addons that search this kind of title and also have its details; the standard catalogue first.
        val catalogs = addons.searchableCatalogs().filter { it.catalog.type == name.type }
            .distinctBy { it.addon.transportUrl }
            .sortedByDescending { "cinemeta" in it.addon.transportUrl }.take(MAX_CATALOGS)
        var error: Exception? = null
        for (ref in catalogs) {
            val found = try {
                MediaNames.choose(name, search(ref, name.title))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                null
            } ?: continue
            return runCatching { addons.meta(found.type, found.id) }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: found
        }
        error?.let { throw it }
        return null
    }

    private suspend fun search(ref: CatalogRef, title: String): List<Meta> = addons.catalog(ref, listOf("search" to title))

    /** Titles for "Choose title" (films and series). */
    suspend fun search(text: String): List<Meta> = listOf("movie", "series").flatMap { type ->
        val ref = addons.searchableCatalogs().filter { it.catalog.type == type }.maxByOrNull { "cinemeta" in it.addon.transportUrl }
        ref?.let { search(it, text).take(MAX_RESULTS) }.orEmpty()
    }

    // ---- Keeping it ---------------------------------------------------------------------------

    private fun update(change: (Saved) -> Saved) {
        synchronized(this) {
            val next = change(saved.value ?: return)
            if (next == saved.value) return
            saved.value = next
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(StremioJson.encodeToString(Saved.serializer(), next))
                if (!tmp.renameTo(file)) {
                    file.delete()
                    tmp.renameTo(file)
                }
            }
        }
    }

    /** What the page needs of a title (a series' full details list hundreds of episodes). */
    private fun lean(meta: Meta) = Meta(
        id = meta.id, type = meta.type, name = meta.name, poster = meta.poster, background = meta.background, logo = meta.logo,
        description = meta.description?.take(400), releaseInfo = meta.releaseInfo, imdbRating = meta.imdbRating, runtime = meta.runtime, genres = meta.genres,
    )

    /** Ids of links and opened files ("link:…", "file:…") say nothing about the title. */
    private fun isCatalogId(id: String?) = id != null && (id.startsWith("tt") || id.startsWith("kitsu:") || id.startsWith("tmdb:"))

    companion object {
        /** [MediaItem.placeId] of everything on the Home Server. */
        const val SERVER = "server"
        private const val START_DELAY_MS = 8_000L
        private const val PLACES_EVERY_MS = 30_000L
        private const val PLACES_TIMEOUT_S = 15L
        private const val STALE_MS = 10 * 60_000L
        private const val STUCK_MS = 30_000L
        private const val SHOW_EVERY_MS = 2_000L
        private const val RETRY_AFTER_MS = 7 * 24 * 3_600_000L
        private const val OFFLINE_RETRY_MS = 5 * 60_000L
        private const val PARALLEL = 3
        private const val MAX_CATALOGS = 2
        private const val MAX_RESULTS = 12
    }
}
