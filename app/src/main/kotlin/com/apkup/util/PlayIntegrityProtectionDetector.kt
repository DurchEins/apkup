package com.apkup.util

import android.content.Context
import android.os.Build
import com.apkup.data.ui.InstallOrigin
import com.apkup.prefs.Prefs
import java.io.File
import java.util.zip.ZipFile

/**
 * Detects Google Play Automatic Integrity Protection (Pairip / `libpairipcore.so`) in APK files
 * and identifies whether an installed app originates from Google Play Store (`com.android.vending`).
 *
 * Scanning only reads the ZIP central directory (zero decompression), taking ~1 ms per APK, and
 * installed-app results are cached in a bounded LRU map keyed by package version/update metadata.
 */
object PlayIntegrityProtectionDetector {

    private const val PLAY_STORE_PACKAGE = "com.android.vending"
    private const val MAX_SCAN_ENTRIES = 8_192
    private const val MAX_CACHE_ENTRIES = 512
    private const val PAIRIP_LIB_NAME = "libpairipcore.so"
    private const val PAIRIP_ASSETS_PREFIX = "assets/pairip/"

    private data class InstalledPairipCacheKey(
        val packageName: String,
        val longVersionCode: Long,
        val lastUpdateTime: Long,
        val sourceDir: String,
        val splitDirsHash: Int
    )

    internal data class InstallSourceSnapshot(
        val installingPackageName: String? = null,
        val updateOwnerPackageName: String? = null,
        val initiatingPackageName: String? = null,
        val originatingPackageName: String? = null
    )

    private val cacheLock = Any()
    private val installedPairipCache = object : LinkedHashMap<InstalledPairipCacheKey, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<InstalledPairipCacheKey, Boolean>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    @Volatile
    internal var apkFilesScannerForTest: ((Collection<File>) -> Boolean)? = null

    internal fun clearCacheForTest() {
        synchronized(cacheLock) {
            installedPairipCache.clear()
        }
    }

    internal fun cachedPairipEntryCountForTest(): Int =
        synchronized(cacheLock) {
            installedPairipCache.size
        }

    private fun isPathSep(c: Char): Boolean = c == '/' || c == '\\'

    private fun equalsAsciiIgnoreCase(a: Char, b: Char): Boolean {
        if (a == b) return true
        val la = if (a in 'A'..'Z') (a.code + 32).toChar() else a
        val lb = if (b in 'A'..'Z') (b.code + 32).toChar() else b
        return la == lb
    }

    /**
     * Returns `true` when [entryName] matches Google Play Automatic Integrity Protection's
     * injected native library (`lib/<abi>/libpairipcore.so`) or Pairip asset directory.
     * Allocation-free index scan treating `/` and `\` identically.
     */
    fun isPairipEntryName(entryName: String): Boolean {
        val len = entryName.length
        var start = 0
        while (start < len && isPathSep(entryName[start])) {
            start++
        }
        val rem = len - start
        if (rem <= 0) return false

        // Check prefix "assets/pairip/" (treating '/' and '\' identically)
        val prefixLen = PAIRIP_ASSETS_PREFIX.length
        if (rem >= prefixLen) {
            var prefixMatch = true
            for (i in 0 until prefixLen) {
                val targetChar = PAIRIP_ASSETS_PREFIX[i]
                val actualChar = entryName[start + i]
                if (targetChar == '/') {
                    if (!isPathSep(actualChar)) {
                        prefixMatch = false
                        break
                    }
                } else if (!equalsAsciiIgnoreCase(actualChar, targetChar)) {
                    prefixMatch = false
                    break
                }
            }
            if (prefixMatch) return true
        }

        // Check exact "libpairipcore.so" or suffix "/libpairipcore.so" (or "\libpairipcore.so")
        val libLen = PAIRIP_LIB_NAME.length
        if (rem >= libLen) {
            val libStart = len - libLen
            if (libStart == start || isPathSep(entryName[libStart - 1])) {
                var libMatch = true
                for (i in 0 until libLen) {
                    if (!equalsAsciiIgnoreCase(entryName[libStart + i], PAIRIP_LIB_NAME[i])) {
                        libMatch = false
                        break
                    }
                }
                if (libMatch) return true
            }
        }
        return false
    }

    /**
     * Scans the ZIP central directory of [apkFiles] for Pairip integrity protection markers.
     * Fails open (`false`) on unreadable or non-ZIP files so unrelated errors are handled by
     * [ApkIntegrityVerifier].
     */
    fun hasPairipProtection(apkFiles: Collection<File>): Boolean {
        apkFilesScannerForTest?.let { return it(apkFiles) }
        for (file in apkFiles) {
            if (!file.isFile || file.length() <= 0L) continue
            val matched = runCatching {
                ZipFile(file).use { zip ->
                    val entries = zip.entries()
                    var count = 0
                    while (entries.hasMoreElements() && count < MAX_SCAN_ENTRIES) {
                        count++
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && isPairipEntryName(entry.name)) {
                            return@use true
                        }
                    }
                    false
                }
            }.getOrDefault(false)
            if (matched) return true
        }
        return false
    }

    /**
     * Checks the currently installed base and split APKs of [packageName] for Pairip protection
     * before downloading or installing an update, using a bounded LRU cache keyed on package
     * version and APK paths.
     */
    fun isInstalledAppPairipProtected(context: Context, packageName: String): Boolean {
        val cleanPkg = packageName.trim()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) return false
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(cleanPkg, 0)
        }.getOrNull() ?: return false
        val appInfo = pkgInfo.applicationInfo ?: return false
        val sourceDir = appInfo.sourceDir.orEmpty()
        val splitDirs = appInfo.splitSourceDirs
        var splitHash = 0
        if (splitDirs != null) {
            for (path in splitDirs) {
                splitHash = 31 * splitHash + (path?.hashCode() ?: 0)
            }
        }
        val cacheKey = InstalledPairipCacheKey(
            packageName = cleanPkg,
            longVersionCode = pkgInfo.longVersionCode,
            lastUpdateTime = pkgInfo.lastUpdateTime,
            sourceDir = sourceDir,
            splitDirsHash = splitHash
        )
        synchronized(cacheLock) {
            installedPairipCache[cacheKey]?.let { return it }
        }

        val apkFiles = buildList {
            if (sourceDir.isNotBlank()) add(File(sourceDir))
            splitDirs?.forEach { path ->
                if (!path.isNullOrBlank()) add(File(path))
            }
        }
        val result = hasPairipProtection(apkFiles)
        synchronized(cacheLock) {
            installedPairipCache[cacheKey] = result
        }
        return result
    }

    /**
     * Returns `true` if [packageName] currently reports Google Play (`com.android.vending`) as its
     * installer/update owner or was originally recorded as a Play Store app in [prefs].
     */
    fun isPlayStoreOriginApp(context: Context, prefs: Prefs, packageName: String): Boolean =
        isPlayStoreOriginApp(
            context = context,
            prefs = prefs,
            packageName = packageName,
            sdkInt = Build.VERSION.SDK_INT
        )

    internal fun isPlayStoreOriginApp(
        context: Context,
        prefs: Prefs,
        packageName: String,
        sdkInt: Int = Build.VERSION.SDK_INT,
        installSourceProvider: ((String) -> InstallSourceSnapshot?)? = null
    ): Boolean {
        val cleanPkg = packageName.trim()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) return false

        val liveIsPlay = runCatching {
            if (sdkInt >= Build.VERSION_CODES.R) {
                val snapshot = if (installSourceProvider != null) {
                    installSourceProvider(cleanPkg)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val info = context.packageManager.getInstallSourceInfo(cleanPkg)
                    InstallSourceSnapshot(
                        installingPackageName = info.installingPackageName,
                        updateOwnerPackageName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            info.updateOwnerPackageName
                        } else {
                            null
                        },
                        initiatingPackageName = info.initiatingPackageName,
                        originatingPackageName = info.originatingPackageName
                    )
                } else {
                    null
                }
                snapshot != null && (
                    snapshot.installingPackageName == PLAY_STORE_PACKAGE ||
                        (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                            snapshot.updateOwnerPackageName == PLAY_STORE_PACKAGE) ||
                        snapshot.initiatingPackageName == PLAY_STORE_PACKAGE ||
                        snapshot.originatingPackageName == PLAY_STORE_PACKAGE
                    )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(cleanPkg) == PLAY_STORE_PACKAGE
            }
        }.getOrDefault(false)
        if (liveIsPlay) return true

        val persistedOrigin = runCatching {
            prefs.readOriginalInstallOriginsSafe()[cleanPkg]
        }.getOrNull()?.trim().orEmpty()
        return persistedOrigin.equals(InstallOrigin.PLAY_STORE.name, ignoreCase = true) ||
            persistedOrigin == PLAY_STORE_PACKAGE
    }
}
