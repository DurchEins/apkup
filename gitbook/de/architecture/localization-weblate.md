---
description: 34-sprachige Lokalisierung (strings.xml & Astro i18n), AppLocaleManager, Hosted Weblate, In-App-Changelog-Parser, Fastlane-Metadaten und adaptive SVGs.
icon: language
---

# Lokalisierung, Weblate & Assets

Diese Seite beschreibt ApkUps 34-sprachige Lokalisierungsarchitektur, die Weblate-Synchronisierung, die Struktur der In-App-Changelog-Assets sowie Vektor-/SVG-Grafiken.

## 1. 34-Sprachen-Lokalisierung (`strings.xml` & `website/src/i18n/`)

- **Unterstützte Sprachen (34 Locales):** Englisch (`values`), Deutsch (`values-de`), Spanisch (`values-es`), Französisch (`values-fr`), Ungarisch (`values-hu`), Italienisch (`values-it`), Japanisch (`values-ja`), Portugiesisch (`values-pt`), Russisch (`values-ru`), Vereinfachtes Chinesisch (`values-zh-rCN`) sowie 24 weitere europäische Sprachen (`bg`, `ca`, `cs`, `da`, `el`, `et`, `fi`, `ga`, `hr`, `is`, `lt`, `lv`, `mt`, `nb`, `nl`, `pl`, `ro`, `sk`, `sl`, `sq`, `sr`, `sv`, `tr`, `uk`).
- **Durchsuchbare Sprachauswahl & Android-13+-`LocaleManager`:** `AppLanguageBottomSheet` bietet eine Live-Suche und zeigt Eigennamen samt lokalisiertem Untertitel an; `AppLocaleManager` nutzt nativ `LocaleManager` ab API 33 (inklusive HyperOS-3-Unterstützung) sowie `attachBaseContext` für API 29–32.
- **Hosted-Weblate-Anbindung:** Community-Übersetzungen fließen über [Hosted Weblate](https://hosted.weblate.org/engage/apkup/) ein, während Entwickler-PRs alle 34 `strings.xml`-Dateien und `website/src/i18n/*.json` synchron halten.
- **Automatisierte Paritätsprüfungen:** `AccessibilityAuditTest` (über alle 34 Sprachen) und `lintDebug` (`UnusedResources` / fehlende Übersetzungen) sichern die String-Konsistenz über alle Sprachpakete hinweg ab.

## 2. In-App-Changelog-Asset-Pipeline (`app/src/main/assets/changelog/`)

- **Meilenstein-Dateipaare:** Jeder Minor-Meilenstein führt genau ein Paar `<Major>.<Minor>_de.md` und `<Major>.<Minor>_en.md` (z. B. `1.47_de.md` und `1.47_en.md`), während ältere Meilenstein-Dateien konsequent entfernt werden.
- **Parser (`ChangelogBottomSheet.kt`):**
  - Gruppiert Releases unter aufklappbare Monats-Überschriften (`## Monat Jahr`) anhand echter Git-Release-Daten.
  - Parst Release-Kopfzeilen (`### Datum | Version | Badge`), optionale Highlight-Banner (`> [Banner] Titel | Badge`), Hauptpunkte (`- **Titel** Beschreibung`) sowie Unterpunkte (`- ↳ **Titel** Beschreibung`).
  - Bereinigt versehentliche Inline-Markdown-Zeichen (`cleanInlineMarkdown`), damit UI-Texte sauber bleiben.

## 3. Metadaten & Vektor-Assets

- **Fastlane-Store-Metadaten (`fastlane/metadata/android/`):** Pflegt `title.txt`, `short_description.txt`, `full_description.txt`, Release-Notes und Screenshots für Store- und Mirror-Plattformen.
- **Adaptive Dark/Light-SVGs (`.github/assets/`):** Die `README.md` bindet über `<picture>`-Elemente und `prefers-color-scheme`-Media-Queries gestochen scharfe Banner, Trennlinien und Footer-Pills für Hell- und Dunkelmodus ein.
