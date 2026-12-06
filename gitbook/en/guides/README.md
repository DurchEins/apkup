---
description: "Central knowledge base for ApkUp: multi-source Android updates, Shizuku automation, SHA-256 verification, architecture, and troubleshooting."
icon: book-open
layout:
  width: wide
---

# Overview & Quick Start

Welcome to the official documentation for **ApkUp** (<code class="expression">space.vars.latest_version</code> · Build <code class="expression">space.vars.version_code</code>) — a 100% open-source, privacy-first Android app updater built with Kotlin, Jetpack Compose, and Material 3 Expressive.

{% include ".gitbook/includes/download-buttons.md" %}

## Explore the Documentation

<table data-view="cards">
  <thead>
    <tr>
      <th>Section</th>
      <th>What you will find</th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>User Guides &amp; Sources</strong></td>
      <td>Configure Google Play, APKMirror, F-Droid Index V2, GitHub, GitLab &amp; Codeberg, tokens, and SHA-256 verification.</td>
      <td><a href="sources/update-sources.md">sources</a></td>
    </tr>
    <tr>
      <td><strong>Automation &amp; Power Users</strong></td>
      <td>Silent background installs with Shizuku or Root (<code>su</code>), presets, Watchlist, rollbacks, and Obtainium / ObtainX migration.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_AUTOMATION_EN/">automation</a></td>
    </tr>
    <tr>
      <td><strong>Architecture &amp; Internals</strong></td>
      <td>Deep dives into Tink AES-256-GCM cryptography, signature verification, WorkManager, CI/CD, SemVer, tests, and licensing.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_ARCHITECTURE_EN/">architecture</a></td>
    </tr>
    <tr>
      <td><strong>Reference &amp; OpenAPI</strong></td>
      <td>Troubleshooting source errors, expandable FAQ, and OpenAPI schema of upstream endpoints ApkUp reads.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_REFERENCE_EN/">reference</a></td>
    </tr>
    <tr>
      <td><strong>Changelog</strong></td>
      <td>Chronological release timeline with feature highlights and patch notes from v1.26.0-Beta onward.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_CHANGELOG_EN/">changelog</a></td>
    </tr>
  </tbody>
</table>

## Quick Start Paths

{% columns %}
{% column %}
### First-Time Setup

- [Installing Unknown Apps](getting-started/installing-unknown-apps.md) — Enable *Allow from this source* cleanly on Android.
- [Google's 24h Lock & Keep Android Open](getting-started/google-24h-lock.md) — Authorize unverified developer packages via *Allow indefinitely*.
- [Accessibility & Accessible Mode](getting-started/accessibility.md) — One-tap WCAG 2.2 AA/AAA-oriented UI and high-contrast Solar theme.
{% endcolumn %}

{% column %}
### Sources & Security

- [Update Sources & Signature Protection](sources/update-sources.md) — Multi-source priority, pinning, and custom repo links.
- [F-Droid & Index V2 Repositories](sources/fdroid-index-v2.md) — Streaming Index V2 catalogs, official presets, and TOFU pinning.
- [GitHub, GitLab & Codeberg Tokens](sources/tokens.md) — Boost GitHub from 60 to 5,000 req/hr and inspect live quotas.
- [SHA-256 & Signature Verification](security/sha256-signature-verification.md) — Verify local APKs on Windows, Linux, or macOS.
{% endcolumn %}
{% endcolumns %}

## Project Resources

- [ApkUp GitHub Repository](https://github.com/DurchEins/apkup) · [GitLab Mirror](https://gitlab.com/DurchEins1/apkup)
- [Latest Releases & Checksums](https://github.com/DurchEins/apkup/releases/latest) · [Zapstore](https://zapstore.dev/apps/com.apkup)
- [Report a Bug or Request a Feature](https://github.com/DurchEins/apkup/issues)
- [Security Policy (`SECURITY.md`)](https://github.com/DurchEins/apkup/blob/main/SECURITY.md) · [Accessibility Statement (`ACCESSIBILITY.md`)](https://github.com/DurchEins/apkup/blob/main/ACCESSIBILITY.md) · [Licensing](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_EN/licensing)
