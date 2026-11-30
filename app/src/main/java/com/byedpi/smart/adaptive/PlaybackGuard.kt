package com.byedpi.smart.adaptive

/**
 * Detects an active download stream (e.g. video playback) by sampling the
 * app UID's received bytes. When active, planned configuration switches are
 * postponed so playback is not interrupted without necessity.
 *
 * Pure logic, injected sampler -> unit-testable.
 */
class PlaybackGuard(
    private val thresholdBytesPerSec: Long = 100L * 1024,
    private val windowSamples: Int = 12,          // 12 x 10 s = 2 min
    private val sustainedSamples: Int = 6,        // 6 x 10 s = 1 min
    private val sampler: () -> Long = {
        android.net.TrafficStats.getUidRxBytes(android.os.Process.myUid())
    },
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) {

    private val rates = ArrayDeque<Long>()
    private var lastBytes: Long? = null
    private var lastTime: Long? = null

    /** Takes one sample; returns true when playback is likely active. */
    fun tick(): Boolean {
        val bytes = sampler()
        val time = clock()
        val lastB = lastBytes
        val lastT = lastTime
        lastBytes = bytes
        lastTime = time

        if (lastB != null && lastT != null && time > lastT) {
            val rate = (bytes - lastB) * 1000 / (time - lastT)
            rates.addLast(rate.coerceAtLeast(0))
            while (rates.size > windowSamples) rates.removeFirst()
        }

        return isActive()
    }

    fun isActive(): Boolean {
        if (rates.size < sustainedSamples) return false
        val above = rates.count { it >= thresholdBytesPerSec }
        return above >= sustainedSamples
    }

    fun reset() {
        rates.clear()
        lastBytes = null
        lastTime = null
    }
}
