package com.byedpi.smart.optimizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CandidateGeneratorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `direct is always the first candidate`() {
        val priors = PriorsStore(tmp.newFile())
        val generator = CandidateGenerator(priors)
        val candidates = generator.generate(listOf("-s1", "-s2"))

        assertEquals(CandidateKind.DIRECT, candidates.first().kind)
        assertEquals(3, candidates.size)
        assertTrue(candidates.drop(1).all { it.kind == CandidateKind.STRATEGY })
    }

    @Test
    fun `historical priors order the strategies`() {
        val priorsFile = tmp.newFile()
        val priors = PriorsStore(priorsFile)
        val strategies = listOf("-sA", "-sB", "-sC")

        // -sB historically worked and scored high
        val idB = CandidateGenerator.idFor(1, strategies)
        priors.record(idB, score = 90, success = true)
        // -sC never worked: must sort below the untested -sA
        val idC = CandidateGenerator.idFor(2, strategies)
        priors.record(idC, score = 40, success = false)

        val candidates = CandidateGenerator(priors).generate(strategies)

        val order = candidates.drop(1).map { it.args }
        // best-known first, then untested, then known-bad
        assertEquals(listOf("-sB", "-sA", "-sC"), order)
    }

    @Test
    fun `ids are stable regardless of prior order`() {
        val strategies = listOf("-sA", "-sB")
        val id1 = CandidateGenerator.idFor(1, strategies)
        val id2 = CandidateGenerator.idFor(1, strategies)
        assertEquals(id1, id2)
    }

    @Test
    fun `priors persist across store instances`() {
        val file = tmp.newFile()
        val strategies = listOf("-sA")
        val id = CandidateGenerator.idFor(0, strategies)

        PriorsStore(file).record(id, score = 80, success = true)
        val second = PriorsStore(file)

        val entry = second.priorValue(id)
        assertTrue("expected positive prior, got $entry", entry > 0)
    }
}
