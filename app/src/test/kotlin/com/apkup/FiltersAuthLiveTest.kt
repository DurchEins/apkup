package com.apkup

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.AppStatusFilter
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.AppsFilterState
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.AppsSortOrder
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.InstallPackageSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.filterAndSortInstalledApps
import com.apkup.data.ui.filterInstalledApps
import com.apkup.data.ui.resolveAppSourceSubFilter
import com.apkup.data.ui.resolveInstallOrigin
import com.apkup.data.ui.shouldShowUpdatedViaPill
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.SelfUpdateRepository
import com.apkup.util.ExternalUpdateTracker
import com.apkup.util.SourceHealthTracker
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FiltersAuthLiveTest {

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
        ExternalUpdateTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
        ExternalUpdateTracker.clear()
    }

    @Test
    fun `SourceHealthTracker updates entriesFlow and calculates rate limit reset`() {
        val now = 1_700_000_000_000L
        val resetEpochSec = (now / 1_000L) + 900L // +15 min
        val cooldown = SourceHealthTracker.recordRateLimitHeaders(
            sourceName = GitHubSource.name,
            remainingRaw = "0",
            totalRaw = "5000",
            resetEpochSecondsRaw = resetEpochSec.toString(),
            nowMillis = now
        )

        assertEquals(900_000L, cooldown)
        val entry = SourceHealthTracker.entriesFlow.value[GitHubSource.name]
        assertNotNull(entry)
        assertEquals(0, entry?.rateLimitRemaining)
        assertEquals(5000, entry?.rateLimitTotal)
        assertEquals(900L, entry?.remainingRateLimitResetSeconds(now))
    }

    @Test
    fun `SelfUpdateRepository sends configured token, handles 304 ETag, and falls back on 429`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.githubToken.put("sample-auth-value-1")
        var capturedAuthHeader: String? = null
        var capturedIfNoneMatch: String? = null
        var apiCallCount = 0

        val releaseJson = """
            [
              {
                "tag_name": "v9.9.9",
                "name": "v9.9.9 (999)",
                "body": "Notes",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "ApkUp-v9.9.9-build999.apk",
                    "size": 12345,
                    "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v9.9.9/ApkUp-v9.9.9-build999.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val urlStr = req.url.toString()
                when {
                    urlStr.contains("api.github.com") -> {
                        apiCallCount++
                        capturedAuthHeader = req.header("Authorization")
                        capturedIfNoneMatch = req.header("If-None-Match")
                        if (apiCallCount == 1) {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .header("ETag", "\"etag-v999\"")
                                .header("x-ratelimit-remaining", "4999")
                                .header("x-ratelimit-limit", "5000")
                                .body(releaseJson.toResponseBody("application/json".toMediaType()))
                                .build()
                        } else if (apiCallCount == 2) {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(304)
                                .message("Not Modified")
                                .body("".toResponseBody(null))
                                .build()
                        } else {
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(429)
                                .message("Too Many Requests")
                                .body("".toResponseBody(null))
                                .build()
                        }
                    }
                    urlStr.endsWith("/releases/latest") -> {
                        val redirectedReq = req.newBuilder()
                            .url("https://github.com/DurchEins/apkup/releases/tag/v10.0.0")
                            .build()
                        Response.Builder()
                            .request(redirectedReq)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("<html></html>".toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    urlStr.contains("/releases/expanded_assets/v10.0.0") -> {
                        val html = """
                            <html><body>
                              <a href="/DurchEins/apkup/releases/download/v10.0.0/ApkUp-v10.0.0-build1000.apk">APK</a>
                            </body></html>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(html.toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected URL in test: $urlStr")
                }
            })
            .build()

        val repo = SelfUpdateRepository(client, Gson(), prefs = prefs)

        val first = repo.checkForUpdate(currentVersionName = "1.48.0+245.abc").getOrNull()
        assertEquals("Bearer sample-auth-value-1", capturedAuthHeader)
        assertEquals("9.9.9", first?.versionName)

        val second = repo.checkForUpdate(currentVersionName = "1.48.0+245.abc").getOrNull()
        assertEquals("\"etag-v999\"", capturedIfNoneMatch)
        assertEquals("9.9.9", second?.versionName)

        val fallback = repo.checkForUpdate(currentVersionName = "1.48.0+245.abc").getOrNull()
        assertEquals("10.0.0", fallback?.versionName)
        assertTrue(fallback?.downloadUrl?.endsWith("ApkUp-v10.0.0-build1000.apk") == true)
    }

    @Test
    fun `Issue #42 and #43 fix prevents Play Store apps from leaking into Git or Sideload`() {
        val now = 1_700_000_000_000L
        val signalPlay = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.0.0",
            versionCode = 700,
            installerPackageName = "com.android.vending",
            lastUpdateTime = now
        )
        val newPipeSideload = AppInstalled(
            name = "NewPipe",
            packageName = "org.schabi.newpipe",
            version = "0.28.0",
            versionCode = 280,
            installerPackageName = "com.google.android.packageinstaller",
            lastUpdateTime = now,
            packageSource = InstallPackageSource.LOCAL_FILE
        )
        val samsungTipsOem = AppInstalled(
            name = "Samsung Tips",
            packageName = "com.samsung.android.tips",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.sec.android.app.samsungapps",
            lastUpdateTime = now - 30L * 24L * 3600L * 1000L
        )
        val whatsappViaApkMirror = AppInstalled(
            name = "WhatsApp",
            packageName = "com.whatsapp",
            version = "2.26.1",
            versionCode = 2261,
            installerPackageName = "com.apkup",
            lastUpdateTime = now
        )

        assertEquals(InstallOrigin.OEM_STORE, samsungTipsOem.installOrigin)
        assertEquals(InstallOrigin.RESTORED, resolveInstallOrigin("com.google.android.apps.restore", false))

        val builtInBindings = mapOf(
            signalPlay.packageName to RepoBinding(type = "github", repo = "signalapp/Signal-Android"),
            newPipeSideload.packageName to RepoBinding(type = "github", repo = "TeamNewPipe/NewPipe")
        )
        val lastSources = mapOf(whatsappViaApkMirror.packageName to ApkMirrorSource.name)

        // Legacy filter check: Play-installed Signal & OEM Samsung Tips must NOT appear in SIDELOAD_ONLY
        val legacyFiltered = filterInstalledApps(
            apps = listOf(signalPlay, newPipeSideload, samsungTipsOem),
            searchQuery = "",
            quickFilter = AppsQuickFilter.SIDELOAD_ONLY,
            nowMillis = now,
            mappedPackages = builtInBindings.keys
        )
        assertEquals(listOf("org.schabi.newpipe"), legacyFiltered.map { it.packageName })

        // New source resolver: Signal stays PLAY_STORE despite built-in GitHub mapping;
        // NewPipe (sideload) becomes GITHUB; WhatsApp (updated via ApkUp from APKMirror) becomes APKMIRROR
        assertEquals(
            AppSourceSubFilter.PLAY_STORE,
            resolveAppSourceSubFilter(signalPlay, builtInBinding = builtInBindings[signalPlay.packageName])
        )
        assertEquals(
            AppSourceSubFilter.GITHUB,
            resolveAppSourceSubFilter(newPipeSideload, builtInBinding = builtInBindings[newPipeSideload.packageName])
        )
        assertEquals(
            AppSourceSubFilter.APKMIRROR,
            resolveAppSourceSubFilter(whatsappViaApkMirror, lastInstalledSourceName = lastSources[whatsappViaApkMirror.packageName])
        )

        // Multi-select OR on sources + AND on status flags
        val multiFiltered = filterInstalledApps(
            apps = listOf(signalPlay, newPipeSideload, samsungTipsOem, whatsappViaApkMirror),
            searchQuery = "",
            filterState = AppsFilterState(
                selectedSources = setOf(AppSourceSubFilter.GITHUB, AppSourceSubFilter.OEM_STORE),
                selectedFlags = setOf(AppStatusFilter.RECENTLY_UPDATED)
            ),
            builtInBindings = builtInBindings,
            lastInstalledUpdateSources = lastSources,
            nowMillis = now
        )
        assertEquals(listOf("org.schabi.newpipe"), multiFiltered.map { it.packageName })
    }

    @Test
    fun `ExternalUpdateTracker reconciles browser fallback updates into lastInstalledUpdateSources`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val update = AppUpdate(
            name = "WhatsApp",
            packageName = "com.whatsapp",
            version = "2.26.2",
            oldVersion = "2.26.1",
            versionCode = 2262L,
            oldVersionCode = 2261L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/whatsapp")
        )
        ExternalUpdateTracker.markOpened(update, oldLastUpdateTime = 1000L, nowMillis = 2000L)

        val installedAfterBrowser = listOf(
            AppInstalled(
                name = "WhatsApp",
                packageName = "com.whatsapp",
                version = "2.26.2",
                versionCode = 2262L,
                installerPackageName = "com.google.android.packageinstaller",
                lastUpdateTime = 5000L
            )
        )
        val reconciled = ExternalUpdateTracker.reconcileInstalledApps(installedAfterBrowser, prefs, nowMillis = 6000L)
        assertEquals(1, reconciled)
        assertEquals("ApkMirror", prefs.readLastInstalledUpdateSourcesSafe()["com.whatsapp"])
        assertEquals(1, prefs.readUpdateHistorySafe().size)
    }

    @Test
    fun `manual source override takes priority and AppWatcher plus merge backup work cleanly`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val playApp = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.1.0",
            versionCode = 710,
            installerPackageName = "com.android.vending"
        )
        prefs.setManualAppSourceOverride(playApp.packageName, AppSourceSubFilter.GITHUB.name)
        val rawOverride = prefs.manualAppSourceOverridesFlow.value[playApp.packageName]
        val parsedOverride = AppSourceSubFilter.entries.first { it.name == rawOverride }
        assertEquals(
            AppSourceSubFilter.GITHUB,
            resolveAppSourceSubFilter(playApp, manualOverrideSubFilter = parsedOverride)
        )
        val filtered = filterInstalledApps(
            apps = listOf(playApp),
            searchQuery = "",
            filterState = AppsFilterState(selectedSources = setOf(AppSourceSubFilter.GITHUB)),
            manualSourceOverrides = prefs.readManualAppSourceOverridesSafe()
        )
        assertEquals(listOf("org.thoughtcrime.securesms"), filtered.map { it.packageName })

        val appWatcherJson = """
            {"apps":[{"packageName":"com.aurora.store","title":"Aurora Store","versionName":"4.6","versionCode":"60"}]}
        """.trimIndent()
        val obtainxJson = """
            {"apps":[{"id":"org.schabi.newpipe","url":"https://github.com/TeamNewPipe/NewPipe","name":"NewPipe"}]}
        """.trimIndent()
        val apkUpBackupJson = """
            {"schemaVersion":2,"watchedApps":[{"packageName":"org.fdroid.fdroid","appName":"F-Droid"}],"manualAppSourceOverrides":{"org.thoughtcrime.securesms":"APKMIRROR"}}
        """.trimIndent()

        assertTrue(com.apkup.util.AppWatcherImporter.isAppWatcherJson(appWatcherJson))
        assertTrue(!com.apkup.util.AppWatcherImporter.isAppWatcherJson(obtainxJson))
        assertTrue(!com.apkup.util.AppWatcherImporter.isAppWatcherJson(apkUpBackupJson))

        val settingsVm = com.apkup.viewmodel.SettingsViewModel(prefs = prefs)
        val awSummary = settingsVm.previewAppWatcherJson(appWatcherJson, installedPackages = emptySet())
        assertNotNull(awSummary)
        settingsVm.applyAppWatcherImport(awSummary!!)
        assertEquals(listOf("com.aurora.store"), prefs.readWatchedAppsSafe().map { it.packageName })

        assertTrue(settingsVm.importBackupJsonDetailed(apkUpBackupJson, mergeMode = true).success)
        assertEquals(
            setOf("com.aurora.store", "org.fdroid.fdroid"),
            prefs.readWatchedAppsSafe().map { it.packageName }.toSet()
        )
        assertEquals("APKMIRROR", prefs.readManualAppSourceOverridesSafe()["org.thoughtcrime.securesms"])

        assertEquals(
            com.apkup.R.drawable.ic_install to "Manual / Browser",
            com.apkup.ui.screen.resolveEffectiveSourceDisplay(
                subFilter = AppSourceSubFilter.MANUAL_SIDELOAD,
                origin = InstallOrigin.PLAY_STORE,
                hasManualOverride = true
            )
        )
        assertEquals(
            com.apkup.R.drawable.ic_install to "Sideload",
            com.apkup.ui.screen.resolveEffectiveSourceDisplay(
                subFilter = AppSourceSubFilter.MANUAL_SIDELOAD,
                origin = InstallOrigin.PLAY_STORE,
                hasManualOverride = false
            )
        )
        assertEquals(
            com.apkup.R.drawable.ic_play to "Google Play",
            com.apkup.ui.screen.resolveEffectiveSourceDisplay(
                subFilter = null,
                origin = InstallOrigin.PLAY_STORE,
                hasManualOverride = false
            )
        )
    }

    @Test
    fun `Issue #42 InstallSourceInfo split, pre-update origin persistence, source sort and Updated via pill`() {
        val playUpdatedByApkUp = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.2.0",
            versionCode = 720,
            installerPackageName = "com.apkup",
            updateOwnerPackageName = "com.android.vending",
            initiatingPackageName = "com.apkup",
            originatingPackageName = "com.android.vending"
        )
        assertEquals(InstallOrigin.PLAY_STORE, playUpdatedByApkUp.installOrigin)
        assertEquals(
            AppSourceSubFilter.PLAY_STORE,
            resolveAppSourceSubFilter(
                app = playUpdatedByApkUp,
                lastInstalledSourceName = ApkMirrorSource.name
            )
        )
        assertTrue(
            shouldShowUpdatedViaPill(
                app = playUpdatedByApkUp,
                resolvedSourceSubFilter = AppSourceSubFilter.PLAY_STORE,
                lastInstalledSourceName = ApkMirrorSource.name
            )
        )

        val persistedOriginApp = AppInstalled(
            name = "FDroidApp",
            packageName = "com.example.fdroidapp",
            version = "1.2",
            versionCode = 12,
            installerPackageName = "com.google.android.packageinstaller",
            persistedOriginalOrigin = InstallOrigin.FDROID.name
        )
        assertEquals(InstallOrigin.FDROID, persistedOriginApp.installOrigin)

        // Unknown custom F-Droid repo name in lastInstalledSourceName maps cleanly to FDROID_CUSTOM
        val customFdroidApp = AppInstalled(
            name = "Cromite",
            packageName = "org.cromite.cromite",
            version = "130.0",
            versionCode = 130,
            installerPackageName = "com.apkup.debug"
        )
        assertEquals(
            AppSourceSubFilter.FDROID_CUSTOM,
            resolveAppSourceSubFilter(
                app = customFdroidApp,
                lastInstalledSourceName = "Cromite Official Repo"
            )
        )

        // AppsSortOrder.SOURCE sorts by resolved AppSourceSubFilter, not raw installOrigin
        val sideloadUpdatedFromGitHub = AppInstalled(
            name = "Alpha",
            packageName = "com.example.alpha",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.apkup"
        )
        val sideloadUnmapped = AppInstalled(
            name = "Beta",
            packageName = "com.example.beta",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.android.shell"
        )
        val sortedBySource = filterAndSortInstalledApps(
            apps = listOf(sideloadUnmapped, sideloadUpdatedFromGitHub, playUpdatedByApkUp),
            searchQuery = "",
            filterState = AppsFilterState(),
            sortOrder = AppsSortOrder.SOURCE,
            lastInstalledUpdateSources = mapOf("com.example.alpha" to GitHubSource.name)
        )
        assertEquals(
            listOf("org.thoughtcrime.securesms", "com.example.alpha", "com.example.beta"),
            sortedBySource.map { it.packageName }
        )

        // Backup round-trip for originalInstallOrigins and lastInstalledUpdateSources
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.recordOriginalInstallOriginIfAbsent("org.thoughtcrime.securesms", InstallOrigin.PLAY_STORE)
        prefs.recordLastInstalledUpdateSource("org.thoughtcrime.securesms", ApkMirrorSource.name)
        val vm = com.apkup.viewmodel.SettingsViewModel(prefs = prefs)
        val exported = vm.exportBackupJson()
        assertTrue(exported.contains("\"originalInstallOrigins\""))
        assertTrue(exported.contains("\"lastInstalledUpdateSources\""))

        val targetPrefs = Prefs(InMemoryPrefsBackend())
        val targetVm = com.apkup.viewmodel.SettingsViewModel(prefs = targetPrefs)
        assertTrue(targetVm.importBackupJsonDetailed(exported, mergeMode = false).success)
        assertEquals("PLAY_STORE", targetPrefs.readOriginalInstallOriginsSafe()["org.thoughtcrime.securesms"])
        assertEquals("ApkMirror", targetPrefs.readLastInstalledUpdateSourcesSafe()["org.thoughtcrime.securesms"])
    }
}
