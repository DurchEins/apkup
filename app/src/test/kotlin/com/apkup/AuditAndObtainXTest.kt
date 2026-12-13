package com.apkup

import android.content.SharedPreferences
import com.apkup.data.obtainium.ObtainiumManager
import com.apkup.data.obtainium.ObtainiumSkipReason
import com.apkup.data.ui.ApkMirrorSource
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.IgnoredVersionEntry
import com.apkup.data.ui.Link
import com.apkup.data.ui.PreReleaseOverride
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.prefs.TinkSecurePrefsBackend
import com.apkup.repository.SelfUpdateRepository
import com.apkup.util.ExternalUpdateTracker
import com.apkup.util.SourceHealthTracker
import com.apkup.worker.filterNotifiableUpdates
import com.google.crypto.tink.Aead
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.GeneralSecurityException

class AuditAndObtainXTest {

    @Before
    fun setUp() {
        SourceHealthTracker.clear()
        ExternalUpdateTracker.clear()
    }

    @After
    fun tearDown() {
        SourceHealthTracker.clear()
        ExternalUpdateTracker.clear()
    }

    @Test
    fun `ObtainX nested JSON additionalSettings supports includePrereleases, invertAPKFilter and official F-Droid`() {
        val obtainXJson = """
            {
              "apps": [
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://github.com/TeamNewPipe/NewPipe",
                  "name": "NewPipe",
                  "additionalSettings": {
                    "apkFilterRegEx": "universal",
                    "invertAPKFilter": false,
                    "includePrereleases": true
                  }
                },
                {
                  "id": "com.example.inverted",
                  "url": "https://github.com/example/inverted",
                  "name": "InvertedApp",
                  "additionalSettings": {
                    "apkFilterRegEx": "debug|foss",
                    "invertAPKFilter": true,
                    "includePrereleases": false
                  }
                },
                {
                  "id": "org.fdroid.fdroid.client",
                  "url": "https://f-droid.org/packages/org.fdroid.fdroid.client/",
                  "name": "F-Droid App"
                },
                {
                  "id": "de.izzy.sample",
                  "url": "https://apt.izzysoft.de/fdroid/index/apk/de.izzy.sample",
                  "name": "Izzy Sample"
                }
              ]
            }
        """.trimIndent()

        assertTrue(ObtainiumManager.isObtainiumJson(obtainXJson))
        val preview = ObtainiumManager.buildImportPreview(
            rawJson = obtainXJson,
            installedPackageNames = setOf("org.schabi.newpipe", "com.example.inverted")
        )

        assertEquals(0, preview.skippedEntriesCount)
        assertTrue(preview.enableOfficialFDroid)
        assertTrue(preview.enableIzzyOnDroid)
        assertTrue("org.schabi.newpipe" in preview.preReleasePackages)
        assertFalse("com.example.inverted" in preview.preReleasePackages)
        assertEquals("universal", preview.matchedInstalledBindings["org.schabi.newpipe"]?.assetFilterRegex)
        assertEquals("^(?!.*(?:debug|foss)).*$", preview.matchedInstalledBindings["com.example.inverted"]?.assetFilterRegex)

        val prefs = Prefs(InMemoryPrefsBackend())
        val result = ObtainiumManager.importObtainium(obtainXJson, prefs = prefs)
        assertEquals(0, result.skippedCount)
        assertEquals(PreReleaseOverride.ALLOW, prefs.getAppPreReleaseOverride("org.schabi.newpipe"))
        assertTrue(prefs.useIzzyOnDroid.get())
    }

    @Test
    fun `filterNotifiableUpdates excludes matches from ignoredVersionEntries`() {
        val ignoredUpdate = AppUpdate(
            name = "Alpha",
            packageName = "com.example.alpha",
            version = "2.1.0",
            oldVersion = "2.0.0",
            versionCode = 210L,
            oldVersionCode = 200L,
            source = ApkMirrorSource,
            link = Link.Url("https://example.org/a.apk")
        )
        val activeUpdate = AppUpdate(
            name = "Beta",
            packageName = "com.example.beta",
            version = "3.0.0",
            oldVersion = "2.9.0",
            versionCode = 300L,
            oldVersionCode = 290L,
            source = ApkMirrorSource,
            link = Link.Url("https://example.org/b.apk")
        )

        val entries = listOf(
            IgnoredVersionEntry(
                id = ignoredUpdate.id,
                packageName = "com.example.alpha",
                appName = "Alpha",
                version = "2.1.0",
                versionCode = 210L
            )
        )

        val filtered = filterNotifiableUpdates(
            result = UpdateCheckResult(
                updates = listOf(ignoredUpdate, activeUpdate),
                successfulRequests = 1,
                failedRequests = 0,
                isChecking = false
            ),
            ignoredVersionIds = emptyList(),
            ignoredPackages = emptyList(),
            ignoredVersionEntries = entries
        )

        assertEquals(listOf("com.example.beta"), filtered.map { it.packageName })
    }

    @Test
    fun `SelfUpdateRepository recovers from 401 invalid token and returns null when 429 web fallback is up to date`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        prefs.githubToken.put("invalid-sample-value-1")
        val seenAuthHeaders = mutableListOf<String?>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val urlStr = req.url.toString()
                when {
                    urlStr.contains("api.github.com") -> {
                        seenAuthHeaders.add(req.header("Authorization"))
                        val code = if (req.header("Authorization") != null) 401 else 429
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(code)
                            .message("Auth/Rate")
                            .body("".toResponseBody(null))
                            .build()
                    }
                    urlStr.endsWith("/releases/latest") -> {
                        val redirectedReq = req.newBuilder()
                            .url("https://github.com/DurchEins/apkup/releases/tag/v1.48.0")
                            .build()
                        Response.Builder()
                            .request(redirectedReq)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("<html></html>".toResponseBody("text/html".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected URL: $urlStr")
                }
            })
            .build()

        val repo = SelfUpdateRepository(client, Gson(), prefs = prefs)
        val result = repo.checkForUpdate(currentVersionName = "1.48.0+247.abc")

        assertTrue(result.isSuccess)
        assertNull(result.getOrNull())
        assertEquals(listOf("Bearer invalid-sample-value-1", null), seenAuthHeaders)
    }

    @Test
    fun `SelfUpdateRepository resolves exact APK line from SHA256SUMS`() = runBlocking {
        val targetHash = "a".repeat(64)
        val otherHash = "b".repeat(64)
        val releasesJson = """
            [
              {
                "tag_name": "v2.0.0",
                "name": "v2.0.0 (250)",
                "draft": false,
                "prerelease": false,
                "assets": [
                  {
                    "name": "ApkUp-v2.0.0-build250.apk",
                    "size": 1024,
                    "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v2.0.0/ApkUp-v2.0.0-build250.apk"
                  },
                  {
                    "name": "SHA256SUMS",
                    "size": 200,
                    "browser_download_url": "https://github.com/DurchEins/apkup/releases/download/v2.0.0/SHA256SUMS"
                  }
                ]
              }
            ]
        """.trimIndent()
        val sumsBody = """
            $otherHash  ApkUp-v2.0.0-other.apk
            $targetHash  ApkUp-v2.0.0-build250.apk
        """.trimIndent()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val url = req.url.toString()
                val body = if (url.contains("api.github.com")) releasesJson else sumsBody
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("text/plain".toMediaType()))
                    .build()
            })
            .build()

        val info = SelfUpdateRepository(client, Gson()).checkForUpdate("1.48.0+247.abc").getOrNull()
        assertNotNull(info)
        assertEquals(targetHash, info?.expectedSha256)
    }

    @Test
    fun `ExternalUpdateTracker persists pending updates across process restart and preserves exact versionCode`() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val update = AppUpdate(
            name = "Signal",
            packageName = "org.thoughtcrime.securesms",
            version = "7.2.0",
            oldVersion = "7.1.0",
            versionCode = 9999L,
            oldVersionCode = 9000L,
            source = ApkMirrorSource,
            link = Link.Url("https://www.apkmirror.com/apk/signal")
        )
        ExternalUpdateTracker.markOpened(update, oldLastUpdateTime = 1000L, nowMillis = 2000L, prefs = prefs)
        assertTrue(ExternalUpdateTracker.hasPending(prefs, nowMillis = 3000L))

        // Simulate process death by wiping only in-memory map
        ExternalUpdateTracker.clear()
        assertTrue(ExternalUpdateTracker.hasPending(prefs, nowMillis = 3000L))

        val unrelatedBump = listOf(
            AppInstalled(
                name = "Signal",
                packageName = "org.thoughtcrime.securesms",
                version = "7.1.9",
                versionCode = 9500L,
                lastUpdateTime = 4000L
            )
        )
        assertEquals(0, ExternalUpdateTracker.reconcileInstalledApps(unrelatedBump, prefs, nowMillis = 4500L))
        assertTrue(ExternalUpdateTracker.hasPending(prefs, nowMillis = 4500L))

        val installed = listOf(
            AppInstalled(
                name = "Signal",
                packageName = "org.thoughtcrime.securesms",
                version = "7.2.0",
                versionCode = 9999L,
                lastUpdateTime = 5000L
            )
        )
        val count = ExternalUpdateTracker.reconcileInstalledApps(installed, prefs, nowMillis = 5500L)
        assertEquals(1, count)
        assertEquals(9999L, prefs.readUpdateHistorySafe().first().newVersionCode)
        assertFalse(ExternalUpdateTracker.hasPending(prefs, nowMillis = 6000L))
    }

    @Test
    fun `TinkSecurePrefsBackend reads volatileSecretFallback after encryption failure and clears it upon success`() {
        val sharedPrefs = FakeSharedPreferences()
        var failEncrypt = true
        val toggleAead = object : Aead {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray?): ByteArray {
                if (failEncrypt) throw GeneralSecurityException("Simulated keystore failure")
                return plaintext.reversedArray()
            }

            override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray?): ByteArray =
                ciphertext.reversedArray()
        }

        val backend = TinkSecurePrefsBackend(sharedPrefs, toggleAead)
        backend.putString("githubToken", "sample-fallback-value")

        assertTrue(backend.contains("githubToken"))
        assertEquals("sample-fallback-value", backend.getString("githubToken", null))

        failEncrypt = false
        backend.putString("githubToken", "sample-encrypted-value")
        assertEquals("sample-encrypted-value", backend.getString("githubToken", null))

        // Clearing disk prefs proves volatileSecretFallback was cleaned up on successful encrypt
        sharedPrefs.edit().clear().commit()
        assertNull(backend.getString("githubToken", null))
    }

    @Test
    fun `ObtainX v2 schemaVersion 2, detailed preview breakdown, backup strict check, and merge diff counts`() {
        val obtainXExportV2 = """
            {
              "schemaVersion": 2,
              "apps": [
                {
                  "id": "org.schabi.newpipe",
                  "url": "https://github.com/TeamNewPipe/NewPipe",
                  "name": "NewPipe"
                },
                {
                  "id": "org.fdroid.fdroid",
                  "url": "https://f-droid.org/packages/org.fdroid.fdroid/",
                  "name": "F-Droid"
                },
                {
                  "id": "de.izzy.sample",
                  "url": "https://apt.izzysoft.de/fdroid/index/apk/de.izzy.sample",
                  "name": "IzzyApp"
                },
                {
                  "id": "com.example.unsupported",
                  "url": "https://apkpure.com/app/com.example.unsupported",
                  "name": "ApkPureApp"
                },
                {
                  "id": "com.example.insecure",
                  "url": "http://192.168.1.50/app.apk",
                  "name": "LanApp"
                },
                {
                  "id": "not valid pkg",
                  "url": "https://github.com/org/repo",
                  "name": "BadPkg"
                }
              ],
              "settingsObtainX": { "theme": "dark" }
            }
        """.trimIndent()

        assertTrue(ObtainiumManager.isObtainiumJson(obtainXExportV2))

        val preview = ObtainiumManager.buildImportPreview(
            rawJson = obtainXExportV2,
            installedPackageNames = setOf("org.schabi.newpipe", "org.fdroid.fdroid", "de.izzy.sample")
        )
        assertEquals(listOf("org.fdroid.fdroid"), preview.matchedFDroidInstalledApps.map { it.packageName })
        assertEquals(listOf("de.izzy.sample"), preview.matchedIzzyInstalledApps.map { it.packageName })
        assertEquals(3, preview.skippedEntriesCount)
        assertEquals(3, preview.skippedEntries.size)
        assertEquals(ObtainiumSkipReason.UNSUPPORTED_SOURCE, preview.skippedEntries[0].reason)
        assertEquals("apkpure.com", preview.skippedEntries[0].host)
        assertEquals(ObtainiumSkipReason.INVALID_OR_UNSAFE_URL, preview.skippedEntries[1].reason)
        assertEquals(ObtainiumSkipReason.INVALID_PACKAGE_ID, preview.skippedEntries[2].reason)

        val prefs = Prefs(InMemoryPrefsBackend())
        val vm = com.apkup.viewmodel.SettingsViewModel(prefs = prefs)
        // ObtainX v2 must NOT be previewed as an ApkUp backup, and non-Obtainium JSON with
        // "apps"/"settingsObtainX" or lacking ApkUp-specific keys must be rejected cleanly.
        assertNull(vm.previewBackupJson(obtainXExportV2))
        assertTrue(vm.importBackupJsonDetailed(obtainXExportV2).success)
        assertNotNull(prefs.readCustomRepoBindingsSafe()["org.schabi.newpipe"])
        assertNull(vm.previewBackupJson("""{"schemaVersion":2,"settingsObtainX":{}}"""))
        assertFalse(vm.importBackupJsonDetailed("""{"schemaVersion":2,"settingsObtainX":{}}""").success)
        assertNull(vm.previewBackupJson("""{"schemaVersion":2,"apps":[{"packageName":"com.example.foo"}]}"""))
        assertFalse(vm.importBackupJsonDetailed("""{"schemaVersion":2,"apps":[{"packageName":"com.example.foo"}]}""").success)
        assertNull(vm.previewBackupJson("""{"foo":"bar"}"""))
        assertFalse(vm.importBackupJsonDetailed("""{"schemaVersion":2}""").success)

        // Mode-aware BackupDiffPreview counts (Merge vs Replace)
        prefs.addWatchedApp(com.apkup.data.ui.WatchedAppEntry("com.existing.watch", "Existing"))
        val validApkUpBackup = """
            {
              "schemaVersion": 2,
              "watchedApps": [
                {"packageName": "com.existing.watch", "appName": "Existing"},
                {"packageName": "com.incoming.watch", "appName": "Incoming"}
              ]
            }
        """.trimIndent()
        val diff = vm.previewBackupJson(validApkUpBackup)
        assertNotNull(diff)
        assertEquals(1, diff!!.watchedAppsCurrent)
        assertEquals(2, diff.watchedAppsBackup)
        assertEquals(2, diff.watchedAppsMerged)

        prefs.addWatchedApp(com.apkup.data.ui.WatchedAppEntry("com.only.local", "LocalOnly"))
        val diff2 = vm.previewBackupJson(validApkUpBackup)!!
        assertEquals(2, diff2.watchedAppsCurrent)
        assertEquals(2, diff2.watchedAppsBackup)
        assertEquals(3, diff2.watchedAppsMerged)
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) removals.add(key)
            }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                pending.forEach { (k, v) ->
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}
