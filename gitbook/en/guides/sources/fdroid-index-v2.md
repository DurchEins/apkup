---
description: F-Droid, IzzyOnDroid, and custom HTTPS repositories with Index V2 incremental diffs, JAR signature verification, and TOFU pinning.
icon: box-archive
---

# F-Droid & Index V2 Repositories

Starting with **v1.40.0+**, ApkUp upgrades its F-Droid and community repository processing to the modern **F-Droid Index V2** specification (`index-v2.json`). This brings dramatic improvements in network efficiency, memory usage, and update accuracy.

{% hint style="info" %}
Looking for F-Droid, IzzyOnDroid, or Codeberg error solutions? Jump to [Troubleshooting Source Errors](https://app.gitbook.com/s/YH0kNaYk96prQogh7Fvq/troubleshooting/source-errors#8-f-droid--izzyondroid--codeberg--forgejo-issues).
{% endhint %}

## 1. What is F-Droid Index V2?

The F-Droid Index V2 format is the next-generation metadata catalog for Android open-source repositories. Instead of relying on monolithic, memory-intensive XML archives, Index V2 distributes repository manifests formatted as streamlined JSON objects (`index-v2.json`), partitioned by application packages and cryptographic release signatures.

## 2. Why the Upgrade from Index V1 (`index.xml`)?

Prior to v1.40, repository metadata was parsed from legacy `index.jar` / `index.xml` feeds, which required loading huge XML trees on mobile devices.

{% columns %}
{% column %}
### Legacy Index V1 (`index.xml`)

- **High RAM & CPU consumption:** Parsing a 30+ MB uncompressed XML file required tens of megabytes of heap allocation and could cause stutter on mid-range devices.
- **Slow cold checks:** Reading XML tags sequentially slowed down background checks.
- **Bandwidth waste:** Entire catalogs had to be parsed even if only a few packages changed.
{% endcolumn %}

{% column %}
### Index V2 in ApkUp

- **Streaming JSON parser:** ApkUp streams `index-v2.json` directly from the network without allocating huge string buffers into RAM.
- **Incremental diffs & caching:** Uses `ETag`, `Last-Modified`, and signed Index-V2 diffs (`RFC 7396` JSON Merge Patch with mandatory SHA-256 verification), automatically falling back to full `index-v2.json` when needed.
- **Instant package matching:** Direct hashmap lookup matching your device's installed package names in milliseconds.
{% endcolumn %}
{% endcolumns %}

## 3. Supported Community Repositories

ApkUp connects natively with major verified repositories inside a single unified repository manager:

<table data-view="cards">
  <thead>
    <tr>
      <th>Repository</th>
      <th>Role &amp; Focus</th>
      <th>Pinning Mode</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>IzzyOnDroid</strong> (<code>apt.izzysoft.de</code>)</td>
      <td>Curated open-source repository built directly from developer repos with original developer signatures.</td>
      <td>Pre-pinned built-in SHA-256</td>
    </tr>
    <tr>
      <td><strong>Official F-Droid</strong> (<code>f-droid.org</code>)</td>
      <td>Global FOSS repository built cleanly from source on F-Droid build servers.</td>
      <td>Pre-pinned built-in SHA-256</td>
    </tr>
    <tr>
      <td><strong>Official Project Presets</strong></td>
      <td>Ready-to-enable profiles for <strong>NewPipe Repo</strong> (<code>archive.newpipe.net</code>), <strong>microG Repo</strong> (<code>microg.org</code>), and <strong>Guardian Project</strong> (<code>guardianproject.info</code>).</td>
      <td>Pre-pinned built-in SHA-256</td>
    </tr>
    <tr>
      <td><strong>Custom HTTPS Repos</strong></td>
      <td>Any repository implementing F-Droid Index V2 (<code>entry.jar</code> / <code>index-v2.json</code>) or Index V1 (<code>index-v1.jar</code>).</td>
      <td>Explicit SHA-256 or automatic TOFU</td>
    </tr>
  </tbody>
</table>

## 4. Managing Built-in & Custom F-Droid Repositories (v1.43.1+)

Starting with **v1.43.1** and refined in **v1.49.0** (<code class="expression">space.vars.latest_version</code>), all built-in and custom F-Droid repositories are managed in one unified bottom sheet in the Setup tab alongside automatic detection during Obtainium/ObtainX imports:

{% stepper %}
{% step %}
### Open F-Droid / IzzyOnDroid in Setup

In ApkUp, navigate to **Setup → Update Sources → F-Droid & IzzyOnDroid**, enable the toggle, and tap the row to open the unified **F-Droid Repositories** bottom sheet.
{% endstep %}

{% step %}
### Review smart suggestions & presets

Main catalogs (**IzzyOnDroid**, **Official F-Droid**), your custom repositories, and enabled project repos are shown up front, while remaining inactive official project presets (**NewPipe Repo**, **microG**, **Guardian Project**) stay neatly collapsed until needed. Whenever a matching app (such as NewPipe or microG) is already installed, a banner at the top lets you enable its official repository in one tap. Tap any card to expand technical URLs and SHA-256 fingerprints, and rename custom repositories anytime using the edit icon.
{% endstep %}

{% step %}
### Add a custom HTTPS repository

Tap the add action and fill in:
- **Display Name:** Label shown inside ApkUp (optional).
- **Repository URL:** `https://...` endpoint (supports `/repo`, `/archive`, `/fdroid/archive`, or 1-tap `fdroidrepo://` / `fdroidrepos://` deep links and verified `https://durcheins.github.io/apkup/open/` App Links with `?fingerprint=…` opened straight into ApkUp via confirmation sheet).
- **SHA-256 Fingerprint (Optional):** 64-character hex signing fingerprint of the repository index certificate.

Tap **Save**. ApkUp validates the `https://` host and includes the repository in your next update scan.
{% endstep %}
{% endstepper %}

## 5. Security, Signing Keys & Fingerprint Verification

### Cryptographic JAR Verification & Optional TOFU Pinning

When fetching `entry.jar` (Index V2) or `index-v1.jar` (Index V1 fallback), ApkUp cryptographically verifies the JAR signature (`META-INF/*`) and enforces anti-rollback timestamp checks:

- **Explicitly Pinned Repositories:** Built-in presets and custom repositories with a 64-character SHA-256 fingerprint strictly enforce that exact X.509 signing certificate (fail-closed).
- **Trust-on-First-Use (TOFU) Pinning:** If you add a custom HTTPS repository without specifying a SHA-256 fingerprint, ApkUp verifies the signed `entry.jar` / `index-v1.jar` on the first successful sync, automatically pins its X.509 certificate fingerprint for all future checks, and displays a **TOFU-Pinned** badge in the repository sheet.

### Package Signature Isolation

F-Droid builds packages with its own official signing keys, while developers signing their own releases (or packages from IzzyOnDroid / GitHub) use developer private keys. ApkUp enforces **cryptographic signature matching** before recommending or installing any update to ensure that Android does not reject the package with an `INSTALL_FAILED_UPDATE_INCOMPATIBLE` error.

{% include "../.gitbook/includes/signature-protection.md" %}

## Related Guides

- [Update Sources & Signature Protection](update-sources.md)
- [GitHub, GitLab & Codeberg Tokens](tokens.md)
- [Troubleshooting Source Errors](https://app.gitbook.com/s/YH0kNaYk96prQogh7Fvq/troubleshooting/source-errors#8-f-droid--izzyondroid--codeberg--forgejo-issues)
