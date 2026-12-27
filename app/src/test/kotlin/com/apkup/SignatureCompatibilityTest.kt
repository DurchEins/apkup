package com.apkup

import android.content.pm.PackageInstaller
import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.hasPotentialSignatureConflict
import com.apkup.data.ui.resolveInstallFailureReason
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkSignatureCheckResult
import com.apkup.util.ApkSignatureVerifier
import com.apkup.util.ParsedPackageSigningInfo
import com.apkup.util.VerifiedApkSigners
import com.apkup.viewmodel.pruneSignatureMismatchedCandidate
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class SignatureCompatibilityTest {

    private val mastodonPlaySha256 = "2d3e76fcb0ba313dc05e537283d4ca2f3eddb31bf94d0f7e7333c3ba63145f8a"
    private val mastodonGitHubSha256 = "a3f19b26da3fe12b0285685f6ecc41515e6a9adcc5530b47c95d847cdae4a7e8"
    private val rotatedNewSha256 = "b4a28c37eb4af23c1396796a7fdd52626f7b0bedd6641c58d06e958debf5b8f9"

    @Test
    fun areSignerSetsCompatibleDetectsMatchMismatchRotationAndIndeterminate() {
        // 1. Matching single signer (case & colon formatting normalized)
        val formattedPlay = mastodonPlaySha256.chunked(2).joinToString(":").uppercase()
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = setOf(formattedPlay),
                installedHistorySigners = emptySet(),
                archiveCurrentSigners = setOf(mastodonPlaySha256),
                archiveHistorySigners = emptySet()
            )
        )

        // 2. Mastodon Play Store vs GitHub release -> strict Mismatch
        val mismatch = ApkSignatureVerifier.areSignerSetsCompatible(
            installedCurrentSigners = setOf(mastodonPlaySha256),
            installedHistorySigners = emptySet(),
            archiveCurrentSigners = setOf(mastodonGitHubSha256),
            archiveHistorySigners = emptySet()
        )
        assertTrue(mismatch is ApkSignatureCheckResult.Mismatch)
        val mismatchDetails = mismatch as ApkSignatureCheckResult.Mismatch
        assertEquals(setOf(mastodonPlaySha256), mismatchDetails.installedSignersSha256)
        assertEquals(setOf(mastodonGitHubSha256), mismatchDetails.archiveSignersSha256)

        // 3. APK Signature Scheme v3 key-rotation lineage (old key K1 in archive history, new key K2 current)
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = setOf(mastodonGitHubSha256),
                installedHistorySigners = emptySet(),
                archiveCurrentSigners = setOf(rotatedNewSha256),
                archiveHistorySigners = setOf(mastodonGitHubSha256, rotatedNewSha256)
            )
        )

        // 4. Empty or default empty-array SHA-256 -> Indeterminate
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = setOf(ApkSignatureVerifier.EMPTY_SHA256),
                installedHistorySigners = emptySet(),
                archiveCurrentSigners = setOf(mastodonGitHubSha256),
                archiveHistorySigners = emptySet()
            )
        )
        assertEquals(
            ApkSignatureCheckResult.Indeterminate,
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = emptySet(),
                installedHistorySigners = emptySet(),
                archiveCurrentSigners = setOf(mastodonGitHubSha256),
                archiveHistorySigners = emptySet()
            )
        )

        // 5. Multi-signer APK requires exact current signer set equality
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = setOf(mastodonPlaySha256, mastodonGitHubSha256),
                installedHistorySigners = emptySet(),
                archiveCurrentSigners = setOf(mastodonGitHubSha256, mastodonPlaySha256),
                archiveHistorySigners = emptySet(),
                installedHasMultipleSigners = true,
                archiveHasMultipleSigners = true
            )
        )
        assertTrue(
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = setOf(mastodonPlaySha256, mastodonGitHubSha256),
                installedHistorySigners = emptySet(),
                archiveCurrentSigners = setOf(mastodonPlaySha256),
                archiveHistorySigners = emptySet(),
                installedHasMultipleSigners = true,
                archiveHasMultipleSigners = false
            ) is ApkSignatureCheckResult.Mismatch
        )
    }

    private val fdroidOfficialResignedSha256 = "c5b39d48fc5bf34d24a7807b8aee63737a8c1cfe7752d69e17f069efc06c9a0b"

    @Test
    fun izzyOnDroidHarvestsOnlySignatureMatchingAppsWithoutBlacklistingMismatches() = runBlocking {
        val tempDir = Files.createTempDirectory("izzy_harvest_test").toFile()
        try {
            val gson = Gson()
            val prefs = Prefs(InMemoryPrefsBackend())
            val repoManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)

            val sampleIndexJson = """
                {
                  "repo": { "name": "IzzyOnDroid", "timestamp": 1731490000 },
                  "apps": [
                    {
                      "packageName": "org.joinmastodon.android",
                      "name": "Mastodon",
                      "sourceCode": "https://github.com/mastodon/mastodon-android"
                    },
                    {
                      "packageName": "org.foss.matching",
                      "name": "Matching FOSS App",
                      "sourceCode": "https://github.com/foss/matching-app"
                    },
                    {
                      "packageName": "org.uninstalled.other",
                      "name": "Uninstalled App",
                      "sourceCode": "https://github.com/other/uninstalled"
                    }
                  ],
                  "packages": {
                    "org.joinmastodon.android": [
                      {
                        "versionName": "2.13.7",
                        "versionCode": 161,
                        "apkName": "mastodon_161.apk",
                        "signer": "$mastodonGitHubSha256"
                      }
                    ],
                    "org.foss.matching": [
                      {
                        "versionName": "1.5.0",
                        "versionCode": 15,
                        "apkName": "matching_15.apk",
                        "signer": "$mastodonGitHubSha256"
                      }
                    ]
                  }
                }
            """.trimIndent()

            File(tempDir, "index-v1.json").writeText(sampleIndexJson, Charsets.UTF_8)

            val offlineClient = OkHttpClient.Builder()
                .addInterceptor { throw IOException("offline unit test uses cached index-v1.json") }
                .build()

            val izzyRepo = IzzyOnDroidRepository(
                context = null,
                okHttpClient = offlineClient,
                gson = gson,
                prefs = prefs,
                repoMappingManager = repoManager,
                cacheDirectory = tempDir
            )

            val installedApps = listOf(
                AppInstalled(
                    name = "Mastodon",
                    packageName = "org.joinmastodon.android",
                    version = "2.11.4",
                    versionCode = 149L,
                    signatureSha256 = mastodonPlaySha256,
                    installerPackageName = "com.android.vending"
                ),
                AppInstalled(
                    name = "Matching FOSS App",
                    packageName = "org.foss.matching",
                    version = "1.4.0",
                    versionCode = 14L,
                    signatureSha256 = mastodonGitHubSha256
                )
            )

            val harvestCallbackFired = AtomicBoolean(false)
            izzyRepo.updates(
                apps = installedApps,
                onHarvestComplete = { harvestCallbackFired.set(true) }
            ).first()

            assertTrue(harvestCallbackFired.get())

            val mastodonBinding = RepoBinding(type = "github", repo = "mastodon/mastodon-android")

            // Play-Store-signed Mastodon is NOT passively harvested, and F-Droid harvesting
            // must NOT write into the global incompatibleRepoSignatures blacklist.
            assertNull(repoManager.getBinding("org.joinmastodon.android"))
            assertFalse(
                repoManager.isSignatureIncompatible(
                    "org.joinmastodon.android",
                    mastodonBinding,
                    mastodonPlaySha256
                )
            )
            assertTrue(prefs.readIncompatibleRepoSignaturesSafe().isEmpty())

            // Curated known_repos binding remains retrievable until a verified apksig/install mismatch occurs
            repoManager.putKnownRepoForTest("org.joinmastodon.android", mastodonBinding)
            assertEquals(
                "mastodon/mastodon-android",
                repoManager.getCompatibleBinding("org.joinmastodon.android", mastodonPlaySha256)?.repo
            )

            // Once DownloadCoordinator / ShizukuAutoUpdateWorker records a verified mismatch,
            // Play-Store cert is blocked while GitHub cert remains compatible after reinstall.
            repoManager.markSignatureIncompatible("org.joinmastodon.android", mastodonBinding, mastodonPlaySha256)
            assertNull(repoManager.getCompatibleBinding("org.joinmastodon.android", mastodonPlaySha256))
            val compatibleAfterReinstall = repoManager.getCompatibleBinding(
                "org.joinmastodon.android",
                mastodonGitHubSha256
            )
            assertNotNull(compatibleAfterReinstall)
            assertEquals("mastodon/mastodon-android", compatibleAfterReinstall?.repo)

            // Saving a manual custom binding still clears the signature incompatibility entry
            repoManager.setCustomBinding("org.joinmastodon.android", mastodonBinding)
            assertFalse(
                repoManager.isSignatureIncompatible(
                    "org.joinmastodon.android",
                    mastodonBinding,
                    mastodonPlaySha256
                )
            )

            // Matching FOSS app IS harvested; uninstalled IzzyOnDroid apps are ignored
            val matchingBinding = repoManager.getCompatibleBinding("org.foss.matching", mastodonGitHubSha256)
            assertNotNull(matchingBinding)
            assertEquals("foss/matching-app", matchingBinding?.repo)
            assertNull(repoManager.getBinding("org.uninstalled.other"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun multiRepoHarvestPreservesUpstreamBindingWhenOfficialFDroidReSignsInAnyOrder() = runBlocking {
        val tempDir = Files.createTempDirectory("multi_repo_harvest_test").toFile()
        try {
            val gson = Gson()
            val offlineClient = OkHttpClient.Builder()
                .addInterceptor { throw IOException("offline unit test uses cached index-v1.json") }
                .build()

            val upstreamIndexJson = """
                {
                  "repo": { "name": "IzzyOnDroid", "timestamp": 1731490000 },
                  "apps": [
                    {
                      "packageName": "org.foss.upstream",
                      "name": "Upstream App",
                      "sourceCode": "https://github.com/foss/upstream-app"
                    }
                  ],
                  "packages": {
                    "org.foss.upstream": [
                      {
                        "versionName": "2.0.0",
                        "versionCode": 20,
                        "apkName": "upstream_20.apk",
                        "signer": "$mastodonGitHubSha256"
                      }
                    ]
                  }
                }
            """.trimIndent()

            val resignedFDroidIndexJson = """
                {
                  "repo": { "name": "F-Droid", "timestamp": 1731490000 },
                  "apps": [
                    {
                      "packageName": "org.foss.upstream",
                      "name": "Upstream App",
                      "sourceCode": "https://github.com/foss/upstream-app"
                    },
                    {
                      "packageName": "org.foss.custom",
                      "name": "Custom Bound App",
                      "sourceCode": "https://gitlab.com/foss/custom-app"
                    },
                    {
                      "packageName": "org.foss.known",
                      "name": "Known Bound App",
                      "sourceCode": "https://codeberg.org/foss/known-app"
                    }
                  ],
                  "packages": {
                    "org.foss.upstream": [
                      {
                        "versionName": "2.0.0",
                        "versionCode": 20,
                        "apkName": "upstream_20_fdroid.apk",
                        "signer": "$fdroidOfficialResignedSha256"
                      }
                    ],
                    "org.foss.custom": [
                      {
                        "versionName": "1.2.0",
                        "versionCode": 12,
                        "apkName": "custom_12_fdroid.apk",
                        "signer": "$fdroidOfficialResignedSha256"
                      }
                    ],
                    "org.foss.known": [
                      {
                        "versionName": "3.0.0",
                        "versionCode": 30,
                        "apkName": "known_30_fdroid.apk",
                        "signer": "$fdroidOfficialResignedSha256"
                      }
                    ]
                  }
                }
            """.trimIndent()

            val installedApps = listOf(
                AppInstalled(
                    name = "Upstream App",
                    packageName = "org.foss.upstream",
                    version = "1.0.0",
                    versionCode = 10L,
                    signatureSha256 = mastodonGitHubSha256
                ),
                AppInstalled(
                    name = "Custom Bound App",
                    packageName = "org.foss.custom",
                    version = "1.0.0",
                    versionCode = 10L,
                    signatureSha256 = mastodonGitHubSha256
                ),
                AppInstalled(
                    name = "Known Bound App",
                    packageName = "org.foss.known",
                    version = "2.0.0",
                    versionCode = 20L,
                    signatureSha256 = mastodonGitHubSha256
                )
            )

            // Case 1: IzzyOnDroid runs BEFORE Official F-Droid (built-in preset order)
            val dirOrderA = File(tempDir, "order_izzy_then_fdroid").apply { mkdirs() }
            File(dirOrderA, "index-v1.json").writeText(upstreamIndexJson, Charsets.UTF_8)
            File(dirOrderA, FDroidRepoConfig.ID_FDROID_OFFICIAL).apply { mkdirs() }
                .let { File(it, "index-v1.json").writeText(resignedFDroidIndexJson, Charsets.UTF_8) }

            val prefsA = Prefs(InMemoryPrefsBackend())
            prefsA.setFDroidRepoEnabled(FDroidRepoConfig.ID_IZZYONDROID, true)
            prefsA.setFDroidRepoEnabled(FDroidRepoConfig.ID_FDROID_OFFICIAL, true)
            val managerA = RepoMappingManager(context = null, prefs = prefsA, gson = gson)
            managerA.setCustomBinding("org.foss.custom", RepoBinding(type = "gitlab", repo = "foss/custom-app"))
            managerA.putKnownRepoForTest("org.foss.known", RepoBinding(type = "codeberg", repo = "foss/known-app"))

            val repoA = IzzyOnDroidRepository(
                context = null,
                okHttpClient = offlineClient,
                gson = gson,
                prefs = prefsA,
                repoMappingManager = managerA,
                cacheDirectory = dirOrderA
            )
            assertEquals(
                listOf(FDroidRepoConfig.ID_IZZYONDROID, FDroidRepoConfig.ID_FDROID_OFFICIAL),
                repoA.resolveActiveRepos().map { it.id }
            )
            repoA.updates(installedApps).first()

            assertEquals(
                "foss/upstream-app",
                managerA.getCompatibleBinding("org.foss.upstream", mastodonGitHubSha256)?.repo
            )
            assertEquals(
                "foss/custom-app",
                managerA.getCompatibleBinding("org.foss.custom", mastodonGitHubSha256)?.repo
            )
            assertEquals(
                "foss/known-app",
                managerA.getCompatibleBinding("org.foss.known", mastodonGitHubSha256)?.repo
            )
            assertTrue(prefsA.readIncompatibleRepoSignaturesSafe().isEmpty())

            // Case 2: Official F-Droid runs BEFORE a matching upstream-signed repo
            val dirOrderB = File(tempDir, "order_fdroid_then_custom").apply { mkdirs() }
            File(dirOrderB, FDroidRepoConfig.ID_FDROID_OFFICIAL).apply { mkdirs() }
                .let { File(it, "index-v1.json").writeText(resignedFDroidIndexJson, Charsets.UTF_8) }
            File(dirOrderB, "custom_upstream").apply { mkdirs() }
                .let { File(it, "index-v1.json").writeText(upstreamIndexJson, Charsets.UTF_8) }

            val prefsB = Prefs(InMemoryPrefsBackend())
            prefsB.setFDroidRepoEnabled(FDroidRepoConfig.ID_IZZYONDROID, false)
            prefsB.setFDroidRepoEnabled(FDroidRepoConfig.ID_FDROID_OFFICIAL, true)
            prefsB.addCustomFDroidRepo(
                FDroidRepoConfig(
                    id = "custom_upstream",
                    name = "Upstream Mirror",
                    url = "https://example.org/fdroid/repo",
                    fingerprint = FDroidRepoConfig.IZZY_FINGERPRINT,
                    enabled = true,
                    isBuiltIn = false
                )
            )
            val managerB = RepoMappingManager(context = null, prefs = prefsB, gson = gson)
            val repoB = IzzyOnDroidRepository(
                context = null,
                okHttpClient = offlineClient,
                gson = gson,
                prefs = prefsB,
                repoMappingManager = managerB,
                cacheDirectory = dirOrderB
            )
            assertEquals(
                listOf(FDroidRepoConfig.ID_FDROID_OFFICIAL, "custom_upstream"),
                repoB.resolveActiveRepos().map { it.id }
            )
            repoB.updates(installedApps).first()

            assertEquals(
                "foss/upstream-app",
                managerB.getCompatibleBinding("org.foss.upstream", mastodonGitHubSha256)?.repo
            )
            assertTrue(prefsB.readIncompatibleRepoSignaturesSafe().isEmpty())

            // Case 3: When NO active F-Droid repo matches, stale harvested binding is removed
            // without blacklisting custom or known_repos bindings.
            val dirOrderC = File(tempDir, "order_fdroid_only").apply { mkdirs() }
            File(dirOrderC, FDroidRepoConfig.ID_FDROID_OFFICIAL).apply { mkdirs() }
                .let { File(it, "index-v1.json").writeText(resignedFDroidIndexJson, Charsets.UTF_8) }

            val prefsC = Prefs(InMemoryPrefsBackend())
            prefsC.setFDroidRepoEnabled(FDroidRepoConfig.ID_IZZYONDROID, false)
            prefsC.setFDroidRepoEnabled(FDroidRepoConfig.ID_FDROID_OFFICIAL, true)
            val managerC = RepoMappingManager(context = null, prefs = prefsC, gson = gson)
            managerC.registerHarvestedRepo("org.foss.upstream", "https://github.com/foss/upstream-app")
            managerC.setCustomBinding("org.foss.custom", RepoBinding(type = "gitlab", repo = "foss/custom-app"))
            managerC.putKnownRepoForTest("org.foss.known", RepoBinding(type = "codeberg", repo = "foss/known-app"))

            val repoC = IzzyOnDroidRepository(
                context = null,
                okHttpClient = offlineClient,
                gson = gson,
                prefs = prefsC,
                repoMappingManager = managerC,
                cacheDirectory = dirOrderC
            )
            repoC.updates(installedApps).first()

            assertNull(managerC.getBinding("org.foss.upstream"))
            assertEquals(
                "foss/custom-app",
                managerC.getCompatibleBinding("org.foss.custom", mastodonGitHubSha256)?.repo
            )
            assertEquals(
                "foss/known-app",
                managerC.getCompatibleBinding("org.foss.known", mastodonGitHubSha256)?.repo
            )
            assertTrue(prefsC.readIncompatibleRepoSignaturesSafe().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun prefsMigratesHistoricalIncompatibleRepoSignaturesExactlyOnce() {
        val backend = InMemoryPrefsBackend()
        // Simulate legacy app version having persisted unattributed blacklist entries
        backend.putString(
            "incompatibleRepoSignatures",
            """{"org.foss.upstream":"github:foss/upstream-app|$mastodonGitHubSha256"}"""
        )

        // First access after upgrade runs the lazy one-time migration and clears legacy entries
        val migratedPrefs = Prefs(backend)
        assertTrue(migratedPrefs.readIncompatibleRepoSignaturesSafe().isEmpty())
        assertTrue(migratedPrefs.incompatibleRepoSignaturesMigrationV1Done.get())

        // Verified apksig mismatch written AFTER migration must persist across restarts
        val manager = RepoMappingManager(context = null, prefs = migratedPrefs, gson = Gson())
        val mastodonBinding = RepoBinding(type = "github", repo = "mastodon/mastodon-android")
        manager.markSignatureIncompatible("org.joinmastodon.android", mastodonBinding, mastodonPlaySha256)

        // Simulate app restart with same persisted backend
        val restartedPrefs = Prefs(backend)
        val restartedManager = RepoMappingManager(context = null, prefs = restartedPrefs, gson = Gson())
        assertTrue(
            restartedManager.isSignatureIncompatible(
                "org.joinmastodon.android",
                mastodonBinding,
                mastodonPlaySha256
            )
        )
        assertEquals(1, restartedPrefs.readIncompatibleRepoSignaturesSafe().size)
    }

    @Test
    fun resolveInstallFailureReasonDetectsSignatureConflictAbortedStorageAndGeneric() {
        assertEquals(
            InstallFailureReason.SIGNATURE_MISMATCH,
            resolveInstallFailureReason(
                status = PackageInstaller.STATUS_FAILURE_CONFLICT,
                message = "INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package org.joinmastodon.android signatures do not match newer version; ignoring!"
            )
        )
        assertEquals(
            InstallFailureReason.SIGNATURE_MISMATCH,
            resolveInstallFailureReason(
                status = null,
                message = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Package signatures do not match]"
            )
        )
        assertEquals(
            InstallFailureReason.ABORTED,
            resolveInstallFailureReason(status = PackageInstaller.STATUS_FAILURE_ABORTED, message = "User cancelled")
        )
        assertEquals(
            InstallFailureReason.STORAGE_FULL,
            resolveInstallFailureReason(status = PackageInstaller.STATUS_FAILURE_STORAGE, message = "Insufficient storage")
        )
        assertEquals(
            InstallFailureReason.GENERIC,
            resolveInstallFailureReason(status = PackageInstaller.STATUS_FAILURE, message = "Unknown error")
        )
    }

    @Test
    fun pruneSignatureMismatchedCandidateRemovesSingleSourceOrPromotesCompatibleAlternative() {
        val githubMastodon = AppUpdate(
            name = "Mastodon",
            packageName = "org.joinmastodon.android",
            version = "2.13.7",
            oldVersion = "2.11.4",
            versionCode = 161L,
            oldVersionCode = 149L,
            source = GitHubSource,
            link = Link.Url("https://github.com/mastodon/mastodon-android/releases/download/v2.13.7/mastodon-githubRelease.apk")
        )

        // Single-source incompatible update is completely pruned
        val prunedSingle = pruneSignatureMismatchedCandidate(listOf(githubMastodon), githubMastodon.id)
        assertTrue(prunedSingle.isEmpty())

        // Multi-source update promotes PlaySource when GitHubSource fails with signature mismatch
        val playMastodon = AppUpdate(
            name = "Mastodon",
            packageName = "org.joinmastodon.android",
            version = "2.13.7",
            oldVersion = "2.11.4",
            versionCode = 161L,
            oldVersionCode = 149L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val combinedPrimary = githubMastodon.copy(
            isInstalling = true,
            alternativeUpdates = listOf(githubMastodon, playMastodon)
        )

        val prunedMulti = pruneSignatureMismatchedCandidate(listOf(combinedPrimary), githubMastodon.id)
        assertEquals(1, prunedMulti.size)
        assertEquals(PlaySource, prunedMulti.single().source)
        assertFalse(prunedMulti.single().isInstalling)
        assertTrue(prunedMulti.single().alternativeUpdates.isEmpty())
    }

    @Test
    fun hasPotentialSignatureConflictWarnsOnPlayStoreToGitHubOrGitLab() {
        assertTrue(hasPotentialSignatureConflict(InstallOrigin.PLAY_STORE, GitHubSource))
        assertTrue(hasPotentialSignatureConflict(InstallOrigin.PLAY_STORE, GitLabSource))
        assertFalse(hasPotentialSignatureConflict(InstallOrigin.PLAY_STORE, PlaySource))
        assertFalse(hasPotentialSignatureConflict(InstallOrigin.FDROID, IzzyOnDroidSource))
    }

    @Test
    fun areSignerSetsCompatibleEnforcesDirectionalV3LineageAndBlocksKeyRollback() {
        // Installed on rotated K2 (history has K1, K2); candidate signed by retired K1 -> MUST fail (no rollback!)
        val rollbackAttempt = ApkSignatureVerifier.areSignerSetsCompatible(
            installedCurrentSigners = setOf(rotatedNewSha256),
            installedHistorySigners = setOf(mastodonGitHubSha256, rotatedNewSha256),
            archiveCurrentSigners = setOf(mastodonGitHubSha256),
            archiveHistorySigners = setOf(mastodonGitHubSha256)
        )
        assertTrue(rollbackAttempt is ApkSignatureCheckResult.Mismatch)

        // Installed on rotated K2 (history has K1, K2); candidate rotated K1 -> K3 (K2 not in archive history) -> MUST fail
        val branchedRotation = ApkSignatureVerifier.areSignerSetsCompatible(
            installedCurrentSigners = setOf(rotatedNewSha256),
            installedHistorySigners = setOf(mastodonGitHubSha256, rotatedNewSha256),
            archiveCurrentSigners = setOf(mastodonPlaySha256),
            archiveHistorySigners = setOf(mastodonGitHubSha256, mastodonPlaySha256)
        )
        assertTrue(branchedRotation is ApkSignatureCheckResult.Mismatch)

        // Installed on K2, candidate also signed by K2 -> Compatible
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.areSignerSetsCompatible(
                installedCurrentSigners = setOf(rotatedNewSha256),
                installedHistorySigners = setOf(mastodonGitHubSha256, rotatedNewSha256),
                archiveCurrentSigners = setOf(rotatedNewSha256),
                archiveHistorySigners = setOf(mastodonGitHubSha256, rotatedNewSha256)
            )
        )
    }

    @Test
    fun verifyParsedSigningInfosEnforcesConsistentPackageAndSignersAcrossBaseAndSplitApks() {
        val installed = ParsedPackageSigningInfo(
            packageName = "org.example.app",
            currentSigners = setOf(mastodonGitHubSha256),
            historySigners = emptySet()
        )
        val validBase = ParsedPackageSigningInfo(
            packageName = "org.example.app",
            currentSigners = setOf(mastodonGitHubSha256),
            historySigners = emptySet()
        )
        val validSplit = ParsedPackageSigningInfo(
            packageName = "org.example.app",
            currentSigners = setOf(mastodonGitHubSha256),
            historySigners = emptySet()
        )
        assertEquals(
            ApkSignatureCheckResult.Compatible,
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = "org.example.app",
                installed = installed,
                archives = listOf(validBase, validSplit)
            )
        )

        val wrongPkgSplit = validSplit.copy(packageName = "org.evil.other")
        assertTrue(
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = "org.example.app",
                installed = installed,
                archives = listOf(validBase, wrongPkgSplit)
            ) is ApkSignatureCheckResult.Mismatch
        )

        val wrongSignerSplit = validSplit.copy(currentSigners = setOf(mastodonPlaySha256))
        assertTrue(
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = "org.example.app",
                installed = installed,
                archives = listOf(validBase, wrongSignerSplit)
            ) is ApkSignatureCheckResult.Mismatch
        )

        // Even when not installed yet, inconsistent split signer vs base must be rejected
        assertTrue(
            ApkSignatureVerifier.verifyParsedSigningInfos(
                packageName = "org.example.app",
                installed = null,
                archives = listOf(validBase, wrongSignerSplit)
            ) is ApkSignatureCheckResult.Mismatch
        )
    }

    @Test
    fun isBaseArchiveConsistentWithApksigAcceptsExactMatchAndVerifiedSingleSignerRotation() {
        val pkg = "org.example.app"
        val formattedGitHub = mastodonGitHubSha256.chunked(2).joinToString(":").uppercase()

        // 1. Exact single-signer match (with hash normalization)
        val unrotatedApksig = VerifiedApkSigners(
            activeSignersSha256 = setOf(mastodonGitHubSha256),
            orderedLineageSha256 = emptyList(),
            hasMultipleSigners = false,
            schemeUsed = "v2"
        )
        assertTrue(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(formattedGitHub),
                    historySigners = emptySet(),
                    hasMultipleSigners = false
                ),
                apksig = unrotatedApksig
            )
        )

        // 2. Exact multi-signer match
        val multiApksig = VerifiedApkSigners(
            activeSignersSha256 = setOf(mastodonPlaySha256, mastodonGitHubSha256),
            orderedLineageSha256 = emptyList(),
            hasMultipleSigners = true,
            schemeUsed = "v2"
        )
        assertTrue(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(mastodonGitHubSha256, mastodonPlaySha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = true
                ),
                apksig = multiApksig
            )
        )

        // 3. Valid single-signer v3/v3.1 rotation with empty PM lineage (e.g. Android 17 / HyperOS 4)
        val rotatedApksig = VerifiedApkSigners(
            activeSignersSha256 = setOf(rotatedNewSha256),
            orderedLineageSha256 = listOf(mastodonGitHubSha256, rotatedNewSha256),
            hasMultipleSigners = false,
            schemeUsed = "v3.1"
        )
        assertTrue(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(mastodonGitHubSha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )

        // 4. Valid single-signer v3/v3.1 rotation with populated PM lineage containing both keys
        assertTrue(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(mastodonGitHubSha256),
                    historySigners = setOf(mastodonGitHubSha256, rotatedNewSha256),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )
    }

    @Test
    fun isBaseArchiveConsistentWithApksigRejectsForeignSignerContradictoryLineageMultiSignerAndPackageMismatch() {
        val pkg = "org.example.app"
        val rotatedApksig = VerifiedApkSigners(
            activeSignersSha256 = setOf(rotatedNewSha256),
            orderedLineageSha256 = listOf(mastodonGitHubSha256, rotatedNewSha256),
            hasMultipleSigners = false,
            schemeUsed = "v3.1"
        )

        // 1. Foreign signer outside verified apksig lineage
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(mastodonPlaySha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )

        // 2. Contradictory non-empty PM lineage missing apksig's active rotated signer
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(mastodonGitHubSha256),
                    historySigners = setOf(mastodonGitHubSha256),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )

        // 3. Multi-signer flag mismatch (PM says multi-signer, apksig says single-signer)
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(rotatedNewSha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = true
                ),
                apksig = rotatedApksig
            )
        )

        // 4. Multi-signer set disagreement
        val multiApksig = VerifiedApkSigners(
            activeSignersSha256 = setOf(mastodonPlaySha256, mastodonGitHubSha256),
            orderedLineageSha256 = listOf(mastodonPlaySha256, mastodonGitHubSha256),
            hasMultipleSigners = true,
            schemeUsed = "v2"
        )
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(mastodonPlaySha256, rotatedNewSha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = true
                ),
                apksig = multiApksig
            )
        )

        // 5. Package name mismatch and null package name
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = "org.evil.other",
                    currentSigners = setOf(rotatedNewSha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = null,
                    currentSigners = setOf(rotatedNewSha256),
                    historySigners = emptySet(),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )

        // 6. Empty or EMPTY_SHA256 current signers
        assertFalse(
            ApkSignatureVerifier.isBaseArchiveConsistentWithApksig(
                manifestPackageName = pkg,
                pmBase = ParsedPackageSigningInfo(
                    packageName = pkg,
                    currentSigners = setOf(ApkSignatureVerifier.EMPTY_SHA256),
                    historySigners = emptySet(),
                    hasMultipleSigners = false
                ),
                apksig = rotatedApksig
            )
        )
    }
}
