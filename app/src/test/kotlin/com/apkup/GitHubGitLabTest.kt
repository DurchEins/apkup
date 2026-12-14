package com.apkup

import com.apkup.data.repomapping.GitHubAssetDto
import com.apkup.data.repomapping.GitHubReleaseDto
import com.apkup.data.repomapping.GitLabAssetsDto
import com.apkup.data.repomapping.GitLabLinkDto
import com.apkup.data.repomapping.GitLabReleaseDto
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.KnownRepoEntry
import com.apkup.repository.RepoMappingManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
}
