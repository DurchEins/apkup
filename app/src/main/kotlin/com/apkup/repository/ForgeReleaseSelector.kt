package com.apkup.repository

import android.os.Build
import com.apkup.data.repomapping.ReleaseAssetFilter

/**
 * Unified release selector shared across GitHub, Codeberg/Forgejo, and GitLab repositories.
 *
 * Filters drafts, enforces [PreReleasePolicy] (including tag-based pre-release checks in stable
 * mode), validates APK compatibility (asset filter, regex, device ABI, FOSS flavor preference),
 * optionally filters against an installed version, and selects the candidate with the highest
 * semantic version according to [ReleaseAssetFilter.compareVersions].
 */
object ForgeReleaseSelector {

    data class SelectionResult<R, A>(
        val release: R,
        val apk: A,
        val rawTag: String,
        val cleanVersion: String
    )

    fun isCandidateAllowed(
        preReleasePolicy: PreReleasePolicy,
        packageName: String?,
        includePreReleases: Boolean,
        isDraft: Boolean,
        isExplicitPreRelease: Boolean,
        versionOrTag: String
    ): Boolean {
        if (isDraft) return false
        val cleaned = ReleaseAssetFilter.cleanVersionString(versionOrTag)
        val effectiveTag = versionOrTag.ifBlank { cleaned }
        if (!includePreReleases) {
            return !ReleaseAssetFilter.isPreReleaseVersion(effectiveTag, isExplicitPreRelease) &&
                !ReleaseAssetFilter.isPreReleaseVersion(cleaned, isExplicitPreRelease)
        }
        if (packageName != null) {
            return preReleasePolicy.isCandidateAllowed(
                packageName = packageName,
                versionOrTag = effectiveTag,
                isExplicitPreRelease = isExplicitPreRelease
            )
        }
        return true
    }

    fun <R, A : Any> selectBest(
        releases: List<R>,
        preReleasePolicy: PreReleasePolicy,
        packageName: String?,
        includePreReleases: Boolean = packageName?.let { preReleasePolicy.shouldAllowPreReleases(it) } ?: false,
        installedVersion: String? = null,
        isDraft: (R) -> Boolean = { false },
        isExplicitPreRelease: (R) -> Boolean = { false },
        versionOrTag: (R) -> String,
        selectAsset: (R) -> A?
    ): SelectionResult<R, A>? {
        var best: SelectionResult<R, A>? = null
        for (release in releases) {
            val rawTag = versionOrTag(release)
            val cleanVersion = ReleaseAssetFilter.cleanVersionString(rawTag)
            if (!isCandidateAllowed(
                    preReleasePolicy = preReleasePolicy,
                    packageName = packageName,
                    includePreReleases = includePreReleases,
                    isDraft = isDraft(release),
                    isExplicitPreRelease = isExplicitPreRelease(release),
                    versionOrTag = rawTag.ifBlank { cleanVersion }
                )
            ) {
                continue
            }
            if (installedVersion != null && !ReleaseAssetFilter.isNewer(installedVersion, cleanVersion)) {
                continue
            }
            val apk = selectAsset(release) ?: continue
            val candidate = SelectionResult(
                release = release,
                apk = apk,
                rawTag = rawTag,
                cleanVersion = cleanVersion
            )
            val currentBest = best
            if (currentBest == null ||
                ReleaseAssetFilter.compareVersions(candidate.cleanVersion, currentBest.cleanVersion) > 0
            ) {
                best = candidate
            }
        }
        return best
    }

    fun <R, A : Any> selectBestWithAssetFilter(
        releases: List<R>,
        preReleasePolicy: PreReleasePolicy,
        packageName: String?,
        includePreReleases: Boolean = packageName?.let { preReleasePolicy.shouldAllowPreReleases(it) } ?: false,
        installedVersion: String? = null,
        assetFilter: String? = null,
        assetFilterRegex: String? = null,
        preferFossFlavor: Boolean = false,
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
        isDraft: (R) -> Boolean = { false },
        isExplicitPreRelease: (R) -> Boolean = { false },
        versionOrTag: (R) -> String,
        assetsOf: (R) -> List<A>,
        assetFilename: (A) -> String,
        isAssetValid: (A) -> Boolean = { true }
    ): SelectionResult<R, A>? = selectBest(
        releases = releases,
        preReleasePolicy = preReleasePolicy,
        packageName = packageName,
        includePreReleases = includePreReleases,
        installedVersion = installedVersion,
        isDraft = isDraft,
        isExplicitPreRelease = isExplicitPreRelease,
        versionOrTag = versionOrTag,
        selectAsset = { release ->
            val validAssets = assetsOf(release).filter(isAssetValid)
            ReleaseAssetFilter.findBestApk(
                assets = validAssets,
                getFilename = assetFilename,
                supportedAbis = supportedAbis,
                requiredSubstring = assetFilter,
                assetFilterRegex = assetFilterRegex,
                preferFossFlavor = preferFossFlavor
            )
        }
    )

    fun <R> selectBestAllowedRelease(
        releases: List<R>,
        preReleasePolicy: PreReleasePolicy,
        packageName: String?,
        includePreReleases: Boolean = packageName?.let { preReleasePolicy.shouldAllowPreReleases(it) } ?: false,
        isDraft: (R) -> Boolean = { false },
        isExplicitPreRelease: (R) -> Boolean = { false },
        versionOrTag: (R) -> String,
        predicate: (R) -> Boolean = { true }
    ): R? = selectBest(
        releases = releases,
        preReleasePolicy = preReleasePolicy,
        packageName = packageName,
        includePreReleases = includePreReleases,
        installedVersion = null,
        isDraft = isDraft,
        isExplicitPreRelease = isExplicitPreRelease,
        versionOrTag = versionOrTag,
        selectAsset = { release -> if (predicate(release)) Unit else null }
    )?.release
}
