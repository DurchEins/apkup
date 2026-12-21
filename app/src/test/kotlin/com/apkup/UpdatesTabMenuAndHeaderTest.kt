package com.apkup

import com.apkup.ui.screen.UpdateCardMenuActionSpec
import com.apkup.ui.screen.UpdateCardMenuActionType
import com.apkup.ui.screen.buildUpdateCardMenuActions
import com.apkup.ui.screen.resolveErrorBannerTargetPage
import com.apkup.ui.screen.shouldShowUpdatesHeroSubline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTabMenuAndHeaderTest {

	@Test
	fun shouldShowUpdatesHeroSubline_onlyWhenNoInstallableUpdatesExist() {
		assertFalse(shouldShowUpdatesHeroSubline(hasInstallable = true))
		assertTrue(shouldShowUpdatesHeroSubline(hasInstallable = false))
	}

	@Test
	fun buildUpdateCardMenuActions_installedAppWithLauncherAndExternalSource_includesAllActionsEnabled() {
		val actions = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = true,
			canUninstall = true,
			isBusy = false
		)

		assertEquals(
			listOf(
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.SELECT, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.OPEN_APP, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.APP_INFO, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.LINK_REPO, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.IGNORE_VERSION, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.IGNORE_APP, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.UNINSTALL, enabled = true, isDestructive = true)
			),
			actions
		)
	}

	@Test
	fun buildUpdateCardMenuActions_installedAppWithoutLauncher_omitsOpenApp() {
		val actions = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = false,
			hasExternalSourceLink = true,
			canUninstall = true,
			isBusy = false
		)

		assertFalse(actions.any { it.type == UpdateCardMenuActionType.OPEN_APP })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.APP_INFO })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.LINK_REPO })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.IGNORE_VERSION })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.IGNORE_APP })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.UNINSTALL })
	}

	@Test
	fun buildUpdateCardMenuActions_busyState_disablesMutationAndDestructiveActionsOnly() {
		val actions = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = true,
			canUninstall = true,
			isBusy = true
		)

		val byType = actions.associateBy { it.type }
		assertTrue(byType.getValue(UpdateCardMenuActionType.OPEN_APP).enabled)
		assertTrue(byType.getValue(UpdateCardMenuActionType.APP_INFO).enabled)
		assertTrue(byType.getValue(UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE).enabled)
		assertTrue(byType.getValue(UpdateCardMenuActionType.LINK_REPO).enabled)

		assertFalse(byType.getValue(UpdateCardMenuActionType.IGNORE_VERSION).enabled)
		assertFalse(byType.getValue(UpdateCardMenuActionType.IGNORE_APP).enabled)
		assertFalse(byType.getValue(UpdateCardMenuActionType.UNINSTALL).enabled)
		assertTrue(byType.getValue(UpdateCardMenuActionType.UNINSTALL).isDestructive)
	}

	@Test
	fun buildUpdateCardMenuActions_watchedApp_omitsInstalledOnlyActions() {
		val actions = buildUpdateCardMenuActions(
			isWatchedApp = true,
			hasLauncherIntent = true,
			hasExternalSourceLink = true,
			canUninstall = true,
			isBusy = false
		)

		assertEquals(
			listOf(
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.SELECT, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.LINK_REPO, enabled = true),
				UpdateCardMenuActionSpec(UpdateCardMenuActionType.IGNORE_VERSION, enabled = true)
			),
			actions
		)
	}

	@Test
	fun buildUpdateCardMenuActions_withoutExternalSourceLink_omitsOpenExternalSource() {
		val actions = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = false,
			canUninstall = true,
			isBusy = false
		)

		assertFalse(actions.any { it.type == UpdateCardMenuActionType.OPEN_EXTERNAL_SOURCE })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.LINK_REPO })
	}

	@Test
	fun buildUpdateCardMenuActions_cannotUninstall_omitsUninstall() {
		val actions = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = false,
			canUninstall = false,
			isBusy = false
		)

		assertFalse(actions.any { it.type == UpdateCardMenuActionType.UNINSTALL })
		assertTrue(actions.any { it.type == UpdateCardMenuActionType.IGNORE_APP })
	}

	@Test
	fun buildUpdateCardMenuActions_selectActionOnlyWhenSelectableAndNotInSelectionMode() {
		val selectableOutsideMode = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = false,
			canUninstall = false,
			isBusy = false,
			isSelectable = true,
			isSelectionMode = false
		)
		assertEquals(UpdateCardMenuActionType.SELECT, selectableOutsideMode.first().type)
		assertTrue(selectableOutsideMode.first().enabled)

		val notSelectable = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = false,
			canUninstall = false,
			isBusy = false,
			isSelectable = false,
			isSelectionMode = false
		)
		assertFalse(notSelectable.any { it.type == UpdateCardMenuActionType.SELECT })

		val inSelectionMode = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = false,
			canUninstall = false,
			isBusy = false,
			isSelectable = true,
			isSelectionMode = true
		)
		assertFalse(inSelectionMode.any { it.type == UpdateCardMenuActionType.SELECT })

		val busyDefaultNotSelectable = buildUpdateCardMenuActions(
			isWatchedApp = false,
			hasLauncherIntent = true,
			hasExternalSourceLink = false,
			canUninstall = false,
			isBusy = true
		)
		assertFalse(busyDefaultNotSelectable.any { it.type == UpdateCardMenuActionType.SELECT })
	}

	@Test
	fun resolveErrorBannerTargetPage_respectsBoundsAcrossPages() {
		assertNull(resolveErrorBannerTargetPage(currentPage = 0, delta = -1, pageCount = 3))
		assertEquals(1, resolveErrorBannerTargetPage(currentPage = 0, delta = 1, pageCount = 3))
		assertEquals(0, resolveErrorBannerTargetPage(currentPage = 1, delta = -1, pageCount = 3))
		assertEquals(2, resolveErrorBannerTargetPage(currentPage = 1, delta = 1, pageCount = 3))
		assertEquals(1, resolveErrorBannerTargetPage(currentPage = 2, delta = -1, pageCount = 3))
		assertNull(resolveErrorBannerTargetPage(currentPage = 2, delta = 1, pageCount = 3))
		assertNull(resolveErrorBannerTargetPage(currentPage = 0, delta = 1, pageCount = 1))
		assertNull(resolveErrorBannerTargetPage(currentPage = 0, delta = 1, pageCount = 0))
	}
}
