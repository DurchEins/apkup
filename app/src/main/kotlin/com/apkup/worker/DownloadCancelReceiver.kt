package com.apkup.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

internal interface PendingBroadcastHandle {
    fun finish()
}

/**
 * Unexported BroadcastReceiver for instant download cancellation from system notifications
 * without triggering ForegroundServiceStartNotAllowedException on Android 14+.
 */
class DownloadCancelReceiver : BroadcastReceiver(), KoinComponent {

    companion object {
        const val ACTION_CANCEL_DOWNLOAD = "com.apkup.worker.ACTION_CANCEL_DOWNLOAD"
        const val ACTION_CANCEL_ALL = "com.apkup.worker.ACTION_CANCEL_ALL"
        const val EXTRA_UPDATE_ID = "extra_update_id"
    }

    private val coordinator: DownloadCoordinator by inject()
    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    internal var ioScopeOverride: CoroutineScope? = null
    internal var goAsyncFactory: () -> PendingBroadcastHandle? = {
        val pending = goAsync()
        if (pending != null) {
            object : PendingBroadcastHandle {
                override fun finish() {
                    pending.finish()
                }
            }
        } else {
            null
        }
    }
    internal var cancelExecutor: (String, Int) -> Unit = { action, updateId ->
        when (action) {
            ACTION_CANCEL_DOWNLOAD -> {
                if (updateId != -1) {
                    coordinator.cancelTask(updateId)
                }
            }
            ACTION_CANCEL_ALL -> {
                coordinator.cancelAll()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        val updateId = if (action == ACTION_CANCEL_DOWNLOAD) {
            intent.getIntExtra(EXTRA_UPDATE_ID, -1)
        } else {
            -1
        }
        handleCancelAction(action, updateId)
    }

    internal fun handleCancelAction(action: String?, updateId: Int = -1): Job? {
        if (action != ACTION_CANCEL_DOWNLOAD && action != ACTION_CANCEL_ALL) return null
        if (action == ACTION_CANCEL_DOWNLOAD && updateId == -1) return null

        val pendingResult = goAsyncFactory()
        val targetScope = ioScopeOverride ?: defaultScope
        return try {
            targetScope.launch(ioDispatcher) {
                try {
                    cancelExecutor(action, updateId)
                } finally {
                    runCatching { pendingResult?.finish() }
                }
            }
        } catch (_: Throwable) {
            runCatching { pendingResult?.finish() }
            null
        }
    }
}
