---
description: Umfassende Architektur-Dokumentation für Entwickler und Security-Reviewer zu Quellen, Kryptografie, WorkManager, CI/CD und Lizenzen.
icon: microchip
layout:
  width: wide
---

# Architektur & Interna

Technische Dokumentation und Sicherheitsnachweise für Entwickler, Mitwirkende und Security-Reviewer rund um **ApkUp** (<code class="expression">space.vars.latest_version</code> · mindestens <code class="expression">space.vars.min_android</code>).

<table data-view="cards">
  <thead>
    <tr>
      <th>Bereich</th>
      <th>Schwerpunkt</th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Quellen, Netzwerk &amp; Parsing</strong></td>
      <td>Parallele Quellenabfragen, <code>gplayapi</code>, Index-V2-Diffs, APKMirror-WebView und GraphQL-Batching.</td>
      <td><a href="update-sources-networking.md">sources</a></td>
    </tr>
    <tr>
      <td><strong>Installation, Shizuku, Root &amp; WorkManager</strong></td>
      <td>Download-Koordinator, 24h-Cache, <code>SessionInstaller</code> / Shizuku / <code>su</code> und Rollback-Sicherungen.</td>
      <td><a href="installation-shizuku-workmanager.md">install</a></td>
    </tr>
    <tr>
      <td><strong>Sicherheit, Kryptografie &amp; Datenschutz</strong></td>
      <td><code>ApkIntegrityVerifier</code>, Google Tink <code>AES-256-GCM</code>, Zip-Slip-Schutz, Tapjacking &amp; Redaction.</td>
      <td><a href="security-cryptography-privacy.md">security</a></td>
    </tr>
    <tr>
      <td><strong>Speicher, Sicherungen, Logs &amp; Widget</strong></td>
      <td><code>SecurePrefsStore</code>-Allowlist, Snapshot-Cache, Backup-Schema, <code>AppJournal</code> &amp; RemoteViews-Widget.</td>
      <td><a href="data-storage-backups-widget.md">storage</a></td>
    </tr>
    <tr>
      <td><strong>Build-System, R8 &amp; automatisierte Tests</strong></td>
      <td>Gradle-Setup, Debug- vs. R8-Release-Builds, Test-Suiten und <code>lintDebug</code>-Prüfungen.</td>
      <td><a href="build-system-r8-tests.md">build</a></td>
    </tr>
    <tr>
      <td><strong>CI/CD, Releases &amp; Prüfsummen</strong></td>
      <td>Pull-Request-Checks, kanonische Single-Artifact-<code>release.yml</code>, Mirrors und Self-Updater.</td>
      <td><a href="ci-cd-releases-checksums.md">cicd</a></td>
    </tr>
    <tr>
      <td><strong>Versionierung (Legacy vs. SemVer 2.0.0)</strong></td>
      <td><code>version.properties</code>, kurzer Git-Hash, <code>-build&lt;N&gt;</code>-Namen, Rangfolge &amp; Major-Regel.</td>
      <td><a href="versioning-semver.md">semver</a></td>
    </tr>
    <tr>
      <td><strong>UI, Barrierefreiheit &amp; Website</strong></td>
      <td>Material 3 Expressive, WCAG-2.2-Barrierefreiheit, Solar-Zeitplan und Astro-Website in 9 Sprachen.</td>
      <td><a href="ui-accessibility-website.md">ui</a></td>
    </tr>
    <tr>
      <td><strong>Lokalisierung, Weblate &amp; Assets</strong></td>
      <td>9-Sprachen-Parität, Hosted Weblate, Changelog-Parser, Fastlane-Metadaten &amp; adaptive SVGs.</td>
      <td><a href="localization-weblate.md">i18n</a></td>
    </tr>
    <tr>
      <td><strong>Lizenzen &amp; Drittanbieter-Hinweise</strong></td>
      <td><code>GPL-3.0-or-later</code>, APKUpdater-Basis, Weak-Copyleft-Grenzen und APK-Verteilungspflichten.</td>
      <td><a href="licensing.md">licensing</a></td>
    </tr>
  </tbody>
</table>
