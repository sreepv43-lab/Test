package io.github.sreepv43.streamhub.desktop

import androidx.activity.compose.BackDispatcher
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import android.content.Context
import android.content.SharedPreferences
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import io.github.sreepv43.streamhub.BuildConfig
import io.github.sreepv43.streamhub.StreamHubApp
import io.github.sreepv43.streamhub.data.CrashReports
import io.github.sreepv43.streamhub.player.PlayRequest
import io.github.sreepv43.streamhub.player.PlayerActivity
import io.github.sreepv43.streamhub.player.PlayerScreen
import io.github.sreepv43.streamhub.ui.AppColors
import io.github.sreepv43.streamhub.ui.AppRoot
import io.github.sreepv43.streamhub.ui.Interfaces
import io.github.sreepv43.streamhub.ui.Palettes
import io.github.sreepv43.streamhub.ui.Routes
import io.github.sreepv43.streamhub.ui.StreamHubTheme
import io.github.sreepv43.streamhub.ui.components.DialogShape
import io.github.sreepv43.streamhub.ui.components.FlatButton
import io.github.sreepv43.streamhub.update.Updater
import kotlinx.coroutines.delay
import okio.Path.Companion.toOkioPath
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyEvent
import java.io.File
import java.io.FileOutputStream
import java.io.PrintStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private lateinit var app: StreamHubApp

/** Something to open that came from outside: a page of the app. */
private var navRequest by mutableStateOf<String?>(null)

/**
 * StreamHub for Windows. An argument (a video file, a magnet or other link, a stremio:// addon link)
 * is opened; while StreamHub already runs, it is handed to that window. `--data=<folder>` keeps
 * settings somewhere else.
 */
@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val data = dataDir(args.firstOrNull { it.startsWith("--data=") }?.substringAfter('='))
    val argument = args.firstOrNull { !it.startsWith("--") }
    if (handedOver(data, argument)) return
    log(data)
    System.getProperty("streamhub.native")?.let { dir ->
        File(dir).listFiles()?.firstOrNull { it.name.contains("torrent4j") }?.let { System.setProperty("libtorrent4j.jni.path", it.absolutePath) }
    }
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
    val firstStart = !File(data, "settings").exists()
    app = StreamHubApp(data)
    CrashReports.install(app)
    if (firstStart) firstSettings()
    val container = app.container
    container.downloader.resumeInterrupted()
    SingletonImageLoader.setSafe(::imageLoader)
    KeyRepeats.install()
    System.setProperty("compose.swing.render.on.graphics", "true") // For the player's controls (PlayerScreen's Overlay).
    argument?.let(::openArgument)
    println("StreamHub ${BuildConfig.VERSION_NAME} started, data in $data")

    application(exitProcessOnExit = false) {
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides crashHandler) { MainWindow(onClose = ::quit) }
    }
}

/** An error in the interface: keeps a report for the next start (like the TV app) and closes. */
@OptIn(ExperimentalComposeUiApi::class)
private val crashHandler = WindowExceptionHandlerFactory {
    WindowExceptionHandler { error ->
        error.printStackTrace()
        CrashReports.record(app, error.stackTraceToString())
        SharedPreferences.flushAll()
        JOptionPane.showMessageDialog(null, "StreamHub ran into a problem and has to close. Start it again to see what happened.", "StreamHub", JOptionPane.ERROR_MESSAGE)
        exitProcess(1)
    }
}

/** %LOCALAPPDATA%\StreamHub (settings, history, cache); ~/.local/share/StreamHub elsewhere. */
private fun dataDir(chosen: String?): File {
    (chosen ?: System.getProperty("streamhub.data"))?.let { return File(it).apply { mkdirs() } }
    val base = System.getenv("LOCALAPPDATA") ?: (System.getProperty("user.home") + "/.local/share")
    return File(base, "StreamHub").apply { mkdirs() }
}

/** The look of the TV demo from the start; everything can be changed in Settings. */
private fun firstSettings() {
    val settings = app.container.settings
    settings.interfaceStyle.set(Interfaces.CINEMA)
    settings.setTheme(Palettes.Midnight.id)
}

private fun imageLoader(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
    .components { add(OkHttpNetworkFetcherFactory(callFactory = { app.container.mediaHttp })) }
    .memoryCache { MemoryCache.Builder().maxSizeBytes(256L * 1024 * 1024).build() }
    .diskCache { DiskCache.Builder().directory(File(app.cacheDir, "images").toOkioPath()).maxSizeBytes(300L * 1024 * 1024).build() }
    .build()

/** What the program prints goes to streamhub.log as well (the last start's is kept as .old). */
private fun log(data: File) {
    val file = File(data, "streamhub.log")
    if (file.length() > 0) runCatching { file.copyTo(File(data, "streamhub.log.old"), overwrite = true) }
    val stream = runCatching { PrintStream(FileOutputStream(file), true, "UTF-8") }.getOrNull() ?: return
    if (System.getProperty("jpackage.app-path") != null) {
        System.setOut(stream)
        System.setErr(stream)
    }
}

// ---- One window --------------------------------------------------------------------------------

/** Gives [argument] to a StreamHub that is already open and brings it to the front; true if there was one. */
private fun handedOver(data: File, argument: String?): Boolean {
    val portFile = File(data, "running.port")
    val port = portFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
    if (port != null) {
        val answered = runCatching {
            Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
                socket.soTimeout = 2_000
                socket.getOutputStream().run { write(("streamhub\n" + argument.orEmpty() + "\n").toByteArray()); flush() }
                socket.getInputStream().bufferedReader().readLine() == "ok"
            }
        }.getOrDefault(false)
        if (answered) return true
    }
    val server = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
    portFile.writeText(server.localPort.toString())
    portFile.deleteOnExit()
    thread(isDaemon = true, name = "single-instance") {
        while (true) runCatching {
            server.accept().use { socket ->
                socket.soTimeout = 2_000
                val lines = socket.getInputStream().bufferedReader()
                if (lines.readLine() != "streamhub") return@use
                val opened = lines.readLine().orEmpty()
                socket.getOutputStream().write("ok\n".toByteArray())
                SwingUtilities.invokeLater {
                    if (opened.isNotBlank()) openArgument(opened)
                    raise()
                }
            }
        }
    }
    return false
}

private var raise: () -> Unit = {}

private fun openArgument(text: String) {
    val file = File(text)
    when {
        file.isFile && !file.name.endsWith(".torrent", ignoreCase = true) -> {
            val address = android.net.Uri.fromFile(file).toString()
            PlayerActivity.start(app, PlayRequest(address, file.nameWithoutExtension, metaId = address, type = "movie", videoId = address))
        }
        file.isFile -> navRequest = Routes.link(android.net.Uri.fromFile(file).toString())
        text.startsWith("stremio:") || text.substringBefore('?').endsWith("manifest.json") -> navRequest = Routes.addons(install = text)
        else -> navRequest = Routes.link(text)
    }
}

/** Saves everything and ends the program; unfinished downloads go on at the next start. */
fun quit() {
    PlayerActivity.request = null
    SwingUtilities.invokeLater {
        // After the player has saved its place; and never waiting long for a stuck drive.
        thread(isDaemon = true) {
            runCatching { app.container.torrents.releaseIdle() }
            Thread.sleep(400)
            SharedPreferences.flushAll()
            exitProcess(0)
        }
    }
}

// ---- The window --------------------------------------------------------------------------------

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MainWindow(onClose: () -> Unit) {
    val prefs = remember { app.getSharedPreferences("window", Context.MODE_PRIVATE) }
    val state = rememberWindowState(
        placement = if (prefs.getBoolean("maximized", true)) WindowPlacement.Maximized else WindowPlacement.Floating,
        size = DpSize(prefs.getInt("width", 1280).dp, prefs.getInt("height", 760).dp),
    )
    var fullscreen by remember { mutableStateOf(false) }

    val request = PlayerActivity.request
    LaunchedEffect(state.placement, state.size) {
        delay(1_500)
        if (fullscreen || state.placement == WindowPlacement.Fullscreen) return@LaunchedEffect
        val editor = prefs.edit().putBoolean("maximized", state.placement == WindowPlacement.Maximized)
        if (state.placement == WindowPlacement.Floating) editor.putInt("width", state.size.width.value.toInt()).putInt("height", state.size.height.value.toInt())
        editor.apply()
    }

    Window(
        onCloseRequest = onClose,
        state = state,
        title = request?.title?.let { "$it – StreamHub" } ?: "StreamHub",
        icon = painterResource("icon.png"),
        onPreviewKeyEvent = { event ->
            if (event.key == Key.F11 && event.type == KeyEventType.KeyDown) {
                if (KeyRepeats.current == 0) fullscreen = !fullscreen
                true
            } else false
        },
        // Reached only by keys nothing used.
        onKeyEvent = { event -> event.type == KeyEventType.KeyDown && moveInDialog(event.awtEventOrNull) },
    ) {
        LaunchedEffect(Unit) {
            darkTitleBar(window)
            window.minimumSize = java.awt.Dimension(800, 500)
            raise = {
                if (state.isMinimized) state.isMinimized = false
                window.toFront()
                window.requestFocus()
            }
        }
        // Films open in full screen, unless it was switched off the last time one played.
        LaunchedEffect(request != null) { fullscreen = request != null && prefs.getBoolean("player_fullscreen", true) }
        // What the window goes back to after full screen.
        var before by remember { mutableStateOf(state.placement) }
        LaunchedEffect(fullscreen, request) {
            while (!window.isShowing) delay(16)
            if (fullscreen && state.placement != WindowPlacement.Fullscreen) before = state.placement
            // In steps, checked for a moment: a change made while the window is still opening or resizing can get lost.
            repeat(12) {
                when {
                    fullscreen && window.placement == WindowPlacement.Maximized -> window.placement = WindowPlacement.Floating
                    fullscreen && window.placement != WindowPlacement.Fullscreen -> window.placement = WindowPlacement.Fullscreen
                    // Windows can put the restored window over the full screen one: once more.
                    fullscreen && !coversScreen(window) -> window.placement = WindowPlacement.Floating
                    fullscreen -> {
                        state.placement = WindowPlacement.Fullscreen
                        setTitleBar(window, false)
                    }
                    // Through the normal size: straight to maximized would stay full screen.
                    window.placement == WindowPlacement.Fullscreen -> {
                        window.placement = WindowPlacement.Floating
                        setTitleBar(window, true)
                    }
                    window.placement != before || state.placement != before -> {
                        window.placement = before
                        state.placement = before
                    }
                }
                delay(150)
            }
            if (fullscreen) println("Full screen: ${coversScreen(window) && !hasTitleBar(window)} (${window.placement}, ${window.bounds})")
        }
        CompositionLocalProvider(LocalContext provides app) {
            ScaledContent {
                AppContent()
            }
            if (request != null) {
                key(request) {
                    PlayerScreen(app, window, request, onToggleFullscreen = {
                        fullscreen = !fullscreen
                        prefs.edit().putBoolean("player_fullscreen", fullscreen).apply()
                    })
                }
            }
        }
    }
}

private fun coversScreen(window: java.awt.Window) = window.bounds.contains(window.graphicsConfiguration.bounds)

/** The last key the pages themselves got; dialogs lie outside them. */
private var seenByPages: Any? = null

/** The arrow keys in dialogs: on to the next or previous control, as Tab does (Android does this by itself). */
private fun moveInDialog(event: KeyEvent?): Boolean {
    if (event == null || event === seenByPages) return false
    val back = when (event.keyCode) {
        KeyEvent.VK_DOWN, KeyEvent.VK_RIGHT -> false
        KeyEvent.VK_UP, KeyEvent.VK_LEFT -> true
        else -> return false
    }
    val target = event.component
    val modifiers = if (back) KeyEvent.SHIFT_DOWN_MASK else 0
    SwingUtilities.invokeLater {
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_PRESSED, System.currentTimeMillis(), modifiers, KeyEvent.VK_TAB, '\t'))
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), modifiers, KeyEvent.VK_TAB, '\t'))
    }
    return true
}

/**
 * The pages are laid out for a TV, about 1280×720; they are scaled so they fill the window the same
 * way, whatever its size and the display's own scaling.
 */
@Composable
fun ScaledContent(content: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val scale = minOf(constraints.maxWidth / 1280f, constraints.maxHeight / 720f).coerceIn(0.7f, 4f)
    CompositionLocalProvider(LocalDensity provides Density(scale, 1f), content = content)
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AppContent() {
    val container = app.container
    val themeId by container.settings.theme.collectAsState()
    val style by container.settings.interfaceStyle.flow.collectAsState()
    StreamHubTheme(Palettes.byId(themeId), cinema = style == Interfaces.CINEMA) {
        val focusManager = LocalFocusManager.current
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .onPointerEvent(PointerEventType.Press) { if (it.button == PointerButton.Back) BackDispatcher.back() }
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    seenByPages = event.awtEventOrNull
                    when (event.key) {
                        Key.Escape -> KeyRepeats.current == 0 && BackDispatcher.back()
                        // Android moves the selection with the arrow keys by itself; here it is up to the app.
                        Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                        Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                        Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Left)
                        Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                        else -> false
                    }
                },
        ) {
            AppRoot(navRequest = navRequest, onNavRequestHandled = { navRequest = null })
            MessageBar(Modifier.align(Alignment.BottomCenter))
            CrashReport()
        }
    }
    LaunchedEffect(Unit) {
        delay(3_000)
        container.torrents.warmUp()
        val update = container.updater.check()
        if (update is Updater.State.Available) Messages.show("StreamHub build ${update.update.build} is available: Settings → About")
    }
}

@Composable
private fun MessageBar(modifier: Modifier) {
    val message = Messages.current ?: return
    LaunchedEffect(message) {
        delay(3_500)
        if (Messages.current == message) Messages.current = null
    }
    Text(
        message.text,
        color = AppColors.text,
        modifier = modifier.padding(bottom = 32.dp).background(AppColors.panelRaised, RoundedCornerShape(50)).padding(horizontal = 22.dp, vertical = 12.dp),
    )
}

/** Shown after a crash: what went wrong, to copy and send. */
@Composable
private fun CrashReport() {
    var report by remember { mutableStateOf(CrashReports.pending(app)) }
    val text = report ?: return
    val close = {
        CrashReports.dismiss(app)
        report = null
    }
    AlertDialog(
        onDismissRequest = close,
        shape = DialogShape,
        containerColor = AppColors.panel,
        title = { Text("StreamHub found a problem last time") },
        text = {
            Column {
                Text("Sorry about that. Copy this report and send it, so it can be fixed.", color = AppColors.textDim)
                Text(
                    text.replace("\t", "    "),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 12.dp).heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                )
            }
        },
        confirmButton = {
            FlatButton(text = "Copy", prominent = true, onClick = {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
                Messages.show("Report copied")
                close()
            })
        },
        dismissButton = { FlatButton(text = "Close", onClick = close) },
    )
}
