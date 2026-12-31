package com.example.service

import com.example.state.AlprCamera
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DeflockAlprAlertEngineTest {

    private fun camera(id: String, lat: Double = 40.0, lng: Double = -75.0): AlprCamera =
        AlprCamera(
            id = id,
            lat = lat,
            lng = lng,
            manufacturer = "Flock Safety",
            operatorName = "Example Police"
        )

    @Test
    fun `entry edge emits once while dwelling inside radius`() {
        val tracker = DeflockAlprAlertTracker(
            perCameraCooldownMs = 5L * 60L * 1_000L,
            globalEventCooldownMs = 3_000L,
            exitHysteresisMeters = 35.0
        )
        val cam = camera("cam1")
        val cameras = listOf(cam)

        val first = tracker.evaluate(
            lat = 40.0,
            lng = -75.0001,
            cameras = cameras,
            alertsEnabled = true,
            radiusMeters = 400.0,
            nowMs = 10_000L
        )
        assertNotNull(first.activeAlert)
        assertNotNull(first.entryAlert)
        assertEquals("cam1", first.entryAlert?.camera?.id)
        assertEquals(10_000L, first.entryAlert?.enteredAtMs)

        val dwell = tracker.evaluate(
            lat = 40.0,
            lng = -75.00015,
            cameras = cameras,
            alertsEnabled = true,
            radiusMeters = 400.0,
            nowMs = 11_000L
        )
        assertNotNull(dwell.activeAlert)
        assertNull("Dwelling inside the radius must not repeatedly emit", dwell.entryAlert)
    }

    @Test
    fun `exit hysteresis and per-camera cooldown suppress immediate reentry repeat`() {
        val tracker = DeflockAlprAlertTracker(
            perCameraCooldownMs = 5L * 60L * 1_000L,
            globalEventCooldownMs = 3_000L,
            exitHysteresisMeters = 35.0
        )
        val cameras = listOf(camera("cam1"))

        tracker.evaluate(40.0, -75.0, cameras, true, 400.0, 10_000L).also {
            assertNotNull(it.entryAlert)
        }
        // ~411 m away: outside the 400 m entry radius but still within radius+35 m hysteresis.
        val stillInsideHysteresis = tracker.evaluate(40.0037, -75.0, cameras, true, 400.0, 20_000L)
        assertNotNull(stillInsideHysteresis.activeAlert)
        assertNull(stillInsideHysteresis.entryAlert)

        // ~1.1 km away: truly exits, then re-enters before the five minute camera cooldown.
        tracker.evaluate(40.01, -75.0, cameras, true, 400.0, 30_000L)
        val reentrySuppressed = tracker.evaluate(40.0, -75.0, cameras, true, 400.0, 40_000L)
        assertNotNull(reentrySuppressed.activeAlert)
        assertNull(reentrySuppressed.entryAlert)

        // After a true exit plus camera/global cooldown expiry, the next crossing emits once again.
        tracker.evaluate(40.01, -75.0, cameras, true, 400.0, 300_000L)
        val reentryAllowed = tracker.evaluate(40.0, -75.0, cameras, true, 400.0, 310_001L)
        assertNotNull(reentryAllowed.entryAlert)
        assertEquals(310_001L, reentryAllowed.entryAlert?.enteredAtMs)
    }

    @Test
    fun `disabling alerts clears active state and invalid coordinates emit nothing`() {
        val tracker = DeflockAlprAlertTracker()
        val cameras = listOf(camera("cam1"))
        assertNotNull(tracker.evaluate(40.0, -75.0, cameras, true, 400.0, 10_000L).entryAlert)

        val disabled = tracker.evaluate(40.0, -75.0, cameras, false, 400.0, 11_000L)
        assertNull(disabled.activeAlert)
        assertNull(disabled.entryAlert)

        val invalid = tracker.evaluate(Double.NaN, -75.0, cameras, true, 400.0, 12_000L)
        assertNull(invalid.activeAlert)
        assertNull(invalid.entryAlert)
    }

    @Test
    fun `global cooldown prevents dense ALPR cluster alert spam while nearest remains active`() {
        val tracker = DeflockAlprAlertTracker(
            perCameraCooldownMs = 5L * 60L * 1_000L,
            globalEventCooldownMs = 3_000L,
            exitHysteresisMeters = 35.0
        )
        val first = camera("cam1", 40.0, -75.0)
        val second = camera("cam2", 40.0001, -75.0)

        val simultaneous = tracker.evaluate(
            lat = 40.0,
            lng = -75.0,
            cameras = listOf(first, second),
            alertsEnabled = true,
            radiusMeters = 400.0,
            nowMs = 10_000L
        )
        assertNotNull(simultaneous.entryAlert)
        assertEquals("Only nearest entry should be emitted during one evaluation", "cam1", simultaneous.entryAlert?.camera?.id)

        val secondEntry = tracker.evaluate(
            lat = 40.00009,
            lng = -75.0,
            cameras = listOf(first, second),
            alertsEnabled = true,
            radiusMeters = 400.0,
            nowMs = 10_500L
        )
        assertNotNull(secondEntry.activeAlert)
        assertNull("Global cooldown should suppress a second nearby camera burst", secondEntry.entryAlert)
    }
}
