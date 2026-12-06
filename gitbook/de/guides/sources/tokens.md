---
description: Personal Access Tokens für GitHub, GitLab und Codeberg / Forgejo einrichten – für höhere Rate-Limits, GraphQL-Batching und Live-Kontingente.
icon: key
---

# GitHub-, GitLab- & Codeberg-Token

Standardmäßig greift ApkUp anonym auf öffentliche Entwickler-Repositories bei GitHub, GitLab und Codeberg / Forgejo zu. Für aktive Nutzer, private Repositories oder Hosts mit strengen Abruflimits sorgt ein eigener **Personal Access Token (PAT)** für maximale Zuverlässigkeit.

{% hint style="info" %}
Tritt ein `HTTP 401`-, `403`- oder `429`-Fehler auf? Direkt zu [Authentifizierung & Rate-Limits](https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/troubleshooting/source-errors#3-authentication--rate-limits-http-401-403-429).
{% endhint %}

## 1. Warum ein Access Token sinnvoll ist

### GitHub-Rate-Limits: 60 vs. 5.000 Anfragen/Stunde & Live-Kontingente

GitHub begrenzt anonyme API-Abfragen strikt auf **60 Anfragen pro Stunde und öffentlicher IP-Adresse**.

- Verfolgst du 15–20 Apps von GitHub, ist dieses Kontingent bereits nach zwei Update-Prüfungen aufgebraucht.
- Bei einem VPN oder öffentlichem WLAN teilen sich mehrere Nutzer dieselbe IP-Adresse, was sofort zu `HTTP 403 API rate limit exceeded` führen kann.
- Ein **kostenloser** GitHub Personal Access Token erhöht dein Limit sofort auf **5.000 Anfragen pro Stunde** **und aktiviert gebündelte GitHub-GraphQL-Abfragen** (bis zu 20 Repositories in einem einzigen API-Aufruf statt einer REST-Anfrage pro App).
- Ab **v1.49.0+** (<code class="expression">space.vars.latest_version</code>) zeigen aktivierte **GitHub**-, **GitLab**- und **Codeberg**-Zeilen im Bereich **Setup** die **verbleibenden API-Anfragen** samt Live-Countdown bis zum Reset; unauthentifizierte GitHub-Prüfungen nutzen zusätzlich `ETag`-Caching sowie leichtgewichtige Web-/Atom-Fallbacks bei erschöpftem Limit. Über **Quellen-Priorität & Status** direkt unter **Update-Quellen** behältst du alle Limits im Blick.

### GitLab: Private Repositories & Untergruppen

Während öffentliche GitLab-Projekte oft anonym erreichbar sind, liegen viele Organisationen in mehrstufigen Untergruppen oder privaten Workspaces. Ein GitLab-Token stellt den zuverlässigen Abruf von Release-Tags und Asset-URLs sicher.

## 2. Personal Access Token erstellen

{% tabs %}
{% tab title="GitHub" %}
Ein kostenloser Token ist in unter 2 Minuten erstellt (GitHub empfiehlt **Fine-grained personal access tokens**, klassische Tokens funktionieren ebenfalls weiter):

{% stepper %}
{% step %}
### Developer settings öffnen

Melde dich auf [github.com](https://github.com) an, klicke oben rechts auf dein Profilbild, öffne **Settings**, scrolle in der linken Seitenleiste ganz nach unten und wähle **Developer settings**.
{% endstep %}

{% step %}
### Token-Typ & Rechte wählen

Wähle **Personal access tokens → Fine-grained tokens** (empfohlen) oder **Tokens (classic)**:
- **Fine-grained Token:** Name vergeben (z. B. `ApkUp-Updater`) und Repository-Zugriff auf **Public Repositories (read-only)** setzen – keinerlei Schreibrechte nötig.
- **Classic Token:** Notiz eintragen (`ApkUp-Updater`), Ablaufdatum wählen und für öffentliche Repos alle Berechtigungen deaktiviert lassen (nur für private Repos `repo` anhaken).
{% endstep %}

{% step %}
### Erzeugen & kopieren

Klicke unten auf **Generate token** und kopiere den String sofort (`github_pat_...` oder `ghp_...`), da GitHub ihn später nicht erneut anzeigt. Gespeicherte Tokens ermöglichen in **Setup → Sicherung, Import & Diagnose** außerdem den direkten Import deiner **Starred Repositories**.
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="GitLab" %}
{% stepper %}
{% step %}
### Access Tokens öffnen

Melde dich auf [gitlab.com](https://gitlab.com) (oder deiner selbstgehosteten GitLab-Instanz) an, klicke links auf dein Profilbild, wähle **Edit profile** und öffne in der linken Navigation **Access Tokens**.
{% endstep %}

{% step %}
### Scope auswählen

Klicke auf **Add new token**, gib als **Token name** `ApkUp-Updater` ein, wähle ein Ablaufdatum und aktiviere unter **Select scopes** ausschließlich **`read_api`** (reiner Lesezugriff auf Releases und Paket-Assets).
{% endstep %}

{% step %}
### Erstellen & kopieren

Klicke auf **Create personal access token** und kopiere den angezeigten Token (`glpat-xxxxxxxxxxxxxxxxxxxx`).
{% endstep %}
{% endstepper %}
{% endtab %}

{% tab title="Codeberg / Forgejo" %}
Seit **v1.43.0+** unterstützt ApkUp Codeberg (`codeberg.org`) und selbstgehostete Forgejo-Instanzen über die v1 Releases REST API:

{% stepper %}
{% step %}
### Anwendungen öffnen

Melde dich auf [codeberg.org](https://codeberg.org) an (oder tippe direkt im Codeberg-Sheet von ApkUp auf **Token auf Codeberg erstellen**) und öffne **Einstellungen → Anwendungen** (`https://codeberg.org/user/settings/applications`).
{% endstep %}

{% step %}
### Minimale Leserechte wählen

Gib unter **Neuen Token erstellen** einen Namen ein (z. B. `ApkUp-Updater`) und wähle minimale Leserechte (`read:repository` für private Repos; für öffentliche Repos sind keine Extra-Scopes nötig).
{% endstep %}

{% step %}
### Generieren & einfügen

Klicke auf **Token generieren** und übernimm den Token in ApkUp.
{% endstep %}
{% endstepper %}
{% endtab %}
{% endtabs %}

## 3. Token in ApkUp eintragen und testen

ApkUp bietet direkt in den einheitlichen Setup-Sheets einen integrierten Token-Test:

{% stepper %}
{% step %}
### Quellen-Sheet öffnen

Öffne **ApkUp**, wechsle in den Tab **Setup**, aktiviere **GitHub**, **GitLab** oder **Codeberg** und tippe auf die Zeile.
{% endstep %}

{% step %}
### Einfügen & testen

Füge deinen Personal Access Token in das Eingabefeld ein und tippe auf **Token testen**, um Verbindung und verbleibendes API-Kontingent vorab zu prüfen.
{% endstep %}

{% step %}
### Speichern

Tippe auf **Speichern**. Der Token greift sofort für manuelle wie automatische Hintergrundprüfungen.
{% endstep %}
{% endstepper %}

## 4. Mehrstufige GitLab-Untergruppen (`gruppe/untergruppe/projekt`)

Seit **ApkUp v1.40.1+** unterstützt der GitLab-Resolver beliebig tief verschachtelte Untergruppenpfade:

- Standard-Projekt: `developer/app-name`
- Untergruppen-Projekt: `organization/category/app-name`
- Mehrstufige Hierarchie: `enterprise/division/team/mobile/app-name`

ApkUp kodiert verschachtelte Pfade automatisch URL-sicher (`enterprise%2Fdivision%2Fteam%2Fmobile%2Fapp-name`) für die GitLab REST API v4, sodass Releases ohne manuelle Nacharbeit geladen werden.

## 5. Datenschutz- & Sicherheits-FAQ

{% include "../.gitbook/includes/encrypted-tokens.md" %}

<details>
<summary>Wo werden meine Tokens gespeichert?</summary>

Deine Tokens liegen ausschließlich lokal auf deinem Gerät im privaten, per Sandbox isolierten App-Speicher – verschlüsselt im Ruhezustand über **Google Tink (`AES-256-GCM`)** mit Schlüsselbindung im Android Keystore (`SecurePrefsStore`) und deaktiviertem Cloud-Backup (`allowBackup="false"`).
</details>

<details>
<summary>Überträgt ApkUp meine Tokens an fremde Server?</summary>

**Niemals.** ApkUp erzwingt strenge Host-Isolation: Dein GitHub-Token geht ausschließlich an `api.github.com`, dein GitLab-Token ausschließlich an `gitlab.com` und dein Codeberg-Token ausschließlich an `codeberg.org` / `*.codeberg.org` per HTTPS (bei host-übergreifenden Weiterleitungen werden Authorization-Header automatisch gestrippt, und benutzerdefinierte Drittdomains erhalten niemals fremde Tokens). Es gibt keinerlei Telemetrie-, Analyse- oder Proxy-Server.
</details>

<details>
<summary>Kann ich einen Token jederzeit widerrufen?</summary>

Ja, jederzeit. Öffne einfach die Token-Einstellungen bei GitHub, GitLab oder Codeberg und klicke auf **Revoke** bzw. **Delete**.
</details>

## Weiterführende Anleitungen

- [Update-Quellen & Signaturschutz](update-sources.md)
- [Authentifizierung & Rate-Limits](https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/troubleshooting/source-errors#3-authentication--rate-limits-http-401-403-429)
- [Starred-Repositories-Import](https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/manage/app-management-and-backup)
