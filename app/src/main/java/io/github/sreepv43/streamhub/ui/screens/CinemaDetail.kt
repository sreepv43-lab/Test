package io.github.sreepv43.streamhub.ui.screens

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import io.github.sreepv43.streamhub.ui.components.alignRowOnFocus
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import io.github.sreepv43.streamhub.addon.Meta
import io.github.sreepv43.streamhub.addon.PlaybackTarget
import io.github.sreepv43.streamhub.addon.Stream
import io.github.sreepv43.streamhub.addon.StreamFacts
import io.github.sreepv43.streamhub.addon.StreamResolver
import io.github.sreepv43.streamhub.container
import io.github.sreepv43.streamhub.ui.AppColors
import io.github.sreepv43.streamhub.ui.components.DialogShape
import io.github.sreepv43.streamhub.ui.components.FlatButton
import io.github.sreepv43.streamhub.ui.components.FlatChip
import io.github.sreepv43.streamhub.ui.components.RankedStreams
import io.github.sreepv43.streamhub.ui.components.StreamHandlers
import io.github.sreepv43.streamhub.ui.components.StreamsState
import io.github.sreepv43.streamhub.ui.components.panel
import io.github.sreepv43.streamhub.ui.components.streamKey
import io.github.sreepv43.streamhub.ui.components.tvFocus
import io.github.sreepv43.streamhub.ui.components.tvRow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.LaunchedEffect
import io.github.sreepv43.streamhub.download.DownloadItem
import io.github.sreepv43.streamhub.ui.components.DownloadedCopies
import io.github.sreepv43.streamhub.ui.components.StreamActions
import io.github.sreepv43.streamhub.ui.components.rememberCopies
import io.github.sreepv43.streamhub.ui.components.titleRef
import io.github.sreepv43.streamhub.ui.components.WatchContext
import io.github.sreepv43.streamhub.ui.components.rememberRatings
import io.github.sreepv43.streamhub.ui.components.ratingFacts
import androidx.compose.runtime.withFrameNanos
import io.github.sreepv43.streamhub.ui.components.AgeRatingBadge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon

/** How the source list is ordered. */
internal enum class SourceSort(val label: String) {
    Suggested("Suggested"),
    Smallest("Smallest file"),
    Seeders("Most seeders"),
}

/** One source card: the stream, what it says about itself and which addon found it. */
private class Source(val stream: Stream, val facts: StreamFacts, val addon: String, val torrent: Boolean)

/**
 * A movie (or one episode) in the Cinema interface: poster and details with Play suggested / Sources /
 * Download / My List, the cast, then every source as a card (quality, languages, audio, size, seeders)
 * that plays when selected, with separate Download and Details buttons, filters and sorting.
 * [streams] is null on a series' overview, whose seasons and episodes [extra] adds instead.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CinemaTitlePage(
    meta: Meta,
    subtitle: String?,
    streams: StreamsState?,
    handlers: StreamHandlers,
    resumeMs: Long?,
    inList: Boolean? = null,
    onToggleList: (() -> Unit)? = null,
    onTrailer: ((String) -> Unit)? = null,
    /** Opens a cast member's or director's films and series. */
    onOpenPerson: ((String) -> Unit)? = null,
    /** What is being watched, for downloads that start right away (with Undo) on the saved drive. */
    watch: WatchContext? = null,
    extra: LazyListScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val settings = context.container.settings
    val maxResolution by settings.maxResolution.flow.collectAsState()
    val passthrough by settings.surroundPassthrough.flow.collectAsState()
    val results = streams?.results.orEmpty()
    val ranked = streams?.let { RankedStreams.of(it.results, maxResolution, passthrough) }.orEmpty()
    val sources = remember(ranked, results) {
        val addonOf = HashMap<Stream, String>()
        results.forEach { r -> r.streams.forEach { addonOf.putIfAbsent(it, r.addon.manifest.name) } }
        // An addon listing the same stream twice would show two identical cards (and repeat a list key).
        ranked.distinctBy { streamKey(it) + addonOf[it] }
            .map { Source(it, StreamFacts.of(it), addonOf[it].orEmpty(), StreamResolver.isTorrent(it)) }
    }
    val best = remember(sources) {
        sources.firstOrNull { StreamResolver.resolve(it.stream).let { t -> t != null && t !is PlaybackTarget.External } }
    }

    var quality by rememberSaveable { mutableStateOf<String?>(null) }
    var language by rememberSaveable { mutableStateOf<String?>(null) }
    /** "atmos" or "dts": only sources with that sound. */
    var audio by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(SourceSort.Suggested) }
    var details by remember { mutableStateOf<Source?>(null) }
    // With a drive already chosen for downloads, Download starts at once; Back within a few
    // seconds undoes it. Otherwise the usual "Download to" choice opens.
    val savedLocation by settings.downloadLocation.collectAsState()
    var undo by remember { mutableStateOf<DownloadItem?>(null) }
    val download = { stream: Stream ->
        val location = savedLocation
        if (location == null || watch == null) handlers.onDownload(stream)
        else StreamActions.startDownload(context, stream, watch, location)?.let { undo = it }
    }
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(UNDO_MS)
            undo = null
        }
    }
    BackHandler(enabled = undo != null) {
        undo?.let { context.container.downloader.remove(it.id, deleteFile = true) }
        undo = null
        StreamActions.toast(context, "Download cancelled")
    }
    val shown = remember(sources, quality, language, audio, sort) {
        val filtered = sources.filter { s ->
            (quality == null || s.facts.quality == quality) && (language == null || language in s.facts.languages) &&
                (audio == null || (audio == AUDIO_ATMOS && s.facts.atmos) || (audio == AUDIO_DTS && s.facts.dts))
        }
        when (sort) {
            SourceSort.Suggested -> filtered
            SourceSort.Smallest -> filtered.sortedBy { it.facts.sizeBytes ?: Long.MAX_VALUE }
            SourceSort.Seeders -> filtered.sortedByDescending { if (it.torrent) it.facts.seeders ?: -1 else -1 }
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val firstSource = remember { FocusRequester() }
    // Copies already downloaded (TV, drives, Home Server) come before the sources.
    val copies = rememberCopies(remember(meta, watch?.videoId) { watch?.takeIf { streams != null }?.let { titleRef(meta, it.videoId) } })
    // List positions: header (with the cast and the buttons), (downloaded), sources title, filters, then the cards.
    val sourcesTitleIndex = 1 + (if (copies.isNotEmpty()) 1 else 0)

    // Play suggested (or, on a series, the first button) is selected when the page opens; not again
    // when coming back to it, where the shell restores the last selection.
    val primaryFocus = remember { FocusRequester() }
    var primaryFocused by remember { mutableStateOf(false) }
    var startFocusDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (startFocusDone) return@LaunchedEffect
        for (frame in 0 until START_FOCUS_FRAMES) {
            withFrameNanos { }
            // Once it has the selection, the remote is free to move it.
            if (primaryFocused) break
            runCatching { primaryFocus.requestFocus() }
        }
        startFocusDone = true
    }
    // OK on Play suggested before any source has arrived plays the best one as soon as it does.
    var playWhenReady by remember { mutableStateOf(false) }
    LaunchedEffect(best, playWhenReady) {
        val ready = best
        if (playWhenReady && ready != null) {
            playWhenReady = false
            handlers.onPlay(ready.stream)
        }
    }
    val loading = streams != null && best == null && streams.pending > 0

    details?.let { source ->
        SourceDetails(
            source,
            onPlay = { details = null; handlers.onPlay(source.stream) },
            onExternal = { details = null; handlers.onExternal(source.stream) },
            onClose = { details = null },
        )
    }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 40.dp)) {
        item(key = "header") {
            // Back up at the buttons: show the whole top of the page, not just the buttons.
            Box(Modifier.alignRowOnFocus(listState, 0, first = true)) { TitleHeader(
                meta = meta,
                subtitle = subtitle,
                best = best?.takeIf { streams != null },
                sourceCount = if (streams != null) sources.size else null,
                loading = loading,
                resumeMs = resumeMs,
                inList = inList,
                primaryFocus = primaryFocus,
                onPrimaryFocus = { primaryFocused = it },
                onPlay = {
                    val ready = best
                    when {
                        ready != null -> handlers.onPlay(ready.stream)
                        loading -> {
                            playWhenReady = true
                            StreamActions.toast(context, "Finding the best source…")
                        }
                        else -> StreamActions.toast(context, "No playable source found. Try Sources below.")
                    }
                },
                onSources = {
                    scope.launch {
                        listState.animateScrollToItem(sourcesTitleIndex)
                        runCatching { firstSource.requestFocus() }
                    }
                },
                onDownload = {
                    val ready = best
                    if (ready != null) download(ready.stream)
                    else StreamActions.toast(context, if (loading) "Finding the best source…" else "No source to download.")
                },
                onToggleList = onToggleList,
                onTrailer = onTrailer,
                onOpenPerson = onOpenPerson,
            ) }
        }
        if (copies.isNotEmpty()) {
            item(key = "downloaded") { DownloadedCopies(copies, watch, resumeMs) }
        }
        if (streams != null) {
            item(key = "sources-title") {
                Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 22.dp)) {
                    Text("Available sources", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Select a source to play it. Download and Details are separate buttons.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.textDim,
                    )
                }
            }
            item(key = "source-filters") {
                val qualities = remember(sources) { QUALITY_ORDER.filter { q -> sources.any { it.facts.quality == q } } }
                val languages = remember(sources) {
                    sources.flatMap { it.facts.languages }.groupingBy { it }.eachCount().entries
                        .sortedByDescending { it.value }.map { it.key }.take(MAX_LANGUAGE_CHIPS)
                }
                Column(
                    Modifier
                        // Keeps the "Available sources" heading in view above the filters.
                        .onFocusChanged { if (it.hasFocus) scope.launch { listState.animateScrollToItem(sourcesTitleIndex) } }
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (qualities.size > 1) {
                        ChipRow {
                            FlatChip("All quality", selected = quality == null, onClick = { quality = null })
                            qualities.forEach { q -> FlatChip(q, selected = quality == q, onClick = { quality = q }) }
                        }
                    }
                    if (languages.isNotEmpty()) {
                        // One line that scrolls sideways (the selection pulls it along); › shows there are more.
                        val languageScroll = rememberScrollState()
                        Box(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.tvRow().horizontalScroll(languageScroll),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                FlatChip("All languages", selected = language == null, onClick = { language = null })
                                languages.forEach { l -> FlatChip(l, selected = language == l, onClick = { language = l }) }
                            }
                            if (languageScroll.canScrollForward) {
                                Box(
                                    Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(40.dp)
                                        .background(AppColors.panelRaised, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "More languages", tint = AppColors.text)
                                }
                            }
                        }
                    }
                    // Sorting, then the sound filters (each on / off; one at a time).
                    val atmosCount = sources.count { it.facts.atmos }
                    val dtsCount = sources.count { it.facts.dts }
                    if (sources.size > 1 || atmosCount > 0 || dtsCount > 0 || audio != null) {
                        ChipRow {
                            if (sources.size > 1) {
                                SourceSort.entries.forEach { s -> FlatChip(s.label, selected = sort == s, onClick = { sort = s }) }
                            }
                            if (atmosCount > 0 || audio == AUDIO_ATMOS) {
                                FlatChip("Atmos ($atmosCount)", selected = audio == AUDIO_ATMOS, onClick = {
                                    audio = if (audio == AUDIO_ATMOS) null else AUDIO_ATMOS
                                })
                            }
                            if (dtsCount > 0 || audio == AUDIO_DTS) {
                                FlatChip("DTS ($dtsCount)", selected = audio == AUDIO_DTS, onClick = {
                                    audio = if (audio == AUDIO_DTS) null else AUDIO_DTS
                                })
                            }
                        }
                    }
                }
            }
            if (streams.noAddons) {
                item(key = "no-addons") {
                    Text(
                        "No installed addon provides streams for this title. Install a stream addon in Addons.",
                        color = AppColors.textDim,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                }
            } else if (shown.isEmpty() && sources.isNotEmpty()) {
                item(key = "none-match") {
                    Text("No source matches these filters.", color = AppColors.textDim, modifier = Modifier.padding(horizontal = 24.dp))
                }
            }
            items(shown, key = { "src-" + streamKey(it.stream) + it.addon }) { source ->
                SourceCard(
                    source,
                    suggested = source === best,
                    modifier = if (source === shown.first()) Modifier.focusRequester(firstSource) else Modifier,
                    onPlay = { handlers.onPlay(source.stream) },
                    onDownload = { download(source.stream) },
                    onDetails = { details = source },
                )
            }
            if (streams.pending > 0) {
                item(key = "pending") {
                    Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), color = AppColors.accent)
                        Text("  Asking ${streams.pending} addon(s) for sources…", color = AppColors.textDim)
                    }
                }
            }
            val failed = results.filter { it.error != null }
            if (failed.isNotEmpty()) {
                item(key = "failed") {
                    Text(
                        "No answer from " + failed.joinToString { it.addon.manifest.name },
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.textDim,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
            if (sources.isNotEmpty()) {
                item(key = "sources-note") {
                    Text(
                        "Seeders don't guarantee speed. Quality, languages and audio are as the addon describes them.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.textDim,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            }
        }
        extra()
    }
    undo?.let { item ->
        Text(
            "Downloading to ${item.location.label}. Press Back within ${UNDO_MS / 1000} seconds to undo.",
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(24.dp)
                .background(AppColors.panelRaised, RoundedCornerShape(14.dp))
                .border(1.dp, AppColors.accent, RoundedCornerShape(14.dp))
                .padding(horizontal = 22.dp, vertical = 14.dp),
        )
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.tvRow(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun TitleHeader(
    meta: Meta,
    subtitle: String?,
    best: Source?,
    sourceCount: Int?,
    loading: Boolean,
    resumeMs: Long?,
    inList: Boolean?,
    primaryFocus: FocusRequester,
    onPrimaryFocus: (Boolean) -> Unit,
    onPlay: () -> Unit,
    onSources: () -> Unit,
    onDownload: () -> Unit,
    onToggleList: (() -> Unit)?,
    onTrailer: ((String) -> Unit)?,
    onOpenPerson: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    val pageColor = AppColors.background
    Box(Modifier.fillMaxWidth()) {
        meta.background?.let {
            AsyncImage(
                model = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .drawWithContent {
                        drawContent()
                        // A quiet backdrop: the page colour over most of it, fading out at the bottom.
                        drawRect(Brush.horizontalGradient(0f to pageColor, 0.5f to pageColor.copy(alpha = 0.88f), 1f to pageColor.copy(alpha = 0.55f)))
                        drawRect(Brush.verticalGradient(0.5f to Color.Transparent, 1f to pageColor))
                    },
            )
        }
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp, bottom = 12.dp)) {
            Row {
                Box(
                    Modifier
                        .width(180.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AppColors.panelRaised),
                ) {
                    meta.poster?.let {
                        AsyncImage(model = it, contentDescription = meta.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                }
                Column(Modifier.padding(start = 28.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val eyebrow = listOfNotNull(
                        meta.genres.take(2).joinToString(" / ").ifEmpty { null },
                        if (meta.type == "series") "Series" else "Movie",
                    ).joinToString(" · ").uppercase()
                    Text(eyebrow, fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold, color = AppColors.accent)
                    Text(
                        meta.name,
                        fontFamily = FontFamily.Serif,
                        fontSize = 40.sp,
                        lineHeight = 44.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    subtitle?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = AppColors.text) }
                    val ratings = rememberRatings(meta.id)
                    val facts = listOfNotNull(meta.imdbRating?.takeIf { it.isNotBlank() }?.let { "★ $it" }) +
                        ratingFacts(ratings) +
                        listOfNotNull(
                            meta.releaseInfo?.takeIf { it.isNotBlank() },
                            meta.runtime?.takeIf { it.isNotBlank() },
                        )
                    if (facts.isNotEmpty() || ratings?.certification != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ratings?.certification?.let { AgeRatingBadge(it, Modifier.padding(end = 14.dp)) }
                            Text(facts.joinToString("    "), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    meta.description?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = AppColors.textDim, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                    if (meta.director.isNotEmpty()) {
                        Row {
                            Text("Directed by ", style = MaterialTheme.typography.bodyMedium)
                            Text(meta.director.take(2).joinToString(", "), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = AppColors.accent)
                        }
                    }
                    if (meta.director.isNotEmpty() || meta.cast.isNotEmpty()) Credits(meta, onOpenPerson)
                }
            }
            // The actions under the poster: Play suggested / Sources / Download, then My List / Trailer.
            val trailer = meta.trailers.firstOrNull { it.type == null || it.type == "Trailer" }?.source
            val playable = sourceCount != null
            val primary = Modifier.focusRequester(primaryFocus).onFocusChanged { onPrimaryFocus(it.isFocused) }
            Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (playable) {
                    Row(Modifier.tvRow(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FlatButton(if (resumeMs != null) "Resume" else "Play suggested", onClick = onPlay, icon = Icons.Default.PlayArrow, prominent = true, modifier = primary)
                        FlatButton(if (sourceCount!! > 0) "Sources ($sourceCount)" else "Sources", onClick = onSources, icon = Icons.AutoMirrored.Filled.List)
                        FlatButton("Download", onClick = onDownload, icon = Icons.Default.Download)
                    }
                }
                val hasList = inList != null && onToggleList != null
                if (hasList || (trailer != null && onTrailer != null)) {
                    Row(Modifier.tvRow(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (inList != null && onToggleList != null) {
                            FlatButton(
                                if (inList) "In My List" else "My List",
                                onClick = onToggleList,
                                icon = if (inList) Icons.Default.Check else Icons.Default.Add,
                                modifier = if (playable) Modifier else primary,
                            )
                        }
                        if (trailer != null && onTrailer != null) {
                            FlatButton(
                                "Trailer (YouTube)",
                                onClick = { onTrailer(trailer) },
                                icon = Icons.Default.Movie,
                                modifier = if (playable || hasList) Modifier else primary,
                            )
                        }
                    }
                }
                val caption = buildList {
                    best?.facts?.let { f ->
                        f.quality?.let(::add)
                        f.audio?.let(::add)
                        f.sizeBytes?.let { add(Formatter.formatShortFileSize(context, it)) }
                        add("Suggested source")
                    }
                    if (best == null && loading) add("Finding sources…")
                    resumeMs?.let { add("Resumes from ${clock(it)}") }
                }
                if (caption.isNotEmpty()) {
                    Text(caption.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = AppColors.textDim)
                }
            }
        }
    }
}

/** Director and cast as small cards (the cast with their initials). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Credits(meta: Meta, onOpenPerson: ((String) -> Unit)?) {
    Column(Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Cast & creators", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (onOpenPerson != null) {
                Text("SELECT A NAME TO SEE THEIR FILMS", fontSize = 11.sp, letterSpacing = 1.5.sp, color = AppColors.textDim)
            }
        }
        FlowRow(
            Modifier.padding(top = 10.dp).tvRow(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val shape = RoundedCornerShape(12.dp)
            fun Modifier.person(name: String) =
                if (onOpenPerson == null) this
                else tvFocus(shape, key = "person-$name").clip(shape).clickable { onOpenPerson(name) }
            meta.director.take(2).forEach { name ->
                Column(Modifier.person(name).panel(shape).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text("Director", style = MaterialTheme.typography.bodySmall, color = AppColors.textDim)
                    Text("$name →", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = AppColors.accent)
                }
            }
            meta.cast.take(MAX_CAST).forEach { name ->
                Row(Modifier.person(name).panel(shape).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(34.dp).background(AppColors.panelRaised, CircleShape), contentAlignment = Alignment.Center) {
                        Text(initials(name), fontSize = 12.sp, fontFamily = FontFamily.Serif)
                    }
                    Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 10.dp))
                }
            }
        }
    }
}

@Composable
private fun SourceCard(
    source: Source,
    suggested: Boolean,
    modifier: Modifier,
    onPlay: () -> Unit,
    onDownload: () -> Unit,
    onDetails: () -> Unit,
) {
    val context = LocalContext.current
    val facts = source.facts
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier
                .weight(1f)
                .heightIn(min = 84.dp)
                .tvFocus(shape, scale = 1.02f, key = streamKey(source.stream))
                .clip(shape)
                .panel(shape)
                .then(if (suggested) Modifier.border(1.dp, AppColors.accent, shape) else Modifier)
                .clickable(onClick = onPlay)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(width = 58.dp, height = 40.dp).background(AppColors.panelRaised, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(facts.quality ?: "—", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        facts.headline.ifEmpty { source.stream.name?.lineSequence()?.firstOrNull() ?: "Stream" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (suggested) {
                        Text(
                            "Suggested",
                            fontSize = 11.sp,
                            color = AppColors.accent,
                            modifier = Modifier
                                .padding(start = 10.dp)
                                .background(AppColors.panelRaised, RoundedCornerShape(5.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                if (facts.languages.isNotEmpty()) {
                    Text(facts.languages.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = AppColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    listOfNotNull(facts.audio, facts.codec, source.addon.ifEmpty { null }).joinToString(" · ").ifEmpty { "No details from the addon" },
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                facts.sizeBytes?.let { Text(Formatter.formatShortFileSize(context, it), fontWeight = FontWeight.Bold) }
                Text(
                    when {
                        !source.torrent -> "Direct link"
                        facts.seeders != null -> "${facts.seeders} seeders"
                        else -> "Availability unknown"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (source.torrent && facts.seeders != null) Color(0xFF92D5B5) else AppColors.textDim,
                )
                Text("▶ Play", style = MaterialTheme.typography.bodySmall, color = AppColors.accent)
            }
        }
        Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlatButton("Download", onClick = onDownload, icon = Icons.Default.Download, compact = true)
            FlatButton("Details", onClick = onDetails, icon = Icons.Default.Info, compact = true)
        }
    }
}

/** Everything the addon said about a source, plus Play and the external player. */
@Composable
private fun SourceDetails(source: Source, onPlay: () -> Unit, onExternal: () -> Unit, onClose: () -> Unit) {
    val stream = source.stream
    AlertDialog(
        containerColor = AppColors.panel,
        shape = DialogShape,
        onDismissRequest = onClose,
        title = { Text(source.facts.headline.ifEmpty { "Source details" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOfNotNull(
                    "From" to source.addon.ifEmpty { null },
                    "Type" to if (source.torrent) "Torrent (streams while it downloads)" else "Direct link",
                    "Languages" to source.facts.languages.joinToString(", ").ifEmpty { null },
                    "Audio" to source.facts.audio,
                    "Video" to source.facts.codec,
                    "File" to stream.behaviorHints.filename,
                    "Name" to stream.name,
                    "Description" to stream.details,
                ).filter { it.second != null }.forEach { (label, value) ->
                    Column {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = AppColors.textDim)
                        Text(value!!, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(modifier = Modifier.tvFocus(), onClick = onExternal) { Text("External player") }
                TextButton(modifier = Modifier.tvFocus(), onClick = onPlay) { Text("Play") }
            }
        },
        dismissButton = {
            TextButton(modifier = Modifier.tvFocus(), onClick = onClose) { Text("Close") }
        },
    )
}

private fun initials(name: String): String =
    name.split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }

private fun clock(ms: Long): String {
    val total = ms / 1000
    return if (total >= 3600) "%d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    else "%d:%02d".format(total / 60, total % 60)
}

private const val START_FOCUS_FRAMES = 90
private const val AUDIO_ATMOS = "atmos"
private const val AUDIO_DTS = "dts"
private const val UNDO_MS = 8_000L
private val QUALITY_ORDER = listOf("4K", "1440p", "1080p", "720p", "SD")
private const val MAX_LANGUAGE_CHIPS = 8
private const val MAX_CAST = 6
