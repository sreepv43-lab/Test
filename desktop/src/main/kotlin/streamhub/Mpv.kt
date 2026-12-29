package io.github.sreepv43.streamhub.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import java.io.File

/** The parts of libmpv's C API (client.h) the player uses. */
@Suppress("FunctionName", "ktlint:standard:function-naming")
private interface LibMpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, value: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    fun mpv_command(ctx: Pointer, args: Array<String>): Int
    fun mpv_command_async(ctx: Pointer, userdata: Long, args: Array<String>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_error_string(error: Int): String
}

@Suppress("FunctionName")
private interface LibC : Library {
    fun setlocale(category: Int, locale: String): String?
}

/**
 * One mpv player drawing into the window [windowId] (a native handle). Its calls may come from any
 * thread; events arrive on mpv's own event thread.
 */
class Mpv(windowId: Long, options: Map<String, String>, private val onEvent: (Event) -> Unit) {
    sealed interface Event {
        data object Loaded : Event
        /** Playing (again) after a file was opened or a seek: the picture is there. */
        data object Restarted : Event
        data object Ended : Event
        data class Failed(val message: String) : Event
    }

    private val lib = library()
    private val ctx: Pointer = lib.mpv_create() ?: error("The player couldn't start")
    /** Calls hold this while they run, so none uses the player after [close]. */
    private val lock = java.util.concurrent.locks.ReentrantReadWriteLock()
    @Volatile private var closed = false

    private val events = Thread(::readEvents, "mpv-events").apply { isDaemon = true }

    init {
        lib.mpv_set_option_string(ctx, "wid", windowId.toString())
        options.forEach { (name, value) ->
            val result = lib.mpv_set_option_string(ctx, name, value)
            if (result < 0) System.err.println("mpv option $name=$value: ${lib.mpv_error_string(result)}")
        }
        val result = lib.mpv_initialize(ctx)
        if (result < 0) {
            lib.mpv_terminate_destroy(ctx)
            error("The player couldn't start: ${lib.mpv_error_string(result)}")
        }
        events.start()
    }

    private fun <T> call(default: T, block: () -> T): T {
        lock.readLock().lock()
        try {
            return if (closed) default else block()
        } finally {
            lock.readLock().unlock()
        }
    }

    fun command(vararg args: String): Boolean = call(false) { lib.mpv_command(ctx, arrayOf(*args)) >= 0 }

    /** For commands that may take a while (adding a subtitle downloads it). */
    fun commandAsync(vararg args: String) = call(Unit) { lib.mpv_command_async(ctx, 0, arrayOf(*args)) }

    fun set(property: String, value: String): Boolean = call(false) { lib.mpv_set_property_string(ctx, property, value) >= 0 }

    fun get(property: String): String? = call(null) {
        lib.mpv_get_property_string(ctx, property)?.let { p -> p.getString(0, "UTF-8").also { lib.mpv_free(p) } }
    }

    fun number(property: String): Double? = get(property)?.toDoubleOrNull()

    fun flag(property: String): Boolean = get(property) == "yes"

    private fun readEvents() {
        while (!closed) {
            // struct mpv_event { int id; int error; uint64_t userdata; void *data; }
            val event = lib.mpv_wait_event(ctx, 0.5)
            when (event.getInt(0)) {
                EVENT_FILE_LOADED -> onEvent(Event.Loaded)
                EVENT_PLAYBACK_RESTART -> onEvent(Event.Restarted)
                EVENT_END_FILE -> {
                    // struct mpv_event_end_file { int reason; int error; … }
                    val data = event.getPointer(16)
                    when (data.getInt(0)) {
                        END_EOF -> onEvent(Event.Ended)
                        END_ERROR -> onEvent(Event.Failed(lib.mpv_error_string(data.getInt(4))))
                    }
                }
                EVENT_SHUTDOWN -> closed = true
            }
        }
        lib.mpv_terminate_destroy(ctx)
    }

    /**
     * Stops playing and frees the player. Waits until mpv has let go of the window (a moment, never
     * more than [CLOSE_WAIT_MS]): the window must not go away under it.
     */
    fun close() {
        lock.writeLock().lock()
        try {
            if (closed) return
            lib.mpv_command_async(ctx, 0, arrayOf("stop"))
            closed = true
        } finally {
            lock.writeLock().unlock()
        }
        if (events.isAlive) lib.mpv_wakeup(ctx)
        if (Thread.currentThread() != events) events.join(CLOSE_WAIT_MS)
    }

    companion object {
        private const val EVENT_SHUTDOWN = 1
        private const val EVENT_END_FILE = 7
        private const val EVENT_FILE_LOADED = 8
        private const val EVENT_PLAYBACK_RESTART = 21
        private const val END_EOF = 0
        private const val END_ERROR = 4
        private const val LC_NUMERIC = 1
        private const val CLOSE_WAIT_MS = 3_000L

        private fun library(): LibMpv = loaded

        private val loaded: LibMpv by lazy {
            // mpv refuses to start where numbers are written with a comma (only a question on Linux).
            if (Platform.isLinux()) Native.load("c", LibC::class.java).setlocale(LC_NUMERIC, "C")
            val options = mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")
            val bundled = System.getProperty("streamhub.native")?.let { File(it, "libmpv-2.dll") }?.takeIf { it.isFile }
            Native.load(bundled?.absolutePath ?: "mpv", LibMpv::class.java, options)
        }
    }
}
