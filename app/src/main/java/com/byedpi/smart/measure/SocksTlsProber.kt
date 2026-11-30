package com.byedpi.smart.measure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.coroutineContext

/**
 * Measures one [ProbeTarget] either directly or through a SOCKS5 proxy.
 *
 * Phases (all real measurements, no simulation):
 *  1. TCP connect through the proxy (SOCKS5 handshake included) -> [ProbeSample.connectMs]
 *  2. TLS handshake -> [ProbeSample.tlsMs]
 *  3. HTTP/1.1 GET, time until the first byte of the response -> [ProbeSample.ttfbMs]
 *  4. Body read limited by [ProbeTarget.maxBodyBytes] -> [ProbeSample.kbps]
 *
 * The current [ErrorClassifier.Phase] is tracked explicitly, so failures are
 * classified per phase (a connect-phase timeout is a CONNECT_TIMEOUT, not a
 * mid-stream reset). The prober is fully cancellable: coroutine cancellation
 * aborts the socket at any phase. HTTPS content is never decrypted or
 * inspected - a standard TLS socket is used, only timings are recorded.
 */
class SocksTlsProber(
    private val budget: TrafficBudget? = null,
    private val sslFactory: SSLSocketFactory =
        HttpsURLConnection.getDefaultSSLSocketFactory() as SSLSocketFactory,
) : ProbeRunner {

    override suspend fun probe(
        target: ProbeTarget,
        proxy: InetSocketAddress?,
        timeoutMs: Long,
    ): ProbeSample = withContext(Dispatchers.IO) {
        var socket: Socket? = null
        var tls: SSLSocket? = null
        var phase = ErrorClassifier.Phase.CONNECT
        try {
            budget?.let {
                if (!it.canAfford(PHASE_OVERHEAD_ESTIMATE_BYTES)) {
                    return@withContext budgetSample()
                }
            }

            // 1. connect (SOCKS5 handshake happens inside connect for proxy sockets)
            val connectStart = System.nanoTime()
            val raw = if (proxy != null) {
                Socket(Proxy(Proxy.Type.SOCKS, proxy))
            } else {
                Socket()
            }
            socket = raw
            raw.tcpNoDelay = true
            raw.connect(InetSocketAddress(target.host, target.port), timeoutMs.toInt())
            val connectMs = elapsedMs(connectStart)

            coroutineContext.ensureActive()

            // 2. TLS handshake (end-to-end TLS, the proxy only relays bytes)
            phase = ErrorClassifier.Phase.TLS
            val tlsStart = System.nanoTime()
            val ssl = sslFactory.createSocket(raw, target.host, target.port, true) as SSLSocket
            tls = ssl
            ssl.soTimeout = timeoutMs.toInt()
            ssl.startHandshake()
            val tlsMs = elapsedMs(tlsStart)

            coroutineContext.ensureActive()

            // 3. HTTP request, time to first byte
            phase = ErrorClassifier.Phase.HEADERS
            val ttfbStart = System.nanoTime()
            val request = buildString {
                append("GET ").append(target.path).append(" HTTP/1.1\r\n")
                append("Host: ").append(target.host).append("\r\n")
                append("User-Agent: ByeDPISmart/1.0\r\n")
                append("Accept: */*\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }
            ssl.getOutputStream().write(request.toByteArray(Charsets.ISO_8859_1))
            ssl.getOutputStream().flush()

            val input = BufferedInputStream(ssl.getInputStream(), 8192)
            val (status, headerBytes) = readStatusLine(input) ?: return@withContext ProbeSample(
                success = false,
                connectMs = connectMs,
                tlsMs = tlsMs,
                errorKind = ProbeErrorKind.HTTP_ERROR,
            )
            val ttfbMs = elapsedMs(ttfbStart)

            coroutineContext.ensureActive()

            val statusOk = status in target.expectStatus

            // 4. body
            phase = ErrorClassifier.Phase.BODY
            var bodyBytes = 0L
            var bodyMs: Long? = null
            var midStream = false
            if (target.maxBodyBytes > 0 && statusOk) {
                budget?.let {
                    if (!it.canAfford(target.maxBodyBytes)) {
                        return@withContext budgetSample()
                    }
                }
                val bodyStart = System.nanoTime()
                bodyBytes = readBody(input, target.maxBodyBytes)
                bodyMs = elapsedMs(bodyStart)
            } else {
                // drain whatever remains so the server sees a completed request
                try {
                    drain(input)
                } catch (_: IOException) {
                    midStream = true
                }
            }

            budget?.consume(headerBytes + bodyBytes)

            ProbeSample(
                success = statusOk,
                connectMs = connectMs,
                tlsMs = tlsMs,
                ttfbMs = ttfbMs,
                bodyBytes = bodyBytes,
                bodyMs = bodyMs,
                midStreamError = midStream,
                errorKind = if (statusOk) null else ProbeErrorKind.HTTP_ERROR,
                httpStatus = status,
            )
        } catch (e: javax.net.ssl.SSLException) {
            failedSample(ErrorClassifier.classify(phase, e))
        } catch (e: java.net.SocketTimeoutException) {
            failedSample(ErrorClassifier.classify(phase, e))
        } catch (e: java.net.ConnectException) {
            failedSample(ProbeErrorKind.SOCKS_ERROR)
        } catch (e: IOException) {
            failedSample(ErrorClassifier.classify(phase, e))
        } finally {
            try {
                tls?.close()
            } catch (_: IOException) {
            }
            try {
                socket?.close()
            } catch (_: IOException) {
            }
        }
    }

    private fun elapsedMs(startNanos: Long): Long =
        (System.nanoTime() - startNanos) / 1_000_000L

    private fun budgetSample() = ProbeSample(
        success = false,
        errorKind = ProbeErrorKind.BUDGET_EXCEEDED,
    )

    private fun failedSample(kind: ProbeErrorKind) = ProbeSample(
        success = false,
        midStreamError = kind == ProbeErrorKind.MID_STREAM_RESET,
        errorKind = kind,
    )

    /** Reads until the end of the status line + headers; returns status and header byte count. */
    private fun readStatusLine(input: InputStream): Pair<Int, Long>? {
        val buf = StringBuilder()
        var read = 0L
        while (read < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            read++
            buf.append(b.toChar())
            if (buf.length >= 4 && buf.endsWith("\r\n\r\n")) break
        }
        val firstLine = buf.toString().substringBefore("\r\n")
        val status = Regex("^HTTP/\\d(\\.\\d)? (\\d{3})").find(firstLine)?.groupValues?.get(1)?.toIntOrNull()
            ?: return null
        return status to read
    }

    private fun readBody(input: InputStream, maxBytes: Long): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (total < maxBytes) {
            val want = minOf(buffer.size.toLong(), maxBytes - total).toInt()
            val n = input.read(buffer, 0, want)
            if (n == -1) break
            total += n
        }
        return total
    }

    private fun drain(input: InputStream) {
        val buffer = ByteArray(2048)
        while (true) {
            val n = input.read(buffer)
            if (n == -1) break
        }
    }

    private companion object {
        const val PHASE_OVERHEAD_ESTIMATE_BYTES = 1_024L
        const val MAX_HEADER_BYTES = 32 * 1_024L
    }
}
