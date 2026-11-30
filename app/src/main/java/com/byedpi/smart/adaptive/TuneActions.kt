package com.byedpi.smart.adaptive

import com.byedpi.smart.BuildConfig

/** Broadcast actions between the VPN engine process and the main process. */
object TuneActions {
    /** Regular health sample; consumed by registered receivers only. */
    const val HEALTH_SAMPLE_ACTION = "${BuildConfig.APPLICATION_ID}.HEALTH_SAMPLE"

    /** Degradation detected; wakes the main process via TuneReceiver. */
    const val HEALTH_DEGRADE_ACTION = "${BuildConfig.APPLICATION_ID}.HEALTH_DEGRADE"

    const val EXTRA_OK = "ok"
    const val EXTRA_TTFB = "ttfb"
    const val EXTRA_KBPS = "kbps"
    const val EXTRA_AT = "at"
    const val EXTRA_REASON = "reason"
}
