---
description: Migrate Obtainium, ObtainX, and App Watcher exports or starred GitHub/GitLab/Codeberg repositories into ApkUp with interactive preview.
icon: arrows-rotate
layout:
  width: wide
---

# Obtainium Migration & Sync

ApkUp features native integration with [Obtainium](https://github.com/ImranR98/Obtainium) and ObtainX JSON exports so you can migrate your tracked apps, custom repository bindings, regex asset filters, and F-Droid repositories in seconds.

## 1. Why Migrate from Obtainium to ApkUp?

| Feature | Obtainium | ApkUp |
| :--- | :--- | :--- |
| **Multi-Source Aggregation** | Scrapes a single configured URL | Combines Google Play, APKMirror, IzzyOnDroid, F-Droid, GitHub, GitLab & Codeberg |
| **Source Priority & Fallback** | Manual link per app | Global **Source Priority** order + per-app **Source Pinning** with automatic fallback |
| **Cryptographic Signature Defense** | Basic checks | Strict SHA-1 / SHA-256 certificate matching blocks mismatched updates |
| **Direct APKMirror Downloads** | Browser-dependent | In-app resolver with Cloudflare WebView & `.apkm` split bundle extraction |
| **Silent Background Updates** | Notification-driven | Native Shizuku IPC + optional Root (`su`), quiet hours time window & WorkManager |
| **Native UI** | Flutter | 100% native Kotlin / Jetpack Compose Material 3 Expressive |

## 2. Exporting and Importing (Step-by-Step)

{% stepper %}
{% step %}
### Export from Obtainium

Open **Obtainium** on your Android device, tap **Settings → Import / Export**, tap **Export Apps to JSON File**, and save `obtainium_export.json` (for example to *Downloads*).
{% endstep %}

{% step %}
### Open ApkUp's Unified Auto-Import

Open **ApkUp → Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Import/Export** and tap **Import file**. ApkUp automatically detects **ApkUp backups**, **Obtainium exports**, **ObtainX v1/v2 exports** (`schemaVersion: 1` & `2`, preserving `includePrereleases` and `invertAPKFilter` rules), and **App Watcher** files without asking you to pick a format manually. You can also tap `obtainium://` or verified `https://durcheins.github.io/apkup/open/` App Links directly in your browser to open them inside ApkUp's confirmation sheet.
{% endstep %}

{% step %}
### Choose Merge or Replace & Review Preview

Choose **Merge** (keep existing settings & bindings) or **Replace**, and review every item in the **Interactive Preview Sheet**:
- **Repo Links for Installed Apps:** Matches installed package IDs to GitHub, GitLab, Codeberg/Forgejo, and `apkFilterRegEx` rules.
- **Third-Party F-Droid Repositories:** Detects custom HTTPS `/repo` or `/archive` URLs (including 64-character `?fingerprint=` pins) and imports them into ApkUp's unified F-Droid manager.
- **Watch Uninstalled Apps (Opt-In):** Lists uninstalled apps from the export (unchecked by default so you only add what you explicitly select to your **Watchlist**).
{% endstep %}

{% step %}
### Apply & Refresh

Tap **Import selected**, then pull to refresh on the **Updates** tab.
{% endstep %}
{% endstepper %}

## 3. Importing Starred GitHub, GitLab & Codeberg Repositories (`v1.49.0+`)

Inside **Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Import/Export → Starred Repos Import**, you can import your starred projects from **GitHub**, **GitLab**, and **Codeberg**:

- Works with your configured Personal Access Token or simply with any public username.
- Automatically matches against **180+ curated built-in app mappings** plus **3-stage package ID discovery** (offline cached F-Droid indexes, Gradle build configs, and bounded HTTP-Range APK manifest inspection).
- Lets you filter specifically to repositories with real `.apk` releases and import them either as repo bindings for installed apps or directly into your watchlist.

## 4. Supported Source Types & Mapping

- **GitHub Repositories:** Mapped to ApkUp's GitHub resolver (standard releases, pre-releases, and asset regex matching).
- **GitLab Projects:** Mapped to ApkUp's GitLab resolver (including multi-level subgroups and self-hosted hosts).
- **Codeberg & Forgejo Repositories:** Mapped to ApkUp's Codeberg/Forgejo v1 resolver (`codeberg.org` and self-hosted Forgejo).
- **F-Droid & IzzyOnDroid Links:** Mapped to ApkUp's Index V2 streaming engine and F-Droid repository list.
- **APK Filter Regex (`apkFilterRegEx`):** Automatically preserved from Obtainium entries (alongside ObtainX `includePrereleases` and `invertAPKFilter` rules).

## 5. Signature Security & Overwrite Protection

Even when a custom repository offers a higher `versionCode`, ApkUp extracts the signing certificate from the downloaded APK and verifies it against the currently installed app before installation. Mismatches are flagged immediately to prevent `INSTALL_FAILED_UPDATE_INCOMPATIBLE` errors.

{% include "../.gitbook/includes/signature-protection.md" %}

## 6. ApkUp Settings Backup & Restore

To back up or transfer your **ApkUp** configuration (including custom repo links, ignored apps, source priority, and preferences) to another phone via Android's Storage Access Framework (SAF), follow the full guide:

- [Guide: Backing up settings and restoring them on a new phone](app-management-and-backup.md#6-guide-backing-up-settings-rollbacks-diagnostic-logs--restoring-on-a-new-phone)

{% include "../.gitbook/includes/encrypted-tokens.md" %}
