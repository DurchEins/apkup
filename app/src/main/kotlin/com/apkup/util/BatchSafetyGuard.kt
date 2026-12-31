package com.apkup.util

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.StatFs
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.Link
import java.io.File

internal const val MIN_BATCH_BATTERY_PERCENT = 15
internal const val MIN_BATCH_FREE_STORAGE_BYTES = 500L * 1024L * 1024L
internal const val MIN_SINGLE_FREE_STORAGE_BYTES = 150L * 1024L * 1024L
internal const val UNKNOWN_PACKAGE_STORAGE_ESTIMATE_BYTES = 100L * 1024L * 1024L
internal const val MIN_INSTALL_HEADROOM_BYTES = 100L * 1024L * 1024L
internal const val STORAGE_SAFETY_MULTIPLIER = 2L

data class BatchSafetyStatus(
    val isLowBattery: Boolean,
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val isLowStorage: Boolean,
    val freeStorageBytes: Long?,
    val requiredStorageBytes: Long? = null
) {
    val hasAnyWarning: Boolean
        get() = (isLowBattery && !isCharging) || isLowStorage
}

internal fun estimateRequiredStorageBytes(
    updates: Collection<AppUpdate>,
    isCachedReady: (AppUpdate) -> Boolean = { false },
    saveOnly: Boolean = false
): Long {
    if (updates.isEmpty()) return MIN_SINGLE_FREE_STORAGE_BYTES
    var uncachedBytes = 0L
    var cachedBytes = 0L
    for (update in updates) {
        val knownSize = when {
            update.totalSize > 0L -> update.totalSize
            update.total > 0L -> update.total
            update.link is Link.Url && update.link.size > 0L -> update.link.size
            else -> UNKNOWN_PACKAGE_STORAGE_ESTIMATE_BYTES
        }
        if (isCachedReady(update)) {
            cachedBytes += knownSize
        } else {
            uncachedBytes += knownSize
        }
    }
    if (saveOnly) {
        val estimated = if (uncachedBytes > 0L) {
            uncachedBytes + MIN_INSTALL_HEADROOM_BYTES
        } else {
            cachedBytes + (32L * 1024L * 1024L)
        }
        return estimated.coerceAtLeast(MIN_SINGLE_FREE_STORAGE_BYTES)
    }
    val minFloor = if (updates.size > 1) MIN_BATCH_FREE_STORAGE_BYTES else MIN_SINGLE_FREE_STORAGE_BYTES
    val estimated = (uncachedBytes * STORAGE_SAFETY_MULTIPLIER) + cachedBytes + MIN_INSTALL_HEADROOM_BYTES
    return estimated.coerceAtLeast(minFloor)
}

internal fun evaluateBatchSafetyStatus(
    batteryPercent: Int?,
    isCharging: Boolean,
    freeStorageBytes: Long?
): BatchSafetyStatus {
    val lowBattery = batteryPercent != null && batteryPercent in 0 until MIN_BATCH_BATTERY_PERCENT
    val lowStorage = freeStorageBytes != null && freeStorageBytes in 0 until MIN_BATCH_FREE_STORAGE_BYTES
    return BatchSafetyStatus(
        isLowBattery = lowBattery,
        batteryPercent = batteryPercent,
        isCharging = isCharging,
        isLowStorage = lowStorage,
        freeStorageBytes = freeStorageBytes,
        requiredStorageBytes = MIN_BATCH_FREE_STORAGE_BYTES
    )
}

internal fun evaluateUpdateSafetyStatus(
    batteryPercent: Int?,
    isCharging: Boolean,
    freeStorageBytes: Long?,
    requiredStorageBytes: Long,
    checkBattery: Boolean = true
): BatchSafetyStatus {
    val threshold = requiredStorageBytes.coerceAtLeast(1L)
    val lowBattery = checkBattery && batteryPercent != null && batteryPercent in 0 until MIN_BATCH_BATTERY_PERCENT
    val lowStorage = freeStorageBytes != null && freeStorageBytes in 0 until threshold
    return BatchSafetyStatus(
        isLowBattery = lowBattery,
        batteryPercent = batteryPercent,
        isCharging = isCharging,
        isLowStorage = lowStorage,
        freeStorageBytes = freeStorageBytes,
        requiredStorageBytes = threshold
    )
}

internal fun checkBatchSafetyStatus(context: Context, storageDir: File): BatchSafetyStatus {
    val batteryPercent = readBatteryPercent(context)
    val isCharging = readIsDeviceCharging(context)
    val freeBytes = readAvailableStorageBytes(storageDir)
    return evaluateBatchSafetyStatus(
        batteryPercent = batteryPercent,
        isCharging = isCharging,
        freeStorageBytes = freeBytes
    )
}

internal fun checkUpdateSafetyStatus(
    context: Context,
    storageDir: File,
    updates: Collection<AppUpdate>,
    isCachedReady: (AppUpdate) -> Boolean = { false },
    checkBattery: Boolean = true,
    saveOnly: Boolean = false
): BatchSafetyStatus {
    val requiredBytes = estimateRequiredStorageBytes(
        updates = updates,
        isCachedReady = isCachedReady,
        saveOnly = saveOnly
    )
    val batteryPercent = if (checkBattery) readBatteryPercent(context) else null
    val isCharging = if (checkBattery) readIsDeviceCharging(context) else true
    val freeBytes = readAvailableStorageBytes(storageDir)
    return evaluateUpdateSafetyStatus(
        batteryPercent = batteryPercent,
        isCharging = isCharging,
        freeStorageBytes = freeBytes,
        requiredStorageBytes = requiredBytes,
        checkBattery = checkBattery
    )
}

private fun readBatteryPercent(context: Context): Int? = runCatching {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    val prop = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    if (prop != null && prop in 0..100) return@runCatching prop
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return@runCatching null
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level >= 0 && scale > 0) (level * 100) / scale else null
}.getOrNull()

private fun readIsDeviceCharging(context: Context): Boolean = runCatching {
    val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    if (bm != null && bm.isCharging) return@runCatching true
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return@runCatching false
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
    status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL ||
        plugged != 0
}.getOrDefault(false)

private fun readAvailableStorageBytes(storageDir: File): Long? = runCatching {
    val target = if (storageDir.exists()) storageDir else storageDir.parentFile ?: storageDir
    StatFs(target.absolutePath).availableBytes
}.getOrNull()
