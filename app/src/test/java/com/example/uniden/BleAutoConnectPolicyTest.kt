package com.example.uniden

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BleAutoConnectPolicyTest {

    @Test
    fun bluetoothAdapterStateMappingCoversOnOffTransitionsAndUnknown() {
        assertEquals(
            BleAutoConnectPolicy.BluetoothAdapterEvent.TURNED_ON,
            BleAutoConnectPolicy.mapBluetoothAdapterState(BleAutoConnectPolicy.ANDROID_BT_STATE_ON)
        )
        assertEquals(
            BleAutoConnectPolicy.BluetoothAdapterEvent.TURNED_OFF,
            BleAutoConnectPolicy.mapBluetoothAdapterState(BleAutoConnectPolicy.ANDROID_BT_STATE_OFF)
        )
        assertEquals(
            BleAutoConnectPolicy.BluetoothAdapterEvent.TRANSITIONING,
            BleAutoConnectPolicy.mapBluetoothAdapterState(BleAutoConnectPolicy.ANDROID_BT_STATE_TURNING_ON)
        )
        assertEquals(
            BleAutoConnectPolicy.BluetoothAdapterEvent.TRANSITIONING,
            BleAutoConnectPolicy.mapBluetoothAdapterState(BleAutoConnectPolicy.ANDROID_BT_STATE_TURNING_OFF)
        )
        assertEquals(
            BleAutoConnectPolicy.BluetoothAdapterEvent.UNKNOWN,
            BleAutoConnectPolicy.mapBluetoothAdapterState(-1)
        )
    }

    @Test
    fun reconnectBackoffIsProgressiveJitteredDeterministicAndHardBounded() {
        val target = "AA:BB:CC:DD:EE:01"
        val first = BleAutoConnectPolicy.computeReconnectDelayMs(0, target)
        val second = BleAutoConnectPolicy.computeReconnectDelayMs(1, target)
        val third = BleAutoConnectPolicy.computeReconnectDelayMs(2, target)
        val fourth = BleAutoConnectPolicy.computeReconnectDelayMs(3, target)
        val capped = BleAutoConnectPolicy.computeReconnectDelayMs(99, target)

        assertTrue(first in 3_200L..4_800L)
        assertTrue(second in 6_400L..9_600L)
        assertTrue(third in 12_800L..19_200L)
        assertTrue(fourth in 25_600L..38_400L)
        assertTrue(first < second)
        assertTrue(second < third)
        assertTrue(third < fourth)
        assertTrue(capped <= BleAutoConnectPolicy.RECONNECT_MAX_DELAY_MS)
        assertTrue(capped >= 48_000L)
        assertEquals(first, BleAutoConnectPolicy.computeReconnectDelayMs(0, target))
    }

    @Test
    fun coldStartRediscoveryPreservesFastEarlyRetriesThenBecomesSparse() {
        val target = "AA:BB:CC:DD:EE:02"
        assertTrue(
            BleAutoConnectPolicy.computeColdStartRediscoveryDelayMs(0, target) in 6_400L..9_600L
        )
        assertTrue(
            BleAutoConnectPolicy.computeColdStartRediscoveryDelayMs(1, target) in 9_600L..14_400L
        )
        assertTrue(
            BleAutoConnectPolicy.computeColdStartRediscoveryDelayMs(2, target) in 12_000L..18_000L
        )
        val late = BleAutoConnectPolicy.computeColdStartRediscoveryDelayMs(99, target)
        assertTrue(late <= BleAutoConnectPolicy.COLD_START_REDISCOVERY_MAX_DELAY_MS)
        assertTrue(late >= 240_000L)
    }

    @Test
    fun autoConnectGateCoversEligibilityAndPrecedence() {
        val eligible = BleAutoConnectPolicy.AutoConnectGate(
            manualDisconnect = false,
            hasPermissions = true,
            adapterEnabled = true,
            hasKnownTarget = true,
            activeOrConnecting = false,
            externalAdapterActive = false
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.CONNECT_OR_SCAN,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible)
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.BLOCKED_MANUAL_DISCONNECT,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible.copy(manualDisconnect = true))
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.BLOCKED_MISSING_PERMISSIONS,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible.copy(hasPermissions = false))
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.WAIT_FOR_BLUETOOTH_ON,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible.copy(adapterEnabled = false))
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.BLOCKED_NO_KNOWN_DEVICE,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible.copy(hasKnownTarget = false))
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.BLOCKED_EXTERNAL_ADAPTER_ACTIVE,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible.copy(externalAdapterActive = true))
        )
        assertEquals(
            BleAutoConnectPolicy.AutoConnectAction.ALREADY_ACTIVE,
            BleAutoConnectPolicy.resolveAutoConnectAction(eligible.copy(activeOrConnecting = true))
        )
    }

    @Test
    fun stableConnectionResetRequiresTwentySeconds() {
        assertFalse(
            BleAutoConnectPolicy.shouldResetReconnectBackoff(
                BleAutoConnectPolicy.STABLE_CONNECTION_RESET_MS - 1L
            )
        )
        assertTrue(
            BleAutoConnectPolicy.shouldResetReconnectBackoff(
                BleAutoConnectPolicy.STABLE_CONNECTION_RESET_MS
            )
        )
    }

    @Test
    fun opportunisticWakeThrottleSuppressesDuplicateAdvertisements() {
        val minInterval = BleAutoConnectPolicy.OPPORTUNISTIC_WAKE_MIN_INTERVAL_MS
        assertTrue(BleAutoConnectPolicy.shouldHandleOpportunisticWake(0L, 100_000L))
        assertFalse(BleAutoConnectPolicy.shouldHandleOpportunisticWake(100_000L, 100_000L + minInterval - 1L))
        assertTrue(BleAutoConnectPolicy.shouldHandleOpportunisticWake(100_000L, 100_000L + minInterval))
        assertTrue(BleAutoConnectPolicy.shouldHandleOpportunisticWake(100_000L, 50_000L))
    }

    @Test
    fun redactedBluetoothAddressIsStableAndDoesNotLeakMac() {
        val address = "AA:BB:CC:11:22:33"
        val redacted = BleAutoConnectPolicy.redactBluetoothAddress(address)
        assertTrue(redacted.startsWith("bt#"))
        assertFalse(redacted.contains("AA:BB"))
        assertFalse(redacted.contains("11:22"))
        assertEquals(redacted, BleAutoConnectPolicy.redactBluetoothAddress(address))
        assertEquals("bt:none", BleAutoConnectPolicy.redactBluetoothAddress(""))
    }
}
