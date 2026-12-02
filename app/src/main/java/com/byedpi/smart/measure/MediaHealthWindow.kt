package com.byedpi.smart.measure

internal enum class MediaHealth { WAITING, STALE, DEGRADED, REPEATED_RANGE_OK }

internal fun mediaHealth(recent: List<Boolean>, ageMs: Long?, running: Boolean): MediaHealth = when {
    !running || recent.isEmpty() || ageMs == null -> MediaHealth.WAITING
    ageMs !in 0..180_000 -> MediaHealth.STALE
    !recent.last() -> MediaHealth.DEGRADED
    recent.size >= 3 && recent.takeLast(3).all { it } -> MediaHealth.REPEATED_RANGE_OK
    else -> MediaHealth.WAITING
}
