package com.example.uniden

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.service.RadarForegroundService
import com.example.state.RadarAppState

/**
 * Owns the low-power, hardware-filtered [PendingIntent] BLE scan used as an opportunistic
 * process-death/backoff complement to direct GATT reconnects. Registration is deliberately
 * bounded to known-detector addresses or detector service UUIDs; it is never an unfiltered
 * always-on scan.
 */
class BleBackgroundScanController(context: Context) {
    companion object {
        private const val SCAN_MATCH_ACTION_SUFFIX = ".BLE_AUTO_CONNECT_SCAN_MATCH"
        private const val SCAN_REQUEST_CODE = 42_081
        private const val PREFS_FILE_NAME = "radar_hud_ble_auto_connect"
        private const val KEY_LAST_WAKE_AT_MS = "last_opportunistic_wake_at_ms"
        private const val MAX_ADDRESS_FILTERS = 4
        private const val MAX_SERVICE_FILTERS = 4

        fun scanMatchAction(context: Context): String = context.packageName + SCAN_MATCH_ACTION_SUFFIX

        private fun createScanPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, BleAutoConnectScanReceiver::class.java).apply {
                action = scanMatchAction(context)
            }
            return PendingIntent.getBroadcast(
                context,
                SCAN_REQUEST_CODE,
                intent,
                // The Bluetooth stack must be allowed to fill in scan-result extras.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
        }

        internal fun buildOpportunisticScanFilters(
            preferredAddress: String,
            bondedDetectorAddresses: Set<String>,
            adapterType: AdapterType
        ): List<ScanFilter> {
            val spec = UnidenR8BleManager.resolveScanFilterSpecsForMode(
                isPassive = true,
                isScreenInteractive = false,
                preferredAddress = preferredAddress,
                bondedDetectorAddresses = bondedDetectorAddresses,
                adapterType = adapterType
            )
            val filters = mutableListOf<ScanFilter>()
            spec.deviceAddresses.sortedWith(
                compareByDescending<String> { it.equals(preferredAddress, ignoreCase = true) }.thenBy { it }
            ).take(MAX_ADDRESS_FILTERS).forEach { address ->
                runCatching {
                    filters.add(
                        ScanFilter.Builder()
                            .setDeviceAddress(address)
                            .build()
                    )
                }
            }

            // Uniden BLE MACs are stable, so exact-address filters are the most selective and
            // battery-efficient path. AUTO/V1 devices may rotate private addresses, so retain
            // service-UUID matching there and whenever no exact known address is available.
            val includeServiceFilters = spec.deviceAddresses.isEmpty() || adapterType != AdapterType.UNIDEN
            if (includeServiceFilters) {
                spec.serviceUuids.take(MAX_SERVICE_FILTERS).forEach { uuid ->
                    runCatching {
                        filters.add(
                            ScanFilter.Builder()
                                .setServiceUuid(android.os.ParcelUuid(uuid))
                                .build()
                        )
                    }
                }
            }
            return filters.distinctBy { filter ->
                filter.deviceAddress ?: filter.serviceUuid?.uuid?.toString().orEmpty()
            }
        }

        internal fun readLastWakeAtMs(context: Context): Long =
            context.applicationContext
                .getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_WAKE_AT_MS, 0L)

        internal fun writeLastWakeAtMs(context: Context, nowMs: Long) {
            context.applicationContext
                .getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_WAKE_AT_MS, nowMs)
                .apply()
        }
    }

    private data class RegistrationSignature(
        val filterKeys: List<String>,
        val adapterType: AdapterType
    )

    private val appContext = context.applicationContext ?: context
    private val bluetoothAdapter: BluetoothAdapter?
        get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var registeredSignature: RegistrationSignature? = null

    @SuppressLint("MissingPermission")
    @Synchronized
    fun syncRegistration(
        shouldBeRegistered: Boolean,
        preferredAddress: String,
        bondedDetectorAddresses: Set<String>,
        adapterType: AdapterType,
        reason: String,
        forceRestart: Boolean = false
    ) {
        if (!shouldBeRegistered ||
            !UnidenR8BleManager.hasBluetoothPermissions(appContext) ||
            bluetoothAdapter?.isEnabled != true
        ) {
            unregister(reason = reason)
            return
        }

        val scanner = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null) {
            registeredSignature = null
            return
        }
        val filters = buildOpportunisticScanFilters(
            preferredAddress = preferredAddress,
            bondedDetectorAddresses = bondedDetectorAddresses,
            adapterType = adapterType
        )
        if (filters.isEmpty()) {
            unregister(reason = "$reason:no-hardware-filters")
            return
        }

        val signature = RegistrationSignature(
            filterKeys = filters.map { it.deviceAddress ?: it.serviceUuid?.uuid?.toString().orEmpty() }.sorted(),
            adapterType = adapterType
        )
        if (!forceRestart && registeredSignature == signature) return

        val pendingIntent = createScanPendingIntent(appContext)
        val firstMatchSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_FIRST_MATCH)
            .setMatchMode(ScanSettings.MATCH_MODE_STICKY)
            .setNumOfMatches(ScanSettings.MATCH_NUM_ONE_ADVERTISEMENT)
            .build()
        val batchedFallbackSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_STICKY)
            .setNumOfMatches(ScanSettings.MATCH_NUM_ONE_ADVERTISEMENT)
            .setReportDelay(10_000L)
            .build()

        var usedFallbackBatching = false
        val startResult = runCatching {
            if (forceRestart || registeredSignature != null) {
                runCatching { scanner.stopScan(pendingIntent) }
            }
            val firstMatchResult = scanner.startScan(filters, firstMatchSettings, pendingIntent)
            if (firstMatchResult == 0) {
                0
            } else {
                usedFallbackBatching = true
                scanner.startScan(filters, batchedFallbackSettings, pendingIntent)
            }
        }
        val scanStartError = startResult.getOrNull()?.takeIf { it != 0 }
        if (startResult.isSuccess && scanStartError == null) {
            val firstRegistration = registeredSignature == null
            registeredSignature = signature
            if (firstRegistration || forceRestart) {
                BlePacketLogger.logDiagnosticEvent(
                    eventType = "BLE_BG_SCAN_REGISTERED",
                    detail = "reason=${sanitizeDiagnosticToken(reason)}, filters=${filters.size}, fallbackBatching=$usedFallbackBatching, preferred=${BleAutoConnectPolicy.redactBluetoothAddress(preferredAddress)}",
                    characteristicLabel = "BGSCAN"
                )
            }
        } else {
            registeredSignature = null
            val errorDetail = startResult.exceptionOrNull()?.javaClass?.simpleName
                ?: "scanError=$scanStartError"
            BlePacketLogger.logDiagnosticEvent(
                eventType = "BLE_BG_SCAN_REGISTER_FAILED",
                detail = "reason=${sanitizeDiagnosticToken(reason)}, error=$errorDetail",
                characteristicLabel = "BGSCAN",
                flushImmediately = true
            )
        }
    }

    @SuppressLint("MissingPermission")
    @Synchronized
    fun unregister(reason: String) {
        val hadRegistration = registeredSignature != null
        registeredSignature = null
        val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
        runCatching { scanner.stopScan(createScanPendingIntent(appContext)) }
        if (hadRegistration) {
            BlePacketLogger.logDiagnosticEvent(
                eventType = "BLE_BG_SCAN_UNREGISTERED",
                detail = "reason=${sanitizeDiagnosticToken(reason)}",
                characteristicLabel = "BGSCAN"
            )
        }
    }

    private fun sanitizeDiagnosticToken(raw: String): String =
        raw.trim().ifBlank { "unspecified" }
            .replace(Regex("[^A-Za-z0-9_.:-]"), "_")
            .take(48)
}

/**
 * Manifest target for the Bluetooth stack's batched/offloaded scan PendingIntent. The receiver is
 * intentionally small: it rate-limits duplicate advertisements, redacts radio identity in logs,
 * and nudges the existing foreground-service startup path. All GATT ownership stays in
 * [RadarForegroundService] / [UnidenR8BleManager].
 */
class BleAutoConnectScanReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BleBackgroundScanController.scanMatchAction(context)) return
        BlePacketLogger.init(context)

        val errorCode = intent.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, 0)
        if (errorCode != 0) {
            BlePacketLogger.logDiagnosticEvent(
                eventType = "BLE_BG_SCAN_ERROR",
                detail = "errorCode=$errorCode",
                characteristicLabel = "BGSCAN",
                flushImmediately = true
            )
            return
        }

        val nowMs = System.currentTimeMillis()
        val lastWakeAtMs = BleBackgroundScanController.readLastWakeAtMs(context)
        if (!BleAutoConnectPolicy.shouldHandleOpportunisticWake(lastWakeAtMs, nowMs)) {
            return
        }
        BleBackgroundScanController.writeLastWakeAtMs(context, nowMs)

        val results = extractScanResults(intent)
        val firstAddress = results.firstOrNull()?.device?.address
        BlePacketLogger.logDiagnosticEvent(
            eventType = "BLE_BG_SCAN_WAKE",
            detail = "matches=${results.size}, target=${BleAutoConnectPolicy.redactBluetoothAddress(firstAddress)}",
            characteristicLabel = "BGSCAN",
            flushImmediately = true
        )

        if (RadarAppState.userStoppedService.value) {
            BlePacketLogger.logDiagnosticEvent(
                eventType = "BLE_BG_SCAN_WAKE_SUPPRESSED",
                detail = "reason=user_stopped_service",
                characteristicLabel = "BGSCAN",
                flushImmediately = true
            )
            return
        }

        val started = RadarForegroundService.start(context.applicationContext)
        BlePacketLogger.logDiagnosticEvent(
            eventType = "BLE_BG_SCAN_SERVICE_NUDGE",
            detail = "started=$started",
            characteristicLabel = "BGSCAN",
            flushImmediately = true
        )
    }

    private fun extractScanResults(intent: Intent): List<ScanResult> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(
                BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT,
                ScanResult::class.java
            ).orEmpty()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<ScanResult>(
                BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT
            ).orEmpty()
        }
    }
}
