package com.apkup.util

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_MUTABLE
import android.app.PendingIntent.FLAG_UPDATE_CURRENT
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.Settings
import android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
import android.util.Log
import androidx.compose.material3.SnackbarDuration
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.apkup.BuildConfig
import com.apkup.R
import com.apkup.data.snack.TextSnack
import com.apkup.data.ui.AppInstallProgress
import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.ShizukuSetupStatus
import com.apkup.data.ui.resolveInstallFailureReason
import com.apkup.prefs.Prefs
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.shizuku.server.IRemoteProcess
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.io.DEFAULT_BUFFER_SIZE

enum class InstallerNavigationEvent {
    SHIZUKU_SETUP,
    INSTALLER_SETTINGS
}

data class InstallPart(
    val name: String,
    val sizeBytes: Long = -1L,
    val expectedSha256: String? = null,
    val backingFile: File? = null,
    val openStream: () -> InputStream?
)

interface ShizukuBridge {
    fun isPackageInstalled(): Boolean
    fun pingBinder(): Boolean
    fun isPermissionGranted(): Boolean
    fun requestPermission(requestCode: Int)
    fun observeEvents(
        onPermissionResult: (Boolean) -> Unit,
        onBinderChanged: () -> Unit
    ): () -> Unit
    suspend fun awaitPermissionResult(timeoutMs: Long): Boolean
    fun executeShizukuInstall(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        allowDowngrade: Boolean = false
    ): Boolean

    fun executeShizukuInstall(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        allowDowngrade: Boolean = false,
        verifiedBundle: VerifiedApkBundle?
    ): Boolean = executeShizukuInstall(id, packageName, parts, allowDowngrade)
}

class SessionInstaller internal constructor(
    private val context: Context?,
    private val installLog: InstallLog,
    private val prefs: Prefs,
    private val snackBar: SnackBar? = null,
    private val stringer: Stringer? = null,
    private val shizukuBridgeOverride: ShizukuBridge? = null,
    private val packageInstallerFallbackOverride: (suspend (Int, String, List<InstallPart>) -> Boolean)? = null,
    private val onFallbackNotice: ((Int) -> Unit)? = null,
    private val rootInstallerOverride: RootInstaller? = null,
    private val deviceSdkIntOverride: Int? = null,
    private val targetSdkResolverOverride: ((List<InstallPart>) -> Int?)? = null,
    private val canRequestPackageInstallsOverride: (() -> Boolean)? = null,
    private val permissionNotificationPosterOverride: ((Int, String) -> Boolean)? = null,
    private val packageInstallerTimeoutMs: Long = 120_000L,
    private val packageInstallerRunnerOverride: (suspend (Int, String, List<InstallPart>) -> Boolean)? = null,
    private val userIdProvider: () -> Int = PrivilegedPmCommandBuilder::currentProcessUserId,
    private val playStoreOriginCheckerOverride: ((String) -> Boolean)? = null
) {
    constructor(
        context: Context,
        installLog: InstallLog,
        prefs: Prefs,
        snackBar: SnackBar? = null,
        stringer: Stringer? = null
    ) : this(
        context = context,
        installLog = installLog,
        prefs = prefs,
        snackBar = snackBar,
        stringer = stringer,
        shizukuBridgeOverride = null,
        packageInstallerFallbackOverride = null,
        onFallbackNotice = null,
        rootInstallerOverride = null,
        deviceSdkIntOverride = null,
        targetSdkResolverOverride = null
    )

    internal enum class NotificationBlockState {
        ALLOWED,
        APP_NOTIFICATIONS_DISABLED,
        CONFIRM_CHANNEL_BLOCKED
    }

    private val _navigationEvents = MutableSharedFlow<InstallerNavigationEvent>(extraBufferCapacity = 1)
    val navigationEvents: SharedFlow<InstallerNavigationEvent> = _navigationEvents.asSharedFlow()

    companion object {
        const val INSTALL_ACTION = "com.apkup.action.PACKAGE_INSTALL_STATUS"
        const val INSTALL_CANCEL_ACTION = "com.apkup.action.PACKAGE_INSTALL_CANCEL"
        const val NOTIFICATION_ID_CONFIRM_BASE = 8000
        const val NOTIFICATION_ID_INSTALL_PERMISSION = 7999
        const val CONFIRM_NOTIFICATION_CHANNEL_ID = "apkup_install_confirm_channel"
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 9401
        const val SHIZUKU_PACKAGE_NAME = "moe.shizuku.privileged.api"
        private const val SHIZUKU_CMD_TIMEOUT_SECONDS = 90L
        private const val MAX_PROCESS_OUTPUT_CHARS = 32_768

        fun openInstallPermissionSettings(context: Context): Boolean =
            openInstallPermissionSettingsWithStarter(context) { ctx, action, pkgName ->
                val intent = Intent(action).apply {
                    runCatching { "package:$pkgName".toUri() }.getOrNull()?.let { data = it }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(intent)
            }

        internal fun openInstallPermissionSettingsWithStarter(
            context: Context,
            starter: (Context, String, String) -> Unit
        ): Boolean {
            val pkgName = runCatching { context.packageName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: BuildConfig.APPLICATION_ID
            if (runCatching { starter(context, ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgName) }.isSuccess) {
                return true
            }
            return runCatching {
                starter(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgName)
            }.isSuccess
        }

        internal fun resolveInstallPermissionSettingsAction(
            context: Context,
            canResolveAction: (Context, String, String) -> Boolean = { ctx, action, pkgName ->
                val intent = Intent(action).apply {
                    runCatching { "package:$pkgName".toUri() }.getOrNull()?.let { data = it }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { ctx.packageManager?.resolveActivity(intent, 0) != null }.getOrDefault(false)
            }
        ): Pair<String, String> {
            var resolved: Pair<String, String>? = null
            openInstallPermissionSettingsWithStarter(context) { ctx, action, pkgName ->
                if (action == ACTION_MANAGE_UNKNOWN_APP_SOURCES && !canResolveAction(ctx, action, pkgName)) {
                    throw android.content.ActivityNotFoundException("No activity found for $action")
                }
                resolved = action to pkgName
            }
            val fallbackPkg = runCatching { context.packageName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: BuildConfig.APPLICATION_ID
            return resolved ?: (Settings.ACTION_APPLICATION_DETAILS_SETTINGS to fallbackPkg)
        }

        internal fun buildInstallPermissionSettingsIntent(
            context: Context,
            canResolveAction: ((Context, String, String) -> Boolean)? = null
        ): Intent {
            val (action, pkgName) = if (canResolveAction != null) {
                resolveInstallPermissionSettingsAction(context, canResolveAction)
            } else {
                resolveInstallPermissionSettingsAction(context)
            }
            return Intent(action).apply {
                runCatching { "package:$pkgName".toUri() }.getOrNull()?.let { data = it }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun openAppInfoSettings(context: Context, targetPackageName: String? = null): Boolean {
            val pkgName = targetPackageName?.trim()?.takeIf { it.isNotBlank() && ApkIntegrityVerifier.isValidPackageName(it) }
                ?: runCatching { context.packageName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: BuildConfig.APPLICATION_ID
            return runCatching {
                context.startActivity(buildAppInfoSettingsIntent(context, pkgName))
            }.isSuccess
        }

        internal fun buildAppInfoSettingsIntent(context: Context, targetPackageName: String? = null): Intent {
            val pkgName = targetPackageName?.trim()?.takeIf { it.isNotBlank() && ApkIntegrityVerifier.isValidPackageName(it) }
                ?: runCatching { context.packageName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: BuildConfig.APPLICATION_ID
            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                runCatching { "package:$pkgName".toUri() }.getOrNull()?.let { data = it }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        internal fun resolveConfirmNotificationBlockState(
            context: Context,
            notificationsEnabledOverride: (() -> Boolean)? = null,
            channelImportanceOverride: (() -> Int?)? = null
        ): NotificationBlockState {
            val notificationsEnabled = notificationsEnabledOverride?.invoke()
                ?: runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)
            if (!notificationsEnabled) {
                return NotificationBlockState.APP_NOTIFICATIONS_DISABLED
            }
            val channelImportance = if (channelImportanceOverride != null) {
                channelImportanceOverride()
            } else {
                val notificationManager = runCatching {
                    context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                }.getOrNull()
                runCatching {
                    notificationManager?.getNotificationChannel(CONFIRM_NOTIFICATION_CHANNEL_ID)?.importance
                }.getOrNull()
            }
            if (channelImportance == NotificationManager.IMPORTANCE_NONE) {
                return NotificationBlockState.CONFIRM_CHANNEL_BLOCKED
            }
            return NotificationBlockState.ALLOWED
        }

        @JvmOverloads
        fun openNotificationSettings(
            context: Context,
            channelId: String? = null
        ): Boolean =
            openNotificationSettingsWithStarter(context, preferredChannelId = channelId) { ctx, action, pkgName, targetChannelId ->
                val intent = when (action) {
                    Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS -> Intent(action).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, pkgName)
                        if (!targetChannelId.isNullOrBlank()) {
                            putExtra(Settings.EXTRA_CHANNEL_ID, targetChannelId)
                        }
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    Settings.ACTION_APP_NOTIFICATION_SETTINGS -> Intent(action).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, pkgName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    else -> buildAppInfoSettingsIntent(ctx, pkgName)
                }
                ctx.startActivity(intent)
            }

        internal fun openNotificationSettingsWithStarter(
            context: Context,
            channelBlockStateOverride: (() -> NotificationBlockState)? = null,
            preferredChannelId: String? = null,
            starter: (context: Context, action: String, packageName: String, channelId: String?) -> Unit
        ): Boolean {
            val pkgName = runCatching { context.packageName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: BuildConfig.APPLICATION_ID
            val blockState = channelBlockStateOverride?.invoke()
                ?: resolveConfirmNotificationBlockState(context)

            if (blockState != NotificationBlockState.APP_NOTIFICATIONS_DISABLED) {
                val targetChannelId = preferredChannelId?.takeIf { it.isNotBlank() }
                    ?: if (blockState == NotificationBlockState.CONFIRM_CHANNEL_BLOCKED) {
                        CONFIRM_NOTIFICATION_CHANNEL_ID
                    } else {
                        null
                    }
                if (targetChannelId != null) {
                    val openedChannel = runCatching {
                        starter(
                            context,
                            Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS,
                            pkgName,
                            targetChannelId
                        )
                    }.isSuccess
                    if (openedChannel) return true
                }
            }

            val openedPrimary = runCatching {
                starter(context, Settings.ACTION_APP_NOTIFICATION_SETTINGS, pkgName, null)
            }.isSuccess
            if (openedPrimary) return true

            return runCatching {
                starter(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgName, null)
            }.isSuccess
        }

        fun openBatteryOptimizationSettings(context: Context): Boolean {
            val pkgName = runCatching { context.packageName }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: BuildConfig.APPLICATION_ID
            val openedDirect = runCatching {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    runCatching { "package:$pkgName".toUri() }.getOrNull()?.let { data = it }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.isSuccess
            if (openedDirect) return true
            val openedList = runCatching {
                val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.isSuccess
            return openedList || openAppInfoSettings(context, pkgName)
        }

        internal fun buildStorageSettingsIntent(context: Context): Intent {
            val actions = listOf(
                Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
                Settings.ACTION_MEMORY_CARD_SETTINGS,
                Settings.ACTION_SETTINGS
            )
            for (action in actions) {
                val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                if (runCatching { context.packageManager?.resolveActivity(intent, 0) != null }.getOrDefault(false)) {
                    return intent
                }
            }
            return Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        fun openStorageSettings(context: Context): Boolean {
            val actions = listOf(
                Settings.ACTION_INTERNAL_STORAGE_SETTINGS,
                Settings.ACTION_MEMORY_CARD_SETTINGS,
                Settings.ACTION_SETTINGS
            )
            for (action in actions) {
                if (runCatching {
                        context.startActivity(Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                    }.isSuccess
                ) {
                    return true
                }
            }
            return false
        }

        fun openNetworkSettings(context: Context): Boolean {
            val actions = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    add(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                }
                add(Settings.ACTION_WIRELESS_SETTINGS)
                add(Settings.ACTION_WIFI_SETTINGS)
                add(Settings.ACTION_SETTINGS)
            }
            for (action in actions) {
                if (runCatching {
                        context.startActivity(Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
                    }.isSuccess
                ) {
                    return true
                }
            }
            return false
        }

        fun openUninstallPackage(context: Context, targetPackageName: String): Boolean {
            val pkgName = targetPackageName.trim()
            if (!ApkIntegrityVerifier.isValidPackageName(pkgName)) return false
            val openedDelete = runCatching {
                val intent = Intent(Intent.ACTION_DELETE).apply {
                    runCatching { "package:$pkgName".toUri() }.getOrNull()?.let { data = it }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.isSuccess
            return openedDelete || openAppInfoSettings(context, pkgName)
        }

        internal fun buildBackgroundActivityLaunchOptions(): Bundle? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
            return runCatching {
                val options = ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 36) {
                    options.setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                    )
                } else if (Build.VERSION.SDK_INT >= 35) {
                    @Suppress("DEPRECATION")
                    options.setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                } else {
                    @Suppress("DEPRECATION")
                    options.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
                options.toBundle()
            }.getOrNull()
        }

        internal fun executeShizukuPmSession(
            stagedFiles: List<Pair<String, File>>,
            createArgs: Array<String>,
            processStarter: (Array<String>) -> PrivilegedProcessHandle,
            timeoutMs: Long = TimeUnit.SECONDS.toMillis(SHIZUKU_CMD_TIMEOUT_SECONDS),
            expectedDigests: Map<String, Pair<Long, String>> = emptyMap()
        ): Boolean {
            var sessionId: String? = null
            try {
                val createOutput = runShizukuCommandWithHandle(processStarter, createArgs, timeoutMs)
                val createdSessionId = Regex("\\[(\\d+)]").find(createOutput)?.groupValues?.getOrNull(1)
                    ?: run {
                        val parsed = PrivilegedPmErrorParser.parse(createOutput)
                        if (parsed != null) {
                            throw ShizukuPmFailureException(
                                reason = parsed.reason,
                                message = "pm install-create failed: $createOutput",
                                errorCode = parsed.errorCode
                            )
                        }
                        throw IOException("Could not parse Shizuku install session ID from: $createOutput")
                    }
                sessionId = createdSessionId

                stagedFiles.forEach { (safeEntryName, file) ->
                    val pinnedDigest = expectedDigests[safeEntryName]
                    val declaredSize = pinnedDigest?.first?.takeIf { it > 0L } ?: file.length()
                    val writeHandle = processStarter(
                        arrayOf("pm", "install-write", "-S", declaredSize.toString(), createdSessionId, safeEntryName, "-")
                    )
                    try {
                        val result = file.inputStream().use { rawFileIn ->
                            val verifyingIn = if (pinnedDigest != null) StreamingSha256InputStream(rawFileIn) else null
                            val runRes = PrivilegedProcessRunner.run(
                                handle = writeHandle,
                                input = verifyingIn ?: rawFileIn,
                                timeoutMs = timeoutMs,
                                maxStdoutChars = MAX_PROCESS_OUTPUT_CHARS,
                                maxStderrChars = MAX_PROCESS_OUTPUT_CHARS,
                                threadPrefix = "shizuku-write"
                            )
                            if (verifyingIn != null && !runRes.timedOut && runRes.exitCode == 0 && runRes.pipeError == null) {
                                // Enforce cryptographic TOCTOU check BEFORE pm install-commit
                                verifyingIn.verifyMatchesOrThrow(
                                    expectedSha256Raw = pinnedDigest!!.second,
                                    expectedSizeBytes = pinnedDigest.first,
                                    partName = safeEntryName
                                )
                            }
                            runRes
                        }
                        if (result.timedOut) {
                            val timeoutDesc = if (timeoutMs >= 1_000L && timeoutMs % 1_000L == 0L) {
                                "${timeoutMs / 1_000L}s"
                            } else {
                                "${timeoutMs}ms"
                            }
                            throw IOException("pm install-write timed out after $timeoutDesc")
                        }
                        val exitCode = result.exitCode
                        if (exitCode == null) {
                            val waitErr = result.waitError
                            throw IOException(
                                "pm install-write failed while waiting for process exit: ${waitErr?.message ?: waitErr?.javaClass?.simpleName ?: "unknown"}",
                                waitErr
                            )
                        }
                        val combined = "${result.stderr} ${result.stdout}".trim()
                        if (exitCode != 0) {
                            val parsed = PrivilegedPmErrorParser.parse(combined)
                            if (parsed != null) {
                                throw ShizukuPmFailureException(
                                    reason = parsed.reason,
                                    message = "pm install-write failed ($exitCode): $combined",
                                    errorCode = parsed.errorCode
                                )
                            }
                            val detail = buildString {
                                append(combined)
                                result.pipeError?.let { err ->
                                    if (isNotEmpty()) append(" | ")
                                    append(err.message ?: err.javaClass.simpleName)
                                }
                            }
                            throw IOException("pm install-write failed ($exitCode): $detail", result.pipeError)
                        }
                        val pipeErr = result.pipeError
                        if (pipeErr != null) {
                            val parsed = PrivilegedPmErrorParser.parse(combined)
                            if (parsed != null) {
                                throw ShizukuPmFailureException(
                                    reason = parsed.reason,
                                    message = "pm install-write failed: $combined",
                                    errorCode = parsed.errorCode
                                )
                            }
                            throw IOException(
                                "pm install-write stdin failed: ${pipeErr.message ?: pipeErr.javaClass.simpleName}",
                                pipeErr
                            )
                        }
                    } finally {
                        runCatching { writeHandle.destroyForcibly() }
                    }
                }

                val commitOutput = runShizukuCommandWithHandle(
                    processStarter,
                    arrayOf("pm", "install-commit", createdSessionId),
                    timeoutMs
                )
                val success = commitOutput.contains("Success", ignoreCase = true)
                if (success) {
                    sessionId = null
                } else {
                    val parsed = PrivilegedPmErrorParser.parse(commitOutput)
                    if (parsed != null) {
                        throw ShizukuPmFailureException(
                            reason = parsed.reason,
                            message = "pm install-commit failed: ${commitOutput.trim()}",
                            errorCode = parsed.errorCode
                        )
                    }
                }
                return success
            } finally {
                sessionId?.let { activeSession ->
                    runCatching {
                        runShizukuCommandWithHandle(
                            processStarter,
                            arrayOf("pm", "install-abandon", activeSession),
                            timeoutMs
                        )
                    }
                }
            }
        }

        internal fun runShizukuCommandWithHandle(
            processStarter: (Array<String>) -> PrivilegedProcessHandle,
            command: Array<String>,
            timeoutMs: Long = TimeUnit.SECONDS.toMillis(SHIZUKU_CMD_TIMEOUT_SECONDS)
        ): String {
            val handle = processStarter(command)
            return try {
                val result = PrivilegedProcessRunner.run(
                    handle = handle,
                    input = null,
                    timeoutMs = timeoutMs,
                    maxStdoutChars = MAX_PROCESS_OUTPUT_CHARS,
                    maxStderrChars = MAX_PROCESS_OUTPUT_CHARS,
                    threadPrefix = "shizuku-cmd"
                )
                if (result.timedOut) {
                    val timeoutDesc = if (timeoutMs >= 1_000L && timeoutMs % 1_000L == 0L) {
                        "${timeoutMs / 1_000L}s"
                    } else {
                        "${timeoutMs}ms"
                    }
                    throw IOException("Shizuku command '${command.firstOrNull()}' timed out after $timeoutDesc")
                }
                val exit = result.exitCode ?: throw IOException(
                    "Shizuku command '${command.firstOrNull()}' failed waiting for exit: ${result.waitError?.message ?: "unknown"}",
                    result.waitError
                )
                val outStr = result.stdout
                val errStr = result.stderr
                if (exit != 0 && !outStr.contains("Success", ignoreCase = true)) {
                    val combined = "$errStr $outStr".trim()
                    val parsed = PrivilegedPmErrorParser.parse(combined)
                    if (parsed != null) {
                        throw ShizukuPmFailureException(
                            reason = parsed.reason,
                            message = "Command ${command.firstOrNull()} failed ($exit): $combined",
                            errorCode = parsed.errorCode
                        )
                    }
                    throw IOException("Command ${command.firstOrNull()} failed ($exit): $combined")
                }
                "$outStr\n$errStr"
            } finally {
                runCatching { handle.destroyForcibly() }
            }
        }
    }

    private val scopeExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        runCatching {
            Log.e("SessionInstaller", "Unhandled coroutine exception", throwable)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + scopeExceptionHandler)

    internal fun close() {
        scope.cancel()
    }
    private val activeSessions = ConcurrentHashMap<Int, Int>()
    private val installMutex = Mutex()

    private val shizukuBridge: ShizukuBridge by lazy {
        shizukuBridgeOverride ?: AndroidShizukuBridge()
    }

    private val rootInstaller: RootInstaller by lazy {
        rootInstallerOverride ?: RootInstaller(context = context, userIdProvider = userIdProvider)
    }

    /**
     * Cleans up inactive orphaned PackageInstaller sessions off the main thread without killing
     * any session currently tracked in `activeSessions` (LOW-01).
     */
    fun cleanOrphanedSessions() {
        val ctx = context ?: return
        runCatching {
            val installer = ctx.packageManager.packageInstaller
            val activeIds = activeSessions.values.toSet()
            installer.mySessions.forEach { sessionInfo ->
                if (sessionInfo.sessionId !in activeIds && !sessionInfo.isActive) {
                    runCatching { installer.abandonSession(sessionInfo.sessionId) }
                }
            }
        }
    }

    suspend fun install(id: Int, packageName: String, stream: InputStream) {
        installParts(id, packageName, listOf(InstallPart("base.apk") { stream }))
    }

    suspend fun install(id: Int, packageName: String, streams: List<InputStream>) {
        val parts = streams.mapIndexed { index, stream ->
            val name = if (index == 0) "base.apk" else "split_$index.apk"
            InstallPart(name) { stream }
        }
        installParts(id, packageName, parts)
    }

    suspend fun installStreamProviders(
        id: Int,
        packageName: String,
        streamProviders: List<() -> InputStream?>
    ): Boolean {
        val parts = streamProviders.mapIndexed { index, provider ->
            val name = if (index == 0) "base.apk" else "split_$index.apk"
            InstallPart(name, openStream = provider)
        }
        return installParts(id, packageName, parts)
    }

    /**
     * Stages parts (if not already file-backed) and executes 100% Fail-Closed `ApkIntegrityVerifier`
     * BEFORE either Shizuku or PackageInstaller touches the APK (F-01, F-02).
     *
     * On `ApkIntegrityException`, immediately deletes staged & `.ready` files and NEVER falls back
     * between installers.
     */
    private fun prepareAndVerifyParts(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        emitProgress: Boolean,
        verifiedBundle: VerifiedApkBundle? = null
    ): Pair<List<InstallPart>, File?> {
        if (verifiedBundle != null && verifiedBundle.matchesParts(
                packageName = packageName,
                parts = parts,
                allowDowngrade = false,
                requireInstalledVerification = true
            )
        ) {
            val usedNames = HashSet<String>(parts.size)
            val pinnedParts = parts.mapIndexed { index, part ->
                val f = part.backingFile!!
                val artifact = verifiedBundle.findArtifactFor(f)!!
                InstallPart(
                    name = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedNames),
                    sizeBytes = artifact.sizeBytes,
                    expectedSha256 = artifact.sha256,
                    backingFile = f,
                    openStream = { f.inputStream() }
                )
            }
            return pinnedParts to null
        }

        val needsVerificationStaging = context != null || parts.any { !it.expectedSha256.isNullOrBlank() }
        if (!needsVerificationStaging) {
            if (Build.FINGERPRINT != null) {
                throw ApkIntegrityException(
                    "Missing Android Context for APK signature verification",
                    ApkIntegrityException.Reason.INVALID_ARCHIVE
                )
            }
            return parts to null
        }

        val allHaveBackingFiles = parts.all { part ->
            val f = part.backingFile
            f != null && f.isFile && f.length() > 0L
        }

        val tempVerifyDir: File?
        val stagedFiles: List<Pair<File, String?>>
        val verifiedParts: List<InstallPart>

        if (allHaveBackingFiles) {
            tempVerifyDir = null
            stagedFiles = parts.map { it.backingFile!! to it.expectedSha256 }
            val usedNames = HashSet<String>(parts.size)
            verifiedParts = parts.mapIndexed { index, part ->
                val f = part.backingFile!!
                InstallPart(
                    name = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedNames),
                    sizeBytes = f.length(),
                    expectedSha256 = part.expectedSha256,
                    backingFile = f,
                    openStream = { f.inputStream() }
                )
            }
        } else {
            val baseCache = context?.cacheDir
                ?: File(System.getProperty("java.io.tmpdir") ?: ".", "apkup_verify_cache")
            tempVerifyDir = File(baseCache, "installer_verify_${id}_${UUID.randomUUID()}").apply { mkdirs() }
            var totalStaged = 0L
            try {
                val usedNames = HashSet<String>(parts.size)
                val created = parts.mapIndexed { index, part ->
                    val safeName = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedNames)
                    val outFile = File(tempVerifyDir, safeName)
                    val rawStream = part.openStream()
                        ?: throw IOException("Download stream returned null for $packageName (part $safeName)")
                    wrapStreamIfGzip(rawStream).use { input ->
                        outFile.outputStream().use { out ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var read = input.read(buffer)
                            while (read >= 0) {
                                totalStaged += read
                                if (totalStaged > Downloader.MAX_APK_DOWNLOAD_BYTES) {
                                    throw IOException(
                                        "Staged APK payload exceeds maximum allowed size (${Downloader.MAX_APK_DOWNLOAD_BYTES} bytes)"
                                    )
                                }
                                out.write(buffer, 0, read)
                                if (emitProgress) {
                                    installLog.emitProgress(AppInstallProgress(id, totalStaged))
                                }
                                read = input.read(buffer)
                            }
                            out.flush()
                        }
                    }
                    outFile to part.expectedSha256
                }
                stagedFiles = created
                verifiedParts = created.map { (file, sha) ->
                    InstallPart(
                        name = file.name,
                        sizeBytes = file.length(),
                        expectedSha256 = sha,
                        backingFile = file,
                        openStream = { file.inputStream() }
                    )
                }
            } catch (t: Throwable) {
                runCatching { tempVerifyDir.deleteRecursively() }
                throw t
            }
        }

        try {
            ApkIntegrityVerifier.verifyStagedApkFiles(
                context = context,
                expectedPackageName = packageName,
                stagedFiles = stagedFiles
            )
        } catch (sec: ApkIntegrityException) {
            tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
            // Delete any tampered/mismatched cached staging directory (including .ready marker) immediately (F-01)
            stagedFiles.forEach { (f, _) ->
                runCatching {
                    val parent = f.parentFile
                    if (parent != null && (parent.name == "download_staging_$id" || parent.name == "shizuku_staging_$id")) {
                        parent.deleteRecursively()
                    } else {
                        f.delete()
                    }
                }
            }
            context?.let { DownloadStorageManager.deleteStagingDir(it, id) }
            throw sec
        } catch (t: Throwable) {
            tempVerifyDir?.let { runCatching { it.deleteRecursively() } }
            throw t
        }

        return verifiedParts to tempVerifyDir
    }

    private fun handleIntegrityAbort(
        id: Int,
        packageName: String,
        error: ApkIntegrityException,
        showSnack: Boolean,
        isSelfUpdate: Boolean = false
    ) {
        Log.e("SessionInstaller", "Blocked unsafe APK installation ($id, reason=${error.reason}): ${error.message}")
        val failureReason = when (error.reason) {
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> InstallFailureReason.SIGNATURE_MISMATCH
            ApkIntegrityException.Reason.INVALID_ARCHIVE -> InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
            ApkIntegrityException.Reason.HASH_MISMATCH -> InstallFailureReason.INTEGRITY_HASH_MISMATCH
            ApkIntegrityException.Reason.PACKAGE_MISMATCH -> InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH
            ApkIntegrityException.Reason.VERSION_DOWNGRADE -> InstallFailureReason.INTEGRITY_DOWNGRADE
        }
        val msgRes = when (error.reason) {
            ApkIntegrityException.Reason.HASH_MISMATCH -> R.string.install_error_hash_mismatch
            ApkIntegrityException.Reason.VERSION_DOWNGRADE -> R.string.install_error_downgrade_blocked
            ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> R.string.install_failure_signature_mismatch
            else -> R.string.install_error_integrity_failed
        }
        val resolvedMsg = runCatching {
            val str = stringer ?: return@runCatching null
            if (error.reason == ApkIntegrityException.Reason.SIGNATURE_MISMATCH) {
                str.get(msgRes, packageName)
            } else {
                str.get(msgRes)
            }
        }.getOrNull()
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = id,
                snack = showSnack && failureReason == InstallFailureReason.SIGNATURE_MISMATCH,
                failureReason = failureReason,
                packageName = packageName,
                userMessage = resolvedMsg,
                technicalDetail = "${error.reason}: ${error.message.orEmpty()}",
                isSelfUpdate = isSelfUpdate
            )
        )
        if (showSnack && failureReason != InstallFailureReason.SIGNATURE_MISMATCH) {
            val snack = snackBar
            val str = stringer
            if (snack != null && str != null) {
                snack.snackBar(scope, TextSnack(str.get(msgRes), visualType = com.apkup.data.snack.SnackVisualType.ERROR))
            }
        }
    }

    suspend fun installParts(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        isSelfUpdate: Boolean = false,
        allowPlayOriginFallback: Boolean = false,
        verifiedBundle: VerifiedApkBundle? = null
    ): Boolean = installMutex.withLock {
        installLog.beginInstall(id)
        if (parts.isEmpty()) {
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = id,
                    snack = true,
                    packageName = packageName,
                    isSelfUpdate = isSelfUpdate
                )
            )
            throw IOException("No installation parts provided for $packageName")
        }

        val (verifiedParts, tempVerifyDir) = try {
            withContext(Dispatchers.IO) {
                prepareAndVerifyParts(id, packageName, parts, emitProgress = false, verifiedBundle = verifiedBundle)
            }
        } catch (sec: ApkIntegrityException) {
            handleIntegrityAbort(id, packageName, sec, showSnack = !isSelfUpdate, isSelfUpdate = isSelfUpdate)
            return@withLock false
        }

        try {
            var pendingShizukuFallbackRes: Int? = null
            var pendingRootFallbackRes: Int? = null
            if (prefs.useShizukuInstaller.get()) {
                val shizukuStatus = ensureShizukuReadyAndAuthorized()
                if (shizukuStatus == ShizukuAvailability.READY) {
                    val shizukuResult = withContext(Dispatchers.IO) {
                        runCatching {
                            shizukuBridge.executeShizukuInstall(
                                id = id,
                                packageName = packageName,
                                parts = verifiedParts,
                                allowDowngrade = false,
                                verifiedBundle = verifiedBundle
                            )
                        }
                    }
                    val failure = shizukuResult.exceptionOrNull()
                    if (failure is ApkIntegrityException) {
                        handleIntegrityAbort(id, packageName, failure, showSnack = !isSelfUpdate, isSelfUpdate = isSelfUpdate)
                        return@withLock false
                    }
                    if (failure is SecurityException) {
                        Log.e("SessionInstaller", "Security rejection during Shizuku install; refusing fallback", failure)
                        installLog.emitStatus(
                            AppInstallStatus(
                                success = false,
                                id = id,
                                snack = true,
                                failureReason = InstallFailureReason.INSTALL_BLOCKED,
                                packageName = packageName,
                                technicalDetail = failure.message,
                                isSelfUpdate = isSelfUpdate
                            )
                        )
                        return@withLock false
                    }
                    if (failure is ShizukuPmFailureException) {
                        Log.w("SessionInstaller", "Shizuku pm rejected install for $packageName (${failure.reason}): ${failure.message}")
                        installLog.emitStatus(
                            AppInstallStatus(
                                success = false,
                                id = id,
                                snack = true,
                                failureReason = failure.reason,
                                packageName = packageName,
                                technicalDetail = failure.message,
                                isSelfUpdate = isSelfUpdate
                            )
                        )
                        return@withLock false
                    }
                    if (shizukuResult.isSuccess) {
                        val succeeded = shizukuResult.getOrDefault(false)
                        installLog.emitStatus(
                            AppInstallStatus(
                                success = succeeded,
                                id = id,
                                snack = true,
                                packageName = packageName,
                                isSelfUpdate = isSelfUpdate
                            )
                        )
                        return@withLock succeeded
                    } else {
                        Log.w("SessionInstaller", "Shizuku installation failed; trying fallback installer")
                        pendingShizukuFallbackRes = R.string.shizuku_fallback_not_running
                    }
                } else {
                    pendingShizukuFallbackRes = when (shizukuStatus) {
                        ShizukuAvailability.PERMISSION_DENIED -> R.string.shizuku_fallback_no_permission
                        else -> R.string.shizuku_fallback_not_running
                    }
                }
            }

            if (prefs.useRootInstaller.get()) {
                withContext(Dispatchers.IO) {
                    tryRootInstall(
                        id = id,
                        packageName = packageName,
                        parts = verifiedParts,
                        emitSnackOnResult = true,
                        isSelfUpdate = isSelfUpdate,
                        onFallbackNoticeRes = { pendingRootFallbackRes = it },
                        verifiedBundle = verifiedBundle
                    )
                }?.let { rootOutcome ->
                    return@withLock rootOutcome
                }
            }

            if (withContext(Dispatchers.IO) {
                    blockIfPlayOriginForStandardInstaller(
                        id = id,
                        packageName = packageName,
                        allowPlayOriginFallback = allowPlayOriginFallback,
                        showSnack = !isSelfUpdate,
                        isSelfUpdate = isSelfUpdate
                    )
                }
            ) {
                return@withLock false
            }

            pendingShizukuFallbackRes?.let { notifyShizukuFallback(it) }
            pendingRootFallbackRes?.let { notifyRootFallback(it) }

            if (withContext(Dispatchers.IO) {
                    blockIfLowTargetSdkForStandardInstaller(
                        id = id,
                        packageName = packageName,
                        parts = verifiedParts,
                        showSnack = !isSelfUpdate,
                        isSelfUpdate = isSelfUpdate
                    )
                }
            ) {
                return@withLock false
            }

            val fallbackOverride = packageInstallerFallbackOverride
            if (fallbackOverride != null) {
                val result = withTimeoutOrNull(packageInstallerTimeoutMs) {
                    fallbackOverride(id, packageName, verifiedParts)
                }
                if (result == null) {
                    finish(id)
                    installLog.emitStatus(
                        AppInstallStatus(
                            success = false,
                            id = id,
                            snack = true,
                            packageName = packageName,
                            technicalDetail = "PackageInstaller session timed out after ${packageInstallerTimeoutMs / 1000L}s",
                            isSelfUpdate = isSelfUpdate
                        )
                    )
                    return@withLock false
                }
                installLog.emitStatus(
                    AppInstallStatus(
                        success = result,
                        id = id,
                        snack = true,
                        packageName = packageName,
                        isSelfUpdate = isSelfUpdate
                    )
                )
                return@withLock result
            }
            val result = withTimeoutOrNull(packageInstallerTimeoutMs) {
                val runner = packageInstallerRunnerOverride
                if (runner != null) {
                    runner(id, packageName, verifiedParts)
                } else {
                    withContext(Dispatchers.IO) {
                        installWithPackageInstaller(id, packageName, verifiedParts, isSelfUpdate = isSelfUpdate)
                    }
                }
            } ?: run {
                finish(id)
                installLog.emitStatus(
                    AppInstallStatus(
                        success = false,
                        id = id,
                        snack = true,
                        failureReason = InstallFailureReason.INSTALL_TIMEOUT,
                        packageName = packageName,
                        technicalDetail = "PackageInstaller session timed out after ${packageInstallerTimeoutMs / 1000L}s",
                        isSelfUpdate = isSelfUpdate
                    )
                )
                false
            }
            result
        } finally {
            tempVerifyDir?.let { scope.launch(Dispatchers.IO) { runCatching { it.deleteRecursively() } } }
        }
    }

    suspend fun installPartsSilently(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        verifiedBundle: VerifiedApkBundle? = null
    ): Boolean = installPartsSilentlyDetailed(id, packageName, parts, verifiedBundle).success

    suspend fun installPartsSilentlyDetailed(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        verifiedBundle: VerifiedApkBundle? = null
    ): SilentInstallResult {
        if (parts.isEmpty()) {
            return SilentInstallResult(
                success = false,
                failureReason = InstallFailureReason.INVALID_PACKAGE,
                technicalDetail = "No APK parts supplied for silent installation"
            )
        }
        if (!prefs.useShizukuInstaller.get() && !prefs.useRootInstaller.get()) {
            return SilentInstallResult(
                success = false,
                failureReason = InstallFailureReason.INSTALL_BLOCKED,
                technicalDetail = "No silent installer (Shizuku or Root) is configured"
            )
        }

        return installMutex.withLock {
            val shizukuUsable = if (prefs.useShizukuInstaller.get()) {
                val binderActive = runCatching { shizukuBridge.pingBinder() }.getOrDefault(false)
                binderActive && runCatching { shizukuBridge.isPermissionGranted() }.getOrDefault(false)
            } else {
                false
            }
            val rootUsable = prefs.useRootInstaller.get() && withContext(Dispatchers.IO) { testRootAvailability() }
            if (!shizukuUsable && !rootUsable) {
                return@withLock SilentInstallResult(
                    success = false,
                    failureReason = InstallFailureReason.INSTALL_BLOCKED,
                    technicalDetail = "Configured silent installer (Shizuku or Root) is not ready"
                )
            }

            installLog.beginInstall(id)
            val (verifiedParts, tempVerifyDir) = try {
                withContext(Dispatchers.IO) {
                    prepareAndVerifyParts(id, packageName, parts, emitProgress = false, verifiedBundle = verifiedBundle)
                }
            } catch (sec: ApkIntegrityException) {
                handleIntegrityAbort(id, packageName, sec, showSnack = false)
                return@withLock SilentInstallResult(
                    success = false,
                    failureReason = mapApkIntegrityExceptionReason(sec.reason),
                    technicalDetail = "${sec.reason}: ${sec.message.orEmpty()}"
                )
            } catch (e: Exception) {
                Log.w("SessionInstaller", "Silent pre-install verification failed", e)
                installLog.emitStatus(
                    AppInstallStatus(false, id, snack = false, packageName = packageName, technicalDetail = e.message)
                )
                return@withLock SilentInstallResult(
                    success = false,
                    failureReason = com.apkup.data.ui.classifyThrowableFailureReason(e, isInstallPhase = true),
                    technicalDetail = e.message ?: e.javaClass.simpleName
                )
            }

            var lastFailureReason: InstallFailureReason? = null
            var lastFailureDetail: String? = null
            try {
                if (shizukuUsable) {
                    val shizukuResult = withContext(Dispatchers.IO) {
                        runCatching {
                            shizukuBridge.executeShizukuInstall(
                                id = id,
                                packageName = packageName,
                                parts = verifiedParts,
                                allowDowngrade = false,
                                verifiedBundle = verifiedBundle
                            )
                        }
                    }
                    val shizukuError = shizukuResult.exceptionOrNull()
                    if (shizukuError is ApkIntegrityException) {
                        handleIntegrityAbort(id, packageName, shizukuError, showSnack = false)
                        return@withLock SilentInstallResult(
                            success = false,
                            failureReason = mapApkIntegrityExceptionReason(shizukuError.reason),
                            technicalDetail = "${shizukuError.reason}: ${shizukuError.message.orEmpty()}"
                        )
                    }
                    if (shizukuError is SecurityException) {
                        installLog.emitStatus(
                            AppInstallStatus(
                                success = false,
                                id = id,
                                snack = false,
                                failureReason = InstallFailureReason.INSTALL_BLOCKED,
                                packageName = packageName,
                                technicalDetail = shizukuError.message
                            )
                        )
                        return@withLock SilentInstallResult(
                            success = false,
                            failureReason = InstallFailureReason.INSTALL_BLOCKED,
                            technicalDetail = shizukuError.message
                        )
                    }
                    if (shizukuError is ShizukuPmFailureException) {
                        installLog.emitStatus(
                            AppInstallStatus(
                                success = false,
                                id = id,
                                snack = false,
                                failureReason = shizukuError.reason,
                                packageName = packageName,
                                technicalDetail = shizukuError.message
                            )
                        )
                        return@withLock SilentInstallResult(
                            success = false,
                            failureReason = shizukuError.reason,
                            technicalDetail = shizukuError.message
                        )
                    }
                    if (shizukuResult.isSuccess && shizukuResult.getOrDefault(false)) {
                        installLog.emitStatus(AppInstallStatus(true, id, snack = false, packageName = packageName))
                        return@withLock SilentInstallResult(success = true)
                    }
                    lastFailureReason = shizukuError?.let {
                        com.apkup.data.ui.classifyThrowableFailureReason(it, isInstallPhase = true)
                    } ?: InstallFailureReason.SESSION_ERROR
                    lastFailureDetail = shizukuError?.message ?: "Shizuku installation returned false"
                }

                if (prefs.useRootInstaller.get()) {
                    installLog.beginInstall(id)
                    val rootDetailed = withContext(Dispatchers.IO) {
                        tryRootInstallDetailed(
                            id = id,
                            packageName = packageName,
                            parts = verifiedParts,
                            emitSnackOnResult = false,
                            verifiedBundle = verifiedBundle
                        )
                    }
                    if (rootDetailed != null) {
                        if (rootDetailed.success) {
                            return@withLock SilentInstallResult(success = true)
                        }
                        val resolvedReason = rootDetailed.failureReason ?: InstallFailureReason.SESSION_ERROR
                        if (resolvedReason == InstallFailureReason.GENERIC) {
                            installLog.emitStatus(
                                AppInstallStatus(
                                    success = false,
                                    id = id,
                                    snack = false,
                                    failureReason = resolvedReason,
                                    packageName = packageName,
                                    technicalDetail = rootDetailed.details.takeIf { it.isNotBlank() }
                                )
                            )
                        }
                        return@withLock SilentInstallResult(
                            success = false,
                            failureReason = resolvedReason,
                            technicalDetail = rootDetailed.details.takeIf { it.isNotBlank() }
                        )
                    }
                }

                val finalReason = lastFailureReason ?: InstallFailureReason.SESSION_ERROR
                installLog.emitStatus(
                    AppInstallStatus(
                        success = false,
                        id = id,
                        snack = false,
                        failureReason = finalReason,
                        packageName = packageName,
                        technicalDetail = lastFailureDetail
                    )
                )
                SilentInstallResult(
                    success = false,
                    failureReason = finalReason,
                    technicalDetail = lastFailureDetail
                )
            } finally {
                tempVerifyDir?.let { scope.launch(Dispatchers.IO) { runCatching { it.deleteRecursively() } } }
            }
        }
    }

    private fun mapApkIntegrityExceptionReason(reason: ApkIntegrityException.Reason): InstallFailureReason = when (reason) {
        ApkIntegrityException.Reason.SIGNATURE_MISMATCH -> InstallFailureReason.SIGNATURE_MISMATCH
        ApkIntegrityException.Reason.HASH_MISMATCH -> InstallFailureReason.INTEGRITY_HASH_MISMATCH
        ApkIntegrityException.Reason.PACKAGE_MISMATCH -> InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH
        ApkIntegrityException.Reason.VERSION_DOWNGRADE -> InstallFailureReason.INTEGRITY_DOWNGRADE
        ApkIntegrityException.Reason.INVALID_ARCHIVE -> InstallFailureReason.INTEGRITY_INVALID_ARCHIVE
    }

    private fun tryRootInstall(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        emitSnackOnResult: Boolean,
        isSelfUpdate: Boolean = false,
        onFallbackNoticeRes: ((Int) -> Unit)? = null,
        verifiedBundle: VerifiedApkBundle? = null
    ): Boolean? {
        val result = tryRootInstallDetailed(
            id = id,
            packageName = packageName,
            parts = parts,
            emitSnackOnResult = emitSnackOnResult,
            isSelfUpdate = isSelfUpdate,
            onFallbackNoticeRes = onFallbackNoticeRes,
            verifiedBundle = verifiedBundle
        ) ?: return null
        if (result.success) return true
        val terminalReason = result.failureReason
        return if (terminalReason != null && terminalReason != InstallFailureReason.GENERIC) false else null
    }

    private fun tryRootInstallDetailed(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        emitSnackOnResult: Boolean,
        isSelfUpdate: Boolean = false,
        onFallbackNoticeRes: ((Int) -> Unit)? = null,
        verifiedBundle: VerifiedApkBundle? = null
    ): RootInstallResult? {
        if (!prefs.useRootInstaller.get()) return null
        if (!rootInstaller.isRootAvailable()) {
            runCatching {
                Log.w("SessionInstaller", "Root installer enabled, but su access is unavailable for $packageName")
            }
            if (emitSnackOnResult) {
                if (onFallbackNoticeRes != null) {
                    onFallbackNoticeRes(R.string.root_fallback_unavailable)
                } else {
                    notifyRootFallback(R.string.root_fallback_unavailable)
                }
            }
            return null
        }

        val preservedInstaller = context?.let { resolvePreservedInstallerPackage(it, packageName) }
            ?: BuildConfig.APPLICATION_ID
        val needsLowTargetBypass = verifiedBundle?.compatibility?.needsLowTargetSdkBypass
            ?: context?.let { ctx ->
                val firstFile = parts.firstNotNullOfOrNull { it.backingFile }
                if (firstFile != null) {
                    ApkCompatibilityChecker.checkStagedTarget(ctx, firstFile.parentFile ?: firstFile).needsLowTargetSdkBypass
                } else false
            } ?: false
        val rootResult = rootInstaller.executeRootInstall(
            packageName = packageName,
            parts = parts,
            installerPackageName = preservedInstaller,
            bypassLowTargetSdkBlock = needsLowTargetBypass,
            verifiedBundle = verifiedBundle
        )
        AppJournal.record(
            "Root",
            "Root install for $packageName: success=${rootResult.success}, reason=${rootResult.failureReason ?: "none"}"
        )
        if (rootResult.success) {
            installLog.emitProgress(AppInstallProgress(id, 0L))
            installLog.emitStatus(
                AppInstallStatus(
                    success = true,
                    id = id,
                    snack = emitSnackOnResult,
                    packageName = packageName,
                    isSelfUpdate = isSelfUpdate
                )
            )
            return rootResult
        }
        val terminalReason = rootResult.failureReason
        if (terminalReason != null && terminalReason != InstallFailureReason.GENERIC) {
            installLog.emitProgress(AppInstallProgress(id, 0L))
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = id,
                    snack = emitSnackOnResult,
                    failureReason = terminalReason,
                    packageName = packageName,
                    technicalDetail = rootResult.details,
                    isSelfUpdate = isSelfUpdate
                )
            )
            return rootResult
        }
        runCatching {
            Log.w("SessionInstaller", "Root installation failed for $packageName: ${rootResult.details}")
        }
        if (emitSnackOnResult) {
            if (onFallbackNoticeRes != null) {
                onFallbackNoticeRes(R.string.root_fallback_failed)
            } else {
                notifyRootFallback(R.string.root_fallback_failed)
            }
        }
        return rootResult
    }

    private fun resolveBaseTargetSdk(parts: List<InstallPart>): Int? {
        targetSdkResolverOverride?.invoke(parts)?.let { return it }
        val ctx = context ?: return null
        val apkFiles = parts.mapNotNull { it.backingFile }.filter { it.isFile && it.length() > 0L }
        if (apkFiles.isEmpty()) return null
        return ApkCompatibilityChecker.extractBaseTargetSdk(ctx, apkFiles).takeIf { it > 0 }
    }

    private fun evaluateStandardInstallerTargetSdkBlockForParts(
        parts: List<InstallPart>
    ): StandardInstallerTargetSdkBlock? {
        val targetSdk = resolveBaseTargetSdk(parts) ?: return null
        val deviceSdkInt = deviceSdkIntOverride ?: Build.VERSION.SDK_INT
        return ApkCompatibilityChecker.evaluateStandardInstallerTargetSdkBlock(
            targetSdk = targetSdk,
            deviceSdkInt = deviceSdkInt,
            usingPrivilegedBypassInstaller = false
        )
    }

    private fun buildLowTargetSdkTechnicalDetail(block: StandardInstallerTargetSdkBlock): String =
        "Standard PackageInstaller blocked low targetSdk=${block.targetSdk} on API ${block.deviceSdkInt} " +
            "(minimum required: ${block.minimumTargetSdk}, INSTALL_FAILED_DEPRECATED_SDK_VERSION). " +
            "Use Shizuku or Root (--bypass-low-target-sdk-block)."

    private fun blockIfLowTargetSdkForStandardInstaller(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        showSnack: Boolean,
        isSelfUpdate: Boolean = false
    ): Boolean {
        val block = evaluateStandardInstallerTargetSdkBlockForParts(parts) ?: return false
        val detail = buildLowTargetSdkTechnicalDetail(block)
        try {
            Log.w("SessionInstaller", detail)
        } catch (_: Throwable) {
        }
        val localizedMsg = runCatching {
            stringer?.get(R.string.install_error_low_target_sdk, block.targetSdk, block.minimumTargetSdk)
        }.getOrNull()
        val userMsg = localizedMsg
            ?: "Android blocks standard installation for apps targeting API ${block.targetSdk} " +
                "(requires API ${block.minimumTargetSdk}+ on this Android version). " +
                "Enable Shizuku or Root in Settings to bypass this restriction."
        val activeSnackBar = snackBar?.takeIf { showSnack }
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = id,
                snack = showSnack && activeSnackBar == null,
                failureReason = InstallFailureReason.LOW_TARGET_SDK_BLOCKED,
                packageName = packageName,
                userMessage = userMsg,
                technicalDetail = detail,
                isSelfUpdate = isSelfUpdate
            )
        )
        val settingsActionLabel = runCatching {
            stringer?.get(R.string.install_failure_action_installer_settings)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        activeSnackBar?.snackBar(
            scope,
            TextSnack(
                message = userMsg,
                actionLabel = settingsActionLabel,
                duration = if (settingsActionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                visualType = com.apkup.data.snack.SnackVisualType.ERROR,
                onAction = if (settingsActionLabel != null) {
                    { _navigationEvents.tryEmit(InstallerNavigationEvent.INSTALLER_SETTINGS) }
                } else {
                    null
                }
            )
        )
        return true
    }

    private fun isPlayStoreOriginApp(packageName: String): Boolean {
        playStoreOriginCheckerOverride?.let { return it(packageName) }
        val ctx = context
        if (ctx != null) {
            return PlayIntegrityProtectionDetector.isPlayStoreOriginApp(ctx, prefs, packageName)
        }
        val cleanPkg = packageName.trim()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) return false
        val persistedOrigin = runCatching {
            prefs.readOriginalInstallOriginsSafe()[cleanPkg]
        }.getOrNull()?.trim().orEmpty()
        return persistedOrigin.equals(com.apkup.data.ui.InstallOrigin.PLAY_STORE.name, ignoreCase = true) ||
            persistedOrigin == "com.android.vending"
    }

    private fun evaluateStandardInstallerPlayOriginBlock(
        packageName: String,
        allowPlayOriginFallback: Boolean
    ): String? {
        if (allowPlayOriginFallback) return null
        val shizukuConfigured = prefs.useShizukuInstaller.get()
        val rootConfigured = prefs.useRootInstaller.get()
        if (!shizukuConfigured && !rootConfigured) return null
        if (!isPlayStoreOriginApp(packageName)) return null
        val configuredInstallers = buildList {
            if (shizukuConfigured) add("Shizuku")
            if (rootConfigured) add("Root")
        }.joinToString("/")
        return "Blocked standard PackageInstaller fallback for Google Play Store app $packageName " +
            "while $configuredInstallers installer is configured, to prevent overwriting com.android.vending install origin."
    }

    private fun blockIfPlayOriginForStandardInstaller(
        id: Int,
        packageName: String,
        allowPlayOriginFallback: Boolean,
        showSnack: Boolean,
        isSelfUpdate: Boolean = false
    ): Boolean {
        val detail = evaluateStandardInstallerPlayOriginBlock(
            packageName = packageName,
            allowPlayOriginFallback = allowPlayOriginFallback
        ) ?: return false
        try {
            Log.w("SessionInstaller", detail)
        } catch (_: Throwable) {
        }
        AppJournal.record("Security", detail)
        val localizedMsg = runCatching {
            stringer?.get(R.string.install_failure_play_origin_fallback_blocked, packageName)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val userMsg = localizedMsg
            ?: "Blocked standard installer fallback for Google Play Store app $packageName to protect its Play Store origin. " +
                "Re-enable Shizuku/Root or update via Google Play Store."
        val activeSnackBar = snackBar?.takeIf { showSnack }
        installLog.emitStatus(
            AppInstallStatus(
                success = false,
                id = id,
                snack = showSnack && activeSnackBar == null,
                failureReason = InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED,
                packageName = packageName,
                userMessage = userMsg,
                technicalDetail = detail,
                isSelfUpdate = isSelfUpdate
            )
        )
        val settingsActionLabel = runCatching {
            stringer?.get(R.string.install_failure_action_installer_settings)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        activeSnackBar?.snackBar(
            scope,
            TextSnack(
                message = userMsg,
                actionLabel = settingsActionLabel,
                duration = if (settingsActionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                visualType = com.apkup.data.snack.SnackVisualType.ERROR,
                onAction = if (settingsActionLabel != null) {
                    { _navigationEvents.tryEmit(InstallerNavigationEvent.INSTALLER_SETTINGS) }
                } else {
                    null
                }
            )
        )
        return true
    }

    private fun notifyShizukuFallback(messageRes: Int) {
        onFallbackNotice?.invoke(messageRes)
        val snack = snackBar ?: return
        val str = stringer ?: return
        val actionLabel = runCatching { str.get(R.string.shizuku_setup_title) }.getOrNull()?.takeIf { it.isNotBlank() }
        snack.snackBar(
            scope,
            TextSnack(
                message = str.get(messageRes),
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                visualType = com.apkup.data.snack.SnackVisualType.WARNING,
                onAction = if (actionLabel != null) {
                    { _navigationEvents.tryEmit(InstallerNavigationEvent.SHIZUKU_SETUP) }
                } else {
                    null
                }
            )
        )
    }

    private fun notifyRootFallback(messageRes: Int) {
        onFallbackNotice?.invoke(messageRes)
        val snack = snackBar ?: return
        val str = stringer ?: return
        val actionLabel = runCatching { str.get(R.string.install_failure_action_installer_settings) }.getOrNull()?.takeIf { it.isNotBlank() }
        snack.snackBar(
            scope,
            TextSnack(
                message = str.get(messageRes),
                actionLabel = actionLabel,
                duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short,
                visualType = com.apkup.data.snack.SnackVisualType.WARNING,
                onAction = if (actionLabel != null) {
                    { _navigationEvents.tryEmit(InstallerNavigationEvent.INSTALLER_SETTINGS) }
                } else {
                    null
                }
            )
        )
    }

    fun getShizukuSetupStatus(): ShizukuSetupStatus {
        val isInstalled = runCatching { shizukuBridge.isPackageInstalled() }.getOrDefault(false)
        val isBinderRunning = runCatching { shizukuBridge.pingBinder() }.getOrDefault(false)
        val isPermissionGranted = isBinderRunning && runCatching {
            shizukuBridge.isPermissionGranted()
        }.getOrDefault(false)

        return ShizukuSetupStatus(
            isInstalled = isInstalled,
            isBinderRunning = isBinderRunning,
            isPermissionGranted = isPermissionGranted
        )
    }

    fun isShizukuReady(): Boolean =
        prefs.useShizukuInstaller.get() && getShizukuSetupStatus().isReady

    @JvmOverloads
    fun testRootAvailability(forceRefresh: Boolean = false, interactive: Boolean = false): Boolean =
        rootInstaller.isRootAvailable(forceRefresh = forceRefresh, interactive = interactive)

    fun invalidateRootCache() {
        rootInstaller.invalidateRootAvailabilityCache()
    }

    fun isRootReady(): Boolean =
        prefs.useRootInstaller.get() && testRootAvailability()

    suspend fun isRootReadyAsync(forceRefresh: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        prefs.useRootInstaller.get() && testRootAvailability(forceRefresh = forceRefresh)
    }

    fun isSilentInstallerReady(): Boolean =
        isShizukuReady() || isRootReady()

    suspend fun isSilentInstallerReadyAsync(forceRefresh: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        isShizukuReady() || isRootReadyAsync(forceRefresh = forceRefresh)
    }

    fun canRequestPackageInstalls(): Boolean {
        canRequestPackageInstallsOverride?.let { return it() }
        val ctx = context ?: return true
        return ctx.packageManager.canRequestPackageInstalls()
    }

    fun requestShizukuPermission(): Boolean = runCatching {
        if (!shizukuBridge.pingBinder()) return@runCatching false
        if (shizukuBridge.isPermissionGranted()) {
            return@runCatching true
        }
        shizukuBridge.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
        false
    }.getOrDefault(false)

    fun observeShizukuEvents(
        onPermissionResult: (Boolean) -> Unit,
        onBinderChanged: () -> Unit
    ): () -> Unit = shizukuBridge.observeEvents(onPermissionResult, onBinderChanged)

    private suspend fun ensureShizukuReadyAndAuthorized(): ShizukuAvailability = try {
        if (!shizukuBridge.pingBinder()) {
            ShizukuAvailability.NOT_RUNNING
        } else if (shizukuBridge.isPermissionGranted()) {
            ShizukuAvailability.READY
        } else {
            val granted = shizukuBridge.awaitPermissionResult(12_000L)
            if (granted) ShizukuAvailability.READY else ShizukuAvailability.PERMISSION_DENIED
        }
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (_: Throwable) {
        ShizukuAvailability.NOT_RUNNING
    }

    private inner class AndroidShizukuBridge : ShizukuBridge {
        override fun isPackageInstalled(): Boolean {
            val ctx = context ?: return false
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.packageManager.getPackageInfo(
                        SHIZUKU_PACKAGE_NAME,
                        PackageManager.PackageInfoFlags.of(0)
                    )
                } else {
                    @Suppress("DEPRECATION")
                    ctx.packageManager.getPackageInfo(SHIZUKU_PACKAGE_NAME, 0)
                }
                true
            }.getOrDefault(false)
        }

        override fun pingBinder(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

        override fun isPermissionGranted(): Boolean = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        override fun requestPermission(requestCode: Int) {
            Shizuku.requestPermission(requestCode)
        }

        override fun observeEvents(
            onPermissionResult: (Boolean) -> Unit,
            onBinderChanged: () -> Unit
        ): () -> Unit {
            val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
                if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                    onPermissionResult(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            }
            val binderReceivedListener = Shizuku.OnBinderReceivedListener {
                onBinderChanged()
            }
            val binderDeadListener = Shizuku.OnBinderDeadListener {
                onBinderChanged()
            }

            runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
            runCatching { Shizuku.addBinderReceivedListener(binderReceivedListener) }
            runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }

            return {
                runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
                runCatching { Shizuku.removeBinderReceivedListener(binderReceivedListener) }
                runCatching { Shizuku.removeBinderDeadListener(binderDeadListener) }
            }
        }

        override suspend fun awaitPermissionResult(timeoutMs: Long): Boolean =
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Boolean> { continuation ->
                    val listener = object : Shizuku.OnRequestPermissionResultListener {
                        override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                                Shizuku.removeRequestPermissionResultListener(this)
                                if (continuation.isActive) {
                                    continuation.resume(grantResult == PackageManager.PERMISSION_GRANTED)
                                }
                            }
                        }
                    }
                    Shizuku.addRequestPermissionResultListener(listener)
                    continuation.invokeOnCancellation {
                        runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
                    }
                    Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                }
            } ?: false

        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean
        ): Boolean = installWithShizuku(id, packageName, parts, allowDowngrade, verifiedBundle = null)

        override fun executeShizukuInstall(
            id: Int,
            packageName: String,
            parts: List<InstallPart>,
            allowDowngrade: Boolean,
            verifiedBundle: VerifiedApkBundle?
        ): Boolean = installWithShizuku(id, packageName, parts, allowDowngrade, verifiedBundle = verifiedBundle)
    }

    /**
     * Resolves the original `installingPackageName` for `packageName` so Shizuku/Root updates preserve
     * the app's existing Play Store / F-Droid / Droid-ify install origin (F-12a).
     */
    private fun resolvePreservedInstallerPackage(ctx: Context, targetPackageName: String): String {
        val existing = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = ctx.packageManager.getInstallSourceInfo(targetPackageName)
                val candidates = buildList {
                    info.installingPackageName?.let { add(it) }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        info.updateOwnerPackageName?.let { add(it) }
                    }
                    info.initiatingPackageName?.let { add(it) }
                    info.originatingPackageName?.let { add(it) }
                }
                candidates.firstOrNull { pkg ->
                    ApkIntegrityVerifier.isValidPackageName(pkg) &&
                        !com.apkup.data.ui.isSelfOrGenericInstallerPackage(pkg)
                }
            } else {
                @Suppress("DEPRECATION")
                ctx.packageManager.getInstallerPackageName(targetPackageName)
                    ?.takeIf {
                        ApkIntegrityVerifier.isValidPackageName(it) &&
                            !com.apkup.data.ui.isSelfOrGenericInstallerPackage(it)
                    }
            }
        }.getOrNull()

        if (existing != null) {
            return existing
        }

        val persistedOrigin = prefs.readOriginalInstallOriginsSafe()[targetPackageName]
        val persistedPkg = mapPersistedOriginToInstallerPackage(persistedOrigin)
        if (persistedPkg != null && ApkIntegrityVerifier.isValidPackageName(persistedPkg)) {
            return persistedPkg
        }

        return ctx.packageName
    }

    private fun mapPersistedOriginToInstallerPackage(persistedOrigin: String?): String? {
        val raw = persistedOrigin?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return when (raw.uppercase(java.util.Locale.ROOT)) {
            com.apkup.data.ui.InstallOrigin.PLAY_STORE.name -> "com.android.vending"
            com.apkup.data.ui.InstallOrigin.FDROID.name -> "org.fdroid.fdroid"
            com.apkup.data.ui.InstallOrigin.APKMIRROR.name -> "com.apkmirror.helper.prod"
            else -> raw.takeIf {
                ApkIntegrityVerifier.isValidPackageName(it) &&
                    !com.apkup.data.ui.isSelfOrGenericInstallerPackage(it)
            }
        }
    }

    internal fun buildShizukuInstallCreateArgs(
        packageName: String,
        totalBytes: Long,
        installerPackageName: String?,
        allowDowngrade: Boolean = false,
        bypassLowTargetSdkBlock: Boolean = false,
        userId: Int = userIdProvider()
    ): Array<String> = PrivilegedPmCommandBuilder.buildInstallCreateArgs(
        userId = userId,
        totalSizeBytes = totalBytes,
        installerPackageName = installerPackageName,
        targetPackageName = packageName,
        allowDowngrade = allowDowngrade,
        bypassLowTargetSdkBlock = bypassLowTargetSdkBlock
    ).toTypedArray()

    private fun installWithShizuku(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        allowDowngrade: Boolean = false,
        verifiedBundle: VerifiedApkBundle? = null
    ): Boolean {
        val ctx = requireNotNull(context) { "Android Context required for native Shizuku install" }
        if (!ApkIntegrityVerifier.isValidPackageName(packageName)) {
            throw SecurityException("Invalid packageName '$packageName' rejected before Shizuku execution")
        }
        val userId = userIdProvider()
        if (userId < 0) {
            throw SecurityException("Invalid Android userId '$userId' rejected before Shizuku execution")
        }
        val binder = Shizuku.getBinder() ?: throw IOException("Shizuku binder unavailable")
        val shizukuService = IShizukuService.Stub.asInterface(binder)
            ?: throw IOException("IShizukuService unavailable")

        val tempDir = File(ctx.cacheDir, "shizuku_staging_${id}_${UUID.randomUUID()}").apply { mkdirs() }
        try {
            var totalBytes = 0L
            val usedNames = HashSet<String>(parts.size)
            val stagedFiles = parts.mapIndexed { index, part ->
                val safeFileName = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedNames)
                val existingBacking = part.backingFile
                if (existingBacking != null && existingBacking.isFile && existingBacking.length() > 0L) {
                    val fileSize = existingBacking.length()
                    if (fileSize > Downloader.MAX_APK_DOWNLOAD_BYTES - totalBytes) {
                        throw IOException(
                            "Shizuku staged APK payload exceeds maximum allowed size (${Downloader.MAX_APK_DOWNLOAD_BYTES} bytes)"
                        )
                    }
                    totalBytes += fileSize
                    installLog.emitProgress(AppInstallProgress(id, totalBytes))
                    safeFileName to existingBacking
                } else {
                    val rawStream = part.openStream()
                        ?: throw IOException("Download stream returned null for $packageName (part $safeFileName)")
                    val partFile = File(tempDir, safeFileName)
                    rawStream.use { input ->
                        partFile.outputStream().use { output ->
                            totalBytes += input.copyToAndNotify(
                                out = output,
                                id = id,
                                installLog = installLog,
                                total = totalBytes,
                                maxTotalBytes = Downloader.MAX_APK_DOWNLOAD_BYTES
                            )
                            output.flush()
                        }
                    }
                    if (partFile.length() <= 0L) {
                        throw IOException("Downloaded empty APK split for $packageName ($safeFileName)")
                    }
                    safeFileName to partFile
                }
            }

            val canReuseVerifiedBundle = verifiedBundle != null &&
                verifiedBundle.matchesParts(
                    packageName = packageName,
                    parts = parts,
                    allowDowngrade = allowDowngrade,
                    requireInstalledVerification = true
                )

            // Re-verify staged files right before privileged shell install when no VerifiedApkBundle
            // is available; when VerifiedApkBundle is supplied, enforce TOCTOU integrity inline via
            // StreamingSha256InputStream during pm install-write right before pm install-commit.
            if (!canReuseVerifiedBundle) {
                ApkIntegrityVerifier.verifyStagedApkFiles(
                    context = ctx,
                    expectedPackageName = packageName,
                    stagedFiles = stagedFiles.map { (_, f) -> f to null },
                    allowDowngrade = allowDowngrade
                )
            }

            val expectedDigests = buildMap<String, Pair<Long, String>> {
                stagedFiles.forEachIndexed { idx, (safeEntryName, f) ->
                    val pinned = if (canReuseVerifiedBundle) verifiedBundle!!.findArtifactFor(f) else null
                    val sha = pinned?.sha256 ?: ApkIntegrityVerifier.normalizeSha256Hex(parts.getOrNull(idx)?.expectedSha256)
                    if (sha != null) {
                        put(safeEntryName, (pinned?.sizeBytes ?: f.length()) to sha)
                    }
                }
            }

            // Bind the full install session to the expected package without inheriting old APKs.
            val installerPkg = resolvePreservedInstallerPackage(ctx, packageName)
            val needsLowTargetBypass = if (canReuseVerifiedBundle) {
                verifiedBundle!!.compatibility?.needsLowTargetSdkBypass
                    ?: stagedFiles.firstOrNull()?.second?.let { f ->
                        ApkCompatibilityChecker.checkStagedTarget(ctx, f.parentFile ?: f).needsLowTargetSdkBypass
                    }
                    ?: false
            } else {
                stagedFiles.firstOrNull()?.second?.let { f ->
                    ApkCompatibilityChecker.checkStagedTarget(ctx, f.parentFile ?: f).needsLowTargetSdkBypass
                } ?: false
            }
            val createArgs = buildShizukuInstallCreateArgs(
                packageName = packageName,
                totalBytes = totalBytes,
                installerPackageName = installerPkg,
                allowDowngrade = allowDowngrade,
                bypassLowTargetSdkBlock = needsLowTargetBypass && Build.VERSION.SDK_INT >= 34,
                userId = userId
            )

            return executeShizukuPmSession(
                stagedFiles = stagedFiles,
                createArgs = createArgs,
                processStarter = { cmd -> wrapShizukuProcess(shizukuService.newProcess(cmd, null, null)) },
                timeoutMs = TimeUnit.SECONDS.toMillis(SHIZUKU_CMD_TIMEOUT_SECONDS),
                expectedDigests = expectedDigests
            )
        } finally {
            runCatching { tempDir.deleteRecursively() }
        }
    }

    private fun wrapShizukuProcess(process: IRemoteProcess): PrivilegedProcessHandle {
        val stdinStream = runCatching { process.outputStream }.getOrNull()?.let { ParcelFileDescriptor.AutoCloseOutputStream(it) }
        val stdoutStream = runCatching { process.inputStream }.getOrNull()?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
        val stderrStream = runCatching { process.errorStream }.getOrNull()?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }
        return object : PrivilegedProcessHandle {
            override val stdin: OutputStream? = stdinStream
            override val stdout: InputStream? = stdoutStream
            override val stderr: InputStream? = stderrStream
            override fun waitForExit(): Int = process.waitFor()
            override fun destroyForcibly() {
                process.destroy()
            }
        }
    }

    /**
     * Runs a strictly whitelisted, bounded read-only `dumpsys activity <subcommand>` probe
     * via the active privileged installer (Shizuku or Root) to detect foreground / Recent apps
     * before a silent background auto-update commits.
     *
     * Never accepts arbitrary shell strings; only `"activities"` and `"recents"` are permitted.
     */
    open fun queryActivityDumpForDeferGuard(subcommand: String): String? {
        val safeSub = when (subcommand) {
            "activities", "recents" -> subcommand
            else -> return null
        }
        if (isShizukuReady()) {
            val binder = runCatching { Shizuku.getBinder() }.getOrNull() ?: return null
            val service = runCatching { IShizukuService.Stub.asInterface(binder) }.getOrNull() ?: return null
            val process = runCatching {
                service.newProcess(arrayOf("dumpsys", "activity", safeSub), null, null)
            }.getOrNull() ?: return null
            val handle = wrapShizukuProcess(process)
            return try {
                val result = PrivilegedProcessRunner.run(
                    handle = handle,
                    input = null,
                    timeoutMs = 3_000L,
                    maxStdoutChars = 65_536,
                    maxStderrChars = 0,
                    stdoutLineFilter = { line -> com.apkup.worker.AppInUseGuard.isRelevantDumpLine(safeSub, line) },
                    threadPrefix = "shizuku-dump"
                )
                if (!result.timedOut && result.exitCode == 0 && result.stdout.isNotEmpty()) result.stdout else null
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { handle.destroyForcibly() }
            }
        }
        if (isRootReady()) {
            return rootInstaller.runReadOnlyActivityDump(safeSub)
        }
        return null
    }

    @SuppressLint("RequestInstallPackagesPolicy")
    private suspend fun installWithPackageInstaller(
        id: Int,
        packageName: String,
        parts: List<InstallPart>,
        isSelfUpdate: Boolean = false,
        onTerminalFailure: ((InstallFailureReason?, String?) -> Unit)? = null
    ): Boolean {
        if (blockIfLowTargetSdkForStandardInstaller(
                id = id,
                packageName = packageName,
                parts = parts,
                showSnack = !isSelfUpdate,
                isSelfUpdate = isSelfUpdate
            )
        ) {
            onTerminalFailure?.invoke(InstallFailureReason.LOW_TARGET_SDK_BLOCKED, "Low targetSdk blocked")
            return false
        }
        if (!canRequestPackageInstalls()) {
            Log.w("SessionInstaller", "Cannot request package installs; reporting INSTALL_PERMISSION_REQUIRED.")
            val permDetail = runCatching {
                stringer?.get(R.string.permission_install_unknown_apps_title)
            }.getOrNull() ?: "Install unknown apps permission required"
            installLog.emitStatus(
                AppInstallStatus(
                    success = false,
                    id = id,
                    snack = true,
                    failureReason = InstallFailureReason.INSTALL_PERMISSION_REQUIRED,
                    packageName = packageName,
                    userMessage = permDetail,
                    technicalDetail = "REQUEST_INSTALL_PACKAGES denied",
                    isSelfUpdate = isSelfUpdate
                )
            )
            if (!AppLifecycleTracker.isAppInForeground) {
                val posted = permissionNotificationPosterOverride?.invoke(id, packageName)
                    ?: context?.let { postInstallPermissionNotification(it, id, packageName) }
                    ?: false
                if (!posted) {
                    Log.w("SessionInstaller", "Install permission notification not posted for $packageName (notifications disabled or unavailable).")
                }
            }
            onTerminalFailure?.invoke(InstallFailureReason.INSTALL_PERMISSION_REQUIRED, "REQUEST_INSTALL_PACKAGES denied")
            return false
        }
        val ctx = requireNotNull(context) { "Android Context required for PackageInstaller" }
        val packageInstaller: PackageInstaller = ctx.packageManager.packageInstaller
        val knownTotalSize = parts.filter { it.sizeBytes > 0L }.sumOf { it.sizeBytes }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setOriginatingUid(Process.myUid())
            if (knownTotalSize > 0L) {
                setSize(knownTotalSize)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
            }
            // Note: setRequestUpdateOwnership(true) intentionally omitted per user decision F-12b
        }

        val sessionToken = UUID.randomUUID().toString()

        return suspendCancellableCoroutine { continuation ->
            val receiverUnregistered = AtomicBoolean(false)
            val callbackUnregistered = AtomicBoolean(false)
            val terminalHandled = AtomicBoolean(false)

            lateinit var receiver: BroadcastReceiver
            lateinit var callback: PackageInstaller.SessionCallback

            fun safeUnregisterReceiver() {
                if (receiverUnregistered.compareAndSet(false, true)) {
                    runCatching { ctx.unregisterReceiver(receiver) }
                }
            }

            fun safeUnregisterCallback() {
                if (callbackUnregistered.compareAndSet(false, true)) {
                    runCatching { packageInstaller.unregisterSessionCallback(callback) }
                }
            }

            var createdSessionId: Int? = null
            val mainHandler = Handler(Looper.getMainLooper())
            val pendingFailureRunnable = AtomicReference<Runnable?>(null)

            fun cancelPendingFailureRunnable() {
                pendingFailureRunnable.getAndSet(null)?.let { runnable ->
                    runCatching { mainHandler.removeCallbacks(runnable) }
                }
            }

            fun cancelConfirmNotification() {
                runCatching {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(NOTIFICATION_ID_CONFIRM_BASE + id)
                }
            }

            fun completeOnce(
                success: Boolean,
                abandonIfFailed: Boolean = false,
                failureReason: InstallFailureReason? = null,
                technicalDetail: String? = null,
                conflictingPackageName: String? = null
            ) {
                if (terminalHandled.compareAndSet(false, true)) {
                    cancelPendingFailureRunnable()
                    val sessId = createdSessionId
                    if (sessId != null) {
                        activeSessions.remove(id, sessId)
                        if (!success && abandonIfFailed) {
                            runCatching { packageInstaller.abandonSession(sessId) }
                        }
                    } else {
                        activeSessions.remove(id)
                    }
                    cancelConfirmNotification()
                    if (!success) {
                        onTerminalFailure?.invoke(failureReason, technicalDetail)
                    }
                    installLog.emitStatus(
                        AppInstallStatus(
                            success = success,
                            id = id,
                            snack = true,
                            failureReason = if (success) null else failureReason,
                            packageName = packageName,
                            technicalDetail = if (success) null else technicalDetail?.takeIf { it.isNotBlank() },
                            conflictingPackageName = if (success) null else conflictingPackageName?.trim()?.takeIf { it.isNotBlank() },
                            isSelfUpdate = isSelfUpdate
                        )
                    )
                    safeUnregisterReceiver()
                    safeUnregisterCallback()
                    if (continuation.isActive) {
                        continuation.resume(success)
                    }
                }
            }

            receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, @SuppressLint("UnsafeIntentLaunch") intent: Intent?) {
                    if (intent == null) return
                    // Cryptographic per-session token verification (HIGH-02)
                    val receivedToken = intent.getStringExtra(EXTRA_SESSION_TOKEN)
                    if (receivedToken != sessionToken) {
                        Log.w("InstallerReceiver", "Ignored broadcast with invalid or missing session token")
                        return
                    }

                    if (intent.action == "$INSTALL_CANCEL_ACTION.$id") {
                        completeOnce(success = false, abandonIfFailed = true, failureReason = InstallFailureReason.ABORTED)
                        return
                    }

                    // Explicit key presence check — never allow missing EXTRA_STATUS to default to 0 (STATUS_SUCCESS)!
                    val extras = intent.extras
                    if (extras == null || !extras.containsKey(PackageInstaller.EXTRA_STATUS)) {
                        Log.w("InstallerReceiver", "Ignored PackageInstaller callback missing EXTRA_STATUS")
                        return
                    }

                    val status = extras.getInt(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
                    val message = extras.getString(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    val otherPackageName = extras.getString(PackageInstaller.EXTRA_OTHER_PACKAGE_NAME)
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                    when (status) {
                        PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                            installLog.currentInstallId = id
                            val confirmIntent = intent.getIntentExtra()
                            handlePendingUserAction(
                                context = context,
                                id = id,
                                packageName = packageName,
                                confirmIntent = confirmIntent,
                                sessionToken = sessionToken,
                                onFailure = { reason, detail ->
                                    completeOnce(
                                        success = false,
                                        abandonIfFailed = true,
                                        failureReason = reason,
                                        technicalDetail = detail
                                    )
                                }
                            )
                        }
                        PackageInstaller.STATUS_SUCCESS -> {
                            completeOnce(success = true)
                        }
                        else -> {
                            Log.e(
                                "InstallerReceiver",
                                "PackageInstaller failure ($status: $message" +
                                    if (otherPackageName != null) ", otherPackage=$otherPackageName)" else ")"
                            )
                            val fallbackDetail = if (otherPackageName != null) {
                                "PackageInstaller status=$status ($otherPackageName)"
                            } else {
                                "PackageInstaller status=$status"
                            }
                            completeOnce(
                                success = false,
                                abandonIfFailed = true,
                                failureReason = resolveInstallFailureReason(status, message),
                                technicalDetail = message?.takeIf { it.isNotBlank() } ?: fallbackDetail,
                                conflictingPackageName = otherPackageName
                            )
                        }
                    }
                }
            }

            callback = object : PackageInstaller.SessionCallback() {
                override fun onBadgingChanged(sessionId: Int) {}
                override fun onActiveChanged(sessionId: Int, active: Boolean) {}
                override fun onCreated(sessionId: Int) {}
                override fun onProgressChanged(sessionId: Int, p: Float) {}
                override fun onFinished(sessionId: Int, success: Boolean) {
                    if (createdSessionId != null && sessionId == createdSessionId) {
                        if (success) {
                            completeOnce(true)
                        } else if (!terminalHandled.get()) {
                            cancelPendingFailureRunnable()
                            val failureRunnable = Runnable {
                                pendingFailureRunnable.set(null)
                                completeOnce(
                                    success = false,
                                    abandonIfFailed = false,
                                    failureReason = InstallFailureReason.SESSION_ERROR,
                                    technicalDetail = "PackageInstaller session finished unsuccessfully (sessionId=$sessionId)"
                                )
                            }
                            pendingFailureRunnable.set(failureRunnable)
                            mainHandler.postDelayed(failureRunnable, 600L)
                        }
                    }
                }
            }

            val filter = IntentFilter().apply {
                addAction("$INSTALL_ACTION.$id")
                addAction("$INSTALL_CANCEL_ACTION.$id")
            }
            ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            packageInstaller.registerSessionCallback(callback, mainHandler)

            var committed = false

            continuation.invokeOnCancellation {
                terminalHandled.set(true)
                cancelPendingFailureRunnable()
                cancelConfirmNotification()
                safeUnregisterReceiver()
                safeUnregisterCallback()
                createdSessionId?.let { sessId ->
                    activeSessions.remove(id, sessId)
                    scope.launch(Dispatchers.IO) {
                        runCatching { packageInstaller.abandonSession(sessId) }
                    }
                } ?: activeSessions.remove(id)
            }

            try {
                val sessionId = packageInstaller.createSession(params)
                createdSessionId = sessionId
                activeSessions[id] = sessionId
                packageInstaller.openSession(sessionId).use { session ->
                    writeVerifiedPartsToSession(
                        id = id,
                        packageName = packageName,
                        parts = parts,
                        installLog = installLog,
                        openWrite = { safePartName, partSize ->
                            session.openWrite(safePartName, 0, partSize)
                        },
                        fsync = { output ->
                            session.fsync(output)
                        }
                    )

                    val broadcastIntent = Intent("$INSTALL_ACTION.$id").apply {
                        setPackage(ctx.packageName)
                        putExtra(EXTRA_APP_ID, id)
                        putExtra(EXTRA_SESSION_TOKEN, sessionToken)
                    }
                    val pending = PendingIntent.getBroadcast(
                        ctx,
                        sessionId,
                        broadcastIntent,
                        FLAG_UPDATE_CURRENT or FLAG_MUTABLE
                    )
                    session.commit(pending.intentSender)
                    committed = true
                }
            } catch (error: Throwable) {
                terminalHandled.set(true)
                cancelPendingFailureRunnable()
                cancelConfirmNotification()
                safeUnregisterReceiver()
                safeUnregisterCallback()
                createdSessionId?.let { sessId ->
                    activeSessions.remove(id, sessId)
                    if (!committed) {
                        runCatching { packageInstaller.abandonSession(sessId) }
                    }
                } ?: activeSessions.remove(id)
                throw error
            }
        }
    }

    internal fun handlePendingUserAction(
        context: Context,
        id: Int,
        packageName: String,
        confirmIntent: Intent?,
        sessionToken: String,
        isAppInForeground: Boolean = AppLifecycleTracker.isAppInForeground,
        resolveSystemActivity: (Intent) -> Boolean = { intent ->
            runCatching {
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY)
            }.getOrNull() != null
        },
        launchForegroundActivity: (Intent) -> Unit = { intent ->
            val balBundle = buildBackgroundActivityLaunchOptions()
            val launchCtx = context.applicationContext ?: context
            if (balBundle != null) {
                launchCtx.startActivity(intent, balBundle)
            } else {
                launchCtx.startActivity(intent)
            }
        },
        postNotification: (Intent) -> Boolean = { intent ->
            postConfirmationNotification(context, id, packageName, intent, sessionToken)
        },
        notificationBlockStateResolver: () -> NotificationBlockState = {
            resolveConfirmNotificationBlockState(context)
        },
        onFailure: (InstallFailureReason, String) -> Unit
    ) {
        if (confirmIntent == null) {
            runCatching { Log.e("InstallerReceiver", "STATUS_PENDING_USER_ACTION received with null confirmIntent") }
            onFailure(
                InstallFailureReason.CONFIRMATION_FAILED,
                "STATUS_PENDING_USER_ACTION received without EXTRA_INTENT"
            )
            return
        }

        // Verify confirmIntent resolves strictly to a system Activity (HIGH-03 defense against FLAG_MUTABLE hijack)
        if (!resolveSystemActivity(confirmIntent)) {
            runCatching { Log.e("InstallerReceiver", "Blocked non-system EXTRA_INTENT in PackageInstaller callback!") }
            onFailure(
                InstallFailureReason.CONFIRMATION_FAILED,
                "Blocked non-system confirmation intent (MATCH_SYSTEM_ONLY check failed)"
            )
            return
        }

        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (isAppInForeground) {
            scope.launch(Dispatchers.Main) {
                runCatching {
                    launchForegroundActivity(confirmIntent)
                }.onFailure { error ->
                    runCatching { Log.w("InstallerReceiver", "Direct foreground launch failed ($error); trying notification") }
                    if (!postNotification(confirmIntent)) {
                        val blockState = notificationBlockStateResolver()
                        val detail = buildString {
                            append("Confirmation prompt launch failed (")
                            append(error.javaClass.simpleName)
                            if (!error.message.isNullOrBlank()) {
                                append(": ")
                                append(error.message)
                            }
                            append(") and fallback notification could not be posted")
                            when (blockState) {
                                NotificationBlockState.CONFIRM_CHANNEL_BLOCKED ->
                                    append(" because notification channel '$CONFIRM_NOTIFICATION_CHANNEL_ID' is muted or blocked (IMPORTANCE_NONE)")
                                NotificationBlockState.APP_NOTIFICATIONS_DISABLED ->
                                    append(" because app notifications are disabled")
                                NotificationBlockState.ALLOWED -> Unit
                            }
                        }
                        onFailure(InstallFailureReason.CONFIRMATION_FAILED, detail)
                    }
                }
            }
        } else {
            scope.launch(Dispatchers.Main) {
                if (!postNotification(confirmIntent)) {
                    val detail = when (notificationBlockStateResolver()) {
                        NotificationBlockState.CONFIRM_CHANNEL_BLOCKED ->
                            "Background installation confirmation notification could not be posted because notification channel '$CONFIRM_NOTIFICATION_CHANNEL_ID' is muted or blocked (IMPORTANCE_NONE)"
                        NotificationBlockState.APP_NOTIFICATIONS_DISABLED ->
                            "Background installation confirmation notification could not be posted because app notifications are disabled"
                        NotificationBlockState.ALLOWED ->
                            "Background installation confirmation notification could not be posted"
                    }
                    onFailure(InstallFailureReason.CONFIRMATION_FAILED, detail)
                }
            }
        }
    }

    /**
     * Posts a high-priority install confirmation notification when backgrounded.
     * Returns `false` immediately if notifications are disabled (`POST_NOTIFICATIONS` denied)
     * or if the confirmation notification channel is muted (`NotificationManager.IMPORTANCE_NONE`),
     * preventing a 120-second silent hang per app (HIGH-16).
     */
    internal fun postConfirmationNotification(
        context: Context,
        id: Int,
        packageName: String,
        confirmIntent: Intent,
        sessionToken: String,
        notificationsEnabledOverride: (() -> Boolean)? = null,
        channelImportanceOverride: (() -> Int?)? = null
    ): Boolean {
        when (resolveConfirmNotificationBlockState(context, notificationsEnabledOverride, channelImportanceOverride)) {
            NotificationBlockState.APP_NOTIFICATIONS_DISABLED -> {
                runCatching {
                    Log.w("SessionInstaller", "Notifications disabled while app is in background; failing fast instead of hanging.")
                }
                return false
            }
            NotificationBlockState.CONFIRM_CHANNEL_BLOCKED -> {
                runCatching {
                    Log.w(
                        "SessionInstaller",
                        "Notification channel $CONFIRM_NOTIFICATION_CHANNEL_ID is blocked (IMPORTANCE_NONE) while app is in background; failing fast instead of hanging."
                    )
                }
                return false
            }
            NotificationBlockState.ALLOWED -> Unit
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        val channel = NotificationChannel(
            CONFIRM_NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.notification_install_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_install_channel_desc)
        }
        notificationManager.createNotificationChannel(channel)

        val postCreateImportance = channelImportanceOverride?.invoke()
            ?: runCatching { notificationManager.getNotificationChannel(CONFIRM_NOTIFICATION_CHANNEL_ID)?.importance }.getOrNull()
        if (postCreateImportance == NotificationManager.IMPORTANCE_NONE) {
            runCatching {
                Log.w(
                    "SessionInstaller",
                    "Notification channel $CONFIRM_NOTIFICATION_CHANNEL_ID is blocked (IMPORTANCE_NONE) after channel check; failing fast instead of hanging."
                )
            }
            return false
        }

        val balOptions = buildBackgroundActivityLaunchOptions()
        val pendingIntent = if (balOptions != null) {
            PendingIntent.getActivity(
                context,
                id,
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                balOptions
            )
        } else {
            PendingIntent.getActivity(
                context,
                id,
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val cancelIntent = Intent("$INSTALL_CANCEL_ACTION.$id").apply {
            setPackage(context.packageName)
            putExtra(EXTRA_SESSION_TOKEN, sessionToken)
        }
        val deletePendingIntent = PendingIntent.getBroadcast(
            context,
            id,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val appName = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)

        val notification = NotificationCompat.Builder(context, CONFIRM_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(context.getString(R.string.notification_install_confirm_title, appName))
            .setContentText(context.getString(R.string.notification_install_confirm_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setDeleteIntent(deletePendingIntent)
            .build()

        notificationManager.notify(NOTIFICATION_ID_CONFIRM_BASE + id, notification)
        return true
    }

    /**
     * Posts a single, deduplicated BAL-safe notification when the standard installer fallback
     * needs `REQUEST_INSTALL_PACKAGES` while ApkUp is in the background.
     * Returns `false` immediately if notifications or the confirmation channel are disabled.
     */
    internal fun postInstallPermissionNotification(
        context: Context,
        id: Int,
        packageName: String,
        notificationsEnabledOverride: (() -> Boolean)? = null,
        channelImportanceOverride: (() -> Int?)? = null
    ): Boolean {
        when (resolveConfirmNotificationBlockState(context, notificationsEnabledOverride, channelImportanceOverride)) {
            NotificationBlockState.APP_NOTIFICATIONS_DISABLED -> {
                runCatching {
                    Log.w("SessionInstaller", "Notifications disabled while app is in background; skipping install permission notification for $packageName ($id).")
                }
                return false
            }
            NotificationBlockState.CONFIRM_CHANNEL_BLOCKED -> {
                runCatching {
                    Log.w(
                        "SessionInstaller",
                        "Notification channel $CONFIRM_NOTIFICATION_CHANNEL_ID is blocked (IMPORTANCE_NONE); skipping install permission notification for $packageName ($id)."
                    )
                }
                return false
            }
            NotificationBlockState.ALLOWED -> Unit
        }

        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        val channel = NotificationChannel(
            CONFIRM_NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.notification_install_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notification_install_channel_desc)
        }
        notificationManager.createNotificationChannel(channel)

        val postCreateImportance = channelImportanceOverride?.invoke()
            ?: runCatching { notificationManager.getNotificationChannel(CONFIRM_NOTIFICATION_CHANNEL_ID)?.importance }.getOrNull()
        if (postCreateImportance == NotificationManager.IMPORTANCE_NONE) {
            runCatching {
                Log.w(
                    "SessionInstaller",
                    "Notification channel $CONFIRM_NOTIFICATION_CHANNEL_ID is blocked (IMPORTANCE_NONE) after channel check; skipping install permission notification for $packageName ($id)."
                )
            }
            return false
        }

        val settingsIntent = buildInstallPermissionSettingsIntent(context)
        val balOptions = buildBackgroundActivityLaunchOptions()
        val pendingIntent = if (balOptions != null) {
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID_INSTALL_PERMISSION,
                settingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                balOptions
            )
        } else {
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID_INSTALL_PERMISSION,
                settingsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notificationBuilder = NotificationCompat.Builder(context, CONFIRM_NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_install)
            .setContentTitle(context.getString(R.string.notification_install_permission_title))
            .setContentText(context.getString(R.string.notification_install_permission_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .addAction(
                R.drawable.ic_install,
                context.getString(R.string.install_failure_action_install_settings),
                pendingIntent
            )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val appInfoIntent = buildAppInfoSettingsIntent(context)
            val appInfoPendingIntent = if (balOptions != null) {
                PendingIntent.getActivity(
                    context,
                    NOTIFICATION_ID_INSTALL_PERMISSION + 1,
                    appInfoIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    balOptions
                )
            } else {
                PendingIntent.getActivity(
                    context,
                    NOTIFICATION_ID_INSTALL_PERMISSION + 1,
                    appInfoIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            notificationBuilder.addAction(
                R.drawable.ic_install,
                context.getString(R.string.install_failure_action_app_info),
                appInfoPendingIntent
            )
        }

        val detailsIntent = com.apkup.ui.activity.NotificationActionTrampolineActivity.createIntent(
            context = context,
            action = UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION,
            failurePackageName = packageName
        )
        val detailsPendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_INSTALL_PERMISSION + 2,
            detailsIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        notificationBuilder.addAction(
            R.drawable.ic_install,
            context.getString(R.string.install_failure_action_error_details),
            detailsPendingIntent
        )

        val notification = notificationBuilder.build()

        notificationManager.notify(NOTIFICATION_ID_INSTALL_PERMISSION, notification)
        return true
    }

    fun finish(id: Int? = null) {
        if (id != null) {
            val sessId = activeSessions.remove(id)
            val ctx = context ?: return
            scope.launch(Dispatchers.IO) {
                if (sessId != null) {
                    runCatching {
                        ctx.packageManager.packageInstaller.abandonSession(sessId)
                    }
                }
                runCatching {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(NOTIFICATION_ID_CONFIRM_BASE + id)
                }
            }
        }
    }

    suspend fun executeRollbackInstall(
        packageName: String,
        backupTarget: File,
        cleanReinstallWithRoot: Boolean = false
    ): RollbackInstallResult = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val apkFiles = if (backupTarget.isDirectory) {
            backupTarget.listFiles { f -> f.isFile && f.name.endsWith(".apk", ignoreCase = true) && f.length() > 0L }
                ?.sortedBy { it.name }
                .orEmpty()
        } else if (backupTarget.isFile && backupTarget.length() > 0L) {
            listOf(backupTarget)
        } else {
            emptyList()
        }
        if (apkFiles.isEmpty()) {
            return@withContext RollbackInstallResult(
                success = false,
                usedRoot = false,
                details = "No backup APK files found for $packageName",
                failureReason = RollbackFailureReason.MISSING_BACKUP
            )
        }

        val backupMeta = RollbackBackupManager.readMetaForBackupTarget(backupTarget)
        val recordedHashes = backupMeta?.fileSha256.orEmpty()
        val stagedWithHashes = if (recordedHashes.isNotEmpty()) {
            apkFiles.map { file ->
                val expected = recordedHashes[file.name]
                    ?: return@withContext RollbackInstallResult(
                        success = false,
                        usedRoot = false,
                        details = "Missing SHA-256 entry in backup metadata for ${file.name}",
                        failureReason = RollbackFailureReason.INTEGRITY_FAILED
                    )
                file to expected
            }
        } else {
            apkFiles.map { it to null }
        }

        try {
            ApkIntegrityVerifier.verifyStagedApkFiles(
                context = context,
                expectedPackageName = packageName,
                stagedFiles = stagedWithHashes,
                allowDowngrade = true
            )
        } catch (sec: ApkIntegrityException) {
            val mapped = if (sec.reason == ApkIntegrityException.Reason.SIGNATURE_MISMATCH) {
                RollbackFailureReason.SIGNATURE_MISMATCH
            } else {
                RollbackFailureReason.INTEGRITY_FAILED
            }
            return@withContext RollbackInstallResult(
                success = false,
                usedRoot = false,
                details = sec.message ?: "Backup APK verification failed (${sec.reason})",
                failureReason = mapped
            )
        }

        val usedRollbackNames = HashSet<String>(stagedWithHashes.size)
        val parts = stagedWithHashes.mapIndexed { idx, (file, expectedHash) ->
            InstallPart(
                name = ApkIntegrityVerifier.uniqueSafePartFileName(file.name, idx, usedRollbackNames),
                sizeBytes = file.length(),
                expectedSha256 = expectedHash,
                backingFile = file,
                openStream = { file.inputStream() }
            )
        }

        installMutex.withLock {
            val rootUsable = prefs.useRootInstaller.get() && rootInstaller.isRootAvailable()
            if (rootUsable) {
                val preservedInstaller = context?.let { resolvePreservedInstallerPackage(it, packageName) }
                    ?: BuildConfig.APPLICATION_ID
                val needsLowTargetBypass = context?.let { ctx ->
                    ApkCompatibilityChecker.checkStagedTarget(ctx, backupTarget).needsLowTargetSdkBypass
                } ?: false
                val rootRes = if (cleanReinstallWithRoot) {
                    rootInstaller.executeCleanRootRollback(
                        packageName = packageName,
                        parts = parts,
                        installerPackageName = preservedInstaller,
                        bypassLowTargetSdkBlock = needsLowTargetBypass
                    )
                } else {
                    rootInstaller.executeRootInstall(
                        packageName = packageName,
                        parts = parts,
                        installerPackageName = preservedInstaller,
                        allowDowngrade = true,
                        bypassLowTargetSdkBlock = needsLowTargetBypass
                    )
                }
                AppJournal.record(
                    "Rollback",
                    "Root rollback for $packageName (clean=$cleanReinstallWithRoot): success=${rootRes.success}"
                )
                val mappedRootReason = if (rootRes.success) {
                    null
                } else if (rootRes.details.startsWith("pm uninstall failed", ignoreCase = true)) {
                    if (rootRes.failureReason == InstallFailureReason.INSTALL_TIMEOUT) {
                        RollbackFailureReason.TIMEOUT
                    } else {
                        RollbackFailureReason.UNINSTALL_FAILED
                    }
                } else {
                    mapInstallReasonToRollbackReason(rootRes.failureReason, rootRes.details)
                }
                return@withLock RollbackInstallResult(
                    success = rootRes.success,
                    usedRoot = true,
                    canFallbackToCleanRoot = !cleanReinstallWithRoot && !rootRes.success,
                    details = rootRes.details,
                    failureReason = mappedRootReason
                )
            }

            val syntheticId = (packageName.hashCode() and 0x7FFFFFFF).coerceAtLeast(1)
            var shizukuErr: String? = null
            if (prefs.useShizukuInstaller.get() && ensureShizukuReadyAndAuthorized() == ShizukuAvailability.READY) {
                val shizukuRes = runCatching {
                    shizukuBridge.executeShizukuInstall(syntheticId, packageName, parts, allowDowngrade = true)
                }
                val shizukuEx = shizukuRes.exceptionOrNull()
                if (shizukuEx is ShizukuPmFailureException) {
                    val pmDetail = shizukuEx.message.orEmpty()
                    AppJournal.record(
                        "Rollback",
                        "Shizuku pm rollback failed for $packageName (${shizukuEx.reason}): $pmDetail"
                    )
                    return@withLock RollbackInstallResult(
                        success = false,
                        usedRoot = false,
                        details = pmDetail,
                        failureReason = mapInstallReasonToRollbackReason(shizukuEx.reason, pmDetail)
                    )
                }
                shizukuErr = shizukuEx?.message
                if (shizukuRes.getOrDefault(false)) {
                    return@withLock RollbackInstallResult(success = true, usedRoot = false)
                }
            }

            evaluateStandardInstallerPlayOriginBlock(
                packageName = packageName,
                allowPlayOriginFallback = false
            )?.let { detail ->
                AppJournal.record("Security", detail)
                return@withLock RollbackInstallResult(
                    success = false,
                    usedRoot = false,
                    details = listOfNotNull(shizukuErr?.takeIf { it.isNotBlank() }, detail).joinToString(" | "),
                    failureReason = RollbackFailureReason.PLAY_ORIGIN_BLOCKED
                )
            }

            evaluateStandardInstallerTargetSdkBlockForParts(parts)?.let { block ->
                val detail = buildLowTargetSdkTechnicalDetail(block)
                return@withLock RollbackInstallResult(
                    success = false,
                    usedRoot = false,
                    details = listOfNotNull(shizukuErr?.takeIf { it.isNotBlank() }, detail).joinToString(" | "),
                    failureReason = RollbackFailureReason.LOW_TARGET_SDK_BLOCKED
                )
            }

            var pkgInstallerReason: InstallFailureReason? = null
            var pkgInstallerDetail: String? = null
            val installOutcome = kotlinx.coroutines.withTimeoutOrNull(packageInstallerTimeoutMs) {
                val override = packageInstallerFallbackOverride ?: packageInstallerRunnerOverride
                if (override != null) {
                    override(syntheticId, packageName, parts)
                } else {
                    installWithPackageInstaller(
                        id = syntheticId,
                        packageName = packageName,
                        parts = parts,
                        onTerminalFailure = { reason, detail ->
                            pkgInstallerReason = reason
                            pkgInstallerDetail = detail
                        }
                    )
                }
            }
            val timedOut = installOutcome == null
            if (timedOut) {
                finish(syntheticId)
            }
            val ok = installOutcome ?: false
            val finalReason = when {
                ok -> null
                timedOut -> RollbackFailureReason.TIMEOUT
                pkgInstallerReason != null -> mapInstallReasonToRollbackReason(
                    pkgInstallerReason,
                    pkgInstallerDetail.orEmpty()
                )
                !canRequestPackageInstalls() -> RollbackFailureReason.PERMISSION_REQUIRED
                else -> RollbackFailureReason.INSTALLER_ERROR
            }
            val detailMsg = if (!ok) {
                when {
                    timedOut -> "PackageInstaller rollback timed out after ${packageInstallerTimeoutMs / 1000L}s"
                    !pkgInstallerDetail.isNullOrBlank() -> pkgInstallerDetail!!
                    !shizukuErr.isNullOrBlank() -> shizukuErr!!
                    !canRequestPackageInstalls() -> runCatching {
                        stringer?.get(R.string.permission_install_unknown_apps_title)
                    }.getOrNull() ?: "Install unknown apps permission required"
                    else -> ""
                }
            } else {
                ""
            }
            RollbackInstallResult(
                success = ok,
                usedRoot = false,
                details = detailMsg,
                failureReason = finalReason
            )
        }
    }

    fun checkPermission(): Boolean {
        if (isSilentInstallerReady()) return true
        val ctx = context ?: return false
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            val opened = openInstallPermissionSettings(ctx)
            if (!opened) {
                Log.w("SessionInstaller", "Unable to open install unknown apps or app details settings")
                val msg = runCatching { stringer?.get(R.string.permission_open_settings_failed) }.getOrNull()
                if (!msg.isNullOrBlank()) {
                    snackBar?.snackBar(scope, TextSnack(msg, visualType = com.apkup.data.snack.SnackVisualType.ERROR))
                }
            }
            return false
        }
        return true
    }
}

internal class ShizukuPmFailureException(
    val reason: InstallFailureReason,
    message: String,
    val errorCode: String? = null
) : IOException(message)

data class SilentInstallResult(
    val success: Boolean,
    val failureReason: InstallFailureReason? = null,
    val technicalDetail: String? = null
)

enum class RollbackFailureReason {
    MISSING_BACKUP,
    INTEGRITY_FAILED,
    SIGNATURE_MISMATCH,
    DOWNGRADE_BLOCKED,
    UNINSTALL_FAILED,
    PLAY_ORIGIN_BLOCKED,
    LOW_TARGET_SDK_BLOCKED,
    PERMISSION_REQUIRED,
    STORAGE_FULL,
    ABORTED,
    TIMEOUT,
    INSTALLER_ERROR
}

internal fun mapInstallReasonToRollbackReason(
    reason: InstallFailureReason?,
    details: String = ""
): RollbackFailureReason = when (reason) {
    InstallFailureReason.SIGNATURE_MISMATCH -> RollbackFailureReason.SIGNATURE_MISMATCH
    InstallFailureReason.INTEGRITY_INVALID_ARCHIVE,
    InstallFailureReason.INTEGRITY_HASH_MISMATCH,
    InstallFailureReason.INTEGRITY_PACKAGE_MISMATCH,
    InstallFailureReason.INTEGRITY_DOWNGRADE -> RollbackFailureReason.INTEGRITY_FAILED
    InstallFailureReason.VERSION_DOWNGRADE -> RollbackFailureReason.DOWNGRADE_BLOCKED
    InstallFailureReason.PLAY_ORIGIN_FALLBACK_BLOCKED -> RollbackFailureReason.PLAY_ORIGIN_BLOCKED
    InstallFailureReason.LOW_TARGET_SDK_BLOCKED -> RollbackFailureReason.LOW_TARGET_SDK_BLOCKED
    InstallFailureReason.INSTALL_PERMISSION_REQUIRED -> RollbackFailureReason.PERMISSION_REQUIRED
    InstallFailureReason.STORAGE_FULL -> RollbackFailureReason.STORAGE_FULL
    InstallFailureReason.ABORTED -> RollbackFailureReason.ABORTED
    InstallFailureReason.INSTALL_TIMEOUT -> RollbackFailureReason.TIMEOUT
    else -> when {
        details.contains("timed out", ignoreCase = true) ||
            details.contains("timeout", ignoreCase = true) -> RollbackFailureReason.TIMEOUT
        details.contains("VERSION_DOWNGRADE", ignoreCase = true) -> RollbackFailureReason.DOWNGRADE_BLOCKED
        details.contains("INSUFFICIENT_STORAGE", ignoreCase = true) -> RollbackFailureReason.STORAGE_FULL
        details.contains("UPDATE_INCOMPATIBLE", ignoreCase = true) -> RollbackFailureReason.SIGNATURE_MISMATCH
        else -> RollbackFailureReason.INSTALLER_ERROR
    }
}

data class RollbackInstallResult(
    val success: Boolean,
    val usedRoot: Boolean,
    val canFallbackToCleanRoot: Boolean = false,
    val details: String = "",
    val failureReason: RollbackFailureReason? = null
)

private const val EXTRA_APP_ID = "appId"
private const val EXTRA_SESSION_TOKEN = "sessionToken"

private enum class ShizukuAvailability {
    READY,
    NOT_RUNNING,
    PERMISSION_DENIED
}

internal fun writeVerifiedPartsToSession(
    id: Int,
    packageName: String,
    parts: List<InstallPart>,
    installLog: InstallLog,
    maxTotalBytes: Long = Downloader.MAX_APK_DOWNLOAD_BYTES,
    openWrite: (partName: String, sizeBytes: Long) -> OutputStream,
    fsync: (OutputStream) -> Unit = {}
): Long {
    var totalBytes = 0L
    val usedSessionNames = HashSet<String>(parts.size)
    parts.forEachIndexed { index, part ->
        val safePartName = ApkIntegrityVerifier.uniqueSafePartFileName(part.name, index, usedSessionNames)
        val rawStream = part.openStream()
            ?: throw IOException("Download stream returned null for $packageName (part $safePartName)")
        val partSize = part.backingFile
            ?.takeIf { it.isFile && it.length() > 0L }
            ?.length()
            ?: part.sizeBytes.takeIf { it > 0L }
            ?: -1L
        val expectedSha256 = ApkIntegrityVerifier.normalizeSha256Hex(part.expectedSha256)
        rawStream.use { rawInput ->
            val verifyingInput = if (expectedSha256 != null) StreamingSha256InputStream(rawInput) else null
            openWrite(safePartName, partSize).use { output ->
                totalBytes += (verifyingInput ?: rawInput).copyToAndNotify(
                    out = output,
                    id = id,
                    installLog = installLog,
                    total = totalBytes,
                    maxTotalBytes = maxTotalBytes
                )
                fsync(output)
            }
            if (verifyingInput != null) {
                // Enforce cryptographic TOCTOU check BEFORE PackageInstaller.Session.commit
                verifyingInput.verifyMatchesOrThrow(
                    expectedSha256Raw = expectedSha256!!,
                    expectedSizeBytes = partSize,
                    partName = safePartName
                )
            }
        }
    }
    return totalBytes
}

fun InputStream.copyToAndNotify(
    out: OutputStream,
    id: Int,
    installLog: InstallLog,
    total: Long,
    bufferSize: Int = DEFAULT_BUFFER_SIZE,
    maxTotalBytes: Long = Downloader.MAX_APK_DOWNLOAD_BYTES
): Long {
    require(maxTotalBytes >= 0L) { "maxTotalBytes must be non-negative" }
    val safeTotal = total.coerceAtLeast(0L)
    if (safeTotal > maxTotalBytes) {
        throw IOException("Install stream exceeds maximum allowed size ($maxTotalBytes bytes)")
    }
    var bytesCopied: Long = 0
    val buffer = ByteArray(bufferSize)
    var bytes = read(buffer)
    while (bytes >= 0) {
        if (bytes > 0) {
            val nextCopied = bytesCopied + bytes
            if (nextCopied > maxTotalBytes - safeTotal) {
                throw IOException("Install stream exceeds maximum allowed size ($maxTotalBytes bytes)")
            }
            out.write(buffer, 0, bytes)
            bytesCopied = nextCopied
            installLog.emitProgress(AppInstallProgress(id, progress = safeTotal + bytesCopied))
        }
        bytes = read(buffer)
    }
    return bytesCopied
}
