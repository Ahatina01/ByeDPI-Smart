package com.byedpi.smart

import android.content.ComponentName
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.byedpi.smart.optimizer.EnginePool
import com.byedpi.smart.measure.ProbeTarget
import com.byedpi.smart.measure.SocksTlsProber
import com.byedpi.smart.ui.ToggleActivity
import com.byedpi.smart.utility.testConfiguration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.Socket

/**
 * On-device smoke test: run with `gradlew connectedDebugAndroidTest`
 * (requires a connected device or emulator).
 */
@RunWith(AndroidJUnit4::class)
class SmokeInstrumentedTest {

    @Test
    fun packageNameMatches() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.byedpi.smart", context.packageName)
    }

    @Test
    fun strategiesCatalogShipsWithTheApp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val catalog = context.assets.open("proxytest_strategies.list")
            .bufferedReader().use { it.readText() }
        val strategies = catalog.lines().filter { it.isNotBlank() }
        assertTrue("expected the 57-strategy catalog", strategies.size >= 50)
    }

    @Test
    fun shortcutCommandActivityIsPrivate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        @Suppress("DEPRECATION")
        val activity = context.packageManager.getActivityInfo(ComponentName(context, ToggleActivity::class.java), 0)
        assertFalse(activity.exported)
    }

    @Test
    fun workerServesSocksAndReleasesItsPortBetweenLeases() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val port = ServerSocket(0).use { it.localPort }
        val pool = EnginePool(context, workerCount = 1, basePort = port)
        repeat(2) {
            pool.withEngine({ slot -> testConfiguration(context, "", "127.0.0.1", pool.basePortFor(slot)) }) { endpoint ->
                withContext(Dispatchers.IO) {
                    Socket().use { socket ->
                        socket.connect(endpoint, 2_000)
                        socket.soTimeout = 2_000
                        socket.getOutputStream().write(byteArrayOf(5, 1, 0))
                        assertEquals(5, socket.getInputStream().read())
                        assertEquals(0, socket.getInputStream().read())
                    }
                }
            }
        }
    }

    @Test
    fun nativeWorkerDownloadsVideoRangeWhenNetworkTestEnabled() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("mediaNetworkTest") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val port = ServerSocket(0).use { it.localPort }
        val pool = EnginePool(context, workerCount = 1, basePort = port)
        val target = ProbeTarget.throughput(32 * 1024)
        val sample = pool.withEngine({ slot -> testConfiguration(context, "", "127.0.0.1", pool.basePortFor(slot)) }) {
            SocksTlsProber().probe(target, it, 15_000)
        }
        assertTrue("media result: ${sample.errorKind}, HTTP ${sample.httpStatus}", sample.success)
        assertEquals(target.maxBodyBytes, sample.bodyBytes)
    }
}
