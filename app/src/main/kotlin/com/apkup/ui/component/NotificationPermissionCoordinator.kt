package com.apkup.ui.component

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.apkup.prefs.Prefs
import com.apkup.util.SessionInstaller
import org.koin.compose.koinInject
import java.util.concurrent.atomic.AtomicBoolean

enum class NotificationPermissionStatus {
    /** Android 12 and below (API < 33): POST_NOTIFICATIONS runtime permission does not exist. */
    NOT_REQUIRED,

    /** Notifications are enabled (POST_NOTIFICATIONS granted on API 33+). */
    GRANTED,

    /** API 33+, notifications disabled, never requested before. */
    NOT_REQUESTED,

    /** API 33+, notifications disabled, but Android will still show the runtime permission dialog. */
    DENIED_CAN_ASK_AGAIN,

    /** API 33+, notifications disabled, already requested before, and system will not show dialog again. */
    PERMANENTLY_DENIED,

    /** App notifications are allowed, but the install confirmation channel is muted (IMPORTANCE_NONE). */
    CHANNEL_BLOCKED
}

enum class NotificationPermissionAction {
    NO_OP,
    LAUNCH_RUNTIME_DIALOG,
    OPEN_SETTINGS_FALLBACK
}

/**
 * Pure, unit-testable state machine for POST_NOTIFICATIONS runtime permission handling.
 * Combines SDK level, NotificationManagerCompat.areNotificationsEnabled(), a persistent
 * hasRequestedNotificationPermission flag, and ActivityCompat.shouldShowRequestPermissionRationale().
 */
internal class NotificationPermissionStateMachine(
    private val sdkInt: Int,
    private val areNotificationsEnabledProvider: () -> Boolean,
    private val hasRequestedBeforeProvider: () -> Boolean,
    private val markRequested: () -> Unit,
    private val shouldShowRationaleProvider: () -> Boolean,
    private val confirmNotificationBlockStateProvider: () -> SessionInstaller.NotificationBlockState = {
        SessionInstaller.NotificationBlockState.ALLOWED
    }
) {
    fun evaluateStatus(): NotificationPermissionStatus {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return if (confirmNotificationBlockStateProvider() == SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED) {
                NotificationPermissionStatus.CHANNEL_BLOCKED
            } else {
                NotificationPermissionStatus.NOT_REQUIRED
            }
        }
        if (areNotificationsEnabledProvider()) {
            return if (confirmNotificationBlockStateProvider() == SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED) {
                NotificationPermissionStatus.CHANNEL_BLOCKED
            } else {
                NotificationPermissionStatus.GRANTED
            }
        }
        if (shouldShowRationaleProvider()) {
            return NotificationPermissionStatus.DENIED_CAN_ASK_AGAIN
        }
        return if (hasRequestedBeforeProvider()) {
            NotificationPermissionStatus.PERMANENTLY_DENIED
        } else {
            NotificationPermissionStatus.NOT_REQUESTED
        }
    }

    fun decideRequestAction(): NotificationPermissionAction {
        return when (evaluateStatus()) {
            NotificationPermissionStatus.NOT_REQUIRED,
            NotificationPermissionStatus.GRANTED -> NotificationPermissionAction.NO_OP

            NotificationPermissionStatus.NOT_REQUESTED,
            NotificationPermissionStatus.DENIED_CAN_ASK_AGAIN -> {
                markRequested()
                NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG
            }

            NotificationPermissionStatus.PERMANENTLY_DENIED,
            NotificationPermissionStatus.CHANNEL_BLOCKED -> {
                NotificationPermissionAction.OPEN_SETTINGS_FALLBACK
            }
        }
    }

    fun onPermissionResult(granted: Boolean): NotificationPermissionStatus {
        if (sdkInt < Build.VERSION_CODES.TIRAMISU) {
            return if (confirmNotificationBlockStateProvider() == SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED) {
                NotificationPermissionStatus.CHANNEL_BLOCKED
            } else {
                NotificationPermissionStatus.NOT_REQUIRED
            }
        }
        if (granted || areNotificationsEnabledProvider()) {
            return if (confirmNotificationBlockStateProvider() == SessionInstaller.NotificationBlockState.CONFIRM_CHANNEL_BLOCKED) {
                NotificationPermissionStatus.CHANNEL_BLOCKED
            } else {
                NotificationPermissionStatus.GRANTED
            }
        }
        markRequested()
        return if (shouldShowRationaleProvider()) {
            NotificationPermissionStatus.DENIED_CAN_ASK_AGAIN
        } else {
            NotificationPermissionStatus.PERMANENTLY_DENIED
        }
    }
}

/**
 * Process/session-scoped guard to ensure the UpdatesScreen notification-blocked snackbar
 * is displayed at most once per app session across repeated manual update triggers.
 */
internal object NotificationPermissionSessionState {
    private val updatesBlockedSnackShown = AtomicBoolean(false)

    fun tryConsumeUpdatesBlockedSnack(): Boolean = updatesBlockedSnackShown.compareAndSet(false, true)

    fun resetForTests() {
        updatesBlockedSnackShown.set(false)
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Stable
class NotificationPermissionCoordinator internal constructor(
    statusProvider: () -> NotificationPermissionStatus,
    private val requestAction: () -> Unit,
    private val refreshAction: () -> Unit,
    private val openSettingsAction: () -> Unit
) {
    private val _statusProvider = statusProvider

    val status: NotificationPermissionStatus
        get() = _statusProvider()

    val isGranted: Boolean
        get() = status == NotificationPermissionStatus.GRANTED ||
            status == NotificationPermissionStatus.NOT_REQUIRED

    val isPermanentlyDenied: Boolean
        get() = status == NotificationPermissionStatus.PERMANENTLY_DENIED

    val isChannelBlocked: Boolean
        get() = status == NotificationPermissionStatus.CHANNEL_BLOCKED

    fun requestPermission() {
        requestAction()
    }

    fun refresh() {
        refreshAction()
    }

    fun openNotificationSettings() {
        openSettingsAction()
    }
}

@Composable
fun rememberNotificationPermissionCoordinator(
    prefs: Prefs = koinInject(),
    onPermanentlyDenied: (openNotificationSettings: () -> Unit) -> Unit = {},
    onSettingsLaunchFailed: () -> Unit = {}
): NotificationPermissionCoordinator {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnPermanentlyDenied by rememberUpdatedState(onPermanentlyDenied)
    val currentOnSettingsLaunchFailed by rememberUpdatedState(onSettingsLaunchFailed)

    val stateMachine = remember(context, prefs) {
        NotificationPermissionStateMachine(
            sdkInt = Build.VERSION.SDK_INT,
            areNotificationsEnabledProvider = {
                runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }
                    .getOrDefault(false)
            },
            hasRequestedBeforeProvider = { prefs.hasRequestedNotificationPermission.get() },
            markRequested = {
                if (!prefs.hasRequestedNotificationPermission.get()) {
                    prefs.hasRequestedNotificationPermission.put(true)
                }
            },
            shouldShowRationaleProvider = {
                val activity = context.findActivity()
                if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching {
                        ActivityCompat.shouldShowRequestPermissionRationale(
                            activity,
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }.getOrDefault(false)
                } else {
                    false
                }
            },
            confirmNotificationBlockStateProvider = {
                SessionInstaller.resolveConfirmNotificationBlockState(context)
            }
        )
    }

    var status by remember(stateMachine) { mutableStateOf(stateMachine.evaluateStatus()) }

    val openNotificationSettings: () -> Unit = remember(context) {
        {
            val opened = SessionInstaller.openNotificationSettings(context)
            if (!opened) {
                currentOnSettingsLaunchFailed()
            }
        }
    }

    val refresh: () -> Unit = remember(stateMachine) {
        {
            status = stateMachine.evaluateStatus()
        }
    }

    DisposableEffect(lifecycleOwner, refresh) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val updatedStatus = stateMachine.onPermissionResult(granted)
        status = updatedStatus
        if (updatedStatus == NotificationPermissionStatus.PERMANENTLY_DENIED) {
            currentOnPermanentlyDenied(openNotificationSettings)
        }
    }

    val requestPermission: () -> Unit = remember(stateMachine, permissionLauncher, openNotificationSettings) {
        {
            when (stateMachine.decideRequestAction()) {
                NotificationPermissionAction.NO_OP -> {
                    status = stateMachine.evaluateStatus()
                }

                NotificationPermissionAction.LAUNCH_RUNTIME_DIALOG -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val launched = runCatching {
                            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }.isSuccess
                        if (!launched) {
                            status = stateMachine.evaluateStatus()
                            openNotificationSettings()
                        }
                    }
                }

                NotificationPermissionAction.OPEN_SETTINGS_FALLBACK -> {
                    status = stateMachine.evaluateStatus()
                    currentOnPermanentlyDenied(openNotificationSettings)
                }
            }
        }
    }

    return remember(requestPermission, refresh, openNotificationSettings) {
        NotificationPermissionCoordinator(
            statusProvider = { status },
            requestAction = requestPermission,
            refreshAction = refresh,
            openSettingsAction = openNotificationSettings
        )
    }
}
