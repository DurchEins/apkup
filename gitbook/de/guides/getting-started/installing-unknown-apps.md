---
description: ApkUp außerhalb des Play Stores installieren – mit der Android-Berechtigung „Unbekannte Apps installieren“ oder per Shizuku, ADB und Root.
icon: download
---

# Unbekannte Apps installieren

Android erlaubt es, Apps außerhalb des Google Play Stores zu installieren (**Sideloading**). Diese Anleitung behandelt die klassische Android-Berechtigung **„Unbekannte Apps installieren“** sowie die Installation für Power-User über **Shizuku**, **ADB** und **Root (su)**.

{% hint style="info" %}
Du suchst Hilfe zur 24-Stunden-Wartezeit in den Entwickleroptionen (Google 2026/2027)? Siehe [Googles 24-Stunden-Sperre & Keep Android Open](google-24h-lock.md).
{% endhint %}

<a href="https://durcheins.github.io/apkup/downloads/" class="button primary">ApkUp-Downloads</a> <a href="https://github.com/DurchEins/apkup/releases/latest" class="button secondary">GitHub Releases</a>

## Standard-Installation unter Android

Auf normalen Android-10–17-Geräten nutzt du die Android-Berechtigung „Unbekannte Apps installieren“.

{% stepper %}
{% step %}
### APK herunterladen

Lade die neueste signierte APK von den [ApkUp-Downloads](https://durcheins.github.io/apkup/downloads/) oder von [GitHub Releases](https://github.com/DurchEins/apkup/releases/latest) herunter.
{% endstep %}

{% step %}
### Datei öffnen

Tippe im Browser oder Dateimanager auf die heruntergeladene APK-Datei.
{% endstep %}

{% step %}
### Quelle bei Nachfrage erlauben

Zeigt Android *„Aus Sicherheitsgründen darf dein Smartphone von dieser Quelle derzeit keine unbekannten Apps installieren“*:

- Tippe im Hinweis auf **Einstellungen**.
- Aktiviere **Von dieser Quelle zulassen**.
- Kehre zurück und tippe auf **Installieren**.
{% endstep %}

{% step %}
### Berechtigung für ApkUp selbst erteilen

Sobald ApkUp installiert ist: Beim ersten App-Update innerhalb von ApkUp (ohne Shizuku/Root) fragt Android einmalig, ob du **ApkUp** selbst die Berechtigung **Unbekannte Apps installieren** erteilen möchtest.
{% endstep %}
{% endstepper %}

## Power-User-Installation: Shizuku, ADB oder Root (su)

ADB und erhöhte Installer-Sitzungen laufen über Androids Entwickler-Paketinstaller. Dadurch können Power-User Installationen vereinfachen oder automatisieren:

{% tabs %}
{% tab title="Shizuku" %}
**Shizuku in ApkUp (ohne Root, Android 11+):** Läuft Shizuku über Wireless Debugging und ist es im ApkUp-Setup aktiviert, führt ApkUp Paketinstallationen im Hintergrund über eine erhöhte `PackageInstaller`-Sitzung aus.
{% endtab %}

{% tab title="ADB" %}
**Direkt per ADB vom PC:**

```bash
adb install -r ApkUp.apk
```
{% endtab %}

{% tab title="Root (su)" %}
**Root (`su`):** Geräte mit Magisk, KernelSU oder APatch installieren Updates direkt über Root-Paketmanager-Aufrufe – ohne Installer-Abfragen.
{% endtab %}
{% endtabs %}

## Weiterführende Anleitungen

- [Eigene Seite zu unbekannten Apps](https://durcheins.github.io/apkup/sideloading/)
- [Googles 24-Stunden-Sperre & Keep Android Open](google-24h-lock.md)
- [Shizuku einrichten (Kurzanleitung)](https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/shizuku/setting-up-shizuku)
- [SHA-256-Prüfsummen & APK-Signaturprüfung](../security/sha256-signature-verification.md)
