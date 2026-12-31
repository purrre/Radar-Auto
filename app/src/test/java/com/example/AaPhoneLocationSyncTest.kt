package com.example

import android.location.Location
import com.example.service.LocationSpeedEnricher
import com.example.service.TelemetryGaugeTracker
import com.example.service.VehicleLocationRejectionReason
import com.example.service.VehicleLocationSource
import com.example.service.VehicleLocationSyncCoordinator
import com.example.state.CarConnectionOwner
import com.example.state.FreeDriveLocationInfo
import com.example.state.RadarAppState
import com.example.state.TelemetryGaugeState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AaPhoneLocationSyncTest {

    @Before
    fun setUp() {
        RadarAppState.resetSessionLifecycleForTest()
        RadarAppState.updateCanonicalAltitudeMsl(null)
        RadarAppState.updateFreeDriveLocationInfo(FreeDriveLocationInfo())
        RadarAppState.updateTelemetryGaugeState(TelemetryGaugeState())
    }

    @After
    fun tearDown() {
        RadarAppState.updateCanonicalAltitudeMsl(null)
        RadarAppState.updateFreeDriveLocationInfo(FreeDriveLocationInfo())
        RadarAppState.updateTelemetryGaugeState(TelemetryGaugeState())
        RadarAppState.resetSessionLifecycleForTest()
    }

    @Test
    fun `car session ownership is reference counted across session and connection monitor`() {
        RadarAppState.onCarConnected(CarConnectionOwner.ANDROID_AUTO_SESSION)
        RadarAppState.onCarConnected(CarConnectionOwner.CAR_CONNECTION_MONITOR)
        assertTrue(RadarAppState.carSessionActive.value)
        RadarAppState.confirmPassengerOverride()
        assertTrue(RadarAppState.passengerOverrideConfirmed.value)

        // A transient NOT_CONNECTED emission from the service monitor must not tear down active
        // phone/Auto lifecycle state while the real Android Auto Session is still alive.
        RadarAppState.onCarDisconnected(CarConnectionOwner.CAR_CONNECTION_MONITOR)
        assertTrue(RadarAppState.carSessionActive.value)
        assertTrue(RadarAppState.passengerOverrideConfirmed.value)
        assertEquals(
            setOf(CarConnectionOwner.ANDROID_AUTO_SESSION),
            RadarAppState.carConnectionOwnersForTest()
        )

        // Duplicate disconnects are idempotent; only the final owner release may mark inactive.
        RadarAppState.onCarDisconnected(CarConnectionOwner.CAR_CONNECTION_MONITOR)
        assertTrue(RadarAppState.carSessionActive.value)
        assertTrue(RadarAppState.passengerOverrideConfirmed.value)
        RadarAppState.onCarDisconnected(CarConnectionOwner.ANDROID_AUTO_SESSION)
        assertFalse(RadarAppState.carSessionActive.value)
        assertFalse(RadarAppState.passengerOverrideConfirmed.value)

        // Once inactive, extra disconnect callbacks remain lifecycle no-ops but preserve the
        // legacy explicit passenger-unlock boundary instead of stranding the override.
        RadarAppState.confirmPassengerOverride()
        RadarAppState.onCarDisconnected(CarConnectionOwner.CAR_CONNECTION_MONITOR)
        assertFalse(RadarAppState.carSessionActive.value)
        assertFalse(RadarAppState.passengerOverrideConfirmed.value)
    }

    @Test
    fun `location coordinator prefers car hardware while monotonically fresh and suppresses phone standby`() {
        val coordinator = VehicleLocationSyncCoordinator()
        val wallMs = 200_000L

        val firstPhone = fix(
            provider = "fused",
            lat = 41.0,
            lon = -73.0,
            elapsedMs = 9_990L,
            wallMs = wallMs,
            accuracyMeters = 8f
        )
        val phoneDecision = coordinator.ingest(
            VehicleLocationSource.PHONE_GNSS,
            firstPhone,
            nowElapsedMs = 10_000L,
            nowWallMs = wallMs
        )
        assertTrue(phoneDecision.shouldForward)
        assertEquals(VehicleLocationSource.PHONE_GNSS, phoneDecision.authoritativeSource)

        val car = fix(
            provider = "car_hardware",
            lat = 41.00001,
            lon = -73.0,
            elapsedMs = 10_090L,
            wallMs = wallMs + 100L,
            accuracyMeters = 10f
        )
        val carDecision = coordinator.ingest(
            VehicleLocationSource.CAR_HARDWARE,
            car,
            nowElapsedMs = 10_100L,
            nowWallMs = wallMs + 100L
        )
        assertTrue(carDecision.shouldForward)
        assertTrue(carDecision.sourceChanged)
        assertEquals(VehicleLocationSource.CAR_HARDWARE, carDecision.authoritativeSource)

        val standbyPhone = fix(
            provider = "fused",
            lat = 41.00002,
            lon = -73.0,
            elapsedMs = 10_190L,
            wallMs = wallMs + 200L,
            accuracyMeters = 8f
        )
        val suppressed = coordinator.ingest(
            VehicleLocationSource.PHONE_GNSS,
            standbyPhone,
            nowElapsedMs = 10_200L,
            nowWallMs = wallMs + 200L
        )
        assertTrue(suppressed.accepted)
        assertFalse(suppressed.shouldForward)
        assertEquals(VehicleLocationRejectionReason.NON_AUTHORITATIVE_SOURCE, suppressed.rejectionReason)

        // Deliberately move the wall clock backwards: source freshness must remain governed only
        // by monotonic receipt time.
        val latePhone = fix(
            provider = "fused",
            lat = 41.00003,
            lon = -73.0,
            elapsedMs = 12_290L,
            wallMs = 10L,
            accuracyMeters = 8f
        )
        val fallback = coordinator.ingest(
            VehicleLocationSource.PHONE_GNSS,
            latePhone,
            nowElapsedMs = 12_301L,
            nowWallMs = 20L
        )
        assertTrue(fallback.shouldForward)
        assertTrue(fallback.sourceChanged)
        assertEquals(VehicleLocationSource.PHONE_GNSS, fallback.authoritativeSource)
    }

    @Test
    fun `location coordinator rejects stale out-of-order and duplicate fixes`() {
        val coordinator = VehicleLocationSyncCoordinator()
        val wallMs = 200_000L

        val stale = fix(
            provider = "fused",
            lat = 41.0,
            lon = -73.0,
            elapsedMs = 7_000L,
            wallMs = wallMs - 3_000L,
            accuracyMeters = 8f
        )
        val staleDecision = coordinator.ingest(
            VehicleLocationSource.PHONE_GNSS,
            stale,
            nowElapsedMs = 10_000L,
            nowWallMs = wallMs
        )
        assertFalse(staleDecision.accepted)
        assertEquals(VehicleLocationRejectionReason.STALE_FIX, staleDecision.rejectionReason)

        val fresh = fix(
            provider = "fused",
            lat = 41.0,
            lon = -73.0,
            elapsedMs = 9_990L,
            wallMs = wallMs,
            accuracyMeters = 8f
        )
        assertTrue(
            coordinator.ingest(
                VehicleLocationSource.PHONE_GNSS,
                fresh,
                nowElapsedMs = 10_000L,
                nowWallMs = wallMs
            ).shouldForward
        )

        val outOfOrder = fix(
            provider = "fused",
            lat = 41.00001,
            lon = -73.0,
            elapsedMs = 9_980L,
            wallMs = wallMs + 100L,
            accuracyMeters = 8f
        )
        val outOfOrderDecision = coordinator.ingest(
            VehicleLocationSource.PHONE_GNSS,
            outOfOrder,
            nowElapsedMs = 10_100L,
            nowWallMs = wallMs + 100L
        )
        assertFalse(outOfOrderDecision.accepted)
        assertEquals(VehicleLocationRejectionReason.OUT_OF_ORDER_FIX, outOfOrderDecision.rejectionReason)

        // A second subscriber re-publishing the exact same fix is consumed only once.
        val duplicate = Location(fresh)
        val duplicateDecision = coordinator.ingest(
            VehicleLocationSource.PHONE_GNSS,
            duplicate,
            nowElapsedMs = 10_150L,
            nowWallMs = wallMs + 150L
        )
        assertFalse(duplicateDecision.accepted)
        assertEquals(VehicleLocationRejectionReason.DUPLICATE_FIX, duplicateDecision.rejectionReason)
    }

    @Test
    fun `speed derivation remains isolated per physical location provider`() {
        val enricher = LocationSpeedEnricher()
        val phone0 = fix("fused", 41.0, -73.0, elapsedMs = 10_000L, wallMs = 100_000L, accuracyMeters = 8f)
        val car0 = fix("car_hardware", 31.0, -90.0, elapsedMs = 10_000L, wallMs = 100_000L, accuracyMeters = 8f)
        val phone1 = fix("fused", 41.0001, -73.0, elapsedMs = 12_000L, wallMs = 102_000L, accuracyMeters = 8f)

        assertFalse(enricher.enrich(phone0).hasSpeed())
        assertFalse(enricher.enrich(car0).hasSpeed())
        val enriched = enricher.enrich(phone1)

        assertTrue(enriched.hasSpeed())
        // ~11.1 m over 2 s. If car/phone state were mixed, the derived value would be a massive
        // cross-country teleport speed or would reset and remain absent.
        assertEquals(5.55f, enriched.speed, 0.75f)
    }

    @Test
    fun `altitude filter locks accurate gps rejects spikes and smooths valid steps with monotonic time`() {
        val tracker = TelemetryGaugeTracker()
        val initial = tracker.onGpsAltitudeFix(
            hasAltitude = true,
            altitudeMeters = 100.0,
            hasAccuracy = true,
            accuracyMeters = 8.0f,
            nowMs = 500_000L,
            nowElapsedMs = 10_000L,
            speedMph = 35.0
        )
        assertTrue(initial.isAltitudeLocked)
        assertEquals(100.0, initial.currentAltitudeMeters ?: Double.NaN, 1e-6)

        val spike = tracker.onGpsAltitudeFix(
            hasAltitude = true,
            altitudeMeters = 130.0,
            hasAccuracy = true,
            accuracyMeters = 8.0f,
            nowMs = 501_000L,
            nowElapsedMs = 11_000L,
            speedMph = 35.0
        )
        assertEquals(100.0, spike.currentAltitudeMeters ?: Double.NaN, 1e-6)

        val smoothed = tracker.onGpsAltitudeFix(
            hasAltitude = true,
            altitudeMeters = 102.0,
            hasAccuracy = true,
            accuracyMeters = 8.0f,
            nowMs = 502_000L,
            nowElapsedMs = 12_000L,
            speedMph = 35.0
        )
        val smoothedAltitude = smoothed.currentAltitudeMeters ?: error("altitude missing")
        assertTrue(smoothedAltitude > 100.0)
        assertTrue(smoothedAltitude < 101.0)

        // Wall time moving backwards must not corrupt filter sequencing; monotonic elapsed time
        // controls spike windows, baro freshness, jump clamps, and publish throttling.
        val monotonicStep = tracker.onGpsAltitudeFix(
            hasAltitude = true,
            altitudeMeters = 101.5,
            hasAccuracy = true,
            accuracyMeters = 8.0f,
            nowMs = 100_000L,
            nowElapsedMs = 13_000L,
            speedMph = 35.0
        )
        assertTrue((monotonicStep.currentAltitudeMeters ?: 0.0) > smoothedAltitude - 0.2)
    }

    @Test
    fun `non authoritative telemetry state updates do not publish canonical altitude`() {
        val lockedState = TelemetryGaugeState(
            currentAltitudeMeters = 100.0,
            isAltitudeLocked = true
        )

        RadarAppState.updateTelemetryGaugeState(lockedState)
        assertNull(RadarAppState.canonicalAltitudeMslMeters.value)

        RadarAppState.updateTelemetryGaugeState(
            lockedState,
            publishCanonicalAltitude = true
        )
        assertEquals(100.0, RadarAppState.canonicalAltitudeMslMeters.value ?: Double.NaN, 1e-6)
    }

    @Test
    fun `free drive location emissions ignore timestamp-only churn while canonical altitude preserves timestamp`() {
        val initial = FreeDriveLocationInfo(
            streetName = "Main St",
            city = "New York",
            state = "NY",
            altitudeFeet = null,
            updatedAtMs = 1_000L
        )
        RadarAppState.updateFreeDriveLocationInfo(initial)
        RadarAppState.updateCanonicalAltitudeMsl(30.48)

        val canonicalSynced = RadarAppState.freeDriveLocationInfo.value
        assertEquals(100, canonicalSynced.altitudeFeet)
        assertEquals(1_000L, canonicalSynced.updatedAtMs)

        RadarAppState.updateFreeDriveLocationInfo(canonicalSynced.copy(updatedAtMs = 2_000L))
        val deduped = RadarAppState.freeDriveLocationInfo.value
        assertEquals(1_000L, deduped.updatedAtMs)
        assertTrue(RadarAppState.hasSameFreeDriveLocationContent(canonicalSynced, deduped))

        RadarAppState.updateFreeDriveLocationInfo(deduped.copy(streetName = "Broadway", updatedAtMs = 3_000L))
        assertEquals("Broadway", RadarAppState.freeDriveLocationInfo.value.streetName)
        assertEquals(3_000L, RadarAppState.freeDriveLocationInfo.value.updatedAtMs)
    }

    private fun fix(
        provider: String,
        lat: Double,
        lon: Double,
        elapsedMs: Long,
        wallMs: Long,
        accuracyMeters: Float
    ): Location {
        return Location(provider).apply {
            latitude = lat
            longitude = lon
            accuracy = accuracyMeters
            time = wallMs
            elapsedRealtimeNanos = elapsedMs * 1_000_000L
        }
    }
}

