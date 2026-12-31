package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.ln

class SmoothMapZoomMotionTest {

    @Test
    fun `pan coalescer accumulates fractional input and preserves sub pixel remainder`() {
        val coalescer = WholePixelPanCoalescer()

        coalescer.add(0.4f, -0.4f)
        val first = coalescer.drain()
        assertEquals(0, first.x)
        assertEquals(0, first.y)

        coalescer.add(0.4f, -0.4f)
        val second = coalescer.drain()
        assertEquals(1, second.x)
        assertEquals(-1, second.y)

        // The 0.8 accumulated input produced one whole pixel; the negative fractional remainder
        // stays pending instead of being dropped or double-applied.
        val third = coalescer.drain()
        assertEquals(0, third.x)
        assertEquals(0, third.y)
    }

    @Test
    fun `scale targets accumulate across events coalesced into one frame`() {
        val zoom = SmoothMapZoomMotion()
        val firstTarget = zoom.ingestScale(1.2f, currentZoomLevel = 10.0)
        assertNotNull(firstTarget)

        // Two equal scale factors before any frame drain must compose multiplicatively in zoom
        // space (+log2(1.2) twice), rather than one event being overwritten by frame coalescing.
        zoom.ingestScale(1.2f, currentZoomLevel = 10.0)
        val drained = zoom.consumePinchTarget()
        assertNotNull(drained)
        val expected = 10.0 + 2.0 * (ln(1.2) / ln(2.0))
        assertEquals(expected, drained!!, 0.000001)
        assertNull(zoom.consumePinchTarget())
    }

    @Test
    fun `scale targets clamp to max zoom without becoming NaN`() {
        val zoom = SmoothMapZoomMotion()
        val target = zoom.ingestScale(64f, currentZoomLevel = 15.0, maxZoom = 18.5)
        assertEquals(18.5, target!!, 0.000001)
        assertTrue(target.isFinite())
    }

    @Test
    fun `animated zoom interpolates ease out and terminates exactly at target`() {
        val zoom = SmoothMapZoomMotion(animationDurationMs = 190L)
        val target = zoom.startAnimatedZoomBy(
            zoomDelta = 1.0,
            currentZoomLevel = 10.0,
            nowMs = 1_000L,
            maxZoom = 19.0
        )
        assertEquals(11.0, target!!, 0.000001)
        assertTrue(zoom.isAnimating)

        val initial = zoom.sampleAnimatedZoom(1_000L)
        assertEquals(10.0, initial!!.zoomLevel, 0.000001)
        assertFalse(initial.isFinished)

        val halfway = zoom.sampleAnimatedZoom(1_095L)
        assertEquals(10.875, halfway!!.zoomLevel, 0.000001) // easeOutCubic(0.5) == 0.875
        assertFalse(halfway.isFinished)

        val terminal = zoom.sampleAnimatedZoom(1_190L)
        assertEquals(11.0, terminal!!.zoomLevel, 0.000001)
        assertTrue(terminal.isFinished)
        assertFalse(zoom.isAnimating)
        assertNull(zoom.sampleAnimatedZoom(1_200L))
    }

    @Test
    fun `rapid zoom button taps retarget forward without a backwards visual jump`() {
        val zoom = SmoothMapZoomMotion(animationDurationMs = 190L)
        zoom.startAnimatedZoomBy(1.0, currentZoomLevel = 10.0, nowMs = 1_000L, maxZoom = 19.0)
        val halfway = zoom.sampleAnimatedZoom(1_095L)
        assertEquals(10.875, halfway!!.zoomLevel, 0.000001)

        val retargeted = zoom.startAnimatedZoomBy(
            zoomDelta = 1.0,
            currentZoomLevel = halfway.zoomLevel,
            nowMs = 1_095L,
            maxZoom = 19.0
        )
        assertEquals(12.0, retargeted!!, 0.000001)
        val retargetStart = zoom.sampleAnimatedZoom(1_095L)
        assertEquals(halfway.zoomLevel, retargetStart!!.zoomLevel, 0.000001)

        val terminal = zoom.sampleAnimatedZoom(1_285L)
        assertEquals(12.0, terminal!!.zoomLevel, 0.000001)
        assertTrue(terminal.isFinished)
    }

    @Test
    fun `fling integration produces positive decaying frame deltas and then finishes`() {
        val fling = SmoothMapFlingMotion.create(
            velocityXpxPerSec = 1_000f,
            velocityYpxPerSec = 0f,
            nowMs = 0L
        )
        assertNotNull(fling)

        val first = fling!!.sample(16L)
        val second = fling.sample(32L)
        assertTrue(first.deltaX > 0f)
        assertTrue(second.deltaX > 0f)
        assertTrue(second.deltaX < first.deltaX)
        assertEquals(0f, first.deltaY, 0.0001f)
        assertFalse(first.isFinished)

        var finished = false
        var nowMs = 32L
        while (nowMs <= 1_100L && !finished) {
            nowMs += 16L
            finished = fling.sample(nowMs).isFinished
        }
        assertTrue(finished)
    }

    @Test
    fun `manual motion drain combines pinch zoom into one frame and then goes idle`() {
        val motion = SmoothMapManualCameraMotion()
        motion.ingestScale(1.2f, currentZoomLevel = 10.0, maxZoom = 19.0)
        motion.ingestScale(1.2f, currentZoomLevel = 10.0, maxZoom = 19.0)

        val frame = motion.drainFrame(16L)
        assertNotNull(frame.zoomLevel)
        assertTrue(frame.pan.isZero)
        assertFalse(frame.shouldContinue)
        assertTrue(frame.hasVisualWork)

        val empty = motion.drainFrame(32L)
        assertNull(empty.zoomLevel)
        assertFalse(empty.shouldContinue)
        assertFalse(empty.hasVisualWork)
        assertTrue(motion.isIdle)
    }

    @Test
    fun `manual motion cancellation clears pan zoom fling and all future frame work`() {
        val motion = SmoothMapManualCameraMotion()
        motion.ingestPan(12f, 8f)
        motion.ingestScale(1.4f, currentZoomLevel = 10.0, maxZoom = 19.0)
        assertTrue(motion.ingestFling(900f, 300f, nowMs = 0L))
        assertFalse(motion.isIdle)

        motion.cancelAll()
        assertEquals(1, motion.cancellationCount)
        assertTrue(motion.isIdle)

        val frame = motion.drainFrame(16L)
        assertTrue(frame.pan.isZero)
        assertNull(frame.zoomLevel)
        assertFalse(frame.shouldContinue)
        assertFalse(frame.hasVisualWork)
    }

    @Test
    fun `new drag supersedes active fling without applying stale inertial movement`() {
        val motion = SmoothMapManualCameraMotion()
        assertTrue(motion.ingestFling(1_000f, 0f, nowMs = 0L))
        assertTrue(motion.hasActiveFling)

        motion.ingestPan(5f, 2f)
        assertFalse(motion.hasActiveFling)
        val frame = motion.drainFrame(16L)
        assertEquals(5, frame.pan.x)
        assertEquals(2, frame.pan.y)
        assertFalse(frame.shouldContinue)
    }

    @Test
    fun `new pinch target supersedes animated zoom interpolation`() {
        val motion = SmoothMapManualCameraMotion()
        motion.startAnimatedZoomBy(1.0, currentZoomLevel = 10.0, nowMs = 0L, maxZoom = 19.0)
        val pinchTarget = motion.ingestScale(1.2f, currentZoomLevel = 10.0, maxZoom = 19.0)
        assertNotNull(pinchTarget)

        val frame = motion.drainFrame(16L)
        assertEquals(pinchTarget!!, frame.zoomLevel!!, 0.000001)
        assertFalse(frame.shouldContinue)
    }

    @Test
    fun `invalid scale and fling input are rejected safely`() {
        val motion = SmoothMapManualCameraMotion()
        assertNull(motion.ingestScale(Float.NaN, currentZoomLevel = 10.0, maxZoom = 19.0))
        assertNull(motion.ingestScale(0f, currentZoomLevel = 10.0, maxZoom = 19.0))
        assertFalse(motion.ingestFling(Float.NaN, 100f, nowMs = 0L))
        assertFalse(motion.ingestFling(1f, 1f, nowMs = 0L))
        assertTrue(motion.isIdle)
    }

    private fun assertEquals(expected: Double, actual: Double, delta: Double) {
        assertTrue(
            "expected <$expected> but was <$actual>",
            abs(expected - actual) <= delta
        )
    }
}
