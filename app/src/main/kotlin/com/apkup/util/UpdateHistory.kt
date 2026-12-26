package com.apkup.util

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CodebergSource
import com.apkup.data.ui.CustomFDroidSource
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.GitLabSource
import com.apkup.data.ui.IzzyOnDroidSource
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.UpdateHistoryEntry
import com.apkup.data.ui.UpdateInstallMode
import com.apkup.data.ui.cleanChangelogText
import com.apkup.data.ui.normalizeVersionString
import java.net.URLEncoder

internal const val MAX_HISTORY_WHATS_NEW_LENGTH = 2_000

internal fun sanitizeHistoryWhatsNew(
    raw: String?,
    maxLength: Int = MAX_HISTORY_WHATS_NEW_LENGTH
): String {
    val cleaned = cleanChangelogText(raw).trim()
    if (cleaned.isEmpty()) return ""
    val limit = maxLength.coerceAtLeast(1)
    if (cleaned.length <= limit) return cleaned
    if (limit == 1) return "…"
    val candidate = cleaned.substring(0, limit - 1).trimEnd()
    return "$candidate…"
}

private val GITHUB_REPO_URL_REGEX = Regex(
    "^https?://(?:www\\.)?github\\.com/([^/]+/[^/#?]+)(?:/|$)",
    RegexOption.IGNORE_CASE
)

private val GITLAB_PROJECT_URL_REGEX = Regex(
    "^(https?://[^/]+/.+?)(?:/-/releases|/uploads/|/-/jobs/|/-/packages/)",
    RegexOption.IGNORE_CASE
)

private val APKMIRROR_APP_BASE_REGEX = Regex(
    "^(https?://(?:www\\.)?apkmirror\\.com/apk/[^/]+/[^/]+)(?:/|$)",
    RegexOption.IGNORE_CASE
)

internal fun urlEncodeParam(raw: String): String =
    URLEncoder.encode(raw, "UTF-8")

internal fun buildApkMirrorReleaseSearchUrl(
    appName: String,
    packageName: String,
    oldVersion: String
): String {
    val subject = appName.trim().ifBlank { packageName.trim() }
    val cleanOld = normalizeVersionString(oldVersion)
    val query = listOf(subject, cleanOld).filter { it.isNotBlank() }.joinToString(" ")
    if (query.isBlank()) return ""
    return "https://www.apkmirror.com/?post_type=app_release&searchtype=apk&s=${urlEncodeParam(query)}"
}

internal fun resolvePreviousVersionUrl(
    packageName: String,
    appName: String,
    oldVersion: String,
    sourceName: String,
    linkUrl: String = "",
    repoBinding: RepoBinding? = null
): String {
    val trimmedUrl = linkUrl.trim()
    val cleanOld = normalizeVersionString(oldVersion)

    when {
        sourceName.equals(GitHubSource.name, ignoreCase = true) -> {
            val fromLink = GITHUB_REPO_URL_REGEX.find(trimmedUrl)?.groupValues?.getOrNull(1)
                ?.removeSuffix(".git")
                ?.trim('/')
            val fromBinding = repoBinding?.takeIf { it.isGitHub }?.repo?.trim()?.trim('/')
            val ownerRepo = fromLink?.takeIf { it.isNotBlank() } ?: fromBinding
            if (!ownerRepo.isNullOrBlank()) {
                return if (cleanOld.isNotBlank()) {
                    "https://github.com/$ownerRepo/releases?q=${urlEncodeParam(cleanOld)}"
                } else {
                    "https://github.com/$ownerRepo/releases"
                }
            }
        }

        sourceName.equals(GitLabSource.name, ignoreCase = true) -> {
            val fromBinding = repoBinding?.takeIf { it.isGitLab && it.repo.isNotBlank() }
                ?.webUrl
                ?.trimEnd('/')
            val fromLink = GITLAB_PROJECT_URL_REGEX.find(trimmedUrl)?.groupValues?.getOrNull(1)
                ?.trimEnd('/')
            val projectUrl = fromBinding ?: fromLink
            if (!projectUrl.isNullOrBlank()) {
                return "$projectUrl/-/releases"
            }
        }

        sourceName.equals(CodebergSource.name, ignoreCase = true) -> {
            val fromBinding = repoBinding?.takeIf { it.isCodeberg && it.repo.isNotBlank() }
                ?.webUrl
                ?.trimEnd('/')
            val fromLink = Regex("^(https?://[^/]+/[^/]+/[^/]+)(?:/releases|/src|/branch|/tag|$)", RegexOption.IGNORE_CASE)
                .find(trimmedUrl)?.groupValues?.getOrNull(1)
                ?.trimEnd('/')
            val projectUrl = fromBinding ?: fromLink
            if (!projectUrl.isNullOrBlank()) {
                return "$projectUrl/releases"
            }
        }

        sourceName.equals(CustomFDroidSource.name, ignoreCase = true) -> {
            if (trimmedUrl.startsWith("https://", ignoreCase = true)) {
                return trimmedUrl.substringBeforeLast('/')
            }
        }

        sourceName.equals(IzzyOnDroidSource.name, ignoreCase = true) -> {
            if (packageName.isNotBlank()) {
                return "https://apt.izzysoft.de/fdroid/index/apk/${packageName.trim()}"
            }
        }

        sourceName.equals(FDroidSource.name, ignoreCase = true) ||
            trimmedUrl.contains("f-droid.org", ignoreCase = true) -> {
            if (packageName.isNotBlank()) {
                return "https://f-droid.org/packages/${packageName.trim()}/"
            }
        }

        sourceName.equals(ApkMirrorSource.name, ignoreCase = true) -> {
            val appBase = APKMIRROR_APP_BASE_REGEX.find(trimmedUrl)?.groupValues?.getOrNull(1)
                ?.trimEnd('/')
            if (!appBase.isNullOrBlank()) {
                return "$appBase/"
            }
            return buildApkMirrorReleaseSearchUrl(
                appName = appName,
                packageName = packageName,
                oldVersion = oldVersion
            )
        }

        sourceName.equals(PlaySource.name, ignoreCase = true) -> {
            return buildApkMirrorReleaseSearchUrl(
                appName = appName,
                packageName = packageName,
                oldVersion = oldVersion
            )
        }
    }

    return buildApkMirrorReleaseSearchUrl(
        appName = appName,
        packageName = packageName,
        oldVersion = oldVersion
    )
}

internal fun buildUpdateHistoryEntry(
    update: AppUpdate,
    installMode: UpdateInstallMode,
    repoBinding: RepoBinding? = null,
    installedAtMillis: Long = System.currentTimeMillis()
): UpdateHistoryEntry {
    val linkUrl = (update.link as? Link.Url)?.link.orEmpty()
    val resolvedPrevUrl = resolvePreviousVersionUrl(
        packageName = update.packageName,
        appName = update.name,
        oldVersion = update.oldVersion,
        sourceName = update.source.name,
        linkUrl = linkUrl,
        repoBinding = repoBinding
    )
    return UpdateHistoryEntry(
        packageName = update.packageName,
        appName = update.name.ifBlank { update.packageName },
        oldVersion = update.oldVersion,
        newVersion = update.version,
        oldVersionCode = update.oldVersionCode,
        newVersionCode = update.versionCode,
        sourceName = update.source.name,
        installedAtMillis = installedAtMillis,
        installModeName = installMode.name,
        previousVersionUrl = resolvedPrevUrl,
        whatsNew = sanitizeHistoryWhatsNew(update.whatsNew)
    )
}

internal fun UpdateHistoryEntry.effectivePreviousVersionUrl(
    repoBinding: RepoBinding? = null
): String {
    if (previousVersionUrl.isNotBlank()) return previousVersionUrl
    return resolvePreviousVersionUrl(
        packageName = packageName,
        appName = appName,
        oldVersion = oldVersion,
        sourceName = sourceName,
        repoBinding = repoBinding
    )
}

internal fun formatUpdateHistoryCsv(entries: List<UpdateHistoryEntry>): String {
    fun escapeCsv(value: String): String {
        val clean = value.replace("\r", " ").replace("\n", " ")
        return if (clean.contains(',') || clean.contains('"')) {
            "\"${clean.replace("\"", "\"\"")}\""
        } else {
            clean
        }
    }
    val header = "App,Package,Old Version,New Version,Source,Mode,Installed At"
    val rows = entries.map { e ->
        val ts = if (e.installedAtMillis > 0L) {
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                .format(java.util.Date(e.installedAtMillis))
        } else ""
        listOf(
            escapeCsv(e.appName.ifBlank { e.packageName }),
            escapeCsv(e.packageName),
            escapeCsv(e.oldVersion),
            escapeCsv(e.newVersion),
            escapeCsv(e.sourceName),
            escapeCsv(e.installModeName.orEmpty()),
            escapeCsv(ts)
        ).joinToString(",")
    }
    return (listOf(header) + rows).joinToString("\n")
}

internal fun formatUpdateHistoryMarkdown(entries: List<UpdateHistoryEntry>): String {
    val header = "| App | Package | Transition | Source | Date |\n| :--- | :--- | :--- | :--- | :--- |"
    val rows = entries.map { e ->
        val name = e.appName.ifBlank { e.packageName }.replace("|", "\\|")
        val pkg = e.packageName.replace("|", "\\|")
        val transition = "${e.oldVersion} → ${e.newVersion}".replace("|", "\\|")
        val src = e.sourceName.replace("|", "\\|")
        val ts = if (e.installedAtMillis > 0L) {
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                .format(java.util.Date(e.installedAtMillis))
        } else "-"
        "| $name | $pkg | $transition | $src | $ts |"
    }
    return (listOf("# ApkUp Update History", "", header) + rows).joinToString("\n")
}

internal fun formatShareableAppList(
    apps: List<com.apkup.data.ui.AppInstalled>,
    repoUrls: Map<String, String>,
    scopeLabel: String? = null
): String {
    if (apps.isEmpty()) return ""
    val lines = apps.map { app ->
        val name = app.name.ifBlank { app.packageName }
        val ver = app.version.takeIf { it.isNotBlank() && it != "—" }?.let { " ($it)" }.orEmpty()
        val url = repoUrls[app.packageName]?.takeIf { it.isNotBlank() }
        if (url != null) {
            "• $name$ver — $url"
        } else {
            "• $name$ver — ${app.packageName}"
        }
    }
    val header = if (!scopeLabel.isNullOrBlank()) {
        "ApkUp App List — $scopeLabel (${apps.size})"
    } else {
        "ApkUp App List (${apps.size})"
    }
    return (listOf(header, "") + lines).joinToString("\n")
}

internal enum class UpdateHistoryFilterMode {
    ALL,
    WITH_BACKUP
}

internal fun filterUpdateHistoryEntries(
    entries: List<UpdateHistoryEntry>,
    query: String,
    filterMode: UpdateHistoryFilterMode,
    selectedSourceName: String?,
    hasBackup: (String) -> Boolean,
    resolveAppName: (UpdateHistoryEntry) -> String = { it.appName },
    packageNameFilter: String? = null
): List<UpdateHistoryEntry> {
    val trimmedPackageFilter = packageNameFilter?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedQuery = query.trim()
    return entries.filter { entry ->
        if (trimmedPackageFilter != null && !entry.packageName.equals(trimmedPackageFilter, ignoreCase = true)) {
            return@filter false
        }
        if (filterMode == UpdateHistoryFilterMode.WITH_BACKUP && !hasBackup(entry.packageName)) {
            return@filter false
        }
        if (selectedSourceName != null && !entry.sourceName.equals(selectedSourceName, ignoreCase = true)) {
            return@filter false
        }
        if (trimmedQuery.isEmpty()) return@filter true
        val displayName = resolveAppName(entry)
        displayName.contains(trimmedQuery, ignoreCase = true) ||
            entry.packageName.contains(trimmedQuery, ignoreCase = true) ||
            entry.oldVersion.contains(trimmedQuery, ignoreCase = true) ||
            entry.newVersion.contains(trimmedQuery, ignoreCase = true) ||
            entry.sourceName.contains(trimmedQuery, ignoreCase = true) ||
            entry.safeWhatsNew.contains(trimmedQuery, ignoreCase = true)
    }
}
