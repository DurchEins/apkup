package com.apkup.util

import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.classifyThrowableFailureReason
import com.aurora.gplayapi.model.AppFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream

class DownloadFailureException(
    val reason: InstallFailureReason,
    message: String,
    val httpCode: Int? = null,
    cause: Throwable? = null
) : IOException(message, cause)

internal fun wrapStreamIfGzip(raw: InputStream): InputStream {
    val pushback = PushbackInputStream(raw, 2)
    val header = ByteArray(2)
    val read = pushback.read(header)
    if (read == 2 && (header[0].toInt() and 0xFF == 0x1F) && (header[1].toInt() and 0xFF == 0x8B)) {
        pushback.unread(header)
        return GZIPInputStream(pushback)
    } else if (read > 0) {
        pushback.unread(header, 0, read)
    }
    return pushback
}

class Downloader(
    private val client: OkHttpClient,
    private val auroraClient: OkHttpClient,
    private val apkMirrorClient: OkHttpClient = client,
    private val apkMirrorUserAgentProvider: () -> String = { com.apkup.repository.ApkMirrorResolver.BROWSER_USER_AGENT }
) {
    companion object {
        const val READY_CACHE_TTL_MS = 24 * 60 * 60 * 1000L // 24 hours
        const val READY_MARKER_FILE = ".ready"
        const val MAX_APK_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L // 2 GB cap (HIGH-06)
        private const val MIN_FREE_DISK_HEADROOM_BYTES = 32L * 1024L * 1024L // 32 MB

        @JvmOverloads
        fun markStagingReady(
            stagingDir: File,
            versionCode: Long,
            nowMillis: Long = System.currentTimeMillis(),
            precomputedSha256ByName: Map<String, String> = emptyMap()
        ) {
            runCatching {
                val apkFiles = stagingDir.listFiles { file ->
                    file.isFile && file.extension.equals("apk", ignoreCase = true) && file.length() > 0L
                }?.sortedBy { it.name }.orEmpty()
                if (apkFiles.isEmpty()) return@runCatching

                val manifestLines = buildList {
                    add("$versionCode:$nowMillis")
                    for (apk in apkFiles) {
                        val sha256 = ApkIntegrityVerifier.normalizeSha256Hex(precomputedSha256ByName[apk.name])
                            ?: ApkIntegrityVerifier.computeFileSha256(apk)
                        add("${apk.name}|${apk.length()}|$sha256")
                    }
                }
                val marker = File(stagingDir, READY_MARKER_FILE)
                marker.writeText(manifestLines.joinToString("\n"))
                if (BuildConfig.DEBUG) {
                    Log.d("Downloader", "Marked staging as ready: ${stagingDir.name} (versionCode=$versionCode, files=${apkFiles.size})")
                }
            }
        }

        internal fun resolveReadyStagingFilesInternal(
            baseDir: File,
            updateId: Int,
            versionCode: Long,
            verifySha256: Boolean,
            nowMillis: Long = System.currentTimeMillis()
        ): List<File>? {
            return runCatching {
                val directStaging = File(baseDir, "download_staging_$updateId")
                val persistentStaging = File(File(baseDir, "downloads"), "download_staging_$updateId")
                val stagingDir = when {
                    directStaging.exists() -> directStaging
                    persistentStaging.exists() -> persistentStaging
                    else -> directStaging
                }
                if (!stagingDir.exists() || !stagingDir.isDirectory) return@runCatching null

                val marker = File(stagingDir, READY_MARKER_FILE)
                if (!marker.exists() || !marker.isFile) return@runCatching null

                val lines = marker.readLines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) return@runCatching null

                val headerParts = lines[0].split(":")
                val savedVersionCode = headerParts.getOrNull(0)?.toLongOrNull() ?: return@runCatching null
                if (savedVersionCode != versionCode) {
                    if (verifySha256) stagingDir.deleteRecursively()
                    return@runCatching null
                }

                val timestamp = headerParts.getOrNull(1)?.toLongOrNull() ?: marker.lastModified()
                if (nowMillis - timestamp > READY_CACHE_TTL_MS) {
                    if (verifySha256) stagingDir.deleteRecursively()
                    return@runCatching null
                }

                val apkFiles = stagingDir.listFiles { file ->
                    file.isFile && file.extension.equals("apk", ignoreCase = true) && file.length() > 0L
                }?.sortedWith(
                    compareByDescending<File> { it.name.equals("base.apk", ignoreCase = true) }
                        .thenBy { it.name }
                ).orEmpty()

                if (apkFiles.isEmpty()) {
                    if (verifySha256) stagingDir.deleteRecursively()
                    return@runCatching null
                }

                // Require recorded file hashes and lengths in .ready manifest (CRIT-01 / HIGH-06)
                if (lines.size <= 1) {
                    if (verifySha256) {
                        Log.w("Downloader", "Ready staging manifest missing file hashes for $updateId; purging")
                        stagingDir.deleteRecursively()
                    }
                    return@runCatching null
                }

                val recorded = lines.drop(1).mapNotNull { line ->
                    val cols = line.split("|")
                    if (cols.size == 3) {
                        val name = cols[0]
                        val len = cols[1].toLongOrNull() ?: return@mapNotNull null
                        val sha = cols[2].lowercase(Locale.ROOT)
                        if (name.isBlank() || sha.isEmpty()) return@mapNotNull null
                        name to (len to sha)
                    } else null
                }.toMap()

                if (recorded.size != apkFiles.size) {
                    if (verifySha256) {
                        Log.w("Downloader", "Ready staging file count mismatch for $updateId; purging")
                        stagingDir.deleteRecursively()
                    }
                    return@runCatching null
                }

                for (apk in apkFiles) {
                    val expected = recorded[apk.name]
                    if (expected == null || apk.length() != expected.first) {
                        if (verifySha256) {
                            Log.w("Downloader", "Ready staging size mismatch for ${apk.name}; purging")
                            stagingDir.deleteRecursively()
                        }
                        return@runCatching null
                    }
                    if (verifySha256) {
                        val actualSha = ApkIntegrityVerifier.computeFileSha256(apk)
                        if (!actualSha.equals(expected.second, ignoreCase = true)) {
                            Log.e("Downloader", "Ready staging SHA-256 mismatch for ${apk.name}; purging tampered file")
                            stagingDir.deleteRecursively()
                            return@runCatching null
                        }
                    }
                }

                apkFiles
            }.getOrNull()
        }

        fun getReadyStagingFiles(baseDir: File, updateId: Int, versionCode: Long): List<File>? =
            resolveReadyStagingFilesInternal(baseDir, updateId, versionCode, verifySha256 = true)

        fun hasReadyCachedApkMetadata(cacheDir: File, updateId: Int, versionCode: Long): Boolean =
            resolveReadyStagingFilesInternal(cacheDir, updateId, versionCode, verifySha256 = false) != null

        fun hasReadyCachedApk(cacheDir: File, updateId: Int, versionCode: Long): Boolean =
            getReadyStagingFiles(cacheDir, updateId, versionCode) != null
    }

    private val activeCalls = ConcurrentHashMap<String, CopyOnWriteArrayList<Call>>()

    fun markStagingReady(
        stagingDir: File,
        versionCode: Long,
        precomputedSha256ByName: Map<String, String> = emptyMap()
    ) = Companion.markStagingReady(
        stagingDir = stagingDir,
        versionCode = versionCode,
        precomputedSha256ByName = precomputedSha256ByName
    )

    fun getReadyStagingFiles(cacheDir: File, updateId: Int, versionCode: Long): List<File>? =
        Companion.getReadyStagingFiles(cacheDir, updateId, versionCode)

    suspend fun getReadyStagingFilesOnIo(cacheDir: File, updateId: Int, versionCode: Long): List<File>? =
        withContext(Dispatchers.IO) {
            Companion.getReadyStagingFiles(cacheDir, updateId, versionCode)
        }

    fun hasReadyCachedApkMetadata(cacheDir: File, updateId: Int, versionCode: Long): Boolean =
        Companion.hasReadyCachedApkMetadata(cacheDir, updateId, versionCode)

    suspend fun hasReadyCachedApkMetadataOnIo(cacheDir: File, updateId: Int, versionCode: Long): Boolean =
        withContext(Dispatchers.IO) {
            Companion.hasReadyCachedApkMetadata(cacheDir, updateId, versionCode)
        }

    fun hasReadyCachedApk(cacheDir: File, updateId: Int, versionCode: Long): Boolean =
        Companion.hasReadyCachedApk(cacheDir, updateId, versionCode)

    fun registerCall(tag: String, call: Call) {
        activeCalls.computeIfAbsent(tag) { CopyOnWriteArrayList() }.add(call)
    }

    fun unregisterCall(tag: String, call: Call) {
        activeCalls[tag]?.let { list ->
            list.remove(call)
            if (list.isEmpty()) {
                activeCalls.remove(tag, list)
            }
        }
    }

    fun cancel(tag: String): Boolean {
        val calls = activeCalls.remove(tag) ?: return false
        var anyCancelled = false
        for (call in calls) {
            if (!call.isCanceled()) {
                call.cancel()
                anyCancelled = true
            }
        }
        return anyCancelled
    }

    fun cancelAll() {
        val allCalls = activeCalls.values.flatten()
        activeCalls.clear()
        for (call in allCalls) {
            runCatching { call.cancel() }
        }
    }

    fun isCallActive(tag: String): Boolean = activeCalls.containsKey(tag)

    private fun selectClientForUrl(url: String): OkHttpClient {
        val host = url.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT).orEmpty()
        return when {
            WebKitCookieJar.isTrustedApkMirrorHost(host) -> apkMirrorClient
            url.contains("aurora", ignoreCase = true) -> auroraClient
            else -> client
        }
    }

    internal suspend fun probeRemoteApkMetadata(
        apkUrl: String,
        allowLoopbackForTest: Boolean = false
    ): com.apkup.data.starred.RemoteApkMetadata? =
        com.apkup.data.starred.ApkManifestRangeReader.readRemoteApkMetadata(
            okHttpClient = selectClientForUrl(apkUrl),
            apkUrl = apkUrl,
            allowLoopbackForTest = allowLoopbackForTest,
            requirePartialContent = true
        )

    fun downloadStream(url: String, callTag: String? = null): InputStream? {
        var registeredCall: okhttp3.Call? = null
        return runCatching {
            val request = downloadRequest(url, callTag)
            val c = selectClientForUrl(url)
            val call = c.newCall(request)
            if (callTag != null) {
                registerCall(callTag, call)
                registeredCall = call
            }
            val response = call.execute()
            if (response.isSuccessful) {
                val wrapped = wrapStreamIfGzip(response.body.byteStream())
                object : java.io.FilterInputStream(wrapped) {
                    override fun close() {
                        try {
                            super.close()
                        } finally {
                            if (callTag != null) {
                                unregisterCall(callTag, call)
                            }
                            response.close()
                        }
                    }
                }
            } else {
                if (callTag != null) {
                    unregisterCall(callTag, call)
                }
                response.close()
                Log.w("Downloader", "Download failed with HTTP ${response.code}")
                null
            }
        }.getOrElse {
            if (callTag != null) {
                registeredCall?.let { call -> unregisterCall(callTag, call) }
            }
            Log.w("Downloader", "Download stream failed (${it.javaClass.simpleName})")
            null
        }
    }

    suspend fun downloadToFile(
        url: String,
        targetFile: File,
        callTag: String? = null,
        onContentLength: ((contentLength: Long) -> Unit)? = null,
        onSha256Computed: ((sha256Hex: String) -> Unit)? = null,
        onBytesRead: ((bytesReadInChunk: Int) -> Unit)? = null
    ): Boolean = try {
        downloadToFileOrThrow(
            url = url,
            targetFile = targetFile,
            callTag = callTag,
            onContentLength = onContentLength,
            onSha256Computed = onSha256Computed,
            onBytesRead = onBytesRead
        )
        true
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: DownloadFailureException) {
        false
    } catch (_: Exception) {
        false
    }

    suspend fun downloadToFileOrThrow(
        url: String,
        targetFile: File,
        callTag: String? = null,
        onContentLength: ((contentLength: Long) -> Unit)? = null,
        onSha256Computed: ((sha256Hex: String) -> Unit)? = null,
        onBytesRead: ((bytesReadInChunk: Int) -> Unit)? = null
    ): Unit = withContext(Dispatchers.IO) {
        var call: Call? = null
        var downloadCompletedSuccessfully = false

        try {
            currentCoroutineContext().ensureActive()

            val request = downloadRequest(url, callTag)
            val c = selectClientForUrl(url)
            val newCall = c.newCall(request)
            call = newCall
            if (callTag != null) {
                registerCall(callTag, newCall)
            }

            currentCoroutineContext().ensureActive()
            val response = newCall.execute()
            if (!response.isSuccessful) {
                val code = response.code
                val msg = response.message.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                response.close()
                Log.w("Downloader", "Download failed with HTTP $code")
                throw DownloadFailureException(
                    reason = InstallFailureReason.DOWNLOAD_HTTP_ERROR,
                    message = "HTTP $code$msg",
                    httpCode = code
                )
            }

            val body = response.body
            val contentLength = body.contentLength()
            if (contentLength > MAX_APK_DOWNLOAD_BYTES) {
                response.close()
                throw DownloadFailureException(
                    reason = InstallFailureReason.DOWNLOAD_OVERSIZED,
                    message = "Rejected oversized download ($contentLength bytes > $MAX_APK_DOWNLOAD_BYTES)"
                )
            }

            val parentDir = targetFile.parentFile
            parentDir?.mkdirs()
            if (parentDir != null && contentLength > 0L) {
                val usableSpace = parentDir.usableSpace
                if (usableSpace > 0L && usableSpace < contentLength + MIN_FREE_DISK_HEADROOM_BYTES) {
                    response.close()
                    throw DownloadFailureException(
                        reason = InstallFailureReason.STORAGE_FULL,
                        message = "Insufficient storage space: need $contentLength bytes, available $usableSpace bytes"
                    )
                }
            }

            if (contentLength > 0L) {
                onContentLength?.invoke(contentLength)
            }

            val contentEncoding = response.header("Content-Encoding").orEmpty()
            val bodyStream = body.byteStream()
            val stream = wrapStreamIfGzip(bodyStream)
            val isGzipStream = stream is GZIPInputStream || contentEncoding.contains("gzip", ignoreCase = true)

            try {
                var totalBytesWritten = 0L
                val inlineDigest = if (onSha256Computed != null) MessageDigest.getInstance("SHA-256") else null
                stream.use { input ->
                    targetFile.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var read = input.read(buffer)
                        while (read >= 0) {
                            currentCoroutineContext().ensureActive()
                            if (read > 0) {
                                totalBytesWritten += read
                                if (totalBytesWritten > MAX_APK_DOWNLOAD_BYTES) {
                                    throw DownloadFailureException(
                                        reason = InstallFailureReason.DOWNLOAD_OVERSIZED,
                                        message = "Download exceeded maximum allowed size ($MAX_APK_DOWNLOAD_BYTES bytes)"
                                    )
                                }
                                output.write(buffer, 0, read)
                                inlineDigest?.update(buffer, 0, read)
                                onBytesRead?.invoke(read)
                            }
                            read = input.read(buffer)
                        }
                        output.flush()
                    }
                }
                if (!isGzipStream && contentLength > 0L && totalBytesWritten != contentLength) {
                    throw DownloadFailureException(
                        reason = InstallFailureReason.DOWNLOAD_TRUNCATED,
                        message = "Truncated download: expected $contentLength bytes, received $totalBytesWritten bytes"
                    )
                }
                if (targetFile.length() <= 0L) {
                    throw DownloadFailureException(
                        reason = InstallFailureReason.DOWNLOAD_TRUNCATED,
                        message = "Downloaded empty file (${targetFile.name})"
                    )
                }
                downloadCompletedSuccessfully = true
                if (inlineDigest != null && onSha256Computed != null) {
                    val hex = inlineDigest.digest().joinToString("") { "%02x".format(it) }
                    onSha256Computed(hex)
                }
            } finally {
                runCatching { stream.close() }
                runCatching { body.close() }
                runCatching { response.close() }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (dfe: DownloadFailureException) {
            Log.w("Downloader", "Download failed for ${targetFile.name} (${dfe.reason}): ${dfe.message}")
            throw dfe
        } catch (ioe: IOException) {
            if (call?.isCanceled() == true || ioe.message?.contains("Canceled", ignoreCase = true) == true) {
                throw CancellationException("Download aborted via OkHttp cancellation: ${ioe.message}", ioe)
            }
            val reason = classifyThrowableFailureReason(ioe, isInstallPhase = false)
            Log.w("Downloader", "Failed to download ${targetFile.name} (${ioe.javaClass.simpleName} -> $reason)")
            throw DownloadFailureException(
                reason = reason,
                message = "${ioe.javaClass.simpleName}: ${ioe.message.orEmpty()}",
                cause = ioe
            )
        } catch (e: Exception) {
            val reason = classifyThrowableFailureReason(e, isInstallPhase = false)
            Log.w("Downloader", "Unexpected failure downloading ${targetFile.name} (${e.javaClass.simpleName} -> $reason)")
            throw DownloadFailureException(
                reason = reason,
                message = "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
                cause = e
            )
        } finally {
            if (callTag != null && call != null) {
                unregisterCall(callTag, call)
            }
            if (!downloadCompletedSuccessfully) {
                runCatching {
                    if (targetFile.exists()) {
                        targetFile.delete()
                    }
                }
            }
        }
    }

    suspend fun downloadPlaySplitsParallel(
        playFiles: List<AppFile>,
        stagingDir: File,
        callTag: String,
        maxConcurrency: Int = 4,
        onFileSha256Computed: ((file: File, sha256Hex: String) -> Unit)? = null,
        onProgress: ((currentBytes: Long, totalBytes: Long) -> Unit)? = null
    ): List<File> {
        if (playFiles.isEmpty()) {
            throw IOException("No Play Store APK files returned")
        }
        val sortedFiles = playFiles.sortedWith(
            compareByDescending<AppFile> { it.type == AppFile.Type.BASE }
                .thenBy { it.name }
        )
        val usedNamesLower = HashSet<String>(sortedFiles.size)
        val plannedTargets = sortedFiles.mapIndexed { index, playFile ->
            val rawName = if (playFile.type == AppFile.Type.BASE) "base.apk" else playFile.name
            val uniqueName = ApkIntegrityVerifier.uniqueSafePartFileName(
                rawName = rawName,
                fallbackIndex = if (playFile.type == AppFile.Type.BASE && index == 0) 0 else index.coerceAtLeast(1),
                usedNamesLower = usedNamesLower
            )
            playFile to File(stagingDir, uniqueName)
        }

        val totalBytes = AtomicLong(sortedFiles.sumOf { it.size.coerceAtLeast(0L) })
        val downloadedBytes = AtomicLong(0L)
        onProgress?.invoke(0L, totalBytes.get())

        val gate = Semaphore(maxConcurrency.coerceAtLeast(1))
        try {
            coroutineScope {
                plannedTargets.map { (playFile, targetFile) ->
                    async(Dispatchers.IO) {
                        gate.withPermit {
                            currentCoroutineContext().ensureActive()
                            downloadToFileOrThrow(
                                url = playFile.url,
                                targetFile = targetFile,
                                callTag = callTag,
                                onContentLength = { cl ->
                                    if (playFile.size <= 0L && cl > 0L) {
                                        val updatedTotal = totalBytes.addAndGet(cl)
                                        onProgress?.invoke(downloadedBytes.get(), updatedTotal)
                                    }
                                },
                                onBytesRead = { chunk ->
                                    val updatedDownloaded = downloadedBytes.addAndGet(chunk.toLong())
                                    onProgress?.invoke(updatedDownloaded, totalBytes.get())
                                },
                                onSha256Computed = if (onFileSha256Computed != null) {
                                    { sha -> onFileSha256Computed(targetFile, sha) }
                                } else {
                                    null
                                }
                            )
                        }
                    }
                }.awaitAll()
            }
        } catch (t: Throwable) {
            cancel(callTag)
            throw t
        }
        return plannedTargets.map { it.second }
    }

    suspend fun cleanupOrphanStagingFilesOnIo(
        cacheDir: File,
        unreadyMinAgeMs: Long = 0L
    ) {
        withContext(Dispatchers.IO) {
            cleanupOrphanStagingFiles(cacheDir, unreadyMinAgeMs = unreadyMinAgeMs)
        }
    }

    @JvmOverloads
    fun cleanupOrphanStagingFiles(
        cacheDir: File,
        nowMillis: Long = System.currentTimeMillis(),
        unreadyMinAgeMs: Long = 0L
    ) {
        runCatching {
            val stagingDirs = cacheDir.listFiles { file ->
                file.isDirectory && (
                    file.name.startsWith("download_staging_") ||
                        file.name.startsWith("shizuku_staging_") ||
                        file.name == "self_update_staging"
                )
            } ?: emptyArray()

            for (dir in stagingDirs) {
                if (DownloadStorageManager.isDirLeased(dir.name)) {
                    continue
                }
                if (dir.name.startsWith("download_staging_")) {
                    val marker = File(dir, READY_MARKER_FILE)
                    if (marker.exists()) {
                        val firstLine = marker.useLines { it.firstOrNull()?.trim().orEmpty() }
                        val timestamp = firstLine.split("|", ":").getOrNull(1)?.toLongOrNull() ?: marker.lastModified()
                        if (nowMillis - timestamp <= READY_CACHE_TTL_MS) {
                            continue
                        }
                    } else if (unreadyMinAgeMs > 0L && nowMillis - dir.lastModified() <= unreadyMinAgeMs) {
                        continue
                    }
                } else if (unreadyMinAgeMs > 0L && nowMillis - dir.lastModified() <= unreadyMinAgeMs) {
                    continue
                }
                dir.deleteRecursively()
            }
        }
    }

    internal fun downloadRequest(url: String, tag: String? = null): Request {
        val parsed = url.toHttpUrlOrNull()
            ?: throw IOException("Invalid download URL")
        if (!parsed.isHttps) {
            throw SecurityException("Rejected non-HTTPS download URL: ${parsed.scheme}://${parsed.host}")
        }

        val isApkMirror = WebKitCookieJar.isTrustedApkMirrorHost(parsed.host)
        val builder = Request.Builder()
            .url(parsed)
            .cacheControl(CacheControl.Builder().noStore().build())
        builder.header(
            "User-Agent",
            if (isApkMirror) {
                apkMirrorUserAgentProvider().takeIf { it.isNotBlank() }
                    ?: com.apkup.repository.ApkMirrorResolver.BROWSER_USER_AGENT
            } else {
                "ApkUp/${BuildConfig.VERSION_NAME}"
            }
        )
        builder.header("Accept", "*/*")
        builder.header("Accept-Language", "en-US,en;q=0.9,de;q=0.8")
        if (isApkMirror) {
            builder.header("Referer", "https://www.apkmirror.com/")
        }
        if (tag != null) {
            builder.tag(tag)
        }
        return builder.build()
    }
}
