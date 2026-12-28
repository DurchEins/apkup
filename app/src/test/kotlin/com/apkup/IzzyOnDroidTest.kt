package com.apkup

import com.apkup.data.fdroid.FDroidIndexEngine
import com.apkup.data.izzy.IzzyAppInfo
import com.apkup.data.izzy.IzzyIndexResponse
import com.apkup.data.izzy.IzzyPackageInfo
import com.apkup.data.izzy.sanitized
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.prefs.Prefs
import com.apkup.repository.IzzyOnDroidRepository
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IzzyOnDroidTest {

    private val gson = Gson()
    private val repo = IzzyOnDroidRepository(
        okHttpClient = OkHttpClient(),
        gson = gson
    )

    private val validSha256 = "24dfc0b490f0559e8f495ca9b50b552fa82a20dc3e3a4e98f01f8e123456789a"
    private val differentSha256 = "1111111122222222333333334444444455555555666666667777777788888888"

    @Test
    fun normalizeSha256RemovesColonsSpacesAndConvertsToLowercase() {
        assertEquals("abcdef123456", repo.normalizeSha256("AB:CD:EF:12:34:56"))
        assertEquals("abcdef123456", repo.normalizeSha256("  ab:cd:ef:12:34:56  "))
        assertEquals("abcdef123456", repo.normalizeSha256("ab cd ef 12 34 56"))
        assertEquals("", repo.normalizeSha256(null))
        assertEquals("", repo.normalizeSha256(""))
    }

    @Test
    fun signatureMatchingAcceptsIdenticalHashesRegardlessOfCaseAndColons() {
        val withColons = "24:DF:C0:B4:90:F0:55:9E:8F:49:5C:A9:B5:0B:55:2F:A8:2A:20:DC:3E:3A:4E:98:F0:1F:8E:12:34:56:78:9A"
        assertTrue(repo.isSignatureMatching(withColons, validSha256))
        assertTrue(repo.isSignatureMatching(validSha256, withColons))
        assertTrue(repo.isSignatureMatching(validSha256.uppercase(), validSha256.lowercase()))
    }

    @Test
    fun signatureMatchingRejectsMismatchesAndEmptyHashes() {
        assertFalse(repo.isSignatureMatching(validSha256, differentSha256))
        assertFalse(repo.isSignatureMatching("", validSha256))
        assertFalse(repo.isSignatureMatching(null, validSha256))
        assertFalse(repo.isSignatureMatching(validSha256, null))
        assertFalse(repo.isSignatureMatching("   ", validSha256))

        // Default empty SHA-256 (hash of empty byte array) must be strictly rejected
        assertFalse(repo.isSignatureMatching("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", validSha256))
    }

    @Test
    fun abiCompatibilityAcceptsUniversalAndMatchingAbis() {
        val supportedAbis = arrayOf("arm64-v8a", "armeabi-v7a")

        // Universal (null or empty nativecode)
        assertTrue(repo.isAbiCompatible(null, supportedAbis))
        assertTrue(repo.isAbiCompatible(emptyList(), supportedAbis))

        // Matching ABI
        assertTrue(repo.isAbiCompatible(listOf("arm64-v8a"), supportedAbis))
        assertTrue(repo.isAbiCompatible(listOf("x86", "arm64-v8a"), supportedAbis))

        // Incompatible ABI
        assertFalse(repo.isAbiCompatible(listOf("x86"), supportedAbis))
        assertFalse(repo.isAbiCompatible(listOf("x86_64"), supportedAbis))
    }

    @Test
    fun sdkCompatibilityValidatesMinSdkThreshold() {
        val currentSdk = 34
        assertTrue(repo.isSdkCompatible(0, currentSdk))
        assertTrue(repo.isSdkCompatible(21, currentSdk))
        assertTrue(repo.isSdkCompatible(34, currentSdk))
        assertFalse(repo.isSdkCompatible(35, currentSdk))
    }

    @Test
    fun findBestPackageSelectsHighestCompatibleVersionCodeWithValidSignature() {
        val installedApp = AppInstalled(
            name = "Test App",
            packageName = "org.example.app",
            version = "1.0.0",
            versionCode = 100L,
            signatureSha256 = validSha256
        )

        val candidateOlder = IzzyPackageInfo(
            versionName = "0.9.0",
            versionCode = 90L,
            apkName = "app_90.apk",
            signer = validSha256
        )
        val candidateDifferentSignature = IzzyPackageInfo(
            versionName = "1.2.0",
            versionCode = 120L,
            apkName = "app_120.apk",
            signer = differentSha256
        )
        val candidateIncompatibleAbi = IzzyPackageInfo(
            versionName = "1.3.0",
            versionCode = 130L,
            apkName = "app_130.apk",
            signer = validSha256,
            nativecode = listOf("x86")
        )
        val candidateValid1 = IzzyPackageInfo(
            versionName = "1.1.0",
            versionCode = 110L,
            apkName = "app_110.apk",
            signer = validSha256,
            nativecode = listOf("arm64-v8a")
        )
        val candidateValid2Highest = IzzyPackageInfo(
            versionName = "1.1.5",
            versionCode = 115L,
            apkName = "app_115.apk",
            signer = validSha256,
            nativecode = listOf("arm64-v8a")
        )

        val packages = listOf(
            candidateOlder,
            candidateDifferentSignature,
            candidateIncompatibleAbi,
            candidateValid1,
            candidateValid2Highest
        )

        val best = repo.findBestPackage(
            app = installedApp,
            packages = packages,
            supportedAbis = arrayOf("arm64-v8a"),
            currentSdk = 34
        )

        assertNotNull(best)
        assertEquals(115L, best!!.versionCode)
        assertEquals("1.1.5", best.versionName)
        assertEquals("app_115.apk", best.apkName)
    }

    @Test
    fun parseIndexJsonStructureCorrectlyMapsAppsAndPackages() {
        val sampleJson = """
            {
              "repo": {
                "name": "IzzyOnDroid",
                "timestamp": 1700000000
              },
              "apps": [
                {
                  "packageName": "com.test.foobar",
                  "name": "Foo Bar App",
                  "summary": "Great open-source app"
                }
              ],
              "packages": {
                "com.test.foobar": [
                  {
                    "versionName": "2.0.0",
                    "versionCode": 200,
                    "size": 1234567,
                    "apkName": "foobar_200.apk",
                    "signer": "$validSha256",
                    "minSdkVersion": 26,
                    "nativecode": ["arm64-v8a"]
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = gson.fromJson(sampleJson, IzzyIndexResponse::class.java)
        assertEquals("IzzyOnDroid", parsed.repo?.name)
        assertEquals(1, parsed.apps.size)
        assertEquals("com.test.foobar", parsed.apps[0].packageName)
        assertEquals("Foo Bar App", parsed.apps[0].name)

        val pkgList = parsed.packages["com.test.foobar"]
        assertNotNull(pkgList)
        assertEquals(1, pkgList!!.size)
        assertEquals(200L, pkgList[0].versionCode)
        assertEquals("foobar_200.apk", pkgList[0].apkName)
    }

    @Test
    fun parseZipStreamAndSaveCreatesTargetFileAndCleansTempFile() {
        val tempTestDir = java.nio.file.Files.createTempDirectory("izzy_test").toFile()
        try {
            val testRepo = IzzyOnDroidRepository(
                okHttpClient = OkHttpClient(),
                gson = gson,
                cacheDirectory = tempTestDir
            )

            val sampleJson = """
                {
                  "repo": { "name": "IzzyOnDroid" },
                  "apps": [ { "packageName": "com.test.atomic", "name": "Atomic Test" } ],
                  "packages": {}
                }
            """.trimIndent()

            val byteOut = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(byteOut).use { zipOut ->
                zipOut.putNextEntry(java.util.zip.ZipEntry("index-v1.json"))
                zipOut.write(sampleJson.toByteArray(Charsets.UTF_8))
                zipOut.closeEntry()
            }

            val parsed = testRepo.parseZipStreamAndSave(java.io.ByteArrayInputStream(byteOut.toByteArray()))
            assertEquals("IzzyOnDroid", parsed.repo?.name)
            assertEquals("com.test.atomic", parsed.apps[0].packageName)

            val targetFile = java.io.File(tempTestDir, "index-v1.json")
            val tempFile = java.io.File(tempTestDir, "index-v1.json.tmp")
            assertTrue("Target cache file must exist", targetFile.exists())
            assertTrue("Target cache file must not be empty", targetFile.length() > 0)
            assertFalse("Temp file must be cleaned up", tempFile.exists())
        } finally {
            tempTestDir.deleteRecursively()
        }
    }

    @Test
    fun findBestPackageRespectsV1SuggestedVersionCodeAndHandlesNonNumericValuesDefensively() {
        val sampleJson = """
            {
              "repo": { "name": "F-Droid V1 Test", "timestamp": 1700000000 },
              "apps": [
                {
                  "packageName": "org.example.v1app",
                  "name": "V1 App",
                  "suggestedVersionCode": "200"
                }
              ],
              "packages": {
                "org.example.v1app": [
                  {
                    "versionName": "2.0.0",
                    "versionCode": 200,
                    "apkName": "v1app_200.apk",
                    "signer": "$validSha256",
                    "minSdkVersion": 24
                  },
                  {
                    "versionName": "2.0.5",
                    "versionCode": 205,
                    "apkName": "v1app_205.apk",
                    "signer": "$validSha256",
                    "minSdkVersion": 24
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = gson.fromJson(sampleJson, IzzyIndexResponse::class.java)
        val appInfo = parsed.apps.single()
        assertEquals("200", appInfo.suggestedVersionCode)
        val packages = parsed.packages["org.example.v1app"].orEmpty()
        assertEquals(2, packages.size)

        val installed = AppInstalled(
            name = "V1 App",
            packageName = "org.example.v1app",
            version = "1.0.0",
            versionCode = 100L,
            signatureSha256 = validSha256
        )

        val prefs = Prefs(com.apkup.prefs.InMemoryPrefsBackend())
        prefs.includePreReleasesGlobal.put(false)
        val policyRepo = IzzyOnDroidRepository(okHttpClient = OkHttpClient(), gson = gson, prefs = prefs)

        // Without pre-release opt-in, package 205 (> suggestedVersionCode 200) is filtered out
        val stableBest = policyRepo.findBestPackage(
            app = installed,
            packages = packages,
            supportedAbis = arrayOf("arm64-v8a"),
            currentSdk = 34,
            suggestedVersionCode = appInfo.suggestedVersionCode
        )
        assertNotNull(stableBest)
        assertEquals(200L, stableBest?.versionCode)

        // Non-numeric or null suggestedVersionCode is treated defensively as unset
        val defensiveBest = policyRepo.findBestPackage(
            app = installed,
            packages = packages,
            supportedAbis = arrayOf("arm64-v8a"),
            currentSdk = 34,
            suggestedVersionCode = "not-a-number"
        )
        assertEquals(205L, defensiveBest?.versionCode)

        // With per-app ALLOW override, package 205 is selected even with suggestedVersionCode = "200"
        prefs.setAppPreReleaseOverride("org.example.v1app", com.apkup.data.ui.PreReleaseOverride.ALLOW)
        val optInBest = policyRepo.findBestPackage(
            app = installed,
            packages = packages,
            supportedAbis = arrayOf("arm64-v8a"),
            currentSdk = 34,
            suggestedVersionCode = appInfo.suggestedVersionCode
        )
        assertEquals(205L, optInBest?.versionCode)
    }

    @Test
    fun v1DeserializationMapsSourceCodeWithLegacySourceFallbackAndSanitizesBlankValues() {
        val sampleJson = """
            {
              "repo": { "name": "F-Droid V1", "timestamp": 1700000000 },
              "apps": [
                {
                  "packageName": "org.example.official",
                  "name": "Official V1",
                  "sourceCode": "  https://github.com/example/official  "
                },
                {
                  "packageName": "org.example.legacy",
                  "name": "Legacy Source",
                  "source": "https://gitlab.com/example/legacy"
                },
                {
                  "packageName": "org.example.empty",
                  "name": "Empty Source",
                  "sourceCode": ""
                },
                {
                  "packageName": "org.example.whitespace",
                  "name": "Whitespace Source",
                  "sourceCode": "   "
                },
                {
                  "packageName": "org.example.nullsource",
                  "name": "Null Source",
                  "sourceCode": null
                }
              ],
              "packages": {}
            }
        """.trimIndent()

        // 1. Direct Gson deserialization + sanitized()
        val parsedDirect = gson.fromJson(sampleJson, IzzyIndexResponse::class.java).sanitized()
        val directByPkg = parsedDirect.apps.associateBy { it.packageName }
        assertEquals("https://github.com/example/official", directByPkg["org.example.official"]?.source)
        assertEquals("https://gitlab.com/example/legacy", directByPkg["org.example.legacy"]?.source)
        assertNull(directByPkg["org.example.empty"]?.source)
        assertNull(directByPkg["org.example.whitespace"]?.source)
        assertNull(directByPkg["org.example.nullsource"]?.source)

        // 2. Streaming V1 parser in FDroidIndexEngine
        val tempFile = java.nio.file.Files.createTempFile("fdroid_v1_sourcecode_", ".json").toFile()
        try {
            tempFile.writeText(sampleJson, Charsets.UTF_8)
            val parsedStream = FDroidIndexEngine.streamParseV1IndexFile(
                file = tempFile,
                installedPackages = null,
                gson = gson
            )
            val streamByPkg = parsedStream.apps.associateBy { it.packageName }
            assertEquals("https://github.com/example/official", streamByPkg["org.example.official"]?.source)
            assertEquals("https://gitlab.com/example/legacy", streamByPkg["org.example.legacy"]?.source)
            assertNull(streamByPkg["org.example.empty"]?.source)
            assertNull(streamByPkg["org.example.whitespace"]?.source)
            assertNull(streamByPkg["org.example.nullsource"]?.source)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun updatesEmitsFlatMultiRepoCandidatesWithEmptyAlternatives() = runBlocking {
        val tempDir = java.nio.file.Files.createTempDirectory("izzy_multirepo_flat").toFile()
        try {
            val prefs = Prefs(com.apkup.prefs.InMemoryPrefsBackend())
            prefs.useIzzyOnDroid.put(true)
            prefs.setFDroidRepoEnabled(com.apkup.data.fdroid.FDroidRepoConfig.ID_IZZYONDROID, false)
            prefs.setFDroidRepoEnabled(com.apkup.data.fdroid.FDroidRepoConfig.ID_FDROID_OFFICIAL, true)
            prefs.setFDroidRepoEnabled(com.apkup.data.fdroid.FDroidRepoConfig.ID_NEWPIPE, true)

            val apkShaA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
            val apkShaB = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
            val fdroidDir = java.io.File(tempDir, com.apkup.data.fdroid.FDroidRepoConfig.ID_FDROID_OFFICIAL).apply { mkdirs() }
            val newPipeDir = java.io.File(tempDir, com.apkup.data.fdroid.FDroidRepoConfig.ID_NEWPIPE).apply { mkdirs() }

            java.io.File(fdroidDir, "index-v1.json").writeText(
                """
                {
                  "repo": { "name": "F-Droid", "timestamp": 1700000000 },
                  "apps": [ { "packageName": "org.schabi.newpipe", "name": "NewPipe" } ],
                  "packages": {
                    "org.schabi.newpipe": [
                      {
                        "versionName": "0.27.0",
                        "versionCode": 995,
                        "size": 10000000,
                        "apkName": "org.schabi.newpipe_995.apk",
                        "hash": "$apkShaA",
                        "hashType": "sha256",
                        "signer": "$validSha256",
                        "minSdkVersion": 0
                      }
                    ]
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
            java.io.File(newPipeDir, "index-v1.json").writeText(
                """
                {
                  "repo": { "name": "NewPipe Repo", "timestamp": 1700000000 },
                  "apps": [ { "packageName": "org.schabi.newpipe", "name": "NewPipe" } ],
                  "packages": {
                    "org.schabi.newpipe": [
                      {
                        "versionName": "0.27.2",
                        "versionCode": 998,
                        "size": 10500000,
                        "apkName": "org.schabi.newpipe_998.apk",
                        "hash": "$apkShaB",
                        "hashType": "sha256",
                        "signer": "$validSha256",
                        "minSdkVersion": 0
                      }
                    ]
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )

            val offlineClient = OkHttpClient.Builder()
                .addInterceptor { throw java.io.IOException("offline test") }
                .build()
            val multiRepo = IzzyOnDroidRepository(
                okHttpClient = offlineClient,
                gson = gson,
                prefs = prefs,
                cacheDirectory = tempDir
            )
            val installed = AppInstalled(
                name = "NewPipe",
                packageName = "org.schabi.newpipe",
                version = "0.26.0",
                versionCode = 990L,
                signatureSha256 = validSha256
            )

            val result = multiRepo.updates(listOf(installed)).first()

            assertEquals(2, result.updates.size)
            assertEquals(setOf("F-Droid", "NewPipe Repo"), result.updates.map { it.source.name }.toSet())
            assertTrue("Flat multi-repo candidates must have empty alternativeUpdates", result.updates.all { it.alternativeUpdates.isEmpty() })
            assertEquals(995L, result.updates.first { it.source == com.apkup.data.ui.FDroidSource }.versionCode)
            assertEquals(998L, result.updates.first { it.source.name == "NewPipe Repo" }.versionCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

