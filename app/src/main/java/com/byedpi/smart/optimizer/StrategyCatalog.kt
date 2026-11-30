package com.byedpi.smart.optimizer

import android.content.Context

/**
 * Catalog of the 57 predefined ByeDPI strategies inherited from ByeByeDPI
 * (`assets/proxytest_strategies.list`). `{sni}` placeholders are substituted
 * with the configured fake SNI value.
 */
object StrategyCatalog {
    const val ASSET = "proxytest_strategies.list"
    const val SNI_PLACEHOLDER = "{sni}"

    fun load(context: Context, sni: String): List<String> {
        val content = context.assets.open(ASSET).bufferedReader().use { it.readText() }
        return content.replace(SNI_PLACEHOLDER, "\"$sni\"")
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }
}
