package com.apkup.util

import com.apkup.data.ui.AppInstallProgress
import com.apkup.data.ui.AppInstallStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger


class InstallLog {

    private val status = MutableSharedFlow<AppInstallStatus>(replay = 0, extraBufferCapacity = 64)
    private val progress = MutableSharedFlow<AppInstallProgress>(replay = 0, extraBufferCapacity = 64)
    private val completedAttemptIds = ConcurrentHashMap.newKeySet<Int>()
    private val currentInstallIdRef = AtomicInteger(0)

    var currentInstallId: Int
        get() = currentInstallIdRef.get()
        set(value) {
            currentInstallIdRef.set(value)
        }

    fun status() = status.asSharedFlow()
    fun statusSubscriberCount(): Int = status.subscriptionCount.value
    fun progress() = progress.asSharedFlow()

    fun resetAttempt(id: Int) {
        if (id != 0) {
            completedAttemptIds.remove(id)
        }
    }

    fun beginInstall(id: Int) {
        currentInstallIdRef.set(id)
        completedAttemptIds.remove(id)
    }

    fun cancelInstall(id: Int, snack: Boolean = false): Boolean {
        if (id == 0) return false
        currentInstallIdRef.compareAndSet(id, 0)
        if (completedAttemptIds.add(id)) {
            return status.tryEmit(AppInstallStatus(success = false, id = id, snack = snack))
        }
        return false
    }

    fun cancelCurrentInstall() {
        val id = currentInstallIdRef.getAndSet(0)
        if (id != 0 && completedAttemptIds.add(id)) {
            status.tryEmit(AppInstallStatus(false, id, snack = true))
        }
    }

    fun emitStatus(newStatus: AppInstallStatus): Boolean {
        if (newStatus.id != 0) {
            currentInstallIdRef.compareAndSet(newStatus.id, 0)
            if (!completedAttemptIds.add(newStatus.id)) {
                return false
            }
        }
        return status.tryEmit(newStatus)
    }

    fun emitProgress(newProgress: AppInstallProgress) = progress.tryEmit(newProgress)

}
