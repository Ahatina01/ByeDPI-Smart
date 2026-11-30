package com.byedpi.smart.optimizer

import com.byedpi.smart.measure.ProbeErrorKind
import com.byedpi.smart.measure.ProbeSample

enum class CandidateKind { DIRECT, STRATEGY }

data class Candidate(
    val id: String,
    val kind: CandidateKind,
    val args: String,
    val displayName: String,
)

/** Aggregated per-candidate metrics computed from [ProbeSample]s. */
data class CandidateMetrics(
    val rounds: Int,
    val successRounds: Int,
    val medianConnectMs: Long? = null,
    val medianTtfbMs: Long? = null,
    val medianKbps: Long? = null,
    val iqrTtfbMs: Long? = null,
    val midStreamErrors: Int = 0,
) {
    val successRate: Double
        get() = if (rounds == 0) 0.0 else successRounds.toDouble() / rounds
}

/** Final state of one candidate after the optimization run. */
data class CandidateResult(
    val candidate: Candidate,
    val metrics: CandidateMetrics,
    val score: Int? = null,
    val excluded: Boolean = false,
    val stageReached: Int = 0,
    val engineFailed: Boolean = false,
    val errors: List<ProbeErrorKind> = emptyList(),
    val samples: List<ProbeSample> = emptyList(),
)

object MetricsAggregator {

    fun aggregate(samples: List<ProbeSample>): CandidateMetrics {
        val success = samples.filter { it.success }
        val connectValues = success.mapNotNull { it.connectMs }
        val ttfbValues = success.mapNotNull { it.ttfbMs }
        val kbpsValues = success.mapNotNull { it.kbps }
        return CandidateMetrics(
            rounds = samples.size,
            successRounds = success.size,
            medianConnectMs = median(connectValues),
            medianTtfbMs = median(ttfbValues),
            medianKbps = median(kbpsValues),
            iqrTtfbMs = iqr(ttfbValues),
            midStreamErrors = samples.count { it.midStreamError },
        )
    }

    private fun median(values: List<Long>): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
    }

    private fun iqr(values: List<Long>): Long? {
        if (values.size < 4) return 0L
        val sorted = values.sorted()
        return sorted[sorted.size * 3 / 4] - sorted[sorted.size / 4]
    }
}
