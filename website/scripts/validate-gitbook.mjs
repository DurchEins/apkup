#!/usr/bin/env node
/**
 * Non-destructive validator for ApkUp's multi-section EN/DE GitBook Ultimate site.
 * Replaces generate-gitbook.mjs in CI so GitBook-first content is never overwritten.
 */
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';

const websiteDir = resolve(import.meta.dirname, '..');
const repoRoot = resolve(websiteDir, '..');
const gitbookRoot = join(repoRoot, 'gitbook');

let parseYaml = null;
const yamlPkg = join(websiteDir, 'node_modules', 'yaml', 'dist', 'index.js');
if (existsSync(yamlPkg)) {
  ({ parse: parseYaml } = await import(new URL(`file:///${yamlPkg.replace(/\\/g, '/')}`).href));
}

const SECTIONS = ['guides', 'automation', 'architecture', 'reference', 'changelog'];
const LANGS = ['en', 'de'];
const VALID_TAG_COLORS = new Set([
  'default', 'green', 'blue', 'red', 'orange', 'yellow', 'purple', 'pink', 'violet', 'cyan',
]);

const errors = [];
const fail = (msg) => errors.push(msg);

// 1. Validate gitbook-docs.yaml
const siteConfigPath = join(repoRoot, 'gitbook-docs.yaml');
if (!existsSync(siteConfigPath)) {
  fail('Missing root gitbook-docs.yaml');
} else {
  const raw = readFileSync(siteConfigPath, 'utf8');
  const keys = [...raw.matchAll(/^\s*-?\s*key:\s*([^\s#]+)/gm)].map((m) => m[1]);
  const seen = new Set();
  for (const k of keys) {
    if (seen.has(k)) fail(`Duplicate key in gitbook-docs.yaml: ${k}`);
    seen.add(k);
  }
  for (const lang of LANGS) {
    for (const sec of SECTIONS) {
      const expectedDir = `./gitbook/${lang}/${sec}`;
      if (!raw.includes(expectedDir)) {
        fail(`gitbook-docs.yaml missing space directory: ${expectedDir}`);
      }
    }
  }
  if (!raw.includes('./openapi/source-endpoints.yaml')) {
    fail('gitbook-docs.yaml missing openapi spec reference ./openapi/source-endpoints.yaml');
  }
  if (parseYaml) {
    try {
      const parsedSite = parseYaml(raw);
      if (!parsedSite?.site?.structure?.length) fail('gitbook-docs.yaml parsed empty site.structure');
    } catch (err) {
      fail(`gitbook-docs.yaml YAML parse error: ${err.message}`);
    }
  }
}

// 2. Validate OpenAPI spec presence and structure
const openapiPath = join(repoRoot, 'openapi', 'source-endpoints.yaml');
if (!existsSync(openapiPath)) {
  fail('Missing openapi/source-endpoints.yaml');
} else {
  const apiRaw = readFileSync(openapiPath, 'utf8');
  if (!/^openapi:\s*3\./m.test(apiRaw) || !/^paths:/m.test(apiRaw)) {
    fail('openapi/source-endpoints.yaml missing openapi 3.x header or paths:');
  }
  if (parseYaml) {
    try {
      const parsedApi = parseYaml(apiRaw);
      if (!parsedApi?.openapi || !parsedApi?.paths) fail('openapi/source-endpoints.yaml missing required keys');
    } catch (err) {
      fail(`openapi/source-endpoints.yaml YAML parse error: ${err.message}`);
    }
  }
}

// 3. Validate each of the 10 spaces
function walkMd(dir, out = []) {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name);
    if (statSync(full).isDirectory()) walkMd(full, out);
    else if (name.endsWith('.md')) out.push(full);
  }
  return out;
}

let totalPages = 0;

for (const lang of LANGS) {
  for (const sec of SECTIONS) {
    const spaceDir = join(gitbookRoot, lang, sec);
    const readme = join(spaceDir, 'README.md');
    const summary = join(spaceDir, 'SUMMARY.md');
    const vars = join(spaceDir, '.gitbook', 'vars.yaml');

    for (const req of [readme, summary, vars]) {
      if (!existsSync(req)) fail(`Missing required space file: ${req}`);
    }

    if (sec === 'changelog') {
      const tagsPath = join(spaceDir, '.gitbook', 'tags.yaml');
      if (!existsSync(tagsPath)) {
        fail(`Missing tags.yaml in ${spaceDir}`);
      } else {
        const tagsRaw = readFileSync(tagsPath, 'utf8');
        if (parseYaml) {
          try {
            const parsedTags = parseYaml(tagsRaw);
            if (!Array.isArray(parsedTags)) {
              fail(`${tagsPath} must parse as a YAML array`);
            }
          } catch (err) {
            fail(`${tagsPath} YAML parse error: ${err.message}`);
          }
        }
        for (const m of tagsRaw.matchAll(/^\s*color:\s*([^\s#]+)/gm)) {
          const val = m[1].replace(/^['"]|['"]$/g, '');
          if (!VALID_TAG_COLORS.has(val)) {
            fail(`Invalid tag color "${val}" in ${tagsPath} (must be GitBook named color)`);
          }
        }
      }
    }

    // Check every SUMMARY.md relative markdown link resolves
    if (existsSync(summary)) {
      const sumRaw = readFileSync(summary, 'utf8');
      for (const m of sumRaw.matchAll(/^\*\s+\[[^\]]+\]\(([^)#]+\.md)(?:#[^)]+)?\)/gm)) {
        const rel = m[1];
        const target = resolve(spaceDir, rel);
        if (!existsSync(target)) {
          fail(`Broken SUMMARY.md link in ${summary}: ${rel}`);
        }
      }
    }

    // Validate all markdown files in this space (excluding .gitbook/)
    if (existsSync(spaceDir)) {
      const mdFiles = walkMd(spaceDir).filter((f) => !f.includes(`${join('.gitbook', '')}`) && !f.includes('/.gitbook/') && !f.includes('\\.gitbook\\'));
      totalPages += mdFiles.length;

      for (const file of mdFiles) {
        const content = readFileSync(file, 'utf8');
        const normalized = content.replace(/\r\n/g, '\n');

        // Validate YAML frontmatter syntax when present
        const fmMatch = normalized.match(/^---\n([\s\S]*?)\n---\n/);
        if (fmMatch && parseYaml) {
          try {
            parseYaml(fmMatch[1]);
          } catch (err) {
            fail(`Invalid YAML frontmatter in ${file}: ${err.message}`);
          }
        }

        // Forbidden placeholders
        if (content.includes('SITE_BASE.invalid')) {
          fail(`Unresolved SITE_BASE.invalid placeholder in ${file}`);
        }
        if (/\bXSPACE_[A-Z0-9_]+\b/.test(content)) {
          fail(`Unresolved XSPACE_* cross-space sentinel in ${file}`);
        }
        if (/github\.com\/DurchEins\/apkup\/wiki\//i.test(content)) {
          fail(`Legacy GitHub Wiki link remains in ${file}`);
        }

        // Check {% include "..." %}
        for (const m of content.matchAll(/\{%\s*include\s+"([^"]+)"\s*%\}/g)) {
          const incTarget = resolve(dirname(file), m[1]);
          if (!existsSync(incTarget)) {
            fail(`Missing include target "${m[1]}" in ${file}`);
          }
        }

        // Check relative .md links inside content
        for (const m of content.matchAll(/(?:\[[^\]]*\]\(|href=")([^)#":\s]+\.md)(?:#[^)"]+)?[)"]/g)) {
          const linkRel = m[1];
          if (/^https?:/i.test(linkRel)) continue;
          const linkTarget = resolve(dirname(file), linkRel);
          if (!existsSync(linkTarget)) {
            fail(`Broken relative link "${linkRel}" in ${file}`);
          }
        }

        // Check balanced Liquid block tags (strip fenced code blocks first)
        const withoutFences = content.replace(/```[\s\S]*?```/g, '');
        const pairs = [
          ['tabs', 'endtabs'],
          ['tab', 'endtab'],
          ['stepper', 'endstepper'],
          ['step', 'endstep'],
          ['columns', 'endcolumns'],
          ['column', 'endcolumn'],
          ['hint', 'endhint'],
          ['updates', 'endupdates'],
          ['update', 'endupdate'],
        ];
        for (const [openTag, closeTag] of pairs) {
          const opens = (withoutFences.match(new RegExp(`\\{%\\s*${openTag}\\b`, 'g')) || []).length;
          const closes = (withoutFences.match(new RegExp(`\\{%\\s*${closeTag}\\b`, 'g')) || []).length;
          if (opens !== closes) {
            fail(`Unbalanced {% ${openTag} %} (${opens}) vs {% ${closeTag} %} (${closes}) in ${file}`);
          }
        }
      }
    }
  }
}

if (errors.length > 0) {
  console.error(`GitBook validation FAILED (${errors.length} error(s)):`);
  for (const e of errors) console.error(`  - ${e}`);
  process.exit(1);
}

console.log(`GitBook validation PASSED: ${SECTIONS.length * LANGS.length} spaces, ${totalPages} markdown files checked, 0 errors.`);
