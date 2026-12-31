package com.example.maps

import android.content.Context
import android.os.Handler
import android.util.AttributeSet
import android.view.View
import org.metalev.multitouch.controller.MultiTouchController
import org.osmdroid.tileprovider.MapTileProviderBase
import org.osmdroid.views.MapView

/**
 * osmdroid [MapView] with frame-paced input application for phone multitouch gestures.
 *
 * osmdroid's stock pinch path mutates zoom/rescales the tile cache for every raw input event, and
 * its scroll path immediately invalidates for every raw move event. Dense touch streams can deliver
 * several such events inside a single vsync, causing expensive tile work that can never be seen.
 * This subclass retains only the newest pinch state and the sum of scroll deltas, then applies each
 * once via [postOnAnimation]. Callbacks are one-shot input responses (never an idle render loop)
 * and are removed when the view becomes invisible or detached.
 */
open class FramePacedOsmMapView @JvmOverloads constructor(
    context: Context,
    tileProvider: MapTileProviderBase? = null,
    tileRequestCompleteHandler: Handler? = null,
    attrs: AttributeSet? = null
) : MapView(context, tileProvider, tileRequestCompleteHandler, attrs) {

    private var pendingScrollX: Int = 0
    private var pendingScrollY: Int = 0
    private var isScrollFrameScheduled: Boolean = false

    private var pendingPinchX: Float = 0f
    private var pendingPinchY: Float = 0f
    private var pendingPinchScale: Float = 1f
    private var hasPendingPinchScale: Boolean = false
    private var isPinchFrameScheduled: Boolean = false

    private val scrollFrameRunnable = Runnable {
        isScrollFrameScheduled = false
        val dx = pendingScrollX
        val dy = pendingScrollY
        pendingScrollX = 0
        pendingScrollY = 0
        if (dx != 0 || dy != 0) {
            dispatchScrollImmediately(dx, dy)
        }
    }

    private val pinchFrameRunnable = Runnable {
        isPinchFrameScheduled = false
        applyPendingPinchScale()
    }

    private fun dispatchScrollImmediately(dx: Int, dy: Int) {
        super.scrollBy(dx, dy)
    }

    /** Immediate escape hatch for controllers that already perform their own frame pacing. */
    fun scrollByImmediately(dx: Int, dy: Int) {
        if (dx != 0 || dy != 0) {
            dispatchScrollImmediately(dx, dy)
        }
    }

    override fun scrollBy(x: Int, y: Int) {
        if (x == 0 && y == 0) return
        pendingScrollX += x
        pendingScrollY += y
        scheduleScrollFrame()
    }

    private fun scheduleScrollFrame() {
        if (isScrollFrameScheduled) return
        isScrollFrameScheduled = true
        postOnAnimation(scrollFrameRunnable)
    }

    override fun setPositionAndScale(
        obj: Any?,
        newObjPosAndScale: MultiTouchController.PositionAndScale?,
        touchPoint: MultiTouchController.PointInfo?
    ): Boolean {
        val posAndScale = newObjPosAndScale ?: return false
        pendingPinchX = posAndScale.xOff
        pendingPinchY = posAndScale.yOff
        pendingPinchScale = posAndScale.scale
        hasPendingPinchScale = true
        if (!isPinchFrameScheduled) {
            isPinchFrameScheduled = true
            postOnAnimation(pinchFrameRunnable)
        }
        return true
    }

    override fun selectObject(obj: Any?, touchPoint: MultiTouchController.PointInfo?) {
        // Do not strand the final pinch delta in a queued callback when the gesture ends.
        flushPendingPinchScale()
        super.selectObject(obj, touchPoint)
    }

    private fun applyPendingPinchScale() {
        if (!hasPendingPinchScale) return
        hasPendingPinchScale = false
        setMultiTouchScaleCurrentPoint(pendingPinchX, pendingPinchY)
        setMultiTouchScale(pendingPinchScale)
        requestLayout()
        invalidate()
    }

    fun flushPendingPinchScale() {
        removeCallbacks(pinchFrameRunnable)
        isPinchFrameScheduled = false
        applyPendingPinchScale()
    }

    fun cancelFramePacedInput() {
        pendingScrollX = 0
        pendingScrollY = 0
        hasPendingPinchScale = false
        isScrollFrameScheduled = false
        isPinchFrameScheduled = false
        removeCallbacks(scrollFrameRunnable)
        removeCallbacks(pinchFrameRunnable)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != View.VISIBLE) {
            cancelFramePacedInput()
        }
        super.onWindowVisibilityChanged(visibility)
    }

    override fun onDetachedFromWindow() {
        cancelFramePacedInput()
        super.onDetachedFromWindow()
    }
}
