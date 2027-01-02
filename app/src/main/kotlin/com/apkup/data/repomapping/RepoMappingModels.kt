package com.apkup.data.repomapping

import android.os.Build
import com.apkup.repository.RepoMappingManager
import java.util.Locale

data class RepoBinding(
    val type: String = "github", // "github", "gitlab", or "codeberg"
    val repo: String = "",       // e.g. "TeamNewPipe/NewPipe" or "videolan/vlc-android"
    val host: String? = null,    // for custom GitLab/Forgejo instances, e.g. "gitlab.com", "codeberg.org"
    val assetFilter: String? = null,      // optional flavor substring filter, e.g. "k9mail" vs "thunderbird"
    val assetFilterRegex: String? = null, // optional regex to match a specific APK flavor/name
    val displayLabel: String? = null,     // optional user-defined label for custom instances/bindings
    val port: Int? = null                 // optional custom HTTPS port for manual LAN instances (1..65535, != 443)
) {
    @Suppress("SENSELESS_COMPARISON")
    val isGitHub: Boolean
        get() = (type as String?)?.equals("github", ignoreCase = true) == true

    @Suppress("SENSELESS_COMPARISON")
    val isGitLab: Boolean
        get() = (type as String?)?.equals("gitlab", ignoreCase = true) == true

    @Suppress("SENSELESS_COMPARISON")
    val isCodeberg: Boolean
        get() = (type as String?)?.let {
            it.equals("codeberg", ignoreCase = true) ||
                it.equals("forgejo", ignoreCase = true) ||
                it.equals("gitea", ignoreCase = true)
        } == true

    val resolvedHost: String
        get() = host?.takeIf { it.isNotBlank() } ?: when {
            isGitLab -> "gitlab.com"
            isCodeberg -> "codeberg.org"
            else -> "github.com"
        }

    val resolvedPort: Int?
        get() = port?.takeIf { it in 1..65535 && it != 443 }

    @Suppress("SENSELESS_COMPARISON")
    val webUrl: String
        get() {
            val hostPart = resolvedHost.let { h ->
                if (h.contains(':') && !h.startsWith("[")) "[$h]" else h
            }
            val portSuffix = resolvedPort?.let { ":$it" }.orEmpty()
            return "https://$hostPart$portSuffix/${(repo as String?).orEmpty().trim()}"
        }

    @Suppress("SENSELESS_COMPARISON")
    fun canonicalKey(): String {
        val hostLower = resolvedHost.trim().lowercase(Locale.ROOT)
        val portSuffix = resolvedPort?.let { ":$it" }.orEmpty()
        return "${(type as String?).orEmpty().trim().lowercase(Locale.ROOT)}:$hostLower$portSuffix/${(repo as String?).orEmpty().trim().lowercase(Locale.ROOT)}"
    }
}

object RepoUrlParser {
    fun parseRepoUrl(
        input: String,
        hintSource: String? = null,
        allowLanHosts: Boolean = false
    ): RepoBinding? = RepoMappingManager.parseRepoUrlStatic(
        input = input,
        allowLanHosts = allowLanHosts,
        hintSource = hintSource
    )
}

data class GitHubReleaseDto(
    val tag_name: String = "",
    val name: String = "",
    val body: String = "",
    val published_at: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList()
) {
    @Suppress("SENSELESS_COMPARISON")
    val safeTagName: String get() = (tag_name as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeName: String get() = (name as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeBody: String get() = (body as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeAssets: List<GitHubAssetDto> get() = (assets as List<GitHubAssetDto>?).orEmpty()
}

data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    val browser_download_url: String = "",
    val content_type: String? = null,
    val digest: String? = null
) {
    @Suppress("SENSELESS_COMPARISON")
    val safeName: String get() = (name as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeDownloadUrl: String get() = (browser_download_url as String?).orEmpty()
}

data class GitLabReleaseDto(
    val tag_name: String = "",
    val name: String = "",
    val description: String = "",
    val released_at: String = "",
    val upcoming_release: Boolean = false,
    val assets: GitLabAssetsDto = GitLabAssetsDto()
) {
    @Suppress("SENSELESS_COMPARISON")
    val safeTagName: String get() = (tag_name as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeName: String get() = (name as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeDescription: String get() = (description as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON", "USELESS_CAST")
    val safeLinks: List<GitLabLinkDto>
        get() = ((assets as GitLabAssetsDto?)?.links as List<GitLabLinkDto>?).orEmpty()
}

data class GitLabAssetsDto(
    val count: Int = 0,
    val links: List<GitLabLinkDto> = emptyList()
)

data class GitLabLinkDto(
    val id: Long = 0L,
    val name: String = "",
    val url: String = "",
    val direct_asset_url: String = "",
    val link_type: String = ""
) {
    @Suppress("SENSELESS_COMPARISON")
    val safeName: String get() = (name as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeUrl: String get() = (url as String?).orEmpty()

    @Suppress("SENSELESS_COMPARISON")
    val safeDirectAssetUrl: String get() = (direct_asset_url as String?).orEmpty()
}

object ReleaseAssetFilter {

    const val MAX_REGEX_LENGTH = 256
    const val MAX_MATCH_INPUT_LENGTH = 256
    private const val MAX_UNBOUNDED_QUANTIFIERS = 4
    private const val INVERTED_PREFIX = "^(?!.*(?:"
    private const val INVERTED_SUFFIX = ")).*$"

    private val KNOWN_INCOMPATIBLE_ABIS = linkedMapOf(
        "x86_64" to setOf("x86_64", "x86-64", "x64", "amd64"),
        "arm64-v8a" to setOf("arm64-v8a", "arm64_v8a", "arm64-v8", "arm64", "aarch64", "armv8", "armv8a", "v8a"),
        "armeabi-v7a" to setOf("armeabi-v7a", "armv7", "armv7a", "armeabi", "v7a", "arm32"),
        "x86" to setOf("x86", "i386", "i686"),
        "riscv64" to setOf("riscv64", "riscv-64", "riscv_64"),
        "mips64" to setOf("mips64", "mips64el"),
        "mips" to setOf("mips", "mipsel")
    )

    private data class AbiAliasPattern(
        val canonicalAbi: String,
        val alias: String,
        val regex: Regex
    )

    private const val TOKEN_DELIMITER_CLASS = "[._+\\s()\\[\\]-]"

    private val PRECOMPILED_ABI_PATTERNS: List<AbiAliasPattern> = KNOWN_INCOMPATIBLE_ABIS
        .flatMap { (canonicalAbi, aliases) ->
            aliases.map { alias ->
                AbiAliasPattern(
                    canonicalAbi = canonicalAbi,
                    alias = alias,
                    regex = Regex("(?<=^|$TOKEN_DELIMITER_CLASS)${Regex.escape(alias)}(?=$TOKEN_DELIMITER_CLASS|\\.apk$)")
                )
            }
        }
        .sortedByDescending { it.alias.length }

    private fun flavorTokenRegex(token: String): Regex =
        Regex("(?:^|$TOKEN_DELIMITER_CLASS)${Regex.escape(token)}(?:$TOKEN_DELIMITER_CLASS|\\.apk$)")

    private val DEBUG_FLAVOR_REGEX: Regex = flavorTokenRegex("debug")
    private val UNALIGNED_FLAVOR_REGEX: Regex = flavorTokenRegex("unaligned")
    private val UNSIGNED_FLAVOR_REGEX: Regex = flavorTokenRegex("unsigned")
    private val HUAWEI_FLAVOR_REGEX: Regex = flavorTokenRegex("huawei")
    private val FOSS_FLAVOR_REGEXES: List<Regex> =
        listOf("foss", "libre", "fdroid", "nogms").map(::flavorTokenRegex)
    private val PROPRIETARY_FLAVOR_REGEXES: List<Regex> =
        listOf("gplay", "gms", "playstore", "proprietary").map(::flavorTokenRegex)

    fun isExcludedApkFilename(filename: String): Boolean {
        val lower = filename.lowercase(Locale.ROOT)
        return UNALIGNED_FLAVOR_REGEX.containsMatchIn(lower) ||
            lower.endsWith("-sources.apk") ||
            UNSIGNED_FLAVOR_REGEX.containsMatchIn(lower) ||
            DEBUG_FLAVOR_REGEX.containsMatchIn(lower)
    }

    private data class RegexGroupState(
        var hasQuantifier: Boolean = false,
        var hasAlternation: Boolean = false
    )

    private data class QuantifierInfo(
        val isQuantifier: Boolean,
        val repeatsMultipleTimes: Boolean,
        val isUnbounded: Boolean,
        val nextIndex: Int
    )

    /**
     * Compiles [pattern] into a case-insensitive [Regex] after enforcing [MAX_REGEX_LENGTH] and
     * rejecting nested/alternating/chained unbounded quantifiers and backreferences that can trigger ReDoS.
     */
    fun compileSafeRegex(pattern: String?): Regex? {
        val trimmed = pattern?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (trimmed.length > MAX_REGEX_LENGTH) return null
        if (hasNestedQuantifierRisk(trimmed)) return null
        return runCatching { Regex(trimmed, RegexOption.IGNORE_CASE) }.getOrNull()
    }

    fun isValidRegex(pattern: String): Boolean {
        val trimmed = pattern.trim()
        if (trimmed.isEmpty()) return true
        return compileSafeRegex(trimmed) != null
    }

    private fun hasNestedQuantifierRisk(pattern: String): Boolean {
        // Unwrap Obtainium's known safe inverted wrapper so its inner expression is checked cleanly
        val target = if (pattern.startsWith(INVERTED_PREFIX) && pattern.endsWith(INVERTED_SUFFIX) &&
            pattern.length > INVERTED_PREFIX.length + INVERTED_SUFFIX.length
        ) {
            pattern.substring(INVERTED_PREFIX.length, pattern.length - INVERTED_SUFFIX.length)
        } else {
            pattern
        }

        val groupStack = ArrayDeque<RegexGroupState>()
        var inCharClass = false
        var unboundedQuantifiers = 0
        var i = 0
        while (i < target.length) {
            val ch = target[i]
            if (ch == '\\') {
                val escaped = target.getOrNull(i + 1)
                if (escaped != null && (escaped in '1'..'9' || escaped == 'k')) {
                    return true
                }
                i += 2
                continue
            }
            if (inCharClass) {
                if (ch == ']') inCharClass = false
                i++
                continue
            }
            when (ch) {
                '[' -> inCharClass = true
                '(' -> {
                    val next = target.getOrNull(i + 1)
                    if (next == '?') {
                        i = handleSpecialGroupOpen(target, i, groupStack)
                        continue
                    }
                    groupStack.addLast(RegexGroupState())
                }
                ')' -> {
                    val state = if (groupStack.isEmpty()) null else groupStack.removeLast()
                    val q = consumeQuantifier(target, i + 1)
                    if (q.isUnbounded) {
                        unboundedQuantifiers++
                        if (unboundedQuantifiers > MAX_UNBOUNDED_QUANTIFIERS) return true
                    }
                    if (q.repeatsMultipleTimes && state != null && (state.hasQuantifier || state.hasAlternation)) {
                        return true
                    }
                    if (q.isQuantifier || (state?.hasQuantifier == true)) {
                        markParentQuantified(groupStack)
                    }
                    if (state?.hasAlternation == true) {
                        markParentAlternation(groupStack)
                    }
                    i = q.nextIndex
                    continue
                }
                '|' -> markParentAlternation(groupStack)
                '*', '+' -> {
                    unboundedQuantifiers++
                    if (unboundedQuantifiers > MAX_UNBOUNDED_QUANTIFIERS) return true
                    markParentQuantified(groupStack)
                    i = skipQuantifierModifier(target, i + 1)
                    continue
                }
                '?' -> {
                    markParentQuantified(groupStack)
                    i = skipQuantifierModifier(target, i + 1)
                    continue
                }
                '{' -> {
                    val q = consumeBraceQuantifier(target, i)
                    if (q.isQuantifier) {
                        if (q.isUnbounded) {
                            unboundedQuantifiers++
                            if (unboundedQuantifiers > MAX_UNBOUNDED_QUANTIFIERS) return true
                        }
                        markParentQuantified(groupStack)
                        i = skipQuantifierModifier(target, q.nextIndex)
                        continue
                    }
                }
            }
            i++
        }
        return false
    }

    private fun handleSpecialGroupOpen(
        pattern: String,
        openParenIndex: Int,
        groupStack: ArrayDeque<RegexGroupState>
    ): Int {
        val afterQuestion = openParenIndex + 2
        if (afterQuestion >= pattern.length) {
            groupStack.addLast(RegexGroupState())
            return pattern.length
        }
        return when (pattern[afterQuestion]) {
            ':', '=', '!' -> {
                groupStack.addLast(RegexGroupState())
                afterQuestion + 1
            }
            '<' -> {
                val afterLt = pattern.getOrNull(afterQuestion + 1)
                if (afterLt == '=' || afterLt == '!') {
                    groupStack.addLast(RegexGroupState())
                    afterQuestion + 2
                } else {
                    val closeAngle = pattern.indexOf('>', afterQuestion + 1)
                    groupStack.addLast(RegexGroupState())
                    if (closeAngle != -1) closeAngle + 1 else afterQuestion + 1
                }
            }
            '>' -> {
                groupStack.addLast(RegexGroupState())
                afterQuestion + 1
            }
            else -> {
                // Inline mode modifiers like (?i) or (?i:...)
                var idx = afterQuestion
                while (idx < pattern.length && pattern[idx] in "imsuxdU-") {
                    idx++
                }
                when (pattern.getOrNull(idx)) {
                    ')' -> idx + 1 // Standalone flag toggle like (?i), does not open a quantified group
                    ':' -> {
                        groupStack.addLast(RegexGroupState())
                        idx + 1
                    }
                    else -> {
                        groupStack.addLast(RegexGroupState())
                        afterQuestion
                    }
                }
            }
        }
    }

    private fun markParentQuantified(stack: ArrayDeque<RegexGroupState>) {
        if (stack.isNotEmpty()) {
            stack[stack.lastIndex].hasQuantifier = true
        }
    }

    private fun markParentAlternation(stack: ArrayDeque<RegexGroupState>) {
        if (stack.isNotEmpty()) {
            stack[stack.lastIndex].hasAlternation = true
        }
    }

    private fun consumeQuantifier(pattern: String, startIndex: Int): QuantifierInfo {
        if (startIndex >= pattern.length) {
            return QuantifierInfo(isQuantifier = false, repeatsMultipleTimes = false, isUnbounded = false, nextIndex = startIndex)
        }
        return when (pattern[startIndex]) {
            '*', '+' -> QuantifierInfo(
                isQuantifier = true,
                repeatsMultipleTimes = true,
                isUnbounded = true,
                nextIndex = skipQuantifierModifier(pattern, startIndex + 1)
            )
            '?' -> QuantifierInfo(
                isQuantifier = true,
                repeatsMultipleTimes = false,
                isUnbounded = false,
                nextIndex = skipQuantifierModifier(pattern, startIndex + 1)
            )
            '{' -> {
                val q = consumeBraceQuantifier(pattern, startIndex)
                if (q.isQuantifier) {
                    q.copy(nextIndex = skipQuantifierModifier(pattern, q.nextIndex))
                } else {
                    q
                }
            }
            else -> QuantifierInfo(isQuantifier = false, repeatsMultipleTimes = false, isUnbounded = false, nextIndex = startIndex)
        }
    }

    private fun consumeBraceQuantifier(pattern: String, startIndex: Int): QuantifierInfo {
        val noMatch = QuantifierInfo(isQuantifier = false, repeatsMultipleTimes = false, isUnbounded = false, nextIndex = startIndex)
        if (startIndex >= pattern.length || pattern[startIndex] != '{') return noMatch
        val close = pattern.indexOf('}', startIndex + 1)
        if (close == -1) return noMatch
        val body = pattern.substring(startIndex + 1, close)
        val parts = body.split(',')
        if (parts.size > 2) return noMatch
        val min = parts[0].toIntOrNull() ?: return noMatch
        val isUnbounded = parts.size == 2 && parts[1].isEmpty()
        val max = if (parts.size == 2) {
            if (parts[1].isEmpty()) Int.MAX_VALUE else parts[1].toIntOrNull() ?: return noMatch
        } else {
            min
        }
        // Any optional (min == 0) or variable/repeated (> 1) brace quantifier inside a group creates ambiguity
        val isQuantifier = min == 0 || max > 1
        val repeatsMultipleTimes = max > 1
        return QuantifierInfo(
            isQuantifier = isQuantifier,
            repeatsMultipleTimes = repeatsMultipleTimes,
            isUnbounded = isUnbounded,
            nextIndex = close + 1
        )
    }

    private fun skipQuantifierModifier(pattern: String, index: Int): Int {
        if (index < pattern.length && (pattern[index] == '?' || pattern[index] == '+')) {
            return index + 1
        }
        return index
    }

    fun <T> findBestApk(
        assets: List<T>,
        getFilename: (T) -> String,
        supportedAbis: Array<String> = Build.SUPPORTED_ABIS ?: emptyArray(),
        requiredSubstring: String? = null,
        assetFilterRegex: String? = null,
        preferFossFlavor: Boolean = false
    ): T? {
        val requiredLower = requiredSubstring?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val compiledRegex = if (assetFilterRegex.isNullOrBlank()) null else compileSafeRegex(assetFilterRegex) ?: return null

        val apkAssets = assets.filter { asset ->
            val fname = getFilename(asset)
            fname.endsWith(".apk", ignoreCase = true) &&
                (requiredLower == null || fname.lowercase(Locale.ROOT).contains(requiredLower)) &&
                (compiledRegex == null || (fname.length <= MAX_MATCH_INPUT_LENGTH && compiledRegex.containsMatchIn(fname)))
        }
        if (apkAssets.isEmpty()) return null

        val deviceSupportedAbis = supportedAbis.map { it.lowercase(Locale.ROOT) }
        val primaryAbi = deviceSupportedAbis.firstOrNull() ?: "arm64-v8a"

        val scored = apkAssets.mapNotNull { asset ->
            val filename = getFilename(asset).lowercase(Locale.ROOT)

            // Exclude non-installable, unsigned, or debug APK types (F-09)
            if (isExcludedApkFilename(filename)) {
                return@mapNotNull null
            }

            val detectedAbis = mutableSetOf<String>()
            val matchedSpans = mutableListOf<IntRange>()
            for (pattern in PRECOMPILED_ABI_PATTERNS) {
                for (match in pattern.regex.findAll(filename)) {
                    val range = match.range
                    val overlapsExisting = matchedSpans.any { existing ->
                        range.first <= existing.last && existing.first <= range.last
                    }
                    if (!overlapsExisting) {
                        matchedSpans.add(range)
                        detectedAbis.add(pattern.canonicalAbi)
                    }
                }
            }

            val baseScore = if (detectedAbis.isNotEmpty()) {
                if (deviceSupportedAbis.isEmpty()) {
                    if (primaryAbi in detectedAbis) 45 else 40
                } else {
                    val compatibleAbis = detectedAbis.filter { it in deviceSupportedAbis }
                    if (compatibleAbis.isEmpty()) {
                        return@mapNotNull null
                    }
                    when {
                        primaryAbi in compatibleAbis && detectedAbis.size == 1 -> 100
                        primaryAbi in compatibleAbis -> 90
                        else -> 80
                    }
                }
            } else {
                val isExplicitUniversal = filename.contains("universal")
                if (isExplicitUniversal) 60 else 50
            }

            val flavorAdjustment = computeFlavorAdjustment(filename, preferFossFlavor)
            Pair(asset, baseScore + flavorAdjustment)
        }

        return scored.maxByOrNull { it.second }?.first
    }

    private fun computeFlavorAdjustment(lowercaseFilename: String, preferFossFlavor: Boolean): Int {
        var adjustment = 0
        if (HUAWEI_FLAVOR_REGEX.containsMatchIn(lowercaseFilename)) adjustment -= 25

        if (preferFossFlavor) {
            if (FOSS_FLAVOR_REGEXES.any { it.containsMatchIn(lowercaseFilename) }) {
                adjustment += 15
            }
            if (PROPRIETARY_FLAVOR_REGEXES.any { it.containsMatchIn(lowercaseFilename) }) {
                adjustment -= 30
            }
        }
        return adjustment
    }

    data class ParsedSemVer(
        val segments: List<Long>,
        val preRelease: String?
    )

    private val NON_PRERELEASE_LEADING_PREFIX_REGEX = Regex(
        "^([A-Za-z][A-Za-z0-9_-]*?[-_:/\\s])?[vV]?(?=\\d)"
    )
    private val VERSION_CORE_ANCHORED_REGEX = Regex("^\\d+(?:\\.\\d+)*")
    private val VERSION_CORE_FALLBACK_REGEX = Regex("(?:^|[\\s\\-_:/])[vV]?(\\d+(?:\\.\\d+)*)")
    private val PRE_RELEASE_TOKENIZE_REGEX = Regex("[a-zA-Z]+|\\d+")

    fun cleanVersionString(tagOrName: String): String {
        val trimmed = tagOrName.trim()
        if (trimmed.isEmpty()) return ""
        val match = NON_PRERELEASE_LEADING_PREFIX_REGEX.find(trimmed)
        if (match != null) {
            val prefixGroup = match.groupValues.getOrNull(1).orEmpty()
            if (prefixGroup.isEmpty() || !PRE_RELEASE_TOKEN_REGEX.containsMatchIn(prefixGroup)) {
                val stripped = trimmed.substring(match.range.last + 1).trim()
                if (stripped.isNotEmpty()) return stripped
            }
        }
        return trimmed
    }

    fun parseSemVer(versionStr: String): ParsedSemVer {
        // Strip SemVer 2.0 Section 10 build metadata (+...) before comparing precedence
        val withoutBuildMeta = cleanVersionString(versionStr).substringBefore('+').trim()
        if (withoutBuildMeta.isEmpty()) return ParsedSemVer(emptyList(), null)

        val anchoredMatch = VERSION_CORE_ANCHORED_REGEX.find(withoutBuildMeta)
        val coreValue: String
        val coreRange: IntRange
        if (anchoredMatch != null) {
            coreValue = anchoredMatch.value
            coreRange = anchoredMatch.range
        } else {
            val fallbackGroup = VERSION_CORE_FALLBACK_REGEX.find(withoutBuildMeta)?.groups?.get(1)
                ?: return ParsedSemVer(emptyList(), null)
            coreValue = fallbackGroup.value
            coreRange = fallbackGroup.range
        }

        val segments = coreValue.split('.').mapNotNull { it.toLongOrNull() }
        val prefixPart = withoutBuildMeta.substring(0, coreRange.first).trim()
        val suffixPart = withoutBuildMeta.substring(coreRange.last + 1).trim()

        // Only treat trailing suffixes as pre-release when they contain an explicit pre-release token;
        // vendor build metadata such as "(260400-1038320082)" or "-34 [0] [PR] 1037598933" is not pre-release.
        val cleanedSuffix = suffixPart
            .takeIf { it.isNotEmpty() && PRE_RELEASE_TOKEN_REGEX.containsMatchIn(it) }
            ?.trimStart('-', '_', '.', '/', ':')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val prefixPreToken = prefixPart
            .takeIf { it.isNotEmpty() && PRE_RELEASE_TOKEN_REGEX.containsMatchIn(it) }
            ?.let { PRE_RELEASE_TOKEN_REGEX.find(it)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT) }

        val preRelease = cleanedSuffix ?: prefixPreToken
        return ParsedSemVer(segments, preRelease)
    }

    private val PRE_RELEASE_TOKEN_REGEX = Regex(
        "(?:^|[.\\-_+:/\\s(\\[]|(?<=\\d))(alpha|beta|rc|nightly|canary|dev|preview|snapshot|pre|experimental)\\d*(?:$|[.\\-_+:/\\s)\\]])",
        RegexOption.IGNORE_CASE
    )

    object PreReleaseChannel {
        const val BETA = "BETA"
        const val RC = "RC"
        const val ALPHA = "ALPHA"
        const val NIGHTLY = "NIGHTLY"
        val ALL = setOf(BETA, RC, ALPHA, NIGHTLY)
        val DEFAULT = setOf(BETA, RC)
    }

    fun classifyPreReleaseChannel(versionOrTag: String): String? {
        val match = PRE_RELEASE_TOKEN_REGEX.find(cleanVersionString(versionOrTag)) ?: return null
        val token = match.groupValues.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()
        return when {
            token == "beta" -> PreReleaseChannel.BETA
            token == "rc" || token == "pre" || token == "preview" -> PreReleaseChannel.RC
            token == "alpha" -> PreReleaseChannel.ALPHA
            token in setOf("nightly", "canary", "dev", "snapshot", "experimental") -> PreReleaseChannel.NIGHTLY
            else -> PreReleaseChannel.BETA
        }
    }

    fun isPreReleaseVersion(versionOrTag: String, isPrereleaseFlag: Boolean = false): Boolean {
        if (isPrereleaseFlag) return true
        val cleaned = cleanVersionString(versionOrTag)
        if (cleaned.isEmpty()) return false
        return PRE_RELEASE_TOKEN_REGEX.containsMatchIn(cleaned)
    }

    fun isPreReleaseAllowedByChannels(
        versionOrTag: String,
        allowedChannels: Set<String>,
        isPrereleaseFlag: Boolean = false
    ): Boolean {
        if (!isPreReleaseVersion(versionOrTag, isPrereleaseFlag)) return true
        if (allowedChannels.isEmpty()) return false
        val channel = classifyPreReleaseChannel(versionOrTag) ?: PreReleaseChannel.BETA
        return channel in allowedChannels
    }

    fun isBareBuildNumberTag(parsed: ParsedSemVer): Boolean =
        parsed.segments.size == 1 && parsed.segments[0] >= 100_000L

    private fun isMultiSegmentSemVer(parsed: ParsedSemVer): Boolean =
        parsed.segments.size >= 2 && parsed.segments[0] < 10_000L

    internal fun compareParsedVersions(a: ParsedSemVer, b: ParsedSemVer): Int {
        if (a.segments.isEmpty() && b.segments.isEmpty()) return 0
        if (a.segments.isEmpty()) return -1
        if (b.segments.isEmpty()) return 1

        // Guard against bare date/build-number tags (e.g. "v2026072802") falsely beating a
        // multi-segment semantic version (e.g. "2.4.0-261014").
        if (isMultiSegmentSemVer(b) && isBareBuildNumberTag(a)) return -1
        if (isMultiSegmentSemVer(a) && isBareBuildNumberTag(b)) return 1

        val maxLen = maxOf(a.segments.size, b.segments.size)
        for (i in 0 until maxLen) {
            val segA = a.segments.getOrElse(i) { 0L }
            val segB = b.segments.getOrElse(i) { 0L }
            if (segA != segB) return segA.compareTo(segB)
        }

        // A final release is newer than a pre-release with same numeric segments (SemVer 2.0 Section 11.3)
        if (a.preRelease == null && b.preRelease != null) return 1
        if (a.preRelease != null && b.preRelease == null) return -1

        if (a.preRelease != null && b.preRelease != null) {
            return comparePreRelease(a.preRelease, b.preRelease)
        }

        return 0
    }

    fun compareVersions(a: String, b: String): Int =
        compareParsedVersions(parseSemVer(a), parseSemVer(b))

    fun isNewer(currentVersion: String, candidateTag: String): Boolean {
        if (currentVersion.isBlank()) return cleanVersionString(candidateTag).isNotBlank()
        val current = parseSemVer(currentVersion)
        val candidate = parseSemVer(candidateTag)
        if (candidate.segments.isEmpty()) return false
        return compareParsedVersions(candidate, current) > 0
    }

    private fun preReleaseMaturityRank(tokenLower: String): Int = when (tokenLower) {
        "dev", "snapshot", "nightly", "canary", "experimental" -> 1
        "alpha" -> 2
        "beta" -> 3
        "pre", "preview" -> 4
        "rc" -> 5
        else -> 0
    }

    internal fun comparePreRelease(candidate: String, current: String): Int {
        val candTokens = PRE_RELEASE_TOKENIZE_REGEX.findAll(candidate).map { it.value }.toList()
        val currTokens = PRE_RELEASE_TOKENIZE_REGEX.findAll(current).map { it.value }.toList()
        val maxTokens = maxOf(candTokens.size, currTokens.size)
        for (i in 0 until maxTokens) {
            // SemVer 2.0 Section 11.4.4: larger set of pre-release fields has higher precedence
            val cTok = candTokens.getOrNull(i) ?: return -1
            val curTok = currTokens.getOrNull(i) ?: return 1
            val cNum = cTok.toLongOrNull()
            val curNum = curTok.toLongOrNull()
            if (cNum != null && curNum != null) {
                if (cNum != curNum) return cNum.compareTo(curNum)
            } else if (cNum != null && curNum == null) {
                // SemVer 2.0 Section 11.4.1: Numeric identifiers always have lower precedence than non-numeric
                return -1
            } else if (cNum == null && curNum != null) {
                return 1
            } else {
                val cLower = cTok.lowercase(Locale.ROOT)
                val curLower = curTok.lowercase(Locale.ROOT)
                if (cLower != curLower) {
                    val cRank = preReleaseMaturityRank(cLower)
                    val curRank = preReleaseMaturityRank(curLower)
                    if (cRank != curRank) return cRank.compareTo(curRank)
                    return cLower.compareTo(curLower)
                }
            }
        }
        return 0
    }
}
