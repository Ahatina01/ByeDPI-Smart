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
    const val EXTRA_ERROR = "error"
    const val EXTRA_HTTP_STATUS = "http_status"
    const val EXTRA_BODY_BYTES = "body_bytes"
    const val EXTRA_PHASE = "phase"
    const val EXTRA_HOPS = "hops"
    const val EXTRA_SESSION = "session"
    const val EXTRA_SAMPLE_ELAPSED = "sample_elapsed"
    const val EXTRA_CONFIG_DIGEST = "config_digest"
}
