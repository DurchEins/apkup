package com.apkup.data.ui

import java.util.Locale

data class SourceUpdateResult<T>(
    val updates: List<T>,
    val successfulRequests: Int,
    val failedRequests: Int,
    val failureSummary: String? = null,
    val sourceName: String = ""
)

data class UpdateCheckResult<T>(
    val updates: List<T>,
    val successfulRequests: Int,
    val failedRequests: Int,
    val installedAppsFailed: Boolean = false,
    val isChecking: Boolean = false,
    val checkedApps: Int? = null,
    val totalApps: Int? = null,
    val activeSourceName: String? = null,
    val sourceErrors: Map<String, String> = emptyMap()
) {
    val hasFailures: Boolean get() = installedAppsFailed || failedRequests > 0 || sourceErrors.isNotEmpty()
    val isCompleteFailure: Boolean get() = hasFailures && successfulRequests == 0
}

internal fun <T> filterNewerCandidates(
    candidates: Iterable<T>,
    installedVersions: Map<String, Long>,
    packageName: (T) -> String,
    versionCode: (T) -> Long
): List<T> = candidates.filter { candidate ->
    val installedVersion = installedVersions[packageName(candidate)]
    installedVersion != null && versionCode(candidate) > installedVersion
}

private val EXPLICIT_API_LEVEL_REGEX = Regex(
    """(?:^|[^a-z0-9])api\s*:?\s*(-?\d+)\+?(?:$|[^a-z0-9])""",
    RegexOption.IGNORE_CASE
)

internal fun supportsMinApi(minApi: String?, deviceApi: Int): Boolean {
    val parsedApi = parseMinApiLevel(minApi) ?: return false
    return parsedApi <= deviceApi
}

internal fun parseMinApiLevel(rawMinApi: String?): Int? {
    if (rawMinApi.isNullOrBlank()) return 0
    val trimmed = rawMinApi.trim()
    val cleaned = trimmed.removeSuffix("+").trim()
    if (cleaned.isEmpty()) return null
    cleaned.toIntOrNull()?.let { value ->
        return value.takeIf { it >= 0 }
    }

    EXPLICIT_API_LEVEL_REGEX.find(trimmed)?.let { match ->
        val apiLevel = match.groupValues[1].toIntOrNull() ?: return null
        return apiLevel.takeIf { it >= 0 }
    }

    if (cleaned.startsWith("android", ignoreCase = true) &&
        cleaned.length > 7 &&
        cleaned[7].isWhitespace()
    ) {
        val beforeParen = cleaned.substring(7).trim().substringBefore('(').trim()
        val ver = beforeParen.removeSuffix("+").trim().lowercase(Locale.ROOT)
        if (ver.isEmpty()) return null
        val normalizedVersion = if (ver.endsWith(".0")) {
            val major = ver.removeSuffix(".0")
            if (major.toIntOrNull()?.let { it >= 10 } == true) major else ver
        } else {
            ver
        }
        return when (normalizedVersion) {
            "17" -> 37
            "16" -> 36
            "15" -> 35
            "14" -> 34
            "13" -> 33
            "12l", "12.1" -> 32
            "12" -> 31
            "11" -> 30
            "10" -> 29
            "9", "9.0" -> 28
            "8.1" -> 27
            "8", "8.0" -> 26
            "7.1", "7.1.1", "7.1.2" -> 25
            "7", "7.0" -> 24
            "6", "6.0" -> 23
            "5.1" -> 22
            "5", "5.0" -> 21
            "4.4", "4.4w" -> 19
            "4.3" -> 18
            "4.2" -> 17
            "4.1" -> 16
            "4.0", "4.0.3", "4.0.4" -> 15
            else -> normalizedVersion.toIntOrNull()?.takeIf { it >= 16 }?.let { it + 20 }
        }
    }

    return null
}

internal fun canonicalizeAbi(raw: String): String {
    val normalized = raw.trim().lowercase(Locale.ROOT)
        .replace('_', '-')
    return when (normalized) {
        "universal", "noarch", "any", "all", "arm64-v8a+armeabi-v7a" -> "universal"
        "arm64-v8a", "arm64", "aarch64", "arm64-v8", "armv8", "armv8a", "v8a" -> "arm64-v8a"
        "armeabi-v7a", "armeabi-v7", "armv7", "armv7a", "arm-v7a", "arm" -> "armeabi-v7a"
        "armeabi" -> "armeabi"
        "x86-64", "amd64", "x64" -> "x86_64"
        "x86", "i686", "i386", "ia32" -> "x86"
        else -> raw.trim().lowercase(Locale.ROOT)
    }
}

internal fun isSystemWebViewPackage(packageName: String): Boolean {
    val pkg = packageName.trim().lowercase(Locale.ROOT)
    return pkg == "com.android.webview" ||
        pkg == "com.google.android.webview" ||
        pkg.startsWith("com.google.android.webview.") ||
        pkg == "com.huawei.webview"
}

private fun is64BitAbi(abi: String): Boolean = abi == "arm64-v8a" || abi == "x86_64"

private fun is32BitAbi(abi: String): Boolean = abi == "armeabi-v7a" || abi == "armeabi" || abi == "x86"

/**
 * Exact canonical ABI matching (HIGH-09): prevents substring collisions such as `"x86_64".contains("x86")`
 * or `"arm64-v8a".contains("arm")` from selecting 64-bit APKs on 32-bit devices.
 *
 * For system WebView packages (`requireAllBitnessForWebView = true`), WebView is loaded via `dlopen()`
 * by both 64-bit and 32-bit apps on dual-ABI devices, so 32-bit-only builds are rejected on 64-bit
 * and dual-ABI devices.
 */
internal fun supportsArchitecture(
    appArchitectures: List<String>,
    supportedAbis: List<String>,
    deviceArchitecture: String,
    requireAllBitnessForWebView: Boolean = false
): Boolean {
    if (appArchitectures.isEmpty()) return true
    val canonicalCandidateAbis = appArchitectures
        .flatMap { it.split(',', '+', '/') }
        .map { canonicalizeAbi(it) }
        .filter { it.isNotEmpty() }
        .toSet()

    if (canonicalCandidateAbis.isEmpty() || "universal" in canonicalCandidateAbis) {
        return true
    }

    val canonicalSupported = buildSet {
        supportedAbis.mapTo(this) { canonicalizeAbi(it) }
        if (deviceArchitecture.isNotBlank()) {
            add(canonicalizeAbi(deviceArchitecture))
        }
    }
    if (!requireAllBitnessForWebView) {
        return canonicalCandidateAbis.any { it in canonicalSupported }
    }

    val deviceHas64Bit = canonicalSupported.any(::is64BitAbi)
    val deviceHas32Bit = canonicalSupported.any(::is32BitAbi)
    if (deviceHas64Bit) {
        val candidateMatches64Bit = canonicalCandidateAbis.any { it in canonicalSupported && is64BitAbi(it) }
        if (!candidateMatches64Bit) return false
        if (deviceHas32Bit) {
            val candidateMatches32Bit = canonicalCandidateAbis.any { it in canonicalSupported && is32BitAbi(it) }
            if (!candidateMatches32Bit) return false
        }
        return true
    }

    return canonicalCandidateAbis.any { it in canonicalSupported }
}

internal fun matchesSignature(appSignatures: List<String>?, installedSignature: String?): Boolean {
    if (appSignatures.isNullOrEmpty()) return true
    if (installedSignature.isNullOrBlank()) return false
    return appSignatures.any { it.equals(installedSignature, ignoreCase = true) }
}

internal fun isCompatibleFormFactor(capabilities: List<String>?, isAndroidTv: Boolean = false): Boolean {
    if (capabilities?.contains("wear_standalone") == true) return false
    if (capabilities?.contains("automotive_standalone") == true) return false
    return if (isAndroidTv) {
        capabilities?.contains("leanback_standalone") == true || capabilities?.contains("leanback") == true
    } else {
        capabilities?.contains("leanback_standalone") != true
    }
}

internal const val PINNED_SOURCE_PRIORITY_THRESHOLD = 200

internal fun <T> uniqueUpdatesByPackage(
    updates: List<T>,
    packageName: (T) -> String,
    versionCode: (T) -> Long,
    sourcePriority: (T) -> Int,
    isPinned: (T) -> Boolean = { sourcePriority(it) >= PINNED_SOURCE_PRIORITY_THRESHOLD }
): List<T> = updates
    .groupBy(packageName)
    .values
    .map { candidates ->
        candidates.maxWithOrNull(
            compareBy<T> { isPinned(it) }
                .thenBy { versionCode(it) }
                .thenBy { sourcePriority(it) }
        )!!
    }

internal fun <T> combineSourceResults(
    results: List<SourceUpdateResult<T>>,
    packageName: (T) -> String,
    versionCode: (T) -> Long,
    sourcePriority: (T) -> Int,
    isPinned: (T) -> Boolean = { sourcePriority(it) >= PINNED_SOURCE_PRIORITY_THRESHOLD }
): UpdateCheckResult<T> = UpdateCheckResult(
    updates = uniqueUpdatesByPackage(
        updates = results.flatMap { it.updates },
        packageName = packageName,
        versionCode = versionCode,
        sourcePriority = sourcePriority,
        isPinned = isPinned
    ),
    successfulRequests = results.sumOf { it.successfulRequests },
    failedRequests = results.sumOf { it.failedRequests },
    sourceErrors = results.mapNotNull { result ->
        if (result.sourceName.isBlank() || (result.failedRequests <= 0 && result.failureSummary.isNullOrBlank())) {
            null
        } else {
            result.sourceName to (result.failureSummary?.takeIf { it.isNotBlank() } ?: "request failed")
        }
    }.toMap()
)
