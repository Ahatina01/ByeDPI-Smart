package com.byedpi.smart.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.byedpi.smart.adaptive.AutoTuneManager
import com.byedpi.smart.adaptive.TuneActions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Manifest receiver: the system may start the app process just to deliver a
 * degradation event, so fallback handling works even with the UI closed.
 */
class TuneReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "TuneReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TuneActions.HEALTH_DEGRADE_ACTION) return
        val reason = intent.getStringExtra(TuneActions.EXTRA_REASON) ?: "degradation"
        val app = context.applicationContext
        val pending = goAsync()

        CoroutineScope(Dispatchers.Main.immediate).launch {
            try {
                AutoTuneManager.handleDegradation(app, reason)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to handle degradation", e)
            } finally {
                pending.finish()
            }
        }
    }
}
