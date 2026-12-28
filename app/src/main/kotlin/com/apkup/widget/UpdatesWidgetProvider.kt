package com.apkup.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.work.WorkManager
import com.apkup.R
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.prefs.Prefs
import com.apkup.prefs.TinkSecurePrefsBackend
import com.apkup.ui.activity.NotificationActionTrampolineActivity
import com.apkup.util.UpdatesNotification
import com.apkup.worker.PendingBroadcastHandle
import com.apkup.worker.UpdatesWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.java.KoinJavaComponent
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

private const val WIDGET_BROADCAST_TIMEOUT_MS = 8_000L
private val widgetCoroutineExceptionHandler = CoroutineExceptionHandler { _, _ -> }

private fun BroadcastReceiver.goAsyncHandle(): PendingBroadcastHandle? {
    val pending = goAsync() ?: return null
    return object : PendingBroadcastHandle {
        override fun finish() {
            pending.finish()
        }
    }
}

class WidgetRefreshReceiver() : BroadcastReceiver() {
    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + widgetCoroutineExceptionHandler)

    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var ioScopeOverride: CoroutineScope? = null
    internal var broadcastTimeoutMs: Long = WIDGET_BROADCAST_TIMEOUT_MS
    internal var goAsyncFactory: () -> PendingBroadcastHandle? = { goAsyncHandle() }
    internal var updateWidgetDataExecutor: (Context, Boolean) -> Unit = { appContext, isChecking ->
        UpdatesWidgetProvider.updateWidgetDataSync(appContext, isChecking = isChecking)
    }
    internal var launchImmediateExecutor: (Context) -> Unit = { appContext ->
        UpdatesWorker.launchImmediate(WorkManager.getInstance(appContext))
    }

    internal constructor(
        notifyWidgetDataChanged: (Context, Boolean) -> Unit,
        launchImmediate: (Context) -> Unit = { appContext ->
            UpdatesWorker.launchImmediate(WorkManager.getInstance(appContext))
        }
    ) : this() {
        this.updateWidgetDataExecutor = notifyWidgetDataChanged
        this.launchImmediateExecutor = launchImmediate
    }

    override fun onReceive(context: Context, intent: Intent?) {
        handleRefresh(context, intent?.action)
    }

    internal fun handleRefresh(context: Context, action: String?): Job? {
        if (action != UpdatesWidgetProvider.ACTION_REFRESH_WIDGET) return null

        val appContext = context.applicationContext ?: context
        val pendingResult = goAsyncFactory()
        val finished = AtomicBoolean(false)
        val finishOnce: () -> Unit = {
            if (finished.compareAndSet(false, true)) {
                runCatching { pendingResult?.finish() }
            }
        }
        val targetScope = ioScopeOverride ?: defaultScope
        return try {
            val timeoutJob = targetScope.launch {
                delay(broadcastTimeoutMs)
                finishOnce()
            }
            targetScope.launch(ioDispatcher) {
                try {
                    try {
                        updateWidgetDataExecutor(appContext, true)
                        val launchResult = runCatching {
                            launchImmediateExecutor(appContext)
                        }
                        if (launchResult.isFailure) {
                            val failure = launchResult.exceptionOrNull()
                            if (failure is CancellationException) throw failure
                            updateWidgetDataExecutor(appContext, false)
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep broadcast completion safe if background work fails.
                    }
                } finally {
                    timeoutJob.cancel()
                    finishOnce()
                }
            }
        } catch (_: Throwable) {
            finishOnce()
            null
        }
    }
}

class UpdatesWidgetProvider : AppWidgetProvider() {
    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + widgetCoroutineExceptionHandler)

    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var ioScopeOverride: CoroutineScope? = null
    internal var broadcastTimeoutMs: Long = WIDGET_BROADCAST_TIMEOUT_MS
    internal var goAsyncFactory: () -> PendingBroadcastHandle? = { goAsyncHandle() }
    internal var updateWidgetsExecutor: (Context, AppWidgetManager, IntArray, Boolean) -> Unit =
        { appContext, appWidgetManager, appWidgetIds, isChecking ->
            updateWidgets(appContext, appWidgetManager, appWidgetIds, isChecking = isChecking)
        }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        handleUpdate(context, appWidgetManager, appWidgetIds)
    }

    internal fun handleUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ): Job? {
        if (appWidgetIds.isEmpty()) return null

        val appContext = context.applicationContext ?: context
        val idsCopy = appWidgetIds.copyOf()
        val pendingResult = goAsyncFactory()
        val finished = AtomicBoolean(false)
        val finishOnce: () -> Unit = {
            if (finished.compareAndSet(false, true)) {
                runCatching { pendingResult?.finish() }
            }
        }
        val targetScope = ioScopeOverride ?: defaultScope
        return try {
            val timeoutJob = targetScope.launch {
                delay(broadcastTimeoutMs)
                finishOnce()
            }
            targetScope.launch(ioDispatcher) {
                try {
                    try {
                        updateWidgetsExecutor(appContext, appWidgetManager, idsCopy, false)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Keep broadcast completion safe if background work fails.
                    }
                } finally {
                    timeoutJob.cancel()
                    finishOnce()
                }
            }
        } catch (_: Throwable) {
            finishOnce()
            null
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.apkup.action.WIDGET_REFRESH"

        private val defaultNotifyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + widgetCoroutineExceptionHandler)
        internal val defaultNotifyDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

        internal var notifyDispatcher: CoroutineDispatcher = defaultNotifyDispatcher
        internal var notifyScopeOverride: CoroutineScope? = null
        internal var notifyExecutor: (Context, Boolean) -> Unit = { appContext, isChecking ->
            updateWidgetDataSync(appContext, isChecking = isChecking)
        }

        fun notifyWidgetDataChanged(context: Context, isChecking: Boolean = false) {
            notifyWidgetDataChangedAsync(context, isChecking = isChecking)
        }

        internal fun notifyWidgetDataChangedAsync(context: Context, isChecking: Boolean = false): Job? {
            val appContext = context.applicationContext ?: context
            val targetScope = notifyScopeOverride ?: defaultNotifyScope
            return try {
                targetScope.launch(notifyDispatcher) {
                    try {
                        notifyExecutor(appContext, isChecking)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Preserve resilient runCatching semantics of notifyWidgetDataChanged.
                    }
                }
            } catch (_: Throwable) {
                null
            }
        }

        internal fun updateWidgetDataSync(context: Context, isChecking: Boolean = false) {
            runCatching {
                val appContext = context.applicationContext ?: context
                val manager = AppWidgetManager.getInstance(appContext)
                val ids = manager.getAppWidgetIds(ComponentName(appContext, UpdatesWidgetProvider::class.java))
                if (ids.isNotEmpty()) {
                    updateWidgets(appContext, manager, ids, isChecking = isChecking)
                }
            }
        }

        private fun updateWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            isChecking: Boolean
        ) {
            val prefs = runCatching { KoinJavaComponent.getKoin().getOrNull<Prefs>() }.getOrNull()
                ?: runCatching { Prefs(TinkSecurePrefsBackend.create(context.applicationContext)) }.getOrNull()

            val snapshot = runCatching { prefs?.readCachedSnapshotSafe() }.getOrNull()
            val updateCount = if (prefs != null) {
                countVisibleWidgetUpdates(snapshot, prefs)
            } else {
                snapshot?.updates?.count { it.oldVersionCode >= 0L } ?: 0
            }
            val lastCheckedMs = snapshot?.timestampMillis ?: 0L

            val statusText = when {
                isChecking -> context.getString(R.string.widget_updates_checking)
                lastCheckedMs <= 0L -> context.getString(R.string.widget_updates_never_checked)
                updateCount == 0 -> context.getString(R.string.widget_updates_up_to_date)
                else -> context.resources.getQuantityString(
                    R.plurals.widget_updates_available,
                    updateCount,
                    updateCount
                )
            }

            val timeText = if (lastCheckedMs > 0L) {
                val formatted = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(lastCheckedMs))
                context.getString(R.string.widget_updates_last_checked, formatted)
            } else {
                context.getString(R.string.widget_updates_tap_to_check)
            }

            val openIntent = NotificationActionTrampolineActivity.createIntent(
                context = context,
                action = UpdatesNotification.UpdateAction
            )
            val openPendingIntent = PendingIntent.getActivity(
                context,
                10,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val refreshIntent = Intent(context, WidgetRefreshReceiver::class.java).apply {
                setPackage(context.packageName)
                action = ACTION_REFRESH_WIDGET
            }
            val refreshPendingIntent = PendingIntent.getBroadcast(
                context,
                11,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val rootContentDescription = context.getString(
                R.string.widget_updates_root_cd,
                statusText,
                timeText
            )
            val refreshContentDescription = context.getString(
                if (isChecking) R.string.widget_updates_checking else R.string.widget_updates_refresh_cd
            )

            appWidgetIds.forEach { appWidgetId ->
                val views = RemoteViews(context.packageName, R.layout.widget_updates).apply {
                    setTextViewText(R.id.widget_status_title, statusText)
                    setTextViewText(R.id.widget_last_checked, timeText)
                    setContentDescription(R.id.widget_open_area, rootContentDescription)
                    setViewVisibility(R.id.widget_refresh_button, View.VISIBLE)
                    setBoolean(R.id.widget_refresh_button, "setEnabled", !isChecking)
                    setInt(R.id.widget_refresh_button, "setImageAlpha", if (isChecking) 0 else 255)
                    setContentDescription(R.id.widget_refresh_button, refreshContentDescription)
                    setViewVisibility(R.id.widget_refresh_progress, if (isChecking) View.VISIBLE else View.GONE)
                    setOnClickPendingIntent(R.id.widget_open_area, openPendingIntent)
                    setOnClickPendingIntent(R.id.widget_refresh_button, refreshPendingIntent)
                }
                appWidgetManager.updateAppWidget(appWidgetId, views)
            }
        }
    }
}

internal fun countVisibleWidgetUpdates(
    snapshot: CachedUpdateSnapshot?,
    prefs: Prefs
): Int {
    val rawUpdates = snapshot?.updates.orEmpty()
    if (rawUpdates.isEmpty()) return 0
    val versionsFilterActive = prefs.ignoreVersionsFilterActive.get()
    val appsFilterActive = prefs.ignoreAppsFilterActive.get()
    val ignoredVersionIds = if (versionsFilterActive) prefs.ignoredVersions.get().toSet() else emptySet()
    val ignoredEntries = if (versionsFilterActive) prefs.readIgnoredVersionEntriesSafe() else emptyList()
    val ignoredPackages = if (appsFilterActive) prefs.ignoredApps.get().toSet() else emptySet()
    return rawUpdates.count { dto ->
        if (dto.oldVersionCode < 0L || dto.packageName.isBlank()) return@count false
        if (dto.packageName in ignoredPackages) return@count false
        if (!prefs.isPreReleaseCandidateAllowed(dto.packageName, dto.version)) return@count false
        if (prefs.isUpdateSnoozed(dto.packageName, dto.versionCode, dto.version)) return@count false
        val computedId = "${dto.sourceName}.${dto.packageName}.${dto.versionCode}.${dto.version}".hashCode()
        val matchesEntry = ignoredEntries.any { entry ->
            entry.matchesUpdate(dto.packageName, dto.versionCode, dto.version, computedId)
        }
        computedId !in ignoredVersionIds && !matchesEntry
    }
}
