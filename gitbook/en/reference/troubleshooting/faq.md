---
description: Answers to the most common questions about update sources, security, Shizuku, Root fallback, backups, and troubleshooting in ApkUp.
icon: circle-question
---

# Frequently Asked Questions (FAQ)

Quick answers sourced directly from the ApkUp guides. Expand any question below for details and links to the full documentation.

## Update Sources & Tokens

<details>
<summary>Which update sources does ApkUp support?</summary>

ApkUp supports **Google Play Store** (anonymous on-device `gplayapi`), **APKMirror**, **F-Droid & IzzyOnDroid** (including built-in presets and custom HTTPS Index V2/V1 repositories), **GitHub**, **GitLab** (including self-hosted instances and nested subgroups), and **Codeberg / Forgejo**. See [Update Sources & Signature Protection](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/update-sources).
</details>

<details>
<summary>Do I need a Google account on my phone for Play Store updates?</summary>

No. ApkUp uses anonymous on-device `gplayapi` sessions without requiring a Google account on the device.
</details>

<details>
<summary>Why do I get GitHub HTTP 403 rate limit errors, and how do I fix them?</summary>

GitHub restricts unauthenticated API calls to **60 requests per hour per IP**. Adding a free Personal Access Token raises the limit to **5,000 requests/hour** and enables 20-repo batched GraphQL checks. See [GitHub, GitLab & Codeberg Tokens](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/tokens).
</details>

<details>
<summary>Where are my Personal Access Tokens stored, and are they ever sent elsewhere?</summary>

Tokens are stored encrypted on-device with **Google Tink (`AES-256-GCM`)** backed by the Android Keystore (`allowBackup="false"`), never exported in plaintext backups, and strictly isolated to their own host. See [Security, Cryptography & Privacy](https://app.gitbook.com/s/3Y3NWz5WRLaSHvZhgrK1/security-cryptography-privacy).
</details>

<details>
<summary>Can I combine multiple sources or force a specific source per app?</summary>

Yes. You can configure global **Source Priority** under **Setup → Update Sources → Source Priority & Status**, pin a specific source per app, or override a displayed source badge inside an app's detail sheet.
</details>

<details>
<summary>What is TOFU pinning for custom F-Droid repositories?</summary>

If you add a custom HTTPS F-Droid repo without a 64-char SHA-256 fingerprint, ApkUp verifies the signed `entry.jar` / `index-v1.jar` on first sync and automatically pins its X.509 certificate fingerprint (**TOFU-Pinned**) for all future checks. See [F-Droid & Index V2 Repositories](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/sources/fdroid-index-v2).
</details>

## Security, Signatures & Google's 24h Lock

<details>
<summary>Why does ApkUp show a Signature Conflict or Android report INSTALL_FAILED_UPDATE_INCOMPATIBLE?</summary>

Every update must share the exact signing key of the installed app. Switching between different signers (e.g., Play Store vs. F-Droid build servers) is blocked before installation. Pick a matching source under **Alternative Sources**, or back up data and cleanly reinstall if you intentionally want to switch signers. See [Signature Conflicts](source-errors.md#signature-conflicts).
</details>

<details>
<summary>How can I verify downloaded ApkUp APKs manually?</summary>

All official releases use the Single-Artifact Principle from GitHub Actions, so the SHA-256 hash matches across every mirror. Verify locally via `Get-FileHash` (Windows), `sha256sum -c SHA256SUMS` (Linux), or `shasum -a 256` (macOS) as shown in [SHA-256 & Signature Verification](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/security/sha256-signature-verification).
</details>

<details>
<summary>Can I export an APK with "Save APK" even if it has a different signature?</summary>

Yes. **Save APK** verifies file integrity and SHA-256 checksums without blocking local `.apk` / `.apks` export to `Download/ApkUp/` or your SAF folder.
</details>

<details>
<summary>What is Google's 24h Lock ("Apps from unverified developers")?</summary>

Android's 2026/2027 Play Protect rules may prompt on sideloaded apps, including a 24-hour verification lock in some configurations. You can permanently authorize trusted packages via *Allow indefinitely*. See [Google's 24h Lock & Keep Android Open](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/getting-started/google-24h-lock).
</details>

## Installation, Shizuku & Root

<details>
<summary>Do I need Root for silent background installations?</summary>

No. On Android 11+, **Shizuku** uses Android's built-in *Wireless Debugging* to enable silent background installs without Root, without unlocking the bootloader, and without affecting banking apps or Play Integrity. See [Shizuku & Background Installation](https://app.gitbook.com/s/yBW270nSEDBpIeQBPAuO/shizuku/background-installation).
</details>

<details>
<summary>Why do I need to restart Shizuku after rebooting my phone?</summary>

On unrooted phones, Android stops debugging services on reboot. You do **not** need to repeat the 6-digit pairing — just open Shizuku and tap **Start** once.
</details>

<details>
<summary>Does "Wireless debugging" require Wi-Fi?</summary>

Yes, only for starting Shizuku. Once Shizuku shows *"Shizuku is running"*, you can turn Wi-Fi off again and the service keeps running.
</details>

<details>
<summary>How does the optional Root (su) fallback work?</summary>

When both Shizuku and **Root Installer (`su`)** are enabled on rooted devices (Magisk, KernelSU, APatch), ApkUp prefers Shizuku and seamlessly falls back to `su` if Shizuku isn't running. For safety, importing a backup resets `useRootInstaller` to `false`.
</details>

<details>
<summary>What happens if Shizuku stops mid-download or during an update?</summary>

Your download is never lost and ApkUp falls back to Root (if enabled) or the standard Android installer prompt automatically.
</details>

## App Management, Filters, Import & Backups

<details>
<summary>What is the difference between "Skip this version" and "Ignore app permanently"?</summary>

**Skip this version** hides only that specific `versionCode` and automatically notifies you again when a newer release arrives. **Ignore app permanently** excludes the app from all future checks until you unhide it. See [Apps, Filters, Rollbacks & Backup](https://app.gitbook.com/s/yBW270nSEDBpIeQBPAuO/manage/app-management-and-backup).
</details>

<details>
<summary>Can I migrate from Obtainium, ObtainX, or App Watcher — or import my GitHub stars?</summary>

Yes. Under **Setup → Advanced Settings → Backups, Rollbacks & Diagnostics → Import/Export**, **From File** auto-detects ApkUp, Obtainium, ObtainX, and App Watcher files with Merge/Replace choices, and **From Stars** imports starred GitHub, GitLab, and Codeberg repos with 3-stage package detection. See [Obtainium Migration & Sync](https://app.gitbook.com/s/yBW270nSEDBpIeQBPAuO/manage/obtainium-sync).
</details>

<details>
<summary>What are Rollback Backups, and how much storage do they use?</summary>

Rollback backups optionally archive your currently installed base + split APKs before updating so you can revert via **Update History**. Storage limits (`256 MB`, `512 MB`, `1 GB` default, `2 GB`) and TTL retention (`7`, `14`, `30 days`, or `Never`) are configurable under **Rollbacks**.
</details>

<details>
<summary>Do JSON settings backups contain APKs or secret tokens?</summary>

No. The JSON backup only stores settings, priority, filters, and repo bindings (typically a few KB) — never APKs and never secret tokens.
</details>

## Accessibility, Notifications & Battery

<details>
<summary>Does ApkUp offer a dedicated Accessible Mode?</summary>

Yes. One tap enables **Accessible UI** (`WCAG 2.2` AA/AAA-oriented mode with a docked non-overlapping bottom bar, minimum 13 sp informational text, `48.dp` targets, single-column lists, and reduced decorative motion) plus a high-contrast Solar `Auto / Light / Dark` theme. See [Accessibility & Accessible Mode](https://app.gitbook.com/s/DcpQHyQ43kjbwjZuv1jY/getting-started/accessibility).
</details>

<details>
<summary>Why am I not getting background update notifications?</summary>

Verify that notification permission is enabled for ApkUp (required on Android 13+) and set ApkUp's battery setting (and Shizuku's, if used) to **Unrestricted** — especially on Xiaomi, Samsung, and OnePlus.
</details>

<details>
<summary>Is ApkUp free, open-source, and ad-free?</summary>

Yes. ApkUp is 100% open-source under **`GPL-3.0-or-later`** with zero ads, zero analytics SDKs, and zero telemetry servers. See [Licensing & Third-Party Notices](https://app.gitbook.com/s/3Y3NWz5WRLaSHvZhgrK1/licensing).
</details>
