package com.apkup.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.apkup.R
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.ShizukuSetupStatus
import com.apkup.data.ui.SourcePriorityKeys
import com.apkup.data.ui.UpdateWindowMode
import com.apkup.ui.screen.AutomationAndInstallBottomSheet
import com.apkup.ui.screen.CopyableFingerprintPill
import com.apkup.ui.screen.SettingsAgentAutomationContent
import com.apkup.ui.screen.UpdateDetailsSheetContent
import com.apkup.ui.theme.AppTheme
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose semantics verification for the four TalkBack control semantics fixes:
 * 1. Background update time window switch contentDescription + preserved config row click.
 * 2. Update detail pin-source switch using ToggleableState instead of Selected.
 * 3. Agent automation permission copy surface with Role.Button, verb action label, and polite live region.
 * 4. Fingerprint copy pill with Role.Button, verb action label, and polite live region.
 */
@RunWith(AndroidJUnit4::class)
class ControlSemanticsAccessibilityTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun hasOnClickLabel(expectedLabel: String): SemanticsMatcher =
        SemanticsMatcher("OnClick action label == '$expectedLabel'") { node ->
            node.config.getOrNull(SemanticsActions.OnClick)?.label == expectedLabel
        }

    private fun hasRole(expectedRole: Role): SemanticsMatcher =
        SemanticsMatcher.expectValue(SemanticsProperties.Role, expectedRole)

    private fun hasNoSelectedProperty(): SemanticsMatcher =
        SemanticsMatcher("Does not define SemanticsProperties.Selected") { node ->
            SemanticsProperties.Selected !in node.config
        }

    @Test
    fun updateWindowSwitch_exposesLocalizedContentDescriptionAndPreservesConfigClick() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val updateWindowTitle = context.getString(R.string.settings_update_window_title)
        var configOpened = false

        composeTestRule.setContent {
            var windowEnabled by remember { mutableStateOf(false) }
            AppTheme(darkTheme = false) {
                AutomationAndInstallBottomSheet(
                    selectedTabIndex = 0,
                    onSelectTabIndex = {},
                    bgChecksEnabled = true,
                    intervalHours = 12,
                    windowEnabled = windowEnabled,
                    windowMode = UpdateWindowMode.ALLOW_ONLY,
                    windowStartMinutes = 120,
                    windowEndMinutes = 360,
                    downloadWifiOnly = true,
                    bgCheckWifiOnly = true,
                    downloadChargingOnly = false,
                    useShizuku = false,
                    shizukuStatus = ShizukuSetupStatus(),
                    useRoot = false,
                    rootAvailable = false,
                    autoInstallEnabled = false,
                    autoInstallWifiOnly = true,
                    autoInstallChargingOnly = false,
                    onApplyPreset = {},
                    onToggleBackgroundChecks = {},
                    onSelectIntervalHours = {},
                    onToggleWindowEnabled = { windowEnabled = it },
                    onOpenWindowConfig = { configOpened = true },
                    onDownloadWifiOnlyChanged = {},
                    onBgCheckWifiOnlyChanged = {},
                    onDownloadChargingOnlyChanged = {},
                    onSelectInstallMethod = {},
                    onOpenShizukuSetup = {},
                    onOpenRootSetup = {},
                    onAutoInstallChanged = {},
                    onAutoInstallWifiOnlyChanged = {},
                    onAutoInstallChargingOnlyChanged = {},
                    onDismiss = {}
                )
            }
        }

        val switchMatcher = hasContentDescription(updateWindowTitle) and hasRole(Role.Switch) and isToggleable()
        composeTestRule.onNode(switchMatcher).assertIsOff()
        composeTestRule.onNode(switchMatcher).performClick()
        composeTestRule.onNode(switchMatcher).assertIsOn()

        assertFalse("Toggling the switch must not open window config", configOpened)
        composeTestRule.onNodeWithText(updateWindowTitle).performClick()
        assertTrue("Clicking the update window label row must open window config", configOpened)
    }

    @Test
    fun pinSourceSurface_exposesSwitchRoleAndToggleableStateWithoutSelected() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sampleUpdate = AppUpdate(
            name = "ApkUp Sample",
            packageName = "com.example.sample",
            version = "2.0.0",
            oldVersion = "1.0.0",
            versionCode = 200L,
            oldVersionCode = 100L,
            source = GitHubSource
        )
        val sourceKey = SourcePriorityKeys.fromSource(GitHubSource)
        val unpinnedDesc = context.getString(R.string.pin_source_menu_action)
        val pinnedDesc = context.getString(R.string.pin_source_menu_pinned, "GitHub")

        composeTestRule.setContent {
            var pinnedKey by remember { mutableStateOf<String?>(null) }
            AppTheme(darkTheme = false) {
                UpdateDetailsSheetContent(
                    appName = sampleUpdate.name,
                    packageName = sampleUpdate.packageName,
                    installedVersion = sampleUpdate.oldVersion,
                    availableVersion = sampleUpdate.version,
                    isWatchedApp = false,
                    hasMissingHash = false,
                    showSignatureWarning = false,
                    originText = "GitHub",
                    sourceVariants = listOf(sampleUpdate),
                    selectedSourceIndex = 0,
                    onSelectSourceIndex = {},
                    pinnedSourceKey = pinnedKey,
                    onTogglePinSource = { pinnedKey = it },
                    activeVariant = sampleUpdate,
                    whatsNew = "",
                    isUpdateBusy = false,
                    effInstalling = false,
                    effQueued = false,
                    isSaveOnlyTask = false,
                    isResolvingLink = false,
                    effProgress = 0L,
                    effTotal = 0L,
                    isVariantCachedReady = false,
                    canUninstall = false,
                    isWideScreen = false,
                    isAccessibleUi = false,
                    isHighContrast = false,
                    onOpenSignatureWiki = {},
                    onInstallVariant = {},
                    onSaveApkVariant = {},
                    onIgnoreVersion = {},
                    onIgnoreAppPermanently = {},
                    onSnoozeUpdate = { _, _ -> },
                    onUninstallApp = {},
                    onDismiss = {},
                    iconContent = { Box(Modifier.size(40.dp)) }
                )
            }
        }

        val unpinnedNode = composeTestRule.onNode(hasContentDescription(unpinnedDesc))
        unpinnedNode
            .assert(hasRole(Role.Switch))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(hasNoSelectedProperty())

        unpinnedNode.performClick()

        val pinnedNode = composeTestRule.onNode(hasContentDescription(pinnedDesc))
        pinnedNode
            .assert(hasRole(Role.Switch))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(hasNoSelectedProperty())
        assertTrue(sourceKey.isNotBlank())
    }

    @Test
    fun agentAutomationPermissionCopySurface_exposesButtonRoleVerbActionAndPoliteLiveRegion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val permissionName = "com.apkup.permission.AUTOMATION"
        val copyActionLabel = context.getString(R.string.settings_agent_automation_permission_copy_action)
        val copiedStateDesc = context.getString(R.string.settings_agent_automation_permission_copied, permissionName)
        var copyTriggered = false

        composeTestRule.setContent {
            AppTheme(darkTheme = false) {
                SettingsAgentAutomationContent(
                    masterEnabled = true,
                    broadcastAutomationEnabled = true,
                    readCheckEnabled = false,
                    interactiveAskEnabled = false,
                    installOnCommandEnabled = false,
                    permissionName = permissionName,
                    onMasterChanged = {},
                    onBroadcastAutomationChanged = {},
                    onReadCheckChanged = {},
                    onInteractiveAskChanged = {},
                    onInstallOnCommandChanged = {},
                    onCopyPermission = { copyTriggered = true }
                )
            }
        }

        val copyNode = composeTestRule.onNode(hasOnClickLabel(copyActionLabel))
        copyNode.assert(hasRole(Role.Button))
        copyNode.performClick()

        assertTrue("Expected onCopyPermission callback to run", copyTriggered)
        copyNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, copiedStateDesc))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun copyableFingerprintPill_exposesButtonRoleVerbActionAndPoliteLiveRegion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val copyActionLabel = context.getString(R.string.apps_fingerprint_copy_action)
        val copiedStateDesc = context.getString(R.string.apps_fingerprint_copied)

        composeTestRule.setContent {
            AppTheme(darkTheme = false, accessibleUi = true) {
                CopyableFingerprintPill(
                    fingerprint = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"
                )
            }
        }

        val pillNode = composeTestRule.onNode(hasOnClickLabel(copyActionLabel))
        pillNode.assert(hasRole(Role.Button))
        pillNode.performClick()

        pillNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, copiedStateDesc))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }
}
