package com.apkup

import com.apkup.data.ui.AppInstalled
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.prefs.StoredPlaySession
import com.apkup.repository.describePlayFailure
import com.apkup.repository.describeStoredAuthJsonFailure
import com.apkup.repository.filterAndRecordPlayUpdates
import com.apkup.repository.hasRequiredPlaySession
import com.apkup.repository.isReusableFor
import com.apkup.repository.readPlaySessionOrReset
import com.apkup.repository.requestWithUnauthorizedRetry
import com.apkup.repository.resolveActivePlayStoreLocale
import com.apkup.repository.toAnonymousSession
import com.apkup.util.play.NativeDeviceInfoProvider
import com.apkup.util.play.PlayStoreRegion
import com.apkup.viewmodel.SettingsViewModel
import com.aurora.gplayapi.PlayClient
import com.aurora.gplayapi.PlayException
import com.aurora.gplayapi.device.DeviceRegistry
import com.aurora.gplayapi.model.App
import com.aurora.gplayapi.net.HttpEngine
import com.aurora.gplayapi.net.HttpResponse
import com.aurora.gplayapi.net.PlayRequest
import com.aurora.gplayapi.session.AnonymousSession
import com.aurora.gplayapi.session.PlaySessions
import com.google.gson.Gson
import com.google.gson.JsonIOException
import com.google.gson.JsonParseException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Properties

class PlayStoreLocaleTest {

    @Test
    fun bulkAppDetailsRequestUsesGermanLocaleAndReportsHttpFailure() {
        val client = CapturingPlayHttpClient(HttpResponse(code = 500, body = byteArrayOf(), headers = emptyMap(), message = "test"))
        val locale = resolveActivePlayStoreLocale(Locale.GERMANY)
        val playClient = PlayClient(client, FixedPlaySessions(testAnonymousSession(locale)))

        val result = runCatching {
            runBlocking { playClient.apps.details(listOf("example.app")) }
        }

        assertTrue(result.isFailure)
        assertEquals("DE", locale.country)
        assertEquals("de-DE", client.headerValue("Accept-Language"))
        assertEquals("de-DE", client.headerValue("X-DFE-UserLanguages"))
    }

    @Test
    fun validBulkResponseWithNoEntriesIsAnEmptySuccessfulLookup() {
        val client = CapturingPlayHttpClient(
            HttpResponse(code = 200, body = byteArrayOf(), headers = emptyMap(), message = "OK")
        )
        val playClient = PlayClient(
            client,
            FixedPlaySessions(testAnonymousSession(resolveActivePlayStoreLocale(Locale.GERMANY)))
        )

        val details = runBlocking { playClient.apps.details(listOf("example.app")) }

        assertTrue(details.isEmpty())
        assertEquals(1, client.requestCount)
    }

    @Test
    fun malformedHttp200PayloadIsAProcessingFailureAndDoesNotTriggerAuthRetry() {
        val client = CapturingPlayHttpClient(
            HttpResponse(code = 200, body = byteArrayOf(0x0A, 0xFF.toByte()), headers = emptyMap(), message = "OK")
        )
        val playClient = PlayClient(
            client,
            FixedPlaySessions(testAnonymousSession(resolveActivePlayStoreLocale(Locale.GERMANY)))
        )
        var refreshCount = 0

        val result = runCatching {
            requestWithUnauthorizedRetry(
                initialAuth = testAnonymousSession(Locale.GERMANY),
                responseCode = { 200 },
                refreshAuth = {
                    refreshCount++
                    testAnonymousSession(Locale.GERMANY)
                },
                request = {
                    runBlocking { playClient.apps.details(listOf("example.app")) }
                }
            )
        }

        assertTrue(result.isFailure)
        assertEquals(1, client.requestCount)
        assertEquals(0, refreshCount)
        val failure = result.exceptionOrNull()!!
        assertTrue(
            describePlayFailure(failure, 200).startsWith("response parsing failure") ||
                describePlayFailure(failure, 200).startsWith("response processing error")
        )
    }

    @Test
    fun storedSessionValidationRejectsMissingGsfIdOrDeviceConfigToken() {
        val valid = StoredPlaySession(
            gsfId = "test-device",
            deviceConfigToken = "test-config",
            checkinConsistencyToken = "test-consistency",
            localeTag = Locale.GERMANY.toLanguageTag(),
            mintedAtMillis = System.currentTimeMillis()
        )
        assertTrue(valid.hasRequiredPlaySession())
        assertTrue(valid.isReusableFor(Locale.GERMANY))
        assertFalse(valid.isReusableFor(Locale.US))
        assertFalse(valid.copy(gsfId = "").hasRequiredPlaySession())
        assertFalse(valid.copy(deviceConfigToken = "").hasRequiredPlaySession())
    }

    @Test
    fun storedSessionValidationRejectsNonPositiveMintedAtAndClockRollback() {
        val mintedAt = 1_000_000L
        val valid = StoredPlaySession(
            gsfId = "test-device",
            deviceConfigToken = "test-config",
            checkinConsistencyToken = "test-consistency",
            localeTag = Locale.GERMANY.toLanguageTag(),
            mintedAtMillis = mintedAt
        )
        assertTrue(valid.isReusableFor(Locale.GERMANY, nowMillis = mintedAt))
        assertFalse(valid.isReusableFor(Locale.GERMANY, nowMillis = mintedAt - 1L))
        assertFalse(valid.copy(mintedAtMillis = 0L).isReusableFor(Locale.GERMANY, nowMillis = mintedAt))
        assertFalse(valid.copy(mintedAtMillis = -100L).isReusableFor(Locale.GERMANY, nowMillis = mintedAt))
    }

    @Test
    fun buildAnonymousPropertiesNormalizesLanguageOnlyLocalesWithCountryFallback() {
        val deProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.forLanguageTag("de")
        )
        assertEquals("de_DE,en_US", deProps.getProperty("Locales"))

        val frProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.forLanguageTag("fr")
        )
        assertEquals("fr_FR,en_US", frProps.getProperty("Locales"))

        val enProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.forLanguageTag("en")
        )
        assertEquals("en_US", enProps.getProperty("Locales"))

        val rootProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.ROOT
        )
        assertEquals("en_US", rootProps.getProperty("Locales"))

        val austriaProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.forLanguageTag("de-AT")
        )
        assertEquals("de_AT,en_US", austriaProps.getProperty("Locales"))
    }

    @Test
    fun corruptStoredSessionIsResetSoAuthenticationCanRefresh() {
        val gson = Gson()
        var storedJson = "{not-valid-json"
        var loggedCause: JsonParseException? = null
        val recovered = readPlaySessionOrReset(
            read = { gson.fromJson(storedJson, StoredPlaySession::class.java) },
            reset = { storedJson = gson.toJson(it) },
            onCorrupt = { loggedCause = it }
        )

        assertTrue(loggedCause != null)
        assertEquals("", recovered.gsfId)
        assertEquals("", recovered.deviceConfigToken)

        val resetSession = gson.fromJson(storedJson, StoredPlaySession::class.java)
        assertEquals("", resetSession.gsfId)
        assertEquals("", resetSession.deviceConfigToken)
    }

    @Test
    fun persistableSessionRoundTripsAndBuildsAnonymousSession() {
        val gson = Gson()
        val now = System.currentTimeMillis()
        val stored = StoredPlaySession(
            gsfId = "test-device",
            deviceConfigToken = "test-config",
            checkinConsistencyToken = "test-consistency",
            localeTag = Locale.GERMANY.toLanguageTag(),
            mintedAtMillis = now
        )
        val restored = gson.fromJson(gson.toJson(stored), StoredPlaySession::class.java)
        val device = DeviceRegistry.parse("native", testDeviceProperties())
        val anonymous = restored.toAnonymousSession(device, Locale.GERMANY)

        assertTrue(restored.hasRequiredPlaySession())
        assertTrue(restored.isReusableFor(Locale.GERMANY, now + 60_000L))
        assertEquals("test-device", anonymous.gsfId)
        assertEquals("test-config", anonymous.deviceConfigToken)
        assertEquals("lynx", device.property("Build.DEVICE"))
    }

    @Test
    fun describePlayFailureFormatsTypedPlayExceptions() {
        assertEquals("HTTP 429 (rate limited)", describePlayFailure(PlayException.RateLimited(429, "rate limited"), 429))
        assertEquals("HTTP 401/403 (unauthorized)", describePlayFailure(PlayException.Unauthorized(401, "unauthorized"), 401))
        assertEquals("app not found (404)", describePlayFailure(PlayException.NotFound(404, "missing"), 404))
        val cause = JsonIOException("Interfaces can't be instantiated! Interface name: com.google.protobuf.Internal\$ProtobufList")
        assertEquals(
            "JsonIOException for com.google.protobuf.Internal\$ProtobufList",
            describeStoredAuthJsonFailure(JsonParseException(cause))
        )
    }

    @Test
    fun buildAnonymousPropertiesDerivesGenericRegionalParametersWithoutFingerprinting() {
        val indiaProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.forLanguageTag("en-IN")
        )
        assertEquals("en_IN,en_US", indiaProps.getProperty("Locales"))
        assertEquals("404", indiaProps.getProperty("CellOperator"))
        assertEquals("45", indiaProps.getProperty("SimOperator"))
        assertEquals("Asia/Kolkata", indiaProps.getProperty("TimeZone"))
        assertEquals("lynx", indiaProps.getProperty("Build.DEVICE"))

        val germanyProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.GERMANY
        )
        assertEquals("de_DE,en_US", germanyProps.getProperty("Locales"))
        assertEquals("262", germanyProps.getProperty("CellOperator"))
        assertEquals("01", germanyProps.getProperty("SimOperator"))
        assertEquals("Europe/Berlin", germanyProps.getProperty("TimeZone"))

        val usProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.US
        )
        assertEquals("en_US", usProps.getProperty("Locales"))
        assertEquals("310", usProps.getProperty("CellOperator"))
        assertEquals("38", usProps.getProperty("SimOperator"))
        assertEquals("America/New_York", usProps.getProperty("TimeZone"))

        // Unlisted valid country falls back to generic UTC/US operator defaults without throwing
        val fallbackProps = NativeDeviceInfoProvider.buildAnonymousProperties(
            supportedAbis = listOf("arm64-v8a"),
            sdkInt = 35,
            releaseVersion = "15",
            activeLocale = Locale.forLanguageTag("en-IS")
        )
        assertEquals("en_IS,en_US", fallbackProps.getProperty("Locales"))
        assertEquals("310", fallbackProps.getProperty("CellOperator"))
        assertEquals("38", fallbackProps.getProperty("SimOperator"))
        assertEquals("UTC", fallbackProps.getProperty("TimeZone"))
    }

    @Test
    fun resolveActivePlayStoreLocaleAppliesRegionOverrideAndNormalizesInvalidCodes() {
        val indiaOverride = resolveActivePlayStoreLocale(Locale.US, regionOverride = "in")
        assertEquals("en", indiaOverride.language)
        assertEquals("IN", indiaOverride.country)
        assertEquals("en-IN", indiaOverride.toLanguageTag())

        val germanyOverride = resolveActivePlayStoreLocale(Locale.forLanguageTag("en-IN"), regionOverride = " DE ")
        assertEquals("en", germanyOverride.language)
        assertEquals("DE", germanyOverride.country)

        val autoFallback = resolveActivePlayStoreLocale(Locale.forLanguageTag("en-IN"), regionOverride = "AUTO")
        assertEquals("IN", autoFallback.country)

        val invalidFallback = resolveActivePlayStoreLocale(Locale.GERMANY, regionOverride = "INVALID_99")
        assertEquals("DE", invalidFallback.country)
        assertEquals("", PlayStoreRegion.normalizeRegionCode("INVALID_99"))
    }

    @Test
    fun storedSessionRejectsReuseWhenPlayStoreRegionChanges() {
        val now = 1_700_000_000_000L
        val usLocale = resolveActivePlayStoreLocale(Locale.US, regionOverride = "")
        val indiaLocale = resolveActivePlayStoreLocale(Locale.US, regionOverride = "IN")
        val stored = StoredPlaySession(
            gsfId = "gsf-us-1",
            deviceConfigToken = "cfg-us-1",
            checkinConsistencyToken = "chk-us-1",
            localeTag = usLocale.toLanguageTag(),
            mintedAtMillis = now
        )
        assertTrue(stored.isReusableFor(usLocale, nowMillis = now + 1_000L))
        assertFalse(stored.isReusableFor(indiaLocale, nowMillis = now + 1_000L))
    }

    @Test
    fun settingsViewModelRegionChangeInvalidatesStoredPlaySessionAndRoundTripsBackup() {
        val prefs = Prefs(InMemoryPrefsBackend())
        val now = 1_700_000_000_000L
        prefs.playAuthData.put(
            StoredPlaySession(
                gsfId = "gsf-existing",
                deviceConfigToken = "cfg-existing",
                checkinConsistencyToken = "chk-existing",
                localeTag = "en-US",
                mintedAtMillis = now
            )
        )
        val viewModel = SettingsViewModel(prefs = prefs)

        assertEquals("", viewModel.getPlayStoreRegion())
        viewModel.setPlayStoreRegion("in")
        assertEquals("IN", viewModel.getPlayStoreRegion())
        assertFalse(prefs.playAuthData.get().hasRequiredPlaySession())

        val exportedJson = viewModel.exportBackupJson()
        val restoredPrefs = Prefs(InMemoryPrefsBackend())
        val restoredVm = SettingsViewModel(prefs = restoredPrefs)
        assertTrue(restoredVm.importBackupJson(exportedJson))
        assertEquals("IN", restoredVm.getPlayStoreRegion())
    }

    @Test
    fun filterAndRecordPlayUpdatesAllowsSameVersionNameRollingBuildsAndLogsRegionStats() {
        val installed = listOf(
            AppInstalled(
                name = "Firefox Nightly",
                packageName = "org.mozilla.fenix",
                version = "138.0a1",
                versionCode = 2016000001L
            ),
            AppInstalled(
                name = "District",
                packageName = "com.application.zomato.district",
                version = "2.90.0",
                versionCode = 29000L
            ),
            AppInstalled(
                name = "Up To Date App",
                packageName = "com.example.current",
                version = "1.0.0",
                versionCode = 100L
            ),
            AppInstalled(
                name = "Downgrade Candidate",
                packageName = "com.example.downgrade",
                version = "2.1.0",
                versionCode = 210L
            )
        )
        val details = listOf(
            App(
                packageName = "org.mozilla.fenix",
                displayName = "Firefox Nightly",
                versionName = "138.0a1",
                versionCode = 2016000002L
            ),
            App(
                packageName = "com.application.zomato.district",
                displayName = "District",
                versionName = "2.91.0",
                versionCode = 29100L
            ),
            App(
                packageName = "com.example.current",
                displayName = "Up To Date App",
                versionName = "1.0.0",
                versionCode = 100L
            ),
            App(
                packageName = "com.example.downgrade",
                displayName = "Downgrade Candidate",
                versionName = "2.0.5",
                versionCode = 215L
            )
        )

        val journalMessages = mutableListOf<Pair<String, String>>()
        val summary = filterAndRecordPlayUpdates(
            apps = installed,
            details = details,
            activeLocale = Locale.forLanguageTag("en-IN"),
            regionMode = "manual",
            getInstallFiles = { emptyList() },
            recordJournal = { tag, message -> journalMessages.add(tag to message) }
        )

        assertEquals(listOf("org.mozilla.fenix", "com.application.zomato.district"), summary.updates.map { it.packageName })
        assertEquals(1, summary.sameVersionNameAccepted)
        assertEquals(1, summary.droppedVersionCode)
        assertEquals(1, summary.droppedVersionUpgrade)
        assertEquals(listOf("com.example.downgrade"), summary.droppedPackages)

        assertEquals(1, journalMessages.size)
        val (tag, message) = journalMessages.single()
        assertEquals("Updates", tag)
        assertTrue(message.contains("region=IN(manual)"))
        assertTrue(message.contains("locale=en-IN"))
        assertTrue(message.contains("requested=4"))
        assertTrue(message.contains("responses=4"))
        assertTrue(message.contains("accepted=2"))
        assertTrue(message.contains("sameVersionNameAccepted=1"))
        assertTrue(message.contains("dropped(versionCode=1, versionUpgrade=1)"))
        assertTrue(message.contains("droppedPackages=[com.example.downgrade]"))
    }

    private fun testDeviceProperties(): Properties = NativeDeviceInfoProvider.buildAnonymousProperties(
        supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        sdkInt = 35,
        releaseVersion = "15",
        activeLocale = Locale.US
    )

    private fun testAnonymousSession(locale: Locale): AnonymousSession = AnonymousSession(
        device = DeviceRegistry.parse("native", testDeviceProperties()),
        locale = locale,
        additionalLocales = emptyList(),
        gsfId = "3c9c9a9b9f000001",
        deviceConfigToken = "test-config",
        checkinConsistencyToken = "test-consistency",
        mintedAtMillis = System.currentTimeMillis()
    )

    private class FixedPlaySessions(
        private val session: AnonymousSession
    ) : PlaySessions {
        override suspend fun session() = session
    }

    private class CapturingPlayHttpClient(private val response: HttpResponse) : HttpEngine {
        var headers: Map<String, String> = emptyMap()
        var requestCount = 0

        fun headerValue(name: String): String? =
            headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

        override suspend fun execute(request: PlayRequest): HttpResponse {
            requestCount++
            headers = request.headers
            return response
        }
    }
}
