package com.apkup

import com.apkup.data.repomapping.GitHubAssetDto
import com.apkup.data.repomapping.GitHubReleaseDto
import com.apkup.data.repomapping.GitLabAssetsDto
import com.apkup.data.repomapping.GitLabLinkDto
import com.apkup.data.repomapping.GitLabReleaseDto
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.KnownRepoEntry
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.recordSourceHealthOutcome
import com.apkup.util.Rfc3986Decoder
import com.apkup.util.SourceHealthTracker
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class GitHubGitLabTest {

    private val gson = Gson()

    @Test
    fun testAbiFilterPrefersArm64OverUniversalAndRejectsIncompatible() {
        val assets = listOf(
            GitHubAssetDto(name = "App-x86_64.apk", browser_download_url = "https://example.com/x86_64.apk", size = 15000),
            GitHubAssetDto(name = "App-x86.apk", browser_download_url = "https://example.com/x86.apk", size = 14000),
            GitHubAssetDto(name = "App-universal.apk", browser_download_url = "https://example.com/universal.apk", size = 25000),
            GitHubAssetDto(name = "App-arm64-v8a.apk", browser_download_url = "https://example.com/arm64.apk", size = 18000),
            GitHubAssetDto(name = "App-armeabi-v7a.apk", browser_download_url = "https://example.com/armv7.apk", size = 16000),
            GitHubAssetDto(name = "checksums.txt", browser_download_url = "https://example.com/checksums.txt", size = 500)
        )

        // On 64-bit device (e.g. Pixel), arm64-v8a should be highest score (100)
        val best = ReleaseAssetFilter.findBestApk(
            assets = assets,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a")
        )

        assertNotNull(best)
        assertEquals("App-arm64-v8a.apk", best?.name)
    }

    @Test
    fun testAbiFilterFallsBackToUniversalWhenArm64NotPresent() {
        val assets = listOf(
            GitHubAssetDto(name = "app-release.apk", browser_download_url = "https://example.com/release.apk", size = 20000),
            GitHubAssetDto(name = "sources.tar.gz", browser_download_url = "https://example.com/sources.tar.gz", size = 100000)
        )

        val best = ReleaseAssetFilter.findBestApk(
            assets = assets,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a")
        )

        assertNotNull(best)
        assertEquals("app-release.apk", best?.name)
    }

    @Test
    fun testAbiFilterRejectsIncompatibleAbisWhenOnlyX86Provided() {
        val assets = listOf(
            GitHubAssetDto(name = "app-x86.apk", browser_download_url = "https://example.com/x86.apk", size = 15000),
            GitHubAssetDto(name = "app-x86_64.apk", browser_download_url = "https://example.com/x86_64.apk", size = 16000)
        )

        val best = ReleaseAssetFilter.findBestApk(
            assets = assets,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a")
        )

        assertNull(best)
    }

    @Test
    fun testVersionComparisonAndCleaning() {
        assertEquals("1.25.0", ReleaseAssetFilter.cleanVersionString("v1.25.0"))
        assertEquals("2.0.1", ReleaseAssetFilter.cleanVersionString("release-2.0.1"))
        assertEquals("3.4.1", ReleaseAssetFilter.cleanVersionString("V3.4.1"))

        // Candidate newer than installed
        assertTrue(ReleaseAssetFilter.isNewer("1.29.9", "1.30.0"))
        assertTrue(ReleaseAssetFilter.isNewer("1.9.9", "v2.0.0"))
        assertTrue(ReleaseAssetFilter.isNewer("1.2.3.3", "1.2.3.4"))

        // Equal versions
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0", "1.0.0"))
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0", "v1.0"))

        // Older version
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0", "0.9.5"))

        // Pre-release numeric comparisons (e.g. beta.10 > beta.2, rc10 > rc2)
        assertTrue(ReleaseAssetFilter.isNewer("1.2.0-beta.2", "1.2.0-beta.10"))
        assertFalse(ReleaseAssetFilter.isNewer("1.2.0-beta.10", "1.2.0-beta.2"))
        assertTrue(ReleaseAssetFilter.isNewer("1.0.0-rc2", "1.0.0-rc10"))
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0-rc10", "1.0.0-rc2"))
        assertTrue(ReleaseAssetFilter.isNewer("1.0.0-beta.1", "1.0.0"))
        assertFalse(ReleaseAssetFilter.isNewer("1.0.0", "1.0.0-beta.1"))
    }

    @Test
    fun testGitHubReleaseDtoParsing() {
        val json = """
            {
              "tag_name": "v0.27.0",
              "name": "NewPipe v0.27.0",
              "body": "Fixed YouTube playback and added new features.",
              "prerelease": false,
              "published_at": "2026-03-01T12:00:00Z",
              "assets": [
                {
                  "name": "NewPipe_v0.27.0.apk",
                  "browser_download_url": "https://github.com/TeamNewPipe/NewPipe/releases/download/v0.27.0/NewPipe_v0.27.0.apk",
                  "size": 12582912,
                  "content_type": "application/vnd.android.package-archive"
                }
              ]
            }
        """.trimIndent()

        val release = gson.fromJson(json, GitHubReleaseDto::class.java)
        assertEquals("v0.27.0", release.tag_name)
        assertEquals(1, release.assets.size)
        assertEquals("NewPipe_v0.27.0.apk", release.assets[0].name)
        assertEquals(12582912L, release.assets[0].size)
    }

    @Test
    fun testGitLabReleaseDtoParsing() {
        val json = """
            {
              "name": "v1.5.0",
              "tag_name": "v1.5.0",
              "description": "Latest release. Download APK below.",
              "released_at": "2026-02-15T10:00:00Z",
              "assets": {
                "count": 1,
                "links": [
                  {
                    "name": "fdroidclient-v1.5.0.apk",
                    "url": "https://gitlab.com/fdroid/fdroidclient/uploads/fdroidclient-v1.5.0.apk",
                    "direct_asset_url": "https://gitlab.com/fdroid/fdroidclient/uploads/fdroidclient-v1.5.0.apk",
                    "link_type": "package"
                  }
                ]
              }
            }
        """.trimIndent()

        val release = gson.fromJson(json, GitLabReleaseDto::class.java)
        assertEquals("v1.5.0", release.tag_name)
        assertEquals(1, release.assets.links.size)
        assertEquals("fdroidclient-v1.5.0.apk", release.assets.links[0].name)
    }

    @Test
    fun testKnownReposAssetIntegrity() {
        val file = listOf(
            File("src/main/assets/repos/known_repos.json"),
            File("app/src/main/assets/repos/known_repos.json")
        ).firstOrNull { it.exists() }
        assertNotNull("known_repos.json must exist in assets", file)

        val type = object : TypeToken<List<KnownRepoEntry>>() {}.type
        val list: List<KnownRepoEntry> = gson.fromJson(file!!.readText(Charsets.UTF_8), type)

        assertTrue("Known repos list should not be empty", list.isNotEmpty())
        val newPipe = list.find { it.`package` == "org.schabi.newpipe" }
        assertNotNull(newPipe)
        assertEquals("TeamNewPipe/NewPipe", newPipe?.repo)
        assertEquals("github", newPipe?.type)

        val keepass = list.find { it.`package` == "com.kunzisoft.keepass.free" }
        assertNotNull(keepass)
        assertEquals(".*-free\\.apk$", keepass?.assetFilterRegex)
    }

    @Test
    fun testAssetFilterRegexSelectsMatchingFlavor() {
        val assets = listOf(
            GitHubAssetDto(name = "KeePassDX-4.0.0-pro.apk", browser_download_url = "https://example.com/pro.apk", size = 1000),
            GitHubAssetDto(name = "KeePassDX-4.0.0-libre.apk", browser_download_url = "https://example.com/libre.apk", size = 1000),
            GitHubAssetDto(name = "KeePassDX-4.0.0-free.apk", browser_download_url = "https://example.com/free.apk", size = 1000)
        )

        val matched = ReleaseAssetFilter.findBestApk(
            assets = assets,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            assetFilterRegex = ".*-free\\.apk$"
        )
        assertEquals("KeePassDX-4.0.0-free.apk", matched?.name)

        // When strict regex matches nothing, returns null instead of falling back to wrong flavor
        val missing = ReleaseAssetFilter.findBestApk(
            assets = assets,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            assetFilterRegex = ".*-fdroid\\.apk$"
        )
        assertNull(missing)
    }

    @Test
    fun testFlavorHeuristicPrefersFossAndPenalizesDebugAndHuawei() {
        val assets = listOf(
            GitHubAssetDto(name = "App-1.0-arm64-v8a-debug.apk", browser_download_url = "https://example.com/debug.apk", size = 1000),
            GitHubAssetDto(name = "App-1.0-arm64-v8a-gplay.apk", browser_download_url = "https://example.com/gplay.apk", size = 1000),
            GitHubAssetDto(name = "App-1.0-arm64-v8a-huawei.apk", browser_download_url = "https://example.com/huawei.apk", size = 1000),
            GitHubAssetDto(name = "App-1.0-arm64-v8a-foss.apk", browser_download_url = "https://example.com/foss.apk", size = 1000)
        )

        val foss = ReleaseAssetFilter.findBestApk(
            assets = assets,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = true
        )
        assertEquals("App-1.0-arm64-v8a-foss.apk", foss?.name)

        // Even with preferFossFlavor = false, debug & huawei should be penalized against normal APKs
        val releaseOnly = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                GitHubAssetDto(name = "App-1.0-arm64-v8a-debug.apk", browser_download_url = "https://example.com/debug.apk", size = 1000),
                GitHubAssetDto(name = "App-1.0-arm64-v8a-huawei.apk", browser_download_url = "https://example.com/huawei.apk", size = 1000),
                GitHubAssetDto(name = "App-1.0-arm64-v8a.apk", browser_download_url = "https://example.com/release.apk", size = 1000)
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = false
        )
        assertEquals("App-1.0-arm64-v8a.apk", releaseOnly?.name)
    }

    @Test
    fun testFlavorHeuristicAllTokensAndBoundaries() {
        fun asset(name: String) = GitHubAssetDto(
            name = name,
            browser_download_url = "https://example.com/$name",
            size = 1000
        )

        // All 4 FOSS tokens should be preferred (+15) over a neutral APK when preferFossFlavor = true
        for (fossToken in listOf("foss", "libre", "fdroid", "nogms")) {
            val selected = ReleaseAssetFilter.findBestApk(
                assets = listOf(
                    asset("App-1.0-arm64-v8a.apk"),
                    asset("App-1.0-arm64-v8a-$fossToken.apk")
                ),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a"),
                preferFossFlavor = true
            )
            assertEquals("Expected FOSS token '$fossToken' to win", "App-1.0-arm64-v8a-$fossToken.apk", selected?.name)
        }

        // All 4 proprietary tokens should be penalized (-30) compared to a neutral APK when preferFossFlavor = true
        for (propToken in listOf("gplay", "gms", "playstore", "proprietary")) {
            val selected = ReleaseAssetFilter.findBestApk(
                assets = listOf(
                    asset("App-1.0-arm64-v8a-$propToken.apk"),
                    asset("App-1.0-arm64-v8a.apk")
                ),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a"),
                preferFossFlavor = true
            )
            assertEquals("Expected neutral APK to beat proprietary token '$propToken'", "App-1.0-arm64-v8a.apk", selected?.name)
        }

        // Debug token not excluded by early -debug/-debug.apk/_debug.apk filter still gets -60 penalty
        // (100 - 60 = 40 < universal 50, and < huawei 100 - 25 = 75)
        val debugVsHuawei = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app.debug.arm64-v8a.apk"),
                asset("app-huawei-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = false
        )
        assertEquals("app-huawei-arm64-v8a.apk", debugVsHuawei?.name)

        // Delimiter boundaries: start of string (^), '.', '_', '-', and before '.apk$'
        val boundaryCases = listOf(
            "foss-arm64-v8a.apk",
            "app.libre.arm64-v8a.apk",
            "app_fdroid_arm64-v8a.apk",
            "app-nogms-arm64-v8a.apk",
            "app-arm64-v8a.foss.apk"
        )
        for (candidate in boundaryCases) {
            val selected = ReleaseAssetFilter.findBestApk(
                assets = listOf(
                    asset("app-arm64-v8a.apk"),
                    asset(candidate)
                ),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a"),
                preferFossFlavor = true
            )
            assertEquals("Expected delimiter boundary match for '$candidate'", candidate, selected?.name)
        }

        // Non-matching partial words must not trigger flavor bonuses or penalties
        val fossilsNotBoosted = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-arm64-v8a.apk"),
                asset("fossils-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = true
        )
        assertEquals("app-arm64-v8a.apk", fossilsNotBoosted?.name)

        val programsNotPenalized = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("programs-arm64-v8a.apk"),
                asset("app-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = true
        )
        assertEquals("programs-arm64-v8a.apk", programsNotPenalized?.name)

        val debuggableNotPenalized = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("debuggable-arm64-v8a.apk"),
                asset("app-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = false
        )
        assertEquals("debuggable-arm64-v8a.apk", debuggableNotPenalized?.name)

        // Combined tokens are scored cumulatively: foss (+15) + gplay (-30) = -15 (loses to neutral 0, beats pure gplay -30)
        val combinedVsNeutral = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-foss-gplay-arm64-v8a.apk"),
                asset("app-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = true
        )
        assertEquals("app-arm64-v8a.apk", combinedVsNeutral?.name)

        val combinedVsProprietary = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-gplay-arm64-v8a.apk"),
                asset("app-foss-gplay-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = true
        )
        assertEquals("app-foss-gplay-arm64-v8a.apk", combinedVsProprietary?.name)

        // When preferFossFlavor = false, FOSS and proprietary tokens have no score effect
        val gplayTieWhenNotPreferFoss = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-gplay-arm64-v8a.apk"),
                asset("app-foss-arm64-v8a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a"),
            preferFossFlavor = false
        )
        assertEquals("app-gplay-arm64-v8a.apk", gplayTieWhenNotPreferFoss?.name)
    }

    @Test
    fun testGitHubRepositoryBatchesChecksIntoSingleGraphQlPostWhenTokenConfigured() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.githubToken.put("ghp_test_token_123456")
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.one", RepoBinding(type = "github", repo = "org/app-one"))
        mappingManager.setCustomBinding("com.example.two", RepoBinding(type = "github", repo = "org/app-two"))
        mappingManager.setCustomBinding("com.example.missing", RepoBinding(type = "github", repo = "org/gone"))

        var graphQlRequests = 0
        var restRequests = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                if (url == "https://api.github.com/graphql") {
                    graphQlRequests++
                    val bodyJson = """
                        {
                          "data": {
                            "r0": {
                              "latestRelease": {
                                "tagName": "v2.0.0",
                                "name": "v2.0.0",
                                "description": "Fast release",
                                "isDraft": false,
                                "isPrerelease": false,
                                "publishedAt": "2026-11-14T10:00:00Z",
                                "releaseAssets": {
                                  "nodes": [
                                    { "name": "app-one-universal.apk", "downloadUrl": "https://github.com/org/app-one/releases/download/v2.0.0/app-one-universal.apk", "size": 2048 }
                                  ]
                                }
                              }
                            },
                            "r1": {
                              "latestRelease": {
                                "tagName": "v3.1.0",
                                "name": "v3.1.0",
                                "description": "Another release",
                                "isDraft": false,
                                "isPrerelease": false,
                                "publishedAt": "2026-11-14T11:00:00Z",
                                "releaseAssets": {
                                  "nodes": [
                                    { "name": "app-two-universal.apk", "downloadUrl": "https://objects.githubusercontent.com/app-two-universal.apk", "size": 4096 }
                                  ]
                                }
                              }
                            },
                            "r2": null
                          },
                          "errors": [
                            { "type": "NOT_FOUND", "path": ["r2"] }
                          ]
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    restRequests++
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "One", packageName = "com.example.one", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "Two", packageName = "com.example.two", version = "3.0.0", versionCode = 30L),
            AppInstalled(name = "Gone", packageName = "com.example.missing", version = "1.0.0", versionCode = 5L)
        )

        val result = repo.updates(apps).first()
        assertEquals(1, graphQlRequests)
        assertEquals(0, restRequests)
        assertEquals(0, result.failedRequests)
        assertEquals(2, result.updates.size)
        assertEquals("2.0.0", result.updates.first { it.packageName == "com.example.one" }.version)
        assertEquals("3.1.0", result.updates.first { it.packageName == "com.example.two" }.version)
    }

    @Test
    fun testResolveSafeGitLabAssetUrlRejectsLanUserInfoAndNon443PortsWhileBindingLanToExpectedHost() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val repo = GitLabRepository(
            context = null,
            okHttpClient = OkHttpClient(),
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // Public gitlab.com binding: rejects LAN IPs, .local hosts, userInfo, non-443 ports, and http://
        assertNull(repo.resolveSafeGitLabAssetUrl("https://192.168.1.1:8443/app.apk", expectedHost = "gitlab.com", allowLanHost = false))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://192.168.1.1/app.apk", expectedHost = "gitlab.com", allowLanHost = false))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://router.local/app.apk", expectedHost = "gitlab.com", allowLanHost = false))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://user:pass@gitlab.com/org/repo/app.apk", expectedHost = "gitlab.com", allowLanHost = false))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://gitlab.com:8443/org/repo/app.apk", expectedHost = "gitlab.com", allowLanHost = false))
        assertNull(repo.resolveSafeGitLabAssetUrl("http://gitlab.com/org/repo/app.apk", expectedHost = "gitlab.com", allowLanHost = false))
        // Even if allowLanHost=true is passed with a public expectedHost, LAN assets must still be rejected
        assertNull(repo.resolveSafeGitLabAssetUrl("https://192.168.1.1/app.apk", expectedHost = "gitlab.com", allowLanHost = true))

        // Public gitlab.com binding: allows gitlab.com (implicit or :443) and public CDN/storage hosts
        assertEquals(
            "https://gitlab.com:443/org/repo/app.apk",
            repo.resolveSafeGitLabAssetUrl("https://gitlab.com:443/org/repo/app.apk", expectedHost = "gitlab.com", allowLanHost = false)
        )
        assertEquals(
            "https://cdn.example.org/releases/app.apk",
            repo.resolveSafeGitLabAssetUrl("https://cdn.example.org/releases/app.apk", expectedHost = "gitlab.com", allowLanHost = false)
        )

        // Configured LAN binding (192.168.1.50): allows exact same LAN host and relative paths, rejects other LAN hosts & loopback/metadata
        assertEquals(
            "https://192.168.1.50/uploads/app.apk",
            repo.resolveSafeGitLabAssetUrl("https://192.168.1.50/uploads/app.apk", expectedHost = "192.168.1.50", allowLanHost = true)
        )
        assertEquals(
            "https://192.168.1.50/uploads/app.apk",
            repo.resolveSafeGitLabAssetUrl("/uploads/app.apk", expectedHost = "192.168.1.50", allowLanHost = true)
        )
        assertNull(repo.resolveSafeGitLabAssetUrl("https://192.168.1.99/uploads/app.apk", expectedHost = "192.168.1.50", allowLanHost = true))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://router.local/uploads/app.apk", expectedHost = "192.168.1.50", allowLanHost = true))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://127.0.0.1/uploads/app.apk", expectedHost = "192.168.1.50", allowLanHost = true))
        assertNull(repo.resolveSafeGitLabAssetUrl("https://169.254.169.254/uploads/app.apk", expectedHost = "192.168.1.50", allowLanHost = true))
    }

    @Test
    fun testGitLabUpdatesRejectsLanAndUserInfoAssetsForCustomPublicBindingAndBindsLanAssetsToBindingHost() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("org.gl.lanport", RepoBinding(type = "gitlab", repo = "org/app1", host = "gitlab.com"))
        mappingManager.setCustomBinding("org.gl.local", RepoBinding(type = "gitlab", repo = "org/app2", host = "gitlab.com"))
        mappingManager.setCustomBinding("org.gl.userinfo", RepoBinding(type = "gitlab", repo = "org/app3", host = "gitlab.com"))
        mappingManager.setCustomBinding("org.gl.cdn", RepoBinding(type = "gitlab", repo = "org/app4", host = "gitlab.com"))
        mappingManager.setCustomBinding("org.gl.lan.same", RepoBinding(type = "gitlab", repo = "team/app5", host = "192.168.1.50"))
        mappingManager.setCustomBinding("org.gl.lan.other", RepoBinding(type = "gitlab", repo = "team/app6", host = "192.168.1.50"))

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val assetUrl = when {
                    url.contains("app1") -> "https://192.168.1.1:8443/app.apk"
                    url.contains("app2") -> "https://router.local/app.apk"
                    url.contains("app3") -> "https://user:pass@gitlab.com/org/app3/app.apk"
                    url.contains("app4") -> "https://cdn.example.org/releases/app4.apk"
                    url.contains("app5") -> "https://192.168.1.50/team/app5/uploads/app5.apk"
                    else -> "https://192.168.1.99/team/app6/uploads/app6.apk"
                }
                val body = """
                    {
                      "name": "v2.0.0",
                      "tag_name": "v2.0.0",
                      "description": "Release",
                      "released_at": "2026-11-15T10:00:00Z",
                      "assets": {
                        "count": 1,
                        "links": [
                          {
                            "name": "app-2.0.0.apk",
                            "url": "$assetUrl",
                            "direct_asset_url": "$assetUrl",
                            "link_type": "package"
                          }
                        ]
                      }
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitLabRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "LanPort", packageName = "org.gl.lanport", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "Local", packageName = "org.gl.local", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "UserInfo", packageName = "org.gl.userinfo", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "Cdn", packageName = "org.gl.cdn", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "LanSame", packageName = "org.gl.lan.same", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "LanOther", packageName = "org.gl.lan.other", version = "1.0.0", versionCode = 10L)
        )

        val result = repo.updates(apps).first()
        val updatedPackages = result.updates.map { it.packageName }.toSet()
        assertEquals(setOf("org.gl.cdn", "org.gl.lan.same"), updatedPackages)
    }

    @Test
    fun testGitHubPreReleaseChannelFilterSkipsBlockedNightlyAndSelectsAllowedBetaFromCachedList() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(true)
        prefs.preReleaseChannels.put(listOf(ReleaseAssetFilter.PreReleaseChannel.BETA))
        prefs.setAppPreReleaseOverride("com.example.nightly", PreReleaseOverride.ALLOW)

        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.beta", RepoBinding(type = "github", repo = "org/shared-app"))
        mappingManager.setCustomBinding("com.example.nightly", RepoBinding(type = "github", repo = "org/shared-app"))

        val requestedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                requestedUrls.add(req.url.toString())
                val body = """
                    [
                      {
                        "tag_name": "v2.1.0-draft.1",
                        "name": "v2.1.0-draft.1",
                        "draft": true,
                        "prerelease": true,
                        "published_at": "2026-12-10T10:00:00Z",
                        "assets": [
                          { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/shared-app/releases/download/v2.1.0-draft.1/app-universal.apk", "size": 1000 }
                        ]
                      },
                      {
                        "tag_name": "v2.0.1-nightly.1",
                        "name": "v2.0.1-nightly.1",
                        "draft": false,
                        "prerelease": true,
                        "published_at": "2026-12-09T10:00:00Z",
                        "assets": [
                          { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/shared-app/releases/download/v2.0.1-nightly.1/app-universal.apk", "size": 1200 }
                        ]
                      },
                      {
                        "tag_name": "v2.0.0-beta.2",
                        "name": "v2.0.0-beta.2",
                        "draft": false,
                        "prerelease": true,
                        "published_at": "2026-12-08T10:00:00Z",
                        "assets": [
                          { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/shared-app/releases/download/v2.0.0-beta.2/app-universal.apk", "size": 1400 }
                        ]
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("ETag", "\"etag-pre-list\"")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "BetaUser", packageName = "com.example.beta", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "NightlyUser", packageName = "com.example.nightly", version = "1.0.0", versionCode = 10L)
        )

        val result = repo.updates(apps).first()
        assertEquals(0, result.failedRequests)
        assertTrue(
            "Expected per_page=20 on pre-release endpoint, got $requestedUrls",
            requestedUrls.any { it.contains("/repos/org/shared-app/releases?per_page=20") }
        )
        val betaUpdate = result.updates.firstOrNull { it.packageName == "com.example.beta" }
        assertNotNull("Beta user should receive beta release from position 2", betaUpdate)
        assertEquals("2.0.0-beta.2", betaUpdate?.version)

        val nightlyUpdate = result.updates.firstOrNull { it.packageName == "com.example.nightly" }
        assertNotNull("Override ALLOW user should receive nightly release", nightlyUpdate)
        assertEquals("2.0.1-nightly.1", nightlyUpdate?.version)
    }

    @Test
    fun testGitHubPreReleaseAssetFilterFallsBackToOlderMatchingRelease() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.setAppPreReleaseOverride("com.example.k9", PreReleaseOverride.ALLOW)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding(
            "com.example.k9",
            RepoBinding(type = "github", repo = "org/mail-suite", assetFilter = "k9mail")
        )

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val body = """
                    [
                      {
                        "tag_name": "v9.0.0-beta.1",
                        "name": "Thunderbird 9.0.0-beta.1",
                        "draft": false,
                        "prerelease": true,
                        "published_at": "2026-12-10T10:00:00Z",
                        "assets": [
                          { "name": "thunderbird-9.0.0-beta.1-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v9.0.0-beta.1/thunderbird-9.0.0-beta.1-universal.apk", "size": 5000 }
                        ]
                      },
                      {
                        "tag_name": "v8.5.0-beta.2",
                        "name": "K-9 Mail 8.5.0-beta.2",
                        "draft": false,
                        "prerelease": true,
                        "published_at": "2026-12-09T10:00:00Z",
                        "assets": [
                          { "name": "k9mail-8.5.0-beta.2-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v8.5.0-beta.2/k9mail-8.5.0-beta.2-universal.apk", "size": 4500 }
                        ]
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "K-9 Mail", packageName = "com.example.k9", version = "8.0.0", versionCode = 80L)
        )

        val result = repo.updates(apps).first()
        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("8.5.0-beta.2", result.updates.first().version)
        val link = result.updates.first().link as Link.Url
        assertTrue(link.link.contains("k9mail-8.5.0-beta.2-universal.apk"))
    }

    @Test
    fun testGitHubRateLimit403And429WithCachedEntryTriggersAtomFallbackAndPreservesHealthError() = runBlocking {
        for (statusCode in listOf(403, 429)) {
            SourceHealthTracker.clear()
            val cacheDir = Files.createTempDirectory("gh_rate_limit_$statusCode").toFile()
            try {
                // Pre-seed stale ETag cache (> WARM_CACHE_WINDOW_MS old)
                val staleTimestamp = System.currentTimeMillis() - 120_000L
                val seedJson = """
                    {
                      "org/app": {
                        "etag": "\"etag-stale\"",
                        "timestamp": $staleTimestamp,
                        "release": {
                          "tag_name": "v1.0.0",
                          "name": "v1.0.0",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            { "name": "app-1.0.0.apk", "browser_download_url": "https://github.com/org/app/releases/download/v1.0.0/app-1.0.0.apk", "size": 1024 }
                          ]
                        }
                      }
                    }
                """.trimIndent()
                File(cacheDir, "github_etag_cache.json").writeText(seedJson, Charsets.UTF_8)

                val prefs = Prefs(InMemoryPrefsBackend())
                val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
                mappingManager.setCustomBinding("com.example.app", RepoBinding(type = "github", repo = "org/app"))

                // Case 1: API returns 403/429, Atom fallback succeeds with v2.0.0
                var atomRequests = 0
                val atomSuccessClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        val url = req.url.toString()
                        when {
                            url.startsWith("https://api.github.com/") -> Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(statusCode)
                                .message("Rate Limited")
                                .header("x-ratelimit-remaining", "0")
                                .header("x-ratelimit-limit", "60")
                                .header("x-ratelimit-reset", ((System.currentTimeMillis() / 1000L) + 300L).toString())
                                .body("{\"message\":\"API rate limit exceeded\"}".toResponseBody("application/json".toMediaType()))
                                .build()
                            url.endsWith("/releases.atom") -> {
                                atomRequests++
                                val atomXml = """
                                    <?xml version="1.0" encoding="UTF-8"?>
                                    <feed xmlns="http://www.w3.org/2005/Atom">
                                      <entry>
                                        <id>tag:github.com,2008:Repository/1/v2.0.0</id>
                                        <link rel="alternate" href="https://github.com/org/app/releases/tag/v2.0.0"/>
                                        <title>v2.0.0</title>
                                        <updated>2026-12-10T10:00:00Z</updated>
                                      </entry>
                                    </feed>
                                """.trimIndent()
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body(atomXml.toResponseBody("application/atom+xml".toMediaType()))
                                    .build()
                            }
                            url.contains("/releases/expanded_assets/v2.0.0") -> {
                                val html = """
                                    <html><body>
                                      <a href="/org/app/releases/download/v2.0.0/app-2.0.0-universal.apk">app-2.0.0-universal.apk</a>
                                    </body></html>
                                """.trimIndent()
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body(html.toResponseBody("text/html".toMediaType()))
                                    .build()
                            }
                            else -> Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(404)
                                .message("Not Found")
                                .body("".toResponseBody("text/plain".toMediaType()))
                                .build()
                        }
                    }
                    .build()

                val repoWithAtom = GitHubRepository(
                    context = null,
                    okHttpClient = atomSuccessClient,
                    gson = gson,
                    prefs = prefs,
                    repoMappingManager = mappingManager,
                    cacheDirectory = cacheDir
                )
                val app = AppInstalled(name = "App", packageName = "com.example.app", version = "1.0.0", versionCode = 10L)
                val atomResult = repoWithAtom.updates(listOf(app)).first()
                assertEquals("Atom fallback should be triggered on HTTP $statusCode", 1, atomRequests)
                assertEquals(0, atomResult.failedRequests)
                assertEquals(1, atomResult.updates.size)
                assertEquals("2.0.0", atomResult.updates.first().version)

                // Case 2: API returns 403/429 and Atom fallback also fails -> failedRequests > 0 & hasRecentError == true
                SourceHealthTracker.clear()
                var failAtomRequests = 0
                val atomFailClient = OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val req = chain.request()
                        val url = req.url.toString()
                        if (url.endsWith("/releases.atom")) failAtomRequests++
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(statusCode)
                            .message("Rate Limited")
                            .header("x-ratelimit-remaining", "0")
                            .header("x-ratelimit-limit", "60")
                            .header("x-ratelimit-reset", ((System.currentTimeMillis() / 1000L) + 300L).toString())
                            .body("{\"message\":\"API rate limit exceeded\"}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    .build()

                val repoWithFailedAtom = GitHubRepository(
                    context = null,
                    okHttpClient = atomFailClient,
                    gson = gson,
                    prefs = prefs,
                    repoMappingManager = mappingManager,
                    cacheDirectory = cacheDir
                )
                // Direct fetchLatestRelease must throw IOException instead of returning stale cache
                var threwRateLimit = false
                try {
                    repoWithFailedAtom.fetchLatestRelease("org/app")
                } catch (e: IOException) {
                    threwRateLimit = e.message?.contains("rate limit", ignoreCase = true) == true
                }
                assertTrue("fetchLatestRelease must throw rate-limit IOException on HTTP $statusCode", threwRateLimit)

                val failResult = repoWithFailedAtom.updates(listOf(app)).first()
                assertEquals(1, failAtomRequests)
                assertTrue("failedRequests must be > 0 when Atom fallback fails", failResult.failedRequests > 0)
                recordSourceHealthOutcome(GitHubSource.name, failResult, elapsedMs = 50L)
                val health = SourceHealthTracker.snapshot().firstOrNull { it.sourceName == GitHubSource.name }
                assertNotNull(health)
                assertTrue("SourceHealthTracker.hasRecentError must remain true", health!!.hasRecentError)
            } finally {
                cacheDir.deleteRecursively()
            }
        }
    }

    @Test
    fun testGitHubGraphQlSeparatesNoStableReleaseFromNotFoundSoMixedPreReleaseOverrideWorks() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.githubToken.put("ghp_test_token_mixed")
        prefs.setAppPreReleaseOverride("com.example.pre", PreReleaseOverride.ALLOW)

        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.stable", RepoBinding(type = "github", repo = "org/shared-pre-only"))
        mappingManager.setCustomBinding("com.example.pre", RepoBinding(type = "github", repo = "org/shared-pre-only"))

        var graphQlRequests = 0
        var restLatestRequests = 0
        var restPreListRequests = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url == "https://api.github.com/graphql" -> {
                        graphQlRequests++
                        val body = """
                            {
                              "data": {
                                "r0": {
                                  "latestRelease": null
                                }
                              }
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    url.contains("/releases/latest") -> {
                        restLatestRequests++
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    url.contains("/releases?per_page=20") -> {
                        restPreListRequests++
                        val body = """
                            [
                              {
                                "tag_name": "v2.0.0-beta.1",
                                "name": "v2.0.0-beta.1",
                                "draft": false,
                                "prerelease": true,
                                "published_at": "2026-12-10T10:00:00Z",
                                "assets": [
                                  { "name": "shared-universal.apk", "browser_download_url": "https://github.com/org/shared-pre-only/releases/download/v2.0.0-beta.1/shared-universal.apk", "size": 3000 }
                                ]
                              }
                            ]
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "StableApp", packageName = "com.example.stable", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "PreApp", packageName = "com.example.pre", version = "1.0.0", versionCode = 10L)
        )

        val result = repo.updates(apps).first()
        assertEquals(1, graphQlRequests)
        assertEquals("Stable app should be skipped via noStableReleaseSlugs", 0, restLatestRequests)
        assertEquals("Pre-release override app must still fetch pre-release list", 1, restPreListRequests)
        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("com.example.pre", result.updates.first().packageName)
        assertEquals("2.0.0-beta.1", result.updates.first().version)
    }

    @Test
    fun testGitHubGraphQlExtractsDigestPreservesEtagAndFallsBackOnDigestSchemaError() = runBlocking {
        SourceHealthTracker.clear()
        val cacheDir = Files.createTempDirectory("gh_graphql_digest_etag").toFile()
        try {
            val expectedHex = "a".repeat(64)
            val staleTimestamp = System.currentTimeMillis() - 120_000L
            // Pre-seed cache: app-same keeps v2.0.0 (ETag must be preserved), app-new moves from v1.0.0 -> v2.0.0 (ETag must clear)
            val seedJson = """
                {
                  "org/app-same": {
                    "etag": "\"etag-keep-me\"",
                    "timestamp": $staleTimestamp,
                    "release": {
                      "tag_name": "v2.0.0",
                      "name": "v2.0.0",
                      "draft": false,
                      "prerelease": false,
                      "assets": []
                    }
                  },
                  "org/app-new": {
                    "etag": "\"etag-old-tag\"",
                    "timestamp": $staleTimestamp,
                    "release": {
                      "tag_name": "v1.0.0",
                      "name": "v1.0.0",
                      "draft": false,
                      "prerelease": false,
                      "assets": []
                    }
                  }
                }
            """.trimIndent()
            File(cacheDir, "github_etag_cache.json").writeText(seedJson, Charsets.UTF_8)

            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.githubToken.put("ghp_test_token_digest")
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("com.example.same", RepoBinding(type = "github", repo = "org/app-same"))
            mappingManager.setCustomBinding("com.example.new", RepoBinding(type = "github", repo = "org/app-new"))

            var capturedQuery = ""
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val buf = Buffer()
                    req.body?.writeTo(buf)
                    capturedQuery = buf.readUtf8()
                    val body = """
                        {
                          "data": {
                            "r0": {
                              "latestRelease": {
                                "tagName": "v2.0.0",
                                "name": "v2.0.0",
                                "description": "Same tag with digest",
                                "isDraft": false,
                                "isPrerelease": false,
                                "publishedAt": "2026-12-10T10:00:00Z",
                                "releaseAssets": {
                                  "nodes": [
                                    {
                                      "name": "app-same-universal.apk",
                                      "downloadUrl": "https://github.com/org/app-same/releases/download/v2.0.0/app-same-universal.apk",
                                      "size": 2048,
                                      "digest": "sha256:$expectedHex"
                                    }
                                  ]
                                }
                              }
                            },
                            "r1": {
                              "latestRelease": {
                                "tagName": "v2.0.0",
                                "name": "v2.0.0",
                                "description": "New tag",
                                "isDraft": false,
                                "isPrerelease": false,
                                "publishedAt": "2026-12-10T11:00:00Z",
                                "releaseAssets": {
                                  "nodes": [
                                    {
                                      "name": "app-new-universal.apk",
                                      "downloadUrl": "https://github.com/org/app-new/releases/download/v2.0.0/app-new-universal.apk",
                                      "size": 4096,
                                      "digest": "sha256:$expectedHex"
                                    }
                                  ]
                                }
                              }
                            }
                          }
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build()

            val repo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager,
                cacheDirectory = cacheDir
            )

            val apps = listOf(
                AppInstalled(name = "Same", packageName = "com.example.same", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "New", packageName = "com.example.new", version = "1.0.0", versionCode = 10L)
            )

            val result = repo.updates(apps).first()
            assertTrue("GraphQL query must select digest field", capturedQuery.contains("digest"))
            assertEquals(0, result.failedRequests)
            assertEquals(2, result.updates.size)
            val sameLink = result.updates.first { it.packageName == "com.example.same" }.link as Link.Url
            assertEquals(expectedHex, sameLink.expectedSha256)

            // Verify persisted cache preserved ETag for matching tag_name and cleared ETag for changed tag_name
            val persisted = JsonParser.parseString(File(cacheDir, "github_etag_cache.json").readText(Charsets.UTF_8)).asJsonObject
            assertEquals("\"etag-keep-me\"", persisted.getAsJsonObject("org/app-same").get("etag").asString)
            val newTagEtag = persisted.getAsJsonObject("org/app-new").get("etag")
            assertTrue("ETag should be null/absent when tag_name changed", newTagEtag == null || newTagEtag.isJsonNull)

            // Schema error for 'digest' falls back to REST cleanly
            var restFallbackCalls = 0
            val schemaErrorClient = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.url.toString() == "https://api.github.com/graphql") {
                        val errBody = """
                            {
                              "errors": [
                                {
                                  "extensions": { "code": "undefinedField", "typeName": "ReleaseAsset", "fieldName": "digest" },
                                  "message": "Field 'digest' doesn't exist on type 'ReleaseAsset'"
                                }
                              ]
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(errBody.toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        restFallbackCalls++
                        val restBody = """
                            {
                              "tag_name": "v2.5.0",
                              "name": "v2.5.0",
                              "draft": false,
                              "prerelease": false,
                              "assets": [
                                { "name": "app-same-universal.apk", "browser_download_url": "https://github.com/org/app-same/releases/download/v2.5.0/app-same-universal.apk", "size": 2048 }
                              ]
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(restBody.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                }
                .build()

            val fallbackRepo = GitHubRepository(
                context = null,
                okHttpClient = schemaErrorClient,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager
            )
            val fallbackResult = fallbackRepo.updates(
                listOf(AppInstalled(name = "Same", packageName = "com.example.same", version = "1.0.0", versionCode = 10L))
            ).first()
            assertEquals(1, restFallbackCalls)
            assertEquals(0, fallbackResult.failedRequests)
            assertEquals("2.5.0", fallbackResult.updates.first().version)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun testGitHubGraphQlRateLimitAbortsRemainingChunksAndRecordsCooldown() = runBlocking {
        for (mode in listOf("HTTP_403", "HTTP_429", "GRAPHQL_RATE_LIMITED")) {
            SourceHealthTracker.clear()
            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.githubToken.put("ghp_test_token_ratelimit")
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)

            // 25 repos -> would require 2 GraphQL chunks (GRAPHQL_BATCH_SIZE = 20)
            val apps = (1..25).map { idx ->
                val pkg = "com.example.batch$idx"
                mappingManager.setCustomBinding(pkg, RepoBinding(type = "github", repo = "org/repo-$idx"))
                AppInstalled(name = "Batch$idx", packageName = pkg, version = "1.0.0", versionCode = 10L)
            }

            var graphQlCalls = 0
            val resetEpochSeconds = (System.currentTimeMillis() / 1000L) + 600L
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.url.toString() == "https://api.github.com/graphql") {
                        graphQlCalls++
                        when (mode) {
                            "HTTP_403", "HTTP_429" -> Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(if (mode == "HTTP_403") 403 else 429)
                                .message("Rate Limited")
                                .header("x-ratelimit-remaining", "0")
                                .header("x-ratelimit-limit", "5000")
                                .header("x-ratelimit-reset", resetEpochSeconds.toString())
                                .body("{\"message\":\"API rate limit exceeded\"}".toResponseBody("application/json".toMediaType()))
                                .build()
                            else -> {
                                val body = """
                                    {
                                      "errors": [
                                        { "type": "RATE_LIMITED", "message": "API rate limit already exceeded for user ID." }
                                      ]
                                    }
                                """.trimIndent()
                                Response.Builder()
                                    .request(req)
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .header("x-ratelimit-remaining", "0")
                                    .header("x-ratelimit-limit", "5000")
                                    .header("x-ratelimit-reset", resetEpochSeconds.toString())
                                    .body(body.toResponseBody("application/json".toMediaType()))
                                    .build()
                            }
                        }
                    } else {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("{}".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                }
                .build()

            val repo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager
            )

            repo.updates(apps).first()
            assertEquals("Second GraphQL chunk must be aborted after $mode", 1, graphQlCalls)
            val health = SourceHealthTracker.snapshot().firstOrNull { it.sourceName == GitHubSource.name }
            assertNotNull(health)
            assertTrue("SourceHealthTracker should have recent error for $mode", health!!.hasRecentError)
            assertTrue("SourceHealthTracker should record active cooldown for $mode", health.isCooldownActive())
        }
    }

    @Test
    fun testGitHubPersistentCacheLoadsLegacyFormatWithoutReleasesListSafely() = runBlocking {
        SourceHealthTracker.clear()
        val cacheDir = Files.createTempDirectory("gh_legacy_cache").toFile()
        try {
            val freshTimestamp = System.currentTimeMillis()
            val legacyJson = """
                {
                  "org/legacy-app#pre": {
                    "etag": "\"etag-legacy\"",
                    "timestamp": $freshTimestamp,
                    "release": {
                      "tag_name": "v3.0.0-beta.1",
                      "name": "v3.0.0-beta.1",
                      "draft": false,
                      "prerelease": true,
                      "assets": [
                        { "name": "legacy-universal.apk", "browser_download_url": "https://github.com/org/legacy-app/releases/download/v3.0.0-beta.1/legacy-universal.apk", "size": 2048 }
                      ]
                    }
                  }
                }
            """.trimIndent()
            File(cacheDir, "github_etag_cache.json").writeText(legacyJson, Charsets.UTF_8)

            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.setAppPreReleaseOverride("com.example.legacy", PreReleaseOverride.ALLOW)
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("com.example.legacy", RepoBinding(type = "github", repo = "org/legacy-app"))

            var networkCalls = 0
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    networkCalls++
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(500)
                        .message("Should not be called")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
                .build()

            val repo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager,
                cacheDirectory = cacheDir
            )

            val apps = listOf(
                AppInstalled(name = "Legacy", packageName = "com.example.legacy", version = "2.0.0", versionCode = 20L)
            )
            val result = repo.updates(apps).first()
            assertEquals(0, networkCalls)
            assertEquals(0, result.failedRequests)
            assertEquals(1, result.updates.size)
            assertEquals("3.0.0-beta.1", result.updates.first().version)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun testDualAbiApkAcceptedOnArm64AndSingleAbiPreferredOverDualAbi() {
        val dualOnly = listOf(
            GitHubAssetDto(
                name = "app-armeabi-v7a-arm64-v8a.apk",
                browser_download_url = "https://example.com/dual.apk",
                size = 20000
            )
        )
        val selectedDual = ReleaseAssetFilter.findBestApk(
            assets = dualOnly,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(selectedDual)
        assertEquals("app-armeabi-v7a-arm64-v8a.apk", selectedDual?.name)

        // Pure single-ABI primary (100) must beat dual-ABI containing primary (90)
        val singleAndDual = listOf(
            GitHubAssetDto(
                name = "app-armeabi-v7a-arm64-v8a.apk",
                browser_download_url = "https://example.com/dual.apk",
                size = 20000
            ),
            GitHubAssetDto(
                name = "app-arm64-v8a.apk",
                browser_download_url = "https://example.com/arm64.apk",
                size = 18000
            ),
            GitHubAssetDto(
                name = "app-universal.apk",
                browser_download_url = "https://example.com/universal.apk",
                size = 25000
            )
        )
        val preferredSingle = ReleaseAssetFilter.findBestApk(
            assets = singleAndDual,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertEquals("app-arm64-v8a.apk", preferredSingle?.name)

        // Dual-ABI containing primary (90) must beat secondary ABI (80) and universal (60)
        val dualVsSecondary = listOf(
            GitHubAssetDto(
                name = "app-universal.apk",
                browser_download_url = "https://example.com/universal.apk",
                size = 25000
            ),
            GitHubAssetDto(
                name = "app-armeabi-v7a.apk",
                browser_download_url = "https://example.com/armv7.apk",
                size = 16000
            ),
            GitHubAssetDto(
                name = "app-armeabi-v7a-arm64-v8a.apk",
                browser_download_url = "https://example.com/dual.apk",
                size = 20000
            )
        )
        val preferredDual = ReleaseAssetFilter.findBestApk(
            assets = dualVsSecondary,
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals("app-armeabi-v7a-arm64-v8a.apk", preferredDual?.name)
    }

    @Test
    fun testAbiAliasesRecognizeX86Dash64AndArmShorthandsWithoutFalseX86Match() {
        val x86Dash64 = listOf(
            GitHubAssetDto(
                name = "app-x86-64.apk",
                browser_download_url = "https://example.com/x86-64.apk",
                size = 16000
            )
        )
        // Must be recognized as x86_64, NOT x86
        assertEquals(
            "app-x86-64.apk",
            ReleaseAssetFilter.findBestApk(x86Dash64, { it.name }, supportedAbis = arrayOf("x86_64"))?.name
        )
        assertNull(
            ReleaseAssetFilter.findBestApk(x86Dash64, { it.name }, supportedAbis = arrayOf("x86"))
        )

        // arm64-v8a aliases: v8a and arm64_v8a
        val v8a = listOf(GitHubAssetDto(name = "app-v8a.apk", browser_download_url = "https://example.com/v8a.apk"))
        val arm64Underscore = listOf(GitHubAssetDto(name = "app-arm64_v8a.apk", browser_download_url = "https://example.com/arm64_v8a.apk"))
        assertEquals(
            "app-v8a.apk",
            ReleaseAssetFilter.findBestApk(v8a, { it.name }, supportedAbis = arrayOf("arm64-v8a"))?.name
        )
        assertEquals(
            "app-arm64_v8a.apk",
            ReleaseAssetFilter.findBestApk(arm64Underscore, { it.name }, supportedAbis = arrayOf("arm64-v8a"))?.name
        )
        assertNull(
            ReleaseAssetFilter.findBestApk(v8a, { it.name }, supportedAbis = arrayOf("armeabi-v7a"))
        )

        // armeabi-v7a aliases: v7a and arm32
        val v7a = listOf(GitHubAssetDto(name = "app-v7a.apk", browser_download_url = "https://example.com/v7a.apk"))
        val arm32 = listOf(GitHubAssetDto(name = "app-arm32.apk", browser_download_url = "https://example.com/arm32.apk"))
        assertEquals(
            "app-v7a.apk",
            ReleaseAssetFilter.findBestApk(v7a, { it.name }, supportedAbis = arrayOf("armeabi-v7a"))?.name
        )
        assertEquals(
            "app-arm32.apk",
            ReleaseAssetFilter.findBestApk(arm32, { it.name }, supportedAbis = arrayOf("armeabi-v7a"))?.name
        )
        assertNull(
            ReleaseAssetFilter.findBestApk(arm32, { it.name }, supportedAbis = arrayOf("arm64-v8a"))
        )
    }

    @Test
    fun testFindBestApkExcludesUnsignedUnalignedAndDebugVariantsWithoutBlockingRegularReleases() {
        fun asset(name: String) = GitHubAssetDto(
            name = name,
            browser_download_url = "https://example.com/$name",
            size = 16000
        )

        val excludedNames = listOf(
            "app-arm64-v8a-unsigned.apk",
            "app_arm64-v8a_unsigned.apk",
            "app-unsigned-arm64-v8a.apk",
            "app_unsigned_arm64-v8a.apk",
            "app-arm64-v8a_unaligned.apk",
            "app-arm64-v8a-unaligned.apk",
            "app_debug_arm64-v8a.apk",
            "app.debug.arm64-v8a.apk",
            "app-debug-arm64-v8a.apk",
            "app-arm64-v8a-debug.apk",
            "app-arm64-v8a_debug.apk"
        )

        for (excluded in excludedNames) {
            assertNull(
                "Expected '$excluded' to be excluded when alone",
                ReleaseAssetFilter.findBestApk(
                    assets = listOf(asset(excluded)),
                    getFilename = { it.name },
                    supportedAbis = arrayOf("arm64-v8a")
                )
            )
            // Even when the excluded variant matches primary ABI (score 100), universal release must win
            val fallback = ReleaseAssetFilter.findBestApk(
                assets = listOf(asset(excluded), asset("app-universal.apk")),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a")
            )
            assertEquals(
                "Expected 'app-universal.apk' to be selected over excluded '$excluded'",
                "app-universal.apk",
                fallback?.name
            )
        }

        // Regular release filenames must not be blocked
        val regularNames = listOf(
            "app-signed-release.apk",
            "app-universal.apk",
            "debuggable-arm64-v8a.apk",
            "ApkUp-v1.47.0-beta.1-build238.apk"
        )
        for (regular in regularNames) {
            assertFalse(
                "Expected isExcludedApkFilename('$regular') to be false",
                ReleaseAssetFilter.isExcludedApkFilename(regular)
            )
            val selected = ReleaseAssetFilter.findBestApk(
                assets = listOf(asset(regular)),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a")
            )
            assertEquals("Expected regular release '$regular' not to be blocked", regular, selected?.name)
        }
    }

    @Test
    fun testFindBestApkRecognizesPlusSpaceParenthesesAndBracketAbiDelimiters() {
        fun asset(name: String) = GitHubAssetDto(
            name = name,
            browser_download_url = "https://example.com/$name",
            size = 16000
        )

        val compatibleArm64Names = listOf(
            "app-1.0-arm64-v8a+armeabi-v7a.apk",
            "app (arm64-v8a).apk",
            "app [arm64-v8a].apk",
            "app arm64-v8a.apk"
        )
        for (name in compatibleArm64Names) {
            val selected = ReleaseAssetFilter.findBestApk(
                assets = listOf(asset("app-universal.apk"), asset(name)),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a")
            )
            assertEquals(
                "Expected '$name' to beat universal on arm64-v8a device",
                name,
                selected?.name
            )
        }

        // Single primary ABI (100) > multi-ABI with primary (90) > secondary ABI (80) > universal (60)
        val multiVsSecondary = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-universal.apk"),
                asset("app-1.0-armeabi-v7a.apk"),
                asset("app-1.0-arm64-v8a+armeabi-v7a.apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals("app-1.0-arm64-v8a+armeabi-v7a.apk", multiVsSecondary?.name)

        val singleVsMulti = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-1.0-arm64-v8a+armeabi-v7a.apk"),
                asset("app (arm64-v8a).apk")
            ),
            getFilename = { it.name },
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals("app (arm64-v8a).apk", singleVsMulti?.name)

        // Incompatible multi-ABI and delimited x86/x86_64 APKs must return null on arm64-v8a-only device
        val incompatibleNames = listOf(
            "app-x86+x86_64.apk",
            "app-1.0-x86+x86_64.apk",
            "app (x86_64).apk",
            "app [x86_64].apk",
            "app x86_64.apk"
        )
        for (name in incompatibleNames) {
            assertNull(
                "Expected incompatible '$name' to be rejected on arm64-v8a-only device",
                ReleaseAssetFilter.findBestApk(
                    assets = listOf(asset(name)),
                    getFilename = { it.name },
                    supportedAbis = arrayOf("arm64-v8a")
                )
            )
        }
    }

    @Test
    fun testFindBestApkExcludesInfixAndDelimitedUnalignedAndHandlesEmptySupportedAbis() {
        fun asset(name: String) = GitHubAssetDto(
            name = name,
            browser_download_url = "https://example.com/$name",
            size = 16000
        )

        val unalignedVariants = listOf(
            "app-unaligned-arm64-v8a.apk",
            "app-1.0-unaligned-release.apk",
            "app (unaligned).apk",
            "app [unaligned].apk",
            "app unaligned.apk",
            "app+unaligned+arm64-v8a.apk"
        )
        for (variant in unalignedVariants) {
            assertTrue(
                "Expected isExcludedApkFilename('$variant') to be true",
                ReleaseAssetFilter.isExcludedApkFilename(variant)
            )
            assertNull(
                "Expected '$variant' to be excluded when alone",
                ReleaseAssetFilter.findBestApk(
                    assets = listOf(asset(variant)),
                    getFilename = { it.name },
                    supportedAbis = arrayOf("arm64-v8a")
                )
            )
            val fallback = ReleaseAssetFilter.findBestApk(
                assets = listOf(asset(variant), asset("app-universal.apk")),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a")
            )
            assertEquals("app-universal.apk", fallback?.name)
        }

        // Empty supportedAbis (e.g., JVM unit tests where Build.SUPPORTED_ABIS is null) must not reject ABI-tagged APKs
        val onlyArm64 = ReleaseAssetFilter.findBestApk(
            assets = listOf(asset("app-arm64-v8a.apk")),
            getFilename = { it.name },
            supportedAbis = emptyArray()
        )
        assertEquals("app-arm64-v8a.apk", onlyArm64?.name)

        // When supportedAbis is empty and universal is available, universal wins over ABI-specific while excluded APKs stay blocked
        val universalPreferred = ReleaseAssetFilter.findBestApk(
            assets = listOf(
                asset("app-unaligned-arm64-v8a.apk"),
                asset("app-x86_64.apk"),
                asset("app-universal.apk")
            ),
            getFilename = { it.name },
            supportedAbis = emptyArray()
        )
        assertEquals("app-universal.apk", universalPreferred?.name)
    }

    @Test
    fun testAbiAliasesRecognizeArmv8Armv8aAndArm64V8AcrossDeviceAbis() {
        fun asset(name: String) = GitHubAssetDto(
            name = name,
            browser_download_url = "https://example.com/$name",
            size = 16000
        )

        val arm64Variants = listOf(
            "app-armv8-release.apk",
            "app-armv8a.apk",
            "app-arm64-v8-release.apk"
        )

        for (variant in arm64Variants) {
            val single = listOf(asset(variant))
            // 64-bit ARM device accepts
            assertEquals(
                variant,
                ReleaseAssetFilter.findBestApk(single, { it.name }, supportedAbis = arrayOf("arm64-v8a"))?.name
            )
            // 32-bit ARM device rejects
            assertNull(
                "Expected '$variant' to be rejected on armeabi-v7a",
                ReleaseAssetFilter.findBestApk(single, { it.name }, supportedAbis = arrayOf("armeabi-v7a"))
            )
            // x86_64 device rejects
            assertNull(
                "Expected '$variant' to be rejected on x86_64",
                ReleaseAssetFilter.findBestApk(single, { it.name }, supportedAbis = arrayOf("x86_64"))
            )
            // Dual-ABI device prefers 64-bit alias over armv7 and universal
            val dualSelection = ReleaseAssetFilter.findBestApk(
                assets = listOf(
                    asset("app-universal.apk"),
                    asset("app-armv7-release.apk"),
                    asset(variant)
                ),
                getFilename = { it.name },
                supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a")
            )
            assertEquals(
                "Expected '$variant' to beat armv7 and universal on dual-ABI device",
                variant,
                dualSelection?.name
            )
        }
    }

    @Test
    fun testGitLabExtractBestApkLinkResolvesHumanReadableNamesAndFallsBackToSameHostMarkdown() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val repo = GitLabRepository(
            context = null,
            okHttpClient = OkHttpClient(),
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // Human-readable link name without .apk suffix -> resolved from direct_asset_url (before ? and #)
        val humanNamedRelease = GitLabReleaseDto(
            tag_name = "v2.0.0",
            assets = GitLabAssetsDto(
                count = 2,
                links = listOf(
                    GitLabLinkDto(
                        name = "Download APK (x86)",
                        url = "https://gitlab.com/org/app/uploads/app-x86.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/app-x86.apk"
                    ),
                    GitLabLinkDto(
                        name = "Download APK (64-bit)",
                        url = "https://gitlab.com/org/app/releases/download",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/app-arm64-v8a.apk?inline=false#top"
                    )
                )
            )
        )
        val selected = repo.extractBestApkLink(
            release = humanNamedRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(selected)
        assertEquals("Download APK (64-bit)", selected?.name)
        assertEquals(
            "https://gitlab.com/org/app/uploads/app-arm64-v8a.apk?inline=false#top",
            selected?.direct_asset_url
        )

        // Incompatible safeLinks (only x86) -> must fall back to same-host Markdown link and reject foreign host
        val markdownFallbackRelease = GitLabReleaseDto(
            tag_name = "v2.1.0",
            description = """
                Downloads:
                - Mirror (untrusted): https://evil.example.org/files/app-arm64-v8a.apk
                - Official: https://gitlab.com/org/app/uploads/app-arm64-v8a.apk
            """.trimIndent(),
            assets = GitLabAssetsDto(
                count = 1,
                links = listOf(
                    GitLabLinkDto(
                        name = "Download x86 APK",
                        url = "https://gitlab.com/org/app/uploads/app-x86.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/app-x86.apk"
                    )
                )
            )
        )
        val fallbackSelected = repo.extractBestApkLink(
            release = markdownFallbackRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(fallbackSelected)
        assertEquals("https://gitlab.com/org/app/uploads/app-arm64-v8a.apk", fallbackSelected?.direct_asset_url)

        // Cross-host-only Markdown link must still be rejected (HIGH-05)
        val foreignOnlyRelease = GitLabReleaseDto(
            tag_name = "v2.1.0",
            description = "Download: https://evil.example.org/files/app-arm64-v8a.apk",
            assets = GitLabAssetsDto(
                count = 1,
                links = listOf(
                    GitLabLinkDto(
                        name = "app-x86.apk",
                        url = "https://gitlab.com/org/app/uploads/app-x86.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/app-x86.apk"
                    )
                )
            )
        )
        assertNull(
            repo.extractBestApkLink(
                release = foreignOnlyRelease,
                expectedHost = "gitlab.com",
                supportedAbis = arrayOf("arm64-v8a")
            )
        )
    }

    @Test
    fun testGitLabExtractBestApkLinkPreFiltersUnsafeSafeLinksAndFallsBackToMarkdown() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val repo = GitLabRepository(
            context = null,
            okHttpClient = OkHttpClient(),
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // Mixed unsafe higher-priority ABI links and a safe universal link -> unsafe links must be pre-filtered out
        val mixedLinksRelease = GitLabReleaseDto(
            tag_name = "v2.2.0",
            assets = GitLabAssetsDto(
                count = 6,
                links = listOf(
                    GitLabLinkDto(
                        name = "app-arm64-v8a.apk",
                        url = "http://gitlab.com/org/app/uploads/http/app-arm64-v8a.apk",
                        direct_asset_url = "http://gitlab.com/org/app/uploads/http/app-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "app-arm64-v8a-userinfo.apk",
                        url = "https://user:pass@gitlab.com/org/app/uploads/app-arm64-v8a.apk",
                        direct_asset_url = "https://user:pass@gitlab.com/org/app/uploads/app-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "app-arm64-v8a-port.apk",
                        url = "https://gitlab.com:8443/org/app/uploads/app-arm64-v8a.apk",
                        direct_asset_url = "https://gitlab.com:8443/org/app/uploads/app-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "app-arm64-v8a-lan.apk",
                        url = "https://192.168.1.50/org/app/uploads/app-arm64-v8a.apk",
                        direct_asset_url = "https://192.168.1.50/org/app/uploads/app-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "app-arm64-v8a-traversal.apk",
                        url = "https://gitlab.com/org/app/uploads/../../evil-arm64-v8a.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/../../evil-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "app-universal.apk",
                        url = "https://gitlab.com/org/app/uploads/safe/app-universal.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/safe/app-universal.apk"
                    )
                )
            )
        )
        val safeSelected = repo.extractBestApkLink(
            release = mixedLinksRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a"),
            repoPath = "org/app"
        )
        assertNotNull(safeSelected)
        assertEquals("app-universal.apk", safeSelected?.name)
        assertEquals(
            "https://gitlab.com/org/app/uploads/safe/app-universal.apk",
            safeSelected?.direct_asset_url
        )

        // All safeLinks unsafe -> must fall back to safe same-host Markdown link
        val unsafeLinksWithMarkdownRelease = GitLabReleaseDto(
            tag_name = "v2.3.0",
            description = "Safe download: [app-arm64-v8a.apk](https://gitlab.com/org/app/uploads/hash/app-arm64-v8a.apk)",
            assets = GitLabAssetsDto(
                count = 2,
                links = listOf(
                    GitLabLinkDto(
                        name = "app-arm64-v8a.apk",
                        url = "http://gitlab.com/org/app/uploads/insecure/app-arm64-v8a.apk",
                        direct_asset_url = ""
                    ),
                    GitLabLinkDto(
                        name = "app-universal.apk",
                        url = "https://gitlab.com:9443/org/app/uploads/badport/app-universal.apk",
                        direct_asset_url = "https://gitlab.com:9443/org/app/uploads/badport/app-universal.apk"
                    )
                )
            )
        )
        val markdownFallback = repo.extractBestApkLink(
            release = unsafeLinksWithMarkdownRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a"),
            repoPath = "org/app"
        )
        assertNotNull(markdownFallback)
        assertEquals(
            "https://gitlab.com/org/app/uploads/hash/app-arm64-v8a.apk",
            markdownFallback?.direct_asset_url
        )

        // LAN host links and Markdown uploads must respect allowLanHost parameter
        val lanRelease = GitLabReleaseDto(
            tag_name = "v2.4.0",
            description = "Fallback: [app-arm64-v8a.apk](/uploads/abc123/app-arm64-v8a.apk)",
            assets = GitLabAssetsDto(
                count = 1,
                links = listOf(
                    GitLabLinkDto(
                        name = "app-arm64-v8a.apk",
                        url = "https://192.168.1.50:8443/org/app/uploads/app-arm64-v8a.apk",
                        direct_asset_url = "https://192.168.1.50:8443/org/app/uploads/app-arm64-v8a.apk"
                    )
                )
            )
        )
        assertNull(
            repo.extractBestApkLink(
                release = lanRelease,
                expectedHost = "192.168.1.50",
                supportedAbis = arrayOf("arm64-v8a"),
                repoPath = "org/app",
                expectedPort = 8443,
                allowLanHost = false
            )
        )
        val lanAllowed = repo.extractBestApkLink(
            release = lanRelease,
            expectedHost = "192.168.1.50",
            supportedAbis = arrayOf("arm64-v8a"),
            repoPath = "org/app",
            expectedPort = 8443,
            allowLanHost = true
        )
        assertNotNull(lanAllowed)
        assertEquals(
            "https://192.168.1.50:8443/org/app/uploads/app-arm64-v8a.apk",
            lanAllowed?.direct_asset_url
        )
    }

    @Test
    fun testGitHubAtomFallbackDecodesPercentEncodedTagsOnceAndRejectsUnsafeTags() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.atomplus", RepoBinding(type = "github", repo = "org/atom-plus"))

        val requestedExpandedUrls = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.startsWith("https://api.github.com/") -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(403)
                            .message("Forbidden")
                            .header("x-ratelimit-remaining", "0")
                            .body("""{"message":"API rate limit exceeded"}""".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    url == "https://github.com/org/atom-plus/releases.atom" -> {
                        val atomXml = """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <feed xmlns="http://www.w3.org/2005/Atom">
                              <entry>
                                <id>tag:github.com,2008:Repository/1/v1.2.0%2Bbuild1</id>
                                <updated>2026-12-01T10:00:00Z</updated>
                                <link rel="alternate" type="text/html" href="https://github.com/org/atom-plus/releases/tag/v1.2.0%2Bbuild1"/>
                                <title>v1.2.0+build1</title>
                              </entry>
                            </feed>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(atomXml.toResponseBody("application/atom+xml".toMediaType()))
                            .build()
                    }
                    url.startsWith("https://github.com/org/atom-plus/releases/expanded_assets/") -> {
                        requestedExpandedUrls.add(url)
                        val html = """
                            <html><body>
                              <a href="/org/atom-plus/releases/download/v1.2.0%2Bbuild1/app-universal.apk">app-universal.apk</a>
                            </body></html>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(html.toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    else -> {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                }
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // Direct RFC-3986 decoder checks (preserves '+', decodes '%2F', rejects traversal & control chars)
        assertEquals("v1.2.0+build1", repo.decodeRfc3986Tag("v1.2.0%2Bbuild1"))
        assertEquals("v1.2.0+build1", repo.decodeRfc3986Tag("v1.2.0+build1"))
        assertEquals("android/v2.0", repo.decodeRfc3986Tag("android%2Fv2.0"))
        assertNull(repo.decodeRfc3986Tag(".."))
        assertNull(repo.decodeRfc3986Tag("."))
        assertNull(repo.decodeRfc3986Tag("%2e%2e"))
        assertNull(repo.decodeRfc3986Tag("v1%2F..%2Fv2"))
        assertNull(repo.decodeRfc3986Tag("v1.0%00"))
        assertNull(repo.decodeRfc3986Tag("v1.0%0d%0a"))

        val result = repo.updates(
            listOf(AppInstalled(name = "AtomPlus", packageName = "com.example.atomplus", version = "1.0.0", versionCode = 1L))
        ).first()

        assertEquals(1, requestedExpandedUrls.size)
        val expandedUrl = requestedExpandedUrls.single()
        assertFalse("Expanded assets URL must not double-encode %2B as %252B: $expandedUrl", expandedUrl.contains("%252B", ignoreCase = true))
        assertTrue(
            "Expanded assets URL must target decoded tag segment: $expandedUrl",
            expandedUrl.endsWith("/releases/expanded_assets/v1.2.0+build1") ||
                expandedUrl.endsWith("/releases/expanded_assets/v1.2.0%2Bbuild1")
        )
        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("1.2.0+build1", result.updates.single().version)
    }

    @Test
    fun testGitHubAtomFallbackDecodesEncodedAssetFilenamesRejectsTraversalAndMatchesFilters() = runBlocking {
        // Direct Rfc3986Decoder.decodeFileName checks
        assertEquals("App arm64-v8a.apk", Rfc3986Decoder.decodeFileName("App%20arm64-v8a.apk"))
        assertEquals("App-1.2+3.apk", Rfc3986Decoder.decodeFileName("App-1.2%2B3.apk"))
        assertEquals("App-1.2+3.apk", Rfc3986Decoder.decodeFileName("App-1.2+3.apk"))
        assertNull(Rfc3986Decoder.decodeFileName("App%2Fevil.apk"))
        assertNull(Rfc3986Decoder.decodeFileName("App%5Cevil.apk"))
        assertNull(Rfc3986Decoder.decodeFileName("%2E%2E"))
        assertNull(Rfc3986Decoder.decodeFileName("%2e"))
        assertNull(Rfc3986Decoder.decodeFileName("."))
        assertNull(Rfc3986Decoder.decodeFileName(".."))
        assertNull(Rfc3986Decoder.decodeFileName("   "))
        assertNull(Rfc3986Decoder.decodeFileName("App%00.apk"))

        val spaceAssetUrl = "https://github.com/org/atom-assets/releases/download/v1.3.0/App%20arm64-v8a.apk?download=1#frag"
        val plusAssetUrl = "https://github.com/org/atom-assets/releases/download/v1.3.0/App-1.3%2B4.apk"

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.startsWith("https://api.github.com/") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .header("x-ratelimit-remaining", "0")
                        .body("""{"message":"API rate limit exceeded"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    url == "https://github.com/org/atom-assets/releases.atom" -> {
                        val atomXml = """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <feed xmlns="http://www.w3.org/2005/Atom">
                              <entry>
                                <id>tag:github.com,2008:Repository/1/v1.3.0</id>
                                <updated>2026-12-01T10:00:00Z</updated>
                                <link rel="alternate" type="text/html" href="https://github.com/org/atom-assets/releases/tag/v1.3.0"/>
                                <title>v1.3.0</title>
                              </entry>
                            </feed>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(atomXml.toResponseBody("application/atom+xml".toMediaType()))
                            .build()
                    }
                    url == "https://github.com/org/atom-assets/releases/expanded_assets/v1.3.0" -> {
                        val html = """
                            <html><body>
                              <a href="/org/atom-assets/releases/download/v1.3.0/evil%2F..%2FApp%20arm64-v8a.apk">slash</a>
                              <a href="/org/atom-assets/releases/download/v1.3.0/evil%5CApp%20arm64-v8a.apk">backslash</a>
                              <a href="/org/atom-assets/releases/download/v1.3.0/%2E%2E">dotdot</a>
                              <a href="/org/atom-assets/releases/download/v1.3.0/App%20arm64-v8a.apk?download=1#frag">space</a>
                              <a href="/org/atom-assets/releases/download/v1.3.0/App-1.3%2B4.apk">plus</a>
                            </body></html>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(html.toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        // 1. Substring assetFilter with space matches decoded "App arm64-v8a.apk"
        val prefs1 = Prefs(InMemoryPrefsBackend())
        val mapping1 = RepoMappingManager(context = null, prefs = prefs1, gson = gson)
        mapping1.setCustomBinding(
            "com.example.atomspace",
            RepoBinding(type = "github", repo = "org/atom-assets", assetFilter = "App arm64-v8a")
        )
        val repo1 = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs1,
            repoMappingManager = mapping1
        )
        val spaceResult = repo1.updates(
            listOf(AppInstalled(name = "AtomSpace", packageName = "com.example.atomspace", version = "1.0.0", versionCode = 1L))
        ).first()
        assertEquals(0, spaceResult.failedRequests)
        assertEquals(1, spaceResult.updates.size)
        assertEquals(Link.Url(spaceAssetUrl), spaceResult.updates.single().link)

        // 2. Regex assetFilterRegex with literal '+' matches decoded "App-1.3+4.apk"
        val prefs2 = Prefs(InMemoryPrefsBackend())
        val mapping2 = RepoMappingManager(context = null, prefs = prefs2, gson = gson)
        mapping2.setCustomBinding(
            "com.example.atomplusasset",
            RepoBinding(type = "github", repo = "org/atom-assets", assetFilterRegex = """^App-1\.3\+4\.apk$""")
        )
        val repo2 = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs2,
            repoMappingManager = mapping2
        )
        val plusResult = repo2.updates(
            listOf(AppInstalled(name = "AtomPlusAsset", packageName = "com.example.atomplusasset", version = "1.0.0", versionCode = 1L))
        ).first()
        assertEquals(0, plusResult.failedRequests)
        assertEquals(1, plusResult.updates.size)
        assertEquals(Link.Url(plusAssetUrl), plusResult.updates.single().link)
    }

    @Test
    fun testGitLabReleaseListSkipsPreReleaseAndUpcomingWhenDisabledAndSelectsItOnOptIn() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(false)
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("org.gl.pretest", RepoBinding(type = "gitlab", repo = "team/pretest", host = "gitlab.com"))

        val requestedUrls = mutableListOf<String>()
        var requestCount = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requestCount++
                val req = chain.request()
                requestedUrls.add(req.url.toString())
                if (req.header("If-None-Match") == "\"etag-v1\"") {
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                val body = """
                    [
                      {
                        "name": "v2.2.0",
                        "tag_name": "v2.2.0",
                        "description": "Upcoming release without prerelease token",
                        "released_at": "2026-12-02T10:00:00Z",
                        "upcoming_release": true,
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "name": "pretest-2.2.0.apk",
                              "url": "https://gitlab.com/team/pretest/uploads/pretest-2.2.0.apk",
                              "direct_asset_url": "https://gitlab.com/team/pretest/uploads/pretest-2.2.0.apk",
                              "link_type": "package"
                            }
                          ]
                        }
                      },
                      {
                        "name": "v2.1.0-beta.1",
                        "tag_name": "v2.1.0-beta.1",
                        "description": "Beta release",
                        "released_at": "2026-12-01T10:00:00Z",
                        "upcoming_release": null,
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "name": "pretest-2.1.0-beta.1.apk",
                              "url": "https://gitlab.com/team/pretest/uploads/pretest-2.1.0-beta.1.apk",
                              "direct_asset_url": "https://gitlab.com/team/pretest/uploads/pretest-2.1.0-beta.1.apk",
                              "link_type": "package"
                            }
                          ]
                        }
                      },
                      {
                        "name": "v2.0.5",
                        "tag_name": "v2.0.5",
                        "description": "Stable release",
                        "released_at": "2026-11-20T10:00:00Z",
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "name": "pretest-2.0.5.apk",
                              "url": "https://gitlab.com/team/pretest/uploads/pretest-2.0.5.apk",
                              "direct_asset_url": "https://gitlab.com/team/pretest/uploads/pretest-2.0.5.apk",
                              "link_type": "package"
                            }
                          ]
                        }
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("ETag", "\"etag-v1\"")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitLabRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val app = AppInstalled(
            name = "PreTest",
            packageName = "org.gl.pretest",
            version = "2.0.0",
            versionCode = 20L
        )

        // With pre-releases disabled, both upcoming_release=true and v2.1.0-beta.1 are skipped -> v2.0.5 wins
        val stableResult = repo.updates(listOf(app)).first()
        assertEquals(1, stableResult.updates.size)
        assertEquals("2.0.5", stableResult.updates.single().version)
        assertTrue(requestedUrls.first().endsWith("/api/v4/projects/team%2Fpretest/releases?per_page=10"))

        // With per-app ALLOW override (and ETag 304 cache hit!), first eligible release is selected
        prefs.setAppPreReleaseOverride("org.gl.pretest", PreReleaseOverride.ALLOW)
        val optInResult = repo.updates(listOf(app)).first()
        assertEquals(2, requestCount)
        assertEquals(1, optInResult.updates.size)
        assertEquals("2.2.0", optInResult.updates.single().version)

        // Also test release list containing only v2.1.0-beta.1 and v2.0.5
        val clientBetaOnly = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val body = """
                    [
                      {
                        "name": "v2.1.0-beta.1",
                        "tag_name": "v2.1.0-beta.1",
                        "released_at": "2026-12-01T10:00:00Z",
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "name": "pretest-2.1.0-beta.1.apk",
                              "url": "https://gitlab.com/team/pretest/uploads/pretest-2.1.0-beta.1.apk",
                              "direct_asset_url": "https://gitlab.com/team/pretest/uploads/pretest-2.1.0-beta.1.apk"
                            }
                          ]
                        }
                      },
                      {
                        "name": "v2.0.5",
                        "tag_name": "v2.0.5",
                        "released_at": "2026-11-20T10:00:00Z",
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "name": "pretest-2.0.5.apk",
                              "url": "https://gitlab.com/team/pretest/uploads/pretest-2.0.5.apk",
                              "direct_asset_url": "https://gitlab.com/team/pretest/uploads/pretest-2.0.5.apk"
                            }
                          ]
                        }
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val betaRepo = GitLabRepository(
            context = null,
            okHttpClient = clientBetaOnly,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val betaOptIn = betaRepo.updates(listOf(app)).first()
        assertEquals("2.1.0-beta.1", betaOptIn.updates.single().version)

        prefs.setAppPreReleaseOverride("org.gl.pretest", PreReleaseOverride.BLOCK)
        val blockedResult = betaRepo.updates(listOf(app)).first()
        assertEquals("2.0.5", blockedResult.updates.single().version)
    }

    @Test
    fun testGitLabRelativeUploadLinksResolutionAndSecurity() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val repo = GitLabRepository(
            context = null,
            okHttpClient = OkHttpClient(),
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // 1. resolveSafeGitLabAssetUrl with repoPath (standard and nested subgroup)
        assertEquals(
            "https://gitlab.com/org/app/uploads/abc123/app-release.apk",
            repo.resolveSafeGitLabAssetUrl(
                rawUrl = "/uploads/abc123/app-release.apk",
                expectedHost = "gitlab.com",
                repoPath = "org/app"
            )
        )
        assertEquals(
            "https://gitlab.com/group/sub/app/uploads/abc123/app-release.apk?inline=false",
            repo.resolveSafeGitLabAssetUrl(
                rawUrl = "/uploads/abc123/app-release.apk?inline=false",
                expectedHost = "gitlab.com",
                repoPath = "/group/sub/app/"
            )
        )
        // Must not double-prepend repoPath if path already starts with /<repoPath>/uploads/
        assertEquals(
            "https://gitlab.com/group/sub/app/uploads/abc123/app-release.apk",
            repo.resolveSafeGitLabAssetUrl(
                rawUrl = "/group/sub/app/uploads/abc123/app-release.apk",
                expectedHost = "gitlab.com",
                repoPath = "group/sub/app"
            )
        )
        // IPv6 host with brackets and repoPath
        assertEquals(
            "https://[fd00::1]:8443/group/sub/app/uploads/abc123/app-release.apk",
            repo.resolveSafeGitLabAssetUrl(
                rawUrl = "/uploads/abc123/app-release.apk",
                expectedHost = "[fd00::1]",
                allowLanHost = true,
                expectedPort = 8443,
                repoPath = "group/sub/app"
            )
        )

        // Security rejections in resolveSafeGitLabAssetUrl
        assertNull(repo.resolveSafeGitLabAssetUrl("/uploads/../../evil.apk", expectedHost = "gitlab.com", repoPath = "org/app"))
        assertNull(repo.resolveSafeGitLabAssetUrl("/uploads/%2e%2e/evil.apk", expectedHost = "gitlab.com", repoPath = "org/app"))
        assertNull(repo.resolveSafeGitLabAssetUrl("/uploads/abc\\evil.apk", expectedHost = "gitlab.com", repoPath = "org/app"))
        assertNull(repo.resolveSafeGitLabAssetUrl("/uploads/abc/app.apk", expectedHost = "gitlab.com", repoPath = "org/../evil"))
        assertNull(repo.resolveSafeGitLabAssetUrl("//evil.com/uploads/abc/app.apk", expectedHost = "gitlab.com", repoPath = "org/app"))
        assertNull(repo.resolveSafeGitLabAssetUrl("http://gitlab.com/org/app/uploads/abc/app.apk", expectedHost = "gitlab.com", repoPath = "org/app"))

        // 2. extractBestApkLink with project-relative Markdown upload links, nested subgroup, and ABI selection
        val multiAbiRelativeRelease = GitLabReleaseDto(
            tag_name = "v3.0.0",
            description = """
                Release assets:
                - [app-armeabi-v7a.apk](/uploads/1111/app-armeabi-v7a.apk)
                - [app-arm64-v8a.apk](/uploads/2222/app-arm64-v8a.apk?inline=false)
                - [app-x86_64.apk](/group/sub/app/uploads/3333/app-x86_64.apk)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        val bestArm64 = repo.extractBestApkLink(
            release = multiAbiRelativeRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a"),
            repoPath = "group/sub/app"
        )
        assertNotNull(bestArm64)
        assertEquals("app-arm64-v8a.apk", bestArm64?.name)
        assertEquals(
            "https://gitlab.com/group/sub/app/uploads/2222/app-arm64-v8a.apk?inline=false",
            bestArm64?.direct_asset_url
        )

        // Missing repoPath must NOT produce an invalid host-root URL for relative /uploads/ links
        assertNull(
            repo.extractBestApkLink(
                release = multiAbiRelativeRelease,
                expectedHost = "gitlab.com",
                supportedAbis = arrayOf("arm64-v8a"),
                repoPath = null
            )
        )

        // Deduplication when both absolute and relative links reference the exact same upload
        val duplicateRelease = GitLabReleaseDto(
            tag_name = "v3.0.1",
            description = """
                - [app-arm64-v8a.apk](https://gitlab.com/org/app/uploads/hash/app-arm64-v8a.apk)
                - [app-arm64-v8a.apk](/uploads/hash/app-arm64-v8a.apk)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        val deduped = repo.extractBestApkLink(
            release = duplicateRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a"),
            repoPath = "org/app"
        )
        assertNotNull(deduped)
        assertEquals("https://gitlab.com/org/app/uploads/hash/app-arm64-v8a.apk", deduped?.direct_asset_url)

        // Unsafe Markdown links must all be rejected (traversal, scheme-relative, http downgrade, foreign host HIGH-05)
        val unsafeMarkdownRelease = GitLabReleaseDto(
            tag_name = "v3.0.2",
            description = """
                - [traversal1.apk](/uploads/../../evil.apk)
                - [traversal2.apk](/uploads/%2e%2e/evil.apk)
                - [backslash.apk](/uploads/abc\evil.apk)
                - [scheme-rel.apk](//evil.com/uploads/abc/app.apk)
                - [http.apk](http://gitlab.com/org/app/uploads/abc/app.apk)
                - [foreign.apk](https://evil.example.org/org/app/uploads/abc/app.apk)
                - [other-project.apk](/other/project/uploads/abc/app.apk)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        assertNull(
            repo.extractBestApkLink(
                release = unsafeMarkdownRelease,
                expectedHost = "gitlab.com",
                supportedAbis = arrayOf("arm64-v8a"),
                repoPath = "org/app"
            )
        )
    }

    @Test
    fun testGitLabProjectRelativeUploadLinksResolutionAndSecurity() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val repo = GitLabRepository(
            context = null,
            okHttpClient = OkHttpClient(),
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // Relative /-/project/<id>/uploads/ resolves with repoPath and case-insensitively
        val projectUploadRelease = GitLabReleaseDto(
            tag_name = "v4.0.0",
            description = """
                Downloads:
                - [app-armeabi-v7a.apk](/-/project/42/uploads/aaa111/app-armeabi-v7a.apk)
                - [app-arm64-v8a.apk](/-/PROJECT/42/UPLOADS/bbb222/app-arm64-v8a.apk?inline=false)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        val withRepoPath = repo.extractBestApkLink(
            release = projectUploadRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a"),
            repoPath = "group/sub/app"
        )
        assertNotNull(withRepoPath)
        assertEquals(
            "https://gitlab.com/-/PROJECT/42/UPLOADS/bbb222/app-arm64-v8a.apk?inline=false",
            withRepoPath?.direct_asset_url
        )

        // Works even when repoPath is null, while /uploads/ remains rejected without repoPath
        val mixedRelativeRelease = GitLabReleaseDto(
            tag_name = "v4.0.1",
            description = """
                - [app-arm64-v8a.apk](/uploads/1111/app-arm64-v8a.apk)
                - [app-universal.apk](/-/project/12345/uploads/2222/app-universal.apk)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        val withoutRepoPath = repo.extractBestApkLink(
            release = mixedRelativeRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a"),
            repoPath = null
        )
        assertNotNull(withoutRepoPath)
        assertEquals(
            "https://gitlab.com/-/project/12345/uploads/2222/app-universal.apk",
            withoutRepoPath?.direct_asset_url
        )

        // LAN host with custom port respects allowLanHost for /-/project/<id>/uploads/
        assertNull(
            repo.extractBestApkLink(
                release = projectUploadRelease,
                expectedHost = "192.168.1.50",
                supportedAbis = arrayOf("arm64-v8a"),
                repoPath = "org/app",
                expectedPort = 8443,
                allowLanHost = false
            )
        )
        val lanProjectUpload = repo.extractBestApkLink(
            release = projectUploadRelease,
            expectedHost = "192.168.1.50",
            supportedAbis = arrayOf("arm64-v8a"),
            repoPath = "org/app",
            expectedPort = 8443,
            allowLanHost = true
        )
        assertNotNull(lanProjectUpload)
        assertEquals(
            "https://192.168.1.50:8443/-/PROJECT/42/UPLOADS/bbb222/app-arm64-v8a.apk?inline=false",
            lanProjectUpload?.direct_asset_url
        )

        // Negative security checks for /-/project/ paths: non-numeric ID, traversal, backslash, foreign host, http
        val unsafeProjectUploadRelease = GitLabReleaseDto(
            tag_name = "v4.0.2",
            description = """
                - [non-numeric.apk](/-/project/abc/uploads/1111/app.apk)
                - [empty-id.apk](/-/project//uploads/1111/app.apk)
                - [traversal1.apk](/-/project/42/uploads/../../evil.apk)
                - [traversal2.apk](/-/project/42/uploads/%2e%2e/evil.apk)
                - [backslash.apk](/-/project/42/uploads/abc\evil.apk)
                - [wrong-prefix.apk](/other/-/project/42/uploads/1111/app.apk)
                - [foreign.apk](https://evil.example.org/-/project/42/uploads/1111/app.apk)
                - [http.apk](http://gitlab.com/-/project/42/uploads/1111/app.apk)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        assertNull(
            repo.extractBestApkLink(
                release = unsafeProjectUploadRelease,
                expectedHost = "gitlab.com",
                supportedAbis = arrayOf("arm64-v8a"),
                repoPath = "org/app"
            )
        )

        // Invalid repoPath must still reject resolution
        assertNull(
            repo.extractBestApkLink(
                release = projectUploadRelease,
                expectedHost = "gitlab.com",
                supportedAbis = arrayOf("arm64-v8a"),
                repoPath = "org/../evil"
            )
        )
    }

    @Test
    fun testGitLabUpdatesEndToEndSkipsUnsafeSafeLinksAndResolvesProjectUploadFallback() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding(
            "org.gl.mixed",
            RepoBinding(type = "gitlab", repo = "org/mixed-app", host = "gitlab.com")
        )
        mappingManager.setCustomBinding(
            "org.gl.projfallback",
            RepoBinding(type = "gitlab", repo = "org/proj-fallback", host = "gitlab.com")
        )

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = if (url.contains("mixed-app")) {
                    """
                    [
                      {
                        "name": "v3.1.0",
                        "tag_name": "v3.1.0",
                        "description": "",
                        "released_at": "2026-12-12T10:00:00Z",
                        "assets": {
                          "count": 2,
                          "links": [
                            {
                              "name": "app-arm64-v8a.apk",
                              "url": "http://gitlab.com/org/mixed-app/uploads/unsafe/app-arm64-v8a.apk",
                              "direct_asset_url": "http://gitlab.com/org/mixed-app/uploads/unsafe/app-arm64-v8a.apk"
                            },
                            {
                              "name": "app-universal.apk",
                              "url": "https://gitlab.com/org/mixed-app/uploads/safe/app-universal.apk",
                              "direct_asset_url": "https://gitlab.com/org/mixed-app/uploads/safe/app-universal.apk"
                            }
                          ]
                        }
                      }
                    ]
                    """.trimIndent()
                } else {
                    """
                    [
                      {
                        "name": "v3.2.0",
                        "tag_name": "v3.2.0",
                        "description": "Release APK: [app-universal.apk](/-/project/777/uploads/deadbeef/app-universal.apk)",
                        "released_at": "2026-12-12T10:00:00Z",
                        "assets": {
                          "count": 1,
                          "links": [
                            {
                              "name": "app-universal.apk",
                              "url": "http://gitlab.com/org/proj-fallback/uploads/unsafe/app-universal.apk",
                              "direct_asset_url": "http://gitlab.com/org/proj-fallback/uploads/unsafe/app-universal.apk"
                            }
                          ]
                        }
                      }
                    ]
                    """.trimIndent()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitLabRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val result = repo.updates(
            listOf(
                AppInstalled(
                    name = "MixedGL",
                    packageName = "org.gl.mixed",
                    version = "1.0.0",
                    versionCode = 1L
                ),
                AppInstalled(
                    name = "ProjFallbackGL",
                    packageName = "org.gl.projfallback",
                    version = "1.0.0",
                    versionCode = 1L
                )
            )
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(2, result.successfulRequests)
        assertEquals(2, result.updates.size)

        val mixedUpdate = result.updates.first { it.packageName == "org.gl.mixed" }
        assertEquals("3.1.0", mixedUpdate.version)
        assertEquals(
            "https://gitlab.com/org/mixed-app/uploads/safe/app-universal.apk",
            (mixedUpdate.link as Link.Url).link
        )

        val fallbackUpdate = result.updates.first { it.packageName == "org.gl.projfallback" }
        assertEquals("3.2.0", fallbackUpdate.version)
        assertEquals(
            "https://gitlab.com/-/project/777/uploads/deadbeef/app-universal.apk",
            (fallbackUpdate.link as Link.Url).link
        )
    }

    @Test
    fun testGitLabUpdatesEndToEndWithRelativeMarkdownUploadLink() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding(
            "org.gl.relative",
            RepoBinding(type = "gitlab", repo = "group/sub/app", host = "gitlab.com")
        )

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val body = """
                    [
                      {
                        "name": "v2.5.0",
                        "tag_name": "v2.5.0",
                        "description": "Drag-and-drop APK upload: [app-universal-release.apk](/uploads/deadbeef1234/app-universal-release.apk)",
                        "released_at": "2026-12-10T10:00:00Z",
                        "assets": {
                          "count": 0,
                          "links": []
                        }
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitLabRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val result = repo.updates(
            listOf(
                AppInstalled(
                    name = "RelativeGL",
                    packageName = "org.gl.relative",
                    version = "1.0.0",
                    versionCode = 1L
                )
            )
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.successfulRequests)
        assertEquals(1, result.updates.size)
        val update = result.updates.single()
        assertEquals("2.5.0", update.version)
        val link = update.link as Link.Url
        assertEquals(
            "https://gitlab.com/group/sub/app/uploads/deadbeef1234/app-universal-release.apk",
            link.link
        )
    }

    @Test
    fun testGitHubStableAssetFilterFallsBackToOlderMatchingReleaseAndSkipsDraftAndPrerelease() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding(
            "com.fsck.k9",
            RepoBinding(type = "github", repo = "org/mail-suite", assetFilter = "k9mail")
        )
        mappingManager.setCustomBinding(
            "net.thunderbird.android",
            RepoBinding(type = "github", repo = "org/mail-suite", assetFilter = "thunderbird")
        )

        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                requestedUrls.add(url)
                val body = """
                    [
                      {
                        "tag_name": "v9.2.0",
                        "name": "K-9 Mail Draft 9.2.0",
                        "draft": true,
                        "prerelease": false,
                        "published_at": "2026-12-12T10:00:00Z",
                        "assets": [
                          { "name": "k9mail-9.2.0-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v9.2.0/k9mail-9.2.0-universal.apk", "size": 4800 }
                        ]
                      },
                      {
                        "tag_name": "v9.1.0-beta.1",
                        "name": "K-9 Mail Beta 9.1.0-beta.1",
                        "draft": false,
                        "prerelease": true,
                        "published_at": "2026-12-11T10:00:00Z",
                        "assets": [
                          { "name": "k9mail-9.1.0-beta.1-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v9.1.0-beta.1/k9mail-9.1.0-beta.1-universal.apk", "size": 4700 }
                        ]
                      },
                      {
                        "tag_name": "v9.0.0",
                        "name": "Thunderbird 9.0.0",
                        "draft": false,
                        "prerelease": false,
                        "published_at": "2026-12-10T10:00:00Z",
                        "assets": [
                          { "name": "thunderbird-9.0.0-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v9.0.0/thunderbird-9.0.0-universal.apk", "size": 5000 }
                        ]
                      },
                      {
                        "tag_name": "v8.5.0",
                        "name": "K-9 Mail 8.5.0",
                        "draft": false,
                        "prerelease": false,
                        "published_at": "2026-12-09T10:00:00Z",
                        "assets": [
                          { "name": "k9mail-8.5.0-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v8.5.0/k9mail-8.5.0-universal.apk", "size": 4500 }
                        ]
                      }
                    ]
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("ETag", "\"etag-mail-list\"")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "K-9 Mail", packageName = "com.fsck.k9", version = "8.0.0", versionCode = 80L),
            AppInstalled(name = "Thunderbird", packageName = "net.thunderbird.android", version = "8.0.0", versionCode = 80L)
        )

        val result = repo.updates(apps).first()
        assertEquals(0, result.failedRequests)
        assertEquals(2, result.updates.size)
        assertTrue(
            "Expected stable assetFilter to query /releases?per_page=20, got $requestedUrls",
            requestedUrls.all { it.contains("/repos/org/mail-suite/releases?per_page=20") }
        )

        val k9Update = result.updates.firstOrNull { it.packageName == "com.fsck.k9" }
        assertNotNull(k9Update)
        assertEquals("8.5.0", k9Update?.version)
        assertTrue((k9Update?.link as Link.Url).link.contains("k9mail-8.5.0-universal.apk"))

        val tbUpdate = result.updates.firstOrNull { it.packageName == "net.thunderbird.android" }
        assertNotNull(tbUpdate)
        assertEquals("9.0.0", tbUpdate?.version)
        assertTrue((tbUpdate?.link as Link.Url).link.contains("thunderbird-9.0.0-universal.apk"))
    }

    @Test
    fun testGitHubStableAssetFilterRegexAndServerOnlyReleaseFallbackToOlderAndroidApk() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding(
            "com.kunzisoft.keepass.libre",
            RepoBinding(type = "github", repo = "org/keepass-suite", assetFilterRegex = ".*-libre\\.apk$")
        )
        mappingManager.setCustomBinding(
            "app.alextran.immich",
            RepoBinding(type = "github", repo = "org/immich-mono")
        )

        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                requestedUrls.add(url)
                val body = when {
                    url.contains("/repos/org/keepass-suite/releases?per_page=20") -> """
                        [
                          {
                            "tag_name": "4.1.0",
                            "name": "KeePassDX Pro 4.1.0",
                            "draft": false,
                            "prerelease": false,
                            "published_at": "2026-12-10T10:00:00Z",
                            "assets": [
                              { "name": "KeePassDX-4.1.0-pro.apk", "browser_download_url": "https://github.com/org/keepass-suite/releases/download/4.1.0/KeePassDX-4.1.0-pro.apk", "size": 6000 }
                            ]
                          },
                          {
                            "tag_name": "4.0.9",
                            "name": "KeePassDX Libre 4.0.9",
                            "draft": false,
                            "prerelease": false,
                            "published_at": "2026-12-08T10:00:00Z",
                            "assets": [
                              { "name": "KeePassDX-4.0.9-libre.apk", "browser_download_url": "https://github.com/org/keepass-suite/releases/download/4.0.9/KeePassDX-4.0.9-libre.apk", "size": 5800 }
                            ]
                          }
                        ]
                    """.trimIndent()
                    url.endsWith("/repos/org/immich-mono/releases/latest") -> """
                        {
                          "tag_name": "v1.121.0",
                          "name": "Server v1.121.0",
                          "draft": false,
                          "prerelease": false,
                          "published_at": "2026-12-11T10:00:00Z",
                          "assets": [
                            { "name": "immich-server-1.121.0.tar.gz", "browser_download_url": "https://github.com/org/immich-mono/releases/download/v1.121.0/immich-server-1.121.0.tar.gz", "size": 9000 }
                          ]
                        }
                    """.trimIndent()
                    url.contains("/repos/org/immich-mono/releases?per_page=20") -> """
                        [
                          {
                            "tag_name": "v1.121.0",
                            "name": "Server v1.121.0",
                            "draft": false,
                            "prerelease": false,
                            "published_at": "2026-12-11T10:00:00Z",
                            "assets": [
                              { "name": "immich-server-1.121.0.tar.gz", "browser_download_url": "https://github.com/org/immich-mono/releases/download/v1.121.0/immich-server-1.121.0.tar.gz", "size": 9000 }
                            ]
                          },
                          {
                            "tag_name": "v1.120.5-rc.1",
                            "name": "Mobile RC",
                            "draft": false,
                            "prerelease": true,
                            "published_at": "2026-12-10T10:00:00Z",
                            "assets": [
                              { "name": "immich-1.120.5-rc.1-universal.apk", "browser_download_url": "https://github.com/org/immich-mono/releases/download/v1.120.5-rc.1/immich-1.120.5-rc.1-universal.apk", "size": 7000 }
                            ]
                          },
                          {
                            "tag_name": "v1.120.0",
                            "name": "Mobile v1.120.0",
                            "draft": false,
                            "prerelease": false,
                            "published_at": "2026-12-09T10:00:00Z",
                            "assets": [
                              { "name": "immich-1.120.0-universal.apk", "browser_download_url": "https://github.com/org/immich-mono/releases/download/v1.120.0/immich-1.120.0-universal.apk", "size": 7100 }
                            ]
                          }
                        ]
                    """.trimIndent()
                    else -> "{}"
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "KeePassDX", packageName = "com.kunzisoft.keepass.libre", version = "4.0.0", versionCode = 40L),
            AppInstalled(name = "Immich", packageName = "app.alextran.immich", version = "1.119.0", versionCode = 119L)
        )

        val result = repo.updates(apps).first()
        assertEquals(0, result.failedRequests)
        assertEquals(2, result.updates.size)

        val keepassUpdate = result.updates.firstOrNull { it.packageName == "com.kunzisoft.keepass.libre" }
        assertNotNull(keepassUpdate)
        assertEquals("4.0.9", keepassUpdate?.version)
        assertTrue((keepassUpdate?.link as Link.Url).link.contains("KeePassDX-4.0.9-libre.apk"))

        val immichUpdate = result.updates.firstOrNull { it.packageName == "app.alextran.immich" }
        assertNotNull(immichUpdate)
        assertEquals("1.120.0", immichUpdate?.version)
        assertTrue((immichUpdate?.link as Link.Url).link.contains("immich-1.120.0-universal.apk"))
        assertTrue(
            "Unfiltered monorepo should try /releases/latest first then fall back to /releases?per_page=20",
            requestedUrls.any { it.endsWith("/repos/org/immich-mono/releases/latest") } &&
                requestedUrls.any { it.contains("/repos/org/immich-mono/releases?per_page=20") }
        )
    }

    @Test
    fun testGitHubGraphQlMismatchAndTruncatedAssetsTriggerStableRestListFallback() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.githubToken.put("ghp_test_token_123456")
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.normal", RepoBinding(type = "github", repo = "org/normal-app"))
        mappingManager.setCustomBinding(
            "com.fsck.k9",
            RepoBinding(type = "github", repo = "org/mail-suite", assetFilter = "k9mail")
        )
        mappingManager.setCustomBinding("com.example.huge", RepoBinding(type = "github", repo = "org/huge-mono"))

        var graphQlQueryText = ""
        val restUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                if (url == "https://api.github.com/graphql") {
                    val buf = okio.Buffer()
                    req.body?.writeTo(buf)
                    graphQlQueryText = buf.readUtf8()
                    val bodyJson = """
                        {
                          "data": {
                            "r0": {
                              "latestRelease": {
                                "tagName": "v2.0.0",
                                "name": "v2.0.0",
                                "description": "Normal",
                                "isDraft": false,
                                "isPrerelease": false,
                                "publishedAt": "2026-12-10T10:00:00Z",
                                "releaseAssets": {
                                  "pageInfo": { "hasNextPage": false },
                                  "nodes": [
                                    { "name": "normal-app-universal.apk", "downloadUrl": "https://github.com/org/normal-app/releases/download/v2.0.0/normal-app-universal.apk", "size": 2048 }
                                  ]
                                }
                              }
                            },
                            "r1": {
                              "latestRelease": {
                                "tagName": "v5.0.0",
                                "name": "Huge Release 5.0.0",
                                "description": "Many assets",
                                "isDraft": false,
                                "isPrerelease": false,
                                "publishedAt": "2026-12-10T10:00:00Z",
                                "releaseAssets": {
                                  "pageInfo": { "hasNextPage": true },
                                  "nodes": [
                                    { "name": "desktop-linux.AppImage", "downloadUrl": "https://github.com/org/huge-mono/releases/download/v5.0.0/desktop-linux.AppImage", "size": 9000 }
                                  ]
                                }
                              }
                            }
                          }
                        }
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    restUrls.add(url)
                    val bodyJson = when {
                        url.contains("/repos/org/mail-suite/releases?per_page=20") -> """
                            [
                              {
                                "tag_name": "v9.0.0",
                                "name": "Thunderbird 9.0.0",
                                "draft": false,
                                "prerelease": false,
                                "published_at": "2026-12-10T10:00:00Z",
                                "assets": [
                                  { "name": "thunderbird-9.0.0-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v9.0.0/thunderbird-9.0.0-universal.apk", "size": 5000 }
                                ]
                              },
                              {
                                "tag_name": "v8.5.0",
                                "name": "K-9 Mail 8.5.0",
                                "draft": false,
                                "prerelease": false,
                                "published_at": "2026-12-09T10:00:00Z",
                                "assets": [
                                  { "name": "k9mail-8.5.0-universal.apk", "browser_download_url": "https://github.com/org/mail-suite/releases/download/v8.5.0/k9mail-8.5.0-universal.apk", "size": 4500 }
                                ]
                              }
                            ]
                        """.trimIndent()
                        url.contains("/repos/org/huge-mono/releases?per_page=20") -> """
                            [
                              {
                                "tag_name": "v5.0.0",
                                "name": "Huge Release 5.0.0",
                                "draft": false,
                                "prerelease": false,
                                "published_at": "2026-12-10T10:00:00Z",
                                "assets": [
                                  { "name": "desktop-linux.AppImage", "browser_download_url": "https://github.com/org/huge-mono/releases/download/v5.0.0/desktop-linux.AppImage", "size": 9000 },
                                  { "name": "huge-mono-5.0.0-universal.apk", "browser_download_url": "https://github.com/org/huge-mono/releases/download/v5.0.0/huge-mono-5.0.0-universal.apk", "size": 3200 }
                                ]
                              }
                            ]
                        """.trimIndent()
                        else -> "[]"
                    }
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(bodyJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        val apps = listOf(
            AppInstalled(name = "Normal", packageName = "com.example.normal", version = "1.0.0", versionCode = 10L),
            AppInstalled(name = "K-9 Mail", packageName = "com.fsck.k9", version = "8.0.0", versionCode = 80L),
            AppInstalled(name = "Huge", packageName = "com.example.huge", version = "4.0.0", versionCode = 40L)
        )

        val result = repo.updates(apps).first()
        assertEquals(0, result.failedRequests)
        assertEquals(3, result.updates.size)
        assertTrue("GraphQL query must request pageInfo { hasNextPage }", graphQlQueryText.contains("hasNextPage"))
        assertFalse(
            "assetFilter repo must be excluded from GraphQL latestRelease prefetch",
            graphQlQueryText.contains("mail-suite")
        )
        assertTrue(
            "Normal single-app repo must not trigger any REST fallback, got $restUrls",
            restUrls.none { it.contains("org/normal-app") }
        )
        assertTrue(restUrls.any { it.contains("/repos/org/mail-suite/releases?per_page=20") })
        assertTrue(restUrls.any { it.contains("/repos/org/huge-mono/releases?per_page=20") })

        assertEquals("2.0.0", result.updates.first { it.packageName == "com.example.normal" }.version)
        assertEquals("8.5.0", result.updates.first { it.packageName == "com.fsck.k9" }.version)
        assertEquals("5.0.0", result.updates.first { it.packageName == "com.example.huge" }.version)
    }

    @Test
    fun testGitHubAtomFallbackProbesBoundedStableTagsForMatchingAssetAndStopsOnRateLimit() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding(
            "com.fsck.k9",
            RepoBinding(type = "github", repo = "org/mail-suite", assetFilter = "k9mail")
        )

        // Case 1: Multi-step Atom probe skips prerelease, probes non-matching v9.0.0, finds matching v8.5.0
        val probedExpandedTags = java.util.Collections.synchronizedList(mutableListOf<String>())
        val multiStepClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.startsWith("https://api.github.com/") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .header("x-ratelimit-remaining", "0")
                        .body("{\"message\":\"API rate limit exceeded\"}".toResponseBody("application/json".toMediaType()))
                        .build()
                    url.endsWith("/releases.atom") -> {
                        val atomXml = """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <feed xmlns="http://www.w3.org/2005/Atom">
                              <entry>
                                <id>tag:github.com,2008:Repository/1/v9.1.0-beta.1</id>
                                <link rel="alternate" href="https://github.com/org/mail-suite/releases/tag/v9.1.0-beta.1"/>
                                <title>v9.1.0-beta.1</title>
                                <updated>2026-12-11T10:00:00Z</updated>
                              </entry>
                              <entry>
                                <id>tag:github.com,2008:Repository/1/v9.0.0</id>
                                <link rel="alternate" href="https://github.com/org/mail-suite/releases/tag/v9.0.0"/>
                                <title>Thunderbird 9.0.0</title>
                                <updated>2026-12-10T10:00:00Z</updated>
                              </entry>
                              <entry>
                                <id>tag:github.com,2008:Repository/1/v8.5.0</id>
                                <link rel="alternate" href="https://github.com/org/mail-suite/releases/tag/v8.5.0"/>
                                <title>K-9 Mail 8.5.0</title>
                                <updated>2026-12-09T10:00:00Z</updated>
                              </entry>
                            </feed>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(atomXml.toResponseBody("application/atom+xml".toMediaType()))
                            .build()
                    }
                    url.contains("/releases/expanded_assets/") -> {
                        val tag = url.substringAfter("/releases/expanded_assets/")
                        probedExpandedTags.add(tag)
                        val html = when (tag) {
                            "v9.0.0" -> """<html><body><a href="/org/mail-suite/releases/download/v9.0.0/thunderbird-9.0.0-universal.apk">tb</a></body></html>"""
                            "v8.5.0" -> """<html><body><a href="/org/mail-suite/releases/download/v8.5.0/k9mail-8.5.0-universal.apk">k9</a></body></html>"""
                            else -> "<html><body></body></html>"
                        }
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(html.toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = multiStepClient,
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )
        val result = repo.updates(
            listOf(AppInstalled(name = "K-9 Mail", packageName = "com.fsck.k9", version = "8.0.0", versionCode = 80L))
        ).first()
        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("8.5.0", result.updates.single().version)
        assertEquals(listOf("v9.0.0", "v8.5.0"), probedExpandedTags)

        // Case 2: HTTP 429 during expanded_assets immediately blocks subsequent Atom fallbacks in the same scan
        val prefs2 = Prefs(InMemoryPrefsBackend())
        val mappingManager2 = RepoMappingManager(context = null, prefs = prefs2, gson = gson)
        mappingManager2.setCustomBinding("com.example.a", RepoBinding(type = "github", repo = "org/app-a"))
        mappingManager2.setCustomBinding("com.example.b", RepoBinding(type = "github", repo = "org/app-b"))

        val atomFeedCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val expandedCalls = java.util.concurrent.atomic.AtomicInteger(0)
        val rateLimitedExpandedClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.startsWith("https://api.github.com/") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .header("x-ratelimit-remaining", "0")
                        .body("{\"message\":\"API rate limit exceeded\"}".toResponseBody("application/json".toMediaType()))
                        .build()
                    url.endsWith("/releases.atom") -> {
                        atomFeedCalls.incrementAndGet()
                        val atomXml = """
                            <?xml version="1.0" encoding="UTF-8"?>
                            <feed xmlns="http://www.w3.org/2005/Atom">
                              <entry>
                                <link rel="alternate" href="https://github.com/org/app/releases/tag/v2.0.0"/>
                                <title>v2.0.0</title>
                                <updated>2026-12-10T10:00:00Z</updated>
                              </entry>
                              <entry>
                                <link rel="alternate" href="https://github.com/org/app/releases/tag/v1.9.0"/>
                                <title>v1.9.0</title>
                                <updated>2026-12-09T10:00:00Z</updated>
                              </entry>
                            </feed>
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(atomXml.toResponseBody("application/atom+xml".toMediaType()))
                            .build()
                    }
                    url.contains("/releases/expanded_assets/") -> {
                        expandedCalls.incrementAndGet()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(429)
                            .message("Too Many Requests")
                            .body("rate limited".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        val repo2 = GitHubRepository(
            context = null,
            okHttpClient = rateLimitedExpandedClient,
            gson = gson,
            prefs = prefs2,
            repoMappingManager = mappingManager2
        )
        val blockedResult = repo2.updates(
            listOf(
                AppInstalled(name = "A", packageName = "com.example.a", version = "1.0.0", versionCode = 1L),
                AppInstalled(name = "B", packageName = "com.example.b", version = "1.0.0", versionCode = 1L)
            )
        ).first()
        assertEquals(2, blockedResult.failedRequests)
        assertEquals("Second app must not fetch releases.atom after expanded_assets HTTP 429", 1, atomFeedCalls.get())
        assertEquals("Must abort expanded_assets probing immediately on HTTP 429", 1, expandedCalls.get())
    }

    @Test
    fun testGitHubCacheHttp304FollowUpDoesNotRewriteCacheFile() = runBlocking {
        SourceHealthTracker.clear()
        val cacheDir = Files.createTempDirectory("gh_304_noop_write").toFile()
        try {
            val staleTimestamp = System.currentTimeMillis() - 120_000L
            val seedJson = """
                {
                  "org/stable-304": {
                    "etag": "\"etag-stable-304\"",
                    "timestamp": $staleTimestamp,
                    "release": {
                      "tag_name": "v2.0.0",
                      "name": "v2.0.0",
                      "body": "Stable release notes",
                      "published_at": "2026-12-10T10:00:00Z",
                      "draft": false,
                      "prerelease": false,
                      "assets": [
                        {
                          "name": "stable-universal.apk",
                          "size": 2048,
                          "browser_download_url": "https://github.com/org/stable-304/releases/download/v2.0.0/stable-universal.apk"
                        }
                      ]
                    }
                  },
                  "org/pre-304#pre": {
                    "etag": "\"etag-pre-304\"",
                    "timestamp": $staleTimestamp,
                    "releases": [
                      {
                        "tag_name": "v2.1.0-beta.1",
                        "name": "v2.1.0-beta.1",
                        "body": "Beta release notes",
                        "published_at": "2026-12-11T10:00:00Z",
                        "draft": false,
                        "prerelease": true,
                        "assets": [
                          {
                            "name": "pre-universal.apk",
                            "size": 3072,
                            "browser_download_url": "https://github.com/org/pre-304/releases/download/v2.1.0-beta.1/pre-universal.apk"
                          }
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
            val cacheFile = File(cacheDir, "github_etag_cache.json")
            cacheFile.writeText(seedJson, Charsets.UTF_8)
            val sentinelMtime = System.currentTimeMillis() - 60_000L
            assertTrue(cacheFile.setLastModified(sentinelMtime))
            val expectedMtime = cacheFile.lastModified()
            val initialBytes = cacheFile.readBytes()

            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.setAppPreReleaseOverride("com.example.pre304", PreReleaseOverride.ALLOW)
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("com.example.stable304", RepoBinding(type = "github", repo = "org/stable-304"))
            mappingManager.setCustomBinding("com.example.pre304", RepoBinding(type = "github", repo = "org/pre-304"))

            var stable304Calls = 0
            var pre304Calls = 0
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    val inm = req.header("If-None-Match")
                    when {
                        url.endsWith("/repos/org/stable-304/releases/latest") && inm == "\"etag-stable-304\"" -> {
                            stable304Calls++
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(304)
                                .message("Not Modified")
                                .body("".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        url.contains("/repos/org/pre-304/releases") && inm == "\"etag-pre-304\"" -> {
                            pre304Calls++
                            Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(304)
                                .message("Not Modified")
                                .body("".toResponseBody("application/json".toMediaType()))
                                .build()
                        }
                        else -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(500)
                            .message("Unexpected request: $url (If-None-Match=$inm)")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                }
                .build()

            val repo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager,
                cacheDirectory = cacheDir
            )
            val apps = listOf(
                AppInstalled(name = "Stable304", packageName = "com.example.stable304", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "Pre304", packageName = "com.example.pre304", version = "1.0.0", versionCode = 10L)
            )

            val firstResult = repo.updates(apps).first()
            assertEquals(1, stable304Calls)
            assertEquals(1, pre304Calls)
            assertEquals(0, firstResult.failedRequests)
            assertEquals(2, firstResult.updates.size)
            assertEquals(
                "HTTP 304 must not rewrite github_etag_cache.json",
                expectedMtime,
                cacheFile.lastModified()
            )
            assertTrue(
                "Cache file contents must remain untouched on HTTP 304",
                initialBytes.contentEquals(cacheFile.readBytes())
            )

            // Immediate follow-up within WARM_CACHE_WINDOW_MS must reuse in-memory updated timestamp
            val warmResult = repo.updates(apps).first()
            assertEquals(1, stable304Calls)
            assertEquals(1, pre304Calls)
            assertEquals(2, warmResult.updates.size)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun testGitHubCacheUnchangedGraphQlFollowUpDoesNotRewriteCacheFile() = runBlocking {
        SourceHealthTracker.clear()
        val cacheDir = Files.createTempDirectory("gh_graphql_noop_write").toFile()
        try {
            val expectedHex = "b".repeat(64)
            val staleTimestamp = System.currentTimeMillis() - 120_000L
            val seedJson = """
                {
                  "org/gql-same": {
                    "etag": "\"etag-gql-same\"",
                    "timestamp": $staleTimestamp,
                    "release": {
                      "tag_name": "v2.0.0",
                      "name": "v2.0.0",
                      "body": "Unchanged notes",
                      "published_at": "2026-12-10T10:00:00Z",
                      "draft": false,
                      "prerelease": false,
                      "assets": [
                        {
                          "name": "app-universal.apk",
                          "size": 4096,
                          "browser_download_url": "https://github.com/org/gql-same/releases/download/v2.0.0/app-universal.apk",
                          "digest": "sha256:$expectedHex"
                        }
                      ]
                    },
                    "assetsTruncated": false
                  }
                }
            """.trimIndent()
            val cacheFile = File(cacheDir, "github_etag_cache.json")
            cacheFile.writeText(seedJson, Charsets.UTF_8)
            val sentinelMtime = System.currentTimeMillis() - 60_000L
            assertTrue(cacheFile.setLastModified(sentinelMtime))
            val expectedMtime = cacheFile.lastModified()

            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.githubToken.put("ghp_test_token_noop")
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("com.example.gqlsame", RepoBinding(type = "github", repo = "org/gql-same"))

            var graphQlCalls = 0
            var responseTag = "v2.0.0"
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    if (req.url.toString() == "https://api.github.com/graphql") {
                        graphQlCalls++
                        val body = """
                            {
                              "data": {
                                "r0": {
                                  "latestRelease": {
                                    "tagName": "$responseTag",
                                    "name": "$responseTag",
                                    "description": "Unchanged notes",
                                    "isDraft": false,
                                    "isPrerelease": false,
                                    "publishedAt": "2026-12-10T10:00:00Z",
                                    "releaseAssets": {
                                      "pageInfo": { "hasNextPage": false },
                                      "nodes": [
                                        {
                                          "name": "app-universal.apk",
                                          "downloadUrl": "https://github.com/org/gql-same/releases/download/$responseTag/app-universal.apk",
                                          "size": 4096,
                                          "digest": "sha256:$expectedHex"
                                        },
                                        {
                                          "name": "source-code.tar.gz",
                                          "downloadUrl": "https://github.com/org/gql-same/releases/download/$responseTag/source-code.tar.gz",
                                          "size": 999999
                                        }
                                      ]
                                    }
                                  }
                                }
                              }
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    } else {
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(500)
                            .message("Unexpected REST call: ${req.url}")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                }
                .build()

            val repo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager,
                cacheDirectory = cacheDir
            )
            val apps = listOf(
                AppInstalled(name = "GqlSame", packageName = "com.example.gqlsame", version = "1.0.0", versionCode = 10L)
            )

            // Unchanged GraphQL response (even with non-APK asset filtered out) must NOT rewrite disk cache
            val firstResult = repo.updates(apps).first()
            assertEquals(1, graphQlCalls)
            assertEquals(0, firstResult.failedRequests)
            assertEquals(1, firstResult.updates.size)
            assertEquals(
                "Unchanged GraphQL response must not rewrite github_etag_cache.json",
                expectedMtime,
                cacheFile.lastModified()
            )

            // Immediate follow-up within WARM_CACHE_WINDOW_MS must skip GraphQL via refreshed in-memory timestamp
            val warmResult = repo.updates(apps).first()
            assertEquals(1, graphQlCalls)
            assertEquals(1, warmResult.updates.size)

            // Changed GraphQL response on a fresh repository instance MUST rewrite disk cache
            responseTag = "v2.1.0"
            val freshRepo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager,
                cacheDirectory = cacheDir
            )
            val changedResult = freshRepo.updates(apps).first()
            assertEquals(2, graphQlCalls)
            assertEquals("2.1.0", changedResult.updates.first().version)
            assertTrue(
                "Changed GraphQL release must persist updated cache to disk",
                cacheFile.lastModified() != expectedMtime
            )
            val persisted = JsonParser.parseString(cacheFile.readText(Charsets.UTF_8)).asJsonObject
            assertEquals(
                "v2.1.0",
                persisted.getAsJsonObject("org/gql-same").getAsJsonObject("release").get("tag_name").asString
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun testGitHubPreReleaseCacheCompactsBodyFiltersAssetsPreservesSidecarsAndAvoidsDuplication() = runBlocking {
        SourceHealthTracker.clear()
        val cacheDir = Files.createTempDirectory("gh_pre_compact").toFile()
        try {
            val expectedHex = "c".repeat(64)
            val hugeChangelog = "Changelog entry line.\n".repeat(500) // 11,000 chars
            val nonApkChangelog = "Desktop-only release notes.\n".repeat(300) // 8,400 chars

            val releasesJson = buildString {
                append("[")
                // Release 0: pre-release with APK, .apk.sha256, .apk.sha256sum, and several non-APK assets
                append(
                    """
                    {
                      "tag_name": "v3.0.0-beta.1",
                      "name": "v3.0.0-beta.1",
                      "body": ${gson.toJson(hugeChangelog)},
                      "published_at": "2026-12-12T10:00:00Z",
                      "draft": false,
                      "prerelease": true,
                      "assets": [
                        {
                          "name": "app-3.0.0-beta.1-universal.apk",
                          "size": 5242880,
                          "browser_download_url": "https://github.com/org/compact-app/releases/download/v3.0.0-beta.1/app-3.0.0-beta.1-universal.apk",
                          "content_type": "application/vnd.android.package-archive"
                        },
                        {
                          "name": "app-3.0.0-beta.1-universal.apk.sha256",
                          "size": 96,
                          "browser_download_url": "https://github.com/org/compact-app/releases/download/v3.0.0-beta.1/app-3.0.0-beta.1-universal.apk.sha256",
                          "content_type": "text/plain"
                        },
                        {
                          "name": "app-3.0.0-beta.1-universal.apk.sha256sum",
                          "size": 96,
                          "browser_download_url": "https://github.com/org/compact-app/releases/download/v3.0.0-beta.1/app-3.0.0-beta.1-universal.apk.sha256sum",
                          "content_type": "text/plain"
                        },
                        {
                          "name": "desktop-linux-x86_64.AppImage",
                          "size": 45000000,
                          "browser_download_url": "https://github.com/org/compact-app/releases/download/v3.0.0-beta.1/desktop-linux-x86_64.AppImage",
                          "content_type": "application/octet-stream"
                        },
                        {
                          "name": "checksums.txt",
                          "size": 512,
                          "browser_download_url": "https://github.com/org/compact-app/releases/download/v3.0.0-beta.1/checksums.txt",
                          "content_type": "text/plain"
                        }
                      ]
                    }
                    """.trimIndent()
                )
                // Releases 1..5: non-APK releases that should be dropped from cache
                for (i in 1..5) {
                    append(",")
                    append(
                        """
                        {
                          "tag_name": "v2.9.$i",
                          "name": "v2.9.$i",
                          "body": ${gson.toJson(nonApkChangelog)},
                          "published_at": "2026-12-0${i}T10:00:00Z",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            {
                              "name": "desktop-v2.9.$i.zip",
                              "size": 20000000,
                              "browser_download_url": "https://github.com/org/compact-app/releases/download/v2.9.$i/desktop-v2.9.$i.zip",
                              "content_type": "application/zip"
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                }
                // Release 6: older stable release with an APK
                append(",")
                append(
                    """
                    {
                      "tag_name": "v2.8.0",
                      "name": "v2.8.0",
                      "body": ${gson.toJson(hugeChangelog)},
                      "published_at": "2026-11-20T10:00:00Z",
                      "draft": false,
                      "prerelease": false,
                      "assets": [
                        {
                          "name": "app-2.8.0-universal.apk",
                          "size": 5000000,
                          "browser_download_url": "https://github.com/org/compact-app/releases/download/v2.8.0/app-2.8.0-universal.apk",
                          "content_type": "application/vnd.android.package-archive"
                        }
                      ]
                    }
                    """.trimIndent()
                )
                append("]")
            }

            val noApkReleasesJson = """
                [
                  {
                    "tag_name": "v1.0.0-beta.1",
                    "name": "v1.0.0-beta.1",
                    "body": ${gson.toJson(nonApkChangelog)},
                    "published_at": "2026-12-10T10:00:00Z",
                    "draft": false,
                    "prerelease": true,
                    "assets": [
                      {
                        "name": "source.tar.gz",
                        "size": 10000,
                        "browser_download_url": "https://github.com/org/no-apk-app/releases/download/v1.0.0-beta.1/source.tar.gz",
                        "content_type": "application/gzip"
                      }
                    ]
                  },
                  {
                    "tag_name": "v0.9.0",
                    "name": "v0.9.0",
                    "body": "Older release",
                    "published_at": "2026-12-01T10:00:00Z",
                    "draft": false,
                    "prerelease": false,
                    "assets": []
                  }
                ]
            """.trimIndent()

            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.setAppPreReleaseOverride("com.example.compact", PreReleaseOverride.ALLOW)
            prefs.setAppPreReleaseOverride("com.example.noapk", PreReleaseOverride.ALLOW)
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("com.example.compact", RepoBinding(type = "github", repo = "org/compact-app"))
            mappingManager.setCustomBinding("com.example.noapk", RepoBinding(type = "github", repo = "org/no-apk-app"))

            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val url = req.url.toString()
                    when {
                        url.contains("/repos/org/compact-app/releases") -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("ETag", "\"etag-compact\"")
                            .body(releasesJson.toResponseBody("application/json".toMediaType()))
                            .build()
                        url.endsWith("/app-3.0.0-beta.1-universal.apk.sha256") -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("$expectedHex  app-3.0.0-beta.1-universal.apk\n".toResponseBody("text/plain".toMediaType()))
                            .build()
                        url.contains("/repos/org/no-apk-app/releases") -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("ETag", "\"etag-noapk\"")
                            .body(noApkReleasesJson.toResponseBody("application/json".toMediaType()))
                            .build()
                        else -> Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(404)
                            .message("Not Found")
                            .body("".toResponseBody("text/plain".toMediaType()))
                            .build()
                    }
                }
                .build()

            val repo = GitHubRepository(
                context = null,
                okHttpClient = client,
                gson = gson,
                prefs = prefs,
                repoMappingManager = mappingManager,
                cacheDirectory = cacheDir
            )
            val apps = listOf(
                AppInstalled(name = "Compact", packageName = "com.example.compact", version = "1.0.0", versionCode = 10L),
                AppInstalled(name = "NoApk", packageName = "com.example.noapk", version = "1.0.0", versionCode = 10L)
            )

            val result = repo.updates(apps).first()
            assertEquals(0, result.failedRequests)
            assertEquals(1, result.updates.size)
            val update = result.updates.first()
            assertEquals("3.0.0-beta.1", update.version)
            assertEquals(expectedHex, (update.link as Link.Url).expectedSha256)
            assertTrue("whatsNew should remain populated and capped", update.whatsNew.length in 1..2_048)

            val cacheFile = File(cacheDir, "github_etag_cache.json")
            assertTrue(cacheFile.isFile)
            val persistedBytes = cacheFile.length()
            val persistedJson = cacheFile.readText(Charsets.UTF_8)
            val persistedObj = JsonParser.parseString(persistedJson).asJsonObject

            val compactEntry = persistedObj.getAsJsonObject("org/compact-app#pre")
            assertNotNull(compactEntry)
            val duplicatedRelease = compactEntry.get("release")
            assertTrue(
                "Pre-release cache entry must not duplicate first release in 'release' field",
                duplicatedRelease == null || duplicatedRelease.isJsonNull
            )
            val cachedReleases = compactEntry.getAsJsonArray("releases")
            assertEquals("Only releases with APK assets should be cached", 2, cachedReleases.size())

            val firstCached = cachedReleases[0].asJsonObject
            assertEquals(2_048, firstCached.get("body").asString.length)
            val firstAssets = firstCached.getAsJsonArray("assets")
            val assetNames = firstAssets.map { it.asJsonObject.get("name").asString }
            assertEquals(
                listOf(
                    "app-3.0.0-beta.1-universal.apk",
                    "app-3.0.0-beta.1-universal.apk.sha256",
                    "app-3.0.0-beta.1-universal.apk.sha256sum"
                ),
                assetNames
            )
            firstAssets.forEach { elem ->
                assertFalse(
                    "content_type must be omitted from cached assets",
                    elem.asJsonObject.has("content_type")
                )
            }

            // Fallback when no release has APK assets: keep first compacted non-draft release only
            val noApkEntry = persistedObj.getAsJsonObject("org/no-apk-app#pre")
            assertNotNull(noApkEntry)
            val noApkDup = noApkEntry.get("release")
            assertTrue(noApkDup == null || noApkDup.isJsonNull)
            val noApkList = noApkEntry.getAsJsonArray("releases")
            assertEquals("Fallback should retain first non-draft release when none has APKs", 1, noApkList.size())
            assertEquals("v1.0.0-beta.1", noApkList[0].asJsonObject.get("tag_name").asString)
            assertEquals(2_048, noApkList[0].asJsonObject.get("body").asString.length)
            assertEquals(0, noApkList[0].asJsonObject.getAsJsonArray("assets").size())

            assertTrue(
                "Compacted cache file should be drastically smaller than raw responses (was $persistedBytes bytes)",
                persistedBytes < 10_000L
            )
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    // =========================================================================
    // CLUSTER B & #1 REGRESSION TESTS (#1, #2, #5, #10)
    // =========================================================================

    @Test
    fun testInactiveGitHubAndGitLabReturnZeroSuccessfulRequests() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val failClient = OkHttpClient.Builder().addInterceptor {
            error("Network should not be called when no apps are mapped")
        }.build()

        val ghRepo = GitHubRepository(context = null, okHttpClient = failClient, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
        val glRepo = GitLabRepository(context = null, okHttpClient = failClient, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
        val unmapped = listOf(AppInstalled(name = "Unmapped", packageName = "com.example.unmapped.xyz", version = "1.0.0", versionCode = 1L))

        val ghResult = ghRepo.updates(unmapped).first()
        assertEquals(0, ghResult.successfulRequests)
        assertEquals(0, ghResult.failedRequests)

        val glResult = glRepo.updates(unmapped).first()
        assertEquals(0, glResult.successfulRequests)
        assertEquals(0, glResult.failedRequests)
    }

    @Test
    fun testGitHubAtomFallbackHandlesSlashTagsViaLinkAndIdWithoutPercent2FEncoding() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.slashlink", RepoBinding(type = "github", repo = "org/mono-link"))
        mappingManager.setCustomBinding("com.example.slashid", RepoBinding(type = "github", repo = "org/mono-id"))

        val requestedExpandedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            when {
                url.startsWith("https://api.github.com/") -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(403)
                    .message("Forbidden")
                    .header("x-ratelimit-remaining", "0")
                    .body("""{"message":"API rate limit exceeded"}""".toResponseBody("application/json".toMediaType()))
                    .build()
                url == "https://github.com/org/mono-link/releases.atom" -> {
                    val xml = """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <feed xmlns="http://www.w3.org/2005/Atom">
                          <entry>
                            <id>tag:github.com,2008:Repository/99/android/..%2Fv9.9.9</id>
                            <link rel="alternate" href="https://github.com/org/mono-link/releases/tag/android%2F..%2Fv9.9.9"/>
                            <title>traversal</title>
                            <updated>2026-12-12T10:00:00Z</updated>
                          </entry>
                          <entry>
                            <id>tag:github.com,2008:Repository/99/android/v2.0.0</id>
                            <link rel="alternate" href="https://github.com/org/mono-link/releases/tag/android%2Fv2.0.0"/>
                            <title>android/v2.0.0</title>
                            <updated>2026-12-11T10:00:00Z</updated>
                          </entry>
                        </feed>
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(xml.toResponseBody("application/atom+xml".toMediaType()))
                        .build()
                }
                url == "https://github.com/org/mono-id/releases.atom" -> {
                    // Entry without <link> element forces multi-part <id> fallback
                    val xml = """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <feed xmlns="http://www.w3.org/2005/Atom">
                          <entry>
                            <id>tag:github.com,2008:Repository/12345/mobile/android/v3.1.0</id>
                            <title>mobile/android/v3.1.0</title>
                            <updated>2026-12-11T10:00:00Z</updated>
                          </entry>
                        </feed>
                    """.trimIndent()
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(xml.toResponseBody("application/atom+xml".toMediaType()))
                        .build()
                }
                url == "https://github.com/org/mono-link/releases/expanded_assets/android/v2.0.0" -> {
                    requestedExpandedUrls.add(url)
                    val html = """<html><body><a href="/org/mono-link/releases/download/android/v2.0.0/app-universal.apk">app-universal.apk</a></body></html>"""
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(html.toResponseBody("text/html".toMediaType()))
                        .build()
                }
                url == "https://github.com/org/mono-id/releases/expanded_assets/mobile/android/v3.1.0" -> {
                    requestedExpandedUrls.add(url)
                    val html = """<html><body><a href="/org/mono-id/releases/download/mobile/android/v3.1.0/app-universal.apk">app-universal.apk</a></body></html>"""
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(html.toResponseBody("text/html".toMediaType()))
                        .build()
                }
                else -> Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(404)
                    .message("Not Found: $url")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            }
        }.build()

        val repo = GitHubRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
        val result = repo.updates(
            listOf(
                AppInstalled(name = "SlashLink", packageName = "com.example.slashlink", version = "1.0.0", versionCode = 1L),
                AppInstalled(name = "SlashId", packageName = "com.example.slashid", version = "1.0.0", versionCode = 1L)
            )
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(2, result.updates.size)
        assertEquals("2.0.0", result.updates.first { it.packageName == "com.example.slashlink" }.version)
        assertEquals("mobile/android/v3.1.0", result.updates.first { it.packageName == "com.example.slashid" }.version)
        assertTrue(requestedExpandedUrls.contains("https://github.com/org/mono-link/releases/expanded_assets/android/v2.0.0"))
        assertTrue(requestedExpandedUrls.contains("https://github.com/org/mono-id/releases/expanded_assets/mobile/android/v3.1.0"))
        assertTrue(requestedExpandedUrls.none { it.contains("%2F", ignoreCase = true) })
    }

    @Test
    fun testGitHubStableMaintenanceBranchFallbackMakeLatestFalseUrlPreFilterAndQuotaGuard() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.maint", RepoBinding(type = "github", repo = "org/maint-repo"))
        mappingManager.setCustomBinding("com.example.uptodate", RepoBinding(type = "github", repo = "org/uptodate-repo"))
        mappingManager.setCustomBinding("com.example.nolatest", RepoBinding(type = "github", repo = "org/no-latest-repo"))
        mappingManager.setCustomBinding("com.example.mixedhost", RepoBinding(type = "github", repo = "org/mixed-host-repo"))

        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            requestedUrls.add(url)
            when {
                // Maintenance branch: /releases/latest is older backport 1.9.4, /releases has 2.0.1
                url.endsWith("/repos/org/maint-repo/releases/latest") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(
                        """
                        {
                          "tag_name": "v1.9.4",
                          "name": "v1.9.4",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/maint-repo/releases/download/v1.9.4/app-universal.apk", "size": 1000 }
                          ]
                        }
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    ).build()
                url.contains("/repos/org/maint-repo/releases?per_page=20") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(
                        """
                        [
                          {
                            "tag_name": "v1.9.4",
                            "name": "v1.9.4",
                            "draft": false,
                            "prerelease": false,
                            "assets": [
                              { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/maint-repo/releases/download/v1.9.4/app-universal.apk", "size": 1000 }
                            ]
                          },
                          {
                            "tag_name": "v2.0.1",
                            "name": "v2.0.1",
                            "draft": false,
                            "prerelease": false,
                            "assets": [
                              { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/maint-repo/releases/download/v2.0.1/app-universal.apk", "size": 1200 }
                            ]
                          }
                        ]
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    ).build()

                // Up-to-date app: installed 2.0.0 == latest 2.0.0 -> MUST NOT call /releases?per_page=20!
                url.endsWith("/repos/org/uptodate-repo/releases/latest") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(
                        """
                        {
                          "tag_name": "v2.0.0",
                          "name": "v2.0.0",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/uptodate-repo/releases/download/v2.0.0/app-universal.apk", "size": 1000 }
                          ]
                        }
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    ).build()

                // make_latest=false: /releases/latest returns 404, /releases?per_page=20 has stable v3.0.0
                url.endsWith("/repos/org/no-latest-repo/releases/latest") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                    .body("""{"message":"Not Found"}""".toResponseBody("application/json".toMediaType()))
                    .build()
                url.contains("/repos/org/no-latest-repo/releases?per_page=20") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(
                        """
                        [
                          {
                            "tag_name": "v3.0.0",
                            "name": "v3.0.0",
                            "draft": false,
                            "prerelease": false,
                            "assets": [
                              { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/no-latest-repo/releases/download/v3.0.0/app-universal.apk", "size": 1500 }
                            ]
                          }
                        ]
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    ).build()

                // Mixed host assets: untrusted host APK must be filtered out before findBestApk so trusted universal wins
                url.endsWith("/repos/org/mixed-host-repo/releases/latest") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(
                        """
                        {
                          "tag_name": "v4.0.0",
                          "name": "v4.0.0",
                          "draft": false,
                          "prerelease": false,
                          "assets": [
                            { "name": "app-arm64-v8a.apk", "browser_download_url": "https://evil.example/app-arm64-v8a.apk", "size": 1000 },
                            { "name": "app-universal.apk", "browser_download_url": "https://github.com/org/mixed-host-repo/releases/download/v4.0.0/app-universal.apk", "size": 1200 }
                          ]
                        }
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    ).build()

                else -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                    .body("{}".toResponseBody("application/json".toMediaType())).build()
            }
        }.build()

        val repo = GitHubRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
        val result = repo.updates(
            listOf(
                AppInstalled(name = "Maint", packageName = "com.example.maint", version = "2.0.0", versionCode = 20L),
                AppInstalled(name = "UpToDate", packageName = "com.example.uptodate", version = "2.0.0", versionCode = 20L),
                AppInstalled(name = "NoLatest", packageName = "com.example.nolatest", version = "2.0.0", versionCode = 20L),
                AppInstalled(name = "MixedHost", packageName = "com.example.mixedhost", version = "3.0.0", versionCode = 30L)
            )
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals("2.0.1", result.updates.firstOrNull { it.packageName == "com.example.maint" }?.version)
        assertNull("Up-to-date app must not have update", result.updates.firstOrNull { it.packageName == "com.example.uptodate" })
        assertTrue(
            "Up-to-date app (installed == latest) MUST NOT trigger extra /releases?per_page=20 quota call! URLs=$requestedUrls",
            requestedUrls.none { it.contains("/repos/org/uptodate-repo/releases?per_page=") }
        )
        assertEquals("3.0.0", result.updates.firstOrNull { it.packageName == "com.example.nolatest" }?.version)
        val mixedUpdate = result.updates.firstOrNull { it.packageName == "com.example.mixedhost" }
        assertNotNull("Valid GitHub asset in same release must be selected after filtering untrusted host", mixedUpdate)
        assertEquals("4.0.0", mixedUpdate?.version)
        assertTrue((mixedUpdate?.link as Link.Url).link.contains("app-universal.apk"))
    }

    @Test
    fun testGitHubGraphQlLatestNullFallsBackToReleaseListForMakeLatestFalse() = runBlocking {
        SourceHealthTracker.clear()
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.githubToken.put("ghp_test_make_latest_false")
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        mappingManager.setCustomBinding("com.example.mlf", RepoBinding(type = "github", repo = "org/mlf-repo"))

        val requestedUrls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            requestedUrls.add(url)
            when {
                url == "https://api.github.com/graphql" -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"data":{"r0":{"latestRelease":null}}}""".toResponseBody("application/json".toMediaType()))
                    .build()
                url.contains("/repos/org/mlf-repo/releases?per_page=20") -> Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(
                        """
                        [
                          {
                            "tag_name": "v2.5.0",
                            "name": "v2.5.0",
                            "draft": false,
                            "prerelease": false,
                            "assets": [
                              { "name": "mlf-universal.apk", "browser_download_url": "https://github.com/org/mlf-repo/releases/download/v2.5.0/mlf-universal.apk", "size": 2000 }
                            ]
                          }
                        ]
                        """.trimIndent().toResponseBody("application/json".toMediaType())
                    ).build()
                else -> error("Unexpected request (should skip /releases/latest): $url")
            }
        }.build()

        val repo = GitHubRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
        val result = repo.updates(
            listOf(AppInstalled(name = "Mlf", packageName = "com.example.mlf", version = "1.0.0", versionCode = 1L))
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("2.5.0", result.updates.single().version)
        assertTrue(requestedUrls.none { it.endsWith("/releases/latest") })
    }

    @Test
    fun testGitLabAndGitHubPropagateHttp200MalformedJsonAndProtectGitLabEtagCache() = runBlocking {
        // 1. GitLab malformed HTML / truncated JSON / empty body / null all fail; valid [] succeeds without caching ETag
        val malformedPayloads = listOf(
            "<html><body>Maintenance</body></html>",
            """[{"tag_name": "v1.0"""",
            "",
            "null"
        )
        for (payload in malformedPayloads) {
            val prefs = Prefs(InMemoryPrefsBackend())
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("org.gl.bad", RepoBinding(type = "gitlab", repo = "org/bad", host = "gitlab.com"))
            var callCount = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                callCount++
                val req = chain.request()
                assertNull("Malformed payload must never poison ETag cache", req.header("If-None-Match"))
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("ETag", "\"etag-bad\"")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
            val repo = GitLabRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
            val result = repo.updates(
                listOf(AppInstalled(name = "BadGL", packageName = "org.gl.bad", version = "1.0.0", versionCode = 1L))
            ).first()
            assertEquals("Payload '$payload' must fail", 1, result.failedRequests)
            assertEquals(0, result.successfulRequests)
            assertEquals(1, callCount)
        }

        // Valid [] on GitLab succeeds with 0 updates and does NOT cache empty list under ETag
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("org.gl.empty", RepoBinding(type = "gitlab", repo = "org/empty", host = "gitlab.com"))
            var seenIfNoneMatch: String? = null
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                seenIfNoneMatch = req.header("If-None-Match")
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("ETag", "\"etag-empty\"")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
            val repo = GitLabRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
            val app = listOf(AppInstalled(name = "EmptyGL", packageName = "org.gl.empty", version = "1.0.0", versionCode = 1L))
            val first = repo.updates(app).first()
            assertEquals(0, first.failedRequests)
            assertEquals(1, first.successfulRequests)
            assertTrue(first.updates.isEmpty())

            // Second call must NOT send If-None-Match because empty list was not cached
            repo.updates(app).first()
            assertNull("Empty GitLab release list must not be cached under ETag", seenIfNoneMatch)
        }

        // 2. GitHub malformed JSON on both /releases/latest (stable) and /releases (pre-release) fails without triggering Atom fallback
        for (preRelease in listOf(false, true)) {
            for (payload in malformedPayloads) {
                val prefs = Prefs(InMemoryPrefsBackend())
                if (preRelease) {
                    prefs.setAppPreReleaseOverride("com.example.ghbad", PreReleaseOverride.ALLOW)
                }
                val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
                mappingManager.setCustomBinding("com.example.ghbad", RepoBinding(type = "github", repo = "org/ghbad"))
                var atomCalls = 0
                val client = OkHttpClient.Builder().addInterceptor { chain ->
                    val req = chain.request()
                    if (req.url.toString().endsWith(".atom")) atomCalls++
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(payload.toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()
                val repo = GitHubRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
                val result = repo.updates(
                    listOf(AppInstalled(name = "BadGH", packageName = "com.example.ghbad", version = "1.0.0", versionCode = 1L))
                ).first()
                assertEquals("GitHub pre=$preRelease payload '$payload' must fail", 1, result.failedRequests)
                assertEquals(0, result.successfulRequests)
                assertEquals("Parse error must not trigger Atom fallback", 0, atomCalls)
            }
        }

        // Valid [] on GitHub pre-release list succeeds cleanly with 0 updates
        run {
            val prefs = Prefs(InMemoryPrefsBackend())
            prefs.setAppPreReleaseOverride("com.example.ghempty", PreReleaseOverride.ALLOW)
            val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
            mappingManager.setCustomBinding("com.example.ghempty", RepoBinding(type = "github", repo = "org/ghempty"))
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("[]".toResponseBody("application/json".toMediaType()))
                    .build()
            }.build()
            val repo = GitHubRepository(context = null, okHttpClient = client, gson = gson, prefs = prefs, repoMappingManager = mappingManager)
            val result = repo.updates(
                listOf(AppInstalled(name = "EmptyGH", packageName = "com.example.ghempty", version = "1.0.0", versionCode = 1L))
            ).first()
            assertEquals(0, result.failedRequests)
            assertEquals(1, result.successfulRequests)
            assertTrue(result.updates.isEmpty())
        }
    }

    // =========================================================================
    // WAVE 2 REGRESSION TESTS (aab8d149, 82bd9f3c)
    // =========================================================================

    @Test
    fun testGitLabExtractBestApkLinkDecodesPercentEncodedFilenamesAndRejectsUnsafeDirectUrlWithoutFallthrough() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
        val repo = GitLabRepository(
            context = null,
            okHttpClient = OkHttpClient(),
            gson = gson,
            prefs = prefs,
            repoMappingManager = mappingManager
        )

        // 1. %20 encoded spaces in direct_asset_url enable ABI + FOSS flavor detection
        val encodedLinksRelease = GitLabReleaseDto(
            tag_name = "v5.0.0",
            assets = GitLabAssetsDto(
                count = 3,
                links = listOf(
                    GitLabLinkDto(
                        name = "Download x86",
                        url = "https://gitlab.com/org/app/releases/download",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/App%20x86_64%20foss.apk"
                    ),
                    GitLabLinkDto(
                        name = "Download arm64 gplay",
                        url = "https://gitlab.com/org/app/releases/download",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/App%20arm64-v8a%20gplay.apk"
                    ),
                    GitLabLinkDto(
                        name = "Download arm64 foss",
                        url = "https://gitlab.com/org/app/releases/download",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/App%20arm64-v8a%20foss.apk?inline=false#dl"
                    )
                )
            )
        )
        val bestEncoded = repo.extractBestApkLink(
            release = encodedLinksRelease,
            expectedHost = "gitlab.com",
            preferFossFlavor = true,
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(bestEncoded)
        assertEquals("Download arm64 foss", bestEncoded?.name)

        // 2. '+' is preserved literally and invalid '%ZZ' escape does not crash
        val plusAndInvalidPercentRelease = GitLabReleaseDto(
            tag_name = "v5.0.1",
            assets = GitLabAssetsDto(
                count = 2,
                links = listOf(
                    GitLabLinkDto(
                        name = "Plus APK",
                        url = "https://gitlab.com/org/app/uploads/App-1.0%2B2+3-arm64-v8a.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/App-1.0%2B2+3-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "Invalid Escape APK",
                        url = "https://gitlab.com/org/app/uploads/App%ZZ-universal.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/App%ZZ-universal.apk"
                    )
                )
            )
        )
        val bestPlus = repo.extractBestApkLink(
            release = plusAndInvalidPercentRelease,
            expectedHost = "gitlab.com",
            assetFilterRegex = """^App-1\.0\+2\+3-arm64-v8a\.apk$""",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(bestPlus)
        assertEquals("Plus APK", bestPlus?.name)

        // Malformed %ZZ escape does not crash Rfc3986Decoder and is cleanly rejected by URI validation
        assertEquals("App%ZZ-universal.apk", Rfc3986Decoder.decodeFileName("App%ZZ-universal.apk"))
        val bestInvalidEscape = repo.extractBestApkLink(
            release = plusAndInvalidPercentRelease,
            expectedHost = "gitlab.com",
            requiredSubstring = "App%ZZ",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNull("Malformed %ZZ URI must be cleanly rejected without crashing", bestInvalidEscape)

        // 3. Rejected direct_asset_url (%2F or %00) MUST reject link even when safeUrl or safeName looks valid
        val unsafeDirectUrlRelease = GitLabReleaseDto(
            tag_name = "v5.0.2",
            assets = GitLabAssetsDto(
                count = 3,
                links = listOf(
                    GitLabLinkDto(
                        name = "app-arm64-v8a.apk",
                        url = "https://gitlab.com/org/app/uploads/good-arm64-v8a.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/foo%2Fbar-arm64-v8a.apk"
                    ),
                    GitLabLinkDto(
                        name = "Download Nul",
                        url = "https://gitlab.com/org/app/uploads/good-arm64-v8a.apk",
                        direct_asset_url = "https://gitlab.com/org/app/uploads/app%00-arm64-v8a.apk"
                    ),
                    // Valid non-.apk redirect segment "download" in direct_asset_url still falls through to url filename
                    GitLabLinkDto(
                        name = "Download Universal",
                        url = "https://gitlab.com/org/app/uploads/App%20universal.apk",
                        direct_asset_url = "https://gitlab.com/org/app/releases/download"
                    )
                )
            )
        )
        val safeSelected = repo.extractBestApkLink(
            release = unsafeDirectUrlRelease,
            expectedHost = "gitlab.com",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(safeSelected)
        assertEquals("Download Universal", safeSelected?.name)

        // 4. Markdown fallback decodes %20 for ABI matching and drops %2F / %00 links
        val encodedMarkdownRelease = GitLabReleaseDto(
            tag_name = "v5.0.3",
            description = """
                - [slash](https://gitlab.com/org/app/uploads/foo%2Fbar-arm64-v8a.apk)
                - [nul](https://gitlab.com/org/app/uploads/app%00-arm64-v8a.apk)
                - [good](https://gitlab.com/org/app/uploads/My%20App%20arm64-v8a%20foss.apk)
                - [x86](https://gitlab.com/org/app/uploads/My%20App%20x86_64.apk)
            """.trimIndent(),
            assets = GitLabAssetsDto(count = 0, links = emptyList())
        )
        val bestMarkdown = repo.extractBestApkLink(
            release = encodedMarkdownRelease,
            expectedHost = "gitlab.com",
            preferFossFlavor = true,
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertNotNull(bestMarkdown)
        assertEquals("My App arm64-v8a foss.apk", bestMarkdown?.name)
        assertEquals(
            "https://gitlab.com/org/app/uploads/My%20App%20arm64-v8a%20foss.apk",
            bestMarkdown?.direct_asset_url
        )
    }

    @Test
    fun testReleaseAssetFilterRejectsRiscv64AndMipsOnArmAndX86AcceptsOnRiscv64AndAvoidsMipsisFalsePositive() {
        fun asset(name: String) = GitHubAssetDto(
            name = name,
            browser_download_url = "https://github.com/org/repo/releases/download/v1.0/$name",
            size = 16_000
        )

        val rareAbiApks = listOf(
            "app-riscv64.apk",
            "app-riscv-64.apk",
            "app-riscv_64.apk",
            "app-mips.apk",
            "app-mipsel.apk",
            "app-mips64.apk",
            "app-mips64el.apk"
        )

        // Rejected when alone on arm64-v8a and x86_64; universal wins if also present
        for (apkName in rareAbiApks) {
            assertNull(
                "Expected '$apkName' to be rejected on arm64-v8a",
                ReleaseAssetFilter.findBestApk(listOf(asset(apkName)), { it.name }, supportedAbis = arrayOf("arm64-v8a"))
            )
            assertNull(
                "Expected '$apkName' to be rejected on x86_64",
                ReleaseAssetFilter.findBestApk(listOf(asset(apkName)), { it.name }, supportedAbis = arrayOf("x86_64"))
            )
            assertEquals(
                "app-universal.apk",
                ReleaseAssetFilter.findBestApk(
                    listOf(asset(apkName), asset("app-universal.apk")),
                    { it.name },
                    supportedAbis = arrayOf("arm64-v8a")
                )?.name
            )
        }

        // Positive match on riscv64 device beats universal
        for (riscvName in listOf("app-riscv64.apk", "app-riscv-64.apk", "app-riscv_64.apk")) {
            assertEquals(
                riscvName,
                ReleaseAssetFilter.findBestApk(
                    listOf(asset("app-universal.apk"), asset(riscvName)),
                    { it.name },
                    supportedAbis = arrayOf("riscv64")
                )?.name
            )
        }

        // False-positive guard: "mipsis-1.0.apk" must NOT be mistaken for mips ABI
        assertEquals(
            "mipsis-1.0.apk",
            ReleaseAssetFilter.findBestApk(
                listOf(asset("mipsis-1.0.apk")),
                { it.name },
                supportedAbis = arrayOf("arm64-v8a")
            )?.name
        )
    }
}
