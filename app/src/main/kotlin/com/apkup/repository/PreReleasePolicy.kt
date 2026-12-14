package com.apkup.repository

import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.prefs.Prefs
import java.util.Locale

/**
 * Central pre-release evaluation policy combining [Prefs] rules (global opt-in, channel filters,
 * and per-app overrides) with [ReleaseAssetFilter] version/channel classification.
 */
class PreReleasePolicy(
    private val prefs: Prefs? = null
) {

    fun shouldAllowPreReleases(packageName: String): Boolean =
        prefs?.shouldAllowPreReleases(packageName) ?: false

    fun isCandidateAllowed(
        packageName: String,
        versionOrTag: String,
        isExplicitPreRelease: Boolean = false,
        releaseChannels: List<String>? = null
    ): Boolean {
        val nonStableChannels = extractNonStableReleaseChannels(releaseChannels)
        val effectivePreReleaseFlag = isExplicitPreRelease || nonStableChannels.isNotEmpty()
        val effectiveVersionOrTag = if (
            ReleaseAssetFilter.classifyPreReleaseChannel(versionOrTag) == null &&
            nonStableChannels.isNotEmpty()
        ) {
            val channelHint = nonStableChannels.first()
            if (versionOrTag.isBlank()) channelHint else "$versionOrTag-$channelHint"
        } else {
            versionOrTag
        }

        if (!ReleaseAssetFilter.isPreReleaseVersion(effectiveVersionOrTag, effectivePreReleaseFlag)) {
            return true
        }
        val activePrefs = prefs ?: return false
        return activePrefs.isPreReleaseCandidateAllowed(
            packageName = packageName,
            versionOrTag = effectiveVersionOrTag,
            isPrereleaseFlag = effectivePreReleaseFlag
        )
    }

    companion object {
        private val STABLE_CHANNEL_NAMES = setOf("stable", "default", "production", "release")

        @Suppress("USELESS_CAST")
        internal fun extractNonStableReleaseChannels(releaseChannels: List<String>?): List<String> =
            (releaseChannels as List<String?>?)
                .orEmpty()
                .mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }
                .filter { it.lowercase(Locale.ROOT) !in STABLE_CHANNEL_NAMES }
    }
}
