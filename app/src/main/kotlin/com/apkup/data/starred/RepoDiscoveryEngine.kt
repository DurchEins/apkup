package com.apkup.data.starred

import com.apkup.data.repomapping.RepoBinding
import com.apkup.util.ApkIntegrityVerifier
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Deterministic confidence / evidence ladder for linking repositories to Android package IDs.
 * Shared by Starred Repo Discovery (#41) and Repo Discovery (#67).
 *
 * Ordering invariant:
 * EXACT_PACKAGE_ID > MANIFEST_APP_ID > RELEASE_APK_EVIDENCE > FDROID_INDEX_CACHE > REPO_METADATA > NAME_SIMILARITY_SUGGESTION_ONLY
 */
enum class DiscoveryEvidenceTier(
    val priorityScore: Int,
    val isHighConfidence: Boolean
) {
    EXACT_PACKAGE_ID(priorityScore = 100, isHighConfidence = true),
    MANIFEST_APP_ID(priorityScore = 90, isHighConfidence = true),
    RELEASE_APK_EVIDENCE(priorityScore = 80, isHighConfidence = true),
    FDROID_INDEX_CACHE(priorityScore = 70, isHighConfidence = true),
    REPO_METADATA(priorityScore = 40, isHighConfidence = false),
    NAME_SIMILARITY_SUGGESTION_ONLY(priorityScore = 20, isHighConfidence = false);

    fun isStrongerThan(other: DiscoveryEvidenceTier): Boolean =
        priorityScore > other.priorityScore

    fun isAtLeast(minimumTier: DiscoveryEvidenceTier): Boolean =
        priorityScore >= minimumTier.priorityScore
}

data class DiscoveryEvidence(
    val tier: DiscoveryEvidenceTier,
    val packageName: String? = null,
    val sourceDetail: String = ""
)

data class RepoDiscoveryMatch(
    val item: StarredRepoItem,
    val binding: RepoBinding,
    val matchedPackageName: String?,
    val matchedAppName: String?,
    val alreadyCustomLinked: Boolean,
    val matchKind: StarredMatchKind,
    val highestTier: DiscoveryEvidenceTier,
    val evidences: List<DiscoveryEvidence>
)

/**
 * Shared discovery and package-matching engine for GitHub / GitLab / Codeberg repositories.
 * Extracts Gradle/Manifest/APK-filename package IDs, reads offline F-Droid/IzzyOnDroid caches,
 * and ranks candidate matches deterministically along [DiscoveryEvidenceTier].
 */
object RepoDiscoveryEngine {

    private val GRADLE_APP_ID_REGEX = Regex(
        """applicationId\s*(?:[=(]\s*)?["']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)["']"""
    )
    private val GRADLE_NAMESPACE_REGEX = Regex(
        """namespace\s*(?:[=(]\s*)?["']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)["']"""
    )
    private val MANIFEST_PKG_REGEX = Regex(
        """package\s*=\s*["']([a-zA-Z][a-zA-Z0-9_]*(?:\.[a-zA-Z0-9_]+)+)["']"""
    )
    private val SETTINGS_INCLUDE_QUOTED_REGEX = Regex("""["'](:[A-Za-z0-9_.:-]+)["']""")
    private val ANDROID_LIBRARY_PLUGIN_REGEX = Regex(
        """(?:\bcom\.android\.library\b|\bplugins\.android[._-]?library\b)""",
        RegexOption.IGNORE_CASE
    )
    private val ANDROID_APP_PLUGIN_REGEX = Regex(
        """(?:\bcom\.android\.application\b|\bplugins\.android[._-]?application\b)""",
        RegexOption.IGNORE_CASE
    )
    private val APK_FILENAME_PKG_REGEX = Regex(
        """^[a-z][a-z0-9]+(?:\.[a-zA-Z][a-zA-Z0-9_]*){2,}$"""
    )
    private val PURE_VERSION_SEGMENT_REGEX = Regex("""^[vV]\d+$""")
    private val VALID_PKG_SEGMENT_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*$""")
    private val LOWERCASE_DOMAIN_PREFIX_REGEX = Regex("""^[a-z][a-z0-9]+$""")
    private val GENERIC_PKG_PREFIXES = setOf("app", "build", "signed", "release", "debug", "universal")
    private val APK_FILENAME_SUFFIX_TOKENS = setOf(
        "universal",
        "arm64",
        "arm64_v8a",
        "armv7",
        "armv7a",
        "armeabi",
        "armeabi_v7a",
        "x86",
        "x86_64",
        "x64",
        "amd64",
        "noarch",
        "release",
        "debug",
        "signed",
        "unsigned",
        "aligned",
        "unaligned"
    )
    private val NON_APP_MODULE_TOKENS = setOf(
        "core",
        "lib",
        "libs",
        "library",
        "common",
        "shared",
        "test",
        "tests",
        "testing",
        "sample",
        "samples",
        "benchmark",
        "benchmarks"
    )
    private const val MAX_APK_FILENAME_LENGTH = 256
    private val GENERIC_LOCAL_REPO_NAMES = setOf("app", "apps", "android", "mobile", "client", "manager")
    private val REPO_SUBPATH_MARKERS = setOf(
        "tree",
        "blob",
        "src",
        "raw",
        "commits",
        "commit",
        "releases",
        "tags",
        "issues",
        "pulls",
        "merge_requests",
        "wiki",
        "archive"
    )
    private val ANDROID_HINT_KEYWORDS = setOf(
        "android",
        "apk",
        "f-droid",
        "fdroid",
        "kotlin",
        "revanced",
        "shizuku",
        "magisk",
        "lsposed",
        "foss"
    )

    val EVIDENCE_COMPARATOR: Comparator<DiscoveryEvidence> =
        compareByDescending<DiscoveryEvidence> { it.tier.priorityScore }
            .thenBy { it.packageName == null }
            .thenBy { it.packageName?.lowercase(Locale.ROOT).orEmpty() }
            .thenBy { it.packageName.orEmpty() }
            .thenBy { it.sourceDetail }

    fun rankEvidences(evidences: Collection<DiscoveryEvidence>): List<DiscoveryEvidence> =
        evidences.sortedWith(EVIDENCE_COMPARATOR)

    fun selectBestEvidence(evidences: Collection<DiscoveryEvidence>): DiscoveryEvidence? =
        rankEvidences(evidences).firstOrNull()

    fun rankDiscoveryMatches(matches: Collection<RepoDiscoveryMatch>): List<RepoDiscoveryMatch> =
        matches.sortedWith(
            compareBy<RepoDiscoveryMatch> { it.matchKind.ordinal }
                .thenByDescending { if (it.evidences.isEmpty()) 0 else it.highestTier.priorityScore }
                .thenBy { it.item.isArchived }
                .thenByDescending { it.item.starsCount }
                .thenBy { it.item.fullSlug.lowercase(Locale.ROOT) }
        )

    fun canonicalForgeHost(forge: StarredForge): String = when (forge) {
        StarredForge.GITHUB -> "github.com"
        StarredForge.GITLAB -> "gitlab.com"
        StarredForge.CODEBERG -> "codeberg.org"
    }

    fun canonicalFDroidRepoKey(forge: StarredForge, fullSlug: String): String {
        val cleanSlug = fullSlug.trim().trim('/').lowercase(Locale.ROOT).removeSuffix(".git")
        return "${canonicalForgeHost(forge)}/$cleanSlug"
    }

    fun normalizeMatchToken(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")

    fun hasAndroidHint(item: StarredRepoItem): Boolean {
        val languageLower = item.language.lowercase(Locale.ROOT)
        if (languageLower == "kotlin" || languageLower == "java" || languageLower == "dart") {
            return true
        }
        val topicLower = item.topics.map { it.lowercase(Locale.ROOT) }
        if (topicLower.any { t -> ANDROID_HINT_KEYWORDS.any { kw -> t.contains(kw) } }) {
            return true
        }
        val descLower = item.description.lowercase(Locale.ROOT)
        return ANDROID_HINT_KEYWORDS.any { kw -> descLower.contains(kw) }
    }

    data class SourcePackageIdMatch(
        val applicationId: String? = null,
        val fallbackNamespace: String? = null,
        val isAndroidLibrary: Boolean = false
    ) {
        val bestPackageId: String?
            get() = if (isAndroidLibrary) null else (applicationId ?: fallbackNamespace)
    }

    fun isAndroidLibraryGradleScript(text: String): Boolean {
        if (text.isBlank()) return false
        return ANDROID_LIBRARY_PLUGIN_REGEX.containsMatchIn(text) &&
            !ANDROID_APP_PLUGIN_REGEX.containsMatchIn(text)
    }

    fun extractSourcePackageIdMatch(text: String): SourcePackageIdMatch {
        if (text.isBlank()) return SourcePackageIdMatch()
        if (isAndroidLibraryGradleScript(text)) {
            return SourcePackageIdMatch(isAndroidLibrary = true)
        }

        fun firstValidMatch(regex: Regex): String? =
            regex.findAll(text).firstNotNullOfOrNull { match ->
                val candidate = match.groupValues[1].trim()
                val firstSeg = candidate.substringBefore('.').lowercase(Locale.ROOT)
                if (firstSeg !in GENERIC_PKG_PREFIXES && ApkIntegrityVerifier.isValidPackageName(candidate)) {
                    candidate
                } else {
                    null
                }
            }

        val appId = firstValidMatch(GRADLE_APP_ID_REGEX)
        val fallbackNs = firstValidMatch(GRADLE_NAMESPACE_REGEX) ?: firstValidMatch(MANIFEST_PKG_REGEX)
        return SourcePackageIdMatch(
            applicationId = appId,
            fallbackNamespace = fallbackNs,
            isAndroidLibrary = false
        )
    }

    fun extractPackageIdFromSourceText(text: String): String? =
        extractSourcePackageIdMatch(text).bestPackageId

    fun extractStructuredSourcePackageIds(text: String): List<DiscoveryEvidence> {
        if (text.isBlank() || isAndroidLibraryGradleScript(text)) return emptyList()
        val seen = LinkedHashSet<String>()
        val results = mutableListOf<DiscoveryEvidence>()

        fun addIfValid(rawCandidate: String, sourceDetail: String) {
            val candidate = rawCandidate.trim()
            val firstSeg = candidate.substringBefore('.').lowercase(Locale.ROOT)
            if (firstSeg !in GENERIC_PKG_PREFIXES &&
                ApkIntegrityVerifier.isValidPackageName(candidate) &&
                seen.add(candidate)
            ) {
                results.add(
                    DiscoveryEvidence(
                        tier = DiscoveryEvidenceTier.MANIFEST_APP_ID,
                        packageName = candidate,
                        sourceDetail = sourceDetail
                    )
                )
            }
        }

        GRADLE_APP_ID_REGEX.findAll(text).forEach { addIfValid(it.groupValues[1], "gradle_application_id") }
        GRADLE_NAMESPACE_REGEX.findAll(text).forEach { addIfValid(it.groupValues[1], "gradle_namespace") }
        MANIFEST_PKG_REGEX.findAll(text).forEach { addIfValid(it.groupValues[1], "manifest_package") }
        return results
    }

    private fun isApkSuffixToken(token: String): Boolean {
        if (token.isEmpty()) return true
        if (token[0].isDigit()) return true
        if (PURE_VERSION_SEGMENT_REGEX.matches(token)) return true
        return token.lowercase(Locale.ROOT) in APK_FILENAME_SUFFIX_TOKENS
    }

    fun extractPackageIdFromApkFilename(filename: String): String? {
        val clean = filename.trim().substringAfterLast('/')
        if (clean.length > MAX_APK_FILENAME_LENGTH || !clean.endsWith(".apk", ignoreCase = true)) {
            return null
        }
        val stem = clean.dropLast(4)
        if (stem.isEmpty()) return null

        // Hyphens are never legal in Android package IDs and always delimit version/ABI/flavor suffixes.
        val beforeHyphen = stem.substringBefore('-')
        val rawSegments = beforeHyphen.split('.')
        if (rawSegments.size < 3) return null

        val firstSeg = rawSegments[0]
        if (!LOWERCASE_DOMAIN_PREFIX_REGEX.matches(firstSeg) || firstSeg in GENERIC_PKG_PREFIXES) {
            return null
        }

        val pkgSegments = mutableListOf(firstSeg)
        for (idx in 1 until rawSegments.size) {
            val seg = rawSegments[idx]
            if (isApkSuffixToken(seg)) break

            var effectiveSeg = seg
            var hitUnderscoreSuffix = false
            if (seg.contains('_')) {
                val subParts = seg.split('_')
                val keptParts = mutableListOf<String>()
                for (sub in subParts) {
                    if (isApkSuffixToken(sub)) {
                        hitUnderscoreSuffix = true
                        break
                    }
                    keptParts.add(sub)
                }
                if (keptParts.isEmpty()) break
                effectiveSeg = keptParts.joinToString("_")
            }

            if (!VALID_PKG_SEGMENT_REGEX.matches(effectiveSeg)) break
            pkgSegments.add(effectiveSeg)
            if (hitUnderscoreSuffix) break
        }

        if (pkgSegments.size < 3) return null
        val pkg = pkgSegments.joinToString(".")
        if (!APK_FILENAME_PKG_REGEX.matches(pkg)) return null
        return pkg.takeIf { ApkIntegrityVerifier.isValidPackageName(it) }
    }

    fun extractGradleModulePaths(settingsText: String): List<String> {
        if (settingsText.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        SETTINGS_INCLUDE_QUOTED_REGEX.findAll(settingsText).forEach { match ->
            val raw = match.groupValues[1].trim()
            val segments = raw.trimStart(':')
                .split(':')
                .filter { it.isNotBlank() && it != "." && it != ".." && !it.contains('/') && !it.contains('\\') }
            if (segments.isNotEmpty() && segments.size <= 6) {
                val path = segments.joinToString("/")
                if (path.length <= 128) seen.add(path)
            }
        }
        return seen.sortedByDescending { path ->
            val lower = path.lowercase(Locale.ROOT)
            val tokens = lower.split('/', '-', '_').filter { it.isNotEmpty() }
            val isNonAppModule = tokens.any { token ->
                token in NON_APP_MODULE_TOKENS ||
                    token.startsWith("test") ||
                    token.startsWith("sample") ||
                    token.startsWith("library")
            }
            when {
                lower == "app" -> 100
                isNonAppModule -> 10
                lower.endsWith("-app") || lower.endsWith("_app") || lower.endsWith("/app") -> 90
                lower.contains("android") -> 80
                lower.contains("mobile") || lower.contains("phone") || lower.contains("client") -> 70
                lower.contains("app") -> 60
                lower.contains("wear") || lower.contains("tv") -> 20
                else -> 40
            }
        }.take(32)
    }

    fun findUnambiguousLocalInstalledMatch(
        item: StarredRepoItem,
        installedAppsByPkg: Map<String, String>,
        alreadyBoundPackages: Set<String>
    ): String? {
        if (installedAppsByPkg.isEmpty()) return null
        val slugParts = item.fullSlug.trim().trim('/').split('/').filter { it.isNotBlank() }
        if (slugParts.size < 2) return null
        val ownerRaw = slugParts.first().lowercase(Locale.ROOT)
        val repoRaw = slugParts.last().removeSuffix(".git")
        val normRepo = normalizeMatchToken(repoRaw)
        if (normRepo.length < 4) return null

        val ownerTokens = ownerRaw.split('-', '_', '.')
            .map { normalizeMatchToken(it) }
            .filter { it.length >= 4 }
            .plus(normalizeMatchToken(ownerRaw).takeIf { it.length >= 4 })
            .filterNotNull()
            .distinct()
        val hasHint = hasAndroidHint(item)
        val isGenericRepoName = normRepo in GENERIC_LOCAL_REPO_NAMES

        val matches = installedAppsByPkg.entries.mapNotNull { (pkg, appName) ->
            if (pkg in alreadyBoundPackages) return@mapNotNull null
            val pkgLower = pkg.lowercase(Locale.ROOT)
            val pkgSegments = pkgLower.split('.').map { normalizeMatchToken(it) }
            val pkgTail = pkgSegments.lastOrNull().orEmpty()
            val normAppName = normalizeMatchToken(appName)
            val nameMatches = normRepo == normAppName || normRepo == pkgTail
            if (!nameMatches) return@mapNotNull null

            val ownerInPackage = ownerTokens.any { token ->
                pkgSegments.any { seg -> seg == token || seg.contains(token) }
            }
            if (!ownerInPackage && (!hasHint || isGenericRepoName)) {
                return@mapNotNull null
            }
            pkg
        }
        return matches.singleOrNull()
    }

    fun buildFDroidRepoToPackageIndex(fdroidCacheDir: File?): Map<String, List<String>> {
        if (fdroidCacheDir == null || !fdroidCacheDir.isDirectory) return emptyMap()
        val index = HashMap<String, MutableList<String>>()
        val candidateDirs = buildList {
            add(fdroidCacheDir)
            fdroidCacheDir.listFiles()?.filter { it.isDirectory }?.let { addAll(it) }
        }
        val collector: (String, String) -> Boolean = { repoKey, pkgName ->
            val list = index.getOrPut(repoKey) { mutableListOf() }
            if (pkgName !in list) list.add(pkgName)
            true
        }
        for (dir in candidateDirs) {
            val v2 = File(dir, "index-v2.json")
            if (v2.isFile && v2.length() > 0L) {
                runCatching { streamIndexV2RepoMappings(v2, collector) }
            }
            val v1 = File(dir, "index-v1.json")
            if (v1.isFile && v1.length() > 0L) {
                runCatching { streamIndexV1RepoMappings(v1, collector) }
            }
        }
        return index
    }

    fun buildFDroidPackageToRepoIndex(fdroidCacheDir: File?): Map<String, List<String>> {
        if (fdroidCacheDir == null || !fdroidCacheDir.isDirectory) return emptyMap()
        val index = HashMap<String, MutableList<String>>()
        val candidateDirs = buildList {
            add(fdroidCacheDir)
            fdroidCacheDir.listFiles()?.filter { it.isDirectory }?.let { addAll(it) }
        }
        val collector: (String, String) -> Boolean = { repoKey, pkgName ->
            val list = index.getOrPut(pkgName) { mutableListOf() }
            if (repoKey !in list) list.add(repoKey)
            true
        }
        for (dir in candidateDirs) {
            val v2 = File(dir, "index-v2.json")
            if (v2.isFile && v2.length() > 0L) {
                runCatching { streamIndexV2RepoMappings(v2, collector) }
            }
            val v1 = File(dir, "index-v1.json")
            if (v1.isFile && v1.length() > 0L) {
                runCatching { streamIndexV1RepoMappings(v1, collector) }
            }
        }
        return index
    }

    fun lookupPackageIdInFDroidCache(
        forge: StarredForge,
        fullSlug: String,
        fdroidCacheDir: File?
    ): String? {
        if (fdroidCacheDir == null || !fdroidCacheDir.isDirectory) return null
        val cleanSlug = fullSlug.trim().trim('/').lowercase(Locale.ROOT).removeSuffix(".git")
        if (cleanSlug.isEmpty()) return null
        val targetKey = "${canonicalForgeHost(forge)}/$cleanSlug"

        val candidateDirs = buildList {
            add(fdroidCacheDir)
            fdroidCacheDir.listFiles()?.filter { it.isDirectory }?.let { addAll(it) }
        }
        var foundPkg: String? = null
        val matcher: (String, String) -> Boolean = { repoKey, pkgName ->
            if (repoKey == targetKey) {
                foundPkg = pkgName
                false
            } else true
        }
        for (dir in candidateDirs) {
            val v2 = File(dir, "index-v2.json")
            if (v2.isFile && v2.length() > 0L) {
                runCatching { streamIndexV2RepoMappings(v2, matcher) }
                if (foundPkg != null) return foundPkg
            }
            val v1 = File(dir, "index-v1.json")
            if (v1.isFile && v1.length() > 0L) {
                runCatching { streamIndexV1RepoMappings(v1, matcher) }
                if (foundPkg != null) return foundPkg
            }
        }
        return null
    }

    fun normalizeSourceRepoKey(rawUrl: String?): String? {
        val clean = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val url = clean.toHttpUrlOrNull() ?: return null
        val host = url.host.lowercase(Locale.ROOT).removePrefix("www.")
        val segments = url.pathSegments
            .filter { it.isNotBlank() }
            .map { it.lowercase(Locale.ROOT) }
        if (segments.size < 2) return null

        val effectiveSegments = if (host == "github.com" || host == "codeberg.org") {
            segments.take(2)
        } else {
            val dashIndex = segments.indexOf("-")
            val gitCutoff = segments.withIndex()
                .firstOrNull { (idx, seg) -> idx >= 1 && seg.endsWith(".git") }
                ?.let { it.index + 1 }
            val baseCutoff = if (dashIndex != -1) {
                dashIndex
            } else {
                segments.withIndex()
                    .firstOrNull { (idx, seg) -> idx >= 2 && seg in REPO_SUBPATH_MARKERS }
                    ?.index
                    ?: segments.size
            }
            val cutoffIndex = if (gitCutoff != null) minOf(baseCutoff, gitCutoff) else baseCutoff
            segments.subList(0, cutoffIndex)
        }
        if (effectiveSegments.size < 2) return null

        val repoSegment = effectiveSegments.last().removeSuffix(".git")
        if (repoSegment.isEmpty()) return null
        val normalizedSegments = effectiveSegments.dropLast(1) + repoSegment
        return "$host/${normalizedSegments.joinToString("/")}"
    }

    fun streamIndexV2RepoMappings(
        indexFile: File,
        onEntry: (repoKey: String, pkgName: String) -> Boolean
    ) {
        JsonReader(InputStreamReader(FileInputStream(indexFile).buffered(32_768), StandardCharsets.UTF_8)).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "packages" -> {
                        if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                            reader.beginObject()
                            while (reader.hasNext()) {
                                val pkgName = reader.nextName()
                                var matchedRepoKey: String? = null
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        if (reader.nextName() == "metadata" && reader.peek() == JsonToken.BEGIN_OBJECT) {
                                            reader.beginObject()
                                            while (reader.hasNext()) {
                                                if (reader.nextName() == "sourceCode" && reader.peek() == JsonToken.STRING) {
                                                    matchedRepoKey = normalizeSourceRepoKey(reader.nextString())
                                                } else {
                                                    reader.skipValue()
                                                }
                                            }
                                            reader.endObject()
                                        } else {
                                            reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                } else {
                                    reader.skipValue()
                                }
                                if (matchedRepoKey != null && ApkIntegrityVerifier.isValidPackageName(pkgName)) {
                                    if (!onEntry(matchedRepoKey, pkgName)) return
                                }
                            }
                            reader.endObject()
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
    }

    fun streamIndexV1RepoMappings(
        indexFile: File,
        onEntry: (repoKey: String, pkgName: String) -> Boolean
    ) {
        JsonReader(InputStreamReader(FileInputStream(indexFile).buffered(32_768), StandardCharsets.UTF_8)).use { reader ->
            if (reader.peek() != JsonToken.BEGIN_OBJECT) return
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    "apps" -> {
                        if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                                    var pkgName = ""
                                    var sourceCode = ""
                                    reader.beginObject()
                                    while (reader.hasNext()) {
                                        when (reader.nextName()) {
                                            "packageName" -> if (reader.peek() == JsonToken.STRING) pkgName = reader.nextString() else reader.skipValue()
                                            "sourceCode" -> if (reader.peek() == JsonToken.STRING) sourceCode = reader.nextString() else reader.skipValue()
                                            else -> reader.skipValue()
                                        }
                                    }
                                    reader.endObject()
                                    val repoKey = normalizeSourceRepoKey(sourceCode)
                                    if (repoKey != null && ApkIntegrityVerifier.isValidPackageName(pkgName)) {
                                        if (!onEntry(repoKey, pkgName)) return
                                    }
                                } else {
                                    reader.skipValue()
                                }
                            }
                            reader.endArray()
                        } else {
                            reader.skipValue()
                        }
                    }
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
        }
    }

    fun discoverStarredRepoMatches(
        repos: List<StarredRepoItem>,
        knownBindings: Map<String, RepoBinding>,
        customBindings: Map<String, RepoBinding>,
        installedAppsByPkg: Map<String, String>,
        fdroidRepoToPkgs: Map<String, List<String>> = emptyMap()
    ): List<RepoDiscoveryMatch> {
        val mergedByPkg = LinkedHashMap<String, RepoBinding>(knownBindings.size + customBindings.size)
        mergedByPkg.putAll(knownBindings)
        mergedByPkg.putAll(customBindings)

        val pkgsByForgeRepo = HashMap<Pair<String, String>, MutableList<String>>()
        for ((pkg, binding) in mergedByPkg) {
            val host = binding.resolvedHost.lowercase(Locale.ROOT)
            val isDefaultForgeHost = when (binding.type.lowercase(Locale.ROOT)) {
                "github" -> host == "github.com" || host == "www.github.com"
                "gitlab" -> host == "gitlab.com" || host == "www.gitlab.com"
                "codeberg" -> host == "codeberg.org" || host == "www.codeberg.org"
                else -> false
            }
            if (!isDefaultForgeHost) continue
            val key = binding.type.lowercase(Locale.ROOT) to binding.repo.trim().lowercase(Locale.ROOT)
            pkgsByForgeRepo.getOrPut(key) { mutableListOf() }.add(pkg)
        }

        val distinctRepos = repos.distinctBy { it.forge.typeKey to it.fullSlug.lowercase(Locale.ROOT) }
        val directMatchedAll = hashSetOf<String>()
        val precomputedDirect = distinctRepos.associate { item ->
            val lookupKey = item.forge.typeKey to item.fullSlug.lowercase(Locale.ROOT)
            val fdroidKey = canonicalFDroidRepoKey(item.forge, item.fullSlug)
            val directPkgs = pkgsByForgeRepo[lookupKey].orEmpty()
            val fdroidPkgs = fdroidRepoToPkgs[fdroidKey].orEmpty()
            val combined = (directPkgs + fdroidPkgs).distinct()
            directMatchedAll.addAll(combined)
            lookupKey to Triple(directPkgs, fdroidPkgs, combined)
        }

        val localMatchCandidates = HashMap<Pair<String, String>, String>()
        val localMatchCountByPkg = HashMap<String, Int>()
        for (item in distinctRepos) {
            val lookupKey = item.forge.typeKey to item.fullSlug.lowercase(Locale.ROOT)
            val (_, _, combined) = precomputedDirect[lookupKey] ?: continue
            if (combined.isNotEmpty()) continue
            val localPkg = findUnambiguousLocalInstalledMatch(
                item = item,
                installedAppsByPkg = installedAppsByPkg,
                alreadyBoundPackages = mergedByPkg.keys + directMatchedAll
            )
            if (localPkg != null) {
                localMatchCandidates[lookupKey] = localPkg
                localMatchCountByPkg[localPkg] = (localMatchCountByPkg[localPkg] ?: 0) + 1
            }
        }

        return distinctRepos.map { item ->
            val lookupKey = item.forge.typeKey to item.fullSlug.lowercase(Locale.ROOT)
            val (directPkgs, fdroidPkgs, directAndFdroidPkgs) = precomputedDirect[lookupKey]
                ?: Triple(emptyList(), emptyList(), emptyList())
            val localMatchedPkg = localMatchCandidates[lookupKey]?.takeIf { localMatchCountByPkg[it] == 1 }
            val matchedPkgs = if (directAndFdroidPkgs.isNotEmpty()) {
                directAndFdroidPkgs
            } else {
                listOfNotNull(localMatchedPkg)
            }
            val installedPkg = matchedPkgs.firstOrNull { it in installedAppsByPkg }
            val chosenPkg = installedPkg ?: matchedPkgs.firstOrNull()
            val existingCustom = if (chosenPkg != null) customBindings[chosenPkg] else null
            val baseBinding = RepoBinding(
                type = item.forge.typeKey,
                repo = item.fullSlug,
                host = null,
                assetFilter = existingCustom?.assetFilter ?: chosenPkg?.let { mergedByPkg[it]?.assetFilter },
                assetFilterRegex = existingCustom?.assetFilterRegex ?: chosenPkg?.let { mergedByPkg[it]?.assetFilterRegex },
                displayLabel = existingCustom?.displayLabel
            )

            val evidences = buildList {
                directPkgs.forEach { pkg ->
                    val sourceTag = if (customBindings.containsKey(pkg)) "custom_binding" else "known_repos_binding"
                    add(
                        DiscoveryEvidence(
                            tier = DiscoveryEvidenceTier.EXACT_PACKAGE_ID,
                            packageName = pkg,
                            sourceDetail = sourceTag
                        )
                    )
                }
                fdroidPkgs.forEach { pkg ->
                    add(
                        DiscoveryEvidence(
                            tier = DiscoveryEvidenceTier.FDROID_INDEX_CACHE,
                            packageName = pkg,
                            sourceDetail = "fdroid_index_cache"
                        )
                    )
                }
                if (hasAndroidHint(item)) {
                    add(
                        DiscoveryEvidence(
                            tier = DiscoveryEvidenceTier.REPO_METADATA,
                            packageName = null,
                            sourceDetail = "android_repo_metadata"
                        )
                    )
                }
                if (localMatchedPkg != null) {
                    add(
                        DiscoveryEvidence(
                            tier = DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY,
                            packageName = localMatchedPkg,
                            sourceDetail = "unambiguous_local_name_match"
                        )
                    )
                }
            }

            val rankedEvidences = rankEvidences(evidences)
            val highestTier = rankedEvidences.firstOrNull()?.tier
                ?: DiscoveryEvidenceTier.NAME_SIMILARITY_SUGGESTION_ONLY
            val matchKind = when {
                installedPkg != null -> StarredMatchKind.MATCHED_INSTALLED
                chosenPkg != null -> StarredMatchKind.MATCHED_WATCHLIST
                hasAndroidHint(item) -> StarredMatchKind.UNMAPPED_ANDROID_HINT
                else -> StarredMatchKind.UNMAPPED_OTHER
            }

            RepoDiscoveryMatch(
                item = item,
                binding = baseBinding,
                matchedPackageName = chosenPkg,
                matchedAppName = installedPkg?.let { installedAppsByPkg[it] },
                alreadyCustomLinked = chosenPkg != null && customBindings.containsKey(chosenPkg),
                matchKind = matchKind,
                highestTier = highestTier,
                evidences = rankedEvidences
            )
        }
    }
}
