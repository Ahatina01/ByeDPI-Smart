package com.byedpi.smart.optimizer

import com.byedpi.smart.measure.TrafficBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficBudgetTest {

    @Test
    fun `canAfford fails when the budget would be exceeded`() {
        val budget = TrafficBudget(totalBytes = 1_000)
        assertTrue(budget.canAfford(600))
        budget.consume(600)
        assertTrue(budget.canAfford(400))
        budget.consume(400)
        assertFalse(budget.canAfford(1))
    }

    @Test
    fun `consume accounts real bytes`() {
        val budget = TrafficBudget(totalBytes = 1_000)
        budget.consume(500)
        assertEquals(500L, budget.consumedBytes)
        assertEquals(500L, budget.remainingBytes)
        assertFalse(budget.exhausted)
        budget.consume(500)
        assertTrue(budget.exhausted)
        assertEquals(0L, budget.remainingBytes)
    }

    @Test
    fun `predefined budgets match the spec`() {
        assertEquals(15L * 1024 * 1024, TrafficBudget.FULL_TEST_BUDGET)
        assertEquals(4L * 1024 * 1024, TrafficBudget.LITE_TEST_BUDGET)
        assertEquals(128L * 1024, TrafficBudget.FULL_BODY_SAMPLE_BYTES)
        assertEquals(64L * 1024, TrafficBudget.LITE_BODY_SAMPLE_BYTES)
    }
}
