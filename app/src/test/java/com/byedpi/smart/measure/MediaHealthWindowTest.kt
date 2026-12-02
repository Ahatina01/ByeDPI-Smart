package com.byedpi.smart.measure

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaHealthWindowTest {
    @Test
    fun liveStatusRequiresThreeFreshSuccessesAndInvalidatesImmediately() {
        assertEquals(MediaHealth.WAITING, mediaHealth(listOf(true), 500, true))
        assertEquals(MediaHealth.DEGRADED, mediaHealth(listOf(true, false, false), 500, true))
        assertEquals(MediaHealth.WAITING, mediaHealth(listOf(false, true, true), 500, true))
        assertEquals(MediaHealth.REPEATED_RANGE_OK, mediaHealth(listOf(false, true, true, true), 500, true))
        assertEquals(MediaHealth.STALE, mediaHealth(listOf(true, true, true), 181_000, true))
        assertEquals(MediaHealth.WAITING, mediaHealth(listOf(true, true, true), 500, false))
    }
}
