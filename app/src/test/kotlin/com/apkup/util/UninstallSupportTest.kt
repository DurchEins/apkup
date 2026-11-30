package com.apkup.util

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UninstallSupportTest {

	@Test
	fun `isUninstallableAppFlags allows regular third-party user apps`() {
		assertTrue(
			isUninstallableAppFlags(
				packageName = "org.thoughtcrime.securesms",
				selfPackageName = "com.apkup",
				applicationFlags = 0
			)
		)
	}

	@Test
	fun `isUninstallableAppFlags blocks system apps`() {
		assertFalse(
			isUninstallableAppFlags(
				packageName = "com.android.vending",
				selfPackageName = "com.apkup",
				applicationFlags = ApplicationInfo.FLAG_SYSTEM
			)
		)
	}

	@Test
	fun `isUninstallableAppFlags blocks self package and debug self package`() {
		assertFalse(
			isUninstallableAppFlags(
				packageName = "com.apkup",
				selfPackageName = "com.apkup",
				applicationFlags = 0
			)
		)
		assertFalse(
			isUninstallableAppFlags(
				packageName = "com.apkup.debug",
				selfPackageName = "com.apkup.debug",
				applicationFlags = 0
			)
		)
	}

	@Test
	fun `isUninstallableAppFlags rejects malformed package names`() {
		assertFalse(
			isUninstallableAppFlags(
				packageName = "not a package!",
				selfPackageName = "com.apkup",
				applicationFlags = 0
			)
		)
		assertFalse(
			isUninstallableAppFlags(
				packageName = "",
				selfPackageName = "com.apkup",
				applicationFlags = 0
			)
		)
	}
}
