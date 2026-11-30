package com.byedpi.smart.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RollingStatsTest {

    @Test
    fun `ring buffer keeps only the newest items`() {
        val stats = RollingStats<Int>(3)
        (1..5).forEach(stats::add)
        assertEquals(listOf(3, 4, 5), stats.snapshot())
    }

    @Test
    fun `median handles odd and even sizes`() {
        assertEquals(30L, RollingStats.medianOf(listOf(10, 50, 30)))
        assertEquals(20L, RollingStats.medianOf(listOf(10, 30)))
        assertNull(RollingStats.medianOf(emptyList()))
    }

    @Test
    fun `iqr is robust`() {
        assertEquals(0L, RollingStats.iqrOf(listOf(5, 5, 5, 5, 5, 5, 5, 5)))
        val values = (1..100).map { it.toLong() }
        val iqr = RollingStats.iqrOf(values)!!
        // Q3(75) - Q1(25) ~ 50 for a uniform 1..100 sample
        assertEquals(50L, iqr)
    }

    @Test
    fun `iqr of short series is zero`() {
        assertEquals(0L, RollingStats.iqrOf(listOf(1, 2, 3)))
        assertNull(RollingStats.iqrOf(emptyList()))
    }
}
