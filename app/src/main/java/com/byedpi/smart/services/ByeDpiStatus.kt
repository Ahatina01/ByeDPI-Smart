package com.byedpi.smart.services

import com.byedpi.smart.data.AppStatus
import com.byedpi.smart.data.Mode

@Volatile
var appStatus = AppStatus.Halted to Mode.VPN
    private set

fun setStatus(status: AppStatus, mode: Mode) {
    appStatus = status to mode
}
