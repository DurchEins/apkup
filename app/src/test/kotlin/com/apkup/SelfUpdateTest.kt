package com.apkup

import com.apkup.data.selfupdate.GitHubRelease
import com.apkup.repository.SelfUpdateRepository
import com.apkup.ui.component.extractCleanReleaseNotes
import com.apkup.ui.component.isSideNoteChangelogEntry
import com.google.gson.Gson
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfUpdateTest {

    private val repo = SelfUpdateRepository(
        okHttpClient = OkHttpClient(),
        gson = Gson()
    )

    @Test
    fun semVerVersionParsingExtractsComponentsCorrectly() {
        val v1 = repo.parseVersion("1.30-Beta")
        assertEquals(1, v1.major)
        assertEquals(30, v1.minor)
        assertEquals(0, v1.patch)
        assertEquals("Beta", v1.preRelease)

        val v2 = repo.parseVersion("v2.1.4-rc2")
        assertEquals(2, v2.major)
        assertEquals(1, v2.minor)
        assertEquals(4, v2.patch)
        assertEquals("rc2", v2.preRelease)

        val v3 = repo.parseVersion("1.0")
        assertEquals(1, v3.major)
        assertEquals(0, v3.minor)
        assertEquals(0, v3.patch)
        assertNull(v3.preRelease)
    }

    @Test
    fun semVerDetectsNewerMajorMinorAndPatchReleases() {
        assertTrue(repo.isNewerVersion("1.27-Beta", "v1.30-Beta"))
        assertTrue(repo.isNewerVersion("1.27", "1.30"))
        assertTrue(repo.isNewerVersion("1.27.1", "1.27.2"))
        assertTrue(repo.isNewerVersion("1.30", "2.0.0"))

        assertFalse(repo.isNewerVersion("1.30", "1.27"))
        assertFalse(repo.isNewerVersion("1.30", "1.30"))
        assertFalse(repo.isNewerVersion("1.30-Beta", "1.30-Beta"))
    }

    @Test
    fun semVerHandlesBetaToStableAndSubsequentBetas() {
        // Stable release is newer than beta of same version number
        assertTrue(repo.isNewerVersion("1.30-Beta", "v1.30"))
        assertTrue(repo.isNewerVersion("1.30-Beta", "1.30"))

        // Beta is older than final stable release
        assertFalse(repo.isNewerVersion("1.30", "v1.30-Beta"))

        // Incremental betas (Beta2 > Beta1)
        assertTrue(repo.isNewerVersion("1.30-Beta", "v1.30-Beta2"))
        assertTrue(repo.isNewerVersion("1.30-Beta1", "v1.30-Beta2"))
        assertFalse(repo.isNewerVersion("1.30-Beta2", "v1.30-Beta1"))

        // Next beta version
        assertTrue(repo.isNewerVersion("1.30-Beta", "v1.31-Beta"))
    }

    @Test
    fun gitHubReleaseJsonCorrectlyParsesAndIdentifiesApkAsset() {
        val sampleReleaseJson = """
            {
              "tag_name": "v1.30-Beta",
              "name": "ApkUp v1.30 Beta",
              "body": "## What's new in v1.30\n- IzzyOnDroid update source\n- ApkUp Self-Updater",
              "draft": false,
              "prerelease": true,
              "assets": [
                {
                  "name": "source_code.tar.gz",
                  "size": 500000,
                  "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v1.30-Beta/source_code.tar.gz"
                },
                {
                  "name": "ApkUp-v1.30-Beta.apk",
                  "size": 14500000,
                  "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v1.30-Beta/ApkUp-v1.30-Beta.apk"
                }
              ]
            }
        """.trimIndent()

        val release = Gson().fromJson(sampleReleaseJson, GitHubRelease::class.java)
        assertEquals("v1.30-Beta", release.tag_name)
        assertEquals(2, release.assets.size)

        val apkAsset = release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
        assertNotNull(apkAsset)
        assertEquals("ApkUp-v1.30-Beta.apk", apkAsset!!.name)
        assertEquals(14500000L, apkAsset.size)
        assertEquals(
            "https://github.com/DurchEins/apkup/releases/download/v1.30-Beta/ApkUp-v1.30-Beta.apk",
            apkAsset.browser_download_url
        )
    }

    @Test
    fun semVerBuildMetadataAndBuildSuffixFilenamesWorkCleanly() {
        assertFalse(repo.isNewerVersion("1.47.0+238.74a9f8d", "v1.47.0"))
        assertTrue(repo.isNewerVersion("1.47.0-beta.1+232.abc1234", "1.47.0+238.74a9f8d"))
        assertTrue(repo.isNewerVersion("1.47.0+238.74a9f8d", "1.47.1+239.def5678"))
        assertTrue(repo.isNewerVersion("1.47.0+238.74a9f8d", "2.0.0+240.1112223"))

        val semVerBetaJson = """
            {
              "tag_name": "v1.47.0-beta.1",
              "name": "v1.47.0-beta.1 (238)",
              "body": "SemVer beta",
              "draft": false,
              "prerelease": true,
              "assets": [
                {
                  "name": "ApkUp-v1.47.0-beta.1-build238.apk.sha256",
                  "size": 120,
                  "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v1.47.0-beta.1/ApkUp-v1.47.0-beta.1-build238.apk.sha256"
                },
                {
                  "name": "ApkUp-v1.47.0-beta.1-build238.apk",
                  "size": 14500000,
                  "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v1.47.0-beta.1/ApkUp-v1.47.0-beta.1-build238.apk"
                }
              ]
            }
        """.trimIndent()

        val release = Gson().fromJson(semVerBetaJson, GitHubRelease::class.java)
        val apkAsset = release.assets.firstOrNull { repo.isEligibleApkAsset(it) }
        assertNotNull(apkAsset)
        assertEquals("ApkUp-v1.47.0-beta.1-build238.apk", apkAsset!!.name)
        assertEquals("beta.1", repo.parseVersion(apkAsset.name).preRelease)
    }

    @Test
    fun isEligibleApkAssetAndSelectBestApkAssetUseUnifiedFilterRules() {
        val baseUrl = "https://github.com/DurchEins/apkup/releases/download/v1.55.0"
        fun asset(name: String, url: String = "$baseUrl/${name.replace(" ", "%20")}") = com.apkup.data.selfupdate.GitHubAsset(
            name = name,
            size = 10_000_000L,
            browser_download_url = url
        )

        val excludedAssets = listOf(
            asset("ApkUp-v1.55.0_debug.apk"),
            asset("ApkUp-v1.55.0-debug-arm64.apk"),
            asset("ApkUp-v1.55.0_unsigned.apk"),
            asset("ApkUp-v1.55.0-unaligned-arm64.apk"),
            asset("ApkUp-v1.55.0 (unaligned).apk"),
            asset("ApkUp-v1.55.0.apk", url = "https://evil.example.com/ApkUp-v1.55.0.apk")
        )
        for (excluded in excludedAssets) {
            assertFalse("Expected '${excluded.name}' (${excluded.browser_download_url}) to be ineligible", repo.isEligibleApkAsset(excluded))
        }

        val regular = asset("ApkUp-v1.47.0-beta.1-build238.apk")
        assertTrue(repo.isEligibleApkAsset(regular))

        val selected = repo.selectBestApkAsset(
            assets = excludedAssets + listOf(
                asset("ApkUp-v1.55.0-x86+x86_64.apk"),
                asset("ApkUp-v1.55.0-universal.apk"),
                asset("ApkUp-v1.55.0 (arm64-v8a).apk")
            ),
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertEquals("ApkUp-v1.55.0 (arm64-v8a).apk", selected?.safeName)
    }

    @Test
    fun extractCleanReleaseNotesStripsSubTagsPreservesLinksAndDropsFooterDetails() {
        val sampleBody = """
            <div align="center">

            ## What's new in v1.51.0 (Build 269)
            ![](https://img.shields.io/badge/Release-Feature_Update-A855F7?style=flat)

            </div>

            ### ✨ New

            - **Community Discussions:** Join us on [r/ApkUp](https://www.reddit.com/r/ApkUp/) for tips and feedback.
            - <sub>**Quick Side Note:** Split APKs used to play hide-and-seek with Android.</sub>

            <details>
            <summary><b>🤝 Community & Resolved Issues</b></summary>
            - Resolved: [#72](https://github.com/DurchEins/apkup/issues/72)
            </details>

            ---

            ### 💬 Feedback, Bugs & Ideas
            Open an issue!

            <details>
            <summary><b>📦 Installation & In-App Update Instructions</b></summary>
            - **SHA-256 Checksum:** abc
            </details>
        """.trimIndent()

        val entries = extractCleanReleaseNotes(sampleBody)
        assertEquals(2, entries.size)
        assertEquals("Community Discussions", entries[0].title)
        assertTrue(entries[0].description.contains("[r/ApkUp](https://www.reddit.com/r/ApkUp/)"))
        assertEquals("Quick Side Note", entries[1].title)
        assertEquals("Split APKs used to play hide-and-seek with Android.", entries[1].description)
        assertFalse(entries.any { it.description.contains("<sub>", ignoreCase = true) || it.title.contains("<sub>", ignoreCase = true) })
        assertFalse(entries.any { it.title.contains("SHA-256") || it.description.contains("#72") })
    }

    @Test
    fun sideNoteMatcherIdentifiesLocalizedTitlesOnly() {
        assertTrue(isSideNoteChangelogEntry("Kleine Randnotiz"))
        assertTrue(isSideNoteChangelogEntry("  quick side note  "))
        assertFalse(isSideNoteChangelogEntry("General Improvements"))
    }

    @Test
    fun extractCleanReleaseNotesHandlesStandaloneSubLineAndCleanInlineMarkdownStripsSubTags() {
        val sampleBody = """
            ### ✨ New

            <sub>**Kleine Randnotiz:** Ohne Aufzählungszeichen und mit Tags.</sub>
        """.trimIndent()

        val entries = extractCleanReleaseNotes(sampleBody)
        assertEquals(1, entries.size)
        assertEquals("Kleine Randnotiz", entries[0].title)
        assertEquals("Ohne Aufzählungszeichen und mit Tags.", entries[0].description)
        assertEquals("Sauberer Text", com.apkup.ui.component.cleanInlineMarkdown("<sub>Sauberer <em>Text</em></sub>"))
    }
}
