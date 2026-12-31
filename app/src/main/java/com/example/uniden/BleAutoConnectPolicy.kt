package com.example.uniden

/**
 * Pure, hardware-independent policy for background radar-detector auto-connect.
 *
 * The Android transport layer owns all Bluetooth objects; this object owns the deterministic
 * eligibility, backoff, jitter, adapter-event mapping, and wake-throttling decisions so they can
 * be tested without Robolectric or a physical radio.
 */
object BleAutoConnectPolicy {
    const val RECONNECT_BASE_DELAY_MS: Long = 4_000L
    const val RECONNECT_MAX_DELAY_MS: Long = 60_000L
    const val STABLE_CONNECTION_RESET_MS: Long = 20_000L
    const val OPPORTUNISTIC_WAKE_MIN_INTERVAL_MS: Long = 90_000L
    const val COLD_START_REDISCOVERY_MAX_DELAY_MS: Long = 300_000L

    // BluetoothAdapter integer constants copied by value so this file stays pure JVM.
    const val ANDROID_BT_STATE_OFF: Int = 10
    const val ANDROID_BT_STATE_TURNING_ON: Int = 11
    const val ANDROID_BT_STATE_ON: Int = 12
    const val ANDROID_BT_STATE_TURNING_OFF: Int = 13

    private const val MIN_JITTER_MULTIPLIER_PERCENT: Int = 80
    private const val JITTER_SPREAD_PERCENT: Int = 40

    private val COLD_START_PROGRESSIVE_DELAYS_MS = longArrayOf(
        8_000L,
        12_000L,
        15_000L,
        30_000L,
        60_000L,
        120_000L,
        COLD_START_REDISCOVERY_MAX_DELAY_MS
    )

    enum class BluetoothAdapterEvent {
        TURNED_ON,
        TURNED_OFF,
        TRANSITIONING,
        UNKNOWN
    }

    enum class AutoConnectAction {
        CONNECT_OR_SCAN,
        ALREADY_ACTIVE,
        WAIT_FOR_BLUETOOTH_ON,
        BLOCKED_NO_KNOWN_DEVICE,
        BLOCKED_MANUAL_DISCONNECT,
        BLOCKED_MISSING_PERMISSIONS,
        BLOCKED_EXTERNAL_ADAPTER_ACTIVE
    }

    data class AutoConnectGate(
        val manualDisconnect: Boolean,
        val hasPermissions: Boolean,
        val adapterEnabled: Boolean,
        val hasKnownTarget: Boolean,
        val activeOrConnecting: Boolean,
        val externalAdapterActive: Boolean
    )

    fun mapBluetoothAdapterState(state: Int): BluetoothAdapterEvent = when (state) {
        ANDROID_BT_STATE_ON -> BluetoothAdapterEvent.TURNED_ON
        ANDROID_BT_STATE_OFF -> BluetoothAdapterEvent.TURNED_OFF
        ANDROID_BT_STATE_TURNING_ON,
        ANDROID_BT_STATE_TURNING_OFF -> BluetoothAdapterEvent.TRANSITIONING
        else -> BluetoothAdapterEvent.UNKNOWN
    }

    fun resolveAutoConnectAction(gate: AutoConnectGate): AutoConnectAction = when {
        gate.manualDisconnect -> AutoConnectAction.BLOCKED_MANUAL_DISCONNECT
        !gate.hasPermissions -> AutoConnectAction.BLOCKED_MISSING_PERMISSIONS
        !gate.adapterEnabled -> AutoConnectAction.WAIT_FOR_BLUETOOTH_ON
        !gate.hasKnownTarget -> AutoConnectAction.BLOCKED_NO_KNOWN_DEVICE
        gate.externalAdapterActive -> AutoConnectAction.BLOCKED_EXTERNAL_ADAPTER_ACTIVE
        gate.activeOrConnecting -> AutoConnectAction.ALREADY_ACTIVE
        else -> AutoConnectAction.CONNECT_OR_SCAN
    }

    /**
     * Exponential reconnect backoff for a link that previously existed: 4s, 8s, 16s, 32s,
     * then 60s maximum, with deterministic +/-20% jitter. The final jittered value is clamped
     * again so the maximum is a hard bound even when the jitter multiplier is positive.
     */
    fun computeReconnectDelayMs(attempt: Int, stableTargetKey: String = ""): Long {
        val clampedAttempt = attempt.coerceIn(0, 4)
        val raw = (RECONNECT_BASE_DELAY_MS shl clampedAttempt).coerceAtMost(RECONNECT_MAX_DELAY_MS)
        return applyDeterministicJitter(
            delayMs = raw,
            maxDelayMs = RECONNECT_MAX_DELAY_MS,
            stableTargetKey = stableTargetKey,
            attempt = attempt,
            salt = "reconnect"
        )
    }

    /**
     * Progressive rediscovery windows for a configured/bonded detector that has not yet been
     * found in this process. The first three values preserve the legacy cold-start behavior;
     * later attempts quickly become sparse (at most one six-second window every five minutes).
     */
    fun computeColdStartRediscoveryDelayMs(attempt: Int, stableTargetKey: String = ""): Long {
        val index = attempt.coerceIn(0, COLD_START_PROGRESSIVE_DELAYS_MS.lastIndex)
        return applyDeterministicJitter(
            delayMs = COLD_START_PROGRESSIVE_DELAYS_MS[index],
            maxDelayMs = COLD_START_REDISCOVERY_MAX_DELAY_MS,
            stableTargetKey = stableTargetKey,
            attempt = attempt,
            salt = "cold-start"
        )
    }

    fun shouldResetReconnectBackoff(stableConnectionDurationMs: Long): Boolean =
        stableConnectionDurationMs >= STABLE_CONNECTION_RESET_MS

    fun shouldHandleOpportunisticWake(
        lastWakeAtMs: Long,
        nowMs: Long,
        minIntervalMs: Long = OPPORTUNISTIC_WAKE_MIN_INTERVAL_MS
    ): Boolean {
        if (lastWakeAtMs <= 0L) return true
        if (nowMs < lastWakeAtMs) return true // clock rollback: fail open once, then rewrite the stamp
        return nowMs - lastWakeAtMs >= minIntervalMs
    }

    /**
     * Stable pseudonymous target label for diagnostics. Bluetooth MACs are user-sensitive and
     * must not be emitted by new auto-connect diagnostics.
     */
    fun redactBluetoothAddress(address: String?): String {
        val clean = address?.trim().orEmpty()
        if (clean.isEmpty()) return "bt:none"
        return "bt#" + stableHexSeed(clean, salt = "redact").takeLast(6)
    }

    private fun applyDeterministicJitter(
        delayMs: Long,
        maxDelayMs: Long,
        stableTargetKey: String,
        attempt: Int,
        salt: String
    ): Long {
        val jitterStep = (stableSeed("$stableTargetKey|$attempt", salt) % (JITTER_SPREAD_PERCENT + 1)).toInt()
        val percent = MIN_JITTER_MULTIPLIER_PERCENT + jitterStep
        val jittered = (delayMs * percent) / 100L
        return jittered.coerceIn(1_000L, maxDelayMs)
    }

    private fun stableHexSeed(value: String, salt: String): String =
        stableSeed(value, salt).toString(16).padStart(8, '0')

    private fun stableSeed(value: String, salt: String): Long {
        var hash = 0x811C9DC5L
        val input = "$salt|$value"
        for (ch in input) {
            hash = hash xor ch.code.toLong()
            hash = (hash * 0x100000001B3L) and 0xffffffffL
        }
        return hash
    }
}
