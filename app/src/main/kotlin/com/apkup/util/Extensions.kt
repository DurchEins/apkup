package com.apkup.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.util.Log
import androidx.compose.ui.platform.UriHandler
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.apkup.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

// Launches a coroutine and executes it inside the mutex
fun CoroutineScope.launchWithMutex(
    mutex: Mutex,
    context: CoroutineContext = EmptyCoroutineContext,
    block: suspend CoroutineScope.() -> Unit
) = launch(context) {
    mutex.withLock {
        block()
    }
}

fun PackageInfo.name(context: Context): String =
    applicationInfo?.loadLabel(context.packageManager)?.toString()
        ?.lineSequence()
        ?.firstOrNull { it.isNotBlank() }
        ?.trim()
        .orEmpty()

fun Context.getAppIcon(packageName: String) = runCatching {
    packageManager.getApplicationIcon(packageName)
}.getOrElse {
    ContextCompat.getDrawable(this, R.drawable.ic_shizuku)
}

fun Context.getAppName(packageName: String): String = runCatching {
    packageManager.getPackageInfo(packageName, 0).name(this)
}.getOrDefault("")
    .lineSequence()
    .firstOrNull { it.isNotBlank() }
    ?.trim()
    .orEmpty()

fun ByteArray.toSha1(): String = MessageDigest
    .getInstance("SHA-1")
    .digest(this)
    .joinToString(separator = "", transform = { "%02x".format(it) })

fun ByteArray.toSha256(): String = MessageDigest
    .getInstance("SHA-256")
    .digest(this)
    .joinToString(separator = "", transform = { "%02x".format(it) })

internal fun selectActiveCertificateBytes(
    hasSigningInfo: Boolean,
    hasMultipleSigners: Boolean = false,
    apkContentsSigners: List<ByteArray>? = null,
    signingCertificateHistory: List<ByteArray>? = null,
    legacySignatures: List<ByteArray>? = null
): ByteArray {
    if (hasSigningInfo) {
        if (hasMultipleSigners) {
            val sorted = apkContentsSigners
                ?.sortedBy { it.toSha256() }
                .orEmpty()
            return when {
                sorted.isEmpty() -> ByteArray(0)
                sorted.size == 1 -> sorted.first()
                else -> {
                    val out = ByteArrayOutputStream()
                    sorted.forEach { out.write(it) }
                    out.toByteArray()
                }
            }
        }
        return apkContentsSigners?.firstOrNull()
            ?: signingCertificateHistory?.lastOrNull()
            ?: ByteArray(0)
    }
    return legacySignatures?.firstOrNull() ?: ByteArray(0)
}

fun PackageInfo.getSignature(): ByteArray = runCatching {
    val info = signingInfo
    if (info != null) {
        val multi = info.hasMultipleSigners()
        selectActiveCertificateBytes(
            hasSigningInfo = true,
            hasMultipleSigners = multi,
            apkContentsSigners = info.apkContentsSigners?.map { it.toByteArray() },
            signingCertificateHistory = if (multi) null else info.signingCertificateHistory?.map { it.toByteArray() }
        )
    } else {
        @Suppress("DEPRECATION")
        selectActiveCertificateBytes(
            hasSigningInfo = false,
            legacySignatures = signatures?.map { it.toByteArray() }
        )
    }
}.getOrDefault(ByteArray(0))

fun PackageInfo.getSignatureSha1(): String =
    getSignature().takeIf { it.isNotEmpty() }?.toSha1().orEmpty()

fun PackageInfo.getSignatureSha256(): String =
    getSignature().takeIf { it.isNotEmpty() }?.toSha256().orEmpty()

fun Intent.getIntentExtra(): Intent? = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
    else -> @Suppress("DEPRECATION") getParcelableExtra(Intent.EXTRA_INTENT)
}

fun isDark() = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

class UserAgentInterceptor(val userAgent: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val updated = if (req.header("User-Agent") == null) {
            req.newBuilder().header("User-Agent", userAgent).build()
        } else {
            req
        }
        return chain.proceed(updated)
    }
}

fun OkHttpClient.Builder.removeUserAgentInterceptor(): OkHttpClient.Builder = apply {
    interceptors().removeAll { it is UserAgentInterceptor }
    networkInterceptors().removeAll { it is UserAgentInterceptor }
}

fun OkHttpClient.Builder.addUserAgentInterceptor(agent: String): OkHttpClient.Builder =
    removeUserAgentInterceptor().addInterceptor(UserAgentInterceptor(agent))

fun Context.openAppInPlayStore(packageName: String) {
    if (!ApkIntegrityVerifier.isValidPackageName(packageName)) return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, "market://details?id=$packageName".toUri()).apply {
            setPackage("com.android.vending")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }.onFailure {
        openUrl("https://play.google.com/store/apps/details?id=$packageName")
    }
}

fun Context.openAppOrPlayStore(packageName: String) {
    if (!ApkIntegrityVerifier.isValidPackageName(packageName)) return
    val launchIntent = runCatching {
        packageManager.getLaunchIntentForPackage(packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }.getOrNull()
    if (launchIntent != null) {
        runCatching { startActivity(launchIntent) }
            .onFailure { openAppInPlayStore(packageName) }
    } else {
        openAppInPlayStore(packageName)
    }
}

fun Context.openAppSystemSettings(packageName: String) {
    if (!ApkIntegrityVerifier.isValidPackageName(packageName)) return
    runCatching {
        val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = android.net.Uri.fromParts("package", packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
    }
}

internal fun isUninstallableAppFlags(
    packageName: String,
    selfPackageName: String,
    applicationFlags: Int
): Boolean {
    if (!ApkIntegrityVerifier.isValidPackageName(packageName)) return false
    if (packageName == selfPackageName) return false
    val isSystem = (applicationFlags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
    return !isSystem
}

/**
 * Returns true if [packageName] is currently installed as a removable non-system app
 * and is not the host ApkUp application itself.
 */
fun Context.canUninstallPackage(packageName: String): Boolean {
    if (!ApkIntegrityVerifier.isValidPackageName(packageName)) return false
    if (packageName == this.packageName) return false
    return runCatching {
        val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getApplicationInfo(
                packageName,
                android.content.pm.PackageManager.ApplicationInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getApplicationInfo(packageName, 0)
        }
        isUninstallableAppFlags(
            packageName = packageName,
            selfPackageName = this.packageName,
            applicationFlags = appInfo.flags
        )
    }.getOrDefault(false)
}

/**
 * Builds an [Intent.ACTION_DELETE] intent for the native Android uninstall confirmation dialog.
 */
fun buildUninstallIntent(packageName: String, newTask: Boolean = true): Intent? {
    if (!ApkIntegrityVerifier.isValidPackageName(packageName)) return null
    return Intent(Intent.ACTION_DELETE).apply {
        data = android.net.Uri.fromParts("package", packageName, null)
        if (newTask) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

/**
 * Launches the native Android uninstall confirmation dialog for [packageName].
 */
fun Context.requestAppUninstall(packageName: String): Boolean {
    if (!canUninstallPackage(packageName)) return false
    val intent = buildUninstallIntent(
        packageName = packageName,
        newTask = this !is android.app.Activity
    ) ?: return false
    return runCatching {
        startActivity(intent)
        true
    }.getOrDefault(false)
}

/**
 * Reads UTF-8 text from [input] up to [maxBytes] in a loop, avoiding single-`read()` short-read
 * truncation on chunked streams and unbounded OOM on oversized responses.
 */
fun readUtf8Bounded(input: InputStream, maxBytes: Int): String {
    require(maxBytes >= 0) { "maxBytes must be non-negative" }
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(minOf(8192, maxOf(256, maxBytes)))
    var total = 0
    while (true) {
        val remaining = maxBytes - total
        if (remaining <= 0) {
            if (input.read() != -1) {
                throw IOException("Stream exceeded maximum allowed size of $maxBytes bytes")
            }
            break
        }
        val toRead = minOf(buffer.size, remaining)
        val n = input.read(buffer, 0, toRead)
        if (n == -1) break
        out.write(buffer, 0, n)
        total += n
    }
    return out.toString(Charsets.UTF_8.name())
}

/**
 * Returns true if [url] is a non-blank HTTPS URI with a valid host.
 */
fun isSafeHttpsUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    return runCatching {
        val uri = java.net.URI(trimmed)
        uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }.getOrDefault(false)
}

/**
 * Safely opens an external HTTPS URI via Compose [UriHandler], rejecting non-HTTPS schemes.
 */
fun UriHandler.openSafeHttpsUri(url: String): Boolean {
    val trimmed = url.trim()
    if (!isSafeHttpsUrl(trimmed)) {
        runCatching { Log.w("Extensions", "Blocked non-HTTPS external URI launch attempt") }
        return false
    }
    return runCatching {
        openUri(trimmed)
        true
    }.getOrDefault(false)
}

/**
 * Opens an external HTTPS [url] in a Chrome Custom Tab (with optional [toolbarColorArgb]),
 * falling back to a standard `ACTION_VIEW` browser intent if no Custom Tabs provider is available.
 * Strictly rejects non-HTTPS schemes (`intent://`, `javascript:`, `file://`, `content://`, `http://`).
 */
fun openInCustomTab(
    context: Context,
    url: String,
    toolbarColorArgb: Int? = null
) {
    val trimmed = url.trim()
    if (!isSafeHttpsUrl(trimmed)) {
        if (trimmed.isNotEmpty()) {
            runCatching { Log.w("Extensions", "Blocked non-HTTPS external URI launch attempt") }
        }
        return
    }
    val uri = runCatching { trimmed.toUri() }.getOrNull() ?: return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val nativeIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val openedNative = runCatching {
            context.startActivity(nativeIntent)
            true
        }.getOrDefault(false)
        if (openedNative) return
    }
    val launchedCustomTab = runCatching {
        val builder = androidx.browser.customtabs.CustomTabsIntent.Builder()
            .setShowTitle(true)
            .setUrlBarHidingEnabled(true)
        if (toolbarColorArgb != null) {
            val colorParams = androidx.browser.customtabs.CustomTabColorSchemeParams.Builder()
                .setToolbarColor(toolbarColorArgb)
                .build()
            builder.setDefaultColorSchemeParams(colorParams)
        }
        val customTabsIntent = builder.build()
        if (context !is android.app.Activity) {
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        customTabsIntent.launchUrl(context, uri)
    }.isSuccess
    if (!launchedCustomTab) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}

/**
 * Safely opens an external HTTPS URL in a Chrome Custom Tab (falling back to a browser `ACTION_VIEW`
 * intent), strictly rejecting `intent://`, `javascript:`, `file://`, `content://`, or `http://`.
 */
fun Context.openUrl(url: String) = openInCustomTab(this, url)
