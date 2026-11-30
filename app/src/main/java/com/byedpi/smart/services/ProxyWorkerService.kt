package com.byedpi.smart.services

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Bound-only engine host used by the optimizer pool. Runs in its own process
 * (`:nativeN`), never becomes a foreground service and dies with the process
 * when the client unbinds or the configuration times out. Exactly one native
 * session per process lifetime (upstream v1.8.2 invariant).
 */
open class ProxyWorkerService : Service() {

    private val session by lazy { NativeSession(this) }

    override fun onBind(intent: Intent): IBinder? {
        return when (intent.action) {
            EngineProtocol.BOUND_CONTROL_ACTION -> if (session.onBound()) session.binder else null
            else -> null
        }
    }

    override fun onUnbind(intent: Intent): Boolean {
        if (intent.action == EngineProtocol.BOUND_CONTROL_ACTION) session.onUnbound()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        session.destroy()
    }
}

class ProxyWorkerService1 : ProxyWorkerService()
class ProxyWorkerService2 : ProxyWorkerService()
class ProxyWorkerService3 : ProxyWorkerService()
