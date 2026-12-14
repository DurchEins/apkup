package com.apkup

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.CustomFDroidRepo
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.CustomFDroidReposRepository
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
import java.util.Locale

class FDroidUrlNormalizationAndErrorGuardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `normalizeRepoBaseUrl appends repo for bare domains and fdroid paths while preserving archive and custom paths`() {
        assertEquals("https://f-droid.org/repo", FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org"))
        assertEquals("https://f-droid.org/repo", FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/"))
        assertEquals("https://f-droid.org/repo", FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/repo/"))
        assertEquals("https://apt.izzysoft.de/fdroid/repo", FDroidRepoConfig.normalizeRepoBaseUrl("https://apt.izzysoft.de/fdroid"))
        assertEquals("https://apt.izzysoft.de/fdroid/repo", FDroidRepoConfig.normalizeRepoBaseUrl("https://apt.izzysoft.de/fdroid/"))
        assertEquals("https://apt.izzysoft.de/fdroid/repo", FDroidRepoConfig.normalizeRepoBaseUrl("fdroidrepo://apt.izzysoft.de/fdroid"))
        assertEquals("https://f-droid.org/repo", FDroidRepoConfig.normalizeRepoBaseUrl("fdroidrepos://f-droid.org"))

        // Preserve /archive and custom subpaths
        assertEquals("https://f-droid.org/archive", FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/archive"))
        assertEquals("https://f-droid.org/archive", FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/archive/"))
        assertEquals("https://apt.izzysoft.de/fdroid/archive", FDroidRepoConfig.normalizeRepoBaseUrl("https://apt.izzysoft.de/fdroid/archive/"))
        assertEquals("https://repo.example.org/custom-apps", FDroidRepoConfig.normalizeRepoBaseUrl("https://repo.example.org/custom-apps"))
        assertEquals("https://repo.example.org/custom-apps", FDroidRepoConfig.normalizeRepoBaseUrl("https://repo.example.org/custom-apps/"))

        // Non-HTTPS remains rejected
        assertNull(FDroidRepoConfig.normalizeRepoBaseUrl("http://f-droid.org/repo"))
    }

    @Test
    fun `normalizeRepoBaseUrl strips known index filenames before applying repo suffix`() {
        val indexFiles = listOf(
            "index-v2.json",
            "index-v1.jar",
            "index-v1.json",
            "entry.jar",
            "entry.json",
            "index.jar",
            "index.xml",
            "INDEX-V2.JSON"
        )
        for (file in indexFiles) {
            assertEquals(
                "Bare domain with $file must normalize to /repo",
                "https://f-droid.org/repo",
                FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/$file")
            )
            assertEquals(
                "/fdroid with $file must normalize to /fdroid/repo",
                "https://apt.izzysoft.de/fdroid/repo",
                FDroidRepoConfig.normalizeRepoBaseUrl("https://apt.izzysoft.de/fdroid/$file")
            )
            assertEquals(
                "/repo with $file must normalize to /repo",
                "https://f-droid.org/repo",
                FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/repo/$file?fingerprint=abc#frag")
            )
            assertEquals(
                "/archive with $file must preserve /archive",
                "https://f-droid.org/archive",
                FDroidRepoConfig.normalizeRepoBaseUrl("https://f-droid.org/archive/$file")
            )
            assertEquals(
                "Custom subpath with $file must preserve custom subpath",
                "https://repo.example.org/custom-apps",
                FDroidRepoConfig.normalizeRepoBaseUrl("https://repo.example.org/custom-apps/$file")
            )
        }
    }

    @Test
    fun `parseShareInput normalizes URLs so preset fingerprint displayName and id match canonically`() {
        val bare = FDroidRepoConfig.parseShareInput("https://f-droid.org").getOrThrow()
        val withIndex = FDroidRepoConfig.parseShareInput("https://f-droid.org/index-v2.json").getOrThrow()
        val canonical = FDroidRepoConfig.parseShareInput("https://f-droid.org/repo").getOrThrow()

        assertEquals("https://f-droid.org/repo", bare.url)
        assertEquals(canonical.url, bare.url)
        assertEquals(canonical.url, withIndex.url)
        assertEquals(FDroidRepoConfig.FDROID_OFFICIAL_FINGERPRINT, bare.fingerprint)
        assertEquals(FDroidRepoConfig.FDROID_OFFICIAL_FINGERPRINT, withIndex.fingerprint)
        assertEquals(canonical.name, bare.name)
        assertEquals(canonical.name, withIndex.name)
        assertEquals("f-droid.org (repo)", bare.name)
        assertEquals(canonical.id, bare.id)
        assertEquals(canonical.id, withIndex.id)

        val izzyFdroid = FDroidRepoConfig.parseShareInput("https://apt.izzysoft.de/fdroid/entry.jar").getOrThrow()
        assertEquals("https://apt.izzysoft.de/fdroid/repo", izzyFdroid.url)
        assertEquals(FDroidRepoConfig.IZZY_FINGERPRINT, izzyFdroid.fingerprint)

        val newPipe = FDroidRepoConfig.parseShareInput("https://archive.newpipe.net/fdroid").getOrThrow()
        assertEquals("https://archive.newpipe.net/fdroid/repo", newPipe.url)
        assertEquals(FDroidRepoConfig.NEWPIPE_FINGERPRINT, newPipe.fingerprint)

        val microG = FDroidRepoConfig.parseShareInput("https://microg.org/fdroid/index-v1.jar").getOrThrow()
        assertEquals("https://microg.org/fdroid/repo", microG.url)
        assertEquals(FDroidRepoConfig.MICROG_FINGERPRINT, microG.fingerprint)

        val guardian = FDroidRepoConfig.parseShareInput("https://guardianproject.info/fdroid").getOrThrow()
        assertEquals("https://guardianproject.info/fdroid/repo", guardian.url)
        assertEquals(FDroidRepoConfig.GUARDIAN_FINGERPRINT, guardian.fingerprint)

        // Archive path stays separate and does not match official /repo preset
        val archive = FDroidRepoConfig.parseShareInput("https://f-droid.org/archive/index-v1.jar").getOrThrow()
        assertEquals("https://f-droid.org/archive", archive.url)
        assertEquals("f-droid.org (archive)", archive.name)
        assertEquals("", archive.fingerprint)
    }

    @Test
    fun `Prefs addCustomFDroidRepo persists canonical URL and blocks unnormalized duplicates`() {
        val prefs = Prefs(InMemoryPrefsBackend())

        // Direct caller passing unnormalized URL with index filename
        val added = prefs.addCustomFDroidRepo(
            FDroidRepoConfig(
                id = "custom_raw",
                name = "Custom Raw",
                url = "https://custom.example.org/fdroid/index-v2.json",
                fingerprint = ""
            )
        )
        assertTrue(added)

        val stored = prefs.getFDroidRepos().first { it.id == "custom_raw" }
        assertEquals("https://custom.example.org/fdroid/repo", stored.url)
        assertEquals("https://custom.example.org/fdroid/repo", stored.normalizedUrl)

        // Equivalent unnormalized variants are rejected as duplicates
        assertFalse(
            prefs.addCustomFDroidRepo(
                FDroidRepoConfig(id = "custom_dup1", name = "Dup 1", url = "https://custom.example.org/fdroid")
            )
        )
        assertFalse(
            prefs.addCustomFDroidRepo(
                FDroidRepoConfig(id = "custom_dup2", name = "Dup 2", url = "https://custom.example.org/fdroid/repo/")
            )
        )
        assertEquals(1, prefs.getFDroidRepos().count { it.normalizedUrl == "https://custom.example.org/fdroid/repo" })

        // Adding a built-in preset via bare domain enables the preset without creating a custom duplicate
        assertFalse(prefs.getFDroidRepos().first { it.id == FDroidRepoConfig.ID_FDROID_OFFICIAL }.enabled)
        assertTrue(
            prefs.addCustomFDroidRepo(
                FDroidRepoConfig(id = "custom_fdroid", name = "F-Droid", url = "https://f-droid.org/index-v2.json")
            )
        )
        val afterPresetAdd = prefs.getFDroidRepos()
        assertTrue(afterPresetAdd.first { it.id == FDroidRepoConfig.ID_FDROID_OFFICIAL }.enabled)
        assertFalse(afterPresetAdd.any { it.id == "custom_fdroid" })
    }

    @Test
    fun `Prefs migrateLegacyCustomFDroidRepos maps bare fdroid and index URLs to presets and canonical custom URLs`() {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useCustomFDroidRepos.put(true)
            writeCustomFDroidRepos(
                listOf(
                    CustomFDroidRepo(
                        id = "legacy_fdroid",
                        name = "F-Droid Bare",
                        baseUrl = "https://f-droid.org",
                        fingerprint = "",
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "legacy_newpipe",
                        name = "NewPipe Legacy",
                        baseUrl = "https://archive.newpipe.net/fdroid",
                        fingerprint = "",
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "legacy_microg",
                        name = "microG Index",
                        baseUrl = "https://microg.org/fdroid/index-v2.json",
                        fingerprint = "",
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "legacy_custom",
                        name = "Custom Bare",
                        baseUrl = "https://legacy.example.org",
                        fingerprint = "",
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "legacy_archive",
                        name = "F-Droid Archive",
                        baseUrl = "https://f-droid.org/archive/index-v1.jar",
                        fingerprint = "",
                        enabled = true
                    )
                )
            )
        }

        prefs.migrateLegacyCustomFDroidRepos()

        assertFalse(prefs.useCustomFDroidRepos.get())
        assertTrue(prefs.readCustomFDroidReposSafe().isEmpty())

        val unified = prefs.getFDroidRepos()
        assertTrue(unified.first { it.id == FDroidRepoConfig.ID_FDROID_OFFICIAL }.enabled)
        assertTrue(unified.first { it.id == FDroidRepoConfig.ID_NEWPIPE }.enabled)
        assertTrue(unified.first { it.id == FDroidRepoConfig.ID_MICROG }.enabled)

        // No duplicate custom entries created for matched presets
        assertFalse(unified.any { it.id == "legacy_fdroid" })
        assertFalse(unified.any { it.id == "legacy_newpipe" })
        assertFalse(unified.any { it.id == "legacy_microg" })

        // Custom bare domain normalized to /repo and /archive preserved separately
        val migratedCustom = unified.firstOrNull { it.id == "legacy_custom" }
        assertNotNull(migratedCustom)
        assertEquals("https://legacy.example.org/repo", migratedCustom!!.url)
        assertTrue(migratedCustom.enabled)

        val migratedArchive = unified.firstOrNull { it.id == "legacy_archive" }
        assertNotNull(migratedArchive)
        assertEquals("https://f-droid.org/archive", migratedArchive!!.url)
        assertTrue(migratedArchive.enabled)
    }

    @Test
    fun `CustomFDroidReposRepository does not invoke onBatchSuccess on total failure`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
            useCustomFDroidRepos.put(true)
            writeCustomFDroidRepos(
                listOf(
                    CustomFDroidRepo(
                        id = "fail_1",
                        name = "BrokenRepoA",
                        baseUrl = "https://broken-a.example.org/fdroid/repo",
                        fingerprint = "INVALID_FINGERPRINT",
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "fail_2",
                        name = "BrokenRepoB",
                        baseUrl = "https://broken-b.example.org/fdroid/repo",
                        fingerprint = "",
                        enabled = true
                    )
                )
            )
        }

        val failingClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(500)
                    .message("Internal Server Error")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            })
            .build()

        val customRepos = CustomFDroidReposRepository(
            context = null,
            okHttpClient = failingClient,
            gson = Gson(),
            prefs = prefs,
            baseCacheDirectory = tempFolder.newFolder("total_failure_cache")
        )

        val apps = listOf(
            AppInstalled(
                name = "Test App",
                packageName = "org.example.testapp",
                version = "1.0.0",
                versionCode = 1L
            )
        )

        var batchSuccessCalled = false
        val result = customRepos.updates(apps, onBatchSuccess = { batchSuccessCalled = true }).first()

        assertFalse("onBatchSuccess must NOT be called when all custom repos fail", batchSuccessCalled)
        assertEquals(0, result.successfulRequests)
        assertTrue("failedRequests must be > 0 on total failure", result.failedRequests >= 2)
        assertTrue(result.updates.isEmpty())
        assertNotNull(result.failureSummary)
        assertTrue(result.failureSummary.orEmpty().contains("BrokenRepoA"))
        assertTrue(result.failureSummary.orEmpty().contains("BrokenRepoB"))
    }

    @Test
    fun `CustomFDroidReposRepository invokes onBatchSuccess and keeps updates and failures on mixed results`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            useIzzyOnDroid.put(false)
            useCustomFDroidRepos.put(true)
            writeCustomFDroidRepos(
                listOf(
                    CustomFDroidRepo(
                        id = "fail_repo",
                        name = "BrokenRepo",
                        baseUrl = "https://broken.example.org/fdroid/repo",
                        fingerprint = "INVALID_FP",
                        enabled = true
                    ),
                    CustomFDroidRepo(
                        id = "ok_repo",
                        name = "HealthyRepo",
                        baseUrl = "https://healthy.example.org/fdroid/repo",
                        fingerprint = "",
                        enabled = true
                    )
                )
            )
        }

        val cacheRoot = tempFolder.newFolder("mixed_results_cache")
        val normalizedHealthyUrl = "https://healthy.example.org/fdroid/repo/"
        val healthyDirHash = normalizedHealthyUrl.lowercase(Locale.ROOT).hashCode().toUInt().toString(16)
        val healthyRepoCacheDir = File(cacheRoot, "repo_$healthyDirHash").apply { mkdirs() }
        File(healthyRepoCacheDir, "index-v1.json").writeText(
            """
            {
              "repo": {"timestamp": 1700000000000},
              "packages": {
                "org.example.watched": [
                  {
                    "apkName": "watched-20.apk",
                    "versionName": "2.0.0",
                    "versionCode": 20,
                    "size": 4096,
                    "hash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                    "hashType": "sha256",
                    "signer": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    "minSdkVersion": 0
                  }
                ]
              }
            }
            """.trimIndent()
        )
        File(healthyRepoCacheDir, "index.meta").writeText("\"etag-v1\"\n\n\nv1")

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val path = chain.request().url.encodedPath
                val statusCode = if (path.endsWith("/index-v1.jar")) 304 else 404
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message(if (statusCode == 304) "Not Modified" else "Not Found")
                    .body("".toResponseBody("text/plain".toMediaType()))
                    .build()
            })
            .build()

        val customRepos = CustomFDroidReposRepository(
            context = null,
            okHttpClient = client,
            gson = Gson(),
            prefs = prefs,
            baseCacheDirectory = cacheRoot
        )

        val apps = listOf(
            AppInstalled(
                name = "Watched App",
                packageName = "org.example.watched",
                version = "",
                versionCode = -1L,
                isWatchedOnly = true
            )
        )

        var batchPackages: List<String>? = null
        val result = customRepos.updates(apps, onBatchSuccess = { batchPackages = it }).first()

        assertEquals(listOf("org.example.watched"), batchPackages)
        assertEquals(1, result.updates.size)
        assertTrue(result.successfulRequests >= 1)
        assertTrue(result.failedRequests >= 1)
        assertNotNull(result.failureSummary)
        assertTrue(result.failureSummary!!.contains("BrokenRepo"))
    }
}
