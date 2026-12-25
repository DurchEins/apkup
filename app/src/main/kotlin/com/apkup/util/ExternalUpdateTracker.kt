package com.apkup.util

import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.isPersistableStoreOrigin
import com.apkup.prefs.Prefs
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks browser-fallback updates (e.g. APKMirror browser download) so that when
 * the user returns to ApkUp with a newer installed version, the real update source
 * is automatically persisted in [Prefs.lastInstalledUpdateSources] and Update History.
 */
object ExternalUpdateTracker {
    private const val PENDING_TTL_MS = 30L * 60L * 1_000L

    data class PendingExternalUpdate(
        val packageName: String,
        val appName: String,
        val sourceName: String,
        val oldVersion: String,
        val oldVersionCode: Long,
        val targetVersion: String,
        val targetVersionCode: Long,
        val oldLastUpdateTime: Long,
        val openedAtMillis: Long = System.currentTimeMillis(),
        val installOriginName: String = "",
        val whatsNew: String = ""
    )

    private val pendingByPackage = ConcurrentHashMap<String, PendingExternalUpdate>()

    fun markOpened(
        update: AppUpdate,
        oldLastUpdateTime: Long = 0L,
        nowMillis: Long = System.currentTimeMillis(),
        prefs: Prefs? = null
    ) {
        val pkg = update.packageName.trim()
        if (pkg.isBlank()) return
        if (prefs != null && update.installOrigin.isPersistableStoreOrigin()) {
            prefs.recordOriginalInstallOriginIfAbsent(pkg, update.installOrigin)
        }
        val entry = PendingExternalUpdate(
            packageName = pkg,
            appName = update.name,
            sourceName = update.source.name,
            oldVersion = update.oldVersion,
            oldVersionCode = update.oldVersionCode,
            targetVersion = update.version,
            targetVersionCode = update.versionCode,
            oldLastUpdateTime = oldLastUpdateTime,
            openedAtMillis = nowMillis,
            installOriginName = update.installOrigin.name,
            whatsNew = sanitizeHistoryWhatsNew(update.whatsNew)
        )
        pendingByPackage[pkg] = entry
        if (prefs != null) {
            val persisted = prefs.readPendingExternalUpdatesSafe().toMutableMap()
            persisted.putAll(pendingByPackage)
            val freshOnly = persisted.filterValues { nowMillis - it.openedAtMillis <= PENDING_TTL_MS }
            prefs.writePendingExternalUpdates(freshOnly)
        }
    }

    fun hasPending(prefs: Prefs? = null, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (pendingByPackage.values.any { nowMillis - it.openedAtMillis <= PENDING_TTL_MS }) {
            return true
        }
        val persisted = prefs?.readPendingExternalUpdatesSafe().orEmpty()
        return persisted.values.any { nowMillis - it.openedAtMillis <= PENDING_TTL_MS }
    }

    fun reconcileInstalledApps(
        installedApps: List<AppInstalled>,
        prefs: Prefs,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val persisted = prefs.readPendingExternalUpdatesSafe()
        if (persisted.isNotEmpty()) {
            persisted.forEach { (pkg, entry) ->
                pendingByPackage.putIfAbsent(pkg, entry)
            }
        }
        if (pendingByPackage.isEmpty()) return 0
        val appsByPkg = installedApps.associateBy { it.packageName }
        var reconciledCount = 0
        var dirty = false

        val iterator = pendingByPackage.entries.iterator()
        while (iterator.hasNext()) {
            val (pkg, pending) = iterator.next()
            if (nowMillis - pending.openedAtMillis > PENDING_TTL_MS) {
                iterator.remove()
                dirty = true
                continue
            }
            val app = appsByPkg[pkg] ?: continue
            val versionIncreased = app.versionCode > pending.oldVersionCode ||
                (pending.oldVersion.isNotBlank() && app.version.isNotBlank() && app.version != pending.oldVersion)
            val timestampIncreased = pending.oldLastUpdateTime > 0L && app.lastUpdateTime > pending.oldLastUpdateTime
            val matchesTarget = when {
                pending.targetVersionCode > 0L && app.versionCode > 0L ->
                    app.versionCode == pending.targetVersionCode
                pending.targetVersion.isNotBlank() && app.version.isNotBlank() ->
                    app.version.trim().equals(pending.targetVersion.trim(), ignoreCase = true)
                else -> true
            }

            if (matchesTarget && (versionIncreased || timestampIncreased)) {
                iterator.remove()
                dirty = true
                val pendingOrigin = runCatching {
                    val raw = (pending.installOriginName as String?).orEmpty()
                    if (raw.isNotBlank()) InstallOrigin.valueOf(raw) else null
                }.getOrNull()
                if (pendingOrigin != null && pendingOrigin.isPersistableStoreOrigin()) {
                    prefs.recordOriginalInstallOriginIfAbsent(pkg, pendingOrigin)
                }
                prefs.recordUpdateHistory(
                    UpdateHistoryEntry(
                        packageName = pkg,
                        appName = app.name.ifBlank { pending.appName },
                        oldVersion = pending.oldVersion,
                        newVersion = app.version.ifBlank { pending.targetVersion },
                        newVersionCode = if (app.versionCode > 0L) app.versionCode else pending.targetVersionCode,
                        sourceName = pending.sourceName,
                        installModeName = UpdateInstallMode.MANUAL.name,
                        installedAtMillis = nowMillis,
                        whatsNew = sanitizeHistoryWhatsNew((pending.whatsNew as String?).orEmpty())
                    )
                )
                reconciledCount++
            }
        }
        if (dirty || persisted.isNotEmpty()) {
            val remaining = pendingByPackage.filterValues { nowMillis - it.openedAtMillis <= PENDING_TTL_MS }
            prefs.writePendingExternalUpdates(remaining)
        }
        return reconciledCount
    }

    fun snapshot(): Map<String, PendingExternalUpdate> = pendingByPackage.toMap()

    fun clear() {
        pendingByPackage.clear()
    }
}
