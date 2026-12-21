package com.apkup.worker

import com.apkup.data.ui.AutoUpdateDeferMode
import com.apkup.util.ApkIntegrityVerifier

/**
 * Pure-JVM parser and evaluator for detecting whether an installed app is currently active
 * on screen (foreground) or still listed in Android Recent Apps from read-only
 * `dumpsys activity activities` / `dumpsys activity recents` snapshots.
 *
 * All extracted package names are validated via [ApkIntegrityVerifier.isValidPackageName].
 * If the privileged probe returns null/blank (e.g. restricted shell output), evaluation fails
 * open (`false`) so background updates are never permanently starved.
 */
internal object AppInUseGuard {

    const val SUBCOMMAND_ACTIVITIES = "activities"
    const val SUBCOMMAND_RECENTS = "recents"

    private val FOREGROUND_ACTIVITY_REGEX = Regex(
        """(?:topResumedActivity|mResumedActivity|ResumedActivity|mFocusedApp)\s*[:=]\s*ActivityRecord\{[^\n}]*?\bu\d+\s+([a-zA-Z0-9._]+)/"""
    )

    private val RECENT_HEADER_REGEX = Regex("""^\s*(?:\*\s+)?Recent\s+#\d+:""")
    private val RECENT_COMPONENT_REGEX = Regex(
        """(?:realActivity|origActivity|cmp)=([a-zA-Z0-9._]+)/"""
    )
    private val RECENT_AFFINITY_REGEX = Regex(
        """\bA=(?:u\d+|\d+):([a-zA-Z0-9._]+)\b"""
    )

    /**
     * Streaming line filter applied while reading `dumpsys activity <subcommand>` output so
     * relevant focus/recents lines near the end of large dumps are never lost to raw-byte truncation.
     */
    fun isRelevantDumpLine(subcommand: String, line: String): Boolean = when (subcommand) {
        SUBCOMMAND_ACTIVITIES ->
            line.contains("ResumedActivity") || line.contains("mFocusedApp")
        SUBCOMMAND_RECENTS ->
            RECENT_HEADER_REGEX.containsMatchIn(line) ||
                line.contains("realActivity=") ||
                line.contains("origActivity=") ||
                line.contains("cmp=") ||
                line.contains("A=") ||
                (line.isNotBlank() && !line.startsWith(" ") && !line.startsWith("\t"))
        else -> false
    }

    fun parseForegroundPackages(dumpsysActivitiesOutput: String): Set<String> {
        if (dumpsysActivitiesOutput.isBlank()) return emptySet()
        val found = LinkedHashSet<String>()
        for (match in FOREGROUND_ACTIVITY_REGEX.findAll(dumpsysActivitiesOutput)) {
            val pkg = match.groupValues.getOrNull(1)?.trim().orEmpty()
            if (ApkIntegrityVerifier.isValidPackageName(pkg)) {
                found += pkg
            }
        }
        return found
    }

    fun parseRecentPackages(dumpsysRecentsOutput: String): Set<String> {
        if (dumpsysRecentsOutput.isBlank()) return emptySet()
        val found = LinkedHashSet<String>()
        var inRecentEntry = false
        for (line in dumpsysRecentsOutput.lineSequence()) {
            if (RECENT_HEADER_REGEX.containsMatchIn(line)) {
                inRecentEntry = true
            } else if (inRecentEntry && line.isNotBlank() && !line.startsWith(" ") && !line.startsWith("\t")) {
                // Reached a new top-level section outside Recent #N blocks.
                inRecentEntry = false
            }
            if (!inRecentEntry) continue

            for (match in RECENT_COMPONENT_REGEX.findAll(line)) {
                val pkg = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (ApkIntegrityVerifier.isValidPackageName(pkg)) {
                    found += pkg
                }
            }
            for (match in RECENT_AFFINITY_REGEX.findAll(line)) {
                val pkg = match.groupValues.getOrNull(1)?.trim().orEmpty()
                if (ApkIntegrityVerifier.isValidPackageName(pkg)) {
                    found += pkg
                }
            }
        }
        return found
    }

    fun isPackageInUse(
        packageName: String,
        mode: String,
        queryDump: (subcommand: String) -> String?
    ): Boolean {
        val normalizedMode = AutoUpdateDeferMode.normalize(mode)
        if (normalizedMode == AutoUpdateDeferMode.OFF) return false
        val cleanPkg = packageName.trim()
        if (!ApkIntegrityVerifier.isValidPackageName(cleanPkg)) return false

        val activitiesDump = runCatching { queryDump(SUBCOMMAND_ACTIVITIES) }.getOrNull().orEmpty()
        if (activitiesDump.isNotBlank() && cleanPkg in parseForegroundPackages(activitiesDump)) {
            return true
        }
        if (normalizedMode == AutoUpdateDeferMode.FOREGROUND_AND_RECENTS) {
            val recentsDump = runCatching { queryDump(SUBCOMMAND_RECENTS) }.getOrNull().orEmpty()
            if (recentsDump.isNotBlank() && cleanPkg in parseRecentPackages(recentsDump)) {
                return true
            }
        }
        return false
    }
}
