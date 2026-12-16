import { existsSync, readFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export interface LangPair {
  en: string;
  de: string;
}

const DEFAULT_FALLBACK_VERSION = '1.51.0';
const DEFAULT_FALLBACK_BUILD = '269';

function readRepoVersionProps(): { version: string; build: string } {
  try {
    const here = dirname(fileURLToPath(import.meta.url));
    const candidates = [
      resolve(here, '../../../version.properties'),
      resolve(here, '../../../../version.properties'),
      resolve(process.cwd(), '../version.properties'),
      resolve(process.cwd(), 'version.properties'),
    ];
    const propsPath = candidates.find((candidate) => existsSync(candidate));
    if (!propsPath) {
      return { version: DEFAULT_FALLBACK_VERSION, build: DEFAULT_FALLBACK_BUILD };
    }
    const raw = readFileSync(propsPath, 'utf8');
    const map: Record<string, string> = {};
    for (const line of raw.split(/\r?\n/)) {
      const match = line.match(/^\s*([A-Z0-9_]+)\s*=\s*(.*)\s*$/);
      if (match) map[match[1]] = match[2].trim();
    }
    const major = map.VERSION_MAJOR;
    const minor = map.VERSION_MINOR;
    const patch = map.VERSION_PATCH;
    const pre = map.VERSION_PRE_RELEASE;
    const code = map.VERSION_CODE;
    if (major && minor && patch && code) {
      return {
        version: `${major}.${minor}.${patch}${pre ? `-${pre}` : ''}`,
        build: code,
      };
    }
  } catch {
    // Fallback to static constants below
  }
  return { version: DEFAULT_FALLBACK_VERSION, build: DEFAULT_FALLBACK_BUILD };
}

const REPO_VERSION = readRepoVersionProps();

export const SITE = {
  repoUrl: 'https://github.com/DurchEins/apkup',
  sponsorsUrl: 'https://github.com/sponsors/DurchEins',
  releasesUrl: 'https://github.com/DurchEins/apkup/releases/latest',
  wikiUrl: 'https://github.com/DurchEins/apkup/wiki',
  issuesUrl: 'https://github.com/DurchEins/apkup/issues',
  securityUrl: 'https://github.com/DurchEins/apkup/blob/main/SECURITY.md',
  privacyUrl: 'https://github.com/DurchEins/apkup/blob/main/PRIVACY.md',
  licenseUrl: 'https://github.com/DurchEins/apkup/blob/main/LICENSE',
  fallbackVersion: REPO_VERSION.version,
  fallbackBuild: REPO_VERSION.build,
};

export const SOURCES = [
  {
    id: 'github',
    name: 'GitHub',
    tag: 'GraphQL + Releases',
    en: 'Built-in FOSS mappings, batched GraphQL checks with optional PAT, regex asset filters, and SHA-256 verification.',
    de: 'Integrierte FOSS-Zuordnungen, gebündelte GraphQL-Abfragen mit optionalem Token, Regex-Asset-Filter und SHA-256-Prüfung.',
  },
  {
    id: 'gitlab',
    name: 'GitLab',
    tag: 'Nested Subgroups',
    en: 'Supports gitlab.com and self-hosted instances, including multi-level subgroup paths and host-isolated tokens.',
    de: 'Unterstützt gitlab.com sowie selbst gehostete Instanzen – inklusive mehrstufiger Subgroups und host-isolierter Tokens.',
  },
  {
    id: 'codeberg',
    name: 'Codeberg / Forgejo',
    tag: 'Self-Hosted Ready',
    en: 'Track releases directly from Codeberg, Forgejo, or Gitea instances with automatic architecture matching.',
    de: 'Verfolge Releases direkt von Codeberg, Forgejo oder Gitea inklusive automatischer Geräte-Architektur-Erkennung.',
  },
  {
    id: 'fdroid',
    name: 'F-Droid Index V2',
    tag: 'RFC 7396 Diffs + TOFU',
    en: 'Native Index V2 incremental diffs with cryptographic JAR certificate verification and custom HTTPS repo presets.',
    de: 'Native inkrementelle Index-V2-Diffs mit kryptografischer JAR-Zertifikatsprüfung und benutzerdefinierten HTTPS-Repos.',
  },
  {
    id: 'izzy',
    name: 'IzzyOnDroid',
    tag: 'Signed Index V2',
    en: 'Zero-leak local version comparison against signed IzzyOnDroid indexes — your app list stays on your device.',
    de: 'Lokaler Versionsabgleich gegen signierte IzzyOnDroid-Indizes – deine App-Liste verlässt niemals dein Gerät.',
  },
  {
    id: 'apkmirror',
    name: 'APKMirror',
    tag: '.apkm + Cloudflare',
    en: 'Direct in-app downloads and .apkm split-bundle extraction with automatic Cloudflare WebView & browser fallback.',
    de: 'Direkte In-App-Downloads und .apkm-Split-Entpackung samt automatischer Cloudflare-WebView-Auflösung und Browser-Fallback.',
  },
  {
    id: 'playstore',
    name: 'Google Play Store',
    tag: 'Anonymous Delta',
    en: 'Anonymous session tokens via Aurora Dispenser with a minimized device profile — no Google account required.',
    de: 'Anonyme Sitzungs-Tokens über Aurora Dispenser mit minimiertem Geräteprofil – ganz ohne Google-Konto.',
  },
  {
    id: 'selfupdater',
    name: 'Verified Self-Updater',
    tag: 'SHA256SUMS + Beta',
    en: 'Checks official GitHub releases with SHA256SUMS + certificate validation and an opt-in Beta channel.',
    de: 'Prüft offizielle GitHub-Releases samt SHA256SUMS- & Zertifikatsschutz sowie optionalem Beta-Kanal.',
  },
];

export const SHOWCASE_SCREENS = [
  {
    id: 'updates',
    enLabel: 'Updates',
    deLabel: 'Updates',
    enTitle: 'One tap to update, or batch-select on long press',
    deTitle: 'Ein Tipp zum Update – oder Mehrfachauswahl per langem Druck',
    enDesc: 'See version deltas, release notes, source pills, and live overall WorkManager ETA progress in one calm Material 3 Expressive view.',
    deDesc: 'Versionssprünge, Release-Notes, Quellen-Pills und der Live-Gesamtfortschritt mit Restzeit-Anzeige in einer klaren Oberfläche.',
    enImg: 'assets/screenshots/en/01_updates.png',
    deImg: 'assets/screenshots/de/01_updates.png',
  },
  {
    id: 'details',
    enLabel: 'Update Details',
    deLabel: 'Update-Details',
    enTitle: 'Full transparency before every install',
    deTitle: 'Volle Transparenz vor jeder Installation',
    enDesc: 'Inspect release changelogs, save single APKs or .apks bundles, skip a specific version, or ignore an app permanently.',
    deDesc: 'Prüfe Changelogs, speichere einzelne APKs oder .apks-Bundles, überspringe eine Version oder blende Apps dauerhaft aus.',
    enImg: 'assets/screenshots/en/02_details.png',
    deImg: 'assets/screenshots/de/02_details.png',
  },
  {
    id: 'apps-list',
    enLabel: 'Apps List',
    deLabel: 'Apps-Liste',
    enTitle: 'Manage installed user & system apps',
    deTitle: 'Installierte Benutzer- & System-Apps verwalten',
    enDesc: 'Clean separation between User and System apps with instant search, A–Z sections, Watchlist tracking, and source filters.',
    deDesc: 'Klare Trennung zwischen Benutzer- und System-Apps mit Sofortsuche, A–Z-Abschnitten, Merkliste und Quellen-Filtern.',
    enImg: 'assets/screenshots/en/03_apps_list.png',
    deImg: 'assets/screenshots/de/03_apps_list.png',
  },
  {
    id: 'apps-grid',
    enLabel: 'Apps Grid',
    deLabel: 'Apps-Raster',
    enTitle: 'Switch between compact grid tiles and detailed list',
    deTitle: 'Wechsle zwischen kompaktem Raster und Detail-Liste',
    enDesc: 'Toggle display density on the fly and filter by GitHub/Sideload, Watched, or Recently Updated.',
    deDesc: 'Passe die Darstellungsdichte jederzeit an und filtere nach GitHub/Sideload, Beobachtet oder Kürzlich aktualisiert.',
    enImg: 'assets/screenshots/en/04_apps_grid.png',
    deImg: 'assets/screenshots/de/04_apps_grid.png',
  },
  {
    id: 'app-actions',
    enLabel: 'App Actions',
    deLabel: 'App-Aktionen',
    enTitle: 'Custom bindings, pre-release channels & source pinning',
    deTitle: 'Eigene Repos, Vorabversionen & Quellen-Pinning',
    enDesc: 'Pin individual apps to a preferred source, configure Beta/RC/Alpha/Nightly channels, or bind custom GitHub/GitLab/Codeberg repos.',
    deDesc: 'Pinne einzelne Apps an eine Quelle, wähle Beta/RC/Alpha/Nightly-Kanäle oder verknüpfe eigene GitHub-/GitLab-/Codeberg-Repos.',
    enImg: 'assets/screenshots/en/05_app_details.png',
    deImg: 'assets/screenshots/de/05_app_details.png',
  },
  {
    id: 'sources',
    enLabel: 'Sources & Theme',
    deLabel: 'Quellen & Theme',
    enTitle: 'Reorder sources & customize Material 3 Expressive',
    deTitle: 'Quellen priorisieren & Material 3 Expressive anpassen',
    enDesc: 'Drag-and-drop source priority, toggle Dynamic Color (Material You), or switch between Dark, Off-White Light, and System themes.',
    deDesc: 'Sortiere Quellen per Drag-and-Drop, aktiviere Dynamic Color (Material You) und wechsle zwischen Dark, Off-White Light und System.',
    enImg: 'assets/screenshots/en/06_settings_sources.png',
    deImg: 'assets/screenshots/de/06_settings_sources.png',
  },
  {
    id: 'schedule',
    enLabel: 'Background & Shizuku',
    deLabel: 'Hintergrund & Shizuku',
    enTitle: 'Optional Shizuku & Root silent background updates',
    deTitle: 'Optionale Hintergrund-Updates mit Shizuku & Root',
    enDesc: 'Configure Wi-Fi-only and charging guards, active time windows, automatic rollback backups, and Shizuku or Root (su) installs.',
    deDesc: 'Konfiguriere WLAN- und Lade-Schutzregeln, Zeitfenster, automatische Rollback-Backups sowie optionale Shizuku- oder Root-Updates.',
    enImg: 'assets/screenshots/en/07_settings_schedule.png',
    deImg: 'assets/screenshots/de/07_settings_schedule.png',
  },
  {
    id: 'about',
    enLabel: 'Backup & About',
    deLabel: 'Backup & Über',
    enTitle: 'Obtainium sync, self-updater & Beta opt-in',
    deTitle: 'Obtainium-Sync, Selbst-Updater & Beta-Kanal',
    enDesc: 'Import/export Obtainium JSON configs, back up all settings, export sanitized diagnostic logs, or opt into ApkUp beta releases.',
    deDesc: 'Importiere/exportiere Obtainium-JSONs, sichere alle Einstellungen, exportiere Diagnose-Logs oder teste ApkUp-Beta-Builds.',
    enImg: 'assets/screenshots/en/08_settings_about.png',
    deImg: 'assets/screenshots/de/08_settings_about.png',
  },
  {
    id: 'whats-new',
    enLabel: 'What’s New',
    deLabel: 'Was ist neu?',
    enTitle: 'Monthly grouped in-app changelog',
    deTitle: 'Monatlich gruppiertes In-App-Changelog',
    enDesc: 'Clean release notes grouped by real release months with feature highlight banners and user-friendly explanations.',
    deDesc: 'Übersichtliche Release-Notes nach echten Release-Monaten mit Highlight-Bannern und leicht verständlichen Texten.',
    enImg: 'assets/screenshots/en/09_whats_new.png',
    deImg: 'assets/screenshots/de/09_whats_new.png',
  },
  {
    id: 'history',
    enLabel: 'Update History',
    deLabel: 'Update-Verlauf',
    enTitle: 'Update history with rollback backups',
    deTitle: 'Update-Verlauf mit Rollback-Sicherungen',
    enDesc: 'Every update is logged locally with quick rollback links to restore previous versions if needed.',
    deDesc: 'Jedes Update wird lokal protokolliert – inklusive direkter Rollback-Links auf vorherige Versionen.',
    enImg: 'assets/screenshots/en/10_history.png',
    deImg: 'assets/screenshots/de/10_history.png',
  },
];

export const MIRRORS = [
  {
    name: 'Zapstore',
    url: 'https://zapstore.dev/apps/com.apkup',
    badgeEn: 'Signed Nostr Releases',
    badgeDe: 'Signierte Nostr-Releases',
    color: '#A855F7',
    outdated: false,
  },
  {
    name: 'GitLab Releases',
    url: 'https://gitlab.com/DurchEins1/apkup/-/releases',
    badgeEn: 'Official Mirror',
    badgeDe: 'Offizieller Mirror',
    color: '#FC6D26',
    outdated: false,
  },
  {
    name: 'itch.io',
    url: 'https://durcheins.itch.io/apkup',
    badgeEn: 'Direct APK Download',
    badgeDe: 'Direkter APK-Download',
    color: '#FA5C5C',
    outdated: false,
  },
  {
    name: 'Komi Store',
    url: 'https://komistore.app',
    badgeEn: 'FOSS Store',
    badgeDe: 'FOSS-Store',
    color: '#6366F1',
    outdated: false,
  },
  {
    name: 'AlternativeTo',
    url: 'https://alternativeto.net/software/apkup/about/',
    badgeEn: 'Reviews & Info',
    badgeDe: 'Bewertungen & Infos',
    color: '#38BDF8',
    outdated: false,
  },
  {
    name: 'APKPure',
    url: 'https://apkpure.com/apkup/com.apkup',
    badgeEn: 'Delayed Updates',
    badgeDe: 'Verzögerte Updates',
    color: '#D97706',
    outdated: false,
  },
  {
    name: 'Uptodown',
    url: 'https://apkup.en.uptodown.com/android',
    badgeEn: 'Delayed Updates',
    badgeDe: 'Verzögerte Updates',
    color: '#D97706',
    outdated: false,
  },
  {
    name: 'Appteka',
    url: 'https://appteka.store/app/c0cr341070',
    badgeEn: 'Outdated',
    badgeDe: 'Veraltet',
    color: '#EF4444',
    outdated: true,
  },
  {
    name: 'Amazon Appstore',
    url: 'https://www.amazon.com/gp/product/B0HR5TXL8R',
    badgeEn: 'Outdated',
    badgeDe: 'Veraltet',
    color: '#EF4444',
    outdated: true,
  },
];

export const FAQS = [
  {
    qEn: 'Do I need Root for silent background updates?',
    qDe: 'Brauche ich Root für lautlose Hintergrund-Updates?',
    aEn: 'No. ApkUp supports Shizuku out of the box, which grants elevated PackageInstaller permissions on stock Android (Android 11+ via Wireless Debugging or ADB) without rooting your device. Optional Root (su) is also supported for users who already run rooted devices or want single-tap in-place rollbacks.',
    aDe: 'Nein. ApkUp unterstützt Shizuku nativ – damit funktionieren lautlose Hintergrund-Installationen auf ungerooteten Geräten (ab Android 11 bequem per Wireless Debugging oder ADB). Optionales Root (su) wird zusätzlich unterstützt, etwa für direkte In-Place-Rollbacks.',
  },
  {
    qEn: 'Does Google Play Store checking require my Google account?',
    qDe: 'Benötigt die Google-Play-Store-Prüfung mein Google-Konto?',
    aEn: 'No. ApkUp uses anonymous session tokens from the community Aurora Dispenser together with a privacy-minimized device compatibility profile (CPU ABI, Android SDK, density, and language) to fetch compatible updates without any personal login.',
    aDe: 'Nein. ApkUp nutzt anonyme Sitzungs-Tokens des Community-Aurora-Dispensers zusammen mit einem minimierten Geräteprofil (CPU-ABI, Android-SDK, Displaydichte und Sprache) – ganz ohne persönliches Google-Konto.',
  },
  {
    qEn: 'How does ApkUp protect me from tampered or incompatible APKs?',
    qDe: 'Wie schützt mich ApkUp vor manipulierten oder inkompatiblen APKs?',
    aEn: 'Before any installer runs, ApkUp cryptographically verifies APK Signature Scheme v2/v3 certificates against the installed app, validates SHA-256 digests and signed F-Droid indexes, blocks version downgrades, checks minSdk/ABI compatibility, and isolates .apkm extraction against Zip-Slip and decompression bombs.',
    aDe: 'Vor jeder Installation prüft ApkUp kryptografisch die APK-Signaturzertifikate (v2/v3) gegen die installierte App, validiert SHA-256-Prüfsummen sowie signierte F-Droid-Indizes, blockiert Downgrades, prüft minSdk/ABI und härtet die .apkm-Entpackung gegen Zip-Slip ab.',
  },
  {
    qEn: 'Can I migrate my tracked apps from Obtainium or App Watcher?',
    qDe: 'Kann ich meine Apps aus Obtainium oder App Watcher übernehmen?',
    aEn: 'Yes. ApkUp includes an interactive Obtainium JSON import preview (for app bindings, custom F-Droid repos, and watchlist candidates) as well as Obtainium JSON export and direct App Watcher watchlist import.',
    aDe: 'Ja. ApkUp bietet eine interaktive Obtainium-JSON-Importvorschau (inklusive App-Verknüpfungen, eigener F-Droid-Repos und Merklisten-Kandidaten), einen Obtainium-Export sowie den direkten Import von App-Watcher-Listen.',
  },
  {
    qEn: 'How do ApkUp self-updates and the Beta channel work?',
    qDe: 'Wie funktionieren Selbst-Updates und der optionale Beta-Kanal?',
    aEn: 'ApkUp checks official GitHub releases (stable-only by default) and validates SHA256SUMS digests plus signing certificates before updating itself. Under Setup → About, you can opt into the Beta channel at any time and cleanly return to stable on opt-out.',
    aDe: 'ApkUp prüft offizielle GitHub-Releases (standardmäßig nur Stable) und verifiziert vor dem Selbst-Update sowohl SHA256SUMS als auch das Signaturzertifikat. Unter Setup → Über lässt sich jederzeit der Beta-Kanal aktivieren und wieder deaktivieren.',
  },
  {
    qEn: 'Does ApkUp collect any analytics, crash logs, or telemetry?',
    qDe: 'Sammelt ApkUp Analysedaten, Absturzberichte oder Telemetrie?',
    aEn: 'Zero. ApkUp has no developer backend, no ads, no analytics SDKs, and no telemetry. First-launch source consent ensures zero network requests run until you choose your sources, and preferences/tokens are encrypted at rest with Google Tink (AES-256-GCM).',
    aDe: 'Null. ApkUp hat keinen Entwickler-Server, keine Werbung, keine Analyse-SDKs und keine Telemetrie. Durch den Erststart-Dialog werden erst nach deiner Quellenauswahl Anfragen gesendet; Tokens und Einstellungen liegen AES-256-GCM-verschlüsselt auf dem Gerät.',
  },
];
