package com.apkup

import com.apkup.data.apkmirror.AppExistsRequest
import com.apkup.data.apkmirror.AppExistsResponse
import com.apkup.data.repomapping.ReleaseAssetFilter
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
import com.apkup.repository.PreReleasePolicy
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
    fun parseKeylessSearchHtmlMatchesLocalizedAppNamesWithMoreThanTwoRows() {
        val messagesHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250110-release/" title="Google Messages 2025.01.10 (Android 10+)">Google Messages 2025.01.10</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250115-release/" title="Google Messages 2025.01.15 (Android 10+)">Google Messages 2025.01.15</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250112-release/" title="Google Messages 2025.01.12 (Android 10+)">Google Messages 2025.01.12</a>
              </h5>
            </div>
        """.trimIndent()
        val localizedMessages = AppInstalled(
            name = "Nachrichten",
            packageName = "com.google.android.apps.messaging",
            version = "2025.01.01",
            versionCode = 100L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )

        val messagesUpdate = ApkMirrorRepository.parseKeylessSearchHtml(messagesHtml, localizedMessages)
        assertNotNull("Localized German app name must match English APKMirror rows when > 2 rows exist", messagesUpdate)
        assertEquals("2025.01.15", messagesUpdate!!.version)

        val dialerHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/google-phone/google-phone-154-0-release/" title="Phone by Google 154.0">Phone by Google 154.0</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/google-phone/google-phone-155-0-release/" title="Phone by Google 155.0">Phone by Google 155.0</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/google-phone/google-phone-153-0-release/" title="Phone by Google 153.0">Phone by Google 153.0</a>
              </h5>
            </div>
        """.trimIndent()
        val localizedDialer = AppInstalled(
            name = "Telefon",
            packageName = "com.google.android.dialer",
            version = "152.0",
            versionCode = 152L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )

        val dialerUpdate = ApkMirrorRepository.parseKeylessSearchHtml(dialerHtml, localizedDialer)
        assertNotNull("Single app-family vendor match must succeed for localized app names", dialerUpdate)
        assertEquals("155.0", dialerUpdate!!.version)
    }

    @Test
    fun parseKeylessSearchHtmlRejectsUnrelatedFuzzyMatchesEvenWithTwoOrFewerRows() {
        val unrelatedHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/other-studio/random-flashlight/random-flashlight-9-9-9-release/" title="Random Flashlight 9.9.9">Random Flashlight 9.9.9</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/another-dev/unrelated-tool/unrelated-tool-5-0-0-release/" title="Unrelated Tool 5.0.0">Unrelated Tool 5.0.0</a>
              </h5>
            </div>
        """.trimIndent()
        val app = AppInstalled(
            name = "Meine Notizen",
            packageName = "com.acme.notes",
            version = "1.0.0",
            versionCode = 10L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )

        val parsed = ApkMirrorRepository.parseKeylessSearchHtml(unrelatedHtml, app)
        assertNull("Unrelated fuzzy hits must be rejected even when rows.size <= 2", parsed)
    }

    @Test
    fun parseKeylessSearchHtmlFiltersWearOsAndAndroidTvVariants() {
        val app = AppInstalled(
            name = "Nachrichten",
            packageName = "com.google.android.apps.messaging",
            version = "2025.01.01",
            versionCode = 100L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        val incompatibleOnlyHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250201-wear-os-release/" title="Google Messages 2025.02.01 (Wear OS)">Google Messages 2025.02.01 (Wear OS)</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250202-release/" title="Google Messages 2025.02.02 (Android Wear)">Google Messages 2025.02.02 (Android Wear)</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250203-release/" title="Google Messages 2025.02.03 (Android TV)">Google Messages 2025.02.03 (Android TV)</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250204-google-tv-release/" title="Google Messages 2025.02.04">Google Messages 2025.02.04</a>
              </h5>
            </div>
        """.trimIndent()
        assertNull(
            "Incompatible Wear OS and TV releases must be rejected",
            ApkMirrorRepository.parseKeylessSearchHtml(incompatibleOnlyHtml, app)
        )

        val mixedFormFactorHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250210-release/" title="Google Messages 2025.02.10 (Wear OS)">Google Messages 2025.02.10 (Wear OS)</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/messenger-google-inc/messenger-google-inc-20250205-release/" title="Google Messages 2025.02.05 (Android 10+)">Google Messages 2025.02.05 (Android 10+)</a>
              </h5>
            </div>
        """.trimIndent()
        val selectedPhone = ApkMirrorRepository.parseKeylessSearchHtml(mixedFormFactorHtml, app)
        assertNotNull("Compatible phone release must still be selected when Wear OS row is higher", selectedPhone)
        assertEquals("2025.02.05", selectedPhone!!.version)
    }

    @Test
    fun parseKeylessSearchHtmlPreservesParenthesizedPreReleaseMarkersWithoutUpdateLoop() {
        val searchHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/signal-foundation/signal/signal-7-22-0-beta-release/" title="Signal 7.22.0 (beta) (arm64-v8a) (Android 10+)">Signal 7.22.0 (beta) (arm64-v8a) (Android 10+)</a>
              </h5>
            </div>
        """.trimIndent()
        val olderStable = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.20.0",
            versionCode = 7200L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )

        val blockedWhenDisabled = ApkMirrorRepository.parseKeylessSearchHtml(
            html = searchHtml,
            app = olderStable,
            allowPreReleases = false
        )
        assertNull("Parenthesized (beta) must be skipped when pre-releases are disabled", blockedWhenDisabled)

        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(true)
        prefs.preReleaseChannels.put(listOf(ReleaseAssetFilter.PreReleaseChannel.BETA))
        val policy = PreReleasePolicy(prefs)

        val allowedBeta = ApkMirrorRepository.parseKeylessSearchHtml(
            html = searchHtml,
            app = olderStable,
            allowPreReleases = true,
            preReleasePolicy = policy
        )
        assertNotNull("Parenthesized (beta) must be parsed when BETA channel is allowed", allowedBeta)
        assertEquals("7.22.0 beta", allowedBeta!!.version)
        assertTrue(
            "AppUpdate.version must retain pre-release status for downstream UpdatesRepository filtering",
            ReleaseAssetFilter.isPreReleaseVersion(allowedBeta.version)
        )
        assertTrue(policy.isCandidateAllowed(olderStable.packageName, allowedBeta.version))

        val sameBetaInstalled = olderStable.copy(version = "7.22.0-beta", versionCode = 7220L)
        val noLoop = ApkMirrorRepository.parseKeylessSearchHtml(
            html = searchHtml,
            app = sameBetaInstalled,
            allowPreReleases = true,
            preReleasePolicy = policy
        )
        assertNull("Already installed 7.22.0-beta must not trigger an update loop against 7.22.0 (beta)", noLoop)

        val alphaHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/signal-foundation/signal/signal-7-23-0-alpha-release/" title="Signal 7.23.0 (alpha) (Android 10+)">Signal 7.23.0 (alpha) (Android 10+)</a>
              </h5>
            </div>
        """.trimIndent()
        assertNull(
            "Parenthesized (alpha) must be rejected when only BETA channel is enabled",
            ApkMirrorRepository.parseKeylessSearchHtml(
                html = alphaHtml,
                app = olderStable,
                allowPreReleases = true,
                preReleasePolicy = policy
            )
        )
    }

    @Test
    fun parseKeylessSearchHtmlSelectsHighestCompatibleVersionAndKeepsFirstOnTie() {
        val app = AppInstalled(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.20.0",
            versionCode = 7200L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        val multiRowHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/signal-foundation/signal/signal-7-21-0-release/" title="Signal 7.21.0 (Android 10+)">Signal 7.21.0</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/signal-foundation/signal/signal-7-23-0-first-release/" title="Signal 7.23.0 (Android 10+)">Signal 7.23.0</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/signal-foundation/signal/signal-7-22-5-release/" title="Signal 7.22.5 (Android 10+)">Signal 7.22.5</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/signal-foundation/signal/signal-7-23-0-second-release/" title="Signal 7.23.0 (Android 10+)">Signal 7.23.0</a>
              </h5>
            </div>
        """.trimIndent()

        val parsed = ApkMirrorRepository.parseKeylessSearchHtml(multiRowHtml, app)
        assertNotNull(parsed)
        assertEquals("7.23.0", parsed!!.version)
        assertEquals(
            "On version tie, the first-listed row must be preserved",
            "https://www.apkmirror.com/apk/signal-foundation/signal/signal-7-23-0-first-release/",
            (parsed.link as Link.Url).link
        )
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

    @Test
    fun parseKeylessSearchHtmlHandlesLeadingVPrefixWithoutUpdateLoopOrFalsePositives() {
        val newPipeHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/team-newpipe/newpipe/newpipe-v0-27-4-release/" title="NewPipe v0.27.4 (Android 7.0+)">NewPipe v0.27.4</a>
              </h5>
            </div>
        """.trimIndent()
        val olderNewPipe = AppInstalled(
            name = "NewPipe",
            packageName = "org.schabi.newpipe",
            version = "0.27.3",
            versionCode = 999L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        val parsedLowerV = ApkMirrorRepository.parseKeylessSearchHtml(newPipeHtml, olderNewPipe)
        assertNotNull("Lowercase v-prefixed version must be parsed", parsedLowerV)
        assertEquals("0.27.4", parsedLowerV!!.version)

        // Loop freedom in both directions: installed 0.27.4 vs v0.27.4 and installed v0.27.4 vs 0.27.4
        assertNull(
            "Installed 0.27.4 must not loop against v0.27.4",
            ApkMirrorRepository.parseKeylessSearchHtml(newPipeHtml, olderNewPipe.copy(version = "0.27.4"))
        )
        val plainNewPipeHtml = newPipeHtml.replace("v0.27.4", "0.27.4")
        assertNull(
            "Installed v0.27.4 must not loop against 0.27.4",
            ApkMirrorRepository.parseKeylessSearchHtml(plainNewPipeHtml, olderNewPipe.copy(version = "v0.27.4"))
        )

        // Uppercase V prefix (e.g. Termux V0.118.1)
        val termuxHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/fredrik-fornwall/termux/termux-v0-118-1-release/" title="Termux V0.118.1">Termux V0.118.1</a>
              </h5>
            </div>
        """.trimIndent()
        val termuxApp = AppInstalled(
            name = "Termux",
            packageName = "com.termux",
            version = "0.118.0",
            versionCode = 118L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        val parsedUpperV = ApkMirrorRepository.parseKeylessSearchHtml(termuxHtml, termuxApp)
        assertNotNull("Uppercase V-prefixed version must be parsed", parsedUpperV)
        assertEquals("0.118.1", parsedUpperV!!.version)

        // Pre-release with v prefix: space-separated and parenthesized
        val betaHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/team-newpipe/newpipe/newpipe-v0-27-5-beta-release/" title="NewPipe v0.27.5 (beta)">NewPipe v0.27.5 (beta)</a>
              </h5>
            </div>
        """.trimIndent()
        assertNull(
            "v-prefixed pre-release must stay blocked when pre-releases are disabled",
            ApkMirrorRepository.parseKeylessSearchHtml(betaHtml, olderNewPipe, allowPreReleases = false)
        )
        val allowedBeta = ApkMirrorRepository.parseKeylessSearchHtml(betaHtml, olderNewPipe, allowPreReleases = true)
        assertNotNull(allowedBeta)
        assertEquals("0.27.5 beta", allowedBeta!!.version)

        // Non-v prefix and false-positive guard (VLC 3.5.4 still works; "MyApp v" without digit is rejected)
        val vlcHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/videolabs/vlc/vlc-3-5-4-release/" title="VLC 3.5.4">VLC 3.5.4</a>
              </h5>
            </div>
        """.trimIndent()
        val vlcApp = AppInstalled(
            name = "VLC",
            packageName = "org.videolan.vlc",
            version = "3.5.3",
            versionCode = 353L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        assertEquals("3.5.4", ApkMirrorRepository.parseKeylessSearchHtml(vlcHtml, vlcApp)?.version)

        val noDigitHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/acme/myapp/myapp-v-release/" title="MyApp v">MyApp v</a>
              </h5>
            </div>
        """.trimIndent()
        val myApp = AppInstalled(
            name = "MyApp",
            packageName = "com.acme.myapp",
            version = "1.0.0",
            versionCode = 1L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        assertNull("Trailing lone 'v' without version digits must be rejected", ApkMirrorRepository.parseKeylessSearchHtml(noDigitHtml, myApp))
    }

    @Test
    fun parseKeylessSearchHtmlFiltersAndroidAutomotiveButPreservesAndroidAutoPhoneApp() {
        val mapsApp = AppInstalled(
            name = "Google Maps",
            packageName = "com.google.android.apps.maps",
            version = "11.100.0",
            versionCode = 100L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        val automotiveOnlyHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/maps/maps-11-120-0-release/" title="Google Maps 11.120.0 (Android Automotive)">Google Maps 11.120.0 (Android Automotive)</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/maps/maps-11-121-0-android-automotive-os-release/" title="Google Maps 11.121.0">Google Maps 11.121.0</a>
              </h5>
            </div>
        """.trimIndent()
        assertNull(
            "Android Automotive keyless releases must be filtered out",
            ApkMirrorRepository.parseKeylessSearchHtml(automotiveOnlyHtml, mapsApp)
        )

        val mixedAutomotiveAndPhoneHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/maps/maps-11-130-0-release/" title="Google Maps 11.130.0 (Android Automotive OS)">Google Maps 11.130.0 (Android Automotive OS)</a>
              </h5>
            </div>
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/maps/maps-11-125-0-release/" title="Google Maps 11.125.0 (Android 10+)">Google Maps 11.125.0 (Android 10+)</a>
              </h5>
            </div>
        """.trimIndent()
        val selectedPhone = ApkMirrorRepository.parseKeylessSearchHtml(mixedAutomotiveAndPhoneHtml, mapsApp)
        assertNotNull(selectedPhone)
        assertEquals("11.125.0", selectedPhone!!.version)

        // Android Auto phone app (com.google.android.projection.gearhead) MUST NOT be filtered out!
        val androidAutoApp = AppInstalled(
            name = "Android Auto",
            packageName = "com.google.android.projection.gearhead",
            version = "13.0.0",
            versionCode = 130L,
            persistedOriginalOrigin = InstallOrigin.APKMIRROR.name
        )
        val androidAutoHtml = """
            <div class="appRow">
              <h5 class="appRowTitle">
                <a href="/apk/google-inc/android-auto/android-auto-13-4-0-release/" title="Android Auto 13.4.0 (Android 10+)">Android Auto 13.4.0</a>
              </h5>
            </div>
        """.trimIndent()
        val autoUpdate = ApkMirrorRepository.parseKeylessSearchHtml(androidAutoHtml, androidAutoApp)
        assertNotNull("Android Auto phone app must never be filtered by Automotive check", autoUpdate)
        assertEquals("13.4.0", autoUpdate!!.version)
    }
}
