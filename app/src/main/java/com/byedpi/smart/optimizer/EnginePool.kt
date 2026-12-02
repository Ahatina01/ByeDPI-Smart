package com.byedpi.smart.optimizer

import android.content.Context
import com.byedpi.smart.data.Configuration
import com.byedpi.smart.data.Mode
import com.byedpi.smart.services.NativeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress

class EngineLeaseException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Abstraction over worker leasing (mockable in integration tests). */
interface EngineLeaser {
    suspend fun <T> withEngine(
        configFactory: (slot: Int) -> Configuration,
        block: suspend (endpoint: InetSocketAddress) -> T,
    ): T

    fun basePortFor(slot: Int): Int
}

/**
 * Pool of bound engine worker processes (`:native1..3`) used for parallel
 * candidate testing. Every worker hosts exactly one bye-dpi instance on its
 * own loopback port; the main `:native` process (active VPN) is never
 * touched, so optimization never interrupts an active connection.
 */
class EnginePool(
    private val context: Context,
    private val workerCount: Int,
    private val basePort: Int = OptimizerFlow.WORKER_BASE_PORT,
) : EngineLeaser {

    private val slots = Channel<Int>(Channel.UNLIMITED).also { channel ->
        repeat(workerCount) { channel.trySend(it) }
    }

    val concurrency: Int get() = workerCount

    override fun basePortFor(slot: Int): Int = basePort + slot

    /**
     * Leases a worker slot, starts an engine there with the configuration
     * built by [configFactory] (slot-aware port), runs [block], then stops
     * the engine in every case (including cancellation and engine crashes).
     */
    override suspend fun <T> withEngine(
        configFactory: (slot: Int) -> Configuration,
        block: suspend (endpoint: InetSocketAddress) -> T,
    ): T {
        val slot = slots.receive()
        try {
            val config = configFactory(slot)
            val engine = NativeEngine(
                context.applicationContext,
                Mode.Proxy,
                foreground = false,
                workerIndex = slot + 1,
            )
            try {
                withContext(Dispatchers.Main.immediate) { engine.start(config) }
                return block(InetSocketAddress("127.0.0.1", config.port))
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                throw EngineLeaseException("Engine operation timed out on slot $slot", e)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                throw EngineLeaseException("Engine failure on slot $slot", e)
            } finally {
                // Exactly one stop attempt per lease (start failure, probe
                // failure, cancellation and normal completion).
                withContext(Dispatchers.Main.immediate + NonCancellable) { stopQuietly(engine) }
            }
        } finally {
            slots.trySend(slot)
        }
    }

    private suspend fun stopQuietly(engine: NativeEngine) {
        try {
            engine.stop()
        } catch (_: Exception) {
            engine.abort()
        }
    }

    companion object {
        fun defaultWorkerCount(): Int =
            (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3)
    }
}
