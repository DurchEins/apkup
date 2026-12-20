import { existsSync, readdirSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = dirname(fileURLToPath(import.meta.url));
const websiteDir = resolve(__dirname, '..');
const repoRoot = resolve(websiteDir, '..');

const VALID_CATEGORIES = new Set(['official', 'community', 'legacy']);
const VALID_STATUSES = new Set(['active', 'delayed', 'outdated']);
const VALID_SURFACES = new Set(['website', 'llms', 'release_notes', 'app', 'docs']);

const errors = [];

function fail(msg) {
  errors.push(msg);
}

function readText(relPath) {
  const fullPath = join(repoRoot, relPath);
  if (!existsSync(fullPath)) {
    fail(`Missing required file: ${relPath}`);
    return '';
  }
  return readFileSync(fullPath, 'utf8');
}

// 1. Validate release-channels.json schema & invariants
const channelsPath = join(repoRoot, 'release-channels.json');
if (!existsSync(channelsPath)) {
  console.error('FAIL: release-channels.json not found in repository root.');
  process.exit(1);
}

let manifest;
try {
  manifest = JSON.parse(readFileSync(channelsPath, 'utf8'));
} catch (err) {
  console.error(`FAIL: release-channels.json is not valid JSON: ${err.message}`);
  process.exit(1);
}

const channels = Array.isArray(manifest?.channels) ? manifest.channels : [];
if (channels.length === 0) {
  fail('release-channels.json: "channels" must be a non-empty array.');
}

const seenIds = new Set();
const seenNames = new Set();

for (const ch of channels) {
  if (!ch || typeof ch !== 'object') {
    fail('release-channels.json: channel entry must be an object.');
    continue;
  }
  const label = ch.id || ch.name || '<unnamed>';
  if (typeof ch.id !== 'string' || !/^[a-z0-9-]+$/.test(ch.id)) {
    fail(`release-channels.json [${label}]: invalid or missing stable "id".`);
  } else if (seenIds.has(ch.id)) {
    fail(`release-channels.json [${label}]: duplicate "id".`);
  } else {
    seenIds.add(ch.id);
  }

  if (typeof ch.name !== 'string' || !ch.name.trim()) {
    fail(`release-channels.json [${label}]: missing display "name".`);
  } else if (seenNames.has(ch.name)) {
    fail(`release-channels.json [${label}]: duplicate "name" (${ch.name}).`);
  } else {
    seenNames.add(ch.name);
  }

  if (typeof ch.url !== 'string' || !ch.url.startsWith('https://')) {
    fail(`release-channels.json [${label}]: "url" must start with https://.`);
  }
  if (!VALID_CATEGORIES.has(ch.category)) {
    fail(`release-channels.json [${label}]: invalid category "${ch.category}".`);
  }
  if (!VALID_STATUSES.has(ch.status)) {
    fail(`release-channels.json [${label}]: invalid status "${ch.status}".`);
  }
  if (!Array.isArray(ch.surfaces) || ch.surfaces.length === 0) {
    fail(`release-channels.json [${label}]: "surfaces" must be a non-empty array.`);
  } else {
    for (const s of ch.surfaces) {
      if (!VALID_SURFACES.has(s)) {
        fail(`release-channels.json [${label}]: unknown surface "${s}".`);
      }
    }
  }
  if (ch.surfaces?.includes('website') && ch.showInMirrors !== false) {
    if (!ch.website?.badgeEn || !ch.website?.badgeDe || !ch.website?.color) {
      fail(`release-channels.json [${label}]: website mirror channel requires website.{badgeEn,badgeDe,color}.`);
    }
  }
  if (ch.surfaces?.includes('release_notes')) {
    if (!ch.releaseNotesBadge?.imageUrl || !ch.releaseNotesBadge?.alt) {
      fail(`release-channels.json [${label}]: release_notes channel requires releaseNotesBadge.{imageUrl,alt}.`);
    }
  }
}

// 2. Check website/public/llms.txt
const llmsTxt = readText('website/public/llms.txt');
if (llmsTxt) {
  if (/https:\/\/gitlab\.com\/DurchEins\/apkup(?![0-9A-Za-z_-])/i.test(llmsTxt) || llmsTxt.includes('https://gitlab.com/DurchEins/apkup)')) {
    fail('website/public/llms.txt: contains broken GitLab URL "https://gitlab.com/DurchEins/apkup" (missing "1").');
  }
  for (const ch of channels.filter((c) => c.surfaces?.includes('llms'))) {
    const expectedUrl = ch.llmsUrl || ch.url;
    if (!llmsTxt.includes(expectedUrl)) {
      fail(`website/public/llms.txt: missing URL for "${ch.name}" (${expectedUrl}). Run "npm run build" in website/.`);
    }
  }
}

// 3. Check all 34 website/src/i18n/*.json files
const i18nDir = join(websiteDir, 'src', 'i18n');
const localeFiles = existsSync(i18nDir)
  ? readdirSync(i18nDir).filter((f) => f.endsWith('.json')).sort()
  : [];

if (localeFiles.length === 0) {
  fail('website/src/i18n: no locale JSON files found.');
}

const websiteMirrors = channels.filter((c) => c.surfaces?.includes('website') && c.showInMirrors !== false);

for (const file of localeFiles) {
  const fullPath = join(i18nDir, file);
  let dict;
  try {
    dict = JSON.parse(readFileSync(fullPath, 'utf8'));
  } catch (err) {
    fail(`website/src/i18n/${file}: invalid JSON (${err.message}).`);
    continue;
  }
  const badges = dict?.downloadsPage?.mirrorBadges || {};
  const descs = dict?.downloadsPage?.mirrorDescs || {};
  for (const ch of websiteMirrors) {
    if (typeof badges[ch.name] !== 'string' || !badges[ch.name].trim()) {
      fail(`website/src/i18n/${file}: missing downloadsPage.mirrorBadges["${ch.name}"].`);
    }
    if (typeof descs[ch.name] !== 'string' || !descs[ch.name].trim()) {
      fail(`website/src/i18n/${file}: missing downloadsPage.mirrorDescs["${ch.name}"].`);
    }
  }
}

// 4. Check .github/workflows/release.yml
const releaseYml = readText('.github/workflows/release.yml');
if (releaseYml) {
  const readsManifest = releaseYml.includes('release-channels.json');
  if (!readsManifest) {
    for (const ch of channels.filter((c) => c.surfaces?.includes('release_notes'))) {
      if (!releaseYml.includes(ch.url)) {
        fail(`.github/workflows/release.yml: missing URL for "${ch.name}" (${ch.url}) and does not read release-channels.json.`);
      }
    }
  }
}

// 5. Check app/src/main/kotlin/com/apkup/ui/component/SupportCommunitySheet.kt
const supportSheet = readText('app/src/main/kotlin/com/apkup/ui/component/SupportCommunitySheet.kt');
if (supportSheet) {
  for (const ch of channels.filter((c) => c.surfaces?.includes('app'))) {
    const expectedUrl = ch.appUrl || ch.repoUrl || ch.url;
    if (!supportSheet.includes(`"${expectedUrl}"`)) {
      fail(`app/src/main/kotlin/com/apkup/ui/component/SupportCommunitySheet.kt: missing constant URL for "${ch.name}" (${expectedUrl}).`);
    }
  }
}

// 6. Check SECURITY.md
const securityMd = readText('SECURITY.md');
if (securityMd) {
  for (const ch of channels.filter((c) => c.surfaces?.includes('docs'))) {
    if (!securityMd.includes(ch.name)) {
      fail(`SECURITY.md: missing channel name "${ch.name}".`);
    }
  }
}

// 7. Check README.md
const readmeMd = readText('README.md');
if (readmeMd) {
  for (const ch of channels) {
    if (!readmeMd.includes(ch.url)) {
      fail(`README.md: missing canonical URL for "${ch.name}" (${ch.url}).`);
    }
  }
}

// 8. Check CI/CD documentation (wiki doc + optional gitbook paths if present)
const docCandidates = [
  'website/src/data/wiki/Tech-CI-CD,-Single-Artifact-Releases-&-Checksums.md',
  'gitbook/en/architecture/ci-cd-releases-checksums.md',
  'gitbook/de/architecture/ci-cd-releases-checksums.md',
];
let checkedDocFiles = 0;
for (const relPath of docCandidates) {
  const fullPath = join(repoRoot, relPath);
  if (!existsSync(fullPath)) continue;
  checkedDocFiles++;
  const docText = readFileSync(fullPath, 'utf8');
  for (const ch of channels.filter((c) => c.surfaces?.includes('docs'))) {
    if (!docText.includes(ch.name)) {
      fail(`${relPath}: missing channel name "${ch.name}".`);
    }
  }
}
if (checkedDocFiles === 0) {
  fail('No CI/CD release documentation file found to verify.');
}

if (errors.length > 0) {
  console.error(`\n❌ Release channel consistency check failed with ${errors.length} error(s):\n`);
  for (const err of errors) {
    console.error(`  - ${err}`);
  }
  process.exit(1);
}

console.log(
  `✅ Release channel consistency check passed (${channels.length} channels, ${localeFiles.length} i18n locales, ${checkedDocFiles} CI/CD doc file(s), 0 errors).`
);
