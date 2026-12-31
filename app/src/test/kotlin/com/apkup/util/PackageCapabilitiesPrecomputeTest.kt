package com.apkup.util

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.CachedAppUpdateDto
import com.apkup.data.ui.CachedUpdateSnapshot
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallOrigin
import com.apkup.data.ui.Link
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.SourceUpdateResult
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.toAppUpdate
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.ApkMirrorRepository
import com.apkup.repository.AppsRepository
import com.apkup.repository.GitHubRepository
import com.apkup.repository.GitLabRepository
import com.apkup.repository.IzzyOnDroidRepository
import com.apkup.repository.PlayRepository
import com.apkup.repository.RepoMappingManager
import com.apkup.repository.UpdatesRepository
import com.apkup.repository.resolveUpdateCanUninstall
import com.apkup.repository.resolveUpdateHasLauncherIntent
import com.apkup.service.ApkMirrorService
import com.apkup.util.play.PlayHttpClient
import com.apkup.viewmodel.UpdatesViewModel
import com.google.gson.Gson
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class PackageCapabilitiesPrecomputeTest {

	@get:Rule
	val tempFolder = TemporaryFolder()

	private val testDispatcher = UnconfinedTestDispatcher()
	private val viewModelsToClear = mutableListOf<ViewModel>()

	@Before
	fun setUp() {
		Dispatchers.setMain(testDispatcher)
	}

	@After
	fun tearDown() {
		runBlocking {
			viewModelsToClear.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
		}
		viewModelsToClear.clear()
		Dispatchers.resetMain()
	}

	private fun fakeContext(
		baseDir: File,
		selfPackageName: String = "com.apkup"
	): Context = object : ContextWrapper(null) {
		override fun getApplicationContext(): Context = this
		override fun getPackageName(): String = selfPackageName
		override fun getPackageManager(): PackageManager? = null
		override fun getFilesDir(): File = baseDir
		override fun getNoBackupFilesDir(): File = baseDir
		override fun getCacheDir(): File = baseDir
	}

	private fun makePackageInfo(
		packageName: String,
		flags: Int = 0,
		sourceDir: String = "/data/app/$packageName/base.apk",
		versionName: String = "1.0.0"
	): PackageInfo = PackageInfo().apply {
		this.packageName = packageName
		this.versionName = versionName
		this.applicationInfo = ApplicationInfo().apply {
			this.packageName = packageName
			this.flags = flags
			this.sourceDir = sourceDir
			this.enabled = true
		}
	}

	private fun createUpdatesRepository(
		context: Context,
		prefs: Prefs,
		appsRepository: AppsRepository,
		baseDir: File
	): UpdatesRepository {
		val httpClient = OkHttpClient.Builder().build()
		val gson = Gson()
		val mappingManager = RepoMappingManager(context = null, prefs = prefs, gson = gson)
		val apkMirrorService = Retrofit.Builder()
			.client(httpClient)
			.baseUrl("https://www.apkmirror.com")
			.addConverterFactory(GsonConverterFactory.create(gson))
			.build()
			.create(ApkMirrorService::class.java)
		return UpdatesRepository(
			appsRepository = appsRepository,
			apkMirrorRepository = ApkMirrorRepository(apkMirrorService, context.packageManager, httpClient),
			playRepository = PlayRepository(
				context,
				PlayHttpClient(Cache(File(baseDir, "play_cache").apply { mkdirs() }, 1024L * 1024L)),
				gson,
				prefs
			),
			izzyOnDroidRepository = IzzyOnDroidRepository(context, httpClient, gson, prefs, mappingManager),
			gitHubRepository = GitHubRepository(context, httpClient, gson, prefs, mappingManager),
			gitLabRepository = GitLabRepository(context, httpClient, gson, prefs, mappingManager),
			prefs = prefs,
			repoMappingManager = mappingManager
		)
	}

	@Test
	fun `AppsRepository getApps computes capabilities on Dispatchers IO with at most 1 batch launcher query and 0 extra getApplicationInfo IPCs`() = runBlocking {
		val baseDir = tempFolder.newFolder("apps_repo_caps")
		val context = fakeContext(baseDir, selfPackageName = "com.apkup")
		val prefs = Prefs(InMemoryPrefsBackend())

		val launcherQueryCount = AtomicInteger(0)
		val extraAppInfoQueryCount = AtomicInteger(0)
		val launcherQueryThread = AtomicReference("")

		val installedPkgs = listOf(
			makePackageInfo("org.thoughtcrime.securesms", flags = 0),
			makePackageInfo("com.example.background.service", flags = 0),
			makePackageInfo("com.android.vending", flags = ApplicationInfo.FLAG_SYSTEM, sourceDir = "/system/priv-app/Phonesky/Phonesky.apk"),
			makePackageInfo("com.vendor.oem.tool", flags = 0, sourceDir = "/product/app/OemTool/OemTool.apk"),
			makePackageInfo("com.apkup", flags = 0)
		)
		val launchableSet = setOf(
			"org.thoughtcrime.securesms",
			"com.android.vending",
			"com.apkup"
		)

		val appsRepo = AppsRepository(
			context = context,
			prefs = prefs,
			hashCacheDirectory = baseDir,
			installedPackagesProvider = { installedPkgs },
			launchablePackagesProvider = {
				launcherQueryCount.incrementAndGet()
				launcherQueryThread.set(Thread.currentThread().name)
				launchableSet
			},
			applicationInfoProvider = {
				extraAppInfoQueryCount.incrementAndGet()
				null
			}
		)

		val fakeMainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-thread") }
		val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
		try {
			val result = withContext(fakeMainDispatcher) {
				appsRepo.getApps(includeSystem = true)
			}
			assertTrue(result.isSuccess)
			val appsByPkg = result.getOrThrow().associateBy { it.packageName }

			// Batch launcher query called exactly once, on Dispatchers.IO (not fake-main-thread)
			assertEquals("Launcher batch query must run at most once per scan", 1, launcherQueryCount.get())
			assertFalse(
				"Launcher batch query must not run on caller/main thread",
				launcherQueryThread.get().startsWith("fake-main-thread")
			)
			assertEquals("getApps must not issue extra getApplicationInfo IPCs when PackageInfo.applicationInfo is present", 0, extraAppInfoQueryCount.get())

			// User app with launcher
			val signal = appsByPkg.getValue("org.thoughtcrime.securesms")
			assertTrue(signal.canUninstall)
			assertTrue(signal.hasLauncherIntent)

			// User app without launcher (e.g. background plugin)
			val bgService = appsByPkg.getValue("com.example.background.service")
			assertTrue(bgService.canUninstall)
			assertFalse(bgService.hasLauncherIntent)

			// System app (FLAG_SYSTEM)
			val playStore = appsByPkg.getValue("com.android.vending")
			assertFalse(playStore.canUninstall)
			assertTrue(playStore.hasLauncherIntent)

			// System partition app (/product/)
			val oemTool = appsByPkg.getValue("com.vendor.oem.tool")
			assertFalse(oemTool.canUninstall)
			assertFalse(oemTool.hasLauncherIntent)

			// Host app (self)
			val selfApp = appsByPkg.getValue("com.apkup")
			assertFalse(selfApp.canUninstall)
			assertTrue(selfApp.hasLauncherIntent)
		} finally {
			fakeMainDispatcher.close()
			fakeMainExecutor.shutdownNow()
		}
	}

	@Test
	fun `resolveUpdateCanUninstall and resolveUpdateHasLauncherIntent enforce parity for user, system, watched, and host apps`() {
		val userInstalled = AppInstalled(
			name = "Signal",
			packageName = "org.thoughtcrime.securesms",
			version = "1.0",
			versionCode = 10L,
			canUninstall = true,
			hasLauncherIntent = true
		)
		val systemInstalled = AppInstalled(
			name = "Play Store",
			packageName = "com.android.vending",
			version = "1.0",
			versionCode = 10L,
			isSystemApp = true,
			canUninstall = false,
			hasLauncherIntent = true
		)
		val hostInstalled = AppInstalled(
			name = "ApkUp",
			packageName = "com.apkup",
			version = "1.0",
			versionCode = 10L,
			canUninstall = false,
			hasLauncherIntent = true
		)
		val watchedInstalled = AppInstalled(
			name = "Watched",
			packageName = "com.example.watched",
			version = "",
			versionCode = -1L,
			isWatchedOnly = true,
			canUninstall = false,
			hasLauncherIntent = false
		)

		val userUpdate = AppUpdate(
			name = "Signal",
			packageName = "org.thoughtcrime.securesms",
			version = "2.0",
			oldVersion = "1.0",
			versionCode = 20L,
			oldVersionCode = 10L,
			source = GitHubSource,
			installOrigin = InstallOrigin.SIDELOAD
		)
		val systemOriginUpdate = userUpdate.copy(installOrigin = InstallOrigin.SYSTEM)
		val systemAppUpdate = userUpdate.copy(
			name = "Play Store",
			packageName = "com.android.vending",
			installOrigin = InstallOrigin.SYSTEM
		)
		val hostUpdate = userUpdate.copy(
			name = "ApkUp",
			packageName = "com.apkup",
			installOrigin = InstallOrigin.SIDELOAD
		)
		val watchedUpdate = userUpdate.copy(
			name = "Watched",
			packageName = "com.example.watched",
			oldVersion = "",
			oldVersionCode = -1L,
			installOrigin = InstallOrigin.UNKNOWN
		)

		assertTrue(resolveUpdateCanUninstall(userUpdate, userInstalled))
		assertTrue(resolveUpdateHasLauncherIntent(userUpdate, userInstalled))

		assertFalse(resolveUpdateCanUninstall(systemOriginUpdate, userInstalled))
		assertFalse(resolveUpdateCanUninstall(systemAppUpdate, systemInstalled))
		assertTrue(resolveUpdateHasLauncherIntent(systemAppUpdate, systemInstalled))

		assertFalse(resolveUpdateCanUninstall(hostUpdate, hostInstalled))
		assertTrue(resolveUpdateHasLauncherIntent(hostUpdate, hostInstalled))

		assertFalse(resolveUpdateCanUninstall(watchedUpdate, watchedInstalled))
		assertFalse(resolveUpdateHasLauncherIntent(watchedUpdate, watchedInstalled))
		assertFalse(resolveUpdateCanUninstall(watchedUpdate, userInstalled))
		assertFalse(resolveUpdateHasLauncherIntent(watchedUpdate, userInstalled))
	}

	@Test
	fun `UpdatesRepository runSourceChecks and restoreCachedResult enrich capabilities and preserve legacy snapshot compatibility`() = runBlocking {
		val baseDir = tempFolder.newFolder("updates_repo_caps")
		val context = fakeContext(baseDir, selfPackageName = "com.apkup")
		val prefs = Prefs(InMemoryPrefsBackend())
		val appsRepo = AppsRepository(context = context, prefs = prefs, hashCacheDirectory = baseDir)
		val updatesRepo = createUpdatesRepository(context, prefs, appsRepo, baseDir)

		val userApp = AppInstalled(
			name = "Signal",
			packageName = "org.thoughtcrime.securesms",
			version = "1.0",
			versionCode = 10L,
			installerPackageName = "com.android.vending",
			canUninstall = true,
			hasLauncherIntent = true
		)
		val hostApp = AppInstalled(
			name = "ApkUp",
			packageName = "com.apkup",
			version = "1.0",
			versionCode = 10L,
			installerPackageName = "com.apkup",
			canUninstall = false,
			hasLauncherIntent = true
		)

		val emissions = mutableListOf<UpdateCheckResult<AppUpdate>>()
		updatesRepo.runSourceChecks(
			appsToCheck = listOf(userApp, hostApp),
			sourceChecks = listOf(
				"GitHub" to {
					SourceUpdateResult(
						updates = listOf(
							AppUpdate(
								name = "Signal",
								packageName = "org.thoughtcrime.securesms",
								version = "2.0",
								oldVersion = "1.0",
								versionCode = 20L,
								oldVersionCode = 10L,
								source = GitHubSource,
								link = Link.Url("https://example.org/signal.apk"),
								installOrigin = InstallOrigin.PLAY_STORE
							),
							AppUpdate(
								name = "ApkUp",
								packageName = "com.apkup",
								version = "2.0",
								oldVersion = "1.0",
								versionCode = 20L,
								oldVersionCode = 10L,
								source = GitHubSource,
								link = Link.Url("https://example.org/apkup.apk"),
								installOrigin = InstallOrigin.SIDELOAD
							)
						),
						successfulRequests = 1,
						failedRequests = 0,
						sourceName = "GitHub"
					)
				}
			),
			emit = { emissions.add(it) }
		)

		val finalUpdates = emissions.last().updates.associateBy { it.packageName }
		assertTrue(finalUpdates.getValue("org.thoughtcrime.securesms").canUninstall)
		assertTrue(finalUpdates.getValue("org.thoughtcrime.securesms").hasLauncherIntent)
		assertFalse(finalUpdates.getValue("com.apkup").canUninstall)
		assertTrue(finalUpdates.getValue("com.apkup").hasLauncherIntent)

		// Legacy snapshot JSON without canUninstall/hasLauncherIntent deserializes with conservative false defaults
		val legacyJson = """
			{
			  "timestampMillis": 1700000000000,
			  "updates": [
			    {
			      "name": "Signal",
			      "packageName": "org.thoughtcrime.securesms",
			      "version": "2.0",
			      "oldVersion": "1.0",
			      "versionCode": 20,
			      "oldVersionCode": 10,
			      "sourceName": "GitHub",
			      "linkUrl": "https://example.org/signal.apk",
			      "installOriginName": "PLAY_STORE"
			    }
			  ]
			}
		""".trimIndent()
		val parsedLegacy = Gson().fromJson(legacyJson, CachedUpdateSnapshot::class.java)
		val legacyDto = parsedLegacy.updates!!.first()
		val legacyAppUpdate = legacyDto.toAppUpdate { _, _, _ -> emptyList() }
		assertFalse(legacyAppUpdate.canUninstall)
		assertFalse(legacyAppUpdate.hasLauncherIntent)

		// Restoring with installedApps enriches capabilities immediately
		prefs.writeCachedSnapshot(parsedLegacy)
		val restoredWithInstalled = updatesRepo.restoreCachedResult(listOf(userApp))
		assertNotNull(restoredWithInstalled)
		val restoredSignal = restoredWithInstalled!!.second.updates.single()
		assertTrue(restoredSignal.canUninstall)
		assertTrue(restoredSignal.hasLauncherIntent)
	}

	@Test
	fun `UpdatesViewModel loadCachedOrRefresh without installedAppsSnapshot enriches capabilities asynchronously on Dispatchers IO`() = runBlocking {
		val baseDir = tempFolder.newFolder("vm_cached_caps")
		val context = fakeContext(baseDir, selfPackageName = "com.apkup")
		val prefs = Prefs(InMemoryPrefsBackend())

		val launcherQueryCount = AtomicInteger(0)
		val launcherQueryThread = AtomicReference("")
		val appInfoByPkg = mapOf(
			"org.thoughtcrime.securesms" to makePackageInfo("org.thoughtcrime.securesms", flags = 0).applicationInfo!!,
			"com.android.vending" to makePackageInfo("com.android.vending", flags = ApplicationInfo.FLAG_SYSTEM, sourceDir = "/system/priv-app/Phonesky/Phonesky.apk").applicationInfo!!,
			"com.apkup" to makePackageInfo("com.apkup", flags = 0).applicationInfo!!
		)

		val appsRepo = AppsRepository(
			context = context,
			prefs = prefs,
			hashCacheDirectory = baseDir,
			launchablePackagesProvider = {
				launcherQueryCount.incrementAndGet()
				launcherQueryThread.set(Thread.currentThread().name)
				setOf("org.thoughtcrime.securesms", "com.android.vending", "com.apkup")
			},
			applicationInfoProvider = { pkg -> appInfoByPkg[pkg] }
		)
		val updatesRepo = createUpdatesRepository(context, prefs, appsRepo, baseDir)

		// Register the watched app in prefs so #9 restoreCachedResult retains it as an active watch entry
		prefs.addWatchedApp(
			com.apkup.data.ui.WatchedAppEntry(
				packageName = "com.example.watched",
				appName = "Watched App"
			)
		)

		// Seed a legacy cached snapshot (all capability flags initially false)
		prefs.writeCachedSnapshot(
			CachedUpdateSnapshot(
				timestampMillis = 1_700_000_000_000L,
				updates = listOf(
					CachedAppUpdateDto(
						name = "Signal",
						packageName = "org.thoughtcrime.securesms",
						version = "2.0",
						oldVersion = "1.0",
						versionCode = 20L,
						oldVersionCode = 10L,
						sourceName = GitHubSource.name,
						linkUrl = "https://example.org/signal.apk",
						installOriginName = InstallOrigin.SIDELOAD.name,
						canUninstall = false,
						hasLauncherIntent = false
					),
					CachedAppUpdateDto(
						name = "Play Store",
						packageName = "com.android.vending",
						version = "2.0",
						oldVersion = "1.0",
						versionCode = 20L,
						oldVersionCode = 10L,
						sourceName = PlaySource.name,
						isPlayLink = true,
						installOriginName = InstallOrigin.SYSTEM.name,
						canUninstall = false,
						hasLauncherIntent = false
					),
					CachedAppUpdateDto(
						name = "ApkUp",
						packageName = "com.apkup",
						version = "2.0",
						oldVersion = "1.0",
						versionCode = 20L,
						oldVersionCode = 10L,
						sourceName = GitHubSource.name,
						linkUrl = "https://example.org/apkup.apk",
						installOriginName = InstallOrigin.SIDELOAD.name,
						canUninstall = false,
						hasLauncherIntent = false
					),
					CachedAppUpdateDto(
						name = "Watched App",
						packageName = "com.example.watched",
						version = "2.0",
						oldVersion = "",
						versionCode = 20L,
						oldVersionCode = -1L,
						sourceName = GitHubSource.name,
						linkUrl = "https://example.org/watched.apk",
						installOriginName = InstallOrigin.UNKNOWN.name,
						canUninstall = false,
						hasLauncherIntent = false
					)
				),
				totalApps = 4
			)
		)

		val httpClient = OkHttpClient.Builder().build()
		val installLog = InstallLog()
		val viewModel = UpdatesViewModel(
			updatesRepository = updatesRepo,
			installer = SessionInstaller(context = null, installLog = installLog, prefs = prefs),
			prefs = prefs,
			downloader = Downloader(httpClient, httpClient),
			installLog = installLog,
			badger = Badger(),
			snackBar = SnackBar(),
			stringer = Stringer(context),
			context = context
		).also { viewModelsToClear += it }

		val fakeMainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "fake-main-thread") }
		val fakeMainDispatcher = fakeMainExecutor.asCoroutineDispatcher()
		try {
			val job = withContext(fakeMainDispatcher) {
				viewModel.loadCachedOrRefresh(installedAppsSnapshot = null)
			}
			job.join()

			assertEquals("Batch launcher query must run at most once for cached enrichment", 1, launcherQueryCount.get())
			assertFalse(
				"Cached capability enrichment must run on Dispatchers.IO, not main thread",
				launcherQueryThread.get().startsWith("fake-main-thread")
			)

			val updatesByPkg = viewModel.state().value.updates().associateBy { it.packageName }
			assertTrue(updatesByPkg.getValue("org.thoughtcrime.securesms").canUninstall)
			assertTrue(updatesByPkg.getValue("org.thoughtcrime.securesms").hasLauncherIntent)

			assertFalse(updatesByPkg.getValue("com.android.vending").canUninstall)
			assertTrue(updatesByPkg.getValue("com.android.vending").hasLauncherIntent)

			assertFalse(updatesByPkg.getValue("com.apkup").canUninstall)
			assertTrue(updatesByPkg.getValue("com.apkup").hasLauncherIntent)

			assertFalse(updatesByPkg.getValue("com.example.watched").canUninstall)
			assertFalse(updatesByPkg.getValue("com.example.watched").hasLauncherIntent)
		} finally {
			fakeMainDispatcher.close()
			fakeMainExecutor.shutdownNow()
		}
	}

	@Test
	fun `UpdatesScreen and AppsScreen contain no synchronous PackageManager capability IPCs in composition or remember blocks`() {
		val projectRoot = resolveProjectRoot()
		val updatesScreen = File(projectRoot, "app/src/main/kotlin/com/apkup/ui/screen/UpdatesScreen.kt")
		val appsScreen = File(projectRoot, "app/src/main/kotlin/com/apkup/ui/screen/AppsScreen.kt")
		assertTrue("UpdatesScreen.kt must exist", updatesScreen.isFile)
		assertTrue("AppsScreen.kt must exist", appsScreen.isFile)

		val updatesText = updatesScreen.readText(Charsets.UTF_8)
		val appsText = appsScreen.readText(Charsets.UTF_8)

		// AppsScreen must have zero canUninstallPackage references
		assertFalse(
			"AppsScreen.kt must not call canUninstallPackage during composition",
			appsText.contains("canUninstallPackage(")
		)

		// UpdatesScreen may only call canUninstallPackage inside the on-click launchNextUninstall handler
		val canUninstallMatches = Regex("""canUninstallPackage\(""").findAll(updatesText).count()
		assertEquals(
			"UpdatesScreen.kt must only call canUninstallPackage in launchNextUninstall on-click safety check",
			1,
			canUninstallMatches
		)

		// UpdatesScreen may only call getLaunchIntentForPackage inside the on-click onOpenApp handler
		val launchIntentMatches = Regex("""getLaunchIntentForPackage\(""").findAll(updatesText).count()
		assertEquals(
			"UpdatesScreen.kt must only call getLaunchIntentForPackage in onOpenApp on-click handler",
			1,
			launchIntentMatches
		)

		// No remember(...) block in UpdatesScreen or AppsScreen may invoke canUninstallPackage or getLaunchIntentForPackage
		val rememberIpcPattern = Regex("""remember\s*\([^)]*\)\s*\{[^}]*(canUninstallPackage|getLaunchIntentForPackage)""")
		assertFalse(
			"UpdatesScreen.kt must not call PackageManager capability IPCs inside remember blocks",
			rememberIpcPattern.containsMatchIn(updatesText)
		)
		assertFalse(
			"AppsScreen.kt must not call PackageManager capability IPCs inside remember blocks",
			rememberIpcPattern.containsMatchIn(appsText)
		)
	}

	private fun resolveProjectRoot(): File {
		var dir = File(System.getProperty("user.dir") ?: ".")
		repeat(4) {
			if (File(dir, "app/src/main/kotlin/com/apkup/ui/screen/UpdatesScreen.kt").isFile) {
				return dir
			}
			dir = dir.parentFile ?: return dir
		}
		return dir
	}
}
