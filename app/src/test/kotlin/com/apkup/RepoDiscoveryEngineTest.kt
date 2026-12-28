package com.apkup

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.starred.DiscoveryEvidence
import com.apkup.data.starred.DiscoveryEvidenceTier
import com.apkup.data.starred.RepoDiscoveryEngine
import com.apkup.data.starred.StarredForge
import com.apkup.data.starred.StarredMatchKind
import com.apkup.data.starred.StarredRepoItem
import com.apkup.data.starred.StarredReposManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RepoDiscoveryEngineTest {

    @Test
    fun `evidence ladder enforces strict deterministic hierarchy and tie-breaking`() {
        val tiersInDescendingOrder = listOf(
            DiscoveryEvidenceTier.EXACT_PACKAGE_ID,
            DiscoveryEvidenceTier.MANIFEST_APP_ID,
            DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE,
            DiscoveryEvidenceTier.FDROID_INDEX_CACHE,
            DiscoveryEvidenceTier.REPO_METADATA,
            DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY
        )

        for (i in 0 until tiersInDescendingOrder.lastIndex) {
            assertTrue(tiersInDescendingOrder[i].isStrongerThan(tiersInDescendingOrder[i + 1]))
            assertFalse(tiersInDescendingOrder[i + 1].isStrongerThan(tiersInDescendingOrder[i]))
        }

        // Permuted inputs must always yield the exact same deterministic ranking
        val evidencesA = listOf(
            DiscoveryEvidence(DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY, "com.example.guess", "name"),
            DiscoveryEvidence(DiscoveryEvidenceTier.REPO_METADATA, null, "topics"),
            DiscoveryEvidence(DiscoveryEvidenceTier.FDROID_INDEX_CACHE, "com.example.fdroid", "index-v2"),
            DiscoveryEvidence(DiscoveryEvidenceTier.RELEASE_APK_EVIDENCE, "com.example.apk", "apk-name"),
            DiscoveryEvidence(DiscoveryEvidenceTier.MANIFEST_APP_ID, "com.example.gradle", "build.gradle.kts"),
            DiscoveryEvidence(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, "com.example.exact", "known_repos")
        )
        val evidencesB = evidencesA.reversed()

        val rankedA = RepoDiscoveryEngine.rankEvidences(evidencesA)
        val rankedB = RepoDiscoveryEngine.rankEvidences(evidencesB)
        assertEquals(rankedA, rankedB)
        assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, RepoDiscoveryEngine.selectBestEvidence(evidencesA)?.tier)
        assertEquals("com.example.exact", RepoDiscoveryEngine.selectBestEvidence(evidencesA)?.packageName)

        // Same tier deterministic alphabetical tie-breaker
        val sameTier = listOf(
            DiscoveryEvidence(DiscoveryEvidenceTier.MANIFEST_APP_ID, "org.zeta.app", "gradle"),
            DiscoveryEvidence(DiscoveryEvidenceTier.MANIFEST_APP_ID, "com.alpha.app", "gradle")
        )
        assertEquals("com.alpha.app", RepoDiscoveryEngine.selectBestEvidence(sameTier)?.packageName)
    }

    @Test
    fun `extractStructuredSourcePackageIds and extractPackageIdFromApkFilename ignore generic prefixes`() {
        val gradleSource = """
            android {
                namespace = "com.example.namespace"
                defaultConfig {
                    applicationId = "com.example.realapp"
                }
            }
        """.trimIndent()
        val evidences = RepoDiscoveryEngine.extractStructuredSourcePackageIds(gradleSource)
        assertEquals(2, evidences.size)
        assertEquals("com.example.realapp", evidences[0].packageName)
        assertEquals(DiscoveryEvidenceTier.MANIFEST_APP_ID, evidences[0].tier)
        assertEquals("com.example.namespace", evidences[1].packageName)

        assertEquals(
            "org.example.client",
            RepoDiscoveryEngine.extractPackageIdFromApkFilename("org.example.client-v2.1.0-arm64.apk")
        )
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.universal-release.apk"))
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("debug.build-1.0.apk"))
    }

    @Test
    fun `offline F-Droid index-v2 and index-v1 cache lookup resolves forward and reverse mappings`() {
        val cacheDir = Files.createTempDirectory("repo_discovery_cache").toFile()
        try {
            val fdroidDir = File(cacheDir, "fdroid").apply { mkdirs() }
            File(fdroidDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "org.schabi.newpipe": {
                      "metadata": {
                        "sourceCode": "https://www.github.com/TeamNewPipe/NewPipe.git"
                      }
                    }
                  }
                }
                """.trimIndent()
            )
            val izzyDir = File(cacheDir, "izzy").apply { mkdirs() }
            File(izzyDir, "index-v1.json").writeText(
                """
                {
                  "apps": [
                    {
                      "packageName": "org.fdroid.fdroid",
                      "sourceCode": "https://gitlab.com/fdroid/fdroidclient/"
                    }
                  ]
                }
                """.trimIndent()
            )

            assertEquals(
                "org.schabi.newpipe",
                RepoDiscoveryEngine.lookupPackageIdInFDroidCache(
                    forge = StarredForge.GITHUB,
                    fullSlug = "TeamNewPipe/NewPipe",
                    fdroidCacheDir = cacheDir
                )
            )
            assertEquals(
                "org.fdroid.fdroid",
                RepoDiscoveryEngine.lookupPackageIdInFDroidCache(
                    forge = StarredForge.GITLAB,
                    fullSlug = "fdroid/fdroidclient",
                    fdroidCacheDir = cacheDir
                )
            )

            val pkgToRepo = RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(cacheDir)
            assertEquals(listOf("github.com/teamnewpipe/newpipe"), pkgToRepo["org.schabi.newpipe"])
            assertEquals(listOf("gitlab.com/fdroid/fdroidclient"), pkgToRepo["org.fdroid.fdroid"])
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `buildFDroidPackageToRepoIndex skips index-v1 when valid index-v2 exists in same directory`() {
        val cacheDir = Files.createTempDirectory("repo_discovery_v2_skip_v1").toFile()
        try {
            val repoDir = File(cacheDir, "fdroid").apply { mkdirs() }
            File(repoDir, "index-v2.json").writeText(
                """
                {
                  "packages": {
                    "org.example.fromv2": {
                      "metadata": {
                        "sourceCode": "https://github.com/exampleorg/v2app"
                      }
                    }
                  }
                }
                """.trimIndent()
            )
            File(repoDir, "index-v1.json").writeText(
                """
                {
                  "apps": [
                    {
                      "packageName": "org.example.fromv1only",
                      "sourceCode": "https://github.com/exampleorg/v1app"
                    }
                  ]
                }
                """.trimIndent()
            )

            val pkgToRepo = RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(cacheDir)
            assertEquals(listOf("github.com/exampleorg/v2app"), pkgToRepo["org.example.fromv2"])
            assertNull(
                "index-v1.json must be skipped when index-v2.json in the same directory succeeds",
                pkgToRepo["org.example.fromv1only"]
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `buildFDroidPackageToRepoIndex falls back to index-v1 when index-v2 is corrupt`() {
        val cacheDir = Files.createTempDirectory("repo_discovery_v2_corrupt_fallback").toFile()
        try {
            val repoDir = File(cacheDir, "izzy").apply { mkdirs() }
            File(repoDir, "index-v2.json").writeText("""{"packages": {"org.broken.app": {"metadata": {""")
            File(repoDir, "index-v1.json").writeText(
                """
                {
                  "apps": [
                    {
                      "packageName": "org.example.fallback",
                      "sourceCode": "https://gitlab.com/exampleorg/fallback-app"
                    }
                  ]
                }
                """.trimIndent()
            )

            val pkgToRepo = RepoDiscoveryEngine.buildFDroidPackageToRepoIndex(cacheDir)
            assertEquals(listOf("gitlab.com/exampleorg/fallback-app"), pkgToRepo["org.example.fallback"])
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun `discoverStarredRepoMatches assigns deterministic tiers and preserves StarredReposManager compatibility`() {
        val repos = listOf(
            StarredRepoItem(
                forge = StarredForge.GITHUB,
                fullSlug = "TeamNewPipe/NewPipe",
                name = "NewPipe",
                language = "Java",
                starsCount = 30000
            ),
            StarredRepoItem(
                forge = StarredForge.GITHUB,
                fullSlug = "Swordfish90/Lemuroid",
                name = "Lemuroid",
                language = "Kotlin",
                starsCount = 4500
            ),
            StarredRepoItem(
                forge = StarredForge.GITHUB,
                fullSlug = "bikram-agarwal/ObtainX",
                name = "ObtainX",
                language = "",
                starsCount = 800
            ),
            StarredRepoItem(
                forge = StarredForge.CODEBERG,
                fullSlug = "someorg/kotlin-tool",
                name = "kotlin-tool",
                language = "Kotlin",
                topics = listOf("android"),
                starsCount = 120
            )
        )

        val discovery = RepoDiscoveryEngine.discoverStarredRepoMatches(
            repos = repos,
            knownBindings = mapOf("org.schabi.newpipe" to RepoBinding("github", "TeamNewPipe/NewPipe")),
            customBindings = emptyMap(),
            installedAppsByPkg = mapOf(
                "org.schabi.newpipe" to "NewPipe",
                "dev.bikram.obtainx" to "ObtainX"
            ),
            fdroidRepoToPkgs = mapOf("github.com/swordfish90/lemuroid" to listOf("com.swordfish.lemuroid"))
        ).associateBy { it.item.fullSlug }

        assertEquals(DiscoveryEvidenceTier.EXACT_PACKAGE_ID, discovery["TeamNewPipe/NewPipe"]?.highestTier)
        assertEquals(StarredMatchKind.MATCHED_INSTALLED, discovery["TeamNewPipe/NewPipe"]?.matchKind)

        assertEquals(DiscoveryEvidenceTier.FDROID_INDEX_CACHE, discovery["Swordfish90/Lemuroid"]?.highestTier)
        assertEquals(StarredMatchKind.MATCHED_WATCHLIST, discovery["Swordfish90/Lemuroid"]?.matchKind)

        assertEquals(DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY, discovery["bikram-agarwal/ObtainX"]?.highestTier)
        assertEquals(StarredMatchKind.MATCHED_INSTALLED, discovery["bikram-agarwal/ObtainX"]?.matchKind)

        assertEquals(DiscoveryEvidenceTier.REPO_METADATA, discovery["someorg/kotlin-tool"]?.highestTier)
        assertEquals(StarredMatchKind.UNMAPPED_ANDROID_HINT, discovery["someorg/kotlin-tool"]?.matchKind)

        // Verify StarredReposManager delegates cleanly and populates evidenceTier
        val compatCandidates = StarredReposManager.matchStarredRepos(
            repos = repos,
            knownBindings = mapOf("org.schabi.newpipe" to RepoBinding("github", "TeamNewPipe/NewPipe")),
            customBindings = emptyMap(),
            installedAppsByPkg = mapOf(
                "org.schabi.newpipe" to "NewPipe",
                "dev.bikram.obtainx" to "ObtainX"
            ),
            fdroidRepoToPkgs = mapOf("github.com/swordfish90/lemuroid" to listOf("com.swordfish.lemuroid"))
        )
        assertEquals(4, compatCandidates.size)
        assertEquals(
            DiscoveryEvidenceTier.EXACT_PACKAGE_ID,
            compatCandidates.first { it.item.fullSlug == "TeamNewPipe/NewPipe" }.evidenceTier
        )
        assertEquals(
            DiscoveryEvidenceTier.FDROID_INDEX_CACHE,
            compatCandidates.first { it.item.fullSlug == "Swordfish90/Lemuroid" }.evidenceTier
        )
    }

    @Test
    fun `normalizeSourceRepoKey truncates GitLab subpaths, self-hosted markers, and git segments before subpaths`() {
        assertEquals(
            "gitlab.com/fdroid/fdroidclient",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://gitlab.com/fdroid/fdroidclient/-/tree/master")
        )
        assertEquals(
            "gitlab.com/group/subgroup/my-app",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://gitlab.com/group/subgroup/my-app/-/blob/main/README.md")
        )
        assertEquals(
            "gitlab.com/group/my-app",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://gitlab.com/group/my-app.git/-/tree/master")
        )
        assertEquals(
            "github.com/teamnewpipe/newpipe",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://github.com/TeamNewPipe/NewPipe.git/tree/dev")
        )
        assertEquals(
            "codeberg.org/owner/app",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://codeberg.org/Owner/App.git/src/branch/main")
        )
        assertEquals(
            "git.example.org/org/custom-app",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://git.example.org/org/custom-app/src/branch/main")
        )
        assertEquals(
            "gitlab.selfhosted.org/team/subteam/app",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://gitlab.selfhosted.org/team/subteam/app/releases/latest")
        )
        assertEquals(
            "git.example.org/org/repo",
            RepoDiscoveryEngine.normalizeSourceRepoKey("https://git.example.org/org/repo.git/custom/subpath")
        )
        assertNull(RepoDiscoveryEngine.normalizeSourceRepoKey("https://gitlab.com/onlyowner/-/tree/master"))
    }

    @Test
    fun `rankDiscoveryMatches always ranks locally matched installed apps ahead of UNMAPPED_OTHER repos`() {
        val repos = listOf(
            StarredRepoItem(
                forge = StarredForge.GITHUB,
                fullSlug = "hugeorg/popular-non-android-repo",
                name = "popular-non-android-repo",
                language = "Rust",
                description = "A CLI tool with many stars",
                starsCount = 50_000
            ),
            StarredRepoItem(
                forge = StarredForge.GITHUB,
                fullSlug = "bikram-agarwal/ObtainX",
                name = "ObtainX",
                language = "",
                description = "",
                starsCount = 10
            ),
            StarredRepoItem(
                forge = StarredForge.CODEBERG,
                fullSlug = "someorg/android-helper",
                name = "android-helper",
                language = "Kotlin",
                topics = listOf("android"),
                starsCount = 200
            )
        )

        val discovered = RepoDiscoveryEngine.discoverStarredRepoMatches(
            repos = repos,
            knownBindings = emptyMap(),
            customBindings = emptyMap(),
            installedAppsByPkg = mapOf("dev.bikram.obtainx" to "ObtainX"),
            fdroidRepoToPkgs = emptyMap()
        )

        val unmappedOther = discovered.first { it.item.fullSlug == "hugeorg/popular-non-android-repo" }
        assertEquals(StarredMatchKind.UNMAPPED_OTHER, unmappedOther.matchKind)
        assertTrue(unmappedOther.evidences.isEmpty())
        assertFalse(
            "UNMAPPED_OTHER without evidence must not receive REPO_METADATA fallback",
            unmappedOther.highestTier == DiscoveryEvidenceTier.REPO_METADATA
        )

        val localInstalled = discovered.first { it.item.fullSlug == "bikram-agarwal/ObtainX" }
        assertEquals(StarredMatchKind.MATCHED_INSTALLED, localInstalled.matchKind)
        assertEquals(DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY, localInstalled.highestTier)

        val ranked = RepoDiscoveryEngine.rankDiscoveryMatches(discovered)
        assertEquals(
            listOf(
                "bikram-agarwal/ObtainX",
                "someorg/android-helper",
                "hugeorg/popular-non-android-repo"
            ),
            ranked.map { it.item.fullSlug }
        )
    }

    @Test
    fun `findUnambiguousLocalInstalledMatch rejects empty maps, invalid slugs, and short repo names`() {
        val validItem = StarredRepoItem(
            forge = StarredForge.GITHUB,
            fullSlug = "cooldev/mytool",
            name = "mytool",
            language = "Kotlin"
        )
        assertNull(
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = validItem,
                installedAppsByPkg = emptyMap(),
                alreadyBoundPackages = emptySet()
            )
        )

        val invalidSlugs = listOf("", "/", "onlyrepo", "   /   ")
        for (slug in invalidSlugs) {
            assertNull(
                "Invalid slug '$slug' must not match",
                RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                    item = validItem.copy(fullSlug = slug),
                    installedAppsByPkg = mapOf("com.cooldev.onlyrepo" to "onlyrepo"),
                    alreadyBoundPackages = emptySet()
                )
            )
        }

        val shortRepoSlugs = listOf("cooldev/abc", "cooldev/a-b-c", "cooldev/foo.git")
        for (slug in shortRepoSlugs) {
            assertNull(
                "Repo name shorter than 4 normalized chars ('$slug') must not match",
                RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                    item = validItem.copy(fullSlug = slug),
                    installedAppsByPkg = mapOf(
                        "com.cooldev.abc" to "abc",
                        "com.cooldev.foo" to "foo"
                    ),
                    alreadyBoundPackages = emptySet()
                )
            )
        }
    }

    @Test
    fun `findUnambiguousLocalInstalledMatch rejects ambiguity and respects alreadyBoundPackages`() {
        val item = StarredRepoItem(
            forge = StarredForge.GITHUB,
            fullSlug = "someorg/mytool",
            name = "mytool",
            language = "Kotlin"
        )
        val installed = mapOf(
            "com.alpha.mytool" to "MyTool",
            "com.beta.mytool" to "MyTool"
        )

        // Two matching unbound apps are ambiguous -> singleOrNull() returns null
        assertNull(
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = item,
                installedAppsByPkg = installed,
                alreadyBoundPackages = emptySet()
            )
        )

        // Binding one of the two resolves ambiguity to the remaining unbound package
        assertEquals(
            "com.beta.mytool",
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = item,
                installedAppsByPkg = installed,
                alreadyBoundPackages = setOf("com.alpha.mytool")
            )
        )

        // When the only matching app is already bound -> null
        assertNull(
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = item,
                installedAppsByPkg = mapOf("com.alpha.mytool" to "MyTool"),
                alreadyBoundPackages = setOf("com.alpha.mytool")
            )
        )
    }

    @Test
    fun `findUnambiguousLocalInstalledMatch enforces GENERIC_LOCAL_REPO_NAMES and owner or Android hint guards`() {
        val genericNames = listOf("app", "apps", "android", "mobile", "client", "manager")
        for (generic in genericNames) {
            val genericItem = StarredRepoItem(
                forge = StarredForge.GITHUB,
                fullSlug = "cooldev/$generic",
                name = generic,
                language = "Kotlin",
                topics = listOf("android")
            )
            // Even with Android hint, generic repo names without owner token in package must be rejected
            assertNull(
                "Generic repo '$generic' without owner token must be rejected",
                RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                    item = genericItem,
                    installedAppsByPkg = mapOf("com.unrelated.$generic" to generic),
                    alreadyBoundPackages = emptySet()
                )
            )

            // With owner token in package name, generic repo names (length >= 4) match cleanly
            if (generic.length >= 4) {
                assertEquals(
                    "com.cooldev.$generic",
                    RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                        item = genericItem,
                        installedAppsByPkg = mapOf("com.cooldev.$generic" to generic),
                        alreadyBoundPackages = emptySet()
                    )
                )
            }
        }

        // Non-generic repo without Android hint and without owner token -> rejected
        val noHintItem = StarredRepoItem(
            forge = StarredForge.GITHUB,
            fullSlug = "otherorg/mytool.git",
            name = "mytool",
            language = "",
            description = ""
        )
        assertNull(
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = noHintItem,
                installedAppsByPkg = mapOf("com.unrelated.mytool" to "MyTool"),
                alreadyBoundPackages = emptySet()
            )
        )

        // Same non-generic repo with Android hint -> accepted (also verifies .git suffix stripping)
        assertEquals(
            "com.unrelated.mytool",
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = noHintItem.copy(language = "Kotlin"),
                installedAppsByPkg = mapOf("com.unrelated.mytool" to "MyTool"),
                alreadyBoundPackages = emptySet()
            )
        )

        // Same non-generic repo without Android hint but with owner token in package -> accepted
        assertEquals(
            "com.otherorg.mytool",
            RepoDiscoveryEngine.findUnambiguousLocalInstalledMatch(
                item = noHintItem,
                installedAppsByPkg = mapOf("com.otherorg.mytool" to "MyTool"),
                alreadyBoundPackages = emptySet()
            )
        )
    }

    @Test
    fun `streamIndexV2RepoMappings handles early exit, invalid package names, and unexpected JSON types`() {
        val tempDir = Files.createTempDirectory("repo_discovery_stream_v2").toFile()
        try {
            // 1. Early-exit when onEntry returns false
            val earlyExitFile = File(tempDir, "early-v2.json").apply {
                writeText(
                    """
                    {
                      "packages": {
                        "org.example.first": {
                          "metadata": { "sourceCode": "https://github.com/org/first" }
                        },
                        "org.example.second": {
                          "metadata": { "sourceCode": "https://github.com/org/second" }
                        }
                      }
                    }
                    """.trimIndent()
                )
            }
            val earlyCollected = mutableListOf<Pair<String, String>>()
            RepoDiscoveryEngine.streamIndexV2RepoMappings(earlyExitFile) { repoKey, pkg ->
                earlyCollected += repoKey to pkg
                false
            }
            assertEquals(listOf("github.com/org/first" to "org.example.first"), earlyCollected)

            // 2. Invalid package names & unexpected field/object types mixed with valid entries
            val mixedFile = File(tempDir, "mixed-v2.json").apply {
                writeText(
                    """
                    {
                      "ignoredRootField": [1, 2, 3],
                      "packages": {
                        "notapkg": {
                          "metadata": { "sourceCode": "https://github.com/org/invalid1" }
                        },
                        "123.invalid.pkg": {
                          "metadata": { "sourceCode": "https://github.com/org/invalid2" }
                        },
                        "com.bad..pkg": {
                          "metadata": { "sourceCode": "https://github.com/org/invalid3" }
                        },
                        "org.example.nonObjectPkg": "not-an-object",
                        "org.example.nonObjectMetadata": {
                          "metadata": ["not", "an", "object"]
                        },
                        "org.example.nonStringSource": {
                          "metadata": { "sourceCode": 12345, "extra": true },
                          "versions": {}
                        },
                        "org.example.valid": {
                          "metadata": {
                            "name": { "en-US": "Valid" },
                            "sourceCode": "https://codeberg.org/ValidOrg/ValidApp.git"
                          }
                        }
                      }
                    }
                    """.trimIndent()
                )
            }
            val mixedCollected = mutableListOf<Pair<String, String>>()
            RepoDiscoveryEngine.streamIndexV2RepoMappings(mixedFile) { repoKey, pkg ->
                mixedCollected += repoKey to pkg
                true
            }
            assertEquals(listOf("codeberg.org/validorg/validapp" to "org.example.valid"), mixedCollected)

            // 3. Unexpected root & top-level packages types
            val unexpectedPayloads = listOf(
                "[]",
                "\"just-a-string\"",
                """{"packages": []}""",
                """{"packages": "not-an-object"}""",
                """{"packages": null}"""
            )
            for ((idx, payload) in unexpectedPayloads.withIndex()) {
                val f = File(tempDir, "unexpected-v2-$idx.json").apply { writeText(payload) }
                val collected = mutableListOf<Pair<String, String>>()
                RepoDiscoveryEngine.streamIndexV2RepoMappings(f) { repoKey, pkg ->
                    collected += repoKey to pkg
                    true
                }
                assertTrue("Expected empty result for payload $payload", collected.isEmpty())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `streamIndexV1RepoMappings handles early exit, invalid package names, and unexpected JSON types`() {
        val tempDir = Files.createTempDirectory("repo_discovery_stream_v1").toFile()
        try {
            // 1. Early-exit when onEntry returns false
            val earlyExitFile = File(tempDir, "early-v1.json").apply {
                writeText(
                    """
                    {
                      "apps": [
                        {
                          "packageName": "org.example.first",
                          "sourceCode": "https://github.com/org/first"
                        },
                        {
                          "packageName": "org.example.second",
                          "sourceCode": "https://github.com/org/second"
                        }
                      ]
                    }
                    """.trimIndent()
                )
            }
            val earlyCollected = mutableListOf<Pair<String, String>>()
            RepoDiscoveryEngine.streamIndexV1RepoMappings(earlyExitFile) { repoKey, pkg ->
                earlyCollected += repoKey to pkg
                false
            }
            assertEquals(listOf("github.com/org/first" to "org.example.first"), earlyCollected)

            // 2. Invalid package names & unexpected element/field types mixed with valid entries
            val mixedFile = File(tempDir, "mixed-v1.json").apply {
                writeText(
                    """
                    {
                      "repo": { "version": 1 },
                      "apps": [
                        "not-an-object",
                        123,
                        null,
                        [],
                        {
                          "packageName": "notapkg",
                          "sourceCode": "https://github.com/org/invalid1"
                        },
                        {
                          "packageName": "123.invalid.pkg",
                          "sourceCode": "https://github.com/org/invalid2"
                        },
                        {
                          "packageName": 42,
                          "sourceCode": "https://github.com/org/invalid3"
                        },
                        {
                          "packageName": "org.example.badsource",
                          "sourceCode": { "url": "https://github.com/org/bad" }
                        },
                        {
                          "extra": ["skipped"],
                          "packageName": "org.example.valid",
                          "sourceCode": "https://gitlab.com/ValidGroup/ValidApp/-/tree/main"
                        }
                      ]
                    }
                    """.trimIndent()
                )
            }
            val mixedCollected = mutableListOf<Pair<String, String>>()
            RepoDiscoveryEngine.streamIndexV1RepoMappings(mixedFile) { repoKey, pkg ->
                mixedCollected += repoKey to pkg
                true
            }
            assertEquals(listOf("gitlab.com/validgroup/validapp" to "org.example.valid"), mixedCollected)

            // 3. Unexpected root & top-level apps types
            val unexpectedPayloads = listOf(
                "[]",
                "12345",
                """{"apps": {}}""",
                """{"apps": "not-an-array"}""",
                """{"apps": null}"""
            )
            for ((idx, payload) in unexpectedPayloads.withIndex()) {
                val f = File(tempDir, "unexpected-v1-$idx.json").apply { writeText(payload) }
                val collected = mutableListOf<Pair<String, String>>()
                RepoDiscoveryEngine.streamIndexV1RepoMappings(f) { repoKey, pkg ->
                    collected += repoKey to pkg
                    true
                }
                assertTrue("Expected empty result for payload $payload", collected.isEmpty())
            }
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `extractSourcePackageIdMatch and extractStructuredSourcePackageIds accept app-prefix package IDs and enforce word boundaries`() {
        val gradleTwoSeg = """
            android {
                namespace = "app.mihon"
                defaultConfig {
                    test_applicationId = "com.example.ignored.test"
                    applicationId = "app.mihon"
                }
            }
        """.trimIndent()
        val twoSegMatch = RepoDiscoveryEngine.extractSourcePackageIdMatch(gradleTwoSeg)
        assertEquals("app.mihon", twoSegMatch.applicationId)
        assertEquals("app.mihon", twoSegMatch.fallbackNamespace)
        assertEquals("app.mihon", twoSegMatch.bestPackageId)

        val gradleMultiSeg = """
            android {
                app_namespace = "com.example.ignored.ns"
                namespace = "app.lawnchair"
                defaultConfig {
                    applicationId("app.revanced.manager.flutter")
                }
            }
        """.trimIndent()
        val multiSegMatch = RepoDiscoveryEngine.extractSourcePackageIdMatch(gradleMultiSeg)
        assertEquals("app.revanced.manager.flutter", multiSegMatch.applicationId)
        assertEquals("app.lawnchair", multiSegMatch.fallbackNamespace)

        val structured = RepoDiscoveryEngine.extractStructuredSourcePackageIds(gradleMultiSeg)
        assertEquals(
            listOf("app.revanced.manager.flutter", "app.lawnchair"),
            structured.mapNotNull { it.packageName }
        )

        val manifestSource = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                subpackage="com.example.ignored.sub"
                package="app.grapheneos.camera">
            </manifest>
        """.trimIndent()
        val manifestMatch = RepoDiscoveryEngine.extractSourcePackageIdMatch(manifestSource)
        assertNull(manifestMatch.applicationId)
        assertEquals("app.grapheneos.camera", manifestMatch.fallbackNamespace)
        assertEquals("app.grapheneos.camera", manifestMatch.bestPackageId)

        val compoundOnlySource = """
            test_applicationId = "com.example.test"
            app_namespace = "com.example.ns"
            subpackage="com.example.sub"
        """.trimIndent()
        val compoundMatch = RepoDiscoveryEngine.extractSourcePackageIdMatch(compoundOnlySource)
        assertNull(compoundMatch.applicationId)
        assertNull(compoundMatch.fallbackNamespace)
        assertTrue(RepoDiscoveryEngine.extractStructuredSourcePackageIds(compoundOnlySource).isEmpty())

        // Remaining generic build prefixes must still be rejected
        val genericBuildSource = """
            android {
                namespace = "build.example.ns"
                defaultConfig {
                    applicationId = "release.example.id"
                }
            }
        """.trimIndent()
        assertNull(RepoDiscoveryEngine.extractSourcePackageIdMatch(genericBuildSource).bestPackageId)
    }

    @Test
    fun `extractPackageIdFromApkFilename accepts valid app-prefix APKs and rejects generic build names`() {
        assertEquals(
            "app.revanced.manager",
            RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.revanced.manager-1.0.apk")
        )
        assertEquals(
            "app.revanced.manager.flutter",
            RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.revanced.manager.flutter-1.25.0-universal.apk")
        )
        assertEquals(
            "app.grapheneos.camera",
            RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.grapheneos.camera-v79.apk")
        )

        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.universal-release.apk"))
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.release.apk"))
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("App.release.apk"))
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.universal.release.apk"))
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("app.mihon-1.0.apk"))
        assertNull(RepoDiscoveryEngine.extractPackageIdFromApkFilename("release.example.client-1.0.apk"))
    }
}
