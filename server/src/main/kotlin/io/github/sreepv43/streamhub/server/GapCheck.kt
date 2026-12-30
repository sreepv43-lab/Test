package io.github.sreepv43.streamhub.server

import java.io.File
import java.io.RandomAccessFile

/**
 * Finds films with missing parts. An unfinished download has its full size from early on; the parts
 * that never arrived read as zeros, which a video doesn't contain in such long stretches. Looks at a
 * few KB every [STEP] bytes, so a big film takes a minute or so rather than a full read; a single
 * missing part smaller than that can go unnoticed.
 */
object GapCheck {
    /** True when parts are missing, null when [goOn] stopped the check. */
    fun hasGaps(file: File, goOn: () -> Boolean = { true }): Boolean? {
        RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            val sample = ByteArray(SAMPLE)
            var position = 0L
            while (position < length) {
                if (!goOn()) return null
                if (zeros(input, position, sample, length) && longGap(input, position, length)) return true
                val last = length - SAMPLE
                position = if (position < last && position + STEP > last) last else position + STEP
            }
        }
        return false
    }

    private fun zeros(input: RandomAccessFile, position: Long, buffer: ByteArray, length: Long): Boolean {
        val count = minOf(buffer.size.toLong(), length - position).toInt()
        input.seek(position)
        input.readFully(buffer, 0, count)
        return (0 until count).all { buffer[it] == 0.toByte() }
    }

    /** Whether the zeros at [position] go on for [GAP] bytes (padding and silent sound are much shorter). */
    private fun longGap(input: RandomAccessFile, position: Long, length: Long): Boolean {
        val block = ByteArray(SAMPLE)
        var from = position
        while (from - SAMPLE >= 0 && position - from < GAP && zeros(input, from - SAMPLE, block, length)) from -= SAMPLE
        var to = minOf(position + SAMPLE, length)
        while (to < length && to - from < GAP && zeros(input, to, block, length)) to = minOf(to + SAMPLE, length)
        return to - from >= GAP
    }

    private const val SAMPLE = 4 * 1024
    private const val GAP = 256 * 1024
    private const val STEP = 4L * 1024 * 1024
}
