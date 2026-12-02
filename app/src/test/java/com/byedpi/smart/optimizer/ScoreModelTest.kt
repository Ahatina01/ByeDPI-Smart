package com.byedpi.smart.optimizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoreModelTest {

    private fun metrics(
        rounds: Int = 4,
        success: Int = 4,
        connect: Long? = 100,
        ttfb: Long? = 300,
        kbps: Long? = 5_000,
        iqr: Long? = 50,
        midStream: Int = 0,
    ) = CandidateMetrics(
        rounds = rounds,
        successRounds = success,
        medianConnectMs = connect,
        medianTtfbMs = ttfb,
        medianKbps = kbps,
        iqrTtfbMs = iqr,
        midStreamErrors = midStream,
    )

    @Test
    fun `gates exclude candidates below 50 percent success`() {
        assertFalse(ScoreModel.passesGates(metrics(rounds = 4, success = 1)))
        assertFalse(ScoreModel.passesGates(metrics(rounds = 4, success = 0)))
        assertTrue(ScoreModel.passesGates(metrics(rounds = 4, success = 2)))
        assertNull(ScoreModel.score(metrics(rounds = 4, success = 1)))
    }

    @Test
    fun `perfect metrics produce a high score`() {
        val score = ScoreModel.score(
            metrics(success = 4, connect = 30, ttfb = 100, kbps = 40_000, iqr = 0, midStream = 0)
        )
        assertTrue("score=$score", score != null && score > 90)
    }

    @Test
    fun `score degrades with poor metrics`() {
        val good = ScoreModel.score(metrics(success = 4, connect = 30, ttfb = 100))!!
        val bad = ScoreModel.score(metrics(success = 3, connect = 700, ttfb = 1_800, kbps = 100, iqr = 900))!!
        assertTrue(good > bad)
        assertEquals(0.0, ScoreModel.normalizeLatency(900.let { 900L }), 1e-9)
    }

    @Test
    fun `normalizations are clamped to 0 and 1`() {
        assertEquals(0.0, ScoreModel.normalizeLatency(800), 1e-9)
        assertEquals(0.0, ScoreModel.normalizeLatency(5_000), 1e-9)
        assertEquals(1.0, ScoreModel.normalizeLatency(50), 1e-9)
        assertEquals(1.0, ScoreModel.normalizeTtfb(100), 1e-9)
        assertEquals(0.0, ScoreModel.normalizeTtfb(2_000), 1e-9)
        assertEquals(0.0, ScoreModel.normalizeThroughput(0), 1e-9)
        assertTrue(ScoreModel.normalizeThroughput(50_000) > 0.99)
        assertEquals(1.0, ScoreModel.normalizeJitter(0), 1e-9)
        assertEquals(0.0, ScoreModel.normalizeJitter(1_500), 1e-9)
        assertEquals(0.5, ScoreModel.normalizeCleanliness(2, 4), 1e-9)
        assertEquals(1.0, ScoreModel.normalizeCleanliness(0, 0), 1e-9)
    }

    @Test
    fun `throughput uses a log scale`() {
        // 10x speed is far less than 10x score
        val low = ScoreModel.normalizeThroughput(100)
        val high = ScoreModel.normalizeThroughput(1_000)
        assertTrue(high > low)
        assertTrue(high - low < 0.25)
    }

    @Test
    fun `better breaks ties by jitter then ttfb`() {
        val a = CandidateResult(
            candidate = Candidate("a", CandidateKind.STRATEGY, "a", "a"),
            metrics = metrics(rounds = 4, success = 4, connect = 100, ttfb = 300, iqr = 40),
            score = 80,
        )
        val bTieWorseJitter = a.copy(
            candidate = a.candidate.copy(id = "b"),
            metrics = metrics(rounds = 4, success = 4, connect = 100, ttfb = 300, iqr = 90),
            score = 80,
        )
        val bTieWorseTtfb = a.copy(
            candidate = a.candidate.copy(id = "c"),
            metrics = metrics(rounds = 4, success = 4, connect = 100, ttfb = 500, iqr = 40),
            score = 80,
        )
        val bBetterScore = a.copy(
            candidate = a.candidate.copy(id = "d"),
            score = 81,
        )

        assertTrue(ScoreModel.better(a, bTieWorseJitter))
        assertFalse(ScoreModel.better(bTieWorseJitter, a))
        assertTrue(ScoreModel.better(a, bTieWorseTtfb))
        assertFalse(ScoreModel.better(a, bBetterScore))
        assertTrue(ScoreModel.better(bBetterScore, a))
    }
}
