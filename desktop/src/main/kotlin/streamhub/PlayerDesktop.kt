package io.github.sreepv43.streamhub.player

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.sreepv43.streamhub.AppContainer
import io.github.sreepv43.streamhub.StreamHubApp
import io.github.sreepv43.streamhub.addon.Episodes
import io.github.sreepv43.streamhub.addon.PlaybackTarget
import io.github.sreepv43.streamhub.addon.Stream
import io.github.sreepv43.streamhub.addon.StreamFacts
import io.github.sreepv43.streamhub.addon.StreamRanking
import io.github.sreepv43.streamhub.addon.StreamResolver
import io.github.sreepv43.streamhub.addon.Subtitle
import io.github.sreepv43.streamhub.addon.Video
import io.github.sreepv43.streamhub.data.WatchEntry
import io.github.sreepv43.streamhub.desktop.KeyRepeats
import io.github.sreepv43.streamhub.desktop.Messages
import io.github.sreepv43.streamhub.desktop.Mpv
import io.github.sreepv43.streamhub.download.DownloadItem
import io.github.sreepv43.streamhub.torrent.CachePolicy
import io.github.sreepv43.streamhub.torrent.TorrentLinks
import io.github.sreepv43.streamhub.torrent.TorrentStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.util.Locale

/** Key repeats, which Android's key events count themselves (see desktop.KeyRepeats). */
internal val Any?.repeatCount: Int get() = KeyRepeats.current

/** What is playing now; the main window shows the player while it is set. Same name as on Android, where it is a screen. */
object PlayerActivity {
    var request by mutableStateOf<PlayRequest?>(null)

    @Suppress("UNUSED_PARAMETER")
    fun start(context: Context, request: PlayRequest) {
        this.request = request
    }
}

/** A subtitle or audio track as mpv lists it. */
private data class Track(
    val id: String,
    val type: String,
    val title: String?,
    val language: String?,
    val codec: String?,
    val channels: Int?,
    val selected: Boolean,
    val external: String?,
)

/**
 * Plays [request] with mpv and keeps the Cinema controls ([hud]) up to date: the desktop
 * counterpart of Android's PlayerActivity (resume, addon subtitles, other sources, up next, skip
 * intro). [windowId] is the native window mpv draws in. Everything runs on the UI thread, except
 * [poll], which asks mpv.
 */
class PlayerSession(
    app: StreamHubApp,
    val request: PlayRequest,
    windowId: Long,
    /** Leaves the player, or goes on with another video. */
    private val onFinish: (next: PlayRequest?) -> Unit,
) {
    private val context: Context = app
    private val container: AppContainer = app.container
    private val settings = container.settings
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val torrent = TorrentLinks.parseLogicalUrl(request.url)
    private val prefs = app.getSharedPreferences("player", Context.MODE_PRIVATE)
    private var finished = false

    // What the overlay shows besides the controls.
    var firstFrameShown by mutableStateOf(false)
        private set
    var loadingText by mutableStateOf("Starting…")
        private set
    /** 0..1, or null while still connecting. */
    var loadingFraction by mutableStateOf<Float?>(null)
        private set
    var upNextText by mutableStateOf<String?>(null)
        private set
    var skipIntroShown by mutableStateOf(false)
        private set
    var seekLabel by mutableStateOf<String?>(null)
        private set
    /** 0–130 (%), shown for a moment when it changes. */
    var volume by mutableFloatStateOf(prefs.getFloat("volume", 100f))
        private set

    val hud = PlayerHudState(Actions())
    private var hudHide: Job? = null

    // The last numbers from mpv.
    private var positionMs = 0L
    private var durationMs = 0L
    private var bufferedMs = 0L
    private var paused = false
    private var waitingForData = false
    private var tracks: List<Track> = emptyList()
    private var videoHeight = 0
    private var videoInfo: String? = null
    private var audioInfo: String? = null

    private var addonSubtitles: List<Subtitle> = emptyList()
    private var subtitleOffsetMs = 0L
    private var subtitlesChosen = false
    private var latestStats: TorrentStats? = null
    private var latestReadyMs: Long? = null
    private var bufferingSince = 0L
    private var receivingMbps: Double? = null
    private var bufferingDismissed = false

    private val seekSteps = SeekSteps { SystemClock.elapsedRealtime() }
    private var seekTarget: Long? = null
    private var seekFrom = 0L
    private var seekCommit: Job? = null
    private var lastSeekRepeatAt = 0L

    private var hudStreams: List<Stream> = emptyList()
    private var sourcesJob: Job? = null
    private var sleepJob: Job? = null
    private var sleepAtEnd = false

    private var nextEpisode: Video? = null
    private var nextRequest: PlayRequest? = null
    private var nextResolve: Job? = null
    private var nextCountdown: Job? = null
    private var upNextShown = false
    private var upNextCancelled = false
    private var startingNext = false
    private var skipIntroDismissed = false
    private var markedWatched = false
    private var logged = false

    private val mpv = Mpv(windowId, options()) { event -> scope.launch { onEvent(event) } }

    init {
        hud.title = request.title
        hud.subtitleLine = listOfNotNull(request.subtitle, request.quality).joinToString(" · ")
        hud.subtitleScale = settings.subtitleScale.value
        hud.subtitleBox = settings.subtitleBox.value
        hud.startBufferMs = settings.startBufferMs.value
        hud.seekBackSeconds = settings.seekBackSeconds.value
        hud.seekForwardSeconds = settings.seekForwardSeconds.value
        hud.cacheText = cacheLabel()
        open()
        scope.launch {
            while (true) {
                poll()
                updateHud()
                updateUpNextAndSkipIntro()
                delay(POLL_MS)
            }
        }
        // Regularly, not only on exit: the computer may be switched off.
        scope.launch {
            while (true) {
                delay(PROGRESS_SAVE_INTERVAL_MS)
                if (firstFrameShown && !paused) saveProgress()
            }
        }
        if (torrent != null) watchTorrent()
        findNextEpisode()
    }

    private fun options(): Map<String, String> = buildMap {
        // The best picture output this computer has, with hardware decoding where it is reliable.
        put("vo", "gpu-next,gpu")
        put("hwdec", "auto-safe")
        // On an HDR screen HDR stays HDR; elsewhere it is converted.
        put("target-colorspace-hint", "yes")
        put("idle", "yes")
        put("osc", "no")
        put("osd-level", "0")
        put("input-default-bindings", "no")
        put("input-vo-keyboard", "no")
        put("input-cursor", "no")
        put("cursor-autohide", "no")
        put("ytdl", "no")
        put("load-scripts", "no")
        put("config", "no")
        put("force-seekable", "yes")
        put("network-timeout", "600")
        put("user-agent", "StreamHub")
        put("cache", "yes")
        put("cache-pause-initial", "yes")
        put("cache-pause-wait", "%.1f".format(Locale.ROOT, settings.startBufferMs.value / 1000.0))
        put("demuxer-max-bytes", "300MiB")
        put("demuxer-max-back-bytes", "100MiB")
        put("demuxer-readahead-secs", "120")
        put("volume-max", "130")
        put("volume", mpvVolume())
        settings.audioLanguage.value.ifEmpty { null }?.let { put("alang", languageList(it)) }
        val subtitles = settings.subtitleLanguage.value
        if (subtitles.isEmpty()) put("sid", "no") else put("slang", languageList(subtitles))
        // Surround sound sent undecoded, when chosen in Settings ("auto" lets Windows mix it).
        when (settings.surroundPassthrough.value) {
            "arc" -> put("audio-spdif", "ac3,eac3,dts")
            "earc" -> put("audio-spdif", "ac3,eac3,dts-hd,truehd")
        }
        putAll(subtitleStyle())
        // For trying things out: -Dstreamhub.mpv="vo=x11 ao=null"
        System.getProperty("streamhub.mpv")?.split(' ')?.filter { '=' in it }?.forEach { put(it.substringBefore('='), it.substringAfter('=')) }
    }

    /** "en" → "en,eng": files use two- or three-letter codes. */
    private fun languageList(code: String) = listOfNotNull(
        code,
        runCatching { Locale.forLanguageTag(code).isO3Language }.getOrNull()?.ifEmpty { null },
    ).distinct().joinToString(",")

    private fun mpvVolume() = "%.0f".format(Locale.ROOT, volume * settings.decodedVolumePercent.value / 100f)

    private fun subtitleStyle(): Map<String, String> = mapOf(
        "sub-scale" to "%.2f".format(Locale.ROOT, settings.subtitleScale.value),
        "sub-bold" to "yes",
        "sub-border-style" to if (settings.subtitleBox.value) "background-box" else "outline-and-shadow",
        "sub-back-color" to if (settings.subtitleBox.value) "#BB000000" else "#00000000",
    )

    private fun open() {
        val start = request.videoId?.let { container.history.positionFor(it) } ?: 0L
        if (torrent != null) container.torrents.prefetch(torrent.first, torrent.second, warmStart = true)
        scope.launch {
            val type = request.type
            val videoId = request.videoId
            launch {
                val found = if (type != null && videoId != null) {
                    runCatching { container.addons.subtitles(type, videoId) }.getOrDefault(emptyList())
                } else emptyList()
                addonSubtitles = (request.subtitles + found).distinctBy { it.url }.take(MAX_SUBTITLES)
                chooseAddonSubtitle()
            }
            val url = withContext(Dispatchers.IO) { playable(request.url) }
            mpv.command("change-list", "http-header-fields", "clr", "")
            request.headers.forEach { (name, value) ->
                if (name.equals("user-agent", ignoreCase = true)) mpv.set("user-agent", value)
                else mpv.command("change-list", "http-header-fields", "append", "$name: $value")
            }
            mpv.set("start", if (start > RESUME_MIN_MS) "%.1f".format(Locale.ROOT, start / 1000.0) else "none")
            if (!mpv.command("loadfile", url)) fail("The file can't be opened.")
            if (start > RESUME_MIN_MS) Messages.show("Resuming from ${formatTime(start)}")
        }
    }

    /** What mpv opens: the torrent engine's local address, the file's path, or the address itself. */
    private fun playable(url: String): String = Uri.parse(url).toFile()?.path ?: container.playableUrl(url)

    private fun onEvent(event: Mpv.Event) {
        when (event) {
            Mpv.Event.Loaded -> chooseAddonSubtitle()
            Mpv.Event.Restarted -> if (!firstFrameShown) {
                firstFrameShown = true
                showHud()
            }
            Mpv.Event.Ended -> {
                positionMs = durationMs
                saveProgress()
                when {
                    sleepAtEnd -> finish(null)
                    upNextShown && !upNextCancelled -> playNext()
                    else -> finish(null)
                }
            }
            is Mpv.Event.Failed -> fail(null)
        }
    }

    private fun fail(reason: String?) {
        val storageProblem = torrent?.let { container.torrents.problemFor(it.first) }
        hud.panel = null
        hud.problem = HudProblem(
            if (storageProblem != null) "Storage unavailable" else "Unable to play this source",
            storageProblem ?: reason ?: "This file couldn't be opened or played. Another source usually works.",
            buffering = false,
        )
        val id = container.homeServer.idOf(request.url) ?: return
        scope.launch {
            if (container.homeServer.check(id) && hud.problem?.buffering == false) {
                hud.problem = HudProblem("This file is incomplete", INCOMPLETE_MESSAGE, buffering = false, incomplete = true)
            }
        }
    }

    // ---- mpv's numbers ---------------------------------------------------------------------------

    private suspend fun poll() = withContext(Dispatchers.IO) {
        fun ms(property: String) = mpv.number(property)?.let { (it * 1000).toLong() }
        val position = ms("time-pos")
        val duration = ms("duration")
        val buffered = ms("demuxer-cache-time")
        val isPaused = mpv.flag("pause")
        val receiving = mpv.number("cache-speed")?.takeIf { it > 0 }?.let { it * 8 / 1_000_000 }
        val waiting = mpv.flag("paused-for-cache") || mpv.flag("seeking")
        val list = if (hud.panel == HudPanel.Languages || tracks.isEmpty()) readTracks() else tracks
        val width = mpv.number("video-params/w")?.toInt() ?: 0
        val height = mpv.number("video-params/h")?.toInt() ?: 0
        val codec = mpv.get("video-format")?.uppercase()
        val gamma = when (mpv.get("video-params/gamma")) {
            "pq" -> "HDR"
            "hlg" -> "HLG"
            else -> null
        }
        val decoder = mpv.get("hwdec-current")?.takeIf { it != "no" && it.isNotEmpty() }
        val videoBits = mpv.number("video-bitrate")?.takeIf { it > 0 }?.let { "%.1f Mbit/s".format(Locale.ROOT, it / 1_000_000) }
        val audio = describeAudio()
        withContext(Dispatchers.Main) {
            position?.let { positionMs = it }
            duration?.let { durationMs = it }
            bufferedMs = buffered ?: positionMs
            paused = isPaused
            receivingMbps = receiving
            waitingForData = waiting && !isPaused
            tracks = list
            videoHeight = height
            videoInfo = if (width > 0) listOfNotNull("$width×$height", codec, gamma, videoBits, decoder?.let { "hardware ($it)" } ?: "software").joinToString(" · ") else null
            audioInfo = audio
        }
    }

    private fun describeAudio(): String? {
        val codec = mpv.get("audio-codec-name") ?: return null
        val channels = mpv.number("audio-params/channel-count")?.toInt()
        val out = mpv.get("audio-out-params/format").orEmpty()
        val sent = if (out.startsWith("spdif")) "sent undecoded" else mpv.number("audio-out-params/channel-count")?.toInt()?.let { channelLabel(it) }?.let { "played as $it" }
        return listOfNotNull(listOfNotNull(codecName(codec), channels?.let(::channelLabel)).joinToString(" "), sent).joinToString(" → ")
    }

    private fun readTracks(): List<Track> {
        val json = mpv.get("track-list") ?: return emptyList()
        val all = runCatching { Json.parseToJsonElement(json) as JsonArray }.getOrNull() ?: return emptyList()
        return all.mapNotNull { entry ->
            val track = entry as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = (track[key] as? JsonPrimitive)?.contentOrNull
            Track(
                id = text("id") ?: return@mapNotNull null,
                type = text("type") ?: return@mapNotNull null,
                title = text("title"),
                language = text("lang"),
                codec = text("codec"),
                channels = text("demux-channel-count")?.toIntOrNull(),
                selected = text("selected") == "true",
                external = text("external-filename"),
            )
        }
    }

    private fun codecName(codec: String): String = when (codec.lowercase()) {
        "eac3" -> "Dolby Digital Plus"
        "ac3" -> "Dolby Digital"
        "truehd" -> "Dolby TrueHD"
        "dts", "dca" -> "DTS"
        "aac" -> "AAC"
        "opus" -> "Opus"
        "flac" -> "FLAC"
        "subrip" -> "SRT"
        "hdmv_pgs_subtitle" -> "Blu-ray (picture)"
        else -> codec.uppercase()
    }

    private fun channelLabel(count: Int): String = when (count) {
        1 -> "mono"
        2 -> "stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "$count channels"
    }

    // ---- The controls ----------------------------------------------------------------------------

    fun showHud() {
        val hidden = !hud.controlsVisible
        hud.controlsVisible = true
        if (hidden) hud.focusPlay++
        scheduleHide()
    }

    /** Moving the mouse shows the controls, without taking the selection from where it is. */
    fun showHudFromMouse() {
        if (hud.problem != null) return
        if (hud.controlsVisible) scheduleHide() else showHud()
    }

    private fun hideHud() {
        hudHide?.cancel()
        hud.controlsVisible = false
    }

    private fun scheduleHide() {
        hudHide?.cancel()
        hudHide = scope.launch {
            delay(HUD_HIDE_MS)
            if (hud.panel == null && hud.problem == null && !paused) hud.controlsVisible = false
        }
    }

    /** Any key or mouse movement while the controls show keeps them there. */
    fun keepHud() {
        if (hud.controlsVisible) scheduleHide()
    }

    val controlsShown get() = hud.controlsVisible || hud.panel != null || hud.problem != null

    /** Esc: closes what is open, then hides the controls, then leaves. */
    fun back() {
        when {
            upNextText != null && !controlsShown -> cancelNext()
            skipIntroShown && !controlsShown -> dismissSkipIntro()
            hud.problem?.buffering == false -> finish(null)
            hud.problem != null -> hud.actions.dismissProblem()
            hud.panel != null -> hud.panel = null
            hud.controlsVisible && firstFrameShown && !paused -> hideHud()
            else -> finish(null)
        }
    }

    /** Enter while the controls are hidden. */
    fun confirm() {
        when {
            upNextText != null -> playNext()
            skipIntroShown -> skipIntro()
            else -> showHud()
        }
    }

    fun openLanguages() {
        hud.problem = null
        hud.panel = HudPanel.Languages
    }

    fun changeVolume(delta: Float) {
        volume = (volume + delta).coerceIn(0f, 130f)
        prefs.edit().putFloat("volume", volume).apply()
        mpv.set("volume", mpvVolume())
        mpv.set("mute", "no")
        flash("Volume ${volume.toInt()}%")
    }

    fun toggleMute() {
        val mute = !mpv.flag("mute")
        mpv.set("mute", if (mute) "yes" else "no")
        flash(if (mute) "Muted" else "Volume ${volume.toInt()}%")
    }

    private var flashJob: Job? = null

    private fun flash(text: String) {
        seekLabel = text
        flashJob?.cancel()
        flashJob = scope.launch {
            delay(SEEK_LABEL_MS)
            seekLabel = null
        }
    }

    private fun updateHud() {
        val h = hud
        h.positionMs = positionMs
        h.durationMs = durationMs
        h.bufferedMs = bufferedMs
        h.playing = !paused
        h.subtitleOffsetMs = subtitleOffsetMs
        h.qualityLine = listOfNotNull(videoLabel(), audioInfo).joinToString(" · ")
        val ahead = maxOf(bufferedMs - positionMs, latestReadyMs ?: 0L)
        if (firstFrameShown && !logged && videoInfo != null) {
            logged = true
            println("Playing ${request.title}: $videoInfo; audio: $audioInfo") // CI waits for this line.
        }
        h.aheadText = if (firstFrameShown && ahead >= 1_000) "Buffered ahead " + formatAhead(ahead) else null
        val buffering = firstFrameShown && waitingForData && seekTarget == null
        val failed = h.problem?.buffering == false
        h.statusOk = !buffering && !failed
        h.statusText = when {
            failed -> "Playback problem"
            !firstFrameShown -> "Starting…"
            buffering -> "Waiting for data"
            paused -> "Paused"
            else -> "Playing smoothly"
        }
        if (buffering) {
            val now = SystemClock.elapsedRealtime()
            if (bufferingSince == 0L) bufferingSince = now
            val message = "Playback paused because the next part of the video isn't here yet." +
                (if (torrent != null) loadingText else Throughput.describe(receivingMbps, null))?.let { "\n\n$it" }.orEmpty()
            val current = h.problem
            if (current?.buffering == true) {
                h.problem = current.copy(message = message)
            } else if (current == null && h.panel == null && !bufferingDismissed && now - bufferingSince > BUFFERING_PROBLEM_MS) {
                h.problem = HudProblem("Waiting for stream data", message, buffering = true)
            }
        } else {
            bufferingSince = 0L
            bufferingDismissed = false
            if (h.problem?.buffering == true) h.problem = null
        }
        when (h.panel) {
            HudPanel.Languages -> {
                h.audioTracks = tracks.filter { it.type == "audio" }.mapIndexed { i, t -> hudTrack(t, i) }
                h.textTracks = subtitleTracks()
            }
            HudPanel.Info -> h.info = statistics() + listOf(
                "Position" to formatTime(positionMs) + if (durationMs > 0) " of " + formatTime(durationMs) else "",
                "Playback speed" to "${h.speed}×",
            )
            else -> {}
        }
    }

    private fun videoLabel(): String? = when {
        videoHeight >= 2000 -> "4K"
        videoHeight >= 1400 -> "1440p"
        videoHeight >= 800 -> "1080p"
        videoHeight >= 600 -> "720p"
        videoHeight > 0 -> "${videoHeight}p"
        else -> null
    }

    private fun languageName(code: String?): String? = code?.takeIf { it.isNotEmpty() && it != "und" }?.let {
        Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH).ifEmpty { it }
    }

    private fun hudTrack(track: Track, index: Int): HudTrack {
        val label = languageName(track.language) ?: track.title ?: "Track ${index + 1}"
        val detail = listOfNotNull(
            track.title?.takeIf { !it.equals(label, ignoreCase = true) },
            track.codec?.let(::codecName),
            if (track.type == "audio") track.channels?.let(::channelLabel) else "In the video",
        ).joinToString(" · ")
        return HudTrack(track.id, label, detail, track.selected)
    }

    /** The video's own subtitles, then the addons' (loaded only when chosen). */
    private fun subtitleTracks(): List<HudTrack> {
        val inVideo = tracks.filter { it.type == "sub" && it.external == null }.mapIndexed { i, t -> hudTrack(t, i) }
        val shown = tracks.firstOrNull { it.type == "sub" && it.selected }?.external
        return inVideo + addonSubtitles.mapIndexed { i, sub ->
            HudTrack(ADDON + i, languageName(sub.lang) ?: "Subtitle ${i + 1}", "From an addon", shown == sub.url)
        }
    }

    private fun statistics(): List<Pair<String, String>> = buildList {
        val stats = latestStats
        if (torrent != null) {
            stats?.infoHash?.let { add("Info hash" to it) }
            if (stats == null) {
                add("Torrent" to "starting…")
            } else {
                add("Peers" to "${stats.peers} (${stats.seeds} seeds)")
                add("Speed" to size(stats.downloadRate.toLong()) + "/s")
                add("Uploading" to size(stats.uploadRate.toLong()) + "/s")
                add("Downloaded" to size(stats.fileDownloadedBytes))
                add("Completed" to "%.2f%%".format(stats.fileProgress * 100))
                latestReadyMs?.let { add("Ready ahead" to formatTime(it)) }
            }
        } else {
            Uri.parse(request.url).host?.let { add("Source" to it) }
        }
        add("Buffered" to formatTime((bufferedMs - positionMs).coerceAtLeast(0)))
        videoInfo?.let { add("Video" to it) }
        audioInfo?.let { add("Audio" to it) }
    }

    private fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)

    private fun cacheLabel(): String? {
        if (torrent == null) return null
        return "Cache: " + when (settings.torrentCacheMode.value) {
            CachePolicy.INTERNAL -> "this computer"
            CachePolicy.USB -> settings.torrentCacheVolumeLabel.value.ifEmpty { "chosen drive" }
            else -> "automatic"
        }
    }

    /** The torrent's live numbers, for the loading screen and the Info panel, and the player's position for the engine. */
    private fun watchTorrent() {
        val (source, file) = torrent ?: return
        val engine = container.torrents
        scope.launch {
            while (true) {
                val position = positionMs.takeIf { firstFrameShown && durationMs > 0 }
                val (stats, ready, problem) = withContext(Dispatchers.IO) {
                    val stats = runCatching { engine.stats(source, file) }.getOrNull()
                    val ready = position?.let { runCatching { engine.reportPlayback(source, file, it, durationMs) }.getOrNull() }
                    Triple(stats, ready, if (stats == null) runCatching { engine.problemFor(source) }.getOrNull() else null)
                }
                if (stats != null) latestStats = stats
                latestReadyMs = ready
                loadingText = when {
                    stats == null -> problem ?: "Starting torrent…"
                    !stats.hasMetadata -> "Peers ${stats.peers} · Fetching torrent info…"
                    else -> "Peers ${stats.peers} · ${size(stats.downloadRate.toLong())}/s · ${size(stats.fileDownloadedBytes)} here"
                }
                loadingFraction = stats?.takeIf { it.hasMetadata && (it.peers > 0 || it.fileDownloadedBytes > 0) }
                    ?.let { (it.fileDownloadedBytes / TORRENT_START_BYTES * 0.9f).coerceAtMost(0.95f) }
                delay(1_000)
            }
        }
    }

    // ---- What the controls do --------------------------------------------------------------------

    private inner class Actions : PlayerHudActions {
        override fun togglePlay() {
            paused = !paused
            mpv.set("pause", if (paused) "yes" else "no")
            hud.playing = !paused
            showHud()
        }

        override fun seekStep(forward: Boolean, repeat: Boolean) = onSeekKey(forward, repeat)

        override fun seekTo(positionMs: Long, done: Boolean) {
            seekCommit?.cancel()
            if (done) commitSeek(positionMs) else {
                seekTarget = positionMs
                hud.seekTargetMs = positionMs
            }
            scheduleHide()
        }

        override fun exit() = finish(null)

        override fun selectAudio(id: String) {
            mpv.set("aid", id)
            tracks.firstOrNull { it.type == "audio" && it.id == id }?.language?.let { settings.audioLanguage.set(shortCode(it)) }
            refreshTracks()
        }

        override fun selectSubtitle(id: String?) {
            subtitlesChosen = true
            when {
                id == null -> {
                    mpv.set("sid", "no")
                    settings.subtitleLanguage.set("")
                }
                id.startsWith(ADDON) -> addonSubtitles.getOrNull(id.removePrefix(ADDON).toInt())?.let {
                    loadAddonSubtitle(it)
                    settings.subtitleLanguage.set(shortCode(it.lang))
                }
                else -> {
                    mpv.set("sid", id)
                    tracks.firstOrNull { it.type == "sub" && it.id == id }?.language?.let { settings.subtitleLanguage.set(shortCode(it)) }
                }
            }
            refreshTracks()
        }

        override fun shiftSubtitles(deltaMs: Long?) {
            subtitleOffsetMs = deltaMs?.let { subtitleOffsetMs + it } ?: 0L
            mpv.set("sub-delay", "%.2f".format(Locale.ROOT, subtitleOffsetMs / 1000.0))
            hud.subtitleOffsetMs = subtitleOffsetMs
        }

        override fun setSubtitleScale(scale: Float) {
            settings.subtitleScale.set(scale)
            hud.subtitleScale = scale
            subtitleStyle().forEach(mpv::set)
        }

        override fun setSubtitleBox(box: Boolean) {
            settings.subtitleBox.set(box)
            hud.subtitleBox = box
            subtitleStyle().forEach(mpv::set)
        }

        override fun loadSources() = loadHudSources()

        override fun switchSource(index: Int) {
            val stream = hudStreams.getOrNull(index) ?: return
            val (url, headers) = playUrl(stream) ?: return
            if (url == request.url) {
                hud.panel = null
                hud.message = "This source is already playing"
                return
            }
            finish(
                request.copy(
                    url = url,
                    headers = headers,
                    subtitles = stream.subtitles,
                    bingeGroup = stream.behaviorHints.bingeGroup,
                    quality = StreamFacts.of(stream).label,
                ),
            )
        }

        override fun setResizeMode(mode: Int) {
            mpv.set("keepaspect", if (mode == PlayerHudState.RESIZE_STRETCH) "no" else "yes")
            mpv.set("panscan", if (mode == PlayerHudState.RESIZE_ZOOM) "1.0" else "0.0")
            hud.resizeMode = mode
        }

        override fun setSpeed(speed: Float) {
            mpv.set("speed", speed.toString())
            hud.speed = speed
        }

        override fun setStartBuffer(ms: Int) {
            settings.startBufferMs.set(ms)
            hud.startBufferMs = ms
            hud.message = "Applies the next time a video starts"
        }

        override fun copyReport() {
            val text = "StreamHub playback report\n" + request.title + (request.subtitle?.let { " · $it" } ?: "") + "\n" +
                (request.quality?.let { "Source: $it\n" } ?: "") + statistics().joinToString("\n") { (label, value) -> "$label: $value" }
            runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
            hud.message = "Playback report copied"
        }

        override fun restart() {
            commitSeek(0)
            mpv.set("pause", "no")
            hud.panel = null
            hud.message = "Started from the beginning"
        }

        override fun download() = downloadCurrent()

        override fun setSleep(minutes: Int) {
            sleepJob?.cancel()
            sleepAtEnd = minutes == PlayerHudState.SLEEP_END
            hud.sleepMinutes = minutes
            if (minutes > 0) {
                sleepJob = scope.launch {
                    delay(minutes * 60_000L)
                    mpv.set("pause", "yes")
                    saveProgress()
                    hud.sleepMinutes = 0
                    showHud()
                    hud.message = "Sleep timer: paused"
                }
            }
            hud.message = when {
                minutes == 0 -> "Sleep timer off"
                sleepAtEnd -> "Playback stops at the end of this video"
                else -> "Pauses in $minutes minutes"
            }
        }

        override fun retry() {
            hud.problem = null
            open()
        }

        override fun repair() {
            container.homeServer.idOf(request.url)?.let { io.github.sreepv43.streamhub.ui.components.StreamActions.repair(context, it) }
            finish(null)
        }

        override fun dismissProblem() {
            if (hud.problem?.buffering == true) bufferingDismissed = true
            hud.problem = null
            showHud()
        }
    }

    private fun refreshTracks() {
        scope.launch {
            delay(150)
            tracks = withContext(Dispatchers.IO) { readTracks() }
            updateHud()
        }
    }

    // ---- Subtitles -------------------------------------------------------------------------------

    /** "eng" → "en", the form Settings uses. */
    private fun shortCode(code: String): String =
        Locale.getISOLanguages().firstOrNull { it == code || runCatching { Locale(it).isO3Language }.getOrNull() == code } ?: code

    private fun loadAddonSubtitle(subtitle: Subtitle) {
        val loaded = tracks.firstOrNull { it.external == subtitle.url }
        if (loaded != null) mpv.set("sid", loaded.id)
        else mpv.commandAsync("sub-add", subtitle.url, "select", "From an addon", subtitle.lang)
    }

    /** With a subtitle language chosen in Settings and none like it in the video, the first addon subtitle in it. */
    private fun chooseAddonSubtitle() {
        val wanted = settings.subtitleLanguage.value.ifEmpty { return }
        if (subtitlesChosen || addonSubtitles.isEmpty()) return
        scope.launch {
            val now = withContext(Dispatchers.IO) { readTracks() }
            if (now.isEmpty() || subtitlesChosen) return@launch // Not open yet: asked again when it is.
            if (now.any { it.type == "sub" && it.language?.let(::shortCode) == wanted }) return@launch
            addonSubtitles.firstOrNull { shortCode(it.lang) == wanted }?.let {
                subtitlesChosen = true
                loadAddonSubtitle(it)
            }
        }
    }

    // ---- Seeking ---------------------------------------------------------------------------------

    fun onSeekKey(forward: Boolean, repeat: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (repeat && now - lastSeekRepeatAt < SEEK_REPEAT_MS) return
        lastSeekRepeatAt = now
        val base = (if (forward) settings.seekForwardSeconds.value else settings.seekBackSeconds.value) * 1_000L
        val delta = seekSteps.next(forward, base, settings.seekAcceleration.value)
        val from = seekTarget ?: positionMs.also { seekFrom = it }
        var target = (from + delta).coerceAtLeast(0)
        if (durationMs > 0) target = target.coerceAtMost((durationMs - 1_000).coerceAtLeast(0))
        seekTarget = target
        hud.seekTargetMs = target
        if (!hud.controlsVisible) {
            seekLabel = (if (target >= seekFrom) "⏩  " else "⏪  ") + SeekSteps.describe(target - seekFrom) +
                "      " + formatTime(target) + if (durationMs > 0) " / " + formatTime(durationMs) else ""
        }
        seekCommit?.cancel()
        seekCommit = scope.launch {
            delay(SEEK_COMMIT_MS)
            commitSeek(target)
            delay(SEEK_LABEL_MS)
            seekLabel = null
        }
    }

    private fun commitSeek(target: Long) {
        seekTarget = null
        hud.seekTargetMs = null
        positionMs = target
        hud.positionMs = target
        mpv.commandAsync("seek", "%.3f".format(Locale.ROOT, target / 1000.0), "absolute")
    }

    // ---- Other sources ---------------------------------------------------------------------------

    private fun playUrl(stream: Stream): Pair<String, Map<String, String>>? = when (val target = StreamResolver.resolve(stream)) {
        is PlaybackTarget.Direct -> target.url to target.headers
        is PlaybackTarget.Torrent -> TorrentLinks.logicalUrl(target.source, target.fileIdx) to emptyMap()
        else -> null
    }

    private fun loadHudSources() {
        val h = hud
        if (h.sources != null || sourcesJob?.isActive == true) return
        val type = request.type
        val videoId = request.videoId
        if (type == null || videoId == null) {
            h.sourcesMessage = "Other sources aren't available for this video (it was opened from a file or a link)."
            h.sources = emptyList()
            return
        }
        h.sourcesMessage = "Asking your addons for sources…"
        sourcesJob = scope.launch {
            val found = coroutineScope {
                container.addons.streamAddons(type, videoId).map { addon ->
                    async {
                        withTimeoutOrNull(STREAMS_TIMEOUT_MS) { runCatching { container.addons.streams(addon, type, videoId) }.getOrNull() }
                    }
                }.awaitAll().filterNotNull()
            }
            val addonOf = HashMap<Stream, String>()
            found.forEach { result -> result.streams.forEach { addonOf.putIfAbsent(it, result.addon.manifest.name) } }
            val ranked = StreamRanking.rank(found.flatMap { it.streams }, settings.maxResolution.value, settings.surroundPassthrough.value)
                .filter { playUrl(it) != null }.distinctBy { playUrl(it)?.first }.take(MAX_SOURCES)
            hudStreams = ranked
            h.sourcesMessage = if (ranked.isEmpty()) "Your addons found no other sources for this video." else null
            h.sources = ranked.mapIndexed { i, stream ->
                val facts = StreamFacts.of(stream)
                HudSource(
                    badge = facts.quality ?: "—",
                    headline = facts.headline.ifEmpty { stream.name?.lineSequence()?.firstOrNull() ?: "Stream" },
                    detail = listOfNotNull(
                        facts.languages.joinToString(", ").ifEmpty { null },
                        facts.audio,
                        facts.codec,
                        facts.sizeBytes?.let(::size),
                        addonOf[stream],
                    ).joinToString(" · "),
                    note = when {
                        !StreamResolver.isTorrent(stream) -> "Direct link"
                        facts.seeders == null -> "Seeders not reported"
                        facts.seeders == 0 -> "No seeders reported: may not start"
                        else -> "${facts.seeders} seeders"
                    },
                    playing = playUrl(stream)?.first == request.url,
                    suggested = i == 0,
                )
            }
        }
    }

    private fun downloadCurrent() {
        if (request.url.startsWith("file:")) {
            hud.message = "This video is already a download"
            return
        }
        scope.launch {
            val location = settings.downloadLocation.value ?: withContext(Dispatchers.IO) { container.storage.defaultLocation() }
            container.downloader.enqueue(
                title = request.title,
                subtitle = request.subtitle,
                poster = request.poster,
                metaId = request.metaId,
                type = request.type,
                videoId = request.videoId,
                url = request.url,
                headers = request.headers,
                suggestedFileName = null,
                location = location,
            )
            hud.panel = null
            hud.message = "Downloading to ${location.label}"
        }
    }

    // ---- Up next / skip intro --------------------------------------------------------------------

    private fun findNextEpisode() {
        val metaId = request.metaId ?: return
        val videoId = request.videoId ?: return
        if (request.type != "series") return
        scope.launch {
            val meta = runCatching { container.addons.meta("series", metaId) }.getOrNull() ?: return@launch
            nextEpisode = Episodes.after(meta.videos, videoId)
        }
    }

    private fun updateUpNextAndSkipIntro() {
        if (durationMs <= 0 || !firstFrameShown) return
        if (!markedWatched && positionMs >= durationMs * WATCHED_FRACTION) {
            markedWatched = true
            request.type?.let { type -> (request.videoId ?: request.metaId)?.let { container.trakt.markWatched(type, it) } }
        }
        val episode = durationMs > MIN_EPISODE_MS
        if (!upNextShown && nextEpisode != null && settings.autoplayNext.value && episode && durationMs - positionMs <= UP_NEXT_BEFORE_END_MS) {
            showUpNext()
        }
        val metaId = request.metaId
        skipIntroShown = request.type == "series" && metaId != null && !skipIntroDismissed && !upNextShown &&
            settings.introSkipSeconds.value > 0 && episode && inIntroWindow(metaId)
    }

    private fun inIntroWindow(metaId: String): Boolean {
        val learned = container.introMemory.startFor(metaId)
        return if (learned != null) positionMs in (learned - 5_000)..(learned + 30_000) else positionMs in 15_000L..180_000L
    }

    fun skipIntro() {
        val metaId = request.metaId ?: return
        container.introMemory.remember(metaId, positionMs)
        commitSeek(positionMs + settings.introSkipSeconds.value * 1_000L)
        dismissSkipIntro()
    }

    private fun dismissSkipIntro() {
        skipIntroDismissed = true
        skipIntroShown = false
    }

    private fun showUpNext() {
        val next = nextEpisode ?: return
        upNextShown = true
        val label = Episodes.label(next)
        nextResolve = scope.launch {
            nextRequest = runCatching { resolveNext(next) }.getOrNull()
            if (nextRequest == null) {
                nextCountdown?.cancel()
                upNextText = "No stream found for $label"
                delay(5_000)
                cancelNext()
            }
        }
        nextCountdown = scope.launch {
            for (seconds in UP_NEXT_COUNTDOWN_S downTo 1) {
                upNextText = "Up next: $label\nPlaying in $seconds s   ·   Enter: play now   ·   Esc: cancel"
                delay(1_000)
            }
            playNext()
        }
    }

    private fun cancelNext() {
        upNextCancelled = true
        nextCountdown?.cancel()
        upNextText = null
    }

    fun playNext() {
        if (startingNext) return
        startingNext = true
        nextCountdown?.cancel()
        scope.launch {
            if (nextRequest == null) {
                upNextText = "Finding a stream for the next episode…"
                nextResolve?.join()
            }
            finish(nextRequest)
        }
    }

    private suspend fun resolveNext(next: Video): PlayRequest? {
        val type = request.type ?: return null
        container.media.nextFile(request.url, request.metaId, next.id)?.let { file ->
            val (url, headers) = container.media.address(file)
            return request.copy(
                url = url, headers = headers, subtitle = Episodes.label(next), subtitles = emptyList(),
                videoId = next.id, bingeGroup = null, quality = file.details,
            )
        }
        val streams = coroutineScope {
            container.addons.streamAddons(type, next.id).map { addon ->
                async { withTimeoutOrNull(STREAMS_TIMEOUT_MS) { runCatching { container.addons.streams(addon, type, next.id).streams }.getOrNull() }.orEmpty() }
            }.awaitAll().flatten()
        }
        val stream = StreamRanking.next(streams, request.bingeGroup, settings.maxResolution.value, settings.surroundPassthrough.value) ?: return null
        val (url, headers) = playUrl(stream) ?: return null
        return request.copy(
            url = url,
            headers = headers,
            subtitle = Episodes.label(next),
            subtitles = stream.subtitles,
            videoId = next.id,
            bingeGroup = stream.behaviorHints.bingeGroup,
            quality = StreamFacts.of(stream).label,
        )
    }

    // ---- Leaving ---------------------------------------------------------------------------------

    private fun saveProgress() {
        val metaId = request.metaId ?: return
        val videoId = request.videoId ?: return
        if (durationMs <= 0 || !firstFrameShown) return
        container.history.record(
            WatchEntry(
                metaId = metaId,
                type = request.type ?: "movie",
                name = request.title,
                poster = request.poster,
                videoId = videoId,
                videoTitle = request.subtitle,
                positionMs = positionMs,
                durationMs = durationMs,
                // A file opened from the computer has no title page to come back to; it still resumes.
                hidden = metaId.startsWith("file:"),
            ),
        )
    }

    private fun deleteIfWatched() {
        if (!settings.deleteAfterWatching.value || durationMs <= 0 || positionMs < durationMs * WATCHED_FRACTION) return
        val item = container.downloads.items.value.firstOrNull { it.fileUri == request.url && it.status == DownloadItem.Status.COMPLETED } ?: return
        container.downloader.remove(item.id, deleteFile = true)
        Messages.show("Deleted the download of ${item.title} after watching")
    }

    private fun finish(next: PlayRequest?) {
        if (!finished) onFinish(next)
    }

    /** Saves the place and stops; the session can't be used afterwards. */
    fun close() {
        if (finished) return
        finished = true
        saveProgress()
        scope.cancel()
        mpv.close()
        deleteIfWatched()
    }

    private fun formatTime(ms: Long) = formatClock(ms)

    private fun formatAhead(ms: Long): String {
        val total = ms / 1000
        return if (total >= 60) "${total / 60}m ${"%02d".format(total % 60)}s" else "${total}s"
    }

    private companion object {
        const val ADDON = "addon:"
        const val POLL_MS = 250L
        const val MAX_SUBTITLES = 40
        const val MAX_SOURCES = 30
        const val RESUME_MIN_MS = 30_000L
        const val PROGRESS_SAVE_INTERVAL_MS = 10_000L
        const val STREAMS_TIMEOUT_MS = 15_000L
        const val SEEK_COMMIT_MS = 500L
        const val SEEK_LABEL_MS = 1_200L
        const val SEEK_REPEAT_MS = 250L
        const val HUD_HIDE_MS = 4_000L
        const val BUFFERING_PROBLEM_MS = 8_000L
        const val UP_NEXT_BEFORE_END_MS = 40_000L
        const val UP_NEXT_COUNTDOWN_S = 10
        const val MIN_EPISODE_MS = 5 * 60_000L
        const val WATCHED_FRACTION = 0.9
        const val TORRENT_START_BYTES = 8f * 1024 * 1024
    }
}
