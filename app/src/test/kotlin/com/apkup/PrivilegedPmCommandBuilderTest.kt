package com.apkup

import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.InstallLog
import com.apkup.util.PrivilegedPmCommandBuilder
import com.apkup.util.SessionInstaller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class PrivilegedPmCommandBuilderTest {

    @Test
    fun userIdFromUidMapsPrimaryAndWorkProfilesDeterministically() {
        assertEquals(0, PrivilegedPmCommandBuilder.userIdFromUid(0))
        assertEquals(0, PrivilegedPmCommandBuilder.userIdFromUid(10_234))
        assertEquals(10, PrivilegedPmCommandBuilder.userIdFromUid(1_010_234))
        assertEquals(11, PrivilegedPmCommandBuilder.userIdFromUid(1_110_234))
        assertEquals(-1, PrivilegedPmCommandBuilder.userIdFromUid(-1))
    }

    @Test
    fun buildInstallCreateArgsIncludesUserSizeAndAllShizukuFlagsAcrossProfiles() {
        for (userId in listOf(0, 10, 11)) {
            val args = PrivilegedPmCommandBuilder.buildInstallCreateArgs(
                userId = userId,
                totalSizeBytes = 12_345_678L,
                installerPackageName = "com.android.vending",
                targetPackageName = "com.example.target",
                allowDowngrade = true,
                bypassLowTargetSdkBlock = true
            )

            assertEquals(
                listOf(
                    "pm",
                    "install-create",
                    "--user",
                    userId.toString(),
                    "-r",
                    "-d",
                    "--bypass-low-target-sdk-block",
                    "--pkg",
                    "com.example.target",
                    "-i",
                    "com.android.vending",
                    "-S",
                    "12345678"
                ),
                args
            )
            assertFalse("Must never use --user current", args.contains("current"))
        }
    }

    @Test
    fun buildInstallCreateArgsOmitsOptionalFlagsAndInvalidInstallerPackage() {
        val args = PrivilegedPmCommandBuilder.buildInstallCreateArgs(
            userId = 10,
            totalSizeBytes = 4096L,
            installerPackageName = "invalid;installer",
            targetPackageName = null,
            allowDowngrade = false,
            bypassLowTargetSdkBlock = false
        )

        assertEquals(
            listOf("pm", "install-create", "--user", "10", "-r", "-S", "4096"),
            args
        )
    }

    @Test
    fun buildUninstallArgsScopesToExplicitUserProfile() {
        for (userId in listOf(0, 10, 11)) {
            assertEquals(
                listOf("pm", "uninstall", "--user", userId.toString(), "com.example.app"),
                PrivilegedPmCommandBuilder.buildUninstallArgs("com.example.app", userId)
            )
            assertEquals(
                "pm uninstall --user $userId com.example.app",
                PrivilegedPmCommandBuilder.buildUninstallCommand("com.example.app", userId)
            )
        }
    }

    @Test
    fun builderRejectsNegativeUserIdsInvalidPackagesAndNonPositiveSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            PrivilegedPmCommandBuilder.buildInstallCreateArgs(
                userId = -1,
                totalSizeBytes = 100L,
                targetPackageName = "com.example.app"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrivilegedPmCommandBuilder.buildInstallCreateArgs(
                userId = 0,
                totalSizeBytes = 0L,
                targetPackageName = "com.example.app"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrivilegedPmCommandBuilder.buildInstallCreateArgs(
                userId = 10,
                totalSizeBytes = 100L,
                targetPackageName = "com.evil;rm -rf /"
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrivilegedPmCommandBuilder.buildUninstallArgs("com.example.app", -5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PrivilegedPmCommandBuilder.buildUninstallArgs("singleword", 10)
        }
    }

    @Test
    fun sessionInstallerBuildsShizukuInstallCreateArgsWithUserIdProviderAndTotalBytes() {
        for (userId in listOf(0, 10, 11)) {
            val installer = SessionInstaller(
                context = null,
                installLog = InstallLog(),
                prefs = Prefs(InMemoryPrefsBackend()),
                userIdProvider = { userId }
            )
            try {
                val args = installer.buildShizukuInstallCreateArgs(
                    packageName = "com.example.shizukuapp",
                    totalBytes = 98_765L,
                    installerPackageName = "org.fdroid.fdroid",
                    allowDowngrade = true,
                    bypassLowTargetSdkBlock = true
                )
                assertEquals(
                    listOf(
                        "pm",
                        "install-create",
                        "--user",
                        userId.toString(),
                        "-r",
                        "-d",
                        "--bypass-low-target-sdk-block",
                        "--pkg",
                        "com.example.shizukuapp",
                        "-i",
                        "org.fdroid.fdroid",
                        "-S",
                        "98765"
                    ),
                    args.toList()
                )
            } finally {
                installer.close()
            }
        }
    }

    @Test
    fun sessionInstallerRejectsNegativeUserIdAndInvalidPackageInShizukuArgsBuilder() {
        val negativeUserInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = Prefs(InMemoryPrefsBackend()),
            userIdProvider = { -2 }
        )
        try {
            assertThrows(IllegalArgumentException::class.java) {
                negativeUserInstaller.buildShizukuInstallCreateArgs(
                    packageName = "com.example.shizukuapp",
                    totalBytes = 1024L,
                    installerPackageName = "com.apkup.debug"
                )
            }
        } finally {
            negativeUserInstaller.close()
        }

        val validUserInstaller = SessionInstaller(
            context = null,
            installLog = InstallLog(),
            prefs = Prefs(InMemoryPrefsBackend()),
            userIdProvider = { 10 }
        )
        try {
            assertThrows(IllegalArgumentException::class.java) {
                validUserInstaller.buildShizukuInstallCreateArgs(
                    packageName = "bad;pkg",
                    totalBytes = 1024L,
                    installerPackageName = "com.apkup.debug"
                )
            }
        } finally {
            validUserInstaller.close()
        }
    }
}
