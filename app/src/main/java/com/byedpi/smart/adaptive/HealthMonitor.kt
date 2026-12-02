package com.byedpi.smart.adaptive

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.byedpi.smart.measure.ProbeTarget
import com.byedpi.smart.measure.ProbeErrorKind
import com.byedpi.smart.measure.ProbeSample
import com.byedpi.smart.measure.SocksTlsProber
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetSocketAddress

/**
 * Runtime health monitoring. Runs inside the VPN engine process (`:native`)
 * so it lives exactly as long as the active tunnel - even when the app UI is
 * closed. Probes YouTube through the local proxy of the ACTIVE
 * configuration, feeds the hysteresis controller and broadcasts:
 *
 *  - [TuneActions.HEALTH_SAMPLE_ACTION] for live UI metrics (registered
 *    receivers only, never wakes the app),
 *  - [TuneActions.HEALTH_DEGRADE_ACTION] when a switch is needed - a
 *    manifest receiver, safe to wake the main process.
 *
 * PlaybackGuard postpones degradation broadcasts while a stream is active:
 * the deferral window starts when the FIRST degradation decision arrives and
 * is capped at [MAX_DEFERRAL_MS] per episode; a completely dead tunnel
 * (zero successes in the window) switches immediately, ignoring playback.
 *
 * Note: PlaybackGuard samples are taken from this loop, so the effective
 * window is 12 monitor intervals (2 min at the fast 10-15 s cadence, up to
 * ~6 min at the 30 s cadence), not a fixed wall-clock period.
 */
object HealthMonitor {

    private const val TAG = "HealthMonitor"

    private const val FAST_INTERVAL_MS = 15_000L
    private const val NORMAL_INTERVAL_MS = 30_000L
    private const val SAVER_INTERVAL_MS = 60_000L
    private const val DEEP_INTERVAL_MS = 120_000L
    private const val FAST_PERIOD_MS = 5 * 60_000L

    private const val PROBE_TIMEOUT_MS = 5_000L
    private const val MAX_DEFERRAL_MS = 10 * 60_000L
    private const val MEDIA_SAMPLE_BYTES = 32L * 1024

    private var scope: CoroutineScope? = null
    private var startedAt: Long = 0L

    private val prober = SocksTlsProber()
    private val hysteresis = HysteresisController()
    private val playback = PlaybackGuard()

    fun start(context: Context, host: String, port: Int, configDigest: String) {
        if (scope?.isActive == true) return
        val app = context.applicationContext
        val localHost = when (host) {
            "0.0.0.0" -> "127.0.0.1"
            "::", "[::]" -> "::1"
            else -> host
        }
        startedAt = SystemClock.elapsedRealtime()
        val session = startedAt
        hysteresis.reset()
        playback.reset()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope ->
            scope.launch {
                loop(app, InetSocketAddress(localHost, port), session, configDigest)
            }
        }
        Log.i(TAG, "Health monitoring started")
    }

    fun stop() {
        scope?.cancel()
        scope = null
        Log.i(TAG, "Health monitoring stopped")
    }

    val isRunning: Boolean get() = scope?.isActive == true

    private suspend fun loop(app: Context, proxy: InetSocketAddress, session: Long, configDigest: String) {
        val target = ProbeTarget.throughput(MEDIA_SAMPLE_BYTES)
        var deferredSince: Long? = null


        while (true) {
            val sample = try {
                prober.probe(target, proxy, PROBE_TIMEOUT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ProbeSample(success = false, errorKind = ProbeErrorKind.UNKNOWN)
            }

            app.sendBroadcast(
                Intent(TuneActions.HEALTH_SAMPLE_ACTION).setPackage(app.packageName)
                    .putExtra(TuneActions.EXTRA_OK, sample.success)
                    .putExtra(TuneActions.EXTRA_TTFB, sample.ttfbMs?.toInt() ?: -1)
                    .putExtra(TuneActions.EXTRA_KBPS, sample.kbps?.takeIf { sample.success } ?: -1L)
                    .putExtra(TuneActions.EXTRA_ERROR, sample.errorKind?.name)
                    .putExtra(TuneActions.EXTRA_HTTP_STATUS, sample.httpStatus ?: -1)
                    .putExtra(TuneActions.EXTRA_BODY_BYTES, sample.bodyBytes)
                    .putExtra(TuneActions.EXTRA_PHASE, sample.failurePhase?.name)
                    .putExtra(TuneActions.EXTRA_HOPS, sample.redirectHops)
                    .putExtra(TuneActions.EXTRA_SESSION, session)
                    .putExtra(TuneActions.EXTRA_SAMPLE_ELAPSED, SystemClock.elapsedRealtime())
                    .putExtra(TuneActions.EXTRA_CONFIG_DIGEST, configDigest)
                    .putExtra(TuneActions.EXTRA_AT, System.currentTimeMillis())
            )

            val playbackActive = playback.tick()
            val decision = hysteresis.onSample(sample.success)

            when (decision.action) {
                HysteresisController.Action.SWITCH_AWAY -> {
                    val now = SystemClock.elapsedRealtime()

                    // A completely dead tunnel switches immediately.
                    val hardFailure =
                        hysteresis.onHardFailure().action == HysteresisController.Action.SWITCH_AWAY

                    val deferredFor = deferredSince?.let { now - it } ?: 0L
                    val canDefer = playbackActive && !hardFailure && deferredFor < MAX_DEFERRAL_MS

                    if (canDefer) {
                        if (deferredSince == null) {
                            deferredSince = now
                            Log.i(TAG, "Degradation deferred (playback active), window started")
                        } else {
                            Log.i(TAG, "Degradation deferred (playback active)")
                        }
                    } else {
                        deferredSince = null
                        Log.w(TAG, "Degradation detected: ${decision.reason}" +
                            if (hardFailure) " (hard failure)" else "")
                        app.sendBroadcast(
                            Intent(TuneActions.HEALTH_DEGRADE_ACTION).setPackage(app.packageName)
                                .putExtra(TuneActions.EXTRA_REASON, decision.reason)
                        )
                        hysteresis.onSwitchPerformed()
                    }
                }
                HysteresisController.Action.RESET -> {
                    deferredSince = null
                    hysteresis.onRecovered()
                }
                HysteresisController.Action.NONE -> Unit
            }

            delay(intervalMs(app, sample.success))
        }
    }

    private fun intervalMs(app: Context, lastOk: Boolean): Long {
        val now = SystemClock.elapsedRealtime()
        val fastPhase = now - startedAt < FAST_PERIOD_MS
        val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val interactive = power?.isInteractive ?: true
        val saver = try {
            power?.isPowerSaveMode ?: false
        } catch (_: Exception) {
            false
        }

        return when {
            !interactive && saver -> DEEP_INTERVAL_MS
            !interactive || saver -> SAVER_INTERVAL_MS
            fastPhase -> FAST_INTERVAL_MS
            lastOk -> NORMAL_INTERVAL_MS
            else -> FAST_INTERVAL_MS
        }
    }
}
