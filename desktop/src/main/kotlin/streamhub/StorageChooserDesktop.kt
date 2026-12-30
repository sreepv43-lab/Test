package io.github.sreepv43.streamhub.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.sreepv43.streamhub.container
import io.github.sreepv43.streamhub.desktop.pickFolder
import io.github.sreepv43.streamhub.download.DownloadLocation
import io.github.sreepv43.streamhub.download.StorageOption
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Every place a download can go: this computer, its other drives, picked folders and the Home Server's drives. */
@Composable
fun StorageChooser(selected: DownloadLocation?, onSelect: (DownloadLocation) -> Unit) {
    val context = LocalContext.current
    val storage = context.container.storage
    val homeServer = context.container.homeServer
    var refresh by remember { mutableIntStateOf(0) }
    var options by remember { mutableStateOf(emptyList<StorageOption>()) }

    // Drives plugged in meanwhile show up within a few seconds.
    LaunchedEffect(refresh) {
        if (homeServer.configured) runCatching { homeServer.loadStatus() }
        while (true) {
            options = withContext(Dispatchers.IO) { storage.options() }
            delay(REFRESH_MS)
        }
    }
    val serverStatus by homeServer.status.collectAsState()
    val serverOptions = serverStatus?.takeIf { homeServer.configured }?.storages.orEmpty().map { s ->
        StorageOption(
            location = DownloadLocation(DownloadLocation.Kind.SERVER, s.id, "${homeServer.name()} · ${s.label}"),
            freeBytes = s.freeBytes.takeIf { s.available },
            removable = false,
            problem = if (s.available) null else "this drive isn't connected to the server now",
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        (options + serverOptions).forEach { option ->
            val server = option.location.kind == DownloadLocation.Kind.SERVER
            Row(
                Modifier
                    .fillMaxWidth()
                    .tvFocus(RoundedCornerShape(8.dp), scale = 1.02f, key = option.location.value)
                    .clickable {
                        if (option.problem != null) StreamActions.toast(context, "Can't use this drive: ${option.problem}")
                        else onSelect(option.location)
                    }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = option.location.kind == selected?.kind && option.location.value == selected.value, onClick = null)
                Icon(
                    when {
                        server -> Icons.Default.Dns
                        option.removable -> Icons.Default.Usb
                        else -> Icons.Default.Computer
                    },
                    contentDescription = null,
                    modifier = Modifier.padding(horizontal = 12.dp).size(22.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(option.location.label, style = MaterialTheme.typography.bodyLarge)
                    val detail = listOfNotNull(
                        if (server) "Home Server: downloads even with StreamHub closed" else option.location.value,
                        option.freeBytes?.let { "${Formatter.formatShortFileSize(context, it)} free" },
                    ).joinToString(" · ")
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    option.problem?.let {
                        Text("Can't write: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        FlatButton(
            text = "Choose a folder…",
            icon = Icons.Default.CreateNewFolder,
            onClick = {
                pickFolder("Where should StreamHub save downloads?")?.let {
                    onSelect(storage.addFolder(it))
                    refresh++
                }
            },
        )
    }
}

/** Opens Windows' folder window to choose a folder for Media. */
@Composable
fun rememberFolderChooser(onChosen: (File) -> Unit): () -> Unit = { pickFolder("Which folder are the films in?")?.let(onChosen) }

/** Only Android asks for permission to look at drives. */
@Composable
fun MediaAccessDialog(onDismiss: () -> Unit) = onDismiss()

private const val REFRESH_MS = 5_000L
