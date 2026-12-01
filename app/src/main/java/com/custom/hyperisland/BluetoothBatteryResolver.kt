package com.custom.hyperisland

import java.util.concurrent.ConcurrentHashMap

/**
 * Offline battery & SoC resolver for Bluetooth headsets (including CMF Buds L / R / Case).
 * Aggregates data from ACTION_BATTERY_LEVEL_CHANGED, HFP vendor AT events (+IPHONEACCEV),
 * and Fast Pair 0xFE2C local BLE battery frames.
 */
object BluetoothBatteryResolver {

    data class BatteryInfo(
        val overall: Int? = null,
        val left: Int? = null,
        val right: Int? = null,
        val case: Int? = null,
        val isLeftCharging: Boolean = false,
        val isRightCharging: Boolean = false,
        val isCaseCharging: Boolean = false,
        val updatedAt: Long = System.currentTimeMillis()
    )

    private val cache = ConcurrentHashMap<String, BatteryInfo>()

    fun updateOverall(macAddress: String?, level: Int) {
        if (macAddress.isNullOrBlank() || level !in 0..100) return
        val key = macAddress.uppercase()
        val prev = cache[key] ?: BatteryInfo()
        cache[key] = prev.copy(
            overall = level,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun updateTwsCells(
        macAddress: String?,
        left: Int?,
        right: Int?,
        case: Int?,
        leftCharging: Boolean = false,
        rightCharging: Boolean = false,
        caseCharging: Boolean = false
    ) {
        if (macAddress.isNullOrBlank()) return
        val key = macAddress.uppercase()
        val prev = cache[key] ?: BatteryInfo()
        cache[key] = prev.copy(
            left = left?.takeIf { it in 0..100 } ?: prev.left,
            right = right?.takeIf { it in 0..100 } ?: prev.right,
            case = case?.takeIf { it in 0..100 } ?: prev.case,
            isLeftCharging = leftCharging,
            isRightCharging = rightCharging,
            isCaseCharging = caseCharging,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun parseVendorAtEvent(macAddress: String?, command: String?, args: Array<Any>?) {
        if (macAddress.isNullOrBlank() || command == null || args == null) return
        if (!command.contains("IPHONEACCEV", ignoreCase = true)) return

        // Format: [count, key1, val1, key2, val2, ...] where key == 1 is battery (0..9)
        if (args.size < 3) return
        var i = 1
        while (i + 1 < args.size) {
            val key = (args[i] as? Number)?.toInt()
            val value = (args[i + 1] as? Number)?.toInt()
            if (key == 1 && value != null && value in 0..9) {
                updateOverall(macAddress, (value + 1) * 10)
                return
            }
            i += 2
        }
    }

    /**
     * Parses Fast Pair 0xFE2C BLE Service Data for local L / R / Case battery frames
     * (LTV header 0x33 or 0x34 followed by 3 bytes: Left, Right, Case).
     */
    fun parseFastPairServiceData(macAddress: String?, serviceData: ByteArray) {
        if (macAddress.isNullOrBlank() || serviceData.size < 5) return
        for (i in 0..serviceData.size - 4) {
            val header = serviceData[i].toInt() and 0xFF
            if (header == 0x33 || header == 0x34) {
                val leftRaw = serviceData[i + 1].toInt() and 0xFF
                val rightRaw = serviceData[i + 2].toInt() and 0xFF
                val caseRaw = serviceData[i + 3].toInt() and 0xFF

                val leftPct = (leftRaw and 0x7F).takeIf { it in 0..100 }
                val rightPct = (rightRaw and 0x7F).takeIf { it in 0..100 }
                val casePct = (caseRaw and 0x7F).takeIf { it in 0..100 }

                if (leftPct != null || rightPct != null || casePct != null) {
                    updateTwsCells(
                        macAddress = macAddress,
                        left = leftPct,
                        right = rightPct,
                        case = casePct,
                        leftCharging = (leftRaw and 0x80) != 0,
                        rightCharging = (rightRaw and 0x80) != 0,
                        caseCharging = (caseRaw and 0x80) != 0
                    )
                    return
                }
            }
        }
    }

    fun getBatteryInfo(macAddress: String?): BatteryInfo? {
        if (macAddress.isNullOrBlank()) return null
        return cache[macAddress.uppercase()]
    }

    fun formatSummary(info: BatteryInfo?): String {
        if (info == null) return "Connected"
        val hasTws = info.left != null || info.right != null || info.case != null
        if (hasTws) {
            val parts = mutableListOf<String>()
            info.left?.let { parts.add("L: $it%${if (info.isLeftCharging) "⚡" else ""}") }
            info.right?.let { parts.add("R: $it%${if (info.isRightCharging) "⚡" else ""}") }
            info.case?.let { parts.add("Case: $it%${if (info.isCaseCharging) "⚡" else ""}") }
            return parts.joinToString("  •  ")
        }
        info.overall?.let { return "Battery: $it%" }
        return "Connected"
    }
}
