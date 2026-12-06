---
description: Multi-Quellen-Aggregation, gplayapi, inkrementelle F-Droid-Index-V2-Diffs, APKMirror-Cloudflare-WebView sowie GitHub-GraphQL und Token-Isolation.
icon: network-wired
layout:
  width: wide
---

# Quellen, Netzwerk & Parsing

Diese Seite dokumentiert ApkUps Multi-Quellen-Update-Engine, den HTTP-Transport, die Rate-Limit-Resilienz sowie die Architektur der Repository-Parser.

## 1. Parallele Multi-Quellen-Aggregation & Priorität

```mermaid
flowchart LR
    Q["App-Update-Abruf"] --> G["Google Play (gplayapi)"]
    Q --> AM["APKMirror + WebView"]
    Q --> FD["F-Droid / Izzy (Index V2)"]
    Q --> GH["GitHub (GraphQL + REST + Atom)"]
    Q --> GL["GitLab (v4 REST)"]
    Q --> CB["Codeberg / Forgejo (v1 REST)"]
    G & AM & FD & GH & GL & CB --> AGG["Aggregator + Priorität / Pinning + Vorab-Filter"]
    AGG --> UI["AppUpdate + alternativeUpdates"]
```

- **Parallele Quellenabfragen:** Update-Prüfungen laufen gleichzeitig über alle aktivierten Quellen (`Google Play`, `APKMirror`, `F-Droid` / `IzzyOnDroid` / eigene F-Droid-Feeds, `GitHub`, `GitLab`, `Codeberg` / `Forgejo`) und führen Kandidaten als `AppUpdate`-Modelle pro `packageName` zusammen.
- **Quellen-Priorität & App-Pinning:** Die globale Quellen-Reihenfolge wird in Setup festgelegt und in `Prefs` gesichert. App-Pinning bindet eine App bevorzugt an eine Quelle (mit automatischem Fallback, falls die angepinnte Quelle keinen neueren Build liefert).
- **Alternative Varianten (`alternativeUpdates`):** Melden mehrere Quellen einen neueren `versionCode`, speichert ApkUp die Alternativen in `AppUpdate.alternativeUpdates`, sodass sie im `UpdateDetailsSheet` direkt gewechselt werden können.
- **Vorabversions-Filterung:** Globale und App-spezifische Kanäle (`Beta`, `RC`, `Alpha`, `Nightly`) filtern Tag- und Versionsstrings bereits vor der Kandidatenauswahl.

## 2. Aufbau der einzelnen Quellen-Engines

{% tabs %}
{% tab title="Google Play Store" %}
- **On-Device-Session & Delta-Abfragen:** Nutzt `gplayapi` direkt auf dem Gerät ohne externen Dispenser-Server und minimiert so die Weitergabe von Metadaten an Dritte.
- **`HTTP 429`-Wiederherstellung & Profile:** Erholt sich automatisch von Google-Play-Rate-Limits (`HTTP 429`) und verwendet datensparsame Gerätekompatibilitäts-Profile.
- **Split-APKs & fehlender Vorab-Hash:** Play-Store-Antworten liefern nicht immer einen Vorab-SHA-256-Digest in `Link.Url.expectedSha256`. Fehlt `expectedSha256`, zeigt ApkUp `MissingPreDownloadHashBadge` neben der Zielversion und verlässt sich vor der Installation auf die Android APK Signature Scheme v2/v3-Prüfung gegen die installierte App.
{% endtab %}

{% tab title="F-Droid & Index V2" %}
- **Index-V2- & Index-V1-Unterstützung:** Unterstützt offizielles F-Droid, IzzyOnDroid sowie eigene HTTPS-Repositories (`?fingerprint=...`) über `IzzyOnDroidRepository`.
- **Kryptografische Index-Verifikation:**
  - `index-v1.jar`- und `entry.jar`-Signaturen werden gegen gepinnte 64-stellige Hex-SHA-256-X.509-Zertifikats-Fingerprints geprüft (inklusive Trust-On-First-Use-Pinning für eigene Presets).
  - Inkrementelle Index-V2-Diffs (`RFC 7396`) validieren vor dem Zustand-Update pro Diff die SHA-256-Prüfsumme (`ApkIntegrityVerifier.verifyFileSha256`).
- **Prüfsummen pro APK:** Jeder Download von F-Droid / IzzyOnDroid liefert `expectedSha256` für eine verpflichtende SHA-256-Prüfung vor der Installation.
{% endtab %}

{% tab title="APKMirror" %}
- **In-App-Download & `.apkm`-Split-Archive:** Löst APKMirror-Release- und Varianten-Seiten auf, lädt einzelne APKs oder `.apkm`-Split-Archive und entpackt Split-Teile im privaten App-Speicher mit strikten Zip-Slip- und Dekompressions-Bomben-Grenzen.
- **Cooldown & Parallelitätsbegrenzung:** `SourceHealthTracker` erzwingt pro App Abkühlzeiten und intelligente Parallelitätslimits, um `HTTP 429`- / `403`-Wellen zu vermeiden.
- **Cloudflare-WebView & Browser-Fallback:** Blockieren Anti-Bot-Prüfungen reguläre HTTP-Anfragen, leitet ApkUp die Auflösung automatisch über eine interne Cloudflare-fähige WebView oder bietet einen nahtlosen Browser-Fallback (`isBrowserOnlyUpdate`).
{% endtab %}

{% tab title="GitHub, GitLab & Codeberg" %}
- **Dreistufige Repository-Zuordnung:** Unterstützt integrierte Mappings für populäre FOSS-Apps, `owner/repo`-Verknüpfungen sowie selbstgehostete GitLab-/Forgejo-Instanzen (inklusive mehrstufiger Untergruppenpfade).
- **Gebündeltes GraphQL & Token-Isolation:** Ist ein GitHub Personal Access Token hinterlegt, bündelt ApkUp Release-Abfragen über GraphQL und hebt das Limit von 60 auf 5.000 Anfragen/Stunde. Tokens werden pro Host gespeichert und bei host-übergreifenden Weiterleitungen gestrippt.
- **Asset-Filterung & Digests:** Unterstützt optionale Regex-Asset-Filter, FOSS-Flavor-Präferenz und das Auslesen von `expectedSha256` direkt aus Release-Digests, sofern vorhanden (z. B. `CodebergRepository`, `GitHubRepository`).
{% endtab %}
{% endtabs %}

{% include ".gitbook/includes/encrypted-tokens.md" %}

- **Benutzer-Anleitung:** [Update-Quellen & Signaturschutz](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/update-sources)
- **OpenAPI-Quellenkatalog:** [Quellen-Endpunkte (OpenAPI)](https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/api/overview)
