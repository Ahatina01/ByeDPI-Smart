package com.byedpi.smart.services

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.byedpi.smart.R
import com.byedpi.smart.adaptive.AutoTuneManager
import com.byedpi.smart.adaptive.NetType
import com.byedpi.smart.adaptive.NetworkMonitor
import com.byedpi.smart.adaptive.ProfileStore
import com.byedpi.smart.adaptive.StatsStore
import com.byedpi.smart.data.START_ACTION
import com.byedpi.smart.data.STOP_ACTION
import com.byedpi.smart.data.AppStatus
import com.byedpi.smart.measure.SocksTlsProber
import com.byedpi.smart.measure.TrafficBudget
import com.byedpi.smart.optimizer.CandidateGenerator
import com.byedpi.smart.optimizer.CandidateKind
import com.byedpi.smart.optimizer.CandidateResult
import com.byedpi.smart.optimizer.EnginePool
import com.byedpi.smart.optimizer.OptimizerFlow
import com.byedpi.smart.optimizer.OptimizerProgress
import com.byedpi.smart.optimizer.OptimizerSettings
import com.byedpi.smart.optimizer.OptimizerStage
import com.byedpi.smart.optimizer.PriorsStore
import com.byedpi.smart.optimizer.StrategyCatalog
import com.byedpi.smart.optimizer.TestMode
import com.byedpi.smart.ui.MainActivity
import com.byedpi.smart.utility.DomainListUtils
import com.byedpi.smart.utility.getPreferences
import com.byedpi.smart.utility.getStringNotNull
import com.byedpi.smart.utility.registerNotificationChannel
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Foreground service running the staged optimization (docs/ALGORITHM.md).
 * Pattern follows the upstream v1.8.x TestService: background execution,
 * single progress notification with a Stop action, crash-resilient state.
 */
class OptimizerService : Service() {

    data class OutcomeInfo(
        val winnerArgs: String? = null,
        val winnerDisplayName: String? = null,
        val winnerScore: Int? = null,
        val baselineDirectOk: Boolean = false,
        val cancelled: Boolean = false,
        val budgetExhausted: Boolean = false,
        val consumedBytes: Long = 0,
        val at: Long = 0,
        val applyFailed: Boolean = false,
        val appliedConfigDigest: String? = null,
        val stopReason: String? = null,
    )

    data class SavedResults(
        val results: List<CandidateResult> = emptyList(),
        val outcome: OutcomeInfo? = null,
        val progress: OptimizerProgress? = null,
    )

    data class State(
        val runId: Long = 0,
        val isRunning: Boolean = false,
        val isStopping: Boolean = false,
        val failed: Boolean = false,
        val progress: OptimizerProgress = OptimizerProgress(),
        val results: List<CandidateResult> = emptyList(),
        val outcome: OutcomeInfo? = null,
    )

    companion object {
        private const val TAG = "OptimizerService"
        private const val CHANNEL = "Optimizer"
        private const val RESULTS_FILE = "optimizer_media_results.json"
        private const val NOTIFICATION_ID = 4

        private val mutableState = MutableStateFlow(State())
        val state: StateFlow<State> = mutableState.asStateFlow()
        val isRunning: Boolean
            get() = state.value.isRunning

        private val gson = Gson()

        fun start(context: Context) {
            if (isRunning) return
            ServiceManager.refresh(context)
            val previous = state.value
            mutableState.value = previous.copy(
                runId = previous.runId + 1,
                isRunning = true,
                isStopping = false,
                failed = false,
                outcome = null,
                progress = OptimizerProgress(),
                results = emptyList(),
            )
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, OptimizerService::class.java).setAction(START_ACTION)
                )
            } catch (e: Exception) {
                mutableState.value = previous.copy(failed = true)
                Log.e(TAG, "Failed to start optimizer", e)
            }
        }

        fun stop() {
            if (!isRunning) return
            mutableState.update { it.copy(isStopping = true) }
        }

        suspend fun awaitStopped() {
            state.first { !it.isRunning }
        }

        fun loadResults(context: Context) {
            if (isRunning) return
            val app = context.applicationContext
            val saved: SavedResults = try {
                val file = File(app.filesDir, RESULTS_FILE)
                if (file.exists()) {
                    val type = object : TypeToken<SavedResults>() {}.type
                    gson.fromJson<SavedResults>(file.readText(), type) ?: SavedResults()
                } else {
                    SavedResults()
                }
            } catch (_: Exception) {
                SavedResults()
            }
            mutableState.value = state.value.copy(
                results = saved.results,
                outcome = saved.outcome,
                progress = saved.progress ?: if (saved.outcome != null && !saved.outcome.cancelled) {
                    OptimizerProgress(OptimizerStage.DONE, 1, 1, consumedBytes = saved.outcome.consumedBytes)
                } else OptimizerProgress(),
            )
        }

        private fun saveResults(context: Context, saved: SavedResults) {
            val app = context.applicationContext
            try {
                val file = File(app.filesDir, RESULTS_FILE)
                file.parentFile?.mkdirs()
                    file.writeText(gson.toJson(saved.copy(progress = state.value.progress)))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save optimizer results", e)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var testJob: Job? = null
    private var lastStartId = 0
    private var notifiedCurrent = -1
    private var notifiedTotal = -1

    override fun onCreate() {
        super.onCreate()
        registerNotificationChannel(this, CHANNEL, R.string.optimizer_channel_name)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        when (intent?.action) {
            START_ACTION -> {
                try {
                    startForeground()
                    if (!isRunning) {
                        @Suppress("DEPRECATION")
                        stopForeground(true)
                        stopSelfResult(startId)
                    } else if (testJob == null) {
                        startOptimization()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to show optimizer notification", e)
                    if (testJob == null) {
                        mutableState.value = state.value.copy(isRunning = false, isStopping = false, failed = true)
                        stopSelfResult(startId)
                    } else {
                        stop()
                    }
                }
            }
            STOP_ACTION -> {
                stop()
                if (testJob == null) stopSelfResult(startId)
            }
            else -> if (testJob == null) stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (testJob != null) stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildSettings(): OptimizerSettings {
        val prefs = getPreferences()
        val forceLite = prefs.getBoolean("auto_mode_lite", false)
        val cellular = NetworkMonitor.current(this)?.type == NetType.CELLULAR
        val mode = if (forceLite || cellular || connectivity.isActiveNetworkMetered) TestMode.LITE else TestMode.FULL
        val sni = prefs.getStringNotNull("test_settings_sni", "google.com")
        val concurrency = EnginePool.defaultWorkerCount()
        return if (mode == TestMode.LITE) {
            OptimizerSettings.lite(sni, concurrency)
        } else {
            OptimizerSettings.full(sni, concurrency)
        }
    }

    private val connectivity: ConnectivityManager
        get() = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager

    private fun activeNetwork(): Network? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) connectivity.activeNetwork else null

    private fun startOptimization() {
        val previous = state.value.copy(isRunning = false, isStopping = false)
        testJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val testingJob = coroutineContext.job
            var flow: OptimizerFlow? = null
            var prepared = false
            var failed = false
            val network = activeNetwork()

            val stopWatcher = launch {
                try {
                    state.first { it.isStopping }
                    testingJob.cancel(CancellationException("STOP_REQUESTED"))
                } catch (_: CancellationException) {
                    // service dying
                }
            }

            try {
                // All IO-heavy preparation happens off the main thread.
                val (settings, priors, candidates) = withContext(Dispatchers.IO) {
                    val settings = buildSettings()
                    DomainListUtils.syncLists(this@OptimizerService)
                    val priors = PriorsStore.from(this@OptimizerService)
                    val strategies = StrategyCatalog.load(this@OptimizerService, settings.sni)
                    val candidates = CandidateGenerator(priors).generate(strategies)
                    Triple(settings, priors, candidates)
                }
                prepared = true

                val pool = EnginePool(this@OptimizerService, settings.concurrency)
                val budget = TrafficBudget(settings.budgetBytes)
                val prober = SocksTlsProber(budget)

                val currentFlow = OptimizerFlow(
                    leaser = pool,
                    prober = prober,
                    budget = budget,
                    settings = settings,
                    publish = { progress ->
                        mutableState.update { current ->
                            val screened = if (progress.stage == OptimizerStage.SCREEN) progress.current
                            else current.progress.screened
                            current.copy(progress = progress.copy(screened = screened))
                        }
                        updateNotification()
                    },
                    configFactory = { args, slot ->
                        com.byedpi.smart.utility.testConfiguration(
                            this@OptimizerService, args, "127.0.0.1", pool.basePortFor(slot)
                        )
                    },
                )
                flow = currentFlow

                var networkCheck: Job? = null
                fun scheduleNetworkCheck() {
                    // The callback can initially describe a different default from the app's
                    // snapshot. Confirm the effective network before cancelling the run.
                    scope.launch {
                        if (!testingJob.isActive || networkCheck?.isActive == true) return@launch
                        networkCheck = launch {
                            delay(750)
                            if (activeNetwork() != network) {
                                testingJob.cancel(CancellationException("NETWORK_CHANGED"))
                            }
                        }
                    }
                }
                val callback = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && network != null) {
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(current: Network) {
                            scheduleNetworkCheck()
                        }

                        override fun onLost(current: Network) {
                            scheduleNetworkCheck()
                        }
                    }.also(connectivity::registerDefaultNetworkCallback)
                } else null
                val outcome = try {
                    currentFlow.run(candidates)
                } finally {
                    if (callback != null) connectivity.unregisterNetworkCallback(callback)
                    networkCheck?.cancel()
                }
                if (network != activeNetwork()) throw CancellationException("NETWORK_CHANGED")
                handleOutcome(outcome, priors, network)
            } catch (e: CancellationException) {
                val partial = flow?.partialResults() ?: emptyList()
                if (prepared) {
                    val outcome = OutcomeInfo(
                        cancelled = true,
                        consumedBytes = state.value.progress.consumedBytes,
                        at = System.currentTimeMillis(),
                        stopReason = when (e.message) {
                            "STOP_REQUESTED" -> "STOP_REQUESTED"
                            "NETWORK_CHANGED" -> "NETWORK_CHANGED"
                            else -> "SERVICE_OR_JOB_CANCELLED"
                        },
                    )
                    saveResults(this@OptimizerService, SavedResults(partial, outcome))
                    mutableState.value = state.value.copy(results = partial, outcome = outcome)
                }
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to run optimization", e)
                failed = true
            } finally {
                stopWatcher.cancel()
                withContext(NonCancellable) {
                    mutableState.value = state.value.copy(isStopping = true)
                    testJob = null
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                    stopSelfResult(lastStartId)
                    mutableState.value = if (prepared) state.value.copy(
                        isRunning = false,
                        isStopping = false,
                        failed = failed,
                    ) else previous.copy(failed = failed)
                }
            }
        }
        testJob?.start()
    }

    private suspend fun handleOutcome(
        outcome: com.byedpi.smart.optimizer.OptimizationOutcome,
        priors: PriorsStore,
        network: Network?,
    ) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()

        // Record priors for every tested candidate.
        for (result in outcome.results) {
            if (result.stageReached > 0) {
                priors.record(result.candidate.id, result.score, result.metrics.successRounds > 0)
            }
        }

        val winner = outcome.winner
        val outcomeInfo = OutcomeInfo(
            winnerArgs = winner?.candidate?.args,
            winnerDisplayName = winner?.candidate?.displayName,
            winnerScore = winner?.score,
            baselineDirectOk = outcome.baselineDirectOk,
            budgetExhausted = outcome.budgetExhausted,
            consumedBytes = outcome.consumedBytes,
            at = now,
        )

        saveResults(this@OptimizerService, SavedResults(outcome.results, outcomeInfo))
        mutableState.value = state.value.copy(results = outcome.results, outcome = outcomeInfo)

        val prefs = getPreferences()
        val autoMode = prefs.getBoolean("auto_mode_enable", true)

        if (autoMode && winner != null && winner.candidate.kind == CandidateKind.STRATEGY &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || network != null && network == activeNetwork())
        ) {
            val oldArgs = prefs.getString("byedpi_cmd_args", null)
            val oldCmdMode = prefs.getBoolean("byedpi_enable_cmd_settings", false)
            val (oldStatus, mode) = appStatus
            AutoTuneManager.applyConfiguration(this@OptimizerService, winner.candidate.args, restartIfRunning = false)

            if (oldStatus == AppStatus.Running) {
                val ready = ServiceManager.restartAndWait(this@OptimizerService, mode)
                var appliedDigest: String? = null
                val valid = try {
                    if (ready) {
                        val configuration = NativeEngine.configuration(this@OptimizerService)
                        val proxyOk = (1..3).all {
                            AutoTuneManager.quickValidate(configuration.host, configuration.port.toString(), attempts = 1)?.success == true
                        }
                        if (proxyOk) appliedDigest = configuration.diagnosticDigest()
                        proxyOk
                    } else false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Active engine media validation failed", e)
                    false
                }
                if (valid != true) {
                    if (prefs.getString("byedpi_cmd_args", null) == winner.candidate.args) {
                        prefs.edit(commit = true) {
                            putString("byedpi_cmd_args", oldArgs)
                            putBoolean("byedpi_enable_cmd_settings", oldCmdMode)
                        }
                        if (ready && appStatus.first == AppStatus.Running) {
                            ServiceManager.restartAndWait(this@OptimizerService, mode)
                        }
                    }
                    val reverted = outcomeInfo.copy(applyFailed = true)
                    saveResults(this@OptimizerService, SavedResults(outcome.results, reverted))
                    mutableState.update { it.copy(outcome = reverted) }
                    return@withContext
                }
                val applied = outcomeInfo.copy(appliedConfigDigest = appliedDigest)
                saveResults(this@OptimizerService, SavedResults(outcome.results, applied))
                mutableState.update { it.copy(outcome = applied) }
            }

            NetworkMonitor.refresh(this@OptimizerService)
            val info = NetworkMonitor.current(this@OptimizerService)
            if (info != null) {
                ProfileStore.recordOptimization(
                    this@OptimizerService,
                    info,
                    winner.candidate.args,
                    winner.score ?: 0,
                    winner.metrics.successRate,
                    now,
                )
            }
            StatsStore.addSwitch(
                this@OptimizerService,
                StatsStore.SwitchEntry(now, "optimization", oldArgs, winner.candidate.args, winner.score),
            )
            AutoTuneManager.onOptimizationSuccess(this@OptimizerService)
        }
    }

    private fun updateNotification() {
        val value = state.value
        val current = value.progress.current
        val total = value.progress.total
        if (notifiedCurrent == current && notifiedTotal == total) return
        notifiedCurrent = current
        notifiedTotal = total
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification())
    }

    private fun notification(): Notification {
        val value = state.value
        val stageText = when (value.progress.stage) {
            com.byedpi.smart.optimizer.OptimizerStage.BASELINE -> getString(R.string.optimizing_stage_baseline)
            com.byedpi.smart.optimizer.OptimizerStage.SCREEN -> getString(R.string.optimizing_stage_screen)
            com.byedpi.smart.optimizer.OptimizerStage.METRICS -> getString(R.string.optimizing_stage_metrics)
            com.byedpi.smart.optimizer.OptimizerStage.VERIFY -> getString(R.string.optimizing_stage_verify)
            com.byedpi.smart.optimizer.OptimizerStage.DONE -> getString(R.string.optimizer_finished)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.title_optimizer))
            .setContentText(
                getString(R.string.optimizer_progress, value.progress.current, value.progress.total)
            )
            .setSubText(stageText)
            .setProgress(value.progress.total, value.progress.current, value.progress.total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
                )
            )
            .addAction(0, getString(R.string.optimizer_stop),
                PendingIntent.getService(
                    this, 0,
                    Intent(this, OptimizerService::class.java).setAction(STOP_ACTION),
                    PendingIntent.FLAG_IMMUTABLE,
                )
            )
            .build()
    }

    private fun startForeground() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification())
        }
        notifiedCurrent = state.value.progress.current
        notifiedTotal = state.value.progress.total
    }
}
