package com.apkup.application

import android.app.Application
import android.content.Context
import android.os.Build
import androidx.work.WorkManager
import coil3.ComponentRegistry
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.apkup.BuildConfig
import com.apkup.appfunctions.AgentServiceComponentController
import com.apkup.di.mainModule
import com.apkup.prefs.Prefs
import com.apkup.prefs.PrefsBackend
import com.apkup.util.AppIconFetcher
import com.apkup.util.AppIconKeyer
import com.apkup.util.AppLifecycleTracker
import com.apkup.util.AppLocaleManager
import com.apkup.util.DownloadStorageManager
import com.apkup.util.RollbackBackupManager
import com.apkup.util.SessionInstaller
import com.apkup.util.addUserAgentInterceptor
import com.apkup.worker.DownloadCleanupWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.context.startKoin
import java.io.File
import java.util.concurrent.TimeUnit

class App : Application(), SingletonImageLoader.Factory, KoinComponent {

    private val appStartupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val imageHttpClient: OkHttpClient by lazy {
        buildImageHttpClient(
            baseClient = get<OkHttpClient>(),
            cacheDir = cacheDir
        )
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(base))
    }

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(AppLifecycleTracker)

        startKoin {
            if (BuildConfig.DEBUG) {
                androidLogger()
            }
            androidContext(this@App)
            modules(mainModule)
        }

        // Prewarm encrypted preferences backend and run startup migrations/cleanups off the main thread
        launchAsyncStartupTasks(
            scope = appStartupScope,
            context = this@App,
            backendProvider = { get<PrefsBackend>() },
            prefsProvider = { get<Prefs>() },
            onCleanupTasks = { prefs ->
                runCatching { DownloadStorageManager.cleanExpiredDownloads(this@App) }
                runCatching {
                    val masterEnabled = prefs.agentAutomationMasterEnabled.get()
                    AgentServiceComponentController.syncServiceEnabled(
                        this@App,
                        masterEnabled
                    )
                    AgentServiceComponentController.syncAutomationReceiverEnabled(
                        this@App,
                        masterEnabled && prefs.broadcastAutomationEnabled.get()
                    )
                    get<RollbackBackupManager>().cleanExpiredBackups(
                        maxAgeDays = RollbackBackupManager.normalizeMaxAgeDays(prefs.rollbackMaxAgeDays.get()),
                        maxTotalBytes = RollbackBackupManager.budgetMbToBytes(prefs.rollbackMaxBudgetMb.get())
                    )
                }
                runCatching { get<SessionInstaller>().cleanOrphanedSessions() }
                runCatching {
                    WorkManager.getInstance(this@App).let { wm ->
                        DownloadCleanupWorker.schedule(wm)
                    }
                }
            }
        )
    }

    override fun newImageLoader(context: PlatformContext) = ImageLoader
        .Builder(this)
        .components {
            registerImageLoaderComponents(
                callFactory = { imageHttpClient }
            )
        }
        .build()

    internal companion object {
        internal fun buildImageHttpClient(
            baseClient: OkHttpClient,
            cacheDir: File
        ): OkHttpClient = baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .cache(Cache(File(cacheDir, "coil_http_cache"), 20L * 1024L * 1024L))
            .addUserAgentInterceptor("ApkUp/${BuildConfig.VERSION_NAME}")
            .build()

        fun ComponentRegistry.Builder.registerImageLoaderComponents(
            callFactory: () -> okhttp3.Call.Factory,
            appIconKeyer: AppIconKeyer = AppIconKeyer(),
            appIconFetcherFactory: AppIconFetcher.Factory = AppIconFetcher.Factory()
        ) {
            add(OkHttpNetworkFetcherFactory(callFactory = callFactory))
            add(appIconKeyer)
            add(appIconFetcherFactory)
        }
        fun launchAsyncStartupTasks(
            scope: CoroutineScope,
            context: Context,
            backendProvider: () -> PrefsBackend,
            prefsProvider: () -> Prefs,
            sdkInt: Int = Build.VERSION.SDK_INT,
            onCleanupTasks: (Prefs) -> Unit = {}
        ): Job = scope.launch {
            runCatching { backendProvider() }
            val prefs = runCatching {
                prefsProvider().also { resolved ->
                    resolved.migrateLegacyCustomFDroidRepos()
                    resolved.prewarmCachedValues()
                }
            }.getOrNull()
            runCatching {
                AppLocaleManager.syncLegacyMirrorFromPrefs(context, sdkInt) {
                    prefs ?: prefsProvider()
                }
            }
            if (prefs != null) {
                onCleanupTasks(prefs)
            }
        }
    }
}
