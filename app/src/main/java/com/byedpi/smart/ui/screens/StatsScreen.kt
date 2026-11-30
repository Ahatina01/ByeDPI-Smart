package com.byedpi.smart.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.byedpi.smart.R
import com.byedpi.smart.ui.AppViewModel
import com.byedpi.smart.ui.KeyValueRow
import com.byedpi.smart.ui.SectionHeader
import com.byedpi.smart.ui.Sparkline
import java.text.DateFormat
import java.util.Date

@Composable
fun StatsScreen(viewModel: AppViewModel) {
    val health by viewModel.health.collectAsState()
    val journal by viewModel.journal.collectAsState()

    val latencyPoints = health.mapNotNull { entry ->
        entry.ttfbMs?.takeIf { entry.ok }?.toFloat()
    }.takeLast(60)
    val successPoints = health.indices.toList().takeLast(60).map { index ->
        val from = (index - 19).coerceAtLeast(0)
        val window = health.subList(from, index + 1)
        window.count { it.ok } * 100f / window.size
    }

    val sessionTraffic = viewModel.sessionTraffic()
    val trafficText = stringResource(
        R.string.traffic_bytes,
        formatBytes(sessionTraffic.first),
        formatBytes(sessionTraffic.second),
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SectionHeader(stringResource(R.string.nav_stats))
        }

        if (health.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.stats_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            item {
                Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.stats_latency), style = MaterialTheme.typography.titleSmall)
                        Sparkline(
                            points = latencyPoints,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(96.dp),
                        )
                        Text(stringResource(R.string.stats_success), style = MaterialTheme.typography.titleSmall)
                        Sparkline(
                            points = successPoints,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(96.dp),
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(stringResource(R.string.stats_traffic_session))
        }
        item {
            Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                Column {
                    KeyValueRow(stringResource(R.string.stats_traffic_session), trafficText)
                    val started = com.byedpi.smart.adaptive.StatsStore.sessionStartedAt
                    if (started > 0) {
                        val uptime = (System.currentTimeMillis() - started) / 1000
                        val h = uptime / 3600
                        val m = (uptime % 3600) / 60
                        val s = uptime % 60
                        KeyValueRow(
                            stringResource(R.string.stats_uptime),
                            "%d:%02d:%02d".format(h, m, s),
                        )
                    }
                }
            }
        }

        item {
            SectionHeader(stringResource(R.string.stats_switches))
        }
        if (journal.isEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.stats_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            items(journal) { entry ->
                Card(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                DateFormat.getDateTimeInstance().format(Date(entry.at)),
                                style = MaterialTheme.typography.labelSmall,
                            )
                            Text(entry.reason, style = MaterialTheme.typography.labelSmall)
                        }
                        Text(
                            text = (entry.toArgs ?: "?").let { if (it.length > 64) it.take(64) + "…" else it },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
