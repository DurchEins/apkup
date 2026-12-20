package com.apkup.repository

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.isPersistableStoreOrigin
import com.apkup.prefs.Prefs
import com.apkup.transform.resolveInstallSourcePackages
import com.apkup.util.getSignature
import com.apkup.util.isUninstallableAppFlags
import com.apkup.util.name
import com.apkup.util.toSha1
import com.apkup.util.toSha256
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class AppsRepository(
    private val context: Context,
    private val prefs: Prefs,
    private val hashCacheDirectory: File? = null,
    internal val installedPackagesProvider: () -> List<PackageInfo> = {
        context.packageManager
            .getInstalledPackages(PackageManager.MATCH_ALL or PackageManager.GET_SIGNING_CERTIFICATES)
    },
    internal val launchablePackagesProvider: () -> Set<String> = {
        runCatching { context.packageManager }.getOrNull()
            ?.let(::queryLaunchablePackages)
            .orEmpty()
    },
    internal val applicationInfoProvider: (String) -> ApplicationInfo? = { pkgName ->
        runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkgName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkgName, 0)
            }
        }.getOrNull()
    }
) {
    companion object {
        private const val HASH_CONCURRENCY = 4
        private const val PACKAGE_SCAN_CONCURRENCY = 8
        private const val SHORT_HASH_LENGTH = 8
        private const val HASH_CACHE_FILE_NAME = "apk_sha256_cache_v1.tsv"
    }

    internal data class CachedApkHash(
        val lastUpdateTime: Long,
        val fileLength: Long,
        val sha256: String
    )

    private val apkHashCache = ConcurrentHashMap<String, CachedApkHash>()
    private val hashCacheLock = Any()
    @Volatile
    private var hashCacheLoaded = false
    @Volatile
    private var hashCacheDirty = false

    private fun resolveHashCacheFile(): File? {
        val dir = hashCacheDirectory ?: runCatching { context.cacheDir }.getOrNull() ?: return null
        return File(dir, HASH_CACHE_FILE_NAME)
    }

    private fun ensureHashCacheLoaded() {
        if (hashCacheLoaded) return
        synchronized(hashCacheLock) {
            if (hashCacheLoaded) return
            hashCacheLoaded = true
            val file = resolveHashCacheFile() ?: return
            if (!file.isFile) return
            runCatching {
                file.useLines(Charsets.UTF_8) { lines ->
                    lines.forEach { rawLine ->
                        val parts = rawLine.split('\t')
                        if (parts.size == 4) {
                            val pkg = parts[0]
                            val updateTime = parts[1].toLongOrNull()
                            val length = parts[2].toLongOrNull()
                            val sha = parts[3]
                            if (pkg.isNotBlank() && updateTime != null && length != null && length > 0L && sha.length == 64) {
                                apkHashCache.putIfAbsent(pkg, CachedApkHash(updateTime, length, sha))
                            }
                        }
                    }
                }
            }
        }
    }

    internal fun persistHashCacheIfDirty(activePackageNames: Set<String>? = null) {
        if (activePackageNames != null) {
            val iterator = apkHashCache.keys.iterator()
            while (iterator.hasNext()) {
                if (iterator.next() !in activePackageNames) {
                    iterator.remove()
                    hashCacheDirty = true
                }
            }
        }
        if (!hashCacheDirty) return
        val file = resolveHashCacheFile() ?: return
        synchronized(hashCacheLock) {
            if (!hashCacheDirty) return
            hashCacheDirty = false
            runCatching {
                file.parentFile?.mkdirs()
                val tempFile = File(file.parentFile, "${file.name}.tmp")
                tempFile.bufferedWriter(Charsets.UTF_8).use { writer ->
                    for ((pkg, entry) in apkHashCache) {
                        writer.write(pkg)
                        writer.write('\t'.code)
                        writer.write(entry.lastUpdateTime.toString())
                        writer.write('\t'.code)
                        writer.write(entry.fileLength.toString())
                        writer.write('\t'.code)
                        writer.write(entry.sha256)
                        writer.newLine()
                    }
                }
                if (file.exists()) file.delete()
                if (!tempFile.renameTo(file)) {
                    tempFile.copyTo(file, overwrite = true)
                    tempFile.delete()
                }
            }
        }
    }

    internal suspend fun resolveApkShortSha256(
        packageName: String,
        apkPath: String,
        lastUpdateTime: Long,
        hashSemaphore: Semaphore? = null,
        onCacheMissHash: (() -> Unit)? = null
    ): String {
        if (apkPath.isBlank() || packageName.isBlank()) return ""
        val file = File(apkPath)
        if (!file.isFile || !file.canRead()) return ""
        val fileLength = file.length()
        if (fileLength <= 0L) return ""

        ensureHashCacheLoaded()
        val cached = apkHashCache[packageName]
        if (cached != null &&
            cached.lastUpdateTime == lastUpdateTime &&
            cached.fileLength == fileLength &&
            cached.sha256.length >= SHORT_HASH_LENGTH
        ) {
            return cached.sha256.take(SHORT_HASH_LENGTH)
        }

        val computeBlock: () -> String = {
            val recheck = apkHashCache[packageName]
            if (recheck != null &&
                recheck.lastUpdateTime == lastUpdateTime &&
                recheck.fileLength == fileLength &&
                recheck.sha256.length >= SHORT_HASH_LENGTH
            ) {
                recheck.sha256.take(SHORT_HASH_LENGTH)
            } else {
                onCacheMissHash?.invoke()
                val fullSha = computeFullApkSha256(file)
                if (fullSha.length >= SHORT_HASH_LENGTH) {
                    apkHashCache[packageName] = CachedApkHash(lastUpdateTime, fileLength, fullSha)
                    hashCacheDirty = true
                    fullSha.take(SHORT_HASH_LENGTH)
                } else {
                    ""
                }
            }
        }

        return if (hashSemaphore != null) {
            hashSemaphore.withPermit { computeBlock() }
        } else {
            computeBlock()
        }
    }

    private fun computeFullApkSha256(file: File): String = runCatching {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        md.digest().joinToString(separator = "") { b -> "%02x".format(Locale.ROOT, b) }
    }.getOrDefault("")

    suspend fun getApps(includeSystem: Boolean = prefs.showSystemApps.get()): Result<List<AppInstalled>> =
        withContext(Dispatchers.IO) {
            try {
                val startedAt = SystemClock.elapsedRealtime()
                ensureHashCacheLoaded()
                val ignoredPackages = ignoredAppsSet()
                val persistedOrigins = prefs.readOriginalInstallOriginsSafe()
                val allPackages = installedPackagesProvider()
                val allInstalledPackageNames = allPackages.mapNotNullTo(HashSet(allPackages.size)) { pkg ->
                    pkg.packageName?.takeIf { it.isNotBlank() }
                }
                val filteredPackages = allPackages.filter { includeSystemApp(it.applicationInfo?.flags ?: 0, includeSystem) }
                val launchablePackages = launchablePackagesProvider()
                val workerSemaphore = Semaphore(PACKAGE_SCAN_CONCURRENCY)
                val hashSemaphore = Semaphore(HASH_CONCURRENCY)

                val scannedApps = coroutineScope {
                    filteredPackages.map { pkgInfo ->
                        async(Dispatchers.IO) {
                            workerSemaphore.withPermit {
                                mapPackageToAppInstalled(
                                    pkgInfo = pkgInfo,
                                    ignoredPackages = ignoredPackages,
                                    persistedOrigins = persistedOrigins,
                                    launchablePackages = launchablePackages,
                                    hashSemaphore = hashSemaphore
                                )
                            }
                        }
                    }.awaitAll()
                }.sortedWith(compareBy<AppInstalled> { it.ignored }.thenBy { it.name })

                persistHashCacheIfDirty(allInstalledPackageNames)

                val seededOrigins = seedMissingStoreOrigins(scannedApps, persistedOrigins, prefs)
                val apps = if (seededOrigins.isEmpty()) {
                    scannedApps
                } else {
                    scannedApps.map { app ->
                        val seeded = seededOrigins[app.packageName]
                        if (seeded != null) app.copy(persistedOriginalOrigin = seeded.name) else app
                    }
                }
                if (BuildConfig.DEBUG) {
                    Log.d(
                        "AppsRepository",
                        "Read ${apps.size} installed app(s) in ${SystemClock.elapsedRealtime() - startedAt} ms"
                    )
                }
                com.apkup.util.ExternalUpdateTracker.reconcileInstalledApps(apps, prefs)
                Result.success(apps)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (exception: Exception) {
                Log.e("AppsRepository", "Could not read installed apps (${exception.javaClass.simpleName})")
                Result.failure(exception)
            }
        }

    internal suspend fun resolvePackageCapabilities(
        packageNames: Collection<String>
    ): Map<String, PackageCapabilities> = withContext(Dispatchers.IO) {
        val uniquePackages = packageNames.asSequence()
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
        if (uniquePackages.isEmpty()) return@withContext emptyMap()
        val selfPackageName = runCatching { context.packageName }.getOrDefault("")
        val launchablePackages = launchablePackagesProvider()
        buildMap(uniquePackages.size) {
            for (pkgName in uniquePackages) {
                val appInfo = applicationInfoProvider(pkgName)
                val flags = appInfo?.flags ?: 0
                val sourceDir = appInfo?.sourceDir.orEmpty()
                val isSystem = flags.isSystemAppFlags() || isSystemPackagePath(sourceDir)
                val canUninstall = appInfo != null &&
                    !isSystem &&
                    isUninstallableAppFlags(
                        packageName = pkgName,
                        selfPackageName = selfPackageName,
                        applicationFlags = flags
                    )
                put(
                    pkgName,
                    PackageCapabilities(
                        canUninstall = canUninstall,
                        hasLauncherIntent = appInfo != null && pkgName in launchablePackages
                    )
                )
            }
        }
    }

    private suspend fun mapPackageToAppInstalled(
        pkgInfo: PackageInfo,
        ignoredPackages: Set<String>,
        persistedOrigins: Map<String, String>,
        launchablePackages: Set<String>,
        hashSemaphore: Semaphore
    ): AppInstalled {
        val appInfo = pkgInfo.applicationInfo ?: applicationInfoProvider(pkgInfo.packageName)
        val flags = appInfo?.flags ?: 0
        val sourceDir = appInfo?.sourceDir.orEmpty()
        val isSystem = flags.isSystemAppFlags() || isSystemPackagePath(sourceDir)
        val selfPackageName = runCatching { context.packageName }.getOrDefault("")
        val canUninstall = appInfo != null &&
            !isSystem &&
            isUninstallableAppFlags(
                packageName = pkgInfo.packageName,
                selfPackageName = selfPackageName,
                applicationFlags = flags
            )
        val hasLauncherIntent = pkgInfo.packageName in launchablePackages
        val sourcePackages = context.resolveInstallSourcePackages(pkgInfo.packageName)
        val sigBytes = pkgInfo.getSignature()
        val signatureSha1 = if (sigBytes.isNotEmpty()) sigBytes.toSha1() else ""
        val signatureSha256 = if (sigBytes.isNotEmpty()) sigBytes.toSha256() else ""
        val shortSha = resolveApkShortSha256(
            packageName = pkgInfo.packageName,
            apkPath = sourceDir,
            lastUpdateTime = pkgInfo.lastUpdateTime,
            hashSemaphore = hashSemaphore
        )
        return AppInstalled(
            name = pkgInfo.name(context),
            packageName = pkgInfo.packageName,
            version = pkgInfo.versionName.orEmpty(),
            versionCode = pkgInfo.longVersionCode,
            ignored = pkgInfo.packageName in ignoredPackages,
            signature = signatureSha1,
            signatureSha256 = signatureSha256,
            enabled = appInfo?.enabled != false,
            isSystemApp = isSystem,
            lastUpdateTime = pkgInfo.lastUpdateTime,
            installerPackageName = sourcePackages.installingPackageName,
            shortSha256 = shortSha,
            initiatingPackageName = sourcePackages.initiatingPackageName,
            originatingPackageName = sourcePackages.originatingPackageName,
            updateOwnerPackageName = sourcePackages.updateOwnerPackageName,
            persistedOriginalOrigin = persistedOrigins[pkgInfo.packageName].orEmpty(),
            packageSource = sourcePackages.packageSource,
            canUninstall = canUninstall,
            hasLauncherIntent = hasLauncherIntent
        )
    }

    private fun ignoredAppsSet(): Set<String> =
        if (prefs.ignoreAppsFilterActive.get()) prefs.ignoredApps.get().toHashSet() else emptySet()
}

internal fun seedMissingStoreOrigins(
    apps: List<AppInstalled>,
    persistedOrigins: Map<String, String>,
    prefs: Prefs
): Map<String, InstallOrigin> {
    val originsToSeed = LinkedHashMap<String, InstallOrigin>()
    for (app in apps) {
        val existingRaw = persistedOrigins[app.packageName].orEmpty().trim()
        val existingOrigin = InstallOrigin.entries.firstOrNull {
            it.name.equals(existingRaw, ignoreCase = true)
        }
        if (existingOrigin?.isPersistableStoreOrigin() == true) continue
        val resolved = app.installOrigin
        if (resolved.isPersistableStoreOrigin()) {
            originsToSeed[app.packageName] = resolved
        }
    }
    if (originsToSeed.isNotEmpty()) {
        prefs.recordOriginalInstallOriginsIfAbsent(originsToSeed)
    }
    return originsToSeed
}

internal data class PackageCapabilities(
    val canUninstall: Boolean = false,
    val hasLauncherIntent: Boolean = false
)

internal fun queryLaunchablePackages(packageManager: PackageManager): Set<String> {
    val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return runCatching {
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(launcherIntent, 0)
        }
        resolveInfos.mapNotNullTo(HashSet(resolveInfos.size)) { info ->
            info.activityInfo?.packageName?.takeIf { it.isNotBlank() }
        }
    }.getOrDefault(emptySet())
}

internal fun isSystemPackagePath(sourceDir: String): Boolean =
    sourceDir.startsWith("/system/") ||
        sourceDir.startsWith("/system_ext/") ||
        sourceDir.startsWith("/vendor/") ||
        sourceDir.startsWith("/product/") ||
        sourceDir.startsWith("/apex/")

internal fun Int.isSystemAppFlags(): Boolean =
    this and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

internal fun includeSystemApp(flags: Int, showSystemApps: Boolean): Boolean =
    showSystemApps || !flags.isSystemAppFlags()
