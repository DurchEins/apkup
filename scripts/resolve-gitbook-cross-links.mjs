#!/usr/bin/env node
/**
 * Replaces XSPACE_<SECTION>_<LANG> cross-space sentinels across gitbook/
 * with real GitBook space IDs once GitBook Site Sync creates/links the 10 spaces.
 *
 * Usage:
 *   node scripts/resolve-gitbook-cross-links.mjs mapping.json
 *
 * Example mapping.json:
 * {
 *   "XSPACE_GUIDES_EN": "abc123...",
 *   "XSPACE_GUIDES_DE": "def456..."
 * }
 */
import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

const mapFile = process.argv[2];
if (!mapFile) {
  console.error('Usage: node scripts/resolve-gitbook-cross-links.mjs <mapping.json>');
  process.exit(1);
}

const mapping = JSON.parse(readFileSync(resolve(mapFile), 'utf8'));
const rootDir = resolve(import.meta.dirname, '..', 'gitbook');

function walk(dir, out = []) {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) walk(full, out);
    else if (name.endsWith('.md')) out.push(full);
  }
  return out;
}

const sentinelRegex = /\bXSPACE_[A-Z0-9_]+\b/g;
const files = walk(rootDir);
let updatedFiles = 0;

for (const file of files) {
  const before = readFileSync(file, 'utf8');
  const after = before.replace(sentinelRegex, (key) => mapping[key] ?? key);
  if (after !== before) {
    writeFileSync(file, after, 'utf8');
    updatedFiles++;
  }
}

console.log(`Resolved sentinels in ${updatedFiles} file(s) out of ${files.length}.`);
