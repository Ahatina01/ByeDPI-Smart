package com.byedpi.smart.measure

import java.net.URI
import java.util.Locale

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
    val requireVideo: Boolean = false,
) {
    internal fun mediaRedirect(location: String): ProbeTarget? {
        if (!requireVideo) return null
        val url = runCatching { URI("https://$host$path").resolve(location) }.getOrNull() ?: return null
        val name = url.host?.lowercase(Locale.ROOT) ?: return null
        if (url.scheme != "https" || !name.endsWith(".googlevideo.com") ||
            url.rawUserInfo != null || url.port !in setOf(-1, 443) ||
            url.rawPath != "/videoplayback" || url.rawQuery.isNullOrEmpty()
        ) return null
        return copy(host = name, path = "${url.rawPath}?${url.rawQuery}")
    }

    internal fun acceptsMediaResponse(status: Int, headers: Map<String, String>): Boolean {
        val range = VIDEO_RANGE.matchEntire(headers["content-range"].orEmpty()) ?: return false
        val end = range.groupValues[1].toLongOrNull() ?: return false
        return status == 206 && maxBodyBytes > 0 && end >= maxBodyBytes - 1 &&
            headers["content-type"]?.startsWith("video/", ignoreCase = true) == true &&
            !headers.containsKey("transfer-encoding") &&
            (headers["content-encoding"]?.equals("identity", ignoreCase = true) != false)
    }

    companion object {
        private val VIDEO_RANGE = Regex("bytes 0-([0-9]+)/([0-9]+|\\*)")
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
         * Public Android CTS video, requested from the HTTPS Googlevideo redirector.
         */
        fun throughput(maxBytes: Long): ProbeTarget =
            ProbeTarget(
                host = "redirector.googlevideo.com",
                path = "/videoplayback?id=271de9756065677e&itag=18&source=youtube&user=android-device-test" +
                    "&sparams=ip,ipbits,expire,id,itag,source,user&ip=0.0.0.0&ipbits=0&expire=19000000000" +
                    "&signature=7DCDE3A6594D0B91A27676A3CDC3A87B149F82EA.7A83031734CB1EDCE06766B6228842F954927960&key=ik0",
                expectStatus = 206..206,
                maxBodyBytes = maxBytes,
                requireVideo = true,
            )
    }
}
