---
description: Jetpack Compose Material 3 Expressive Architektur, WCAG 2.2 AA/AAA Accessible Mode (a11yAccessibleUi), Solar-Theme und Astro-Website-Pipeline.
icon: palette
---

# UI, Barrierefreiheit & Website-Architektur

Diese Seite beschreibt ApkUps Jetpack-Compose-Architektur im Material 3 Expressive Design, den barrierefreien WCAG-2.2-AA/AAA-Modus (`a11yAccessibleUi`) sowie die Astro-Website-Pipeline.

## 1. Material 3 Expressive & adaptive Navigation

- **Theme-Tokens (`ApkUpTheme`):** Einheitliche Brand-Amber-Farbpalette mit sanftem Off-White-Hellmodus, optionalem Dynamic Color (Material You ab Android 12), Dunkel-/Hell-/System-Modi sowie reaktiven `Themer`-Flows.
- **Adaptives Grundgerüst:** Schwebende Kapsel-Navigationsleiste auf Smartphones und automatische `NavigationRail` auf breiteren Geräten/Tablets (`screenWidthDp >= 840`), einklappbare Scroll-Kopfzeilen, wellenförmige Fortschrittsanzeigen und `CustomTabsIntent`-Routing (bevorzugt zuerst passende native Apps).
- **Einheitliches Update-Kartenlayout:** Update-Karten nutzen durchgängig das vollständige Detail-Layout (`UpdateCard`) mit `TrustShieldBadge` (animierte Drehung bei erfolgreicher Verifizierung) und `MissingPreDownloadHashBadge` (`TooltipBox` + `PlainTooltip`, sobald `expectedSha256` fehlt).

## 2. WCAG 2.2 Accessible Mode (`a11yAccessibleUi` & `THEME_ACCESSIBILITY`)

{% columns %}
{% column %}
### Barrierefreier UI-Modus (`ApkUpTheme.isAccessibleUi`)

- Ersetzt die schwebende Kapselleiste auf Smartphones durch eine feste, nicht überlappende `AccessibleDockedBottomBar`, bei der Zähler-Badges sauber neben dem Symbol sitzen.
- Aktiviert `AccessibleTypography` (mindestens 13 sp für Informationstexte) und schaltet dekorative Animationen ab (`ApkUpTheme.isReducedMotion`), während haptisches Feedback erhalten bleibt.
- Erzwingt einspaltige Listen in **Apps** und **Updates**, mehrzeilige `FlowRow`-Filterchips (`48.dp` Mindest-Touch-Ziel), beschriftete Scroll-nach-oben/unten-Steuerungen, explizite 1-Tipp-**Auswählen**-Buttons auf Karten sowie getrennte **Alle aktualisieren**- und **Weitere Aktionen**-Schaltflächen.
- Nutzt `LiveRegionMode.Polite` für Statuszusammenfassungen, `heading()`-Semantik für Überschriften, vertikal gestapelte Bestätigungsbuttons und greifbalkenfreie barrierefreie Bottom-Sheets (`HiddenAppsBottomSheet`, `IgnoredVersionsBottomSheet`, `ChangelogBottomSheet`).
{% endcolumn %}

{% column %}
### Kontrastreiches Solar-Theme (`THEME_ACCESSIBILITY`)

- Gesteuert durch `SolarScheduleCalculator` mit den Sub-Modi `Auto` (Sonnenaufgang/-untergang), `Light` und `Dark`, `-15 Min.` / `+15 Min.`-Schnellschritten sowie eigener Uhrzeitwahl per `TimePickerDialog`.
- Pausiert bei aktivem `a11yAccessibleUi` automatisch Dynamic Color, damit garantierte Hochkontrast-Verhältnisse niemals durch Hintergrundfarben verwässert werden.
{% endcolumn %}
{% endcolumns %}

## 3. Astro-Website (`website/`) & `check-a11y.mjs`

- **9-sprachige statische Website (`docs/`):** Gebaut mit Astro für `en`, `de`, `es`, `fr`, `it`, `ja`, `pt`, `ru` und `zh-rCN`, inklusive eigener `/accessibility/`-Erklärung.
- **3-Wege-WCAG-AAA-Solar-Umschalter:** Unterstützt `Auto / Light / Dark` mit `>= 7:1` AAA-Kontrast-Tokens, sauberer ARIA-Landmark-/Dialog-Semantik und responsive Reflow ab 320 px.
- **Automatisiertes Qualitätstor (`website/scripts/check-a11y.mjs`):** Prüft alle 90 erzeugten HTML-Seiten auf AA/AAA-Kontraste, ARIA-Attribute, Überschriften-Hierarchie und Semantik.

- **Benutzer-Anleitung:** [Barrierefreiheit & Accessible Mode](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/getting-started/accessibility) · **Vollständige Erklärung:** [`ACCESSIBILITY.md`](https://github.com/DurchEins/apkup/blob/main/ACCESSIBILITY.md)
