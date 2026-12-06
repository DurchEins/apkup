---
description: Download-Orchestrierung per WorkManager, 24h-Cache, drei Installationspfade (PackageInstaller, Shizuku, Root su) und Rollback-Architektur.
icon: gears
layout:
  width: wide
---

# Installation, Shizuku, Root & WorkManager

Diese Seite beschreibt ApkUps Download-Orchestrierung, die Hintergrundplanung, die mehrstufige Installations-Pipeline (`PackageInstaller`, `Shizuku`, `su`) sowie die Rollback-Architektur.

## 1. Download-Orchestrierung (`WorkManager` & `DownloadCoordinator`)

- **Vom Nutzer gestartete Datentransfers (`UpdateDownloadWorker`):** Einzel-Updates, Mehrfachauswahl-Stapel und **Alle installieren** laufen über AndroidX `WorkManager` mit Live-Fortschritt (`DownloadTaskState`), geglätteter Übertragungsrate und Batch-ETA-Berechnung.
- **24-Stunden-Privat-Cache:** Verifizierte APK-/Split-Dateien verbleiben im privaten internen App-Speicher (`cacheDir`), sodass zwischengespeicherte Updates (`readyUpdateIds`) ohne erneuten Download installiert werden können.
- **APK speichern / `.apks`-Export:** Exportiert verifizierte einzelne `.apk`-Dateien oder `.apks`-Split-Archive nach `Download/ApkUp/` oder in einen benutzerdefinierten Storage-Access-Framework-(SAF)-Ordner.

## 2. Drei-Pfade-Installations-Pipeline

```mermaid
flowchart TD
    VER["ApkIntegrityVerifier<br/>(SHA-256 + v2/v3-Zertifikat + Downgrade-Schutz)"] --> PATH{"Installations-Backend"}
    PATH -- "Standard" --> SESS["SessionInstaller<br/>(PackageInstaller + BAL-Dialog-Fallback)"]
    PATH -- "Shizuku Binder" --> SHIZ["ShizukuAutoUpdateWorker<br/>(pm install-create/write/commit)"]
    PATH -- "Root (su)" --> ROOT["RootInstaller<br/>(pm install / -r -d Rollback)"]
```

Bevor ein Installer-Backend aufgerufen wird, validiert `ApkIntegrityVerifier` vorhandene SHA-256-Prüfsummen (`expectedSha256`) und gleicht APK Signature Scheme v2/v3-Zertifikate gegen die installierte App ab, wodurch Manipulationen und versehentliche Downgrades sofort blockiert werden.

{% tabs %}
{% tab title="Standard-SessionInstaller" %}
- Lädt Einzel- oder Split-APKs in eine `PackageInstaller.Session` (`createSession` → `openWrite` → `fsync` → `commit`) und öffnet den Android-Bestätigungsdialog.
- Fängt Android-14+-Einschränkungen für *Background Activity Launch (BAL)* über explizite Nutzer-Benachrichtigungen sauber ab.
{% endtab %}

{% tab title="Shizuku Binder-IPC" %}
- Läuft über `ShizukuAutoUpdateWorker`, nutzt Shizukus ADB-Binder-Rechte für `pm install-create` / `install-write` / `install-commit` ohne Root und ermöglicht stille Stapel- und Hintergrundinstallationen.
- Prüft Shizuku-Verfügbarkeit und Berechtigungen live beim App-Wechsel sowie vor Hintergrundläufen.
{% endtab %}

{% tab title="Optionaler Root-Installer (su)" %}
- `RootInstaller` prüft gestagte Paketpfade explizit vorab und führt `pm install` über `su` aus, sofern Root-Modus aktiviert ist.
- Unterstützt In-Place-Downgrades (`-r -d`) zur direkten Rollback-Wiederherstellung bei verfügbarem Root-Zugriff.
{% endtab %}
{% endtabs %}

{% include ".gitbook/includes/signature-protection.md" %}

## 3. Hintergrundprüfungen & Rollback-Sicherungen

- **Geplante Hintergrundprüfungen (`UpdatesWorker`):** Beachtet vom Nutzer konfigurierte Grenzen wie **Nur über WLAN**, **Nur beim Laden** sowie aktive **Zeitfenster** inklusive automatischer Nachhol-Planung beim Öffnen eines Fensters.
- **Gebündelte Zusammenfassungs-Benachrichtigungen:** Fasst gefundene oder installierte Updates ohne Benachrichtigungsflut zusammen und stößt `UpdatesWidgetProvider.notifyWidgetDataChanged` an, um das Startbildschirm-Widget synchron zu halten.
- **Konfigurierbare Rollback-Sicherungen:** Vor einem Update archiviert ApkUp Basis- und Split-APKs innerhalb festgelegter Speicherlimits (bis 2 GB) und Aufbewahrungsfristen (7–30 Tage oder unbegrenzt) samt direkter Speicheranzeige und Löschmöglichkeit in Setup.

- **Benutzer-Anleitung:** [Shizuku & Hintergrundinstallation](https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/shizuku/background-installation)
