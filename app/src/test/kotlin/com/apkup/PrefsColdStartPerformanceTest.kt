package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.apkup.application.App
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.SnoozedUpdateEntry
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.prefs.PrefsBackend
import com.apkup.prefs.TinkSecurePrefsBackend
import com.apkup.util.AppLocaleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PrefsColdStartPerformanceTest {

    private class CountingPrefsBackend(
        private val delegate: InMemoryPrefsBackend = InMemoryPrefsBackend(),
        private val simulatedDecryptLatencyMs: Long = 0L,
        private val mainThreadClock: com.apkup.testutil.ManualClock? = null
    ) : PrefsBackend {
        val getStringCalls = AtomicInteger(0)
        val getBooleanCalls = AtomicInteger(0)
        val getIntCalls = AtomicInteger(0)
        val getLongCalls = AtomicInteger(0)
        val mainThreadReadCalls = AtomicInteger(0)

        fun totalReadCalls(): Int =
            getStringCalls.get() + getBooleanCalls.get() + getIntCalls.get() + getLongCalls.get()

        fun resetReadCounts() {
            getStringCalls.set(0)
            getBooleanCalls.set(0)
            getIntCalls.set(0)
            getLongCalls.set(0)
            mainThreadReadCalls.set(0)
        }

        private fun recordRead() {
            if (Thread.currentThread().name.startsWith("fake-main-thread")) {
                mainThreadReadCalls.incrementAndGet()
                if (simulatedDecryptLatencyMs > 0L) {
                    mainThreadClock?.advanceBy(simulatedDecryptLatencyMs)
                }
            }
        }

        override fun getString(key: String, defValue: String?): String? {
            getStringCalls.incrementAndGet()
            recordRead()
            return delegate.getString(key, defValue)
        }

        override fun putString(key: String, value: String?) = delegate.putString(key, value)

        override fun getBoolean(key: String, defValue: Boolean): Boolean {
            getBooleanCalls.incrementAndGet()
            recordRead()
            return delegate.getBoolean(key, defValue)
        }

        override fun putBoolean(key: String, value: Boolean) = delegate.putBoolean(key, value)

        override fun getInt(key: String, defValue: Int): Int {
            getIntCalls.incrementAndGet()
            recordRead()
            return delegate.getInt(key, defValue)
        }

        override fun putInt(key: String, value: Int) = delegate.putInt(key, value)

        override fun getLong(key: String, defValue: Long): Long {
            getLongCalls.incrementAndGet()
            recordRead()
            return delegate.getLong(key, defValue)
        }

        override fun putLong(key: String, value: Long) = delegate.putLong(key, value)

        override fun contains(key: String): Boolean = delegate.contains(key)

        override fun remove(key: String) = delegate.remove(key)

        override fun clear() = delegate.clear()
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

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

    private fun fakeContextWithPrefs(sharedPrefs: SharedPreferences = InMemorySharedPreferences()): Context =
        object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = sharedPrefs
        }

    private fun populateAll19StateFlowEntries(storage: InMemoryPrefsBackend) {
        val writer = Prefs(storage)
        writer.ignoredApps.put(listOf("com.example.ignored"))
        writer.showSystemApps.put(true)
        writer.hasCompletedOnboarding.put(true)
        writer.ignoredVersionEntries.put(
            listOf(
                IgnoredVersionEntry(
                    id = 1,
                    packageName = "com.example.app",
                    appName = "Example",
                    version = "1.0.0",
                    versionCode = 10L
                )
            )
        )
        writer.snoozedUpdates.put(
            listOf(
                SnoozedUpdateEntry(
                    packageName = "com.example.snoozed",
                    appName = "Snoozed",
                    version = "2.0.0",
                    versionCode = 20L,
                    snoozeUntilMillis = System.currentTimeMillis() + 60_000L
                )
            )
        )
        writer.writeCustomFDroidRepos(
            listOf(
                CustomFDroidRepo(
                    id = "legacy_1",
                    name = "Legacy Repo",
                    baseUrl = "https://legacy.example.org/fdroid/repo",
                    fingerprint = "",
                    enabled = true
                )
            )
        )
        writer.writeWatchedApps(
            listOf(
                WatchedAppEntry(
                    packageName = "com.example.watched",
                    appName = "Watched",
                    addedAtMillis = 1_700_000_000_000L,
                    seenVersion = "1.0",
                    seenVersionCode = 1L
                )
            )
        )
        writer.fdroidRepos.put(FDroidRepoConfig.defaultPresets())
        writer.githubToken.put("ghp_test_token")
        writer.gitlabToken.put("glpat_test_token")
        writer.codebergToken.put("cb_test_token")
        writer.lastInstalledUpdateSources.put(mapOf("com.example.app" to "GitHub"))
        writer.originalInstallOrigins.put(mapOf("com.example.app" to "GITHUB"))
        writer.customRepoBindings.put(
            mapOf("com.example.app" to RepoBinding(type = "github", repo = "org/app"))
        )
        writer.writeSourcePriorityOrder(SourcePriorityKeys.DEFAULT_ORDER)
        writer.pinnedAppSources.put(mapOf("com.example.app" to SourcePriorityKeys.GITHUB))
        writer.manualAppSourceOverrides.put(mapOf("com.example.app" to "GITHUB"))
        writer.appPreReleaseOverrides.put(mapOf("com.example.app" to "ALLOW"))
        writer.recordUpdateHistory(
            UpdateHistoryEntry(
                packageName = "com.example.app",
                appName = "Example",
                oldVersion = "1.0",
                newVersion = "2.0",
                oldVersionCode = 1L,
                newVersionCode = 2L,
                sourceName = "GitHub",
                installedAtMillis = 1_700_000_000_000L
            )
        )
        writer.useCustomFDroidRepos.put(true)
    }

    @Test
    fun `Prefs constructor performs zero backend reads`() {
        val rawStorage = InMemoryPrefsBackend()
        populateAll19StateFlowEntries(rawStorage)
        val instrumented = CountingPrefsBackend(rawStorage)

        val prefs = Prefs(instrumented)

        assertEquals("getString must not be called in Prefs constructor", 0, instrumented.getStringCalls.get())
        assertEquals("getBoolean must not be called in Prefs constructor", 0, instrumented.getBooleanCalls.get())
        assertEquals("getInt must not be called in Prefs constructor", 0, instrumented.getIntCalls.get())
        assertEquals("getLong must not be called in Prefs constructor", 0, instrumented.getLongCalls.get())
        assertEquals("Total constructor reads must be 0", 0, instrumented.totalReadCalls())

        // Accessing a single StateFlow lazily loads only that slot and immediately returns persisted value
        assertEquals("ghp_test_token", prefs.githubTokenFlow.value)
        assertEquals(1, instrumented.getStringCalls.get())
    }

    @Test
    fun `PrefSlot mutations remain consistent before and after first StateFlow access`() {
        val storage = InMemoryPrefsBackend()
        val prefs = Prefs(storage)

        // 1. Mutate BEFORE accessing StateFlow
        prefs.setShowSystemApps(true)
        prefs.addIgnoredApp("com.example.before")
        val entry1 = UpdateHistoryEntry(
            packageName = "com.example.one",
            appName = "One",
            oldVersion = "1.0",
            newVersion = "1.1",
            oldVersionCode = 1L,
            newVersionCode = 2L,
            sourceName = "GitHub",
            installedAtMillis = 1_000L
        )
        prefs.recordUpdateHistory(entry1)
        prefs.githubToken.put("token_before")

        // First access to each StateFlow must immediately reflect the mutations
        assertTrue(prefs.showSystemAppsFlow.value)
        assertEquals(listOf("com.example.before"), prefs.ignoredAppsFlow.value)
        assertEquals(listOf(entry1), prefs.updateHistoryFlow.value)
        assertEquals("token_before", prefs.githubTokenFlow.value)
        assertEquals(mapOf("com.example.one" to "GitHub"), prefs.lastInstalledUpdateSourcesFlow.value)

        // 2. Mutate AFTER accessing StateFlow (same StateFlow instance updates immediately)
        val showFlow = prefs.showSystemAppsFlow
        val ignoredFlow = prefs.ignoredAppsFlow
        val historyFlow = prefs.updateHistoryFlow
        assertSame(showFlow, prefs.showSystemAppsFlow)

        prefs.setShowSystemApps(false)
        prefs.addIgnoredApp("com.example.after")
        val entry2 = entry1.copy(
            packageName = "com.example.two",
            newVersion = "2.0",
            newVersionCode = 20L,
            installedAtMillis = 10_000_000L
        )
        prefs.recordUpdateHistory(entry2)
        prefs.githubToken.put("token_after")

        assertFalse(showFlow.value)
        assertEquals(listOf("com.example.before", "com.example.after"), ignoredFlow.value)
        assertEquals(listOf(entry2, entry1), historyFlow.value)
        assertEquals("token_after", prefs.githubTokenFlow.value)

        // 3. replaceUpdateHistory and clearUpdateHistory also update initialized flow
        prefs.replaceUpdateHistory(listOf(entry2))
        assertEquals(listOf(entry2), historyFlow.value)
        prefs.clearUpdateHistory()
        assertTrue(historyFlow.value.isEmpty())
    }

    @Test
    fun `migrateLegacyCustomFDroidRepos is idempotent and skips backend reads on repeat calls`() {
        val rawStorage = InMemoryPrefsBackend()
        val instrumented = CountingPrefsBackend(rawStorage)
        val prefs = Prefs(instrumented)

        prefs.migrateLegacyCustomFDroidRepos()
        val readsAfterFirst = instrumented.totalReadCalls()
        assertTrue("First migration checks legacy state", readsAfterFirst > 0)

        instrumented.resetReadCounts()
        prefs.migrateLegacyCustomFDroidRepos()
        prefs.migrateLegacyCustomFDroidRepos()
        assertEquals("Subsequent migration calls must perform 0 backend reads", 0, instrumented.totalReadCalls())
    }

    @Test
    fun `prewarmCachedValues loads frequently used slots so subsequent reads hit memory`() {
        val rawStorage = InMemoryPrefsBackend()
        val instrumented = CountingPrefsBackend(rawStorage)
        val prefs = Prefs(instrumented)

        prefs.prewarmCachedValues()
        assertTrue(instrumented.totalReadCalls() > 0)

        instrumented.resetReadCounts()
        prefs.theme.get()
        prefs.dynamicColor.get()
        prefs.a11yThemeSubMode.get()
        prefs.hasCompletedOnboarding.get()
        prefs.showSystemApps.get()
        prefs.appsGridColumns.get()
        assertEquals("Prewarmed slots must hit in-memory cache with 0 backend reads", 0, instrumented.totalReadCalls())
    }

    @Test
    fun `TinkSecurePrefsBackend createOrGet shares single initialization across concurrent callers`() {
        TinkSecurePrefsBackend.clearCachedInstancesForTest()
        val context = fakeContextWithPrefs()
        val sharedPrefs = InMemorySharedPreferences()
        val createCount = AtomicInteger(0)
        val overlapBarrier = com.apkup.testutil.ConcurrencyBarrier(parties = 4)
        val pool = Executors.newFixedThreadPool(4)

        try {
            val futures = (1..4).map {
                pool.submit(
                    Callable {
                        overlapBarrier.arriveAndOverlap()
                        TinkSecurePrefsBackend.createOrGet(context) {
                            createCount.incrementAndGet()
                            Thread.yield()
                            TinkSecurePrefsBackend(sharedPrefs, aead = null)
                        }
                    }
                )
            }
            val instances = futures.map { it.get(5, TimeUnit.SECONDS) }

            assertEquals("Concurrent prewarming and UI access must initialize backend exactly once", 1, createCount.get())
            val first = instances.first()
            instances.forEach { assertSame(first, it) }
        } finally {
            TinkSecurePrefsBackend.clearCachedInstancesForTest()
            pool.shutdownNow()
        }
    }

    @Test
    fun `App async startup completes on fake-main-thread with zero synchronous backend init or reads`() = runBlocking {
        val rawStorage = InMemoryPrefsBackend()
        populateAll19StateFlowEntries(rawStorage)
        rawStorage.putString("appLanguageTag", "de")

        val instrumented = CountingPrefsBackend(rawStorage, simulatedDecryptLatencyMs = 2L)
        val backendInitCount = AtomicInteger(0)
        val backendInitThread = AtomicReference<String>("")
        val cleanupThread = AtomicReference<String>("")
        val sharedPrefs = InMemorySharedPreferences()
        val context = fakeContextWithPrefs(sharedPrefs)

        val fakeMainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-thread") }
        val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
        val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            val backendRef = AtomicReference<PrefsBackend?>(null)
            val prefsRef = AtomicReference<Prefs?>(null)
            val backendInitGate = com.apkup.testutil.SyncGate()

            val job = withContext(fakeMainDispatcher) {
                val launchedJob = App.launchAsyncStartupTasks(
                    scope = startupScope,
                    context = context,
                    backendProvider = {
                        backendRef.get() ?: synchronized(backendRef) {
                            backendRef.get() ?: run {
                                backendInitCount.incrementAndGet()
                                backendInitThread.set(Thread.currentThread().name)
                                backendInitGate.enterAndAwaitRelease(5_000L)
                                instrumented.also { backendRef.set(it) }
                            }
                        }
                    },
                    prefsProvider = {
                        prefsRef.get() ?: synchronized(prefsRef) {
                            prefsRef.get() ?: Prefs(backendRef.get() ?: instrumented).also { prefsRef.set(it) }
                        }
                    },
                    sdkInt = 31,
                    onCleanupTasks = {
                        cleanupThread.set(Thread.currentThread().name)
                    }
                )
                assertFalse(
                    "Main-thread startup launch must return without waiting for background backend init",
                    backendInitGate.isReleased()
                )
                launchedJob
            }

            assertTrue("Background backend init should enter IO gate", backendInitGate.awaitEntered(5_000L))
            backendInitGate.release()
            // Wait for background IO startup to complete
            job.join()

            assertEquals("Zero backend reads may occur on fake-main-thread", 0, instrumented.mainThreadReadCalls.get())
            assertEquals("Backend must be initialized once on Dispatchers.IO", 1, backendInitCount.get())
            assertFalse(
                "Backend init must not run on fake-main-thread (was ${backendInitThread.get()})",
                backendInitThread.get().startsWith("fake-main-thread")
            )
            assertFalse(
                "Cleanup tasks must not run on fake-main-thread (was ${cleanupThread.get()})",
                cleanupThread.get().startsWith("fake-main-thread")
            )
            assertEquals(
                "Legacy locale mirror must be synced asynchronously on API < 33",
                "de",
                sharedPrefs.getString(AppLocaleManager.LEGACY_LOCALE_PREF_KEY, null)
            )
        } finally {
            fakeMainDispatcher.close()
            fakeMainExecutor.shutdownNow()
        }
    }

    @Test
    fun `JVM benchmark confirms cold-start main-thread blocking time and constructor reads drop to zero`() = runBlocking {
        val simulatedKeystoreInitMs = 40L
        val simulatedDecryptPerEntryMs = 2L
        val rawStorage = InMemoryPrefsBackend()
        populateAll19StateFlowEntries(rawStorage)

        val fakeMainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-thread-bench") }
        val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
        val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        try {
            // --- BEFORE (legacy eager baseline on fake-main-thread): Keystore init + 19 eager StateFlow reads + 1 migration read ---
            val beforeClock = com.apkup.testutil.ManualClock(0L)
            val beforeBackend = CountingPrefsBackend(
                rawStorage,
                simulatedDecryptLatencyMs = simulatedDecryptPerEntryMs,
                mainThreadClock = beforeClock
            )
            val beforeMainBlockMs = withContext(fakeMainDispatcher) {
                val startMs = beforeClock.nowMillis()
                beforeClock.advanceBy(simulatedKeystoreInitMs) // TinkSecurePrefsBackend.create()
                val legacyPrefs = Prefs(beforeBackend)
                // Simulate previous 19 eager MutableStateFlow initializers + 1 migration read
                legacyPrefs.ignoredAppsFlow.value
                legacyPrefs.showSystemAppsFlow.value
                legacyPrefs.hasCompletedOnboardingFlow.value
                legacyPrefs.ignoredVersionEntriesFlow.value
                legacyPrefs.snoozedUpdatesFlow.value
                legacyPrefs.customFDroidReposFlow.value
                legacyPrefs.watchedAppsFlow.value
                legacyPrefs.fdroidReposFlow.value
                legacyPrefs.githubTokenFlow.value
                legacyPrefs.gitlabTokenFlow.value
                legacyPrefs.codebergTokenFlow.value
                legacyPrefs.lastInstalledUpdateSourcesFlow.value
                legacyPrefs.originalInstallOriginsFlow.value
                legacyPrefs.customRepoBindingsFlow.value
                legacyPrefs.sourcePriorityOrderFlow.value
                legacyPrefs.pinnedAppSourcesFlow.value
                legacyPrefs.manualAppSourceOverridesFlow.value
                legacyPrefs.appPreReleaseOverridesFlow.value
                legacyPrefs.updateHistoryFlow.value
                legacyPrefs.migrateLegacyCustomFDroidRepos()
                beforeClock.nowMillis() - startMs
            }
            val beforeReads = beforeBackend.totalReadCalls()

            // --- AFTER (lazy StateFlows + async IO prewarming) ---
            val freshStorage = InMemoryPrefsBackend()
            populateAll19StateFlowEntries(freshStorage)
            val afterClock = com.apkup.testutil.ManualClock(0L)
            val afterBackend = CountingPrefsBackend(
                freshStorage,
                simulatedDecryptLatencyMs = simulatedDecryptPerEntryMs,
                mainThreadClock = afterClock
            )
            val afterInitGate = com.apkup.testutil.SyncGate()
            val context = fakeContextWithPrefs()
            var afterConstructorReads = -1
            val afterMainBlockMs = withContext(fakeMainDispatcher) {
                val startMs = afterClock.nowMillis()
                val job = App.launchAsyncStartupTasks(
                    scope = startupScope,
                    context = context,
                    backendProvider = {
                        if (Thread.currentThread().name.startsWith("fake-main-thread")) {
                            afterClock.advanceBy(simulatedKeystoreInitMs)
                        }
                        afterInitGate.enterAndAwaitRelease(5_000L)
                        afterBackend
                    },
                    prefsProvider = {
                        val created = Prefs(afterBackend)
                        afterConstructorReads = afterBackend.totalReadCalls()
                        created
                    },
                    sdkInt = 34
                )
                assertFalse("Async startup must return before IO backend gate releases", afterInitGate.isReleased())
                val elapsed = afterClock.nowMillis() - startMs
                // Return elapsed main-thread block time before awaiting IO completion
                elapsed to job
            }.let { (elapsed, job) ->
                assertTrue("Background prewarming should enter backendProvider on IO", afterInitGate.awaitEntered(5_000L))
                afterInitGate.release()
                job.join()
                elapsed
            }

            println(
                "ColdStartBenchmark: BEFORE=${beforeMainBlockMs}ms ($beforeReads reads) | " +
                    "AFTER=${afterMainBlockMs}ms ($afterConstructorReads constructor reads, " +
                    "${afterBackend.mainThreadReadCalls.get()} main-thread reads)"
            )

            assertTrue("Baseline eager startup should perform >= 20 reads (was $beforeReads)", beforeReads >= 20)
            assertTrue("Baseline eager startup should block main thread >= 75ms (was ${beforeMainBlockMs}ms)", beforeMainBlockMs >= 75L)
            assertEquals("Optimized Prefs constructor must perform 0 reads", 0, afterConstructorReads)
            assertEquals("Optimized startup must perform 0 reads on fake-main-thread", 0, afterBackend.mainThreadReadCalls.get())
            assertTrue(
                "Optimized main-thread startup (${afterMainBlockMs}ms) must be dramatically faster than baseline (${beforeMainBlockMs}ms)",
                afterMainBlockMs < beforeMainBlockMs / 5
            )
        } finally {
            fakeMainDispatcher.close()
            fakeMainExecutor.shutdownNow()
        }
    }
}
