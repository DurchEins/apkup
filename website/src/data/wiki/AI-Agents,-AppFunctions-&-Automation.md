# AI Agents, AppFunctions & External Automation

← Back to [Wiki Home](Home) · Background Installs: [Shizuku & Background Installation](Shizuku-&-Background-Installation)

ApkUp exposes opt-in local interfaces for **Android 16+ system assistants / AI agents (AndroidX AppFunctions)**, **static launcher shortcuts**, **`apkup://` navigation deep links**, and **explicit automation intents** for tools such as **Tasker**, **MacroDroid**, **Automate**, and **Home Assistant Companion**.

> 🔒 **Strict Opt-In & Local-Only Guarantee:** Every external interface stays completely disabled by default until you turn it on under **Setup ➔ Advanced Settings ➔ AI Agents & Automation**. All actions run strictly on your device with zero cloud endpoints, and restoring a backup always resets every automation toggle back to **Off**.

---

## 📑 Table of Contents
1. [5-Tier Opt-In Permission Model](#1-5-tier-opt-in-permission-model)
2. [Static Launcher Shortcuts](#2-static-launcher-shortcuts)
3. [`apkup://` Navigation Deep Links](#3-apkup-navigation-deep-links)
4. [Android 16+ AppFunctions (`ApkUpAppFunctionService`)](#4-android-16-appfunctions-apkupappfunctionservice)
5. [Tasker, MacroDroid, Automate & Home Assistant Intents](#5-tasker-macrodroid-automate--home-assistant-intents)
6. [ADB Verification Commands (Developers & Power Users)](#6-adb-verification-commands-developers--power-users)

---

## 1. 5-Tier Opt-In Permission Model

Open **Setup ➔ Advanced Settings ➔ AI Agents & Automation** to configure access across five independent levels:

| Setting | Default | What it unlocks |
| :--- | :---: | :--- |
| **1. Allow external assistants & automation** *(Master toggle)* | **Off** | Enables `ApkUpAppFunctionService` at runtime via `PackageManager` and permits opening basic `apkup://` screens (`updates`, `apps`, `watchlist`, `settings`). Keeps `ApkUpAutomationReceiver` disabled unless broadcast automation is also enabled. |
| **2. Allow external broadcast automation** *(`broadcastAutomationEnabled`)* | **Off** | Independently enables `ApkUpAutomationReceiver` at runtime so authorized apps can send explicit automation broadcasts. |
| **3. Read status & check updates** | **Off** | Allows reading cached status/updates, installed app versions, and sanitized failure logs, as well as starting a live update check (`checkForUpdates`, `apkup://updates/check`, `CHECK_UPDATES`, `GET_STATUS`). |
| **4. Open ApkUp screens** | **Off** | Allows assistants to return a `PendingIntent` shortcut via `openAppScreen` to navigate straight into Updates, Apps, Watched apps, or Setup. |
| **5. Queue update installs on command** | **Off** | Allows trusted assistants or automation rules to queue pending updates (`requestUpdateInstall`, `INSTALL_UPDATE`, `INSTALL_ALL_UPDATES`). |

* **Fail-Closed & Backup Safe:** Turning the Master toggle **Off** immediately disables both Android manifest components (`ApkUpAppFunctionService` and `ApkUpAutomationReceiver`) at runtime. Turning only the Broadcast Automation toggle **Off** keeps `ApkUpAppFunctionService` active for Android 16+ assistants while disabling `ApkUpAutomationReceiver`. Importing a settings backup always calls `resetAgentAutomationDefaults()` (resetting `broadcastAutomationEnabled` and all other automation flags to `false`) and disables both components so imported configs can never silently grant external access.
* **Full Verification Still Enforced:** Every update triggered via AppFunctions or Broadcast Intent goes through ApkUp's standard `ApkIntegrityVerifier` (SHA-256 checksum + `apksig` v2/v3 signing certificate validation + downgrade protection). Silent background installs continue to require your configured Shizuku or Root setup.

---

## 2. Static Launcher Shortcuts

Long-pressing the **ApkUp** icon on your launcher gives quick one-tap access to four shortcuts (using the same `apkup://` URIs):

| Shortcut ID | Short Label | Deep Link URI | Notes |
| :--- | :--- | :--- | :--- |
| `check_updates` | *Check updates* | `apkup://updates/check` | Opens Updates and triggers an immediate update check (always works, no AI opt-in required). |
| `open_updates` | *Updates* | `apkup://updates` | Opens the Updates tab (always works, no AI opt-in required). |
| `open_apps` | *Apps* | `apkup://apps` | Opens your installed apps list (always works, no AI opt-in required). |
| `open_watchlist` | *Watched* | `apkup://watchlist` | Opens your Watched apps list (always works, no AI opt-in required). |

---

## 3. `apkup://` Navigation Deep Links

`DeepLinkParser` validates all incoming `apkup://` URIs (strictly blocking path traversal, ports, embedded credentials, and malformed package IDs):

* `apkup://updates` — Navigate to **Updates**
* `apkup://updates/check` — Navigate to **Updates** and start a refresh
* `apkup://apps` — Navigate to **Apps**
* `apkup://apps?package=<packageName>` — Navigate to **Apps** filtered/focused on a valid package ID (e.g. `org.mozilla.firefox`)
* `apkup://watchlist` — Navigate to **Watched**
* `apkup://settings` — Navigate to **Setup**

If the required opt-in toggle is disabled, ApkUp safely refuses the navigation trigger rather than executing hidden actions.

---

## 4. Android 16+ AppFunctions (`ApkUpAppFunctionService`)

On Android 16 (API 36) and newer, ApkUp declares six typed AppFunctions backed by `AgentAutomationPolicy`:

| Function | Required Opt-In | Purpose |
| :--- | :--- | :--- |
| `getPendingUpdates(limit = 0)` | Master + Read/Check | Reads cached pending updates (`default 25`, clamped `1..100`). |
| `checkForUpdates(limit = 0)` | Master + Read/Check | Runs a live update check across enabled sources and returns discovered updates. |
| `getInstalledAppsStatus(query = null, includeSystemApps = false, limit = 0)` | Master + Read/Check | Lists tracked apps with versions, versions codes, and preserved install origins. |
| `getLastUpdateFailures(limit = 0)` | Master + Read/Check | Returns recent sanitized update/install failure summaries (`default 10`, clamped `1..50`). |
| `openAppScreen(destination, packageName = null)` | Master + Open Screens | Returns a verified immutable `PendingIntent` to `updates`, `apps`, `settings`, or `watchlist`. |
| `requestUpdateInstall(packageName)` | Master + Install on Command | Queues download, integrity verification, and installation for a cached update. Browser-only APKMirror updates report `requiresUserConfirmation = true` instead of failing silently. |

---

## 5. Tasker, MacroDroid, Automate & Home Assistant Intents

External automation apps send **explicit broadcasts** targeting component `com.apkup/.automation.ApkUpAutomationReceiver` (or `com.apkup.debug/.automation.ApkUpAutomationReceiver` on debug builds).

### Required Android Permission (`dangerous`)
* **Production package (`com.apkup`):** `com.apkup.permission.AUTOMATION`
* **Debug build (`com.apkup.debug`):** `com.apkup.debug.permission.AUTOMATION`

`${applicationId}.permission.AUTOMATION` is declared with `android:protectionLevel="dangerous"`. Android never grants it automatically at install time — unauthorized apps are blocked by the Android OS with a `SecurityException` before `ApkUpAutomationReceiver.onReceive` is ever invoked.

To authorize an automation app:
1. Enable **Allow external assistants & automation** and **Allow external broadcast automation** under **Setup ➔ Advanced Settings ➔ AI Agents & Automation**.
2. Grant the runtime permission to your calling automation app:
   * Either let the automation app request `${applicationId}.permission.AUTOMATION` via Android's runtime permission dialog, **or**
   * Grant it explicitly via ADB (commonly required for third-party tools such as Tasker or MacroDroid that do not automatically prompt for custom `dangerous` permissions):
     ```bash
     adb shell pm grant <automation.app.package> com.apkup.permission.AUTOMATION
     ```

> 💡 **Quick Copy:** Under **Setup ➔ Advanced Settings ➔ AI Agents & Automation**, once **Allow external broadcast automation** is turned on, tap the **Automation runtime permission (dangerous)** row to copy the exact permission string for your build straight to your clipboard.

### Supported Explicit Broadcast Actions

| Action Constant | Extra Parameters | Required Opt-In | Behavior |
| :--- | :--- | :--- | :--- |
| `com.apkup.action.CHECK_UPDATES` | — | Master + Broadcast + Read/Check | Schedules an immediate background update check via `UpdatesWorker.launchImmediate`. |
| `com.apkup.action.GET_STATUS` | — | Master + Broadcast + Read/Check | Reads the latest cached pending installable update count and epoch timestamp. |
| `com.apkup.action.INSTALL_UPDATE` | `package_name` *(String, required)* | Master + Broadcast + Install on Command | Validates package syntax and enqueues `AutomationInstallWorker` for that app. |
| `com.apkup.action.INSTALL_ALL_UPDATES` | — | Master + Broadcast + Install on Command | Enqueues unique `ShizukuAutoUpdateWorker` (with `forceImmediate = true`) to update pending apps. |

### Ordered Broadcast Response (`setResult`)
When sent as an **ordered broadcast**, `ApkUpAutomationReceiver` returns:
* **Result Data (`String` JSON):** e.g. `{"status":"ok","message":"...","pending_updates_count":3,"last_check_epoch_millis":1797290000000}`
* **Result Extras (`Bundle`):**
  * `status` (`String`)
  * `message` (`String`)
  * `pending_updates_count` (`Int`, on `GET_STATUS`)
  * `last_check_epoch_millis` (`Long`, on `GET_STATUS`)
* **Result Codes:** `0` (`RESULT_OK`), `1` (`RESULT_DENIED`), `2` (`RESULT_INVALID_ARGUMENT`), `3` (`RESULT_UNSUPPORTED_ACTION`)

---

## 6. ADB Verification Commands (Developers & Power Users)

Test your automation setup directly over ADB against the release (`com.apkup`) or debug (`com.apkup.debug`) build:

```bash
# 0. Grant the dangerous runtime permission to a calling automation app (e.g. Tasker)
adb shell pm grant net.dinglisch.android.taskerm com.apkup.permission.AUTOMATION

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

# 4. Test an apkup:// navigation deep link
adb shell am start -a android.intent.action.VIEW -d "apkup://updates" com.apkup.debug
```
