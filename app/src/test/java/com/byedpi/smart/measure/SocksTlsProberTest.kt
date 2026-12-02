package com.byedpi.smart.measure

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.io.DataInputStream

class SocksTlsProberTest {
    @Test
    fun `a listening proxy that stalls its greeting is not a TLS timeout`() = runBlocking {
        val loopback = InetAddress.getByName("127.0.0.1")
        ServerSocket(0, 1, loopback).use { server ->
            server.soTimeout = 5_000
            val probe = async {
                SocksTlsProber().probe(ProbeTarget.primaryReach(), InetSocketAddress(loopback, server.localPort), 1_500)
            }
            withContext(Dispatchers.IO) { server.accept() }.use { peer ->
                peer.soTimeout = 5_000
                val greeting = ByteArray(3)
                withContext(Dispatchers.IO) { DataInputStream(peer.getInputStream()).readFully(greeting) }
                assertTrue(greeting.contentEquals(byteArrayOf(5, 1, 0)))
                val result = probe.await()
                assertEquals(false, result.success)
                assertEquals(ErrorClassifier.Phase.SOCKS_GREETING, result.failurePhase)
            }
        }
    }

    @Test
    fun `cancellation closes a socket blocked in the TLS handshake`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5_000
            val probe = launch {
                SocksTlsProber().probe(ProbeTarget("127.0.0.1", server.localPort), null, 30_000)
            }
            withContext(Dispatchers.IO) { server.accept() }.use { peer ->
                peer.soTimeout = 5_000
                val input = peer.getInputStream()
                assertEquals(22, withContext(Dispatchers.IO) { input.read() }) // TLS handshake record

                probe.cancelAndJoin()

                assertTrue(probe.isCancelled)
                withContext(Dispatchers.IO) { while (input.read() != -1) Unit }
            }
        }
    }
}
