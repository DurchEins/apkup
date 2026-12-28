package com.apkup.repository

import com.apkup.data.repomapping.GitHubAssetDto
import com.apkup.data.repomapping.GitHubReleaseDto
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ForgeReleaseSelectorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()

    @Test
    fun releaseAssetFilter_recognizesSlashColonParenthesizedAndHyphenatedPreReleaseTags() {
        val cases = listOf(
            "beta/1.2.3" to ReleaseAssetFilter.PreReleaseChannel.BETA,
            "rc:1.2.3" to ReleaseAssetFilter.PreReleaseChannel.RC,
            "1.2.3 (beta)" to ReleaseAssetFilter.PreReleaseChannel.BETA,
            "1.2.3-rc.1" to ReleaseAssetFilter.PreReleaseChannel.RC,
            "alpha/3.0.0" to ReleaseAssetFilter.PreReleaseChannel.ALPHA,
            "beta:3.0.0" to ReleaseAssetFilter.PreReleaseChannel.BETA,
            "nightly/v4.0.0" to ReleaseAssetFilter.PreReleaseChannel.NIGHTLY
        )

        for ((tag, expectedChannel) in cases) {
            assertTrue("Expected $tag to be detected as pre-release", ReleaseAssetFilter.isPreReleaseVersion(tag))
            assertEquals("Expected $tag to classify as $expectedChannel", expectedChannel, ReleaseAssetFilter.classifyPreReleaseChannel(tag))
            val parsed = ReleaseAssetFilter.parseSemVer(tag)
            assertNotNull("Expected $tag to preserve preRelease in ParsedSemVer", parsed.preRelease)
            assertTrue("Expected $tag to parse numeric segments", parsed.segments.isNotEmpty())
        }

        // Non-prerelease prefixes with / or : remain stable and are still stripped
        assertEquals("1.2.3", ReleaseAssetFilter.cleanVersionString("release/1.2.3"))
        assertEquals("1.2.3", ReleaseAssetFilter.cleanVersionString("android:1.2.3"))
        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("release/1.2.3"))
        assertFalse(ReleaseAssetFilter.isPreReleaseVersion("android:1.2.3"))
        assertNull(ReleaseAssetFilter.classifyPreReleaseChannel("release/1.2.3"))
    }

    @Test
    fun releaseAssetFilter_compareVersions_matchesSemVerAndBareBuildNumberRules() {
        assertTrue(ReleaseAssetFilter.compareVersions("2.0.0", "1.9.1") > 0)
        assertTrue(ReleaseAssetFilter.compareVersions("1.9.1", "2.0.0") < 0)
        assertEquals(0, ReleaseAssetFilter.compareVersions("v1.0.0", "1.0"))

        assertTrue(ReleaseAssetFilter.compareVersions("1.2.3", "1.2.3-rc.1") > 0)
        assertTrue(ReleaseAssetFilter.compareVersions("1.2.3-rc.1", "1.2.3-beta.10") > 0)
        assertTrue(ReleaseAssetFilter.compareVersions("1.2.3-beta.10", "1.2.3-beta.2") > 0)
        assertTrue(ReleaseAssetFilter.compareVersions("beta/1.2.3", "alpha/1.2.3") > 0)
        assertTrue(ReleaseAssetFilter.compareVersions("rc:1.2.3", "beta/1.2.3") > 0)

        // Bare build-number guard is symmetric
        assertTrue(ReleaseAssetFilter.compareVersions("v2026072802", "2.4.0") < 0)
        assertTrue(ReleaseAssetFilter.compareVersions("2.4.0", "v2026072802") > 0)
        assertTrue(ReleaseAssetFilter.compareVersions("2026072802", "2026072801") > 0)
    }

    @Test
    fun forgeReleaseSelector_picksHighestSemVerRegardlessOfOrderAndBlocksUnmarkedPreReleasesInStableMode() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val policy = PreReleasePolicy(prefs)

        val backportFirst = listOf(
            GitHubReleaseDto(
                tag_name = "v2.1.0-beta.1",
                draft = false,
                prerelease = false, // unmarked pre-release!
                assets = listOf(GitHubAssetDto("app-2.1.0-beta.1-arm64-v8a.apk", 1000L, "https://example.com/beta.apk"))
            ),
            GitHubReleaseDto(
                tag_name = "beta/2.2.0",
                draft = false,
                prerelease = false, // unmarked slash pre-release!
                assets = listOf(GitHubAssetDto("app-2.2.0-arm64-v8a.apk", 1000L, "https://example.com/beta2.apk"))
            ),
            GitHubReleaseDto(
                tag_name = "v3.0.0",
                draft = true, // draft must be ignored
                prerelease = false,
                assets = listOf(GitHubAssetDto("app-3.0.0-arm64-v8a.apk", 1000L, "https://example.com/draft.apk"))
            ),
            GitHubReleaseDto(
                tag_name = "v1.9.1",
                draft = false,
                prerelease = false,
                assets = listOf(GitHubAssetDto("app-1.9.1-arm64-v8a.apk", 1000L, "https://example.com/191.apk"))
            ),
            GitHubReleaseDto(
                tag_name = "v2.0.0",
                draft = false,
                prerelease = false,
                assets = listOf(GitHubAssetDto("app-2.0.0-arm64-v8a.apk", 1000L, "https://example.com/200.apk"))
            )
        )

        val selected = ForgeReleaseSelector.selectBestWithAssetFilter(
            releases = backportFirst,
            preReleasePolicy = policy,
            packageName = "org.example.app",
            installedVersion = "1.5.0",
            supportedAbis = arrayOf("arm64-v8a"),
            isDraft = { it.draft },
            isExplicitPreRelease = { it.prerelease },
            versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
            assetsOf = { it.safeAssets },
            assetFilename = { it.safeName }
        )

        assertNotNull(selected)
        assertEquals("2.0.0", selected!!.cleanVersion)
        assertEquals("v2.0.0", selected.release.tag_name)
    }

    @Test
    fun forgeReleaseSelector_respectsBetaChannelAndBlocksAlphaWithSlashAndColonTags() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            includePreReleasesGlobal.put(true)
            preReleaseChannels.put(listOf(ReleaseAssetFilter.PreReleaseChannel.BETA))
        }
        val policy = PreReleasePolicy(prefs)

        val releases = listOf(
            GitHubReleaseDto(
                tag_name = "alpha/3.1.0",
                draft = false,
                prerelease = true,
                assets = listOf(GitHubAssetDto("app-3.1.0-arm64-v8a.apk", 1000L, "https://example.com/alpha.apk"))
            ),
            GitHubReleaseDto(
                tag_name = "beta:3.0.0",
                draft = false,
                prerelease = true,
                assets = listOf(GitHubAssetDto("app-3.0.0-arm64-v8a.apk", 1000L, "https://example.com/beta.apk"))
            )
        )

        val selected = ForgeReleaseSelector.selectBestWithAssetFilter(
            releases = releases,
            preReleasePolicy = policy,
            packageName = "org.example.betaapp",
            installedVersion = "2.0.0",
            supportedAbis = arrayOf("arm64-v8a"),
            isDraft = { it.draft },
            isExplicitPreRelease = { it.prerelease },
            versionOrTag = { it.safeTagName.ifBlank { it.safeName } },
            assetsOf = { it.safeAssets },
            assetFilename = { it.safeName }
        )

        assertNotNull(selected)
        assertEquals("beta:3.0.0", selected!!.release.tag_name)
    }

    @Test
    fun gitHubRepository_stablePathRejectsUnmarkedBetaFromLatestAndFallsBackToStableRelease() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson).apply {
            setCustomBinding("org.example.ghstable", RepoBinding(type = "github", repo = "org/app"))
        }

        val requestedUrls = mutableListOf<String>()
        val latestUnmarkedBeta = """
            {
              "tag_name": "v2.0.0-beta.1",
              "name": "v2.0.0-beta.1",
              "draft": false,
              "prerelease": false,
              "published_at": "2026-12-20T10:00:00Z",
              "assets": [
                {
                  "name": "app-2.0.0-beta.1-universal.apk",
                  "size": 4096,
                  "browser_download_url": "https://github.com/org/app/releases/download/v2.0.0-beta.1/app-2.0.0-beta.1-universal.apk"
                }
              ]
            }
        """.trimIndent()
        val releaseListJson = """
            [
              {
                "tag_name": "v2.0.0-beta.1",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "app-2.0.0-beta.1-universal.apk",
                    "size": 4096,
                    "browser_download_url": "https://github.com/org/app/releases/download/v2.0.0-beta.1/app-2.0.0-beta.1-universal.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.8.5",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "app-1.8.5-universal.apk",
                    "size": 4096,
                    "browser_download_url": "https://github.com/org/app/releases/download/v1.8.5/app-1.8.5-universal.apk"
                  }
                ]
              },
              {
                "tag_name": "v1.9.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "app-1.9.0-universal.apk",
                    "size": 4096,
                    "browser_download_url": "https://github.com/org/app/releases/download/v1.9.0/app-1.9.0-universal.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                requestedUrls.add(url)
                val body = if (url.endsWith("/releases/latest")) latestUnmarkedBeta else releaseListJson
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager
        )
        val result = repo.updates(
            listOf(AppInstalled("GH Stable", "org.example.ghstable", "1.0.0", 10L))
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("1.9.0", result.updates.single().version)
        assertTrue("Expected /releases/latest to be tried first", requestedUrls.first().endsWith("/releases/latest"))
        assertTrue("Expected fallback to /releases list", requestedUrls.any { it.contains("/releases?per_page=") })
    }

    @Test
    fun gitHubRepository_atomFallbackSelectsHighestSemVerOverBackportAndBlocksPreReleases() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson).apply {
            setCustomBinding("org.example.ghatom", RepoBinding(type = "github", repo = "org/atom-semver"))
        }

        val atomXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/1/beta%2F2.1.0</id>
                <link rel="alternate" href="https://github.com/org/atom-semver/releases/tag/beta%2F2.1.0"/>
                <title>beta/2.1.0</title>
                <updated>2026-12-22T10:00:00Z</updated>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/1/v1.9.1</id>
                <link rel="alternate" href="https://github.com/org/atom-semver/releases/tag/v1.9.1"/>
                <title>v1.9.1</title>
                <updated>2026-12-21T10:00:00Z</updated>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/1/v2.0.0</id>
                <link rel="alternate" href="https://github.com/org/atom-semver/releases/tag/v2.0.0"/>
                <title>v2.0.0</title>
                <updated>2026-12-20T10:00:00Z</updated>
              </entry>
            </feed>
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.startsWith("https://api.github.com/") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(403).message("Forbidden")
                        .header("x-ratelimit-remaining", "0")
                        .body("{\"message\":\"API rate limit exceeded\"}".toResponseBody("application/json".toMediaType()))
                        .build()
                    url.endsWith("/releases.atom") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(atomXml.toResponseBody("application/atom+xml".toMediaType()))
                        .build()
                    url.contains("/expanded_assets/v1.9.1") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""<html><body><a href="/org/atom-semver/releases/download/v1.9.1/app-1.9.1-universal.apk">apk</a></body></html>""".toResponseBody("text/html".toMediaType()))
                        .build()
                    url.contains("/expanded_assets/v2.0.0") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""<html><body><a href="/org/atom-semver/releases/download/v2.0.0/app-2.0.0-universal.apk">apk</a></body></html>""".toResponseBody("text/html".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(404).message("Not Found")
                        .body("".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            })
            .build()

        val repo = GitHubRepository(
            context = null,
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager
        )
        val result = repo.updates(
            listOf(AppInstalled("GH Atom", "org.example.ghatom", "1.0.0", 10L))
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("2.0.0", result.updates.single().version)
    }

    @Test
    fun codebergRepository_appliesPreReleasePolicyAssetFilterRegexAbiAndSemVerOn200And304CacheHits() = runBlocking {
        val cacheDir = tempFolder.newFolder("cb-selector-cache")
        val prefs = Prefs(InMemoryPrefsBackend())
        val binding = RepoBinding(
            type = "codeberg",
            repo = "org/cb-app",
            host = "codeberg.org",
            assetFilter = "foss",
            assetFilterRegex = ".*-foss-.*\\.apk$"
        )
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson).apply {
            setCustomBinding("org.example.cbfilter", binding)
        }

        val releasesJson = """
            [
              {
                "tag_name": "beta/3.0.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-3.0.0-foss-universal.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/beta.apk" }
                ]
              },
              {
                "tag_name": "v2.5.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-2.5.0-foss-x86_64.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/x86.apk" },
                  { "name": "app-2.5.0-gplay-universal.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/gplay.apk" }
                ]
              },
              {
                "tag_name": "v1.9.1",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-1.9.1-foss-universal.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/191.apk" }
                ]
              },
              {
                "tag_name": "v2.0.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-2.0.0-foss-universal.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/200.apk" }
                ]
              }
            ]
        """.trimIndent()

        var requestCount = 0
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                requestCount++
                if (req.header("If-None-Match") == "\"cb-list-etag\"") {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(304).message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .header("ETag", "\"cb-list-etag\"")
                        .body(releasesJson.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val app = AppInstalled(
            name = "CB Filter",
            packageName = "org.example.cbfilter",
            version = "1.0.0",
            versionCode = 1L,
            installerPackageName = "org.fdroid.fdroid"
        )

        // First call: HTTP 200 -> caches full list, filters out beta/3.0.0 (PreReleasePolicy),
        // filters out v2.5.0 (x86_64 incompatible ABI + gplay fails assetFilter/regex),
        // and chooses v2.0.0 over chronologically newer backport v1.9.1.
        val repo1 = CodebergRepository(
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir,
            supportedAbisProvider = { arrayOf("arm64-v8a", "armeabi-v7a") }
        )
        val result1 = repo1.updates(listOf(app)).first()
        assertEquals(0, result1.failedRequests)
        assertEquals(1, result1.updates.size)
        assertEquals("2.0.0", result1.updates.single().version)

        // Second call (cold start): HTTP 304 -> re-evaluates full cached list with same filters
        val repo2 = CodebergRepository(
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir,
            supportedAbisProvider = { arrayOf("arm64-v8a", "armeabi-v7a") }
        )
        val result2 = repo2.updates(listOf(app)).first()
        assertEquals(0, result2.failedRequests)
        assertEquals(1, result2.updates.size)
        assertEquals("2.0.0", result2.updates.single().version)
        assertEquals(2, requestCount)
    }

    @Test
    fun codebergRepository_recoversGracefullyFromLegacySingleObjectCacheFile() = runBlocking {
        val cacheDir = tempFolder.newFolder("cb-legacy-cache")
        // Legacy format stored a single GitHubReleaseDto object under "value" instead of a JSON array
        val legacyCacheJson = """
            {
              "codeberg.org/org/legacy": {
                "etag": "\"old-etag\"",
                "value": {
                  "tag_name": "v1.5.0",
                  "draft": false,
                  "prerelease": false,
                  "assets": []
                },
                "timestamp": 1700000000000
              }
            }
        """.trimIndent()
        File(cacheDir, "codeberg_etag_cache.json").writeText(legacyCacheJson, Charsets.UTF_8)

        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson).apply {
            setCustomBinding("org.example.cblegacy", RepoBinding(type = "codeberg", repo = "org/legacy", host = "codeberg.org"))
        }

        val freshJson = """
            [
              {
                "tag_name": "v2.0.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-2.0.0-universal.apk", "size": 2048, "browser_download_url": "https://codeberg.org/attachments/app-2.0.0.apk" }
                ]
              }
            ]
        """.trimIndent()

        var capturedIfNoneMatch: String? = "unexpected"
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                capturedIfNoneMatch = req.header("If-None-Match")
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("ETag", "\"new-list-etag\"")
                    .body(freshJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = CodebergRepository(
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager,
            cacheDirectory = cacheDir
        )
        val result = repo.updates(
            listOf(AppInstalled("CB Legacy", "org.example.cblegacy", "1.0.0", 1L))
        ).first()

        assertNull("Legacy single-object cache must fall back to clean cache miss", capturedIfNoneMatch)
        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("2.0.0", result.updates.single().version)
    }

    @Test
    fun gitLabRepository_backportDoesNotDisplaceHigherSemVerRelease() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson).apply {
            setCustomBinding("org.example.glbackport", RepoBinding(type = "gitlab", repo = "team/app", host = "gitlab.com"))
        }

        val releasesJson = """
            [
              {
                "name": "rc:2.1.0",
                "tag_name": "rc:2.1.0",
                "upcoming_release": false,
                "released_at": "2026-12-22T10:00:00Z",
                "assets": {
                  "count": 1,
                  "links": [
                    {
                      "name": "app-2.1.0-rc.apk",
                      "url": "https://gitlab.com/team/app/uploads/app-2.1.0-rc.apk",
                      "direct_asset_url": "https://gitlab.com/team/app/uploads/app-2.1.0-rc.apk"
                    }
                  ]
                }
              },
              {
                "name": "v1.9.1",
                "tag_name": "v1.9.1",
                "upcoming_release": false,
                "released_at": "2026-12-21T10:00:00Z",
                "assets": {
                  "count": 1,
                  "links": [
                    {
                      "name": "app-1.9.1.apk",
                      "url": "https://gitlab.com/team/app/uploads/app-1.9.1.apk",
                      "direct_asset_url": "https://gitlab.com/team/app/uploads/app-1.9.1.apk"
                    }
                  ]
                }
              },
              {
                "name": "v2.0.0",
                "tag_name": "v2.0.0",
                "upcoming_release": false,
                "released_at": "2026-12-10T10:00:00Z",
                "assets": {
                  "count": 1,
                  "links": [
                    {
                      "name": "app-2.0.0.apk",
                      "url": "https://gitlab.com/team/app/uploads/app-2.0.0.apk",
                      "direct_asset_url": "https://gitlab.com/team/app/uploads/app-2.0.0.apk"
                    }
                  ]
                }
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(releasesJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = GitLabRepository(
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager
        )
        val result = repo.updates(
            listOf(AppInstalled("GL Backport", "org.example.glbackport", "1.5.0", 10L))
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("2.0.0", result.updates.single().version)
    }

    @Test
    fun codebergRepository_respectsPerAppPreReleaseOverrideAllowAndBlock() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            includePreReleasesGlobal.put(true)
            preReleaseChannels.put(listOf(ReleaseAssetFilter.PreReleaseChannel.BETA))
            appPreReleaseOverrides.put(
                mapOf(
                    "org.example.cbblocked" to PreReleaseOverride.BLOCK
                )
            )
        }
        val manager = RepoMappingManager(context = null, prefs = prefs, gson = gson).apply {
            setCustomBinding("org.example.cbblocked", RepoBinding(type = "codeberg", repo = "org/blocked", host = "codeberg.org"))
        }

        val releasesJson = """
            [
              {
                "tag_name": "beta/2.1.0",
                "draft": false,
                "prerelease": true,
                "assets": [
                  { "name": "app-2.1.0-beta-universal.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/beta.apk" }
                ]
              },
              {
                "tag_name": "v2.0.0",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "app-2.0.0-universal.apk", "size": 1000, "browser_download_url": "https://codeberg.org/attachments/stable.apk" }
                ]
              }
            ]
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(releasesJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val repo = CodebergRepository(
            okHttpClient = client,
            gson = gson,
            prefs = prefs,
            repoMappingManager = manager
        )
        val result = repo.updates(
            listOf(AppInstalled("CB Blocked", "org.example.cbblocked", "1.0.0", 1L))
        ).first()

        assertEquals(0, result.failedRequests)
        assertEquals(1, result.updates.size)
        assertEquals("2.0.0", result.updates.single().version)
    }
}
