package com.apkup.appfunctions

import android.app.PendingIntent
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Resources
import android.os.Bundle
import com.apkup.automation.AutomationInstallPreflight
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.data.ui.toCachedDto
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.AppsRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.service.ApkMirrorService
import com.apkup.util.AppJournal
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.worker.DownloadCoordinator
import com.google.gson.Gson
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File

class ApkUpAppFunctionExecutorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `all agent automation flags default to false and reset cleanly`() {
        val prefs = Prefs(InMemoryPrefsBackend())

        assertFalse(prefs.agentAutomationMasterEnabled.get())
        assertFalse(prefs.broadcastAutomationEnabled.get())
        assertFalse(prefs.agentAutomationReadCheckEnabled.get())
        assertFalse(prefs.agentAutomationInteractiveAskEnabled.get())
        assertFalse(prefs.agentAutomationInstallOnCommandEnabled.get())

        prefs.agentAutomationMasterEnabled.put(true)
        prefs.broadcastAutomationEnabled.put(true)
        prefs.agentAutomationReadCheckEnabled.put(true)
        prefs.agentAutomationInteractiveAskEnabled.put(true)
        prefs.agentAutomationInstallOnCommandEnabled.put(true)

        prefs.resetAgentAutomationDefaults()

        assertFalse(prefs.agentAutomationMasterEnabled.get())
        assertFalse(prefs.broadcastAutomationEnabled.get())
        assertFalse(prefs.agentAutomationReadCheckEnabled.get())
        assertFalse(prefs.agentAutomationInteractiveAskEnabled.get())
        assertFalse(prefs.agentAutomationInstallOnCommandEnabled.get())
    }

    @Test
    fun `importing backup resets all agent automation flags to false`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val viewModel = SettingsViewModel(prefs = prefs)

        prefs.agentAutomationMasterEnabled.put(true)
        prefs.broadcastAutomationEnabled.put(true)
        prefs.agentAutomationReadCheckEnabled.put(true)
        prefs.agentAutomationInteractiveAskEnabled.put(true)
        prefs.agentAutomationInstallOnCommandEnabled.put(true)

        val backupJson = """
            {
              "schemaVersion": 2,
              "useGitHub": true,
              "agentAutomationMasterEnabled": true,
              "broadcastAutomationEnabled": true,
              "agentAutomationInstallOnCommandEnabled": true
            }
        """.trimIndent()

        val replaceResult = viewModel.importBackupJsonDetailed(backupJson, mergeMode = false)
        assertTrue(replaceResult.success)
        assertFalse(prefs.agentAutomationMasterEnabled.get())
        assertFalse(prefs.broadcastAutomationEnabled.get())
        assertFalse(prefs.agentAutomationReadCheckEnabled.get())
        assertFalse(prefs.agentAutomationInteractiveAskEnabled.get())
        assertFalse(prefs.agentAutomationInstallOnCommandEnabled.get())
        assertFalse(viewModel.broadcastAutomationEnabledFlow.value)

        prefs.agentAutomationMasterEnabled.put(true)
        prefs.broadcastAutomationEnabled.put(true)
        prefs.agentAutomationInstallOnCommandEnabled.put(true)
        val mergeResult = viewModel.importBackupJsonDetailed(backupJson, mergeMode = true)
        assertTrue(mergeResult.success)
        assertFalse(prefs.agentAutomationMasterEnabled.get())
        assertFalse(prefs.broadcastAutomationEnabled.get())
        assertFalse(prefs.agentAutomationInstallOnCommandEnabled.get())
        assertFalse(viewModel.broadcastAutomationEnabledFlow.value)
    }

    @Test
    fun `all six functions fail closed when master or specific capability flags are disabled`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val harness = createHarness(prefs)

        assertThrowsDenied { harness.executor.getPendingUpdates() }
        assertThrowsDenied { harness.executor.checkForUpdates() }
        assertThrowsDenied { harness.executor.getInstalledAppsStatus() }
        assertThrowsDenied { harness.executor.getLastUpdateFailures() }
        assertThrowsDenied { harness.executor.requestUpdateInstall("org.mozilla.firefox") }
        assertThrowsDenied { harness.executor.openAppScreen("updates") }

        // Enabling only Master + Read/Check must still block Install and Interactive navigation.
        prefs.agentAutomationMasterEnabled.put(true)
        prefs.agentAutomationReadCheckEnabled.put(true)
        assertThrowsDenied { harness.executor.requestUpdateInstall("org.mozilla.firefox") }
        assertThrowsDenied { harness.executor.openAppScreen("updates") }

        // Disabling Master must block everything even if sub-flags stay true.
        prefs.agentAutomationMasterEnabled.put(false)
        prefs.agentAutomationInteractiveAskEnabled.put(true)
        prefs.agentAutomationInstallOnCommandEnabled.put(true)
        assertThrowsDenied { harness.executor.getPendingUpdates() }
        assertThrowsDenied { harness.executor.openAppScreen("updates") }
        assertThrowsDenied { harness.executor.requestUpdateInstall("org.mozilla.firefox") }
    }

    @Test
    fun `read and check functions filter ignored apps wait for final emission and redact failure tokens`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
        }
        val installed = listOf(
            AppInstalled(
                name = "Firefox",
                packageName = "org.mozilla.firefox",
                version = "132.0",
                versionCode = 100L,
                isSystemApp = false
            ),
            AppInstalled(
                name = "Ignored App",
                packageName = "com.example.ignored",
                version = "1.0.0",
                versionCode = 10L,
                ignored = true,
                isSystemApp = false
            ),
            AppInstalled(
                name = "System Phone",
                packageName = "com.android.phone",
                version = "16",
                versionCode = 36L,
                isSystemApp = true
            )
        )
        val firefoxUpdate = AppUpdate(
            name = "Firefox",
            packageName = "org.mozilla.firefox",
            version = "133.0",
            oldVersion = "132.0",
            versionCode = 101L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/mozilla/firefox/releases/download/133.0/app.apk", size = 1024L)
        )
        val ignoredUpdate = AppUpdate(
            name = "Ignored App",
            packageName = "com.example.ignored",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/ignored/releases/download/2.0.0/app.apk", size = 512L)
        )

        prefs.ignoredApps.put(listOf("com.example.ignored"))
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 123456789L,
                updates = listOf(firefoxUpdate.toCachedDto(), ignoredUpdate.toCachedDto())
            )
        )

        val journal = AppJournal(journalFile = tempFolder.newFile("journal.log"), persistDebounceMs = 5_000L).apply {
            log("Updates", "Started update check")
            log("GitHub", "Request failed with token ghp_secret1234567890")
        }

        val harness = createHarness(
            prefs = prefs,
            journal = journal,
            installedApps = installed,
            updateFlowItems = listOf(
                UpdateCheckResult(updates = emptyList(), successfulRequests = 0, failedRequests = 0, isChecking = true),
                UpdateCheckResult(updates = listOf(firefoxUpdate, ignoredUpdate), successfulRequests = 2, failedRequests = 0, isChecking = false)
            )
        )

        val cached = harness.executor.getPendingUpdates()
        assertEquals(1, cached.totalPendingCount)
        assertEquals(123456789L, cached.checkedAtEpochMillis)
        assertEquals("org.mozilla.firefox", cached.updates.single().packageName)
        assertTrue(cached.updates.single().isDirectInstallable)

        val liveCheck = harness.executor.checkForUpdates()
        assertEquals(1, liveCheck.totalPendingCount)
        assertEquals(2, liveCheck.successfulSources)
        assertEquals("133.0", liveCheck.updates.single().availableVersion)

        val userAppsOnly = harness.executor.getInstalledAppsStatus(query = "fire", includeSystemApps = false)
        assertEquals(1, userAppsOnly.totalMatchedCount)
        assertEquals("org.mozilla.firefox", userAppsOnly.apps.single().packageName)

        val withSystem = harness.executor.getInstalledAppsStatus(query = null, includeSystemApps = true)
        assertEquals(3, withSystem.totalMatchedCount)

        val failures = harness.executor.getLastUpdateFailures()
        assertEquals(1, failures.totalFailureCount)
        assertFalse(failures.failures.single().summary.contains("ghp_secret1234567890"))

        val directRedacted = harness.executor.parseJournalFailureEntry(
            "2026-12-14 | GitHub | Request failed with token ghp_secret1234567890"
        )
        assertTrue(directRedacted != null)
        assertFalse(directRedacted!!.summary.contains("ghp_secret1234567890"))
        assertTrue(directRedacted.summary.contains("[redacted]"))
    }

    @Test
    fun `requestUpdateInstall queues direct updates respects browser-only APKMirror and validates inputs`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            directApkMirrorDownloads.put(false)
        }
        val installed = listOf(
            AppInstalled("Direct App", "com.example.direct", "1.0", 1L),
            AppInstalled("Browser App", "com.example.browser", "1.0", 1L)
        )
        val directUpdate = AppUpdate(
            name = "Direct App",
            packageName = "com.example.direct",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/direct/releases/download/2.0/app.apk", size = 1024L)
        )
        val browserOnlyUpdate = AppUpdate(
            name = "Browser App",
            packageName = "com.example.browser",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/browser/2-0/", size = 0L)
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 999L,
                updates = listOf(directUpdate.toCachedDto(), browserOnlyUpdate.toCachedDto())
            )
        )

        var scheduledCount = 0
        val harness = createHarness(
            prefs = prefs,
            installedApps = installed,
            onWorkScheduled = { scheduledCount++ }
        )

        assertThrowsInvalidArg { harness.executor.requestUpdateInstall("not a package!") }
        assertThrowsNotFound { harness.executor.requestUpdateInstall("com.example.missing") }

        val queued = harness.executor.requestUpdateInstall("com.example.direct")
        assertEquals("QUEUED", queued.status)
        assertTrue(queued.requiresUserConfirmation)
        assertEquals(1, scheduledCount)

        val browserOnly = harness.executor.requestUpdateInstall("com.example.browser")
        assertEquals("BROWSER_REQUIRED", browserOnly.status)
        assertTrue(browserOnly.requiresUserConfirmation)
        assertEquals(1, scheduledCount)
    }

    @Test
    fun `requestUpdateInstall rejects watchlist apps and still queues installed app updates`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        prefs.writeWatchedApps(
            listOf(
                WatchedAppEntry(
                    packageName = "com.example.watched",
                    appName = "Watched App"
                )
            )
        )
        val installed = listOf(
            AppInstalled("Installed App", "com.example.installed", "1.0.0", 10L)
        )
        val watchedUpdate = AppUpdate(
            name = "Watched App",
            packageName = "com.example.watched",
            version = "1.0.0",
            oldVersion = "",
            versionCode = 100L,
            oldVersionCode = -1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/watched/releases/download/1.0.0/app.apk", size = 1024L)
        )
        val installedUpdate = AppUpdate(
            name = "Installed App",
            packageName = "com.example.installed",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/installed/releases/download/2.0.0/app.apk", size = 1024L)
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 999L,
                updates = listOf(watchedUpdate.toCachedDto(), installedUpdate.toCachedDto())
            )
        )

        var scheduledCount = 0
        val harness = createHarness(
            prefs = prefs,
            installedApps = installed,
            onWorkScheduled = { scheduledCount++ }
        )

        // Read path still exposes watchlist items with isWatchedOnly = true.
        val pending = harness.executor.getPendingUpdates()
        assertEquals(2, pending.totalPendingCount)
        assertTrue(pending.updates.first { it.packageName == "com.example.watched" }.isWatchedOnly)

        // Install path must deny watchlist apps without scheduling a download.
        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.watched") }
        assertEquals(0, scheduledCount)

        // Regular installed app updates continue to queue normally.
        val queued = harness.executor.requestUpdateInstall("com.example.installed")
        assertEquals("QUEUED", queued.status)
        assertEquals(1, scheduledCount)
    }

    @Test
    fun `requestUpdateInstall rejects stale cached entries when installed apps cannot be verified`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
        }
        val staleUpdate = AppUpdate(
            name = "Uninstalled App",
            packageName = "com.example.uninstalled",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 20L,
            oldVersionCode = 10L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/uninstalled/releases/download/2.0.0/app.apk", size = 1024L)
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 999L,
                updates = listOf(staleUpdate.toCachedDto())
            )
        )

        var scheduledCount = 0
        val harness = createHarness(
            prefs = prefs,
            installedAppsResult = Result.failure(IllegalStateException("PackageManager unavailable")),
            onWorkScheduled = { scheduledCount++ }
        )

        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.uninstalled") }
        assertEquals(0, scheduledCount)
    }

    @Test
    fun `openAppScreen validates destinations and packages when interactive opt-in is enabled`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInteractiveAskEnabled.put(true)
        }
        val recorded = mutableListOf<Pair<String, String?>>()
        val harness = createHarness(
            prefs = prefs,
            onNavigationIntent = { dest, pkg -> recorded.add(dest to pkg) }
        )

        assertThrowsInvalidArg { harness.executor.openAppScreen("secrets") }
        assertThrowsInvalidArg { harness.executor.openAppScreen("updates", "bad pkg") }

        val result = harness.executor.openAppScreen("  UPDATES ", " org.mozilla.firefox ")
        assertEquals("updates", result.destination)
        assertEquals("updates" to "org.mozilla.firefox", recorded.single())
    }

    @Test
    fun `requestUpdateInstall aborts before download when install permission is missing and no silent installer is ready`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            useShizukuInstaller.put(true)
        }
        val installed = listOf(AppInstalled("Direct App", "com.example.direct", "1.0", 1L))
        val directUpdate = AppUpdate(
            name = "Direct App",
            packageName = "com.example.direct",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/direct/releases/download/2.0/app.apk", size = 1024L)
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 999L,
                updates = listOf(directUpdate.toCachedDto())
            )
        )

        var scheduledCount = 0
        val harness = createHarness(
            prefs = prefs,
            installedApps = installed,
            onWorkScheduled = { scheduledCount++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { false },
                isSilentInstallerConfiguredProvider = { true },
                isSilentInstallerReadyProvider = { false }
            )
        )

        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.direct") }
        assertEquals("Download must not be enqueued when preflight fails", 0, scheduledCount)
    }

    @Test
    fun `requestUpdateInstall reports requiresUserConfirmation from actual silent installer runtime readiness`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            useShizukuInstaller.put(true)
            useRootInstaller.put(false)
        }
        val installed = listOf(AppInstalled("Direct App", "com.example.direct", "1.0", 1L))
        val directUpdate = AppUpdate(
            name = "Direct App",
            packageName = "com.example.direct",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/direct/releases/download/2.0/app.apk", size = 1024L)
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 999L,
                updates = listOf(directUpdate.toCachedDto())
            )
        )

        // 1. Shizuku enabled in prefs, disconnected at runtime, unknown-apps permission granted -> requiresUserConfirmation = true
        var scheduledDisconnected = 0
        val disconnectedHarness = createHarness(
            prefs = prefs,
            installedApps = installed,
            onWorkScheduled = { scheduledDisconnected++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { true },
                isSilentInstallerConfiguredProvider = { true },
                isSilentInstallerReadyProvider = { false }
            )
        )
        val disconnectedResult = disconnectedHarness.executor.requestUpdateInstall("com.example.direct")
        assertEquals("QUEUED", disconnectedResult.status)
        assertTrue(
            "requiresUserConfirmation must be true when silent installer is not ready at runtime",
            disconnectedResult.requiresUserConfirmation
        )
        assertEquals(1, scheduledDisconnected)

        // 2. Shizuku enabled in prefs AND ready at runtime (even without unknown-apps permission) -> requiresUserConfirmation = false
        var scheduledReady = 0
        val readyHarness = createHarness(
            prefs = prefs,
            installedApps = installed,
            onWorkScheduled = { scheduledReady++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { false },
                isSilentInstallerConfiguredProvider = { true },
                isSilentInstallerReadyProvider = { true }
            )
        )
        val readyResult = readyHarness.executor.requestUpdateInstall("com.example.direct")
        assertEquals("QUEUED", readyResult.status)
        assertFalse(
            "requiresUserConfirmation must be false when silent installer is ready at runtime",
            readyResult.requiresUserConfirmation
        )
        assertEquals(1, scheduledReady)
    }

    @Test
    fun `requestUpdateInstall denies Play Store origin apps when configured Shizuku or Root is offline`() = runBlocking {
        val installed = listOf(
            AppInstalled("Play Bank", "com.play.bank", "1.0", 1L),
            AppInstalled("FOSS Reader", "org.foss.reader", "1.0", 1L)
        )
        val playUpdate = AppUpdate(
            name = "Play Bank",
            packageName = "com.play.bank",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/playbank/releases/download/2.0/app.apk", size = 1024L)
        )
        val fossUpdate = AppUpdate(
            name = "FOSS Reader",
            packageName = "org.foss.reader",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2L,
            oldVersionCode = 1L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/foss/releases/download/2.0/app.apk", size = 1024L)
        )

        // 1. Shizuku configured & offline -> Play Store origin app is denied, non-Play app still queues
        val shizukuOfflinePrefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            useShizukuInstaller.put(true)
            useRootInstaller.put(false)
            writeCachedSnapshot(
                CachedUpdateSnapshot(
                    timestampMillis = 999L,
                    updates = listOf(playUpdate.toCachedDto(), fossUpdate.toCachedDto())
                )
            )
        }
        var shizukuOfflineScheduled = 0
        val shizukuOfflineHarness = createHarness(
            prefs = shizukuOfflinePrefs,
            installedApps = installed,
            onWorkScheduled = { shizukuOfflineScheduled++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { true },
                isSilentInstallerConfiguredProvider = { true },
                isSilentInstallerReadyProvider = { false }
            ),
            playStoreOriginChecker = { pkg -> pkg == "com.play.bank" }
        )
        assertThrowsDenied { shizukuOfflineHarness.executor.requestUpdateInstall("com.play.bank") }
        assertEquals("Play Store app must not be enqueued when Shizuku is offline", 0, shizukuOfflineScheduled)

        val fossQueued = shizukuOfflineHarness.executor.requestUpdateInstall("org.foss.reader")
        assertEquals("QUEUED", fossQueued.status)
        assertTrue(fossQueued.requiresUserConfirmation)
        assertEquals(1, shizukuOfflineScheduled)

        // 2. Root configured & offline -> Play Store origin app is denied
        val rootOfflinePrefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            useShizukuInstaller.put(false)
            useRootInstaller.put(true)
            writeCachedSnapshot(
                CachedUpdateSnapshot(
                    timestampMillis = 999L,
                    updates = listOf(playUpdate.toCachedDto())
                )
            )
        }
        var rootOfflineScheduled = 0
        val rootOfflineHarness = createHarness(
            prefs = rootOfflinePrefs,
            installedApps = installed,
            onWorkScheduled = { rootOfflineScheduled++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { true },
                isSilentInstallerConfiguredProvider = { true },
                isSilentInstallerReadyProvider = { false }
            ),
            playStoreOriginChecker = { pkg -> pkg == "com.play.bank" }
        )
        assertThrowsDenied { rootOfflineHarness.executor.requestUpdateInstall("com.play.bank") }
        assertEquals("Play Store app must not be enqueued when Root is offline", 0, rootOfflineScheduled)

        // 3. Shizuku configured & READY -> Play Store origin app queues silently
        var silentReadyScheduled = 0
        val silentReadyHarness = createHarness(
            prefs = shizukuOfflinePrefs,
            installedApps = installed,
            onWorkScheduled = { silentReadyScheduled++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { true },
                isSilentInstallerConfiguredProvider = { true },
                isSilentInstallerReadyProvider = { true }
            ),
            playStoreOriginChecker = { pkg -> pkg == "com.play.bank" }
        )
        val silentResult = silentReadyHarness.executor.requestUpdateInstall("com.play.bank")
        assertEquals("QUEUED", silentResult.status)
        assertFalse(silentResult.requiresUserConfirmation)
        assertEquals(1, silentReadyScheduled)

        // 4. No silent installer configured -> standard installer fallback is allowed
        val standardPrefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            useShizukuInstaller.put(false)
            useRootInstaller.put(false)
            writeCachedSnapshot(
                CachedUpdateSnapshot(
                    timestampMillis = 999L,
                    updates = listOf(playUpdate.toCachedDto())
                )
            )
        }
        var standardScheduled = 0
        val standardHarness = createHarness(
            prefs = standardPrefs,
            installedApps = installed,
            onWorkScheduled = { standardScheduled++ },
            installPreflight = AutomationInstallPreflight(
                canRequestPackageInstallsProvider = { true },
                isSilentInstallerConfiguredProvider = { false },
                isSilentInstallerReadyProvider = { false }
            ),
            playStoreOriginChecker = { pkg -> pkg == "com.play.bank" }
        )
        val standardResult = standardHarness.executor.requestUpdateInstall("com.play.bank")
        assertEquals("QUEUED", standardResult.status)
        assertTrue(standardResult.requiresUserConfirmation)
        assertEquals(1, standardScheduled)
    }

    @Test
    fun `buildDefaultPendingIntent forwards BAL ActivityOptions bundle to 5-arg PendingIntent getActivity`() {
        val fakeContext = createFakeContext(
            tempFolder.newFolder("bal_base"),
            tempFolder.newFolder("bal_cache")
        )
        val expectedBalBundle = Bundle()
        var capturedFlags = 0
        var capturedOptions: Bundle? = null
        var capturedIntent: Intent? = null
        var balProviderCalled = false

        ApkUpAppFunctionExecutor.buildDefaultPendingIntent(
            context = fakeContext,
            destination = "updates",
            packageName = "org.mozilla.firefox",
            balOptionsProvider = {
                balProviderCalled = true
                expectedBalBundle
            },
            pendingIntentCreator = { _, _, intent, flags, options ->
                capturedIntent = intent
                capturedFlags = flags
                capturedOptions = options
                null
            }
        )

        assertTrue("BAL options provider must be invoked", balProviderCalled)
        assertTrue("Exact BAL options bundle must be forwarded to 5-arg PendingIntent.getActivity", capturedOptions === expectedBalBundle)
        assertEquals(PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, capturedFlags)
        assertTrue("Launch intent must be constructed", capturedIntent != null)

        // Also verify production wiring uses SessionInstaller.buildBackgroundActivityLaunchOptions() and 5-arg PendingIntent.getActivity
        val executorFile = File("src/main/kotlin/com/apkup/appfunctions/ApkUpAppFunctionExecutor.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/kotlin/com/apkup/appfunctions/ApkUpAppFunctionExecutor.kt")
        assertTrue("ApkUpAppFunctionExecutor.kt must exist", executorFile.exists())
        val source = executorFile.readText()
        assertTrue(source.contains("SessionInstaller::buildBackgroundActivityLaunchOptions"))
        assertTrue(source.contains("PendingIntent.getActivity(ctx, requestCode, intent, flags, options)"))
    }

    @Test
    fun `ignoredVersions and ignoredVersionEntries filter read results and requestUpdateInstall blocks ignoredApps pairip downgrades and skipped versions`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            agentAutomationMasterEnabled.put(true)
            agentAutomationReadCheckEnabled.put(true)
            agentAutomationInstallOnCommandEnabled.put(true)
            ignoredApps.put(listOf("com.example.ignoredapp"))
        }

        val installed = listOf(
            AppInstalled("Ignored App", "com.example.ignoredapp", "1.0.0", 10L),
            AppInstalled("Pairip App", "com.example.pairip", "1.0.0", 10L),
            AppInstalled("Downgrade App", "com.example.downgrade", "2.0.0", 20L),
            AppInstalled("Legacy Skip App", "com.example.legacyskip", "1.0.0", 10L),
            AppInstalled("Entry Skip App", "com.example.entryskip", "1.0.0", 10L),
            AppInstalled("Clean Upgrade", "com.example.clean", "1.0.0", 10L)
        )

        fun mkUpdate(pkg: String, version: String, versionCode: Long, oldVersion: String = "1.0.0", oldCode: Long = 10L) =
            AppUpdate(
                name = pkg,
                packageName = pkg,
                version = version,
                oldVersion = oldVersion,
                versionCode = versionCode,
                oldVersionCode = oldCode,
                source = GitHubSource,
                link = Link.Url("https://github.com/example/$pkg/releases/download/$version/app.apk", size = 1024L)
            )

        val ignoredAppUpdate = mkUpdate("com.example.ignoredapp", "2.0.0", 20L)
        val pairipUpdate = mkUpdate("com.example.pairip", "2.0.0", 20L)
        val downgradeUpdate = mkUpdate("com.example.downgrade", "1.5.0", 15L, oldVersion = "2.0.0", oldCode = 20L)
        val legacySkippedUpdate = mkUpdate("com.example.legacyskip", "2.0.0", 20L)
        val entrySkippedUpdate = mkUpdate("com.example.entryskip", "3.1.0", 31L)
        val cleanUpdate = mkUpdate("com.example.clean", "2.0.0", 20L)

        // Note: restoreCachedResult suppresses downgrades during snapshot restore unless present in live check or same-code pre-release,
        // so test equal-version non-upgrade (1.0.0 / code 10 -> 1.0.0 / code 10) or inject via snapshot with lower semver on unknown code (-1L)
        val nonUpgradeSameVersion = mkUpdate("com.example.downgrade", "2.0.0", -1L, oldVersion = "2.0.0", oldCode = 20L)

        prefs.ignoredVersions.put(listOf(legacySkippedUpdate.id))
        prefs.ignoredVersionEntries.put(
            listOf(
                com.apkup.data.ui.IgnoredVersionEntry(
                    packageName = "com.example.entryskip",
                    versionCode = 31L,
                    version = "3.1.0"
                )
            )
        )

        val allUpdates = listOf(
            ignoredAppUpdate,
            pairipUpdate,
            nonUpgradeSameVersion,
            legacySkippedUpdate,
            entrySkippedUpdate,
            cleanUpdate
        )
        prefs.writeCachedSnapshot(
            CachedUpdateSnapshot(
                timestampMillis = 555_000L,
                updates = allUpdates.map { it.toCachedDto() }
            )
        )

        var scheduledCount = 0
        val harness = createHarness(
            prefs = prefs,
            installedApps = installed,
            updateFlowItems = listOf(
                UpdateCheckResult(
                    updates = allUpdates + downgradeUpdate,
                    successfulRequests = 1,
                    failedRequests = 0,
                    isChecking = false
                )
            ),
            onWorkScheduled = { scheduledCount++ },
            pairipProtectedChecker = { pkg -> pkg == "com.example.pairip" }
        )

        // 1. Read & live check filter out ignoredApps, ignoredVersions (legacy ID), and ignoredVersionEntries
        val pending = harness.executor.getPendingUpdates()
        val pendingPkgs = pending.updates.map { it.packageName }.toSet()
        assertFalse(pendingPkgs.contains("com.example.ignoredapp"))
        assertFalse(pendingPkgs.contains("com.example.legacyskip"))
        assertFalse(pendingPkgs.contains("com.example.entryskip"))
        assertTrue(pendingPkgs.contains("com.example.clean"))

        val checked = harness.executor.checkForUpdates()
        val checkedPkgs = checked.updates.map { it.packageName }.toSet()
        assertFalse(checkedPkgs.contains("com.example.ignoredapp"))
        assertFalse(checkedPkgs.contains("com.example.legacyskip"))
        assertFalse(checkedPkgs.contains("com.example.entryskip"))
        assertTrue(checkedPkgs.contains("com.example.clean"))

        // 2. Install path blocks ignoredApps, Pairip-protected apps, skipped versions, and defense-in-depth downgrades
        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.ignoredapp") }
        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.pairip") }
        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.legacyskip") }
        assertThrowsDenied { harness.executor.requestUpdateInstall("com.example.entryskip") }
        assertEquals("Blocked install requests must not schedule any download work", 0, scheduledCount)

        // Defense-in-depth downgrade guard when a non-upgrade candidate reaches requestUpdateInstall
        val downgradeHarness = createHarness(
            prefs = prefs,
            installedApps = installed,
            onWorkScheduled = { scheduledCount++ },
            cachedResultOverride = {
                555_000L to UpdateCheckResult(
                    updates = listOf(downgradeUpdate),
                    successfulRequests = 1,
                    failedRequests = 0
                )
            }
        )
        assertThrowsInvalidArg { downgradeHarness.executor.requestUpdateInstall("com.example.downgrade") }
        assertEquals("Downgrade candidate must not schedule any download work", 0, scheduledCount)

        // 3. Clean upgrade still queues normally
        val ok = harness.executor.requestUpdateInstall("com.example.clean")
        assertEquals("QUEUED", ok.status)
        assertEquals(1, scheduledCount)
    }

    private data class Harness(
        val executor: ApkUpAppFunctionExecutor
    )

    private fun createHarness(
        prefs: Prefs,
        journal: AppJournal? = null,
        installedApps: List<AppInstalled> = emptyList(),
        installedAppsResult: Result<List<AppInstalled>>? = null,
        updateFlowItems: List<UpdateCheckResult<AppUpdate>> = emptyList(),
        cachedResultOverride: ((List<AppInstalled>?) -> Pair<Long, UpdateCheckResult<AppUpdate>>?)? = null,
        onWorkScheduled: () -> Unit = {},
        onNavigationIntent: (String, String?) -> Unit = { _, _ -> },
        installPreflight: AutomationInstallPreflight? = null,
        pairipProtectedChecker: (String) -> Boolean = { false },
        playStoreOriginChecker: (String) -> Boolean = { false }
    ): Harness {
        val baseDir = tempFolder.newFolder("af_base_${System.nanoTime()}")
        val cacheDir = tempFolder.newFolder("af_cache_${System.nanoTime()}")
        val fakeContext = createFakeContext(baseDir, cacheDir)
        val httpClient = OkHttpClient.Builder().build()
        val gson = Gson()
        val downloader = Downloader(httpClient, httpClient)
        val installLog = InstallLog()
        val snackBar = SnackBar()
        val stringer = Stringer(fakeContext)
        val installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val resolver = ApkMirrorResolver(client = httpClient, minDelayMs = 0L)
        val coordinator = DownloadCoordinator(
            context = fakeContext,
            downloader = downloader,
            installer = installer,
            installLog = installLog,
            snackBar = snackBar,
            stringer = stringer,
            prefs = prefs,
            apkMirrorResolver = resolver,
            repoMappingManager = mappingManager,
            notificationManager = DownloadNotificationManager(fakeContext),
            workSchedulerOverride = { _, _ -> onWorkScheduled() }
        )
        val appsRepo = AppsRepository(context = fakeContext, prefs = prefs)
        val apkMirrorService = Retrofit.Builder()
            .client(httpClient)
            .baseUrl("https://www.apkmirror.com")
            .addConverterFactory(GsonConverterFactory.create(gson))
            .build()
            .create(ApkMirrorService::class.java)
        val updatesRepo = UpdatesRepository(
            appsRepository = appsRepo,
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, fakeContext.packageManager, httpClient),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("af_play_${System.nanoTime()}"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(fakeContext, httpClient, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val executor = ApkUpAppFunctionExecutor(
            prefs = prefs,
            policy = AgentAutomationPolicy(prefs),
            updatesRepository = updatesRepo,
            appsRepository = appsRepo,
            downloadCoordinator = coordinator,
            installPreflight = installPreflight ?: AutomationInstallPreflight(installer, prefs),
            appJournal = journal,
            pendingIntentFactory = { dest, pkg ->
                onNavigationIntent(dest, pkg)
                null
            },
            installedAppsOverride = { installedAppsResult ?: Result.success(installedApps) },
            updateCheckFlowOverride = { flowOf(*updateFlowItems.toTypedArray()) },
            cachedResultOverride = cachedResultOverride,
            pairipProtectedChecker = pairipProtectedChecker,
            playStoreOriginChecker = playStoreOriginChecker
        )
        return Harness(executor)
    }

    private fun createFakeContext(baseDir: File, cacheDir: File): Context {
        @Suppress("DEPRECATION")
        val stubResources = object : Resources(null, null, null) {
            override fun getString(id: Int): String = "stub"
            override fun getString(id: Int, vararg formatArgs: Any?): String = "stub"
        }
        return object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.apkup"
            override fun getFilesDir(): File = baseDir
            override fun getNoBackupFilesDir(): File = baseDir
            override fun getCacheDir(): File = cacheDir
            override fun getSystemService(name: String): Any? = null
            override fun getResources(): Resources = stubResources
        }
    }

    private suspend fun assertThrowsDenied(block: suspend () -> Unit) {
        val thrown = try {
            block()
            null
        } catch (e: ApkUpAgentException.Denied) {
            e
        }
        assertTrue("Expected ApkUpAgentException.Denied, got $thrown", thrown is ApkUpAgentException.Denied)
    }

    private suspend fun assertThrowsInvalidArg(block: suspend () -> Unit) {
        val thrown = try {
            block()
            null
        } catch (e: ApkUpAgentException.InvalidArgument) {
            e
        }
        assertTrue("Expected ApkUpAgentException.InvalidArgument, got $thrown", thrown is ApkUpAgentException.InvalidArgument)
    }

    private suspend fun assertThrowsNotFound(block: suspend () -> Unit) {
        val thrown = try {
            block()
            null
        } catch (e: ApkUpAgentException.NotFound) {
            e
        }
        assertTrue("Expected ApkUpAgentException.NotFound, got $thrown", thrown is ApkUpAgentException.NotFound)
    }
}
