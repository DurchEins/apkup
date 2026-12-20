package com.apkup.automation

/**
 * Explicit broadcast contract for external automation apps (Tasker, MacroDroid, Automate,
 * Home Assistant Companion) protected by `${applicationId}.permission.AUTOMATION`.
 */
object ApkUpAutomationContract {
    const val ACTION_CHECK_UPDATES = "com.apkup.action.CHECK_UPDATES"
    const val ACTION_INSTALL_UPDATE = "com.apkup.action.INSTALL_UPDATE"
    const val ACTION_INSTALL_ALL_UPDATES = "com.apkup.action.INSTALL_ALL_UPDATES"
    const val ACTION_GET_STATUS = "com.apkup.action.GET_STATUS"

    const val EXTRA_PACKAGE_NAME = "package_name"

    const val EXTRA_RESULT_STATUS = "status"
    const val EXTRA_RESULT_MESSAGE = "message"
    const val EXTRA_PENDING_UPDATES_COUNT = "pending_updates_count"
    const val EXTRA_LAST_CHECK_EPOCH_MILLIS = "last_check_epoch_millis"

    const val RESULT_OK = 0
    const val RESULT_DENIED = 1
    const val RESULT_INVALID_ARGUMENT = 2
    const val RESULT_UNSUPPORTED_ACTION = 3
    const val RESULT_PERMISSION_REQUIRED = 4
    const val RESULT_INSTALLER_NOT_READY = 5

    const val STATUS_PERMISSION_REQUIRED = "PERMISSION_REQUIRED"
    const val STATUS_INSTALLER_NOT_READY = "INSTALLER_NOT_READY"
}

data class CachedStatusSnapshot(
    val pendingUpdatesCount: Int,
    val lastCheckEpochMillis: Long
)

data class AutomationDispatchResult(
    val resultCode: Int,
    val status: String,
    val message: String,
    val pendingUpdatesCount: Int? = null,
    val lastCheckEpochMillis: Long? = null
)
