package com.apkup.data.obtainium

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.RepoMappingManager
import com.apkup.util.AppWatcherImporter
import com.apkup.viewmodel.SettingsViewModel
import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObtainiumManagerTest {

    @Test
    fun isObtainiumJsonDetectsArrayFormat() {
        val json = """
            [
              {
                "id": "org.schabi.newpipe",
                "url": "https://github.com/TeamNewPipe/NewPipe",
                "author": "TeamNewPipe",
                "name": "NewPipe",
                "overrideSource": "GitHub"
              }
            ]
        """.trimIndent()
        assertTrue(ObtainiumManager.isObtainiumJson(json))
    }

    @Test
    fun isObtainiumJsonDetectsContainerFormat() {
        val json = """
            {
              "apps": [
                {
                  "id": "org.videolan.vlc",
                  "url": "https://gitlab.com/videolan/vlc-android",
                  "author": "videolan",
                  "name": "VLC"
                }
              ],
              "settings": {}
            }
        """.trimIndent()
        assertTrue(ObtainiumManager.isObtainiumJson(json))
    }

    @Test
    fun isObtainiumJsonRejectsApkUpBackup() {
        val apkupBackup = """
            {
              "schemaVersion": 1,
              "exportedAtMillis": 1730000000000,
              "showSystemApps": false,
              "useGitHub": true
            }
        """.trimIndent()
        assertFalse(ObtainiumManager.isObtainiumJson(apkupBackup))
    }

    @Test
    fun isObtainiumJsonRejectsInvalidStrings() {
        assertFalse(ObtainiumManager.isObtainiumJson(""))
        assertFalse(ObtainiumManager.isObtainiumJson("random text"))
        assertFalse(ObtainiumManager.isObtainiumJson("{\"foo\": \"bar\"}"))
    }

    @Test
    fun parseObtainiumAppsExtractsCorrectEntries() {
        val json = """
            [
              {
                "id": "org.schabi.newpipe",
                "url": "https://github.com/TeamNewPipe/NewPipe/releases",
                "author": "TeamNewPipe",
                "name": "NewPipe",
                "overrideSource": "GitHub"
              },
              {
                "id": "com.vitorpamplona.amethyst",
                "url": "https://github.com/vitorpamplona/amethyst",
                "author": "vitorpamplona",
                "name": "Amethyst"
              }
            ]
        """.trimIndent()

        val apps = ObtainiumManager.parseObtainiumApps(json)
        assertEquals(2, apps.size)
        assertEquals("org.schabi.newpipe", apps[0].id)
        assertEquals("NewPipe", apps[0].name)
        assertEquals("com.vitorpamplona.amethyst", apps[1].id)
    }

    @Test
    fun convertUrlToBindingHandlesVariousFormats() {
        // GitHub standard
        val gh1 = ObtainiumManager.convertUrlToBinding("https://github.com/TeamNewPipe/NewPipe")
        assertNotNull(gh1)
        assertEquals("github", gh1!!.type)
        assertEquals("TeamNewPipe/NewPipe", gh1.repo)

        // GitHub with releases path
        val gh2 = ObtainiumManager.convertUrlToBinding("https://github.com/TeamNewPipe/NewPipe/releases/latest")
        assertNotNull(gh2)
        assertEquals("github", gh2!!.type)
        assertEquals("TeamNewPipe/NewPipe", gh2.repo)

        // GitHub slug
        val gh3 = ObtainiumManager.convertUrlToBinding("TeamNewPipe/NewPipe")
        assertNotNull(gh3)
        assertEquals("github", gh3!!.type)
        assertEquals("TeamNewPipe/NewPipe", gh3.repo)

        // GitLab standard
        val gl1 = ObtainiumManager.convertUrlToBinding("https://gitlab.com/videolan/vlc-android")
        assertNotNull(gl1)
        assertEquals("gitlab", gl1!!.type)
        assertEquals("videolan/vlc-android", gl1.repo)
        assertEquals("gitlab.com", gl1.resolvedHost)

        // GitLab with /-/releases
        val gl2 = ObtainiumManager.convertUrlToBinding("https://gitlab.com/videolan/vlc-android/-/releases")
        assertNotNull(gl2)
        assertEquals("gitlab", gl2!!.type)
        assertEquals("videolan/vlc-android", gl2.repo)

        // Self-hosted GitLab / KDE
        val kde = ObtainiumManager.convertUrlToBinding("https://invent.kde.org/network/tokodon/-/releases")
        assertNotNull(kde)
        assertEquals("gitlab", kde!!.type)
        assertEquals("network/tokodon", kde.repo)
        assertEquals("invent.kde.org", kde.resolvedHost)

        // GitLab classic subpaths and .git cutoffs
        val glTree = ObtainiumManager.convertUrlToBinding("https://gitlab.com/fdroid/fdroidclient/tree/master")
        assertNotNull(glTree)
        assertEquals("gitlab", glTree!!.type)
        assertEquals("fdroid/fdroidclient", glTree.repo)

        val glGitSubpath = ObtainiumManager.convertUrlToBinding("https://gitlab.com/group/sub/App.GIT/tags")
        assertNotNull(glGitSubpath)
        assertEquals("gitlab", glGitSubpath!!.type)
        assertEquals("group/sub/App", glGitSubpath.repo)

        // Invalid
        assertNull(ObtainiumManager.convertUrlToBinding("not_a_valid_url"))
    }

    @Test
    fun exportObtainiumGeneratesValidJson() {
        val bindings = mapOf(
            "org.schabi.newpipe" to RepoBinding("github", "TeamNewPipe/NewPipe"),
            "org.videolan.vlc" to RepoBinding("gitlab", "videolan/vlc-android", "gitlab.com")
        )
        val names = mapOf(
            "org.schabi.newpipe" to "NewPipe",
            "org.videolan.vlc" to "VLC"
        )

        val exportedJson = ObtainiumManager.exportObtainium(bindings, names)
        assertTrue(ObtainiumManager.isObtainiumJson(exportedJson))

        val parsed = ObtainiumManager.parseObtainiumApps(exportedJson)
        assertEquals(2, parsed.size)
        val newPipe = parsed.first { it.id == "org.schabi.newpipe" }
        assertEquals("https://github.com/TeamNewPipe/NewPipe", newPipe.url)
        assertEquals("NewPipe", newPipe.name)
        assertEquals("TeamNewPipe", newPipe.author)
    }

    @Test
    fun convertUrlToBindingSupportsCodebergAndSkipsFDroidRepos() {
        val cb = ObtainiumManager.convertUrlToBinding("https://codeberg.org/freeyourgadget/Gadgetbridge/releases")
        assertNotNull(cb)
        assertEquals("codeberg", cb!!.type)
        assertEquals("freeyourgadget/Gadgetbridge", cb.repo)
        assertEquals("codeberg.org", cb.resolvedHost)

        val forgejo = ObtainiumManager.convertUrlToBinding(
            url = "https://git.disroot.org/org/app",
            overrideSource = "Codeberg"
        )
        assertNotNull(forgejo)
        assertEquals("codeberg", forgejo!!.type)
        assertEquals("org/app", forgejo.repo)
        assertEquals("git.disroot.org", forgejo.resolvedHost)

        // F-Droid repo URLs should not become GitHub bindings
        assertNull(ObtainiumManager.convertUrlToBinding("https://f-droid.org/repo", "FDroidThirdPartyRepo"))
        assertNull(ObtainiumManager.convertUrlToBinding("fdroidrepo://apt.izzysoft.de/fdroid/repo?fingerprint=ABCD"))
    }

    @Test
    fun buildImportPreviewSeparatesMappingsFDroidReposAndUninstalledWatchedApps() {
        val validFp64 = "626c860f384a98b5626c860f384a98b5626c860f384a98b5626c860f384a98b5"
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://github.com/TeamNewPipe/NewPipe",
                  "name": "NewPipe"
                },
                {
                  "id": "nodomain.freeyourgadget.gadgetbridge",
                  "url": "https://codeberg.org/Freeyourgadget/Gadgetbridge",
                  "name": "Gadgetbridge",
                  "overrideSource": "Codeberg"
                },
                {
                  "id": "fdroid.repo.custom",
                  "url": "fdroidrepo://repo.example.org/android/fdroid/repo?fingerprint=${validFp64.uppercase()}",
                  "name": "Custom Repo",
                  "overrideSource": "FDroidThirdPartyRepo"
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = rawJson,
            installedPackageNames = setOf("org.schabi.newpipe")
        )

        assertEquals(3, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertEquals(1, preview.matchedInstalledBindings.size)
        assertTrue(preview.matchedInstalledBindings.containsKey("org.schabi.newpipe"))
        assertEquals(2, preview.uninstalledCandidateApps.size)
        val watchedByPkg = preview.uninstalledCandidateApps.associateBy { it.packageName }
        assertEquals(ObtainiumWatchedSourceType.GIT_FORGE, watchedByPkg["nodomain.freeyourgadget.gadgetbridge"]?.sourceType)
        assertTrue(watchedByPkg["nodomain.freeyourgadget.gadgetbridge"]?.binding?.isCodeberg == true)
        assertEquals(ObtainiumWatchedSourceType.CUSTOM_FDROID_REPO, watchedByPkg["fdroid.repo.custom"]?.sourceType)
        assertNull(watchedByPkg["fdroid.repo.custom"]?.binding)
        assertEquals("https://repo.example.org/android/fdroid/repo", watchedByPkg["fdroid.repo.custom"]?.customFDroidRepoKey)
        assertEquals(1, preview.detectedFDroidRepos.size)
        assertEquals("https://repo.example.org/android/fdroid/repo", preview.detectedFDroidRepos.first().baseUrl)
        assertEquals(validFp64, preview.detectedFDroidRepos.first().fingerprint)
    }

    @Test
    fun gitRepoNamedRepoIsNotMisclassifiedAsFDroidAndShortFingerprintsAreRejected() {
        val gitRepoNamedRepo = ObtainiumAppEntry(
            id = "org.example.gitrepo",
            url = "https://github.com/myorg/repo",
            name = "MyOrg Repo"
        )
        assertNull(ObtainiumManager.parseFDroidRepoFromEntry(gitRepoNamedRepo))

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = """[{"id":"org.example.gitrepo","url":"https://github.com/myorg/repo","name":"MyOrg Repo"}]""",
            installedPackageNames = setOf("org.example.gitrepo")
        )
        assertTrue(preview.detectedFDroidRepos.isEmpty())
        val binding = preview.matchedInstalledBindings["org.example.gitrepo"]
        assertNotNull(binding)
        assertTrue(binding!!.isGitHub)
        assertEquals("myorg/repo", binding.repo)

        val shortFpEntry = ObtainiumAppEntry(
            id = "fdroid.repo.shortfp",
            url = "fdroidrepo://repo.example.org/fdroid/repo?fingerprint=626C860F384A98B5",
            name = "Short FP",
            overrideSource = "FDroidThirdPartyRepo"
        )
        val parsedShort = ObtainiumManager.parseFDroidRepoFromEntry(shortFpEntry)
        assertNotNull(parsedShort)
        assertEquals("", parsedShort!!.fingerprint)
    }

    @Test
    fun exportObtainiumPreservesAssetFilterRegexInAdditionalSettings() {
        val bindings = mapOf(
            "org.example.filtered" to RepoBinding(
                type = "github",
                repo = "owner/app",
                assetFilterRegex = "arm64.*\\.apk$"
            ),
            "org.example.plain" to RepoBinding(
                type = "codeberg",
                repo = "owner/plain"
            )
        )
        val exported = ObtainiumManager.exportObtainium(bindings)
        val entries = ObtainiumManager.parseObtainiumApps(exported)
        val filtered = entries.first { it.id == "org.example.filtered" }
        assertNotNull(filtered.additionalSettings)

        val reimported = ObtainiumManager.buildImportPreview(
            rawJson = exported,
            installedPackageNames = setOf("org.example.filtered", "org.example.plain")
        )
        assertEquals("arm64.*\\.apk$", reimported.matchedInstalledBindings["org.example.filtered"]?.assetFilterRegex)
        assertNull(reimported.matchedInstalledBindings["org.example.plain"]?.assetFilterRegex)
    }

    @Test
    fun parseObtainiumAppsSkipsNullAndNonObjectsAndToleratesStringSchemaAndPreferredApkIndex() {
        val arrayWithNulls = """
            [
              null,
              "not-an-object",
              42,
              {
                "id": "org.example.app",
                "url": "https://github.com/o/r",
                "name": "Example"
              }
            ]
        """.trimIndent()
        assertTrue(ObtainiumManager.isObtainiumJson(arrayWithNulls))
        val parsedArray = ObtainiumManager.parseObtainiumApps(arrayWithNulls)
        assertEquals(1, parsedArray.size)
        assertEquals("org.example.app", parsedArray[0].id)
        assertEquals("https://github.com/o/r", parsedArray[0].url)

        val containerWithStringSchemaAndEmptyIndex = """
            {
              "schemaVersion": "2.0",
              "apps": [
                null,
                {
                  "id": "org.example.app",
                  "url": "https://github.com/o/r",
                  "preferredApkIndex": ""
                },
                {
                  "id": "org.example.two",
                  "url": "https://codeberg.org/o/r2",
                  "preferredApkIndex": "2"
                }
              ]
            }
        """.trimIndent()
        assertTrue(ObtainiumManager.isObtainiumJson(containerWithStringSchemaAndEmptyIndex))
        val parsedContainer = ObtainiumManager.parseObtainiumApps(containerWithStringSchemaAndEmptyIndex)
        assertEquals(2, parsedContainer.size)
        assertEquals("org.example.app", parsedContainer[0].id)
        assertNull(parsedContainer[0].preferredApkIndex)
        assertEquals("org.example.two", parsedContainer[1].id)
        assertEquals(2, parsedContainer[1].preferredApkIndex)
    }

    @Test
    fun isObtainiumJsonRejectsAppWatcherFormatsAndDelegatesToAppWatcherImporter() {
        val appWatcherArray = """
            [
              {
                "id": "org.example.watched",
                "name": "Watched App",
                "status": "1",
                "versionCode": 42
              }
            ]
        """.trimIndent()
        assertFalse(ObtainiumManager.isObtainiumJson(appWatcherArray))
        assertTrue(AppWatcherImporter.isAppWatcherJson(appWatcherArray))

        val appWatcherContainer = """
            {
              "apps": [
                {
                  "id": "org.example.watched",
                  "name": "Watched App",
                  "status": "1",
                  "versionCode": 42
                }
              ]
            }
        """.trimIndent()
        assertFalse(ObtainiumManager.isObtainiumJson(appWatcherContainer))
        assertTrue(AppWatcherImporter.isAppWatcherJson(appWatcherContainer))

        val appWatcherPackageNameArray = """
            [
              {
                "packageName": "org.example.watched",
                "title": "Watched App"
              }
            ]
        """.trimIndent()
        assertFalse(ObtainiumManager.isObtainiumJson(appWatcherPackageNameArray))
        assertTrue(AppWatcherImporter.isAppWatcherJson(appWatcherPackageNameArray))

        val idOnlyArray = """[{"id":"org.example.generic","name":"Generic"}]"""
        assertFalse(ObtainiumManager.isObtainiumJson(idOnlyArray))
    }

    @Test
    fun parseFDroidRepoFromEntryHandlesUppercaseFingerprintColonsAndFragments() {
        val rawHex = "626c860f384a98b5626c860f384a98b5626c860f384a98b5626c860f384a98b5"
        val colonUppercaseFp = rawHex.uppercase().chunked(2).joinToString(":")

        val entryWithUpperKeyColonsAndFragment = ObtainiumAppEntry(
            id = "fdroid.repo.custom",
            url = "https://repo.example.org/fdroid/repo?FINGERPRINT=$colonUppercaseFp#section",
            name = "Pinned Repo"
        )
        val parsed = ObtainiumManager.parseFDroidRepoFromEntry(entryWithUpperKeyColonsAndFragment)
        assertNotNull(parsed)
        assertEquals("https://repo.example.org/fdroid/repo", parsed!!.baseUrl)
        assertEquals(rawHex, parsed.fingerprint)

        val entryWithFragmentOnly = ObtainiumAppEntry(
            id = "fdroid.repo.fragonly",
            url = "https://repo.example.org/fdroid/repo#mirror",
            name = "Fragment Repo"
        )
        val parsedFragOnly = ObtainiumManager.parseFDroidRepoFromEntry(entryWithFragmentOnly)
        assertNotNull(parsedFragOnly)
        assertEquals("https://repo.example.org/fdroid/repo", parsedFragOnly!!.baseUrl)
        assertEquals("", parsedFragOnly.fingerprint)

        // Security invariants remain enforced even with fragments/uppercase params
        val lanRepoEntry = ObtainiumAppEntry(
            id = "fdroid.repo.lan",
            url = "https://192.168.1.10/fdroid/repo?FINGERPRINT=$colonUppercaseFp#frag",
            name = "LAN Repo"
        )
        assertNull(ObtainiumManager.parseFDroidRepoFromEntry(lanRepoEntry))
    }

    @Test
    fun parseFDroidRepoFromEntryExcludesOfficialFDroidAndIzzyOnDroidHosts() {
        val validFp = "a".repeat(64)
        val officialEntries = listOf(
            ObtainiumAppEntry(
                id = "org.fdroid.fdroid",
                url = "https://f-droid.org/repo",
                name = "F-Droid Official"
            ),
            ObtainiumAppEntry(
                id = "org.fdroid.fdroid",
                url = "https://f-droid.org/repo",
                name = "F-Droid Official Override Repo",
                overrideSource = "FDroidRepo"
            ),
            ObtainiumAppEntry(
                id = "org.fdroid.fdroid",
                url = "https://www.f-droid.org/repo",
                name = "F-Droid WWW ThirdParty",
                overrideSource = "FDroidThirdPartyRepo"
            ),
            ObtainiumAppEntry(
                id = "de.izzy.app",
                url = "https://apt.izzysoft.de/fdroid/repo",
                name = "IzzyOnDroid Official"
            ),
            ObtainiumAppEntry(
                id = "de.izzy.app",
                url = "https://apt.izzysoft.de/fdroid/repo",
                name = "IzzyOnDroid Override Repo",
                overrideSource = "FDroidRepo"
            ),
            ObtainiumAppEntry(
                id = "de.izzy.app",
                url = "fdroidrepo://apt.izzysoft.de/fdroid/repo?fingerprint=$validFp",
                name = "IzzyOnDroid Scheme",
                overrideSource = "FDroidThirdPartyRepo"
            ),
            ObtainiumAppEntry(
                id = "org.fdroid.scheme",
                url = "fdroidrepo://f-droid.org/repo?fingerprint=$validFp",
                name = "F-Droid Scheme",
                overrideSource = "FDroidRepo"
            )
        )

        for (entry in officialEntries) {
            assertNull("Expected null for official host URL: ${entry.url}", ObtainiumManager.parseFDroidRepoFromEntry(entry))
        }
    }

    @Test
    fun officialRepoUrlsRouteToSpecialStoresInPreviewAndImport() {
        val validFp = "a".repeat(64)
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.fdroid.installed",
                  "url": "https://f-droid.org/repo",
                  "name": "F-Droid Installed",
                  "overrideSource": "FDroidRepo",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "org.fdroid.uninstalled",
                  "url": "https://f-droid.org/repo",
                  "name": "F-Droid Watchlist",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": "{\"includePrereleases\":true}"
                },
                {
                  "id": "de.izzy.installed",
                  "url": "fdroidrepo://apt.izzysoft.de/fdroid/repo?fingerprint=$validFp",
                  "name": "Izzy Installed",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "de.izzy.uninstalled",
                  "url": "https://apt.izzysoft.de/fdroid/repo",
                  "name": "Izzy Watchlist",
                  "overrideSource": "FDroidRepo"
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = rawJson,
            installedPackageNames = setOf("org.fdroid.installed", "de.izzy.installed")
        )

        assertEquals(4, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertTrue(preview.detectedFDroidRepos.isEmpty())
        assertTrue(preview.enableOfficialFDroid)
        assertTrue(preview.enableIzzyOnDroid)
        assertEquals(listOf("org.fdroid.installed"), preview.matchedFDroidInstalledApps.map { it.packageName })
        assertEquals(listOf("de.izzy.installed"), preview.matchedIzzyInstalledApps.map { it.packageName })
        assertEquals(2, preview.uninstalledCandidateApps.size)
        val watchedByPkg = preview.uninstalledCandidateApps.associateBy { it.packageName }
        assertEquals(ObtainiumWatchedSourceType.FDROID_OFFICIAL, watchedByPkg["org.fdroid.uninstalled"]?.sourceType)
        assertEquals(ObtainiumWatchedSourceType.IZZYONDROID, watchedByPkg["de.izzy.uninstalled"]?.sourceType)
        assertEquals(
            setOf("org.fdroid.installed", "org.fdroid.uninstalled", "de.izzy.installed"),
            preview.preReleasePackages
        )

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
            setFDroidRepoEnabled(FDroidRepoConfig.ID_FDROID_OFFICIAL, false)
            setFDroidRepoEnabled(FDroidRepoConfig.ID_IZZYONDROID, false)
        }
        val result = ObtainiumManager.importObtainium(rawJson, prefs = prefs)

        assertEquals(4, result.totalEntries)
        assertEquals(4, result.itemResults.size)
        assertEquals(2, result.detectedFDroidCount)
        assertEquals(2, result.detectedIzzyCount)
        assertEquals(0, result.importedCustomFDroidReposCount)
        assertEquals(0, result.duplicateConflictsCount)
        assertTrue(prefs.useIzzyOnDroid.get())
        assertTrue(prefs.readFDroidReposSafe().first { it.id == FDroidRepoConfig.ID_FDROID_OFFICIAL }.enabled)
        assertTrue(prefs.readFDroidReposSafe().first { it.id == FDroidRepoConfig.ID_IZZYONDROID }.enabled)
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.fdroid.installed"))
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.fdroid.uninstalled"))
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("de.izzy.installed"))
        assertEquals(PreReleaseOverride.DEFAULT, prefs.getAppPreReleaseOverride("de.izzy.uninstalled"))
    }

    @Test
    fun trackOnlyCustomFDroidReposAreSkippedAndNotRegistered() {
        val validFp = "c".repeat(64)
        val rawJson = """
            [
              {
                "id": "org.example.trackedrepoapp",
                "url": "fdroidrepo://custom.example.org/fdroid/repo?fingerprint=$validFp",
                "name": "Tracked Custom Repo App",
                "overrideSource": "FDroidThirdPartyRepo",
                "additionalSettings": { "trackOnly": true, "includePrereleases": true }
              },
              {
                "id": "not valid pkg",
                "url": "https://custom2.example.org/fdroid/repo",
                "name": "Tracked Pure Repo",
                "overrideSource": "FDroidRepo",
                "additionalSettings": "{\"trackOnly\":true}"
              }
            ]
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(rawJson, setOf("org.example.trackedrepoapp"))
        assertEquals(2, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertTrue(preview.detectedFDroidRepos.isEmpty())
        assertTrue(preview.preReleasePackages.isEmpty())
        assertEquals(2, preview.skippedEntriesCount)
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.TRACK_ONLY])
        assertTrue(preview.skippedEntries.all { it.detail == ObtainiumSkipDetail.TRACK_ONLY })

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
        }
        val result = ObtainiumManager.importObtainium(rawJson, prefs = prefs)
        assertEquals(2, result.totalEntries)
        assertEquals(2, result.skippedCount)
        assertEquals(2, result.trackOnlyCount)
        assertEquals(0, result.importedCustomFDroidReposCount)
        assertEquals(2, result.outcomeCounts[ObtainiumItemOutcome.TRACK_ONLY])
        assertFalse(prefs.useIzzyOnDroid.get())
        assertEquals(PreReleaseOverride.DEFAULT, prefs.getAppPreReleaseOverride("org.example.trackedrepoapp"))
        assertTrue(
            prefs.readFDroidReposSafe().none {
                it.normalizedUrl.contains("custom.example.org") || it.normalizedUrl.contains("custom2.example.org")
            }
        )
    }

    @Test
    fun multipleAppsSharingCustomRepoMergeConflictFreeUpgradeFingerprintAndPreservePrereleases() {
        val fpA = "a".repeat(64)
        val fpB = "b".repeat(64)
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.example.repoapp1",
                  "url": "https://repo.example.org/fdroid/repo",
                  "name": "Shared Repo App 1",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "org.example.repoapp2",
                  "url": "fdroidrepo://repo.example.org/fdroid/repo?fingerprint=$fpA",
                  "name": "Shared Repo App 2",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": "{\"includePrereleases\":true}"
                },
                {
                  "id": "org.example.repoapp3",
                  "url": "https://repo.example.org/fdroid/repo?fingerprint=${fpA.uppercase()}",
                  "name": "Shared Repo App 3 Same FP",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "org.example.repoapp4",
                  "url": "https://repo.example.org/fdroid/repo",
                  "name": "Shared Repo App 4 Empty FP",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "not valid pkg",
                  "url": "https://repo.example.org/fdroid/repo",
                  "name": "Pure Repo Entry",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "org.example.conflictapp",
                  "url": "https://repo.example.org/fdroid/repo?fingerprint=$fpB",
                  "name": "Conflicting FP App",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": { "includePrereleases": true }
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(rawJson, emptySet())
        assertEquals(6, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertEquals(1, preview.detectedFDroidRepos.size)
        assertEquals("https://repo.example.org/fdroid/repo", preview.detectedFDroidRepos.first().baseUrl)
        // Upgraded from empty (app1) to fpA (app2), preserved across empty (app4) and conflict (app6)
        assertEquals(fpA, preview.detectedFDroidRepos.first().fingerprint)
        assertEquals(4, preview.outcomeCounts[ObtainiumItemOutcome.WATCHLIST_CANDIDATE])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO])
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.DUPLICATE_CONFLICT])
        assertEquals(4, preview.uninstalledCandidateApps.size)
        assertTrue(preview.uninstalledCandidateApps.all { it.sourceType == ObtainiumWatchedSourceType.CUSTOM_FDROID_REPO })
        assertEquals(1, preview.duplicateConflicts.size)
        assertEquals(1, preview.repoFingerprintConflicts.size)
        assertEquals(fpA, preview.repoFingerprintConflicts.first().primaryFingerprint)
        assertEquals(fpB, preview.repoFingerprintConflicts.first().conflictingFingerprint)
        // Valid package IDs with includePrereleases preserved; invalid pkg and conflicting entry excluded
        assertEquals(
            setOf("org.example.repoapp1", "org.example.repoapp2", "org.example.repoapp4"),
            preview.preReleasePackages
        )

        // Installed custom F-Droid apps stay CUSTOM_FDROID_REPO and do not become watchlist candidates
        val installedPreview = ObtainiumManager.buildImportPreview(
            rawJson,
            setOf("org.example.repoapp1", "org.example.repoapp2", "org.example.repoapp3", "org.example.repoapp4")
        )
        assertEquals(6, installedPreview.totalEntries)
        assertTrue(installedPreview.isReconciliationValid)
        assertEquals(5, installedPreview.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO])
        assertEquals(1, installedPreview.outcomeCounts[ObtainiumItemOutcome.DUPLICATE_CONFLICT])
        assertTrue(installedPreview.uninstalledCandidateApps.isEmpty())

        // Direct importObtainium check
        val directPrefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
        }
        val importResult = ObtainiumManager.importObtainium(rawJson, prefs = directPrefs)
        assertEquals(6, importResult.totalEntries)
        assertEquals(6, importResult.itemResults.size)
        assertEquals(1, importResult.importedCustomFDroidReposCount)
        assertEquals(5, importResult.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO])
        assertEquals(1, importResult.outcomeCounts[ObtainiumItemOutcome.DUPLICATE_CONFLICT])
        assertEquals(1, importResult.duplicateConflictsCount)
        assertEquals(1, importResult.repoFingerprintConflicts.size)
        val savedRepo = directPrefs.readFDroidReposSafe()
            .firstOrNull { it.normalizedUrl == "https://repo.example.org/fdroid/repo" }
        assertNotNull(savedRepo)
        assertEquals(fpA.uppercase(), savedRepo!!.normalizedFingerprint)
        assertEquals(PreReleaseOverride.ALLOW, directPrefs.getAppPreReleaseOverride("org.example.repoapp1"))
        assertEquals(PreReleaseOverride.ALLOW, directPrefs.getAppPreReleaseOverride("org.example.repoapp2"))
        assertEquals(PreReleaseOverride.DEFAULT, directPrefs.getAppPreReleaseOverride("org.example.repoapp3"))
        assertEquals(PreReleaseOverride.ALLOW, directPrefs.getAppPreReleaseOverride("org.example.repoapp4"))
        assertEquals(PreReleaseOverride.DEFAULT, directPrefs.getAppPreReleaseOverride("not valid pkg"))
        assertEquals(PreReleaseOverride.DEFAULT, directPrefs.getAppPreReleaseOverride("org.example.conflictapp"))

        // SettingsViewModel.applyObtainiumImport with importFDroidRepos = true on installed custom repo apps
        val vmPrefsEnabled = Prefs(InMemoryPrefsBackend())
        val vmEnabled = SettingsViewModel(prefs = vmPrefsEnabled)
        val (_, importedReposCount, _) = vmEnabled.applyObtainiumImport(
            preview = installedPreview,
            importInstalledMappings = true,
            importFDroidRepos = true,
            selectedWatchedPackages = emptySet()
        )
        assertEquals(1, importedReposCount)
        assertEquals(PreReleaseOverride.ALLOW, vmPrefsEnabled.getAppPreReleaseOverride("org.example.repoapp1"))
        assertEquals(PreReleaseOverride.ALLOW, vmPrefsEnabled.getAppPreReleaseOverride("org.example.repoapp2"))
        assertEquals(PreReleaseOverride.ALLOW, vmPrefsEnabled.getAppPreReleaseOverride("org.example.repoapp4"))
        assertEquals(PreReleaseOverride.DEFAULT, vmPrefsEnabled.getAppPreReleaseOverride("org.example.conflictapp"))

        // SettingsViewModel.applyObtainiumImport with importFDroidRepos = false must NOT apply custom repo prerelease overrides
        val vmPrefsDisabled = Prefs(InMemoryPrefsBackend())
        val vmDisabled = SettingsViewModel(prefs = vmPrefsDisabled)
        val (_, skippedReposCount, _) = vmDisabled.applyObtainiumImport(
            preview = installedPreview,
            importInstalledMappings = true,
            importFDroidRepos = false,
            selectedWatchedPackages = emptySet()
        )
        assertEquals(0, skippedReposCount)
        assertEquals(PreReleaseOverride.DEFAULT, vmPrefsDisabled.getAppPreReleaseOverride("org.example.repoapp1"))
        assertEquals(PreReleaseOverride.DEFAULT, vmPrefsDisabled.getAppPreReleaseOverride("org.example.repoapp2"))
        assertEquals(PreReleaseOverride.DEFAULT, vmPrefsDisabled.getAppPreReleaseOverride("org.example.repoapp4"))
    }

    @Test
    fun parseAdditionalSettingsHandlesDoubleEncodedJsonStringBooleansAndInvertApkFilter() {
        val innerJson = """{"includePrereleases":"true","trackOnly":" TRUE ","invertAPKFilter":"true","apkFilterRegEx":"arm64|x86"}"""
        val doubleEncoded = JsonPrimitive(Gson().toJson(innerJson))

        val parsedDouble = ObtainiumManager.parseAdditionalSettings(doubleEncoded)
        assertTrue(parsedDouble.includePrereleases)
        assertTrue(parsedDouble.trackOnly)
        assertEquals("^(?!.*(?:arm64|x86)).*$", parsedDouble.apkFilterRegex)

        val compiled = Regex(parsedDouble.apkFilterRegex!!)
        assertTrue(compiled.matches("app-universal-release.apk"))
        assertFalse(compiled.matches("app-arm64-v8a-release.apk"))
        assertFalse(compiled.matches("app-x86_64-release.apk"))

        // String "false" and non-boolean primitives resolve to false; non-inverted regex stays intact
        val nonInverted = ObtainiumManager.parseAdditionalSettings(
            JsonParser.parseString(
                """{"includePrereleases":"false","trackOnly":1,"invertAPKFilter":"false","apkFilterRegEx":"fdroid"}"""
            )
        )
        assertFalse(nonInverted.includePrereleases)
        assertFalse(nonInverted.trackOnly)
        assertEquals("fdroid", nonInverted.apkFilterRegex)

        // Invalid regex is rejected safely; null/empty/non-object inputs return defaults
        val invalidRegex = ObtainiumManager.parseAdditionalSettings(
            JsonParser.parseString("""{"invertAPKFilter":true,"apkFilterRegEx":"[unclosed"}""")
        )
        assertNull(invalidRegex.apkFilterRegex)
        assertEquals(ObtainiumManager.ParsedAdditionalSettings(), ObtainiumManager.parseAdditionalSettings(null))
        assertEquals(ObtainiumManager.ParsedAdditionalSettings(), ObtainiumManager.parseAdditionalSettings(JsonNull.INSTANCE))
        assertEquals(ObtainiumManager.ParsedAdditionalSettings(), ObtainiumManager.parseAdditionalSettings(JsonPrimitive("   ")))
        assertEquals(ObtainiumManager.ParsedAdditionalSettings(), ObtainiumManager.parseAdditionalSettings(JsonParser.parseString("[1,2,3]")))
    }

    @Test
    fun exportObtainiumRoundtripPreservesInvertedRegexAndMultiLevelGitLabSubgroups() {
        val invertedRegex = "^(?!.*(?:fdroid|debug)).*$"
        val bindings = mapOf(
            "org.example.inverted" to RepoBinding(
                type = "github",
                repo = "ExampleOrg/InvertedApp",
                assetFilterRegex = invertedRegex
            ),
            "org.example.subgroup" to RepoBinding(
                type = "gitlab",
                repo = "org/sub/team/my-app",
                host = "gitlab.com",
                assetFilterRegex = invertedRegex
            ),
            "org.kde.krita" to RepoBinding(
                type = "gitlab",
                repo = "kde/graphics/mobile/krita",
                host = "invent.kde.org"
            )
        )
        val names = mapOf(
            "org.example.inverted" to "Inverted App",
            "org.example.subgroup" to "Subgroup App"
        )

        val exportedJson = ObtainiumManager.exportObtainium(bindings, names)
        assertTrue(ObtainiumManager.isObtainiumJson(exportedJson))

        val exportedEntries = ObtainiumManager.parseObtainiumApps(exportedJson).associateBy { it.id }
        assertEquals("https://gitlab.com/org/sub/team/my-app", exportedEntries["org.example.subgroup"]?.url)
        assertEquals("GitLab", exportedEntries["org.example.subgroup"]?.overrideSource)
        assertEquals("org", exportedEntries["org.example.subgroup"]?.author)
        assertEquals("https://invent.kde.org/kde/graphics/mobile/krita", exportedEntries["org.kde.krita"]?.url)
        assertEquals("krita", exportedEntries["org.kde.krita"]?.name)

        // Roundtrip via buildImportPreview
        val preview = ObtainiumManager.buildImportPreview(
            rawJson = exportedJson,
            installedPackageNames = bindings.keys
        )
        assertEquals(3, preview.matchedInstalledBindings.size)
        val roundtripInverted = preview.matchedInstalledBindings["org.example.inverted"]
        assertNotNull(roundtripInverted)
        assertEquals("github", roundtripInverted!!.type)
        assertEquals("ExampleOrg/InvertedApp", roundtripInverted.repo)
        assertEquals(invertedRegex, roundtripInverted.assetFilterRegex)

        val roundtripSubgroup = preview.matchedInstalledBindings["org.example.subgroup"]
        assertNotNull(roundtripSubgroup)
        assertEquals("gitlab", roundtripSubgroup!!.type)
        assertEquals("org/sub/team/my-app", roundtripSubgroup.repo)
        assertEquals("gitlab.com", roundtripSubgroup.resolvedHost)
        assertEquals(invertedRegex, roundtripSubgroup.assetFilterRegex)

        val roundtripSelfHosted = preview.matchedInstalledBindings["org.kde.krita"]
        assertNotNull(roundtripSelfHosted)
        assertEquals("gitlab", roundtripSelfHosted!!.type)
        assertEquals("kde/graphics/mobile/krita", roundtripSelfHosted.repo)
        assertEquals("invent.kde.org", roundtripSelfHosted.resolvedHost)

        // Roundtrip via importObtainium into RepoMappingManager
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val importResult = ObtainiumManager.importObtainium(exportedJson, repoMappingManager = manager, prefs = prefs)
        assertEquals(3, importResult.importedBindingsCount)
        assertEquals("org/sub/team/my-app", manager.getCustomBinding("org.example.subgroup")?.repo)
        assertEquals(invertedRegex, manager.getCustomBinding("org.example.subgroup")?.assetFilterRegex)
        assertEquals("kde/graphics/mobile/krita", manager.getCustomBinding("org.kde.krita")?.repo)
        assertEquals("invent.kde.org", manager.getCustomBinding("org.kde.krita")?.resolvedHost)
    }

    @Test
    fun customFDroidRepoPackageConflictsWithGitForgeOfficialFDroidAndDuplicatesInPreviewAndDirectImport() {
        val fpA = "a".repeat(64)
        val fpB = "b".repeat(64)
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.example.customfirst",
                  "url": "fdroidrepo://repo1.example.org/fdroid/repo?fingerprint=$fpA",
                  "name": "Custom First",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "org.example.customfirst",
                  "url": "https://github.com/example/customfirst",
                  "name": "Custom First GitHub Dup"
                },
                {
                  "id": "org.example.fdroidfirst",
                  "url": "https://f-droid.org/packages/org.example.fdroidfirst/",
                  "name": "FDroid First"
                },
                {
                  "id": "org.example.fdroidfirst",
                  "url": "https://repo1.example.org/fdroid/repo",
                  "name": "FDroid First Custom Dup",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "org.example.customfirst",
                  "url": "https://repo1.example.org/fdroid/repo",
                  "name": "Custom First Same Repo Dup",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "org.example.customfirst",
                  "url": "fdroidrepo://repo2.example.org/fdroid/repo?fingerprint=$fpB",
                  "name": "Custom First Other Repo Dup",
                  "overrideSource": "FDroidThirdPartyRepo"
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(rawJson, emptySet())
        assertEquals(6, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.WATCHLIST_CANDIDATE])
        assertEquals(4, preview.outcomeCounts[ObtainiumItemOutcome.DUPLICATE_CONFLICT])
        assertEquals(4, preview.duplicateConflicts.size)

        val gitConflict = preview.duplicateConflicts[0]
        assertEquals("org.example.customfirst", gitConflict.packageName)
        assertEquals("F-Droid Repo", gitConflict.primarySourceLabel)
        assertEquals("github", gitConflict.conflictingSourceLabel)
        assertTrue(gitConflict.isMultiSourceConflict)

        val fdroidConflict = preview.duplicateConflicts[1]
        assertEquals("org.example.fdroidfirst", fdroidConflict.packageName)
        assertEquals("F-Droid", fdroidConflict.primarySourceLabel)
        assertEquals("F-Droid Repo", fdroidConflict.conflictingSourceLabel)
        assertTrue(fdroidConflict.isMultiSourceConflict)

        val sameRepoDup = preview.duplicateConflicts[2]
        assertEquals("org.example.customfirst", sameRepoDup.packageName)
        assertFalse(sameRepoDup.isMultiSourceConflict)

        val otherRepoDup = preview.duplicateConflicts[3]
        assertEquals("org.example.customfirst", otherRepoDup.packageName)
        assertTrue(otherRepoDup.isMultiSourceConflict)

        // Direct importObtainium reports the exact same 4 conflicts
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = Gson())
        val result = ObtainiumManager.importObtainium(rawJson, repoMappingManager = manager, prefs = prefs)
        assertEquals(6, result.totalEntries)
        assertEquals(6, result.itemResults.size)
        assertEquals(6, result.outcomeCounts.values.sum())
        assertEquals(4, result.duplicateConflictsCount)
        assertEquals(4, result.duplicateConflicts.size)
        assertNull(manager.getCustomBinding("org.example.customfirst"))
        assertTrue(result.duplicateConflicts[0].isMultiSourceConflict)
        assertTrue(result.duplicateConflicts[1].isMultiSourceConflict)
        assertFalse(result.duplicateConflicts[2].isMultiSourceConflict)
        assertTrue(result.duplicateConflicts[3].isMultiSourceConflict)
    }

    @Test
    fun applyObtainiumImportImportsCustomFDroidWatchlistRepoWhenImportFDroidReposIsFalseAndKeepsInstalledSeparate() {
        val fpA = "a".repeat(64)
        val fpB = "b".repeat(64)
        val rawJson = """
            {
              "apps": [
                {
                  "id": "org.example.installedcustom",
                  "url": "fdroidrepo://repo-a.example.org/fdroid/repo?fingerprint=$fpA",
                  "name": "Installed Custom App",
                  "overrideSource": "FDroidThirdPartyRepo"
                },
                {
                  "id": "org.example.watchedcustom",
                  "url": "https://repo-a.example.org/fdroid/repo",
                  "name": "Watched Custom App",
                  "overrideSource": "FDroidThirdPartyRepo",
                  "additionalSettings": { "includePrereleases": true }
                },
                {
                  "id": "org.example.unselectedcustom",
                  "url": "fdroidrepo://repo-b.example.org/fdroid/repo?fingerprint=$fpB",
                  "name": "Unselected Custom App",
                  "overrideSource": "FDroidThirdPartyRepo"
                }
              ]
            }
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = rawJson,
            installedPackageNames = setOf("org.example.installedcustom")
        )
        assertEquals(3, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertEquals(1, preview.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO])
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.WATCHLIST_CANDIDATE])
        assertEquals(2, preview.detectedFDroidRepos.size)

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
        }
        val vm = SettingsViewModel(prefs = prefs)

        // importFDroidRepos = false, but selecting org.example.watchedcustom must still import repo-a (and NOT repo-b)
        // Passing org.example.installedcustom in selectedWatchedPackages must NOT turn it into a watched app
        val (mappings, repos, watched) = vm.applyObtainiumImport(
            preview = preview,
            importInstalledMappings = false,
            importFDroidRepos = false,
            selectedWatchedPackages = setOf("org.example.watchedcustom", "org.example.installedcustom")
        )

        assertEquals(0, mappings)
        assertEquals(1, repos)
        assertEquals(1, watched)
        assertEquals(listOf("org.example.watchedcustom"), prefs.readWatchedAppsSafe().map { it.packageName })
        assertNull(prefs.readCustomRepoBindingsSafe()["org.example.watchedcustom"])
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.example.watchedcustom"))
        assertTrue(prefs.useIzzyOnDroid.get())
        val savedUrls = prefs.readFDroidReposSafe().map { it.normalizedUrl }
        assertTrue("https://repo-a.example.org/fdroid/repo" in savedUrls)
        assertFalse("https://repo-b.example.org/fdroid/repo" in savedUrls)
    }

    @Test
    fun customFDroidRepoWithoutValidPackageIdImportsRepoWithoutWatchlistOrSeenPackageConflict() {
        val fpA = "a".repeat(64)
        val rawJson = """
            [
              {
                "id": "not valid pkg",
                "url": "fdroidrepo://pure.example.org/fdroid/repo?fingerprint=$fpA",
                "name": "Pure Repo 1",
                "overrideSource": "FDroidThirdPartyRepo"
              },
              {
                "id": "not valid pkg",
                "url": "https://pure.example.org/fdroid/repo",
                "name": "Pure Repo 2",
                "overrideSource": "FDroidThirdPartyRepo"
              }
            ]
        """.trimIndent()

        val preview = ObtainiumManager.buildImportPreview(rawJson, emptySet())
        assertEquals(2, preview.totalEntries)
        assertTrue(preview.isReconciliationValid)
        assertEquals(1, preview.detectedFDroidRepos.size)
        assertTrue(preview.uninstalledCandidateApps.isEmpty())
        assertTrue(preview.duplicateConflicts.isEmpty())
        assertEquals(2, preview.outcomeCounts[ObtainiumItemOutcome.CUSTOM_FDROID_REPO])
    }
}
