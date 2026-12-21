package com.apkup.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionAppUnknownException
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import kotlinx.coroutines.CancellationException
import org.koin.core.context.GlobalContext

/**
 * Android 16+ AppFunction service entry point exposing ApkUp capabilities to on-device
 * AI agents and system assistants once explicitly enabled by the user.
 */
@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "ApkUpAppFunctionService",
    appFunctionXmlFileName = "app_functions_v2"
)
abstract class BaseApkUpAppFunctionService : AppFunctionService() {

    internal open fun createDeniedException(message: String): AppFunctionDeniedException =
        AppFunctionDeniedException(message)

    internal open fun createInvalidArgumentException(message: String): AppFunctionInvalidArgumentException =
        AppFunctionInvalidArgumentException(message)

    internal open fun createElementNotFoundException(message: String): AppFunctionElementNotFoundException =
        AppFunctionElementNotFoundException(message)

    internal open fun createAppUnknownException(message: String): AppFunctionAppUnknownException =
        AppFunctionAppUnknownException(message)

    internal open fun resolveExecutor(): ApkUpAppFunctionExecutor =
        GlobalContext.getOrNull()?.getOrNull<ApkUpAppFunctionExecutor>()
            ?: throw createAppUnknownException("ApkUp service container is not initialized.")

    private suspend inline fun <T> runGuarded(crossinline block: suspend ApkUpAppFunctionExecutor.() -> T): T {
        return try {
            resolveExecutor().block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApkUpAgentException) {
            when (e) {
                is ApkUpAgentException.Denied ->
                    throw createDeniedException(e.message ?: "Access denied.")
                is ApkUpAgentException.InvalidArgument ->
                    throw createInvalidArgumentException(e.message ?: "Invalid argument.")
                is ApkUpAgentException.NotFound ->
                    throw createElementNotFoundException(e.message ?: "Requested item not found.")
                is ApkUpAgentException.ExecutionFailed ->
                    throw createAppUnknownException(e.message ?: "Operation failed.")
            }
        } catch (e: AppFunctionException) {
            throw e
        } catch (_: Throwable) {
            throw createAppUnknownException("ApkUp could not complete the requested operation.")
        }
    }

    /**
     * Lists cached pending app updates from the latest ApkUp check.
     *
     * @param limit Maximum number of updates to return; 0 uses the default of 25 (clamped to 1..100).
     * @return Summary with total pending count, last check timestamp, and pending update items.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getPendingUpdates(limit: Int = 0): PendingUpdatesSummary =
        runGuarded { getPendingUpdates(limit) }

    /**
     * Runs an update check across all enabled ApkUp sources and returns discovered updates.
     *
     * @param limit Maximum number of updates to return; 0 uses the default of 25 (clamped to 1..100).
     * @return Summary with source check counts and discovered pending update items.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun checkForUpdates(limit: Int = 0): UpdateCheckSummary =
        runGuarded { checkForUpdates(limit) }

    /**
     * Lists installed applications and their tracked versions and installation origins.
     *
     * @param query Optional case-insensitive filter matching app name or package name. If null, returns all matching apps.
     * @param includeSystemApps Whether Android system apps are included in the result.
     * @param limit Maximum number of apps to return; 0 uses the default of 25 (clamped to 1..100).
     * @return Summary with total matched count and installed app status items.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getInstalledAppsStatus(
        query: String? = null,
        includeSystemApps: Boolean = false,
        limit: Int = 0
    ): InstalledAppsStatusSummary = runGuarded {
        getInstalledAppsStatus(query = query, includeSystemApps = includeSystemApps, limit = limit)
    }

    /**
     * Returns recent update check or installation failure diagnostics recorded by ApkUp.
     *
     * @param limit Maximum number of failure entries to return; 0 uses the default of 10 (clamped to 1..50).
     * @return Summary with failure count and sanitized diagnostic entries.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun getLastUpdateFailures(limit: Int = 0): RecentFailuresSummary =
        runGuarded { getLastUpdateFailures(limit) }

    /**
     * Queues a cached update for download, checksum and signature verification, and installation.
     *
     * @param packageName Exact Android package name of the app to update, such as org.mozilla.firefox.
     * @return Queue status indicating whether installation was started or requires user confirmation.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun requestUpdateInstall(packageName: String): InstallRequestResult =
        runGuarded { requestUpdateInstall(packageName) }

    /**
     * Creates an immutable navigation handle to open a screen inside ApkUp.
     *
     * @param destination Screen name to open: updates, apps, settings, or watchlist.
     * @param packageName Optional Android package name to highlight on the destination screen.
     * @return Navigation result containing a PendingIntent to open the requested ApkUp screen.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun openAppScreen(
        destination: String,
        packageName: String? = null
    ): ScreenNavigationResult = runGuarded {
        openAppScreen(destination = destination, packageName = packageName)
    }
}
