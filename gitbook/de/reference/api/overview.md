---
description: Referenz-Überblick über alle von ApkUp lokal genutzten HTTP-Quellendpunkte, Host-isolierte Authentifizierung und Rate-Limit-Fallbacks.
icon: code
---

# Quellen-Endpunkte (OpenAPI)

ApkUp läuft **zu 100 % lokal auf deinem Android-Gerät** – ohne eigenen Backend-Proxy oder Telemetrie-Server. Die in diesem Bereich eingebundene OpenAPI-Spezifikation (`apkup-source-endpoints`) dokumentiert die **externen Upstream-HTTP-Endpunkte**, die ApkUp für Update-Prüfungen, Token-Tests und F-Droid-Index-V2-Kataloge direkt abfragt.

{% hint style="info" %}
Diese Endpunkte gehören den jeweiligen Quell-Anbietern (**GitHub**, **GitLab**, **Codeberg / Forgejo** sowie **F-Droid / IzzyOnDroid**) – mit Ausnahme von ApkUps eigener statischer `sponsors.json`-Datei.
{% endhint %}

## Authentifizierung & Host-Isolation

{% include "../.gitbook/includes/encrypted-tokens.md" %}

- **GitHub (`api.github.com`):** Akzeptiert `Authorization: Bearer <PAT>` (hebt das Limit von 60 auf 5.000 Anfragen/Stunde und aktiviert gebündelte `/graphql`-Abfragen für bis zu 20 Repos) sowie `If-None-Match`-ETag-Caching.
- **GitLab (`gitlab.com` oder eigener HTTPS-Host):** Akzeptiert `Authorization: Bearer <PAT>` (`read_api`) und unterstützt URL-kodierte mehrstufige Untergruppen.
- **Codeberg / Forgejo (`codeberg.org` oder eigener HTTPS-Host):** Nutzt `Authorization: token <PAT>` unter `/api/v1/...`.
- **Redirect-Schutz:** Bei host-übergreifenden Weiterleitungen werden Authorization-Header automatisch gestrippt.

## Live-Kontingente & Fallbacks

- Jede GitHub-, GitLab- und Codeberg-Antwort aktualisiert `X-RateLimit-Remaining` bzw. `RateLimit-Remaining` und Reset-Zeitstempel in `SourceHealthTracker`, sichtbar direkt unter **Setup**.
- Läuft die unauthentifizierte GitHub-REST-API ins Limit (`HTTP 403` / `429`), weicht `GitHubRepository` automatisch auf den schlanken Atom-Feed (`/{owner}/{repo}/releases.atom`) samt Cooldown-Schutz aus.

## Weiterführende Seiten

- [Update-Quellen & Signaturschutz](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/update-sources)
- [Architektur: Quellen, Netzwerk & Parsing](https://app.gitbook.com/s/FKWyGz727JfaVZ9gTxZ1/update-sources-networking)
- [Fehlerbehebung bei Quellenfehlern](../troubleshooting/source-errors.md)
