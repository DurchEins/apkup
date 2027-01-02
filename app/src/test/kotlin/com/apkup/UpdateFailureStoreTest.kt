package com.apkup

import com.apkup.data.ui.AppInstallStatus
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.FDroidSource
import com.apkup.data.ui.GitHubSource
import com.apkup.data.ui.InstallFailureReason
import com.apkup.data.ui.Link
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.worker.UpdateFailureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFailureStoreTest {

    private fun sampleUpdate(
        id: Int = 101,
        pkg: String = "com.example.app",
        name: String = "Example App",
        version: String = "2.0.0",
        alternatives: List<AppUpdate> = emptyList()
    ): AppUpdate = AppUpdate(
        id = id,
        name = name,
        packageName = pkg,
        version = version,
        oldVersion = "1.0.0",
        versionCode = 20L,
        oldVersionCode = 10L,
        source = GitHubSource,
        link = Link.Url("https://github.com/example/$pkg/releases/download/$version/app.apk"),
        alternativeUpdates = alternatives
    )

    private fun failureStatus(
        id: Int = 101,
        pkg: String = "com.example.app",
        reason: InstallFailureReason? = InstallFailureReason.DOWNLOAD_HTTP_ERROR,
        timestampMs: Long = 1_700_000_000_000L,
        isSelfUpdate: Boolean = false
    ): AppInstallStatus = AppInstallStatus(
        success = false,
        id = id,
        snack = false,
        failureReason = reason,
        packageName = pkg,
        appName = if (pkg.isNotBlank()) "App $pkg" else "",
        sourceName = GitHubSource.name,
        timestampMs = timestampMs,
        isSelfUpdate = isSelfUpdate
    )

    @Test
    fun `prepareRetryForKeys handles empty or unknown keys and increments retryCount on next recordFailure`() {
        var now = 1_700_000_000_000L
        val prefs = Prefs(InMemoryPrefsBackend())
        val store = UpdateFailureStore(prefs = prefs, clock = { now })

        val upd = sampleUpdate(id = 10, pkg = "com.example.retrykey")
        store.recordFailure(failureStatus(id = 10, pkg = upd.packageName, timestampMs = now), upd)
        assertEquals(0, store.failedUpdatesFlow.value[upd.packageName]?.failure?.retryCount)

        // Empty list & unknown keys are no-ops
        store.prepareRetryForKeys(emptyList())
        store.prepareRetryForKeys(listOf("com.example.unknown"))
        assertTrue(store.failedUpdatesFlow.value.containsKey(upd.packageName))

        // Preparing retry removes active entry from flow and preserves previous retryCount
        store.prepareRetryForKeys(listOf(upd.packageName))
        assertFalse(store.failedUpdatesFlow.value.containsKey(upd.packageName))

        now += 1_000L
        store.recordFailure(failureStatus(id = 10, pkg = upd.packageName, timestampMs = now), upd)
        assertEquals(1, store.failedUpdatesFlow.value[upd.packageName]?.failure?.retryCount)

        // Second retry cycle transfers via id:<n> even if retried with a different id lookup
        store.prepareRetryForKeys(listOf(upd.packageName))
        now += 1_000L
        store.recordFailure(failureStatus(id = 10, pkg = "", timestampMs = now), update = null)
        assertEquals(2, store.failedUpdatesFlow.value["id:10"]?.failure?.retryCount)
    }

    @Test
    fun `prepareRetryForUpdate matches by packageName updateId alternativeUpdates and transfers id retry counts`() {
        var now = 1_700_000_000_000L
        val prefs = Prefs(InMemoryPrefsBackend())
        val store = UpdateFailureStore(prefs = prefs, clock = { now })

        // 1. No match returns false
        assertFalse(store.prepareRetryForUpdate(sampleUpdate(id = 999, pkg = "com.example.none")))

        // 2. Match via alternativeUpdates ID when primary source switched after fallback
        val altFailedId = 404
        store.recordFailure(
            failureStatus(id = altFailedId, pkg = "", timestampMs = now),
            update = null
        )
        assertTrue(store.failedUpdatesFlow.value.containsKey("id:$altFailedId"))

        val altCandidate = sampleUpdate(id = altFailedId, pkg = "com.example.switched").copy(source = FDroidSource)
        val primarySwitched = sampleUpdate(
            id = 505,
            pkg = "com.example.switched",
            alternatives = listOf(altCandidate)
        )
        assertTrue(store.prepareRetryForUpdate(primarySwitched))
        store.publishFailedUpdates()
        assertFalse(store.failedUpdatesFlow.value.containsKey("id:$altFailedId"))

        // Recording failure on new primary ID 505 picks up retryCount transferred from id:404 -> id:505 -> 1
        now += 500L
        store.recordFailure(failureStatus(id = 505, pkg = "com.example.switched", timestampMs = now), primarySwitched)
        assertEquals(1, store.failedUpdatesFlow.value["com.example.switched"]?.failure?.retryCount)
    }

    @Test
    fun `isAlreadyRecorded checks packageName id fallback default GENERIC reason and timestamp equality`() {
        val now = 1_700_000_000_000L
        val prefs = Prefs(InMemoryPrefsBackend())
        val store = UpdateFailureStore(prefs = prefs, clock = { now })

        // Blank package + id 0 returns false
        assertFalse(store.isAlreadyRecorded(failureStatus(id = 0, pkg = "  ", reason = null, timestampMs = now)))

        // Package-keyed entry with null failureReason (stored as InstallFailureReason.GENERIC)
        val genericStatus = failureStatus(id = 77, pkg = "com.example.dedupe", reason = null, timestampMs = now)
        store.recordFailure(genericStatus)
        assertTrue(store.isAlreadyRecorded(genericStatus))
        assertTrue(
            store.isAlreadyRecorded(
                genericStatus.copy(failureReason = InstallFailureReason.GENERIC)
            )
        )
        assertFalse(store.isAlreadyRecorded(genericStatus.copy(timestampMs = now + 1L)))
        assertFalse(store.isAlreadyRecorded(genericStatus.copy(failureReason = InstallFailureReason.DOWNLOAD_HTTP_ERROR)))
        assertFalse(store.isAlreadyRecorded(genericStatus.copy(id = 78)))

        // id:<n> fallback when packageName is blank
        val idOnlyStatus = failureStatus(id = 88, pkg = "", reason = InstallFailureReason.STORAGE_FULL, timestampMs = now)
        store.recordFailure(idOnlyStatus)
        assertTrue(store.isAlreadyRecorded(idOnlyStatus))
        assertFalse(store.isAlreadyRecorded(idOnlyStatus.copy(timestampMs = now + 5L)))
    }

    @Test
    fun `publishFailedUpdates enforces exact UPDATE_FAILURE_RETENTION_MS boundary and 25-entry MAX_PERSISTED_UPDATE_FAILURES cap`() {
        var now = 1_700_000_000_000L
        val prefs = Prefs(InMemoryPrefsBackend())
        val store = UpdateFailureStore(prefs = prefs, clock = { now })

        val boundaryUpdate = sampleUpdate(id = 1, pkg = "com.example.boundary")
        val expiredUpdate = sampleUpdate(id = 2, pkg = "com.example.expired")
        store.recordFailure(failureStatus(id = 1, pkg = boundaryUpdate.packageName, timestampMs = now), boundaryUpdate)
        store.recordFailure(failureStatus(id = 2, pkg = expiredUpdate.packageName, timestampMs = now - 1L), expiredUpdate)

        // Advance clock to exact retention boundary for boundaryUpdate (expiredUpdate is retention + 1ms)
        now += Prefs.UPDATE_FAILURE_RETENTION_MS
        store.publishFailedUpdates()

        assertTrue(
            "Entry at exact UPDATE_FAILURE_RETENTION_MS boundary must be kept",
            store.failedUpdatesFlow.value.containsKey("com.example.boundary")
        )
        assertFalse(
            "Entry 1ms past UPDATE_FAILURE_RETENTION_MS must be evicted",
            store.failedUpdatesFlow.value.containsKey("com.example.expired")
        )

        // Populate 30 distinct retryable failures with ascending timestamps -> only newest 25 remain
        store.clearFailedUpdates()
        for (i in 1..30) {
            val ts = now + i * 1_000L
            val upd = sampleUpdate(id = 100 + i, pkg = "com.example.cap$i")
            store.recordFailure(
                failureStatus(
                    id = 100 + i,
                    pkg = upd.packageName,
                    reason = InstallFailureReason.DOWNLOAD_HTTP_ERROR,
                    timestampMs = ts
                ),
                upd
            )
        }
        now += 30_000L
        store.publishFailedUpdates()

        assertEquals(Prefs.MAX_PERSISTED_UPDATE_FAILURES, store.failedUpdatesFlow.value.size)
        assertEquals(Prefs.MAX_PERSISTED_UPDATE_FAILURES, store.failedBatchUpdatesFlow.value.size)
        assertFalse(store.failedUpdatesFlow.value.containsKey("com.example.cap5"))
        assertTrue(store.failedUpdatesFlow.value.containsKey("com.example.cap6"))
        assertTrue(store.failedUpdatesFlow.value.containsKey("com.example.cap30"))

        // Cold-start restore from Prefs sees the same capped 25 entries
        val coldRestored = UpdateFailureStore(prefs = prefs, clock = { now })
        assertEquals(Prefs.MAX_PERSISTED_UPDATE_FAILURES, coldRestored.failedUpdatesFlow.value.size)
    }

    @Test
    fun `early returns id-to-package upgrades automation failure preservation dismiss clearFailureForPackage and clearFailedUpdates`() {
        var now = 1_700_000_000_000L
        val prefs = Prefs(InMemoryPrefsBackend())
        val store = UpdateFailureStore(prefs = prefs, clock = { now })

        // 1. Early returns: self-update and blank package + updateId 0 must not record anything
        store.recordFailure(failureStatus(id = 500, pkg = "com.apkup", isSelfUpdate = true))
        store.recordFailure(failureStatus(id = 0, pkg = "   "))
        store.recordAutomationFailure(packageName = "   ", status = "DENIED", message = "blocked", update = null)
        assertTrue(store.failedUpdatesFlow.value.isEmpty())

        // 2. id:<n> entry upgrades cleanly to packageName key without leaving orphan id:<n>
        store.recordFailure(failureStatus(id = 301, pkg = "", timestampMs = now))
        assertTrue(store.failedUpdatesFlow.value.containsKey("id:301"))
        val upgradedUpdate = sampleUpdate(id = 301, pkg = "com.example.upgraded")
        store.prepareRetryForKeys(listOf("id:301"))
        now += 100L
        store.recordFailure(failureStatus(id = 301, pkg = "com.example.upgraded", timestampMs = now), upgradedUpdate)
        assertFalse("Old id:301 key must be removed on package key upgrade", store.failedUpdatesFlow.value.containsKey("id:301"))
        assertEquals(1, store.failedUpdatesFlow.value["com.example.upgraded"]?.failure?.retryCount)

        // 3. recordAutomationFailure preserves existing retryCount, fallbackUrl, and specific non-GENERIC reason on same status
        store.recordAutomationFailure(
            packageName = "com.example.upgraded",
            status = "browser_required",
            message = "Open browser",
            reason = InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED,
            update = upgradedUpdate,
            fallbackUrl = "https://www.apkmirror.com/apk/example/",
            timestampMs = now + 200L
        )
        store.recordAutomationFailure(
            packageName = "com.example.upgraded",
            status = "BROWSER_REQUIRED",
            message = "Open browser",
            reason = null, // generic derived -> preserves APKMIRROR_CLOUDFLARE_BLOCKED & fallbackUrl & retryCount=1
            fallbackUrl = null,
            timestampMs = now + 300L
        )
        val autoEntry = store.failedUpdatesFlow.value["com.example.upgraded"]
        assertNotNull(autoEntry)
        assertFalse(autoEntry!!.retryableInBatch)
        assertEquals(1, autoEntry.failure.retryCount)
        assertEquals(InstallFailureReason.APKMIRROR_CLOUDFLARE_BLOCKED, autoEntry.failure.reason)
        assertEquals("https://www.apkmirror.com/apk/example/", autoEntry.failure.fallbackUrl)

        // Also upgrades id:302 -> packageName inside recordAutomationFailure
        store.recordFailure(failureStatus(id = 302, pkg = "", timestampMs = now))
        assertTrue(store.failedUpdatesFlow.value.containsKey("id:302"))
        store.recordAutomationFailure(
            packageName = "com.example.autoupgrade",
            status = "DENIED",
            message = "Denied",
            update = sampleUpdate(id = 302, pkg = "com.example.autoupgrade")
        )
        assertFalse(store.failedUpdatesFlow.value.containsKey("id:302"))
        assertTrue(store.failedUpdatesFlow.value.containsKey("com.example.autoupgrade"))

        // 4. dismissFailure ignores blank keys and clears retryingPreviousCounts when dismissing
        store.dismissFailure("   ")
        store.dismissFailure("com.example.autoupgrade")
        assertNull(store.failedUpdatesFlow.value["com.example.autoupgrade"])

        // 5. clearFailureForPackage clears cached retryingPreviousCounts even when trackedFailures is empty
        //    and also matches via alternativeUpdates ID when trackedFailures is non-empty
        val altEntry = sampleUpdate(id = 701, pkg = "com.example.altclear").copy(source = FDroidSource)
        val mainWithAlt = sampleUpdate(id = 700, pkg = "com.example.altclear", alternatives = listOf(altEntry))
        store.recordFailure(failureStatus(id = 700, pkg = "com.example.altclear", timestampMs = now), mainWithAlt)
        store.clearFailureForPackage(packageName = "", updateId = 701)
        assertFalse("clearFailureForPackage must match alternativeUpdates updateId", store.failedUpdatesFlow.value.containsKey("com.example.altclear"))

        // Verify retryingPreviousCounts cleanup when trackedFailures is empty
        store.clearFailedUpdates()
        val retryClearUpd = sampleUpdate(id = 800, pkg = "com.example.resetretry")
        store.recordFailure(failureStatus(id = 800, pkg = retryClearUpd.packageName, timestampMs = now), retryClearUpd)
        store.prepareRetryForKeys(listOf(retryClearUpd.packageName))
        assertTrue(store.failedUpdatesFlow.value.isEmpty())
        store.clearFailureForPackage(packageName = retryClearUpd.packageName, updateId = 800)
        now += 500L
        store.recordFailure(failureStatus(id = 800, pkg = retryClearUpd.packageName, timestampMs = now), retryClearUpd)
        assertEquals("clearFailureForPackage on empty map must still wipe retryingPreviousCounts", 0, store.failedUpdatesFlow.value[retryClearUpd.packageName]?.failure?.retryCount)

        // Verify clearFailedUpdates also wipes retryingPreviousCounts
        store.prepareRetryForKeys(listOf(retryClearUpd.packageName))
        store.clearFailedUpdates()
        now += 500L
        store.recordFailure(failureStatus(id = 800, pkg = retryClearUpd.packageName, timestampMs = now), retryClearUpd)
        assertEquals(0, store.failedUpdatesFlow.value[retryClearUpd.packageName]?.failure?.retryCount)
    }
}
