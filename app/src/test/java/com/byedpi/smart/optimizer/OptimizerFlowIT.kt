package com.byedpi.smart.optimizer

import com.byedpi.smart.data.Configuration
import com.byedpi.smart.measure.ProbeErrorKind
import com.byedpi.smart.measure.ProbeRunner
import com.byedpi.smart.measure.ProbeSample
import com.byedpi.smart.measure.ProbeTarget
import com.byedpi.smart.measure.TrafficBudget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Integration tests of the staged selection pipeline with a scripted engine
 * pool and prober: no real sockets, deterministic outcomes.
 */
class OptimizerFlowIT {

    private class FakeLeaser(
        private val crashArgs: Set<String> = emptySet(),
        private val gateArgs: String? = null,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : EngineLeaser {
        val started = AtomicInteger(0)
        val stopped = AtomicInteger(0)
        val active = AtomicInteger(0)
        val entered = AtomicInteger(0)

        override suspend fun <T> withEngine(
            configFactory: (slot: Int) -> Configuration,
            block: suspend (endpoint: InetSocketAddress) -> T,
        ): T {
            val config = configFactory(0)
            started.incrementAndGet()
            val args = config.args.lastOrNull() ?: ""
            if (args in crashArgs) {
                stopped.incrementAndGet()
                throw EngineLeaseException("engine crash on $args")
            }
            active.incrementAndGet()
            try {
                if (args == gateArgs) {
                    entered.incrementAndGet()
                    gate?.await()
                }
                return block(InetSocketAddress("127.0.0.1", config.port))
            } finally {
                active.decrementAndGet()
                stopped.incrementAndGet()
            }
        }

        override fun basePortFor(slot: Int): Int = OptimizerFlow.WORKER_BASE_PORT + slot
    }

    private class FakeProber(
        private val portToArgs: Map<Int, String>,
        private val budget: TrafficBudget?,
        private val gateArgs: String? = null,
        private val gate: CompletableDeferred<Unit>? = null,
        private val sampleFor: (args: String, probeIndex: Int, target: ProbeTarget) -> ProbeSample,
    ) : ProbeRunner {
        private val counts = ConcurrentHashMap<String, Int>()
        val entered = AtomicInteger(0)

        override suspend fun probe(
            target: ProbeTarget,
            proxy: InetSocketAddress?,
            timeoutMs: Long,
        ): ProbeSample {
            val args = if (proxy == null) "direct" else portToArgs[proxy.port] ?: "unknown"
            if (args == gateArgs) {
                entered.incrementAndGet()
                gate?.await()
            }
            val index = counts.merge(args, 1, Int::plus) ?: 1
            val sample = sampleFor(args, index, target)
            budget?.consume(if (target.maxBodyBytes > 0) target.maxBodyBytes else 2_048)
            return sample
        }
    }

    private val argsToPort = mapOf(
        "A" to 30_001,
        "B" to 30_002,
        "C" to 30_003,
        "D" to 30_004,
        "F" to 30_005,
    )
    private val portToArgs = argsToPort.entries.associate { (k, v) -> v to k }

    private fun candidates(vararg args: String): List<Candidate> =
        listOf(Candidate("direct", CandidateKind.DIRECT, "", "direct")) +
            args.mapIndexed { index, a ->
                Candidate("s$index:$a", CandidateKind.STRATEGY, a, "#${index + 1} $a")
            }

    private fun settings(budgetBytes: Long) = OptimizerSettings(
        mode = TestMode.FULL,
        sni = "google.com",
        metricsRounds = 2,
        verifyRounds = 2,
        topMetrics = 3,
        topVerify = 2,
        bodySampleBytes = 128 * 1024,
        budgetBytes = budgetBytes,
        concurrency = 2,
    )

    private fun configFactory(args: String, slot: Int): Configuration =
        Configuration(
            args = listOf("ciadpi", args),
            host = "127.0.0.1",
            port = argsToPort[args] ?: (OptimizerFlow.WORKER_BASE_PORT + slot),
        )

    /** A - fast and healthy, B - slow but working, C - blocked, D - engine crash. */
    private fun defaultScript(args: String, probeIndex: Int, target: ProbeTarget): ProbeSample =
        when (args) {
            "direct" -> ProbeSample(success = true, connectMs = 15, tlsMs = 10, ttfbMs = 80,
                bodyBytes = target.maxBodyBytes, bodyMs = 100)
            "A" -> if (target.maxBodyBytes > 0) {
                ProbeSample(success = true, connectMs = 30, ttfbMs = 150, bodyBytes = 128 * 1024, bodyMs = 400)
            } else {
                ProbeSample(success = true, connectMs = 30, ttfbMs = 150)
            }
            "B" -> if (target.maxBodyBytes > 0) {
                ProbeSample(success = true, connectMs = 200, ttfbMs = 900, bodyBytes = 128 * 1024, bodyMs = 2_000)
            } else {
                ProbeSample(success = true, connectMs = 200, ttfbMs = 900)
            }
            else -> ProbeSample(success = false, errorKind = ProbeErrorKind.CONNECT_TIMEOUT)
        }

    @Test
    fun `selects the healthiest candidate and marks failures`() {
        val leaser = FakeLeaser(crashArgs = setOf("D"))
        val budget = TrafficBudget(totalBytes = 100L * 1024 * 1024)
        val prober = FakeProber(portToArgs, budget, sampleFor = ::defaultScript)
        val flow = OptimizerFlow(
            leaser = leaser,
            prober = prober,
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )

        val outcome = kotlinx.coroutines.runBlocking {
            flow.run(candidates("A", "B", "C", "D"))
        }

        assertEquals("A", outcome.winner?.candidate?.args)
        assertTrue(outcome.baselineDirectOk)
        assertFalse(outcome.budgetExhausted)

        val byId = outcome.results.associateBy { it.candidate.id }
        val a = byId.getValue("s0:A")
        val b = byId.getValue("s1:B")
        val c = byId.getValue("s2:C")
        val d = byId.getValue("s3:D")

        assertTrue(a.stageReached == 3)
        assertNotNull(a.score)
        assertNotNull(b.score)
        assertTrue(a.score!! > b.score!!)

        assertTrue(c.excluded)
        assertNull(c.score)

        assertTrue(d.engineFailed)
        assertTrue(d.excluded)

        // every lease was closed
        assertEquals(leaser.started.get(), leaser.stopped.get())
        assertEquals(0, leaser.active.get())
    }

    @Test
    fun `a fluke passing the screen is excluded after re-measurement`() {
        val leaser = FakeLeaser()
        val budget = TrafficBudget(totalBytes = 100L * 1024 * 1024)
        val prober = FakeProber(portToArgs, budget) { args, probeIndex, target ->
            if (args == "F" && probeIndex == 1) {
                // one lucky response during screening
                ProbeSample(success = true, connectMs = 50, ttfbMs = 300)
            } else {
                defaultScript(args, probeIndex, target)
            }
        }
        val flow = OptimizerFlow(
            leaser = leaser,
            prober = prober,
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )

        val outcome = kotlinx.coroutines.runBlocking {
            flow.run(candidates("F"))
        }

        assertNull("a fluke must not win", outcome.winner)
        val f = outcome.results.first { it.candidate.args == "F" }
        assertTrue(f.excluded)
        assertTrue(f.metrics.successRounds < f.metrics.rounds)
    }

    @Test
    fun `budget exhaustion stops the run early`() {
        val leaser = FakeLeaser()
        val budget = TrafficBudget(totalBytes = 8 * 1_024)
        val prober = FakeProber(portToArgs, budget, sampleFor = ::defaultScript)
        val flow = OptimizerFlow(
            leaser = leaser,
            prober = prober,
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )

        val outcome = kotlinx.coroutines.runBlocking {
            flow.run(candidates("A", "B", "C"))
        }

        assertTrue(outcome.budgetExhausted)
        assertTrue(outcome.results.isNotEmpty())
        assertEquals(0, leaser.active.get())
    }

    @Test
    fun `budget exhausted before verification cannot produce a winner`() = runBlocking {
        val budget = TrafficBudget(3 * 16_384 + 2 * (2_048 + 128 * 1_024))
        val flow = OptimizerFlow(
            leaser = FakeLeaser(),
            prober = FakeProber(portToArgs, budget, sampleFor = ::defaultScript),
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )

        val outcome = flow.run(candidates("A"))

        assertTrue(outcome.budgetExhausted)
        assertNull(outcome.winner)
        assertEquals(2, outcome.results.first { it.candidate.args == "A" }.stageReached)
    }

    @Test
    fun `good metrics cannot hide a total failure during verification`() = runBlocking {
        val budget = TrafficBudget(15L * 1024 * 1024)
        val prober = FakeProber(portToArgs, budget) { args, index, target ->
            if (args == "A" && index > 5) ProbeSample(success = false, errorKind = ProbeErrorKind.CONNECT_TIMEOUT)
            else defaultScript(args, index, target)
        }
        val flow = OptimizerFlow(
            leaser = FakeLeaser(),
            prober = prober,
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )

        val outcome = flow.run(candidates("A"))

        assertNull(outcome.winner)
        val result = outcome.results.first { it.candidate.args == "A" }
        assertEquals(3, result.stageReached)
        assertTrue(result.excluded)
    }

    @Test
    fun `successful reachability and empty media responses cannot produce a winner`() = runBlocking {
        val budget = TrafficBudget(15L * 1024 * 1024)
        val flow = OptimizerFlow(
            leaser = FakeLeaser(),
            prober = FakeProber(portToArgs, budget) { _, _, _ ->
                ProbeSample(success = true, connectMs = 47, ttfbMs = 47)
            },
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )
        val result = flow.run(candidates("A"))
        assertNull(result.winner)
        assertTrue(result.results.last().errors.contains(ProbeErrorKind.MEDIA_INCOMPLETE))
    }

    @Test
    fun `one failed media transfer in final verification disqualifies the candidate`() = runBlocking {
        val budget = TrafficBudget(15L * 1024 * 1024)
        val flow = OptimizerFlow(
            leaser = FakeLeaser(),
            prober = FakeProber(portToArgs, budget) { args, index, target ->
                if (args == "A" && index == 7) ProbeSample(success = false, errorKind = ProbeErrorKind.TIMEOUT)
                else defaultScript(args, index, target)
            },
            budget = budget,
            settings = settings(budget.totalBytes).copy(verifyRounds = 3),
            publish = {},
            configFactory = ::configFactory,
        )
        val outcome = flow.run(candidates("A"))
        assertNull(outcome.winner)
        assertTrue(outcome.results.last().errors.contains(ProbeErrorKind.TIMEOUT))
    }

    @Test
    fun `cancellation releases every engine lease`() {
        val gate = CompletableDeferred<Unit>()
        val leaser = FakeLeaser(gateArgs = "A", gate = gate)
        val budget = TrafficBudget(totalBytes = 100L * 1024 * 1024)
        val prober = FakeProber(portToArgs, budget, sampleFor = ::defaultScript)
        val flow = OptimizerFlow(
            leaser = leaser,
            prober = prober,
            budget = budget,
            settings = settings(budget.totalBytes),
            publish = {},
            configFactory = ::configFactory,
        )

        val candidates = candidates("A", "B", "C")

        runBlocking {
            val job = launch(Dispatchers.IO) { flow.run(candidates) }

            // wait until the flow is suspended inside the gated lease
            var waited = 0
            while (leaser.entered.get() < 1 && waited < 5_000) {
                Thread.sleep(10)
                waited += 10
            }
            assertTrue("gated lease was never entered", leaser.entered.get() >= 1)

            job.cancelAndJoin()

            assertEquals(0, leaser.active.get())
            assertEquals(leaser.started.get(), leaser.stopped.get())
            assertTrue(flow.partialResults().isNotEmpty())
        }
    }
}
