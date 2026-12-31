package com.apkup

import com.apkup.util.clearShortApkHashCacheForTest
import com.apkup.util.computeShortApkSha256
import com.apkup.util.formatVersionWithShortHash
import com.apkup.util.isShortApkHashCachedForTest
import com.apkup.util.shortApkHashCacheSizeForTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ApkShortHashTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        clearShortApkHashCacheForTest()
    }

    @After
    fun tearDown() {
        clearShortApkHashCacheForTest()
    }

    @Test
    fun `computeShortApkSha256 returns empty without caching for blank missing or directory paths`() {
        assertEquals("", computeShortApkSha256("", 100L))
        assertEquals("", computeShortApkSha256("   ", 100L))
        assertEquals("", computeShortApkSha256(File(tempFolder.root, "nonexistent.apk").absolutePath, 100L))
        val dir = tempFolder.newFolder("not_a_file")
        assertEquals("", computeShortApkSha256(dir.absolutePath, 100L))
        assertEquals(0, shortApkHashCacheSizeForTest())
    }

    @Test
    fun `computeShortApkSha256 hits cache on same lastUpdateTime and recomputes when lastUpdateTime changes`() {
        val apk = tempFolder.newFile("sample.apk").apply { writeBytes("APK_V1_PAYLOAD".toByteArray()) }

        val hashV1 = computeShortApkSha256(apk.absolutePath, lastUpdateTime = 1_000L)
        assertEquals(8, hashV1.length)
        assertTrue(hashV1.all { it in '0'..'9' || it in 'a'..'f' })
        assertTrue(isShortApkHashCachedForTest(apk.absolutePath, 1_000L))

        // Overwrite file bytes without changing lastUpdateTime -> must serve cached digest without re-reading disk
        apk.writeBytes("APK_V2_DIFFERENT_BYTES".toByteArray())
        val cachedHit = computeShortApkSha256(apk.absolutePath, lastUpdateTime = 1_000L)
        assertEquals("Same path + lastUpdateTime must hit in-memory LRU cache", hashV1, cachedHit)

        // Advance lastUpdateTime -> must invalidate key and compute fresh digest
        val hashV2 = computeShortApkSha256(apk.absolutePath, lastUpdateTime = 2_000L)
        assertEquals(8, hashV2.length)
        assertNotEquals("Updated lastUpdateTime must recompute digest", hashV1, hashV2)
    }

    @Test
    fun `computeShortApkSha256 enforces 500-entry access-order LRU eviction`() {
        val apk = tempFolder.newFile("shared.apk").apply { writeBytes("LRU_TEST_BYTES".toByteArray()) }
        val path = apk.absolutePath

        // Populate exactly 500 entries (timestamps 1..500)
        for (ts in 1L..500L) {
            assertTrue(computeShortApkSha256(path, lastUpdateTime = ts).isNotEmpty())
        }
        assertEquals(500, shortApkHashCacheSizeForTest())

        // Touch timestamp 1 so it becomes MRU and timestamp 2 becomes eldest LRU
        computeShortApkSha256(path, lastUpdateTime = 1L)

        // Insert 501st entry -> must evict eldest (timestamp 2) while keeping timestamp 1
        computeShortApkSha256(path, lastUpdateTime = 501L)
        assertEquals(500, shortApkHashCacheSizeForTest())
        assertTrue("Recently accessed entry ts=1 must remain in access-order LRU cache", isShortApkHashCachedForTest(path, 1L))
        assertFalse("Least-recently-used entry ts=2 must be evicted at 501st insert", isShortApkHashCachedForTest(path, 2L))
        assertTrue("Newly inserted entry ts=501 must be cached", isShortApkHashCachedForTest(path, 501L))
    }

    @Test
    fun `formatVersionWithShortHash normalizes casing truncates to 8 chars and handles missing segments`() {
        assertEquals(
            "1.46.0 (230) [deadbeef]",
            formatVersionWithShortHash(" 1.46.0 ", versionCode = 230L, shortSha256 = "  DEADBEEFCAFE1234 ")
        )
        assertEquals(
            "1.46.0 [abcd1234]",
            formatVersionWithShortHash("1.46.0", versionCode = 0L, shortSha256 = "ABCD1234")
        )
        assertEquals(
            "1.46.0 (230)",
            formatVersionWithShortHash("1.46.0", versionCode = 230L, shortSha256 = "   ")
        )
        assertEquals(
            "[0123abcd]",
            formatVersionWithShortHash("   ", versionCode = -1L, shortSha256 = "0123ABCD9999")
        )
        assertEquals(
            "",
            formatVersionWithShortHash("   ", versionCode = 0L, shortSha256 = "   ")
        )
    }
}
