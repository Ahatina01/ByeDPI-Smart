package com.byedpi.smart.adaptive

/**
 * Hysteresis / anti-flapping state machine (docs/ALGORITHM.md §5.4).
 *
 * A configuration is only switched away from when BOTH conditions hold:
 *  - `degradeConsecutiveFailures` probes failed in a row, or the success
 *    rate of the last `windowSize` probes dropped below
 *    `degradeSuccessThreshold` for two consecutive window evaluations;
 *  - the minimum interval since the last switch has passed.
 *
 * Pure logic -> unit-testable.
 */
class HysteresisController(
    private val minSwitchIntervalMs: Long = 90_000,
    private val degradeSuccessThreshold: Double = 0.6,
    private val degradeConsecutiveFailures: Int = 3,
    private val windowSize: Int = 20,
    private val windowSuccessFloor: Double = 0.5,
    private val clock: () -> Long = android.os.SystemClock::elapsedRealtime,
) {

    enum class Action { NONE, SWITCH_AWAY, RESET }

    data class Decision(val action: Action, val reason: String = "")

    private val window = ArrayDeque<Boolean>()
    private var consecutiveFailures = 0
    private var lowWindowStreak = 0
    private var lastSwitchAt: Long = 0L
    private var windowDirty = false

    fun onSample(success: Boolean): Decision {
        window.addLast(success)
        while (window.size > windowSize) window.removeFirst()
        windowDirty = true

        if (success) {
            consecutiveFailures = 0
        } else {
            consecutiveFailures++
        }

        if (consecutiveFailures >= degradeConsecutiveFailures) {
            if (canSwitchNow()) {
                return Decision(Action.SWITCH_AWAY, "consecutive-failures")
            }
            return Decision(Action.NONE, "degraded-but-cooldown")
        }

        // Full-window evaluation only once the window is full.
        if (window.size >= windowSize && windowDirty) {
            windowDirty = false
            val rate = window.count { it }.toDouble() / window.size
            if (rate < degradeSuccessThreshold) {
                lowWindowStreak++
                if (lowWindowStreak >= 2 && canSwitchNow()) {
                    return Decision(Action.SWITCH_AWAY, "window-success-rate")
                }
            } else {
                lowWindowStreak = 0
                if (rate > 0.9) {
                    return Decision(Action.RESET, "stable")
                }
            }
        }

        return Decision(Action.NONE)
    }

    /** Hard failure (0% success) ignores the switch cooldown. */
    fun onHardFailure(): Decision =
        if (window.isEmpty() || window.count { it } == 0) {
            Decision(Action.SWITCH_AWAY, "hard-failure")
        } else {
            Decision(Action.NONE)
        }

    fun onSwitchPerformed() {
        lastSwitchAt = clock()
        consecutiveFailures = 0
        lowWindowStreak = 0
        windowDirty = false
    }

    fun onRecovered() {
        consecutiveFailures = 0
        lowWindowStreak = 0
    }

    fun canSwitchNow(): Boolean = clock() - lastSwitchAt >= minSwitchIntervalMs

    fun reset() {
        window.clear()
        consecutiveFailures = 0
        lowWindowStreak = 0
        lastSwitchAt = 0L
        windowDirty = false
    }
}
