package com.byedpi.smart.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.byedpi.smart.R
import com.byedpi.smart.data.AppStatus
import com.byedpi.smart.measure.MediaHealth
import com.byedpi.smart.measure.mediaHealth
import kotlinx.coroutines.delay
import com.byedpi.smart.optimizer.OptimizerStage
import com.byedpi.smart.ui.AppViewModel
import com.byedpi.smart.ui.MetricCard

@Composable
fun HomeScreen(
    viewModel: AppViewModel,
    onConnectRequested: () -> Unit,
    onDiagnostics: () -> Unit,
) {
    val status by viewModel.status.collectAsState()
    val optimizer by viewModel.optimizer.collectAsState()
    val health by viewModel.health.collectAsState()
    val prefs by viewModel.prefs.collectAsState()
    val net by viewModel.net.collectAsState()

    val running = status.first == AppStatus.Running
    val starting = status.first == AppStatus.Starting
    val optimizing = optimizer.isRunning

    val now by produceState(android.os.SystemClock.elapsedRealtime(), running) {
        while (running) {
            value = android.os.SystemClock.elapsedRealtime()
            delay(5_000)
        }
    }
    val recent = if (running) health.takeLast(20).filter { now - it.sampledAtElapsed in 0..180_000 } else emptyList()
    val okSamples = recent.filter { it.ok }
    val latency = okSamples.mapNotNull { it.ttfbMs }.sorted().let {
        if (it.isEmpty()) null else it[it.size / 2]
    }
    val stability = if (recent.size < 5) null else recent.count { it.ok } * 100 / recent.size
    val speed = recent.lastOrNull()?.kbps
    val media = mediaHealth(recent.map { it.ok }, recent.lastOrNull()?.let { now - it.sampledAtElapsed }, running)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Big connect button
        Button(
            onClick = { if (running || starting) viewModel.doDisconnect() else onConnectRequested() },
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp),
            enabled = !optimizing,
        ) {
            Text(
                text = when {
                    optimizing -> stringResource(R.string.status_optimizing)
                    running -> stringResource(R.string.status_connected)
                    starting -> stringResource(R.string.status_connecting)
                    else -> stringResource(R.string.status_disconnected)
                },
                style = MaterialTheme.typography.headlineSmall,
            )
        }

        // Auto / Manual switch
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = prefs.autoMode,
                onClick = { viewModel.setAutoMode(true) },
                label = { Text(stringResource(R.string.mode_auto)) },
            )
            FilterChip(
                selected = !prefs.autoMode,
                onClick = { viewModel.setAutoMode(false) },
                label = { Text(stringResource(R.string.mode_manual)) },
            )
        }

        // Metrics
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricCard(
                title = stringResource(R.string.metric_latency),
                value = latency?.let { stringResource(R.string.metric_ms, it.toInt()) }
                    ?: stringResource(R.string.metric_unavailable),
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = stringResource(R.string.metric_speed),
                value = speed?.let { stringResource(R.string.metric_mbps, it / 1000f) }
                    ?: stringResource(R.string.metric_unavailable),
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MetricCard(
                title = stringResource(R.string.metric_stability),
                value = stability?.let { stringResource(R.string.metric_percent, it) }
                    ?: stringResource(R.string.metric_unavailable),
                modifier = Modifier.weight(1f),
            )
            MetricCard(
                title = stringResource(R.string.metric_youtube),
                value = when (media) {
                    MediaHealth.REPEATED_RANGE_OK -> stringResource(R.string.youtube_ok)
                    MediaHealth.DEGRADED -> stringResource(R.string.youtube_fail)
                    MediaHealth.WAITING, MediaHealth.STALE -> stringResource(R.string.youtube_unknown)
                },
                modifier = Modifier.weight(1f),
            )
        }

        // Optimization progress
        if (optimizing) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val stageText = when (optimizer.progress.stage) {
                        OptimizerStage.BASELINE -> stringResource(R.string.optimizing_stage_baseline)
                        OptimizerStage.SCREEN -> stringResource(R.string.optimizing_stage_screen)
                        OptimizerStage.METRICS -> stringResource(R.string.optimizing_stage_metrics)
                        OptimizerStage.VERIFY -> stringResource(R.string.optimizing_stage_verify)
                        OptimizerStage.DONE -> stringResource(R.string.optimizer_finished)
                    }
                    Text(stageText, style = MaterialTheme.typography.titleSmall)
                    if (optimizer.progress.total > 0) {
                        Text(
                            stringResource(
                                R.string.optimizer_progress,
                                optimizer.progress.current,
                                optimizer.progress.total,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LinearProgressIndicator(
                            progress = { optimizer.progress.current.toFloat() / optimizer.progress.total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (optimizer.progress.currentCandidate.isNotBlank()) {
                        Text(
                            optimizer.progress.currentCandidate,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(onClick = { viewModel.cancelOptimization() }) {
                            Text(stringResource(R.string.optimizer_stop))
                        }
                    }
                }
            }
        } else {
            OutlinedButton(
                onClick = { viewModel.reoptimize() },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.btn_reoptimize))
            }
        }

        OutlinedButton(onClick = onDiagnostics) {
            Text(stringResource(R.string.settings_category_diagnostics))
        }

        // Outcome notes
        optimizer.outcome?.let { outcome ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when {
                        outcome.cancelled -> Text(stringResource(R.string.optimizer_cancelled))
                        outcome.applyFailed -> Text(stringResource(R.string.media_apply_failed))
                        outcome.winnerDisplayName != null -> Text(
                            stringResource(R.string.optimizer_applied, outcome.winnerDisplayName ?: ""),
                        )
                        else -> Text(stringResource(R.string.optimizer_no_candidate))
                    }
                    if (outcome.baselineDirectOk && outcome.winnerDisplayName == null && !outcome.cancelled) {
                        Text(stringResource(R.string.baseline_direct_ok))
                    }
                    if (outcome.budgetExhausted) {
                        Text(
                            stringResource(R.string.optimizer_budget_exhausted),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        net?.let { info ->
            Text(
                text = com.byedpi.smart.adaptive.NetworkMonitor.labelFor(info),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(Modifier.height(8.dp))
    }
}
