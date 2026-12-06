---
description: Direkte Selbsthilfe bei DNS-Timeouts, HTTP-401/403/429-Limits, APKMirror-404 & Cloudflare, Signaturkonflikten und eigenen Repos.
icon: triangle-exclamation
layout:
  width: wide
---

# Fehlerbehebung bei Quellenfehlern

Bei Update-Prüfungen und Downloads spricht ApkUp mit mehreren unabhängigen Anbietern (**Google Play Store**, **APKMirror**, **F-Droid / IzzyOnDroid**, **GitHub**, **GitLab** und **Codeberg / Forgejo**). Die folgende Übersicht führt dich direkt zur passenden Lösung.

## Fehler-Schnellreferenz

| Fehler / Symptom | Wahrscheinliche Ursache | Direkt zur Lösung |
| :--- | :--- | :--- |
| `UnknownHostException` / `Unable to resolve host` | Privates DNS (DoH/DoT), Werbeblocker-VPN oder Offline | [DNS & Verbindung](#network-connectivity) |
| `SocketTimeoutException` / `Read timed out` | Hohe Serverlast, Mobilfunkwechsel oder Quellen-Cooldown | [Verbindungs-Timeout](#connection-timeout) |
| `HTTP 403 API rate limit exceeded` (GitHub) | Unauthentifiziertes 60-Anfragen/h-IP-Limit erschöpft | [GitHub-Rate-Limit](#github-rate-limit) |
| `HTTP 429 Too Many Requests` (Google Play) | Anonyme Gast-Session vorübergehend gedrosselt | [Play-Store-Rate-Limit](#play-store-rate-limit) |
| `HTTP 401` / `403` (GitLab / Codeberg) | Privates Repo oder abgelaufener/fehlender Token-Scope | [GitLab-/Codeberg-Auth](#gitlab-auth-error) |
| `HTTP 404` bei APKMirror | CDN-Verzögerung zwischen Feed und Varianten-Seiten | [APKMirror 404](#apkmirror-404) |
| Cloudflare-Prüfung oder externer Browser | Anti-Bot-Schutz bei geteilter IP / VPN | [Cloudflare & Browser-Fallback](#apkmirror-cloudflare) |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Unterschiedliche Signaturschlüssel der Quelle | [Signaturkonflikte](#signature-conflicts) |
| *„Kein passendes Release-Asset gefunden“* | Nur Quellcode-Archive oder falscher Repo-/Regex-Pfad | [Eigene Repos verknüpfen](#custom-repo-linking) |

## 1. Fehlerarten verstehen

1. **Netzwerk- & Quellenfehler:** Der entfernte Server war nicht erreichbar, hat die Anfrage gedrosselt oder einen HTTP-Fehler geliefert.
2. **Paket- & Installationsfehler:** Der Download lief durch, aber Androids `PackageManager`, ApkUps Kompatibilitätsprüfung (`minSdk` / `ABI`) oder die kryptografische Signaturprüfung hat das Paket abgelehnt.

<a id="network-connectivity"></a>
<a id="dns-resolution-failed"></a>
## 2. Netzwerk & Verbindung (`DNS` & `Timeout`)

<a id="connection-timeout"></a>
<details>
<summary>DNS-Auflösung fehlgeschlagen (UnknownHostException)</summary>

- **Symptom:** `UnknownHostException`, `dns lookup failed` oder `Unable to resolve host`.
- **Ursache:** Dein Gerät konnte den Hostnamen (z. B. `api.github.com`, `gitlab.com`, `codeberg.org` oder `apt.izzysoft.de`) nicht auflösen – häufig durch Privates DNS (DoH/DoT), Werbeblocker-VPNs (AdGuard, NextDNS, Pi-hole) oder einen Netzwechsel.
- **Lösung:**
  1. Prüfe im Browser, ob Internetverbindung grundsätzlich besteht.
  2. Stelle **Android-Einstellungen → Netzwerk & Internet → Privates DNS** testweise auf *Automatisch*.
  3. Setze Repository-Domains in Werbeblocker-VPNs auf die Ausnahmeliste (`github.com`, `gitlab.com`, `codeberg.org`, `apkmirror.com`, `apt.izzysoft.de`, `f-droid.org`).
</details>

<details>
<summary>Verbindungs-Timeout (SocketTimeoutException)</summary>

- **Symptom:** `SocketTimeoutException` oder `Read timed out`.
- **Ursache:** Der entfernte Server hat zu langsam geantwortet (Stoßzeit oder langsame Mobilfunkverbindung).
- **Lösung:**
  1. Ziehe im Tab **Updates** zum erneuten Prüfen nach unten.
  2. Läuft eine Quelle wiederholt ins Timeout, öffne **Setup → Update-Quellen → Quellen-Priorität & Status** für Cooldown-Details oder deaktiviere die Quelle vorübergehend.
</details>

<a id="auth-and-rate-limits"></a>
## 3. Authentifizierung & Rate-Limits (`HTTP 401`, `403`, `429`)

<a id="github-rate-limit"></a>
### GitHub-Rate-Limit überschritten (`HTTP 403`)

- **Symptom:** `HTTP 403: API rate limit exceeded`.
- **Ursache:** GitHub begrenzt anonyme Abfragen auf **60 Anfragen pro Stunde und IP**. Viele GitHub-Apps oder ein geteiltes VPN/WLAN verbrauchen das Kontingent rasch.
- **Lösung:** Hinterlege einen kostenlosen **GitHub Personal Access Token** (erhöht das Limit auf **5.000 Anfragen/Stunde** und aktiviert gebündelte GraphQL-Abfragen). Folge der Anleitung [GitHub-, GitLab- & Codeberg-Token](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/tokens) und trage ihn unter **Setup → GitHub → Token testen** ein.

<a id="play-store-rate-limit"></a>
### Google Play Store Rate-Limit (`HTTP 429`)

- **Symptom:** `HTTP 429: Too Many Requests` oder fehlgeschlagener Play-Store-Download.
- **Ursache:** Anonyme Play-Store-Gast-Sessions (`gplayapi 4.0.0`) werden vorübergehend von Google gedrosselt, oder die App ist kostenpflichtig bzw. regional gesperrt.
- **Lösung:**
  1. Warte 5–10 Minuten – ApkUp rotiert anonyme Sessions automatisch mit synchronisiertem Cooldown-Schutz.
  2. Öffne die Update-Karte und wechsle unter **Alternative Quellen** auf **APKMirror**, **F-Droid** oder **GitHub/GitLab**, falls angeboten.

<a id="gitlab-auth-error"></a>
### GitLab- / Codeberg-Authentifizierungsfehler (`HTTP 401` / `403`)

- **Symptom:** `HTTP 401 Unauthorized` oder `HTTP 403 Forbidden`.
- **Ursache:** Das verknüpfte Projekt ist privat, gehört zu einer internen Gruppe oder dein Token ist abgelaufen bzw. ohne Leserecht (`read_api` bei GitLab, `read:repository` bei Codeberg/Forgejo).
- **Lösung:** Öffne **Setup → GitLab** (bzw. **Codeberg**), aktualisiere deinen Token und tippe auf **Token testen**.

<a id="server-errors"></a>
## 4. Server- & Verfügbarkeitsfehler (`HTTP 404`, `5xx`)

<a id="apkmirror-404"></a>
### APKMirror `404 Not Found`

- **Symptom:** ApkUp meldet eine neue APKMirror-Version, der Download bricht aber mit `HTTP 404` ab.
- **Ursache:** Der RSS-/API-Feed von APKMirror listet neue Releases manchmal kurz bevor alle Architektur-Varianten auf allen CDN-Knoten verfügbar sind.
- **Lösung:**
  - 15–30 Minuten warten und erneut versuchen.
  - Auf der Karte **Im Browser öffnen** wählen, um die Variantenseite direkt zu prüfen.

### Serverfehler beim Anbieter (`HTTP 500`, `502`, `503`, `504`)

- **Symptom:** `502 Bad Gateway`, `503 Service Unavailable` oder `504 Gateway Timeout`.
- **Ursache:** Vorübergehender Ausfall oder Wartung beim jeweiligen Anbieter.
- **Lösung:** Kein Eingriff nötig – ApkUps *Quellen-Status* fängt temporäre Ausfälle ab und probiert es bei der nächsten Prüfung erneut.

<a id="apkmirror-cloudflare"></a>
## 5. APKMirror-Cloudflare-Prüfung & Browser-Fallback

- **Symptom:** APKMirror verlangt eine Bestätigung oder öffnet deinen Browser.
- **Ursache:** Der Bot-Schutz von Cloudflare hat automatisierte Zugriffe oder eine geteilte VPN-/Proxy-IP markiert.
- **Lösung:**
  1. Löst Cloudflare beim Vordergrund-Download eine Prüfung aus, öffnet ApkUp automatisch eine **In-App-WebView**, damit du die Prüfung direkt erledigen kannst.
  2. Läuft der Vorgang im Hintergrund oder schlägt fehl, wechselt ApkUp nahtlos auf deinen Gerätebrowser und setzt pro App eine 10-minütige Abkühlzeit gegen Blockaden.

<a id="signature-conflicts"></a>
## 6. Installations- & Signaturkonflikte (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`)

- **Symptom:** Android lehnt die Installation mit `INSTALL_FAILED_UPDATE_INCOMPATIBLE` ab, oder ApkUp warnt vor einer **abweichenden Signatur**.
- **Ursache:** Jedes App-Update muss mit **exakt demselben privaten kryptografischen Schlüssel** signiert sein wie die installierte Version. Ein Quellenwechsel zwischen verschiedenen Signierern (z. B. Google Play vs. F-Droid-Buildserver vs. Entwickler-GitHub) wird von Android und ApkUp blockiert.
- **Lösung:**
  1. Wähle in der Update-Karte unter **Alternative Quellen** die passende Quelle (oder pinne die App dauerhaft auf ihre Ursprungsquelle).
  2. Möchtest du bewusst den Signierer wechseln (z. B. Play Store → GitHub), **deinstalliere die bestehende App zuerst** (vorher Daten sichern!) und installiere den neuen Build sauber neu.
  3. **APKs exportieren (`APK speichern`):** Das lokale Speichern einer `.apk`-Datei funktioniert auch bei abweichender Signatur – ApkUp prüft dabei Datei-, Archiv- und SHA-256-Integrität, ohne den Export zu blockieren.

{% include "../.gitbook/includes/signature-protection.md" %}

<a id="custom-repo-linking"></a>
## 7. Eigene Repositories verknüpfen & Asset-Filterung

- **Symptom:** *„Kein passendes Release-Asset gefunden“* oder Fehler bei der Repository-Abfrage.
- **Ursache:** Das Release enthält nur Quellcode-Archive (`.zip` / `.tar.gz`), Desktop-Dateien, eine unpassende CPU-Architektur (`ABI`) bzw. `minSdk` oder ein Dateiname passt nicht zu deinem Filter.
- **Lösung:**
  1. Prüfe auf der Releases-Seite des Projekts, ob überhaupt eine kompilierte Android-`.apk` vorliegt.
  2. Kontrolliere das Slug-Format unter **Apps → Repository verknüpfen**:
     - GitHub: `owner/repository`
     - GitLab: `gruppe/projekt` oder verschachtelt `gruppe/untergruppe/projekt`
     - Codeberg / Forgejo: `owner/repository` (plus eigener Host bei Self-Hosting)
  3. Bietet ein Release mehrere Varianten an (z. B. FOSS vs. Play oder getrennte ABIs), ergänze einen optionalen **APK-Asset-Regex** und teste ihn direkt im Sheet.

<a id="fdroid-and-codeberg"></a>
## 8. F-Droid / IzzyOnDroid & Codeberg / Forgejo

- **F-Droid / IzzyOnDroid:** Schlägt bei einem eigenen Repo die Zertifikatsprüfung (`TOFU` oder Fingerprint) fehl, öffne **Setup → F-Droid & IzzyOnDroid**, prüfe die HTTPS-URL samt 64-stelligem SHA-256-Fingerprint und lies den [F-Droid- & Index-V2-Guide](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/fdroid-index-v2).
- **Codeberg / Forgejo:** Selbstgehostete Forgejo-Instanzen müssen per `https://` erreichbar sein und den Standard-Endpunkt `/api/v1/repos/.../releases` anbieten. Für private Repos siehe [Token-Einrichtung](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/tokens).

<a id="diagnostic-checklist"></a>
## 9. Schnelle Diagnose-Checkliste

{% stepper %}
{% step %}
### Neu laden

Im Tab **Updates** nach unten ziehen (*Pull to Refresh*), um alle Quellen neu abzufragen.
{% endstep %}

{% step %}
### Quellen-Status prüfen

Unter **Setup → Update-Quellen → Quellen-Priorität & Status** nachsehen, ob ein Anbieter gerade abkühlt.
{% endstep %}

{% step %}
### Ohne VPN / Privates DNS testen

Bei anhaltenden DNS- oder Cloudflare-Fehlern kurz ohne Werbeblocker-VPN oder Privates DNS gegenprüfen.
{% endstep %}

{% step %}
### Kostenlosen Token ergänzen

Bei größeren GitHub-/GitLab-/Codeberg-Listen einen kostenlosen **Personal Access Token** hinterlegen.
{% endstep %}

{% step %}
### Bereinigten Diagnosebericht teilen

Unter **Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Diagnose** einen bereinigten Bericht exportieren und einem [GitHub Issue](https://github.com/DurchEins/apkup/issues) anhängen.
{% endstep %}
{% endstepper %}
