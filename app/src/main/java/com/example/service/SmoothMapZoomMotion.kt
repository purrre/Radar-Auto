package com.example.service

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/** Integer map-canvas pan delta drained for a single frame. */
internal data class PanPixelDelta(
    val x: Int,
    val y: Int
) {
    val isZero: Boolean get() = x == 0 && y == 0
}

/**
 * Accumulates fractional pan deltas across high-frequency input callbacks and drains at most one
 * whole-pixel delta per frame while preserving the sub-pixel remainder for future frames.
 */
internal class WholePixelPanCoalescer {
    private var pendingX: Float = 0f
    private var pendingY: Float = 0f

    fun add(deltaX: Float, deltaY: Float) {
        if (!deltaX.isFinite() || !deltaY.isFinite()) return
        pendingX += deltaX
        pendingY += deltaY
    }

    fun drain(): PanPixelDelta {
        val outX = pendingX.roundToInt()
        val outY = pendingY.roundToInt()
        pendingX -= outX.toFloat()
        pendingY -= outY.toFloat()
        return PanPixelDelta(outX, outY)
    }

    fun clear() {
        pendingX = 0f
        pendingY = 0f
    }
}

internal data class SmoothZoomAnimationSample(
    val zoomLevel: Double,
    val isFinished: Boolean
)

/**
 * Pure zoom-target accumulator + retargetable ease-out animation used by Android Auto manual zoom.
 *
 * Pinch/scale callbacks are cumulative even when several arrive inside one display frame: each new
 * factor is applied to the pending target rather than to the last rendered zoom, so no input is
 * dropped by frame coalescing. Button zooms use a short retargetable ease-out interpolation and can
 * be cancelled cleanly when a newer gesture or authoritative camera update supersedes them.
 */
internal class SmoothMapZoomMotion(
    private val minZoom: Double = 3.0,
    private val animationDurationMs: Long = DEFAULT_ANIMATED_ZOOM_DURATION_MS
) {
    companion object {
        const val DEFAULT_ANIMATED_ZOOM_DURATION_MS: Long = 190L
        const val DEFAULT_MAX_ZOOM: Double = 19.0
        private const val ZOOM_EPSILON: Double = 0.0001

        internal fun easeOutCubic(progress: Float): Float {
            val clamped = progress.coerceIn(0f, 1f)
            val inverse = 1f - clamped
            return 1f - inverse * inverse * inverse
        }
    }

    private var pinchTargetZoom: Double? = null
    private var animationStartZoom: Double = 0.0
    private var animationEndZoom: Double = 0.0
    private var animationStartAtMs: Long = 0L
    private var animationActive: Boolean = false

    val hasPinchTarget: Boolean get() = pinchTargetZoom != null
    val isAnimating: Boolean get() = animationActive
    val animatedTargetZoom: Double? get() = if (animationActive) animationEndZoom else null

    private fun clampZoom(zoomLevel: Double, maxZoom: Double): Double {
        val safeMin = if (minZoom.isFinite()) minZoom else 3.0
        val safeMaxInput = if (maxZoom.isFinite()) maxZoom else DEFAULT_MAX_ZOOM
        val safeMax = maxOf(safeMin, safeMaxInput)
        val safeZoom = if (zoomLevel.isFinite()) zoomLevel else safeMin
        return safeZoom.coerceIn(safeMin, safeMax)
    }

    /** Returns the new pending pinch target, or null when the scale factor is invalid. */
    fun ingestScale(
        scaleFactor: Float,
        currentZoomLevel: Double,
        maxZoom: Double = DEFAULT_MAX_ZOOM
    ): Double? {
        if (!scaleFactor.isFinite() || scaleFactor <= 0f || scaleFactor == 1f) return null
        cancelAnimatedZoomOnly()
        val baseZoom = pinchTargetZoom ?: currentZoomLevel
        val zoomDelta = ln(scaleFactor.toDouble()) / ln(2.0)
        if (!zoomDelta.isFinite() || zoomDelta == 0.0) return null
        val nextTarget = clampZoom(baseZoom + zoomDelta, maxZoom)
        pinchTargetZoom = nextTarget
        return nextTarget
    }

    /** Consumes the coalesced pinch target for the current frame. */
    fun consumePinchTarget(): Double? {
        val target = pinchTargetZoom
        pinchTargetZoom = null
        return target
    }

    /**
     * Starts (or retargets) a short ease-out zoom animation by [zoomDelta]. Repeated button taps
     * accumulate against the previous animation target while the visual start is sampled from the
     * currently interpolated zoom, avoiding backwards jumps.
     */
    fun startAnimatedZoomBy(
        zoomDelta: Double,
        currentZoomLevel: Double,
        nowMs: Long,
        maxZoom: Double = DEFAULT_MAX_ZOOM
    ): Double? {
        if (!zoomDelta.isFinite() || zoomDelta == 0.0) return null
        pinchTargetZoom = null
        val visualStart = sampleAnimatedZoom(nowMs)?.zoomLevel
            ?: clampZoom(currentZoomLevel, maxZoom)
        val logicalBase = if (animationActive) animationEndZoom else visualStart
        val target = clampZoom(logicalBase + zoomDelta, maxZoom)
        if (abs(target - visualStart) <= ZOOM_EPSILON) {
            cancelAnimatedZoomOnly()
            return target
        }
        animationStartZoom = visualStart
        animationEndZoom = target
        animationStartAtMs = nowMs
        animationActive = animationDurationMs > 0L
        return target
    }

    /** Samples the active animation. A terminal sample completes and clears the animation state. */
    fun sampleAnimatedZoom(nowMs: Long): SmoothZoomAnimationSample? {
        if (!animationActive) return null
        if (animationDurationMs <= 0L) {
            animationActive = false
            return SmoothZoomAnimationSample(animationEndZoom, isFinished = true)
        }
        val elapsed = nowMs - animationStartAtMs
        if (elapsed <= 0L) {
            return SmoothZoomAnimationSample(animationStartZoom, isFinished = false)
        }
        if (elapsed >= animationDurationMs) {
            val terminal = animationEndZoom
            animationActive = false
            return SmoothZoomAnimationSample(terminal, isFinished = true)
        }
        val linear = (elapsed.toFloat() / animationDurationMs.toFloat()).coerceIn(0f, 1f)
        val eased = easeOutCubic(linear)
        return SmoothZoomAnimationSample(
            zoomLevel = animationStartZoom + (animationEndZoom - animationStartZoom) * eased,
            isFinished = false
        )
    }

    fun cancelAnimatedZoomOnly() {
        animationActive = false
    }

    fun cancelAll() {
        pinchTargetZoom = null
        cancelAnimatedZoomOnly()
    }
}

internal data class SmoothFlingFrame(
    val deltaX: Float,
    val deltaY: Float,
    val isFinished: Boolean
)

/**
 * Exponentially damped two-dimensional fling integrator. Each frame receives only the distance
 * travelled since the previous frame; when the motion finishes (or is discarded by the caller) no
 * further callbacks are needed, so there is no idle render loop.
 */
internal class SmoothMapFlingMotion private constructor(
    private val initialVelocityXpxPerSec: Float,
    private val initialVelocityYpxPerSec: Float,
    private val startedAtMs: Long,
    private val decayPerSecond: Float = DEFAULT_DECAY_PER_SECOND,
    private val minVelocityPxPerSec: Float = DEFAULT_MIN_VELOCITY_PX_PER_SEC,
    private val maxDurationMs: Long = DEFAULT_MAX_DURATION_MS
) {
    companion object {
        const val DEFAULT_MAX_VELOCITY_PX_PER_SEC: Float = 2_600f
        const val DEFAULT_DECAY_PER_SECOND: Float = 3.8f
        const val DEFAULT_MIN_VELOCITY_PX_PER_SEC: Float = 28f
        const val DEFAULT_MAX_DURATION_MS: Long = 950L

        fun create(
            velocityXpxPerSec: Float,
            velocityYpxPerSec: Float,
            nowMs: Long,
            maxVelocityPxPerSec: Float = DEFAULT_MAX_VELOCITY_PX_PER_SEC
        ): SmoothMapFlingMotion? {
            if (!velocityXpxPerSec.isFinite() || !velocityYpxPerSec.isFinite()) return null
            val speed = hypot(velocityXpxPerSec, velocityYpxPerSec)
            if (!speed.isFinite() || speed < DEFAULT_MIN_VELOCITY_PX_PER_SEC) return null
            val scale = if (speed > maxVelocityPxPerSec && speed > 0f) {
                maxVelocityPxPerSec / speed
            } else {
                1f
            }
            return SmoothMapFlingMotion(
                initialVelocityXpxPerSec = velocityXpxPerSec * scale,
                initialVelocityYpxPerSec = velocityYpxPerSec * scale,
                startedAtMs = nowMs
            )
        }
    }

    private var lastSampleAtMs: Long = startedAtMs

    fun sample(nowMs: Long): SmoothFlingFrame {
        if (nowMs <= lastSampleAtMs) {
            return SmoothFlingFrame(0f, 0f, isFinished = false)
        }
        val boundedNowMs = minOf(nowMs, startedAtMs + maxDurationMs)
        val boundedLastMs = minOf(lastSampleAtMs, startedAtMs + maxDurationMs)
        val t0 = (boundedLastMs - startedAtMs).coerceAtLeast(0L) / 1000f
        val t1 = (boundedNowMs - startedAtMs).coerceAtLeast(0L) / 1000f
        val decay0 = exp(-decayPerSecond * t0)
        val decay1 = exp(-decayPerSecond * t1)
        val dx = initialVelocityXpxPerSec / decayPerSecond * (decay0 - decay1)
        val dy = initialVelocityYpxPerSec / decayPerSecond * (decay0 - decay1)
        lastSampleAtMs = nowMs

        val initialSpeed = hypot(initialVelocityXpxPerSec, initialVelocityYpxPerSec)
        val terminalSpeed = initialSpeed * exp(-decayPerSecond * t1)
        val timedOut = nowMs - startedAtMs >= maxDurationMs
        val finished = timedOut || terminalSpeed <= minVelocityPxPerSec
        return SmoothFlingFrame(dx, dy, finished)
    }
}

internal data class SmoothManualCameraFrame(
    val pan: PanPixelDelta,
    val zoomLevel: Double?,
    val shouldContinue: Boolean
) {
    val hasVisualWork: Boolean get() = !pan.isZero || zoomLevel != null
}

/**
 * Frame-level owner for Android Auto manual pan/scale/fling/zoom state. Inputs are cheap and only
 * mutate small primitive state; the single scheduled frame callback drains them into at most one
 * camera pass. Cancellation is explicit and total, guaranteeing no continuous callbacks when idle.
 */
internal class SmoothMapManualCameraMotion(
    minZoom: Double = 3.0,
    animationDurationMs: Long = SmoothMapZoomMotion.DEFAULT_ANIMATED_ZOOM_DURATION_MS
) {
    private val panCoalescer = WholePixelPanCoalescer()
    private val zoomMotion = SmoothMapZoomMotion(
        minZoom = minZoom,
        animationDurationMs = animationDurationMs
    )
    private var flingMotion: SmoothMapFlingMotion? = null

    var cancellationCount: Int = 0
        private set

    val hasActiveFling: Boolean get() = flingMotion != null
    val isIdle: Boolean
        get() = flingMotion == null && !zoomMotion.isAnimating && !zoomMotion.hasPinchTarget

    fun ingestPan(deltaX: Float, deltaY: Float) {
        // A fresh drag supersedes inertial fling, but may coexist with a short zoom interpolation.
        flingMotion = null
        panCoalescer.add(deltaX, deltaY)
    }

    fun ingestScale(
        scaleFactor: Float,
        currentZoomLevel: Double,
        maxZoom: Double
    ): Double? {
        flingMotion = null
        return zoomMotion.ingestScale(
            scaleFactor = scaleFactor,
            currentZoomLevel = currentZoomLevel,
            maxZoom = maxZoom
        )
    }

    fun ingestFling(
        velocityXpxPerSec: Float,
        velocityYpxPerSec: Float,
        nowMs: Long
    ): Boolean {
        zoomMotion.cancelAll()
        val created = SmoothMapFlingMotion.create(
            velocityXpxPerSec = velocityXpxPerSec,
            velocityYpxPerSec = velocityYpxPerSec,
            nowMs = nowMs
        )
        flingMotion = created
        return created != null
    }

    fun startAnimatedZoomBy(
        zoomDelta: Double,
        currentZoomLevel: Double,
        nowMs: Long,
        maxZoom: Double
    ): Double? {
        flingMotion = null
        return zoomMotion.startAnimatedZoomBy(
            zoomDelta = zoomDelta,
            currentZoomLevel = currentZoomLevel,
            nowMs = nowMs,
            maxZoom = maxZoom
        )
    }

    fun drainFrame(nowMs: Long): SmoothManualCameraFrame {
        val activeFling = flingMotion
        if (activeFling != null) {
            val flingFrame = activeFling.sample(nowMs)
            panCoalescer.add(flingFrame.deltaX, flingFrame.deltaY)
            if (flingFrame.isFinished) {
                flingMotion = null
            }
        }
        val pan = panCoalescer.drain()
        val animatedZoom = zoomMotion.sampleAnimatedZoom(nowMs)
        val pinchZoom = zoomMotion.consumePinchTarget()
        val zoomLevel = animatedZoom?.zoomLevel ?: pinchZoom
        val shouldContinue = flingMotion != null || zoomMotion.isAnimating
        return SmoothManualCameraFrame(
            pan = pan,
            zoomLevel = zoomLevel,
            shouldContinue = shouldContinue
        )
    }

    fun clearPan() {
        panCoalescer.clear()
    }

    fun cancelAll() {
        cancellationCount++
        flingMotion = null
        panCoalescer.clear()
        zoomMotion.cancelAll()
    }
}
