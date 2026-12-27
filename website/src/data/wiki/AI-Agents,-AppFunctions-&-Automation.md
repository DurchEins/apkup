# Automation & AI Assistants

← Back to [Wiki Home](Home) · Background Installs: [Shizuku & Background Installation](Shizuku-&-Background-Installation)

ApkUp provides strictly local, opt-in interfaces for **external automation apps** (**Tasker**, **MacroDroid**, **Automate**, **Home Assistant Companion**), **launcher shortcuts & `apkup://` deep links**, and **Android 16+ AI assistants (AndroidX AppFunctions)**.

> 🔒 **Strict Opt-In & Local-Only Guarantee:** Everything stays completely disabled by default until you turn it on under **Setup ➔ Advanced Settings ➔ Automation & AI Assistants**. All actions run strictly on your device with zero cloud endpoints, and restoring a backup always resets every toggle back to **Off**.

---

## 📑 Table of Contents
1. [Independent Opt-In Model](#1-independent-opt-in-model)
2. [Tasker, MacroDroid, Automate & Home Assistant (Broadcast Automation)](#2-tasker-macrodroid-automate--home-assistant-broadcast-automation)
3. [Static Launcher Shortcuts & `apkup://` Deep Links](#3-static-launcher-shortcuts--apkup-deep-links)
4. [AI Assistants (Android 16+ AppFunctions)](#4-ai-assistants-android-16-appfunctions)
   - [What Works & What Does Not Work Yet (and Why)](#what-works--what-does-not-work-yet-and-why)
   - [Available AppFunctions](#available-appfunctions)
5. [ADB Verification Commands (Developers & Power Users)](#5-adb-verification-commands-developers--power-users)

---

## 1. Independent Opt-In Model

Open **Setup ➔ Advanced Settings ➔ Automation & AI Assistants** to configure two **completely independent** entry points plus three shared action permissions:

| Setting | Default | What it unlocks |
| :--- | :---: | :--- |
| **Allow external broadcast automation** | **Off** | Enables `ApkUpAutomationReceiver` at runtime via `PackageManager` for Tasker, MacroDroid, Automate, and Home Assistant. **Works completely independently** — you do not need to enable AI assistants. |
| **Enable AI assistant service** *(Android 16+)* | **Off** | Enables `ApkUpAppFunctionService` at runtime and unlocks `apkup://` deep-link automation. |
| **Read status & check updates** | **Off** | Allows reading cached status/updates, installed app versions, and sanitized failure logs, as well as starting a live update check (`CHECK_UPDATES`, `GET_STATUS`, `checkForUpdates`, `apkup://updates/check`). |
| **Open ApkUp screens** | **Off** | Allows assistants to prepare a verified shortcut (`PendingIntent`) straight to Updates, Apps, Watched apps, or Setup. |
| **Queue update installs on command** | **Off** | Allows trusted automation rules or assistants to queue pending updates (`INSTALL_UPDATE`, `INSTALL_ALL_UPDATES`, `requestUpdateInstall`). |

* **Fail-Closed & Backup Safe:** Turning either main toggle **Off** immediately disables its Android manifest component at runtime. Importing a settings backup always resets all automation and AI toggles to **Off** so imported configs can never silently grant external access.
* **Full Security Verification Still Enforced:** Every update triggered via broadcast or AppFunctions still passes ApkUp's full SHA-256 checksum check, APK signing certificate verification, and downgrade protection. Silent background installs continue to require your configured Shizuku or Root setup.

---

## 2. Tasker, MacroDroid, Automate & Home Assistant (Broadcast Automation)

External automation apps send **explicit broadcasts** targeting component `com.apkup/.automation.ApkUpAutomationReceiver` (or `com.apkup.debug/.automation.ApkUpAutomationReceiver` on debug builds).

### Required Android Runtime Permission
* **Production build (`com.apkup`):** `com.apkup.permission.AUTOMATION`
* **Debug build (`com.apkup.debug`):** `com.apkup.debug.permission.AUTOMATION`

Android does not grant this `dangerous` permission automatically on install. Calling apps must either request it at runtime or receive it via ADB:

```bash
adb shell pm grant <automation.app.package> com.apkup.permission.AUTOMATION
```

> 💡 **Quick Copy:** Under **Setup ➔ Advanced Settings ➔ Automation & AI Assistants**, tap the permission box to copy the exact permission string for your build straight to your clipboard.

### Supported Explicit Broadcast Actions

| Action Constant | Extra Parameters | Required Opt-In | Behavior |
| :--- | :--- | :--- | :--- |
| `com.apkup.action.CHECK_UPDATES` | — | Broadcast Automation + Read/Check | Schedules an immediate background update check via `UpdatesWorker.launchImmediate`. |
| `com.apkup.action.GET_STATUS` | — | Broadcast Automation + Read/Check | Reads the latest cached pending installable update count and epoch timestamp. |
| `com.apkup.action.INSTALL_UPDATE` | `package_name` *(String, required)* | Broadcast Automation + Install on Command | Validates package syntax and enqueues `AutomationInstallWorker` for that app. |
| `com.apkup.action.INSTALL_ALL_UPDATES` | — | Broadcast Automation + Install on Command | Enqueues unique `ShizukuAutoUpdateWorker` (with `forceImmediate = true`) to update pending apps. |

### Ordered Broadcast Response (`setResult`)
When sent as an **ordered broadcast**, `ApkUpAutomationReceiver` returns:
* **Result Data (`String` JSON):** e.g. `{"status":"ok","message":"...","pending_updates_count":3,"last_check_epoch_millis":1797290000000}`
* **Result Extras (`Bundle`):** `status`, `message`, `pending_updates_count` (`GET_STATUS`), `last_check_epoch_millis` (`GET_STATUS`)
* **Result Codes:** `0` (`RESULT_OK`), `1` (`RESULT_DENIED`), `2` (`RESULT_INVALID_ARGUMENT`), `3` (`RESULT_UNSUPPORTED_ACTION`), `4` (`RESULT_PERMISSION_REQUIRED`), `5` (`RESULT_INSTALLER_NOT_READY`)

---

## 3. Static Launcher Shortcuts & `apkup://` Deep Links

Long-pressing the **ApkUp** icon on your launcher always provides quick one-tap shortcuts (no opt-in required):

| Shortcut ID | Label | Deep Link URI |
| :--- | :--- | :--- |
| `check_updates` | *Check updates* | `apkup://updates/check` |
| `open_updates` | *Updates* | `apkup://updates` |
| `open_apps` | *Apps* | `apkup://apps` |
| `open_watchlist` | *Watched* | `apkup://watchlist` |

External `apkup://` deep links (`updates`, `updates/check`, `apps`, `apps?package=<packageName>`, `watchlist`, `settings`) are strictly validated by `DeepLinkParser` (blocking path traversal, ports, embedded credentials, and malformed package IDs) and require the matching opt-in toggle to be enabled.

---

## 4. AI Assistants (Android 16+ AppFunctions)

### What Works & What Does Not Work Yet (and Why)

| Area | Current Status | Details |
| :--- | :---: | :--- |
| **ApkUp's AppFunctions service (Android 16+)** | ✅ **Works** | All 6 typed functions are registered cleanly and verified end-to-end on Android 16/17 via `adb shell cmd app_function`. |
| **Opening ApkUp via voice / assistant** | ✅ **Works** | Standard launcher intents ("Open ApkUp") work in Gemini and third-party assistants. |
| **Calling ApkUp actions from Google Gemini** | ⏳ **Blocked by Android / Google** | Android's `SystemAppFunctionAllowlistReader` currently restricts Gemini (`com.google.android.googlequicksearchbox`) with `requirePreinstalledCheck=true` alongside Gemini's server-side planner allowlist. Because ApkUp is sideloaded (not preinstalled or distributed via Google Play), Gemini cannot invoke ApkUp's AppFunctions yet. |
| **Calling ApkUp actions from third-party AI apps (e.g. Muse AI)** | ⏳ **Blocked by Android** | Android only permits system-allowlisted callers to execute AppFunctions. Third-party assistant apps are not on the system allowlist, so Android blocks them from discovering or running AppFunctions in other apps. |

**Why keep the toggle in ApkUp?**
ApkUp is already 100% ready for Android's official AppFunctions standard. As soon as Google opens AppFunctions access for third-party / sideloaded apps or additional assistants, you can enable it without waiting for an app update. In the meantime, **Broadcast Automation (Section 2)** works reliably today on every Android version supported by ApkUp.

### Available AppFunctions

On Android 16 (API 36) and newer, `ApkUpAppFunctionService` exposes six typed functions backed by `AgentAutomationPolicy`:

| Function | Required Opt-In | Purpose |
| :--- | :--- | :--- |
| `getPendingUpdates(limit = 0)` | AI Service + Read/Check | Reads cached pending updates (`default 25`, clamped `1..100`). |
| `checkForUpdates(limit = 0)` | AI Service + Read/Check | Runs a live update check across enabled sources and returns discovered updates. |
| `getInstalledAppsStatus(query = null, includeSystemApps = false, limit = 0)` | AI Service + Read/Check | Lists tracked apps with versions, version codes, and preserved install origins. |
| `getLastUpdateFailures(limit = 0)` | AI Service + Read/Check | Returns recent sanitized update/install failure summaries (`default 10`, clamped `1..50`). |
| `openAppScreen(destination, packageName = null)` | AI Service + Open Screens | Returns a verified immutable `PendingIntent` to `updates`, `apps`, `settings`, or `watchlist`. |
| `requestUpdateInstall(packageName)` | AI Service + Install on Command | Queues download, integrity verification, and installation for a cached update. Browser-only APKMirror updates report `requiresUserConfirmation = true` instead of failing silently. |

---

## 5. ADB Verification Commands (Developers & Power Users)

### Test Broadcast Automation
```bash
# 1. Read cached update status (Debug build example)
adb shell am broadcast \
  -a com.apkup.action.GET_STATUS \
  -n com.apkup.debug/com.apkup.automation.ApkUpAutomationReceiver

# 2. Trigger an update check (Release build example)
adb shell am broadcast \
  -a com.apkup.action.CHECK_UPDATES \
  -n com.apkup/com.apkup.automation.ApkUpAutomationReceiver

# 3. Queue a specific app update by package ID
adb shell am broadcast \
  -a com.apkup.action.INSTALL_UPDATE \
  --es package_name org.mozilla.firefox \
  -n com.apkup/com.apkup.automation.ApkUpAutomationReceiver
```

### Test Android 16+ AppFunctions directly via ADB
```bash
# 1. List registered AppFunctions (requires AI assistant service enabled in ApkUp)
adb shell cmd app_function list-app-functions --package com.apkup

# 2. Execute getPendingUpdates directly
adb shell cmd app_function execute-app-function \
  --package com.apkup \
  --function 'com.apkup.appfunctions.ApkUpAppFunctionService#getPendingUpdates' \
  --parameters '{"limit":5}'

# 3. Execute openAppScreen directly
adb shell cmd app_function execute-app-function \
  --package com.apkup \
  --function 'com.apkup.appfunctions.ApkUpAppFunctionService#openAppScreen' \
  --parameters '{"destination":"watchlist"}'
```
