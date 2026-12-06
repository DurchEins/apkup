---
description: "Zentrale Wissensdatenbank für ApkUp: Multi-Quellen-Updates, Shizuku-Automatisierung, SHA-256-Prüfung, Architektur und Fehlerbehebung."
icon: book-open
layout:
  width: wide
---

# Überblick & Schnellstart

Willkommen in der offiziellen Dokumentation zu **ApkUp** (<code class="expression">space.vars.latest_version</code> · Build <code class="expression">space.vars.version_code</code>) – dem zu 100 % offenen, datenschutzfreundlichen Android-App-Updater mit Kotlin, Jetpack Compose und Material 3 Expressive.

{% include ".gitbook/includes/download-buttons.md" %}

## Dokumentation entdecken

<table data-view="cards">
  <thead>
    <tr>
      <th>Bereich</th>
      <th>Inhalte</th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Benutzerhandbuch &amp; Quellen</strong></td>
      <td>Google Play, APKMirror, F-Droid Index V2, GitHub, GitLab &amp; Codeberg einrichten, Tokens hinterlegen und SHA-256 prüfen.</td>
      <td><a href="sources/update-sources.md">sources</a></td>
    </tr>
    <tr>
      <td><strong>Automatisierung &amp; Power-User</strong></td>
      <td>Stille Hintergrundinstallation per Shizuku oder Root (<code>su</code>), Presets, Beobachten, Rollbacks und Obtainium-/ObtainX-Sync.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_AUTOMATION_DE/">automation</a></td>
    </tr>
    <tr>
      <td><strong>Architektur &amp; Interna</strong></td>
      <td>Einblicke in Google Tink AES-256-GCM, Signaturprüfung, WorkManager, CI/CD, SemVer, Tests und Lizenzierung.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_ARCHITECTURE_DE/">architecture</a></td>
    </tr>
    <tr>
      <td><strong>Referenz &amp; OpenAPI</strong></td>
      <td>Lösungen für Quellenfehler, aufklappbare FAQ sowie OpenAPI-Katalog der von ApkUp genutzten HTTP-Endpunkte.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_REFERENCE_DE/">reference</a></td>
    </tr>
    <tr>
      <td><strong>Änderungsprotokoll</strong></td>
      <td>Chronologische Release-Historie mit Highlights und Patch-Notizen ab v1.26.0-Beta.</td>
      <td><a href="https://app.gitbook.com/s/XSPACE_CHANGELOG_DE/">changelog</a></td>
    </tr>
  </tbody>
</table>

## Einstiegspfade

{% columns %}
{% column %}
### Erste Schritte

- [Unbekannte Apps installieren](getting-started/installing-unknown-apps.md) — Berechtigung *Aus dieser Quelle zulassen* sauber aktivieren.
- [Googles 24-Stunden-Sperre & Keep Android Open](getting-started/google-24h-lock.md) — Apps nicht verifizierter Entwickler dauerhaft freigeben.
- [Barrierefreiheit & Accessible Mode](getting-started/accessibility.md) — WCAG-2.2-orientierter Barrierefreiheits-Modus & Solar-Theme.
{% endcolumn %}

{% column %}
### Quellen & Sicherheit

- [Update-Quellen & Signaturschutz](sources/update-sources.md) — Quellen-Priorität, Pinning und eigene Repository-Links.
- [F-Droid & Index-V2-Repositories](sources/fdroid-index-v2.md) — Streaming-Index-V2, offizielle Presets und TOFU-Pinning.
- [GitHub-, GitLab- & Codeberg-Token](sources/tokens.md) — GitHub-Kontingent von 60 auf 5.000 Anfragen/Stunde anheben.
- [SHA-256 & Signaturprüfung](security/sha256-signature-verification.md) — Lokale APKs unter Windows, Linux oder macOS verifizieren.
{% endcolumn %}
{% endcolumns %}

## Projekt-Links

- [ApkUp GitHub-Repository](https://github.com/DurchEins/apkup) · [GitLab-Mirror](https://gitlab.com/DurchEins1/apkup)
- [Aktuelle Releases & Prüfsummen](https://github.com/DurchEins/apkup/releases/latest) · [Zapstore](https://zapstore.dev/apps/com.apkup)
- [Fehler melden oder Feature wünschen](https://github.com/DurchEins/apkup/issues)
- [Sicherheitsrichtlinie (`SECURITY.md`)](https://github.com/DurchEins/apkup/blob/main/SECURITY.md) · [Erklärung zur Barrierefreiheit (`ACCESSIBILITY.md`)](https://github.com/DurchEins/apkup/blob/main/ACCESSIBILITY.md) · [Lizenzen](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_DE/licensing)
