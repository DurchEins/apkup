package com.apkup.util

import android.content.Context
import android.os.Build
import com.apkup.data.ui.InstallOrigin
import com.apkup.prefs.Prefs
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Detects Google Play Automatic Integrity Protection (Pairip / `libpairipcore.so`) in APK files
 * and identifies whether an installed app originates from Google Play Store (`com.android.vending`).
 *
 * Scanning only reads the ZIP central directory (zero decompression), taking ~1 ms per APK.
 */
object PlayIntegrityProtectionDetector {

    private const val PLAY_STORE_PACKAGE = "com.android.vending"
    private const val MAX_SCAN_ENTRIES = 8_192

    /**
     * Returns `true` when [entryName] matches Google Play Automatic Integrity Protection's
     * injected native library (`lib/<abi>/libpairipcore.so`) or Pairip asset directory.
     */
    fun isPairipEntryName(entryName: String): Boolean {
        val normalized = entryName
            .replace('\\', '/')
            .trimStart('/')
            .lowercase(Locale.ROOT)
        if (normalized.isEmpty()) return false
        return normalized == "libpairipcore.so" ||
            normalized.endsWith("/libpairipcore.so") ||
            normalized.startsWith("assets/pairip/")
    }

    /**
     * Scans the ZIP central directory of [apkFiles] for Pairip integrity protection markers.
     * Fails open (`false`) on unreadable or non-ZIP files so unrelated errors are handled by
     * [ApkIntegrityVerifier].
     */
    fun hasPairipProtection(apkFiles: Collection<File>): Boolean {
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
     * before downloading or installing an update.
     */
    fun isInstalledAppPairipProtected(context: Context, packageName: String): Boolean {
        val cleanPkg = packageName.trim()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) return false
        val appInfo = runCatching {
            context.packageManager.getApplicationInfo(cleanPkg, 0)
        }.getOrNull() ?: return false

        val apkFiles = buildList {
            appInfo.sourceDir?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
            appInfo.splitSourceDirs?.forEach { path ->
                if (!path.isNullOrBlank()) add(File(path))
            }
        }
        return hasPairipProtection(apkFiles)
    }

    /**
     * Returns `true` if [packageName] currently reports Google Play (`com.android.vending`) as its
     * installer/update owner or was originally recorded as a Play Store app in [prefs].
     */
    fun isPlayStoreOriginApp(context: Context, prefs: Prefs, packageName: String): Boolean {
        val cleanPkg = packageName.trim()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) return false

        val liveIsPlay = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = context.packageManager.getInstallSourceInfo(cleanPkg)
                info.installingPackageName == PLAY_STORE_PACKAGE ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        info.updateOwnerPackageName == PLAY_STORE_PACKAGE) ||
                    info.initiatingPackageName == PLAY_STORE_PACKAGE ||
                    info.originatingPackageName == PLAY_STORE_PACKAGE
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
