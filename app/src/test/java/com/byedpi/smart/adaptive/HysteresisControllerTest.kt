package com.byedpi.smart.adaptive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HysteresisControllerTest {

    private var now = 100_000L

    private fun controller(
        minSwitch: Long = 90_000,
        window: Int = 20,
    ) = HysteresisController(
        minSwitchIntervalMs = minSwitch,
        windowSize = window,
        clock = { now },
    )

    @Test
    fun `three consecutive failures trigger a switch`() {
        val c = controller()
        assertEquals(HysteresisController.Action.NONE, c.onSample(true).action)
        assertEquals(HysteresisController.Action.NONE, c.onSample(false).action)
        assertEquals(HysteresisController.Action.NONE, c.onSample(false).action)
        assertEquals(HysteresisController.Action.SWITCH_AWAY, c.onSample(false).action)
    }

    @Test
    fun `switch cooldown blocks an immediate second switch`() {
        val c = controller()
        c.onSample(false)
        c.onSample(false)
        assertEquals(HysteresisController.Action.SWITCH_AWAY, c.onSample(false).action)
        c.onSwitchPerformed()

        // immediately again: failures accumulate but the cooldown holds
        now += 10_000
        assertEquals(HysteresisController.Action.NONE, c.onSample(false).action)
        assertEquals(HysteresisController.Action.NONE, c.onSample(false).action)
        assertEquals(HysteresisController.Action.NONE, c.onSample(false).action)

        // after the cooldown a new streak can trigger again
        now += 90_000
        assertEquals(HysteresisController.Action.SWITCH_AWAY, c.onSample(false).action)
    }

    @Test
    fun `two low-rate windows trigger a switch`() {
        val c = controller(window = 20)
        // alternating ok/fail: 50% rate, consecutive failures stay low
        var switchAway = false
        repeat(41) { index ->
            val decision = c.onSample(index % 2 == 1)
            if (decision.action == HysteresisController.Action.SWITCH_AWAY) {
                switchAway = true
            }
        }
        assertTrue("expected a window-based switch", switchAway)
    }

    @Test
    fun `a stable window resets counters`() {
        val c = controller(window = 10)
        repeat(10) { c.onSample(true) }
        val decision = c.onSample(true)
        assertEquals(HysteresisController.Action.RESET, decision.action)
    }

    @Test
    fun `hard failure switches even without history`() {
        val c = controller()
        assertEquals(HysteresisController.Action.SWITCH_AWAY, c.onHardFailure().action)
    }

    @Test
    fun `healthy samples never switch`() {
        val c = controller()
        repeat(500) { index ->
            val decision = c.onSample(index % 10 != 9)
            assertTrue("unexpected ${decision.action} at $index", decision.action != HysteresisController.Action.SWITCH_AWAY)
        }
    }

    @Test
    fun `canSwitchNow respects the interval`() {
        val c = controller(minSwitch = 1_000)
        assertTrue(c.canSwitchNow())
        c.onSwitchPerformed()
        assertFalse(c.canSwitchNow())
        now += 1_000
        assertTrue(c.canSwitchNow())
    }
}
