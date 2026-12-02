package com.byedpi.smart.data

import java.security.MessageDigest

data class Configuration(
    val args: List<String>,
    val host: String,
    val port: Int,
    val dns: String = "",
    val ipv6: Boolean = false,
    val appListType: String = "disable",
    val apps: List<String> = emptyList(),
) {
    internal fun diagnosticDigest(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        for (value in listOf(host, port.toString(), dns, ipv6.toString(), appListType) +
            apps.sorted() + listOf("\u0001") + args) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
