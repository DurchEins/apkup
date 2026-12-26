package com.apkup.util

import android.os.Process

/**
 * Shared command builder for privileged Android `pm` invocations (Shizuku and Root).
 *
 * Always scopes `pm install-create` and `pm uninstall` to an explicit numeric user profile ID
 * (`--user <userId>`) derived from `Process.myUid() / 100_000` (never `--user current`, which
 * resolves to user 0 inside a Work Profile / Private Space), and always passes `-S <totalBytes>`
 * to `pm install-create`.
 */
internal object PrivilegedPmCommandBuilder {
    const val PER_USER_RANGE = 100_000

    fun userIdFromUid(uid: Int): Int {
        if (uid < 0) return uid
        return uid / PER_USER_RANGE
    }

    fun currentProcessUserId(): Int = userIdFromUid(Process.myUid())

    fun requireValidUserId(userId: Int): Int {
        require(userId >= 0) { "Invalid Android userId: $userId" }
        return userId
    }

    fun buildInstallCreateArgs(
        userId: Int,
        totalSizeBytes: Long,
        installerPackageName: String? = null,
        targetPackageName: String? = null,
        allowDowngrade: Boolean = false,
        bypassLowTargetSdkBlock: Boolean = false
    ): List<String> {
        val validatedUserId = requireValidUserId(userId)
        require(totalSizeBytes > 0L) { "Invalid APK totalSizeBytes: $totalSizeBytes" }
        if (targetPackageName != null) {
            require(ApkIntegrityVerifier.isValidPackageName(targetPackageName)) {
                "Invalid target package name: '$targetPackageName'"
            }
        }
        return buildList {
            add("pm")
            add("install-create")
            add("--user")
            add(validatedUserId.toString())
            add("-r")
            if (allowDowngrade) {
                add("-d")
            }
            if (bypassLowTargetSdkBlock) {
                add("--bypass-low-target-sdk-block")
            }
            if (targetPackageName != null) {
                add("--pkg")
                add(targetPackageName)
            }
            if (ApkIntegrityVerifier.isValidPackageName(installerPackageName)) {
                add("-i")
                add(installerPackageName!!)
            }
            add("-S")
            add(totalSizeBytes.toString())
        }
    }

    fun buildInstallCreateCommand(
        userId: Int,
        totalSizeBytes: Long,
        installerPackageName: String? = null,
        targetPackageName: String? = null,
        allowDowngrade: Boolean = false,
        bypassLowTargetSdkBlock: Boolean = false
    ): String = buildInstallCreateArgs(
        userId = userId,
        totalSizeBytes = totalSizeBytes,
        installerPackageName = installerPackageName,
        targetPackageName = targetPackageName,
        allowDowngrade = allowDowngrade,
        bypassLowTargetSdkBlock = bypassLowTargetSdkBlock
    ).joinToString(" ")

    fun buildUninstallArgs(
        packageName: String,
        userId: Int
    ): List<String> {
        val validatedUserId = requireValidUserId(userId)
        require(ApkIntegrityVerifier.isValidPackageName(packageName)) {
            "Invalid target package name: '$packageName'"
        }
        return listOf("pm", "uninstall", "--user", validatedUserId.toString(), packageName)
    }

    fun buildUninstallCommand(
        packageName: String,
        userId: Int
    ): String = buildUninstallArgs(
        packageName = packageName,
        userId = userId
    ).joinToString(" ")
}
