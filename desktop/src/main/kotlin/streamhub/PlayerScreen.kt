package io.github.sreepv43.streamhub.player

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import coil.compose.AsyncImage
import com.sun.jna.Native
import io.github.sreepv43.streamhub.StreamHubApp
import io.github.sreepv43.streamhub.desktop.KeyRepeats
import io.github.sreepv43.streamhub.desktop.ScaledContent
import io.github.sreepv43.streamhub.ui.Palettes
import io.github.sreepv43.streamhub.ui.StreamHubTheme
import kotlinx.coroutines.delay
import java.awt.Canvas
import java.awt.Point
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.image.BufferedImage

/**
 * The player: mpv draws straight into a native surface covering [window] (so the graphics card does
 * all the work), and the controls sit in a see-through window exactly on top of it.
 */
@Composable
fun PlayerScreen(app: StreamHubApp, window: ComposeWindow, request: PlayRequest, onToggleFullscreen: () -> Unit) {
    val canvas = remember { Canvas().apply { background = java.awt.Color.BLACK } }
    var session by remember { mutableStateOf<PlayerSession?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    SwingPanel(background = Color.Black, factory = { canvas }, modifier = Modifier.fillMaxSize())

    LaunchedEffect(Unit) {
        // The surface gets its native window once it is on screen.
        while (!canvas.isDisplayable) delay(16)
        try {
            session = PlayerSession(app, request, Native.getComponentID(canvas)) { next -> PlayerActivity.request = next }
        } catch (e: Throwable) {
            e.printStackTrace()
            problem = "The player couldn't start: ${e.message}"
        }
    }
    DisposableEffect(Unit) { onDispose { session?.close() } }

    // (Opened with a file, StreamHub gets here before its window is on screen.)
    var showing by remember { mutableStateOf(window.isShowing) }
    LaunchedEffect(Unit) {
        while (!window.isShowing) delay(16)
        showing = true
    }
    if (showing) Overlay(window) {
        val current = session
        when {
            current != null -> PlayerOverlay(current, onToggleFullscreen)
            else -> StartingOverlay(problem)
        }
    }
}

/** A see-through window that covers [window]'s content and follows it. */
@Composable
private fun Overlay(window: ComposeWindow, content: @Composable () -> Unit) {
    fun place(): Pair<Point, java.awt.Dimension> = window.contentPane.let { it.locationOnScreen to it.size }
    val start = remember { place() }
    val state = rememberDialogState(
        position = WindowPosition(start.first.x.dp, start.first.y.dp),
        size = DpSize(start.second.width.dp, start.second.height.dp),
    )
    fun follow() {
        if (!window.isShowing) return
        val (at, size) = place()
        state.position = WindowPosition(at.x.dp, at.y.dp)
        state.size = DpSize(size.width.dp, size.height.dp)
    }
    DisposableEffect(window) {
        val listener = object : ComponentAdapter() {
            override fun componentMoved(e: ComponentEvent?) = follow()
            override fun componentResized(e: ComponentEvent?) = follow()
        }
        window.addComponentListener(listener)
        window.contentPane.addComponentListener(listener)
        onDispose {
            window.removeComponentListener(listener)
            window.contentPane.removeComponentListener(listener)
        }
    }
    // Some changes (going full screen while opening) are reported late or not at all.
    LaunchedEffect(window) {
        while (true) {
            follow()
            delay(250)
        }
    }
    DialogWindow(
        onCloseRequest = {},
        state = state,
        title = "StreamHub player",
        undecorated = true,
        transparent = true,
        resizable = false,
    ) {
        LaunchedEffect(Unit) {
            this@DialogWindow.window.toFront()
            this@DialogWindow.window.requestFocus()
        }
        ScaledContent { StreamHubTheme(Palettes.Midnight, cinema = true) { content() } }
    }
}

@Composable
private fun StartingOverlay(problem: String?) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(Color(0xFF05080C)).focusRequester(focus).focusable().onPreviewKeyEvent { event ->
            if (event.key == Key.Escape && event.type == KeyEventType.KeyDown) PlayerActivity.request = null
            event.key == Key.Escape
        }.clickable { if (problem != null) PlayerActivity.request = null },
        contentAlignment = Alignment.Center,
    ) {
        Text(problem?.let { "$it\n\nPress Esc to go back." } ?: "Starting…", color = Color.White, fontSize = 16.sp)
    }
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PlayerOverlay(session: PlayerSession, onToggleFullscreen: () -> Unit) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val handled = remember { HashSet<Key>() }
    var lastMove by remember { mutableLongStateOf(0L) }
    var pointerShown by remember { mutableStateOf(true) }
    LaunchedEffect(lastMove) {
        pointerShown = true
        delay(POINTER_HIDE_MS)
        pointerShown = false
    }
    // The keyboard always has somewhere to go, also while nothing is shown.
    LaunchedEffect(session.controlsShown) { if (!session.controlsShown) runCatching { focus.requestFocus() } }

    Box(
        Modifier
            .fillMaxSize()
            // Not quite see-through: Windows sends clicks on fully transparent pixels to the window behind.
            .background(Color(0x01000000))
            .pointerHoverIcon(if (pointerShown || session.controlsShown) PointerIcon.Default else HiddenPointer)
            .onPointerEvent(PointerEventType.Move) {
                val now = System.currentTimeMillis()
                if (now - lastMove > 200) lastMove = now
                if (session.firstFrameShown) session.showHudFromMouse()
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                if (session.hud.panel == null) session.changeVolume(-5f * event.changes.first().scrollDelta.y)
            }
            // Letting go of a key handled here must not press the selected button (they act on release).
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp) handled.remove(event.key)
                else handleKey(event, session, onToggleFullscreen).also { if (it) handled += event.key }
            }
            .onKeyEvent { event ->
                event.type == KeyEventType.KeyDown && when (event.key) {
                    Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                    Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                    Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Left)
                    Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right)
                    else -> false
                }
            }
            .focusRequester(focus)
            .focusable()
            .pointerInput(session) {
                detectTapGestures(
                    onDoubleTap = { onToggleFullscreen() },
                    onTap = {
                        when {
                            session.hud.panel != null -> session.hud.panel = null
                            session.firstFrameShown && session.hud.problem == null -> session.hud.actions.togglePlay()
                        }
                    },
                )
            },
    ) {
        if (!session.firstFrameShown) LoadingScreen(session)
        PlayerHud(session.hud)
        if (!session.firstFrameShown && session.hud.problem == null) {
            CornerLabel("Esc   Back", Modifier.align(Alignment.TopStart).padding(28.dp)) { session.hud.actions.exit() }
        }
        val hidden = !session.controlsShown
        session.seekLabel?.takeIf { hidden }?.let {
            Text(
                it,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp).background(LabelBg, RoundedCornerShape(12.dp))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
            )
        }
        val corner = Modifier.align(Alignment.BottomEnd).padding(end = 40.dp, bottom = if (hidden) 48.dp else 130.dp)
        if (session.hud.panel == null) {
            session.upNextText?.let { CornerLabel(it, corner) { session.playNext() } }
                ?: if (session.skipIntroShown) CornerLabel("Skip intro   ▸ Enter", corner) { session.skipIntro() } else Unit
        }
    }
}

/** Title, artwork and how far loading is, until the first picture. */
@Composable
private fun LoadingScreen(session: PlayerSession) {
    val request = session.request
    Box(Modifier.fillMaxSize().background(Color(0xFF05080C)), contentAlignment = Alignment.Center) {
        (request.background ?: request.poster)?.let {
            AsyncImage(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Color(0xC005080C)))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (request.logo != null) {
                AsyncImage(request.logo, contentDescription = request.title, modifier = Modifier.widthIn(max = 420.dp).height(130.dp))
            } else {
                Text(request.title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            }
            request.subtitle?.let { Text(it, color = Color(0xFFD0D8D9), fontSize = 16.sp) }
            val fraction = session.loadingFraction
            val bar = Modifier.width(320.dp).height(4.dp)
            if (fraction != null) LinearProgressIndicator({ fraction }, bar, color = Gold, trackColor = Color(0x33FFFFFF))
            else LinearProgressIndicator(bar, color = Gold, trackColor = Color(0x33FFFFFF))
            Text(session.loadingText, color = Color(0xFFBAC3CC), fontSize = 14.sp)
        }
    }
}

@Composable
private fun CornerLabel(text: String, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Text(
        text,
        color = Color.White,
        fontSize = 16.sp,
        modifier = modifier.background(LabelBg, shape).border(1.dp, Color(0x66FFFFFF), shape).clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    )
}

/** The remote's keys on a keyboard (arrows, Enter, Esc), plus the usual ones of PC players. */
private fun handleKey(event: KeyEvent, session: PlayerSession, onToggleFullscreen: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    val hud = session.hud
    session.keepHud()
    val fresh = KeyRepeats.current == 0
    when (event.key) {
        Key.Escape, Key.Back -> if (fresh) session.back()
        Key.F, Key.F11 -> if (fresh) onToggleFullscreen()
        Key.Spacebar, Key.K, Key.MediaPlayPause -> if (fresh) hud.actions.togglePlay()
        Key.M -> if (fresh) session.toggleMute()
        Key.Plus, Key.Equals, Key.NumPadAdd -> session.changeVolume(5f)
        Key.Minus, Key.NumPadSubtract -> session.changeVolume(-5f)
        Key.C, Key.Menu -> if (fresh) session.openLanguages()
        Key.J, Key.MediaRewind -> session.onSeekKey(forward = false, repeat = !fresh)
        Key.L, Key.MediaFastForward -> session.onSeekKey(forward = true, repeat = !fresh)
        Key.DirectionLeft, Key.DirectionRight -> {
            val forward = event.key == Key.DirectionRight
            if (!session.controlsShown) {
                if (session.firstFrameShown) session.onSeekKey(forward, repeat = !fresh)
                return true
            }
            // The timeline and the panels handle them first; otherwise the selection moves.
            return false
        }
        Key.DirectionUp, Key.DirectionDown -> {
            if (!session.controlsShown) {
                session.showHud()
                return true
            }
            return false
        }
        Key.Enter, Key.NumPadEnter -> {
            if (session.controlsShown) return false
            if (fresh) session.confirm()
        }
        else -> return false
    }
    return true
}

private val HiddenPointer = PointerIcon(
    java.awt.Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "hidden"),
)
private val Gold = Color(0xFFE7BD74)
private val LabelBg = Color(0xCC15171E)
private const val POINTER_HIDE_MS = 2_500L
