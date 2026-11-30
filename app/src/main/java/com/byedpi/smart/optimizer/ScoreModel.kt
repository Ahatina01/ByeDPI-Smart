package com.byedpi.smart.optimizer

import kotlin.math.log10
import kotlin.math.max

/**
 * Turns [CandidateMetrics] into an integral 0..100 score.
 *
 *   Score = 100 × (wS·S + wL·latency + wT·ttfb + wB·throughput
 *                 + wJ·jitter + wC·cleanliness)
 *
 * Normalizations (documented in docs/ALGORITHM.md):
 *   latency    : (800 − medianConnectMs) / 750
 *   ttfb       : (2000 − medianTtfbMs) / 1900
 *   throughput : log10(1+kbps) / log10(1+50000)   (log scale up to ~50 Mbps)
 *   jitter     : 1 − iqrTtfb / 1000
 *   cleanliness: 1 − midStreamErrors / rounds
 *
 * Hard gate: successRate < 0.5 (or no successful round) excludes a candidate
 * from scoring entirely.
 */
object ScoreModel {

    data class Weights(
        val success: Double = 0.35,
        val latency: Double = 0.15,
        val ttfb: Double = 0.20,
        val throughput: Double = 0.15,
        val jitter: Double = 0.10,
        val cleanliness: Double = 0.05,
    ) {
        val sum: Double get() = success + latency + ttfb + throughput + jitter + cleanliness
    }

    const val MIN_SUCCESS_RATE = 0.5

    val DEFAULT = Weights()

    fun passesGates(metrics: CandidateMetrics): Boolean =
        metrics.successRounds > 0 && metrics.successRate >= MIN_SUCCESS_RATE

    fun score(metrics: CandidateMetrics, weights: Weights = DEFAULT): Int? {
        if (!passesGates(metrics)) return null

        val latency = normalizeLatency(metrics.medianConnectMs)
        val ttfb = normalizeTtfb(metrics.medianTtfbMs)
        val throughput = normalizeThroughput(metrics.medianKbps)
        val jitter = normalizeJitter(metrics.iqrTtfbMs)
        val cleanliness = normalizeCleanliness(metrics.midStreamErrors, metrics.rounds)
        val success = metrics.successRate.coerceIn(0.0, 1.0)

        val raw = weights.success * success +
            weights.latency * latency +
            weights.ttfb * ttfb +
            weights.throughput * throughput +
            weights.jitter * jitter +
            weights.cleanliness * cleanliness

        val normalized = if (weights.sum > 0) raw / weights.sum else raw
        return (normalized * 100).coerceIn(0.0, 100.0).toInt()
    }

    /** Tie-breaking: lower jitter wins, then lower TTFB. */
    fun better(a: CandidateResult, b: CandidateResult): Boolean {
        val sa = a.score ?: -1
        val sb = b.score ?: -1
        if (sa != sb) return sa > sb
        val ja = a.metrics.iqrTtfbMs ?: Long.MAX_VALUE
        val jb = b.metrics.iqrTtfbMs ?: Long.MAX_VALUE
        if (ja != jb) return ja < jb
        return (a.metrics.medianTtfbMs ?: Long.MAX_VALUE) < (b.metrics.medianTtfbMs ?: Long.MAX_VALUE)
    }

    fun normalizeLatency(medianConnectMs: Long?): Double {
        val v = medianConnectMs ?: return 0.0
        return clamp01((800.0 - v) / 750.0)
    }

    fun normalizeTtfb(medianTtfbMs: Long?): Double {
        val v = medianTtfbMs ?: return 0.0
        return clamp01((2000.0 - v) / 1900.0)
    }

    fun normalizeThroughput(medianKbps: Long?): Double {
        val v = medianKbps ?: return 0.0
        if (v <= 0) return 0.0
        return clamp01(log10(1.0 + v) / log10(1.0 + 50_000.0))
    }

    fun normalizeJitter(iqrTtfbMs: Long?): Double {
        val v = iqrTtfbMs ?: return 1.0
        return clamp01(1.0 - v / 1000.0)
    }

    fun normalizeCleanliness(midStreamErrors: Int, rounds: Int): Double {
        if (rounds <= 0) return 1.0
        return clamp01(1.0 - midStreamErrors.toDouble() / rounds)
    }

    private fun clamp01(v: Double): Double = max(0.0, kotlin.math.min(1.0, v))
}
