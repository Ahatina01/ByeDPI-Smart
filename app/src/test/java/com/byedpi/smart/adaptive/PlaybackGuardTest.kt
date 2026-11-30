package com.byedpi.smart.adaptive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackGuardTest {

    private var time = 0L
    private var bytes = 0L

    private fun guard(threshold: Long = 100 * 1024) = PlaybackGuard(
        thresholdBytesPerSec = threshold,
        windowSamples = 12,
        sustainedSamples = 6,
        sampler = { bytes },
        clock = { time },
    )

    @Test
    fun `detects a sustained download`() {
        val g = guard()
        // 300 KB/s for 12 samples of 10 s
        repeat(12) {
            bytes += 300L * 1024 * 10
            time += 10_000
            g.tick()
        }
        assertTrue(g.isActive())
    }

    @Test
    fun `idle traffic is not playback`() {
        val g = guard()
        repeat(12) {
            bytes += 4L * 1024
            time += 10_000
            g.tick()
        }
        assertFalse(g.isActive())
    }

    @Test
    fun `a short burst is not sustained playback`() {
        val g = guard()
        // 3 fast samples then silence
        repeat(3) {
            bytes += 500L * 1024
            time += 10_000
            g.tick()
        }
        repeat(12) {
            bytes += 1L * 1024
            time += 10_000
            g.tick()
        }
        assertFalse(g.isActive())
    }

    @Test
    fun `activity ends when traffic stops`() {
        val g = guard()
        repeat(12) {
            bytes += 300L * 1024 * 10
            time += 10_000
            g.tick()
        }
        assertTrue(g.isActive())
        repeat(12) {
            bytes += 1L * 1024
            time += 10_000
            g.tick()
        }
        assertFalse(g.isActive())
    }

    @Test
    fun `reset clears the window`() {
        val g = guard()
        repeat(12) {
            bytes += 300L * 1024
            time += 10_000
            g.tick()
        }
        g.reset()
        assertFalse(g.isActive())
    }
}
