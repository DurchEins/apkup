package com.apkup.repository

import android.content.Context
import android.util.Log
import com.apkup.data.repomapping.RepoBinding
import com.apkup.prefs.Prefs
import com.apkup.util.ApkSignatureVerifier
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.InputStreamReader
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class KnownRepoEntry(
    val `package`: String = "",
    val type: String = "github",
    val repo: String = "",
    val host: String? = null,
    val assetFilter: String? = null,
    val assetFilterRegex: String? = null
)

object RepoHostValidator {

    /**
     * Trusted public forge hosts allowed for passive `sourceCode` metadata harvesting (`F-04a`).
     */
    val TRUSTED_HARVEST_HOSTS = setOf(
        "github.com",
        "www.github.com",
        "gitlab.com",
        "www.gitlab.com",
        "codeberg.org",
        "www.codeberg.org",
        "code.videolan.org",
        "code.briarproject.org",
        "invent.kde.org",
        "framagit.org"
    )

    /**
     * Known public self-hosted GitLab instances recognized automatically without `/-/` in the URL.
     */
    val KNOWN_PUBLIC_GITLAB_HOSTS = setOf(
        "gitlab.com",
        "www.gitlab.com",
        "invent.kde.org",
        "code.videolan.org",
        "code.briarproject.org",
        "framagit.org",
        "salsa.debian.org",
        "gitlab.gnome.org",
        "gitlab.freedesktop.org",
        "source.puri.sm"
    )

    /**
     * Common repository subpath markers stripped from GitLab/generic repository URLs
     * when no `/-/` separator is present.
     */
    internal val REPO_SUBPATH_MARKERS = setOf(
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

    private val NON_FORGE_DOMAINS = setOf(
        "f-droid.org",
        "www.f-droid.org",
        "apt.izzysoft.de",
        "izzyondroid.org",
        "apkmirror.com",
        "www.apkmirror.com",
        "apkpure.com",
        "www.apkpure.com",
        "play.google.com",
        "uptodown.com"
    )

    private val SAFE_SLUG_SEGMENT_REGEX = Regex("^[A-Za-z0-9_.-]+$")
    private val HEX_LABEL_REGEX = Regex("^0x[0-9a-f]+$")
    private val ALWAYS_BLOCKED_HOSTNAMES = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "metadata.google.internal",
        "metadata.goog"
    )
    private val LOCAL_TLDS = setOf("local", "lan", "internal", "home", "arpa", "corp", "intranet")

    fun isNonForgeStoreDomain(host: String): Boolean {
        val h = host.trim().lowercase(Locale.ROOT)
        return h in NON_FORGE_DOMAINS || NON_FORGE_DOMAINS.any { h.endsWith(".$it") }
    }

    internal fun normalizeHost(rawHost: String?): String {
        val trimmed = rawHost?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            val inner = trimmed.substring(1, trimmed.length - 1)
            // Only IPv6 literals may be bracket-enclosed per RFC 3986
            if (inner.contains(':')) inner else trimmed
        } else {
            trimmed
        }
    }

    internal fun isAlwaysBlockedHostname(normalizedHost: String): Boolean =
        normalizedHost in ALWAYS_BLOCKED_HOSTNAMES ||
            normalizedHost.endsWith(".localhost") ||
            normalizedHost.endsWith(".localhost.localdomain")

    internal fun isLanHostOrLocalDomain(rawHost: String?): Boolean {
        val normalized = normalizeHost(rawHost)
        if (normalized.isEmpty()) return false
        return isAllowedRepoHost(normalized, allowLanHosts = true) &&
            !isAllowedRepoHost(normalized, allowLanHosts = false)
    }

    /**
     * Validates a resolved [java.net.InetAddress] against SSRF rules without performing DNS lookups.
     */
    fun isAllowedResolvedAddress(address: java.net.InetAddress, allowLanHosts: Boolean): Boolean =
        isAllowedIpBytes(address.address, allowLanHosts)

    /**
     * Parses a canonical dotted-quad IPv4 literal (rejecting octal leading zeros and non-canonical forms).
     */
    internal fun parseCanonicalIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            out[i] = value.toByte()
        }
        return out
    }

    /**
     * Parses a canonical IPv6 literal (with optional `::` compression and embedded IPv4 suffix) into 16 bytes
     * without triggering any DNS lookup.
     */
    internal fun parseCanonicalIpv6Bytes(host: String): ByteArray? {
        if (!host.contains(':')) return null
        val doubleColonParts = host.split("::")
        if (doubleColonParts.size > 2) return null
        val hasCompression = doubleColonParts.size == 2

        val leftTokens = if (doubleColonParts[0].isEmpty()) {
            emptyList()
        } else {
            doubleColonParts[0].split(':')
        }
        val rightTokens = if (hasCompression && doubleColonParts[1].isNotEmpty()) {
            doubleColonParts[1].split(':')
        } else {
            emptyList()
        }

        val leftHextets = mutableListOf<Int>()
        val rightHextets = mutableListOf<Int>()
        var embeddedV4: ByteArray? = null

        fun parseHexHextet(token: String): Int? {
            if (token.isEmpty() || token.length > 4 || !token.all { it in '0'..'9' || it in 'a'..'f' }) {
                return null
            }
            return token.toIntOrNull(16)
        }

        for (idx in leftTokens.indices) {
            val token = leftTokens[idx]
            if (token.contains('.')) {
                if (hasCompression || idx != leftTokens.lastIndex) return null
                embeddedV4 = parseCanonicalIpv4Bytes(token) ?: return null
            } else {
                leftHextets += parseHexHextet(token) ?: return null
            }
        }

        for (idx in rightTokens.indices) {
            val token = rightTokens[idx]
            if (token.contains('.')) {
                if (idx != rightTokens.lastIndex) return null
                embeddedV4 = parseCanonicalIpv4Bytes(token) ?: return null
            } else {
                rightHextets += parseHexHextet(token) ?: return null
            }
        }

        val totalHextets = leftHextets.size + rightHextets.size + if (embeddedV4 != null) 2 else 0
        if (hasCompression) {
            if (totalHextets >= 8) return null
        } else {
            if (totalHextets != 8) return null
        }

        val bytes = ByteArray(16)
        var pos = 0
        for (h in leftHextets) {
            bytes[pos++] = ((h ushr 8) and 0xFF).toByte()
            bytes[pos++] = (h and 0xFF).toByte()
        }
        val zeroHextets = 8 - totalHextets
        pos += zeroHextets * 2
        for (h in rightHextets) {
            bytes[pos++] = ((h ushr 8) and 0xFF).toByte()
            bytes[pos++] = (h and 0xFF).toByte()
        }
        if (embeddedV4 != null) {
            System.arraycopy(embeddedV4, 0, bytes, pos, 4)
        }
        return bytes
    }

    internal fun isAllowedIpBytes(bytes: ByteArray, allowLanHosts: Boolean): Boolean {
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 0xFF
            val b = bytes[1].toInt() and 0xFF
            // Always blocked: 0.0.0.0/8, 127.0.0.0/8 (loopback), 169.254.0.0/16 (link-local / cloud metadata),
            // 100.64.0.0/10 (CGNAT), 224.0.0.0+ (multicast/reserved)
            if (a == 0 || a == 127 || a >= 224) return false
            if (a == 169 && b == 254) return false
            if (a == 100 && b in 64..127) return false

            val isRfc1918 = a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
            if (isRfc1918) return allowLanHosts
            return true
        }
        if (bytes.size == 16) {
            val isUnspecified = bytes.all { it == 0.toByte() }
            if (isUnspecified) return false

            val isLoopback = (0 until 15).all { bytes[it] == 0.toByte() } && bytes[15] == 1.toByte()
            if (isLoopback) return false

            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF

            // Link-local fe80::/10
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return false
            // Multicast ff00::/8
            if (b0 == 0xFF) return false

            // IPv4-mapped ::ffff:0:0/96
            val isV4Mapped = (0 until 10).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            if (isV4Mapped) {
                return isAllowedIpBytes(bytes.copyOfRange(12, 16), allowLanHosts)
            }

            // Deprecated IPv4-compatible ::0.0.0.0/96 (excludes :: and ::1 handled above)
            val isV4Compatible = (0 until 12).all { bytes[it] == 0.toByte() }
            if (isV4Compatible) {
                return isAllowedIpBytes(bytes.copyOfRange(12, 16), allowLanHosts)
            }

            // IPv4-translated ::ffff:0:0:0/96 (RFC 2765)
            val isV4Translated = (0 until 8).all { bytes[it] == 0.toByte() } &&
                bytes[8] == 0xFF.toByte() && bytes[9] == 0xFF.toByte() &&
                bytes[10] == 0.toByte() && bytes[11] == 0.toByte()
            if (isV4Translated) {
                return isAllowedIpBytes(bytes.copyOfRange(12, 16), allowLanHosts)
            }

            // NAT64 well-known prefix 64:ff9b::/96
            val isNat64 = b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B &&
                (4 until 12).all { bytes[it] == 0.toByte() }
            if (isNat64) {
                return isAllowedIpBytes(bytes.copyOfRange(12, 16), allowLanHosts)
            }

            // 6to4 prefix 2002::/16 (bytes 2..5 contain embedded IPv4)
            if (b0 == 0x20 && b1 == 0x02) {
                return isAllowedIpBytes(bytes.copyOfRange(2, 6), allowLanHosts)
            }

            // AWS EC2 IPv6 metadata endpoint fd00:ec2::254 is always blocked even when allowLanHosts == true
            val isAwsV6Metadata = b0 == 0xFD && b1 == 0x00 && b2 == 0x0E && b3 == 0xC2 &&
                (4 until 14).all { bytes[it] == 0.toByte() } &&
                (bytes[14].toInt() and 0xFF) == 0x02 && (bytes[15].toInt() and 0xFF) == 0x54
            if (isAwsV6Metadata) return false

            // IPv6 Unique Local Address fc00::/7
            if ((b0 and 0xFE) == 0xFC) return allowLanHosts

            // Deprecated IPv6 site-local fec0::/10
            if (b0 == 0xFE && (b1 and 0xC0) == 0xC0) return allowLanHosts

            return true
        }
        return false
    }

    /**
     * Validates a repository host against SSRF / loopback / cloud-metadata / private-LAN rules (`F-04b`, `HIGH-04`).
     *
     * - Loopback (`127.0.0.0/8`, `::1`, `localhost`), `0.0.0.0/8`, link-local / AWS-GCP metadata (`169.254.0.0/16`,
     *   `fe80::/10`), multicast (`224.0.0.0+`), and CGNAT (`100.64.0.0/10`) are ALWAYS rejected.
     * - RFC1918 LAN IPs (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), IPv6 ULA (`fc00::/7`), and `.local`/`.lan`
     *   hosts are ONLY allowed when `allowLanHosts == true` (manual user entry in `LinkRepoDialog` over HTTPS).
     */
    fun isAllowedRepoHost(rawHost: String?, allowLanHosts: Boolean): Boolean {
        val host = normalizeHost(rawHost)
        if (host.isEmpty() || host.length > 253) return false
        if (host.any { it.isWhitespace() || it.code < 0x20 || it in "/\\?#@%[]" }) return false

        if (isAlwaysBlockedHostname(host)) {
            return false
        }

        // Canonical IPv6 literal checks without DNS lookup
        if (host.contains(':')) {
            val ipv6Bytes = parseCanonicalIpv6Bytes(host) ?: return false
            return isAllowedIpBytes(ipv6Bytes, allowLanHosts)
        }

        // Canonical IPv4 literal checks without DNS lookup
        val ipv4Bytes = parseCanonicalIpv4Bytes(host)
        if (ipv4Bytes != null) {
            return isAllowedIpBytes(ipv4Bytes, allowLanHosts)
        }

        // Reject hex/octal/decimal integer IP obfuscations (e.g. 0x7f000001, 017700000001, 2130706433)
        if (host.all { it.isDigit() } || host.startsWith("0x")) {
            return false
        }

        // Hostname label validation
        val labels = host.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) {
            return false
        }
        if (!labels.all { label -> label.all { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '-' } }) {
            return false
        }

        val tld = labels.last()
        // Reject obfuscated multi-part IPv4 tricks (e.g. 0177.0.0.1, 0x7f.0.0.1, 127.1, 0x7f.0x1)
        if (tld.all { it.isDigit() } || HEX_LABEL_REGEX.matches(tld)) {
            return false
        }

        val isLocalDomain = labels.size < 2 || tld in LOCAL_TLDS
        if (isLocalDomain) {
            return allowLanHosts
        }

        return true
    }

    fun isValidRepoSlugSegments(segments: List<String>): Boolean {
        if (segments.size < 2) return false
        return segments.all { seg ->
            seg.isNotBlank() && seg != "." && seg != ".." && SAFE_SLUG_SEGMENT_REGEX.matches(seg)
        }
    }
}

class RepoMappingManager(
    private val context: Context?,
    private val prefs: Prefs,
    private val gson: Gson
) {
    private val knownReposMap = ConcurrentHashMap<String, RepoBinding>()
    private val harvestedReposMap = ConcurrentHashMap<String, RepoBinding>()
    private val incompatibleRepoSignaturesMap = ConcurrentHashMap<String, String>()
    private var isKnownReposLoaded = false

    init {
        loadKnownRepos()
        loadIncompatibleSignatures()
    }

    private fun loadKnownRepos() {
        val ctx = context ?: return
        if (isKnownReposLoaded) return
        runCatching {
            ctx.assets.open("repos/known_repos.json").use { stream ->
                InputStreamReader(stream, Charsets.UTF_8).use { reader ->
                    val type = object : TypeToken<List<KnownRepoEntry>>() {}.type
                    val list: List<KnownRepoEntry>? = gson.fromJson(reader, type)
                    list?.forEach { entry ->
                        if (entry.`package`.isNotBlank() && entry.repo.isNotBlank()) {
                            knownReposMap[entry.`package`] = RepoBinding(
                                type = entry.type.lowercase(Locale.ROOT),
                                repo = entry.repo.trim(),
                                host = entry.host?.trim()?.takeIf { it.isNotBlank() },
                                assetFilter = entry.assetFilter?.trim()?.takeIf { it.isNotBlank() },
                                assetFilterRegex = entry.assetFilterRegex?.trim()?.takeIf { it.isNotEmpty() }
                            )
                        }
                    }
                    isKnownReposLoaded = true
                    Log.i("RepoMappingManager", "Loaded ${knownReposMap.size} known repo mappings from assets.")
                }
            }
        }.onFailure { error ->
            Log.e("RepoMappingManager", "Failed to load known repos from assets", error)
        }
    }

    private fun loadIncompatibleSignatures() {
        runCatching {
            incompatibleRepoSignaturesMap.putAll(prefs.readIncompatibleRepoSignaturesSafe())
        }
    }

    internal fun putKnownRepoForTest(packageName: String, binding: RepoBinding) {
        knownReposMap[packageName] = binding
    }

    fun hasCustomBinding(packageName: String): Boolean =
        getCustomBindings().containsKey(packageName)

    fun getCustomBinding(packageName: String): RepoBinding? =
        getCustomBindings()[packageName]

    fun getMappedPackages(): Set<String> =
        getCustomBindings().keys + knownReposMap.keys + harvestedReposMap.keys

    fun getKnownBindings(): Map<String, RepoBinding> =
        knownReposMap.toMap()

    fun getBinding(packageName: String): RepoBinding? {
        // 1. User manual binding has highest priority
        val custom = getCustomBindings()
        custom[packageName]?.let { return it }

        // 2. Curated built-in known repos
        knownReposMap[packageName]?.let { return it }

        // 3. Passively harvested repo links (restricted to trusted public forges, F-04a)
        return harvestedReposMap[packageName]
    }

    fun getCompatibleBinding(packageName: String, installedSha256: String?): RepoBinding? {
        val binding = getBinding(packageName) ?: return null
        if (isSignatureIncompatible(packageName, binding, installedSha256)) {
            runCatching {
                Log.i(
                    "RepoMappingManager",
                    "Skipping ${binding.type} repo ${binding.repo} for $packageName: known signing certificate mismatch with installed app"
                )
            }
            return null
        }
        return binding
    }

    fun getCustomBindings(): Map<String, RepoBinding> = prefs.readCustomRepoBindingsSafe()

    fun setCustomBinding(packageName: String, binding: RepoBinding?) {
        if (binding == null) {
            prefs.removeCustomRepoBinding(packageName)
        } else {
            prefs.putCustomRepoBinding(packageName, binding)
        }
        clearSignatureIncompatible(packageName)
    }

    fun setCustomBindings(newBindings: Map<String, RepoBinding>) {
        if (newBindings.isEmpty()) return
        val sanitized = newBindings.filter { (pkg, binding) ->
            pkg.isNotBlank() &&
                binding.repo.isNotBlank() &&
                RepoHostValidator.isAllowedRepoHost(binding.resolvedHost, allowLanHosts = false)
        }
        if (sanitized.isEmpty()) return
        val current = getCustomBindings().toMutableMap()
        current.putAll(sanitized)
        prefs.writeCustomRepoBindings(current)
        sanitized.keys.forEach { clearSignatureIncompatible(it) }
    }

    /**
     * Passively harvests repository URLs from F-Droid/IzzyOnDroid metadata ONLY if the URL uses HTTPS
     * and points to a trusted public forge (`F-04a`).
     */
    fun registerHarvestedRepo(packageName: String, sourceUrl: String) {
        if (packageName.isBlank() || sourceUrl.isBlank()) return
        val trimmed = sourceUrl.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return
        val uri = runCatching { URI.create(trimmed) }.getOrNull() ?: return
        val host = uri.host?.lowercase(Locale.ROOT) ?: return
        if (host !in RepoHostValidator.TRUSTED_HARVEST_HOSTS) return

        val parsed = parseRepoUrl(trimmed, allowLanHosts = false) ?: return
        harvestedReposMap[packageName] = parsed
    }

    fun removeHarvestedRepo(packageName: String) {
        if (packageName.isBlank()) return
        harvestedReposMap.remove(packageName)
    }

    @Synchronized
    fun markSignatureIncompatible(
        packageName: String,
        binding: RepoBinding,
        installedSha256: String?
    ) {
        val cleanSha = ApkSignatureVerifier.normalizeHash(installedSha256)
        if (packageName.isBlank() || cleanSha.isEmpty() || cleanSha == ApkSignatureVerifier.EMPTY_SHA256) {
            return
        }
        val harvested = harvestedReposMap[packageName]
        if (harvested != null && harvested.canonicalKey() == binding.canonicalKey()) {
            harvestedReposMap.remove(packageName)
        }
        val value = "${binding.canonicalKey()}|$cleanSha"
        if (incompatibleRepoSignaturesMap[packageName] != value) {
            incompatibleRepoSignaturesMap[packageName] = value
            prefs.writeIncompatibleRepoSignatures(incompatibleRepoSignaturesMap.toMap())
        }
    }

    @Synchronized
    fun clearSignatureIncompatible(packageName: String) {
        if (incompatibleRepoSignaturesMap.remove(packageName) != null) {
            prefs.writeIncompatibleRepoSignatures(incompatibleRepoSignaturesMap.toMap())
        }
    }

    fun isSignatureIncompatible(
        packageName: String,
        binding: RepoBinding,
        installedSha256: String?
    ): Boolean {
        val cleanSha = ApkSignatureVerifier.normalizeHash(installedSha256)
        if (packageName.isBlank() || cleanSha.isEmpty() || cleanSha == ApkSignatureVerifier.EMPTY_SHA256) {
            return false
        }
        val expected = "${binding.canonicalKey()}|$cleanSha"
        return incompatibleRepoSignaturesMap[packageName] == expected
    }

    /**
     * Parses a GitHub/GitLab/Codeberg repository URL or `owner/repo` slug (`F-03`, `F-04b`).
     *
     * @param allowLanHosts False by default (blocks private/LAN IPs on imports/harvesting);
     *                      set to true ONLY when the user manually enters a repo URL in `LinkRepoDialog`.
     */
    fun parseRepoUrl(
        input: String,
        allowLanHosts: Boolean = false,
        hintSource: String? = null
    ): RepoBinding? = Companion.parseRepoUrlStatic(input, allowLanHosts, hintSource)

    companion object {
        fun parseRepoUrlStatic(
            input: String,
            allowLanHosts: Boolean = false,
            hintSource: String? = null
        ): RepoBinding? {
            val raw = input.trim()
            if (raw.isBlank()) return null

            if (raw.contains("://")) {
                if (!raw.startsWith("https://", ignoreCase = true)) {
                    // Reject cleartext http:// or non-HTTPS schemes
                    return null
                }
                val uri = runCatching { URI.create(raw) }.getOrNull() ?: return null
                if (uri.userInfo != null) {
                    // Disallow embedded credentials
                    return null
                }
                if (uri.port != -1) {
                    // Allow custom port only when manual LAN host is explicitly opted in and port is valid
                    if (!allowLanHosts || uri.port !in 1..65535) return null
                }
                val customPort = uri.port.takeIf { allowLanHosts && it in 1..65535 && it != 443 }
                val rawHost = uri.host?.lowercase(Locale.ROOT).orEmpty()
                if (!RepoHostValidator.isAllowedRepoHost(rawHost, allowLanHosts)) {
                    return null
                }
                if (RepoHostValidator.isNonForgeStoreDomain(rawHost)) {
                    return null
                }

                val path = uri.path?.trim('/') ?: return null
                val segments = path.split("/").filter { it.isNotBlank() }
                if (segments.size < 2) return null

                fun buildCodebergBinding(): RepoBinding? {
                    val owner = segments[0]
                    val repo = segments[1].removeSuffix(".git")
                    if (!RepoHostValidator.isValidRepoSlugSegments(listOf(owner, repo))) return null
                    val normalizedHost = if (rawHost == "www.codeberg.org") "codeberg.org" else rawHost
                    return RepoBinding(
                        type = "codeberg",
                        repo = "$owner/$repo",
                        host = normalizedHost,
                        port = customPort
                    )
                }

                fun buildGitLabBinding(): RepoBinding? {
                    val dashIndex = segments.indexOf("-")
                    val gitCutoff = segments.withIndex()
                        .firstOrNull { (idx, seg) -> idx >= 1 && seg.endsWith(".git", ignoreCase = true) }
                        ?.let { it.index + 1 }
                    val baseCutoff = if (dashIndex != -1) {
                        dashIndex
                    } else {
                        segments.withIndex()
                            .firstOrNull { (idx, seg) ->
                                idx >= 2 && seg.lowercase(Locale.ROOT) in RepoHostValidator.REPO_SUBPATH_MARKERS
                            }
                            ?.index
                            ?: segments.size
                    }
                    val cutoffIndex = if (gitCutoff != null) minOf(baseCutoff, gitCutoff) else baseCutoff
                    val effectiveSegments = segments.subList(0, cutoffIndex)
                    if (effectiveSegments.size < 2) return null
                    val cleanedSegments = effectiveSegments.mapIndexed { idx, seg ->
                        if (idx == effectiveSegments.lastIndex && seg.endsWith(".git", ignoreCase = true)) {
                            seg.dropLast(4)
                        } else {
                            seg
                        }
                    }
                    if (!RepoHostValidator.isValidRepoSlugSegments(cleanedSegments)) return null
                    val cleanRepo = cleanedSegments.joinToString("/")
                    val normalizedHost = if (rawHost == "www.gitlab.com") "gitlab.com" else rawHost
                    return RepoBinding(
                        type = "gitlab",
                        repo = cleanRepo,
                        host = normalizedHost,
                        port = customPort
                    )
                }

                // Stage 1: Evaluate unambiguous host and path signals BEFORE hintSource
                val isExplicitGitHub = rawHost == "github.com" || rawHost == "www.github.com"
                val isExplicitCodeberg = rawHost == "codeberg.org" ||
                    rawHost == "www.codeberg.org" ||
                    rawHost.endsWith(".codeberg.org") ||
                    rawHost.contains("forgejo") ||
                    rawHost.contains("gitea")
                val isExplicitGitLab = rawHost in RepoHostValidator.KNOWN_PUBLIC_GITLAB_HOSTS ||
                    rawHost.startsWith("gitlab.") ||
                    rawHost.contains(".gitlab.") ||
                    segments.contains("-")

                if (isExplicitGitHub) {
                    val owner = segments[0]
                    val repo = segments[1].removeSuffix(".git")
                    if (!RepoHostValidator.isValidRepoSlugSegments(listOf(owner, repo))) return null
                    return RepoBinding(type = "github", repo = "$owner/$repo")
                }
                if (isExplicitCodeberg) {
                    return buildCodebergBinding()
                }
                if (isExplicitGitLab) {
                    return buildGitLabBinding()
                }

                // Stage 2: Fallback to hintSource / allowLanHosts only for generic self-hosted domains
                val normalizedHint = hintSource?.trim()?.lowercase(Locale.ROOT).orEmpty()
                return when {
                    normalizedHint.contains("codeberg") ||
                        normalizedHint.contains("forgejo") ||
                        normalizedHint.contains("gitea") -> buildCodebergBinding()

                    normalizedHint.contains("gitlab") || allowLanHosts -> buildGitLabBinding()

                    else -> {
                        // Do NOT hijack unknown third-party domains to GitHub (F-03 / HIGH-03)!
                        null
                    }
                }
            }

            // Reject strings with whitespace or URL-like punctuation when parsing `owner/repo` slug
            if (raw.any { it.isWhitespace() || it in "?#@:" }) return null
            val normalizedHint = hintSource?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val resolvedType = when {
                normalizedHint.contains("codeberg") || normalizedHint.contains("forgejo") || normalizedHint.contains("gitea") -> "codeberg"
                normalizedHint.contains("gitlab") -> "gitlab"
                else -> "github"
            }
            val parts = raw.split("/").filter { it.isNotBlank() }
            val validArity = if (resolvedType == "gitlab") parts.size >= 2 else parts.size == 2
            if (validArity) {
                val cleanedParts = parts.mapIndexed { idx, seg ->
                    if (idx == parts.lastIndex) seg.removeSuffix(".git") else seg
                }
                if (!RepoHostValidator.isValidRepoSlugSegments(cleanedParts)) return null
                return RepoBinding(type = resolvedType, repo = cleanedParts.joinToString("/"))
            }

            return null
        }
    }
}
