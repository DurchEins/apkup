package com.apkup

import com.apkup.data.ui.AppUpdate
import com.apkup.data.ui.PlaySource
import com.apkup.data.ui.UpdateCheckResult
import com.apkup.data.ui.UpdatesUiState
import com.apkup.data.ui.toUpdatesUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import com.apkup.repository.UpdateCheckProgressTracker
import com.apkup.repository.visibleCheckedApps
import com.apkup.ui.screen.shouldShowDefaultPullToRefreshIndicator
import com.apkup.data.ui.Screen
import com.apkup.data.ui.updateCheckLoadingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking

class UpdatesUiStateTest {

    private val update = AppUpdate(
        name = "Sample",
        packageName = "example.sample",
        version = "2",
        oldVersion = "1",
        versionCode = 2,
        oldVersionCode = 1,
        source = PlaySource
    )

    @Test
    fun successfulCheckWithUpdatesShowsSuccessAndKeepsUpdates() {
        val state = UpdateCheckResult(listOf(update), 1, 0).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(listOf(update), hasSourceErrors = false), state)
    }

    @Test
    fun partialUpdatesStayVisibleWhileAnotherSourceIsChecking() {
        val state = UpdateCheckResult(
            updates = listOf(update),
            successfulRequests = 1,
            failedRequests = 0,
            isChecking = true
        ).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(listOf(update), hasSourceErrors = false, isChecking = true), state)
    }

    @Test
    fun emptyPartialResultKeepsProgressVisibleUntilEverySourceCompletes() {
        val state = UpdateCheckResult<AppUpdate>(
            updates = emptyList(),
            successfulRequests = 0,
            failedRequests = 1,
            isChecking = true,
            checkedApps = 7,
            totalApps = 20
        ).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(emptyList(), hasSourceErrors = true, isChecking = true, checkedApps = 7, totalApps = 20), state)
    }

    @Test
    fun anInFlightSourceFailureDoesNotEndTheOverallCheck() {
        val state = UpdateCheckResult<AppUpdate>(
            updates = emptyList(),
            successfulRequests = 0,
            failedRequests = 1,
            isChecking = true,
            checkedApps = 0,
            totalApps = 3
        ).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(emptyList(), hasSourceErrors = true, isChecking = true, checkedApps = 0, totalApps = 3), state)
    }

    @Test
    fun finalResultHidesProgressAfterAllSourcesComplete() {
        val state = UpdateCheckResult(listOf(update), 1, 0, isChecking = false).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(listOf(update), hasSourceErrors = false, isChecking = false), state)
    }

    @Test
    fun buttonAndPullRefreshUseTheSameLoadingState() {
        // The button and MainViewModel pull handler both call UpdatesViewModel.beginRefresh().
        val buttonRefreshState = updateCheckLoadingState()
        val pullRefreshState = updateCheckLoadingState()

        assertSame(buttonRefreshState, pullRefreshState)
        assertSame(UpdatesUiState.Loading, buttonRefreshState)
    }

    @Test
    fun updateScreenUsesItsHorizontalIndicatorInsteadOfDefaultPullSpinner() {
        assertEquals(false, shouldShowDefaultPullToRefreshIndicator(Screen.Updates.route))
        assertEquals(true, shouldShowDefaultPullToRefreshIndicator(Screen.Apps.route))
        assertEquals(true, shouldShowDefaultPullToRefreshIndicator(null))
    }

    @Test
    fun checkedAppProgressWaitsForEveryEnabledSourceAndDoesNotDoubleCountBatches() {
        val tracker = UpdateCheckProgressTracker(
            packageNames = listOf("a", "b", "c", "d"),
            sourceNames = listOf("APKMirror", "Google Play")
        )

        assertEquals(0, tracker.markBatchSucceeded("APKMirror", listOf("a", "b")))
        assertEquals(0, tracker.markBatchSucceeded("APKMirror", listOf("b", "c")))
        assertEquals(2, tracker.markBatchSucceeded("Google Play", listOf("a", "b")))
        assertEquals(3, tracker.markBatchSucceeded("Google Play", listOf("c", "d")))
        assertEquals(4, tracker.markBatchSucceeded("APKMirror", listOf("c", "d")))
        assertEquals(4, tracker.checkedApps())
        assertEquals(4, tracker.totalApps)
    }

    @Test
    fun failedOrUnknownBatchDoesNotCountAsChecked() {
        val tracker = UpdateCheckProgressTracker(listOf("a", "b"), listOf("APKMirror", "Google Play"))

        tracker.markBatchSucceeded("APKMirror", listOf("a", "b"))
        tracker.markBatchSucceeded("Google Play", listOf("a", "unknown"))

        assertEquals(1, tracker.checkedApps())
    }

    @Test
    fun earlyFinishedOrFailedSourceDoesNotFreezeRemainingSourceProgress() {
        val tracker = UpdateCheckProgressTracker(
            packageNames = listOf("a", "b", "c", "d"),
            sourceNames = listOf("APKMirror", "Google Play")
        )

        // Google Play fails early (e.g. HTTP 502 during auth) before completing any batch.
        assertEquals(0, tracker.markSourceFinished("Google Play"))

        // Subsequent APKMirror batches must advance checkedApps instead of staying stuck at 0.
        assertEquals(2, tracker.markBatchSucceeded("APKMirror", listOf("a", "b")))
        assertEquals(4, tracker.markBatchSucceeded("APKMirror", listOf("c", "d")))
        assertEquals(4, tracker.markSourceFinished("APKMirror"))
    }

    @Test
    fun parallelSourceBatchesAreCountedOncePerApp() = runBlocking {
        val packages = (1..100).map { "package.$it" }
        val tracker = UpdateCheckProgressTracker(packages, listOf("APKMirror", "Google Play"))

        listOf("APKMirror", "Google Play").map { source ->
            async(Dispatchers.Default) {
                packages.chunked(10).forEach { batch -> tracker.markBatchSucceeded(source, batch) }
                tracker.markBatchSucceeded(source, packages.take(10))
            }
        }.awaitAll()

        assertEquals(100, tracker.checkedApps())
        assertEquals(100, tracker.totalApps)
    }

    @Test
    fun progressCannotReachOneHundredPercentUntilCheckCompletes() {
        assertEquals(0, visibleCheckedApps(1, 1, isChecking = true))
        assertEquals(29, visibleCheckedApps(30, 30, isChecking = true))
        assertEquals(30, visibleCheckedApps(30, 30, isChecking = false))
        assertEquals(null, visibleCheckedApps(0, 0, isChecking = true))
        assertEquals(9, visibleCheckedApps(100, 10, isChecking = true))
    }

    @Test
    fun successfulEmptyCheckIsDifferentFromFailure() {
        val state = UpdateCheckResult<AppUpdate>(emptyList(), 2, 0).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(emptyList(), hasSourceErrors = false), state)
    }

    @Test
    fun partialCheckKeepsResultsAndMarksSourceWarning() {
        val state = UpdateCheckResult(listOf(update), 1, 1).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(listOf(update), hasSourceErrors = true), state)
    }

    @Test
    fun partialCheckWithoutUpdatesDoesNotClaimEverythingIsUpToDate() {
        val state = UpdateCheckResult<AppUpdate>(emptyList(), 1, 1).toUpdatesUiState()

        assertEquals(UpdatesUiState.Success(emptyList(), hasSourceErrors = true), state)
        assertTrue((state as UpdatesUiState.Success).hasSourceErrors)
    }

    @Test
    fun completeFailureShowsError() {
        assertSame(UpdatesUiState.Error, UpdateCheckResult<AppUpdate>(emptyList(), 0, 2).toUpdatesUiState())
    }

    @Test
    fun sourceErrorBannerExplicitlyNamesFailedAndSurvivingSources() {
        val playFailedBanner = com.apkup.ui.screen.formatSourceErrorBanner(
            sourceErrors = mapOf("Google Play" to "authentication: HTTP 502"),
            activeSources = listOf("APKMirror", "Google Play"),
            isGerman = true
        )
        assertEquals(
            "Google Play-Prüfung fehlgeschlagen (Auth-Fehler / HTTP 502). APKMirror-Ergebnisse werden angezeigt.",
            playFailedBanner
        )

        val mirrorFailedBanner = com.apkup.ui.screen.formatSourceErrorBanner(
            sourceErrors = mapOf("APKMirror" to "read timeout"),
            activeSources = listOf("APKMirror", "Google Play"),
            isGerman = true
        )
        assertEquals(
            "APKMirror-Prüfung fehlgeschlagen (Netzwerk-Timeout). Google Play-Ergebnisse werden angezeigt.",
            mirrorFailedBanner
        )
    }

    @Test
    fun refreshWithExistingUpdatesKeepsCardsVisibleInsteadOfEmptyingScreen() {
        val existing = UpdatesUiState.Success(
            updates = listOf(update),
            hasSourceErrors = false,
            isChecking = false,
            checkedApps = 10,
            totalApps = 10
        )

        val refreshingState = updateCheckLoadingState(existing)
        assertTrue(refreshingState is UpdatesUiState.Success)
        val success = refreshingState as UpdatesUiState.Success
        assertEquals(listOf(update), success.updates)
        assertTrue(success.isChecking)
    }

    @Test
    fun mergeRetainedUpdatesDuringCheckPreservesExistingUpdatesUntilCheckFinishes() {
        val cachedFirst = update
        val newlyDiscovered = update.copy(name = "Beta", packageName = "example.beta", id = 99)

        val whileCheckingEmpty = com.apkup.data.ui.mergeRetainedUpdatesDuringCheck(
            incomingUpdates = emptyList(),
            retainedUpdates = listOf(cachedFirst),
            isChecking = true
        )
        assertEquals(listOf(cachedFirst), whileCheckingEmpty)

        val whileCheckingPartial = com.apkup.data.ui.mergeRetainedUpdatesDuringCheck(
            incomingUpdates = listOf(newlyDiscovered),
            retainedUpdates = listOf(cachedFirst),
            isChecking = true
        )
        assertEquals(listOf(newlyDiscovered, cachedFirst), whileCheckingPartial)

        val whenFinished = com.apkup.data.ui.mergeRetainedUpdatesDuringCheck(
            incomingUpdates = listOf(newlyDiscovered),
            retainedUpdates = listOf(cachedFirst),
            isChecking = false
        )
        assertEquals(listOf(newlyDiscovered), whenFinished)
    }

    @Test
    fun resolveWikiUrlForSourceErrorDeepLinksToTroubleshootingSectionByReason() {
        val dnsUrl = com.apkup.ui.screen.resolveWikiUrlForSourceError("IzzyOnDroid", "UnknownHostException: dns lookup failed")
        assertTrue(dnsUrl.endsWith("#dns-resolution-failed"))

        val timeoutUrl = com.apkup.ui.screen.resolveWikiUrlForSourceError("APKMirror", "read timeout")
        assertTrue(timeoutUrl.endsWith("#connection-timeout"))

        val playAuthUrl = com.apkup.ui.screen.resolveWikiUrlForSourceError("Google Play", "authentication: HTTP 429")
        assertTrue(playAuthUrl.endsWith("#play-store-rate-limit"))

        val gitlabAuthUrl = com.apkup.ui.screen.resolveWikiUrlForSourceError("GitLab", "HTTP 401 Unauthorized")
        assertTrue(gitlabAuthUrl.endsWith("#gitlab-auth-error"))

        val serverErrorUrl = com.apkup.ui.screen.resolveWikiUrlForSourceError("IzzyOnDroid", "HTTP 502 Bad Gateway")
        assertTrue(serverErrorUrl.endsWith("#server-errors"))
    }

    @Test
    fun filterAndSortUpdatesSupportsSearchAndSortOrders() {
        val alpha = AppUpdate(
            name = "Zebra App",
            packageName = "org.example.zebra",
            version = "2.0",
            oldVersion = "1.0",
            versionCode = 2,
            oldVersionCode = 1,
            source = PlaySource,
            updatedOn = "10. Nov. 2026"
        )
        val beta = AppUpdate(
            name = "Alpha Reader",
            packageName = "io.github.reader",
            version = "3.0",
            oldVersion = "2.0",
            versionCode = 3,
            oldVersionCode = 2,
            source = com.apkup.data.ui.GitHubSource,
            updatedOn = "2026-11-13T18:00:00Z"
        )
        val gamma = AppUpdate(
            name = "Mid Tool",
            packageName = "org.apkmirror.tool",
            version = "1.5",
            oldVersion = "1.0",
            versionCode = 15,
            oldVersionCode = 10,
            source = com.apkup.data.ui.ApkMirrorSource,
            updatedOn = "Nov 12, 2026"
        )
        val all = listOf(alpha, beta, gamma)

        assertEquals(
            listOf("Alpha Reader", "Mid Tool", "Zebra App"),
            com.apkup.ui.screen.filterAndSortUpdates(all, null, "", com.apkup.ui.screen.UpdatesSortOrder.NAME_ASC).map { it.name }
        )
        assertEquals(
            listOf("Zebra App", "Mid Tool", "Alpha Reader"),
            com.apkup.ui.screen.filterAndSortUpdates(all, null, "", com.apkup.ui.screen.UpdatesSortOrder.NAME_DESC).map { it.name }
        )
        assertEquals(
            listOf("Mid Tool", "Alpha Reader", "Zebra App"),
            com.apkup.ui.screen.filterAndSortUpdates(all, null, "", com.apkup.ui.screen.UpdatesSortOrder.SOURCE).map { it.name }
        )
        assertEquals(
            listOf("Alpha Reader", "Mid Tool", "Zebra App"),
            com.apkup.ui.screen.filterAndSortUpdates(all, null, "", com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE).map { it.name }
        )
        assertEquals(
            listOf("Zebra App"),
            com.apkup.ui.screen.filterAndSortUpdates(all, null, "zebra", com.apkup.ui.screen.UpdatesSortOrder.NAME_ASC).map { it.name }
        )
        assertEquals(
            listOf("Mid Tool"),
            com.apkup.ui.screen.filterAndSortUpdates(all, null, "apkmirror.tool", com.apkup.ui.screen.UpdatesSortOrder.NAME_ASC).map { it.name }
        )
        assertEquals(
            listOf("Zebra App"),
            com.apkup.ui.screen.filterAndSortUpdates(all, PlaySource.name, "", com.apkup.ui.screen.UpdatesSortOrder.NAME_DESC).map { it.name }
        )
        val betaWithPlayAlt = beta.copy(
            alternativeUpdates = listOf(beta.copy(source = PlaySource, updatedOn = "2026-11-11"))
        )
        assertEquals(
            listOf("Zebra App", "Alpha Reader"),
            com.apkup.ui.screen.filterAndSortUpdates(
                listOf(alpha, betaWithPlayAlt, gamma),
                PlaySource.name,
                "",
                com.apkup.ui.screen.UpdatesSortOrder.NAME_DESC
            ).map { it.name }
        )
        assertEquals(
            listOf("Alpha Reader"),
            com.apkup.ui.screen.filterAndSortUpdates(
                listOf(alpha, betaWithPlayAlt, gamma),
                PlaySource.name,
                "alpha",
                com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE
            ).map { it.name }
        )
    }

    @Test
    fun parseReleaseDateMillisSupportsAllElevenFormatsNumericAndInvalidInputs() {
        val expectedInstant = java.time.Instant.parse("2026-11-13T18:30:45Z").toEpochMilli()
        val expectedOffset = java.time.OffsetDateTime.parse("2026-11-13T20:30:45+02:00").toInstant().toEpochMilli()
        val expectedDateTime = java.time.LocalDateTime.of(2026, 11, 13, 18, 30, 45)
            .atZone(java.time.ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        val expectedDate = java.time.LocalDate.of(2026, 11, 13)
            .atStartOfDay(java.time.ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()

        // 1. ISO_INSTANT
        assertEquals(expectedInstant, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13T18:30:45Z"))
        // 2. ISO_OFFSET_DATE_TIME
        assertEquals(expectedOffset, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13T20:30:45+02:00"))
        // 3. ISO_LOCAL_DATE_TIME
        assertEquals(expectedDateTime, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13T18:30:45"))
        // 4. yyyy-MM-dd HH:mm:ss
        assertEquals(expectedDateTime, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13 18:30:45"))
        // 5. ISO_LOCAL_DATE
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13"))
        // 6. MMM d, yyyy (English)
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("Nov 13, 2026"))
        // 7. MMMM d, yyyy (English)
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("November 13, 2026"))
        // 8. d MMM yyyy (English)
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("13 Nov 2026"))
        // 9. d. MMM yyyy (German)
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("13. Nov. 2026"))
        // 10. d. MMMM yyyy (German)
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("13. November 2026"))
        // 11. dd.MM.yyyy (German)
        assertEquals(expectedDate, com.apkup.ui.screen.parseReleaseDateMillis("13.11.2026"))

        // Numeric timestamps (epoch seconds & epoch milliseconds) and surrounding whitespace
        assertEquals(1_763_058_645_000L, com.apkup.ui.screen.parseReleaseDateMillis(" 1763058645 "))
        assertEquals(1_763_058_645_123L, com.apkup.ui.screen.parseReleaseDateMillis("1763058645123"))

        // Invalid inputs: empty, blank, trailing characters, calendar-invalid date, garbage
        assertEquals(0L, com.apkup.ui.screen.parseReleaseDateMillis(""))
        assertEquals(0L, com.apkup.ui.screen.parseReleaseDateMillis("   "))
        assertEquals(0L, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13 extra"))
        assertEquals(0L, com.apkup.ui.screen.parseReleaseDateMillis("2026-11-13T18:30:45Z trailing"))
        assertEquals(0L, com.apkup.ui.screen.parseReleaseDateMillis("2026-02-30"))
        assertEquals(0L, com.apkup.ui.screen.parseReleaseDateMillis("not-a-date"))
    }

    @Test
    fun effectiveReleaseDateMillisFallsBackToAlternativeUpdatesAndSortNameBreaksTies() {
        val expectedNov12 = java.time.LocalDate.of(2026, 11, 12)
            .atStartOfDay(java.time.ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()

        val withCalendarInvalidPrimary = update.copy(
            name = "Fallback App",
            packageName = "org.example.fallback",
            updatedOn = "2026-02-30",
            alternativeUpdates = listOf(
                update.copy(source = com.apkup.data.ui.GitHubSource, updatedOn = "10.11.2026"),
                update.copy(source = com.apkup.data.ui.ApkMirrorSource, updatedOn = "Nov 12, 2026")
            )
        )
        assertEquals(expectedNov12, com.apkup.ui.screen.effectiveReleaseDateMillis(withCalendarInvalidPrimary))

        val tieZulu = update.copy(
            name = "zulu tool",
            packageName = "org.example.zulu",
            updatedOn = "12.11.2026"
        )
        val tieBlankName = update.copy(
            name = "   ",
            packageName = "com.example.alpha",
            updatedOn = "2026-11-12"
        )
        val tieBravo = update.copy(
            name = "  Bravo App ",
            packageName = "org.example.bravo",
            updatedOn = "12 Nov 2026"
        )
        val sorted = com.apkup.ui.screen.filterAndSortUpdates(
            updates = listOf(tieZulu, withCalendarInvalidPrimary, tieBlankName, tieBravo),
            selectedSourceFilter = null,
            searchQuery = "",
            sortOrder = com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE
        )
        assertEquals(
            listOf(
                "org.example.bravo",
                "com.example.alpha",
                "org.example.fallback",
                "org.example.zulu"
            ),
            sorted.map { it.packageName }
        )
    }

    @Test
    fun releaseDateSortRegressionAndBeforeAfterBenchmarkWithManyUpdates() {
        val legacyDateFormatters = listOf(
            java.time.format.DateTimeFormatter.ISO_LOCAL_DATE,
            java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.ENGLISH),
            java.time.format.DateTimeFormatter.ofPattern("MMMM d, yyyy", java.util.Locale.ENGLISH),
            java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH),
            java.time.format.DateTimeFormatter.ofPattern("d. MMM yyyy", java.util.Locale.GERMAN),
            java.time.format.DateTimeFormatter.ofPattern("d. MMMM yyyy", java.util.Locale.GERMAN),
            java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy", java.util.Locale.GERMAN)
        )
        val legacyDateTimeFormatters = listOf(
            java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        )

        fun legacyParseReleaseDateMillis(raw: String): Long {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return 0L
            trimmed.toLongOrNull()?.let { numeric ->
                return if (numeric > 1_000_000_000_000L) numeric else numeric * 1_000L
            }
            runCatching { java.time.Instant.parse(trimmed).toEpochMilli() }.getOrNull()?.let { return it }
            runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }.getOrNull()?.let { return it }
            for (formatter in legacyDateTimeFormatters) {
                runCatching {
                    java.time.LocalDateTime.parse(trimmed, formatter)
                        .atZone(java.time.ZoneOffset.UTC)
                        .toInstant()
                        .toEpochMilli()
                }.getOrNull()?.let { return it }
            }
            for (formatter in legacyDateFormatters) {
                runCatching {
                    java.time.LocalDate.parse(trimmed, formatter)
                        .atStartOfDay(java.time.ZoneOffset.UTC)
                        .toInstant()
                        .toEpochMilli()
                }.getOrNull()?.let { return it }
            }
            return 0L
        }

        fun legacyEffectiveReleaseDateMillis(item: AppUpdate): Long =
            legacyParseReleaseDateMillis(item.updatedOn).takeIf { it > 0L }
                ?: item.alternativeUpdates.maxOfOrNull { legacyParseReleaseDateMillis(it.updatedOn) }
                ?: 0L

        fun legacySortByReleaseDate(items: List<AppUpdate>): List<AppUpdate> =
            items.sortedWith(
                compareByDescending<AppUpdate> { legacyEffectiveReleaseDateMillis(it) }
                    .thenBy { it.name.trim().ifEmpty { it.packageName }.lowercase() }
            )

        val sampleDates = listOf(
            "10.11.2026",
            "13. November 2026",
            "11. Nov. 2026",
            "12 Nov 2026",
            "November 14, 2026",
            "Nov 15, 2026",
            "2026-11-16",
            "2026-11-17 12:00:00",
            "2026-11-18T08:15:00",
            "2026-11-19T10:00:00+01:00",
            "2026-11-20T09:00:00Z",
            "1763058645",
            "invalid date",
            "2026-11-13 extra",
            "2026-02-30"
        )
        val updates = (0 until 80).map { index ->
            val primaryDate = sampleDates[index % sampleDates.size]
            val alts = if (index % 5 == 0) {
                listOf(
                    update.copy(
                        source = com.apkup.data.ui.GitHubSource,
                        updatedOn = sampleDates[(index + 3) % sampleDates.size]
                    )
                )
            } else {
                emptyList()
            }
            AppUpdate(
                name = if (index % 11 == 0) "" else "App ${(80 - index).toString().padStart(2, '0')}",
                packageName = "org.example.app${index.toString().padStart(3, '0')}",
                version = "2.$index",
                oldVersion = "1.$index",
                versionCode = 200L + index,
                oldVersionCode = 100L + index,
                source = PlaySource,
                updatedOn = primaryDate,
                alternativeUpdates = alts
            )
        }

        val expectedOrder = legacySortByReleaseDate(updates)
        val actualOrder = com.apkup.ui.screen.filterAndSortUpdates(
            updates = updates,
            selectedSourceFilter = null,
            searchQuery = "",
            sortOrder = com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE
        )
        assertEquals(expectedOrder.map { it.packageName }, actualOrder.map { it.packageName })

        // Verify stability across repeated runs
        val repeatedOrder = com.apkup.ui.screen.filterAndSortUpdates(
            updates = updates,
            selectedSourceFilter = null,
            searchQuery = "",
            sortOrder = com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE
        )
        assertEquals(actualOrder.map { it.packageName }, repeatedOrder.map { it.packageName })

        // Warm-up JVM JIT before timing
        repeat(10) {
            legacySortByReleaseDate(updates)
            com.apkup.ui.screen.filterAndSortUpdates(
                updates = updates,
                selectedSourceFilter = null,
                searchQuery = "",
                sortOrder = com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE
            )
        }

        val iterations = 100
        val legacyStartNanos = System.nanoTime()
        repeat(iterations) {
            legacySortByReleaseDate(updates)
        }
        val legacyElapsedNanos = System.nanoTime() - legacyStartNanos

        val optimizedStartNanos = System.nanoTime()
        repeat(iterations) {
            com.apkup.ui.screen.filterAndSortUpdates(
                updates = updates,
                selectedSourceFilter = null,
                searchQuery = "",
                sortOrder = com.apkup.ui.screen.UpdatesSortOrder.RELEASE_DATE
            )
        }
        val optimizedElapsedNanos = System.nanoTime() - optimizedStartNanos

        println(
            "RELEASE_DATE sort benchmark (${updates.size} updates x $iterations iterations): " +
                "before=${legacyElapsedNanos / 1_000_000.0}ms, " +
                "after=${optimizedElapsedNanos / 1_000_000.0}ms, " +
                "speedup=${"%.2f".format(legacyElapsedNanos.toDouble() / optimizedElapsedNanos.coerceAtLeast(1L))}x"
        )
        assertTrue(
            "Expected optimized sort (${optimizedElapsedNanos}ns) to be faster than legacy (${legacyElapsedNanos}ns)",
            optimizedElapsedNanos < legacyElapsedNanos
        )
    }

    @Test
    fun `filterAndSortInstalledApps supports search quick filter and all sort orders`() {
        val playNew = com.apkup.data.ui.AppInstalled(
            name = "Alpha Notes",
            packageName = "com.example.alpha",
            version = "2.0",
            versionCode = 20,
            lastUpdateTime = 3_000L,
            installerPackageName = "com.android.vending"
        )
        val sideloadOld = com.apkup.data.ui.AppInstalled(
            name = "Zebra Utility",
            packageName = "org.example.zebra",
            version = "1.0",
            versionCode = 10,
            lastUpdateTime = 1_000L,
            installerPackageName = "com.apkup"
        )
        val fdroidMid = com.apkup.data.ui.AppInstalled(
            name = "Beta Reader",
            packageName = "org.fdroid.beta",
            version = "1.5",
            versionCode = 15,
            lastUpdateTime = 2_000L,
            installerPackageName = "org.fdroid.fdroid"
        )
        val apps = listOf(sideloadOld, playNew, fdroidMid)

        assertEquals(
            listOf("Alpha Notes", "Beta Reader", "Zebra Utility"),
            com.apkup.data.ui.filterAndSortInstalledApps(
                apps, "", com.apkup.data.ui.AppsQuickFilter.ALL, com.apkup.data.ui.AppsSortOrder.NAME_ASC
            ).map { it.name }
        )
        assertEquals(
            listOf("Zebra Utility", "Beta Reader", "Alpha Notes"),
            com.apkup.data.ui.filterAndSortInstalledApps(
                apps, "", com.apkup.data.ui.AppsQuickFilter.ALL, com.apkup.data.ui.AppsSortOrder.NAME_DESC
            ).map { it.name }
        )
        assertEquals(
            listOf("Alpha Notes", "Beta Reader", "Zebra Utility"),
            com.apkup.data.ui.filterAndSortInstalledApps(
                apps, "", com.apkup.data.ui.AppsQuickFilter.ALL, com.apkup.data.ui.AppsSortOrder.SOURCE
            ).map { it.name }
        )
        assertEquals(
            listOf("Alpha Notes", "Beta Reader", "Zebra Utility"),
            com.apkup.data.ui.filterAndSortInstalledApps(
                apps, "", com.apkup.data.ui.AppsQuickFilter.ALL, com.apkup.data.ui.AppsSortOrder.LAST_UPDATED
            ).map { it.name }
        )
        assertEquals(
            listOf("Beta Reader"),
            com.apkup.data.ui.filterAndSortInstalledApps(
                apps, "fdroid.beta", com.apkup.data.ui.AppsQuickFilter.ALL, com.apkup.data.ui.AppsSortOrder.NAME_DESC
            ).map { it.name }
        )
    }

    @Test
    fun `source error banner excludes failed F-Droid repos from surviving sources`() {
        val bannerDe = com.apkup.ui.screen.formatSourceErrorBanner(
            sourceErrors = mapOf("F-Droid / IzzyOnDroid" to "Network error"),
            activeSources = listOf("APKMirror", "Google Play", "IzzyOnDroid", "NewPipe Repo", "My Custom Repo", "GitHub"),
            isGerman = true,
            fdroidRepoNames = setOf("IzzyOnDroid", "NewPipe Repo", "My Custom Repo")
        )
        assertTrue(bannerDe.contains("F-Droid / IzzyOnDroid-Prüfung fehlgeschlagen"))
        assertTrue(bannerDe.contains("APKMirror & Google Play & GitHub-Ergebnisse werden angezeigt."))
        assertTrue(!bannerDe.contains("IzzyOnDroid-Ergebnisse"))
        assertTrue(!bannerDe.contains("NewPipe Repo"))
        assertTrue(!bannerDe.contains("My Custom Repo"))

        val partialEmpty = com.apkup.ui.screen.formatPartialEmptyMessage(
            sourceErrors = mapOf("F-Droid / IzzyOnDroid" to "Network error"),
            activeSources = listOf("IzzyOnDroid", "F-Droid"),
            isGerman = true
        )
        assertTrue(partialEmpty.contains("Keine erreichbare Quelle hat Updates gemeldet."))
    }
}
