package com.apkup

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.AppsFilterState
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.InstallOriginConfidence
import com.apkup.data.ui.InstallPackageSource
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.computeAppSourceSubFilterDistribution
import com.apkup.data.ui.filterInstalledApps
import com.apkup.data.ui.hasPotentialSignatureConflict
import com.apkup.data.ui.isPersistableStoreOrigin
import com.apkup.data.ui.resolveAppSourceSubFilter
import com.apkup.data.ui.resolveInstallOrigin
import com.apkup.data.ui.shouldShowUpdatedViaPill
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.seedMissingStoreOrigins
import com.apkup.ui.screen.canOpenAppInPlayStore
import com.apkup.ui.screen.resolveEffectiveSourceDisplay
import com.apkup.util.ExternalUpdateTracker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InstallOriginAndFilterParityTest {

    @Before
    fun setUp() {
        ExternalUpdateTracker.clear()
    }

    @After
    fun tearDown() {
        ExternalUpdateTracker.clear()
    }

    @Test
    fun `persistedOriginalOrigin takes priority over live sideload or self installer while live metadata stays observable`() {
        val playAppUpdatedViaApkUp = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.5.0",
            versionCode = 750,
            installerPackageName = "com.apkup",
            initiatingPackageName = "com.apkup",
            originatingPackageName = "com.google.android.packageinstaller",
            persistedOriginalOrigin = InstallOrigin.PLAY_STORE.name,
            packageSource = InstallPackageSource.STORE
        )

        assertEquals(InstallOrigin.PLAY_STORE, playAppUpdatedViaApkUp.installOrigin)
        assertEquals(InstallOrigin.UNKNOWN, playAppUpdatedViaApkUp.liveInstallOrigin)
        assertEquals(InstallOriginConfidence.HIGH, playAppUpdatedViaApkUp.originConfidence)

        // Even if a user later sideloads an APK over a persisted Play app, original store origin wins
        val playAppOverwrittenByLocalApk = AppInstalled(
            name = "Maps",
            packageName = "com.google.android.apps.maps",
            version = "11.0",
            versionCode = 110,
            installerPackageName = "com.google.android.packageinstaller",
            persistedOriginalOrigin = InstallOrigin.PLAY_STORE.name,
            packageSource = InstallPackageSource.LOCAL_FILE
        )
        assertEquals(InstallOrigin.PLAY_STORE, playAppOverwrittenByLocalApk.installOrigin)
        assertEquals(InstallOrigin.SIDELOAD, playAppOverwrittenByLocalApk.liveInstallOrigin)
        assertEquals(InstallPackageSource.LOCAL_FILE, playAppOverwrittenByLocalApk.packageSource)

        // Non-store persisted values (SIDELOAD/SYSTEM/UNKNOWN/RESTORED) must NEVER override live store metadata
        for (nonStore in listOf(
            InstallOrigin.SIDELOAD,
            InstallOrigin.SYSTEM,
            InstallOrigin.UNKNOWN,
            InstallOrigin.RESTORED
        )) {
            assertFalse(nonStore.isPersistableStoreOrigin())
            assertEquals(
                InstallOrigin.FDROID,
                resolveInstallOrigin(
                    installerPackageName = "org.fdroid.fdroid",
                    persistedOriginalOrigin = nonStore.name
                )
            )
        }
    }

    @Test
    fun `restore agents map to RESTORED without polluting OEM_STORE and respect real update owner`() {
        val restoreAgents = listOf(
            "com.google.android.apps.restore",
            "com.android.backupconfirm",
            "com.samsung.android.smartswitchassistant",
            "com.sec.android.easyMover",
            "com.sec.android.easymover"
        )
        for (agent in restoreAgents) {
            val restoredApp = AppInstalled(
                name = "RestoredApp",
                packageName = "com.example.restored",
                version = "1.0",
                versionCode = 1,
                installerPackageName = agent
            )
            assertEquals("Expected RESTORED for $agent", InstallOrigin.RESTORED, restoredApp.installOrigin)
            assertFalse(hasPotentialSignatureConflict(restoredApp.installOrigin, PlaySource))
            assertEquals(
                R.drawable.ic_system to "Restored",
                resolveEffectiveSourceDisplay(AppSourceSubFilter.MANUAL_SIDELOAD, restoredApp.installOrigin)
            )
        }

        // If Android also preserved updateOwnerPackageName as Play Store during restore, genuine store wins
        val restoredWithPlayOwner = AppInstalled(
            name = "RestoredPlayApp",
            packageName = "com.example.restoredplay",
            version = "2.0",
            versionCode = 2,
            installerPackageName = "com.google.android.apps.restore",
            updateOwnerPackageName = "com.android.vending"
        )
        assertEquals(InstallOrigin.PLAY_STORE, restoredWithPlayOwner.installOrigin)

        // OEM store variants remain OEM_STORE
        val oemInstallers = listOf(
            "com.sec.android.app.samsungapps",
            "com.xiaomi.mipicks",
            "com.xiaomi.discover",
            "com.huawei.appmarket",
            "com.oppo.market",
            "com.heytap.market",
            "com.vivo.appstore",
            "com.amazon.venezia"
        )
        for (oem in oemInstallers) {
            assertEquals("Expected OEM_STORE for $oem", InstallOrigin.OEM_STORE, resolveInstallOrigin(oem))
        }
    }

    @Test
    fun `exact package ID sets prevent false substring matches while preserving legacy Play feedback installer`() {
        // Exact matches work
        assertEquals(InstallOrigin.PLAY_STORE, resolveInstallOrigin("com.android.vending"))
        assertEquals(InstallOrigin.PLAY_STORE, resolveInstallOrigin("com.google.android.feedback"))
        assertEquals(InstallOrigin.FDROID, resolveInstallOrigin("org.fdroid.fdroid"))
        assertEquals(InstallOrigin.FDROID, resolveInstallOrigin("com.looker.droidify"))
        assertEquals(InstallOrigin.FDROID, resolveInstallOrigin("com.machiav3lli.fdroid"))
        assertEquals(InstallOrigin.APKMIRROR, resolveInstallOrigin("com.apkmirror.helper.prod"))
        assertEquals(InstallOrigin.REVANCED, resolveInstallOrigin("app.revanced.manager.flutter"))
        assertEquals(InstallOrigin.REVANCED, resolveInstallOrigin("com.vanced.manager"))

        // Substring lookalikes must NOT match store/ReVanced origins
        val falseSubstrings = listOf(
            "com.example.fdroidclone",
            "org.example.droidify.theme",
            "com.example.apkmirror.unofficial",
            "com.advanced.pdfviewer",
            "com.example.revanced.helper"
        )
        for (pkg in falseSubstrings) {
            assertEquals("Expected UNKNOWN for non-store lookalike $pkg", InstallOrigin.UNKNOWN, resolveInstallOrigin(pkg))
        }
    }

    @Test
    fun `API 33+ packageSource distinguishes real sideloads from UNKNOWN and informs confidence`() {
        val nullInstallerNoEvidence = AppInstalled(
            name = "Mystery",
            packageName = "com.example.mystery",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "",
            packageSource = InstallPackageSource.UNSPECIFIED
        )
        assertEquals(InstallOrigin.UNKNOWN, nullInstallerNoEvidence.installOrigin)
        assertEquals(InstallOriginConfidence.LOW, nullInstallerNoEvidence.originConfidence)
        assertEquals(
            R.drawable.ic_info to "Unknown",
            resolveEffectiveSourceDisplay(AppSourceSubFilter.MANUAL_SIDELOAD, nullInstallerNoEvidence.installOrigin)
        )

        val selfInstallerNoEvidence = AppInstalled(
            name = "SelfUpdated",
            packageName = "com.example.self",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.apkup.debug",
            packageSource = InstallPackageSource.STORE
        )
        assertEquals(InstallOrigin.UNKNOWN, selfInstallerNoEvidence.installOrigin)
        assertEquals(InstallOriginConfidence.MEDIUM, selfInstallerNoEvidence.originConfidence)

        val localFileSideload = AppInstalled(
            name = "LocalApk",
            packageName = "com.example.local",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.google.android.packageinstaller",
            packageSource = InstallPackageSource.LOCAL_FILE
        )
        assertEquals(InstallOrigin.SIDELOAD, localFileSideload.installOrigin)
        assertEquals(InstallOriginConfidence.HIGH, localFileSideload.originConfidence)

        val downloadedFileSideload = AppInstalled(
            name = "BrowserApk",
            packageName = "com.example.browser",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.android.packageinstaller",
            packageSource = InstallPackageSource.DOWNLOADED_FILE
        )
        assertEquals(InstallOrigin.SIDELOAD, downloadedFileSideload.installOrigin)
        assertEquals(InstallOriginConfidence.HIGH, downloadedFileSideload.originConfidence)

        val indirectStoreWithPackageSource = AppInstalled(
            name = "IndirectStore",
            packageName = "com.example.indirect",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.apkup",
            initiatingPackageName = "com.android.vending",
            packageSource = InstallPackageSource.STORE
        )
        assertEquals(InstallOrigin.PLAY_STORE, indirectStoreWithPackageSource.installOrigin)
        assertEquals(InstallOriginConfidence.HIGH, indirectStoreWithPackageSource.originConfidence)

        val indirectStoreWithoutPackageSource = indirectStoreWithPackageSource.copy(
            packageSource = InstallPackageSource.UNSPECIFIED
        )
        assertEquals(InstallOrigin.PLAY_STORE, indirectStoreWithoutPackageSource.installOrigin)
        assertEquals(InstallOriginConfidence.MEDIUM, indirectStoreWithoutPackageSource.originConfidence)
    }

    @Test
    fun `source journey scenarios Play, GitHub, FDroid, Manual, and Restore to ApkUp preserve accurate classification`() {
        val builtInBindings = mapOf(
            "org.thoughtcrime.securesms" to RepoBinding(type = "github", repo = "signalapp/Signal-Android"),
            "org.schabi.newpipe" to RepoBinding(type = "github", repo = "TeamNewPipe/NewPipe")
        )

        // 1. Play -> ApkUp (even with built-in GitHub mapping and ApkMirror update history)
        val playToApkUp = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.6.0",
            versionCode = 760,
            installerPackageName = "com.apkup",
            persistedOriginalOrigin = InstallOrigin.PLAY_STORE.name,
            packageSource = InstallPackageSource.STORE
        )
        val playSub = resolveAppSourceSubFilter(
            app = playToApkUp,
            builtInBinding = builtInBindings[playToApkUp.packageName],
            lastInstalledSourceName = ApkMirrorSource.name
        )
        assertEquals(AppSourceSubFilter.PLAY_STORE, playSub)
        assertTrue(shouldShowUpdatedViaPill(playToApkUp, playSub, ApkMirrorSource.name))

        // 2. GitHub -> ApkUp (sideloaded NewPipe updated via GitHub)
        val githubToApkUp = AppInstalled(
            name = "NewPipe",
            packageName = "org.schabi.newpipe",
            version = "0.28.1",
            versionCode = 281,
            installerPackageName = "com.apkup",
            packageSource = InstallPackageSource.STORE
        )
        assertEquals(
            AppSourceSubFilter.GITHUB,
            resolveAppSourceSubFilter(
                app = githubToApkUp,
                builtInBinding = builtInBindings[githubToApkUp.packageName],
                lastInstalledSourceName = GitHubSource.name
            )
        )

        // 3. F-Droid -> ApkUp (IzzyOnDroid vs Official F-Droid vs Custom Repo preserved)
        val fdroidToApkUp = AppInstalled(
            name = "FossApp",
            packageName = "org.example.foss",
            version = "3.1",
            versionCode = 31,
            installerPackageName = "com.apkup",
            persistedOriginalOrigin = InstallOrigin.FDROID.name
        )
        assertEquals(
            AppSourceSubFilter.IZZY_ON_DROID,
            resolveAppSourceSubFilter(app = fdroidToApkUp, lastInstalledSourceName = IzzyOnDroidSource.name)
        )
        assertEquals(
            AppSourceSubFilter.FDROID_OFFICIAL,
            resolveAppSourceSubFilter(app = fdroidToApkUp, lastInstalledSourceName = FDroidSource.name)
        )
        assertEquals(
            AppSourceSubFilter.FDROID_CUSTOM,
            resolveAppSourceSubFilter(app = fdroidToApkUp, lastInstalledSourceName = CustomFDroidSource.name)
        )

        // 4. Manual -> ApkUp
        val manualInitially = AppInstalled(
            name = "ManualTool",
            packageName = "org.example.manual",
            version = "1.0",
            versionCode = 1,
            installerPackageName = "com.google.android.packageinstaller",
            packageSource = InstallPackageSource.LOCAL_FILE
        )
        assertEquals(AppSourceSubFilter.MANUAL_SIDELOAD, resolveAppSourceSubFilter(manualInitially))
        val manualAfterApkUp = manualInitially.copy(
            installerPackageName = "com.apkup",
            packageSource = InstallPackageSource.STORE
        )
        assertEquals(
            AppSourceSubFilter.APKMIRROR,
            resolveAppSourceSubFilter(manualAfterApkUp, lastInstalledSourceName = ApkMirrorSource.name)
        )

        // 5. Restore -> ApkUp (must not leak into builtIn GitHub or OEM_STORE; respects actual ApkUp update source)
        val restoredSignal = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.4.0",
            versionCode = 740,
            installerPackageName = "com.sec.android.easyMover"
        )
        assertEquals(InstallOrigin.RESTORED, restoredSignal.installOrigin)
        assertEquals(
            AppSourceSubFilter.MANUAL_SIDELOAD,
            resolveAppSourceSubFilter(restoredSignal, builtInBinding = builtInBindings[restoredSignal.packageName])
        )
        assertEquals(
            AppSourceSubFilter.PLAY_STORE,
            resolveAppSourceSubFilter(
                app = restoredSignal.copy(installerPackageName = "com.apkup"),
                builtInBinding = builtInBindings[restoredSignal.packageName],
                lastInstalledSourceName = PlaySource.name
            )
        )
    }

    @Test
    fun `lazy seeding batch-persists genuine store origins without overwriting existing or storing non-store origins`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.recordOriginalInstallOriginIfAbsent("com.existing.play", InstallOrigin.PLAY_STORE)

        val apps = listOf(
            AppInstalled("ExistingPlay", "com.existing.play", "1.0", 1, installerPackageName = "org.fdroid.fdroid"),
            AppInstalled("FreshPlay", "com.fresh.play", "1.0", 1, installerPackageName = "com.android.vending"),
            AppInstalled("FreshFDroid", "com.fresh.fdroid", "1.0", 1, installerPackageName = "com.looker.droidify"),
            AppInstalled("FreshApkMirror", "com.fresh.apkmirror", "1.0", 1, installerPackageName = "com.apkmirror.helper.prod"),
            AppInstalled("FreshOem", "com.fresh.oem", "1.0", 1, installerPackageName = "com.sec.android.app.samsungapps"),
            AppInstalled("Sideload", "com.local.sideload", "1.0", 1, packageSource = InstallPackageSource.LOCAL_FILE),
            AppInstalled("Restored", "com.restored.app", "1.0", 1, installerPackageName = "com.google.android.apps.restore"),
            AppInstalled("Unknown", "com.unknown.app", "1.0", 1),
            AppInstalled("System", "com.system.app", "1.0", 1, isSystemApp = true)
        )

        val seeded = seedMissingStoreOrigins(apps, prefs.readOriginalInstallOriginsSafe(), prefs)
        assertEquals(
            mapOf(
                "com.fresh.play" to InstallOrigin.PLAY_STORE,
                "com.fresh.fdroid" to InstallOrigin.FDROID,
                "com.fresh.apkmirror" to InstallOrigin.APKMIRROR,
                "com.fresh.oem" to InstallOrigin.OEM_STORE
            ),
            seeded
        )

        val stored = prefs.readOriginalInstallOriginsSafe()
        assertEquals("PLAY_STORE", stored["com.existing.play"])
        assertEquals("PLAY_STORE", stored["com.fresh.play"])
        assertEquals("FDROID", stored["com.fresh.fdroid"])
        assertEquals("APKMIRROR", stored["com.fresh.apkmirror"])
        assertEquals("OEM_STORE", stored["com.fresh.oem"])
        assertFalse(stored.containsKey("com.local.sideload"))
        assertFalse(stored.containsKey("com.restored.app"))
        assertFalse(stored.containsKey("com.unknown.app"))
        assertFalse(stored.containsKey("com.system.app"))
    }

    @Test
    fun `ExternalUpdateTracker reconcileInstalledApps requires target version match and refuses false versionCode bumps`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val update = AppUpdate(
            name = "WhatsApp",
            packageName = "com.whatsapp",
            version = "2.26.2",
            oldVersion = "2.26.1",
            versionCode = 2262L,
            oldVersionCode = 2261L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/whatsapp"),
            installOrigin = InstallOrigin.UNKNOWN
        )
        ExternalUpdateTracker.markOpened(update, oldLastUpdateTime = 1_000L, nowMillis = 2_000L, prefs = prefs)

        // Different versionCode (e.g. Play Store updated to 2263 instead of APKMirror 2262) must NOT reconcile
        val wrongVersionCodeApp = AppInstalled(
            name = "WhatsApp",
            packageName = "com.whatsapp",
            version = "2.26.3",
            versionCode = 2263L,
            lastUpdateTime = 5_000L
        )
        assertEquals(0, ExternalUpdateTracker.reconcileInstalledApps(listOf(wrongVersionCodeApp), prefs, nowMillis = 6_000L))
        assertTrue(prefs.readLastInstalledUpdateSourcesSafe().isEmpty())
        assertTrue(prefs.readOriginalInstallOriginsSafe().isEmpty())

        // Exact matching targetVersionCode reconciles cleanly
        val matchingVersionCodeApp = wrongVersionCodeApp.copy(version = "2.26.2", versionCode = 2262L)
        assertEquals(1, ExternalUpdateTracker.reconcileInstalledApps(listOf(matchingVersionCodeApp), prefs, nowMillis = 7_000L))
        assertEquals(ApkMirrorSource.name, prefs.readLastInstalledUpdateSourcesSafe()["com.whatsapp"])

        // When versionCode is unavailable (0L), non-blank targetVersion matching is required
        val noCodeUpdate = AppUpdate(
            name = "NoCode",
            packageName = "com.example.nocode",
            version = "3.0.0",
            oldVersion = "2.0.0",
            versionCode = 0L,
            oldVersionCode = 0L,
            source = GitHubSource,
            link = Link.Url("https://github.com/example/nocode/releases")
        )
        ExternalUpdateTracker.markOpened(noCodeUpdate, oldLastUpdateTime = 10_000L, nowMillis = 11_000L, prefs = prefs)
        val wrongNameApp = AppInstalled("NoCode", "com.example.nocode", version = "2.5.0", versionCode = 0L, lastUpdateTime = 15_000L)
        assertEquals(0, ExternalUpdateTracker.reconcileInstalledApps(listOf(wrongNameApp), prefs, nowMillis = 16_000L))
        val matchingNameApp = wrongNameApp.copy(version = "3.0.0")
        assertEquals(1, ExternalUpdateTracker.reconcileInstalledApps(listOf(matchingNameApp), prefs, nowMillis = 17_000L))
        assertEquals(GitHubSource.name, prefs.readLastInstalledUpdateSourcesSafe()["com.example.nocode"])
    }

    @Test
    fun `Open-in-Store parity and Single-Source-of-Truth filter distribution invariant hold across all origins`() {
        val playByOrigin = AppInstalled("A", "com.a", "1", 1, installerPackageName = "com.android.vending")
        val overriddenToPlay = AppInstalled("B", "com.b", "1", 1, packageSource = InstallPackageSource.LOCAL_FILE)
        val watchedPlay = AppInstalled("C", "com.c", "1", 1, installerPackageName = "com.android.vending", isWatchedOnly = true)
        val fdroidApp = AppInstalled("D", "com.d", "1", 1, installerPackageName = "org.fdroid.fdroid")
        val githubApp = AppInstalled("E", "com.e", "1", 1, packageSource = InstallPackageSource.LOCAL_FILE)
        val oemApp = AppInstalled("F", "com.f", "1", 1, installerPackageName = "com.sec.android.app.samsungapps")
        val restoredApp = AppInstalled("G", "com.g", "1", 1, installerPackageName = "com.google.android.apps.restore")
        val unknownApp = AppInstalled("H", "com.h", "1", 1)
        val revancedApp = AppInstalled("I", "com.i", "1", 1, installerPackageName = "app.revanced.manager.flutter")
        val apkmirrorApp = AppInstalled("J", "com.j", "1", 1, installerPackageName = "com.apkmirror.helper.prod")

        val scopedApps = listOf(
            playByOrigin,
            overriddenToPlay,
            watchedPlay,
            fdroidApp,
            githubApp,
            oemApp,
            restoredApp,
            unknownApp,
            revancedApp,
            apkmirrorApp
        )
        val customBindings = mapOf("com.e" to RepoBinding(type = "github", repo = "example/e"))
        val manualOverrides = mapOf("com.b" to AppSourceSubFilter.PLAY_STORE.name)

        // Open-in-Play-Store parity: enabled for Play origin OR Play resolved sub-filter, disabled for watched/non-Play
        assertTrue(canOpenAppInPlayStore(playByOrigin, AppSourceSubFilter.PLAY_STORE))
        assertTrue(canOpenAppInPlayStore(playByOrigin, AppSourceSubFilter.GITHUB))
        assertTrue(canOpenAppInPlayStore(overriddenToPlay, AppSourceSubFilter.PLAY_STORE))
        assertFalse(canOpenAppInPlayStore(watchedPlay, AppSourceSubFilter.PLAY_STORE))
        assertFalse(canOpenAppInPlayStore(fdroidApp, AppSourceSubFilter.FDROID_OFFICIAL))

        // Single-Source-of-Truth filter parity invariant
        val distribution = computeAppSourceSubFilterDistribution(
            apps = scopedApps,
            customBindings = customBindings,
            manualSourceOverrides = manualOverrides
        )
        assertEquals(scopedApps.size, distribution.counts.values.sum())
        assertEquals(scopedApps.size, distribution.byPackage.size)

        for (sub in AppSourceSubFilter.entries) {
            val filtered = filterInstalledApps(
                apps = scopedApps,
                searchQuery = "",
                filterState = AppsFilterState(selectedSources = setOf(sub)),
                customBindings = customBindings,
                manualSourceOverrides = manualOverrides
            )
            assertEquals(
                "Count parity mismatch for $sub",
                distribution.counts[sub] ?: 0,
                filtered.size
            )
            assertEquals(
                "Package parity mismatch for $sub",
                distribution.byPackage.filterValues { it == sub }.keys,
                filtered.map { it.packageName }.toSet()
            )
        }

        // Legacy SIDELOAD_ONLY must never include PLAY_STORE, OEM_STORE, or SYSTEM
        val legacySideload = filterInstalledApps(
            apps = scopedApps,
            searchQuery = "",
            quickFilter = AppsQuickFilter.SIDELOAD_ONLY,
            mappedPackages = customBindings.keys
        ).map { it.packageName }.toSet()
        assertFalse("com.a" in legacySideload)
        assertFalse("com.f" in legacySideload)
        assertTrue("com.e" in legacySideload)
        assertTrue("com.d" in legacySideload)
    }
}
