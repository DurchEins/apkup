package com.apkup.widget

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import com.apkup.data.ui.CachedAppUpdateDto
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.worker.PendingBroadcastHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesWidgetProviderTest {

    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private class ActionIntent(private val customAction: String?) : Intent() {
        override fun getAction(): String? = customAction
    }

    private fun dto(
        packageName: String,
        version: String = "2.0.0",
        versionCode: Long = 20L,
        oldVersionCode: Long = 10L,
        sourceName: String = GitHubSource.name
    ) = CachedAppUpdateDto(
        name = packageName,
        packageName = packageName,
        version = version,
        oldVersion = "1.0.0",
        versionCode = versionCode,
        oldVersionCode = oldVersionCode,
        sourceName = sourceName
    )

    @Test
    fun `WidgetRefreshReceiver ignores unrelated and null intent actions`() {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val events = mutableListOf<String>()
            var goAsyncCalls = 0

            val receiver = WidgetRefreshReceiver(
                notifyWidgetDataChanged = { _, isChecking -> events.add("notify:$isChecking") },
                launchImmediate = { events.add("launch") }
            ).apply {
                ioScopeOverride = scope
                ioDispatcher = dispatcher
                goAsyncFactory = {
                    goAsyncCalls++
                    null
                }
            }

            val context = StubContext()
            receiver.onReceive(context, ActionIntent("com.apkup.action.OTHER"))
            receiver.onReceive(context, ActionIntent(null))
            receiver.onReceive(context, null)
            dispatcher.scheduler.advanceUntilIdle()

            assertTrue(events.isEmpty())
            assertEquals(0, goAsyncCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `WidgetRefreshReceiver marks checking and launches immediate worker on refresh action`() {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val events = mutableListOf<String>()
            var finishedCount = 0

            val receiver = WidgetRefreshReceiver(
                notifyWidgetDataChanged = { _, isChecking -> events.add("notify:$isChecking") },
                launchImmediate = { events.add("launch") }
            ).apply {
                ioScopeOverride = scope
                ioDispatcher = dispatcher
                goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            finishedCount++
                        }
                    }
                }
            }

            receiver.onReceive(StubContext(), ActionIntent(UpdatesWidgetProvider.ACTION_REFRESH_WIDGET))
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals(listOf("notify:true", "launch"), events)
            assertEquals(1, finishedCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `WidgetRefreshReceiver resets isChecking to false when launchImmediate throws`() {
        val dispatcher = StandardTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val events = mutableListOf<String>()
            var finishedCount = 0

            val receiver = WidgetRefreshReceiver(
                notifyWidgetDataChanged = { _, isChecking -> events.add("notify:$isChecking") },
                launchImmediate = {
                    events.add("launch:fail")
                    throw IllegalStateException("WorkManager not initialized")
                }
            ).apply {
                ioScopeOverride = scope
                ioDispatcher = dispatcher
                goAsyncFactory = {
                    object : PendingBroadcastHandle {
                        override fun finish() {
                            finishedCount++
                        }
                    }
                }
            }

            receiver.onReceive(StubContext(), ActionIntent(UpdatesWidgetProvider.ACTION_REFRESH_WIDGET))
            dispatcher.scheduler.advanceUntilIdle()

            assertEquals(listOf("notify:true", "launch:fail", "notify:false"), events)
            assertEquals(1, finishedCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `countVisibleWidgetUpdates returns zero for null, empty, blank packageName, and watched-only entries`() {
        val prefs = Prefs(InMemoryPrefsBackend())

        assertEquals(0, countVisibleWidgetUpdates(null, prefs))
        assertEquals(
            0,
            countVisibleWidgetUpdates(
                CachedUpdateSnapshot(timestampMillis = 1_700_000_000_000L, updates = emptyList()),
                prefs
            )
        )

        val snapshot = CachedUpdateSnapshot(
            timestampMillis = 1_700_000_000_000L,
            updates = listOf(
                dto(packageName = ""),
                dto(packageName = "   "),
                dto(packageName = "com.example.watched", oldVersionCode = -1L)
            )
        )
        assertEquals(0, countVisibleWidgetUpdates(snapshot, prefs))
    }

    @Test
    fun `countVisibleWidgetUpdates respects ignoreAppsFilterActive and ignoreVersionsFilterActive toggles`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val legacyIgnored = dto(packageName = "com.example.legacy", version = "2.0.0", versionCode = 20L)
        val structuredIgnored = dto(packageName = "com.example.structured", version = "3.1.0", versionCode = 31L)
        val ignoredApp = dto(packageName = "com.example.ignoredapp", version = "1.5.0", versionCode = 15L)
        val normalApp = dto(packageName = "com.example.normal", version = "1.2.0", versionCode = 12L)

        val legacyHash = "${legacyIgnored.sourceName}.${legacyIgnored.packageName}.${legacyIgnored.versionCode}.${legacyIgnored.version}".hashCode()
        prefs.ignoredVersions.put(listOf(legacyHash))
        prefs.addIgnoredVersionEntry(
            IgnoredVersionEntry(
                packageName = structuredIgnored.packageName,
                appName = structuredIgnored.name,
                version = structuredIgnored.version,
                versionCode = structuredIgnored.versionCode,
                sourceName = structuredIgnored.sourceName
            )
        )
        prefs.addIgnoredApp(ignoredApp.packageName)

        val snapshot = CachedUpdateSnapshot(
            timestampMillis = 1_700_000_000_000L,
            updates = listOf(legacyIgnored, structuredIgnored, ignoredApp, normalApp)
        )

        // Default: both filters active -> only normalApp visible
        assertEquals(1, countVisibleWidgetUpdates(snapshot, prefs))

        // Disable ignoreAppsFilterActive -> ignoredApp becomes visible
        prefs.ignoreAppsFilterActive.put(false)
        assertEquals(2, countVisibleWidgetUpdates(snapshot, prefs))

        // Disable ignoreVersionsFilterActive as well -> all 4 become visible
        prefs.ignoreVersionsFilterActive.put(false)
        assertEquals(4, countVisibleWidgetUpdates(snapshot, prefs))

        // Re-enable ignoreAppsFilterActive while versions filter stays off -> 3 visible
        prefs.ignoreAppsFilterActive.put(true)
        assertEquals(3, countVisibleWidgetUpdates(snapshot, prefs))
    }

    @Test
    fun `countVisibleWidgetUpdates matches structured IgnoredVersionEntry by versionCode or version string`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val matchedByCode = dto(packageName = "com.example.bycode", version = "4.0.0", versionCode = 400L)
        val matchedByVersion = dto(packageName = "com.example.byver", version = "5.0.0", versionCode = 500L)
        val differentVersion = dto(packageName = "com.example.byver", version = "5.1.0", versionCode = 510L)

        prefs.addIgnoredVersionEntry(
            IgnoredVersionEntry(
                packageName = "com.example.bycode",
                versionCode = 400L,
                version = ""
            )
        )
        prefs.addIgnoredVersionEntry(
            IgnoredVersionEntry(
                packageName = "com.example.byver",
                versionCode = 0L,
                version = "5.0.0"
            )
        )

        val snapshot = CachedUpdateSnapshot(
            timestampMillis = 1_700_000_000_000L,
            updates = listOf(matchedByCode, matchedByVersion, differentVersion)
        )
        assertEquals(1, countVisibleWidgetUpdates(snapshot, prefs))
    }

    @Test
    fun `countVisibleWidgetUpdates applies global pre-release setting and per-app overrides`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val defaultBeta = dto(packageName = "com.example.beta.default", version = "2.0.0-beta1", versionCode = 20L)
        val allowedBeta = dto(packageName = "com.example.beta.allow", version = "2.0.0-beta2", versionCode = 21L)
        val blockedRc = dto(packageName = "com.example.rc.block", version = "3.0.0-rc1", versionCode = 30L)
        val stable = dto(packageName = "com.example.stable", version = "1.4.0", versionCode = 14L)

        prefs.setAppPreReleaseOverride(allowedBeta.packageName, PreReleaseOverride.ALLOW)
        prefs.setAppPreReleaseOverride(blockedRc.packageName, PreReleaseOverride.BLOCK)

        val snapshot = CachedUpdateSnapshot(
            timestampMillis = 1_700_000_000_000L,
            updates = listOf(defaultBeta, allowedBeta, blockedRc, stable)
        )

        // Global pre-releases OFF: stable + allowedBeta = 2
        prefs.includePreReleasesGlobal.put(false)
        assertEquals(2, countVisibleWidgetUpdates(snapshot, prefs))

        // Global pre-releases ON: stable + allowedBeta + defaultBeta = 3 (blockedRc still blocked)
        prefs.includePreReleasesGlobal.put(true)
        assertEquals(3, countVisibleWidgetUpdates(snapshot, prefs))
    }

    @Test
    fun `countVisibleWidgetUpdates excludes snoozed updates`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val snoozed = dto(packageName = "com.example.snoozed", version = "2.5.0", versionCode = 25L)
        val visible = dto(packageName = "com.example.visible", version = "2.6.0", versionCode = 26L)

        prefs.snoozeUpdate(
            packageName = snoozed.packageName,
            appName = snoozed.name,
            version = snoozed.version,
            versionCode = snoozed.versionCode,
            durationMillis = 60_000L
        )

        val snapshot = CachedUpdateSnapshot(
            timestampMillis = 1_700_000_000_000L,
            updates = listOf(snoozed, visible)
        )
        assertEquals(1, countVisibleWidgetUpdates(snapshot, prefs))
    }
}
