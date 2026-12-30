package io.github.sreepv43.streamhub.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThroughputTest {
    @Test
    fun onlyLoadingTimeCounts() {
        val t = Throughput()
        t.sample(1_000, loading = true)
        assertNull(t.mbps())
        for (i in 2..4) {
            t.add(2_500_000)
            t.sample(i * 1_000L, loading = true)
        }
        assertEquals(20.0, t.mbps()!!, 0.01)
        // The buffer is full for a minute: not a slow connection.
        t.sample(64_000, loading = false)
        t.add(2_500_000)
        t.sample(65_000, loading = true)
        assertEquals(20.0, t.mbps()!!, 0.01)
    }

    @Test
    fun aFilmNeedsItsSizeOverItsLength() {
        assertEquals(22.2, Throughput.needed(20_000_000_000, 7_200_000)!!, 0.1)
        assertNull(Throughput.needed(0, 7_200_000))
    }

    @Test
    fun theBufferStaysWithinTheAppsMemory() {
        assertEquals(64 shl 20, Throughput.bufferBytes(192L shl 20))
        assertEquals(138 shl 20, Throughput.bufferBytes(512L shl 20))
    }
}
