package com.apkup.automation

import androidx.work.ListenableWorker
import com.apkup.appfunctions.ApkUpAgentException
import com.apkup.appfunctions.InstallRequestResult
import com.apkup.util.AppJournal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AutomationInstallWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private data class CapturedNotification(
        val packageName: String,
        val appName: String?,
        val status: String,
        val message: String
    )

    @Test
    fun `BROWSER_REQUIRED returns Result failure with outputData logs to AppJournal and triggers notification`() = runBlocking {
        val journal = AppJournal(journalFile = tempFolder.newFile("browser_journal.log"), persistDebounceMs = 5_000L)
        val notifications = mutableListOf<CapturedNotification>()

        val result = AutomationInstallWorker.executeInstall(
            packageName = "com.example.apkmirror",
            isInstallAllowed = { true },
            requestInstall = { pkg ->
                InstallRequestResult(
                    packageName = pkg,
                    appName = "Mirror App",
                    targetVersion = "2.0.0",
                    status = "BROWSER_REQUIRED",
                    requiresUserConfirmation = true,
                    message = "This update requires interactive browser download; open ApkUp to continue."
                )
            },
            appJournal = journal,
            onNotifyFailure = { pkg, appName, status, msg ->
                notifications += CapturedNotification(pkg, appName, status, msg)
            }
        )

        assertTrue("BROWSER_REQUIRED must fail worker instead of succeeding", result is ListenableWorker.Result.Failure)
        val failure = result as ListenableWorker.Result.Failure
        assertEquals("com.example.apkmirror", failure.outputData.getString(AutomationInstallWorker.KEY_PACKAGE_NAME))
        assertEquals("BROWSER_REQUIRED", failure.outputData.getString(AutomationInstallWorker.KEY_RESULT_STATUS))
        assertTrue(failure.outputData.getString(AutomationInstallWorker.KEY_RESULT_MESSAGE).orEmpty().contains("browser", ignoreCase = true))

        assertEquals(1, journal.entries().size)
        assertTrue(journal.entries().single().contains("BROWSER_REQUIRED"))
        assertTrue(journal.entries().single().contains("com.example.apkmirror"))

        assertEquals(1, notifications.size)
        assertEquals("com.example.apkmirror", notifications.single().packageName)
        assertEquals("Mirror App", notifications.single().appName)
        assertEquals("BROWSER_REQUIRED", notifications.single().status)
    }

    @Test
    fun `denied or failing requestUpdateInstall returns Result failure with outputData logs to AppJournal and notifies user`() = runBlocking {
        val journal = AppJournal(journalFile = tempFolder.newFile("denied_journal.log"), persistDebounceMs = 5_000L)
        val notifications = mutableListOf<CapturedNotification>()

        val deniedResult = AutomationInstallWorker.executeInstall(
            packageName = "com.example.denied",
            isInstallAllowed = { true },
            requestInstall = {
                throw ApkUpAgentException.Denied("ApkUp lacks permission to install unknown apps.")
            },
            appJournal = journal,
            onNotifyFailure = { pkg, appName, status, msg ->
                notifications += CapturedNotification(pkg, appName, status, msg)
            }
        )

        assertTrue(deniedResult is ListenableWorker.Result.Failure)
        val deniedFailure = deniedResult as ListenableWorker.Result.Failure
        assertEquals("DENIED", deniedFailure.outputData.getString(AutomationInstallWorker.KEY_RESULT_STATUS))
        assertTrue(deniedFailure.outputData.getString(AutomationInstallWorker.KEY_RESULT_MESSAGE).orEmpty().contains("permission"))

        val runtimeResult = AutomationInstallWorker.executeInstall(
            packageName = "com.example.crash",
            isInstallAllowed = { true },
            requestInstall = {
                throw IllegalStateException("Unexpected coordinator error")
            },
            appJournal = journal,
            onNotifyFailure = { pkg, appName, status, msg ->
                notifications += CapturedNotification(pkg, appName, status, msg)
            }
        )

        assertTrue(runtimeResult is ListenableWorker.Result.Failure)
        val runtimeFailure = runtimeResult as ListenableWorker.Result.Failure
        assertEquals("FAILED", runtimeFailure.outputData.getString(AutomationInstallWorker.KEY_RESULT_STATUS))
        assertTrue(runtimeFailure.outputData.getString(AutomationInstallWorker.KEY_RESULT_MESSAGE).orEmpty().contains("Unexpected coordinator error"))

        assertEquals(2, journal.entries().size)
        assertTrue(journal.entries()[0].contains("com.example.denied"))
        assertTrue(journal.entries()[1].contains("com.example.crash"))

        assertEquals(2, notifications.size)
        assertEquals("DENIED", notifications[0].status)
        assertEquals("FAILED", notifications[1].status)
    }

    @Test
    fun `policy disabled logs to AppJournal notifies user and returns structured failure`() = runBlocking {
        val journal = AppJournal(journalFile = tempFolder.newFile("policy_journal.log"), persistDebounceMs = 5_000L)
        val notifications = mutableListOf<CapturedNotification>()

        val result = AutomationInstallWorker.executeInstall(
            packageName = "com.example.app",
            isInstallAllowed = { false },
            requestInstall = { error("Should not be invoked when policy is disabled") },
            appJournal = journal,
            onNotifyFailure = { pkg, appName, status, msg ->
                notifications += CapturedNotification(pkg, appName, status, msg)
            }
        )

        assertTrue(result is ListenableWorker.Result.Failure)
        val failure = result as ListenableWorker.Result.Failure
        assertEquals("DENIED", failure.outputData.getString(AutomationInstallWorker.KEY_RESULT_STATUS))
        assertEquals(1, journal.entries().size)
        assertEquals(1, notifications.size)
    }

    @Test
    fun `QUEUED outcome returns Result success without failure notification or failure journal entry`() = runBlocking {
        val journal = AppJournal(journalFile = tempFolder.newFile("queued_journal.log"), persistDebounceMs = 5_000L)
        val notifications = mutableListOf<CapturedNotification>()

        val result = AutomationInstallWorker.executeInstall(
            packageName = "com.example.ok",
            isInstallAllowed = { true },
            requestInstall = { pkg ->
                InstallRequestResult(
                    packageName = pkg,
                    appName = "Good App",
                    targetVersion = "3.0.0",
                    status = "QUEUED",
                    requiresUserConfirmation = false,
                    message = "Queued."
                )
            },
            appJournal = journal,
            onNotifyFailure = { pkg, appName, status, msg ->
                notifications += CapturedNotification(pkg, appName, status, msg)
            }
        )

        assertTrue(result is ListenableWorker.Result.Success)
        val success = result as ListenableWorker.Result.Success
        assertEquals("QUEUED", success.outputData.getString(AutomationInstallWorker.KEY_RESULT_STATUS))
        assertTrue(journal.entries().isEmpty())
        assertTrue(notifications.isEmpty())
    }
}
