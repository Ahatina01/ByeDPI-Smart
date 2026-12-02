package com.byedpi.smart.ui.screens

import android.content.Intent
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.Build
import android.os.SystemClock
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
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.byedpi.smart.BuildConfig
import com.byedpi.smart.R
import com.byedpi.smart.ui.AppViewModel
import com.byedpi.smart.data.AppStatus
import com.byedpi.smart.data.Mode
import com.byedpi.smart.measure.mediaHealth
import com.byedpi.smart.utility.getPreferences
import com.byedpi.smart.utility.getSelectedApps
import kotlinx.coroutines.delay

private data class TunSnapshot(
    val visible: Boolean = false,
    val dnsCount: Int? = null,
    val privateDns: Boolean? = null,
    val rxBytes: Long? = null,
    val txBytes: Long? = null,
)

private fun readTun(context: Context): TunSnapshot {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    @Suppress("DEPRECATION")
    val vpn = manager.allNetworks.singleOrNull { network ->
        manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    } ?: return TunSnapshot()
    val links = manager.getLinkProperties(vpn) ?: return TunSnapshot(visible = true)
    val name = links.interfaceName
    val rx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && name != null) TrafficStats.getRxBytes(name) else -1
    val tx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && name != null) TrafficStats.getTxBytes(name) else -1
    return TunSnapshot(
        visible = true, dnsCount = links.dnsServers.size,
        privateDns = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) links.isPrivateDnsActive else null,
        rxBytes = rx.takeIf { it >= 0 }, txBytes = tx.takeIf { it >= 0 },
    )
}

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
    val tested = if (optimizer.isRunning) optimizer.progress.screened
    else optimizer.results.count { it.stageReached > 0 }
    val runningVpn = status.first == AppStatus.Running && status.second == Mode.VPN
    val samples = if (runningVpn) health.takeLast(20) else emptyList()
    val observation by produceState(SystemClock.elapsedRealtime() to TunSnapshot(), runningVpn) {
        while (true) {
            val tun = if (runningVpn) runCatching { readTun(context) }.getOrDefault(TunSnapshot()) else TunSnapshot()
            value = SystemClock.elapsedRealtime() to tun
            delay(3_000)
        }
    }
    val (now, tun) = observation
    val latest = samples.lastOrNull()
    val healthState = mediaHealth(samples.map { it.ok }, latest?.let { now - it.sampledAtElapsed }, runningVpn)
    val errors = optimizer.results.flatMap { it.samples }.filter { it.errorKind != null }
        .groupingBy { "${it.errorKind?.name}/${it.failurePhase?.name ?: "UNRECORDED"}/hop_${it.redirectHops}" }.eachCount()
    val expectedDigest = optimizer.outcome?.appliedConfigDigest
    val actualDigest = latest?.configDigest
    val report = buildString {
        appendLine("ByeDPI Smart ${BuildConfig.VERSION_NAME}")
        appendLine("Android API=${android.os.Build.VERSION.SDK_INT} state=${status.first} mode=${status.second}")
        appendLine("transport=${network?.type ?: "UNKNOWN"} youtubeIncludedBySettings=$youtubeRouted")
        appendLine("ipv6=${prefs.getBoolean("ipv6_enable", false)}")
        appendLine("tun_visible=${tun.visible} tun_rx_bytes=${tun.rxBytes ?: "-"} tun_tx_bytes=${tun.txBytes ?: "-"}")
        appendLine("tun_dns_servers=${tun.dnsCount ?: "-"} private_dns_configured=${tun.privateDns ?: "-"}")
        appendLine("active_socks_media=$healthState youtube_playback=UNMEASURED quic=UNMEASURED")
        appendLine("active_config_matches_applied_winner=${if (expectedDigest != null && actualDigest != null) expectedDigest == actualDigest else "UNKNOWN"}")
        appendLine("stage=${optimizer.progress.stage} progress=${optimizer.progress.current}/${optimizer.progress.total} tested=$tested")
        optimizer.outcome?.stopReason?.let { appendLine("optimizer_stop_reason=$it") }
        appendLine("optimizer_result=${when {
            optimizer.failed -> "FAILED"
            optimizer.outcome?.cancelled == true -> "CANCELLED"
            optimizer.outcome?.applyFailed == true -> "ACTIVE_ENGINE_MEDIA_CHECK_FAILED"
            optimizer.outcome?.winnerScore != null -> "WORKER_RANGE_VERIFIED"
            optimizer.outcome?.budgetExhausted == true -> "BUDGET_EXHAUSTED"
            optimizer.outcome != null -> "NO_MEDIA_VERIFIED_CANDIDATE"
            else -> "UNKNOWN"
        }}")
        for ((kind, count) in errors) appendLine("optimizer_probe_error=$kind count=$count")
        for (sample in samples) {
            appendLine("media_ok=${sample.ok} http=${sample.httpStatus ?: "-"} bytes=${sample.bodyBytes} " +
                "ttfb_ms=${sample.ttfbMs ?: "-"} kbps=${sample.kbps ?: "-"} error=${sample.error ?: "-"} " +
                "phase=${sample.phase ?: "-"} hops=${sample.hops} age_s=${((now - sample.sampledAtElapsed).coerceAtLeast(0)) / 1000}")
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
