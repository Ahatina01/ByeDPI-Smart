package com.byedpi.smart.measure

/**
 * A single measurement target. All fields are user-configurable; the defaults
 * point at YouTube endpoints that are verified to exist.
 */
data class ProbeTarget(
    val host: String,
    val port: Int = 443,
    val path: String = "/generate_204",
    /** Expected HTTP status: 204 for reach probes, 200/206 for downloads. */
    val expectStatus: IntRange = 200..299,
    /** Maximum body bytes to read; 0 = headers only. */
    val maxBodyBytes: Long = 0L,
) {
    companion object {
        /** Primary YouTube reachability probe (verified: answers 204). */
        fun primaryReach(): ProbeTarget =
            ProbeTarget(
                host = "www.youtube.com",
                path = "/generate_204",
                expectStatus = 200..299,
                maxBodyBytes = 0L,
            )

        /** Secondary reachability probe (fallback zone). */
        fun secondaryReach(): ProbeTarget =
            ProbeTarget(
                host = "www.gstatic.com",
                path = "/generate_204",
                expectStatus = 200..299,
                maxBodyBytes = 0L,
            )

        /**
         * Throughput sample: a static image from the YouTube CDN. ~100 KB is
         * enough to estimate bitrate without wasting traffic.
         */
        fun throughput(maxBytes: Long): ProbeTarget =
            ProbeTarget(
                host = "i.ytimg.com",
                path = "/vi/dQw4w9WgXcQ/maxresdefault.jpg",
                expectStatus = 200..299,
                maxBodyBytes = maxBytes,
            )
    }
}
