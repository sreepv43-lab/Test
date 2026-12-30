package io.github.sreepv43.streamhub.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.sreepv43.streamhub.addon.Meta
import io.github.sreepv43.streamhub.container
import io.github.sreepv43.streamhub.media.MediaItem
import io.github.sreepv43.streamhub.media.MediaTitle
import io.github.sreepv43.streamhub.ui.AppColors
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The files behind a title (or one video without a title), to play one directly or to correct what it is. */
data class MediaFiles(val title: MediaTitle?, val items: List<MediaItem>)

@Composable
fun MediaFilesDialog(files: MediaFiles, onDetails: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val media = context.container.media
    val first = remember { FocusRequester() }
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        ChooseTitleDialog(
            initial = files.items.first().name.title,
            onChosen = { meta ->
                files.items.distinctBy { it.lookupKey }.forEach { media.choose(it, meta) }
                onClose()
            },
            onClose = { choosing = false },
        )
        return
    }
    AlertDialog(
        containerColor = AppColors.panel,
        shape = DialogShape,
        onDismissRequest = onClose,
        title = { Text(files.title?.meta?.name ?: files.items.first().name.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(files.items, key = { it.key }) { item ->
                    val name = item.name
                    ListRow(
                        icon = Icons.Default.PlayArrow,
                        title = if (name.isEpisode) "Season ${name.season} · Episode ${name.episode}" else "Play",
                        detail = listOfNotNull(item.details, Formatter.formatShortFileSize(context, item.sizeBytes), item.where, item.fileName).joinToString(" · "),
                        modifier = if (item === files.items.first()) Modifier.focusRequester(first) else Modifier,
                    ) {
                        onClose()
                        StreamActions.playMedia(context, item, files.title)
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FlatButton(if (files.title == null) "Choose title" else "Wrong title?", onClick = { choosing = true }, icon = Icons.Default.Edit, compact = true)
                if (onDetails != null) FlatButton("Details", onClick = { onClose(); onDetails() }, icon = Icons.Default.Movie, compact = true)
                FlatButton("Close", onClick = onClose, compact = true)
            }
        },
    )
    FocusFirst(first)
}

/** Searches the catalogue for what a file really is. */
@Composable
private fun ChooseTitleDialog(initial: String, onChosen: (Meta?) -> Unit, onClose: () -> Unit) {
    val media = LocalContext.current.container.media
    var text by remember { mutableStateOf(initial) }
    var results by remember { mutableStateOf<List<Meta>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(text) {
        results = null
        problem = null
        if (text.isBlank()) return@LaunchedEffect
        try {
            results = media.search(text.trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.message ?: "The search didn't work"
        }
    }
    AlertDialog(
        containerColor = AppColors.panel,
        shape = DialogShape,
        onDismissRequest = onClose,
        title = { Text("Which title is it?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TvTextField(value = text, onValueChange = { text = it }, label = "Search", modifier = Modifier.fillMaxWidth())
                val found = results
                when {
                    problem != null -> Text(problem!!, color = MaterialTheme.colorScheme.error)
                    found == null -> Text(if (text.isBlank()) "Type a title." else "Searching…", color = AppColors.textDim)
                    found.isEmpty() -> Text("Nothing found.", color = AppColors.textDim)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(found.orEmpty().distinctBy { it.type + it.id }, key = { it.type + it.id }) { meta ->
                        ListRow(
                            Icons.Default.Movie, meta.name,
                            listOfNotNull(meta.releaseInfo, if (meta.type == "series") "Series" else "Movie").joinToString(" · "),
                        ) { onChosen(meta) }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FlatButton("None of these", onClick = { onChosen(null) }, compact = true)
                FlatButton("Cancel", onClick = onClose, compact = true)
            }
        },
    )
}

/** Which drives and folders Media looks in: each can be switched off, added folders removed. */
@Composable
fun MediaPlacesDialog(onAddFolder: () -> Unit, onClose: () -> Unit) {
    val container = LocalContext.current.container
    val media = container.media
    val places by media.places.collectAsState()
    val state by media.state.collectAsState()
    val activity by media.activity.collectAsState()
    val skipped by container.settings.mediaSkipped.flow.collectAsState()
    val first = remember { FocusRequester() }
    AlertDialog(
        containerColor = AppColors.panel,
        shape = DialogShape,
        onDismissRequest = onClose,
        title = { Text("Where Media looks") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(places, key = { it.id }) { place ->
                    val on = place.id !in skipped.lines()
                    val count = state.items.count { it.placeId == place.id }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(place.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                activity.problems[place.label]?.let { "Problem: $it" } ?: if (on) videos(count) else "Not looked through",
                                style = MaterialTheme.typography.bodySmall, color = AppColors.textDim,
                            )
                        }
                        if (place.added) {
                            FlatButton("Remove", onClick = { media.removeFolder(place) }, icon = Icons.Default.Delete, compact = true)
                        } else {
                            FlatChip(if (on) "On" else "Off", selected = on, onClick = { media.setOn(place.id, !on) })
                        }
                    }
                }
                if (container.homeServer.configured) {
                    item(key = "server") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Dns, contentDescription = null, tint = AppColors.accent)
                            Text(
                                container.homeServer.name() + ": all its drives (chosen on the server)",
                                style = MaterialTheme.typography.bodySmall, color = AppColors.textDim, modifier = Modifier.padding(start = 10.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FlatButton("Add folder", onClick = onAddFolder, icon = Icons.Default.Add, compact = true)
                FlatButton("Done", onClick = onClose, icon = Icons.Default.Check, prominent = true, compact = true, modifier = Modifier.focusRequester(first))
            }
        },
    )
    FocusFirst(first)
}

fun videos(count: Int) = if (count == 1) "1 video" else "$count videos"

/** A simple folder list for the remote: the connected drives, then their folders. */
@Composable
fun FolderBrowser(onChosen: (File) -> Unit, onClose: () -> Unit) {
    val storage = LocalContext.current.container.storage
    var path by remember { mutableStateOf(emptyList<Pair<String, File>>()) }
    var folders by remember { mutableStateOf<List<Pair<String, File>>?>(null) }
    LaunchedEffect(path) {
        folders = null
        val dir = path.lastOrNull()?.second
        folders = withContext(Dispatchers.IO) {
            // (A sleeping drive may take a while, a broken one forever.)
            storage.bounded(20, emptyList()) {
                if (dir == null) storage.mediaPlaces().map { it.label to it.dir }
                else dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() }.map { it.name to it }
            }
        }
    }
    AlertDialog(
        containerColor = AppColors.panel,
        shape = DialogShape,
        onDismissRequest = { if (path.isEmpty()) onClose() else path = path.dropLast(1) },
        title = { Text(if (path.isEmpty()) "Choose a folder" else path.joinToString(" › ") { it.first }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            val shown = folders
            val first = remember(path) { FocusRequester() }
            if (shown == null || shown.isEmpty()) {
                Text(if (shown == null) "Opening…" else "No folders in here.", color = AppColors.textDim)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(shown, key = { it.second.path }) { folder ->
                        ListRow(Icons.Default.Folder, folder.first, null, if (folder === shown.first()) Modifier.focusRequester(first) else Modifier) { path = path + folder }
                    }
                }
                FocusFirst(first)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                path.lastOrNull()?.let { (_, dir) ->
                    FlatButton("Up", onClick = { path = path.dropLast(1) }, icon = Icons.AutoMirrored.Filled.ArrowBack, compact = true)
                    FlatButton("Add this folder", onClick = { onChosen(dir) }, icon = Icons.Default.Check, prominent = true, compact = true)
                }
                FlatButton("Cancel", onClick = onClose, compact = true)
            }
        },
    )
}

/** Selects [first] once the dialog (a window of its own) has been laid out. */
@Composable
private fun FocusFirst(first: FocusRequester) {
    LaunchedEffect(first) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
}

@Composable
private fun ListRow(icon: ImageVector, title: String, detail: String?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .tvFocus(shape, scale = 1f)
            .clip(shape)
            .panel(shape, AppColors.panelRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = AppColors.accent)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = AppColors.textDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
