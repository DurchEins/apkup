package com.apkup.util

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ApkExportResult(
    val success: Boolean,
    val fileName: String,
    val displayLocation: String,
    val errorMessage: String? = null,
    val usedSafFallback: Boolean = false,
    val safErrorReason: String? = null
)

/**
 * Centralized manager for persistent download storage and staging directories.
 * Uses `context.filesDir/downloads` to prevent premature deletion by the Android OS cache cleaner,
 * cleans orphaned temporary directories across both `filesDir` and `cacheDir` (MED-10),
 * and handles user-requested APK/APKS exports into `Download/ApkUp/` or a custom SAF folder.
 */
object DownloadStorageManager {
    private const val DOWNLOADS_DIR_NAME = "downloads"
    private const val PUBLIC_EXPORT_SUBFOLDER = "ApkUp"
    internal const val ABANDONED_TEMP_MAX_AGE_MS = 2L * 60L * 60L * 1_000L
    internal const val SELF_UPDATE_STAGING_DIR_NAME = "self_update_staging"
    private val UNSAFE_FILENAME_CHARS = Regex("""[^a-zA-Z0-9._+\- ]""")
    private val activeStagingLeases = ConcurrentHashMap<String, AtomicInteger>()

    fun stagingDirName(updateId: Int): String = "download_staging_$updateId"

    fun acquireStagingLease(dirName: String) {
        if (dirName.isBlank()) return
        activeStagingLeases.compute(dirName) { _, existing ->
            if (existing == null) AtomicInteger(1) else existing.apply { incrementAndGet() }
        }
    }

    fun acquireStagingLease(updateId: Int) {
        acquireStagingLease(stagingDirName(updateId))
    }

    /**
     * Atomically acquires a lease on [dirName] only if no other owner currently holds a lease on it.
     * Returns `true` if the lease was acquired, or `false` if already leased.
     */
    fun tryAcquireStagingLeaseIfUnleased(dirName: String): Boolean {
        if (dirName.isBlank()) return false
        var acquired = false
        activeStagingLeases.compute(dirName) { _, existing ->
            if (existing == null || existing.get() <= 0) {
                acquired = true
                AtomicInteger(1)
            } else {
                existing
            }
        }
        return acquired
    }

    fun tryAcquireStagingLeaseIfUnleased(updateId: Int): Boolean =
        tryAcquireStagingLeaseIfUnleased(stagingDirName(updateId))

    fun releaseStagingLease(dirName: String) {
        if (dirName.isBlank()) return
        activeStagingLeases.compute(dirName) { _, existing ->
            if (existing == null) {
                null
            } else {
                val remaining = existing.decrementAndGet()
                if (remaining <= 0) null else existing
            }
        }
    }

    fun releaseStagingLease(updateId: Int) {
        releaseStagingLease(stagingDirName(updateId))
    }

    fun isDirLeased(dirName: String): Boolean {
        if (dirName.isBlank()) return false
        return (activeStagingLeases[dirName]?.get() ?: 0) > 0
    }

    fun activeUpdateIds(): Set<Int> {
        val result = HashSet<Int>()
        activeStagingLeases.forEach { (name, count) ->
            if (count.get() > 0 && name.startsWith("download_staging_")) {
                name.removePrefix("download_staging_").toIntOrNull()?.let { result.add(it) }
            }
        }
        return result
    }

    internal fun clearStagingLeasesForTests() {
        activeStagingLeases.clear()
    }

    @Volatile
    internal var legacyDownloadsDirOverrideForTest: File? = null

    internal interface SafExportBridge {
        fun getTreeDocumentId(treeUriString: String): String
        fun lastPathSegment(treeUriString: String): String? = null
        fun createDocument(
            treeUriString: String,
            parentDocId: String,
            mimeType: String,
            displayName: String
        ): String?
        fun openOutputStream(documentUriString: String): OutputStream?
        fun deleteDocument(documentUriString: String): Boolean
        fun persistedWritePermissions(): List<Pair<String, Boolean>>? = null
        fun onReleasePersistedPermission(folderUri: String, flags: Int): Boolean = false
    }

    @Volatile
    internal var safBridgeForTest: SafExportBridge? = null

    fun getDownloadDir(context: Context): File {
        val base = context.filesDir ?: context.cacheDir ?: File(System.getProperty("java.io.tmpdir") ?: ".", "apkup_cache")
        return File(base, DOWNLOADS_DIR_NAME).apply { mkdirs() }
    }

    fun getStagingDir(context: Context, updateId: Int): File {
        return File(getDownloadDir(context), "download_staging_$updateId").apply { mkdirs() }
    }

    fun deleteStagingDir(context: Context, updateId: Int) {
        runCatching {
            val base = context.filesDir ?: context.cacheDir ?: return@runCatching
            val dir = File(File(base, DOWNLOADS_DIR_NAME), "download_staging_$updateId")
            if (dir.exists()) dir.deleteRecursively()
        }
    }

    fun deleteStagingDirIfNotReady(context: Context, updateId: Int) {
        runCatching {
            val base = context.filesDir ?: context.cacheDir ?: return@runCatching
            val dir = File(File(base, DOWNLOADS_DIR_NAME), "download_staging_$updateId")
            if (dir.exists() && !File(dir, Downloader.READY_MARKER_FILE).exists()) {
                dir.deleteRecursively()
            }
        }
    }

    fun cleanExpiredDownloads(
        context: Context,
        maxAgeMs: Long = Downloader.READY_CACHE_TTL_MS,
        activeUpdateIds: Set<Int> = emptySet(),
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val now = nowMillis
        val effectiveActiveIds = activeUpdateIds + activeUpdateIds()

        // 1. Clean filesDir/downloads staging folders & stale .tmp files
        val downloadsDir = context.filesDir?.let { File(it, DOWNLOADS_DIR_NAME) }
        if (downloadsDir != null && downloadsDir.isDirectory) {
            downloadsDir.listFiles()?.forEach { child ->
                if (child.isDirectory && child.name.startsWith("download_staging_")) {
                    if (isDirLeased(child.name)) return@forEach
                    val id = child.name.removePrefix("download_staging_").toIntOrNull()
                    if (id != null && id in effectiveActiveIds) return@forEach

                    val marker = File(child, Downloader.READY_MARKER_FILE)
                    if (marker.exists()) {
                        val headerLine = runCatching {
                            marker.useLines { lines -> lines.firstOrNull()?.trim().orEmpty() }
                        }.getOrDefault("")
                        val parts = headerLine.split("|", ":")
                        val timestamp = parts.getOrNull(1)?.toLongOrNull() ?: marker.lastModified()
                        if (now - timestamp > maxAgeMs) {
                            runCatching { child.deleteRecursively() }
                        }
                    } else if (now - child.lastModified() > ABANDONED_TEMP_MAX_AGE_MS) {
                        runCatching { child.deleteRecursively() }
                    }
                } else if (child.isFile && child.name.endsWith(".tmp") && now - child.lastModified() > ABANDONED_TEMP_MAX_AGE_MS) {
                    runCatching { child.delete() }
                }
            }
        }

        // 2. Clean orphaned staging directories in cacheDir (Shizuku, self-update, APKM extraction, verifier)
        val cacheDir = context.cacheDir
        if (cacheDir != null && cacheDir.isDirectory) {
            val transientPrefixes = listOf(
                "shizuku_staging_",
                "shizuku_install_",
                "shizuku_auto_",
                "installer_verify_",
                "self_update_staging",
                "apkm_extract_",
                "download_staging_"
            )
            cacheDir.listFiles()?.forEach { child ->
                if (isDirLeased(child.name)) return@forEach
                val matchesTransient = transientPrefixes.any { prefix -> child.name.startsWith(prefix) }
                if (matchesTransient && now - child.lastModified() > ABANDONED_TEMP_MAX_AGE_MS) {
                    runCatching { child.deleteRecursively() }
                }
            }
        }
    }

    internal fun buildExportFileName(
        appName: String,
        packageName: String,
        version: String,
        isSplitBundle: Boolean
    ): String {
        val rawTitle = appName.trim().ifBlank { packageName.trim() }.ifBlank { "app" }
        val cleanTitle = rawTitle
            .replace(UNSAFE_FILENAME_CHARS, " ")
            .replace(Regex("[\\s_]+"), "-")
            .replace(Regex("-{2,}"), "-")
            .trim('-', '_')
            .ifBlank { "app" }
        val cleanVersion = version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .replace(UNSAFE_FILENAME_CHARS, "_")
            .replace(Regex("\\s+"), "_")
            .replace(Regex("_{2,}"), "_")
            .trim('_')
        val ext = if (isSplitBundle) "apks" else "apk"
        return if (cleanVersion.isNotBlank()) {
            "$cleanTitle-v$cleanVersion.$ext"
        } else {
            "$cleanTitle.$ext"
        }
    }

    internal fun resolveSafFolderDisplayName(treeUriString: String): String {
        if (treeUriString.isBlank()) return "Download/$PUBLIC_EXPORT_SUBFOLDER/"
        return runCatching {
            val bridge = safBridgeForTest
            if (bridge != null) {
                val docId = bridge.getTreeDocumentId(treeUriString)
                docId.substringAfter(':', docId).ifBlank { bridge.lastPathSegment(treeUriString) ?: treeUriString }
            } else {
                val uri = Uri.parse(treeUriString)
                val docId = DocumentsContract.getTreeDocumentId(uri)
                docId.substringAfter(':', docId).ifBlank { uri.lastPathSegment ?: treeUriString }
            }
        }.getOrElse { treeUriString }
    }

    fun hasPersistedSafWritePermission(context: Context, folderUri: String): Boolean {
        if (folderUri.isBlank()) return false
        return runCatching {
            val testPerms = safBridgeForTest?.persistedWritePermissions()
            if (testPerms != null) {
                return@runCatching testPerms.any { (uri, isWrite) -> uri == folderUri && isWrite }
            }
            val targetUri = Uri.parse(folderUri)
            context.contentResolver?.persistedUriPermissions.orEmpty()
                .any { it.uri == targetUri && it.isWritePermission }
        }.getOrDefault(false)
    }

    fun releasePersistedSafPermission(context: Context, folderUri: String) {
        if (folderUri.isBlank()) return
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            if (safBridgeForTest?.onReleasePersistedPermission(folderUri, flags) == true) {
                return@runCatching
            }
            context.contentResolver?.releasePersistableUriPermission(
                Uri.parse(folderUri),
                flags
            )
        }
    }

    internal fun writeApkOrBundleToStream(files: List<File>, outputStream: OutputStream) {
        if (files.isEmpty()) {
            throw IOException("No APK files to export")
        }
        val validFiles = files.filter { it.exists() && it.isFile && it.length() > 0L }
        if (validFiles.isEmpty()) {
            throw IOException("All APK files are empty or missing")
        }
        if (validFiles.size == 1) {
            validFiles.first().inputStream().use { input ->
                input.copyTo(outputStream, DEFAULT_BUFFER_SIZE)
            }
            outputStream.flush()
            return
        }

        val ordered = validFiles.sortedWith(
            compareByDescending<File> { it.name.equals("base.apk", ignoreCase = true) }
                .thenBy { it.name.lowercase() }
        )
        ZipOutputStream(outputStream).use { zip ->
            zip.setLevel(Deflater.BEST_SPEED)
            ordered.forEach { file ->
                val entry = ZipEntry(file.name)
                zip.putNextEntry(entry)
                file.inputStream().use { input ->
                    input.copyTo(zip, DEFAULT_BUFFER_SIZE)
                }
                zip.closeEntry()
            }
            zip.finish()
        }
        outputStream.flush()
    }

    fun exportApkFiles(
        context: Context,
        files: List<File>,
        appName: String,
        packageName: String,
        version: String,
        customFolderUri: String = ""
    ): ApkExportResult {
        val validFiles = files.filter { it.exists() && it.isFile && it.length() > 0L }
        if (validFiles.isEmpty()) {
            return ApkExportResult(
                success = false,
                fileName = "",
                displayLocation = "",
                errorMessage = "No valid APK files available"
            )
        }
        val isSplitBundle = validFiles.size > 1
        val fileName = buildExportFileName(appName, packageName, version, isSplitBundle)
        val mimeType = if (isSplitBundle) "application/zip" else "application/vnd.android.package-archive"

        var safFallbackTriggered = false
        var safErrorReason: String? = null
        if (customFolderUri.isNotBlank()) {
            val safResult = runCatching {
                val bridge = safBridgeForTest
                if (bridge != null) {
                    val parentDocId = bridge.getTreeDocumentId(customFolderUri)
                    val createdUri = bridge.createDocument(
                        treeUriString = customFolderUri,
                        parentDocId = parentDocId,
                        mimeType = mimeType,
                        displayName = fileName
                    ) ?: throw IOException("Failed to create SAF document for $fileName")

                    try {
                        bridge.openOutputStream(createdUri)?.use { out ->
                            writeApkOrBundleToStream(validFiles, out)
                        } ?: throw IOException("Could not open SAF output stream")
                    } catch (err: Throwable) {
                        runCatching { bridge.deleteDocument(createdUri) }
                        throw err
                    }
                } else {
                    val treeUri = Uri.parse(customFolderUri)
                    val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
                    val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val createdUri = DocumentsContract.createDocument(
                        context.contentResolver,
                        parentDocUri,
                        mimeType,
                        fileName
                    ) ?: throw IOException("Failed to create SAF document for $fileName")

                    try {
                        context.contentResolver.openOutputStream(createdUri, "w")?.use { out ->
                            writeApkOrBundleToStream(validFiles, out)
                        } ?: throw IOException("Could not open SAF output stream")
                    } catch (err: Throwable) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, createdUri) }
                        throw err
                    }
                }

                ApkExportResult(
                    success = true,
                    fileName = fileName,
                    displayLocation = "${resolveSafFolderDisplayName(customFolderUri)}/$fileName",
                    usedSafFallback = false
                )
            }
            if (safResult.isSuccess) {
                return safResult.getOrThrow()
            }
            safFallbackTriggered = true
            safErrorReason = safResult.exceptionOrNull()
                ?.let { "${it::class.java.simpleName}: ${it.message.orEmpty().take(180)}" }
                ?: "Unknown SAF error"
        }

        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_EXPORT_SUBFOLDER"
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("MediaStore failed to allocate Download/$PUBLIC_EXPORT_SUBFOLDER/$fileName")
                try {
                    resolver.openOutputStream(itemUri)?.use { out ->
                        writeApkOrBundleToStream(validFiles, out)
                    } ?: throw IOException("Could not open MediaStore output stream")

                    val completedValues = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    resolver.update(itemUri, completedValues, null, null)
                } catch (err: Throwable) {
                    runCatching { resolver.delete(itemUri, null, null) }
                    throw err
                }
                ApkExportResult(
                    success = true,
                    fileName = fileName,
                    displayLocation = "Download/$PUBLIC_EXPORT_SUBFOLDER/$fileName",
                    usedSafFallback = safFallbackTriggered,
                    safErrorReason = safErrorReason
                )
            } else {
                @Suppress("DEPRECATION")
                val downloadsRoot = legacyDownloadsDirOverrideForTest
                    ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetDir = File(downloadsRoot, PUBLIC_EXPORT_SUBFOLDER).apply { mkdirs() }
                val destFile = resolveUniqueLegacyFile(targetDir, fileName)
                destFile.outputStream().use { out ->
                    writeApkOrBundleToStream(validFiles, out)
                }
                ApkExportResult(
                    success = true,
                    fileName = fileName,
                    displayLocation = "Download/$PUBLIC_EXPORT_SUBFOLDER/${destFile.name}",
                    usedSafFallback = safFallbackTriggered,
                    safErrorReason = safErrorReason
                )
            }
        }.getOrElse { err ->
            ApkExportResult(
                success = false,
                fileName = fileName,
                displayLocation = "Download/$PUBLIC_EXPORT_SUBFOLDER/$fileName",
                errorMessage = err.message ?: err.javaClass.simpleName,
                usedSafFallback = safFallbackTriggered,
                safErrorReason = safErrorReason
            )
        }
    }

    internal fun resolveUniqueLegacyFile(dir: File, fileName: String): File {
        val candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (true) {
            val numbered = File(dir, "$stem ($index)$ext")
            if (!numbered.exists()) return numbered
            index++
        }
    }
}
