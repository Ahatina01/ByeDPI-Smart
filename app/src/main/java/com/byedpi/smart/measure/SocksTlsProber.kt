package com.byedpi.smart.measure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.coroutines.CoroutineContext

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
 * classified per phase. HTTPS is carried end to end through the proxy.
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
    ): ProbeSample = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { continuation ->
            val socket = if (proxy == null) Socket() else Socket(Proxy(Proxy.Type.SOCKS, proxy))
            continuation.invokeOnCancellation { closeSocket(socket) }
            Dispatchers.IO.dispatch(continuation.context, Runnable {
                continuation.resumeWith(runCatching { measure(target, proxy, timeoutMs, socket, continuation.context) })
            })
        }
    } ?: failedSample(ProbeErrorKind.TIMEOUT)

    private fun measure(
        target: ProbeTarget,
        proxy: InetSocketAddress?,
        timeoutMs: Long,
        raw: Socket,
        coroutineContext: CoroutineContext,
    ): ProbeSample {
        var tls: SSLSocket? = null
        var phase = ErrorClassifier.Phase.CONNECT
        var accountedBytes = 0L
        return try {
            coroutineContext.ensureActive()
            budget?.let {
                if (!it.canAfford(PHASE_OVERHEAD_ESTIMATE_BYTES)) {
                    return budgetSample()
                }
            }

            // 1. connect (SOCKS5 handshake happens inside connect for proxy sockets)
            val connectStart = System.nanoTime()
            raw.tcpNoDelay = true
            val destination = if (proxy == null) InetSocketAddress(target.host, target.port)
            else InetSocketAddress.createUnresolved(target.host, target.port)
            raw.connect(destination, timeoutMs.toInt())
            val connectMs = elapsedMs(connectStart)

            coroutineContext.ensureActive()

            // 2. TLS handshake (end-to-end TLS, the proxy only relays bytes)
            phase = ErrorClassifier.Phase.TLS
            val tlsStart = System.nanoTime()
            val ssl = sslFactory.createSocket(raw, target.host, target.port, true) as SSLSocket
            tls = ssl
            ssl.soTimeout = timeoutMs.toInt()
            if (android.os.Build.VERSION.SDK_INT >= 24) {
                ssl.sslParameters = ssl.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            }
            ssl.startHandshake()
            if (android.os.Build.VERSION.SDK_INT < 24 &&
                !HttpsURLConnection.getDefaultHostnameVerifier().verify(target.host, ssl.session)
            ) throw javax.net.ssl.SSLPeerUnverifiedException(target.host)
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
            val requestBytes = request.toByteArray(Charsets.ISO_8859_1)
            ssl.getOutputStream().write(requestBytes)
            accountedBytes += requestBytes.size
            ssl.getOutputStream().flush()

            val input = ssl.getInputStream()
            val firstByte = input.read()
            val ttfbMs = elapsedMs(ttfbStart)
            if (firstByte != -1) accountedBytes++
            val status = readStatusLine(input, firstByte) { accountedBytes++ } ?: return ProbeSample(
                success = false,
                connectMs = connectMs,
                tlsMs = tlsMs,
                errorKind = ProbeErrorKind.HTTP_ERROR,
            )

            coroutineContext.ensureActive()

            val statusOk = status in target.expectStatus

            // 4. body
            phase = ErrorClassifier.Phase.BODY
            var bodyBytes = 0L
            var bodyMs: Long? = null
            if (target.maxBodyBytes > 0 && statusOk) {
                var limit = target.maxBodyBytes
                budget?.let {
                    limit = (it.remainingBytes - accountedBytes).coerceIn(0, limit)
                    if (limit == 0L) return budgetSample()
                }
                val bodyStart = System.nanoTime()
                bodyBytes = readBody(input, limit) { accountedBytes += it }
                bodyMs = elapsedMs(bodyStart)
            }

            ProbeSample(
                success = statusOk,
                connectMs = connectMs,
                tlsMs = tlsMs,
                ttfbMs = ttfbMs,
                bodyBytes = bodyBytes,
                bodyMs = bodyMs,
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
            budget?.consume(accountedBytes)
            if (tls != null) closeSocket(tls)
            closeSocket(raw)
        }
    }

    private fun closeSocket(socket: Socket) {
        try {
            socket.close()
        } catch (_: IOException) {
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

    /** Reads a complete HTTP header. Oversized or truncated headers fail the probe. */
    private fun readStatusLine(input: InputStream, firstByte: Int, onRead: () -> Unit): Int? {
        if (firstByte == -1) return null
        val buf = StringBuilder()
        buf.append(firstByte.toChar())
        while (buf.length < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            onRead()
            buf.append(b.toChar())
            if (buf.endsWith("\r\n\r\n")) {
                val firstLine = buf.substring(0, buf.indexOf("\r\n"))
                return STATUS_LINE.find(firstLine)?.groupValues?.get(1)?.toIntOrNull()
            }
        }
        return null
    }

    private fun readBody(input: InputStream, maxBytes: Long, onRead: (Int) -> Unit): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (total < maxBytes) {
            val want = minOf(buffer.size.toLong(), maxBytes - total).toInt()
            val n = input.read(buffer, 0, want)
            if (n == -1) break
            onRead(n)
            total += n
        }
        return total
    }

    private companion object {
        const val PHASE_OVERHEAD_ESTIMATE_BYTES = 1_024L
        const val MAX_HEADER_BYTES = 32 * 1_024
        val STATUS_LINE = Regex("^HTTP/1\\.[01] ([0-9]{3})(?: |$)")
    }
}
