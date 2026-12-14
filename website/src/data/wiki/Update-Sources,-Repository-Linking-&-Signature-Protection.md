# 🌐 Update Sources, Repository Linking & Signature Protection in ApkUp

This guide explains how ApkUp's update sources work together, how **Source Priority & Per-App Pinning** choose the best download, how **Pre-Release Channels** and **Signature Verification** protect your device, and how to link custom GitHub, GitLab, or Codeberg/Forgejo repositories.

> Looking for a specific error message (`HTTP 403`, `HTTP 429`, `DNS`, Cloudflare, or `INSTALL_FAILED_UPDATE_INCOMPATIBLE`)? Jump straight to **[Troubleshooting Source Errors](https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors)**.

---

<a id="-table-of-contents"></a>
## 📑 Table of Contents
1. [🟢 Part 1: Explained Simply for Everyone](#-part-1-explained-simply-for-everyone)
   - [1.1 Which update sources does ApkUp search?](#11-which-update-sources-does-apkup-search)
   - [1.2 Direct In-App Downloads from APKMirror](#12-direct-in-app-downloads-from-apkmirror)
   - [1.3 What is an "App Signature" and why does it matter?](#13-what-is-an-app-signature-and-why-does-it-matter)
   - [1.4 Multi-Source Priority & Per-App Pinning](#14-multi-source-priority--per-app-pinning)
   - [1.5 Guide: Linking a Custom GitHub, GitLab, or Codeberg Project](#15-guide-linking-a-custom-github-gitlab-or-codeberg-project)
2. [💻 Part 2: Technical Documentation for Experts & Power Users](#-part-2-technical-documentation-for-experts--power-users)
   - [2.1 Parallel Multi-Source Aggregation & Version Verification](#21-parallel-multi-source-aggregation--version-verification)
   - [2.2 Cryptographic Signature Verification (SHA-1 & SHA-256) & Origin Detection](#22-cryptographic-signature-verification-sha-1--sha-256--origin-detection)
   - [2.3 Direct APKMirror Resolution & Hardened `.apkm` Split Extraction](#23-direct-apkmirror-resolution--hardened-apkm-split-extraction)
   - [2.4 Google Play Store Dispenser Resilience & HTTP 429 Recovery](#24-google-play-store-dispenser-resilience--http-429-recovery)
   - [2.5 Three-Tier Repository Resolution for GitHub, GitLab & Codeberg](#25-three-tier-repository-resolution-for-github-gitlab--codeberg)
3. [❓ Part 3: Frequently Asked Questions (FAQ)](#-part-3-frequently-asked-questions-faq)
   - [3.1 Why does ApkUp show a warning icon for a "Signature Conflict"?](#31-why-does-apkup-show-a-warning-icon-for-a-signature-conflict)
   - [3.2 Do I need a Google account for Play Store updates?](#32-do-i-need-a-google-account-for-play-store-updates)
   - [3.3 Why does APKMirror sometimes open an in-app WebView or my browser?](#33-why-does-apkmirror-sometimes-open-an-in-app-webview-or-my-browser)
   - [3.4 What are `.apkm` files and can ApkUp install them directly?](#34-what-are-apkm-files-and-can-apkup-install-them-directly)
   - [3.5 How do I manage Alpha / Beta pre-releases (for apps and ApkUp itself)?](#35-how-do-i-manage-alpha--beta-pre-releases-for-apps-and-apkup-itself)
   - [3.6 Does ApkUp support self-hosted GitLab and Forgejo servers?](#36-does-apkup-support-self-hosted-gitlab-and-forgejo-servers)
4. [🔗 Part 4: Related Guides & Troubleshooting](#-part-4-related-guides--troubleshooting)

---

<a id="-part-1-explained-simply-for-everyone"></a>
## 📖 User Guide

<a id="11-which-update-sources-does-apkup-search"></a>
### 1.1 Which update sources does ApkUp search?
ApkUp unites six independent update channels in a single interface. You can enable or disable each source individually in **Setup**:

| Source | Best For | Key Highlight in ApkUp |
| :--- | :--- | :--- |
| **Google Play Store** | Everyday mainstream apps | Works completely anonymously without signing into a personal Google account. |
| **APKMirror** | Fast rollouts before Play Store stages reach you | Verifies architecture, Android version, and signatures automatically with per-app Cloudflare cooldowns. |
| **F-Droid & IzzyOnDroid** | Free & Open-Source Software (FOSS) | Unified bottom sheet with Index V2 (`entry.jar` / `index-v1.jar`) verification, pre-pinned presets, and TOFU pinning for custom repos. |
| **GitHub** | Open-source apps straight from developers | Built-in catalog + custom repo bindings, optional regex asset filter, GraphQL batching, and token testing. |
| **GitLab** | Projects hosted on GitLab (Aurora Store, VLC, Briar) | Supports `gitlab.com`, self-hosted instances, and nested subgroups. |
| **Codeberg / Forgejo** | Community FOSS apps (e.g., Gadgetbridge) | Supports `codeberg.org`, self-hosted Forgejo instances, and optional access tokens. |

[⬆️ Back to Table of Contents](#-table-of-contents)

---

<a id="12-direct-in-app-downloads-from-apkmirror"></a>
### 1.2 Direct In-App Downloads from APKMirror
When **Direct APKMirror Downloads** is enabled under **Setup ➔ APKMirror**, ApkUp resolves the download link in the background, downloads the APK or `.apkm` bundle directly inside the app, and installs it without forcing you through ad-heavy browser pages.
- If Cloudflare triggers an interactive check, ApkUp opens a compact **in-app WebView** first and only falls back to your system browser if needed.

[⬆️ Back to Table of Contents](#-table-of-contents)

---

<a id="13-what-is-an-app-signature-and-why-is-it-so-important"></a>
### 1.3 What is an "App Signature" and why does it matter?
Every Android app carries an invisible cryptographic seal from its developer — its **digital signature**.
- Android **only** allows an update if the new APK has the exact same signature as the installed app.
- **How ApkUp protects you:** ApkUp checks signatures during update discovery and again before installation (`minSdk`, `ABI`, and signing certificate), blocking tampered or mismatched updates before Android fails on them.

[⬆️ Back to Table of Contents](#-table-of-contents)

---

<a id="14-multi-source-priority--per-app-pinning"></a>
### 1.4 Multi-Source Priority & Per-App Pinning
When an app offers updates on multiple sources simultaneously, ApkUp keeps your **Updates** list clean by showing each app once:
- **Global Source Priority:** Open **Setup ➔ Source Priority** and reorder sources via drag-and-drop or arrow buttons to choose your preferred default order.
- **Per-App Source Pinning:** In **Apps** or **Updates**, pin an individual app to a specific source (e.g., always prefer GitHub over Play Store). If the pinned source currently has no update, ApkUp automatically falls back to your global order.
- **Alternative Sources:** Tap any update card to view all other sources offering that update and switch with one tap.

[⬆️ Back to Table of Contents](#-table-of-contents)

---

<a id="15-guide-linking-a-custom-github-gitlab-or-codeberg-project"></a>
### 1.5 Guide: Linking a Custom GitHub, GitLab, or Codeberg Project
1. Open the **Apps** tab and tap the desired app (or open **Source Settings** from the **Updates** app menu).
2. Select **Link Repository (GitHub / GitLab / Codeberg)**.
3. Tap **Auto-Detect** to search GitHub, GitLab, Codeberg, and F-Droid indexes on demand by package ID and app name — ApkUp ranks matching candidates with trust signals (stars, release availability, exact package match) and pre-fills the fields only after you pick a candidate — or paste the repository URL/shorthand directly (`owner/repo` for GitHub/Codeberg, `group/subgroup/project` for GitLab, plus custom host if self-hosted).
4. Optionally add an **APK Asset Regex** (with live test preview) if the release ships multiple APK variants, then tap **Save**.

[⬆️ Back to Table of Contents](#-table-of-contents)

---

<a id="-part-2-technical-documentation-for-experts--power-users"></a>
## ❓ Frequently Asked Questions (FAQ)

<a id="31-why-does-apkup-show-a-warning-icon-for-a-signature-conflict"></a>
### 3.1 Why does ApkUp show a warning icon for a "Signature Conflict"?
Apps compiled by F-Droid use F-Droid's signing key, whereas GitHub or Play Store builds use the developer's or Google's key. Android forbids overwriting an app across different signing keys. Pick the matching source under **Alternative Sources**, or uninstall the existing app first if you want to switch signers.

<a id="32-do-i-need-a-google-account-for-play-store-updates"></a>
### 3.2 Do I need a Google account for Play Store updates?
**No.** ApkUp uses anonymous guest sessions and never asks for your personal Google credentials.

<a id="33-why-does-apkmirror-sometimes-open-an-in-app-webview-or-my-browser"></a>
### 3.3 Why does APKMirror sometimes open an in-app WebView or my browser?
APKMirror uses Cloudflare bot protection. When Cloudflare requires human verification, ApkUp opens an in-app WebView first (or falls back to your browser if running in the background) so you can still complete the download.

<a id="34-what-are-apkm-files-and-can-apkup-install-them-directly"></a>
### 3.4 What are `.apkm` files and can ApkUp install them directly?
Yes! `.apkm` files are split APK bundles (base app + language/ABI/density/feature splits). ApkUp extracts and cryptographically verifies all matching splits (using APK Signature Scheme v2/v3 and binary manifest verification even when Android's archive parser skips standalone config splits on Android 16/17) and installs them seamlessly.

<a id="35-how-do-i-manage-alpha--beta-pre-releases-for-apps-and-apkup-itself"></a>
### 3.5 How do I manage Alpha / Beta pre-releases (for apps and ApkUp itself)?
* **For Tracked Apps:** Open **Setup ➔ Include Pre-Releases** to enable individual channels (**Beta**, **RC**, **Alpha**, **Nightly**) globally, or override pre-release behavior per app inside its details sheet. By default, pre-releases are disabled.
* **For ApkUp Itself (Self-Updater):** Open **Setup ➔ About ➔ Receive beta updates** (disabled by default) to opt into ApkUp pre-release builds. Turning it off automatically returns you to the stable track with the next regular release.

<a id="36-does-apkup-support-self-hosted-gitlab-and-forgejo-servers"></a>
### 3.6 Does ApkUp support self-hosted GitLab and Forgejo servers?
**Yes!** Both self-hosted GitLab (including nested subgroups) and self-hosted Forgejo instances over `https://` are supported when linking repositories.

---

<a id="-part-4-related-guides--troubleshooting"></a>
## 🔗 Part 4: Related Guides & Troubleshooting

* 🚨 **[Troubleshooting Source Errors](https://github.com/DurchEins/apkup/wiki/Troubleshooting-Source-Errors)** — Solutions for `DNS`, `Timeout`, `HTTP 401/403/429/404`, Cloudflare, signature conflicts & asset matching.
* 📦 **[F-Droid & Index V2 Repositories](https://github.com/DurchEins/apkup/wiki/F-Droid-&-Index-V2-Repositories)** — Index V2, incremental diffs, presets, and TOFU pinning.
* 🔑 **[Configuring GitHub, GitLab & Codeberg Tokens](https://github.com/DurchEins/apkup/wiki/Configuring-GitHub-&-GitLab-Tokens)** — Raise rate limits and verify tokens live.
* ⚡ **[Shizuku & Background Installation](https://github.com/DurchEins/apkup/wiki/Shizuku-&-Background-Installation)** — Silent installs & optional Root fallback.

[⬆️ Back to Table of Contents](#-table-of-contents)

---

> 💻 **Looking for architectural internals, protocols, or security proofs?** Explore the **[Technical Overview](https://github.com/DurchEins/apkup/wiki#-technical-overview)** section.
