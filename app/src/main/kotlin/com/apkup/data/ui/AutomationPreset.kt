package com.apkup.data.ui

enum class AutomationPreset {
    MANUAL,
    BALANCED,
    FULL_AUTO,
    CUSTOM
}

enum class SilentInstallMethod {
    STANDARD,
    SHIZUKU,
    ROOT
}

const val FULL_AUTO_WINDOW_START_MINUTES = 22 * 60
const val FULL_AUTO_WINDOW_END_MINUTES = 6 * 60

fun resolveSilentInstallMethod(
    shizukuReady: Boolean,
    rootAvailable: Boolean
): SilentInstallMethod = when {
    shizukuReady -> SilentInstallMethod.SHIZUKU
    rootAvailable -> SilentInstallMethod.ROOT
    else -> SilentInstallMethod.STANDARD
}

fun resolveConfiguredInstallMethod(
    useShizuku: Boolean,
    useRoot: Boolean
): SilentInstallMethod = when {
    useShizuku -> SilentInstallMethod.SHIZUKU
    useRoot -> SilentInstallMethod.ROOT
    else -> SilentInstallMethod.STANDARD
}

fun resolveCurrentInstallMethod(
    useShizuku: Boolean,
    shizukuReady: Boolean,
    useRoot: Boolean,
    rootAvailable: Boolean?
): SilentInstallMethod = resolveConfiguredInstallMethod(
    useShizuku = useShizuku,
    useRoot = useRoot
)

fun detectAutomationPreset(
    bgChecksEnabled: Boolean,
    intervalHours: Int,
    windowEnabled: Boolean,
    windowMode: String,
    windowStartMinutes: Int,
    windowEndMinutes: Int,
    downloadWifiOnly: Boolean,
    bgCheckWifiOnly: Boolean,
    useShizuku: Boolean,
    shizukuReady: Boolean,
    useRoot: Boolean,
    rootAvailable: Boolean?
): AutomationPreset {
    val currentMethod = resolveCurrentInstallMethod(
        useShizuku = useShizuku,
        shizukuReady = shizukuReady,
        useRoot = useRoot,
        rootAvailable = rootAvailable
    )
    if (!bgChecksEnabled &&
        !windowEnabled &&
        !downloadWifiOnly &&
        !bgCheckWifiOnly &&
        currentMethod == SilentInstallMethod.STANDARD
    ) {
        return AutomationPreset.MANUAL
    }

    val preferredSilent = resolveSilentInstallMethod(
        shizukuReady = shizukuReady,
        rootAvailable = rootAvailable ?: useRoot
    )
    if (currentMethod != preferredSilent) {
        return AutomationPreset.CUSTOM
    }

    if (bgChecksEnabled &&
        intervalHours == BackgroundCheckInterval.HOURS_24.hours &&
        !windowEnabled &&
        downloadWifiOnly &&
        bgCheckWifiOnly
    ) {
        return AutomationPreset.BALANCED
    }

    if (bgChecksEnabled &&
        intervalHours == BackgroundCheckInterval.HOURS_12.hours &&
        windowEnabled &&
        windowMode == UpdateWindowMode.ALLOW_ONLY &&
        windowStartMinutes == FULL_AUTO_WINDOW_START_MINUTES &&
        windowEndMinutes == FULL_AUTO_WINDOW_END_MINUTES &&
        !downloadWifiOnly &&
        !bgCheckWifiOnly
    ) {
        return AutomationPreset.FULL_AUTO
    }

    return AutomationPreset.CUSTOM
}
