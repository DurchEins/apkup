package com.apkup

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.network.NetworkFetcher
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import coil3.size.Size
import coil3.size.SizeResolver
import com.apkup.application.App
import com.apkup.application.App.Companion.registerImageLoaderComponents
import com.apkup.ui.component.APP_ICON_REQUEST_SIZE
import com.apkup.ui.component.buildAppIconImageRequest
import com.apkup.ui.screen.handlePackageChangeAction
import com.apkup.util.APP_ICON_CACHE_KEY_PREFIX
import com.apkup.util.AppIconFetcher
import com.apkup.util.AppIconKeyer
import com.apkup.util.AppIconModel
import com.apkup.util.appIconCacheKey
import com.apkup.util.getAppIcon
import com.apkup.util.invalidateAppIconCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class AppIconCoilTest {

    private class FakeDrawable(
        val tag: String,
        private val widthPx: Int = 192,
        private val heightPx: Int = 192
    ) : Drawable() {
        override fun draw(canvas: Canvas) = Unit
        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(colorFilter: ColorFilter?) = Unit

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth(): Int = widthPx
        override fun getIntrinsicHeight(): Int = heightPx
    }

    private class CountingPackageManagerContext(
        private val simulatedLatencyMs: Long = 0L,
        private val failingPackages: Set<String> = emptySet(),
        private val virtualClock: com.apkup.testutil.ManualClock? = null
    ) : ContextWrapper(null) {
        val totalIconCalls = AtomicInteger(0)
        val perPackageCalls = ConcurrentHashMap<String, AtomicInteger>()
        val callerThreadNames = ConcurrentHashMap.newKeySet<String>()

        private val proxyPm: PackageManager = FakePackageManager(
            onGetApplicationIcon = { pkg ->
                totalIconCalls.incrementAndGet()
                perPackageCalls.computeIfAbsent(pkg) { AtomicInteger(0) }.incrementAndGet()
                callerThreadNames.add(Thread.currentThread().name)
                if (simulatedLatencyMs > 0L) {
                    virtualClock?.advanceBy(simulatedLatencyMs)
                }
                if (pkg in failingPackages) {
                    throw PackageManager.NameNotFoundException(pkg)
                }
                FakeDrawable("icon:$pkg")
            }
        )

        override fun getApplicationContext(): Context = this

        override fun getPackageManager(): PackageManager = proxyPm

        fun callsFor(packageName: String): Int = perPackageCalls[packageName]?.get() ?: 0

        fun resetCounts() {
            totalIconCalls.set(0)
            perPackageCalls.clear()
            callerThreadNames.clear()
        }
    }

    @Suppress("DEPRECATION")
    private class FakePackageManager(
        private val onGetApplicationIcon: (String) -> Drawable
    ) : PackageManager() {
        override fun getApplicationIcon(packageName: String): Drawable =
            onGetApplicationIcon(packageName)

        // Minimal stubs for abstract methods on PackageManager
        override fun getPackageInfo(packageName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getPackageInfo(versionedPackage: android.content.pm.VersionedPackage, flags: Int) = throw UnsupportedOperationException()
        override fun currentToCanonicalPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun canonicalToCurrentPackageNames(packageNames: Array<out String>) = emptyArray<String>()
        override fun getLaunchIntentForPackage(packageName: String) = null
        override fun getLeanbackLaunchIntentForPackage(packageName: String) = null
        override fun getPackageGids(packageName: String) = IntArray(0)
        override fun getPackageGids(packageName: String, flags: Int) = IntArray(0)
        override fun getPackageUid(packageName: String, flags: Int) = 0
        override fun getPermissionInfo(permName: String, flags: Int) = throw UnsupportedOperationException()
        override fun queryPermissionsByGroup(permissionGroup: String?, flags: Int) = emptyList<android.content.pm.PermissionInfo>()
        override fun getPermissionGroupInfo(groupName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getAllPermissionGroups(flags: Int) = emptyList<android.content.pm.PermissionGroupInfo>()
        override fun getApplicationInfo(packageName: String, flags: Int) = throw UnsupportedOperationException()
        override fun getActivityInfo(component: android.content.ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getReceiverInfo(component: android.content.ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getServiceInfo(component: android.content.ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getProviderInfo(component: android.content.ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun getInstalledPackages(flags: Int) = emptyList<android.content.pm.PackageInfo>()
        override fun getPackagesHoldingPermissions(permissions: Array<out String>, flags: Int) = emptyList<android.content.pm.PackageInfo>()
        override fun checkPermission(permName: String, packageName: String) = PERMISSION_DENIED
        override fun isPermissionRevokedByPolicy(permName: String, packageName: String) = false
        override fun addPermission(info: android.content.pm.PermissionInfo) = false
        override fun addPermissionAsync(info: android.content.pm.PermissionInfo) = false
        override fun removePermission(permName: String) = Unit
        override fun checkSignatures(packageName1: String, packageName2: String) = SIGNATURE_NO_MATCH
        override fun checkSignatures(uid1: Int, uid2: Int) = SIGNATURE_NO_MATCH
        override fun getPackagesForUid(uid: Int) = null
        override fun getNameForUid(uid: Int) = null
        override fun getInstalledApplications(flags: Int) = emptyList<android.content.pm.ApplicationInfo>()
        override fun isInstantApp() = false
        override fun isInstantApp(packageName: String) = false
        override fun getInstantAppCookieMaxBytes() = 0
        override fun getInstantAppCookie() = ByteArray(0)
        override fun clearInstantAppCookie() = Unit
        override fun updateInstantAppCookie(cookie: ByteArray?) = Unit
        override fun getSystemSharedLibraryNames() = null
        override fun getSharedLibraries(flags: Int) = emptyList<android.content.pm.SharedLibraryInfo>()
        override fun getChangedPackages(sequenceNumber: Int) = null
        override fun getSystemAvailableFeatures() = emptyArray<android.content.pm.FeatureInfo>()
        override fun hasSystemFeature(featureName: String) = false
        override fun hasSystemFeature(featureName: String, version: Int) = false
        override fun resolveActivity(intent: Intent, flags: Int) = null
        override fun queryIntentActivities(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun queryIntentActivityOptions(caller: android.content.ComponentName?, specifics: Array<out Intent>?, intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun queryBroadcastReceivers(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun resolveService(intent: Intent, flags: Int) = null
        override fun queryIntentServices(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun queryIntentContentProviders(intent: Intent, flags: Int) = emptyList<android.content.pm.ResolveInfo>()
        override fun resolveContentProvider(authority: String, flags: Int) = null
        override fun queryContentProviders(processName: String?, uid: Int, flags: Int) = emptyList<android.content.pm.ProviderInfo>()
        override fun getInstrumentationInfo(className: android.content.ComponentName, flags: Int) = throw UnsupportedOperationException()
        override fun queryInstrumentation(targetPackage: String, flags: Int) = emptyList<android.content.pm.InstrumentationInfo>()
        override fun getDrawable(packageName: String, resid: Int, appInfo: android.content.pm.ApplicationInfo?) = null
        override fun getActivityIcon(activityName: android.content.ComponentName) = throw UnsupportedOperationException()
        override fun getActivityIcon(intent: Intent) = throw UnsupportedOperationException()
        override fun getActivityBanner(activityName: android.content.ComponentName) = null
        override fun getActivityBanner(intent: Intent) = null
        override fun getDefaultActivityIcon() = FakeDrawable("default")
        override fun getApplicationIcon(info: android.content.pm.ApplicationInfo) = throw UnsupportedOperationException()
        override fun getApplicationBanner(info: android.content.pm.ApplicationInfo) = null
        override fun getApplicationBanner(packageName: String) = null
        override fun getActivityLogo(activityName: android.content.ComponentName) = null
        override fun getActivityLogo(intent: Intent) = null
        override fun getApplicationLogo(info: android.content.pm.ApplicationInfo) = null
        override fun getApplicationLogo(packageName: String) = null
        override fun getUserBadgedIcon(drawable: Drawable, user: android.os.UserHandle) = drawable
        override fun getUserBadgedDrawableForDensity(drawable: Drawable, user: android.os.UserHandle, badgeLocation: android.graphics.Rect?, badgeDensity: Int) = drawable
        override fun getUserBadgedLabel(label: CharSequence, user: android.os.UserHandle) = label
        override fun getText(packageName: String, resid: Int, appInfo: android.content.pm.ApplicationInfo?) = null
        override fun getXml(packageName: String, resid: Int, appInfo: android.content.pm.ApplicationInfo?) = null
        override fun getApplicationLabel(info: android.content.pm.ApplicationInfo) = ""
        override fun getResourcesForActivity(activityName: android.content.ComponentName) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(app: android.content.pm.ApplicationInfo) = throw UnsupportedOperationException()
        override fun getResourcesForApplication(packageName: String) = throw UnsupportedOperationException()
        override fun verifyPendingInstall(id: Int, verificationCode: Int) = Unit
        override fun extendVerificationTimeout(id: Int, verificationCodeAtTimeout: Int, millisecondsToDelay: Long) = Unit
        override fun setInstallerPackageName(targetPackage: String, installerPackageName: String?) = Unit
        @Deprecated("Deprecated in Java")
        override fun getInstallerPackageName(packageName: String) = null
        @Deprecated("Deprecated in Java")
        override fun addPackageToPreferred(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun removePackageFromPreferred(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredPackages(flags: Int) = emptyList<android.content.pm.PackageInfo>()
        @Deprecated("Deprecated in Java")
        override fun addPreferredActivity(filter: android.content.IntentFilter, match: Int, set: Array<out android.content.ComponentName>?, activity: android.content.ComponentName) = Unit
        @Deprecated("Deprecated in Java")
        override fun clearPackagePreferredActivities(packageName: String) = Unit
        @Deprecated("Deprecated in Java")
        override fun getPreferredActivities(outFilters: MutableList<android.content.IntentFilter>, outActivities: MutableList<android.content.ComponentName>, packageName: String?) = 0
        override fun setComponentEnabledSetting(componentName: android.content.ComponentName, newState: Int, flags: Int) = Unit
        override fun getComponentEnabledSetting(componentName: android.content.ComponentName) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun setApplicationEnabledSetting(packageName: String, newState: Int, flags: Int) = Unit
        override fun getApplicationEnabledSetting(packageName: String) = COMPONENT_ENABLED_STATE_DEFAULT
        override fun isSafeMode() = false
        override fun setApplicationCategoryHint(packageName: String, categoryHint: Int) = Unit
        override fun getPackageInstaller() = throw UnsupportedOperationException()
        override fun canRequestPackageInstalls() = false
    }

    private fun buildTestImageLoader(
        context: Context,
        includeKeyer: Boolean = true,
        fetcherFactory: AppIconFetcher.Factory = AppIconFetcher.Factory(),
        memoryCacheMaxBytes: Long = 64L * 1024L * 1024L
    ): ImageLoader = ImageLoader.Builder(context)
        .memoryCache {
            MemoryCache.Builder()
                .maxSizeBytes(memoryCacheMaxBytes)
                .build()
        }
        .diskCache(null)
        .coroutineContext(Dispatchers.Default)
        .components {
            if (includeKeyer) {
                registerImageLoaderComponents(
                    callFactory = { OkHttpClient() },
                    appIconKeyer = AppIconKeyer(),
                    appIconFetcherFactory = fetcherFactory
                )
            } else {
                add(OkHttpNetworkFetcherFactory(callFactory = { OkHttpClient() }))
                add(fetcherFactory)
            }
        }
        .build()

    @Test
    fun appIconKeyerProducesStableDistinctKeys() {
        val context = CountingPackageManagerContext()
        val keyer = AppIconKeyer()
        val options = Options(context = context, size = APP_ICON_REQUEST_SIZE)

        val keyA1 = keyer.key(AppIconModel("com.example.alpha"), options)
        val keyA2 = keyer.key(AppIconModel("com.example.alpha"), options)
        val keyB = keyer.key(AppIconModel("com.example.beta"), options)

        assertEquals("${APP_ICON_CACHE_KEY_PREFIX}com.example.alpha", keyA1)
        assertEquals(keyA1, keyA2)
        assertEquals(appIconCacheKey("com.example.alpha"), keyA1)
        assertNotEquals(keyA1, keyB)
    }

    @Test
    fun appRegistersOkHttpKeyerAndAppIconFetcherComponents() {
        val registry = ComponentRegistry.Builder()
            .apply {
                registerImageLoaderComponents(callFactory = { OkHttpClient() })
            }
            .build()

        val hasKeyer = registry.keyers.any { (keyer, type) ->
            keyer is AppIconKeyer && type == AppIconModel::class
        }
        val hasAppIconFetcher = registry.fetcherFactories.any { (factory, type) ->
            factory is AppIconFetcher.Factory && type == AppIconModel::class
        }
        val hasOkHttpFetcher = registry.fetcherFactories.any { (factory, _) ->
            factory is NetworkFetcher.Factory
        }

        assertTrue("Expected AppIconKeyer registered for AppIconModel", hasKeyer)
        assertTrue("Expected AppIconFetcher.Factory registered for AppIconModel", hasAppIconFetcher)
        assertTrue("Expected OkHttp NetworkFetcher.Factory to remain registered", hasOkHttpFetcher)
    }

    @Test
    fun fetcherLoadsOffMainThreadAndProducesShareableImage() = runBlocking {
        val context = CountingPackageManagerContext()
        val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "test-app-icon-io-thread")
        }
        try {
            val ioDispatcher = ioExecutor.asCoroutineDispatcher()
            val observedThread = AtomicReference<String>()
            val fetcher = AppIconFetcher(
                data = AppIconModel("com.example.app"),
                options = Options(context = context, size = APP_ICON_REQUEST_SIZE),
                iconLoader = { ctx, pkg ->
                    observedThread.set(Thread.currentThread().name)
                    ctx.getAppIcon(pkg)
                },
                ioDispatcher = ioDispatcher
            )

            val result = fetcher.fetch()
            assertNotNull("Expected non-null FetchResult", result)
            val imageResult = result as coil3.fetch.ImageFetchResult
            assertTrue(
                "Coil 3 MemoryCache requires image.shareable == true to cache non-BitmapDrawable icons",
                imageResult.image.shareable
            )
            assertEquals(DataSource.DISK, imageResult.dataSource)
            assertTrue(
                "Expected icon fetch on IO thread, got '${observedThread.get()}'",
                observedThread.get()?.startsWith("test-app-icon-io-thread") == true
            )
            assertEquals(1, context.callsFor("com.example.app"))
        } finally {
            ioExecutor.shutdownNow()
        }
    }

    @Test
    fun fetcherPreservesFallbackBehaviorOnPackageManagerFailureAndNullIcon() = runBlocking {
        // 1. When PackageManager throws, Context.getAppIcon catches the exception instead of crashing
        val failingContext = CountingPackageManagerContext(
            failingPackages = setOf("com.example.missing")
        )
        val fallbackFromHelper = failingContext.getAppIcon("com.example.missing")
        // In JVM unit tests without Android resources, ContextCompat.getDrawable returns null,
        // confirming the NameNotFoundException was caught and delegated to ContextCompat.getDrawable.
        assertEquals(1, failingContext.callsFor("com.example.missing"))
        assertNull(fallbackFromHelper)

        // 2. When fallback drawable is available (like R.drawable.ic_shizuku on Android), Coil returns SuccessResult
        val fallbackDrawable = FakeDrawable("ic_shizuku")
        val loaderWithFallback = buildTestImageLoader(
            context = failingContext,
            fetcherFactory = AppIconFetcher.Factory(
                iconLoader = { ctx, pkg ->
                    ctx.getAppIcon(pkg) ?: fallbackDrawable
                }
            )
        )
        val fallbackResult = loaderWithFallback.execute(
            buildAppIconImageRequest(failingContext, "com.example.missing")
        )
        assertTrue(
            "When fallback drawable is returned, Coil should deliver SuccessResult",
            fallbackResult is SuccessResult
        )

        // 3. When iconLoader returns null, Coil produces ErrorResult so BaseLoadingImage shows ic_empty
        val nullIconContext = CountingPackageManagerContext()
        val loaderWithNullIcon = buildTestImageLoader(
            context = nullIconContext,
            fetcherFactory = AppIconFetcher.Factory(iconLoader = { _, _ -> null })
        )
        val errorResult = loaderWithNullIcon.execute(
            buildAppIconImageRequest(nullIconContext, "com.example.null")
        )
        assertTrue(
            "When iconLoader returns null, Coil should produce ErrorResult so BaseLoadingImage shows ic_empty",
            errorResult is ErrorResult
        )
    }

    @Test
    fun repeatedLoadsHitMemoryCacheAndCallPackageManagerExactlyOncePerPackage() = runBlocking {
        val context = CountingPackageManagerContext()
        val imageLoader = buildTestImageLoader(context)
        val packages = listOf("com.example.one", "com.example.two", "com.example.three")

        // Pass 1: cold cache -> DataSource.DISK, 1 PM call per package
        for (pkg in packages) {
            val result = imageLoader.execute(buildAppIconImageRequest(context, pkg))
            assertTrue("Expected SuccessResult for $pkg", result is SuccessResult)
            assertEquals(DataSource.DISK, (result as SuccessResult).dataSource)
        }
        assertEquals(packages.size, context.totalIconCalls.get())

        // Passes 2..5: warm cache -> DataSource.MEMORY_CACHE, 0 additional PM calls
        repeat(4) {
            for (pkg in packages) {
                val result = imageLoader.execute(buildAppIconImageRequest(context, pkg))
                assertTrue("Expected SuccessResult for $pkg", result is SuccessResult)
                assertEquals(
                    "Expected subsequent load of $pkg to hit Coil MemoryCache",
                    DataSource.MEMORY_CACHE,
                    (result as SuccessResult).dataSource
                )
            }
        }

        for (pkg in packages) {
            assertEquals(
                "Expected packageManager.getApplicationIcon called exactly once for $pkg",
                1,
                context.callsFor(pkg)
            )
        }
        assertEquals(packages.size, context.totalIconCalls.get())
    }

    @Test
    fun cacheInvalidationEvictsOnlyTargetPackageAndForcesFreshLoad() = runBlocking {
        val context = CountingPackageManagerContext()
        val imageLoader = buildTestImageLoader(context)

        val pkgUpdated = "com.example.updated"
        val pkgUnchanged = "com.example.unchanged"

        // Populate both in MemoryCache
        assertEquals(
            DataSource.DISK,
            (imageLoader.execute(buildAppIconImageRequest(context, pkgUpdated)) as SuccessResult).dataSource
        )
        assertEquals(
            DataSource.DISK,
            (imageLoader.execute(buildAppIconImageRequest(context, pkgUnchanged)) as SuccessResult).dataSource
        )
        assertEquals(1, context.callsFor(pkgUpdated))
        assertEquals(1, context.callsFor(pkgUnchanged))

        // Invalidate only pkgUpdated
        val removed = invalidateAppIconCache(imageLoader.memoryCache, pkgUpdated)
        assertTrue("Expected invalidateAppIconCache to remove cached entry", removed)

        // Next load of pkgUpdated must re-fetch from PackageManager
        val reloadedUpdated = imageLoader.execute(buildAppIconImageRequest(context, pkgUpdated)) as SuccessResult
        assertEquals(DataSource.DISK, reloadedUpdated.dataSource)
        assertEquals(2, context.callsFor(pkgUpdated))

        // Unchanged package must still be served from MemoryCache
        val reloadedUnchanged = imageLoader.execute(buildAppIconImageRequest(context, pkgUnchanged)) as SuccessResult
        assertEquals(DataSource.MEMORY_CACHE, reloadedUnchanged.dataSource)
        assertEquals(1, context.callsFor(pkgUnchanged))
    }

    @Test
    fun packageChangeActionInvalidatesOnReplacedAndFinalRemovalOnly() {
        val invalidated = mutableListOf<String>()
        val uninstalled = mutableListOf<String>()
        val externallyUpdated = mutableListOf<String>()
        var refreshes = 0

        // ACTION_PACKAGE_REMOVED with isReplacing = true (intermediate step of an update) -> ignored
        handlePackageChangeAction(
            action = Intent.ACTION_PACKAGE_REMOVED,
            packageName = "com.example.replacing",
            isReplacing = true,
            onInvalidateIconCache = { invalidated.add(it) },
            onPackageUninstalled = { uninstalled.add(it) },
            onPackageExternallyUpdated = { externallyUpdated.add(it) },
            onRefreshApps = { refreshes++ }
        )
        assertTrue(invalidated.isEmpty())
        assertEquals(0, refreshes)

        // ACTION_PACKAGE_REMOVED with isReplacing = false -> invalidates cache
        handlePackageChangeAction(
            action = Intent.ACTION_PACKAGE_REMOVED,
            packageName = "com.example.removed",
            isReplacing = false,
            onInvalidateIconCache = { invalidated.add(it) },
            onPackageUninstalled = { uninstalled.add(it) },
            onPackageExternallyUpdated = { externallyUpdated.add(it) },
            onRefreshApps = { refreshes++ }
        )
        assertEquals(listOf("com.example.removed"), invalidated)
        assertEquals(listOf("com.example.removed"), uninstalled)
        assertEquals(1, refreshes)

        // ACTION_PACKAGE_REPLACED -> invalidates cache
        handlePackageChangeAction(
            action = Intent.ACTION_PACKAGE_REPLACED,
            packageName = "com.example.replaced",
            isReplacing = true,
            onInvalidateIconCache = { invalidated.add(it) },
            onPackageUninstalled = { uninstalled.add(it) },
            onPackageExternallyUpdated = { externallyUpdated.add(it) },
            onRefreshApps = { refreshes++ }
        )
        assertEquals(listOf("com.example.removed", "com.example.replaced"), invalidated)
        assertEquals(listOf("com.example.replaced"), externallyUpdated)
        assertEquals(2, refreshes)

        // ACTION_PACKAGE_ADDED -> refreshes without invalidating
        handlePackageChangeAction(
            action = Intent.ACTION_PACKAGE_ADDED,
            packageName = "com.example.added",
            isReplacing = false,
            onInvalidateIconCache = { invalidated.add(it) },
            onPackageUninstalled = { uninstalled.add(it) },
            onPackageExternallyUpdated = { externallyUpdated.add(it) },
            onRefreshApps = { refreshes++ }
        )
        assertEquals(listOf("com.example.removed", "com.example.replaced"), invalidated)
        assertEquals(3, refreshes)
    }

    @Test
    fun regression_failsIfKeyerMemoryCacheKeyOrCachingIsRemoved() = runBlocking {
        val context = CountingPackageManagerContext()
        val pkg = "com.example.regression"

        // 1. Verify buildAppIconImageRequest explicitly sets AppIconModel, Size(192, 192), and memoryCacheKey
        val request = buildAppIconImageRequest(context, pkg)
        assertEquals(AppIconModel(pkg), request.data)
        assertEquals(appIconCacheKey(pkg), request.memoryCacheKey)
        assertEquals(SizeResolver(Size(192, 192)), request.sizeResolver)

        // 2. Verify AppIconKeyer alone enables MemoryCache hits even without explicit memoryCacheKey
        val loaderWithKeyer = buildTestImageLoader(context, includeKeyer = true)
        val requestWithoutExplicitKey = ImageRequest.Builder(context)
            .data(AppIconModel(pkg))
            .size(APP_ICON_REQUEST_SIZE)
            .build()
        assertEquals(DataSource.DISK, (loaderWithKeyer.execute(requestWithoutExplicitKey) as SuccessResult).dataSource)
        assertEquals(
            "AppIconKeyer must produce a stable cache key so MemoryCache hits without explicit memoryCacheKey",
            DataSource.MEMORY_CACHE,
            (loaderWithKeyer.execute(requestWithoutExplicitKey) as SuccessResult).dataSource
        )
        assertEquals(1, context.callsFor(pkg))

        // 3. Prove that removing AppIconKeyer (and explicit memoryCacheKey) breaks caching
        val contextNoKeyer = CountingPackageManagerContext()
        val loaderWithoutKeyer = buildTestImageLoader(contextNoKeyer, includeKeyer = false)
        val reqNoKeyer = ImageRequest.Builder(contextNoKeyer)
            .data(AppIconModel(pkg))
            .size(APP_ICON_REQUEST_SIZE)
            .build()
        loaderWithoutKeyer.execute(reqNoKeyer)
        loaderWithoutKeyer.execute(reqNoKeyer)
        assertEquals(
            "Without Keyer and memoryCacheKey, Coil cannot cache AppIconModel and calls PackageManager every time",
            2,
            contextNoKeyer.callsFor(pkg)
        )

        // 4. Prove that disabling MemoryCache policy causes repeated PackageManager calls
        val contextNoCache = CountingPackageManagerContext()
        val loaderNoCache = buildTestImageLoader(contextNoCache, includeKeyer = true)
        val uncachedRequest = ImageRequest.Builder(contextNoCache)
            .data(AppIconModel(pkg))
            .size(APP_ICON_REQUEST_SIZE)
            .memoryCacheKey(appIconCacheKey(pkg))
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        loaderNoCache.execute(uncachedRequest)
        loaderNoCache.execute(uncachedRequest)
        assertEquals(2, contextNoCache.callsFor(pkg))

        // 5. Source regression guard on Image.kt: no produceState, uses remember(context, packageName)
        val imageKtFile = listOf(
            File("src/main/kotlin/com/apkup/ui/component/Image.kt"),
            File("app/src/main/kotlin/com/apkup/ui/component/Image.kt")
        ).firstOrNull { it.isFile }
        assertNotNull("Expected to locate Image.kt for regression check", imageKtFile)
        val imageSource = imageKtFile!!.readText()
        assertFalse(
            "LoadingImageApp must not use produceState",
            imageSource.contains("produceState")
        )
        assertTrue(
            "LoadingImageApp must memoize ImageRequest with remember(context, packageName)",
            imageSource.contains("remember(context, packageName)")
        )
    }

    @Test
    fun benchmark_beforeVsAfterScrolling200PackagesOver5Passes() = runBlocking {
        val uniquePackages = 200
        val scrollPasses = 5
        val totalScrollRequests = uniquePackages * scrollPasses
        val simulatedPmLatencyMs = 1L
        val packageNames = (1..uniquePackages).map { "com.example.bench.app$it" }

        // BEFORE: Legacy behavior — every scroll entry invokes context.getAppIcon(pkg) directly without cache (O(S))
        val legacyClock = com.apkup.testutil.ManualClock(0L)
        val legacyContext = CountingPackageManagerContext(simulatedLatencyMs = simulatedPmLatencyMs, virtualClock = legacyClock)
        repeat(scrollPasses) {
            for (pkg in packageNames) {
                val drawable = legacyContext.getAppIcon(pkg)
                assertNotNull(drawable)
            }
        }
        val legacyElapsedMs = legacyClock.nowMillis().toDouble()
        val legacyPmCalls = legacyContext.totalIconCalls.get()

        // AFTER: Coil 3 AppIconKeyer + AppIconFetcher + MemoryCache (O(U))
        val coilClock = com.apkup.testutil.ManualClock(0L)
        val coilContext = CountingPackageManagerContext(simulatedLatencyMs = simulatedPmLatencyMs, virtualClock = coilClock)
        val imageLoader = buildTestImageLoader(coilContext)
        var memoryCacheHits = 0
        var diskFetches = 0
        repeat(scrollPasses) {
            for (pkg in packageNames) {
                val result = imageLoader.execute(buildAppIconImageRequest(coilContext, pkg)) as SuccessResult
                when (result.dataSource) {
                    DataSource.MEMORY_CACHE -> memoryCacheHits++
                    DataSource.DISK -> diskFetches++
                    else -> Unit
                }
            }
        }
        val coilElapsedMs = coilClock.nowMillis().toDouble()
        val coilPmCalls = coilContext.totalIconCalls.get()

        val hitRatePct = (memoryCacheHits.toDouble() / totalScrollRequests) * 100.0
        val speedup = if (coilElapsedMs > 0.0) legacyElapsedMs / coilElapsedMs else 0.0

        println(
            """
            |=== App Icon Scroll Benchmark ($uniquePackages unique packages x $scrollPasses passes = $totalScrollRequests requests) ===
            |BEFORE (legacy uncached): PM calls = $legacyPmCalls, elapsed = ${"%.1f".format(legacyElapsedMs)} ms
            |AFTER  (Coil Keyer+Cache): PM calls = $coilPmCalls, disk fetches = $diskFetches, memory cache hits = $memoryCacheHits (${"%.1f".format(hitRatePct)}%), elapsed = ${"%.1f".format(coilElapsedMs)} ms
            |Reduction: PM calls ${legacyPmCalls} -> ${coilPmCalls} (${"%.1f".format((1.0 - coilPmCalls.toDouble() / legacyPmCalls) * 100.0)}% fewer), speedup = ${"%.2f".format(speedup)}x
            """.trimMargin()
        )

        assertEquals(totalScrollRequests, legacyPmCalls)
        assertEquals(uniquePackages, coilPmCalls)
        assertEquals(uniquePackages, diskFetches)
        assertEquals(totalScrollRequests - uniquePackages, memoryCacheHits)
        assertTrue(
            "Expected at least 80% memory cache hit rate across $scrollPasses scroll passes (actual=${"%.1f".format(hitRatePct)}%)",
            hitRatePct >= 80.0
        )
    }
}
