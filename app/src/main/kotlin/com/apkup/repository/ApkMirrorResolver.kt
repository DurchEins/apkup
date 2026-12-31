package com.apkup.repository

import android.os.Build
import android.util.Log
import com.apkup.data.ui.canonicalizeAbi
import com.apkup.data.ui.isSystemWebViewPackage
import com.apkup.data.ui.parseMinApiLevel
import com.apkup.data.ui.supportsArchitecture
import com.apkup.data.ui.supportsMinApi
import com.apkup.util.AppJournal
import com.apkup.util.WebKitCookieJar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

sealed interface ApkMirrorResolutionResult {
    data class Success(
        val directUrl: String,
        val isApkm: Boolean,
        val filename: String
    ) : ApkMirrorResolutionResult

    data class CloudflareBlocked(
        val fallbackUrl: String
    ) : ApkMirrorResolutionResult

    data class Failed(
        val error: Throwable,
        val fallbackUrl: String
    ) : ApkMirrorResolutionResult
}

class ApkMirrorResolver(
    private val client: OkHttpClient,
    private val minDelayMs: Long = 1500L,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val delayFn: suspend (Long) -> Unit = { delay(it) },
    private val cloudflareBypass: ApkMirrorCloudflareBypass? = null,
    private val cloudflareCooldownMs: Long = DEFAULT_CLOUDFLARE_COOLDOWN_MS,
    private val supportedAbis: List<String> = defaultSupportedAbis(),
    private val deviceArchitecture: String = resolvePrimaryArch(supportedAbis),
    private val deviceApi: Int = Build.VERSION.SDK_INT,
    private val deviceDpi: Int = defaultDeviceDpi()
) {
    companion object {
        private const val TAG = "ApkMirrorResolver"
        const val DEFAULT_CLOUDFLARE_COOLDOWN_MS = 10 * 60 * 1000L
        const val MAX_CLOUDFLARE_COOLDOWN_MS = 2 * 60 * 60 * 1000L
        const val GLOBAL_SOURCE_COOLDOWN_PACKAGE_THRESHOLD = 3
        private val COOLDOWN_BACKOFF_MULTIPLIERS = intArrayOf(1, 3, 12)
        const val BASE_URL = "https://www.apkmirror.com"
        const val MAX_HTML_BYTES = 2 * 1024 * 1024 // 2 MB cap against OOM-DoS (HIGH-08)
        private const val STEP3_ERROR_SNIPPET_BYTES = 64 * 1024
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val KNOWN_CANONICAL_ABIS = setOf(
            "universal",
            "arm64-v8a",
            "armeabi-v7a",
            "armeabi",
            "x86_64",
            "x86",
            "mips",
            "mips64",
            "riscv64"
        )

        private val STRICT_CF_TITLE_REGEX = Regex(
            """<title>\s*(?:Just a moment\.\.\.|Attention Required!\s*\|\s*Cloudflare)\s*</title>""",
            RegexOption.IGNORE_CASE
        )

        private val STRICT_CF_CONTAINER_MARKERS = listOf(
            "id=\"challenge-running\"",
            "id='challenge-running'",
            "id=\"challenge-platform\"",
            "id='challenge-platform'",
            "id=\"challenge-form\"",
            "id='challenge-form'",
            "id=\"cf-wrapper\"",
            "id='cf-wrapper'",
            "cf-browser-verification",
            "cf-please-wait",
            "/cdn-cgi/challenge-platform/"
        )

        private val VARIANT_HREF_VALUE_REGEX = Regex(
            """^(?:https?://[^/]+)?(/apk/[^"']+-(?:android-apk-download|bundle-download)/)$""",
            RegexOption.IGNORE_CASE
        )

        @Suppress("SENSELESS_COMPARISON")
        private fun defaultSupportedAbis(): List<String> =
            (Build.SUPPORTED_ABIS as Array<String>?).orEmpty().toList()

        private fun defaultDeviceDpi(): Int =
            runCatching { android.content.res.Resources.getSystem()?.displayMetrics?.densityDpi ?: 0 }
                .getOrDefault(0)

        private val MIN_API_CELL_REGEX = Regex(
            """^(?:android\s+\d|api\s*:?\s*-?\d)""",
            RegexOption.IGNORE_CASE
        )

        private val DPI_CELL_REGEX = Regex(
            """^(?:no\s*dpi|any\s*dpi|\d{2,4}(?:\s*-\s*\d{2,4})?\s*dpi)(?:\s*,\s*(?:no\s*dpi|any\s*dpi|\d{2,4}(?:\s*-\s*\d{2,4})?\s*dpi))*$""",
            RegexOption.IGNORE_CASE
        )

        private val WEAR_FORM_FACTOR_REGEX = Regex(
            """(?:^|[^a-z0-9])(?:wear[\s_-]?os|android[\s_-]wear)(?:$|[^a-z0-9])""",
            RegexOption.IGNORE_CASE
        )

        private val TV_FORM_FACTOR_REGEX = Regex(
            """(?:^|[^a-z0-9])(?:android[\s_-]tv|google[\s_-]tv)(?:$|[^a-z0-9])""",
            RegexOption.IGNORE_CASE
        )

        private val AUTOMOTIVE_FORM_FACTOR_REGEX = Regex(
            """(?:^|[^a-z0-9])android[\s_-]automotive(?:$|[^a-z0-9])""",
            RegexOption.IGNORE_CASE
        )

        private fun resolvePrimaryArch(abis: List<String>): String = when {
            abis.any { canonicalizeAbi(it) == "arm64-v8a" } -> "arm64-v8a"
            abis.any { canonicalizeAbi(it) == "armeabi-v7a" } -> "armeabi-v7a"
            abis.any { canonicalizeAbi(it) == "x86_64" } -> "x86_64"
            abis.any { canonicalizeAbi(it) == "x86" } -> "x86"
            else -> abis.firstOrNull()?.let(::canonicalizeAbi)?.takeIf { it.isNotEmpty() } ?: "arm64-v8a"
        }

        private val DOWNLOAD_BUTTON_CLASS_FIRST_REGEX = Regex(
            """<a\s+[^>]*class=["'][^"']*\bdownloadButton\b[^"']*["'][^>]*href=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE
        )
        private val DOWNLOAD_BUTTON_HREF_FIRST_REGEX = Regex(
            """<a\s+[^>]*href=["']([^"']+)["'][^>]*class=["'][^"']*\bdownloadButton\b[^"']*["']""",
            RegexOption.IGNORE_CASE
        )
        private val DOWNLOAD_PATH_FALLBACK_REGEX = Regex(
            """<a\s+[^>]*href=["'](/apk/[^"']+/download/(?:\?[^"']*)?)["']""",
            RegexOption.IGNORE_CASE
        )
        private val DOWNLOAD_QUERY_FALLBACK_REGEX = Regex(
            """href=["']([^"']*/download/\?key=[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )

        private val VARIANT_DOWNLOAD_PAGE_REGEX = Regex(
            """<a\s+[^>]*href=["'](/apk/[^"']+-(?:android-apk-download|bundle-download)/)["']""",
            RegexOption.IGNORE_CASE
        )

        private val DOWNLOAD_PHP_ANCHOR_REGEX = Regex(
            """<a\s+[^>]*href=["']([^"']*download\.php[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )
        private val DOWNLOAD_PHP_HREF_REGEX = Regex(
            """href=["']([^"']*download\.php\?[^"']*)["']""",
            RegexOption.IGNORE_CASE
        )

        private val CONTENT_DISPOSITION_FILENAME_REGEX = Regex(
            """filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?""",
            RegexOption.IGNORE_CASE
        )

        fun isTrustedApkMirrorUrl(rawUrl: String): Boolean {
            val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
            return WebKitCookieJar.isTrustedApkMirrorHttpUrl(parsed)
        }

        internal fun isDirectBinaryPayloadUrl(rawUrl: String): Boolean {
            val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
            if (!WebKitCookieJar.isTrustedApkMirrorHttpUrl(parsed)) return false
            val host = parsed.host.lowercase(Locale.ROOT)
            if (host == "download.apkmirror.com" || host == "s.apkmirror.com") {
                return true
            }
            val path = parsed.encodedPath.lowercase(Locale.ROOT)
            return path.endsWith(".apk") || path.endsWith(".apkm") || path.endsWith(".apks")
        }

        internal fun isCloudflareChallengeRedirectUrl(url: HttpUrl): Boolean {
            val host = url.host.lowercase(Locale.ROOT)
            if (host == "challenges.cloudflare.com" || host.endsWith(".challenges.cloudflare.com")) {
                return true
            }
            val path = url.encodedPath.lowercase(Locale.ROOT)
            if (path.contains("/cdn-cgi/") || path.contains("/challenge-platform")) {
                return true
            }
            return url.queryParameterNames.any { name ->
                val lower = name.lowercase(Locale.ROOT)
                lower.startsWith("__cf_chl") || lower == "cf_chl_tk" || lower == "cf_challenge"
            }
        }

        internal fun isApkMirrorWebPageRedirectUrl(url: HttpUrl): Boolean {
            val host = url.host.lowercase(Locale.ROOT)
            if (host != "www.apkmirror.com" && host != "apkmirror.com") {
                return false
            }
            val path = url.encodedPath.lowercase(Locale.ROOT)
            val isDownloadPhp = path.endsWith("/download.php") || path == "/download.php"
            val isBinaryFile = path.endsWith(".apk") || path.endsWith(".apkm") || path.endsWith(".apks")
            return !isDownloadPhp && !isBinaryFile
        }

        fun extractFilenameFromHeader(disposition: String?, url: String?): String {
            val fromHeader = disposition?.let {
                CONTENT_DISPOSITION_FILENAME_REGEX.find(it)?.groupValues?.get(1)?.trim('"', '\'')
            }
            if (!fromHeader.isNullOrBlank()) return fromHeader

            val fromUrl = url?.let {
                runCatching { URI(it).path.substringAfterLast('/') }.getOrNull()
            }
            if (!fromUrl.isNullOrBlank()) return fromUrl

            return "update.apk"
        }

        fun isApkmFile(filename: String?, url: String?): Boolean {
            val cleanFilename = filename?.substringBefore('?')?.trim().orEmpty()
            val cleanUrl = url?.substringBefore('?')?.trim().orEmpty()
            return cleanFilename.endsWith(".apkm", ignoreCase = true) ||
                cleanFilename.endsWith(".apks", ignoreCase = true) ||
                cleanUrl.endsWith(".apkm", ignoreCase = true) ||
                cleanUrl.endsWith(".apks", ignoreCase = true) ||
                cleanUrl.contains(".apkm?", ignoreCase = true)
        }

        fun extractDownloadButtonHref(html: String): String? {
            val match = DOWNLOAD_BUTTON_CLASS_FIRST_REGEX.find(html)
                ?: DOWNLOAD_BUTTON_HREF_FIRST_REGEX.find(html)
                ?: DOWNLOAD_PATH_FALLBACK_REGEX.find(html)
                ?: DOWNLOAD_QUERY_FALLBACK_REGEX.find(html)
            return match?.groupValues?.get(1)?.let { Parser.unescapeEntities(it, true) }
        }

        private data class VariantRowCandidate(
            val href: String,
            val isStandaloneApk: Boolean,
            val archText: String?,
            val minApiText: String?,
            val dpiText: String?,
            val isPlatformCompatible: Boolean,
            val index: Int
        ) {
            val hasMetadata: Boolean
                get() = archText != null || minApiText != null || dpiText != null || !isPlatformCompatible
        }

        private fun isMinApiCell(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return false
            return MIN_API_CELL_REGEX.containsMatchIn(trimmed)
        }

        private fun isDpiCell(text: String): Boolean {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return false
            return DPI_CELL_REGEX.matches(trimmed)
        }

        private fun isVariantPlatformCompatible(rowText: String, href: String): Boolean {
            if (WEAR_FORM_FACTOR_REGEX.containsMatchIn(rowText) ||
                WEAR_FORM_FACTOR_REGEX.containsMatchIn(href)
            ) {
                return false
            }
            if (TV_FORM_FACTOR_REGEX.containsMatchIn(rowText) ||
                TV_FORM_FACTOR_REGEX.containsMatchIn(href)
            ) {
                return false
            }
            if (AUTOMOTIVE_FORM_FACTOR_REGEX.containsMatchIn(rowText) ||
                AUTOMOTIVE_FORM_FACTOR_REGEX.containsMatchIn(href)
            ) {
                return false
            }
            return true
        }

        private fun isKnownAbiCell(text: String): Boolean {
            if (text.isBlank()) return false
            val tokens = text.split(',', '+', '/')
                .map(::canonicalizeAbi)
                .filter { it.isNotEmpty() }
            return tokens.isNotEmpty() && tokens.any { it in KNOWN_CANONICAL_ABIS }
        }

        private fun scoreVariantAbi(archText: String?, preferredAbi: String): Int {
            if (archText.isNullOrBlank()) return 2
            val canonical = archText.split(',', '+', '/')
                .map(::canonicalizeAbi)
                .filter { it.isNotEmpty() }
            if (canonical.isEmpty()) return 2
            if (preferredAbi in canonical) return 3
            if ("universal" in canonical) return 2
            return 1
        }

        fun extractVariantPageHref(
            html: String,
            supportedAbis: List<String> = defaultSupportedAbis(),
            deviceArchitecture: String = resolvePrimaryArch(supportedAbis),
            deviceApi: Int = Build.VERSION.SDK_INT,
            packageName: String? = null,
            deviceDpi: Int = defaultDeviceDpi()
        ): String? {
            val doc = Jsoup.parse(html)
            val rows = doc.select("div.table-row, tr")
            val candidates = mutableListOf<VariantRowCandidate>()
            for ((rowIndex, row) in rows.withIndex()) {
                val variantAnchor = row.select("a[href]").firstOrNull { anchor ->
                    val rawHref = Parser.unescapeEntities(anchor.attr("href").trim(), true)
                    VARIANT_HREF_VALUE_REGEX.matches(rawHref)
                } ?: continue

                val unescapedHref = Parser.unescapeEntities(variantAnchor.attr("href").trim(), true)
                val normalizedHref = VARIANT_HREF_VALUE_REGEX.matchEntire(unescapedHref)
                    ?.groupValues?.get(1) ?: unescapedHref
                val isStandalone = normalizedHref.contains("android-apk-download", ignoreCase = true)
                val platformCompatible = isVariantPlatformCompatible(row.text(), normalizedHref)

                val cells = row.select("div.table-cell, td")
                var archText: String? = null
                var minApiText: String? = null
                var dpiText: String? = null

                for (cell in cells) {
                    if (cell.select("a[href]").any { it === variantAnchor }) continue
                    val text = cell.text().trim()
                    if (text.isEmpty()) continue
                    when {
                        minApiText == null && isMinApiCell(text) -> minApiText = text
                        archText == null && isKnownAbiCell(text) -> archText = text
                        dpiText == null && isDpiCell(text) -> dpiText = text
                    }
                }

                candidates.add(
                    VariantRowCandidate(
                        href = normalizedHref,
                        isStandaloneApk = isStandalone,
                        archText = archText,
                        minApiText = minApiText,
                        dpiText = dpiText,
                        isPlatformCompatible = platformCompatible,
                        index = rowIndex
                    )
                )
            }

            if (candidates.any { it.hasMetadata }) {
                val requireAllBitnessForWebView = packageName?.let(::isSystemWebViewPackage) == true
                val preferredAbi = canonicalizeAbi(deviceArchitecture)
                val compatible = candidates.filter { candidate ->
                    if (!candidate.isPlatformCompatible) return@filter false
                    val archOk = candidate.archText == null || supportsArchitecture(
                        appArchitectures = listOf(candidate.archText),
                        supportedAbis = supportedAbis,
                        deviceArchitecture = deviceArchitecture,
                        requireAllBitnessForWebView = requireAllBitnessForWebView
                    )
                    val apiOk = candidate.minApiText == null ||
                        deviceApi <= 0 ||
                        supportsMinApi(candidate.minApiText, deviceApi)
                    archOk && apiOk
                }
                if (compatible.isEmpty()) return null
                return compatible.maxWithOrNull(
                    compareBy<VariantRowCandidate> { scoreVariantAbi(it.archText, preferredAbi) }
                        .thenBy { ApkMirrorRepository.scoreApkMirrorDpi(it.dpiText?.split(','), deviceDpi) }
                        .thenBy { it.isStandaloneApk }
                        .thenBy { -it.index }
                )?.href
            }

            val matches = VARIANT_DOWNLOAD_PAGE_REGEX.findAll(html)
                .map { Parser.unescapeEntities(it.groupValues[1], true) }
                .filter { isVariantPlatformCompatible("", it) }
                .toList()
            if (matches.isEmpty()) return null
            // Prefer standalone APK variant over bundle when both are offered on a release page
            return matches.firstOrNull { it.contains("android-apk-download", ignoreCase = true) }
                ?: matches.first()
        }

        fun extractDownloadPhpHref(html: String): String? {
            val match = DOWNLOAD_PHP_ANCHOR_REGEX.find(html)
                ?: DOWNLOAD_PHP_HREF_REGEX.find(html)
            return match?.groupValues?.get(1)?.let { Parser.unescapeEntities(it, true) }
        }

        fun canonicalizeUrl(href: String, baseUrl: String): String {
            val cleaned = href.trim()
            return when {
                cleaned.startsWith("https://", ignoreCase = true) -> cleaned
                cleaned.startsWith("http://", ignoreCase = true) -> {
                    "https://" + cleaned.substring("http://".length)
                }
                cleaned.startsWith("//") -> "https:$cleaned"
                cleaned.startsWith("/") -> "$BASE_URL$cleaned"
                else -> runCatching {
                    URI(baseUrl).resolve(cleaned).toString()
                }.getOrDefault("$BASE_URL/$cleaned")
            }
        }

        private fun hasApkMirrorDownloadElements(bodySnippet: String): Boolean =
            DOWNLOAD_BUTTON_CLASS_FIRST_REGEX.containsMatchIn(bodySnippet) ||
                DOWNLOAD_BUTTON_HREF_FIRST_REGEX.containsMatchIn(bodySnippet) ||
                DOWNLOAD_PATH_FALLBACK_REGEX.containsMatchIn(bodySnippet) ||
                DOWNLOAD_QUERY_FALLBACK_REGEX.containsMatchIn(bodySnippet) ||
                DOWNLOAD_PHP_ANCHOR_REGEX.containsMatchIn(bodySnippet) ||
                DOWNLOAD_PHP_HREF_REGEX.containsMatchIn(bodySnippet) ||
                VARIANT_DOWNLOAD_PAGE_REGEX.containsMatchIn(bodySnippet)

        private fun hasStrictHttp200CloudflareChallenge(bodySnippet: String): Boolean {
            if (hasApkMirrorDownloadElements(bodySnippet)) return false
            if (!STRICT_CF_TITLE_REGEX.containsMatchIn(bodySnippet)) return false
            return STRICT_CF_CONTAINER_MARKERS.any { bodySnippet.contains(it, ignoreCase = true) }
        }

        private fun isNonBinaryDownloadContentType(contentType: String): Boolean =
            contentType.startsWith("text/") ||
                contentType == "application/json" ||
                contentType.endsWith("+json") ||
                contentType == "application/xhtml+xml" ||
                contentType == "application/xml" ||
                contentType.endsWith("+xml") ||
                contentType == "application/javascript" ||
                contentType == "application/ecmascript"

        private fun hasApkContentDisposition(disposition: String?): Boolean {
            val filename = disposition?.let {
                CONTENT_DISPOSITION_FILENAME_REGEX.find(it)?.groupValues?.get(1)?.trim('"', '\'')
            }?.substringBefore('?')?.trim() ?: return false
            return filename.endsWith(".apk", ignoreCase = true) ||
                filename.endsWith(".apkm", ignoreCase = true) ||
                filename.endsWith(".apks", ignoreCase = true)
        }

        fun isCloudflareChallenge(response: Response, bodySnippet: String?): Boolean {
            val code = response.code
            val server = response.header("Server").orEmpty()
            val mitigated = response.header("cf-mitigated").orEmpty()
            val hasCfHeaders = server.contains("cloudflare", ignoreCase = true) ||
                mitigated.contains("challenge", ignoreCase = true) ||
                response.header("cf-ray") != null

            if (mitigated.contains("challenge", ignoreCase = true)) {
                return true
            }
            if (code in listOf(403, 429, 503) && hasCfHeaders) {
                return true
            }
            if (code in listOf(403, 429)) {
                return true
            }
            if (!bodySnippet.isNullOrBlank()) {
                if (code == 503) {
                    val markers = listOf(
                        "cf-browser-verification",
                        "Just a moment...",
                        "challenge-platform",
                        "turnstile",
                        "cf-please-wait",
                        "Attention Required! | Cloudflare",
                        "challenge-form"
                    )
                    if (markers.any { bodySnippet.contains(it, ignoreCase = true) }) {
                        return true
                    }
                } else if (hasStrictHttp200CloudflareChallenge(bodySnippet)) {
                    return true
                }
            }
            return false
        }

        internal fun readBoundedString(stream: InputStream, maxBytes: Int = MAX_HTML_BYTES): String {
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            val output = ByteArrayOutputStream()
            var total = 0
            stream.use { input ->
                var read = input.read(buffer)
                while (read >= 0) {
                    val toWrite = (maxBytes - total).coerceAtMost(read)
                    if (toWrite > 0) {
                        output.write(buffer, 0, toWrite)
                        total += toWrite
                    }
                    if (total >= maxBytes) break
                    read = input.read(buffer)
                }
            }
            return output.toString(Charsets.UTF_8.name())
        }
    }

    private val mutex = Mutex()
    private var lastRequestTimeMs = 0L
    @Volatile private var lastWasBlocked = false
    private val appCooldowns = ConcurrentHashMap<String, Long>()
    private val appCooldownStrikes = ConcurrentHashMap<String, Int>()
    private val activeBlockedTargets = ConcurrentHashMap<String, Long>()
    private val activeCalls = ConcurrentHashMap<String, CopyOnWriteArrayList<Call>>()

    internal val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder().followRedirects(false).build()
    }

    fun isCloudflareBlocked(): Boolean = lastWasBlocked

    fun resetBlockedStatus() {
        lastWasBlocked = false
        appCooldowns.clear()
        appCooldownStrikes.clear()
        activeBlockedTargets.clear()
    }

    fun getRemainingCooldownMs(variantUrl: String? = null, packageName: String? = null): Long {
        val now = clock()
        val keys = buildCooldownKeys(variantUrl, packageName)
        if (keys.isEmpty()) return 0L
        var maxRemaining = 0L
        for (key in keys) {
            val blockedUntil = appCooldowns[key] ?: continue
            if (now < blockedUntil) {
                val remaining = blockedUntil - now
                if (remaining > maxRemaining) maxRemaining = remaining
            } else {
                appCooldowns.remove(key, blockedUntil)
            }
        }
        return maxRemaining
    }

    fun isAppInCooldown(variantUrl: String? = null, packageName: String? = null): Boolean =
        getRemainingCooldownMs(variantUrl = variantUrl, packageName = packageName) > 0L

    private fun normalizeTargetIdentity(variantUrl: String?, packageName: String?): String =
        packageName?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { "pkg:$it" }
            ?: variantUrl?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { "url:$it" }
            ?: "unknown"

    private fun pruneExpiredCooldowns(now: Long) {
        val cooldownIt = appCooldowns.entries.iterator()
        while (cooldownIt.hasNext()) {
            val entry = cooldownIt.next()
            if (entry.value <= now) {
                cooldownIt.remove()
            }
        }
        val targetIt = activeBlockedTargets.entries.iterator()
        while (targetIt.hasNext()) {
            val entry = targetIt.next()
            if (entry.value <= now) {
                targetIt.remove()
            }
        }
    }

    fun recordCloudflareBlocked(variantUrl: String? = null, packageName: String? = null) {
        val now = clock()
        pruneExpiredCooldowns(now)
        lastWasBlocked = true
        val identity = normalizeTargetIdentity(variantUrl, packageName)
        val strike = (appCooldownStrikes[identity] ?: 0) + 1
        appCooldownStrikes[identity] = strike
        val multiplier = COOLDOWN_BACKOFF_MULTIPLIERS[(strike - 1).coerceIn(0, COOLDOWN_BACKOFF_MULTIPLIERS.lastIndex)]
        val maxCapMs = maxOf(cloudflareCooldownMs, MAX_CLOUDFLARE_COOLDOWN_MS)
        val durationMs = (cloudflareCooldownMs * multiplier).coerceAtMost(maxCapMs)
        val blockedUntil = now + durationMs
        val keys = buildCooldownKeys(variantUrl, packageName)
        for (key in keys) {
            appCooldowns[key] = blockedUntil
        }
        activeBlockedTargets[identity] = blockedUntil
        val targetLabel = packageName?.takeIf { it.isNotBlank() } ?: variantUrl?.takeIf { it.isNotBlank() } ?: "unknown"
        AppJournal.record("ApkMirror", "Cloudflare cooldown (${durationMs / 60_000L}m, strike=$strike) active for $targetLabel")
        val activeBlockedCount = activeBlockedTargets.values.count { it > now }
        if (activeBlockedCount >= GLOBAL_SOURCE_COOLDOWN_PACKAGE_THRESHOLD) {
            com.apkup.util.SourceHealthTracker.recordCooldown(
                sourceName = "APKMirror",
                cooldownUntilMillis = blockedUntil,
                reason = "Cloudflare cooldown ($activeBlockedCount apps)"
            )
        }
    }

    fun clearCooldown(variantUrl: String? = null, packageName: String? = null) {
        val now = clock()
        val keys = buildCooldownKeys(variantUrl, packageName)
        for (key in keys) {
            appCooldowns.remove(key)
            appCooldownStrikes.remove(key)
            activeBlockedTargets.remove(key)
        }
        val identity = normalizeTargetIdentity(variantUrl, packageName)
        appCooldownStrikes.remove(identity)
        activeBlockedTargets.remove(identity)
        pruneExpiredCooldowns(now)
        lastWasBlocked = activeBlockedTargets.values.any { it > now }
    }

    private fun buildCooldownKeys(variantUrl: String?, packageName: String?): List<String> = buildList {
        packageName?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { add("pkg:$it") }
        variantUrl?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { add("url:$it") }
    }

    fun cancelResolution(callTag: String) {
        val calls = activeCalls.remove(callTag) ?: return
        for (call in calls) {
            if (!call.isCanceled()) {
                runCatching { call.cancel() }
            }
        }
    }

    private fun registerCall(tag: String?, call: Call) {
        if (tag == null) return
        activeCalls.computeIfAbsent(tag) { CopyOnWriteArrayList() }.add(call)
    }

    private fun unregisterCall(tag: String?, call: Call) {
        if (tag == null) return
        activeCalls[tag]?.let { list ->
            list.remove(call)
            if (list.isEmpty()) {
                activeCalls.remove(tag, list)
            }
        }
    }

    val currentBrowserUserAgent: String
        get() = cloudflareBypass?.getUserAgent()?.takeIf { it.isNotBlank() } ?: BROWSER_USER_AGENT

    suspend fun resolveDirectDownload(
        variantUrl: String,
        callTag: String? = null,
        packageName: String? = null
    ): ApkMirrorResolutionResult {
        if (!isTrustedApkMirrorUrl(variantUrl)) {
            return ApkMirrorResolutionResult.Failed(
                SecurityException("Rejected untrusted APKMirror URL: $variantUrl"),
                variantUrl
            )
        }

        currentCoroutineContext().ensureActive()
        return mutex.withLock {
            currentCoroutineContext().ensureActive()
            enforceRateLimit()
            currentCoroutineContext().ensureActive()
            try {
                // Step 1: Request variant (or release) URL
                var step1Result = executeStep1(variantUrl, callTag, packageName = packageName)
                currentCoroutineContext().ensureActive()
                val solvedStep1Urls = mutableSetOf<String>()
                while (step1Result is Step1Result.Cloudflare && cloudflareBypass != null) {
                    val currentCf = step1Result
                    val blockedUrl = currentCf.blockedUrl
                    if (!isTrustedApkMirrorUrl(blockedUrl)) {
                        step1Result = Step1Result.Failure(SecurityException("Untrusted APKMirror URL: $blockedUrl"))
                        break
                    }
                    if (!solvedStep1Urls.add(blockedUrl) || solvedStep1Urls.size > 2) {
                        break
                    }
                    val solved = cloudflareBypass.solve(blockedUrl)
                    currentCoroutineContext().ensureActive()
                    if (!solved) {
                        break
                    }

                    var resolvedFromBypass: Step1Result? = null
                    val capturedHtml = cloudflareBypass.getResolvedHtml(blockedUrl)
                    if (!capturedHtml.isNullOrBlank()) {
                        val intermediateHref = extractDownloadButtonHref(capturedHtml)
                        if (intermediateHref != null) {
                            val intermediateUrl = canonicalizeUrl(intermediateHref, blockedUrl)
                            if (isTrustedApkMirrorUrl(intermediateUrl)) {
                                val isApkmCandidate = isApkmBundleHtml(blockedUrl, intermediateUrl, capturedHtml)
                                resolvedFromBypass = Step1Result.Success(
                                    intermediateUrl = intermediateUrl,
                                    isApkmCandidate = isApkmCandidate,
                                    resolvedVariantUrl = blockedUrl
                                )
                            }
                        } else if (currentCf.allowReleaseHop) {
                            val variantHref = extractVariantPageHref(
                                html = capturedHtml,
                                supportedAbis = supportedAbis,
                                deviceArchitecture = deviceArchitecture,
                                deviceApi = deviceApi,
                                packageName = packageName,
                                deviceDpi = deviceDpi
                            )
                            if (variantHref != null) {
                                val hopUrl = canonicalizeUrl(variantHref, blockedUrl)
                                if (isTrustedApkMirrorUrl(hopUrl)) {
                                    delayFn(minDelayMs)
                                    currentCoroutineContext().ensureActive()
                                    lastRequestTimeMs = clock()
                                    resolvedFromBypass = executeStep1(
                                        variantUrl = hopUrl,
                                        callTag = callTag,
                                        allowReleaseHop = false,
                                        packageName = packageName
                                    )
                                    currentCoroutineContext().ensureActive()
                                }
                            }
                        }
                    }

                    step1Result = resolvedFromBypass ?: executeStep1(
                        variantUrl = blockedUrl,
                        callTag = callTag,
                        allowReleaseHop = currentCf.allowReleaseHop,
                        packageName = packageName
                    )
                    currentCoroutineContext().ensureActive()
                }
                if (step1Result !is Step1Result.Success) {
                    val result = when (step1Result) {
                        is Step1Result.Cloudflare -> {
                            recordCloudflareBlocked(variantUrl, packageName)
                            ApkMirrorResolutionResult.CloudflareBlocked(variantUrl)
                        }
                        is Step1Result.Failure -> ApkMirrorResolutionResult.Failed(step1Result.error, variantUrl)
                    }
                    return@withLock result
                }

                // Polite delay between Step 1 and Step 2
                delayFn(minDelayMs)
                currentCoroutineContext().ensureActive()
                lastRequestTimeMs = clock()

                // Step 2: Request intermediate landing page
                var step2Result = executeStep2(
                    intermediateUrl = step1Result.intermediateUrl,
                    referer = step1Result.resolvedVariantUrl,
                    callTag = callTag
                )
                currentCoroutineContext().ensureActive()
                if (step2Result is Step2Result.Cloudflare && cloudflareBypass != null) {
                    val solved = cloudflareBypass.solve(step1Result.intermediateUrl)
                    currentCoroutineContext().ensureActive()
                    if (solved) {
                        val capturedHtml = cloudflareBypass.getResolvedHtml(step1Result.intermediateUrl)
                        if (!capturedHtml.isNullOrBlank()) {
                            val downloadPhpHref = extractDownloadPhpHref(capturedHtml)
                            if (downloadPhpHref != null) {
                                val downloadPhpUrl = canonicalizeUrl(downloadPhpHref, step1Result.intermediateUrl)
                                if (isTrustedApkMirrorUrl(downloadPhpUrl)) {
                                    step2Result = Step2Result.Success(downloadPhpUrl)
                                }
                            }
                        }
                        if (step2Result !is Step2Result.Success) {
                            step2Result = executeStep2(
                                intermediateUrl = step1Result.intermediateUrl,
                                referer = step1Result.resolvedVariantUrl,
                                callTag = callTag
                            )
                        }
                    }
                }
                if (step2Result !is Step2Result.Success) {
                    val result = when (step2Result) {
                        is Step2Result.Cloudflare -> {
                            recordCloudflareBlocked(variantUrl, packageName)
                            ApkMirrorResolutionResult.CloudflareBlocked(variantUrl)
                        }
                        is Step2Result.Failure -> ApkMirrorResolutionResult.Failed(step2Result.error, variantUrl)
                    }
                    return@withLock result
                }

                // Step 3: Resolve download.php direct redirect
                var step3Result = executeStep3(
                    downloadPhpUrl = step2Result.downloadPhpUrl,
                    referer = step1Result.intermediateUrl,
                    fallbackUrl = variantUrl,
                    isApkmCandidate = step1Result.isApkmCandidate,
                    callTag = callTag
                )
                currentCoroutineContext().ensureActive()
                if (step3Result is ApkMirrorResolutionResult.CloudflareBlocked && cloudflareBypass != null) {
                    val solved = cloudflareBypass.solve(step2Result.downloadPhpUrl)
                    currentCoroutineContext().ensureActive()
                    if (solved) {
                        val interceptedDirect = cloudflareBypass.getInterceptedDownloadUrl()
                        if (!interceptedDirect.isNullOrBlank() && isDirectBinaryPayloadUrl(interceptedDirect)) {
                            val filename = extractFilenameFromHeader(null, interceptedDirect)
                            val isApkm = isApkmFile(filename, interceptedDirect) || step1Result.isApkmCandidate
                            step3Result = ApkMirrorResolutionResult.Success(
                                directUrl = interceptedDirect,
                                isApkm = isApkm,
                                filename = filename
                            )
                        } else {
                            val retryPhpUrl = interceptedDirect?.takeIf {
                                isTrustedApkMirrorUrl(it) &&
                                    it.toHttpUrlOrNull()?.encodedPath?.endsWith("/download.php", ignoreCase = true) == true
                            } ?: step2Result.downloadPhpUrl
                            step3Result = executeStep3(
                                downloadPhpUrl = retryPhpUrl,
                                referer = step1Result.intermediateUrl,
                                fallbackUrl = variantUrl,
                                isApkmCandidate = step1Result.isApkmCandidate,
                                callTag = callTag
                            )
                        }
                    }
                }
                if (step3Result is ApkMirrorResolutionResult.CloudflareBlocked) {
                    recordCloudflareBlocked(variantUrl, packageName)
                } else if (step3Result is ApkMirrorResolutionResult.Success) {
                    clearCooldown(variantUrl, packageName)
                }
                step3Result
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Throwable) {
                if (error is IOException && error.message?.contains("Canceled", ignoreCase = true) == true) {
                    throw CancellationException("APKMirror resolution call canceled", error)
                }
                Log.w(TAG, "Resolution failed for $variantUrl (${error.javaClass.simpleName})")
                ApkMirrorResolutionResult.Failed(error, variantUrl)
            } finally {
                lastRequestTimeMs = clock()
            }
        }
    }

    private suspend fun enforceRateLimit() {
        val now = clock()
        val elapsed = now - lastRequestTimeMs
        if (elapsed < minDelayMs && lastRequestTimeMs > 0L) {
            val waitTime = minDelayMs - elapsed
            delayFn(waitTime)
        }
    }

    private fun isApkmBundleHtml(variantUrl: String, intermediateUrl: String, body: String): Boolean {
        return variantUrl.contains("apk-bundle", ignoreCase = true) ||
            variantUrl.contains("bundle-download", ignoreCase = true) ||
            intermediateUrl.contains("apk-bundle", ignoreCase = true) ||
            intermediateUrl.contains("bundle-download", ignoreCase = true) ||
            Regex(
                """<a\b[^>]*\bdownloadButton\b[^>]*>[\s\S]*?Download\s+APK\s+Bundle[\s\S]*?</a>""",
                RegexOption.IGNORE_CASE
            ).containsMatchIn(body)
    }

    private suspend fun executeStep1(
        variantUrl: String,
        callTag: String? = null,
        allowReleaseHop: Boolean = true,
        packageName: String? = null
    ): Step1Result {
        if (!isTrustedApkMirrorUrl(variantUrl)) {
            return Step1Result.Failure(SecurityException("Untrusted variant URL: $variantUrl"))
        }

        val request = Request.Builder()
            .url(variantUrl)
            .header("User-Agent", currentBrowserUserAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9,de;q=0.8")
            .build()

        val call = client.newCall(request)
        registerCall(callTag, call)
        val hopVariantUrl: String?
        try {
            call.execute().use { response ->
                val body = readBoundedString(response.body.byteStream())
                if (isCloudflareChallenge(response, body)) {
                    return Step1Result.Cloudflare(
                        blockedUrl = variantUrl,
                        allowReleaseHop = allowReleaseHop
                    )
                }
                if (!response.isSuccessful) {
                    return Step1Result.Failure(IOException("Variant page returned HTTP ${response.code}"))
                }

                val intermediateHref = extractDownloadButtonHref(body)
                if (intermediateHref != null) {
                    val intermediateUrl = canonicalizeUrl(intermediateHref, variantUrl)
                    if (!isTrustedApkMirrorUrl(intermediateUrl)) {
                        return Step1Result.Failure(SecurityException("Untrusted intermediate URL: $intermediateUrl"))
                    }
                    val isApkmCandidate = isApkmBundleHtml(variantUrl, intermediateUrl, body)
                    return Step1Result.Success(
                        intermediateUrl = intermediateUrl,
                        isApkmCandidate = isApkmCandidate,
                        resolvedVariantUrl = variantUrl
                    )
                }

                // Keyless fallback support: if variantUrl was a release overview page, hop once to its variant page
                val variantHref = if (allowReleaseHop) {
                    extractVariantPageHref(
                        html = body,
                        supportedAbis = supportedAbis,
                        deviceArchitecture = deviceArchitecture,
                        deviceApi = deviceApi,
                        packageName = packageName,
                        deviceDpi = deviceDpi
                    )
                } else {
                    null
                }
                hopVariantUrl = variantHref?.let { canonicalizeUrl(it, variantUrl) }
                if (hopVariantUrl == null) {
                    return Step1Result.Failure(IOException("Failed to locate download button on variant page"))
                }
            }
        } finally {
            unregisterCall(callTag, call)
        }

        delayFn(minDelayMs)
        currentCoroutineContext().ensureActive()
        val resolvedHopUrl = hopVariantUrl
            ?: return Step1Result.Failure(IOException("Failed to locate download button on variant page"))
        return executeStep1(resolvedHopUrl, callTag, allowReleaseHop = false, packageName = packageName)
    }

    private fun executeStep2(intermediateUrl: String, referer: String, callTag: String? = null): Step2Result {
        if (!isTrustedApkMirrorUrl(intermediateUrl)) {
            return Step2Result.Failure(SecurityException("Untrusted intermediate URL: $intermediateUrl"))
        }

        val request = Request.Builder()
            .url(intermediateUrl)
            .header("User-Agent", currentBrowserUserAgent)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9,de;q=0.8")
            .header("Referer", referer)
            .build()

        val call = client.newCall(request)
        registerCall(callTag, call)
        try {
            call.execute().use { response ->
                val body = readBoundedString(response.body.byteStream())
                if (isCloudflareChallenge(response, body)) {
                    return Step2Result.Cloudflare
                }
                if (!response.isSuccessful) {
                    return Step2Result.Failure(IOException("Intermediate page returned HTTP ${response.code}"))
                }

                val downloadPhpHref = extractDownloadPhpHref(body)
                    ?: return Step2Result.Failure(IOException("Failed to locate download.php link on intermediate page"))

                val downloadPhpUrl = canonicalizeUrl(downloadPhpHref, intermediateUrl)
                if (!isTrustedApkMirrorUrl(downloadPhpUrl)) {
                    return Step2Result.Failure(SecurityException("Untrusted download.php URL: $downloadPhpUrl"))
                }
                return Step2Result.Success(downloadPhpUrl)
            }
        } finally {
            unregisterCall(callTag, call)
        }
    }

    private fun executeStep3(
        downloadPhpUrl: String,
        referer: String,
        fallbackUrl: String,
        isApkmCandidate: Boolean,
        callTag: String? = null
    ): ApkMirrorResolutionResult {
        if (!isTrustedApkMirrorUrl(downloadPhpUrl)) {
            return ApkMirrorResolutionResult.Failed(
                SecurityException("Untrusted download.php URL: $downloadPhpUrl"),
                fallbackUrl
            )
        }

        val request = Request.Builder()
            .url(downloadPhpUrl)
            .header("User-Agent", currentBrowserUserAgent)
            .header("Accept", "*/*")
            .header("Referer", referer)
            .build()

        val call = noRedirectClient.newCall(request)
        registerCall(callTag, call)
        try {
            call.execute().use { response ->
                if (isCloudflareChallenge(response, null)) {
                    return ApkMirrorResolutionResult.CloudflareBlocked(fallbackUrl)
                }

                val location = response.header("Location")
                val isRedirectResponse = response.code in listOf(301, 302, 303, 307, 308) && !location.isNullOrBlank()
                val directUrl = when {
                    isRedirectResponse -> {
                        val rawLocation = location!!.trim()
                        if (rawLocation.startsWith("http://", ignoreCase = true)) {
                            return ApkMirrorResolutionResult.Failed(
                                SecurityException("Rejected insecure HTTP redirect URL: $rawLocation"),
                                fallbackUrl
                            )
                        }
                        canonicalizeUrl(rawLocation, downloadPhpUrl)
                    }
                    response.isSuccessful -> {
                        val contentType = response.header("Content-Type")
                            ?.substringBefore(';')
                            ?.trim()
                            ?.lowercase(Locale.ROOT)
                            .orEmpty()
                        val contentDisposition = response.header("Content-Disposition")
                        val rejectedReason = when {
                            contentType.isBlank() && !hasApkContentDisposition(contentDisposition) ->
                                "download.php returned HTTP ${response.code} without Content-Type or APK Content-Disposition"
                            contentType.isNotBlank() && isNonBinaryDownloadContentType(contentType) ->
                                "download.php returned non-binary Content-Type: $contentType"
                            else -> null
                        }
                        if (rejectedReason != null) {
                            val snippet = readBoundedString(response.body.byteStream(), STEP3_ERROR_SNIPPET_BYTES)
                            if (isCloudflareChallenge(response, snippet)) {
                                return ApkMirrorResolutionResult.CloudflareBlocked(fallbackUrl)
                            }
                            return ApkMirrorResolutionResult.Failed(
                                IOException(rejectedReason),
                                fallbackUrl
                            )
                        }
                        downloadPhpUrl
                    }
                    else -> {
                        return ApkMirrorResolutionResult.Failed(
                            IOException("download.php returned unexpected HTTP ${response.code}"),
                            fallbackUrl
                        )
                    }
                }

                val parsedDirect = directUrl.toHttpUrlOrNull()
                if (parsedDirect == null || !parsedDirect.isHttps) {
                    return ApkMirrorResolutionResult.Failed(
                        SecurityException("Rejected non-HTTPS CDN download URL: $directUrl"),
                        fallbackUrl
                    )
                }

                if (isRedirectResponse) {
                    if (isCloudflareChallengeRedirectUrl(parsedDirect)) {
                        return ApkMirrorResolutionResult.CloudflareBlocked(fallbackUrl)
                    }
                    if (isApkMirrorWebPageRedirectUrl(parsedDirect)) {
                        return ApkMirrorResolutionResult.Failed(
                            IOException("Rejected HTML page redirect from download.php: $directUrl"),
                            fallbackUrl
                        )
                    }
                }

                val filename = extractFilenameFromHeader(response.header("Content-Disposition"), directUrl)
                val isApkm = isApkmFile(filename, directUrl) || isApkmCandidate

                return ApkMirrorResolutionResult.Success(
                    directUrl = directUrl,
                    isApkm = isApkm,
                    filename = filename
                )
            }
        } finally {
            unregisterCall(callTag, call)
        }
    }

    private sealed interface Step1Result {
        data class Success(
            val intermediateUrl: String,
            val isApkmCandidate: Boolean,
            val resolvedVariantUrl: String
        ) : Step1Result
        data class Cloudflare(
            val blockedUrl: String,
            val allowReleaseHop: Boolean
        ) : Step1Result
        data class Failure(val error: Throwable) : Step1Result
    }

    private sealed interface Step2Result {
        data class Success(val downloadPhpUrl: String) : Step2Result
        data object Cloudflare : Step2Result
        data class Failure(val error: Throwable) : Step2Result
    }
}
