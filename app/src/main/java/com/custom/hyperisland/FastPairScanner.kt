package com.custom.hyperisland

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Offline BLE scanner targeting Fast Pair Service UUID 0xFE2C (BLUETOOTH_SCAN with neverForLocation).
 * Parses local L/R/Case battery frames for bonded devices and surfaces nearby unbonded headsets
 * (RSSI > -65 dBm) mapped against the bundled assets/fast_pair_models.json dictionary.
 */
class FastPairScanner(
    private val context: Context,
    private val onNearbyUnbondedFound: (device: BluetoothDevice, modelName: String, rssi: Int) -> Unit
) {

    private val fastPairUuid: ParcelUuid =
        ParcelUuid.fromString("0000FE2C-0000-1000-8000-00805F9B34FB")

    private val modelDictionary: Map<String, String> by lazy { loadModelDictionary() }
    private val lastSeenCooldown = ConcurrentHashMap<String, Long>()
    private var scanner: BluetoothLeScanner? = null
    private var isScanning = false

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val record = result.scanRecord ?: return
            val serviceData = record.getServiceData(fastPairUuid) ?: return

            // Always try extracting L/R/Case SoC frames if present (works offline for bonded TWS too)
            BluetoothBatteryResolver.parseFastPairServiceData(device.address, serviceData)

            if (result.rssi <= RSSI_THRESHOLD_DBM) return
            if (!hasConnectPermission()) return
            if (device.bondState == BluetoothDevice.BOND_BONDED) return

            val now = System.currentTimeMillis()
            val lastSeen = lastSeenCooldown[device.address] ?: 0L
            if (now - lastSeen < COOLDOWN_MS) return
            lastSeenCooldown[device.address] = now

            val modelName = resolveModelName(serviceData, device.name)
            onNearbyUnbondedFound(device, modelName, result.rssi)
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (isScanning) return
        if (!hasScanPermission()) return

        val btManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter: BluetoothAdapter = btManager.adapter ?: return
        if (!adapter.isEnabled) return

        val leScanner = adapter.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder()
            .setServiceUuid(fastPairUuid)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()

        try {
            leScanner.startScan(listOf(filter), settings, scanCallback)
            scanner = leScanner
            isScanning = true
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!isScanning) return
        if (hasScanPermission()) {
            try {
                scanner?.stopScan(scanCallback)
            } catch (_: Exception) {
            }
        }
        isScanning = false
        scanner = null
    }

    private fun resolveModelName(serviceData: ByteArray, fallbackName: String?): String {
        if (serviceData.size >= 3) {
            val modelIdHex = "%02X%02X%02X".format(
                serviceData[0].toInt() and 0xFF,
                serviceData[1].toInt() and 0xFF,
                serviceData[2].toInt() and 0xFF
            )
            modelDictionary[modelIdHex]?.let { return it }
        }
        return fallbackName?.takeIf { it.isNotBlank() } ?: "Nearby Wireless Buds"
    }

    private fun loadModelDictionary(): Map<String, String> {
        return try {
            val jsonText = context.assets.open("fast_pair_models.json")
                .bufferedReader()
                .use { it.readText() }
            val jsonObj = JSONObject(jsonText)
            val map = mutableMapOf<String, String>()
            val keys = jsonObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key.uppercase()] = jsonObj.getString(key)
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    companion object {
        private const val RSSI_THRESHOLD_DBM = -65
        private const val COOLDOWN_MS = 30_000L
    }
}
