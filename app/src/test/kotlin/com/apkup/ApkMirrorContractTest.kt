package com.apkup

import com.apkup.data.apkmirror.AppExistsRequest
import com.apkup.data.apkmirror.AppExistsResponse
import com.apkup.data.apkmirror.AppExistsResponseApk
import com.apkup.data.apkmirror.AppExistsResponseData
import com.apkup.data.apkmirror.AppExistsResponseRelease
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.PreReleasePolicy
import com.apkup.service.ApkMirrorService
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.POST
import java.util.concurrent.CopyOnWriteArrayList

class ApkMirrorContractTest {

    @Test
    fun requestSerializesPackageIdsAndStableReleaseExclusions() {
        val json = Gson().toJson(AppExistsRequest(listOf("example.one", "example.two")))

        assertEquals(
            """{"pnames":["example.one","example.two"],"exclude":["alpha","beta"]}""",
            json
        )
    }

    @Test
    fun serviceUsesExpectedPostEndpoint() {
        val method = ApkMirrorService::class.java.declaredMethods.single { it.name == "appExists" }

        val post = requireNotNull(method.getAnnotation(POST::class.java))
        assertEquals("/wp-json/apkm/v1/app_exists/", post.value)
    }

    @Test
    fun responseModelsDeserializeValidAndNotFoundPackages() {
        val response = Gson().fromJson(
            """{
                "status": 200,
                "data": [
                    {
                        "pname": "example.updated",
                        "exists": true,
                        "release": {"version": "2.0"},
                        "apks": [{
                            "version_code": 20,
                            "link": "/apk/example/",
                            "arches": ["arm64-v8a"],
                            "minapi": "23",
                            "signatures-sha1": ["matching-signature"]
                        }]
                    },
                    {"pname": "example.current", "exists": false, "apks": []}
                ]
            }""",
            AppExistsResponse::class.java
        )

        val update = response.data.single { it.pname == "example.updated" }
        assertTrue(update.exists == true)
        assertEquals("2.0", update.release.version)
        assertEquals(20L, update.apks.single().versionCode)
        assertEquals(listOf("arm64-v8a"), update.apks.single().arches)

        val noMatch = response.data.single { it.pname == "example.current" }
        assertFalse(noMatch.exists == true)
        assertTrue(noMatch.apks.isEmpty())
    }

    @Test
    fun updatesPartitionsMixedAppsIntoStableAndPreReleaseBatchesAndFiltersChannelsClientSide() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(false)
        prefs.setAppPreReleaseOverride("example.optin", PreReleaseOverride.ALLOW)

        val recordedRequests = CopyOnWriteArrayList<AppExistsRequest>()
        val fakeService = object : ApkMirrorService {
            override suspend fun appExists(request: AppExistsRequest): AppExistsResponse {
                recordedRequests.add(request)
                val data = request.pnames.map { pkg ->
                    when (pkg) {
                        "example.stable" -> AppExistsResponseData.of(
                            pname = pkg,
                            exists = true,
                            release = AppExistsResponseRelease(version = "2.0.0"),
                            apks = listOf(
                                AppExistsResponseApk(
                                    versionCode = 200L,
                                    link = "/apk/example/stable-2-0-0/",
                                    arches = listOf("arm64-v8a"),
                                    minapi = "24",
                                    signaturesSha1 = listOf("sig-stable")
                                )
                            )
                        )
                        "example.optin" -> AppExistsResponseData.of(
                            pname = pkg,
                            exists = true,
                            release = AppExistsResponseRelease(version = "2.1.0-beta.1"),
                            apks = listOf(
                                AppExistsResponseApk(
                                    versionCode = 210L,
                                    link = "/apk/example/optin-2-1-0-beta-1/",
                                    arches = listOf("arm64-v8a"),
                                    minapi = "24",
                                    signaturesSha1 = listOf("sig-optin")
                                )
                            )
                        )
                        else -> AppExistsResponseData.of(pname = pkg, exists = false)
                    }
                }
                return AppExistsResponse(_data = data, status = 200)
            }
        }

        val repo = ApkMirrorRepository(
            service = fakeService,
            prefs = prefs,
            supportedAbis = listOf("arm64-v8a"),
            arch = "arm64-v8a",
            api = 34
        )
        val apps = listOf(
            AppInstalled(
                name = "Stable App",
                packageName = "example.stable",
                version = "1.0.0",
                versionCode = 100L,
                signature = "sig-stable"
            ),
            AppInstalled(
                name = "OptIn App",
                packageName = "example.optin",
                version = "2.0.0",
                versionCode = 200L,
                signature = "sig-optin"
            )
        )

        val result = repo.updates(apps).first()
        assertEquals(2, recordedRequests.size)
        val stableReq = recordedRequests.single { "example.stable" in it.pnames }
        val optInReq = recordedRequests.single { "example.optin" in it.pnames }
        assertEquals(listOf("example.stable"), stableReq.pnames)
        assertEquals(listOf("alpha", "beta"), stableReq.exclude)
        assertEquals(listOf("example.optin"), optInReq.pnames)
        assertEquals(emptyList<String>(), optInReq.exclude)

        assertEquals(2, result.updates.size)
        assertEquals("2.0.0", result.updates.single { it.packageName == "example.stable" }.version)
        assertEquals("2.1.0-beta.1", result.updates.single { it.packageName == "example.optin" }.version)
    }

    @Test
    fun parseUpdatesAndKeylessHtmlEnforcePreReleaseChannelFilters() {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(true)
        // Allow only BETA; block RC and ALPHA
        prefs.preReleaseChannels.put(listOf(ReleaseAssetFilter.PreReleaseChannel.BETA))

        val repo = ApkMirrorRepository(
            service = object : ApkMirrorService {
                override suspend fun appExists(request: AppExistsRequest): AppExistsResponse =
                    AppExistsResponse(_data = emptyList(), status = 200)
            },
            prefs = prefs,
            supportedAbis = listOf("arm64-v8a"),
            arch = "arm64-v8a",
            api = 34
        )

        val rcApp = AppInstalled(name = "RC App", packageName = "example.rc", version = "1.0.0", versionCode = 100L, signature = "sig")
        val alphaApp = AppInstalled(name = "Alpha App", packageName = "example.alpha", version = "1.0.0", versionCode = 100L, signature = "sig")
        val betaApp = AppInstalled(name = "Beta App", packageName = "example.beta", version = "1.0.0", versionCode = 100L, signature = "sig")

        val responses = listOf(
            AppExistsResponseData.of(
                pname = "example.rc",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0-rc1"),
                apks = listOf(AppExistsResponseApk(versionCode = 200L, link = "/apk/rc/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig")))
            ),
            AppExistsResponseData.of(
                pname = "example.alpha",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0-alpha.2"),
                apks = listOf(AppExistsResponseApk(versionCode = 200L, link = "/apk/alpha/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig")))
            ),
            AppExistsResponseData.of(
                pname = "example.beta",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0-beta.1"),
                apks = listOf(AppExistsResponseApk(versionCode = 200L, link = "/apk/beta/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig")))
            )
        )

        val parsed = repo.parseUpdates(responses, listOf(rcApp, alphaApp, betaApp))
        assertEquals(listOf("example.beta"), parsed.map { it.packageName })

        val policy = PreReleasePolicy(prefs)
        val rcHtml = """
            <div class="appRow">
              <h5 class="appRowTitle"><a href="/apk/dev/rc-app/rc-app-2-0-0-rc1-release/" title="RC App 2.0.0-rc1">RC App 2.0.0-rc1</a></h5>
            </div>
        """.trimIndent()
        val betaHtml = """
            <div class="appRow">
              <h5 class="appRowTitle"><a href="/apk/dev/beta-app/beta-app-2-0-0-beta1-release/" title="Beta App 2.0.0-beta.1">Beta App 2.0.0-beta.1</a></h5>
            </div>
        """.trimIndent()

        assertNull(ApkMirrorRepository.parseKeylessSearchHtml(rcHtml, rcApp, allowPreReleases = true, preReleasePolicy = policy))
        val parsedBeta = ApkMirrorRepository.parseKeylessSearchHtml(betaHtml, betaApp, allowPreReleases = true, preReleasePolicy = policy)
        assertNotNull(parsedBeta)
        assertEquals("2.0.0-beta.1", parsedBeta?.version)
    }
}
