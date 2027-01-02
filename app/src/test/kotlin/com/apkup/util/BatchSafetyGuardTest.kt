package com.apkup.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BatchSafetyGuardTest {

    @Test
    fun `evaluateBatchSafetyStatus flags low battery only when not charging`() {
        val lowUnplugged = evaluateBatchSafetyStatus(
            batteryPercent = 12,
            isCharging = false,
            freeStorageBytes = 2L * 1024 * 1024 * 1024
        )
        assertTrue(lowUnplugged.isLowBattery)
        assertFalse(lowUnplugged.isLowStorage)
        assertTrue(lowUnplugged.hasAnyWarning)

        val lowCharging = evaluateBatchSafetyStatus(
            batteryPercent = 12,
            isCharging = true,
            freeStorageBytes = 2L * 1024 * 1024 * 1024
        )
        assertTrue(lowCharging.isLowBattery)
        assertFalse(lowCharging.hasAnyWarning)
    }

    @Test
    fun `evaluateBatchSafetyStatus flags low storage under 500 MB`() {
        val lowStorage = evaluateBatchSafetyStatus(
            batteryPercent = 80,
            isCharging = false,
            freeStorageBytes = 350L * 1024 * 1024
        )
        assertFalse(lowStorage.isLowBattery)
        assertTrue(lowStorage.isLowStorage)
        assertTrue(lowStorage.hasAnyWarning)
        assertEquals(350L * 1024 * 1024, lowStorage.freeStorageBytes)

        val healthy = evaluateBatchSafetyStatus(
            batteryPercent = 15,
            isCharging = false,
            freeStorageBytes = 500L * 1024 * 1024
        )
        assertFalse(healthy.isLowBattery)
        assertFalse(healthy.isLowStorage)
        assertFalse(healthy.hasAnyWarning)
    }

    @Test
    fun `estimateRequiredStorageBytes covers empty list size fallback chain saveOnly branches and single vs batch floors`() {
        val mib = 1024L * 1024L

        fun mkUpdate(
            id: Int,
            totalSize: Long = 0L,
            total: Long = 0L,
            link: com.apkup.data.ui.Link = com.apkup.data.ui.Link.Empty
        ) = com.apkup.data.ui.AppUpdate(
            id = id,
            name = "App $id",
            packageName = "com.example.app$id",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = com.apkup.data.ui.GitHubSource,
            link = link,
            total = total,
            totalSize = totalSize
        )

        // 1. Empty list returns MIN_SINGLE_FREE_STORAGE_BYTES (150 MiB)
        assertEquals(150L * mib, estimateRequiredStorageBytes(emptyList()))
        assertEquals(150L * mib, estimateRequiredStorageBytes(emptyList(), saveOnly = true))

        // 2. Fallback chain: totalSize -> total -> Link.Url.size -> 100 MiB unknown estimate
        val uTotalSize = mkUpdate(1, totalSize = 200L * mib, total = 50L * mib, link = com.apkup.data.ui.Link.Url("https://e.com/a.apk", size = 10L * mib))
        assertEquals(200L * mib * 2 + 100L * mib, estimateRequiredStorageBytes(listOf(uTotalSize)))

        val uTotal = mkUpdate(2, totalSize = 0L, total = 180L * mib, link = com.apkup.data.ui.Link.Url("https://e.com/a.apk", size = 10L * mib))
        assertEquals(180L * mib * 2 + 100L * mib, estimateRequiredStorageBytes(listOf(uTotal)))

        val uLinkSize = mkUpdate(3, totalSize = 0L, total = 0L, link = com.apkup.data.ui.Link.Url("https://e.com/a.apk", size = 160L * mib))
        assertEquals(160L * mib * 2 + 100L * mib, estimateRequiredStorageBytes(listOf(uLinkSize)))

        val uUnknown = mkUpdate(4, totalSize = 0L, total = 0L, link = com.apkup.data.ui.Link.Empty)
        // Unknown = 100 MiB -> 100*2 + 100 = 300 MiB
        assertEquals(300L * mib, estimateRequiredStorageBytes(listOf(uUnknown)))

        // 3. saveOnly = false floors: 150 MiB single floor vs 500 MiB multi-update floor, plus mixed cached/uncached
        val tinySingle = mkUpdate(5, totalSize = 10L * mib)
        // 10*2 + 100 = 120 MiB -> clamped to 150 MiB single floor
        assertEquals(150L * mib, estimateRequiredStorageBytes(listOf(tinySingle)))

        val tinyTwo = listOf(mkUpdate(6, totalSize = 20L * mib), mkUpdate(7, totalSize = 30L * mib))
        // (20+30)*2 + 100 = 200 MiB -> clamped to 500 MiB batch floor
        assertEquals(500L * mib, estimateRequiredStorageBytes(tinyTwo))

        // Mixed cached + uncached install batch: uncached*2 + cached + 100 MiB
        val mixedBatch = listOf(
            mkUpdate(8, totalSize = 250L * mib), // cached
            mkUpdate(9, totalSize = 300L * mib)  // uncached
        )
        assertEquals(
            (300L * 2 + 250L + 100L) * mib,
            estimateRequiredStorageBytes(mixedBatch, isCachedReady = { it.id == 8 }, saveOnly = false)
        )

        // 4. saveOnly = true branches:
        //    - uncached > 0 -> uncached + 100 MiB (coerced >= 150 MiB; note cached bytes are already staged so not re-downloaded)
        assertEquals(150L * mib, estimateRequiredStorageBytes(listOf(mkUpdate(10, totalSize = 20L * mib)), saveOnly = true))
        assertEquals(350L * mib, estimateRequiredStorageBytes(listOf(mkUpdate(11, totalSize = 250L * mib)), saveOnly = true))
        assertEquals(
            400L * mib, // uncached (300 MiB) + 100 MiB headroom
            estimateRequiredStorageBytes(mixedBatch, isCachedReady = { it.id == 8 }, saveOnly = true)
        )
        //    - all cached (uncached == 0) -> cachedBytes + 32 MiB (coerced >= 150 MiB)
        assertEquals(
            150L * mib,
            estimateRequiredStorageBytes(listOf(mkUpdate(12, totalSize = 50L * mib)), isCachedReady = { true }, saveOnly = true)
        )
        assertEquals(
            282L * mib, // 250 MiB + 32 MiB
            estimateRequiredStorageBytes(listOf(mkUpdate(13, totalSize = 250L * mib)), isCachedReady = { true }, saveOnly = true)
        )
    }

    @Test
    fun `evaluateUpdateSafetyStatus handles threshold clamping null or negative readings exact boundaries checkBattery false and charging`() {
        // 1. requiredStorageBytes <= 0 clamps threshold to 1 byte
        val zeroReq = evaluateUpdateSafetyStatus(
            batteryPercent = 50,
            isCharging = false,
            freeStorageBytes = 0L,
            requiredStorageBytes = -100L
        )
        assertEquals(1L, zeroReq.requiredStorageBytes)
        assertTrue(zeroReq.isLowStorage)

        val exactOneByte = evaluateUpdateSafetyStatus(
            batteryPercent = 50,
            isCharging = false,
            freeStorageBytes = 1L,
            requiredStorageBytes = 0L
        )
        assertEquals(1L, exactOneByte.requiredStorageBytes)
        assertFalse(exactOneByte.isLowStorage)

        // 2. Null or negative freeStorageBytes / batteryPercent do not false-positive warn
        val unknownReadings = evaluateUpdateSafetyStatus(
            batteryPercent = null,
            isCharging = false,
            freeStorageBytes = null,
            requiredStorageBytes = 500L
        )
        assertFalse(unknownReadings.isLowBattery)
        assertFalse(unknownReadings.isLowStorage)
        assertFalse(unknownReadings.hasAnyWarning)

        val negativeReadings = evaluateUpdateSafetyStatus(
            batteryPercent = -1,
            isCharging = false,
            freeStorageBytes = -1L,
            requiredStorageBytes = 500L
        )
        assertFalse(negativeReadings.isLowBattery)
        assertFalse(negativeReadings.isLowStorage)

        // 3. Exact battery (14 vs 15) & storage (threshold - 1 vs threshold) boundaries
        val boundaryWarn = evaluateUpdateSafetyStatus(
            batteryPercent = 14,
            isCharging = false,
            freeStorageBytes = 499L,
            requiredStorageBytes = 500L
        )
        assertTrue(boundaryWarn.isLowBattery)
        assertTrue(boundaryWarn.isLowStorage)
        assertTrue(boundaryWarn.hasAnyWarning)

        val boundaryOk = evaluateUpdateSafetyStatus(
            batteryPercent = 15,
            isCharging = false,
            freeStorageBytes = 500L,
            requiredStorageBytes = 500L
        )
        assertFalse(boundaryOk.isLowBattery)
        assertFalse(boundaryOk.isLowStorage)
        assertFalse(boundaryOk.hasAnyWarning)

        // 4. checkBattery = false suppresses low battery even at 5% unplugged; isCharging = true suppresses hasAnyWarning
        val batterySkipped = evaluateUpdateSafetyStatus(
            batteryPercent = 5,
            isCharging = false,
            freeStorageBytes = 1_000L,
            requiredStorageBytes = 500L,
            checkBattery = false
        )
        assertFalse(batterySkipped.isLowBattery)
        assertFalse(batterySkipped.hasAnyWarning)

        val chargingLowBattery = evaluateUpdateSafetyStatus(
            batteryPercent = 5,
            isCharging = true,
            freeStorageBytes = 1_000L,
            requiredStorageBytes = 500L,
            checkBattery = true
        )
        assertTrue(chargingLowBattery.isLowBattery)
        assertFalse(chargingLowBattery.hasAnyWarning)
    }
}
