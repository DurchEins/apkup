package com.apkup

import android.content.ContextWrapper
import android.content.SharedPreferences
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.prefs.PrefsBackend
import com.apkup.prefs.TinkSecurePrefsBackend
import com.apkup.repository.AppsRepository
import com.apkup.repository.CodebergRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.worker.ProgressEmissionThrottler
import com.google.crypto.tink.Aead
import com.google.gson.Gson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class PerformanceHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()

    @Test
    fun tinkSecurePrefsBackendCachesDecryptedReadsAndInvalidatesImmediatelyOnPutRemoveAndClear() {
        val sharedPrefs = TestSharedPreferences()
        val encryptCalls = AtomicInteger(0)
        val decryptCalls = AtomicInteger(0)
        val countingAead = object : Aead {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray?): ByteArray {
                encryptCalls.incrementAndGet()
                val aad = associatedData ?: ByteArray(0)
                return plaintext.mapIndexed { idx, b ->
                    (b.toInt() xor (aad.getOrElse(idx % aad.size.coerceAtLeast(1)) { 0x5A }.toInt())).toByte()
                }.toByteArray()
            }

            override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray?): ByteArray {
                decryptCalls.incrementAndGet()
                val aad = associatedData ?: ByteArray(0)
                return ciphertext.mapIndexed { idx, b ->
                    (b.toInt() xor (aad.getOrElse(idx % aad.size.coerceAtLeast(1)) { 0x5A }.toInt())).toByte()
                }.toByteArray()
            }
        }

        // Seed encrypted entry using a separate backend instance (simulates cold start disk state)
        val writerBackend = TinkSecurePrefsBackend(sharedPrefs, countingAead)
        writerBackend.putString("githubToken", "tok_initial_123")
        writerBackend.putString("customKey", "alpha")
        assertEquals(2, encryptCalls.get())
        assertEquals(0, decryptCalls.get())

        val readerBackend = TinkSecurePrefsBackend(sharedPrefs, countingAead)

        // Repeated reads of existing encrypted keys should decrypt only ONCE per key
        repeat(50) {
            assertEquals("tok_initial_123", readerBackend.getString("githubToken", null))
            assertEquals("alpha", readerBackend.getString("customKey", null))
        }
        assertEquals(2, decryptCalls.get())

        // putString updates in-memory cache immediately with zero extra decryptions
        readerBackend.putString("githubToken", "tok_rotated_456")
        repeat(20) {
            assertEquals("tok_rotated_456", readerBackend.getString("githubToken", null))
        }
        assertEquals(2, decryptCalls.get())

        // remove invalidates immediately
        readerBackend.remove("githubToken")
        assertNull(readerBackend.getString("githubToken", null))
        assertFalse(readerBackend.contains("githubToken"))

        // clear invalidates all remaining cached keys
        readerBackend.clear()
        assertEquals("default", readerBackend.getString("customKey", "default"))
        assertFalse(readerBackend.contains("customKey"))
    }

    @Test
    fun prefsCachesHotJsonCollectionsAndInvalidatesImmediatelyOnMutators() {
        val delegate = InMemoryPrefsBackend()
        val getStringCalls = ConcurrentHashMap<String, AtomicInteger>()
        val countingBackend = object : PrefsBackend by delegate {
            override fun getString(key: String, defValue: String?): String? {
                getStringCalls.computeIfAbsent(key) { AtomicInteger(0) }.incrementAndGet()
                return delegate.getString(key, defValue)
            }
        }

        val prefs = Prefs(countingBackend)
        assertEquals(0, getStringCalls["customRepoBindings"]?.get() ?: 0)

        // First access lazily loads once; 100 repeated hot reads must hit in-memory cache with 0 extra backend reads
        assertTrue(prefs.readCustomRepoBindingsSafe().isEmpty())
        val readsAfterFirstLoad = getStringCalls["customRepoBindings"]?.get() ?: 0
        assertEquals(1, readsAfterFirstLoad)

        repeat(100) {
            assertTrue(prefs.readCustomRepoBindingsSafe().isEmpty())
            assertFalse(prefs.isPreReleaseCandidateAllowed("com.example.app", "1.0.0-beta.1"))
        }
        assertEquals(readsAfterFirstLoad, getStringCalls["customRepoBindings"]?.get() ?: 0)

        // Mutator immediately updates/invalidates cache
        prefs.putCustomRepoBinding("com.example.app", RepoBinding(type = "github", repo = "org/app"))
        prefs.setAppPreReleaseOverride("com.example.app", com.apkup.data.ui.PreReleaseOverride.ALLOW)

        assertEquals("org/app", prefs.readCustomRepoBindingsSafe()["com.example.app"]?.repo)
        assertTrue(prefs.isPreReleaseCandidateAllowed("com.example.app", "1.0.0-beta.1"))
        assertEquals(readsAfterFirstLoad, getStringCalls["customRepoBindings"]?.get() ?: 0)

        prefs.removeCustomRepoBinding("com.example.app")
        assertNull(prefs.readCustomRepoBindingsSafe()["com.example.app"])
    }

    @Test
    fun appsRepositoryPersistsApkSha256CacheKeyedByPackageUpdateTimeAndLength() = runBlocking {
        val cacheDir = tempFolder.newFolder("apk_hash_cache")
        val apkFile = tempFolder.newFile("sample-app.apk")
        apkFile.writeBytes("initial-apk-payload-bytes".toByteArray())

        val expectedSha1 = sha256Hex(apkFile.readBytes()).take(8)
        val prefs = Prefs(InMemoryPrefsBackend())
        val missesRun1 = AtomicInteger(0)

        val repo1 = AppsRepository(
            context = ContextWrapper(null),
            prefs = prefs,
            hashCacheDirectory = cacheDir
        )
        val hash1 = repo1.resolveApkShortSha256(
            packageName = "com.example.cached",
            apkPath = apkFile.absolutePath,
            lastUpdateTime = 1_000L,
            onCacheMissHash = { missesRun1.incrementAndGet() }
        )
        assertEquals(expectedSha1, hash1)
        assertEquals(1, missesRun1.get())
        repo1.persistHashCacheIfDirty()

        // Cold-start simulation with a brand-new AppsRepository instance pointing to same cacheDir
        val repoColdStart = AppsRepository(
            context = ContextWrapper(null),
            prefs = prefs,
            hashCacheDirectory = cacheDir
        )
        val missesColdStart = AtomicInteger(0)
        val hashColdStart = repoColdStart.resolveApkShortSha256(
            packageName = "com.example.cached",
            apkPath = apkFile.absolutePath,
            lastUpdateTime = 1_000L,
            onCacheMissHash = { missesColdStart.incrementAndGet() }
        )
        assertEquals(expectedSha1, hashColdStart)
        assertEquals(0, missesColdStart.get())

        // Changing lastUpdateTime invalidates cache entry
        val missesUpdateTime = AtomicInteger(0)
        val hashUpdatedTime = repo1.resolveApkShortSha256(
            packageName = "com.example.cached",
            apkPath = apkFile.absolutePath,
            lastUpdateTime = 2_000L,
            onCacheMissHash = { missesUpdateTime.incrementAndGet() }
        )
        assertEquals(expectedSha1, hashUpdatedTime)
        assertEquals(1, missesUpdateTime.get())

        // Changing file length invalidates cache entry even with same lastUpdateTime
        apkFile.writeBytes("updated-longer-apk-payload-bytes-v2".toByteArray())
        val expectedSha2 = sha256Hex(apkFile.readBytes()).take(8)
        assertNotEquals(expectedSha1, expectedSha2)
        val missesLength = AtomicInteger(0)
        val hashUpdatedLength = repo1.resolveApkShortSha256(
            packageName = "com.example.cached",
            apkPath = apkFile.absolutePath,
            lastUpdateTime = 2_000L,
            onCacheMissHash = { missesLength.incrementAndGet() }
        )
        assertEquals(expectedSha2, hashUpdatedLength)
        assertEquals(1, missesLength.get())
    }

    @Test
    fun downloadProgressThrottlerCoalescesRapid8KiBTicksWhilePreservingInitialPercentStepsAndFinalTick() {
        var nowMs = 1_000L
        val throttler = ProgressEmissionThrottler(
            minIntervalMs = 150L,
            minPercentDelta = 2,
            clockMs = { nowMs }
        )

        val totalBytes = 1_000_000L
        val chunkSize = 8_192L
        val emittedBytes = mutableListOf<Long>()

        if (throttler.shouldEmit(0L, totalBytes)) emittedBytes += 0L

        var current = 0L
        while (current < totalBytes) {
            nowMs += 1L // rapid 1ms ticks (< 150ms interval)
            current = minOf(totalBytes, current + chunkSize)
            if (throttler.shouldEmit(current, totalBytes)) {
                emittedBytes += current
            }
        }

        // Duplicate final completion tick must be suppressed
        assertFalse(throttler.shouldEmit(totalBytes, totalBytes))

        // Must emit initial (0), ~50 2%-step ticks, and final completion (totalBytes) — far fewer than 123 chunks
        assertEquals(0L, emittedBytes.first())
        assertEquals(totalBytes, emittedBytes.last())
        assertTrue("Expected coalesced emissions <= 55, got ${emittedBytes.size}", emittedBytes.size in 45..55)

        // Also verify time-based emission when progress is < 2% but >= 150ms elapsed
        var slowClock = 0L
        val slowThrottler = ProgressEmissionThrottler(minIntervalMs = 150L, minPercentDelta = 2, clockMs = { slowClock })
        assertTrue(slowThrottler.shouldEmit(0L, totalBytes))
        slowClock = 100L
        assertFalse(slowThrottler.shouldEmit(1_000L, totalBytes)) // 0% delta, 100ms < 150ms
        slowClock = 150L
        assertTrue(slowThrottler.shouldEmit(1_000L, totalBytes)) // 150ms elapsed -> emits!
    }

    @Test
    fun gitHubRepositoryExecutesConcurrentlyAndDecouplesCustomBindingsFromFDroidHarvestBarrier() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson)

        // 6 custom-bound apps (5 succeed, 1 fails with HTTP 500) + 1 app discovered later by F-Droid harvest
        for (i in 1..6) {
            manager.setCustomBinding("com.example.gh$i", RepoBinding(type = "github", repo = "org/app$i"))
        }

        val activeRequests = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val requestsPerSlug = ConcurrentHashMap<String, AtomicInteger>()
        val concurrencyBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = 2)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url.toString()
                val cur = activeRequests.incrementAndGet()
                maxConcurrent.updateAndGet { prev -> maxOf(prev, cur) }
                try {
                    concurrencyBarrier.arriveAndOverlap()
                    val slug = url.substringAfter("/repos/").substringBefore("/releases")
                    requestsPerSlug.computeIfAbsent(slug) { AtomicInteger(0) }.incrementAndGet()
                    if (slug == "org/app4") {
                        return@Interceptor Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(500)
                            .message("Server Error")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    val body = """
                        {
                          "tag_name": "v2.0.0",
                          "name": "v2.0.0",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            {
                              "name": "release-universal.apk",
                              "browser_download_url": "https://github.com/$slug/releases/download/v2.0.0/release-universal.apk",
                              "size": 1024
                            }
                          ]
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-$slug\"")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                } finally {
                    activeRequests.decrementAndGet()
                }
            })
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager
        )

        val apps = (1..6).map { i ->
            AppInstalled(name = "App $i", packageName = "com.example.gh$i", version = "1.0.0", versionCode = 10L)
        } + AppInstalled(name = "Harvested", packageName = "com.example.harvested", version = "1.0.0", versionCode = 10L)

        // Harvest barrier stays uncompleted until Phase 1 custom bindings have already hit the network!
        val harvestGate = CompletableDeferred<Unit>()
        val result = repo.updates(
            apps = apps,
            awaitHarvestReady = {
                // Phase 1 custom bindings must already have executed before harvest barrier resolves
                assertEquals(6, requestsPerSlug.size)
                manager.registerHarvestedRepo("com.example.harvested", "https://github.com/org/harvested")
                harvestGate.complete(Unit)
                harvestGate.await()
            }
        ).first()

        assertTrue("Expected concurrent GitHub requests (> 1), got ${maxConcurrent.get()}", maxConcurrent.get() > 1)
        assertTrue("Expected bounded GitHub requests (<= 4), got ${maxConcurrent.get()}", maxConcurrent.get() <= 4)
        assertEquals(6, result.successfulRequests) // 5 custom OK + 1 harvested OK
        assertEquals(1, result.failedRequests) // org/app4 HTTP 500
        assertNotNull(result.failureSummary)
        assertEquals(6, result.updates.size)
        // Custom-bound apps checked in Phase 1 must NOT be checked a second time in Phase 2
        for (i in 1..6) {
            assertEquals(1, requestsPerSlug["org/app$i"]?.get())
        }
        assertEquals(1, requestsPerSlug["org/harvested"]?.get())
    }

    @Test
    fun gitLabAndCodebergRepositoriesExecuteConcurrentlyWithPartialFailurePreservation() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson)

        for (i in 1..5) {
            manager.setCustomBinding("com.example.gl$i", RepoBinding(type = "gitlab", repo = "group/app$i", host = "gitlab.com"))
            manager.setCustomBinding("com.example.cb$i", RepoBinding(type = "codeberg", repo = "team/cb$i", host = "codeberg.org"))
        }

        val glActive = AtomicInteger(0)
        val glMax = AtomicInteger(0)
        val cbActive = AtomicInteger(0)
        val cbMax = AtomicInteger(0)
        val glBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = 2)
        val cbBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = 2)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url.toString()
                val isGitLab = url.contains("gitlab.com")
                val active = if (isGitLab) glActive else cbActive
                val max = if (isGitLab) glMax else cbMax
                val cur = active.incrementAndGet()
                max.updateAndGet { prev -> maxOf(prev, cur) }
                try {
                    if (isGitLab) glBarrier.arriveAndOverlap() else cbBarrier.arriveAndOverlap()
                    if (url.contains("app3") || url.contains("cb3")) {
                        return@Interceptor Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(502)
                            .message("Bad Gateway")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    val body = if (isGitLab) {
                        """
                        {
                          "name": "v2.0.0",
                          "tag_name": "v2.0.0",
                          "assets": {
                            "links": [
                              {
                                "name": "app-release.apk",
                                "url": "https://gitlab.com/group/app/uploads/app-release.apk",
                                "direct_asset_url": "https://gitlab.com/group/app/uploads/app-release.apk"
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    } else {
                        """
                        [
                          {
                            "tag_name": "v2.0.0",
                            "draft": false,
                            "prerelease": false,
                            "assets": [
                              {
                                "name": "cb-release.apk",
                                "size": 2048,
                                "browser_download_url": "https://codeberg.org/attachments/cb-release.apk"
                              }
                            ]
                          }
                        ]
                        """.trimIndent()
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                } finally {
                    active.decrementAndGet()
                }
            })
            .build()

        val glRepo = GitLabRepository(okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = manager)
        val cbRepo = CodebergRepository(okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = manager)

        val glApps = (1..5).map { AppInstalled("GL $it", "com.example.gl$it", "1.0.0", 10L) }
        val cbApps = (1..5).map { AppInstalled("CB $it", "com.example.cb$it", "1.0.0", 10L) }

        val glResult = glRepo.updates(glApps).first()
        val cbResult = cbRepo.updates(cbApps).first()

        assertTrue("Expected concurrent GitLab requests (> 1), got ${glMax.get()}", glMax.get() > 1)
        assertTrue("Expected bounded GitLab requests (<= 4), got ${glMax.get()}", glMax.get() <= 4)
        assertEquals(4, glResult.successfulRequests)
        assertEquals(1, glResult.failedRequests)
        assertEquals(4, glResult.updates.size)

        assertTrue("Expected concurrent Codeberg requests (> 1), got ${cbMax.get()}", cbMax.get() > 1)
        assertTrue("Expected bounded Codeberg requests (<= 4), got ${cbMax.get()}", cbMax.get() <= 4)
        assertEquals(4, cbResult.successfulRequests)
        assertEquals(1, cbResult.failedRequests)
        assertEquals(4, cbResult.updates.size)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { b -> "%02x".format(Locale.ROOT, b) }

    private class TestSharedPreferences : SharedPreferences {
        private val data = ConcurrentHashMap<String, Any>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? =
            if (key == null) defValue else (data[key] as? String ?: defValue)

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            if (key == null) defValues else (data[key] as? MutableSet<String> ?: defValues)

        override fun getInt(key: String?, defValue: Int): Int =
            if (key == null) defValue else (data[key] as? Int ?: defValue)

        override fun getLong(key: String?, defValue: Long): Long =
            if (key == null) defValue else (data[key] as? Long ?: defValue)

        override fun getFloat(key: String?, defValue: Float): Float =
            if (key == null) defValue else (data[key] as? Float ?: defValue)

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            if (key == null) defValue else (data[key] as? Boolean ?: defValue)

        override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals.add(key) }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}
