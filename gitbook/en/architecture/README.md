---
description: Comprehensive architectural documentation for contributors and security reviewers covering sources, crypto, WorkManager, CI/CD, and licensing.
icon: microchip
layout:
  width: wide
---

# Architecture & Internals

Engineering and security documentation for developers, contributors, and security reviewers targeting **ApkUp** (<code class="expression">space.vars.latest_version</code> · minimum <code class="expression">space.vars.min_android</code>).

<table data-view="cards">
  <thead>
    <tr>
      <th>Module</th>
      <th>Architecture Scope</th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Sources, Networking &amp; Parsing</strong></td>
      <td>Concurrent source aggregation, <code>gplayapi</code>, Index-V2 diffs, APKMirror WebView, and GraphQL batching.</td>
      <td><a href="update-sources-networking.md">sources</a></td>
    </tr>
    <tr>
      <td><strong>Installation, Shizuku, Root &amp; WorkManager</strong></td>
      <td>Download coordinator, 24h cache, <code>SessionInstaller</code> / Shizuku / <code>su</code> pipeline, and rollbacks.</td>
      <td><a href="installation-shizuku-workmanager.md">install</a></td>
    </tr>
    <tr>
      <td><strong>Security, Cryptography &amp; Privacy</strong></td>
      <td><code>ApkIntegrityVerifier</code>, Google Tink <code>AES-256-GCM</code>, Zip-Slip bounds, Tapjacking &amp; log redaction.</td>
      <td><a href="security-cryptography-privacy.md">security</a></td>
    </tr>
    <tr>
      <td><strong>Storage, Backups, Logs &amp; Widget</strong></td>
      <td><code>SecurePrefsStore</code> allowlist, snapshot cache, backup schema, <code>AppJournal</code>, and RemoteViews widget.</td>
      <td><a href="data-storage-backups-widget.md">storage</a></td>
    </tr>
    <tr>
      <td><strong>Build System, R8 &amp; Automated Tests</strong></td>
      <td>Gradle config, Debug vs. R8 Release builds, unit test suites, and <code>lintDebug</code> checks.</td>
      <td><a href="build-system-r8-tests.md">build</a></td>
    </tr>
    <tr>
      <td><strong>CI/CD, Releases &amp; Checksums</strong></td>
      <td>Pull Request checks, canonical single-artifact <code>release.yml</code>, mirrors, and self-updater verification.</td>
      <td><a href="ci-cd-releases-checksums.md">cicd</a></td>
    </tr>
    <tr>
      <td><strong>Versioning (Legacy vs. SemVer 2.0.0)</strong></td>
      <td><code>version.properties</code>, short Git hash, <code>-build&lt;N&gt;</code> assets, precedence &amp; two-stage Major rule.</td>
      <td><a href="versioning-semver.md">semver</a></td>
    </tr>
    <tr>
      <td><strong>UI, Accessibility &amp; Website</strong></td>
      <td>Material 3 Expressive, WCAG 2.2 Accessible Mode, Solar scheduler, and Astro 9-language docs site.</td>
      <td><a href="ui-accessibility-website.md">ui</a></td>
    </tr>
    <tr>
      <td><strong>Localization, Weblate &amp; Assets</strong></td>
      <td>9-locale parity, Hosted Weblate, changelog parser, Fastlane store metadata &amp; adaptive SVGs.</td>
      <td><a href="localization-weblate.md">i18n</a></td>
    </tr>
    <tr>
      <td><strong>Licensing &amp; Third-Party Notices</strong></td>
      <td><code>GPL-3.0-or-later</code>, APKUpdater heritage, weak-copyleft boundaries, and APK distribution duties.</td>
      <td><a href="licensing.md">licensing</a></td>
    </tr>
  </tbody>
</table>
