package com.apkup.data.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class AutomationPresetTest {

    @Test
    fun `resolveSilentInstallMethod prioritizes Shizuku over Root and falls back to Standard`() {
        assertEquals(SilentInstallMethod.SHIZUKU, resolveSilentInstallMethod(shizukuReady = true, rootAvailable = true))
        assertEquals(SilentInstallMethod.SHIZUKU, resolveSilentInstallMethod(shizukuReady = true, rootAvailable = false))
        assertEquals(SilentInstallMethod.ROOT, resolveSilentInstallMethod(shizukuReady = false, rootAvailable = true))
        assertEquals(SilentInstallMethod.STANDARD, resolveSilentInstallMethod(shizukuReady = false, rootAvailable = false))
    }

    @Test
    fun `detectAutomationPreset recognizes MANUAL with cellular allowed and no silent installer`() {
        val detected = detectAutomationPreset(
            bgChecksEnabled = false,
            intervalHours = 24,
            windowEnabled = false,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = false,
            bgCheckWifiOnly = false,
            useShizuku = false,
            shizukuReady = false,
            useRoot = false,
            rootAvailable = false
        )
        assertEquals(AutomationPreset.MANUAL, detected)
    }

    @Test
    fun `detectAutomationPreset recognizes BALANCED across Shizuku, Root, and Standard fallback`() {
        val shizukuBalanced = detectAutomationPreset(
            bgChecksEnabled = true,
            intervalHours = 24,
            windowEnabled = false,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = true,
            bgCheckWifiOnly = true,
            useShizuku = true,
            shizukuReady = true,
            useRoot = false,
            rootAvailable = false
        )
        assertEquals(AutomationPreset.BALANCED, shizukuBalanced)

        val rootBalanced = detectAutomationPreset(
            bgChecksEnabled = true,
            intervalHours = 24,
            windowEnabled = false,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = true,
            bgCheckWifiOnly = true,
            useShizuku = false,
            shizukuReady = false,
            useRoot = true,
            rootAvailable = true
        )
        assertEquals(AutomationPreset.BALANCED, rootBalanced)

        val fallbackBalanced = detectAutomationPreset(
            bgChecksEnabled = true,
            intervalHours = 24,
            windowEnabled = false,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = true,
            bgCheckWifiOnly = true,
            useShizuku = false,
            shizukuReady = false,
            useRoot = false,
            rootAvailable = false
        )
        assertEquals(AutomationPreset.BALANCED, fallbackBalanced)
    }

    @Test
    fun `detectAutomationPreset recognizes FULL_AUTO with cellular enabled and night window 22 to 06`() {
        val detected = detectAutomationPreset(
            bgChecksEnabled = true,
            intervalHours = 12,
            windowEnabled = true,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = false,
            bgCheckWifiOnly = false,
            useShizuku = false,
            shizukuReady = false,
            useRoot = true,
            rootAvailable = null
        )
        assertEquals(AutomationPreset.FULL_AUTO, detected)
    }

    @Test
    fun `detectAutomationPreset returns CUSTOM when a preset parameter is edited manually`() {
        val editedWifi = detectAutomationPreset(
            bgChecksEnabled = true,
            intervalHours = 24,
            windowEnabled = false,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = false,
            bgCheckWifiOnly = true,
            useShizuku = true,
            shizukuReady = true,
            useRoot = false,
            rootAvailable = false
        )
        assertEquals(AutomationPreset.CUSTOM, editedWifi)

        val switchedToRootWhileShizukuReady = detectAutomationPreset(
            bgChecksEnabled = true,
            intervalHours = 12,
            windowEnabled = true,
            windowMode = UpdateWindowMode.ALLOW_ONLY,
            windowStartMinutes = FULL_AUTO_WINDOW_START_MINUTES,
            windowEndMinutes = FULL_AUTO_WINDOW_END_MINUTES,
            downloadWifiOnly = false,
            bgCheckWifiOnly = false,
            useShizuku = false,
            shizukuReady = true,
            useRoot = true,
            rootAvailable = true
        )
        assertEquals(AutomationPreset.CUSTOM, switchedToRootWhileShizukuReady)
    }
}
