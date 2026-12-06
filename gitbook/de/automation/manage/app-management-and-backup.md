---
description: Einzelne Versionen überspringen, Apps dauerhaft ignorieren, Watchlist verwalten, Quellen filtern, Zeitfenster planen, Rollbacks & Backups nutzen.
icon: sliders
layout:
  width: wide
---

# Apps, Filter, Rollbacks & Sicherung

Diese Anleitung erklärt, wie du fehlerhafte Updates überspringst, Apps dauerhaft ausblendest, über **Beobachten** nicht installierte Apps verfolgst, APKs exportierst, Hintergrund-Zeitfenster festlegst, Rollback-Sicherungen nutzt, Self-Updater-Betas aktivierst und deine Konfiguration auf ein neues Gerät überträgst.

## 1. „Diese Version überspringen“ vs. „App dauerhaft ignorieren“

Unter **Setup → Erweiterte Einstellungen → App-Verwaltung → Ignorierte Apps & Versionen** verwaltest du dauerhaft ausgeblendete Apps und übersprungene Einzel-Updates gebündelt in einem gemeinsamen Zwei-Tab-Sheet:

| Funktion | Was passiert? | Wann wirst du wieder benachrichtigt? | Wie rückgängig machen? |
| :--- | :--- | :--- | :--- |
| **Diese Version überspringen** | Blendet nur **genau diesen Build** aus (z. B. `2.4.1`). | Automatisch, sobald eine **neuere Version** (`2.4.2`) erscheint. | **Setup → Ignorierte Apps & Versionen** |
| **App dauerhaft ignorieren** | Schließt die App von allen künftigen Update-Prüfungen aus. | Nie – bis du die Sperre wieder aufhebst. | **Setup → Ignorierte Apps & Versionen** oder Filter **Ignoriert** unter **Apps** |

## 2. Suche, Filter, Quellen-Korrektur, Beobachten & Browser-Tracking

- **Sofortsuche, Sortierung & kompakte Dropdown-Filter:** Sowohl **Updates** als auch **Apps** bieten Livesuche und flexible Sortierung (*Name A–Z / Z–A*, *Quelle*, *Neuestes Release-Datum* bei Updates, *Zuletzt aktualisiert* bei Apps). Unter **Apps** grenzen kompakte Dropdown-Pills für **Quelle** und **Status** die Liste gezielt auf einzelne Quellen (GitHub, GitLab, Codeberg, F-Droid, IzzyOnDroid, Eigene Repos, Google Play, APKMirror, Hersteller / OEM oder Sonstige) sowie Status (**Beobachtet**, **Kürzlich aktualisiert**, **Ignoriert**) ein; ein Tipp auf einen Gruppennamen (**F-Droid**, **Git**, **Sonstige**) schaltet alle Unterquellen auf einmal um.
- **Echte Quellen-Badges & 1-Tipp-Korrektur:** Tippe im Detail-Sheet einer App unter **Apps** direkt auf das **Quellen-Badge**, um jederzeit zwischen *Automatisch*, *Manuell / Browser*, *OEM*, *ReVanced* oder einem bestimmten Store bzw. einer Git-Plattform zu wechseln.
- **Einheitliche Mehrfachauswahl & Browser-Download-Verfolgung:** Beim Markieren mehrerer Einträge in **Updates** oder **Apps** erscheint eine gemeinsame Auswahlleiste in der oberen Leiste für Stapelaktionen. Externe Links öffnen passende native Apps oder fallen auf **Chrome Custom Tabs** zurück; schließt du ein Update über einen externen Browser oder Installer ab, verfolgt ApkUp das Update sauber nach und löscht die Markierung automatisch nach erfolgreicher Installation.
- **Beobachten (nicht installierte Apps):** Tippe oben im Tab **Apps** auf das Auge-Plus-Symbol, um eine noch nicht installierte App anhand ihrer Paket-ID (und optionaler GitHub-/GitLab-/Codeberg-URL) zu verfolgen. Sie erscheint unter **Status: Beobachtet** und zeigt neue Releases in **Updates** mit dem Badge **`Beobachtet · Neu`** sowie direktem **Installieren**-Button.
- **Auto-Import von App Watcher, Obtainium, ObtainX & Starred Repos:** Öffne **Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose** (Drei-Tab-Hub: **Import/Export**, **Rollbacks**, **Diagnose**), um ApkUp-, Obtainium-, ObtainX- und App-Watcher-Dateien in einem Schritt automatisch zu importieren oder deine mit Stern markierten GitHub-, GitLab- und Codeberg-Repositories abzurufen.

## 3. APKs speichern, Gesamt-ETA & Offline-Diagnoseprotokoll

- **APK speichern ohne Installation:** Tippe auf **APK speichern** in einer Update-Karte, um einzelne `.apk`-Dateien oder `.apks`-Split-Archive direkt in `Download/ApkUp/` (oder einen eigenen SAF-Ordner unter **Setup → Speicherort für APKs**) zu sichern. Datei-, Archiv- und SHA-256-Integrität werden selbst bei abweichendem Signaturzertifikat geprüft.
- **Gesamtfortschritt & ETA:** Stapel-Updates und Exporte zeigen gemeinsamen Fortschritt in Prozent, Geschwindigkeit und verbleibende Restzeit.
- **Offline-Diagnose- & Update-Protokoll:** Unter **Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Diagnose** exportierst (`.txt`) oder teilst du einen bereinigten Diagnosebericht. Optionales Prozess-`logcat` ist **standardmäßig deaktiviert (Opt-In)**, und sämtliche Tokens/Zugangsdaten (`Bearer`, `ghp_`, `glpat-`, `PRIVATE-TOKEN`, Aurora `Auth=`/`aas_et/`) werden automatisch unkenntlich gemacht.

{% include "../.gitbook/includes/signature-protection.md" %}

## 4. Hintergrundprüfungen, Zeitfenster, Vorabversionen & Rollbacks

### Automatisierung & Installation mit 3 Schnell-Presets (`v1.49.0+`)

Unter **Setup → Automatisierung & Installation** wählst du eines von drei Schnell-Presets oder passt jedes Detail im Zwei-Tab-Sheet an (**Prüfungen & Netzwerk** | **Installation**, inklusive **Shizuku → Root (`su`) → Standard**-Fallback und Mobilfunkregeln):

<table data-view="cards">
  <thead>
    <tr>
      <th>Preset</th>
      <th>Verhalten &amp; Regeln</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Manuell</strong></td>
      <td>Deaktiviert periodische Hintergrundprüfungen und stille Hintergrundinstallationen; Updates laufen nur auf deinen eigenen Abruf.</td>
    </tr>
    <tr>
      <td><strong>Ausgewogen</strong></td>
      <td>Periodische Hintergrundprüfungen im gewählten Intervall (Standard <strong>24 Stunden</strong>), optionales Ruhezeit-Fenster, WLAN-/Lade-Schutzregeln sowie Shizuku / Root / Standard-Fallback wie aktiviert.</td>
    </tr>
    <tr>
      <td><strong>Vollautomatisch</strong></td>
      <td>Hintergrundprüfungen samt selbstständiger Hintergrundinstallation (ausgenommen nicht installierte Beobachtungs-Apps) über freigegebene Netzwerke mit konfigurierbaren Mobilfunkregeln und automatischer Nachhol-Planung.</td>
    </tr>
  </tbody>
</table>

- **Prüfintervalle & Zeitfenster:** Wähle Intervalle von **6 Stunden**, **12 Stunden**, **24 Stunden** (empfohlen), **48 Stunden** oder **7 Tagen** und konfiguriere das **Zeitfenster für Hintergrund-Updates**, um Prüfungen während Ruhezeiten (z. B. `22:00 – 07:00`) zu pausieren oder auf ein aktives Zeitfenster samt automatischer Nachhol-Planung zu begrenzen.
- **Vorabversionen (Apps):** Unter **Setup → Vorabversionen einbeziehen** schaltest du **Beta**, **RC**, **Alpha** oder **Nightly** global frei oder steuerst sie individuell pro App.
- **ApkUp Self-Updater Beta-Opt-In:** Unter **Setup → Über ApkUp → Beta-Updates erhalten** (standardmäßig aus) kannst du Vorabversionen von ApkUp selbst testen. Vorabversionen tragen im Dialog ein **Beta / Pre-Release**-Badge und durchlaufen exakt dieselben SHA-256- und Zertifikatsprüfungen; beim Ausschalten kehrst du beim nächsten regulären Release automatisch zu Stable zurück.
- **Konfigurierbare Rollback-Sicherungen & Update-Verlauf (`v1.46.0+`):** Sichert vorherige APKs vor dem Update im privaten App-Speicher, damit du jederzeit über den **Update-Verlauf** zurückrollen kannst (direkt per Root `-r -d` oder geführt in zwei Schritten ohne Root). Unter **Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Rollbacks** konfigurierst du das **Speicherlimit** (`256 MB`, `512 MB`, `1 GB` Standard oder `2 GB`), die **Aufbewahrungsdauer / TTL** (`7`, `14` Standard, `30 Tage` oder `Nie`), prüfst den aktuellen Speicherverbrauch oder leerst alle Sicherungen manuell. Automatische LRU- und TTL-Bereinigung läuft beim App-Start, vor Updates sowie in Hintergrund-Workern.

## 5. System-Apps ein- oder ausblenden

ApkUp blendet vorinstallierte System-Apps standardmäßig aus, damit die Übersicht sauber bleibt. Um Systemkomponenten (etwa *Android System WebView*) einzubeziehen, aktiviere **Setup → System-Apps anzeigen**.

## 6. Anleitung: Einstellungen, Rollbacks & Diagnose sichern und übertragen

{% stepper %}
{% step %}
### Konfiguration exportieren

Öffne **ApkUp → Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Import/Export → ApkUp-Sicherung** (oder **Obtainium / ObtainX**) und speichere die `.json`-Datei in deinen Downloads oder einem Cloud-Ordner.
{% endstep %}

{% step %}
### Einheitlicher Auto-Import auf dem neuen Smartphone

Tippe auf dem Zielgerät im Tab **Import/Export** auf **Aus Datei** (erkennt ApkUp, Obtainium, ObtainX und App Watcher automatisch – mit Auswahl **Zusammenführen** oder **Ersetzen**) oder auf **Aus Stars**, um mit Stern markierte GitHub-, GitLab- und Codeberg-Projekte zu übernehmen. Alle Quellen, Prioritäten, angepinnten Apps, manuellen Quellen-Korrekturen, Filter, Vorabversions-Regeln und Repo-Verknüpfungen stehen sofort bereit.
{% endstep %}

{% step %}
### Diagnose & Quellen-Status prüfen

Wechsle im selben Drei-Tab-Hub nach **Diagnose**, um bereinigte `.txt`-Logs zu speichern oder zu teilen, oder öffne **Setup → Update-Quellen → Quellen-Priorität & Status** für Reihenfolge, Live-Rate-Limits und Abkühlzeiten.
{% endstep %}
{% endstepper %}

## 7. Häufige Fragen (FAQ)

<details>
<summary>Wann nutze ich „Diese Version überspringen“ und wann „App dauerhaft ignorieren“?</summary>

Nutze **Diese Version überspringen** für ein einzelnes fehlerhaftes Release, das du aussitzen möchtest; **App dauerhaft ignorieren** empfiehlt sich, wenn du bewusst dauerhaft auf einem älteren oder angepassten Build bleiben willst.
</details>

<details>
<summary>Warum sollte man bei System-Apps vorsichtig sein?</summary>

System-Apps der Hersteller (Telefon, Kamera, Galerie, Launcher) sind häufig eng an das jeweilige Gerätemodell und die Firmware gebunden. Updates über generische Mirror-Builds können zu Abstürzen führen.
</details>

<details>
<summary>Ziehen automatische Hintergrundprüfungen spürbar Akku?</summary>

**Nein.** `WorkManager` führt kurze Prüfungen von 3–5 Sekunden innerhalb ohnehin geplanter Netzwerk-Wakeups des Systems aus.
</details>

<details>
<summary>Warum erhalte ich keine Hintergrund-Benachrichtigungen?</summary>

1. Prüfe **Android-Einstellungen → Apps → ApkUp → Benachrichtigungen** (Pflichtberechtigung ab Android 13).
2. Stelle **Android-Einstellungen → Apps → ApkUp → Akku** auf **Nicht eingeschränkt** (besonders wichtig bei Xiaomi, Samsung und OnePlus).
</details>

<details>
<summary>Warum taucht eine übersprungene Version nach einem Hotfix wieder auf?</summary>

„Diese Version überspringen“ merkt sich den internen `versionCode`. Veröffentlicht der Entwickler einen Hotfix mit identischem Anzeigenamen (z. B. `2.1.0`), aber höherem `versionCode`, zeigt ApkUp den neueren Build korrekt wieder an.
</details>

<details>
<summary>Enthält das JSON-Backup APK-Dateien oder geheime Tokens, und darf ich es bearbeiten?</summary>

Nein – die `.json`-Datei ist nur wenige Kilobyte groß und enthält weder APKs noch geheime Tokens. Du kannst sie problemlos in jedem Texteditor bearbeiten; achte lediglich darauf, keine überflüssigen Kommas (`,`) vor `}` oder `]` stehen zu lassen.
</details>

## 8. Offizielle Links & weiterführende Quellen

- [Don't Kill My App!](https://dontkillmyapp.com/) — Hersteller-Anleitungen für zuverlässige Hintergrundprüfungen.
- [Android WorkManager Dokumentation](https://developer.android.com/topic/libraries/architecture/workmanager) — Offizielle Architektur für geplante Hintergrundaufgaben.
- [Obtainium-Migration & Sync](obtainium-sync.md) — Obtainium-/ObtainX-JSON-Exporte oder Starred Repos in ApkUp übernehmen.
- [Architektur: Speicher, Sicherungen, Logs & Widget](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_DE/data-storage-backups-widget)
