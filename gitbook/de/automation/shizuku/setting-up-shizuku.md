---
description: Kurzanleitung zur Einrichtung von Shizuku für stille ApkUp-Updates per Drahtlosem Debugging, USB-ADB oder Root inkl. Akku-Hinweisen je Hersteller.
icon: bolt
---

# Shizuku einrichten (Kurzanleitung)

[Shizuku](https://shizuku.rikka.app) lässt **ApkUp** Updates still im Hintergrund installieren – **ohne Root**. Schluss mit dem Antippen von „Installieren“ und „Aktualisieren“ in 20 aufeinanderfolgenden Popups.

Diese Seite ist die **schnelle Checkliste**. Für die technische Architektur, die Dual-Path-Pipeline und ausführliche FAQs siehe die vollständige Anleitung [Shizuku & Hintergrundinstallation](background-installation.md).

## Warum Shizuku mit ApkUp nutzen?

<table data-view="cards">
  <thead>
    <tr>
      <th></th>
      <th></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Stapel-Updates mit einem Tipp</strong></td>
      <td>Alle Apps mit einem Tipp auf <em>Alle aktualisieren</em> aktualisieren.</td>
    </tr>
    <tr>
      <td><strong>Stille Hintergrundinstallation</strong></td>
      <td>Geplante Hintergrundprüfungen können Updates automatisch installieren, während der Bildschirm aus ist.</td>
    </tr>
    <tr>
      <td><strong>Nahtlose <code>.apkm</code>- / Split-Bundles</strong></td>
      <td>Mehrteilige App-Bundles werden sauber in einer Sitzung installiert.</td>
    </tr>
    <tr>
      <td><strong>Play-Store-Zuordnung</strong></td>
      <td>Behält die Installer-Metadaten des Play Store (<code>com.android.vending</code>) bei, damit Play Protect und App-Prüfungen normal funktionieren.</td>
    </tr>
  </tbody>
</table>

## Startmethode wählen

{% tabs %}
{% tab title="Drahtloses Debugging (Android 11+, ohne PC)" %}
{% stepper %}
{% step %}
### Shizuku installieren

Installiere **Shizuku** aus Google Play, F-Droid oder von den [GitHub Releases](https://github.com/RikkaApps/Shizuku/releases).
{% endstep %}

{% step %}
### Entwickleroptionen aktivieren

Öffne **Android-Einstellungen ➔ Über das Telefon** ➔ tippe 7-mal auf die **Build-Nummer**.
{% endstep %}

{% step %}
### Mit WLAN verbinden

Verbinde dein Smartphone mit dem WLAN.
{% endstep %}

{% step %}
### Per Drahtlosem Debugging koppeln

Öffne **Shizuku**:

* Tippe unter *Start über Drahtloses Debugging* auf **Pairing** (Koppeln).
* Tippe im Dialog auf **Entwickleroptionen**.
* Aktiviere **Drahtloses Debugging**, tippe auf den Titel, um das Untermenü zu öffnen, und wähle **Gerät mit Kopplungscode koppeln**.
* Gib den 6-stelligen Code in der Shizuku-Benachrichtigung ein.
{% endstep %}

{% step %}
### Starten

Gehe zurück zu Shizuku und tippe auf **Start**.
{% endstep %}
{% endstepper %}

{% hint style="success" %}
Du koppelst nur einmal. Nach einem Neustart des Smartphones öffnest du einfach Shizuku und tippst auf **Start** (dauert ca. 3 Sekunden).
{% endhint %}
{% endtab %}

{% tab title="PC / Mac (USB-ADB)" %}
Für Android 10 oder wenn Drahtloses Debugging nicht verfügbar ist:

{% stepper %}
{% step %}
### USB-Debugging aktivieren

Aktiviere **USB-Debugging** in den **Entwickleroptionen** und verbinde das Gerät per USB.
{% endstep %}

{% step %}
### Startbefehl ausführen

Führe den in Shizuku angezeigten Befehl aus:

```bash
adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh
```
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="Geräte mit Root" %}
Wenn dein Gerät Magisk, KernelSU oder APatch nutzt:

1. Öffne **Shizuku** ➔ tippe auf **Start (for rooted devices)** und erteile die Superuser-Berechtigung.

{% hint style="info" %}
Alternativ unterstützt ApkUp auch einen eigenen optionalen **Root-Installer (su)** unter **Setup ➔ Installation & Automatisierung** – siehe [Wie funktioniert der optionale Root-Installer (su) neben Shizuku?](background-installation.md#wie-funktioniert-der-optionale-root-installer-su-neben-shizuku)
{% endhint %}
{% endtab %}
{% endtabs %}

## Shizuku in ApkUp verbinden

{% stepper %}
{% step %}
### Installationseinstellungen öffnen

Öffne **ApkUp ➔ Setup ➔ Installation & Automatisierung**.
{% endstep %}

{% step %}
### Shizuku aktivieren

Aktiviere **Shizuku für Hintergrundinstallationen nutzen**.
{% endstep %}

{% step %}
### Berechtigung erteilen

Tippe in der Shizuku-Berechtigungsabfrage auf **Immer zulassen**.
{% endstep %}

{% step %}
### Akku-Beschränkungen aufheben

Stelle unter **Setup ➔ System & Berechtigungen** die **Akkuoptimierung** für **ApkUp** und **Shizuku** auf **Unbeschränkt**, damit Hintergrund-Updates nicht beendet werden.

Sobald alle Systemberechtigungen erteilt sind, klappt die Berechtigungskarte automatisch auf „Alle erteilt“ zusammen – du kannst sie jederzeit antippen, um sie zu prüfen.
{% endstep %}
{% endstepper %}

## Geräte- und Hersteller-Besonderheiten beim Akku

{% tabs %}
{% tab title="Xiaomi / Redmi / POCO" %}
MIUI & HyperOS:

* Aktiviere in den Entwickleroptionen sowohl *USB-Debugging* **als auch** **USB-Debugging (Sicherheitseinstellungen)**.
* Wenn die Eingabe des Kopplungscodes in der Benachrichtigung nicht aufklappt, stelle den **Benachrichtigungsbereich** vorübergehend von *MIUI* auf **Android** um.
{% endtab %}

{% tab title="Samsung" %}
One UI:

* Stelle den Akku unter **Einstellungen ➔ Apps** für **Shizuku** und **ApkUp** auf **Unbeschränkt**.
{% endtab %}

{% tab title="OnePlus / OPPO / Realme" %}
ColorOS / OxygenOS:

* Deaktiviere *Auto-Freeze* bzw. *Hintergrundausführungs-Limits* für **Shizuku** und **ApkUp**.
{% endtab %}
{% endtabs %}

## Nächste Schritte

<table data-view="cards">
  <thead>
    <tr>
      <th></th>
      <th></th>
      <th data-hidden data-card-target data-type="content-ref"></th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>Shizuku & Hintergrundinstallation</strong></td>
      <td>Architektur, Statusprüfung, FAQ und Root-Fallback.</td>
      <td><a href="background-installation.md">background-installation.md</a></td>
    </tr>
    <tr>
      <td><strong>Apps, Filter, Rollbacks & Sicherung</strong></td>
      <td>Presets, Hintergrundprüfungen und Sicherungen.</td>
      <td><a href="../manage/app-management-and-backup.md">app-management-and-backup.md</a></td>
    </tr>
  </tbody>
</table>
