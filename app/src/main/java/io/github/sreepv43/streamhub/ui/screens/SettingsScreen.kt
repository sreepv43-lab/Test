package io.github.sreepv43.streamhub.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.width
import io.github.sreepv43.streamhub.ui.DEVICE
import io.github.sreepv43.streamhub.sync.Trakt
import io.github.sreepv43.streamhub.ui.components.TvTextField
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.ScrollState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import io.github.sreepv43.streamhub.ui.components.tvRow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow

import android.text.format.Formatter
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import io.github.sreepv43.streamhub.ui.components.FlatButton
import io.github.sreepv43.streamhub.ui.components.FlatChip
import io.github.sreepv43.streamhub.ui.components.panel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import io.github.sreepv43.streamhub.ui.AppColors
import io.github.sreepv43.streamhub.ui.Palette
import io.github.sreepv43.streamhub.ui.Interfaces
import io.github.sreepv43.streamhub.ui.LocalCinema
import io.github.sreepv43.streamhub.ui.Palettes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.sreepv43.streamhub.BuildConfig
import io.github.sreepv43.streamhub.container
import io.github.sreepv43.streamhub.update.Updater
import io.github.sreepv43.streamhub.download.DownloadLocation
import io.github.sreepv43.streamhub.ui.components.StorageChooser
import io.github.sreepv43.streamhub.ui.components.StreamActions
import io.github.sreepv43.streamhub.ui.components.tvFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SettingsTab(val title: String, val cinemaTitle: String = title) {
    Theme("Theme", cinemaTitle = "Appearance"),
    Playback("Playback"),
    Downloads("Downloads"),
    Torrents("Torrents"),
    /** Cinema interface: drives, downloads and the torrent cache on one tab. */
    Storage("Storage"),
    Sync("Import & sync", cinemaTitle = "Import"),
    About("Addons & updates", cinemaTitle = "About"),
}

private val ClassicTabs = listOf(
    SettingsTab.Theme, SettingsTab.Playback, SettingsTab.Downloads, SettingsTab.Torrents, SettingsTab.Sync, SettingsTab.About,
)
private val CinemaTabs = listOf(SettingsTab.Storage, SettingsTab.Playback, SettingsTab.Theme, SettingsTab.Sync, SettingsTab.About)

/** Settings are split into tabs, so the remote only has a few rows to move through at a time. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
fun SettingsScreen() {
    val cinema = LocalCinema.current
    val tabs = if (cinema) CinemaTabs else ClassicTabs
    var chosen by rememberSaveable { mutableStateOf(tabs.first()) }
    // A tab of the other interface (after switching it on the Theme tab) maps to its place in this one.
    val tab = when {
        chosen in tabs -> chosen
        chosen == SettingsTab.Storage -> SettingsTab.Downloads
        else -> SettingsTab.Storage
    }
    // Coming back up from a tab's options lands on that tab (not the one above the last option) and
    // shows the tab's options from their start again.
    val tabFocus = remember { SettingsTab.entries.associateWith { FocusRequester() } }
    val scroll = remember(tab) { ScrollState(0) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize()) {
        if (cinema) {
            CinemaPageTitle("MAKE IT YOURS", "Settings", "Simple controls. Clear choices.")
        } else {
            Text(
                "Settings",
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp),
            )
        }
        FlowRow(
            Modifier
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .onFocusChanged { if (it.hasFocus) scope.launch { scroll.animateScrollTo(0) } }
                .focusProperties { enter = { tabFocus.getValue(tab) } }
                .tvRow()
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            tabs.forEach {
                FlatChip(
                    if (cinema) it.cinemaTitle else it.title,
                    selected = it == tab,
                    onClick = { chosen = it },
                    modifier = Modifier.focusRequester(tabFocus.getValue(it)),
                )
            }
        }
        // Each tab has its own scroll position and is only built while it is showing.
        key(tab) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scroll)
                    // Left at a row's start must reach the side menu, not jump up to a tab.
                    .tvRow()
                    .focusGroup()
                    .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                when (tab) {
                    SettingsTab.Theme -> ThemeTab()
                    SettingsTab.Playback -> SettingsSection("Video and audio") { PlaybackSettings() }
                    SettingsTab.Downloads -> DownloadsTab()
                    SettingsTab.Torrents -> TorrentsTab()
                    SettingsTab.Storage -> {
                        StorageCards()
                        DownloadsTab()
                        TorrentsTab()
                    }
                    SettingsTab.Sync -> SyncTab()
                    SettingsTab.About -> AboutTab()
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeTab() {
    val settings = LocalContext.current.container.settings
    val themeId by settings.theme.collectAsStateWithLifecycle()
    val style by settings.interfaceStyle.flow.collectAsStateWithLifecycle()
    SettingsSection("Interface") {
        ChoiceRow(
            "How StreamHub looks",
            listOf(Interfaces.CLASSIC to "Classic", Interfaces.CINEMA to "Cinema (new)"),
            style,
        ) {
            settings.interfaceStyle.set(it)
            // Cinema is designed around its Midnight colours; any theme can still be picked below.
            if (it == Interfaces.CINEMA && themeId == Palettes.DarkMoody.id) settings.setTheme(Palettes.Midnight.id)
        }
        Text(
            "Cinema is a calmer design: a large banner on Home, wide Continue watching cards and a menu with " +
                "labels. Classic is the original layout. Everything else (addons, My List, downloads) is shared.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    SettingsSection("Colour theme") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Palettes.all.forEach { palette ->
                ThemeSwatch(palette, selected = palette.id == themeId, onClick = { settings.setTheme(palette.id) })
            }
        }
    }
    SettingsSection("Ratings (Rotten Tomatoes)") { RatingsSection() }
}

/** The MDBList key that brings Rotten Tomatoes scores to posters and title pages. */
@Composable
private fun RatingsSection() {
    val container = LocalContext.current.container
    val settings = container.settings
    val key by settings.ratingsKey.flow.collectAsStateWithLifecycle()
    val onPosters by settings.ratingsOnPosters.flow.collectAsStateWithLifecycle()
    val problem by container.ratings.problem.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    Text(
        "Shows Rotten Tomatoes critics (🍅) and audience (🍿) scores, plus Metacritic, next to IMDb's ★. They come from " +
            "MDBList with your own free key: sign in at mdblist.com (Google, GitHub or Trakt), open Preferences, " +
            "copy the API key and enter it here. Scores are remembered for a week, so the free daily limit is plenty.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TvTextField(
            value = key,
            onValueChange = {
                settings.ratingsKey.set(it.trim())
                result = null
            },
            label = "MDBList API key",
            placeholder = "Paste or type the key from mdblist.com → Preferences",
            keyboardType = KeyboardType.Ascii,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FlatButton(
                text = if (checking) "Checking…" else "Check key",
                enabled = key.isNotBlank() && !checking,
                onClick = {
                    checking = true
                    scope.launch {
                        result = container.ratings.check()
                        checking = false
                    }
                },
            )
            if (key.isNotBlank()) {
                FlatButton(text = "Remove key", onClick = {
                    settings.ratingsKey.set("")
                    result = null
                })
            }
        }
        (result ?: problem)?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    ChoiceRow("🍅 score under posters in catalogues", listOf(true to "Show", false to "Hide"), onPosters) {
        settings.ratingsOnPosters.set(it)
    }
}

@Composable
private fun DownloadsTab() {
    val container = LocalContext.current.container
    val settings = container.settings
    val location by settings.downloadLocation.collectAsStateWithLifecycle()
    // Looking up storage volumes touches the disk; never do it on the UI thread.
    val defaultLocation by produceState<DownloadLocation?>(null) {
        value = withContext(Dispatchers.IO) { container.storage.defaultLocation() }
    }
    SettingsSection("Download location") {
        Text(
            "Pick internal storage, any connected USB drive or SD card, or the Home Server. New drives appear here " +
                "when plugged in. Changing it never moves downloads already started.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.widthIn(max = 720.dp)) {
            StorageChooser(
                selected = location ?: defaultLocation,
                onSelect = settings::setDownloadLocation,
            )
        }
    }
    SettingsSection("Home Server") { HomeServerSection() }
    SettingsSection("Download options") {
        val wifiOnly by settings.downloadsWifiOnly.flow.collectAsStateWithLifecycle()
        val speedLimit by settings.downloadSpeedLimitKb.flow.collectAsStateWithLifecycle()
        val deleteAfter by settings.deleteAfterWatching.flow.collectAsStateWithLifecycle()
        ChoiceRow("Download only on Wi-Fi or Ethernet", listOf(false to "Any connection", true to "Wi-Fi only"), wifiOnly) {
            settings.downloadsWifiOnly.set(it)
        }
        ChoiceRow(
            "Speed limit",
            listOf(0 to "No limit", 1024 to "1 MB/s", 2048 to "2 MB/s", 5120 to "5 MB/s", 10240 to "10 MB/s"),
            speedLimit,
        ) { settings.downloadSpeedLimitKb.set(it) }
        ChoiceRow("Delete a download after watching it", listOf(false to "Keep", true to "Delete"), deleteAfter) {
            settings.deleteAfterWatching.set(it)
        }
    }
}

@Composable
private fun SyncTab() {
    SettingsSection("Import from Stremio") { StremioImportSection() }
    SettingsSection("Import from IMDb") { ImdbImportSection() }
    if (DEVICE == "TV") SettingsSection("TV home screen") { HomeScreenRowSection() }
    SettingsSection("Trakt") { TraktSection() }
}

@Composable
private fun AboutTab() {
    val context = LocalContext.current
    val container = context.container
    val scope = rememberCoroutineScope()
    SettingsSection("Addons") {
        FlatButton(
            text = "Update all addon manifests",
            onClick = {
                scope.launch {
                    container.addons.refreshAll()
                    StreamActions.toast(context, "Addons updated")
                }
            },
        )
    }
    SettingsSection("Updates") { UpdatesSection() }
    Text(
        "StreamHub ${BuildConfig.VERSION_NAME}. Compatible with Stremio addons. " +
            "Only stream and download content you have the rights to.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PlaybackSettings() {
    val settings = LocalContext.current.container.settings
    val maxResolution by settings.maxResolution.flow.collectAsStateWithLifecycle()
    val audio by settings.audioLanguage.flow.collectAsStateWithLifecycle()
    val subtitles by settings.subtitleLanguage.flow.collectAsStateWithLifecycle()
    val scale by settings.subtitleScale.flow.collectAsStateWithLifecycle()
    val autoplay by settings.autoplayNext.flow.collectAsStateWithLifecycle()
    val skip by settings.introSkipSeconds.flow.collectAsStateWithLifecycle()
    val startBuffer by settings.startBufferMs.flow.collectAsStateWithLifecycle()
    val passthrough by settings.surroundPassthrough.flow.collectAsStateWithLifecycle()
    val seekBack by settings.seekBackSeconds.flow.collectAsStateWithLifecycle()
    val seekForward by settings.seekForwardSeconds.flow.collectAsStateWithLifecycle()
    val acceleration by settings.seekAcceleration.flow.collectAsStateWithLifecycle()
    val dpadSeeks by settings.dpadSeeks.flow.collectAsStateWithLifecycle()

    ChoiceRow("Best quality to pick (\"Play best\" and next episode)", listOf(720 to "720p", 1080 to "1080p", 2160 to "4K"), maxResolution) {
        settings.maxResolution.set(it)
    }
    ChoiceRow(
        "Start playing after this much video is loaded (less starts sooner, more pauses less on slow streams)",
        listOf(500 to "0.5 s", 1_000 to "1 s", 2_500 to "2.5 s", 5_000 to "5 s"),
        startBuffer,
    ) { settings.startBufferMs.set(it) }
    ChoiceRow("Audio language", listOf("" to "Video's default") + languages(audio), audio) { settings.audioLanguage.set(it) }
    ChoiceRow("Subtitles", listOf("" to "Off") + languages(subtitles), subtitles) { settings.subtitleLanguage.set(it) }
    ChoiceRow("Subtitle size", listOf(0.8f to "Small", 1f to "Normal", 1.3f to "Large", 1.6f to "Extra large"), scale) {
        settings.subtitleScale.set(it)
    }
    ChoiceRow(
        "Surround sound (Dolby, DTS) to a receiver or soundbar",
        listOf(
            "auto" to "Auto (as Android reports)",
            "arc" to "Always: Dolby Digital, DD+, DTS (ARC)",
            "earc" to "Always: also TrueHD, DTS-HD, Atmos (eARC / HDMI)",
        ),
        passthrough,
    ) { settings.surroundPassthrough.set(it) }
    Text(
        "\"Always\" sends surround audio undecoded even when the TV reports stereo only. Choose it when " +
            "5.1 plays as stereo; if you get no sound, go back to Auto. Over ARC only Dolby Digital, DD+ " +
            "(incl. Atmos) and DTS fit; TrueHD and DTS-HD need eARC or a box connected to the receiver.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val decodedVolume by settings.decodedVolumePercent.flow.collectAsStateWithLifecycle()
    ChoiceRow(
        "Volume of stereo / AAC / other audio the app decodes itself (to match Dolby and DTS sent to the receiver)",
        listOf(100 to "Full", 70 to "Slightly lower", 50 to "Half", 35 to "Much lower"),
        decodedVolume,
    ) { settings.decodedVolumePercent.set(it) }
    Text(
        "Dolby Atmos / DD+ / DTS sent undecoded is played at the receiver's own level, which is often quieter than " +
            "audio the app decodes. If normal audio is louder, lower it here; this never changes the sound sent undecoded.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ChoiceRow("Play the next episode automatically", listOf(true to "On", false to "Off"), autoplay) { settings.autoplayNext.set(it) }
    ChoiceRow("\"Skip intro\" jumps ahead by", listOf(0 to "Off") + listOf(30, 45, 60, 75, 85, 90, 105, 120).map { it to "$it s" }, skip) {
        settings.introSkipSeconds.set(it)
    }
    ChoiceRow("Rewind jumps back", listOf(5, 10, 15, 30).map { it to "$it s" }, seekBack) { settings.seekBackSeconds.set(it) }
    ChoiceRow("Forward jumps ahead", listOf(10, 15, 30, 60).map { it to "$it s" }, seekForward) {
        settings.seekForwardSeconds.set(it)
    }
    ChoiceRow(
        "Pressing rewind/forward again quickly (or holding it) jumps further",
        listOf("off" to "Off", "normal" to "Normal (up to ×12)", "fast" to "Fast (up to ×30)"),
        acceleration,
    ) { settings.seekAcceleration.set(it) }
    ChoiceRow(
        "Left / Right while the controls are hidden",
        listOf(true to "Rewind / forward", false to "Show the controls"),
        dpadSeeks,
    ) { settings.dpadSeeks.set(it) }
    Text(
        "Presses in a row add up and the player jumps once, when you stop pressing, so torrents don't reload " +
            "at every step. The rewind/forward keys of the remote work the same way.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        "Languages you pick with the player's own buttons are remembered too. \"Skip intro\" appears in the first " +
            "minutes of an episode; after you use it once, later episodes of that show offer it where the intro started.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Common languages, plus [current] if it was picked in the player and isn't one of them. */
private fun languages(current: String): List<Pair<String, String>> {
    val common = listOf(
        "en", "hi", "ml", "ta", "te", "kn", "bn", "mr", "es", "fr", "de", "it", "pt", "ar", "ja", "ko", "zh",
    )
    val codes = if (current.isEmpty() || current in common) common else common + current
    return codes.map { code -> code to java.util.Locale(code).getDisplayLanguage(java.util.Locale.ENGLISH).ifEmpty { code } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ChoiceRow(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (value, name) -> FlatChip(name, selected = value == selected, onClick = { onSelect(value) }) }
    }
}

@Composable
private fun StremioImportSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Text(
        "Copy the addons, library (into My List) and titles in progress from your Stremio account. " +
            "Your password is only sent to Stremio and isn't saved.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TvTextField(
            value = email,
            onValueChange = { email = it },
            label = "Stremio email",
            keyboardType = KeyboardType.Email,
            modifier = Modifier.width(320.dp),
        )
        TvTextField(
            value = password,
            onValueChange = { password = it },
            label = "Password",
            keyboardType = KeyboardType.Password,
            password = true,
            modifier = Modifier.width(260.dp),
        )
        FlatButton(
            text = if (busy) "Importing…" else "Import",
            prominent = true,
            enabled = !busy && email.isNotBlank() && password.isNotEmpty(),
            onClick = {
                busy = true
                status = null
                scope.launch {
                    status = runCatching { context.container.stremioImport.run(email.trim(), password) }.fold(
                        { "Imported ${it.addons} addons, ${it.library} titles into My List and ${it.inProgress} into Continue watching." },
                        { "Import failed: ${it.message}" },
                    )
                    password = ""
                    busy = false
                }
            },
        )
    }
    status?.let { Text(it) }
}

@Composable
private fun ImdbImportSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by rememberSaveable { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Text(
        "Copy an IMDb list or your IMDb watchlist into My List. The list must be public " +
            "(IMDb → the list → Edit → Privacy). You can also paste IMDb title links.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TvTextField(
            value = link,
            onValueChange = { link = it },
            label = "IMDb list or watchlist link",
            placeholder = "imdb.com/user/ur12345678/watchlist",
            keyboardType = KeyboardType.Uri,
            modifier = Modifier.width(520.dp),
        )
        FlatButton(
            text = if (busy) "Importing…" else "Import",
            prominent = true,
            enabled = !busy && link.isNotBlank(),
            onClick = {
                busy = true
                status = null
                scope.launch {
                    status = runCatching { context.container.imdbImport.run(link.trim()) { status = it } }.fold(
                        { summary ->
                            "Added ${summary.added} titles to My List." +
                                if (summary.notFound > 0) " ${summary.notFound} couldn't be found in your addons." else ""
                        },
                        { "Import failed: ${it.message}" },
                    )
                    busy = false
                }
            },
        )
    }
    status?.let { Text(it) }
}

@Composable
private fun HomeScreenRowSection() {
    val settings = LocalContext.current.container.settings
    val mode by settings.homeScreenRow.flow.collectAsStateWithLifecycle()
    Text(
        "Show what you're watching in the \"Continue watching\" (Play next) row of the TV's home screen, so you can " +
            "go back to it without opening StreamHub first. Needs Android TV 8 or newer.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ChoiceRow(
        "On the home screen",
        listOf("continue" to "Continue watching", "continue-list" to "Continue watching + My List", "off" to "Nothing"),
        mode,
    ) { settings.homeScreenRow.set(it) }
}

@Composable
private fun TraktSection() {
    val trakt = LocalContext.current.container.trakt
    val state by trakt.state.collectAsStateWithLifecycle()
    when (val s = state) {
        Trakt.State.NotConfigured -> Text(
            "Trakt sync isn't included in this build: it needs a Trakt API app (TRAKT_CLIENT_ID and TRAKT_CLIENT_SECRET).",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Trakt.State.Disconnected -> {
            Text(
                "Mark what you finish watching on Trakt, and keep your Trakt watchlist in My List.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlatButton(text = "Connect Trakt", prominent = true, onClick = trakt::startConnect)
        }
        is Trakt.State.WaitingForCode -> {
            Text("On your phone or computer, open ${s.url} and enter this code:")
            Text(s.code, style = MaterialTheme.typography.displaySmall, color = AppColors.accent)
            Text("Waiting for Trakt…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        is Trakt.State.Connected -> {
            Text(s.message ?: "Connected. Finished movies and episodes are marked as watched on Trakt.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FlatButton(text = "Sync watchlist", onClick = trakt::startSync)
                FlatButton(text = "Disconnect", onClick = trakt::disconnect)
            }
        }
        is Trakt.State.Failed -> {
            Text(s.message, color = MaterialTheme.colorScheme.error)
            FlatButton(text = "Try again", onClick = trakt::startConnect)
        }
    }
}

@Composable
private fun UpdatesSection() {
    val context = LocalContext.current
    val updater = context.container.updater
    val scope = rememberCoroutineScope()
    val state by updater.state.collectAsStateWithLifecycle()
    val install = { file: java.io.File -> updater.install(file)?.let { StreamActions.toast(context, it) } }
    Text("You have StreamHub ${BuildConfig.VERSION_NAME}.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    when (val s = state) {
        Updater.State.Idle -> {}
        Updater.State.Checking -> Text("Checking for updates…")
        Updater.State.UpToDate -> Text("You have the newest version.")
        is Updater.State.Failed -> Text(s.message, color = MaterialTheme.colorScheme.error)
        is Updater.State.Available ->
            Text("Build ${s.update.build} is available (${Formatter.formatShortFileSize(context, s.update.size)}).")
        is Updater.State.Downloading ->
            Text("Downloading build ${s.update.build}… ${(s.progress * 100).toInt()}%")
        is Updater.State.Ready -> Text("Build ${s.update.build} is downloaded.")
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val s = state) {
            is Updater.State.Available -> FlatButton(
                text = "Download and install",
                prominent = true,
                onClick = {
                    scope.launch {
                        updater.download(s.update)
                        (updater.state.value as? Updater.State.Ready)?.let { install(it.file) }
                    }
                },
            )
            is Updater.State.Ready -> FlatButton(text = "Install", prominent = true, onClick = { install(s.file) })
            Updater.State.Checking, is Updater.State.Downloading -> {}
            else -> FlatButton(text = "Check for updates", onClick = { scope.launch { updater.check() } })
        }
    }
    Text(
        "If Android says the app can't be installed, uninstall StreamHub once and install the new version " +
            "from the download link. That's only needed until the app is signed with its permanent key.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().panel(shape).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

/** A small preview of a theme: its background, panel and accent colours, with the name below. */
@Composable
private fun ThemeSwatch(palette: Palette, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(width = 150.dp, height = 90.dp)
                .tvFocus(shape)
                .clip(shape)
                .background(palette.background)
                .border(if (selected) 3.dp else 1.dp, if (selected) AppColors.accent else AppColors.panelRaised, shape)
                .clickable(onClick = onClick)
                .padding(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp)).background(palette.panel))
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .size(width = 64.dp, height = 22.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.accent),
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(22.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.text),
            )
        }
        Text(
            palette.name,
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected) AppColors.accent else AppColors.text,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}
