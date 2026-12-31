package com.example.service

import android.hardware.SensorManager
import com.example.state.ScannedBleDevice
import com.example.uniden.PerfBleScanPublishPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Focused pure-JVM coverage for the Phase 2 performance/battery optimizations.
 * Timing/publication counts here are deterministic proxies for reduced wakeup and render work;
 * they are not device-measured battery impact.
 */
class PerfAndBatteryOptimizationTest {

    private fun scanDevice(
        rssi: Int = -68,
        name: String = "Uniden R8",
        likelyDetector: Boolean = true,
        bonded: Boolean = false,
        lastSeenMs: Long = 1_000L
    ): ScannedBleDevice = ScannedBleDevice(
        name = name,
        address = "AA:BB:CC:DD:EE:FF",
        rssi = rssi,
        likelyUnidenR8 = likelyDetector,
        isBonded = bonded,
        lastSeenMs = lastSeenMs
    )

    @Test
    fun `BLE scan policy publishes discovery and identity changes immediately`() {
        val previous = scanDevice()
        assertTrue(
            PerfBleScanPublishPolicy.requiresImmediatePublish(
                previous = null,
                next = previous
            )
        )
        assertTrue(
            PerfBleScanPublishPolicy.requiresImmediatePublish(
                previous = previous,
                next = previous.copy(name = "Uniden R8w")
            )
        )
        assertTrue(
            PerfBleScanPublishPolicy.requiresImmediatePublish(
                previous = previous,
                next = previous.copy(likelyUnidenR8 = false)
            )
        )
        assertTrue(
            PerfBleScanPublishPolicy.requiresImmediatePublish(
                previous = previous,
                next = previous.copy(isBonded = true)
            )
        )
    }

    @Test
    fun `BLE scan policy treats RSSI and last-seen refreshes as coalescable`() {
        val previous = scanDevice(rssi = -70, lastSeenMs = 2_000L)
        val next = previous.copy(rssi = -55, lastSeenMs = 2_010L)
        assertFalse(PerfBleScanPublishPolicy.requiresImmediatePublish(previous, next))

        val publishedAt = 10_000L
        assertEquals(
            0L,
            PerfBleScanPublishPolicy.computeCoalescedDelayMs(
                nowMs = publishedAt,
                lastPublishedAtMs = 0L
            )
        )
        assertEquals(
            500L,
            PerfBleScanPublishPolicy.computeCoalescedDelayMs(
                nowMs = publishedAt,
                lastPublishedAtMs = publishedAt
            )
        )
        assertEquals(
            250L,
            PerfBleScanPublishPolicy.computeCoalescedDelayMs(
                nowMs = publishedAt + 250L,
                lastPublishedAtMs = publishedAt
            )
        )
        assertEquals(
            0L,
            PerfBleScanPublishPolicy.computeCoalescedDelayMs(
                nowMs = publishedAt + 500L,
                lastPublishedAtMs = publishedAt
            )
        )
        assertEquals(
            0L,
            PerfBleScanPublishPolicy.computeCoalescedDelayMs(
                nowMs = publishedAt - 1L,
                lastPublishedAtMs = publishedAt
            )
        )
    }

    @Test
    fun `BLE scan publication proxy coalesces one hundred RSSI callbacks to four windowed publications`() {
        var previous: ScannedBleDevice? = null
        var publications = 0
        var pendingCoalescedPublication = false
        var lastPublishedAtMs = 0L
        val startMs = 20_000L

        // 100 advertisements at a representative 20 ms inter-arrival rate (about two seconds).
        // Before: every callback sorted and published. After: first result plus at most one list
        // publication per 500 ms window; the final pending batch is flushed when scanning stops.
        repeat(100) { index ->
            val nowMs = startMs + index * 20L
            val next = scanDevice(
                rssi = -72 + (index % 7),
                lastSeenMs = nowMs
            )
            val immediate = PerfBleScanPublishPolicy.requiresImmediatePublish(previous, next)
            val delayMs = PerfBleScanPublishPolicy.computeCoalescedDelayMs(
                nowMs = nowMs,
                lastPublishedAtMs = lastPublishedAtMs
            )
            if (immediate || delayMs == 0L) {
                publications++
                lastPublishedAtMs = nowMs
                pendingCoalescedPublication = false
            } else {
                pendingCoalescedPublication = true
            }
            previous = next
        }

        assertEquals(4, publications)
        assertTrue(pendingCoalescedPublication)
    }

    @Test
    fun `IMU rolling window matches naive mean and population variance while pruning`() {
        val window = PerfImuAccelWindow()
        val expected = mutableListOf<Pair<Long, Double>>()

        repeat(240) { index ->
            val nowMs = index * 25L
            val magnitude = 0.08 + ((index * 37) % 19) * 0.013
            window.add(nowMs, magnitude)
            window.pruneOlderThan(nowMs - ImuMotionTracker.ACCEL_WINDOW_MS)

            expected.add(nowMs to magnitude)
            val cutoff = nowMs - ImuMotionTracker.ACCEL_WINDOW_MS
            expected.removeAll { it.first < cutoff }

            assertEquals(expected.size, window.size)
            val expectedMean = expected.sumOf { it.second } / expected.size
            val expectedVariance = if (expected.size < 2) {
                0.0
            } else {
                expected.sumOf { sample ->
                    val diff = sample.second - expectedMean
                    diff * diff
                } / expected.size
            }
            assertEquals(expectedMean, window.meanMagnitude(), 1e-10)
            assertEquals(expectedVariance, window.magnitudeVariance(), 1e-10)
        }
    }

    @Test
    fun `IMU rolling window remains bounded when sensor rate exceeds capacity`() {
        val window = PerfImuAccelWindow(capacity = 16)
        repeat(100) { index ->
            window.add(timestampMs = index * 10L, magnitudeMps2 = index.toDouble())
        }
        assertEquals(16, window.size)
        val expectedMean = (84..99).average()
        assertEquals(expectedMean, window.meanMagnitude(), 1e-10)
    }

    @Test
    fun `IMU tracker exposes equivalent rolling statistics through motion snapshots`() {
        val tracker = ImuMotionTracker()
        val t0 = 50_000L
        tracker.onLinearAccelerationSample(0.10, 0.00, 0.00, nowMs = t0)
        tracker.onLinearAccelerationSample(0.20, 0.00, 0.00, nowMs = t0 + 50L)
        tracker.onLinearAccelerationSample(0.30, 0.00, 0.00, nowMs = t0 + 100L)

        val snapshot = tracker.sampleAndConsumeYaw(nowMs = t0 + 125L)
        assertTrue(snapshot.hasAccelSignal)
        val magnitudes = listOf(0.10, 0.20, 0.30)
        val mean = magnitudes.average()
        val variance = magnitudes.sumOf { value ->
            val diff = value - mean
            diff * diff
        } / magnitudes.size
        assertEquals(variance, snapshot.accelVariance, 1e-10)
    }

    @Test
    fun `telemetry pressure uses lower sensor rate than high frequency motion sensors`() {
        assertEquals(SensorManager.SENSOR_DELAY_GAME, TelemetryGaugeTracker.SENSOR_RATE)
        assertEquals(SensorManager.SENSOR_DELAY_UI, TelemetryGaugeTracker.PRESSURE_SENSOR_RATE)
        assertTrue(TelemetryGaugeTracker.PRESSURE_SENSOR_RATE != TelemetryGaugeTracker.SENSOR_RATE)
    }

    @Test
    fun `display rotation cache refreshes initially after quarter second and on clock rollback`() {
        assertFalse(
            TelemetryGaugeTracker.shouldRefreshDisplayRotation(
                lastLookupMs = 10_000L,
                nowMs = 10_249L,
                hasCachedValue = true
            )
        )
        assertTrue(
            TelemetryGaugeTracker.shouldRefreshDisplayRotation(
                lastLookupMs = 10_000L,
                nowMs = 10_250L,
                hasCachedValue = true
            )
        )
        assertTrue(
            TelemetryGaugeTracker.shouldRefreshDisplayRotation(
                lastLookupMs = 10_000L,
                nowMs = 9_999L,
                hasCachedValue = true
            )
        )
        assertTrue(
            TelemetryGaugeTracker.shouldRefreshDisplayRotation(
                lastLookupMs = 0L,
                nowMs = 10_000L,
                hasCachedValue = false
            )
        )
    }
}
