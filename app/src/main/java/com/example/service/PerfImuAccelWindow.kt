package com.example.service

/**
 * Fixed-capacity primitive sliding window for IMU acceleration magnitudes.
 *
 * The previous object-per-sample deque allocated on every sensor callback and rescanned the full
 * window to compute mean/variance. This buffer keeps the same population statistics while using
 * circular primitive arrays and O(1) rolling sums. Its 1,024 slots cover the 1.5 s IMU window at
 * sensor rates above 600 Hz, far beyond the UI-rate listener used in production.
 */
internal class PerfImuAccelWindow(val capacity: Int = 1_024) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val timestampsMs = LongArray(capacity)
    private val magnitudesMps2 = DoubleArray(capacity)
    private var startIndex: Int = 0
    private var sumMagnitude: Double = 0.0
    private var sumMagnitudeSq: Double = 0.0

    var size: Int = 0
        private set

    fun add(timestampMs: Long, magnitudeMps2: Double) {
        if (!magnitudeMps2.isFinite()) return
        val writeIndex: Int
        if (size == capacity) {
            // This should never happen at SENSOR_DELAY_UI, but overwrite the oldest sample rather
            // than allocating or growing unbounded if a device reports an unusually fast sensor rate.
            writeIndex = startIndex
            subtractOldestAt(writeIndex)
            startIndex = (startIndex + 1) % capacity
            // size remains at capacity after overwriting the oldest slot.
        } else {
            writeIndex = (startIndex + size) % capacity
            size++
        }
        timestampsMs[writeIndex] = timestampMs
        magnitudesMps2[writeIndex] = magnitudeMps2
        sumMagnitude += magnitudeMps2
        sumMagnitudeSq += magnitudeMps2 * magnitudeMps2
    }

    /** Drops samples strictly older than [cutoffMs], matching the original deque behavior. */
    fun pruneOlderThan(cutoffMs: Long) {
        while (size > 0 && timestampsMs[startIndex] < cutoffMs) {
            removeOldest()
        }
    }

    fun clear() {
        startIndex = 0
        size = 0
        sumMagnitude = 0.0
        sumMagnitudeSq = 0.0
    }

    fun meanMagnitude(): Double {
        if (size == 0) return 0.0
        return sumMagnitude / size
    }

    /** Population variance over magnitude samples, equivalent to mean squared deviation. */
    fun magnitudeVariance(): Double {
        if (size < 2) return 0.0
        val mean = meanMagnitude()
        val variance = (sumMagnitudeSq / size) - (mean * mean)
        // Rolling addition/subtraction can produce tiny negative roundoff for constant windows.
        return if (variance > 0.0) variance else 0.0
    }

    private fun removeOldest() {
        subtractOldestAt(startIndex)
        startIndex = (startIndex + 1) % capacity
        size--
    }

    private fun subtractOldestAt(index: Int) {
        val old = magnitudesMps2[index]
        sumMagnitude -= old
        sumMagnitudeSq -= old * old
    }
}
