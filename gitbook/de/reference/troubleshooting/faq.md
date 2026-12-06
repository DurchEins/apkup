---
description: Antworten auf die häufigsten Fragen zu Update-Quellen, Signaturschutz, Shizuku, Root-Fallback, Sicherungen und Fehlerbehebung in ApkUp.
icon: circle-question
---

# Häufige Fragen (FAQ)

Kompakte Antworten direkt aus den offiziellen ApkUp-Anleitungen. Klappe jede Frage auf, um Details und den passenden Weiterführungs-Link zu öffnen.

## Update-Quellen & Tokens

<details>
<summary>Welche Update-Quellen unterstützt ApkUp?</summary>

ApkUp kombiniert **Google Play Store** (anonym über `gplayapi` direkt auf dem Gerät), **APKMirror**, **F-Droid & IzzyOnDroid** (inklusive integrierter Presets und eigener HTTPS-Index-V2/V1-Repositories), **GitHub**, **GitLab** (samt selbstgehosteter Instanzen und verschachtelter Untergruppen) sowie **Codeberg / Forgejo**. Siehe [Update-Quellen & Signaturschutz](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/update-sources).
</details>

<details>
<summary>Brauche ich ein Google-Konto auf dem Smartphone für Play-Store-Updates?</summary>

Nein. ApkUp nutzt anonyme lokale `gplayapi`-Sitzungen auf dem Gerät – ganz ohne angemeldetes Google-Konto.
</details>

<details>
<summary>Warum meldet GitHub HTTP 403 (Rate-Limit) und wie behebe ich das?</summary>

GitHub begrenzt anonyme API-Abfragen auf **60 Anfragen pro Stunde und IP-Adresse**. Ein kostenloser Personal Access Token hebt das Limit auf **5.000 Anfragen/Stunde** und schaltet gebündelte 20er-GraphQL-Abfragen frei. Siehe [GitHub-, GitLab- & Codeberg-Token](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/tokens).
</details>

<details>
<summary>Wo speichert ApkUp meine Personal Access Tokens und werden sie jemals weitergegeben?</summary>

Tokens werden ausschließlich lokal per **Google Tink (`AES-256-GCM`)** im Android Keystore verschlüsselt gespeichert (`allowBackup="false"`), niemals in Klartext-Backups exportiert und strikt auf ihren jeweiligen Host isoliert. Siehe [Sicherheit, Kryptografie & Datenschutz](https://app.gitbook.com/s/FKWyGz727JfaVZ9gTxZ1/security-cryptography-privacy).
</details>

<details>
<summary>Kann ich Quellen priorisieren oder für einzelne Apps festlegen?</summary>

Ja. Unter **Setup → Update-Quellen → Quellen-Priorität & Status** legst du die globale Reihenfolge fest; zusätzlich kannst du pro App eine Quelle anpinnen oder das Quellen-Badge im Detail-Sheet korrigieren.
</details>

<details>
<summary>Was bedeutet TOFU-Pinning bei eigenen F-Droid-Repositories?</summary>

Fügst du ein eigenes HTTPS-F-Droid-Repo ohne 64-stelligen SHA-256-Fingerprint hinzu, verifiziert ApkUp beim ersten Abruf die signierte `entry.jar` bzw. `index-v1.jar` und pinnt deren X.509-Zertifikats-Fingerprint automatisch (**TOFU-Pinned**) für alle künftigen Prüfungen. Siehe [F-Droid & Index-V2-Repositories](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/sources/fdroid-index-v2).
</details>

## Sicherheit, Signaturen & Googles 24h-Sperre

<details>
<summary>Warum warnt ApkUp vor einem Signaturkonflikt oder Android vor INSTALL_FAILED_UPDATE_INCOMPATIBLE?</summary>

Jedes App-Update muss mit genau demselben Signierschlüssel signiert sein wie die bereits installierte App. Ein Quellenwechsel zwischen unterschiedlichen Signierern (z. B. Play Store vs. F-Droid-Server) wird vor der Installation blockiert. Wähle unter **Alternative Quellen** eine passende Quelle oder deinstalliere vor einem bewussten Wechsel (nach Datensicherung). Siehe [Signaturkonflikte](source-errors.md#signature-conflicts).
</details>

<details>
<summary>Wie prüfe ich heruntergeladene ApkUp-APKs manuell?</summary>

Alle offiziellen Releases folgen dem Single-Artifact-Prinzip über GitHub Actions, sodass der SHA-256-Hash auf allen Plattformen identisch ist. Lokale Prüfung per `Get-FileHash` (Windows), `sha256sum -c SHA256SUMS` (Linux) oder `shasum -a 256` (macOS) siehe [SHA-256 & Signaturprüfung](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/security/sha256-signature-verification).
</details>

<details>
<summary>Kann ich eine APK mit „APK speichern“ auch bei abweichender Signatur sichern?</summary>

Ja. **APK speichern** validiert Datei- und SHA-256-Integrität, blockiert aber den lokalen Export nach `Download/ApkUp/` oder deinen SAF-Ordner nicht.
</details>

<details>
<summary>Was hat es mit Googles 24-Stunden-Sperre („Apps nicht verifizierter Entwickler“) auf sich?</summary>

Ab 2026/2027 kann Play Protect beim Sideloading Hinweise oder eine 24-Stunden-Sperre einblenden. Vertrauenswürdige Apps lassen sich dort dauerhaft über *Dauerhaft zulassen* freigeben. Siehe [Googles 24-Stunden-Sperre & Keep Android Open](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/getting-started/google-24h-lock).
</details>

## Installation, Shizuku & Root

<details>
<summary>Brauche ich Root für stille Hintergrundinstallationen?</summary>

Nein. Ab Android 11 nutzt **Shizuku** Androids integriertes *Kabelloses Debugging* für stille Installationen ohne Root, ohne Bootloader-Entsperrung und ohne Einschränkung bei Banking-Apps oder Play Integrity. Siehe [Shizuku & Hintergrundinstallation](https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/shizuku/background-installation).
</details>

<details>
<summary>Warum muss ich Shizuku nach einem Handy-Neustart wieder starten?</summary>

Ohne Root beendet Android beim Neustart aus Sicherheitsgründen alle Debugging-Dienste. Das 6-stellige Pairing muss **nicht** wiederholt werden – öffne nach dem Neustart einfach Shizuku und tippe einmal auf **Start**.
</details>

<details>
<summary>Braucht „Kabelloses Debugging“ unbedingt WLAN?</summary>

Ja, aber nur zum Starten von Shizuku. Sobald Shizuku *„Shizuku läuft“* meldet, kannst du WLAN wieder ausschalten und der Dienst bleibt aktiv.
</details>

<details>
<summary>Wie funktioniert der optionale Root-Fallback (su)?</summary>

Sind auf gerooteten Geräten (Magisk, KernelSU, APatch) sowohl Shizuku als auch **Root-Installer (`su`)** aktiv, nutzt ApkUp zuerst Shizuku und wechselt nahtlos auf `su`, falls Shizuku nach einem Neustart noch nicht läuft. Beim Backup-Import wird `useRootInstaller` sicherheitshalber auf `false` zurückgesetzt.
</details>

<details>
<summary>Was passiert, wenn Shizuku während eines Updates stoppt?</summary>

Dein Download geht nicht verloren – ApkUp fällt automatisch auf Root (falls aktiv) oder den normalen Android-Bestätigungsdialog zurück.
</details>

## App-Verwaltung, Filter, Import & Backups

<details>
<summary>Was ist der Unterschied zwischen „Diese Version überspringen“ und „App dauerhaft ignorieren“?</summary>

**Diese Version überspringen** blendet nur genau diesen `versionCode` aus und meldet dich automatisch wieder beim nächsten Update. **App dauerhaft ignorieren** schließt die App komplett aus, bis du sie wieder freigibst. Siehe [Apps, Filter, Rollbacks & Sicherung](https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/manage/app-management-and-backup).
</details>

<details>
<summary>Kann ich von Obtainium, ObtainX oder App Watcher umziehen – oder meine GitHub-Stars importieren?</summary>

Ja. Unter **Setup → Erweiterte Einstellungen → Sicherung, Import & Diagnose → Import/Export** erkennt **Aus Datei** ApkUp-, Obtainium-, ObtainX- und App-Watcher-Dateien automatisch (inklusive Zusammenführen/Ersetzen), und **Aus Stars** lädt deine GitHub-, GitLab- und Codeberg-Favoriten mit dreistufiger Paketerkennung. Siehe [Obtainium-Migration & Sync](https://app.gitbook.com/s/Nmaa58rrecpTXEF5P3cZ/manage/obtainium-sync).
</details>

<details>
<summary>Was bringen Rollback-Sicherungen und wie viel Speicher belegen sie?</summary>

Rollback-Sicherungen legen vor einem Update Sicherheitskopien deiner installierten Basis- + Split-APKs ab, damit du über den **Update-Verlauf** zurückspringen kannst. Speicherlimit (`256 MB`, `512 MB`, `1 GB` Standard, `2 GB`) und Aufbewahrungsdauer (`7`, `14`, `30 Tage` oder `Nie`) legst du unter **Rollbacks** fest.
</details>

<details>
<summary>Enthalten JSON-Sicherungen APK-Dateien oder geheime Tokens?</summary>

Nein. Das JSON-Backup speichert ausschließlich Einstellungen, Prioritäten, Filter und Repo-Verknüpfungen (wenige KB) – niemals APKs und niemals geheime Tokens.
</details>

## Barrierefreiheit, Benachrichtigungen & Akku

<details>
<summary>Gibt es einen eigenen Barrierefreiheits-Modus?</summary>

Ja. Ein Tipp aktiviert den **Barrierefreien Modus** (`WCAG 2.2` AA/AAA-orientiert mit fester, nicht überlappender Navigationsleiste, mindestens 13 sp Textgröße, `48.dp`-Touch-Flächen, einspaltigen Listen und reduzierter Bewegung) samt kontraststarkem Solar-Theme (`Auto / Light / Dark`). Siehe [Barrierefreiheit & Accessible Mode](https://app.gitbook.com/s/89u3tnhLwuk4qWSAophU/getting-started/accessibility).
</details>

<details>
<summary>Warum erhalte ich keine Update-Benachrichtigungen im Hintergrund?</summary>

Prüfe die Benachrichtigungsberechtigung für ApkUp (ab Android 13 erforderlich) und stelle den Akku-Modus von ApkUp (und ggf. Shizuku) auf **Nicht eingeschränkt** – besonders auf Geräten von Xiaomi, Samsung und OnePlus.
</details>

<details>
<summary>Ist ApkUp kostenlos, Open Source und werbefrei?</summary>

Ja. ApkUp ist zu 100 % Open Source unter **`GPL-3.0-or-later`** – komplett ohne Werbung, Analyse-SDKs oder Telemetrie-Server. Siehe [Lizenzen & Drittanbieter-Hinweise](https://app.gitbook.com/s/FKWyGz727JfaVZ9gTxZ1/licensing).
</details>
