---
description: Wie die sechs Update-Quellen von ApkUp zusammenspielen, wie Quellen-Priorität und Pinning den besten Download wählen und wie du eigene Repos verknüpfst.
icon: layer-group
layout:
  width: wide
---

# Update-Quellen & Signaturschutz

Diese Anleitung erklärt, wie die Update-Quellen von ApkUp zusammenarbeiten, wie **Quellen-Priorität & App-spezifisches Pinning** den besten Download auswählen, wie **Pre-Release-Kanäle** und **Signaturprüfung** dein Gerät schützen und wie du eigene GitHub-, GitLab- oder Codeberg/Forgejo-Repositories verknüpfst.

{% hint style="info" %}
Du suchst eine bestimmte Fehlermeldung (`HTTP 403`, `HTTP 429`, `DNS`, Cloudflare oder `INSTALL_FAILED_UPDATE_INCOMPATIBLE`)? Springe direkt zu [Fehlerbehebung bei Quellenfehlern](https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/troubleshooting/source-errors).
{% endhint %}

## Welche Update-Quellen durchsucht ApkUp?

ApkUp vereint sechs unabhängige Update-Kanäle in einer Oberfläche. Jede Quelle kannst du einzeln unter **Setup** aktivieren oder deaktivieren.

| Quelle | Ideal für | Besonderheit in ApkUp |
| :--- | :--- | :--- |
| **Google Play Store** | Alltägliche Mainstream-Apps | Funktioniert vollständig anonym, ohne Anmeldung mit einem persönlichen Google-Konto. |
| **APKMirror** | Schnelle Rollouts, bevor gestaffelte Play-Store-Updates dich erreichen | Prüft Architektur, Android-Version und Signaturen automatisch, mit app-spezifischen Cloudflare-Abkühlzeiten. |
| **F-Droid & IzzyOnDroid** | Freie & Open-Source-Software (FOSS) | Einheitliches Bottom Sheet mit Index-V2-Prüfung (`entry.jar` / `index-v1.jar`), vorab gepinnten Voreinstellungen und TOFU-Pinning für eigene Repos. |
| **GitHub** | Open-Source-Apps direkt von den Entwicklern | Eingebauter Katalog + eigene Repo-Verknüpfungen, optionaler Regex-Asset-Filter, GraphQL-Batching und Token-Test. |
| **GitLab** | Projekte auf GitLab (Aurora Store, VLC, Briar) | Unterstützt `gitlab.com`, selbst gehostete Instanzen und verschachtelte Untergruppen. |
| **Codeberg / Forgejo** | Community-FOSS-Apps (z. B. Gadgetbridge) | Unterstützt `codeberg.org`, selbst gehostete Forgejo-Instanzen und optionale Zugriffstoken. |

{% columns %}
{% column %}
**Vertiefung**

- [F-Droid & Index-V2-Repositories](fdroid-index-v2.md)
- [GitHub-, GitLab- & Codeberg-Token](tokens.md)
{% endcolumn %}

{% column %}
**Prüfung**

- [SHA-256 & Signaturprüfung](../security/sha256-signature-verification.md)
{% endcolumn %}
{% endcolumns %}

## Direkte In-App-Downloads von APKMirror

Ist **Direkte APKMirror-Downloads** unter **Setup ➔ APKMirror** aktiviert, löst ApkUp den Download-Link im Hintergrund auf, lädt die APK oder das `.apkm`-Bundle direkt in der App herunter und installiert es, ohne dich durch werbeüberladene Browserseiten zu schicken.

{% hint style="info" %}
Löst Cloudflare eine interaktive Prüfung aus, öffnet ApkUp zuerst eine kompakte **In-App-WebView** und weicht nur bei Bedarf auf deinen System-Browser aus.
{% endhint %}

## Was ist eine „App-Signatur“ und warum ist sie wichtig?

Jede Android-App trägt ein unsichtbares kryptografisches Siegel ihres Entwicklers: ihre **digitale Signatur**.

- Android erlaubt ein Update **nur**, wenn die neue APK exakt dieselbe Signatur wie die installierte App hat.
- **So schützt dich ApkUp:** ApkUp prüft Signaturen bei der Update-Suche und noch einmal vor der Installation (`minSdk`, `ABI` und Signaturzertifikat) und blockiert manipulierte oder nicht passende Updates, bevor Android daran scheitert.

{% hint style="success" %}
Der Signaturschutz greift unabhängig davon, welche Quelle die Datei geliefert hat.
{% endhint %}

## Multi-Quellen-Priorität & Pinning pro App

Bietet eine App Updates gleichzeitig auf mehreren Quellen an, hält ApkUp deine **Updates**-Liste übersichtlich und zeigt jede App nur einmal:

- **Globale Quellen-Priorität:** Öffne **Setup ➔ Quellen-Priorität** und ordne die Quellen per Drag-and-drop oder Pfeiltasten in deiner bevorzugten Standardreihenfolge an.
- **Pinning pro App:** Hefte in **Apps** oder **Updates** eine einzelne App an eine bestimmte Quelle (z. B. GitHub immer vor dem Play Store bevorzugen). Hat die angeheftete Quelle gerade kein Update, fällt ApkUp automatisch auf deine globale Reihenfolge zurück.
- **Alternative Quellen:** Tippe auf eine Update-Karte, um alle weiteren Quellen mit diesem Update zu sehen und mit einem Tipp zu wechseln.

## Anleitung: Eigenes GitHub-, GitLab- oder Codeberg-Projekt verknüpfen

{% stepper %}
{% step %}
### App öffnen

Öffne den Tab **Apps** und tippe auf die gewünschte App.
{% endstep %}

{% step %}
### Repository verknüpfen wählen

Wähle **Repository verknüpfen (GitHub / GitLab / Codeberg)**.
{% endstep %}

{% step %}
### Repository einfügen

Füge die vollständige Repository-URL oder die Kurzform ein (`owner/repo` für GitHub/Codeberg, `group/subgroup/project` für GitLab, zusätzlich der eigene Host bei Self-Hosting).
{% endstep %}

{% step %}
### Optional Asset-Regex ergänzen

Ergänze optional einen **APK-Asset-Regex** (mit Live-Testvorschau), falls das Release mehrere APK-Varianten enthält, und tippe auf **Speichern**.
{% endstep %}
{% endstepper %}

## Häufige Fragen (FAQ)

<details>
<summary>Warum zeigt ApkUp ein Warnsymbol für einen „Signaturkonflikt“?</summary>

Von F-Droid kompilierte Apps nutzen den Signaturschlüssel von F-Droid, während GitHub- oder Play-Store-Builds den Schlüssel des Entwicklers bzw. von Google verwenden. Android verbietet das Überschreiben einer App über verschiedene Signaturschlüssel hinweg. Wähle unter **Alternative Quellen** die passende Quelle oder deinstalliere die vorhandene App zuerst, wenn du den Signierer wechseln möchtest.

</details>

<details>
<summary>Brauche ich ein Google-Konto für Play-Store-Updates?</summary>

**Nein.** ApkUp nutzt anonyme Gast-Sitzungen und fragt nie nach deinen persönlichen Google-Zugangsdaten.

</details>

<details>
<summary>Warum öffnet APKMirror manchmal eine In-App-WebView oder meinen Browser?</summary>

APKMirror nutzt den Cloudflare-Bot-Schutz. Verlangt Cloudflare eine menschliche Verifizierung, öffnet ApkUp zuerst eine In-App-WebView (oder weicht im Hintergrund auf deinen Browser aus), damit du den Download trotzdem abschließen kannst.

</details>

<details>
<summary>Was sind .apkm-Dateien und kann ApkUp sie direkt installieren?</summary>

Ja! `.apkm`-Dateien sind geteilte APK-Bundles (Basis-App + Sprach-/ABI-/Dichte-Splits). ApkUp entpackt und installiert alle passenden Splits automatisch.

</details>

<details>
<summary>Wie verwalte ich Alpha-/Beta-Pre-Releases (für Apps und ApkUp selbst)?</summary>

- **Für beobachtete Apps:** Öffne **Setup ➔ Pre-Releases einbeziehen**, um einzelne Kanäle (**Beta**, **RC**, **Alpha**, **Nightly**) global zu aktivieren, oder überschreibe das Pre-Release-Verhalten pro App in deren Detailansicht. Standardmäßig sind Pre-Releases deaktiviert.
- **Für ApkUp selbst (Selbst-Updater):** Öffne **Setup ➔ Über ➔ Beta-Updates erhalten** (standardmäßig aus), um ApkUp-Pre-Release-Builds zu erhalten. Schaltest du es aus, kehrst du mit dem nächsten regulären Release automatisch auf den stabilen Kanal zurück.

</details>

<details>
<summary>Unterstützt ApkUp selbst gehostete GitLab- und Forgejo-Server?</summary>

**Ja!** Beim Verknüpfen von Repositories werden sowohl selbst gehostetes GitLab (inklusive verschachtelter Untergruppen) als auch selbst gehostete Forgejo-Instanzen über `https://` unterstützt.

</details>

## Verwandte Anleitungen & Fehlerbehebung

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
      <td><strong>Fehlerbehebung bei Quellenfehlern</strong></td>
      <td>Lösungen für DNS, Timeout, HTTP 401/403/429/404, Cloudflare, Signaturkonflikte und Asset-Zuordnung.</td>
      <td><a href="https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/troubleshooting/source-errors">source-errors</a></td>
    </tr>
    <tr>
      <td><strong>F-Droid &#x26; Index-V2-Repositories</strong></td>
      <td>Index V2, inkrementelle Diffs, Voreinstellungen und TOFU-Pinning.</td>
      <td><a href="fdroid-index-v2.md">fdroid-index-v2.md</a></td>
    </tr>
    <tr>
      <td><strong>GitHub-, GitLab- &#x26; Codeberg-Token konfigurieren</strong></td>
      <td>Rate-Limits erhöhen und Token live prüfen.</td>
      <td><a href="tokens.md">tokens.md</a></td>
    </tr>
    <tr>
      <td><strong>Shizuku &#x26; Hintergrundinstallation</strong></td>
      <td>Stille Installationen und optionaler Root-Fallback.</td>
      <td><a href="https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/shizuku/background-installation">background-installation</a></td>
    </tr>
  </tbody>
</table>

Du suchst architektonische Interna, Protokolle oder Sicherheitsnachweise? Schau in den Bereich [Architektur & Interna](https://app.gitbook.com/s/FKWyGz727JfaVZ9gTxZ1/).
