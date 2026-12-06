---
description: GitHub-Actions-CI/CD-Workflows, die Single-Artifact-Release-Pipeline, Signatur-Fingerabdruck, SHA256SUMS-Prüfsummen und Mirror-Verteilung.
icon: rocket
---

# CI/CD, Single-Artifact-Releases & Prüfsummen

Diese Seite dokumentiert die GitHub-Actions-CI/CD-Workflows von ApkUp, die Versionierungsregeln, Signatur- und Prüfsummenprüfung sowie die Mirror-Verteilung.

## Striktes Semantic Versioning 2.0.0 (`version.properties`)

- **Single Source of Truth (`version.properties`):** Definiert zentral `VERSION_MAJOR`, `VERSION_MINOR`, `VERSION_PATCH`, `VERSION_PRE_RELEASE` und den streng monotonen `VERSION_CODE` (`versionCode`).
- **Git-Tags & Release-Titel:** Reine SemVer-Tags (`vMAJOR.MINOR.PATCH` bzw. `vMAJOR.MINOR.PATCH-beta.N`, z. B. `v1.47.0` / `v1.47.0-beta.1`); GitHub- und GitLab-Release-Titel nutzen `vMAJOR.MINOR.PATCH (VERSION_CODE)` (z. B. `v1.47.0 (238)`). Legacy-Tags bis `v1.46.0` bleiben unverändert.
- **Android-`versionName`:** `MAJOR.MINOR.PATCH[-beta.N]+VERSION_CODE.SHORT_GIT_HASH` (z. B. `1.47.0+238.74a9f8d`, mit Fallback `nogit` außerhalb von Git).
- **Rangfolge & 2-stufige Major-Regel (`VERSIONING.md`):** Build-Metadaten nach `+` werden beim SemVer-Vergleich ignoriert; Pre-Releases folgen `alpha < beta < rc < stable`. `PATCH` umfasst Fixes/Doku/Wartung, `MINOR` abwärtskompatible Features, und `MAJOR` folgt der 2-stufigen Regel (verpflichtend bei Breaking Changes oder als vom Nutzer freigegebener Meilenstein-Major, stets unabhängig von vorab gepflegten Versionsnummern in der Dokumentation über `scripts/suggest-version.ps1` bewertet).
- **Mehrstellige Zahlen:** `SelfUpdateRepository.kt`, `SettingsScreen.kt` (inkl. Tap-to-Copy) und `ChangelogBottomSheet.kt` verarbeiten mehrstellige Segmente und vollständige SemVer-Strings sauber.

Details: [Versionierung (Legacy vs. SemVer 2.0.0)](versioning-semver.md).

## Pull Request & CI-Gates (`Android CI`)

- **Branch- & PR-Ablauf:** Features und Fixes werden auf eigenen lokalen Branches ab `main` entwickelt (ohne `main` von experimentellen `experiment/*`-Branches aus zu mergen oder zu verändern), nach GitHub (`DurchEins/apkup`) gepusht und per Pull Request (`Squash and merge`) gemergt, sobald alle CI-Prüfungen bestanden sind.
- **Automatische Prüfungen:** Jeder PR führt `lintDebug`, `testDebugUnitTest` und `assembleDebug` aus (bei Website-Änderungen zusätzlich `website/scripts/check-a11y.mjs`).
- **Debug-Parallelität:** Debug-Builds nutzen `applicationIdSuffix = ".debug"` (`com.apkup.debug` / **ApkUp Debug**), sodass Entwicklungs-Builds parallel zum produktiven `com.apkup`-Release getestet werden können.

## Single-Artifact-Release-Pipeline (`release.yml`)

```mermaid
flowchart LR
    A[Tag vMAJOR.MINOR.PATCH] --> B[release.yml auf GitHub Actions]
    B --> C[Signierte APK mit Release-Key]
    C --> D[SHA256SUMS]
    C --> E[GitHub Releases + ApkUp-Website]
    E --> F[GitLab, Zapstore, itch.io, APKPure, Appteka, Komi Store]
    E --> G[In-App SelfUpdateRepository]
    D --> G
```

- **Kanonisches Binary:** Die von GitHub Actions (`release.yml`) gebaute, signierte APK ist das **einzige kanonische Release-Artefakt** (`ApkUp-v<Major>.<Minor>.<Patch>-build<versionCode>.apk` bzw. `ApkUp-v<Major>.<Minor>.<Patch>-beta.<N>-build<versionCode>.apk`, damit `-build<N>` nie als Pre-Release fehlinterpretiert wird).
- **Prüfung des Signatur-Fingerabdrucks:** Jede offizielle APK ist mit dem Release-Key von ApkUp signiert (`8e9b512371ee965afc7cc91f23490d3a514623b90d483e638bba8a070a2170b4` SHA-256).
- **Prüfsummen & Mirrors:** `SHA256SUMS`-Digests werden zusammen mit dem Binary auf GitHub Releases und der ApkUp-Website veröffentlicht und sorgen für identische SHA-256- und VirusTotal-Hashes auf GitLab Releases, Zapstore, itch.io, APKPure, Appteka und Komi Store.
- **In-App-Selbstupdate (`SelfUpdateRepository`):** Prüft GitHub Releases (standardmäßig nur stabile Versionen, mit optionalem Beta-Kanal-Schalter unter Setup → Über), und verifiziert vor der Installation `SHA256SUMS` sowie die Fingerabdrücke des Signaturzertifikats.

{% hint style="info" %}
**Neueste Releases:** [GitHub Releases](https://github.com/DurchEins/apkup/releases). Versionierungsdetails: [Versionierung (Legacy vs. SemVer 2.0.0)](versioning-semver.md). Tipp: Hänge `.patch` oder `.diff` an eine GitHub-Commit- oder PR-URL an, um eine Klartextansicht zu erhalten.
{% endhint %}
