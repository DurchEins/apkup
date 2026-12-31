package com.apkup.repository

import androidx.lifecycle.viewModelScope
import com.apkup.data.selfupdate.GitHubAsset
import com.apkup.data.selfupdate.GitHubRelease
import com.apkup.data.selfupdate.SelfUpdateState
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.viewmodel.MainViewModel
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.HttpUrl.Companion.toHttpUrl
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class SelfUpdateRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val repo = SelfUpdateRepository(OkHttpClient(), Gson())

    @Test
    fun `parseVersion strips build number suffix from preRelease and supports 3-part versions`() {
        val parsed = repo.parseVersion("v1.39.3-Beta (148)")
        assertEquals(1, parsed.major)
        assertEquals(39, parsed.minor)
        assertEquals(3, parsed.patch)
        assertEquals("Beta", parsed.preRelease)
        assertEquals(148, parsed.buildNumber)
    }

    @Test
    fun `parseVersion supports 3 to 4 digit version segments and build numbers`() {
        val parsed = repo.parseVersion("v100.1234.5678-Beta (12345)")
        assertEquals(100, parsed.major)
        assertEquals(1234, parsed.minor)
        assertEquals(5678, parsed.patch)
        assertEquals("Beta", parsed.preRelease)
        assertEquals(12345, parsed.buildNumber)
    }

    @Test
    fun `isNewerVersion compares patch and 3 to 4 digit numbers accurately`() {
        assertTrue(repo.isNewerVersion("1.39.2-Beta (147)", "v1.39.3-Beta (148)"))
        assertFalse(repo.isNewerVersion("1.39.3-Beta (148)", "1.39.3-Beta (148)"))
        assertFalse(repo.isNewerVersion("1.39.3-Beta (148)", "1.39.2-Beta (147)"))
        assertTrue(repo.isNewerVersion("1.39.3-Beta (148)", "v1.39.10-Beta (155)"))
        assertTrue(repo.isNewerVersion("1.999.999-Beta (9999)", "1.1000.0-Beta (10000)"))
    }

    @Test
    fun `isNewerVersion uses buildNumber as tie-breaker when semantic version and preRelease match`() {
        assertTrue(repo.isNewerVersion("1.39.3-Beta (148)", "1.39.3-Beta (149)"))
        assertFalse(repo.isNewerVersion("1.39.3-Beta (148)", "1.39.3-Beta"))
    }

    @Test
    fun `parseVersion and isNewerVersion support non-Beta release formatting`() {
        val parsed = repo.parseVersion("1.43.1 (193)")
        assertEquals(1, parsed.major)
        assertEquals(43, parsed.minor)
        assertEquals(1, parsed.patch)
        assertEquals(null, parsed.preRelease)
        assertEquals(193, parsed.buildNumber)
        assertTrue(repo.isNewerVersion("1.43.0-Beta (192)", "1.43.1 (193)"))
        assertTrue(repo.isNewerVersion("1.43.1 (193)", "1.43.2 (194)"))
    }

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        apkUrl: String = "https://github.com/DurchEins/apkup/releases/download/$tag/ApkUp-$tag.apk",
        digest: String? = "sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    ): GitHubRelease = GitHubRelease(
        tag_name = tag,
        name = "ApkUp $tag",
        body = "Release notes for $tag",
        prerelease = prerelease,
        draft = draft,
        assets = listOf(
            GitHubAsset(
                name = "ApkUp-$tag.apk",
                size = 10_000_000L,
                browser_download_url = apkUrl,
                digest = digest
            )
        )
    )

    @Test
    fun `stable user with opt-in disabled ignores pre-releases even if prerelease flag was forgotten`() {
        val releases = listOf(
            release(tag = "v1.45.0-beta.2", prerelease = true),
            release(tag = "v1.45.0-beta.1", prerelease = false), // forgotten GitHub pre-release checkbox
            release(tag = "v1.45.0", prerelease = true), // tagged without suffix but flagged as pre-release
            release(tag = "v1.44.1", prerelease = false)
        )

        val selected = repo.selectNewestEligibleRelease(
            releases = releases,
            currentVersionName = "1.44.0 (203)",
            includePreReleases = false
        )
        assertNotNull(selected)
        assertEquals("v1.44.1", selected!!.second)
        assertFalse(repo.isPreReleaseRelease(selected.first, selected.second))
    }

    @Test
    fun `stable user with opt-in disabled gets null when only pre-releases are newer`() {
        val releases = listOf(
            release(tag = "v1.45.0-beta.1", prerelease = true),
            release(tag = "v1.45.0-alpha.3", prerelease = false),
            release(tag = "v1.44.0", prerelease = false)
        )

        val selected = repo.selectNewestEligibleRelease(
            releases = releases,
            currentVersionName = "1.44.0 (203)",
            includePreReleases = false
        )
        assertNull(selected)
    }

    @Test
    fun `stable user with opt-in enabled selects newest beta and sets isPreRelease via checkForUpdate`() = runBlocking {
        val releasesJson = """
            [
              {
                "tag_name": "v1.45.0-beta.2",
                "name": "ApkUp v1.45.0 Beta 2",
                "body": "Beta 2 notes",
                "prerelease": true,
                "draft": false,
                "assets": [
                  {
                    "name": "ApkUp-v1.45.0-beta.2.apk",
                    "size": 12345678,
                    "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v1.45.0-beta.2/ApkUp-v1.45.0-beta.2.apk",
                    "digest": "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
                  }
                ]
              },
              {
                "tag_name": "v1.44.0",
                "name": "ApkUp v1.44.0",
                "body": "Stable notes",
                "prerelease": false,
                "draft": false,
                "assets": [
                  {
                    "name": "ApkUp-v1.44.0.apk",
                    "size": 12000000,
                    "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v1.44.0/ApkUp-v1.44.0.apk"
                  }
                ]
              }
            ]
        """.trimIndent()

        var requestedUrl = ""
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                requestedUrl = chain.request().url.toString()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(releasesJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL
        )

        assertTrue(SelfUpdateRepository.GITHUB_RELEASES_LIST_URL.contains("per_page=20"))

        val stableResult = testRepo.checkForUpdate(
            currentVersionName = "1.44.0 (203)",
            includePreReleases = false
        ).getOrThrow()
        assertNull(stableResult)

        val betaResult = testRepo.checkForUpdate(
            currentVersionName = "1.44.0 (203)",
            includePreReleases = true
        ).getOrThrow()
        assertTrue(requestedUrl.contains("per_page=20"))
        assertNotNull(betaResult)
        assertEquals("1.45.0-beta.2", betaResult!!.versionName)
        assertEquals("v1.45.0-beta.2", betaResult.tagName)
        assertTrue(betaResult.isPreRelease)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", betaResult.expectedSha256)
    }

    @Test
    fun `semver preRelease ranking orders nightly lt alpha lt beta lt rc lt stable and compares numbers numerically`() {
        assertTrue(repo.isNewerVersion("1.45.0-nightly.1", "v1.45.0-alpha.1"))
        assertTrue(repo.isNewerVersion("1.45.0-dev.5", "v1.45.0-alpha.1"))
        assertTrue(repo.isNewerVersion("1.45.0-alpha.9", "v1.45.0-beta.1"))
        assertTrue(repo.isNewerVersion("1.45.0-beta.2", "v1.45.0-beta.10"))
        assertFalse(repo.isNewerVersion("1.45.0-beta.10", "v1.45.0-beta.2"))
        assertTrue(repo.isNewerVersion("1.45.0-beta.10", "v1.45.0-rc.1"))
        assertTrue(repo.isNewerVersion("1.45.0-rc.2", "v1.45.0"))

        // Separator normalization: beta.1 == beta-1 == beta1
        assertFalse(repo.isNewerVersion("1.45.0-beta.1", "v1.45.0-beta1"))
        assertFalse(repo.isNewerVersion("1.45.0-beta1", "v1.45.0-beta-1"))
        assertTrue(repo.isNewerVersion("1.45.0-beta1", "v1.45.0-beta.2"))

        // Selecting newest among stable and multiple betas always prefers stable of same base version
        val selected = repo.selectNewestEligibleRelease(
            releases = listOf(
                release("v1.45.0-nightly.1", prerelease = true),
                release("v1.45.0-alpha.4", prerelease = true),
                release("v1.45.0-beta.2", prerelease = true),
                release("v1.45.0-beta.10", prerelease = true),
                release("v1.45.0-rc.1", prerelease = true),
                release("v1.45.0", prerelease = false)
            ),
            currentVersionName = "1.44.0 (203)",
            includePreReleases = true
        )
        assertNotNull(selected)
        assertEquals("v1.45.0", selected!!.second)
        assertFalse(repo.isPreReleaseRelease(selected.first, selected.second))
    }

    @Test
    fun `beta user disabling opt-in skips newer betas and cleanly upgrades to next stable`() {
        val selectedBetaOnly = repo.selectNewestEligibleRelease(
            releases = listOf(
                release("v1.45.0-beta.3", prerelease = true),
                release("v1.45.0-beta.2", prerelease = true)
            ),
            currentVersionName = "1.45.0-beta.1 (205)",
            includePreReleases = false
        )
        assertNull(selectedBetaOnly)

        val selectedWithStable = repo.selectNewestEligibleRelease(
            releases = listOf(
                release("v1.45.1-beta.1", prerelease = true),
                release("v1.45.0-beta.2", prerelease = true),
                release("v1.45.0", prerelease = false)
            ),
            currentVersionName = "1.45.0-beta.1 (205)",
            includePreReleases = false
        )
        assertNotNull(selectedWithStable)
        assertEquals("v1.45.0", selectedWithStable!!.second)
        assertFalse(repo.isPreReleaseRelease(selectedWithStable.first, selectedWithStable.second))
    }

    @Test
    fun `identical installed beta version does not trigger update loop`() {
        assertFalse(repo.isNewerVersion("1.45.0-beta.1 (205)", "v1.45.0-beta.1"))
        val selected = repo.selectNewestEligibleRelease(
            releases = listOf(release("v1.45.0-beta.1", prerelease = true)),
            currentVersionName = "1.45.0-beta.1 (205)",
            includePreReleases = true
        )
        assertNull(selected)
    }

    @Test
    fun `pre-release still rejects untrusted download host`() {
        val selected = repo.selectNewestEligibleRelease(
            releases = listOf(
                release(
                    tag = "v1.45.0-beta.1",
                    prerelease = true,
                    apkUrl = "https://evil.example.com/ApkUp-v1.45.0-beta.1.apk"
                )
            ),
            currentVersionName = "1.44.0 (203)",
            includePreReleases = true
        )
        assertNull(selected)
    }

    @Test
    fun `semver 2_0_0 ignores build metadata after plus and preserves legacy parens tie-breaker`() {
        val semVerParsed = repo.parseVersion("1.47.0-beta.1+232.abc1234")
        assertEquals(1, semVerParsed.major)
        assertEquals(47, semVerParsed.minor)
        assertEquals(0, semVerParsed.patch)
        assertEquals("beta.1", semVerParsed.preRelease)
        assertEquals(0, semVerParsed.buildNumber)

        val stableSemVer = repo.parseVersion("1.47.0+238.74a9f8d")
        assertNull(stableSemVer.preRelease)
        assertEquals(0, stableSemVer.buildNumber)

        // Build metadata after '+' MUST be ignored in SemVer comparison
        assertFalse(repo.isNewerVersion("1.47.0+238.74a9f8d", "v1.47.0"))
        assertFalse(repo.isNewerVersion("1.47.0+238.74a9f8d-debug", "v1.47.0"))
        assertFalse(repo.isNewerVersion("1.47.0+238.abc1234", "1.47.0+239.def5678"))

        // Upgrade chain: v1.46.0 (231) < 1.47.0-alpha.1 < beta.1+232 < beta.2+233 < rc.1 < 1.47.0+234 < 2.0.0+235
        assertTrue(repo.isNewerVersion("v1.46.0", "v1.47.0"))
        assertTrue(repo.isNewerVersion("1.46.0 (231)", "1.47.0-alpha.1+231.0000001"))
        assertTrue(repo.isNewerVersion("1.47.0-alpha.1+231.0000001", "1.47.0-beta.1+232.abc1234"))
        assertTrue(repo.isNewerVersion("1.47.0-beta.1+232.abc1234", "1.47.0-beta.2+233.def5678"))
        assertTrue(repo.isNewerVersion("1.47.0-beta.2+233.def5678", "1.47.0-rc.1+233.def5678"))
        assertTrue(repo.isNewerVersion("1.47.0-beta.2+233.def5678", "1.47.0+234.9876543"))
        assertTrue(repo.isNewerVersion("1.47.0+234.9876543", "2.0.0+235.1112223"))
    }

    @Test
    fun `semver release asset filenames with build suffix never misclassify as pre-release`() {
        val stableApkParsed = repo.parseVersion("ApkUp-v1.47.0-build238.apk")
        assertEquals(1, stableApkParsed.major)
        assertEquals(47, stableApkParsed.minor)
        assertEquals(0, stableApkParsed.patch)
        assertNull(stableApkParsed.preRelease)

        val betaApkParsed = repo.parseVersion("ApkUp-v1.47.0-beta.1-build238.apk")
        assertEquals(1, betaApkParsed.major)
        assertEquals(47, betaApkParsed.minor)
        assertEquals(0, betaApkParsed.patch)
        assertEquals("beta.1", betaApkParsed.preRelease)

        val semVerRelease = GitHubRelease(
            tag_name = "v1.47.0",
            name = "v1.47.0 (238)",
            body = "SemVer 2.0.0 stable release",
            prerelease = false,
            draft = false,
            assets = listOf(
                GitHubAsset(
                    name = "ApkUp-v1.47.0-build238.apk.sha256",
                    size = 128L,
                    browser_download_url = "https://github.com/DurchEins/apkup/releases/download/v1.47.0/ApkUp-v1.47.0-build238.apk.sha256"
                ),
                GitHubAsset(
                    name = "ApkUp-v1.47.0-build238.apk",
                    size = 12_345_678L,
                    browser_download_url = "https://github.com/DurchEins/apkup/releases/download/v1.47.0/ApkUp-v1.47.0-build238.apk",
                    digest = "sha256:bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
                )
            )
        )

        val selected = repo.selectNewestEligibleRelease(
            releases = listOf(semVerRelease),
            currentVersionName = "1.46.0 (231)",
            includePreReleases = false
        )
        assertNotNull(selected)
        assertEquals("v1.47.0", selected!!.second)
        assertEquals("ApkUp-v1.47.0-build238.apk", selected.third.safeName)
        assertFalse(repo.isPreReleaseRelease(selected.first, selected.second))
        assertFalse(repo.isNewerVersion("1.47.0+238.74a9f8d", selected.third.safeName))
    }

    private fun singleReleaseJson(tag: String): String = """
        [
          {
            "tag_name": "$tag",
            "name": "ApkUp $tag",
            "body": "Release $tag",
            "prerelease": false,
            "draft": false,
            "assets": [
              {
                "name": "ApkUp-$tag.apk",
                "size": 12000000,
                "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/$tag/ApkUp-$tag.apk",
                "digest": "sha256:cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
              }
            ]
          }
        ]
    """.trimIndent()

    private fun webFallbackClientForFinalUrl(
        finalUrl: String,
        expandedAssetsHtml: String = ""
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(Interceptor { chain ->
            val req = chain.request()
            if (req.url.encodedPath.contains("/expanded_assets/")) {
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(expandedAssetsHtml.toResponseBody("text/html".toMediaType()))
                    .build()
            } else {
                val redirectedRequest = req.newBuilder()
                    .url(finalUrl.toHttpUrl())
                    .build()
                Response.Builder()
                    .request(redirectedRequest)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("<html>ok</html>".toResponseBody("text/html".toMediaType()))
                    .build()
            }
        })
        .build()

    @Test
    fun `evaluateWebReleaseFallback rejects untrusted redirect hosts and non-https github`() {
        val invalidTargets = listOf(
            "https://evil.example.com/DurchEins/apkup/releases/tag/v2.0.0",
            "http://github.com/DurchEins/apkup/releases/tag/v2.0.0",
            "http://127.0.0.1:8080/releases/tag/v2.0.0",
            "http://localhost:8080/DurchEins/apkup/releases/tag/v2.0.0"
        )

        for (target in invalidTargets) {
            val testRepo = SelfUpdateRepository(
                okHttpClient = webFallbackClientForFinalUrl(target),
                gson = Gson(),
                webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
            )
            assertEquals(
                "Expected Unavailable for redirect target $target",
                SelfUpdateRepository.WebFallbackOutcome.Unavailable,
                testRepo.evaluateWebReleaseFallback("1.50.0")
            )
        }
    }

    @Test
    fun `evaluateWebReleaseFallback rejects missing releases tag path and never falls back to last segment`() {
        val invalidPaths = listOf(
            "https://github.com/DurchEins/apkup/releases",
            "https://github.com/DurchEins/apkup/releases/latest",
            "https://github.com/DurchEins/apkup/login",
            "https://github.com/OtherOwner/apkup/releases/tag/v2.0.0",
            "https://github.com/releases/tag/v2.0.0",
            "https://github.com/DurchEins/apkup/releases/tag/v2.0.0/extra"
        )

        for (target in invalidPaths) {
            val testRepo = SelfUpdateRepository(
                okHttpClient = webFallbackClientForFinalUrl(target),
                gson = Gson(),
                webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
            )
            assertEquals(
                "Expected Unavailable for path $target",
                SelfUpdateRepository.WebFallbackOutcome.Unavailable,
                testRepo.evaluateWebReleaseFallback("1.50.0")
            )
        }
    }

    @Test
    fun `evaluateWebReleaseFallback rejects non-numeric tags as Unavailable instead of UpToDate`() {
        val nonNumericTags = listOf(
            "https://github.com/DurchEins/apkup/releases/tag/not-a-version",
            "https://github.com/DurchEins/apkup/releases/tag/vNext",
            "https://github.com/DurchEins/apkup/releases/tag/nightly",
            "https://github.com/DurchEins/apkup/releases/tag/v1.x.0",
            "https://github.com/DurchEins/apkup/releases/tag/latest"
        )

        for (target in nonNumericTags) {
            val testRepo = SelfUpdateRepository(
                okHttpClient = webFallbackClientForFinalUrl(target),
                gson = Gson(),
                webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
            )
            assertEquals(
                "Expected Unavailable for non-numeric tag $target",
                SelfUpdateRepository.WebFallbackOutcome.Unavailable,
                testRepo.evaluateWebReleaseFallback("1.50.0")
            )
        }

        assertFalse(repo.hasNumericVersion("not-a-version"))
        assertFalse(repo.hasNumericVersion("vNext"))
        assertFalse(repo.hasNumericVersion("v1.x.0"))
        assertFalse(repo.hasNumericVersion(""))
        assertTrue(repo.hasNumericVersion("v1.50.0"))
        assertTrue(repo.hasNumericVersion("1.50.0-beta.1+250.abc1234"))
    }

    @Test
    fun `evaluateWebReleaseFallback accepts valid github and localhost tag paths`() {
        val html = """
            <html><body>
              <a href="https://github.com/DurchEins/apkup/releases/download/v1.52.0/ApkUp-v1.52.0.apk">APK</a>
            </body></html>
        """.trimIndent()

        val githubUpToDateRepo = SelfUpdateRepository(
            okHttpClient = webFallbackClientForFinalUrl(
                "https://github.com/DurchEins/apkup/releases/tag/v1.50.0"
            ),
            gson = Gson(),
            webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
        )
        assertEquals(
            SelfUpdateRepository.WebFallbackOutcome.UpToDate,
            githubUpToDateRepo.evaluateWebReleaseFallback("1.50.0")
        )

        val githubUpdateRepo = SelfUpdateRepository(
            okHttpClient = webFallbackClientForFinalUrl(
                finalUrl = "https://github.com/DurchEins/apkup/releases/tag/v1.52.0",
                expandedAssetsHtml = html
            ),
            gson = Gson(),
            webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
        )
        val githubOutcome = githubUpdateRepo.evaluateWebReleaseFallback("1.50.0")
        assertTrue(githubOutcome is SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable)
        assertEquals(
            "1.52.0",
            (githubOutcome as SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable).info.versionName
        )

        val localhostRepo = SelfUpdateRepository(
            okHttpClient = webFallbackClientForFinalUrl(
                finalUrl = "http://127.0.0.1:18080/releases/tag/v1.52.0",
                expandedAssetsHtml = html
            ),
            gson = Gson(),
            webLatestReleaseUrl = "http://127.0.0.1:18080/releases/latest"
        )
        val localhostOutcome = localhostRepo.evaluateWebReleaseFallback("1.50.0")
        assertTrue(localhostOutcome is SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable)
        assertEquals(
            "v1.52.0",
            (localhostOutcome as SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable).info.tagName
        )
    }

    @Test
    fun `rate limited api check fails instead of reporting UpToDate when web fallback redirects to invalid page`() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                if (req.url.host == "api.github.com") {
                    Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val redirected = req.newBuilder()
                        .url("https://github.com/DurchEins/apkup/releases".toHttpUrl())
                        .build()
                    Response.Builder()
                        .request(redirected)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("<html>no tag</html>".toResponseBody("text/html".toMediaType()))
                        .build()
                }
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
            webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
        )

        val result = testRepo.checkForUpdate(currentVersionName = "1.50.0", includePreReleases = false)
        assertTrue("Expected failure when web fallback is unavailable and no cache exists", result.isFailure)
    }

    @Test
    fun `cache write failure preserves previous etag and cleans up temp files`() = runBlocking {
        val cacheDir = tempFolder.newFolder("ro_cache")
        val prefs = Prefs(InMemoryPrefsBackend())
        val responseEtag = AtomicReference("\"etag-v1\"")
        val responseBody = AtomicReference(singleReleaseJson("v1.51.0"))

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("ETag", responseEtag.get())
                    .body(responseBody.get().toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
            prefs = prefs,
            cacheDirectory = cacheDir
        )

        // First write succeeds and stores etag-v1
        val first = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertNotNull(first)
        assertEquals("\"etag-v1\"", prefs.selfUpdateReleasesEtag.get())

        // Make cache directory read-only on POSIX platforms where directory permissions block file creation
        responseEtag.set("\"etag-v2\"")
        responseBody.set(singleReleaseJson("v1.52.0"))
        if (cacheDir.setWritable(false)) {
            try {
                val second = testRepo.checkForUpdate("1.50.0").getOrThrow()
                assertNotNull(second)
                assertEquals("1.52.0", second!!.versionName)
                assertEquals("\"etag-v1\"", prefs.selfUpdateReleasesEtag.get())
            } finally {
                cacheDir.setWritable(true)
            }
        }

        // Now force replace failure (target file replaced with non-empty directory) to verify tmp cleanup
        val cacheFile = File(cacheDir, "self_update_releases_cache.json")
        assertTrue(cacheFile.delete())
        assertTrue(cacheFile.mkdir())
        File(cacheFile, "blocker.txt").writeText("block")

        responseEtag.set("\"etag-v3\"")
        val third = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertNotNull(third)
        assertEquals("\"etag-v1\"", prefs.selfUpdateReleasesEtag.get())
        val leftoverTmpFiles = cacheDir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("Expected no leftover .tmp files, found $leftoverTmpFiles", leftoverTmpFiles.isEmpty())
    }

    @Test
    fun `legacy cache without etag envelope is treated as cache miss and replaced on next 200`() = runBlocking {
        val cacheDir = tempFolder.newFolder("legacy_cache")
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.selfUpdateReleasesEtag.put("\"etag-legacy\"")
        File(cacheDir, "self_update_releases_cache.json").writeText(singleReleaseJson("v1.51.0"))

        val receivedIfNoneMatch = mutableListOf<String?>()
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val ifNoneMatch = chain.request().header("If-None-Match")
                receivedIfNoneMatch += ifNoneMatch
                if (ifNoneMatch == "\"etag-new\"") {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-new\"")
                        .body(singleReleaseJson("v1.52.0").toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
            prefs = prefs,
            cacheDirectory = cacheDir
        )

        val first = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertEquals("1.52.0", first?.versionName)
        assertNull("Legacy cache must not send If-None-Match", receivedIfNoneMatch[0])
        assertEquals("\"etag-new\"", prefs.selfUpdateReleasesEtag.get())

        val second = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertEquals("1.52.0", second?.versionName)
        assertEquals("\"etag-new\"", receivedIfNoneMatch[1])
    }

    @Test
    fun `http 304 verifies etag match and retries without etag on mismatch`() = runBlocking {
        val cacheDir = tempFolder.newFolder("etag_304_cache")
        val prefs = Prefs(InMemoryPrefsBackend())
        val callCount = AtomicInteger(0)
        val seenHeaders = mutableListOf<String?>()
        val tamperDuring304 = AtomicReference(false)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val count = callCount.incrementAndGet()
                val ifNoneMatch = chain.request().header("If-None-Match")
                seenHeaders += ifNoneMatch

                when {
                    count == 1 -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-1\"")
                        .body(singleReleaseJson("v1.51.0").toResponseBody("application/json".toMediaType()))
                        .build()
                    ifNoneMatch == "\"etag-1\"" && !tamperDuring304.get() -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .header("ETag", "\"etag-1\"")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                    ifNoneMatch == "\"etag-1\"" && tamperDuring304.get() -> {
                        // Simulate cache envelope ETag drifting before 304 is consumed
                        val cacheFile = File(cacheDir, "self_update_releases_cache.json")
                        cacheFile.writeText(
                            """{"etag":"\"etag-stale\"","payload":${Gson().toJson(singleReleaseJson("v1.49.0"))}}"""
                        )
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(304)
                            .message("Not Modified")
                            .body("".toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-2\"")
                        .body(singleReleaseJson("v1.53.0").toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
            prefs = prefs,
            cacheDirectory = cacheDir
        )

        // 1. Prime cache with HTTP 200 (etag-1 -> v1.51.0)
        assertEquals("1.51.0", testRepo.checkForUpdate("1.50.0").getOrThrow()?.versionName)
        assertNull(seenHeaders[0])

        // 2. Valid HTTP 304 returns cached v1.51.0
        assertEquals("1.51.0", testRepo.checkForUpdate("1.50.0").getOrThrow()?.versionName)
        assertEquals("\"etag-1\"", seenHeaders[1])

        // 3. HTTP 304 with mismatched cache envelope ETag clears cache and retries without If-None-Match
        tamperDuring304.set(true)
        assertEquals("1.53.0", testRepo.checkForUpdate("1.50.0").getOrThrow()?.versionName)
        assertEquals("\"etag-1\"", seenHeaders[2])
        assertNull("Retry after 304 mismatch must omit If-None-Match", seenHeaders[3])
        assertEquals("\"etag-2\"", prefs.selfUpdateReleasesEtag.get())
    }

    @Test
    fun `concurrent cache reads and writes remain consistent without temp file leaks`() {
        val cacheDir = tempFolder.newFolder("concurrent_cache")
        val prefs = Prefs(InMemoryPrefsBackend())
        val counter = AtomicInteger(0)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val seq = counter.incrementAndGet()
                val ifNoneMatch = chain.request().header("If-None-Match")
                if (ifNoneMatch != null && seq % 2 == 0) {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(304)
                        .message("Not Modified")
                        .body("".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val patch = 51 + (seq % 5)
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-$seq\"")
                        .body(singleReleaseJson("v1.$patch.0").toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
            prefs = prefs,
            cacheDirectory = cacheDir
        )

        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (1..32).map {
                pool.submit<Result<com.apkup.data.selfupdate.SelfUpdateInfo?>> {
                    runBlocking { testRepo.checkForUpdate("1.50.0") }
                }
            }
            for (future in futures) {
                val res = future.get(15, TimeUnit.SECONDS)
                assertTrue("Expected success under concurrent access, got $res", res.isSuccess)
                assertNotNull(res.getOrThrow())
            }
        } finally {
            pool.shutdownNow()
        }

        val leftoverTmpFiles = cacheDir.listFiles().orEmpty().filter { it.name.endsWith(".tmp") }
        assertTrue("Expected no leftover .tmp files, found $leftoverTmpFiles", leftoverTmpFiles.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `MainViewModel checkForSelfUpdate skips concurrent automatic checks and queues manual checks`() = runBlocking {
        val testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        var viewModel: MainViewModel? = null
        try {
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val requestCount = AtomicInteger(0)

            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    val idx = requestCount.incrementAndGet()
                    if (idx == 1) {
                        firstStarted.countDown()
                        releaseFirst.await(5, TimeUnit.SECONDS)
                    }
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(singleReleaseJson("v99.0.0").toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val prefs = Prefs(InMemoryPrefsBackend())
            val testRepo = SelfUpdateRepository(
                okHttpClient = client,
                gson = Gson(),
                releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
                prefs = prefs
            )
            viewModel = MainViewModel(
                prefs = prefs,
                selfUpdateRepository = testRepo
            )

            // 1. Start first automatic check and wait until it is actively running
            val autoJob1 = viewModel.checkForSelfUpdate(manual = false)
            assertTrue("First automatic check should start", firstStarted.await(5, TimeUnit.SECONDS))

            // 2. Second automatic check while first is running must be skipped via tryLock
            val autoJob2 = viewModel.checkForSelfUpdate(manual = false)
            autoJob2.join()
            assertEquals("Concurrent automatic check must be skipped", 1, requestCount.get())

            // 3. Manual check while automatic check is running must queue cleanly
            val manualJob = viewModel.checkForSelfUpdate(manual = true)
            // Release the first automatic check so the queued manual check can proceed
            releaseFirst.countDown()

            autoJob1.join()
            manualJob.join()

            assertEquals("Queued manual check must execute after automatic check", 2, requestCount.get())
            assertTrue(viewModel.selfUpdateState.value is SelfUpdateState.Available)
        } finally {
            try {
                viewModel?.viewModelScope?.coroutineContext?.get(Job)?.cancelAndJoin()
            } catch (_: Throwable) {
            }
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `selectNewestEligibleRelease delegates to ReleaseAssetFilter excluding infix variants and selecting best ABI ApkUp asset`() {
        val baseUrl = "https://github.com/DurchEins/apkup/releases/download/v1.60.0"
        val release = GitHubRelease(
            tag_name = "v1.60.0",
            name = "ApkUp v1.60.0",
            body = "Release notes",
            prerelease = false,
            draft = false,
            assets = listOf(
                GitHubAsset(name = "ApkUp-v1.60.0_debug.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0_debug.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-debug-arm64-v8a.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-debug-arm64-v8a.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0_unsigned.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0_unsigned.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-unaligned-arm64-v8a.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-unaligned-arm64-v8a.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0 (unaligned).apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0%20(unaligned).apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-arm64-v8a.apk", size = 1L, browser_download_url = "https://evil.example.com/ApkUp-v1.60.0-arm64-v8a.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-x86+x86_64.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-x86+x86_64.apk"),
                GitHubAsset(name = "other-v1.60.0-arm64-v8a.apk", size = 1L, browser_download_url = "$baseUrl/other-v1.60.0-arm64-v8a.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-universal.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-universal.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-arm64-v8a+armeabi-v7a.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-arm64-v8a+armeabi-v7a.apk")
            )
        )

        val arm64Repo = SelfUpdateRepository(
            okHttpClient = OkHttpClient(),
            gson = Gson(),
            supportedAbisProvider = { arrayOf("arm64-v8a") }
        )
        val arm64Selected = arm64Repo.selectNewestEligibleRelease(
            releases = listOf(release),
            currentVersionName = "1.59.0"
        )
        assertNotNull(arm64Selected)
        assertEquals("ApkUp-v1.60.0-arm64-v8a+armeabi-v7a.apk", arm64Selected!!.third.safeName)

        // When only incompatible ApkUp- ABI assets exist, fallback to other trusted compatible APK if present
        val fallbackRelease = GitHubRelease(
            tag_name = "v1.60.0",
            name = "ApkUp v1.60.0",
            assets = listOf(
                GitHubAsset(name = "ApkUp-v1.60.0-x86+x86_64.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-x86+x86_64.apk"),
                GitHubAsset(name = "other-v1.60.0-arm64-v8a.apk", size = 1L, browser_download_url = "$baseUrl/other-v1.60.0-arm64-v8a.apk")
            )
        )
        val fallbackSelected = arm64Repo.selectNewestEligibleRelease(
            releases = listOf(fallbackRelease),
            currentVersionName = "1.59.0"
        )
        assertNotNull(fallbackSelected)
        assertEquals("other-v1.60.0-arm64-v8a.apk", fallbackSelected!!.third.safeName)

        // When all trusted assets are incompatible or excluded, release is skipped
        val incompatibleOnlyRelease = GitHubRelease(
            tag_name = "v1.60.0",
            name = "ApkUp v1.60.0",
            assets = listOf(
                GitHubAsset(name = "ApkUp-v1.60.0-x86+x86_64.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-x86+x86_64.apk"),
                GitHubAsset(name = "ApkUp-v1.60.0-unaligned-arm64-v8a.apk", size = 1L, browser_download_url = "$baseUrl/ApkUp-v1.60.0-unaligned-arm64-v8a.apk")
            )
        )
        assertNull(
            arm64Repo.selectNewestEligibleRelease(
                releases = listOf(incompatibleOnlyRelease),
                currentVersionName = "1.59.0"
            )
        )
    }

    @Test
    fun `evaluateWebReleaseFallback excludes infix debug unsigned unaligned untrusted assets and picks best ABI ApkUp asset`() {
        val baseUrl = "https://github.com/DurchEins/apkup/releases/download/v1.61.0"
        val html = """
            <html><body>
              <a href="$baseUrl/ApkUp-v1.61.0_debug.apk">debug</a>
              <a href="$baseUrl/ApkUp-v1.61.0-debug-arm64-v8a.apk">debug arm64</a>
              <a href="$baseUrl/ApkUp-v1.61.0_unsigned.apk">unsigned</a>
              <a href="$baseUrl/ApkUp-v1.61.0-unaligned-arm64-v8a.apk">unaligned</a>
              <a href="https://evil.example.com/DurchEins/apkup/releases/download/v1.61.0/ApkUp-v1.61.0-arm64-v8a.apk">evil</a>
              <a href="$baseUrl/ApkUp-v1.61.0-x86+x86_64.apk">x86</a>
              <a href="$baseUrl/ApkUp-v1.61.0-universal.apk">universal</a>
              <a href="$baseUrl/ApkUp-v1.61.0-arm64-v8a.apk">arm64</a>
            </body></html>
        """.trimIndent()

        val arm64Repo = SelfUpdateRepository(
            okHttpClient = webFallbackClientForFinalUrl(
                finalUrl = "https://github.com/DurchEins/apkup/releases/tag/v1.61.0",
                expandedAssetsHtml = html
            ),
            gson = Gson(),
            webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL,
            supportedAbisProvider = { arrayOf("arm64-v8a") }
        )

        val outcome = arm64Repo.evaluateWebReleaseFallback("1.60.0")
        assertTrue(outcome is SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable)
        assertEquals(
            "$baseUrl/ApkUp-v1.61.0-arm64-v8a.apk",
            (outcome as SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable).info.downloadUrl
        )

        val x86Outcome = arm64Repo.evaluateWebReleaseFallback(
            currentVersionName = "1.60.0",
            supportedAbis = arrayOf("x86_64")
        )
        assertTrue(x86Outcome is SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable)
        assertEquals(
            "$baseUrl/ApkUp-v1.61.0-x86+x86_64.apk",
            (x86Outcome as SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable).info.downloadUrl
        )
    }

    @Test
    fun `parseVersion and isNewerVersion support 4-segment and arbitrary-length versions`() {
        val parsed = repo.parseVersion("v1.2.3.4-beta.2 (42)")
        assertEquals(listOf(1L, 2L, 3L, 4L), parsed.segments)
        assertEquals(1, parsed.major)
        assertEquals(2, parsed.minor)
        assertEquals(3, parsed.patch)
        assertEquals("beta.2", parsed.preRelease)
        assertEquals(42, parsed.buildNumber)

        assertTrue(repo.isNewerVersion("1.2.3.3", "1.2.3.4"))
        assertFalse(repo.isNewerVersion("1.2.3.4", "1.2.3.3"))
        assertFalse(repo.isNewerVersion("1.2.3.4", "1.2.3.4"))
        assertTrue(repo.isNewerVersion("1.2.3", "1.2.3.1"))
        assertFalse(repo.isNewerVersion("1.2.3.1", "1.2.3"))
        assertFalse(repo.isNewerVersion("1.2.3.0", "1.2.3"))
        assertFalse(repo.isNewerVersion("1.2.3", "1.2.3.0"))
        assertTrue(repo.isNewerVersion("1.2.3.4.0", "1.2.3.4.1"))
        assertTrue(repo.isNewerVersion("1.2.3.4-beta.1", "1.2.3.4"))
        assertTrue(repo.isNewerVersion("1.2.3.4 (10)", "1.2.3.4 (11)"))
    }

    @Test
    fun `parseReleasesPayload rejects primitive JSON values and malformed HTML with IOException`() {
        val invalidPayloads = listOf(
            "\"just a string\"",
            "12345",
            "true",
            "null",
            "<html><body>Captive Portal</body></html>",
            ""
        )
        for (payload in invalidPayloads) {
            val result = runCatching { repo.parseReleasesPayload(payload) }
            assertTrue(
                "Expected IOException for payload '$payload', got $result",
                result.exceptionOrNull() is java.io.IOException
            )
        }
    }

    @Test
    fun `corrupt HTTP 200 response with ETag does not overwrite valid cache and subsequent 403 and 429 serve intact cache`() = runBlocking {
        val cacheDir = tempFolder.newFolder("corrupt_200_cache")
        val prefs = Prefs(InMemoryPrefsBackend())
        val step = AtomicInteger(0)

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                when (step.incrementAndGet()) {
                    1 -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-good\"")
                        .body(singleReleaseJson("v1.55.0").toResponseBody("application/json".toMediaType()))
                        .build()
                    2 -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-bad-html\"")
                        .body("<html>Captive Portal</html>".toResponseBody("text/html".toMediaType()))
                        .build()
                    3 -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("ETag", "\"etag-bad-primitive\"")
                        .body("\"rate limited\"".toResponseBody("application/json".toMediaType()))
                        .build()
                    4 -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
            prefs = prefs,
            webLatestReleaseUrl = "",
            cacheDirectory = cacheDir
        )

        // 1. Prime cache with valid HTTP 200 + ETag
        val initial = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertEquals("1.55.0", initial?.versionName)
        assertEquals("\"etag-good\"", prefs.selfUpdateReleasesEtag.get())

        // 2. Corrupt HTML HTTP 200 with ETag must fail and preserve the valid cache
        val htmlResult = testRepo.checkForUpdate("1.50.0")
        assertTrue("Expected failure on HTML 200 payload", htmlResult.isFailure)
        assertEquals("\"etag-good\"", prefs.selfUpdateReleasesEtag.get())

        // 3. Corrupt JSON primitive HTTP 200 with ETag must fail and preserve the valid cache
        val primitiveResult = testRepo.checkForUpdate("1.50.0")
        assertTrue("Expected failure on primitive JSON 200 payload", primitiveResult.isFailure)
        assertEquals("\"etag-good\"", prefs.selfUpdateReleasesEtag.get())

        // 4. Subsequent HTTP 403 still serves the intact cached release
        val fallback403 = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertEquals("1.55.0", fallback403?.versionName)

        // 5. Subsequent HTTP 429 also serves the intact cached release
        val fallback429 = testRepo.checkForUpdate("1.50.0").getOrThrow()
        assertEquals("1.55.0", fallback429?.versionName)
    }

    @Test
    fun `manually corrupted disk cache is cleared and rejected on HTTP 403 and 429`() = runBlocking {
        for (statusCode in listOf(403, 429)) {
            val cacheDir = tempFolder.newFolder("corrupt_disk_$statusCode")
            val prefs = Prefs(InMemoryPrefsBackend())
            val etag = "\"etag-$statusCode\""
            prefs.selfUpdateReleasesEtag.put(etag)
            val cacheFile = File(cacheDir, "self_update_releases_cache.json")
            cacheFile.writeText(
                """{"etag":${Gson().toJson(etag)},"payload":"<html>corrupt disk cache</html>"}"""
            )

            val client = OkHttpClient.Builder()
                .addInterceptor(Interceptor { chain ->
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(statusCode)
                        .message("Rate Limited")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                })
                .build()

            val testRepo = SelfUpdateRepository(
                okHttpClient = client,
                gson = Gson(),
                releasesEndpointUrl = SelfUpdateRepository.GITHUB_RELEASES_LIST_URL,
                prefs = prefs,
                webLatestReleaseUrl = "",
                cacheDirectory = cacheDir
            )

            val result = testRepo.checkForUpdate("1.50.0")
            assertTrue("Expected failure for corrupt disk cache on HTTP $statusCode", result.isFailure)
            assertFalse("Corrupt disk cache file should be deleted on HTTP $statusCode", cacheFile.exists())
            assertEquals("ETag preference should be cleared on HTTP $statusCode", "", prefs.selfUpdateReleasesEtag.get())
        }
    }

    @Test
    fun `evaluateWebReleaseFallback decodes percent-encoded asset names rejects traversal and matches SHA256SUMS with spaces and plus`() {
        val baseUrl = "https://github.com/DurchEins/apkup/releases/download/v1.62.0"
        val spaceHash = "1111111111111111111111111111111111111111111111111111111111111111"
        val plusHash = "2222222222222222222222222222222222222222222222222222222222222222"

        val encodedSpaceApkUrl = "$baseUrl/ApkUp%201.62.0%20arm64-v8a.apk?download=1#top"
        val encodedPlusApkUrl = "$baseUrl/ApkUp-1.62.0%2B4-x86_64.apk"
        val sha256SumsUrl = "$baseUrl/SHA256SUMS"

        val html = """
            <html><body>
              <a href="$baseUrl/ApkUp%2F..%2Fevil-arm64-v8a.apk">slash traversal</a>
              <a href="$baseUrl/ApkUp%5Cevil-arm64-v8a.apk">backslash traversal</a>
              <a href="$baseUrl/%2E%2E">dotdot</a>
              <a href="$encodedSpaceApkUrl">space apk</a>
              <a href="$encodedPlusApkUrl">plus apk</a>
              <a href="$sha256SumsUrl">SHA256SUMS</a>
            </body></html>
        """.trimIndent()

        val sha256SumsBody = """
            $spaceHash  ApkUp 1.62.0 arm64-v8a.apk
            $plusHash *ApkUp-1.62.0+4-x86_64.apk
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                when {
                    url.contains("/expanded_assets/") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(html.toResponseBody("text/html".toMediaType()))
                        .build()
                    url == sha256SumsUrl -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(sha256SumsBody.toResponseBody("text/plain".toMediaType()))
                        .build()
                    else -> {
                        val redirected = req.newBuilder()
                            .url("https://github.com/DurchEins/apkup/releases/tag/v1.62.0".toHttpUrl())
                            .build()
                        Response.Builder()
                            .request(redirected)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("<html>ok</html>".toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                }
            })
            .build()

        val testRepo = SelfUpdateRepository(
            okHttpClient = client,
            gson = Gson(),
            webLatestReleaseUrl = SelfUpdateRepository.GITHUB_LATEST_WEB_URL
        )

        val arm64Outcome = testRepo.evaluateWebReleaseFallback(
            currentVersionName = "1.61.0",
            supportedAbis = arrayOf("arm64-v8a")
        )
        assertTrue(arm64Outcome is SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable)
        val arm64Info = (arm64Outcome as SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable).info
        assertEquals(encodedSpaceApkUrl, arm64Info.downloadUrl)
        assertEquals(spaceHash, arm64Info.expectedSha256)

        val x86Outcome = testRepo.evaluateWebReleaseFallback(
            currentVersionName = "1.61.0",
            supportedAbis = arrayOf("x86_64")
        )
        assertTrue(x86Outcome is SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable)
        val x86Info = (x86Outcome as SelfUpdateRepository.WebFallbackOutcome.UpdateAvailable).info
        assertEquals(encodedPlusApkUrl, x86Info.downloadUrl)
        assertEquals(plusHash, x86Info.expectedSha256)
    }

    @Test
    fun `isNewerVersion ranks shorthand -a and -b pre-releases consistently and rejects legacy build-number downgrades`() {
        // Shorthand -a (alpha) and -b (beta) ranking chain
        assertTrue(repo.isNewerVersion("1.50.0-nightly.3", "1.50.0-a1"))
        assertTrue(repo.isNewerVersion("1.50.0-a1", "1.50.0-a2"))
        assertFalse(repo.isNewerVersion("1.50.0-a.2", "1.50.0-a2"))
        assertTrue(repo.isNewerVersion("1.50.0-a9", "1.50.0-b1"))
        assertTrue(repo.isNewerVersion("1.50.0-alpha.9", "1.50.0-b.1"))
        assertTrue(repo.isNewerVersion("1.50.0-a.9", "1.50.0-beta.1"))
        assertTrue(repo.isNewerVersion("1.50.0-b2", "1.50.0-b10"))
        assertTrue(repo.isNewerVersion("1.50.0-b10", "1.50.0-rc.1"))
        assertTrue(repo.isNewerVersion("1.50.0-b10", "1.50.0"))
        assertFalse(repo.isNewerVersion("1.50.0-b2", "1.50.0-a9"))

        // Legacy parenthesized "(build)" tie-breaker rejects downgrades and equal builds
        assertFalse(repo.isNewerVersion("1.46.0 (232)", "1.46.0 (231)"))
        assertFalse(repo.isNewerVersion("1.46.0 (232)", "1.46.0 (232)"))
        assertFalse(repo.isNewerVersion("1.46.0 (232)", "1.46.0"))
        assertTrue(repo.isNewerVersion("1.46.0 (232)", "1.46.0 (233)"))
    }
}
