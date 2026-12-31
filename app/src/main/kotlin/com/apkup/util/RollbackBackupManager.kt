package com.apkup.util

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantReadWriteLock
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.read
import kotlin.concurrent.write

data class RollbackBackupMeta(
    @SerializedName("packageName") val packageName: String = "",
    @SerializedName("appName") val appName: String = "",
    @SerializedName("versionName") val versionName: String = "",
    @SerializedName("versionCode") val versionCode: Long = 0L,
    @SerializedName("backedUpAtMillis") val backedUpAtMillis: Long = 0L,
    @SerializedName("totalSizeBytes") val totalSizeBytes: Long = 0L,
    @SerializedName("partCount") val partCount: Int = 1,
    @SerializedName("fileSha256") val fileSha256: Map<String, String> = emptyMap()
)

data class RollbackRetentionResult(
    val deletedCount: Int,
    val remainingCount: Int,
    val remainingBytes: Long
)

data class InstalledPackageBackupSource(
    val baseApk: File,
    val splitApks: List<File>,
    val versionCode: Long,
    val versionName: String,
    val appName: String
)

class RollbackBackupManager(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val packageSourceProvider: ((String) -> InstalledPackageBackupSource?)? = null
) {
    companion object {
        private const val TAG = "RollbackBackupManager"
        private const val BACKUP_DIR_NAME = "rollback_backups"
        private const val META_FILE_NAME = "meta.json"
        private const val MILLIS_PER_DAY = 86_400_000L
        internal const val COPY_BUFFER_SIZE = 64 * 1024
        private val HEX_CHARS = "0123456789abcdef".toCharArray()
        const val DEFAULT_MAX_BUDGET_MB: Int = 1024
        const val DEFAULT_MAX_AGE_DAYS: Int = 14
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L * 1024L // 2 GB
        val BUDGET_OPTIONS_MB: List<Int> = listOf(256, 512, 1024, 2048)
        val MAX_AGE_OPTIONS_DAYS: List<Int> = listOf(7, 14, 30, 0)

        fun normalizeBudgetMb(rawMb: Int): Int =
            if (rawMb in BUDGET_OPTIONS_MB) rawMb else DEFAULT_MAX_BUDGET_MB

        fun budgetMbToBytes(budgetMb: Int): Long =
            normalizeBudgetMb(budgetMb).toLong() * 1024L * 1024L

        fun normalizeMaxAgeDays(rawDays: Int): Int =
            if (rawDays in MAX_AGE_OPTIONS_DAYS) rawDays else DEFAULT_MAX_AGE_DAYS

        fun readMetaForBackupTarget(backupTarget: File): RollbackBackupMeta? {
            val backupDir = if (backupTarget.isDirectory) backupTarget else backupTarget.parentFile
                ?: return null
            val metaFile = File(backupDir, META_FILE_NAME)
            if (!metaFile.isFile) return null
            return runCatching {
                Gson().fromJson(metaFile.readText(Charsets.UTF_8), RollbackBackupMeta::class.java)
            }.getOrNull()
        }

        private fun bytesToLowerHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }
    }

    private val gson = Gson()
    private val rwLock = ReentrantReadWriteLock()
    private val tempDirSequence = AtomicLong(0L)

    internal var onDirectoryScanForTest: (() -> Unit)? = null
    internal var onMetaParsedForTest: (() -> Unit)? = null
    internal var onCopyChunkForTest: (() -> Unit)? = null

    internal val rootDir: File
        get() = File(context.filesDir, BACKUP_DIR_NAME)

    /**
     * Captures the currently installed base APK and any split APKs of [packageName] into private
     * app storage before an update is installed. Keeps only the latest backup per app, deletes
     * backups older than [maxAgeDays] when > 0, and enforces [maxTotalBytes] via LRU eviction.
     */
    fun backupInstalledPackageBeforeUpdate(
        packageName: String,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
        maxAgeDays: Int = 0
    ): RollbackBackupMeta? {
        val cleanPkg = packageName.trim()
        val pkgDir = getPackageBackupDir(cleanPkg) ?: return null
        return runCatching {
            val source = resolveInstalledPackageSource(cleanPkg) ?: return null
            val baseSource = source.baseApk.takeIf { it.isFile && it.canRead() } ?: return null
            val splitFiles = source.splitApks.filter { it.isFile && it.canRead() }

            // Skip re-copying if we already have an identical backup for this exact versionCode
            val existing = rwLock.read { readBackupMetaUnlocked(pkgDir) }
            if (existing != null && existing.versionCode == source.versionCode) {
                return existing
            }

            val safePkg = pkgDir.name
            val tempDir = File(rootDir, "$safePkg.${tempDirSequence.incrementAndGet()}.tmp")
            if (!isStrictChildOfRoot(tempDir)) return null
            if (tempDir.exists()) tempDir.deleteRecursively()
            tempDir.mkdirs()

            try {
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                var copiedBytes = 0L
                val fileHashes = LinkedHashMap<String, String>(1 + splitFiles.size)

                val destBase = File(tempDir, "base.apk")
                val (baseBytes, baseSha256) = copyAndComputeSha256(baseSource, destBase, buffer)
                copiedBytes += baseBytes
                fileHashes[destBase.name] = baseSha256

                splitFiles.forEachIndexed { idx, splitFile ->
                    val rawName = splitFile.name.takeIf { it.endsWith(".apk", ignoreCase = true) && it != "base.apk" }
                        ?: "split_$idx.apk"
                    val safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val destSplit = File(tempDir, safeName)
                    val (splitBytes, splitSha256) = copyAndComputeSha256(splitFile, destSplit, buffer)
                    copiedBytes += splitBytes
                    fileHashes[destSplit.name] = splitSha256
                }

                val meta = RollbackBackupMeta(
                    packageName = cleanPkg,
                    appName = source.appName,
                    versionName = source.versionName,
                    versionCode = source.versionCode,
                    backedUpAtMillis = System.currentTimeMillis(),
                    totalSizeBytes = copiedBytes,
                    partCount = 1 + splitFiles.size,
                    fileSha256 = fileHashes
                )
                File(tempDir, META_FILE_NAME).writeText(gson.toJson(meta), Charsets.UTF_8)

                rwLock.write {
                    if (pkgDir.exists()) pkgDir.deleteRecursively()
                    if (!tempDir.renameTo(pkgDir)) {
                        tempDir.copyRecursively(pkgDir, overwrite = true)
                        tempDir.deleteRecursively()
                    }
                    applyRetentionLocked(
                        maxAgeDays = maxAgeDays,
                        maxTotalBytes = maxTotalBytes,
                        nowMillis = System.currentTimeMillis(),
                        keepPackage = cleanPkg
                    )
                }
                meta
            } catch (t: Throwable) {
                runCatching { if (tempDir.exists()) tempDir.deleteRecursively() }
                throw t
            }
        }.onFailure { err ->
            Log.w(TAG, "Could not create rollback backup for $cleanPkg: ${err.message}")
        }.getOrNull()
    }

    private fun resolveInstalledPackageSource(cleanPkg: String): InstalledPackageBackupSource? {
        packageSourceProvider?.let { provider ->
            return provider(cleanPkg)
        }
        val pm = context.packageManager
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(cleanPkg, PackageManager.PackageInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(cleanPkg, 0)
        }
        val appInfo = pkgInfo.applicationInfo ?: return null
        val baseSource = appInfo.sourceDir?.let(::File)?.takeIf { it.isFile && it.canRead() }
            ?: return null
        val splitFiles = appInfo.splitSourceDirs
            ?.map(::File)
            ?.filter { it.isFile && it.canRead() }
            .orEmpty()
        val versionCode = pkgInfo.longVersionCode
        val versionName = pkgInfo.versionName.orEmpty().ifBlank { versionCode.toString() }
        val appName = runCatching { pm.getApplicationLabel(appInfo).toString() }
            .getOrDefault(cleanPkg)
            .ifBlank { cleanPkg }
        return InstalledPackageBackupSource(
            baseApk = baseSource,
            splitApks = splitFiles,
            versionCode = versionCode,
            versionName = versionName,
            appName = appName
        )
    }

    private fun copyAndComputeSha256(
        source: File,
        destination: File,
        buffer: ByteArray
    ): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        var bytesCopied = 0L
        source.inputStream().use { input ->
            destination.outputStream().use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) {
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        bytesCopied += read
                        onCopyChunkForTest?.invoke()
                    }
                }
            }
        }
        return bytesCopied to bytesToLowerHex(digest.digest())
    }

    suspend fun getBackupMetaAsync(packageName: String): RollbackBackupMeta? = withContext(ioDispatcher) {
        getBackupMeta(packageName)
    }

    suspend fun getBackupTargetFileOrDirAsync(packageName: String): File? = withContext(ioDispatcher) {
        getBackupTargetFileOrDir(packageName)
    }

    suspend fun listAllBackupsAsync(): List<RollbackBackupMeta> = withContext(ioDispatcher) {
        listAllBackups()
    }

    suspend fun listAllBackupsByPackage(): Map<String, RollbackBackupMeta> = withContext(ioDispatcher) {
        listAllBackups().associateBy { it.packageName }
    }

    suspend fun getBackupStatsAsync(): Pair<Int, Long> = withContext(ioDispatcher) {
        getBackupStats()
    }

    suspend fun exportBackupToUriAsync(packageName: String, destinationUri: Uri): Boolean = withContext(ioDispatcher) {
        exportBackupToUri(packageName, destinationUri)
    }

    fun getBackupMeta(packageName: String): RollbackBackupMeta? = rwLock.read {
        val dir = getPackageBackupDir(packageName) ?: return null
        readBackupMetaUnlocked(dir)
    }

    fun getBackupTargetFileOrDir(packageName: String): File? = rwLock.read {
        val dir = getPackageBackupDir(packageName) ?: return null
        if (!hasValidApkFiles(dir)) return null
        val apks = dir.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) }.orEmpty()
        if (apks.size == 1) apks.first() else dir
    }

    fun listAllBackups(): List<RollbackBackupMeta> = rwLock.read {
        scanBackupsUnlocked()
    }

    fun totalBackupBytes(): Long = rwLock.read {
        scanBackupsUnlocked().sumOf { it.totalSizeBytes }
    }

    fun getBackupStats(): Pair<Int, Long> = rwLock.read {
        val all = scanBackupsUnlocked()
        all.size to all.sumOf { it.totalSizeBytes }
    }

    fun cleanExpiredBackupsWithStats(
        maxAgeDays: Int,
        maxTotalBytes: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): RollbackRetentionResult = rwLock.write {
        applyRetentionLocked(
            maxAgeDays = maxAgeDays,
            maxTotalBytes = maxTotalBytes,
            nowMillis = nowMillis,
            keepPackage = ""
        )
    }

    fun cleanExpiredBackups(
        maxAgeDays: Int,
        maxTotalBytes: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = cleanExpiredBackupsWithStats(
        maxAgeDays = maxAgeDays,
        maxTotalBytes = maxTotalBytes,
        nowMillis = nowMillis
    ).deletedCount

    fun deleteBackup(packageName: String): Boolean = rwLock.write {
        deleteBackupUnlocked(packageName)
    }

    fun clearAllBackups() = rwLock.write {
        if (rootDir.exists()) {
            rootDir.deleteRecursively()
        }
    }

    /**
     * Exports a stored rollback backup to a user-selected SAF [destinationUri].
     * Single-APK backups are written directly as `.apk`; split backups are bundled as `.apks` (ZIP).
     */
    fun exportBackupToUri(packageName: String, destinationUri: Uri): Boolean =
        exportBackupToStream(packageName) {
            context.contentResolver.openOutputStream(destinationUri)
        }

    internal fun exportBackupToStream(
        packageName: String,
        streamOpener: () -> java.io.OutputStream?
    ): Boolean {
        val apks = rwLock.read {
            val dir = getPackageBackupDir(packageName) ?: return false
            dir.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) }
                ?.sortedBy { it.name }
                .orEmpty()
        }
        if (apks.isEmpty()) return false
        return runCatching {
            val outStream = streamOpener() ?: return false
            outStream.use { rawOut ->
                if (apks.size == 1) {
                    apks.first().inputStream().use { input -> input.copyTo(rawOut, COPY_BUFFER_SIZE) }
                } else {
                    ZipOutputStream(BufferedOutputStream(rawOut, COPY_BUFFER_SIZE)).use { zos ->
                        for (apk in apks) {
                            zos.putNextEntry(ZipEntry(apk.name))
                            apk.inputStream().use { input -> input.copyTo(zos, COPY_BUFFER_SIZE) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun readBackupMetaUnlocked(dir: File): RollbackBackupMeta? {
        val metaFile = File(dir, META_FILE_NAME)
        if (!metaFile.isFile || !hasValidApkFiles(dir)) return null
        return runCatching {
            onMetaParsedForTest?.invoke()
            gson.fromJson(metaFile.readText(Charsets.UTF_8), RollbackBackupMeta::class.java)
        }.getOrNull()
    }

    private fun scanBackupsUnlocked(): List<RollbackBackupMeta> {
        onDirectoryScanForTest?.invoke()
        val root = rootDir
        if (!root.isDirectory) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory && !it.name.endsWith(".tmp") }
            ?.mapNotNull { dir -> readBackupMetaUnlocked(dir) }
            ?.sortedByDescending { it.backedUpAtMillis }
            .orEmpty()
    }

    private fun deleteBackupUnlocked(packageName: String): Boolean {
        val dir = getPackageBackupDir(packageName) ?: return false
        if (!dir.exists()) return false
        return dir.deleteRecursively()
    }

    private fun applyRetentionLocked(
        maxAgeDays: Int,
        maxTotalBytes: Long,
        nowMillis: Long,
        keepPackage: String
    ): RollbackRetentionResult {
        val scanned = scanBackupsUnlocked()
        var deleted = 0
        val afterTtl = ArrayList<RollbackBackupMeta>(scanned.size)

        if (maxAgeDays > 0) {
            val maxAgeMs = maxAgeDays.toLong() * MILLIS_PER_DAY
            for (item in scanned) {
                val isExpired = item.backedUpAtMillis > 0L && (nowMillis - item.backedUpAtMillis) > maxAgeMs
                if (isExpired && deleteBackupUnlocked(item.packageName)) {
                    deleted++
                } else {
                    afterTtl.add(item)
                }
            }
        } else {
            afterTtl.addAll(scanned)
        }

        val effectiveBudget = maxTotalBytes.coerceAtLeast(0L)
        var totalBytes = afterTtl.sumOf { it.totalSizeBytes }
        var remainingCount = afterTtl.size

        if (totalBytes > effectiveBudget) {
            val oldestFirst = afterTtl.sortedBy { it.backedUpAtMillis }
            for (item in oldestFirst) {
                if (totalBytes <= effectiveBudget) break
                if (keepPackage.isNotEmpty() && item.packageName.equals(keepPackage, ignoreCase = true)) continue
                if (deleteBackupUnlocked(item.packageName)) {
                    deleted++
                    remainingCount--
                    totalBytes = (totalBytes - item.totalSizeBytes).coerceAtLeast(0L)
                }
            }
        }

        return RollbackRetentionResult(
            deletedCount = deleted,
            remainingCount = remainingCount,
            remainingBytes = totalBytes
        )
    }

    private fun getPackageBackupDir(packageName: String): File? {
        val trimmed = packageName.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." || trimmed.contains('/') || trimmed.contains('\\')) {
            return null
        }
        val safeName = trimmed.replace(Regex("[^A-Za-z0-9._-]"), "_")
        if (safeName.isEmpty() || safeName == "." || safeName == ".." || safeName.all { it == '.' }) {
            return null
        }
        val candidate = File(rootDir, safeName)
        return candidate.takeIf { isStrictChildOfRoot(it) }
    }

    private fun isStrictChildOfRoot(candidate: File): Boolean = runCatching {
        val rootCanonical = rootDir.canonicalFile
        val candCanonical = candidate.canonicalFile
        candCanonical.parentFile == rootCanonical && candCanonical != rootCanonical
    }.getOrDefault(false)

    private fun hasValidApkFiles(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val apks = dir.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) && f.length() > 0L }
        return !apks.isNullOrEmpty()
    }
}
