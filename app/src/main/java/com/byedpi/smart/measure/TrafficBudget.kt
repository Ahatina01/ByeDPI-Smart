package com.byedpi.smart.measure

import java.util.concurrent.atomic.AtomicLong

/**
 * Hard traffic budget for one optimization run. [consume] accounts the bytes
 * actually transferred; [canAfford] is a non-mutating pre-check used before
 * starting a measurement phase. When the budget is exhausted the pipeline
 * stops early and the optimizer picks the best of already tested candidates.
 *
 * consume() is deliberately allowed to exceed the budget slightly: a probe
 * that was already afforded when it started must be accounted honestly.
 */
class TrafficBudget(val totalBytes: Long) {

    private val consumed = AtomicLong(0L)

    val consumedBytes: Long get() = consumed.get()
    val exhausted: Boolean get() = consumed.get() >= totalBytes
    val remainingBytes: Long get() = (totalBytes - consumed.get()).coerceAtLeast(0L)

    /** Non-mutating check: can we afford to transfer [bytes] more? */
    fun canAfford(bytes: Long): Boolean = consumed.get() + bytes <= totalBytes

    /** Accounts actually transferred bytes. */
    fun consume(bytes: Long) {
        consumed.addAndGet(bytes.coerceAtLeast(0L))
    }

    companion object {
        const val FULL_TEST_BUDGET = 15L * 1024 * 1024
        const val LITE_TEST_BUDGET = 4L * 1024 * 1024
        const val FULL_BODY_SAMPLE_BYTES = 128L * 1024
        const val LITE_BODY_SAMPLE_BYTES = 64L * 1024
    }
}
