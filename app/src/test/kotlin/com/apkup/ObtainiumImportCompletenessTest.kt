package com.apkup

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.obtainium.ObtainiumImportPreview
import com.apkup.data.obtainium.ObtainiumItemOutcome
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.obtainium.ObtainiumSkipDetail
import com.apkup.data.obtainium.ObtainiumSkipReason
import com.apkup.data.obtainium.ObtainiumWatchedSourceType
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.starred.StarredFetchResult
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredImportCandidate
import com.apkup.data.starred.StarredMatchKind
import com.apkup.data.starred.StarredRepoItem
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.RepoMappingManager
import com.apkup.viewmodel.SettingsViewModel
import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObtainiumImportCompletenessTest {

    private val fpA = "a".repeat(64)
    private val fpB = "b".repeat(64)

    @Test
    fun `16-item ObtainX fixture reconciles every entry with lossless conflicts, store watchlist, trackOnly, and APKMirror`() {
        val obtainX16Json = """
            {
              "schemaVersion": 2,
              "apps": [
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://github.com/TeamNewPipe/NewPipe",
                  "name": "NewPipe",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://f-droid.org/packages/org.schabi.newpipe/",
                  "name": "NewPipe (F-Droid)"
                },
                {
                  "id": "org.fdroid.fdroid",
                  "url": "https://f-droid.org/packages/org.fdroid.fdroid/",
                  "name": "F-Droid",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "de.izzy.installed",
                  "url": "https://apt.izzysoft.de/fdroid/index/apk/de.izzy.installed",
                  "name": "Izzy Installed",
                  "additionalSettings": "{\"includePrereleases\":true}"
                },
                {
                  "id": "nodomain.freeyourgadget.gadgetbridge",
                  "url": "https://codeberg.org/Freeyourgadget/Gadgetbridge",
                  "name": "Gadgetbridge",
                  "overrideSource": "Codeberg"
                },
                {
                  "id": "org.fdroid.uninstalled.app",
                  "url": "https://f-droid.org/packages/org.fdroid.uninstalled.app/",
                  "name": "Uninstalled F-Droid App",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "de.izzy.uninstalled.app",
                  "url": "https://apt.izzysoft.de/fdroid/index/apk/de.izzy.uninstalled.app",
                  "name": "Uninstalled Izzy App"
                },
                {
                  "id": "repo.custom.one",
                  "url": "fdroidrepo://repo.example.org/android/fdroid/repo?fingerprint=$fpA",
                  "name": "Example Repo Primary",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "repo.custom.one.dup",
                  "url": "https://REPO.EXAMPLE.ORG/android/fdroid/repo/?fingerprint=$fpB",
                  "name": "Example Repo Mirror Conflict",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "com.example.trackobj",
                  "url": "https://github.com/example/trackobj",
                  "name": "TrackOnly Object",
                  "additionalSettings": { "trackOnly": true }
                },
                {
                  "id": "com.example.trackstr",
                  "url": "https://example.org/changelog",
                  "name": "TrackOnly String",
                  "additionalSettings": "{\"trackOnly\":true,\"apkFilterRegEx\":\"arm64\"}"
                },
                {
                  "id": "org.thoughtcrime.securesms",
                  "url": "https://www.apkmirror.com/apk/signal/signal-private-messenger/",
                  "name": "Signal APKMirror"
                },
                {
                  "id": "com.example.apkpure",
                  "url": "https://apkpure.com/app/com.example.apkpure",
                  "name": "ApkPure App"
                },
                {
                  "id": "com.example.html",
                  "url": "https://example.org/downloads/app.html",
                  "name": "Generic HTML App"
                },
                {
                  "id": "not valid pkg",
                  "url": "https://github.com/example/badpkg",
                  "name": "Invalid Package"
                },
                {
                  "id": "com.example.unsafe",
                  "url": "http://myuser:s3cr3tp4ss@192.168.1.50/app?private_token=glpat-secret999",
                  "name": "Unsafe LAN With Creds"
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = obtainX16Json,
            installedPackageNames = setOf(
                "org.schabi.newpipe",
                "org.fdroid.fdroid",
                "de.izzy.installed"
            )
        )

        // Exact 16-item reconciliation invariant
        assertEquals(16, preview.totalEntries)
        assertEquals(16, preview.itemResults.size)
        assertEquals(16, preview.outcomeCounts.values.sum())
        assertTrue(preview.isReconciliationValid)

        // Every mutually exclusive per-entry outcome bucket adds up exactly to 16
        val bucketSum = preview.matchedInstalledBindings.size +
            preview.matchedFDroidInstalledApps.size +
            preview.matchedIzzyInstalledApps.size +
            preview.uninstalledCandidateApps.size +
            (preview.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO] ?: 0) +
            preview.duplicateConflicts.size +
            preview.skippedEntriesCount
        assertEquals(16, bucketSum)

        // Verify individual outcomes
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.IMPORTED_INSTALLED])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.IMPORTED_FDROID])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.IMPORTED_IZZY])
        assertEquals(4, preview.outcomeCounts[ObtainiumItemOutcome.WATCHLIST_CANDIDATE])
        assertNull(preview.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO])
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.DUPLICATE_CONFLICT])
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.TRACK_ONLY])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.UNSUPPORTED_APKMIRROR])
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.UNSUPPORTED_SOURCE])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.INVALID_PACKAGE_ID])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.INVALID_OR_UNSAFE_URL])

        // First-wins preserved GitHub binding for NewPipe; duplicate recorded losslessly
        assertTrue(preview.matchedInstalledBindings["org.schabi.newpipe"]?.isGitHub == true)
        assertEquals(2, preview.duplicateConflicts.size)
        val pkgConflict = preview.duplicateConflicts.first { it.packageName == "org.schabi.newpipe" }
        assertTrue(pkgConflict.isMultiSourceConflict)
        assertEquals("github", pkgConflict.primarySourceLabel)
        assertEquals("F-Droid", pkgConflict.conflictingSourceLabel)

        // Uninstalled F-Droid, IzzyOnDroid & custom F-Droid entries were NOT dropped: routed into watchlist candidates
        val watchByPkg = preview.uninstalledCandidateApps.associateBy { it.packageName }
        assertEquals(4, watchByPkg.size)
        assertEquals(ObtainiumWatchedSourceType.GIT_FORGE, watchByPkg["nodomain.freeyourgadget.gadgetbridge"]?.sourceType)
        assertNotNull(watchByPkg["nodomain.freeyourgadget.gadgetbridge"]?.binding)
        assertEquals(ObtainiumWatchedSourceType.FDROID_OFFICIAL, watchByPkg["org.fdroid.uninstalled.app"]?.sourceType)
        assertNull(watchByPkg["org.fdroid.uninstalled.app"]?.binding)
        assertEquals(ObtainiumWatchedSourceType.IZZYONDROID, watchByPkg["de.izzy.uninstalled.app"]?.sourceType)
        assertNull(watchByPkg["de.izzy.uninstalled.app"]?.binding)
        assertEquals(ObtainiumWatchedSourceType.CUSTOM_FDROID_REPO, watchByPkg["repo.custom.one"]?.sourceType)
        assertNull(watchByPkg["repo.custom.one"]?.binding)
        assertEquals("https://repo.example.org/android/fdroid/repo", watchByPkg["repo.custom.one"]?.customFDroidRepoKey)

        // Custom F-Droid repo fingerprint conflict detected without silent overwrite
        assertEquals(1, preview.detectedFDroidRepos.size)
        assertEquals(fpA, preview.detectedFDroidRepos.first().fingerprint)
        assertEquals(1, preview.repoFingerprintConflicts.size)
        val fpConflict = preview.repoFingerprintConflicts.first()
        assertEquals("https://repo.example.org/android/fdroid/repo", fpConflict.normalizedBaseUrl)
        assertEquals(fpA, fpConflict.primaryFingerprint)
        assertEquals(fpB, fpConflict.conflictingFingerprint)

        // APKMirror & trackOnly flagged explicitly while keeping SettingsScreen skip reasons compatible
        val apkMirrorSkip = preview.skippedEntries.first { it.packageId == "org.thoughtcrime.securesms" }
        assertEquals(ObtainiumSkipReason.UNSUPPORTED_SOURCE, apkMirrorSkip.reason)
        assertEquals(ObtainiumSkipDetail.APK_MIRROR_UNSUPPORTED, apkMirrorSkip.detail)
        val trackOnlySkips = preview.skippedEntries.filter { it.detail == ObtainiumSkipDetail.TRACK_ONLY }
        assertEquals(2, trackOnlySkips.size)

        // Unsafe URL secrets redacted even inside itemResults
        val unsafeItem = preview.itemResults.first { it.packageName == "com.example.unsafe" }
        assertFalse(unsafeItem.sanitizedUrl.contains("s3cr3tp4ss"))
        assertFalse(unsafeItem.sanitizedUrl.contains("glpat-secret999"))
        assertTrue(unsafeItem.sanitizedUrl.contains("[REDACTED]"))
    }

    @Test
    fun `applyObtainiumImport applies preReleaseOverrides for FDroid and Izzy installed apps and keeps installed separate from watchlist`() {
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://github.com/TeamNewPipe/NewPipe",
                  "name": "NewPipe",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "org.fdroid.fdroid",
                  "url": "https://f-droid.org/packages/org.fdroid.fdroid/",
                  "name": "F-Droid",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "de.izzy.installed",
                  "url": "https://apt.izzysoft.de/fdroid/index/apk/de.izzy.installed",
                  "name": "Izzy Installed",
                  "additionalSettings": "{\"includePrereleases\":true}"
                },
                {
                  "id": "org.fdroid.watchonly",
                  "url": "https://f-droid.org/packages/org.fdroid.watchonly/",
                  "name": "Watched F-Droid App",
                  "additionalSettings": { "includePrereleases": true }
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = rawJson,
            installedPackageNames = setOf("org.schabi.newpipe", "org.fdroid.fdroid", "de.izzy.installed")
        )

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
            setFDroidRepoEnabled(FDroidRepoConfig.ID_FDROID_OFFICIAL, false)
            setFDroidRepoEnabled(FDroidRepoConfig.ID_IZZYONDROID, false)
        }
        val vm = SettingsViewModel(prefs = prefs)

        // Even if an installed pkg is passed in selectedWatchedPackages, it must NOT be flipped to watchedApps
        val (mappings, _, watched) = vm.applyObtainiumImport(
            preview = preview,
            importInstalledMappings = true,
            importFDroidRepos = true,
            selectedWatchedPackages = setOf("org.fdroid.watchonly", "org.fdroid.fdroid")
        )

        assertEquals(1, mappings)
        assertEquals(1, watched)
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.schabi.newpipe"))
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.fdroid.fdroid"))
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("de.izzy.installed"))
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.fdroid.watchonly"))

        val watchedPkgs = prefs.readWatchedAppsSafe().map { it.packageName }
        assertEquals(listOf("org.fdroid.watchonly"), watchedPkgs)
        // Non-Git F-Droid watched app must NOT inject a fake RepoBinding into customRepoBindings
        assertNull(prefs.readCustomRepoBindingsSafe()["org.fdroid.watchonly"])
        assertNotNull(prefs.readCustomRepoBindingsSafe()["org.schabi.newpipe"])
        assertTrue(prefs.useIzzyOnDroid.get())
        assertTrue(prefs.readFDroidReposSafe().first { it.id == FDroidRepoConfig.ID_FDROID_OFFICIAL }.enabled)
        assertTrue(prefs.readFDroidReposSafe().first { it.id == FDroidRepoConfig.ID_IZZYONDROID }.enabled)
    }

    @Test
    fun `importObtainium does not silently overwrite duplicate bindings and reconciles totals`() {
        val duplicateJson = """
            [
              {
                "id": "org.schabi.newpipe",
                "url": "https://github.com/TeamNewPipe/NewPipe",
                "name": "NewPipe GitHub"
              },
              {
                "id": "org.schabi.newpipe",
                "url": "https://gitlab.com/mirror/newpipe",
                "name": "NewPipe GitLab Duplicate"
              },
              {
                "id": "com.example.track",
                "url": "https://github.com/example/track",
                "name": "TrackOnly",
                "additionalSettings": "{\"trackOnly\":true}"
              },
              {
                "id": "org.thoughtcrime.securesms",
                "url": "https://apkmirror.com/apk/signal/",
                "name": "Signal"
              }
            ]
        """.trimIndent()

        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val result = ObtainiumManager.importObtainium(duplicateJson, repoMappingManager = manager, prefs = prefs)

        assertEquals(4, result.totalEntries)
        assertEquals(4, result.itemResults.size)
        assertEquals(4, result.outcomeCounts.values.sum())
        assertEquals(1, result.importedBindingsCount)
        assertEquals(1, result.duplicateConflictsCount)
        assertEquals(2, result.skippedCount)
        assertEquals(1, result.trackOnlyCount)
        assertEquals(1, result.apkMirrorUnsupportedCount)
        // First-wins kept GitHub, NOT overwritten by GitLab
        assertTrue(manager.getCustomBinding("org.schabi.newpipe")?.isGitHub == true)
    }

    @Test
    fun `diagnostic report builders redact private_token, access_token, token, BasicAuth and Authorization headers`() {
        val rawJson = """
            [
              {
                "id": "org.example.one",
                "url": "https://alice:hunter2pass@gitlab.example.org/group/app?private_token=glpat-secret-1&access_token=oauth-secret-2&token=tok-secret-3",
                "name": "SecretUrlApp"
              }
            ]
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(rawJson, emptySet())
        val vm = SettingsViewModel(prefs = Prefs(InMemoryPrefsBackend()))
        val logs = listOf(
            "Request failed Authorization: Bearer ghp_superSecretBearer999",
            "Fallback header Authorization: token cb_superSecretToken888 on https://bob:myPass@codeberg.org/a/b?token=queryTok777",
            "Retry with private_token=inlinePrivate555 and access_token=inlineAccess444"
        )

        val obtainiumReport = vm.buildObtainiumDiagnosticReportJson(preview, logs)
        val starredReport = vm.buildStarredDiagnosticReportJson(
            fetchResults = listOf(
                StarredFetchResult(
                    forge = StarredForge.GITHUB,
                    candidates = listOf(
                        StarredImportCandidate(
                            item = StarredRepoItem(
                                forge = StarredForge.GITHUB,
                                fullSlug = "owner/app",
                                name = "App",
                                htmlUrl = "https://user:pass999@github.com/owner/app?access_token=ghp_urlSecret"
                            ),
                            binding = RepoBinding("github", "owner/app"),
                            matchKind = StarredMatchKind.UNMAPPED_ANDROID_HINT
                        )
                    ),
                    totalFetched = 1,
                    usedToken = true,
                    httpErrorCode = 401,
                    errorMessage = "Authorization: Bearer ghp_errorSecret123"
                )
            ),
            rawErrorLogs = logs
        )

        val forbiddenSecrets = listOf(
            "hunter2pass",
            "glpat-secret-1",
            "oauth-secret-2",
            "tok-secret-3",
            "ghp_superSecretBearer999",
            "cb_superSecretToken888",
            "myPass",
            "queryTok777",
            "inlinePrivate555",
            "inlineAccess444",
            "pass999",
            "ghp_urlSecret",
            "ghp_errorSecret123"
        )
        for (secret in forbiddenSecrets) {
            assertFalse("Obtainium report leaked secret: $secret", obtainiumReport.contains(secret))
            assertFalse("Starred report leaked secret: $secret", starredReport.contains(secret))
        }

        // Verify valid JSON structure
        val parsedObtainium = JsonParser.parseString(obtainiumReport).asJsonObject
        assertEquals("obtainium_import", parsedObtainium.get("reportType").asString)
        assertTrue(parsedObtainium.getAsJsonObject("summary").get("reconciliationValid").asBoolean)

        val parsedStarred = JsonParser.parseString(starredReport).asJsonObject
        assertEquals("starred_repos_import", parsedStarred.get("reportType").asString)
    }

    @Test
    fun `backup originalInstallOrigins import excludes SIDELOAD, SYSTEM, UNKNOWN and RESTORED`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val vm = SettingsViewModel(prefs = prefs)
        val backupJson = """
            {
              "schemaVersion": 2,
              "originalInstallOrigins": {
                "com.example.play": "${InstallOrigin.PLAY_STORE.name}",
                "com.example.fdroid": "${InstallOrigin.FDROID.name}",
                "com.example.sideload": "${InstallOrigin.SIDELOAD.name}",
                "com.example.system": "${InstallOrigin.SYSTEM.name}",
                "com.example.unknown": "${InstallOrigin.UNKNOWN.name}",
                "com.example.restored": "${InstallOrigin.RESTORED.name}"
              }
            }
        """.trimIndent()

        assertTrue(vm.importBackupJsonDetailed(backupJson).success)
        val restored = prefs.readOriginalInstallOriginsSafe()
        assertEquals(InstallOrigin.PLAY_STORE.name, restored["com.example.play"])
        assertEquals(InstallOrigin.FDROID.name, restored["com.example.fdroid"])
        assertFalse(restored.containsKey("com.example.sideload"))
        assertFalse(restored.containsKey("com.example.system"))
        assertFalse(restored.containsKey("com.example.unknown"))
        assertFalse(restored.containsKey("com.example.restored"))
    }

    @Test
    fun `buildImportPreview and importObtainium tolerate null entries and preserve reconciliation`() {
        val jsonWithNulls = """
            [
              null,
              {
                "id": "org.schabi.newpipe",
                "url": "https://github.com/TeamNewPipe/NewPipe",
                "name": "NewPipe",
                "preferredApkIndex": ""
              },
              null
            ]
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = jsonWithNulls,
            installedPackageNames = setOf("org.schabi.newpipe")
        )
        assertEquals(1, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertTrue(preview.matchedInstalledBindings.containsKey("org.schabi.newpipe"))

        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val result = ObtainiumManager.importObtainium(jsonWithNulls, repoMappingManager = manager, prefs = prefs)
        assertEquals(1, result.totalEntries)
        assertEquals(1, result.itemResults.size)
        assertEquals(1, result.outcomeCounts.values.sum())
        assertEquals(1, result.importedBindingsCount)
        assertTrue(manager.getCustomBinding("org.schabi.newpipe")?.isGitHub == true)
    }

    @Test
    fun `importObtainium persists custom FDroid repos and importBackupJsonDetailed succeeds on pure repo exports`() {
        val colonFp = fpA.uppercase().chunked(2).joinToString(":")
        val pureRepoExport = """
            {
              "schemaVersion": "2.0",
              "apps": [
                {
                  "id": "repo.custom.pinned",
                  "url": "fdroidrepo://repo.example.org/android/fdroid/repo?FINGERPRINT=$colonFp#section",
                  "name": "Pinned Custom Repo",
                  "overrideSource": "FDroidThirdPartyRepo"
                }
              ]
            }
        """.trimIndent()

        val directPrefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
        }
        val directResult = ObtainiumManager.importObtainium(pureRepoExport, prefs = directPrefs)
        assertEquals(1, directResult.totalEntries)
        assertEquals(0, directResult.importedBindingsCount)
        assertEquals(1, directResult.importedCustomFDroidReposCount)
        assertTrue(directPrefs.useIzzyOnDroid.get())
        val savedRepo = directPrefs.readFDroidReposSafe()
            .firstOrNull { it.normalizedUrl == "https://repo.example.org/android/fdroid/repo" }
        assertNotNull(savedRepo)
        assertEquals(fpA.uppercase(), savedRepo!!.normalizedFingerprint)
        assertEquals("Pinned Custom Repo", savedRepo.name)
        assertTrue(savedRepo.enabled)

        val vmPrefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
        }
        val vm = SettingsViewModel(prefs = vmPrefs)
        val backupResult = vm.importBackupJsonDetailed(pureRepoExport)
        assertTrue(backupResult.success)
        assertTrue(vmPrefs.useIzzyOnDroid.get())
        val vmSavedRepo = vmPrefs.readFDroidReposSafe()
            .firstOrNull { it.normalizedUrl == "https://repo.example.org/android/fdroid/repo" }
        assertNotNull(vmSavedRepo)
        assertEquals(fpA.uppercase(), vmSavedRepo!!.normalizedFingerprint)
    }

    @Test
    fun `applyObtainiumImport with importInstalledMappings false skips installed bindings and prerelease overrides while still importing selected watchlist`() {
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://github.com/TeamNewPipe/NewPipe",
                  "name": "NewPipe",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "nodomain.freeyourgadget.gadgetbridge",
                  "url": "https://codeberg.org/Freeyourgadget/Gadgetbridge",
                  "name": "Gadgetbridge",
                  "overrideSource": "Codeberg",
                  "additionalSettings": { "includePrereleases": true }
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = rawJson,
            installedPackageNames = setOf("org.schabi.newpipe")
        )
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useGitHub.put(false)
            useCodeberg.put(false)
        }
        val vm = SettingsViewModel(prefs = prefs)

        val (mappings, repos, watched) = vm.applyObtainiumImport(
            preview = preview,
            importInstalledMappings = false,
            importFDroidRepos = false,
            selectedWatchedPackages = setOf("nodomain.freeyourgadget.gadgetbridge")
        )

        assertEquals(0, mappings)
        assertEquals(0, repos)
        assertEquals(1, watched)
        assertNull(prefs.readCustomRepoBindingsSafe()["org.schabi.newpipe"])
        assertEquals(PreReleaseOverride.DEFAULT, prefs.getAppPreReleaseOverride("org.schabi.newpipe"))
        assertFalse(prefs.useGitHub.get())

        // Selected watched app was still persisted with its Codeberg binding and prerelease override
        assertEquals(listOf("nodomain.freeyourgadget.gadgetbridge"), prefs.readWatchedAppsSafe().map { it.packageName })
        assertTrue(prefs.readCustomRepoBindingsSafe()["nodomain.freeyourgadget.gadgetbridge"]?.isCodeberg == true)
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("nodomain.freeyourgadget.gadgetbridge"))
        assertTrue(prefs.useCodeberg.get())
    }

    @Test
    fun `applyObtainiumImport delegates bindings to repoMappingManager and enables GitHub, GitLab and Codeberg`() {
        val rawJson = """
            [
              {
                "id": "org.schabi.newpipe",
                "url": "https://github.com/TeamNewPipe/NewPipe",
                "name": "NewPipe"
              },
              {
                "id": "org.videolan.vlc",
                "url": "https://gitlab.com/videolan/vlc-android",
                "name": "VLC",
                "overrideSource": "GitLab"
              },
              {
                "id": "nodomain.freeyourgadget.gadgetbridge",
                "url": "https://codeberg.org/Freeyourgadget/Gadgetbridge",
                "name": "Gadgetbridge",
                "overrideSource": "Codeberg"
              }
            ]
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = rawJson,
            installedPackageNames = setOf(
                "org.schabi.newpipe",
                "org.videolan.vlc",
                "nodomain.freeyourgadget.gadgetbridge"
            )
        )
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useGitHub.put(false)
            useGitLab.put(false)
            useCodeberg.put(false)
        }
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val vm = SettingsViewModel(prefs = prefs, repoMappingManager = manager)

        val (mappings, repos, watched) = vm.applyObtainiumImport(
            preview = preview,
            importInstalledMappings = true,
            importFDroidRepos = false,
            selectedWatchedPackages = emptySet()
        )

        assertEquals(3, mappings)
        assertEquals(0, repos)
        assertEquals(0, watched)
        assertTrue(manager.getCustomBinding("org.schabi.newpipe")?.isGitHub == true)
        assertTrue(manager.getCustomBinding("org.videolan.vlc")?.isGitLab == true)
        assertTrue(manager.getCustomBinding("nodomain.freeyourgadget.gadgetbridge")?.isCodeberg == true)
        assertTrue(prefs.useGitHub.get())
        assertTrue(prefs.useGitLab.get())
        assertTrue(prefs.useCodeberg.get())
    }

    @Test
    fun `applyObtainiumImport skips blocked, malformed, invalid-fingerprint and duplicate detectedFDroidRepos`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
        }
        val vm = SettingsViewModel(prefs = prefs)
        // Pre-configure one repo so the duplicate entry fails addFDroidRepoConfig with ALREADY_CONFIGURED
        assertTrue(
            vm.addFDroidRepoConfig(
                rawUrl = "https://already.example.org/fdroid/repo",
                explicitName = "Already Present",
                explicitFingerprint = fpB
            ).isSuccess
        )

        val preview = ObtainiumImportPreview(
            detectedFDroidRepos = listOf(
                CustomFDroidRepo(
                    name = "Blocked LAN Repo",
                    baseUrl = "https://192.168.1.50/fdroid/repo",
                    fingerprint = fpA
                ),
                CustomFDroidRepo(
                    name = "Blocked Loopback Repo",
                    baseUrl = "https://127.0.0.1/fdroid/repo",
                    fingerprint = fpA
                ),
                CustomFDroidRepo(
                    name = "Malformed URL Repo",
                    baseUrl = "not-a-valid-url",
                    fingerprint = fpA
                ),
                CustomFDroidRepo(
                    name = "Invalid Fingerprint Repo",
                    baseUrl = "https://badfp.example.org/fdroid/repo",
                    fingerprint = "short-fp"
                ),
                CustomFDroidRepo(
                    name = "Duplicate Repo",
                    baseUrl = "https://already.example.org/fdroid/repo",
                    fingerprint = fpB
                ),
                CustomFDroidRepo(
                    name = "Valid Repo",
                    baseUrl = "https://valid.example.org/fdroid/repo",
                    fingerprint = fpA
                )
            )
        )

        val (mappings, repos, watched) = vm.applyObtainiumImport(
            preview = preview,
            importInstalledMappings = false,
            importFDroidRepos = true,
            selectedWatchedPackages = emptySet()
        )

        assertEquals(0, mappings)
        assertEquals(1, repos)
        assertEquals(0, watched)
        val savedUrls = prefs.readFDroidReposSafe().map { it.normalizedUrl }
        assertTrue("https://valid.example.org/fdroid/repo" in savedUrls)
        assertFalse(savedUrls.any { it.contains("192.168.1.50") || it.contains("127.0.0.1") || it.contains("badfp.example.org") })
    }

    @Test
    fun `parseObtainiumImportPreview enforces MAX_BACKUP_JSON_CHARS and rejects invalid JSON`() {
        val vm = SettingsViewModel(prefs = Prefs(InMemoryPrefsBackend()))

        val oversized = " ".repeat(SettingsViewModel.MAX_BACKUP_JSON_CHARS + 1)
        assertNull(vm.parseObtainiumImportPreview(oversized, emptySet()))
        assertNull(vm.parseObtainiumImportPreview("", emptySet()))
        assertNull(vm.parseObtainiumImportPreview("{not-valid-json", emptySet()))
        assertNull(vm.parseObtainiumImportPreview("""{"schemaVersion":2,"useGitHub":true}""", emptySet()))

        val validJson = """[{"id":"org.schabi.newpipe","url":"https://github.com/TeamNewPipe/NewPipe","name":"NewPipe"}]"""
        val preview = vm.parseObtainiumImportPreview(validJson, setOf("org.schabi.newpipe"))
        assertNotNull(preview)
        assertEquals(1, preview!!.matchedInstalledBindings.size)
        assertTrue(preview.matchedInstalledBindings.containsKey("org.schabi.newpipe"))
    }

    @Test
    fun `exportObtainiumJson serializes stored customRepoBindings via InMemoryPrefsBackend`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.writeCustomRepoBindings(
            mapOf(
                "org.schabi.newpipe" to RepoBinding(
                    type = "github",
                    repo = "TeamNewPipe/NewPipe",
                    assetFilterRegex = "arm64-v8a"
                ),
                "org.kde.krita" to RepoBinding(
                    type = "gitlab",
                    repo = "kde/graphics/mobile/krita",
                    host = "invent.kde.org"
                ),
                "nodomain.freeyourgadget.gadgetbridge" to RepoBinding(
                    type = "codeberg",
                    repo = "Freeyourgadget/Gadgetbridge"
                )
            )
        )
        val vm = SettingsViewModel(prefs = prefs)

        val exported = vm.exportObtainiumJson(
            appNamesByPackage = mapOf("org.schabi.newpipe" to "NewPipe Custom")
        )
        assertTrue(ObtainiumManager.isObtainiumJson(exported))

        val entries = ObtainiumManager.parseObtainiumApps(exported).associateBy { it.id }
        assertEquals(3, entries.size)
        assertEquals("NewPipe Custom", entries["org.schabi.newpipe"]?.name)
        assertEquals("GitHub", entries["org.schabi.newpipe"]?.overrideSource)
        assertEquals(
            "arm64-v8a",
            ObtainiumManager.parseAdditionalSettings(entries["org.schabi.newpipe"]?.additionalSettings).apkFilterRegex
        )
        // Missing from appNamesByPackage falls back to last repo path segment
        assertEquals("krita", entries["org.kde.krita"]?.name)
        assertEquals("https://invent.kde.org/kde/graphics/mobile/krita", entries["org.kde.krita"]?.url)
        assertEquals("GitLab", entries["org.kde.krita"]?.overrideSource)
        assertEquals("Gadgetbridge", entries["nodomain.freeyourgadget.gadgetbridge"]?.name)
        assertEquals("Codeberg", entries["nodomain.freeyourgadget.gadgetbridge"]?.overrideSource)
    }
}
