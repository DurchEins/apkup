---
description: Skip versions, ignore apps permanently, manage your Watchlist, filter sources, schedule background checks, configure rollbacks, and restore backups.
icon: sliders
layout:
  width: wide
---

# Apps, Filters, Rollbacks & Backup

This guide explains how to skip faulty updates, ignore apps, track uninstalled apps via your Watchlist, export APKs, schedule background update windows, use rollback backups, opt into ApkUp beta updates, and transfer your configuration between devices.

## 1. "Skip this version" vs. "Ignore app permanently"

Under **Setup → Advanced Settings → App Management → Ignored Apps & Versions**, you manage permanently hidden apps and skipped single updates together in a single two-tab bottom sheet:

| Feature | What happens? | When will you be notified again? | How to undo? |
| :--- | :--- | :--- | :--- |
| **Skip this version** | Hides only **that specific build** (e.g. `2.4.1`). | Automatically as soon as a **newer version** (`2.4.2`) is released. | **Setup → Ignored Apps & Versions** |
| **Ignore app permanently** | Excludes the app from all future update checks. | Never — until you unhide it. | **Setup → Ignored Apps & Versions** or **Apps → Ignored** chip |

## 2. Search, Filters, Source Overrides, Watchlist & Browser Tracking

- **Instant Search, Sorting & Compact Dropdown Filters:** Both **Updates** and **Apps** offer live search and flexible sorting (*Name A–Z / Z–A*, *Source*, *Newest Release Date* in Updates, *Recently Updated* in Apps). In **Apps**, compact **Source** and **Status** dropdown pills let you filter down to individual sources (GitHub, GitLab, Codeberg, F-Droid, IzzyOnDroid, Custom Repos, Google Play, APKMirror, Manufacturer / OEM, or Other) and states (**Watched**, **Recently updated**, **Ignored**); tapping an expandable group name (**F-Droid**, **Git**, **Other**) toggles all sub-sources at once.
- **True Source Badges & One-Tap Overrides:** Inside any app's details sheet in **Apps**, tap the **source badge** to switch between *Automatic*, *Manual / Browser*, *OEM*, *ReVanced*, or any specific store/forge anytime.
- **Unified Multi-Select & Browser Download Tracking:** Selecting multiple items in **Updates** or **Apps** switches to a unified `TopAppBar` selection bar for batch actions. External links open in matching native apps first or fall back to **Chrome Custom Tabs**; when completing an update through an external browser or installer, ApkUp tracks the pending update and clears it cleanly once the new version arrives.
- **Watchlist (Uninstalled Apps):** Tap the eye-plus button in the **Apps** top bar to follow an uninstalled app by package ID (and optional GitHub/GitLab/Codeberg URL). Tracked entries appear under **Status: Watched** and surface new releases in **Updates** with a **`Watched · New`** badge and a direct **Install** button.
- **Auto-Import from App Watcher, Obtainium & Starred Repos:** Open **Setup → Advanced Settings → Backups, Rollbacks & Diagnostics** (three-tab hub: **Import/Export**, **Rollbacks**, **Diagnostics**) to auto-import ApkUp, Obtainium, ObtainX, and App Watcher files in one flow, or import your starred GitHub, GitLab, and Codeberg repositories.

## 3. Saving APKs, Batch ETA & Offline Diagnostic Logs

- **Save APK without Installing:** Tap **Save APK** inside any update card to export standalone `.apk` files or `.apks` split archives into `Download/ApkUp/` (or a custom SAF folder via **Setup → Saved APK folder**). File/archive/SHA-256 integrity is verified even if the installed app has a different signing certificate.
- **Overall Batch Progress & ETA:** Batch updates and exports display combined progress percentage, speed, and estimated time remaining.
- **Offline Diagnostic & Update Log:** Under **Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Diagnostics**, export (`.txt`) or share a sanitized report. Optional process `logcat` is **disabled by default (opt-in)** and all tokens/credentials (`Bearer`, `ghp_`, `glpat-`, `PRIVATE-TOKEN`, Aurora `Auth=`/`aas_et/`) are redacted automatically.

{% include "../.gitbook/includes/signature-protection.md" %}

## 4. Background Checks, Time Window, Pre-Releases & Rollbacks

### Automation & Installation Presets (`v1.49.0+`)

Under **Setup → Automation & Installation**, pick one of three quick presets or fine-tune everything inside the two-tab sheet (**Checks & Network** | **Installation**, supporting **Shizuku → Root (`su`) → Standard** fallback plus mobile data controls):

<table data-view="cards">
  <thead>
    <tr>
      <th>Preset</th>
      <th>Behavior &amp; Controls</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Manual</strong></td>
      <td>Disables periodic background checks and unattended installs; updates run only when you trigger them.</td>
    </tr>
    <tr>
      <td><strong>Balanced</strong></td>
      <td>Periodic background checks on your chosen interval (default <strong>24h</strong>), optional quiet hours window, Wi-Fi and charging guards, and Shizuku / Root / Standard fallback as enabled.</td>
    </tr>
    <tr>
      <td><strong>Full Auto</strong></td>
      <td>Background checks plus autonomous background installation (excluding uninstalled Watchlist apps) across allowed networks, with configurable mobile data rules and automatic catch-up scheduling.</td>
    </tr>
  </tbody>
</table>

- **Background Check Intervals & Time Window:** Choose intervals of **6h**, **12h**, **24h** (recommended), **48h**, or **7 days**, and configure the **Background Update Time Window** to either pause during quiet hours (e.g. `22:00 – 07:00`) or restrict checks/installs to an active window with automatic catch-up scheduling.
- **Pre-Release Channels (Apps):** Open **Setup → Include Pre-Releases** to enable **Beta**, **RC**, **Alpha**, or **Nightly** channels globally, or override pre-releases per app.
- **ApkUp Self-Updater Beta Opt-In:** Under **Setup → About → Receive beta updates** (disabled by default), you can opt into pre-release builds of ApkUp itself. Pre-releases show a **Beta / Pre-Release** badge in the update dialog and enforce identical SHA-256 and certificate checks; turning it off automatically returns you to stable with the next regular release.
- **Configurable Rollback Backups & Update History (`v1.46.0+`):** Keep safety copies of previous APKs in private storage before updating so you can roll back anytime from **Update History** (in-place via Root `-r -d`, or guided two-step rollback without Root). Open **Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Rollbacks** to configure the **Storage Limit** (`256 MB`, `512 MB`, `1 GB` default, or `2 GB`), **Retention Period / TTL** (`7`, `14` default, `30 days`, or `Never`), inspect live storage usage, or clear all stored backups manually. Automatic LRU and TTL cleanup runs on startup, before updates, and in background workers.

## 5. Showing or Hiding System Apps

ApkUp hides pre-installed system apps by default so your list stays clean. To include system components (such as *Android System WebView*), enable **Setup → Include System Apps**.

## 6. Guide: Backing up settings, rollbacks, diagnostic logs & restoring on a new phone

{% stepper %}
{% step %}
### Export Configuration

Navigate to **ApkUp → Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Import/Export → ApkUp Backup** (or **Obtainium / ObtainX**) and save the `.json` file to Downloads or cloud storage.
{% endstep %}

{% step %}
### Unified Auto-Import on the Target Device

In the same **Import/Export** tab on your new phone, tap **From File** (automatically detects ApkUp, Obtainium, ObtainX, or App Watcher with **Merge** or **Replace**) or **From Stars** to import starred GitHub, GitLab, and Codeberg repos. All sources, custom source priority, pinned apps, manual source overrides, filters, pre-release settings, and repo links are restored immediately.
{% endstep %}

{% step %}
### Inspect Diagnostics & Source Health

Switch to **Diagnostics** inside the same three-tab hub sheet to save or share sanitized `.txt` logs, or open **Setup → Update Sources → Source Priority & Status** for source ordering and live rate-limit/cooldown telemetry.
{% endstep %}
{% endstepper %}

## 7. Frequently Asked Questions (FAQ)

<details>
<summary>When should I use "Skip this version" vs. "Ignore app permanently"?</summary>

Use **Skip this version** for one buggy release you want to jump past; use **Ignore app permanently** when you intentionally want to stay on an older or customized build forever.
</details>

<details>
<summary>Why should I be careful with System Apps?</summary>

OEM system apps (Phone, Camera, Gallery, Launcher) are often tied to specific device models and firmware. Updating them from generic mirror builds can cause crashes.
</details>

<details>
<summary>Do background update checks drain the battery?</summary>

**No.** `WorkManager` runs brief 3–5 second checks inside existing OS network wakeups.
</details>

<details>
<summary>Why am I not receiving background notifications?</summary>

1. Check **Android Settings → Apps → ApkUp → Notifications** (Android 13+ permission).
2. Set **Android Settings → Apps → ApkUp → Battery** to **Unrestricted** (especially on Xiaomi, Samsung, and OnePlus).
</details>

<details>
<summary>Why does a skipped version reappear after a hotfix?</summary>

"Skip this version" tracks the internal `versionCode`. If the developer ships a hotfix with the same display name (e.g. `2.1.0`) but a higher `versionCode`, ApkUp rightly surfaces the newer build.
</details>

<details>
<summary>Does the JSON backup include APK files or tokens, and can I edit it?</summary>

No — the `.json` file is only a few KB of settings (no APKs, no secret tokens). You can edit it safely in any text editor; just avoid trailing commas (`,`) before `}` or `]`.
</details>

## 8. Official Links & Further Resources

- [Don't Kill My App!](https://dontkillmyapp.com/) — OEM guides to keep background checks reliable.
- [Android WorkManager Docs](https://developer.android.com/topic/libraries/architecture/workmanager) — Official background scheduling architecture.
- [Obtainium Migration & Sync Guide](obtainium-sync.md) — Migrate your Obtainium / ObtainX JSON export or Starred Repos into ApkUp.
- [Architecture: Storage, Backups, Logs & Widget](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_EN/data-storage-backups-widget)
