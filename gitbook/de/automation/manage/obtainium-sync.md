---
description: Obtainium-, ObtainX- und App-Watcher-Exporte oder mit Stern markierte GitHub-/GitLab-/Codeberg-Repos mit interaktiver Vorschau in ApkUp übernehmen.
icon: arrows-rotate
layout:
  width: wide
---

# Obtainium-Migration & Sync

ApkUp integriert [Obtainium](https://github.com/ImranR98/Obtainium)- und ObtainX-JSON-Exporte direkt nativ, sodass du verfolgte Apps, eigene Repo-Verknüpfungen, Regex-Asset-Filter und F-Droid-Repositories in wenigen Sekunden übernimmst.

## 1. Warum von Obtainium zu ApkUp wechseln?

| Funktion | Obtainium | ApkUp |
| :--- | :--- | :--- |
| **Multi-Quellen-Aggregation** | Scrapt jeweils nur eine hinterlegte URL | Kombiniert Google Play, APKMirror, IzzyOnDroid, F-Droid, GitHub, GitLab & Codeberg |
| **Quellen-Priorität & Fallback** | Manueller Link pro App | Globale **Quellen-Priorität** + **Pinning pro App** mit automatischem Fallback |
| **Kryptografischer Signaturschutz** | Basisprüfungen | Strikter SHA-1- / SHA-256-Zertifikatsabgleich blockiert abweichende Updates |
| **Direkte APKMirror-Downloads** | Browser-abhängig | In-App-Resolver mit Cloudflare-WebView & `.apkm`-Split-Entpackung |
| **Stille Hintergrund-Updates** | Benachrichtigungsbasiert | Natives Shizuku-IPC + optionales Root (`su`), Ruhezeit-Fenster & WorkManager |
| **Native Oberfläche** | Flutter | 100 % natives Kotlin / Jetpack Compose Material 3 Expressive |

## 2. Exportieren und Importieren (Schritt für Schritt)

{% stepper %}
{% step %}
### Aus Obtainium exportieren

Öffne **Obtainium** auf deinem Smartphone, tippe auf **Einstellungen → Import / Export → Apps als JSON-Datei exportieren** und speichere `obtainium_export.json` (z. B. in *Downloads*).
{% endstep %}

{% step %}
### Einheitlichen Auto-Import in ApkUp öffnen

Öffne **ApkUp → Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Import/Export** und tippe auf **Datei importieren**. ApkUp erkennt **ApkUp-Backups**, **Obtainium-Exporte**, **ObtainX-v1/v2-Exporte** (`schemaVersion: 1` & `2`, inklusive `includePrereleases` und `invertAPKFilter`) sowie **App-Watcher-Dateien** automatisch ohne manuelle Formatauswahl. Direkt angetippte `obtainium://`- oder verifizierte `https://durcheins.github.io/apkup/open/`-App-Links im Browser öffnen ebenfalls direkt ApkUps Bestätigungs-Sheet.
{% endstep %}

{% step %}
### Zusammenführen oder Ersetzen & Vorschau prüfen

Wähle **Zusammenführen** (bestehende Einstellungen & Verknüpfungen behalten) oder **Ersetzen** und prüfe alle Einträge in der **interaktiven Vorschau**:
- **Repo-Links für installierte Apps:** Ordnet installierte Paket-IDs direkt GitHub, GitLab, Codeberg/Forgejo sowie `apkFilterRegEx`-Regeln zu.
- **Drittanbieter-F-Droid-Repositories:** Erkennt eigene HTTPS-`/repo`- oder `/archive`-URLs (inklusive 64-stelliger `?fingerprint=`-Pins) und überträgt sie in ApkUps F-Droid-Verwaltung.
- **Nicht installierte Apps beobachten (Opt-In):** Listet nicht installierte Apps aus dem Export auf (standardmäßig abgewählt, damit nur ausdrücklich markierte Apps auf die **Beobachtungsliste** wandern).
{% endstep %}

{% step %}
### Übernehmen & aktualisieren

Tippe auf **Ausgewählte importieren** und ziehe im Tab **Updates** zum Aktualisieren nach unten.
{% endstep %}
{% endstepper %}

## 3. Mit Stern markierte GitHub-, GitLab- & Codeberg-Repos importieren (`v1.49.0+`)

Unter **Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Import/Export → Starred-Repos-Import** übernimmst du deine Favoriten direkt von **GitHub**, **GitLab** und **Codeberg**:

- Funktioniert mit deinem hinterlegten Personal Access Token oder einfach über jeden öffentlichen Benutzernamen.
- Gleicht automatisch gegen **über 180 kuratierte App-Zuordnungen** sowie eine **dreistufige Paket-ID-Erkennung** ab (lokal gecachte F-Droid-Indizes, Gradle-Konfigurationen und begrenzte HTTP-Range-APK-Manifest-Prüfung).
- Lässt dich gezielt nach Repositories mit echten `.apk`-Releases filtern und wahlweise installierten Apps zuordnen oder direkt beobachten.

## 4. Unterstützte Quelltypen & Zuordnung

- **GitHub-Repositories:** Übernahme in den GitHub-Resolver (Standard-Releases, Vorabversionen und Asset-Regex-Filter).
- **GitLab-Projekte:** Übernahme in den GitLab-Resolver (inklusive mehrstufiger Untergruppen und selbstgehosteter Instanzen).
- **Codeberg- & Forgejo-Repositories:** Übernahme in den Codeberg-/Forgejo-v1-Resolver (`codeberg.org` und selbstgehostetes Forgejo).
- **F-Droid- & IzzyOnDroid-Links:** Übernahme in ApkUps Index-V2-Streaming-Engine und die F-Droid-Repository-Liste.
- **APK-Filter-Regex (`apkFilterRegEx`):** Wird aus Obtainium-Einträgen automatisch übernommen (ebenso wie ObtainX-Regeln für `includePrereleases` und `invertAPKFilter`).

## 5. Signaturschutz & Überschreibschutz

Selbst wenn ein eigenes Repository einen höheren `versionCode` meldet, liest ApkUp das Signaturzertifikat der heruntergeladenen APK aus und vergleicht es vor der Installation mit der installierten App. Abweichungen werden sofort blockiert, um `INSTALL_FAILED_UPDATE_INCOMPATIBLE` auszuschließen.

{% include "../.gitbook/includes/signature-protection.md" %}

## 6. ApkUp-Einstellungen sichern & wiederherstellen

Wie du deine komplette **ApkUp**-Konfiguration (inklusive eigener Repo-Verknüpfungen, ignorierter Apps, Quellen-Priorität und Einstellungen) per Android Storage Access Framework (SAF) auf ein neues Smartphone überträgst, zeigt die vollständige Anleitung:

- [Anleitung: Einstellungen, Rollbacks & Diagnose sichern und übertragen](app-management-and-backup.md#6-anleitung-einstellungen-rollbacks--diagnose-sichern-und-übertragen)

{% include "../.gitbook/includes/encrypted-tokens.md" %}
