package com.byedpi.smart.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.Process
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.byedpi.smart.adaptive.AutoTuneManager
import com.byedpi.smart.adaptive.NetworkMonitor
import com.byedpi.smart.adaptive.ProfileStore
import com.byedpi.smart.adaptive.StatsStore
import com.byedpi.smart.data.AppStatus
import com.byedpi.smart.data.Mode
import com.byedpi.smart.data.Sender
import com.byedpi.smart.data.START_ACTION
import com.byedpi.smart.data.STARTED_BROADCAST
import com.byedpi.smart.data.STARTING_BROADCAST
import com.byedpi.smart.data.STOP_ACTION
import com.byedpi.smart.data.STOPPED_BROADCAST
import com.byedpi.smart.data.FAILED_BROADCAST
import com.byedpi.smart.data.SENDER
import com.byedpi.smart.optimizer.CandidateResult
import com.byedpi.smart.optimizer.CandidateKind
import com.byedpi.smart.services.OptimizerService
import com.byedpi.smart.services.ServiceManager
import com.byedpi.smart.services.appStatus
import com.byedpi.smart.utility.getPreferences
import com.byedpi.smart.utility.mode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application.applicationContext

    /** Service status snapshot, updated via broadcasts. */
    private val statusState = MutableStateFlow(appStatus)
    val status: StateFlow<Pair<AppStatus, Mode>> = statusState.asStateFlow()

    val optimizer: StateFlow<OptimizerService.State> = OptimizerService.state
    val health: StateFlow<List<StatsStore.HealthEntry>> = StatsStore.health
    val journal: StateFlow<List<StatsStore.SwitchEntry>> = StatsStore.journal
    val profiles: StateFlow<Map<String, com.byedpi.smart.adaptive.NetworkProfile>> = ProfileStore.profiles
    val net: StateFlow<com.byedpi.smart.adaptive.NetInfo?> = NetworkMonitor.info

    /** UI-relevant preference snapshot; refresh() reloads it. */
    data class UiPrefs(
        val mode: Mode = Mode.VPN,
        val autoMode: Boolean = true,
        val lite: Boolean = false,
        val optimizeOnConnect: Boolean = true,
        val monitoring: Boolean = true,
        val minBattery: Boolean = true,
        val theme: String = "system",
        val language: String = "system",
        val cmdEnable: Boolean = true,
        val cmdArgs: String = "-o1 -a1 -r-5+se",
        val proxyIp: String = "127.0.0.1",
        val proxyPort: String = "1080",
        val dnsIp: String = "1.1.1.1",
        val ipv6: Boolean = false,
        val sni: String = "google.com",
        val applistType: String = "disable",
        val autostart: Boolean = false,
    )

    private val prefsState = MutableStateFlow(readPrefs())
    val prefs: StateFlow<UiPrefs> = prefsState.asStateFlow()

    private val themePrefState = MutableStateFlow(prefsState.value.theme)
    val themePref: StateFlow<String> = themePrefState.asStateFlow()

    init {
        AutoTuneManager.init(app)
        viewModelScope.launch {
            ProfileStore.ensureLoaded(app)
            OptimizerService.loadResults(app)
            StatsStore.clearHealth()
        }
        registerStatusReceiver()
    }

    fun refreshPrefs() {
        prefsState.value = readPrefs()
        themePrefState.value = prefsState.value.theme
    }

    private fun readPrefs(): UiPrefs {
        val prefs = app.getPreferences()
        return UiPrefs(
            mode = prefs.mode(),
            autoMode = prefs.getBoolean("auto_mode_enable", true),
            lite = prefs.getBoolean("auto_mode_lite", false),
            optimizeOnConnect = prefs.getBoolean("auto_optimize_on_connect", true),
            monitoring = prefs.getBoolean("auto_monitoring", true),
            minBattery = prefs.getBoolean("auto_min_battery", true),
            theme = prefs.getString("app_theme", "system") ?: "system",
            language = prefs.getString("language", "system") ?: "system",
            cmdEnable = prefs.getBoolean("byedpi_enable_cmd_settings", true),
            cmdArgs = prefs.getString("byedpi_cmd_args", "-o1 -a1 -r-5+se") ?: "",
            proxyIp = prefs.getString("byedpi_proxy_ip", "127.0.0.1") ?: "127.0.0.1",
            proxyPort = prefs.getString("byedpi_proxy_port", "1080") ?: "1080",
            dnsIp = prefs.getString("dns_ip", "1.1.1.1") ?: "1.1.1.1",
            ipv6 = prefs.getBoolean("ipv6_enable", false),
            sni = prefs.getString("test_settings_sni", "google.com") ?: "google.com",
            applistType = prefs.getString("applist_type", "disable") ?: "disable",
            autostart = prefs.getBoolean("autostart", false),
        )
    }

    private fun registerStatusReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                statusState.value = appStatus
                if (intent.action == STARTED_BROADCAST) {
                    val sender = Sender.entries.getOrNull(intent.getIntExtra(SENDER, 0))
                    if (sender == Sender.VPN) {
                        StatsStore.startSession(
                            TrafficStats.getUidRxBytes(Process.myUid()),
                            TrafficStats.getUidTxBytes(Process.myUid()),
                        )
                        viewModelScope.launch {
                            AutoTuneManager.onVpnStarted(app)
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(STARTED_BROADCAST)
            addAction(STARTING_BROADCAST)
            addAction(STOPPED_BROADCAST)
            addAction(FAILED_BROADCAST)
        }
        ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        statusReceiver = receiver
    }

    fun doConnect() {
        val mode = prefsState.value.mode
        viewModelScope.launch {
            ServiceManager.handleAction(app, START_ACTION, mode)
            statusState.value = appStatus
        }
    }

    fun doDisconnect() {
        val mode = statusState.value.second
        viewModelScope.launch {
            ServiceManager.handleAction(app, STOP_ACTION, mode)
            statusState.value = appStatus
        }
    }

    fun reoptimize() {
        AutoTuneManager.maybeOptimize(app, reason = "user", userInitiated = true)
    }

    fun cancelOptimization() {
        OptimizerService.stop()
    }

    fun setAutoMode(enabled: Boolean) {
        app.getPreferences().edit(commit = true) { putBoolean("auto_mode_enable", enabled) }
        refreshPrefs()
        if (enabled && statusState.value.first == AppStatus.Running) {
            viewModelScope.launch { AutoTuneManager.onVpnStarted(app) }
        }
    }

    /** Manual apply of a known-good configuration (from history). */
    fun applyArgs(args: String, score: Int?) {
        viewModelScope.launch {
            AutoTuneManager.applyConfiguration(app, args)
            NetworkMonitor.refresh(app)
            NetworkMonitor.current(app)?.let { info ->
                ProfileStore.recordSwitch(app, info, args, score, System.currentTimeMillis())
            }
            StatsStore.addSwitch(
                app,
                StatsStore.SwitchEntry(System.currentTimeMillis(), "manual", null, args, score),
            )
        }
    }

    /** Manual apply from the Results screen. */
    fun applyResult(result: CandidateResult) {
        if (result.candidate.kind != CandidateKind.STRATEGY) return
        applyArgs(result.candidate.args, result.score)
    }

    fun deleteProfile(key: String) {
        viewModelScope.launch { ProfileStore.delete(app, key) }
    }

    fun checkProfile(key: String) {
        if (statusState.value.first == AppStatus.Running) {
            viewModelScope.launch { AutoTuneManager.onVpnStarted(app) }
        }
    }

    // ----- settings mutations -----

    fun updatePrefs(mutate: android.content.SharedPreferences.Editor.() -> Unit) {
        app.getPreferences().edit(commit = true, mutate)
        refreshPrefs()
    }

    fun sessionTraffic(): Pair<Long, Long> {
        val start = StatsStore.sessionStart ?: return 0L to 0L
        return (TrafficStats.getUidRxBytes(Process.myUid()) - start.first) to
            (TrafficStats.getUidTxBytes(Process.myUid()) - start.second)
    }

    private var statusReceiver: BroadcastReceiver? = null

    override fun onCleared() {
        statusReceiver?.let { app.unregisterReceiver(it) }
        statusReceiver = null
        super.onCleared()
    }
}
