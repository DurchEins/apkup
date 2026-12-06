---
description: SHA-256-Prüfsummen von ApkUp-APKs lokal unter Windows, Linux und macOS verifizieren sowie automatische APK-v2/v3-Signaturprüfung nutzen.
icon: shield-check
---

# SHA-256 & Signaturprüfung

Jede APK-Datei, die du über GitHub Releases oder einen Mirror lädst, lässt sich vor der Installation in wenigen Sekunden überprüfen. Diese Anleitung erklärt, was **SHA-256** und **APK-Signaturzertifikate** sind, wie sie dich schützen und wie die Prüfung Schritt für Schritt funktioniert.

## Was ist eine SHA-256-Prüfsumme?

Eine **SHA-256-Prüfsumme** (auch Hash oder Digest genannt) ist ein eindeutiger **64-stelliger digitaler Fingerabdruck**, der exakt aus den Bytes einer APK-Datei berechnet wird.

- **Manipulationsschutz:** Schon ein einziges verändertes Bit innerhalb einer APK erzeugt einen völlig anderen 64-stelligen Hash.
- **Download-Integrität:** Ist ein Download beschädigt, unvollständig oder durch einen Drittanbieter-Mirror verändert worden, stimmt der SHA-256-Hash nicht mehr mit der offiziellen `SHA256SUMS`-Datei aus der GitHub-Actions-Release-Pipeline überein.

{% include "../.gitbook/includes/single-artifact.md" %}

## Lokale Überprüfung (Schritt für Schritt)

Du kannst die geladene `.apk`-Datei am PC oder Mac in 10 Sekunden prüfen, bevor du sie aufs Smartphone überträgst oder installierst:

{% tabs %}
{% tab title="Windows (PowerShell)" %}
{% stepper %}
{% step %}
### PowerShell öffnen

Öffne **PowerShell** in deinem Downloads-Ordner (oder wechsle mit `cd $HOME\Downloads` dorthin).
{% endstep %}

{% step %}
### SHA-256-Hash berechnen

```powershell
Get-FileHash .\ApkUp-*.apk -Algorithm SHA256
```
{% endstep %}

{% step %}
### Mit offizieller Prüfsumme vergleichen

Vergleiche den angezeigten `Hash` (Groß-/Kleinschreibung spielt keine Rolle) mit der **Live-SHA-256-Prüfsumme** unter [ApkUp Downloads](https://durcheins.github.io/apkup/de/downloads/) oder in `SHA256SUMS` auf [GitHub Releases](https://github.com/DurchEins/apkup/releases/latest).
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="Linux" %}
{% stepper %}
{% step %}
### APK & SHA256SUMS laden

Lade sowohl die `.apk`-Datei als auch `SHA256SUMS` von [GitHub Releases](https://github.com/DurchEins/apkup/releases/latest) in denselben Ordner herunter.
{% endstep %}

{% step %}
### Automatisch prüfen

```bash
sha256sum -c SHA256SUMS
```
{% endstep %}

{% step %}
### Status prüfen

Achte auf die Ausgabe **`ApkUp-v....apk: OK`**.
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="macOS" %}
{% stepper %}
{% step %}
### Terminal öffnen

Öffne das **Terminal** in deinem Downloads-Ordner (`cd ~/Downloads`).
{% endstep %}

{% step %}
### SHA-256-Hash berechnen

```bash
shasum -a 256 ApkUp-*.apk
```
{% endstep %}

{% step %}
### Mit offiziellem Hash abgleichen

Vergleiche den ausgegebenen Hash mit dem offiziellen Hash unter [ApkUp Downloads](https://durcheins.github.io/apkup/de/downloads/).
{% endstep %}
{% endstepper %}
{% endtab %}
{% endtabs %}

## Automatischer Schutz in ApkUp (APK-Signatur v2/v3)

Bei App-Updates direkt innerhalb von ApkUp musst du keine manuellen Prüfungen durchführen:

{% include "../.gitbook/includes/signature-protection.md" %}

- **Signaturzertifikat-Pinning:** Vor jeder App-Aktualisierung prüft ApkUp das **v2/v3-Signaturzertifikat** der neuen APK kryptografisch gegen die installierte App. Selbst wenn ein Mirror eine veränderte APK ausliefert, lehnen Android und ApkUp sie ab.
- **SHA-256- & F-Droid-Index-Prüfung:** Während des Downloads validiert ApkUp automatisch `SHA-256`-Digests sowie signierte F-Droid-Index-V2-Metadaten.
- **Downgrade- & ABI-Schutz:** Versions-Downgrades sowie inkompatible ABI- oder `minSdk`-Builds werden bereits vor der Installation blockiert.

## Weiterführende Links

- [Downloads, Live-SHA-256 & alle Mirrors](https://durcheins.github.io/apkup/de/downloads/)
- [Sicherheitsrichtlinie](https://durcheins.github.io/apkup/de/security/)
- [GitHub Releases (Kanonische APK + SHA256SUMS)](https://github.com/DurchEins/apkup/releases/latest)
