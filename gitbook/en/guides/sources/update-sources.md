---
description: How ApkUp's six update sources work together, how source priority and pinning pick the best download, and how to link custom repositories.
icon: layer-group
layout:
  width: wide
---

# Update Sources & Signature Protection

This guide explains how ApkUp's update sources work together, how **Source Priority & Per-App Pinning** choose the best download, how **Pre-Release Channels** and **Signature Verification** protect your device, and how to link custom GitHub, GitLab, or Codeberg/Forgejo repositories.

{% hint style="info" %}
Looking for a specific error message (`HTTP 403`, `HTTP 429`, `DNS`, Cloudflare, or `INSTALL_FAILED_UPDATE_INCOMPATIBLE`)? Jump straight to [Troubleshooting Source Errors](https://app.gitbook.com/s/XSPACE_REFERENCE_EN/troubleshooting/source-errors).
{% endhint %}

## Which update sources does ApkUp search?

ApkUp unites six independent update channels in a single interface. You can enable or disable each source individually in **Setup**.

| Source | Best for | Key highlight in ApkUp |
| :--- | :--- | :--- |
| **Google Play Store** | Everyday mainstream apps | Works completely anonymously without signing into a personal Google account. |
| **APKMirror** | Fast rollouts before Play Store stages reach you | Verifies architecture, Android version, and signatures automatically with per-app Cloudflare cooldowns. |
| **F-Droid & IzzyOnDroid** | Free & Open-Source Software (FOSS) | Unified bottom sheet with Index V2 (`entry.jar` / `index-v1.jar`) verification, pre-pinned presets, and TOFU pinning for custom repos. |
| **GitHub** | Open-source apps straight from developers | Built-in catalog + custom repo bindings, optional regex asset filter, GraphQL batching, and token testing. |
| **GitLab** | Projects hosted on GitLab (Aurora Store, VLC, Briar) | Supports `gitlab.com`, self-hosted instances, and nested subgroups. |
| **Codeberg / Forgejo** | Community FOSS apps (e.g., Gadgetbridge) | Supports `codeberg.org`, self-hosted Forgejo instances, and optional access tokens. |

{% columns %}
{% column %}
**Deep dives**

- [F-Droid & Index V2 Repositories](fdroid-index-v2.md)
- [GitHub, GitLab & Codeberg Tokens](tokens.md)
{% endcolumn %}

{% column %}
**Verification**

- [SHA-256 & Signature Verification](../security/sha256-signature-verification.md)
{% endcolumn %}
{% endcolumns %}

## Direct In-App Downloads from APKMirror

When **Direct APKMirror Downloads** is enabled under **Setup ➔ APKMirror**, ApkUp resolves the download link in the background, downloads the APK or `.apkm` bundle directly inside the app, and installs it without forcing you through ad-heavy browser pages.

{% hint style="info" %}
If Cloudflare triggers an interactive check, ApkUp opens a compact **in-app WebView** first and only falls back to your system browser if needed.
{% endhint %}

## What is an "App Signature" and why does it matter?

Every Android app carries an invisible cryptographic seal from its developer: its **digital signature**.

- Android **only** allows an update if the new APK has the exact same signature as the installed app.
- **How ApkUp protects you:** ApkUp checks signatures during update discovery and again before installation (`minSdk`, `ABI`, and signing certificate), blocking tampered or mismatched updates before Android fails on them.

{% hint style="success" %}
Signature protection works regardless of which source delivered the file.
{% endhint %}

## Multi-Source Priority & Per-App Pinning

When an app offers updates on multiple sources simultaneously, ApkUp keeps your **Updates** list clean by showing each app once:

- **Global Source Priority:** Open **Setup ➔ Source Priority** and reorder sources via drag-and-drop or arrow buttons to choose your preferred default order.
- **Per-App Source Pinning:** In **Apps** or **Updates**, pin an individual app to a specific source (e.g., always prefer GitHub over Play Store). If the pinned source currently has no update, ApkUp automatically falls back to your global order.
- **Alternative Sources:** Tap any update card to view all other sources offering that update and switch with one tap.

## Guide: Linking a Custom GitHub, GitLab, or Codeberg Project

{% stepper %}
{% step %}
### Open the app

Open the **Apps** tab and tap the desired app.
{% endstep %}

{% step %}
### Choose Link Repository

Select **Link Repository (GitHub / GitLab / Codeberg)**.
{% endstep %}

{% step %}
### Paste the repository

Paste the full repository URL or shorthand (`owner/repo` for GitHub/Codeberg, `group/subgroup/project` for GitLab, plus custom host if self-hosted).
{% endstep %}

{% step %}
### Optionally add an asset regex

Optionally add an **APK Asset Regex** (with live test preview) if the release ships multiple APK variants, then tap **Save**.
{% endstep %}
{% endstepper %}

## Frequently Asked Questions (FAQ)

<details>
<summary>Why does ApkUp show a warning icon for a "Signature Conflict"?</summary>

Apps compiled by F-Droid use F-Droid's signing key, whereas GitHub or Play Store builds use the developer's or Google's key. Android forbids overwriting an app across different signing keys. Pick the matching source under **Alternative Sources**, or uninstall the existing app first if you want to switch signers.

</details>

<details>
<summary>Do I need a Google account for Play Store updates?</summary>

**No.** ApkUp uses anonymous guest sessions and never asks for your personal Google credentials.

</details>

<details>
<summary>Why does APKMirror sometimes open an in-app WebView or my browser?</summary>

APKMirror uses Cloudflare bot protection. When Cloudflare requires human verification, ApkUp opens an in-app WebView first (or falls back to your browser if running in the background) so you can still complete the download.

</details>

<details>
<summary>What are .apkm files and can ApkUp install them directly?</summary>

Yes! `.apkm` files are split APK bundles (base app + language/ABI/density splits). ApkUp extracts and installs all matching splits automatically.

</details>

<details>
<summary>How do I manage Alpha / Beta pre-releases (for apps and ApkUp itself)?</summary>

- **For Tracked Apps:** Open **Setup ➔ Include Pre-Releases** to enable individual channels (**Beta**, **RC**, **Alpha**, **Nightly**) globally, or override pre-release behavior per app inside its details sheet. By default, pre-releases are disabled.
- **For ApkUp Itself (Self-Updater):** Open **Setup ➔ About ➔ Receive beta updates** (disabled by default) to opt into ApkUp pre-release builds. Turning it off automatically returns you to the stable track with the next regular release.

</details>

<details>
<summary>Does ApkUp support self-hosted GitLab and Forgejo servers?</summary>

**Yes!** Both self-hosted GitLab (including nested subgroups) and self-hosted Forgejo instances over `https://` are supported when linking repositories.

</details>

## Related guides & troubleshooting

<table data-view="cards">
  <thead>
    <tr>
      <th></th>
      <th></th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Troubleshooting Source Errors</strong></td>
      <td>Solutions for DNS, Timeout, HTTP 401/403/429/404, Cloudflare, signature conflicts and asset matching.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_REFERENCE_EN/troubleshooting/source-errors">source-errors</a></td>
    </tr>
    <tr>
      <td><strong>F-Droid &#x26; Index V2 Repositories</strong></td>
      <td>Index V2, incremental diffs, presets, and TOFU pinning.</td>
      <td><a href="fdroid-index-v2.md">fdroid-index-v2.md</a></td>
    </tr>
    <tr>
      <td><strong>Configuring GitHub, GitLab &#x26; Codeberg Tokens</strong></td>
      <td>Raise rate limits and verify tokens live.</td>
      <td><a href="tokens.md">tokens.md</a></td>
    </tr>
    <tr>
      <td><strong>Shizuku &#x26; Background Installation</strong></td>
      <td>Silent installs and optional Root fallback.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_AUTOMATION_EN/shizuku/background-installation">background-installation</a></td>
    </tr>
  </tbody>
</table>

Looking for architectural internals, protocols, or security proofs? Explore the [Architecture & Internals](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_EN/) section.
