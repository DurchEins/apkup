package com.apkup.util

import com.apkup.data.ui.WatchedAppEntry
import com.google.gson.JsonObject
import com.google.gson.JsonParser

data class AppWatcherImportSummary(
    val addedEntries: List<WatchedAppEntry>,
    val updatedSeenCount: Int,
    val skippedInstalledCount: Int,
    val alreadyWatchedCount: Int
) {
    val totalProcessed: Int
        get() = addedEntries.size + updatedSeenCount + skippedInstalledCount + alreadyWatchedCount
}

object AppWatcherImporter {
    const val MAX_EXPORT_JSON_CHARS = 2 * 1024 * 1024
    private const val MAX_TITLE_LENGTH = 200
    private const val MAX_VERSION_LENGTH = 100
    private const val STATUS_DELETED = "2"

    fun isAppWatcherJson(rawJson: String): Boolean = runCatching {
        if (rawJson.length > MAX_EXPORT_JSON_CHARS) return@runCatching false
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return@runCatching false
        if (com.apkup.data.obtainium.ObtainiumManager.isObtainiumJson(trimmed)) return@runCatching false
        val root = JsonParser.parseString(trimmed)
        if (root.isJsonObject) {
            val obj = root.asJsonObject
            if (obj.has("schemaVersion") || obj.has("useApkMirror") || obj.has("customRepoBindings")) {
                return@runCatching false
            }
        }
        val arr = when {
            root.isJsonObject -> root.asJsonObject.getAsJsonArray("apps")
            root.isJsonArray -> root.asJsonArray
            else -> null
        } ?: return@runCatching false
        if (arr.size() == 0) return@runCatching false
        arr.any { el ->
            val obj = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@any false
            val hasPkg = obj.optString("packageName").isNotBlank() ||
                (obj.optString("id").isNotBlank() && (obj.has("title") || obj.has("status") || obj.has("versionCode")))
            hasPkg && obj.optString("url").isBlank()
        }
    }.getOrDefault(false)

    /**
     * Parses an App Watcher JSON export (`{ "apps": [ ... ] }`) into [WatchedAppEntry] items.
     * Skips entries with `status == "2"` (deleted in App Watcher) and separates apps that are
     * already installed on the device.
     */
    fun parseExportJson(
        rawJson: String,
        installedPackages: Set<String>,
        existingWatched: List<WatchedAppEntry>,
        nowMillis: Long = System.currentTimeMillis()
    ): AppWatcherImportSummary? = runCatching {
        if (rawJson.length > MAX_EXPORT_JSON_CHARS) return null
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        val root = JsonParser.parseString(trimmed)
        val appsArray = when {
            root.isJsonObject -> root.asJsonObject.getAsJsonArray("apps")
            root.isJsonArray -> root.asJsonArray
            else -> null
        } ?: return null

        val installedLower = installedPackages.map { it.lowercase() }.toSet()
        val existingByPkg = existingWatched.associateBy { it.packageName.lowercase() }

        val toUpsert = LinkedHashMap<String, WatchedAppEntry>()
        var updatedSeenCount = 0
        var skippedInstalled = 0
        var alreadyWatched = 0

        for (element in appsArray) {
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (obj.optString("status") == STATUS_DELETED) continue

            val pkg = obj.optString("packageName")
                .ifBlank { obj.optString("id") }
                .trim()
            if (!ApkIntegrityVerifier.isValidPackageName(pkg)) continue

            val pkgLower = pkg.lowercase()
            if (pkgLower in installedLower) {
                skippedInstalled++
                continue
            }

            val title = obj.optString("title")
                .ifBlank { obj.optString("name") }
                .trim()
                .take(MAX_TITLE_LENGTH)
                .ifEmpty { pkg }
            val versionName = obj.optString("versionName")
                .ifBlank { obj.optString("version") }
                .trim()
                .take(MAX_VERSION_LENGTH)
            val versionCode = obj.optString("versionCode").toLongOrNull()?.coerceAtLeast(0L) ?: 0L

            val existing = existingByPkg[pkgLower]
            if (existing != null) {
                val hasNewerSeen = (versionCode > existing.seenVersionCode) ||
                    (existing.seenVersion.isBlank() && versionName.isNotBlank())
                if (hasNewerSeen) {
                    toUpsert[pkgLower] = existing.copy(
                        appName = existing.appName.ifBlank { title },
                        seenVersion = versionName.ifBlank { existing.seenVersion },
                        seenVersionCode = maxOf(existing.seenVersionCode, versionCode)
                    )
                    updatedSeenCount++
                } else {
                    alreadyWatched++
                }
            } else if (pkgLower !in toUpsert) {
                toUpsert[pkgLower] = WatchedAppEntry(
                    packageName = pkg,
                    appName = title,
                    addedAtMillis = nowMillis,
                    seenVersion = versionName,
                    seenVersionCode = versionCode
                )
            }
        }

        if (toUpsert.isEmpty() && skippedInstalled == 0 && alreadyWatched == 0) {
            return null
        }

        AppWatcherImportSummary(
            addedEntries = toUpsert.values.toList(),
            updatedSeenCount = updatedSeenCount.coerceAtLeast(0),
            skippedInstalledCount = skippedInstalled,
            alreadyWatchedCount = alreadyWatched
        )
    }.getOrNull()

    private fun JsonObject.optString(key: String): String =
        runCatching {
            val el = get(key) ?: return ""
            if (el.isJsonPrimitive) el.asString.orEmpty() else ""
        }.getOrDefault("")
}
