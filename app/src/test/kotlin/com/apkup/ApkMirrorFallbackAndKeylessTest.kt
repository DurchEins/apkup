package com.apkup

import com.apkup.data.apkmirror.AppExistsRequest
import com.apkup.data.apkmirror.AppExistsResponse
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.InstallRecoveryAction
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.UpdateFailure
import com.apkup.data.ui.resolveDirectRecoveryActions
import com.apkup.data.ui.resolveFailureGuidanceRes
import com.apkup.data.ui.resolveWikiUrlForInstallFailure
import com.apkup.data.ui.selectNonApkMirrorDirectAlternative
import com.apkup.data.ui.shouldShowReportIssueButton
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.ApkMirrorResolver
import com.apkup.service.ApkMirrorService
import com.apkup.util.Downloader
import com.apkup.util.formatAutoUpdateSummary
import com.apkup.viewmodel.partitionInstallQueueCandidates
import com.apkup.viewmodel.resolveInstallFailureSnackMessageRes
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
import retrofit2.HttpException
import retrofit2.Response as RetrofitResponse

class ApkMirrorFallbackAndKeylessTest {

    @Test
    fun keylessFallbackRejectsHttp200CloudflareInterstitialAsFailure() = runBlocking {
        val throwingService = object : ApkMirrorService {
            override suspend fun appExists(request: AppExistsRequest): AppExistsResponse {
                throw HttpException(
                    RetrofitResponse.error<AppExistsResponse>(
                        403,
                        "Forbidden".toResponseBody("text/plain".toMediaType())
                    )
                )
            }
        }
        val cf200Html = """
            <!DOCTYPE html><html><head><title>Just a moment...</title></head>
            <body><div id="challenge-platform">cf-browser-verification</div></body></html>
        """.trimIndent()
        val fakeClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Server", "cloudflare")
                .body(cf200Html.toResponseBody("text/html".toMediaType()))
                .build()
        }.build()

        val repo = ApkMirrorRepository(
            service = throwingService,
            fallbackHttpClient = fakeClient,
            prefs = Prefs(InMemoryPrefsBackend()),
            userAgentProvider = { "CustomWebViewUA/143.0" }
        )
        val app = AppInstalled(
            name = "Discord",
            packageName = "com.discord",
            version = "260.0",
            versionCode = 260000L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )

        val result = repo.updates(listOf(app)).first()
        assertEquals("HTTP 200 Cloudflare interstitial must not count as successful keyless check", 0, result.successfulRequests)
        assertTrue("Failure must be reported when keyless fallback hits Cloudflare", result.failedRequests > 0)
        assertTrue(result.updates.isEmpty())
    }

    @Test
    fun parseKeylessSearchHtmlParsesSpaceSeparatedPreReleaseTitlesAccordingToPolicy() {
        val searchHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/linkedin/linkedin/linkedin-4-1-1288-beta-release/" title="LinkedIn 4.1.1288 beta (Android 9.0+)">LinkedIn 4.1.1288 beta</a>
              </h5>
            </div>
        """.trimIndent()
        val app = AppInstalled(
            name = "LinkedIn",
            packageName = "com.linkedin.android",
            version = "4.1.1200",
            versionCode = 411200L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )

        val blockedStable = ApkMirrorRepository.parseKeylessSearchHtml(
            html = searchHtml,
            app = app,
            allowPreReleases = false
        )
        assertNull("Space-separated beta must be skipped when pre-releases are disabled", blockedStable)

        val allowedBeta = ApkMirrorRepository.parseKeylessSearchHtml(
            html = searchHtml,
            app = app,
            allowPreReleases = true
        )
        assertNotNull("Space-separated beta must be parsed when pre-releases are enabled", allowedBeta)
        assertEquals("4.1.1288 beta", allowedBeta!!.version)
    }

    @Test
    fun downloaderUsesSynchronizedApkMirrorUserAgentProvider() {
        val customUa = "Mozilla/5.0 (Linux; Android 17; SM-A556E) AppleWebKit/537.36 Chrome/143.0.0.0 Mobile Safari/537.36"
        val downloader = Downloader(
            client = OkHttpClient(),
            auroraClient = OkHttpClient(),
            apkMirrorClient = OkHttpClient(),
            apkMirrorUserAgentProvider = { customUa }
        )

        val apkMirrorReq = downloader.downloadRequest("https://download.apkmirror.com/secure/discord.apkm")
        assertEquals(customUa, apkMirrorReq.header("User-Agent"))
        assertEquals("https://www.apkmirror.com/", apkMirrorReq.header("Referer"))

        val githubReq = downloader.downloadRequest("https://github.com/DurchEins/apkup/releases/download/v1.0/app.apk")
        assertTrue(githubReq.header("User-Agent").orEmpty().startsWith("ApkUp/"))
        assertNull(githubReq.header("Referer"))
    }

    @Test
    fun selectAlternativeAndPartitionQueueSwitchCooldownBlockedApkMirrorToPlay() {
        val playAlt = AppUpdate(
            name = "Discord",
            packageName = "com.discord",
            version = "262.12",
            oldVersion = "260.0",
            versionCode = 262120L,
            oldVersionCode = 260000L,
            source = PlaySource,
            link = Link.Play { emptyList() }
        )
        val apkMirrorPrimary = AppUpdate(
            name = "Discord",
            packageName = "com.discord",
            version = "262.12",
            oldVersion = "260.0",
            versionCode = 262120L,
            oldVersionCode = 260000L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/discord-inc/discord-chat-for-gamers/"),
            alternativeUpdates = listOf(
                AppUpdate(
                    name = "Discord",
                    packageName = "com.discord",
                    version = "262.12",
                    oldVersion = "260.0",
                    versionCode = 262120L,
                    oldVersionCode = 260000L,
                    source = ApkMirrorSource,
                    link = Link.Url("https://www.apkmirror.com/apk/discord-inc/discord-chat-for-gamers/")
                ),
                playAlt
            )
        )
        val soleApkMirror = AppUpdate(
            name = "ExclusiveApp",
            packageName = "com.example.exclusive",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 200L,
            oldVersionCode = 100L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/example/exclusive/")
        )

        val selected = apkMirrorPrimary.selectNonApkMirrorDirectAlternative()
        assertNotNull(selected)
        assertEquals(PlaySource, selected!!.source)
        assertEquals(2, selected.alternativeUpdates.size)
        assertNull(soleApkMirror.selectNonApkMirrorDirectAlternative())

        val (direct, browserOnly) = partitionInstallQueueCandidates(
            updates = listOf(apkMirrorPrimary, soleApkMirror),
            directApkMirrorEnabled = true,
            isApkMirrorBlocked = { it.source == ApkMirrorSource }
        )
        assertEquals(1, direct.size)
        assertEquals("com.discord", direct.single().packageName)
        assertEquals(PlaySource, direct.single().source)
        assertEquals(1, browserOnly.size)
        assertEquals("com.example.exclusive", browserOnly.single().packageName)
    }

    @Test
    fun apkMirrorCloudflareFailureReasonHasActionableGuidanceWikiAndBrowserRecoveryAction() {
        val trustedUrl = "https://www.apkmirror.com/apk/discord-inc/discord-chat-for-gamers/"
        val failure = UpdateFailure(
            updateId = 42,
            packageName = "com.discord",
            appName = "Discord",
            sourceName = ApkMirrorSource.name,
            reason = InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED,
            userMessage = "Cloudflare check required",
            technicalDetail = "Cloudflare interactive challenge",
            fallbackUrl = trustedUrl,
            retryCount = 3
        )

        assertFalse("Cloudflare-blocked sole-source update must not loop in batch retry", failure.isRetryableInBatch)
        assertFalse("External Cloudflare challenge should not show GitHub bug-report button", shouldShowReportIssueButton(failure))
        assertEquals(
            "https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors#apkmirror-cloudflare",
            resolveWikiUrlForInstallFailure(failure)
        )
        assertEquals(
            R.string.install_failure_guidance_apkmirror_cloudflare,
            resolveFailureGuidanceRes(InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED)
        )
        assertEquals(
            R.string.install_failure_apkmirror_cloudflare,
            resolveInstallFailureSnackMessageRes(InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED)
        )
        assertEquals(
            listOf(InstallRecoveryAction.OPEN_IN_BROWSER),
            resolveDirectRecoveryActions(
                reason = InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED,
                fallbackUrl = trustedUrl
            )
        )
        assertTrue(
            "Untrusted URL must not expose OPEN_IN_BROWSER recovery action",
            resolveDirectRecoveryActions(
                reason = InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED,
                fallbackUrl = "https://evil.example/phish"
            ).isEmpty()
        )
    }

    @Test
    fun formatAutoUpdateSummaryExplainsCloudflareBlockedAppsClearly() {
        val summary = formatAutoUpdateSummary(
            updatedAppNames = listOf("MiXplorer"),
            manualRequiredAppNames = listOf("Discord", "Uber"),
            completeTitle = "Auto-updates completed",
            partialTitle = "Auto-updates partially completed",
            completeDescProvider = { "$it updated" },
            partialDescProvider = { u, m -> "$u updated, $m manual" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready for manual update: $it" },
            cloudflareBlockedAppNames = listOf("Discord", "Uber")
        )
        assertNotNull(summary)
        assertTrue(summary!!.bigText.contains("Browser download required (APKMirror Cloudflare): Discord, Uber"))
        assertFalse(
            "Cloudflare-blocked apps must not be duplicated under generic manual-ready list",
            summary.bigText.contains("Ready for manual update:")
        )

        val cloudflareOnly = formatAutoUpdateSummary(
            updatedAppNames = emptyList(),
            manualRequiredAppNames = listOf("Discord"),
            completeTitle = "Auto-updates completed",
            partialTitle = "Auto-updates partially completed",
            completeDescProvider = { "$it updated" },
            partialDescProvider = { u, m -> "$u updated, $m manual" },
            updatedListProvider = { "Updated: $it" },
            manualReadyListProvider = { "Ready for manual update: $it" },
            cloudflareBlockedAppNames = listOf("Discord")
        )
        assertNotNull(cloudflareOnly)
        assertEquals("1 require browser check (APKMirror)", cloudflareOnly!!.contentText)
        assertTrue(cloudflareOnly.bigText.contains("Browser download required (APKMirror Cloudflare): Discord"))
    }
}
