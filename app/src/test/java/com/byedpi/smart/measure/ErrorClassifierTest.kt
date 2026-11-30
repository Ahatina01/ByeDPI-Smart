package com.byedpi.smart.measure

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.ConnectException
import java.net.SocketTimeoutException

class ErrorClassifierTest {

    @Test
    fun `connect timeouts are classified`() {
        assertEquals(
            ProbeErrorKind.CONNECT_TIMEOUT,
            ErrorClassifier.classify(ErrorClassifier.Phase.CONNECT, SocketTimeoutException("timeout")),
        )
        assertEquals(
            ProbeErrorKind.SOCKS_ERROR,
            ErrorClassifier.classify(ErrorClassifier.Phase.CONNECT, ConnectException("refused")),
        )
    }

    @Test
    fun `tls failures are classified`() {
        assertEquals(
            ProbeErrorKind.TLS_HANDSHAKE,
            ErrorClassifier.classify(
                ErrorClassifier.Phase.TLS,
                javax.net.ssl.SSLException("handshake failed"),
            ),
        )
    }

    @Test
    fun `mid stream breaks are recognized as resets`() {
        assertEquals(
            ProbeErrorKind.MID_STREAM_RESET,
            ErrorClassifier.classify(
                ErrorClassifier.Phase.BODY,
                java.io.IOException("connection reset"),
            ),
        )
        val sample = ProbeSample(success = false, midStreamError = true, errorKind = ProbeErrorKind.MID_STREAM_RESET)
        assertEquals(true, sample.midStreamError)
    }

    @Test
    fun `proxy socket errors during connect map to socks`() {
        assertEquals(
            ProbeErrorKind.SOCKS_ERROR,
            ErrorClassifier.classify(
                ErrorClassifier.Phase.CONNECT,
                java.net.SocketException("failed to connect to proxy"),
            ),
        )
    }
}
