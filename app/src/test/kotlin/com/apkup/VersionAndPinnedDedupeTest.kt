package com.apkup

import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.combineSourceResults
import com.apkup.data.ui.isVerifiableVersionUpgrade
import com.apkup.data.ui.uniqueUpdatesByPackage
import com.apkup.repository.computeUpdateSourcePriority
import com.apkup.repository.enrichWithSourceAlternatives
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionAndPinnedDedupeTest {

    @Test
    fun `parseSemVer and isNewer preserve major version on prefixed release tags`() {
        val v1 = ReleaseAssetFilter.parseSemVer("release-v2.1.0")
        assertEquals(listOf(2L, 1L, 0L), v1.segments)
        assertEquals(null, v1.preRelease)

        val v2 = ReleaseAssetFilter.parseSemVer("app_1.4.2-beta.1")
        assertEquals(listOf(1L, 4L, 2L), v2.segments)
        assertEquals("beta.1", v2.preRelease)

        val v3 = ReleaseAssetFilter.parseSemVer("android-3.0.0")
        assertEquals(listOf(3L, 0L, 0L), v3.segments)
        assertEquals(null, v3.preRelease)

        val v4 = ReleaseAssetFilter.parseSemVer("Signal-Android-v7.21.2")
        assertEquals(listOf(7L, 21L, 2L), v4.segments)
        assertEquals(null, v4.preRelease)

        val v5 = ReleaseAssetFilter.parseSemVer("app2_1.4.2-rc.1+238.74a9f8d")
        assertEquals(listOf(1L, 4L, 2L), v5.segments)
        assertEquals("rc.1", v5.preRelease)

        assertTrue(ReleaseAssetFilter.isNewer("release-v2.0.9", "release-v2.1.0"))
        assertFalse(ReleaseAssetFilter.isNewer("release-v2.1.0", "2.0.9"))
        assertTrue(ReleaseAssetFilter.isNewer("app_1.4.2-beta.1", "1.4.2"))
        assertFalse(ReleaseAssetFilter.isNewer("android-3.0.0", "2.9.9"))
    }

    @Test
    fun `prerelease qualifiers follow deterministic maturity rank dev snapshot nightly canary alpha beta rc stable`() {
        val orderedTags = listOf(
            "1.0.0-dev.1",
            "1.0.0-nightly.99",
            "1.0.0-alpha.1",
            "1.0.0-alpha.10",
            "1.0.0-beta.1",
            "1.0.0-beta.2",
            "1.0.0-beta.10",
            "1.0.0-rc.1",
            "1.0.0-rc.2",
            "1.0.0"
        )
        for (i in orderedTags.indices) {
            for (j in i + 1 until orderedTags.size) {
                assertTrue(
                    "Expected ${orderedTags[j]} > ${orderedTags[i]}",
                    ReleaseAssetFilter.isNewer(orderedTags[i], orderedTags[j])
                )
                assertFalse(
                    "Expected ${orderedTags[i]} NOT > ${orderedTags[j]}",
                    ReleaseAssetFilter.isNewer(orderedTags[j], orderedTags[i])
                )
            }
        }

        // Snapshot and canary also rank strictly below alpha, beta, and rc
        assertTrue(ReleaseAssetFilter.isNewer("1.0.0-snapshot.5", "1.0.0-alpha.1"))
        assertTrue(ReleaseAssetFilter.isNewer("1.0.0-canary.9", "1.0.0-beta.1"))
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0-beta.1", "1.0.0-canary.9"))
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0-beta.1", "1.0.0-nightly.99"))
    }

    @Test
    fun `isVerifiableVersionUpgrade rejects semantic and prerelease-over-stable downgrades despite higher versionCode`() {
        // Semantic downgrade with higher synthetic/mismatched versionCode must be rejected
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0",
                availableVersion = "2.0.5",
                installedVersionCode = 210L,
                availableVersionCode = 999L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "release-v2.1.0",
                availableVersion = "2.0.9",
                installedVersionCode = 210L,
                availableVersionCode = 211L
            )
        )

        // Prerelease-over-stable downgrade with higher versionCode must be rejected
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0",
                availableVersion = "2.1.0-beta.1",
                installedVersionCode = 210L,
                availableVersionCode = 215L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0",
                availableVersion = "2.1.0-nightly.5",
                installedVersionCode = 210L,
                availableVersionCode = 999L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0-rc.1",
                availableVersion = "2.1.0-beta.9",
                installedVersionCode = 210L,
                availableVersionCode = 215L
            )
        )

        // Valid upgrades remain allowed
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0-beta.1",
                availableVersion = "2.1.0",
                installedVersionCode = 210L,
                availableVersionCode = 211L
            )
        )
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0",
                availableVersion = "2.2.0",
                installedVersionCode = 210L,
                availableVersionCode = 220L
            )
        )
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "2.1.0",
                availableVersion = "2.1.0+hotfix.1",
                installedVersionCode = 210L,
                availableVersionCode = 211L
            )
        )
    }

    @Test
    fun `parseSemVer and isVerifiableVersionUpgrade treat Google build suffixes as build metadata while preserving pre-release detection`() {
        val playStore = ReleaseAssetFilter.parseSemVer("54.9.11-34 [0] [PR] 1037598933")
        assertEquals(listOf(54L, 9L, 11L), playStore.segments)
        assertEquals(null, playStore.preRelease)
        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("54.9.11-34 [0] [PR] 1037598933"))

        val playServices = ReleaseAssetFilter.parseSemVer("26.48.32 (260400-1038320082)")
        assertEquals(listOf(26L, 48L, 32L), playServices.segments)
        assertEquals(null, playServices.preRelease)
        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("26.48.32 (260400-1038320082)"))

        // Explicit pre-release tokens inside parentheses or after hyphens must remain pre-release
        val gmsBeta = ReleaseAssetFilter.parseSemVer("26.48.32 (260400-beta)")
        assertEquals(listOf(26L, 48L, 32L), gmsBeta.segments)
        assertEquals("(260400-beta)", gmsBeta.preRelease)
        assertTrue(ReleaseAssetFilter.isPreReleaseVersion("26.48.32 (260400-beta)"))

        val vendingBeta = ReleaseAssetFilter.parseSemVer("54.9.11-beta1")
        assertEquals(listOf(54L, 9L, 11L), vendingBeta.segments)
        assertEquals("beta1", vendingBeta.preRelease)
        assertTrue(ReleaseAssetFilter.isPreReleaseVersion("54.9.11-beta1"))

        // Same core SemVer with higher versionCode and different build suffix must be accepted
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "54.9.11-34 [0] [PR] 1037598933",
                availableVersion = "54.9.11-31 [0] [PR] 1038000000",
                installedVersionCode = 85491130L,
                availableVersionCode = 85491140L
            )
        )
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "54.9.11",
                availableVersion = "54.9.11-34 [0] [PR] 1037598933",
                installedVersionCode = 85491100L,
                availableVersionCode = 85491130L
            )
        )
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "26.48.32 (260400-1038320082)",
                availableVersion = "26.48.32 (190400-1039000000)",
                installedVersionCode = 26483238L,
                availableVersionCode = 26483240L
            )
        )
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "26.48.32",
                availableVersion = "26.48.32 (260400-1038320082)",
                installedVersionCode = 26483200L,
                availableVersionCode = 26483238L
            )
        )

        // Higher core SemVer with Google build suffix must be accepted
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "54.9.11-34 [0] [PR] 1037598933",
                availableVersion = "55.0.14-34 [0] [PR] 1040000000",
                installedVersionCode = 85491130L,
                availableVersionCode = 85501430L
            )
        )
        assertTrue(
            isVerifiableVersionUpgrade(
                installedVersion = "26.48.32 (260400-1038320082)",
                availableVersion = "26.49.32 (260400-1041000000)",
                installedVersionCode = 26483238L,
                availableVersionCode = 26493238L
            )
        )

        // Semantic downgrades and pre-release-over-stable downgrades remain blocked
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "55.0.14-34 [0] [PR] 1040000000",
                availableVersion = "54.9.11-34 [0] [PR] 1037598933",
                installedVersionCode = 85501430L,
                availableVersionCode = 89999999L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "26.49.32 (260400-1041000000)",
                availableVersion = "26.48.32 (260400-1038320082)",
                installedVersionCode = 26493238L,
                availableVersionCode = 29999999L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "26.48.32 (260400-1038320082)",
                availableVersion = "26.48.32 (260400-beta)",
                installedVersionCode = 26483238L,
                availableVersionCode = 26483299L
            )
        )
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "54.9.11-34 [0] [PR] 1037598933",
                availableVersion = "54.9.11-beta1",
                installedVersionCode = 85491130L,
                availableVersionCode = 85491199L
            )
        )
    }

    @Test
    fun `pinned source wins deduplication over unpinned source with higher synthetic or real versionCode while keeping alternatives`() {
        val pkg = "org.example.pinned"
        val githubSynthetic = AppUpdate(
            name = "PinnedApp",
            packageName = pkg,
            version = "2.1.0",
            oldVersion = "2.0.0",
            versionCode = 201L, // synthetic oldVersionCode + 1
            oldVersionCode = 200L,
            source = GitHubSource,
            installOrigin = InstallOrigin.PLAY_STORE
        )
        val playReal = AppUpdate(
            name = "PinnedApp",
            packageName = pkg,
            version = "2.1.0",
            oldVersion = "2.0.0",
            versionCode = 21000L, // real Android versionCode >> synthetic 201L
            oldVersionCode = 200L,
            source = PlaySource,
            installOrigin = InstallOrigin.PLAY_STORE
        )
        val mirrorHigher = AppUpdate(
            name = "PinnedApp",
            packageName = pkg,
            version = "2.1.0",
            oldVersion = "2.0.0",
            versionCode = 21050L,
            oldVersionCode = 200L,
            source = ApkMirrorSource,
            installOrigin = InstallOrigin.PLAY_STORE
        )

        val pinnedSources = mapOf(pkg to SourcePriorityKeys.GITHUB)
        val prioritySelector: (AppUpdate) -> Int = {
            computeUpdateSourcePriority(it, pinnedSources = pinnedSources)
        }

        val combined = combineSourceResults(
            results = listOf(
                SourceUpdateResult(listOf(playReal), successfulRequests = 1, failedRequests = 0),
                SourceUpdateResult(listOf(githubSynthetic), successfulRequests = 1, failedRequests = 0),
                SourceUpdateResult(listOf(mirrorHigher), successfulRequests = 1, failedRequests = 0)
            ),
            packageName = AppUpdate::packageName,
            versionCode = AppUpdate::versionCode,
            sourcePriority = prioritySelector
        )

        val enriched = enrichWithSourceAlternatives(
            primaryUpdates = combined.updates,
            allCandidates = listOf(playReal, githubSynthetic, mirrorHigher),
            sourcePriority = prioritySelector
        )

        assertEquals(1, enriched.size)
        val winner = enriched.single()
        assertEquals(GitHubSource, winner.source)
        assertEquals(listOf(GitHubSource, PlaySource, ApkMirrorSource), winner.alternativeUpdates.map { it.source })

        // Explicit isPinned predicate also protects lower-versionCode pinned source
        val fdroidPinned = githubSynthetic.copy(source = FDroidSource, versionCode = 500L)
        val deduped = uniqueUpdatesByPackage(
            updates = listOf(playReal, fdroidPinned),
            packageName = AppUpdate::packageName,
            versionCode = AppUpdate::versionCode,
            sourcePriority = { 0 },
            isPinned = { it.source == FDroidSource }
        )
        assertEquals(listOf(fdroidPinned), deduped)
    }
}
