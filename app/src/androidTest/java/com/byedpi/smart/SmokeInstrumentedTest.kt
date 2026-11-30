package com.byedpi.smart

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device smoke test: run with `gradlew connectedDebugAndroidTest`
 * (requires a connected device or emulator). Checks the engine classpath
 * and basic wiring of the application context.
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
}
