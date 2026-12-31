package com.apkup

import android.content.ContextWrapper
import com.apkup.util.ApkExportResult
import com.apkup.util.DownloadStorageManager
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

class DownloadStorageManagerExportTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildExportFileNameHandlesSingleApkAndSplitApksAndSanitizesChars() {
        assertEquals(
            "Signal-Private-Messenger-v7.25.1.apk",
            DownloadStorageManager.buildExportFileName("Signal: Private Messenger", "org.thoughtcrime.securesms", "v7.25.1", isSplitBundle = false)
        )
        assertEquals(
            "MyApp-Beta-v2.0.apks",
            DownloadStorageManager.buildExportFileName("MyApp/Beta", "com.example.app", "2.0", isSplitBundle = true)
        )
        assertEquals(
            "com.example.only.apk",
            DownloadStorageManager.buildExportFileName("", "com.example.only", "", isSplitBundle = false)
        )
    }

    @Test
    fun writeApkOrBundleCopiesSingleFileDirectly() {
        val payload = "PK_SINGLE_APK_BYTES".toByteArray()
        val file = tempFolder.newFile("base.apk").apply { writeBytes(payload) }
        val out = ByteArrayOutputStream()

        DownloadStorageManager.writeApkOrBundleToStream(listOf(file), out)

        assertArrayEquals(payload, out.toByteArray())
    }

    @Test
    fun writeApkOrBundleCreatesValidApksZipWithBaseApkFirst() {
        val base = tempFolder.newFile("base.apk").apply { writeBytes("BASE".toByteArray()) }
        val splitArm = tempFolder.newFile("split_config.arm64_v8a.apk").apply { writeBytes("ARM".toByteArray()) }
        val splitLang = tempFolder.newFile("split_config.de.apk").apply { writeBytes("DE".toByteArray()) }
        val out = ByteArrayOutputStream()

        DownloadStorageManager.writeApkOrBundleToStream(listOf(splitLang, base, splitArm), out)

        val entries = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(out.toByteArray())).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = zip.readBytes().decodeToString()
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }

        assertEquals(listOf("base.apk", "split_config.arm64_v8a.apk", "split_config.de.apk"), entries.keys.toList())
        assertEquals("BASE", entries["base.apk"])
        assertEquals("ARM", entries["split_config.arm64_v8a.apk"])
        assertEquals("DE", entries["split_config.de.apk"])
    }

    @Test
    fun exportApkFilesSetsUsedSafFallbackWhenCustomSafFailsAndFallsBackToDownloads() {
        val defaultResult = ApkExportResult(success = true, fileName = "a.apk", displayLocation = "Download/ApkUp/a.apk")
        assertFalse(defaultResult.usedSafFallback)

        val fallbackRoot = tempFolder.newFolder("downloads_fallback")
        val sourceApk = tempFolder.newFile("base.apk").apply { writeBytes("PK_BYTES".toByteArray()) }
        val fakeContext = object : ContextWrapper(null) {}

        DownloadStorageManager.legacyDownloadsDirOverrideForTest = fallbackRoot
        try {
            val safFallbackResult = DownloadStorageManager.exportApkFiles(
                context = fakeContext,
                files = listOf(sourceApk),
                appName = "Sample App",
                packageName = "com.example.sample",
                version = "1.2.3",
                customFolderUri = "content://com.android.externalstorage.documents/tree/primary%3ABrokenFolder"
            )
            assertTrue(safFallbackResult.success)
            assertTrue(safFallbackResult.usedSafFallback)
            assertNotNull(safFallbackResult.safErrorReason)
            assertTrue(safFallbackResult.displayLocation.startsWith("Download/ApkUp/"))
            assertTrue(File(File(fallbackRoot, "ApkUp"), safFallbackResult.fileName).exists())

            val directDefaultResult = DownloadStorageManager.exportApkFiles(
                context = fakeContext,
                files = listOf(sourceApk),
                appName = "Sample App",
                packageName = "com.example.sample",
                version = "1.2.4",
                customFolderUri = ""
            )
            assertTrue(directDefaultResult.success)
            assertFalse(directDefaultResult.usedSafFallback)
            assertNull(directDefaultResult.safErrorReason)
        } finally {
            DownloadStorageManager.legacyDownloadsDirOverrideForTest = null
        }
    }

    @Test
    fun hasPersistedSafWritePermissionReturnsFalseForBlankOrUnpersistedContext() {
        val fakeContext = object : ContextWrapper(null) {}
        assertFalse(DownloadStorageManager.hasPersistedSafWritePermission(fakeContext, ""))
        assertFalse(DownloadStorageManager.hasPersistedSafWritePermission(fakeContext, "   "))
        assertFalse(
            DownloadStorageManager.hasPersistedSafWritePermission(
                fakeContext,
                "content://com.android.externalstorage.documents/tree/primary%3AApkUp"
            )
        )
    }

    @Test
    fun resolveUniqueLegacyFileNumbersCollisionsAndHandlesExtensionlessOrLeadingDotNames() {
        val dir = tempFolder.newFolder("legacy_unique")

        val first = DownloadStorageManager.resolveUniqueLegacyFile(dir, "app.apk")
        assertEquals("app.apk", first.name)
        first.writeText("1")

        val second = DownloadStorageManager.resolveUniqueLegacyFile(dir, "app.apk")
        assertEquals("app (1).apk", second.name)
        second.writeText("2")

        val third = DownloadStorageManager.resolveUniqueLegacyFile(dir, "app.apk")
        assertEquals("app (2).apk", third.name)

        // Multi-dot filename keeps only the final extension after stem numbering
        val multiDot0 = DownloadStorageManager.resolveUniqueLegacyFile(dir, "Signal-v7.25.1.apks")
        assertEquals("Signal-v7.25.1.apks", multiDot0.name)
        multiDot0.writeText("bundle")
        val multiDot1 = DownloadStorageManager.resolveUniqueLegacyFile(dir, "Signal-v7.25.1.apks")
        assertEquals("Signal-v7.25.1 (1).apks", multiDot1.name)

        // Extensionless filename appends " (1)" at the end
        File(dir, "README").writeText("r0")
        assertEquals("README (1)", DownloadStorageManager.resolveUniqueLegacyFile(dir, "README").name)

        // Leading-dot hidden file (dot == 0) treats whole name as stem rather than empty stem
        File(dir, ".nomedia").writeText("h0")
        assertEquals(".nomedia (1)", DownloadStorageManager.resolveUniqueLegacyFile(dir, ".nomedia").name)
    }

    @Test
    fun buildExportFileNameEdgeCasesFallbackToAppAndStripUppercaseV() {
        assertEquals(
            "app-v1.0.0.apk",
            DownloadStorageManager.buildExportFileName("   ", "   ", "V1.0.0", isSplitBundle = false)
        )
        assertEquals(
            "app.apks",
            DownloadStorageManager.buildExportFileName("///", "", "   ", isSplitBundle = true)
        )
        assertEquals(
            "F-Droid-Client-v1.21_alpha_1.apk",
            DownloadStorageManager.buildExportFileName("  __F-Droid   Client__ ", "org.fdroid.fdroid", " v1.21/alpha 1 ", isSplitBundle = false)
        )
    }

    @Test
    fun resolveSafFolderDisplayNameAndPermissionHelpersHandleBridgeSuccessAndFallbacks() {
        val fakeContext = object : ContextWrapper(null) {}
        val targetUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FMyApks"
        val readOnlyUri = "content://com.android.externalstorage.documents/tree/primary%3AReadOnly"
        val releasedCalls = mutableListOf<Pair<String, Int>>()

        try {
            assertEquals("Download/ApkUp/", DownloadStorageManager.resolveSafFolderDisplayName(""))
            assertEquals("Download/ApkUp/", DownloadStorageManager.resolveSafFolderDisplayName("   "))

            DownloadStorageManager.safBridgeForTest = object : DownloadStorageManager.SafExportBridge {
                override fun getTreeDocumentId(treeUriString: String): String = when (treeUriString) {
                    targetUri -> "primary:Download/MyApks"
                    "content://tree/colon_empty" -> "primary:"
                    "content://tree/throw" -> throw IllegalArgumentException("Malformed tree URI")
                    else -> treeUriString
                }
                override fun lastPathSegment(treeUriString: String): String? =
                    if (treeUriString == "content://tree/colon_empty") "FallbackSegment" else null
                override fun createDocument(treeUriString: String, parentDocId: String, mimeType: String, displayName: String): String? = null
                override fun openOutputStream(documentUriString: String) = null
                override fun deleteDocument(documentUriString: String): Boolean = false
                override fun persistedWritePermissions(): List<Pair<String, Boolean>> = listOf(
                    targetUri to true,
                    readOnlyUri to false
                )
                override fun onReleasePersistedPermission(folderUri: String, flags: Int): Boolean {
                    releasedCalls += folderUri to flags
                    return true
                }
            }

            assertEquals("Download/MyApks", DownloadStorageManager.resolveSafFolderDisplayName(targetUri))
            assertEquals("FallbackSegment", DownloadStorageManager.resolveSafFolderDisplayName("content://tree/colon_empty"))
            assertEquals("content://tree/throw", DownloadStorageManager.resolveSafFolderDisplayName("content://tree/throw"))

            assertTrue(DownloadStorageManager.hasPersistedSafWritePermission(fakeContext, targetUri))
            assertFalse(DownloadStorageManager.hasPersistedSafWritePermission(fakeContext, readOnlyUri))
            assertFalse(DownloadStorageManager.hasPersistedSafWritePermission(fakeContext, "content://other"))

            DownloadStorageManager.releasePersistedSafPermission(fakeContext, "   ")
            assertTrue(releasedCalls.isEmpty())

            DownloadStorageManager.releasePersistedSafPermission(fakeContext, targetUri)
            assertEquals(1, releasedCalls.size)
            assertEquals(targetUri, releasedCalls.single().first)
            val expectedFlags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            assertEquals(expectedFlags, releasedCalls.single().second)
        } finally {
            DownloadStorageManager.safBridgeForTest = null
        }
    }

    @Test
    fun writeApkOrBundleToStreamAndExportApkFilesRejectEmptyOrMissingInputs() {
        val out = ByteArrayOutputStream()
        val emptyErr = runCatching {
            DownloadStorageManager.writeApkOrBundleToStream(emptyList(), out)
        }.exceptionOrNull()
        assertTrue(emptyErr is java.io.IOException)

        val emptyFile = tempFolder.newFile("zero.apk") // 0 bytes
        val missingFile = File(tempFolder.root, "missing.apk")
        val invalidErr = runCatching {
            DownloadStorageManager.writeApkOrBundleToStream(listOf(emptyFile, missingFile), out)
        }.exceptionOrNull()
        assertTrue(invalidErr is java.io.IOException)

        val fakeContext = object : ContextWrapper(null) {}
        val exportRes = DownloadStorageManager.exportApkFiles(
            context = fakeContext,
            files = listOf(emptyFile, missingFile),
            appName = "Broken",
            packageName = "com.example.broken",
            version = "1.0"
        )
        assertFalse(exportRes.success)
        assertEquals("No valid APK files available", exportRes.errorMessage)
    }

    @Test
    fun exportApkFilesSupportsPositiveSafExportLegacySplitBundleCollisionsAndDeletesOrphanSafDocOnWriteFailure() {
        val fakeContext = object : ContextWrapper(null) {}
        val fallbackRoot = tempFolder.newFolder("legacy_downloads_split")
        val baseApk = tempFolder.newFile("base_export.apk").apply { writeBytes("BASE_PAYLOAD".toByteArray()) }
        // Rename inside dedicated staging dir so entry name is base.apk
        val stagingDir = tempFolder.newFolder("split_staging")
        val stagedBase = File(stagingDir, "base.apk").apply { writeBytes("BASE_PAYLOAD".toByteArray()) }
        val stagedSplit = File(stagingDir, "split_config.arm64_v8a.apk").apply { writeBytes("ARM64_PAYLOAD".toByteArray()) }

        val safBuffers = linkedMapOf<String, ByteArrayOutputStream>()
        val createdMimeTypes = linkedMapOf<String, String>()
        val deletedSafDocs = mutableListOf<String>()
        var failSafWrite = false
        val safTreeUri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FCustomSaf"

        DownloadStorageManager.legacyDownloadsDirOverrideForTest = fallbackRoot
        DownloadStorageManager.safBridgeForTest = object : DownloadStorageManager.SafExportBridge {
            override fun getTreeDocumentId(treeUriString: String): String = "primary:Download/CustomSaf"
            override fun createDocument(
                treeUriString: String,
                parentDocId: String,
                mimeType: String,
                displayName: String
            ): String {
                val docUri = "$treeUriString/document/$displayName"
                createdMimeTypes[displayName] = mimeType
                return docUri
            }
            override fun openOutputStream(documentUriString: String): java.io.OutputStream {
                if (failSafWrite) {
                    return object : java.io.OutputStream() {
                        override fun write(b: Int) {
                            throw java.io.IOException("Simulated SAF storage full")
                        }
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            throw java.io.IOException("Simulated SAF storage full")
                        }
                    }
                }
                return ByteArrayOutputStream().also { safBuffers[documentUriString] = it }
            }
            override fun deleteDocument(documentUriString: String): Boolean {
                deletedSafDocs += documentUriString
                return true
            }
        }

        try {
            // 1. Positive SAF single-APK export
            val singleSaf = DownloadStorageManager.exportApkFiles(
                context = fakeContext,
                files = listOf(baseApk),
                appName = "Neo Store",
                packageName = "com.machiav3lli.fdroid",
                version = "1.1.0",
                customFolderUri = safTreeUri
            )
            assertTrue(singleSaf.success)
            assertFalse(singleSaf.usedSafFallback)
            assertEquals("Neo-Store-v1.1.0.apk", singleSaf.fileName)
            assertEquals("Download/CustomSaf/Neo-Store-v1.1.0.apk", singleSaf.displayLocation)
            assertEquals("application/vnd.android.package-archive", createdMimeTypes["Neo-Store-v1.1.0.apk"])
            assertArrayEquals(
                "BASE_PAYLOAD".toByteArray(),
                safBuffers.getValue("$safTreeUri/document/Neo-Store-v1.1.0.apk").toByteArray()
            )

            // 2. Positive SAF split-bundle (.apks) export
            val splitSaf = DownloadStorageManager.exportApkFiles(
                context = fakeContext,
                files = listOf(stagedSplit, stagedBase),
                appName = "Split App",
                packageName = "com.example.split",
                version = "2.0.0",
                customFolderUri = safTreeUri
            )
            assertTrue(splitSaf.success)
            assertFalse(splitSaf.usedSafFallback)
            assertEquals("Split-App-v2.0.0.apks", splitSaf.fileName)
            assertEquals("application/zip", createdMimeTypes["Split-App-v2.0.0.apks"])

            // 3. Mid-stream SAF write failure deletes orphan SAF doc and falls back to legacy Download/ApkUp/
            failSafWrite = true
            val failedSafFallback = DownloadStorageManager.exportApkFiles(
                context = fakeContext,
                files = listOf(stagedSplit, stagedBase),
                appName = "Split App",
                packageName = "com.example.split",
                version = "2.0.0",
                customFolderUri = safTreeUri
            )
            assertTrue(failedSafFallback.success)
            assertTrue(failedSafFallback.usedSafFallback)
            assertTrue(failedSafFallback.safErrorReason.orEmpty().contains("Simulated SAF storage full"))
            assertEquals(listOf("$safTreeUri/document/Split-App-v2.0.0.apks"), deletedSafDocs)
            assertEquals("Download/ApkUp/Split-App-v2.0.0.apks", failedSafFallback.displayLocation)

            // 4. Repeat legacy split-bundle export collides and numbers as "(1).apks" with valid ZIP entries
            val secondLegacySplit = DownloadStorageManager.exportApkFiles(
                context = fakeContext,
                files = listOf(stagedSplit, stagedBase),
                appName = "Split App",
                packageName = "com.example.split",
                version = "2.0.0",
                customFolderUri = ""
            )
            assertTrue(secondLegacySplit.success)
            assertEquals("Download/ApkUp/Split-App-v2.0.0 (1).apks", secondLegacySplit.displayLocation)
            val numberedZip = File(File(fallbackRoot, "ApkUp"), "Split-App-v2.0.0 (1).apks")
            assertTrue(numberedZip.isFile)
            val zipEntries = mutableListOf<String>()
            ZipInputStream(numberedZip.inputStream()).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    zipEntries += e.name
                    zis.closeEntry()
                    e = zis.nextEntry
                }
            }
            assertEquals(listOf("base.apk", "split_config.arm64_v8a.apk"), zipEntries)
        } finally {
            DownloadStorageManager.safBridgeForTest = null
            DownloadStorageManager.legacyDownloadsDirOverrideForTest = null
        }
    }
}
