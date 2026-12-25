package com.apkup.viewmodel

import android.content.Context
import android.content.ContextWrapper
import androidx.lifecycle.viewModelScope
import com.apkup.data.ui.AppInstalled
import com.apkup.data.ui.AppSourceGroup
import com.apkup.data.ui.AppSourceSubFilter
import com.apkup.data.ui.AppStatusFilter
import com.apkup.data.ui.AppsQuickFilter
import com.apkup.data.ui.AppsSortOrder
import com.apkup.data.ui.BulkIgnoreAction
import com.apkup.data.ui.resolveBulkIgnoreAction
import com.apkup.prefs.InMemoryPrefsBackend
import com.apkup.prefs.Prefs
import com.apkup.repository.AppsRepository
import com.apkup.util.Badger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppsViewModelFilterAndShareTest {

    private val mainDispatcher = UnconfinedTestDispatcher()
    private val createdViewModels = mutableListOf<AppsViewModel>()

    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        runBlocking {
            createdViewModels.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() }
        }
        createdViewModels.clear()
        Dispatchers.resetMain()
    }

    private fun createViewModel(
        prefs: Prefs = Prefs(InMemoryPrefsBackend()),
        appsLoader: (suspend (Boolean) -> Result<List<AppInstalled>>)? = null
    ): AppsViewModel {
        val repo = AppsRepository(
            context = StubContext(),
            prefs = prefs,
            installedPackagesProvider = { emptyList() },
            launchablePackagesProvider = { emptySet() }
        )
        return AppsViewModel(
            repository = repo,
            prefs = prefs,
            badger = Badger(),
            repoMappingManager = null,
            appsLoader = appsLoader
        ).also { createdViewModels.add(it) }
    }

    private fun app(
        name: String,
        packageName: String,
        isSystemApp: Boolean = false,
        lastUpdateTime: Long = 0L,
        installerPackageName: String = ""
    ) = AppInstalled(
        name = name,
        packageName = packageName,
        version = "1.0.0",
        versionCode = 1L,
        isSystemApp = isSystemApp,
        lastUpdateTime = lastUpdateTime,
        installerPackageName = installerPackageName
    )

    @Test
    fun `toggleSourceSubFilter adds, accumulates, and removes sub-filters`() {
        val vm = createViewModel()
        assertTrue(vm.filterState().value.selectedSources.isEmpty())

        vm.toggleSourceSubFilter(AppSourceSubFilter.GITHUB)
        assertEquals(setOf(AppSourceSubFilter.GITHUB), vm.filterState().value.selectedSources)

        vm.toggleSourceSubFilter(AppSourceSubFilter.FDROID_OFFICIAL)
        assertEquals(
            setOf(AppSourceSubFilter.GITHUB, AppSourceSubFilter.FDROID_OFFICIAL),
            vm.filterState().value.selectedSources
        )

        vm.toggleSourceSubFilter(AppSourceSubFilter.GITHUB)
        assertEquals(setOf(AppSourceSubFilter.FDROID_OFFICIAL), vm.filterState().value.selectedSources)
    }

    @Test
    fun `toggleSourceGroup handles empty, partial, full selection and preserves other groups`() {
        val vm = createViewModel()
        val availableSubs = listOf(
            AppSourceSubFilter.GITHUB,
            AppSourceSubFilter.GITLAB,
            AppSourceSubFilter.CODEBERG,
            AppSourceSubFilter.FDROID_OFFICIAL,
            AppSourceSubFilter.IZZY_ON_DROID
        )

        // No matching subs for PLAY_STORE -> no-op
        vm.toggleSourceGroup(AppSourceGroup.PLAY_STORE, availableSubs)
        assertTrue(vm.filterState().value.selectedSources.isEmpty())

        // Pre-select one from FDROID and one from GIT (partial GIT selection)
        vm.toggleSourceSubFilter(AppSourceSubFilter.FDROID_OFFICIAL)
        vm.toggleSourceSubFilter(AppSourceSubFilter.GITHUB)

        // Toggling GIT while partially selected selects all GIT subs and preserves FDROID
        vm.toggleSourceGroup(AppSourceGroup.GIT, availableSubs)
        assertEquals(
            setOf(
                AppSourceSubFilter.FDROID_OFFICIAL,
                AppSourceSubFilter.GITHUB,
                AppSourceSubFilter.GITLAB,
                AppSourceSubFilter.CODEBERG
            ),
            vm.filterState().value.selectedSources
        )

        // Toggling GIT while fully selected removes all GIT subs and keeps FDROID
        vm.toggleSourceGroup(AppSourceGroup.GIT, availableSubs)
        assertEquals(
            setOf(AppSourceSubFilter.FDROID_OFFICIAL),
            vm.filterState().value.selectedSources
        )
    }

    @Test
    fun `toggleStatusFilter and clear helpers update filter and quickFilter state independently`() {
        val vm = createViewModel()

        vm.toggleSourceSubFilter(AppSourceSubFilter.PLAY_STORE)
        vm.toggleStatusFilter(AppStatusFilter.WATCHED)
        vm.toggleStatusFilter(AppStatusFilter.IGNORED)
        vm.setQuickFilter(AppsQuickFilter.IGNORED_ONLY)

        assertEquals(setOf(AppStatusFilter.WATCHED, AppStatusFilter.IGNORED), vm.filterState().value.selectedFlags)

        // Toggle off single status flag
        vm.toggleStatusFilter(AppStatusFilter.WATCHED)
        assertEquals(setOf(AppStatusFilter.IGNORED), vm.filterState().value.selectedFlags)

        // clearSourceFilters clears only sources
        vm.clearSourceFilters()
        assertTrue(vm.filterState().value.selectedSources.isEmpty())
        assertEquals(setOf(AppStatusFilter.IGNORED), vm.filterState().value.selectedFlags)
        assertEquals(AppsQuickFilter.IGNORED_ONLY, vm.quickFilter().value)

        // Re-add source and clearStatusFilters -> clears only status flags
        vm.toggleSourceSubFilter(AppSourceSubFilter.APKMIRROR)
        vm.clearStatusFilters()
        assertEquals(setOf(AppSourceSubFilter.APKMIRROR), vm.filterState().value.selectedSources)
        assertTrue(vm.filterState().value.selectedFlags.isEmpty())
        assertEquals(AppsQuickFilter.IGNORED_ONLY, vm.quickFilter().value)

        // clearFilters resets everything including quickFilter
        vm.toggleStatusFilter(AppStatusFilter.RECENTLY_UPDATED)
        vm.clearFilters()
        assertTrue(vm.filterState().value.isEmpty)
        assertEquals(AppsQuickFilter.ALL, vm.quickFilter().value)
    }

    @Test
    fun `loadAppsForShare passes includeSystem correctly and filters by ShareAppsScope`() = runBlocking {
        val recordedIncludeSystem = mutableListOf<Boolean>()
        val sampleApps = listOf(
            app(name = "Bravo", packageName = "com.example.bravo", isSystemApp = false, lastUpdateTime = 200L),
            app(name = "Alpha", packageName = "com.example.alpha", isSystemApp = false, lastUpdateTime = 300L),
            app(name = "SysSettings", packageName = "com.android.settings", isSystemApp = true, lastUpdateTime = 100L)
        )
        val vm = createViewModel(
            appsLoader = { includeSystem ->
                recordedIncludeSystem.add(includeSystem)
                Result.success(sampleApps)
            }
        )

        val userOnly = vm.loadAppsForShare(AppsViewModel.ShareAppsScope.USER, AppsSortOrder.NAME_ASC)
        assertEquals(listOf("Alpha", "Bravo"), userOnly.map { it.name })

        val systemOnly = vm.loadAppsForShare(AppsViewModel.ShareAppsScope.SYSTEM, AppsSortOrder.NAME_ASC)
        assertEquals(listOf("SysSettings"), systemOnly.map { it.name })

        val allApps = vm.loadAppsForShare(AppsViewModel.ShareAppsScope.ALL, AppsSortOrder.NAME_ASC)
        assertEquals(listOf("Alpha", "Bravo", "SysSettings"), allApps.map { it.name })

        assertEquals(listOf(false, true, true), recordedIncludeSystem)
    }

    @Test
    fun `loadAppsForShare applies sort orders and falls back to empty list on repository error`() = runBlocking {
        val sampleApps = listOf(
            app(
                name = "Zeta",
                packageName = "com.example.zeta",
                lastUpdateTime = 500L,
                installerPackageName = "com.android.vending"
            ),
            app(
                name = "Alpha",
                packageName = "com.example.alpha",
                lastUpdateTime = 100L,
                installerPackageName = "org.fdroid.fdroid"
            ),
            app(
                name = "Mid",
                packageName = "com.example.mid",
                lastUpdateTime = 300L,
                installerPackageName = ""
            )
        )
        val vm = createViewModel(appsLoader = { Result.success(sampleApps) })

        val nameDesc = vm.loadAppsForShare(AppsViewModel.ShareAppsScope.USER, AppsSortOrder.NAME_DESC)
        assertEquals(listOf("Zeta", "Mid", "Alpha"), nameDesc.map { it.name })

        val lastUpdated = vm.loadAppsForShare(AppsViewModel.ShareAppsScope.USER, AppsSortOrder.LAST_UPDATED)
        assertEquals(listOf("Zeta", "Mid", "Alpha"), lastUpdated.map { it.name })

        val bySource = vm.loadAppsForShare(AppsViewModel.ShareAppsScope.USER, AppsSortOrder.SOURCE)
        assertEquals(listOf("Zeta", "Alpha", "Mid"), bySource.map { it.name })

        val failingVm = createViewModel(appsLoader = { Result.failure(IllegalStateException("PM error")) })
        val fallback = failingVm.loadAppsForShare(AppsViewModel.ShareAppsScope.ALL, AppsSortOrder.NAME_ASC)
        assertTrue(fallback.isEmpty())
    }

    @Test
    fun `resolveBulkIgnoreAction prioritizes IGNORE for active or mixed selections and UNIGNORE when all are ignored`() {
        val activeApp = app(name = "Active", packageName = "com.example.active").copy(ignored = false)
        val ignoredApp = app(name = "Ignored", packageName = "com.example.ignored").copy(ignored = true)
        val secondIgnored = app(name = "Ignored 2", packageName = "com.example.ignored2").copy(ignored = true)

        assertEquals(BulkIgnoreAction.IGNORE, resolveBulkIgnoreAction(emptyList()))
        assertEquals(BulkIgnoreAction.IGNORE, resolveBulkIgnoreAction(listOf(activeApp)))
        assertEquals(BulkIgnoreAction.IGNORE, resolveBulkIgnoreAction(listOf(activeApp, ignoredApp)))
        assertEquals(BulkIgnoreAction.UNIGNORE, resolveBulkIgnoreAction(listOf(ignoredApp)))
        assertEquals(BulkIgnoreAction.UNIGNORE, resolveBulkIgnoreAction(listOf(ignoredApp, secondIgnored)))
    }

    @Test
    fun `setAppsIgnored atomically ignores and unignores multiple packages via Prefs`() = runBlocking {
        val prefs = Prefs(InMemoryPrefsBackend())
        val vm = createViewModel(prefs = prefs)

        // Bulk ignore multiple apps including duplicates and blanks
        val ignoreJob = vm.setAppsIgnored(
            listOf("com.example.one", "com.example.two", "com.example.one", "  "),
            ignored = true
        )
        ignoreJob.join()
        assertEquals(listOf("com.example.one", "com.example.two"), prefs.ignoredApps.get())

        // Mixed selection bulk ignore keeps existing ignored apps without duplicating
        val mixedIgnoreJob = vm.setAppsIgnored(
            listOf("com.example.two", "com.example.three"),
            ignored = true
        )
        mixedIgnoreJob.join()
        assertEquals(
            listOf("com.example.one", "com.example.two", "com.example.three"),
            prefs.ignoredApps.get()
        )

        // Bulk unignore removes only targeted packages
        val unignoreJob = vm.setAppsIgnored(
            listOf("com.example.one", "com.example.three"),
            ignored = false
        )
        unignoreJob.join()
        assertEquals(listOf("com.example.two"), prefs.ignoredApps.get())
    }
}
