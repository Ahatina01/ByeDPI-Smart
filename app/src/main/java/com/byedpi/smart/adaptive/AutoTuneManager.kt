package com.byedpi.smart.adaptive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.byedpi.smart.data.AppStatus
import com.byedpi.smart.measure.ProbeSample
import com.byedpi.smart.measure.ProbeTarget
import com.byedpi.smart.measure.SocksTlsProber
import com.byedpi.smart.services.OptimizerService
import com.byedpi.smart.services.ServiceManager
import com.byedpi.smart.services.appStatus
import com.byedpi.smart.utility.getPreferences
import com.byedpi.smart.utility.getProxyIpAndPort
import com.byedpi.smart.utility.HistoryUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Main-process orchestrator of the automatic mode:
 *  - on VPN start: apply the saved profile, validate it quickly, fall back
 *    to history entries when it stopped working, re-optimize as last resort;
 *  - on degradation (TuneReceiver): the same fallback chain;
 *  - cooldown with exponential backoff guards against too frequent
 *    automatic optimization; battery guard skips it on low charge.
 */
object AutoTuneManager {

    private const val TAG = "AutoTuneManager"
    private const val PREF_LAST_OPTIMIZE = "auto_last_optimize_at"
    private const val PREF_BACKOFF_INDEX = "auto_optimize_backoff_index"
    private val backoffMinutes = longArrayOf(10, 30, 60)

    private var initialized = false
    private lateinit var appContext: Context
    private var sampleReceiver: BroadcastReceiver? = null

    private val prober = SocksTlsProber()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        appContext = context.applicationContext
        NetworkMonitor.start(appContext)
        StatsStore.loadJournal(appContext)
        registerSampleReceiver()
    }

    fun autoEnabled(prefs: android.content.SharedPreferences): Boolean =
        prefs.getBoolean("auto_mode_enable", true)

    private fun registerSampleReceiver() {
        if (sampleReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != TuneActions.HEALTH_SAMPLE_ACTION) return
                val ok = intent.getBooleanExtra(TuneActions.EXTRA_OK, false)
                val ttfb = intent.getIntExtra(TuneActions.EXTRA_TTFB, -1)
                val kbps = intent.getLongExtra(TuneActions.EXTRA_KBPS, -1)
                StatsStore.addHealthSample(
                    StatsStore.HealthEntry(
                        at = intent.getLongExtra(TuneActions.EXTRA_AT, System.currentTimeMillis()),
                        ok = ok,
                        ttfbMs = if (ttfb > 0) ttfb.toLong() else null,
                        kbps = if (kbps > 0) kbps else null,
                    )
                )
            }
        }
        ContextCompat.registerReceiver(
            appContext,
            receiver,
            IntentFilter(TuneActions.HEALTH_SAMPLE_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sampleReceiver = receiver
    }

    /** Called by the UI layer when the VPN service reports Running. */
    suspend fun onVpnStarted(context: Context) {
        val app = context.applicationContext
        val prefs = app.getPreferences()
        if (!autoEnabled(prefs)) return

        ProfileStore.ensureLoaded(app)
        NetworkMonitor.refresh(app)
        val info = NetworkMonitor.current(app) ?: return
        val key = info.profileKey
        val profile = ProfileStore.get(key)
        val (ip, port) = prefs.getProxyIpAndPort()

        if (profile?.currentArgs != null) {
            val sample = quickValidate(ip, port)
            if (sample?.success == true) {
                ProfileStore.noteVerified(app, key, ok = true, now = System.currentTimeMillis())
                return
            }
            Log.i(TAG, "Saved configuration failed validation, trying fallback")

            for (entry in profile.history.sortedByDescending { it.score }.take(2)) {
                if (entry.args == profile.currentArgs) continue
                applyConfiguration(app, entry.args)
                val check = quickValidate(ip, port)
                if (check?.success == true) {
                    val now = System.currentTimeMillis()
                    ProfileStore.recordSwitch(app, info, entry.args, entry.score, now)
                    StatsStore.addSwitch(
                        app,
                        StatsStore.SwitchEntry(now, "startup-fallback", profile.currentArgs, entry.args, entry.score),
                    )
                    return
                }
            }

            maybeOptimize(app, reason = "validation-failed")
        } else if (prefs.getBoolean("auto_optimize_on_connect", true)) {
            maybeOptimize(app, reason = "no-profile")
        }
    }

    /** Called from TuneReceiver when the health monitor detected degradation. */
    suspend fun handleDegradation(context: Context, reason: String) {
        val app = context.applicationContext
        val prefs = app.getPreferences()
        if (!autoEnabled(prefs)) return

        ProfileStore.ensureLoaded(app)
        NetworkMonitor.refresh(app)
        val info = NetworkMonitor.current(app) ?: return
        val key = info.profileKey
        val profile = ProfileStore.get(key)
        val (ip, port) = prefs.getProxyIpAndPort()

        for (entry in (profile?.history ?: emptyList()).sortedByDescending { it.score }.take(2)) {
            if (entry.args == profile?.currentArgs) continue
            applyConfiguration(app, entry.args)
            val check = quickValidate(ip, port)
            if (check?.success == true) {
                val now = System.currentTimeMillis()
                ProfileStore.recordSwitch(app, info, entry.args, entry.score, now)
                StatsStore.addSwitch(
                    app,
                    StatsStore.SwitchEntry(now, reason, profile?.currentArgs, entry.args, entry.score),
                )
                return
            }
        }

        maybeOptimize(app, reason = reason)
    }

    /** Starts an optimization run respecting cooldown/battery; true when scheduled. */
    fun maybeOptimize(context: Context, reason: String, userInitiated: Boolean = false): Boolean {
        val app = context.applicationContext
        val prefs = app.getPreferences()

        if (!userInitiated) {
            if (!autoEnabled(prefs)) return false

            val now = System.currentTimeMillis()
            val last = prefs.getLong(PREF_LAST_OPTIMIZE, 0L)
            val idx = prefs.getInt(PREF_BACKOFF_INDEX, 0).coerceIn(0, backoffMinutes.size - 1)
            if (last > 0 && now < last + backoffMinutes[idx] * 60_000) {
                Log.i(TAG, "Optimization skipped (cooldown ${backoffMinutes[idx]} min): $reason")
                return false
            }

            if (prefs.getBoolean("auto_min_battery", true)) {
                val (level, charging) = batteryInfo(app)
                if (level in 0..19 && !charging) {
                    Log.i(TAG, "Optimization skipped (low battery): $reason")
                    return false
                }
            }

            prefs.edit {
                putLong(PREF_LAST_OPTIMIZE, now)
                putInt(PREF_BACKOFF_INDEX, (idx + 1).coerceAtMost(backoffMinutes.size - 1))
            }
        }

        Log.i(TAG, "Starting optimization: $reason (userInitiated=$userInitiated)")
        OptimizerService.start(app)
        return true
    }

    /** Called by OptimizerService after a successful run. */
    fun onOptimizationSuccess(context: Context) {
        context.getPreferences().edit {
            putInt(PREF_BACKOFF_INDEX, 0)
            putLong(PREF_LAST_OPTIMIZE, System.currentTimeMillis())
        }
    }

    /** Writes a configuration and restarts the running engine, if any. */
    fun applyConfiguration(context: Context, args: String, restartIfRunning: Boolean = true) {
        val app = context.applicationContext
        app.getPreferences().edit(commit = true) {
            putString("byedpi_cmd_args", args)
            putBoolean("byedpi_enable_cmd_settings", true)
        }
        HistoryUtils(app).addCommand(args)
        if (restartIfRunning && appStatus.first == AppStatus.Running) {
            ServiceManager.restart(app, appStatus.second)
        }
    }

    /**
     * Waits until the local proxy port answers, then performs one reach
     * probe through the active tunnel.
     */
    private suspend fun quickValidate(
        ip: String,
        port: String,
        attempts: Int = 6,
        delayMs: Long = 1_500,
    ): ProbeSample? {
        val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        val host = when (ip) {
            "0.0.0.0" -> "127.0.0.1"
            "::", "[::]" -> "::1"
            else -> ip
        }
        for (attempt in 0 until attempts) {
            if (withContext(Dispatchers.IO) { isProxyUp(host, portNumber) }) {
                return prober.probe(ProbeTarget.primaryReach(), InetSocketAddress(host, portNumber), 5_000)
            }
            if (attempt < attempts - 1) delay(delayMs)
        }
        return null
    }

    private fun isProxyUp(ip: String, port: Int): Boolean = try {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(ip, port), 300)
            socket.soTimeout = 300
            socket.getOutputStream().write(byteArrayOf(5, 1, 0))
            val input = socket.getInputStream()
            input.read() == 5 && input.read() == 0
        }
    } catch (_: IOException) {
        false
    }

    /** Battery level in percent and charging state, via the sticky intent. */
    fun batteryInfo(context: Context): Pair<Int, Boolean> {
        val app = context.applicationContext
        return try {
            val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            pct to charging
        } catch (_: Exception) {
            -1 to true
        }
    }
}
