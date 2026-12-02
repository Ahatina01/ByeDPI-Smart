package com.byedpi.smart.measure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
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
    ): ProbeSample {
        val phase = AtomicReference(ErrorClassifier.Phase.CONNECT)
        val redirectHops = AtomicInteger()
        return withTimeoutOrNull(timeoutMs) {
        var current = target
        repeat(4) { hop ->
            val redirect = AtomicReference<ProbeTarget>()
            redirectHops.set(hop)
            val sample = probeOnce(current, proxy, timeoutMs, redirect, phase)
            current = redirect.get() ?: return@withTimeoutOrNull sample.copy(redirectHops = hop)
            if (hop == 3) return@withTimeoutOrNull failedSample(ProbeErrorKind.MEDIA_RESPONSE)
        }
        failedSample(ProbeErrorKind.MEDIA_RESPONSE)
        } ?: failedSample(ProbeErrorKind.TIMEOUT).copy(failurePhase = phase.get(), redirectHops = redirectHops.get())
    }

    private suspend fun probeOnce(
        target: ProbeTarget,
        proxy: InetSocketAddress?,
        timeoutMs: Long,
        redirect: AtomicReference<ProbeTarget>,
        phase: AtomicReference<ErrorClassifier.Phase>,
    ): ProbeSample =
        suspendCancellableCoroutine { continuation ->
            val socket = Socket()
            continuation.invokeOnCancellation { closeSocket(socket) }
            Dispatchers.IO.dispatch(continuation.context, Runnable {
                continuation.resumeWith(runCatching {
                    measure(target, proxy, timeoutMs, socket, continuation.context, redirect, phase)
                })
            })
        }

    private fun measure(
        target: ProbeTarget,
        proxy: InetSocketAddress?,
        timeoutMs: Long,
        raw: Socket,
        coroutineContext: CoroutineContext,
        redirect: AtomicReference<ProbeTarget>,
        currentPhase: AtomicReference<ErrorClassifier.Phase>,
    ): ProbeSample {
        var tls: SSLSocket? = null
        var phase = ErrorClassifier.Phase.CONNECT
        currentPhase.set(phase)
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
            if (proxy == null) {
                raw.connect(InetSocketAddress(target.host, target.port), timeoutMs.toInt())
            } else {
                phase = ErrorClassifier.Phase.PROXY_TCP
                currentPhase.set(phase)
                raw.connect(proxy, timeoutMs.toInt())
                raw.soTimeout = timeoutMs.toInt()
                phase = ErrorClassifier.Phase.SOCKS_GREETING
                currentPhase.set(phase)
                negotiateSocks(raw, target) {
                    phase = ErrorClassifier.Phase.SOCKS_CONNECT
                    currentPhase.set(phase)
                }
            }
            val connectMs = elapsedMs(connectStart)

            coroutineContext.ensureActive()

            // 2. TLS handshake (end-to-end TLS, the proxy only relays bytes)
            phase = ErrorClassifier.Phase.TLS
            currentPhase.set(phase)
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
            currentPhase.set(phase)
            val ttfbStart = System.nanoTime()
            val request = buildString {
                append("GET ").append(target.path).append(" HTTP/1.1\r\n")
                append("Host: ").append(target.host).append("\r\n")
                append("User-Agent: ByeDPISmart/1.0\r\n")
                append("Accept: */*\r\n")
                if (target.requireVideo) append("Range: bytes=0-").append(target.maxBodyBytes - 1).append("\r\n")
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
            val response = readHeaders(input, firstByte) { accountedBytes++ } ?: return ProbeSample(
                success = false,
                connectMs = connectMs,
                tlsMs = tlsMs,
                errorKind = ProbeErrorKind.HTTP_ERROR,
            )

            coroutineContext.ensureActive()

            val status = response.first
            val headers = response.second
            if (status in setOf(301, 302, 303, 307, 308) && target.requireVideo) {
                redirect.set(headers["location"]?.let(target::mediaRedirect))
                return ProbeSample(false, httpStatus = status, errorKind = ProbeErrorKind.MEDIA_RESPONSE)
            }
            val statusOk = status in target.expectStatus
            if (target.requireVideo && !target.acceptsMediaResponse(status, headers)) {
                return ProbeSample(false, connectMs, tlsMs, ttfbMs, httpStatus = status,
                errorKind = ProbeErrorKind.MEDIA_RESPONSE)
            }

            // 4. body
            phase = ErrorClassifier.Phase.BODY
            currentPhase.set(phase)
            var bodyBytes = 0L
            var bodyMs: Long? = null
            if (target.maxBodyBytes > 0 && statusOk) {
                var limit = target.maxBodyBytes
                budget?.let {
                    limit = (it.remainingBytes - accountedBytes).coerceIn(0, limit)
                    if (limit == 0L || target.requireVideo && limit < target.maxBodyBytes) return budgetSample()
                }
                bodyBytes = readBody(input, limit) { accountedBytes += it }
                // Include the time to receive the range, even if TLS has already buffered most of it.
                bodyMs = elapsedMs(ttfbStart).coerceAtLeast(1)
            }

            val complete = !target.requireVideo || bodyBytes == target.maxBodyBytes
            ProbeSample(
                success = statusOk && complete,
                connectMs = connectMs,
                tlsMs = tlsMs,
                ttfbMs = ttfbMs,
                bodyBytes = bodyBytes,
                bodyMs = bodyMs,
                midStreamError = !complete,
                errorKind = when {
                    !statusOk -> ProbeErrorKind.HTTP_ERROR
                    !complete -> ProbeErrorKind.MEDIA_INCOMPLETE
                    else -> null
                },
                httpStatus = status,
            )
        } catch (e: javax.net.ssl.SSLException) {
            failedSample(ErrorClassifier.classify(phase, e)).copy(failurePhase = phase)
        } catch (e: java.net.SocketTimeoutException) {
            failedSample(ErrorClassifier.classify(phase, e)).copy(failurePhase = phase)
        } catch (e: java.net.ConnectException) {
            failedSample(ProbeErrorKind.SOCKS_ERROR).copy(failurePhase = phase)
        } catch (e: IOException) {
            failedSample(ErrorClassifier.classify(phase, e)).copy(failurePhase = phase)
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

    private fun negotiateSocks(socket: Socket, target: ProbeTarget, greetingComplete: () -> Unit) {
        val input = DataInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        output.write(byteArrayOf(5, 1, 0))
        if (input.readUnsignedByte() != 5 || input.readUnsignedByte() != 0) {
            throw IOException("SOCKS5 authentication method rejected")
        }
        greetingComplete()
        val host = target.host.toByteArray(Charsets.US_ASCII)
        if (host.size !in 1..255) throw IOException("Invalid SOCKS5 destination")
        output.write(byteArrayOf(5, 1, 0, 3, host.size.toByte()) + host +
            byteArrayOf((target.port shr 8).toByte(), target.port.toByte()))
        if (input.readUnsignedByte() != 5 || input.readUnsignedByte() != 0 || input.readUnsignedByte() != 0) {
            throw IOException("SOCKS5 destination rejected")
        }
        val addressSize = when (input.readUnsignedByte()) {
            1 -> 4
            3 -> input.readUnsignedByte()
            4 -> 16
            else -> throw IOException("Invalid SOCKS5 address type")
        }
        input.readFully(ByteArray(addressSize + 2))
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
    private fun readHeaders(input: InputStream, firstByte: Int, onRead: () -> Unit): Pair<Int, Map<String, String>>? {
        if (firstByte == -1) return null
        val buf = StringBuilder()
        buf.append(firstByte.toChar())
        while (buf.length < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            onRead()
            buf.append(b.toChar())
            if (buf.endsWith("\r\n\r\n")) {
                val lines = buf.toString().split("\r\n")
                val status = STATUS_LINE.find(lines.first())?.groupValues?.get(1)?.toIntOrNull() ?: return null
                val headers = lines.drop(1).mapNotNull { line ->
                    val colon = line.indexOf(':')
                    if (colon <= 0) null
                    else line.substring(0, colon).lowercase(java.util.Locale.ROOT) to line.substring(colon + 1).trim()
                }.toMap()
                return status to headers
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
