---
description: Verschlüsselte Einstellungen (SecurePrefsStore), JSON-Backup-Schema (ApkUpBackupConfig), bereinigte AppJournal-Logs und RemoteViews-Widget.
icon: database
---

# Speicher, Sicherungen, Logs & Widget

Diese Seite beschreibt ApkUps verschlüsselten Einstellungs-Speicher, das JSON-Backup-Schema, die bereinigte Diagnose-Protokollierung sowie das Startbildschirm-Widget für Updates (Vorschau).

## 1. Verschlüsselte Präferenzen (`Prefs.kt` & `SecurePrefsStore.kt`)

- **Slot-basierte Abstraktion:** `Prefs.kt` stellt typsichere `PrefSlot<T>`- und `StateFlow`-Zugriffe auf Basis von `TinkSecurePrefsBackend` (`AES-256-GCM`) bereit.
- **Strenge Allowlist:** `SecurePrefsStore.kt` pflegt eine explizite Schlüssel-Allowlist, damit unbekannte Schlüssel aus nicht vertrauenswürdigen Quellen weder gespeichert noch eingelesen werden können.
- **Snapshot-Cache (`CachedUpdateSnapshot`):** Speichert die zuletzt gefundene Update-Liste samt `timestampMillis` lokal, damit der Tab **Updates**, Benachrichtigungen und das Widget sofort ohne erneute Netzwerkanfragen rendern.

{% include ".gitbook/includes/encrypted-tokens.md" %}

## 2. Einstellungs-Backup & Wiederherstellung (`ApkUpBackupConfig`)

- **Versioniertes JSON-Schema (`CURRENT_SCHEMA_VERSION`):** `SettingsViewModel` exportiert und importiert `ApkUpBackupConfig` über das Android Storage Access Framework (SAF) – inklusive Quellschaltern, Quellen-Priorität, angepinnten Quellen, ignorierten Apps/Versionen (`IgnoredVersionEntry`, dedupliziert per `id_packageName_versionCode`), Vorabversions-Regeln, Rollback-Limits sowie Design- und Barrierefreiheits-Einstellungen.
- **Bereinigter Import:** Importierte Werte werden vor dem Schreiben in `Prefs` geprüft und auf zulässige Grenzen beschränkt (`ignoredApps`, `ignoredVersions`, Zahlenbereiche).

## 3. Diagnose-Protokolle (`AppJournal`) & Update-Verlauf

- **Offline-Diagnose-Export:** Erfasst strukturierte Laufzeitereignisse, Quellen-Zustände und Installationsergebnisse ganz ohne Netzwerk-Telemetrie und schwärzt vor dem SAF-Export automatisch API-Tokens und Zugangsdaten.
- **Persistenter Update-Verlauf:** Verfolgt abgeschlossene Installationen und verlinkt direkt aus dem Verlaufs-Sheet auf verfügbare Rollbacks.

## 4. Startbildschirm-Widget (`UpdatesWidgetProvider` — Vorschau)

- **Vorschau-Status:** Gekennzeichnet durch ein `Preview`-Badge in `widget_updates.xml` (`@string/widget_updates_preview_badge`) sowie `(Vorschau)` bzw. `(Preview)` in den Widget-Beschreibungen.
- **RemoteViews-Regeln:** Verwendet ausschließlich `RemoteViews`-kompatible Layouts (`LinearLayout`, `FrameLayout`, `ImageView`, `TextView`, `ImageButton`, `ProgressBar`) ohne nicht unterstützte Elemente wie `<View>` (abgesichert über `lintDebug` `RemoteViewLayout`).
- **Live-Sync & Schnell-Aktualisierung:** Liest `CachedUpdateSnapshot` plus Sichtbarkeitsregeln aus `Prefs` (`countVisibleWidgetUpdates`), öffnet bei Tipp `MainActivity` (`UpdatesNotification.UpdateAction`) und stößt über `ACTION_REFRESH_WIDGET` direkt `UpdatesWorker.launchImmediate(WorkManager)` an.

- **Benutzer-Anleitung:** [Apps, Filter, Rollbacks & Sicherung](https://app.gitbook.com/s/XSPACE_AUTOMATION_DE/manage/app-management-and-backup)
