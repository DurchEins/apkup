---
description: Was Googles Entwicklerverifizierung 2026/2027 für Sideloading bedeutet, wie du nach den 24 Stunden freischaltest und warum ApkUp Keep Android Open unterstützt.
icon: lock
---

# Googles 24-Stunden-Sperre & Keep Android Open

Ab Googles regionaler Durchsetzung am **30. September 2026** (u. a. Brasilien, Indonesien, Singapur und Thailand) und dem **weltweiten Rollout im Januar 2027** führen zertifizierte Android-Geräte über Google Play Protect eine verpflichtende Identitätsprüfung für Entwickler ein. Diese Seite erklärt, was sich für Alltagsnutzer ändert, wie du unabhängige Apps in den Entwickleroptionen dauerhaft freischaltest und warum ApkUp [Keep Android Open](https://keepandroidopen.org) unterstützt.

## Was hat sich geändert – und wann?

Unter Googles Richtlinie **Android Developer Verification** (durchgesetzt über Google Play Services und Google Play Protect):

```mermaid
timeline
    title Android Developer Verification
    2026-09-30 : Pilotregionen : Play Protect blockiert APKs nicht registrierter Entwickler standardmäßig
    2027-01 : Weltweiter Rollout : Durchsetzung auf allen zertifizierten Android-Geräten
```

- **30. September 2026 (Pilotregionen):** Google Play Protect begann in den Pilotmärkten, APKs nicht registrierter Entwickler standardmäßig zu blockieren.
- **Januar 2027 (weltweiter Rollout):** Die Durchsetzung wird auf zertifizierte Android-Geräte weltweit ausgeweitet – auch für Apps, die nie über Google Play verteilt wurden.
- **Pflicht zu Ausweis & Schlüsselbindung:** Entwickler müssen einen amtlichen Ausweis einreichen, eine Registrierungsgebühr zahlen und ihre Paketnamen und Signaturschlüssel mit einer Google-Identität verknüpfen.

## Schritt für Schritt: „Apps von nicht verifizierten Entwicklern“ freischalten (24-h-Ablauf)

Blockiert Play Protect eine unabhängige APK mit dem Hinweis *„Nicht verifizierter Entwickler“*, liegt die Ausnahme in den **Entwickleroptionen** hinter einer einmaligen **24-Stunden-Wartezeit**:

{% stepper %}
{% step %}
### Entwickleroptionen aktivieren

- Öffne **Einstellungen → Über das Telefon** (bei Samsung: *Softwareinformationen*).
- Scrolle zur **Build-Nummer** und tippe **7-mal** darauf, bis *„Du bist jetzt Entwickler!“* erscheint.
{% endstep %}

{% step %}
### Einstellung für nicht verifizierte Entwickler öffnen

- Gehe zu **Einstellungen → System → Entwickleroptionen** (oder suche in den Einstellungen nach *Entwickleroptionen*).
- Tippe auf **Apps von nicht verifizierten Entwicklern** → **Apps von nicht verifizierten Entwicklern zulassen**.
{% endstep %}

{% step %}
### Bildschirmsperre bestätigen & neu starten

Gib PIN/Passwort/Biometrie ein und **starte dein Smartphone neu**, wenn du dazu aufgefordert wirst.
{% endstep %}

{% step %}
### 24-Stunden-Wartezeit abwarten

Nach dem Neustart beginnt Android eine verpflichtende **24-stündige Wartezeit**.
{% endstep %}

{% step %}
### „Unbegrenzt zulassen“ wählen

Kehre nach 24 Stunden zu **Entwickleroptionen → Apps von nicht verifizierten Entwicklern** zurück und wähle **Unbegrenzt zulassen**.

{% hint style="warning" %}
Vermeide die 7-Tage-Falle! Wähle **nicht** das *temporäre 7-Tage-Fenster*, sonst schaltet Android die Einstellung nach 7 Tagen wieder ab und erzwingt erneut 24 Stunden Wartezeit.
{% endhint %}
{% endstep %}
{% endstepper %}

## Was das für dich bedeutet & offene Auswege

Ohne Freischaltung in den Entwickleroptionen kann Play Protect direkte APKs von GitHub, GitLab, Codeberg oder unabhängigen Seiten blockieren. Sobald du **Unbegrenzt zulassen** wählst – oder über Androids Entwickler-Pipeline installierst –, arbeitet ApkUp nahtlos weiter:

{% tabs %}
{% tab title="ADB" %}
**Direkt per ADB vom PC (ohne 24-h-Wartezeit):**

```bash
adb install -r ApkUp.apk
```
{% endtab %}

{% tab title="Shizuku" %}
**Shizuku (Android 11+, ohne Root):** Nutzt Wireless Debugging & erhöhte `PackageInstaller`-Sitzungen innerhalb von ApkUp.
{% endtab %}

{% tab title="Root (su)" %}
**Root (`su`):** Installiert Updates direkt über Magisk, KernelSU oder APatch.
{% endtab %}
{% endtabs %}

<a href="https://keepandroidopen.org" class="button primary">Keep-Android-Open-Kampagne</a> <a href="https://keepandroidopen.org/banner/" class="button secondary">Kampagnen-Banner</a>

## Weiterführende Anleitungen & Kampagne

- [Eigene Seite zur 24-h-Sperre & Keep Android Open](https://durcheins.github.io/apkup/sideloading/google-lock/)
- [Keep-Android-Open-Kampagne](https://keepandroidopen.org) • [Kampagnen-Banner](https://keepandroidopen.org/banner/)
- [Unbekannte Apps installieren](installing-unknown-apps.md)
- [Root & Hintergrundinstallation](https://app.gitbook.com/s/XSPACE_AUTOMATION_DE/shizuku/background-installation)
- [Shizuku einrichten (Kurzanleitung)](https://app.gitbook.com/s/XSPACE_AUTOMATION_DE/shizuku/setting-up-shizuku)
