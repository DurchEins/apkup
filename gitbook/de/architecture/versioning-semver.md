---
description: Umstellung von der Legacy-Versionierung (<= v1.46.0) auf striktes SemVer 2.0.0 (ab v1.47.0), version.properties, -build<N> und Release-Regeln.
icon: tag
layout:
  width: wide
---

# Versionierung (Legacy vs. SemVer 2.0.0)

Diese Seite dokumentiert den Wechsel vom früheren Versionsschema (bis einschließlich `v1.46.0`) auf striktes **Semantic Versioning 2.0.0 (SemVer)** ab `v1.47.0`, inklusive Dateibenennung, Self-Updater-Rangfolge, Release-Bewertung und Branch-Isolation.

{% hint style="info" %}
Alle zuvor veröffentlichten Git-Tags und GitHub-Releases bis einschließlich `v1.46.0` bleiben vollständig unangetastet.
{% endhint %}

## 1. Legacy-Standard (bis `v1.46.0`) vs. SemVer 2.0.0 (`v1.47.0+`)

{% tabs %}
{% tab title="Vergleichstabelle" %}
| Aspekt | Legacy-Standard (bis `v1.46.0`) | SemVer-2.0.0-Standard (`v1.47.0+`) |
| :--- | :--- | :--- |
| **Git-Tag (Stable)** | `v1.46.0` | `vMAJOR.MINOR.PATCH` (z. B. `v1.47.0`) |
| **Git-Tag (Pre-Release)** | `v1.41.25-Beta` / `v1.45.0-beta.1` | `vMAJOR.MINOR.PATCH-beta.N` (z. B. `v1.47.0-beta.1`, `v1.47.0-beta.2`) |
| **Release-Titel (GitHub / GitLab)** | `v1.46.0` | `vMAJOR.MINOR.PATCH (VERSION_CODE)` / `vMAJOR.MINOR.PATCH-beta.N (VERSION_CODE)` |
| **Android `versionCode`** | Monoton steigende Ganzzahl (`1` .. `231`) | Strikt monoton steigend (`238`, `239`, ...) |
| **Android `versionName`** | `1.46.0 (231)` (bzw. `1.47.0-238` in CI) | `MAJOR.MINOR.PATCH[-beta.N]+VERSION_CODE.SHORT_GIT_HASH` (z. B. `1.47.0+238.74a9f8d`) |
| **Release-APK-Dateiname** | `ApkUp-v1.46.0-231.apk` | `ApkUp-v1.47.0-build238.apk` / `ApkUp-v1.47.0-beta.1-build238.apk` |
| **Single Source of Truth** | Fest in `app/build.gradle.kts` | Zentral in `version.properties` im Repo-Root |
{% endtab %}

{% tab title="Warum -build<versionCode>" %}
- Ein bloßes `-238` (wie `ApkUp-v1.47.0-238.apk`) kann von strengen SemVer-Parsern fälschlich als Pre-Release-Kennung interpretiert werden.
- Ein `+238` (wie `ApkUp-v1.47.0+238.apk`) wird beim Upload auf GitHub Releases automatisch in einen Punkt (`.`) umgewandelt.
- Das Format `-build<versionCode>` (`ApkUp-v1.47.0-build238.apk`) umgeht beide Probleme und bleibt auf GitHub, GitLab, Obtainium und in Shell-Skripten eindeutig.
{% endtab %}
{% endtabs %}

## 2. Single Source of Truth (`version.properties`) & CI-Dateinamen

- **Zentrale Konfiguration (`version.properties`):** Hält `VERSION_MAJOR`, `VERSION_MINOR`, `VERSION_PATCH`, `VERSION_PRE_RELEASE` und `VERSION_CODE` an einer einzigen Stelle, sodass weder `app/build.gradle.kts` noch `.github/workflows/release.yml` fragiles Regex-Parsing auf Kotlin-Buildskripten brauchen.
- **Automatischer Git-Commit-Hash:** Gradle (`app/build.gradle.kts`) liest `git rev-parse --short HEAD` über `providers.exec` (kompatibel mit dem Configuration Cache) und fällt außerhalb eines Git-Repositories sauber auf `nogit` zurück. Über `BUILD_NUMBER` lässt sich `VERSION_CODE` in CI bei Bedarf überschreiben.

## 3. In-App Self-Updater, Rangfolge & Abwärtskompatibilität

```mermaid
flowchart LR
    TAG["release.tag_name<br/>(v1.47.0 / v1.47.0-beta.1)"] --> PRE["SemVer 2.0.0 Rangfolge<br/>(ignoriert +build Metadaten)"]
    PRE --> ASSET["Auswahl .apk-Asset<br/>(ohne -debug / -unaligned)"]
    ASSET --> SHA["Prüfung asset.digest / .sha256<br/>+ Signaturzertifikat"]
```

- **Strikte SemVer-2.0.0-Rangfolge (`SelfUpdateRepository.kt`):**
  - Vorabversionen sortieren unterhalb stabiler Releases: `1.47.0-alpha.1` < `1.47.0-beta.1` < `1.47.0-beta.2` < `1.47.0-rc.1` < `1.47.0` < `2.0.0`.
  - Build-Metadaten hinter `+` (wie `+238.74a9f8d`) werden beim Versionsvergleich **ignoriert**.
  - Ältere geklammerte Build-Tie-Breaker (z. B. `1.39.3-Beta (148)` vs. `1.39.3-Beta (149)`) bleiben für Legacy-Releases unterstützt, während `-build<N>` im Dateinamen niemals als Pre-Release fehlgedeutet wird.
- **Geprüfte Abwärtskompatibilität (`v1.46.0` → `v1.47.0+`):**
  - Installierte `v1.46.0`-Builds werten `release.tag_name` (`v1.47.0` / `v1.47.0-beta.1`) aus – nicht den APK-Dateinamen – und wählen Assets rein über die Endung `.apk` (ohne `-debug.apk` und `-unaligned.apk`) von vertrauenswürdigen GitHub-Hosts samt `asset.digest` / `.sha256`.
  - Bestehende `v1.46.0`-Installationen finden, prüfen und installieren `ApkUp-v1.47.0-build238.apk` daher nahtlos ohne Migrationslücke.
- **UI- & Changelog-Unterstützung:**
  - `ChangelogBottomSheet.kt` entfernt `+...`-Metadaten vor dem Auflösen der Meilenstein-Dateien (`1.47`) und Badges (`Major-Update`, `Feature-Update`, `Patch & Bugfix`).
  - `SettingsScreen.kt` zeigt kompakte `ApkUp • v<Major>.<Minor>.<Patch> (<versionCode>)`-Kopfzeilen (`AboutHeaderVersionRow` & `CopyableVersionBadge`) und unterstützt Tap-to-Copy für den kompletten SemVer-String (`v<VERSION_NAME> (Build <VERSION_CODE>)` analog zur Android App-Info).

## 4. Release-Bewertungsregeln (Conventional Commits & zweistufiges Major)

Vor jedem Release werden alle Commits seit dem letzten Git-Tag (`git log <last-tag>..HEAD`) objektiv ausgewertet (unterstützt durch `VERSIONING.md` und `scripts/suggest-version.ps1`):

1. **PATCH (`x.y.Z`):** Ausschließlich `fix:`, Security-Patches, Übersetzungen, Dokumentation oder Wartungsaufgaben.
2. **MINOR (`x.Y.0`):** Mindestens ein abwärtskompatibler `feat:`-Commit. Bei `.9` oder `.99` erfolgt **kein** automatischer Major-Sprung.
3. **MAJOR (`X.0.0`) — Zweistufige Prüfung:**
   - **Pflicht-Major:** Sofort ausgelöst durch `feat!:` / `BREAKING CHANGE:` oder echte Inkompatibilitäten (inkompatible Backups/Datenbanken, Wegfall einer Kernquelle, größerer `minSdk`-Sprung oder gebrochener Signatur-/Updatepfad).
   - **Meilenstein-Major (nur Vorschlag):** Wird explizit als Option neben Minor vorgeschlagen bei komplettem UI-/Navigations-Redesign, Neuentwicklung einer Kern-Engine oder bewusstem Relaunch – niemals eigenmächtig ohne Maintainer-Freigabe.
4. **Unabhängigkeit von vorbereiteten Entwürfen:** Vorab eingetragene Versionsnummern in Changelog-Entwürfen, `README.md`, `SECURITY.md` oder Website-Metadaten beeinflussen die Versionsentscheidung niemals; bei einem Major-Sprung werden sie einfach angepasst.

## 5. Entwickler-Workflow: `-Latest`-Artefakte & Worktrees

- **Kanonisches Release vs. `-Latest`:** Offizielle Releases folgen dem Single-Artifact-Prinzip über `release.yml`. Lokale und Mirror-Builds nutzen `ApkUp-v<Major>.<Minor>.<Patch>-build<versionCode>-Latest.apk` und benennen das vorherige `-Latest`-Artefakt in `ApkUp-v<Major>.<Minor>.<Patch>-(<versionCode>).apk` um.
- **Branch- & Worktree-Isolation:** Feature- und Fix-Branches entstehen ab `main` und gelangen nach grünem `Android CI` (`lintDebug`, `testDebugUnitTest`, `assembleDebug`) per Pull Request dorthin. Experimentelle Nebenprojekte (`experiment/*`) bleiben streng in eigenen Worktrees isoliert: Sie dürfen sich Änderungen aus `main` holen, aber niemals ungefragt `main` verändern oder dorthin mergen.

- **Verwandt:** [CI/CD, Single-Artifact-Releases & Prüfsummen](ci-cd-releases-checksums.md) · [`VERSIONING.md`](https://github.com/DurchEins/apkup/blob/main/VERSIONING.md)
