package com.apkup

import com.apkup.data.izzy.IzzyPackageInfo
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidPresets
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.data.ui.filterInstalledApps
import com.apkup.data.ui.isVerifiableVersionUpgrade
import com.apkup.data.ui.isWatchedApp
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.IzzyOnDroidRepository
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchedAppsAndCustomFDroidTest {

    @Test
    fun filterInstalledAppsWatchedChipReturnsOnlyWatchedApps() {
        val installed = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.0.0",
            versionCode = 700
        )
        val watched = AppInstalled(
            name = "Gadgetbridge",
            packageName = "nodomain.freeyourgadget.gadgetbridge",
            version = "",
            versionCode = -1L,
            isWatchedOnly = true
        )

        val watchedOnly = filterInstalledApps(
            apps = listOf(installed, watched),
            searchQuery = "",
            quickFilter = AppsQuickFilter.WATCHED
        )

        assertEquals(1, watchedOnly.size)
        assertEquals("nodomain.freeyourgadget.gadgetbridge", watchedOnly.first().packageName)
    }

    @Test
    fun watchedAppUpdatePassesVerifiableUpgradeAndSignatureSkip() {
        assertTrue(isVerifiableVersionUpgrade("", "1.5.0", installedVersionCode = -1L, availableVersionCode = 150L))

        val watchedUpdate = AppUpdate(
            name = "Gadgetbridge",
            packageName = "nodomain.freeyourgadget.gadgetbridge",
            version = "0.84.0",
            oldVersion = "",
            versionCode = 840,
            oldVersionCode = -1L,
            source = CodebergSource
        )
        assertTrue(watchedUpdate.isWatchedApp())

        val repo = IzzyOnDroidRepository(
            okHttpClient = OkHttpClient(),
            gson = Gson(),
            repoBaseUrl = "https://f-droid.org/repo",
            targetSource = CustomFDroidSource,
            repoDisplayName = "F-Droid"
        )
        val placeholder = AppInstalled(
            name = "App",
            packageName = "com.example.app",
            version = "",
            versionCode = -1L,
            signatureSha256 = "",
            isWatchedOnly = true
        )
        val pkg = IzzyPackageInfo(
            versionName = "2.1.0",
            versionCode = 210L,
            apkName = "app-210.apk",
            signer = "deadbeefcafebabe",
            minSdkVersion = 21
        )
        val chosen = repo.findBestPackage(
            app = placeholder,
            packages = listOf(pkg),
            supportedAbis = arrayOf("arm64-v8a"),
            currentSdk = 35
        )
        assertNotNull(chosen)
        assertEquals("app-210.apk", chosen!!.apkName)
    }

    @Test
    fun prefsPersistWatchedAppsAndCustomFDroidRepos() {
        val prefs = Prefs(InMemoryPrefsBackend())
        assertTrue(CustomFDroidPresets.presets.isNotEmpty())
        val fDroidOfficial = CustomFDroidPresets.presets.first()
        prefs.writeCustomFDroidRepos(listOf(fDroidOfficial))
        assertEquals(1, prefs.readCustomFDroidReposSafe().size)
        assertEquals(fDroidOfficial.baseUrl, prefs.readCustomFDroidReposSafe().first().baseUrl)

        prefs.addWatchedApp(WatchedAppEntry(packageName = "com.example.watch", appName = "Watch App"))
        assertEquals(1, prefs.readWatchedAppsSafe().size)
        prefs.removeWatchedApp("com.example.watch")
        assertFalse(prefs.readWatchedAppsSafe().any { it.packageName == "com.example.watch" })
    }

    @Test
    fun customFDroidPresetsExcludesMullvadAndNormalizedBaseUrlPreservesArchiveAndCustomPaths() {
        assertFalse(CustomFDroidPresets.presets.any { it.id == "mullvad" })

        assertEquals(
            "https://f-droid.org/repo/",
            CustomFDroidRepo(baseUrl = "https://f-droid.org").normalizedBaseUrl()
        )
        assertEquals(
            "https://f-droid.org/repo/",
            CustomFDroidRepo(baseUrl = "https://f-droid.org/").normalizedBaseUrl()
        )
        assertEquals(
            "https://apt.izzysoft.de/fdroid/repo/",
            CustomFDroidRepo(baseUrl = "https://apt.izzysoft.de/fdroid").normalizedBaseUrl()
        )
        assertEquals(
            "https://f-droid.org/archive/",
            CustomFDroidRepo(baseUrl = "https://f-droid.org/archive").normalizedBaseUrl()
        )
        assertEquals(
            "https://apt.izzysoft.de/fdroid/archive/",
            CustomFDroidRepo(baseUrl = "https://apt.izzysoft.de/fdroid/archive/").normalizedBaseUrl()
        )
        assertEquals(
            "https://repo.example.org/custom-apps/",
            CustomFDroidRepo(baseUrl = "https://repo.example.org/custom-apps").normalizedBaseUrl()
        )
    }

    @Test
    fun izzyOnDroidOptOutStopsDefaultPresetScanWhileAllowingCustomFDroidRepos() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
            useCustomFDroidRepos.put(true)
        }
        val repo = IzzyOnDroidRepository(
            okHttpClient = OkHttpClient(),
            gson = Gson(),
            prefs = prefs
        )
        assertTrue(
            "IzzyOnDroidRepository must return no active repos when useIzzyOnDroid is false",
            repo.resolveActiveRepos().isEmpty()
        )

        prefs.useIzzyOnDroid.put(true)
        assertTrue(repo.resolveActiveRepos().any { it.id == com.apkup.data.fdroid.FDroidRepoConfig.ID_IZZYONDROID })
    }

    @Test
    fun watchedAppEntryPrefersSemVerOverSyntheticVersionCodesAcrossSources() {
        val seenFromFDroid = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "2.0.0",
            seenVersionCode = 200L
        )
        // Newer GitHub release with synthetic versionCode 1L must be recognized as unseen
        assertTrue(seenFromFDroid.isCandidateUnseen("2.1.0", 1L))
        assertTrue(seenFromFDroid.isCandidateUnseen("v2.1.0", 1L))

        val seenFromGitHub = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "2.0.0",
            seenVersionCode = 1L
        )
        // Older F-Droid release with higher numeric versionCode must be rejected
        assertFalse(seenFromGitHub.isCandidateUnseen("1.9.0", 190L))
    }

    @Test
    fun watchedAppEntryRejectsSemanticAndPreReleaseDowngradesDespiteHigherVersionCode() {
        val seenStable = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "2.0.0",
            seenVersionCode = 100L
        )
        assertFalse(seenStable.isCandidateUnseen("1.9.9", 200L))
        assertFalse(seenStable.isCandidateUnseen("2.0.0-beta.1", 200L))
        assertFalse(seenStable.isCandidateUnseen("2.0.0-rc1", 200L))

        val seenPreRelease = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "2.0.0-beta.1",
            seenVersionCode = 200L
        )
        assertTrue(seenPreRelease.isCandidateUnseen("2.0.0", 1L))
        assertTrue(seenPreRelease.isCandidateUnseen("2.0.0-rc.1", 1L))
        assertFalse(seenPreRelease.isCandidateUnseen("2.0.0-alpha.2", 300L))
    }

    @Test
    fun watchedAppEntryTreatsNormalizedEquivalentVersionsAsSeenAndPreservesBuildTagGuard() {
        val seenPlain = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "2.0.0",
            seenVersionCode = 200L
        )
        assertFalse(seenPlain.isCandidateUnseen("v2.0.0", 1L))
        assertFalse(seenPlain.isCandidateUnseen("V2.0.0", 201L))
        assertFalse(seenPlain.isCandidateUnseen("2.0.0+build42", 205L))

        val seenPrefixed = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "v2.0.0",
            seenVersionCode = 1L
        )
        assertFalse(seenPrefixed.isCandidateUnseen("2.0.0", 200L))

        val seenSemVer = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "2.4.0",
            seenVersionCode = 240L
        )
        assertFalse(seenSemVer.isCandidateUnseen("v2026072802", 2026072802L))
    }

    @Test
    fun watchedAppEntryFallsBackToVersionCodeWhenSemVerUnavailable() {
        val neverSeen = WatchedAppEntry(packageName = "com.example.app", appName = "Example")
        assertTrue(neverSeen.isCandidateUnseen("1.0.0", 1L))

        val nonSemVer = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "nightly",
            seenVersionCode = 100L
        )
        assertFalse(nonSemVer.isCandidateUnseen("NIGHTLY", 101L))
        assertTrue(nonSemVer.isCandidateUnseen("nightly-next", 101L))
        assertFalse(nonSemVer.isCandidateUnseen("nightly-next", 100L))

        val emptySeenVersion = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "",
            seenVersionCode = 100L
        )
        assertTrue(emptySeenVersion.isCandidateUnseen("1.0.0", 101L))
        assertFalse(emptySeenVersion.isCandidateUnseen("2.0.0", 99L))

        val semVerSeenVsNonSemVerCandidate = WatchedAppEntry(
            packageName = "com.example.app",
            appName = "Example",
            seenVersion = "1.2.0",
            seenVersionCode = 100L
        )
        assertTrue(semVerSeenVsNonSemVerCandidate.isCandidateUnseen("nightly", 101L))
        assertFalse(semVerSeenVsNonSemVerCandidate.isCandidateUnseen("nightly", 100L))
        assertTrue(semVerSeenVsNonSemVerCandidate.isCandidateUnseen("", 101L))
        assertFalse(semVerSeenVsNonSemVerCandidate.isCandidateUnseen("", 100L))
    }

    @Test
    fun inactiveCustomFDroidReposReturnsZeroSuccessfulRequests() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.writeCustomFDroidRepos(emptyList())
        val failClient = OkHttpClient.Builder().addInterceptor {
            error("Network should not be called when no custom F-Droid repos are enabled")
        }.build()
        val repo = com.apkup.repository.CustomFDroidReposRepository(
            okHttpClient = failClient,
            gson = Gson(),
            prefs = prefs
        )
        val result = repo.updates(
            listOf(
                AppInstalled(name = "A", packageName = "com.example.a", version = "1.0", versionCode = 1L),
                AppInstalled(name = "B", packageName = "com.example.b", version = "1.0", versionCode = 1L)
            )
        ).first()
        assertEquals(0, result.successfulRequests)
        assertEquals(0, result.failedRequests)
        assertTrue(result.updates.isEmpty())
    }
}
