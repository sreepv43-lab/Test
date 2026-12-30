package io.github.sreepv43.streamhub.player

import java.util.concurrent.atomic.AtomicLong

/** How fast the film arrives, measured only while the player is actually loading (a full buffer isn't a slow connection). */
class Throughput {
    private val received = AtomicLong()
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var lastBytes = 0L
    private var lastAt = 0L

    /** Called from the loading thread. */
    fun add(bytes: Int) {
        received.addAndGet(bytes.toLong())
    }

    /** Called about once a second. */
    fun sample(nowMs: Long, loading: Boolean) {
        val bytes = received.get()
        if (loading && lastAt > 0 && nowMs > lastAt) {
            samples.addLast(bytes - lastBytes to nowMs - lastAt)
            if (samples.size > SAMPLES) samples.removeFirst()
        }
        lastBytes = bytes
        lastAt = nowMs
    }

    /** Megabits per second over the last loading seconds; null until there is enough to tell. */
    fun mbps(): Double? {
        if (samples.size < 3) return null
        return samples.sumOf { it.first } * 8.0 / 1_000 / samples.sumOf { it.second }
    }

    companion object {
        private const val SAMPLES = 8

        /** What a film needs on average, in megabits per second. */
        fun needed(sizeBytes: Long, durationMs: Long): Double? =
            if (sizeBytes > 0 && durationMs > 0) sizeBytes * 8.0 / 1_000 / durationMs else null

        /** "Receiving 18 Mbit/s · this film needs about 22 Mbit/s on average". */
        fun describe(mbps: Double?, needed: Double?): String? = listOfNotNull(
            mbps?.let { "Receiving %.0f Mbit/s".format(it) },
            needed?.let { "this film needs about %.0f Mbit/s on average, more in busy scenes".format(it) },
        ).joinToString(" · ").ifEmpty { null }

        /**
         * How much of a film the player may keep in memory: at most a third of what the app may use
         * ([maxMemory]). Media3's own amount doesn't look at that, and a film with a high bitrate
         * then runs the app out of memory.
         */
        fun bufferBytes(maxMemory: Long): Int = (maxMemory / 3).coerceIn(24L shl 20, 138L shl 20).toInt()
    }
}

/** Shown when the Home Server found parts of a film missing. */
const val INCOMPLETE_MESSAGE =
    "Parts of this film never arrived on the Home Server. It can download just the missing parts; what is already there is kept."
