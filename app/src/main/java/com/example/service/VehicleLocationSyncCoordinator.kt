package com.example.service

import android.location.Location
import android.os.SystemClock
import kotlin.math.abs

/** Physical/functional producer of a location fix entering the foreground service. */
internal enum class VehicleLocationSource {
    PHONE_GNSS,
    CAR_HARDWARE
}

internal enum class VehicleLocationRejectionReason {
    INVALID_COORDINATES,
    STALE_FIX,
    OUT_OF_ORDER_FIX,
    DUPLICATE_FIX,
    DEGRADED_CAR_ACCURACY,
    NON_AUTHORITATIVE_SOURCE
}

internal data class VehicleLocationArbitrationDecision(
    val accepted: Boolean,
    val shouldForward: Boolean,
    val authoritativeSource: VehicleLocationSource,
    val sourceChanged: Boolean,
    val rejectionReason: VehicleLocationRejectionReason? = null
)

/**
 * Serializes the two live vehicle-location streams before they enter navigation, smoothing,
 * dead-reckoning, and altitude fusion.
 *
 * Important properties:
 * - CAR_HARDWARE remains the preferred stream only while healthy fixes are fresh for
 *   [carFreshnessWindowMs] in monotonic time.
 * - PHONE_GNSS is always tracked as a hot standby, but is suppressed only while car hardware is
 *   freshly authoritative. When that monotonic freshness expires the next phone fix is forwarded
 *   immediately without waiting for a car callback that may never come.
 * - Fix ordering uses `Location.elapsedRealtimeNanos` whenever available, falling back to the
 *   location's wall-clock fix time only when no monotonic timestamp exists.
 * - Receipt freshness uses [SystemClock.elapsedRealtime], never `System.currentTimeMillis`, so
 *   NTP/user clock jumps cannot flap source ownership.
 * - Exact repeated fixes are consumed once. This makes duplicate session/listener delivery benign
 *   and prevents two Android Auto subscribers from feeding the same timestamp into the smoothing
 *   pipeline twice.
 *
 * The class has no Android framework callbacks and owns no listener registration. It is the single
 * serialization/decision point used by the service's already-centralized phone-location listener
 * and by the Android Auto car-hardware bridge callback.
 */
internal class VehicleLocationSyncCoordinator(
    private val carFreshnessWindowMs: Long = RadarForegroundService.CAR_LOC_EXCLUSIVE_FRESHNESS_MS,
    private val maxCarAccuracyMeters: Float = RadarForegroundService.CAR_HARDWARE_LOCATION_MAX_ACCURACY_METERS,
    private val staleFixRejectionMs: Long = 2_500L,
    private val untimestampedDuplicateWindowMs: Long = 350L
) {
    private data class AcceptedFix(
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Float?,
        val fixElapsedRealtimeNanos: Long,
        val fixWallTimeMs: Long,
        val receivedElapsedMs: Long
    )

    private var authoritativeSource: VehicleLocationSource = VehicleLocationSource.PHONE_GNSS
    private var lastPhoneFix: AcceptedFix? = null
    private var lastCarFix: AcceptedFix? = null

    @Synchronized
    fun ingest(
        source: VehicleLocationSource,
        location: Location,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        nowWallMs: Long = System.currentTimeMillis()
    ): VehicleLocationArbitrationDecision {
        val validation = validateAndBuildFix(
            source = source,
            location = location,
            nowElapsedMs = nowElapsedMs,
            nowWallMs = nowWallMs
        )
        val acceptedFix = validation.first
        if (acceptedFix != null) {
            recordAcceptedFix(source, acceptedFix)
        }

        val previousAuthoritative = authoritativeSource
        val nextAuthoritative = if (isCarHardwareFreshLocked(nowElapsedMs)) {
            VehicleLocationSource.CAR_HARDWARE
        } else {
            VehicleLocationSource.PHONE_GNSS
        }
        authoritativeSource = nextAuthoritative
        val sourceChanged = previousAuthoritative != nextAuthoritative

        if (acceptedFix == null) {
            return VehicleLocationArbitrationDecision(
                accepted = false,
                shouldForward = false,
                authoritativeSource = nextAuthoritative,
                sourceChanged = sourceChanged,
                rejectionReason = validation.second
            )
        }

        if (source != nextAuthoritative) {
            return VehicleLocationArbitrationDecision(
                accepted = true,
                shouldForward = false,
                authoritativeSource = nextAuthoritative,
                sourceChanged = sourceChanged,
                rejectionReason = VehicleLocationRejectionReason.NON_AUTHORITATIVE_SOURCE
            )
        }

        return VehicleLocationArbitrationDecision(
            accepted = true,
            shouldForward = true,
            authoritativeSource = nextAuthoritative,
            sourceChanged = sourceChanged
        )
    }

    /** Drops all freshness state for a detached/unregistered stream. */
    @Synchronized
    fun onSourceDetached(source: VehicleLocationSource) {
        when (source) {
            VehicleLocationSource.PHONE_GNSS -> lastPhoneFix = null
            VehicleLocationSource.CAR_HARDWARE -> lastCarFix = null
        }
        if (authoritativeSource == source) {
            authoritativeSource = VehicleLocationSource.PHONE_GNSS
        }
    }

    @Synchronized
    fun reset() {
        authoritativeSource = VehicleLocationSource.PHONE_GNSS
        lastPhoneFix = null
        lastCarFix = null
    }

    @Synchronized
    fun currentAuthoritativeSource(nowElapsedMs: Long = SystemClock.elapsedRealtime()): VehicleLocationSource {
        val next = if (isCarHardwareFreshLocked(nowElapsedMs)) {
            VehicleLocationSource.CAR_HARDWARE
        } else {
            VehicleLocationSource.PHONE_GNSS
        }
        authoritativeSource = next
        return next
    }

    private fun isCarHardwareFreshLocked(nowElapsedMs: Long): Boolean {
        val fix = lastCarFix ?: return false
        val ageMs = nowElapsedMs - fix.receivedElapsedMs
        if (ageMs !in 0L..carFreshnessWindowMs) return false
        val accuracy = fix.accuracyMeters ?: return true
        return accuracy.isFinite() && accuracy <= maxCarAccuracyMeters
    }

    private fun recordAcceptedFix(source: VehicleLocationSource, fix: AcceptedFix) {
        when (source) {
            VehicleLocationSource.PHONE_GNSS -> lastPhoneFix = fix
            VehicleLocationSource.CAR_HARDWARE -> lastCarFix = fix
        }
    }

    private fun validateAndBuildFix(
        source: VehicleLocationSource,
        location: Location,
        nowElapsedMs: Long,
        nowWallMs: Long
    ): Pair<AcceptedFix?, VehicleLocationRejectionReason?> {
        if (!location.latitude.isFinite() || !location.longitude.isFinite() ||
            abs(location.latitude) > 90.0 || abs(location.longitude) > 180.0
        ) {
            return null to VehicleLocationRejectionReason.INVALID_COORDINATES
        }

        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        if (source == VehicleLocationSource.CAR_HARDWARE &&
            accuracy != null &&
            (!accuracy.isFinite() || accuracy > maxCarAccuracyMeters)
        ) {
            return null to VehicleLocationRejectionReason.DEGRADED_CAR_ACCURACY
        }

        val fixElapsedNanos = runCatching { location.elapsedRealtimeNanos }.getOrDefault(0L)
        val fixWallTimeMs = location.time
        val nowElapsedNanos = nowElapsedMs * NANOS_PER_MILLI
        if (fixElapsedNanos > 0L) {
            val ageNanos = nowElapsedNanos - fixElapsedNanos
            if (ageNanos > staleFixRejectionMs * NANOS_PER_MILLI ||
                ageNanos < -FUTURE_FIX_TOLERANCE_MS * NANOS_PER_MILLI
            ) {
                return null to VehicleLocationRejectionReason.STALE_FIX
            }
        } else if (fixWallTimeMs > 0L) {
            val ageMs = nowWallMs - fixWallTimeMs
            if (ageMs > staleFixRejectionMs || ageMs < -FUTURE_FIX_TOLERANCE_MS) {
                return null to VehicleLocationRejectionReason.STALE_FIX
            }
        }

        fun buildFix(): AcceptedFix = AcceptedFix(
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = accuracy,
            fixElapsedRealtimeNanos = fixElapsedNanos,
            fixWallTimeMs = fixWallTimeMs,
            receivedElapsedMs = nowElapsedMs
        )

        val previous = when (source) {
            VehicleLocationSource.PHONE_GNSS -> lastPhoneFix
            VehicleLocationSource.CAR_HARDWARE -> lastCarFix
        }
        if (previous != null) {
            val ordering = compareFixOrder(previous, fixElapsedNanos, fixWallTimeMs)
            val isDuplicate = when {
                ordering == 0 -> true
                ordering == null -> isUntimestampedDuplicate(previous, location, nowElapsedMs)
                else -> false
            }
            if (ordering != null && ordering < 0) {
                return null to VehicleLocationRejectionReason.OUT_OF_ORDER_FIX
            }
            if (isDuplicate) {
                // A repeated callback still proves that the producing stream is alive, especially
                // for stationary CAR_LOC hardware fixes with no monotonic fix timestamp. Refresh
                // source liveness while suppressing the duplicate payload exactly once.
                recordAcceptedFix(source, buildFix())
                return null to VehicleLocationRejectionReason.DUPLICATE_FIX
            }
        }

        return buildFix() to null
    }

    /**
     * Returns positive for a newer fix, zero for the exact same fix timestamp, negative for an
     * out-of-order fix, and null when neither side has a usable fix timestamp.
     */
    private fun compareFixOrder(
        previous: AcceptedFix,
        nextElapsedRealtimeNanos: Long,
        nextWallTimeMs: Long
    ): Int? {
        if (previous.fixElapsedRealtimeNanos > 0L && nextElapsedRealtimeNanos > 0L) {
            return nextElapsedRealtimeNanos.compareTo(previous.fixElapsedRealtimeNanos)
        }
        if (previous.fixWallTimeMs > 0L && nextWallTimeMs > 0L) {
            return nextWallTimeMs.compareTo(previous.fixWallTimeMs)
        }
        return null
    }

    private fun isUntimestampedDuplicate(
        previous: AcceptedFix,
        location: Location,
        nowElapsedMs: Long
    ): Boolean {
        if (nowElapsedMs - previous.receivedElapsedMs !in 0L..untimestampedDuplicateWindowMs) return false
        return abs(location.latitude - previous.latitude) <= UNTIMESTAMPED_DUPLICATE_COORDINATE_EPS &&
            abs(location.longitude - previous.longitude) <= UNTIMESTAMPED_DUPLICATE_COORDINATE_EPS
    }

    companion object {
        private const val NANOS_PER_MILLI: Long = 1_000_000L
        private const val FUTURE_FIX_TOLERANCE_MS: Long = 1_000L
        private const val UNTIMESTAMPED_DUPLICATE_COORDINATE_EPS: Double = 1e-9
    }
}
