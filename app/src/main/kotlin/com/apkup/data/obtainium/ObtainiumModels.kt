package com.apkup.data.obtainium

import com.apkup.data.repomapping.RepoBinding
import com.apkup.data.ui.CustomFDroidRepo
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

/**
 * Represents an app entry in an Obtainium export file.
 * Obtainium exports either a JSON array: [ { ... }, { ... } ]
 * or an object containing an "apps" list: { "apps": [ { ... } ], "settings": { ... } }
 */
data class ObtainiumAppEntry(
    @SerializedName("id")
    val id: String = "", // Android package name, e.g. "org.schabi.newpipe"

    @SerializedName("url")
    val url: String = "", // e.g. "https://github.com/TeamNewPipe/NewPipe"

    @SerializedName("author")
    val author: String = "",

    @SerializedName("name")
    val name: String = "",

    @SerializedName("overrideSource")
    val overrideSource: String? = null,

    @SerializedName("version")
    val version: String? = null,

    @SerializedName("preferredApkIndex")
    val preferredApkIndex: Int? = null,

    @SerializedName("additionalSettings")
    val additionalSettings: JsonElement? = null
)

/**
 * Wrapper for Obtainium full exports with a settings root object.
 */
data class ObtainiumExportContainer(
    @SerializedName("schemaVersion")
    val schemaVersion: Int? = null,

    @SerializedName("apps")
    val apps: List<ObtainiumAppEntry>? = emptyList(),

    @SerializedName("settings")
    val settings: Any? = null,

    @SerializedName("settingsObtainX")
    val settingsObtainX: Any? = null
)

/**
 * Lossless per-entry outcome for every item in an Obtainium / ObtainX export.
 */
enum class ObtainiumItemOutcome {
    IMPORTED_INSTALLED,
    IMPORTED_FDROID,
    IMPORTED_IZZY,
    WATCHLIST_CANDIDATE,
    CUSTOM_FDROID_REPO,
    DUPLICATE_CONFLICT,
    TRACK_ONLY,
    UNSUPPORTED_APKMIRROR,
    UNSUPPORTED_SOURCE,
    INVALID_PACKAGE_ID,
    INVALID_OR_UNSAFE_URL
}

enum class ObtainiumWatchedSourceType {
    GIT_FORGE,
    FDROID_OFFICIAL,
    IZZYONDROID,
    CUSTOM_FDROID_REPO
}

data class ObtainiumImportItemResult(
    val index: Int,
    val packageName: String,
    val appName: String,
    val sanitizedUrl: String,
    val host: String,
    val overrideSource: String? = null,
    val outcome: ObtainiumItemOutcome,
    val reasonDetail: String = "",
    val conflictingWithIndex: Int? = null
)

data class ObtainiumDuplicateConflict(
    val packageName: String,
    val appName: String,
    val primaryIndex: Int,
    val primarySourceLabel: String,
    val primaryUrl: String,
    val conflictingIndex: Int,
    val conflictingSourceLabel: String,
    val conflictingUrl: String,
    val isMultiSourceConflict: Boolean
)

data class ObtainiumRepoFingerprintConflict(
    val normalizedBaseUrl: String,
    val primaryName: String,
    val primaryFingerprint: String,
    val conflictingName: String,
    val conflictingFingerprint: String,
    val primaryIndex: Int,
    val conflictingIndex: Int
)

/**
 * Result details returned after an Obtainium import operation (`F-03`).
 */
data class ObtainiumImportResult(
    val totalEntries: Int = 0,
    val importedBindingsCount: Int = 0,
    val skippedCount: Int = 0,
    val importedPackages: List<String> = emptyList(),
    val detectedFDroidCount: Int = 0,
    val detectedIzzyCount: Int = 0,
    val unsupportedDomains: List<String> = emptyList(),
    val duplicateConflictsCount: Int = 0,
    val duplicateConflicts: List<ObtainiumDuplicateConflict> = emptyList(),
    val repoFingerprintConflicts: List<ObtainiumRepoFingerprintConflict> = emptyList(),
    val trackOnlyCount: Int = 0,
    val apkMirrorUnsupportedCount: Int = 0,
    val itemResults: List<ObtainiumImportItemResult> = emptyList(),
    val outcomeCounts: Map<ObtainiumItemOutcome, Int> = emptyMap(),
    val importedCustomFDroidReposCount: Int = 0
)

data class ObtainiumWatchedCandidate(
    val packageName: String,
    val appName: String,
    val repoUrl: String,
    val binding: RepoBinding? = null,
    val sourceType: ObtainiumWatchedSourceType = ObtainiumWatchedSourceType.GIT_FORGE,
    val customFDroidRepoKey: String? = null
)

data class ObtainiumMatchedApp(
    val packageName: String,
    val appName: String
)

enum class ObtainiumSkipReason {
    INVALID_PACKAGE_ID,
    UNSUPPORTED_SOURCE,
    INVALID_OR_UNSAFE_URL
}

enum class ObtainiumSkipDetail {
    NONE,
    APK_MIRROR_UNSUPPORTED,
    TRACK_ONLY
}

data class ObtainiumSkippedEntry(
    val appName: String,
    val packageId: String,
    val host: String,
    val reason: ObtainiumSkipReason,
    val detail: ObtainiumSkipDetail = ObtainiumSkipDetail.NONE
)

data class ObtainiumImportPreview(
    val totalEntries: Int = 0,
    val matchedInstalledBindings: Map<String, RepoBinding> = emptyMap(),
    val matchedInstalledNames: Map<String, String> = emptyMap(),
    val matchedFDroidInstalledApps: List<ObtainiumMatchedApp> = emptyList(),
    val matchedIzzyInstalledApps: List<ObtainiumMatchedApp> = emptyList(),
    val uninstalledCandidateApps: List<ObtainiumWatchedCandidate> = emptyList(),
    val detectedFDroidRepos: List<CustomFDroidRepo> = emptyList(),
    val skippedEntriesCount: Int = 0,
    val skippedEntries: List<ObtainiumSkippedEntry> = emptyList(),
    val preReleasePackages: Set<String> = emptySet(),
    val enableOfficialFDroid: Boolean = false,
    val enableIzzyOnDroid: Boolean = false,
    val duplicateConflicts: List<ObtainiumDuplicateConflict> = emptyList(),
    val repoFingerprintConflicts: List<ObtainiumRepoFingerprintConflict> = emptyList(),
    val itemResults: List<ObtainiumImportItemResult> = emptyList(),
    val outcomeCounts: Map<ObtainiumItemOutcome, Int> = emptyMap()
) {
    val hasAnyImportableData: Boolean
        get() = matchedInstalledBindings.isNotEmpty() ||
            matchedFDroidInstalledApps.isNotEmpty() ||
            matchedIzzyInstalledApps.isNotEmpty() ||
            uninstalledCandidateApps.isNotEmpty() ||
            detectedFDroidRepos.isNotEmpty() ||
            enableOfficialFDroid ||
            enableIzzyOnDroid

    val isReconciliationValid: Boolean
        get() = totalEntries == itemResults.size &&
            totalEntries == outcomeCounts.values.sum()
}
