package com.byedpi.smart.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.byedpi.smart.BuildConfig
import com.byedpi.smart.R
import com.byedpi.smart.ui.AppViewModel
import com.byedpi.smart.utility.getPreferences
import com.byedpi.smart.utility.getSelectedApps

@Composable
fun MediaDiagnosticsScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val optimizer by viewModel.optimizer.collectAsState()
    val health by viewModel.health.collectAsState()
    val status by viewModel.status.collectAsState()
    val network by viewModel.net.collectAsState()
    val prefs = context.getPreferences()
    val apps = prefs.getSelectedApps()
    val routeType = prefs.getString("applist_type", "disable")
    val youtubeRouted = when (routeType) {
        "whitelist" -> "com.google.android.youtube" in apps
        "blacklist" -> "com.google.android.youtube" !in apps
        else -> true
    }
    val tested = optimizer.results.count { it.stageReached > 0 }
    val samples = health.takeLast(20)
    val errors = optimizer.results.flatMap { it.errors }.groupingBy { it }.eachCount()
    val report = buildString {
        appendLine("ByeDPI Smart ${BuildConfig.VERSION_NAME}")
        appendLine("Android API=${android.os.Build.VERSION.SDK_INT} state=${status.first} mode=${status.second}")
        appendLine("transport=${network?.type ?: "UNKNOWN"} youtubeIncludedBySettings=$youtubeRouted")
        appendLine("ipv6=${prefs.getBoolean("ipv6_enable", false)}")
        appendLine("probe=SOCKS_TCP_TLS_VIDEO_RANGE; TUN/QUIC playback requires a device test")
        appendLine("stage=${optimizer.progress.stage} progress=${optimizer.progress.current}/${optimizer.progress.total} tested=$tested")
        appendLine("result=${when {
            optimizer.failed -> "FAILED"
            optimizer.outcome?.cancelled == true -> "CANCELLED"
            optimizer.outcome?.applyFailed == true -> "ACTIVE_ENGINE_MEDIA_CHECK_FAILED"
            optimizer.outcome?.winnerScore != null -> "MEDIA_VERIFIED"
            optimizer.outcome?.budgetExhausted == true -> "BUDGET_EXHAUSTED"
            optimizer.outcome != null -> "NO_MEDIA_VERIFIED_CANDIDATE"
            else -> "UNKNOWN"
        }}")
        for ((kind, count) in errors) appendLine("optimizer_error=${kind.name} count=$count")
        for (sample in samples) {
            appendLine("media_ok=${sample.ok} http=${sample.httpStatus ?: "-"} bytes=${sample.bodyBytes} " +
                "ttfb_ms=${sample.ttfbMs ?: "-"} kbps=${sample.kbps ?: "-"} error=${sample.error ?: "-"}")
        }
    }.trimEnd()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.media_diagnostics_hint))
        Button(onClick = {
            val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.media_diagnostics_export)))
        }) {
            Text(stringResource(R.string.media_diagnostics_export))
        }
        Text(report)
    }
}
