package com.apkup.di

import androidx.work.WorkManager
import com.apkup.BuildConfig
import com.apkup.appfunctions.AgentAutomationPolicy
import com.apkup.appfunctions.ApkUpAppFunctionExecutor
import com.apkup.automation.AutomationInstallPreflight
import com.apkup.data.starred.SourceAutoDiscoveryManager
import com.apkup.prefs.Prefs
import com.apkup.prefs.PrefsBackend
import com.apkup.prefs.TinkSecurePrefsBackend
import com.apkup.repository.AndroidApkMirrorCloudflareBypass
import com.apkup.repository.ApkMirrorCloudflareBypass
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.ApkMirrorResolver
import com.apkup.repository.AppsRepository
import com.apkup.repository.CodebergRepository
import com.apkup.repository.CustomFDroidReposRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.RepoHostValidator
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.SelfUpdateRepository
import com.apkup.repository.UpdatesRepository
import com.apkup.service.ApkMirrorAuthInterceptor
import com.apkup.service.ApkMirrorService
import com.apkup.util.AppJournal
import com.apkup.util.Badger
import com.apkup.util.DownloadNotificationManager
import com.apkup.util.Downloader
import com.apkup.util.InstallLog
import com.apkup.util.SessionInstaller
import com.apkup.util.SnackBar
import com.apkup.util.Stringer
import com.apkup.util.Themer
import com.apkup.util.UpdatesNotification
import com.apkup.util.WebKitCookieJar
import com.apkup.util.addUserAgentInterceptor
import com.apkup.util.removeUserAgentInterceptor
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.AppsViewModel
import com.apkup.viewmodel.MainViewModel
import com.apkup.viewmodel.SettingsViewModel
import com.apkup.viewmodel.UpdatesViewModel
import com.apkup.worker.DownloadCoordinator
import com.apkup.worker.UpdateFailureStore
import com.google.gson.GsonBuilder
import okhttp3.Cache
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * DNS filter blocking SSRF resolutions to loopback, link-local, cloud metadata, and disallowed private targets.
 */
internal class SsrfSafeDns(
	private val delegate: Dns = Dns.SYSTEM,
	private val isAllowedLanHost: (String) -> Boolean = { false }
) : Dns {
	override fun lookup(hostname: String): List<InetAddress> {
		val normalized = RepoHostValidator.normalizeHost(hostname)
		if (normalized.isEmpty() || RepoHostValidator.isAlwaysBlockedHostname(normalized)) {
			throw UnknownHostException("Blocked SSRF host resolution for $hostname")
		}
		val resolved = delegate.lookup(hostname)
		return validateResolvedAddresses(hostname, resolved)
	}

	internal fun validateResolvedAddresses(hostname: String, addresses: List<InetAddress>): List<InetAddress> {
		val normalized = RepoHostValidator.normalizeHost(hostname)
		if (normalized.isEmpty() || RepoHostValidator.isAlwaysBlockedHostname(normalized)) {
			throw UnknownHostException("Blocked SSRF host resolution for $hostname")
		}
		val allowLan = isAllowedLanHost(normalized)
		for (address in addresses) {
			if (!RepoHostValidator.isAllowedResolvedAddress(address, allowLanHosts = allowLan)) {
				throw UnknownHostException("Blocked SSRF DNS resolution for $hostname -> ${address.hostAddress}")
			}
		}
		return addresses
	}
}

/**
 * OkHttp interceptor rejecting redirects (`Location`) to loopback, link-local, cloud metadata, or private targets
 * when the initial request targeted a public/non-LAN host, while allowing explicit user-configured LAN hosts.
 */
internal class SsrfRedirectGuardInterceptor(
	private val isAllowedLanHost: (String) -> Boolean = { false },
	private val allowInitialDirectLanHosts: Boolean = false
) : Interceptor {

	override fun intercept(chain: Interceptor.Chain): Response {
		val request = chain.request()
		val requestUrl = request.url
		val initialHost = RepoHostValidator.normalizeHost(requestUrl.host)
		val configuredLan = isAllowedLanHost(initialHost)
		val allowLanForInitial = configuredLan || allowInitialDirectLanHosts

		if (!RepoHostValidator.isAllowedRepoHost(initialHost, allowLanHosts = allowLanForInitial)) {
			throw IOException("Blocked SSRF request to disallowed host: $initialHost")
		}

		val initialWasPublic = RepoHostValidator.isAllowedRepoHost(initialHost, allowLanHosts = false) && !configuredLan
		val response = chain.proceed(request)

		if (response.isRedirect) {
			val location = response.header("Location")
			if (!location.isNullOrBlank()) {
				try {
					validateRedirectTarget(
						initialUrl = requestUrl,
						location = location,
						initialWasPublic = initialWasPublic,
						initialHost = initialHost
					)
				} catch (e: IOException) {
					response.close()
					throw e
				}
			}
		}
		return response
	}

	internal fun validateRedirectTarget(
		initialUrl: HttpUrl,
		location: String,
		initialWasPublic: Boolean = RepoHostValidator.isAllowedRepoHost(
			RepoHostValidator.normalizeHost(initialUrl.host),
			allowLanHosts = false
		) && !isAllowedLanHost(RepoHostValidator.normalizeHost(initialUrl.host)),
		initialHost: String = RepoHostValidator.normalizeHost(initialUrl.host)
	): HttpUrl {
		val targetUrl = initialUrl.resolve(location)
			?: throw IOException("Blocked SSRF redirect to invalid location")
		if (targetUrl.username.isNotEmpty() || targetUrl.password.isNotEmpty()) {
			throw IOException("Blocked SSRF redirect containing embedded credentials")
		}
		val targetHost = RepoHostValidator.normalizeHost(targetUrl.host)
		val allowLanForTarget = if (initialWasPublic) {
			false
		} else {
			isAllowedLanHost(targetHost) || (allowInitialDirectLanHosts && targetHost == initialHost)
		}
		if (!RepoHostValidator.isAllowedRepoHost(targetHost, allowLanHosts = allowLanForTarget)) {
			throw IOException("Blocked SSRF redirect to disallowed host: $targetHost")
		}
		return targetUrl
	}
}

internal fun isUserConfiguredLanRepoHost(prefs: Prefs, rawHost: String?): Boolean {
	val normalized = RepoHostValidator.normalizeHost(rawHost)
	if (normalized.isEmpty()) return false
	if (RepoHostValidator.isAllowedRepoHost(normalized, allowLanHosts = false)) return false
	if (!RepoHostValidator.isAllowedRepoHost(normalized, allowLanHosts = true)) return false

	val customBindingHosts = prefs.readCustomRepoBindingsSafe().values.map {
		RepoHostValidator.normalizeHost(it.resolvedHost)
	}
	if (normalized in customBindingHosts) return true

	val fdroidHosts = (prefs.readFDroidReposSafe().map { it.url } +
		prefs.readCustomFDroidReposSafe().map { it.baseUrl })
		.mapNotNull { url -> url.toHttpUrlOrNull()?.host?.let(RepoHostValidator::normalizeHost) }
	return normalized in fdroidHosts
}

internal fun createProductionSsrfSafeDns(
	prefs: Prefs,
	delegate: Dns = Dns.SYSTEM
): SsrfSafeDns = SsrfSafeDns(
	delegate = delegate,
	isAllowedLanHost = { host -> isUserConfiguredLanRepoHost(prefs, host) }
)

internal fun createProductionSsrfRedirectGuardInterceptor(
	prefs: Prefs
): SsrfRedirectGuardInterceptor = SsrfRedirectGuardInterceptor(
	isAllowedLanHost = { host -> isUserConfiguredLanRepoHost(prefs, host) },
	allowInitialDirectLanHosts = false
)

internal fun createScopedLanTestClient(
	baseClient: OkHttpClient,
	targetHost: String,
	delegateDns: Dns = Dns.SYSTEM
): OkHttpClient {
	val normalizedTargetHost = RepoHostValidator.normalizeHost(targetHost)
	if (!RepoHostValidator.isLanHostOrLocalDomain(normalizedTargetHost)) {
		return baseClient
	}
	val allowOnlyTargetHost: (String) -> Boolean = { host ->
		RepoHostValidator.normalizeHost(host) == normalizedTargetHost
	}
	val scopedDns = SsrfSafeDns(
		delegate = delegateDns,
		isAllowedLanHost = allowOnlyTargetHost
	)
	val scopedRedirectGuard = SsrfRedirectGuardInterceptor(
		isAllowedLanHost = allowOnlyTargetHost,
		allowInitialDirectLanHosts = false
	)
	return baseClient.newBuilder().apply {
		interceptors().removeAll { it is SsrfRedirectGuardInterceptor }
		networkInterceptors().removeAll { it is SsrfRedirectGuardInterceptor }
		dns(scopedDns)
		addNetworkInterceptor(scopedRedirectGuard)
	}.build()
}

private fun OkHttpClient.Builder.withSsrfProtection(
	dnsGuard: SsrfSafeDns,
	redirectGuard: SsrfRedirectGuardInterceptor
): OkHttpClient.Builder = dns(dnsGuard).addNetworkInterceptor(redirectGuard)

internal const val AURORA_CHROME_USER_AGENT =
	"Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

internal fun createCentralOkHttpClient(
	cache: Cache,
	dnsGuard: SsrfSafeDns,
	redirectGuard: SsrfRedirectGuardInterceptor
): OkHttpClient {
	val dispatcher = Dispatcher().apply {
		maxRequests = 64
		maxRequestsPerHost = 16
	}
	return OkHttpClient.Builder()
		.dispatcher(dispatcher)
		.connectTimeout(20, TimeUnit.SECONDS)
		.readTimeout(30, TimeUnit.SECONDS)
		.writeTimeout(20, TimeUnit.SECONDS)
		.cache(cache)
		.withSsrfProtection(dnsGuard, redirectGuard)
		.addUserAgentInterceptor("ApkUp/${BuildConfig.VERSION_NAME}")
		.build()
}

internal fun createDownloaderClient(
	baseClient: OkHttpClient
): OkHttpClient = baseClient.newBuilder()
	.followRedirects(true)
	.connectTimeout(20, TimeUnit.SECONDS)
	.readTimeout(45, TimeUnit.SECONDS)
	.writeTimeout(20, TimeUnit.SECONDS)
	.cache(null)
	.build()

internal fun createAuroraDownloaderClient(
	baseClient: OkHttpClient
): OkHttpClient = baseClient.newBuilder()
	.followRedirects(true)
	.connectTimeout(20, TimeUnit.SECONDS)
	.readTimeout(45, TimeUnit.SECONDS)
	.writeTimeout(20, TimeUnit.SECONDS)
	.cache(null)
	.addUserAgentInterceptor(AURORA_CHROME_USER_AGENT)
	.build()

internal fun createApkMirrorDownloadClient(
	baseClient: OkHttpClient,
	cookieJar: CookieJar
): OkHttpClient = baseClient.newBuilder()
	.followRedirects(true)
	.cookieJar(cookieJar)
	.connectTimeout(20, TimeUnit.SECONDS)
	.readTimeout(45, TimeUnit.SECONDS)
	.writeTimeout(20, TimeUnit.SECONDS)
	.cache(null)
	.removeUserAgentInterceptor()
	.build()

internal fun createApkMirrorResolverClient(
	baseClient: OkHttpClient,
	cookieJar: CookieJar
): OkHttpClient = baseClient.newBuilder()
	.followRedirects(true)
	.cookieJar(cookieJar)
	.connectTimeout(20, TimeUnit.SECONDS)
	.readTimeout(30, TimeUnit.SECONDS)
	.writeTimeout(20, TimeUnit.SECONDS)
	.cache(null)
	.removeUserAgentInterceptor()
	.build()

val mainModule = module {

	single { GsonBuilder().create() }

	single { Cache(File(androidContext().cacheDir, "http_cache"), 25L * 1024L * 1024L) }

	single<PrefsBackend> { TinkSecurePrefsBackend.create(androidContext()) }

	single { Prefs(get()) }

	single { createProductionSsrfSafeDns(get()) }

	single { createProductionSsrfRedirectGuardInterceptor(get()) }

	single { createCentralOkHttpClient(get(), get(), get()) }

	single {
		val apkMirrorApiClient = get<OkHttpClient>().newBuilder()
			.addInterceptor(ApkMirrorAuthInterceptor(get()))
			.build()
		Retrofit.Builder()
			.client(apkMirrorApiClient)
			.baseUrl("https://www.apkmirror.com")
			.addConverterFactory(GsonConverterFactory.create(get()))
			.build()
			.create(ApkMirrorService::class.java)
	}

	single { WebKitCookieJar() }

	single {
		val baseClient = get<OkHttpClient>()
		Downloader(
			client = createDownloaderClient(baseClient),
			auroraClient = createAuroraDownloaderClient(baseClient),
			apkMirrorClient = createApkMirrorDownloadClient(baseClient, get<WebKitCookieJar>()),
			apkMirrorUserAgentProvider = { get<ApkMirrorCloudflareBypass>().getUserAgent() }
		)
	}

	single {
		val keylessFallbackClient = get<OkHttpClient>().newBuilder()
			.cookieJar(get<WebKitCookieJar>())
			.build()
		ApkMirrorRepository(
			service = get(),
			packageManager = androidContext().packageManager,
			fallbackHttpClient = keylessFallbackClient,
			prefs = get(),
			userAgentProvider = { get<ApkMirrorCloudflareBypass>().getUserAgent() }
		)
	}

	single<ApkMirrorCloudflareBypass> { AndroidApkMirrorCloudflareBypass(androidContext()) }

	single {
		val apkMirrorOkHttpClient = createApkMirrorResolverClient(
			baseClient = get(),
			cookieJar = get<WebKitCookieJar>()
		)
		ApkMirrorResolver(
			client = apkMirrorOkHttpClient,
			minDelayMs = 1500L,
			cloudflareBypass = get()
		)
	}

	single { AppsRepository(androidContext(), get()) }

	single { PlayRepository(androidContext(), get(), get(), get()) }

	single { RepoMappingManager(androidContext(), get(), get()) }

	single { IzzyOnDroidRepository(androidContext(), get(), get(), get(), get()) }

	single { GitHubRepository(androidContext(), get(), get(), get(), get()) }

	single { GitLabRepository(androidContext(), get(), get(), get(), get()) }

	single { CodebergRepository(androidContext(), get(), get(), get(), get()) }

	single {
		SourceAutoDiscoveryManager(
			context = androidContext(),
			okHttpClient = get(),
			prefs = get(),
			gitHubRepository = get(),
			gitLabRepository = get(),
			codebergRepository = get()
		)
	}

	single { CustomFDroidReposRepository(androidContext(), get(), get(), get(), get()) }

	single { SelfUpdateRepository(get(), get(), prefs = get(), cacheDirectory = androidContext().cacheDir) }

	single {
		UpdatesRepository(
			appsRepository = get(),
			apkMirrorRepository = get(),
			playRepository = get(),
			izzyOnDroidRepository = get(),
			gitHubRepository = get(),
			gitLabRepository = get(),
			prefs = get(),
			repoMappingManager = get(),
			codebergRepository = get(),
			customFDroidReposRepository = get()
		)
	}

	single { UpdatesNotification(androidContext()) }

	single { DownloadNotificationManager(androidContext()) }

	single { SessionInstaller(androidContext(), get(), get(), get(), get()) }

	single { com.apkup.util.RollbackBackupManager(androidContext()) }

	single { SnackBar() }

	single(createdAtStart = true) { AppJournal.registerShared(AppJournal(androidContext().filesDir)) }

	single { Badger() }

	single { Themer(get()) }

	single { Stringer(androidContext()) }

	single { InstallLog() }

	single { PlayHttpClient(cache = get(), baseOkHttpClient = get()) }

	single { UpdateFailureStore(prefs = get(), stringer = get()) }

	single {
		DownloadCoordinator(
			context = androidContext(),
			downloader = get(),
			installer = get(),
			installLog = get(),
			snackBar = get(),
			stringer = get(),
			prefs = get(),
			apkMirrorResolver = get(),
			repoMappingManager = get(),
			notificationManager = get(),
			rollbackBackupManager = get(),
			failureStore = get()
		)
	}

	single { AgentAutomationPolicy(prefs = get()) }

	single {
		AutomationInstallPreflight(
			sessionInstaller = get(),
			prefs = get()
		)
	}

	single {
		ApkUpAppFunctionExecutor(
			prefs = get(),
			policy = get(),
			updatesRepository = get(),
			appsRepository = get(),
			downloadCoordinator = get(),
			installPreflight = get(),
			appJournal = getOrNull(),
			pendingIntentFactory = { destination, packageName ->
				ApkUpAppFunctionExecutor.buildDefaultPendingIntent(
					context = androidContext(),
					destination = destination,
					packageName = packageName
				)
			},
			pairipProtectedChecker = { pkg ->
				com.apkup.util.PlayIntegrityProtectionDetector.isInstalledAppPairipProtected(
					androidContext(),
					pkg
				)
			},
			playStoreOriginChecker = { pkg ->
				com.apkup.util.PlayIntegrityProtectionDetector.isPlayStoreOriginApp(
					androidContext(),
					get(),
					pkg
				)
			}
		)
	}

	viewModel {
		MainViewModel(
			prefs = get(),
			workManager = WorkManager.getInstance(androidContext()),
			selfUpdateRepository = get(),
			downloader = get(),
			sessionInstaller = get(),
			snackBar = get(),
			stringer = get(),
			installLog = get(),
			agentAutomationPolicy = get()
		)
	}

	viewModel { AppsViewModel(get(), get(), get(), get()) }

	viewModel {
		UpdatesViewModel(
			updatesRepository = get(),
			installer = get(),
			prefs = get(),
			badger = get(),
			downloader = get(),
			snackBar = get(),
			stringer = get(),
			installLog = get(),
			context = androidContext(),
			apkMirrorResolver = get(),
			updatesNotification = get(),
			downloadCoordinator = get()
		)
	}

	viewModel {
		SettingsViewModel(
			prefs = get(),
			notification = get(),
			workManager = WorkManager.getInstance(androidContext()),
			themer = get(),
			sessionInstaller = get(),
			snackBar = get(),
			stringer = get(),
			gson = get(),
			okHttpClient = get(),
			repoMappingManager = get(),
			appJournal = getOrNull(),
			rollbackBackupManager = getOrNull()
		)
	}

}
