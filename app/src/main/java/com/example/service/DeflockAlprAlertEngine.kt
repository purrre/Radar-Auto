package com.example.service

import com.example.state.ActiveAlprCameraAlert
import com.example.state.AlprCamera
import kotlin.math.abs

/**
 * Pure, allocation-light entry-edge ALPR proximity tracker. It emits at most one alert event when
 * the vehicle crosses into the configured radius, never re-emits continuously while dwelling inside
 * it, and suppresses rapid leave/re-enter repeats with per-camera and global cooldowns.
 */
class DeflockAlprAlertTracker(
    private val perCameraCooldownMs: Long = 5L * 60L * 1_000L,
    private val globalEventCooldownMs: Long = 3_000L,
    private val exitHysteresisMeters: Double = 35.0,
    private val maxTrackedCameraStates: Int = 256
) {
    data class Evaluation(
        val activeAlert: ActiveAlprCameraAlert? = null,
        val entryAlert: ActiveAlprCameraAlert? = null
    )

    private data class CameraState(
        var enteredAtMs: Long
    )

    private val statesByCameraId = LinkedHashMap<String, CameraState>(64, 0.75f, true)
    private val lastEmittedAtByCameraId = LinkedHashMap<String, Long>(64, 0.75f, true)
    private var lastGlobalEmissionAtMs: Long = 0L

    fun reset() {
        statesByCameraId.clear()
        lastEmittedAtByCameraId.clear()
        lastGlobalEmissionAtMs = 0L
    }

    fun evaluate(
        lat: Double,
        lng: Double,
        cameras: List<AlprCamera>,
        alertsEnabled: Boolean,
        radiusMeters: Double,
        nowMs: Long
    ): Evaluation {
        if (!alertsEnabled || !lat.isFinite() || !lng.isFinite() || abs(lat) > 90.0 || abs(lng) > 180.0) {
            reset()
            return Evaluation()
        }
        val safeRadius = radiusMeters.coerceIn(100.0, 2_500.0)
        val exitRadius = safeRadius + exitHysteresisMeters.coerceAtLeast(0.0)
        val inputIds = HashSet<String>(cameras.size)
        var nearestInside: ActiveAlprCameraAlert? = null
        var nearestEntry: ActiveAlprCameraAlert? = null
        val emittedCameraIds = ArrayList<String>(2)

        for (camera in cameras) {
            if (camera.id.isBlank() || !camera.lat.isFinite() || !camera.lng.isFinite()) continue
            inputIds.add(camera.id)
            val dist = DeflockAlprCachePolicy.haversineMeters(lat, lng, camera.lat, camera.lng)
            val existing = statesByCameraId[camera.id]
            if (existing != null) {
                if (dist > exitRadius) {
                    statesByCameraId.remove(camera.id)
                    continue
                }
                val active = ActiveAlprCameraAlert(
                    camera = camera,
                    distanceMeters = dist,
                    enteredAtMs = existing.enteredAtMs
                )
                if (nearestInside == null || dist < nearestInside.distanceMeters) {
                    nearestInside = active
                }
                continue
            }

            if (dist <= safeRadius) {
                val state = CameraState(enteredAtMs = nowMs)
                statesByCameraId[camera.id] = state
                trimStatesIfNeeded()
                val active = ActiveAlprCameraAlert(
                    camera = camera,
                    distanceMeters = dist,
                    enteredAtMs = nowMs
                )
                if (nearestInside == null || dist < nearestInside.distanceMeters) {
                    nearestInside = active
                }
                if (nearestEntry == null || dist < nearestEntry.distanceMeters) {
                    nearestEntry = active
                }
            }
        }

        // Drop states for cameras no longer present in the regional dataset.
        val iterator = statesByCameraId.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (!inputIds.contains(entry.key)) {
                iterator.remove()
            }
        }

        if (nearestEntry != null) {
            val lastCameraEmissionMs = lastEmittedAtByCameraId[nearestEntry.camera.id] ?: 0L
            val cameraCooldownElapsed = lastCameraEmissionMs <= 0L ||
                (nowMs - lastCameraEmissionMs) >= perCameraCooldownMs
            val globalCooldownElapsed = lastGlobalEmissionAtMs <= 0L ||
                (nowMs - lastGlobalEmissionAtMs) >= globalEventCooldownMs
            if (cameraCooldownElapsed && globalCooldownElapsed) {
                lastEmittedAtByCameraId[nearestEntry.camera.id] = nowMs
                trimEmissionHistoryIfNeeded()
                lastGlobalEmissionAtMs = nowMs
                emittedCameraIds.add(nearestEntry.camera.id)
            }
        }

        return Evaluation(
            activeAlert = nearestInside,
            entryAlert = nearestEntry?.takeIf { emittedCameraIds.contains(it.camera.id) }
        )
    }

    private fun trimStatesIfNeeded() {
        while (statesByCameraId.size > maxTrackedCameraStates) {
            val eldest = statesByCameraId.keys.firstOrNull() ?: break
            statesByCameraId.remove(eldest)
        }
    }

    private fun trimEmissionHistoryIfNeeded() {
        while (lastEmittedAtByCameraId.size > maxTrackedCameraStates) {
            val eldest = lastEmittedAtByCameraId.keys.firstOrNull() ?: break
            lastEmittedAtByCameraId.remove(eldest)
        }
    }
}
