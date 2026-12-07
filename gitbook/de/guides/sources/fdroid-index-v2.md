---
description: F-Droid, IzzyOnDroid und eigene HTTPS-Repositories mit inkrementellen Index-V2-Diffs, JAR-Signaturprüfung und TOFU-Pinning.
icon: box-archive
---

# F-Droid & Index-V2-Repositories

Seit **v1.40.0+** verarbeitet ApkUp F-Droid- und Community-Repositories über den modernen Standard **F-Droid Index V2** (`index-v2.json`). Das verbessert Netzwerkeffizienz, Arbeitsspeicherverbrauch und Update-Genauigkeit deutlich.

{% hint style="info" %}
Suchst du Lösungen zu F-Droid-, IzzyOnDroid- oder Codeberg-Fehlermeldungen? Direkt weiter zu [Fehlerbehebung bei Quellenfehlern](https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/troubleshooting/source-errors#8-f-droid--izzyondroid--codeberg--forgejo-issues).
{% endhint %}

## 1. Was ist F-Droid Index V2?

Das Format F-Droid Index V2 ist der moderne Metadaten-Katalog für Open-Source-Android-Repositories. Statt monolithischer, speicherintensiver XML-Archive verteilt Index V2 schlanke JSON-Manifeste (`index-v2.json`), sauber aufgeteilt nach Paketnamen und kryptografischen Release-Signaturen.

## 2. Warum das Upgrade von Index V1 (`index.xml`)?

Vor v1.40 wurden Repository-Daten aus den älteren `index.jar`- / `index.xml`-Feeds geparst, was auf Smartphones erhebliche Nachteile mit sich brachte.

{% columns %}
{% column %}
### Älteres Index V1 (`index.xml`)

- **Hoher RAM- & CPU-Bedarf:** Das Einlesen einer über 30 MB großen unkomprimierten XML-Datei belegte dutzende Megabyte Heap und konnte auf Mittelklasse-Geräten ruckeln.
- **Langsame Kaltprüfungen:** Sequenzielles XML-Parsing verlangsamte Hintergrundprüfungen.
- **Unnötiger Datenverbrauch:** Selbst bei wenigen geänderten Paketen musste der komplette Katalog geladen werden.
{% endcolumn %}

{% column %}
### Index V2 in ApkUp

- **Streaming-JSON-Parser:** ApkUp liest `index-v2.json` direkt als Stream aus dem Netz, ohne riesige String-Puffer im RAM anzulegen.
- **Inkrementelle Diffs & Caching:** Nutzt `ETag`, `Last-Modified` und signierte Index-V2-Diffs (`RFC 7396` JSON Merge Patch mit verpflichtender SHA-256-Prüfung) und fällt bei Bedarf automatisch auf die vollständige `index-v2.json` zurück.
- **Sofortiger Paketabgleich:** Direkter Hashmap-Abgleich mit deinen installierten Paketnamen in Millisekunden.
{% endcolumn %}
{% endcolumns %}

## 3. Unterstützte Community-Repositories

ApkUp bindet die wichtigsten verifizierten Repositories in einer einzigen Repository-Verwaltung ein:

<table data-view="cards">
  <thead>
    <tr>
      <th>Repository</th>
      <th>Rolle &amp; Schwerpunkt</th>
      <th>Pinning-Modus</th>
    </tr>
  </thead>
  <tbody>
    <tr>
      <td><strong>IzzyOnDroid</strong> (<code>apt.izzysoft.de</code>)</td>
      <td>Kuratierter Open-Source-Katalog direkt aus den Entwickler-Repos mit Original-Entwicklersignaturen.</td>
      <td>Fest gepinnter SHA-256-Fingerprint</td>
    </tr>
    <tr>
      <td><strong>Offizielles F-Droid</strong> (<code>f-droid.org</code>)</td>
      <td>Weltweites FOSS-Repository, reproduzierbar auf den F-Droid-Buildservern aus dem Quellcode gebaut.</td>
      <td>Fest gepinnter SHA-256-Fingerprint</td>
    </tr>
    <tr>
      <td><strong>Offizielle Projekt-Presets</strong></td>
      <td>Vorbereitete Profile für <strong>NewPipe Repo</strong> (<code>archive.newpipe.net</code>), <strong>microG Repo</strong> (<code>microg.org</code>) und <strong>Guardian Project</strong> (<code>guardianproject.info</code>).</td>
      <td>Fest gepinnter SHA-256-Fingerprint</td>
    </tr>
    <tr>
      <td><strong>Eigene HTTPS-Repos</strong></td>
      <td>Jedes Repository mit F-Droid Index V2 (<code>entry.jar</code> / <code>index-v2.json</code>) oder Index V1 (<code>index-v1.jar</code>).</td>
      <td>Eigener SHA-256-Hash oder automatisches TOFU</td>
    </tr>
  </tbody>
</table>

## 4. Integrierte & eigene F-Droid-Repositories verwalten (v1.43.1+)

Seit **v1.43.1** und in **v1.49.0** (<code class="expression">space.vars.latest_version</code>) verfeinert, werden alle integrierten und eigenen F-Droid-Repositories gebündelt an einer Stelle unter Setup verwaltet (ergänzt durch automatische Erkennung bei Obtainium-/ObtainX-Importen):

{% stepper %}
{% step %}
### F-Droid / IzzyOnDroid in Setup öffnen

Öffne in ApkUp **Setup → Update-Quellen → F-Droid & IzzyOnDroid**, aktiviere den Schalter und tippe auf die Zeile, um das gemeinsame Bottom-Sheet **F-Droid-Repositories** zu öffnen.
{% endstep %}

{% step %}
### Smarte Vorschläge & Presets prüfen

Hauptkataloge (**IzzyOnDroid**, **Offizielles F-Droid**), deine eigenen Repositories und aktivierte Projekt-Repos stehen direkt oben; inaktive Projekt-Presets (**NewPipe Repo**, **microG**, **Guardian Project**) bleiben übersichtlich eingeklappt. Ist eine passende App (etwa NewPipe oder microG) bereits installiert, schlägt ein Banner oben die Aktivierung ihres offiziellen Repositories mit einem Tipp vor. Tippe auf eine Karte, um URL und SHA-256-Fingerprint auszuklappen; eigene Repos kannst du jederzeit über das Bearbeiten-Symbol umbenennen.
{% endstep %}

{% step %}
### Eigenes HTTPS-Repository hinzufügen

Tippe auf Hinzufügen und gib die Daten ein:
- **Anzeigename:** Bezeichnung in ApkUp (optional).
- **Repository-URL:** `https://...`-Endpunkt (unterstützt `/repo`, `/archive`, `/fdroid/archive` sowie direkte `fdroidrepo://`- / `fdroidrepos://`-Deep-Links und verifizierte `https://durcheins.github.io/apkup/open/`-App-Links mit `?fingerprint=…` inklusive Bestätigungs-Sheet in ApkUp).
- **SHA-256-Fingerprint (Optional):** 64-stelliger Hex-Fingerprint des Repository-Indexzertifikats.

Tippe auf **Speichern**. ApkUp validiert den `https://`-Host und nimmt das Repository direkt in den nächsten Update-Scan auf.
{% endstep %}
{% endstepper %}

## 5. Sicherheit, Signierschlüssel & Fingerprint-Prüfung

### Kryptografische JAR-Prüfung & optionales TOFU-Pinning

Beim Abruf von `entry.jar` (Index V2) oder `index-v1.jar` (Index-V1-Fallback) prüft ApkUp die JAR-Signatur (`META-INF/*`) kryptografisch und erzwingt Anti-Rollback-Zeitstempelprüfungen:

- **Explizit gepinnte Repositories:** Integrierte Presets sowie eigene Repositories mit hinterlegtem 64-Zeichen-SHA-256-Fingerprint erzwingen strikt genau dieses X.509-Signaturzertifikat (Fail-Closed).
- **Trust-on-First-Use (TOFU) Pinning:** Fügst du ein eigenes HTTPS-Repository ohne SHA-256-Fingerprint hinzu, verifiziert ApkUp beim ersten erfolgreichen Abgleich die signierte `entry.jar` bzw. `index-v1.jar`, pinnt deren X.509-Zertifikats-Fingerprint automatisch für alle künftigen Prüfungen und markiert das Repo im Sheet mit dem Badge **TOFU-Pinned**.

### Isolierung der Paket-Signaturen

F-Droid signiert seine Builds mit eigenen F-Droid-Schlüsseln, während Entwickler auf IzzyOnDroid oder GitHub eigene private Schlüssel nutzen. ApkUp erzwingt vor jeder Update-Empfehlung und Installation einen **kryptografischen Signaturabgleich**, damit Android Pakete nicht mit `INSTALL_FAILED_UPDATE_INCOMPATIBLE` ablehnt.

{% include "../.gitbook/includes/signature-protection.md" %}

## Weiterführende Anleitungen

- [Update-Quellen & Signaturschutz](update-sources.md)
- [GitHub-, GitLab- & Codeberg-Token](tokens.md)
- [Fehlerbehebung bei Quellenfehlern](https://app.gitbook.com/s/WDSxOD3ZxpQStRI1ucBM/troubleshooting/source-errors#8-f-droid--izzyondroid--codeberg--forgejo-issues)
