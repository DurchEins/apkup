package com.apkup

import com.apkup.data.fdroid.FDroidIndexEngine
import com.apkup.data.izzy.IzzyAppInfo
import com.apkup.data.izzy.IzzyPackageInfo
import com.apkup.data.izzy.sanitized
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.util.ApkIntegrityVerifier
import com.apkup.util.buildUpdateHistoryEntry
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Locale

class FDroidChangelogParsingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gson = Gson()
    private val apkHash = "a".repeat(64)
    private val signerHash = "b".repeat(64)

    @Test
    fun `streamParseV2IndexFile extracts localized whatsNew with locale priority and handles malformed values`() {
        val dir = tempFolder.newFolder("v2_whatsnew")
        val v2File = File(dir, "index-v2.json")
        v2File.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "version": 20002, "name": {"en-US": "Test V2"}},
              "packages": {
                "com.example.app": {
                  "metadata": {
                    "name": {"en-US": "Example App"},
                    "summary": {"en-US": "Static app summary"}
                  },
                  "versions": {
                    "v2": {
                      "added": 1700000002000,
                      "file": {"name": "/app_2.apk", "sha256": "$apkHash", "size": 2048},
                      "manifest": {"versionName": "2.0.0", "versionCode": 20, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": {
                        "fr-FR": "Notes en francais",
                        "de-AT": "Oesterreichische Hinweise",
                        "de-DE": "  Deutsche Versionshinweise  ",
                        "en-US": "English US notes",
                        "en": "English notes"
                      }
                    },
                    "v1": {
                      "added": 1700000001000,
                      "file": {"name": "/app_1.apk", "sha256": "${"c".repeat(64)}", "size": 1024},
                      "manifest": {"versionName": "1.0.0", "versionCode": 10, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": "Plain string changelog"
                    },
                    "v_malformed_array": {
                      "added": 1700000000500,
                      "file": {"name": "/app_0.apk", "sha256": "${"d".repeat(64)}", "size": 512},
                      "manifest": {"versionName": "0.9.0", "versionCode": 9, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": ["unexpected", "array"]
                    },
                    "v_malformed_nested": {
                      "added": 1700000000400,
                      "file": {"name": "/app_08.apk", "sha256": "${"e".repeat(64)}", "size": 512},
                      "manifest": {"versionName": "0.8.0", "versionCode": 8, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": {"en-US": {"nested": "bad"}, "de-DE": null}
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        // Exact locale match (de-DE)
        val parsedDe = FDroidIndexEngine.streamParseV2IndexFile(
            file = v2File,
            installedPackages = setOf("com.example.app"),
            gson = gson,
            preferredLocale = Locale.GERMANY
        )
        val pkgsDe = parsedDe.packages["com.example.app"].orEmpty().associateBy { it.versionCode }
        assertEquals("Deutsche Versionshinweise", pkgsDe[20L]?.whatsNew)
        assertEquals("Plain string changelog", pkgsDe[10L]?.whatsNew)
        assertNull(pkgsDe[9L]?.whatsNew)
        assertNull(pkgsDe[8L]?.whatsNew)

        // Language prefix match (de-CH -> de-AT)
        val parsedDeCh = FDroidIndexEngine.streamParseV2IndexFile(
            file = v2File,
            installedPackages = setOf("com.example.app"),
            gson = gson,
            preferredLocale = Locale.forLanguageTag("de-CH")
        )
        assertEquals(
            "Oesterreichische Hinweise",
            parsedDeCh.packages["com.example.app"]?.first { it.versionCode == 20L }?.whatsNew
        )

        // Fallback to en-US for unmatched locale
        val parsedJa = FDroidIndexEngine.streamParseV2IndexFile(
            file = v2File,
            installedPackages = setOf("com.example.app"),
            gson = gson,
            preferredLocale = Locale.JAPAN
        )
        assertEquals(
            "English US notes",
            parsedJa.packages["com.example.app"]?.first { it.versionCode == 20L }?.whatsNew
        )
    }

    @Test
    fun `streamApplyV2DiffPatch propagates added and updated localized whatsNew`() {
        val dir = tempFolder.newFolder("v2_diff_whatsnew")
        val baseFile = File(dir, "index-v2.json")
        val diffFile = File(dir, "diff.json")
        val outFile = File(dir, "index-v2-patched.json")

        baseFile.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "version": 20002, "name": {"en-US": "Diff Repo"}},
              "packages": {
                "com.example.diffapp": {
                  "metadata": {"name": {"en-US": "Diff App"}, "summary": {"en-US": "Static summary"}},
                  "versions": {
                    "v1": {
                      "added": 1700000000000,
                      "file": {"name": "/diff_1.apk", "sha256": "$apkHash", "size": 1000},
                      "manifest": {"versionName": "1.0", "versionCode": 10, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": {"en-US": "Initial release"}
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        diffFile.writeText(
            """
            {
              "repo": {"timestamp": 1700000005000},
              "packages": {
                "com.example.diffapp": {
                  "versions": {
                    "v1": {
                      "whatsNew": {"de-DE": "Erste Version"}
                    },
                    "v2": {
                      "added": 1700000005000,
                      "file": {"name": "/diff_2.apk", "sha256": "${"c".repeat(64)}", "size": 2000},
                      "manifest": {"versionName": "2.0", "versionCode": 20, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": {
                        "en-US": "Bug fixes and dark mode",
                        "de-DE": "Fehlerbehebungen und Dunkelmodus"
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        val result = FDroidIndexEngine.streamApplyV2DiffPatch(
            baseIndexFile = baseFile,
            diffFile = diffFile,
            outputFile = outFile,
            gson = gson,
            installedPackages = setOf("com.example.diffapp"),
            preferredLocale = Locale.GERMANY
        )

        val versions = result.index.packages["com.example.diffapp"].orEmpty().associateBy { it.versionCode }
        assertEquals("Erste Version", versions[10L]?.whatsNew)
        assertEquals("Fehlerbehebungen und Dunkelmodus", versions[20L]?.whatsNew)
    }

    @Test
    fun `streamParseV1IndexFile streams localized whatsNew before or after packageName with locale priority and malformed resilience`() {
        val dir = tempFolder.newFolder("v1_whatsnew")
        val v1File = File(dir, "index-v1.json")
        v1File.writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "version": 21, "name": "V1 Repo"},
              "apps": [
                {
                  "packageName": "com.example.unmatched",
                  "name": "Unmatched App",
                  "localized": {
                    "en-US": {"description": "${"X".repeat(4096)}", "phoneScreenshots": ["1.png"], "whatsNew": "Should not appear"}
                  }
                },
                {
                  "localized": {
                    "est": {"whatsNew": "Estonian should not match Spanish"},
                    "fr-FR": {"description": "${"F".repeat(2048)}", "whatsNew": "Notes FR"},
                    "es-MX": {"description": "${"S".repeat(2048)}", "phoneScreenshots": ["a.png", "b.png"], "whatsNew": "  Notas en espanol  "},
                    "en": {"whatsNew": "English generic"},
                    "en-US": {"whatsNew": "English US"}
                  },
                  "name": "Late Pkg V1 App",
                  "summary": "Static V1 summary",
                  "packageName": "com.example.v1late"
                },
                {
                  "packageName": "com.example.v1fallback",
                  "name": "Fallback App",
                  "localized": {
                    "it-IT": {"whatsNew": "Primo disponibile"},
                    "en": {"whatsNew": "Generic English fallback"}
                  }
                },
                {
                  "packageName": "com.example.v1firstonly",
                  "name": "First Only App",
                  "localized": {
                    "it-IT": {"description": "No changelog here"},
                    "pt-BR": {"whatsNew": "Primeiro changelog nao vazio"},
                    "ja-JP": {"whatsNew": "Second non-empty"}
                  }
                },
                {
                  "packageName": "com.example.v1malformed",
                  "name": "Malformed Localized",
                  "localized": {
                    "de-DE": null,
                    "de-AT": ["not", "an", "object"],
                    "en-US": {"whatsNew": {"nested": "bad"}, "description": "ignored"},
                    "en": {"whatsNew": ["also", "bad"]},
                    "fr-FR": {"whatsNew": "   "},
                    "nl-NL": {"whatsNew": "Valid Dutch fallback"}
                  }
                },
                {
                  "packageName": "com.example.v1null_localized",
                  "name": "Null Localized",
                  "localized": null
                },
                {
                  "packageName": "com.example.v1array_localized",
                  "name": "Array Localized",
                  "localized": ["unexpected"]
                }
              ],
              "packages": {
                "com.example.v1late": [
                  {"versionName": "2.0", "versionCode": 20, "size": 1024, "apkName": "v1late_20.apk", "hash": "$apkHash", "hashType": "sha256", "signer": "$signerHash"}
                ]
              }
            }
            """.trimIndent()
        )

        val installed = setOf(
            "com.example.v1late",
            "com.example.v1fallback",
            "com.example.v1firstonly",
            "com.example.v1malformed",
            "com.example.v1null_localized",
            "com.example.v1array_localized"
        )

        // Spanish locale must match es-MX and never est
        val parsedEs = FDroidIndexEngine.streamParseV1IndexFile(
            file = v1File,
            installedPackages = installed,
            gson = gson,
            preferredLocale = Locale.forLanguageTag("es")
        )
        val appsEs = parsedEs.apps.associateBy { it.packageName }
        assertNull(appsEs["com.example.unmatched"])
        assertEquals("Notas en espanol", appsEs["com.example.v1late"]?.whatsNew)
        assertEquals("Generic English fallback", appsEs["com.example.v1fallback"]?.whatsNew)
        assertEquals("Primeiro changelog nao vazio", appsEs["com.example.v1firstonly"]?.whatsNew)
        assertEquals("Valid Dutch fallback", appsEs["com.example.v1malformed"]?.whatsNew)
        assertNull(appsEs["com.example.v1null_localized"]?.whatsNew)
        assertNull(appsEs["com.example.v1array_localized"]?.whatsNew)

        // German locale falls back to en-US when de-* is absent on v1late, and SHA-256 matches file hash
        val parsedDeWithSha = FDroidIndexEngine.streamParseV1IndexFileWithSha256(
            file = v1File,
            installedPackages = setOf("com.example.v1late"),
            gson = gson,
            preferredLocale = Locale.GERMANY
        )
        assertEquals(ApkIntegrityVerifier.computeFileSha256(v1File), parsedDeWithSha.sha256)
        assertEquals("English US", parsedDeWithSha.index.apps.single().whatsNew)

        // Exact locale match fr-FR
        val parsedFr = FDroidIndexEngine.streamParseV1IndexFile(
            file = v1File,
            installedPackages = setOf("com.example.v1late"),
            gson = gson,
            preferredLocale = Locale.FRANCE
        )
        assertEquals("Notes FR", parsedFr.apps.single().whatsNew)
    }

    @Test
    fun `IzzyModels sanitized trims and normalizes blank whatsNew to null`() {
        val app = IzzyAppInfo(packageName = "com.example.a", whatsNew = "   \n\t  ").sanitized()
        assertNull(app.whatsNew)

        val appWithNotes = IzzyAppInfo(packageName = "com.example.b", whatsNew = "  Fixed crash  ").sanitized()
        assertEquals("Fixed crash", appWithNotes.whatsNew)

        val pkgBlank = IzzyPackageInfo(versionName = "1.0", whatsNew = "   ").sanitized()
        assertNull(pkgBlank.whatsNew)

        val pkgWithNotes = IzzyPackageInfo(versionName = "1.0", whatsNew = "  Added feature  ").sanitized()
        assertEquals("Added feature", pkgWithNotes.whatsNew)
    }

    @Test
    fun `IzzyOnDroidRepository cleans V2 and V1 whatsNew and leaves empty instead of falling back to summary`() = runBlocking {
        val offlineClient = OkHttpClient.Builder()
            .addInterceptor { throw IOException("offline test") }
            .build()

        // 1. V2 repository with HTML/Markdown changelog and a second app without changelog (only summary)
        val v2CacheDir = tempFolder.newFolder("repo_v2_cache")
        File(v2CacheDir, "index-v2.json").writeText(
            """
            {
              "repo": {"timestamp": 1700000000000, "version": 20002, "name": {"en-US": "V2 Test Repo"}},
              "packages": {
                "com.example.withnotes": {
                  "metadata": {
                    "name": {"en-US": "App With Notes"},
                    "summary": {"en-US": "Static summary that must never appear"}
                  },
                  "versions": {
                    "v2": {
                      "added": 1700000002000,
                      "file": {"name": "/withnotes_2.apk", "sha256": "$apkHash", "size": 4096},
                      "manifest": {"versionName": "2.0.0", "versionCode": 20, "signer": {"sha256": ["$signerHash"]}},
                      "whatsNew": {
                        "en-US": "<!-- hidden --><p><b>Release 2.0</b></p><ul><li>Fixed crash &amp; lag</li><li>Added **dark mode**</li></ul>"
                      }
                    }
                  }
                },
                "com.example.nonotes": {
                  "metadata": {
                    "name": {"en-US": "App Without Notes"},
                    "summary": {"en-US": "Static summary that must not leak into whatsNew"}
                  },
                  "versions": {
                    "v2": {
                      "added": 1700000002000,
                      "file": {"name": "/nonotes_2.apk", "sha256": "$apkHash", "size": 4096},
                      "manifest": {"versionName": "2.0.0", "versionCode": 20, "signer": {"sha256": ["$signerHash"]}}
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            val v2Repo = IzzyOnDroidRepository(
                context = null,
                okHttpClient = offlineClient,
                gson = gson,
                cacheDirectory = v2CacheDir,
                repoBaseUrl = "https://repo.example.org/fdroid/repo"
            )
            val v2Result = v2Repo.updates(
                listOf(
                    AppInstalled(
                        name = "App With Notes",
                        packageName = "com.example.withnotes",
                        version = "1.0.0",
                        versionCode = 10L,
                        signatureSha256 = signerHash
                    ),
                    AppInstalled(
                        name = "App Without Notes",
                        packageName = "com.example.nonotes",
                        version = "1.0.0",
                        versionCode = 10L,
                        signatureSha256 = signerHash
                    )
                )
            ).first()

            val v2Updates = v2Result.updates.associateBy { it.packageName }
            assertEquals(
                "Release 2.0\n• Fixed crash & lag\n• Added dark mode",
                v2Updates["com.example.withnotes"]?.whatsNew
            )
            val noNotesUpdate = v2Updates.getValue("com.example.nonotes")
            assertEquals("", noNotesUpdate.whatsNew)
            val historyEntry = buildUpdateHistoryEntry(
                update = noNotesUpdate,
                installMode = UpdateInstallMode.MANUAL,
                installedAtMillis = 1700000009000L
            )
            assertEquals("", historyEntry.whatsNew)

            // 2. V1-only repository with localized HTML changelog and a second app without changelog
            val v1CacheDir = tempFolder.newFolder("repo_v1_cache")
            File(v1CacheDir, "index-v1.json").writeText(
                """
                {
                  "repo": {"timestamp": 1700000000000, "version": 21, "name": "V1 Test Repo"},
                  "apps": [
                    {
                      "localized": {
                        "en-US": {"description": "Huge description", "whatsNew": "<ul><li>V1 fix &lt;alpha&gt;</li></ul>"}
                      },
                      "name": "V1 App With Notes",
                      "summary": "Static V1 summary",
                      "packageName": "com.example.v1withnotes"
                    },
                    {
                      "packageName": "com.example.v1nonotes",
                      "name": "V1 App Without Notes",
                      "summary": "Static V1 summary should stay out of changelog"
                    }
                  ],
                  "packages": {
                    "com.example.v1withnotes": [
                      {"versionName": "3.0.0", "versionCode": 30, "size": 4096, "apkName": "v1withnotes_3.apk", "hash": "$apkHash", "hashType": "sha256", "signer": "$signerHash"}
                    ],
                    "com.example.v1nonotes": [
                      {"versionName": "3.0.0", "versionCode": 30, "size": 4096, "apkName": "v1nonotes_3.apk", "hash": "$apkHash", "hashType": "sha256", "signer": "$signerHash"}
                    ]
                  }
                }
                """.trimIndent()
            )

            val v1Repo = IzzyOnDroidRepository(
                context = null,
                okHttpClient = offlineClient,
                gson = gson,
                cacheDirectory = v1CacheDir,
                repoBaseUrl = "https://v1.example.org/fdroid/repo"
            )
            val v1Result = v1Repo.updates(
                listOf(
                    AppInstalled(
                        name = "V1 App With Notes",
                        packageName = "com.example.v1withnotes",
                        version = "2.0.0",
                        versionCode = 20L,
                        signatureSha256 = signerHash
                    ),
                    AppInstalled(
                        name = "V1 App Without Notes",
                        packageName = "com.example.v1nonotes",
                        version = "2.0.0",
                        versionCode = 20L,
                        signatureSha256 = signerHash
                    )
                )
            ).first()

            val v1Updates = v1Result.updates.associateBy { it.packageName }
            assertEquals("• V1 fix <alpha>", v1Updates["com.example.v1withnotes"]?.whatsNew)
            assertEquals("", v1Updates["com.example.v1nonotes"]?.whatsNew)
        } finally {
            Locale.setDefault(prevLocale)
        }
    }
}
