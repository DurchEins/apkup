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
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.data.ui.isVerifiableVersionUpgrade
import com.apkup.data.ui.uniqueUpdatesByPackage
import com.apkup.repository.PreReleasePolicy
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
    fun `attached prerelease tokens and anchored single-segment semver cores are classified and compared consistently`() {
        // Attached pre-release tokens directly following digits
        val attachedBeta = ReleaseAssetFilter.parseSemVer("1.0.0beta1")
        assertEquals(listOf(1L, 0L, 0L), attachedBeta.segments)
        assertEquals("beta1", attachedBeta.preRelease)
        assertTrue(ReleaseAssetFilter.isPreReleaseVersion("1.0.0beta1"))
        assertEquals(
            ReleaseAssetFilter.PreReleaseChannel.BETA,
            ReleaseAssetFilter.classifyPreReleaseChannel("1.0.0beta1")
        )
        assertTrue(
            ReleaseAssetFilter.isPreReleaseAllowedByChannels(
                "1.0.0beta1",
                setOf(ReleaseAssetFilter.PreReleaseChannel.BETA)
            )
        )
        assertFalse(
            ReleaseAssetFilter.isPreReleaseAllowedByChannels(
                "1.0.0beta1",
                setOf(ReleaseAssetFilter.PreReleaseChannel.RC)
            )
        )
        assertTrue(ReleaseAssetFilter.isNewer("1.0.0beta1", "1.0.0"))
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0", "1.0.0beta1"))

        val attachedRc = ReleaseAssetFilter.parseSemVer("v2.1.0rc1")
        assertEquals(listOf(2L, 1L, 0L), attachedRc.segments)
        assertEquals("rc1", attachedRc.preRelease)
        assertTrue(ReleaseAssetFilter.isPreReleaseVersion("v2.1.0rc1"))
        assertEquals(
            ReleaseAssetFilter.PreReleaseChannel.RC,
            ReleaseAssetFilter.classifyPreReleaseChannel("v2.1.0rc1")
        )
        assertTrue(
            ReleaseAssetFilter.isPreReleaseAllowedByChannels(
                "v2.1.0rc1",
                setOf(ReleaseAssetFilter.PreReleaseChannel.RC)
            )
        )
        assertFalse(
            ReleaseAssetFilter.isPreReleaseAllowedByChannels(
                "v2.1.0rc1",
                setOf(ReleaseAssetFilter.PreReleaseChannel.BETA)
            )
        )

        // PreReleasePolicy must not let attached pre-release tokens slip through as stable
        val defaultPolicy = PreReleasePolicy(prefs = null)
        assertFalse(defaultPolicy.isCandidateAllowed("com.example.app", "1.0.0beta1"))
        assertFalse(defaultPolicy.isCandidateAllowed("com.example.app", "v2.1.0rc1"))
        assertTrue(defaultPolicy.isCandidateAllowed("com.example.app", "1.0.0"))

        // Single-segment major version with dotted pre-release suffix must anchor core to [1]
        val singleCoreBeta = ReleaseAssetFilter.parseSemVer("1-beta.1.2")
        assertEquals(listOf(1L), singleCoreBeta.segments)
        assertEquals("beta.1.2", singleCoreBeta.preRelease)
        assertTrue(ReleaseAssetFilter.isPreReleaseVersion("1-beta.1.2"))
        assertEquals(
            ReleaseAssetFilter.PreReleaseChannel.BETA,
            ReleaseAssetFilter.classifyPreReleaseChannel("1-beta.1.2")
        )
        assertFalse(ReleaseAssetFilter.isNewer("1.1.0", "1-beta.1.2"))
        assertTrue(ReleaseAssetFilter.isNewer("1-beta.1.2", "1.1.0"))
        assertFalse(
            isVerifiableVersionUpgrade(
                installedVersion = "1.1.0",
                availableVersion = "1-beta.1.2",
                installedVersionCode = 110L,
                availableVersionCode = 120L
            )
        )

        // Pre-release prefixes (including digits in the prefix) skip prefix digits and extract the core
        val prefixedBeta = ReleaseAssetFilter.parseSemVer("beta-2.1.0")
        assertEquals(listOf(2L, 1L, 0L), prefixedBeta.segments)
        assertEquals("beta", prefixedBeta.preRelease)

        val numberedPrefixBeta = ReleaseAssetFilter.parseSemVer("beta2-1.4.0")
        assertEquals(listOf(1L, 4L, 0L), numberedPrefixBeta.segments)
        assertEquals("beta", numberedPrefixBeta.preRelease)
        assertTrue(ReleaseAssetFilter.isPreReleaseVersion("beta2-1.4.0"))
        assertEquals(
            ReleaseAssetFilter.PreReleaseChannel.BETA,
            ReleaseAssetFilter.classifyPreReleaseChannel("beta2-1.4.0")
        )

        val numberedPrefixDev = ReleaseAssetFilter.parseSemVer("dev2-1.4.0")
        assertEquals(listOf(1L, 4L, 0L), numberedPrefixDev.segments)
        assertEquals("dev", numberedPrefixDev.preRelease)

        val prefixedWithV = ReleaseAssetFilter.parseSemVer("beta-v2.1.0")
        assertEquals(listOf(2L, 1L, 0L), prefixedWithV.segments)
        assertEquals("beta", prefixedWithV.preRelease)

        // Negative cases: non-prerelease words after digits, vendor metadata, and hex build hashes
        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("123prefix"))
        assertEquals(null, ReleaseAssetFilter.classifyPreReleaseChannel("123prefix"))
        assertEquals(listOf(123L), ReleaseAssetFilter.parseSemVer("123prefix").segments)
        assertEquals(null, ReleaseAssetFilter.parseSemVer("123prefix").preRelease)

        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("54.9.11-34 [0] [PR] 1037598933"))
        assertEquals(null, ReleaseAssetFilter.classifyPreReleaseChannel("54.9.11-34 [0] [PR] 1037598933"))

        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("1.47.0+238.74a9f8d"))
        assertEquals(null, ReleaseAssetFilter.classifyPreReleaseChannel("1.47.0+238.74a9f8d"))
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

    @Test
    fun `isMeaningfulVersionUpgrade allows same versionName with higher versionCode only for PlaySource`() {
        val playRolling = AppUpdate(
            name = "Firefox Nightly",
            packageName = "org.mozilla.fenix",
            version = "138.0a1",
            oldVersion = "138.0a1",
            versionCode = 2016000002L,
            oldVersionCode = 2016000001L,
            source = PlaySource
        )
        assertTrue(playRolling.isMeaningfulVersionUpgrade())

        // Same or lower versionCode is still rejected for PlaySource
        assertFalse(playRolling.copy(versionCode = 2016000001L).isMeaningfulVersionUpgrade())
        assertFalse(playRolling.copy(versionCode = 2016000000L).isMeaningfulVersionUpgrade())

        // Semantic downgrade is still rejected for PlaySource despite higher versionCode
        assertFalse(
            playRolling.copy(
                oldVersion = "2.1.0",
                version = "2.0.5",
                oldVersionCode = 210L,
                versionCode = 220L
            ).isMeaningfulVersionUpgrade()
        )

        // Non-Play sources remain protected against same-versionName updates
        assertFalse(playRolling.copy(source = ApkMirrorSource).isMeaningfulVersionUpgrade())
        assertFalse(playRolling.copy(source = GitHubSource).isMeaningfulVersionUpgrade())
        assertFalse(playRolling.copy(source = FDroidSource).isMeaningfulVersionUpgrade())

        // Background notification filter accepts Play rolling builds and rejects non-Play same-versionName updates
        val notifiable = com.apkup.worker.filterNotifiableUpdates(
            result = com.apkup.data.ui.UpdateCheckResult(
                updates = listOf(playRolling, playRolling.copy(packageName = "org.example.mirror", source = ApkMirrorSource)),
                successfulRequests = 1,
                failedRequests = 0
            ),
            ignoredVersionIds = emptyList()
        )
        assertEquals(listOf("org.mozilla.fenix"), notifiable.map { it.packageName })
    }

    @Test
    fun `SemVer 2_0_0 section 11_4 pre-release precedence and bare build-number guards hold deterministically`() {
        // Section 11.4.1 & 11.4.4: numeric identifiers have lower precedence than non-numeric,
        // and larger field sets with equal prefix have higher precedence
        assertTrue(ReleaseAssetFilter.comparePreRelease("alpha.beta", "alpha.1") > 0)
        assertTrue(ReleaseAssetFilter.comparePreRelease("alpha.1", "alpha.beta") < 0)
        assertTrue(ReleaseAssetFilter.comparePreRelease("alpha.1", "alpha") > 0)
        assertTrue(ReleaseAssetFilter.comparePreRelease("alpha", "alpha.1") < 0)
        assertTrue(ReleaseAssetFilter.comparePreRelease("beta.11", "beta.2") > 0)
        assertEquals(0, ReleaseAssetFilter.comparePreRelease("rc.1", "rc.1"))

        // Unranked custom alphabetical identifiers compare lexically in ASCII order
        assertTrue(ReleaseAssetFilter.comparePreRelease("zeta.1", "gamma.1") > 0)

        // Bare date/build-number tag (>= 100_000 single segment) must not outrank multi-segment SemVer
        assertFalse(ReleaseAssetFilter.isNewer("2.4.0", "v2026072802"))
        assertTrue(ReleaseAssetFilter.isNewer("v2026072802", "2.4.0"))
    }
}
