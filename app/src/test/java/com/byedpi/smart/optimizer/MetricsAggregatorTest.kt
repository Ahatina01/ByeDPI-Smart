package com.byedpi.smart.optimizer

import com.byedpi.smart.measure.ProbeSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsAggregatorTest {

    @Test
    fun `aggregate computes medians and counts`() {
        val samples = listOf(
            successSample(connectMs = 20, ttfbMs = 100, bodyBytes = 128 * 1024, bodyMs = 400),
            successSample(connectMs = 40, ttfbMs = 300, bodyBytes = 128 * 1024, bodyMs = 500),
            successSample(connectMs = 30, ttfbMs = 200, bodyBytes = 128 * 1024, bodyMs = 300),
            ProbeSample(success = false, errorKind = com.byedpi.smart.measure.ProbeErrorKind.MID_STREAM_RESET, midStreamError = true),
        )

        val metrics = MetricsAggregator.aggregate(samples)

        assertEquals(4, metrics.rounds)
        assertEquals(3, metrics.successRounds)
        assertEquals(30L, metrics.medianConnectMs)
        assertEquals(200L, metrics.medianTtfbMs)
        // kbps of successful body reads: 131072*8/400=2621, /500=2097, /300=3495 -> median 2621
        assertEquals(2621L, metrics.medianKbps)
        // mid-stream reset counts even though that round failed
        assertEquals(1, metrics.midStreamErrors)
    }

    @Test
    fun `mid-stream resets are counted even on failed rounds`() {
        val samples = listOf(
            ProbeSample(success = true, connectMs = 10, ttfbMs = 50),
            ProbeSample(success = false, midStreamError = true, errorKind = com.byedpi.smart.measure.ProbeErrorKind.MID_STREAM_RESET),
            ProbeSample(success = false, midStreamError = true, errorKind = com.byedpi.smart.measure.ProbeErrorKind.MID_STREAM_RESET),
        )
        val metrics = MetricsAggregator.aggregate(samples)
        assertEquals(3, metrics.rounds)
        assertEquals(1, metrics.successRounds)
        assertEquals(2, metrics.midStreamErrors)
    }

    @Test
    fun `empty samples produce a zeroed profile`() {
        val metrics = MetricsAggregator.aggregate(emptyList())
        assertEquals(0, metrics.rounds)
        assertNull(metrics.medianConnectMs)
        assertEquals(0.0, metrics.successRate, 1e-9)
    }

    @Test
    fun `success rate matches the definition`() {
        val samples = (1..6).map { index ->
            if (index % 3 == 0) {
                ProbeSample(success = false)
            } else {
                ProbeSample(success = true, connectMs = 10, ttfbMs = 50)
            }
        }
        val metrics = MetricsAggregator.aggregate(samples)
        assertEquals(4.0 / 6.0, metrics.successRate, 1e-9)
        assertTrue(metrics.rounds == 6 && metrics.successRounds == 4)
    }

    private fun successSample(
        connectMs: Long,
        ttfbMs: Long,
        bodyBytes: Long = 0,
        bodyMs: Long = 0,
    ) = ProbeSample(
        success = true,
        connectMs = connectMs,
        tlsMs = connectMs / 2,
        ttfbMs = ttfbMs,
        bodyBytes = bodyBytes,
        bodyMs = if (bodyMs > 0) bodyMs else null,
    )
}
