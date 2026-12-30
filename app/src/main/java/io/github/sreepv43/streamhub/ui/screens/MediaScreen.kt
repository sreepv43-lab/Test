package io.github.sreepv43.streamhub.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sreepv43.streamhub.addon.Meta
import io.github.sreepv43.streamhub.container
import io.github.sreepv43.streamhub.data.LibraryItem
import io.github.sreepv43.streamhub.media.MediaActivity
import io.github.sreepv43.streamhub.media.MediaCatalog
import io.github.sreepv43.streamhub.media.MediaLibrary
import io.github.sreepv43.streamhub.media.MediaRow
import io.github.sreepv43.streamhub.media.MediaState
import io.github.sreepv43.streamhub.media.MediaTitle
import io.github.sreepv43.streamhub.ui.AppColors
import io.github.sreepv43.streamhub.ui.DEVICE
import io.github.sreepv43.streamhub.ui.LocalCinema
import io.github.sreepv43.streamhub.ui.TvScrolling
import io.github.sreepv43.streamhub.ui.components.FlatButton
import io.github.sreepv43.streamhub.ui.components.FlatChip
import io.github.sreepv43.streamhub.ui.components.LocalFocusKeyScope
import io.github.sreepv43.streamhub.ui.components.MediaAccessDialog
import io.github.sreepv43.streamhub.ui.components.MediaFiles
import io.github.sreepv43.streamhub.ui.components.MediaFilesDialog
import io.github.sreepv43.streamhub.ui.components.MediaPlacesDialog
import io.github.sreepv43.streamhub.ui.components.PosterCard
import io.github.sreepv43.streamhub.ui.components.PosterRow
import io.github.sreepv43.streamhub.ui.components.PosterWidth
import io.github.sreepv43.streamhub.ui.components.SeeAllCard
import io.github.sreepv43.streamhub.ui.components.StreamActions
import io.github.sreepv43.streamhub.ui.components.alignRowOnFocus
import io.github.sreepv43.streamhub.ui.components.rememberFolderChooser
import io.github.sreepv43.streamhub.ui.components.tvRow
import io.github.sreepv43.streamhub.ui.components.videos
import kotlinx.coroutines.delay

/** Only what is in [place] (a drive, or the Home Server); null: everything. */
private fun MediaState.at(place: String?): MediaState = if (place == null) this else copy(
    titles = titles.mapNotNull { t -> t.items.filter { it.placeId == place }.ifEmpty { null }?.let { t.copy(items = it) } },
    others = others.filter { it.placeId == place },
    items = items.filter { it.placeId == place },
)

/**
 * The films and series on this device's drives and the Home Server, laid out like Home: rows of
 * posters, with a banner in the Cinema interface. OK opens the title's page (its files are offered
 * there); holding OK lists the files, to play one directly or to correct the title.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaScreen(onOpenMeta: (Meta) -> Unit, onSeeAll: (row: String, place: String?) -> Unit, onOpenLink: () -> Unit) {
    val context = LocalContext.current
    val container = context.container
    val media = container.media
    val all by media.state.collectAsStateWithLifecycle()
    val activity by media.activity.collectAsStateWithLifecycle()
    val myList by container.library.items.collectAsStateWithLifecycle()
    var needsAccess by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        media.opened()
        // A drive that is plugged in, or access allowed in Android's settings, is noticed soon.
        while (true) {
            val before = needsAccess
            needsAccess = container.storage.mediaNeedsAccess()
            if (before && !needsAccess) media.recheckPlaces()
            delay(WATCH_MS)
            media.recheckPlaces()
        }
    }

    val sources = remember(all) { all.items.groupBy { it.placeId }.map { (id, items) -> id to if (id == MediaLibrary.SERVER) container.homeServer.name() else items.first().where } }
    var chosenPlace by rememberSaveable { mutableStateOf<String?>(null) }
    val place = chosenPlace?.takeIf { id -> sources.size > 1 && sources.any { it.first == id } }
    val state = remember(all, place) { all.at(place) }
    val rows = remember(state) { MediaCatalog.rows(state.titles) }

    var files by remember { mutableStateOf<MediaFiles?>(null) }
    files?.let { shown -> MediaFilesDialog(shown, onDetails = shown.title?.let { t -> { onOpenMeta(t.meta) } }, onClose = { files = null }) }
    val addFolder = rememberFolderChooser {
        media.addFolder(it)
        StreamActions.toast(context, "Looking for films in ${it.name}…")
    }
    var showPlaces by remember { mutableStateOf(false) }
    if (showPlaces) MediaPlacesDialog(onAddFolder = { showPlaces = false; addFolder() }, onClose = { showPlaces = false })
    var allowing by remember { mutableStateOf(false) }
    if (allowing) MediaAccessDialog(onDismiss = { allowing = false })

    val listState = rememberLazyListState()
    val hero = if (LocalCinema.current) state.titles.filter { it.meta.background != null }.maxByOrNull { it.addedAt } else null
    // List positions: the banner (Cinema), the heading, then the rows.
    val headingIndex = if (hero != null) 1 else 0
    CompositionLocalProvider(LocalBringIntoViewSpec provides TvScrolling.None) {
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 20.dp, bottom = 48.dp)) {
            if (hero != null) {
                item(key = "hero") {
                    Column(Modifier.alignRowOnFocus(listState, 0, first = true)) {
                        Hero(
                            meta = hero.meta,
                            resume = null,
                            inMyList = myList.any { it.id == hero.meta.id },
                            onResume = {},
                            onDetails = { onOpenMeta(hero.meta) },
                            onToggleMyList = {
                                if (container.library.contains(hero.meta.id)) container.library.remove(hero.meta.id)
                                else container.library.add(LibraryItem(hero.meta.id, hero.meta.type, hero.meta.name, hero.meta.poster))
                            },
                            kicker = "NEWEST IN YOUR MEDIA",
                            onPlay = { StreamActions.playMedia(context, hero.items.first(), hero) }.takeUnless { hero.isSeries },
                        )
                    }
                }
            }
            item(key = "heading") {
                Column(Modifier.alignRowOnFocus(listState, headingIndex, first = hero == null).padding(top = if (hero != null) 18.dp else 0.dp, bottom = 6.dp)) {
                    Text("Media", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 24.dp))
                    Text(
                        statusLine(state, activity),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppColors.textDim,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    LazyRow(
                        Modifier.tvRow(),
                        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (needsAccess) {
                            item(key = "allow") { FlatButton("Allow access to drives", onClick = { allowing = true }, icon = Icons.Default.LockOpen, prominent = true, compact = true) }
                        }
                        item(key = "scan") { FlatButton("Scan now", onClick = { media.scanNow() }, icon = Icons.Default.Refresh, compact = true) }
                        item(key = "add") { FlatButton("Add folder", onClick = addFolder, icon = Icons.Default.CreateNewFolder, compact = true) }
                        item(key = "places") { FlatButton("Where to look", onClick = { showPlaces = true }, icon = Icons.Default.Storage, compact = true) }
                        item(key = "link") { FlatButton("Open a link", onClick = onOpenLink, icon = Icons.Default.Link, compact = true) }
                    }
                    if (sources.size > 1) {
                        LazyRow(
                            Modifier.tvRow(),
                            contentPadding = PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item(key = "all") { FlatChip("All", selected = place == null, onClick = { chosenPlace = null }) }
                            items(sources, key = { it.first }) { (id, label) -> FlatChip(label, selected = place == id, onClick = { chosenPlace = id }) }
                        }
                    }
                }
            }
            if (state.loaded && state.items.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when {
                                activity.scanning != null || activity.lastScan == 0L && !needsAccess -> "Looking for films…"
                                needsAccess -> "StreamHub isn't allowed to look at this $DEVICE's drives yet. Choose \"Allow access to drives\"."
                                else -> "No films found. Connect a drive with films, or add the folder they are in."
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text("Videos shorter than about 50 MB are left out, unless you add their folder yourself.", style = MaterialTheme.typography.bodySmall, color = AppColors.textDim)
                    }
                }
            }
            itemsIndexed(rows, key = { _, row -> row.id }, contentType = { _, _ -> "row" }) { i, row ->
                TitleRow(
                    row, Modifier.alignRowOnFocus(listState, headingIndex + 1 + i),
                    onOpen = { onOpenMeta(it.meta) }, onFiles = { files = MediaFiles(it, it.items) }, onSeeAll = { onSeeAll(row.id, place) },
                )
            }
            if (state.others.isNotEmpty()) {
                item(key = "others") {
                    Column(Modifier.alignRowOnFocus(listState, headingIndex + 1 + rows.size).padding(vertical = 10.dp)) {
                        Text("Other videos", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
                        Text(
                            if (activity.identifying > 0) "Still looking up titles…" else "No title found for these. OK plays; hold OK to choose the title.",
                            style = MaterialTheme.typography.bodySmall, color = AppColors.textDim, modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        CompositionLocalProvider(LocalFocusKeyScope provides "others") {
                            PosterRow {
                                items(state.others, key = { it.key }) { item ->
                                    PosterCard(
                                        title = item.name.title,
                                        image = null,
                                        landscape = true,
                                        caption = listOfNotNull(item.name.year?.toString(), if (item.name.isEpisode) "S${item.name.season} E${item.name.episode}" else null, item.where).joinToString(" · "),
                                        onClick = { StreamActions.playMedia(context, item, null) },
                                        onLongClick = { files = MediaFiles(null, listOf(item)) },
                                        focusKey = item.key,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun statusLine(state: MediaState, activity: MediaActivity): String {
    val films = state.titles.count { !it.isSeries }
    val series = state.titles.size - films
    val counts = listOfNotNull(
        if (films == 1) "1 movie" else "$films movies",
        "$series series".takeIf { series > 0 },
        "${videos(state.others.size)} without a title".takeIf { state.others.isNotEmpty() && activity.identifying == 0 },
    )
    val now = when {
        activity.scanning != null -> "Looking through ${activity.scanning}…"
        activity.identifying > 0 -> "Finding posters and details, ${activity.identifying} to go…"
        activity.problems.isNotEmpty() -> "Problem with " + activity.problems.entries.joinToString("; ") { "${it.key}: ${it.value}" }
        activity.lastScan > 0 -> "scanned " + ago(System.currentTimeMillis() - activity.lastScan)
        else -> null
    }
    return (counts + listOfNotNull(now)).joinToString(" · ")
}

private fun ago(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

@Composable
private fun TitleRow(row: MediaRow, modifier: Modifier, onOpen: (MediaTitle) -> Unit, onFiles: (MediaTitle) -> Unit, onSeeAll: () -> Unit) {
    Column(modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        Text(row.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
        Text(
            if (row.titles.size == 1) "1 title" else "${row.titles.size} titles",
            style = MaterialTheme.typography.bodySmall, color = AppColors.textDim, modifier = Modifier.padding(horizontal = 24.dp),
        )
        CompositionLocalProvider(LocalFocusKeyScope provides row.id) {
            PosterRow(startKey = row.titles.first().meta.id) {
                items(row.titles.take(ROW_LIMIT), key = { it.meta.id }, contentType = { "poster" }) { title ->
                    TitleCard(title, onOpen = { onOpen(title) }, onFiles = { onFiles(title) })
                }
                if (row.titles.size > SEE_ALL_FROM) item(key = "see-all") { SeeAllCard(onSeeAll) }
            }
        }
    }
}

@Composable
private fun TitleCard(title: MediaTitle, onOpen: () -> Unit, onFiles: () -> Unit) {
    val meta = title.meta
    PosterCard(
        title = meta.name,
        image = meta.poster,
        // The year, and what there is: the number of episodes, or the picture quality.
        caption = listOfNotNull(
            meta.releaseInfo?.takeIf { it.isNotBlank() },
            if (title.isSeries) title.items.distinctBy { it.name.season to it.name.episode }.size.let { if (it == 1) "1 episode" else "$it episodes" }
            else title.items.firstNotNullOfOrNull { it.details }?.substringBefore(" · "),
        ).joinToString(" · "),
        onClick = onOpen,
        onLongClick = onFiles,
        focusKey = meta.id,
    )
}

/** Every title of one row of the Media page. */
@Composable
fun MediaRowScreen(rowId: String, place: String?, onOpenMeta: (Meta) -> Unit) {
    val all by LocalContext.current.container.media.state.collectAsStateWithLifecycle()
    val row = remember(all, rowId, place) { MediaCatalog.rows(all.at(place).titles).firstOrNull { it.id == rowId } }
    var files by remember { mutableStateOf<MediaFiles?>(null) }
    files?.let { shown -> MediaFilesDialog(shown, onDetails = shown.title?.let { t -> { onOpenMeta(t.meta) } }, onClose = { files = null }) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(24.dp)) { Text(row?.title ?: "Media", style = MaterialTheme.typography.headlineSmall) }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(PosterWidth + 16.dp),
            contentPadding = PaddingValues(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().tvRow(),
        ) {
            items(row?.titles.orEmpty(), key = { it.meta.id }, contentType = { "poster" }) { title ->
                TitleCard(title, onOpen = { onOpenMeta(title.meta) }, onFiles = { files = MediaFiles(title, title.items) })
            }
        }
    }
}

private const val WATCH_MS = 5_000L
private const val ROW_LIMIT = 40
private const val SEE_ALL_FROM = 8
