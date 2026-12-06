---
description: Warum Android sonst jedes Update einzeln abfragt, wie Shizuku stille Ein-Tipp-Installationen ohne Root ermöglicht und wie Root (su) als Fallback einspringt.
icon: bolt
layout:
  width: wide
---

# Shizuku & Hintergrundinstallation

Dieses Dokument erklärt, wie **Shizuku** und der Hintergrund-Installationsdienst in ApkUp eingerichtet werden und zusammenarbeiten – zuerst verständlich im Alltagsteil, danach mit dem optionalen **Root-Fallback (`su`)** und den häufigsten Fragen.

{% hint style="info" %}
**Neu bei Shizuku?** Hier geht es direkt zur kompakten Checkliste: [Shizuku einrichten (Kurzanleitung)](setting-up-shizuku.md).
{% endhint %}

## Installations-Fallback-Kette

Unter **Setup → Automatisierung & Installation** nutzt ApkUp eine dreistufige Installationskette und schaltet sauber zurück, sobald ein Dienst gerade nicht aktiv ist:

```mermaid
flowchart LR
    A["App-Update bereit"] --> B{"Shizuku aktiv<br/>& verbunden?"}
    B -- Ja --> C["Shizuku Binder-IPC<br/>Stille PM-Shell-Installation (-i)"]
    B -- Nein / Gestoppt --> D{"Root (su)<br/>aktiviert?"}
    D -- Ja --> E["RootInstaller (su)<br/>pm install-create + Signaturprüfung"]
    D -- Nein / Abgelehnt --> F["Standard-SessionInstaller<br/>Android-Bestätigungsdialog"]
```

{% include "../.gitbook/includes/shizuku-prereq.md" %}

## 1. Benutzerhandbuch

### 1.1 Warum fragt Android sonst bei jedem Update nach einer Bestätigung?

Aus Sicherheitsgründen erlaubt Android regulären Apps keine stille Hintergrundinstallation anderer Apps. Startest du ohne Systemrechte 10 Updates hintereinander, öffnet Android **10 Mal nacheinander** den Systemdialog (*„Möchtest du diese App aktualisieren? [Abbrechen] [Aktualisieren]“*) und du musst jeden Dialog einzeln antippen.

### 1.2 Was ist Shizuku und welchen Vorteil bringt es mir?

**[Shizuku](https://shizuku.rikka.app/)** ist eine kostenlose Open-Source-Hilfs-App für Android. Sie nutzt eine offizielle eingebaute Android-Systemfunktion (*Kabelloses Debugging*), um vertrauenswürdigen Apps wie **ApkUp** genau die Installationsrechte zu geben, die sonst nur der vorinstallierte Google Play Store besitzt.

{% columns %}
{% column %}
### Ohne Shizuku (Standard)

- Jedes Update erfordert ein manuelles Bestätigen im Android-Systemdialog.
- **Alle aktualisieren** lädt alle APKs im Hintergrund und wartet pro App auf deinen Tipp.
- Keine zusätzliche App nötig.
{% endcolumn %}

{% column %}
### Mit Shizuku (Stille Hintergrundinstallation)

- **Ein Tipp auf „Alle aktualisieren“ genügt:** Alle verfügbaren Updates werden **vollautomatisch im Hintergrund geladen und installiert**, ohne lästige Bestätigungs-Popups.
- **Kein Root nötig:** Dein Smartphone bleibt komplett unverändert, inklusive Play Integrity und Banking-Apps.
{% endcolumn %}
{% endcolumns %}

### 1.3 Schritt-für-Schritt: Shizuku ohne Root einrichten

Ab Android 11 richtest du Shizuku direkt auf dem Smartphone ohne PC ein (siehe auch die [offizielle Shizuku-Anleitung](https://shizuku.rikka.app/guide/setup/)):

{% stepper %}
{% step %}
### Shizuku herunterladen

Installiere die offizielle **Shizuku**-App kostenlos über den [Google Play Store](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) oder direkt über [GitHub](https://github.com/RikkaApps/Shizuku/releases).
{% endstep %}

{% step %}
### Entwickleroptionen aktivieren

Öffne **Android-Einstellungen → Über das Telefon** und tippe ganz unten **7-mal schnell hintereinander auf „Build-Nummer“**, bis *„Du bist jetzt Entwickler!“* erscheint.
{% endstep %}

{% step %}
### Kabelloses Debugging einmalig koppeln

1. Verbinde dein Smartphone mit einem WLAN.
2. Öffne die **Shizuku-App** und tippe unter *Über kabelloses Debugging starten* auf **Pairing**.
3. Tippe auf **Entwickleroptionen**.
4. Scrolle zu **Kabelloses Debugging**, aktiviere den Schalter und tippe direkt auf den Text *Kabelloses Debugging*, um das Untermenü zu öffnen.
5. Wähle **Gerät mit Pairing-Code koppeln** und gib den angezeigten 6-stelligen Code oben in die Shizuku-Benachrichtigung ein.
{% endstep %}

{% step %}
### Shizuku starten

Wechsle zurück in die Shizuku-App und tippe auf **Start**. Nach 2–3 Sekunden zeigt Shizuku oben *„Shizuku läuft“*. *(Danach kannst du WLAN auf Wunsch auch wieder ausschalten – Shizuku läuft weiter.)*
{% endstep %}
{% endstepper %}

### 1.4 Shizuku in ApkUp aktivieren (3-Punkte-Statusprüfung)

Öffne **ApkUp** und navigiere zu **Setup → Automatisierung & Installation → Installation** (oder direkt zur Shizuku-Einrichtung). Dort siehst du drei klare Status-Prüfpunkte:

| Status-Prüfpunkt | Bedeutung | Was tun, wenn inaktiv? |
| :--- | :--- | :--- |
| **1. Shizuku installiert** | Prüft, ob die Shizuku-App auf dem Gerät vorhanden ist. | Shizuku aus dem [Google Play Store](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api) installieren. |
| **2. Dienst läuft (Binder)** | Prüft, ob Shizuku im Hintergrund gestartet wurde. | Shizuku-App öffnen und auf *Start* tippen. |
| **3. Berechtigung erteilt** | Prüft, ob ApkUp auf Shizuku zugreifen darf. | Schalter in ApkUp aktivieren und im Popup *Immer erlauben* wählen. |

Leuchten alle drei Punkte grün, laufen sämtliche Installationen in ApkUp komplett still und automatisch ab.

### 1.5 Was passiert, wenn der Bildschirm ausgeht oder ich die App verlasse?

Seit Version **v1.32** bringt ApkUp einen eigenen Hintergrund-Downloaddienst (*Foreground Download Service*) mit:

- Sobald du ein großes Update oder **Alle aktualisieren** startest, kannst du ApkUp sofort minimieren, andere Apps nutzen oder den Bildschirm sperren.
- In der Benachrichtigungsleiste siehst du jederzeit, welche App gerade lädt, inklusive Prozent-Fortschritt und **Abbrechen**-Button.
- **Mit Shizuku:** Apps werden selbst bei ausgeschaltetem Display still fertig installiert.
- **Ohne Shizuku:** Sobald der Hintergrund-Download abgeschlossen ist, erscheint eine Benachrichtigung (*„Bereit zur Installation“*), die du mit einem Tipp bestätigst.

## 2. Optionaler Root-Installer (`su`) als Fallback

Seit **v1.43.0+** können gerootete Geräte (**Magisk**, **KernelSU** oder **APatch**) unter **Setup → Automatisierung & Installation** optional den **Root-Installer (`su`)** aktivieren:

- **Intelligenter Fallback oder Alleinbetrieb:** Sind Shizuku und Root beide aktiv, nutzt ApkUp zuerst Shizuku und wechselt nahtlos auf `su`, falls Shizuku nach einem Neustart noch nicht wieder gestartet wurde. Ist Shizuku aus, nutzt ApkUp `su` direkt für stille Vordergrund- und unbeaufsichtigte Hintergrund-Updates (nicht installierte Watchlist-Apps bleiben von unbeaufsichtigten Hintergrundinstallationen ausgeschlossen).
- **Integritätsprüfung vor Installation & Quellen-Erhalt:** Vor dem Öffnen einer `pm install-create`-Sitzung prüft `RootInstaller` alle Basis- und Split-APKs über `ApkIntegrityVerifier` (Fail-Closed) und behält die bisherige Installer-Herkunft (`-i`) bei.
- **Interaktive Root-Prüfung im Bottom-Sheet:** Ein Tipp auf **Root-Installer (`su`)** öffnet das eigene Prüf-Sheet, in dem du Superuser-Rechte jederzeit live testen kannst. Aus Sicherheitsgründen setzt ein Backup-Import `useRootInstaller` zunächst auf `false` zurück, bis du es auf dem Gerät wieder aktivierst.
- **Vollständig optional:** Auf ungerooteten Smartphones bleibt der Schalter einfach deaktiviert.

{% include "../.gitbook/includes/signature-protection.md" %}

## 3. Häufige Fragen (FAQ) & bekannte Stolpersteine

<details>
<summary>3.1 Brauche ich Root-Zugriff auf meinem Handy für Shizuku?</summary>

**Nein.** Ab Android 11 funktioniert Shizuku komplett **ohne Root** über Androids integriertes *Kabelloses Debugging*. Ist dein Gerät allerdings gerootet (z. B. mit Magisk, KernelSU oder APatch), lässt sich Shizuku wahlweise noch schneller direkt per Root starten – ganz ohne Pairing-Code.
</details>

<details>
<summary>3.2 Verliere ich meine Garantie oder funktionieren Banking-Apps nicht mehr?</summary>

**Nein, deine Garantie bleibt zu 100 % erhalten und alle Banking-Apps laufen normal weiter.** Da Shizuku weder den Bootloader entsperrt noch Systempartitionen verändert (Root), bleiben Googles Sicherheitsprüfungen (*Play Integrity / SafetyNet*) sowie Samsung Knox völlig unberührt.
</details>

<details>
<summary>3.3 Warum muss ich Shizuku nach einem Handy-Neustart wieder starten?</summary>

Ohne Root beendet Android aus Sicherheitsgründen beim Ausschalten oder Neustarten alle Debugging-Dienste. Den 6-stelligen Pairing-Vorgang musst du **nicht** wiederholen – nach dem Neustart öffnest du einfach kurz Shizuku und tippst auf **Start** (ca. 3 Sekunden).
</details>

<details>
<summary>3.4 Problem: „Kabelloses Debugging“ ist ausgegraut und lässt sich nicht aktivieren!</summary>

**Ursache:** Android erlaubt das Aktivieren von *Kabellosem Debugging* nur bei bestehender **WLAN-Verbindung**.

**Lösung:** Verbinde dich kurz mit deinem Heim-WLAN (oder einem mobilen Hotspot) und starte Shizuku. Sobald Shizuku *„Shizuku läuft“* anzeigt, kannst du das WLAN wieder ausschalten – der Dienst läuft weiter.
</details>

<details>
<summary>3.5 Problem: Shizuku sucht endlos nach dem Pairing-Dienst oder das Code-Feld erscheint nicht!</summary>

Dieses Verhalten tritt am häufigsten bei Geräten von **Xiaomi (MIUI / HyperOS)**, **Oppo/Realme** und **Samsung** auf:

1. **Benachrichtigungsstil (Xiaomi):** Gehe in **Android-Einstellungen → Benachrichtigungen & Kontrollzentrum → Benachrichtigungsleiste** und stelle von *MIUI* auf **Android** (Klassisch) um, da sich sonst das Eingabefeld in der Benachrichtigung nicht aufklappen lässt.
2. **USB-Debugging (Sicherheitseinstellungen):** Aktiviere bei Xiaomi in den Entwickleroptionen zusätzlich zum normalen *USB-Debugging* auch **USB-Debugging (Sicherheitseinstellungen)**.
3. **Benachrichtigungsrecht:** Prüfe, ob die Shizuku-App Benachrichtigungen anzeigen darf.
</details>

<details>
<summary>3.6 Problem: Shizuku beendet sich nach einiger Zeit von selbst (Xiaomi, Samsung, OnePlus)!</summary>

Stoppt Shizuku nach einigen Stunden von selbst, greifen strenge Energiesparregeln des Herstellers oder der *Phantom Process Killer* ab Android 12/13:

- **Lösung 1 (Akku-Optimierung):** Lange auf das **Shizuku**-App-Symbol drücken → **App-Info → Akku** → **Nicht eingeschränkt** wählen.
- **Lösung 2 (Entwickleroptionen ab Android 13):** Aktiviere in den Entwickleroptionen den Schalter **Beschränkungen für untergeordnete Prozesse deaktivieren**.
- Herstellerspezifische Anleitungen findest du außerdem auf [DontKillMyApp.com](https://dontkillmyapp.com/).
</details>

<details>
<summary>3.7 Was passiert, wenn Shizuku stoppt, während ApkUp ein Update herunterlädt?</summary>

ApkUp stürzt nicht ab und dein Download geht nicht verloren. Erkennt ApkUp bei der Installation, dass Shizuku nicht erreichbar ist, wechselt die App **automatisch und nahtlos** auf Root (sofern aktiv) oder den normalen Android-Paketinstaller und zeigt den gewohnten Bestätigungsdialog.
</details>

<details>
<summary>3.8 Funktioniert „Alle aktualisieren“ auch ohne Shizuku?</summary>

**Ja, selbstverständlich.** Auch ohne Shizuku lädt ein Tipp auf **Alle aktualisieren** alle Updates im Hintergrund herunter – du tippst danach lediglich für jede geladene App kurz auf **Aktualisieren** im Systemdialog.
</details>

<details>
<summary>3.9 Warum erkennt mein System über Shizuku installierte Apps als „Installiert aus Google Play Store“?</summary>

Das ist ein gezieltes Schutz-Feature von ApkUp. Bei Shizuku-Installationen übergibt ApkUp den Parameter `-i com.android.vending` (die offizielle Paketkennung des Google Play Store). Manche Apps verweigern sonst den Start oder zeigen Warnungen, wenn ein Update außerhalb des Play Store eingespielt wurde. Dank dieser Zuordnung verhalten sich alle aktualisierten Apps ganz normal.
</details>

## 4. Offizielle Links & weiterführende Quellen

- [Offizielle Shizuku-Website & Dokumentation](https://shizuku.rikka.app/)
- [Offizielle Shizuku-Einrichtungsanleitung (mit Screenshots)](https://shizuku.rikka.app/guide/setup/)
- [Shizuku im Google Play Store](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api)
- [Shizuku auf GitHub (Open-Source-Code & APK-Releases)](https://github.com/RikkaApps/Shizuku)
- [Hintergrund-Abschaltung pro Hersteller verhindern (DontKillMyApp)](https://dontkillmyapp.com/)
- [Android-Entwicklerdokumentation (Kabelloses Debugging)](https://developer.android.com/tools/adb#wireless-android11-command-line)
- **Weiter:** [Shizuku einrichten (Kurzanleitung)](setting-up-shizuku.md) · [Apps, Filter, Rollbacks & Sicherung](../manage/app-management-and-backup.md) · [Technische Architektur: Installation & WorkManager](https://app.gitbook.com/s/XSPACE_ARCHITECTURE_DE/installation-shizuku-workmanager)
