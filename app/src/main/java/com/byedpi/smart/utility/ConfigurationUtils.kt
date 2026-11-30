package com.byedpi.smart.utility

import android.content.Context
import com.byedpi.smart.core.ByeDpiProxyCmdPreferences
import com.byedpi.smart.data.Configuration

fun testConfiguration(context: Context, command: String, host: String, port: Int): Configuration {
    val args = ByeDpiProxyCmdPreferences(context, command, host, port).args.toList()
    val (commandHost, commandPort) = args.checkIpAndPortInArgs()
    return Configuration(args, commandHost ?: host, commandPort?.toInt() ?: port)
}
