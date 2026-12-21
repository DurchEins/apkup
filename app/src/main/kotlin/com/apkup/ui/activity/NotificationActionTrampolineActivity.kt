package com.apkup.ui.activity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.apkup.util.UpdatesNotification
import java.util.UUID

internal data class VerifiedNotificationAction(
    val action: String,
    val failedPackages: List<String> = emptyList(),
    val failurePackageName: String? = null
)

/**
 * In-process, one-shot proof that an internal notification or widget action originated from
 * ApkUp's own non-exported [NotificationActionTrampolineActivity].
 *
 * Tokens are correlated by a random UUID in process memory so third-party apps cannot spoof
 * notification actions against the exported [MainActivity], and rapid consecutive notification
 * taps do not overwrite each other.
 */
internal object NotificationActionGate {
    const val EXTRA_ACTION_TOKEN = "com.apkup.extra.NOTIFICATION_ACTION_TOKEN"
    private const val MAX_PENDING_TOKENS = 32

    private val lock = Any()
    private val pending = LinkedHashMap<String, VerifiedNotificationAction>()

    fun mark(
        action: String,
        failedPackages: List<String> = emptyList(),
        failurePackageName: String? = null
    ): String {
        val normalizedPackages = failedPackages
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val normalizedFailurePackage = failurePackageName?.trim()?.takeIf { it.isNotEmpty() }
        val token = UUID.randomUUID().toString()
        synchronized(lock) {
            while (pending.size >= MAX_PENDING_TOKENS) {
                val oldestKey = pending.entries.firstOrNull()?.key ?: break
                pending.remove(oldestKey)
            }
            pending[token] = VerifiedNotificationAction(
                action = action,
                failedPackages = normalizedPackages,
                failurePackageName = normalizedFailurePackage
            )
        }
        return token
    }

    /**
     * Atomically consumes and returns the verified action for [token] if and only if
     * it was issued in-process for [expectedAction].
     */
    fun consume(token: String?, expectedAction: String): VerifiedNotificationAction? {
        if (token.isNullOrBlank()) return null
        synchronized(lock) {
            val entry = pending[token] ?: return null
            if (entry.action != expectedAction) return null
            pending.remove(token)
            return entry
        }
    }

    internal fun clearForTests() {
        synchronized(lock) {
            pending.clear()
        }
    }
}

/**
 * Non-exported trampoline Activity for internal notification and widget [android.app.PendingIntent]s.
 * Only ApkUp's own PendingIntents can start this Activity; it records an in-process token in
 * [NotificationActionGate] before forwarding to [MainActivity].
 */
class NotificationActionTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        val action = incoming?.action
        val isFromHistory = incoming != null &&
            (incoming.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

        if (!isFromHistory && action != null && isSupportedAction(action)) {
            val failedPackages = if (action == UpdatesNotification.RETRY_FAILED_ACTION) {
                incoming.getStringArrayListExtra(UpdatesNotification.EXTRA_FAILED_PACKAGES).orEmpty()
            } else {
                emptyList()
            }
            val failurePackageName = if (action == UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION) {
                incoming.getStringExtra(UpdatesNotification.EXTRA_FAILURE_PACKAGE)?.trim()?.takeIf { it.isNotEmpty() }
            } else {
                null
            }
            val token = NotificationActionGate.mark(
                action = action,
                failedPackages = failedPackages,
                failurePackageName = failurePackageName
            )
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    setPackage(packageName)
                    this.action = action
                    putExtra(NotificationActionGate.EXTRA_ACTION_TOKEN, token)
                    if (action == UpdatesNotification.RETRY_FAILED_ACTION && failedPackages.isNotEmpty()) {
                        putStringArrayListExtra(
                            UpdatesNotification.EXTRA_FAILED_PACKAGES,
                            ArrayList(failedPackages)
                        )
                    }
                    if (action == UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION && failurePackageName != null) {
                        putExtra(UpdatesNotification.EXTRA_FAILURE_PACKAGE, failurePackageName)
                    }
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
                }
            )
        }
        finish()
    }

    companion object {
        internal fun isSupportedAction(action: String?): Boolean =
            action == UpdatesNotification.UpdateAction ||
                action == UpdatesNotification.RETRY_FAILED_ACTION ||
                action == UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION

        fun createIntent(
            context: Context,
            action: String,
            failedPackages: List<String> = emptyList(),
            failurePackageName: String? = null
        ): Intent = Intent(context, NotificationActionTrampolineActivity::class.java).apply {
            setPackage(context.packageName)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
            this.action = action
            if (action == UpdatesNotification.RETRY_FAILED_ACTION) {
                val normalized = failedPackages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                if (normalized.isNotEmpty()) {
                    putStringArrayListExtra(
                        UpdatesNotification.EXTRA_FAILED_PACKAGES,
                        ArrayList(normalized)
                    )
                }
            }
            if (action == UpdatesNotification.OPEN_FAILURE_DETAILS_ACTION) {
                failurePackageName?.trim()?.takeIf { it.isNotEmpty() }?.let { pkg ->
                    putExtra(UpdatesNotification.EXTRA_FAILURE_PACKAGE, pkg)
                }
            }
        }
    }
}
