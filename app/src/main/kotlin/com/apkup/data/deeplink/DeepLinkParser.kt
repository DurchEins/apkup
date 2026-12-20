package com.apkup.data.deeplink

import com.apkup.data.fdroid.FDroidRepoConfig
import com.apkup.data.repomapping.RepoBinding
import com.apkup.repository.RepoHostValidator
import com.apkup.repository.RepoMappingManager
import com.apkup.util.ApkIntegrityVerifier
import com.google.gson.JsonParser
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale

enum class DeepLinkRejectReason {
    EMPTY_OR_MALFORMED,
    UNSUPPORTED_SCHEME_OR_HOST,
    INSECURE_PROTOCOL,
    EMBEDDED_CREDENTIALS,
    DISALLOWED_HOST,
    PATH_TRAVERSAL,
    PAYLOAD_TOO_LARGE,
    INVALID_FINGERPRINT,
    INVALID_JSON,
    INVALID_PACKAGE,
    UNSUPPORTED_REPO_URL
}

sealed interface DeepLinkAction {
    data class AddFDroidRepo(
        val config: FDroidRepoConfig,
        val rawScheme: String
    ) : DeepLinkAction

    data class ImportObtainium(
        val rawJson: String
    ) : DeepLinkAction

    data class AddAppOrRepo(
        val repoBinding: RepoBinding,
        val rawUrl: String,
        val packageName: String? = null,
        val appName: String? = null
    ) : DeepLinkAction

    data class Invalid(
        val reason: DeepLinkRejectReason
    ) : DeepLinkAction

    data object OpenApp : DeepLinkAction

    data class NavigateScreen(
        val destination: String,
        val triggerCheck: Boolean = false,
        val packageName: String? = null
    ) : DeepLinkAction
}

object DeepLinkParser {

    const val APP_LINK_HOST = "durcheins.github.io"
    const val APP_LINK_PREFIX = "/apkup/open/"
    const val MAX_TARGET_URL_LENGTH = 2048
    const val MAX_OBTAINIUM_PAYLOAD_BYTES = 256 * 1024
    private const val MAX_OUTER_URI_LENGTH = MAX_OBTAINIUM_PAYLOAD_BYTES + 4096
    private const val MAX_DISPLAY_NAME_LENGTH = 120

    private val APKUP_BACKUP_MARKER_KEYS = setOf(
        "customRepoBindings",
        "exportedAtMillis",
        "sourcePriorityOrder",
        "useApkMirror"
    )

    fun parse(rawUri: String?): DeepLinkAction {
        if (rawUri == null) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (hasControlChars(rawUri)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (trimmed.length > MAX_OUTER_URI_LENGTH) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
        }

        val schemeSep = trimmed.indexOf("://")
        if (schemeSep <= 0) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        val scheme = trimmed.substring(0, schemeSep).lowercase(Locale.ROOT)
        return when (scheme) {
            "fdroidrepo", "fdroidrepos" -> parseFDroidScheme(trimmed, scheme)
            "obtainium" -> parseObtainiumScheme(trimmed)
            "apkup" -> parseApkUpScheme(trimmed)
            "https" -> parseAppLinkHttps(trimmed)
            "http" -> DeepLinkAction.Invalid(DeepLinkRejectReason.INSECURE_PROTOCOL)
            else -> DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }
    }

    private fun parseApkUpScheme(trimmed: String): DeepLinkAction {
        if (trimmed.length > MAX_TARGET_URL_LENGTH) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
        }
        if (hasAuthorityAtSign(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (hasRawPathTraversal(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PATH_TRAVERSAL)
        }
        val rest = trimmed.substringAfter("://")
        if (rest.isBlank()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        val fakeHttp = "https://$rest".toHttpUrlOrNull()
            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        if (fakeHttp.username.isNotEmpty() || fakeHttp.password.isNotEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (fakeHttp.port != 443) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }

        val host = fakeHttp.host.lowercase(Locale.ROOT)
        val segments = fakeHttp.pathSegments
            .filter { it.isNotEmpty() }
            .map { it.lowercase(Locale.ROOT) }

        return when {
            host == "updates" && segments.isEmpty() ->
                DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = false)
            host == "updates" && segments == listOf("check") ->
                DeepLinkAction.NavigateScreen(destination = "updates", triggerCheck = true)
            host == "apps" && segments.isEmpty() -> {
                val pkg = fakeHttp.queryParameter("package")?.trim()?.takeIf { it.isNotEmpty() }
                if (pkg != null && !ApkIntegrityVerifier.isValidPackageName(pkg)) {
                    DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_PACKAGE)
                } else {
                    DeepLinkAction.NavigateScreen(
                        destination = "apps",
                        triggerCheck = false,
                        packageName = pkg
                    )
                }
            }
            host == "watchlist" && segments.isEmpty() ->
                DeepLinkAction.NavigateScreen(destination = "watchlist", triggerCheck = false)
            host == "settings" && segments.isEmpty() ->
                DeepLinkAction.NavigateScreen(destination = "settings", triggerCheck = false)
            else -> DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }
    }

    private fun parseFDroidScheme(trimmed: String, rawScheme: String): DeepLinkAction {
        val afterScheme = trimmed.substringAfter("://")
        if (afterScheme.isBlank()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (afterScheme.startsWith("http://", ignoreCase = true)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.INSECURE_PROTOCOL)
        }
        if (afterScheme.contains("://")) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        val candidateHttps = "https://$afterScheme"
        return parseFDroidTargetUrl(
            targetUrl = candidateHttps,
            rawScheme = rawScheme,
            explicitName = "",
            explicitFingerprint = ""
        )
    }

    private fun parseAppLinkHttps(trimmed: String): DeepLinkAction {
        if (hasAuthorityAtSign(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (hasRawPathTraversal(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PATH_TRAVERSAL)
        }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (!parsed.host.equals(APP_LINK_HOST, ignoreCase = true) || parsed.port != 443) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }

        val segments = parsed.pathSegments.filter { it.isNotEmpty() }
        if (segments.size < 2 ||
            !segments[0].equals("apkup", ignoreCase = true) ||
            !segments[1].equals("open", ignoreCase = true)
        ) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }
        if (segments.size == 2) {
            return DeepLinkAction.OpenApp
        }

        return when (segments[2].lowercase(Locale.ROOT)) {
            "repo" -> {
                if (trimmed.length > MAX_TARGET_URL_LENGTH * 2) {
                    return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
                }
                val targetUrl = parsed.queryParameter("url")?.trim().orEmpty()
                if (targetUrl.isEmpty()) {
                    return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
                }
                val explicitName = parsed.queryParameter("name").orEmpty()
                val explicitFp = parsed.queryParameter("fingerprint")
                    ?: parsed.queryParameter("FINGERPRINT")
                    ?: ""
                parseFDroidTargetUrl(
                    targetUrl = targetUrl,
                    rawScheme = "https",
                    explicitName = explicitName,
                    explicitFingerprint = explicitFp
                )
            }
            "obtainium" -> {
                val data = queryParameterIgnoreCase(parsed, "data").orEmpty()
                parseObtainiumJsonPayload(data)
            }
            "add" -> {
                if (trimmed.length > MAX_TARGET_URL_LENGTH * 2) {
                    return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
                }
                val targetUrl = parsed.queryParameter("url")?.trim().orEmpty()
                val pkg = parsed.queryParameter("package")?.trim()?.takeIf { it.isNotEmpty() }
                val name = parsed.queryParameter("name")?.trim()?.takeIf { it.isNotEmpty() }
                parseAddRepoUrl(targetUrl, pkg, name)
            }
            else -> DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }
    }

    private fun parseObtainiumScheme(trimmed: String): DeepLinkAction {
        val rest = trimmed.substringAfter("://")
        if (rest.isBlank()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        val authorityToken = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authorityToken.contains('@') || authorityToken.contains("%40", ignoreCase = true)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }

        return when (authorityToken.lowercase(Locale.ROOT)) {
            "app", "apps" -> {
                val afterHost = rest.drop(authorityToken.length)
                val rawPayload = when {
                    afterHost.startsWith("?") || afterHost.startsWith("/?") -> {
                        val queryPart = afterHost.substringAfter("?")
                        val fake = ("https://placeholder.invalid/app?$queryPart").toHttpUrlOrNull()
                        fake?.let { queryParameterIgnoreCase(it, "data") }.orEmpty()
                    }
                    afterHost.startsWith("/") -> {
                        val pathBody = afterHost.substring(1).substringBefore('#')
                        percentDecodeUtf8Strict(pathBody)
                            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                    }
                    else -> ""
                }
                parseObtainiumJsonPayload(rawPayload)
            }
            "add" -> {
                if (trimmed.length > MAX_TARGET_URL_LENGTH * 2) {
                    return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
                }
                val afterHost = rest.drop(authorityToken.length)
                when {
                    afterHost.startsWith("?") || afterHost.startsWith("/?") -> {
                        val queryPart = afterHost.substringAfter("?")
                        val fake = ("https://placeholder.invalid/add?$queryPart").toHttpUrlOrNull()
                            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
                        val targetUrl = fake.queryParameter("url")?.trim().orEmpty()
                        val pkg = fake.queryParameter("package")?.trim()?.takeIf { it.isNotEmpty() }
                        val name = fake.queryParameter("name")?.trim()?.takeIf { it.isNotEmpty() }
                        parseAddRepoUrl(targetUrl, pkg, name)
                    }
                    afterHost.startsWith("/") -> {
                        val rawTarget = afterHost.substring(1).substringBefore('#').trim()
                        if (rawTarget.isEmpty()) {
                            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
                        }
                        val decodedTarget = if (!rawTarget.contains("://") && rawTarget.contains("%3A", ignoreCase = true)) {
                            percentDecodeUtf8Strict(rawTarget)
                                ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
                        } else {
                            rawTarget
                        }
                        parseAddRepoUrl(decodedTarget, rawPackage = null, rawName = null)
                    }
                    else -> DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
                }
            }
            else -> DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_SCHEME_OR_HOST)
        }
    }

    private fun parseFDroidTargetUrl(
        targetUrl: String,
        rawScheme: String,
        explicitName: String,
        explicitFingerprint: String
    ): DeepLinkAction {
        val trimmed = targetUrl.trim()
        if (trimmed.isEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (trimmed.length > MAX_TARGET_URL_LENGTH) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
        }
        if (hasControlChars(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.INSECURE_PROTOCOL)
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return if (trimmed.contains("://")) {
                DeepLinkAction.Invalid(DeepLinkRejectReason.INSECURE_PROTOCOL)
            } else {
                DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
            }
        }
        if (hasAuthorityAtSign(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (hasRawPathTraversal(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PATH_TRAVERSAL)
        }

        val parsed = trimmed.toHttpUrlOrNull()
            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (parsed.port != 443 || !RepoHostValidator.isAllowedRepoHost(parsed.host, allowLanHosts = false)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.DISALLOWED_HOST)
        }

        val queryFp = parsed.queryParameter("fingerprint")
            ?: parsed.queryParameter("FINGERPRINT")
        val rawFp = explicitFingerprint.ifBlank { queryFp.orEmpty() }.trim()
        if (rawFp.isNotEmpty()) {
            val normalized = FDroidRepoConfig.normalizeFingerprint(rawFp)
            if (!FDroidRepoConfig.isValidSha256Fingerprint(normalized)) {
                return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_FINGERPRINT)
            }
        }

        val safeName = sanitizeDisplayName(explicitName.ifBlank { parsed.queryParameter("name").orEmpty() })
        val config = FDroidRepoConfig.parseShareInput(
            rawUrl = trimmed,
            explicitName = safeName,
            explicitFingerprint = rawFp,
            requireFingerprint = false
        ).getOrElse {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }

        return DeepLinkAction.AddFDroidRepo(
            config = config,
            rawScheme = rawScheme
        )
    }

    private fun parseObtainiumJsonPayload(rawJson: String): DeepLinkAction {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
        }
        if (trimmed.toByteArray(Charsets.UTF_8).size > MAX_OBTAINIUM_PAYLOAD_BYTES) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
        }

        val element = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)

        return when {
            element.isJsonArray -> {
                val arr = element.asJsonArray
                if (arr.size() == 0) {
                    return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                }
                val validEntries = arr.all { item ->
                    item.isJsonObject && item.asJsonObject.let { obj ->
                        obj.has("url") || obj.has("id") || obj.has("overrideSource")
                    }
                }
                if (!validEntries) {
                    DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                } else {
                    DeepLinkAction.ImportObtainium(trimmed)
                }
            }
            element.isJsonObject -> {
                val obj = element.asJsonObject
                val isApkUpBackup = APKUP_BACKUP_MARKER_KEYS.any { obj.has(it) } && !obj.has("apps")
                if (isApkUpBackup) {
                    return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                }
                if (obj.has("apps")) {
                    val appsEl = obj.get("apps")
                    if (!appsEl.isJsonArray) {
                        return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                    }
                    val arr = appsEl.asJsonArray
                    if (arr.size() == 0) {
                        return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                    }
                    val validEntries = arr.all { item ->
                        item.isJsonObject && item.asJsonObject.let { entry ->
                            entry.has("url") || entry.has("id")
                        }
                    }
                    if (!validEntries) {
                        DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                    } else {
                        DeepLinkAction.ImportObtainium(trimmed)
                    }
                } else {
                    val looksLikeSingleObtainiumApp =
                        (obj.has("url") && obj.get("url").isJsonPrimitive && obj.get("url").asString.isNotBlank()) ||
                            (obj.has("id") && obj.has("overrideSource"))
                    if (!looksLikeSingleObtainiumApp) {
                        DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
                    } else {
                        DeepLinkAction.ImportObtainium("[$trimmed]")
                    }
                }
            }
            else -> DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_JSON)
        }
    }

    private fun parseAddRepoUrl(
        rawUrl: String,
        rawPackage: String?,
        rawName: String?
    ): DeepLinkAction {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (trimmed.length > MAX_TARGET_URL_LENGTH) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PAYLOAD_TOO_LARGE)
        }
        if (hasControlChars(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        }
        if (trimmed.startsWith("http://", ignoreCase = true)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.INSECURE_PROTOCOL)
        }
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return if (trimmed.contains("://")) {
                DeepLinkAction.Invalid(DeepLinkRejectReason.INSECURE_PROTOCOL)
            } else {
                DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
            }
        }
        if (hasAuthorityAtSign(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (hasRawPathTraversal(trimmed)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.PATH_TRAVERSAL)
        }

        val parsed = trimmed.toHttpUrlOrNull()
            ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.EMPTY_OR_MALFORMED)
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.EMBEDDED_CREDENTIALS)
        }
        if (parsed.port != 443 || !RepoHostValidator.isAllowedRepoHost(parsed.host, allowLanHosts = false)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.DISALLOWED_HOST)
        }
        if (RepoHostValidator.isNonForgeStoreDomain(parsed.host)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_REPO_URL)
        }

        val cleanedPackage = rawPackage?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedPackage != null && !ApkIntegrityVerifier.isValidPackageName(cleanedPackage)) {
            return DeepLinkAction.Invalid(DeepLinkRejectReason.INVALID_PACKAGE)
        }

        val binding = RepoMappingManager.parseRepoUrlStatic(
            input = trimmed,
            allowLanHosts = false
        ) ?: return DeepLinkAction.Invalid(DeepLinkRejectReason.UNSUPPORTED_REPO_URL)

        val safeName = sanitizeDisplayName(rawName.orEmpty()).takeIf { it.isNotEmpty() }
        return DeepLinkAction.AddAppOrRepo(
            repoBinding = binding,
            rawUrl = binding.webUrl,
            packageName = cleanedPackage,
            appName = safeName
        )
    }

    private fun hasControlChars(value: String): Boolean =
        value.any { ch -> ch.code < 0x20 || ch.code == 0x7F }

    private fun hasAuthorityAtSign(url: String): Boolean {
        val afterScheme = url.substringAfter("://", missingDelimiterValue = "")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return authority.contains('@') || authority.contains("%40", ignoreCase = true)
    }

    private fun hasRawPathTraversal(url: String): Boolean {
        val afterScheme = url.substringAfter("://", missingDelimiterValue = "")
        val pathOnly = afterScheme
            .substringBefore('?')
            .substringBefore('#')
            .substringAfter('/', missingDelimiterValue = "")
        if (pathOnly.contains('\\') || pathOnly.contains("%5c", ignoreCase = true)) {
            return true
        }
        return pathOnly.split('/').any { seg ->
            val normalized = seg.replace("%2e", ".", ignoreCase = true)
            normalized == "." || normalized == ".."
        }
    }

    private fun queryParameterIgnoreCase(url: HttpUrl, name: String): String? {
        for (i in 0 until url.querySize) {
            if (url.queryParameterName(i).equals(name, ignoreCase = true)) {
                return url.queryParameterValue(i)
            }
        }
        return null
    }

    private fun sanitizeDisplayName(raw: String): String {
        val filtered = raw.filterNot { it.code < 0x20 || it.code == 0x7F }.trim()
        return if (filtered.length > MAX_DISPLAY_NAME_LENGTH) {
            filtered.take(MAX_DISPLAY_NAME_LENGTH).trim()
        } else {
            filtered
        }
    }

    private fun percentDecodeUtf8Strict(input: String): String? {
        val out = ByteArrayOutputStream(input.length)
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '%') {
                if (i + 2 >= input.length) return null
                val hi = Character.digit(input[i + 1], 16)
                val lo = Character.digit(input[i + 2], 16)
                if (hi == -1 || lo == -1) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes)
                i++
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
