package com.apkup

import android.content.ContextWrapper
import com.apkup.data.apkmirror.AppExistsRequest
import com.apkup.data.apkmirror.AppExistsResponse
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.AppsRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.service.ApkMirrorService
import com.apkup.util.play.PlayHttpClient
import com.google.gson.Gson
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdatesRepositoryCacheRestoreEdgeCasesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createHarness(): Triple<Prefs, RepoMappingManager, UpdatesRepository> {
        val prefs = Prefs(InMemoryPrefsBackend())
        val gson = Gson()
        val httpClient = OkHttpClient()
        val fakeContext = ContextWrapper(null)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val apkMirrorService = object : ApkMirrorService {
            override suspend fun appExists(request: AppExistsRequest): AppExistsResponse =
                AppExistsResponse(_data = emptyList(), status = 200)
        }
        val repo = UpdatesRepository(
            appsRepository = AppsRepository(context = fakeContext, prefs = prefs),
            apkMirrorRepository = ApkMirrorRepository(apkMirrorService, null, httpClient, prefs),
            playRepository = PlayRepository(
                fakeContext,
                PlayHttpClient(Cache(tempFolder.newFolder("play_cache_${System.nanoTime()}"), 1024L * 1024L)),
                gson,
                prefs
            ),
            izzyOnDroidRepository = IzzyOnDroidRepository(null, httpClient, gson, prefs, mappingManager),
            gitHubRepository = GitHubRepository(null, httpClient, gson, prefs, mappingManager),
            gitLabRepository = GitLabRepository(null, httpClient, gson, prefs, mappingManager),
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        return Triple(prefs, mappingManager, repo)
    }

    @Test
    fun `restoreCachedResult returns null on empty snapshot and filters ignored apps and already-installed non-upgrades`() {
        val (_, _, updatesRepo) = createHarness()

        // 1. Uninitialized snapshot (timestampMillis <= 0) returns null
        assertNull(updatesRepo.restoreCachedResult())

        val ignoredPkg = "org.example.ignored"
        val upgradedExternallyPkg = "org.example.external"
        updatesRepo.saveSnapshotToCache(
            result = UpdateCheckResult(
                updates = listOf(
                    AppUpdate(
                        name = "Ignored App",
                        packageName = ignoredPkg,
                        version = "2.0.0",
                        oldVersion = "1.0.0",
                        versionCode = 200L,
                        oldVersionCode = 100L,
                        source = FDroidSource,
                        link = Link.Url("https://f-droid.org/repo/ignored_200.apk")
                    ),
                    AppUpdate(
                        name = "Externally Upgraded",
                        packageName = upgradedExternallyPkg,
                        version = "2.0.0",
                        oldVersion = "1.0.0",
                        versionCode = 200L,
                        oldVersionCode = 100L,
                        source = FDroidSource,
                        link = Link.Url("https://f-droid.org/repo/ext_200.apk")
                    )
                ),
                successfulRequests = 1,
                failedRequests = 0
            ),
            timestampMillis = 1_750_000_000_000L
        )

        val restored = updatesRepo.restoreCachedResult(
            installedApps = listOf(
                AppInstalled(
                    name = "Ignored App",
                    packageName = ignoredPkg,
                    version = "1.0.0",
                    versionCode = 100L,
                    ignored = true
                ),
                AppInstalled(
                    name = "Externally Upgraded",
                    packageName = upgradedExternallyPkg,
                    version = "2.0.0",
                    versionCode = 200L,
                    ignored = false
                )
            )
        )
        assertNotNull(restored)
        assertTrue("Ignored apps and non-upgrades must be filtered out", restored!!.second.updates.isEmpty())
    }

    @Test
    fun `restoreCachedResult filters watched apps by unseen eligibility and watchlist presence`() {
        val (prefs, _, updatesRepo) = createHarness()

        val unseenPkg = "org.example.watched.unseen"
        val seenPkg = "org.example.watched.seen"
        val removedPkg = "org.example.watched.removed"

        prefs.writeWatchedApps(
            listOf(
                WatchedAppEntry(packageName = unseenPkg, appName = "Unseen Watch", seenVersion = "1.0.0", seenVersionCode = 100L),
                WatchedAppEntry(packageName = seenPkg, appName = "Seen Watch", seenVersion = "2.0.0", seenVersionCode = 200L)
            )
        )

        updatesRepo.saveSnapshotToCache(
            result = UpdateCheckResult(
                updates = listOf(
                    AppUpdate(
                        name = "Unseen Watch",
                        packageName = unseenPkg,
                        version = "1.1.0",
                        oldVersion = "",
                        versionCode = 110L,
                        oldVersionCode = -1L,
                        source = GitHubSource,
                        link = Link.Url("https://github.com/org/unseen/releases/download/v1.1.0/app.apk")
                    ),
                    AppUpdate(
                        name = "Seen Watch",
                        packageName = seenPkg,
                        version = "2.0.0",
                        oldVersion = "",
                        versionCode = 200L,
                        oldVersionCode = -1L,
                        source = GitHubSource,
                        link = Link.Url("https://github.com/org/seen/releases/download/v2.0.0/app.apk")
                    ),
                    AppUpdate(
                        name = "Removed Watch",
                        packageName = removedPkg,
                        version = "3.0.0",
                        oldVersion = "",
                        versionCode = 300L,
                        oldVersionCode = -1L,
                        source = GitHubSource,
                        link = Link.Url("https://github.com/org/removed/releases/download/v3.0.0/app.apk")
                    )
                ),
                successfulRequests = 1,
                failedRequests = 0
            ),
            timestampMillis = 1_750_000_100_000L
        )

        // Both installedApps == null (cold snapshot) and installedApps != null must keep only unseen watched app
        val coldRestored = updatesRepo.restoreCachedResult(installedApps = null)
        assertNotNull(coldRestored)
        assertEquals(listOf(unseenPkg), coldRestored!!.second.updates.map { it.packageName })

        val warmRestored = updatesRepo.restoreCachedResult(installedApps = emptyList())
        assertNotNull(warmRestored)
        assertEquals(listOf(unseenPkg), warmRestored!!.second.updates.map { it.packageName })
    }

    @Test
    fun `restoreCachedResult drops signature-incompatible Git source and promotes compatible alternative`() {
        val (_, mappingManager, updatesRepo) = createHarness()
        val pkg = "org.example.sigfallback"
        val installedCertSha = "a".repeat(64)

        val fdroidAlt = AppUpdate(
            name = "Sig Fallback App",
            packageName = pkg,
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 200L,
            oldVersionCode = 100L,
            source = FDroidSource,
            link = Link.Url("https://f-droid.org/repo/sigfallback_200.apk"),
            installOrigin = InstallOrigin.FDROID
        )
        val githubPrimary = AppUpdate(
            name = "Sig Fallback App",
            packageName = pkg,
            version = "2.1.0",
            oldVersion = "1.0.0",
            versionCode = 210L,
            oldVersionCode = 100L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/sigfallback/releases/download/v2.1.0/app.apk"),
            installOrigin = InstallOrigin.FDROID,
            alternativeUpdates = listOf(fdroidAlt)
        )

        updatesRepo.saveSnapshotToCache(
            result = UpdateCheckResult(
                updates = listOf(githubPrimary),
                successfulRequests = 1,
                failedRequests = 0
            ),
            timestampMillis = 1_750_000_200_000L
        )

        // Mark GitHub repo binding signature-incompatible for the installed app's signing certificate
        mappingManager.markSignatureIncompatible(
            packageName = pkg,
            binding = RepoBinding(type = "github", repo = "example/sigfallback"),
            installedSha256 = installedCertSha
        )

        val restored = updatesRepo.restoreCachedResult(
            installedApps = listOf(
                AppInstalled(
                    name = "Sig Fallback App",
                    packageName = pkg,
                    version = "1.0.0",
                    versionCode = 100L,
                    signatureSha256 = installedCertSha,
                    installerPackageName = "org.fdroid.fdroid",
                    persistedOriginalOrigin = InstallOrigin.FDROID.name
                )
            )
        )
        assertNotNull(restored)
        assertEquals(1, restored!!.second.updates.size)
        val promoted = restored.second.updates.single()
        assertEquals(FDroidSource, promoted.source)
        assertEquals("2.0.0", promoted.version)
        assertTrue("Incompatible GitHub alternative must not remain in alternativeUpdates", promoted.alternativeUpdates.isEmpty())
    }
}
