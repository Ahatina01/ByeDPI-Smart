package com.byedpi.smart.adaptive

enum class NetType { WIFI, CELLULAR }

/** Snapshot of the current network used to key the tuning profile. */
data class NetInfo(
    val type: NetType,
    /** Only present when the location permission happens to be granted. */
    val ssid: String? = null,
    /** SIM operator numeric code (MCC+MNC), no dangerous permission needed. */
    val carrier: String? = null,
    val validated: Boolean = false,
) {
    val profileKey: String
        get() = when (type) {
            NetType.WIFI -> if (ssid != null) "wifi:$ssid" else "wifi"
            NetType.CELLULAR -> if (carrier != null) "cellular:$carrier" else "cellular"
        }
}

data class ProfileHistoryEntry(
    val args: String,
    val score: Int,
    val successRate: Double,
    val lastVerifiedAt: Long,
    val uses: Int,
)

/**
 * Per-network tuning profile (docs/ALGORITHM.md §Adaptation). `current` is
 * the last working configuration; `history` holds verified alternatives used
 * for fallback before a full re-optimization.
 */
data class NetworkProfile(
    val key: String,
    val type: NetType,
    val label: String,
    val currentArgs: String? = null,
    val currentScore: Int? = null,
    val currentSuccessRate: Double? = null,
    val currentVerifiedAt: Long? = null,
    val history: List<ProfileHistoryEntry> = emptyList(),
    val lastOptimizedAt: Long? = null,
    val cooldownUntil: Long? = null,
)
