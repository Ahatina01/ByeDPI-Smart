package com.byedpi.smart.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.byedpi.smart.R
import com.byedpi.smart.optimizer.CandidateKind
import com.byedpi.smart.ui.AppViewModel

@Composable
fun ResultsScreen(viewModel: AppViewModel) {
    val optimizer by viewModel.optimizer.collectAsState()

    val results = optimizer.results

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.nav_results),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(16.dp),
            )
        }

        if (results.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.results_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            items(results, key = { it.candidate.id }) { result ->
                Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (result.candidate.kind == CandidateKind.DIRECT) {
                                    stringResource(R.string.results_direct)
                                } else {
                                    result.candidate.displayName
                                },
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (result.score != null) {
                                AssistChip(
                                    onClick = {},
                                    label = {
                                        Text(
                                            stringResource(R.string.results_score) + " " +
                                                result.score
                                        )
                                    },
                                )
                            }
                        }

                        if (result.score != null) {
                            LinearProgressIndicator(
                                progress = { result.score / 100f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.results_success_rate,
                                ) + " " + result.samples.filter { it.isMedia }.let { media ->
                                    if (media.isEmpty()) "—" else "${media.count { it.success }}/${media.size}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(
                                text = stringResource(R.string.results_ping) + " " +
                                    (result.metrics.medianConnectMs?.toString() ?: "—") + " " +
                                    stringResource(R.string.results_ttfb) + " " +
                                    (result.metrics.medianTtfbMs?.toString() ?: "—"),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = stringResource(R.string.results_speed) + " " +
                                (result.metrics.medianKbps?.let { "%.1f".format(it / 1000f) + " Mbps" } ?: "—"),
                            style = MaterialTheme.typography.bodySmall,
                        )

                        if (result.engineFailed) {
                            Text(
                                text = stringResource(R.string.results_engine_fail),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (result.errors.isNotEmpty()) {
                            Text(result.errors.joinToString { it.name }, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error)
                        }

                        if (result.candidate.kind != CandidateKind.DIRECT && result.stageReached == 3 && result.score != null &&
                            result.samples.count { it.isMedia && it.success } >= 2
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                OutlinedButton(onClick = { viewModel.applyResult(result) }) {
                                    Text(stringResource(R.string.results_apply))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
