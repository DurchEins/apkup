package com.apkup.worker

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.Link
import com.apkup.data.ui.SnoozedUpdateEntry
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdateWindowMode
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.util.BatchSafetyStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class UpdatesWorkerPolicyTest {

    private fun healthySafetyStatus() = BatchSafetyStatus(
        isLowBattery = false,
        batteryPercent = 85,
        isCharging = true,
        isLowStorage = false,
        freeStorageBytes = 4L * 1024L * 1024L * 1024L,
        requiredStorageBytes = 150L * 1024L * 1024L
    )

    private fun warningSafetyStatus() = BatchSafetyStatus(
        isLowBattery = true,
        batteryPercent = 8,
        isCharging = false,
        isLowStorage = false,
        freeStorageBytes = 4L * 1024L * 1024L * 1024L,
        requiredStorageBytes = 150L * 1024L * 1024L
    )

    private fun sampleUpdate(
        id: Int = 101,
        pkg: String = "com.example.app",
        version: String = "2.0.0",
        versionCode: Long = 20L,
        oldVersion: String = "1.0.0",
        oldCode: Long = 10L
    ) = AppUpdate(
        id = id,
        name = "Sample $pkg",
        packageName = pkg,
        version = version,
        oldVersion = oldVersion,
        versionCode = versionCode,
        oldVersionCode = oldCode,
        source = GitHubSource,
        link = Link.Url("https://github.com/example/app/releases/download/$version/app.apk", size = 1024L)
    )

    @Test
    fun `cancel scheduleWindowCatchUp launch and launchImmediate build expected WorkManager policies`() {
        // 1. cancel cancels both main periodic work and window catch-up work
        val cancelled = mutableListOf<String>()
        UpdatesWorker.cancel { cancelled += it }
        assertEquals(listOf(UpdatesWorker.TAG, UpdatesWorker.WINDOW_CATCHUP_WORK_NAME), cancelled)

        // 2. scheduleWindowCatchUp clamps delayMinutes <= 0 to 1m + 30s = 90s and maps wifiOnly
        var catchUpName: String? = null
        var catchUpPolicy: ExistingWorkPolicy? = null
        var catchUpReq: OneTimeWorkRequest? = null
        UpdatesWorker.scheduleWindowCatchUp(delayMinutes = 0, wifiOnly = true) { name, policy, req ->
            catchUpName = name
            catchUpPolicy = policy
            catchUpReq = req
        }
        assertEquals(UpdatesWorker.WINDOW_CATCHUP_WORK_NAME, catchUpName)
        assertEquals(ExistingWorkPolicy.REPLACE, catchUpPolicy)
        assertEquals(90_000L, catchUpReq!!.workSpec.initialDelay)
        assertEquals(NetworkType.UNMETERED, catchUpReq!!.workSpec.constraints.requiredNetworkType)

        // 3. schedulePeriodicLaunch uses KEEP vs UPDATE, ApkMirror 45m vs 10m jitter bound, and interval/2 + jitter initial delay
        var observedBoundApkMirror = 0L
        var periodicPolicy1: ExistingPeriodicWorkPolicy? = null
        var periodicReq1: PeriodicWorkRequest? = null
        UpdatesWorker.schedulePeriodicLaunch(
            rawIntervalHours = 6,
            wifiOnly = true,
            useApkMirror = true,
            replaceExisting = false,
            jitterProvider = { bound ->
                observedBoundApkMirror = bound
                120_000L
            }
        ) { _, policy, req ->
            periodicPolicy1 = policy
            periodicReq1 = req
        }
        assertEquals(45L * 60L * 1_000L, observedBoundApkMirror)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, periodicPolicy1)
        assertEquals(TimeUnit.HOURS.toMillis(6), periodicReq1!!.workSpec.intervalDuration)
        assertEquals(TimeUnit.HOURS.toMillis(3) + 120_000L, periodicReq1!!.workSpec.initialDelay)
        assertEquals(NetworkType.UNMETERED, periodicReq1!!.workSpec.constraints.requiredNetworkType)

        var observedBoundNoApkMirror = 0L
        var periodicPolicy2: ExistingPeriodicWorkPolicy? = null
        var periodicReq2: PeriodicWorkRequest? = null
        UpdatesWorker.schedulePeriodicLaunch(
            rawIntervalHours = 12,
            wifiOnly = false,
            useApkMirror = false,
            replaceExisting = true,
            jitterProvider = { bound ->
                observedBoundNoApkMirror = bound
                0L
            }
        ) { _, policy, req ->
            periodicPolicy2 = policy
            periodicReq2 = req
        }
        assertEquals(10L * 60L * 1_000L, observedBoundNoApkMirror)
        assertEquals(ExistingPeriodicWorkPolicy.UPDATE, periodicPolicy2)
        assertEquals(NetworkType.CONNECTED, periodicReq2!!.workSpec.constraints.requiredNetworkType)

        // 4. scheduleImmediateLaunch sets KEY_USER_INITIATED=true, expedited, CONNECTED, REPLACE
        var immName: String? = null
        var immPolicy: ExistingWorkPolicy? = null
        var immReq: OneTimeWorkRequest? = null
        UpdatesWorker.scheduleImmediateLaunch { name, policy, req ->
            immName = name
            immPolicy = policy
            immReq = req
        }
        assertEquals("${UpdatesWorker.TAG}_immediate", immName)
        assertEquals(ExistingWorkPolicy.REPLACE, immPolicy)
        assertNotNull(immReq)
        assertTrue(immReq!!.workSpec.input.getBoolean(UpdatesWorker.KEY_USER_INITIATED, false))
        assertTrue(immReq!!.workSpec.expedited)
        assertEquals(NetworkType.CONNECTED, immReq!!.workSpec.constraints.requiredNetworkType)
    }

    @Test
    fun `executeUpdatesWork respects onboarding guard update window catch-up and userInitiated window bypass`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            hasCompletedOnboarding.put(false)
            autoUpdateWindowEnabled.put(true)
            autoUpdateWindowMode.put(UpdateWindowMode.QUIET_PAUSE)
            autoUpdateWindowStartMinutes.put(22 * 60)
            autoUpdateWindowEndMinutes.put(7 * 60)
        }
        var flowCalled = false
        var cancelProgressCount = 0
        var widgetNotifyCount = 0
        var catchUpScheduledDelay = -1

        // 1. Onboarding incomplete -> immediate Result.success(), finally block still runs
        val r1 = UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 0,
            prefs = prefs,
            nowMinuteOfDayProvider = { 23 * 60 },
            updatesFlowProvider = { flowCalled = true; flowOf() },
            onScheduleWindowCatchUp = { catchUpScheduledDelay = it },
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = {},
            onShowUpToDate = {},
            onCancelCheckProgress = { cancelProgressCount++ },
            onNotifyWidgetChanged = { widgetNotifyCount++ },
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.success(), r1)
        assertFalse(flowCalled)
        assertEquals(1, cancelProgressCount)
        assertEquals(1, widgetNotifyCount)

        // 2. Onboarding complete, inside quiet window (23:00 -> 8h = 480m until 07:00), background run schedules catch-up
        prefs.hasCompletedOnboarding.put(true)
        val r2 = UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 0,
            prefs = prefs,
            nowMinuteOfDayProvider = { 23 * 60 },
            updatesFlowProvider = { flowCalled = true; flowOf() },
            onScheduleWindowCatchUp = { catchUpScheduledDelay = it },
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = {},
            onShowUpToDate = {},
            onCancelCheckProgress = { cancelProgressCount++ },
            onNotifyWidgetChanged = { widgetNotifyCount++ },
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.success(), r2)
        assertFalse(flowCalled)
        assertEquals(480, catchUpScheduledDelay)

        // 3. userInitiated=true bypasses quiet window and runs check immediately
        var upToDateShown = 0
        val r3 = UpdatesWorker.executeUpdatesWork(
            userInitiated = true,
            runAttemptCount = 0,
            prefs = prefs,
            nowMinuteOfDayProvider = { 23 * 60 },
            updatesFlowProvider = {
                flowCalled = true
                flowOf(UpdateCheckResult(updates = emptyList(), successfulRequests = 1, failedRequests = 0, isChecking = false))
            },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = {},
            onShowUpToDate = { upToDateShown++ },
            onCancelCheckProgress = { cancelProgressCount++ },
            onNotifyWidgetChanged = { widgetNotifyCount++ },
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.success(), r3)
        assertTrue(flowCalled)
        assertEquals(1, upToDateShown)
    }

    @Test
    fun `executeUpdatesWork enforces 90s virtual timeout retry cap and complete-failure retry policy`() = runTest {
        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            hasCompletedOnboarding.put(true)
        }
        var failedNotifs = 0
        var cancelProgress = 0
        var widgetNotifs = 0

        // 1. Hung check times out at 90_000ms virtual time: attempt 2 (< 3) retries silently when background
        val retryRes = UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 2,
            prefs = prefs,
            updatesFlowProvider = { flow { awaitCancellation() } },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = { failedNotifs++ },
            onShowUpdateNotification = {},
            onShowUpToDate = {},
            onCancelCheckProgress = { cancelProgress++ },
            onNotifyWidgetChanged = { widgetNotifs++ },
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.retry(), retryRes)
        assertEquals(0, failedNotifs)
        assertEquals(1, cancelProgress)
        assertEquals(1, widgetNotifs)

        // 2. Hung check at runAttemptCount == 3 with userInitiated=true notifies failure and returns Result.failure()
        val failRes = UpdatesWorker.executeUpdatesWork(
            userInitiated = true,
            runAttemptCount = 3,
            prefs = prefs,
            updatesFlowProvider = { flow { awaitCancellation() } },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = { failedNotifs++ },
            onShowUpdateNotification = {},
            onShowUpToDate = {},
            onCancelCheckProgress = { cancelProgress++ },
            onNotifyWidgetChanged = { widgetNotifs++ },
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.failure(), failRes)
        assertEquals(1, failedNotifs)

        // 3. Complete source failure (0 successfulRequests, >0 failedRequests) retries below cap and stops at cap 3
        val completeFailureEmission = UpdateCheckResult<AppUpdate>(
            updates = emptyList(),
            successfulRequests = 0,
            failedRequests = 3,
            isChecking = false
        )
        val cfRetry = UpdatesWorker.executeUpdatesWork(
            userInitiated = true,
            runAttemptCount = 1,
            prefs = prefs,
            updatesFlowProvider = { flowOf(completeFailureEmission) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = { failedNotifs++ },
            onShowUpdateNotification = {},
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.retry(), cfRetry)
        assertEquals(2, failedNotifs)

        val cfCapped = UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 3,
            prefs = prefs,
            updatesFlowProvider = { flowOf(completeFailureEmission) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = { failedNotifs++ },
            onShowUpdateNotification = {},
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> }
        )
        assertEquals(ListenableWorker.Result.success(), cfCapped)
    }

    @Test
    fun `executeUpdatesWork filters ignored or snoozed updates and branches across inline deferred safety and manual notifications`() = runTest {
        val nowFuture = System.currentTimeMillis() + 3_600_000L
        val valid = sampleUpdate(id = 1, pkg = "com.example.valid")
        val ignoredPkg = sampleUpdate(id = 2, pkg = "com.example.ignoredpkg")
        val ignoredVer = sampleUpdate(id = 3, pkg = "com.example.ignoredver", version = "3.0.0", versionCode = 30L)
        val snoozed = sampleUpdate(id = 4, pkg = "com.example.snoozed", version = "4.0.0", versionCode = 40L)
        val watched = sampleUpdate(id = 5, pkg = "com.example.watched", oldVersion = "", oldCode = -1L)

        val prefs = Prefs(InMemoryPrefsBackend()).apply {
            hasCompletedOnboarding.put(true)
            ignoreAppsFilterActive.put(true)
            ignoredApps.put(listOf("com.example.ignoredpkg"))
            ignoreVersionsFilterActive.put(true)
            ignoredVersionEntries.put(
                listOf(IgnoredVersionEntry(packageName = "com.example.ignoredver", versionCode = 30L, version = "3.0.0"))
            )
            snoozedUpdates.put(
                listOf(SnoozedUpdateEntry(packageName = "com.example.snoozed", versionCode = 40L, version = "4.0.0", snoozeUntilMillis = nowFuture))
            )
        }

        val emissions = listOf(
            UpdateCheckResult(updates = emptyList<AppUpdate>(), successfulRequests = 0, failedRequests = 0, isChecking = true, checkedApps = 3, totalApps = 10, activeSourceName = "GitHub"),
            UpdateCheckResult(updates = listOf(valid, ignoredPkg, ignoredVer, snoozed, watched), successfulRequests = 2, failedRequests = 0, isChecking = false)
        )

        var progressCalls = 0
        val notifiedCounts = mutableListOf<Int>()
        var inlineInstalled: List<String>? = null
        var deferredEnqueued = 0

        // Branch A: Auto-install disabled -> shows standard update notification with filtered count = 1
        UpdatesWorker.executeUpdatesWork(
            userInitiated = true,
            runAttemptCount = 0,
            prefs = prefs,
            updatesFlowProvider = { flowOf(*emissions.toTypedArray()) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> progressCalls++ },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = { notifiedCounts += it },
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { list, _, _ -> inlineInstalled = list.map { it.packageName } },
            onEnqueueDeferredAutoUpdate = { _, _ -> deferredEnqueued++ }
        )
        assertEquals(1, progressCalls)
        assertEquals(listOf(1), notifiedCounts)
        assertEquals(null, inlineInstalled)
        assertEquals(0, deferredEnqueued)

        // Branch B: Auto-install enabled + constraints met + healthy safety -> runs inline runner without standard notification
        prefs.useShizukuInstaller.put(true)
        prefs.autoInstallUpdates.put(true)
        notifiedCounts.clear()
        UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 0,
            prefs = prefs,
            updatesFlowProvider = { flowOf(emissions.last()) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = { notifiedCounts += it },
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { list, _, _ -> inlineInstalled = list.map { it.packageName } },
            onEnqueueDeferredAutoUpdate = { _, _ -> deferredEnqueued++ }
        )
        assertEquals(listOf("com.example.valid"), inlineInstalled)
        assertTrue(notifiedCounts.isEmpty())
        assertEquals(0, deferredEnqueued)

        // Branch C: Auto-install enabled + safety warning -> shows notification AND enqueues ShizukuAutoUpdateWorker
        UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 0,
            prefs = prefs,
            updatesFlowProvider = { flowOf(emissions.last()) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = { notifiedCounts += it },
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { warningSafetyStatus() },
            constraintsMetProvider = { _, _ -> true },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> deferredEnqueued++ }
        )
        assertEquals(listOf(1), notifiedCounts)
        assertEquals(1, deferredEnqueued)

        // Branch D: Constraints NOT met + healthy safety -> enqueues deferred worker; notifies ONLY when userInitiated=true
        notifiedCounts.clear()
        UpdatesWorker.executeUpdatesWork(
            userInitiated = false,
            runAttemptCount = 0,
            prefs = prefs,
            updatesFlowProvider = { flowOf(emissions.last()) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = { notifiedCounts += it },
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> false },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> deferredEnqueued++ }
        )
        assertTrue("Background run waiting for Wi-Fi/charging must not spam update notification", notifiedCounts.isEmpty())
        assertEquals(2, deferredEnqueued)

        UpdatesWorker.executeUpdatesWork(
            userInitiated = true,
            runAttemptCount = 0,
            prefs = prefs,
            updatesFlowProvider = { flowOf(emissions.last()) },
            onScheduleWindowCatchUp = {},
            onShowCheckProgress = { _, _, _ -> },
            onShowUpdateCheckFailed = {},
            onShowUpdateNotification = { notifiedCounts += it },
            onShowUpToDate = {},
            onCancelCheckProgress = {},
            onNotifyWidgetChanged = {},
            safetyStatusProvider = { healthySafetyStatus() },
            constraintsMetProvider = { _, _ -> false },
            onRunInlineAutoInstall = { _, _, _ -> },
            onEnqueueDeferredAutoUpdate = { _, _ -> deferredEnqueued++ }
        )
        assertEquals(listOf(1), notifiedCounts)
        assertEquals(3, deferredEnqueued)
    }
}
