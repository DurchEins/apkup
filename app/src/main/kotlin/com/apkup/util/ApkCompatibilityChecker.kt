package com.apkup.util

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.apkup.data.ui.InstallFailureReason
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

data class ApkCompatibilityResult(
    val isCompatible: Boolean,
    val failureReason: FailureReason? = null,
    val requiredMinSdk: Int = 0,
    val targetSdk: Int = 0,
    val apkAbis: Set<String> = emptySet(),
    val deviceAbis: List<String> = emptyList(),
    val needsLowTargetSdkBypass: Boolean = false
) {
    enum class FailureReason {
        MIN_SDK_TOO_HIGH,
        NO_MATCHING_ABI,
        UNREADABLE_ARCHIVE
    }
}

data class StandardInstallerTargetSdkBlock(
    val targetSdk: Int,
    val minimumTargetSdk: Int,
    val deviceSdkInt: Int,
    val failureReason: InstallFailureReason = InstallFailureReason.LOW_TARGET_SDK_BLOCKED
)

internal data class ApkSdkMetadata(
    val minSdkVersion: Int,
    val targetSdkVersion: Int
)

object ApkCompatibilityChecker {

    internal const val MAX_ZIP_ENTRIES = 65_536

    /**
     * Evaluates compatibility given extracted `minSdk`, `targetSdk`, and the set of native ABIs
     * (`lib/<abi>/...`) bundled across the base + split APKs.
     */
    fun evaluate(
        minSdkVersion: Int,
        targetSdkVersion: Int,
        bundledAbis: Set<String>,
        deviceSdkInt: Int = Build.VERSION.SDK_INT,
        deviceSupportedAbis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty()
    ): ApkCompatibilityResult {
        if (minSdkVersion <= 0 || targetSdkVersion <= 0) {
            return ApkCompatibilityResult(
                isCompatible = false,
                failureReason = ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE,
                requiredMinSdk = minSdkVersion,
                targetSdk = targetSdkVersion,
                apkAbis = bundledAbis,
                deviceAbis = deviceSupportedAbis
            )
        }

        if (minSdkVersion > deviceSdkInt) {
            return ApkCompatibilityResult(
                isCompatible = false,
                failureReason = ApkCompatibilityResult.FailureReason.MIN_SDK_TOO_HIGH,
                requiredMinSdk = minSdkVersion,
                targetSdk = targetSdkVersion,
                apkAbis = bundledAbis,
                deviceAbis = deviceSupportedAbis
            )
        }

        val cleanBundled = bundledAbis.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val cleanDevice = deviceSupportedAbis.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanBundled.isNotEmpty() && cleanDevice.isNotEmpty()) {
            val hasOverlap = cleanBundled.any { abi ->
                cleanDevice.any { devAbi -> devAbi.equals(abi, ignoreCase = true) }
            }
            if (!hasOverlap) {
                return ApkCompatibilityResult(
                    isCompatible = false,
                    failureReason = ApkCompatibilityResult.FailureReason.NO_MATCHING_ABI,
                    requiredMinSdk = minSdkVersion,
                    targetSdk = targetSdkVersion,
                    apkAbis = cleanBundled,
                    deviceAbis = cleanDevice
                )
            }
        }

        val lowTargetBypass = isLowTargetSdkBlockedByOs(targetSdkVersion, deviceSdkInt)
        return ApkCompatibilityResult(
            isCompatible = true,
            requiredMinSdk = minSdkVersion,
            targetSdk = targetSdkVersion,
            apkAbis = cleanBundled,
            deviceAbis = cleanDevice,
            needsLowTargetSdkBypass = lowTargetBypass
        )
    }

    /**
     * Returns the minimum `targetSdk` allowed by the standard Android `PackageInstaller` on
     * [deviceSdkInt], or `null` when the OS does not enforce a minimum `targetSdk` block.
     */
    fun minimumStandardTargetSdkForDevice(deviceSdkInt: Int): Int? = when {
        deviceSdkInt >= 35 -> Build.VERSION_CODES.N // Android 15+ enforces targetSdk >= 24
        deviceSdkInt == Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> Build.VERSION_CODES.M // Android 14 enforces targetSdk >= 23
        else -> null
    }

    /**
     * Evaluates whether standard (non-privileged) `PackageInstaller` will reject an APK due to an
     * outdated `targetSdk` on Android 14+ (`INSTALL_FAILED_DEPRECATED_SDK_VERSION`).
     *
     * Returns `null` when allowed or when a privileged installer (Shizuku / Root) handles the
     * `--bypass-low-target-sdk-block` flag.
     */
    fun evaluateStandardInstallerTargetSdkBlock(
        targetSdk: Int,
        deviceSdkInt: Int = Build.VERSION.SDK_INT,
        usingPrivilegedBypassInstaller: Boolean = false
    ): StandardInstallerTargetSdkBlock? {
        if (usingPrivilegedBypassInstaller || targetSdk <= 0) return null
        val minimumTargetSdk = minimumStandardTargetSdkForDevice(deviceSdkInt) ?: return null
        if (targetSdk >= minimumTargetSdk) return null
        return StandardInstallerTargetSdkBlock(
            targetSdk = targetSdk,
            minimumTargetSdk = minimumTargetSdk,
            deviceSdkInt = deviceSdkInt,
            failureReason = InstallFailureReason.LOW_TARGET_SDK_BLOCKED
        )
    }

    fun isLowTargetSdkBlockedByOs(targetSdkVersion: Int, deviceSdkInt: Int): Boolean {
        return evaluateStandardInstallerTargetSdkBlock(
            targetSdk = targetSdkVersion,
            deviceSdkInt = deviceSdkInt,
            usingPrivilegedBypassInstaller = false
        ) != null
    }

    internal fun selectBaseApkFile(apkFiles: List<File>): File? {
        if (apkFiles.isEmpty()) return null
        return apkFiles.firstOrNull { it.name.equals("base.apk", ignoreCase = true) }
            ?: apkFiles.firstOrNull { file ->
                runCatching { BinaryAndroidManifestParser.parseFromApkFile(file).isBase }.getOrDefault(false)
            }
            ?: apkFiles.maxByOrNull { it.length() }
            ?: apkFiles.first()
    }

    internal fun extractBaseTargetSdk(context: Context, apkFiles: List<File>): Int {
        val baseApk = selectBaseApkFile(apkFiles) ?: return 0
        val pkgInfo: PackageInfo? = runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(baseApk.absolutePath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(baseApk.absolutePath, 0)
            }
        }.getOrNull()
        return pkgInfo?.applicationInfo?.targetSdkVersion ?: 0
    }

    private fun readArchiveSdkMetadata(context: Context, baseApk: File): ApkSdkMetadata? {
        val pkgInfo: PackageInfo? = runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(baseApk.absolutePath, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(baseApk.absolutePath, 0)
            }
        }.getOrNull()
        val appInfo = pkgInfo?.applicationInfo ?: return null
        return ApkSdkMetadata(
            minSdkVersion = appInfo.minSdkVersion,
            targetSdkVersion = appInfo.targetSdkVersion
        )
    }

    /**
     * Inspects a single `.apk` file or a directory of split `.apk` files before installation.
     */
    fun checkStagedTarget(
        context: Context,
        target: File,
        deviceSdkInt: Int = Build.VERSION.SDK_INT,
        deviceSupportedAbis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty()
    ): ApkCompatibilityResult {
        val isAndroidRuntime = Build.FINGERPRINT != null
        val pm: PackageManager? = runCatching { context.packageManager }.getOrNull()
        if (!isAndroidRuntime && pm == null) {
            val effectiveDeviceSdk = deviceSdkInt.takeIf { it > 0 } ?: 35
            return checkStagedTarget(
                target = target,
                deviceSdkInt = effectiveDeviceSdk,
                deviceSupportedAbis = deviceSupportedAbis,
                readSdkMetadata = { baseApk ->
                    val hasManifest = runCatching {
                        ZipFile(baseApk).use { zip -> zip.getEntry("AndroidManifest.xml") != null }
                    }.getOrDefault(false)
                    if (hasManifest) {
                        ApkSdkMetadata(minSdkVersion = 1, targetSdkVersion = effectiveDeviceSdk)
                    } else {
                        null
                    }
                }
            )
        }
        return checkStagedTarget(
            target = target,
            deviceSdkInt = deviceSdkInt,
            deviceSupportedAbis = deviceSupportedAbis,
            readSdkMetadata = { baseApk -> readArchiveSdkMetadata(context, baseApk) }
        )
    }

    internal fun checkStagedTarget(
        target: File,
        deviceSdkInt: Int = Build.VERSION.SDK_INT,
        deviceSupportedAbis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty(),
        readSdkMetadata: (File) -> ApkSdkMetadata?
    ): ApkCompatibilityResult {
        val apkFiles = if (target.isDirectory) {
            target.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) }?.toList().orEmpty()
        } else if (target.isFile && target.name.endsWith(".apk", ignoreCase = true)) {
            listOf(target)
        } else {
            emptyList()
        }
        if (apkFiles.isEmpty()) {
            return ApkCompatibilityResult(
                isCompatible = false,
                failureReason = ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE,
                deviceAbis = deviceSupportedAbis
            )
        }

        val baseApk = selectBaseApkFile(apkFiles)
            ?: return ApkCompatibilityResult(
                isCompatible = false,
                failureReason = ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE,
                deviceAbis = deviceSupportedAbis
            )

        val sdkMetadata = readSdkMetadata(baseApk)
            ?: return ApkCompatibilityResult(
                isCompatible = false,
                failureReason = ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE,
                deviceAbis = deviceSupportedAbis
            )

        val bundledAbis = extractBundledAbis(apkFiles)
            ?: return ApkCompatibilityResult(
                isCompatible = false,
                failureReason = ApkCompatibilityResult.FailureReason.UNREADABLE_ARCHIVE,
                requiredMinSdk = sdkMetadata.minSdkVersion,
                targetSdk = sdkMetadata.targetSdkVersion,
                deviceAbis = deviceSupportedAbis
            )

        return evaluate(
            minSdkVersion = sdkMetadata.minSdkVersion,
            targetSdkVersion = sdkMetadata.targetSdkVersion,
            bundledAbis = bundledAbis,
            deviceSdkInt = deviceSdkInt,
            deviceSupportedAbis = deviceSupportedAbis
        )
    }

    internal fun extractBundledAbis(
        apkFiles: List<File>,
        maxEntriesPerApk: Int = MAX_ZIP_ENTRIES
    ): Set<String>? {
        val abis = LinkedHashSet<String>()
        for (file in apkFiles) {
            if (!file.isFile) return null
            try {
                ZipFile(file).use { zip ->
                    var entryCount = 0
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        entryCount++
                        if (entryCount > maxEntriesPerApk) {
                            return null
                        }
                        val name = entries.nextElement().name
                        if (name.startsWith("lib/") && name.endsWith(".so", ignoreCase = true)) {
                            val parts = name.split('/')
                            if (parts.size >= 3 && parts[1].isNotBlank()) {
                                abis.add(parts[1])
                            }
                        }
                    }
                }
            } catch (_: ZipException) {
                return null
            } catch (_: IOException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }
        }
        return abis
    }
}
