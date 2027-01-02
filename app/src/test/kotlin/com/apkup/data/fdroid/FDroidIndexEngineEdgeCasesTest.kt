package com.apkup.data.fdroid

import com.google.gson.Gson
import com.google.gson.JsonNull
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Locale
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class FDroidIndexEngineEdgeCasesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()

    private data class TestKeyPair(
        val alias: String,
        val keystoreFile: File,
        val fingerprintUpper: String
    )

    companion object {
        private lateinit var signerA: TestKeyPair
        private lateinit var signerB: TestKeyPair
        private lateinit var keyWorkDir: File

        @JvmStatic
        @BeforeClass
        fun setUpKeystores() {
            keyWorkDir = File(
                System.getProperty("java.io.tmpdir"),
                "apkup_fdroid_edge_keys_${ProcessHandle.current().pid()}"
            ).apply {
                mkdirs()
                deleteOnExit()
            }
            signerA = createSigningCert("fdroid_edge_a", keyWorkDir)
            signerB = createSigningCert("fdroid_edge_b", keyWorkDir)
        }

        private fun resolveJdkTool(name: String): File {
            val javaHomeBin = File(System.getProperty("java.home"), "bin")
            val isWindows = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")
            val candidate = File(javaHomeBin, if (isWindows) "$name.exe" else name)
            return if (candidate.exists()) candidate else File(javaHomeBin, name)
        }

        private fun createSigningCert(alias: String, dir: File): TestKeyPair {
            val ksFile = File(dir, "$alias.p12").apply {
                if (exists()) delete()
                deleteOnExit()
            }
            val proc = ProcessBuilder(
                resolveJdkTool("keytool").absolutePath,
                "-genkeypair",
                "-alias", alias,
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-validity", "365",
                "-dname", "CN=$alias",
                "-storetype", "PKCS12",
                "-keystore", ksFile.absolutePath,
                "-storepass", "changeit",
                "-keypass", "changeit"
            ).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            check(proc.waitFor() == 0) { "keytool failed: $out" }

            val ks = KeyStore.getInstance("PKCS12")
            ksFile.inputStream().use { ks.load(it, "changeit".toCharArray()) }
            val fp = MessageDigest.getInstance("SHA-256")
                .digest(ks.getCertificate(alias).encoded)
                .joinToString("") { "%02X".format(it) }
            return TestKeyPair(alias, ksFile, fp)
        }
    }

    @Test
    fun `verifyAndExtractV1IndexJarToFile writes atomically, returns signer fingerprint, and cleans up temp files`() {
        val outDir = tempFolder.newFolder("v1_atomic")
        val targetFile = File(outDir, "index-v1.json")
        val expectedJson = """{"repo":{"timestamp":1700000000},"apps":[],"packages":{}}"""
        val signedJar = buildSignedJar(signerA, mapOf("index-v1.json" to expectedJson))

        val fp = FDroidIndexEngine.verifyAndExtractV1IndexJarToFile(
            jarStream = signedJar.inputStream(),
            expectedCertSha256 = signerA.fingerprintUpper.lowercase(Locale.ROOT),
            targetFile = targetFile
        )

        assertEquals(signerA.fingerprintUpper, fp)
        assertTrue(targetFile.isFile)
        assertEquals(expectedJson, targetFile.readText(Charsets.UTF_8))
        val remainingFiles = outDir.listFiles().orEmpty().map { it.name }
        assertEquals("Only targetFile must remain (no .tmp or .jar.tmp)", listOf("index-v1.json"), remainingFiles)
    }

    @Test
    fun `verifyAndExtractV1IndexJarToFile preserves existing targetFile on cert mismatch or unsigned JAR and supports TOFU`() {
        val outDir = tempFolder.newFolder("v1_preserve")
        val targetFile = File(outDir, "index-v1.json").apply {
            writeText("""{"preserved":true}""", Charsets.UTF_8)
        }
        val newJson = """{"repo":{"timestamp":999},"apps":[]}"""
        val signedByA = buildSignedJar(signerA, mapOf("index-v1.json" to newJson))

        // 1. Certificate mismatch against signerB leaves existing targetFile intact and leaves no temp files
        assertThrows(SecurityException::class.java) {
            FDroidIndexEngine.verifyAndExtractV1IndexJarToFile(
                jarStream = signedByA.inputStream(),
                expectedCertSha256 = signerB.fingerprintUpper,
                targetFile = targetFile
            )
        }
        assertEquals("""{"preserved":true}""", targetFile.readText(Charsets.UTF_8))
        assertEquals(listOf("index-v1.json"), outDir.listFiles().orEmpty().map { it.name })

        // 2. Unsigned JAR is rejected and preserves targetFile
        val unsignedJar = buildUnsignedJar(mapOf("index-v1.json" to newJson))
        assertThrows(SecurityException::class.java) {
            FDroidIndexEngine.verifyAndExtractV1IndexJarToFile(
                jarStream = unsignedJar.inputStream(),
                expectedCertSha256 = signerA.fingerprintUpper,
                targetFile = targetFile
            )
        }
        assertEquals("""{"preserved":true}""", targetFile.readText(Charsets.UTF_8))
        assertEquals(listOf("index-v1.json"), outDir.listFiles().orEmpty().map { it.name })

        // 3. Unpinned TOFU with allowUnpinnedCert = true succeeds and captures signerA fingerprint
        val capturedFp = FDroidIndexEngine.verifyAndExtractV1IndexJarToFile(
            jarStream = signedByA.inputStream(),
            expectedCertSha256 = "",
            targetFile = targetFile,
            allowUnpinnedCert = true
        )
        assertEquals(signerA.fingerprintUpper, capturedFp)
        assertEquals(newJson, targetFile.readText(Charsets.UTF_8))
    }

    @Test
    fun `JAR security guards enforce MAX_JAR_ENTRIES, target presence, invalid expected fingerprint, and non-null entry json`() {
        val outDir = tempFolder.newFolder("jar_guards")

        // 1. Invalid expected fingerprint when allowUnpinnedCert = false
        val validV1Jar = buildSignedJar(signerA, mapOf("index-v1.json" to "{}"))
        assertThrows(SecurityException::class.java) {
            FDroidIndexEngine.verifyAndExtractV1IndexJarToFile(
                jarStream = validV1Jar.inputStream(),
                expectedCertSha256 = "not-a-hex-sha256",
                targetFile = File(outDir, "bad_fp.json"),
                allowUnpinnedCert = false
            )
        }

        // 2. Exceeding MAX_JAR_ENTRIES (64): 63 files + META-INF/MANIFEST.MF + .SF + .RSA = 66 non-dir entries
        val tooManyEntries = linkedMapOf("entry.json" to """{"timestamp":1}""")
        for (i in 1..63) {
            tooManyEntries["extra_$i.txt"] = "x"
        }
        val oversizedEntryCountJar = buildSignedJar(signerA, tooManyEntries)
        val maxEntriesEx = assertThrows(SecurityException::class.java) {
            FDroidIndexEngine.verifyAndExtractEntryJson(
                jarStream = oversizedEntryCountJar.inputStream(),
                expectedCertSha256 = signerA.fingerprintUpper,
                gson = gson,
                tempDir = outDir
            )
        }
        assertTrue(maxEntriesEx.message.orEmpty().contains("Too many entries"))

        // 3. Missing targetEntryName ("index-v1.json" absent)
        val wrongEntryJar = buildSignedJar(signerA, mapOf("other.json" to "{}"))
        assertThrows(IOException::class.java) {
            FDroidIndexEngine.verifyAndExtractV1IndexJarToFile(
                jarStream = wrongEntryJar.inputStream(),
                expectedCertSha256 = signerA.fingerprintUpper,
                targetFile = File(outDir, "missing_entry.json")
            )
        }

        // 4. Empty / JSON-null entry.json inside verified entry.jar -> IOException
        val emptyEntryJsonJar = buildSignedJar(signerA, mapOf("entry.json" to "   "))
        assertThrows(IOException::class.java) {
            FDroidIndexEngine.verifyAndExtractEntryJson(
                jarStream = emptyEntryJsonJar.inputStream(),
                expectedCertSha256 = signerA.fingerprintUpper,
                gson = gson,
                tempDir = outDir
            )
        }
    }

    @Test
    fun `streamApplyV2DiffPatch rejects non-object diff roots, handles top-level deletions and additions, and preserves all copyJsonValue token types`() {
        val dir = tempFolder.newFolder("v2_diff_edges")
        val baseJson = """
            {
              "repo": {
                "name": {"en-US": "Edge Repo"},
                "address": "https://repo.example.org/fdroid/repo",
                "timestamp": 1000
              },
              "customUntouched": {
                "str": "hello",
                "num": 42.5,
                "boolTrue": true,
                "boolFalse": false,
                "nil": null,
                "arr": [1, "two", false, null, {"nested": "ok"}]
              },
              "packages": {
                "org.installed.app": {
                  "metadata": {"name": {"en-US": "Installed App"}},
                  "versions": {
                    "v1": {
                      "file": {"name": "/app_1.apk", "sha256": "${"a".repeat(64)}", "size": 500},
                      "manifest": {"versionName": "1.0.0", "versionCode": 1}
                    }
                  }
                },
                "org.uninstalled.neighbor": {
                  "metadata": {"name": {"en-US": "Neighbor"}},
                  "extraFlags": [true, 99, null],
                  "versions": {}
                }
              }
            }
            
        """.trimIndent() + "\n"
        val baseFile = File(dir, "base.json").apply { writeText(baseJson, Charsets.UTF_8) }

        // 1. Non-object diff roots (array, scalar, null) must throw IOException
        for ((idx, invalidDiff) in listOf("[1,2,3]", "\"scalar\"", "42", "null").withIndex()) {
            val badDiffFile = File(dir, "bad_diff_$idx.json").apply { writeText(invalidDiff, Charsets.UTF_8) }
            val badOut = File(dir, "bad_out_$idx.json")
            assertThrows(IOException::class.java) {
                FDroidIndexEngine.streamApplyV2DiffPatch(
                    baseIndexFile = baseFile,
                    diffFile = badDiffFile,
                    outputFile = badOut,
                    gson = gson
                )
            }
        }

        // 2. Patch updates installed package, preserves untouched customUntouched & uninstalled neighbor via copyJsonValue,
        // and adds a brand-new top-level key with nested nulls stripped
        val patchJson = """
            {
              "repo": {"timestamp": 2000},
              "packages": {
                "org.installed.app": {
                  "versions": {
                    "v2": {
                      "file": {"name": "/app_2.apk", "sha256": "${"b".repeat(64)}", "size": 800},
                      "manifest": {"versionName": "2.0.0", "versionCode": 2}
                    }
                  }
                }
              },
              "addedTopLevel": {
                "keep": "yes",
                "dropMe": null
              }
            }
        """.trimIndent()
        val diffFile = File(dir, "valid_diff.json").apply { writeText(patchJson, Charsets.UTF_8) }
        val outFile = File(dir, "patched.json")

        val result = FDroidIndexEngine.streamApplyV2DiffPatch(
            baseIndexFile = baseFile,
            diffFile = diffFile,
            outputFile = outFile,
            gson = gson,
            installedPackages = setOf("org.installed.app")
        )

        assertEquals(sha256Hex(baseFile.readBytes()), result.baseSha256)
        assertEquals(sha256Hex(outFile.readBytes()), result.outputSha256)
        assertEquals(2000L, result.index.repo?.timestamp)
        assertTrue(result.index.packages.orEmpty().containsKey("org.installed.app"))
        assertFalse("Uninstalled neighbor should not be materialized in filtered response", result.index.packages.orEmpty().containsKey("org.uninstalled.neighbor"))

        val parsedOut = JsonParser.parseString(outFile.readText(Charsets.UTF_8)).asJsonObject
        val untouched = parsedOut.getAsJsonObject("customUntouched")
        assertEquals("hello", untouched.get("str").asString)
        assertEquals(42.5, untouched.get("num").asDouble, 0.0001)
        assertTrue(untouched.get("boolTrue").asBoolean)
        assertFalse(untouched.get("boolFalse").asBoolean)
        assertTrue(untouched.get("nil").isJsonNull)
        assertEquals(5, untouched.getAsJsonArray("arr").size())
        assertTrue("Uninstalled neighbor must remain intact in output file", parsedOut.getAsJsonObject("packages").has("org.uninstalled.neighbor"))
        val addedTop = parsedOut.getAsJsonObject("addedTopLevel")
        assertEquals("yes", addedTop.get("keep").asString)
        assertFalse("Null fields in newly added top-level object must be stripped", addedTop.has("dropMe"))

        // 3. Top-level deletions ("repo": null, "packages": null)
        val deleteTopDiff = File(dir, "delete_top.json").apply {
            writeText("""{"repo": null, "packages": null}""", Charsets.UTF_8)
        }
        val deletedOut = File(dir, "deleted_top_out.json")
        val deletedRes = FDroidIndexEngine.streamApplyV2DiffPatch(
            baseIndexFile = baseFile,
            diffFile = deleteTopDiff,
            outputFile = deletedOut,
            gson = gson
        )
        assertTrue(deletedRes.index.packages.orEmpty().isEmpty())
        val parsedDeleted = JsonParser.parseString(deletedOut.readText(Charsets.UTF_8)).asJsonObject
        assertFalse(parsedDeleted.has("repo"))
        assertFalse(parsedDeleted.has("packages"))
        assertTrue(parsedDeleted.has("customUntouched"))
    }

    @Test
    fun `applyJsonMergePatch enforces RFC 7396 primitive-object swaps, full array replacement, and nested null removal`() {
        // 1. Top-level null patch returns null
        assertNull(FDroidIndexEngine.applyJsonMergePatch(JsonParser.parseString("""{"a":1}"""), JsonNull.INSTANCE))

        // 2. Primitive target replaced by object patch
        val primToObj = FDroidIndexEngine.applyJsonMergePatch(
            JsonPrimitive("old"),
            JsonParser.parseString("""{"k":"v","gone":null}""")
        )
        assertNotNull(primToObj)
        assertEquals("""{"k":"v"}""", primToObj.toString())

        // 3. Object target replaced by primitive patch
        val objToPrim = FDroidIndexEngine.applyJsonMergePatch(
            JsonParser.parseString("""{"k":"v"}"""),
            JsonPrimitive(99)
        )
        assertEquals(JsonPrimitive(99), objToPrim)

        // 4. Array replacement + nested null key deletion (RFC 7396 canonical cases)
        val base = JsonParser.parseString(
            """{"title":"Goodbye!","author":{"givenName":"John","familyName":"Doe"},"tags":["example","sample"],"content":"This will be unchanged"}"""
        )
        val patch = JsonParser.parseString(
            """{"title":"Hello!","phoneNumber":"+01-123-456-7890","author":{"familyName":null},"tags":["example"]}"""
        )
        val merged = FDroidIndexEngine.applyJsonMergePatch(base, patch)!!.asJsonObject
        assertEquals("Hello!", merged.get("title").asString)
        assertEquals("This will be unchanged", merged.get("content").asString)
        assertEquals("+01-123-456-7890", merged.get("phoneNumber").asString)
        assertEquals("John", merged.getAsJsonObject("author").get("givenName").asString)
        assertFalse(merged.getAsJsonObject("author").has("familyName"))
        assertEquals(1, merged.getAsJsonArray("tags").size())
        assertEquals("example", merged.getAsJsonArray("tags")[0].asString)
    }

    private fun buildUnsignedJar(entries: Map<String, String>): ByteArray {
        val file = tempFolder.newFile("unsigned_${System.nanoTime()}.jar")
        JarOutputStream(file.outputStream()).use { jos ->
            for ((name, content) in entries) {
                jos.putNextEntry(JarEntry(name))
                jos.write(content.toByteArray(Charsets.UTF_8))
                jos.closeEntry()
            }
        }
        return file.readBytes()
    }

    private fun buildSignedJar(kp: TestKeyPair, entries: Map<String, String>): ByteArray {
        val jarFile = tempFolder.newFile("${kp.alias}_${System.nanoTime()}.jar")
        JarOutputStream(jarFile.outputStream()).use { jos ->
            for ((name, content) in entries) {
                jos.putNextEntry(JarEntry(name))
                jos.write(content.toByteArray(Charsets.UTF_8))
                jos.closeEntry()
            }
        }
        val proc = ProcessBuilder(
            resolveJdkTool("jarsigner").absolutePath,
            "-keystore", kp.keystoreFile.absolutePath,
            "-storepass", "changeit",
            "-keypass", "changeit",
            jarFile.absolutePath,
            kp.alias
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "jarsigner failed: $out" }
        return jarFile.readBytes()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(Locale.ROOT, it) }

    @Test
    fun `streamApplyV2DiffPatch isolates single malformed metadata or version field without dropping app`() {
        val dir = tempFolder.newFolder("v2_diff_field_isolation")
        val baseFile = File(dir, "base.json").apply {
            writeText(
                """
                {
                  "repo": {"timestamp": 1000, "name": {"en-US": "Base Repo"}},
                  "packages": {
                    "org.example.partial": {
                      "metadata": {
                        "added": "bad-long",
                        "name": {"en-US": "Partial App"},
                        "summary": {"en-US": "Kept summary"},
                        "categories": {"bad": true},
                        "sourceCode": "https://example.org/partial"
                      },
                      "versions": {
                        "badVer": {
                          "file": {"name": "/bad.apk", "sha256": "${"a".repeat(64)}"},
                          "manifest": {"versionName": "1.0", "versionCode": "oops"}
                        },
                        "v1": {
                          "file": {"name": "/partial_1.apk", "sha256": "${"b".repeat(64)}", "size": 512},
                          "manifest": {"versionName": "1.0.0", "versionCode": 1}
                        }
                      }
                    }
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
        }
        val diffFile = File(dir, "diff.json").apply {
            writeText(
                """
                {
                  "repo": {"timestamp": 2000},
                  "packages": {
                    "org.example.partial": {
                      "versions": {
                        "v2": {
                          "file": {"name": "/partial_2.apk", "sha256": "${"c".repeat(64)}", "size": 1024},
                          "manifest": {"versionName": "2.0.0", "versionCode": 2}
                        }
                      }
                    }
                  }
                }
                """.trimIndent(),
                Charsets.UTF_8
            )
        }
        val outFile = File(dir, "out.json")

        val res = FDroidIndexEngine.streamApplyV2DiffPatch(
            baseIndexFile = baseFile,
            diffFile = diffFile,
            outputFile = outFile,
            gson = gson,
            installedPackages = setOf("org.example.partial"),
            preferredLocale = Locale.US
        )

        val appInfo = res.index.apps.firstOrNull { it.packageName == "org.example.partial" }
        assertNotNull(appInfo)
        assertEquals("Partial App", appInfo!!.name)
        assertEquals("Kept summary", appInfo.summary)
        assertEquals("https://example.org/partial", appInfo.source)

        val versionCodes = res.index.packages["org.example.partial"].orEmpty().map { it.versionCode }.sorted()
        assertEquals(listOf(1L, 2L), versionCodes)
    }
}
