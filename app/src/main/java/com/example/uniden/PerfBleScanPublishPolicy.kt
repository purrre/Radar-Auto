package com.example.uniden

import com.example.state.ScannedBleDevice

/**
 * Feature-scoped BLE scan-list publication policy for the performance/battery build.
 *
 * BLE hardware can deliver several advertisements per second per peripheral. RSSI-only updates do
 * not change discovery semantics, so they are coalesced into a short batch while new devices and
 * identity/classification changes still publish immediately.
 */
internal object PerfBleScanPublishPolicy {
    const val RSSI_PUBLISH_INTERVAL_MS: Long = 500L

    /**
     * Returns true when [next] must bypass the RSSI batching window. `lastSeenMs` is intentionally
     * ignored: it changes for every advertisement even when nothing user-visible changed.
     */
    fun requiresImmediatePublish(
        previous: ScannedBleDevice?,
        next: ScannedBleDevice
    ): Boolean {
        if (previous == null) return true
        return previous.name != next.name ||
            previous.address != next.address ||
            previous.likelyUnidenR8 != next.likelyUnidenR8 ||
            previous.isBonded != next.isBonded
    }

    /**
     * Computes the remaining delay before a coalesced RSSI-only publication. A missing, saturated,
     * or backwards clock stamp means publish without delaying.
     */
    fun computeCoalescedDelayMs(
        nowMs: Long,
        lastPublishedAtMs: Long,
        intervalMs: Long = RSSI_PUBLISH_INTERVAL_MS
    ): Long {
        if (intervalMs <= 0L || lastPublishedAtMs <= 0L) return 0L
        val elapsedMs = nowMs - lastPublishedAtMs
        if (elapsedMs < 0L || elapsedMs >= intervalMs) return 0L
        return intervalMs - elapsedMs
    }
}
