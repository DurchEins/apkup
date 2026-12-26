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
import com.apkup.util.AppJournal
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
    fun updatesSendsChannelBasedExcludeListsForGlobalPreReleaseFilters() = runBlocking {
        val sampleApp = listOf(
            AppInstalled(
                name = "Sample App",
                packageName = "example.app",
                version = "1.0.0",
                versionCode = 100L,
                signature = "sig"
            )
        )

        suspend fun recordedExcludeFor(
            prefs: Prefs?,
            includeGlobal: Boolean = true,
            channels: List<String>? = null
        ): List<String> {
            if (prefs != null) {
                prefs.includePreReleasesGlobal.put(includeGlobal)
                if (channels != null) {
                    prefs.preReleaseChannels.put(channels)
                }
            }
            val recorded = CopyOnWriteArrayList<AppExistsRequest>()
            val repo = ApkMirrorRepository(
                service = object : ApkMirrorService {
                    override suspend fun appExists(request: AppExistsRequest): AppExistsResponse {
                        recorded.add(request)
                        return AppExistsResponse(_data = emptyList(), status = 200)
                    }
                },
                prefs = prefs,
                supportedAbis = listOf("arm64-v8a"),
                arch = "arm64-v8a",
                api = 34
            )
            repo.updates(sampleApp).first()
            assertEquals(1, recorded.size)
            assertEquals(listOf("example.app"), recorded.single().pnames)
            return recorded.single().exclude
        }

        // PreReleaseChannel.DEFAULT = {BETA, RC} -> excludes alpha
        assertEquals(
            listOf("alpha"),
            recordedExcludeFor(
                prefs = Prefs(InMemoryPrefsBackend()),
                includeGlobal = true,
                channels = ReleaseAssetFilter.PreReleaseChannel.DEFAULT.toList()
            )
        )
        // RC only -> excludes both alpha and beta
        assertEquals(
            listOf("alpha", "beta"),
            recordedExcludeFor(
                prefs = Prefs(InMemoryPrefsBackend()),
                includeGlobal = true,
                channels = listOf(ReleaseAssetFilter.PreReleaseChannel.RC)
            )
        )
        // ALPHA only -> excludes beta
        assertEquals(
            listOf("beta"),
            recordedExcludeFor(
                prefs = Prefs(InMemoryPrefsBackend()),
                includeGlobal = true,
                channels = listOf(ReleaseAssetFilter.PreReleaseChannel.ALPHA)
            )
        )
        // ALPHA + BETA -> excludes nothing
        assertEquals(
            emptyList<String>(),
            recordedExcludeFor(
                prefs = Prefs(InMemoryPrefsBackend()),
                includeGlobal = true,
                channels = listOf(
                    ReleaseAssetFilter.PreReleaseChannel.ALPHA,
                    ReleaseAssetFilter.PreReleaseChannel.BETA
                )
            )
        )
        // Global disabled -> excludes both alpha and beta
        assertEquals(
            listOf("alpha", "beta"),
            recordedExcludeFor(
                prefs = Prefs(InMemoryPrefsBackend()),
                includeGlobal = false,
                channels = ReleaseAssetFilter.PreReleaseChannel.ALL.toList()
            )
        )
        // Null prefs -> excludes both alpha and beta
        assertEquals(
            listOf("alpha", "beta"),
            recordedExcludeFor(prefs = null)
        )
    }

    @Test
    fun updatesGroupsMixedPerAppOverridesAndGlobalChannelFiltersIntoDistinctBatches() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(true)
        prefs.preReleaseChannels.put(ReleaseAssetFilter.PreReleaseChannel.DEFAULT.toList())
        prefs.setAppPreReleaseOverride("example.allow", PreReleaseOverride.ALLOW)
        prefs.setAppPreReleaseOverride("example.block", PreReleaseOverride.BLOCK)

        val recordedRequests = CopyOnWriteArrayList<AppExistsRequest>()
        val fakeService = object : ApkMirrorService {
            override suspend fun appExists(request: AppExistsRequest): AppExistsResponse {
                recordedRequests.add(request)
                val data = request.pnames.map { pkg ->
                    val version = when {
                        "alpha" !in request.exclude -> "2.2.0-alpha.1"
                        "beta" !in request.exclude -> "2.1.0-beta.1"
                        else -> "2.0.0"
                    }
                    AppExistsResponseData.of(
                        pname = pkg,
                        exists = true,
                        release = AppExistsResponseRelease(version = version),
                        apks = listOf(
                            AppExistsResponseApk(
                                versionCode = 200L,
                                link = "/apk/example/$pkg/",
                                arches = listOf("arm64-v8a"),
                                minapi = "24",
                                signaturesSha1 = listOf("sig")
                            )
                        )
                    )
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
            AppInstalled(name = "Default 1", packageName = "example.default1", version = "1.0.0", versionCode = 100L, signature = "sig"),
            AppInstalled(name = "Allow", packageName = "example.allow", version = "1.0.0", versionCode = 100L, signature = "sig"),
            AppInstalled(name = "Block", packageName = "example.block", version = "1.0.0", versionCode = 100L, signature = "sig"),
            AppInstalled(name = "Default 2", packageName = "example.default2", version = "1.0.0", versionCode = 100L, signature = "sig")
        )

        val result = repo.updates(apps).first()
        assertEquals(3, recordedRequests.size)

        val defaultReq = recordedRequests.single { it.exclude == listOf("alpha") }
        val allowReq = recordedRequests.single { it.exclude.isEmpty() }
        val blockReq = recordedRequests.single { it.exclude == listOf("alpha", "beta") }

        assertEquals(listOf("example.default1", "example.default2"), defaultReq.pnames)
        assertEquals(listOf("example.allow"), allowReq.pnames)
        assertEquals(listOf("example.block"), blockReq.pnames)

        val updatesByPkg = result.updates.associateBy { it.packageName }
        assertEquals(4, updatesByPkg.size)
        assertEquals("2.1.0-beta.1", updatesByPkg["example.default1"]?.version)
        assertEquals("2.1.0-beta.1", updatesByPkg["example.default2"]?.version)
        assertEquals("2.2.0-alpha.1", updatesByPkg["example.allow"]?.version)
        assertEquals("2.0.0", updatesByPkg["example.block"]?.version)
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

    @Test
    fun parseUpdatesLogsCompactAppJournalSummaryWhenNewerCandidatesAreFilteredOut() {
        val journal = AppJournal(journalFile = null, maxEntries = 20)
        AppJournal.registerShared(journal)

        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(false)
        val repo = ApkMirrorRepository(
            service = object : ApkMirrorService {
                override suspend fun appExists(request: AppExistsRequest): AppExistsResponse =
                    AppExistsResponse(_data = emptyList(), status = 200)
            },
            prefs = prefs,
            supportedAbis = listOf("arm64-v8a"),
            arch = "arm64-v8a",
            api = 35
        )

        val apps = listOf(
            AppInstalled(name = "Missing", packageName = "example.missing", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "UpToDate", packageName = "example.uptodate", version = "2.0.0", versionCode = 20L, signature = "sig"),
            AppInstalled(name = "SigMismatch", packageName = "example.sig", version = "1.0.0", versionCode = 10L, signature = "sig-expected"),
            AppInstalled(name = "ArchMismatch", packageName = "example.arch", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "MinApiHigh", packageName = "example.minapi", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "WearOnly", packageName = "example.formfactor", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "BadLink", packageName = "example.badlink", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "PreRel", packageName = "example.prerelease", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "Downgrade", packageName = "example.downgrade", version = "2.0.0", versionCode = 10L, signature = "sig")
        )

        val responses = listOf(
            AppExistsResponseData.of(pname = "example.missing", exists = false),
            AppExistsResponseData.of(
                pname = "example.uptodate",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/uptodate/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.sig",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/sig/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig-other"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.arch",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/arch/", arches = listOf("x86_64"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.minapi",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/minapi/", arches = listOf("arm64-v8a"), minapi = "36", signaturesSha1 = listOf("sig"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.formfactor",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(
                        versionCode = 20L,
                        link = "/apk/wear/",
                        arches = listOf("arm64-v8a"),
                        minapi = "24",
                        capabilities = listOf("wear_standalone"),
                        signaturesSha1 = listOf("sig")
                    )
                )
            ),
            AppExistsResponseData.of(
                pname = "example.badlink",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "https://evil.example/apk/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.prerelease",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0-beta.1"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/prerelease/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.downgrade",
                exists = true,
                release = AppExistsResponseRelease(version = "1.9.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/downgrade/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            )
        )

        val parsed = repo.parseUpdates(responses, apps)
        assertTrue(parsed.isEmpty())

        val entries = journal.entries()
        assertEquals(1, entries.size)
        val line = entries.single()
        assertTrue(line.contains(" | Updates | APKMirror filter summary:"))
        assertTrue(line.contains("notExists=1"))
        assertTrue(line.contains("versionCode=1"))
        assertTrue(line.contains("signature=1"))
        assertTrue(line.contains("arch=1"))
        assertTrue(line.contains("minApi=1"))
        assertTrue(line.contains("formFactor=1"))
        assertTrue(line.contains("malformedLink=1"))
        assertTrue(line.contains("preRelease=1"))
        assertTrue(line.contains("versionUpgrade=1"))
        // Capped at 5 sample package names
        assertTrue(line.contains("droppedPackages=[example.sig, example.arch, example.minapi, example.formfactor, example.badlink]"))
        assertFalse(line.contains("example.prerelease"))
        assertFalse(line.contains("https://"))
        assertFalse(line.contains("javascript:"))
    }

    @Test
    fun parseUpdatesSkipsAppJournalWhenNoNewerCandidatesWereDropped() {
        val journal = AppJournal(journalFile = null, maxEntries = 20)
        AppJournal.registerShared(journal)

        val repo = ApkMirrorRepository(
            service = object : ApkMirrorService {
                override suspend fun appExists(request: AppExistsRequest): AppExistsResponse =
                    AppExistsResponse(_data = emptyList(), status = 200)
            },
            supportedAbis = listOf("arm64-v8a"),
            arch = "arm64-v8a",
            api = 35
        )

        val apps = listOf(
            AppInstalled(name = "Missing", packageName = "example.missing", version = "1.0.0", versionCode = 10L, signature = "sig"),
            AppInstalled(name = "UpToDate", packageName = "example.current", version = "2.0.0", versionCode = 20L, signature = "sig"),
            AppInstalled(name = "Accepted", packageName = "example.accepted", version = "1.0.0", versionCode = 10L, signature = "sig")
        )
        val responses = listOf(
            AppExistsResponseData.of(pname = "example.missing", exists = false),
            AppExistsResponseData.of(
                pname = "example.current",
                exists = true,
                release = AppExistsResponseRelease(version = "2.0.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 20L, link = "/apk/current/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            ),
            AppExistsResponseData.of(
                pname = "example.accepted",
                exists = true,
                release = AppExistsResponseRelease(version = "1.1.0"),
                apks = listOf(
                    AppExistsResponseApk(versionCode = 11L, link = "/apk/accepted/", arches = listOf("arm64-v8a"), minapi = "24", signaturesSha1 = listOf("sig"))
                )
            )
        )

        val parsed = repo.parseUpdates(responses, apps)
        assertEquals(listOf("example.accepted"), parsed.map { it.packageName })
        assertTrue(journal.entries().isEmpty())
    }

    @Test
    fun parseUpdatesAcceptsGooglePlayStoreAndPlayServicesBuildSuffixes() {
        val journal = AppJournal(journalFile = null, maxEntries = 20)
        AppJournal.registerShared(journal)

        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(false)
        val repo = ApkMirrorRepository(
            service = object : ApkMirrorService {
                override suspend fun appExists(request: AppExistsRequest): AppExistsResponse =
                    AppExistsResponse(_data = emptyList(), status = 200)
            },
            prefs = prefs,
            supportedAbis = listOf("arm64-v8a"),
            arch = "arm64-v8a",
            api = 36
        )

        val apps = listOf(
            AppInstalled(
                name = "Google Play Store",
                packageName = "com.android.vending",
                version = "54.9.11-34 [0] [PR] 1037598933",
                versionCode = 85491130L,
                signature = "google-sig"
            ),
            AppInstalled(
                name = "Google Play Services",
                packageName = "com.google.android.gms",
                version = "26.48.32 (260400-1038320082)",
                versionCode = 26483238L,
                signature = "google-sig"
            )
        )

        val responses = listOf(
            AppExistsResponseData.of(
                pname = "com.android.vending",
                exists = true,
                release = AppExistsResponseRelease(version = "54.9.11-31 [0] [PR] 1038000000"),
                apks = listOf(
                    AppExistsResponseApk(
                        versionCode = 85491140L,
                        link = "/apk/google-inc/google-play-store/google-play-store-54-9-11-release/",
                        arches = listOf("arm64-v8a"),
                        minapi = "31",
                        signaturesSha1 = listOf("google-sig")
                    )
                )
            ),
            AppExistsResponseData.of(
                pname = "com.google.android.gms",
                exists = true,
                release = AppExistsResponseRelease(version = "26.48.32 (190400-1039000000)"),
                apks = listOf(
                    AppExistsResponseApk(
                        versionCode = 26483240L,
                        link = "/apk/google-inc/google-play-services/google-play-services-26-48-32-release/",
                        arches = listOf("arm64-v8a"),
                        minapi = "31",
                        signaturesSha1 = listOf("google-sig")
                    )
                )
            )
        )

        val parsed = repo.parseUpdates(responses, apps)
        assertEquals(listOf("com.android.vending", "com.google.android.gms"), parsed.map { it.packageName })
        assertTrue(journal.entries().isEmpty())
    }
}
