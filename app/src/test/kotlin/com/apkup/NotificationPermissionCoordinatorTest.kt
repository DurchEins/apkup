package com.apkup

import android.os.Build
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.ui.component.NotificationPermissionAction
import com.apkup.ui.component.NotificationPermissionSessionState
import com.apkup.ui.component.NotificationPermissionStateMachine
import com.apkup.ui.component.NotificationPermissionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationPermissionCoordinatorTest {

    @Before
    fun setUp() {
        NotificationPermissionSessionState.resetForTests()
    }

    @Test
    fun `first request on Android 13+ launches runtime dialog and persists flag`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            areNotificationsEnabledProvider = { false },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { false }
        )

        assertEquals(NotificationPermissionStatus.NOT_REQUESTED, machine.evaluateStatus())
        assertFalse(prefs.hasRequestedNotificationPermission.get())

        val action = machine.decideRequestAction()
        assertEquals(NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG, action)
        assertTrue(prefs.hasRequestedNotificationPermission.get())
    }

    @Test
    fun `denial with rationale stays askable and launches runtime dialog again`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        var notificationsEnabled = false
        var showRationale = false

        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            areNotificationsEnabledProvider = { notificationsEnabled },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { showRationale }
        )

        // First request
        assertEquals(NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG, machine.decideRequestAction())
        assertTrue(prefs.hasRequestedNotificationPermission.get())

        // User denies once -> Android sets shouldShowRequestPermissionRationale = true
        showRationale = true
        val afterFirstDeny = machine.onPermissionResult(granted = false)
        assertEquals(NotificationPermissionStatus.DENIED_CAN_ASK_AGAIN, afterFirstDeny)
        assertEquals(NotificationPermissionStatus.DENIED_CAN_ASK_AGAIN, machine.evaluateStatus())

        // Second request still launches runtime dialog
        assertEquals(NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG, machine.decideRequestAction())
    }

    @Test
    fun `permanent denial opens settings fallback instead of runtime dialog`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        var notificationsEnabled = false
        var showRationale = false

        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            areNotificationsEnabledProvider = { notificationsEnabled },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { showRationale }
        )

        // First request
        assertEquals(NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG, machine.decideRequestAction())

        // System denies without rationale (permanently denied)
        showRationale = false
        val afterDeny = machine.onPermissionResult(granted = false)
        assertEquals(NotificationPermissionStatus.PERMANENTLY_DENIED, afterDeny)
        assertEquals(NotificationPermissionStatus.PERMANENTLY_DENIED, machine.evaluateStatus())

        // Subsequent request triggers settings fallback instead of silent no-op dialog
        assertEquals(NotificationPermissionAction.OPEN_SETTINGS_FALLBACK, machine.decideRequestAction())

        // User enables notifications in system settings and returns (ON_RESUME refresh)
        notificationsEnabled = true
        assertEquals(NotificationPermissionStatus.GRANTED, machine.evaluateStatus())
        assertEquals(NotificationPermissionAction.NO_OP, machine.decideRequestAction())
    }

    @Test
    fun `granted permission evaluates to GRANTED and request is a no-op`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            areNotificationsEnabledProvider = { true },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { false }
        )

        assertEquals(NotificationPermissionStatus.GRANTED, machine.evaluateStatus())
        assertEquals(NotificationPermissionAction.NO_OP, machine.decideRequestAction())
        assertFalse(prefs.hasRequestedNotificationPermission.get())
    }

    @Test
    fun `permission granted callback transitions directly to GRANTED`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        var notificationsEnabled = false
        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            areNotificationsEnabledProvider = { notificationsEnabled },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { false }
        )

        assertEquals(NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG, machine.decideRequestAction())
        notificationsEnabled = true
        assertEquals(NotificationPermissionStatus.GRANTED, machine.onPermissionResult(granted = true))
        assertEquals(NotificationPermissionStatus.GRANTED, machine.evaluateStatus())
    }

    @Test
    fun `Android 12 and below never triggers runtime permission request or persists flag`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.S_V2,
            areNotificationsEnabledProvider = { false },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { false }
        )

        assertEquals(NotificationPermissionStatus.NOT_REQUIRED, machine.evaluateStatus())
        assertEquals(NotificationPermissionAction.NO_OP, machine.decideRequestAction())
        assertEquals(NotificationPermissionStatus.NOT_REQUIRED, machine.onPermissionResult(granted = false))
        assertFalse(prefs.hasRequestedNotificationPermission.get())
    }

    @Test
    fun `updates blocked snackbar is shown at most once per session`() {
        assertTrue(NotificationPermissionSessionState.tryConsumeUpdatesBlockedSnack())
        assertFalse(NotificationPermissionSessionState.tryConsumeUpdatesBlockedSnack())
        assertFalse(NotificationPermissionSessionState.tryConsumeUpdatesBlockedSnack())
    }

    @Test
    fun `muted confirmation channel resolves to CHANNEL_BLOCKED on API 33+ and triggers OPEN_SETTINGS_FALLBACK`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        var blockState = com.apkup.util.SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED
        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            areNotificationsEnabledProvider = { true },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { false },
            confirmNotificationBlockStateProvider = { blockState }
        )

        assertEquals(NotificationPermissionStatus.CHANNEL_BLOCKED, machine.evaluateStatus())
        assertEquals(NotificationPermissionAction.OPEN_SETTINGS_FALLBACK, machine.decideRequestAction())
        assertEquals(NotificationPermissionStatus.CHANNEL_BLOCKED, machine.onPermissionResult(granted = true))

        val coordinator = com.apkup.ui.component.NotificationPermissionCoordinator(
            statusProvider = { machine.evaluateStatus() },
            requestAction = {},
            refreshAction = {},
            openSettingsAction = {}
        )
        assertTrue(coordinator.isChannelBlocked)
        assertFalse(coordinator.isGranted)
        assertFalse(coordinator.isPermanentlyDenied)

        // Unmuting the channel restores GRANTED
        blockState = com.apkup.util.SessionInstaller.NotificationBlockState.ALLOWED
        assertEquals(NotificationPermissionStatus.GRANTED, machine.evaluateStatus())
        assertTrue(coordinator.isGranted)
        assertFalse(coordinator.isChannelBlocked)
    }

    @Test
    fun `muted confirmation channel also resolves to CHANNEL_BLOCKED on Android 12 and below`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        var blockState = com.apkup.util.SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED
        val machine = NotificationPermissionStateMachine(
            sdkInt = Build.VERSION_CODES.S_V2,
            areNotificationsEnabledProvider = { true },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = { prefs.hasRequestedNotificationPermission.put(true) },
            shouldShowRationaleProvider = { false },
            confirmNotificationBlockStateProvider = { blockState }
        )

        assertEquals(NotificationPermissionStatus.CHANNEL_BLOCKED, machine.evaluateStatus())
        assertEquals(NotificationPermissionAction.OPEN_SETTINGS_FALLBACK, machine.decideRequestAction())
        assertEquals(NotificationPermissionStatus.CHANNEL_BLOCKED, machine.onPermissionResult(granted = false))
        assertFalse(prefs.hasRequestedNotificationPermission.get())

        // Unmuting restores NOT_REQUIRED on API < 33
        blockState = com.apkup.util.SessionInstaller.NotificationBlockState.ALLOWED
        assertEquals(NotificationPermissionStatus.NOT_REQUIRED, machine.evaluateStatus())
        assertEquals(NotificationPermissionAction.NO_OP, machine.decideRequestAction())
    }

    @Test
    fun `shouldShowSettingsWarningBadge flags CONFIRM_CHANNEL_BLOCKED and APP_NOTIFICATIONS_DISABLED`() {
        assertFalse(
            com.apkup.ui.screen.shouldShowSettingsWarningBadge(
                isBatteryIgnoring = true,
                notificationBlockState = com.apkup.util.SessionInstaller.NotificationBlockState.ALLOWED,
                hasInstallPermission = true,
                shizukuIssue = false,
                rootIssue = false
            )
        )
        assertTrue(
            com.apkup.ui.screen.shouldShowSettingsWarningBadge(
                isBatteryIgnoring = true,
                notificationBlockState = com.apkup.util.SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED,
                hasInstallPermission = true,
                shizukuIssue = false,
                rootIssue = false
            )
        )
        assertTrue(
            com.apkup.ui.screen.shouldShowSettingsWarningBadge(
                isBatteryIgnoring = true,
                notificationBlockState = com.apkup.util.SessionInstaller.NotificationBlockState.APP_NOTIFICATIONS_DISABLED,
                hasInstallPermission = true,
                shizukuIssue = false,
                rootIssue = false
            )
        )
    }
}
