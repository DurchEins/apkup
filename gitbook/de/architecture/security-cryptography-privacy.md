---
description: "Defense-in-Depth-Sicherheitsmodell: APK-Signaturprüfung, Google Tink AES-256-GCM, Zip-Slip-Schutz, Host-Isolation und Null-Telemetrie."
icon: shield-halved
---

# Sicherheit, Kryptografie & Datenschutz

Diese Seite dokumentiert ApkUps mehrschichtiges Sicherheitsmodell (*Defense-in-Depth*), kryptografische Prüfebenen, Archivhärtung und Null-Telemetrie-Garantien.

## 1. APK-Integrität & Signaturprüfung vor der Installation

{% include ".gitbook/includes/signature-protection.md" %}

- **`ApkIntegrityVerifier`:**
  - **Signaturzertifikat-Abgleich:** Liest APK-Signature-Scheme-v2/v3-Zertifikate aus geladenen APKs (sowie Split-Basispaketen) aus und vergleicht sie vor der Übergabe an `PackageInstaller`, Shizuku oder Root (`su`) mit der installierten App.
  - **Downgrade-Schutz:** Blockiert unbeabsichtigte `versionCode`-Downgrades innerhalb regulärer Update-Abläufe.
  - **SHA-256-Digest-Prüfung (`verifyFileSha256`):** Validiert normalisierte 64-stellige Hex-SHA-256-Digests, sobald eine Quelle `expectedSha256` liefert (verpflichtend bei F-Droid/IzzyOnDroid, unterstützt bei GitHub-/Codeberg-Releases sowie den `SHA256SUMS` des Self-Updaters).

## 2. Verschlüsselter Speicher & Netzwerkhärtung

{% include ".gitbook/includes/encrypted-tokens.md" %}

- **Google Tink (`AES-256-GCM`) + Android Keystore:** `TinkSecurePrefsBackend` und `SecurePrefsStore` verschlüsseln Einstellungen sowie optionale Personal Access Tokens für GitHub/GitLab/Codeberg im Ruhezustand über hardwaregestützte Android-Keystore-Schlüssel.
- **Allowlist-Durchsetzung:** `SecurePrefsStore` erzwingt eine explizite Schlüssel-Allowlist, damit beim Backup-Import keine unerwarteten oder manipulierten Einstellungen eingeschleust werden können.
- **Ausschließlicher HTTPS-Transport:** Unverschlüsselter HTTP-Verkehr ist strikt deaktiviert (`cleartextTrafficPermitted="false"`).
- **Host-isolierte Zugangsdaten:** Personal Access Tokens sind fest an ihren jeweiligen Host gebunden und werden bei host-übergreifenden HTTP-Weiterleitungen automatisch entfernt.
- **Keine Cloud-Backups & keine Telemetrie:** `android:allowBackup="false"` verhindert das Auslesen verschlüsselter Präferenzen über Cloud-/ADB-Backups; ApkUp enthält keinerlei Analyse-SDKs oder Tracking-Server, und das Erststart-Onboarding stellt sicher, dass vor deiner Quellen-Freigabe keine externen Netzwerkaufrufe stattfinden.

## 3. Archiv-, UI- & Prozess-Härtung

- **`.apkm`-Split-Archiv-Härtung:** Beim Entpacken werden kanonische Pfade gegen **Zip-Slip**-Directory-Traversal geprüft sowie harte Byte-Obergrenzen pro Eintrag und Gesamtgröße gegen **Dekompressions-Bomben** im privaten App-Speicher erzwungen.
- **Tapjacking-Schutz:** Kritische Bestätigungsschaltflächen filtern verdeckte Berührungen (`filterTouchesWhenObscured`).
- **Verifizierte App-Links & Deep-Link-Härtung:** Verifizierte App-Links (`https://durcheins.github.io/apkup/open/`) prüfen über `https://durcheins.github.io/.well-known/assetlinks.json` gegen das offizielle Release-Signaturzertifikat. Eingehende `fdroidrepo://`-, `fdroidrepos://`-, `obtainium://`- und App-Link-Intents laufen durch `DeepLinkParser` (`https://`-Pflicht, SSRF-Sperre `allowLanHosts = false`, Nutzlast-/Paketprüfung sowie Ignorieren von `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`), werden über `onNewIntent` einmalig konsumiert und erfordern vor dem Import immer ein explizites Bestätigungs-Sheet.
- **Bereinigte Diagnose-Logs (`AppJournal`):** Diagnose-Exporte schwärzen vor dem Speichern automatisch Tokens, Authorization-Header und sensible URL-Parameter.

## Offizielle Richtlinien

- [Sicherheitsrichtlinie (`SECURITY.md`)](https://github.com/DurchEins/apkup/blob/main/SECURITY.md)
- [Datenschutzerklärung (`PRIVACY.md`)](https://github.com/DurchEins/apkup/blob/main/PRIVACY.md)
