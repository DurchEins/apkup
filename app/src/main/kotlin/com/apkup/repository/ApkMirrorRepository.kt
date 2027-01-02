package com.apkup.repository

import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.apkup.BuildConfig
import com.apkup.data.apkmirror.AppExistsRequest
import com.apkup.data.apkmirror.AppExistsResponseApk
import com.apkup.data.apkmirror.AppExistsResponseData
import com.apkup.data.apkmirror.toAppUpdate
import com.apkup.data.repomapping.ReleaseAssetFilter
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.getPackageNames
import com.apkup.data.ui.canonicalizeAbi
import com.apkup.data.ui.isCompatibleFormFactor
import com.apkup.data.ui.isMeaningfulVersionUpgrade
import com.apkup.data.ui.isSystemWebViewPackage
import com.apkup.data.ui.matchesSignature
import com.apkup.data.ui.supportsArchitecture
import com.apkup.data.ui.supportsMinApi
import com.apkup.service.ApkMirrorService
import com.apkup.util.AppJournal
import com.apkup.util.WebKitCookieJar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import retrofit2.HttpException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

internal const val APKMIRROR_REQUEST_BATCH_SIZE = 25
internal const val APKMIRROR_REQUEST_CONCURRENCY = 6
internal const val APKMIRROR_WORKER_STAGGER_MS = 30L
internal const val APKMIRROR_KEYLESS_FALLBACK_MAX_APPS = 20
internal const val APKMIRROR_KEYLESS_STAGGER_MS = 350L
private const val MAX_SEARCH_HTML_BYTES = 2 * 1024 * 1024 // 2 MB

class ApkMirrorRepository(
    private val service: ApkMirrorService,
    @Suppress("UNUSED_PARAMETER") packageManager: PackageManager? = null,
    private val fallbackHttpClient: OkHttpClient? = null,
    private val prefs: com.apkup.prefs.Prefs? = null,
    private val deviceDpi: Int = defaultDeviceDpi(),
    private val supportedAbis: List<String> = defaultSupportedAbis(),
    private val arch: String = resolvePrimaryArch(supportedAbis),
    private val api: Int = Build.VERSION.SDK_INT,
    private val userAgentProvider: () -> String = { ApkMirrorResolver.BROWSER_USER_AGENT }
) {

    private val preReleasePolicy = PreReleasePolicy(prefs)

    private data class ApkMirrorRequestBatch(
        val packageNames: List<String>,
        val exclude: List<String>
    )

    suspend fun updates(
        apps: List<AppInstalled>,
        onBatchSuccess: suspend (List<String>) -> Unit = {}
    ) = flow<SourceUpdateResult<AppUpdate>> {
        val packageNames = apps.getPackageNames()
        if (packageNames.isEmpty()) {
            emit(SourceUpdateResult(emptyList(), successfulRequests = 0, failedRequests = 0))
            return@flow
        }

        val packagesByExclude = packageNames.groupBy { pkg ->
            preReleasePolicy.apkMirrorExcludeChannels(pkg)
        }
        val requestBatches = buildList {
            packagesByExclude.forEach { (exclude, packages) ->
                packages.chunked(APKMIRROR_REQUEST_BATCH_SIZE).forEach { chunk ->
                    add(ApkMirrorRequestBatch(chunk, exclude))
                }
            }
        }

        val failureSummaries = ConcurrentLinkedQueue<String>()
        val apiBlockedOrUnauthorized = AtomicBoolean(false)
        if (BuildConfig.DEBUG) {
            val groupSummary = packagesByExclude.entries.joinToString(", ") { (exclude, packages) ->
                val label = if (exclude.isEmpty()) "none" else exclude.joinToString("+")
                "exclude[$label]=${packages.size}"
            }
            Log.d(
                "ApkMirrorRepository",
                "Checking ${packageNames.size} installed apps in ${requestBatches.size} request batches " +
                    "($groupSummary, up to $APKMIRROR_REQUEST_CONCURRENCY concurrent)"
            )
        }
        val result = requestConcurrentBatches(
            items = requestBatches,
            batchSize = 1,
            concurrency = APKMIRROR_REQUEST_CONCURRENCY,
            workerStaggerMs = APKMIRROR_WORKER_STAGGER_MS,
            request = { batchWrapper ->
                val batch = batchWrapper.single()
                val startedAt = SystemClock.elapsedRealtime()
                try {
                    @Suppress("USELESS_CAST")
                    val response = (service.appExists(AppExistsRequest(batch.packageNames, batch.exclude)).data as List<AppExistsResponseData?>?)
                        .orEmpty()
                        .filterNotNull()
                    if (BuildConfig.DEBUG) {
                        Log.d(
                            "ApkMirrorRepository",
                            "Batch with ${batch.packageNames.size} package IDs succeeded in " +
                                "${SystemClock.elapsedRealtime() - startedAt} ms; ${response.size} responses"
                        )
                    }
                    response
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (exception: Exception) {
                    if (exception is HttpException && exception.code() in listOf(401, 403, 429)) {
                        apiBlockedOrUnauthorized.set(true)
                    }
                    if (BuildConfig.DEBUG) {
                        Log.d(
                            "ApkMirrorRepository",
                            "Batch with ${batch.packageNames.size} package IDs failed in " +
                                "${SystemClock.elapsedRealtime() - startedAt} ms " +
                                "(${describeApkMirrorFailure(exception)})"
                        )
                    }
                    throw exception
                }
            },
            stopSchedulingAfterFailure = { exception ->
                exception is java.net.UnknownHostException ||
                    (exception is HttpException && exception.code() in listOf(401, 403, 429))
            },
            onFailure = { exception ->
                val failure = describeApkMirrorFailure(exception)
                failureSummaries.add(failure)
                Log.w("ApkMirrorRepository", "Update batch failed: $failure")
            },
            onBatchSuccess = { completedBatches ->
                onBatchSuccess(completedBatches.flatMap { it.packageNames })
            }
        )

        if (result.successfulRequests == 0 && apiBlockedOrUnauthorized.get() && fallbackHttpClient != null) {
            val fallbackResult = fetchKeylessWebFallback(apps, fallbackHttpClient, onBatchSuccess)
            if (fallbackResult != null) {
                emit(fallbackResult)
                return@flow
            }
        }

        val processingStartedAt = SystemClock.elapsedRealtime()
        val updates = parseUpdates(result.responses, apps)
        if (BuildConfig.DEBUG) {
            Log.d(
                "ApkMirrorRepository",
                "Processed ${result.responses.size} response(s) into ${updates.size} update(s) in " +
                    "${SystemClock.elapsedRealtime() - processingStartedAt} ms; " +
                    "${result.successfulRequests} batch(es) succeeded, ${result.failedRequests} failed"
            )
        }
        emit(
            SourceUpdateResult(
                updates,
                result.successfulRequests,
                result.failedRequests,
                failureSummaries.peek()
            )
        )
    }

    /**
     * Keyless public web search fallback (F-18b): used when the APKMirror REST endpoint returns
     * HTTP 401/403/429 (e.g. revoked community key or rate limit). Politely checks non-system
     * APKMirror/sideloaded apps via APKMirror's public search HTML.
     */
    private suspend fun fetchKeylessWebFallback(
        apps: List<AppInstalled>,
        client: OkHttpClient,
        onBatchSuccess: suspend (List<String>) -> Unit
    ): SourceUpdateResult<AppUpdate>? = withContext(Dispatchers.IO) {
        val candidates = apps
            .filter { !it.ignored && !it.isSystemApp }
            .sortedByDescending {
                when (it.installOrigin) {
                    InstallOrigin.APKMIRROR -> 2
                    InstallOrigin.SIDELOAD -> 1
                    else -> 0
                }
            }
            .take(APKMIRROR_KEYLESS_FALLBACK_MAX_APPS)

        if (candidates.isEmpty()) return@withContext null

        val foundUpdates = mutableListOf<AppUpdate>()
        var succeeded = 0
        var failed = 0
        var firstError: String? = null

        for ((index, app) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (index > 0) {
                delay(APKMIRROR_KEYLESS_STAGGER_MS)
            }
            try {
                val searchUrl = "https://www.apkmirror.com/".toHttpUrlOrNull()
                    ?.newBuilder()
                    ?.addQueryParameter("post_type", "app_release")
                    ?.addQueryParameter("searchtype", "app")
                    ?.addQueryParameter("s", app.packageName)
                    ?.build() ?: continue

                val request = Request.Builder()
                    .url(searchUrl)
                    .header(
                        "User-Agent",
                        userAgentProvider().takeIf { it.isNotBlank() } ?: ApkMirrorResolver.BROWSER_USER_AGENT
                    )
                    .header("Accept", "text/html,application/xhtml+xml")
                    .get()
                    .build()

                val parsedUpdate = client.newCall(request).execute().use { response ->
                    val html = readBoundedUtf8(response.body.byteStream(), MAX_SEARCH_HTML_BYTES)
                    if (ApkMirrorResolver.isCloudflareChallenge(response, html)) {
                        throw IOException("HTTP ${response.code} Cloudflare challenge")
                    }
                    if (!response.isSuccessful) {
                        throw IOException("HTTP ${response.code}")
                    }
                    val allowPre = preReleasePolicy.shouldAllowPreReleases(app.packageName)
                    parseKeylessSearchHtml(
                        html = html,
                        app = app,
                        allowPreReleases = allowPre,
                        preReleasePolicy = preReleasePolicy
                    )
                }
                succeeded++
                if (parsedUpdate != null && parsedUpdate.isMeaningfulVersionUpgrade()) {
                    foundUpdates.add(parsedUpdate)
                }
                onBatchSuccess(listOf(app.packageName))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (e: Exception) {
                failed++
                if (firstError == null) firstError = e.message ?: e.javaClass.simpleName
                if (e.message?.contains("403") == true ||
                    e.message?.contains("429") == true ||
                    e.message?.contains("Cloudflare", ignoreCase = true) == true
                ) {
                    break
                }
            }
        }

        if (succeeded == 0) return@withContext null
        SourceUpdateResult(
            updates = foundUpdates,
            successfulRequests = succeeded,
            failedRequests = failed,
            failureSummary = if (failed > 0) firstError else null
        )
    }

    internal fun parseUpdates(updates: List<AppExistsResponseData>, apps: List<AppInstalled>): List<AppUpdate> {
        val installedByPackage = apps.associateBy { it.packageName }
        val candidatesByPackage = LinkedHashMap<String, MutableList<Pair<AppExistsResponseApk, AppUpdate>>>()
        val packagesWithNewerCandidates = LinkedHashSet<String>()
        var droppedNotExists = 0
        var droppedVersionCode = 0
        var droppedSignature = 0
        var droppedArch = 0
        var droppedMinApi = 0
        var droppedFormFactor = 0
        var droppedMalformedLink = 0
        var droppedPreRelease = 0
        var droppedVersionUpgrade = 0

        for (rawData in updates) {
            try {
                if (rawData.exists != true) {
                    droppedNotExists++
                    continue
                }
                val pname = rawData.pname?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                val installedApp = installedByPackage[pname] ?: continue
                val apks = rawData.apks
                for (apk in apks) {
                    try {
                        val candidateVersionCode = apk.versionCode
                        if (candidateVersionCode == null || candidateVersionCode <= installedApp.versionCode) {
                            droppedVersionCode++
                            continue
                        }
                        packagesWithNewerCandidates.add(pname)
                        if (!matchesApkSignature(apk, installedApp)) {
                            droppedSignature++
                            continue
                        }
                        if (!filterArch(pname, apk)) {
                            droppedArch++
                            continue
                        }
                        if (!filterMinApi(apk)) {
                            droppedMinApi++
                            continue
                        }
                        val cleanCaps = apk.capabilities?.filterNotNull()
                        if (!isCompatibleFormFactor(cleanCaps, isAndroidTv = false)) {
                            droppedFormFactor++
                            continue
                        }
                        val update = apk.toAppUpdate(installedApp, rawData.release)
                        if (update == null) {
                            droppedMalformedLink++
                            continue
                        }
                        if (!preReleasePolicy.isCandidateAllowed(pname, update.version)) {
                            droppedPreRelease++
                            continue
                        }
                        if (!update.isMeaningfulVersionUpgrade()) {
                            droppedVersionUpgrade++
                            continue
                        }
                        candidatesByPackage.getOrPut(pname) { ArrayList() }.add(apk to update)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.w("ApkMirrorRepository", "Skipping malformed APKMirror APK entry for $pname: ${t.javaClass.simpleName}")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w("ApkMirrorRepository", "Skipping malformed APKMirror package response: ${t.javaClass.simpleName}")
            }
        }

        val preferredAbi = canonicalizeAbi(arch)
        val results = candidatesByPackage.values.mapNotNull { packageCandidates ->
            packageCandidates.maxWithOrNull(
                compareBy<Pair<AppExistsResponseApk, AppUpdate>> { (apk, _) ->
                    scoreApkMirrorAbi(apk.arches, preferredAbi)
                }.thenBy { (apk, _) ->
                    scoreApkMirrorDpi(apk.dpis, deviceDpi)
                }.thenBy { (apk, _) ->
                    apk.versionCode ?: 0L
                }
            )?.second
        }
        val droppedNewerCount = droppedSignature + droppedArch + droppedMinApi + droppedFormFactor +
            droppedMalformedLink + droppedPreRelease + droppedVersionUpgrade
        val droppedNewerPackages = packagesWithNewerCandidates
            .filter { it !in candidatesByPackage }
            .take(5)
        if (droppedNewerCount > 0 || droppedNewerPackages.isNotEmpty()) {
            val sampleSuffix = if (droppedNewerPackages.isNotEmpty()) {
                ", droppedPackages=[${droppedNewerPackages.joinToString(", ")}]"
            } else {
                ""
            }
            AppJournal.record(
                "Updates",
                "APKMirror filter summary: responses=${updates.size}, accepted=${results.size}, " +
                    "dropped(notExists=$droppedNotExists, versionCode=$droppedVersionCode, " +
                    "signature=$droppedSignature, arch=$droppedArch, minApi=$droppedMinApi, " +
                    "formFactor=$droppedFormFactor, malformedLink=$droppedMalformedLink, " +
                    "preRelease=$droppedPreRelease, versionUpgrade=$droppedVersionUpgrade)$sampleSuffix"
            )
        }
        if (BuildConfig.DEBUG) {
            Log.d(
                "ApkMirrorRepository",
                "Received ${updates.size} app responses; ${results.size} updates passed version and compatibility filters"
            )
        }
        return results
    }

    private fun matchesApkSignature(apk: AppExistsResponseApk, installed: AppInstalled?): Boolean {
        if (installed == null) return false
        if (installed.isWatchedOnly || installed.versionCode < 0L) return true
        val sha256List = apk.signaturesSha256?.filterNotNull()?.filter { it.isNotBlank() }.orEmpty()
        if (sha256List.isNotEmpty() && installed.signatureSha256.isNotBlank()) {
            return matchesSignature(sha256List, installed.signatureSha256)
        }
        val sha1List = apk.signaturesSha1?.filterNotNull()?.filter { it.isNotBlank() }.orEmpty()
        return matchesSignature(sha1List, installed.signature)
    }

    private fun filterArch(packageName: String, app: AppExistsResponseApk) =
        supportsArchitecture(
            appArchitectures = app.arches.orEmpty().filterNotNull().filter { it.isNotBlank() },
            supportedAbis = supportedAbis,
            deviceArchitecture = arch,
            requireAllBitnessForWebView = isSystemWebViewPackage(packageName)
        )

    private fun filterMinApi(apk: AppExistsResponseApk) = supportsMinApi(apk.minapi, api)

    companion object {
        private val VERSION_SUFFIX_REGEX = Regex(
            """\s[vV]?([0-9][0-9A-Za-z._+-]*(?:\s+(?:alpha|beta|rc|dev|preview|canary|nightly)(?:\s*[0-9]+)?)*)$""",
            RegexOption.IGNORE_CASE
        )

        private val PARENTHESIZED_PRE_RELEASE_REGEX = Regex(
            """^(?:alpha|beta|rc|dev|preview|canary|nightly|snapshot|pre(?:[\s._-]*release)?|experimental)(?:[\s._-]*[0-9]+)?$""",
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

        private val GENERIC_PACKAGE_SEGMENTS = setOf(
            "com", "org", "net", "io", "co", "me", "tv", "de", "uk", "eu", "ru", "jp", "cn",
            "kr", "br", "fr", "it", "es", "nl", "ch", "at", "au", "ca", "in", "gov", "edu",
            "mil", "info", "biz", "xyz", "app", "apps", "android", "mobile", "client", "prod",
            "release", "free", "pro", "lite", "beta", "alpha", "dev", "example", "main",
            "core", "common", "plus", "mini", "official", "inc", "ltd", "llc", "corp"
        )

        private val BROAD_VENDOR_PACKAGE_SEGMENTS = setOf(
            "google", "samsung", "microsoft", "xiaomi", "huawei", "amazon", "meta",
            "facebook", "adobe", "sony"
        )

        private data class StrippedTitleSuffixes(
            val baseTitle: String,
            val preReleaseMarkers: List<String>
        )

        private data class ParsedKeylessRow(
            val title: String,
            val lowerTitle: String,
            val parsedUrl: okhttp3.HttpUrl,
            val vendorSlug: String,
            val appSlug: String
        )

        internal fun stripTrailingParenthesizedSuffixes(title: String, maxGroups: Int = 6): String =
            extractTrailingParenthesizedSuffixes(title, maxGroups).baseTitle

        private fun extractTrailingParenthesizedSuffixes(
            title: String,
            maxGroups: Int = 6
        ): StrippedTitleSuffixes {
            var end = title.length
            var stripped = 0
            val reversedPreReleaseMarkers = mutableListOf<String>()
            while (stripped < maxGroups) {
                while (end > 0 && title[end - 1].isWhitespace()) {
                    end--
                }
                if (end == 0 || title[end - 1] != ')') break
                val openIdx = title.lastIndexOf('(', startIndex = end - 2)
                if (openIdx < 0) break
                val groupContent = collapseWhitespace(title.substring(openIdx + 1, end - 1))
                if (groupContent.isNotEmpty() && PARENTHESIZED_PRE_RELEASE_REGEX.matches(groupContent)) {
                    reversedPreReleaseMarkers.add(groupContent.lowercase(Locale.ROOT))
                }
                end = openIdx
                stripped++
            }
            while (end > 0 && title[end - 1].isWhitespace()) {
                end--
            }
            return StrippedTitleSuffixes(
                baseTitle = title.substring(0, end),
                preReleaseMarkers = reversedPreReleaseMarkers.asReversed()
            )
        }

        private fun collapseWhitespace(raw: String): String {
            val sb = StringBuilder(raw.length)
            var inSpace = true
            for (ch in raw) {
                if (ch.isWhitespace()) {
                    if (!inSpace) {
                        sb.append(' ')
                        inSpace = true
                    }
                } else {
                    sb.append(ch)
                    inSpace = false
                }
            }
            if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                sb.setLength(sb.length - 1)
            }
            return sb.toString()
        }

        private fun extractAlphanumericTokens(text: String): List<String> {
            val tokens = ArrayList<String>()
            var start = -1
            for (i in text.indices) {
                val ch = text[i]
                if (ch.isLetterOrDigit()) {
                    if (start < 0) start = i
                } else if (start >= 0) {
                    tokens.add(text.substring(start, i))
                    start = -1
                }
            }
            if (start >= 0) {
                tokens.add(text.substring(start))
            }
            return tokens
        }

        private fun compactAlphanumeric(text: String): String {
            val sb = StringBuilder(text.length)
            for (ch in text) {
                if (ch.isLetterOrDigit()) sb.append(ch)
            }
            return sb.toString()
        }

        private fun commonPrefixLength(a: String, b: String): Int {
            val limit = minOf(a.length, b.length)
            var i = 0
            while (i < limit && a[i] == b[i]) {
                i++
            }
            return i
        }

        private fun packageSegmentMatchesToken(segment: String, token: String): Boolean {
            if (segment == token) return true
            if (segment.length >= 4 && token.contains(segment)) return true
            if (token.length >= 4 && segment.contains(token)) return true
            return segment.length >= 5 && token.length >= 5 && commonPrefixLength(segment, token) >= 5
        }

        private fun isKeylessFormFactorCompatible(rawTitle: String, encodedPath: String): Boolean {
            val inferredCapabilities = mutableListOf<String>()
            if (WEAR_FORM_FACTOR_REGEX.containsMatchIn(rawTitle) ||
                WEAR_FORM_FACTOR_REGEX.containsMatchIn(encodedPath)
            ) {
                inferredCapabilities.add("wear_standalone")
            }
            if (TV_FORM_FACTOR_REGEX.containsMatchIn(rawTitle) ||
                TV_FORM_FACTOR_REGEX.containsMatchIn(encodedPath)
            ) {
                inferredCapabilities.add("leanback_standalone")
            }
            if (AUTOMOTIVE_FORM_FACTOR_REGEX.containsMatchIn(rawTitle) ||
                AUTOMOTIVE_FORM_FACTOR_REGEX.containsMatchIn(encodedPath)
            ) {
                inferredCapabilities.add("automotive_standalone")
            }
            return isCompatibleFormFactor(inferredCapabilities, isAndroidTv = false)
        }

        private fun matchesKeylessAppRow(
            row: ParsedKeylessRow,
            appNamePrefix: String,
            appNameCompact: String,
            meaningfulPackageSegments: List<String>,
            appSpecificPackageSegments: List<String>,
            isSingleAppFamily: Boolean
        ): Boolean {
            val appSlugSpaced = row.appSlug.replace('-', ' ')
            if (appNamePrefix.length >= 3) {
                if (row.lowerTitle.contains(appNamePrefix) || appSlugSpaced.contains(appNamePrefix)) {
                    return true
                }
                if (appNameCompact.length >= 3 && row.appSlug.isNotEmpty() &&
                    compactAlphanumeric(row.appSlug).contains(appNameCompact)
                ) {
                    return true
                }
            }

            if (meaningfulPackageSegments.isEmpty()) return false

            val titleTokens = extractAlphanumericTokens(row.lowerTitle)
            val appSlugTokens = if (row.appSlug.isNotEmpty()) extractAlphanumericTokens(row.appSlug) else emptyList()
            val primarySegments = appSpecificPackageSegments.ifEmpty { meaningfulPackageSegments }

            if (primarySegments.any { seg ->
                    appSlugTokens.any { packageSegmentMatchesToken(seg, it) } ||
                        titleTokens.any { packageSegmentMatchesToken(seg, it) }
                }
            ) {
                return true
            }

            if (isSingleAppFamily && row.vendorSlug.isNotEmpty() && row.appSlug.isNotEmpty()) {
                val vendorTokens = extractAlphanumericTokens(row.vendorSlug)
                if (meaningfulPackageSegments.any { seg ->
                        vendorTokens.any { packageSegmentMatchesToken(seg, it) }
                    }
                ) {
                    return true
                }
            }

            return false
        }

        @Suppress("SENSELESS_COMPARISON")
        private fun defaultSupportedAbis(): List<String> =
            (Build.SUPPORTED_ABIS as Array<String>?).orEmpty().toList()

        private fun defaultDeviceDpi(): Int =
            runCatching { android.content.res.Resources.getSystem()?.displayMetrics?.densityDpi ?: 0 }
                .getOrDefault(0)

        private fun resolvePrimaryArch(abis: List<String>): String = when {
            abis.any { canonicalizeAbi(it) == "arm64-v8a" } -> "arm64-v8a"
            abis.any { canonicalizeAbi(it) == "armeabi-v7a" } -> "armeabi-v7a"
            abis.any { canonicalizeAbi(it) == "x86_64" } -> "x86_64"
            abis.any { canonicalizeAbi(it) == "x86" } -> "x86"
            else -> abis.firstOrNull()?.let(::canonicalizeAbi)?.takeIf { it.isNotEmpty() } ?: "arm64-v8a"
        }

        internal fun scoreApkMirrorAbi(arches: List<String?>?, preferredAbi: String): Int {
            val canonical = arches.orEmpty()
                .filterNotNull()
                .flatMap { it.split(',', '+', '/') }
                .map(::canonicalizeAbi)
                .filter { it.isNotEmpty() }
            if (canonical.isEmpty()) return 2
            if (preferredAbi in canonical) return 3
            if ("universal" in canonical) return 2
            return 1
        }

        internal fun scoreApkMirrorDpi(dpis: List<String?>?, deviceDpi: Int): Int {
            val cleaned = dpis.orEmpty()
                .filterNotNull()
                .flatMap { it.split(',') }
                .map { it.trim().lowercase(Locale.ROOT) }
                .filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return 1000
            var best = 0
            for (token in cleaned) {
                val compact = token.filterNot(Char::isWhitespace)
                val score = when {
                    compact == "nodpi" || compact == "anydpi" -> 2000
                    deviceDpi <= 0 -> 1500
                    else -> {
                        val numeric = token.removeSuffix("dpi").trim()
                        val dashIndex = numeric.indexOf('-')
                        if (dashIndex > 0) {
                            val low = numeric.substring(0, dashIndex).trim().toIntOrNull()
                            val high = numeric.substring(dashIndex + 1).trim().toIntOrNull()
                            if (low != null && high != null && low <= high && deviceDpi in low..high) {
                                if (low == deviceDpi && high == deviceDpi) 4000 else 3000 - (high - low).coerceIn(0, 999)
                            } else {
                                0
                            }
                        } else {
                            val exact = numeric.toIntOrNull()
                            if (exact != null && exact == deviceDpi) 4000 else 0
                        }
                    }
                }
                if (score > best) best = score
            }
            return best
        }

        internal fun parseKeylessSearchHtml(
            html: String,
            app: AppInstalled,
            allowPreReleases: Boolean = false,
            preReleasePolicy: PreReleasePolicy? = null
        ): AppUpdate? {
            if (html.isBlank()) return null
            val doc = Jsoup.parse(html, "https://www.apkmirror.com")
            val rows = doc.select("div.appRow")
            val parsedRows = ArrayList<ParsedKeylessRow>(rows.size)
            for (row in rows) {
                val anchor = row.selectFirst("h5.appRowTitle a[href]") ?: continue
                val title = anchor.attr("title").ifBlank { anchor.text() }.trim()
                if (title.isEmpty()) continue

                val href = anchor.absUrl("href").ifBlank {
                    val rel = anchor.attr("href").trim()
                    if (rel.startsWith("/")) "https://www.apkmirror.com$rel" else ""
                }
                val parsedUrl = href.toHttpUrlOrNull() ?: continue
                if (!WebKitCookieJar.isTrustedApkMirrorHttpUrl(parsedUrl)) continue

                // Reject incompatible smartwatch / TV variants before stripping parenthesized suffixes
                if (!isKeylessFormFactorCompatible(title, parsedUrl.encodedPath)) continue

                val pathSegments = parsedUrl.pathSegments
                    .map { it.trim().lowercase(Locale.ROOT) }
                    .filter { it.isNotEmpty() }
                val vendorSlug = if (pathSegments.size >= 3 && pathSegments[0] == "apk") pathSegments[1] else ""
                val appSlug = if (pathSegments.size >= 3 && pathSegments[0] == "apk") pathSegments[2] else ""

                parsedRows.add(
                    ParsedKeylessRow(
                        title = title,
                        lowerTitle = title.lowercase(Locale.ROOT),
                        parsedUrl = parsedUrl,
                        vendorSlug = vendorSlug,
                        appSlug = appSlug
                    )
                )
            }
            if (parsedRows.isEmpty()) return null

            val appNamePrefix = app.name.trim().lowercase(Locale.ROOT)
            val appNameCompact = compactAlphanumeric(appNamePrefix)
            val meaningfulPackageSegments = extractAlphanumericTokens(app.packageName.lowercase(Locale.ROOT))
                .filter { it.length >= 3 && it !in GENERIC_PACKAGE_SEGMENTS }
            val appSpecificPackageSegments = meaningfulPackageSegments
                .filter { it !in BROAD_VENDOR_PACKAGE_SEGMENTS }

            val distinctAppFamilies = parsedRows.mapNotNull {
                if (it.vendorSlug.isNotEmpty() && it.appSlug.isNotEmpty()) "${it.vendorSlug}/${it.appSlug}" else null
            }.toSet()
            val isSingleAppFamily = distinctAppFamilies.size == 1 &&
                parsedRows.all { it.vendorSlug.isNotEmpty() && it.appSlug.isNotEmpty() }

            var bestCandidate: AppUpdate? = null
            for (row in parsedRows) {
                if (!matchesKeylessAppRow(
                        row = row,
                        appNamePrefix = appNamePrefix,
                        appNameCompact = appNameCompact,
                        meaningfulPackageSegments = meaningfulPackageSegments,
                        appSpecificPackageSegments = appSpecificPackageSegments,
                        isSingleAppFamily = isSingleAppFamily
                    )
                ) {
                    continue
                }

                val stripped = extractTrailingParenthesizedSuffixes(row.title)
                val baseVersion = VERSION_SUFFIX_REGEX.find(stripped.baseTitle)
                    ?.groupValues?.getOrNull(1)?.trim() ?: continue
                val candidateVersion = if (stripped.preReleaseMarkers.isNotEmpty() &&
                    !ReleaseAssetFilter.isPreReleaseVersion(baseVersion)
                ) {
                    "$baseVersion ${stripped.preReleaseMarkers.joinToString(" ")}"
                } else {
                    baseVersion
                }

                val preReleaseAllowed = if (preReleasePolicy != null) {
                    preReleasePolicy.isCandidateAllowed(app.packageName, candidateVersion) &&
                        (!ReleaseAssetFilter.isPreReleaseVersion(row.title) ||
                            preReleasePolicy.isCandidateAllowed(app.packageName, row.title))
                } else {
                    allowPreReleases || (
                        !ReleaseAssetFilter.isPreReleaseVersion(candidateVersion) &&
                            !ReleaseAssetFilter.isPreReleaseVersion(row.title)
                        )
                }
                if (!preReleaseAllowed) continue
                if (!ReleaseAssetFilter.isNewer(app.version, candidateVersion)) continue

                val candidate = AppUpdate(
                    name = app.name,
                    packageName = app.packageName,
                    version = candidateVersion,
                    oldVersion = app.version,
                    versionCode = maxOf(1L, app.versionCode + 1L),
                    oldVersionCode = app.versionCode,
                    source = ApkMirrorSource,
                    link = Link.Url(row.parsedUrl.toString()),
                    installOrigin = app.installOrigin,
                    installerPackageName = app.installerPackageName
                )
                if (bestCandidate == null || ReleaseAssetFilter.isNewer(bestCandidate.version, candidate.version)) {
                    bestCandidate = candidate
                }
            }
            return bestCandidate
        }

        private fun readBoundedUtf8(input: InputStream, maxBytes: Int): String {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            input.use { stream ->
                var read = stream.read(buffer)
                while (read >= 0) {
                    val allowed = (maxBytes - total).coerceAtMost(read)
                    if (allowed > 0) {
                        out.write(buffer, 0, allowed)
                        total += allowed
                    }
                    if (total >= maxBytes) break
                    read = stream.read(buffer)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }
}

internal fun describeApkMirrorFailure(exception: Throwable): String = when {
    exception is java.net.SocketTimeoutException -> {
        val message = generateSequence(exception as Throwable?) { it.cause }
            .mapNotNull { it.message }
            .joinToString(" ")
        when {
            message.contains("connect", ignoreCase = true) -> "connect timeout"
            message.contains("read", ignoreCase = true) -> "read timeout"
            message.contains("write", ignoreCase = true) -> "write timeout"
            else -> "socket timeout (phase not reported by HTTP client)"
        }
    }
    exception is java.net.UnknownHostException -> "DNS lookup failed"
    exception is HttpException -> "HTTP ${exception.code()}"
    exception is IOException -> "network error (${exception.javaClass.simpleName})"
    else -> "response processing error (${exception.javaClass.simpleName})"
}
