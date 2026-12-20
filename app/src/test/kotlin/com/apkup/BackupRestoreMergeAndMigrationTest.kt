package com.apkup

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.ApkUpBackupConfig
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.WatchedAppEntry
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.RepoMappingManager
import com.apkup.viewmodel.SettingsViewModel
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class BackupRestoreMergeAndMigrationTest {

    private companion object {
        const val VALID_FP_A = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
        const val VALID_FP_B = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB"
        const val VALID_FP_C = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC"
        const val VALID_FP_COLON = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        const val VALID_FP_COLON_NORMALIZED = "AABBCCDDEEFF00112233445566778899AABBCCDDEEFF00112233445566778899"
        const val INVALID_FP_SHORT = "DEADBEEF"
    }

    private data class Harness(
        val prefs: Prefs,
        val repoMappingManager: RepoMappingManager?,
        val viewModel: SettingsViewModel,
        val gson: Gson
    )

    private fun createHarness(withRepoMappingManager: Boolean = false): Harness {
        val gson = GsonBuilder().create()
        val prefs = Prefs(InMemoryPrefsBackend(), gson = gson)
        val manager = if (withRepoMappingManager) {
            // Mirrors production DI wiring in MainModule.kt with context = null for offline JVM tests.
            RepoMappingManager(context = null, prefs = prefs, gson = gson)
        } else {
            null
        }
        val viewModel = SettingsViewModel(
            prefs = prefs,
            gson = gson,
            repoMappingManager = manager
        )
        return Harness(
            prefs = prefs,
            repoMappingManager = manager,
            viewModel = viewModel,
            gson = gson
        )
    }

    private fun toJson(config: ApkUpBackupConfig, gson: Gson = Gson()): String = gson.toJson(config)

    private fun expectedCustomFDroidId(normalizedBaseUrl: String): String =
        "custom_" + normalizedBaseUrl.lowercase(Locale.ROOT).hashCode().toUInt().toString(16)

    // =========================================================================
    // 1. Characterization tests: RepoMappingManager.setCustomBindings & Replace
    // =========================================================================

    @Test
    fun characterization_replaceModeWithRealRepoMappingManagerMergesViaPutAll() {
        // CHARACTERIZATION TEST (follow-up ticket):
        // Production DI always injects a non-null RepoMappingManager into SettingsViewModel.
        // In Replace mode (mergeMode = false), SettingsViewModel delegates to
        // RepoMappingManager.setCustomBindings(finalBindings), which currently loads
        // existing bindings via getCustomBindings().toMutableMap() and applies putAll(sanitized).
        // As a result, pre-existing bindings are NOT removed in Replace mode when
        // repoMappingManager != null.
        val harness = createHarness(withRepoMappingManager = true)
        val existingBinding = RepoBinding(type = "github", repo = "ExistingOrg/ExistingApp")
        val incomingBinding = RepoBinding(type = "github", repo = "IncomingOrg/IncomingApp")
        harness.prefs.writeCustomRepoBindings(mapOf("com.existing.app" to existingBinding))
        harness.repoMappingManager!!.markSignatureIncompatible(
            packageName = "com.incoming.app",
            binding = incomingBinding,
            installedSha256 = VALID_FP_A
        )

        val backup = ApkUpBackupConfig(
            customRepoBindings = mapOf("com.incoming.app" to incomingBinding)
        )
        val result = harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false)

        assertTrue(result.success)
        val stored = harness.prefs.readCustomRepoBindingsSafe()
        assertEquals(setOf("com.existing.app", "com.incoming.app"), stored.keys)
        assertEquals(existingBinding, stored["com.existing.app"])
        assertEquals(incomingBinding, stored["com.incoming.app"])
        // Side-effect of real RepoMappingManager.setCustomBindings: clears signature mismatch for imported keys.
        assertFalse(
            harness.repoMappingManager.isSignatureIncompatible(
                packageName = "com.incoming.app",
                binding = incomingBinding,
                installedSha256 = VALID_FP_A
            )
        )
    }

    @Test
    fun replaceModeWithNullRepoMappingManagerOverwritesExistingBindings() {
        val harness = createHarness(withRepoMappingManager = false)
        val existingBinding = RepoBinding(type = "github", repo = "ExistingOrg/ExistingApp")
        val incomingBinding = RepoBinding(type = "codeberg", repo = "IncomingOrg/IncomingApp")
        harness.prefs.writeCustomRepoBindings(mapOf("com.existing.app" to existingBinding))

        val backup = ApkUpBackupConfig(
            customRepoBindings = mapOf("com.incoming.app" to incomingBinding)
        )
        val result = harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false)

        assertTrue(result.success)
        val stored = harness.prefs.readCustomRepoBindingsSafe()
        assertEquals(mapOf("com.incoming.app" to incomingBinding), stored)
    }

    @Test
    fun characterization_replaceModeSkipsEmptyOrAllInvalidCustomRepoBindings() {
        // CHARACTERIZATION TEST (follow-up ticket):
        // SettingsViewModel guards customRepoBindings writes with `if (sanitizedBindings.isNotEmpty())`.
        // Therefore, in Replace mode (mergeMode = false), importing an empty customRepoBindings map
        // or a map whose entries are all dropped by sanitization leaves pre-existing bindings intact
        // for both repoMappingManager = null and real RepoMappingManager.
        val existingBinding = RepoBinding(type = "github", repo = "KeepMe/Repo")
        val emptyBackup = ApkUpBackupConfig(customRepoBindings = emptyMap())
        val allInvalidBackup = ApkUpBackupConfig(
            customRepoBindings = mapOf(
                "invalid pkg" to RepoBinding(type = "github", repo = "Org/Repo"),
                "com.lan.app" to RepoBinding(type = "gitlab", repo = "Org/Repo", host = "192.168.1.50")
            )
        )

        for (withManager in listOf(false, true)) {
            val harness = createHarness(withRepoMappingManager = withManager)
            harness.prefs.writeCustomRepoBindings(mapOf("com.keep.app" to existingBinding))

            assertTrue(
                harness.viewModel.importBackupJsonDetailed(toJson(emptyBackup), mergeMode = false).success
            )
            assertEquals(
                mapOf("com.keep.app" to existingBinding),
                harness.prefs.readCustomRepoBindingsSafe()
            )

            assertTrue(
                harness.viewModel.importBackupJsonDetailed(toJson(allInvalidBackup), mergeMode = false).success
            )
            assertEquals(
                mapOf("com.keep.app" to existingBinding),
                harness.prefs.readCustomRepoBindingsSafe()
            )
        }
    }

    // =========================================================================
    // 2. Merge, Replace & Sanitization across all 12 state collections
    // =========================================================================

    @Test
    fun ignoredAppsIgnoredVersionsAndIgnoredVersionEntriesMergeReplaceAndSanitize() {
        val harness = createHarness()
        val existingEntry = IgnoredVersionEntry(
            id = 10,
            packageName = "com.existing.app",
            appName = "Existing App",
            version = "1.0.0",
            versionCode = 100L,
            sourceName = "GitHub"
        )
        harness.prefs.ignoredApps.put(listOf("com.existing.app", "com.shared.app"))
        harness.prefs.ignoredVersions.put(listOf(10, 20))
        harness.prefs.ignoredVersionEntries.put(listOf(existingEntry))

        val incomingDuplicateEntry = IgnoredVersionEntry(
            id = 10,
            packageName = "com.existing.app",
            appName = "Duplicate Should Be Dropped",
            version = "1.0.0-dup",
            versionCode = 100L,
            sourceName = "Play"
        )
        val incomingNewEntry = IgnoredVersionEntry(
            id = 20,
            packageName = "com.new.app",
            appName = "New App",
            version = "2.0.0",
            versionCode = 200L,
            sourceName = "FDroid"
        )

        val backup = ApkUpBackupConfig(
            ignoredApps = listOf(
                "  com.shared.app  ",
                "com.new.app",
                "com.new.app",
                "invalid package",
                "singleword",
                ""
            ),
            ignoredVersions = listOf(20, 30, 30),
            ignoredVersionEntries = listOf(incomingDuplicateEntry, incomingNewEntry, incomingNewEntry)
        )

        // Merge mode: preserves existing, adds new, deduplicates, keeps first on entry key conflict
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
        assertEquals(
            listOf("com.existing.app", "com.shared.app", "com.new.app"),
            harness.prefs.ignoredApps.get()
        )
        assertEquals(listOf(10, 20, 30), harness.prefs.ignoredVersions.get())
        val mergedEntries = harness.prefs.readIgnoredVersionEntriesSafe()
        assertEquals(2, mergedEntries.size)
        assertEquals("Existing App", mergedEntries[0].appName)
        assertEquals("com.new.app", mergedEntries[1].packageName)

        // Replace mode: replaces all three lists with sanitized backup values
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false).success)
        assertEquals(listOf("com.shared.app", "com.new.app"), harness.prefs.ignoredApps.get())
        assertEquals(listOf(20, 30), harness.prefs.ignoredVersions.get())
        val replacedEntries = harness.prefs.readIgnoredVersionEntriesSafe()
        assertEquals(2, replacedEntries.size)
        assertEquals("Duplicate Should Be Dropped", replacedEntries[0].appName)
        assertEquals("com.new.app", replacedEntries[1].packageName)
    }

    @Test
    fun customFDroidReposMergeReplaceAndSanitize() {
        val harness = createHarness()
        val existingRepo = CustomFDroidRepo(
            id = "existing_repo",
            name = "Existing Repo Name",
            baseUrl = "https://repo.example.org/fdroid/repo",
            fingerprint = VALID_FP_A,
            enabled = true
        )
        harness.prefs.writeCustomFDroidRepos(listOf(existingRepo))

        val backup = ApkUpBackupConfig(
            customFDroidRepos = listOf(
                // Case-insensitive + scheme/index-filename normalized collision with existingRepo
                CustomFDroidRepo(
                    id = "incoming_dup",
                    name = "Incoming Duplicate Should Lose In Merge",
                    baseUrl = "fdroidrepo://REPO.EXAMPLE.ORG/fdroid/index-v2.json?fingerprint=$VALID_FP_A",
                    fingerprint = VALID_FP_A,
                    enabled = false
                ),
                // Valid new repo with blank name (defaults to host without www.) and colon fingerprint
                CustomFDroidRepo(
                    id = "new_repo",
                    name = "   ",
                    baseUrl = "https://www.apps.example.net/fdroid/index-v1.jar",
                    fingerprint = VALID_FP_COLON,
                    enabled = true
                ),
                // Rejected: non-HTTPS
                CustomFDroidRepo(
                    id = "http_repo",
                    name = "Insecure",
                    baseUrl = "http://insecure.example.org/repo",
                    fingerprint = VALID_FP_B
                ),
                // Rejected: disallowed LAN/localhost host
                CustomFDroidRepo(
                    id = "lan_repo",
                    name = "Localhost",
                    baseUrl = "https://127.0.0.1/fdroid/repo",
                    fingerprint = VALID_FP_B
                ),
                CustomFDroidRepo(
                    id = "local_domain",
                    name = "Local Domain",
                    baseUrl = "https://server.local/fdroid/repo",
                    fingerprint = VALID_FP_B
                ),
                // Rejected: invalid SHA-256 fingerprint
                CustomFDroidRepo(
                    id = "bad_fp",
                    name = "Bad FP",
                    baseUrl = "https://badfp.example.org/repo",
                    fingerprint = INVALID_FP_SHORT
                )
            )
        )

        // Merge mode: existing wins on URL collision, valid new repo is appended, invalid ones dropped
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
        val merged = harness.prefs.readCustomFDroidReposSafe()
        assertEquals(2, merged.size)
        assertEquals("Existing Repo Name", merged[0].name)
        assertEquals("https://repo.example.org/fdroid/repo", merged[0].baseUrl)
        assertEquals("apps.example.net", merged[1].name)
        assertEquals("https://www.apps.example.net/fdroid/repo", merged[1].baseUrl)
        assertEquals(VALID_FP_COLON_NORMALIZED, merged[1].fingerprint)

        // Replace mode: incoming sanitized list replaces existing
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false).success)
        val replaced = harness.prefs.readCustomFDroidReposSafe()
        assertEquals(2, replaced.size)
        assertEquals("Incoming Duplicate Should Lose In Merge", replaced[0].name)
        assertEquals("https://repo.example.org/fdroid/repo", replaced[0].baseUrl)
        assertEquals("https://www.apps.example.net/fdroid/repo", replaced[1].baseUrl)
    }

    @Test
    fun watchedAppsMergeReplaceConflictPriorityAndSanitization() {
        val harness = createHarness()
        harness.prefs.writeWatchedApps(
            listOf(
                WatchedAppEntry(packageName = "com.existing.only", appName = "Existing Only", seenVersion = "1.0"),
                WatchedAppEntry(packageName = "com.conflict.app", appName = "Old Name", seenVersion = "1.0", seenVersionCode = 10L)
            )
        )

        val backup = ApkUpBackupConfig(
            watchedApps = listOf(
                WatchedAppEntry(packageName = "  com.conflict.app  ", appName = "Updated Name", seenVersion = "2.0", seenVersionCode = 20L),
                WatchedAppEntry(packageName = "com.conflict.app", appName = "Duplicate Later Dropped", seenVersion = "3.0"),
                WatchedAppEntry(packageName = "com.blank.name", appName = "   "),
                WatchedAppEntry(packageName = "not a valid package", appName = "Bad"),
                WatchedAppEntry(packageName = "", appName = "Empty")
            )
        )

        // Merge mode: existing preserved, incoming overwrites on matching packageName
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
        val merged = harness.prefs.readWatchedAppsSafe().associateBy { it.packageName }
        assertEquals(setOf("com.existing.only", "com.conflict.app", "com.blank.name"), merged.keys)
        assertEquals("Existing Only", merged.getValue("com.existing.only").appName)
        assertEquals("Updated Name", merged.getValue("com.conflict.app").appName)
        assertEquals(20L, merged.getValue("com.conflict.app").seenVersionCode)
        assertEquals("com.blank.name", merged.getValue("com.blank.name").appName)

        // Replace mode: existing-only app is removed
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false).success)
        val replaced = harness.prefs.readWatchedAppsSafe().associateBy { it.packageName }
        assertEquals(setOf("com.conflict.app", "com.blank.name"), replaced.keys)
        assertEquals("Updated Name", replaced.getValue("com.conflict.app").appName)
    }

    @Test
    fun customRepoBindingsMergeNormalizationAndSanitizationWithBothNullAndRealManager() {
        for (withManager in listOf(false, true)) {
            val harness = createHarness(withRepoMappingManager = withManager)
            harness.prefs.writeCustomRepoBindings(
                mapOf(
                    "com.existing.only" to RepoBinding(type = "github", repo = "Existing/Only"),
                    "com.conflict.app" to RepoBinding(type = "github", repo = "OldOrg/OldRepo")
                )
            )

            val backup = ApkUpBackupConfig(
                customRepoBindings = mapOf(
                    // Valid GitHub: trims pkg, lowercases type, strips slashes & .git, trims regex
                    "  com.conflict.app  " to RepoBinding(
                        type = "GitHub",
                        repo = "/NewOrg/NewRepo.git/",
                        assetFilterRegex = "  .*arm64.*\\.apk  "
                    ),
                    // Valid nested GitLab path (>= 2 segments) on custom public host
                    "com.gitlab.nested" to RepoBinding(
                        type = "GITLAB",
                        repo = "group/subgroup/project.git",
                        host = "gitlab.example.org"
                    ),
                    // Valid Codeberg (exactly 2 segments)
                    "com.codeberg.app" to RepoBinding(
                        type = "Codeberg",
                        repo = "owner/app"
                    ),
                    // Rejected: invalid package name
                    "bad pkg name" to RepoBinding(type = "github", repo = "Org/Repo"),
                    // Rejected: unsupported forge type
                    "com.unsupported.type" to RepoBinding(type = "bitbucket", repo = "Org/Repo"),
                    // Rejected: GitHub arity != 2
                    "com.github.nested" to RepoBinding(type = "github", repo = "org/sub/repo"),
                    // Rejected: path traversal slug segment
                    "com.slug.traversal" to RepoBinding(type = "github", repo = "org/.."),
                    // Rejected: invalid regex pattern
                    "com.bad.regex" to RepoBinding(type = "github", repo = "org/repo", assetFilterRegex = "[unclosed"),
                    // Rejected: disallowed LAN / localhost host
                    "com.lan.host" to RepoBinding(type = "gitlab", repo = "org/repo", host = "192.168.1.10"),
                    "com.localhost.host" to RepoBinding(type = "codeberg", repo = "org/repo", host = "localhost")
                )
            )

            assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
            val stored = harness.prefs.readCustomRepoBindingsSafe()
            assertEquals(
                setOf("com.existing.only", "com.conflict.app", "com.gitlab.nested", "com.codeberg.app"),
                stored.keys
            )
            assertEquals(RepoBinding(type = "github", repo = "Existing/Only"), stored["com.existing.only"])
            assertEquals(
                RepoBinding(type = "github", repo = "NewOrg/NewRepo", assetFilterRegex = ".*arm64.*\\.apk"),
                stored["com.conflict.app"]
            )
            assertEquals(
                RepoBinding(type = "gitlab", repo = "group/subgroup/project", host = "gitlab.example.org"),
                stored["com.gitlab.nested"]
            )
            assertEquals(
                RepoBinding(type = "codeberg", repo = "owner/app"),
                stored["com.codeberg.app"]
            )
        }
    }

    @Test
    fun mapBasedSourceAndPreReleaseOverridesMergeReplaceAndSanitize() {
        val harness = createHarness()
        harness.prefs.pinnedAppSources.put(
            mapOf("com.existing.app" to SourcePriorityKeys.PLAY, "com.conflict.app" to SourcePriorityKeys.FDROID)
        )
        harness.prefs.manualAppSourceOverrides.put(
            mapOf(
                "com.existing.app" to AppSourceSubFilter.PLAY_STORE.name,
                "com.conflict.app" to AppSourceSubFilter.FDROID_OFFICIAL.name
            )
        )
        harness.prefs.originalInstallOrigins.put(
            mapOf(
                "com.existing.app" to InstallOrigin.PLAY_STORE.name,
                "com.conflict.app" to InstallOrigin.FDROID.name
            )
        )
        harness.prefs.lastInstalledUpdateSources.put(
            mapOf("com.existing.app" to "Play", "com.conflict.app" to "F-Droid")
        )
        harness.prefs.appPreReleaseOverrides.put(
            mapOf(
                "com.existing.app" to PreReleaseOverride.ALLOW,
                "com.conflict.app" to PreReleaseOverride.ALLOW
            )
        )

        val backup = ApkUpBackupConfig(
            pinnedAppSources = mapOf(
                " com.conflict.app " to SourcePriorityKeys.GITHUB,
                "com.new.app" to SourcePriorityKeys.CODEBERG,
                "com.bad.key" to "UnknownSourceKey",
                "invalid pkg" to SourcePriorityKeys.PLAY
            ),
            manualAppSourceOverrides = mapOf(
                "com.conflict.app" to AppSourceSubFilter.GITHUB.name,
                "com.new.app" to AppSourceSubFilter.GITLAB.name,
                "com.bad.sub" to "NOT_A_SUBFILTER",
                "invalid pkg" to AppSourceSubFilter.GITHUB.name
            ),
            originalInstallOrigins = mapOf(
                "com.conflict.app" to InstallOrigin.APKMIRROR.name,
                "com.new.app" to InstallOrigin.OEM_STORE.name,
                // Non-persistable origins must be dropped
                "com.sideload.app" to InstallOrigin.SIDELOAD.name,
                "com.system.app" to InstallOrigin.SYSTEM.name,
                "com.unknown.app" to InstallOrigin.UNKNOWN.name,
                "com.restored.app" to InstallOrigin.RESTORED.name,
                "invalid pkg" to InstallOrigin.PLAY_STORE.name
            ),
            lastInstalledUpdateSources = mapOf(
                "com.conflict.app" to "GitHub",
                "com.new.app" to "Codeberg",
                "com.blank.src" to "   ",
                "com.toolong.src" to "x".repeat(129),
                "invalid pkg" to "GitHub"
            ),
            appPreReleaseOverrides = mapOf(
                "com.conflict.app" to PreReleaseOverride.BLOCK,
                "com.new.app" to PreReleaseOverride.ALLOW,
                "com.bad.mode" to "MAYBE",
                "invalid pkg" to PreReleaseOverride.ALLOW
            )
        )

        // Merge mode: existing keys preserved, incoming wins on conflict, invalid entries dropped
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
        assertEquals(
            mapOf(
                "com.existing.app" to SourcePriorityKeys.PLAY,
                "com.conflict.app" to SourcePriorityKeys.GITHUB,
                "com.new.app" to SourcePriorityKeys.CODEBERG
            ),
            harness.prefs.readPinnedAppSourcesSafe()
        )
        assertEquals(
            mapOf(
                "com.existing.app" to AppSourceSubFilter.PLAY_STORE.name,
                "com.conflict.app" to AppSourceSubFilter.GITHUB.name,
                "com.new.app" to AppSourceSubFilter.GITLAB.name
            ),
            harness.prefs.readManualAppSourceOverridesSafe()
        )
        assertEquals(
            mapOf(
                "com.existing.app" to InstallOrigin.PLAY_STORE.name,
                "com.conflict.app" to InstallOrigin.APKMIRROR.name,
                "com.new.app" to InstallOrigin.OEM_STORE.name
            ),
            harness.prefs.readOriginalInstallOriginsSafe()
        )
        assertEquals(
            mapOf(
                "com.existing.app" to "Play",
                "com.conflict.app" to "GitHub",
                "com.new.app" to "Codeberg"
            ),
            harness.prefs.readLastInstalledUpdateSourcesSafe()
        )
        assertEquals(
            mapOf(
                "com.existing.app" to PreReleaseOverride.ALLOW,
                "com.conflict.app" to PreReleaseOverride.BLOCK,
                "com.new.app" to PreReleaseOverride.ALLOW
            ),
            harness.prefs.readAppPreReleaseOverridesSafe()
        )

        // Replace mode: existing-only entries are removed
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false).success)
        assertEquals(
            mapOf("com.conflict.app" to SourcePriorityKeys.GITHUB, "com.new.app" to SourcePriorityKeys.CODEBERG),
            harness.prefs.readPinnedAppSourcesSafe()
        )
        assertEquals(
            mapOf(
                "com.conflict.app" to AppSourceSubFilter.GITHUB.name,
                "com.new.app" to AppSourceSubFilter.GITLAB.name
            ),
            harness.prefs.readManualAppSourceOverridesSafe()
        )
        assertEquals(
            mapOf(
                "com.conflict.app" to InstallOrigin.APKMIRROR.name,
                "com.new.app" to InstallOrigin.OEM_STORE.name
            ),
            harness.prefs.readOriginalInstallOriginsSafe()
        )
        assertEquals(
            mapOf("com.conflict.app" to "GitHub", "com.new.app" to "Codeberg"),
            harness.prefs.readLastInstalledUpdateSourcesSafe()
        )
        assertEquals(
            mapOf("com.conflict.app" to PreReleaseOverride.BLOCK, "com.new.app" to PreReleaseOverride.ALLOW),
            harness.prefs.readAppPreReleaseOverridesSafe()
        )
    }

    @Test
    fun updateHistoryMergeReplaceDeduplicationAndSanitization() {
        val harness = createHarness()
        val existingUnique = UpdateHistoryEntry(
            packageName = "com.existing.app",
            appName = "Existing App",
            oldVersion = "1.0",
            newVersion = "1.1",
            newVersionCode = 11L,
            sourceName = "Play",
            installedAtMillis = 1_000L,
            installModeName = UpdateInstallMode.MANUAL.name
        )
        val existingConflict = UpdateHistoryEntry(
            packageName = "com.shared.app",
            appName = "Old Shared Name",
            oldVersion = "1.0",
            newVersion = "2.0",
            newVersionCode = 20L,
            sourceName = "GitHub",
            installedAtMillis = 2_000L,
            installModeName = UpdateInstallMode.MANUAL.name
        )
        harness.prefs.replaceUpdateHistory(listOf(existingUnique, existingConflict))

        val incomingConflict = UpdateHistoryEntry(
            packageName = "  com.shared.app  ",
            appName = "Incoming Shared Name",
            oldVersion = "1.0",
            newVersion = "2.0",
            newVersionCode = 20L,
            sourceName = "GitHub",
            installedAtMillis = 2_000L,
            installModeName = UpdateInstallMode.AUTO_SHIZUKU.name,
            previousVersionUrl = "https://github.com/org/repo/releases/tag/v1.0"
        )
        val incomingSanitized = UpdateHistoryEntry(
            packageName = "com.sanitized.app",
            appName = "   ",
            oldVersion = "a".repeat(150),
            newVersion = "b".repeat(150),
            newVersionCode = 30L,
            sourceName = "s".repeat(150),
            installedAtMillis = 3_000L,
            installModeName = "m".repeat(100),
            previousVersionUrl = "http://insecure.example.org/old.apk"
        )
        val incomingInvalidPkg = UpdateHistoryEntry(
            packageName = "invalid pkg",
            appName = "Should Drop",
            newVersionCode = 99L,
            installedAtMillis = 9_000L
        )

        val backup = ApkUpBackupConfig(
            updateHistory = listOf(incomingConflict, incomingSanitized, incomingInvalidPkg)
        )

        // Merge mode: (sanitizedHistory + existing) deduplicated by packageName_newVersionCode_installedAtMillis,
        // so incoming wins on duplicate key, sorted descending by installedAtMillis.
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
        val merged = harness.prefs.readUpdateHistorySafe()
        assertEquals(3, merged.size)
        // Sorted descending by installedAtMillis: 3000, 2000, 1000
        assertEquals("com.sanitized.app", merged[0].packageName)
        assertEquals("com.sanitized.app", merged[0].appName)
        assertEquals(100, merged[0].oldVersion.length)
        assertEquals(100, merged[0].newVersion.length)
        assertEquals(100, merged[0].sourceName.length)
        assertEquals(64, merged[0].installModeName.length)
        assertEquals("", merged[0].previousVersionUrl)

        assertEquals("com.shared.app", merged[1].packageName)
        assertEquals("Incoming Shared Name", merged[1].appName)
        assertEquals("https://github.com/org/repo/releases/tag/v1.0", merged[1].previousVersionUrl)

        assertEquals("com.existing.app", merged[2].packageName)

        // Replace mode: existing-only entry is removed
        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false).success)
        val replaced = harness.prefs.readUpdateHistorySafe()
        assertEquals(2, replaced.size)
        assertEquals(listOf("com.sanitized.app", "com.shared.app"), replaced.map { it.packageName })
    }

    // =========================================================================
    // 3. config.fdroidRepos import & Legacy customFDroidRepos migration
    // =========================================================================

    @Test
    fun fdroidReposImportResolvesPresetsValidatesCustomReposAndGeneratesHashIds() {
        val harness = createHarness()
        val expectedCustomUrl = "https://www.custom.example.org/fdroid/repo"
        val backup = ApkUpBackupConfig(
            fdroidRepos = listOf(
                // Built-in preset: canonical URL/fingerprint/name must be restored even if tampered in backup,
                // while preserving imported enabled = true.
                FDroidRepoConfig(
                    id = FDroidRepoConfig.ID_FDROID_OFFICIAL,
                    name = "Spoofed Name",
                    url = "https://evil.example.com/repo",
                    fingerprint = VALID_FP_A,
                    enabled = true,
                    isBuiltIn = false
                ),
                // Valid custom repo with blank ID (hash ID generated), blank name (host without www.),
                // colon-formatted fingerprint, and isTofuPinned = true.
                FDroidRepoConfig(
                    id = "",
                    name = "  ",
                    url = "fdroidrepo://www.custom.example.org/fdroid/index-v2.json",
                    fingerprint = VALID_FP_COLON,
                    enabled = true,
                    isBuiltIn = true,
                    isTofuPinned = true
                ),
                // Valid custom repo with empty fingerprint: isTofuPinned must be forced to false
                FDroidRepoConfig(
                    id = "tofu_without_fp",
                    name = "No FP Repo",
                    url = "https://nofp.example.org/repo",
                    fingerprint = "",
                    enabled = true,
                    isTofuPinned = true
                ),
                // Rejected: invalid SHA-256 fingerprint
                FDroidRepoConfig(
                    id = "bad_fp",
                    name = "Bad FP",
                    url = "https://badfp.example.org/repo",
                    fingerprint = INVALID_FP_SHORT,
                    enabled = true
                ),
                // Rejected: disallowed LAN host
                FDroidRepoConfig(
                    id = "lan_host",
                    name = "LAN",
                    url = "https://10.0.0.5/fdroid/repo",
                    fingerprint = VALID_FP_B,
                    enabled = true
                )
            )
        )

        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = false).success)
        val rawStored = harness.prefs.fdroidRepos.get()
        assertEquals(3, rawStored.size)

        val official = rawStored[0]
        assertEquals(FDroidRepoConfig.ID_FDROID_OFFICIAL, official.id)
        assertEquals("F-Droid", official.name)
        assertEquals("https://f-droid.org/repo", official.url)
        assertEquals(FDroidRepoConfig.FDROID_OFFICIAL_FINGERPRINT, official.fingerprint)
        assertTrue(official.enabled)
        assertTrue(official.isBuiltIn)

        val customHash = rawStored[1]
        assertEquals(expectedCustomFDroidId(expectedCustomUrl), customHash.id)
        assertEquals("custom.example.org", customHash.name)
        assertEquals(expectedCustomUrl, customHash.url)
        assertEquals(VALID_FP_COLON_NORMALIZED, customHash.fingerprint)
        assertFalse(customHash.isBuiltIn)
        assertTrue(customHash.isTofuPinned)

        val noFp = rawStored[2]
        assertEquals("tofu_without_fp", noFp.id)
        assertEquals("No FP Repo", noFp.name)
        assertEquals("https://nofp.example.org/repo", noFp.url)
        assertEquals("", noFp.fingerprint)
        assertFalse(noFp.isTofuPinned)

        // readFDroidReposSafe() surfaces the 5 built-in presets (with official enabled) + the 2 valid custom repos.
        val safeView = harness.prefs.readFDroidReposSafe()
        val safeCustoms = safeView.filter { !it.isBuiltIn }
        assertEquals(listOf(customHash.id, noFp.id), safeCustoms.map { it.id })
        assertTrue(safeView.first { it.id == FDroidRepoConfig.ID_FDROID_OFFICIAL }.enabled)
    }

    @Test
    fun characterization_fdroidReposImportOverwritesExistingInMergeMode() {
        // CHARACTERIZATION TEST (follow-up ticket):
        // SettingsViewModel imports config.fdroidRepos via `prefs.fdroidRepos.put(validatedRepos)`
        // without checking `mergeMode`. Even when mergeMode = true, existing unified fdroidRepos
        // entries not present in the backup are overwritten.
        val harness = createHarness()
        val existingCustom = FDroidRepoConfig(
            id = "existing_custom",
            name = "Existing Custom",
            url = "https://existing.example.org/repo",
            fingerprint = VALID_FP_A,
            enabled = true,
            isBuiltIn = false
        )
        harness.prefs.fdroidRepos.put(listOf(existingCustom))

        val incomingCustom = FDroidRepoConfig(
            id = "incoming_custom",
            name = "Incoming Custom",
            url = "https://incoming.example.org/repo",
            fingerprint = VALID_FP_B,
            enabled = true,
            isBuiltIn = false
        )
        val backup = ApkUpBackupConfig(fdroidRepos = listOf(incomingCustom))

        assertTrue(harness.viewModel.importBackupJsonDetailed(toJson(backup), mergeMode = true).success)
        val rawStored = harness.prefs.fdroidRepos.get()
        assertEquals(1, rawStored.size)
        assertEquals("incoming_custom", rawStored.single().id)
        assertEquals("https://incoming.example.org/repo", rawStored.single().url)
        val safeCustoms = harness.prefs.readFDroidReposSafe().filter { !it.isBuiltIn }
        assertEquals(listOf("incoming_custom"), safeCustoms.map { it.id })
    }

    @Test
    fun legacyCustomFDroidReposMigrationActivatesAndPopulatesUnifiedFdroidRepos() {
        // Case A: useCustomFDroidRepos = true enables matching disabled unified repo and adds new legacy repo as enabled.
        val harnessEnabled = createHarness()
        val existingDisabledUnified = FDroidRepoConfig(
            id = "existing_unified",
            name = "Existing Unified",
            url = "https://existing-legacy.example.org/fdroid/repo",
            fingerprint = VALID_FP_A,
            enabled = false,
            isBuiltIn = false
        )
        harnessEnabled.prefs.fdroidRepos.put(listOf(existingDisabledUnified))

        val newLegacyUrl = "https://new-legacy.example.org/fdroid/repo"
        val backupEnabled = ApkUpBackupConfig(
            useCustomFDroidRepos = true,
            fdroidRepos = null,
            customFDroidRepos = listOf(
                CustomFDroidRepo(
                    id = "legacy_existing",
                    name = "Existing Unified",
                    baseUrl = "https://existing-legacy.example.org/fdroid/repo",
                    fingerprint = VALID_FP_A,
                    enabled = true
                ),
                CustomFDroidRepo(
                    id = "",
                    name = "New Legacy Repo",
                    baseUrl = "https://new-legacy.example.org/fdroid/index-v2.json",
                    fingerprint = VALID_FP_C,
                    enabled = true,
                    isTofuPinned = true
                ),
                CustomFDroidRepo(
                    id = "legacy_disabled_entry",
                    name = "Disabled Legacy",
                    baseUrl = "https://disabled-legacy.example.org/repo",
                    fingerprint = "",
                    enabled = false,
                    isTofuPinned = true
                )
            )
        )

        assertTrue(harnessEnabled.viewModel.importBackupJsonDetailed(toJson(backupEnabled), mergeMode = false).success)
        val migratedEnabled = harnessEnabled.prefs.readFDroidReposSafe()
            .filter { !it.isBuiltIn }
            .associateBy { it.url }
        assertEquals(
            setOf(
                "https://existing-legacy.example.org/fdroid/repo",
                newLegacyUrl,
                "https://disabled-legacy.example.org/repo"
            ),
            migratedEnabled.keys
        )
        // Matching unified entry was flipped from disabled -> enabled
        assertTrue(migratedEnabled.getValue("https://existing-legacy.example.org/fdroid/repo").enabled)
        // New legacy entry got deterministic hash ID, enabled = true, isTofuPinned = true (valid fp)
        val migratedNew = migratedEnabled.getValue(newLegacyUrl)
        assertEquals(expectedCustomFDroidId(newLegacyUrl), migratedNew.id)
        assertEquals("New Legacy Repo", migratedNew.name)
        assertTrue(migratedNew.enabled)
        assertFalse(migratedNew.isBuiltIn)
        assertTrue(migratedNew.isTofuPinned)
        // Disabled legacy entry with empty fp has enabled = false and isTofuPinned = false
        val migratedDisabled = migratedEnabled.getValue("https://disabled-legacy.example.org/repo")
        assertFalse(migratedDisabled.enabled)
        assertFalse(migratedDisabled.isTofuPinned)

        // Case B: useCustomFDroidRepos = false keeps matching unified repo disabled and migrates new repo as disabled.
        val harnessDisabled = createHarness()
        harnessDisabled.prefs.fdroidRepos.put(listOf(existingDisabledUnified))
        val backupDisabled = backupEnabled.copy(useCustomFDroidRepos = false)

        assertTrue(harnessDisabled.viewModel.importBackupJsonDetailed(toJson(backupDisabled), mergeMode = false).success)
        val migratedWhenFlagOff = harnessDisabled.prefs.readFDroidReposSafe()
            .filter { !it.isBuiltIn }
            .associateBy { it.url }
        assertFalse(migratedWhenFlagOff.getValue("https://existing-legacy.example.org/fdroid/repo").enabled)
        assertFalse(migratedWhenFlagOff.getValue(newLegacyUrl).enabled)
    }

    // =========================================================================
    // 4. Schema version & MAX_BACKUP_JSON_CHARS rejection boundaries
    // =========================================================================

    @Test
    fun schemaVersionValidationAcceptsOneAndTwoAndRejectsZeroNegativeAndThree() {
        assertTrue(ApkUpBackupConfig(schemaVersion = 1).isSupportedSchemaVersion)
        assertTrue(ApkUpBackupConfig(schemaVersion = 2).isSupportedSchemaVersion)
        assertFalse(ApkUpBackupConfig(schemaVersion = 0).isSupportedSchemaVersion)
        assertFalse(ApkUpBackupConfig(schemaVersion = -1).isSupportedSchemaVersion)
        assertFalse(ApkUpBackupConfig(schemaVersion = 3).isSupportedSchemaVersion)

        val harness = createHarness()
        harness.prefs.ignoredApps.put(listOf("com.keep.unchanged"))

        for (invalidVersion in listOf(0, -1, 3)) {
            val raw = """{"schemaVersion":$invalidVersion,"ignoredApps":["com.should.not.import"]}"""
            assertNull("Expected previewBackupJson to reject schemaVersion=$invalidVersion", harness.viewModel.previewBackupJson(raw))
            val result = harness.viewModel.importBackupJsonDetailed(raw, mergeMode = false)
            assertFalse("Expected importBackupJsonDetailed to reject schemaVersion=$invalidVersion", result.success)
            assertEquals(listOf("com.keep.unchanged"), harness.prefs.ignoredApps.get())
        }

        for (validVersion in listOf(1, 2)) {
            val raw = """{"schemaVersion":$validVersion,"ignoredApps":["com.valid.v$validVersion"]}"""
            assertNotNull("Expected previewBackupJson to accept schemaVersion=$validVersion", harness.viewModel.previewBackupJson(raw))
            val result = harness.viewModel.importBackupJsonDetailed(raw, mergeMode = false)
            assertTrue("Expected importBackupJsonDetailed to accept schemaVersion=$validVersion", result.success)
            assertEquals(listOf("com.valid.v$validVersion"), harness.prefs.ignoredApps.get())
        }
    }

    @Test
    fun maxBackupJsonCharsExactLimitAcceptedAndLimitPlusOneRejected() {
        val harness = createHarness()
        val prefix = """{"schemaVersion":2,"ignoredApps":["com.boundary.app"]"""
        val suffix = "}"
        val exactPaddingLen = SettingsViewModel.MAX_BACKUP_JSON_CHARS - prefix.length - suffix.length
        assertTrue(exactPaddingLen > 0)

        // Build exact-limit valid JSON once using a pre-sized StringBuilder to keep memory overhead minimal.
        val sb = StringBuilder(SettingsViewModel.MAX_BACKUP_JSON_CHARS + 1)
        sb.append(prefix)
        val chunk = " ".repeat(4096)
        var remaining = exactPaddingLen
        while (remaining >= chunk.length) {
            sb.append(chunk)
            remaining -= chunk.length
        }
        if (remaining > 0) {
            sb.append(" ".repeat(remaining))
        }
        sb.append(suffix)

        val exactLimitJson = sb.toString()
        assertEquals(SettingsViewModel.MAX_BACKUP_JSON_CHARS, exactLimitJson.length)

        val previewAtLimit = harness.viewModel.previewBackupJson(exactLimitJson)
        assertNotNull(previewAtLimit)
        assertEquals(1, previewAtLimit!!.ignoredAppsBackup)
        assertTrue(harness.viewModel.importBackupJsonDetailed(exactLimitJson, mergeMode = false).success)
        assertEquals(listOf("com.boundary.app"), harness.prefs.ignoredApps.get())

        // Insert 1 extra space before closing brace to reach MAX_BACKUP_JSON_CHARS + 1.
        sb.insert(sb.length - 1, ' ')
        val overLimitJson = sb.toString()
        assertEquals(SettingsViewModel.MAX_BACKUP_JSON_CHARS + 1, overLimitJson.length)

        assertNull(harness.viewModel.previewBackupJson(overLimitJson))
        assertFalse(harness.viewModel.importBackupJsonDetailed(overLimitJson, mergeMode = false).success)
        // Existing state remains untouched after over-limit rejection.
        assertEquals(listOf("com.boundary.app"), harness.prefs.ignoredApps.get())
    }

    // =========================================================================
    // 5. previewBackupJson: all five count groups, normalization & deduplication
    // =========================================================================

    @Test
    fun previewBackupJsonComputesAllFiveCountGroupsWithNormalizationAndDeduplication() {
        val harness = createHarness()

        // Existing state across all 5 groups
        harness.prefs.writeCustomRepoBindings(
            mapOf(
                "com.repo.shared" to RepoBinding(type = "github", repo = "Org/Shared"),
                "com.repo.existing" to RepoBinding(type = "github", repo = "Org/Existing")
            )
        )
        harness.prefs.writeWatchedApps(
            listOf(
                WatchedAppEntry(packageName = "com.watch.shared", appName = "Shared"),
                WatchedAppEntry(packageName = "com.watch.existing", appName = "Existing")
            )
        )
        harness.prefs.ignoredApps.put(listOf("com.ignore.shared", "com.ignore.existing"))
        harness.prefs.ignoredVersionEntries.put(
            listOf(
                IgnoredVersionEntry(id = 1, packageName = "com.skip.shared", versionCode = 100L),
                IgnoredVersionEntry(id = 2, packageName = "com.skip.existing", versionCode = 200L)
            )
        )
        harness.prefs.writeCustomFDroidRepos(
            listOf(
                CustomFDroidRepo(
                    id = "fd_existing_1",
                    name = "Repo One",
                    baseUrl = "https://repo1.example.org/fdroid/repo",
                    fingerprint = VALID_FP_A
                ),
                CustomFDroidRepo(
                    id = "fd_existing_2",
                    name = "Repo Two",
                    baseUrl = "https://repo2.example.org/repo",
                    fingerprint = VALID_FP_B
                )
            )
        )

        val backup = ApkUpBackupConfig(
            customRepoBindings = mapOf(
                "com.repo.shared" to RepoBinding(type = "github", repo = "Org/SharedUpdated"),
                "com.repo.new" to RepoBinding(type = "codeberg", repo = "Org/New")
            ),
            watchedApps = listOf(
                WatchedAppEntry(packageName = "  com.watch.shared  ", appName = "Shared"),
                WatchedAppEntry(packageName = "com.watch.new", appName = "New"),
                WatchedAppEntry(packageName = "   ", appName = "Blank")
            ),
            ignoredApps = listOf("  com.ignore.shared  ", "com.ignore.new", "com.ignore.new", ""),
            ignoredVersionEntries = listOf(
                IgnoredVersionEntry(id = 1, packageName = "com.skip.shared", versionCode = 100L),
                IgnoredVersionEntry(id = 3, packageName = "com.skip.new", versionCode = 300L)
            ),
            customFDroidRepos = listOf(
                // Normalizes to https://repo1.example.org/fdroid/repo -> duplicate of existing
                CustomFDroidRepo(
                    id = "fd_dup",
                    name = "Repo One Dup",
                    baseUrl = "fdroidrepo://REPO1.EXAMPLE.ORG/fdroid/index-v2.json?fingerprint=$VALID_FP_A"
                ),
                // New valid HTTPS F-Droid repo -> counted as added
                CustomFDroidRepo(
                    id = "fd_new",
                    name = "Repo Three",
                    baseUrl = "https://repo3.example.org/fdroid"
                ),
                // Non-HTTPS URL -> normalizeRepoBaseUrl returns null -> not counted as added
                CustomFDroidRepo(
                    id = "fd_invalid",
                    name = "Insecure",
                    baseUrl = "http://insecure.example.org/repo"
                )
            )
        )

        val preview = harness.viewModel.previewBackupJson(toJson(backup))
        assertNotNull(preview)
        preview!!

        // 1. customRepos*
        assertEquals(2, preview.customReposCurrent)
        assertEquals(2, preview.customReposBackup)
        assertEquals(3, preview.customReposMerged)

        // 2. watchedApps*
        assertEquals(2, preview.watchedAppsCurrent)
        assertEquals(3, preview.watchedAppsBackup)
        assertEquals(3, preview.watchedAppsMerged)

        // 3. ignoredApps*
        assertEquals(2, preview.ignoredAppsCurrent)
        assertEquals(4, preview.ignoredAppsBackup)
        assertEquals(3, preview.ignoredAppsMerged)

        // 4. skippedVersions*
        assertEquals(2, preview.skippedVersionsCurrent)
        assertEquals(2, preview.skippedVersionsBackup)
        assertEquals(3, preview.skippedVersionsMerged)

        // 5. customFDroid*
        assertEquals(2, preview.customFDroidCurrent)
        assertEquals(3, preview.customFDroidBackup)
        assertEquals(3, preview.customFDroidMerged)
    }
}
