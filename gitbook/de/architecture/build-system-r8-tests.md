---
description: Gradle-Build-Konfiguration, Debug- und Release-Varianten, R8-Shrinking, Android-Lint-Prüfungen und automatisierte Unit-Tests von ApkUp.
icon: hammer
---

# Build-System, R8 & automatisierte Tests

Diese Seite dokumentiert die Gradle-Build-Konfiguration von ApkUp, das R8-Shrinking, die Android-Lint-Prüfungen und die automatisierten Unit-Test-Suiten.

## Gradle & Build-Performance

ApkUp wird mit Kotlin, Jetpack Compose und Koin gebaut. Der Gradle-Build (`app/build.gradle.kts`) liest die SemVer-Felder und `VERSION_CODE` aus `version.properties`.

| Einstellung | Zweck |
| --- | --- |
| `kotlin.incremental=true` | Inkrementelle Kotlin-Kompilierung |
| `org.gradle.caching=true` | Configuration-/Build-Caching |
| `org.gradle.parallel=true` | Parallele Ausführung |

### Build-Varianten

{% tabs %}
{% tab title="debug" %}
Schneller Iterations-Build ohne R8.

- `applicationIdSuffix = ".debug"` (`com.apkup.debug`)
- `versionNameSuffix = "-debug"`
- Isolierte Compose-`@Preview`s unter `app/src/debug/kotlin/` (`AboutVersionBadgePreview.kt`)
{% endtab %}

{% tab title="release" %}
Vollständiges R8-Code-Shrinking/Obfuscation und Ressourcen-Shrinking.

- Signiert über den Release-Keystore (`local.properties` lokal bzw. CI-Secrets in `release.yml`)
- Reine `debug`-Previews sind ausgeschlossen
{% endtab %}
{% endtabs %}

## Automatisierte Test-Suite

Die Suite läuft mit `testDebugUnitTest` und umfasst 416+ Unit-Tests.

<details>
<summary>Testklassen und was sie prüfen</summary>

| Test | Prüft |
| --- | --- |
| `SelfUpdateRepositoryTest` & `SelfUpdateTest` | SemVer-2.0.0-Rangfolge (`alpha < beta < rc < stable`), Ignorieren der `+`-Build-Metadaten, Legacy-Tie-Breaker in `(...)` und das Zuordnen von `-build<N>`-Release-APK-Assets |
| `PrefsTest` | `PrefSlot`-Standardwerte, Persistenz über Backend-Neuinstanziierung hinweg und reaktive `StateFlow`-Emissionen |
| `ChangelogBottomSheetTest` | Parst monatliche Akkordeon-Abschnitte (`## Monat Jahr`), Release-Header (`### Datum \| Version \| Badge`), Pill-Typen (`Feature`, `Patch`, `Major`) und die verpflichtenden `> [Banner]`-Blöcke bei `.0`-Feature-Releases. Erzwingt Formatregeln für die Produktiv-Assets (`1.47_de.md`, `1.47_en.md`): keine abschließenden Doppelpunkte bei Eintragstiteln und keine Inline-Backticks in Beschreibungen |
| `AccessibilityAuditTest` | Vollständigkeit der Lokalisierung für Barrierefreiheits-Strings (`theme_a11y`, `a11y_accessible_ui_*`, `a11y_sun_*`, `onboarding_mode_*` usw.) in allen 9 Sprachen |
| Repository-, Integritäts- & Zustandstests | `ApkIntegrityVerifier`, `UpdatesUiState`, `SolarScheduleCalculator`, Quellen-Parser und Serialisierung der Sicherung |

</details>

## Statische Analyse & Website-Prüfung

- **`lintDebug`** erzwingt Sicherheit bei Android-Ressourcen, Layouts und APIs, darunter `UnusedResources` (verhindert tote Strings in 9 Sprachen) und `RemoteViewLayout` (stellt sicher, dass Widget-XMLs nur von `RemoteViews` unterstützte Views nutzen).
- **`website/scripts/check-a11y.mjs`** läuft als Teil der Website-Validierung und prüft alle 90 gebauten HTML-Seiten auf AA/AAA-Kontrast-Tokens und ARIA-Konformität.
