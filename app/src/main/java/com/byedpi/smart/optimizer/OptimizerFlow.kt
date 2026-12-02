package com.byedpi.smart.optimizer

import com.byedpi.smart.data.Configuration
import com.byedpi.smart.measure.ProbeErrorKind
import com.byedpi.smart.measure.ProbeRunner
import com.byedpi.smart.measure.ProbeSample
import com.byedpi.smart.measure.ProbeTarget
import com.byedpi.smart.measure.TrafficBudget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.Collections

/** What a completed (or cancelled) optimization run produced. */
data class OptimizationOutcome(
    val winner: CandidateResult?,
    val baselineDirectOk: Boolean,
    val results: List<CandidateResult>,
    val consumedBytes: Long,
    val budgetExhausted: Boolean,
    val cancelled: Boolean,
)

enum class OptimizerStage { BASELINE, SCREEN, METRICS, VERIFY, DONE }

data class OptimizerProgress(
    val stage: OptimizerStage = OptimizerStage.BASELINE,
    val current: Int = 0,
    val total: Int = 0,
    val currentCandidate: String = "",
    val consumedBytes: Long = 0,
    val screened: Int = 0,
)

/**
 * The staged optimization pipeline (docs/ALGORITHM.md):
 *
 *  Stage 0  baseline: direct probes without any bypass
 *  Stage 1  screen:   every strategy candidate gets one short media probe
 *           (parallel over the engine leaser)
 *  Stage 2  metrics:  top-K by TTFB get several rounds of reach + throughput
 *  Stage 3  verify:   top-N by score get extra rounds to exclude flukes
 *
 * Fully cancellable and budget-limited. A cancelled run still reports the
 * partial results measured so far via [partialResults].
 *
 * All collaborators are injected ([EngineLeaser], [ProbeRunner],
 * [configFactory]) which keeps the pipeline integration-testable on the JVM.
 */
class OptimizerFlow(
    private val leaser: EngineLeaser,
    private val prober: ProbeRunner,
    private val budget: TrafficBudget,
    private val settings: OptimizerSettings,
    private val publish: (OptimizerProgress) -> Unit,
    private val configFactory: (args: String, slot: Int) -> Configuration,
) {

    private val samples = ConcurrentHashMap<String, MutableList<ProbeSample>>()
    private val stages = ConcurrentHashMap<String, Int>()
    private val engineFailures = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val verificationFailures = mutableSetOf<String>()
    private val progressCounter = AtomicInteger(0)
    private val publishMutex = Mutex()
    private var budgetExhausted = false
    private var runCandidates: List<Candidate>? = null

    suspend fun run(candidates: List<Candidate>): OptimizationOutcome = withContext(Dispatchers.IO) {
        runCandidates = candidates
        val strategies = candidates.filter { it.kind == CandidateKind.STRATEGY }

        // ---- Stage 0: baseline direct access -----------------------------
        publish(OptimizerProgress(OptimizerStage.BASELINE, total = 2))
        val direct = candidates.firstOrNull { it.kind == CandidateKind.DIRECT }
        val baselineOk = direct?.let { runBaseline(it) } ?: false

        // ---- Stage 1: screening ------------------------------------------
        publish(OptimizerProgress(OptimizerStage.SCREEN, total = strategies.size))
        val screenPass = runScreen(strategies)

        // ---- Stage 2: metrics ---------------------------------------------
        publish(OptimizerProgress(OptimizerStage.METRICS, total = screenPass.size))
        val scored = runMetrics(screenPass)

        // ---- Stage 3: re-verify -------------------------------------------
        val verifyList = scored.take(settings.topVerify)
        publish(OptimizerProgress(OptimizerStage.VERIFY, total = verifyList.size))
        val verified = runVerify(verifyList)

        publish(OptimizerProgress(OptimizerStage.DONE, current = 1, total = 1, consumedBytes = budget.consumedBytes))

        val winner = verified
            .filter { it.score != null }
            .reduceOrNull { best, next -> if (ScoreModel.better(next, best)) next else best }

        return@withContext OptimizationOutcome(
            winner = winner,
            baselineDirectOk = baselineOk,
            results = buildResults(candidates),
            consumedBytes = budget.consumedBytes,
            budgetExhausted = budgetExhausted,
            cancelled = false,
        )
    }

    private suspend fun runBaseline(direct: Candidate): Boolean {
        var success = 0
        repeat(2) {
            val target = ProbeTarget.throughput(16 * 1024)
            val sample = mediaResult(prober.probe(target, proxy = null, timeoutMs = settings.screenTimeoutMs * 2), target)
            addSample(direct, sample, stageReached = 0)
            if (sample.success) success++
            publish(OptimizerProgress(OptimizerStage.BASELINE, current = it + 1, total = 2, consumedBytes = budget.consumedBytes))
        }
        return success > 0
    }

    private suspend fun runScreen(strategies: List<Candidate>): List<Pair<Candidate, ProbeSample>> =
        coroutineScope {
            if (strategies.isEmpty()) return@coroutineScope emptyList()
            val channel = Channel<Candidate>(Channel.UNLIMITED)
            strategies.forEach(channel::trySend)
            channel.close()

            val workers = minOf(settings.concurrency, strategies.size).coerceAtLeast(1)
            val pass = ConcurrentHashMap<String, ProbeSample>()

            (1..workers).map {
                async(Dispatchers.IO) {
                    for (candidate in channel) {
                        if (budget.exhausted) {
                            budgetExhausted = true
                            break
                        }
                        val target = ProbeTarget.throughput(16 * 1024)
                        val sample = mediaResult(probeThroughEngine(candidate) { endpoint ->
                            prober.probe(target, endpoint, settings.screenTimeoutMs * 2)
                        }, target).copy(isMedia = false)
                        if (sample.errorKind == ProbeErrorKind.BUDGET_EXCEEDED) {
                            budgetExhausted = true
                            break
                        }
                        addSample(candidate, sample, stageReached = 1)
                        if (sample.success) pass[candidate.id] = sample
                        publishScreenProgress(strategies.size)
                    }
                }
            }.awaitAll()

            pass.entries
                .map { (id, sample) -> strategies.first { it.id == id } to sample }
                .sortedWith(compareByDescending<Pair<Candidate, ProbeSample>> { it.second.kbps ?: 0 }
                    .thenBy { it.second.ttfbMs ?: Long.MAX_VALUE }
                    .thenBy { it.first.id })
                .take(settings.topMetrics)
        }

    private suspend fun runMetrics(screenPass: List<Pair<Candidate, ProbeSample>>): List<CandidateResult> {
        val scored = mutableListOf<CandidateResult>()
        for ((index, candidate) in screenPass.map { it.first }.withIndex()) {
            if (budget.exhausted) {
                budgetExhausted = true
                break
            }
            if (!(0 until settings.metricsRounds).all { probeRound(candidate) }) break
            stages[candidate.id] = 2
            val metrics = MetricsAggregator.aggregate(samplesOf(candidate))
            val score = mediaScore(samplesOf(candidate), metrics)
            if (score != null) {
                scored.add(
                    CandidateResult(
                        candidate = candidate,
                        metrics = metrics,
                        score = score,
                        stageReached = 2,
                        samples = samplesOf(candidate),
                    )
                )
            }
            publish(
                OptimizerProgress(
                    OptimizerStage.METRICS,
                    current = index + 1,
                    total = screenPass.size,
                    currentCandidate = candidate.displayName,
                    consumedBytes = budget.consumedBytes,
                )
            )
        }
        return scored.sortedByDescending { it.score ?: -1 }
    }

    private suspend fun runVerify(top: List<CandidateResult>): List<CandidateResult> {
        val verified = mutableListOf<CandidateResult>()
        for ((index, result) in top.withIndex()) {
            val candidate = result.candidate
            val sampleCountBeforeVerification = samplesOf(candidate).size
            repeat(settings.verifyRounds) {
                if (!probeRound(candidate)) return verified
            }
            if (settings.verifyRounds == 0) break
            val samples = samplesOf(candidate)
            val verificationMetrics = MetricsAggregator.aggregate(samples.drop(sampleCountBeforeVerification))
            val metrics = MetricsAggregator.aggregate(samples)
            stages[candidate.id] = 3
            val verification = samples.drop(sampleCountBeforeVerification)
            val media = verification.filter { it.isMedia }
            if (media.size >= 2 && media.all { it.success } && ScoreModel.passesGates(verificationMetrics)) {
                verified.add(result.copy(
                    metrics = metrics,
                    score = mediaScore(samples, metrics),
                    stageReached = 3,
                    samples = samples,
                ))
            } else {
                verificationFailures.add(candidate.id)
            }
            publish(
                OptimizerProgress(
                    OptimizerStage.VERIFY,
                    current = index + 1,
                    total = top.size,
                    currentCandidate = result.candidate.displayName,
                    consumedBytes = budget.consumedBytes,
                )
            )
        }
        return verified
    }

    /** One metrics round: reach probe + throughput probe. */
    private suspend fun probeRound(candidate: Candidate): Boolean {
        if (budget.exhausted) {
            budgetExhausted = true
            return false
        }
        val reach = probeThroughEngine(candidate) { endpoint ->
            prober.probe(settings.reachTarget, endpoint, settings.screenTimeoutMs)
        }
        if (reach.errorKind == ProbeErrorKind.BUDGET_EXCEEDED || budget.exhausted) {
            budgetExhausted = true
            return false
        }
        addSample(candidate, reach, stageReached = 2)

        val throughput = ProbeTarget.throughput(settings.bodySampleBytes)
        val download = probeThroughEngine(candidate) { endpoint ->
            prober.probe(throughput, endpoint, settings.screenTimeoutMs * 2)
        }
        if (download.errorKind == ProbeErrorKind.BUDGET_EXCEEDED) {
            budgetExhausted = true
            return false
        }
        addSample(candidate, mediaResult(download, throughput), stageReached = 2)
        return true
    }

    private fun mediaResult(download: ProbeSample, target: ProbeTarget): ProbeSample {
        val mediaOk = download.success && download.bodyBytes >= target.maxBodyBytes && (download.kbps ?: 0) > 0
        return download.copy(
            success = mediaOk,
            errorKind = if (mediaOk) null else download.errorKind ?: ProbeErrorKind.MEDIA_INCOMPLETE,
            isMedia = true,
        )
    }

    private suspend fun probeThroughEngine(
        candidate: Candidate,
        probe: suspend (java.net.InetSocketAddress) -> ProbeSample,
    ): ProbeSample {
        return try {
            leaser.withEngine(
                configFactory = { slot -> configFactory(candidate.args, slot) },
                block = { endpoint -> probe(endpoint) },
            )
        } catch (e: EngineLeaseException) {
            engineFailures.add(candidate.id)
            ProbeSample(success = false, errorKind = ProbeErrorKind.ENGINE_FAILURE)
        }
    }

    private fun samplesOf(candidate: Candidate): List<ProbeSample> =
        samples[candidate.id]?.toList() ?: emptyList()

    private fun mediaScore(samples: List<ProbeSample>, metrics: CandidateMetrics): Int? {
        val media = samples.filter { it.isMedia }
        val successful = media.count { it.success }
        if (successful < 2 || successful * 3 < media.size * 2) return null
        return ScoreModel.score(metrics)
    }

    private fun addSample(candidate: Candidate, sample: ProbeSample, stageReached: Int) {
        samples.getOrPut(candidate.id) { mutableListOf() }.add(sample)
        stages[candidate.id] = maxOf(stages[candidate.id] ?: 0, stageReached)
    }

    private suspend fun publishScreenProgress(total: Int) {
        publishMutex.withLock {
            val current = progressCounter.incrementAndGet()
            publish(
                OptimizerProgress(
                    OptimizerStage.SCREEN,
                    current = current,
                    total = total,
                    consumedBytes = budget.consumedBytes,
                )
            )
        }
    }

    /** Results measured so far; used when the run is cancelled mid-way. */
    fun partialResults(): List<CandidateResult> =
        runCandidates?.let { buildResults(it) } ?: emptyList()

    private fun buildResults(candidates: List<Candidate>): List<CandidateResult> =
        candidates.map { candidate ->
            val list = samplesOf(candidate)
            val metrics = MetricsAggregator.aggregate(list)
            val stage = stages[candidate.id] ?: 0
            val score = if (stage >= 2 && candidate.id !in verificationFailures) mediaScore(list, metrics) else null
            CandidateResult(
                candidate = candidate,
                metrics = metrics,
                score = score,
                excluded = score == null && stage > 0,
                stageReached = stage,
                engineFailed = candidate.id in engineFailures,
                errors = list.mapNotNull { it.errorKind }.distinct(),
                samples = list,
            )
        }.sortedByDescending { it.score ?: -1 }

    companion object {
        const val WORKER_BASE_PORT = 2080
    }
}
