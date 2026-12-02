package com.byedpi.smart.measure

import java.net.InetSocketAddress

/** Why a probe did not complete successfully. */
enum class ProbeErrorKind {
    SOCKS_ERROR,
    CONNECT_TIMEOUT,
    TLS_HANDSHAKE,
    HTTP_ERROR,
    MEDIA_RESPONSE,
    MEDIA_INCOMPLETE,
    /** Server/DPI reset the connection after it was established and answered. */
    MID_STREAM_RESET,
    TIMEOUT,
    BUDGET_EXCEEDED,
    ENGINE_FAILURE,
    UNKNOWN,
}

/**
 * Raw outcome of one probe: phase timings (null when the phase was not
 * reached) and body accounting. All values are real measurements.
 */
data class ProbeSample(
    val success: Boolean,
    val connectMs: Long? = null,
    val tlsMs: Long? = null,
    val ttfbMs: Long? = null,
    val bodyBytes: Long = 0L,
    val bodyMs: Long? = null,
    val midStreamError: Boolean = false,
    val errorKind: ProbeErrorKind? = null,
    val httpStatus: Int? = null,
    val isMedia: Boolean = false,
    val failurePhase: ErrorClassifier.Phase? = null,
    val redirectHops: Int = 0,
) {
    /** Throughput in kbit/s measured during the body read, if it happened. */
    val kbps: Long?
        get() {
            val bytes = bodyBytes
            val ms = bodyMs
            return if (bytes > 0 && ms != null && ms > 0) bytes * 8 / ms else null
        }
}

/** Classifies exceptions into [ProbeErrorKind]s, phase-aware. */
object ErrorClassifier {

    enum class Phase { CONNECT, PROXY_TCP, SOCKS_GREETING, SOCKS_CONNECT, TLS, HEADERS, BODY }

    fun classify(phase: Phase, e: Throwable): ProbeErrorKind = when (phase) {
        Phase.CONNECT -> when {
            e is java.net.SocketTimeoutException -> ProbeErrorKind.CONNECT_TIMEOUT
            e is java.net.ConnectException -> ProbeErrorKind.SOCKS_ERROR
            e is java.net.SocketException && e.message?.contains("proxy", ignoreCase = true) == true ->
                ProbeErrorKind.SOCKS_ERROR
            e is java.io.IOException -> ProbeErrorKind.CONNECT_TIMEOUT
            else -> ProbeErrorKind.UNKNOWN
        }
        Phase.PROXY_TCP, Phase.SOCKS_GREETING, Phase.SOCKS_CONNECT -> when (e) {
            is java.net.SocketTimeoutException -> ProbeErrorKind.CONNECT_TIMEOUT
            is java.io.IOException -> ProbeErrorKind.SOCKS_ERROR
            else -> ProbeErrorKind.UNKNOWN
        }
        Phase.TLS -> when {
            e is javax.net.ssl.SSLException -> ProbeErrorKind.TLS_HANDSHAKE
            e is java.net.SocketTimeoutException -> ProbeErrorKind.TLS_HANDSHAKE
            e is java.io.IOException -> ProbeErrorKind.TLS_HANDSHAKE
            else -> ProbeErrorKind.UNKNOWN
        }
        Phase.HEADERS -> when {
            e is java.net.SocketTimeoutException -> ProbeErrorKind.TIMEOUT
            e is java.io.IOException -> ProbeErrorKind.TIMEOUT
            else -> ProbeErrorKind.UNKNOWN
        }
        Phase.BODY -> when {
            e is java.net.SocketTimeoutException -> ProbeErrorKind.MID_STREAM_RESET
            e is java.io.IOException -> ProbeErrorKind.MID_STREAM_RESET
            else -> ProbeErrorKind.MID_STREAM_RESET
        }
    }
}

/** Abstraction over the socket-level measurement (mockable in tests). */
fun interface ProbeRunner {
    suspend fun probe(target: ProbeTarget, proxy: InetSocketAddress?, timeoutMs: Long): ProbeSample
}
