package com.byedpi.smart.optimizer

import com.byedpi.smart.measure.ProbeTarget
import com.byedpi.smart.measure.TrafficBudget

enum class TestMode { FULL, LITE }

/**
 * All knobs of one optimization run. Defaults follow docs/ALGORITHM.md;
 * LITE is the default for metered networks.
 */
data class OptimizerSettings(
    val mode: TestMode,
    val sni: String,
    val screenTimeoutMs: Long = 4_000,
    val metricsRounds: Int,
    val verifyRounds: Int,
    val topMetrics: Int = 8,
    val topVerify: Int = 3,
    val bodySampleBytes: Long,
    val budgetBytes: Long,
    val concurrency: Int = EnginePool.defaultWorkerCount(),
    val reachTarget: ProbeTarget = ProbeTarget.primaryReach(),
) {
    companion object {
        fun full(sni: String, concurrency: Int = EnginePool.defaultWorkerCount()) = OptimizerSettings(
            mode = TestMode.FULL,
            sni = sni,
            metricsRounds = 3,
            verifyRounds = 5,
            bodySampleBytes = TrafficBudget.FULL_BODY_SAMPLE_BYTES,
            budgetBytes = TrafficBudget.FULL_TEST_BUDGET,
            concurrency = concurrency,
        )

        fun lite(sni: String, concurrency: Int = EnginePool.defaultWorkerCount()) = OptimizerSettings(
            mode = TestMode.LITE,
            sni = sni,
            metricsRounds = 2,
            verifyRounds = 3,
            bodySampleBytes = TrafficBudget.LITE_BODY_SAMPLE_BYTES,
            budgetBytes = TrafficBudget.LITE_TEST_BUDGET,
            concurrency = concurrency,
        )
    }
}
